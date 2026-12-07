# Gymit · Nota de puesta en marcha

**Grupo K (GymIt)** · Paquete del Bloque III

## Qué hay en el paquete

| Fichero | Qué es |
|---|---|
| `gymit-socio-3.0.apk` | App del socio, variante de publicación, firmada con la clave del grupo y reducida con R8 |
| `gymit-torno-3.0.apk` | App del torno (opcional: sólo hace falta para probar la lectura del QR) |
| `backend/` | **Nuestro** backend. No vale el común de la asignatura: Gymit llama a rutas que el común no tiene |
| `SHA256SUMS.txt` | Resúmenes SHA-256 de los dos APK |

**SHA-256 del APK del socio** (`gymit-socio-3.0.apk`):
`97b2eb26584b289b75917b04c7d4724218085ac5af5c4879dd0b991b0473151b`

**SHA-256 del APK del torno** (`gymit-torno-3.0.apk`):
`5d86f5bee2a7ccb5c3136cb06680bfc8290f5286202af800a9d4e7d98ea40905`

Para comprobarlos: `sha256sum -c SHA256SUMS.txt` (Linux), `shasum -a 256 *.apk` (macOS) o `(Get-FileHash .\gymit-socio-3.0.apk -Algorithm SHA256).Hash.ToLower()` (Windows).

## 1. El backend (Python 3.10 o superior)

```bash
cd backend
pip install -r requirements.txt      # una sola dependencia: cryptography
python3 servidor.py                  # https://127.0.0.1:8443
```

En Windows: `py -m pip install -r requirements.txt` y `py servidor.py`.

Sólo sirve por **HTTPS**, con el certificado de `backend/certs/` (incluido en el paquete). Comprobación desde el ordenador:

```bash
curl --cacert certs/ca.pem https://localhost:8443/api/salud      # {"estado": "ok", ...}
```

## 2. El móvil o el emulador

Requisitos: Android 11 (API 30) o superior, **bloqueo de pantalla y al menos una huella registrada** (sin huella la app no guarda la sesión, a propósito). En el emulador: *Ajustes → Seguridad → Desbloqueo con huella*, y cuando pida el dedo, en otra terminal `adb emu finger touch 1`.

```bash
adb reverse tcp:8443 tcp:8443        # el puerto del ordenador llega al móvil como localhost:8443
adb install gymit-socio-3.0.apk
adb install gymit-torno-3.0.apk      # opcional
```

Si hay otra versión de Gymit instalada con otra firma, primero `adb uninstall es.uma.seguridad.gymit` (y `.torno`). `adb reverse` se pierde al reiniciar el emulador o al ejecutar `adb root`: repetidlo.

## 3. Credenciales de prueba

| Usuario | Contraseña | Para qué |
|---|---|---|
| `ana` | `Practica2024` | Socia (app del socio) |
| `luis` | `Practica2024` | Socio (app del socio) |
| `admin` | `Administrador` | Personal del gimnasio (app del torno) |

Tras 5 contraseñas mal seguidas la cuenta se bloquea 5 minutos. El backend guarda todo en memoria: si se reinicia, hay que volver a iniciar sesión en la app (y eso vuelve a vincular el móvil).

## 4. Qué espera la configuración de red, y cómo satisfacer el anclaje

La app sólo habla con **`https://localhost:8443/`**, sólo confía para ese nombre en la CA del grupo (`certs/ca.pem`) y además **ancla la clave pública del servidor** (`certs/servidor.key`) o la de reserva (`certs/reserva.key`, que no se entrega). Por tanto:

- **Usad el `certs/servidor.pem` y `certs/servidor.key` del paquete.** Con ellos la app entra sin tocar nada.
- Un certificado nuevo **no** sirve aunque lo firme otra CA o sea autofirmado: falla la cadena o el anclaje. Es el comportamiento buscado.
- Si necesitáis otro nombre en el certificado, hay que reemitirlo **con la misma clave** y firmado por la CA del grupo. Como `ca.key` no se entrega, eso lo hacemos nosotros a petición (`EXTRA=<ip> ./generar_certificado.sh`). Con `adb reverse` no debería hacer falta nunca.

## 5. Recorrido mínimo

1. Abrir Gymit → `ana` / `Practica2024` → «Poner el dedo» (guarda la sesión cifrada).
2. Opcional: hacerse el selfie (pide la cámara en ese momento).
3. Pestaña **Pase**: QR firmado que cambia cada 30 s. Tras 120 s sin huella se bloquea y pide el dedo.
4. Torno: `admin` / `Administrador` y enseñarle el QR (en el emulador, con la cámara virtual o con otro móvil). El servidor responde *Adelante* o el motivo del rechazo; la entrada aparece en **Historial** del socio.
5. Cerrar la app y volver a abrirla: pide la huella para abrir la sesión.

## Prueba de esta nota

Probada desde cero (backend recién arrancado, emulador limpio, APK del paquete) por **______________________** (miembro del grupo que no la escribió), el ____ / 12 / 2026.
