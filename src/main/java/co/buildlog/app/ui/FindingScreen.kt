package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Lo puro de la ficha del hallazgo y de la pestaña Hallazgos (0.22): la cadena antes → después de un hallazgo, cuál es el vigente,
 * qué fotos van en Antes y Después, y las líneas del seguimiento. Sin Android, para probarlo en el PC (`FichaHallazgoTest`).
 */
object FichaHallazgo {
    /**
     * La cadena del hallazgo [id]: del «antes» más viejo al «después» más nuevo (cada foto de seguimiento tiene en `beforeId` a la
     * anterior). [items]: lo marcado como hallazgo del proyecto (más el elemento mismo, si ya no lo está). Hacia adelante solo van
     * los que siguen marcados; si hay varios «después» de uno, el más nuevo. Vacía si [id] no está.
     */
    fun chain(items: List<ItemE>, id: Long): List<ItemE> = Index(items).chain(id)

    /** Los mapas de [items] armados una vez, para pedir la cadena de muchos hallazgos sin rehacerlos por cada uno. */
    class Index(items: List<ItemE>) {
        private val byId = items.associateBy { it.id }
        private val after = items.filter { it.beforeId != 0L && it.status.isNotEmpty() }.groupBy { it.beforeId }

        fun chain(id: Long): List<ItemE> {
            val start = byId[id] ?: return emptyList()
            val out = ArrayDeque<ItemE>().apply { add(start) }
            val seen = hashSetOf(start.id)
            var cur = start
            while (cur.beforeId != 0L) { // hacia atrás
                val prev = byId[cur.beforeId]?.takeIf { seen.add(it.id) } ?: break
                out.addFirst(prev); cur = prev
            }
            cur = start
            while (true) { // hacia adelante
                val next = after[cur.id]?.filter { it.id !in seen }?.maxByOrNull { it.id } ?: break
                seen.add(next.id); out.addLast(next); cur = next
            }
            return out.toList()
        }
    }

    /** La cadena de cada uno de [ids] (para toda la lista de Hallazgos), con los mapas armados una sola vez. */
    fun chains(items: List<ItemE>, ids: List<Long>): Map<Long, List<ItemE>> = Index(items).let { ix -> ids.associateWith { ix.chain(it) } }

    /** La ficha solo cambia algo si el informe del vigente está abierto: un informe cerrado no se toca (su PDF volvería a subirse). */
    fun locked(report: ReportE?) = report == null || report.closed || report.deletedAt != 0L

    /** Los elementos de [chain] que «Ya no es hallazgo» apaga: los que están en informes abiertos ([reports]: los del proyecto). */
    fun clearTargets(chain: List<ItemE>, reports: List<ReportE>): List<ItemE> {
        val open = reports.filter { !locked(it) }.map { it.id }.toSet()
        return chain.filter { it.reportId in open }
    }

    /** El elemento de donde sale la foto de «antes»: el anterior de la cadena o, si no hay, el primero (el mismo hallazgo). */
    fun beforeSource(chain: List<ItemE>): ItemE = if (chain.size >= 2) chain[chain.size - 2] else chain.first()

    /** Antes y Después de la ficha: [before] y [after] son fotos (nulas si faltan). */
    data class Sides(val before: ItemE?, val after: ItemE?)

    /**
     * Las fotos del hallazgo [chain] (no vacía): el vigente es el último. Con un «antes» en la cadena, el después es la foto vigente y
     * el antes la del elemento anterior (o la primera de su texto). Sin él, el vigente es el antes (su foto o la primera de su texto) y
     * falta el después. [kidsOf]: las fotos de un texto, por su id.
     */
    fun sides(chain: List<ItemE>, kidsOf: (Long) -> List<ItemE>): Sides {
        fun photoOf(i: ItemE): ItemE? =
            if (i.type == "photo") i else kidsOf(i.id).filter { it.type == "photo" && it.photo.isNotEmpty() }.minByOrNull { it.position }
        val vig = chain.last()
        if (chain.size >= 2) return Sides(photoOf(chain[chain.size - 2]), vig.takeIf { it.type == "photo" })
        return Sides(photoOf(vig), null)
    }

    /** Una línea del seguimiento: lo que pasó, cuándo, quién y en qué informe. [marked]: «Marcado» de un hallazgo de antes de la v14. */
    data class TrailLine(val status: String, val at: Long, val by: String, val reportId: Long, val marked: Boolean = false)

    /**
     * Las líneas del seguimiento de toda la cadena (no vacía), la más nueva arriba. Si ningún elemento tiene líneas (hallazgos de
     * antes de la v14), una sola: «Marcado» con la fecha de [dateOf] del primero.
     */
    fun trail(chain: List<ItemE>, dateOf: (ItemE) -> Long): List<TrailLine> {
        val lines = chain.flatMap { i -> FindingTrail.parse(i.trail).map { TrailLine(it.status, it.at, it.by, i.reportId) } }
        if (lines.isEmpty()) return chain.first().let { listOf(TrailLine(it.status, dateOf(it), "", it.reportId, marked = true)) }
        return lines.sortedByDescending { it.at }
    }

    /** «Abierto en Informe Obra · 14 dic» (sin informe o sin fecha, sin esa parte). */
    fun lineTitle(l: TrailLine, report: String): String =
        (if (l.marked) "Marcado" else FindingTrail.label(l.status)) + (if (report.isBlank()) "" else " en $report") + (if (l.at > 0) " · " + Fmt.dayShort(l.at) else "")

    /** «Ing. residente · hoy 7:52 a. m.»; sin quién, solo la hora; "" en «Marcado» (solo se sabe el día). */
    fun lineSub(l: TrailLine): String =
        if (l.marked || l.at <= 0) "" else listOf(l.by.trim(), Fmt.ago(l.at)).filter { it.isNotEmpty() }.joinToString(" · ")

    /**
     * El informe donde entra la foto de después: el de [preferred] si está abierto; si no, el abierto más reciente del proyecto
     * ([reports]: los del proyecto); nulo si no hay ninguno abierto.
     */
    fun reportForAfter(preferred: Long, reports: List<ReportE>): ReportE? {
        val open = reports.filter { !it.closed && it.deletedAt == 0L }
        return open.firstOrNull { it.id == preferred } ?: open.maxByOrNull { it.createdAt }
    }

    /**
     * A qué informes puede ir la foto de después (0.23): solo el de [preferred] si está abierto; si no, los abiertos del proyecto
     * ([reports]: los del proyecto), el más nuevo primero. Uno: va directo; varios: se pregunta cuál; ninguno: hay que crear uno.
     */
    fun afterChoices(preferred: Long, reports: List<ReportE>): List<ReportE> {
        val open = reports.filter { !it.closed && it.deletedAt == 0L }.sortedByDescending { it.createdAt }
        return open.firstOrNull { it.id == preferred }?.let { listOf(it) } ?: open
    }

    /** Tipo del hallazgo sin su componente («Fisura»); "" si no tiene. */
    fun kindName(kind: String) = if (kind.isEmpty()) "" else kind.substringAfter('|')
}

/** Rojo abierto, ámbar en proceso, verde cerrado. */
internal fun statusTone(s: String) = when (s) { Finding.OPEN -> Tone.RED; Finding.PROGRESS -> Tone.AMBER; Finding.CLOSED -> Tone.GREEN; else -> Tone.GRAY }

/** Tarjeta blanca con borde, radio 16 (el estilo de tarjeta de la interfaz nueva). */
@Composable
internal fun BlancaCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val shape = RoundedCornerShape(16.dp)
    if (onClick == null) Card(modifier, shape = shape, colors = colors, border = border, content = content)
    else Card(onClick, modifier, shape = shape, colors = colors, border = border, content = content)
}

/** Borde punteado redondeado (el cuadro de «falta la foto de después»). */
internal fun Modifier.dashed(color: Color, radius: Float = 16f): Modifier = drawBehind {
    val w = 1.5.dp.toPx()
    drawRoundRect(color, Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(size.width - w, size.height - w), CornerRadius(radius.dp.toPx()),
        style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()))))
}

/** Bandera del hallazgo (el pack de íconos de la app no trae una). */
@Composable
internal fun FlagIcon(modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawLine(color, Offset(w * 0.2f, h * 0.1f), Offset(w * 0.2f, h * 0.92f), strokeWidth = w * 0.1f)
        drawPath(Path().apply {
            moveTo(w * 0.2f, h * 0.14f); lineTo(w * 0.84f, h * 0.14f); lineTo(w * 0.66f, h * 0.38f); lineTo(w * 0.84f, h * 0.62f); lineTo(w * 0.2f, h * 0.62f); close()
        }, color)
    }
}

/**
 * Ficha del hallazgo (0.22, sin la barra de abajo): con cualquier elemento de la cadena antes → después muestra el vigente, el más
 * nuevo: Antes y Después, estado, descripción, seguimiento y los atajos al mapa y al informe.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindingScreen(vm: MainVm, itemId: Long) {
    val ctx = LocalContext.current
    val startL = rememberDb(itemId) { liveItem(itemId).map { listOfNotNull(it) } } // nulo = leyendo; vacío = ya no existe
    val start = startL?.firstOrNull()
    val allReports = vm.reports.collectAsStateCompat()
    val allGroups = vm.groups.collectAsStateCompat()
    val groupId = allReports.firstOrNull { it.id == start?.reportId }?.groupId ?: 0L
    val groupReports = remember(allReports, groupId) { allReports.filter { it.groupId == groupId } }
    val marked = rememberDb(groupId) { findingsOf(groupId) }
    val chain = remember(start, marked) { if (start == null) emptyList() else FichaHallazgo.chain((marked ?: emptyList()) + start, start.id) }
    val srcReport = if (chain.isEmpty()) 0L else FichaHallazgo.beforeSource(chain).reportId
    val srcItems = rememberDb(srcReport) { reportItems(srcReport) }
    val sides = remember(chain, srcItems) {
        if (chain.isEmpty()) FichaHallazgo.Sides(null, null)
        else FichaHallazgo.sides(chain) { id -> srcItems?.filter { it.parentId == id } ?: emptyList() }
    }
    // Las fechas de archivo de fotos viejas se leen fuera del hilo de la pantalla.
    val dates by produceState(emptyMap<Long, Long>(), chain.map { it.id }, sides.before?.id, sides.after?.id) {
        val list = (listOfNotNull(sides.before, sides.after) + chain.take(1)).distinctBy { it.id }
        value = withContext(Dispatchers.IO) { list.associate { it.id to ItemShare.date(ctx, it) } }
    }
    fun dateOf(i: ItemE) = dates[i.id] ?: i.createdAt

    var menu by remember { mutableStateOf(false) }
    var kindOpen by rememberSaveable { mutableStateOf(false) }
    var askAfter by rememberSaveable { mutableStateOf(false) }
    var afterTo by rememberSaveable { mutableStateOf<List<Long>>(emptyList()) }
    var askRemove by rememberSaveable { mutableStateOf(false) }

    if (startL == null) { Scaffold { Box(Modifier.fillMaxSize().padding(it)) }; return }
    if (chain.isEmpty()) {
        Scaffold(topBar = { TopAppBar(title = { BarTitle("Hallazgo") }, navigationIcon = { BackButton(vm) }) }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Este hallazgo ya no existe", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Button(onClick = { vm.back() }, Modifier.heightIn(min = 48.dp)) { Text("Volver") }
            }
        }
        return
    }

    val vig = chain.last()
    val report = allReports.firstOrNull { it.id == vig.reportId }
    val locked = FichaHallazgo.locked(report)
    val projectName = allGroups.firstOrNull { it.id == groupId }?.name ?: ""
    fun reportTitle(id: Long) = allReports.firstOrNull { it.id == id }?.title ?: ""

    /** Abre la cámara para la foto de después; sin informe abierto en el proyecto, lo dice. */
    fun takeAfter() {
        val to = FichaHallazgo.afterChoices(vig.reportId, groupReports)
        when {
            to.isEmpty() -> vm.message = "Abre o crea un informe del proyecto para la foto de después"
            to.size == 1 -> vm.go(Screen.Camera(to[0].id, before = vig.id))
            else -> afterTo = to.map { it.id } // varios abiertos: se pregunta a cuál (revisión final de la 0.22)
        }
    }
    // Si se llegó desde ese informe, se vuelve a él (no se apila otra copia que pida tocar Atrás de más).
    fun openReport() {
        vm.reportFocus = vig.id
        val to = Screen.Report(vig.reportId)
        if (to in vm.alive()) vm.upTo(to) else vm.go(to)
    }
    val point = listOfNotNull(vig, sides.after, sides.before).firstOrNull { it.lat != null && it.lon != null }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Hallazgo", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                        Text(listOf(projectName, reportTitle(vig.reportId)).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { BackButton(vm) },
                actions = {
                    IconButton(onClick = { vm.sharePdf(vig) }, enabled = !vm.sharingPdf, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Share, "Compartir") }
                    Box {
                        IconButton(onClick = { menu = true }, Modifier.size(48.dp)) { Icon(Icons.Default.MoreVert, "Más opciones") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Cambiar tipo") }, enabled = !locked, onClick = { menu = false; kindOpen = true })
                            DropdownMenuItem({ Text("Ya no es hallazgo") }, enabled = !locked, onClick = {
                                menu = false
                                // Todos los de la cadena que están en informes abiertos: si no, el «antes» volvería a salir.
                                FichaHallazgo.clearTargets(chain, groupReports).forEach { c -> vm.editItem(c.id) { it.copy(status = "", kind = "") } }
                                vm.back()
                            })
                            if (sides.after != null) DropdownMenuItem({ Text("Quitar la foto de después") }, enabled = !locked, onClick = { menu = false; askRemove = true })
                        }
                    }
                })
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { point?.let { vm.openMapAt(groupId, it.lat!! to it.lon!!) } }, enabled = point != null, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Ver en el mapa", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    FilledTonalButton(onClick = ::openReport, Modifier.heightIn(min = 48.dp)) { Text("Ir al informe", fontWeight = FontWeight.Bold, maxLines = 1) }
                }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Antes y Después
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val frame = Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                Box(frame.background(MaterialTheme.colorScheme.surfaceVariant)) {
                    val b = sides.before
                    if (b == null) Text("Sin foto", Modifier.align(Alignment.Center), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else { CoverThumb(b, Modifier.fillMaxSize()); PhotoLabel("Antes · " + Fmt.ago(dateOf(b)), Modifier.align(Alignment.TopStart)) }
                }
                val a = sides.after
                if (a != null) Box(frame) { CoverThumb(a, Modifier.fillMaxSize()); PhotoLabel("Después · " + Fmt.ago(dateOf(a)), Modifier.align(Alignment.TopStart)) }
                else Box(frame.dashed(MaterialTheme.colorScheme.outline).clickable(onClickLabel = "Tomar la foto de después", onClick = ::takeAfter), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(8.dp)) {
                        Glyph("camera", Modifier.size(26.dp), MaterialTheme.colorScheme.primary)
                        Text("Foto de después", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text("con la de antes de guía", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            // Título y datos
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(vig.title.ifBlank { "(sin título)" }, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                val comp = vig.kind.substringBefore('|', "").let { if (it.isEmpty()) report?.tagList()?.firstOrNull().orEmpty() else it }
                val data = listOf(FichaHallazgo.kindName(vig.kind), vig.station.trim(), if (comp.isEmpty()) "" else Components.tagName(comp)).filter { it.isNotBlank() }
                if (data.isNotEmpty()) Text(data.joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Estado
            Text("ESTADO", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ToneSegments(Finding.all.map { Seg(Finding.label(it), statusTone(it), "Estado: " + Finding.label(it)) }, Finding.all.indexOf(vig.status),
                enabled = !locked, modifier = Modifier.fillMaxWidth(), height = 48.dp) { k ->
                val s = Finding.all[k]
                if (s != vig.status) {
                    vm.editItem(vig.id) { it.copy(status = s) }
                    if (s == Finding.CLOSED && sides.after == null) askAfter = true
                }
            }
            if (locked) Text("Está en un informe cerrado. Para seguirlo, toma la foto de después: queda en un informe abierto.", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Descripción
            val text = chain.asReversed().firstNotNullOfOrNull { (if (it.type == "text") it.body else it.note).takeIf { t -> t.isNotBlank() } }
            BlancaCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(text ?: "Sin descripción", fontSize = 13.sp, color = if (text == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (vig.kind.isNotEmpty()) AssistChip(onClick = { kindOpen = true }, enabled = !locked, label = { Text("Tipo: " + FichaHallazgo.kindName(vig.kind), maxLines = 1) })
                        AssistChip(onClick = ::openReport, label = { Text(reportTitle(vig.reportId).ifBlank { "Informe" }, maxLines = 1) },
                            colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                                labelColor = MaterialTheme.colorScheme.onPrimaryContainer), border = null)
                    }
                }
            }
            // Seguimiento
            Text("SEGUIMIENTO", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val trail = remember(chain, dates) { FichaHallazgo.trail(chain, ::dateOf) }
            val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
            BlancaCard(Modifier.fillMaxWidth()) {
                trail.forEachIndexed { n, l ->
                    if (n > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    val (fg, bg) = StatusColors.of(statusTone(l.status), dark)
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(40.dp).background(bg, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { FlagIcon(Modifier.size(20.dp), fg) }
                        Column(Modifier.weight(1f)) {
                            Text(FichaHallazgo.lineTitle(l, reportTitle(l.reportId)), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            val sub = FichaHallazgo.lineSub(l)
                            if (sub.isNotEmpty()) Text(sub, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (kindOpen) KindDialog(vig.kind, report?.tagList() ?: emptyList(), { k -> vm.editItem(vig.id) { it.copy(kind = k) } }) { kindOpen = false }
    if (afterTo.isNotEmpty()) OpenReportDialog(groupReports.filter { it.id in afterTo }.sortedByDescending { it.createdAt }, "la foto de después",
        onPick = { r -> afterTo = emptyList(); vm.go(Screen.Camera(r.id, before = vig.id)) }, onCancel = { afterTo = emptyList() })
    if (askAfter) AlertDialog(onDismissRequest = { askAfter = false }, title = { Text("¿Tomas la foto de después?") },
        confirmButton = { TextButton(onClick = { askAfter = false; takeAfter() }, Modifier.heightIn(min = 48.dp)) { Text("Tomar") } },
        dismissButton = { TextButton(onClick = { askAfter = false }, Modifier.heightIn(min = 48.dp)) { Text("Ahora no") } })
    if (askRemove) AlertDialog(onDismissRequest = { askRemove = false }, properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("¿Quitar la foto de después?") }, text = { Text("La foto queda en su informe como una foto normal. No se borra nada.") },
        confirmButton = {
            TextButton(onClick = {
                askRemove = false
                sides.after?.let { a -> vm.editItem(a.id) { it.copy(beforeId = 0L, status = "", kind = "") } }
            }, Modifier.heightIn(min = 48.dp)) { Text("Quitar") }
        },
        dismissButton = { TextButton(onClick = { askRemove = false }, Modifier.heightIn(min = 48.dp)) { Text("Cancelar") } })
}

@Composable
private fun BackButton(vm: MainVm) = IconButton(onClick = { vm.back() }, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }

/** Etiqueta sobre la foto («Antes · 14 dic 7:52»), con fondo oscuro del tema para leerse sobre cualquier foto. */
@Composable
private fun PhotoLabel(text: String, modifier: Modifier) {
    Text(text, modifier.padding(8.dp).background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
        fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.inverseOnSurface, maxLines = 1)
}
