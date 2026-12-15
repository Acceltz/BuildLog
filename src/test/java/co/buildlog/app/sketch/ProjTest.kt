package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * Proyecciones del modo Esquema: origen exacto de cada sistema, ida y vuelta de menos de 1 mm en todo el país y dos cuentas
 * independientes (arco del meridiano integrado y las fórmulas de Snyder, del USGS) para no depender solo de la ida y vuelta.
 */
class ProjTest {
    private val cities = mapOf(
        "Bogotá" to (4.6097 to -74.0817),
        "Cartagena" to (10.3910 to -75.4794),
        "Leticia" to (-4.2153 to -69.9406),
        "Cali" to (3.4516 to -76.5320),
    )

    /** Distancia en metros entre dos puntos cercanos (latitud y longitud en grados). */
    private fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dy = (lat2 - lat1) * 111_320.0
        val dx = (lon2 - lon1) * 111_320.0 * cos(Math.toRadians(lat1))
        return hypot(dx, dy)
    }

    @Test fun origenNacional_daExactamenteElFalsoEsteYNorte() {
        val (e, n) = Proj.forward(Proj.NATIONAL, 4.0, -73.0)
        assertEquals(5_000_000.0, e, 1e-9)
        assertEquals(2_000_000.0, n, 1e-9)
        val (lat, lon) = Proj.inverse(Proj.NATIONAL, 5_000_000.0, 2_000_000.0)
        assertEquals(4.0, lat, 1e-12)
        assertEquals(-73.0, lon, 1e-12)
        assertEquals(9377, Proj.NATIONAL.epsg)
        assertEquals(0.9992, Proj.NATIONAL.k0, 0.0)
    }

    @Test fun zonaBogota_origenEnUnMillon() {
        val c = Proj.byEpsg(3116)
        val (e, n) = Proj.forward(c, 4.59620041666667, -74.0775079166667)
        assertEquals(1_000_000.0, e, 1e-9)
        assertEquals(1_000_000.0, n, 1e-9)
    }

    @Test fun cadaZonaGaussKruger_origenEnUnMillon() {
        val lon0 = mapOf(3114 to -80.0775079166667, 3115 to -77.0775079166667, 3116 to -74.0775079166667, 3117 to -71.0775079166667, 3118 to -68.0775079166667)
        for ((epsg, lon) in lon0) {
            val c = Proj.byEpsg(epsg)
            assertEquals(epsg, c.epsg)
            assertEquals(1.0, c.k0, 0.0)
            val (e, n) = Proj.forward(c, 4.59620041666667, lon)
            assertEquals("EPSG:$epsg", 1_000_000.0, e, 1e-9)
            assertEquals("EPSG:$epsg", 1_000_000.0, n, 1e-9)
        }
        assertEquals(Proj.NATIONAL, Proj.byEpsg(4326)) // uno que no es de Colombia: el de fábrica
    }

    @Test fun idaYVuelta_menosDeUnMilimetro() {
        for (c in Proj.ALL) for ((name, ll) in cities) {
            val (lat, lon) = ll
            val (e, n) = Proj.forward(c, lat, lon)
            val (lat2, lon2) = Proj.inverse(c, e, n)
            assertTrue("$name en EPSG:${c.epsg}", meters(lat, lon, lat2, lon2) < 0.001)
            val (e2, n2) = Proj.forward(c, lat2, lon2)
            assertTrue("$name en EPSG:${c.epsg}", hypot(e2 - e, n2 - n) < 0.001)
        }
        // Y al revés: de Este y Norte a latitud y longitud y de vuelta.
        for ((e, n) in listOf(4_880_000.0 to 2_070_000.0, 5_300_000.0 to 2_700_000.0, 5_000_000.123 to 1_100_000.456)) {
            val (lat, lon) = Proj.inverse(Proj.NATIONAL, e, n)
            val (e2, n2) = Proj.forward(Proj.NATIONAL, lat, lon)
            assertEquals(e, e2, 1e-4); assertEquals(n, n2, 1e-4)
        }
    }

    @Test fun cambiarDeSistema_quedaEnElMismoSitio() {
        val (lat, lon) = cities.getValue("Bogotá")
        val (e, n) = Proj.forward(Proj.NATIONAL, lat, lon)
        val bog = Proj.byEpsg(3116)
        val (e2, n2) = Proj.convert(Proj.NATIONAL, bog, e, n)
        val (e3, n3) = Proj.forward(bog, lat, lon)
        assertEquals(e3, e2, 1e-4); assertEquals(n3, n2, 1e-4)
        assertEquals(3116, Proj.zoneFor(lon).epsg)
        assertEquals(3115, Proj.zoneFor(cities.getValue("Cali").second).epsg)
    }

    /** Sobre el meridiano central el Norte es el arco del meridiano por k0 (arco integrado con Simpson, sin series). */
    @Test fun meridianoCentral_igualAlArcoIntegrado() {
        val a = 6378137.0; val f = 1 / 298.257222101; val e2 = f * (2 - f)
        fun arc(lat: Double): Double {
            val phi = Math.toRadians(lat)
            val n = 4000
            val hh = phi / n
            var s = 0.0
            for (i in 0..n) {
                val t = i * hh
                val v = a * (1 - e2) / (1 - e2 * sin(t).pow(2)).pow(1.5)
                s += v * if (i == 0 || i == n) 1.0 else if (i % 2 == 1) 4.0 else 2.0
            }
            return s * hh / 3
        }
        for (c in listOf(Proj.NATIONAL, Proj.byEpsg(3116))) for (lat in listOf(-4.2, 0.0, 2.5, 4.6, 7.1, 10.4, 12.5)) {
            val (e, n) = Proj.forward(c, lat, c.lon0)
            assertEquals(c.fe, e, 1e-6)
            assertEquals("lat $lat EPSG:${c.epsg}", c.fn + c.k0 * (arc(lat) - arc(c.lat0)), n, 0.001)
        }
    }

    /** Fórmulas de Snyder (USGS, 1987): exactas a menos de 1 mm cerca del meridiano central; cuenta aparte de la de Krüger. */
    private fun snyder(c: Crs, lat: Double, lon: Double): DoubleArray {
        val a = 6378137.0; val f = 1 / 298.257222101; val e2 = f * (2 - f); val ep2 = e2 / (1 - e2)
        fun m(phi: Double) = a * ((1 - e2 / 4 - 3 * e2 * e2 / 64 - 5 * e2.pow(3) / 256) * phi - (3 * e2 / 8 + 3 * e2 * e2 / 32 + 45 * e2.pow(3) / 1024) * sin(2 * phi) +
            (15 * e2 * e2 / 256 + 45 * e2.pow(3) / 1024) * sin(4 * phi) - (35 * e2.pow(3) / 3072) * sin(6 * phi))
        val phi = Math.toRadians(lat)
        val nn = a / sqrt(1 - e2 * sin(phi).pow(2))
        val t = tan(phi).pow(2)
        val cc = ep2 * cos(phi).pow(2)
        val aa = Math.toRadians(lon - c.lon0) * cos(phi)
        val x = c.k0 * nn * (aa + (1 - t + cc) * aa.pow(3) / 6 + (5 - 18 * t + t * t + 72 * cc - 58 * ep2) * aa.pow(5) / 120)
        val y = c.k0 * (m(phi) - m(Math.toRadians(c.lat0)) + nn * tan(phi) * (aa.pow(2) / 2 + (5 - t + 9 * cc + 4 * cc * cc) * aa.pow(4) / 24 +
            (61 - 58 * t + t * t + 600 * cc - 330 * ep2) * aa.pow(6) / 720))
        return doubleArrayOf(c.fe + x, c.fn + y)
    }

    @Test fun igualQueSnyder_cercaDelMeridiano() {
        val cases = listOf(Proj.NATIONAL to "Bogotá", Proj.byEpsg(3116) to "Bogotá", Proj.byEpsg(3115) to "Cali", Proj.byEpsg(3118) to "Leticia")
        for ((c, city) in cases) {
            val (lat, lon) = cities.getValue(city)
            val k = Proj.forward(c, lat, lon)
            val s = snyder(c, lat, lon)
            assertEquals("$city EPSG:${c.epsg} Este", s[0], k[0], 0.002)
            assertEquals("$city EPSG:${c.epsg} Norte", s[1], k[1], 0.002)
        }
    }
}
