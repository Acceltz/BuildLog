package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.*

/** Datos que no cuadran en una entidad: se salta esa entidad (sin la pila, que no sirve aquí y cuesta). */
internal class Bad : Exception() { override fun fillInStackTrace() = this }

/**
 * Lo que comparten el lector de DXF y el de DWG: las capas, los bloques, las curvas pasadas a tramos rectos (arcos, «bulge»,
 * elipses y NURBS), el desarme de los bloques insertados con sus topes y el [DxfDrawing] final. Cada lector lee su formato y
 * entrega aquí entidades en un [Bag] (el de un bloque o [scratch] para el espacio modelo, que se dibuja con [flush]).
 */
internal abstract class PlanBuilder(val lim: DxfLimits, val cancelled: () -> Boolean) {
    // ---------- capas, bloques y resultado ----------
    /** [lt]: el tipo de línea de la capa (0 continua o el número que dio [linetype]); [lw]: su grosor en centésimas de mm (0.24.0). */
    class LB(val name: String, var rgb: Int, var off: Boolean, var frozen: Boolean) { var count = 0; var lt = 0; var lw = LineStyle.LW_DEFAULT }
    val layers = ArrayList<LB>()
    private val layerIdx = HashMap<String, Int>()
    val blocks = HashMap<String, BlockDef>()
    private var blockVertices = 0
    val scratch = Bag()
    private val out = Bag()
    private val texts = ArrayList<DxfText>()

    val counts = HashMap<String, Int>()
    val skipped = HashMap<String, Int>()
    var paper = 0
    var damaged = 0
    var leftOut = 0
    private var limitMsg: String? = null
    var full = false
    private var hitNow = false
    val warnings = LinkedHashSet<String>()
    /**
     * Referencias externas y bloques que faltan, para «Lo que el plano no muestra»: los primeros [MAX_MISSING] de cada uno con su
     * nombre (la clave en mayúsculas, como los busca el lector: «poste» y «POSTE» son uno) y los demás contados aparte, con tope.
     */
    private val xrefNames = LinkedHashMap<String, String>()
    private val blockNames = LinkedHashMap<String, String>()
    private val xrefMore = HashSet<String>()
    /** Dónde va cada referencia externa (las primeras [MAX_XREF_USES]). */
    private val xrefUses = ArrayList<XrefUse>()
    private val blockMore = HashSet<String>()
    private val t0 = System.nanoTime()
    private var work = 0L

    /** Tolerancia de los arcos (unidades del dibujo). */
    var tol = 0.02
    /** Los puntos de la curva que se está armando. */
    val tmp = DArr()

    init { layer("0") }

    /** Tolerancia de los arcos: 2 cm en las unidades del dibujo, y nunca más de 0,02 unidades (hay programas que declaran
     * pulgadas con las coordenadas en metros: GDAL, por ejemplo). */
    fun setUnits(insUnits: Int) { tol = minOf(0.02, 0.02 / DxfReader.unitToMeters(insUnits)) }

    fun layer(name: String): Int {
        val key = name.uppercase()
        layerIdx[key]?.let { return it }
        layers += LB(name.ifBlank { "0" }, Aci.rgb(7), off = false, frozen = false)
        layerIdx[key] = layers.size - 1
        return layers.size - 1
    }

    fun fin(v: Double): Double { if (!v.isFinite()) throw Bad(); return v }

    // ---------- tipos de línea y grosores (0.24.0) ----------
    /** Los tipos de línea del archivo, a escala 1 (el número de cada uno es su posición + 1). */
    private val ltBase = ArrayList<LineType>()
    private val ltByName = HashMap<String, Int>()
    /** La escala general de los tipos de línea del dibujo ($LTSCALE). */
    var ltGlobal = 1.0
        set(v) { field = if (v.isFinite() && v > 0) v else 1.0 }

    /**
     * Registra el tipo de línea [name] con sus trazos [dashes] (en unidades del dibujo a escala 1: positivo trazo, negativo hueco,
     * 0 punto) y devuelve su número para el estilo. Sin trazos, o con un patrón de largo 0, es continua (0).
     */
    fun linetype(name: String, dashes: DoubleArray): Int {
        val key = name.uppercase()
        ltByName[key]?.let { return it }
        val ok = dashes.isNotEmpty() && dashes.size <= 64 && dashes.all { it.isFinite() } && dashes.sumOf { abs(it) } > 0 && dashes.any { it < 0 }
        val code = if (ok && ltBase.size < MAX_LINETYPES) { ltBase += LineType(name, dashes.copyOf()); ltBase.size } else 0
        ltByName[key] = code
        return code
    }

    /** El número del tipo de línea que se llama [name] (ya registrado), «por capa», «por bloque» o 0 (continua o desconocida). */
    fun ltCode(name: String): Int = when (val u = name.trim().uppercase()) {
        "", "BYLAYER", "POR CAPA", "PORCAPA" -> LT_BYLAYER
        "BYBLOCK", "POR BLOQUE", "PORBLOQUE" -> LT_BYBLOCK
        else -> ltByName[u] ?: 0
    }

    /** Grosor de AutoCAD (centésimas de mm; −1 por capa, −2 por bloque, −3 por defecto) al del estilo sin resolver. */
    fun lwCode(v: Int): Int = when {
        v == -1 -> LW_BYLAYER
        v == -2 -> LW_BYBLOCK
        v in 0..211 -> v
        else -> LW_DEFAULT
    }

    /** Los tipos de línea ya escalados que usa el plano (lo que queda en [DxfDrawing.linetypes]). */
    private val ltOut = ArrayList<LineType>()
    private val ltOutIdx = HashMap<Int, HashMap<Long, Int>>()
    private var lastBase = -1; private var lastScale = Double.NaN; private var lastCode = 0

    /** El tipo de línea [base] (de [linetype]) con la escala [scale] (ya multiplicada por la general): su número en el plano. */
    private fun scaledLt(base: Int, scale: Double): Int {
        if (base <= 0 || base > ltBase.size) return 0
        val sc = if (scale.isFinite() && scale > 0) scale else 1.0
        if (base == lastBase && sc == lastScale) return lastCode
        // Escalas que difieren en menos de una millonésima son la misma.
        val q = java.lang.Double.doubleToLongBits(java.math.BigDecimal(sc).round(java.math.MathContext(6)).toDouble())
        val m = ltOutIdx.getOrPut(base) { HashMap() }
        val code = m[q] ?: run {
            if (ltOut.size >= MAX_LINETYPES) return 0
            val b = ltBase[base - 1]
            ltOut += LineType(b.name, DoubleArray(b.dashes.size) { b.dashes[it] * sc })
            m[q] = ltOut.size
            ltOut.size
        }
        lastBase = base; lastScale = sc; lastCode = code
        return code
    }

    /**
     * El estilo final de una polilínea: [raw] sin resolver (con su escala [lts]), en la capa [lay], dentro de un bloque cuyo
     * INSERT tiene el tipo de línea [pLt] (número de [linetype]; −1 en el espacio modelo), su escala [pLts] y su grosor [pLw]
     * (−1 en el espacio modelo); [xfScale]: lo que agranda el bloque (los trazos crecen con él).
     */
    private fun resolveStyle(raw: Int, lts: Double, lay: Int, pLt: Int, pLts: Double, pLw: Int, xfScale: Double): Int {
        var s = lts
        val base = when (val l = LineStyle.lt(raw)) {
            LT_BYLAYER -> layers[lay].lt
            LT_BYBLOCK -> { s *= pLts; if (pLt >= 0) pLt else 0 }
            else -> l
        }
        val lw = when (val w = LineStyle.lw(raw)) {
            LW_BYLAYER -> layers[lay].lw
            LW_BYBLOCK -> if (pLw >= 0) pLw else LineStyle.LW_DEFAULT
            LW_DEFAULT -> LineStyle.LW_DEFAULT
            else -> w.coerceAtMost(211)
        }
        return LineStyle.of(scaledLt(base, s * ltGlobal * xfScale), lw, raw and LineStyle.FLAGS)
    }

    /** El tipo de línea (número de [linetype]) y el grosor de un INSERT, para lo que va «por bloque» adentro. */
    private fun insertLt(raw: Int, lay: Int, pLt: Int): Int = when (val l = LineStyle.lt(raw)) {
        LT_BYLAYER -> layers[lay].lt
        LT_BYBLOCK -> if (pLt >= 0) pLt else 0
        else -> l
    }
    private fun insertLw(raw: Int, lay: Int, pLw: Int): Int = when (val w = LineStyle.lw(raw)) {
        LW_BYLAYER -> layers[lay].lw
        LW_BYBLOCK -> if (pLw >= 0) pLw else LineStyle.LW_DEFAULT
        LW_DEFAULT -> LineStyle.LW_DEFAULT
        else -> w.coerceAtMost(211)
    }

    /** La polilínea de [tmp] en [bag], pasada por [xf]. */
    fun addPoly(bag: Bag, xf: Xf, lay: Int, col: Int) {
        if (blockRoom(bag, tmp.n / 2)) bag.poly(tmp, xf, lay, col)
    }

    /** Lo mismo con su estilo sin resolver [st] y su escala de tipo de línea [lts] (0.24.0). */
    fun addPoly(bag: Bag, xf: Xf, lay: Int, col: Int, st: Int, lts: Double) {
        if (blockRoom(bag, tmp.n / 2)) bag.poly(tmp, xf, lay, col, st, lts)
    }

    /**
     * Lo que se guarda dentro de un bloque (vértices, puntos, textos e inserciones) cuenta contra un mismo tope: un bloque con
     * un millón de inserciones cabe en 20 MB y no en la memoria de un teléfono de 2 GB (auditoría 2026-12-13). Falso: no cabe.
     */
    fun blockRoom(bag: Bag, k: Int): Boolean {
        if (bag === scratch) return true
        if (blockVertices + k > lim.maxVertices) { setLimit("Los bloques del plano tienen demasiados vértices, textos o inserciones: se dejó por fuera una parte."); return false }
        blockVertices += k
        return true
    }

    /** Arco de centro ([cx], [cy]) y radio [r] desde [a0] (rad) barriendo [sweep] (rad, negativo = sentido del reloj), a [tmp]. */
    fun arc(cx: Double, cy: Double, r: Double, a0: Double, sweep: Double) {
        if (r <= 0 || !r.isFinite()) throw Bad()
        val k = segments(r, abs(sweep))
        val n0 = tmp.n
        for (i in 0..k) {
            val a = a0 + sweep * i / k
            tmp.add(cx + r * cos(a)); tmp.add(cy + r * sin(a))
        }
        // Vuelta completa: el último punto es exactamente el primero.
        if (abs(sweep) >= 2 * PI - 1e-12) { tmp.a[tmp.n - 2] = tmp.a[n0]; tmp.a[tmp.n - 1] = tmp.a[n0 + 1] }
    }

    /**
     * Barrido contra el reloj de [a0] a [a1] (rad), en (0, 2π], con el resto de la división: sumar vueltas hasta pasar el ángulo
     * inicial no terminaba con un ángulo de 1E20 (auditoría 2026-12-13). Igual inicio y fin (o casi) es la vuelta completa.
     */
    fun sweep(a0: Double, a1: Double): Double {
        val r = (a1 - a0) % (2 * PI)
        val s = if (r < 0) r + 2 * PI else r
        return if (s < 1e-9 || !s.isFinite()) 2 * PI else s
    }

    /** Tramos para un arco: el error de la cuerda no pasa de la tolerancia, al menos 24 por vuelta y a lo sumo 720 por arco. */
    fun segments(r: Double, sweep: Double): Int {
        val step = if (r <= tol) PI / 2 else 2 * acos(1 - tol * 0.9 / r)
        val byTol = ceil(sweep / step)
        val byTurn = ceil(sweep / (2 * PI / 24))
        return max(1.0, max(byTol, byTurn)).coerceAtMost(720.0).toInt()
    }

    /** Arco por «bulge» de (x1, y1) a (x2, y2), sin el primer punto (ya está), a [tmp]. */
    fun bulgeTo(x1: Double, y1: Double, x2: Double, y2: Double, b: Double) {
        if (abs(b) < 1e-12 || (x1 == x2 && y1 == y2)) { tmp.add(x2); tmp.add(y2); return }
        val dx = x2 - x1; val dy = y2 - y1
        val k = (1 - b * b) / (4 * b)
        val cx = (x1 + x2) / 2 - dy * k; val cy = (y1 + y2) / 2 + dx * k
        val r = hypot(x1 - cx, y1 - cy)
        val a0 = atan2(y1 - cy, x1 - cx)
        val sweep = 4 * atan(b)
        val m = segments(r, abs(sweep))
        for (i in 1 until m) { val a = a0 + sweep * i / m; tmp.add(cx + r * cos(a)); tmp.add(cy + r * sin(a)) }
        tmp.add(x2); tmp.add(y2)
    }

    /** Polilínea de los puntos [xs] con sus «bulge» [bs] (uno por punto), cerrada o no, a [bag]. */
    fun polyFrom(bag: Bag, xs: DArr, bs: DArr, closed: Boolean, xf: Xf, lay: Int, col: Int) = polyFrom(bag, xs, bs, closed, xf, lay, col, RAW_BYLAYER, 1.0)

    /** Lo mismo con su estilo sin resolver [st] y su escala de tipo de línea [lts] (0.24.0). */
    fun polyFrom(bag: Bag, xs: DArr, bs: DArr, closed: Boolean, xf: Xf, lay: Int, col: Int, st: Int, lts: Double) {
        val m = xs.n / 2
        if (m < 2) return
        tmp.clear()
        tmp.add(xs.a[0]); tmp.add(xs.a[1])
        val segs = if (closed) m else m - 1
        for (s in 0 until segs) {
            val j = (s + 1) % m
            bulgeTo(xs.a[2 * s], xs.a[2 * s + 1], xs.a[2 * j], xs.a[2 * j + 1], bs.a[s])
        }
        addPoly(bag, xf, lay, col, st, lts)
    }

    /**
     * Elipse de centro ([cx], [cy]) y eje mayor ([mx], [my], [mz]) (los dos en el mundo), con su [ratio] y su extrusión, de [t0] a
     * [t1] (rad), a [tmp].
     */
    fun ellipse(cx: Double, cy: Double, mx: Double, my: Double, mz: Double, ratio: Double, t0: Double, t1: Double, nx: Double, ny: Double, nz: Double) {
        val s0 = t0 % (2 * PI)
        val sw = sweep(s0, t1 % (2 * PI))
        // Eje menor = (N × M)·razón.
        val vx = (ny * mz - nz * my) * ratio; val vy = (nz * mx - nx * mz) * ratio
        val r = hypot(mx, my).coerceAtLeast(1e-12)
        // Con el eje mayor como radio el error de la cuerda queda acotado; múltiplo de 4 para pasar por los extremos de los ejes.
        val k = (segments(r, sw) + 3) / 4 * 4
        tmp.clear()
        for (i in 0..k) {
            val t = s0 + sw * i / k
            tmp.add(cx + cos(t) * mx + sin(t) * vx); tmp.add(cy + cos(t) * my + sin(t) * vy)
        }
    }

    /**
     * Una curva SPLINE a [tmp]: por sus nudos si los trae bien; si no, por los puntos de ajuste [fit]; si no, por los de control
     * [ctl]. [w]: los pesos (o nulo). Cerrada: termina en el primer punto.
     */
    fun spline(deg: Int, knots: DArr, ctl: DArr, w: DArr?, fit: DArr, closed: Boolean) {
        val nc = ctl.n / 2
        tmp.clear()
        // Un grado absurdo va por los puntos de control: el cálculo crece con el cuadrado del grado (auditoría 2026-12-13).
        if (deg in 1..MAX_DEGREE && nc >= deg + 1 && knots.n == nc + deg + 1) {
            if (!nurbs(deg, knots, ctl, if (w != null && w.n == nc) w else null)) { tmp.clear(); for (i in 0 until ctl.n) tmp.add(ctl.a[i]) }
        } else if (fit.n >= 4) for (i in 0 until fit.n) tmp.add(fit.a[i])
        else for (i in 0 until ctl.n) tmp.add(ctl.a[i])
        if (closed && tmp.n >= 4 && (tmp.a[0] != tmp.a[tmp.n - 2] || tmp.a[1] != tmp.a[tmp.n - 1])) { tmp.add(tmp.a[0]); tmp.add(tmp.a[1]) }
    }

    /** La curva NURBS por el algoritmo de De Boor: 16 puntos por tramo de nudos (a lo sumo 4.000). */
    private fun nurbs(p: Int, u: DArr, c: DArr, w: DArr?): Boolean {
        val nc = c.n / 2
        val lo = u.a[p]; val hi = u.a[nc]
        if (!(hi > lo)) return false
        val spans = (p until nc).count { u.a[it + 1] > u.a[it] }
        val per = (4000 / spans.coerceAtLeast(1)).coerceIn(2, 16)
        val dx = DoubleArray(p + 1); val dy = DoubleArray(p + 1); val dw = DoubleArray(p + 1)
        for (k in p until nc) {
            if (u.a[k + 1] <= u.a[k]) continue
            val first = tmp.n == 0
            for (s in (if (first) 0 else 1)..per) {
                val t = u.a[k] + (u.a[k + 1] - u.a[k]) * s / per
                for (j in 0..p) {
                    val ci = j + k - p
                    val wi = w?.a?.get(ci) ?: 1.0
                    dx[j] = c.a[2 * ci] * wi; dy[j] = c.a[2 * ci + 1] * wi; dw[j] = wi
                }
                for (r in 1..p) for (j in p downTo r) {
                    val den = u.a[j + 1 + k - r] - u.a[j + k - p]
                    val al = if (den == 0.0) 0.0 else (t - u.a[j + k - p]) / den
                    dx[j] = (1 - al) * dx[j - 1] + al * dx[j]; dy[j] = (1 - al) * dy[j - 1] + al * dy[j]; dw[j] = (1 - al) * dw[j - 1] + al * dw[j]
                }
                if (dw[p] == 0.0) return false
                tmp.add(dx[p] / dw[p]); tmp.add(dy[p] / dw[p])
            }
        }
        return tmp.n >= 4
    }

    /** Un texto en [bag], con su punto y su giro pasados por [o]. */
    fun text(bag: Bag, o: Xf, x: Double, y: Double, h: Double, rot: Double, s: String, ha: Int, va: Int, lay: Int, col: Int) {
        if (!blockRoom(bag, 1)) return
        if (o.identity) { bag.texts += RawText(fin(x), fin(y), fin(h), fin(rot), s, lay, col, ha, va); return }
        val r = Math.toRadians(rot)
        val dx = o.x(cos(r), sin(r)) - o.e; val dy = o.y(cos(r), sin(r)) - o.f
        bag.texts += RawText(fin(o.x(x, y)), fin(o.y(x, y)), fin(h), Math.toDegrees(atan2(dy, dx)), s, lay, col, ha, va)
    }

    /** Primer punto de un borde: si es el mismo con que terminó el anterior, no se repite. */
    fun edgePt(x: Double, y: Double) {
        if (tmp.n >= 2 && tmp.a[tmp.n - 2] == x && tmp.a[tmp.n - 1] == y) return
        tmp.add(x); tmp.add(y)
    }

    fun arcInto(cx: Double, cy: Double, r: Double, a0: Double, sweep: Double) {
        val m = segments(r, abs(sweep))
        for (q in 0..m) { val a = a0 + sweep * q / m; val px = cx + r * cos(a); val py = cy + r * sin(a); if (q == 0) edgePt(px, py) else { tmp.add(px); tmp.add(py) } }
    }

    // ---------- líneas sin fin, fotos guardadas y sombreados (0.24.0) ----------
    private class Ray(val x: Double, val y: Double, val dx: Double, val dy: Double, val both: Boolean, val lay: Int, val col: Int, val st: Int, val lts: Double)
    private val rays = ArrayList<Ray>()

    /**
     * Una línea sin fin (XLINE, [both]) o una semirrecta (RAY) del espacio modelo, en el mundo: desde ([x], [y]) hacia ([dx], [dy]).
     * Se recorta al final al recuadro del resto del plano. Falso si no se puede (dentro de un bloque: el lector la cuenta como no
     * dibujada).
     */
    fun ray(bag: Bag, x: Double, y: Double, dx: Double, dy: Double, both: Boolean, lay: Int, col: Int, st: Int, lts: Double): Boolean {
        if (bag !== scratch) return false
        fin(x); fin(y); fin(dx); fin(dy)
        if (dx == 0.0 && dy == 0.0) throw Bad()
        if (rays.size < MAX_RAYS) rays += Ray(x, y, dx, dy, both, lay, col, st, lts)
        return true
    }

    /** Las líneas sin fin, recortadas al recuadro de lo dibujado (o de las extensiones del archivo) con un margen del 10 %. */
    private fun clipRays(extMin: P?, extMax: P?) {
        if (rays.isEmpty()) return
        var x0 = Double.MAX_VALUE; var y0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var y1 = -Double.MAX_VALUE
        fun add(x: Double, y: Double) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
        for (k in 0 until out.xy.n / 2) add(out.xy.a[2 * k], out.xy.a[2 * k + 1])
        for (k in 0 until out.pxy.n / 2) add(out.pxy.a[2 * k], out.pxy.a[2 * k + 1])
        for (t in texts) add(t.x, t.y)
        if (x0 > x1 && extMin != null && extMax != null && extMin.x <= extMax.x && extMin.y <= extMax.y) { add(extMin.x, extMin.y); add(extMax.x, extMax.y) }
        for (r in rays) add(r.x, r.y)
        val m = maxOf(x1 - x0, y1 - y0, 1.0) * 0.1
        x0 -= m; y0 -= m; x1 += m; y1 += m
        for (r in rays) {
            if (entities() + 1 > lim.maxEntities && !makeRoom(1, 2)) { setLimit("El plano tiene más de ${fmt(lim.maxEntities)} entidades: se muestran las primeras."); return }
            // Liang-Barsky: el tramo de la recta dentro del recuadro.
            var lo = if (r.both) -Double.MAX_VALUE else 0.0; var hi = Double.MAX_VALUE
            fun cut(p: Double, q: Double): Boolean {
                if (p == 0.0) return q >= 0
                val t = q / p
                if (p < 0) { if (t > hi) return false; if (t > lo) lo = t } else { if (t < lo) return false; if (t < hi) hi = t }
                return true
            }
            if (!cut(-r.dx, r.x - x0) || !cut(r.dx, x1 - r.x) || !cut(-r.dy, r.y - y0) || !cut(r.dy, y1 - r.y) || !(hi > lo)) continue
            out.xy.add(r.x + lo * r.dx); out.xy.add(r.y + lo * r.dy); out.xy.add(r.x + hi * r.dx); out.xy.add(r.y + hi * r.dy)
            out.start.add(out.xy.n / 2); out.layer.add(r.lay); out.color.add(resolve(r.col, r.lay, -1))
            out.style.add(resolveStyle(r.st, r.lts, r.lay, -1, 1.0, -1, 1.0))
            layers[r.lay].count++
        }
    }

    /**
     * La foto guardada de un objeto (proxy graphics: [data] desde [off], [len] bytes) a [bag], pasada por [xf]. Empieza con la capa
     * [lay], el color [col] y el estilo sin resolver [st] (escala [lts]) de la entidad; la foto los puede cambiar. [layerOrder]: la
     * capa (número en [layers]) de cada número de capa de la foto, en el orden de la tabla de capas del archivo; [ltOrder]: lo mismo
     * con los tipos de línea (números de [linetype], [LT_BYLAYER] o [LT_BYBLOCK]); nulos = los de la entidad. [wipeout]: es una
     * tapa de fondo (sus polígonos tapan lo de antes y no tienen borde). Devuelve cuántas cosas se dibujaron (0 = nada: el lector la
     * cuenta como no dibujada). Datos que no cuadran: [Bad].
     */
    fun proxy(bag: Bag, data: ByteArray, off: Int, len: Int, xf: Xf, lay: Int, col: Int, st: Int, lts: Double,
              layerOrder: IntArray?, ltOrder: IntArray?, wipeout: Boolean): Int {
        // Lo primero de la foto va aparte, en su orden: una foto que es solo un marcador (un recuadro y el nombre técnico de la
        // clase de AutoCAD, que AutoCAD guarda cuando el objeto no supo dibujarse) no se pone, y el lector dibuja el objeto a su
        // manera. Lo demás va directo a [bag] (revisión final: una superficie de Civil 3D con un millón de triángulos, guardada
        // entera antes de los topes, no cabía en la memoria) y la lectura de la foto para cuando ya no cabe nada más.
        val ops = ArrayList<Any>()
        var marker = false
        var streaming = false
        var n = 0
        var limit: String? = null
        fun put(o: Any) {
            when (o) {
                is ProxyPoly -> {
                    if (bag === scratch) limit = roomInScratch(1, o.xy.size / 2, 0)
                    if (limit != null) throw ProxyStop
                    tmp.clear()
                    for (v in o.xy) tmp.add(v)
                    val before = bag.layer.n
                    addPoly(bag, xf, o.l, o.c, o.st, lts)
                    if (bag.layer.n > before) n++ else if (full) throw ProxyStop // sin lugar en los bloques (ya avisado)
                }
                is ProxyText -> {
                    if (bag === scratch) limit = roomInScratch(1, 0, 1)
                    if (limit != null) throw ProxyStop
                    val before = bag.texts.size
                    this@PlanBuilder.text(bag, xf, o.x, o.y, o.h, o.rot, o.s, o.ha, o.va, o.l, o.c)
                    if (bag.texts.size > before) n++ else if (full) throw ProxyStop
                }
            }
        }
        val sink = object : ProxySink {
            var l = lay; var c = col; var lt = LineStyle.lt(st); var lw = LineStyle.lw(st)
            /** El color de ahora es el blanco de un color verdadero (C2 FFFFFF), no el 7 de AutoCAD ni «por bloque». */
            var white = false
            fun op(o: Any) {
                if (streaming) { put(o); return }
                ops += o
                if (ops.size >= MARKER_OPS) { streaming = true; for (b in ops) put(b); ops.clear() }
            }
            override fun poly(xy: DoubleArray, count: Int, closed: Boolean, fill: Boolean) {
                if (count < 2 || 2 * count > xy.size) return
                val shut = (closed || fill || wipeout) && (xy[0] != xy[2 * count - 2] || xy[1] != xy[2 * count - 1])
                val pts = DoubleArray(2 * count + if (shut) 2 else 0)
                for (k in 0 until 2 * count) pts[k] = fin(xy[k])
                if (shut) { pts[2 * count] = pts[0]; pts[2 * count + 1] = pts[1] }
                // Un relleno blanco de color verdadero (el fondo de las celdas de una tabla, la máscara detrás del texto de una nota)
                // es una tapa de fondo: con el color de la pantalla el blanco se vuelve casi negro sobre el mapa y taparía los textos.
                // El 7 de AutoCAD no: la punta de la flecha de una nota es un relleno así (revisión final).
                val flags = when {
                    wipeout || fill && white -> LineStyle.FILL or LineStyle.WIPEOUT or LineStyle.NOLINE
                    fill -> LineStyle.FILL or LineStyle.NOLINE
                    else -> 0
                }
                op(ProxyPoly(pts, l, c, LineStyle.of(lt, lw, flags)))
            }
            override fun text(x: Double, y: Double, h: Double, rot: Double, s: String, ha: Int, va: Int) {
                if (s.isBlank() || !(h > 0) || !h.isFinite()) return
                if (CLASS_NAME.matches(s.trim())) {
                    // Al principio: la foto es un marcador y no se pone. Más adelante, en una foto de verdad, solo ese texto no va.
                    if (!streaming) { marker = true; throw ProxyStop }
                    return
                }
                op(ProxyText(x, y, h, rot, s.take(2000), ha.coerceIn(0, 2), va.coerceIn(0, 3), l, c))
            }
            // «Por bloque» dentro de la foto es lo del objeto mismo, no lo del bloque que lo contiene.
            override fun color(c: Int) { this.c = if (c == BYBLOCK) col else c; white = false }
            override fun trueColor(rgb: Int) { c = rgb; white = rgb == 0xFFFFFF }
            // Una capa que el lector no pudo leer (−1) o un número fuera de la tabla: la de la entidad.
            override fun layer(index: Int) { l = layerOrder?.getOrNull(index)?.takeIf { it in layers.indices } ?: lay }
            override fun linetype(index: Int) {
                lt = when (index) {
                    ProxyGraphics.LT_BYLAYER_INDEX -> LT_BYLAYER
                    ProxyGraphics.LT_BYBLOCK_INDEX -> LineStyle.lt(st)
                    else -> ltOrder?.getOrNull(index) ?: LineStyle.lt(st)
                }
            }
            override fun lineweight(lw: Int) { this.lw = if (lw == LW_BYBLOCK) LineStyle.lw(st) else lw }
        }
        try {
            ProxyGraphics.decode(data, off, len, tol, sink)
            // Una foto corta: entera aparte, ya se sabe que no es un marcador.
            if (!marker) for (o in ops) put(o)
        } catch (e: ProxyStop) {}
        if (marker) return 0
        limit?.let { msg ->
            // Lo que alcanzó a entrar se dibuja, y el plano dice que llegó al tope.
            flush()
            setLimit(msg)
            leftOut++
        }
        return n
    }

    /**
     * Si en el espacio modelo caben [e] entidades, [v] vértices y [t] textos más (además de lo que ya tiene [scratch]): nulo; si no,
     * el aviso del tope. Antes de decir que no, se quitan los patrones de sombreado ([dropPatterns]).
     */
    private fun roomInScratch(e: Int, v: Int, t: Int): String? {
        val se = scratch.layer.n + scratch.play.n + scratch.texts.size + e
        val sv = scratch.xy.n / 2 + v
        if (texts.size + scratch.texts.size + t > lim.maxTexts) return "El plano tiene más de ${fmt(lim.maxTexts)} textos: se muestran los primeros."
        if (entities() + se > lim.maxEntities && !makeRoom(se, sv)) return "El plano tiene más de ${fmt(lim.maxEntities)} entidades: se muestran las primeras."
        if (out.xy.n / 2 + sv > lim.maxVertices && !makeRoom(se, sv)) return "El plano tiene más de ${fmt(lim.maxVertices)} vértices: se muestra la primera parte."
        return null
    }

    private class ProxyPoly(val xy: DoubleArray, val l: Int, val c: Int, val st: Int)
    private class ProxyText(val x: Double, val y: Double, val h: Double, val rot: Double, val s: String, val ha: Int, val va: Int, val l: Int, val c: Int)
    /** Para cortar la lectura de una foto (sin la pila). */
    private object ProxyStop : RuntimeException() { override fun fillInStackTrace() = this }

    /**
     * Un sombreado (0.24.0): sus bordes [loops] (x, y… de cada uno, en las coordenadas del sombreado; se pasan por [xf]) con
     * relleno sólido ([solid]) o con las líneas de su patrón [pattern]. Si el patrón no se puede dibujar (sin patrón, o demasiadas
     * líneas) quedan los bordes, como antes de la 0.24.0. [st] y [lts]: el estilo sin resolver de la entidad y su escala.
     *
     * Revisión final: con patrón, primero van los bordes sin dibujarse ([LineStyle.PATTERN] y [LineStyle.NOLINE]; los demás con
     * [LineStyle.JOIN]) y después los tramos ([LineStyle.PATTERN]). Al desarmar ([expand]) los tramos solo entran si caben en lo que
     * queda (contando cada vez que se dibuja el bloque) y sin pasar de [patternShare]; si no, se ven los bordes. Y si después hace
     * falta su lugar para líneas del plano, se quitan todos ([dropPatterns]): un patrón nunca deja por fuera lo que se veía en la 0.23.
     */
    fun hatchInto(bag: Bag, loops: List<DoubleArray>, solid: Boolean, pattern: List<PatLine>, xf: Xf, lay: Int, col: Int, st: Int, lts: Double) {
        val plain = st and LineStyle.FLAGS.inv()
        fun loop(lp: DoubleArray, flags: Int) {
            tmp.clear()
            for (v in lp) tmp.add(fin(v))
            if ((flags and LineStyle.FILL) != 0 && tmp.n >= 4 && (tmp.a[0] != tmp.a[tmp.n - 2] || tmp.a[1] != tmp.a[tmp.n - 1])) { tmp.add(tmp.a[0]); tmp.add(tmp.a[1]) }
            addPoly(bag, xf, lay, col, plain or flags, lts)
        }
        if (solid) {
            for ((k, lp) in loops.withIndex()) loop(lp, LineStyle.FILL or LineStyle.NOLINE or (if (k > 0) LineStyle.JOIN else 0))
            return
        }
        if (pattern.isNotEmpty() && hatchBudget > 0 && !patternsOff) {
            val segs = DArr()
            val cap = minOf(MAX_HATCH_SEGMENTS, hatchBudget)
            val got = HatchFill.lines(loops, pattern, cap) { x0, y0, x1, y1 -> segs.add(x0); segs.add(y0); segs.add(x1); segs.add(y1) }
            if (got >= 0 && segs.n / 4 <= cap) {
                hatchBudget -= segs.n / 4
                for ((k, lp) in loops.withIndex()) loop(lp, LineStyle.PATTERN or LineStyle.NOLINE or (if (k > 0) LineStyle.JOIN else 0))
                if (full) return
                val lineSt = LineStyle.of(0, LineStyle.lw(st), LineStyle.PATTERN)
                for (k in 0 until segs.n / 4) {
                    tmp.clear()
                    for (j in 0 until 4) tmp.add(fin(segs.a[4 * k + j]))
                    // Sin contar en el tope de los bloques: los tramos tienen el suyo ([hatchBudget]) y no quitan lugar a las líneas.
                    bag.poly(tmp, xf, lay, col, lineSt, 1.0)
                }
                return
            }
        }
        for (lp in loops) loop(lp, 0)
    }
    /** Tramos de patrones de sombreado que aún se pueden guardar (todos los sombreados juntos, también los de los bloques). */
    private var hatchBudget = lim.maxVertices / 5
    /** Tramos de patrón que hay en el dibujo; a lo sumo [patternShare]. */
    private var patOut = 0
    /** Lo más del dibujo que pueden ocupar los tramos de patrón (entidades). */
    private val patternShare = lim.maxEntities / 3
    /** Ya se quitaron los patrones (hizo falta su lugar): los sombreados que siguen van con sus bordes. */
    private var patternsOff = false

    private fun entities() = out.layer.n + out.play.n + texts.size

    /**
     * Sin lugar para [e] entidades y [v] vértices más: si hay tramos de patrón en el dibujo se quitan ([dropPatterns]) y se dice si
     * ahora sí caben. Falso: no había patrones o aun así no cabe.
     */
    private fun makeRoom(e: Int, v: Int): Boolean {
        if (patOut == 0) return false
        dropPatterns()
        return entities() + e <= lim.maxEntities && out.xy.n / 2 + v <= lim.maxVertices
    }

    /**
     * Quita del dibujo los tramos de los patrones de sombreado y deja a la vista los bordes de esos sombreados (como antes de la
     * 0.24.0); los que vengan después ya no traen patrón. Los textos siguen sabiendo cuántas polilíneas van antes de ellos.
     */
    private fun dropPatterns() {
        patternsOff = true
        patOut = 0
        val n = out.layer.n
        val before = IntArray(n + 1)
        var w = 0; var wv = 0; var s = 0
        for (i in 0 until n) {
            before[i] = w
            val e = out.start.a[i + 1]
            val st = out.style.a[i]
            if (LineStyle.has(st, LineStyle.PATTERN) && !LineStyle.has(st, LineStyle.NOLINE)) { layers[out.layer.a[i]].count--; s = e; continue }
            if (wv != s) System.arraycopy(out.xy.a, 2 * s, out.xy.a, 2 * wv, 2 * (e - s))
            wv += e - s
            out.layer.a[w] = out.layer.a[i]; out.color.a[w] = out.color.a[i]
            out.style.a[w] = if (LineStyle.has(st, LineStyle.PATTERN)) st and LineStyle.FLAGS.inv() else st
            w++
            out.start.a[w] = wv
            s = e
        }
        before[n] = w
        out.layer.n = w; out.color.n = w; out.style.n = w; out.start.n = w + 1; out.xy.n = 2 * wv
        for (k in texts.indices) {
            val t = texts[k]
            if (t.order in 0..n && before[t.order] != t.order) texts[k] = DxfText(t.x, t.y, t.h, t.rot, t.s, t.layer, t.rgb, t.ha, t.va, before[t.order])
        }
    }

    // ---------- desarmar y guardar ----------
    fun setLimit(msg: String) { if (limitMsg == null) limitMsg = msg; full = true; hitNow = true }

    /** Dibuja lo de [scratch] (una entidad del espacio modelo) y lo vacía. */
    fun flush() {
        if (scratch.isEmpty) return
        hitNow = false
        expand(scratch, Xf.ID, -1, BYLAYER, 0, -1, 1.0, -1)
        if (hitNow) leftOut++
        scratch.clear()
    }

    private fun resolve(c: Int, lay: Int, parent: Int) = when (c) {
        BYLAYER -> layers[lay].rgb
        BYBLOCK -> if (parent >= 0) parent else layers[lay].rgb
        else -> c
    }

    /** [pLt], [pLts] y [pLw]: tipo de línea, su escala y grosor del INSERT de este bloque (−1: espacio modelo), para lo «por bloque». */
    private fun expand(bag: Bag, xf: Xf, pLayer: Int, pColor: Int, depth: Int, pLt: Int, pLts: Double, pLw: Int) {
        if (full) return
        if (!step()) return
        // Lo que agranda el bloque: los trazos de los tipos de línea crecen con él.
        val xfScale = sqrt(abs(xf.a * xf.d - xf.b * xf.c)).takeIf { it.isFinite() && it > 0 } ?: 1.0
        // Polilíneas.
        fun poly(i: Int): Boolean {
            val s = bag.start.a[i]; val e = bag.start.a[i + 1]
            if (entities() + 1 > lim.maxEntities && !makeRoom(1, 0)) { setLimit("El plano tiene más de ${fmt(lim.maxEntities)} entidades: se muestran las primeras."); return false }
            if (out.xy.n / 2 + (e - s) > lim.maxVertices && !makeRoom(1, e - s)) { setLimit("El plano tiene más de ${fmt(lim.maxVertices)} vértices: se muestra la primera parte."); return false }
            val lay = if (bag.layer.a[i] == 0 && pLayer >= 0) pLayer else bag.layer.a[i]
            val col = resolve(bag.color.a[i], lay, pColor)
            for (k in s until e) {
                val x = bag.xy.a[2 * k]; val y = bag.xy.a[2 * k + 1]
                out.xy.add(xf.x(x, y)); out.xy.add(xf.y(x, y))
            }
            out.start.add(out.xy.n / 2); out.layer.add(lay); out.color.add(col)
            out.style.add(resolveStyle(bag.style.a[i], bag.lts.a[i], lay, pLt, pLts, pLw, xfScale))
            layers[lay].count++
            return true
        }
        val pn = bag.layer.n
        val edge = LineStyle.PATTERN or LineStyle.NOLINE
        val more = edge or LineStyle.JOIN
        var p = 0
        while (p < pn) {
            val raw = bag.style.a[p]
            if ((raw and LineStyle.PATTERN) == 0) { if (!poly(p)) return; p++; continue }
            // Un sombreado con patrón: sus bordes (que no se ven mientras se vea el patrón) y luego los tramos de su patrón.
            var j = p
            if ((raw and edge) == edge) { j++; while (j < pn && (bag.style.a[j] and more) == more) j++ }
            var k = j; var v = 0
            while (k < pn && (bag.style.a[k] and edge) == LineStyle.PATTERN) { v += bag.start.a[k + 1] - bag.start.a[k]; k++ }
            for (q in p until j) if (!poly(q)) return
            // Los tramos, solo si caben en lo que queda y en su parte: nunca llegan al tope (si no, quedan los bordes a la vista).
            val m = k - j
            val show = !patternsOff && patOut + m <= patternShare && entities() + m <= lim.maxEntities && out.xy.n / 2 + v <= lim.maxVertices
            if (show) { for (q in j until k) poly(q); patOut += m }
            else for (q in out.layer.n - (j - p) until out.layer.n) out.style.a[q] = out.style.a[q] and LineStyle.FLAGS.inv()
            p = k
        }
        // Puntos.
        for (i in 0 until bag.play.n) {
            if (entities() + 1 > lim.maxEntities && !makeRoom(1, 0)) { setLimit("El plano tiene más de ${fmt(lim.maxEntities)} entidades: se muestran las primeras."); return }
            val lay = if (bag.play.a[i] == 0 && pLayer >= 0) pLayer else bag.play.a[i]
            val x = bag.pxy.a[2 * i]; val y = bag.pxy.a[2 * i + 1]
            out.point(xf.x(x, y), xf.y(x, y), lay, resolve(bag.pcol.a[i], lay, pColor))
            layers[lay].count++
        }
        // Textos.
        for (t in bag.texts) {
            if (texts.size + 1 > lim.maxTexts) { setLimit("El plano tiene más de ${fmt(lim.maxTexts)} textos: se muestran los primeros."); return }
            if (entities() + 1 > lim.maxEntities && !makeRoom(1, 0)) { setLimit("El plano tiene más de ${fmt(lim.maxEntities)} entidades: se muestran las primeras."); return }
            val lay = if (t.layer == 0 && pLayer >= 0) pLayer else t.layer
            val r = Math.toRadians(t.rot)
            val dx = xf.a * cos(r) + xf.b * sin(r); val dy = xf.c * cos(r) + xf.d * sin(r)
            val px = -xf.a * sin(r) + xf.b * cos(r); val py = -xf.c * sin(r) + xf.d * cos(r)
            texts += DxfText(xf.x(t.x, t.y), xf.y(t.x, t.y), t.h * hypot(px, py), if (xf.identity) t.rot else Math.toDegrees(atan2(dy, dx)), t.s, lay,
                resolve(t.color, lay, pColor), t.ha, t.va, order = out.layer.n)
            layers[lay].count++
        }
        // Bloques insertados.
        for (ins in bag.inserts) {
            // Cada inserción cuenta, también la de un bloque que falta (miles de esas no dibujan nada, pero se recorren).
            if (!step()) return
            val def = blocks[ins.name.uppercase()]
            if (def == null) { noteMissing(blockNames, blockMore, ins.name, ins.name); missing("Falta el bloque «${ins.name.take(80)}»: no viene en el archivo."); continue }
            if (def.xref) {
                val shown = def.path.ifBlank { ins.name }
                noteMissing(xrefNames, xrefMore, ins.name, shown)
                missing("El plano usa la referencia externa «${ins.name.take(80)}», que no viene dentro del archivo: unirla en el PC (comando UNIR/BIND o eTransmit).")
                // Dónde iría, por si en la app hay un plano que se llame igual (PlanXref).
                val lay = if (ins.layer == 0 && pLayer >= 0) pLayer else ins.layer
                val base = Xf.move(-def.bx, -def.by)
                val sc = Xf.scale(ins.sx, ins.sy)
                for (r in 0 until ins.rows) for (c in 0 until ins.cols) {
                    if (xrefUses.size >= MAX_XREF_USES) break
                    val m = xf.after(ins.xf).after(Xf.move(c * ins.colSp, r * ins.rowSp)).after(sc).after(base)
                    if (listOf(m.a, m.b, m.c, m.d, m.e, m.f).all { it.isFinite() })
                        xrefUses += XrefUse(PlanXref.key(shown), shown.take(80), m.a, m.b, m.c, m.d, m.e, m.f, lay)
                }
                continue
            }
            if (depth + 1 > lim.maxDepth) { warnings += "Hay bloques anidados más de ${lim.maxDepth} niveles: lo más profundo se dejó por fuera."; continue }
            val lay = if (ins.layer == 0 && pLayer >= 0) pLayer else ins.layer
            val col = resolve(ins.color, lay, pColor)
            val iLt = insertLt(ins.style, lay, pLt)
            val iLts = ins.lts * (if (LineStyle.lt(ins.style) == LT_BYBLOCK) pLts else 1.0)
            val iLw = insertLw(ins.style, lay, pLw)
            val base = Xf.move(-def.bx, -def.by)
            val sc = Xf.scale(ins.sx, ins.sy)
            for (r in 0 until ins.rows) for (c in 0 until ins.cols) {
                val cell = xf.after(ins.xf).after(Xf.move(c * ins.colSp, r * ins.rowSp)).after(sc).after(base)
                expand(def.bag, cell, lay, col, depth + 1, iLt, iLts, iLw)
                if (full) return
            }
        }
    }

    /**
     * Un paso del desarme de bloques. Bloques que se insertan muchas veces dentro de otros (o arreglos enormes) sin dibujar casi
     * nada también tienen tope; y «Cancelar» se mira aquí también (un archivo chico puede tener arreglos enormes). Falso: tope.
     */
    fun step(): Boolean {
        if (++work > lim.maxEntities.toLong() * 20 + 10_000) { setLimit("Los bloques del plano se repiten demasiadas veces: se dejó por fuera una parte."); return false }
        if ((work and 1023L) == 0L && cancelled()) throw CancellationException("Lectura cancelada")
        return true
    }

    fun fmt(v: Int) = String.format(java.util.Locale.US, "%,d", v).replace(',', '.')

    /**
     * Aviso de un bloque o una referencia externa que falta: los primeros [MAX_MISSING] con su nombre y los demás contados. Un DXF
     * sin los bloques de sus 200.000 cotas daba 200.000 avisos que congelaban la ventana (auditoría 2026-12-14, hallazgo 16).
     */
    private fun missing(msg: String) {
        if (msg in warnings) return
        if (missingShown < MAX_MISSING) { warnings += msg; missingShown++ } else missingMore++
    }
    /** [shown]: lo que se le muestra al usuario (de una referencia externa, su archivo si el DXF lo dice). */
    private fun noteMissing(into: MutableMap<String, String>, more: MutableSet<String>, name: String, shown: String) {
        val k = name.take(80).uppercase()
        if (k in into) return
        if (into.size < MAX_MISSING) into[k] = shown.take(80) else if (more.size < 10_000) more += k
    }
    private var missingShown = 0
    private var missingMore = 0L

    /** El dibujo final. */
    fun build(version: String, charset: String, insUnits: Int, extMin: P?, extMax: P?, truncated: Boolean, geo: DxfGeo?): DxfDrawing {
        clipRays(extMin, extMax)
        if (missingMore > 0) warnings += "Y faltan otros $missingMore bloques o referencias externas (no se nombran todos)."
        if (damaged > 0) warnings += "Se saltaron $damaged partes dañadas del archivo."
        val ls = layers.map { DxfLayer(it.name, it.rgb, it.off, it.frozen).also { d -> d.count = it.count } }
        val lines = Polys(out.xy.a, out.start.a, out.layer.a, out.color.a, out.layer.n, out.style.a)
        val pts = Pts(out.pxy.a, out.play.a, out.pcol.a, out.play.n)
        val info = DxfInfo(version, charset, insUnits, extMin, extMax, counts, skipped, paper, damaged, leftOut, limitMsg, truncated, warnings.toList(),
            xrefs = xrefNames.values.toList(), missingBlocks = blockNames.values.toList(), missingMore = blockMore.size,
            xrefsMore = xrefMore.size, readMs = (System.nanoTime() - t0) / 1_000_000)
        return DxfDrawing(ls, lines, pts, texts, info, geo, if (lim.blocks) fileBlocks() else emptyList(), ltOut.toList(), xrefUses.toList())
    }

    /** Los bloques con nombre, cada uno desarmado y con su punto base en (0, 0) (0.19.0). A lo sumo [MAX_FILE_BLOCKS]. */
    private fun fileBlocks(): List<FileBlock> {
        val out = ArrayList<FileBlock>()
        for (def in blocks.values.sortedBy { it.name.lowercase() }) {
            if (out.size >= MAX_FILE_BLOCKS) break
            if (def.xref || def.name.isBlank() || def.name.startsWith("*")) continue
            val lines = ArrayList<DoubleArray>(); val tx = ArrayList<DxfText>()
            // Tope de vértices y de inserciones recorridas (bloques vacíos repetidos miles de veces también cuentan).
            flat(def.bag, Xf.move(-def.bx, -def.by), 0, lines, tx, intArrayOf(MAX_FILE_BLOCK_VERTICES, 200_000))
            if (lines.isNotEmpty() || tx.isNotEmpty()) out += FileBlock(def.name, lines, tx)
        }
        return out
    }

    private fun flat(bag: Bag, xf: Xf, depth: Int, lines: MutableList<DoubleArray>, tx: MutableList<DxfText>, budget: IntArray) {
        for (i in 0 until bag.layer.n) {
            // Ni los tramos de los patrones (se comían el tope y el bloque quedaba a medias) ni las tapas de fondo (salían como
            // rectángulos). Los bordes de los sombreados y de los rellenos sí, como antes de la 0.24.0 (revisión final).
            val st = bag.style.a[i]
            if (LineStyle.has(st, LineStyle.WIPEOUT) || LineStyle.has(st, LineStyle.PATTERN) && !LineStyle.has(st, LineStyle.NOLINE)) continue
            val s = bag.start.a[i]; val e = bag.start.a[i + 1]
            if (budget[0] < e - s) return
            budget[0] -= e - s
            val q = DoubleArray(2 * (e - s))
            for (k in s until e) { val x = bag.xy.a[2 * k]; val y = bag.xy.a[2 * k + 1]; q[2 * (k - s)] = xf.x(x, y); q[2 * (k - s) + 1] = xf.y(x, y) }
            lines += q
        }
        for (t in bag.texts) {
            if (tx.size >= 2000) break
            val r = Math.toRadians(t.rot)
            val dx = xf.a * cos(r) + xf.b * sin(r); val dy = xf.c * cos(r) + xf.d * sin(r)
            val px = -xf.a * sin(r) + xf.b * cos(r); val py = -xf.c * sin(r) + xf.d * cos(r)
            tx += DxfText(xf.x(t.x, t.y), xf.y(t.x, t.y), t.h * hypot(px, py), if (xf.identity) t.rot else Math.toDegrees(atan2(dy, dx)), t.s, 0, 0, t.ha, t.va)
        }
        for (ins in bag.inserts) {
            val def = blocks[ins.name.uppercase()] ?: continue
            if (def.xref || depth + 1 > lim.maxDepth) continue
            val base = Xf.move(-def.bx, -def.by)
            val sc = Xf.scale(ins.sx, ins.sy)
            for (r in 0 until minOf(ins.rows, 100)) for (c in 0 until minOf(ins.cols, 100)) {
                if (budget[0] <= 0 || --budget[1] <= 0) return
                flat(def.bag, xf.after(ins.xf).after(Xf.move(c * ins.colSp, r * ins.rowSp)).after(sc).after(base), depth + 1, lines, tx, budget)
            }
        }
    }

    companion object {
        /** Grado máximo de una curva SPLINE que se calcula (AutoCAD no pasa de 11). */
        const val MAX_DEGREE = 25
        /** Bloques que faltan que se nombran en los avisos; los demás se cuentan. */
        const val MAX_MISSING = 20
        /** Bloques del archivo que se ofrecen para la biblioteca, y vértices de cada uno (0.19.0). */
        const val MAX_FILE_BLOCKS = 500
        const val MAX_FILE_BLOCK_VERTICES = 60_000
        /** Tipos de línea distintos (con su escala) que se guardan; más allá, continuas (0.24.0). */
        const val MAX_LINETYPES = 4000
        /** Líneas sin fin que se dibujan. */
        const val MAX_RAYS = 10_000
        /** Tramos del patrón de un solo sombreado; con más, solo sus bordes. */
        const val MAX_HATCH_SEGMENTS = 20_000
        /** Lo primero de una foto guardada que se guarda aparte para saber si es solo un marcador; lo demás va directo al plano. */
        const val MARKER_OPS = 64
        /** Inserciones de referencias externas que se recuerdan para pegarles otro plano (0.24.0). */
        const val MAX_XREF_USES = 500
        /** El nombre técnico de una clase de AutoCAD o Civil 3D: el texto de una foto que es solo un marcador. */
        // Con el nombre de la clase entre paréntesis, como lo escribe AutoCAD: «AcDbMLeader (ACDB_MLEADER_CLASS)» (revisión final 0.24.0).
        private val CLASS_NAME = Regex("^(AcDb|AcAd|Acad|AecDb|AeccDb|Aecc)[A-Za-z0-9_]+( *\\([A-Za-z0-9_ ]+\\))?$")
    }
}
