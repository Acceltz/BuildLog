package co.buildlog.app.sketch

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import co.buildlog.app.Components
import co.buildlog.app.Db
import co.buildlog.app.TableData
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.PlanStore
import co.buildlog.app.sketch.landxml.*
import co.buildlog.app.ui.TextBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Por dónde se abre «Objetos del diseño»: la lista, un eje ([axis]) el volumen de un área medida ([area]) o un punto medido para comparar ([point]), en el sistema del esquema. */
class DesignStart(val axis: Int? = null, val area: List<P>? = null, val point: P? = null)

/** Lo que va al informe ([what]: cómo se nombra al preguntar a cuál): textos y tablas, y si la hay la imagen con su título y su nota. */
class DesignReport(val parts: List<Components.Part>, val image: Bitmap? = null, val title: String = "", val note: String = "", val what: String = "el volumen")

private sealed class At {
    object List : At()
    class Axis(val i: Int) : At()
    /** [made]: la superficie armada con puntos medidos con que se empieza. */
    class Volume(val made: String? = null) : At()
    object Changes : At()
    object Built : At()
}

/**
 * «Objetos del diseño» (0.28.0), a pantalla completa y encima del editor: lo que trae el LandXML, el perfil y las secciones de cada
 * eje, los volúmenes, lo construido contra el diseño (0.30.0) y, desde la 0.29.0, los cambios al diseño (en el esquema: el archivo no se toca). [onSee]: «Ver en el plano» (caja en coordenadas del
 * archivo); [onReport]: llevar algo al informe y decir cómo quedó.
 */
@Composable
fun DesignDialog(ed: Ed, d: DxfDrawing, start: DesignStart, fresh: () -> Boolean, onSee: (Box) -> Unit, onReport: (DesignReport, (String) -> Unit) -> Unit, onClose: () -> Unit) {
    val data = d.land ?: return
    var first by remember(start) { mutableStateOf(when { start.axis != null -> At.Axis(start.axis); start.area != null -> At.Volume(); start.point != null -> At.Built; else -> At.List }) }
    var at by remember { mutableStateOf<At>(first) }
    val back = { if (at === first || at === At.List) onClose() else at = At.List }
    val roles = ed.sk.base?.roles.orEmpty()
    var level by remember { mutableStateOf<Int?>(null) }
    /** Por qué no cupo lo que se iba a agregar. */
    var full by remember { mutableStateOf<String?>(null) }
    /** Armar una superficie nueva (con los puntos de ese grupo) o rehacer una. */
    var make by remember { mutableStateOf<Pair<LandEdit.Surf?, String?>?>(null) }
    // Emitido al abrir esta ventana, y en borrador con lo que se cambió en ella.
    val rev = remember { ed.sk.issued?.takeIf { !PlanIssue.isDraft(ed.sk) }?.rev }
    val draft = remember(ed.sk.base?.edits, ed.sk.els, ed.sk.issued) { rev != null && PlanIssue.isDraft(ed.sk) }
    fun add(l: List<LandEdit>) { val n = l.fold(ed.sk.base?.edits.orEmpty()) { a, e -> LandEdits.add(a, e) }
        full = if (n.size > LandEdits.MAX) "Este plano ya tiene ${LandEdits.MAX} cambios. Quita alguno en «Cambios»." else if (n.count { it is LandEdit.Surf } > Made.MAX) "Este plano ya tiene ${Made.MAX} superficies armadas con puntos medidos. Quita alguna." else { ed.planEdits(n); null } }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                val here = at
                Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
                    Text(when (here) { At.List -> "Objetos del diseño"; is At.Volume -> "Volumen entre superficies"; At.Changes -> "Cambios"; At.Built -> "Lo construido"; is At.Axis -> data.alignments[here.i].name.ifBlank { "Eje" } },
                        Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (draft) Text("El plano queda en borrador de la Rev ${rev!! + 1} hasta que lo emitas.", Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                when (here) {
                    At.Changes -> ChangesScreen(ed, data)
                    At.Built -> BuiltScreen(ed, data, roles, start.point.takeIf { at === first }, onSee, { make = null to it }, onReport)
                    At.List -> ObjectList(ed.sk, data, roles, ed.sk.base?.edits.orEmpty(), onChanges = { at = At.Changes }, onBuilt = { at = At.Built }, onLevel = { if (fresh()) level = it }, onAxis = { at = At.Axis(it) },
                        onVolume = { at = At.Volume(it) }, onMake = { if (fresh()) make = it to null }, onDrop = { e -> ed.sk.base?.let { b -> ed.planEdits(b.edits.filter { it != e }) } }, onSee = onSee) { name, r ->
                        ed.sk.base?.let { b -> ed.planLook(b.copy(roles = if (r == null) b.roles - name else b.roles + (name to r))) }
                    }
                    is At.Axis -> AxisScreen(data, here.i, roles, fresh, { e -> add(listOf(e)) }, onReport)
                    is At.Volume -> key(data) { VolumeScreen(ed, d, data, roles, start.area, here.made, onReport) } // con las superficies de ahora
                }
            }
        }
        level?.let { i -> LandEditDialog(data, LandTarget.Surf(i), onSave = { level = null; add(it) }) { level = null } }
        make?.let { (old, group) -> MadeBox(ed, data, old, group, onSave = { e -> make = null; add(listOf(e)); first = At.List; at = At.List }) { make = null } }
        full?.let { t -> AlertDialog(onDismissRequest = { full = null }, title = { Text("No caben más") }, text = { Text(t) },
            confirmButton = { TextButton({ full = null }) { Text("Entendido") } }) }
    }
}

// ---------- la lista ----------

@Composable
private fun ObjectList(sk: Sketch, data: LandData, roles: Map<String, SurfRole>, edits: List<LandEdit>, onChanges: () -> Unit, onBuilt: () -> Unit, onLevel: (Int) -> Unit, onAxis: (Int) -> Unit, onVolume: (String?) -> Unit, onMake: (LandEdit.Surf?) -> Unit, onDrop: (LandEdit.Surf) -> Unit, onSee: (Box) -> Unit, onRole: (String, SurfRole?) -> Unit) {
    val made by produceState<Pair<LandData, Triple<List<LandObjects.Item>, List<LandObjects.Item>, List<LandObjects.Group>>>?>(null, data) {
        value = data to withContext(Dispatchers.Default) { Triple(data.alignments.map { LandObjects.axis(it) }, data.surfaces.map { LandObjects.surface(it) }, LandObjects.others(data)) }
    }
    val list = rememberLazyListState()
    // Con el plano de ahora: al quitar una superficie, la lista de antes tenía una de más y la app se cerraba.
    val (axes, surfaces, others) = made?.takeIf { it.first === data }?.second ?: return Busy("Leyendo los objetos…")
    val mine = remember(edits) { edits.filterIsInstance<LandEdit.Surf>() }
    val old = remember(mine, sk.els, sk.base?.fit) { mine.filter { madeIsOld(sk, it) }.map { it.name }.toSet() }
    val measured = remember(sk.els) { Built.of(sk).size }
    var drop by remember { mutableStateOf<LandEdit.Surf?>(null) }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            if (edits.isEmpty()) Small("Para cambiar un pozo, un tubo, un punto o la cota de una superficie, tócalo en el plano en «solo ver» (si estás editando: ⋮ › «Volver a solo ver»). La rasante, en «Perfil y secciones».")
            else FilledTonalButton(onChanges, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Cambios (${edits.size}): ver y enviar a Civil 3D") }
        }
        item { FilledTonalButton(onBuilt, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Comparar lo construido con el diseño") } }
        if (axes.isNotEmpty()) item { Head("Ejes") }
        items(axes.size) { i ->
            ObjectCard(axes[i], onSee, edits.any { it is LandEdit.Grade && it.axis == data.alignments[i].name }) { FilledTonalButton({ onAxis(i) }, Modifier.heightIn(min = 48.dp)) { Text("Perfil y secciones") } }
        }
        if (surfaces.isNotEmpty()) item { Head("Superficies") }
        items(surfaces.size) { i ->
            val name = remember(data) { LandLayers.surface(data, i) }
            val role = LandQuery.role(data, i, roles)
            val own = mine.firstOrNull { data.surfaces[i].made && it.name == data.surfaces[i].name }
            ObjectCard(surfaces[i], onSee, own == null && !LandEdits.Shift(edits, data.surfaces[i].name).isEmpty,
                if (own == null) null else "Armada con ${LandObjects.count(own.pts.size)} puntos medidos" + if (own.name in old) ". Los puntos cambiaron después: rehazla para que los tenga en cuenta." else "") {
                if (own != null) {
                    if (data.surfaces[i].nTri > 0) FilledTonalButton({ onVolume(own.name) }, Modifier.heightIn(min = 48.dp)) { Text("Volumen") }
                    TextButton({ onMake(own) }, Modifier.heightIn(min = 48.dp)) { Text("Rehacer") }
                    TextButton({ drop = own }, Modifier.heightIn(min = 48.dp)) { Text("Quitar") }
                }
                for (r in listOf(SurfRole.GROUND, SurfRole.DESIGN))
                    FilterChip(role == r, { onRole(name, if (roles[name] == r) null else r) }, { Text(r.label) }, Modifier.heightIn(min = 48.dp))
                if (data.surfaces[i].nTri > 0 && LandEdits.oneSurface(data, i)) TextButton({ onLevel(i) }, Modifier.heightIn(min = 48.dp)) { Text("Cambiar cotas") }
            }
        }
        if (measured >= 3 && mine.size < Made.MAX) item { OutlinedButton({ onMake(null) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Armar una superficie con puntos medidos") } }
        if (data.surfaces.any { it.nTri > 0 }) item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button({ onVolume(null) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Calcular volumen entre superficies") }
                Small("Revisa arriba cuál es el terreno y cuál el diseño: con eso se calculan el corte y el relleno.")
            }
        }
        if (data.volumes.isNotEmpty()) {
            item { Head("Volúmenes que trae el archivo") }
            items(data.volumes) { v ->
                ObjectCard(LandObjects.Item(v.name, listOf("De" to v.base, "A" to v.compare, "Corte" to LandObjects.m3(v.cut), "Relleno" to LandObjects.m3(v.fill)), null), onSee) {}
            }
            item { Small("Calculados en Civil 3D, tal como vienen en el archivo" + if (!LandEdits.touched(edits)) "." else ": de antes de los cambios hechos aquí.") }
        }
        for (g in others) {
            item { Head(g.title) }
            items(g.items) { ObjectCard(it, onSee) {} }
            if (g.more > 0) item { Small("…y ${g.more} más.") }
        }
        if (data.notShown.isNotEmpty() || data.warnings.isNotEmpty()) {
            item { Head("Avisos al leer el plano") }
            items(data.notShown.entries.toList()) { Small("• No se muestra: ${it.key} (${it.value})") }
            items(data.warnings) { Small("• $it") }
        }
    }
    drop?.let { e -> AlertDialog(onDismissRequest = { drop = null }, title = { Text("¿Quitar la superficie?") }, text = { Text("Se quita «${e.name}» del plano. Los puntos medidos se quedan. Con «Deshacer», en el editor, vuelve.") },
        confirmButton = { TextButton({ drop = null; onDrop(e) }) { Text("Quitar") } }, dismissButton = { TextButton({ drop = null }) { Text("Cancelar") } }) }
}

@Composable
private fun ObjectCard(o: LandObjects.Item, onSee: (Box) -> Unit, changed: Boolean = false, note: String? = null, actions: @Composable RowScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(o.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (changed) Text("Modificado en BuildLog", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
            note?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary) }
            for ((k, v) in o.rows) InfoRow(k, v)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                actions()
                o.box?.let { b -> TextButton({ onSee(b) }, Modifier.heightIn(min = 48.dp)) { Text("Ver en el plano") } }
            }
        }
    }
}

@Composable private fun Head(t: String) = Text(t, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
@Composable internal fun Small(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun Busy(text: String, progress: Float? = null, onCancel: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (progress != null) CircularProgressIndicator({ progress }) else CircularProgressIndicator()
        Text(text, style = MaterialTheme.typography.bodyMedium)
        onCancel?.let { OutlinedButton(it, Modifier.heightIn(min = 48.dp)) { Text("Cancelar") } }
    }
}

/** Una lista desplegable: [label] y lo escogido. */
@Composable
internal fun Pick(label: String, value: String?, options: List<String>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = options.isNotEmpty(), contentPadding = PaddingValues(horizontal = 16.dp)) {
            Text("$label: ", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value ?: "escoge…", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("▾")
        }
        DropdownMenu(open, { open = false }) {
            options.forEachIndexed { i, o -> DropdownMenuItem(text = { Text(o) }, onClick = { open = false; onPick(i) }) }
        }
    }
}

// ---------- un eje: perfil, secciones y volumen ----------

/** Lo escogido para las secciones de un eje; lo usan «Secciones» y «Volumen». */
private class SectionPick(a: LxAlignment, data: LandData, roles: Map<String, SurfRole>) {
    val grounds = LandObjects.names(a, false); val designs = LandObjects.names(a, true)
    val surfs = data.surfaces.indices.filter { data.surfaces[it].nTri > 0 }
    val labels = surfs.map { LandLayers.surface(data, it) }
    /** El archivo trae secciones con algo que ver. */
    val inFile = grounds.isNotEmpty() || designs.isNotEmpty()
    var fromFile by mutableStateOf(inFile)
    private val lines = a.sections.flatMap { it.surfs }.filter { !it.part }.distinctBy { it.name }
    var ground by mutableStateOf(grounds.firstOrNull { LandQuery.isGround(it) } ?: grounds.firstOrNull())
    var design by mutableStateOf(LandQuery.lowLine(lines)?.name)
    var groundS by mutableStateOf(LandQuery.groundSurface(data, a, roles))
    var designS by mutableStateOf(surfs.filter { LandQuery.role(data, it, roles) == SurfRole.DESIGN }.map { data.surfaces[it] }.let { l -> l.firstOrNull { LandQuery.low(it.name) } ?: l.firstOrNull() })
    var step by mutableStateOf(20.0)
    private var chosen by mutableStateOf(if (inFile && LandObjects.hasExtent(a)) LandObjects.Width.Corridor else LandObjects.Width.All)
    /** El del corredor solo lo dicen las secciones del archivo; al volver a ellas sigue lo escogido. */
    var width: LandObjects.Width
        get() = if (!fromFile && chosen === LandObjects.Width.Corridor) LandObjects.Width.All else chosen
        set(v) { chosen = v }
    /** El tramo del volumen, en abscisas (nulo: desde el comienzo o hasta el final): sigue al cambiar de superficies o de pestaña. */
    var from by mutableStateOf<Double?>(null)
    var to by mutableStateOf<Double?>(null)
    /** A cuánto se cortan las superficies a cada lado. */
    val half get() = (width as? LandObjects.Width.Side)?.m ?: LandQuery.HALF
}

@Composable
private fun AxisScreen(data: LandData, i: Int, roles: Map<String, SurfRole>, fresh: () -> Boolean, onEdit: (LandEdit) -> Unit, onReport: (DesignReport, (String) -> Unit) -> Unit) {
    val a = data.alignments[i]
    var tab by remember { mutableIntStateOf(0) }
    val pick = remember(data, a, roles) { SectionPick(a, data, roles) }
    TabRow(tab) { listOf("Perfil", "Secciones", "Volumen").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) } }
    if (tab == 0) return ProfileTab(data, a, roles, fresh, onEdit.takeIf { LandEdits.oneAxis(data, i) })
    // Las secciones (nulo: armándolas), cada una con la del archivo de la que sale.
    val key = listOf(pick.fromFile, pick.ground, pick.design, pick.groundS, pick.designS, if (pick.fromFile) 0.0 else pick.step, if (pick.fromFile) 0.0 else pick.half)
    var made by remember(data, a, roles) { mutableStateOf<Pair<Any, List<Pair<LandQuery.Section, LxSection?>>>?>(null) }
    LaunchedEffect(key, pick) {
        made = key to withContext(Dispatchers.Default) {
            // Sin escoger, un nombre que ninguna línea tiene: el vacío sí es el de una línea sin nombre.
            if (pick.fromFile) a.sections.map { s -> LandQuery.fromFile(a, s, pick.ground ?: "\u0000", pick.design ?: "\u0000") to s }.filter { it.first.ground != null || it.first.design != null }
            else LandObjects.cuts(a, pick.groundS, pick.designS, pick.step, pick.half) { !isActive }.map { it to null }
        }
    }
    val list = made?.takeIf { it.first == key }?.second
    if (tab == 1) SectionsTab(data, a, pick, list) else VolumeTab(data, a, pick, list, onReport)
}

private fun LazyListScope.sources(data: LandData, pick: SectionPick) {
    if (pick.inFile && pick.surfs.isNotEmpty()) item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(pick.fromFile, { pick.fromFile = true }, { Text("Las del archivo") }, Modifier.heightIn(min = 48.dp))
            FilterChip(!pick.fromFile, { pick.fromFile = false },
                { Text("Cortar superficies") }, Modifier.heightIn(min = 48.dp))
        }
    }
    item {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (pick.fromFile) {
                val all = pick.grounds + pick.designs
                Pick("Terreno", pick.ground, all) { pick.ground = all[it] }
                Pick("Diseño", pick.design, all) { pick.design = all[it] }
            } else {
                fun name(s: LxSurface?) = pick.surfs.indexOfFirst { data.surfaces[it] === s }.let { pick.labels.getOrNull(it) }
                Pick("Terreno", name(pick.groundS), pick.labels) { pick.groundS = data.surfaces[pick.surfs[it]] }
                Pick("Diseño", name(pick.designS), pick.labels) { pick.designS = data.surfaces[pick.surfs[it]] }
                val steps = listOf(5.0, 10.0, 20.0, 50.0)
                Pick("Una sección cada", Geom.numShort(pick.step) + " m", steps.map { Geom.numShort(it) + " m" }) { pick.step = steps[it] }
            }
        }
    }
}

@Composable
private fun SectionsTab(data: LandData, a: LxAlignment, pick: SectionPick, list: List<Pair<LandQuery.Section, LxSection?>>?) {
    // Se recuerda la abscisa y no el número: al cambiar de superficie se sigue en el mismo sitio.
    var sta by remember(a) { mutableDoubleStateOf(a.staStart) }
    // Dos grupos de muestreo pueden tener una sección en la misma abscisa: el número dice cuál de las dos.
    var idx by remember(a) { mutableIntStateOf(0) }
    var go by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (list == null) item { Busy("Armando las secciones…") }
        else if (list.isEmpty()) item { Text(NO_SECTIONS, style = MaterialTheme.typography.bodyMedium) }
        else {
            val i = if (list.getOrNull(idx)?.first?.sta == sta) idx else list.indices.minByOrNull { abs(list[it].first.sta - sta) }!!
            fun to(k: Int) { idx = k.coerceIn(list.indices); sta = list[idx].first.sta }
            val (sec, own) = list[i]
            item {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ to(i - 1) }, Modifier.size(56.dp), enabled = i > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Sección anterior") }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(LandObjects.station(a, sec.sta), style = MaterialTheme.typography.titleLarge)
                            Small("${i + 1} de ${list.size}")
                        }
                        IconButton({ to(i + 1) }, Modifier.size(56.dp), enabled = i < list.lastIndex) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Sección siguiente") }
                    }
                    if (list.size > 1) Slider(i.toFloat(), { to(it.roundToInt()) }, valueRange = 0f..list.lastIndex.toFloat(),
                        modifier = Modifier.semantics { contentDescription = "Recorrer las secciones" })
                    SectionView(sec, Double.NaN, null)
                    val r = LandObjects.areas(sec, pick.width, own)
                    if (r != null) { InfoRow("Área de corte", LandObjects.m2(r.cut)); InfoRow("Área de relleno", LandObjects.m2(r.fill), widthText(pick.width)) }
                    else if (sec.ground != null && sec.design != null && pick.width === LandObjects.Width.Corridor) Small("Sin áreas: esta sección no dice cuánto mide el corredor. Escoge otro ancho en «Volumen».")
                    else Small("Sin áreas: en esta sección falta el terreno o el diseño.")
                    sec.gradeZ?.let { InfoRow("Rasante en el eje", MeWhere.elev(it)) }
                }
            }
        }
        sources(data, pick)
        item {
            TextBox(go, { t -> go = t; Geom.parseAbscisa(t)?.let { a.internalOf(it) }?.let { sta = it } }, "Ir a la abscisa", 16, placeholder = "K0+340")
        }
    }
}

/** Va en la pantalla y en el informe: que nadie tome por del diseñador lo que se cambió aquí. */
private const val CHANGED = "Con cotas de superficie cambiadas en BuildLog: no es el diseño original."
private const val STILL = "La rasante cambiada en BuildLog no mueve las superficies: este volumen no incluye ese cambio."
private fun surfaceChanged(d: LandData) = d.surfaces.indices.any { changed(d, it) }
/** Va en la pantalla y en el informe: de dónde salió una superficie que no es del diseñador. */
private fun madeNote(l: List<LxSurface?>) = l.filterNotNull().filter { it.made }.map { "«${it.name}» no es del diseño: ${it.desc.replaceFirstChar { c -> c.lowercase() }}." }
private const val NO_SECTIONS = "No hay secciones para mostrar. Escoge las superficies de terreno y de diseño, o pide al diseñador que exporte las líneas de muestreo del eje."

private fun widthText(w: LandObjects.Width) = when (w) {
    LandObjects.Width.Corridor -> "En el ancho del corredor"
    LandObjects.Width.All -> "En todo el ancho donde están las dos líneas"
    is LandObjects.Width.Side -> "Hasta ${Geom.numShort(w.m)} m a cada lado del eje"
}

@Composable
private fun VolumeTab(data: LandData, a: LxAlignment, pick: SectionPick, list: List<Pair<LandQuery.Section, LxSection?>>?, onReport: (DesignReport, (String) -> Unit) -> Unit) {
    var rows by remember { mutableStateOf<List<LandVolume.Row>?>(null) }
    var sent by remember { mutableStateOf<String?>(null) }
    val end = max(0, (list?.size ?: 1) - 1)
    fun at(sta: Double?, def: Int) = if (sta == null || list == null) def else list.indices.minByOrNull { abs(list[it].first.sta - sta) } ?: def
    // Con dos secciones en la misma abscisa, el final toma la última.
    val lo = at(pick.from, 0); val hi = max(lo, at(pick.to, end).let { k -> list?.indexOfLast { it.first.sta == list[k].first.sta }?.takeIf { it >= 0 } ?: k })
    LaunchedEffect(list, lo, hi, pick.width) {
        rows = null; sent = null
        val l = list ?: return@LaunchedEffect
        val w = pick.width
        rows = withContext(Dispatchers.Default) { LandVolume.sections(l.filterIndexed { i, _ -> i in lo..hi }.map { (s, own) -> s.sta to LandObjects.areas(s, w, own) }) }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        sources(data, pick)
        item {
            Column {
                Text("Ancho que se cuenta", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pick.fromFile && LandObjects.hasExtent(a)) FilterChip(pick.width === LandObjects.Width.Corridor, { pick.width = LandObjects.Width.Corridor }, { Text("El corredor") }, Modifier.heightIn(min = 48.dp))
                    FilterChip(pick.width === LandObjects.Width.All, { pick.width = LandObjects.Width.All }, { Text("Todo") }, Modifier.heightIn(min = 48.dp))
                    for (m in listOf(5.0, 10.0, 15.0, 20.0, 30.0, 50.0))
                        FilterChip((pick.width as? LandObjects.Width.Side)?.m == m, { pick.width = LandObjects.Width.Side(m) }, { Text("${Geom.numShort(m)} m a cada lado") }, Modifier.heightIn(min = 48.dp))
                }
            }
        }
        val l = list; val r = rows
        if (l == null) { item { Busy("Armando las secciones…") }; return@LazyColumn }
        if (l.size < 2) { item { Text(NO_SECTIONS, style = MaterialTheme.typography.bodyMedium) }; return@LazyColumn }
        item {
            Column {
                Text("De ${LandObjects.station(a, l[lo.coerceIn(l.indices)].first.sta)} a ${LandObjects.station(a, l[hi.coerceIn(l.indices)].first.sta)}", style = MaterialTheme.typography.labelLarge)
                RangeSlider(lo.toFloat()..hi.toFloat(), { r ->
                    val i = r.start.roundToInt().coerceIn(l.indices); val j = r.endInclusive.roundToInt().coerceIn(l.indices)
                    pick.from = if (i == 0) null else l[i].first.sta; pick.to = if (j == l.lastIndex) null else l[j].first.sta
                }, valueRange = 0f..l.lastIndex.toFloat(), modifier = Modifier.semantics { contentDescription = "Tramo de abscisas" })
            }
        }
        if (r == null) { item { Busy("Calculando…") }; return@LazyColumn }
        val last = r.lastOrNull()
        if (last == null || r.count { it.cut != null } < 2) { item { Text("En este tramo no hay dos secciones con terreno y diseño: no se puede calcular el volumen.", style = MaterialTheme.typography.bodyMedium) }; return@LazyColumn }
        val method = method(data, a, pick, r)
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    InfoRow("Corte", LandObjects.m3(last.sumCut)); InfoRow("Relleno", LandObjects.m3(last.sumFill))
                    val net = last.sumCut - last.sumFill
                    InfoRow(if (net >= 0) "Sobra (corte − relleno)" else "Falta (relleno − corte)", LandObjects.m3(abs(net)))
                    for (t in method) Small(t)
                    Button({
                        val title = "Volúmenes de «${a.name.ifBlank { "Eje" }}», ${LandObjects.station(a, r.first().sta)} a ${LandObjects.station(a, last.sta)}"
                        onReport(DesignReport(listOf(Components.Part(title, (listOf("Calculado por BuildLog.") + method).joinToString("\n")), Components.Part(title, table = LandObjects.table(a, r))))) { sent = it }
                    }, Modifier.fillMaxWidth().heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)) { Text("Al informe") }
                    sent?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
                }
            }
        }
        item { Cells(listOf("Abscisa", "Corte m²", "Relleno m²", "Corte m³", "Relleno m³"), true) }
        items(r) { q ->
            Cells(listOf(LandObjects.station(a, q.sta) + if (q.far) " *" else "", q.cut?.let { Coords.meters(it) } ?: "—", q.fill?.let { Coords.meters(it) } ?: "—", m3Cell(q.vCut), m3Cell(q.vFill)), false)
        }
    }
}

/** Desde 1.000 m³, sin decimales: con la letra grande el número se partía en dos renglones. La tabla del informe los lleva. */
private fun m3Cell(v: Double) = if (v >= 1000) Coords.meters(kotlin.math.round(v)).substringBefore(',') else Coords.meters(v)

/** Cómo se calculó, en frases: van en la pantalla y en el informe. */
private fun method(data: LandData, a: LxAlignment, pick: SectionPick, r: List<LandVolume.Row>): List<String> {
    val out = ArrayList<String>()
    out += if (pick.fromFile) "Terreno «${pick.ground}» y diseño «${pick.design}», de las secciones del archivo."
        else "Superficies «${pick.groundS?.name}» (terreno) y «${pick.designS?.name}» (diseño), cortadas cada ${Geom.numShort(pick.step)} m."
    out += "Método de áreas medias. ${widthText(pick.width)}" + (if (!pick.fromFile && pick.width === LandObjects.Width.All) ", hasta ${Geom.numShort(LandQuery.HALF)} m a cada lado." else ".")
    out += "Volumen geométrico: sin expansión ni compactación."
    val o = data.original
    if (o != null) {
        if (pick.fromFile && o.alignments.none { it === a }) out += "Con la rasante cambiada en BuildLog: el diseño de las secciones se movió con ella (aproximado)."
        if (pick.fromFile && surfaceChanged(data)) out += "Las cotas de superficie cambiadas en BuildLog no cuentan aquí: las secciones son las del archivo."
        if (!pick.fromFile && o.alignments.none { it === a }) out += STILL
        if (!pick.fromFile && listOf(pick.groundS, pick.designS).any { s -> s != null && !s.made && o.surfaces.none { it === s } }) out += CHANGED
        if (!pick.fromFile) out += madeNote(listOf(pick.groundS, pick.designS))
    }
    val none = r.count { it.cut == null }
    val lack = if (pick.width === LandObjects.Width.Corridor) "terreno, diseño o ancho del corredor" else "terreno o diseño"
    if (none > 0) out += (if (none == 1) "1 sección no tiene $lack" else "$none secciones no tienen $lack") + ": se unieron las vecinas."
    r.filter { it.far }.let { f -> if (f.isNotEmpty()) out += "(*) Tramos más largos de lo normal entre secciones, revísalos: hasta " + f.take(5).joinToString(", ") { LandObjects.station(a, it.sta) } + (if (f.size > 5) "…" else "") + "." }
    return out
}

@Composable
private fun Cells(c: List<String>, head: Boolean) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            c.forEachIndexed { i, t -> Text(t, Modifier.weight(if (i == 0) 1.2f else 1f), style = MaterialTheme.typography.bodySmall, textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                fontWeight = if (head) FontWeight.Bold else null) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

// ---------- perfil ----------

@Composable
private fun ProfileTab(data: LandData, a: LxAlignment, roles: Map<String, SurfRole>, fresh: () -> Boolean, onEdit: ((LandEdit) -> Unit)?) {
    var done by remember(a, roles) { mutableStateOf(false) }
    val p by produceState<LandObjects.Profile?>(null, data, a, roles) {
        value = withContext(Dispatchers.Default) { LandObjects.profile(a, LandQuery.groundSurface(data, a, roles)) { !isActive } }
        done = true
    }
    // Sin clave: al cambiar la rasante se sigue en el mismo sitio.
    var sta by remember { mutableDoubleStateOf(a.staStart) }
    var zoom by remember { mutableIntStateOf(1) }
    val prof = p ?: return if (done) Text("Este eje no trae rasante ni terreno: no hay perfil para mostrar.", Modifier.padding(16.dp)) else Busy("Armando el perfil…")
    val breaks = remember(a) { LandObjects.breaks(a) }
    // La rasante del archivo, si aquí se cambió: se dibuja punteada debajo.
    val was = remember(a, prof) { data.original?.alignments?.firstOrNull { it.name == a.name }?.design()?.takeIf { it !== a.design() }?.let { g -> DoubleArray(prof.sta.size) { LandQuery.grade(g, prof.sta[it]) ?: Double.NaN } } }
    var pvi by remember { mutableStateOf<Int?>(null) } // -1: uno nuevo
    val here = a.internalOf(kotlin.math.round(a.shown(sta)), sta)?.takeIf { abs(it - sta) <= 1 } ?: sta
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column {
                ProfileView(a, prof, was, sta, zoom) { sta = it }
                Slider(((sta - a.staStart) / a.length).toFloat().coerceIn(0f, 1f), { sta = a.staStart + a.length * it }, modifier = Modifier.semantics { contentDescription = "Recorrer el perfil" })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton({ zoom /= 2 }, Modifier.heightIn(min = 48.dp), enabled = zoom > 1) { Text("Alejar") }
                    OutlinedButton({ zoom *= 2 }, Modifier.heightIn(min = 48.dp), enabled = zoom < 128 && a.length / zoom > 40) { Text("Acercar") }
                }
                InfoRow("Abscisa", Geom.abscisa(a.shown(sta).let { kotlin.math.round(it) }))
                val g = a.ground()?.let { LandQuery.groundAt(it, sta) } ?: near(prof.sta, prof.ground, sta); val d = a.design()?.let { LandQuery.grade(it, sta) }
                d?.let { InfoRow("Cota de rasante", MeWhere.elev(it)) }
                g?.let { InfoRow("Cota del terreno", MeWhere.elev(it), prof.from?.replaceFirstChar { c -> c.uppercase() }) }
                if (g != null && d != null) InfoRow(if (g >= d) "Corte" else "Relleno", Geom.num(abs(g - d)) + " m")
                if (a.ground() != null && surfaceChanged(data)) Small("El terreno es el del archivo: no tiene las cotas de superficie cambiadas en BuildLog.")
            }
        }
        if (breaks.isNotEmpty()) {
            item { Head("Quiebres de la rasante") }
            item { Cells(listOf("Abscisa", "Cota", "Largo de curva (m)", "Pendiente que sigue"), true) }
            items(breaks.size) { i -> Box(if (onEdit == null) Modifier else Modifier.clickable(onClickLabel = "Cambiar el quiebre") { if (fresh()) pvi = i }.heightIn(min = 48.dp)) { Cells(breaks[i], false) } }
            if (onEdit != null) item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Small("Toca un quiebre para cambiarlo.")
                    OutlinedButton({ if (fresh()) pvi = -1 }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Agregar un quiebre en la ${LandObjects.station(a, here)}") }
                }
            }
        }
    }
    pvi?.let { k -> if (onEdit != null) PviDialog(a, k.takeIf { it >= 0 }, here, onSave = { pvi = null; onEdit(it) }) { pvi = null } }
}

private fun near(s: DoubleArray, z: DoubleArray, at: Double): Double? = s.indices.minByOrNull { abs(s[it] - at) }?.let { z[it] }?.takeIf { it.isFinite() }

@Composable
private fun ProfileView(a: LxAlignment, p: LandObjects.Profile, was: DoubleArray?, sta: Double, zoom: Int, onSta: (Double) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val tm = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelSmall.copy(color = cs.onSurfaceVariant)
    val span = a.length / zoom
    val from = (sta - span / 2).coerceIn(a.staStart, max(a.staStart, a.staStart + a.length - span)) // el redondeo los puede cruzar
    val tap by rememberUpdatedState(onSta)
    Canvas(Modifier.fillMaxWidth().height(240.dp).semantics { contentDescription = "Perfil del eje: terreno y rasante" }.pointerInput(from, span) {
        val padL = 64.dp.toPx(); val w = size.width - padL - 8.dp.toPx()
        detectTapGestures { o -> tap((from + (o.x - padL) / w * span).coerceIn(a.staStart, a.staStart + a.length)) }
    }) {
        val padL = 64.dp.toPx(); val padT = 10.dp.toPx(); val padB = 20.dp.toPx()
        val w = size.width - padL - 8.dp.toPx(); val h = size.height - padT - padB
        if (w <= 0 || h <= 0) return@Canvas
        // Las cotas de lo que se ve (con una abscisa más a cada lado).
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
        for (i in p.sta.indices) if (p.sta[i] in from - span / 50..from + span * 1.02) for (z in doubleArrayOf(p.ground[i], p.design[i], was?.get(i) ?: Double.NaN)) if (z.isFinite()) { lo = min(lo, z); hi = max(hi, z) }
        if (lo > hi) return@Canvas
        if (hi - lo < 1) { val c = (hi + lo) / 2; lo = c - 0.5; hi = c + 0.5 }
        fun x(s: Double) = (padL + (s - from) / span * w).toFloat()
        fun y(z: Double) = (padT + (hi - z) / (hi - lo) * h).toFloat()
        for (z in listOf(hi, (hi + lo) / 2, lo)) {
            drawLine(cs.outlineVariant, Offset(padL, y(z)), Offset(padL + w, y(z)), 1.dp.toPx())
            val t = tm.measure(Coords.meters(z), small)
            drawText(t, topLeft = Offset(padL - t.size.width - 4.dp.toPx(), y(z) - t.size.height / 2f))
        }
        val step = Geom.nice(span / 3)
        var s = ceil(from / step) * step
        while (s <= from + span + 1e-6) {
            val t = tm.measure(LandObjects.station(a, s), small)
            drawText(t, topLeft = Offset((x(s) - t.size.width / 2f).coerceIn(padL, max(padL, padL + w - t.size.width)), size.height - t.size.height))
            s += step
        }
        clipRect(padL, 0f, padL + w, size.height) {
            fun line(z: DoubleArray, c: Color, width: Float, dash: PathEffect? = null) {
                val path = Path(); var pen = false
                for (i in p.sta.indices) {
                    if (!z[i].isFinite()) { pen = false; continue }
                    if (pen) path.lineTo(x(p.sta[i]), y(z[i])) else path.moveTo(x(p.sta[i]), y(z[i]))
                    pen = true
                }
                drawPath(path, c, style = Stroke(width, pathEffect = dash))
            }
            line(p.ground, cs.tertiary, 2.dp.toPx())
            was?.let { line(it, cs.outline, 2.dp.toPx(), PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))) }
            line(p.design, cs.primary, 2.5.dp.toPx())
            drawLine(cs.secondary, Offset(x(sta), padT), Offset(x(sta), padT + h), 2.dp.toPx())
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (p.ground.any { it.isFinite() }) LegendKey(cs.tertiary, "Terreno")
        if (p.design.any { it.isFinite() }) LegendKey(cs.primary, "Rasante")
        if (was != null) LegendKey(cs.outline, "La original")
    }
}

// ---------- volumen entre superficies ----------

/** Una superficie para escoger: [label] como se ve en la lista; [own]: es del plano abierto; [changed]: con cotas cambiadas en BuildLog. */
private class Surf(val label: String, val s: LxSurface, val own: Boolean, val changed: Boolean, val still: Boolean)
/** Con la rasante cambiada las superficies de ese plano no se mueven: hay que decirlo. */
internal fun gradeChanged(d: LandData) = d.original?.let { o -> d.alignments.any { a -> o.alignments.none { it === a } } } == true
internal fun changed(d: LandData, i: Int) = !d.surfaces[i].made && d.original?.surfaces?.none { it === d.surfaces[i] } == true
private class Other(val title: String, val sketch: Sketch)
private class Done(val r: LandVolume.Result, val map: Bitmap?, val same: String?)

@Composable
private fun VolumeScreen(ed: Ed, d: DxfDrawing, data: LandData, roles: Map<String, SurfRole>, area: List<P>?, made: String?, onReport: (DesignReport, (String) -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val own = remember(data) { data.surfaces.indices.filter { data.surfaces[it].nTri > 0 }.map { Surf(LandLayers.surface(data, it), data.surfaces[it], true, changed(data, it), gradeChanged(data)) } }
    var extra by remember { mutableStateOf<List<Surf>>(emptyList()) }
    val all = own + extra
    val first = remember {
        val mine = own.firstOrNull { it.s.made && it.s.name == made }
        val g = LandQuery.groundSurface(data, null, roles)?.let { g -> own.firstOrNull { it.s === g } }
        val d = data.surfaces.indices.filter { LandQuery.role(data, it, roles) == SurfRole.DESIGN }.mapNotNull { i -> own.firstOrNull { it.s === data.surfaces[i] && it !== mine } }
            .let { l -> l.firstOrNull { LandQuery.low(it.label) } ?: l.firstOrNull() }
        // Lo medido va contra el diseño; marcado como diseño, o si el plano solo trae el terreno, contra el terreno (lo excavado).
        if (mine == null) g to d else if (roles[mine.label] == SurfRole.DESIGN || roles[mine.label] == null && d == null && g != null && (roles[g.label] == SurfRole.GROUND || LandQuery.isGround(g.s.name))) g to mine else mine to d
    }
    var ground by remember { mutableStateOf(first.first) }
    var design by remember { mutableStateOf(first.second) }
    val base = ed.sk.base ?: return
    val shape = remember(area, base.fit) { area?.map { base.fit.inverse(it) } }
    var others by remember { mutableStateOf<List<Other>?>(null) }
    var askOther by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf<Other?>(null) }
    var run by remember { mutableStateOf<Pair<Surf, Surf>?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var done by remember { mutableStateOf<Done?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf<String?>(null) }
    fun reset() { run = null; done = null; error = null; sent = null }

    LaunchedEffect(askOther) {
        if (!askOther || others != null) return@LaunchedEffect
        val s0 = ed.sk
        others = withContext(Dispatchers.IO) {
            runCatching {
                val groups = Db.open(ctx).dao().allGroups(); val gid = SketchLinks.groupOf(s0, groups); val dir = PlanStore.dir(ctx)
                SketchStore.list(ctx).filter { s -> val b = s.base; b != null && s.id != s0.id && (b.file != s0.base?.file || b.edits.any { it is LandEdit.Surf }) && SketchLinks.groupOf(s, groups) == gid && PlanStore.file(dir, b.file)?.let { LandAxes.isLand(it) } == true }
                    .map { Other(it.title.ifBlank { it.base!!.name }, it) }
            }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(reading) {
        val o = reading ?: return@LaunchedEffect
        val s0 = ed.sk; val b0 = s0.base; val b = o.sketch.base
        extra = emptyList() // las del plano anterior que no se escogieron
        try {
            extra = withContext(Dispatchers.IO) {
                val x = LandAxes.full(ctx, b!!.file, d, b.edits) { !isActive }
                // Del archivo de allá al de aquí, pasando por el mapa. Si alguno no está ubicado, valen las coordenadas de los archivos.
                val by = if (b0 != null && LandAxes.located(s0) && LandAxes.located(o.sketch) && !(b0.fit == b.fit && s0.crs == o.sketch.crs))
                    { p: P -> val w = b.fit.map(p); val q = if (s0.crs == o.sketch.crs) w else Proj.convert(o.sketch.crs, s0.crs, w.x, w.y).let { P(it[0], it[1]) }; b0.fit.inverse(q) } else null
                x.surfaces.indices.filter { x.surfaces[it].nTri > 0 }.map { i -> Surf("${LandLayers.surface(x, i)} · ${o.title}", if (by == null) x.surfaces[i] else LandVolume.moved(x.surfaces[i], by), false, changed(x, i), gradeChanged(x)) }
            }
            if (extra.isEmpty()) error = "El plano «${o.title}» no trae superficies."
        } catch (e: CancellationException) { throw e }
        catch (e: DxfError) { error = e.message }
        catch (e: OutOfMemoryError) {
            val held = ground?.own == false || design?.own == false
            if (ground?.own == false) ground = null
            if (design?.own == false) design = null
            reset()
            error = if (held) "No cupo junto con la superficie del otro plano, que se soltó. Intenta de nuevo." else LandAxes.NO_ROOM
        }
        catch (e: Exception) { error = "No se pudo leer el plano «${o.title}»." }
        finally { reading = null }
    }
    LaunchedEffect(run) {
        val (g, s) = run ?: return@LaunchedEffect
        progress = 0f
        try {
            done = withContext(Dispatchers.Default) { try {
                val r = LandVolume.between(g.s, s.s, shape, { !isActive }) { progress = it }
                    ?: throw DxfError("Los bordes del área se cruzan: vuelve a marcarla con «Medir › Área».")
                if (r.area < 1e-6) throw DxfError(if (shape != null) "Dentro del área no están las dos superficies." else "Las dos superficies no se montan una sobre otra: no hay volumen que calcular.")
                val map = LandVolume.grid(g.s, s.s, shape) { !isActive }?.let { heatMap(it) }
                val v = data.volumes.firstOrNull { it.base.equals(g.s.name, true) && it.compare.equals(s.s.name, true) || it.base.equals(s.s.name, true) && it.compare.equals(g.s.name, true) }
                Done(r, map, if (v != null && shape == null && g.own && s.own && !g.s.made && !s.s.made && !g.changed && !s.changed) LandObjects.compare(v, r) else null)
            } finally {
                // El índice guarda los puntos: el de otro plano no se queda en la memoria después del cálculo.
                if (!g.own) LandQuery.forget(g.s)
                if (!s.own) LandQuery.forget(s.s)
            } }
        } catch (e: CancellationException) { throw e }
        catch (e: DxfError) { error = e.message }
        catch (e: OutOfMemoryError) { error = "El cálculo no cupo en la memoria de este teléfono. Prueba con un área más pequeña." }
        catch (e: Exception) { error = "No se pudo calcular el volumen." }
        run = null
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Pick("Terreno", ground?.label, all.map { it.label }) { ground = all[it]; reset() }
                Pick("Diseño", design?.label, all.map { it.label }) { design = all[it]; reset() }
                val o = reading
                if (o != null) Busy("Leyendo el plano «${o.title}»…") else TextButton({ askOther = true }, Modifier.heightIn(min = 48.dp)) { Text("Usar una superficie de otro plano") }
                Small(if (shape != null) "Solo dentro del área que marcaste (${LandObjects.m2(LandVolume.shape(shape))})." else "En todo lo que se montan las dos. Para una parte, mídela con «Medir › Área» y toca «Volumen».")
                val g = ground; val s = design
                if (run != null) Busy("Calculando el volumen…", progress) { run = null }
                else if (done == null) Button({ error = null; if (g != null && s != null) run = g to s }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = g != null && s != null && g.s !== s.s) { Text("Calcular") }
                // Con lo medido en uno de los dos lados, qué quiere decir cada volumen.
                if (g != null && s != null && g.s !== s.s) {
                    fun natural(x: Surf) = (roles[x.label].takeIf { x.own } ?: if (!x.s.made && LandQuery.isGround(x.s.name)) SurfRole.GROUND else null) == SurfRole.GROUND
                    if (g.s.made && !natural(g) && natural(s)) Text("Estás comparando con el terreno natural al revés: para que lo excavado salga como corte, pon el terreno natural en «Terreno» y lo medido en «Diseño».", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    else if (g.s.made && !s.s.made) Small("Con lo medido como terreno: el corte es lo que sobra por encima del diseño y el relleno, lo que falta para llegar a él.")
                    else if (s.s.made && !g.s.made) Small("Con lo medido como diseño: el corte es lo que se ha excavado desde «${g.label}» y el relleno, lo que se ha puesto encima.")
                }
                if (g != null && g.s === s?.s) Small("Escoge dos superficies distintas.")
                error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            }
        }
        val x = done; val g = ground; val s = design
        if (x != null && g != null && s != null) item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val rows = LandObjects.rows(x.r)
                    for ((k, v) in rows) InfoRow(k, v)
                    x.map?.let { m ->
                        Image(m.asImageBitmap(), "Mapa de corte y relleno", Modifier.padding(top = 8.dp).heightIn(max = 320.dp).aspectRatio(m.width.toFloat() / m.height), filterQuality = FilterQuality.None)
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { LegendKey(Color(CUT), "Corte"); LegendKey(Color(FILL), "Relleno") }
                        Small("Más fuerte el color, más altura. El norte del archivo va hacia arriba.")
                    }
                    val how = listOf("Terreno «${g.label}» contra diseño «${s.label}».", "Volumen exacto entre los triángulos de las dos superficies. Volumen geométrico: sin expansión ni compactación.") + listOfNotNull(CHANGED.takeIf { g.changed || s.changed },
                        STILL.takeIf { g.still || s.still }, x.same) + madeNote(listOf(g.s, s.s))
                    for (t in how) Small(t)
                    Button({
                        val title = "Volumen entre «${g.label}» y «${s.label}»"
                        onReport(DesignReport(listOf(Components.Part(title, (listOf("Calculado por BuildLog.") + how).joinToString("\n")), Components.Part(title, table = TableData(listOf("Dato", "Valor"), rows.map { listOf(it.first, it.second) }))),
                            x.map, "Mapa de corte y relleno", "Rojo: corte. Azul: relleno. Más fuerte el color, más altura.\n${how[0]}")) { sent = it }
                    }, Modifier.fillMaxWidth().heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)) { Text("Al informe") }
                    sent?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
                }
            }
        }
    }
    if (askOther) AlertDialog(onDismissRequest = { askOther = false }, title = { Text("¿De cuál plano?") },
        text = {
            val l = others
            if (l == null) Busy("Buscando planos…") else if (l.isEmpty()) Text("No hay otro plano LandXML en este proyecto. Ábrelo primero en «Planos» y vuelve aquí.")
            else LazyColumn { items(l) { o -> Text(o.title, Modifier.fillMaxWidth().clickable { askOther = false; error = null; reading = o }.heightIn(min = 48.dp).padding(vertical = 12.dp)) } }
        }, confirmButton = { TextButton({ askOther = false }) { Text("Cancelar") } })
}

/** Colores del mapa (de dibujo, no del tema): iguales en la pantalla y en el informe. */
private const val CUT = 0xFFC62828
private const val FILL = 0xFF1565C0
/** Donde las dos superficies son la misma: gris, para no confundirlo con «sin datos». */
private const val SAME = 0xFFE0E0E0.toInt()

/** El mapa de corte (rojo) y relleno (azul) sobre blanco, con el norte arriba. */
private fun heatMap(g: LandVolume.Grid): Bitmap {
    val top = g.h.filter { it.isFinite() }.map { abs(it) }.sorted().let { if (it.isEmpty()) 1f else it[(it.size - 1) * 98 / 100] }.coerceAtLeast(0.01f)
    val px = IntArray(g.nx * g.ny) { i ->
        val h = g.h[(g.ny - 1 - i / g.nx) * g.nx + i % g.nx]
        if (!h.isFinite()) return@IntArray -1
        if (abs(h) < 1e-4f) return@IntArray SAME
        val k = 0.15f + 0.85f * min(1f, abs(h) / top); val c = (if (h >= 0) CUT else FILL).toInt()
        fun mix(shift: Int) = (255 + ((c ushr shift and 255) - 255) * k).roundToInt()
        (255 shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }
    return Bitmap.createBitmap(px, g.nx, g.ny, Bitmap.Config.ARGB_8888)
}

/** El mapa agrandado (cuadros nítidos) con un borde blanco, para que entre al informe como una foto. */
internal fun bigMap(m: Bitmap): Bitmap {
    val k = max(1, 1200 / max(m.width, m.height)); val pad = 40
    val out = Bitmap.createBitmap(m.width * k + 2 * pad, m.height * k + 2 * pad, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(out).run { drawColor(-1); drawBitmap(m, null, android.graphics.Rect(pad, pad, pad + m.width * k, pad + m.height * k), Paint().apply { isFilterBitmap = false }) }
    return out
}
