package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Recorte del plano recibido (etapa 6.2): la figura que tocó el usuario, en coordenadas del plano (así se mueve con él al
 * reubicarlo). [cloud]: el borde es una nube (arcos hacia afuera); si no, lados rectos (rectángulo o polígono).
 */
data class PlanClip(val pts: List<P>, val cloud: Boolean)

/** Solo lo de adentro del recorte va al mapa: las líneas se cortan en el borde; los puntos y los textos quedan si su punto está adentro. */
object PlanCut {
    /** Puntas como máximo (más que esto no se toca a mano). */
    const val MAX_PTS = 200
    /** Arcos de la nube en todo el borde (más o menos) y cuánto se abomba cada uno (flecha / cuerda). */
    private const val BUMPS = 36
    private const val BULGE = 0.3
    /** Tramos rectos de cada arco. */
    private const val SEG = 8

    /** Área con signo de las puntas [p] (positiva si van contra el reloj). */
    fun area(p: List<P>): Double {
        var a = 0.0
        for (i in p.indices) { val q = p[i]; val r = p[(i + 1) % p.size]; a += q.x * r.y - r.x * q.y }
        return a / 2
    }

    /** El borde del recorte (x, y, x, y…; cerrado: el último lado vuelve al primero). En la nube, cada arco en tramos cortos. */
    fun outline(c: PlanClip): DoubleArray {
        val p = c.pts
        val n = p.size
        if (!c.cloud) return DoubleArray(2 * n) { if (it % 2 == 0) p[it / 2].x else p[it / 2].y }
        var per = 0.0
        for (i in 0 until n) per += hypot(p[(i + 1) % n].x - p[i].x, p[(i + 1) % n].y - p[i].y)
        val target = per / BUMPS
        // Afuera: a la derecha de cada lado si las puntas van contra el reloj, a la izquierda si van con él.
        val sign = if (area(p) >= 0) 1.0 else -1.0
        val out = DArr(n * SEG * 4)
        for (i in 0 until n) {
            val a = p[i]; val b = p[(i + 1) % n]
            val dx = b.x - a.x; val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len < 1e-12 || target <= 0) continue
            val k = max(1, (len / target).roundToInt())
            val nx = sign * dy / len; val ny = -sign * dx / len
            val s = BULGE * len / k
            for (j in 0 until k) {
                val ax = a.x + dx * j / k; val ay = a.y + dy * j / k
                val bx = a.x + dx * (j + 1) / k; val by = a.y + dy * (j + 1) / k
                // Curva de Bézier con el punto de control al doble de la flecha: la punta del arco queda a [s] de la cuerda.
                val cx = (ax + bx) / 2 + nx * 2 * s; val cy = (ay + by) / 2 + ny * 2 * s
                for (q in 0 until SEG) {
                    val t = q.toDouble() / SEG; val u = 1 - t
                    out.add(u * u * ax + 2 * u * t * cx + t * t * bx); out.add(u * u * ay + 2 * u * t * cy + t * t * by)
                }
            }
        }
        return out.a.copyOf(out.n)
    }

    /**
     * [d] con solo lo que queda dentro del polígono [poly] (de [outline]). Las capas son las mismas, con lo que les queda contado.
     * Cada pedazo conserva el estilo de su polilínea (0.24.0); un relleno o una tapa de fondo que el borde corta queda solo con sus
     * bordes de adentro (como antes de la 0.24.0), y sus islas con él.
     */
    fun cut(d: DxfDrawing, poly: DoubleArray): DxfDrawing {
        val g = Poly(poly)
        val counts = IntArray(d.layers.size)
        val ls = d.lines
        val xy = DArr(); val start = IArr(); val lay = IArr(); val rgb = IArr(); val sty = IArr()
        val wide = if (ls.wide == null) null else FloatArrayBuilder()
        // Cuántos pedazos van antes de cada polilínea (para el orden de los textos).
        val before = IntArray(ls.count + 1)
        // El relleno de ahora: dónde empiezan sus pedazos y si el borde lo cortó.
        var groupMark = 0
        var brokenFill = false
        for (i in 0 until ls.count) {
            before[i] = lay.n
            val st = ls.style(i)
            val mark = lay.n
            var whole = true
            var open = false
            for (k in ls.start[i] until ls.start[i + 1] - 1) {
                val ax = ls.xy[2 * k]; val ay = ls.xy[2 * k + 1]; val bx = ls.xy[2 * k + 2]; val by = ls.xy[2 * k + 3]
                if (g.away(ax, ay, bx, by)) { open = false; whole = false; continue }
                val nt = g.hits(ax, ay, bx, by)
                if (nt > 0) whole = false
                var prev = 0.0
                for (q in 0..nt) {
                    val t = if (q < nt) g.ts[q] else 1.0
                    if (t - prev <= 1e-12 && nt > 0) { prev = t; continue }
                    val m = (prev + t) / 2
                    if (g.inside(ax + (bx - ax) * m, ay + (by - ay) * m)) {
                        val ex = ax + (bx - ax) * t; val ey = ay + (by - ay) * t
                        if (!open) {
                            start.add(xy.n / 2); lay.add(ls.layer[i]); rgb.add(ls.rgb[i]); sty.add(st); wide?.add(ls.wide(i))
                            if (ls.layer[i] in counts.indices) counts[ls.layer[i]]++
                            xy.add(ax + (bx - ax) * prev); xy.add(ay + (by - ay) * prev)
                            open = true
                        }
                        xy.add(ex); xy.add(ey)
                    } else { open = false; whole = false }
                    prev = t
                }
            }
            // Un relleno cortado (o la isla de uno cortado) queda como borde. Una tapa de fondo cortada no: no se ve (sin relleno ni
            // borde; revisión final: salía su marco).
            if (LineStyle.has(st, LineStyle.FILL)) {
                val join = LineStyle.has(st, LineStyle.JOIN)
                if (!join) { groupMark = mark; brokenFill = false }
                val left = if (LineStyle.has(st, LineStyle.WIPEOUT)) LineStyle.NOLINE else 0
                if (!brokenFill && (!whole || lay.n - mark != 1)) {
                    // Cortado: todo el relleno (el borde y las islas que ya pasaron) queda de borde.
                    brokenFill = true
                    for (q in groupMark until mark) sty.a[q] = (sty.a[q] and LineStyle.FLAGS.inv()) or left
                }
                if (brokenFill) for (q in mark until lay.n) sty.a[q] = (st and LineStyle.FLAGS.inv()) or left
            }
        }
        before[ls.count] = lay.n
        start.add(xy.n / 2)
        val ps = d.points
        val pxy = DArr(); val play = IArr(); val prgb = IArr()
        for (i in 0 until ps.count) {
            val x = ps.xy[2 * i]; val y = ps.xy[2 * i + 1]
            if (!g.inside(x, y)) continue
            pxy.add(x); pxy.add(y); play.add(ps.layer[i]); prgb.add(ps.rgb[i])
            if (ps.layer[i] in counts.indices) counts[ps.layer[i]]++
        }
        val texts = d.texts.filter { t -> g.inside(t.x, t.y).also { if (it && t.layer in counts.indices) counts[t.layer]++ } }
            .map { t -> if (t.order !in 0..ls.count) t else DxfText(t.x, t.y, t.h, t.rot, t.s, t.layer, t.rgb, t.ha, t.va, before[t.order], t.wf, t.span, t.line) }
        // Las imágenes, enteras, si su centro queda adentro (0.27.0).
        val pics = d.pics.filter { q -> g.inside(q.ox + (q.ux + q.vx) / 2, q.oy + (q.uy + q.vy) / 2).also { if (it && q.layer in counts.indices) counts[q.layer]++ } }
            .map { q -> if (q.order !in 0..ls.count) q else PlanPic(q.data, q.ox, q.oy, q.ux, q.uy, q.vx, q.vy, q.layer, before[q.order]) }
        val layers = d.layers.mapIndexed { i, l -> DxfLayer(l.name, l.rgb, l.off, l.frozen).also { it.count = counts[i] } }
        return DxfDrawing(layers, Polys(xy.a.copyOf(xy.n), start.a.copyOf(start.n), lay.a.copyOf(lay.n), rgb.a.copyOf(rgb.n), lay.n,
            if (ls.styles == null) null else sty.a.copyOf(sty.n), wide?.toArray()),
            Pts(pxy.a.copyOf(pxy.n), play.a.copyOf(play.n), prgb.a.copyOf(prgb.n), play.n), texts, d.info, d.geo, linetypes = d.linetypes, land = d.land, pics = pics, sheets = d.sheets)
    }

    /** Si algo de [d] queda dentro de [poly] (para no aceptar un recorte vacío). Sale con lo primero que encuentra. */
    fun anyInside(d: DxfDrawing, poly: DoubleArray): Boolean {
        val g = Poly(poly)
        for (i in 0 until d.points.count) if (g.inside(d.points.xy[2 * i], d.points.xy[2 * i + 1])) return true
        for (t in d.texts) if (g.inside(t.x, t.y)) return true
        for (q in d.pics) if (g.inside(q.ox + (q.ux + q.vx) / 2, q.oy + (q.uy + q.vy) / 2)) return true
        val ls = d.lines
        for (i in 0 until ls.count) for (k in ls.start[i] until ls.start[i + 1] - 1) {
            val ax = ls.xy[2 * k]; val ay = ls.xy[2 * k + 1]; val bx = ls.xy[2 * k + 2]; val by = ls.xy[2 * k + 3]
            if (g.away(ax, ay, bx, by)) continue
            val nt = g.hits(ax, ay, bx, by)
            var prev = 0.0
            for (q in 0..nt) {
                val t = if (q < nt) g.ts[q] else 1.0
                val m = (prev + t) / 2
                if (g.inside(ax + (bx - ax) * m, ay + (by - ay) * m)) return true
                prev = t
            }
        }
        return false
    }

    /**
     * Un polígono con sus lados repartidos en franjas horizontales: cada pregunta mira solo los lados de las franjas que toca (con
     * una nube de cientos de lados sobre un plano de millones de vértices, mirar todos los lados cada vez sería muy lento).
     */
    private class Poly(xy: DoubleArray) {
        private val n = xy.size / 2
        private val px = DoubleArray(n) { xy[2 * it] }
        private val py = DoubleArray(n) { xy[2 * it + 1] }
        private val x0 = px.minOrNull() ?: 0.0; private val x1 = px.maxOrNull() ?: 0.0
        private val y0 = py.minOrNull() ?: 0.0; private val y1 = py.maxOrNull() ?: 0.0
        private val bands = min(256, max(1, n))
        private val bh = if (y1 > y0) (y1 - y0) / bands else 1.0
        private val first: IntArray
        private val edges: IntArray
        private val seen = IntArray(n)
        private var stamp = 0
        var ts = DoubleArray(16); private set

        init {
            val cnt = IntArray(bands + 1)
            for (e in 0 until n) for (b in band(min(py[e], py[(e + 1) % n]))..band(max(py[e], py[(e + 1) % n]))) cnt[b + 1]++
            for (b in 0 until bands) cnt[b + 1] += cnt[b]
            first = cnt.copyOf()
            edges = IntArray(cnt[bands])
            val fill = cnt.copyOf()
            for (e in 0 until n) for (b in band(min(py[e], py[(e + 1) % n]))..band(max(py[e], py[(e + 1) % n]))) edges[fill[b]++] = e
        }

        private fun band(y: Double) = ((y - y0) / bh).toInt().coerceIn(0, bands - 1)

        /** El tramo queda del todo fuera de la caja del polígono. */
        fun away(ax: Double, ay: Double, bx: Double, by: Double) =
            n < 3 || max(ax, bx) < x0 || min(ax, bx) > x1 || max(ay, by) < y0 || min(ay, by) > y1

        /** Par o impar: un rayo hacia la derecha cruza el borde un número impar de veces si el punto está adentro. */
        fun inside(x: Double, y: Double): Boolean {
            if (n < 3 || x < x0 || x > x1 || y < y0 || y > y1) return false
            var c = false
            val b = band(y)
            for (q in first[b] until first[b + 1]) {
                val e = edges[q]
                val xi = px[e]; val yi = py[e]; val xj = px[(e + 1) % n]; val yj = py[(e + 1) % n]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) c = !c
            }
            return c
        }

        /** Dónde (0 < t < 1, en orden) el tramo a→b cruza el borde; quedan en [ts]. Devuelve cuántos. */
        fun hits(ax: Double, ay: Double, bx: Double, by: Double): Int {
            if (++stamp == Int.MAX_VALUE) { seen.fill(0); stamp = 1 }
            val rx = bx - ax; val ry = by - ay
            var cnt = 0
            for (b in band(max(min(ay, by), y0))..band(min(max(ay, by), y1))) for (q in first[b] until first[b + 1]) {
                val e = edges[q]
                if (seen[e] == stamp) continue
                seen[e] = stamp
                val qx = px[e]; val qy = py[e]
                val sx = px[(e + 1) % n] - qx; val sy = py[(e + 1) % n] - qy
                val den = rx * sy - ry * sx
                if (den == 0.0) continue
                val wx = qx - ax; val wy = qy - ay
                val t = (wx * sy - wy * sx) / den
                val u = (wx * ry - wy * rx) / den
                if (t > 0 && t < 1 && u >= 0 && u <= 1) {
                    if (cnt == ts.size) ts = ts.copyOf(cnt * 2)
                    ts[cnt++] = t
                }
            }
            // Pocos cruces por tramo: ordenar por inserción.
            for (i in 1 until cnt) { val v = ts[i]; var j = i - 1; while (j >= 0 && ts[j] > v) { ts[j + 1] = ts[j]; j-- }; ts[j + 1] = v }
            return cnt
        }
    }
}
