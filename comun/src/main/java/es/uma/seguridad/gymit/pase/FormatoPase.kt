package es.uma.seguridad.gymit.pase

/* ==========================================================================
   FORMATO DEL PASE QR · versión 2 (Bloque III)

   El texto que va dentro del QR, compartido por quien lo genera (la app del
   socio) y quien lo lee (la app del torno):

       gymit:v2:<usuario>:<emitido>:<nonce>:<firma>

   - usuario: el nombre de usuario del socio en el backend.
   - emitido: el segundo (hora Unix) en que empezó el periodo de 30 s.
   - nonce:   16 bytes aleatorios en hexadecimal, nuevos en cada periodo.
   - firma:   ECDSA P-256 con SHA-256 sobre los cinco primeros campos
              («gymit:v2:<usuario>:<emitido>:<nonce>»), en DER y base64url sin
              relleno. La hace una clave del Android Keystore del móvil del
              socio, que no sale nunca de él y sólo se usa tras la huella.

   QUIÉN COMPRUEBA QUÉ
   El torno sólo mira que el texto tenga esta forma, para no molestar al
   servidor con cualquier QR. La decisión de abrir la toma el SERVIDOR: tiene
   la clave pública que el móvil registró al iniciar sesión y comprueba la
   firma, la caducidad y que el nonce no se haya usado (backend/servidor.py,
   /api/pases/validar). Un torno manipulado puede abrir sin preguntar, pero no
   puede fabricar entradas a nombre de un socio en su historial.

   La versión 1 (sin firma) ya no se acepta en ningún sitio.
   ========================================================================== */

/** Lo que contiene un pase una vez leído. */
data class ContenidoPase(
    val usuario: String,
    val emitido: Long,
    val nonce: String
)

object FormatoPase {

    const val PREFIJO = "gymit"
    const val VERSION = "v2"

    /** Segundos que vale cada código antes de que el móvil genere otro. */
    const val VIGENCIA_SEGUNDOS = 30

    private val USUARIO = Regex("^[a-z0-9._-]{1,32}$")
    private val NONCE = Regex("^[0-9a-f]{32}$")
    private val FIRMA = Regex("^[A-Za-z0-9_-]{40,200}$")

    /**
     * Lo que se firma: los cinco primeros campos. Exige las mismas reglas que
     * [leer]: un pase que el torno no sabría leer es un error de programación,
     * y es mejor que salte aquí que como «código no válido» delante del torno.
     */
    fun mensajeAFirmar(contenido: ContenidoPase): String {
        require(USUARIO.matches(contenido.usuario)) { "Usuario no válido para un pase" }
        require(NONCE.matches(contenido.nonce)) { "Nonce no válido para un pase" }
        require(contenido.emitido > 0) { "Hora de emisión no válida para un pase" }
        return "$PREFIJO:$VERSION:${contenido.usuario}:${contenido.emitido}:${contenido.nonce}"
    }

    /** El texto completo del QR: el mensaje y su firma en base64url. */
    fun componer(contenido: ContenidoPase, firmaBase64Url: String): String {
        require(FIRMA.matches(firmaBase64Url)) { "Firma no válida para un pase" }
        return "${mensajeAFirmar(contenido)}:$firmaBase64Url"
    }

    /**
     * ¿Tiene el texto la forma de un pase de Gymit? Sólo la forma: que la
     * firma sea buena lo decide el servidor, que es quien tiene la clave
     * pública del socio.
     */
    fun tieneFormato(texto: String): Boolean {
        val campos = texto.trim().split(":")
        if (campos.size != 6) return false
        val (prefijo, version, usuario, emitido, nonce) = campos
        return prefijo == PREFIJO && version == VERSION &&
            USUARIO.matches(usuario) && NONCE.matches(nonce) &&
            (emitido.toLongOrNull() ?: 0) > 0 && FIRMA.matches(campos[5])
    }
}
