package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.LifecycleResumeEffect
import co.buildlog.app.photos.DcimThumb
import co.buildlog.app.photos.ProjectPhotos
import co.buildlog.app.photos.ShotE
import co.buildlog.app.sketch.PlanInfo
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.SketchLinks
import co.buildlog.app.sketch.SketchRow
import co.buildlog.app.sketch.SketchStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Alto de la portada del proyecto abierta y de la barra en que se encoge al bajar la lista. */
private val COVER_H = 180.dp
private val BAR_H = 56.dp

/**
 * Pantalla del proyecto (0.21): portada que se encoge al bajar, cifras y «Fotos por abscisa» (llegan después de la lista) y cuatro
 * pestañas que también se cambian deslizando: Informes · Fotos y videos · Planos · Hallazgos. Cada pestaña pide a la base solo lo de
 * este proyecto. El ⋮ trae Datos del proyecto, Cambiar portada, Renombrar, Vincular carpeta, Archivar y Mover a la papelera.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupScreen(vm: MainVm, id: Long) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { Db.open(ctx).dao() }
    val group = vm.groups.collectAsStateCompat().firstOrNull { it.id == id }
    // La primera vez se abre en la pestaña que pidió la barra o una cifra del Inicio (y se apaga); si no, en Informes.
    val pager = rememberPagerState(initialPage = remember { ProjectReports.startTab(BarEvents.projectTab) }) { 4 }
    // La pestaña que pidió la barra o una cifra se atiende y se apaga; también si el proyecto ya estaba abierto («Ver todos»).
    LaunchedEffect(BarEvents.projectTab) { BarEvents.projectTab?.let { pager.scrollToPage(ProjectReports.startTab(it)); BarEvents.projectTab = null } }
    var q by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    // Planos del proyecto: los ligados por id y, los de antes o creados solo con el nombre, por el nombre (y se guardan ligados y
    // con el nombre de hoy del proyecto, por si se renombró).
    var sketches by remember { mutableStateOf<List<Sketch>?>(null) }
    var sTick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { sTick++; onPauseOrDispose { } }
    LaunchedEffect(id, sTick, group?.name) {
        sketches = withContext(Dispatchers.IO) { runCatching {
            val gs = dao.allGroups()
            val all = SketchStore.list(ctx)
            val linked = SketchLinks.toSync(all, gs).onEach { runCatching { SketchStore.save(ctx, it) } }.associateBy { it.id }
            all.map { linked[it.id] ?: it }.filter { SketchLinks.belongs(it, id, gs) }
        }.getOrDefault(emptyList()) }
    }
    var newPlan by rememberSaveable { mutableStateOf(false) }
    var renamingPlan by remember { mutableStateOf<Sketch?>(null) }
    var addingReport by remember { mutableStateOf(false) }
    val dialogs = rememberProjectDialogs()
    val teamCode = remember { TeamStore.load(ctx) != null }
    val rows by remember(id) { dao.reportRows(id) }.collectAsState(null)

    // Escoger varios informes (mantener uno): quién está escogido, y las ventanas de Mover.
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var moving by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()
    fun toggle(rid: Long) { selected = if (rid in selected) selected - rid else selected + rid }
    BackHandler(selecting) { selected = emptySet() }
    BackHandler(searching && !selecting) { searching = false; q = "" }

    // La cabecera se encoge antes de mover la lista (NestedScrollConnection): de 180 dp a la barra de 56 dp.
    val maxPx = with(LocalDensity.current) { (COVER_H - BAR_H).toPx() }
    var off by remember { mutableFloatStateOf(0f) }
    val connection = remember(maxPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < 0f && off < maxPx) { val d = minOf(-available.y, maxPx - off); off += d; return Offset(0f, -d) }
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y > 0f && off > 0f) { val d = minOf(available.y, off); off -= d; return Offset(0f, d) }
                return Offset.Zero
            }
        }
    }
    val collapsedLook by remember(maxPx) { derivedStateOf { off > maxPx * 0.5f } }
    val coverData = rememberCoverData(vm)
    // Gama baja: la lista se pinta primero; las cifras y lo que cuesta calcular llegan un cuadro después.
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withFrameNanos { }; late = true }
    // Planos por informe (la lista de informes) e informes por plano (la pestaña Planos, «En 2 informes»).
    val planItems by produceState(emptyList<ItemE>(), late) {
        if (!late) return@produceState
        dao.sketchItems().collect { value = it }
    }
    val plans = remember(planItems) { ProjectReports.planCounts(planItems) }
    val inReports = remember(planItems) { co.buildlog.app.sketch.PlanCards.reportsByPlan(planItems) }
    val pickPlan = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        // Queda en «Recibidos de la oficina» de este proyecto: lo revisa y lo crea la pantalla de Planos, que abre el editor.
        if (uri != null) { vm.incomingGroup = id; vm.incomingPlan = uri; vm.go(Screen.Sketches) }
    }
    // «Por subir» o «Subido»: se vuelve a leer al volver a la pantalla (fuera del hilo principal).
    val uploaded by produceState(emptyMap<Long, Boolean>(), sTick, late) {
        if (late && Projects.projectOf(ctx, id) != null) value = withContext(Dispatchers.IO) { runCatching { Sync.uploaded(ctx, dao, only = id) }.getOrDefault(emptyMap()) }
    }

    Scaffold(
        floatingActionButton = {
            if (!selecting && !searching) when (pager.currentPage) {
                0 -> if (rows?.isNotEmpty() == true) ExtendedFloatingActionButton(onClick = { addingReport = true }, modifier = Modifier.padding(bottom = LocalBarOverlap.current), containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary, icon = { Icon(Icons.Default.Add, "Nuevo informe") }, text = { Text("Nuevo informe", fontWeight = FontWeight.Bold) })
                2 -> ExtendedFloatingActionButton(onClick = { newPlan = true }, modifier = Modifier.padding(bottom = LocalBarOverlap.current), containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary, icon = { Icon(Icons.Default.Add, "Nuevo plano") }, text = { Text("Nuevo plano", fontWeight = FontWeight.Bold) })
                else -> {}
            }
        }
    ) { pad ->
        if (group == null) {
            Column(Modifier.padding(pad).fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("Este proyecto ya no existe.", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { vm.home() }, Modifier.heightIn(min = 48.dp)) { Text("Volver al Inicio") }
            }
            return@Scaffold
        }
        val actions = remember(group, teamCode) { dialogs.actions(vm, group, pin = false, link = teamCode, onTrash = { vm.home() }) }
        Column(Modifier.padding(pad).nestedScroll(connection)) {
            if (selecting) SelectionBar(selected.size, onClose = { selected = emptySet() }, onShare = {
                val ids = selected.toList()
                scope.launch {
                    val files = ids.associateWith { vm.currentPdf(it) }
                    val split = ProjectReports.shareSplit(ids, files.filterValues { it != null }.keys)
                    ProjectReports.shareNote(split.missing).takeIf { it.isNotEmpty() }?.let { vm.message = it }
                    if (split.ready.isNotEmpty()) Exports.shareMany(ctx, split.ready.mapNotNull { files[it] })
                    if (split.missing == 0) selected = emptySet()
                }
            }, onMove = { moving = true }, onTrash = { vm.trashReports(selected.toList()); selected = emptySet() })
            else {
                ProjectHeader(group, coverData, remember(group.info) { ProjectReports.subtitle(group.projectInfo()) }, { off / maxPx }, collapsedLook,
                    onBack = { vm.back() }, onSearch = { searching = !searching; if (!searching) q = "" }, actions = actions)
                if (group.archived) Text("Archivado: sigue sincronizando. Está en «Archivados».", Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Cifras y «Fotos por abscisa»: se encogen junto con la portada y llegan después de la lista.
                // El recorte va antes del alto encogido: puesto después recortaba al alto entero y las cifras asomaban debajo de las
                // pestañas con la portada encogida (0.21.0, emulador F2).
                Box(Modifier.fillMaxWidth().clipToBounds().layout { m, c ->
                    val p = m.measure(c)
                    val h = (p.height * (1f - (off / maxPx).coerceIn(0f, 1f))).roundToInt()
                    layout(p.width, h) { p.place(0, 0) }
                }) {
                    if (late) FiguresBlock(vm, group, sketches?.size, onTab = { t -> scope.launch { pager.animateScrollToPage(t) } })
                }
            }
            val tabs = @Composable {
                listOf("Informes", "Fotos y videos", "Planos", "Hallazgos").forEachIndexed { i, t ->
                    Tab(selected = pager.currentPage == i, enabled = !selecting, onClick = { scope.launch { pager.animateScrollToPage(i) } }, text = { Text(t) })
                }
            }
            // En pantalla ancha (tableta, acostado) las cuatro caben: ocupan todo el ancho, como las tarjetas (emulador 0.21.0, I1).
            if (LocalConfiguration.current.screenWidthDp >= AppNav.WIDE_DP) TabRow(selectedTabIndex = pager.currentPage) { tabs() }
            else ScrollableTabRow(selectedTabIndex = pager.currentPage, edgePadding = 8.dp) { tabs() }
            if (searching && !selecting) SearchField(q) { q = it }
            if (searching && !selecting && q.isNotBlank()) SearchResults(vm, group, q, rows.orEmpty(), onShots = { searching = false; q = ""; scope.launch { pager.scrollToPage(1) } })
            else HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !selecting) { page ->
                when (page) {
                    0 -> ReportsTab(vm, group, rows, plans, uploaded, selected, ::toggle, onNew = { addingReport = true })
                    1 -> ProjectPhotos(vm, group)
                    2 -> co.buildlog.app.sketch.ProjectPlansTab(vm, sketches, inReports,
                        onOpenFile = { runCatching { pickPlan.launch(arrayOf("*/*")) }.onFailure { vm.message = "No hay una app para escoger archivos" } },
                        onMissing = { s -> vm.planMissingFor = s.id; vm.go(Screen.SketchEdit(s.id)) },
                        onRename = { renamingPlan = it }, onChanged = { sTick++ })
                    else -> FindingsList(vm, id)
                }
            }
        }
    }
    dialogs.Show(vm)
    if (addingReport) NewReportSheet(vm, id) { addingReport = false }
    if (moving) MoveDialog(vm.groups.collectAsStateCompat().filter { it.id != id && it.deletedAt == 0L }, onPick = { gid ->
        vm.moveReports(selected.toList(), gid); selected = emptySet(); moving = false
    }, onDismiss = { moving = false })
    // Plano nuevo desde el proyecto: nace ligado a él y con los datos del proyecto en la marquilla.
    if (newPlan && group != null) co.buildlog.app.sketch.NewPlanSheet(vm, group) { newPlan = false }
    renamingPlan?.let { s ->
        PromptDialog("Renombrar plano", "Nombre", s.title, max = Limits.SKETCH_TITLE, onOk = { t ->
            renamingPlan = null
            scope.launch { withContext(Dispatchers.IO) { SketchStore.rename(ctx, s.id, t) }; sTick++ }
        }, onCancel = { renamingPlan = null })
    }
}

/** Botón redondo sobre la foto de la portada (44 dp). */
@Composable
private fun CircleButton(onClick: () -> Unit, description: String, icon: @Composable () -> Unit) {
    IconButton(onClick = onClick, Modifier.size(44.dp).background(Color.Black.copy(alpha = 0.4f), CircleShape)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) { Box(Modifier.semantics { contentDescription = description }) { icon() } }
    }
}

/**
 * La portada del proyecto: la foto con un velo oscuro abajo, el nombre (blanco, negrita 22), «K12+000 → K14+880 · Obra» y los botones
 * redondos (Atrás, Buscar, ⋮). [collapse] (0 a 1) dice cuánto se encogió: de 180 dp a la barra de 56 dp con solo el nombre.
 */
@Composable
private fun ProjectHeader(g: GroupE, data: CoverData, subtitle: String, collapse: () -> Float, collapsedLook: Boolean,
                          onBack: () -> Unit, onSearch: () -> Unit, actions: List<Pair<String, () -> Unit>>) {
    Box(Modifier.fillMaxWidth().layout { m, c ->
        val h = lerp(COVER_H.toPx(), BAR_H.toPx(), collapse().coerceIn(0f, 1f)).roundToInt()
        val p = m.measure(Constraints.fixed(c.maxWidth, h))
        layout(p.width, h) { p.place(0, 0) }
    }.clipToBounds()) {
        ProjectCover(g, data, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.25f), Color.Black.copy(alpha = 0.78f)))))
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
            CircleButton(onBack, "Atrás") { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
            Spacer(Modifier.weight(1f))
            CircleButton(onSearch, "Buscar en el proyecto") { Icon(Icons.Default.Search, null) }
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(44.dp).background(Color.Black.copy(alpha = 0.4f), CircleShape), contentAlignment = Alignment.Center) {
                CompositionLocalProvider(LocalContentColor provides Color.White) { ActionsMenu(actions) }
            }
        }
        val start by animateDpAsState(if (collapsedLook) 60.dp else 16.dp, label = "start")
        val end by animateDpAsState(if (collapsedLook) 108.dp else 16.dp, label = "end")
        Column(Modifier.align(Alignment.BottomStart).padding(start = start, end = end, bottom = 12.dp)) {
            Text(g.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = if (collapsedLook) 1 else 2,
                overflow = TextOverflow.Ellipsis, lineHeight = 26.sp)
            AnimatedVisibility(!collapsedLook && subtitle.isNotEmpty()) {
                Text(subtitle, color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Cifras (cada una cambia de pestaña) y «Fotos por abscisa» (con el tramo sin fotos que abre el mapa); llegan después de la lista. */
@Composable
private fun FiguresBlock(vm: MainVm, g: GroupE, plans: Int?, onTab: (Int) -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { Db.open(ctx).dao() }
    val row by remember(g.id) { dao.projectRows().map { l -> l.firstOrNull { it.g.id == g.id } } }.collectAsState(null)
    val nums = rememberProjectNumbers()
    val r = row; val n = nums
    // «Fotos por abscisa» se arma solo cuando cambian las cifras o el tramo, no en cada pintada.
    val strip = remember(n, g.info) { n?.strip(g) }
    if (r == null || n == null || plans == null) return
    fun open(at: Double) = vm.openMapAt(g.id, ProjectStats.near(n.stations[g.id].orEmpty(), at))
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FiguresRow(n.figures(r, plans), onTab)
        strip?.let { s -> StationStrip(s, onTap = ::open, onGap = s.gap?.let { gap -> { open(gap.first) } }) }
    }
}

/** Barra de «N escogidos» (escoger varios informes): ✕, Compartir PDF, Mover y Papelera. */
@Composable
private fun SelectionBar(n: Int, onClose: () -> Unit, onShare: () -> Unit, onMove: () -> Unit, onTrash: () -> Unit) {
    @Composable fun Act(icon: @Composable () -> Unit, label: String, onClick: () -> Unit) =
        Column(Modifier.heightIn(min = 48.dp).widthIn(min = 56.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(24.dp)) { icon() }
            Text(label, fontSize = 11.sp, maxLines = 1)
        }
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().heightIn(min = BAR_H).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Salir de escoger") }
            Text(if (n == 1) "1 escogido" else "$n escogidos", Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1)
            Act({ Icon(Icons.Default.Share, null) }, "Compartir PDF", onShare)
            Act({ Icon(Icons.AutoMirrored.Filled.ArrowForward, null) }, "Mover", onMove)
            Act({ Icon(Icons.Default.Delete, null) }, "Papelera", onTrash)
        }
    }
}

/** «Mover a…»: la lista de los otros proyectos. */
@Composable
private fun MoveDialog(groups: List<GroupE>, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Mover a otro proyecto") },
        text = {
            if (groups.isEmpty()) Text("No hay otro proyecto. Crea uno en el Inicio.")
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                groups.sortedBy { it.name.lowercase() }.forEach { g ->
                    Text(g.name, Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onPick(g.id) }.padding(vertical = 12.dp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } })
}

/**
 * Pestaña «Informes»: chips por componente («Todos 48», «Obra 30»…), las filas dentro de una tarjeta (mantener una escoge varios) y,
 * sin informes, «Este proyecto no tiene informes» con su botón. Pide a la base solo los informes con su cuenta de fotos.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReportsTab(vm: MainVm, g: GroupE, rows: List<ReportRow>?, plans: Map<Long, Int>, uploaded: Map<Long, Boolean>,
                       selected: Set<Long>, onToggle: (Long) -> Unit, onNew: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf<ReportE?>(null) }
    var tag by rememberSaveable { mutableStateOf("") }
    if (rows == null) return
    if (rows.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("Este proyecto no tiene informes", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onNew, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary)) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Nuevo informe") }
        }
        return
    }
    val chips = remember(rows) { ProjectReports.chips(rows.map { it.r }) }
    val tagNow = if (chips.any { it.tag == tag }) tag else ""
    val list = remember(rows, tagNow) { rows.filter { tagNow.isEmpty() || tagNow in it.r.tagList() } }
    val selecting = selected.isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        if (chips.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            chips.forEach { c -> FilterChip(tagNow == c.tag, { tag = if (tagNow == c.tag) "" else c.tag }, { Text("${c.label} ${c.count}") }) }
        }
        // Debajo de la tarjeta queda sitio para el botón «Nuevo informe».
        Surface(Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = (if (selecting) 12.dp else 88.dp) + LocalBarOverlap.current), shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            LazyColumn {
                items(list, key = { it.r.id }) { (r, n) ->
                    ReportRowView(r, ProjectReports.line(r.createdAt, n, plans[r.id] ?: 0), ProjectReports.states(r, uploaded),
                        reportActions(vm, r, ctx, scope) { renaming = r },
                        onClick = { if (selecting) onToggle(r.id) else vm.go(Screen.Report(r.id)) }, onLongClick = { onToggle(r.id) },
                        on = r.id in selected, selecting = selecting)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
    renaming?.let { r -> PromptDialog("Renombrar informe", "Título", r.title, max = Limits.REPORT_TITLE, onOk = { vm.renameReport(r, it); renaming = null }, onCancel = { renaming = null }) }
}

/** Lo que dio buscar en el proyecto: textos y fotos de informes, y fotos de la cámara. */
private class Found(val items: List<ItemE>, val shots: List<ShotE>)

/**
 * Buscar en el proyecto: informes (por título), textos y fotos de informes (lleva al informe) y fotos de la cámara (lleva a la
 * pestaña «Fotos y videos»). Van en lugar de la pestaña mientras se busca.
 */
@Composable
private fun SearchResults(vm: MainVm, g: GroupE, q: String, rows: List<ReportRow>, onShots: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { Db.open(ctx).dao() }
    val found by produceState<Found?>(null, q, g.id) {
        delay(250)
        value = withContext(Dispatchers.IO) { runCatching { Found(dao.searchItems(likeArg(q), g.id, 50), dao.searchShots(likeArg(q), g.id, 30)) }.getOrDefault(Found(emptyList(), emptyList())) }
    }
    val reports = rows.map { it.r }
    val byId = reports.associateBy { it.id }
    val titled = ProjectReports.byTitle(reports, q)
    val f = found
    @Composable fun Head(t: String) = Text(t, Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    @Composable fun Line(title: String, sub: String, onClick: () -> Unit, lead: (@Composable () -> Unit)? = null) =
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (lead != null) { lead(); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (sub.isNotEmpty()) Text(sub, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (f == null && titled.isEmpty()) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (f != null && titled.isEmpty() && f.items.isEmpty() && f.shots.isEmpty())
            item { Text("No encontré nada con «${q.trim()}» en este proyecto.", Modifier.padding(16.dp)) }
        if (titled.isNotEmpty()) {
            item { Head("Informes") }
            items(titled, key = { "r" + it.id }) { r -> Line(r.title, Fmt.ago(r.createdAt), { vm.go(Screen.Report(r.id)) }) }
        }
        if (f != null && f.items.isNotEmpty()) {
            item { Head("En los informes") }
            items(f.items, key = { "i" + it.id }) { i ->
                val what = (if (i.type == "photo") "Foto" else "Texto") + (if (i.station.isNotBlank()) " · ${i.station}" else "")
                val text = i.title.ifBlank { i.body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() }.take(80).ifBlank { what }
                Line(text, what + " · " + (byId[i.reportId]?.title ?: "Informe"), { vm.go(Screen.Report(i.reportId)) },
                    lead = if (i.type == "photo" && i.photo.isNotEmpty()) ({ CoverThumb(i, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))) }) else null)
            }
        }
        if (f != null && f.shots.isNotEmpty()) {
            item { Head("Fotos de la cámara") }
            items(f.shots, key = { "s" + it.id }) { s ->
                Line(s.title.ifBlank { s.name }, listOf(Fmt.ago(s.takenAt), s.station).filter { it.isNotBlank() }.joinToString(" · "), onShots,
                    lead = { DcimThumb(s.uri, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))) })
            }
        }
    }
}

