package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.CsDef
import co.buildlog.app.sketch.Dxf2013
import co.buildlog.app.sketch.El
import co.buildlog.app.sketch.Kind
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Proj
import co.buildlog.app.sketch.Shapes
import co.buildlog.app.sketch.Sketch
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * Ubicar el plano recibido en el mapa (tarea 1.9): por su GEODATA, adivinando el sistema por el tamaño de las coordenadas (con el
 * GPS para desempatar) o con dos puntos tocados en el plano y en el mapa. Las coordenadas de referencia son de PROJ 9 (QGIS 3.44).
 */
class PlanPlaceTest {
    private fun near(a: P, b: P, tol: Double) = assertTrue("esperaba $b y llegó $a", hypot(a.x - b.x, a.y - b.y) <= tol)

    /** Metros entre dos puntos geográficos (esfera; basta para estas pruebas). */
    private fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }

    /** Un dibujo con líneas alrededor de ([e], [n]) (± [half] m), en unidades multiplicadas por [k]. */
    private fun drawingAt(e: Double, n: Double, half: Double = 200.0, k: Double = 1.0, insUnits: Int = 6, stray: Boolean = false): DxfDrawing {
        val sb = StringBuilder()
        fun g(vararg kv: Any) { kv.toList().chunked(2).forEach { (c, v) -> sb.append(c).append('\n').append(v).append('\n') } }
        g(0, "SECTION", 2, "HEADER", 9, "\$ACADVER", 1, "AC1027", 9, "\$INSUNITS", 70, insUnits, 0, "ENDSEC")
        g(0, "SECTION", 2, "ENTITIES")
        for (i in -10..10) {
            val x = e + half * i / 10
            g(0, "LINE", 8, "VIAS", 10, x * k, 20, (n - half) * k, 11, x * k, 21, (n + half) * k)
        }
        // Una línea perdida en el 0,0 (pasa en planos reales): no debe mover el centro.
        if (stray) g(0, "LINE", 8, "0", 10, 0.0, 20, 0.0, 11, 1.0, 21, 1.0)
        g(0, "ENDSEC", 0, "EOF")
        return DxfReader.read(sb.toString().byteInputStream())
    }

    /** 0.18.1: un plano sin unidades que en metros mediría 370 km es de milímetros (los DWG aún no traen sus unidades). */
    @Test fun sinUnidades_planoDeKilometros_esDeMilimetros() {
        assertEquals(0.001, PlanPlace.guessUnit(drawingAt(185_000.0, 135_000.0, half = 185_000.0, insUnits = 0)), 0.0)
        assertEquals(1.0, PlanPlace.guessUnit(drawingAt(500.0, 500.0, half = 200.0, insUnits = 0)), 0.0)
        // Con unidades en el archivo, las del archivo.
        assertEquals(1.0, PlanPlace.guessUnit(drawingAt(185_000.0, 135_000.0, half = 185_000.0, insUnits = 6)), 0.0)
        assertEquals(0.001, PlanPlace.guessUnit(drawingAt(500.0, 500.0, insUnits = 4)), 0.0)
    }

    // ---------- semejanza por dos puntos ----------

    @Test fun dosPuntos_llevanCadaUnoASuSitio() {
        val p1 = P(10.0, 20.0); val p2 = P(110.0, 20.0)
        val w1 = P(4_880_000.0, 2_067_000.0); val w2 = P(4_880_000.0, 2_067_100.0) // girado 90° y misma escala
        val f = Fit.twoPoints(p1, p2, w1, w2)!!
        near(f.map(p1), w1, 1e-6); near(f.map(p2), w2, 1e-6)
        near(f.inverse(w2), p2, 1e-6)
        assertEquals(1.0, f.scale, 1e-12)
        assertEquals(90.0, f.rotDeg, 1e-9)
        near(f.map(P(10.0, 30.0)), P(4_879_990.0, 2_067_000.0), 1e-6)
    }

    @Test fun dosPuntos_iguales_noSirven() {
        assertNull(Fit.twoPoints(P(1.0, 1.0), P(1.0, 1.0), P(0.0, 0.0), P(5.0, 5.0)))
        assertNull(Fit.twoPoints(P(1.0, 1.0), P(2.0, 1.0), P(5.0, 5.0), P(5.0, 5.0)))
    }

    @Test fun fit_identidadEscalaYComposicion() {
        assertTrue(Fit.ID.isIdentity)
        near(Fit.scale(0.001).map(P(5_000_000.0, 2_000_000.0)), P(5_000.0, 2_000.0), 1e-9)
        assertFalse(Fit.scale(0.001).isIdentity)
        val f = Fit.twoPoints(P(0.0, 0.0), P(1.0, 0.0), P(100.0, 100.0), P(100.0, 102.0))!!
        assertEquals(2.0, f.scale, 1e-12)
    }

    // ---------- GEODATA ----------

    @Test fun geodata_delPropioDxf2013_daElSistemaYLaMismaCoordenada() {
        val sk = Sketch("g", "Geo", geo = true, epsg = 3116,
            els = listOf(El(1, Kind.LINE, listOf(P(1_000_000.0, 1_000_000.0), P(1_000_050.0, 1_000_020.0)))))
        val bytes = Dxf2013.bytes(Shapes.all(sk), Dxf2013.Geo(sk.crs))
        val d = DxfReader.read(bytes.inputStream())
        val g = PlanPlace.fromGeo(d.geo!!)
        val pl = g.placement!!
        assertEquals(3116, pl.epsg)
        assertEquals(How.GEODATA, pl.how)
        near(pl.fit.map(P(1_000_010.0, 1_000_010.0)), P(1_000_010.0, 1_000_010.0), 1e-6)
    }

    @Test fun geodata_puntoDeReferenciaNorteYUnidades() {
        val xml = CsDef.autodeskXml(Proj.NATIONAL)
        // El punto (100, 200) del dibujo es el (5.000.100, 2.000.200); el dibujo va en milímetros y su norte apunta a +X.
        val geo = DxfGeo(2, P(100.0, 200.0), P(5_000_100.0, 2_000_200.0), 0.001, 4, P(1.0, 0.0), xml)
        val pl = PlanPlace.fromGeo(geo).placement!!
        assertEquals(9377, pl.epsg)
        near(pl.fit.map(P(100.0, 200.0)), P(5_000_100.0, 2_000_200.0), 1e-6)
        // 1.000 mm hacia +X del dibujo = 1 m hacia el norte.
        near(pl.fit.map(P(1100.0, 200.0)), P(5_000_100.0, 2_000_201.0), 1e-6)
    }

    @Test fun geodata_sinAlias_seReconocePorSusParametros() {
        val xml = CsDef.autodeskXml(Proj.byEpsg(3115)).replace(Regex("<Alias id=\"3115\"[^>]*>.*?</Alias>"), "")
            .replace("MAGNA.Columbia-West", "OtroNombre")
        assertFalse(xml.contains("3115\""))
        val geo = DxfGeo(2, P(0.0, 0.0), P(0.0, 0.0), 1.0, 6, P(0.0, 1.0), xml)
        assertEquals(3115, PlanPlace.fromGeo(geo).placement!!.epsg)
    }

    @Test fun geodata_cartesianasDeBogota_porSusParametros() {
        val xml = "<Dictionary><ProjectedCoordinateSystem id=\"PCS_CartMAGBOG\"><Name>PCS_CartMAGBOG</Name><Conversion><Projection>" +
            "<ParameterValue><OperationParameterId>False easting</OperationParameterId><Value uom=\"Meter\">92334.879</Value></ParameterValue>" +
            "<ParameterValue><OperationParameterId>False northing</OperationParameterId><Value uom=\"Meter\">109320.965</Value></ParameterValue>" +
            "</Projection></Conversion></ProjectedCoordinateSystem></Dictionary>"
        val pl = PlanPlace.fromGeo(DxfGeo(2, P(0.0, 0.0), P(0.0, 0.0), 1.0, 6, P(0.0, 1.0), xml)).placement!!
        assertEquals(6247, pl.epsg)
    }

    @Test fun geodata_geografico_seProyectaAlOrigenNacional() {
        // Tipo 3: la referencia es longitud y latitud.
        val geo = DxfGeo(3, P(0.0, 0.0), P(-74.0817, 4.6097), 1.0, 6, P(0.0, 1.0), "")
        val pl = PlanPlace.fromGeo(geo).placement!!
        assertEquals(9377, pl.epsg)
        near(pl.fit.map(P(0.0, 0.0)), P(4_880_061.559067, 2_067_458.018362), 0.001)
    }

    @Test fun geodata_conUnSistemaQueNoConoce_diceCualEs() {
        val xml = "<Dictionary><ProjectedCoordinateSystem id=\"UTM84-18N\"><Name>UTM84-18N</Name></ProjectedCoordinateSystem>" +
            "<Alias id=\"32618\" type=\"CoordinateSystem\"><ObjectId>UTM84-18N</ObjectId></Alias></Dictionary>"
        val r = PlanPlace.fromGeo(DxfGeo(2, P(0.0, 0.0), P(0.0, 0.0), 1.0, 6, P(0.0, 1.0), xml))
        assertNull(r.placement)
        assertTrue(r.name!!.contains("UTM84-18N"))
    }

    // ---------- adivinar por el tamaño de las coordenadas ----------

    @Test fun bogota_cartesianas_conGps() {
        val d = drawingAt(100_602.729471, 112_697.038364)
        val c = PlanPlace.guess(d, 4.7110, -74.0721).first()
        assertEquals(6247, c.crs.epsg)
        assertTrue(meters(c.lat, c.lon, 4.7110, -74.0721) < 1.0)
        assertTrue(c.km!! < 0.01)
    }

    @Test fun bogota_cartesianas_sinGps_tambien() {
        val g = PlanPlace.guess(drawingAt(100_602.729471, 112_697.038364), null, null)
        assertEquals(listOf(6247), g.map { it.crs.epsg })
        assertNull(g.first().km)
    }

    @Test fun bogota_origenNacional_conGpsYUnaLineaPerdidaEnCero() {
        val d = drawingAt(4_880_061.559067, 2_067_458.018362, stray = true)
        val c = PlanPlace.guess(d, 4.6097, -74.0817).first()
        assertEquals(9377, c.crs.epsg)
        assertEquals(1.0, c.unit, 0.0)
        assertTrue(meters(c.lat, c.lon, 4.6097, -74.0817) < 20.0)
    }

    @Test fun barranquilla_yCartagena_origenNacional() {
        val b = PlanPlace.guess(drawingAt(4_805_431.917018, 2_770_636.416539), 10.9685, -74.7813).first()
        assertEquals(9377, b.crs.epsg)
        assertTrue(meters(b.lat, b.lon, 10.9685, -74.7813) < 1.0)
        val c = PlanPlace.guess(drawingAt(4_728_628.908632, 2_707_292.756063), null, null).first()
        assertEquals(9377, c.crs.epsg)
        assertTrue(meters(c.lat, c.lon, 10.3910, -75.4794) < 1.0)
    }

    @Test fun zonaGaussKruger_elGpsEscoge() {
        val en = Proj.forward(Proj.byEpsg(3116), 4.6097, -74.0817)
        val d = drawingAt(en[0], en[1])
        // Sin GPS caben varias zonas: primero la de Bogotá.
        val all = PlanPlace.guess(d, null, null)
        assertEquals(3116, all.first().crs.epsg)
        assertTrue(all.size > 1)
        // Con el GPS en Bogotá: Bogotá, a metros.
        val c = PlanPlace.guess(d, 4.61, -74.08).first()
        assertEquals(3116, c.crs.epsg)
        assertTrue(c.km!! < 1)
        // Con el GPS en Cali, la zona Oeste lo deja más cerca (y lejos: la app debe preguntar).
        val w = PlanPlace.guess(d, 3.45, -76.53).first()
        assertEquals(3115, w.crs.epsg)
        assertTrue(w.km!! > PlanPlace.FAR_KM)
    }

    @Test fun milimetros_yUnidadesMalDeclaradas() {
        // En milímetros (INSUNITS 4): Origen Nacional con factor 0,001.
        val mm = PlanPlace.guess(drawingAt(4_880_061.559067, 2_067_458.018362, k = 1000.0, insUnits = 4), 4.6097, -74.0817).first()
        assertEquals(9377, mm.crs.epsg); assertEquals(0.001, mm.unit, 0.0)
        // Dice pulgadas (como GDAL) pero va en metros.
        val inch = PlanPlace.guess(drawingAt(4_880_061.559067, 2_067_458.018362, insUnits = 1), 4.6097, -74.0817).first()
        assertEquals(9377, inch.crs.epsg); assertEquals(1.0, inch.unit, 0.0)
    }

    @Test fun coordenadasLocales_noSeAdivinan() {
        assertTrue(PlanPlace.guess(drawingAt(250.0, 250.0), 4.6, -74.08).isEmpty())
    }

    @Test fun candidato_aUbicacion() {
        val c = PlanPlace.guess(drawingAt(100_602.729471, 112_697.038364), 4.7110, -74.0721).first()
        val pl = c.placement()
        assertEquals(6247, pl.epsg); assertEquals(How.GUESS, pl.how); assertTrue(pl.fit.isIdentity)
    }
}
