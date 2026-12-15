package co.buildlog.app.map.offline

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.text.Normalizer

/** Recuadro en grados: oeste, sur, este, norte (el orden de `pmtiles extract --bbox`). */
data class Box(val west: Double, val south: Double, val east: Double, val north: Double) {
    fun contains(lat: Double, lon: Double): Boolean = lat in south..north && lon in west..east
    fun contains(o: Box): Boolean = o.west >= west && o.east <= east && o.south >= south && o.north <= north
    /** Para ordenar (más grande primero); no es un área real en km². */
    val size: Double get() = (east - west) * (north - south)
}

/**
 * Una zona del catálogo `zonas.json`: un paquete PMTiles recortado en el PC (tools/mapas/recortar.py).
 * [place] es la ciudad o el departamento y [words] otras palabras para el filtro (municipios vecinos). [url] ya resuelta.
 */
data class Zone(val id: String, val name: String, val place: String, val words: String, val box: Box, val minZoom: Int, val maxZoom: Int,
                val bytes: Long, val sha256: String, val dataDate: String, val url: String)

/** El catálogo: [made] es cuándo se armó (ISO 8601, para saber cuál es más nuevo). */
class Catalog(val made: String, val zones: List<Zone>)

/**
 * Lee y filtra el catálogo de zonas. Formato de `zonas.json` (lo escribe tools/mapas/recortar.py):
 * `{"version":1,"generado":"2026-12-13T12:00:00Z","zonas":[{"id":"barranquilla","nombre":"…","lugar":"Atlántico",
 * "buscar":"Soledad Malambo","recuadro":[oeste,sur,este,norte],"zoom":[0,14],"bytes":8100000,"sha256":"…","datos":"2026-11-22",
 * "url":"barranquilla-20261122.pmtiles"}]}`. La url puede ser relativa al catálogo. Una zona con datos malos se salta (no
 * tumba el catálogo): así se puede ampliar sin sacar versión de la app.
 */
object Zones {
    private val ID = Regex("^[a-z0-9][a-z0-9-]{0,39}$")
    private val SHA = Regex("^[0-9a-f]{64}$")
    /** GitHub admite archivos de hasta 2 GiB; nada de una zona debería acercarse. */
    private const val MAX_BYTES = 2L * 1024 * 1024 * 1024

    /** Nulo si [json] no es un catálogo. [base]: dirección del catálogo, para resolver las url relativas. */
    fun parse(json: String, base: String): Catalog? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val a = o.optJSONArray("zonas") ?: return null
        val zones = (0 until a.length()).mapNotNull { k -> a.optJSONObject(k)?.let { fromJson(it, base) } }.distinctBy { it.id }
        return Catalog(o.optString("generado"), zones)
    }

    /** Una zona desde su JSON; nula si le falta algo o tiene un dato imposible. */
    fun fromJson(o: JSONObject, base: String): Zone? = runCatching {
        val id = o.getString("id")
        val b = o.getJSONArray("recuadro")
        val box = Box(b.getDouble(0), b.getDouble(1), b.getDouble(2), b.getDouble(3))
        val zoom = o.optJSONArray("zoom")
        val minZ = zoom?.optInt(0, 0) ?: 0
        val maxZ = zoom?.optInt(1, 14) ?: 14
        val sha = o.getString("sha256").lowercase()
        val bytes = o.getLong("bytes")
        val url = URI(base).resolve(o.getString("url").trim()).toString()
        val ok = ID.matches(id) && SHA.matches(sha) && bytes in 1..MAX_BYTES && url.startsWith("https://") &&
            box.west < box.east && box.south < box.north && box.west >= -180 && box.east <= 180 && box.south >= -90 && box.north <= 90 &&
            minZ in 0..maxZ && maxZ <= 16
        if (!ok) null
        else Zone(id, o.getString("nombre").trim(), o.optString("lugar").trim(), o.optString("buscar").trim(), box, minZ, maxZ, bytes, sha,
            o.optString("datos").trim(), url)
    }.getOrNull()

    fun toJson(z: Zone): JSONObject = JSONObject()
        .put("id", z.id).put("nombre", z.name).put("lugar", z.place).put("buscar", z.words)
        .put("recuadro", JSONArray().put(z.box.west).put(z.box.south).put(z.box.east).put(z.box.north))
        .put("zoom", JSONArray().put(z.minZoom).put(z.maxZoom))
        .put("bytes", z.bytes).put("sha256", z.sha256).put("datos", z.dataDate).put("url", z.url)

    /** El catálogo más nuevo de los dos (el que trae la app o el bajado la última vez). */
    fun newer(a: Catalog?, b: Catalog?): Catalog? = when {
        a == null -> b
        b == null -> a
        b.made > a.made -> b
        else -> a
    }

    /** Zonas cuyo nombre, ciudad o departamento tienen todas las palabras de [query] (sin tildes ni mayúsculas). */
    fun filter(zones: List<Zone>, query: String): List<Zone> {
        val words = plain(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return zones
        return zones.filter { z -> val t = plain(z.name + " " + z.place + " " + z.words); words.all { t.contains(it) } }
    }

    private fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim()
}
