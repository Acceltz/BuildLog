package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * «Atrás» en el editor del esquema (hallazgo P5 del agente caótico, la pasada de caos de la 0.16.0): a mitad de un trazo ya no lo
 * borra sin preguntar. Si el trazo tiene los puntos mínimos se termina como con «Listo»; si no, se pregunta; si no hay nada
 * tocado, solo se suelta la herramienta.
 */
class EdBackTest {
    private lateinit var ed: Ed

    private fun px(p: P) = Offset(500f + 10f * p.x.toFloat(), 400f - 10f * p.y.toFloat())
    private fun tap(p: P) { ed.down(px(p)); ed.up() }

    @Before fun setUp() {
        ed = Ed(Sketch("b", "Atrás"))
        ed.dp = 1f
        ed.view = View2D.local(P(0.0, 0.0), 10.0, 1000, 800)
        ed.snap = false
    }

    @Test fun calzadaConVariosPuntos_atrasLaTermina() {
        ed.pick(Kind.ROAD)
        for (x in listOf(0.0, 10.0, 20.0, 30.0)) tap(P(x, 0.0))
        assertEquals(Ed.Back.FINISHED, ed.back())
        val road = ed.sk.els.single()
        assertEquals(Kind.ROAD, road.kind)
        assertEquals(4, road.pts.size)
        assertNull(ed.tool)
        assertTrue(ed.draft.isEmpty())
        assertTrue(ed.canUndo) // y se puede deshacer
    }

    @Test fun ejeConUnSoloPunto_pregunta_yNoBorraNada() {
        ed.pick(Kind.AXIS)
        tap(P(5.0, 5.0))
        assertEquals(Ed.Back.ASK, ed.back())
        // Mientras se pregunta, el trazo sigue ahí.
        assertEquals(1, ed.draft.size)
        assertEquals(Kind.AXIS, ed.tool)
        assertTrue(ed.sk.els.isEmpty())
        // «Descartar» (la respuesta) sí lo quita.
        ed.cancel()
        assertTrue(ed.draft.isEmpty()); assertNull(ed.tool)
    }

    @Test fun lineaConElPrimerPunto_pregunta() {
        ed.pick(Kind.LINE)
        tap(P(0.0, 0.0))
        assertEquals(Ed.Back.ASK, ed.back())
        assertEquals(1, ed.draft.size)
    }

    @Test fun mientrasMueveElMapa_tambienCuidaElTrazo() {
        ed.pick(Kind.WALK)
        tap(P(0.0, 0.0)); tap(P(0.0, 15.0))
        ed.hand = true
        assertEquals(Ed.Back.FINISHED, ed.back())
        assertEquals(Kind.WALK, ed.sk.els.single().kind)
    }

    @Test fun puntosRepetidos_noCuentanComoMinimo() {
        ed.pick(Kind.ROAD)
        tap(P(0.0, 0.0)); tap(P(0.0, 0.0))
        assertEquals(Ed.Back.ASK, ed.back())
        assertTrue(ed.sk.els.isEmpty())
    }

    @Test fun sinNadaTocado_soloSueltaLaHerramienta() {
        ed.pick(Kind.ROAD)
        assertEquals(Ed.Back.DONE, ed.back())
        assertNull(ed.tool)
        assertTrue(ed.sk.els.isEmpty())
    }

    @Test fun conAlgoEscogido_loSuelta() {
        ed.commit(ed.sk.copy(els = listOf(El(1, Kind.POINT, listOf(P(1.0, 1.0)), "P1"))))
        ed.sel = 1L
        assertEquals(Ed.Back.DONE, ed.back())
        assertNull(ed.sel)
        assertEquals(1, ed.sk.els.size)
    }

    @Test fun poniendoSobreElMapa_soloCancelaEso() {
        ed.placing = true
        assertEquals(Ed.Back.DONE, ed.back())
        assertFalse(ed.placing)
    }
}
