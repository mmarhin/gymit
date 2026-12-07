package es.uma.seguridad.gymit.torno

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import es.uma.seguridad.gymit.torno.datos.Motivo
import es.uma.seguridad.gymit.torno.datos.RepositorioTorno
import es.uma.seguridad.gymit.torno.datos.Resultado
import es.uma.seguridad.gymit.torno.datos.Veredicto
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URL
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import javax.net.ssl.HttpsURLConnection

/**
 * Prueba de punta a punta del torno contra el backend del grupo (variante de
 * depuración, con el backend en marcha y «adb reverse tcp:8443 tcp:8443»).
 *
 * Hace de móvil del socio: inicia sesión como «luis», registra una clave EC
 * P-256 propia en /api/dispositivo y firma pases con ella. Después usa el
 * RepositorioTorno real (red, política de red, sesión cifrada) para validarlos.
 *
 *     ./gradlew :torno:connectedDebugAndroidTest
 */
@RunWith(AndroidJUnit4::class)
class ValidacionPaseTest {

    private val base = "https://localhost:8443/"

    private fun post(ruta: String, cuerpo: JSONObject, token: String? = null): Pair<Int, String> {
        val c = URL(base + ruta).openConnection() as HttpsURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        c.outputStream.use { it.write(cuerpo.toString().toByteArray()) }
        val codigo = c.responseCode
        val texto = (if (codigo < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
        return codigo to texto
    }

    private fun pase(usuario: String, emitido: Long, clave: PrivateKey): String {
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val mensaje = "gymit:v2:$usuario:$emitido:$nonce"
        val firma = Signature.getInstance("SHA256withECDSA").run {
            initSign(clave); update(mensaje.toByteArray()); sign()
        }
        return "$mensaje:" + Base64.encodeToString(firma, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    @Test
    fun elServidorDecideConLaFirmaDelMovilDelSocio() = runBlocking {
        // El «móvil» de luis: una clave suya, registrada en el servidor
        val par = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val (c1, login) = post("api/login", JSONObject().put("usuario", "luis").put("clave", "Practica2024"))
        assertEquals(200, c1)
        val tokenSocio = JSONObject(login).getString("token")
        val (c2, _) = post(
            "api/dispositivo",
            JSONObject().put("clave_publica", Base64.encodeToString(par.public.encoded, Base64.NO_WRAP)),
            tokenSocio
        )
        assertEquals(204, c2)

        // El torno de verdad
        val contexto = InstrumentationRegistry.getInstrumentation().targetContext
        val torno = RepositorioTorno(contexto)
        assertTrue(torno.entrar("admin", "Administrador") is Resultado.Exito)

        val ahora = System.currentTimeMillis() / 1000 / 30 * 30
        val bueno = pase("luis", ahora, par.private)

        val v1 = torno.validar(bueno)
        assertTrue("Esperaba concedido y fue $v1", v1 is Veredicto.Concedido && v1.nombre == "Luis Moreno")
        assertEquals(Veredicto.Denegado(Motivo.YaUsado, "luis"), torno.validar(bueno))

        // Firmado por otra clave (un QR fabricado a nombre de luis)
        val otra = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        // y el torno no enseña el usuario que trae el QR, porque no está acreditado
        assertEquals(Veredicto.Denegado(Motivo.FirmaNoValida, null), torno.validar(pase("luis", ahora, otra.private)))

        // Caducado
        assertEquals(Veredicto.Denegado(Motivo.Caducado, "luis"), torno.validar(pase("luis", ahora - 120, par.private)))

        // Cualquier QR que no es un pase ni llega al servidor
        assertEquals(Veredicto.Denegado(Motivo.NoEsUnPase), torno.validar("https://example.com"))

        torno.salir()
        assertTrue(!torno.haySesion())
    }
}
