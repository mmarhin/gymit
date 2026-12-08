package es.uma.seguridad.gymit

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import es.uma.seguridad.gymit.datos.*
import android.net.Uri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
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
        val selfies = AlmacenSelfie(app)
        segundoPlano.launch {
            sesion.borrarPreferenciasHeredadas()
            selfies.borrarJpegHeredados()
        }
        val repositorio = Repositorio(
            api = ClienteRed.crear(),
            sesion = sesion,
            dao = BaseDatos.obtener(app).entradaDao(),
            selfies = selfies,
            huellaDisponible = {
                BiometricManager.from(app).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
            }
        )
        // Si la sesión guardada resulta irrecuperable (huella nueva, datos alterados),
        // no basta con borrar la sesión: se limpia todo lo local del socio
        // UNDISPATCHED: el borrado toma el cerrojo del repositorio en este mismo
        // instante, antes de que el socio pueda volver a iniciar sesión
        sesion.alDescartar = {
            segundoPlano.launch(start = CoroutineStart.UNDISPATCHED) { repositorio.borrarDatosLocales() }
        }
        sesionCreada = sesion
        repositorioCreado = repositorio

        // El ciclo de vida de toda la app, no de una actividad: ni un giro ni otra
        // actividad que tape a MainActivity cuentan como «salir de la app»
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) = alPasarASegundoPlano()
            override fun onStart(owner: LifecycleOwner) = alVolverAlPrimerPlano()
        })
    }

    /**
     * Enlace profundo (gymit://entrada/{id}) recibido y todavía no abierto. Lo
     * abre la navegación cuando se compone, es decir, después de la huella.
     * Vive aquí y no en la actividad para no perderlo si se recrea entre medias.
     */
    val enlacePendiente = MutableStateFlow<Uri?>(null)

    /** Tras este tiempo fuera de la app, volver a ella pide la huella otra vez. */
    const val SEGUNDOS_EN_SEGUNDO_PLANO = 120

    @Volatile private var enSegundoPlanoDesde: Long? = null

    private fun alPasarASegundoPlano() {
        enSegundoPlanoDesde = SystemClock.elapsedRealtime()
    }

    private fun alVolverAlPrimerPlano() {
        val desde = enSegundoPlanoDesde ?: return
        enSegundoPlanoDesde = null
        if (SystemClock.elapsedRealtime() - desde >= SEGUNDOS_EN_SEGUNDO_PLANO * 1000L) sesion.bloquear()
    }

    val sesion: SesionLocal get() = checkNotNull(sesionCreada) { "Dependencias sin iniciar" }
    val repositorio: Repositorio get() = checkNotNull(repositorioCreado) { "Dependencias sin iniciar" }

    fun enSegundoPlano(trabajo: suspend () -> Unit) {
        segundoPlano.launch { trabajo() }
    }
}
