package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.DxfReader
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot

/**
 * Devolver al proyecto lo dibujado sobre el plano recibido (tarea 1.9): DXF 2013 solo con lo dibujado y en las coordenadas del
 * plano, sea cual sea la ubicación (sistema o dos puntos). Y las cartesianas de Bogotá (no son Transversa de Mercator): sin
 * GEODATA ni WKT, que la app solo sabe escribir para Transversa de Mercator.
 */
class PlanExportTest {
    private fun near(a: P, b: P, tol: Double) = assertTrue("esperaba $b y llegó $a", hypot(a.x - b.x, a.y - b.y) <= tol)

    private fun base(epsg: Int, fit: Fit, how: How = How.GUESS) = PlanBase("abc123", "Planta.dxf", how, epsg, fit, listOf(0.0, 0.0, 100.0, 100.0))

    @Test fun ubicadoConDosPuntos_saleEnLasCoordenadasDelPlano() {
        // Plano local girado 30° y llevado a Origen Nacional. Encima: una línea que empieza justo en el vértice (10, 20) del plano.
        val f = Fit(P(0.0, 0.0), P(4_880_000.0, 2_067_000.0), kotlin.math.cos(Math.toRadians(30.0)), kotlin.math.sin(Math.toRadians(30.0)))
        val a = f.map(P(10.0, 20.0)); val b = f.map(P(60.0, 20.0))
        val s = Sketch("x", "Obra", geo = true, epsg = 9377, base = base(0, f, How.POINTS),
            els = listOf(El(1, Kind.LINE, listOf(a, b)), El(2, Kind.TEXT, listOf(f.map(P(30.0, 30.0))), "Nota", h = 0.5, rot = 40.0)))
        val d = DxfReader.read(PlanExport.bytes(s).inputStream())
        val line = (0 until d.lines.count).map { d.lines.pts(it) }.single { it.size == 2 }
        near(line[0], P(10.0, 20.0), 1e-6); near(line[1], P(60.0, 20.0), 1e-6)
        val t = d.texts.single { it.s == "Nota" }
        near(P(t.x, t.y), P(30.0, 30.0), 1e-6)
        assertEquals(10.0, t.rot, 1e-6) // 40° en el mapa − 30° del plano
        assertNull(d.geo) // coordenadas locales: sin sistema
        assertEquals("AC1027", d.info.version)
    }

    @Test fun enElSistemaDelPlano_lasCoordenadasNoCambian_yLlevaGeodata() {
        val s = Sketch("x", "Obra", geo = true, epsg = 9377, base = base(9377, Fit.ID),
            els = listOf(El(1, Kind.LINE, listOf(P(4_880_010.0, 2_067_020.0), P(4_880_060.0, 2_067_020.0)))))
        val d = DxfReader.read(PlanExport.bytes(s).inputStream())
        near(d.lines.pts(0)[0], P(4_880_010.0, 2_067_020.0), 1e-6)
        assertNotNull(d.geo)
        assertTrue(d.geo!!.xml.contains("\"9377\""))
    }

    @Test fun soloLoDibujado_sinHojaNiMarquilla() {
        val s = Sketch("x", "Obra", geo = true, epsg = 9377, base = base(9377, Fit.ID),
            els = listOf(El(1, Kind.LINE, listOf(P(4_880_010.0, 2_067_020.0), P(4_880_060.0, 2_067_020.0)))))
        assertEquals(Shapes.all(s).size, PlanExport.prims(s).size)
    }

    @Test fun cartesianasDeBogota_sinGeodataPeroEnSusCoordenadas() {
        val s = Sketch("x", "Obra", geo = true, epsg = 6247, base = base(6247, Fit.ID),
            els = listOf(El(1, Kind.LINE, listOf(P(100_500.0, 110_500.0), P(100_600.0, 110_500.0)))))
        val d = DxfReader.read(PlanExport.bytes(s).inputStream())
        near(d.lines.pts(0)[0], P(100_500.0, 110_500.0), 1e-6)
        assertNull(d.geo)
        // Y el DXF normal del esquema tampoco lleva GEODATA en un sistema que no es Transversa de Mercator.
        assertNull(SketchFiles.geoFor(s))
        assertNotNull(SketchFiles.geoFor(s.copy(epsg = 9377)))
    }

    @Test fun landXml_cartesianasDeBogota_sinWkt() {
        val s = Sketch("x", "Obra", geo = true, epsg = 6247,
            els = listOf(El(1, Kind.AXIS, listOf(P(100_500.0, 110_500.0), P(100_600.0, 110_500.0)), "Eje 1")))
        val x = LandXml.write(s, app = "BuildLog prueba")
        assertTrue(x.contains("epsgCode=\"6247\""))
        assertFalse(x.contains("ogcWktCode"))
        assertFalse(x.contains("CTM12"))
        assertTrue(x.contains("Bogota urban grid"))
    }

    @Test fun sinPlano_esLoDeSiempre() {
        val s = Sketch("x", "Obra", geo = true, epsg = 9377, els = listOf(El(1, Kind.LINE, listOf(P(4_880_010.0, 2_067_020.0), P(4_880_060.0, 2_067_020.0)))))
        assertEquals(Shapes.all(s), PlanExport.prims(s))
    }
}
