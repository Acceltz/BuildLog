package co.buildlog.app.sketch

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.buildlog.app.Limits
import co.buildlog.app.ui.TextBox
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToLong

/** Las herramientas del panel Medir (0.23): las cuatro de la fila y las de «Más». */
enum class MTool(val label: String) {
    DIST("Distancia"), AREA("Área"), ANGLE("Ángulo"), POINT("Punto"), RADIUS("Radio"), ROAD("Revisar vía"), LIST("Lista");

    /** Va en «Más». */
    val more get() = this == RADIUS || this == ROAD || this == LIST
}

/**
 * Lo que dio una medida: [values] (nombre y valor, lo grande de la tarjeta), [line] (una línea con todo, para el informe y para
 * copiar), [at] (dónde queda: el centro del área, la mitad de la distancia, el vértice del ángulo…) y [big] (lo que se escribe
 * sobre la figura en la imagen; vacío = nada).
 */
class MResult(val values: List<Pair<String, String>>, val line: String, val at: P, val big: String)

/** Las cuentas y los textos de Medir (sin Android): se prueban en el PC (`MedidaInformeTest`). */
object Measure {
    /** Lo más que se toca en un área. */
    const val MAX_PTS = 200

    /** Los puntos después de tocar [p]: la distancia y el ángulo vuelven a empezar al completarse; el punto es uno solo. */
    fun add(t: MTool, pts: List<P>, p: P): List<P> = when (t) {
        MTool.DIST -> if (pts.size >= 2) listOf(p) else pts + p
        MTool.ANGLE -> if (pts.size >= 3) listOf(p) else pts + p
        MTool.AREA -> if (pts.size >= MAX_PTS) pts else pts + p
        else -> listOf(p)
    }

    /** Qué tocar ahora. */
    fun prompt(t: MTool, n: Int): String = when (t) {
        MTool.DIST -> when (n) { 0 -> "Toca el primer punto"; 1 -> "Toca el segundo punto"; else -> "Toca otro punto para medir de nuevo" }
        MTool.AREA -> if (n < 3) "Toca las esquinas del área (faltan ${3 - n} para medir)" else "Toca otra esquina o lleva la medida al informe"
        MTool.ANGLE -> when (n) { 0 -> "Toca el vértice del ángulo"; 1 -> "Toca un punto del primer lado"; 2 -> "Toca un punto del segundo lado"
            else -> "Toca otro vértice para medir de nuevo" }
        MTool.POINT -> "Toca el punto"
        MTool.RADIUS -> "Toca un círculo o un arco dibujado"
        MTool.ROAD -> "Toca un eje, una calzada o un andén dibujado"
        MTool.LIST -> "Toca algo dibujado para ver sus datos"
    }

    /** La figura en punteado sobre el plano: el área cerrada (repite la primera esquina), el ángulo con el vértice al medio. */
    fun ghost(t: MTool, pts: List<P>): List<P> = when {
        t == MTool.AREA && pts.size >= 3 -> pts + pts.first()
        t == MTool.ANGLE && pts.size >= 2 -> listOf(pts[1], pts[0]) + pts.drop(2)
        else -> pts
    }

    /** Área (m², con su signo) y centro de un contorno; las cuentas desde la primera esquina (con coordenadas de millones no se pierden). */
    private fun areaAndCenter(q: List<P>): Pair<Double, P> {
        val o = q[0]
        var a = 0.0; var cx = 0.0; var cy = 0.0
        for (i in q.indices) {
            val p = q[i] - o; val r = q[(i + 1) % q.size] - o
            val c = p.x * r.y - r.x * p.y
            a += c; cx += (p.x + r.x) * c; cy += (p.y + r.y) * c
        }
        a /= 2
        if (abs(a) < 1e-9) return 0.0 to P(q.sumOf { it.x } / q.size, q.sumOf { it.y } / q.size)
        return a to P(o.x + cx / (6 * a), o.y + cy / (6 * a))
    }

    /**
     * La medida de [pts] con la herramienta [t] (distancia, área, ángulo o punto), con las unidades [u] del plano; nula si faltan
     * puntos. El punto se da en los sistemas de [views] ([Coords.lines]), como «Coordenadas» de antes.
     */
    fun result(t: MTool, pts: List<P>, u: LenUnit, crs: Crs, geo: Boolean, views: Set<String>): MResult? {
        val q = Geom.clean(pts)
        return when (t) {
            MTool.DIST -> {
                if (pts.size < 2) return null
                val a = pts[0]; val b = pts[1]; val d = b - a
                val az = (Math.toDegrees(atan2(d.x, d.y)) + 360) % 360
                val dist = u.fmt(d.len())
                MResult(listOf("Distancia" to dist, "Azimut" to Geom.num(az, 2) + "°", "ΔE" to u.fmt(d.x), "ΔN" to u.fmt(d.y)),
                    "Distancia $dist · azimut ${Geom.num(az, 2)}° (ΔE ${u.fmt(d.x)} · ΔN ${u.fmt(d.y)})", (a + b) * 0.5, dist)
            }
            MTool.AREA -> {
                if (q.size < 3) return null
                val (sa, c) = areaAndCenter(q)
                val area = abs(sa)
                val per = q.indices.sumOf { (q[(it + 1) % q.size] - q[it]).len() }
                val a = Geom.num(area, 1) + " m²"; val p = u.fmt(per, 1)
                MResult(listOf("Área" to a, "Perímetro" to p, "Lados" to q.size.toString()),
                    "Área $a (${Geom.num(area / 10000, 4)} ha) · perímetro $p · ${q.size} lados", c, a)
            }
            MTool.ANGLE -> {
                if (pts.size < 3) return null
                val g = Geom.num(Draw2.angleDeg(pts[0], pts[1], pts[2]), 2) + "°"
                MResult(listOf("Ángulo" to g), "Ángulo $g", pts[0], g)
            }
            MTool.POINT -> {
                val p = pts.firstOrNull() ?: return null
                val lines = Coords.lines(p, crs, geo, views)
                MResult(lines, "Punto: " + lines.joinToString(" · ") { (k, v) -> "$k $v" }, p, "")
            }
            else -> null
        }
    }

    /** El centro y el radio de un círculo o un arco dibujado; nulo si [e] no es uno. */
    fun circle(e: El): Pair<P, Double>? = when (e.kind) {
        Kind.CIRCLE -> if (e.pts.size >= 2) e.pts[0] to (e.pts[1] - e.pts[0]).len() else null
        Kind.ARC -> if (e.pts.size >= 3) Draw2.circle(e.pts[0], e.pts[1], e.pts[2]) else null
        else -> null
    }

    /** La medida del radio [r] de centro [c]. */
    fun radius(c: P, r: Double, u: LenUnit): MResult =
        MResult(listOf("Radio" to u.fmt(r), "Diámetro" to u.fmt(2 * r)), "Radio ${u.fmt(r)} · diámetro ${u.fmt(2 * r)}", c, "R " + u.fmt(r))

    /** Cómo se llama el punto de «Dónde queda» en cada herramienta. */
    fun whereLabel(t: MTool): String = when (t) {
        MTool.DIST -> "Mitad"; MTool.ANGLE -> "Vértice"; MTool.POINT -> "Punto"; MTool.LIST -> "Punto tocado"; else -> "Centro"
    }

    /**
     * «Centro: E 4.880.382,10 · N 2.070.466,80 (Origen Nacional)»: dónde queda [p] en el sistema del plano; sin mapa, «X … · Y …
     * (metros locales)».
     */
    fun where(p: P, crs: Crs, geo: Boolean, label: String): String =
        if (geo) "$label: E ${Coords.meters(p.x)} · N ${Coords.meters(p.y)} (${crs.short})"
        else "$label: X ${Coords.meters(p.x)} · Y ${Coords.meters(p.y)} (metros locales)"

    /** «K12+418»: la abscisa [k] redondeada al metro. */
    fun stationLabel(k: Double): String = Geom.abscisa(k.roundToLong().toDouble())

    /**
     * «Frente a K12+418, 24 m a la derecha del eje» (mirando hacia donde crecen las abscisas; [off] positiva a la izquierda) o, a
     * menos de un metro del eje, «Sobre el eje, en K12+418».
     */
    fun front(k: Double, off: Double): String {
        val at = stationLabel(k)
        val d = abs(off)
        if (d < 1.0) return "Sobre el eje, en $at"
        val m = if (d < 10) Geom.num(d, 1) else d.roundToLong().toString()
        return "Frente a $at, $m m a la ${if (off > 0) "izquierda" else "derecha"} del eje"
    }

    /** Título, nota y abscisa de la foto que entra al informe. */
    data class Shot(val title: String, val note: String, val station: String)

    /**
     * Lo que lleva la medida al informe: título = el nombre escrito ([name]; vacío: «Área medida en «PL-018»»), nota = la medida, dónde
     * queda, la abscisa y el plano, y la abscisa calculada ([station]: abscisa y distancia al eje, de [PlanMode.station]; nula = sin eje).
     */
    fun shot(name: String, t: MTool, r: MResult, crs: Crs, geo: Boolean, station: Pair<Double, Double>?, plan: String): Shot {
        val title = Limits.cut(name.trim().ifBlank { "${t.label} medida en «${plan.ifBlank { "el plano" }}»" }, Limits.ITEM_TITLE)
        val note = listOfNotNull(r.line, where(r.at, crs, geo, whereLabel(t)), station?.let { front(it.first, it.second) },
            "Medido en el plano «${plan.ifBlank { "sin nombre" }}»").joinToString("\n")
        return Shot(title, Limits.cut(note, Limits.NOTE), station?.let { stationLabel(it.first) } ?: "")
    }

    /** El texto de «Copiar»: el nombre (si hay) y todo lo de la nota. */
    fun copyText(name: String, s: Shot): String = listOfNotNull(name.trim().ifBlank { null }, s.note).joinToString("\n")
}

/**
 * El panel Medir (0.23): la herramienta escogida, los puntos tocados, el imán al que se pegó el último y el resultado. Los toques
 * llegan por [Ed.picker] (con la lupa y los imanes de siempre); empezar otro comando o escoger una herramienta de dibujo lo cierra.
 */
class MeasureUi(private val ed: Ed, private val ui: EdUi) {
    var open by mutableStateOf(false); private set
    var tool by mutableStateOf(MTool.DIST); private set
    var pts by mutableStateOf<List<P>>(emptyList()); private set
    /** El imán al que se pegó el último punto; nulo = a ninguno. */
    var snap by mutableStateOf<Snap?>(null); private set
    var res by mutableStateOf<MResult?>(null); private set
    /** La medida de ahora ya se llevó al informe (cerrar no pregunta). */
    var sent by mutableStateOf(false)
    /** Los sistemas en que se dan las coordenadas del punto ([SketchPrefs.Opts.views]); lo pone el editor. */
    var views: Set<String> = setOf(Proj.NATIONAL.epsg.toString())

    /** Lo que hace «Cancelar» del comando de toques (y otro comando que empiece): cerrar Medir. */
    private val cancel: () -> Unit = { closeNow() }

    /** Abre Medir con la herramienta [t] (vacío: sin puntos). «Lista» con algo escogido lo lista de una vez. */
    fun start(t: MTool = tool) {
        open = true; tool = t; pts = emptyList(); res = null; snap = null; sent = false
        if (t == MTool.LIST && ed.targets().isNotEmpty()) {
            val els = ed.targetEls()
            res = MResult(emptyList(), ui.listText(els), els.first().pts.firstOrNull() ?: ed.center(), "")
        }
        val road = if (t == MTool.ROAD) ed.selected()?.takeIf { Curves.takes(it.kind) } else null
        arm()
        if (road != null) ui.normFor = road
    }

    /** Pone a esperar toques. Lo de otro comando termina (con su «Cancelar»); el de Medir no se cierra a sí mismo. */
    private fun arm() {
        if (ed.tool != null) ed.cancel()
        if (ed.picker != null && ed.pickCancel !== cancel) ed.stopPick() else ed.endPick()
        ed.result = null
        ed.pickSnap = tool != MTool.RADIUS && tool != MTool.ROAD && tool != MTool.LIST
        ed.pickCancel = cancel
        ed.picker = { p -> tap(p) }
        refresh()
    }

    private fun refresh() {
        ed.pickText = tool.label + ": " + Measure.prompt(tool, pts.size).replaceFirstChar { it.lowercase() }
        ed.pickBase = if (tool == MTool.ANGLE) pts.firstOrNull() else pts.lastOrNull()
        ed.ghost = Measure.ghost(tool, pts)
    }

    private fun tap(p: P) {
        snap = ed.snapMode
        when (tool) {
            MTool.RADIUS -> {
                val c = ed.hit(p)?.let { Measure.circle(it) }
                if (c == null) ui.msg("Ahí no hay un círculo ni un arco")
                else { pts = listOf(c.first, c.first + P(c.second, 0.0)); res = Measure.radius(c.first, c.second, ed.unit) }
            }
            MTool.ROAD -> {
                val e = ed.hit(p)
                if (e == null || !Curves.takes(e.kind)) ui.msg("Ahí no hay un eje, una calzada ni un andén") else ui.normFor = e
            }
            MTool.LIST -> {
                val e = ed.hit(p)
                if (e == null) ui.msg("Ahí no hay nada dibujado") else { pts = listOf(p); res = MResult(emptyList(), ui.listText(listOf(e)), p, "") }
            }
            else -> { pts = Measure.add(tool, pts, p); res = Measure.result(tool, pts, ed.unit, ed.sk.crs, ed.sk.geo, views) }
        }
        sent = false
        refresh()
    }

    /** «Deshacer»: quita el último punto. */
    fun undo() {
        if (pts.isEmpty()) return
        pts = if (tool == MTool.RADIUS || tool == MTool.LIST) emptyList() else pts.dropLast(1)
        res = if (tool == MTool.RADIUS || tool == MTool.LIST) null else Measure.result(tool, pts, ed.unit, ed.sk.crs, ed.sk.geo, views)
        snap = null; sent = false
        refresh()
    }

    /** Cierra Medir sin preguntar: suelta los toques y la figura. */
    fun closeNow() {
        open = false; pts = emptyList(); res = null; snap = null; sent = false
        if (ed.pickCancel === cancel) ed.endPick()
        ed.ghost = emptyList()
    }
}

/**
 * La tarjeta de Medir (p28 del diseño): la fila de herramientas (Distancia, Área, Ángulo, Punto y Más), el resultado grande, «Dónde
 * queda», «Nombre para el informe» y Copiar, Deshacer y «Al informe». [header]: con su título y ✕ (en «editar»; en «solo ver» van
 * en la barra de arriba). [where] y [front]: las líneas de «Dónde queda» del resultado de ahora.
 */
@Composable
fun MeasureCard(m: MeasureUi, name: String, onName: (String) -> Unit, where: String?, front: String?, busy: Boolean, header: String?,
                onClose: () -> Unit, onCopy: () -> Unit, onReport: () -> Unit, modifier: Modifier = Modifier, onVolume: (() -> Unit)? = null, onLevel: (() -> Unit)? = null, onBuilt: (() -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        m.snap?.takeIf { m.res != null || m.pts.isNotEmpty() }?.let { s ->
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                Text("Imán: " + s.label.lowercase(), Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
            tonalElevation = 3.dp, shadowElevation = 6.dp) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (header != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(header, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = onClose, Modifier.size(48.dp)) { Icon(Icons.Filled.Close, "Cerrar Medir") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (t in MTool.entries.filter { !it.more }) FilterChip(m.tool == t, { m.start(t) }, { Text(t.label) }, Modifier.heightIn(min = 44.dp))
                    Box {
                        var more by remember { mutableStateOf(false) }
                        FilterChip(m.tool.more, { more = true }, { Text(if (m.tool.more) m.tool.label else "Más") }, Modifier.heightIn(min = 44.dp))
                        DropdownMenu(more, { more = false }) {
                            for (t in MTool.entries.filter { it.more }) DropdownMenuItem(text = { Text(t.label) }, onClick = { more = false; m.start(t) })
                        }
                    }
                }
                val r = m.res
                if (r == null) Text(Measure.prompt(m.tool, m.pts.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    val short = r.values.isNotEmpty() && r.values.all { it.second.length <= 14 }
                    if (short) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        for ((k, v) in r.values.take(4)) Column {
                            Text(k, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(v, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                        }
                    } else if (r.values.isNotEmpty()) Column {
                        for ((k, v) in r.values) Text("$k: $v", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    } else Text(r.line, style = MaterialTheme.typography.bodyMedium)
                    if (where != null) Text(where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (front != null) Text(front, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextBox(name, onName, "Nombre para el informe", Limits.ITEM_TITLE, voice = true, placeholder = "Por ejemplo: zona de acopio de material")
                if (onVolume != null && m.tool == MTool.AREA && r != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onVolume, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Volumen") }
                    if (onLevel != null) OutlinedButton(onLevel, Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Cambiar cotas", maxLines = 1) }
                }
                if (onBuilt != null && m.tool == MTool.POINT && r != null) OutlinedButton(onBuilt, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Comparar su cota con el diseño") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Menos relleno a los lados: a 360 dp «Al informe» se partía en dos renglones.
                    val pad = PaddingValues(horizontal = 12.dp)
                    OutlinedButton(onCopy, Modifier.heightIn(min = 48.dp), enabled = r != null, contentPadding = pad) { Text("Copiar", maxLines = 1) }
                    FilledTonalButton(m::undo, Modifier.heightIn(min = 48.dp), enabled = m.pts.isNotEmpty(), contentPadding = pad) { Text("Deshacer", maxLines = 1) }
                    Button(onReport, Modifier.weight(1f).heightIn(min = 48.dp), enabled = r != null && !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSecondary)
                        else Text("Al informe", maxLines = 1, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
