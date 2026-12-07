package es.uma.seguridad.gymit.torno.datos

/* ==========================================================================
   EL VEREDICTO DEL TORNO

   En el Bloque II este fichero validaba el pase en el propio torno (formato,
   caducidad y uso único), sin poder comprobar que fuera auténtico. Ahora
   decide el servidor: aquí sólo quedan los tipos con los que la pantalla
   enseña lo que el servidor ha respondido.
   ========================================================================== */

sealed interface Veredicto {
    data class Concedido(val usuario: String, val nombre: String) : Veredicto
    data class Denegado(val motivo: Motivo, val usuario: String? = null) : Veredicto
}

enum class Motivo(val texto: String) {
    NoEsUnPase("Este código no es un pase de Gymit"),
    Caducado("El código ha caducado. Enseña el código nuevo"),
    HoraNoValida("La hora del código no es válida"),
    YaUsado("Este código ya se ha usado"),
    FirmaNoValida("Pase no auténtico"),
    SinServidor("No se puede comprobar el pase: sin conexión con el servidor");

    companion object {
        /** Los motivos que devuelve /api/pases/validar. Uno desconocido se trata como no auténtico. */
        fun delServidor(codigo: String?): Motivo = when (codigo) {
            "no_es_un_pase" -> NoEsUnPase
            "caducado" -> Caducado
            "hora_no_valida" -> HoraNoValida
            "ya_usado" -> YaUsado
            else -> FirmaNoValida
        }
    }
}
