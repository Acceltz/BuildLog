package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatesScreen(vm: MainVm) {
    val ctx = LocalContext.current
    val list = vm.templates.collectAsStateCompat()
    val groups = vm.groups.collectAsStateCompat()
    // Las pestañas se cambian tocándolas o deslizando a los lados.
    val pager = androidx.compose.foundation.pager.rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val tab = pager.currentPage
    var reportTpls by remember { mutableStateOf(Access.templates(ctx)) }
    var deletingTpl by remember { mutableStateOf<ReportTemplates.Template?>(null) }
    var edit by remember { mutableStateOf<TemplateE?>(null) }
    var adding by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) } // el diálogo vuelve si Android cierra la app
    var deleting by remember { mutableStateOf<TemplateE?>(null) }
    var using by remember { mutableStateOf<ReportTemplates.Template?>(null) }
    // Estructura de una plantilla de informe en edición (nueva, propia o copia de una de la app).
    var shaping by remember { mutableStateOf<ReportTemplates.Template?>(null) }
    shaping?.let { s ->
        ReportTemplateEditor(s, onSave = { ReportTemplates.saveUser(ctx, it); reportTpls = Access.templates(ctx); shaping = null }, onCancel = { shaping = null })
        return
    }
    Scaffold(
        topBar = { TopAppBar(title = { BarTitle("Plantillas") }, navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = {
                if (tab == 1) adding = true
                else shaping = ReportTemplates.Template(ReportTemplates.newKey(), "", "", "", listOf(Components.Part("Datos generales", "Fecha:\nFrente / tramo:")), user = true)
            }, icon = { Icon(Icons.Default.Add, if (tab == 1) "Nuevo texto" else "Nueva plantilla") }, text = { Text(if (tab == 1) "Nuevo texto" else "Nueva plantilla") })
        }
    ) { pad ->
        Column(Modifier.padding(pad)) {
            TabRow(tab) {
                Tab(tab == 0, { scope.launch { pager.animateScrollToPage(0) } }, text = { Text("Informes") })
                Tab(tab == 1, { scope.launch { pager.animateScrollToPage(1) } }, text = { Text("Textos") })
            }
            androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxSize(), verticalAlignment = Alignment.Top) { page ->
            if (page == 0) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text("Informes con su estructura lista (textos, tablas y secciones de fotos): al crear un informe elige la plantilla, o tócala aquí. " +
                    "Para cambiar una de la app, «Duplicar y editar»; también se guarda un informe como plantilla desde su menú.",
                    Modifier.padding(4.dp), style = MaterialTheme.typography.bodySmall) }
                items(reportTpls, key = { it.key }) { t ->
                    Card(onClick = { using = t }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Glyph("report", Modifier.size(24.dp)); Spacer(Modifier.width(8.dp))
                                Text(t.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                if (t.user) IconButton(onClick = { deletingTpl = t }) { Icon(Icons.Default.Delete, "Borrar plantilla") }
                            }
                            Text(if (t.user) "Propia" else "Etiqueta: " + Components.tagName(t.tag), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary)
                            Text(t.description, style = MaterialTheme.typography.bodySmall)
                            Text(t.parts.joinToString(" · ") { it.title }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row {
                                TextButton(onClick = { using = t }) { Text("Usar") }
                                // Las de la app no se cambian: se copian como propias y se edita la copia.
                                TextButton(onClick = { shaping = if (t.user) t else t.copy(key = ReportTemplates.newKey(), name = Limits.cut(t.name + " (propia)", Limits.TEMPLATE_NAME), user = true) }) {
                                    Text(if (t.user) "Editar" else "Duplicar y editar")
                                }
                            }
                        }
                    }
                }
            } else LazyColumn(Modifier.fillMaxSize()) {
                if (list.isEmpty()) item { Text("Aún no hay plantillas de texto. Crea textos que repites seguido; se insertan al editar un texto o una foto.", Modifier.padding(16.dp)) }
                items(list, key = { it.id }) { t ->
                    ListItem(headlineContent = { Text(t.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }, supportingContent = { Text(t.text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { RowMenu({ edit = t }, { deleting = t }) }, modifier = Modifier.clickable { edit = t })
                    HorizontalDivider()
                }
            }
            }
        }
    }
    deletingTpl?.let { t ->
        AlertDialog(onDismissRequest = { deletingTpl = null }, title = { Text("Borrar plantilla") },
            text = { Text("¿Borrar la plantilla «${t.name}»? Los informes ya creados con ella no cambian.") },
            confirmButton = { TextButton(onClick = { ReportTemplates.deleteUser(ctx, t.key); reportTpls = Access.templates(ctx); deletingTpl = null }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { deletingTpl = null }) { Text("Cancelar") } })
    }
    using?.let { t ->
        var title by remember(t) { mutableStateOf("") }
        var gid by remember(t) { mutableLongStateOf(groups.firstOrNull()?.id ?: 0L) }
        AlertDialog(onDismissRequest = { using = null }, title = { Text(t.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(title, { title = Limits.cut(it, Limits.REPORT_TITLE) }, label = { Text("Título del informe") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(Fmt.titleNow(ReportTemplates.titlePrefix(t))) },
                        supportingText = { Text("Si lo dejas vacío, se llama con la fecha y la hora.") })
                    Text("Proyecto", style = MaterialTheme.typography.titleSmall)
                    if (groups.isEmpty()) Text("Primero crea un proyecto en Inicio.", style = MaterialTheme.typography.bodySmall)
                    groups.forEach { g ->
                        Row(Modifier.fillMaxWidth().selectable(gid == g.id, role = androidx.compose.ui.semantics.Role.RadioButton) { gid = g.id }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(gid == g.id, null); Text(g.name, Modifier.padding(start = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text("Trae estos textos: " + t.parts.joinToString(", ") { it.title } + ".", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = groups.any { it.id == gid }, onClick = {
                    vm.addReport(gid, title, t.key)
                    vm.message = "Informe creado en «${groups.first { it.id == gid }.name}»"
                    using = null
                }) { Text("Crear") }
            },
            dismissButton = { TextButton(onClick = { using = null }) { Text("Cancelar") } })
    }
    if (adding) TemplateDialog(null, { n, t -> vm.addTemplate(n, t); adding = false }, { adding = false })
    edit?.let { t -> TemplateDialog(t, { n, x -> vm.saveTemplate(t.copy(name = n, text = x)); edit = null }, { edit = null }) }
    deleting?.let { t ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Borrar plantilla") }, text = { Text("¿Borrar «${t.name}»?") },
            confirmButton = { TextButton(onClick = { vm.deleteTemplate(t); deleting = null }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } })
    }
}

@Composable
fun TemplateDialog(t: TemplateE?, onOk: (String, String) -> Unit, onCancel: () -> Unit) {
    var n by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(t?.name ?: "") }
    var x by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(t?.text ?: "") }
    AlertDialog(onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false), title = { Text(if (t == null) "Nueva plantilla" else "Editar plantilla") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextBox(n, { n = it }, "Nombre", Limits.TEMPLATE_NAME)
                TextBox(x, { x = it }, "Texto", Limits.TEMPLATE_TEXT, singleLine = false, minLines = 4, voice = true)
            }
        },
        confirmButton = { TextButton(enabled = n.isNotBlank(), onClick = { onOk(n, x) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/**
 * Estructura de una plantilla de informe: nombre, etiqueta y sus partes en orden (texto, sección de fotos o tabla).
 * Las partes se agregan, cambian, mueven y borran; al crear un informe con ella salen tal cual.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportTemplateEditor(initial: ReportTemplates.Template, onSave: (ReportTemplates.Template) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var desc by remember { mutableStateOf(initial.description) }
    var tag by remember { mutableStateOf(initial.tag) }
    val parts = remember { mutableStateListOf<Components.Part>().apply { addAll(initial.parts) } }
    var editing by remember { mutableStateOf<Int?>(null) } // -1 = parte nueva
    var asking by remember { mutableStateOf(false) }
    val changed = name != initial.name || desc != initial.description || tag != initial.tag || parts.toList() != initial.parts
    androidx.activity.compose.BackHandler { if (changed) asking = true else onCancel() }
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle("Plantilla de informe") },
            navigationIcon = { IconButton(onClick = { if (changed) asking = true else onCancel() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
            actions = { TextButton(enabled = name.isNotBlank() && parts.isNotEmpty(), onClick = {
                onSave(initial.copy(name = name.trim(), description = desc.trim(), tag = tag, parts = parts.toList(), user = true))
            }) { Text("Guardar") } })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextBox(name, { name = it }, "Nombre", Limits.TEMPLATE_NAME, placeholder = "Inspección SST semanal")
                    TextBox(desc, { desc = it }, "Para qué sirve (opcional)", Limits.COMPANY)
                    Text("Etiqueta del informe", style = MaterialTheme.typography.titleSmall)
                    Chips(listOf("" to "Ninguna") + Access.components(LocalContext.current).map { it.key to it.short }, tag) { tag = it }
                    Text("Partes (${parts.size}), en el orden del informe", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            items(parts.size) { k ->
                val p = parts[k]
                OutlinedCard(onClick = { editing = k }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(p.title.ifBlank { "(sin título)" }, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(partKind(p), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(enabled = k > 0, onClick = { parts.add(k - 1, parts.removeAt(k)) }) { Icon(Icons.Default.KeyboardArrowUp, "Subir") }
                        IconButton(enabled = k < parts.size - 1, onClick = { parts.add(k + 1, parts.removeAt(k)) }) { Icon(Icons.Default.KeyboardArrowDown, "Bajar") }
                        IconButton(onClick = { parts.removeAt(k) }) { Icon(Icons.Default.Delete, "Quitar") }
                    }
                }
            }
            item { OutlinedButton(onClick = { editing = -1 }) { Text("+ Agregar parte") } }
        }
    }
    editing?.let { k ->
        PartDialog(parts.getOrNull(k) ?: Components.Part(""), onOk = { p -> if (k < 0) parts.add(p) else parts[k] = p; editing = null }, onCancel = { editing = null })
    }
    if (asking) AlertDialog(onDismissRequest = { asking = false }, title = { Text("¿Salir sin guardar?") },
        text = { Text("Los cambios de esta plantilla se pierden.") },
        confirmButton = { TextButton(onClick = { asking = false; onCancel() }) { Text("Salir sin guardar") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Seguir editando") } })
}

private fun partKind(p: Components.Part) = when {
    p.table != null -> "Tabla: " + p.table.cols.joinToString(" · ") + if (p.table.rows.any { it.first().isNotBlank() }) " (${p.table.rows.size} filas)" else ""
    p.layout.isNotEmpty() -> "Sección de fotos: " + layoutName(p.layout).lowercase()
    else -> "Texto"
}

/** Una parte de la plantilla: texto (con su guía), sección de fotos (con su diseño) o tabla (columnas y, si se quiere, una fila por aspecto). */
@Composable
private fun PartDialog(p: Components.Part, onOk: (Components.Part) -> Unit, onCancel: () -> Unit) {
    var kind by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(when { p.table != null -> "table"; p.layout.isNotEmpty() -> "section"; else -> "text" }) }
    var title by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(p.title) }
    var body by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(p.body) }
    var layout by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(p.layout.ifEmpty { "FOUR" }) }
    var cols by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(p.table?.cols?.joinToString(" / ") ?: "Aspecto / Cumple / Observación") }
    var rows by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(p.table?.rows?.map { it.first() }?.filter { it.isNotBlank() }?.joinToString("\n") ?: "") }
    fun result(): Components.Part = when (kind) {
        "table" -> {
            val c = cols.split("/").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("Columna 1") }
            val r = rows.lines().map { it.trim() }.filter { it.isNotEmpty() }
            Components.Part(title.trim(), table = if (r.isEmpty()) TableData(c, List(3) { List(c.size) { "" } }).normalized() else TableData.checklist(c, r))
        }
        "section" -> Components.Part(title.trim(), body, layout)
        else -> Components.Part(title.trim(), body)
    }
    AlertDialog(onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(if (p.title.isEmpty()) "Nueva parte" else "Editar parte") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chips(listOf("text" to "Texto", "section" to "Sección de fotos", "table" to "Tabla"), kind) { kind = it }
                TextBox(title, { title = it }, "Título", Limits.ITEM_TITLE)
                when (kind) {
                    "table" -> {
                        TextBox(cols, { cols = it }, "Columnas, separadas por /", 300, hint = "Hasta ${TableData.MAX_COLS} columnas")
                        TextBox(rows, { rows = it }, "Filas: un aspecto por línea (opcional)", Limits.BODY, singleLine = false, minLines = 3,
                            hint = "Vacío = 3 filas en blanco para llenar")
                    }
                    "section" -> {
                        Text("Empieza página nueva y las fotos que siguen usan este diseño.", style = MaterialTheme.typography.bodySmall)
                        LayoutPicker(layout) { layout = it }
                    }
                    else -> TextBox(body, { body = it }, "Texto guía (opcional)", Limits.BODY, singleLine = false, minLines = 3,
                        placeholder = "Fecha:\nFrente / tramo:")
                }
            }
        },
        confirmButton = { TextButton(enabled = title.isNotBlank(), onClick = { onOk(result()) }) { Text("Aceptar") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}
