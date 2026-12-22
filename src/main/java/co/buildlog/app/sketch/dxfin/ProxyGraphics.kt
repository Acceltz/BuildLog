package co.buildlog.app.sketch.dxfin

import java.nio.charset.Charset
import kotlin.math.*

/**
 * Lo que sale de la «foto guardada» de un objeto (0.24.0): el lector lo pasa a su bolsa con [PlanBuilder.proxy]. Las coordenadas
 * llegan ya en el mundo del objeto (con las transformaciones de la propia foto aplicadas), en x, y; las alturas, solo si las pide ([three], 0.26.0).
 */
internal interface ProxySink {
    /** Polilínea de [count] puntos (x, y, x, y… en [xy]); [closed]: cerrada; [fill]: polígono relleno. */
    fun poly(xy: DoubleArray, count: Int, closed: Boolean, fill: Boolean)
    /** Texto en una línea: punto, alto, giro en grados contra el reloj, alineación como [DxfText] (ha 0 izquierda; va 0 línea base). */
    fun text(x: Double, y: Double, h: Double, rot: Double, s: String, ha: Int, va: Int)
    /** Color: RGB (≥ 0), [BYLAYER] o [BYBLOCK]. */
    fun color(c: Int)
    /**
     * Color verdadero (RGB) del comando 22 con el método C2 (0.24.0, revisión final): un relleno blanco así es una tapa de fondo; el
     * blanco del 7 de AutoCAD (C3, comando 14) no, porque es la punta de una flecha. Si no se distingue, es [color].
     */
    fun trueColor(rgb: Int) = color(rgb)
    /** Número de capa de la foto (el orden de la tabla de capas del archivo). */
    fun layer(index: Int)
    /** Número de tipo de línea de la foto (el orden de la tabla de tipos de línea del archivo). */
    fun linetype(index: Int)
    /** Grosor sin resolver: centésimas de mm (0 a 211), [LW_BYLAYER], [LW_BYBLOCK] o [LW_DEFAULT]. */
    fun lineweight(lw: Int)

    /** Si quiere también lo que tiene altura ([line3] y [face3]); si no, no se llaman. */
    val three: Boolean get() = false
    /**
     * Una polilínea o un arco con su altura: [count] puntos en [xy] (x, y…) y [z]. También las aristas de las mallas y los polígonos
     * que están todos en z = 0 (los demás van como caras). [fill]: es un relleno. Los arreglos se reutilizan.
     */
    fun line3(xy: DoubleArray, z: DoubleArray, count: Int, closed: Boolean, fill: Boolean) {}
    /** Un triángulo de una malla, de un «shell» o de un polígono que no está en z = 0. [fill]: el polígono es un relleno. */
    fun face3(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double, cx: Double, cy: Double, cz: Double, fill: Boolean) {}
}

/**
 * La «foto guardada» (proxy graphics) de los objetos que la app no conoce: Civil 3D, notas con flecha, tapas de fondo… Es una
 * lista de comandos de dibujo (sección 29 de la especificación pública de la ODA).
 *
 * Formato, comprobado con fotos reales de notas con flecha (MULTILEADER), tapas de fondo (WIPEOUT) y tablas (ACAD_TABLE):
 * little-endian; RL tamaño total y RL número de comandos; cada comando, RL tamaño (con sus 8 bytes de cabecera), RL tipo y sus
 * datos, rellenos hasta un múltiplo de 4 (el relleno de los textos no siempre es cero). RL = entero de 4 bytes, RD = número de
 * 8 bytes, 3RD = un punto o un vector (x, y, z).
 *
 * Lo que se dibuja: 2 círculo, 3 círculo por 3 puntos, 4 arco, 5 arco por 3 puntos, 6 polilínea, 7 polígono, 8 malla, 9 «shell»
 * (caras), 10 y 11 texto, 12 línea sin fin, 13 rayo, 32 polilínea con normal, 36 y 38 texto Unicode. Lo que cambia cómo se
 * dibuja: 14 color (ACI), 16 capa, 18 tipo de línea, 20 relleno, 22 color verdadero, 23 grosor, 29 y 30 apilar una
 * transformación, 31 quitarla. Se entienden y no cambian nada: 1 recuadro, 19 marcas de selección, 21 (sin datos), 24 escala del
 * tipo de línea, 25 espesor, 26 estilo de impresión, 27 y 28 recortes (se dibuja todo, sin recortar), 34 material, 35 mapeo y
 * 37. No se dibujan y se saltan por su tamaño: 33 (polilínea liviana: sus datos van por bits, como en el DWG, y no hay muestras
 * para comprobarlo), 15 y 17 (capa y tipo de línea por nombre: no se sabe cuál es), 51 y cualquier otro.
 */
internal object ProxyGraphics {
    /**
     * Tipo de línea «por capa» y «por bloque» en el comando 18 (así vienen en las fotos reales, como en los DWG R12). La
     * especificación dice −1 y −2: también se aceptan y llegan a [ProxySink.linetype] como estos dos.
     */
    const val LT_BYLAYER_INDEX = 32767
    const val LT_BYBLOCK_INDEX = 32766
    /** Transformaciones apiladas a la vez (más es un archivo dañado). */
    const val MAX_STACK = 64
    /** Letras de un texto (lo demás se corta). */
    const val MAX_TEXT = 4000

    /**
     * Recorre la foto [data] desde [off] ([len] bytes) y la entrega a [sink]. [tol]: error máximo de los arcos pasados a tramos
     * rectos, en unidades del dibujo. Devuelve cuántos comandos se entendieron; lo desconocido se salta por su tamaño. Datos que no
     * cuadran (tamaños fuera del arreglo, conteos absurdos, números que no son números, índices fuera de la lista): [Bad].
     *
     * Primero se revisa la foto entera sin entregar nada (y se mide lo que ocupa, para el largo de las líneas sin fin); si algo no
     * cuadra, sale [Bad] antes de dibujar. El arreglo de [ProxySink.poly] se reutiliza: quien lo recibe lo copia.
     */
    fun decode(data: ByteArray, off: Int, len: Int, tol: Double, sink: ProxySink): Int {
        if (off < 0 || len < 8 || len > data.size - off) throw Bad()
        val total = le32(data, off)
        val count = le32(data, off + 4)
        if (total < 8 || total > len || count < 0 || count > (total - 8) / 8) throw Bad()
        val end = off + total
        var q = off + 8
        for (k in 0 until count) {
            if (end - q < 8) throw Bad()
            val size = le32(data, q)
            if (size < 8 || size > end - q) throw Bad()
            q += size
        }
        val run = ProxyRun(data, off + 8, count, tol, sink)
        run.pass(false)
        return run.pass(true)
    }

    fun le32(d: ByteArray, at: Int): Int =
        (d[at].toInt() and 255) or ((d[at + 1].toInt() and 255) shl 8) or ((d[at + 2].toInt() and 255) shl 16) or (d[at + 3].toInt() shl 24)
}

/** Una lectura de la foto: dos pasadas por los mismos comandos, la primera solo revisa y mide, la segunda dibuja. */
private class ProxyRun(private val d: ByteArray, private val first: Int, private val count: Int, tol: Double, private val sink: ProxySink) {
    private val tol = if (tol > 0 && tol.isFinite()) tol else 0.02
    private var emit = false

    // La transformación actual (4 × 4, por filas: la traslación va en los elementos 3, 7 y 11) y la pila.
    private val m = DoubleArray(16)
    private var ident = true
    private val stack = DoubleArray(ProxyGraphics.MAX_STACK * 16)
    private val stackIdent = BooleanArray(ProxyGraphics.MAX_STACK)
    private var depth = 0
    private val t16 = DoubleArray(16)
    private val r16 = DoubleArray(16)
    private var fill = false

    // Lo que ocupa el dibujo (de la primera pasada), para el largo de las líneas sin fin.
    private var x0 = Double.POSITIVE_INFINITY; private var y0 = Double.POSITIVE_INFINITY
    private var x1 = Double.NEGATIVE_INFINITY; private var y1 = Double.NEGATIVE_INFINITY

    private val buf = DArr()
    private val verts = DArr()
    /** Con altura (0.26.0): la de cada punto de [buf] y de [verts]; si no se piden, quedan vacíos. */
    private val three = sink.three
    private val bufZ = DArr(0)
    private val vertsZ = DArr(0)

    // El comando que se lee: empieza en [cs], termina en [ce]; [p] avanza.
    private var cs = 0; private var ce = 0; private var p = 0
    // El último punto pasado por la transformación.
    private var wx = 0.0; private var wy = 0.0; private var wz = 0.0
    // Ejes del plano de un arco ([ax]… y [bx]…, unitarios) y su normal ([kx]…).
    private var ax = 1.0; private var ay = 0.0; private var az = 0.0
    private var bx = 0.0; private var by = 1.0; private var bz = 0.0
    private var kx = 0.0; private var ky = 0.0; private var kz = 1.0
    // Centro y radio del círculo por tres puntos.
    private var ox = 0.0; private var oy = 0.0; private var oz = 0.0; private var rr = 0.0

    fun pass(emit: Boolean): Int {
        this.emit = emit
        identity(); depth = 0; fill = false
        var q = first
        var ok = 0
        for (k in 0 until count) {
            val size = ProxyGraphics.le32(d, q)
            cs = q; ce = q + size; p = q + 8
            if (command(ProxyGraphics.le32(d, q + 4))) ok++
            q += size
        }
        return ok
    }

    /** Un comando (los tamaños ya se revisaron en [ProxyGraphics.decode]); falso si no se conoce. */
    private fun command(type: Int): Boolean {
        when (type) {
            1, 19, 21, 24, 25, 26, 27, 28, 34, 35, 37 -> {}
            2 -> circle()
            3 -> circle3()
            4 -> arc()
            5 -> arc3()
            6, 32 -> poly(false)
            7 -> poly(true)
            8 -> mesh()
            9 -> shell()
            10 -> text(wide = false, long = false)
            11 -> text(wide = false, long = true)
            12 -> ray(true)
            13 -> ray(false)
            14 -> aci(int())
            16 -> { val v = int(); if (emit) sink.layer(v) }
            18 -> linetype(int())
            20 -> fill = int() == 1
            22 -> trueColor(int())
            23 -> lineweight(int())
            29, 30 -> push()
            31 -> pop()
            36 -> text(wide = true, long = false)
            38 -> text(wide = true, long = true)
            else -> return false
        }
        return true
    }

    // ---------- lectura, siempre dentro del comando ----------
    private fun need(n: Long) { if (n < 0 || n > ce - p) throw Bad() }
    /** Que quepan [n] puntos (3 RD cada uno). */
    private fun needPoints(n: Long) { if (n < 0 || n > (ce - p) / 24) throw Bad() }
    private fun int(): Int { need(4); val v = ProxyGraphics.le32(d, p); p += 4; return v }
    private fun num(): Double {
        need(8)
        val v = Double.fromBits((ProxyGraphics.le32(d, p).toLong() and 0xFFFFFFFFL) or (ProxyGraphics.le32(d, p + 4).toLong() shl 32))
        p += 8
        if (!v.isFinite()) throw Bad()
        return v
    }
    private fun skip(n: Int) { need(n.toLong()); p += n }

    /**
     * Un texto con cero al final (de 2 bytes si es Unicode), y el relleno hasta un múltiplo de 4 contado desde el principio del
     * comando. En la primera pasada solo lo salta.
     */
    private fun str(wide: Boolean): String {
        val start = p
        var end = p
        val next: Int
        if (wide) {
            while (end + 1 < ce && (d[end].toInt() != 0 || d[end + 1].toInt() != 0)) end += 2
            next = if (end + 1 < ce) end + 2 else ce
        } else {
            while (end < ce && d[end].toInt() != 0) end++
            next = if (end < ce) end + 1 else ce
        }
        p = minOf(ce, cs + ((next - cs + 3) and 3.inv()))
        if (!emit) return ""
        return if (wide) String(d, start, minOf(end - start, 2 * ProxyGraphics.MAX_TEXT) and 1.inv(), Charsets.UTF_16LE)
        else TextCodes.unicode(String(d, start, minOf(end - start, ProxyGraphics.MAX_TEXT), CP1252))
    }

    // ---------- transformaciones ----------
    private fun identity() { for (i in 0 until 16) m[i] = if (i % 5 == 0) 1.0 else 0.0; ident = true }

    /** 29 y 30: la matriz (16 RD por filas) se aplica antes de la actual: lo que sigue va en sus coordenadas. */
    private fun push() {
        for (i in 0 until 16) t16[i] = num()
        if (depth >= ProxyGraphics.MAX_STACK) throw Bad()
        System.arraycopy(m, 0, stack, depth * 16, 16); stackIdent[depth] = ident; depth++
        if (ident) System.arraycopy(t16, 0, m, 0, 16)
        else {
            for (i in 0 until 4) for (j in 0 until 4) {
                var s = 0.0
                for (k in 0 until 4) s += m[i * 4 + k] * t16[k * 4 + j]
                r16[i * 4 + j] = s
            }
            for (i in 0 until 16) { if (!r16[i].isFinite()) throw Bad(); m[i] = r16[i] }
        }
        ident = (0 until 16).all { m[it] == if (it % 5 == 0) 1.0 else 0.0 }
    }

    /** 31: vuelve a la anterior; sin nada apilado no hace nada. */
    private fun pop() {
        if (depth == 0) return
        depth--
        System.arraycopy(stack, depth * 16, m, 0, 16); ident = stackIdent[depth]
    }

    /** El punto (x, y, z) pasado por la transformación: queda en [wx], [wy] (y [wz]; si no cuadra, solo se pierde el 3D). */
    private fun world(x: Double, y: Double, z: Double) {
        if (ident) { wx = x; wy = y; wz = z; return }
        var tx = m[0] * x + m[1] * y + m[2] * z + m[3]
        var ty = m[4] * x + m[5] * y + m[6] * z + m[7]
        val w = m[12] * x + m[13] * y + m[14] * z + m[15]
        if (w != 1.0) { if (!(abs(w) > 1e-300)) throw Bad(); tx /= w; ty /= w }
        if (!tx.isFinite() || !ty.isFinite()) throw Bad()
        wx = tx; wy = ty
        if (three) wz = (m[8] * x + m[9] * y + m[10] * z + m[11]) / w
    }

    /** Lee un punto y lo pasa por la transformación. */
    private fun point() { val x = num(); val y = num(); val z = num(); world(x, y, z) }

    /** Un vector (sin traslación) pasado por la transformación, en planta. */
    private fun vx(x: Double, y: Double, z: Double) = if (ident) x else m[0] * x + m[1] * y + m[2] * z
    private fun vy(x: Double, y: Double, z: Double) = if (ident) y else m[4] * x + m[5] * y + m[6] * z

    private fun add() { buf.add(wx); buf.add(wy); if (three) bufZ.add(wz); if (!emit) ext(wx, wy) }
    private fun clear() { buf.clear(); bufZ.clear() }
    private fun ext(x: Double, y: Double) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
    /** Lo de [buf] a quien recibe; [up]: también como línea con su altura (primero: la del plano puede cortar la lectura). */
    private fun out(closed: Boolean, filled: Boolean, up: Boolean = false) {
        if (!emit || buf.n < 4) return
        if (up && three) sink.line3(buf.a, bufZ.a, buf.n / 2, closed, filled)
        sink.poly(buf.a, buf.n / 2, closed, filled)
    }

    /** Si todas las alturas de [z] son 0. */
    private fun flat(z: DArr): Boolean { for (k in 0 until z.n) if (!(abs(z.a[k]) <= 1e-9)) return false; return true }

    /** El triángulo de los puntos [i], [j] y [k] de [xy] con sus alturas [z]. */
    private fun tri(xy: DArr, z: DArr, i: Int, j: Int, k: Int, filled: Boolean) {
        val a = xy.a
        sink.face3(a[2 * i], a[2 * i + 1], z.a[i], a[2 * j], a[2 * j + 1], z.a[j], a[2 * k], a[2 * k + 1], z.a[k], filled)
    }

    /** Vértice de una malla o de un «shell», a [verts]. */
    private fun vertex() { point(); verts.add(wx); verts.add(wy); if (three) vertsZ.add(wz); if (!emit) ext(wx, wy) }

    // ---------- estado ----------
    private fun aci(v: Int) {
        val c = when (v) { 0 -> BYBLOCK; 256 -> BYLAYER; in 1..255 -> Aci.rgb(v); in -255..-1 -> Aci.rgb(-v); else -> return }
        if (emit) sink.color(c)
    }

    /** 22: el método en el byte alto (C0 por capa, C1 por bloque, C2 RGB, C3 índice ACI, C5 primer plano); los demás no cambian nada. */
    private fun trueColor(v: Int) {
        when ((v ushr 24) and 0xFF) {
            0xC0 -> if (emit) sink.color(BYLAYER)
            0xC1 -> if (emit) sink.color(BYBLOCK)
            0xC2 -> if (emit) sink.trueColor(v and 0xFFFFFF)
            0xC3 -> aci(v and 0xFFFF)
            0xC5 -> if (emit) sink.color(Aci.rgb(7))
        }
    }

    private fun linetype(v: Int) {
        if (!emit) return
        sink.linetype(when (v) { -1 -> ProxyGraphics.LT_BYLAYER_INDEX; -2 -> ProxyGraphics.LT_BYBLOCK_INDEX; else -> v })
    }

    /** 23: centésimas de mm; −1 por capa, −2 por bloque, −3 (o lo que no se entienda) por defecto. */
    private fun lineweight(v: Int) {
        if (!emit) return
        sink.lineweight(when { v == -1 -> LW_BYLAYER; v == -2 -> LW_BYBLOCK; v in 0..211 -> v; else -> LW_DEFAULT })
    }

    // ---------- dibujo ----------
    /** 6 y 32 (polilínea; la normal del 32 no hace falta), 7 polígono: relleno si el relleno está activo. */
    private fun poly(polygon: Boolean) {
        val n = int()
        needPoints(n.toLong())
        clear()
        repeat(n) { point(); add() }
        // Con altura: una polilínea es una línea; un polígono, sus caras en abanico, y si está en z = 0, su contorno (el relleno no va).
        val faces = polygon && three && emit && n > 2 && !flat(bufZ)
        if (faces) for (k in 2 until n) tri(buf, bufZ, 0, k - 1, k, fill)
        out(polygon, polygon && fill, up = !faces && !(polygon && fill))
    }

    private fun circle() {
        val cx = num(); val cy = num(); val cz = num(); val r = num()
        val nx = num(); val ny = num(); val nz = num()
        if (!(r > 0)) return
        basis(nx, ny, nz)
        curve(cx, cy, cz, r, 2 * PI, 0, true)
    }

    /** 4: centro, radio, normal, vector hacia el inicio, barrido (rad) y tipo (0 abierto, 1 sector, 2 cuerda). */
    private fun arc() {
        val cx = num(); val cy = num(); val cz = num(); val r = num()
        val nx = num(); val ny = num(); val nz = num()
        val sx = num(); val sy = num(); val sz = num()
        val sw = num()
        val kind = if (ce - p >= 4) int() else 0
        if (!(r > 0) || sw == 0.0) return
        basis(nx, ny, nz)
        // El vector de inicio, llevado al plano del arco.
        val dot = sx * kx + sy * ky + sz * kz
        val ux = sx - dot * kx; val uy = sy - dot * ky; val uz = sz - dot * kz
        val l = sqrt(ux * ux + uy * uy + uz * uz)
        if (l > 1e-12 * sqrt(sx * sx + sy * sy + sz * sz) && l > 0) {
            ax = ux / l; ay = uy / l; az = uz / l
            bx = ky * az - kz * ay; by = kz * ax - kx * az; bz = kx * ay - ky * ax
        }
        val sweep = sw.coerceIn(-2 * PI, 2 * PI)
        curve(cx, cy, cz, r, sweep, if (kind in 0..2) kind else 0, abs(sweep) >= 2 * PI - 1e-12)
    }

    private fun circle3() {
        val x1 = num(); val y1 = num(); val z1 = num()
        val x2 = num(); val y2 = num(); val z2 = num()
        val x3 = num(); val y3 = num(); val z3 = num()
        if (!center3(x1, y1, z1, x2, y2, z2, x3, y3, z3)) return
        startAt(x1, y1, z1)
        curve(ox, oy, oz, rr, 2 * PI, 0, true)
    }

    /** 5: del primero al tercero pasando por el segundo; en línea, el tramo recto. */
    private fun arc3() {
        val x1 = num(); val y1 = num(); val z1 = num()
        val x2 = num(); val y2 = num(); val z2 = num()
        val x3 = num(); val y3 = num(); val z3 = num()
        val kind = if (ce - p >= 4) int() else 0
        if (!center3(x1, y1, z1, x2, y2, z2, x3, y3, z3)) {
            clear()
            world(x1, y1, z1); add(); world(x2, y2, z2); add(); world(x3, y3, z3); add()
            out(false, false, up = true)
            return
        }
        startAt(x1, y1, z1)
        val qx = x3 - ox; val qy = y3 - oy; val qz = z3 - oz
        var ang = atan2(qx * bx + qy * by + qz * bz, qx * ax + qy * ay + qz * az)
        if (ang <= 0) ang += 2 * PI
        curve(ox, oy, oz, rr, ang, if (kind in 0..2) kind else 0, false)
    }

    /** Ejes del plano de normal ([nx], [ny], [nz]) como en el DXF (el «eje arbitrario»); sin normal, el plano XY. */
    private fun basis(nx: Double, ny: Double, nz: Double) {
        val l = sqrt(nx * nx + ny * ny + nz * nz)
        if (!(l > 1e-12) || !l.isFinite()) { kx = 0.0; ky = 0.0; kz = 1.0 } else { kx = nx / l; ky = ny / l; kz = nz / l }
        if (abs(kx) < 1.0 / 64 && abs(ky) < 1.0 / 64) { ax = kz; ay = 0.0; az = -kx } else { ax = -ky; ay = kx; az = 0.0 }
        val la = sqrt(ax * ax + ay * ay + az * az)
        ax /= la; ay /= la; az /= la
        bx = ky * az - kz * ay; by = kz * ax - kx * az; bz = kx * ay - ky * ax
    }

    /** El primer eje apunta del centro ([ox]…) al punto dado; el segundo, la normal por el primero. */
    private fun startAt(x: Double, y: Double, z: Double) {
        ax = (x - ox) / rr; ay = (y - oy) / rr; az = (z - oz) / rr
        bx = ky * az - kz * ay; by = kz * ax - kx * az; bz = kx * ay - ky * ax
    }

    /** Centro, radio y normal del círculo por tres puntos (en [ox]…, [rr], [kx]…); falso si están en línea o repetidos. */
    private fun center3(x1: Double, y1: Double, z1: Double, x2: Double, y2: Double, z2: Double, x3: Double, y3: Double, z3: Double): Boolean {
        val ux = x1 - x3; val uy = y1 - y3; val uz = z1 - z3
        val vx = x2 - x3; val vy = y2 - y3; val vz = z2 - z3
        // c = u × v (su sentido es el de recorrer 1, 2, 3)
        val cx = uy * vz - uz * vy; val cy = uz * vx - ux * vz; val cz = ux * vy - uy * vx
        val c2 = cx * cx + cy * cy + cz * cz
        val u2 = ux * ux + uy * uy + uz * uz; val v2 = vx * vx + vy * vy + vz * vz
        if (!(c2 > 1e-24 * u2 * v2) || !c2.isFinite()) return false
        // centro = 3 + ((|u|² v − |v|² u) × c) / (2 |c|²)
        val sx = u2 * vx - v2 * ux; val sy = u2 * vy - v2 * uy; val sz = u2 * vz - v2 * uz
        ox = x3 + (sy * cz - sz * cy) / (2 * c2); oy = y3 + (sz * cx - sx * cz) / (2 * c2); oz = z3 + (sx * cy - sy * cx) / (2 * c2)
        rr = sqrt((x1 - ox) * (x1 - ox) + (y1 - oy) * (y1 - oy) + (z1 - oz) * (z1 - oz))
        if (!(rr > 0) || !rr.isFinite()) return false
        val l = sqrt(c2); kx = cx / l; ky = cy / l; kz = cz / l
        return true
    }

    /**
     * Arco de centro ([cx], [cy], [cz]) y radio [r] en el plano de los ejes [ax]… y [bx]…, desde el primero barriendo [sw] (rad,
     * negativo = al otro lado). [kind]: 0 abierto, 1 sector (con el centro), 2 cuerda; [full]: la vuelta completa.
     */
    private fun curve(cx: Double, cy: Double, cz: Double, r: Double, sw: Double, kind: Int, full: Boolean) {
        val grow = if (ident) 1.0 else max(hypot(vx(ax, ay, az), vy(ax, ay, az)), hypot(vx(bx, by, bz), vy(bx, by, bz)))
        val k = segments(r * grow, abs(sw))
        clear()
        if (kind == 1 && !full) { world(cx, cy, cz); add() }
        val n0 = buf.n
        for (i in 0..k) {
            val a = sw * i / k
            val c = cos(a); val s = sin(a)
            world(cx + r * (c * ax + s * bx), cy + r * (c * ay + s * by), cz + r * (c * az + s * bz)); add()
        }
        // Vuelta completa: el último punto es exactamente el primero.
        if (full) { buf.a[buf.n - 2] = buf.a[n0]; buf.a[buf.n - 1] = buf.a[n0 + 1]; if (three) bufZ.a[bufZ.n - 1] = bufZ.a[n0 / 2] }
        val closed = full || kind == 1 || kind == 2
        out(closed, closed && fill, up = true)
    }

    /** Tramos para un arco, como [PlanBuilder.segments]: error de la cuerda ≤ tolerancia, al menos 24 por vuelta, a lo sumo 720. */
    private fun segments(r: Double, sweep: Double): Int {
        val step = if (r <= tol) PI / 2 else 2 * acos(1 - tol * 0.9 / r)
        val byTol = ceil(sweep / step)
        val byTurn = ceil(sweep / (2 * PI / 24))
        return max(1.0, max(byTol, byTurn)).coerceAtMost(720.0).toInt()
    }

    /**
     * 8: filas × columnas de puntos; se dibujan sus filas y sus columnas. Una medida en 0 con la otra no es una malla: sin esto,
     * 0 × 2 000 millones pasaba la revisión y recorría las columnas vacías una por una (revisión 0.24.0).
     */
    private fun mesh() {
        val rows = int(); val cols = int()
        if (rows < 0 || cols < 0) throw Bad()
        val n = rows.toLong() * cols
        if (n == 0L && (rows != 0 || cols != 0)) throw Bad()
        needPoints(n)
        verts.clear(); vertsZ.clear()
        repeat(n.toInt()) { vertex() }
        if (!emit) return
        // Con altura: sus caras; si está toda en z = 0 (o es una sola fila), sus líneas.
        val flat = !three || rows < 2 || cols < 2 || flat(vertsZ)
        if (!flat) for (i in 0 until rows - 1) for (j in 0 until cols - 1) {
            val v = i * cols + j
            tri(verts, vertsZ, v, v + 1, v + cols + 1, false); tri(verts, vertsZ, v, v + cols + 1, v + cols, false)
        }
        for (i in 0 until rows) {
            clear()
            for (j in 0 until cols) vert(i * cols + j)
            out(false, false, up = flat)
        }
        for (j in 0 until cols) {
            clear()
            for (i in 0 until rows) vert(i * cols + j)
            out(false, false, up = flat)
        }
    }

    /**
     * 9: RL vértices y sus puntos; RL largo de la lista de caras y la lista (cada cara: cuántos vértices, positivo, y sus índices;
     * un conteo negativo es un hueco de la cara anterior); luego, si vienen, los datos de las aristas (RL marcas: 1 colores, 2
     * capas, 4 tipos de línea, 0x20 marcas de selección, 0x40 visibilidad; un RL por arista de cada uno, en ese orden). Con el
     * relleno activo, cada cara sin huecos es un polígono relleno; si no, se dibujan sus aristas visibles (una polilínea por cara
     * cuando se ven todas). Los datos de las caras y los vértices (colores, normales) no se usan.
     */
    private fun shell() {
        val nv = int()
        needPoints(nv.toLong())
        verts.clear(); vertsZ.clear()
        repeat(nv) { vertex() }
        val fl = int()
        if (fl < 0 || fl > (ce - p) / 4) throw Bad()
        val f0 = p
        var i = 0; var q = f0; var edges = 0L
        while (i < fl) {
            val c = ProxyGraphics.le32(d, q); q += 4; i++
            if (c == Int.MIN_VALUE) throw Bad()
            val ac = abs(c)
            if (ac > fl - i) throw Bad()
            for (j in 0 until ac) { val v = ProxyGraphics.le32(d, q + 4 * j); if (v < 0 || v >= nv) throw Bad() }
            q += 4 * ac; i += ac; edges += ac
        }
        p = q
        // Visibilidad de las aristas: si los datos no caben (otro formato), se ven todas.
        var vis = -1
        if (ce - p >= 4) {
            val flags = int()
            var at = p.toLong()
            for (bit in EDGE_BEFORE_VIS) if (flags and bit != 0) at += 4 * edges
            if (flags and 0x40 != 0 && at + 4 * edges <= ce) vis = at.toInt()
        }
        if (!emit) return
        val flat = !three || flat(vertsZ)
        i = 0; q = f0
        var e = 0
        while (i < fl) {
            val c = ProxyGraphics.le32(d, q); q += 4; i++
            val ac = abs(c)
            val holes = c > 0 && i + ac < fl && ProxyGraphics.le32(d, q + 4 * ac) < 0
            // Con altura: la cara sin huecos, en abanico; una con huecos, sus aristas (en abanico los taparía).
            val face = !flat && c > 0 && !holes && ac >= 3
            if (face) for (j in 2 until ac)
                tri(verts, vertsZ, ProxyGraphics.le32(d, q), ProxyGraphics.le32(d, q + 4 * j - 4), ProxyGraphics.le32(d, q + 4 * j), false)
            if (c > 0 && fill && !holes && ac >= 3) {
                clear()
                for (j in 0 until ac) vert(ProxyGraphics.le32(d, q + 4 * j))
                out(true, true)
            } else loopEdges(q, ac, vis, e, up = !face)
            q += 4 * ac; i += ac; e += ac
        }
    }

    private fun vert(v: Int) { buf.add(verts.a[2 * v]); buf.add(verts.a[2 * v + 1]); if (three) bufZ.add(vertsZ.a[v]) }

    /** Las aristas visibles de un contorno de [ac] vértices (índices desde [q]); [e]: su primera arista en la lista de visibilidad. */
    private fun loopEdges(q: Int, ac: Int, vis: Int, e: Int, up: Boolean) {
        if (ac < 2) return
        fun idx(j: Int) = ProxyGraphics.le32(d, q + 4 * (j % ac))
        fun seen(j: Int) = vis < 0 || ProxyGraphics.le32(d, vis + 4 * (e + j)) != 0
        clear()
        if (ac == 2) {
            if (seen(0) || seen(1)) { vert(idx(0)); vert(idx(1)); out(false, false, up) }
            return
        }
        var start = -1
        for (j in 0 until ac) if (!seen(j)) { start = j; break }
        if (start < 0) {
            for (j in 0 until ac) vert(idx(j))
            out(true, false, up)
            return
        }
        // Tramos de aristas visibles seguidas, empezando después de una invisible.
        for (t in 1..ac) {
            val j = (start + t) % ac
            if (seen(j)) {
                if (buf.n == 0) vert(idx(j))
                vert(idx(j + 1))
            } else { out(false, false, up); clear() }
        }
        out(false, false, up)
    }

    /**
     * 10 y 36 (punto, normal, dirección, alto, ancho, inclinación y el texto) y 11 y 38 (punto, normal, dirección, el texto, RL
     * cuántas letras (−1: hasta el cero), RL «tal cual» (0: «%%d» y los demás se traducen), alto y lo demás, que no se usa). El
     * giro sale de la dirección; el alto crece con la transformación. Van desde su línea base a la izquierda.
     */
    private fun text(wide: Boolean, long: Boolean) {
        point(); val tx = wx; val ty = wy
        val nx = num(); val ny = num(); val nz = num()
        val dx = num(); val dy = num(); val dz = num()
        var s: String
        val h: Double
        var raw = false
        if (!long) { h = num(); skip(16); s = str(wide) }
        else {
            s = str(wide)
            val n = int(); raw = int() != 0; h = num()
            if (n in 0 until s.length) s = s.substring(0, n)
        }
        if (!emit) { ext(tx, ty); return }
        if (!raw) s = TextCodes.plain(s)
        val rx = vx(dx, dy, dz); val ry = vy(dx, dy, dz)
        val rot = if (rx != 0.0 || ry != 0.0) Math.toDegrees(atan2(ry, rx)) else 0.0
        var grow = 1.0
        if (!ident) {
            // «Hacia arriba» de la letra: la normal por la dirección.
            val l0 = sqrt(nx * nx + ny * ny + nz * nz)
            val qx = if (l0 > 0) nx else 0.0; val qy = if (l0 > 0) ny else 0.0; val qz = if (l0 > 0) nz else 1.0
            val ux = qy * dz - qz * dy; val uy = qz * dx - qx * dz; val uz = qx * dy - qy * dx
            val l = sqrt(ux * ux + uy * uy + uz * uz)
            if (l > 0) grow = hypot(vx(ux, uy, uz), vy(ux, uy, uz)) / l
        }
        sink.text(tx, ty, h * grow, rot, s, 0, 0)
    }

    /**
     * 12 línea sin fin y 13 rayo (dos puntos): un tramo de 1000 veces lo que ocupa el resto de la foto, con tope ([MAX_REACH]):
     * con cifras enormes daba infinito y se rompía a mitad de la foto, ya entregada una parte (revisión 0.24.0).
     */
    private fun ray(both: Boolean) {
        point(); val px = wx; val py = wy
        point()
        if (!emit) return
        val dx = wx - px; val dy = wy - py
        val l = hypot(dx, dy)
        if (!(l > 0) || !l.isFinite()) return
        val size = if (x1 >= x0) max(x1 - x0, y1 - y0) else 0.0
        val reach = min(1000 * max(size, l), MAX_REACH)
        val ux = dx / l * reach; val uy = dy / l * reach
        clear()
        if (both) { buf.add(px - ux); buf.add(py - uy) } else { buf.add(px); buf.add(py) }
        buf.add(px + ux); buf.add(py + uy)
        out(false, false)
    }

    companion object {
        /** Los datos de las aristas que van antes de la visibilidad: colores, capas, tipos de línea y marcas de selección. */
        val EDGE_BEFORE_VIS = intArrayOf(0x1, 0x2, 0x4, 0x20)
        /** Largo máximo de media línea sin fin: sumado a cualquier punto finito sigue siendo finito. */
        const val MAX_REACH = 1e100
        val CP1252: Charset = Charset.forName("windows-1252")
    }
}
