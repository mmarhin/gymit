package es.uma.seguridad.gymit.torno.datos

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import es.uma.seguridad.gymit.torno.BuildConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.http.*

/* ==========================================================================
   EL TORNO CONTRA EL BACKEND DE GYMIT (Bloque III)

   El torno es un dispositivo del gimnasio que entra con una cuenta de
   personal. En el Bloque II decidía él si un pase valía; ahora NO decide:
   manda el texto del QR al servidor, que tiene la clave pública del móvil de
   cada socio y comprueba firma, caducidad y uso único
   (POST /api/pases/validar). El servidor apunta además la entrada en el
   historial del socio, que en el Bloque II no era posible.

   Por HTTPS, con la misma política de red que la app del socio
   (res/xml/network_security_config.xml).
   ========================================================================== */

@Serializable
data class PeticionLogin(val usuario: String, val clave: String) {
    override fun toString() = "PeticionLogin(usuario=$usuario, clave=<oculta>)"
}

@Serializable
data class RespuestaLogin(val token: String, val usuario: String, val nombre: String, val rol: String) {
    override fun toString() = "RespuestaLogin(usuario=$usuario, rol=$rol, token=<oculto>)"
}

@Serializable
data class PeticionValidar(val pase: String, val torno: String)

/** La decisión del servidor sobre un pase. */
@Serializable
data class RespuestaValidar(
    val concedido: Boolean = false,
    val motivo: String? = null,
    val usuario: String? = null,
    val nombre: String? = null
)

/** Un acceso del registro del torno. */
@Serializable
data class Acceso(val id: Int = 0, val titulo: String = "", val contenido: String = "", val fecha: String = "")

@Serializable
data class RespuestaAccesos(val elementos: List<Acceso>)

interface ApiTorno {

    @POST("api/login")
    suspend fun login(@Body peticion: PeticionLogin): RespuestaLogin

    @POST("api/logout")
    suspend fun cerrarSesion(@Header("Authorization") autorizacion: String)

    @POST("api/pases/validar")
    suspend fun validar(@Header("Authorization") autorizacion: String, @Body peticion: PeticionValidar): RespuestaValidar

    @GET("api/torno/registro")
    suspend fun registro(@Header("Authorization") autorizacion: String): RespuestaAccesos
}

object ClienteRed {

    /** La misma dirección que la app del socio: el puerto llega por adb reverse. */
    const val BASE_URL = "https://localhost:8443/"

    fun crear(): ApiTorno {
        val constructor = OkHttpClient.Builder()
        if (BuildConfig.DEBUG) {
            constructor.addInterceptor(HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC })
        }
        return Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(constructor.build())
            .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(ApiTorno::class.java)
    }
}
