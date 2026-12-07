package es.uma.seguridad.gymit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.fragment.app.FragmentActivity
import es.uma.seguridad.gymit.datos.Registro
import es.uma.seguridad.gymit.datos.SesionLocal
import es.uma.seguridad.gymit.ui.theme.GymitTema

/* ==========================================================================
   LA PUERTA BIOMÉTRICA (P3.1)

   Envuelve a toda la app: mientras la sesión guardada esté bloqueada, la
   navegación no se compone. No es que la tape: no existe.

   Lo que protege los datos no es este composable. Si alguien parchea esta
   pantalla y la salta, no consigue nada: al otro lado no hay datos
   descifrados, porque descifrar exige un cifrador que sólo entrega el sistema
   tras una huella buena (Biometria.kt).

   P3.3 paso 4: el enlace profundo gymit://entrada/{id} pasa también por aquí.
   Cada invocación desde fuera relanza la actividad y vuelve a evaluar la
   sesión, así que ninguna llamada externa llega a los datos sin la huella.
   ========================================================================== */

@Composable
fun PuertaBiometrica(
    actividad: FragmentActivity,
    sesion: SesionLocal,
    onCancelar: () -> Unit,
    contenido: @Composable () -> Unit
) {
    val estado by sesion.estado.collectAsState()
    var aviso by remember(estado) { mutableStateOf<String?>(null) }

    when (estado) {
        SesionLocal.Estado.SIN_SESION, SesionLocal.Estado.ABIERTA -> contenido()

        SesionLocal.Estado.PENDIENTE_DE_GUARDAR -> PantallaDePuerta(
            titulo = "Protege tu sesión",
            explicacion = "Pon el dedo para guardar tu sesión cifrada en este móvil. " +
                "A partir de ahora, Gymit te la pedirá cada vez que la abras.",
            textoBoton = "Poner el dedo",
            aviso = aviso,
            onCancelar = onCancelar,
            onPulsar = {
                /*
                 * P3.1 paso 5, caso 2: sin huella registrada el Keystore se niega
                 * a CREAR la clave. Decisión: no guardar nada en claro y
                 * explicarlo, en lugar de cerrarse o seguir sin cifrar.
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

        SesionLocal.Estado.BLOQUEADA -> PantallaDePuerta(
            titulo = "Abre Gymit",
            explicacion = "Tu sesión está guardada y cifrada en este móvil. Pon el dedo para abrirla.",
            textoBoton = "Poner el dedo",
            aviso = aviso,
            onCancelar = null,
            onPulsar = {
                /*
                 * Si se registró una huella nueva, la clave está invalidada y falla
                 * aquí mismo: sólo en ese caso se descarta la sesión. Un fallo
                 * pasajero del Keystore no borra nada; se avisa y se puede reintentar.
                 */
                val cifrador = try {
                    sesion.cifradorParaAbrir()
                } catch (e: KeyPermanentlyInvalidatedException) {
                    sesion.descartarSesionIrrecuperable()
                    null
                } catch (e: Exception) {
                    Registro.w("PuertaBiometrica", "No se puede abrir: ${e.javaClass.simpleName}")
                    aviso = "No se ha podido abrir la sesión. Inténtalo de nuevo."
                    null
                }
                if (cifrador != null) {
                    pedirHuellaConCifrador(
                        actividad, "Abrir Gymit", "Usa tu huella para entrar", cifrador,
                        onCorrecta = { autorizado -> sesion.completarApertura(autorizado) },
                        onFallo = { aviso = it }
                    )
                }
            }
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
    onPulsar: () -> Unit
) {
    val colores = GymitTema.colores
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colores.marca)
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
            TextButton(onClick = onCancelar) { Text("Cancelar", color = colores.onMarca) }
        }
        if (aviso != null) {
            Spacer(Modifier.height(16.dp))
            Text(aviso, color = colores.avisoSobreMarca, textAlign = TextAlign.Center)
        }
    }
}
