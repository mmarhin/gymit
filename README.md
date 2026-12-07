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

**Estado: cierre del Bloque III** (etiqueta `bloque-3`). Documentación:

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
| Permiso peligroso justificado | `CAMERA`, usada con CameraX para hacer el selfie en directo durante el alta. Permite comprobar en el torno que quien entra es el titular, y no se acepta una foto subida desde la galería. | Alberto Neumann |

## Convenciones del equipo

| Decisión | Valor |
|---|---|
| Nombre de paquete | `es.uma.seguridad.gymit` |
| `minSdk` | 30 (Android 11) |
| `targetSdk` | 37 (Android 17) |
| Responsables | Los de la tabla de requisitos técnicos mínimos |

**Justificación del `targetSdk`.** Declaramos la API 37 porque es la versión estable más reciente de Android. Con ella el sistema aplica a la aplicación todas las restricciones de seguridad y privacidad vigentes, porque muchas sólo se activan si la app las declara como objetivo. Además supera el mínimo que Google Play exige hoy a las aplicaciones nuevas (API 36). Un `targetSdk` más bajo dejaría activos comportamientos heredados que en una auditoría contarían como hallazgo.

**Ramas y revisión.**
- `main` es la rama estable y siempre compila. No se hace push directo a `main`.
- Cada tarea se hace en su propia rama, que sale de `main`: `feat/<tema>`, `fix/<tema>`, `docs/<tema>`, `chore/<tema>`.
- La integración se hace por Pull Request con **al menos una revisión aprobada** de otro miembro, y la rama tiene que compilar (`./gradlew assembleDebug`) antes de fusionarse.
- Los mensajes de commit siguen [Conventional Commits](https://www.conventionalcommits.org/es/): `feat: …`, `fix: …`, `docs: …`, `chore: …`.

## Cómo compilar y ejecutar

Hace falta Android Studio con el SDK y un JDK 17 o superior (el de Android Studio sirve), y Python 3.10+ para el backend.

1. **Compilar.**

   ```bash
   git clone git@github.com:mmarhin/gymit.git && cd gymit
   ./gradlew assembleDebug            # depuración
   ./gradlew assembleRelease          # publicación: sale firmada sólo si están claves.properties y claves-grupo.jks
   ```

   La clave del grupo **no** está en el repositorio ni debe estarlo (ver la custodia en el documento de diseño, 4.1). Sin ella, `assembleRelease` genera los APK sin firmar.

2. **Arrancar el backend del grupo** (está en `backend/`, sólo HTTPS):

   ```bash
   cd backend && pip install -r requirements.txt
   ./generar_certificado.sh           # sólo si no tienes certs/; ver backend/LEEME.md
   python3 servidor.py                # https://127.0.0.1:8443
   ```

   Si generas certificados nuevos, la CA y los pines cambian: hay que copiar `certs/ca.pem` a `app/src/debug/res/raw/ca_gymit.crt` y `torno/src/debug/res/raw/ca_gymit.crt` y poner los dos pines que imprime el guion en los cuatro `network_security_config.xml` (main y debug de cada app).

3. **Llevar el puerto al dispositivo e instalar.** La app apunta a `https://localhost:8443/`:

   ```bash
   adb reverse tcp:8443 tcp:8443
   ./gradlew installDebug             # instala la app del socio y la del torno
   ```

   El móvil o emulador necesita bloqueo de pantalla y una huella registrada.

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
