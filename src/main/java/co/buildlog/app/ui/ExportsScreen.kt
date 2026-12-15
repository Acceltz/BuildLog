package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportsScreen(vm: MainVm) {
    val ctx = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val files = remember(version) { Exports.list(ctx) }
    Scaffold(topBar = { TopAppBar(title = { BarTitle("Mis exportaciones") }, navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } }) }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (files.isEmpty()) item { Text("Aún no has exportado ningún PDF.", Modifier.padding(8.dp)) }
            items(files, key = { it.path }) { f ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(f.nameWithoutExtension, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${Fmt.short(f.lastModified())} · ${sizeText(f.length())}", style = MaterialTheme.typography.bodySmall)
                        ExportActions(f, vm.uploading, {
                            val rid = vm.reportOfExport(f)
                            if (rid == 0L) vm.message = "No se sabe de qué informe es este PDF (es de antes de la versión 2.3). Ábrelo desde su informe con «Exportar» y súbelo ahí."
                            else vm.uploadToTeam(f, rid, plain = false)
                        }) { version++ }
                    }
                }
            }
        }
    }
}
