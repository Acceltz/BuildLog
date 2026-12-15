package co.buildlog.app.sketch

import co.buildlog.app.map.Pin
import org.junit.Assert.*
import org.junit.Test

/** Tarea 1.10: qué fotos con GPS se ven sobre el esquema (las de la pantalla, las del centro primero). */
class SitePinsTest {
    private val nal = Proj.NATIONAL
    private fun pin(k: String, lat: Double, lon: Double) = Pin(k, lat, lon, 0, k, "PROYECTO CRA 9")

    @Test fun lasDeLaPantalla_lasDelCentroPrimero() {
        val c = Proj.forward(nal, 4.6097, -74.0817)
        val area = Box(c[0] - 50, c[1] - 50, c[0] + 50, c[1] + 50)
        // ~0,0001° ≈ 11 m.
        val pins = listOf(pin("lejos", 4.6097, -74.0700), pin("borde", 4.6097, -74.0821), pin("centro", 4.60971, -74.08171), pin("otra ciudad", 6.25, -75.57))
        val r = SitePins.inArea(pins, nal, area)
        assertEquals(listOf("centro", "borde"), r.map { it.first.key })
        // Su punto en el esquema es el de la foto en el sistema del esquema.
        val e = Proj.forward(nal, 4.60971, -74.08171)
        assertEquals(e[0], r[0].second.x, 1e-6); assertEquals(e[1], r[0].second.y, 1e-6)
    }

    @Test fun noMasDeLasQueCaben() {
        val c = Proj.forward(nal, 4.6097, -74.0817)
        val area = Box(c[0] - 500, c[1] - 500, c[0] + 500, c[1] + 500)
        val pins = (0 until 400).map { pin("p$it", 4.6097 + (it % 20) * 0.0001, -74.0817 + (it / 20) * 0.0001) }
        assertEquals(150, SitePins.inArea(pins, nal, area).size)
        assertEquals(10, SitePins.inArea(pins, nal, area, max = 10).size)
        assertTrue(SitePins.inArea(emptyList(), nal, area).isEmpty())
    }
}
