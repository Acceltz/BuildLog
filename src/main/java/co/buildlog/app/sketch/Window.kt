package co.buildlog.app.sketch

import kotlin.math.cos
import kotlin.math.sin

/**
 * Escoger con una ventana (0.19.0, pedido del usuario: «seleccionar un área y seleccionar los elementos», para escalar todo con una
 * cota como referencia). Como en AutoCAD: arrastrando de izquierda a derecha, lo que queda entero adentro («ventana»); de derecha a
 * izquierda, también lo que la toca («captura»). La ventana es un rectángulo de la pantalla: con la vista girada o inclinada, en
 * el dibujo es un cuadrilátero ([q], en el sistema del esquema).
 */
object Window {
    /** Las líneas de [prims] como listas de puntos: las polilíneas, el contorno de los círculos (24 lados) y dónde va cada texto. */
    fun outline(prims: List<Prim>): List<List<P>> = prims.map { p ->
        when (p) {
            is PLine -> if (p.closed && p.pts.size > 2) p.pts + p.pts.first() else p.pts
            is PCircle -> List(25) { k -> val a = 2 * Math.PI * k / 24; P(p.c.x + p.r * cos(a), p.c.y + p.r * sin(a)) }
            is PText -> listOf(p.at)
        }
    }

    /** Si las líneas [parts] quedan enteras dentro de [q] o, con [crossing], si alguna la toca. */
    fun inside(parts: List<List<P>>, q: List<P>, crossing: Boolean): Boolean {
        val pts = parts.flatten()
        if (pts.isEmpty()) return false
        if (!crossing) return pts.all { Geom.inside(it, q) }
        if (pts.any { Geom.inside(it, q) }) return true
        val edges = q.indices.map { q[it] to q[(it + 1) % q.size] }
        // La ventana entera dentro de un círculo o cruzada por una línea sin vértices adentro.
        for (l in parts) for (k in 1 until l.size) for ((a, b) in edges) if (cross(l[k - 1], l[k], a, b)) return true
        return false
    }

    /** Los elementos de [els] que escoge la ventana [q]; [prims] da el dibujo de cada uno. */
    fun pick(els: List<El>, q: List<P>, crossing: Boolean, prims: (El) -> List<Prim>): List<Long> =
        els.filter { inside(outline(prims(it)), q, crossing) }.map { it.id }

    /** Si los tramos a-b y c-d se cruzan (o se tocan). */
    fun cross(a: P, b: P, c: P, d: P): Boolean {
        fun side(p: P, q: P, r: P) = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
        val d1 = side(c, d, a); val d2 = side(c, d, b); val d3 = side(a, b, c); val d4 = side(a, b, d)
        if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) return true
        fun on(p: P, q: P, r: P) = minOf(p.x, q.x) <= r.x && r.x <= maxOf(p.x, q.x) && minOf(p.y, q.y) <= r.y && r.y <= maxOf(p.y, q.y)
        return (d1 == 0.0 && on(c, d, a)) || (d2 == 0.0 && on(c, d, b)) || (d3 == 0.0 && on(a, b, c)) || (d4 == 0.0 && on(a, b, d))
    }
}
