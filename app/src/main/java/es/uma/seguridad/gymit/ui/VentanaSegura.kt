package es.uma.seguridad.gymit.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import java.util.WeakHashMap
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

   Lleva un contador POR VENTANA porque en la transición entre dos pantallas
   seguras las dos están compuestas a la vez: si la que sale quitara la marca,
   la que entra se quedaría sin ella. Por ventana y no global, para que las
   pantallas de una ventana no decidan sobre la marca de otra.

   Lo que la marca no hace: no protege de una foto hecha con otro teléfono, ni
   de un servicio de accesibilidad que lea el árbol de la interfaz, ni de nada
   en un dispositivo con privilegios totales.
   ========================================================================== */

private val pantallasSeguras = WeakHashMap<Window, Int>()

@Composable
fun VentanaSegura() {
    val ventana = LocalContext.current.buscarActividad()?.window ?: return
    DisposableEffect(ventana) {
        pantallasSeguras[ventana] = (pantallasSeguras[ventana] ?: 0) + 1
        ventana.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            val quedan = (pantallasSeguras[ventana] ?: 1) - 1
            if (quedan <= 0) {
                pantallasSeguras.remove(ventana)
                ventana.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                pantallasSeguras[ventana] = quedan
            }
        }
    }
}

private tailrec fun Context.buscarActividad(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.buscarActividad()
    else -> null
}
