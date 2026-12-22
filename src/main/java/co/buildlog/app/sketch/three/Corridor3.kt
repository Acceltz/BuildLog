package co.buildlog.app.sketch.three

import co.buildlog.app.sketch.landxml.LxSectionSurf
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * El corredor (0.26.0): el LandXML no lo trae como sólido, así que se arma su «piel» uniendo cada sección de diseño con la siguiente.
 * Aquí se decide qué punto de una va con cuál de la otra; [LandScene] pone los triángulos. Sin Android; `Corridor3Test`.
 */
object Corridor3 {
    /** Dos secciones a más de esto (m) nunca se unen: entre ellas no se sabe qué hay. */
    const val MAX_GAP = 100.0

    /** Los puntos de una sección listos para unir: solo los de verdad y de izquierda a derecha ([off] positivo a la derecha). [cut]: entre el punto y el anterior no hay corredor. */
    class Row(val off: DoubleArray, val z: DoubleArray, val cut: BooleanArray = BooleanArray(off.size)) {
        val n get() = off.size
        private val lo = off.minOrNull() ?: 0.0; private val hi = off.maxOrNull() ?: 0.0
        /** Dónde va el punto a lo ancho: −1 el borde izquierdo, 0 el eje, 1 el borde derecho. */
        val key = DoubleArray(off.size) { val o = off[it]; if (o < 0 && lo < 0) o / -lo else if (o > 0 && hi > 0) o / hi else 0.0 }
    }

    /** Nula si no quedan dos puntos. Los puntos con el mismo desplazamiento (un bordillo a plomo) conservan su orden. */
    fun row(s: LxSectionSurf): Row? {
        val idx = (0 until min(s.off.size, s.z.size)).filter { s.off[it].isFinite() && s.z[it].isFinite() }
        if (idx.size < 2) return null
        val o = if (s.off[idx.first()] > s.off[idx.last()]) idx.reversed() else idx
        return Row(DoubleArray(o.size) { s.off[o[it]] }, DoubleArray(o.size) { s.z[o[it]] },
            BooleanArray(o.size) { it > 0 && abs(o[it] - o[it - 1]) > 1 })
    }

    /**
     * Las parejas de puntos (uno de [a] y uno de [b], de a dos números) de un borde al otro. Con la misma cantidad de puntos en sitios
     * parecidos (la misma sección típica), cada uno con el suyo; si no, se avanza por el que vaya más atrás a lo ancho.
     */
    fun pairs(a: Row, b: Row): IntArray {
        if (a.n == b.n && a.key.indices.all { abs(a.key[it] - b.key[it]) <= 0.2 }) return IntArray(2 * a.n) { it / 2 }
        val out = IntArray(2 * (a.n + b.n)); var n = 0; var i = 0; var j = 0
        out[n++] = 0; out[n++] = 0
        while (i < a.n - 1 || j < b.n - 1) {
            if (j == b.n - 1 || i < a.n - 1 && a.key[i + 1] < b.key[j + 1] - 1e-9) i++
            else if (i == a.n - 1 || b.key[j + 1] < a.key[i + 1] - 1e-9) j++
            else { i++; j++ }
            out[n++] = i; out[n++] = j
        }
        return out.copyOf(n)
    }

    /** La separación más grande con la que se unen secciones que van en las abscisas [sta] (en orden): poco más de dos veces la normal. */
    fun gap(sta: List<Double>): Double {
        val d = sta.zipWithNext { x, y -> y - x }.filter { it > 1e-6 }.sorted()
        if (d.isEmpty()) return MAX_GAP
        return min(MAX_GAP, max(25.0, 2.2 * d[d.size / 2]))
    }
}
