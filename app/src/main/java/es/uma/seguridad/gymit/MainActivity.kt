package es.uma.seguridad.gymit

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
 *   la actividad se recrea.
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
