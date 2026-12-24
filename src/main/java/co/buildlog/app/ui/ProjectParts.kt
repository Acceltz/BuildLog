package co.buildlog.app.ui

import co.buildlog.app.*
import co.buildlog.app.photos.DcimThumb
import co.buildlog.app.photos.ShotE
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * 0.21: piezas comunes del Inicio y del proyecto (tarjeta, portada, cifras, «Fotos por abscisa», etiquetas de estado y el ⋮ del
 * proyecto). Las usan HomeScreen y GroupScreen; no se copian.
 */

/** Etiqueta de estado (Abierto, Cerrado, Por subir, Subido, hallazgo…), con los colores de [StatusColors]. */
@Composable
fun StatusTag(text: String, tone: Tone, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val (fg, bg) = StatusColors.of(tone, dark)
    Text(text, modifier.background(bg, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp), color = fg,
        fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
}

/** Pestaña del proyecto de cada cifra (Informes 0, Fotos y videos 1, Planos 2, Hallazgos 3), en el orden de [ProjectStats.Figures.cells]. */
val FIGURE_TABS = listOf(0, 1, 3, 2)

/**
 * Las cuatro cifras del proyecto (informes, fotos, hallazgos abiertos en rojo y planos), cada una en su recuadro; tocar una abre esa
 * pestaña del proyecto ([onTab] recibe el número de la pestaña).
 */
@Composable
fun FiguresRow(f: ProjectStats.Figures, onTab: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        f.cells().forEachIndexed { k, (num, name) ->
            val red = k == 2 && f.findings > 0
            Column(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant).clickable { onTab(FIGURE_TABS[k]) }
                .semantics(mergeDescendants = true) {}.padding(horizontal = 8.dp, vertical = 6.dp)) {
                Text(num, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    color = if (red) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                Text(name, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * «Fotos por abscisa»: el tramo del proyecto en partes; azul las que tienen fotos, punto rojo los hallazgos abiertos. A la derecha,
 * el porcentaje (Inicio) o, con [onGap], el tramo sin fotos más largo como enlace (proyecto). Tocar la barra llama [onTap] con la
 * abscisa tocada (metros).
 */
@Composable
fun StationStrip(s: ProjectStats.Strip, onTap: (Double) -> Unit, modifier: Modifier = Modifier, onGap: (() -> Unit)? = null) {
    val on = MaterialTheme.colorScheme.primary
    val off = MaterialTheme.colorScheme.outlineVariant
    val red = MaterialTheme.colorScheme.error
    val ring = MaterialTheme.colorScheme.surfaceContainerLowest
    Column(modifier.fillMaxWidth()) {
        val gap = s.gapText()
        val link = onGap != null && gap.isNotEmpty()
        // El enlace y la barra se tocan en un área de 44 dp de alto (lo que se ve no cambia).
        Row(Modifier.fillMaxWidth().heightIn(min = if (link) 44.dp else 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Fotos por abscisa", Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            if (link) Text("$gap ›", Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = onGap!!)
                .padding(horizontal = 4.dp).wrapContentHeight(Alignment.CenterVertically), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = on, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            else Text("${s.percent} % del tramo", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val desc = "Fotos por abscisa: ${s.percent} % del tramo con fotos" + (if (s.red.isEmpty()) "" else ", ${s.red.size} hallazgos abiertos")
        Canvas(Modifier.fillMaxWidth().height(44.dp).semantics { contentDescription = desc }.pointerInput(s) {
            detectTapGestures { p -> onTap(s.from + (p.x / size.width).coerceIn(0f, 1f) * (s.to - s.from)) }
        }) {
            val n = s.bins.size
            if (n == 0) return@Canvas
            val h = 8.dp.toPx(); val y = (size.height - h) / 2; val gapPx = 2.dp.toPx()
            val w = size.width / n
            // Tramos seguidos del mismo color se dibujan juntos (se ven como en el diseño: barras con cortes).
            var i = 0
            while (i < n) {
                var j = i
                while (j + 1 < n && s.bins[j + 1] == s.bins[i]) j++
                drawRoundRect(if (s.bins[i]) on else off, Offset(i * w + gapPx / 2, y), Size((j - i + 1) * w - gapPx, h), CornerRadius(h / 2))
                i = j + 1
            }
            val r = 5.dp.toPx()
            s.red.forEach { f ->
                val c = Offset((f * size.width).coerceIn(r, size.width - r), size.height / 2)
                drawCircle(ring, r + 1.5.dp.toPx(), c); drawCircle(red, r, c)
            }
        }
    }
}

/** Lo que hace falta para las portadas de todos los proyectos: la primera foto de cada uno (DCIM/BuildLog y de sus informes). */
class CoverData(val firstShots: Map<Long, ShotE>, val firstItems: Map<Long, ItemE>, val shots: List<ShotE>)

/** Sin portadas todavía (el primer cuadro de una pantalla que las lee después). */
val NO_COVERS = CoverData(emptyMap(), emptyMap(), emptyList())

/** [CoverData] de una pantalla (se lee una vez y sigue a la base). */
@Composable
fun rememberCoverData(vm: MainVm): CoverData {
    val ctx = LocalContext.current
    val dao = remember { Db.open(ctx).dao() }
    val fs by remember { dao.firstShots() }.collectAsState(emptyList())
    val fi by remember { dao.firstPhotos() }.collectAsState(emptyList())
    val shots = vm.shots.collectAsStateCompat()
    return remember(fs, fi, shots) { CoverData(fs.associateBy { it.groupId ?: 0L }, fi.associate { it.groupId to it.item }, shots) }
}

/**
 * La portada del proyecto [g] ([ProjectStats.pickCover]): la escogida o la primera foto; sin foto, un fondo liso con el ícono de la
 * carpeta. En miniatura de 360 px (gama baja).
 */
@Composable
fun ProjectCover(g: GroupE, data: CoverData, modifier: Modifier) {
    val info = remember(g.info) { g.projectInfo() }
    val chosenShot = if (info.coverShot() > 0) data.shots.firstOrNull { it.id == info.coverShot() } else null
    val chosenItem = if (info.coverItem() > 0) rememberDb(info.coverItem()) { liveItem(info.coverItem()) } else null
    when (val c = ProjectStats.pickCover(info, chosenShot, chosenItem, data.firstShots[g.id], data.firstItems[g.id])) {
        is ProjectStats.Cover.Shot -> DcimThumb(c.shot.uri, modifier)
        is ProjectStats.Cover.Item -> CoverThumb(c.item, modifier)
        ProjectStats.Cover.None -> Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Glyph("folder", Modifier.size(40.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Cifras, hallazgos y abscisas de todos los proyectos, calculadas fuera del hilo de la pantalla (gama baja: la lista se pinta primero
 * y esto llega después). [plans]: cuántos planos tiene cada proyecto (los cuenta quien llama, de SketchStore).
 */
class ProjectNumbers(val findings: Map<Long, Int>, val openRows: List<ProjectStats.FindingRow>, val stations: Map<Long, List<ProjectStats.StationRow>>) {
    // Las abscisas en metros de cada proyecto (fotos y hallazgos abiertos), leídas una sola vez aquí, fuera del hilo de la pantalla:
    // `Geom.parseAbscisa` por cada foto es lo que pesa.
    private val photoMeters: Map<Long, List<Double>> = stations.mapValues { (_, rows) -> ProjectStats.meters(rows.map { it.station }) }
    private val findingMeters: Map<Long, List<Double>> =
        openRows.groupBy { it.groupId }.mapValues { (_, rows) -> ProjectStats.meters(rows.map { it.station }) }

    fun figures(row: ProjectStats.Row, plans: Int): ProjectStats.Figures {
        val photos = if (co.buildlog.app.photos.DcimStore.available) maxOf(row.photos, row.reportPhotos) else row.reportPhotos
        return ProjectStats.Figures(row.reports, photos, findings[row.g.id] ?: 0, plans)
    }
    /** «Fotos por abscisa» del proyecto [g]; nulo si no tiene abscisa inicial y final. Solo recorre metros ya calculados: úsala dentro de un `remember`. */
    fun strip(g: GroupE): ProjectStats.Strip? {
        val range = g.projectInfo().range() ?: return null
        return ProjectStats.strip(range, photoMeters[g.id].orEmpty(), findingMeters[g.id].orEmpty())
    }
}

@Composable
fun rememberProjectNumbers(): ProjectNumbers? {
    val ctx = LocalContext.current
    val dao = remember { Db.open(ctx).dao() }
    val f by remember { dao.findingRows() }.collectAsState(null)
    val s by remember { dao.stationRows() }.collectAsState(null)
    var out by remember { mutableStateOf<ProjectNumbers?>(null) }
    LaunchedEffect(f, s) {
        val fr = f ?: return@LaunchedEffect; val sr = s ?: return@LaunchedEffect
        out = withContext(Dispatchers.Default) {
            ProjectNumbers(ProjectStats.openFindings(fr), ProjectStats.openFindingRows(fr), sr.groupBy { it.groupId })
        }
    }
    return out
}

// ---------- el ⋮ del proyecto y sus ventanas ----------

/** Las ventanas que abre el ⋮ del proyecto (Datos, Portada, Renombrar, Vincular); se muestran con [Show]. */
@Stable
class ProjectDialogs {
    var info by mutableStateOf<GroupE?>(null)
    var cover by mutableStateOf<GroupE?>(null)
    var rename by mutableStateOf<GroupE?>(null)
    var link by mutableStateOf<GroupE?>(null)

    /**
     * Las opciones del ⋮ del proyecto [g], en el orden del diseño: Datos del proyecto, Cambiar portada, Renombrar, Fijar arriba (con
     * [pin], en el Inicio), Vincular carpeta de Dropbox (con [link], en el proyecto y solo con equipo), Archivar y Mover a la papelera
     * ([onTrash] después, p. ej. volver al Inicio).
     */
    fun actions(vm: MainVm, g: GroupE, pin: Boolean, link: Boolean, onTrash: () -> Unit = {}): List<Pair<String, () -> Unit>> {
        val i = g.projectInfo()
        return listOfNotNull(
            "Datos del proyecto" to { info = g },
            "Cambiar portada" to { cover = g },
            "Renombrar" to { rename = g },
            if (pin) (if (i.pinned) "Soltar de arriba" else "Fijar arriba") to { vm.setPinned(g, !i.pinned) } else null,
            if (link) "Vincular carpeta de Dropbox" to { this.link = g } else null,
            (if (g.archived) "Sacar de archivados" else "Archivar") to { vm.archiveGroup(g, !g.archived) },
            "Mover a la papelera" to { vm.trashGroup(g); onTrash() },
        )
    }

    @Composable
    fun Show(vm: MainVm) {
        val ctx = LocalContext.current
        info?.let { g -> ProjectInfoDialog(g.projectInfo(), onOk = { vm.saveProjectInfo(g, it); info = null }, onCancel = { info = null }) }
        cover?.let { g -> CoverPicker(vm, g, onPick = { vm.setProjectCover(g, it); cover = null }, onDismiss = { cover = null }) }
        rename?.let { g -> PromptDialog("Renombrar proyecto", "Nombre", g.name, max = Limits.FOLDER,
            onOk = { vm.renameGroup(g, it); rename = null }, onCancel = { rename = null }) }
        link?.let { g -> LinkDialog(Projects.projectOf(ctx, g.id), Projects.list(ctx),
            onPick = { vm.linkProject(g, it); link = null }, onDismiss = { link = null }) }
    }
}

@Composable
fun rememberProjectDialogs() = remember { ProjectDialogs() }

/** Un ⋮ con [actions] ([ProjectDialogs.actions]). */
@Composable
fun ActionsMenu(actions: List<Pair<String, () -> Unit>>, description: String = "Opciones del proyecto") {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, description) }
        DropdownMenu(open, { open = false }) {
            actions.forEach { (t, f) -> DropdownMenuItem(text = { Text(t) }, onClick = { open = false; f() }) }
        }
    }
}

/**
 * «Cambiar portada»: las fotos del proyecto (de DCIM/BuildLog y de sus informes) para escoger una, o «Automática» (la primera foto).
 * [onPick] recibe [ProjectInfo.shotCover], [ProjectInfo.itemCover] o "" (automática).
 */
@Composable
fun CoverPicker(vm: MainVm, g: GroupE, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { Db.open(ctx).dao() }
    val shots = vm.shots.collectAsStateCompat().filter { it.groupId == g.id && !it.name.endsWith(".mp4", true) }.sortedByDescending { it.takenAt }
    val items by produceState<List<ItemE>?>(null, g.id) {
        value = withContext(Dispatchers.IO) { dao.itemsOfGroup(g.id).filter { it.type == "photo" && it.photo.isNotEmpty() }.sortedByDescending { it.createdAt } }
    }
    val chosen = g.projectInfo().cover
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Cambiar portada") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).selectable(chosen.isEmpty(), role = Role.RadioButton) { onPick("") },
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(chosen.isEmpty(), null)
                    Text("Automática: la primera foto del proyecto", Modifier.padding(start = 8.dp))
                }
                if (items != null && shots.isEmpty() && items!!.isEmpty()) Text("Este proyecto aún no tiene fotos.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyVerticalGrid(GridCells.Adaptive(88.dp), Modifier.heightIn(max = 360.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(shots, key = { "s" + it.id }) { s ->
                        val key = ProjectInfo.shotCover(s.id)
                        DcimThumb(s.uri, Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).then(if (chosen == key)
                            Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)) else Modifier)
                            .clickable { onPick(key) }.semantics { contentDescription = "Foto ${Fmt.short(s.takenAt)}" })
                    }
                    items(items.orEmpty(), key = { "i" + it.id }) { i ->
                        val key = ProjectInfo.itemCover(i.id)
                        CoverThumb(i, Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).then(if (chosen == key)
                            Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)) else Modifier)
                            .clickable { onPick(key) }.semantics { contentDescription = "Foto de informe ${Fmt.short(i.createdAt)}" })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } })
}

/** «Vincular carpeta de Dropbox»: a qué carpeta del equipo sube el proyecto, o «Sin vincular» (no sube). */
@Composable
fun LinkDialog(current: String?, folders: List<String>, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Carpeta de Dropbox") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Los informes de este proyecto suben a la carpeta que escojas del Dropbox del equipo.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (folders.isEmpty()) Text("El equipo aún no tiene carpetas de proyecto. Las crea quien administra el equipo.",
                    Modifier.padding(top = 8.dp))
                (folders.map { it to it } + (null to "Sin vincular (no sube)")).forEach { (f, label) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).selectable(current == f, role = Role.RadioButton) { onPick(f) },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(current == f, null)
                        Text(label, Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } })
}

/** Chips del componente principal (Obra, SST, Ambiental, Social, Otro); tocar el escogido lo suelta. */
@Composable
fun ComponentChips(sel: String, onSel: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ProjectInfo.MAIN.forEach { (k, name) ->
            FilterChip(sel == k, { onSel(if (sel == k) "" else k) }, { Text(name) })
        }
    }
}

/** Abscisa inicial y final, lado a lado («K14+880»). */
@Composable
fun StationFields(from: String, to: String, onFrom: (String) -> Unit, onTo: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextBox(from, onFrom, "Abscisa inicial", ProjectInfo.STATION, Modifier.weight(1f), placeholder = "K14+880")
        TextBox(to, onTo, "Abscisa final", ProjectInfo.STATION, Modifier.weight(1f), placeholder = "K17+200")
    }
    if (ProjectInfo(from = from, to = to).stationsBad()) Text("Faltan las dos abscisas (como «K14+880») o la final va antes de la inicial.", fontSize = 11.5.sp,
        color = MaterialTheme.colorScheme.error)
}

/**
 * «Datos del proyecto»: componente principal, abscisas inicial y final (prenden «Fotos por abscisa») y los de la marquilla (entidad,
 * contrato, contratista, interventoría, municipio y sigla). Guarda con lo demás del proyecto (portada, fijado) tal como estaba.
 */
@Composable
fun ProjectInfoDialog(i: ProjectInfo, onOk: (ProjectInfo) -> Unit, onCancel: () -> Unit) {
    var component by rememberSaveable { mutableStateOf(i.component) }
    var from by rememberSaveable { mutableStateOf(i.from) }
    var to by rememberSaveable { mutableStateOf(i.to) }
    var entity by rememberSaveable { mutableStateOf(i.entity) }
    var contract by rememberSaveable { mutableStateOf(i.contract) }
    var contractor by rememberSaveable { mutableStateOf(i.contractor) }
    var supervisor by rememberSaveable { mutableStateOf(i.supervisor) }
    var town by rememberSaveable { mutableStateOf(i.town) }
    var code by rememberSaveable { mutableStateOf(i.code) }
    AlertDialog(onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text("Datos del proyecto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Componente principal", style = MaterialTheme.typography.labelLarge)
                ComponentChips(component) { component = it }
                StationFields(from, to, { from = it }, { to = it })
                Text("Van en la marquilla de los planos y en la ficha de cada informe. Se escriben una vez.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextBox(entity, { entity = it }, "Entidad o cliente", ProjectInfo.FIELD, placeholder = "IDU, INVIAS, alcaldía…")
                TextBox(contract, { contract = it }, "Contrato No.", ProjectInfo.FIELD)
                TextBox(contractor, { contractor = it }, "Contratista", ProjectInfo.FIELD)
                TextBox(supervisor, { supervisor = it }, "Interventoría", ProjectInfo.FIELD)
                TextBox(town, { town = it }, "Municipio", ProjectInfo.FIELD)
                TextBox(code, { code = it }, "Sigla del proyecto", ProjectInfo.CODE, placeholder = "AC9")
            }
        },
        confirmButton = {
            // Con las abscisas a medias o al revés no guarda: se perderían en silencio (el mensaje rojo dice qué falta).
            TextButton(enabled = !ProjectInfo(from = from, to = to).stationsBad(), onClick = {
                onOk(i.copy(entity = entity, contract = contract, contractor = contractor, supervisor = supervisor, town = town, code = code,
                    component = component, from = from, to = to).clean())
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/**
 * Avisos de la barra de abajo al Inicio (0.21). Los pone la barra y los apaga el Inicio cuando los atiende: [homeTop] = tocar
 * «Inicio» estando en el Inicio (sube al principio); [newProject] = «Nuevo proyecto» desde «¿Qué informe abro?» sin proyectos
 * (abre la hoja «Nuevo proyecto»); [projectTab] = la pestaña con que se abre el proyecto la próxima vez (una cifra de la tarjeta,
 * «Ver todos»); la pantalla del proyecto la toma una vez y la borra.
 */
object BarEvents {
    var homeTop by mutableStateOf(false)
    var newProject by mutableStateOf(false)
    var projectTab by mutableStateOf<Int?>(null)
    /** Abrir el Inicio en «Gerencial» (la notificación de un contrato en rojo). */
    var office by mutableStateOf(false)
}
