package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lo que sale al abrir la app, después del desbloqueo: la primera vez, para qué sirve cada permiso y la pregunta de Android;
 * después, como máximo una vez al día, el aviso de versión estable nueva. Va una sola vez, en MainActivity.
 */
@Composable
fun StartDialogs(vm: MainVm) {
    val ctx = LocalContext.current
    if (AppLock.locked && AppLock.enabled(ctx)) return
    PermsIntro(vm)
    if (StartPerms.done) UpdateNoticeDialog(vm)
}

/** Una línea por permiso y «Continuar», que abre la pregunta de Android con todos los que faltan juntos. */
@Composable
private fun PermsIntro(vm: MainVm) {
    val ctx = LocalContext.current
    var need by remember { mutableStateOf<List<StartPerms.Need>>(emptyList()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        // La cámara no vuelve a preguntar la ubicación al tomar fotos (como si la hubiera pedido ella).
        if (StartPerms.FINE in res || StartPerms.COARSE in res) vm.locationAsked = true
        StartPerms.finish(ctx)
    }
    LaunchedEffect(Unit) {
        if (StartPerms.done) return@LaunchedEffect
        val n = if (ctx.getSharedPreferences("app", 0).getBoolean(StartPerms.KEY, false)) emptyList() else StartPerms.missing(ctx, vm.gps)
        if (n.isEmpty()) StartPerms.finish(ctx) else need = n
    }
    if (need.isEmpty()) return
    AlertDialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text("Permisos de BuildLog") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Android te va a preguntar por estos permisos:")
                need.forEach { n ->
                    Text(buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(n.label) }; append(": " + n.why) })
                }
                Text("Si dices que no a alguno, la app sigue funcionando sin eso; puedes darlo después en los ajustes del teléfono.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { val all = need.flatMap { it.perms }; need = emptyList(); ask.launch(all.toTypedArray()) }) { Text("Continuar") } })
}

/** «BuildLog X disponible»: «Instalar» lleva a Configuración › Actualizaciones, que la baja de una vez; «Más tarde» lo cierra. */
@Composable
private fun UpdateNoticeDialog(vm: MainVm) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<Updates.Release?>(null) }
    // Al abrir la app y al volver a ella (si quedó abierta de un día para otro); [UpdateNotice.check] decide si toca consultar.
    LifecycleResumeEffect(Unit) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { UpdateNotice.check(ctx.applicationContext) }.getOrNull() }
            if (r != null) found = r
        }
        onPauseOrDispose { }
    }
    val r = found ?: return
    AlertDialog(onDismissRequest = { found = null }, title = { Text("BuildLog ${r.versionName} disponible") },
        text = {
            Text("Hay una versión estable nueva de BuildLog (tienes la ${Updates.installedName(ctx)}). Se descarga de GitHub" + (if (r.size > 0) " (${sizeText(r.size)})" else "") + " " +
                "y Android te pide confirmar la instalación. Tus informes y fotos no se tocan.")
        },
        confirmButton = { TextButton(onClick = {
            found = null; UpdateNotice.offer = r
            val to = Screen.SettingsPart(SettingsPage.UPDATES)
            if (vm.screen != to) vm.go(to)
        }) { Text("Instalar") } },
        dismissButton = { TextButton(onClick = { found = null }) { Text("Más tarde") } })
}
