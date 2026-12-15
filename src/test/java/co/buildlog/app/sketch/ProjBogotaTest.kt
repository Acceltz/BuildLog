package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * Cartesianas de Bogotá (EPSG:6247, «MAGNA-SIRGAS / Bogota urban grid», método «Colombia Urban» EPSG:1052): el sistema de
 * los planos del IDU. Los valores esperados salen de PROJ 9 (el de QGIS 3.44, `cs2cs EPSG:4686 EPSG:6247`); el primero es
 * además el ejemplo de la nota guía 7-2 de EPSG/IOGP para este método.
 */
class ProjBogotaTest {
    private val bog = Proj.BOGOTA

    /** Latitud, longitud → Este, Norte esperados (m). */
    private val ref = listOf(
        doubleArrayOf(4.8, -74.25, 80859.032960, 122543.174293),
        doubleArrayOf(4.6097, -74.0817, 99538.254058, 101490.501157),
        doubleArrayOf(4.680486111111111, -74.14659166666667, 92334.879, 109320.965),
        doubleArrayOf(4.45, -74.27, 78632.787870, 83824.372545),
        doubleArrayOf(4.85, -73.98, 110821.207616, 128075.830614),
        doubleArrayOf(4.7110, -74.0721, 100602.729471, 112697.038364),
    )

    @Test fun parametrosOficiales() {
        assertEquals(6247, bog.epsg)
        assertEquals(4.680486111111111, bog.lat0, 1e-12)
        assertEquals(-74.14659166666667, bog.lon0, 1e-12)
        assertEquals(92334.879, bog.fe, 0.0)
        assertEquals(109320.965, bog.fn, 0.0)
        assertEquals(2550.0, bog.h0!!, 0.0)
        assertFalse(bog.tm)
        assertSame(bog, Proj.byEpsg(6247))
        // No es una zona Gauss-Krüger: la zona de Bogotá sigue siendo la 3116.
        assertEquals(3116, Proj.zoneFor(-74.13).epsg)
        assertFalse(Proj.ALL.contains(bog))
    }

    @Test fun igualQuePROJ_aMenosDeUnMilimetro() {
        for (r in ref) {
            val (e, n) = Proj.forward(bog, r[0], r[1])
            assertEquals("E de ${r[0]}, ${r[1]}", r[2], e, 0.001)
            assertEquals("N de ${r[0]}, ${r[1]}", r[3], n, 0.001)
        }
    }

    @Test fun idaYVuelta_menosDeUnMilimetro() {
        for (r in ref) {
            val (lat, lon) = Proj.inverse(bog, r[2], r[3])
            val (e, n) = Proj.forward(bog, lat, lon)
            assertTrue("vuelta en ${r[0]}, ${r[1]}", hypot(e - r[2], n - r[3]) < 0.001)
            val dy = (lat - r[0]) * 110_574.0
            val dx = (lon - r[1]) * 111_320.0 * cos(Math.toRadians(lat))
            assertTrue("latitud y longitud de ${r[0]}, ${r[1]}", hypot(dx, dy) < 0.001)
        }
        // Una cuadrícula de 40 km por lado alrededor del origen.
        for (i in -4..4) for (j in -4..4) {
            val e0 = 92_334.879 + i * 5000.0; val n0 = 109_320.965 + j * 5000.0
            val (lat, lon) = Proj.inverse(bog, e0, n0)
            val (e, n) = Proj.forward(bog, lat, lon)
            assertTrue("$e0, $n0", hypot(e - e0, n - n0) < 0.001)
        }
    }

    @Test fun entreSistemas_bogotaYOrigenNacional() {
        // El mismo punto en cartesianas de Bogotá y en Origen Nacional (PROJ: 4.6097, -74.0817 → 9377: 4880061.559067, 2067458.018362).
        val (e, n) = Proj.convert(bog, Proj.NATIONAL, 99538.254058, 101490.501157)
        assertEquals(4_880_061.559067, e, 0.002)
        assertEquals(2_067_458.018362, n, 0.002)
        val (e2, n2) = Proj.convert(Proj.NATIONAL, bog, e, n)
        assertEquals(99538.254058, e2, 0.001)
        assertEquals(101490.501157, n2, 0.001)
    }
}
