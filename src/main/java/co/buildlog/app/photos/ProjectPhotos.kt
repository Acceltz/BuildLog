package co.buildlog.app.photos

import co.buildlog.app.*
import co.buildlog.app.ui.collectAsStateCompat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.TimeZone

/**
 * Reglas de la pestaña «Fotos y videos» del proyecto, sin Android (se prueban en el PC): qué fotos están en un informe o son
 * hallazgo, los filtros con su número, los grupos por día y la duración de un video.
 */
object ProjectPhotoRules {
    enum class Filter { ALL, NO_REPORT, VIDEOS, FINDINGS }

    /** Fotos (por su dirección) que están en algún informe del proyecto y las que están en uno como hallazgo. */
    class Links(val inReport: Set<String>, val finding: Set<String>)

    /**
     * Qué fotos de [photos] están en un informe ([items]: las fotos de los informes del proyecto) y cuáles como hallazgo ([findings]:
     * lo marcado como hallazgo en esos informes). Una foto está en un elemento por su [ItemE.shotId] (desde la v13) o, en los de antes,
     * por [ShotE.itemId]; mismo criterio que [ReportShots.itemOf]. Las fotos hijas de un texto hallazgo ([ItemE.parentId]) también cuentan.
     */
    fun links(photos: List<DcimNames.Photo>, items: List<ItemE>, findings: List<ItemE>): Links {
        fun keys(l: List<ItemE>): Pair<Set<Long>, Set<Long>> {
            val ph = l.filter { it.type == "photo" }
            return ph.map { it.shotId }.filter { it != 0L }.toSet() to ph.filter { it.shotId == 0L }.map { it.id }.toSet()
        }
        val (inShots, inLegacy) = keys(items)
        // Hallazgo con foto = la foto marcada, o la foto hija de un texto marcado (la forma normal: «Es un hallazgo», «Foto y hallazgo»).
        val textFindings = findings.filter { it.type != "photo" }.map { it.id }.toSet()
        val (fShots, fLegacy) = keys(findings.filter { it.type == "photo" } + items.filter { it.type == "photo" && it.parentId in textFindings })
        fun has(p: DcimNames.Photo, shots: Set<Long>, legacy: Set<Long>) = p.shot?.let { s -> s.id in shots || (s.itemId != 0L && s.itemId in legacy) } == true
        return Links(photos.filter { has(it, inShots, inLegacy) }.map { it.uri }.toSet(), photos.filter { has(it, fShots, fLegacy) }.map { it.uri }.toSet())
    }

    /** Las de [photos] que pasan el filtro [f]; «Sin informe» no cuenta los videos (nunca entran a un informe: tienen su filtro). */
    fun apply(f: Filter, photos: List<DcimNames.Photo>, l: Links): List<DcimNames.Photo> = when (f) {
        Filter.ALL -> photos
        Filter.NO_REPORT -> photos.filter { !DcimNames.isVideo(it.name) && it.uri !in l.inReport }
        Filter.VIDEOS -> photos.filter { DcimNames.isVideo(it.name) }
        Filter.FINDINGS -> photos.filter { it.uri in l.finding }
    }

    fun counts(photos: List<DcimNames.Photo>, l: Links): Map<Filter, Int> = Filter.entries.associateWith { apply(it, photos, l).size }

    /** Un día de la lista: su título («Hoy · 14 dic»), su conteo («12 fotos · 1 video») y sus fotos, las más nuevas primero. */
    class Day(val key: Long, val title: String, val count: String, val photos: List<DcimNames.Photo>)

    /** Agrupa [photos] por día (en la zona [tz]), el más nuevo primero. */
    fun days(photos: List<DcimNames.Photo>, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): List<Day> {
        fun dayNo(t: Long) = Math.floorDiv(t + tz.getOffset(t), 86_400_000L)
        val today = dayNo(now)
        return photos.sortedByDescending { it.takenAt }.groupBy { dayNo(it.takenAt) }.map { (d, ps) ->
            val short = Fmt.dayShort(ps.first().takenAt, now, tz)
            val title = when (d) { today -> "Hoy · $short"; today - 1 -> "Ayer · $short"; else -> short }
            Day(d, title, countLabel(ps), ps)
        }
    }

    /** «12 fotos · 1 video», «31 fotos», «2 videos». */
    fun countLabel(ps: List<DcimNames.Photo>): String {
        val v = ps.count { DcimNames.isVideo(it.name) }
        val f = ps.size - v
        return listOfNotNull(
            f.takeIf { it > 0 }?.let { if (it == 1) "1 foto" else "$it fotos" },
            v.takeIf { it > 0 }?.let { if (it == 1) "1 video" else "$it videos" },
        ).joinToString(" · ")
    }

    /** «0:42», «1:05», «1:02:03»; nula si no se sabe (0 o menos). */
    fun duration(ms: Long): String? {
        if (ms <= 0) return null
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    /** Tocar el título de un día: si todo el día ya está escogido se suelta; si no, se escoge entero. */
    fun toggleDay(chosen: Set<String>, day: List<DcimNames.Photo>): Set<String> {
        val uris = day.map { it.uri }
        return if (uris.all { it in chosen }) chosen - uris.toSet() else chosen + uris
    }
}

/** Duración del video en milisegundos (lee solo el encabezado del archivo); nula si no se pudo. */
private fun videoMs(c: android.content.Context, uri: String): Long? = DurationCache.get(uri) ?: readVideoMs(c, uri)?.also { DurationCache.put(uri, it) }

/** Duraciones ya leídas (por dirección): la miniatura vuelve a verse al desplazarse y no se abre el archivo cada vez. */
private object DurationCache {
    private val m = android.util.LruCache<String, Long>(200)
    fun get(k: String): Long? = m.get(k)
    fun put(k: String, v: Long) { m.put(k, v) }
}

private fun readVideoMs(c: android.content.Context, uri: String): Long? = runCatching {
    val r = MediaMetadataRetriever()
    try { r.setDataSource(c, Uri.parse(uri)); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() } finally { r.release() }
}.getOrNull()

private fun Int.es() = java.text.NumberFormat.getIntegerInstance(Fmt.ES).format(this)

/**
 * Pestaña «Fotos y videos» del proyecto: lo de DCIM/BuildLog ligado al proyecto ([DcimNames.ofProject]: por id y, las de antes, por
 * el nombre de la carpeta), con filtros (Todas, Sin informe, Videos, Hallazgos) y por día, la más nueva primero. Tocar una foto la
 * abre en el visor; un video, en el reproductor. Mantener una foto (o tocar el título de un día) empieza a escoger: compartir,
 * mover a otro proyecto y borrar arriba, y abajo «Al informe abierto» y «Nuevo informe» (lo que hace «Fotos», con [PhotoActions]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProjectPhotos(vm: MainVm, g: GroupE, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    if (!DcimStore.available) {
        Text("Las fotos y videos del proyecto se guardan en DCIM/BuildLog, y eso necesita Android 10 o más. En este teléfono las fotos " +
            "están dentro de los informes.", modifier.padding(16.dp))
        return
    }
    val groups = vm.groups.collectAsStateCompat()
    val reports = vm.reports.collectAsStateCompat()
    var library by remember { mutableStateOf<List<DcimNames.Photo>?>(null) }
    var photos by remember { mutableStateOf<List<DcimNames.Photo>?>(null) }
    var failed by remember { mutableStateOf(false) }
    // Se vuelve a leer al volver a la pantalla (pudo cambiar algo en «Fotos» o con otra app) y al terminar de guardar las de la cámara.
    var trigger by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { trigger++; onPauseOrDispose { } }
    val saving by ShotQueue.pending.collectAsState()
    LaunchedEffect(saving) { if (saving == 0) trigger++ }
    LaunchedEffect(g.id, g.name) {
        snapshotFlow { trigger }.collectLatest {
            val l = PhotoLibrary.load(ctx)
            failed = l == null
            if (l != null) { library = l; photos = withContext(Dispatchers.Default) { DcimNames.ofProject(l, g.id, g.name).sortedByDescending { it.takenAt } } }
        }
    }
    // «En el informe» y «Hallazgo» de cada foto: solo los elementos de los informes de este proyecto (fuera del hilo principal).
    val liveReports = remember(reports, g.id) { reports.filter { it.groupId == g.id && it.deletedAt == 0L }.map { it.id }.toSet() }
    val links by produceState<ProjectPhotoRules.Links?>(null, photos, liveReports) {
        val ps = photos ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val dao = Db.open(ctx).dao()
                val all = dao.itemsOfGroup(g.id).filter { it.reportId in liveReports }
                ProjectPhotoRules.links(ps, all.filter { it.type == "photo" }, all.filter { it.status.isNotEmpty() })
            }.getOrNull()
        }
    }
    // «En el informe» del visor (solo los títulos de los informes de las fotos que se abren).
    var titles by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    LaunchedEffect(photos) {
        val ids = photos.orEmpty().mapNotNull { p -> p.shot?.itemId?.takeIf { it != 0L } }.distinct()
        titles = if (ids.isEmpty()) emptyMap() else withContext(Dispatchers.IO) {
            runCatching { ids.chunked(500).flatMap { Db.open(ctx).dao().reportTitles(it) }.associate { it.item to it.title } }.getOrDefault(emptyMap())
        }
    }
    fun reportOf(p: DcimNames.Photo) = p.shot?.itemId?.let { titles[it] }

    val all = photos
    var filterName by rememberSaveable { mutableStateOf(ProjectPhotoRules.Filter.ALL.name) }
    val filter = ProjectPhotoRules.Filter.valueOf(filterName)
    val noLinks = ProjectPhotoRules.Links(emptySet(), emptySet())
    val counts = remember(all, links) { ProjectPhotoRules.counts(all.orEmpty(), links ?: noLinks) }
    // Sin leer aún los informes, «Sin informe» y «Hallazgos» no se pueden saber: se muestran todas.
    val shown = remember(all, links, filter) {
        val l = links
        if (all == null) emptyList() else if (l == null && filter != ProjectPhotoRules.Filter.ALL && filter != ProjectPhotoRules.Filter.VIDEOS) all
        else ProjectPhotoRules.apply(filter, all, l ?: noLinks)
    }
    val days = remember(shown) { ProjectPhotoRules.days(shown) }

    // ---------- escoger ----------
    val sel = remember { mutableStateListOf<String>() }
    val chosen = all.orEmpty().filter { it.uri in sel }
    val picking = sel.isNotEmpty()
    BackHandler(picking) { sel.clear() }
    // Lo escogido que ya no está en la lista (se movió o se borró) se suelta.
    LaunchedEffect(all) { val now = all.orEmpty().map { it.uri }.toSet(); sel.removeAll { it !in now } }
    fun done(msg: String) { vm.message = msg; sel.clear(); trigger++ }
    val actions = rememberPhotoActions(vm) { done(it) }
    var moving by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<DcimNames.Photo?>(null) }
    val openReports = remember(reports, g.id) { reports.filter { it.groupId == g.id && !it.closed && it.deletedAt == 0L }.sortedByDescending { it.createdAt } }
    val forReport = chosen.filter { !DcimNames.isVideo(it.name) }
    fun toReport(r: ReportE) { val ps = chosen; vm.viewModelScope.launch { actions.attach(r, ps) } }
    fun newReport() { val ps = chosen; vm.viewModelScope.launch { actions.newReportWith(g.id, ps) } }

    Box(modifier) {
        Column(Modifier.fillMaxSize()) {
            if (picking) Surface(color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { sel.clear() }) { Icon(Icons.Default.Close, "Dejar de escoger") }
                    Text(if (sel.size == 1) "1 elegida" else "${sel.size} elegidas", Modifier.weight(1f), fontWeight = FontWeight.ExtraBold,
                        fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { actions.share(chosen) }) { Icon(Icons.Default.Share, "Compartir") }
                    TextButton(onClick = { moving = true }, Modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onPrimary)) { Text("Mover a…") }
                    IconButton(onClick = { actions.delete(chosen) }) { Icon(Icons.Default.Delete, "Borrar") }
                }
            }
            if (all == null && !failed || actions.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failed) Text("No se pudo leer DCIM/BuildLog. Vuelve a intentarlo en un momento.", Modifier.padding(16.dp))
            if (all != null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ProjectPhotoRules.Filter.ALL to "Todas", ProjectPhotoRules.Filter.NO_REPORT to "Sin informe",
                    ProjectPhotoRules.Filter.VIDEOS to "Videos", ProjectPhotoRules.Filter.FINDINGS to "Hallazgos").forEach { (f, name) ->
                    val n = if (links == null && (f == ProjectPhotoRules.Filter.NO_REPORT || f == ProjectPhotoRules.Filter.FINDINGS)) "" else " " + (counts[f] ?: 0).es()
                    FilterChip(filter == f, { filterName = f.name; sel.clear() }, { Text(name + n, maxLines = 1, fontWeight = FontWeight.Bold, fontSize = 12.sp) })
                }
            }
            if (all != null && all.isEmpty()) Text("Aún no hay fotos ni videos de este proyecto. Tómalos con el botón Foto de abajo " +
                "con este proyecto elegido, o desde un informe.", Modifier.padding(16.dp))
            else if (all != null && shown.isEmpty()) Text(when (filter) {
                ProjectPhotoRules.Filter.NO_REPORT -> "Todas las fotos de este proyecto ya están en un informe."
                ProjectPhotoRules.Filter.VIDEOS -> "Este proyecto no tiene videos."
                else -> "Este proyecto no tiene fotos en informes como hallazgo."
            }, Modifier.padding(16.dp))
            if (!PhotoLibrary.canReadAll(ctx) && all != null) Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Faltan las fotos de otras apps en DCIM/BuildLog.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({ vm.go(Screen.Photos) }) { Text("Permitir") }
            }
            // 104 dp: tres columnas en un teléfono; en una tableta caben más.
            LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(4.dp, 4.dp, 4.dp, if (picking) 96.dp else 88.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                days.forEach { day ->
                    item(span = { GridItemSpan(maxLineSpan) }, key = "d${day.key}") {
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClickLabel = "Escoger todo el día") {
                            val next = ProjectPhotoRules.toggleDay(sel.toSet(), day.photos)
                            sel.clear(); sel.addAll(next)
                        }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(day.title, Modifier.weight(1f), fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(day.count, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                    items(day.photos, key = { it.uri }) { p ->
                        val on = p.uri in sel
                        val video = DcimNames.isVideo(p.name)
                        Box(Modifier.aspectRatio(1f).combinedClickable(
                            onClick = { if (picking) { if (on) sel.remove(p.uri) else sel += p.uri } else if (video) playVideo(ctx, p.uri) else viewing = p },
                            onLongClick = { if (on) sel.remove(p.uri) else sel += p.uri })
                            .then(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier)) {
                            DcimThumb(p.uri, Modifier.fillMaxSize())
                            if (video) {
                                val ms by produceState<Long?>(null, p.uri) { value = withContext(Dispatchers.IO) { videoMs(ctx, p.uri) } }
                                val d = ms?.let { ProjectPhotoRules.duration(it) }
                                Row(Modifier.align(Alignment.TopStart).padding(4.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 4.dp, vertical = 1.dp).semantics { contentDescription = "Video" + (d?.let { " de $it" } ?: "") },
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.PlayArrow, null, Modifier.size(14.dp), tint = Color.White)
                                    if (d != null) Text(d, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            // Copia con marca al lado: «M» arriba a la derecha (con escoger, el círculo la cubre).
                            if (p.twin != null && !picking) Text("M", Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp), color = Color.White, style = MaterialTheme.typography.labelSmall)
                            p.shot?.station?.takeIf { it.isNotBlank() }?.let { st ->
                                Text(st, Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (picking) {
                                if (on) Icon(Icons.Default.Check, "Elegida", Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape).padding(3.dp), tint = MaterialTheme.colorScheme.onPrimary)
                                else Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).background(Color.Black.copy(alpha = 0.35f), CircleShape)
                                    .border(2.dp, Color.White, CircleShape).semantics { contentDescription = "No elegida" })
                            }
                        }
                    }
                }
            }
        }
        if (picking) Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), tonalElevation = 3.dp) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    when {
                        forReport.isEmpty() -> vm.message = "Los videos no van a los informes"
                        openReports.isEmpty() || openReports.size > 1 -> asking = true
                        else -> toReport(openReports[0])
                    }
                }, Modifier.weight(1f).heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary)) { Text("Al informe abierto (${forReport.size})", maxLines = 1, fontWeight = FontWeight.Bold) }
                OutlinedButton(onClick = { if (forReport.isEmpty()) vm.message = "Los videos no van a los informes" else newReport() },
                    Modifier.heightIn(min = 48.dp)) { Text("Nuevo informe", maxLines = 1, fontWeight = FontWeight.Bold) }
            }
        }
    }

    if (moving) {
        val projects = remember(groups, library) { DcimNames.projects(groups.map { it.name }, library.orEmpty().map { it.folder }.distinct()) }
        MoveDialog(projects, chosen.map { DcimNames.key(it.folder) }.toSet().takeIf { it.size == 1 } ?: emptySet(), onPick = { folder ->
            moving = false
            val label = projects.firstOrNull { DcimNames.key(it.folder) == DcimNames.key(folder) }?.label ?: folder
            actions.moveTo(chosen, folder, label)
        }, onCancel = { moving = false })
    }
    if (asking) AlertDialog(onDismissRequest = { asking = false },
        title = { Text(if (openReports.isEmpty()) "No hay un informe abierto" else "¿A qué informe van?") },
        text = {
            if (openReports.isEmpty()) Text("Este proyecto no tiene informes abiertos. Crea uno nuevo con estas fotos.")
            else Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                openReports.forEach { r ->
                    ListItem(headlineContent = { Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(Fmt.dayShort(r.createdAt)) }, modifier = Modifier.clickable { asking = false; toReport(r) })
                }
            }
        },
        confirmButton = { TextButton(onClick = { asking = false; newReport() }, Modifier.heightIn(min = 48.dp)) { Text("Nuevo informe") } },
        dismissButton = { TextButton(onClick = { asking = false }, Modifier.heightIn(min = 48.dp)) { Text("Cancelar") } })
    actions.Dialogs()
    viewing?.let { p ->
        val details by produceState(emptyList<Pair<String, String>>(), p) {
            value = photoDetails(PhotoLibrary.peek(ctx, p), g.name, reportOf(p), vm.settings)
        }
        // Al cerrar se vuelve a leer: desde el visor la foto pudo ir a un informe.
        LinkedPhotoViewer(vm, p, details, { viewing = null; trigger++ }, null)
    }
}
