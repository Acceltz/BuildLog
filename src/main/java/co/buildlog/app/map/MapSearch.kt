package co.buildlog.app.map

import co.buildlog.app.TeamRules
import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.ProjectAxis
import kotlin.math.abs

/**
 * «Buscar abscisa, dirección o foto» del Mapa (0.23). Esto es lo puro (sin Android; `MapaBuscarTest`): lo que se escribe es una
 * abscisa («K12+340», «12+340») o un texto. La dirección la busca el propio teléfono ([android.location.Geocoder]) desde la pantalla,
 * solo cuando aquí no se encontró nada.
 */
object MapSearch {
    /** Lo más que sale en la lista de fotos. */
    const val MAX = 50
    /** Sin eje: la foto con la abscisa más cercana vale hasta esta distancia (m). */
    const val NEAR = 50.0

    sealed class Result {
        /** La abscisa cae sobre un eje del proyecto: ir a ese punto y marcarlo. */
        data class OnAxis(val label: String, val lat: Double, val lon: Double, val axis: ProjectAxis.Axis) : Result()
        /** Fotos que responden (la lista; la más cercana o la exacta primero en una abscisa). */
        data class Photos(val pins: List<Pin>, val byStation: Boolean) : Result()
        /** Nada encontrado; [abscisa]: lo escrito era una abscisa; [empty]: no se escribió nada. */
        data class Nada(val abscisa: Boolean, val empty: Boolean = false) : Result()
    }

    /** Una abscisa con su «+» («K12+340», «12+340», «k 12 + 340,5»). Un número suelto no: ese es texto («340»). */
    private val ABSCISA = Regex("^[Kk]?\\s*\\d+\\s*\\+\\s*\\d+(?:[.,]\\d+)?$")

    /** La abscisa (m) que dice [q], o nula si [q] no es una abscisa. */
    fun abscisa(q: String): Double? = q.trim().takeIf { ABSCISA.matches(it) }?.let { Geom.parseAbscisa(it) }

    /** Lo que se escribe sin tildes ni mayúsculas ni espacios de más. */
    fun fold(s: String): String = TeamRules.norm(s)

    /**
     * Busca [q] entre los [pins] ([ejes] del proyecto escogido: con ellos, una abscisa va al punto del eje). Sin eje (o si la abscisa
     * cae fuera de él), las fotos con esa abscisa escrita: las exactas o, si no hay, la más cercana a [NEAR] m o menos.
     */
    fun search(q: String, pins: List<Pin>, ejes: List<ProjectAxis.Axis> = emptyList(), folded: List<String>? = null): Result {
        val t = q.trim()
        if (t.isEmpty()) return Result.Nada(false, empty = true)
        val k = abscisa(t)
        if (k != null) {
            ProjectAxis.find(ejes, k)?.let { a ->
                val ll = ProjectAxis.latLonAt(a, k)
                if (ll != null) return Result.OnAxis(Geom.abscisa(k), ll[0], ll[1], a)
            }
            val near = byStation(pins, k)
            return if (near.isEmpty()) Result.Nada(true) else Result.Photos(near, true)
        }
        val words = fold(t).split(' ').filter { it.isNotEmpty() }
        // [folded]: el texto de cada foto ya normalizado ([foldAll]), para no repetirlo en cada búsqueda (con miles de fotos pesa).
        val useIdx = folded != null && folded.size == pins.size
        val hits = pins.asSequence().filterIndexed { i, p ->
            val hay = if (useIdx) folded!![i] else foldPin(p)
            words.all { it in hay }
        }.sortedByDescending { it.takenAt }.take(MAX).toList()
        return if (hits.isEmpty()) Result.Nada(false) else Result.Photos(hits, false)
    }

    /** El texto que se busca de una foto, sin tildes ni mayúsculas. */
    fun foldPin(p: Pin): String = fold(listOf(p.title, p.note, p.station, p.report.orEmpty()).joinToString(" "))

    /** [foldPin] de todas, en el mismo orden (hacerlo fuera del hilo de la pantalla). */
    fun foldAll(pins: List<Pin>): List<String> = pins.map { foldPin(it) }

    /** Las fotos con la abscisa [k] escrita (a menos de medio metro) o, si ninguna, las que están a [NEAR] m o menos, la más cercana primero. */
    fun byStation(pins: List<Pin>, k: Double): List<Pin> {
        val with = pins.mapNotNull { p -> Geom.parseAbscisa(p.station)?.takeIf { p.station.contains('+') }?.let { p to abs(it - k) } }
        val exact = with.filter { it.second < 0.5 }
        val use = if (exact.isNotEmpty()) exact else with.filter { it.second <= NEAR }.sortedBy { it.second }
        return use.map { it.first }.take(MAX)
    }
}
