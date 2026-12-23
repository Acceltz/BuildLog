package co.buildlog.app.sketch

import android.content.Context
import co.buildlog.app.GroupE
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.landxml.LandAxes
import co.buildlog.app.sketch.landxml.LxAlignment
import co.buildlog.app.sketch.landxml.StaEq
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * El eje del proyecto (0.23): los ejes (alineamientos con abscisado) de los planos EMITIDOS del proyecto, en la revisión emitida
 * (no el borrador que se esté dibujando). De aquí salen la abscisa calculada con el GPS («Usar K12+338» en Editar texto, «Calcular
 * con el GPS» en la cámara), el eje con sus abscisas en el mapa y el buscar «K12+340» del mapa. Solo planos sobre el mapa
 * ([Sketch.geo]): los de metros locales no se pueden poner bajo el GPS.
 *
 * 0.25.0: también los ejes de los planos LandXML del proyecto, emitidos o no ([LandAxes]), con sus ecuaciones de abscisa: las
 * abscisas que entran y salen de aquí ([Station.k], [pointAt], [find], [ticks]) son las que se MUESTRAN; la interna (la distancia
 * por el eje desde [Axis.k0]) solo en [Station.internal].
 *
 * Lo puro (sin Android) se prueba en el PC (`EjeProyectoTest`); [load] lee los planos del teléfono.
 */
object ProjectAxis {
    /** Distancia máxima al eje (m) para dar una abscisa con el GPS: más lejos, el punto no está sobre la vía. */
    const val MAX_OFF = 60.0

    /**
     * Un eje: de qué plano y revisión, su nombre, su abscisa inicial [k0] (interna), sus puntos (con las curvas) en el sistema [crs].
     * De un plano LandXML (0.25.0): [eqs] sus ecuaciones de abscisa; [lx] el eje tal como viene en el archivo (con perfiles y
     * secciones, en las coordenadas del archivo); [file] el archivo guardado del plano y [fit] cómo pasa al sistema [crs];
     * [warnings] los avisos al leer el archivo (topes, partes dañadas: que una lista de ejes cortada no pase callada). En los ejes de
     * los esquemas van vacíos y todo da lo mismo que antes.
     */
    data class Axis(val planId: String, val plan: String, val rev: Int, val name: String, val k0: Double, val pts: List<P>, val crs: Crs,
                    val eqs: List<StaEq> = emptyList(), val lx: LxAlignment? = null, val file: String? = null, val fit: Fit? = null,
                    val warnings: List<String> = emptyList(), val roles: Map<String, co.buildlog.app.sketch.landxml.SurfRole> = emptyMap(),
                    val edits: List<co.buildlog.app.sketch.landxml.LandEdit> = emptyList()) {
        /** El eje del LandXML y cómo pasa al sistema del esquema; nulo en los ejes de los esquemas. */
        private val land: Pair<LxAlignment, Fit>? get() = if (lx != null && fit != null) lx to fit else null
        /** Largo del eje (m): el del archivo en un LandXML (las abscisas son de ahí, aunque el plano se haya ubicado con otra escala). */
        val length: Double get() = land?.first?.length ?: pts.zipWithNext().sumOf { (a, b) -> (b - a).len() }
        /** Abscisa (la que se muestra) del final. */
        val kEnd: Double get() = shown(k0 + length)

        /** La abscisa que se muestra para la interna [internal] (con las ecuaciones de abscisa; sin ellas, la misma). */
        fun shown(internal: Double): Double = if (eqs.isEmpty()) internal else eq().shown(internal)

        /** La abscisa interna de la que se muestra [k] (la primera, con ecuaciones hacia atrás); nula si no cae en el eje. */
        fun internalOf(k: Double): Double? {
            if (!k.isFinite()) return null
            if (eqs.isEmpty()) return k.takeIf { it >= k0 - 1e-6 && it <= k0 + length + 1e-6 }
            return eq().internalOf(k)
        }

        /** Para las cuentas de las ecuaciones: las de [LxAlignment] (el contrato del LandXML), con el largo de este eje. */
        private fun eq() = lx?.takeIf { it.staStart == k0 && it.eqs == eqs }
            ?: LxAlignment(name, "", k0, land?.first?.pts ?: pts, eqs, emptyList(), emptyList())

        /** Dónde cae [p] (en el sistema [crs]): sobre los puntos del archivo si es de un LandXML; si no, sobre [pts]. */
        internal fun chainage(p: P): Geom.Chainage? {
            val l = land ?: return Geom.chainage(pts, k0, p)
            return Geom.chainage(l.first.pts, k0, l.second.inverse(p))
        }

        /** El punto (en el sistema [crs]) en la abscisa INTERNA [internal]; nulo fuera del eje. */
        internal fun pointAtInternal(internal: Double): P? {
            val l = land
            val walk = l?.first?.pts ?: pts
            var acc = k0
            for ((a, b) in walk.zipWithNext()) {
                val d = (b - a).len()
                if (internal <= acc + d + 1e-6) {
                    val q = if (d < 1e-9) a else a + (b - a) * ((internal - acc) / d).coerceIn(0.0, 1.0)
                    return if (l == null) q else l.second.map(q)
                }
                acc += d
            }
            return null
        }
    }

    /**
     * Dónde cae un punto: abscisa [k] (m; la que se MUESTRA, con las ecuaciones de abscisa del eje), distancia al eje [off] (m;
     * positiva a la izquierda), sobre [axis]; [internal] la abscisa interna (la misma sin ecuaciones).
     */
    data class Station(val k: Double, val off: Double, val axis: Axis, val internal: Double = k) {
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

    /**
     * Los ejes del proyecto [groupId], leídos de los planos del teléfono (hacerlo fuera del hilo de la pantalla): los de los planos
     * emitidos y, con [land], después, los de los planos LandXML del proyecto, emitidos o no ([LandAxes]; el mapa no los usa).
     * [skip]: el archivo de un plano que no se lee (el del plano abierto, cuyos ejes ya están en memoria). [cancelled] corta la
     * lectura de los LandXML (`{ !isActive }`: quien la pidió ya no la necesita).
     */
    fun load(c: Context, groupId: Long, groups: List<GroupE>, land: Boolean = true, skip: String? = null,
             cancelled: () -> Boolean = { false }): List<Axis> {
        val all = SketchStore.list(c)
        val belongs = { s: Sketch -> SketchLinks.belongs(s, groupId, groups) }
        val issued = axes(all, groupId, belongs = belongs, issuedOf = { s -> s.issued?.rev?.let { SketchStore.revision(c, s.id, it) } })
        return if (land) issued + LandAxes.load(c, all.filter { skip == null || it.base?.file != skip }, belongs, cancelled) else issued
    }

    /**
     * La abscisa del punto [lat], [lon] (grados) sobre el eje más cercano de [axes]: solo si cae entre el comienzo y el final del
     * eje y a menos de [maxOff] m de él. Nula si no hay ejes o el punto queda lejos de todos.
     */
    fun station(axes: List<Axis>, lat: Double, lon: Double, maxOff: Double = MAX_OFF): Station? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        return axes.mapNotNull { a ->
            val en = Proj.forward(a.crs, lat, lon)
            a.chainage(P(en[0], en[1]))?.takeIf { it.within && abs(it.off) <= maxOff }?.let { Station(a.shown(it.k), it.off, a, it.k) }
        }.minByOrNull { abs(it.off) }
    }

    /** El punto (E, N en el sistema del eje) en la abscisa [k] (la que se muestra) de [axis]; nulo si [k] cae fuera del eje. */
    fun pointAt(axis: Axis, k: Double): P? {
        if (!k.isFinite()) return null
        if (axis.eqs.isEmpty() && axis.lx == null) {
            // Ejes de los esquemas: lo de siempre.
            if (k < axis.k0 - 1e-6) return null
            return axis.pointAtInternal(k)
        }
        return axis.internalOf(k)?.let { axis.pointAtInternal(it) }
    }

    /** Latitud y longitud de la abscisa [k] de [axis]; nula si cae fuera del eje. */
    fun latLonAt(axis: Axis, k: Double): DoubleArray? = pointAt(axis, k)?.let { Proj.inverse(axis.crs, it.x, it.y) }

    /** El eje de [axes] que tiene la abscisa [k] (la que se muestra; el primero, en el orden de [axes]); nulo si ninguno la tiene. */
    fun find(axes: List<Axis>, k: Double): Axis? = axes.firstOrNull {
        if (it.eqs.isEmpty()) k >= it.k0 - 1e-6 && k <= it.kEnd + 1e-6 else it.internalOf(k) != null
    }

    /**
     * Las abscisas para rotular el eje en el mapa: cada [every] m (las redondas: K12+300, K12+400…), sin la del comienzo ni la del
     * final si quedan a menos de un cuarto de [every] de ellas, más el comienzo y el final. A lo sumo [max] (si son más, se espacian).
     * Con ecuaciones de abscisa (0.25.0), las que se muestran, tramo por tramo (cada ecuación empieza un tramo con su abscisa); una
     * redonda que se repite por una ecuación hacia atrás sale una vez (la primera).
     */
    fun ticks(axis: Axis, every: Double = 100.0, max: Int = 200): List<Double> {
        val step = if (every > 0) every else 100.0
        val out = if (axis.eqs.isEmpty()) ticksOf(axis.k0, axis.kEnd, step)
        else {
            val end = axis.k0 + axis.length
            val from = listOf(axis.k0) + axis.eqs.map { it.internal }.filter { it > axis.k0 && it < end }
            val list = mutableListOf<Double>()
            for ((i, f) in from.withIndex()) {
                val to = if (i + 1 < from.size) from[i + 1] else end
                val a = axis.shown(f); val b = a + (to - f)
                // Solo las que caen en este tramo (con una ecuación hacia atrás, la misma abscisa sale en dos tramos).
                for (k in ticksOf(a, b, step)) {
                    if (i + 1 < from.size && k == b) continue
                    val back = axis.internalOf(k) ?: continue
                    if (back >= f - 1e-6 && back <= to + 1e-6 && list.none { abs(it - k) < 1e-6 }) list += k
                }
            }
            list
        }
        if (out.size <= max) return out
        val n = (out.size + max - 1) / max
        return out.filterIndexed { i, _ -> i % n == 0 || i == out.lastIndex }
    }

    /** El comienzo [a], las redondas cada [step] (sin las que quedan a menos de un cuarto de [step] de las puntas) y el final [b]. */
    private fun ticksOf(a: Double, b: Double, step: Double): MutableList<Double> {
        val out = mutableListOf(a)
        var k = (floor(a / step) + 1) * step
        while (k < b - step / 4) {
            if (k - a >= step / 4) out += k
            k += step
        }
        out += b
        return out
    }

    /** Los puntos del eje en latitud y longitud, para dibujarlo en el mapa. */
    fun latLons(axis: Axis): List<DoubleArray> = axis.pts.map { Proj.inverse(axis.crs, it.x, it.y) }
}
