package co.buildlog.app.map.offline

import org.junit.Assert.*
import org.junit.Test

/** Mapas sin internet (tarea 1.11): el catálogo zonas.json, su filtro de búsqueda y los recuadros. Datos inventados. */
class ZoneCatalogTest {
    private val base = "https://github.com/Acceltz/BuildLog/releases/download/mapas/zonas.json"
    private val sha1 = "a".repeat(64)
    private val sha2 = "0123456789abcdef".repeat(4)
    private fun zone(id: String, name: String, place: String, box: String, url: String, sha: String = sha1, bytes: Long = 8_100_000,
                     words: String = "", zoom: String = "[0,14]") =
        """{"id":"$id","nombre":"$name","lugar":"$place","buscar":"$words","recuadro":$box,"zoom":$zoom,"bytes":$bytes,
           "sha256":"$sha","datos":"2026-11-22","url":"$url"}"""

    private val json = """{"version":1,"generado":"2026-12-13T12:00:00Z","zonas":[
        ${zone("barranquilla", "Barranquilla y su área metropolitana", "Atlántico", "[-74.95,10.85,-74.72,11.10]",
            "barranquilla-20261122.pmtiles", words = "Soledad Malambo Puerto Colombia")},
        ${zone("bogota", "Bogotá", "Bogotá D.C.", "[-74.23,4.46,-73.99,4.84]", "https://example.org/x/bogota.pmtiles", sha = sha2, bytes = 17_000_000)},
        ${zone("atlantico", "Atlántico (departamento)", "Atlántico", "[-75.28,10.26,-74.70,11.11]", "atlantico.pmtiles",
            words = "Barranquilla Sabanalarga")},
        ${zone("colombia", "Colombia (vista general)", "Colombia", "[-79.1,-4.3,-66.8,13.5]", "colombia.pmtiles", zoom = "[0,8]")},
        ${zone("Mala", "Id con mayúscula", "X", "[-75,10,-74,11]", "m.pmtiles")},
        ${zone("../x", "Id con ruta", "X", "[-75,10,-74,11]", "m.pmtiles")},
        ${zone("sinsha", "Huella corta", "X", "[-75,10,-74,11]", "m.pmtiles", sha = "abc")},
        ${zone("alreves", "Recuadro al revés", "X", "[-74,10,-75,11]", "m.pmtiles")},
        ${zone("vacia", "Sin tamaño", "X", "[-75,10,-74,11]", "m.pmtiles", bytes = 0)},
        ${zone("http", "Sin https", "X", "[-75,10,-74,11]", "http://example.org/m.pmtiles")},
        ${zone("zoomraro", "Zoom imposible", "X", "[-75,10,-74,11]", "m.pmtiles", zoom = "[0,30]")},
        {"id":"incompleta","nombre":"Le faltan datos"}
    ]}"""

    @Test fun catalogo_leeLasZonasBuenas() {
        val c = Zones.parse(json, base)!!
        assertEquals("2026-12-13T12:00:00Z", c.made)
        assertEquals(listOf("barranquilla", "bogota", "atlantico", "colombia"), c.zones.map { it.id })
        val b = c.zones[0]
        assertEquals("Barranquilla y su área metropolitana", b.name)
        assertEquals("Atlántico", b.place)
        assertEquals(Box(-74.95, 10.85, -74.72, 11.10), b.box)
        assertEquals(0, b.minZoom); assertEquals(14, b.maxZoom)
        assertEquals(8_100_000L, b.bytes)
        assertEquals(sha1, b.sha256)
        assertEquals("2026-11-22", b.dataDate)
        assertEquals(8, c.zones[3].maxZoom)
    }

    @Test fun catalogo_direccionRelativaSeResuelveJuntoAlCatalogo() {
        val c = Zones.parse(json, base)!!
        assertEquals("https://github.com/Acceltz/BuildLog/releases/download/mapas/barranquilla-20261122.pmtiles", c.zones[0].url)
        assertEquals("https://example.org/x/bogota.pmtiles", c.zones[1].url)
    }

    @Test fun catalogo_queNoEsCatalogoDaNulo() {
        assertNull(Zones.parse("basura", base))
        assertNull(Zones.parse("{}", base))
        assertNull(Zones.parse("[1,2]", base))
        assertEquals(0, Zones.parse("""{"generado":"x","zonas":[]}""", base)!!.zones.size)
    }

    @Test fun catalogo_idaYVueltaComoJson() {
        val z = Zones.parse(json, base)!!.zones[0]
        assertEquals(z, Zones.fromJson(Zones.toJson(z), base))
    }

    @Test fun catalogo_elMasNuevoGana() {
        val viejo = Zones.parse("""{"generado":"2026-12-01T00:00:00Z","zonas":[]}""", base)!!
        val nuevo = Zones.parse(json, base)!!
        assertSame(nuevo, Zones.newer(viejo, nuevo))
        assertSame(nuevo, Zones.newer(nuevo, viejo))
        assertSame(viejo, Zones.newer(viejo, null))
        assertSame(nuevo, Zones.newer(null, nuevo))
        assertNull(Zones.newer(null, null))
    }

    @Test fun filtro_sinTildesNiMayusculas() {
        val zs = Zones.parse(json, base)!!.zones
        assertEquals(listOf("bogota"), Zones.filter(zs, "bogota").map { it.id })
        assertEquals(listOf("bogota"), Zones.filter(zs, "  BOGOTÁ ").map { it.id })
        assertEquals(listOf("barranquilla", "atlantico"), Zones.filter(zs, "atlantico").map { it.id })
        assertEquals(listOf("barranquilla"), Zones.filter(zs, "soledad").map { it.id })
        // Todas las palabras deben estar: «barranquilla área» solo es la zona de Barranquilla.
        assertEquals(listOf("barranquilla"), Zones.filter(zs, "barranquilla area").map { it.id })
        assertEquals(emptyList<String>(), Zones.filter(zs, "medellin").map { it.id })
    }

    @Test fun filtro_vacioDaTodas() {
        val zs = Zones.parse(json, base)!!.zones
        assertEquals(zs, Zones.filter(zs, ""))
        assertEquals(zs, Zones.filter(zs, "   "))
    }

    @Test fun recuadro_contienePuntosYRecuadros() {
        val b = Box(-74.95, 10.85, -74.72, 11.10)
        assertTrue(b.contains(10.96, -74.80))   // centro de Barranquilla (lat, lon)
        assertFalse(b.contains(4.6, -74.08))    // Bogotá
        assertTrue(b.contains(10.85, -74.95))   // en el borde cuenta
        val atl = Box(-75.28, 10.26, -74.70, 11.11)
        assertTrue(atl.contains(b))
        assertFalse(b.contains(atl))
    }
}
