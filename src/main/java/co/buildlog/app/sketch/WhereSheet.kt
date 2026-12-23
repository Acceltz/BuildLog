package co.buildlog.app.sketch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import co.buildlog.app.sketch.landxml.LandData
import co.buildlog.app.sketch.landxml.LandPick
import co.buildlog.app.sketch.landxml.LandQuery
import co.buildlog.app.sketch.landxml.LandTarget
import co.buildlog.app.sketch.landxml.LxAlignment
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * «Dónde estás» (0.25.0): lo que se sabe del punto de quien mira sobre el eje más cercano, para la etiqueta «Tú · K0+338 · 3,2 m
 * izq. · corte 1,20 m» y la hoja que se abre al tocarla. [k] la abscisa (la que se muestra), [off] la distancia al eje (m;
 * POSITIVA A LA IZQUIERDA, como [ProjectAxis.Station.off]), [axis] y [plan] los nombres del eje y del plano; [on] el eje del
 * proyecto (nulo: un eje dibujado en este esquema); [land] las cotas y la sección (solo con un eje de un LandXML); [partial] se
 * calculó sin las superficies (falta leer el archivo de ese plano); [surface] la superficie del terreno de esos datos.
 * Lo puro se prueba en el PC (`EjeLandXmlTest`).
 */
class MeWhere(val k: Double, val off: Double, val axis: String, val plan: String, val on: ProjectAxis.Axis?, val land: LandQuery.Where?,
              val partial: Boolean, val surface: String?, val warnings: List<String> = emptyList()) {
    /** La etiqueta junto al punto azul. */
    val label: String? get() = PlanMode.meLabel(k, off, land?.cut)

    /** El eje del LandXML (con perfiles y secciones); nulo si el eje no es de un LandXML. */
    val lx: LxAlignment? get() = on?.lx

    /** Lo que falta para dar las cotas, en frases para el usuario (vacío si no falta nada o se está leyendo el plano). */
    fun missing(): List<String> {
        val a = lx ?: return listOf("Este eje es del esquema: las cotas de rasante y de terreno solo salen de un plano LandXML.")
        val w = land
        val out = mutableListOf<String>()
        if (w?.grade == null) out += if (a.design() == null) "El LandXML no trae rasante para este eje." else "La rasante del LandXML no llega a esta abscisa."
        if (w?.ground == null && !partial) out += when {
            surface == null && a.ground() == null -> "El LandXML no trae terreno para este eje (ni superficie ni perfil de terreno)."
            surface != null -> "Estás fuera de la superficie «$surface»" + if (a.ground() == null) "." else " y el perfil de terreno no llega a esta abscisa."
            else -> "El perfil de terreno del LandXML no llega a esta abscisa."
        }
        return out
    }

    companion object {
        /**
         * Dónde está [p] (en el sistema de [s]): sobre los ejes dibujados en [s] y, si no y va sobre el mapa, sobre los del plano
         * LandXML abierto ([plan]) y si no los del proyecto ([project]) (ver [PlanMode.station]). Con un eje de un LandXML, las cotas
         * salen de [dataOf] (los datos de su plano, si ya están) o, si no, solo de su eje (perfiles y secciones, sin superficies).
         * Nulo si no cae sobre ningún eje. Ojo: [off] va positivo a la izquierda (como [ProjectAxis.Station]); en [LandQuery.Where]
         * (`sta.off`) va positivo a la derecha, como en las secciones del LandXML.
         */
        fun of(s: Sketch, p: P, plan: List<ProjectAxis.Axis>, project: List<ProjectAxis.Axis>, dataOf: (ProjectAxis.Axis) -> LandData?): MeWhere? {
            if (!p.x.isFinite() || !p.y.isFinite()) return null
            s.chainage(p)?.takeIf { it.second.within && abs(it.second.off) <= ProjectAxis.MAX_OFF }?.let { (e, c) ->
                return MeWhere(c.k, c.off, e.name.ifBlank { "Eje" }, s.title, null, null, false, null)
            }
            val st = PlanMode.onAxes(s, p, plan, project) ?: return null
            val a = st.axis
            val lx = a.lx; val fit = a.fit
            if (lx == null || fit == null) return MeWhere(st.k, st.off, a.name, a.plan, a, null, false, null)
            val data = dataOf(a)
            val use = data ?: LandData(null, null, "", listOf(lx), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
            // Del sistema del esquema abierto al del plano del eje, y de ahí a las coordenadas del archivo.
            val ll = Proj.inverse(s.crs, p.x, p.y)
            val en = Proj.forward(a.crs, ll[0], ll[1])
            val w = LandQuery.where(use, lx, fit.inverse(P(en[0], en[1])), a.roles)
            return MeWhere(st.k, st.off, a.name, a.plan, a, w, data == null, LandQuery.groundSurface(use, lx, a.roles)?.name, data?.warnings ?: a.warnings)
        }

        /** «3,2 m a la izquierda», «0,4 m a la derecha» o «Sobre el eje» ([off] positiva a la izquierda, a 0,1 m). */
        fun side(off: Double): String {
            val d = abs(off * 10).roundToLong() / 10.0
            return if (d < 0.05) "Sobre el eje" else "${Geom.num(d, 1)} m a la ${if (off > 0) "izquierda" else "derecha"}"
        }

        /**
         * «Sección en la K0+340»: la abscisa de la sección del archivo tal cual; la de una cortada donde estás, redondeada al metro como
         * la fila «Abscisa» (revisión final de la 0.25.0: salía «K0+338» arriba y «K0+338,47» aquí).
         */
        fun sectionTitle(sec: LandQuery.Section, lx: LxAlignment): String {
            val k = lx.shown(sec.sta)
            return "Sección en la " + Geom.abscisa(if (sec.fromFile || !k.isFinite()) k else k.roundToLong().toDouble())
        }

        /** «2.571,35 m»: una cota con puntos de miles y dos decimales. */
        fun elev(z: Double): String = Coords.meters(z) + " m"
    }
}

/** Un dato de una hoja: el nombre a la izquierda, el valor a la derecha y, debajo, de dónde sale ([note]). */
@Composable
internal fun InfoRow(name: String, value: String, note: String? = null) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, Modifier.padding(start = 12.dp).widthIn(max = 200.dp), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/**
 * La hoja «Dónde estás» (0.25.0), al tocar la etiqueta «Tú · K…»: abscisa, desplazamiento, cotas de rasante y de terreno (y de
 * dónde salen), corte o relleno, el eje y el plano, y el dibujo de la sección. [w] nulo: ya no hay abscisa (lejos de los ejes o
 * sin ubicación). [reading]: se están leyendo los datos del plano del eje ([readingPlan]); [error]: no se pudieron leer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhereSheet(w: MeWhere?, reading: Boolean, readingPlan: String, error: String?, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Dónde estás", style = MaterialTheme.typography.titleLarge)
            if (w == null) {
                Text("Sin abscisa: estás a más de ${ProjectAxis.MAX_OFF.toInt()} m de los ejes, o todavía no hay ubicación.",
                    style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("Eje «${w.axis}» · plano «${w.plan.ifBlank { "sin nombre" }}»", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                InfoRow("Abscisa", Geom.abscisa(w.k.roundToLong().toDouble()))
                InfoRow("Desplazamiento", MeWhere.side(w.off))
                val l = w.land
                val lx = w.lx
                l?.grade?.let { g ->
                    val note = if (l.gradeFrom == LandQuery.From.SECTION && l.gradeSta != null && lx != null)
                        "De la sección de diseño de la ${Geom.abscisa(lx.shown(l.gradeSta))}, en tu desplazamiento"
                    else "En el eje, del perfil de la rasante"
                    InfoRow("Cota de rasante", MeWhere.elev(g), note)
                }
                l?.ground?.let { z ->
                    val note = if (l.groundFrom == LandQuery.From.SURFACE) "De la superficie «${l.surface ?: ""}»" else "En el eje, del perfil de terreno"
                    InfoRow("Cota del terreno", MeWhere.elev(z), note)
                }
                l?.cut?.let { c ->
                    val d = abs(c * 100).roundToLong() / 100.0
                    when {
                        d < 0.005 -> InfoRow("Corte o relleno", "En rasante")
                        c > 0 -> InfoRow("Corte", "${Geom.num(d, 2)} m", "El terreno está arriba de la rasante")
                        else -> InfoRow("Relleno", "${Geom.num(d, 2)} m", "El terreno está debajo de la rasante")
                    }
                }
                if (reading) Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Leyendo el plano «${readingPlan.ifBlank { "sin nombre" }}»…", style = MaterialTheme.typography.bodyMedium)
                }
                error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                if (!reading && error == null) for (m in w.missing()) Text(m, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val sec = l?.section
                if (sec != null && lx != null) {
                    Text(MeWhere.sectionTitle(sec, lx), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
                    Text(if (sec.fromFile) "La del LandXML" + (sec.name.takeIf { it.isNotBlank() }?.let { " («$it»)" } ?: "")
                        else "Cortada de la superficie «${sec.surface ?: ""}» (el LandXML no trae secciones cerca)",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // En la sección, «Tú» va en tu desplazamiento (positivo a la derecha) sobre el terreno dibujado (la sección del
                    // archivo puede estar unos metros más allá) o, si no llega, tu terreno o la rasante.
                    SectionView(sec, -w.off, sec.ground?.at(-w.off) ?: l.ground ?: l.grade)
                }
                if (l != null) Text("Las cotas salen del plano, no de la altura del GPS.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Lo que avisó la lectura del plano (topes, partes dañadas): que un eje o una superficie que faltan no pasen callados.
                if (w.warnings.isNotEmpty()) {
                    Text("Avisos al leer el plano", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
                    for (m in w.warnings.take(SHOW_WARNINGS)) Text("• $m", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (w.warnings.size > SHOW_WARNINGS) Text("…y ${w.warnings.size - SHOW_WARNINGS} avisos más.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(onClose, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Cerrar") }
        }
    }
}

/** Cuántos avisos de la lectura del plano se muestran en la hoja (los demás se cuentan). */
private const val SHOW_WARNINGS = 3

/** Escalas verticales que se prueban para que una sección plana se lea (1 = sin exagerar). */
private val EXAG = intArrayOf(50, 20, 10, 5, 2, 1)

/**
 * El dibujo de la sección [sec]: el terreno, el diseño (o el punto de la rasante en el eje), el eje y «Tú» en [me] (m, positivo a
 * la derecha) a la cota [meZ], con la escala vertical exagerada si hace falta y rótulos de cota y desplazamiento. Colores del tema.
 */
@Composable
internal fun SectionView(sec: LandQuery.Section, me: Double, meZ: Double?) {
    val cs = MaterialTheme.colorScheme
    val groundC = cs.tertiary; val designC = cs.primary; val axisC = cs.outline; val gridC = cs.outlineVariant; val youC = cs.secondary
    val tm = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelSmall.copy(color = cs.onSurfaceVariant)
    val youStyle = MaterialTheme.typography.labelMedium.copy(color = cs.onSurface, fontWeight = FontWeight.Bold)
    val g = sec.ground; val d = sec.design
    // Lo que entra en el dibujo.
    val offs = ArrayList<Double>(); val zs = ArrayList<Double>()
    for (line in listOfNotNull(g, d)) for (i in line.off.indices) if (line.off[i].isFinite() && line.z.getOrNull(i)?.isFinite() == true) { offs += line.off[i]; zs += line.z[i] }
    offs += 0.0
    sec.gradeZ?.takeIf { it.isFinite() }?.let { zs += it }
    if (me.isFinite()) offs += me
    meZ?.takeIf { it.isFinite() }?.let { zs += it }
    if (zs.isEmpty()) return
    val oMin = floor(offs.min()) - 1; val oMax = ceil(offs.max()) + 1
    var zMin = zs.min(); var zMax = zs.max()
    if (zMax - zMin < 0.5) { val c = (zMin + zMax) / 2; zMin = c - 0.25; zMax = c + 0.25 }
    Canvas(Modifier.fillMaxWidth().height(210.dp).semantics { contentDescription = "Dibujo de la sección transversal" }) {
        val padL = 64.dp.toPx(); val padR = 8.dp.toPx(); val padT = 18.dp.toPx(); val padB = 18.dp.toPx()
        val w = size.width - padL - padR; val h = size.height - padT - padB
        if (w <= 0f || h <= 0f) return@Canvas
        var sx = w / (oMax - oMin)
        val ex = EXAG.firstOrNull { (zMax - zMin) * sx * it <= h } ?: 1
        var sy = sx * ex
        // Una sección muy empinada no cabe ni sin exagerar: se angosta.
        if ((zMax - zMin) * sy > h) { sy = h / (zMax - zMin); sx = sy }
        val left = padL + (w - (oMax - oMin) * sx).toFloat() / 2
        val top = padT + (h - (zMax - zMin) * sy).toFloat() / 2
        fun x(o: Double) = (left + (o - oMin) * sx).toFloat()
        fun y(z: Double) = (top + (zMax - z) * sy).toFloat()
        // Rótulos de cota arriba y abajo, con su línea.
        for (z in listOf(zMax, zMin)) {
            drawLine(gridC, Offset(padL, y(z)), Offset(size.width - padR, y(z)), 1.dp.toPx())
            val t = tm.measure(Coords.meters(z), small)
            drawText(t, topLeft = Offset(padL - t.size.width - 4.dp.toPx(), y(z) - t.size.height / 2f))
        }
        // Desplazamientos abajo (en valor absoluto: la izquierda y la derecha van rotuladas debajo del dibujo).
        val step = Geom.nice((oMax - oMin) / 5)
        var o = ceil(oMin / step) * step
        while (o <= oMax + 1e-9) {
            val t = tm.measure(Geom.numShort(abs(o)), small)
            drawText(t, topLeft = Offset(x(o) - t.size.width / 2f, size.height - t.size.height.toFloat()))
            o += step
        }
        // El eje, punteado.
        drawLine(axisC, Offset(x(0.0), padT), Offset(x(0.0), size.height - padB), 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx())))
        fun line(l: LandQuery.Line, c: Color, width: Float) {
            val path = Path()
            var pen = false
            for (i in l.off.indices) {
                val z = l.z.getOrNull(i) ?: Double.NaN
                if (!z.isFinite() || !l.off[i].isFinite()) { pen = false; continue }
                if (pen) path.lineTo(x(l.off[i]), y(z)) else path.moveTo(x(l.off[i]), y(z))
                pen = true
            }
            drawPath(path, c, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        g?.let { line(it, groundC, 2.dp.toPx()) }
        d?.let { line(it, designC, 2.5.dp.toPx()) }
        if (d == null) sec.gradeZ?.takeIf { it.isFinite() }?.let { drawCircle(designC, 4.dp.toPx(), Offset(x(0.0), y(it))) }
        if (me.isFinite() && meZ != null && meZ.isFinite()) {
            val c = Offset(x(me), y(meZ))
            drawCircle(cs.surface, 7.5.dp.toPx(), c)
            drawCircle(youC, 6.dp.toPx(), c)
            val t = tm.measure("Tú", youStyle)
            drawText(t, topLeft = Offset(c.x - t.size.width / 2f, max(0f, c.y - 8.dp.toPx() - t.size.height)))
        }
        if (ex > 1) {
            val t = tm.measure("Escala vertical ×$ex", small)
            drawText(t, topLeft = Offset(size.width - padR - t.size.width, 0f))
        }
    }
    Row(Modifier.fillMaxWidth()) {
        Text("← Izquierda", Modifier.weight(1f).padding(start = 64.dp), style = small)
        Text("Derecha →", style = small)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (g != null) LegendKey(groundC, "Terreno")
        if (d != null || sec.gradeZ != null) LegendKey(designC, if (d != null) "Diseño" else "Rasante", dot = d == null)
        if (meZ != null) LegendKey(youC, "Tú", dot = true)
    }
}

/** Una muestra de la convención del dibujo: una raya (o un punto) del color [c] y su nombre. */
@Composable
internal fun LegendKey(c: Color, name: String, dot: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(if (dot) 10.dp else 16.dp, if (dot) 10.dp else 3.dp).background(c, if (dot) CircleShape else RectangleShape))
        Spacer(Modifier.width(6.dp))
        Text(name, style = MaterialTheme.typography.labelMedium)
    }
}

/** La hoja chica de lo tocado en un plano LandXML en «solo ver» (0.25.0): [LandPick.Hit.title] y sus datos. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TapSheet(hit: LandPick.Hit, changed: Boolean, onAxis: (Int) -> Unit, onEdit: (LandTarget) -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(hit.title, style = MaterialTheme.typography.titleLarge)
            if (changed) Text("Modificado en BuildLog", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
            for ((k, v) in hit.rows) InfoRow(k, v)
            hit.axis?.let { i -> FilledTonalButton({ onAxis(i) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Perfil y secciones") } }
            hit.edit?.let { t -> OutlinedButton({ onEdit(t) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (t is LandTarget.Surf) "Cambiar la cota" else "Cambiar datos") } }
            TextButton(onClose, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Cerrar") }
        }
    }
}

/**
 * Cuánto (m, en coordenadas del archivo del plano) alrededor de un toque se busca lo tocado: 24 dp a la escala de ahora ([dp]
 * píxeles por dp, [ppm] píxeles por metro del esquema) pasados al archivo ([fitScale]: metros del esquema por metro del archivo).
 */
internal fun tapTol(dp: Float, ppm: Double, fitScale: Double): Double = (24.0 * dp / ppm / fitScale).let { if (it.isFinite() && it > 0) min(it, 1e6) else 1.0 }
