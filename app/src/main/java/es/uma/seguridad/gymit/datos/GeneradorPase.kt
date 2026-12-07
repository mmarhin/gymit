package es.uma.seguridad.gymit.datos

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import android.util.Base64
import es.uma.seguridad.gymit.modelo.EstadoPase
import es.uma.seguridad.gymit.modelo.Pase
import es.uma.seguridad.gymit.modelo.VIGENCIA_PASE_SEGUNDOS
import es.uma.seguridad.gymit.pase.ContenidoPase
import es.uma.seguridad.gymit.pase.FormatoPase
import java.security.SecureRandom

/* ==========================================================================
   EL PASE DE ACCESO, FIRMADO (Bloque III)

       gymit:v2:<usuario>:<emitido>:<nonce>:<firma>

   La firma la hace la clave gymit_pase del Android Keystore (Cripto.kt), que
   sólo firma si ha habido huella en los últimos 120 segundos. Su parte
   pública la tiene el servidor, que es quien verifica cada pase en el torno.
   Sin el móvil del socio y su dedo no se puede fabricar un pase válido: ni
   cambiando el usuario, ni copiando el formato, ni con la contraseña.

   Cada periodo de 30 s se firma UNA vez y se guarda: el QR no cambia en cada
   redibujado y no se gasta una firma por segundo. Si al empezar un periodo la
   ventana de la huella ha caducado, el estado pasa a Bloqueado y la pantalla
   pide el dedo; el pase anterior ya no vale para nada porque ha caducado.
   ========================================================================== */

class GeneradorPase(private val aleatorio: SecureRandom = SecureRandom()) {

    private var periodoActual = -1L
    private var usuarioActual = ""
    private var paseActual: Pase? = null

    @Synchronized
    fun pase(usuario: String, ahoraMs: Long): EstadoPase {
        val segundos = ahoraMs / 1000
        val periodo = segundos / VIGENCIA_PASE_SEGUNDOS
        val emitido = periodo * VIGENCIA_PASE_SEGUNDOS
        val restantes = (emitido + VIGENCIA_PASE_SEGUNDOS - segundos).toInt()

        // Nonce y firma nuevos en cada periodo, y también si cambia el socio
        if (periodo != periodoActual || usuario != usuarioActual || paseActual == null) {
            val contenido = ContenidoPase(usuario, emitido, nuevoNonce())
            val mensaje = FormatoPase.mensajeAFirmar(contenido)
            val firma = try {
                Cripto.firmarPase(mensaje)
            } catch (e: UserNotAuthenticatedException) {
                paseActual = null
                return EstadoPase.Bloqueado
            } catch (e: KeyPermanentlyInvalidatedException) {
                // Se ha registrado una huella nueva: la clave ya no existe para nadie
                paseActual = null
                return EstadoPase.ClaveInvalidada
            } catch (e: Exception) {
                Registro.w("GeneradorPase", "No se ha podido firmar: ${e.javaClass.simpleName}")
                paseActual = null
                return EstadoPase.ClaveInvalidada
            }
            val firma64 = Base64.encodeToString(firma, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            periodoActual = periodo
            usuarioActual = usuario
            paseActual = Pase(FormatoPase.componer(contenido, firma64), emitido, restantes)
        }
        return EstadoPase.Listo(paseActual!!.copy(segundosRestantes = restantes))
    }

    /** Al cerrar sesión o cambiar de socio no debe quedar ningún pase firmado en memoria. */
    @Synchronized
    fun olvidar() {
        periodoActual = -1L
        usuarioActual = ""
        paseActual = null
    }

    private fun nuevoNonce(): String {
        val bytes = ByteArray(16)
        aleatorio.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
