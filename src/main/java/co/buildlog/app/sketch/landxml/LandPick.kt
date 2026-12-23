package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.Coords
import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.P
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong

/** Algo del diseño que se puede cambiar (0.29.0): por su nombre y, en una superficie, el punto [Surf.at], el área [Surf.shape] o toda. */
sealed class LandTarget {
    class Struct(val net: String, val name: String) : LandTarget()
    class Pipe(val net: String, val name: String) : LandTarget()
    class Point(val name: String, val at: P) : LandTarget()
    class Surf(val surface: Int?, val at: P? = null, val shape: List<P>? = null) : LandTarget()
}

/**
 * Lo que se toca en un plano de LandXML (0.25.0): un pozo, un tubo o un punto, con sus datos. Primero los pozos (dentro de su
 * círculo o cerca); si no, el tubo o el punto más cercano. Lo que el archivo no trae no sale.
 */
object LandPick {
    /** Lo tocado: [title] («Pozo PZ-3»), [rows] pares (dato, valor ya con sus unidades) y [at] dónde está (coordenadas del archivo). */
    /** [axis]: si es un eje, cuál de [LandData.alignments] (para abrir su perfil y sus secciones). [edit]: lo que se puede cambiar. */
    class Hit(val title: String, val rows: List<Pair<String, String>>, val at: P, val axis: Int? = null, val edit: LandTarget? = null)

    /**
     * Lo de [data] a menos de [tol] (m, en coordenadas del archivo) de [p], solo en las capas que se ven ([visible], por el nombre
     * de [LandLayers]): primero pozos y estructuras; si no, el tubo o el punto más cercano. Nulo si no hay nada.
     */
    fun at(data: LandData, p: P, tol: Double, visible: (String) -> Boolean = { true }): Hit? {
        if (!LandDrawing.ok(p)) return null
        val t = if (tol.isFinite() && tol > 0) tol else 0.0
        if (data.structs.isNotEmpty() && visible(LandLayers.STRUCTS)) struct(data, p, t)?.let { return it }
        // Entre un tubo y un punto gana el más cercano al dedo (emulador 0.25.0: un punto tocado de lleno junto a un tubo abría el tubo).
        val pipe = if (data.pipes.isNotEmpty() && visible(LandLayers.PIPES)) pipe(data, p, t) else null
        val point = if (data.points.isNotEmpty() && visible(LandLayers.POINTS)) point(data, p, t) else null
        if (pipe == null || point == null) return pipe ?: point
        // Empate (un punto justo sobre el tubo): el tubo, como antes.
        return if (hypot(p.x - point.at.x, p.y - point.at.y) < hypot(p.x - pipe.at.x, p.y - pipe.at.y)) point else pipe
    }

    /** Un largo o una profundidad (coma decimal): «3,30 m». Nulo si no es un número de verdad. */
    private fun m(v: Double?): String? = v?.takeIf { it.isFinite() }?.let { Geom.num(it) + " m" }

    /**
     * Una cota como todas las de la vista del plano (con puntos de miles, como «Dónde estás» y la cota del terreno): «2.551,20 m».
     * Nula si no es un número de verdad (revisión final de la 0.25.0: aquí salía «2551,20 m»).
     */
    private fun elev(v: Double?): String? = v?.takeIf { it.isFinite() }?.let { Coords.meters(it) + " m" }

    private fun MutableList<Pair<String, String>>.row(k: String, v: String?) { if (!v.isNullOrBlank()) add(k to v) }

    private fun struct(data: LandData, p: P, tol: Double): Hit? {
        var best: LxStruct? = null; var bestD = Double.MAX_VALUE
        for (s in data.structs) {
            if (!LandDrawing.ok(s.at)) continue
            // Lo que falta para llegar a su borde (negativo adentro): gana el de más adentro o el más cercano.
            val d = hypot(p.x - s.at.x, p.y - s.at.y) - LandDrawing.radius(s)
            if (d <= tol && d < bestD) { best = s; bestD = d }
        }
        val s = best ?: return null
        val rows = ArrayList<Pair<String, String>>()
        rows.row("Cota de tapa", elev(s.rim))
        rows.row("Cota de fondo", elev(s.sump))
        val low = s.inverts.values.filter { it.isFinite() }.minOrNull()
        val bottom = low ?: s.sump?.takeIf { it.isFinite() }
        val rim = s.rim?.takeIf { it.isFinite() }
        if (rim != null && bottom != null) rows.row("Profundidad", m(rim - bottom))
        // Cada batea con su tubo: los que llegan, luego los que salen.
        val byName = data.pipes.associateBy { it.name }
        val inv = s.inverts.entries.filter { it.value.isFinite() }
        fun dir(name: String): Int { val q = byName[name] ?: return 2; return if (q.to == s.name) 0 else if (q.from == s.name) 1 else 2 }
        for ((name, z) in inv.sortedBy { dir(it.key) }) {
            val label = when (dir(name)) { 0 -> "Llega $name"; 1 -> "Sale $name"; else -> "Tubo $name" }
            rows.row(label.trim(), elev(z)?.let { "batea $it" })
        }
        rows.row("Tamaño", s.size?.takeIf { it.isFinite() && it > 0 }?.let { m(it) })
        rows.row("Red", s.network.trim())
        return Hit(title("Pozo", s.name), rows, s.at, edit = LandTarget.Struct(s.network, s.name).takeIf { s.name.isNotBlank() && (s.rim != null || s.sump != null || s.inverts.isNotEmpty()) && data.structs.count { it.network == s.network && it.name == s.name } == 1 })
    }

    private fun pipe(data: LandData, p: P, tol: Double): Hit? {
        var best: LxPipe? = null; var bestD = Double.MAX_VALUE; var bestAt = p
        for (q in data.pipes) {
            if (!LandDrawing.ok(q.a) || !LandDrawing.ok(q.b)) continue
            val c = closest(p, q.a, q.b)
            val d = hypot(p.x - c.x, p.y - c.y)
            if (d <= tol && d < bestD) { best = q; bestD = d; bestAt = c }
        }
        val q = best ?: return null
        val structs = data.structs.associateBy { it.name }
        val rows = ArrayList<Pair<String, String>>()
        rows.row("Diámetro", q.dia?.takeIf { it.isFinite() && it > 0 }?.let { if (it < 1.0) "${(it * 1000).roundToLong()} mm" else m(it) })
        rows.row("Material", q.material.trim())
        // La batea de cada punta: la del tubo o, si no la trae, la que dice su pozo.
        val invA = q.invA?.takeIf { it.isFinite() } ?: q.from?.let { structs[it]?.inverts?.get(q.name) }?.takeIf { it.isFinite() }
        val invB = q.invB?.takeIf { it.isFinite() } ?: q.to?.let { structs[it]?.inverts?.get(q.name) }?.takeIf { it.isFinite() }
        fun end(z: Double?, where: String?) = elev(z)?.let { if (where.isNullOrBlank()) it else "$it en $where" }
        rows.row("Batea al comienzo", end(invA, q.from))
        rows.row("Batea al final", end(invB, q.to))
        val len = hypot(q.b.x - q.a.x, q.b.y - q.a.y)
        val slope = q.slope?.takeIf { it.isFinite() } ?: if (invA != null && invB != null && len > 0.01) (invA - invB) / len else null
        rows.row("Pendiente", slope?.let { Geom.num(it * 100) + " %" })
        rows.row("Largo", m(len))
        rows.row("Red", q.network.trim())
        return Hit(title("Tubo", q.name), rows, bestAt, edit = LandTarget.Pipe(q.network, q.name).takeIf { q.name.isNotBlank() && (q.dia != null || q.invA != null || q.invB != null) && data.pipes.count { it.network == q.network && it.name == q.name } == 1 })
    }

    private fun point(data: LandData, p: P, tol: Double): Hit? {
        var best: LxPoint? = null; var bestD = Double.MAX_VALUE
        for (q in data.points) {
            if (!LandDrawing.ok(q.at)) continue
            val d = hypot(p.x - q.at.x, p.y - q.at.y)
            if (d <= tol && d < bestD) { best = q; bestD = d }
        }
        val q = best ?: return null
        val rows = ArrayList<Pair<String, String>>()
        rows.row("Código", q.code.trim())
        rows.row("Descripción", q.desc.trim())
        rows.row("Cota", elev(q.z))
        rows.row("Este", Coords.meters(q.at.x))
        rows.row("Norte", Coords.meters(q.at.y))
        return Hit(title("Punto", q.name), rows, q.at, edit = LandTarget.Point(q.name, q.at))
    }

    /** Un eje a menos de [tol] m de [p]: la abscisa del punto tocado, con su rasante y su terreno (0.28.0). */
    fun axis(data: LandData, p: P, tol: Double, visible: (String) -> Boolean = { true }): Hit? {
        if (!LandDrawing.ok(p) || !visible(LandLayers.AXES)) return null
        val (i, st) = data.alignments.withIndex().mapNotNull { (i, a) -> LandQuery.station(a, p)?.takeIf { abs(it.off) <= tol }?.let { i to it } }
            .minByOrNull { abs(it.second.off) } ?: return null
        val a = data.alignments[i]
        val rows = ArrayList<Pair<String, String>>()
        rows.row("Abscisa", Geom.abscisa(a.shown(st.internal).roundToLong().toDouble()))
        rows.row("Cota de rasante", elev(a.design()?.let { LandQuery.grade(it, st.internal) }))
        rows.row("Cota del terreno", elev(a.ground()?.let { LandQuery.groundAt(it, st.internal) }))
        rows.row("Largo del eje", m(a.length))
        return Hit(title("Eje", a.name), rows, p, i)
    }

    /** El borde de una parcela o una línea de rasgo a menos de [tol] m de [p] (0.28.0). */
    fun line(data: LandData, p: P, tol: Double, visible: (String) -> Boolean = { true }): Hit? {
        if (!LandDrawing.ok(p)) return null
        val parcels = visible(LandLayers.PARCELS); val lines = visible(LandLayers.LINES)
        var best: LxLine? = null; var bestD = Double.MAX_VALUE; var at = p
        for (q in data.lines) {
            if (!(if (q.parcel) parcels else lines)) continue
            for (k in 1 until q.pts.size) {
                val c = closest(p, q.pts[k - 1], q.pts[k]); val d = hypot(p.x - c.x, p.y - c.y)
                if (d <= tol && d < bestD) { best = q; bestD = d; at = c }
            }
        }
        val q = best ?: return null
        return Hit(title(if (q.parcel) "Parcela" else "Línea de rasgo", q.name), lineRows(q), at)
    }

    internal fun lineRows(q: LxLine): List<Pair<String, String>> {
        val rows = ArrayList<Pair<String, String>>()
        val len = (1 until q.pts.size).sumOf { (q.pts[it] - q.pts[it - 1]).len() }
        if (q.parcel) { rows.row("Área", LandVolume.shape(q.pts).takeIf { it.isFinite() && it > 0 }?.let { Coords.meters(it) + " m²" }); rows.row("Perímetro", m(len)) }
        else {
            rows.row("Largo", m(len))
            val z = q.z?.filter { it.isFinite() }.orEmpty()
            if (z.isNotEmpty()) rows.row("Cotas", "${elev(z.min())} a ${elev(z.max())}")
        }
        return rows
    }

    private fun title(what: String, name: String) = name.trim().let { if (it.isEmpty()) what else "$what $it" }

    /** El punto del tramo [a]–[b] más cercano a [p]. */
    private fun closest(p: P, a: P, b: P): P {
        val dx = b.x - a.x; val dy = b.y - a.y
        val l2 = dx * dx + dy * dy
        if (l2 <= 0) return a
        val f = (((p.x - a.x) * dx + (p.y - a.y) * dy) / l2).coerceIn(0.0, 1.0)
        return P(a.x + f * dx, a.y + f * dy)
    }
}
