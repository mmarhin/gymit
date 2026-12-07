package es.uma.seguridad.gymit.datos

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/* ==========================================================================
   LAS CLAVES DE GYMIT (P3.1, y la firma del pase)
   Teoría: sesión 3.3.

   Todo lo que la aplicación sabe de criptografía está aquí, y en ninguna
   línea aparece el material de una clave: hay nombres, propósitos y
   condiciones. Las tres claves las crea el Android Keystore y no salen de él.

   | Alias          | Tipo            | Protege                     | Condición de uso                       |
   |----------------|-----------------|-----------------------------|----------------------------------------|
   | gymit_sesion   | AES-256-GCM     | token, usuario, nombre, rol | Huella (BIOMETRIC_STRONG) en CADA uso   |
   | gymit_datos    | AES-256-GCM     | selfie e historial local    | Terminal desbloqueado                  |
   | gymit_pase     | EC P-256, firma | autenticidad del QR         | Huella en los últimos 120 s            |

   Las de sesión y pase se invalidan si se registra una huella nueva: quien
   añade su dedo al móvil del socio no hereda su sesión ni su pase.

   Por qué tres y no una: cada una tiene una condición distinta. La sesión se
   abre una vez por arranque (una huella). El historial y el selfie se leen y
   escriben a menudo y desde hilos sin pantalla, así que una clave que pidiera
   la huella en cada uso haría la app inutilizable; se acepta que estén
   protegidos sólo con el terminal bloqueado. El pase se firma cada 30 s, y
   pedir el dedo cada 30 s tampoco es razonable: de ahí la ventana.
   ========================================================================== */

object Cripto {

    const val ALIAS_SESION = "gymit_sesion"
    const val ALIAS_DATOS = "gymit_datos"
    const val ALIAS_PASE = "gymit_pase"

    /** Segundos que la clave del pase queda utilizable tras una huella. */
    const val VENTANA_PASE_SEGUNDOS = 120

    private const val ALMACEN = "AndroidKeyStore"
    private const val TRANSFORMACION = "AES/GCM/NoPadding"
    private const val BITS_ETIQUETA = 128
    private const val BYTES_NONCE = 12
    private const val SEPARADOR = ":"

    private fun almacen(): KeyStore = KeyStore.getInstance(ALMACEN).apply { load(null) }

    /* ----------------------------------------------------------------------
       LA CLAVE DE LA SESIÓN: cada operación exige la huella. El cifrador se
       entrega al diálogo biométrico y sólo vuelve utilizable si la huella es
       buena (ui/PuertaBiometrica.kt).
       ---------------------------------------------------------------------- */

    private fun claveSesion(): SecretKey {
        (almacen().getEntry(ALIAS_SESION, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generador = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ALMACEN)
        generador.init(
            KeyGenParameterSpec.Builder(ALIAS_SESION, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                // 0 segundos: autenticación por operación, ligada al cifrador concreto
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
                .build()
        )
        return generador.generateKey()
    }

    /** Cifrador para guardar la sesión. El sistema le asigna un nonce nuevo. */
    fun cifradorSesionParaCifrar(): Cipher =
        Cipher.getInstance(TRANSFORMACION).apply { init(Cipher.ENCRYPT_MODE, claveSesion()) }

    /** Cifrador para abrir ese paquete concreto: necesita el nonce con el que se cifró. */
    fun cifradorSesionParaDescifrar(paquete: String): Cipher {
        val nonce = Base64.decode(paquete.substringBefore(SEPARADOR), Base64.NO_WRAP)
        return Cipher.getInstance(TRANSFORMACION).apply {
            init(Cipher.DECRYPT_MODE, claveSesion(), GCMParameterSpec(BITS_ETIQUETA, nonce))
        }
    }

    /** nonce:cifrado, en base64. El nonce va dentro porque sin él no se descifra. */
    fun empaquetar(cifrador: Cipher, texto: String): String {
        val cifrado = cifrador.doFinal(texto.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cifrador.iv, Base64.NO_WRAP) + SEPARADOR +
            Base64.encodeToString(cifrado, Base64.NO_WRAP)
    }

    /** Si el paquete se ha tocado, doFinal lanza AEADBadTagException: es GCM haciendo su trabajo. */
    fun desempaquetar(cifrador: Cipher, paquete: String): String {
        val cifrado = Base64.decode(paquete.substringAfter(SEPARADOR), Base64.NO_WRAP)
        return String(cifrador.doFinal(cifrado), Charsets.UTF_8)
    }

    /* ----------------------------------------------------------------------
       LA CLAVE DE LOS DATOS: selfie e historial. Sin huella, pero sólo con el
       terminal desbloqueado.
       ---------------------------------------------------------------------- */

    private fun claveDatos(): SecretKey {
        (almacen().getEntry(ALIAS_DATOS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generador = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ALMACEN)
        generador.init(
            KeyGenParameterSpec.Builder(ALIAS_DATOS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUnlockedDeviceRequired(true)
                .build()
        )
        return generador.generateKey()
    }

    /** nonce (12 bytes) seguido del texto cifrado con su etiqueta. */
    fun cifrarDatos(claro: ByteArray): ByteArray {
        val cifrador = Cipher.getInstance(TRANSFORMACION).apply { init(Cipher.ENCRYPT_MODE, claveDatos()) }
        return cifrador.iv + cifrador.doFinal(claro)
    }

    fun descifrarDatos(paquete: ByteArray): ByteArray {
        require(paquete.size > BYTES_NONCE) { "Paquete demasiado corto" }
        val cifrador = Cipher.getInstance(TRANSFORMACION).apply {
            init(Cipher.DECRYPT_MODE, claveDatos(), GCMParameterSpec(BITS_ETIQUETA, paquete, 0, BYTES_NONCE))
        }
        return cifrador.doFinal(paquete, BYTES_NONCE, paquete.size - BYTES_NONCE)
    }

    /** Lo mismo para texto, en base64, para las columnas de la base de datos. */
    fun cifrarTexto(texto: String): String =
        Base64.encodeToString(cifrarDatos(texto.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)

    fun descifrarTexto(paquete: String): String =
        String(descifrarDatos(Base64.decode(paquete, Base64.NO_WRAP)), Charsets.UTF_8)

    /* ----------------------------------------------------------------------
       LA CLAVE DEL PASE: la credencial de acceso al gimnasio.

       Se crea al iniciar sesión (la anterior se destruye) y su parte pública se
       registra en el servidor, que es quien verifica cada QR. La privada no se
       puede exportar y sólo firma si ha habido huella en los últimos
       VENTANA_PASE_SEGUNDOS; si no, initSign lanza
       UserNotAuthenticatedException y la pantalla del pase pide el dedo.
       ---------------------------------------------------------------------- */

    fun nuevaClavePase(): PublicKey {
        almacen().deleteEntry(ALIAS_PASE)
        val generador = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ALMACEN)
        generador.initialize(
            KeyGenParameterSpec.Builder(ALIAS_PASE, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(VENTANA_PASE_SEGUNDOS, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
                .build()
        )
        return generador.generateKeyPair().public
    }

    fun hayClavePase(): Boolean = almacen().containsAlias(ALIAS_PASE)

    /** Firma ECDSA-SHA256 en DER. Lanza UserNotAuthenticatedException fuera de la ventana. */
    fun firmarPase(mensaje: String): ByteArray {
        val privada = almacen().getKey(ALIAS_PASE, null) as? PrivateKey
            ?: throw IllegalStateException("No hay clave de pase")
        return Signature.getInstance("SHA256withECDSA").run {
            initSign(privada)
            update(mensaje.toByteArray(Charsets.US_ASCII))
            sign()
        }
    }

    /* ----------------------------------------------------------------------
       BORRADO
       ---------------------------------------------------------------------- */

    fun borrar(alias: String) {
        almacen().deleteEntry(alias)
    }

    /** Al cerrar sesión: sin clave, lo cifrado que pudiera quedar es irrecuperable. */
    fun borrarTodo() {
        listOf(ALIAS_SESION, ALIAS_DATOS, ALIAS_PASE).forEach { alias ->
            try {
                borrar(alias)
            } catch (e: Exception) {
                Registro.w("Cripto", "No se ha podido borrar $alias: ${e.javaClass.simpleName}")
            }
        }
    }
}
