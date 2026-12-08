package es.uma.seguridad.gymit.datos

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LimpiezaAlmacenamientoTest {
    @Test
    fun retiraLosDatosDelBloqueDosYConservaLosCifrados() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val temporal = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "almacen-").toFile()
        val nombrePreferencias = temporal.name
        val preferencias = app.getSharedPreferences(nombrePreferencias, 0)
        val contexto = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = preferencias
            override fun getFilesDir(): File = temporal
        }

        try {
            val camposHeredados = listOf("token", "usuario", "nombre", "rol")
            val datosCifrados = "nonce:cifrado"
            val editor = preferencias.edit().putString(SesionLocal.CLAVE_DATOS, datosCifrados)
            camposHeredados.forEach { editor.putString(it, "dato de prueba") }
            editor.commit()

            val carpeta = File(temporal, AlmacenSelfie.CARPETA).apply { mkdir() }
            val jpeg = File(carpeta, "socio.jpg").apply { writeText("selfie antiguo") }
            val cifrado = File(carpeta, "resumen.bin").apply { writeText("selfie cifrado") }
            val sesion = SesionLocal(contexto)
            val selfies = AlmacenSelfie(contexto)

            repeat(2) {
                sesion.borrarPreferenciasHeredadas()
                selfies.borrarJpegHeredados()
            }

            camposHeredados.forEach { assertFalse(preferencias.contains(it)) }
            assertEquals(datosCifrados, preferencias.getString(SesionLocal.CLAVE_DATOS, null))
            assertEquals(SesionLocal.Estado.BLOQUEADA, sesion.estado.value)
            assertFalse(jpeg.exists())
            assertEquals("selfie cifrado", cifrado.readText())
        } finally {
            app.deleteSharedPreferences(nombrePreferencias)
            temporal.deleteRecursively()
        }
    }
}
