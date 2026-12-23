package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.P
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Volúmenes de corte y relleno (0.28.0). Puro (sin Android), todo en metros y en las coordenadas del archivo; `LandVolumeTest`.
 *  - [between]: entre dos superficies, exacto triángulo contra triángulo (lo que Civil 3D llama volumen compuesto);
 *  - [sections]: por secciones, con el promedio de las áreas de dos secciones seguidas por su distancia (áreas medias).
 * Corte: el terreno está encima del diseño. Es el volumen geométrico: sin expansión ni compactación.
 */
object LandVolume {
    /**
     * [cut] y [fill] en m³; [cutArea] y [fillArea], en planta, m²; [area]: donde están las dos superficies; [asked]: el área que
     * dibujó el usuario (nula: todo); [equal]: donde son la misma; [maxCut] y [maxFill]: la altura más grande de cada uno (m).
     */
    class Result(val cut: Double, val fill: Double, val cutArea: Double, val fillArea: Double, val asked: Double?, val maxCut: Double, val maxFill: Double, val equal: Double = 0.0) {
        val area get() = cutArea + fillArea + equal
        /** Corte menos relleno: positivo sobra material, negativo falta. */
        val net get() = cut - fill
        /** De lo que se pidió, lo que no se pudo calcular por no tener las dos superficies (m²). */
        val missing get() = asked?.let { max(it - area, 0.0) } ?: 0.0
    }

    /** Lo que se suma mientras se recorren los pedazos. */
    private class Sum { var cut = 0.0; var fill = 0.0; var ca = 0.0; var fa = 0.0; var mc = 0.0; var mf = 0.0; var eq = 0.0 }

    /**
     * El volumen entre el terreno [ground] y el diseño [design], en todo o dentro de [area] (una figura cerrada, sin repetir la primera
     * punta). [progress]: de 0 a 1. Nulo si [area] se cruza consigo misma o no tiene área.
     */
    fun between(ground: LxSurface, design: LxSurface, area: List<P>? = null, cancelled: () -> Boolean = { false }, progress: (Float) -> Unit = {}): Result? {
        val tin = LandQuery.tin(design)
        // El índice que no cupo queda vacío: mejor decirlo que dar un volumen de cero.
        if (tin.refs == 0 && design.nTri > 0) throw OutOfMemoryError("Índice de la superficie")
        val ears = area?.let { ears(it) ?: return null }
        val s = Sum()
        val xyz = ground.xyz; val tri = ground.tri; val np = ground.nPts; val nt = ground.nTri
        val a = Array(3) { DoubleArray(3) }; val b = Array(3) { DoubleArray(3) }
        val box = ears?.let { e -> doubleArrayOf(e.minOf { t -> t.minOf { it.x } }, e.minOf { t -> t.minOf { it.y } }, e.maxOf { t -> t.maxOf { it.x } }, e.maxOf { t -> t.maxOf { it.y } }) }
        for (t in 0 until nt) {
            if (t and 255 == 0) { if (cancelled()) throw CancellationException("Cálculo cancelado"); if (t and 4095 == 0) progress(t.toFloat() / nt) }
            if (!corner(xyz, tri, np, t, a)) continue
            val x0 = min(a[0][0], min(a[1][0], a[2][0])); val x1 = max(a[0][0], max(a[1][0], a[2][0]))
            val y0 = min(a[0][1], min(a[1][1], a[2][1])); val y1 = max(a[0][1], max(a[1][1], a[2][1]))
            if (box != null && (x1 < box[0] || y1 < box[1] || x0 > box[2] || y0 > box[3])) continue
            // Cerca del triángulo y no desde el origen del sistema: con coordenadas de millones se perdían decimales.
            val ox = a[0][0]; val oy = a[0][1]
            val pa = plane(a, ox, oy) ?: continue
            val whole = poly(a, ox, oy)
            val pieces = if (ears == null) listOf(whole) else ears.mapNotNull { e ->
                clip(whole, DoubleArray(6) { if (it % 2 == 0) e[it / 2].x - ox else e[it / 2].y - oy }).takeIf { it.size >= 6 }
            }
            if (pieces.isEmpty()) continue
            tin.near(x0, y0, x1, y1) { k ->
                if (!corner(design.xyz, design.tri, design.nPts, k, b)) return@near
                val pb = plane(b, ox, oy) ?: return@near
                val other = poly(b, ox, oy)
                for (w in pieces) add(clip(w, other), pa[0] - pb[0], pa[1] - pb[1], pa[2] - pb[2], s)
            }
        }
        return Result(s.cut, s.fill, s.ca, s.fa, area?.let { shape(it) }, s.mc, s.mf, s.eq)
    }

    /** Suma el pedazo [p] (x, y, x, y…), donde la diferencia de cotas es `c0 + cx·x + cy·y` (positiva: corte). */
    private fun add(p: DoubleArray, c0: Double, cx: Double, cy: Double, s: Sum) {
        val n = p.size / 2
        if (n < 3) return
        fun h(i: Int) = c0 + cx * p[2 * i] + cy * p[2 * i + 1]
        for (i in 1 until n - 1) {
            val ar = abs((p[2 * i] - p[0]) * (p[2 * i + 3] - p[1]) - (p[2 * i + 1] - p[1]) * (p[2 * i + 2] - p[0])) / 2
            if (ar < 1e-12) continue
            val a = h(0); val b = h(i); val c = h(i + 1)
            val hi = max(a, max(b, c)); val lo = min(a, min(b, c))
            if (hi < SAME && lo > -SAME) { s.eq += ar; continue }
            s.mc = max(s.mc, hi); s.mf = max(s.mf, -lo)
            when {
                lo >= 0 -> { s.cut += ar * (a + b + c) / 3; s.ca += ar }
                hi <= 0 -> { s.fill -= ar * (a + b + c) / 3; s.fa += ar }
                else -> {
                    // La punta que queda sola a un lado del cero es una pirámide; lo del otro lado es lo que falta.
                    val mid = a + b + c - hi - lo
                    val top = if (mid <= 0) hi else lo // la que queda sola
                    val o1 = mid; val o2 = if (mid <= 0) lo else hi
                    val f = (top / (top - o1)) * (top / (top - o2))
                    val v = ar * f * top / 3 // con su signo
                    val rest = ar * (a + b + c) / 3 - v
                    if (top > 0) { s.cut += v; s.ca += ar * f; s.fill -= rest; s.fa += ar * (1 - f) }
                    else { s.fill -= v; s.fa += ar * f; s.cut += rest; s.ca += ar * (1 - f) }
                }
            }
        }
    }

    private fun corner(xyz: DoubleArray, tri: IntArray, np: Int, t: Int, out: Array<DoubleArray>): Boolean {
        for (k in 0..2) {
            val v = tri[3 * t + k]
            if (v !in 0 until np) return false
            for (j in 0..2) { out[k][j] = xyz[3 * v + j]; if (!out[k][j].isFinite()) return false }
        }
        return true
    }

    /** El plano del triángulo: `z = r0 + r1·(x − ox) + r2·(y − oy)`; nulo si no tiene área. */
    private fun plane(t: Array<DoubleArray>, ox: Double, oy: Double): DoubleArray? {
        val ux = t[1][0] - t[0][0]; val uy = t[1][1] - t[0][1]; val uz = t[1][2] - t[0][2]
        val vx = t[2][0] - t[0][0]; val vy = t[2][1] - t[0][1]; val vz = t[2][2] - t[0][2]
        val d = ux * vy - uy * vx
        if (abs(d) < 1e-9) return null
        val cx = (uz * vy - uy * vz) / d; val cy = (ux * vz - uz * vx) / d
        return doubleArrayOf(t[0][2] + cx * (ox - t[0][0]) + cy * (oy - t[0][1]), cx, cy)
    }

    private fun poly(t: Array<DoubleArray>, ox: Double, oy: Double) = DoubleArray(6) { if (it % 2 == 0) t[it / 2][0] - ox else t[it / 2][1] - oy }

    /** Lo de la figura convexa [p] que cae dentro del triángulo [t] (los dos en cualquier sentido). */
    private fun clip(p: DoubleArray, t: DoubleArray): DoubleArray {
        var cur = p
        val turn = if ((t[2] - t[0]) * (t[5] - t[1]) - (t[3] - t[1]) * (t[4] - t[0]) >= 0) 1.0 else -1.0
        for (e in 0..2) {
            val x0 = t[2 * e]; val y0 = t[2 * e + 1]; val x1 = t[(2 * e + 2) % 6]; val y1 = t[(2 * e + 3) % 6]
            fun side(x: Double, y: Double) = turn * ((x1 - x0) * (y - y0) - (y1 - y0) * (x - x0))
            val n = cur.size / 2
            if (n < 3) return NONE
            val out = DoubleArray(2 * n + 4); var k = 0
            for (i in 0 until n) {
                val j = (i + 1) % n
                val ax = cur[2 * i]; val ay = cur[2 * i + 1]; val bx = cur[2 * j]; val by = cur[2 * j + 1]
                val sa = side(ax, ay); val sb = side(bx, by)
                if (sa >= 0) { out[k++] = ax; out[k++] = ay }
                if (sa >= 0 != sb >= 0) { val f = sa / (sa - sb); out[k++] = ax + (bx - ax) * f; out[k++] = ay + (by - ay) * f }
            }
            cur = out.copyOf(k)
        }
        return cur
    }
    /** Dos cotas a menos de esto (m) son la misma: ni corte ni relleno. */
    const val SAME = 1e-6
    private val NONE = DoubleArray(0)

    /** La figura [area] en triángulos; nula si se cruza o no tiene área. */
    internal fun ears(area: List<P>): List<List<P>>? {
        val p = area.filterIndexed { i, q -> i == 0 || (q - area[i - 1]).len() > 1e-6 }.toMutableList()
        if (p.size > 1 && (p.first() - p.last()).len() <= 1e-6) p.removeAt(p.size - 1)
        if (p.size < 3 || p.any { !it.x.isFinite() || !it.y.isFinite() } || crosses(p)) return null
        fun turn(a: P, b: P, c: P) = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
        var sum = 0.0
        for (i in p.indices) { val q = p[(i + 1) % p.size]; sum += (p[i].x - p[0].x) * (q.y - p[0].y) - (q.x - p[0].x) * (p[i].y - p[0].y) }
        if (abs(sum) < 1e-6) return null
        if (sum < 0) p.reverse()
        val out = ArrayList<List<P>>()
        while (p.size > 3) {
            val i = p.indices.firstOrNull { i ->
                val a = p[(i + p.size - 1) % p.size]; val b = p[i]; val c = p[(i + 1) % p.size]
                turn(a, b, c) > 0 && p.none { q -> q !== a && q !== b && q !== c && turn(a, b, q) >= 0 && turn(b, c, q) >= 0 && turn(c, a, q) >= 0 }
            } ?: p.indices.minByOrNull { i -> abs(turn(p[(i + p.size - 1) % p.size], p[i], p[(i + 1) % p.size])) }!! // tres en línea
            val t = listOf(p[(i + p.size - 1) % p.size], p[i], p[(i + 1) % p.size])
            if (turn(t[0], t[1], t[2]) > 1e-9) out += t
            p.removeAt(i)
        }
        if (turn(p[0], p[1], p[2]) > 1e-9) out += p.toList()
        // Una figura que pasa dos veces por el mismo punto puede quedar mal partida: mejor decirlo que dar otra área.
        val real = shape(area)
        return if (out.isEmpty() || abs(out.sumOf { shape(it) } - real) > 1e-6 * real + 1e-3) null else out
    }

    /** La superficie [s] con sus puntos pasados por [f] (la de otro plano, a las coordenadas de este). */
    fun moved(s: LxSurface, f: (P) -> P): LxSurface {
        val xyz = s.xyz.copyOf()
        for (i in 0 until s.nPts) f(P(xyz[3 * i], xyz[3 * i + 1])).let { xyz[3 * i] = it.x; xyz[3 * i + 1] = it.y }
        return LxSurface(s.name, s.desc, xyz, s.tri, s.made)
    }

    /** El área de la figura [p] (m²). */
    internal fun shape(p: List<P>): Double =
        abs(p.indices.sumOf { i -> val a = p[i] - p[0]; val b = p[(i + 1) % p.size] - p[0]; a.x * b.y - b.x * a.y }) / 2

    private fun crosses(p: List<P>): Boolean {
        fun s(a: P, b: P, c: P) = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
        for (i in p.indices) for (j in i + 2 until p.size) {
            if (i == 0 && j == p.size - 1) continue
            val a = p[i]; val b = p[i + 1]; val c = p[j]; val d = p[(j + 1) % p.size]
            if (s(a, b, c) * s(a, b, d) < 0 && s(c, d, a) * s(c, d, b) < 0) return true
        }
        return false
    }

    // ---------- por secciones ----------

    /**
     * Una sección de la tabla: su abscisa interna [sta], sus áreas (m²; nulas si le falta el terreno o el diseño), el volumen del tramo
     * que llega a ella desde la anterior ([vCut], [vFill]) y lo acumulado. [far]: la anterior con datos quedó más lejos que lo normal.
     */
    class Row(val sta: Double, val cut: Double?, val fill: Double?, val vCut: Double, val vFill: Double, val sumCut: Double, val sumFill: Double, val far: Boolean)

    /** La tabla de áreas medias de las secciones [list] (abscisa interna, sus áreas o nulo), en orden. */
    fun sections(list: List<Pair<Double, LandSections.Areas?>>): List<Row> {
        val gap = co.buildlog.app.sketch.three.Corridor3.gap(list.map { it.first })
        var last: Pair<Double, LandSections.Areas>? = null
        var c = 0.0; var f = 0.0
        return list.map { (sta, a) ->
            val p = last
            var vc = 0.0; var vf = 0.0; var far = false
            if (a != null) {
                if (p != null) { val l = sta - p.first; vc = (a.cut + p.second.cut) / 2 * l; vf = (a.fill + p.second.fill) / 2 * l; far = l > gap + 1e-6 }
                last = sta to a
            }
            c += vc; f += vf
            Row(sta, a?.cut, a?.fill, vc, vf, c, f, far)
        }
    }

    // ---------- el mapa de colores ----------

    /** La diferencia (terreno menos diseño, m) en una cuadrícula de [nx]×[ny] desde ([x0], [y0]) cada [cell] m; NaN donde falta una. */
    class Grid(val nx: Int, val ny: Int, val x0: Double, val y0: Double, val cell: Double, val h: FloatArray)

    /** La cuadrícula de donde se montan las dos cajas (o la de [area]), con [side] cuadros en su lado largo. Nula si no se montan. */
    fun grid(ground: LxSurface, design: LxSurface, area: List<P>? = null, side: Int = 160, cancelled: () -> Boolean = { false }): Grid? {
        fun box(s: LxSurface): DoubleArray {
            val r = doubleArrayOf(Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE)
            // Solo los puntos que usa algún triángulo: un punto suelto lejos dejaba el mapa en un rincón.
            for (v in s.tri) if (v in 0 until s.nPts) { val x = s.xyz[3 * v]; val y = s.xyz[3 * v + 1]
                if (x.isFinite() && y.isFinite()) { r[0] = min(r[0], x); r[1] = min(r[1], y); r[2] = max(r[2], x); r[3] = max(r[3], y) } }
            return r
        }
        val a = box(ground); val b = box(design)
        var x0 = max(a[0], b[0]); var y0 = max(a[1], b[1]); var x1 = min(a[2], b[2]); var y1 = min(a[3], b[3])
        if (area != null) { x0 = max(x0, area.minOf { it.x }); y0 = max(y0, area.minOf { it.y }); x1 = min(x1, area.maxOf { it.x }); y1 = min(y1, area.maxOf { it.y }) }
        if (!(x1 - x0 > 1e-6) || !(y1 - y0 > 1e-6)) return null
        val cell = max(x1 - x0, y1 - y0) / side
        val nx = max(1, kotlin.math.ceil((x1 - x0) / cell - 1e-9).toInt()); val ny = max(1, kotlin.math.ceil((y1 - y0) / cell - 1e-9).toInt())
        val g = LandQuery.tin(ground); val d = LandQuery.tin(design)
        val h = FloatArray(nx * ny) { Float.NaN }
        for (j in 0 until ny) {
            if (cancelled()) throw CancellationException("Cálculo cancelado")
            for (i in 0 until nx) {
                val x = x0 + (i + 0.5) * cell; val y = y0 + (j + 0.5) * cell
                if (area != null && !Geom.inside(P(x, y), area)) continue
                h[j * nx + i] = ((g.z(x, y) ?: continue) - (d.z(x, y) ?: continue)).toFloat()
            }
        }
        return Grid(nx, ny, x0, y0, cell, h)
    }
}
