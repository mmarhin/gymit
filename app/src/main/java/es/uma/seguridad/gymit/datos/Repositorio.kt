package es.uma.seguridad.gymit.datos

import android.util.Base64
import es.uma.seguridad.gymit.BuildConfig
import es.uma.seguridad.gymit.Resiliencia
import es.uma.seguridad.gymit.modelo.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.IOException

/* ==========================================================================
   EL REPOSITORIO
   Teoría: sesión 2.5.4 (arquitectura por capas) y 2.4.5 (corrutinas).

   Es la ÚNICA puerta de acceso a los datos. Lo que cambia en el Bloque III se
   ha hecho aquí y en las clases de datos, no en las pantallas:

   - Al iniciar sesión se crea en el Keystore la clave que firma el pase y se
     registra su parte pública en el servidor. Sin ese registro no hay pase
     que el torno acepte, así que si falla, el inicio de sesión falla.
   - La copia local del historial se guarda cifrada (titulo y contenido) y
     con el propietario resumido (SHA-256).
   - Ya no se registra la respuesta del login en logcat (era el token entero).
   - Al cerrar sesión se avisa al servidor para que revoque el token, se borran
     las filas locales y el selfie, y se destruyen las tres claves.
   ========================================================================== */

class Repositorio(
    private val api: ApiServicio,
    private val sesion: SesionLocal,
    private val dao: EntradaDao,
    private val selfies: AlmacenSelfie,
    private val generadorPase: GeneradorPase = GeneradorPase(),
    private val firmaDeLaAppCorrecta: () -> Boolean = { Resiliencia.firmaCorrecta },
    /** ¿Tiene el móvil una huella fuerte registrada? Sin ella no se pueden crear las claves. */
    private val huellaDisponible: () -> Boolean = { true }
) {

    /**
     * Iniciar sesión, cerrarla y borrar los datos locales no pueden solaparse:
     * un borrado tardío destruiría las claves de un inicio de sesión recién
     * hecho. Se toma el cerrojo ANTES de cambiar de hilo, para que quien llama
     * con CoroutineStart.UNDISPATCHED lo tenga en el mismo instante.
     */
    private val operacion = Mutex()

    /** En qué punto está la sesión (bloqueada, abierta...). El modelo de vista lo observa. */
    val estadoSesion get() = sesion.estado

    /** El socio con la sesión abierta, o null si no hay sesión. */
    fun socio(): Socio? {
        val usuario = sesion.obtenerUsuario() ?: return null
        return Socio(
            usuario = usuario,
            nombre = sesion.obtenerNombre() ?: usuario,
            rol = sesion.obtenerRol() ?: ""
        )
    }

    /**
     * El pase vigente. No toca la red: se firma en el móvil, que es lo que
     * permite enseñarlo en el torno sin cobertura. Si no hay sesión, null.
     */
    fun paseActual(ahoraMs: Long = System.currentTimeMillis()): EstadoPase? {
        val usuario = sesion.obtenerUsuario() ?: return null
        return generadorPase.pase(usuario, ahoraMs)
    }

    suspend fun obtenerSelfie(): Selfie? = withContext(Dispatchers.IO) {
        sesion.obtenerUsuario()?.let { selfies.obtener(it) }
    }

    suspend fun guardarSelfie(jpeg: ByteArray): Selfie? = withContext(Dispatchers.IO) {
        try {
            sesion.obtenerUsuario()?.let { selfies.guardar(it, jpeg) }
        } catch (e: Exception) {
            Registro.error("Repositorio", e)
            null
        }
    }

    /**
     * Inicia sesión, vincula este móvil a la cuenta y deja la sesión pendiente
     * de guardar (la puerta biométrica pedirá la huella para cifrarla).
     */
    suspend fun iniciarSesion(usuario: String, clave: String): EstadoUi<RespuestaLogin> = operacion.withLock {
        withContext(Dispatchers.IO) {
            /*
             * Sin huella registrada el Keystore no puede crear ni la clave de la
             * sesión ni la del pase. Se comprueba ANTES de enviar la contraseña,
             * para no dejar en el servidor un token que nadie va a usar y para
             * poder explicar al socio qué tiene que hacer.
             */
            if (!huellaDisponible()) return@withContext EstadoUi.Error(MotivoError.SinHuella)

            // Token ya emitido por el servidor: cualquier fallo a partir de aquí lo revoca
            var tokenEmitido: String? = null
            try {
                val respuesta = api.login(PeticionLogin(usuario, clave))
                tokenEmitido = respuesta.token
                if (respuesta.rol != ROL_SOCIO) {
                    // Las cuentas de personal manejan el torno, no llevan pase
                    cerrarEnServidor(respuesta.token)
                    return@withContext EstadoUi.Error(MotivoError.CredencialesNoValidas)
                }

                /*
                 * Medida de resiliencia (P3.3 paso 8): una copia reempaquetada
                 * de la app, firmada con otra clave, no puede vincular un móvil.
                 * En depuración sólo se registra, porque va firmada con la
                 * clave de depuración y si no no se podría probar nada.
                 */
                if (!firmaDeLaAppCorrecta() && !BuildConfig.DEBUG) {
                    cerrarEnServidor(respuesta.token)
                    return@withContext EstadoUi.Error(MotivoError.Desconocido)
                }

                // Credencial de acceso nueva para este móvil: la anterior se destruye
                val publica = Cripto.nuevaClavePase()
                generadorPase.olvidar()
                api.registrarDispositivo(
                    "Bearer ${respuesta.token}",
                    PeticionDispositivo(Base64.encodeToString(publica.encoded, Base64.NO_WRAP))
                )

                Registro.d("Repositorio", "Login correcto")
                sesion.guardarSesion(respuesta.token, respuesta.usuario, respuesta.nombre, respuesta.rol)
                EstadoUi.Exito(respuesta)

            } catch (e: HttpException) {
                if (tokenEmitido != null) {
                    // El login fue bien y falló la vinculación: no son las credenciales
                    deshacerInicio(tokenEmitido)
                    EstadoUi.Error(MotivoError.Desconocido)
                } else when (e.code()) {
                    // 401 para usuario inexistente y contraseña mala por igual: el servidor no distingue
                    401, 403, 404 -> EstadoUi.Error(MotivoError.CredencialesNoValidas)
                    else -> EstadoUi.Error(MotivoError.Desconocido)
                }
            } catch (e: IOException) {
                // Sin respuesta: red, backend apagado... o el anclaje rechazando un certificado.
                // El motivo exacto sólo se escribe en depuración (P3.3 paso 5b).
                Registro.w("Repositorio", "Fallo de red: ${e.javaClass.simpleName}: ${e.message}")
                tokenEmitido?.let { deshacerInicio(it) }
                EstadoUi.Error(MotivoError.SinConexion)
            } catch (e: Exception) {
                Registro.error("Repositorio", e)
                tokenEmitido?.let { deshacerInicio(it) }
                EstadoUi.Error(MotivoError.Desconocido)
            }
        }
    }

    /** Un inicio de sesión que se queda a medias no deja nada: ni token en el servidor ni clave de pase. */
    private suspend fun deshacerInicio(token: String) {
        cerrarEnServidor(token)
        generadorPase.olvidar()
        try {
            Cripto.borrar(Cripto.ALIAS_PASE)
        } catch (_: Exception) {
        }
    }

    /**
     * Descarga las entradas, guarda una copia local cifrada y las devuelve. Si
     * la red falla, devuelve la copia local marcada como tal.
     */
    suspend fun obtenerEntradas(): EstadoUi<Historial> =
        withContext(Dispatchers.IO) {
            val token = sesion.obtenerToken()
                ?: return@withContext EstadoUi.Error(MotivoError.SesionCaducada)
            val propietario = AlmacenSelfie.resumen(sesion.obtenerUsuario() ?: "")

            try {
                val respuesta = api.entradas("Bearer $token")
                try {
                    dao.guardar(respuesta.entradas.map { entrada ->
                        EntradaEntidad(
                            id = entrada.id,
                            titulo = Cripto.cifrarTexto(entrada.titulo),
                            contenido = Cripto.cifrarTexto(entrada.contenido),
                            fecha = entrada.fecha,
                            propietario = propietario
                        )
                    })
                } catch (e: Exception) {
                    // Sin copia local se sigue funcionando: no es motivo para no enseñar los datos
                    Registro.error("Repositorio", e)
                }
                EstadoUi.Exito(Historial(respuesta.entradas.sortedWith(compareByDescending<Entrada> { it.fecha }.thenByDescending { it.id })))

            } catch (e: HttpException) {
                if (e.code() == 401) EstadoUi.Error(MotivoError.SesionCaducada)
                else copiaLocal(propietario, MotivoError.Desconocido)
            } catch (e: IOException) {
                Registro.w("Repositorio", "Fallo de red: ${e.javaClass.simpleName}: ${e.message}")
                copiaLocal(propietario, MotivoError.SinConexion)
            } catch (e: Exception) {
                Registro.error("Repositorio", e)
                copiaLocal(propietario, MotivoError.Desconocido)
            }
        }

    private suspend fun copiaLocal(propietario: String, motivo: MotivoError): EstadoUi<Historial> {
        val filas = try {
            dao.obtenerDe(propietario).map { fila ->
                Entrada(fila.id, Cripto.descifrarTexto(fila.titulo), Cripto.descifrarTexto(fila.contenido), fila.fecha)
            }
        } catch (e: Exception) {
            // Clave borrada o filas alteradas: GCM no deja descifrar nada tocado y la copia
            // se descarta. Un fallo pasajero del Keystore no borra nada: se reintentará.
            Registro.error("Repositorio", e)
            if (Cripto.esIrrecuperable(e)) dao.borrarDe(propietario)
            emptyList()
        }
        return if (filas.isEmpty()) EstadoUi.Error(motivo)
        else EstadoUi.Exito(Historial(entradas = filas, desdeCopiaLocal = true))
    }

    suspend fun obtenerPerfil(): EstadoUi<Perfil> = withContext(Dispatchers.IO) {
        val token = sesion.obtenerToken()
            ?: return@withContext EstadoUi.Error(MotivoError.SesionCaducada)
        try {
            EstadoUi.Exito(api.perfil("Bearer $token"))
        } catch (e: HttpException) {
            EstadoUi.Error(if (e.code() == 401) MotivoError.SesionCaducada else MotivoError.Desconocido)
        } catch (e: IOException) {
            EstadoUi.Error(MotivoError.SinConexion)
        } catch (e: Exception) {
            EstadoUi.Error(MotivoError.Desconocido)
        }
    }

    /**
     * Una entrada concreta. El identificador puede venir de fuera (enlace
     * profundo gymit://entrada/{id}), así que se valida el rango antes de
     * preguntar al servidor; que la entrada sea del socio lo comprueba el
     * servidor, que es donde debe estar (P3.3 paso 4).
     */
    suspend fun obtenerEntrada(id: Int): EstadoUi<Entrada> =
        withContext(Dispatchers.IO) {
            if (id !in 1..ID_MAXIMO) return@withContext EstadoUi.Error(MotivoError.Desconocido)
            val token = sesion.obtenerToken()
                ?: return@withContext EstadoUi.Error(MotivoError.SesionCaducada)
            try {
                EstadoUi.Exito(api.entrada("Bearer $token", id))
            } catch (e: HttpException) {
                EstadoUi.Error(if (e.code() == 401) MotivoError.SesionCaducada else MotivoError.Desconocido)
            } catch (e: IOException) {
                EstadoUi.Error(MotivoError.SinConexion)
            } catch (e: Exception) {
                EstadoUi.Error(MotivoError.Desconocido)
            }
        }

    /**
     * Cierra la sesión sin dejar rastro del socio: el servidor revoca el token,
     * se borran la copia local y el selfie, y se destruyen las tres claves del
     * Keystore (sesión, datos y pase). Lo que estuviera cifrado con ellas y
     * quedara en algún sitio pasa a ser irrecuperable.
     */
    suspend fun cerrarSesion() = operacion.withLock {
        withContext(Dispatchers.IO) {
            sesion.obtenerToken()?.let { cerrarEnServidor(it) }
            borrarLocal()
            sesion.cerrarSesion()
        }
    }

    /**
     * Todo lo que el socio deja en el móvil: copia local, selfie y las tres
     * claves del Keystore. Se usa al cerrar sesión y cuando la sesión guardada
     * resulta irrecuperable (huella nueva o datos alterados).
     */
    suspend fun borrarDatosLocales() = operacion.withLock { borrarLocal() }

    private suspend fun borrarLocal() {
        withContext(Dispatchers.IO) {
            try {
                dao.borrarTodo()
            } catch (e: Exception) {
                Registro.error("Repositorio", e)
            }
            selfies.borrarTodo()
            generadorPase.olvidar()
            Cripto.borrarTodo()
        }
    }

    private suspend fun cerrarEnServidor(token: String) {
        try {
            api.cerrarSesion("Bearer $token")
        } catch (e: Exception) {
            // Sin red el token caduca solo a las 8 horas (backend); no se bloquea el cierre local
            Registro.w("Repositorio", "No se ha podido revocar el token: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        const val ROL_SOCIO = "usuario"
        const val ID_MAXIMO = 999_999_999
    }
}
