# Gymit · Documento de diseño de seguridad (cierre del Bloque III)

**Grupo K (GymIt)** · Seguridad en Entornos Móviles · Universidad de Málaga  
Versión del artefacto: `3.0-bloque3` (versionCode 3) · Etiqueta del repositorio: `bloque-3`

Este documento describe qué protege Gymit, con qué y contra quién, y también lo que decidimos **no** proteger. Está escrito para el grupo que nos auditará en el Bloque IV, que trabajará con el APK de publicación y con este documento, sin el código y sin poder preguntarnos. Todo lo que se afirma aquí está medido sobre el **artefacto publicado**, no sobre el proyecto, salvo donde se dice lo contrario.

La descripción funcional de la aplicación (pantallas, arquitectura, flujo de cada operación) está en la memoria del bloque (`docs/MEMORIA_BLOQUE3.md`, apartado 1). Cómo ponerla en marcha está en `docs/PUESTA_EN_MARCHA.md`.

---

## 1. Aplicación y modelo de amenazas

### 1.1 Qué es Gymit

Gymit es el carné digital de un gimnasio. Son dos aplicaciones y un backend:

- **App del socio** (`es.uma.seguridad.gymit`): el socio inicia sesión, se hace un selfie en el alta, consulta su historial de entradas y su perfil y, sobre todo, enseña en el torno un **pase QR firmado** que cambia cada 30 segundos.
- **App del torno** (`es.uma.seguridad.gymit.torno`): un móvil fijo en la entrada, manejado con una cuenta de personal, que lee el QR con la cámara y **pregunta al servidor** si deja pasar.
- **Backend** (`backend/servidor.py`): el backend común de la asignatura ampliado por nosotros. Solo HTTPS. Guarda la clave pública del móvil de cada socio y es quien decide si un pase es válido.

### 1.2 Activos

| Activo | Dónde vive | Por qué importa |
|---|---|---|
| **Clave privada que firma los pases** (`gymit_pase`) | Android Keystore del móvil del socio, no exportable | Es la credencial de acceso: quien firme con ella entra en el gimnasio como el socio |
| Token de sesión del socio | Cifrado en `shared_prefs/sesion.xml`; en claro sólo en la memoria del proceso | Da acceso al historial y al perfil por la API |
| Credenciales (usuario y contraseña) | No se guardan; viajan una vez por TLS al iniciar sesión | Permiten vincular un móvil nuevo a la cuenta |
| Historial de entradas | Servidor y copia local cifrada (`databases/gymit.db`) | Revela a qué hora entra el socio |
| Selfie del alta | Cifrado en `files/selfie/<sha256(usuario)>.bin` | Dato biométrico en sentido amplio (cara) |
| Perfil (nombre, correo, DNI) | Sólo en el servidor; se muestra en pantalla | Datos personales |
| Token del personal del torno | Cifrado en `shared_prefs/sesion_torno.xml` del torno | Permite validar pases y leer el registro de accesos |
| Clave de firma del grupo (`claves-grupo.jks`) | Fuera del repositorio (custodia en 4.1) | Quien la tenga publica actualizaciones de Gymit |

### 1.3 Adversarios elegidos

1. **El socio que presta, revende o falsifica su acceso.** Pasa una captura del QR, deja el móvil a otro o fabrica un QR a nombre de otro socio. Lo frenan: el QR caduca en 30 s, cada nonce sirve una sola vez (lo comprueba el servidor), el QR va **firmado** con una clave que sólo existe en su móvil y sólo firma tras su huella, y `FLAG_SECURE` en la pantalla del pase.
2. **Alguien con acceso físico al móvil** (pareja, compañero de piso, quien lo encuentra). Busca el historial, el selfie, el token o generar un pase. Lo frenan: el cifrado de todo lo que se guarda con claves del Keystore, la huella para abrir la sesión y para firmar pases, `allowBackup=false` con reglas que excluyen todo, y que el artefacto no es depurable (`run-as` falla).
3. **Un atacante en la wifi del gimnasio.** Intercepta el acceso para robar credenciales o tokens, o modifica respuestas. Lo frenan: TLS obligatorio (no hay tráfico en claro en ningún dominio) y anclaje de la clave del servidor.
4. **Un usuario curioso o malicioso contra la API.** Con su propio token pide datos de otros socios o funciones del personal. Lo frena la **autorización en el servidor**: cada entrada se busca sólo entre las del propio usuario, y las rutas del personal exigen el rol.
5. **Una app maliciosa instalada en el mismo móvil.** Lanza el enlace profundo o los componentes exportados. Lo frenan: sólo hay un componente nuestro exportado (la actividad principal, que tiene que estarlo), lo que llega por el enlace se valida y pasa siempre por la huella, y el servidor comprueba la propiedad.
6. **Quien reempaqueta la app** (decompila, modifica y vuelve a firmar) para distribuir una copia. Lo encarecen R8 y la comprobación de firma (4.6), que impide a una copia vinculada con otra clave registrar el móvil.

### 1.4 Adversarios descartados, y por qué

| Descartado | Por qué |
|---|---|
| Dispositivo del socio con privilegios totales (root) controlado por un atacante | Puede leer la memoria del proceso (token y datos descifrados) y engañar a la interfaz. Lo que **no** puede es extraer las claves del Keystore. Defenderse de verdad exigiría atestación de integridad del dispositivo (Play Integrity), que no aplicamos |
| Atacante con un certificado de una CA del sistema para `localhost` | Ninguna CA pública emite para `localhost`, el backend sólo escucha en 127.0.0.1 y, aun así, el anclaje exige nuestra clave |
| Ataques físicos al hardware (extracción del TEE, canal lateral) | Fuera del alcance de la asignatura |
| Compromiso del servidor | El backend es docente (datos en memoria, una instancia). Si cae, cae la validación de pases; se declara en 5 |
| El propio personal del gimnasio abusando del torno | El torno es de confianza para abrir la puerta; lo que no puede es fabricar entradas firmadas a nombre de un socio |

---

## 2. Datos en reposo (P3.1)

### 2.1 Las tres claves

Todas las crea el **Android Keystore** (`AndroidKeyStore`) y no salen de él. En ninguna línea del código aparece el material de una clave: sólo alias, propósitos y condiciones (`datos/Cripto.kt`).

| Alias | Algoritmo | Qué protege | Condición de uso | Se invalida con una huella nueva |
|---|---|---|---|---|
| `gymit_sesion` | AES-256-GCM | Token, usuario, nombre y rol (un solo campo) | **Huella (BIOMETRIC_STRONG) en cada operación**, ligada al cifrador por `CryptoObject` | Sí |
| `gymit_datos` | AES-256-GCM | Selfie y copia local del historial | Terminal desbloqueado (`setUnlockedDeviceRequired`) | No |
| `gymit_pase` | ECDSA P-256 / SHA-256 | Autenticidad del pase QR | Huella (BIOMETRIC_STRONG) en los **últimos 120 s** | Sí |

En el torno hay una cuarta, `gymit_torno_sesion` (AES-256-GCM, sin condición de usuario), que cifra el token del personal: el torno es un aparato desatendido y no hay nadie que ponga el dedo.

Las dos claves sin huella (`gymit_datos` y `gymit_torno_sesion`) las gestiona `comun/.../seguridad/CifradoLocal.kt`, común a las dos apps. Como la condición de uso de una clave se fija al crearla y no se puede cambiar, forma parte de su nombre real en el Keystore: `gymit_datos` se guarda como `gymit_datos.desbloqueado`. Así, pedir el mismo alias con otra condición daría otra clave, en lugar de usar en silencio la que ya había.

### 2.2 Qué se cifra y cómo

- **Sesión.** `token\0usuario\0nombre\0rol` se cifra **de una vez** (una operación = una huella) y se guarda como `nonce:cifrado` en base64 en `shared_prefs/sesion.xml`. Al guardar y al abrir, el cifrador se entrega a `BiometricPrompt` y sólo vuelve utilizable si la huella es buena: saltarse la pantalla de la huella no sirve de nada, porque al otro lado no hay datos descifrados. La sesión se abre con la huella **en cada arranque de la app**, en **cada enlace que llega de otra app** (aunque Gymit ya esté abierta) y **al volver a la app tras más de 2 minutos fuera de ella**. Sobrevive en memoria a un cambio de configuración (girar, modo oscuro). Al bloquearse, las pantallas sueltan lo que tenían descargado o descifrado (historial, detalle, perfil, selfie).
- **Historial local** (Room, `gymit.db`). `titulo` y `contenido` van cifrados por campo con `gymit_datos`; `propietario` es el SHA-256 del usuario, no el usuario; `fecha` queda en claro porque la consulta ordena por ella (declarado en 5).
- **Selfie.** El JPEG se cifra entero (nonce de 12 bytes + texto cifrado con etiqueta) y el nombre del fichero es el SHA-256 del usuario. Se escribe en un temporal y se renombra, para que nunca quede un fichero a medias.
- **Nonces.** Los genera el Keystore en cada `init()`; no se fijan ni se reutilizan. GCM con etiqueta de 128 bits: un paquete alterado no se descifra (`AEADBadTagException`) y se descarta.

### 2.3 Qué pasa en los caminos no felices

| Situación | Comportamiento |
|---|---|
| El móvil no tiene huella | Se comprueba **antes** de enviar la contraseña (`BiometricManager`): no se inicia sesión, no se crea ninguna clave y la app explica cómo registrar una huella. Nunca se guarda nada en claro |
| Se registra una huella nueva | `gymit_sesion` y `gymit_pase` quedan invalidadas (`KeyPermanentlyInvalidatedException`): se descarta la sesión y, con ella, la copia local, el selfie y las tres claves; hay que volver a entrar, lo que vuelve a vincular el móvil, y la pantalla de acceso explica por qué. Un fallo pasajero del Keystore no borra nada: se avisa y se reintenta |
| Falla algo a mitad del inicio de sesión (p. ej. el registro de la clave) | Se revoca en el servidor el token recién emitido y se destruye la clave del pase: no queda nada a medias |
| Paquete alterado o malformado en disco | GCM no lo descifra, o ni siquiera se puede preparar el descifrado (base64 o nonce no válidos); se descarta (sesión, fila del historial o selfie) y, si es la sesión, se explica en el acceso |
| Fallo pasajero del Keystore (terminal recién bloqueado, servicio ocupado) | No se borra nada: se avisa o se devuelve vacío y se reintenta. Sólo se descarta lo que no se arregla reintentando |
| La huella no funciona (sensor averiado, bloqueo por intentos) | La pantalla «Abre Gymit» ofrece «Entrar con mi contraseña»: se renuncia a la sesión guardada (se borra todo lo local) y se vuelve al acceso. No rebaja la seguridad: sólo da la pantalla de acceso |
| Cierre de sesión | Se revoca el token en el servidor, se borran el selfie y la copia local, y se **destruyen las tres claves**: cualquier resto cifrado queda irrecuperable |

### 2.4 Inventario de datos sensibles

El inventario empezado en la P2.2, con la columna de protección completa (P3.1, 6.2): para cada dato, el control aplicado, contra qué adversario protege y qué queda fuera de su alcance.

| Dato | Dónde está | Control aplicado | Protege contra | Queda fuera |
|---|---|---|---|---|
| Clave que firma los pases | Keystore (`gymit_pase`) | No exportable; firma sólo con huella en los últimos 120 s; se invalida con una huella nueva | Quien copie el almacenamiento o tenga el móvil bloqueado; quien fabrique un QR para otro socio | Quien coja el móvil en la ventana de 120 s tras la huella |
| Token de sesión, usuario, nombre y rol | `sesion.xml` cifrado (`gymit_sesion`) | AES-GCM con huella en cada uso | Ladrón con el terminal, copia del almacenamiento, `run-as` | La memoria del proceso con la app abierta; root sobre la app abierta |
| Contraseña | No se guarda | Sólo viaja por TLS al iniciar sesión | — | Quien la conozca puede vincular otro móvil (5) |
| Historial de entradas | `gymit.db`, `titulo`/`contenido` cifrados (`gymit_datos`) | AES-GCM por campo; propietario como SHA-256; se borra al cerrar sesión | Copia del almacenamiento, terminal bloqueado, copias de seguridad | La fecha en claro; quien use el móvil desbloqueado con la app abierta |
| Selfie | `files/selfie/<sha256>.bin` cifrado (`gymit_datos`) | AES-GCM; nombre opaco; se borra al cerrar sesión | Copia del almacenamiento, terminal bloqueado, copias de seguridad | La imagen descifrada en memoria mientras se muestra |
| Perfil (DNI, correo) | Sólo en el servidor | TLS; el servidor sólo devuelve el del propio usuario; `FLAG_SECURE` en pantalla | Red, otros socios con su token, capturas | Lo que se ve en pantalla (foto con otro móvil) |
| Token del personal (torno) | `sesion_torno.xml` cifrado (`gymit_torno_sesion`) | AES-GCM sin condición de usuario | Copia del almacenamiento del torno | Quien tenga el torno encendido en la mano |

### 2.5 Comprobado sobre el artefacto publicado (emulador API 37, 07/12/2026)

- `adb shell run-as es.uma.seguridad.gymit` → `package not debuggable`.
- Con `adb root`, `sesion.xml` contiene sólo `<string name="datos">nonce:cifrado</string>`; las filas de `gymit.db` llevan `titulo` y `contenido` en base64 opaco y el propietario como resumen; en `files/` no hay ningún JPEG.

---

## 3. Datos en tránsito (P3.2)

### 3.1 Política de red

Declarativa, en `network_security_config.xml` (igual en la app y en el torno). La aplica el sistema a **cualquier** conexión de la app, la hayamos escrito nosotros o una biblioteca.

**Qué se prohíbe y qué se acepta en la variante publicada** (`src/main/res/xml/`):

- `base-config`: `cleartextTrafficPermitted="false"` y sólo las autoridades del **sistema**, nunca las que instale el usuario. Un proxy con su propia CA no ve nada.
- `domain-config` para `localhost`: tráfico en claro prohibido y un `pin-set` con dos resúmenes SHA-256 de clave pública (3.2).
- El manifiesto ya no declara `usesCleartextTraffic`.

**Cómo se separan las excepciones de desarrollo.** Hay una sola excepción, la CA del laboratorio del grupo (`ca_gymit.crt`), y vive **sólo en la variante de depuración**: `src/debug/res/xml/network_security_config.xml` es la misma política más un bloque `<debug-overrides>` con esa CA, y el propio certificado está en `src/debug/res/raw/`. Así no llega al artefacto publicado ni siquiera como recurso (`aapt2 dump resources` no muestra ningún `raw/`). Nunca se confía en el almacén de certificados del usuario, ni en depuración.

**La consecuencia, buscada:** el artefacto publicado **no conecta con el backend de prácticas**, porque su certificado lo emite una CA de laboratorio en la que la variante publicada no confía. El funcionamiento se prueba con la variante de depuración y la auditoría se hace sobre la de publicación (P3.3, paso 1). Por eso el paquete incluye los dos APK (`PUESTA_EN_MARCHA.md`).

La app habla con `https://localhost:8443/`. El puerto del ordenador llega al móvil con `adb reverse tcp:8443 tcp:8443`, en el emulador y en un móvil por USB. Elegimos `localhost` y no la IP de la red local porque así la dirección, el `<domain>` y el certificado no cambian cuando el router reparte otra IP (el problema del apartado 3.1 de la P3.3).

El backend sólo sirve por TLS 1.2 o superior. Sin certificado no arranca: no existe modo en claro.

### 3.2 Decisión sobre el anclaje

**Se ancla la clave pública del servidor, no el certificado**, y con una clave de **reserva**:

| Pin | Clave | Estado |
|---|---|---|
| `cbkr6T7yMpcTaKpbYReVeBTwvYrsjEOeWk9ywoD0nJk=` | `backend/certs/servidor.key` | ACTUAL, en uso |
| `53py48jVL3uXfEn45x4WPgoXeFXGChylMhJExVoVMdg=` | `backend/certs/reserva.key` | RESERVA, generada y guardada sin usar |

- Anclar la clave y no el certificado permite **renovar el certificado** (otra caducidad, otro nombre) sin publicar otra versión de la app: `generar_certificado.sh` reutiliza la clave.
- El pin de reserva permite **cambiar de clave** si la actual se compromete, también sin publicar otra versión.
- El `pin-set` caduca el **31/12/2027**. A partir de ahí sólo queda la validación de la cadena: preferimos que una app sin actualizar siga funcionando con menos garantías a que deje de funcionar para siempre. Es una decisión, no un olvido.
- **No hay `CertificatePinner` de OkHttp.** Un segundo anclaje en código sería otro sitio que mantener y, si quedara a medias, el artefacto llevaría un anclaje muerto que confundiría a quien lo audite. El único anclaje en vigor es el declarativo.

### 3.3 ¿Anclaje en la versión de producción? Decisión razonada

**Sí, aplicamos anclaje en producción, de la clave y con reserva.** El valor de lo que viaja lo justifica: por este canal pasan la contraseña al iniciar sesión, el token (que da acceso al historial y al DNI), la clave pública que vincula el móvil a la cuenta y, en el torno, la decisión de abrir la puerta; quien pudiera interponerse con un certificado emitido por cualquier CA del sistema podría vincular su propio móvil a la cuenta de un socio. El certificado del servidor lo administra el propio grupo, que es quien genera las claves, y se renueva cada 825 días; como anclamos la **clave** y no el certificado, renovarlo no exige tocar la app. El riesgo del anclaje es quedarse sin servicio si la clave se compromete o se pierde y hubiera que publicar una versión de urgencia; lo cubrimos con la **clave de reserva** ya anclada (se rota sin publicar nada) y con la caducidad del `pin-set`. Y nuestros usuarios se actualizan con relativa rapidez: es la app que abren cada vez que van al gimnasio, de modo que una versión nueva se difunde en días, no en meses.

### 3.4 Procedimiento de rotación

Todo con el backend parado y desde `backend/`:

1. **Renovar el certificado** (caduca, o hace falta otro nombre o IP): `./generar_certificado.sh` o `EXTRA=<ip> ./generar_certificado.sh`. Reutiliza `servidor.key`: los pines no cambian y la app no se toca.
2. **Cambiar de clave** (la actual está comprometida): `ROTAR=1 ./generar_certificado.sh`. La reserva pasa a ser la clave del servidor y se genera una reserva nueva. Las apps ya instaladas siguen funcionando, porque ya llevaban ese pin. Después hay que publicar una versión con los dos pines nuevos que imprime el guion (el nuevo ACTUAL es el antiguo RESERVA).
3. **Cambiar de CA del laboratorio**: sólo afecta a la variante de depuración (`src/debug/res/raw/ca_gymit.crt`). En producción, con un certificado de una CA pública, cambiar de autoridad no afecta al anclaje, porque se ancla la clave del servidor.

### 3.5 Comprobado

- **Variante de depuración** contra el backend en TLS: inicio de sesión, vinculación del móvil, historial y validación de pases en el torno, correctos. La validación de punta a punta del torno está automatizada en `torno/src/androidTest/.../ValidacionPaseTest.kt` (pase bueno concedido; repetido, firmado por otra clave, caducado y QR ajeno, denegados).
- **Variante publicada**: el `network_security_config` del artefacto no tiene `debug-overrides` ni anclas propias y el APK no contiene ningún recurso `raw/`. El inicio de sesión contra el backend de prácticas falla con un error de conexión genérico, que es lo esperado.
- `curl https://localhost:8443/...` sin `--cacert` falla (certificado no confiable); `curl http://localhost:8443` no recibe respuesta: no hay HTTP.

### 3.6 Lo que el canal no protege

| Qué | Por qué TLS no lo cubre |
|---|---|
| El contenido de las respuestas, una vez en el móvil | TLS protege el tránsito; lo que llega queda en la memoria del proceso (y lo que se guarda, cifrado: apartado 2) |
| Los metadatos de la conexión | Quien observa la red ve que hay tráfico con el servidor, cuándo y cuánto (tamaños, horarios), aunque no el contenido |
| La autorización en el servidor | Un canal perfecto no impide que un socio con su propio token pida datos ajenos. En el backend común eso era posible (IDOR de `/api/elementos/{id}`); lo hemos corregido en el servidor (5, punto 10), no en el canal |
| Un dispositivo comprometido | Con root se puede instrumentar la app y leer los datos antes de cifrarlos o después de descifrarlos |
| El servidor de prácticas | Datos en memoria y una sola instancia (5, punto 8) |

---

## 4. Superficie y endurecimiento (P3.3)

### 4.1 Firma del artefacto y custodia de la clave

- El APK de publicación se firma con la **clave del grupo**: `claves-grupo.jks`, alias `grupo`, RSA 3072, validez de 10 años, PKCS12.
  `apksigner` → `CN=Gymit grupo K, OU=Seguridad en Entornos Moviles, O=Universidad de Malaga, L=Malaga, ST=Malaga, C=ES`, SHA-256 del certificado `f7e67c9505c74499ca724623091348af2aff02f0e53409e1644606b9496106e6`. Esquema v2.
- **Artefacto reproducible.** Sin la revisión de git (`vcsInfo`) ni el bloque de dependencias cifrado para Play (`dependenciesInfo`), dos compilaciones del mismo código dan el mismo APK, bit a bit. Comprobado reconstruyendo desde un `git archive` de la etiqueta `bloque-3`: mismo SHA-256 que el entregado.
- `claves-grupo.jks` y `claves.properties` están en `.gitignore` y **no aparecen en ningún commit** (`git log --all --name-only | grep -E "jks|claves.properties"` no devuelve nada). Quien clone el repositorio construye la variante de publicación igualmente, sin firmar.
- **Custodia:**
  - **Quién la guarda y dónde:** Alberto Bartolomé Iruela, en su equipo, fuera del repositorio. Junto a ella, y con la misma custodia, `backend/certs/ca.key` y `backend/certs/reserva.key`.
  - **Si esa persona falta el día de la entrega:** hay una copia del almacén y de las dos claves del backend, cifrada, en la carpeta compartida del grupo; cualquiera de los cuatro puede firmar.
  - **La contraseña** está en el gestor de contraseñas compartido del grupo; no está en el chat ni sólo en la cabeza de una persona.

### 4.2 Manifiesto del artefacto: lo que escribimos y lo que no

**App del socio.** Escribimos 2 permisos; el artefacto declara 5 (las dependencias añadían 4 y retiramos 1).

| Permiso | De dónde viene | Justificación |
|---|---|---|
| `INTERNET` | Nuestro | Hablar con el backend |
| `CAMERA` | Nuestro | El selfie en directo del alta (CameraX); se pide sólo al pulsar «Hacerme el selfie», y sin él el resto funciona |
| `USE_BIOMETRIC` | `androidx.biometric:1.1.0` | Abrir la sesión y desbloquear el pase con la huella |
| ~~`USE_FINGERPRINT`~~ | `androidx.biometric:1.1.0` | **Retirado** con `tools:node="remove"`: es el predecesor obsoleto que la biblioteca sólo usa en Android ≤ 9, y con `minSdk` 30 no se usaría nunca. Pedir un permiso no es usarlo |
| `ACCESS_NETWORK_STATE` | `androidx.media3:media3-common:1.9.0`, que arrastra CameraX | No lo usamos; es un permiso normal sin datos personales. Se deja y se declara aquí |
| `es.uma.seguridad.gymit.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | `androidx.core:1.19.1` | Lo genera AndroidX para proteger receptores registrados en ejecución. Es un permiso con nuestro nombre de paquete que nadie del grupo escribió |

Componentes: escribimos 1; el artefacto tiene 5 y **2 exportados**.

| Componente | Exportado | Justificación |
|---|---|---|
| `MainActivity` (nuestro) | Sí | Lanzador y enlace profundo `gymit://entrada/{id}`: tiene que estarlo. Lo que entra se valida (4.3) |
| `androidx.profileinstaller.ProfileInstallReceiver` | Sí | Protegido por `android.permission.DUMP`, que sólo tiene el sistema |
| `androidx.startup.InitializationProvider` | No | Inicialización de AndroidX (emoji2, lifecycle) |
| `androidx.camera.core.impl.MetadataHolderService` | No | Configuración de CameraX |
| `androidx.room.MultiInstanceInvalidationService` | No | Interno de Room |

Banderas: `android:debuggable` no aparece; `allowBackup=false`; `networkSecurityConfig`, `dataExtractionRules` y `fullBackupContent` apuntan a `xml/network_security_config`, `xml/data_extraction_rules` y `xml/backup_rules` (comprobado resolviendo los identificadores con `aapt2 dump resources`, que además no muestra ningún recurso `raw/`: la CA del laboratorio no viaja en el artefacto). Las `PreviewActivity` y `ComponentActivity` de las herramientas de Compose **no** llegan a publicación (son `debugImplementation`).

**App del torno.** 2 permisos propios (`INTERNET`, `CAMERA`, imprescindible para leer el QR) más `ACCESS_NETWORK_STATE` y el `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`; exportados, su `MainActivity` (lanzador, sin enlaces) y el `ProfileInstallReceiver`. `allowBackup=false`, misma configuración de red.

### 4.3 Entradas desde fuera: el enlace profundo

`gymit://entrada/{id}`, probado con el artefacto publicado y las seis entradas de la P3.3 (`2`, `999999`, `../../etc/passwd`, `-1`, `99999999999999999999` y `4`, que es una entrada de otro socio):

- **Sin la sesión abierta, ninguna pasa de la pantalla de la huella.** Y cada llamada externa vuelve a bloquear la sesión, también con Gymit abierta: la actividad es `singleTask`, así que un enlace con la app abierta llega por `onNewIntent` (no apila otra instancia) y bloquea la sesión. La huella se pide **en cada invocación, una sola vez**: `MainActivity` guarda el enlace, se lo quita a Navigation (que, con `FLAG_ACTIVITY_NEW_TASK`, relanzaría la tarea) y lo abre la navegación después de la huella, sólo si encaja con `gymit://entrada/{id}`. Si no había ninguna sesión, el enlace espera: se abre encima del alta o del pase después de que el socio inicie sesión y ponga el dedo.
- Con la huella: `2` abre el detalle; `999999` llega al servidor y da 404; `-1` **no llega al servidor** (el repositorio exige `1..999999999`); `4` llega al servidor y da 404 porque **el servidor sólo busca entre las entradas del propio socio** (el IDOR del backend común está cerrado); `../../etc/passwd` y el número que no cabe en un `Int` los descarta la navegación (`NavType.IntType`) antes de llegar a nuestro código.
- En ningún caso se cerró la app (sin líneas `FATAL` de `AndroidRuntime`).
- El mensaje de error es el mismo para «no existe», «es de otro» y «no válido», y el título de la pantalla no muestra el valor recibido.

No hay componentes que reenvíen Intents ni `PendingIntent` propios. El único Intent que lanza la app es el de abrir los ajustes de la **propia** app (`ACTION_APPLICATION_DETAILS_SETTINGS` con nuestro paquete) cuando el socio ha denegado la cámara dos veces; no lleva datos que vengan de fuera.

### 4.4 Las cinco fugas que no se cierran cifrando

| Fuga | Estado | Cómo se comprobó |
|---|---|---|
| **Pantalla** (recientes y capturas) | Cerrada donde hay datos | `FLAG_SECURE` ya no se pone en toda la ventana: lo pone `VentanaSegura()` en el pase, el historial, el detalle, el perfil y el alta, y lo quita al salir. La pantalla de acceso y la de la huella quedan capturables. Con el detalle abierto, `KEYCODE_HOME` y `KEYCODE_APP_SWITCH`: la miniatura sale en blanco. No protege de una foto hecha con otro móvil ni de un servicio de accesibilidad |
| **Registros** | Cerrada | Todo pasa por `Registro`: `d` y `w` sólo escriben si `BuildConfig.DEBUG`; `error` escribe siempre, pero **sólo el tipo** de la excepción (p. ej. `E Repositorio: IOException`), nunca su mensaje, que puede llevar host, certificado o cuerpo. El interceptor de OkHttp sólo existe en depuración y en `BASIC`. Sobre el artefacto publicado, `adb logcat` con filtro `okhttp`, `Repositorio` o `SesionLocal` durante el inicio de sesión y la carga del historial: **cero líneas**. `RespuestaLogin` y `PeticionLogin` sobrescriben `toString()` para que el token y la contraseña no salgan aunque alguien registre el objeto. Las excepciones deliberadas son la etiqueta `RESILIENCIA` (4.6) y el tipo de una excepción inesperada |
| **Copias de seguridad** | Cerrada en los dos canales | `allowBackup="false"` cierra la copia en la nube; la **transferencia entre terminales** la cierra la sección `<device-transfer>` de `data_extraction_rules.xml` (Android 12+), que excluye `sharedpref`, `database`, `file`, `root` y `external`; `backup_rules.xml` hace lo mismo para Android 11. Declarado y verificado en el manifiesto del artefacto; **no verificado mediante una restauración real**. Además, aunque algo viajara, iría cifrado con claves que no salen del móvil |
| **Portapapeles** | No aplica | La app **no escribe** en el portapapeles: `grep -rnE "Clipboard\|setPrimaryClip\|SelectionContainer\|Composable"` devuelve decenas de `Composable` (control positivo) y ninguna de las otras. Como no hay `SelectionContainer`, el usuario tampoco puede seleccionar y copiar textos de la app |
| **Notificaciones** | No aplica | Ni la app ni el torno emiten notificaciones (no hay `NotificationManager` ni `NotificationCompat` en el código) |

### 4.5 Reducción y ofuscación

R8 activo sobre **toda** la aplicación (`optimization { enable = true }`, sin `packageScope`), con las reglas por omisión de la plataforma y las nuestras en `app/src/main/keepRules/reglas.keep`, cada una con su motivo.

| Medida | Sin reducir | Reducido |
|---|---|---|
| Tamaño del APK | 57,9 MB (57 895 666 B) | 4,9 MB (4 915 568 B) |
| Clases tras decompilar con jadx | 22 858 | 4 339 |
| Reglas aplicadas (`configuration.txt`) | — | 182 directivas, de las que 4 son nuestras |

**Lo que la ofuscación no oculta** (medido decompilando el APK reducido):

- `es.uma.seguridad.gymit.MainActivity` conserva su nombre (`mapping.txt`: se mapea sobre sí misma), porque el sistema la instancia por nombre desde el manifiesto. Además, R8 ha **integrado la medida de resiliencia dentro de `MainActivity`**: la comprobación está en la única clase con nombre legible. Ofuscar encarece entender el código, no encontrar la puerta.
- Las cadenas siguen enteras: `https://localhost:8443/`, `gymit://entrada/{id}`, las rutas de la API (`api/dispositivo`...), los alias del Keystore (`gymit_sesion`, `gymit_pase`), los textos de la interfaz, la etiqueta `RESILIENCIA` y el resumen esperado del certificado.
- Los nombres de los campos del JSON siguen legibles dentro de los serializadores generados, aunque las clases del modelo estén renombradas (`RespuestaLogin` → `ul2`).
- `seeds.txt` lista 1 875 líneas de clases y miembros conservados.

`mapping.txt` no sale del ordenador de quien construye y no se entrega.

### 4.6 Medida de resiliencia: comprobación de la firma

- **Qué hace.** Al arrancar, `Resiliencia.comprobar()` calcula el SHA-256 del certificado con el que está firmado el APK instalado y lo compara con el del grupo. Si no coincide, en publicación **la app se niega a vincular el móvil** (no genera la clave del pase ni la registra en el servidor), así que una copia reempaquetada no puede producir pases válidos. Registra el resultado con la etiqueta `RESILIENCIA` también en publicación, para poder observarla.
- **Contra quién.** Contra quien distribuye una copia modificada de Gymit (por ejemplo, para capturar credenciales) y espera que funcione como la original.
- **Validada con positivo y negativo.** El artefacto oficial registra `Firma correcta`. Como el artefacto de publicación no confía en la CA del laboratorio (3.1), a las copias de estas pruebas se les añadió además esa CA (un recurso y una línea en `network_security_config.xml`), para que lo único que las separase del backend de prácticas fuese la comprobación de la firma. El mismo APK **sólo refirmado** con otra clave registra `FIRMA DISTINTA DE LA ESPERADA` con los dos resúmenes; el inicio de sesión falla con un error genérico y el servidor sólo ve `login` y `logout`, sin `dispositivo`.
- **Cuánto cuesta eludirla, medido.** La eludimos nosotros: `apktool d`, sustituir en `MainActivity.smali` el resumen esperado por el de una clave propia (se encuentra buscando la cadena de 64 caracteres hexadecimales, o la etiqueta `RESILIENCIA`), `apktool b`, `zipalign` y `apksigner`. El proceso mecánico tardó **18 s** la primera vez y **8 s** al repetirlo sobre el artefacto definitivo, ya con las órdenes preparadas (**9 s** añadiendo también la CA del laboratorio); sabiendo dónde mirar, la búsqueda es inmediata. La copia parcheada registra `Firma correcta` y, con la CA añadida, vincula el móvil (`POST /api/dispositivo` → 204). Estimamos que **10–20 minutos** para alguien con práctica que no conozca el código.
- **Qué pasaría si la eludiesen.** Tendrían una copia que funciona como la original y que el servidor no distingue. Lo que **no** obtendrían es la credencial de un socio existente: la clave del pase la genera el Keystore del móvil en el que se instala la copia, y el socio tendría que iniciar sesión en ella. Por eso esta medida no protege el activo principal; lo protege el Keystore.
- **Su precio.** El artefacto anuncia en el registro que la medida existe, su etiqueta y, cuando falla, los dos resúmenes que compara. No hay regla `-keep` para `Resiliencia`: ponerla escribiría su nombre en claro.
- **Por qué ésta y no las otras dos.** La detección de root da falsos positivos en el emulador (las imágenes se compilan con claves de prueba) y la de instrumentación no protege nada que no proteja ya el Keystore.

### 4.7 Inventario de dependencias

| Cifra | Valor |
|---|---|
| Dependencias declaradas en `app/build.gradle.kts` | 26 (`implementation` y `ksp`; sin contar las de pruebas ni las de depuración) |
| Artefactos distintos en `releaseRuntimeClasspath` | 336 (orden de magnitud, no censo: la expresión cuenta también restricciones y versiones repetidas) |
| Versiones abiertas (`+`, `latest.release`, rangos) en `gradle/libs.versions.toml` | Ninguna: todas fijas |
| La que nos hizo mirar dos veces | `androidx.media3:media3-common`, que no elegimos (la arrastra CameraX) y añade `ACCESS_NETWORK_STATE`; y `androidx.profileinstaller`, que añade el único componente exportado que no es nuestro |

Las dependencias propias del Bloque III son `androidx.biometric:biometric:1.1.0`, `androidx.fragment:fragment-ktx:1.8.5` y `androidx.lifecycle:lifecycle-process:2.11.0` (para bloquear la sesión al pasar a segundo plano; ya estaba en el classpath como transitiva). No hay SDK de publicidad, analítica ni telemetría.

### 4.8 Lista de verificación

| Punto | Estado | Justificación o riesgo asumido |
|---|---|---|
| El artefacto se firma con la clave del grupo, no con la de depuración | Cumplido | `apksigner`: CN=Gymit grupo K, SHA-256 `f7e67c95…6106e6` (4.1) |
| El artefacto publicado no declara `android:debuggable` | Cumplido | No aparece en `aapt2 dump xmltree`; `run-as` responde «package not debuggable» |
| El artefacto publicado no lleva anclas de confianza de laboratorio | Cumplido | La CA del laboratorio sólo está en `src/debug/` (`debug-overrides`); el artefacto no tiene `debug-overrides` ni recursos `raw/`. Por eso no conecta con el backend de prácticas: el funcionamiento se prueba con la variante de depuración (3.1) |
| Ningún componente innecesario está exportado | Cumplido | 2 exportados: `MainActivity` (lanzador y enlace) y `ProfileInstallReceiver` (protegido por `DUMP`) (4.2) |
| Cada permiso tiene justificación en una frase | Cumplido | Tabla de 4.2, incluidos los que añaden las dependencias; `USE_FINGERPRINT` se retiró por no usarse |
| El manifiesto fusionado del artefacto se ha revisado entero | Cumplido | `aapt2 dump xmltree` y `manifest-merger-release-report.txt`, con el origen de cada elemento ajeno (4.2) |
| Las entradas por Intent y enlace profundo se validan y se han probado con datos anómalos | Cumplido | Seis entradas, dos rondas, ningún cierre inesperado; rango en el cliente y propiedad en el servidor (4.3) |
| Ningún componente reenvía Intents sin comprobar destino | No aplica | No hay componentes que reenvíen Intents; el único que se lanza es explícito, a los ajustes de la propia app (4.3) |
| Los testigos de acción son inmutables y con destino explícito | No aplica | La app no crea `PendingIntent` (no hay notificaciones, alarmas ni widgets) |
| Las copias de seguridad están controladas, en las dos versiones de las reglas | Cumplido | `allowBackup=false` + `cloud-backup` y `device-transfer` en `data_extraction_rules.xml` + `backup_rules.xml`. Verificado en el manifiesto del artefacto, no con una restauración real (4.4) |
| No hay registros con información sensible en la versión publicada | Cumplido | Cero líneas de `okhttp`/`Repositorio`/`SesionLocal` en publicación durante el uso normal; sólo quedan `RESILIENCIA` y, ante un fallo inesperado, el tipo de la excepción, sin mensaje (4.4, 4.6) |
| Las pantallas sensibles no aparecen en la vista de recientes | Cumplido | `VentanaSegura()` en pase, historial, detalle, perfil y alta; miniatura en blanco (4.4) |
| El portapapeles y las notificaciones se han revisado, aunque sea para declarar que no aplican | Cumplido (no aplican) | Búsqueda con control positivo; ni portapapeles ni `SelectionContainer` ni notificaciones (4.4) |
| Las dependencias tienen versión fija y están inventariadas | Cumplido | Catálogo de versiones sin versiones abiertas; inventario en 4.7 |
| La reducción de código está activa y cada regla de conservación tiene su motivo escrito | Cumplido | 57,9 MB → 4,9 MB; 22 858 → 4 339 clases; 4 reglas con su motivo en `reglas.keep` (4.5) |
| La medida de resiliencia está documentada con su límite y con el tiempo medido | Cumplido | Comprobación de firma; eludida en 8–18 s de proceso mecánico; estimación de 10–20 min (4.6) |

---

## 5. Riesgos asumidos

Lo que decidimos no proteger, o proteger sólo en parte, y por qué. Un hallazgo que esté en esta lista es una decisión, no un descuido.

1. **El token y los datos descifrados están en la memoria del proceso** mientras la app está abierta. El cifrado protege el disco, no el proceso. Con root o con un depurador sobre un artefacto depurable se pueden leer.
2. **La clave de datos (`gymit_datos`) no pide huella**, sólo terminal desbloqueado. Con el móvil desbloqueado y la app abierta, quien tenga el móvil ve el historial y el selfie (como ve cualquier otra app abierta). Pedir el dedo en cada lectura haría la app inutilizable.
3. **La clave del pase firma durante 120 s tras la huella, y la sesión sigue abierta si se sale de la app menos de 2 minutos.** Quien coja el móvil desbloqueado en esa ventana puede enseñar el pase del socio o ver sus datos. A cambio no se pide el dedo cada 30 s ni cada vez que se cambia de app un momento.
4. **La fecha de las entradas va en claro** en la copia local, para poder ordenar. Revela qué días hubo entradas, no a qué hora ni dónde (eso va cifrado). El número de filas y la forma de la tabla también se ven (cifrado por campos, no SQLCipher).
5. **Vinculación del móvil con sólo la contraseña.** Iniciar sesión en otro móvil registra una clave nueva y desvincula la anterior. Quien conozca la contraseña de un socio puede llevarse su pase a otro móvil. No hay segundo factor ni aviso al móvil anterior.
6. **No hay atestación de la clave (Key Attestation) ni de integridad del dispositivo.** El servidor acepta cualquier clave P-256 que le registre un socio autenticado; no comprueba que se haya generado en el Keystore de un móvil real y no modificado. Estaba previsto en el Bloque II y no se ha aplicado.
7. **El torno decide abrir la puerta.** El servidor valida, pero un torno manipulado podría abrir sin preguntar. Lo que no puede es fabricar entradas en el historial de un socio. El token del personal se cifra sin huella (el torno está desatendido).
8. **El backend es docente.** Datos y sesiones en memoria (se pierden al reiniciar; los socios tienen que volver a entrar y vincular), cuentas de prueba fijas, una sola instancia, sin registro persistente de auditoría. Escucha sólo en 127.0.0.1. No debe exponerse a Internet.
9. **El bloqueo por intentos permite bloquear la cuenta de otro.** Cinco contraseñas mal bloquean la cuenta 5 minutos también para su dueño, así que quien conozca un usuario y llegue al backend puede impedirle entrar (y vincular un móvil nuevo) repitiéndolo. Lo aceptamos frente a la alternativa de no limitar los intentos; un sistema real limitaría también por origen o retrasaría en lugar de bloquear. Las sesiones ya abiertas no se ven afectadas.
10. **Autorización en el servidor: corregida, no auditada.** Cerramos el IDOR de `/api/elementos/{id}`, exigimos el rol en las rutas del personal, quitamos la escritura de `/api/elementos`, igualamos las respuestas del inicio de sesión y añadimos bloqueo tras 5 fallos y tokens aleatorios que caducan y se revocan. **Quién puede escribir qué:** sólo el socio puede registrar *su* clave (`/api/dispositivo` exige rol socio y escribe en su propia entrada); sólo el personal puede validar pases (`/api/pases/validar`), y la entrada que se apunta va al historial del socio *cuya firma se ha verificado*, no al que diga el torno. No hemos pasado una auditoría externa sobre el servidor.
11. **Lo que la ofuscación no oculta**: la superficie (manifiesto), las cadenas (dirección, rutas, alias, etiqueta y resumen de la medida de resiliencia) y la estructura del modelo de datos (4.5).
12. **La medida de resiliencia se elude** en minutos (4.6) y anuncia su existencia en el registro.
13. **El artefacto publicado no conecta con el backend de prácticas** (3.1): sin un certificado de una CA pública no hay otra forma de no llevar anclas de laboratorio. El grupo auditor prueba el funcionamiento con la variante de depuración, que sí las lleva y además es depurable. Y el `pin-set` caduca el 31/12/2027.
14. **`ACCESS_NETWORK_STATE`** viene de una dependencia que no elegimos (`media3-common`, por CameraX) y se deja (4.2).
15. **Fugas que no aplican**: portapapeles y notificaciones (4.4).
16. **No se usa Supabase**, contra lo previsto en el Bloque II. El grupo auditor tiene que desplegar *exactamente* nuestro backend; con un proyecto alojado en Supabase habríamos tenido que compartir credenciales de un servicio externo. Ampliamos el backend de la asignatura con lo que hacía falta (validación del pase, roles, IDOR).
