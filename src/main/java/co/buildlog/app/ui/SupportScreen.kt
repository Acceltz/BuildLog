package co.buildlog.app.ui

import co.buildlog.app.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reportar un problema: primero lo que suele arreglarlo, luego el reporte en GitHub (o copiarlo para mandarlo). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupportScreen(vm: MainVm) {
    val ctx = LocalContext.current
    val device = remember { Support.device(ctx) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { error = withContext(Dispatchers.IO) { Support.lastError(ctx) } }
    var withError by rememberSaveable { mutableStateOf(true) }
    var what by rememberSaveable { mutableStateOf("") }
    val body = Support.body(what, device, if (withError) error else null)
    @Composable fun Section(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp))
    @Composable fun Tip(t: String, button: String, go: () -> Unit) = Column {
        Text(t, style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = go) { Text(button) }
    }
    Scaffold(topBar = { TopAppBar(title = { BarTitle("Reportar un problema") }, navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } }) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Section("Antes de reportar")
            Tip("¿Hay una versión nueva? Muchos errores ya están arreglados (Configuración › Actualizaciones).", "Ver actualizaciones") { vm.go(Screen.SettingsPart(SettingsPage.UPDATES)) }
            Tip("¿No abre la cámara o no guarda la ubicación? Revisa los permisos de BuildLog.", "Permisos de la app") {
                ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
            }
            Tip("¿Los informes no suben a Dropbox? Mira el estado de la sincronización.", "Equipo Dropbox") { vm.go(Screen.Team) }
            Tip("¿Borraste algo sin querer? Lo borrado queda $TRASH_DAYS días en la papelera.", "Papelera") { vm.go(Screen.Trash) }

            Section("Reporte")
            TextBox(what, { what = it }, "¿Qué pasó y qué hacías?", Limits.NOTE, singleLine = false, minLines = 4, voice = true)
            error?.let { e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(withError, { withError = it })
                    Text("Incluir el último error de la app (${e.lineSequence().first()})", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text("Así va el reporte:", style = MaterialTheme.typography.labelLarge)
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                Text(body, Modifier.padding(10.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 60)
            }
            Text("Se abre en GitHub (necesitas una cuenta, es gratis) y queda público: no escribas nombres, cédulas, datos de la obra " +
                "ni del equipo. Nada se envía hasta que tú lo publicas allá.", style = MaterialTheme.typography.bodySmall)
            fun copy() = ctx.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("Reporte de BuildLog", Support.title(what) + "\n\n" + body))
            Button(onClick = {
                val l = Support.link(what, device, if (withError) error else null)
                if (l.cut) { copy(); vm.message = "El reporte es largo: en GitHub va recortado y el completo quedó copiado; pégalo allá debajo" }
                try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l.url))) }
                catch (e: Exception) { Toast.makeText(ctx, "No hay un navegador para abrir GitHub", Toast.LENGTH_LONG).show() }
            }, Modifier.fillMaxWidth()) { Text("Abrir el reporte en GitHub") }
            OutlinedButton(onClick = {
                copy()
                vm.message = "Reporte copiado: pégalo en un correo o un mensaje para quien administra BuildLog"
            }, Modifier.fillMaxWidth()) { Text("Copiar el reporte (sin GitHub)") }
            if (error != null) TextButton(onClick = { Support.clearError(ctx); error = null }) { Text("Borrar el último error guardado") }
            Spacer(Modifier.height(24.dp))
        }
    }
}
