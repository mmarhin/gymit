package es.uma.seguridad.gymit.ui

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import android.net.Uri
import androidx.compose.ui.Modifier
import es.uma.seguridad.gymit.datos.SesionLocal
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import es.uma.seguridad.gymit.VistaModelo
import es.uma.seguridad.gymit.ui.theme.GymitTema
import es.uma.seguridad.gymit.modelo.EstadoUi

/* ==========================================================================
   NAVEGACIÓN

   Rutas de la aplicación:

     login                Acceso
     alta?primera={bool}  Selfie del alta (primera vez, o repetirlo desde el perfil)
     pase                 \
     historial             > Pestañas, con la barra inferior
     perfil               /
     detalle/{id}         Detalle de una entrada. También se abre desde fuera
                          con el enlace profundo gymit://entrada/{id}

   La navegación decide qué se OFRECE, no qué se PERMITE (sesión 2.5.3). Que
   sin sesión no se vean las pestañas no impide abrir el detalle con el enlace
   profundo: lo que impide ver los datos es el repositorio, que sin token no
   pide nada al servidor (P2.3, paso 4).
   ========================================================================== */

private object Rutas {
    const val LOGIN = "login"
    const val ALTA = "alta?primera={primera}"
    const val PASE = "pase"
    const val HISTORIAL = "historial"
    const val PERFIL = "perfil"
    const val DETALLE = "detalle/{id}"

    fun alta(primera: Boolean) = "alta?primera=$primera"
    fun detalle(id: Int) = "detalle/$id"
}

private data class Pestana(val ruta: String, val etiqueta: String, val icono: ImageVector)

private val PESTANAS = listOf(
    Pestana(Rutas.PASE, "Pase", Icons.Outlined.QrCode2),
    Pestana(Rutas.HISTORIAL, "Historial", Icons.Outlined.History),
    Pestana(Rutas.PERFIL, "Perfil", Icons.Outlined.Person)
)

@Composable
fun Navegacion(
    vistaModelo: VistaModelo,
    enlacePendiente: StateFlow<Uri?>,
    onEnlaceAbierto: () -> Unit
) {
    val navController = rememberNavController()
    val estadoSesion by vistaModelo.estadoSesion.collectAsState()
    val actividad = LocalContext.current as? FragmentActivity
    val estadoLogin by vistaModelo.estadoLogin.collectAsState()
    val estadoLista by vistaModelo.estadoLista.collectAsState()
    val estadoDetalle by vistaModelo.estadoDetalle.collectAsState()
    val estadoPerfil by vistaModelo.estadoPerfil.collectAsState()
    val socio by vistaModelo.socio.collectAsState()
    val selfie by vistaModelo.selfie.collectAsState()
    val sesionRechazada by vistaModelo.sesionRechazada.collectAsState()

    // Con una sesión abierta se entra directamente al pase. Se mira el socio del modelo
    // de vista y no el repositorio: durante un cierre de sesión en curso ya es nulo
    val inicio = remember { if (socio != null) Rutas.PASE else Rutas.LOGIN }

    val rutaActual = navController.currentBackStackEntryAsState().value?.destination?.route

    /*
     * Única vía de vuelta al acceso cuando la sesión se cierra: «Cerrar sesión»,
     * «Volver a entrar», cancelar en la puerta de la huella o sesión irrecuperable. Sólo en la transición
     * de «había socio» a «no lo hay»: sin sesión desde el principio (por ejemplo,
     * el enlace profundo sin haber entrado) se queda donde está.
     */
    var habiaSocio by remember { mutableStateOf(socio != null) }
    LaunchedEffect(socio) {
        if (socio == null && habiaSocio) {
            navController.navigate(Rutas.LOGIN) { popUpTo(0) { inclusive = true } }
        }
        habiaSocio = socio != null
    }

    /*
     * Enlace profundo recibido (MainActivity lo guarda y se lo quita a Navigation).
     * Se abre aquí, cuando la navegación ya existe, que es después de la huella.
     * Sólo si encaja con un enlace declarado: gymit://entrada/{id} con un entero;
     * cualquier otra cosa se descarta sin navegar.
     */
    val enlace by enlacePendiente.collectAsState()
    LaunchedEffect(enlace, estadoSesion, rutaActual) {
        val uri = enlace ?: return@LaunchedEffect
        /*
         * Espera a que la sesión esté abierta (huella puesta) y a haber salido del
         * acceso. Así, si el enlace llega antes de iniciar sesión o antes de poner
         * el dedo, primero navega el acceso a su destino (alta o pase) y después,
         * siempre en ese orden, se abre el enlace encima.
         */
        if (estadoSesion != SesionLocal.Estado.ABIERTA || rutaActual == null || rutaActual == Rutas.LOGIN) {
            return@LaunchedEffect
        }
        onEnlaceAbierto()
        if (navController.graph.hasDeepLink(uri)) {
            runCatching { navController.navigate(uri) }
        }
    }

    // QR del pase a pantalla completa: mientras se ve, sobra la barra de pestañas
    var qrAmpliado by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        // Cada pantalla reserva el hueco de las barras del sistema; aquí sólo el de la barra de pestañas
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (PESTANAS.any { it.ruta == rutaActual } && !(rutaActual == Rutas.PASE && qrAmpliado)) {
                BarraPestanas(rutaActual, navController)
            }
        }
    ) { relleno ->
        NavHost(
            navController = navController,
            startDestination = inicio,
            modifier = Modifier.padding(relleno),
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() }
        ) {

            composable(Rutas.LOGIN) {
                PantallaLogin(
                    estado = estadoLogin,
                    onEntrar = { usuario, clave -> vistaModelo.entrar(usuario, clave) }
                )
                // La navegación es un efecto: va en LaunchedEffect, no suelta en el cuerpo del composable
                // Se espera a que la sesión esté guardada (huella puesta): mientras tanto la
                // puerta tapa la navegación y nada debe moverse debajo (brillo, firmas)
                LaunchedEffect(estadoLogin, estadoSesion) {
                    if (estadoLogin is EstadoUi.Exito && estadoSesion == SesionLocal.Estado.ABIERTA) {
                        val destino = if (vistaModelo.tieneSelfie()) Rutas.PASE else Rutas.alta(primera = true)
                        navController.navigate(destino) {
                            popUpTo(Rutas.LOGIN) { inclusive = true }
                        }
                    }
                }
            }

            composable(
                route = Rutas.ALTA,
                arguments = listOf(navArgument("primera") { type = NavType.BoolType; defaultValue = false })
            ) { entrada ->
                val primera = entrada.arguments?.getBoolean("primera") ?: false
                VentanaSegura()
                PantallaAlta(
                    nombre = socio?.nombre ?: "",
                    esAlta = primera,
                    onSelfie = { vistaModelo.guardarSelfie(it) },
                    onTerminar = {
                        if (primera) {
                            navController.navigate(Rutas.PASE) {
                                popUpTo(Rutas.ALTA) { inclusive = true }
                            }
                        } else {
                            navController.popBackStack()
                        }
                    }
                )
            }

            composable(Rutas.PASE) {
                VentanaSegura()
                val pase by vistaModelo.pase.collectAsState()
                val selfieComprobado by vistaModelo.selfieComprobado.collectAsState()
                var avisoDesbloqueo by remember { mutableStateOf<String?>(null) }
                PantallaPase(
                    socio = socio,
                    selfie = selfie,
                    estadoPase = pase,
                    selfieComprobado = selfieComprobado,
                    ampliado = qrAmpliado,
                    onAmpliar = { qrAmpliado = it },
                    onHacerSelfie = { navController.navigate(Rutas.alta(primera = false)) },
                    onDesbloquear = {
                        // Abre la ventana de 120 s de la clave del pase; el siguiente segundo ya firma
                        actividad?.let {
                            pedirHuella(
                                it, "Tu pase", "Pon el dedo para enseñar tu pase",
                                onCorrecta = { avisoDesbloqueo = null },
                                onFallo = { mensaje -> avisoDesbloqueo = mensaje }
                            )
                        }
                    },
                    avisoDesbloqueo = avisoDesbloqueo
                )
            }

            composable(Rutas.HISTORIAL) {
                VentanaSegura()
                PantallaHistorial(
                    estado = estadoLista,
                    onRecargar = { vistaModelo.cargarEntradas() },
                    onAbrir = { identificador -> navController.navigate(Rutas.detalle(identificador)) }
                )
            }

            composable(Rutas.PERFIL) {
                VentanaSegura()
                PantallaPerfil(
                    socio = socio,
                    selfie = selfie,
                    estado = estadoPerfil,
                    onCargar = { vistaModelo.cargarPerfil() },
                    onRehacerSelfie = { navController.navigate(Rutas.alta(primera = false)) },
                    // La vuelta al acceso la hace el LaunchedEffect(socio) de arriba
                    onSalir = vistaModelo::salir
                )
            }

            composable(
                route = Rutas.DETALLE,
                arguments = listOf(navArgument("id") { type = NavType.IntType }),
                deepLinks = listOf(navDeepLink { uriPattern = "gymit://entrada/{id}" })
            ) { entrada ->
                /*
                 * P3.3 paso 4. El id puede venir de fuera (cualquier app puede lanzar
                 * el enlace). NavType.IntType ya descarta lo que no es un entero; el
                 * rango (1..999999999) lo comprueba el repositorio antes de ir a la red,
                 * y que la entrada sea del socio lo comprueba el servidor. El título no
                 * enseña el valor recibido.
                 */
                val id = entrada.arguments?.getInt("id") ?: 0
                VentanaSegura()
                PantallaDetalle(
                    id = id,
                    estado = estadoDetalle,
                    onCargar = { vistaModelo.cargarDetalle(it) },
                    onVolver = {
                        /*
                         * Se mira la sesión de ahora, no la del arranque: si se llegó por el
                         * enlace profundo sin sesión (o tras cerrarla), volver lleva al acceso
                         * y no al pase. Con sesión se vuelve atrás, o al pase si no hay atrás.
                         */
                        when {
                            !vistaModelo.haySesion() ->
                                navController.navigate(Rutas.LOGIN) { popUpTo(0) { inclusive = true } }
                            !navController.popBackStack() -> navController.navigate(Rutas.PASE)
                        }
                    }
                )
            }
        }
    }
    /*
     * El servidor ha rechazado el token guardado. Se avisa y se ofrece volver
     * a entrar, que es un cierre de sesión normal (borra la copia local y el
     * selfie, como siempre). Si el socio dice «Ahora no», no se toca nada.
     */
    if (sesionRechazada) {
        AlertDialog(
            onDismissRequest = vistaModelo::olvidarAvisoSesion,
            title = { Text("Tu sesión ha caducado") },
            text = { Text("Vuelve a entrar para ver tus datos al día.") },
            confirmButton = {
                TextButton(onClick = vistaModelo::salir) { Text("Volver a entrar") }
            },
            dismissButton = { TextButton(onClick = vistaModelo::olvidarAvisoSesion) { Text("Ahora no") } }
        )
    }
}

@Composable
private fun BarraPestanas(rutaActual: String?, navController: NavHostController) {
    NavigationBar(containerColor = GymitTema.colores.tarjeta) {
        PESTANAS.forEach { pestana ->
            NavigationBarItem(
                selected = rutaActual == pestana.ruta,
                onClick = {
                    navController.navigate(pestana.ruta) {
                        // Patrón estándar de pestañas: una sola copia de cada una y se conserva su estado.
                        // El pase es siempre la raíz de las pestañas, se llegue desde el acceso o con sesión guardada.
                        popUpTo(Rutas.PASE) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = { Icon(pestana.icono, contentDescription = null) },
                label = { Text(pestana.etiqueta) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primary
                )
            )
        }
    }
}
