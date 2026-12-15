package co.buildlog.app

import co.buildlog.app.camera.MarkAside
import co.buildlog.app.camera.MarkDesign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Etapa 7: el minimapa y la rosa de los vientos como piezas aparte de la marca (dónde van y cómo se guarda la opción). */
class MarkAsideTest {
    private val w = 1000f; private val h = 750f; private val m = 20f

    private fun overlaps(x: Float, y: Float, pw: Float, ph: Float, r: FloatArray) = !(x + pw <= r[0] || x >= r[2] || y + ph <= r[1] || y >= r[3])

    @Test fun marcaAbajoALaDerecha_laPiezaVaAbajoALaIzquierda() {
        val mark = floatArrayOf(600f, 600f, 980f, 730f)
        val (x, y, top) = MarkAside.corner(w, h, mark, 140f, 240f, m)
        assertEquals(m, x); assertEquals(h - m - 240f, y); assertFalse(top)
        assertFalse(overlaps(x, y, 140f, 240f, mark))
    }

    @Test fun marcaArribaALaIzquierda_laPiezaVaArribaALaDerecha() {
        val (x, y, top) = MarkAside.corner(w, h, floatArrayOf(20f, 20f, 400f, 200f), 140f, 140f, m)
        assertEquals(w - m - 140f, x); assertEquals(m, y); assertTrue(top)
    }

    @Test fun barraDeLadoALado_laPiezaSeVaAlOtroLadoALoAlto() {
        // Una barra abajo de todo el ancho: ninguna esquina de abajo sirve.
        val bar = floatArrayOf(0f, 650f, 1000f, 750f)
        val (x, y, top) = MarkAside.corner(w, h, bar, 140f, 240f, m)
        assertTrue(top); assertFalse(overlaps(x, y, 140f, 240f, bar))
    }

    @Test fun sinMarca_abajoALaDerecha() {
        val (x, y, _) = MarkAside.corner(w, h, null, 100f, 100f, m)
        assertEquals(w - m - 100f, x); assertEquals(h - m - 100f, y)
    }

    @Test fun rosaDeLosVientos_seGuardaSoloSiSePrende() {
        assertEquals("", MarkDesign().encode())
        val d = MarkDesign(rose = true, map = true)
        assertEquals("map=true;rose=true", d.encode())
        assertEquals(d, MarkDesign.of(d.encode()))
        // Un valor raro no rompe lo demás.
        assertEquals(MarkDesign(map = true), MarkDesign.of("map=true;rose=quizas"))
    }

    /** Auditoría 2026-12-14 (hallazgo 18): los minimapas que ya no son de ninguna foto se borran; los recientes no. */
    @Test fun minimapasSinFoto_seBorran() {
        val d = kotlin.io.path.createTempDirectory("minimapas").toFile()
        val viejo = java.io.File(d, "a.jpg.png").apply { writeText("x"); setLastModified(1_000L) }
        val usado = java.io.File(d, "b.jpg.png").apply { writeText("x"); setLastModified(1_000L) }
        val nuevo = java.io.File(d, "c.jpg.png").apply { writeText("x") }
        assertEquals(1, co.buildlog.app.camera.MiniMap.clean(d, setOf("b.jpg"), before = 10_000L))
        assertFalse(viejo.exists()); assertTrue(usado.exists()); assertTrue(nuevo.exists())
        d.deleteRecursively()
    }
}
