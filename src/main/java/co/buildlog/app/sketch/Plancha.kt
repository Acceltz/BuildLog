package co.buildlog.app.sketch

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

/** Datos del rótulo (marquilla) del plano. Los primeros siete son los de la 0.16. */
data class Sheet(
    val title: String, val project: String, val date: String, val author: String, val crs: String, val items: List<String>, val north: Boolean,
    val plan: PlanInfo = PlanInfo(),
    /** La empresa de Configuración › Empresa (contratista si el plano no dice otro). */
    val company: String = "",
    /** Cargo y matrícula de quien lo elabora. */
    val role: String = "",
    /** Abscisas de los ejes: «K0+000 a K0+120». */
    val stations: String = "",
    val cuts: List<Cut> = emptyList(),
    /** Capas que usa el dibujo (para las convenciones). */
    val layers: List<Layer> = emptyList(),
    /** Borrador (etapa 2, [PlanIssue]): el rótulo dice «BORRADOR» y no lleva número de revisión. */
    val draft: Boolean = false,
)

/** El plano armado: hoja, escala 1:[scale], si cupo en la serie usual ([fits]), la hoja y el área del dibujo en metros del dibujo. */
data class Plan(val paper: Paper, val scale: Int, val fits: Boolean, val frame: Box, val area: Box, val prims: List<Prim>)

/**
 * El plano en una hoja (tarea 1.7): marco con márgenes de la NTC-ISO 5457 (20 mm a la izquierda, 10 en los demás), a la derecha
 * una franja con convenciones, medidas y el rótulo; abajo, si hay, la franja de cortes; el dibujo centrado a la escala de la
 * serie usual que lo deje caber; sobre el mapa, norte y cruces de coordenadas con su Este y Norte. Todo se arma en milímetros
 * del papel y se pasa a metros del dibujo: el dibujo no se mueve (sus coordenadas son las reales) y la hoja va a su alrededor.
 */
object Plancha {
    /** Escalas usuales (ISO 5455): la mayor que deje caber el dibujo. */
    val SCALES = intArrayOf(20, 50, 100, 200, 500, 1000, 2000, 5000)
    const val NOTE = "Esquema de campo. Medidas en metros. No reemplaza los planos de diseño aprobados."
    private const val LEFT = 20.0
    private const val M = 10.0
    /** Grosor del marco al imprimir (mm), NTC-ISO 5457; el borde de la hoja y las rayas del rótulo van delgados. */
    const val FRAME = 0.7
    private val LAY = Layers.MARQUILLA

    /** Tamaño de las letras y de la franja del rótulo según la hoja. */
    fun unit(p: Paper) = when (p) { Paper.CARTA, Paper.OFICIO, Paper.A4 -> 1.0; Paper.MEDIO -> 1.6; Paper.PLIEGO -> 2.0 }

    /** Escala 1:n para que [bw] × [bh] m quepan en [aw] × [ah] mm (con un 10 % de aire); fuera de la serie, la redonda que sirva y falso. */
    fun scale(bw: Double, bh: Double, aw: Double, ah: Double): Pair<Int, Boolean> {
        val need = max(bw * 1000 / (aw * 0.9), bh * 1000 / (ah * 0.9))
        SCALES.firstOrNull { it >= need * (1 - 1e-9) }?.let { return it to true }
        return Geom.niceUp(need).roundToLong().coerceAtMost(Int.MAX_VALUE.toLong()).toInt() to false
    }

    /** Partir [s] en renglones que quepan en [maxW] con letras de [h] (el mismo ancho que [Shapes.textW]). */
    fun wrap(s: String, h: Double, maxW: Double): List<String> {
        val cap = max(4, (maxW / (h * 0.85)).toInt())
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (w0 in s.split(' ').filter { it.isNotEmpty() }) {
            var w = w0
            while (w.length > cap) {
                if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
                out += w.take(cap); w = w.drop(cap)
            }
            if (w.isEmpty()) continue
            if (cur.isEmpty()) cur.append(w)
            else if (cur.length + 1 + w.length <= cap) cur.append(' ').append(w)
            else { out += cur.toString(); cur.clear(); cur.append(w) }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out.ifEmpty { listOf("") }
    }

    fun layout(sh: Sheet, drawing: Box?): Plan {
        val paper = Paper.of(sh.plan.paper)
        val u = unit(paper)
        val w = paper.w; val h = paper.h
        val strip = 72 * u
        val band = if (sh.cuts.isEmpty()) 0.0 else 46 * u
        val ax0 = LEFT; val ax1 = w - M - strip; val ay0 = M + band; val ay1 = h - M
        val d = drawing ?: Box(0.0, 0.0, 20.0, 20.0)
        val (n, fits) = scale(max(d.w, 1.0), max(d.h, 1.0), ax1 - ax0, ay1 - ay0)
        val k = n / 1000.0
        val c = d.center
        val ox = c.x - (ax0 + ax1) / 2 * k
        val oy = c.y - (ay0 + ay1) / 2 * k
        val out = ArrayList<Prim>()
        // La hoja, el marco, la franja del rótulo y la de los cortes.
        out += rect(0.0, 0.0, w, h)
        out += rect(LEFT, M, w - M, h - M).copy(weight = FRAME)
        out += PLine(LAY, listOf(P(ax1, M), P(ax1, h - M)))
        if (band > 0) {
            out += PLine(LAY, listOf(P(ax0, ay0), P(ax1, ay0)))
            out += cuts(sh.cuts, ax0, M, ax1, ay0, u)
        }
        if (sh.north) {
            out += grid(ox, oy, k, ax0, ay0, ax1, ay1, u)
            out += north(ax1 - 8 * u, ay1 - 17 * u, u)
        }
        val rot = rotulo(sh, n, fits, paper, ax1, w - M, k, u)
        val top = M + rot.second
        out += rot.first.map { move(it, 0.0, top) }
        out += legend(sh, ax1, w - M, h - M, top + 4 * u, u)
        val world = out.map { p -> toWorld(p, ox, oy, k) }
        return Plan(paper, n, fits, Box(ox, oy, ox + w * k, oy + h * k), Box(ox + ax0 * k, oy + ay0 * k, ox + ax1 * k, oy + ay1 * k), world)
    }

    private fun rect(x0: Double, y0: Double, x1: Double, y1: Double, lay: Layer = LAY) =
        PLine(lay, listOf(P(x0, y0), P(x1, y0), P(x1, y1), P(x0, y1)), closed = true)

    private fun move(p: Prim, dx: Double, dy: Double): Prim = when (p) {
        is PLine -> p.copy(pts = p.pts.map { P(it.x + dx, it.y + dy) })
        is PText -> p.copy(at = P(p.at.x + dx, p.at.y + dy))
        is PCircle -> p.copy(c = P(p.c.x + dx, p.c.y + dy))
    }

    private fun toWorld(p: Prim, ox: Double, oy: Double, k: Double): Prim = when (p) {
        is PLine -> p.copy(pts = p.pts.map { P(ox + it.x * k, oy + it.y * k) })
        is PText -> p.copy(at = P(ox + p.at.x * k, oy + p.at.y * k), h = p.h * k)
        is PCircle -> p.copy(c = P(ox + p.c.x * k, oy + p.c.y * k), r = p.r * k)
    }

    /** «4.879.500»: coordenadas con punto de miles, como se leen en los planos de Colombia. */
    fun coord(v: Double): String = String.format(java.util.Locale.US, "%,d", v.roundToLong()).replace(',', '.')

    /** Cruces de coordenadas cada tanto redondo (unos 4 cm en el papel), con su Este abajo y su Norte a la izquierda. */
    private fun grid(ox: Double, oy: Double, k: Double, ax0: Double, ay0: Double, ax1: Double, ay1: Double, u: Double): List<Prim> {
        val lay = Layers.GRILLA
        val step = Geom.nice(40 * u * k)
        val out = ArrayList<Prim>()
        val t = 1.5 * u
        val arm = 1.5 * u
        val xs = generateSequence(ceil((ox + (ax0 + 3 * u) * k) / step) * step) { it + step }.takeWhile { it <= ox + (ax1 - 3 * u) * k }.toList()
        val ys = generateSequence(ceil((oy + (ay0 + 3 * u) * k) / step) * step) { it + step }.takeWhile { it <= oy + (ay1 - 3 * u) * k }.toList()
        for (x in xs) for (y in ys) {
            val px = (x - ox) / k; val py = (y - oy) / k
            // Sin cruces encima de los letreros de abajo y de la izquierda.
            if (py < ay0 + 6 * u || px < ax0 + 6 * u) continue
            out += PLine(lay, listOf(P(px - arm, py), P(px + arm, py)))
            out += PLine(lay, listOf(P(px, py - arm), P(px, py + arm)))
        }
        for (x in xs) {
            val px = (x - ox) / k
            out += PLine(lay, listOf(P(px, ay0), P(px, ay0 + u)))
            if (px > ax0 + 14 * u && px < ax1 - 10 * u) out += PText(lay, P(px, ay0 + 2.2 * u), t, "E " + coord(x))
        }
        for (y in ys) {
            val py = (y - oy) / k
            out += PLine(lay, listOf(P(ax0, py), P(ax0 + u, py)))
            if (py > ay0 + 14 * u && py < ay1 - 10 * u) out += PText(lay, P(ax0 + 2.2 * u, py), t, "N " + coord(y), 90.0)
        }
        return out
    }

    /** Flecha del norte (de la cuadrícula del sistema de coordenadas). */
    private fun north(x: Double, y: Double, u: Double) = listOf(
        PLine(LAY, listOf(P(x, y), P(x, y + 9 * u))),
        PLine(LAY, listOf(P(x - 2.5 * u, y + 5.5 * u), P(x, y + 9 * u), P(x + 2.5 * u, y + 5.5 * u))),
        PText(LAY, P(x, y + 12 * u), 3 * u, "N"),
    )

    /** Escribe de arriba hacia abajo en una columna: renglones partidos, rayas entre casillas. [y] baja desde 0. */
    private class Col(val x0: Double, val x1: Double, val u: Double) {
        val out = ArrayList<Prim>()
        var y = 0.0
        val pad = 1.5 * u
        fun lines(s: String, h: Double, center: Boolean = false, lay: Layer = LAY): Int {
            val ls = wrap(s, h, x1 - x0 - 2 * pad)
            for (l in ls) {
                y -= h * 1.6
                out += if (center) PText(lay, P((x0 + x1) / 2, y + h * 0.8), h, l) else PText(lay, P(x0 + pad, y + h * 0.4), h, l, center = false)
            }
            return ls.size
        }
        fun cell(body: Col.() -> Unit) {
            y -= pad * 0.5
            body()
            y -= pad * 0.6
            out += PLine(LAY, listOf(P(x0, y), P(x1, y)))
        }
        /** Raya para firmar, con «Firma» debajo. */
        fun sign() {
            y -= 5 * u
            out += PLine(LAY, listOf(P(x0 + pad, y), P(x0 + (x1 - x0) * 0.62, y)))
            out += PText(LAY, P(x0 + (x1 - x0) * 0.64, y), 1.2 * u, "Firma", center = false)
        }
    }

    /** El rótulo (los 13 campos de la investigación, carpetas-y-planos.md B.4), con su alto. Arriba en y = 0, hacia abajo. */
    private fun rotulo(sh: Sheet, n: Int, fits: Boolean, paper: Paper, x0: Double, x1: Double, k: Double, u: Double): Pair<List<Prim>, Double> {
        val p = sh.plan
        val t = 1.8 * u
        // La chica (cargo, revisiones y notas) también de 1,8 mm, el mínimo de la ISO 3098 / NTC 1782 (etapa 3.5; antes 1,5).
        val ts = 1.8 * u
        val c = Col(x0, x1, u)
        c.out += PLine(LAY, listOf(P(x0, 0.0), P(x1, 0.0)))
        if (p.entity.isNotBlank()) c.cell { lines(p.entity, 2.2 * u) }
        c.cell {
            lines("Proyecto: " + sh.project.ifBlank { "—" } + if (p.code.isNotBlank()) " (${p.code})" else "", t)
            if (p.contract.isNotBlank()) lines("Contrato No. " + p.contract, t)
        }
        val contractor = p.contractor.ifBlank { sh.company }
        if (contractor.isNotBlank() || p.supervisor.isNotBlank()) c.cell {
            if (contractor.isNotBlank()) lines("Contratista: $contractor", t)
            if (p.supervisor.isNotBlank()) lines("Interventoría: " + p.supervisor, t)
        }
        c.cell { lines(sh.title.ifBlank { "Esquema" }.take(80), 3.0 * u) }
        val loc = listOf(p.location, sh.stations).filter { it.isNotBlank() }.joinToString(" · ")
        if (loc.isNotBlank()) c.cell { lines("Localización: $loc", t) }
        c.cell { lines(if (sh.draft) Purpose.DRAFT.text else Purpose.of(p.purpose).text, 3.2 * u, center = true) }
        c.cell {
            lines("Plano No. ${p.number.ifBlank { "—" }} · ${if (sh.draft) "Borrador" else "Rev ${p.rev}"} · Plancha 1 de 1", t)
            lines("Fecha: " + sh.date, t)
        }
        c.cell {
            lines(if (fits) "Escala 1:$n (imprimir al 100 % en ${paper.short})"
                else "Escala 1:$n: no cabe a 1:5000 en ${paper.short}, usa una hoja más grande", t)
            lines("Escala gráfica:", t)
            bar(this, k, u)
        }
        c.cell { lines("Coordenadas: " + sh.crs, t) }
        c.cell {
            lines("Elaborado por: " + sh.author.ifBlank { "—" }, t)
            if (sh.role.isNotBlank()) lines(sh.role, ts)
            sign()
        }
        c.cell { lines("Revisado por: " + p.reviewer, t); sign() }
        c.cell { lines("Aprobado por: " + p.approver, t); sign() }
        c.cell { revisions(this, sh, ts) }
        c.cell {
            lines("Notas:", t)
            lines(NOTE, ts)
            for (s in p.notes.take(3)) lines(s, ts)
        }
        return c.out to -c.y
    }

    /** Escala gráfica: barra de 4 tramos alternados, de unos 4 cm, con «0», la mitad y el largo. */
    private fun bar(c: Col, k: Double, u: Double) {
        val t = 1.8 * u
        val lenW = Geom.nice(40 * u * k)
        val len = lenW / k
        val bh = 1.1 * u
        c.y -= 2.2 * u
        val bx = c.x0 + c.pad
        val by = c.y
        c.out += PLine(LAY, listOf(P(bx, by), P(bx + len, by), P(bx + len, by + bh), P(bx, by + bh)), closed = true)
        for (i in 1..3) c.out += PLine(LAY, listOf(P(bx + len * i / 4, by), P(bx + len * i / 4, by + bh)))
        for (i in listOf(0, 2)) c.out += PLine(LAY, listOf(P(bx + len * i / 4, by + bh / 2), P(bx + len * (i + 1) / 4, by + bh / 2)))
        c.out += PText(LAY, P(bx, by - t * 0.8), t * 0.7, "0")
        c.out += PText(LAY, P(bx + len / 2, by - t * 0.8), t * 0.7, Geom.numShort(lenW / 2))
        c.out += PText(LAY, P(bx + len + t * 0.5, by), t * 0.8, Geom.numShort(lenW) + " m", center = false)
        c.y -= 2.6 * u
    }

    /**
     * Tabla de revisiones (las últimas 3): Rev · Fecha · Descripción. Sin revisiones, la primera emisión; en un borrador que
     * nunca se emitió, «Sin emitir».
     */
    private fun revisions(c: Col, sh: Sheet, t: Double) {
        val u = c.u
        val revs = sh.plan.revs.takeLast(3).ifEmpty { if (sh.draft) emptyList() else listOf(Rev(1, sh.date, "Primera emisión")) }
        val xr = c.x0 + c.pad; val xf = xr + 7 * u; val xd = xf + 18 * u
        val maxD = max(4, ((c.x1 - c.pad - xd) / (t * 0.85)).toInt())
        fun row(a: String, b: String, d: String) {
            c.y -= t * 1.6
            val yb = c.y + t * 0.4
            c.out += PText(LAY, P(xr, yb), t, a, center = false)
            c.out += PText(LAY, P(xf, yb), t, b, center = false)
            c.out += PText(LAY, P(xd, yb), t, if (d.length > maxD) d.take(maxD - 1) + "…" else d, center = false)
        }
        row("Rev", "Fecha", "Descripción")
        c.out += PLine(LAY, listOf(P(c.x0 + c.pad, c.y), P(c.x1 - c.pad, c.y)))
        for (r in revs) row(r.n.toString(), r.date, r.desc)
        if (revs.isEmpty()) row("—", "—", "Sin emitir")
    }

    private val NAMES = mapOf(
        "LINEA" to "Línea", "ALINEAMIENTO" to "Eje (alineamiento)", "ABSCISADO" to "Abscisado", "CALZADA_BORDE" to "Borde de calzada",
        "CALZADA_EJE" to "Eje de calzada", "CALZADA_CARRIL" to "División de carriles", "BERMA" to "Berma", "ANDEN" to "Andén",
        "RECTANGULO" to "Rectángulo", "PUNTO" to "Punto", "COTA" to "Cota", "ZAPATA" to "Zapata", "COLUMNA" to "Columna", "VIGA" to "Viga",
        "PEDESTAL" to "Pedestal", "CAJA" to "Caja o pozo",
    )

    /** Arriba de la franja: convenciones (las capas que usa el dibujo) y las medidas, hasta donde empieza el rótulo ([bottom]). */
    private fun legend(sh: Sheet, x0: Double, x1: Double, top: Double, bottom: Double, u: Double): List<Prim> {
        val t = 1.8 * u
        val ts = 1.5 * u
        val c = Col(x0, x1, u)
        val room = top - bottom
        val used = Layers.ALL.filter { l -> l.name in NAMES && sh.layers.any { it.name == l.name } }
        if (used.isNotEmpty()) {
            c.lines("Convenciones", t)
            for (l in used) {
                if (-c.y + ts * 1.7 > room) break
                c.y -= ts * 1.7
                val yc = c.y + ts * 0.85
                val sx = c.x0 + c.pad
                c.out += if (l.name == "PUNTO") PCircle(l, P(sx + 4 * u, yc), 0.8 * u) else PLine(l, listOf(P(sx, yc), P(sx + 8 * u, yc)))
                c.out += PText(LAY, P(sx + 11 * u, yc - ts * 0.5), ts, NAMES.getValue(l.name), center = false)
            }
            c.y -= c.pad
        }
        if (sh.items.isNotEmpty() && -c.y + t * 1.6 * 2 <= room) {
            c.lines("Medidas", t)
            for ((i, s) in sh.items.withIndex()) {
                val need = wrap(s, ts, x1 - x0 - 2 * c.pad).size * ts * 1.6
                val left = sh.items.size - i
                if (-c.y + need + (if (left > 1) ts * 1.6 else 0.0) > room) { c.lines("… y $left más", ts); break }
                c.lines(s, ts)
            }
        }
        return c.out.map { move(it, 0.0, top) }
    }

    /** La franja de cortes: una casilla por corte, con su título y su escala. Si no caben todos, la última dice cuántos faltan. */
    private fun cuts(list: List<Cut>, x0: Double, y0: Double, x1: Double, y1: Double, u: Double): List<Prim> {
        val out = ArrayList<Prim>()
        val ts = 1.5 * u
        val pad = 1.5 * u
        val most = max(1, ((x1 - x0) / (50 * u)).toInt())
        val shown = if (list.size <= most) list else list.take(most - 1)
        val cells = if (list.size <= most) list.size else most
        val cw = minOf((x1 - x0) / cells, 95 * u)
        for (i in 0 until cells) {
            val cx0 = x0 + i * cw; val cx1 = cx0 + cw
            if (i > 0) out += PLine(LAY, listOf(P(cx0, y0), P(cx0, y1)))
            val col = Col(cx0, cx1, u)
            col.y = y1
            if (i >= shown.size) {
                col.y -= pad
                col.lines("y ${list.size - shown.size} cortes más: no caben en esta hoja (usa una más grande)", ts, lay = Layers.CORTE)
                out += col.out
                continue
            }
            val cut = shown[i]
            col.y -= pad * 0.5
            col.lines(cut.title, ts, lay = Layers.CORTE)
            val scaleY = col.y - ts * 1.6
            val (fig, n) = Cortes.draw(cut, cx0 + pad, y0 + pad, cx1 - pad, scaleY - pad, ts)
            out += col.out
            out += PText(Layers.CORTE, P(cx0 + pad, scaleY + ts * 0.4), ts * 0.9, "Escala 1:$n", center = false)
            out += fig
        }
        return out
    }
}

/**
 * La marquilla del esquema: los datos del rótulo ([sheet]) y el plano completo alrededor del dibujo ([prims], [withSheet]).
 * Desde la 0.17 es la hoja entera ([Plancha]); antes era una caja debajo del dibujo.
 */
object Marquilla {
    fun sheet(s: Sketch, author: String, date: String, company: String = "", role: String = "", draft: Boolean = false): Sheet {
        val axes = s.els.filter { it.kind == Kind.AXIS && Geom.clean(it.pts).size >= 2 }
        val stations = if (axes.isEmpty()) "" else {
            val a = axes.minOf { it.k0 }
            val b = axes.maxOf { it.k0 + Geom.length(Curves.of(it)) }
            "${Geom.abscisa(a)} a ${Geom.abscisa(b)}"
        }
        return Sheet(
            s.title, s.project, date, author,
            if (s.geo) s.crs.label() + ", en metros" else "Coordenadas locales (metros)",
            // La abscisa: la escrita a mano; en los estructurales, si no hay, la calculada sobre el eje.
            s.els.mapNotNull { Shapes.describe(it, if (it.kind.structural) s.station(it) else it.ks) }, s.geo,
            s.plan, company, role, stations, Cortes.of(s), Shapes.all(s).map { it.layer }.distinct(), draft,
        )
    }

    fun plan(sh: Sheet, drawing: Box?) = Plancha.layout(sh, drawing)

    fun prims(sh: Sheet, drawing: Box?): List<Prim> = plan(sh, drawing).prims

    /** Dibujo y plano juntos (para el DXF y la imagen): primero el dibujo, igual que siempre. */
    fun withSheet(s: Sketch, sh: Sheet, tag: Boolean = false): List<Prim> {
        val draw = Shapes.all(s, tag)
        return draw + prims(sh, Shapes.box(draw))
    }
}
