package co.buildlog.app.sketch.three

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** La cámara de «Ver en 3D»: giro como el cubo de vista, dedos, «Ver todo» y la matriz de OpenGL. */
class Camara3Test {
    private val box = Box3(-300f, -40f, -6f, 300f, 60f, 9f)
    private fun cam(b: Double = 30.0, p: Double = 55.0, ex: Double = 1.0) = Camera3(5.0, -3.0, 2.0, 400.0, b, p, ex, 1080, 2200)
    private val o = DoubleArray(3)

    @Test fun desdeArriba_elNorteQuedaArriba_yElEsteALaDerecha() {
        val c = Camera3(0.0, 0.0, 0.0, 100.0, 0.0, 0.0, 1.0, 1000, 1000)
        assertTrue(c.project(0.0, 10.0, 0.0, o)); assertEquals(500.0, o[0], 1e-6); assertTrue(o[1] < 500)
        assertTrue(c.project(10.0, 0.0, 0.0, o)); assertTrue(o[0] > 500); assertEquals(500.0, o[1], 1e-6)
        // Con el giro en 90, el este queda arriba (como en el plano y el cubo).
        val e = c.orient(90.0, 0.0)
        assertTrue(e.project(10.0, 0.0, 0.0, o)); assertEquals(500.0, o[0], 1e-6); assertTrue(o[1] < 500)
    }

    @Test fun inclinada_loAltoQuedaMasArriba() {
        val c = cam(0.0, 60.0)
        c.project(0.0, 0.0, 0.0, o); val low = o[1]; c.project(0.0, 0.0, 10.0, o); assertTrue(o[1] < low)
    }

    @Test fun elRayoDeUnPixelPasaPorSuPunto() {
        for (b in listOf(0.0, 30.0, 200.0)) for (p in listOf(0.0, 55.0, 88.0)) for (ex in listOf(1.0, 5.0)) {
            val c = cam(b, p, ex)
            assertTrue(c.project(40.0, -25.0, 3.0, o))
            val e = c.eye(); val d = c.ray(o[0], o[1]); val k = c.depth(40.0, -25.0, 3.0)
            assertEquals(40.0, e[0] + d[0] * k, 1e-6); assertEquals(-25.0, e[1] + d[1] * k, 1e-6); assertEquals(3.0, (e[2] + d[2] * k) / ex, 1e-6)
        }
    }

    @Test fun laMatrizDaElMismoPixelQueLaCamara() {
        for (ex in listOf(1.0, 5.0)) {
            val c = cam(ex = ex); val m = c.matrix(box)
            val v = doubleArrayOf(120.0 - c.tx, 33.0 - c.ty, -4.0 * ex - c.tz, 1.0)
            val r = DoubleArray(4) { i -> (0 until 4).sumOf { m[4 * it + i] * v[it] } }
            c.project(120.0, 33.0, -4.0, o)
            assertEquals(o[0], (r[0] / r[3] + 1) / 2 * c.w, 0.05); assertEquals(o[1], (1 - r[1] / r[3]) / 2 * c.h, 0.05)
            assertEquals(o[2], r[3], 1e-3); assertTrue(r[2] / r[3] in -1.0..1.0)
        }
    }

    @Test fun dosDedos_loTocadoSigueBajoLosDedos() {
        val c = cam()
        // Un punto en el plano de la pantalla que pasa por lo que se mira.
        val d = c.ray(700.0, 900.0); val f = c.ray(540.0, 1100.0); val k = c.dist / (d[0] * f[0] + d[1] * f[1] + d[2] * f[2]); val e = c.eye()
        val x = e[0] + d[0] * k; val y = e[1] + d[1] * k; val z = e[2] + d[2] * k
        val n = c.pinch(700.0, 900.0, 35.0, -60.0, 1.7)
        assertTrue(n.project(x, y, z, o)); assertEquals(735.0, o[0], 1e-6); assertEquals(840.0, o[1], 1e-6)
        assertEquals(c.dist / 1.7, n.dist, 1e-9)
        assertEquals(c, c.pinch(1.0, 1.0, 0.0, 0.0, Double.NaN))
    }

    @Test fun verTodo_dejaLasOchoEsquinasEnLaPantalla() {
        for ((w, h) in listOf(1080 to 2200, 2200 to 1080)) for (b in 0..330 step 30) for (p in listOf(0.0, 55.0, 88.0)) for (ex in listOf(1.0, 10.0)) {
            val c = Camera3(0.0, 0.0, 0.0, 50.0, b.toDouble(), p, ex, w, h).fit(box)
            for (i in 0 until 8) {
                assertTrue(c.project((if (i and 1 == 0) box.x0 else box.x1).toDouble(), (if (i and 2 == 0) box.y0 else box.y1).toDouble(), (if (i and 4 == 0) box.z0 else box.z1).toDouble(), o))
                assertTrue("$w $b $p $ex: ${o[0]} ${o[1]}", o[0] in 0.0..w.toDouble() && o[1] in 0.0..h.toDouble())
            }
        }
    }

    @Test fun cambiarLaAltura_sigueMirandoElMismoPunto() {
        val c = cam(); val n = c.tall(5.0)
        c.project(c.tx, c.ty, c.tz / c.ex, o); val a = o.copyOf(); n.project(c.tx, c.ty, c.tz / c.ex, o)
        assertEquals(a[0], o[0], 1e-6); assertEquals(a[1], o[1], 1e-6)
        assertEquals(c.tz, n.tall(1.0).tz, 1e-9)
    }

    @Test fun inclinacionYGiroConTope() {
        assertEquals(Camera3.MAX_PITCH, cam().orient(-30.0, 200.0).pitch, 0.0); assertEquals(330.0, cam().orient(-30.0, 200.0).bearing, 1e-9)
        assertFalse(cam().project(0.0, 0.0, 1e6, o))
    }

    @Test fun lasCurvasCaenEnCotasRedondas() {
        // La altura relativa más la base es un múltiplo del paso justo en las cotas redondas.
        for (oz in listOf(2561.37, -3.2, 0.0)) for (st in listOf(0.1, 0.5, 1.0, 5.0)) {
            val z = Math.floor(oz / st + 3) * st
            val q = (z - oz + Gl3.base(oz, st)) / st
            assertEquals(Math.rint(q), q, 1e-3)
        }
    }
}
