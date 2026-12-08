package es.uma.seguridad.gymit.datos

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.crypto.Cipher

/* ==========================================================================
   LA SESIÓN DEL SOCIO, CIFRADA (P3.1)
   Teoría: sesión 3.3, diapositivas 19 y 20.

   En el disco sólo hay un campo: token, usuario, nombre y rol empaquetados y
   cifrados con la clave gymit_sesion, que exige la huella en cada uso. Un solo
   campo porque cada operación criptográfica es una huella: cuatro campos
   serían cuatro huellas.

   La sesión se ABRE una vez por arranque, con la huella, y desde ahí vive en
   memoria mientras la app está en marcha. El precio, escrito en el documento
   de diseño (apartado 5): el token descifrado está en la memoria del proceso.
   El cifrado protege el disco, no el proceso.

   El resto de la aplicación (Repositorio, VistaModelo) usa las mismas
   funciones de lectura de siempre y no sabe nada de esto.
   ========================================================================== */

class SesionLocal(contexto: Context) {

    private val preferencias: SharedPreferences =
        contexto.getSharedPreferences(NOMBRE_FICHERO, Context.MODE_PRIVATE)

    enum class Estado {
        /** No hay nada guardado: hay que iniciar sesión. */
        SIN_SESION,

        /** Se acaba de iniciar sesión y falta la huella para guardarla cifrada. */
        PENDIENTE_DE_GUARDAR,

        /** Hay sesión guardada pero todavía no se ha abierto con la huella. */
        BLOQUEADA,

        /** Abierta: los datos están en memoria y la app puede trabajar. */
        ABIERTA
    }

    private val _estado = MutableStateFlow(
        if (preferencias.contains(CLAVE_DATOS)) Estado.BLOQUEADA else Estado.SIN_SESION
    )
    val estado: StateFlow<Estado> = _estado.asStateFlow()

    /** Retira los campos en claro del Bloque II sin tocar el paquete cifrado actual. */
    internal fun borrarPreferenciasHeredadas() {
        val camposHeredados = listOf("token", "usuario", "nombre", "rol")
        if (camposHeredados.none(preferencias::contains)) return

        val editor = preferencias.edit()
        camposHeredados.forEach { editor.remove(it) }
        if (!editor.commit()) {
            Registro.w("SesionLocal", "No se pudieron retirar las preferencias antiguas")
        }
    }

    private class Datos(val token: String, val usuario: String, val nombre: String, val rol: String)

    @Volatile
    private var enMemoria: Datos? = null

    /**
     * Lo que hay que hacer, además de borrar la sesión, cuando resulta
     * irrecuperable: lo pone Dependencias (borrar copia local, selfie y claves).
     */
    var alDescartar: (() -> Unit)? = null

    /** Por qué se ha perdido la sesión, para explicárselo al socio en la pantalla de acceso. */
    private val _avisoDescarte = MutableStateFlow<String?>(null)
    val avisoDescarte: StateFlow<String?> = _avisoDescarte.asStateFlow()

    fun olvidarAvisoDescarte() {
        _avisoDescarte.value = null
    }

    /* ----------------------------------------------------------------------
       LO QUE VE EL RESTO DE LA APLICACIÓN
       ---------------------------------------------------------------------- */

    /**
     * Deja la sesión en memoria y marca que falta guardarla. No puede cifrar
     * aquí: la clave exige la huella, y esto se llama desde una corrutina del
     * repositorio, sin pantalla. La puerta biométrica verá el estado y pedirá
     * el dedo.
     */
    fun guardarSesion(token: String, usuario: String, nombre: String, rol: String) {
        enMemoria = Datos(token, usuario, nombre, rol)
        _estado.value = Estado.PENDIENTE_DE_GUARDAR
    }

    /**
     * Vuelve a cerrar con la huella una sesión ya guardada: se olvida lo que hay
     * en memoria y la puerta biométrica vuelve a pedir el dedo. Se llama cada
     * vez que la app arranca de nuevo (lanzador, enlace profundo desde otra app),
     * pero no en un cambio de configuración (giro, modo oscuro), que recrea la
     * actividad sin que el socio haya salido.
     *
     * Una sesión PENDIENTE_DE_GUARDAR no se toca: todavía no hay nada cifrado en
     * disco que reabrir, sólo falta que el socio ponga el dedo.
     */
    fun bloquear() {
        if (_estado.value == Estado.ABIERTA && preferencias.contains(CLAVE_DATOS)) {
            enMemoria = null
            _estado.value = Estado.BLOQUEADA
        }
    }

    fun obtenerToken(): String? = enMemoria?.token
    fun obtenerUsuario(): String? = enMemoria?.usuario
    fun obtenerNombre(): String? = enMemoria?.nombre
    fun obtenerRol(): String? = enMemoria?.rol
    fun haySesion(): Boolean = enMemoria != null

    fun cerrarSesion() {
        enMemoria = null
        // apply(): el cambio es inmediato en memoria y la escritura no bloquea al
        // hilo de la interfaz, desde el que también se llama
        preferencias.edit().clear().apply()
        try {
            Cripto.borrar(Cripto.ALIAS_SESION)
        } catch (e: Exception) {
            Registro.w("SesionLocal", "No se ha podido borrar la clave: ${e.javaClass.simpleName}")
        }
        _estado.value = Estado.SIN_SESION
    }

    /* ----------------------------------------------------------------------
       LO QUE USA LA PUERTA BIOMÉTRICA

       El cifrador no se usa aquí: se crea, se entrega al diálogo del sistema
       y vuelve utilizable sólo si la huella es buena. Quien impone la
       condición es el hardware, no un if de esta clase.
       ---------------------------------------------------------------------- */

    fun cifradorParaGuardar(): Cipher = Cripto.cifradorSesionParaCifrar()

    fun cifradorParaAbrir(): Cipher =
        Cripto.cifradorSesionParaDescifrar(
            preferencias.getString(CLAVE_DATOS, null) ?: throw IllegalStateException("No hay sesión guardada")
        )

    /**
     * Termina de guardar con EL cifrador que devuelve el diálogo, no con uno
     * nuevo. Devuelve false si el Keystore falla entre medias (por ejemplo, la
     * clave se ha invalidado mientras el diálogo estaba abierto): no se escribe
     * nada y la pantalla lo avisa, en lugar de cerrarse la app.
     */
    fun completarGuardado(cifrador: Cipher): Boolean {
        val d = enMemoria ?: return false
        return try {
            val claro = listOf(d.token, d.usuario, d.nombre, d.rol).joinToString(SEPARADOR_CAMPOS)
            preferencias.edit().putString(CLAVE_DATOS, Cripto.empaquetar(cifrador, claro)).apply()
            _estado.value = Estado.ABIERTA
            true
        } catch (e: Exception) {
            Registro.w("SesionLocal", "No se ha podido guardar: ${e.javaClass.simpleName}")
            false
        }
    }

    /**
     * Termina de abrir. Devuelve false si no se ha podido. Sólo descarta los
     * datos si ya no se pueden recuperar (paquete alterado o malformado, clave
     * invalidada por una huella nueva); un fallo pasajero del Keystore no
     * borra nada y la puerta deja reintentar (DISENO_SEGURIDAD.md, 2.3).
     */
    fun completarApertura(cifrador: Cipher): Boolean {
        val paquete = preferencias.getString(CLAVE_DATOS, null) ?: return false
        return try {
            val campos = Cripto.desempaquetar(cifrador, paquete).split(SEPARADOR_CAMPOS)
            require(campos.size == 4)
            enMemoria = Datos(campos[0], campos[1], campos[2], campos[3])
            _estado.value = Estado.ABIERTA
            true
        } catch (e: Exception) {
            if (Cripto.esIrrecuperable(e)) {
                Registro.w("SesionLocal", "Sesión irrecuperable: ${e.javaClass.simpleName}")
                descartarSesionIrrecuperable()
            } else {
                Registro.w("SesionLocal", "No se ha podido abrir: ${e.javaClass.simpleName}")
            }
            false
        }
    }

    /**
     * La clave ya no sirve. Se borran los datos (ilegibles para siempre) y la
     * propia clave, que puede estar invalidada; si se dejara, el siguiente
     * inicio de sesión fallaría igual. Y con ellos todo lo local del socio
     * (alDescartar): la copia del historial, el selfie y las demás claves. El
     * token no se puede revocar porque ya no se puede descifrar; caduca solo a
     * las 8 horas en el servidor.
     */
    fun descartarSesionIrrecuperable() {
        olvidarSesionGuardada()
        _avisoDescarte.value = "Tu sesión guardada ya no se puede abrir: se ha registrado una huella nueva " +
            "en este móvil o los datos guardados estaban dañados. Por seguridad se han borrado la sesión, " +
            "el historial guardado, el selfie y tu pase. Vuelve a entrar para vincular el móvil."
    }

    /**
     * El socio renuncia a la sesión guardada (la huella no le funciona) para
     * entrar con su contraseña. Se borra lo mismo que si fuera irrecuperable,
     * sin aviso: lo ha pedido él. No rebaja la seguridad: lo único que se
     * consigue es la pantalla de acceso.
     */
    fun olvidarSesionGuardada() {
        cerrarSesion()
        alDescartar?.invoke()
    }

    companion object {
        const val NOMBRE_FICHERO = "sesion"
        const val CLAVE_DATOS = "datos"
        private const val SEPARADOR_CAMPOS = "\u0000"
    }
}
