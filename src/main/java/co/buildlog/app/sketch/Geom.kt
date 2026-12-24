package co.buildlog.app.sketch

import java.util.Locale
import kotlin.math.*

/** Cuentas del dibujo en metros: largos, paralelas (bordes de calzada), abscisado y medidas redondas. */
object Geom {
    /** Sin puntos repetidos seguidos (un doble toque no deja un tramo de largo cero). */
    fun clean(pts: List<P>): List<P> = pts.fold(mutableListOf()) { acc, p ->
        if (acc.isEmpty() || (p - acc.last()).len() > 1e-9) acc.add(p); acc
    }

    fun length(pts: List<P>): Double = pts.zipWithNext { a, b -> (b - a).len() }.sum()

    /** Perpendicular a la izquierda de a→b, de largo 1. */
    fun left(a: P, b: P): P { val d = b - a; val l = d.len(); return if (l == 0.0) P(0.0, 1.0) else P(-d.y / l, d.x / l) }

    /**
     * Paralela a la polilínea a [d] metros: positivo a la izquierda (según el sentido en que se dibujó), negativo a la derecha.
     * En los quiebres las paralelas se cortan (esquina en punta); si el quiebre es muy cerrado, se corta la punta en dos puntos.
     */
    fun offset(pts0: List<P>, d: Double): List<P> {
        val pts = clean(pts0)
        if (pts.size < 2) return pts
        val n = pts.zipWithNext { a, b -> left(a, b) }
        val out = mutableListOf(pts[0] + n[0] * d)
        for (i in 1 until pts.size - 1) {
            val n1 = n[i - 1]; val n2 = n[i]
            val m = n1 + n2
            val ml = m.len()
            val k = if (ml < 1e-9) Double.POSITIVE_INFINITY else d / (m * (1 / ml)).dot(n1)
            if (abs(k) > 4 * abs(d) + 1e-12) { out += pts[i] + n1 * d; out += pts[i] + n2 * d }
            else out += pts[i] + m * (k / ml)
        }
        out += pts.last() + n.last() * d
        return out
    }

    /** Punto y dirección (de largo 1) a [s] metros del comienzo de la polilínea. */
    fun at(pts: List<P>, s: Double): Pair<P, P> {
        var rest = s
        for ((a, b) in pts.zipWithNext()) {
            val l = (b - a).len()
            if (l == 0.0) continue
            if (rest <= l + 1e-9) return a + (b - a) * (rest / l) to (b - a) * (1 / l)
            rest -= l
        }
        val q = clean(pts)
        if (q.size < 2) return (pts.firstOrNull() ?: P(0.0, 0.0)) to P(1.0, 0.0)
        val a = q[q.size - 2]; val b = q.last()
        return b to (b - a) * (1 / (b - a).len())
    }

    /** Una abscisa sobre el eje: [s] metros desde el comienzo; [k] la abscisa (m). */
    data class Station(val s: Double, val k: Double, val at: P, val dir: P) { val label get() = abscisa(k) }

    /**
     * Abscisas del eje: la del primer punto ([k0]), cada abscisa redonda múltiplo de [step] y la del final. Si saldrían más de
     * 500, el paso se agranda a uno redondo para no llenar el dibujo.
     */
    fun stations(pts0: List<P>, step0: Double, k0: Double): List<Station> {
        val pts = clean(pts0)
        val total = length(pts)
        if (pts.size < 2 || total <= 0.0) return emptyList()
        val step = if (step0 <= 0) total else max(step0, niceUp(total / 500))
        val out = mutableListOf<Station>()
        fun add(s: Double) { val (p, d) = at(pts, s); out += Station(s, k0 + s, p, d) }
        add(0.0)
        var m = floor(k0 / step + 1e-9) + 1
        while (true) {
            val s = m * step - k0
            if (s >= total - 1e-6) break
            if (s > 1e-6) add(s)
            m += 1
        }
        add(total)
        return out
    }

    /** «K0+020», «K1+085,30»: kilómetros y metros (con centímetros si no es redonda). */
    fun abscisa(k: Double): String {
        val v = round(abs(k) * 100) / 100
        val km = floor(v / 1000 + 1e-9).toInt()
        val m = v - km * 1000
        val sign = if (k < -0.004) "-" else ""
        return if (abs(m - round(m)) < 1e-6) "K$sign$km+" + String.format(Locale.US, "%03d", round(m).toInt())
        else "K$sign$km+" + String.format(Locale.US, "%06.2f", m).replace('.', ',')
    }

    /**
     * Lee una abscisa escrita: «K0+045», «K1+200,50», «k0 + 45.5», «1+200» o solo los metros («45», «45,5»). Los metros después del
     * «+» van de 0 a 999,99. Nulo si no se entiende.
     */
    private val ABSCISA = Regex("^[Kk]?\\s*(\\d+)\\s*\\+\\s*(\\d+(?:[.,]\\d+)?)$")

    fun parseAbscisa(s: String): Double? {
        val t = s.trim()
        if (t.isEmpty()) return null
        ABSCISA.find(t)?.let { m ->
            val km = m.groupValues[1].toLongOrNull() ?: return null
            val mm = parse(m.groupValues[2]) ?: return null
            return if (mm < 1000) km * 1000 + mm else null
        }
        return parse(t)?.takeIf { it >= 0 }
    }

    private val STATION = Regex("^[Kk]?\\s*\\d+\\s*\\+\\s*\\d+(?:[.,]\\d+)?")

    /** La abscisa de un texto libre, como la escribe la app en las fotos: «K12+338 costado izquierdo». */
    fun stationOf(s: String): Double? = parseAbscisa(s) ?: STATION.find(s.trim())?.let { parseAbscisa(it.value) }

    /** Dónde cae un punto sobre un eje: abscisa [k] (m), distancia al eje [off] (m; positiva a la izquierda) y si cae entre sus extremos. */
    data class Chainage(val k: Double, val off: Double, val within: Boolean)

    /** Abscisa de [p] sobre el eje [pts0] que empieza en [k0]: la del punto más cercano del eje. Nula si el eje no tiene largo. */
    fun chainage(pts0: List<P>, k0: Double, p: P): Chainage? {
        val pts = clean(pts0)
        if (pts.size < 2) return null
        var best: Chainage? = null
        var bd = Double.MAX_VALUE
        var acc = 0.0
        val segs = pts.zipWithNext()
        for ((i, seg) in segs.withIndex()) {
            val (a, b) = seg
            val ab = b - a
            val l = ab.len()
            val raw = (p - a).dot(ab) / (l * l)
            val t = raw.coerceIn(0.0, 1.0)
            val d = (p - (a + ab * t)).len()
            if (d < bd - 1e-9) {
                bd = d
                val left = ab.x * (p.y - a.y) - ab.y * (p.x - a.x) >= 0
                // Fuera del eje: antes de su comienzo o después de su final.
                val within = !(i == 0 && raw < -1e-9) && !(i == segs.lastIndex && raw > 1 + 1e-9)
                best = Chainage(k0 + acc + t * l, if (left) d else -d, within)
            }
            acc += l
        }
        return best
    }

    fun segDist(p: P, a: P, b: P): Double {
        val ab = b - a
        val l2 = ab.dot(ab)
        val t = if (l2 == 0.0) 0.0 else ((p - a).dot(ab) / l2).coerceIn(0.0, 1.0)
        return (p - (a + ab * t)).len()
    }

    fun polyDist(p: P, pts: List<P>, closed: Boolean = false): Double {
        if (pts.size == 1) return (p - pts[0]).len()
        val segs = pts.zipWithNext() + if (closed && pts.size > 2) listOf(pts.last() to pts.first()) else emptyList()
        return segs.minOfOrNull { (a, b) -> segDist(p, a, b) } ?: Double.MAX_VALUE
    }

    /** Si [p] está dentro del polígono. */
    fun inside(p: P, poly: List<P>): Boolean {
        var c = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[j]
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) c = !c
            j = i
        }
        return c
    }

    /** Esquinas del rectángulo de [w] (ancho, de izquierda a derecha) por [l] (largo, de abajo hacia arriba) con centro [c]. */
    fun rect(c: P, w: Double, l: Double, rotDeg: Double): List<P> {
        val r = Math.toRadians(rotDeg)
        val ux = P(cos(r), sin(r)); val uy = P(-sin(r), cos(r))
        return listOf(c - ux * (w / 2) - uy * (l / 2), c + ux * (w / 2) - uy * (l / 2), c + ux * (w / 2) + uy * (l / 2), c - ux * (w / 2) + uy * (l / 2))
    }

    /** Ángulo (grados) para que un texto en esa dirección se lea sin quedar de cabeza: entre -90 y 90. */
    fun readable(deg: Double): Double {
        var a = ((deg % 360) + 360) % 360
        if (a > 90 && a <= 270) a -= 180
        if (a > 270) a -= 360
        return a
    }

    fun angle(d: P) = Math.toDegrees(atan2(d.y, d.x))

    private val NICE = doubleArrayOf(1.0, 2.0, 5.0)
    /** La medida redonda (1, 2, 5, 10, 20…) más grande que no pasa de [v]. */
    fun nice(v: Double): Double {
        if (v <= 0 || !v.isFinite()) return 1.0
        val p = 10.0.pow(floor(log10(v)))
        return NICE.reversed().map { it * p }.firstOrNull { it <= v * (1 + 1e-9) } ?: p
    }
    /** La medida redonda (1, 2, 5, 10…) más chica que no es menor que [v]. */
    fun niceUp(v: Double): Double {
        if (v <= 0 || !v.isFinite()) return 1.0
        val p = 10.0.pow(floor(log10(v)))
        return NICE.map { it * p }.firstOrNull { it >= v * (1 - 1e-9) } ?: (10 * p)
    }
    private val FINE = doubleArrayOf(1.0, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0)
    /** Como [nice] pero con más escalones (1; 1,5; 2; 2,5; 3; 4; 5; 6; 8): para altos de texto. */
    fun niceFine(v: Double): Double {
        if (v <= 0 || !v.isFinite()) return 1.0
        val p = 10.0.pow(floor(log10(v)))
        return FINE.reversed().map { it * p }.firstOrNull { it <= v * (1 + 1e-9) } ?: p
    }

    /** Número con coma decimal y [dec] decimales: 3,50. */
    fun num(v: Double, dec: Int = 2): String = String.format(Locale.US, "%.${dec}f", v).replace('.', ',')
    /** Número sin decimales si es entero; si no, con dos: 20 o 12,50. */
    fun numShort(v: Double): String = if (abs(v - round(v)) < 1e-9) round(v).toLong().toString() else num(v)

    /** Lee un número escrito con coma o punto decimal («3,5», «3.50»). Nulo si no es un número. */
    fun parse(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
}
