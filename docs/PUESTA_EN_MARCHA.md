# Gymit · Puesta en marcha

**Grupo K · Bloque III**

**Código del paquete:** etiqueta `bloque-3` (si ya teníais una anterior, `git fetch --tags --force`; los APK se compilaron del commit `6880be9`; lo posterior sólo toca documentación) · **SHA-256 de `gymit-socio-3.0.apk`:** `b6b48c918e355368ac3ee5368b986ae2a4b4c90dc5e9c2763360daaaad599bd6`

## 1. Comprobar el paquete

Los APK `gymit-socio-3.0-prueba.apk` y `gymit-torno-3.0-prueba.apk` sirven para el recorrido contra el backend docente. Usad `gymit-socio-3.0.apk`, firmado por el grupo, para la auditoría. Comprobad los archivos con `sha256sum -c SHA256SUMS.txt` (Linux) o `shasum -a 256 -c SHA256SUMS.txt` (macOS). En PowerShell, comprobad cada APK con `Get-FileHash ARCHIVO.apk -Algorithm SHA256` y comparadlo con la entrada correspondiente de `SHA256SUMS.txt`.

## 2. Arrancar el backend

Hace falta [uv](https://docs.astral.sh/uv/) (probado con 0.11.16): `winget install --id=astral-sh.uv -e` en Windows (y abrid una terminal nueva), `brew install uv` en macOS o `pipx install uv==0.11.16` en Linux (en Ubuntu y Debian, antes `sudo apt install pipx`). Si no hay Python 3.10+, uv lo descarga. Desde el paquete descomprimido:

```bash
cd backend
uv run --locked servidor.py      # instala las versiones de uv.lock, comprobando sus hashes, y arranca
```

Dejad abierta esta terminal. En otra, desde `backend/`, comprobad que responde `curl --cacert certs/ca.pem https://localhost:8443/api/salud` (en PowerShell, `curl.exe`).

Usad el `certs/` del paquete. Contiene la CA de laboratorio, el certificado para `localhost` y su clave de servidor. Los APK de prueba confían en esa CA y verifican los pines del servidor. Usad los certificados suministrados con esos APK. El APK de publicación exige una cadena de confianza del sistema y la clave anclada. Con el backend docente se puede abrir el APK de publicación, pero el inicio de sesión falla por el certificado. **No regeneréis el certificado**: `certs/` no incluye la clave de la CA, así que el guion crearía otra CA y los APK de prueba dejarían de conectar.

## 3. Instalar y probar

Hace falta Android 11 o superior, `adb` y una huella registrada en el dispositivo del socio. Para escanear el QR, usad dos dispositivos o un móvil y un emulador. El dispositivo del torno debe tener cámara trasera disponible. En un emulador, durante el registro de la huella o cuando Gymit pida el dedo, usad `adb -s SERIAL emu finger touch 1`.

Desde la carpeta con los APK, consultad los seriales con `adb devices`. En **cada dispositivo** ejecutad `adb -s SERIAL reverse tcp:8443 tcp:8443`. Instalad con `adb -s SERIAL install ARCHIVO.apk`, eligiendo el APK de prueba correspondiente. Si vais a cambiar entre prueba y publicación, desinstalad primero la variante anterior en el dispositivo de pruebas: Android detecta que las firmas son distintas y la desinstalación borra sus datos. Repetid `adb reverse` si reiniciáis el dispositivo.

1. Socio: entrad con **ana / Practica2024**, poned el dedo y abrid **Pase**. El selfie se puede posponer.
2. Torno: entrad con **admin / Administrador**, conceded permiso de cámara y escanead el pase. Debe mostrar **Adelante**. El socio verá la entrada nueva al volver a **Historial**.
3. En el socio, abrid el detalle de una entrada, cerrad del todo la app y volved a abrirla. Debe pedir la huella. Comprobad también que podéis cerrar sesión.
4. En un emulador limpio y recién reiniciado, instalad el APK firmado de publicación y abridlo desde el lanzador. Anotad el arranque por separado del recorrido de prueba.

**Prueba independiente del paquete** · Pendiente. La realiza una persona distinta de quien redactó la nota.

**Nombre y fecha** ____________________ · **Dispositivo** ____________________

**Commit o SHA-256** ____________________ · **Resultado del recorrido y del arranque** ____________________
