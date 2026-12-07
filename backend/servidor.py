#!/usr/bin/env python3
"""
Backend de Gymit (grupo K) · Seguridad en Entornos Móviles, Bloque III.

Parte del backend común de la asignatura y lo amplía con lo que Gymit
necesita para que el pase QR sea auténtico, y con las comprobaciones de
autorización que el común dejaba fuera a propósito.

    pip install -r requirements.txt
    ./generar_certificado.sh            # sólo la primera vez (ver LEEME.md)
    python3 servidor.py                 # https://127.0.0.1:8443

Diferencias con el backend común
--------------------------------
- Sólo TLS. Sin certificado no arranca: no hay modo en claro.
- Contraseñas guardadas como PBKDF2-SHA256 con sal, no en claro.
- Tokens aleatorios de 256 bits (secrets), que caducan a las 8 horas y se
  revocan al cerrar sesión.
- El login responde igual (401) a usuario inexistente y a contraseña mala, y
  bloquea la cuenta 5 minutos tras 5 intentos fallidos seguidos.
- /api/elementos/{id} comprueba que la entrada es del usuario (antes, IDOR).
- /api/admin/usuarios exige rol de personal (antes, cualquier token valía).
- POST /api/elementos ya no existe: ningún cliente escribe su propio historial.
  Las entradas las apunta el servidor al validar un pase.
- Nuevos:
    POST /api/dispositivo        el móvil del socio registra su clave pública
    POST /api/pases/validar      el torno manda el texto del QR y el servidor
                                 decide (firma, caducidad, uso único)
    GET  /api/torno/registro     el registro de accesos, sólo para el personal
    POST /api/logout             revoca el token

Lo que sigue siendo docente (ver docs/DISENO_SEGURIDAD.md, apartado 5): datos
en memoria que se pierden al reiniciar, cuentas de prueba fijas y una sola
instancia. No debe exponerse a Internet.
"""

import base64
from collections import deque
import binascii
import hashlib
import hmac
import json
import os
import re
import secrets
import ssl
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

try:
    from cryptography.exceptions import InvalidSignature
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
except ImportError:  # pragma: no cover - mensaje para quien lo despliega
    sys.exit("Falta la biblioteca 'cryptography'. Instálala con: pip install -r requirements.txt")

AQUI = os.path.dirname(os.path.abspath(__file__))
PUERTO = int(os.environ.get("PUERTO", "8443"))
CERT = os.environ.get("CERT", os.path.join(AQUI, "certs", "servidor.pem"))
CLAVE = os.environ.get("CLAVE", os.path.join(AQUI, "certs", "servidor.key"))
# 127.0.0.1 por omisión: el móvil llega por «adb reverse». Para escuchar en la
# red local hay que pedirlo expresamente con ESCUCHA=0.0.0.0.
ESCUCHA = os.environ.get("ESCUCHA", "127.0.0.1")

VIDA_TOKEN = 8 * 3600            # segundos
INTENTOS_MAXIMOS = 5
BLOQUEO = 5 * 60                 # segundos
VIGENCIA_PASE = 30               # segundos, igual que FormatoPase.VIGENCIA_SEGUNDOS
MARGEN_RELOJ = 5                 # segundos de desfase tolerado entre móvil y servidor
ROL_SOCIO = "usuario"
ROL_PERSONAL = "administrador"


# --- Contraseñas --------------------------------------------------------------

def resumir(clave, sal):
    return hashlib.pbkdf2_hmac("sha256", clave.encode("utf-8"), sal, 200_000)


def cuenta(nombre, correo, dni, rol, clave):
    sal = secrets.token_bytes(16)
    return {"nombre": nombre, "correo": correo, "dni": dni, "rol": rol,
            "sal": sal, "resumen": resumir(clave, sal)}


# Las cuentas de prueba son las del backend común, para que las credenciales
# de la nota de puesta en marcha sean las de siempre. La contraseña en claro
# sólo existe aquí, al arrancar: en memoria queda el resumen.
USUARIOS = {
    "ana": cuenta("Ana Ruiz", "ana@uma.es", "12345678Z", ROL_SOCIO, "Practica2024"),
    "luis": cuenta("Luis Moreno", "luis@uma.es", "87654321X", ROL_SOCIO, "Practica2024"),
    "admin": cuenta("Recepción Gymit", "admin@uma.es", "11111111H", ROL_PERSONAL, "Administrador"),
}

# Resumen de una contraseña cualquiera, para que un usuario inexistente tarde
# lo mismo que uno con contraseña mala y no se distingan por el tiempo.
_SAL_FICTICIA = secrets.token_bytes(16)
_RESUMEN_FICTICIO = resumir("no-existe", _SAL_FICTICIA)

_lock = threading.Lock()
_siguiente_id = 5

# Historial de entradas de cada socio. Se siembra con unas cuantas para que la
# pantalla no salga vacía; las nuevas las apunta /api/pases/validar.
ELEMENTOS = {
    "ana": [
        {"id": 1, "titulo": "Entrada · Gymit Centro", "contenido": "Torno 1 · 07:42", "fecha": "2026-11-30"},
        {"id": 2, "titulo": "Entrada · Gymit Centro", "contenido": "Torno 2 · 19:05", "fecha": "2026-12-02"},
        {"id": 3, "titulo": "Entrada · Gymit Teatinos", "contenido": "Torno 1 · 08:10", "fecha": "2026-12-04"},
    ],
    "luis": [
        {"id": 4, "titulo": "Entrada · Gymit Centro", "contenido": "Torno 1 · 18:30", "fecha": "2026-12-03"},
    ],
    "admin": [],
}

SESIONES = {}        # token -> {"usuario": ..., "caduca": epoch}
FALLOS = {}          # usuario -> {"n": intentos, "hasta": epoch de fin de bloqueo}
DISPOSITIVOS = {}    # usuario -> clave pública EC P-256 del móvil vinculado
NONCES_USADOS = {}   # nonce -> emitido (se olvidan al caducar)
# Accesos concedidos y denegados, para el personal. Acotado: un torno (o quien
# tenga un token de personal) mandando QR sin parar no hace crecer la memoria
REGISTRO_TORNO = deque(maxlen=1000)
_siguiente_acceso = 1

MOTIVOS = {
    "no_es_un_pase": "No es un pase de Gymit",
    "hora_no_valida": "Hora del código no válida",
    "caducado": "Código caducado",
    "firma_no_valida": "Pase no auténtico",
    "ya_usado": "Código ya usado",
}

PASE = re.compile(r"^gymit:v2:([a-z0-9._-]{1,32}):([0-9]{1,12}):([0-9a-f]{32}):([A-Za-z0-9_-]{40,200})$")


def ahora():
    return int(time.time())


def b64url_decodificar(texto):
    return base64.urlsafe_b64decode(texto + "=" * (-len(texto) % 4))


class Manejador(BaseHTTPRequestHandler):
    server_version = "Gymit"
    sys_version = ""
    # Una conexión que no habla (ni completa el TLS) se corta a los 10 s en su
    # propio hilo, sin bloquear al resto de clientes
    timeout = 10

    # ---------- utilidades ----------
    def _responder(self, codigo, cuerpo=None):
        # Un 204 no lleva cuerpo: OkHttp rechaza la respuesta si lo lleva
        datos = b"" if codigo == 204 else json.dumps(cuerpo if cuerpo is not None else {}, ensure_ascii=False).encode("utf-8")
        self.send_response(codigo)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(datos)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(datos)

    def _cuerpo(self):
        try:
            largo = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            return {}
        if largo <= 0 or largo > 16_384:
            return {}
        try:
            datos = json.loads(self.rfile.read(largo).decode("utf-8"))
            return datos if isinstance(datos, dict) else {}
        except Exception:
            return {}

    def _sesion(self):
        cabecera = self.headers.get("Authorization", "")
        if not cabecera.startswith("Bearer "):
            return None, None
        token = cabecera[7:]
        with _lock:
            sesion = SESIONES.get(token)
            if sesion is None:
                return None, None
            if sesion["caduca"] < ahora():
                del SESIONES[token]
                return None, None
        return sesion["usuario"], token

    def _exigir(self, rol=None):
        """Devuelve el usuario autenticado, o responde 401/403 y devuelve None."""
        usuario, _ = self._sesion()
        if usuario is None:
            self._responder(401, {"error": "No autenticado"})
            return None
        if rol is not None and USUARIOS[usuario]["rol"] != rol:
            self._responder(403, {"error": "No autorizado"})
            return None
        return usuario

    def log_message(self, formato, *args):
        # Sólo método, ruta y código: nunca cabeceras ni cuerpos (llevan tokens)
        print("[%s] %s" % (self.log_date_time_string(), formato % args))

    # ---------- rutas ----------
    def do_GET(self):
        ruta = self.path.split("?")[0]

        if ruta == "/api/salud":
            return self._responder(200, {"estado": "ok", "servicio": "gymit"})

        if ruta == "/api/elementos":
            usuario = self._exigir()
            if usuario is None:
                return
            return self._responder(200, {"elementos": ELEMENTOS.get(usuario, [])})

        m = re.match(r"^/api/elementos/(\d{1,9})$", ruta)
        if m:
            usuario = self._exigir()
            if usuario is None:
                return
            idn = int(m.group(1))
            # Sólo se busca en las entradas del propio usuario. Una ajena responde
            # igual que una inexistente, para no confirmar qué identificadores hay.
            for e in ELEMENTOS.get(usuario, []):
                if e["id"] == idn:
                    return self._responder(200, e)
            return self._responder(404, {"error": "No encontrado"})

        if ruta == "/api/perfil":
            usuario = self._exigir()
            if usuario is None:
                return
            u = USUARIOS[usuario]
            return self._responder(200, {
                "usuario": usuario, "nombre": u["nombre"],
                "correo": u["correo"], "dni": u["dni"], "rol": u["rol"]
            })

        if ruta == "/api/admin/usuarios":
            if self._exigir(ROL_PERSONAL) is None:
                return
            return self._responder(200, {"usuarios": [
                {"usuario": k, "nombre": v["nombre"], "rol": v["rol"]}
                for k, v in USUARIOS.items()
            ]})

        if ruta == "/api/torno/registro":
            if self._exigir(ROL_PERSONAL) is None:
                return
            with _lock:
                return self._responder(200, {"elementos": list(REGISTRO_TORNO)[-200:]})

        return self._responder(404, {"error": "Ruta no encontrada"})

    def do_POST(self):
        ruta = self.path.split("?")[0]
        cuerpo = self._cuerpo()

        if ruta == "/api/login":
            return self._login(cuerpo)

        if ruta == "/api/logout":
            usuario, token = self._sesion()
            if usuario is not None:
                with _lock:
                    SESIONES.pop(token, None)
            return self._responder(204)

        if ruta == "/api/dispositivo":
            usuario = self._exigir(ROL_SOCIO)
            if usuario is None:
                return
            return self._registrar_dispositivo(usuario, cuerpo)

        if ruta == "/api/pases/validar":
            personal = self._exigir(ROL_PERSONAL)
            if personal is None:
                return
            return self._validar_pase(cuerpo)

        return self._responder(404, {"error": "Ruta no encontrada"})

    # ---------- acceso ----------
    def _login(self, cuerpo):
        usuario = str(cuerpo.get("usuario") or "").strip().lower()[:64]
        clave = str(cuerpo.get("clave") or "")[:256]
        momento = ahora()

        with _lock:
            fallo = FALLOS.get(usuario)
            bloqueada = bool(fallo and fallo["hasta"] > momento)
        if bloqueada:
            # Mismo código y mismo coste (un PBKDF2) que unas credenciales malas:
            # ni la respuesta ni el tiempo confirman el bloqueo
            hmac.compare_digest(resumir(clave, _SAL_FICTICIA), _RESUMEN_FICTICIO)
            return self._responder(401, {"error": "Credenciales no válidas"})

        datos = USUARIOS.get(usuario)
        if datos is None:
            hmac.compare_digest(resumir(clave, _SAL_FICTICIA), _RESUMEN_FICTICIO)
            correcta = False
        else:
            correcta = hmac.compare_digest(resumir(clave, datos["sal"]), datos["resumen"])

        if not correcta:
            if datos is not None:
                with _lock:
                    f = FALLOS.setdefault(usuario, {"n": 0, "hasta": 0})
                    f["n"] += 1
                    if f["n"] >= INTENTOS_MAXIMOS:
                        f["n"] = 0
                        f["hasta"] = momento + BLOQUEO
            return self._responder(401, {"error": "Credenciales no válidas"})

        token = secrets.token_urlsafe(32)
        with _lock:
            FALLOS.pop(usuario, None)
            SESIONES[token] = {"usuario": usuario, "caduca": momento + VIDA_TOKEN}
        return self._responder(200, {
            "token": token, "usuario": usuario, "nombre": datos["nombre"], "rol": datos["rol"]
        })

    # ---------- el móvil del socio ----------
    def _registrar_dispositivo(self, usuario, cuerpo):
        """
        El móvil genera su par de claves en el Android Keystore y manda aquí la
        pública (SubjectPublicKeyInfo DER en base64). Sólo se aceptan claves EC
        P-256. Registrar una nueva sustituye a la anterior: la cuenta queda
        vinculada al último móvil en el que el socio inició sesión.
        """
        try:
            der = base64.b64decode(str(cuerpo.get("clave_publica") or ""), validate=True)
            clave = serialization.load_der_public_key(der)
        except (ValueError, binascii.Error, TypeError):
            return self._responder(400, {"error": "Clave no válida"})
        if not isinstance(clave, ec.EllipticCurvePublicKey) or clave.curve.name != "secp256r1":
            return self._responder(400, {"error": "Clave no válida"})
        with _lock:
            DISPOSITIVOS[usuario] = clave
        return self._responder(204)

    # ---------- el torno ----------
    def _validar_pase(self, cuerpo):
        texto = str(cuerpo.get("pase") or "").strip()[:512]
        torno = str(cuerpo.get("torno") or "Torno")[:32]
        momento = ahora()

        def denegar(motivo, usuario=None):
            self._apuntar(torno, False, usuario, motivo)
            return self._responder(200, {"concedido": False, "motivo": motivo, "usuario": usuario})

        m = PASE.match(texto)
        if not m:
            return denegar("no_es_un_pase")
        usuario, emitido_txt, nonce, firma_txt = m.groups()
        emitido = int(emitido_txt)

        edad = momento - emitido
        if edad < -MARGEN_RELOJ:
            return denegar("hora_no_valida", usuario)
        if edad > VIGENCIA_PASE + MARGEN_RELOJ:
            return denegar("caducado", usuario)

        datos = USUARIOS.get(usuario)
        clave = DISPOSITIVOS.get(usuario)
        if datos is None or datos["rol"] != ROL_SOCIO or clave is None:
            # Un pase de alguien sin móvil vinculado no puede ser auténtico
            return denegar("firma_no_valida", usuario)

        mensaje = ("gymit:v2:%s:%d:%s" % (usuario, emitido, nonce)).encode("ascii")
        try:
            clave.verify(b64url_decodificar(firma_txt), mensaje, ec.ECDSA(hashes.SHA256()))
        except (InvalidSignature, ValueError, binascii.Error):
            return denegar("firma_no_valida", usuario)

        with _lock:
            limite = momento - VIGENCIA_PASE - MARGEN_RELOJ
            for viejo in [n for n, e in NONCES_USADOS.items() if e < limite]:
                del NONCES_USADOS[viejo]
            if nonce in NONCES_USADOS:
                usado = True
            else:
                usado = False
                NONCES_USADOS[nonce] = emitido
        if usado:
            return denegar("ya_usado", usuario)

        self._apuntar(torno, True, usuario, None)
        return self._responder(200, {"concedido": True, "usuario": usuario, "nombre": datos["nombre"]})

    def _apuntar(self, torno, concedido, usuario, motivo):
        """Apunta el acceso en el registro del torno y, si se concede, en el historial del socio."""
        global _siguiente_id, _siguiente_acceso
        hora = time.strftime("%H:%M:%S")
        with _lock:
            if concedido:
                ELEMENTOS.setdefault(usuario, []).append({
                    "id": _siguiente_id,
                    "titulo": "Entrada · Gymit Centro",
                    "contenido": "%s · %s" % (torno, hora[:5]),
                    "fecha": time.strftime("%Y-%m-%d"),
                })
                _siguiente_id += 1
            REGISTRO_TORNO.append({
                "id": _siguiente_acceso,
                "titulo": ("Acceso concedido · %s" % USUARIOS[usuario]["nombre"]) if concedido
                else "Acceso denegado · %s" % MOTIVOS.get(motivo, motivo),
                "contenido": "%s · %s" % (usuario or "desconocido", hora),
                "fecha": time.strftime("%Y-%m-%d"),
            })
            _siguiente_acceso += 1


class Servidor(ThreadingHTTPServer):
    def handle_error(self, request, client_address):
        # Un cliente que rechaza el certificado (por ejemplo, la variante publicada
        # de la app, que no confía en la CA del laboratorio) o corta la conexión
        # no es un error del servidor: una línea, sin traza
        tipo, valor = sys.exc_info()[:2]
        print("[%s] conexión de %s terminada: %s" % (time.strftime("%d/%b/%Y %H:%M:%S"), client_address[0],
                                                     getattr(valor, "reason", None) or (tipo.__name__ if tipo else "?")))


def main():
    if not (os.path.isfile(CERT) and os.path.isfile(CLAVE)):
        sys.exit("No encuentro el certificado (%s) o su clave (%s).\n"
                 "Este backend sólo sirve por TLS: lee LEEME.md, apartado «Certificados»." % (CERT, CLAVE))

    contexto = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    contexto.minimum_version = ssl.TLSVersion.TLSv1_2
    contexto.load_cert_chain(certfile=CERT, keyfile=CLAVE)

    servidor = Servidor((ESCUCHA, PUERTO), Manejador)
    # El apretón de manos TLS se hace en el hilo de cada cliente (al leer la
    # petición), no en accept(): un cliente que abre la conexión y no completa el
    # TLS no puede bloquear el servidor entero
    servidor.socket = contexto.wrap_socket(servidor.socket, server_side=True, do_handshake_on_connect=False)

    print("Backend de Gymit escuchando en https://%s:%d" % (ESCUCHA, PUERTO))
    print("Certificado: %s" % CERT)
    print("Para el móvil (emulador o USB):  adb reverse tcp:%d tcp:%d" % (PUERTO, PUERTO))
    print("Cuentas de prueba: ana / luis (socios, Practica2024) · admin (personal, Administrador)")
    try:
        servidor.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
