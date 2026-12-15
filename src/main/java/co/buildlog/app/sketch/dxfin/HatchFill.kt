package co.buildlog.app.sketch.dxfin

import kotlin.math.*

/**
 * Una línea del patrón de un sombreado (0.24.0), ya con la escala y el giro del sombreado (como vienen en el DXF y el DWG):
 * [angle] en grados, por el punto ([bx], [by]); las paralelas se repiten cada ([ox], [oy]); [dashes] como [LineType.dashes]
 * (vacío = continua).
 */
internal class PatLine(val angle: Double, val bx: Double, val by: Double, val ox: Double, val oy: Double, val dashes: DoubleArray)

/**
 * Las líneas del patrón de un sombreado dentro de sus bordes (0.24.0).
 *
 * Cada línea del patrón es una familia de paralelas: la k-ésima pasa por el punto base más k veces el desplazamiento. La parte
 * del desplazamiento que cruza la línea es la separación entre paralelas; la que va a lo largo corre los trazos de una a la otra.
 * Cada paralela se corta con todos los bordes a la vez (par-impar: lo que queda dentro de un borde que está dentro de otro es una
 * isla y queda vacío) y en cada tramo de adentro van los trazos del patrón, medidos desde el punto base de esa paralela.
 */
internal object HatchFill {
    /** Tope de cruces entre paralelas y bordes (lo que se guarda en memoria), sea cual sea el tope de tramos. */
    private const val MAX_CROSSINGS = 1 shl 22
    /** Trazos de una línea de patrón (más es un archivo dañado). */
    private const val MAX_DASHES = 1024

    /**
     * Las líneas de [pattern] dentro de los bordes [loops] (x, y… de cada uno, cerrados o no; par-impar: un borde dentro de otro es
     * una isla), entregadas tramo por tramo a [out] (x0, y0, x1, y1). Devuelve cuántos tramos salieron, o −1 si pasarían de [max]
     * (entonces no entrega nada) o si no se puede.
     *
     * Un borde abierto se cierra solo. Un vértice que cae justo sobre una paralela cuenta una sola vez. Un trazo de largo 0 es un
     * punto: sale como un tramo muy corto (1 % de lo más corto entre el patrón y la separación). No se puede: sin patrón o sin
     * bordes, números que no son números, separación 0 (desplazamiento a lo largo de la línea) o tantos cruces que no caben.
     */
    fun lines(loops: List<DoubleArray>, pattern: List<PatLine>, max: Int, out: (Double, Double, Double, Double) -> Unit): Int {
        if (pattern.isEmpty() || max < 0) return -1
        var any = false
        for (lp in loops) {
            for (v in lp) if (!v.isFinite()) return -1
            if (lp.size >= 4) any = true
        }
        if (!any) return -1
        val pats = ArrayList<Fam>(pattern.size)
        for (pl in pattern) pats += Fam.of(pl) ?: return -1

        // 1) Cuántos cruces hay (sin guardar nada): para no reservar más de lo que cabe.
        val cap = minOf(8L * max + 64, MAX_CROSSINGS.toLong())
        var crossings = 0L
        val counts = LongArray(pats.size)
        for ((i, f) in pats.withIndex()) {
            var n = 0.0
            var lo = Double.POSITIVE_INFINITY; var hi = Double.NEGATIVE_INFINITY
            edges(loops) { x0, y0, x1, y1 ->
                val u0 = f.u(x0, y0); val u1 = f.u(x1, y1)
                lo = min(lo, min(u0, u1)); hi = max(hi, max(u0, u1))
                n += ceil(max(u0, u1)) - ceil(min(u0, u1))
            }
            // Paralelas tan juntas que sus números no caben con precisión.
            if (!(abs(lo) < 1e15 && abs(hi) < 1e15 && hi - lo < (1L shl 40))) return -1
            f.kmin = ceil(lo).toLong()
            counts[i] = n.toLong()
            crossings += counts[i]
            if (crossings > cap) return -1
        }

        // 2) Los tramos de adentro de cada paralela: [familia, k, t0, t1] (t: a lo largo de la paralela, desde su punto base).
        val spans = DArr()
        for ((i, f) in pats.withIndex()) {
            val n = counts[i].toInt()
            if (n == 0) continue
            val keys = LongArray(n); val ts = DoubleArray(n)
            var c = 0
            edges(loops) { x0, y0, x1, y1 ->
                val u0 = f.u(x0, y0); val u1 = f.u(x1, y1)
                if (u0 == u1) return@edges
                // Las paralelas k con min(u) ≤ k < max(u): así un vértice sobre una paralela cuenta una sola vez.
                var k = ceil(min(u0, u1)).toLong()
                val kEnd = ceil(max(u0, u1)).toLong()
                while (k < kEnd && c < n) {
                    val l = (k - u0) / (u1 - u0)
                    val px = x0 + l * (x1 - x0); val py = y0 + l * (y1 - y0)
                    keys[c] = ((k - f.kmin) shl 22) or c.toLong()
                    ts[c] = f.t(px, py, k)
                    c++; k++
                }
            }
            keys.sort(0, c)
            val g = DoubleArray(c)
            var a = 0
            while (a < c) {
                val line = keys[a] ushr 22
                var b = a; var gn = 0
                while (b < c && keys[b] ushr 22 == line) { g[gn++] = ts[(keys[b] and 0x3FFFFF).toInt()]; b++ }
                g.sort(0, gn)
                var j = 0
                while (j + 1 < gn) {
                    val t0 = g[j]; val t1 = g[j + 1]
                    if (t1 - t0 > 1e-9 * maxOf(1.0, abs(t0), abs(t1))) { spans.add(i.toDouble()); spans.add((line + f.kmin).toDouble()); spans.add(t0); spans.add(t1) }
                    j += 2
                }
                a = b
            }
        }

        // 3) Contar los tramos de los trazos y, si caben, entregarlos.
        var total = 0L
        for (s in 0 until spans.n / 4) {
            val f = pats[spans.a[4 * s].toInt()]
            total += f.pieces(spans.a[4 * s + 1], spans.a[4 * s + 2], spans.a[4 * s + 3], max - total, null)
            if (total > max) return -1
        }
        for (s in 0 until spans.n / 4) {
            val f = pats[spans.a[4 * s].toInt()]
            f.pieces(spans.a[4 * s + 1], spans.a[4 * s + 2], spans.a[4 * s + 3], Long.MAX_VALUE / 4, out)
        }
        return total.toInt()
    }

    /** Cada lado de cada borde (con el que lo cierra), de dos puntos o más. */
    private inline fun edges(loops: List<DoubleArray>, f: (Double, Double, Double, Double) -> Unit) {
        for (lp in loops) {
            val n = lp.size / 2
            if (n < 2) continue
            for (i in 0 until n) {
                val j = if (i + 1 < n) i + 1 else 0
                f(lp[2 * i], lp[2 * i + 1], lp[2 * j], lp[2 * j + 1])
            }
        }
    }

    /** Una familia de paralelas: dirección ([dx], [dy]), normal ([nx], [ny]), separación [h], corrimiento [along], y sus trazos. */
    private class Fam(val pl: PatLine, val dx: Double, val dy: Double, val h: Double, val along: Double) {
        val nx = -dy; val ny = dx
        var kmin = 0L
        val dashes = pl.dashes
        /**
         * Largo del patrón; 0 = continua: el patrón mide 0 (solo puntos sin nada entre ellos) o solo tiene trazos, sin huecos ni
         * puntos. Con puntos y trazos (aunque no haya huecos) se dibuja cada cosa donde va (revisión 0.24.0).
         */
        val period: Double
        /** Dónde empieza cada trazo dentro del patrón. */
        val pre = DoubleArray(dashes.size)
        /** Trazos y puntos (lo que dibuja) por patrón. */
        val draws = dashes.count { it >= 0 }
        val dot: Double

        init {
            var s = 0.0
            for (i in dashes.indices) { pre[i] = s; s += abs(dashes[i]) }
            period = if (s > 0 && dashes.any { it <= 0 }) s else 0.0
            dot = 0.01 * (if (period > 0) min(period, abs(h)) else abs(h))
        }

        /** En qué paralela cae el punto (k entero = sobre la paralela k). */
        fun u(x: Double, y: Double) = ((x - pl.bx) * nx + (y - pl.by) * ny) / h
        /** Dónde cae el punto a lo largo de la paralela [k], desde su punto base. */
        fun t(x: Double, y: Double, k: Long) = (x - pl.bx) * dx + (y - pl.by) * dy - k * along

        /**
         * Los trazos del tramo [t0]–[t1] de la paralela [k]: cuántos (si pasan de [room] puede devolver de más, sin terminar) y, con
         * [out], los entrega.
         */
        fun pieces(k: Double, t0: Double, t1: Double, room: Long, out: ((Double, Double, Double, Double) -> Unit)?): Long {
            val x0 = pl.bx + k * pl.ox; val y0 = pl.by + k * pl.oy
            fun seg(a: Double, b: Double) { out?.invoke(x0 + a * dx, y0 + a * dy, x0 + b * dx, y0 + b * dy) }
            if (period == 0.0) { seg(t0, t1); return 1 }
            if (draws == 0) return 0
            // Patrones completos que caben en el tramo: si ya pasan del tope, no hace falta recorrerlos.
            val whole = floor((t1 - t0) / period) - 1
            if (whole * draws > room) return room + 1
            if (abs(t0) / period > 1e15 || abs(t1) / period > 1e15) return room + 1
            var n = 0L
            var per = floor(t0 / period)
            while (true) {
                val base = per * period
                if (base >= t1) break
                for (i in dashes.indices) {
                    val s = base + pre[i]
                    if (s >= t1) break
                    val e = dashes[i]
                    if (e > 0) {
                        val a = max(s, t0); val b = min(s + e, t1)
                        if (b > a) { n++; seg(a, b) }
                    } else if (e == 0.0 && s >= t0) {
                        val a = max(t0, s - dot / 2); val b = min(t1, s + dot / 2)
                        if (b > a) { n++; seg(a, b) }
                    }
                    if (n > room) return n
                }
                per += 1
            }
            return n
        }

        companion object {
            /** La familia de [pl], o nulo si sus datos no sirven. */
            fun of(pl: PatLine): Fam? {
                if (!pl.angle.isFinite() || !pl.bx.isFinite() || !pl.by.isFinite() || !pl.ox.isFinite() || !pl.oy.isFinite()) return null
                if (pl.dashes.size > MAX_DASHES || pl.dashes.any { !it.isFinite() }) return null
                val a = Math.toRadians(pl.angle % 360.0)
                val dx = cos(a); val dy = sin(a)
                val h = pl.ox * -dy + pl.oy * dx
                if (!(abs(h) > 1e-12 * max(1.0, hypot(pl.ox, pl.oy)))) return null
                return Fam(pl, dx, dy, h, pl.ox * dx + pl.oy * dy)
            }
        }
    }
}
