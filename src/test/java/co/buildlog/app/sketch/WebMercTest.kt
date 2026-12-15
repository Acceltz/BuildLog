package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot

/** Tarea 1.8: dónde cae el área del plano en la foto del mapa de fondo (Web Mercator de MapLibre, teselas de 512 px). */
class WebMercTest {
    @Test fun mercator_conocido() {
        // Zoom 0: el mundo mide 512 px; el meridiano 0 y el ecuador caen en el centro.
        assertEquals(256.0, WebMerc.x(0.0, 0.0), 1e-9)
        assertEquals(256.0, WebMerc.y(0.0, 0.0), 1e-9)
        assertEquals(512.0, WebMerc.x(180.0, 0.0), 1e-9)
        // Más al norte, más arriba (y menor); cada zoom duplica.
        assertTrue(WebMerc.y(4.6, 0.0) < 256.0)
        assertEquals(WebMerc.x(-74.08, 3.0) * 2, WebMerc.x(-74.08, 4.0), 1e-6)
    }

    @Test fun foto_delAreaEnBogota() {
        val nal = Proj.NATIONAL
        val c = Proj.forward(nal, 4.6097, -74.0817)
        val area = Box(c[0] - 100, c[1] - 60, c[0] + 100, c[1] + 60)
        val s = WebMerc.shot(nal, area, 1000.0)
        // 200 m en unos 1000 px: zoom ~18,6; la foto encierra el área con poco de sobra.
        assertEquals(18.57, s.zoom, 0.05)
        val k = s.corners
        val bottom = hypot((k[2] - k[0]).toDouble(), (k[3] - k[1]).toDouble())
        val left = hypot((k[6] - k[0]).toDouble(), (k[7] - k[1]).toDouble())
        assertEquals(1000.0, bottom, 15.0)
        assertEquals(600.0, left, 10.0)
        // Abajo-izquierda abajo y a la izquierda; arriba-derecha arriba y a la derecha (y de la imagen crece hacia abajo).
        assertTrue(k[0] < k[2] && k[1] > k[5])
        for (i in 0 until 4) {
            assertTrue(k[2 * i] in 0f..s.w.toFloat()); assertTrue(k[2 * i + 1] in 0f..s.h.toFloat())
        }
        assertTrue(s.w in 1000..1030 && s.h in 590..630)
        // El centro de la foto es el del área.
        assertEquals(4.6097, s.lat, 1e-6); assertEquals(-74.0817, s.lon, 1e-6)
    }

    @Test fun foto_nuncaMuyGrande() {
        val nal = Proj.NATIONAL
        val c = Proj.forward(nal, 6.25, -75.57)
        val s = WebMerc.shot(nal, Box(c[0] - 3000, c[1] - 2000, c[0] + 3000, c[1] + 2000), 20_000.0, max = 2048)
        assertTrue(s.w <= 2048 && s.h <= 2048)
        val bottom = hypot((s.corners[2] - s.corners[0]).toDouble(), (s.corners[3] - s.corners[1]).toDouble())
        assertTrue(bottom > 1900)
    }
}
