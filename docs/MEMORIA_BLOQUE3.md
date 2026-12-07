# Gymit · Memoria del Bloque III

**Grupo K (GymIt)** · Seguridad en Entornos Móviles · Universidad de Málaga

| Miembro | Usuario de GitHub | Responsabilidad |
|---|---|---|
| Alberto Bartolomé Iruela | alman368 | Almacenamiento local de datos sensibles |
| Mario Marín Hinojosa | mmarhin | Llamada a una API remota |
| Iván Mora Gómez | ivanmora17 | Autenticación de usuario |
| Alberto Neumann García | albertng31 | Permiso peligroso justificado (cámara) |

Repositorio: <https://github.com/mmarhin/gymit> · Estado entregado: etiqueta `bloque-3`.

Esta memoria documenta el trabajo del Bloque III. Tiene tres partes: la descripción de la aplicación (1), los documentos de grupo de las prácticas P3.1, P3.2 y P3.3 adaptados a Gymit (2 a 4) y el contenido del paquete de entrega (5). El **documento de diseño de seguridad**, con sus cinco apartados y la lista de verificación, va aparte (`DISENO_SEGURIDAD.md`), y la **nota de puesta en marcha** también (`PUESTA_EN_MARCHA.md`).

---

## 1. La aplicación

### 1.1 Qué hace

Gymit es el carné digital de un gimnasio. Para entrar, el socio enseña en el torno un **código QR que cambia cada 30 segundos**, firmado con una clave que sólo existe en su móvil y que sólo firma después de su huella. El torno no decide: manda el código al servidor, que comprueba la firma, la caducidad y que el código no se haya usado, y apunta la entrada en el historial del socio.

**App del socio** (`es.uma.seguridad.gymit`):

| Pantalla | Qué hace |
|---|---|
| Acceso | Usuario y contraseña. Al entrar, el móvil genera su clave de pase y la registra en el servidor (queda vinculado a la cuenta) |
| Huella | Antes de nada: «Protege tu sesión» tras iniciar sesión, o «Abre Gymit» al volver a abrir la app. Sin huella no se ve ninguna pantalla |
| Alta | Selfie en directo con la cámara frontal (CameraX), nunca desde la galería. Se puede posponer |
| Pase | El QR firmado a pantalla completa con brillo máximo, la cuenta atrás y la foto del socio. Tras 120 s sin huella se bloquea y pide el dedo |
| Historial | Entradas del socio, del servidor o de la copia local cifrada si no hay conexión |
| Detalle | Una entrada. También se abre desde fuera con `gymit://entrada/{id}` |
| Perfil | Nombre, correo, DNI y selfie; rehacer el selfie y cerrar sesión |

**App del torno** (`es.uma.seguridad.gymit.torno`): acceso del personal, lector de QR con la cámara trasera (CameraX + ZXing), veredicto a pantalla completa (verde con el nombre del socio, rojo con el motivo) y registro de accesos.

**Backend** (`backend/servidor.py`): el de la asignatura, ampliado. Rutas en `backend/LEEME.md`.

### 1.2 Arquitectura

```
 App del socio                                   Backend (HTTPS, 127.0.0.1:8443)
 ┌──────────────────────────────────┐            ┌──────────────────────────────┐
 │ ui/ (Compose)  ← VistaModelo     │            │ /api/login, /api/logout      │
 │   PuertaBiometrica, VentanaSegura│            │ /api/elementos[/id], perfil  │
 │ datos/Repositorio ─────────────────── TLS ──▶ │ /api/dispositivo  (clave pub)│
 │   SesionLocal  (gymit_sesion)    │  anclaje   │ /api/pases/validar ◀──┐      │
 │   BaseDatos + AlmacenSelfie      │            │ /api/torno/registro   │      │
 │        (gymit_datos)             │            └───────────────────────┼──────┘
 │   GeneradorPase (gymit_pase) ──┐ │                                    │ TLS
 │ Cripto: Android Keystore       │ │            App del torno           │
 └────────────────────────────────┼─┘            ┌───────────────────────┴──────┐
                                  └── QR firmado ▶ LectorQr → RepositorioTorno   │
                                                  └──────────────────────────────┘
```

- **Capas.** Pantallas (Compose) que sólo dibujan estados; un `VistaModelo` que los sostiene; un `Repositorio` que es la única puerta a los datos (red, base de datos, selfie, sesión y pase); y `Cripto`, el único sitio que toca el Keystore. Todo el trabajo de red y disco va en corrutinas en `Dispatchers.IO`.
- **Módulos Gradle.** `:app` (socio), `:torno` y `:comun` (marca, tema, el formato del pase y el cifrado local con el Keystore, que comparten las dos apps).
- **Tecnología.** Kotlin 2.4, Jetpack Compose (Material 3), Navigation Compose, Room, Retrofit + OkHttp + kotlinx.serialization, CameraX, ZXing y AndroidX Biometric. `minSdk` 30, `targetSdk` 37.

### 1.3 Cómo funciona cada operación

**Inicio de sesión y vinculación del móvil.**
1. `POST /api/login` por TLS → token (aleatorio, 256 bits, caduca a las 8 h).
2. La app comprueba su propia firma (4.6 del documento de diseño); si no es la del grupo, se niega a seguir.
3. Genera en el Keystore el par EC P-256 `gymit_pase` (destruye el anterior) y manda la pública a `POST /api/dispositivo`. Desde ese momento, **sólo este móvil** puede producir pases válidos para esa cuenta.
4. La sesión queda en memoria y la puerta biométrica pide la huella para cifrarla con `gymit_sesion` y guardarla.

**Apertura de la app.** Cada arranque, cada enlace que llega de otra app y cada vuelta tras más de 2 minutos fuera bloquean la sesión guardada → «Abre Gymit» → `BiometricPrompt` con el cifrador de la sesión → si la huella es buena, se descifra y se abre. Esa misma huella abre también la ventana de 120 s de la clave del pase. Un cambio de configuración no vuelve a pedirla.

**El pase.** Cada 30 s: nonce aleatorio de 16 bytes, mensaje `gymit:v2:<usuario>:<emitido>:<nonce>`, firma ECDSA-SHA256 con `gymit_pase` y QR `mensaje:<firma base64url>`. Si la ventana de la huella ha caducado, el Keystore se niega a firmar y la pantalla pide el dedo.

**En el torno.** El torno comprueba que el texto tenga la forma de un pase y lo manda a `POST /api/pases/validar` con el token del personal. El servidor comprueba, por orden: forma, caducidad (30 s ± 5 de desfase), que el socio tenga un móvil vinculado, **la firma con su clave pública** y que el nonce no se haya usado. Si todo va bien, apunta la entrada en el historial del socio y en el registro del torno. Sin conexión con el servidor, el torno **no abre**.

**Historial.** `GET /api/elementos` → se muestra y se guarda una copia local con `titulo` y `contenido` cifrados. Sin red, se enseña la copia local con un aviso.

**Cierre de sesión.** Revoca el token en el servidor, borra la copia local y el selfie y destruye las tres claves del Keystore.

### 1.4 Del Bloque II al Bloque III

| En el Bloque II (inseguro a propósito) | En el Bloque III |
|---|---|
| Token, usuario y rol en claro en `sesion.xml` | Cifrados con AES-GCM del Keystore; abrir exige la huella |
| Historial en SQLite en claro, con el usuario | `titulo`/`contenido` cifrados; propietario como SHA-256 |
| Selfie en `files/selfie/<usuario>.jpg` en claro | Cifrado y con nombre opaco |
| QR sin firmar: cualquiera fabricaba uno | Firmado con una clave del Keystore ligada a la huella; lo valida el servidor |
| El torno decidía en local | Decide el servidor |
| HTTP en claro, `usesCleartextTraffic=true` | Sólo HTTPS, sin tráfico en claro, anclaje de clave con reserva |
| Token y credenciales en logcat | Sin registros en publicación |
| `allowBackup=true` | `false` + reglas para nube y transferencia entre móviles |
| `FLAG_SECURE` en toda la ventana | Sólo en las pantallas con datos |
| Sólo se instalaba la variante de depuración (77 MB, clave de depuración) | Variante de publicación con la clave del grupo y R8 (4,9 MB) |
| Backend común: IDOR, rol sin comprobar, token predecible, contraseñas en claro | Corregido (ver `backend/LEEME.md`) |

---

## 2. Documento de grupo de la P3.1 · Cifrar el almacenamiento local

**Qué se pedía al grupo** (sección 6 de la P3.1): consolidar en la rama principal una única implementación del cifrado y comprobar que la app sigue funcionando (acceso, listado, detalle y cierre de sesión); completar el **inventario de datos sensibles** con el control aplicado, el adversario contra el que protege y lo que queda fuera; y empezar el documento de diseño con el apartado 2 redactado.

**Qué hemos hecho en Gymit.** El trabajo individual de la P3.1 se hizo sobre el proyecto base (una sola clave AES con huella para la sesión). En Gymit había más datos que proteger y con necesidades distintas, así que lo hemos llevado a **tres claves**:

1. **La sesión** se ha portado tal cual del trabajo individual (patrón de la diapositiva 20: el cifrador se entrega a `BiometricPrompt`), ampliada a los cuatro campos que usa Gymit (token, usuario, nombre y rol) en un único paquete, para que sea una sola huella.
2. **El historial y el selfie** necesitan leerse a menudo y desde hilos sin pantalla, así que una clave con huella por operación era inviable. Les dimos una clave propia, sin huella pero sólo utilizable con el terminal desbloqueado, y cifrado por campos en Room (no SQLCipher: otra biblioteca nativa para cuatro columnas). El propietario se guarda como resumen y el nombre del fichero del selfie también.
3. **La credencial de acceso**, que el Bloque II dejaba pendiente: una clave de **firma** EC P-256 no exportable, con ventana de 120 s tras la huella. Es la pieza central del proyecto y la que da sentido al requisito de almacenamiento: el dato más sensible no se cifra, **se queda en el Keystore** y nunca sale.

También se cerraron los dos caminos no felices de la P3.1: el móvil sin huella (se comprueba antes de enviar la contraseña, no se guarda nada y se explica cómo registrarla) y la huella nueva (las claves se invalidan, se descarta todo lo local del socio y hay que volver a entrar).

**Inventario de datos sensibles:** completo en el apartado 2.4 del documento de diseño, dato a dato.

**Comprobación** sobre el artefacto publicado: `run-as` imposible (no depurable) y, con root, sólo paquetes cifrados en `sesion.xml`, en `gymit.db` y en `files/selfie/`. Detalle en el apartado 2 del documento de diseño.

**Lo que queda fuera** (apartado 5): datos descifrados en la memoria del proceso, la clave de datos sin huella y la fecha de las entradas en claro.

---

## 3. Documento de grupo de la P3.2 · Interceptar el tráfico y cerrarlo

**Qué se pedía al grupo** (sección 6 de la P3.2): una única configuración de red en la rama principal con las excepciones de desarrollo separadas en el bloque de depuración y ninguna en la publicada; una decisión razonada sobre el anclaje en producción; y el apartado 3 del documento de diseño (política de red, decisión, rotación y lo que el canal no protege).

**Qué hemos hecho en Gymit.**

- **Backend sólo TLS.** El servidor del grupo no tiene modo en claro y exige TLS 1.2 o superior. El certificado lo emite una **CA del grupo** (`generar_certificado.sh`), con los nombres `localhost`, `127.0.0.1` y `10.0.2.2`.
- **Dirección estable.** La app usa `https://localhost:8443/` y el puerto llega con `adb reverse`. En la práctica individual la IP de la red local cambiaba con el router y había que rehacer el certificado y la app; así no cambia nunca, ni en el emulador ni en un móvil por USB.
- **Política declarativa** en `network_security_config.xml`, igual en las dos apps: nada en claro, sólo las CA del sistema (nunca las del usuario) y, para `localhost`, anclaje de la clave del servidor.
- **Excepciones de desarrollo separadas** (6.1 de la P3.2): la CA del laboratorio sólo está en `src/debug/`, dentro de `<debug-overrides>`. El artefacto publicado no la lleva ni como recurso, y por eso no conecta con el backend de prácticas: el funcionamiento se prueba con la variante de depuración y se audita la de publicación.
- **Anclaje de la clave pública del servidor, con una clave de reserva.** Anclar la clave y no el certificado permite renovar el certificado sin tocar la app; la reserva permite cambiar de clave sin publicar otra versión. El `pin-set` caduca a finales de 2027.
- **Un único anclaje.** No añadimos `CertificatePinner` en OkHttp: dos sitios que mantener, y el riesgo de dejar en el artefacto un anclaje muerto (el hallazgo que la P3.3 describe en el proyecto base).
- **El torno**, que en el Bloque II también hablaba en claro, va por el mismo canal.

**Procedimiento de rotación** (detalle en 3.4 del documento de diseño): renovar el certificado reutilizando la clave (`./generar_certificado.sh`, sin tocar la app); cambiar de clave (`ROTAR=1 ./generar_certificado.sh`: la reserva pasa a ser la actual, las apps instaladas siguen funcionando y se publica una versión con la nueva reserva); y cambiar de CA (exige publicar una versión).

**Comprobación:** con la variante de depuración, inicio de sesión, vinculación e historial contra el backend en TLS, y la validación del torno automatizada en `ValidacionPaseTest`; con la publicada, la conexión falla como se espera; `curl` sin la CA falla y HTTP no responde.

**Decisión razonada sobre el anclaje en producción** (6.2 de la P3.2): sí, de la clave y con reserva. El párrafo completo, con el valor de lo que viaja, quién administra el certificado, el coste de una versión de urgencia y la velocidad de actualización, está en el apartado 3.3 del documento de diseño; lo que el canal no protege, en el 3.6.

---

## 4. Documento de grupo de la P3.3 · Endurecer la aplicación y cerrar el documento

**Qué se pedía al grupo** (sección 6 de la práctica): la clave del grupo y el artefacto definitivo, consolidar, cerrar el documento de diseño y preparar el paquete.

**6.1 · Clave del grupo y artefacto definitivo.** `claves-grupo.jks` (alias `grupo`, RSA 3072, PKCS12), fuera del repositorio. Firma las dos apps. Las tres preguntas de custodia (quién la guarda, qué pasa si no viene y dónde está la contraseña) están contestadas en 4.1 del documento de diseño.

**6.2 · Consolidar.** En la rama principal:

- **Manifiesto:** `allowBackup=false`, configuración de red, sin `usesCleartextTraffic`, un solo componente propio exportado. No se puso `tools:replace`: ninguna dependencia declara `allowBackup`, así que sería inerte (la P3.3 avisa de ello), y sin él la fusión del manifiesto nos avisaría si alguna lo declarase en el futuro.
- **Las cinco fugas:** `VentanaSegura` en las pantallas con datos (y se quitó `FLAG_SECURE` de toda la ventana), `Registro` sólo en depuración, interceptor de OkHttp sólo en depuración, reglas de copia para nube y transferencia, y portapapeles y notificaciones verificados como «no aplica».
- **R8:** activo en las dos apps, sin `packageScope`, con las reglas propias justificadas en `keepRules/reglas.keep` (4 en la app del socio y 3 en el torno, que no usa Room).
- **Medida de resiliencia:** la comprobación de la firma, una sola para el grupo, que además bloquea la vinculación del móvil en una copia reempaquetada.
- **Enlace profundo:** rango validado en el cliente y propiedad en el servidor.

El artefacto es **reproducible**: reconstruido desde un `git archive` de la etiqueta, con la clave del grupo, da el mismo SHA-256 que el entregado. Desde un clon limpio, `./gradlew assembleRelease` construye las dos apps sin firmar (sin `claves.properties` la firma se omite, no falla). Verificado sobre el artefacto consolidado: sin `debuggable`, `allowBackup=false` y sin excepciones de confianza fuera de `localhost`. El estado entregado lleva la etiqueta **`bloque-3`**.

**6.3 · Documento de diseño.** Los cinco apartados completos, con la lista de verificación de la sección 5 dentro (4.8): 14 puntos cumplidos y 2 «no aplica», con su justificación.

**6.4 · Paquete de entrega.** Ver el apartado 5 de esta memoria.

**Backend modificado.** La P3.3 pide que, si se añade escritura, se diga quién puede escribir qué y dónde se comprueba: está en el punto 10 del apartado 5 del documento de diseño.

**Mediciones clave del artefacto** (detalle en el apartado 4 del documento de diseño): 57,9 MB → 4,9 MB y 22 858 → 4 339 clases con R8; 5 permisos en el artefacto frente a los 2 que escribimos (las dependencias añadían 4 y retiramos `USE_FINGERPRINT`, que con `minSdk` 30 no se usa); 2 componentes exportados; 336 dependencias en el classpath frente a 26 declaradas; medida de resiliencia eludida en 8–18 s de proceso mecánico.

---

## 5. Paquete de entrega

| Para | Qué | Dónde |
|---|---|---|
| Profesor | Proyecto completo con el código fuente | Repositorio, etiqueta `bloque-3` (o `gymit-codigo-bloque3.zip`) |
| Grupo auditor | APK de publicación firmado y reducido (el que se audita) | `gymit-socio-3.0.apk` (y `gymit-torno-3.0.apk`) |
| Grupo auditor | Variante de depuración, para usar la app contra el backend | `gymit-socio-3.0-prueba.apk` (y `gymit-torno-3.0-prueba.apk`) |
| Grupo auditor | Su resumen SHA-256 | En la nota de puesta en marcha y en `SHA256SUMS.txt` |
| Grupo auditor | Documento de diseño de seguridad | `DISENO_SEGURIDAD.pdf` |
| Grupo auditor | Nota de puesta en marcha (probada por alguien que no la escribió) | `PUESTA_EN_MARCHA.pdf` |
| Grupo auditor | Carpeta del backend tal como la usamos | `backend/` (con `certs/` sin `ca.key` ni `reserva.key`) |

El código fuente no se reparte al grupo auditor hasta después de su informe.
