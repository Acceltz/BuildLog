package co.buildlog.app.sketch

import co.buildlog.app.Dorados
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.Date
import java.util.TimeZone

/**
 * Congela la salida completa de hoy (0.16.0) de las tres exportaciones del modo Esquema para dos esquemas fijos, uno local y
 * otro sobre el mapa en Origen Nacional (EPSG:9377): DXF R12 ([Dxf]), DXF 2013 con GEODATA ([Dxf2013]) y LandXML ([LandXml]).
 * Los dorados están en src/test/resources/dorados/esquema-*. DxfTest y GeoExportTest prueban la estructura; esta, que nada
 * cambie sin querer (una coordenada, un handle, el orden de las capas, el XML del sistema de coordenadas…).
 *
 * Se arma igual que SketchFiles (dibujo + marquilla), con lo que allí sale del teléfono fijado aquí: autor y fecha de la
 * marquilla (CompanyStore y Fmt.day de la última edición) y el nombre de la app en el LandXML (Updates.installedName). La fecha y
 * hora del LandXML (hoy `Date()`) van fijas y en hora de Colombia. Regenerar a propósito: `-Ddorados.actualizar=true`.
 */
class ExportDoradoTest {
    /** Calzada con eje y abscisado, andén, cota, punto, texto (con tilde y «%»), rectángulo girado y línea, en metros locales. */
    private val els = listOf(
        El(1, Kind.ROAD, listOf(P(0.0, 0.0), P(60.0, 0.0), P(100.0, 30.0)), "Calzada 1", w = 3.5, lanes = 2, berm = true, bw = 1.0, h = 1.0),
        El(2, Kind.AXIS, listOf(P(0.0, 0.0), P(60.0, 0.0), P(100.0, 30.0)), "Eje Calle 5", step = 20.0, k0 = 120.0, h = 1.0),
        El(3, Kind.WALK, listOf(P(0.0, 7.5), P(58.0, 7.5)), "Andén norte", w = 2.0, h = 1.0),
        El(4, Kind.DIM, listOf(P(0.0, -7.0), P(60.0, -7.0)), h = 0.5),
        El(5, Kind.POINT, listOf(P(30.0, 11.0)), "P1", h = 0.5),
        El(6, Kind.TEXT, listOf(P(40.0, -11.0)), "Pozo de inspección 50%", rot = 15.0, h = 1.0),
        El(7, Kind.RECT, listOf(P(85.0, -8.0)), "Caseta", w = 4.0, len = 6.0, rot = 30.0, h = 0.8),
        El(8, Kind.LINE, listOf(P(0.0, -14.0), P(20.0, -14.0))),
    )
    private val local = Sketch("dorado-local", "Esquema de prueba", "PROYECTO CRA 9", 1_765_000_000_000, 1_765_100_000_000, geo = false, els = els)
    /** El mismo dibujo sobre el mapa, en Este y Norte del Origen Nacional (con decimales). */
    private val mapa = local.copy(id = "dorado-mapa", title = "Acceso Cra 9", geo = true, epsg = 9377,
        els = els.map { it.moved(P(4_879_500.25, 2_070_100.5)) })

    private fun prims(s: Sketch) = Marquilla.withSheet(s, Marquilla.sheet(s, "Ing. Ana Pérez", "12/12/2026"))

    /** El R12 va en Windows-1252 (así lo escribe la app); se lee con esa página de códigos, no con la de [Dxf]. */
    private fun r12(s: Sketch): String = String(Dxf.bytes(prims(s)), charset("windows-1252"))

    /** Como SketchFiles.dxf: con el sistema de coordenadas solo sobre el mapa. */
    private fun dxf2013(s: Sketch): String = String(Dxf2013.bytes(prims(s), if (s.geo) Dxf2013.Geo(s.crs) else null), Charsets.UTF_8)

    private fun landXml(s: Sketch): String {
        val tz = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("America/Bogota"))
        try { return LandXml.write(s, Date(1_765_100_000_000), app = "BuildLog 0.16.0") } finally { TimeZone.setDefault(tz) }
    }

    /** El DXF va con \r\n en cada línea (el dorado se guarda con \n). */
    private fun crlf(name: String, text: String) = assertFalse("$name: salto de línea sin \\r", Regex("(?<!\r)\n").containsMatchIn(text))

    @Test fun local_dxfR12() = r12(local).let { crlf("R12", it); Dorados.check("esquema-local-R12.dxf", it) }
    @Test fun local_dxf2013() = dxf2013(local).let { crlf("2013", it); Dorados.check("esquema-local-2013.dxf", it) }
    @Test fun local_landXml() = Dorados.check("esquema-local.xml", landXml(local))
    @Test fun mapa_dxfR12() = r12(mapa).let { crlf("R12", it); Dorados.check("esquema-mapa-R12.dxf", it) }
    @Test fun mapa_dxf2013ConGeodata() = dxf2013(mapa).let { crlf("2013", it); Dorados.check("esquema-mapa-2013.dxf", it) }
    @Test fun mapa_landXml() = Dorados.check("esquema-mapa.xml", landXml(mapa))
}
