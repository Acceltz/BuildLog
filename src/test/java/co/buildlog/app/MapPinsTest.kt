package co.buildlog.app

import co.buildlog.app.map.MapPins
import co.buildlog.app.photos.ShotE
import org.junit.Assert.*
import org.junit.Test

/** Modo Mapa (2.7): qué fotos salen en el mapa, sin repetir, y cómo se nombran; el mapa de un informe y a qué informe va su imagen. */
class MapPinsTest {
    private val groups = listOf(GroupE(id = 1, name = "Obra Cra 9", createdAt = 0), GroupE(id = 2, name = "Puente", createdAt = 0))
    private val reports = listOf(ReportE(id = 10, groupId = 1, title = "Informe semanal", createdAt = 0),
        ReportE(id = 11, groupId = 2, title = "Visita", createdAt = 0))
    private fun photo(id: Long, report: Long, lat: Double?, lon: Double?, type: String = "photo") =
        ItemE(id = id, reportId = report, position = id.toInt(), type = type, title = "Foto $id", lat = lat, lon = lon, createdAt = id * 1000)
    private val items = listOf(
        photo(1, 10, 4.6, -74.08),
        photo(2, 10, null, null), // sin GPS en el informe
        photo(3, 10, 4.7, -74.1, type = "text"), // no es foto
        photo(4, 11, 0.0, 0.0), // GPS vacío (0, 0)
        photo(5, 99, 4.61, -74.09), // su informe está en la papelera (no está en la lista)
        photo(6, 11, 95.0, -74.0), // coordenada imposible
    )
    private fun shot(id: Long, folder: String, lat: Double?, itemId: Long = 0) =
        ShotE(id = id, uri = "content://m/$id", folder = folder, name = "f$id.jpg", takenAt = id, lat = lat, lon = lat?.let { -74.0 }, itemId = itemId, title = "Toma $id")
    private val shots = listOf(
        shot(1, "Obra Cra 9", 4.6, itemId = 1), // ya sale como foto del informe 1
        shot(2, "Obra Cra 9", 4.62, itemId = 2), // en el informe, que no tiene su GPS: sale con su informe
        shot(3, "obra cra 9", 4.63), // sin informe, en la subcarpeta de la carpeta «Obra Cra 9»
        shot(4, "Sin proyecto", 4.64),
        shot(5, "Puente", null), // sin GPS
        shot(6, "Nueva", 4.65, itemId = 5), // su informe está en la papelera: sale solo con su proyecto
    )
    private val dropbox = mapOf(1L to "PROYECTO CRA 9")
    private val pins = MapPins.pins(items, reports, groups, shots, dropbox)

    @Test fun puntos_soloFotosConGpsYSinRepetir() {
        assertEquals(listOf("i1", "s2:content://m/2", "s3:content://m/3", "s4:content://m/4", "s6:content://m/6"), pins.map { it.key })
    }

    @Test fun nombres_informeCarpetaYDropbox() {
        val (i1, s2, s3, s4, s6) = pins
        assertEquals("Informe Informe semanal · Proyecto Obra Cra 9 · Dropbox: PROYECTO CRA 9", MapPins.place(i1))
        assertEquals(1L, i1.itemId); assertEquals(10L, i1.reportId); assertNull(i1.uri)
        assertEquals("Informe Informe semanal · Proyecto Obra Cra 9 · Dropbox: PROYECTO CRA 9", MapPins.place(s2))
        assertEquals(2L, s2.itemId); assertEquals("content://m/2", s2.uri)
        // Sin informe: su carpeta (la de la app si se escribe igual), y sin Dropbox (solo se suben los informes).
        assertEquals("Proyecto Obra Cra 9", MapPins.place(s3))
        assertEquals("Proyecto Sin proyecto", MapPins.place(s4))
        assertEquals("Proyecto Nueva", MapPins.place(s6))
        assertEquals(0L, s6.reportId); assertEquals(0L, s6.itemId)
        assertEquals("Foto 1", i1.title); assertEquals("Toma 3", s3.title)
    }

    @Test fun hora_esLaDeLaToma() {
        // Etapa 3: la foto del informe que salió de la cámara de BuildLog lleva la hora en que se tomó (la de su fila de DCIM), no la
        // de cuando entró al informe; la que no tiene fila (de la galería), la de cuando entró.
        val i1 = pins.single { it.key == "i1" }
        assertEquals(1L, i1.takenAt) // su toma (shot 1), no createdAt = 1000
        val sola = MapPins.pins(items, reports, groups, emptyList(), dropbox).single { it.key == "i1" }
        assertEquals(1000L, sola.takenAt)
        // Una toma sin hora no la cambia.
        val sinHora = MapPins.pins(items, reports, groups, listOf(shots[0].copy(takenAt = 0)), dropbox).single { it.key == "i1" }
        assertEquals(1000L, sinHora.takenAt)
    }

    @Test fun filtros_porProyecto() {
        assertEquals(listOf("Nueva", "Obra Cra 9", "Sin proyecto"), MapPins.projects(pins))
        assertEquals(3, MapPins.filter(pins, "obra cra 9").size)
        assertEquals(pins, MapPins.filter(pins, ""))
    }

    @Test fun mapaDeUnInforme_soloSusFotos() {
        // Informe 10: su foto con GPS y la de DCIM/BuildLog que se le agregó (su foto en el informe quedó sin GPS).
        assertEquals(listOf("i1", "s2:content://m/2"), MapPins.ofReport(pins, 10).map { it.key })
        // Informe 11: sus fotos no tienen GPS válido.
        assertEquals(emptyList<Any>(), MapPins.ofReport(pins, 11))
        // 0 = sin informe: nada (las fotos sueltas de DCIM/BuildLog no son de ningún informe).
        assertEquals(emptyList<Any>(), MapPins.ofReport(pins, 0))
    }

    @Test fun informesParaLaImagenDelMapa() {
        val rs = listOf(ReportE(id = 20, groupId = 1, title = "Viejo", createdAt = 100),
            ReportE(id = 21, groupId = 2, title = "Nuevo", createdAt = 300),
            ReportE(id = 22, groupId = 1, title = "Cerrado", createdAt = 400, closedAt = 500),
            ReportE(id = 23, groupId = 1, title = "Medio", createdAt = 200),
            ReportE(id = 24, groupId = 3, title = "Carpeta en la papelera", createdAt = 600),
            ReportE(id = 25, groupId = 2, title = "En la papelera", createdAt = 700, deletedAt = 800))
        val gs = groups + GroupE(id = 3, name = "Borrada", createdAt = 0, deletedAt = 1)
        // Abiertos, lo más reciente primero, con el nombre de su carpeta.
        assertEquals(listOf("Nuevo" to "Puente", "Medio" to "Obra Cra 9", "Viejo" to "Obra Cra 9"),
            MapPins.reportChoices(rs, gs).map { it.first.title to it.second })
        // Con el filtro de proyecto del mapa, primero los de esa carpeta (escrita como sea).
        assertEquals(listOf("Medio", "Viejo", "Nuevo"), MapPins.reportChoices(rs, gs, "OBRA cra 9").map { it.first.title })
        assertEquals(emptyList<Any>(), MapPins.reportChoices(emptyList(), gs))
    }

    @Test fun recuadro_yGeoJson() {
        assertNull(MapPins.bounds(emptyList()))
        assertArrayEquals(doubleArrayOf(4.6, -74.08, 4.65, -74.0), MapPins.bounds(pins)!!, 1e-9)
        assertEquals("{\"type\":\"FeatureCollection\",\"features\":[" +
            "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[-74.08,4.6]},\"properties\":{\"n\":0,\"r\":1}}," +
            "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[-74.0,4.63]},\"properties\":{\"n\":1,\"r\":0}}]}",
            MapPins.geoJson(listOf(pins[0], pins[2])))
        assertEquals("{\"type\":\"FeatureCollection\",\"features\":[]}", MapPins.geoJson(emptyList()))
    }
}
