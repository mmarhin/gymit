package es.uma.seguridad.gymit.datos

import android.util.Log
import es.uma.seguridad.gymit.BuildConfig

/* ==========================================================================
   LOS REGISTROS (P3.3, paso 5b)

   Regla de la sesión 3.6: en la variante que se publica no hay registros. Como
   no se puede confiar en acordarse de quitarlos, toda la aplicación escribe a
   través de aquí, y aquí sólo se escribe si la variante es de depuración.

   La única excepción es [error], que registra siempre, pero sólo el TIPO de la
   excepción: saber que algo falló es legítimo; publicar por qué (host,
   certificado, cuerpo de la respuesta) no lo es.

   La medida de resiliencia (Resiliencia.kt) escribe con Log directamente, a
   propósito: si no escribiese en publicación no habría forma de observarla
   donde importa. Su precio está escrito en docs/DISENO_SEGURIDAD.md, 4.6.
   ========================================================================== */

object Registro {

    fun d(etiqueta: String, mensaje: String) {
        if (BuildConfig.DEBUG) Log.d(etiqueta, mensaje)
    }

    fun w(etiqueta: String, mensaje: String) {
        if (BuildConfig.DEBUG) Log.w(etiqueta, mensaje)
    }

    fun error(etiqueta: String, e: Throwable) {
        Log.e(etiqueta, e.javaClass.simpleName)
    }
}
