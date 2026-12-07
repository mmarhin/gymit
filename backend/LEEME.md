# Backend de Gymit

Es el backend común de la asignatura (`servidor.py`, Python) **ampliado por el grupo K**. Gymit no funciona contra el común: necesita las rutas de abajo marcadas como nuevas.

## Puesta en marcha

```bash
pip install -r requirements.txt     # cryptography, para verificar la firma de los pases
./generar_certificado.sh            # SÓLO si no tienes ya certs/ (ver «Certificados»)
python3 servidor.py                 # https://127.0.0.1:8443
adb reverse tcp:8443 tcp:8443       # para que el móvil llegue como localhost:8443
```

Variables opcionales: `PUERTO` (8443), `CERT` y `CLAVE` (rutas al certificado y su clave), `ESCUCHA` (127.0.0.1; usa `0.0.0.0` sólo si de verdad necesitas la red local).

## Rutas

| Método | Ruta | Quién | Qué hace |
|---|---|---|---|
| GET | `/api/salud` | cualquiera | Disponibilidad |
| POST | `/api/login` | cualquiera | `{usuario, clave}` → `{token, usuario, nombre, rol}`. 401 igual para usuario inexistente y contraseña mala; bloqueo de 5 min tras 5 fallos |
| POST | `/api/logout` | cualquiera | Revoca el token que se envíe, si existe; siempre 204 (**nueva**) |
| GET | `/api/elementos` | autenticado | Historial de entradas del propio usuario |
| GET | `/api/elementos/{id}` | autenticado | Una entrada, **sólo si es del usuario** (si no, 404) |
| GET | `/api/perfil` | autenticado | Datos del propio usuario |
| GET | `/api/admin/usuarios` | **personal** | Listado de cuentas (403 a un socio) |
| POST | `/api/dispositivo` | **socio** | `{clave_publica}`: clave EC P-256 (SPKI DER en base64) con la que su móvil firma los pases. Sustituye a la anterior (**nueva**) |
| POST | `/api/pases/validar` | **personal** | `{pase, torno}` → `{concedido, motivo, usuario, nombre}`. Comprueba formato, caducidad (30 s ± 5), firma con la clave registrada y nonce de un solo uso; si concede, apunta la entrada en el historial del socio (**nueva**) |
| GET | `/api/torno/registro` | **personal** | Registro de accesos concedidos y denegados (**nueva**) |

`POST /api/elementos` del backend común se ha **quitado**: ningún cliente escribe su propio historial.

## Usuarios de prueba

`ana` y `luis` (socios, `Practica2024`), `admin` (personal, `Administrador`). Las contraseñas se guardan en memoria como PBKDF2-SHA256 con sal.

## Certificados

`certs/` contiene la CA del grupo (`ca.pem`), el certificado del servidor (`servidor.pem`) y su clave (`servidor.key`). La app ancla la clave pública de `servidor.key` (y la de `reserva.key`, que se guarda aparte), así que **hay que usar estos ficheros**: un certificado nuevo con otra clave no pasa el anclaje. `ca.key` y `reserva.key` no se entregan.

`generar_certificado.sh` reutiliza las claves que ya existen: renovar el certificado no cambia los pines. La rotación está explicada en `docs/DISENO_SEGURIDAD.md`, apartado 3.4.

## Lo que sigue siendo docente

Todo en memoria (al reiniciar se pierden sesiones, dispositivos y entradas nuevas), cuentas fijas y una sola instancia. No debe exponerse a Internet.
