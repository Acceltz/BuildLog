package co.buildlog.app.sketch

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Las curvas de un eje, una calzada o un andén (0.19.0, pedido del usuario: «ya que estamos haciendo vías, añade lo que limita y
 * recomienda la norma para curvas, radios y otros»). Se dibujan con los vértices (PI) y un radio ([El.r]); la app redondea cada PI
 * con un arco circular de ese radio o, si no cabe entre los PI vecinos, con el mayor que cabe (y la revisión lo dice).
 */
object Curves {
    /** Una curva circular en el PI número [i]: deflexión [delta] (grados; + a la izquierda), radio que quedó, tangente y PC y PT. */
    data class Curve(val i: Int, val pi: P, val delta: Double, val r: Double, val t: Double, val pc: P, val pt: P) {
        val len get() = r * Math.toRadians(abs(delta))
    }

    /** Si [k] lleva curvas en sus vértices. */
    fun takes(k: Kind) = k == Kind.AXIS || k == Kind.ROAD || k == Kind.WALK

    /** Los puntos de [e] con sus curvas (los de siempre si no tiene radio). */
    fun of(e: El): List<P> {
        val pts = Geom.clean(e.pts)
        return if (e.r > 0 && takes(e.kind) && pts.size >= 3) path(pts, list(pts, e.r)) else pts
    }

    /**
     * Las curvas de la poligonal [pts] con radio [r]: si dos curvas vecinas no caben en el tramo entre sus PI, las dos se achican
     * en la misma proporción (su radio queda menor que [r]).
     */
    fun list(pts: List<P>, r: Double): List<Curve> {
        val n = pts.size
        if (n < 3 || !(r > 0)) return emptyList()
        val defl = DoubleArray(n)
        val need = DoubleArray(n)
        for (i in 1 until n - 1) {
            val u = pts[i] - pts[i - 1]; val w = pts[i + 1] - pts[i]
            val d = atan2(u.x * w.y - u.y * w.x, u.x * w.x + u.y * w.y)
            defl[i] = d
            if (abs(d) > 1e-6 && abs(d) < Math.PI - 1e-6) need[i] = r * tan(abs(d) / 2)
        }
        val scale = DoubleArray(n - 1) { j ->
            val l = (pts[j + 1] - pts[j]).len()
            val s = need[j] + need[j + 1]
            if (s <= l || s <= 0) 1.0 else l / s
        }
        val out = ArrayList<Curve>()
        for (i in 1 until n - 1) {
            if (need[i] <= 0) continue
            val t = need[i] * min(scale[i - 1], scale[i])
            if (t < 1e-9) continue
            val half = tan(abs(defl[i]) / 2)
            val u1 = (pts[i] - pts[i - 1]).let { it * (1 / it.len()) }
            val u2 = (pts[i + 1] - pts[i]).let { it * (1 / it.len()) }
            out += Curve(i, pts[i], Math.toDegrees(defl[i]), t / half, t, pts[i] - u1 * t, pts[i] + u2 * t)
        }
        return out
    }

    /** La poligonal [pts] con los arcos de [curves] en vez de sus PI (un punto cada 5° como mucho). */
    fun path(pts: List<P>, curves: List<Curve>): List<P> {
        if (curves.isEmpty()) return pts
        val by = curves.associateBy { it.i }
        val out = ArrayList<P>(pts.size + curves.size * 12)
        for ((i, p) in pts.withIndex()) {
            val c = by[i]
            if (c == null) { out += p; continue }
            val u1 = (c.pi - pts[i - 1]).let { it * (1 / it.len()) }
            val left = c.delta > 0
            val nrm = if (left) P(-u1.y, u1.x) else P(u1.y, -u1.x)
            val ctr = c.pc + nrm * c.r
            val a0 = atan2(c.pc.y - ctr.y, c.pc.x - ctr.x)
            val sweep = Math.toRadians(c.delta)
            val steps = max(2, ceil(abs(c.delta) / 5.0).toInt())
            for (k in 0..steps) {
                val a = a0 + sweep * k / steps
                out += if (k == 0) c.pc else if (k == steps) c.pt else P(ctr.x + c.r * cos(a), ctr.y + c.r * sin(a))
            }
        }
        return out
    }
}

/** Categoría de la carretera (INVÍAS) y su peralte máximo (%). */
enum class RoadCat(val key: String, val label: String, val emax: Int) {
    PRIM2("p2", "Primaria de dos calzadas", 8), PRIM1("p1", "Primaria de una calzada", 8), SEC("sec", "Secundaria", 8),
    TER("ter", "Terciaria", 6);
    companion object { fun of(k: String?) = entries.firstOrNull { it.key == k } ?: SEC }
}

enum class Terrain(val key: String, val label: String) {
    FLAT("pla", "Plano"), ROLLING("ond", "Ondulado"), MOUNT("mon", "Montañoso"), STEEP("esc", "Escarpado");
    companion object { fun of(k: String?) = entries.firstOrNull { it.key == k } ?: MOUNT }
}

/**
 * Lo que limita y recomienda el Manual de Diseño Geométrico de Carreteras del INVÍAS (2008) para el trazado en planta. Solo valores
 * que se leyeron en el manual o en libros que lo citan (fuentes y lo que no se pudo confirmar: DOC 08-decisiones, 0.19.0). Es una
 * ayuda para revisar un esquema, no un diseño: el diseño lo firma un ingeniero con el manual vigente.
 */
object RoadNorm {
    const val SOURCE = "Manual de Diseño Geométrico de Carreteras, INVÍAS 2008"

    /** Tablas 3.2 (peralte máximo 8 %) y 3.3 (6 %): velocidad específica (km/h) → fricción transversal máxima y radio mínimo (m). */
    private val R8 = linkedMapOf(40 to (0.23 to 41), 50 to (0.19 to 73), 60 to (0.17 to 113), 70 to (0.15 to 168), 80 to (0.14 to 229),
        90 to (0.13 to 304), 100 to (0.12 to 394), 110 to (0.11 to 501), 120 to (0.09 to 667), 130 to (0.08 to 832))
    private val R6 = linkedMapOf(20 to (0.35 to 15), 30 to (0.28 to 21), 40 to (0.23 to 43), 50 to (0.19 to 79), 60 to (0.17 to 123))

    /** Radio mínimo (m) para [v] km/h con el peralte máximo de [cat]; nulo si la tabla no trae esa velocidad. */
    fun minRadius(v: Int, cat: RoadCat): Int? = (if (cat.emax == 6) R6 else R8)[v]?.second

    /** La fricción transversal máxima de la tabla para [v] km/h. */
    fun friction(v: Int, cat: RoadCat): Double? = (if (cat.emax == 6) R6 else R8)[v]?.first

    /** Las velocidades que traen las tablas de radios para [cat]. */
    fun speeds(cat: RoadCat): List<Int> = (if (cat.emax == 6) R6 else R8).keys.toList()

    /**
     * Tabla 5.2 del manual (5.1 en el libro de J. Cárdenas que la reproduce): ancho de calzada (m) según la categoría, el terreno y la
     * velocidad de diseño del tramo (VTR, de 20 a 110 km/h); nulo donde la norma no la usa. De ahí también el rango de VTR.
     */
    private fun widthRow(cat: RoadCat, t: Terrain): Map<Int, Double> = when (cat) {
        RoadCat.PRIM2 -> when (t) {
            Terrain.FLAT, Terrain.ROLLING -> (80..110 step 10).associateWith { 7.30 }
            Terrain.MOUNT -> (70..100 step 10).associateWith { 7.30 }
            Terrain.STEEP -> (70..90 step 10).associateWith { 7.30 }
        }
        RoadCat.PRIM1 -> when (t) {
            Terrain.FLAT -> (80..100 step 10).associateWith { 7.30 }
            Terrain.ROLLING -> (70..100 step 10).associateWith { 7.30 }
            Terrain.MOUNT -> (60..90 step 10).associateWith { 7.30 }
            Terrain.STEEP -> (60..80 step 10).associateWith { 7.00 }
        }
        RoadCat.SEC -> when (t) {
            Terrain.FLAT -> mapOf(60 to 7.30, 70 to 7.30, 80 to 7.30)
            Terrain.ROLLING -> mapOf(50 to 7.00, 60 to 7.30, 70 to 7.30, 80 to 7.30)
            Terrain.MOUNT -> mapOf(40 to 6.60, 50 to 7.00, 60 to 7.00, 70 to 7.00)
            Terrain.STEEP -> mapOf(40 to 6.00, 50 to 6.60, 60 to 7.00)
        }
        RoadCat.TER -> when (t) {
            Terrain.FLAT -> mapOf(40 to 6.00)
            Terrain.ROLLING -> mapOf(30 to 6.00, 40 to 6.00)
            Terrain.MOUNT -> mapOf(20 to 6.00, 30 to 6.00, 40 to 6.00)
            Terrain.STEEP -> mapOf(20 to 6.00, 30 to 6.00)
        }
    }

    /**
     * Tabla 5.4 del manual (5.2 en el libro): ancho de berma (m). En las primarias de dos calzadas, derecha e izquierda; en las
     * terciarias es berma-cuneta.
     */
    private fun bermRow(cat: RoadCat, t: Terrain): Map<Int, Pair<Double, Double?>> = when (cat) {
        RoadCat.PRIM2 -> when (t) {
            Terrain.FLAT -> (80..110 step 10).associateWith { 2.5 to 1.0 }
            Terrain.ROLLING -> mapOf(80 to (2.0 to 1.0), 90 to (2.0 to 1.0), 100 to (2.5 to 1.0), 110 to (2.5 to 1.0))
            Terrain.MOUNT -> mapOf(70 to (1.8 to 0.5), 80 to (1.8 to 0.5), 90 to (1.8 to 0.5), 100 to (2.0 to 1.0))
            Terrain.STEEP -> (70..90 step 10).associateWith { 1.8 to 0.5 }
        }
        RoadCat.PRIM1 -> one(when (t) {
            Terrain.FLAT -> mapOf(80 to 2.0, 90 to 2.0, 100 to 2.5)
            Terrain.ROLLING -> mapOf(70 to 1.8, 80 to 2.0, 90 to 2.0, 100 to 2.5)
            Terrain.MOUNT -> mapOf(60 to 1.5, 70 to 1.5, 80 to 1.8, 90 to 1.8)
            Terrain.STEEP -> mapOf(60 to 1.5, 70 to 1.5, 80 to 1.8)
        })
        RoadCat.SEC -> one(when (t) {
            Terrain.FLAT -> mapOf(60 to 1.0, 70 to 1.5, 80 to 1.8)
            Terrain.ROLLING -> mapOf(50 to 1.0, 60 to 1.0, 70 to 1.5, 80 to 1.8)
            Terrain.MOUNT -> mapOf(40 to 0.5, 50 to 0.5, 60 to 1.0, 70 to 1.0)
            Terrain.STEEP -> mapOf(40 to 0.5, 50 to 0.5, 60 to 0.5)
        })
        RoadCat.TER -> one(when (t) {
            Terrain.FLAT -> mapOf(40 to 1.0)
            Terrain.ROLLING -> mapOf(30 to 0.5, 40 to 1.0)
            Terrain.MOUNT, Terrain.STEEP -> mapOf(20 to 0.5, 30 to 0.5, 40 to 0.5)
        })
    }

    private fun one(m: Map<Int, Double>) = m.mapValues { it.value to null }

    /** Las velocidades de diseño de tramo (VTR) que la norma usa para [cat] en [t]. */
    fun vtr(cat: RoadCat, t: Terrain): IntRange = widthRow(cat, t).keys.let { it.min()..it.max() }

    /** Ancho de calzada recomendado (m); nulo si [v] no es una VTR de la norma para esa vía. */
    fun laneWidth(cat: RoadCat, t: Terrain, v: Int): Double? = widthRow(cat, t)[v]

    /** Ancho de berma recomendado (m; en dos calzadas, la derecha y la izquierda). */
    fun berm(cat: RoadCat, t: Terrain, v: Int): Pair<Double, Double?>? = bermRow(cat, t)[v]

    /** Tabla 2.6: distancia de visibilidad de parada en tramos a nivel (m) según la velocidad (km/h). */
    private val STOP = mapOf(20 to 20, 30 to 35, 40 to 50, 50 to 65, 60 to 85, 70 to 105, 80 to 130, 90 to 160, 100 to 185, 110 to 220,
        120 to 250, 130 to 285)
    fun stopDistance(v: Int): Int? = STOP[v]

    /** Metros que se recorren en [s] segundos a [v] km/h (las entretangencias de la norma van en segundos de recorrido). */
    fun meters(v: Int, s: Double) = v / 3.6 * s

    /** Lo que dice la revisión: [ok] verdadero (cumple), falso (no cumple) o nulo (dato para saber). */
    data class Check(val ok: Boolean?, val text: String)

    /**
     * Revisa [e] (un eje, una calzada o un andén) contra la norma para una vía [cat] en terreno [t] a [v] km/h. Supone que la
     * velocidad específica de cada curva es la del tramo (la norma la sube según las rectas de antes: tabla 2.2) y curvas circulares
     * sin espirales (las del esquema).
     */
    fun review(e: El, cat: RoadCat, t: Terrain, v: Int, unit: LenUnit = LenUnit.M): List<Check> {
        val out = ArrayList<Check>()
        val range = vtr(cat, t)
        out += if (v in range) Check(true, "${cat.label} en terreno ${t.label.lowercase()}: la norma usa de ${range.first} a ${range.last} km/h; " +
            "aquí, $v km/h.")
        else Check(false, "${cat.label} en terreno ${t.label.lowercase()}: la norma usa de ${range.first} a ${range.last} km/h, no $v km/h.")
        if (e.kind == Kind.ROAD) {
            laneWidth(cat, t, v)?.let { w ->
                val c = e.lanes * e.w
                val each = if (cat == RoadCat.PRIM2) " (cada calzada)" else ""
                out += Check(c + 1e-6 >= w, "Calzada de ${unit.fmt(c)}; la norma recomienda ${unit.fmt(w)}$each.")
            }
            berm(cat, t, v)?.let { (r, l) ->
                val want = if (l != null) "${unit.fmt(r)} a la derecha y ${unit.fmt(l)} a la izquierda" else unit.fmt(r) +
                    if (cat == RoadCat.TER) " (berma-cuneta)" else ""
                out += if (!e.berm) Check(false, "Sin bermas; la norma recomienda $want.")
                else Check(e.bw + 1e-6 >= r, "Bermas de ${unit.fmt(e.bw)}; la norma recomienda $want.")
            }
        }
        val rMin = minRadius(v, cat)
        val pts = Geom.clean(e.pts)
        val curves = if (e.r > 0) Curves.list(pts, e.r) else emptyList()
        val byI = curves.associateBy { it.i }
        if (rMin == null) out += Check(null, "La tabla de radios mínimos (peralte máximo ${cat.emax} %) no trae $v km/h: van de " +
            "${speeds(cat).first()} a ${speeds(cat).last()} km/h.")
        else out += Check(null, "Radio mínimo a $v km/h con peralte máximo de ${cat.emax} %: $rMin m (tablas 3.2 y 3.3; " +
            "fricción ${friction(v, cat)}). Se usa solo cuando no cabe uno mayor.")
        // Los PI: cada vértice de en medio que cambia de dirección.
        var k = 0.0
        for (i in 1 until pts.size - 1) {
            val u = pts[i] - pts[i - 1]; val w = pts[i + 1] - pts[i]
            val d = Math.toDegrees(atan2(u.x * w.y - u.y * w.x, u.x * w.x + u.y * w.y))
            k += u.len()
            if (abs(d) < 0.01) continue
            val where = "PI $i (${Geom.abscisa(e.k0 + k)}, deflexión ${Geom.num(abs(d), 1)}° a la ${if (d > 0) "izquierda" else "derecha"})"
            val c = byI[i]
            when {
                rMin == null -> if (c != null) out += Check(null, "$where: radio ${unit.fmt(c.r, 1)}.")
                c == null -> {
                    val need = rMin * tan(Math.toRadians(abs(d)) / 2)
                    out += Check(false, "$where sin curva: necesita un radio de al menos $rMin m (tangente de ${unit.fmt(need)}).")
                }
                c.r + 1e-6 < rMin -> out += Check(false, "$where: radio de ${unit.fmt(c.r, 1)}, menor que el mínimo de $rMin m" +
                    (if (c.r + 1e-6 < e.r) " (con ${unit.fmt(e.r, 1)} no cabe entre los PI vecinos)" else "") + ".")
                else -> out += Check(true, "$where: radio de ${unit.fmt(c.r, 1)}, largo de curva ${unit.fmt(c.len, 1)}.")
            }
        }
        // Entretangencias: la recta que queda entre dos curvas seguidas (sección 3.4, curvas circulares sin espirales).
        for (j in 0 until curves.size - 1) {
            val a = curves[j]; val b = curves[j + 1]
            if (b.i != a.i + 1) continue
            val straight = (b.pi - a.pi).len() - a.t - b.t
            val same = (a.delta > 0) == (b.delta > 0)
            val need = meters(v, if (same) 15.0 else 5.0)
            val what = if (same) "del mismo sentido (15 s de recorrido)" else "de sentido contrario (5 s de recorrido más la transición del peralte)"
            out += Check(straight + 1e-6 >= need, "Entre los PI ${a.i} y ${b.i} quedan ${unit.fmt(max(0.0, straight), 1)} de recta; para curvas $what " +
                "la norma pide ${unit.fmt(need, 1)}." + if (same && straight < need) " Mejor una sola curva." else "")
        }
        // Rectas muy largas: la norma no recomienda pasar de 15 veces la velocidad (m).
        val long = 15.0 * v
        val path = if (e.r > 0) Curves.path(pts, curves) else pts
        for (i in 1 until pts.size) {
            val l = (pts[i] - pts[i - 1]).len() - (byI[i - 1]?.t ?: 0.0) - (byI[i]?.t ?: 0.0)
            if (l > long) out += Check(false, "La recta del tramo ${i - 1}–$i mide ${unit.fmt(l, 0)}; la norma recomienda no pasar de 15 × $v = " +
                "${unit.fmt(long, 0)}.")
        }
        stopDistance(v)?.let { out += Check(null, "Distancia de visibilidad de parada a $v km/h (en tramo a nivel): $it m (tabla 2.6).") }
        out += Check(null, "Peralte máximo: ${cat.emax} %. Bombeo en recta: 2 % en concreto o asfalto; 2 a 3 % en mezcla con terminadora o " +
            "riegos; 2 a 4 % en tierra o grava (tabla 5.3).")
        out += Check(null, "Con espirales de transición: parámetro A no mayor que 1,1 × R, disloque de al menos 0,25 m, ángulo de la espiral " +
            "de al menos 3°, y entre espirales un arco circular de al menos 2 s de recorrido; curvas del mismo sentido con 5 s de recta y de " +
            "sentido contrario sin recta.")
        out += Check(null, "Pendiente longitudinal mínima: 0,5 % (0,3 % en terreno plano), para el drenaje.")
        out += Check(null, "Largo total con curvas: ${unit.fmt(Geom.length(path), 1)}. Fuente: $SOURCE. Es una ayuda: el diseño se revisa con " +
            "el manual vigente y lo firma un ingeniero.")
        return out
    }
}
