package co.buildlog.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import co.buildlog.app.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * «Informe» de la barra (0.22, pedido del usuario el 14 dic: «que me muestre la lista de informes y no que abra uno automáticamente»).
 * Arriba el proyecto actual con «Cambiar»; sus informes, abiertos primero (el más nuevo arriba) y luego los cerrados, con las mismas
 * filas de Proyecto › Informes; abajo los abiertos en otros proyectos; y «Nuevo informe». Sin proyectos, «Nuevo proyecto».
 * Atrás vuelve al Inicio; desde un informe abierto aquí, Atrás vuelve a esta lista.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(vm: MainVm) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { Db.open(ctx).dao() }
    val groups = vm.groups.collectAsStateCompat()
    val reports = vm.reports.collectAsStateCompat()
    val project = AppNav.projectForNew(vm.currentProject, groups)
    val group = groups.firstOrNull { it.id == project }
    val rows by remember(project) { dao.reportRows(project) }.collectAsState(null)
    var tag by rememberSaveable(project) { mutableStateOf("") }
    var adding by rememberSaveable { mutableStateOf(false) }
    var changing by rememberSaveable { mutableStateOf(false) }
    // El id (saveable): al girar el teléfono el cuadro vuelve con lo escrito.
    var renamingId by rememberSaveable { mutableLongStateOf(0L) }
    val renaming = reports.firstOrNull { it.id == renamingId && renamingId != 0L }
    // Gama baja: la lista se pinta primero; planos, «Por subir» y las fotos de los de otros proyectos llegan después.
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withFrameNanos { }; late = true }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val plans by produceState(emptyMap<Long, Int>(), late) {
        if (late) dao.sketchItems().map { ProjectReports.planCounts(it) }.flowOn(Dispatchers.Default).collect { value = it }
    }
    val uploaded by produceState(emptyMap<Long, Boolean>(), project, tick, late) {
        value = if (late && project != 0L && Projects.projectOf(ctx, project) != null)
            withContext(Dispatchers.IO) { runCatching { Sync.uploaded(ctx, dao, only = project) }.getOrDefault(emptyMap()) } else emptyMap()
    }
    val others = remember(reports, project) { ReportList.others(Current.recent(ctx), reports, project) }
    val otherPhotos by produceState(emptyMap<Long, Int>(), others, late) {
        if (!late || others.isEmpty()) return@produceState
        value = withContext(Dispatchers.IO) {
            val ids = others.map { it.id }.toSet()
            others.map { it.groupId }.distinct().flatMap { g -> runCatching { dao.reportRows(g).first() }.getOrDefault(emptyList()) }
                .filter { it.r.id in ids }.associate { it.r.id to it.photos }
        }
    }
    val names = groups.associate { it.id to it.name }

    Scaffold(containerColor = MaterialTheme.colorScheme.background, floatingActionButton = {
        if (project != 0L && rows?.isNotEmpty() == true) ExtendedFloatingActionButton(onClick = { adding = true },
            modifier = Modifier.padding(bottom = LocalBarOverlap.current), containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary, icon = { Icon(Icons.Default.Add, "Nuevo informe") },
            text = { Text("Nuevo informe", fontWeight = FontWeight.Bold) })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Informes", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                    if (group != null) Text(group.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (groups.size > 1) TextButton(onClick = { changing = true }, Modifier.heightIn(min = 48.dp)) { Text("Cambiar", fontWeight = FontWeight.Bold) }
            }
            if (project == 0L) { Empty("Todavía no tienes proyectos", "Nuevo proyecto") { vm.home(); BarEvents.newProject = true }; return@Column }
            val all = rows ?: run { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
            val chips = remember(all) { ProjectReports.chips(all.map { it.r }) }
            val tagNow = if (chips.any { it.tag == tag }) tag else ""
            val (open, closed) = remember(all, tagNow) { ReportList.ofProject(all.filter { tagNow.isEmpty() || tagNow in it.r.tagList() }) }
            if (chips.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                chips.forEach { c -> FilterChip(tagNow == c.tag, { tag = if (tagNow == c.tag) "" else c.tag }, { Text("${c.label} ${c.count}") }) }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp + LocalBarOverlap.current)) {
                if (all.isEmpty()) item { Empty("Este proyecto no tiene informes", "Nuevo informe") { adding = true } }
                fun LazyListScope.section(title: String, list: List<ReportRow>, line: (ReportRow) -> String) {
                    if (list.isEmpty()) return
                    item(key = "h$title") { SectionLabel(title, list.size) }
                    items(list, key = { "r" + it.r.id }) { row ->
                        val r = row.r
                        val first = row.r.id == list.first().r.id
                        val last = row.r.id == list.last().r.id
                        Column(Modifier.padding(horizontal = 12.dp).clip(cardPart(first, last)).background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
                            ReportRowView(r, line(row), ProjectReports.states(r, uploaded), reportActions(vm, r, ctx, scope) { renamingId = r.id },
                                onClick = { vm.go(Screen.Report(r.id)) })
                            if (!last) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
                section("Abiertos", open) { ProjectReports.line(it.r.createdAt, it.photos, plans[it.r.id] ?: 0) }
                section("Cerrados", closed) { ProjectReports.line(it.r.createdAt, it.photos, plans[it.r.id] ?: 0) }
                section("Abiertos en otros proyectos", others.map { ReportRow(it, otherPhotos[it.id] ?: 0) }) {
                    listOfNotNull(names[it.r.groupId], ProjectReports.line(it.r.createdAt, it.photos, plans[it.r.id] ?: 0)).joinToString(" · ")
                }
            }
        }
    }
    if (adding && project != 0L) NewReportSheet(vm, project) { adding = false }
    if (changing) ModalBottomSheet(onDismissRequest = { changing = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text("¿De qué proyecto?", Modifier.padding(horizontal = 16.dp), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(groups.sortedBy { it.name.lowercase() }, key = { it.id }) { g ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { vm.pickProject(g.id); changing = false }
                        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(g.name, Modifier.weight(1f), fontSize = 14.sp, fontWeight = if (g.id == project) FontWeight.ExtraBold else FontWeight.Normal,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (g.id == project) Icon(Icons.Default.Check, "Actual", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
    renaming?.let { r -> PromptDialog("Renombrar informe", "Título", r.title, max = Limits.REPORT_TITLE, onOk = { vm.renameReport(r, it); renamingId = 0L }, onCancel = { renamingId = 0L }) }
}

/** Esquinas de una fila dentro de la tarjeta: la primera arriba, la última abajo. */
private fun cardPart(first: Boolean, last: Boolean) = RoundedCornerShape(
    topStart = if (first) 16.dp else 0.dp, topEnd = if (first) 16.dp else 0.dp, bottomStart = if (last) 16.dp else 0.dp, bottomEnd = if (last) 16.dp else 0.dp)

@Composable
private fun SectionLabel(t: String, n: Int) = Text("${t.uppercase()} · $n", Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
    fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Empty(title: String, button: String, onClick: () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Button(onClick = onClick, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary)) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text(button, fontWeight = FontWeight.Bold) }
    }
