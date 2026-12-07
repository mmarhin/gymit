package es.uma.seguridad.gymit.datos

import es.uma.seguridad.gymit.modelo.EstadoPase
import es.uma.seguridad.gymit.pase.FormatoPase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** La lógica del pase, con una firma falsa en lugar del Keystore. */
class GeneradorPaseTest {

    // Lo que devuelve la firma falsa: 72 bytes, como una firma ECDSA P-256 en DER
    private val firmaFalsa = ByteArray(72) { it.toByte() }
    private val firmados = mutableListOf<String>()
    private var respuesta: Firma = Firma.Hecha(firmaFalsa)
    private val generador = GeneradorPase(firmar = { mensaje -> firmados += mensaje; respuesta })

    private fun listo(e: EstadoPase) = (e as EstadoPase.Listo).pase

    @Test
    fun elPaseTieneElFormatoV2YLlevaLaFirma() {
        val pase = listo(generador.pase("ana", 1_796_670_061_000))
        assertTrue(pase.contenido, FormatoPase.tieneFormato(pase.contenido))
        assertTrue(pase.contenido.startsWith("gymit:v2:ana:1796670060:"))
        assertEquals(firmados.single(), pase.contenido.substringBeforeLast(':'))
        assertEquals(1796670060L, pase.emitido)
        assertEquals(29, pase.segundosRestantes)
    }

    @Test
    fun dentroDelPeriodoNoSeVuelveAFirmar() {
        val a = listo(generador.pase("ana", 1_796_670_061_000))
        val b = listo(generador.pase("ana", 1_796_670_089_999))
        assertEquals(a.contenido, b.contenido)
        assertEquals(1, firmados.size)
        assertEquals(1, b.segundosRestantes)
    }

    @Test
    fun nonceNuevoEnCadaPeriodoYParaCadaSocio() {
        val a = listo(generador.pase("ana", 1_796_670_061_000))
        val b = listo(generador.pase("ana", 1_796_670_091_000))
        val c = listo(generador.pase("luis", 1_796_670_092_000))
        val nonces = listOf(a, b, c).map { it.contenido.split(":")[4] }
        assertEquals(3, nonces.toSet().size)
        assertNotEquals(a.emitido, b.emitido)
        assertTrue(c.contenido.startsWith("gymit:v2:luis:"))
    }

    @Test
    fun sinHuellaRecienteElPaseSeBloqueaYNoQuedaNadaFirmado() {
        listo(generador.pase("ana", 1_796_670_061_000))
        respuesta = Firma.SinHuellaReciente
        assertEquals(EstadoPase.Bloqueado, generador.pase("ana", 1_796_670_091_000))
        // Y en cuanto vuelve a haber huella, se firma uno nuevo
        respuesta = Firma.Hecha(firmaFalsa)
        assertTrue(generador.pase("ana", 1_796_670_092_000) is EstadoPase.Listo)
    }

    @Test
    fun claveNoValidaEsClaveInvalidada() {
        respuesta = Firma.ClaveNoValida
        assertEquals(EstadoPase.ClaveInvalidada, generador.pase("ana", 1_796_670_061_000))
    }

    @Test
    fun olvidarObligaAFirmarOtraVez() {
        listo(generador.pase("ana", 1_796_670_061_000))
        generador.olvidar()
        listo(generador.pase("ana", 1_796_670_062_000))
        assertEquals(2, firmados.size)
    }
}
