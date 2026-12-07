package es.uma.seguridad.gymit.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/* ==========================================================================
   VENTANA SEGURA, SÓLO DONDE HACE FALTA (P3.3, paso 5a)

   Marca la ventana con FLAG_SECURE mientras la pantalla que lo llama está
   visible, y lo quita al salir. Con la marca, la miniatura de la vista de
   recientes sale en blanco y las capturas salen en negro.

   En el Bloque II la marca estaba puesta en MainActivity para TODA la ventana.
   Se quitó de ahí: también impide al socio hacer sus propias capturas, y se
   pone donde hay algo que ocultar. En Gymit eso es todo salvo el acceso y la
   puerta de la huella:
     - Pase: el QR es la credencial de entrada (aunque caduque en 30 s).
     - Historial y detalle: a qué hora entra y sale el socio.
     - Perfil: DNI, correo y selfie.
     - Alta: la vista previa de la cámara frontal.

   Lleva un contador porque en la transición entre dos pantallas seguras las
   dos están compuestas a la vez: si la que sale quitara la marca, la que entra
   se quedaría sin ella.

   Lo que la marca no hace: no protege de una foto hecha con otro teléfono, ni
   de un servicio de accesibilidad que lea el árbol de la interfaz, ni de nada
   en un dispositivo con privilegios totales.
   ========================================================================== */

private var pantallasSeguras = 0

@Composable
fun VentanaSegura() {
    val actividad = LocalContext.current.buscarActividad() ?: return
    DisposableEffect(actividad) {
        pantallasSeguras++
        actividad.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            pantallasSeguras--
            if (pantallasSeguras <= 0) {
                pantallasSeguras = 0
                actividad.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

private tailrec fun Context.buscarActividad(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.buscarActividad()
    else -> null
}
