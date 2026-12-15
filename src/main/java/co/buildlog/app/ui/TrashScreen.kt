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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/** Papelera: carpetas, informes y esquemas borrados. Se restauran o se borran del todo; solos se borran a los [TRASH_DAYS] días. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(vm: MainVm) {
    val groups = vm.trashGroups.collectAsStateCompat()
    val reports = vm.trashReports.collectAsStateCompat()
    // Esquemas: archivos en files/esquemas con su fecha de papelera (no van en la base de datos).
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val planItems = rememberDb { sketchItems() } ?: emptyList() // los planos puestos en informes (etapa 3)
    var sketchTick by remember { mutableIntStateOf(0) }
    val sketches by produceState(emptyList<co.buildlog.app.sketch.Sketch>(), sketchTick) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { co.buildlog.app.sketch.SketchStore.purgeOld(ctx); co.buildlog.app.sketch.SketchStore.trashed(ctx) }
    }
    fun sketchIo(b: () -> Unit) { vm.viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { b(); sketchTick++ } }
    var deleting by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    fun until(at: Long) = "se borra del todo el " + Fmt.day(at + TRASH_DAYS * 86_400_000L)
    @Composable fun Actions(onRestore: () -> Unit, onDelete: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onRestore) { Text("Restaurar") }
        IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Borrar del todo") }
    }
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle("Papelera") }, navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
            actions = {
                TextButton(enabled = groups.isNotEmpty() || reports.isNotEmpty() || sketches.isNotEmpty(),
                    onClick = { deleting = "todo lo de la papelera" to { vm.emptyTrash(); sketchIo { co.buildlog.app.sketch.SketchStore.purgeOld(ctx, Long.MAX_VALUE) } } }) { Text("Vaciar") }
            })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text("Lo que borras queda aquí $TRASH_DAYS días y lo puedes restaurar. Después se borra solo, con sus fotos. " +
                    "Lo que está en la papelera no se sube a Dropbox.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
            }
            if (groups.isEmpty() && reports.isEmpty() && sketches.isEmpty()) item { Text("La papelera está vacía.", Modifier.padding(16.dp)) }
            items(groups, key = { "g" + it.g.id }) { t ->
                ListItem(leadingContent = { Glyph("folder", Modifier.size(28.dp)) },
                    headlineContent = { Text(t.g.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text("Proyecto con ${if (t.reports == 1) "1 informe" else "${t.reports} informes"} · ${until(t.g.deletedAt)}") },
                    trailingContent = { Actions({ vm.restoreGroup(t.g) }) { deleting = "el proyecto «${t.g.name}» con sus informes" to { vm.deleteGroup(t.g) } } })
                HorizontalDivider()
            }
            items(reports, key = { "r" + it.r.id }) { t ->
                ListItem(leadingContent = { ReportIcon(null) },
                    headlineContent = { Text(t.r.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text("En «${t.folder}» · ${if (t.photos == 1) "1 foto" else "${t.photos} fotos"} · ${until(t.r.deletedAt)}") },
                    trailingContent = { Actions({ vm.restoreReport(t.r) }) { deleting = "el informe «${t.r.title}»" to { vm.deleteReport(t.r) } } })
                HorizontalDivider()
            }
            items(sketches, key = { "s" + it.id }) { k ->
                val name = k.title.ifBlank { "Esquema" }
                ListItem(leadingContent = { co.buildlog.app.sketch.SketchGlyph("road", Modifier.size(28.dp)) },
                    headlineContent = { Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text("Esquema" + (if (k.project.isNotBlank()) " de «${k.project}»" else "") + " · ${until(k.deletedAt)}") },
                    trailingContent = {
                        Actions({ sketchIo { co.buildlog.app.sketch.SketchStore.restore(ctx, k.id) }; vm.message = "El esquema «$name» volvió a Esquemas" }) {
                            // Si está en informes, ahí queda su revisión emitida (la copia congelada no se borra).
                            val used = co.buildlog.app.sketch.PlanIssue.usedIn(planItems, k.id).map { it.reportId }.distinct().size
                            deleting = "el esquema «$name»" + (if (used == 0) "" else " (está en ${if (used == 1) "1 informe" else "$used informes"}: " +
                                "ahí sigue la revisión emitida)") to { sketchIo { co.buildlog.app.sketch.SketchStore.purge(ctx, k.id) } }
                        }
                    })
                HorizontalDivider()
            }
        }
    }
    deleting?.let { (what, go) -> DeleteDialog(what, { go(); deleting = null }, { deleting = null }) }
}
