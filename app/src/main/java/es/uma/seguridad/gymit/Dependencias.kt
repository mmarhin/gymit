package es.uma.seguridad.gymit

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import es.uma.seguridad.gymit.datos.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Las piezas que tienen que ser UNA por proceso: la sesión (con el token en
 * memoria) y el repositorio.
 *
 * Antes se creaban en MainActivity.onCreate. Pero la actividad se recrea (modo
 * oscuro, idioma, tamaño de letra, multiventana) y el modelo de vista no: se
 * quedaba con la sesión antigua mientras la puerta de la huella observaba una
 * nueva, y el estado de las dos se desincronizaba. Aquí se crean una vez y las
 * comparten la puerta, el modelo de vista y cualquier actividad recreada.
 */
object Dependencias {

    @Volatile private var sesionCreada: SesionLocal? = null
    @Volatile private var repositorioCreado: Repositorio? = null

    /** Para trabajo que debe terminar aunque la actividad se destruya (cerrar sesión, limpiar). */
    private val segundoPlano = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Synchronized
    fun iniciar(contexto: Context) {
        if (repositorioCreado != null) return
        val app = contexto.applicationContext
        val sesion = SesionLocal(app)
        val repositorio = Repositorio(
            api = ClienteRed.crear(),
            sesion = sesion,
            dao = BaseDatos.obtener(app).entradaDao(),
            selfies = AlmacenSelfie(app),
            huellaDisponible = {
                BiometricManager.from(app).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
            }
        )
        // Si la sesión guardada resulta irrecuperable (huella nueva, datos alterados),
        // no basta con borrar la sesión: se limpia todo lo local del socio
        sesion.alDescartar = {
            repositorio.limpiezaPendiente = segundoPlano.launch { repositorio.borrarDatosLocales() }
        }
        sesionCreada = sesion
        repositorioCreado = repositorio
    }

    val sesion: SesionLocal get() = checkNotNull(sesionCreada) { "Dependencias sin iniciar" }
    val repositorio: Repositorio get() = checkNotNull(repositorioCreado) { "Dependencias sin iniciar" }

    fun enSegundoPlano(trabajo: suspend () -> Unit) {
        segundoPlano.launch { trabajo() }
    }
}
