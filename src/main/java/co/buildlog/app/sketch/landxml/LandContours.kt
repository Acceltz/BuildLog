package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.dxfin.DArr
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.coroutines.cancellation.CancellationException

/** Cada cuántos triángulos se mira si el usuario tocó «Cancelar» (una potencia de 2). */
internal const val CHECK_EVERY = 1 shl 16

/** Corta con [CancellationException] si [cancelled] da verdadero (el usuario tocó «Cancelar»). */
internal fun stopIf(cancelled: () -> Boolean) { if (cancelled()) throw CancellationException("Lectura cancelada") }

/*
 * Curvas de nivel y colores por cota de una superficie TIN de un LandXML (0.25.0), calculados en el teléfono. Todo en arreglos de
 * números (ni un objeto por triángulo ni por tramo): una superficie de 400.000 triángulos cabe en un teléfono de gama baja.
 */

/**
 * Una superficie lista para sacarle curvas: solo los triángulos sanos (índices dentro, tres vértices distintos con coordenadas
 * de verdad) y, con [twins], de cada lado de cada triángulo el lado del triángulo vecino que lo comparte ([twin]); sin él (los
 * colores no lo necesitan) ocupa mucho menos. Nula si no queda ningún triángulo sano.
 *
 * Memoria (revisión de la tarea 3): con [twins], 20 bytes por triángulo que quedan y 12 más mientras se arma, más 5 por
 * vértice; sin él, 4 por triángulo y 1 por vértice. Quien la arma compara antes el número de triángulos con su tope.
 */
internal class LandTin private constructor(
    internal val xyz: DoubleArray,
    internal val tri: IntArray,
    /** Los triángulos sanos (su número en [tri]). */
    val ok: IntArray,
    val zmin: Double, val zmax: Double,
    val xmin: Double, val ymin: Double, val xmax: Double, val ymax: Double,
    twins: Boolean,
    private val cancelled: () -> Boolean = { false },
) {
    /** Lado `3·t + j` (del vértice j al j+1 del triángulo t) → el mismo lado en el triángulo vecino, o −1 si es borde. */
    private val twin = if (twins) IntArray(tri.size / 3 * 3) { -1 } else IntArray(0)
    /** Marca de la cota en curso por triángulo (así no se borra el arreglo en cada cota). */
    private val mark = if (twins) IntArray(tri.size / 3) else IntArray(0)
    private var stamp = 0

    val triangles get() = ok.size
    /** Tiene el mapa de lados compartidos (sirve para las curvas). */
    val hasTwins = twins

    init { if (twins) buildTwins() }

    private fun z(v: Int) = xyz[3 * v + 2]

    /** El vértice mayor del lado [e] (`3·t + j`). */
    private fun hi(e: Int): Int { val t = e / 3; val j = e - 3 * t; return max(tri[e], tri[3 * t + (j + 1) % 3]) }

    /**
     * Los vecinos por lado compartido, sin un mapa de objetos: los lados se agrupan por su vértice menor (como un índice de
     * libro), y en cada grupo se ordenan por el vértice mayor; dos seguidos iguales son el mismo lado. Un lado de tres o más
     * triángulos (malla rota) junta solo los dos primeros. Los grupos chicos se ordenan en su sitio; uno grande (un vértice
     * con miles de triángulos, malla armada) con un arreglo aparte del tamaño del grupo.
     */
    private fun buildTwins() {
        val np = xyz.size / 3
        // off[v] = dónde empieza el grupo del vértice v; después de llenar, dónde termina (el comienzo del siguiente).
        val off = IntArray(np + 1)
        for (t in ok) for (j in 0 until 3) {
            val a = tri[3 * t + j]; val b = tri[3 * t + (j + 1) % 3]
            off[min(a, b) + 1]++
        }
        for (v in 0 until np) off[v + 1] += off[v]
        stopIf(cancelled)
        val buf = IntArray(ok.size * 3)
        for (t in ok) for (j in 0 until 3) {
            val a = tri[3 * t + j]; val b = tri[3 * t + (j + 1) % 3]
            buf[off[min(a, b)]++] = 3 * t + j
        }
        stopIf(cancelled)
        var s = 0
        for (v in 0 until np) {
            if (v and (CHECK_EVERY - 1) == 0) stopIf(cancelled)
            val e = off[v]
            if (e - s >= 2) {
                if (e - s <= 16) {
                    for (k in s + 1 until e) {
                        val x = buf[k]; val h = hi(x)
                        var q = k - 1
                        while (q >= s && hi(buf[q]) > h) { buf[q + 1] = buf[q]; q-- }
                        buf[q + 1] = x
                    }
                } else {
                    val tmp = LongArray(e - s) { (hi(buf[s + it]).toLong() shl 32) or buf[s + it].toLong() }
                    tmp.sort()
                    for (k in tmp.indices) buf[s + k] = (tmp[k] and 0xFFFFFFFFL).toInt()
                }
                var k = s
                while (k + 1 < e) {
                    val h = hi(buf[k])
                    if (h == hi(buf[k + 1])) {
                        val e1 = buf[k]; val e2 = buf[k + 1]
                        twin[e1] = e2; twin[e2] = e1
                        // Los demás triángulos del mismo lado (malla rota) quedan como borde.
                        k += 2
                        while (k < e && hi(buf[k]) == h) k++
                    } else k++
                }
            }
            s = e
        }
    }

    /**
     * Las curvas de la cota [level]: a [out] cada polilínea (x, y, x, y… en [buf]; la cerrada repite el primer punto), ya unida
     * por los lados compartidos y simplificada a [tol] m. Si [out] devuelve falso, se deja de buscar (no cupo más).
     *
     * Un vértice justo en la cota cuenta como si estuviera un poquito arriba (corrimiento mínimo): así cada triángulo tiene cero o
     * dos lados cortados, y una curva que pasa por un vértice no sale dos veces.
     */
    fun contours(level: Double, tol: Double, buf: DArr, cancelled: () -> Boolean = { false }, out: (DArr) -> Boolean) {
        check(hasTwins) { "Sin el mapa de lados no hay curvas" }
        stamp++
        // Primero las abiertas, desde un lado de borde (así salen enteras de punta a punta); luego las cerradas.
        for (pass in 0 until 2) for (q in ok.indices) {
            if (q and (CHECK_EVERY - 1) == 0) stopIf(cancelled)
            val t = ok[q]
            if (mark[t] == stamp) continue
            val c = cut(t, level)
            if (c == 0) continue
            var jin = -1
            for (j in 0 until 3) if (c and (1 shl j) != 0) {
                if (pass == 1 || twin[3 * t + j] < 0) { jin = j; break }
            }
            if (jin < 0) continue
            trace(t, jin, level, buf)
            if (!finish(buf, tol)) continue
            if (!out(buf)) return
        }
    }

    /** Qué lados de [t] corta la cota (un bit por lado; 0 o dos bits). */
    private fun cut(t: Int, level: Double): Int {
        val a0 = z(tri[3 * t]) >= level; val a1 = z(tri[3 * t + 1]) >= level; val a2 = z(tri[3 * t + 2]) >= level
        return (if (a0 != a1) 1 else 0) or (if (a1 != a2) 2 else 0) or (if (a2 != a0) 4 else 0)
    }

    private fun trace(t0: Int, j0: Int, level: Double, buf: DArr) {
        buf.clear()
        var t = t0; var jin = j0
        point(t, jin, level, buf)
        while (true) {
            mark[t] = stamp
            val c = cut(t, level) and (1 shl jin).inv()
            val jout = if (c and 1 != 0) 0 else if (c and 2 != 0) 1 else 2
            point(t, jout, level, buf)
            val e = twin[3 * t + jout]
            if (e < 0) break
            val t2 = e / 3
            if (mark[t2] == stamp) break
            t = t2; jin = e % 3
        }
    }

    /** El punto de la cota en el lado [j] de [t]: siempre contado desde el vértice menor, así sale idéntico desde los dos lados. */
    private fun point(t: Int, j: Int, level: Double, buf: DArr) {
        val a = tri[3 * t + j]; val b = tri[3 * t + (j + 1) % 3]
        val lo = min(a, b); val hi = max(a, b)
        val zl = z(lo); val f = (level - zl) / (z(hi) - zl)
        buf.add(xyz[3 * lo] + f * (xyz[3 * hi] - xyz[3 * lo]))
        buf.add(xyz[3 * lo + 1] + f * (xyz[3 * hi + 1] - xyz[3 * lo + 1]))
    }

    private var keep = BooleanArray(256)
    private var stack = IntArray(256)

    /**
     * Sin puntos repetidos seguidos (a menos de una micra: la curva que pasa por un vértice lo toca desde dos lados) y simplificada
     * (Douglas-Peucker a [tol]); la cerrada sigue terminando justo donde empieza. Falso si no queda una línea: menos de dos puntos,
     * o todo dentro de [tol] (la cota que solo toca una cima).
     */
    private fun finish(buf: DArr, tol: Double): Boolean {
        val a = buf.a
        val m = buf.n / 2
        if (m < 2) return false
        val closed = a[0] == a[2 * m - 2] && a[1] == a[2 * m - 1]
        val x0 = a[0]; val y0 = a[1]
        var n = 0; var reach = 0.0
        for (k in 0 until m) {
            val x = a[2 * k]; val y = a[2 * k + 1]
            if (n > 0 && abs(x - a[2 * n - 2]) <= 1e-6 && abs(y - a[2 * n - 1]) <= 1e-6) continue
            a[2 * n] = x; a[2 * n + 1] = y; n++
            reach = max(reach, max(abs(x - x0), abs(y - y0)))
        }
        if (n < 2 || reach <= max(tol, 1e-6) || (closed && n < 3)) return false
        if (closed) { a[2 * n - 2] = x0; a[2 * n - 1] = y0 }
        buf.n = 2 * n
        if (n > 2 && tol > 0) simplify(buf, n, tol)
        return buf.n >= 4
    }

    private fun simplify(buf: DArr, n: Int, tol: Double) {
        if (keep.size < n) keep = BooleanArray(max(n, keep.size * 2))
        java.util.Arrays.fill(keep, 0, n, false)
        keep[0] = true; keep[n - 1] = true
        val a = buf.a
        var sp = 0
        fun push(i: Int, j: Int) {
            if (sp + 2 > stack.size) stack = stack.copyOf(stack.size * 2)
            stack[sp++] = i; stack[sp++] = j
        }
        push(0, n - 1)
        val t2 = tol * tol
        while (sp > 0) {
            val j = stack[--sp]; val i = stack[--sp]
            if (j - i < 2) continue
            val x0 = a[2 * i]; val y0 = a[2 * i + 1]
            val dx = a[2 * j] - x0; val dy = a[2 * j + 1] - y0
            val l2 = dx * dx + dy * dy
            var far = -1.0; var at = -1
            for (k in i + 1 until j) {
                val px = a[2 * k] - x0; val py = a[2 * k + 1] - y0
                val d2 = if (l2 <= 0) px * px + py * py else {
                    val c = px * dy - py * dx
                    c * c / l2
                }
                if (d2 > far) { far = d2; at = k }
            }
            if (far > t2) { keep[at] = true; push(i, at); push(at, j) }
        }
        var m = 0
        for (k in 0 until n) if (keep[k]) { a[2 * m] = a[2 * k]; a[2 * m + 1] = a[2 * k + 1]; m++ }
        buf.n = 2 * m
    }

    /**
     * Una rejilla de [nx] × [ny] celdas de [cell] m desde ([xmin], [ymin]): de cada celda cuyo centro cae en un triángulo, la cota
     * en ese centro (NaN las demás). A lo sumo [maxVisits] revisiones de celdas (una malla armada con triángulos enormes montados
     * no congela: lo demás queda sin color).
     */
    fun grid(cell: Double, nx: Int, ny: Int, maxVisits: Long = 40_000_000L, cancelled: () -> Boolean = { false }): FloatArray {
        val g = FloatArray(nx * ny) { Float.NaN }
        var visits = 0L
        for (q in ok.indices) {
            if (q and (CHECK_EVERY - 1) == 0) stopIf(cancelled)
            val t = ok[q]
            val a = tri[3 * t]; val b = tri[3 * t + 1]; val c = tri[3 * t + 2]
            val x0 = xyz[3 * a]; val y0 = xyz[3 * a + 1]; val x1 = xyz[3 * b]; val y1 = xyz[3 * b + 1]; val x2 = xyz[3 * c]; val y2 = xyz[3 * c + 1]
            val d = (y1 - y2) * (x0 - x2) + (x2 - x1) * (y0 - y2)
            if (d == 0.0 || !d.isFinite()) continue
            // Las celdas cuyo centro cae en el rectángulo del triángulo.
            val i0 = max(0, ceil((min(x0, min(x1, x2)) - xmin) / cell - 0.5).toInt())
            val i1 = min(nx - 1, floor((max(x0, max(x1, x2)) - xmin) / cell - 0.5).toInt())
            val k0 = max(0, ceil((min(y0, min(y1, y2)) - ymin) / cell - 0.5).toInt())
            val k1 = min(ny - 1, floor((max(y0, max(y1, y2)) - ymin) / cell - 0.5).toInt())
            if (i1 < i0 || k1 < k0) continue
            visits += (i1 - i0 + 1).toLong() * (k1 - k0 + 1)
            if (visits > maxVisits) break
            val za = z(a); val zb = z(b); val zc = z(c)
            for (k in k0..k1) {
                val py = ymin + (k + 0.5) * cell
                for (i in i0..i1) {
                    val px = xmin + (i + 0.5) * cell
                    val l0 = ((y1 - y2) * (px - x2) + (x2 - x1) * (py - y2)) / d
                    val l1 = ((y2 - y0) * (px - x2) + (x0 - x2) * (py - y2)) / d
                    val l2 = 1 - l0 - l1
                    if (l0 < -1e-9 || l1 < -1e-9 || l2 < -1e-9) continue
                    g[k * nx + i] = (l0 * za + l1 * zb + l2 * zc).toFloat()
                }
            }
        }
        return g
    }

    companion object {
        /** Coordenadas más grandes que esto (m) son basura de un archivo dañado. */
        const val MAX_XY = 1e9
        /** Cotas más grandes que esto (m) también. */
        const val MAX_Z = 1e6

        /** La superficie [s] lista (con el mapa de lados si [twins]); nula si no tiene ningún triángulo sano. */
        fun of(s: LxSurface, twins: Boolean = true, cancelled: () -> Boolean = { false }): LandTin? {
            val xyz = s.xyz; val tri = s.tri
            val np = xyz.size / 3; val nt = tri.size / 3
            if (np < 3 || nt < 1) return null
            val good = BooleanArray(np) { v ->
                val x = xyz[3 * v]; val y = xyz[3 * v + 1]; val z = xyz[3 * v + 2]
                x.isFinite() && y.isFinite() && z.isFinite() && abs(x) <= MAX_XY && abs(y) <= MAX_XY && abs(z) <= MAX_Z
            }
            var n = 0
            val ok = IntArray(nt)
            var z0 = Double.MAX_VALUE; var z1 = -Double.MAX_VALUE
            var x0 = Double.MAX_VALUE; var y0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var y1 = -Double.MAX_VALUE
            for (t in 0 until nt) {
                if (t and (CHECK_EVERY - 1) == 0) stopIf(cancelled)
                val a = tri[3 * t]; val b = tri[3 * t + 1]; val c = tri[3 * t + 2]
                if (a !in 0 until np || b !in 0 until np || c !in 0 until np || a == b || b == c || a == c) continue
                if (!good[a] || !good[b] || !good[c]) continue
                ok[n++] = t
                for (j in 0 until 3) {
                    val v = tri[3 * t + j]
                    val x = xyz[3 * v]; val y = xyz[3 * v + 1]; val z = xyz[3 * v + 2]
                    if (z < z0) z0 = z; if (z > z1) z1 = z
                    if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
                }
            }
            if (n == 0) return null
            return LandTin(xyz, tri, if (n == nt) ok else ok.copyOf(n), z0, z1, x0, y0, x1, y1, twins, cancelled)
        }
    }
}

/** Las cotas de las curvas de nivel y los colores por cota. */
internal object LandContours {
    /** Los intervalos posibles entre curvas (m). */
    val STEPS = doubleArrayOf(0.1, 0.2, 0.25, 0.5, 1.0, 2.0, 2.5, 5.0, 10.0, 20.0, 25.0, 50.0)
    /** Cuántas curvas se buscan en el rango de la superficie. */
    const val MAX_LEVELS = 60
    /** Cada cuántas curvas una maestra (más gruesa y con su cota). */
    const val MASTER_EVERY = 5L

    /**
     * El intervalo para [zmin] … [zmax]: el más fino de [STEPS] con el que salen a lo sumo [MAX_LEVELS] curvas (de 20 a 60 en
     * casi todos los casos; en una superficie casi plana, las que haya a 0,10 m). Más de 3.000 m de desnivel (un archivo raro):
     * 100, 200, 400… m.
     */
    fun interval(zmin: Double, zmax: Double): Double {
        if (!zmin.isFinite() || !zmax.isFinite() || zmax <= zmin) return STEPS[0]
        for (s in STEPS) if (count(zmin, zmax, s) <= MAX_LEVELS) return s
        var s = STEPS.last()
        while (count(zmin, zmax, s) > MAX_LEVELS) s *= 2
        return s
    }

    /** Cuántas cotas múltiplos de [step] caen entre [zmin] y [zmax]. */
    fun count(zmin: Double, zmax: Double, step: Double): Long = max(0L, floor(zmax / step + 1e-9).toLong() - ceil(zmin / step - 1e-9).toLong() + 1)

    /** Los números k de las cotas k·[step] entre [zmin] y [zmax] (la cota es [level]). */
    fun ks(zmin: Double, zmax: Double, step: Double): LongRange = ceil(zmin / step - 1e-9).toLong()..floor(zmax / step + 1e-9).toLong()

    /** La cota k·[step], sin la basura de la coma flotante (0,1·25.526 = 2.552,6000000000004). */
    fun level(k: Long, step: Double): Double = Math.round(k * step * 1e6) / 1e6

    /** El rótulo de una cota con los decimales del intervalo, sin ceros de más: «2555», «2552,5», «2552,25». */
    fun label(z: Double, step: Double): String {
        val dec = when {
            abs(step - Math.round(step)) < 1e-9 -> 0
            abs(step * 10 - Math.round(step * 10)) < 1e-9 -> 1
            else -> 2
        }
        if (dec == 0) return Math.round(z).toString()
        return co.buildlog.app.sketch.Geom.num(z, dec).trimEnd('0').trimEnd(',')
    }

    /** La rampa de los colores por cota, de la más baja a la más alta: verdes, amarillo, cafés y casi blanco (no blanco: sobre el mapa claro el blanco se pinta oscuro). */
    val RAMP = intArrayOf(0x1B7837, 0x4DAC5B, 0x8FCB6B, 0xC9E38A, 0xF2E49B, 0xE3B36B, 0xC1864A, 0x96643A, 0xB9A99A, 0xEDEDED)

    /** El color de la cota [z] entre [zmin] y [zmax]. */
    fun color(z: Double, zmin: Double, zmax: Double): Int {
        if (!(zmax > zmin)) return RAMP[0]
        val k = ((z - zmin) / (zmax - zmin) * RAMP.size).toInt()
        return RAMP[k.coerceIn(0, RAMP.size - 1)]
    }

    /**
     * El lado de las celdas de la rejilla de colores para que en el rectángulo de [w] × [h] m quepan a lo sumo [max] celdas (y
     * no menos de 0,5 m). Nulo si el rectángulo no tiene área.
     */
    fun cell(w: Double, h: Double, max: Int): Double? {
        if (!(w > 0) || !(h > 0) || max < 1) return null
        var c = maxOf(0.5, sqrt(w * h / max))
        while (cells(w, h, c) > max) c *= 1.05
        return c
    }

    fun cells(w: Double, h: Double, c: Double): Long = ceil(w / c).toLong().coerceAtLeast(1) * ceil(h / c).toLong().coerceAtLeast(1)
}
