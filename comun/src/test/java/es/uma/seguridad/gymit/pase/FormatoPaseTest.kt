package es.uma.seguridad.gymit.pase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** El formato v2 del pase: lo que se firma y la forma que el torno acepta antes de preguntar al servidor. */
class FormatoPaseTest {

    private val nonce = "0123456789abcdef0123456789abcdef"
    // Una firma ECDSA P-256 en DER ocupa 70-72 bytes: 94-96 caracteres en base64url
    private val firma = "MEUCIQ" + "A".repeat(88)

    @Test
    fun loQueSeFirmaSonLosCincoPrimerosCampos() {
        assertEquals("gymit:v2:ana:1793883630:$nonce", FormatoPase.mensajeAFirmar(ContenidoPase("ana", 1793883630, nonce)))
    }

    @Test
    fun componerAnadeLaFirmaYElTornoLoReconoce() {
        val texto = FormatoPase.componer(ContenidoPase("ana", 1793883630, nonce), firma)
        assertEquals("gymit:v2:ana:1793883630:$nonce:$firma", texto)
        assertTrue(FormatoPase.tieneFormato(texto))
    }

    @Test
    fun rechazaLoQueNoEsUnPase() {
        listOf(
            "",
            "https://example.com",
            "gymit:v1:ana:1793883630:$nonce",                  // versión 1, sin firma: ya no vale
            "gymit:v2:ana:1793883630:$nonce",                  // falta la firma
            "otra:v2:ana:1793883630:$nonce:$firma",            // prefijo ajeno
            "gymit:v2:Ana Ruiz:1793883630:$nonce:$firma",      // usuario con espacio y mayúsculas
            "gymit:v2:ana:hoy:$nonce:$firma",                  // hora que no es un número
            "gymit:v2:ana:-5:$nonce:$firma",                   // hora negativa
            "gymit:v2:ana:1793883630:xyz:$firma",              // nonce que no es hexadecimal
            "gymit:v2:ana:1793883630:$nonce:corta",            // firma demasiado corta
            "gymit:v2:ana:1793883630:$nonce:$firma:extra"      // campos de más
        ).forEach { assertFalse(it, FormatoPase.tieneFormato(it)) }
    }

    @Test
    fun noComponeLoQueNoSabriaLeer() {
        listOf(
            ContenidoPase("Ana Ruiz", 1793883630, nonce),
            ContenidoPase("ana", 1793883630, "xyz"),
            ContenidoPase("ana", 0, nonce)
        ).forEach { pase ->
            assertThrows(IllegalArgumentException::class.java) { FormatoPase.mensajeAFirmar(pase) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            FormatoPase.componer(ContenidoPase("ana", 1793883630, nonce), "firma con espacios")
        }
    }
}
