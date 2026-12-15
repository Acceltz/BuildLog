package co.buildlog.app.sketch

import android.content.Context
import co.buildlog.app.GroupE
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * El eje del proyecto (0.23): los ejes (alineamientos con abscisado) de los planos EMITIDOS del proyecto, en la revisión emitida
 * (no el borrador que se esté dibujando). De aquí salen la abscisa calculada con el GPS («Usar K12+338» en Editar texto, «Calcular
 * con el GPS» en la cámara), el eje con sus abscisas en el mapa y el buscar «K12+340» del mapa. Solo planos sobre el mapa
 * ([Sketch.geo]): los de metros locales no se pueden poner bajo el GPS.
 *
 * Lo puro (sin Android) se prueba en el PC (`EjeProyectoTest`); [load] lee los planos del teléfono.
 */
object ProjectAxis {
    /** Distancia máxima al eje (m) para dar una abscisa con el GPS: más lejos, el punto no está sobre la vía. */
    const val MAX_OFF = 60.0

    /** Un eje: de qué plano y revisión, su nombre, su abscisa inicial [k0], sus puntos (con las curvas) en el sistema [crs]. */
    data class Axis(val planId: String, val plan: String, val rev: Int, val name: String, val k0: Double, val pts: List<P>, val crs: Crs) {
        /** Largo del eje (m). */
        val length: Double get() = pts.zipWithNext().sumOf { (a, b) -> (b - a).len() }
        /** Abscisa del final. */
        val kEnd: Double get() = k0 + length
    }

    /** Dónde cae un punto: abscisa [k] (m), distancia al eje [off] (m; positiva a la izquierda), sobre [axis]. */
    data class Station(val k: Double, val off: Double, val axis: Axis) {
        /** «K12+338»: redondeada al metro, como se escribe en obra. */
        val label: String get() = Geom.abscisa(k.roundToLong().toDouble())
        /** «costado izquierdo» o «costado derecho» (mirando hacia donde crecen las abscisas); vacío si va casi sobre el eje (< 1 m). */
        val side: String get() = when { abs(off) < 1.0 -> ""; off > 0 -> "costado izquierdo"; else -> "costado derecho" }
    }

    /**
     * Los ejes de los planos de [sketches] que son del proyecto [groupId] ([belongs]), están emitidos, no en la papelera y van
     * sobre el mapa. [issuedOf] da la revisión emitida (la copia congelada); si no está, se usa el plano mismo cuando no tiene
     * cambios sin emitir. Los ejes sin largo se saltan. Orden: el plano emitido más reciente primero.
     */
    fun axes(sketches: List<Sketch>, groupId: Long, belongs: (Sketch) -> Boolean = { it.groupId == groupId },
             issuedOf: (Sketch) -> Sketch? = { null }): List<Axis> =
        sketches.asSequence()
            .filter { it.deletedAt == 0L && it.issued != null && belongs(it) }
            .sortedByDescending { it.issued?.at ?: 0L }
            .mapNotNull { s -> (issuedOf(s) ?: s.takeIf { !PlanIssue.isDraft(it) })?.let { s to it } }
            .filter { (_, r) -> r.geo }
            .flatMap { (s, r) ->
                r.els.asSequence().filter { it.kind == Kind.AXIS }.mapNotNull { a ->
                    val pts = Curves.of(a)
                    if (pts.size < 2 || pts.zipWithNext().sumOf { (p, q) -> (q - p).len() } < 1e-6) null
                    else Axis(s.id, s.title, s.issued?.rev ?: 0, a.name, a.k0, pts, r.crs)
                }
            }.toList()

    /** Los ejes del proyecto [groupId], leídos de los planos del teléfono (hacerlo fuera del hilo de la pantalla). */
    fun load(c: Context, groupId: Long, groups: List<GroupE>): List<Axis> =
        axes(SketchStore.list(c), groupId, belongs = { SketchLinks.belongs(it, groupId, groups) },
            issuedOf = { s -> s.issued?.rev?.let { SketchStore.revision(c, s.id, it) } })

    /**
     * La abscisa del punto [lat], [lon] (grados) sobre el eje más cercano de [axes]: solo si cae entre el comienzo y el final del
     * eje y a menos de [maxOff] m de él. Nula si no hay ejes o el punto queda lejos de todos.
     */
    fun station(axes: List<Axis>, lat: Double, lon: Double, maxOff: Double = MAX_OFF): Station? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        return axes.mapNotNull { a ->
            val en = Proj.forward(a.crs, lat, lon)
            Geom.chainage(a.pts, a.k0, P(en[0], en[1]))?.takeIf { it.within && abs(it.off) <= maxOff }?.let { Station(it.k, it.off, a) }
        }.minByOrNull { abs(it.off) }
    }

    /** El punto (E, N en el sistema del eje) en la abscisa [k] de [axis]; nulo si [k] cae fuera del eje. */
    fun pointAt(axis: Axis, k: Double): P? {
        if (!k.isFinite() || k < axis.k0 - 1e-6) return null
        var acc = axis.k0
        for ((a, b) in axis.pts.zipWithNext()) {
            val l = (b - a).len()
            if (k <= acc + l + 1e-6) return if (l < 1e-9) a else a + (b - a) * ((k - acc) / l).coerceIn(0.0, 1.0)
            acc += l
        }
        return null
    }

    /** Latitud y longitud de la abscisa [k] de [axis]; nula si cae fuera del eje. */
    fun latLonAt(axis: Axis, k: Double): DoubleArray? = pointAt(axis, k)?.let { Proj.inverse(axis.crs, it.x, it.y) }

    /** El eje de [axes] que tiene la abscisa [k] (el primero, en el orden de [axes]); nulo si ninguno la tiene. */
    fun find(axes: List<Axis>, k: Double): Axis? = axes.firstOrNull { k >= it.k0 - 1e-6 && k <= it.kEnd + 1e-6 }

    /**
     * Las abscisas para rotular el eje en el mapa: cada [every] m (las redondas: K12+300, K12+400…), sin la del comienzo ni la del
     * final si quedan a menos de un cuarto de [every] de ellas, más el comienzo y el final. A lo sumo [max] (si son más, se espacian).
     */
    fun ticks(axis: Axis, every: Double = 100.0, max: Int = 200): List<Double> {
        val step = if (every > 0) every else 100.0
        val out = mutableListOf(axis.k0)
        var k = (floor(axis.k0 / step) + 1) * step
        while (k < axis.kEnd - step / 4) {
            if (k - axis.k0 >= step / 4) out += k
            k += step
        }
        out += axis.kEnd
        if (out.size <= max) return out
        val n = (out.size + max - 1) / max
        return out.filterIndexed { i, _ -> i % n == 0 || i == out.lastIndex }
    }

    /** Los puntos del eje en latitud y longitud, para dibujarlo en el mapa. */
    fun latLons(axis: Axis): List<DoubleArray> = axis.pts.map { Proj.inverse(axis.crs, it.x, it.y) }
}
