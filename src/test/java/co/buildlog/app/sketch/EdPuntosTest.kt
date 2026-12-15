package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Etapa 5.1: mover los puntos de lo dibujado. Escogido un elemento, cada punto suyo tiene un círculo blanco; arrastrarlo mueve
 * solo ese punto (líneas, cotas, vigas, ejes, calzadas y andenes) o esa esquina (rectángulo, zapata, columna, pedestal y caja:
 * la esquina de enfrente queda quieta). El círculo azul mueve el elemento entero. Un círculo blanco que caería encima del azul (a
 * menos de un dedo, 48 dp) no se muestra: así un elemento chico o lejano se sigue moviendo entero. Arrastrar un círculo no mueve
 * la vista; las medidas, las abscisas y los textos salen de los puntos nuevos; «Deshacer» lo devuelve de una vez.
 */
class EdPuntosTest {
    private class FakePort : Port {
        val calls = ArrayList<String>()
        override fun pan(dx: Float, dy: Float) { calls += "pan" }
        override fun zoom(z: Float, fx: Float, fy: Float) { calls += "zoom" }
        override fun fit(b: Box?) { calls += "fit" }
    }

    private lateinit var ed: Ed
    private lateinit var port: FakePort

    private fun px(p: P) = Offset(ed.view.sx(p), ed.view.sy(p))

    private fun drag(from: Offset, to: Offset, steps: Int = 6, release: Boolean = true) {
        ed.down(from)
        for (i in 1..steps) ed.move(from + (to - from) * (i / steps.toFloat()))
        if (release) ed.up()
    }

    private fun open(vararg els: El, geo: Boolean = false, view: View2D = View2D.local(P(0.0, 0.0), 10.0, 1000, 800)) {
        ed = Ed(Sketch("p", "Puntos", geo = geo, els = els.toList()))
        ed.dp = 1f
        ed.view = view
        ed.snap = false
        port = FakePort()
        ed.port = port
    }

    private fun el(id: Long) = ed.sk.els.first { it.id == id }
    private fun near(a: P, b: P, tol: Double = 1e-3) = abs(a.x - b.x) < tol && abs(a.y - b.y) < tol

    @Before fun setUp() { open() }

    // ---------- lo que ya hacía (congelado) ----------

    @Test fun lineasCotasVigasEjesCalzadasYAndenes_cadaPuntoSeMueveSolo() {
        for (k in listOf(Kind.LINE, Kind.DIM, Kind.BEAM, Kind.AXIS, Kind.ROAD, Kind.WALK)) {
            val pts = if (k.two) listOf(P(-20.0, -10.0), P(20.0, -10.0)) else listOf(P(-20.0, -10.0), P(0.0, -14.0), P(20.0, -10.0))
            open(El(7, k, pts, "E", w = 3.0, h = 1.0))
            ed.sel = 7L
            for (i in pts.indices) {
                val before = el(7).pts
                val to = before[i] + P(3.0, 4.0)
                drag(px(before[i]), px(to))
                val after = el(7).pts
                assertTrue("$k: el punto $i va a $to (quedó ${after[i]})", near(after[i], to))
                for (j in pts.indices) if (j != i) assertEquals("$k: el punto $j no se mueve", before[j], after[j])
            }
            assertTrue("$k: arrastrar un punto no mueve la vista", port.calls.isEmpty())
        }
    }

    @Test fun deshacer_devuelveElPuntoDeUnaVez_yRehacerLoVuelveAPoner() {
        open(El(1, Kind.AXIS, listOf(P(-20.0, 0.0), P(0.0, 5.0), P(20.0, 0.0)), "Eje 1"))
        ed.sel = 1L
        drag(px(P(20.0, 0.0)), px(P(26.0, 8.0)), steps = 30)
        assertTrue(near(el(1).pts[2], P(26.0, 8.0)))
        ed.undo()
        assertEquals(P(20.0, 0.0), el(1).pts[2])
        assertFalse("un solo paso en el historial", ed.canUndo)
        ed.redo()
        assertTrue(near(el(1).pts[2], P(26.0, 8.0)))
    }

    @Test fun atras_despuesDeMoverUnPunto_soloSuelta_yDeshacerSigueDevolviendolo() {
        open(El(1, Kind.LINE, listOf(P(-20.0, 0.0), P(20.0, 0.0))))
        ed.sel = 1L
        drag(px(P(20.0, 0.0)), px(P(20.0, 9.0)))
        assertEquals(Ed.Back.DONE, ed.back())
        assertNull(ed.sel)
        assertTrue("el punto movido se queda", near(el(1).pts[1], P(20.0, 9.0)))
        ed.undo()
        assertEquals(P(20.0, 0.0), el(1).pts[1])
    }

    @Test fun conElIman_elPuntoCaeEnLaCuadricula() {
        open(El(1, Kind.LINE, listOf(P(-20.0, 0.0), P(20.0, 0.0))))
        ed.snap = true
        ed.sel = 1L
        val (s, _) = ed.grid()
        drag(px(P(20.0, 0.0)), px(P(23.3, 6.6)))
        val q = el(1).pts[1]
        assertEquals(0.0, Math.IEEEremainder(q.x, s), 1e-9)
        assertEquals(0.0, Math.IEEEremainder(q.y, s), 1e-9)
    }

    @Test fun cercaDeOtroElemento_elPuntoSePegaASuPunto() {
        open(El(1, Kind.LINE, listOf(P(-20.0, 0.0), P(20.0, 0.0))), El(2, Kind.POINT, listOf(P(30.0, 10.0)), "P1"))
        ed.sel = 1L
        drag(px(P(20.0, 0.0)), px(P(29.2, 10.7)))
        assertEquals(P(30.0, 10.0), el(1).pts[1])
    }

    // ---------- lo nuevo ----------

    @Test fun esquinaDelRectangulo_cambiaSuTamano_yLaDeEnfrenteQuedaQuieta() {
        open(El(1, Kind.RECT, listOf(P(0.0, 0.0)), "Rectángulo 1", w = 10.0, len = 6.0))
        ed.sel = 1L
        // Esquinas: (-5,-3), (5,-3), (5,3), (-5,3); se arrastra la de arriba a la derecha.
        assertEquals(4, ed.handles(el(1)).size)
        drag(px(P(5.0, 3.0)), px(P(8.0, 5.0)))
        val r = el(1)
        assertEquals(13.0, r.w, 1e-3); assertEquals(8.0, r.len, 1e-3)
        assertTrue(near(r.pts[0], P(1.5, 1.0)))
        assertEquals(0.0, r.rot, 0.0)
        val cs = Geom.rect(r.pts[0], r.w, r.len, r.rot)
        assertTrue("la de enfrente quieta: ${cs[0]}", near(cs[0], P(-5.0, -3.0)))
        assertTrue("la arrastrada donde se soltó: ${cs[2]}", near(cs[2], P(8.0, 5.0)))
        assertTrue(port.calls.isEmpty())
        // Las medidas salen del tamaño nuevo.
        assertEquals("Rectángulo 1: 13,00 × 8,00 m, área 104,0 m²", Shapes.describe(r))
        ed.undo()
        assertEquals(10.0, el(1).w, 0.0); assertEquals(P(0.0, 0.0), el(1).pts[0])
    }

    @Test fun rectanguloGirado_laEsquinaSigueAlDedoYNoCambiaElGiro() {
        open(El(1, Kind.RECT, listOf(P(2.0, 1.0)), w = 12.0, len = 8.0, rot = 30.0))
        ed.sel = 1L
        val cs = Geom.rect(P(2.0, 1.0), 12.0, 8.0, 30.0)
        val to = cs[1] + P(2.5, -1.5)
        drag(px(cs[1]), px(to))
        val r = el(1)
        val now = Geom.rect(r.pts[0], r.w, r.len, r.rot)
        assertEquals(30.0, r.rot, 0.0)
        assertTrue("la de enfrente quieta", near(now[3], cs[3]))
        assertTrue("la arrastrada sigue al dedo", near(now[1], to))
    }

    @Test fun zapata_cambiaDeTamanoDesdeUnaEsquina_ySuAltoYNombreSeQuedan() {
        open(El(1, Kind.FOOTING, listOf(P(0.0, 0.0)), "Zapata 1", w = 12.0, len = 12.0, d = 0.4))
        ed.sel = 1L
        drag(px(P(-6.0, -6.0)), px(P(-8.0, -7.0)))
        val z = el(1)
        assertEquals(14.0, z.w, 1e-3); assertEquals(13.0, z.len, 1e-3)
        assertEquals(0.4, z.d, 0.0); assertEquals("Zapata 1", z.name)
        assertTrue(near(Geom.rect(z.pts[0], z.w, z.len, z.rot)[2], P(6.0, 6.0)))
    }

    @Test fun elCirculoAzulNoTapaNingunPunto_yMueveTodoElEje() {
        // Eje simétrico: a la mitad del largo cae justo su punto del medio. Antes el azul quedaba encima de ese punto y no se podía
        // mover el eje entero desde ahí.
        val pts = listOf(P(-20.0, -10.0), P(0.0, -14.0), P(20.0, -10.0))
        open(El(1, Kind.AXIS, pts, "Eje 1"))
        ed.sel = 1L
        val m = ed.moveHandle(el(1))
        for (q in ed.handles(el(1))) assertTrue("blanco en $q pegado al azul en $m", hypot(ed.view.sx(q) - ed.view.sx(m), ed.view.sy(q) - ed.view.sy(m)) >= 48f)
        drag(px(m), px(m + P(0.0, 5.0)))
        assertEquals(pts.map { it + P(0.0, 5.0) }, el(1).pts.map { P(Math.round(it.x * 1000) / 1000.0, Math.round(it.y * 1000) / 1000.0) })
    }

    @Test fun elementoChicoOLejano_sinCirculosBlancos_seMueveEntero() {
        // Línea de 4 m a 10 px por metro (40 px): sus puntos caerían encima del azul.
        open(El(1, Kind.LINE, listOf(P(-2.0, 0.0), P(2.0, 0.0))), El(2, Kind.COLUMN, listOf(P(10.0, 10.0)), "Columna 1", w = 0.3, len = 0.3))
        ed.sel = 1L
        assertTrue(ed.handles(el(1)).isEmpty())
        drag(px(P(2.0, 0.0)), px(P(2.0, 6.0)))
        assertTrue("se movió entera", near(el(1).pts[0], P(-2.0, 6.0)) && near(el(1).pts[1], P(2.0, 6.0)))
        ed.sel = 2L
        assertTrue(ed.handles(el(2)).isEmpty())
        drag(px(P(10.15, 10.15)), px(P(12.15, 10.15)))
        assertTrue(near(el(2).pts[0], P(12.0, 10.0)))
        assertEquals(0.3, el(2).w, 0.0)
        // Acercando, los círculos aparecen.
        ed.view = View2D.local(P(0.0, 0.0), 100.0, 1000, 800)
        ed.sel = 1L
        assertEquals(2, ed.handles(el(1)).size)
    }

    @Test fun puntoYTexto_noTienenCirculosBlancos_elAzulLosMueve() {
        open(El(1, Kind.POINT, listOf(P(0.0, 0.0)), "P1"), El(2, Kind.TEXT, listOf(P(20.0, 0.0)), "Nota"))
        assertTrue(ed.handles(el(1)).isEmpty()); assertTrue(ed.handles(el(2)).isEmpty())
    }

    @Test fun sobreElMapaEnMagnaSirgas_elPuntoQuedaDondeSeSuelta_yLaAbscisaYLasMedidasLoSiguen() {
        // Vista como la del mapa: metros del Origen Nacional (millones), girada por la convergencia y con 4 px por metro.
        val g = Math.toRadians(1.3); val s = 4.0
        val view = View2D(4_880_000.0, 2_070_000.0, s * cos(g), s * sin(g), s * sin(g), -s * cos(g), 540.0, 900.0)
        val eje = El(1, Kind.AXIS, listOf(P(4_879_950.0, 2_070_000.0), P(4_880_000.0, 2_070_020.0), P(4_880_060.0, 2_070_000.0)), "Eje 1")
        val p1 = El(2, Kind.POINT, listOf(P(4_880_040.0, 2_069_990.0)), "P1")
        open(eje, p1, geo = true, view = view)
        val before = ed.sk.chainage(p1.pts[0])!!.second.k
        ed.sel = 1L
        val from = px(eje.pts[2]); val to = from + Offset(60f, -40f)
        drag(from, to, release = false)
        // Mientras se arrastra, las medidas ya dicen el largo nuevo.
        val moving = ed.measure()!!
        ed.up()
        val q = el(1).pts[2]
        assertTrue("queda bajo el dedo: $q vs ${view.world(to.x, to.y)}", near(q, view.world(to.x, to.y)))
        val nuevo = Geom.length(el(1).pts)
        assertTrue(moving, moving.contains(Geom.num(nuevo, 1) + " m"))
        assertNotEquals(before, ed.sk.chainage(p1.pts[0])!!.second.k, 1e-3)
        // El JSON sigue igual (versión 2) y lleva el punto nuevo.
        val back = SketchJson.read(SketchJson.write(ed.sk))
        assertTrue(SketchJson.write(ed.sk).contains("\"v\":2"))
        assertTrue(near(back.els.first { it.id == 1L }.pts[2], q, 1e-6))
        assertTrue(port.calls.isEmpty())
    }

    @Test fun arrastrarElPapelLejosDeLosCirculos_mueveLaVistaComoAntes() {
        open(El(1, Kind.RECT, listOf(P(0.0, 0.0)), w = 10.0, len = 6.0))
        ed.sel = 1L
        val before = ed.sk
        drag(Offset(100f, 700f), Offset(160f, 650f))
        assertSame(before, ed.sk)
        assertEquals(listOf("pan"), port.calls.distinct())
    }
}
