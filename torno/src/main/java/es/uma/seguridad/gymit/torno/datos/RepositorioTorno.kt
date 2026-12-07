package es.uma.seguridad.gymit.torno.datos

import android.content.Context
import es.uma.seguridad.gymit.pase.FormatoPase
import es.uma.seguridad.gymit.seguridad.CifradoLocal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.IOException

/** Lo que puede salir de una operación del torno. */
sealed interface Resultado<out T> {
    data class Exito<T>(val datos: T) : Resultado<T>
    data class Error(val mensaje: String) : Resultado<Nothing>
}

/**
 * Única puerta del torno a la red y a la sesión.
 *
 * La sesión del personal (token y nombre) se guarda cifrada con una clave AES
 * del Android Keystore. A diferencia de la app del socio, esa clave NO pide
 * huella: el torno es un aparato desatendido en la entrada del gimnasio y no
 * hay nadie que ponga el dedo. Protege el fichero frente a una copia del
 * almacenamiento, no frente a quien tenga el torno encendido en la mano; por
 * eso el token del personal sólo sirve para validar pases y ver el registro,
 * y caduca a las 8 horas (backend). Escrito en el documento de diseño, 5.
 */
class RepositorioTorno(contexto: Context, private val api: ApiTorno = ClienteRed.crear()) {

    private val preferencias = contexto.getSharedPreferences("sesion_torno", Context.MODE_PRIVATE)

    // Se descifran una vez, en cargar() y fuera del hilo principal, y quedan en
    // memoria: leerlos en cada recomposición sería una operación del Keystore
    // por fotograma del lector
    @Volatile
    private var token: String? = null

    @Volatile
    private var nombre: String? = null

    /** Lee la sesión guardada (si la hay). Se llama una vez al arrancar el torno. */
    suspend fun cargar() = withContext(Dispatchers.IO) {
        token = leer(CLAVE_TOKEN)
        nombre = token?.let { leer(CLAVE_NOMBRE) }
    }

    /**
     * Entrar y salir no se solapan: un cierre de sesión que termina tarde no
     * puede borrar la sesión de un acceso posterior. El cerrojo se toma antes de
     * cambiar de hilo, para que quien llama con UNDISPATCHED lo tenga ya.
     */
    private val operacion = Mutex()

    fun haySesion() = token != null

    fun nombrePersonal(): String = nombre ?: "Personal"

    /**
     * Entra con una cuenta de personal. Que una cuenta de socio no pueda
     * validar pases lo comprueba el SERVIDOR (403); aquí sólo se avisa antes.
     */
    suspend fun entrar(usuario: String, clave: String): Resultado<Unit> = operacion.withLock {
      withContext(Dispatchers.IO) {
        try {
            val respuesta = api.login(PeticionLogin(usuario, clave))
            if (respuesta.rol != "administrador") {
                cerrarEnServidor(respuesta.token)
                return@withContext Resultado.Error("Esta cuenta es de socio. El torno lo maneja el personal del gimnasio.")
            }
            preferencias.edit()
                .putString(CLAVE_TOKEN, cifrar(respuesta.token))
                .putString(CLAVE_NOMBRE, cifrar(respuesta.nombre))
                .commit()
            token = respuesta.token
            nombre = respuesta.nombre
            Resultado.Exito(Unit)
        } catch (e: HttpException) {
            Resultado.Error("Usuario o contraseña incorrectos.")
        } catch (e: IOException) {
            Resultado.Error("No se ha podido conectar con el servidor.")
        } catch (e: Exception) {
            Resultado.Error("Ha ocurrido un error. Inténtalo de nuevo.")
        }
      }
    }

    /**
     * Manda el pase al servidor y devuelve su decisión. Un QR que ni siquiera
     * tiene la forma de un pase se rechaza aquí, sin gastar una petición. Si
     * no hay servidor, NO se abre: sin él no hay forma de saber si el pase es
     * auténtico. Devuelve null si el servidor ha rechazado la sesión del torno.
     */
    suspend fun validar(texto: String): Veredicto? = withContext(Dispatchers.IO) {
        if (!FormatoPase.tieneFormato(texto)) return@withContext Veredicto.Denegado(Motivo.NoEsUnPase)
        val token = token ?: return@withContext null
        try {
            val r = api.validar("Bearer $token", PeticionValidar(texto.trim(), NOMBRE_TORNO))
            if (r.concedido && r.usuario != null) Veredicto.Concedido(r.usuario, r.nombre ?: r.usuario)
            else {
                val motivo = Motivo.delServidor(r.motivo)
                // Si la firma no es buena, el usuario que trae el QR no está acreditado:
                // no se enseña, para que el personal no lo tome por el de quien lo enseña
                Veredicto.Denegado(motivo, r.usuario.takeIf { motivo != Motivo.FirmaNoValida && motivo != Motivo.NoEsUnPase })
            }
        } catch (e: HttpException) {
            if (e.code() == 401 || e.code() == 403) {
                salirLocal()
                null
            } else Veredicto.Denegado(Motivo.SinServidor)
        } catch (e: Exception) {
            Veredicto.Denegado(Motivo.SinServidor)
        }
    }

    suspend fun registro(): Resultado<List<Acceso>> = withContext(Dispatchers.IO) {
        val token = token ?: return@withContext Resultado.Error("No hay sesión.")
        try {
            Resultado.Exito(api.registro("Bearer $token").elementos.reversed())
        } catch (e: Exception) {
            Resultado.Error("No se ha podido cargar el registro.")
        }
    }

    suspend fun salir() = operacion.withLock {
        withContext(Dispatchers.IO) {
            token?.let { cerrarEnServidor(it) }
            salirLocal()
        }
    }

    private fun salirLocal() {
        token = null
        nombre = null
        preferencias.edit().clear().commit()
        try {
            CifradoLocal.borrar(ALIAS)
        } catch (_: Exception) {
        }
    }

    private suspend fun cerrarEnServidor(token: String) {
        try {
            api.cerrarSesion("Bearer $token")
        } catch (_: Exception) {
            // Sin red el token caduca solo a las 8 horas
        }
    }

    /* ---------------- cifrado del fichero de sesión ---------------- */

    // Sin condición de terminal desbloqueado: el torno está desatendido (ver la cabecera)
    private val claveSesion = CifradoLocal.clave(ALIAS, terminalDesbloqueado = false)

    private fun cifrar(texto: String): String = claveSesion.cifrarTexto(texto)

    private fun leer(campo: String): String? {
        val guardado = preferencias.getString(campo, null) ?: return null
        return try {
            claveSesion.descifrarTexto(guardado)
        } catch (e: Exception) {
            // Ilegible (clave borrada o fichero tocado): se descarta y hay que volver a entrar
            preferencias.edit().clear().commit()
            null
        }
    }

    companion object {
        private const val ALIAS = "gymit_torno_sesion"
        private const val CLAVE_TOKEN = "token"
        private const val CLAVE_NOMBRE = "nombre"
        private const val NOMBRE_TORNO = "Torno 1"
    }
}
