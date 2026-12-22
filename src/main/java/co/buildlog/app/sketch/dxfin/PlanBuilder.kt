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
    private var blockCap = lim.maxVertices
    private var paperVertices = 0
    /** Algo de las hojas no cupo. */
    private var paperCut = false
    val scratch = Bag()
    private var out = Bag()
    private var texts = ArrayList<DxfText>()
    private var pics = ArrayList<PlanPic>()
    /** Los topes de lo que se arma ahora: los del plano o, en las hojas, los suyos (0.27.0). */
    private var maxEntities = lim.maxEntities
    private var maxVertices = lim.maxVertices
    private var maxTexts = lim.maxTexts
    /** Lo que se dibuja va al papel de una hoja, no al espacio modelo (0.27.0). */
    private var onPaper = false

    val counts = HashMap<String, Int>()
    val skipped = HashMap<String, Int>()
    var paper = 0
    var damaged = 0
    var leftOut = 0
    private var limitMsg: String? = null
    var full = false
    /** Los bloques ya no caben: se sigue con lo que hay (0.27.0; antes no se dibujaba nada del plano). */
    var blocksFull = false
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

    private fun tally(lay: Int) { if (!onPaper) layers[lay].count++ }

    fun layer(name: String): Int {
        val key = name.uppercase()
        layerIdx[key]?.let { return it }
        layers += LB(name.ifBlank { "0" }, Aci.rgb(7), off = false, frozen = false)
        layerIdx[key] = layers.size - 1
        return layers.size - 1
    }

    fun fin(v: Double): Double { if (!v.isFinite()) throw Bad(); return v }

    // ---------- lo que tiene altura (0.26.0) ----------
    /** Las caras y las líneas con su altura; nulo si no se pidieron ([DxfLimits.three]): entonces nada de esto corre. */
    val acc3 = if (lim.three) Acc3(lim.maxVertices) else null
    /** La altura de cada punto de [tmp], cuando no es la misma para todos (solo con [acc3]). */
    val tz = DArr(0)

    /** Dónde se guarda: lo del espacio modelo va directo al resultado; lo de un bloque, con él (sin capa ni color resueltos). */
    private fun soup(bag: Bag): Soup3 = if (bag === scratch) acc3!!.out else bag.up3 ?: Soup3(Acc3.FAR).also { bag.up3 = it }
    private fun rgb3(bag: Bag, lay: Int, col: Int) = if (bag === scratch) resolve(col, lay, -1) else col

    /** La línea de [tmp] con su altura: cada punto a la de [zs] (uno por punto; nulo = 0) y pasado por [m] (nulo = ya está en el mundo). */
    fun line3(bag: Bag, lay: Int, col: Int, m: Xf3?, zs: DArr? = null) {
        val a = acc3 ?: return
        val n = tmp.n / 2
        if (n < 2 || (zs != null && zs.n != n) || !a.begin(soup(bag))) return
        for (k in 0 until n) {
            val x = tmp.a[2 * k]; val y = tmp.a[2 * k + 1]; val z = if (zs != null) zs.a[k] else 0.0
            if (m == null) a.pt(x, y, z) else a.pt(m.x(x, y, z), m.y(x, y, z), m.z(x, y, z))
        }
        a.end(lay, rgb3(bag, lay, col))
    }

    /** Un triángulo con sus puntas pasadas por [m] (nulo = ya están en el mundo). */
    fun face3(bag: Bag, lay: Int, col: Int, m: Xf3?, ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double,
              cx: Double, cy: Double, cz: Double) {
        val a = acc3 ?: return
        val s = soup(bag); val c = rgb3(bag, lay, col)
        if (m == null) a.face(s, lay, c, ax, ay, az, bx, by, bz, cx, cy, cz)
        else a.face(s, lay, c, m.x(ax, ay, az), m.y(ax, ay, az), m.z(ax, ay, az), m.x(bx, by, bz), m.y(bx, by, bz), m.z(bx, by, bz),
            m.x(cx, cy, cz), m.y(cx, cy, cz), m.z(cx, cy, cz))
    }

    /** El triángulo de los vértices [i], [j] y [k] (desde 0) de la lista [xy] con sus alturas [zs]; con uno que no está, no va. */
    fun face3(bag: Bag, lay: Int, col: Int, xy: DArr, zs: DArr, i: Int, j: Int, k: Int) {
        val nv = min(xy.n / 2, zs.n)
        if (i !in 0 until nv || j !in 0 until nv || k !in 0 until nv) return
        face3(bag, lay, col, null, xy.a[2 * i], xy.a[2 * i + 1], zs.a[i], xy.a[2 * j], xy.a[2 * j + 1], zs.a[j], xy.a[2 * k], xy.a[2 * k + 1], zs.a[k])
    }

    /**
     * Una cara de una malla de caras (POLYLINE): sus [c] números de vértice en [q] (desde 1; el signo solo dice si la arista se ve). Con
     * dos es una línea.
     */
    fun polyface3(bag: Bag, lay: Int, col: Int, xy: DArr, zs: DArr, q: IntArray, c: Int) {
        if (acc3 == null) return
        fun v(j: Int) = abs(q[j]) - 1
        if (c == 2) {
            val i = v(0); val j = v(1)
            if (i !in 0 until zs.n || j !in 0 until zs.n || 2 * max(i, j) + 1 >= xy.n) return
            tmp.clear(); tmp.add(xy.a[2 * i]); tmp.add(xy.a[2 * i + 1]); tmp.add(xy.a[2 * j]); tmp.add(xy.a[2 * j + 1])
            tz.clear(); tz.add(zs.a[i]); tz.add(zs.a[j])
            line3(bag, lay, col, null, tz)
        }
        for (j in 2 until c) face3(bag, lay, col, xy, zs, v(0), v(j - 1), v(j))
    }

    /** Las caras de una malla de [m] × [n] vértices ([xy] y [zs], fila por fila), con la tira que la cierra en cada dirección. */
    fun grid3(bag: Bag, lay: Int, col: Int, xy: DArr, zs: DArr, m: Int, n: Int, closedM: Boolean, closedN: Boolean) {
        if (acc3 == null) return
        for (r in 0 until if (closedM && m > 2) m else m - 1) for (c in 0 until if (closedN && n > 2) n else n - 1) {
            val r1 = (r + 1) % m; val c1 = (c + 1) % n
            face3(bag, lay, col, xy, zs, r * n + c, r * n + c1, r1 * n + c1)
            face3(bag, lay, col, xy, zs, r * n + c, r1 * n + c1, r1 * n + c)
        }
    }

    /** Un SOLID o TRACE: su contorno está en [tmp] (cuatro puntas y otra vez la primera), en el plano de [m]; [thick]: su grosor (39). */
    fun solid3(bag: Bag, lay: Int, col: Int, m: Xf3, thick: Double) {
        if (acc3 == null || tmp.n < 8) return
        fun x(k: Int) = tmp.a[2 * (k % 4)]
        fun y(k: Int) = tmp.a[2 * (k % 4) + 1]
        val th = if (thick.isFinite()) thick else 0.0
        for (z in if (th == 0.0) doubleArrayOf(0.0) else doubleArrayOf(0.0, th)) {
            face3(bag, lay, col, m, x(0), y(0), z, x(1), y(1), z, x(2), y(2), z)
            face3(bag, lay, col, m, x(0), y(0), z, x(2), y(2), z, x(3), y(3), z)
        }
        if (th != 0.0) for (k in 0 until 4) {
            face3(bag, lay, col, m, x(k), y(k), 0.0, x(k + 1), y(k + 1), 0.0, x(k + 1), y(k + 1), th)
            if (x(k) != x(k + 1) || y(k) != y(k + 1)) face3(bag, lay, col, m, x(k), y(k), 0.0, x(k + 1), y(k + 1), th, x(k), y(k), th)
        }
    }

    /**
     * La altura de un INSERT: su extrusión, su punto con [z], su giro (grados) y su escala [sz]. Nulo: no tiene nada especial (o no se
     * pidió el 3D). Dentro de un bloque cuenta en el tope de las líneas; lo que no cabe, o con la altura dañada, no va al 3D.
     */
    fun insert3(bag: Bag, nx: Double, ny: Double, nz: Double, x: Double, y: Double, z: Double, deg: Double, sz: Double): Up3? {
        val a = acc3 ?: return null
        if (!a.ok(z) || !a.ok(sz)) return Up3.NONE
        val k = if (sz == 0.0) 1.0 else sz
        if (z == 0.0 && k == 1.0 && Xf3.up(nx, ny, nz)) return null
        if (bag !== scratch && !a.keepInsert()) return Up3.NONE
        return Up3(Xf3.insert(nx, ny, nz, x, y, z, deg), k)
    }

    /** Lo del bloque [s] con su altura, al resultado, pasado por [m]; la capa «0» y el color «por bloque» como en [expand]. */
    private fun expand3(s: Soup3, m: Xf3, pLayer: Int, pColor: Int) {
        val a = acc3 ?: return
        fun lay(l: Int) = if (l == 0 && pLayer >= 0) pLayer else l
        var q = -1
        for (i in 0 until s.faces) {
            if (a.faceFull) { a.leftOut += s.faces - i; break }
            while (q + 1 < s.faceFrom.at.n && s.faceFrom.at.a[q + 1] <= i) q++
            val ox = s.faceFrom.o.a[3 * q]; val oy = s.faceFrom.o.a[3 * q + 1]; val oz = s.faceFrom.o.a[3 * q + 2]
            val f = s.face.a; val k = 9 * i
            val ax = ox + f[k]; val ay = oy + f[k + 1]; val az = oz + f[k + 2]
            val bx = ox + f[k + 3]; val by = oy + f[k + 4]; val bz = oz + f[k + 5]
            val cx = ox + f[k + 6]; val cy = oy + f[k + 7]; val cz = oz + f[k + 8]
            val l = lay(s.faceLayer.a[i])
            a.face(a.out, l, resolve(s.faceRgb.a[i], l, pColor), m.x(ax, ay, az), m.y(ax, ay, az), m.z(ax, ay, az),
                m.x(bx, by, bz), m.y(bx, by, bz), m.z(bx, by, bz), m.x(cx, cy, cz), m.y(cx, cy, cz), m.z(cx, cy, cz), charge = true)
        }
        q = -1
        for (i in 0 until s.lines) {
            if (a.lineFull) { a.leftOut += s.lines - i; break }
            while (q + 1 < s.lineFrom.at.n && s.lineFrom.at.a[q + 1] <= i) q++
            val ox = s.lineFrom.o.a[3 * q]; val oy = s.lineFrom.o.a[3 * q + 1]; val oz = s.lineFrom.o.a[3 * q + 2]
            a.begin(a.out)
            val from = s.start.a[i]; val to = s.start.a[i + 1]
            for (k in from until to) {
                val x = ox + s.line.a[3 * k]; val y = oy + s.line.a[3 * k + 1]; val z = oz + s.line.a[3 * k + 2]
                a.pt(m.x(x, y, z), m.y(x, y, z), m.z(x, y, z))
            }
            val l = lay(s.lineLayer.a[i])
            a.end(l, resolve(s.lineRgb.a[i], l, pColor), charge = to - from)
        }
    }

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
        if (bag.paper) { if (paperVertices + k > lim.maxVertices / 4) { paperCut = true; return false }; paperVertices += k; return true }
        if (blockVertices + k > blockCap) {
            blocksFull = true
            if (onPaper) paperCut = true
            else if (limitMsg == null) limitMsg = "Los bloques del plano tienen demasiados vértices, textos o inserciones: se dejó por fuera una parte."
            return false
        }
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
    fun polyFrom(bag: Bag, xs: DArr, bs: DArr, closed: Boolean, xf: Xf, lay: Int, col: Int, st: Int, lts: Double) =
        polyFrom(bag, xs, bs, closed, xf, lay, col, st, lts, null, null)

    /** Lo mismo con su altura (0.26.0): su plano en el espacio [m3], o la de cada punto [zs] (en el mundo). */
    fun polyFrom(bag: Bag, xs: DArr, bs: DArr, closed: Boolean, xf: Xf, lay: Int, col: Int, st: Int, lts: Double, m3: Xf3?, zs: DArr?, ws: DArr? = null) {
        val m = xs.n / 2
        if (m < 2) return
        val w = widths(bag, xs, bs, closed, xf, lay, col, st, ws)
        val up = acc3 != null && zs != null && zs.n == m
        if (up) { tz.clear(); tz.add(zs!!.a[0]) }
        tmp.clear()
        tmp.add(xs.a[0]); tmp.add(xs.a[1])
        val segs = if (closed) m else m - 1
        for (s in 0 until segs) {
            val j = (s + 1) % m
            val n0 = tmp.n
            bulgeTo(xs.a[2 * s], xs.a[2 * s + 1], xs.a[2 * j], xs.a[2 * j + 1], bs.a[s])
            if (up) { val c = (tmp.n - n0) / 2; for (k in 1..c) tz.add(if (k == c) zs!!.a[j] else zs!!.a[s] + (zs.a[j] - zs.a[s]) * k / c) }
        }
        val was = bag.layer.n
        addPoly(bag, xf, lay, col, st, lts)
        if (w > 0 && bag.layer.n > was) bag.setWide(w * sqrt(abs(xf.a * xf.d - xf.b * xf.c)))
        if (up) line3(bag, lay, col, null, tz) else if (m3 != null) line3(bag, lay, col, m3)
    }

    /**
     * Los anchos [ws] de una polilínea (0.27.0; dos por vértice: al comenzar y al terminar su tramo): si es uno solo se devuelve (la línea se
     * dibuja con él); si cambia (las flechas hechas con polilíneas) cada tramo con ancho va como un relleno y se devuelve 0.
     */
    private fun widths(bag: Bag, xs: DArr, bs: DArr, closed: Boolean, xf: Xf, lay: Int, col: Int, st: Int, ws: DArr?): Double {
        val m = xs.n / 2
        if (ws == null || ws.n < 2 * m) return 0.0
        val segs = if (closed) m else m - 1
        val w0 = ws.a[0]
        var same = true; var any = false
        for (k in 0 until 2 * segs) { val v = ws.a[k]; if (!v.isFinite() || v < 0) return 0.0; if (v != w0) same = false; if (v > 0) any = true }
        if (!any) return 0.0
        if (same) return w0
        val fill = LineStyle.of(0, LineStyle.lw(st), LineStyle.FILL or LineStyle.NOLINE)
        val pts = DArr(16)
        for (k in 0 until segs) {
            val a = ws.a[2 * k]; val b = ws.a[2 * k + 1]
            if (a <= 0 && b <= 0) continue
            val j = (k + 1) % m
            tmp.clear(); tmp.add(xs.a[2 * k]); tmp.add(xs.a[2 * k + 1])
            bulgeTo(xs.a[2 * k], xs.a[2 * k + 1], xs.a[2 * j], xs.a[2 * j + 1], bs.a[k])
            pts.clear(); for (q in 0 until tmp.n) pts.add(tmp.a[q])
            val c = pts.n / 2
            tmp.clear()
            // Un lado de ida y el otro de vuelta, a la mitad del ancho de cada punto.
            for (side in 0..1) for (q0 in 0 until c) {
                val q = if (side == 0) q0 else c - 1 - q0
                val i0 = maxOf(0, q - 1); val i1 = minOf(c - 1, q + 1)
                val dx = pts.a[2 * i1] - pts.a[2 * i0]; val dy = pts.a[2 * i1 + 1] - pts.a[2 * i0 + 1]
                val l = hypot(dx, dy)
                if (!(l > 0)) continue
                val h = (a + (b - a) * q / (c - 1).coerceAtLeast(1)) / 2 * (if (side == 0) 1 else -1)
                tmp.add(pts.a[2 * q] - dy / l * h); tmp.add(pts.a[2 * q + 1] + dx / l * h)
            }
            if (tmp.n < 6) continue
            tmp.add(tmp.a[0]); tmp.add(tmp.a[1])
            addPoly(bag, xf, lay, col, fill, 1.0)
        }
        return 0.0
    }

    /**
     * Elipse de centro ([cx], [cy]) y eje mayor ([mx], [my], [mz]) (los dos en el mundo), con su [ratio] y su extrusión, de [t0] a
     * [t1] (rad), a [tmp]. [cz]: la altura del centro; la de cada punto queda en [tz] si se pidió el 3D.
     */
    fun ellipse(cx: Double, cy: Double, mx: Double, my: Double, mz: Double, ratio: Double, t0: Double, t1: Double, nx: Double, ny: Double, nz: Double,
                cz: Double = 0.0) {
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
        if (acc3 == null) return
        val vz = (nx * my - ny * mx) * ratio
        tz.clear()
        for (i in 0..k) { val t = s0 + sw * i / k; tz.add(cz + cos(t) * mz + sin(t) * vz) }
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

    /**
     * La curva que [spline] dejó en [tmp], con su altura: la misma cuenta con las alturas de sus puntos ([ctlZ], [fitZ]) en lugar de
     * x, y (los puntos salen en los mismos lugares, porque dependen de los nudos y los pesos).
     */
    fun spline3(bag: Bag, lay: Int, col: Int, deg: Int, knots: DArr, ctl: DArr, w: DArr?, fit: DArr, ctlZ: DArr, fitZ: DArr) {
        if (acc3 == null || 2 * ctlZ.n != ctl.n || 2 * fitZ.n != fit.n) return
        fun pairs(z: DArr) = DArr(2 * z.n).also { for (k in 0 until z.n) { it.add(z.a[k]); it.add(0.0) } }
        val xy = tmp.a.copyOf(tmp.n)
        spline(deg, knots, pairs(ctlZ), w, pairs(fitZ), false)
        tz.clear()
        for (k in 0 until tmp.n / 2) tz.add(tmp.a[2 * k])
        // La cerrada termina en su primer punto.
        if (tz.n > 0 && tz.n + 1 == xy.size / 2) tz.add(tz.a[0])
        tmp.clear()
        for (v in xy) tmp.add(v)
        line3(bag, lay, col, null, tz)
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
    fun text(bag: Bag, o: Xf, x: Double, y: Double, h: Double, rot: Double, s: String, ha: Int, va: Int, lay: Int, col: Int, wf: Double = 1.0, span: Double = 0.0, line: Float = 1.6f) {
        if (!blockRoom(bag, 1)) return
        val f = if (wf.isFinite() && wf in 0.05..20.0) wf.toFloat() else 1f
        val sp = if (span.isFinite() && span > 0) span else 0.0
        if (o.identity) { bag.texts += RawText(fin(x), fin(y), fin(h), fin(rot), s, lay, col, ha, va, f, sp, line); return }
        val r = Math.toRadians(rot)
        val dx = o.x(cos(r), sin(r)) - o.e; val dy = o.y(cos(r), sin(r)) - o.f
        bag.texts += RawText(fin(o.x(x, y)), fin(o.y(x, y)), fin(h), Math.toDegrees(atan2(dy, dx)), s, lay, col, ha, va, f, sp, line)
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
        if (bag !== scratch || onPaper) return false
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
            if (entities() + 1 > maxEntities && !makeRoom(1, 2)) { setLimit("El plano tiene más de ${fmt(maxEntities)} entidades: se muestran las primeras."); return }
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
            tally(r.lay)
        }
    }

    /**
     * La foto guardada de un objeto (proxy graphics: [data] desde [off], [len] bytes) a [bag], pasada por [xf]. Empieza con la capa
     * [lay], el color [col] y el estilo sin resolver [st] (escala [lts]) de la entidad; la foto los puede cambiar. [layerOrder]: la
     * capa (número en [layers]) de cada número de capa de la foto, en el orden de la tabla de capas del archivo; [ltOrder]: lo mismo
     * con los tipos de línea (números de [linetype], [LT_BYLAYER] o [LT_BYBLOCK]); nulos = los de la entidad. [wipeout]: es una
     * tapa de fondo (sus polígonos tapan lo de antes y no tienen borde). Devuelve cuántas cosas se dibujaron (0 = nada: el lector la
     * cuenta como no dibujada). Datos que no cuadran: [Bad]. [note]: es una nota con flecha (su relleno negro de color verdadero es la máscara). [up]: si lo suyo va también al 3D (las tapas de fondo y las notas no).
     */
    fun proxy(bag: Bag, data: ByteArray, off: Int, len: Int, xf: Xf, lay: Int, col: Int, st: Int, lts: Double,
              layerOrder: IntArray?, ltOrder: IntArray?, wipeout: Boolean, up: Boolean = true, note: Boolean = false): Int {
        val a3 = if (up && !wipeout) acc3 else null
        // Lo del 3D no pasa por lo guardado aparte (contaría en [MARKER_OPS]): si la foto es un marcador, se quita.
        val had3 = a3?.mark(soup(bag))
        val m3 = if (xf.identity) null else Xf3.flat(xf)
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
                    if (bag.layer.n > before) n++ else if (full || blocksFull) throw ProxyStop // sin lugar en los bloques (ya avisado)
                }
                is ProxyText -> {
                    if (bag === scratch) limit = roomInScratch(1, 0, 1)
                    if (limit != null) throw ProxyStop
                    val before = bag.texts.size
                    this@PlanBuilder.text(bag, xf, o.x, o.y, o.h, o.rot, o.s, o.ha, o.va, o.l, o.c)
                    if (bag.texts.size > before) n++ else if (full || blocksFull) throw ProxyStop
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
            // En una nota la máscara va con el color del fondo de la pantalla de quien la guardó: blanco o negro (0.27.0).
            override fun trueColor(rgb: Int) { c = rgb; white = rgb == 0xFFFFFF || note && rgb == 0 }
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
            override val three get() = a3 != null
            override fun line3(xy: DoubleArray, z: DoubleArray, count: Int, closed: Boolean, fill: Boolean) {
                // Un relleno blanco es una tapa de fondo: no va.
                if (a3 == null || (fill && white) || !a3.begin(soup(bag))) return
                for (j in 0 until if (closed) count + 1 else count) {
                    val k = j % count
                    val x = xy[2 * k]; val y = xy[2 * k + 1]
                    if (m3 == null) a3.pt(x, y, z[k]) else a3.pt(m3.x(x, y, z[k]), m3.y(x, y, z[k]), m3.z(x, y, z[k]))
                }
                a3.end(l, rgb3(bag, l, c))
            }
            override fun face3(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double, cx: Double, cy: Double, cz: Double, fill: Boolean) {
                if (!(fill && white)) this@PlanBuilder.face3(bag, l, c, m3, ax, ay, az, bx, by, bz, cx, cy, cz)
            }
        }
        try {
            ProxyGraphics.decode(data, off, len, tol, sink)
            // Una foto corta: entera aparte, ya se sabe que no es un marcador.
            if (!marker) for (o in ops) put(o)
        } catch (e: ProxyStop) {}
        if (marker) { if (had3 != null) a3?.undo(soup(bag), had3); return 0 }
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
        if (texts.size + scratch.texts.size + t > maxTexts) return "El plano tiene más de ${fmt(maxTexts)} textos: se muestran los primeros."
        if (entities() + se > maxEntities && !makeRoom(se, sv)) return "El plano tiene más de ${fmt(maxEntities)} entidades: se muestran las primeras."
        if (out.xy.n / 2 + sv > maxVertices && !makeRoom(se, sv)) return "El plano tiene más de ${fmt(maxVertices)} vértices: se muestra la primera parte."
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
                if (full || blocksFull && bag !== scratch) return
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

    private fun entities() = out.layer.n + out.play.n + texts.size + pics.size

    /**
     * Sin lugar para [e] entidades y [v] vértices más: si hay tramos de patrón en el dibujo se quitan ([dropPatterns]) y se dice si
     * ahora sí caben. Falso: no había patrones o aun así no cabe.
     */
    private fun makeRoom(e: Int, v: Int): Boolean {
        if (patOut == 0) return false
        dropPatterns()
        return entities() + e <= maxEntities && out.xy.n / 2 + v <= maxVertices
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
            if (LineStyle.has(st, LineStyle.PATTERN) && !LineStyle.has(st, LineStyle.NOLINE)) { if (!onPaper) layers[out.layer.a[i]].count--; s = e; continue }
            if (wv != s) System.arraycopy(out.xy.a, 2 * s, out.xy.a, 2 * wv, 2 * (e - s))
            wv += e - s
            out.layer.a[w] = out.layer.a[i]; out.color.a[w] = out.color.a[i]
            out.wide?.let { if (i < it.n) it.a[w] = it.a[i] }
            out.style.a[w] = if (LineStyle.has(st, LineStyle.PATTERN)) st and LineStyle.FLAGS.inv() else st
            w++
            out.start.a[w] = wv
            s = e
        }
        before[n] = w
        out.wide?.let { it.n = minOf(it.n, w) }
        out.layer.n = w; out.color.n = w; out.style.n = w; out.start.n = w + 1; out.xy.n = 2 * wv
        for (k in pics.indices) pics[k] = pics[k].let { if (it.order in 0..n) PlanPic(it.data, it.ox, it.oy, it.ux, it.uy, it.vx, it.vy, it.layer, before[it.order]) else it }
        for (k in texts.indices) {
            val t = texts[k]
            if (t.order in 0..n && before[t.order] != t.order) texts[k] = t.after(before[t.order])
        }
        if (!onPaper) ents?.let { for (k in 0 until it.n) it.poly.a[k] = before[it.poly.a[k]] }
    }

    // ---------- orden de dibujo del espacio modelo (0.27.2) ----------
    /** Las entidades del espacio modelo, si el plano trae su orden de dibujo; nulo si no. */
    var ents: Ents? = null
    fun markModel(key: Long, moved: Boolean) { ents?.add(key, moved, out.layer.n, 0, texts.size, pics.size, 0) }

    /** Pone el espacio modelo, ya dibujado, en su orden. Si no hay memoria para la copia, queda en el del archivo. */
    fun sortModel() {
        val e = ents ?: return
        ents = null
        try {
            val s = e.sorted(out.layer.n, 0, texts.size, pics.size, 0) ?: return
            val n = out.layer.n
            val xy = DoubleArray(out.xy.n); val start = IntArray(n + 1)
            val lay = IntArray(n); val col = IntArray(n); val sty = IntArray(n)
            val wide = out.wide?.let { DoubleArray(n) }
            val tx = ArrayList(texts); val pc = ArrayList<PlanPic>(pics.size)
            var w = 0; var v = 0
            for (i in s.ix) {
                // Los textos y las imágenes saben cuántas polilíneas van antes.
                val d = w - s.poly[i]
                for (k in s.text[i] until s.text[i + 1]) tx[k] = texts[k].let { it.after(it.order + d) }
                for (k in s.pic[i] until s.pic[i + 1]) pc += pics[k].let { PlanPic(it.data, it.ox, it.oy, it.ux, it.uy, it.vx, it.vy, it.layer, it.order + d) }
                for (q in s.poly[i] until s.poly[i + 1]) {
                    val a = out.start.a[q]; val m = out.start.a[q + 1] - a
                    System.arraycopy(out.xy.a, 2 * a, xy, 2 * v, 2 * m)
                    v += m
                    lay[w] = out.layer.a[q]; col[w] = out.color.a[q]; sty[w] = out.style.a[q]
                    if (wide != null) wide[w] = out.wide(q)
                    start[++w] = v
                }
            }
            out.xy.a = xy; out.start.a = start; out.layer.a = lay; out.color.a = col; out.style.a = sty
            if (wide != null) out.wide!!.let { it.a = wide; it.n = n }
            texts = tx; pics = pc
        } catch (e: OutOfMemoryError) {}
    }

    // ---------- desarmar y guardar ----------
    fun setLimit(msg: String) { if (limitMsg == null) limitMsg = msg; full = true; hitNow = true }

    /** Dibuja lo de [scratch] (una entidad del espacio modelo) y lo vacía. */
    fun flush() {
        if (scratch.isEmpty) return
        hitNow = false
        expand(scratch, Xf.ID, -1, BYLAYER, 0, -1, 1.0, -1, if (acc3 != null) Xf3.ID else null)
        if (hitNow) leftOut++
        scratch.clear()
    }

    private fun resolve(c: Int, lay: Int, parent: Int) = when (c) {
        BYLAYER -> layers[lay].rgb
        BYBLOCK -> if (parent >= 0) parent else layers[lay].rgb
        else -> c
    }

    /** [pLt], [pLts] y [pLw]: tipo de línea, su escala y grosor del INSERT de este bloque (−1: espacio modelo), para lo «por bloque».
     * [m3]: la misma [xf] en el espacio, para lo que tiene altura; nulo si no se pidió el 3D o esta rama no va en él. */
    private fun expand(bag: Bag, xf: Xf, pLayer: Int, pColor: Int, depth: Int, pLt: Int, pLts: Double, pLw: Int, m3: Xf3?) {
        if (full) return
        if (!step()) return
        if (m3 != null) bag.up3?.let { expand3(it, m3, pLayer, pColor) }
        val o = bag.slices
        if (o == null) piece(bag, xf, pLayer, pColor, depth, pLt, pLts, pLw, m3, null, 0)
        else for (e in o.ix) { if (full) return; piece(bag, xf, pLayer, pColor, depth, pLt, pLts, pLw, m3, o, e) }
    }

    /** Lo de la entidad [e] del bloque, si trae orden de dibujo [o]; si no, todo: polilíneas, imágenes, puntos, textos y bloques insertados. */
    private fun piece(bag: Bag, xf: Xf, pLayer: Int, pColor: Int, depth: Int, pLt: Int, pLts: Double, pLw: Int, m3: Xf3?, o: Slices?, e: Int) {
        // Lo que agranda el bloque: los trazos de los tipos de línea crecen con él.
        val xfScale = sqrt(abs(xf.a * xf.d - xf.b * xf.c)).takeIf { it.isFinite() && it > 0 } ?: 1.0
        // Polilíneas.
        fun poly(i: Int): Boolean {
            val s = bag.start.a[i]; val e = bag.start.a[i + 1]
            if (entities() + 1 > maxEntities && !makeRoom(1, 0)) { setLimit("El plano tiene más de ${fmt(maxEntities)} entidades: se muestran las primeras."); return false }
            if (out.xy.n / 2 + (e - s) > maxVertices && !makeRoom(1, e - s)) { setLimit("El plano tiene más de ${fmt(maxVertices)} vértices: se muestra la primera parte."); return false }
            val lay = if (bag.layer.a[i] == 0 && pLayer >= 0) pLayer else bag.layer.a[i]
            val col = resolve(bag.color.a[i], lay, pColor)
            for (k in s until e) {
                val x = bag.xy.a[2 * k]; val y = bag.xy.a[2 * k + 1]
                out.xy.add(xf.x(x, y)); out.xy.add(xf.y(x, y))
            }
            out.start.add(out.xy.n / 2); out.layer.add(lay); out.color.add(col)
            out.style.add(resolveStyle(bag.style.a[i], bag.lts.a[i], lay, pLt, pLts, pLw, xfScale))
            out.setWide(bag.wide(i) * xfScale)
            tally(lay)
            return true
        }
        val pn = o?.poly?.get(e + 1) ?: bag.layer.n
        val edge = LineStyle.PATTERN or LineStyle.NOLINE
        val more = edge or LineStyle.JOIN
        var p = o?.poly?.get(e) ?: 0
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
            val show = !patternsOff && patOut + m <= patternShare && entities() + m <= maxEntities && out.xy.n / 2 + v <= maxVertices
            if (show) { for (q in j until k) poly(q); patOut += m }
            else for (q in out.layer.n - (j - p) until out.layer.n) out.style.a[q] = out.style.a[q] and LineStyle.FLAGS.inv()
            p = k
        }
        // Imágenes.
        for (i in (o?.pic?.get(e) ?: 0) until (o?.pic?.get(e + 1) ?: bag.pics.size)) {
            if (pics.size >= MAX_PICS) break
            val g = bag.pics[i]
            val lay = if (g.layer == 0 && pLayer >= 0) pLayer else g.layer
            pics += PlanPic(g.data, xf.x(g.ox, g.oy), xf.y(g.ox, g.oy), xf.a * g.ux + xf.b * g.uy, xf.c * g.ux + xf.d * g.uy, xf.a * g.vx + xf.b * g.vy, xf.c * g.vx + xf.d * g.vy,
                lay, out.layer.n - pn + minOf(g.at, pn))
            tally(lay)
        }
        // Puntos.
        for (i in (o?.point?.get(e) ?: 0) until (o?.point?.get(e + 1) ?: bag.play.n)) {
            if (entities() + 1 > maxEntities && !makeRoom(1, 0)) { setLimit("El plano tiene más de ${fmt(maxEntities)} entidades: se muestran las primeras."); return }
            val lay = if (bag.play.a[i] == 0 && pLayer >= 0) pLayer else bag.play.a[i]
            val x = bag.pxy.a[2 * i]; val y = bag.pxy.a[2 * i + 1]
            out.point(xf.x(x, y), xf.y(x, y), lay, resolve(bag.pcol.a[i], lay, pColor))
            tally(lay)
        }
        // Textos.
        for (i in (o?.text?.get(e) ?: 0) until (o?.text?.get(e + 1) ?: bag.texts.size)) {
            val t = bag.texts[i]
            if (texts.size + 1 > maxTexts) { setLimit("El plano tiene más de ${fmt(maxTexts)} textos: se muestran los primeros."); return }
            if (entities() + 1 > maxEntities && !makeRoom(1, 0)) { setLimit("El plano tiene más de ${fmt(maxEntities)} entidades: se muestran las primeras."); return }
            val lay = if (t.layer == 0 && pLayer >= 0) pLayer else t.layer
            val r = Math.toRadians(t.rot)
            val dx = xf.a * cos(r) + xf.b * sin(r); val dy = xf.c * cos(r) + xf.d * sin(r)
            val px = -xf.a * sin(r) + xf.b * cos(r); val py = -xf.c * sin(r) + xf.d * cos(r)
            texts += DxfText(xf.x(t.x, t.y), xf.y(t.x, t.y), t.h * hypot(px, py), if (xf.identity) t.rot else Math.toDegrees(atan2(dy, dx)), t.s, lay,
                resolve(t.color, lay, pColor), t.ha, t.va, order = out.layer.n, wf = (t.wf * hypot(dx, dy) / hypot(px, py)).toFloat().let { if (it.isFinite() && it > 0f) it else 1f },
                span = t.span * hypot(dx, dy), line = t.line)
            tally(lay)
        }
        // Bloques insertados.
        for (i in (o?.ins?.get(e) ?: 0) until (o?.ins?.get(e + 1) ?: bag.inserts.size)) {
            val ins = bag.inserts[i]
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
                    if (onPaper || xrefUses.size >= MAX_XREF_USES) break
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
            val up = ins.up
            val i3 = if (m3 == null || up === Up3.NONE) null else m3.after(up?.m ?: Xf3.flat(ins.xf))
            val base = Xf.move(-def.bx, -def.by)
            val sc = Xf.scale(ins.sx, ins.sy)
            for (r in 0 until ins.rows) for (c in 0 until ins.cols) {
                val cell = xf.after(ins.xf).after(Xf.move(c * ins.colSp, r * ins.rowSp)).after(sc).after(base)
                expand(def.bag, cell, lay, col, depth + 1, iLt, iLts, iLw,
                    i3?.cell(c * ins.colSp, r * ins.rowSp, ins.sx, ins.sy, up?.sz ?: 1.0, def.bx, def.by, def.bz))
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

    // ---------- hojas (0.27.0) ----------
    private class RawHoja(val name: String, val out: Bag, val texts: ArrayList<DxfText>, val pics: ArrayList<PlanPic>, val views: List<HojaVista>, val cut: Boolean)
    private val hojas = ArrayList<RawHoja>()
    private var paperEntities = 0; private var paperOut = 0; private var paperTexts = 0

    /**
     * Arma una hoja: lo que [draw] dibuje (con [flush] o con [paperBag]) va a su papel y no al espacio modelo. Va después del modelo y con sus
     * propios topes (la cuarta parte de los del plano, entre todas las hojas), así nunca le quita lugar ni lo deja como «incompleto» (0.27.1).
     * Si algo del papel no cupo, desde ahí todas las hojas lo dicen: no se sabe a cuál le falta.
     */
    fun sheet(name: String, views: List<HojaVista>, draw: () -> Unit) {
        if (hojas.size >= MAX_SHEETS) return
        val o = out; val t = texts; val g = pics; val f = full; val off = patternsOff; val po = patOut; val hn = hitNow
        if (!onPaper) blockCap = maxOf(blockCap, blockVertices + lim.maxVertices / 4)
        val bf = blocksFull; val lm = limitMsg; val lo = leftOut
        out = Bag(); texts = ArrayList(); pics = ArrayList(); full = false; blocksFull = false; patOut = 0; onPaper = true
        maxEntities = lim.maxEntities / 4 - paperEntities; maxVertices = lim.maxVertices / 4 - paperOut; maxTexts = lim.maxTexts / 4 - paperTexts
        try {
            draw()
            paperEntities += entities(); paperOut += out.xy.n / 2; paperTexts += texts.size
            if (!out.isEmpty || texts.isNotEmpty() || pics.isNotEmpty() || views.any { it.on })
                hojas += RawHoja(name.trim().take(120).ifBlank { "Hoja ${hojas.size + 1}" }, out, texts, pics, views, full || paperCut)
        } finally {
            out = o; texts = t; pics = g; full = f; blocksFull = bf; limitMsg = lm; leftOut = lo; patternsOff = off; patOut = po; onPaper = false; hitNow = hn
            maxEntities = lim.maxEntities; maxVertices = lim.maxVertices; maxTexts = lim.maxTexts
        }
    }

    /** Lo de un bloque [bag] (el del papel de una hoja) al dibujo de ahora. */
    fun paperBag(bag: Bag) = expand(bag, Xf.ID, -1, BYLAYER, 0, -1, 1.0, -1, null)

    /**
     * Una ventana: su centro ([cx], [cy]) y su tamaño [w] × [h] en el papel, la vista (centro [vx], [vy] en la vista, alto [vh], punto de mira
     * [tx], [ty] y giro [twist] en radianes), su borde [clip] si no es un rectángulo y las capas congeladas en ella. Nula si no cuadra.
     */
    fun view(cx: Double, cy: Double, w: Double, h: Double, vx: Double, vy: Double, vh: Double, tx: Double, ty: Double, twist: Double,
             clip: DoubleArray?, frozen: IntArray, on: Boolean): HojaVista? {
        if (doubleArrayOf(cx, cy, w, h, vx, vy, vh, tx, ty, twist).any { !it.isFinite() } || w <= 0 || h <= 0 || vh <= 0) return null
        val s = h / vh
        val c = cos(twist); val q = sin(twist)
        // El centro de la vista en el modelo: del sistema de la vista (girado [twist]) al mundo.
        val m = P(tx + c * vx + q * vy, ty - q * vx + c * vy)
        val box = doubleArrayOf(cx - w / 2, cy - h / 2, cx + w / 2, cy - h / 2, cx + w / 2, cy + h / 2, cx - w / 2, cy + h / 2)
        return HojaVista(clip?.takeIf { it.size >= 6 && it.all { v -> v.isFinite() } } ?: box, Fit(m, P(cx, cy), s * c, s * q), frozen, on)
    }

    // ---------- lo que comparten el DXF y el DWG (0.27.0) ----------
    /**
     * Tapa de fondo (WIPEOUT): el borde de recorte [pts] va en el espacio de la imagen: en píxeles, con el (0, 0) en el centro del píxel
     * de arriba a la izquierda y la Y hacia abajo; la imagen mide [w] × [h] píxeles (1 × 1 en las tapas). Al dibujo: el origen + U·(x + ½)
     * + V·(alto − ½ − y), con U y V el lado de un píxel en el mundo. Dos puntos son esquinas opuestas; sin borde, la imagen entera.
     * [flags]: con qué marcas va. Falso si no queda nada.
     */
    fun wipeoutInto(bag: Bag, ox: Double, oy: Double, ux: Double, uy: Double, vx: Double, vy: Double, w: Double, h: Double, pts: DArr, lay: Int, col: Int, st: Int,
                    lts: Double, flags: Int = LineStyle.WIPEOUT or LineStyle.FILL or LineStyle.NOLINE): Boolean {
        if (!(w > 0) || !(h > 0) || w > 1e9 || h > 1e9) throw Bad()
        val src = DArr(16)
        val k = pts.n / 2
        when {
            k >= 3 -> for (q in 0 until pts.n) src.add(pts.a[q])
            k == 2 -> { // dos esquinas opuestas (71 = 1)
                val x0 = pts.a[0]; val y0 = pts.a[1]; val x1 = pts.a[2]; val y1 = pts.a[3]
                for (v in doubleArrayOf(x0, y0, x1, y0, x1, y1, x0, y1)) src.add(v)
            }
            else -> for (v in doubleArrayOf(-0.5, -0.5, w - 0.5, -0.5, w - 0.5, h - 0.5, -0.5, h - 0.5)) src.add(v)
        }
        tmp.clear()
        for (q in 0 until src.n / 2) {
            val px = src.a[2 * q] + 0.5; val py = h - 0.5 - src.a[2 * q + 1]
            tmp.add(fin(ox + ux * px + vx * py)); tmp.add(fin(oy + uy * px + vy * py))
        }
        if (tmp.a[0] != tmp.a[tmp.n - 2] || tmp.a[1] != tmp.a[tmp.n - 1]) { tmp.add(tmp.a[0]); tmp.add(tmp.a[1]) }
        val before = bag.layer.n
        addPoly(bag, Xf.ID, lay, col, st or flags, lts)
        return bag.layer.n > before
    }

    /** La flecha cerrada y rellena de AutoCAD: punta en ([x0], [y0]), hacia ([x1], [y1]); largo [size], ancho un tercio. */
    fun arrowHead(bag: Bag, x0: Double, y0: Double, x1: Double, y1: Double, size: Double, lay: Int, col: Int, st: Int) {
        val l = hypot(x1 - x0, y1 - y0)
        if (!(l > 1e-12) || !size.isFinite()) return
        val ux = (x1 - x0) / l; val uy = (y1 - y0) / l
        val bx = x0 + ux * size; val by = y0 + uy * size; val w = size / 6
        tmp.clear()
        tmp.add(x0); tmp.add(y0); tmp.add(bx - uy * w); tmp.add(by + ux * w); tmp.add(bx + uy * w); tmp.add(by - ux * w); tmp.add(x0); tmp.add(y0)
        addPoly(bag, Xf.ID, lay, col, LineStyle.of(0, LineStyle.lw(st), LineStyle.FILL or LineStyle.NOLINE), 1.0)
    }

    /**
     * Una nota con flecha (MULTILEADER) sin foto guardada, con lo que trae: las líneas de cada directriz hasta su último punto, el
     * «dogleg», la flecha (triángulo relleno en la punta, del tamaño del contexto), el texto (MTEXT del contexto) o el bloque (como un
     * INSERT). Falso si no queda nada.
     */
    fun mleadInto(bag: Bag, m: MLead, lay: Int, col: Int, est: Int, elts: Double): Boolean {
        val before = bag.layer.n + bag.texts.size + bag.inserts.size
        val lst = LineStyle.of(m.lt, m.lw)
        // El tamaño de la flecha del contexto ya viene con la escala de la nota; sin él, el de la nota por la escala.
        val aSize = when {
            m.arrow.isFinite() && m.arrow > 0 -> m.arrow
            m.mainArrow.isFinite() && m.mainArrow > 0 -> m.mainArrow * m.scale
            else -> 0.0
        }
        if (m.lineType != 0) for (l in m.leaders) {
            val hasLast = l.lx.isFinite() && l.ly.isFinite() && l.hasLast != 0.0
            for (line in l.lines) {
                tmp.clear()
                for (k in 0 until line.n) tmp.add(line.a[k])
                if (hasLast) { tmp.add(l.lx); tmp.add(l.ly) }
                if (tmp.n < 4) continue
                val x0 = tmp.a[0]; val y0 = tmp.a[1]
                var k = 2
                while (k < tmp.n && tmp.a[k] == x0 && tmp.a[k + 1] == y0) k += 2
                val x1 = if (k < tmp.n) tmp.a[k] else Double.NaN; val y1 = if (k < tmp.n) tmp.a[k + 1] else Double.NaN
                if (m.lineType == 2) smooth()
                addPoly(bag, Xf.ID, lay, m.lcol, lst, elts)
                if (aSize > 0 && !m.noArrow && x1.isFinite()) arrowHead(bag, x0, y0, x1, y1, aSize, lay, m.lcol, lst)
            }
            // El «dogleg»: del último punto, en su dirección, su largo.
            if (hasLast && m.landing && m.dogleg) {
                val len = if (l.len.isFinite() && l.len > 0) l.len else if (m.mainDog.isFinite() && m.mainDog > 0) m.mainDog * m.scale else 0.0
                val dl = hypot(l.dx, l.dy)
                if (len > 0 && dl.isFinite() && dl > 1e-12) {
                    tmp.clear(); tmp.add(l.lx); tmp.add(l.ly); tmp.add(l.lx + l.dx / dl * len); tmp.add(l.ly + l.dy / dl * len)
                    addPoly(bag, Xf.ID, lay, m.lcol, lst, elts)
                }
            }
        }
        // El texto (2) o el bloque (1); sin el tipo de contenido, lo que diga el contexto.
        val t = m.txt
        if ((m.content == 2 || (m.content < 0 && m.hasText)) && t != null && m.tx.isFinite() && m.ty.isFinite()) {
            val s = TextCodes.mtext(t).take(2000)
            if (s.isNotBlank()) {
                val h = if (m.th.isFinite() && m.th > 0) m.th else 1.0
                val a = if (m.att in 1..9) m.att else 1
                text(bag, Xf.ID, m.tx, m.ty, h, Math.toDegrees(if (m.rot.isFinite()) m.rot else 0.0), TextWrap.wrap(s, h, m.width), (a - 1) % 3, 3 - (a - 1) / 3, lay, m.tcol, line = DxfText.line(m.space))
            }
        }
        if ((m.content == 1 || (m.content < 0 && m.hasBlock)) && m.bx.isFinite() && m.by.isFinite()) {
            val name = m.block
            if (name != null && blockRoom(bag, 1)) {
                val sx = if (m.bsx.isFinite() && m.bsx != 0.0) m.bsx else 1.0
                val sy = if (m.bsy.isFinite() && m.bsy != 0.0) m.bsy else 1.0
                val r = if (m.brot.isFinite()) Math.toDegrees(m.brot) else 0.0
                bag.inserts += RawInsert(name, Xf.move(m.bx, m.by).after(Xf.rot(r)), 1, 1, 0.0, 0.0, sx, sy, lay, m.bcol, est, elts, Up3.NONE)
            }
        }
        return bag.layer.n + bag.texts.size + bag.inserts.size > before
    }

    /** Los puntos de [tmp] como una curva suave que pasa por todos (las directrices curvas, 0.27.0). */
    fun smooth() {
        val n = tmp.n / 2
        if (n < 3 || n > 2000) return
        val p = tmp.a.copyOf(tmp.n)
        fun x(k: Int) = p[2 * k.coerceIn(0, n - 1)]
        fun y(k: Int) = p[2 * k.coerceIn(0, n - 1) + 1]
        tmp.clear(); tmp.add(p[0]); tmp.add(p[1])
        for (k in 0 until n - 1) for (q in 1..12) {
            val t = q / 12.0; val t2 = t * t; val t3 = t2 * t
            fun c(a: Double, b: Double, d: Double, e: Double) = 0.5 * (2 * b + (d - a) * t + (2 * a - 5 * b + 4 * d - e) * t2 + (3 * b - a - 3 * d + e) * t3)
            tmp.add(c(x(k - 1), x(k), x(k + 1), x(k + 2))); tmp.add(c(y(k - 1), y(k), y(k + 1), y(k + 2)))
        }
    }

    // ---------- imágenes pegadas (0.27.0) ----------
    private val picSeen = HashMap<Long, PicData?>()
    /** Los píxeles que caben en todas; cada una toma a lo sumo la octava parte de lo que queda: con muchas, salen con menos detalle, no por fuera. */
    private var picRoom = (lim.maxVertices * 3L / 2).coerceAtMost(8_000_000L)

    /**
     * Una imagen pegada a [bag] con sus cuatro esquinas [c] ([OlePic.corners]). [key]: con qué se reconoce la misma imagen repetida (el mismo
     * logo en cien sitios se lee y se guarda una vez); [data] la saca. Falso si no trae una imagen que se entienda o ya no cabe.
     */
    fun picture(bag: Bag, c: DoubleArray, key: Long, lay: Int, data: (maxPx: Int) -> PicData?): Boolean {
        val d = if (picSeen.containsKey(key)) picSeen[key] else {
            val px = minOf(OlePic.MAX_PX.toLong(), picRoom / 8).toInt()
            // Una imagen que no cabe en la memoria se queda por fuera; el plano sigue (0.27.1).
            (if (px < 4096 || picSeen.size > 5000) null else try { data(px) } catch (e: OutOfMemoryError) { null }).also { picSeen[key] = it; if (it != null) picRoom -= it.px.size }
        } ?: return false
        if (!blockRoom(bag, 4)) return false
        bag.pics += RawPic(d, fin(c[6]), fin(c[7]), fin(c[4] - c[6]), fin(c[5] - c[7]), fin(c[0] - c[6]), fin(c[1] - c[7]), lay, bag.layer.n)
        return true
    }

    /** El dibujo final. */
    fun build(version: String, charset: String, insUnits: Int, extMin: P?, extMax: P?, truncated: Boolean, geo: DxfGeo?): DxfDrawing {
        clipRays(extMin, extMax)
        if (missingMore > 0) warnings += "Y faltan otros $missingMore bloques o referencias externas (no se nombran todos)."
        if (damaged > 0) warnings += "Se saltaron $damaged partes dañadas del archivo."
        val ls = layers.map { DxfLayer(it.name, it.rgb, it.off, it.frozen).also { d -> d.count = it.count } }
        val lines = polys(out)
        val pts = Pts(out.pxy.a, out.play.a, out.pcol.a, out.play.n)
        val info = DxfInfo(version, charset, insUnits, extMin, extMax, counts, skipped, paper, damaged, leftOut, limitMsg, truncated, warnings.toList(),
            xrefs = xrefNames.values.toList(), missingBlocks = blockNames.values.toList(), missingMore = blockMore.size,
            xrefsMore = xrefMore.size, readMs = (System.nanoTime() - t0) / 1_000_000, sheets = hojas.size)
        return DxfDrawing(ls, lines, pts, texts, info, geo, if (lim.blocks) fileBlocks() else emptyList(), ltOut.toList(), xrefUses.toList(),
            three = acc3?.build(), pics = pics, sheets = hojas.map { h ->
                PlanHoja(h.name, DxfDrawing(ls, polys(h.out), Pts(h.out.pxy.a, h.out.play.a, h.out.pcol.a, h.out.play.n), h.texts,
                    DxfInfo(version, charset, insUnits, null, null, emptyMap(), emptyMap(), 0, 0, 0, null, false, emptyList()), null, linetypes = ltOut.toList(), pics = h.pics), h.views, h.cut)
            })
    }

    private fun polys(b: Bag) = Polys(b.xy.a, b.start.a, b.layer.a, b.color.a, b.layer.n, b.style.a,
        b.wide?.let { w -> if (w.n == 0) null else FloatArray(b.layer.n) { if (it < w.n) w.a[it].toFloat() else 0f } })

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
        /** Imágenes pegadas que se dibujan, y hojas del plano (0.27.0). */
        const val MAX_PICS = 5000
        const val MAX_SHEETS = 100
        /** Inserciones de referencias externas que se recuerdan para pegarles otro plano (0.24.0). */
        const val MAX_XREF_USES = 500
        /** El nombre técnico de una clase de AutoCAD o Civil 3D: el texto de una foto que es solo un marcador. */
        // Con el nombre de la clase entre paréntesis, como lo escribe AutoCAD: «AcDbMLeader (ACDB_MLEADER_CLASS)» (revisión final 0.24.0).
        private val CLASS_NAME = Regex("^(AcDb|AcAd|Acad|AecDb|AeccDb|Aecc)[A-Za-z0-9_]+( *\\([A-Za-z0-9_ ]+\\))?$")
    }
}

/** Una directriz de una nota con flecha: su último punto (10), el «dogleg» (11 y su largo 40) y sus líneas (vértices desde la flecha). */
internal class MlLeader {
    var lx = Double.NaN; var ly = Double.NaN; var hasLast = 1.0; var dx = Double.NaN; var dy = Double.NaN; var len = Double.NaN
    val lines = ArrayList<DArr>()
}

/** Lo que trae una nota con flecha (MULTILEADER), del DXF o del DWG (0.27.0), con los colores y el estilo ya entendidos; ángulos en radianes. */
internal class MLead {
    var scale = 1.0; var arrow = Double.NaN; var mainArrow = Double.NaN; var noArrow = false
    var txt: String? = null; var hasText = true; var tx = Double.NaN; var ty = Double.NaN; var rot = 0.0; var th = Double.NaN; var att = 1; var tcol = BYBLOCK
    /** El ancho del texto, para partir sus renglones (0: sin partir). */
    var width = 0.0
    /** El factor del espacio entre renglones. */
    var space = 1.0
    var hasBlock = false; var block: String? = null; var bx = Double.NaN; var by = Double.NaN; var bsx = 1.0; var bsy = 1.0; var brot = 0.0; var bcol = BYBLOCK
    /** 0 sin línea, 1 rectas, 2 curva. */
    var lineType = 1; var lcol = BYBLOCK; var lt = LT_BYLAYER; var lw = LW_BYLAYER; var landing = true; var dogleg = true; var mainDog = Double.NaN
    /** 1 bloque, 2 texto; −1 no se sabe. */
    var content = -1
    val leaders = ArrayList<MlLeader>()
}

/** Partir un MTEXT en renglones por el ancho de su cuadro, como AutoCAD (0.27.0). */
internal object TextWrap {
    /** Lo que mide [s] aproximadamente, en altos de letra mayúscula (Arial). */
    fun measure(s: String): Double { var w = 0.0; for (c in s) w += width(c); return w }

    private fun width(c: Char): Double = when (c) {
        'i', 'l', 'j', 'I', '|', '!', '.', ',', ':', ';', '\'' -> 0.36
        ' ', 'f', 't', 'r', '(', ')', '-', '/' -> 0.44
        'm', 'M', 'W', 'w', '%', '@' -> 1.18
        in 'A'..'Z', 'Á', 'É', 'Í', 'Ó', 'Ú', 'Ñ', '&' -> 0.96
        else -> 0.77
    }

    /**
     * [s] con saltos de línea donde pasa del ancho [w] de su cuadro (letra de alto [h]). [lines]: cuántos renglones tiene según el archivo
     * (0 = no se sabe): se busca el tamaño de letra con el que da eso, porque las letras de los planos no miden todas igual.
     */
    fun wrap(s: String, h: Double, w: Double, lines: Int = 0): String {
        if (!(w > 0) || !(h > 0) || !w.isFinite()) return s
        val room = w / h
        if (lines <= 0) return at(s, room)
        if (s.count { it == '\n' } + 1 >= lines) return s
        var best = at(s, room)
        var off = kotlin.math.abs(best.count { it == '\n' } + 1 - lines)
        for (k in doubleArrayOf(0.95, 1.05, 0.9, 1.1, 0.85, 1.18, 0.8, 1.27, 0.72, 1.4, 1.6)) {
            if (off == 0) break
            val t = at(s, room * k); val d = kotlin.math.abs(t.count { it == '\n' } + 1 - lines)
            if (d < off) { best = t; off = d }
        }
        return best
    }

    private fun at(s: String, room: Double): String {
        val sb = StringBuilder(s.length + 8)
        for ((k, par) in s.split('\n').withIndex()) {
            if (k > 0) sb.append('\n')
            var x = 0.0
            for ((j, word) in par.split(' ').withIndex()) {
                val ww = measure(word)
                if (j > 0) { if (x + 0.44 + ww > room && x > 0) { sb.append('\n'); x = 0.0 } else { sb.append(' '); x += 0.44 } }
                sb.append(word); x += ww
            }
        }
        return sb.toString()
    }
}
