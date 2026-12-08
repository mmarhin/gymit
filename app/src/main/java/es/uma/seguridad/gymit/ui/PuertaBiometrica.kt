package es.uma.seguridad.gymit.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import es.uma.seguridad.gymit.datos.Cripto
import es.uma.seguridad.gymit.datos.Registro
import es.uma.seguridad.gymit.datos.SesionLocal
import es.uma.seguridad.gymit.ui.theme.GymitTema

/* ==========================================================================
   LA PUERTA BIOMÉTRICA (P3.1)

   Envuelve a toda la app: mientras la sesión guardada esté bloqueada, la
   navegación no se compone. No es que la tape: no existe.

   Justo después de iniciar sesión (PENDIENTE_DE_GUARDAR) es distinto: la
   puerta se pinta como una capa opaca ENCIMA de la navegación, que sigue
   compuesta debajo (sin semántica de accesibilidad ni toques). Así la
   navegación no se pierde y el acceso puede llevar al alta o al pase mientras
   el socio pone el dedo. En ese momento no hay nada guardado que proteger: los
   datos de la sesión están en memoria porque se acaban de recibir del servidor.

   Lo que protege los datos no es este composable. Si alguien parchea esta
   pantalla y la salta, no consigue nada: al otro lado no hay datos
   descifrados, porque descifrar exige un cifrador que sólo entrega el sistema
   tras una huella buena (Biometria.kt).

   P3.3 paso 4: el enlace profundo gymit://entrada/{id} pasa también por aquí.
   Cada invocación desde fuera es un arranque nuevo de la actividad, que vuelve
   a bloquear la sesión (MainActivity), así que ninguna llamada externa llega a
   los datos sin la huella.
   ========================================================================== */

@Composable
fun PuertaBiometrica(
    actividad: FragmentActivity,
    sesion: SesionLocal,
    onCancelar: () -> Unit,
    contenido: @Composable () -> Unit
) {
    val estado by sesion.estado.collectAsState()
    val avisoDescarte by sesion.avisoDescarte.collectAsState()
    var aviso by remember(estado) { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize()) {
        // Siempre en la misma posición del árbol: pasar de PENDIENTE a ABIERTA no recrea la navegación
        if (estado != SesionLocal.Estado.BLOQUEADA) {
            val tapada = estado == SesionLocal.Estado.PENDIENTE_DE_GUARDAR
            Box(Modifier.fillMaxSize().then(if (tapada) Modifier.clearAndSetSemantics { } else Modifier)) {
                contenido()
            }
        }

        when (estado) {
            SesionLocal.Estado.SIN_SESION, SesionLocal.Estado.ABIERTA -> Unit

            SesionLocal.Estado.PENDIENTE_DE_GUARDAR -> {
                // «Atrás» en esta pantalla es cancelar: no se navega por debajo de la puerta
                BackHandler(onBack = onCancelar)
                PantallaDePuerta(
                    titulo = "Protege tu sesión",
                    explicacion = "Pon el dedo para guardar tu sesión cifrada en este móvil. " +
                        "A partir de ahora, Gymit te la pedirá cada vez que la abras.",
                    textoBoton = "Poner el dedo",
                    aviso = aviso,
                    onCancelar = onCancelar,
                    onPulsar = {
                        /*
                         * P3.1 paso 5, caso 2: sin huella el Keystore se niega a CREAR la
                         * clave (el repositorio ya lo comprueba antes de iniciar sesión).
                         * Decisión: no guardar nada en claro y explicarlo.
                         */
                        val cifrador = try {
                            sesion.cifradorParaGuardar()
                        } catch (e: Exception) {
                            Registro.w("PuertaBiometrica", "No se puede crear la clave: ${e.javaClass.simpleName}")
                            aviso = "Este móvil no tiene huella ni bloqueo de pantalla. Actívalos en Ajustes para usar Gymit."
                            null
                        }
                        if (cifrador != null) {
                            pedirHuellaConCifrador(
                                actividad, "Proteger tu sesión", "Tu sesión se guardará cifrada", cifrador,
                                onCorrecta = { autorizado ->
                                    if (!sesion.completarGuardado(autorizado)) {
                                        aviso = "No se ha podido guardar la sesión. Vuelve a intentarlo."
                                    }
                                },
                                onFallo = { aviso = it }
                            )
                        }
                    }
                )
            }

            SesionLocal.Estado.BLOQUEADA -> PantallaDePuerta(
                titulo = "Abre Gymit",
                explicacion = "Tu sesión está guardada y cifrada en este móvil. Pon el dedo para abrirla.",
                textoBoton = "Poner el dedo",
                aviso = aviso,
                // Si la huella no funciona (sensor averiado, demasiados intentos), el
                // socio puede renunciar a la sesión guardada y entrar con su contraseña
                onCancelar = { sesion.olvidarSesionGuardada() },
                textoCancelar = "Entrar con mi contraseña",
                onPulsar = {
                    /*
                     * Lo que no se arregla reintentando (huella nueva, clave borrada,
                     * paquete alterado o malformado) falla aquí mismo y descarta la
                     * sesión. Un fallo pasajero del Keystore no borra nada; se avisa y
                     * se puede reintentar.
                     */
                    val cifrador = try {
                        sesion.cifradorParaAbrir()
                    } catch (e: Exception) {
                        Registro.w("PuertaBiometrica", "No se puede abrir: ${e.javaClass.simpleName}")
                        if (Cripto.esIrrecuperable(e)) sesion.descartarSesionIrrecuperable()
                        else aviso = "No se ha podido abrir la sesión. Inténtalo de nuevo."
                        null
                    }
                    if (cifrador != null) {
                        pedirHuellaConCifrador(
                            actividad, "Abrir Gymit", "Usa tu huella para entrar", cifrador,
                            onCorrecta = { autorizado ->
                                // Si era irrecuperable ya se ha descartado y se pasa al acceso;
                                // si fue pasajero, la sesión sigue guardada y se puede reintentar
                                if (!sesion.completarApertura(autorizado) &&
                                    sesion.estado.value == SesionLocal.Estado.BLOQUEADA
                                ) {
                                    aviso = "No se ha podido abrir la sesión. Inténtalo de nuevo."
                                }
                            },
                            onFallo = { aviso = it }
                        )
                    }
                }
            )
        }
    }

    // Si la sesión se ha perdido por una huella nueva o datos dañados, se explica en el acceso
    if (estado == SesionLocal.Estado.SIN_SESION && avisoDescarte != null) {
        AlertDialog(
            onDismissRequest = sesion::olvidarAvisoDescarte,
            title = { Text("Vuelve a iniciar sesión") },
            text = { Text(avisoDescarte ?: "") },
            confirmButton = { TextButton(onClick = sesion::olvidarAvisoDescarte) { Text("Entendido") } }
        )
    }
}

@Composable
private fun PantallaDePuerta(
    titulo: String,
    explicacion: String,
    textoBoton: String,
    aviso: String?,
    onCancelar: (() -> Unit)?,
    onPulsar: () -> Unit,
    textoCancelar: String = "Cancelar"
) {
    val colores = GymitTema.colores
    // Surface de Material 3: opaca y sin dejar pasar toques a lo que haya debajo
    Surface(modifier = Modifier.fillMaxSize(), color = colores.marca) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Outlined.Fingerprint, contentDescription = null, tint = colores.marcaAcento, modifier = Modifier.size(72.dp))
        Spacer(Modifier.height(24.dp))
        Text(titulo, style = MaterialTheme.typography.headlineSmall, color = colores.onMarca, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(explicacion, style = MaterialTheme.typography.bodyLarge, color = colores.onMarca, textAlign = TextAlign.Center)
        Spacer(Modifier.height(32.dp))
        Button(
            onClick = onPulsar,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = colores.marcaAcento, contentColor = colores.marca)
        ) { Text(textoBoton) }
        if (onCancelar != null) {
            TextButton(onClick = onCancelar) { Text(textoCancelar, color = colores.onMarca) }
        }
        if (aviso != null) {
            Spacer(Modifier.height(16.dp))
            Text(aviso, color = colores.avisoSobreMarca, textAlign = TextAlign.Center)
        }
    }
    }
}
