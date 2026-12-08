# Gymit · Memoria del Bloque III

**Grupo K (GymIt)** · Seguridad en Entornos Móviles · Universidad de Málaga

| Miembro | Usuario de GitHub | Responsabilidad |
|---|---|---|
| Alberto Bartolomé Iruela | alman368 | Almacenamiento local de datos sensibles |
| Mario Marín Hinojosa | mmarhin | Llamada a una API remota |
| Iván Mora Gómez | ivanmora17 | Autenticación de usuario |
| Alberto Neumann García | albertng31 | Permiso peligroso justificado (cámara) |

La implementación del Bloque III está en [`feat/bloque-3`](https://github.com/mmarhin/gymit/tree/feat/bloque-3). El commit y la etiqueta que corresponden al APK firmado están en la nota de puesta en marcha.

Esta memoria documenta el trabajo del Bloque III. Tiene tres partes: la descripción de la aplicación (1), los documentos de grupo de las prácticas P3.1, P3.2 y P3.3 adaptados a Gymit (2 a 4) y el contenido del paquete de entrega (5). El **documento de diseño de seguridad**, con sus cinco apartados y la lista de verificación, va aparte (`DISENO_SEGURIDAD.pdf`), y la **nota de puesta en marcha** también (`PUESTA_EN_MARCHA.pdf`). Las tres se entregan juntas al grupo auditor.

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

**App del torno** (`es.uma.seguridad.gymit.torno`): acceso del personal, lector de QR con la cámara trasera (CameraX + ZXing), veredicto a pantalla completa (verde con el nombre del socio, rojo con el motivo) y registro de accesos. Si la cámara trasera no se puede abrir, el torno avisa y permite consultar el registro.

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
2. En publicación se autoriza el paso a la vinculación sólo si la comprobación de la firma del grupo ha sido correcta (apartado 4.6 del diseño).
3. Genera en el Keystore el par EC P-256 `gymit_pase` (destruye el anterior) y manda la pública a `POST /api/dispositivo`. Desde ese momento, **sólo este móvil** puede producir pases válidos para esa cuenta.
4. La sesión queda en memoria y la puerta biométrica pide la huella para cifrarla con `gymit_sesion` y guardarla.

**Apertura de la app.** Cada arranque, cada enlace que llega de otra app y cada vuelta tras más de 2 minutos fuera bloquean la sesión guardada → «Abre Gymit» → `BiometricPrompt` con el cifrador de la sesión → si la huella es buena, se descifra y se abre. Esa misma huella abre también la ventana de 120 s de la clave del pase. Un cambio de configuración no vuelve a pedirla.

**El pase.** Cada 30 s: nonce aleatorio de 16 bytes, mensaje `gymit:v2:<usuario>:<emitido>:<nonce>`, firma ECDSA-SHA256 con `gymit_pase` y QR `mensaje:<firma base64url>`. Si la ventana de la huella ha caducado, el Keystore se niega a firmar y la pantalla pide el dedo.

**En el torno.** El torno comprueba que el texto tenga la forma de un pase y lo manda a `POST /api/pases/validar` con el token del personal. El servidor comprueba, por orden: forma, caducidad (30 s ± 5 de desfase), que el socio tenga un móvil vinculado, **la firma con su clave pública** y que el nonce no se haya usado. Si todo va bien, apunta la entrada en el historial del socio y en el registro del torno. Sin conexión con el servidor, el torno **no abre**.

**Historial.** `GET /api/elementos` → se muestra y se guarda una copia local con `titulo` y `contenido` cifrados. Sin red, se enseña la copia local con un aviso.

**Cierre de sesión.** Intenta revocar el token y borra la copia local, el selfie y las claves del Keystore. Si el servidor está caído, el token sigue sujeto a su caducidad de ocho horas.

### 1.4 Del Bloque II al Bloque III

| En el Bloque II (inseguro a propósito) | En el Bloque III |
|---|---|
| Token, usuario y rol en claro en `sesion.xml` | Cifrados con AES-GCM del Keystore; abrir exige la huella |
| Historial en SQLite en claro, con el usuario | `titulo`/`contenido` cifrados; propietario como SHA-256 |
| Selfie en `files/selfie/<usuario>.jpg` en claro | Cifrado y con nombre opaco |
| QR sin firmar: cualquiera fabricaba uno | Firmado con una clave del Keystore ligada a la huella; lo valida el servidor |
| El torno decidía en local | Decide el servidor |
| HTTP en claro, `usesCleartextTraffic=true` | Sólo HTTPS, sin tráfico en claro, anclaje de clave con reserva |
| Token y credenciales en logcat | Diagnósticos sin datos de sesión en publicación |
| `allowBackup=true` | `false` + reglas para nube y transferencia entre móviles |
| `FLAG_SECURE` en toda la ventana del socio | Protección por pantalla en el socio, y en escáner, veredicto y registro del torno |
| Variante de depuración (77 MB en la compilación de referencia) | R8 en las dos apps. La clave del grupo se usa al construir el APK definitivo |
| Backend común: IDOR, rol sin comprobar, token predecible, contraseñas en claro | Corregido (ver `backend/LEEME.md`) |

---

## 2. Documento de grupo de la P3.1 · Cifrar el almacenamiento local

**Qué se pedía al grupo** (sección 6 de la P3.1): consolidar en la rama principal una única implementación del cifrado y comprobar que la app sigue funcionando (acceso, listado, detalle y cierre de sesión); completar el **inventario de datos sensibles** con el control aplicado, el adversario contra el que protege y lo que queda fuera; y empezar el documento de diseño con el apartado 2 redactado.

**Qué hemos hecho en Gymit.** El trabajo individual de la P3.1 se hizo sobre el proyecto base (una sola clave AES con huella para la sesión). En Gymit había más datos que proteger y con necesidades distintas, así que lo hemos llevado a **tres claves**:

1. **La sesión** se ha portado tal cual del trabajo individual (patrón de la diapositiva 20: el cifrador se entrega a `BiometricPrompt`), ampliada a los cuatro campos que usa Gymit (token, usuario, nombre y rol) en un único paquete, para que sea una sola huella.
2. **El historial y el selfie** necesitan leerse a menudo y desde hilos sin pantalla, así que una clave con huella por operación era inviable. Les dimos una clave propia, sin huella pero sólo utilizable con el terminal desbloqueado, y cifrado por campos en Room (no SQLCipher: otra biblioteca nativa para cuatro columnas). El propietario se guarda como resumen y el nombre del fichero del selfie también.
3. **La credencial de acceso**, que el Bloque II dejaba pendiente: una clave de **firma** EC P-256 no exportable, con ventana de 120 s tras la huella. Es la pieza central del proyecto y la que da sentido al requisito de almacenamiento: el dato más sensible no se cifra, **se queda en el Keystore** y nunca sale.

Si el móvil no tiene una biometría fuerte registrada, el acceso lo avisa antes de enviar la contraseña. Registrar una huella nueva invalida la clave biométrica de sesión. Al detectar ese caso Gymit descarta también las otras claves, el historial y el selfie. Tras actualizar desde el Bloque II, el arranque retira los campos antiguos en texto plano y los JPEG heredados. Room descarta la caché antigua al abrir la base con el esquema nuevo.

**Inventario de datos sensibles:** completo en el apartado 2.4 del documento de diseño, dato a dato.

**Comprobación.** El apartado 2.5 del diseño contiene la tabla antes/después, el riesgo residual y las comprobaciones del recorrido. La prueba `LimpiezaAlmacenamientoTest` comprueba que la limpieza se puede repetir y conserva los datos cifrados al encontrar preferencias y selfies de la versión antigua.

**Lo que queda fuera** (apartado 5): datos descifrados en la memoria del proceso, la clave de datos sin huella y la fecha de las entradas en claro.

---

## 3. Documento de grupo de la P3.2 · Interceptar el tráfico y cerrarlo

**Qué se pedía al grupo** (sección 6 de la P3.2): una única configuración de red en la rama principal con las excepciones de desarrollo separadas en el bloque de depuración y ninguna en la publicada; una decisión razonada sobre el anclaje en producción; y el apartado 3 del documento de diseño (política de red, decisión, rotación y lo que el canal no protege).

**Qué hemos hecho en Gymit.**

- **Backend sólo TLS.** El servidor del grupo no tiene modo en claro y exige TLS 1.2 o superior. El certificado lo emite una **CA del grupo** (`generar_certificado.sh`), con los nombres `localhost`, `127.0.0.1` y `10.0.2.2`.
- **Dirección estable.** La app usa `https://localhost:8443/` y el puerto llega con `adb reverse`. En la práctica individual la IP de la red local cambiaba con el router y había que rehacer el certificado y la app; así no cambia nunca, ni en el emulador ni en un móvil por USB.
- **Política declarativa** en `network_security_config.xml`, igual en las dos apps: nada en claro, sólo las CA del sistema (nunca las del usuario) y, para `localhost`, anclaje de la clave del servidor.
- **Excepciones de desarrollo separadas** (6.1 de la P3.2): la CA del laboratorio sólo está en `src/debug/`, dentro de `<debug-overrides>`. El artefacto publicado no la lleva ni como recurso, y por eso no conecta con el backend de prácticas: el funcionamiento se prueba con depuración y se audita la publicación. En ambas apps, `overridePins="false"` hace que Android compruebe el pin también con la CA del laboratorio.
- **Anclaje de la clave pública del servidor, con una clave de reserva.** Anclar la clave y no el certificado permite renovar el certificado sin tocar la app; la reserva permite cambiar de clave sin publicar otra versión. El `pin-set` caduca a finales de 2027.
- **Un único anclaje.** No añadimos `CertificatePinner` en OkHttp: dos sitios que mantener, y el riesgo de dejar en el artefacto un anclaje muerto (el hallazgo que la P3.3 describe en el proyecto base).
- **El torno**, que en el Bloque II también hablaba en claro, va por el mismo canal.

**Procedimiento de rotación** (detalle en 3.4 del documento de diseño): renovar el certificado reutilizando la clave (`./generar_certificado.sh`, sin tocar la app); cambiar de clave (`ROTAR=1 ./generar_certificado.sh`: la reserva pasa a ser la actual, las apps instaladas siguen funcionando y se publica una versión con la nueva reserva); y cambiar de CA (exige publicar una versión).

**Comprobación del 08/12/2026, con la CA y los pines anteriores a `6880be9`.** En Android 12, los APK de prueba del socio y del torno recibieron HTTP 200 con los pines correctos. Con pines distintos en copias temporales y manteniendo el mismo certificado y la misma CA, ambas conexiones fallaron por anclaje. También pasó la prueba de validación del pase en el torno. El apartado 3.5 del diseño recoge las condiciones de la prueba. La CA y los pines que se entregan sólo se han comprobado calculando el pin de `servidor.pem` y comparando la CA, sin repetir la prueba en el emulador.

**Decisión razonada sobre el anclaje en producción** (6.2 de la P3.2): sí, de la clave y con reserva. El párrafo completo, con el valor de lo que viaja, quién administra el certificado, el coste de una versión de urgencia y la velocidad de actualización, está en el apartado 3.3 del documento de diseño; lo que el canal no protege, en el 3.6.

---

## 4. Documento de grupo de la P3.3 · Endurecer la aplicación y cerrar el documento

**Qué se pedía al grupo** (sección 6 de la práctica): la clave del grupo y el artefacto definitivo, consolidar, cerrar el documento de diseño y preparar el paquete.

**6.1 · Clave del grupo y artefacto definitivo.** `claves-grupo.jks` (alias `grupo`, RSA 3072, PKCS12), fuera del repositorio. Gradle utiliza ese almacén para firmar las dos apps si está configurado. Las tres preguntas de custodia (quién la guarda, qué pasa si no viene y dónde está la contraseña) están contestadas en 4.1 del documento de diseño.

**6.2 · Consolidar.** Cambios reunidos en `feat/bloque-3`.

- **Manifiesto:** `allowBackup=false`, configuración de red, sin `usesCleartextTraffic`, un solo componente propio exportado. No se puso `tools:replace`: ninguna dependencia declara `allowBackup`, así que sería inerte (la P3.3 avisa de ello), y sin él la fusión del manifiesto nos avisaría si alguna lo declarase en el futuro.
- **Las cinco fugas:** `VentanaSegura` en las pantallas con datos del socio y en el escáner, veredicto y registro del torno, `Registro` sólo en depuración, interceptor de OkHttp sólo en depuración, reglas de copia para nube y transferencia, y portapapeles y notificaciones verificados como «no aplica».
- **R8:** activo en las dos apps, sin `packageScope`, con las reglas propias justificadas en `keepRules/reglas.keep` (4 en la app del socio y 3 en el torno, que no usa Room).
- **Medida de resiliencia:** la comprobación de la firma, una sola para el grupo, que además bloquea la vinculación del móvil en una copia reempaquetada.
- **Enlace profundo:** rango validado en el cliente y propiedad en el servidor.

Desde una copia limpia se construyeron las dos variantes de publicación sin la clave del grupo. En sus manifiestos de compilación se verificaron la ausencia de `debuggable`, `allowBackup=false` y la política de red sin CA de laboratorio. El APK definitivo se firma con la clave del grupo, se comprueba con `apksigner` y se arranca en un emulador recién reiniciado; su SHA-256 y el commit etiquetado están en la nota de puesta en marcha.

**6.3 · Documento de diseño.** Los cinco apartados y la lista de los 16 puntos de P3.3 están en el diseño. Cada fila indica cómo se verificó.

**Revisión independiente.** Antes de cerrar el paquete, un miembro del grupo que no escribió el código revisado repitió las comprobaciones sobre los artefactos (08/12/2026, emulador API 37): compilación desde un clon limpio, tests unitarios e instrumentados, 31 pruebas contra la API (IDOR, roles, bloqueo, pases reutilizados, caducados, futuros o firmados con otra clave), manifiesto y `dex` de publicación, cifrado en disco, `FLAG_SECURE`, enlace profundo con las seis entradas, huella nueva, cierre de sesión, torno y APK de publicación firmado con una clave de prueba. Encontró cuatro problemas que se corrigieron (commits `d6c5732` y `91e9bc2`): el guion de certificados fallaba sin mensaje en Git Bash de Windows, `cryptography` no tenía versión fija, un fallo pasajero al abrir la sesión la borraba, y el apartado 4.5 omitía dos clases que conservan su nombre. Los resultados están en el documento de diseño, marcados como «revisión independiente».

**6.4 · Paquete de entrega.** Ver el apartado 5 de esta memoria.

**Backend modificado.** La P3.3 pide que, si se añade escritura, se diga quién puede escribir qué y dónde se comprueba: está en el punto 10 del apartado 5 del documento de diseño.

**Mediciones de referencia del socio.** R8 reduce el APK de 57,9 a 4,9 MB y de 22 858 a 4 339 clases (detalle en el apartado 4.5 del diseño). El manifiesto declara cinco permisos y dos componentes exportados. Los tiempos de resiliencia se midieron sobre las copias indicadas en el apartado 4.6 del diseño.

---

## 5. Paquete de entrega

| Para | Qué | Dónde |
|---|---|---|
| Profesor | Proyecto completo con el código fuente | Enlace a la etiqueta del repositorio indicada en la nota de puesta en marcha, o ZIP de ese estado |
| Grupo auditor | APK de publicación firmado y reducido (el que se audita) | `gymit-socio-3.0.apk` (y `gymit-torno-3.0.apk`) |
| Grupo auditor | Variante de depuración, para usar la app contra el backend | `gymit-socio-3.0-prueba.apk` (y `gymit-torno-3.0-prueba.apk`) |
| Grupo auditor | Su resumen SHA-256 | En la nota de puesta en marcha y en `SHA256SUMS.txt` |
| Grupo auditor | Documento de diseño de seguridad | `DISENO_SEGURIDAD.pdf` |
| Grupo auditor | Descripción de la aplicación y trabajo del bloque (esta memoria) | `MEMORIA_BLOQUE3.pdf` |
| Grupo auditor | Nota de puesta en marcha de una página | `PUESTA_EN_MARCHA.pdf`, con el SHA-256 del APK firmado y la prueba hecha por una persona distinta de quien la redactó |
| Grupo auditor | Carpeta del backend del grupo | `backend/` con `ca.pem`, `servidor.pem` y `servidor.key` de laboratorio bajo `certs/` |

El código fuente no se reparte al grupo auditor hasta después de su informe.
