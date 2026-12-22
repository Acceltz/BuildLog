package co.buildlog.app.sketch.dxfin

import kotlin.math.*

/*
 * Lo que arma [Plan3] mientras se lee un DXF o un DWG (0.26.0), solo con [DxfLimits.three]: [PlanBuilder] entrega aquí las caras y
 * las líneas con su altura. Todo en arreglos que crecen (ni un objeto por vértice o por cara) y con un solo tope para lo del plano
 * y lo guardado en los bloques. Nada de esto cambia el dibujo en planta ni sus avisos.
 */

/** Una transformación del espacio: x' = a·x + b·y + c·z + tx; y' con d, e, f y ty; z' con g, h, i y tz. */
internal class Xf3(val a: Double, val b: Double, val c: Double, val tx: Double, val d: Double, val e: Double, val f: Double, val ty: Double,
                   val g: Double, val h: Double, val i: Double, val tz: Double) {
    fun x(x: Double, y: Double, z: Double) = a * x + b * y + c * z + tx
    fun y(x: Double, y: Double, z: Double) = d * x + e * y + f * z + ty
    fun z(x: Double, y: Double, z: Double) = g * x + h * y + i * z + tz

    /** Esta después de [o] (primero [o]). */
    fun after(o: Xf3) = Xf3(
        a * o.a + b * o.d + c * o.g, a * o.b + b * o.e + c * o.h, a * o.c + b * o.f + c * o.i, x(o.tx, o.ty, o.tz),
        d * o.a + e * o.d + f * o.g, d * o.b + e * o.e + f * o.h, d * o.c + e * o.f + f * o.i, y(o.tx, o.ty, o.tz),
        g * o.a + h * o.d + i * o.g, g * o.b + h * o.e + i * o.h, g * o.c + h * o.f + i * o.i, z(o.tx, o.ty, o.tz))

    /**
     * Una celda de un bloque insertado: primero se quita el punto base ([bx], [by], [bz]), luego la escala, luego se corre ([dx], [dy])
     * (su fila y su columna, que no se escalan) y al final esta. En altura: z' = sz · (z − bz) + la del punto de inserción.
     */
    fun cell(dx: Double, dy: Double, sx: Double, sy: Double, sz: Double, bx: Double, by: Double, bz: Double): Xf3 {
        val px = dx - bx * sx; val py = dy - by * sy; val pz = -bz * sz
        return Xf3(a * sx, b * sy, c * sz, x(px, py, pz), d * sx, e * sy, f * sz, y(px, py, pz), g * sx, h * sy, i * sz, z(px, py, pz))
    }

    companion object {
        val ID = Xf3(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0)

        /** La misma [o] del plano; la altura no cambia. */
        fun flat(o: Xf) = Xf3(o.a, o.b, 0.0, o.e, o.c, o.d, 0.0, o.f, 0.0, 0.0, 1.0, 0.0)

        /** Si [Xf.ocs] toma esa extrusión como la de siempre (+Z). */
        fun up(nx: Double, ny: Double, nz: Double) = nx * nx + ny * ny + nz * nz < 1e-24 || (abs(nx) < 1e-12 && abs(ny) < 1e-12 && nz > 0)

        /** Del sistema del objeto al mundo, como [Xf.ocs] pero con la altura: los puntos van a [z] sobre el plano de la extrusión. */
        fun ocs(nx: Double, ny: Double, nz: Double, z: Double): Xf3 {
            if (up(nx, ny, nz)) return if (z == 0.0) ID else Xf3(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, z)
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            val n0 = nx / l; val n1 = ny / l; val n2 = nz / l
            var ax0: Double; var ax1: Double; var ax2: Double
            if (abs(n0) < 1.0 / 64 && abs(n1) < 1.0 / 64) { ax0 = n2; ax1 = 0.0; ax2 = -n0 } else { ax0 = -n1; ax1 = n0; ax2 = 0.0 }
            val la = sqrt(ax0 * ax0 + ax1 * ax1 + ax2 * ax2); ax0 /= la; ax1 /= la; ax2 /= la
            // Ay = N × Ax: N y Ax son unitarios y perpendiculares.
            return Xf3(ax0, n1 * ax2 - n2 * ax1, n0, z * n0, ax1, n2 * ax0 - n0 * ax2, n1, z * n1, ax2, n0 * ax1 - n1 * ax0, n2, z * n2)
        }

        /** El punto ([x], [y], [z]) y el giro [deg] de un INSERT con su extrusión. */
        fun insert(nx: Double, ny: Double, nz: Double, x: Double, y: Double, z: Double, deg: Double): Xf3 {
            val r = Math.toRadians(deg); val c = cos(r); val s = sin(r)
            return ocs(nx, ny, nz, 0.0).after(Xf3(c, -s, 0.0, x, s, c, 0.0, y, 0.0, 0.0, 1.0, z))
        }
    }
}

/** Lo que un INSERT tiene de altura, si no es lo de siempre: su punto y su giro en el espacio y su escala en z. */
internal class Up3(val m: Xf3, val sz: Double) {
    companion object {
        /** Lo que no va al 3D: las cotas, las notas y lo que tiene la altura dañada. */
        val NONE = Up3(Xf3.ID, 1.0)
    }
}

/** Arreglo de Float que crece; [add] no aparta más de [max]. */
internal class FArr {
    var a = FloatArray(0); var n = 0
    fun add(v: Double, max: Int) {
        if (n == a.size) a = a.copyOf(min(n.toLong() + (n shr 1) + 36, max.toLong()).toInt().coerceAtLeast(n + 1))
        a[n++] = v.toFloat()
    }
}

/**
 * Caras y líneas guardadas como Float relativos a un origen, que cambia cuando una cara o una línea empieza a más de [far] del
 * anterior: con un punto suelto en 0, 0 y lo demás en millones de metros, un solo origen perdería los centímetros. El resultado
 * ([Acc3.build]) sí queda con uno solo: el que más cosas tiene.
 */
internal class Soup3(private val far: Double) {
    /** Los orígenes: desde cuál cara o línea vale cada uno. */
    class Origins(private val far: Double) {
        val at = IArr(4); val o = DArr(12)
        fun pick(k: Int, x: Double, y: Double, z: Double) {
            val q = o.n - 3
            if (q >= 0 && !(far < abs(x - o.a[q]) || far < abs(y - o.a[q + 1]) || far < abs(z - o.a[q + 2]))) return
            at.add(k); o.add(x); o.add(y); o.add(z)
        }
        fun trim(count: Int) { while (at.n > 0 && at.a[at.n - 1] >= count) { at.n--; o.n -= 3 } }
    }
    val face = FArr(); val faceLayer = IArr(4); val faceRgb = IArr(4); val faceFrom = Origins(far)
    val line = FArr(); val start = IArr(4).apply { add(0) }; val lineLayer = IArr(4); val lineRgb = IArr(4)
    val lineFrom = Origins(far)
    val faces get() = faceLayer.n
    val lines get() = lineLayer.n

    fun facePt(x: Double, y: Double, z: Double, max: Int) = put(face, faceFrom.o, x, y, z, max)
    fun linePt(x: Double, y: Double, z: Double, max: Int) = put(line, lineFrom.o, x, y, z, max)
    private fun put(to: FArr, o: DArr, x: Double, y: Double, z: Double, max: Int) {
        to.add(x - o.a[o.n - 3], max); to.add(y - o.a[o.n - 2], max); to.add(z - o.a[o.n - 1], max)
    }

    /** Deja solo las primeras [f] caras y [l] líneas. */
    fun cut(f: Int, l: Int) {
        faceLayer.n = f; faceRgb.n = f; face.n = 9 * f
        lineLayer.n = l; lineRgb.n = l; start.n = l + 1; line.n = 3 * start.a[l]
        faceFrom.trim(f); lineFrom.trim(l)
    }
}

/**
 * El 3D que se está armando: [out] (ya en el mundo, con capa y color resueltos) y los topes. Caras: la mitad de los vértices del
 * plano; vértices de línea: otra mitad. Lo guardado en los bloques cuenta en los dos, y llega a lo sumo a la mitad de cada uno: los
 * bloques se leen primero, y en un plano real de 1,3 millones de vértices en bloques no quedaba lugar para dibujar ninguno. Al llegar
 * a un tope no entra nada más de esa clase (así contar lo que falta de un bloque repetido miles de veces no lo recorre) y se cuenta
 * en [leftOut].
 */
internal class Acc3(maxVertices: Int) {
    private val cap = min(maxVertices / 2, (Int.MAX_VALUE - 64) / 9)
    val out = Soup3(FAR)
    /** Lo gastado y si ya no cabe más: caras y vértices de línea del resultado ([FACE], [LINE]) y los guardados en bloques (+ [KEPT]). */
    private val spent = IntArray(4)
    private val full = BooleanArray(4)
    val faceFull get() = full[FACE]
    val lineFull get() = full[LINE]
    var leftOut = 0L

    private fun kind(s: Soup3, k: Int) = if (s === out) k else k + KEPT
    /** Lo que queda del tope [k]. */
    private fun room(k: Int) = if (k < KEPT) cap - spent[k] - spent[k + KEPT] else min(cap / 2 - spent[k], cap - spent[k] - spent[k - KEPT])

    /** Un número que sirve: ni NaN ni infinito ni una cifra absurda (con ella todo lo demás perdería su lugar en un Float). */
    fun ok(v: Double) = abs(v) < MAX_COORD

    /**
     * Un triángulo a [s]. Con números que no sirven, o sin área porque repite una punta, no va. [charge]: aun así gasta del tope
     * (lo de los bloques se recorre en cada inserción: sin esto, uno que nunca deja nada se recorrería sin fin).
     */
    fun face(s: Soup3, lay: Int, rgb: Int, ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double,
             cx: Double, cy: Double, cz: Double, charge: Boolean = false) {
        val k = kind(s, FACE)
        if (full[k]) { leftOut++; return }
        val good = ok(ax) && ok(ay) && ok(az) && ok(bx) && ok(by) && ok(bz) && ok(cx) && ok(cy) && ok(cz) &&
            !(ax == bx && ay == by && az == bz) && !(bx == cx && by == cy && bz == cz) && !(ax == cx && ay == cy && az == cz)
        if (!good && !charge) return
        if (room(k) < 1) { full[k] = true; if (good) leftOut++; return }
        spent[k]++
        if (!good) return
        s.faceFrom.pick(s.faces, ax, ay, az)
        s.facePt(ax, ay, az, 9 * cap); s.facePt(bx, by, bz, 9 * cap); s.facePt(cx, cy, cz, 9 * cap)
        s.faceLayer.add(lay); s.faceRgb.add(rgb)
    }

    // La línea que se está guardando.
    private var cur: Soup3? = null
    private var count = 0
    private var max = 0
    private var bad = false
    private var over = false
    private var lx = 0.0; private var ly = 0.0; private var lz = 0.0

    /** Empieza una línea en [s]; siguen sus puntos ([pt]) y [end]. Falso: ya no caben más líneas (queda contada). */
    fun begin(s: Soup3): Boolean {
        cur = null
        val k = kind(s, LINE)
        if (full[k]) { leftOut++; return false }
        cur = s; count = 0; max = room(k); bad = false; over = false
        return true
    }

    fun pt(x: Double, y: Double, z: Double) {
        val s = cur ?: return
        if (bad || over) return
        if (!ok(x) || !ok(y) || !ok(z)) { bad = true; return }
        if (count > 0 && x == lx && y == ly && z == lz) return
        if (count >= max) { over = true; return }
        if (count == 0) s.lineFrom.pick(s.lines, x, y, z)
        s.linePt(x, y, z, 3 * cap)
        lx = x; ly = y; lz = z; count++
    }

    /** Termina la línea: con un número que no sirve o con menos de dos puntos no queda. [charge]: los vértices que gasta aunque no quede. */
    fun end(lay: Int, rgb: Int, charge: Int = 0) {
        val s = cur ?: return
        cur = null
        if (bad || over || count < 2) {
            s.cut(s.faces, s.lines)
            if (over) { full[kind(s, LINE)] = true; leftOut++ } else spend(kind(s, LINE), charge)
            return
        }
        spent[kind(s, LINE)] += max(count, min(charge, max))
        s.lineLayer.add(lay); s.lineRgb.add(rgb); s.start.add(s.line.n / 3)
    }

    /** Gasta [n] del tope [k]; falso si no caben. */
    private fun spend(k: Int, n: Int): Boolean {
        if (n > room(k)) { full[k] = true; return false }
        spent[k] += n
        return true
    }

    /** La altura de un INSERT guardado en un bloque gasta de los vértices de línea; falso si no cabe (queda contado). */
    fun keepInsert(): Boolean = spend(LINE + KEPT, UP_COST).also { if (!it) leftOut++ }

    /** Cuánto había, para quitar lo que dejó una foto guardada que no sirvió ([undo]). */
    class Mark(val faces: Int, val lines: Int, val spent: IntArray, val full: BooleanArray, val leftOut: Long)
    fun mark(s: Soup3) = Mark(s.faces, s.lines, spent.copyOf(), full.copyOf(), leftOut)
    fun undo(s: Soup3, m: Mark) {
        s.cut(m.faces, m.lines)
        m.spent.copyInto(spent); m.full.copyInto(full); leftOut = m.leftOut
    }

    /** Lo armado, con un solo origen: el del grupo con más vértices (lo suelto lejos no le quita los centímetros a la obra). */
    fun build(): Plan3 {
        var best = -1L; var ox = 0.0; var oy = 0.0; var oz = 0.0
        /** Cada grupo de [f]: su origen y los números de [Soup3.face] o [Soup3.line] que van de uno a otro. */
        fun each(f: Soup3.Origins, end: (Int) -> Int, total: Int, go: (Int, Int, Double, Double, Double) -> Unit) {
            for (i in 0 until f.at.n) go(end(f.at.a[i]), if (i + 1 < f.at.n) end(f.at.a[i + 1]) else total, f.o.a[3 * i], f.o.a[3 * i + 1], f.o.a[3 * i + 2])
        }
        fun all(go: (FloatArray, Int, Int, Double, Double, Double) -> Unit) {
            each(out.faceFrom, { 9 * it }, 9 * out.faces) { a, b, x, y, z -> go(out.face.a, a, b, x, y, z) }
            each(out.lineFrom, { 3 * out.start.a[it] }, out.line.n) { a, b, x, y, z -> go(out.line.a, a, b, x, y, z) }
        }
        all { _, a, b, x, y, z -> if ((b - a).toLong() > best) { best = (b - a).toLong(); ox = x; oy = y; oz = z } }
        all { v, a, b, x, y, z ->
            if (x != ox || y != oy || z != oz) { var k = a; while (k < b) { v[k] = (v[k] + (x - ox)).toFloat(); v[k + 1] = (v[k + 1] + (y - oy)).toFloat(); v[k + 2] = (v[k + 2] + (z - oz)).toFloat(); k += 3 } }
        }
        return Plan3(ox, oy, oz, out.face.a, out.faceLayer.a, out.faceRgb.a, out.faces, out.line.a, out.start.a, out.lineLayer.a, out.lineRgb.a, out.lines,
            leftOut.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }

    companion object {
        private const val FACE = 0
        private const val LINE = 1
        private const val KEPT = 2
        /** La coordenada más grande que va al 3D (ninguna de un plano de verdad llega ahí, ni en milímetros). */
        const val MAX_COORD = 1e12
        /** Lo lejos que puede empezar una cara o una línea de un bloque del origen de las anteriores: el Float guarda ahí medio milímetro. */
        const val FAR = 8192.0
        /** Lo que gasta del tope de las líneas la altura de un INSERT guardado en un bloque ([Up3], en vértices). */
        const val UP_COST = 12
    }
}
