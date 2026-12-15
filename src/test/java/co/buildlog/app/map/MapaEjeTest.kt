package co.buildlog.app.map

import co.buildlog.app.*
import co.buildlog.app.photos.ShotE
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Proj
import co.buildlog.app.sketch.ProjectAxis
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 0.23, Mapa: el eje con sus abscisas en GeoJSON, y los puntos con el borde del hallazgo. */
class MapaEjeTest {
    private val crs = Proj.NATIONAL
    private val o = Proj.forward(crs, 4.60, -74.08).let { P(it[0], it[1]) }
    private val axis = ProjectAxis.Axis("p1", "Plano", 1, "Eje \"Calle\" 5", 12000.0, listOf(o, P(o.x + 1000.0, o.y)), crs)

    @Test fun lineaDelEje() {
        val j = JSONObject(MapAxisJson.lines(listOf(axis)))
        val f = j.getJSONArray("features").getJSONObject(0)
        assertEquals("LineString", f.getJSONObject("geometry").getString("type"))
        val c = f.getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(2, c.length())
        // [longitud, latitud]: el comienzo está donde se puso el eje.
        assertEquals(-74.08, c.getJSONArray(0).getDouble(0), 1e-4)
        assertEquals(4.60, c.getJSONArray(0).getDouble(1), 1e-4)
        assertEquals("Eje \"Calle\" 5", f.getJSONObject("properties").getString("name")) // las comillas no rompen el JSON
        assertEquals(0, JSONObject(MapAxisJson.lines(emptyList())).getJSONArray("features").length())
    }

    @Test fun rotulosCada100mYCada500mDeLejos() {
        val j = JSONObject(MapAxisJson.labels(listOf(axis)))
        val fs = j.getJSONArray("features")
        val textos = (0 until fs.length()).map { fs.getJSONObject(it).getJSONObject("properties").getString("t") }
        assertEquals(listOf("K12+000", "K12+100", "K12+200", "K12+300", "K12+400", "K12+500", "K12+600", "K12+700", "K12+800", "K12+900", "K13+000"), textos)
        val lejos = (0 until fs.length()).filter { fs.getJSONObject(it).getJSONObject("properties").getInt("far") == 1 }.map { textos[it] }
        assertEquals(listOf("K12+000", "K12+500", "K13+000"), lejos) // comienzo, final y los múltiplos de 500
        // El rótulo de K12+500 está 500 m al este del comienzo.
        val p = fs.getJSONObject(5).getJSONObject("geometry").getJSONArray("coordinates")
        val esperado = ProjectAxis.latLonAt(axis, 12500.0)!!
        assertEquals(esperado[1], p.getDouble(0), 1e-6); assertEquals(esperado[0], p.getDouble(1), 1e-6)
    }

    // ---- puntos con el borde del hallazgo
    private val groups = listOf(GroupE(id = 1, name = "Obra", createdAt = 0))
    private val reports = listOf(ReportE(id = 10, groupId = 1, title = "Informe", createdAt = 0, tags = "OBRA,SST"))
    private fun foto(id: Long, status: String = "", parent: Long = 0, before: Long = 0, station: String = "") =
        ItemE(id = id, reportId = 10, position = id.toInt(), type = "photo", title = "F$id", lat = 4.6 + id / 1000.0, lon = -74.08, createdAt = id,
            status = status, parentId = parent, beforeId = before, station = station)

    @Test fun hallazgoEsPuntoConBorde() {
        val items = listOf(foto(1), foto(2, Finding.OPEN), foto(3, Finding.PROGRESS), foto(4, Finding.CLOSED), foto(5, parent = 77))
        // El texto 77 es un hallazgo con fotos (no está entre las fotos): la foto 5 cuelga de él.
        val rows = listOf(ProjectStats.FindingRow(1, 2, 0, Finding.OPEN, ""), ProjectStats.FindingRow(1, 3, 0, Finding.PROGRESS, ""),
            ProjectStats.FindingRow(1, 4, 0, Finding.CLOSED, ""), ProjectStats.FindingRow(1, 77, 0, Finding.OPEN, ""))
        val pins = MapPins.pins(items, reports, groups, emptyList(), emptyMap(), MapPins.findingStatus(rows))
        assertEquals(listOf("", Finding.OPEN, Finding.PROGRESS, Finding.CLOSED, Finding.OPEN), pins.map { it.status })
        assertEquals(listOf(false, true, true, true, true), pins.map { it.finding })
        val fs = JSONObject(MapPins.geoJson(pins)).getJSONArray("features")
        val estados = (0 until fs.length()).map { fs.getJSONObject(it).getJSONObject("properties").optString("s", "-") }
        assertEquals(listOf("-", "ABIERTO", "EN_PROCESO", "CERRADO", "ABIERTO"), estados)
        // Lo de siempre sigue: «n» (su lugar) y «r» (está en un informe).
        assertEquals(3, fs.getJSONObject(3).getJSONObject("properties").getInt("n"))
        assertEquals(1, fs.getJSONObject(0).getJSONObject("properties").getInt("r"))
    }

    @Test fun elSeguimientoDaElEstadoAlDia() {
        // La foto 2 (abierta) tiene un seguimiento, la 3, ya cerrado: las dos puntas valen «cerrado».
        val rows = listOf(ProjectStats.FindingRow(1, 2, 0, Finding.OPEN, ""), ProjectStats.FindingRow(1, 3, 2, Finding.CLOSED, ""))
        val st = MapPins.findingStatus(rows)
        assertEquals(Finding.CLOSED, st[2L]); assertEquals(Finding.CLOSED, st[3L])
        // Una cadena que se cierra sobre sí misma no cuelga el mapa.
        val raro = MapPins.findingStatus(listOf(ProjectStats.FindingRow(1, 1, 2, Finding.OPEN, ""), ProjectStats.FindingRow(1, 2, 1, Finding.CLOSED, "")))
        assertEquals(2, raro.size)
    }

    @Test fun lasFotosDeDcimTambienTienenDatos() {
        val shot = ShotE(id = 1, uri = "content://m/1", folder = "Obra", name = "a.jpg", takenAt = 5, lat = 4.6, lon = -74.0, station = " K12+340 ", note = "nota", title = "Toma")
        val p = MapPins.pins(emptyList(), reports, groups, listOf(shot), emptyMap()).single()
        assertEquals("K12+340", p.station); assertEquals("nota", p.note); assertEquals(1L, p.groupId); assertFalse(p.finding)
    }

    @Test fun tarjeta() {
        val tz = java.util.TimeZone.getTimeZone("America/Bogota")
        val t = java.util.GregorianCalendar(tz).apply { set(2026, 11, 14, 7, 52, 0) }.timeInMillis
        val p = Pin("i1", 4.6, -74.0, t, "Excavación zapata Z-1", "Obra", "Obra", 10, 1)
        assertEquals("K12+340 · 14 dic 7:52", MapPins.cardTitle(p, "K12+340", now = t + 1000, tz = tz))
        assertEquals("14 dic 7:52", MapPins.cardTitle(p, "", now = t + 1000, tz = tz))
        assertEquals("Informe Obra · Excavación zapata Z-1", MapPins.cardLine(p))
        assertEquals("Proyecto Obra", MapPins.cardLine(p.copy(report = null, title = "")))
    }
}
