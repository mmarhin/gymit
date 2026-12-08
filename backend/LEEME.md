# Backend de Gymit

Es el backend común de la asignatura (`servidor.py`, Python) **ampliado por el grupo K**. Gymit no funciona contra el común: necesita las rutas de abajo marcadas como nuevas.

## Puesta en marcha

```bash
./generar_certificado.sh            # SÓLO si no tienes ya certs/ (ver «Certificados»)
uv run --locked servidor.py         # instala cryptography en .venv según uv.lock y arranca en https://127.0.0.1:8443
adb reverse tcp:8443 tcp:8443       # para que el móvil llegue como localhost:8443
```

Las dependencias se gestionan con [uv](https://docs.astral.sh/uv/). Se declaran en `pyproject.toml` y su árbol completo (`cryptography`, `cffi`, `pycparser` y, sólo con Python 3.10, `typing-extensions`) queda fijado, con hashes, en `uv.lock`. `--locked` hace que uv se niegue a arrancar si el lock no corresponde a `pyproject.toml`. Para cambiar una dependencia: editad `pyproject.toml`, ejecutad `uv lock` y subid los dos ficheros.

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

Usad el `certs/` del paquete. Incluye la CA pública del laboratorio (`ca.pem`), el certificado de `localhost` (`servidor.pem`) y la clave del servidor de laboratorio (`servidor.key`). La CA debe coincidir con la incluida en los APK de prueba. La CA está en `debug-overrides` y `overridePins="false"` mantiene el anclaje en depuración. El APK de publicación exige una CA del sistema y comprueba los pines de las claves actual y de reserva. `ca.key` y `reserva.key` se quedan bajo custodia del grupo.

Desde el commit `6880be9` la app y el torno confían en la CA del paquete del Bloque III (SHA-256 `A9:E5:77:D9:92:B6:CB:95:3E:63:47:10:9C:1C:40:27:C5:7F:FA:70:15:F9:05:CB:BE:DB:1E:62:C2:93:90:12`) y anclan su clave de servidor. Si vuestro `certs/` es anterior (otra CA u otra clave), los APK de prueba no conectarán: sustituidlo por el `certs/` del paquete en lugar de regenerarlo. Comprobad la CA con `openssl x509 -in certs/ca.pem -noout -fingerprint -sha256`.

Antes de preparar los APK, comparad el pin actual configurado con el resumen que da el certificado del servidor:

```bash
openssl x509 -in certs/servidor.pem -pubkey -noout | openssl pkey -pubin -outform DER | openssl dgst -sha256 -binary | openssl enc -base64
```

En Windows, ejecutad `generar_certificado.sh` desde Git Bash o WSL (necesita `openssl`). El guion fija `MSYS_NO_PATHCONV=1` para que Git Bash no convierta el `-subj` de openssl en una ruta. Si una ejecución anterior dejó `certs/ca.key` sin `certs/ca.pem`, el guion se para y lo explica.

`generar_certificado.sh` reutiliza las claves que ya existen: renovar el certificado no cambia los pines. La rotación está explicada en `docs/DISENO_SEGURIDAD.md`, apartado 3.4.

## Lo que sigue siendo docente

Todo en memoria (al reiniciar se pierden sesiones, dispositivos y entradas nuevas), cuentas fijas y una sola instancia. No debe exponerse a Internet.
