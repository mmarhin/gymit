package es.uma.seguridad.gymit.datos

import android.content.Context
import es.uma.seguridad.gymit.modelo.Selfie
import java.io.File
import java.security.MessageDigest

/* ==========================================================================
   EL SELFIE DEL ALTA, CIFRADO (P3.1)

   La foto que el socio se hace con la cámara frontal al darse de alta. Va en
   el directorio privado de la aplicación (files/selfie/), nunca en la galería,
   y ahora CIFRADA con la clave gymit_datos (AES-256-GCM, Android Keystore).

   El nombre del fichero tampoco dice de quién es: es el SHA-256 del usuario,
   no el usuario en claro (en el Bloque II era files/selfie/<usuario>.jpg).

   Lo que no cubre: mientras se muestra, la imagen descifrada está en la
   memoria del proceso; y la clave no exige huella, sólo terminal
   desbloqueado (ver Cripto.kt). Escrito en el documento de diseño, 2 y 5.
   ========================================================================== */

class AlmacenSelfie(contexto: Context) {

    private val carpeta = File(contexto.filesDir, CARPETA)

    private fun fichero(usuario: String) = File(carpeta, "${resumen(usuario)}.bin")

    fun guardar(usuario: String, jpeg: ByteArray): Selfie {
        carpeta.mkdirs()
        val destino = fichero(usuario)
        // Se escribe en uno temporal y se renombra: nunca queda un fichero a medias
        val temporal = File(carpeta, "${destino.name}.tmp")
        temporal.writeBytes(Cripto.cifrarDatos(jpeg))
        temporal.renameTo(destino)
        return Selfie(jpeg, destino.lastModified())
    }

    /** El selfie descifrado, o null si no hay o si ya no se puede descifrar (clave borrada). */
    fun obtener(usuario: String): Selfie? {
        val origen = fichero(usuario).takeIf { it.exists() } ?: return null
        return try {
            Selfie(Cripto.descifrarDatos(origen.readBytes()), origen.lastModified())
        } catch (e: Exception) {
            Registro.w("AlmacenSelfie", "Selfie ilegible: ${e.javaClass.simpleName}")
            // Sólo se borra lo que ya no se podrá leer nunca; un fallo pasajero del
            // Keystore (terminal recién bloqueado) deja el fichero donde está
            if (Cripto.esIrrecuperable(e)) origen.delete()
            null
        }
    }

    fun borrar(usuario: String) {
        fichero(usuario).delete()
    }

    /** El Bloque II guardaba los selfies en claro como <usuario>.jpg. */
    internal fun borrarJpegHeredados() {
        carpeta.listFiles { _, nombre -> nombre.endsWith(".jpg") }?.forEach { fichero ->
            if (!fichero.delete() && fichero.exists()) {
                Registro.w("AlmacenSelfie", "No se pudo retirar un selfie antiguo")
            }
        }
    }

    /** Todos los selfies de este móvil, sea de quien sea (al cerrar o descartar la sesión). */
    fun borrarTodo() {
        carpeta.listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val CARPETA = "selfie"

        /** SHA-256 en hexadecimal: identifica al propietario sin escribir su nombre en disco. */
        fun resumen(texto: String): String =
            MessageDigest.getInstance("SHA-256").digest(texto.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
