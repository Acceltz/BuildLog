package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/*
 * La geometría de los ejes, parcelas y líneas de un LandXML (0.25.0): rectas, curvas circulares y espirales (clotoides) pasadas a
 * vértices en arreglos que crecen (nada de un objeto por vértice). Todo en metros, x = Este, y = Norte.
 */

/** Los vértices (x, y, x, y…) vistos como una lista de [P]: cada [P] se arma al pedirlo, no se guarda uno por vértice. */
internal class LandXmlPts(private val xy: DoubleArray, override val size: Int) : AbstractList<P>() {
    override fun get(index: Int): P {
        if (index < 0 || index >= size) throw IndexOutOfBoundsException("Vértice $index de $size")
        return P(xy[2 * index], xy[2 * index + 1])
    }
}

/** Un tope de cantidad (vértices, triángulos u objetos) que se va gastando mientras se lee. */
internal class LandXmlBudget(val max: Long) {
    var used = 0L
        private set
    val left get() = max - used
    /** Reserva [k]; falso (sin reservar nada) si no cabe. */
    fun take(k: Long): Boolean { if (k < 0 || used + k > max) return false; used += k; return true }
    fun give(k: Long) { used = (used - k).coerceAtLeast(0) }
}

/** Se acabó el tope de vértices a mitad de una línea: la línea no va. */
internal class LandXmlFull : RuntimeException("Tope de vértices") {
    override fun fillInStackTrace(): Throwable = this
}

/**
 * Una línea que se va armando (un eje, el borde de una parcela, una línea de rasgo), elemento por elemento y en orden. Cada vértice
 * se reserva en [vtx] antes de guardarlo; si no cabe, [LandXmlFull]. [z] por vértice (NaN si no se sabe; solo con [withZ]).
 */
internal class LandXmlLine(private val vtx: LandXmlBudget, private val withZ: Boolean, private val cancelled: () -> Boolean = { false }) {
    private var xy = DoubleArray(64)
    private var zs = if (withZ) DoubleArray(32) else DoubleArray(0)
    var n = 0
        private set
    /** Rumbo (radianes, desde el Este contra el reloj) de la tangente al final de lo armado; NaN si no se sabe. */
    var dir = Double.NaN
        private set
    /** Tramos que no se tocaban (más de 1 mm) y se unieron con una recta. */
    var gaps = 0
        private set
    /** Espirales cuyo cálculo no llegaba a su punto final (más de 10 cm) y se ajustaron. */
    var offSpirals = 0
        private set

    val lastX get() = xy[2 * n - 2]
    val lastY get() = xy[2 * n - 1]

    private fun push(x: Double, y: Double, z: Double) {
        // Una curva puede dar millones de vértices: cancelar también se mira aquí.
        if ((n and 0xFFFF) == 0xFFFF && cancelled()) throw kotlin.coroutines.cancellation.CancellationException("Lectura cancelada")
        if (!vtx.take(1)) throw LandXmlFull()
        if (2 * n + 2 > xy.size) xy = xy.copyOf(grow(xy.size, 2 * n + 2, 2))
        xy[2 * n] = x; xy[2 * n + 1] = y
        if (withZ) { if (n + 1 > zs.size) zs = zs.copyOf(grow(zs.size, n + 1, 1)); zs[n] = z }
        n++
    }

    /** Capacidad nueva: el doble, pero sin pasar de lo que aún cabe en el tope ([per] números por vértice). */
    private fun grow(old: Int, need: Int, per: Int): Int {
        val room = (need.toLong() + per * vtx.left).coerceAtMost(Int.MAX_VALUE - 8L)
        val twice = max(old * 2L, 64L).coerceAtMost(Int.MAX_VALUE - 8L)
        return max(need.toLong(), min(twice, room)).toInt()
    }

    /** Agrega el vértice si no es el mismo de antes. */
    fun to(x: Double, y: Double, z: Double = Double.NaN) {
        if (!x.isFinite() || !y.isFinite()) return
        if (n > 0 && abs(x - lastX) < 1e-9 && abs(y - lastY) < 1e-9) return
        push(x, y, z)
    }

    /** El comienzo de un elemento: si no toca el final de lo armado (más de 1 mm) se une con una recta y se cuenta el hueco. */
    fun begin(x: Double, y: Double, z: Double = Double.NaN) {
        if (n > 0 && hypot(x - lastX, y - lastY) > 1e-3) gaps++
        else if (n > 0) return
        to(x, y, z)
    }

    /** El rumbo al final es el del último tramo (tras una línea quebrada). */
    fun aim() { if (n >= 2) dir = atan2(lastY - xy[2 * n - 3], lastX - xy[2 * n - 4]) }

    /** Antes de agregar [k] vértices de una vez: si no caben (o [k] no es un número), [LandXmlFull] sin reservar memoria. */
    fun need(k: Double) { if (!(k <= vtx.left.toDouble())) throw LandXmlFull() }

    fun line(sx: Double, sy: Double, sz: Double, ex: Double, ey: Double, ez: Double) {
        begin(sx, sy, sz)
        to(ex, ey, ez)
        if (hypot(ex - sx, ey - sy) > 1e-9) dir = atan2(ey - sy, ex - sx)
    }

    /**
     * Curva circular de (sx, sy) a (ex, ey) con centro (cx, cy), contra el reloj si [ccw]: un vértice al menos cada metro y error de
     * cuerda de 2 cm a lo sumo. La cota (si se sabe) va en línea recta de una punta a la otra.
     */
    fun arc(sx: Double, sy: Double, sz: Double, cx: Double, cy: Double, ex: Double, ey: Double, ez: Double, ccw: Boolean) {
        val r = hypot(sx - cx, sy - cy)
        // Una curva de menos de 1 mm es un punto (y su sentido se confunde con una vuelta entera).
        if (!r.isFinite() || r < 1e-6 || hypot(ex - sx, ey - sy) < 1e-3) { line(sx, sy, sz, ex, ey, ez); return }
        val a0 = atan2(sy - cy, sx - cx)
        val a1 = atan2(ey - cy, ex - cx)
        var sw = (a1 - a0).mod(2 * PI)
        if (!ccw) sw -= 2 * PI
        if (abs(sw) < 1e-12) { line(sx, sy, sz, ex, ey, ez); return }
        val step = stepAngle(r)
        val m = ceil(abs(sw) / step)
        need(m + 1)
        begin(sx, sy, sz)
        val k = m.toInt()
        for (i in 1 until k) {
            val t = i.toDouble() / k
            val a = a0 + sw * t
            to(cx + r * cos(a), cy + r * sin(a), sz + (ez - sz) * t)
        }
        to(ex, ey, ez)
        dir = a1 + if (ccw) PI / 2 else -PI / 2
    }

    /**
     * Espiral (clotoide: la curvatura cambia en línea recta con lo recorrido) de largo [len] desde (sx, sy) con rumbo inicial [theta0],
     * de la curvatura [k0] a la [k1] (1/radio, positiva contra el reloj; 0 = recta). Se integra por tramos de 1 m a lo sumo (Gauss de 5
     * puntos) y, si se sabe su final ([hasEnd]: (ex, ey)), la pequeña diferencia se reparte a lo largo para que llegue justo ahí.
     */
    fun spiral(sx: Double, sy: Double, sz: Double, theta0: Double, len: Double, k0: Double, k1: Double,
               hasEnd: Boolean, ex: Double, ey: Double, ez: Double) {
        if (!len.isFinite() || len <= 1e-9 || !theta0.isFinite() || !k0.isFinite() || !k1.isFinite()) {
            if (hasEnd) line(sx, sy, sz, ex, ey, ez); return
        }
        val kmax = max(abs(k0), abs(k1))
        // Sagita de un tramo h con curvatura k: h²·k/8 ≤ 2 cm.
        val h = if (kmax < 1e-12) 1.0 else min(1.0, sqrt(0.16 / kmax))
        val m = ceil(len / h)
        need(m + 1)
        begin(sx, sy, sz)
        val k = m.toInt()
        val first = n
        val dk = (k1 - k0) / len
        fun theta(s: Double) = theta0 + k0 * s + dk * s * s / 2
        var x = sx; var y = sy
        val zEnd = if (hasEnd) ez else sz
        for (i in 1..k) {
            val a = len * (i - 1) / k; val b = len * i / k
            val c = (a + b) / 2; val w = (b - a) / 2
            var gx = 0.0; var gy = 0.0
            for (j in GX.indices) { val t = theta(c + w * GX[j]); gx += GW[j] * cos(t); gy += GW[j] * sin(t) }
            x += w * gx; y += w * gy
            // Sin repetir: un tramo de largo casi cero no agrega vértice.
            to(x, y, sz + (zEnd - sz) * i / k)
        }
        if (hasEnd && ex.isFinite() && ey.isFinite() && n > first) {
            val dx = ex - x; val dy = ey - y
            if (hypot(dx, dy) > 0.10) offSpirals++
            // El vértice i-ésimo agregado está en s = len·i/k: se corre en proporción.
            val added = n - first
            for (j in 0 until added) {
                val t = (j + 1).toDouble() / added
                xy[2 * (first + j)] += dx * t; xy[2 * (first + j) + 1] += dy * t
            }
            xy[2 * (n - 1)] = ex; xy[2 * (n - 1) + 1] = ey
        }
        dir = theta(len)
    }

    /** Los vértices (x, y, x, y…) recortados a lo usado. */
    fun xy(): DoubleArray = xy.copyOf(2 * n)

    /** Las cotas, o nulo si alguna no se sabe. */
    fun z(): DoubleArray? = if (!withZ || n == 0) null else zs.copyOf(n).takeIf { a -> a.all { it.isFinite() } }

    fun pts(): List<P> = LandXmlPts(xy(), n)

    /** Devuelve al tope lo que gastó esta línea (cuando no va). */
    fun release() { vtx.give(n.toLong()); n = 0 }

    companion object {
        private val GX = doubleArrayOf(0.0, -0.5384693101056831, 0.5384693101056831, -0.9061798459386640, 0.9061798459386640)
        private val GW = doubleArrayOf(0.5688888888888889, 0.4786286704993665, 0.4786286704993665, 0.2369268850561891, 0.2369268850561891)

        /** El paso en ángulo de una curva de radio [r]: 1 m de arco a lo sumo y error de cuerda de 2 cm a lo sumo. */
        fun stepAngle(r: Double): Double = min(1.0 / r, 2 * acos((1 - 0.02 / r).coerceIn(-1.0, 1.0))).coerceAtLeast(1e-9)

        /**
         * El centro de una curva sin centro en el archivo: desde su PI (vértice de las tangentes) y el radio (o, sin radio, el que sale
         * de la tangente y la deflexión); sin PI, desde la cuerda y el radio (arco menor). [ccw]: el sentido, nulo si no se sabe.
         * Devuelve (cx, cy, ccw) o nulo si no alcanza.
         */
        fun center(sx: Double, sy: Double, ex: Double, ey: Double, pix: Double, piy: Double, radius: Double, ccw: Boolean?): Triple<Double, Double, Boolean>? {
            if (pix.isFinite() && piy.isFinite()) {
                val tx = pix - sx; val ty = piy - sy
                val t = hypot(tx, ty)
                if (t < 1e-9) return null
                val ux = tx / t; val uy = ty / t
                val cross = tx * (ey - piy) - ty * (ex - pix)
                val left = ccw ?: (cross > 0)
                var r = radius
                if (!(r.isFinite() && r > 1e-6)) {
                    val ox = ex - pix; val oy = ey - piy
                    val delta = abs(atan2(tx * oy - ty * ox, tx * ox + ty * oy))
                    if (delta < 1e-9) return null
                    r = t / tan(delta / 2)
                }
                val s = if (left) 1.0 else -1.0
                return Triple(sx - s * r * uy, sy + s * r * ux, left)
            }
            if (radius.isFinite() && radius > 1e-6 && ccw != null) {
                val mx = (sx + ex) / 2; val my = (sy + ey) / 2
                val c = hypot(ex - sx, ey - sy) / 2
                if (c < 1e-9) return null
                val hh = sqrt(max(0.0, radius * radius - c * c))
                val ux = (ex - sx) / (2 * c); val uy = (ey - sy) / (2 * c)
                val s = if (ccw) 1.0 else -1.0
                return Triple(mx - s * hh * uy, my + s * hh * ux, ccw)
            }
            return null
        }
    }
}

/** Números de un texto del LandXML («2070400.25 4880300.5 2575»), rápido y sin pedazos de texto por número. */
internal object LandXmlNums {
    private val POW = DoubleArray(23) { var p = 1.0; repeat(it) { p *= 10 }; p }
    private const val EXACT = 1L shl 53

    /** Cuántos números trae [s] (separados por espacios o comas). */
    fun count(s: CharSequence): Int {
        var k = 0; var i = 0; val n = s.length
        while (i < n) {
            while (i < n && sep(s[i])) i++
            if (i >= n) break
            k++
            while (i < n && !sep(s[i])) i++
        }
        return k
    }

    /** Los primeros números de [s] en [out] (hasta [max]); lo que no es número queda en NaN. Devuelve cuántos. */
    fun parse(s: CharSequence, out: DoubleArray, max: Int = out.size): Int {
        var k = 0; var i = 0; val n = s.length
        while (i < n && k < max) {
            while (i < n && sep(s[i])) i++
            if (i >= n) break
            val a = i
            while (i < n && !sep(s[i])) i++
            out[k++] = num(s, a, i)
        }
        return k
    }

    private fun sep(c: Char) = c <= ' ' || c == ','

    /** El número de s[a, b): «-123.456» rápido (exacto como el de Java); lo raro (exponentes, muchas cifras) con el de Java. */
    fun num(s: CharSequence, a: Int, b: Int): Double {
        var i = a
        var neg = false
        if (i < b && (s[i] == '-' || s[i] == '+')) { neg = s[i] == '-'; i++ }
        var m = 0L; var frac = 0; var dot = false; var digits = 0
        while (i < b) {
            val c = s[i]
            if (c in '0'..'9') {
                m = m * 10 + (c - '0'); digits++
                if (dot) frac++
                if (m >= EXACT || frac > 22) return slow(s, a, b)
            } else if (c == '.' && !dot) dot = true
            else return slow(s, a, b)
            i++
        }
        if (digits == 0) return Double.NaN
        val v = if (frac == 0) m.toDouble() else m.toDouble() / POW[frac]
        return if (neg) -v else v
    }

    private fun slow(s: CharSequence, a: Int, b: Int): Double {
        val t = s.subSequence(a, b).toString()
        // Sin los números de Java que no son de un archivo («0x1p3», «1d», «NaN»); sí «1.5E3» e «INF».
        if (t.any { it.isLetter() && it != 'e' && it != 'E' }) {
            return when (t.uppercase()) { "INF", "+INF", "INFINITY", "+INFINITY" -> Double.POSITIVE_INFINITY; "-INF", "-INFINITY" -> Double.NEGATIVE_INFINITY; else -> Double.NaN }
        }
        return t.toDoubleOrNull() ?: Double.NaN
    }
}
