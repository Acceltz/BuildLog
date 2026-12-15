package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Page(vm: MainVm, title: String, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle(title) }, navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } })
    }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun AboutScreen(vm: MainVm) {
    val ctx = LocalContext.current
    val version = remember { Updates.installedName(ctx) }
    var open by remember { mutableStateOf<Lib?>(null) }
    Page(vm, "Acerca de y licencias") {
        Text("BuildLog $version", style = MaterialTheme.typography.titleLarge)
        Text("Informes fotográficos de obra.", style = MaterialTheme.typography.bodyMedium)
        Text("© 2026${if (OWNER.isNotBlank()) " $OWNER" else ""}. Todos los derechos reservados.", style = MaterialTheme.typography.bodyMedium)
        if (CONTACT.isNotBlank()) Text("Contacto: $CONTACT", style = MaterialTheme.typography.bodyMedium)
        Text("Licencias de terceros", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 12.dp))
        Text("BuildLog usa estas bibliotecas de código abierto. Toca una para leer su licencia.", style = MaterialTheme.typography.bodySmall)
        for (l in libs) ListItem(headlineContent = { Text(l.name) }, supportingContent = { Text("${l.who}\n${l.license}") },
            modifier = Modifier.clickable { open = l })
        Spacer(Modifier.height(24.dp))
    }
    open?.let { l ->
        val text = remember(l) { runCatching { ctx.assets.open("licencias/${l.file}").bufferedReader().use { it.readText() } }.getOrDefault("") }
        AlertDialog(onDismissRequest = { open = null }, title = { Text(l.name) },
            text = { Text(text, Modifier.verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
            confirmButton = { TextButton(onClick = { open = null }) { Text("Cerrar") } })
    }
}

@Composable
fun PrivacyScreen(vm: MainVm) {
    Page(vm, "Privacidad") {
        for ((t, b) in privacy) {
            Text(t, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            Text(b, style = MaterialTheme.typography.bodyMedium)
        }
        if (CONTACT.isNotBlank()) Text("Contacto: $CONTACT", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        Text("Última actualización: diciembre de 2026.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 16.dp))
    }
}
