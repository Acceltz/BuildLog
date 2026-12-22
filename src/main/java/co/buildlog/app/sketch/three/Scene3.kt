package co.buildlog.app.sketch.three

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.dxfin.Fit
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/*
 * Lo que se ve en «Ver en 3D» (0.26.0, etapa 10.3), listo para dibujar y sin Android (se prueba en el PC). Lo arman [LandScene] (un
 * LandXML) y [PlanScene] (un DXF o un DWG); lo dibuja [Gl3]. x = Este, y = Norte, z = cota, en metros y RELATIVOS a
 * ([Scene3.ox], [Scene3.oy], [Scene3.oz]): un Float con coordenadas de millones de metros perdería los centímetros.
 */

enum class Kind3 { TRIS, LINES, POINTS }

/** Algo que se prende y se apaga en «Capas del 3D»; [on]: si se ve al abrir. */
class Layer3(val name: String, val on: Boolean = true)

/**
 * Un pedazo de la escena, de una sola capa. [v]: 4 números por vértice: x, y, z y su color ([color]; en una línea, [start] si es el
 * comienzo de una polilínea). [idx]: tres vértices por triángulo; nulo = van en orden (y siempre en líneas y puntos). [ramp]: es una
 * superficie, se puede pintar por cota y con curvas de nivel. [width]: grosor de la línea o del punto (dp).
 */
class Part3(val layer: Int, val kind: Kind3, val v: FloatArray, val idx: IntArray? = null, val ramp: Boolean = false, val width: Float = 1.5f) {
    val vertices get() = v.size / 4
    val triangles get() = if (kind != Kind3.TRIS) 0 else (idx?.size ?: vertices) / 3

    companion object {
        /** Un color 0xRRGGBB como el cuarto número de un vértice (cabe exacto en un Float). */
        fun color(rgb: Int): Float = (rgb and 0xFFFFFF).toFloat()
        /** Lo mismo en el primer vértice de una polilínea: no se une con el anterior. */
        fun start(rgb: Int): Float = -1f - (rgb and 0xFFFFFF)
    }
}

/** Un letrero en un punto de la escena (abscisa, nombre de un pozo…). [rank]: los menores se ponen primero si no caben todos. */
class Label3(val x: Float, val y: Float, val z: Float, val text: String, val layer: Int, val rank: Int = 1)

/** Una caja en las coordenadas de la escena. */
class Box3(val x0: Float, val y0: Float, val z0: Float, val x1: Float, val y1: Float, val z1: Float)

/**
 * La escena. [box]: lo que se encuadra con «Ver todo» (sin lo suelto lejos); [full]: todo lo de las capas que se ven al abrir.
 * [zMin] y [zMax]: cotas (relativas) de los colores. [notes]: lo que no se pudo poner, dicho para el usuario. [rampOn]: abrir con
 * los colores por cota.
 */
class Scene3(val ox: Double, val oy: Double, val oz: Double, val layers: List<Layer3>, val parts: List<Part3>, val labels: List<Label3>,
             val notes: List<String>, val rampOn: Boolean = true) {
    val isEmpty get() = parts.isEmpty()
    val triangles get() = parts.sumOf { it.triangles }
    val full: Box3
    val box: Box3
    val zMin: Float
    val zMax: Float
    val hasSurface get() = parts.any { it.ramp }

    init {
        val shown = parts.filter { layers[it.layer].on }.ifEmpty { parts }
        full = bounds(shown)
        box = tight(shown, full)
        val surf = shown.filter { it.ramp }
        val b = if (surf.isEmpty()) box else tight(surf, bounds(surf))
        zMin = b.z0; zMax = b.z1
    }

    private fun bounds(ps: List<Part3>): Box3 {
        val lo = FloatArray(3) { Float.MAX_VALUE }; val hi = FloatArray(3) { -Float.MAX_VALUE }
        for (p in ps) { var i = 0; while (i < p.v.size) { for (k in 0 until 3) { val c = p.v[i + k]; if (c < lo[k]) lo[k] = c; if (c > hi[k]) hi[k] = c }; i += 4 } }
        if (lo[0] > hi[0]) return Box3(-1f, -1f, -1f, 1f, 1f, 1f)
        return Box3(lo[0], lo[1], lo[2], hi[0], hi[1], hi[2])
    }

    /** [all] sin lo suelto lejos: si casi todo está en una caja mucho más chica, esa (con un margen). */
    private fun tight(ps: List<Part3>, all: Box3): Box3 {
        val n = ps.sumOf { it.vertices.toLong() }
        if (n < 40) return all
        val every = max(1L, n / 20_000).toInt()
        val s = Array(3) { FloatArray((n / every + ps.size + 1).toInt()) }; var c = 0
        for (p in ps) { var i = 0; while (i < p.vertices && c < s[0].size) { for (k in 0 until 3) s[k][c] = p.v[4 * i + k]; c++; i += every } }
        val r = Array(3) { k ->
            java.util.Arrays.sort(s[k], 0, c)
            val a = s[k][(c * 0.01).toInt()]; val b = s[k][min(c - 1, (c * 0.99).toInt())]
            val m = (b - a) * 0.1f + 0.5f
            val lo = if (k == 0) all.x0 else if (k == 1) all.y0 else all.z0; val hi = if (k == 0) all.x1 else if (k == 1) all.y1 else all.z1
            if (hi - lo <= 3 * (b - a + 2 * m)) floatArrayOf(lo, hi) else floatArrayOf(max(lo, a - m), min(hi, b + m))
        }
        return Box3(r[0][0], r[1][0], r[2][0], r[0][1], r[1][1], r[2][1])
    }

    /**
     * La escena puesta en su sitio con la ubicación del plano ([fit]: giro, escala y traslado). [up]: por cuánto se multiplican las
     * cotas, solo por las unidades ([units]): la escala de [fit] también trae la diferencia entre dos sistemas de coordenadas (0,9994)
     * o un plano estirado, y con ella una cota de 2.560 m salía 1,6 m más baja.
     */
    fun placed(fit: Fit, up: Double = 1.0): Scene3 {
        if (fit.isIdentity && up == 1.0) return this
        val o = fit.map(P(ox, oy)); val s = up
        val a = fit.ar; val b = fit.ai
        fun x(px: Float, py: Float) = (a * px - b * py).toFloat()
        fun y(px: Float, py: Float) = (b * px + a * py).toFloat()
        for (p in parts) { val v = p.v; var i = 0
            while (i < v.size) { val px = v[i]; val py = v[i + 1]; v[i] = x(px, py); v[i + 1] = y(px, py); v[i + 2] = (v[i + 2] * s).toFloat(); i += 4 } }
        return Scene3(o.x, o.y, oz * s, layers, parts, labels.map { Label3(x(it.x, it.y), y(it.x, it.y), (it.z * s).toFloat(), it.text, it.layer, it.rank) }, notes, rampOn)
    }

    /** La caja de cada parte: con ellas se encuadra y se recorta lo que está prendido en ese momento. */
    private val boxes = parts.map { bounds(listOf(it)) }

    /** Todo lo de las capas prendidas ([on]); si no hay ninguna, lo de abrir. */
    fun full(on: (Int) -> Boolean): Box3 {
        var b: Box3? = null
        for ((i, p) in parts.withIndex()) if (on(p.layer)) { val q = boxes[i]; b = b?.let { Box3(min(it.x0, q.x0), min(it.y0, q.y0), min(it.z0, q.z0), max(it.x1, q.x1), max(it.y1, q.y1), max(it.z1, q.z1)) } ?: q }
        return b ?: full
    }

    /** Lo que encuadra «Ver todo» con las capas prendidas ([on]), sin lo suelto lejos. */
    fun box(on: (Int) -> Boolean): Box3 { val ps = parts.filter { on(it.layer) }; return if (ps.isEmpty()) box else tight(ps, full(on)) }

    companion object {
        /**
         * Cuántos metros mide la unidad de un plano que se ubicó con [scale]: la unidad de dibujo que se le parece (a menos del 10 %).
         * Si ninguna (un plano estirado), la que declara el archivo ([declared], en metros); si no la dice, la más cercana de mm, cm o m.
         */
        fun units(scale: Double, declared: Double? = null): Double {
            fun far(u: Double) = abs(kotlin.math.ln(scale / u))
            return UNITS.minByOrNull(::far)?.takeIf { scale / it in 0.9..1.1 } ?: declared ?: listOf(0.001, 0.01, 1.0).minByOrNull(::far) ?: 1.0
        }
        private val UNITS = doubleArrayOf(0.001, 0.01, 0.1, 0.0254, 0.3048, 1.0, 1000.0)
    }

    /** La cota (relativa) más alta de las superficies que se ven ([on] por capa) justo en ([x], [y]) relativos; nula si no hay. */
    fun zAt(x: Double, y: Double, on: (Int) -> Boolean): Double? {
        var best = Double.NaN
        for (p in parts) if (p.ramp && on(p.layer)) {
            val v = p.v
            for (t in 0 until p.triangles) {
                val a = 4 * (p.idx?.get(3 * t) ?: 3 * t); val b = 4 * (p.idx?.get(3 * t + 1) ?: 3 * t + 1); val c = 4 * (p.idx?.get(3 * t + 2) ?: 3 * t + 2)
                val ax = v[a] - x; val bx = v[b] - x; val cx = v[c] - x
                if (ax > 0 && bx > 0 && cx > 0 || ax < 0 && bx < 0 && cx < 0) continue
                val ay = v[a + 1] - y; val by = v[b + 1] - y; val cy = v[c + 1] - y
                if (ay > 0 && by > 0 && cy > 0 || ay < 0 && by < 0 && cy < 0) continue
                val d = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
                if (abs(d) < 1e-12) continue
                val wa = (bx * cy - by * cx) / d; val wb = (cx * ay - cy * ax) / d; val wc = 1 - wa - wb
                if (wa < -1e-6 || wb < -1e-6 || wc < -1e-6) continue
                val z = wa * v[a + 2] + wb * v[b + 2] + wc * v[c + 2]
                if (best.isNaN() || z > best) best = z
            }
        }
        return best.takeIf { !it.isNaN() }
    }
}

/** Lo tocado: el punto ([x], [y], [z] relativos), su capa y si es una superficie. */
class Hit3(val x: Double, val y: Double, val z: Double, val layer: Int, val surface: Boolean)

object Pick3 {
    /**
     * Lo que se ve bajo el dedo en ([sx], [sy]) (píxeles): una línea o un punto a menos de [tol] píxeles que no esté tapado o, si no, la
     * superficie. [on]: qué capas se ven; [glass]: el terreno está transparente.
     */
    fun at(s: Scene3, c: Camera3, sx: Double, sy: Double, tol: Double, glass: Boolean = false, on: (Int) -> Boolean): Hit3? {
        // Con el terreno transparente, primero lo que se ve a través de él.
        if (glass) at(s, c, sx, sy, tol) { l -> on(l) && s.parts.none { it.layer == l && it.ramp } }?.let { return it }
        val ex = c.ex; val eye = c.eye(); val d = c.ray(sx, sy)
        var bestT = Double.MAX_VALUE; var hit: Hit3? = null
        for (p in s.parts) if (p.kind == Kind3.TRIS && on(p.layer)) {
            val v = p.v
            for (t in 0 until p.triangles) {
                val a = 4 * (p.idx?.get(3 * t) ?: 3 * t); val b = 4 * (p.idx?.get(3 * t + 1) ?: 3 * t + 1); val q = 4 * (p.idx?.get(3 * t + 2) ?: 3 * t + 2)
                // Rayo contra triángulo (Möller-Trumbore), con las alturas exageradas como se ven.
                val ax = v[a].toDouble(); val ay = v[a + 1].toDouble(); val az = v[a + 2] * ex
                val e1x = v[b] - ax; val e1y = v[b + 1] - ay; val e1z = v[b + 2] * ex - az
                val e2x = v[q] - ax; val e2y = v[q + 1] - ay; val e2z = v[q + 2] * ex - az
                val px = d[1] * e2z - d[2] * e2y; val py = d[2] * e2x - d[0] * e2z; val pz = d[0] * e2y - d[1] * e2x
                val det = e1x * px + e1y * py + e1z * pz
                if (abs(det) < 1e-12) continue
                val tx = eye[0] - ax; val ty = eye[1] - ay; val tz = eye[2] - az
                val u = (tx * px + ty * py + tz * pz) / det
                if (u < -1e-9 || u > 1 + 1e-9) continue
                val qx = ty * e1z - tz * e1y; val qy = tz * e1x - tx * e1z; val qz = tx * e1y - ty * e1x
                val w = (d[0] * qx + d[1] * qy + d[2] * qz) / det
                if (w < -1e-9 || u + w > 1 + 1e-9) continue
                val k = (e2x * qx + e2y * qy + e2z * qz) / det
                if (k > 0 && k < bestT) { bestT = k; hit = Hit3(eye[0] + d[0] * k, eye[1] + d[1] * k, (eye[2] + d[2] * k) / ex, p.layer, p.ramp) }
            }
        }
        // Las líneas y los puntos: el tramo más cercano al dedo que no quede detrás de la superficie.
        var near = tol; val out = DoubleArray(3); val pre = DoubleArray(3)
        for (p in s.parts) if (p.kind != Kind3.TRIS && on(p.layer)) {
            var have = false
            for (i in 0 until p.vertices) {
                val x = p.v[4 * i].toDouble(); val y = p.v[4 * i + 1].toDouble(); val z = p.v[4 * i + 2].toDouble()
                val ok = c.project(x, y, z, out)
                val joined = p.kind == Kind3.LINES && p.v[4 * i + 3] >= 0 && have
                if (ok) {
                    var f = 1.0
                    if (joined) {
                        val dx = out[0] - pre[0]; val dy = out[1] - pre[1]; val l = dx * dx + dy * dy
                        f = if (l < 1e-9) 1.0 else (((sx - pre[0]) * dx + (sy - pre[1]) * dy) / l).coerceIn(0.0, 1.0)
                    }
                    val qx = if (joined) pre[0] + (out[0] - pre[0]) * f else out[0]; val qy = if (joined) pre[1] + (out[1] - pre[1]) * f else out[1]
                    val far = hypot(qx - sx, qy - sy)
                    if (far < near) {
                        // De la pantalla al tramo de verdad: con perspectiva la mitad en pantalla no es la mitad del tramo.
                        val g = if (joined) { val w0 = pre[2]; val w1 = out[2]; f * w0 / (w1 + (w0 - w1) * f) } else 1.0
                        val j = if (joined) 4 * (i - 1) else 4 * i
                        val hx = p.v[j] + (x - p.v[j]) * g; val hy = p.v[j + 1] + (y - p.v[j + 1]) * g; val hz = p.v[j + 2] + (z - p.v[j + 2]) * g
                        val depth = c.depth(hx, hy, hz)
                        if (depth <= bestT * 1.01 + 0.05) { near = far; hit = Hit3(hx, hy, hz, p.layer, false) }
                    }
                }
                have = ok; if (ok) { pre[0] = out[0]; pre[1] = out[1]; pre[2] = out[2] }
            }
        }
        return hit
    }
}

/** Un arreglo de Float que crece. */
internal class FArr(cap: Int = 1024) {
    var a = FloatArray(cap); var n = 0
    fun add4(x: Float, y: Float, z: Float, c: Float) {
        if (n + 4 > a.size) a = a.copyOf(max(a.size * 2, n + 4))
        a[n] = x; a[n + 1] = y; a[n + 2] = z; a[n + 3] = c; n += 4
    }
    fun done(): FloatArray = if (a.size == n) a else a.copyOf(n)
}

/** Un arreglo de Int que crece. */
internal class NArr(cap: Int = 1024) {
    var a = IntArray(cap); var n = 0
    fun add3(x: Int, y: Int, z: Int) {
        if (n + 3 > a.size) a = a.copyOf(max(a.size * 2, n + 3))
        a[n] = x; a[n + 1] = y; a[n + 2] = z; n += 3
    }
    fun done(): IntArray = if (a.size == n) a else a.copyOf(n)
}
