package co.buildlog.app.sketch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Figuras del editor de planos (etapa 7): arco por tres puntos, nube de revisión, texto con flecha y cotas (lineal, angular, radio,
 * diámetro y coordenada). Todo sale como polilíneas, círculos y textos ([Prim]): igual en la pantalla, el PDF y el DXF. Sin Android.
 *
 * La nube de revisión sigue el cálculo de CADCraft (`crates/engine/src/cmd/draw2/revcloud.rs`, MIT, © 2026 ArtCraft Team y los
 * colaboradores de CADCraft; aviso en assets/licencias/cadcraft.txt): el contorno en sentido contrario al reloj, cada lado partido en
 * tramos del largo de arco pedido y cada tramo un arco de unos 110° hacia afuera (bulge 0,5206).
 */
object Draw2 {
    /** El bulge de cada arco de la nube (un arco de unos 110°), como en CADCraft. */
    const val CLOUD_BULGE = 0.520567050552
    /** Lo más de arcos que lleva una nube. */
    private const val MAX_GEN = 2000

    /** Área con signo (positiva = contra el reloj). */
    fun shoelace(p: List<P>): Double {
        var a = 0.0
        for (i in p.indices) { val q = p[i]; val r = p[(i + 1) % p.size]; a += q.x * r.y - r.x * q.y }
        return a / 2
    }

    /** Puntos de un arco de [a] a [b] con [bulge] (el de AutoCAD: tan de la cuarta parte del ángulo; positivo = contra el reloj), sin [a]. */
    fun bulgeArc(a: P, b: P, bulge: Double, segs: Int = 8): List<P> {
        val c = (b - a).len()
        if (c < 1e-12 || abs(bulge) < 1e-9) return listOf(b)
        val th = 4 * atan(bulge)
        val r = c / (2 * sin(abs(th) / 2))
        val u = (b - a) * (1 / c)
        val n = P(-u.y, u.x)
        val m = (a + b) * 0.5
        // El centro queda del lado contrario a la panza del arco.
        val d = r * cos(th / 2)
        val ctr = m + n * (if (th > 0) d else -d)
        val a0 = atan2(a.y - ctr.y, a.x - ctr.x)
        return (1..segs).map { i -> val t = a0 + th * i / segs; P(ctr.x + r * cos(t), ctr.y + r * sin(t)) }
    }

    /**
     * Nube de revisión alrededor de [boundary] (cerrado) con arcos de largo [arcLen] (m; 0 = un largo según el contorno). Nula si el
     * contorno no encierra nada.
     */
    fun cloud(boundary: List<P>, arcLen: Double): List<P>? {
        val pts = ArrayList<P>()
        for (p in boundary) if (p.x.isFinite() && p.y.isFinite() && (pts.isEmpty() || (pts.last() - p).len() > 1e-9)) pts += p
        while (pts.size > 1 && (pts.first() - pts.last()).len() <= 1e-9) pts.removeAt(pts.lastIndex)
        if (pts.size < 3 || abs(shoelace(pts)) < 1e-12) return null
        if (shoelace(pts) < 0) pts.reverse()
        val n = pts.size
        val perim = (0 until n).sumOf { (pts[(it + 1) % n] - pts[it]).len() }
        val len = (if (arcLen.isFinite() && arcLen > 0) arcLen else perim / 24).coerceAtLeast(perim / MAX_GEN)
        val verts = ArrayList<P>()
        for (i in 0 until n) {
            val a = pts[i]; val b = pts[(i + 1) % n]
            val k = ((b - a).len() / len).roundToInt().coerceIn(1, MAX_GEN)
            for (j in 0 until k) verts += a + (b - a) * (j.toDouble() / k)
        }
        val out = ArrayList<P>(verts.size * 8 + 1)
        out += verts[0]
        for (i in verts.indices) out += bulgeArc(verts[i], verts[(i + 1) % verts.size], CLOUD_BULGE)
        out.removeAt(out.lastIndex) // el último es el primero (la polilínea va cerrada)
        return out
    }

    /** Arco que empieza en [a], pasa por [m] y termina en [b]; si están en línea, la recta de [a] a [b]. */
    fun arc(a: P, m: P, b: P): List<P> {
        val c = circle(a, m, b) ?: return listOf(a, b)
        val (ctr, r) = c
        fun ang(p: P) = atan2(p.y - ctr.y, p.x - ctr.x)
        fun norm(x: Double) = ((x % (2 * PI)) + 2 * PI) % (2 * PI)
        val a0 = ang(a)
        var sweep = norm(ang(b) - a0)
        if (norm(ang(m) - a0) > sweep) sweep -= 2 * PI
        val segs = max(8, ceil(abs(sweep) / Math.toRadians(5.0)).toInt())
        return (0..segs).map { i -> val t = a0 + sweep * i / segs; P(ctr.x + r * cos(t), ctr.y + r * sin(t)) }
    }

    /** Círculo por tres puntos (centro y radio); nulo si están en línea. */
    fun circle(a: P, b: P, c: P): Pair<P, Double>? {
        val d = 2 * (a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y))
        if (abs(d) < 1e-12 * max(1.0, (b - a).len() * (c - a).len())) return null
        val a2 = a.x * a.x + a.y * a.y; val b2 = b.x * b.x + b.y * b.y; val c2 = c.x * c.x + c.y * c.y
        val ctr = P((a2 * (b.y - c.y) + b2 * (c.y - a.y) + c2 * (a.y - b.y)) / d, (a2 * (c.x - b.x) + b2 * (a.x - c.x) + c2 * (b.x - a.x)) / d)
        return ctr to (a - ctr).len()
    }

    /** Punta de flecha cerrada en [tip], apuntando desde [from], de largo [l]. */
    private fun arrow(lay: Layer, tip: P, from: P, l: Double): PLine? {
        val d = tip - from
        val len = d.len()
        if (len < 1e-12) return null
        val u = d * (1 / len); val n = P(-u.y, u.x)
        val back = tip - u * l
        return PLine(lay, listOf(tip, back + n * (l / 3), back - n * (l / 3)), closed = true)
    }

    /** Texto con flecha: la flecha en el primer punto, la línea por los demás y el texto al final. */
    fun leader(e: El, pts: List<P>): List<Prim> {
        if (pts.size < 2) return emptyList()
        val h = e.h
        val out = mutableListOf<Prim>(PLine(Layers.ANOTACION, pts))
        arrow(Layers.ANOTACION, pts[0], pts[1], h)?.let { out += it }
        if (e.name.isNotBlank()) {
            val end = pts.last(); val prev = pts[pts.size - 2]
            val right = end.x >= prev.x
            val w = Shapes.textW(e.name, h)
            val at = if (right) P(end.x + h * 0.4, end.y - h / 2) else P(end.x - h * 0.4 - w, end.y - h / 2)
            out += PText(Layers.ANOTACION, at, h, e.name, center = false)
        }
        return out
    }

    private fun ticks(a: P, b: P, t: Double): List<PLine> {
        val l = (b - a).len()
        if (l < 1e-12) return emptyList()
        val u = (b - a) * (1 / l); val n = P(-u.y, u.x)
        val s = (u + n) * (t / 1.4142)
        return listOf(PLine(Layers.COTA, listOf(a - s, a + s)), PLine(Layers.COTA, listOf(b - s, b + s)))
    }

    /** Texto de cota sobre el tramo [a]–[b] (del lado de arriba al leerlo). */
    private fun dimText(a: P, b: P, h: Double, s: String): PText {
        val rot = Geom.readable(Geom.angle(b - a))
        val up = P(-sin(Math.toRadians(rot)), cos(Math.toRadians(rot)))
        return PText(Layers.COTA, (a + b) * 0.5 + up * (h * 0.9), h, s, rot)
    }

    /**
     * Cota lineal: de [p1] a [p2], horizontal o vertical según dónde quede [at] (la línea de cota pasa por él): si se corre más hacia
     * arriba o abajo, horizontal; si hacia un lado, vertical.
     */
    fun dimLinear(p1: P, p2: P, at: P, h: Double, u: LenUnit = LenUnit.M): List<Prim> {
        val mid = (p1 + p2) * 0.5
        val horiz = abs(at.y - mid.y) >= abs(at.x - mid.x)
        val a = if (horiz) P(p1.x, at.y) else P(at.x, p1.y)
        val b = if (horiz) P(p2.x, at.y) else P(at.x, p2.y)
        val v = if (horiz) abs(p2.x - p1.x) else abs(p2.y - p1.y)
        if (v < 1e-9) return emptyList()
        fun ext(p: P, q: P): PLine? {
            val d = q - p; val l = d.len()
            if (l < 1e-9) return null
            val u = d * (1 / l)
            return PLine(Layers.COTA, listOf(p + u * min(h * 0.3, l * 0.5), q + u * (h * 0.4)))
        }
        return listOfNotNull(ext(p1, a), ext(p2, b)) + PLine(Layers.COTA, listOf(a, b)) + ticks(a, b, h * 0.5) +
            dimText(a, b, h, u.fmt(v))
    }

    /** Cota angular: el ángulo (el menor) entre los lados [v]→[a] y [v]→[b], con su arco. */
    fun dimAngle(v: P, a: P, b: P, h: Double): List<Prim> {
        val la = (a - v).len(); val lb = (b - v).len()
        if (la < 1e-9 || lb < 1e-9) return emptyList()
        var a0 = atan2(a.y - v.y, a.x - v.x)
        var sweep = ((atan2(b.y - v.y, b.x - v.x) - a0) % (2 * PI) + 2 * PI) % (2 * PI)
        if (sweep > PI) { a0 += sweep; sweep = 2 * PI - sweep }
        val r = min(la, lb) * 0.6
        val segs = max(6, ceil(sweep / Math.toRadians(5.0)).toInt())
        val arcPts = (0..segs).map { i -> val t = a0 + sweep * i / segs; P(v.x + r * cos(t), v.y + r * sin(t)) }
        val mid = a0 + sweep / 2
        val tAt = P(v.x + (r + h * 1.2) * cos(mid), v.y + (r + h * 1.2) * sin(mid))
        val deg = Math.toDegrees(sweep)
        return listOf(PLine(Layers.COTA, arcPts), PText(Layers.COTA, tAt, h, Geom.num(deg, 1) + "°", Geom.readable(Math.toDegrees(mid) - 90)))
    }

    /** Cota de radio (o diámetro, con [dia]) del círculo de centro [c] que pasa por [q]. */
    fun dimRadius(c: P, q: P, h: Double, dia: Boolean, u: LenUnit = LenUnit.M): List<Prim> {
        val r = (q - c).len()
        if (r < 1e-9) return emptyList()
        val from = if (dia) c - (q - c) else c
        val out = mutableListOf<Prim>(PLine(Layers.COTA, listOf(from, q)))
        arrow(Layers.COTA, q, c, h * 0.8)?.let { out += it }
        if (dia) arrow(Layers.COTA, from, c, h * 0.8)?.let { out += it }
        val txt = if (dia) "Ø " + u.fmt(2 * r) else "R " + u.fmt(r)
        out += dimText(if (dia) c else c, q, h, txt)
        return out
    }

    /** Coordenada de un punto: una cruz y, al lado, su Este y su Norte. */
    fun coord(p: P, h: Double): List<Prim> {
        val at = p + P(h * 1.5, h * 1.5)
        return listOf(PLine(Layers.COTA, listOf(p - P(h * 0.5, 0.0), p + P(h * 0.5, 0.0))), PLine(Layers.COTA, listOf(p - P(0.0, h * 0.5), p + P(0.0, h * 0.5))),
            PLine(Layers.COTA, listOf(p, at)),
            PText(Layers.COTA, at + P(h * 0.3, h * 0.35), h, "E " + Geom.num(p.x), center = false),
            PText(Layers.COTA, at + P(h * 0.3, -h * 1.35), h, "N " + Geom.num(p.y), center = false))
    }

    /** Un polígono regular de [n] lados con centro [c] y un vértice en [v]. */
    fun polygon(c: P, v: P, n: Int): List<P> {
        val r = (v - c).len(); val a0 = atan2(v.y - c.y, v.x - c.x)
        return (0 until n.coerceIn(3, 64)).map { i -> val t = a0 + 2 * PI * i / n.coerceIn(3, 64); P(c.x + r * cos(t), c.y + r * sin(t)) }
    }

    /** Quita puntos de un trazo a mano que están a menos de [tol] de la línea (Douglas-Peucker). */
    fun simplify(p: List<P>, tol: Double): List<P> {
        if (p.size < 3) return p
        val keep = BooleanArray(p.size); keep[0] = true; keep[p.lastIndex] = true
        val stack = ArrayDeque<Pair<Int, Int>>(); stack.addLast(0 to p.lastIndex)
        while (stack.isNotEmpty()) {
            val (i, j) = stack.removeLast()
            var best = -1; var bd = tol
            for (k in i + 1 until j) { val d = Geom.polyDist(p[k], listOf(p[i], p[j])); if (d > bd) { bd = d; best = k } }
            if (best >= 0) { keep[best] = true; stack.addLast(i to best); stack.addLast(best to j) }
        }
        return p.filterIndexed { i, _ -> keep[i] }
    }

    /** Distancia y rumbo de [a] a [b] para «Medir › Distancia». */
    fun distanceText(a: P, b: P, u: LenUnit = LenUnit.M): String {
        val d = b - a
        val az = (Math.toDegrees(atan2(d.x, d.y)) + 360) % 360
        return "Distancia: ${u.fmt(d.len())}\nΔE ${u.fmt(d.x)} · ΔN ${u.fmt(d.y)}\nAzimut ${Geom.num(az, 2)}° (desde el norte)"
    }

    /** Área y perímetro de un contorno cerrado. */
    fun areaText(p: List<P>): String {
        val q = Geom.clean(p)
        if (q.size < 3) return "Toca al menos tres puntos"
        val per = (q.indices).sumOf { (q[(it + 1) % q.size] - q[it]).len() }
        return "Área: ${Geom.num(abs(shoelace(q)))} m² (${Geom.num(abs(shoelace(q)) / 10000, 4)} ha)\nPerímetro: ${Geom.num(per)} m"
    }

    /** El ángulo en [v] entre [a] y [b] (el menor, en grados). */
    fun angleDeg(v: P, a: P, b: P): Double {
        val x = (a - v).dot(b - v); val y = (a - v).let { u -> u.x * (b - v).y - u.y * (b - v).x }
        return Math.toDegrees(abs(atan2(y, x)))
    }

    @Suppress("unused") private fun hyp(a: Double, b: Double) = hypot(a, b) + sqrt(0.0) + tan(0.0)
}
