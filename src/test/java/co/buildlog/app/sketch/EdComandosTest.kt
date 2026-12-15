package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Arreglos del editor de la auditoría 2026-12-14 (hallazgos 9, 12, 13 y 15). */
class EdComandosTest {
    private lateinit var ed: Ed

    /** 10 px por metro; el (0, 0) del dibujo en el píxel (500, 400). */
    private fun px(p: P) = Offset(500f + 10f * p.x.toFloat(), 400f - 10f * p.y.toFloat())
    private fun tap(p: P) { ed.down(px(p)); ed.up() }

    @Before fun setUp() {
        ed = Ed(Sketch("c", "Comandos", els = listOf(El(1, Kind.FOOTING, listOf(P(0.0, 0.0)), "Z-1", w = 1.5, len = 1.5))))
        ed.dp = 1f
        ed.view = View2D.local(P(0.0, 0.0), 10.0, 1000, 800)
        ed.snap = false
    }

    @Test fun otroComando_noHeredaElPuntoBaseNiElImanDelAnterior() {
        var cancelado = false
        ed.pickBase = P(3.0, 3.0); ed.pickSnap = true; ed.ghost = listOf(P(3.0, 3.0)); ed.pickCanDone = true
        ed.pickDone = {}; ed.pickCancel = { cancelado = true }; ed.picker = {}
        ed.stopPick()
        assertTrue(cancelado)
        assertNull(ed.picker); assertNull(ed.pickBase); assertNull(ed.pickDone); assertNull(ed.pickCancel)
        assertFalse(ed.pickSnap); assertFalse(ed.pickCanDone); assertTrue(ed.ghost.isEmpty())
        // Escoger una herramienta de dibujo termina el comando de toques.
        ed.picker = {}; ed.pickSnap = true
        ed.pick(Kind.LINE)
        assertNull(ed.picker); assertFalse(ed.pickSnap)
    }

    @Test fun porCapa_loSiguienteNoSaleDelColorDelAnterior() {
        ed.curColor = 1
        ed.pick(Kind.LINE)
        tap(P(0.0, 10.0)); tap(P(10.0, 10.0))
        assertEquals(1, ed.sk.els.last().color)
        ed.curColor = 0 // «Por capa»
        ed.pick(Kind.LINE)
        tap(P(0.0, 20.0)); tap(P(10.0, 20.0))
        assertEquals(0, ed.sk.els.last().color)
        assertEquals("", ed.sk.els.last().layer)
    }

    @Test fun matriz_numeraSeguidoYEsRapida() {
        ed.selectAll()
        val t = System.nanoTime()
        ed.arrayTargets(100, 100, 2.0, 2.0)
        val ms = (System.nanoTime() - t) / 1e6
        assertEquals(10_000, ed.sk.els.size)
        // Ids sin repetir y nombres numerados de corrido.
        assertEquals(10_000, ed.sk.els.map { it.id }.toSet().size)
        assertEquals(setOf("Z-1") + (1..9_999).map { "Zapata $it" }, ed.sk.els.map { it.name }.toSet())
        assertTrue("matriz de 10.000 en $ms ms", ms < 2_000)
        // Un solo paso de deshacer.
        ed.undo()
        assertEquals(1, ed.sk.els.size)
    }

    @Test fun cerrarTocandoElPrimerPunto_noRepiteElVertice() {
        ed.pick(Kind.PLINE)
        tap(P(30.0, 30.0)); tap(P(50.0, 30.0)); tap(P(50.0, 50.0))
        tap(P(30.2, 30.1)) // cerca del primero: el imán (prendido de fábrica) lo pega exacto encima
        assertEquals(ed.draft.first(), ed.draft.last())
        ed.finish(close = true)
        val e = ed.sk.els.last()
        assertTrue(e.closed)
        assertEquals(3, e.pts.size)
        assertNotNull(EditOps.offset(e, 1.0, P(40.0, 40.0), 0))
    }
}
