package co.buildlog.app.map.offline

import org.json.JSONArray
import org.json.JSONObject

/** El fondo que se pone: el de internet (OpenFreeMap), el de las zonas descargadas o el liso (sin datos de mapa). */
enum class Background { ONLINE, ZONES, PLAIN }

/** Una zona descargada, como la necesita el estilo: su archivo .pmtiles, su recuadro y hasta qué zoom trae datos. */
data class Local(val id: String, val path: String, val box: Box, val maxZoom: Int)

/**
 * El estilo Liberty (el mismo de internet) armado para leer las zonas descargadas, y la regla de qué fondo usar.
 *
 * **Decisión (tarea 1.11), lo más sencillo que funciona con varias zonas y con internet a ratos:** un mapa usa un solo fondo a
 * la vez, nunca una mezcla de internet y zonas en el mismo estilo (se bajarían las dos cosas y se dibujaría dos veces).
 * - Sin internet: las zonas descargadas, todas juntas en un estilo (cada capa de Liberty una vez por zona). Fuera de ellas
 *   el mapa queda liso, con los puntos encima.
 * - Con internet: la zona descargada si se mira dentro de ella y de cerca (no gasta datos y carga al instante); si no, el
 *   mapa de internet, como hoy. El modo Mapa vuelve a elegir cada vez que el mapa se detiene ([pick]).
 * - Una zona dentro de otra con el mismo detalle (Barranquilla dentro del Atlántico) sobra y no se dibuja.
 * - La base de Colombia (zoom bajo) se ve de lejos, hasta su zoom; las zonas, de ahí para adentro. Nunca se dibujan las dos
 *   en el mismo sitio y zoom.
 * - Sin los recursos del APK (estilo, letras e íconos en assets/mapa) o sin zonas: como hoy (internet o liso).
 */
object OfflineStyle {
    /** Letras (glifos) y dibujos (sprites) del mapa, dentro del APK (los baja tools/mapas/recortar.py). */
    const val GLYPHS = "asset://mapa/fuentes/{fontstack}/{range}.pbf"
    const val SPRITES = "asset://mapa/sprites/"
    /** Las zonas de una ciudad traen datos hasta el zoom 14 (como OpenFreeMap); con menos, es una base para ver de lejos. */
    const val DETAIL = 14
    /** Con internet, una ciudad se prefiere desde este zoom: más lejos no alcanza a llenar la pantalla. */
    const val NEAR = 11.0
    /** Zoom que se supone cuando no se sabe (el esquema y el minimapa de la cámara se ven de cerca). */
    private const val CLOSE = 16.0

    /** Dirección de MapLibre para un .pmtiles del teléfono. */
    fun uri(path: String): String = "pmtiles://file://$path"

    /** Qué fondo usar. [ready]: el APK trae el estilo, las letras y los íconos. [lat]/[lon]: dónde se mira; [zoom]: qué tan cerca. */
    fun pick(net: Boolean, ready: Boolean, zones: List<Local>, lat: Double?, lon: Double?, zoom: Double?): Background {
        if (!ready || zones.isEmpty()) return if (net) Background.ONLINE else Background.PLAIN
        if (!net) return Background.ZONES
        if (lat == null || lon == null) return Background.ONLINE
        val z = zoom ?: CLOSE
        val serves = zones.any { it.box.contains(lat, lon) && (if (it.maxZoom >= DETAIL) z >= NEAR else z <= it.maxZoom) }
        return if (serves) Background.ZONES else Background.ONLINE
    }

    /** El estilo para [zones], a partir de [raw] (Liberty tal como lo da OpenFreeMap). */
    fun build(raw: String, zones: List<Local>): String {
        val s = JSONObject(raw)
        for (k in listOf("center", "zoom", "bearing", "pitch")) s.remove(k)
        s.put("glyphs", GLYPHS)
        when (val sp = s.opt("sprite")) {
            is String -> s.put("sprite", SPRITES + last(sp))
            is JSONArray -> for (k in 0 until sp.length()) sp.optJSONObject(k)?.let { it.put("url", SPRITES + last(it.optString("url"))) }
        }
        // La fuente de datos del mapa (la vectorial de OpenMapTiles); las demás (relieve de internet) se quitan con sus capas.
        val src = s.getJSONObject("sources")
        val main = if (src.has("openmaptiles")) "openmaptiles" else src.keys().asSequence().first { src.getJSONObject(it).optString("type") == "vector" }
        val use = keep(zones)
        val top = use.maxOfOrNull { it.maxZoom } ?: DETAIL
        val bases = use.filter { it.maxZoom < top }
        val cut = if (bases.isNotEmpty() && bases.size < use.size) bases.maxOf { it.maxZoom } + 1 else null
        val sources = JSONObject()
        for (z in use) sources.put(source(z), JSONObject().put("type", "vector").put("url", uri(z.path)))
        s.put("sources", sources)
        val out = JSONArray()
        val layers = s.getJSONArray("layers")
        for (k in 0 until layers.length()) {
            val l = layers.getJSONObject(k)
            val from = l.optString("source", "")
            if (from.isEmpty()) { out.put(l); continue }
            if (from != main) continue
            for (z in use) {
                val c = JSONObject(l.toString()).put("id", l.getString("id") + "@" + z.id).put("source", source(z))
                if (cut != null) {
                    if (z.maxZoom < top) c.put("maxzoom", minOf(l.optDouble("maxzoom", 24.0), cut.toDouble()).let(::num))
                    else c.put("minzoom", maxOf(l.optDouble("minzoom", 0.0), cut.toDouble()).let(::num))
                    if (c.optDouble("minzoom", 0.0) >= c.optDouble("maxzoom", 24.0)) continue
                }
                out.put(c)
            }
        }
        s.put("layers", out)
        return s.toString()
    }

    private fun source(z: Local) = "zona-" + z.id
    private fun last(url: String) = url.substringAfterLast('/')
    /** Zoom entero como entero en el JSON («9», no «9.0»). */
    private fun num(d: Double): Number = if (d == Math.floor(d)) d.toInt() else d

    /** Sin las zonas que quedan dentro de otra con igual o más detalle; la más grande primero (queda debajo). */
    private fun keep(zones: List<Local>): List<Local> {
        val kept = zones.filterIndexed { i, z ->
            zones.withIndex().none { (j, o) -> j != i && o.maxZoom >= z.maxZoom && o.box.contains(z.box) && (o.box != z.box || o.maxZoom > z.maxZoom || j < i) }
        }
        return kept.sortedWith(compareBy<Local> { it.maxZoom }.thenByDescending { it.box.size })
    }
}
