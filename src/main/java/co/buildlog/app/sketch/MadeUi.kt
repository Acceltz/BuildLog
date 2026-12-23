package co.buildlog.app.sketch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import co.buildlog.app.Limits
import co.buildlog.app.sketch.landxml.*
import co.buildlog.app.ui.Sw
import co.buildlog.app.ui.TextBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** Los puntos medidos de los grupos de [e] ya no son los que tenía al armarla. */
fun madeIsOld(s: Sketch, e: LandEdit.Surf): Boolean {
    val b = s.base ?: return false
    return Made.points(s, b.fit::inverse, e.groups).let { it.pts != e.pts || it.z != e.z }
}

/** Lo armado con lo escogido: la superficie, sus triángulos y, si no se pudo, por qué. */
private class Try(val key: Any, val e: LandEdit.Surf?, val mesh: Made.Mesh?, val error: String?)

/** Armar una superficie con puntos medidos (0.31.0) o rehacer [old] con los de ahora. [group]: el grupo con que se empieza. */
@Composable
fun MadeBox(ed: Ed, data: LandData, old: LandEdit.Surf?, group: String?, onSave: (LandEdit.Surf) -> Unit, onClose: () -> Unit) {
    val base = ed.sk.base ?: return
    val all = remember(ed.sk.els) { Built.groups(Built.of(ed.sk)) }
    var groups by remember { mutableStateOf((old?.groups ?: listOfNotNull(group ?: all.firstOrNull())).filter { it in all }.toSet()) }
    var name by remember { mutableStateOf(old?.name ?: if (group.isNullOrEmpty()) "Superficie medida" else Limits.cut("$group medida", Built.NAME)) }
    val pts = remember(ed.sk.els, groups) { Made.points(ed.sk, base.fit::inverse, all.filter { it in groups }) }
    val drawn = remember(pts) { Made.drawn(ed.sk, base.fit::inverse, pts) }
    val rings = drawn.filter { it.closed }
    var breaks by remember { mutableStateOf(true) }
    // El borde se recuerda por sus puntas: al cambiar los puntos o los grupos se vuelve a buscar y, si hay uno solo, es ese.
    var want by remember { mutableStateOf(old?.border?.map { old.pts[it] }) }
    val ring = want?.let { w -> rings.firstOrNull { r -> r.idx.map { pts.pts[it] } == w } ?: rings.singleOrNull() }
    val lost = want != null && ring == null
    var side by remember { mutableStateOf(old?.side?.let { Geom.numShort(it) } ?: "") }
    // Lo escrito manda; en blanco, lo propuesto para estos puntos.
    val auto by produceState<Double?>(null, pts) { value = withContext(Dispatchers.Default) { Made.side(pts) } }
    val typed = Built.number(side)?.takeIf { it > 0 }
    val lines = if (breaks) drawn.filter { it !== ring } else emptyList()
    val key = listOf(pts, lines, ring, side, auto)
    val made by produceState<Try?>(null, key) {
        value = withContext(Dispatchers.Default) {
            val e = LandEdit.Surf(name, all.filter { it in groups }, pts.pts, pts.z, lines.map { if (it.closed) it.idx + it.idx[0] else it.idx }, ring?.idx, if (ring != null) null else typed ?: auto)
            try { Try(key, e, Made.mesh(e), null) } catch (x: IllegalArgumentException) { Try(key, null, null, x.message) } catch (x: OutOfMemoryError) { Try(key, null, null, "No cupo en la memoria de este teléfono.") }
        }
    }
    val now = made?.takeIf { it.key == key }
    val taken = old == null && LandLayers.plain(name).let { n -> data.surfaces.indices.any { LandLayers.plain(data.surfaces[it].name).equals(n, true) || LandLayers.surface(data, it).equals(n, true) } }
    val wrong = side.isNotBlank() && typed == null && ring == null
    AlertDialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(if (old != null) "Rehacer «${old.name}»" else "Armar una superficie") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (old == null) TextBox(name, { name = it }, "Nombre", Built.NAME, hint = if (taken) "Ya hay una superficie con ese nombre" else null)
                if (all.size > 1 || all.any { it !in groups }) {
                    Text("Puntos de", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (g in all) FilterChip(g in groups, { groups = if (g in groups) groups - g else groups + g }, { Text(shown(g)) }, Modifier.heightIn(min = 48.dp))
                    }
                }
                val m = now?.mesh; val e = now?.e
                if (now == null) Busy("Uniendo los puntos…")
                else if (m == null || e == null) Text(now.error ?: "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                else {
                    MeshView(e, m)
                    Text("${LandObjects.count(e.pts.size - m.out)} puntos, ${LandObjects.count(m.n)} ${if (m.n == 1) "triángulo" else "triángulos"}, ${LandObjects.m2(m.area)}. Cotas de ${Built.z(e.z.min())} a ${Built.z(e.z.max())} m.", style = MaterialTheme.typography.bodyMedium)
                    if (m.out > 0) Text((if (m.out == 1) "1 punto quedó" else "${m.out} puntos quedaron") + " por fuera de la superficie" + if (e.border != null) "." else ": si no debe ser así, sube el lado más largo.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    if (m.crossed > 0) Text((if (m.crossed == 1) "1 tramo de línea de quiebre se cruza" else "${m.crossed} tramos de líneas de quiebre se cruzan") + " con otra línea y no se usó.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                if (pts.twice > 0) Small((if (pts.twice == 1) "1 punto está" else "${pts.twice} puntos están") + " en el mismo sitio que otro: se usa el último.")
                if (lost) Text("El borde que tenía ya no está dibujado sobre los puntos: escógelo de nuevo.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                if (rings.isNotEmpty() || lost) Pick("Borde", if (lost) null else ring?.name ?: "Según el lado más largo", listOf("Según el lado más largo") + rings.map { it.name.ifBlank { "Polilínea cerrada" } }) { want = if (it == 0) null else rings[it - 1].idx.map { i -> pts.pts[i] } }
                if (ring == null) NumField("Lado más largo de un triángulo (m)", side, { side = it }, if (wrong) "Un número mayor que cero" else null)
                if (ring == null && !wrong) Small(if (side.isBlank()) auto?.let { "En blanco: ${Geom.numShort(it)} m. Los triángulos más largos se quitan." } ?: "Los triángulos más largos se quitan." else "Los triángulos más largos se quitan: así no se tapan los huecos entre tramos.")
                val n = drawn.count { it !== ring }
                if (n > 0) Sw(if (n == 1) "Usar como quiebre la línea dibujada sobre los puntos" else "Usar como quiebre las $n líneas dibujadas sobre los puntos", breaks) { breaks = it }
                else if (rings.isEmpty()) Small("Para marcar un quiebre (un borde de vía, el pie de un talud) o el borde de la superficie, dibuja en el plano una línea o una polilínea de punto a punto y vuelve aquí.")
            }
        },
        confirmButton = { TextButton({ now?.e?.let { onSave(it.copy(name = name.trim())) } }, enabled = (now?.mesh?.n ?: 0) > 0 && !taken && !wrong && !lost && name.isNotBlank()) { Text(if (old != null) "Rehacer" else "Armar") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}

/** Los triángulos vistos desde arriba (el norte del archivo, arriba), con los quiebres y el borde más gruesos. */
@Composable
private fun MeshView(e: LandEdit.Surf, m: Made.Mesh) {
    val cs = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxWidth().height(200.dp).semantics { contentDescription = "Vista de los triángulos" }) {
        val x0 = e.pts.minOf { it.x }; val y1 = e.pts.maxOf { it.y }; val w = max(e.pts.maxOf { it.x } - x0, 0.001); val h = max(y1 - e.pts.minOf { it.y }, 0.001)
        val pad = 6.dp.toPx(); val k = min((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val dx = (size.width - w * k) / 2; val dy = (size.height - h * k) / 2
        fun x(i: Int) = (dx + (e.pts[i].x - x0) * k).toFloat()
        fun y(i: Int) = (dy + (y1 - e.pts[i].y) * k).toFloat()
        val path = Path()
        for (t in 0 until m.n) { val a = m.tri[3 * t]; val b = m.tri[3 * t + 1]; val c = m.tri[3 * t + 2]; path.moveTo(x(a), y(a)); path.lineTo(x(b), y(b)); path.lineTo(x(c), y(c)); path.close() }
        drawPath(path, cs.primary, style = Stroke(1.dp.toPx()))
        val thick = Path()
        for (l in e.lines + listOfNotNull(e.border?.let { it + it[0] })) l.forEachIndexed { i, v -> if (i == 0) thick.moveTo(x(v), y(v)) else thick.lineTo(x(v), y(v)) }
        drawPath(thick, cs.secondary, style = Stroke(2.5.dp.toPx()))
        for (i in e.pts.indices) drawCircle(cs.onSurface, 1.5.dp.toPx(), androidx.compose.ui.geometry.Offset(x(i), y(i)))
    }
}
