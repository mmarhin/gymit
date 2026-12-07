package es.uma.seguridad.gymit

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import java.security.MessageDigest

/*
 * MEDIDA DE RESILIENCIA ELEGIDA: COMPROBACIÓN DE LA FIRMA DEL PROPIO ARTEFACTO
 * (P3.3, paso 8)
 *
 * Contra qué protege: contra una copia reempaquetada de Gymit (decompilada,
 * modificada y vuelta a firmar con otra clave) que alguien distribuya para que
 * los socios inicien sesión en ella. Esa copia no puede vincular el móvil al
 * servidor (Repositorio.iniciarSesion se niega), así que no puede firmar pases.
 *
 * Qué hace: compara el SHA-256 del certificado con el que está firmado el APK
 * instalado con el del certificado del grupo (claves-grupo.jks, alias grupo).
 * Registra el resultado con la etiqueta RESILIENCIA, también en la variante
 * publicada, a propósito: si no, no se podría observar donde importa. El
 * precio es que el artefacto anuncia que la medida existe; está escrito en el
 * documento de diseño (apartado 4.6).
 *
 * Su límite: quien reempaqueta puede borrar también esta comprobación o la
 * llamada que la usa. Lo medimos nosotros mismos y está en el documento con el
 * tiempo que costó. Es una medida que encarece, no una barrera.
 *
 * Por qué ésta y no detectar root o instrumentación: la de root da falsos
 * positivos en el emulador (las imágenes se compilan con claves de prueba) y la
 * de instrumentación no protege el dato más sensible, que es la clave del pase
 * y ya está en el Keystore. La de la firma protege la vinculación del móvil,
 * que es lo que convierte una app copiada en una credencial.
 */
object Resiliencia {

    /** SHA-256 del certificado del grupo, en minúsculas y sin separadores. */
    private const val FIRMA_ESPERADA = "f7e67c9505c74499ca724623091348af2aff02f0e53409e1644606b9496106e6"

    private const val ETIQUETA = "RESILIENCIA"

    @Volatile
    var firmaCorrecta: Boolean = false
        private set

    fun comprobar(contexto: Context) {
        val resumenes = try {
            val info = contexto.packageManager.getPackageInfo(
                contexto.packageName, PackageManager.GET_SIGNING_CERTIFICATES
            )
            val firmas = info.signingInfo?.let {
                if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory
            } ?: emptyArray()
            firmas.map { firma ->
                MessageDigest.getInstance("SHA-256").digest(firma.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            }
        } catch (e: Exception) {
            emptyList()
        }

        firmaCorrecta = FIRMA_ESPERADA in resumenes
        if (firmaCorrecta) {
            Log.i(ETIQUETA, "Firma correcta")
        } else {
            Log.w(ETIQUETA, "FIRMA DISTINTA DE LA ESPERADA: esperada $FIRMA_ESPERADA, encontrada ${resumenes.joinToString()}")
        }
    }
}
