package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Tarea 1.4: cómo se mueve el dibujo con los dedos ([Ed.down], [Ed.move], [Ed.up]). La vista solo cambia cuando los dedos la
 * mueven (o un botón); dibujar no la mueve; lo escogido solo se mueve desde sus círculos; arrastrar un punto lo reubica y
 * «Deshacer» lo devuelve.
 */
class EdMoveTest {
    /** Una vista que anota qué le piden. */
    private class FakePort : Port {
        val calls = ArrayList<String>()
        var dx = 0f; var dy = 0f
        override fun pan(dx: Float, dy: Float) { calls += "pan"; this.dx += dx; this.dy += dy }
        override fun zoom(z: Float, fx: Float, fy: Float) { calls += "zoom" }
        override fun fit(b: Box?) { calls += "fit" }
        override fun goTo(lat: Double, lon: Double) { calls += "goTo" }
    }

    private val point = El(1, Kind.POINT, listOf(P(10.0, 10.0)), "P1", h = 0.5)
    private val line = El(2, Kind.LINE, listOf(P(-20.0, -10.0), P(20.0, -10.0)))
    private lateinit var ed: Ed
    private lateinit var port: FakePort

    /** 10 px por metro; el (0, 0) del dibujo en el píxel (500, 400). */
    private fun px(p: P) = Offset(500f + 10f * p.x.toFloat(), 400f - 10f * p.y.toFloat())

    private fun drag(from: Offset, to: Offset, steps: Int = 5) {
        ed.down(from)
        for (i in 1..steps) ed.move(from + (to - from) * (i / steps.toFloat()))
        ed.up()
    }
    private fun tap(at: Offset) { ed.down(at); ed.up() }

    @Before fun setUp() {
        ed = Ed(Sketch("m", "Mover", els = listOf(point, line)))
        ed.dp = 1f
        ed.view = View2D.local(P(0.0, 0.0), 10.0, 1000, 800)
        ed.snap = false
        port = FakePort()
        ed.port = port
    }

    @Test fun mover_unDedoMueveElDibujoYNoEscoge() {
        assertNull(ed.tool)
        drag(Offset(300f, 600f), Offset(400f, 650f))
        assertEquals(listOf("pan"), port.calls.distinct())
        assertEquals(100f, port.dx, 0.01f); assertEquals(50f, port.dy, 0.01f)
        assertNull(ed.sel)
        assertFalse(ed.canUndo)
    }

    @Test fun unToqueEscoge_yUnToqueEnLoVacioSuelta() {
        tap(px(P(10.0, 10.0)))
        assertEquals(1L, ed.sel)
        assertTrue(port.calls.isEmpty())
        tap(Offset(900f, 100f))
        assertNull(ed.sel)
    }

    @Test fun arrastrarUnPuntoYaPuesto_loReubicaYDeshacerLoDevuelve() {
        tap(px(P(10.0, 10.0)))
        drag(px(P(10.0, 10.0)), px(P(15.0, 12.0)))
        assertTrue("no movió la vista", port.calls.isEmpty())
        val moved = ed.sk.els.first { it.id == 1L }.pts[0]
        assertEquals(15.0, moved.x, 1e-3); assertEquals(12.0, moved.y, 1e-3)
        assertTrue(ed.canUndo)
        ed.undo()
        assertEquals(P(10.0, 10.0), ed.sk.els.first { it.id == 1L }.pts[0])
    }

    @Test fun loEscogidoNoSeCorreSinQuerer() {
        // Escogida la línea, arrastrar sobre ella lejos de sus círculos mueve el mapa, no la línea.
        tap(px(P(-10.0, -10.0)))
        assertEquals(2L, ed.sel)
        val before = ed.sk
        drag(px(P(-12.0, -10.0)), px(P(-12.0, -2.0)))
        assertSame(before, ed.sk)
        assertEquals(listOf("pan"), port.calls.distinct())
        // Desde su círculo del extremo sí cambia su forma.
        port.calls.clear()
        drag(px(P(20.0, -10.0)), px(P(25.0, -10.0)))
        assertEquals(25.0, ed.sk.els.first { it.id == 2L }.pts[1].x, 1e-3)
        assertTrue(port.calls.isEmpty())
        // Y desde el círculo azul (a mitad de la línea) se mueve entera.
        drag(px(P(2.5, -10.0)), px(P(2.5, -5.0)))
        val l = ed.sk.els.first { it.id == 2L }.pts
        assertEquals(-5.0, l[0].y, 1e-3); assertEquals(-5.0, l[1].y, 1e-3)
    }

    @Test fun dibujar_ponePuntosSinMoverLaVista() {
        ed.pick(Kind.LINE)
        tap(px(P(0.0, 0.0)))
        tap(px(P(30.0, 0.0)))
        assertTrue(port.calls.isEmpty())
        val added = ed.sk.els.last()
        assertEquals(Kind.LINE, added.kind)
        assertEquals(30.0, Geom.length(added.pts), 1e-3)
    }

    @Test fun dibujando_moverElMapaConUnDedoSinPerderLosPuntos() {
        ed.pick(Kind.ROAD, ed.defaults(Kind.ROAD))
        tap(px(P(0.0, 0.0)))
        tap(px(P(20.0, 0.0)))
        assertEquals(2, ed.draft.size)
        ed.hand = true
        drag(Offset(200f, 200f), Offset(260f, 200f))
        assertEquals(listOf("pan"), port.calls.distinct())
        assertEquals(2, ed.draft.size)
        ed.hand = false
        tap(px(P(40.0, 5.0)))
        assertEquals(3, ed.draft.size)
        ed.finish()
        assertEquals(Kind.ROAD, ed.sk.els.last().kind)
    }

    @Test fun estructurales_variasSeguidasConSuNumero() {
        ed.pick(Kind.COLUMN, ed.defaults(Kind.COLUMN))
        tap(px(P(0.0, 20.0)))
        tap(px(P(5.0, 20.0)))
        tap(px(P(10.0, 20.0)))
        assertEquals(listOf("Columna 1", "Columna 2", "Columna 3"), ed.sk.els.filter { it.kind == Kind.COLUMN }.map { it.name })
        assertEquals(Kind.COLUMN, ed.tool)
    }
}
