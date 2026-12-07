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
 *   la actividad se recrea por un cambio de configuración. Cada arranque nuevo
 *   vuelve a bloquear la sesión, así que siempre se pide la huella.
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
         * configuración, pero cada arranque nuevo de la app tiene que pasar por la
         * huella: si no, un enlace profundo lanzado por otra app, o volver a abrir
         * Gymit tras salir con «atrás», entrarían con la sesión que quedó abierta en
         * memoria. savedInstanceState sólo es null en un arranque nuevo.
         */
        if (savedInstanceState == null) Dependencias.sesion.bloquear()

        /*
         * Un enlace profundo que llega con FLAG_ACTIVITY_NEW_TASK (el caso normal
         * cuando lo lanza otra app) hace que Navigation relance la tarea entera con
         * una actividad nueva para construir la pila. Esa actividad nueva volvería
         * a bloquear la sesión y el socio tendría que poner el dedo dos veces.
         * Con CLEAR_TASK, Navigation construye la pila en esta misma actividad.
         */
        if (intent?.action == Intent.ACTION_VIEW && intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0) {
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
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
                    Navegacion(vistaModelo)
                }
            }
        }
    }
}

class FabricaVistaModelo(private val repositorio: Repositorio) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        VistaModelo(repositorio) as T
}
