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

   La sesión del socio NO usa esto: su clave exige la huella en cada operación
   y el cifrador pasa por BiometricPrompt (app/datos/Cripto.kt).
   ========================================================================== */

object CifradoLocal {

    private const val ALMACEN = "AndroidKeyStore"
    private const val TRANSFORMACION = "AES/GCM/NoPadding"
    private const val BITS_ETIQUETA = 128
    private const val BYTES_NONCE = 12

    private fun almacen(): KeyStore = KeyStore.getInstance(ALMACEN).apply { load(null) }

    /**
     * La condición de uso de una clave se fija al crearla y no se puede cambiar.
     * Por eso va dentro del nombre real de la clave: pedir el mismo alias con
     * otra condición da otra clave, en lugar de usar en silencio la que ya había
     * (y creer que el dato está protegido por el desbloqueo cuando no lo está).
     */
    private fun aliasReal(alias: String, terminalDesbloqueado: Boolean) =
        if (terminalDesbloqueado) "$alias.desbloqueado" else alias

    /**
     * La clave del alias, creándola la primera vez.
     * @param terminalDesbloqueado sólo utilizable con el terminal desbloqueado.
     */
    private fun clave(aliasPedido: String, terminalDesbloqueado: Boolean): SecretKey {
        val alias = aliasReal(aliasPedido, terminalDesbloqueado)
        (almacen().getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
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

    fun cifrar(alias: String, claro: ByteArray, terminalDesbloqueado: Boolean): ByteArray {
        val cifrador = Cipher.getInstance(TRANSFORMACION).apply { init(Cipher.ENCRYPT_MODE, clave(alias, terminalDesbloqueado)) }
        return cifrador.iv + cifrador.doFinal(claro)
    }

    /**
     * Descifrar nunca crea la clave: si ya no existe (se borró al cerrar sesión),
     * lo cifrado con ella es irrecuperable y se lanza IllegalStateException en
     * lugar de generar una clave nueva que sólo serviría para fallar.
     */
    fun descifrar(alias: String, paquete: ByteArray, terminalDesbloqueado: Boolean): ByteArray {
        require(paquete.size > BYTES_NONCE) { "Paquete demasiado corto" }
        val clave = (almacen().getEntry(aliasReal(alias, terminalDesbloqueado), null) as? KeyStore.SecretKeyEntry)?.secretKey
            ?: throw IllegalStateException("No existe la clave $alias")
        val cifrador = Cipher.getInstance(TRANSFORMACION).apply {
            init(Cipher.DECRYPT_MODE, clave, GCMParameterSpec(BITS_ETIQUETA, paquete, 0, BYTES_NONCE))
        }
        return cifrador.doFinal(paquete, BYTES_NONCE, paquete.size - BYTES_NONCE)
    }

    /** Lo mismo para texto, en base64, para preferencias y columnas de la base de datos. */
    fun cifrarTexto(alias: String, texto: String, terminalDesbloqueado: Boolean): String =
        Base64.encodeToString(cifrar(alias, texto.toByteArray(Charsets.UTF_8), terminalDesbloqueado), Base64.NO_WRAP)

    fun descifrarTexto(alias: String, paquete: String, terminalDesbloqueado: Boolean): String =
        String(descifrar(alias, Base64.decode(paquete, Base64.NO_WRAP), terminalDesbloqueado), Charsets.UTF_8)

    /** Borra la clave del alias, con cualquiera de las dos condiciones. */
    fun borrar(alias: String) {
        almacen().apply {
            deleteEntry(aliasReal(alias, false))
            deleteEntry(aliasReal(alias, true))
        }
    }
}
