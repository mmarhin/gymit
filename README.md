# Gymit

## Equipo

| | |
|---|---|
| **Grupo** | K |
| **Nombre del equipo** | GymIt |
| **Dominio** | Acceso (elegido por el equipo) |

| Miembro | Usuario de GitHub |
|---|---|
| Alberto Bartolomé Iruela | alman368 |
| Mario Marín Hinojosa | mmarhin |
| Iván Mora Gómez | ivanmora17 |
| Alberto Neumann García | albertng31 |

## Descripción de la aplicación

Gymit es el carné digital del gimnasio: para entrar, el socio enseña en el torno un código QR que cambia cada 30 segundos y que está **firmado con una clave del Android Keystore de su móvil**, que sólo firma tras su huella. La app del torno no decide: manda el código al servidor, que comprueba la firma con la clave pública que el móvil registró al iniciar sesión, la caducidad y que el código no se haya usado, y apunta la entrada en el historial del socio. La app incluye también el alta del socio con un selfie en directo y el historial de sus entradas. El dato más sensible es la credencial de acceso, la clave privada con la que el móvil firma los QR: quien la obtenga puede entrar en el gimnasio haciéndose pasar por el socio.

**Estado: entrega del Bloque III cerrada en la etiqueta `bloque-3`** (también en `main` y `feat/bloque-3`). La nota de puesta en marcha da el commit de los APK y el SHA-256 del APK firmado.

- [Documento de diseño de seguridad](docs/DISENO_SEGURIDAD.md): los cinco apartados y la lista de verificación.
- [Memoria del Bloque III](docs/MEMORIA_BLOQUE3.md): descripción detallada de la app y los documentos de grupo de P3.1, P3.2 y P3.3.
- [Nota de puesta en marcha](docs/PUESTA_EN_MARCHA.md).
- [Backend](backend/LEEME.md).

## Requisitos técnicos mínimos

| Requisito | Cómo lo cumple Gymit | Responsable |
|---|---|---|
| Autenticación de usuario | Usuario y contraseña contra el backend (TLS) y huella (BiometricPrompt, `BIOMETRIC_STRONG`) para abrir la sesión cifrada y desbloquear el pase. Al iniciar sesión el móvil genera su clave de firma y la registra en el servidor: la cuenta queda vinculada a ese móvil. | Iván Mora |
| Almacenamiento local de datos sensibles | La clave privada que firma los pases vive en el Android Keystore, no exportable y ligada a la huella. La sesión, el selfie y el historial local se guardan cifrados con AES-256-GCM y claves del Keystore. | Alberto Bartolomé |
| Llamada a una API remota | Backend del grupo (el de la asignatura ampliado) sólo por HTTPS, con anclaje de la clave del servidor. Valida los pases en el servidor y comprueba la autorización (cada socio sólo ve lo suyo; las rutas del torno exigen rol de personal). | Mario Marín |
| Permiso peligroso justificado | `CAMERA`, usada con CameraX para hacer el selfie en directo durante el alta. El selfie se cifra y se muestra en el móvil del socio. El torno muestra el nombre devuelto por el servidor. | Alberto Neumann |

## Convenciones del equipo

| Decisión | Valor |
|---|---|
| Nombre de paquete | `es.uma.seguridad.gymit` |
| `minSdk` | 30 (Android 11) |
| `targetSdk` | 37 (Android 17) |
| Responsables | Los de la tabla de requisitos técnicos mínimos |

**Justificación del `targetSdk`.** Con la API 37 se activan los cambios de seguridad y privacidad de Android asociados a ese nivel objetivo.

**Ramas y revisión.**
- `main` es la rama estable y siempre compila. No se hace push directo a `main`.
- Cada tarea se hace en su propia rama, que sale de `main`: `feat/<tema>`, `fix/<tema>`, `docs/<tema>`, `chore/<tema>`.
- La integración se hace por Pull Request con **al menos una revisión aprobada** de otro miembro, y la rama tiene que compilar (`./gradlew assembleDebug`) antes de fusionarse.
- Los mensajes de commit siguen [Conventional Commits](https://www.conventionalcommits.org/es/): `feat: …`, `fix: …`, `docs: …`, `chore: …`.

## Cómo compilar y ejecutar

Para compilar se necesita Android Studio con SDK 37 y JDK 17 o superior. El backend usa Python 3.10+ y [uv](https://docs.astral.sh/uv/). Para instalar los APK ya compilados del paquete, seguid la [nota de puesta en marcha](docs/PUESTA_EN_MARCHA.md).

1. **Clonar la rama de trabajo y arrancar el backend.**

   ```bash
   git clone --branch feat/bloque-3 git@github.com:mmarhin/gymit.git
   cd gymit
   cd backend
   ```

   Usad los certificados del paquete o generad un juego de desarrollo propio con `./generar_certificado.sh`. Si cambia la CA, copiad `certs/ca.pem` a `app/src/debug/res/raw/ca_gymit.crt` y `torno/src/debug/res/raw/ca_gymit.crt`. Si cambian las claves ancladas, actualizad los dos pines en los cuatro `network_security_config.xml` de `main` y `debug`. Hacedlo antes de compilar. Arrancad desde `backend/` con `uv run --locked servidor.py`, que la primera vez instala en `.venv` las versiones de `uv.lock`.

2. **Compilar desde la raíz de Gymit en otra terminal.**

   ```bash
   ./gradlew :app:assembleDebug :torno:assembleDebug
   ./gradlew :app:assembleRelease :torno:assembleRelease
   ```

   En Windows, usad `gradlew.bat`. Las claves del grupo se custodian fuera del repositorio. Sin `claves.properties` y el almacén que indica, los dos APK de publicación salen sin firmar.

3. **Instalar en un dispositivo de prueba.**

   ```bash
   adb devices
   adb -s SERIAL reverse tcp:8443 tcp:8443
   adb -s SERIAL install app/build/outputs/apk/debug/app-debug.apk
   ```

   En el torno repetid el túnel con su serial e instalad `torno/build/outputs/apk/debug/torno-debug.apk`. El dispositivo del socio necesita bloqueo de pantalla y una huella registrada.

## Firmar el APK de entrega

La firma se hace en el equipo que tenga acceso a la clave del grupo. Usad el APK reducido `app/build/outputs/apk/release/app-release-unsigned.apk` del commit de entrega. Con las herramientas de Android SDK Build Tools en el `PATH`:

```bash
zipalign -c -P 16 -v 4 app/build/outputs/apk/release/app-release-unsigned.apk
apksigner sign --ks /ruta/al/claves-grupo.jks --ks-key-alias grupo \
  --out gymit-socio-3.0.apk app/build/outputs/apk/release/app-release-unsigned.apk
apksigner verify --verbose --print-certs gymit-socio-3.0.apk
shasum -a 256 gymit-socio-3.0.apk
```

Introducid la contraseña cuando la pida `apksigner`. Comparad la huella del certificado con el apartado 4.1 del [diseño de seguridad](docs/DISENO_SEGURIDAD.md). Instalad y abrid el fichero firmado en un emulador limpio y recién reiniciado. Copiad el SHA-256 del fichero a la nota de puesta en marcha y a `SHA256SUMS.txt`.

## Reconocimiento de una aplicación real (apartado 5.4)

**Aplicación analizada:** Basic-Fit · **Paquete:** `com.basicfit.trainingApp` · **Versión:** 1.98.2 (versionCode 2987).
Se extrajo con `adb pull` de un Pixel 9 Pro con Android 17, el 27/10/2026.

| Qué mirar | Con qué | Observación |
|---|---|---|
| Permisos declarados | `aapt2 dump permissions` | **36 permisos solicitados**. Los peligrosos son `CAMERA`, `RECORD_AUDIO`, `ACCESS_FINE_LOCATION` y `ACCESS_COARSE_LOCATION`, `ACTIVITY_RECOGNITION`, `READ_EXTERNAL_STORAGE` y `WRITE_EXTERNAL_STORAGE`, y cuatro de Health Connect (pasos y calorías). Otros relevantes: `NFC`, `USE_BIOMETRIC`, `DETECT_SCREEN_CAPTURE`, `WRITE_SETTINGS`, `ACCESS_NOTIFICATION_POLICY`, y `AD_ID` y `ACCESS_ADSERVICES_*` para publicidad. |
| Componentes exportados | `aapt2 dump xmltree` sobre el manifiesto (equivale a `apktool`) | Tiene **14 componentes exportados** de 83 (5 activities, 1 alias, 3 servicios y 5 receivers). **7 no exigen ningún permiso**: `MainActivity`, con deep links `https` hacia `pages.basic-fit.com` y `redirect.basic-fit.com` y el esquema propio `bfa://`; `PermissionsRationaleActivity`; `RedirectUriReceiverActivity` (retorno del login OAuth, esquema `com.basicfit.trainingapp://`); `CropImageActivity` y `NotificationReceiverActivity`, **exportadas sin `intent-filter`**; `HealthDataSdkService`; y `AlarmPermissionBroadcastReceiver`. Tiene `allowBackup=false` y `usesCleartextTraffic=false`. |
| Esquemas de firma | `apksigner verify --print-certs -v` | **Firmas v2 y v3**, más una SourceStamp de Google Play. La clave es **RSA de 4096 bits** y el certificado es de Google (Play App Signing): Google custodia la clave de firma, no Basic-Fit. |
| `minSdk` y `targetSdk` | `aapt2 dump badging` | `minSdk` 26 (Android 8.0), `targetSdk` 36 (Android 16) y `compileSdk` 36. |
| Número de piezas instaladas | `adb shell pm path` | **5 piezas** (App Bundle): `base.apk`, `split_config.arm64_v8a.apk` (librerías nativas), `split_config.en.apk` y `split_config.es.apk` (idiomas) y `split_config.xxhdpi.apk` (densidad de pantalla). |
