package es.uma.seguridad.gymit.modelo

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/* ==========================================================================
   MODELADO DE DATOS Y DE ESTADOS
   Teoría: sesión 2.4, apartado 2.4.3 (clases de datos y clases selladas).

   Aquí no hay lógica: sólo la forma de los datos que entran y salen, y los
   estados por los que pasa una pantalla. Es el fichero más corto del proyecto
   y el que más decisiones de seguridad condiciona.
   ========================================================================== */

/** Petición que se envía a POST /api/login */
@Serializable
data class PeticionLogin(
    val usuario: String,
    val clave: String
) {
    override fun toString() = "PeticionLogin(usuario=$usuario, clave=<oculta>)"
}

/**
 * Respuesta de POST /api/login.
 *
 * Guarda un token, así que su toString() NO es el que genera el compilador
 * para una clase de datos (que incluiría todos los campos): si alguien registra
 * este objeto, o acaba en el mensaje de una excepción, el token no sale. En el
 * Bloque II Repositorio.kt lo registraba entero en logcat (P2.2, sección 5.1).
 */
@Serializable
data class RespuestaLogin(
    val token: String,
    val usuario: String,
    val nombre: String,
    val rol: String
) {
    override fun toString() = "RespuestaLogin(usuario=$usuario, rol=$rol, token=<oculto>)"
}

/**
 * Una entrada al gimnasio, tal como la devuelve GET /api/elementos.
 *
 * GYMIT: el backend común de la asignatura habla de «elementos»; en nuestro
 * dominio (control de acceso) cada fila es una entrada del socio. Los campos se
 * llaman igual que en el JSON, así que sólo cambia el nombre de la clase.
 *
 * Los nombres de los campos tienen que coincidir con los del JSON del backend:
 * es kotlinx.serialization quien los empareja. Los valores por defecto hacen
 * que un campo que falte no tumbe la aplicación.
 */
@Serializable
data class Entrada(
    val id: Int = 0,
    val titulo: String = "",
    val contenido: String = "",
    val fecha: String = ""
)

/**
 * El historial tal como lo recibe la pantalla: las entradas y si vienen de la
 * copia local porque no se ha podido hablar con el servidor, para poder
 * avisar al socio de que puede no estar al día.
 */
data class Historial(
    val entradas: List<Entrada>,
    val desdeCopiaLocal: Boolean = false
)

/** Envoltorio de la respuesta de GET /api/elementos */
@Serializable
data class RespuestaEntradas(
    // El backend envía la lista bajo la clave "elementos": se mapea al nombre del dominio
    @SerialName("elementos") val entradas: List<Entrada>
)

/**
 * Datos personales devueltos por GET /api/perfil.
 *
 * Fíjate en que aquí hay un DNI. Cuando en la sección 6.2 hagáis el inventario
 * de datos sensibles, éste es uno de los que hay que anotar.
 */
@Serializable
data class Perfil(
    val usuario: String = "",
    val nombre: String = "",
    val correo: String = "",
    val dni: String = "",
    val rol: String = ""
)

/**
 * El socio con la sesión abierta: lo que la app necesita para saludarle y
 * generar su pase sin volver a preguntar al servidor.
 */
data class Socio(
    val usuario: String,
    val nombre: String,
    val rol: String
)

/**
 * El pase que se enseña en el torno.
 *
 * `contenido` es el texto que va dentro del QR. Cambia cada
 * [VIGENCIA_PASE_SEGUNDOS] segundos, y `segundosRestantes` es lo que le queda
 * al actual. Lo genera datos/GeneradorPase.kt.
 */
data class Pase(
    val contenido: String,
    val emitido: Long,
    val segundosRestantes: Int
)

const val VIGENCIA_PASE_SEGUNDOS = es.uma.seguridad.gymit.pase.FormatoPase.VIGENCIA_SEGUNDOS

/**
 * El selfie del alta: dónde está el fichero y una versión que cambia cada vez
 * que se sustituye, para que la interfaz sepa que tiene que volver a leerlo.
 */
class Selfie(
    /** El JPEG ya descifrado. En disco sólo está cifrado (datos/AlmacenSelfie.kt). */
    val jpeg: ByteArray,
    val version: Long
)

/** Cuerpo de POST /api/dispositivo: la clave pública del pase, SubjectPublicKeyInfo DER en base64. */
@Serializable
data class PeticionDispositivo(
    @SerialName("clave_publica") val clavePublica: String
)

/**
 * Lo que la pantalla del pase puede enseñar. El pase sólo existe si la clave
 * del Keystore ha podido firmarlo, y eso exige huella reciente.
 */
sealed interface EstadoPase {
    /** Firmado y listo para enseñar. */
    data class Listo(val pase: Pase) : EstadoPase

    /** La ventana de la huella ha caducado: hay que volver a poner el dedo. */
    data object Bloqueado : EstadoPase

    /** La clave ya no sirve (huella nueva registrada, o no existe): hay que volver a entrar. */
    data object ClaveInvalidada : EstadoPase
}

/* --------------------------------------------------------------------------
   ESTADOS DE LA INTERFAZ

   Una clase sellada: el compilador conoce TODAS las variantes posibles, así
   que un when que las cubra todas no necesita rama por defecto, y si mañana
   se añade una variante el compilador señala cada sitio que hay que revisar.

   Míralo en acción en ui/PantallaLogin.kt y ui/PantallaLista.kt.

   PARA EL CUADERNO: si añadieras aquí un estado SesionCaducada, ¿qué te diría
   el compilador? ¿Y si en las pantallas se hubiera usado un else genérico?
   -------------------------------------------------------------------------- */

sealed interface EstadoUi<out T> {
    data object Reposo : EstadoUi<Nothing>
    data object Cargando : EstadoUi<Nothing>
    data class Exito<T>(val datos: T) : EstadoUi<T>
    data class Error(val motivo: MotivoError) : EstadoUi<Nothing>
}

/**
 * Los motivos de error.
 *
 * Modelar el fallo como un estado, y no como una excepción suelta, obliga a
 * decidir qué se muestra al usuario en cada caso. Fíjate en que el motivo NO
 * lleva el mensaje crudo de la excepción: en la sesión 2.4.5 vimos que esos
 * mensajes suelen contener rutas, direcciones de servidor y detalles internos
 * que no deben llegar a la pantalla.
 *
 * Fíjate también en que no hay un motivo «UsuarioNoExiste» separado de
 * «ContraseñaIncorrecta». Es deliberado, y el Repositorio explica por qué.
 */
sealed interface MotivoError {
    data object SinConexion : MotivoError
    data object CredencialesNoValidas : MotivoError
    /** El móvil no tiene ninguna huella fuerte registrada: sin ella no hay claves. */
    data object SinHuella : MotivoError
    data object SesionCaducada : MotivoError
    data object Desconocido : MotivoError
}
