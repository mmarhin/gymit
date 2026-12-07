package es.uma.seguridad.gymit

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import es.uma.seguridad.gymit.datos.Repositorio
import es.uma.seguridad.gymit.ui.Navegacion
import es.uma.seguridad.gymit.ui.PuertaBiometrica
import es.uma.seguridad.gymit.ui.theme.GymitTheme

/**
 * Punto de entrada.
 *
 * Cambios del Bloque III:
 * - Es una FragmentActivity: el diálogo de la huella se apoya en el gestor de
 *   fragmentos para sobrevivir a que el sistema recree la actividad.
 * - La sesión y el repositorio son UNA instancia por proceso (Dependencias),
 *   compartida por la puerta biométrica y el modelo de vista, también cuando
 *   la actividad se recrea por un cambio de configuración. La sesión vuelve a
 *   bloquearse (huella) en cada arranque, en cada enlace que llega de fuera y
 *   al volver a la app tras más de dos minutos fuera de ella.
 * - Es singleTask (manifiesto): un enlace con la app abierta no apila otra
 *   instancia, llega por onNewIntent.
 * - Toda la navegación va dentro de la puerta: con la sesión bloqueada no se
 *   compone ninguna pantalla.
 * - FLAG_SECURE ya no se pone aquí para toda la ventana: lo pone cada pantalla
 *   que lo necesita (ui/VentanaSegura.kt).
 * - Lo primero que se hace es la medida de resiliencia (P3.3 paso 8).
 */
class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Resiliencia.comprobar(this)
        // Android 15+ dibuja siempre de borde a borde; cada pantalla reserva su hueco
        enableEdgeToEdge()

        Dependencias.iniciar(this)
        val repositorio = Dependencias.repositorio
        /*
         * La sesión vive en Dependencias para sobrevivir a los cambios de
         * configuración, pero cada arranque nuevo tiene que pasar por la huella.
         * savedInstanceState sólo es null en un arranque nuevo.
         */
        if (savedInstanceState == null) {
            Dependencias.sesion.bloquear()
            recogerEnlace(intent)
        }

        setContent {
            GymitTheme {
                PuertaBiometrica(
                    actividad = this@MainActivity,
                    sesion = Dependencias.sesion,
                    // Cancelar antes de guardar la sesión es cerrarla del todo: token, claves y datos
                    onCancelar = { Dependencias.enSegundoPlano { repositorio.cerrarSesion() } }
                ) {
                    val vistaModelo: VistaModelo = viewModel(factory = FabricaVistaModelo(repositorio))
                    Navegacion(
                        vistaModelo = vistaModelo,
                        enlacePendiente = Dependencias.enlacePendiente,
                        onEnlaceAbierto = { Dependencias.enlacePendiente.value = null }
                    )
                }
            }
        }
    }

    /**
     * Un enlace que llega con la app ya abierta entra por aquí (singleTask). Es
     * una invocación externa más, así que también vuelve a bloquear la sesión.
     */
    override fun onNewIntent(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) {
            Dependencias.sesion.bloquear()
            recogerEnlace(intent)
            // A la navegación no le llega el enlace por su cuenta (ver recogerEnlace)
            super.onNewIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
        } else {
            super.onNewIntent(intent)
        }
    }

    override fun onStart() {
        super.onStart()
        Dependencias.alVolverAlPrimerPlano()
    }

    override fun onStop() {
        super.onStop()
        // Un giro o el modo oscuro también pasan por onStop: eso no es salir de la app
        if (!isChangingConfigurations) Dependencias.alPasarASegundoPlano()
    }

    /**
     * El enlace se guarda para abrirlo después de la huella y se quita del
     * intent de la actividad. Si se le dejara a Navigation, al venir con
     * FLAG_ACTIVITY_NEW_TASK relanzaría la tarea con otra actividad (que
     * volvería a pedir la huella), y lo volvería a abrir cada vez que la
     * navegación se compone de nuevo tras desbloquear.
     */
    private fun recogerEnlace(intent: Intent?) {
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        Dependencias.enlacePendiente.value = uri
        setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
    }
}

class FabricaVistaModelo(private val repositorio: Repositorio) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        VistaModelo(repositorio) as T
}
