package es.uma.seguridad.gymit.ui

import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import javax.crypto.Cipher

/* ==========================================================================
   EL DIÁLOGO DE LA HUELLA

   Dos usos, y la diferencia importa:

   1. Con objeto criptográfico (sesión). El cifrador se entrega al diálogo y
      se recoge del resultado: sin huella buena no hay cifrador utilizable, y
      la garantía está en el hardware, no en un if de este proceso.

   2. Sin objeto (pase). La clave del pase está ligada a una ventana de 120 s
      tras una huella: aquí sólo se abre esa ventana. Lo que se gana es no pedir
      el dedo cada 30 s; lo que se pierde está escrito en Cripto.kt.

   Sólo BIOMETRIC_STRONG, sin PIN como alternativa: las claves se crearon con
   AUTH_BIOMETRIC_STRONG y no aceptarían la credencial del dispositivo.
   ========================================================================== */

fun pedirHuellaConCifrador(
    actividad: FragmentActivity,
    titulo: String,
    subtitulo: String,
    cifrador: Cipher,
    onCorrecta: (Cipher) -> Unit,
    onFallo: (String) -> Unit
) {
    dialogo(actividad, onFallo) { resultado ->
        val autorizado = resultado.cryptoObject?.cipher
        if (autorizado == null) onFallo("El sistema no ha devuelto el objeto criptográfico.")
        else onCorrecta(autorizado)
    }.authenticate(info(titulo, subtitulo), BiometricPrompt.CryptoObject(cifrador))
}

fun pedirHuella(
    actividad: FragmentActivity,
    titulo: String,
    subtitulo: String,
    onCorrecta: () -> Unit,
    onFallo: (String) -> Unit
) {
    dialogo(actividad, onFallo) { onCorrecta() }.authenticate(info(titulo, subtitulo))
}

private fun dialogo(
    actividad: FragmentActivity,
    onFallo: (String) -> Unit,
    onCorrecta: (BiometricPrompt.AuthenticationResult) -> Unit
) = BiometricPrompt(
    actividad,
    ContextCompat.getMainExecutor(actividad),
    object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(resultado: BiometricPrompt.AuthenticationResult) =
            onCorrecta(resultado)

        override fun onAuthenticationError(codigo: Int, mensaje: CharSequence) {
            // Cancelar es un resultado legítimo; no se enseña el mensaje del sistema tal cual
            onFallo(
                when (codigo) {
                    BiometricPrompt.ERROR_NO_BIOMETRICS, BiometricPrompt.ERROR_HW_NOT_PRESENT,
                    BiometricPrompt.ERROR_HW_UNAVAILABLE, BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL ->
                        "Este móvil no tiene ninguna huella registrada. Regístrala en Ajustes para usar Gymit."
                    BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                        "Demasiados intentos. Espera un poco y vuelve a probar."
                    else -> "No se ha completado la verificación."
                }
            )
        }

        override fun onAuthenticationFailed() {
            // Huella no reconocida: el diálogo sigue abierto
        }
    }
)

private fun info(titulo: String, subtitulo: String) = BiometricPrompt.PromptInfo.Builder()
    .setTitle(titulo)
    .setSubtitle(subtitulo)
    .setAllowedAuthenticators(BIOMETRIC_STRONG)
    .setNegativeButtonText("Cancelar")
    .build()
