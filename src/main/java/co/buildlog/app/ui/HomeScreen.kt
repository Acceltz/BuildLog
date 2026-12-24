package co.buildlog.app.ui

import co.buildlog.app.*
import co.buildlog.app.HomeRules.CloudKind
import co.buildlog.app.HomeRules.Order
import co.buildlog.app.photos.DcimThumb
import co.buildlog.app.photos.ShotE
import co.buildlog.app.sketch.SketchLinks
import co.buildlog.app.sketch.SketchStore
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Inicio (0.21): cada proyecto es una tarjeta (la primera completa, con portada, cifras y «Fotos por abscisa»; las demás compactas),
 * con filtros Activos/Archivados y orden, el aviso de subida y, mientras no estén los tres pasos, la primera vez. La barra de abajo la
 * pone MainActivity. Todo sale de consultas por proyecto; las cifras llegan después de la lista (gama baja).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(vm: MainVm) {
    val ctx = LocalContext.current
    val dao = remember { Db.open(ctx).dao() }
    val prefs = remember { ctx.getSharedPreferences("app", 0) }
    var q by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    // Saveable: si Android cierra la app con el dictado de la hoja encima, al volver la hoja sigue con lo escrito.
    var adding by rememberSaveable { mutableStateOf(false) }
    var sheetRun by rememberSaveable { mutableIntStateOf(0) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var order by remember { mutableStateOf(Order.parse(prefs.getString("homeOrder", null))) }
    fun setOrder(o: Order) { order = o; prefs.edit().putString("homeOrder", o.key).apply() }
    val dialogs = rememberProjectDialogs()
    val listState = rememberLazyListState()
    // «Obra» y «Gerencial» (0.32): las pestañas solo salen si «Gerencial» está prendida en Configuración.
    val officeView by Office.view.collectAsState()
    val office = remember(officeView.on) { Gerencial.on(ctx) } // también si la conexión termina estando aquí
    var onOffice by rememberSaveable { mutableStateOf(false) }
    val inOffice = office && onOffice
    val officeList = rememberLazyListState()
    // Los recorridos y la hoja de «Nuevo proyecto» son de «Obra».
    LaunchedEffect(Coach.tour, adding) { if (Coach.tour != null || adding) onOffice = false }

    val rows by remember { dao.projectRows() }.collectAsState(null)
    val reports = vm.reports.collectAsStateCompat()
    // Portadas y cifras empiezan después del primer cuadro: primero se pinta la lista (gama baja).
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withFrameNanos { }; late = true }
    val cover = if (late) rememberCoverData(vm) else NO_COVERS
    val numbers = if (late) rememberProjectNumbers() else null

    // Planos (cuántos y el último cambio), informes sin subir y si hay un informe con algo: se leen al volver a la pantalla y cuando cambia la base.
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    var plans by remember { mutableStateOf<Map<Long, Pair<Int, Long>>>(emptyMap()) }
    var unsent by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var hasFilled by remember { mutableStateOf<Boolean?>(null) }
    var hasPhotoDb by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(tick, rows) {
        if (tick == 0 || rows == null) return@LaunchedEffect // al abrir se calculaba tres veces: sin la lista, con ella y al quedar a la vista (0.33.2)
        val got = withContext(Dispatchers.IO) { runCatching {
            val gs = dao.allGroups()
            val byG = SketchStore.list(ctx).groupBy { SketchLinks.groupOf(it, gs) }
            val p = gs.associate { g -> g.id to ((byG[g.id]?.size ?: 0) to (byG[g.id]?.maxOf { it.updated } ?: 0L)) }
            // Nunca subidos o cambiados después de subirse (la huella de la sincronización, sin armar PDF).
            // «¿Hay foto?» y «¿hay informe con algo?» solo sirven a la primera vez: si ya se cumplió y se recordó, no se preguntan.
            val first = !prefs.getBoolean("firstStepsDone", false)
            listOf(p, Sync.pending(ctx, dao), first && dao.filledReports().isNotEmpty(), first && dao.anyPhoto())
        }.getOrNull() } ?: return@LaunchedEffect
        @Suppress("UNCHECKED_CAST") run { plans = got[0] as Map<Long, Pair<Int, Long>>; unsent = got[1] as Map<Long, Int> }
        hasFilled = got[2] as Boolean; hasPhotoDb = got[3] as Boolean
    }
    // Lo que no se pudo subir en la última sincronización (Dropbox lleno, código anulado, un archivo): no queda en silencio.
    // (El equipo se lee con el Keystore: fuera del hilo de la pantalla.)
    var team by remember { mutableStateOf(false) }
    var alert by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tick) {
        withContext(Dispatchers.IO) {
            val t = runCatching { TeamStore.load(ctx) != null }.getOrDefault(false)
            val a = runCatching { if (t && Sync.lastAlert(ctx)) Sync.lastMsg(ctx) else null }.getOrNull()
            team = t; alert = a
        }
    }
    val notice = remember(team, alert, unsent, tick) {
        HomeRules.uploadNotice(team, alert != null, alert.orEmpty(), unsent, Projects.links(ctx).keys)
    }

    val shownAll = remember(rows, plans) { rows.orEmpty().map { ProjectStats.Shown(it, maxOf(it.activity, plans[it.g.id]?.second ?: 0L)) } }
    val counts = HomeRules.counts(shownAll)
    val list = remember(shownAll, showArchived, order) { HomeRules.arrange(shownAll, showArchived, order) }
    val clouds = remember(shownAll, unsent, tick) {
        val mine = Projects.list(ctx); val all = Projects.all(ctx)
        shownAll.associate { s ->
            val f = Projects.projectOf(ctx, s.g.id)
            s.g.id to HomeRules.cloud(f, f != null && TeamRules.target(s.g.id, mapOf(s.g.id to f), mine) != null, f != null && f in all, unsent[s.g.id] ?: 0)
        }
    }

    // Primera vez: los pasos se marcan solos y, cumplidos los tres, no vuelve (se recuerda).
    var remembered by remember { mutableStateOf(prefs.getBoolean("firstStepsDone", false)) }
    val hasPhoto = hasPhotoDb == true || cover.firstShots.isNotEmpty() || cover.firstItems.isNotEmpty() || cover.shots.isNotEmpty()
    val done = HomeRules.stepsDone(shownAll.size, hasPhoto, hasFilled == true)
    LaunchedEffect(done, rows) {
        if (rows != null && hasFilled != null && hasPhotoDb != null && HomeRules.stepsAllDone(done) && !remembered) { prefs.edit().putBoolean("firstStepsDone", true).apply(); remembered = true }
    }
    val showSteps = !remembered && rows != null && hasFilled != null && hasPhotoDb != null && HomeRules.showFirstSteps(done, remembered)

    // Avisos de la barra de abajo.
    LaunchedEffect(BarEvents.newProject) { if (BarEvents.newProject) { adding = true; BarEvents.newProject = false } }
    LaunchedEffect(BarEvents.office) { if (BarEvents.office) { searching = false; q = ""; onOffice = true; BarEvents.office = false } }
    // Se apaga después de subir: apagarlo antes reiniciaba este efecto y cortaba la subida (0.21.0, emulador E9).
    LaunchedEffect(BarEvents.homeTop) {
        if (BarEvents.homeTop) { searching = false; q = ""; try { (if (inOffice) officeList else listState).animateScrollToItem(0) } finally { BarEvents.homeTop = false } }
    }
    // Con la búsqueda abierta, Atrás la cierra (como en el proyecto y en Configuración).
    BackHandler(searching) { searching = false; q = "" }

    fun open(g: GroupE, tab: Int = 0) { BarEvents.projectTab = tab; vm.go(Screen.Group(g.id)) }
    // «Fijar arriba» pasa el orden a «Fijados primero» para que se vea.
    fun actions(g: GroupE) = dialogs.actions(vm, g, pin = true, link = false).map { (t, f) -> if (t == "Fijar arriba") t to { f(); setOrder(Order.PINNED) } else t to f }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("BuildLog", color = MaterialTheme.colorScheme.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1) }, actions = {
                if (!inOffice) IconButton(onClick = { searching = !searching; if (!searching) q = "" }) { Icon(Icons.Default.Search, "Buscar") }
                IconButton(onClick = { vm.go(Screen.Settings) }, Modifier.coach("home_settings")) { Icon(Icons.Default.Settings, "Configuración") }
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }, Modifier.coach("home_menu")) { Icon(Icons.Default.MoreVert, "Más") }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable fun item(t: String, color: Color = Color.Unspecified, f: () -> Unit) =
                            DropdownMenuItem(text = { Text(t, color = color) }, onClick = { menu = false; f() })
                        item("Mis exportaciones (PDF, DXF)") { vm.go(Screen.Exports) }
                        item("Plantillas de informes y textos") { vm.go(Screen.Templates) }
                        item("Papelera (30 días)", MaterialTheme.colorScheme.error) { vm.go(Screen.Trash) }
                        HorizontalDivider()
                        item("Equipo Dropbox y subidas") { vm.go(Screen.Team) }
                        item("Copia de seguridad") { vm.go(Screen.SettingsPart(SettingsPage.DATA)) }
                        HorizontalDivider()
                        item("Tutorial de 1 minuto") { vm.go(Screen.Help) }
                        item("Reportar un problema") { vm.go(Screen.Support) }
                    }
                }
            })
        },
        floatingActionButton = {
            if (!inOffice) ExtendedFloatingActionButton(onClick = { adding = true }, modifier = Modifier.padding(bottom = LocalBarOverlap.current).coach("home_new_group"),
                containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary,
                icon = { Icon(Icons.Default.Add, "Nuevo proyecto") }, text = { Text("Nuevo proyecto", fontWeight = FontWeight.Bold) })
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (office && !searching) TabRow(if (inOffice) 1 else 0) {
                Tab(!inOffice, { onOffice = false }, text = { Text("Obra") })
                Tab(inOffice, { onOffice = true }, text = { Text("Gerencial") })
            }
            if (searching) SearchField(q) { q = it }
            if (inOffice) GerencialList(vm, officeList)
            else if (searching && q.isNotBlank()) SearchResults(vm, q, rows.orEmpty().map { it.g }, reports)
            else LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                notice?.let { n -> item(key = "notice") { NoticeBar(n) { vm.go(Screen.Team) } } }
                if (showSteps) item(key = "steps") {
                    FirstSteps(done, team, onNewProject = { adding = true }, onTeamCode = { vm.teamMode = "join"; vm.go(Screen.Team) }, onTutorial = { vm.go(Screen.Help) })
                }
                if (rows != null && shownAll.isNotEmpty()) item(key = "filters") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val sel = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary)
                        FilterChip(!showArchived, { showArchived = false }, { Text("Activos ${counts.first}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }, colors = sel)
                        FilterChip(showArchived, { showArchived = true }, { Text("Archivados ${counts.second}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }, colors = sel)
                        Spacer(Modifier.weight(1f))
                        var om by remember { mutableStateOf(false) }
                        Box {
                            TextButton(onClick = { om = true }, Modifier.heightIn(min = 48.dp)) { Text("⇅ ${order.label}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                            DropdownMenu(om, { om = false }) {
                                Order.entries.forEach { o -> DropdownMenuItem(text = { Text(o.label, fontWeight = if (o == order) FontWeight.Bold else FontWeight.Normal) },
                                    onClick = { om = false; setOrder(o) }) }
                            }
                        }
                    }
                }
                if (rows != null && shownAll.isEmpty() && !showSteps) item(key = "empty") {
                    Text("Aún no hay proyectos. Crea uno por obra con «Nuevo proyecto».", Modifier.padding(4.dp))
                }
                if (rows != null && shownAll.isNotEmpty() && list.isEmpty()) item(key = "none") {
                    Text(if (showArchived) "No hay proyectos archivados." else "No hay proyectos activos.", Modifier.padding(4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(list.size, key = { "g" + list[it].g.id }) { k ->
                    val s = list[k]
                    val g = s.g
                    val info = remember(g) { g.projectInfo() }
                    val cloud = clouds[g.id] ?: HomeRules.Cloud(CloudKind.NONE, "")
                    val menuActions = remember(g, order) { actions(g) }
                    if (k == 0) FullCard(vm, s, info, cover, numbers, plans[g.id]?.first ?: 0, cloud, menuActions, onOpen = { open(g) }, onTab = { open(g, it) })
                    else CompactCard(s, info, cover, numbers?.findings?.get(g.id) ?: 0, plans[g.id]?.first ?: 0, unsent[g.id] ?: 0, cloud, menuActions) { open(g) }
                }
            }
        }
    }
    // Cada vez que se abre, la hoja empieza en blanco: «Crear» lleva al proyecto y el Inicio se guarda con la hoja todavía abierta,
    // así que sin la llave nueva lo escrito volvía la próxima vez (0.21.0, emulador C3). Lo escrito sí se guarda mientras está abierta.
    if (adding) key(sheetRun) { NewProjectSheet(vm) { adding = false; sheetRun++ } }
    dialogs.Show(vm)
}

// ---------- aviso de subida ----------

@Composable
private fun toneColors(t: Tone): Pair<Color, Color> = StatusColors.of(t, MaterialTheme.colorScheme.surface.luminance() < 0.5f)

@Composable
private fun NoticeBar(n: HomeRules.Notice, onClick: () -> Unit) {
    val (fg, bg) = toneColors(if (n.red) Tone.RED else Tone.AMBER)
    Surface(color = bg, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (n.red) Icons.Default.Warning else Icons.Default.Info, null, Modifier.size(20.dp), tint = fg)
            Text(n.text, Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------- tarjetas ----------

private val CardShape = RoundedCornerShape(16.dp)

@Composable
private fun cloudColor(k: CloudKind): Color = when (k) {
    CloudKind.OK -> toneColors(Tone.GREEN).first
    CloudKind.PENDING -> toneColors(Tone.AMBER).first
    CloudKind.WARN -> toneColors(Tone.RED).first
    CloudKind.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** El ⋮ redondo de una tarjeta, con el menú de [actions] (el mismo de mantener apretada la tarjeta, que lo abre con [open]). */
@Composable
private fun CardMenu(name: String, actions: List<Pair<String, () -> Unit>>, open: Boolean, onOpen: (Boolean) -> Unit, round: Boolean) {
    Box {
        val btn: @Composable () -> Unit = { IconButton(onClick = { onOpen(true) }) { Icon(Icons.Default.MoreVert, "Opciones de $name") } }
        if (round) Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), modifier = Modifier.padding(8.dp)) { btn() } else btn()
        DropdownMenu(open, { onOpen(false) }) {
            actions.forEach { (t, f) -> DropdownMenuItem(text = { Text(t) }, onClick = { onOpen(false); f() }) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun FullCard(vm: MainVm, s: ProjectStats.Shown, info: ProjectInfo, cover: CoverData, numbers: ProjectNumbers?, plans: Int, cloud: HomeRules.Cloud,
                     actions: List<Pair<String, () -> Unit>>, onOpen: () -> Unit, onTab: (Int) -> Unit) {
    val g = s.g
    val scheme = MaterialTheme.colorScheme
    var menu by remember(g.id) { mutableStateOf(false) }
    // «Fotos por abscisa»: se arma solo cuando cambian las cifras o el tramo del proyecto, no en cada pintada.
    val strip = remember(numbers, g.info) { numbers?.strip(g) }
    Surface(shape = CardShape, color = scheme.surfaceContainerLowest, border = BorderStroke(1.dp, scheme.outlineVariant)) {
        Column {
            Box(Modifier.fillMaxWidth().height(140.dp).combinedClickable(onClick = onOpen, onLongClick = { menu = true })) {
                ProjectCover(g, cover, Modifier.fillMaxSize())
                val comp = HomeRules.componentName(info)
                if (comp.isNotEmpty()) Surface(shape = RoundedCornerShape(50), color = scheme.surface.copy(alpha = 0.92f), modifier = Modifier.align(Alignment.TopStart).padding(12.dp)) {
                    Text(comp, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
                Box(Modifier.align(Alignment.TopEnd)) { CardMenu(g.name, actions, menu, { menu = it }, round = true) }
                val act = HomeRules.shortActivity(s.last)
                if (act.isNotEmpty()) Text(act, Modifier.align(Alignment.BottomEnd).padding(10.dp).background(scheme.scrim.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(g.name, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (info.pinned) StatusTag("Fijado", Tone.BLUE)
                }
                val route = HomeRules.routeLine(info)
                if (route.isNotEmpty() || cloud.kind != CloudKind.NONE) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (route.isNotEmpty()) Text(route, fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
                    if (route.isNotEmpty() && cloud.kind != CloudKind.NONE) Text("·", fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
                    if (cloud.kind != CloudKind.NONE) Text(cloud.text, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = cloudColor(cloud.kind))
                }
                val row = s.row
                val photos = if (co.buildlog.app.photos.DcimStore.available) maxOf(row.photos, row.reportPhotos) else row.reportPhotos
                // Las cifras de hallazgos llegan después de la lista: hasta entonces, cero.
                FiguresRow(numbers?.figures(row, plans) ?: ProjectStats.Figures(row.reports, photos, 0, plans), onTab)
                strip?.let { st ->
                    StationStrip(st, onTap = { at -> vm.openMapAt(g.id, ProjectStats.near(numbers?.stations?.get(g.id).orEmpty(), at)) })
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun CompactCard(s: ProjectStats.Shown, info: ProjectInfo, cover: CoverData, findings: Int, plans: Int, unsent: Int, cloud: HomeRules.Cloud,
                        actions: List<Pair<String, () -> Unit>>, onOpen: () -> Unit) {
    val g = s.g
    val scheme = MaterialTheme.colorScheme
    var menu by remember(g.id) { mutableStateOf(false) }
    Surface(shape = CardShape, color = scheme.surfaceContainerLowest, border = BorderStroke(1.dp, scheme.outlineVariant)) {
        Row(Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = { menu = true }).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ProjectCover(g, cover, Modifier.size(88.dp).clip(RoundedCornerShape(12.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(g.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = HomeRules.subline(info, HomeRules.shortActivity(s.last))
                if (sub.isNotEmpty()) Text(sub, fontSize = 11.5.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (info.pinned) StatusTag("Fijado", Tone.BLUE)
                    HomeRules.compactTags(s.row.reports, findings, plans, if (cloud.kind == CloudKind.WARN) 0 else unsent, cloud.kind != CloudKind.NONE && cloud.kind != CloudKind.WARN)
                        .forEach { StatusTag(it.text, it.tone) }
                    if (cloud.kind == CloudKind.WARN) Text(cloud.text, fontSize = 11.sp, color = cloudColor(cloud.kind))
                }
            }
            CardMenu(g.name, actions, menu, { menu = it }, round = false)
        }
    }
}

// ---------- buscar en todo ----------

/** Las fotos (de informes y de la cámara) que dicen lo buscado, leídas aparte y con una pausa corta al escribir. */
private class Hits(val items: List<ItemE>, val shots: List<ShotE>, val loading: Boolean = false)

@Composable
private fun SearchResults(vm: MainVm, q: String, groups: List<GroupE>, reports: List<ReportE>) {
    val ctx = LocalContext.current
    val dao = remember { Db.open(ctx).dao() }
    var hits by remember { mutableStateOf(Hits(emptyList(), emptyList())) }
    LaunchedEffect(q) {
        hits = Hits(emptyList(), emptyList(), true)
        delay(250)
        hits = withContext(Dispatchers.IO) {
            runCatching { val like = likeArg(q); Hits(dao.searchItems(like, 0, 200).let { l -> l.filter { it.type == "photo" }.take(30) + l.filter { it.type != "photo" }.take(30) }, dao.searchShots(like, 0, 30)) }.getOrDefault(Hits(emptyList(), emptyList()))
        }
    }
    val found = remember(q, groups, reports, hits) { HomeRules.search(q, groups, reports, hits.items.map { it.reportId }.toSet()) }
    val names = remember(groups) { groups.associate { it.id to it.name } }
    val reportById = remember(reports) { reports.associateBy { it.id } }
    val photoItems = hits.items.filter { it.type == "photo" }
    val empty = !hits.loading && found.projects.isEmpty() && found.reports.isEmpty() && photoItems.isEmpty() && hits.shots.isEmpty()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        if (empty) item { Text("No hay resultados para «$q».", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (found.projects.isNotEmpty()) item { SearchHeader("Proyectos") }
        items(found.projects, key = { "p" + it.id }) { g ->
            ResultRow(g.name, HomeRules.subline(g.projectInfo(), "").ifEmpty { "Proyecto" }, { Glyph("folder", Modifier.size(28.dp), MaterialTheme.colorScheme.primary) }) {
                BarEvents.projectTab = 0; vm.go(Screen.Group(g.id))
            }
        }
        if (found.reports.isNotEmpty()) item { SearchHeader("Informes") }
        items(found.reports, key = { "r" + it.id }) { r ->
            ResultRow(r.title, listOf(names[r.groupId].orEmpty(), HomeRules.shortActivity(r.createdAt)).filter { it.isNotEmpty() }.joinToString(" · "),
                { Glyph("report", Modifier.size(28.dp), MaterialTheme.colorScheme.primary) }) { vm.go(Screen.Report(r.id)) }
        }
        if (photoItems.isNotEmpty() || hits.shots.isNotEmpty()) item { SearchHeader("Fotos") }
        items(photoItems, key = { "i" + it.id }) { i ->
            val r = reportById[i.reportId]
            ResultRow(i.title.ifEmpty { i.note }.ifEmpty { i.station }.ifEmpty { "Foto" },
                listOf(names[r?.groupId].orEmpty(), r?.title.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
                { CoverThumb(i, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))) }) { vm.go(Screen.Report(i.reportId)) }
        }
        items(hits.shots, key = { "s" + it.id }) { s ->
            ResultRow(s.title.ifEmpty { s.note }.ifEmpty { s.station }.ifEmpty { "Foto" },
                listOf(names[s.groupId].orEmpty(), HomeRules.shortActivity(s.takenAt)).filter { it.isNotEmpty() }.joinToString(" · "),
                { DcimThumb(s.uri, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))) }) {
                // Foto de la cámara: su proyecto en «Fotos y videos».
                val gid = s.groupId
                if (gid != null && gid in names) { BarEvents.projectTab = 1; vm.go(Screen.Group(gid)) } else vm.go(Screen.Photos)
            }
        }
    }
}

@Composable
private fun SearchHeader(t: String) = Text(t, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold,
    color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ResultRow(title: String, sub: String, lead: @Composable () -> Unit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { lead() }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
