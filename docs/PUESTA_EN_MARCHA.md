# Gymit · Nota de puesta en marcha

**Grupo K (GymIt)** · Paquete del Bloque III

## Qué hay en el paquete

| Fichero | Para qué |
|---|---|
| `gymit-socio-3.0.apk` | **El artefacto que se audita.** App del socio, variante de publicación: firmada con la clave del grupo, reducida con R8, no depurable y **sin ningún ancla de laboratorio**, así que **no conecta** con el backend de prácticas (decisión de la P3.2 y la P3.3) |
| `gymit-socio-3.0-prueba.apk` | La misma app en variante de depuración, para **usarla**: confía en la CA del laboratorio (sólo en `debug-overrides`). Es depurable y registra en logcat: no es lo que se audita |
| `gymit-torno-3.0.apk` / `gymit-torno-3.0-prueba.apk` | Lo mismo para la app del torno (opcional: sólo para probar la lectura del QR) |
| `backend/` | **Nuestro** backend. No vale el común: Gymit llama a rutas que el común no tiene |
| `SHA256SUMS.txt` | Resúmenes SHA-256 de los cuatro APK |

**SHA-256 del artefacto auditado** (`gymit-socio-3.0.apk`):
`5302ffda9b97c734b5697ab63da12faaf50a7d8decd8f21a26301f19e41182f9`

Comprobación: `sha256sum -c SHA256SUMS.txt` (Linux), `shasum -a 256 *.apk` (macOS) o `(Get-FileHash .\gymit-socio-3.0.apk -Algorithm SHA256).Hash.ToLower()` (Windows).

## 1. El backend (Python 3.10 o superior)

```bash
cd backend
pip install -r requirements.txt      # una sola dependencia: cryptography
python3 servidor.py                  # https://127.0.0.1:8443
```

En Windows: `py -m pip install -r requirements.txt` y `py servidor.py`. Sólo sirve por **HTTPS**, con el certificado de `backend/certs/` (incluido). Comprobación: `curl --cacert certs/ca.pem https://localhost:8443/api/salud`.

## 2. El móvil o el emulador

Android 11 (API 30) o superior, con **bloqueo de pantalla y una huella registrada** (sin huella la app no guarda la sesión, a propósito). En el emulador: *Ajustes → Seguridad → Desbloqueo con huella*; cuando pida el dedo, `adb emu finger touch 1` en otra terminal.

```bash
adb reverse tcp:8443 tcp:8443        # el puerto del ordenador llega al móvil como localhost:8443
adb install gymit-socio-3.0-prueba.apk          # para usarla
adb install gymit-torno-3.0-prueba.apk          # opcional
```

Para **auditar** el artefacto, `adb uninstall es.uma.seguridad.gymit` y `adb install gymit-socio-3.0.apk`: las dos variantes van firmadas con claves distintas y Android no deja sustituir una por otra. `adb reverse` se pierde al reiniciar el emulador o al ejecutar `adb root`: repetidlo.

## 3. Credenciales de prueba

| Usuario | Contraseña | Para qué |
|---|---|---|
| `ana`, `luis` | `Practica2024` | Socios (app del socio) |
| `admin` | `Administrador` | Personal del gimnasio (app del torno) |

Tras 5 contraseñas mal seguidas la cuenta se bloquea 5 minutos. El backend guarda todo en memoria: si se reinicia, hay que volver a iniciar sesión en la app (y eso vuelve a vincular el móvil).

## 4. Qué espera la configuración de red, y cómo satisfacer el anclaje

Las dos variantes hablan sólo con **`https://localhost:8443/`**, prohíben el tráfico en claro y **anclan la clave pública del servidor** (`certs/servidor.key`, o la de reserva, que no se entrega). La de prueba además confía en la CA del laboratorio (`certs/ca.pem`). Por tanto:

- **Usad el `certs/servidor.pem` y `certs/servidor.key` del paquete**: con ellos la variante de prueba entra sin tocar nada.
- Un certificado con otra clave **no** pasa el anclaje, aunque lo firme la CA del laboratorio. Para otro nombre en el certificado hay que reemitirlo con la misma clave y la CA del grupo, cuya clave no se entrega: lo hacemos nosotros a petición. Con `adb reverse` no debería hacer falta.
- La variante publicada sólo aceptaría un certificado de una CA del sistema para `localhost` **con nuestra clave**: en la práctica, ninguno.

## 5. Recorrido mínimo (variante de prueba)

1. `ana` / `Practica2024` → «Poner el dedo» (guarda la sesión cifrada). Opcional: el selfie.
2. **Pase**: QR firmado que cambia cada 30 s; tras 120 s sin huella se bloquea y pide el dedo.
3. Torno: `admin` / `Administrador` y enseñarle el QR. El servidor responde *Adelante* o el motivo; la entrada aparece en el **Historial** del socio.
4. Cerrar la app y volver a abrirla: pide la huella para abrir la sesión.

## Prueba de esta nota

Probada desde cero (backend recién arrancado, emulador limpio, APK del paquete) por **______________________** (miembro del grupo que no la escribió), el ____ / 12 / 2026.
