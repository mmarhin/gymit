package es.uma.seguridad.gymit.datos

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import es.uma.seguridad.gymit.BuildConfig
import es.uma.seguridad.gymit.modelo.*
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.http.*

/* ==========================================================================
   EL ACCESO AL BACKEND (P3.2)

   Todo va por HTTPS a https://localhost:8443/. El puerto del ordenador llega
   al móvil por «adb reverse tcp:8443 tcp:8443», en el emulador y en un móvil
   por USB, así que la dirección no cambia con la red (en P3.2 el guion usaba
   la IP de la red local, y había que rehacer el certificado cada vez que el
   router la cambiaba).

   La política de red NO está aquí: está en res/xml/network_security_config.xml
   (tráfico en claro prohibido, sólo las CA del sistema en publicación, la CA
   del laboratorio sólo en depuración (debug-overrides), y anclaje de la clave
   del servidor con una clave de reserva).
   Es declarativa a propósito: la aplica el sistema a cualquier conexión de la
   app, la hayamos escrito nosotros o una biblioteca. No hay CertificatePinner
   de OkHttp: un segundo anclaje en código sería otro sitio que mantener, y si
   quedara a medias el artefacto llevaría un anclaje muerto que confundiría a
   quien lo audite.
   ========================================================================== */

interface ApiServicio {

    @POST("api/login")
    suspend fun login(@Body peticion: PeticionLogin): RespuestaLogin

    @POST("api/logout")
    suspend fun cerrarSesion(@Header("Authorization") autorizacion: String)

    /** Registra la clave pública con la que este móvil firma los pases. */
    @POST("api/dispositivo")
    suspend fun registrarDispositivo(
        @Header("Authorization") autorizacion: String,
        @Body peticion: PeticionDispositivo
    )

    @GET("api/elementos")
    suspend fun entradas(@Header("Authorization") autorizacion: String): RespuestaEntradas

    @GET("api/elementos/{id}")
    suspend fun entrada(
        @Header("Authorization") autorizacion: String,
        @Path("id") id: Int
    ): Entrada

    @GET("api/perfil")
    suspend fun perfil(@Header("Authorization") autorizacion: String): Perfil
}

object ClienteRed {

    /**
     * Tiene que coincidir con el <domain> de network_security_config.xml y con
     * un nombre del certificado del servidor (backend/generar_certificado.sh
     * pone localhost, 127.0.0.1 y 10.0.2.2).
     */
    const val BASE_URL = "https://localhost:8443/"

    fun crear(): ApiServicio {
        val constructor = OkHttpClient.Builder()

        // P3.3 paso 5b: el interceptor sólo existe en depuración, y en BASIC
        // (método, URL, código y tamaño; nunca cabeceras ni cuerpos)
        if (BuildConfig.DEBUG) {
            constructor.addInterceptor(
                HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC }
            )
        }

        val json = Json { ignoreUnknownKeys = true }

        return Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(constructor.build())
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(ApiServicio::class.java)
    }
}
