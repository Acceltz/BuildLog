package co.buildlog.app.sketch

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * «Editar» del editor de planos (etapa 7): girar, escalar, reflejar, paralela, matriz, descomponer e igualar propiedades, como
 * funciones puras sobre los elementos (mover y copiar son [El.moved]). Sin Android: se prueban en el PC (EditOpsTest).
 */
object EditOps {
    /** Rectángulo, zapata, columna, pedestal o caja: un centro con ancho, largo y giro. */
    fun boxy(k: Kind) = k == Kind.RECT || (k.structural && k.single)
    private fun turns(k: Kind) = boxy(k) || k == Kind.TEXT || k == Kind.INSERT
    private fun norm(d: Double) = ((d % 360.0) + 360.0) % 360.0

    /** [e] girado [deg] grados (contra el reloj) alrededor de [c]. */
    fun rotate(e: El, c: P, deg: Double): El {
        val r = Math.toRadians(deg); val cs = cos(r); val sn = sin(r)
        fun f(p: P) = P(c.x + (p.x - c.x) * cs - (p.y - c.y) * sn, c.y + (p.x - c.x) * sn + (p.y - c.y) * cs)
        return e.copy(pts = e.pts.map(::f), rot = if (turns(e.kind)) norm(e.rot + deg) else e.rot)
    }

    /** [e] escalado [k] veces desde [c]: los puntos, los anchos y largos en planta y el alto de sus letras. */
    fun scale(e: El, c: P, k: Double): El {
        if (!(k > 0) || !k.isFinite()) return e
        return e.copy(pts = e.pts.map { c + (it - c) * k }, w = if (e.kind == Kind.INSERT && e.w <= 0) k else e.w * k, len = e.len * k, bw = e.bw * k, h = e.h * k)
    }

    /** [e] reflejado sobre la recta [a]–[b]. Los textos quedan derechos (se leen igual), como en AutoCAD. */
    fun mirror(e: El, a: P, b: P): El {
        val d = b - a
        val l2 = d.dot(d)
        if (l2 < 1e-18) return e
        fun f(p: P): P { val t = (p - a).dot(d) / l2; val foot = a + d * t; return foot * 2.0 - p }
        val th = Math.toDegrees(atan2(d.y, d.x))
        // Un bloque: su dibujo se refleja por dentro (sobre su eje x) y el giro cambia como el de un rectángulo (0.19.0).
        if (e.kind == Kind.INSERT) return e.copy(pts = e.pts.map(::f), rot = norm(2 * th - e.rot),
            parts = e.parts.map { mirror(it, P(0.0, 0.0), P(1.0, 0.0)) })
        return e.copy(pts = e.pts.map(::f), rot = if (boxy(e.kind)) norm(2 * th - e.rot) else e.rot)
    }

    /** Se le puede sacar una paralela. */
    fun canOffset(k: Kind) = k == Kind.LINE || k == Kind.PLINE || k == Kind.FREE || k == Kind.AXIS || k == Kind.CIRCLE || k == Kind.ARC ||
        k == Kind.RECT || k == Kind.CLOUD

    /**
     * Paralela de [e] a [d] metros, del lado de [side]. Nula si no se puede (tipo sin paralela, o un círculo o rectángulo que
     * quedaría sin tamaño). La de un eje sale como polilínea (no lleva su abscisado).
     */
    fun offset(e: El, d: Double, side: P, id: Long): El? {
        if (!(d > 0) || !d.isFinite()) return null
        val pts = Geom.clean(e.pts)
        return when (e.kind) {
            Kind.CIRCLE -> {
                if (pts.size < 2) return null
                val r = (pts[1] - pts[0]).len()
                val r2 = if ((side - pts[0]).len() > r) r + d else r - d
                if (r2 <= 1e-9) null else e.copy(id = id, pts = listOf(pts[0], pts[0] + (pts[1] - pts[0]) * (r2 / r)))
            }
            Kind.ARC -> {
                if (e.pts.size < 3) return null
                val (c, r) = Draw2.circle(e.pts[0], e.pts[1], e.pts[2]) ?: return null
                val r2 = if ((side - c).len() > r) r + d else r - d
                if (r2 <= 1e-9) null else e.copy(id = id, pts = e.pts.map { c + (it - c) * (r2 / r) })
            }
            Kind.RECT -> {
                if (pts.isEmpty()) return null
                val out = !Geom.inside(side, Geom.rect(pts[0], e.w, e.len, e.rot))
                val s = if (out) d else -d
                if (e.w + 2 * s <= 1e-9 || e.len + 2 * s <= 1e-9) null
                else e.copy(id = id, w = e.w + 2 * s, len = e.len + 2 * s, name = "")
            }
            Kind.LINE, Kind.PLINE, Kind.FREE, Kind.AXIS, Kind.CLOUD -> {
                val closed = (e.kind == Kind.PLINE && e.closed) || e.kind == Kind.CLOUD
                if (pts.size < 2) return null
                // Un eje con curvas: la paralela sigue sus curvas (0.19.0).
                val q = poly(if (e.kind == Kind.AXIS) Curves.of(e) else pts, d, side, closed) ?: return null
                val kind = if (e.kind == Kind.AXIS) Kind.PLINE else e.kind
                e.copy(id = id, kind = kind, pts = q, name = if (e.kind == Kind.AXIS) "" else e.name, closed = closed && kind == Kind.PLINE || e.closed, r = 0.0)
            }
            else -> null
        }
    }

    /** Polilínea paralela a [p] a [d] metros del lado de [side] (esquinas en inglete; las muy agudas, recortadas). */
    fun poly(p: List<P>, d: Double, side: P, closed: Boolean): List<P>? {
        val n = p.size
        if (n < 2) return null
        // El lado: el del tramo más cercano a [side].
        var best = 0; var bd = Double.MAX_VALUE
        val segs = if (closed) n else n - 1
        for (i in 0 until segs) { val dd = Geom.polyDist(side, listOf(p[i], p[(i + 1) % n])); if (dd < bd) { bd = dd; best = i } }
        val a0 = p[best]; val b0 = p[(best + 1) % n]
        val cross = (b0.x - a0.x) * (side.y - a0.y) - (b0.y - a0.y) * (side.x - a0.x)
        val s = if (cross >= 0) d else -d
        fun nrm(a: P, b: P): P? { val v = b - a; val l = v.len(); return if (l < 1e-12) null else P(-v.y / l, v.x / l) }
        val ns = (0 until segs).map { nrm(p[it], p[(it + 1) % n]) ?: return null }
        fun line(i: Int) = (p[i] + ns[i] * s) to (p[(i + 1) % n] + ns[i] * s)
        fun meet(i: Int, j: Int, at: P): P {
            val (a1, b1) = line(i); val (a2, b2) = line(j)
            val r = b1 - a1; val q = b2 - a2
            val den = r.x * q.y - r.y * q.x
            if (abs(den) < 1e-12) return at + ns[j] * s
            val t = ((a2.x - a1.x) * q.y - (a2.y - a1.y) * q.x) / den
            val m = a1 + r * t
            // Una esquina muy aguda saldría lejísimos: se recorta a 4 veces la distancia.
            return if ((m - at).len() > 4 * abs(s)) at + (ns[i] + ns[j]) * (s / 2) else m
        }
        val out = ArrayList<P>(n)
        for (i in 0 until n) {
            out += when {
                closed -> meet((i - 1 + n) % n, i % segs, p[i])
                i == 0 -> line(0).first
                i == n - 1 -> line(segs - 1).second
                else -> meet(i - 1, i, p[i])
            }
        }
        return out
    }

    /** Matriz: [rows] filas y [cols] columnas de [e] cada [dx] y [dy] metros; sin el original (ids desde [id]). */
    fun array(e: El, rows: Int, cols: Int, dx: Double, dy: Double, id: Long): List<El> {
        val out = ArrayList<El>()
        var next = id
        for (i in 0 until rows.coerceIn(1, 100)) for (j in 0 until cols.coerceIn(1, 100)) {
            if (i == 0 && j == 0) continue
            out += e.moved(P(j * dx, i * dy)).copy(id = next++)
        }
        return out
    }

    /** Se descompone en piezas sueltas. */
    fun canExplode(k: Kind) = k != Kind.LINE && k != Kind.CIRCLE && k != Kind.TEXT && k != Kind.POINT

    /**
     * Descompone [e] en líneas, polilíneas, círculos y textos sueltos, en las capas que tenían sus piezas (la calzada queda en
     * CALZADA_BORDE, CALZADA_EJE…). Una polilínea se descompone en líneas. Vacía si no hay nada que descomponer.
     */
    fun explode(e: El, id: Long): List<El> {
        if (!canExplode(e.kind)) return emptyList()
        var next = id
        // Un bloque se descompone en sus piezas, tal como se ven (0.19.0).
        if (e.kind == Kind.INSERT) return Inserts.placed(e).map { it.copy(id = next++) }
        val keep = { lay: String -> e.layer.ifEmpty { lay } }
        if (e.kind == Kind.PLINE || e.kind == Kind.FREE) {
            val p = Geom.clean(e.pts)
            val segs = p.zipWithNext() + if (e.closed && p.size >= 3) listOf(p.last() to p.first()) else emptyList()
            return segs.map { (a, b) -> El(next++, Kind.LINE, listOf(a, b), layer = keep(Layers.main(e.kind).name), color = e.color, lt = e.lt, lw = e.lw) }
        }
        return Shapes.of(e).flatMap { pr ->
            when (pr) {
                is PLine -> if (pr.pts.size == 2 && !pr.closed) listOf(El(next++, Kind.LINE, pr.pts, layer = keep(pr.layer.name), color = e.color, lt = e.lt, lw = e.lw))
                    else if (pr.pts.size >= 2) listOf(El(next++, Kind.PLINE, pr.pts, closed = pr.closed, layer = keep(pr.layer.name), color = e.color, lt = e.lt, lw = e.lw))
                    else emptyList()
                is PCircle -> listOf(El(next++, Kind.CIRCLE, listOf(pr.c, pr.c + P(pr.r, 0.0)), layer = keep(pr.layer.name), color = e.color))
                is PText -> {
                    // El texto suelto va centrado: el que iba a la izquierda se corre a su centro.
                    val r = Math.toRadians(pr.rot)
                    val at = if (pr.center) pr.at else pr.at + P(cos(r), sin(r)) * (Shapes.textW(pr.s, pr.h) / 2)
                    listOf(El(next++, Kind.TEXT, listOf(at), name = pr.s, h = pr.h, rot = pr.rot, layer = keep(pr.layer.name), color = e.color))
                }
            }
        }
    }

    /** «Igualar propiedades»: [dst] con la capa, el color, el tipo y el grosor de línea de [src]. */
    fun match(src: El, dst: El): El = dst.copy(layer = src.layer, color = src.color, lt = src.lt, lw = src.lw)

    /** El punto que mejor sirve de centro para girar o escalar [els]: el centro de su caja. */
    fun center(els: List<El>): P? = Shapes.box(els.flatMap { Shapes.of(it) })?.center
}
