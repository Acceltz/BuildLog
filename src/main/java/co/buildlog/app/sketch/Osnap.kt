package co.buildlog.app.sketch

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Los imanes a objetos de AutoCAD que sirven en obra (0.19.0, pedido del usuario: «agrega todas las opciones de precisión que tiene
 * AutoCAD, como punto más cercano; revisa cuáles son útiles»). Quedaron por fuera Extensión, Paralelo, Inserción aparente y
 * Intersección ficticia: piden pasar el dedo por encima un rato y con el dedo no se ven (decisión en 08-decisiones).
 */
enum class Snap(val key: String, val label: String, val help: String) {
    END("ext", "Extremo", "Las puntas y esquinas"),
    MID("med", "Punto medio", "La mitad de cada tramo"),
    CENTER("cen", "Centro", "De círculos, arcos y zapatas"),
    INT("int", "Intersección", "Donde se cruzan dos líneas"),
    PERP("per", "Perpendicular", "Desde el punto anterior, a 90°"),
    TAN("tan", "Tangente", "Desde el punto anterior a un círculo"),
    QUAD("cua", "Cuadrante", "Norte, sur, este y oeste de un círculo"),
    NODE("nod", "Punto e inserción", "Puntos, textos y bloques"),
    NEAR("cer", "Cercano", "El punto de la línea más cerca del dedo");

    companion object {
        /** Los de fábrica (como AutoCAD: Cercano y Tangente apagados, se pegan a todo). */
        val DEFAULT = setOf(END, MID, CENTER, INT, PERP, QUAD, NODE)
        fun of(keys: Set<String>) = entries.filter { it.key in keys }.toSet()
    }
}

/** Dónde quedó pegado el punto y a qué. */
data class Snapped(val p: P, val mode: Snap)

/**
 * La geometría para los imanes: tramos, círculos (o arcos: [Circ.a0] y [Circ.sweep] en radianes; un círculo entero va con 2π) y
 * puntos de cada tipo. Sale de los elementos del esquema ([of]) y, si se quiere, de las líneas del plano de fondo.
 */
class SnapGeo {
    class Circ(val c: P, val r: Double, val a0: Double = 0.0, val sweep: Double = 2 * Math.PI) {
        val full get() = abs(sweep) >= 2 * Math.PI - 1e-9
        /** Si el ángulo [a] cae en el arco. */
        fun has(a: Double): Boolean {
            if (full) return true
            val tau = 2 * Math.PI
            val d = (((a - a0) % tau) + tau) % tau
            return if (sweep >= 0) d <= sweep + 1e-9 else d >= tau + sweep - 1e-9 || d < 1e-9
        }
    }
    val segs = ArrayList<Pair<P, P>>()
    val circs = ArrayList<Circ>()
    val ends = ArrayList<P>()
    val mids = ArrayList<P>()
    val centers = ArrayList<P>()
    val nodes = ArrayList<P>()

    /** Una polilínea: sus tramos, sus vértices (extremos) y la mitad de cada tramo. */
    fun poly(pts: List<P>, closed: Boolean = false, midpoints: Boolean = true) {
        val q = Geom.clean(pts)
        if (q.isEmpty()) return
        ends += q
        val n = if (closed && q.size > 2) q.size else q.size - 1
        for (i in 0 until n) {
            val a = q[i]; val b = q[(i + 1) % q.size]
            segs += a to b
            if (midpoints) mids += (a + b) * 0.5
        }
    }

    /** Solo los tramos (para el Cercano y los cruces), sin extremos ni mitades: un trazo a mano o los arcos de una nube. */
    fun lines(pts: List<P>, closed: Boolean) {
        for (i in 1 until pts.size) segs += pts[i - 1] to pts[i]
        if (closed && pts.size > 2) segs += pts.last() to pts.first()
    }

    companion object {
        /** La geometría de [els] (sin los de capas apagadas o bloqueadas: eso lo filtra quien llama). */
        fun of(els: List<El>): SnapGeo {
            val g = SnapGeo()
            for (e in els) add(g, e)
            return g
        }

        private fun add(g: SnapGeo, e: El) {
            val pts = e.pts
            if (pts.isEmpty()) return
            when {
                EditOps.boxy(e.kind) -> { g.poly(Geom.rect(pts[0], e.w, e.len, e.rot), closed = true); g.centers += pts[0] }
                e.kind == Kind.CIRCLE -> if (pts.size >= 2) { g.circs += Circ(pts[0], (pts[1] - pts[0]).len()); g.centers += pts[0] }
                e.kind == Kind.ARC -> if (pts.size >= 3) {
                    val c = Draw2.circle(pts[0], pts[1], pts[2])
                    if (c == null) g.poly(listOf(pts[0], pts[2])) else {
                        val (ctr, r) = c
                        fun ang(p: P) = atan2(p.y - ctr.y, p.x - ctr.x)
                        val tau = 2 * Math.PI
                        fun norm(x: Double) = ((x % tau) + tau) % tau
                        val a0 = ang(pts[0])
                        var sw = norm(ang(pts[2]) - a0)
                        if (norm(ang(pts[1]) - a0) > sw) sw -= tau
                        g.circs += Circ(ctr, r, a0, sw)
                        g.centers += ctr
                        g.ends += pts[0]; g.ends += pts[2]
                        val m = a0 + sw / 2
                        g.mids += P(ctr.x + r * cos(m), ctr.y + r * sin(m))
                    }
                }
                e.kind == Kind.FREE -> { g.lines(pts, false); g.ends += listOfNotNull(pts.firstOrNull(), pts.lastOrNull()) }
                e.kind == Kind.CLOUD -> { g.ends += pts; for (s in Shapes.of(e)) if (s is PLine) g.lines(s.pts, s.closed) }
                e.kind == Kind.ROAD || e.kind == Kind.WALK -> {
                    g.poly(pts, e.closed)
                    // Los bordes de la calzada y del andén (lo que se mide en obra).
                    for (s in Shapes.of(e)) if (s is PLine && s.pts.size >= 2 && (s.layer == Layers.CALZADA_BORDE || s.layer == Layers.BERMA || s.layer == Layers.ANDEN)) g.poly(s.pts, s.closed)
                }
                e.kind.multi || e.kind == Kind.LINE || e.kind == Kind.BEAM || e.kind == Kind.AXIS -> g.poly(pts, e.closed)
                // Un bloque propio: su punto base y sus piezas, donde van.
                e.kind == Kind.INSERT -> { g.nodes += pts[0]; for (q in Inserts.placed(e)) add(g, q) }
                else -> g.nodes += pts
            }
        }
    }
}

/** El cálculo de los imanes: el punto más útil cerca de donde va el dedo. */
object Osnap {
    /**
     * El punto de [g] para [w] (a lo sumo a [r] de él) con los imanes [modes]; [base]: el punto anterior (para Perpendicular y
     * Tangente). Como en AutoCAD, Cercano solo si no hay otro; entre los demás, el más cerca del dedo.
     */
    fun find(g: SnapGeo, w: P, r: Double, modes: Set<Snap>, base: P? = null): Snapped? {
        var best: Snapped? = null
        var bd = r
        fun offer(p: P, m: Snap) {
            if (!p.x.isFinite() || !p.y.isFinite()) return
            val d = (p - w).len()
            if (d <= bd) { bd = d; best = Snapped(p, m) }
        }
        if (Snap.END in modes) for (p in g.ends) offer(p, Snap.END)
        if (Snap.MID in modes) for (p in g.mids) offer(p, Snap.MID)
        if (Snap.CENTER in modes) for (p in g.centers) offer(p, Snap.CENTER)
        if (Snap.NODE in modes) for (p in g.nodes) offer(p, Snap.NODE)
        if (Snap.QUAD in modes) for (c in g.circs) for (k in 0 until 4) {
            val a = k * Math.PI / 2
            if (c.has(a)) offer(P(c.c.x + c.r * cos(a), c.c.y + c.r * sin(a)), Snap.QUAD)
        }
        // Solo lo que pasa cerca del dedo cuenta para cruces, perpendiculares y tangentes.
        val near = g.segs.filter { Geom.segDist(w, it.first, it.second) <= r }
        val nearC = g.circs.filter { abs((w - it.c).len() - it.r) <= r }
        if (Snap.INT in modes) {
            val ls = near.take(300)
            for (i in ls.indices) for (j in i + 1 until ls.size) segX(ls[i], ls[j])?.let { offer(it, Snap.INT) }
            for (s in ls) for (c in nearC) for (p in segCirc(s, c)) offer(p, Snap.INT)
            for (i in nearC.indices) for (j in i + 1 until nearC.size) for (p in circCirc(nearC[i], nearC[j])) offer(p, Snap.INT)
        }
        if (base != null && Snap.PERP in modes) {
            for ((a, b) in near) foot(base, a, b)?.let { offer(it, Snap.PERP) }
            for (c in nearC) {
                val d = base - c.c; val l = d.len()
                if (l > 1e-12) for (s in listOf(1.0, -1.0)) {
                    val p = c.c + d * (s * c.r / l)
                    if (c.has(atan2(p.y - c.c.y, p.x - c.c.x))) offer(p, Snap.PERP)
                }
            }
        }
        if (base != null && Snap.TAN in modes) for (c in nearC) for (p in tangents(base, c)) offer(p, Snap.TAN)
        if (best != null) return best
        if (Snap.NEAR in modes) {
            for ((a, b) in near) offer(closest(w, a, b), Snap.NEAR)
            for (c in nearC) {
                val d = w - c.c; val l = d.len()
                if (l > 1e-12) { val p = c.c + d * (c.r / l); if (c.has(atan2(d.y, d.x))) offer(p, Snap.NEAR) }
            }
        }
        return best
    }

    /** El punto del tramo a-b más cerca de [p]. */
    fun closest(p: P, a: P, b: P): P {
        val d = b - a; val l2 = d.dot(d)
        if (l2 < 1e-24) return a
        val t = ((p - a).dot(d) / l2).coerceIn(0.0, 1.0)
        return a + d * t
    }

    /** El pie de la perpendicular desde [p] al tramo a-b, si cae dentro del tramo. */
    fun foot(p: P, a: P, b: P): P? {
        val d = b - a; val l2 = d.dot(d)
        if (l2 < 1e-24) return null
        val t = (p - a).dot(d) / l2
        return if (t in 0.0..1.0) a + d * t else null
    }

    /** Donde se cruzan dos tramos (o nulo). */
    fun segX(s: Pair<P, P>, t: Pair<P, P>): P? {
        val (a, b) = s; val (c, d) = t
        val r = b - a; val q = d - c
        val den = r.x * q.y - r.y * q.x
        if (abs(den) < 1e-14 * maxOf(1.0, r.len() * q.len())) return null
        val ac = c - a
        val u = (ac.x * q.y - ac.y * q.x) / den
        val v = (ac.x * r.y - ac.y * r.x) / den
        val eps = 1e-9
        return if (u in -eps..1 + eps && v in -eps..1 + eps) a + r * u else null
    }

    fun segCirc(s: Pair<P, P>, c: SnapGeo.Circ): List<P> {
        val (a, b) = s
        val d = b - a; val f = a - c.c
        val A = d.dot(d); if (A < 1e-24) return emptyList()
        val B = 2 * f.dot(d); val C = f.dot(f) - c.r * c.r
        val disc = B * B - 4 * A * C
        if (disc < 0) return emptyList()
        val sq = sqrt(disc)
        return listOf((-B - sq) / (2 * A), (-B + sq) / (2 * A)).filter { it in -1e-9..1 + 1e-9 }.map { a + d * it }
            .filter { c.has(atan2(it.y - c.c.y, it.x - c.c.x)) }
    }

    fun circCirc(p: SnapGeo.Circ, q: SnapGeo.Circ): List<P> {
        val d = (q.c - p.c).len()
        if (d < 1e-12 || d > p.r + q.r || d < abs(p.r - q.r)) return emptyList()
        val a = (p.r * p.r - q.r * q.r + d * d) / (2 * d)
        val h = sqrt(maxOf(0.0, p.r * p.r - a * a))
        val u = (q.c - p.c) * (1 / d)
        val m = p.c + u * a
        return listOf(P(m.x - u.y * h, m.y + u.x * h), P(m.x + u.y * h, m.y - u.x * h))
            .filter { p.has(atan2(it.y - p.c.y, it.x - p.c.x)) && q.has(atan2(it.y - q.c.y, it.x - q.c.x)) }
    }

    /** Los puntos donde las rectas desde [p] tocan el círculo [c] sin cortarlo. */
    fun tangents(p: P, c: SnapGeo.Circ): List<P> {
        val d = p - c.c; val l = d.len()
        if (l <= c.r) return emptyList()
        val a = atan2(d.y, d.x); val b = Math.acos(c.r / l)
        return listOf(a + b, a - b).filter { c.has(it) }.map { P(c.c.x + c.r * cos(it), c.c.y + c.r * sin(it)) }
    }
}
