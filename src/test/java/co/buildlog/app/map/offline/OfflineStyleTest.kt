package co.buildlog.app.map.offline

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Mapas sin internet (tarea 1.11): el estilo Liberty armado para leer las zonas descargadas, y qué fondo se usa. Un Liberty
 * de muestra, recortado a mano (el real lo baja tools/mapas/recortar.py), y rutas de archivo falsas.
 */
class OfflineStyleTest {
    private val liberty = """{"version":8,"name":"Liberty","center":[0,0],"zoom":1,"bearing":0,"pitch":0,
        "sources":{
          "ne2_shaded":{"type":"raster","tiles":["https://tiles.openfreemap.org/natural_earth/ne2sr/{z}/{x}/{y}.png"],"maxzoom":6,"tileSize":256},
          "openmaptiles":{"type":"vector","url":"https://tiles.openfreemap.org/planet"}},
        "sprite":"https://tiles.openfreemap.org/sprites/ofm_f384/ofm",
        "glyphs":"https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf",
        "layers":[
          {"id":"background","type":"background","paint":{"background-color":"#f8f4f0"}},
          {"id":"natural_earth","type":"raster","source":"ne2_shaded","maxzoom":6},
          {"id":"water","type":"fill","source":"openmaptiles","source-layer":"water"},
          {"id":"road_minor","type":"line","source":"openmaptiles","source-layer":"transportation","minzoom":13},
          {"id":"label_country","type":"symbol","source":"openmaptiles","source-layer":"place","maxzoom":7,"layout":{"text-font":["Noto Sans Bold"]}},
          {"id":"label_city","type":"symbol","source":"openmaptiles","source-layer":"place","maxzoom":16,"layout":{"text-font":["Noto Sans Regular"]}}
        ]}"""

    private val dir = "/data/user/0/co.buildlog.app/files/mapas/"
    private val barranquilla = Local("barranquilla", dir + "barranquilla-aaaaaaaaaaaa.pmtiles", Box(-74.95, 10.85, -74.72, 11.10), 14)
    private val bogota = Local("bogota", dir + "bogota-012345678901.pmtiles", Box(-74.23, 4.46, -73.99, 4.84), 14)
    private val atlantico = Local("atlantico", dir + "atlantico-bbbbbbbbbbbb.pmtiles", Box(-75.28, 10.26, -74.70, 11.11), 14)
    private val colombia = Local("colombia", dir + "colombia-cccccccccccc.pmtiles", Box(-79.1, -4.3, -66.8, 13.5), 8)

    private fun build(vararg zs: Local) = JSONObject(OfflineStyle.build(liberty, zs.toList()))
    private fun ids(s: JSONObject): List<String> { val a = s.getJSONArray("layers"); return (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
    private fun layer(s: JSONObject, id: String): JSONObject { val a = s.getJSONArray("layers"); return (0 until a.length()).map { a.getJSONObject(it) }.first { it.getString("id") == id } }

    @Test fun uri_pmtilesDeArchivo() {
        assertEquals("pmtiles://file:///data/user/0/co.buildlog.app/files/mapas/barranquilla-aaaaaaaaaaaa.pmtiles", OfflineStyle.uri(barranquilla.path))
    }

    @Test fun estilo_unaZona_fuenteLocalLetrasEIconosDelApk() {
        val s = build(barranquilla)
        val src = s.getJSONObject("sources")
        assertEquals(listOf("zona-barranquilla"), src.keys().asSequence().toList())
        assertEquals("vector", src.getJSONObject("zona-barranquilla").getString("type"))
        assertEquals(OfflineStyle.uri(barranquilla.path), src.getJSONObject("zona-barranquilla").getString("url"))
        assertEquals("asset://mapa/fuentes/{fontstack}/{range}.pbf", s.getString("glyphs"))
        assertEquals("asset://mapa/sprites/ofm", s.getString("sprite"))
        // El relieve de internet (ne2_shaded) no está sin internet: se quita con su capa.
        assertEquals(listOf("background", "water@barranquilla", "road_minor@barranquilla", "label_country@barranquilla", "label_city@barranquilla"), ids(s))
        assertEquals("zona-barranquilla", layer(s, "water@barranquilla").getString("source"))
        assertEquals("water", layer(s, "water@barranquilla").getString("source-layer"))
        assertEquals(13, layer(s, "road_minor@barranquilla").getInt("minzoom"))
        // Sin la vista de fábrica del estilo: no debe mover el mapa al cambiar de fondo.
        for (k in listOf("center", "zoom", "bearing", "pitch")) assertFalse(k, s.has(k))
        // Nada del estilo apunta a internet.
        assertFalse(s.toString().contains("http"))
    }

    @Test fun estilo_dosZonas_cadaCapaSeguidaPorZona() {
        val s = build(barranquilla, bogota)
        assertEquals(setOf("zona-barranquilla", "zona-bogota"), s.getJSONObject("sources").keys().asSequence().toSet())
        // Orden del estilo por capa (agua de todas, luego vías de todas, luego nombres): los nombres quedan siempre encima.
        // Dentro de cada capa, la zona más grande primero (Bogotá).
        assertEquals(listOf("background", "water@bogota", "water@barranquilla", "road_minor@bogota", "road_minor@barranquilla",
            "label_country@bogota", "label_country@barranquilla", "label_city@bogota", "label_city@barranquilla"), ids(s))
    }

    @Test fun estilo_zonaDentroDeOtraSobra() {
        // Barranquilla queda dentro del Atlántico, con el mismo detalle: se dibuja una sola vez (la del departamento).
        val s = build(barranquilla, atlantico)
        assertEquals(listOf("zona-atlantico"), s.getJSONObject("sources").keys().asSequence().toList())
    }

    @Test fun estilo_baseDeColombiaDeLejosYZonasDeCerca() {
        val s = build(colombia, barranquilla)
        // La base (hasta zoom 8) se ve hasta el 9; la zona desde el 9: nunca se dibujan las dos en el mismo sitio.
        assertEquals(9, layer(s, "water@colombia").getInt("maxzoom"))
        assertEquals(9, layer(s, "water@barranquilla").getInt("minzoom"))
        assertEquals(7, layer(s, "label_country@colombia").getInt("maxzoom"))  // ya era menor
        assertEquals(13, layer(s, "road_minor@barranquilla").getInt("minzoom")) // ya era mayor
        // Capas que quedarían sin ningún zoom se quitan: las vías menores (desde 13) en la base y los países (hasta 7) en la zona.
        assertFalse(ids(s).contains("road_minor@colombia"))
        assertFalse(ids(s).contains("label_country@barranquilla"))
        // La base va debajo dentro de cada capa.
        assertTrue(ids(s).indexOf("water@colombia") < ids(s).indexOf("water@barranquilla"))
    }

    @Test fun estilo_soloLaBase_seVeEnTodosLosZoom() {
        val s = build(colombia)
        assertFalse(layer(s, "water@colombia").has("maxzoom"))
        assertTrue(ids(s).contains("road_minor@colombia"))
    }

    @Test fun estilo_spriteEnLista() {
        val raw = JSONObject(liberty).put("sprite", JSONArray("""[{"id":"ofm","url":"https://tiles.openfreemap.org/sprites/ofm_f384/ofm"}]""")).toString()
        val s = JSONObject(OfflineStyle.build(raw, listOf(barranquilla)))
        val sp = s.getJSONArray("sprite").getJSONObject(0)
        assertEquals("ofm", sp.getString("id"))
        assertEquals("asset://mapa/sprites/ofm", sp.getString("url"))
    }

    // ---------- qué fondo se usa ----------
    private val zonas = listOf(colombia, barranquilla)
    private fun pick(net: Boolean, ready: Boolean = true, zs: List<Local> = zonas, lat: Double? = null, lon: Double? = null, zoom: Double? = null) =
        OfflineStyle.pick(net, ready, zs, lat, lon, zoom)

    @Test fun fondo_sinLosRecursosDelApk_comoHoy() {
        assertEquals(Background.ONLINE, pick(net = true, ready = false, lat = 10.96, lon = -74.8))
        assertEquals(Background.PLAIN, pick(net = false, ready = false))
    }

    @Test fun fondo_sinZonas_comoHoy() {
        assertEquals(Background.ONLINE, pick(net = true, zs = emptyList()))
        assertEquals(Background.PLAIN, pick(net = false, zs = emptyList()))
    }

    @Test fun fondo_sinInternet_lasZonas() {
        assertEquals(Background.ZONES, pick(net = false))
        assertEquals(Background.ZONES, pick(net = false, lat = 4.6, lon = -74.08, zoom = 16.0))  // aunque se mire fuera de ellas
    }

    @Test fun fondo_conInternet_laZonaDondeLaHayYElMapaEnLineaFuera() {
        // Sin saber dónde (esquema o cámara recién abiertos): el de internet, como hoy.
        assertEquals(Background.ONLINE, pick(net = true))
        // Dentro de Barranquilla y de cerca: la zona descargada (no gasta datos).
        assertEquals(Background.ZONES, pick(net = true, lat = 10.96, lon = -74.8, zoom = 16.0))
        assertEquals(Background.ZONES, pick(net = true, lat = 10.96, lon = -74.8))
        // En Bogotá, que no está descargada: el de internet.
        assertEquals(Background.ONLINE, pick(net = true, lat = 4.6, lon = -74.08, zoom = 16.0))
        // De lejos, la ciudad sola no llena la pantalla: el de internet.
        assertEquals(Background.ONLINE, pick(net = true, zs = listOf(barranquilla), lat = 10.96, lon = -74.8, zoom = 7.0))
    }

    @Test fun fondo_conInternet_laBaseSoloDeLejos() {
        val base = listOf(colombia)
        assertEquals(Background.ZONES, pick(net = true, zs = base, lat = 4.6, lon = -74.08, zoom = 6.0))
        assertEquals(Background.ONLINE, pick(net = true, zs = base, lat = 4.6, lon = -74.08, zoom = 12.0))
        // Sin decir el zoom se supone de cerca (esquema, minimapa de la cámara): la base no sirve ahí.
        assertEquals(Background.ONLINE, pick(net = true, zs = base, lat = 4.6, lon = -74.08))
    }
}
