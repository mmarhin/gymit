package es.uma.seguridad.gymit.seguridad

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/* ==========================================================================
   CIFRADO LOCAL CON UNA CLAVE AES-256-GCM DEL ANDROID KEYSTORE

   Lo comparten las dos apps para los datos que se cifran sin huella: el
   historial y el selfie del socio (alias gymit_datos) y la sesión del torno
   (alias gymit_torno_sesion). Una sola implementación que auditar.

   Formato: nonce (12 bytes, lo genera el Keystore en cada init) seguido del
   texto cifrado con su etiqueta de 128 bits. Un paquete alterado no se
   descifra (AEADBadTagException).

   Cada llamador pide UNA vez su ClaveLocal (alias y condición) y la usa para
   cifrar y descifrar: así la condición no se repite en cada llamada y no
   puede quedar desparejada entre cifrar y descifrar.

   La sesión del socio NO usa esto: su clave exige la huella en cada operación
   y el cifrador pasa por BiometricPrompt (app/datos/Cripto.kt).
   ========================================================================== */

object CifradoLocal {

    /** La clave de un alias con su condición de uso, para cifrar y descifrar con ella. */
    fun clave(alias: String, terminalDesbloqueado: Boolean) = ClaveLocal(alias, terminalDesbloqueado)

    /** Borra la clave del alias, con cualquiera de las dos condiciones. */
    fun borrar(alias: String) {
        almacen.deleteEntry(aliasReal(alias, false))
        almacen.deleteEntry(aliasReal(alias, true))
    }

    private const val ALMACEN = "AndroidKeyStore"

    /*
     * Se carga una vez. Una instancia de AndroidKeyStore no guarda copia de las
     * claves: cada consulta va a keystore2, así que ve las que se crean y se
     * borran después.
     */
    internal val almacen: KeyStore by lazy { KeyStore.getInstance(ALMACEN).apply { load(null) } }

    /**
     * La condición de uso de una clave se fija al crearla y no se puede cambiar.
     * Por eso va dentro del nombre real de la clave: pedir el mismo alias con
     * otra condición da otra clave, en lugar de usar en silencio la que ya había
     * (y creer que el dato está protegido por el desbloqueo cuando no lo está).
     */
    internal fun aliasReal(alias: String, terminalDesbloqueado: Boolean) =
        if (terminalDesbloqueado) "$alias.desbloqueado" else alias

    internal fun crear(alias: String, terminalDesbloqueado: Boolean): SecretKey {
        val generador = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ALMACEN)
        generador.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUnlockedDeviceRequired(terminalDesbloqueado)
                .build()
        )
        return generador.generateKey()
    }
}

/**
 * @param terminalDesbloqueado la clave sólo se puede usar con el terminal desbloqueado.
 */
class ClaveLocal internal constructor(alias: String, private val terminalDesbloqueado: Boolean) {

    private val aliasReal = CifradoLocal.aliasReal(alias, terminalDesbloqueado)

    private fun existente(): SecretKey? =
        (CifradoLocal.almacen.getEntry(aliasReal, null) as? KeyStore.SecretKeyEntry)?.secretKey

    /** Cifrar crea la clave la primera vez. */
    fun cifrar(claro: ByteArray): ByteArray {
        val clave = existente() ?: CifradoLocal.crear(aliasReal, terminalDesbloqueado)
        val cifrador = Cipher.getInstance(TRANSFORMACION).apply { init(Cipher.ENCRYPT_MODE, clave) }
        return cifrador.iv + cifrador.doFinal(claro)
    }

    /**
     * Descifrar nunca crea la clave: si ya no existe (se borró al cerrar sesión),
     * lo cifrado con ella es irrecuperable y se lanza IllegalStateException en
     * lugar de generar una clave nueva que sólo serviría para fallar.
     */
    fun descifrar(paquete: ByteArray): ByteArray {
        require(paquete.size > BYTES_NONCE) { "Paquete demasiado corto" }
        val clave = existente() ?: throw IllegalStateException("No existe la clave $aliasReal")
        val cifrador = Cipher.getInstance(TRANSFORMACION).apply {
            init(Cipher.DECRYPT_MODE, clave, GCMParameterSpec(BITS_ETIQUETA, paquete, 0, BYTES_NONCE))
        }
        return cifrador.doFinal(paquete, BYTES_NONCE, paquete.size - BYTES_NONCE)
    }

    /** Lo mismo para texto, en base64, para preferencias y columnas de la base de datos. */
    fun cifrarTexto(texto: String): String =
        Base64.encodeToString(cifrar(texto.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)

    fun descifrarTexto(paquete: String): String =
        String(descifrar(Base64.decode(paquete, Base64.NO_WRAP)), Charsets.UTF_8)

    private companion object {
        const val TRANSFORMACION = "AES/GCM/NoPadding"
        const val BITS_ETIQUETA = 128
        const val BYTES_NONCE = 12
    }
}
