package co.buildlog.app.sketch

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * Textos del dibujo sin montarse unos sobre otros (etapa 3: en el plano se montaban abscisas vecinas, «Calzada 1» con una
 * abscisa y «Z-2» con el final del eje). La regla, sencilla y en este orden:
 * 1. Lo que no se mueve ([PText] sin [PText.alt] ni [PText.drop]: textos escritos a mano, cotas, el comienzo y el final de un
 *    eje, el nombre de un rectángulo) queda donde está, aunque toque a otro.
 * 2. El nombre de un elemento va en el primero de sus sitios ([PText.at] y luego [PText.alt]) que no toque ningún texto; si no
 *    hay, en el primero que solo toque abscisas intermedias (esas no se escriben); si tampoco, donde estaba.
 * 3. Una abscisa intermedia ([PText.drop]) que toca un texto ya puesto no se escribe; su raya sí queda.
 * Sin choques, el dibujo sale igual que antes (mismo orden y mismos textos: el DXF no cambia).
 */
object Labels {
    /** Margen alrededor de cada texto, en altos de letra: dos textos a menos de 0,3 altos se tocan. */
    private const val GAP = 0.15

    fun fit(prims: List<Prim>): List<Prim> {
        val r = fitEach(prims)
        return if (r === prims) prims else r.filterNotNull()
    }

    /** Como [fit], uno por cada uno de [prims] y en su orden: el mismo, el que pasa a otro sitio, o nulo si no se escribe. */
    fun fitEach(prims: List<Prim>): List<Prim?> {
        val texts = prims.filterIsInstance<PText>()
        if (texts.size < 2) return prims
        val sizes = texts.map { max(Shapes.textW(it.s, it.h), it.h) }.sorted()
        val cell = (sizes[sizes.size / 2] * 2).takeIf { it.isFinite() && it > 1e-6 } ?: return prims
        val hard = Grid(cell)
        val soft = Grid(cell)
        // Lo que cambia: el texto que pasa a otro sitio, o nulo si no se escribe.
        val out = java.util.IdentityHashMap<PText, PText?>()
        for (t in texts) when {
            t.drop -> soft.add(corners(t))
            t.alt.isEmpty() -> hard.add(corners(t))
        }
        for (t in texts) if (!t.drop && t.alt.isNotEmpty()) {
            val opts = listOf(t) + t.alt
            val cs = opts.map { corners(it) }
            val i = cs.indexOfFirst { !hard.hits(it) && !soft.hits(it) }.takeIf { it >= 0 }
                ?: cs.indexOfFirst { !hard.hits(it) }.takeIf { it >= 0 } ?: 0
            hard.add(cs[i])
            if (i > 0) out[t] = opts[i]
        }
        for (t in texts) if (t.drop) {
            val c = corners(t)
            if (hard.hits(c)) out[t] = null else hard.add(c)
        }
        if (out.isEmpty()) return prims
        return prims.map { p -> if (p is PText && out.containsKey(p)) out[p] else p }
    }

    /** Las cuatro esquinas del texto (girado, con su margen), en metros; en orden, de un lado al siguiente. */
    fun corners(t: PText): Array<P> {
        val w = Shapes.textW(t.s, t.h)
        val m = t.h * GAP
        val r = Math.toRadians(t.rot)
        val d = P(cos(r), sin(r)); val u = P(-sin(r), cos(r))
        val x0: Double; val x1: Double; val y0: Double; val y1: Double
        if (t.center) { x0 = -w / 2 - m; x1 = w / 2 + m; y0 = -t.h / 2 - m; y1 = t.h / 2 + m }
        else { x0 = -m; x1 = w + m; y0 = -m; y1 = t.h + m }
        fun q(x: Double, y: Double) = t.at + d * x + u * y
        return arrayOf(q(x0, y0), q(x1, y0), q(x1, y1), q(x0, y1))
    }

    /** Si dos rectángulos (girados) se tocan: no hay una dirección de sus lados en la que queden separados. */
    fun overlap(a: Array<P>, b: Array<P>): Boolean {
        for (q in arrayOf(a, b)) for (i in 0..1) {
            val e = q[i + 1] - q[i]
            val n = P(-e.y, e.x)
            var amin = Double.MAX_VALUE; var amax = -Double.MAX_VALUE
            for (p in a) { val v = p.x * n.x + p.y * n.y; if (v < amin) amin = v; if (v > amax) amax = v }
            var bmin = Double.MAX_VALUE; var bmax = -Double.MAX_VALUE
            for (p in b) { val v = p.x * n.x + p.y * n.y; if (v < bmin) bmin = v; if (v > bmax) bmax = v }
            if (amax < bmin || bmax < amin) return false
        }
        return true
    }

    /** Cuadrícula para no comparar cada texto con todos (esquemas de miles de elementos). */
    private class Grid(private val cell: Double) {
        private val cells = HashMap<Long, MutableList<Array<P>>>()
        /** Los que ocupan demasiadas casillas: se comparan siempre. */
        private val big = ArrayList<Array<P>>()

        private inline fun each(c: Array<P>, f: (Long) -> Unit): Boolean {
            val x0 = floor(c.minOf { it.x } / cell); val x1 = floor(c.maxOf { it.x } / cell)
            val y0 = floor(c.minOf { it.y } / cell); val y1 = floor(c.maxOf { it.y } / cell)
            if (!(x0.isFinite() && y0.isFinite() && x1.isFinite() && y1.isFinite()) || (x1 - x0 + 1) * (y1 - y0 + 1) > 64) return false
            for (x in x0.toLong()..x1.toLong()) for (y in y0.toLong()..y1.toLong()) f((x shl 32) xor (y and 0xffffffffL))
            return true
        }

        fun add(c: Array<P>) { if (!each(c) { k -> cells.getOrPut(k) { ArrayList(2) }.add(c) }) big.add(c) }

        fun hits(c: Array<P>): Boolean {
            if (big.any { overlap(it, c) }) return true
            var hit = false
            val small = each(c) { k -> if (!hit) cells[k]?.let { l -> if (l.any { overlap(it, c) }) hit = true } }
            if (!small) return cells.values.any { l -> l.any { overlap(it, c) } }
            return hit
        }
    }
}
