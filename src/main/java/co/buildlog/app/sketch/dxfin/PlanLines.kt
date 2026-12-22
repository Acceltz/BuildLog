package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.View2D
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Lo que recibe el dibujo del plano (0.24.0), ya en la pantalla: tramos con su color y grosor, puntos sueltos, rellenos y tapas de
 * fondo. El orden de las llamadas es el orden de pintar.
 */
interface PlanSink {
    /** Tramos (x0, y0, x1, y1…, como `Canvas.drawLines`) de color [rgb] y grosor [lw] (centésimas de mm, como [LineStyle.lw]). */
    fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int)
    /** Puntos sueltos (x, y…). */
    fun points(rgb: Int, pts: FloatArray, n: Int)
    /**
     * Un relleno: [rings] anillos en [xy] (x, y…; el anillo k va del punto [ring] [k] al [ring] [k+1]), par-impar (las islas
     * quedan vacías). [wipe]: es una tapa de fondo (se pinta con el color del fondo, no con [rgb]).
     */
    fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int)

    /**
     * Tramos del patrón de un sombreado (revisión final): como [lines], pero van con el color de los rellenos (un patrón gris claro
     * no sale casi negro). Si no se distingue, son [lines].
     */
    fun pattern(rgb: Int, lw: Int, pts: FloatArray, n: Int) = lines(rgb, lw, pts, n)

    /**
     * Varios rellenos de un mismo color juntos, para pintarlos de una vez (revisión final: las puntas de las cotas, los triángulos
     * de una foto guardada): cada anillo es un relleno aparte, no una isla. Si no se distingue, uno por uno con [fill].
     */
    fun fills(rgb: Int, xy: FloatArray, ring: IntArray, rings: Int) {
        val one = IntArray(2)
        for (k in 0 until rings) { one[0] = ring[k]; one[1] = ring[k + 1]; fill(rgb, false, xy, one, 1) }
    }

    /**
     * Una polilínea con ancho propio (0.27.0): sus [n] números (x, y…) en [xy] y su ancho [px] en la pantalla; [closed]: vuelve al
     * comienzo. Si no se distingue, sus tramos con [lines].
     */
    fun wide(rgb: Int, px: Float, xy: FloatArray, n: Int, closed: Boolean) {
        val s = FloatArray(maxOf(0, 2 * n - 4))
        for (k in 0 until n / 2 - 1) for (j in 0 until 4) s[4 * k + j] = xy[2 * k + j]
        if (s.isNotEmpty()) lines(rgb, 0, s, s.size)
    }

    /**
     * Una imagen pegada en el plano (0.27.0), con sus cuatro esquinas en la pantalla: arriba a la izquierda, arriba a la derecha, abajo
     * a la derecha y abajo a la izquierda (x, y…).
     */
    fun pic(p: PicData, c: FloatArray) {}

    /** Desde aquí solo se pinta dentro del polígono [xy] (x, y… en la pantalla); nulo: se quita el último (0.27.1). */
    fun clip(xy: FloatArray?) {}

    /** Los rellenos tapan lo de abajo (una hoja): van en el orden del archivo (0.27.1). */
    val solid: Boolean get() = false
}

/**
 * Las líneas del plano de fondo, dibujadas por la app en el mismo lienzo que el dibujo (0.18.1). Antes iban al mapa como un
 * GeoJSON: con un plano grande (un DWG de 110 MB son 4 millones de vértices, un GeoJSON de 84 MB) el mapa del teléfono no las
 * alcanzaba a dibujar, y las que sí se veían se corrían un poco respecto al dibujo al mover la vista (el mapa se pinta en su propio
 * hilo, uno o dos cuadros después). Aquí hay versiones simplificadas para ver de lejos (como las teselas de un mapa: de lejos, una
 * curva de mil vértices son unos pocos) y de cada una solo se dibuja lo que cae en la pantalla. Todo se cuenta desde el centro del
 * plano ([cx], [cy]): con coordenadas de millones los Float no alcanzan.
 */
class PlanLines private constructor(internal val d: DxfDrawing, val cx: Double, val cy: Double, private val levels: Array<Level>,
                                    private val fx: Fills?) {

    /**
     * Los rellenos (0.24.0): cada grupo son polilíneas seguidas, de [head] a [end] − 1 (el borde y sus islas «JOIN»); [wipe]: es una
     * tapa de fondo; [box]: su rectángulo (desde el centro). Las polilíneas de relleno se cuentan seguidas: las de cada grupo
     * empiezan en [first]. [batch]: los grupos de un solo anillo que no son tapas, ordenados por color (se pintan de a un color).
     *
     * Solo si hay tapas (revisión final): de cada una, lo que va después y la cruza, que se pinta otra vez encima: las polilíneas
     * [after] desde [afterStart] [g] hasta [afterStart] [g + 1] y los grupos [afterFills]; los textos que tapa ([hidBy]: la tapa, −1
     * ninguna, −2 varias, que van en [hidMore]); [skip]: tapas que no se pintan (en un plano con demasiadas, las que no alcanzaron a
     * prepararse: mejor sin tapa que tapando lo que va encima).
     */
    internal class Fills(val head: IntArray, val end: IntArray, val wipe: BooleanArray, val box: FloatArray, val n: Int, val first: IntArray,
                         val batch: IntArray, val after: IntArray?, val afterStart: IntArray?, val afterFills: Array<IntArray?>?,
                         val hidBy: IntArray?, val hidMore: Map<Int, IntArray>?, val skip: BooleanArray?, levels: Int) {
        /**
         * De cada versión, la primera vez que se dibuja (revisión final; antes eran todas las versiones por todos los rellenos, desde
         * el principio): dónde está en ella cada polilínea de relleno (como [first]) y después cada una de [after]; −1 si no está.
         */
        val q = java.util.concurrent.atomic.AtomicReferenceArray<IntArray>(levels)
    }

    /** El [i]-ésimo texto del plano queda debajo de una tapa de fondo (no se dibuja). */
    fun textHidden(i: Int): Boolean = (fx?.hidBy?.getOrNull(i) ?: -1) != -1

    /**
     * Lo mismo, con las capas que se ven [visible] (revisión final): una tapa de una capa oculta en «Capas del plano» no se pinta, y
     * los textos que tapaba se ven otra vez.
     */
    fun textHidden(i: Int, visible: BooleanArray): Boolean {
        val f = fx ?: return false
        val by = f.hidBy?.getOrNull(i) ?: return false
        fun shown(g: Int): Boolean { val l = d.lines.layer[f.head[g]]; return !(l in visible.indices && !visible[l]) }
        return when (by) {
            -1 -> false
            -2 -> f.hidMore?.get(i)?.any { shown(it) } == true
            else -> shown(by)
        }
    }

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

    /**
     * Lo que se dibujó en el último cuadro: la versión, cuántos segmentos y cuántos vértices de líneas, con lo que se volvió a pintar
     * encima de las tapas de fondo (para las pruebas).
     */
    var lastLevel = 0; private set
    var lastSegments = 0; private set
    var lastVertices = 0; private set

    /** Las imágenes pegadas, en el orden del archivo. */
    private val pics = d.pics.sortedBy { it.order }

    // Uno por hilo (0.23): la imagen de la medida y la vista de la tarjeta se dibujan fuera del hilo de la pantalla mientras el
    // plano se dibuja en él; con uno solo se mezclaban líneas de los dos.
    private val bufs = ThreadLocal.withInitial { FloatArray(BUF) }
    private val wideBufs = ThreadLocal.withInitial { FloatArray(BUF) }

    /**
     * Dibuja lo que se ve con la vista [v] (del sistema del esquema a la pantalla de [w] × [h]) y el plano puesto con [fit]: de a
     * un color, [lines] recibe segmentos (x0, y0, x1, y1…, como `Canvas.drawLines`) y [points] los puntos sueltos. [visible]: las
     * capas que se ven (por número). Devuelve cuántos segmentos salieron.
     */
    fun draw(v: View2D, fit: Fit, w: Float, h: Float, visible: BooleanArray,
             lines: (rgb: Int, pts: FloatArray, n: Int) -> Unit, points: (rgb: Int, pts: FloatArray, n: Int) -> Unit): Int {
        val lf = lines; val pf = points
        return draw(v, fit, w, h, visible, object : PlanSink {
            override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) = lf(rgb, pts, n)
            override fun points(rgb: Int, pts: FloatArray, n: Int) = pf(rgb, pts, n)
            override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) {}
        })
    }

    /**
     * Lo mismo con estilos (0.24.0): rellenos debajo, líneas con su grosor y su tipo de línea (los trazos se ven si el patrón mide
     * en la pantalla al menos [MIN_PATTERN_PX]; si no, continua, como AutoCAD), puntos y, al final, las tapas de fondo con lo que
     * va después de ellas pintado otra vez encima.
     */
    fun draw(v: View2D, fit: Fit, w: Float, h: Float, visible: BooleanArray, sink: PlanSink): Int = draw(v, fit, 0f, 0f, w, h, visible, sink, 1.0)

    /**
     * Lo mismo, solo en el rectángulo de la pantalla de ([x0], [y0]) a ([w], [h]) (0.27.0: la ventana de una hoja). [dashK]: por cuánto se
     * agrandan los trazos de los tipos de línea (en las hojas se miden en el papel).
     */
    fun draw(v: View2D, fit: Fit, x0: Float, y0: Float, w: Float, h: Float, visible: BooleanArray, sink: PlanSink, dashK: Double): Int {
        if (w <= x0 || h <= y0) return 0
        val m = Homog.of(v, fit, cx, cy)
        // Lo que se ve, en el plano: las cuatro esquinas de la pantalla llevadas al plano (con un margen).
        var u0 = Double.MAX_VALUE; var v0 = Double.MAX_VALUE; var u1 = -Double.MAX_VALUE; var v1 = -Double.MAX_VALUE
        for ((px, py) in arrayOf(x0 to y0, w to y0, w to h, x0 to h, (x0 + w) / 2 to y0)) {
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
        fills(k, m, visible, u0, v0, u1, v1, sink)
        // Un solo [Out] para el cuadro: el tope de trazos de los tipos de línea es uno, también para lo que va encima de las tapas.
        val o = Out(sink, dashK)
        val vs = segments(levels[k], o, m, visible, u0, v0, u1, v1, ppu)
        val n = o.total
        lastSegments = n
        dots(m, visible, u0, v0, u1, v1) { rgb, pts, c -> sink.points(rgb, pts, c) }
        lastVertices = vs + wipeouts(k, o, m, visible, u0, v0, u1, v1, ppu, sink, MAX_VERTICES - vs)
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
            // Ni bordes que no se dibujan ni tramos de patrones de sombreado (revisión final).
            val st = ls.style(i)
            if (LineStyle.has(st, LineStyle.NOLINE) || LineStyle.has(st, LineStyle.PATTERN)) continue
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

    /** Los tramos que salen hacia [sink], de a un color y grosor (y aparte los de los patrones de sombreado). */
    private inner class Out(val sink: PlanSink, val dashK: Double) {
        /** Polilíneas con ancho que aún caben en este cuadro (0.27.0). */
        var wides = MAX_WIDE
        val buf = bufs.get()!!
        var n = 0; var rgb = Int.MIN_VALUE; var lw = -1; var pat = false; var total = 0
        /** Trazos de tipos de línea que aún caben en este cuadro. */
        var dashes = MAX_DASHES
        fun use(c: Int, w: Int, p: Boolean) { if (c != rgb || w != lw || p != pat) { flush(); rgb = c; lw = w; pat = p } }
        fun seg(x0: Float, y0: Float, x1: Float, y1: Float) {
            if (n + 4 > BUF) flush()
            buf[n] = x0; buf[n + 1] = y0; buf[n + 2] = x1; buf[n + 3] = y1; n += 4
        }
        fun flush() {
            if (n == 0) return
            if (pat) sink.pattern(rgb, lw, buf, n) else sink.lines(rgb, lw, buf, n)
            total += n / 4; n = 0
        }
    }

    /** La polilínea [q] de [lv] es de una capa que se ve y su rectángulo cae en la pantalla. */
    private fun shown(lv: Level, q: Int, visible: BooleanArray, u0: Double, v0: Double, u1: Double, v1: Double): Boolean {
        val l = d.lines.layer[lv.src[q]]
        if (l in visible.indices && !visible[l]) return false
        val b = 4 * q
        return !(lv.box[b] > u1 || lv.box[b + 2] < u0 || lv.box[b + 1] > v1 || lv.box[b + 3] < v0)
    }

    /** Las líneas de [lv] que se ven, a [o]. Devuelve cuántos vértices dibujó. */
    private fun segments(lv: Level, o: Out, m: Homog, visible: BooleanArray, u0: Double, v0: Double, u1: Double, v1: Double, ppu: Double): Int {
        val ls = d.lines
        var vs = 0
        for (q in 0 until lv.n) {
            if (!shown(lv, q, visible, u0, v0, u1, v1)) continue
            val i = lv.src[q]
            val st = ls.style(i)
            if (LineStyle.has(st, LineStyle.NOLINE)) continue
            o.use(ls.rgb[i], LineStyle.lw(st), LineStyle.has(st, LineStyle.PATTERN))
            val s = lv.from(q, ls); val e = lv.to(q, ls)
            line(o, m, lv.xy, s, e, i, st, ppu, u0, v0, u1, v1)
            vs += e - s
        }
        o.flush()
        return vs
    }

    /** La polilínea [i] con su ancho (0.27.0), si de aquí se nota y es continua; si no, como una línea ([poly]). */
    private fun line(o: Out, m: Homog, fxy: FloatArray?, s: Int, e: Int, i: Int, style: Int, ppu: Double, u0: Double, v0: Double, u1: Double, v1: Double) {
        val px = d.lines.wide(i) * ppu
        // Una demarcación segmentada se ve segmentada: con sus trazos, aunque finos.
        val dashed = d.linetype(style)?.let { it.length * o.dashK * ppu >= MIN_PATTERN_PX } == true
        if (px < MIN_WIDE_PX || o.wides <= 0 || dashed) { poly(o, m, fxy, s, e, style, ppu, u0, v0, u1, v1); return }
        val dxy = d.lines.xy
        var b = wideBufs.get()!!
        if (b.size < 2 * (e - s)) { b = FloatArray(2 * (e - s)); wideBufs.set(b) }
        var n = 0
        for (k in s until e) {
            val u: Double; val w: Double
            if (fxy == null) { u = dxy[2 * k] - cx; w = dxy[2 * k + 1] - cy } else { u = fxy[2 * k].toDouble(); w = fxy[2 * k + 1].toDouble() }
            val den = m.g * u + m.h * w + m.i
            if (den <= 1e-6) { poly(o, m, fxy, s, e, style, ppu, u0, v0, u1, v1); return }
            b[n++] = ((m.a * u + m.b * w + m.c) / den).toFloat(); b[n++] = ((m.d * u + m.e * w + m.f) / den).toFloat()
        }
        o.flush(); o.wides--
        val closed = n > 6 && b[0] == b[n - 2] && b[1] == b[n - 1]
        o.sink.wide(d.lines.rgb[i], px.toFloat(), b, if (closed) n - 2 else n, closed)
        o.total += e - s - 1
    }

    private fun picShown(g: PlanPic, visible: BooleanArray, u0: Double, v0: Double, u1: Double, v1: Double): Boolean {
        if (g.layer in visible.indices && !visible[g.layer]) return false
        val x = g.ox - cx; val y = g.oy - cy
        return x + max(0.0, g.ux) + max(0.0, g.vx) >= u0 && x + min(0.0, g.ux) + min(0.0, g.vx) <= u1 &&
            y + max(0.0, g.uy) + max(0.0, g.vy) >= v0 && y + min(0.0, g.uy) + min(0.0, g.vy) <= v1
    }

    /** Una imagen pegada, si se ve (0.27.0). */
    private fun pic(g: PlanPic, m: Homog, visible: BooleanArray, u0: Double, v0: Double, u1: Double, v1: Double, sink: PlanSink) {
        if (!picShown(g, visible, u0, v0, u1, v1)) return
        val x = doubleArrayOf(g.ox + g.vx, g.ox + g.vx + g.ux, g.ox + g.ux, g.ox); val y = doubleArrayOf(g.oy + g.vy, g.oy + g.vy + g.uy, g.oy + g.uy, g.oy)
        val c = FloatArray(8)
        for (k in 0 until 4) {
            val u = x[k] - cx; val w = y[k] - cy
            val den = m.g * u + m.h * w + m.i
            if (den <= 1e-6) return
            c[2 * k] = ((m.a * u + m.b * w + m.c) / den).toFloat(); c[2 * k + 1] = ((m.d * u + m.e * w + m.f) / den).toFloat()
        }
        sink.pic(g.data, c)
    }

    /**
     * Una polilínea (vértices [s] a [e] − 1 de [fxy], una versión simplificada, o del plano si es nula) a [o]: continua, o con los
     * trazos de su tipo de línea si se alcanzan a ver. El patrón sigue de un vértice al otro (como PLINEGEN de AutoCAD): las curvas
     * son muchos tramos cortos.
     */
    private fun poly(o: Out, m: Homog, fxy: FloatArray?, s: Int, e: Int, style: Int, ppu: Double,
                     u0: Double, v0: Double, u1: Double, v1: Double) {
        val dxy = d.lines.xy
        val lt = d.linetype(style)
        if (lt == null || !(lt.length > 0) || lt.length * o.dashK * ppu < MIN_PATTERN_PX || o.dashes <= 0) {
            var px = 0f; var py = 0f; var ok = false
            for (k in s until e) {
                val u: Double; val w: Double
                if (fxy == null) { u = dxy[2 * k] - cx; w = dxy[2 * k + 1] - cy } else { u = fxy[2 * k].toDouble(); w = fxy[2 * k + 1].toDouble() }
                val den = m.g * u + m.h * w + m.i
                // Detrás de la cámara (vista inclinada): ese tramo no se dibuja.
                if (den <= 1e-6) { ok = false; continue }
                val x = ((m.a * u + m.b * w + m.c) / den).toFloat(); val y = ((m.d * u + m.e * w + m.f) / den).toFloat()
                if (ok) o.seg(px, py, x, y)
                px = x; py = y; ok = true
            }
            return
        }
        val ds = if (o.dashK == 1.0) lt.dashes else DoubleArray(lt.dashes.size) { lt.dashes[it] * o.dashK }
        val per = lt.length * o.dashK
        val dot = 1.5 / ppu
        // Dónde va el patrón: el elemento [j] y lo que le falta [left].
        var j = 0
        var left = abs(ds[0])
        fun next() { j = (j + 1) % ds.size; left = abs(ds[j]) }
        // Avanza el patrón [dist] sin dibujar (lo que queda fuera de la pantalla): tras un patrón entero se vuelve al mismo punto.
        fun skip(dist: Double) {
            var r = dist % per
            var g = 0
            while (r > 1e-12 && g++ < 4 * ds.size + 4) {
                if (ds[j] == 0.0) { next(); continue }
                val step = minOf(left, r); r -= step; left -= step
                if (left <= 1e-12) next()
            }
        }
        fun emit(au: Double, aw: Double, bu: Double, bw: Double) {
            val da = m.g * au + m.h * aw + m.i; val db = m.g * bu + m.h * bw + m.i
            if (da <= 1e-6 || db <= 1e-6) return
            o.seg(((m.a * au + m.b * aw + m.c) / da).toFloat(), ((m.d * au + m.e * aw + m.f) / da).toFloat(),
                ((m.a * bu + m.b * bw + m.c) / db).toFloat(), ((m.d * bu + m.e * bw + m.f) / db).toFloat())
            o.dashes--
        }
        var lu = 0.0; var lw = 0.0
        for (k in s until e) {
            val u: Double; val w: Double
            if (fxy == null) { u = dxy[2 * k] - cx; w = dxy[2 * k + 1] - cy } else { u = fxy[2 * k].toDouble(); w = fxy[2 * k + 1].toDouble() }
            if (k > s) {
                val du = u - lu; val dw = w - lw
                val len = hypot(du, dw)
                // La parte del tramo que cae en lo que se ve (Liang–Barsky); lo demás solo corre el patrón.
                var ta = 0.0; var tb = 1.0
                fun clip(pp: Double, qq: Double) {
                    if (pp == 0.0) { if (qq < 0) { ta = 1.0; tb = 0.0 } }
                    else { val r = qq / pp; if (pp < 0) { if (r > ta) ta = r } else if (r < tb) tb = r }
                }
                clip(-du, lu - u0); clip(du, u1 - lu); clip(-dw, lw - v0); clip(dw, v1 - lw)
                if (len <= 0.0 || ta >= tb) { skip(len) }
                else if (o.dashes <= 0) {
                    // Sin más trazos en este cuadro: lo que queda, continuo.
                    emit(lu + du * ta, lw + dw * ta, lu + du * tb, lw + dw * tb)
                    skip(len)
                } else {
                    skip(ta * len)
                    var t = ta * len
                    val end = tb * len
                    var guard = 0
                    while (t < end && guard++ < 100_000) {
                        val el = ds[j]
                        if (el == 0.0) {
                            // Un punto: un trazo cortísimo (1,5 píxeles), sin gastar largo del patrón.
                            val a = t / len; val b = minOf(len, t + dot) / len
                            emit(lu + du * a, lw + dw * a, lu + du * b, lw + dw * b)
                            next(); continue
                        }
                        val step = minOf(left, end - t)
                        if (el > 0) { val a = t / len; val b = (t + step) / len; emit(lu + du * a, lw + dw * a, lu + du * b, lw + dw * b) }
                        t += step; left -= step
                        if (left <= 1e-12) next()
                    }
                    skip(len - end)
                }
            }
            lu = u; lw = w
        }
    }

    /**
     * Los rellenos que se ven (sin las tapas de fondo) y las imágenes pegadas, con las coordenadas de la versión [k]. Si el relleno tapa
     * ([PlanSink.solid]: una hoja) o se ve una imagen, en el orden del archivo (0.27.1: el fondo de un logo tapaba sus letras, y una foto, las
     * flechas de encima). Si no, primero los que tienen islas y luego los de un solo anillo, de a un color por vez en una sola llamada (revisión
     * final: antes era una por relleno y por cuadro). A lo sumo [MAX_FILLS] por cuadro.
     */
    private fun fills(k: Int, m: Homog, visible: BooleanArray, u0: Double, v0: Double, u1: Double, v1: Double, sink: PlanSink) {
        var np = 0
        fun picsTo(order: Int) { while (np < pics.size && pics[np].order <= order) pic(pics[np++], m, visible, u0, v0, u1, v1, sink) }
        val f = fx
        if (f != null) {
            val map = qMap(f, k)
            var left = MAX_FILLS
            val lv = levels[k]; val ls = d.lines
            val dxy = ls.xy; val fxy = lv.xy
            val fb = fillBufs.get()!!
            var n = 0; var rings = 0; var rgb = Int.MIN_VALUE
            fun flush() { if (rings > 0) { fb.ring[rings] = n / 2; sink.fills(rgb, fb.xy, fb.ring, rings) }; n = 0; rings = 0 }
            // Uno de un solo anillo: se junta con los que van de su color.
            fun one(g: Int) {
                val q = map[f.first[g]]
                if (q < 0) return
                val s = lv.from(q, ls); val e = lv.to(q, ls)
                if (e - s < 3) return
                val c = ls.rgb[f.head[g]]
                if (c != rgb || n + 2 * (e - s) > BATCH) { flush(); rgb = c }
                if (n + 2 * (e - s) > fb.xy.size) fb.xy = fb.xy.copyOf(maxOf(fb.xy.size * 2, n + 2 * (e - s)))
                if (rings + 2 > fb.ring.size) fb.ring = fb.ring.copyOf(fb.ring.size * 2)
                val n0 = n
                for (j in s until e) {
                    val u: Double; val w: Double
                    if (fxy == null) { u = dxy[2 * j] - cx; w = dxy[2 * j + 1] - cy } else { u = fxy[2 * j].toDouble(); w = fxy[2 * j + 1].toDouble() }
                    val den = m.g * u + m.h * w + m.i
                    if (den <= 1e-6) { n = n0; return } // detrás de la cámara: ese relleno no se pinta
                    fb.xy[n++] = ((m.a * u + m.b * w + m.c) / den).toFloat(); fb.xy[n++] = ((m.d * u + m.e * w + m.f) / den).toFloat()
                }
                fb.ring[rings++] = n0 / 2
            }
            val inOrder = sink.solid || pics.any { picShown(it, visible, u0, v0, u1, v1) }
            for (g in 0 until f.n) {
                val single = f.end[g] - f.head[g] == 1
                if (f.wipe[g] || single && !inOrder || !groupShown(f, g, visible, u0, v0, u1, v1)) continue
                if (--left < 0) break
                if (np < pics.size && pics[np].order <= f.head[g]) { flush(); picsTo(f.head[g]) }
                if (single) one(g) else { flush(); fillGroup(f, g, k, m, sink, map) }
            }
            if (!inOrder) for (g in f.batch) {
                if (!groupShown(f, g, visible, u0, v0, u1, v1)) continue
                if (--left < 0) break
                one(g)
            }
            flush()
        }
        picsTo(Int.MAX_VALUE)
    }

    /**
     * Dónde está cada polilínea de relleno y cada una de [Fills.after] en la versión [k] ([Fills.q]); se arma la primera vez que se
     * dibuja esa versión.
     */
    private fun qMap(f: Fills, k: Int): IntArray {
        f.q.get(k)?.let { return it }
        val lv = levels[k]
        val pos = IntArray(d.lines.count) { -1 }
        for (q in 0 until lv.n) pos[lv.src[q]] = q
        val base = f.first[f.n]
        val after = f.after
        val m = IntArray(base + (after?.size ?: 0))
        for (g in 0 until f.n) { val h = f.head[g]; val b = f.first[g]; for (t in 0 until f.end[g] - h) m[b + t] = pos[h + t] }
        if (after != null) for (a in after.indices) m[base + a] = pos[after[a]]
        f.q.compareAndSet(k, null, m)
        return f.q.get(k)
    }

    private fun groupShown(f: Fills, g: Int, visible: BooleanArray, u0: Double, v0: Double, u1: Double, v1: Double): Boolean {
        val l = d.lines.layer[f.head[g]]
        if (l in visible.indices && !visible[l]) return false
        val b = 4 * g
        return !(f.box[b] > u1 || f.box[b + 2] < u0 || f.box[b + 1] > v1 || f.box[b + 3] < v0)
    }

    private class FillBuf { var xy = FloatArray(4096); var ring = IntArray(64) }
    private val fillBufs = ThreadLocal.withInitial { FillBuf() }

    /** Pinta el grupo [g]. Con [ring], devuelve su borde en la pantalla (nulo: no se pintó). */
    private fun fillGroup(f: Fills, g: Int, k: Int, m: Homog, sink: PlanSink, map: IntArray, ring: Boolean = false): FloatArray? {
        val lv = levels[k]; val ls = d.lines
        val fb = fillBufs.get()!!
        var n = 0; var rings = 0
        val dxy = ls.xy; val fxy = lv.xy
        for (t in 0 until f.end[g] - f.head[g]) {
            val q = map[f.first[g] + t]
            if (q < 0) continue
            val s = lv.from(q, ls); val e = lv.to(q, ls)
            if (e - s < 3) continue
            if (n + 2 * (e - s) > fb.xy.size) fb.xy = fb.xy.copyOf(maxOf(fb.xy.size * 2, n + 2 * (e - s)))
            if (rings + 2 > fb.ring.size) fb.ring = fb.ring.copyOf(fb.ring.size * 2)
            fb.ring[rings++] = n / 2
            for (j in s until e) {
                val u: Double; val w: Double
                if (fxy == null) { u = dxy[2 * j] - cx; w = dxy[2 * j + 1] - cy } else { u = fxy[2 * j].toDouble(); w = fxy[2 * j + 1].toDouble() }
                val den = m.g * u + m.h * w + m.i
                if (den <= 1e-6) return null // detrás de la cámara: el relleno no se pinta
                fb.xy[n++] = ((m.a * u + m.b * w + m.c) / den).toFloat(); fb.xy[n++] = ((m.d * u + m.e * w + m.f) / den).toFloat()
            }
        }
        if (rings == 0) return null
        fb.ring[rings] = n / 2
        sink.fill(ls.rgb[f.head[g]], f.wipe[g], fb.xy, fb.ring, rings)
        return if (ring) fb.xy.copyOf(2 * fb.ring[1]) else null
    }

    /**
     * Cada tapa de fondo que se ve y, encima, lo que va después de ella en el archivo y la cruza: de la versión [k] (de lejos, la
     * simplificada), solo lo que cae en la pantalla, a [o] (el mismo del resto del cuadro) y sin pasar de [budget] vértices (revisión
     * final: antes era todo con su detalle completo, en cada tapa, y un plano con 54 tapas y miles de curvas largas no alcanzaba a
     * dibujarse). Lo que se repinta no se sale de la tapa (0.27.1: un relleno grande que la tocaba escondía las líneas de toda su zona). Una tapa cuyo «encima» ya no cabe no se pinta: mejor sin tapa que tapando lo que va encima. Devuelve cuántos
     * vértices dibujó.
     */
    private fun wipeouts(k: Int, o: Out, m: Homog, visible: BooleanArray, u0: Double, v0: Double, u1: Double, v1: Double, ppu: Double,
                         sink: PlanSink, budget: Int): Int {
        val f = fx ?: return 0
        val after = f.after ?: return 0
        val starts = f.afterStart ?: return 0
        val lv = levels[k]; val ls = d.lines
        val map = qMap(f, k)
        val base = f.first[f.n]
        var left = budget
        for (g in 0 until f.n) {
            if (!f.wipe[g] || f.skip?.get(g) == true || !groupShown(f, g, visible, u0, v0, u1, v1)) continue
            val a0 = starts[g]; val a1 = starts[g + 1]
            var cost = 0
            for (a in a0 until a1) {
                val q = map[base + a]
                if (q >= 0 && shown(lv, q, visible, u0, v0, u1, v1)) cost += lv.to(q, ls) - lv.from(q, ls)
            }
            if (cost > 0 && cost > left) continue
            val edge = fillGroup(f, g, k, m, sink, map, ring = true) ?: continue
            left -= cost
            sink.clip(edge)
            f.afterFills?.get(g)?.let { for (h in it) if (groupShown(f, h, visible, u0, v0, u1, v1)) fillGroup(f, h, k, m, sink, map) }
            // Las imágenes que van después de la tapa y la cruzan (0.27.0).
            for (p in pics) if (p.order > f.head[g]) pic(p, m, visible, max(u0, f.box[4 * g].toDouble()), max(v0, f.box[4 * g + 1].toDouble()),
                min(u1, f.box[4 * g + 2].toDouble()), min(v1, f.box[4 * g + 3].toDouble()), sink)
            for (a in a0 until a1) {
                val q = map[base + a]
                if (q < 0 || !shown(lv, q, visible, u0, v0, u1, v1)) continue
                val i = lv.src[q]
                val st = ls.style(i)
                o.use(ls.rgb[i], LineStyle.lw(st), LineStyle.has(st, LineStyle.PATTERN))
                line(o, m, lv.xy, lv.from(q, ls), lv.to(q, ls), i, st, ppu, u0, v0, u1, v1)
            }
            o.flush()
            sink.clip(null)
        }
        return budget - left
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
        /** Un tipo de línea se ve con sus trazos si el patrón mide en la pantalla al menos esto (píxeles); si no, continua. */
        const val MIN_PATTERN_PX = 6.0
        /** Trazos de tipos de línea en un cuadro; los que pasen, continuos. */
        const val MAX_DASHES = 400_000
        /** El ancho de una polilínea se nota desde estos píxeles (0.27.0), y cuántas se pintan así en un cuadro. */
        const val MIN_WIDE_PX = 1.6
        const val MAX_WIDE = 15_000
        /** Lo que se vuelve a pintar encima de cada tapa de fondo, y de todas juntas. */
        const val MAX_AFTER = 10_000
        const val MAX_AFTER_ALL = 50_000
        /** Rellenos que se pintan en un cuadro (revisión final). */
        const val MAX_FILLS = 60_000
        /** Números (x, y…) de los rellenos de un color que van en una sola llamada. */
        private const val BATCH = 1 shl 15
        /** Revisiones (polilíneas y textos) para preparar las tapas de fondo de un plano. */
        const val MAX_WIPE_SCAN = 60_000_000L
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
            // Primero las que tienen ancho, en el orden del archivo: de cerca son una franja maciza y taparían lo que va encima (0.27.1).
            // shortcut: de lejos, cada cambio de color entre ellas es una llamada de dibujo (en 217 planos reales, 50 a lo sumo); si un plano trae
            // miles alternadas y se traba, ordenarlas así solo cuando se ven anchas.
            // Las demás, de a un color y grosor (y los patrones de sombreado aparte): los índices ordenados así (sin crear un objeto por línea).
            val keys = LongArray(ls.count) {
                val st = ls.style(it)
                if (ls.wide(it) > 0f) Long.MIN_VALUE or it.toLong() else (LineStyle.lw(st).toLong() shl 56) or ((ls.rgb[it].toLong() and 0xFFFFFFL) shl 32) or
                    (if (LineStyle.has(st, LineStyle.PATTERN)) 1L shl 31 else 0L) or it.toLong()
            }
            keys.sort()
            val order = IntArray(ls.count) { (keys[it] and 0x7FFFFFFFL).toInt() }
            val box0 = FloatArray(4 * ls.count)
            for (q in 0 until ls.count) {
                val i = order[q]
                var a = Double.MAX_VALUE; var b = Double.MAX_VALUE; var c = -Double.MAX_VALUE; var e = -Double.MAX_VALUE
                for (k in ls.start[i] until ls.start[i + 1]) {
                    val u = ls.xy[2 * k] - cx; val v = ls.xy[2 * k + 1] - cy
                    if (u < a) a = u; if (u > c) c = u; if (v < b) b = v; if (v > e) e = v
                }
                val half = ls.wide(i) / 2.0
                a -= half; b -= half; c += half; e += half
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
            return PlanLines(d, cx, cy, levels.toTypedArray(), fills(d, levels, cx, cy, cancelled))
        }

        /** Los rellenos y las tapas de fondo del plano (nulo si no hay): ver [Fills]. */
        private fun fills(d: DxfDrawing, levels: List<Level>, cx: Double, cy: Double, cancelled: () -> Boolean): Fills? {
            val ls = d.lines
            val st = ls.styles ?: return null
            val head = IArr(); val end = IArr()
            for (i in 0 until ls.count) {
                val s = st[i]
                if (!LineStyle.has(s, LineStyle.FILL)) continue
                if (LineStyle.has(s, LineStyle.JOIN) && end.n > 0 && end.a[end.n - 1] == i) end.a[end.n - 1] = i + 1
                else { head.add(i); end.add(i + 1) }
            }
            val n = head.n
            if (n == 0) return null
            val first = IntArray(n + 1)
            for (g in 0 until n) first[g + 1] = first[g] + (end.a[g] - head.a[g])
            val wipe = BooleanArray(n) { LineStyle.has(st[head.a[it]], LineStyle.WIPEOUT) }
            // Rectángulo de cada grupo, desde el centro.
            val box = FloatArray(4 * n)
            for (g in 0 until n) {
                var a = Double.MAX_VALUE; var b = Double.MAX_VALUE; var c = -Double.MAX_VALUE; var e = -Double.MAX_VALUE
                for (i in head.a[g] until end.a[g]) for (k in ls.start[i] until ls.start[i + 1]) {
                    val u = ls.xy[2 * k] - cx; val v = ls.xy[2 * k + 1] - cy
                    if (u < a) a = u; if (u > c) c = u; if (v < b) b = v; if (v > e) e = v
                }
                box[4 * g] = a.toFloat(); box[4 * g + 1] = b.toFloat(); box[4 * g + 2] = c.toFloat(); box[4 * g + 3] = e.toFloat()
            }
            // Los de un solo anillo que no son tapas, por color (para pintarlos de a un color); el orden del archivo entre los del mismo.
            val single = IntArrayBuilder()
            for (g in 0 until n) if (!wipe[g] && end.a[g] - head.a[g] == 1) single.add(g)
            val sg = single.toArray()
            val bk = LongArray(sg.size) { ((ls.rgb[head.a[sg[it]]].toLong() and 0xFFFFFFL) shl 32) or sg[it].toLong() }
            bk.sort()
            val batch = IntArray(bk.size) { (bk[it] and 0xFFFFFFFFL).toInt() }
            val heads = head.a.copyOf(n); val ends = end.a.copyOf(n)
            // Sin tapas, nada más (revisión final: no se arma lo de las tapas).
            if (!wipe.any { it }) return Fills(heads, ends, wipe, box, n, first, batch, null, null, null, null, null, null, levels.size)
            // Lo que va después de cada tapa y la cruza; y los textos que tapan.
            val afterAll = IntArrayBuilder(); val afterStart = IntArray(n + 1)
            val afterFills = arrayOfNulls<IntArray>(n)
            var hidBy: IntArray? = null
            val hidMore = HashMap<Int, IntArray>()
            val groupOf = IntArray(ls.count) { -1 }
            for (g in 0 until n) for (i in head.a[g] until end.a[g]) groupOf[i] = g
            val lv0 = levels[0]
            val pBox = FloatArray(4 * ls.count)
            for (q in 0 until lv0.n) System.arraycopy(lv0.box, 4 * q, pBox, 4 * lv0.src[q], 4)
            var total = 0
            // Lo que se revisa en total (polilíneas y textos por tapa): con muchísimas tapas en un plano enorme, las que no alcanzan no se pintan.
            var scan = 0L
            var skip: BooleanArray? = null
            for (g in 0 until n) {
                afterStart[g] = afterAll.size
                if (!wipe[g]) continue
                if (cancelled()) throw java.util.concurrent.CancellationException("Plano cambiado")
                scan += (ls.count - end.a[g]) + d.texts.size
                if (scan > MAX_WIPE_SCAN) { (skip ?: BooleanArray(n).also { skip = it })[g] = true; continue }
                val bx0 = box[4 * g]; val by0 = box[4 * g + 1]; val bx1 = box[4 * g + 2]; val by1 = box[4 * g + 3]
                val fl = IntArrayBuilder()
                var lines = 0
                var lastGroup = -1
                for (i in end.a[g] until ls.count) {
                    if (pBox[4 * i] > bx1 || pBox[4 * i + 2] < bx0 || pBox[4 * i + 1] > by1 || pBox[4 * i + 3] < by0) continue
                    val h = groupOf[i]
                    if (if (h >= 0) h == lastGroup || wipe[h] else LineStyle.has(st[i], LineStyle.NOLINE)) continue
                    // Ya no cabe lo que va encima: esa tapa no se pinta (0.27.1: se pintaba y escondía lo que faltaba).
                    if (lines + fl.size >= MAX_AFTER || total + lines + fl.size >= MAX_AFTER_ALL) { (skip ?: BooleanArray(n).also { skip = it })[g] = true; break }
                    if (h >= 0) { fl.add(h); lastGroup = h } else { afterAll.add(i); lines++ }
                }
                // La que no se pinta no gasta el cupo de las demás.
                if (skip?.get(g) == true) { afterAll.cut(afterStart[g]); continue }
                total += lines + fl.size
                if (fl.size > 0) afterFills[g] = fl.toArray()
                // Textos de antes de la tapa con su punto adentro.
                for ((ti, t) in d.texts.withIndex()) {
                    if (t.order > head.a[g]) continue
                    val u = (t.x - cx).toFloat(); val v = (t.y - cy).toFloat()
                    if (u < bx0 || u > bx1 || v < by0 || v > by1) continue
                    if (!inside(ls, head.a[g], end.a[g], t.x, t.y)) continue
                    val hb = hidBy ?: IntArray(d.texts.size) { -1 }.also { hidBy = it }
                    when (val was = hb[ti]) {
                        -1 -> hb[ti] = g
                        -2 -> hidMore[ti] = hidMore[ti]!! + g
                        else -> { hidMore[ti] = intArrayOf(was, g); hb[ti] = -2 }
                    }
                }
            }
            afterStart[n] = afterAll.size
            return Fills(heads, ends, wipe, box, n, first, batch, afterAll.toArray(), afterStart, afterFills, hidBy,
                hidMore.ifEmpty { null }, skip, levels.size)
        }

        /** El punto ([x], [y]) cae dentro de los anillos [from] a [to] − 1 (par-impar). */
        private fun inside(ls: Polys, from: Int, to: Int, x: Double, y: Double): Boolean {
            var c = false
            for (i in from until to) {
                val s = ls.start[i]; val e = ls.start[i + 1]
                var k = e - 1
                for (j in s until e) {
                    val xi = ls.xy[2 * j]; val yi = ls.xy[2 * j + 1]; val xk = ls.xy[2 * k]; val yk = ls.xy[2 * k + 1]
                    if ((yi > y) != (yk > y) && x < (xk - xi) * (y - yi) / (yk - yi) + xi) c = !c
                    k = j
                }
            }
            return c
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
    /** Quita lo último, hasta quedar en [n]. */
    fun cut(n: Int) { size = n }
    fun toArray(): IntArray = a.copyOf(size)
}
