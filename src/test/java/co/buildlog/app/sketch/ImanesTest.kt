package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 0.19.0 (pedido del usuario): los imanes de AutoCAD que sirven en obra y el cursor separado del dedo.
 */
class ImanesTest {
    private val all = Snap.entries.toSet()

    private fun geo(vararg els: El) = SnapGeo.of(els.toList())

    @Test fun interseccion_dosLineasQueSeCruzan() {
        val g = geo(El(1, Kind.LINE, listOf(P(0.0, 0.0), P(10.0, 10.0))), El(2, Kind.LINE, listOf(P(0.0, 10.0), P(10.0, 0.0))))
        val s = Osnap.find(g, P(5.3, 4.8), 1.0, setOf(Snap.INT))!!
        assertEquals(Snap.INT, s.mode)
        assertEquals(5.0, s.p.x, 1e-9); assertEquals(5.0, s.p.y, 1e-9)
    }

    @Test fun perpendicular_desdeElPuntoAnterior() {
        val g = geo(El(1, Kind.LINE, listOf(P(0.0, 0.0), P(10.0, 0.0))))
        val s = Osnap.find(g, P(3.2, 0.4), 1.0, setOf(Snap.PERP), base = P(3.0, 7.0))!!
        assertEquals(Snap.PERP, s.mode)
        assertEquals(3.0, s.p.x, 1e-9); assertEquals(0.0, s.p.y, 1e-9)
    }

    @Test fun tangente_cuadranteYCentro_deUnCirculo() {
        val c = El(1, Kind.CIRCLE, listOf(P(0.0, 0.0), P(2.0, 0.0)))
        // Desde (4, 0) las tangentes tocan en x = r²/d = 1.
        val t = Osnap.find(geo(c), P(1.0, 1.8), 0.5, setOf(Snap.TAN), base = P(4.0, 0.0))!!
        assertEquals(1.0, t.p.x, 1e-9); assertEquals(Math.sqrt(3.0), t.p.y, 1e-9)
        val q = Osnap.find(geo(c), P(0.1, 2.1), 0.5, setOf(Snap.QUAD))!!
        assertEquals(0.0, q.p.x, 1e-9); assertEquals(2.0, q.p.y, 1e-9)
        assertEquals(Snap.CENTER, Osnap.find(geo(c), P(0.2, -0.1), 0.5, all)!!.mode)
    }

    @Test fun cercano_soloSiNoHayOtro() {
        val g = geo(El(1, Kind.LINE, listOf(P(0.0, 0.0), P(10.0, 0.0))))
        val n = Osnap.find(g, P(3.3, 0.2), 0.5, all)!!
        assertEquals(Snap.NEAR, n.mode)
        assertEquals(3.3, n.p.x, 1e-9); assertEquals(0.0, n.p.y, 1e-9)
        // Cerca de la mitad gana el punto medio aunque el cercano esté más cerca.
        assertEquals(Snap.MID, Osnap.find(g, P(5.2, 0.1), 0.5, all)!!.mode)
        assertNull(Osnap.find(g, P(3.3, 0.2), 0.5, Snap.DEFAULT))
    }

    @Test fun arco_soloEnSuTramo() {
        // Medio círculo de arriba: (2,0) → (0,2) → (-2,0).
        val g = geo(El(1, Kind.ARC, listOf(P(2.0, 0.0), P(0.0, 2.0), P(-2.0, 0.0))))
        assertNotNull(Osnap.find(g, P(0.0, 1.9), 0.3, setOf(Snap.QUAD)))
        assertNull(Osnap.find(g, P(0.0, -1.9), 0.3, setOf(Snap.QUAD)))
        assertEquals(Snap.MID, Osnap.find(g, P(0.1, 2.05), 0.3, setOf(Snap.MID))!!.mode)
    }

    @Test fun enElEditor_seDiceAQueSePego_yElCursorSeparadoVaArribaDelDedo() {
        val ed = Ed(Sketch("i", "Imanes", els = listOf(El(1, Kind.LINE, listOf(P(0.0, 0.0), P(10.0, 0.0))))))
        ed.resize(IntSize(1000, 800)); ed.fitLocal()
        val v = ed.view
        fun at(x: Double, y: Double) = Offset(v.sx(P(x, y)), v.sy(P(x, y)))
        ed.pick(Kind.POINT)
        // Sin cursor separado: un toque cerca del extremo se pega a él.
        ed.down(at(10.05, 0.05))
        assertEquals(Snap.END, ed.snapMode)
        assertEquals(P(10.0, 0.0), ed.finger)
        ed.up()
        // Con cursor separado: arrastrando, el punto va 72 dp arriba del dedo.
        ed.aim = true; ed.snap = false
        ed.pick(Kind.POINT)
        val f = at(3.0, 3.0)
        ed.down(f); ed.move(Offset(f.x + 40f, f.y)); ed.move(Offset(f.x + 60f, f.y))
        val w = v.world(f.x + 60f, f.y - Ed.AIM_DP * ed.dp)
        val p = ed.finger!!
        assertEquals(w.x, p.x, 1e-9); assertEquals(w.y, p.y, 1e-9)
        assertEquals(Offset(f.x + 60f, f.y), ed.fingerPx)
        ed.up()
        assertNull(ed.fingerPx)
    }
}
