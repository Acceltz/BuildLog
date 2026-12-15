package co.buildlog.app.map

import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.ProjectAxis

/** El eje del proyecto en GeoJSON para el mapa (0.23): la línea y los rótulos «K12+300». Sin Android: se prueba en el PC. */
object MapAxisJson {
    /** Cada cuántos metros va un rótulo, y de cuántos en cuántos cuando el mapa se ve de lejos. */
    const val EVERY = 100.0
    const val FAR_EVERY = 500.0

    private fun num(d: Double) = "%.7f".format(java.util.Locale.US, d)

    /** Las líneas de [axes] (una por eje), con las coordenadas [lon, lat]. */
    fun lines(axes: List<ProjectAxis.Axis>): String = axes.joinToString(",", "{\"type\":\"FeatureCollection\",\"features\":[", "]}") { a ->
        val c = ProjectAxis.latLons(a).joinToString(",") { "[${num(it[1])},${num(it[0])}]" }
        "{\"type\":\"Feature\",\"geometry\":{\"type\":\"LineString\",\"coordinates\":[$c]},\"properties\":{\"name\":${quote(a.name)}}}"
    }

    /**
     * Los rótulos: un punto por abscisa de [ProjectAxis.ticks] (cada [EVERY] m), con «t» = el texto y «far» = 1 en el comienzo, el final
     * y las que caen en múltiplos de [FAR_EVERY] (las que quedan cuando se ve de lejos).
     */
    fun labels(axes: List<ProjectAxis.Axis>): String {
        val feats = ArrayList<String>()
        for (a in axes) {
            val ticks = ProjectAxis.ticks(a, EVERY)
            for ((i, k) in ticks.withIndex()) {
                val ll = ProjectAxis.latLonAt(a, k) ?: continue
                val far = i == 0 || i == ticks.lastIndex || k % FAR_EVERY == 0.0
                feats += "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[${num(ll[1])},${num(ll[0])}]}," +
                    "\"properties\":{\"t\":${quote(Geom.abscisa(Math.round(k).toDouble()))},\"far\":${if (far) 1 else 0}}}"
            }
        }
        return feats.joinToString(",", "{\"type\":\"FeatureCollection\",\"features\":[", "]}")
    }

    private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ") + "\""
}
