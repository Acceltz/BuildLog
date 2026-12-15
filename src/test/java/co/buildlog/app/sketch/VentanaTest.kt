package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.19.0 (pedido del usuario): escoger con una ventana y escalar con una medida conocida (también el plano de fondo).
 */
class VentanaTest {
    private fun line(id: Long, a: P, b: P) = El(id, Kind.LINE, listOf(a, b))

    @Test fun ventana_haciaLaDerechaSoloLoDeAdentro_haciaLaIzquierdaTambienLoQueToca() {
        val q = listOf(P(0.0, 0.0), P(10.0, 0.0), P(10.0, 10.0), P(0.0, 10.0))
        val adentro = line(1, P(1.0, 1.0), P(9.0, 9.0))
        val cruza = line(2, P(5.0, 5.0), P(15.0, 5.0))
        val atraviesa = line(3, P(-5.0, 5.0), P(15.0, 6.0)) // sin vértices adentro
        val afuera = line(4, P(20.0, 20.0), P(30.0, 30.0))
        val els = listOf(adentro, cruza, atraviesa, afuera)
        assertEquals(listOf(1L), Window.pick(els, q, crossing = false) { Shapes.of(it) })
        assertEquals(listOf(1L, 2L, 3L), Window.pick(els, q, crossing = true) { Shapes.of(it) })
    }

    @Test fun enElEditor_arrastrarConEscogerVarios_escoge() {
        val sk = Sketch("v", "Ventana", els = listOf(line(1, P(1.0, 1.0), P(2.0, 2.0)), line(2, P(1.5, 1.0), P(50.0, 1.0)), line(3, P(40.0, 40.0), P(41.0, 41.0))))
        val ed = Ed(sk)
        ed.resize(IntSize(1000, 800))
        ed.fitLocal()
        ed.many = true
        val v = ed.view
        fun at(x: Double, y: Double) = Offset(v.sx(P(x, y)), v.sy(P(x, y)))
        // Hacia la derecha, de (0,0) a (3,3): solo la primera queda entera adentro.
        ed.down(at(0.0, 3.0)); ed.move(at(1.5, 1.5)); ed.move(at(3.0, 0.0)); ed.up()
        assertEquals(setOf(1L), ed.picked)
        // Hacia la izquierda, la misma ventana: también la que la toca.
        ed.down(at(3.0, 3.0)); ed.move(at(1.5, 1.5)); ed.move(at(0.0, 0.0)); ed.up()
        assertEquals(setOf(1L, 2L), ed.picked)
    }

    @Test fun escalarConReferencia_tambienElPlanoDeFondo() {
        val base = co.buildlog.app.sketch.dxfin.PlanBase("p", "plano.dwg", co.buildlog.app.sketch.dxfin.How.MANUAL, 0,
            co.buildlog.app.sketch.dxfin.Fit(P(0.0, 0.0), P(100.0, 100.0), 1.0, 0.0), null)
        val ed = Ed(Sketch("e", "Escala", els = listOf(line(1, P(100.0, 100.0), P(110.0, 100.0))), base = base, geo = true))
        ed.sel = 1
        // La cota dice 1 m donde el dibujo mide 10: factor 0,1 alrededor de (100, 100).
        ed.scaleWith(P(100.0, 100.0), 0.1, plan = true)
        val e = ed.sk.els.single()
        assertEquals(1.0, (e.pts[1] - e.pts[0]).len(), 1e-9)
        val f = ed.sk.base!!.fit
        assertEquals(0.1, f.scale, 1e-12)
        val w = f.map(P(10.0, 0.0))
        assertEquals(101.0, w.x, 1e-9); assertEquals(100.0, w.y, 1e-9)
        // Un solo paso de deshacer.
        ed.undo()
        assertEquals(1.0, ed.sk.base!!.fit.scale, 1e-12)
        assertTrue((ed.sk.els.single().pts[1] - ed.sk.els.single().pts[0]).len() > 9.9)
    }
}
