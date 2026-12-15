package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.View2D
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Las líneas del plano de fondo, dibujadas por la app en el mismo lienzo que el dibujo (0.18.1). Antes iban al mapa como un
 * GeoJSON: con un plano grande (un DWG de 110 MB son 4 millones de vértices, un GeoJSON de 84 MB) el mapa del teléfono no las
 * alcanzaba a dibujar, y las que sí se veían se corrían un poco respecto al dibujo al mover la vista (el mapa se pinta en su propio
 * hilo, uno o dos cuadros después). Aquí hay versiones simplificadas para ver de lejos (como las teselas de un mapa: de lejos, una
 * curva de mil vértices son unos pocos) y de cada una solo se dibuja lo que cae en la pantalla. Todo se cuenta desde el centro del
 * plano ([cx], [cy]): con coordenadas de millones los Float no alcanzan.
 */
class PlanLines private constructor(private val d: DxfDrawing, val cx: Double, val cy: Double, private val levels: Array<Level>) {

    /**
     * Una versión del plano: sus líneas se apartan a lo sumo [tol] (unidades del plano) de las de verdad, y las más pequeñas que eso
     * no están. [src]: la línea del plano de la que sale cada una (capa y color), ordenadas por color para dibujar de a un color.
     * [xy] nulo: la versión completa, que lee los vértices del plano mismo (no se copian). [box]: el rectángulo de cada una.
     */
    internal class Level(val tol: Double, val xy: FloatArray?, val start: IntArray?, val src: IntArray, val box: FloatArray, val n: Int) {
        fun from(q: Int, lines: Polys) = if (start == null) lines.start[src[q]] else start[q]
        fun to(q: Int, lines: Polys) = if (start == null) lines.start[src[q] + 1] else start[q + 1]
    }

    /** Cuántas versiones hay (la completa y las simplificadas). */
    val levelCount get() = levels.size
    internal fun level(k: Int) = levels[k]

    /** Lo que se dibujó en el último cuadro: la versión y cuántos segmentos (para las pruebas). */
    var lastLevel = 0; private set
    var lastSegments = 0; private set

    // Uno por hilo (0.23): la imagen de la medida y la vista de la tarjeta se dibujan fuera del hilo de la pantalla mientras el
    // plano se dibuja en él; con uno solo se mezclaban líneas de los dos.
    private val bufs = ThreadLocal.withInitial { FloatArray(BUF) }

    /**
     * Dibuja lo que se ve con la vista [v] (del sistema del esquema a la pantalla de [w] × [h]) y el plano puesto con [fit]: de a
     * un color, [lines] recibe segmentos (x0, y0, x1, y1…, como `Canvas.drawLines`) y [points] los puntos sueltos. [visible]: las
     * capas que se ven (por número). Devuelve cuántos segmentos salieron.
     */
    fun draw(v: View2D, fit: Fit, w: Float, h: Float, visible: BooleanArray,
             lines: (rgb: Int, pts: FloatArray, n: Int) -> Unit, points: (rgb: Int, pts: FloatArray, n: Int) -> Unit): Int {
        if (w <= 0f || h <= 0f) return 0
        val m = Homog.of(v, fit, cx, cy)
        // Lo que se ve, en el plano: las cuatro esquinas de la pantalla llevadas al plano (con un margen).
        var u0 = Double.MAX_VALUE; var v0 = Double.MAX_VALUE; var u1 = -Double.MAX_VALUE; var v1 = -Double.MAX_VALUE
        for ((px, py) in arrayOf(0f to 0f, w to 0f, w to h, 0f to h, w / 2 to 0f)) {
            val p = fit.inverse(v.world(px, py))
            val u = p.x - cx; val q = p.y - cy
            if (!u.isFinite() || !q.isFinite()) return 0
            u0 = min(u0, u); u1 = max(u1, u); v0 = min(v0, q); v1 = max(v1, q)
        }
        val padU = (u1 - u0) * 0.02; val padV = (v1 - v0) * 0.02
        u0 -= padU; u1 += padU; v0 -= padV; v1 += padV
        // La versión: la más simplificada que de aquí no se nota (menos de un píxel), y si aun así es mucho, una más simplificada.
        val ppu = v.ppm * fit.scale
        var k = 0
        while (k + 1 < levels.size && levels[k + 1].tol * ppu <= 1.0) k++
        while (k + 1 < levels.size && count(levels[k], visible, u0, v0, u1, v1) > MAX_VERTICES) k++
        lastLevel = k
        val n = segments(levels[k], m, visible, u0, v0, u1, v1, lines)
        lastSegments = n
        dots(m, visible, u0, v0, u1, v1, points)
        return n
    }

    /**
     * Los tramos del plano (la versión completa, en sus coordenadas) a menos de [r] del punto ([x], [y]), de las capas que se ven:
     * para los imanes (0.19.0). A lo sumo [max].
     */
    fun near(x: Double, y: Double, r: Double, visible: BooleanArray, out: (P, P) -> Unit, max: Int = 400) {
        val lv = levels[0]
        val ls = d.lines
        val u = x - cx; val v = y - cy
        val rr = r + 1e-6 * (kotlin.math.abs(u) + kotlin.math.abs(v) + 1) // los rectángulos van en float
        var n = 0
        val p = P(x, y)
        for (q in 0 until lv.n) {
            val i = lv.src[q]
            val l = ls.layer[i]
            if (l in visible.indices && !visible[l]) continue
            val b = 4 * q
            if (lv.box[b] > u + rr || lv.box[b + 2] < u - rr || lv.box[b + 1] > v + rr || lv.box[b + 3] < v - rr) continue
            val s = ls.start[i]; val e = ls.start[i + 1]
            for (k in s + 1 until e) {
                val a = P(ls.xy[2 * k - 2], ls.xy[2 * k - 1]); val c = P(ls.xy[2 * k], ls.xy[2 * k + 1])
                if (co.buildlog.app.sketch.Geom.segDist(p, a, c) <= r) { out(a, c); if (++n >= max) return }
            }
        }
    }

    /** Cuántos vértices de [lv] caen en el rectángulo (para no pasarse de lo que el teléfono dibuja en un cuadro). */
    private fun count(lv: Level, visible: BooleanArray, u0: Double, v0: Double, u1: Double, v1: Double): Int {
        val ls = d.lines
        var c = 0
        for (q in 0 until lv.n) {
            val l = ls.layer[lv.src[q]]
            if (l in visible.indices && !visible[l]) continue
            val b = 4 * q
            if (lv.box[b] > u1 || lv.box[b + 2] < u0 || lv.box[b + 1] > v1 || lv.box[b + 3] < v0) continue
            c += lv.to(q, ls) - lv.from(q, ls)
            if (c > MAX_VERTICES) return c
        }
        return c
    }

    private fun segments(lv: Level, m: Homog, visible: BooleanArray, u0: Double, v0: Double, u1: Double, v1: Double,
                         out: (Int, FloatArray, Int) -> Unit): Int {
        val buf = bufs.get()!!
        val ls = d.lines
        val dxy = ls.xy
        val fxy = lv.xy
        var n = 0; var total = 0
        var rgb = Int.MIN_VALUE
        for (q in 0 until lv.n) {
            val i = lv.src[q]
            val l = ls.layer[i]
            if (l in visible.indices && !visible[l]) continue
            val b = 4 * q
            if (lv.box[b] > u1 || lv.box[b + 2] < u0 || lv.box[b + 1] > v1 || lv.box[b + 3] < v0) continue
            val c = ls.rgb[i]
            if (c != rgb) { if (n > 0) { out(rgb, buf, n); total += n / 4; n = 0 }; rgb = c }
            var px = 0f; var py = 0f; var ok = false
            for (k in lv.from(q, ls) until lv.to(q, ls)) {
                val u: Double; val w: Double
                if (fxy == null) { u = dxy[2 * k] - cx; w = dxy[2 * k + 1] - cy } else { u = fxy[2 * k].toDouble(); w = fxy[2 * k + 1].toDouble() }
                val den = m.g * u + m.h * w + m.i
                // Detrás de la cámara (vista inclinada): ese tramo no se dibuja.
                if (den <= 1e-6) { ok = false; continue }
                val x = ((m.a * u + m.b * w + m.c) / den).toFloat(); val y = ((m.d * u + m.e * w + m.f) / den).toFloat()
                if (ok) {
                    if (n + 4 > BUF) { out(rgb, buf, n); total += n / 4; n = 0 }
                    buf[n] = px; buf[n + 1] = py; buf[n + 2] = x; buf[n + 3] = y; n += 4
                }
                px = x; py = y; ok = true
            }
        }
        if (n > 0) { out(rgb, buf, n); total += n / 4 }
        return total
    }

    private fun dots(m: Homog, visible: BooleanArray, u0: Double, v0: Double, u1: Double, v1: Double, out: (Int, FloatArray, Int) -> Unit) {
        val buf = bufs.get()!!
        val ps = d.points
        var n = 0
        var rgb = Int.MIN_VALUE
        for (i in 0 until ps.count) {
            val l = ps.layer[i]
            if (l in visible.indices && !visible[l]) continue
            val u = ps.xy[2 * i] - cx; val w = ps.xy[2 * i + 1] - cy
            if (u < u0 || u > u1 || w < v0 || w > v1) continue
            val den = m.g * u + m.h * w + m.i
            if (den <= 1e-6) continue
            if (ps.rgb[i] != rgb || n + 2 > BUF) { if (n > 0) out(rgb, buf, n); n = 0; rgb = ps.rgb[i] }
            buf[n] = ((m.a * u + m.b * w + m.c) / den).toFloat(); buf[n + 1] = ((m.d * u + m.e * w + m.f) / den).toFloat(); n += 2
        }
        if (n > 0) out(rgb, buf, n)
    }

    /** Del plano (contado desde su centro) a la pantalla: x = (a·u + b·v + c) / (g·u + h·v + i), y = (d·u + e·v + f) / (…). */
    internal class Homog(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double,
                         val g: Double, val h: Double, val i: Double) {
        companion object {
            /** La vista [v] después de [fit] (que es una semejanza: w = w0 + (ar + i·ai)·(p − p0)), para puntos contados desde ([cx], [cy]). */
            fun of(v: View2D, fit: Fit, cx: Double, cy: Double): Homog {
                val w0 = fit.map(P(cx, cy))
                val ex = w0.x - v.ox; val ey = w0.y - v.oy
                val ar = fit.ar; val ai = fit.ai
                return Homog(v.a * ar + v.b * ai, -v.a * ai + v.b * ar, v.a * ex + v.b * ey + v.tx,
                    v.c * ar + v.d * ai, -v.c * ai + v.d * ar, v.c * ex + v.d * ey + v.ty,
                    v.g * ar + v.h * ai, -v.g * ai + v.h * ar, 1 + v.g * ex + v.h * ey)
            }
        }
    }

    companion object {
        /** Lo más que se dibuja en un cuadro (vértices): con más, la versión siguiente, más simplificada. */
        const val MAX_VERTICES = 300_000
        /** Desde cuántos vértices se arman versiones simplificadas (con menos, el plano entero se dibuja sin problema). */
        const val SMALL = 60_000
        private const val BUF = 8192
        /** Cada versión se aparta hasta 4 veces más que la anterior; la primera, una 400.000ava parte del plano. */
        private const val STEP = 4.0
        private const val FIRST = 1.0 / 400_000

        /** Arma las versiones de [d]: de unos cientos de milisegundos en un teléfono para un plano de millones de vértices. */
        fun of(d: DxfDrawing, cancelled: () -> Boolean = { false }): PlanLines {
            val ls = d.lines
            val rb = PlanPlace.robustBox(d)
            val cx = rb?.let { (it[0] + it[2]) / 2 } ?: 0.0
            val cy = rb?.let { (it[1] + it[3]) / 2 } ?: 0.0
            // De a un color: los índices ordenados por color (sin crear un objeto por línea).
            val keys = LongArray(ls.count) { (ls.rgb[it].toLong() shl 32) or it.toLong() }
            keys.sort()
            val order = IntArray(ls.count) { (keys[it] and 0xFFFFFFFFL).toInt() }
            val box0 = FloatArray(4 * ls.count)
            for (q in 0 until ls.count) {
                val i = order[q]
                var a = Double.MAX_VALUE; var b = Double.MAX_VALUE; var c = -Double.MAX_VALUE; var e = -Double.MAX_VALUE
                for (k in ls.start[i] until ls.start[i + 1]) {
                    val u = ls.xy[2 * k] - cx; val v = ls.xy[2 * k + 1] - cy
                    if (u < a) a = u; if (u > c) c = u; if (v < b) b = v; if (v > e) e = v
                }
                box0[4 * q] = a.toFloat(); box0[4 * q + 1] = b.toFloat(); box0[4 * q + 2] = c.toFloat(); box0[4 * q + 3] = e.toFloat()
            }
            val levels = arrayListOf(Level(0.0, null, null, order, box0, ls.count))
            val diag = rb?.let { hypot(it[2] - it[0], it[3] - it[1]) } ?: 0.0
            if (ls.vertices >= SMALL && diag > 0 && diag.isFinite()) {
                var tol = diag * FIRST
                while (levels.size < 9) {
                    if (cancelled()) throw java.util.concurrent.CancellationException("Plano cambiado")
                    val next = simplify(levels.last(), ls, cx, cy, tol)
                    levels += next
                    if (next.start!![next.n] < 20_000) break
                    tol *= STEP
                }
            }
            return PlanLines(d, cx, cy, levels.toTypedArray())
        }

        /**
         * La versión siguiente de [lv]: de cada línea, un vértice cada [tol] (el primero y el último siempre); las que caben en
         * [tol] no van (de lejos son menos de un píxel).
         */
        private fun simplify(lv: Level, ls: Polys, cx: Double, cy: Double, tol: Double): Level {
            val t2 = tol * tol
            val xy = FloatArrayBuilder(); val start = IntArrayBuilder(); val src = IntArrayBuilder(); val box = FloatArrayBuilder()
            val fxy = lv.xy
            fun ux(k: Int) = if (fxy == null) ls.xy[2 * k] - cx else fxy[2 * k].toDouble()
            fun uy(k: Int) = if (fxy == null) ls.xy[2 * k + 1] - cy else fxy[2 * k + 1].toDouble()
            for (q in 0 until lv.n) {
                val b = 4 * q
                val bw = (lv.box[b + 2] - lv.box[b]).toDouble(); val bh = (lv.box[b + 3] - lv.box[b + 1]).toDouble()
                if (bw * bw + bh * bh < t2) continue
                val s = lv.from(q, ls); val e = lv.to(q, ls)
                if (e - s < 2) continue
                val mark = xy.size
                var lx = ux(s); var ly = uy(s)
                xy.add(lx.toFloat()); xy.add(ly.toFloat())
                for (k in s + 1 until e - 1) {
                    val x = ux(k); val y = uy(k)
                    val dx = x - lx; val dy = y - ly
                    if (dx * dx + dy * dy >= t2) { xy.add(x.toFloat()); xy.add(y.toFloat()); lx = x; ly = y }
                }
                xy.add(ux(e - 1).toFloat()); xy.add(uy(e - 1).toFloat())
                start.add(mark / 2)
                src.add(lv.src[q])
                for (j in 0 until 4) box.add(lv.box[b + j])
            }
            start.add(xy.size / 2)
            return Level(tol, xy.toArray(), start.toArray(), src.toArray(), box.toArray(), src.size)
        }
    }
}

/** Arreglos que crecen sin un objeto por número (las versiones de un plano grande tienen millones). */
internal class FloatArrayBuilder {
    private var a = FloatArray(1024)
    var size = 0; private set
    fun add(v: Float) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
    fun toArray(): FloatArray = a.copyOf(size)
}

internal class IntArrayBuilder {
    private var a = IntArray(1024)
    var size = 0; private set
    fun add(v: Int) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
    fun toArray(): IntArray = a.copyOf(size)
}
