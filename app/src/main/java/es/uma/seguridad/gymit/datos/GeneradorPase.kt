package es.uma.seguridad.gymit.datos

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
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

/** Lo que devuelve un intento de firma: la firma DER, o por qué no se ha podido. */
sealed interface Firma {
    class Hecha(val der: ByteArray) : Firma
    /** La ventana de 120 s tras la huella ha caducado. */
    data object SinHuellaReciente : Firma
    /** La clave no existe o se ha invalidado (huella nueva). */
    data object ClaveNoValida : Firma
}

/** La firma de verdad: la clave gymit_pase del Android Keystore (Cripto.kt). */
fun firmarConKeystore(mensaje: String): Firma = try {
    Firma.Hecha(Cripto.firmarPase(mensaje))
} catch (e: UserNotAuthenticatedException) {
    Firma.SinHuellaReciente
} catch (e: KeyPermanentlyInvalidatedException) {
    // Se ha registrado una huella nueva: la clave ya no sirve para nadie
    Firma.ClaveNoValida
} catch (e: Exception) {
    Registro.w("GeneradorPase", "No se ha podido firmar: ${e.javaClass.simpleName}")
    Firma.ClaveNoValida
}

/**
 * @param firmar quién firma. En la app, el Keystore; en las pruebas unitarias,
 *   una función falsa, para probar la lógica del pase sin dispositivo.
 */
class GeneradorPase(
    private val firmar: (String) -> Firma = ::firmarConKeystore,
    private val aleatorio: SecureRandom = SecureRandom()
) {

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
            val der = when (val f = firmar(FormatoPase.mensajeAFirmar(contenido))) {
                is Firma.Hecha -> f.der
                Firma.SinHuellaReciente -> {
                    paseActual = null
                    return EstadoPase.Bloqueado
                }
                Firma.ClaveNoValida -> {
                    paseActual = null
                    return EstadoPase.ClaveInvalidada
                }
            }
            // java.util.Base64 (y no android.util) para poder probarlo en la JVM
            val firma64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(der)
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
