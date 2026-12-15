package co.buildlog.app.sketch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Etapa 7: la vista girada e inclinada (cubo de vista): la cámara sin mapa, la del mapa con cuatro puntos y el recorte de lo de detrás. */
class VistaTest {
    private val c = P(4_877_000.0, 2_072_000.0)

    @Test fun sinGirarNiInclinar_esLaVistaDeSiempre() {
        val v = View2D.camera(c, 3.0, 0.0, 0.0, 500.0, 900.0, 2700.0)
        val l = View2D.local(c, 3.0, 1000, 1800)
        for (q in listOf(c, P(c.x + 10, c.y), P(c.x - 33, c.y + 71))) {
            assertEquals(l.sx(q), v.sx(q), 1e-3f); assertEquals(l.sy(q), v.sy(q), 1e-3f)
        }
        assertEquals(3.0, v.ppm, 1e-9)
    }

    @Test fun giradaNoventa_elEsteQuedaArriba() {
        val v = View2D.camera(c, 2.0, 90.0, 0.0, 500.0, 900.0, 2700.0)
        val e = P(c.x + 10, c.y)
        assertEquals(500f, v.sx(e), 1e-3f); assertEquals(880f, v.sy(e), 1e-3f)
    }

    @Test fun inclinada_idaYVuelta_yLoDeAdelanteSeVeMasChico() {
        val v = View2D.camera(c, 2.0, 30.0, 50.0, 500.0, 900.0, 2700.0)
        assertTrue(v.persp)
        for (q in listOf(P(c.x + 12, c.y - 40), P(c.x - 80, c.y + 55), c)) {
            val w = v.world(v.sx(q), v.sy(q))
            assertEquals(q.x, w.x, 1e-3); assertEquals(q.y, w.y, 1e-3)
        }
        // Adelante (hacia arriba de la pantalla) 10 m miden menos píxeles que atrás.
        val up = P(kotlin.math.sin(Math.toRadians(30.0)), kotlin.math.cos(Math.toRadians(30.0)))
        fun px(a: P, b: P) = kotlin.math.hypot((v.sx(a) - v.sx(b)).toDouble(), (v.sy(a) - v.sy(b)).toDouble())
        val far = c + up * 200.0; val near = c - up * 200.0
        assertTrue(px(far, far + P(10.0, 0.0)) < px(near, near + P(10.0, 0.0)))
    }

    @Test fun cuatroPuntos_recuperanLaCamara() {
        val cam = View2D.camera(c, 1.7, 215.0, 40.0, 540.0, 960.0, 2880.0)
        val d = 60.0
        val world = listOf(P(c.x - d, c.y - d), P(c.x + d, c.y - d), P(c.x + d, c.y + d), P(c.x - d, c.y + d))
        val v = View2D.fit4(c, world, world.map { cam.sx(it) to cam.sy(it) })
        assertNotNull(v)
        for (q in listOf(P(c.x + 300, c.y - 120), P(c.x - 20, c.y + 500))) {
            assertEquals(cam.sx(q), v!!.sx(q), 0.05f); assertEquals(cam.sy(q), v.sy(q), 0.05f)
        }
        assertNull(View2D.fit4(c, List(4) { c }, List(4) { 1f to 1f }))
    }

    @Test fun loDeDetras_seRecorta() {
        val v = View2D.camera(c, 50.0, 0.0, 60.0, 500.0, 900.0, 2700.0)
        // Muy atrás (hacia abajo de la pantalla, detrás de quien mira).
        val behind = P(c.x, c.y - 1_000.0)
        assertTrue(v.w(behind) < View2D.MIN_W)
        val cut = v.clip(c, behind)
        assertNotNull(cut)
        assertTrue(v.w(cut!!.second) >= View2D.MIN_W - 1e-9)
        assertNull(v.clip(behind, behind - P(0.0, 5.0)))
    }
}
