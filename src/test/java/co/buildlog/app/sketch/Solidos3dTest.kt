package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * 0.19.0 (pedido del usuario): bloques en 3D con sus medidas, escogiendo 2D o 3D. La altura en la vista inclinada se compara con
 * una cámara hecha a mano; el mapa (vista sacada de cuatro puntos) debe dar lo mismo.
 */
class Solidos3dTest {
    /** La cámara a mano: a [depth] px del centro, inclinada [pitch], girada [bearing]; [s] px por metro en el centro. */
    private fun manual(p: P, z: Double, s: Double, bearing: Double, pitch: Double, cx: Double, cy: Double, depth: Double): Pair<Double, Double> {
        val t = Math.toRadians(bearing); val f = Math.toRadians(pitch)
        val u = p.x * cos(t) - p.y * sin(t); val v = p.x * sin(t) + p.y * cos(t)
        val dm = depth / s
        val w = (v * sin(f) - z * cos(f) + dm) / dm
        return (cx + s * u / w) to (cy - s * (v * cos(f) + z * sin(f)) / w)
    }

    @Test fun camara_laAlturaComoUnaCamaraDeVerdad() {
        val v = View2D.camera(P(0.0, 0.0), 10.0, 30.0, 50.0, 500.0, 400.0, 1200.0)
        for ((p, z) in listOf(P(3.0, 4.0) to 2.0, P(-7.0, 1.0) to -1.5, P(0.0, 0.0) to 5.0)) {
            val (x, y) = manual(p, z, 10.0, 30.0, 50.0, 500.0, 400.0, 1200.0)
            assertEquals(x, v.sx3(p, z).toDouble(), 1e-3); assertEquals(y, v.sy3(p, z).toDouble(), 1e-3)
        }
        // Desde arriba la altura no se ve.
        val top = View2D.camera(P(0.0, 0.0), 10.0, 30.0, 0.0, 500.0, 400.0, 1200.0)
        assertFalse(top.tall)
        assertEquals(top.sy(P(3.0, 4.0)), top.sy3(P(3.0, 4.0), 9.0), 1e-4f)
        // Con lupa, también con altura.
        val z = v.zoomedAt(500f, 400f, 2.0, 100f, 100f)
        assertEquals(100.0 + 2 * (v.sx3(P(1.0, 1.0), 3.0) - 500.0), z.sx3(P(1.0, 1.0), 3.0).toDouble(), 1e-3)
    }

    @Test fun mapa_laVistaDeCuatroPuntosDaLaMismaAltura() {
        val cam = View2D.camera(P(1000.0, 2000.0), 4.0, -20.0, 40.0, 540.0, 960.0, 2880.0)
        val world = listOf(P(900.0, 1900.0), P(1100.0, 1900.0), P(1100.0, 2100.0), P(900.0, 2100.0))
        val fit = View2D.fit4(P(1000.0, 2000.0), world, world.map { cam.sx(it) to cam.sy(it) })!!.lifted(40.0)
        for ((p, z) in listOf(P(1010.0, 2020.0) to 3.0, P(980.0, 1990.0) to -2.0)) {
            assertEquals(cam.sx3(p, z).toDouble(), fit.sx3(p, z).toDouble(), 0.05)
            assertEquals(cam.sy3(p, z).toDouble(), fit.sy3(p, z).toDouble(), 0.05)
        }
    }

    @Test fun caras_conSusMedidasYSoloEn3D() {
        val col = El(1, Kind.COLUMN, listOf(P(0.0, 0.0)), w = 0.4, len = 0.3, d = 2.5)
        assertTrue(Solids.faces(col).isEmpty()) // en 2D
        val f = Solids.faces(col.copy(solid = true))
        assertEquals(5, f.size) // cuatro lados y la tapa
        assertEquals(2.5, f.maxOf { it.z.max() }, 1e-12); assertEquals(0.0, f.minOf { it.z.min() }, 1e-12)
        // La zapata va bajo el terreno con su espesor; sin espesor, el de fábrica; con nivel escrito, desde ahí.
        val zap = El(2, Kind.FOOTING, listOf(P(0.0, 0.0)), w = 1.5, len = 1.5, d = 0.35, solid = true)
        assertEquals(-0.35, Solids.base(zap), 1e-12)
        assertEquals(-Solids.fallback(Kind.FOOTING), Solids.base(zap.copy(d = 0.0)), 1e-12)
        assertEquals(-1.8, Solids.faces(zap.copy(lv = -1.8)).minOf { it.z.min() }, 1e-12)
        // La viga: un prisma por tramo; la caja: paredes huecas y fondo.
        val viga = El(3, Kind.BEAM, listOf(P(0.0, 0.0), P(5.0, 0.0), P(5.0, 4.0)), w = 0.3, d = 0.45, solid = true)
        assertEquals(10, Solids.faces(viga).size)
        val caja = El(4, Kind.PIT, listOf(P(0.0, 0.0)), w = 1.0, len = 1.0, d = 1.2, solid = true)
        assertEquals(4 + 4 + 4 + 1, Solids.faces(caja).size)
        // Lo que no puede ir en 3D no tiene caras aunque lo pida.
        assertTrue(Solids.faces(El(5, Kind.LINE, listOf(P(0.0, 0.0), P(1.0, 0.0)), solid = true)).isEmpty())
    }

    @Test fun ponerEn3D_desdeLaCinta() {
        val ed = Ed(Sketch("s", "S"))
        ed.solid3d = true
        ed.pick(Kind.COLUMN)
        ed.placeAt(P(1.0, 1.0))
        assertTrue(ed.sk.els.single().solid)
        ed.solid3d = false
        ed.placeAt(P(3.0, 1.0))
        assertFalse(ed.sk.els.last().solid)
        // Lo que no es estructural no cambia.
        ed.solid3d = true
        assertFalse(ed.defaults(Kind.LINE).solid)
    }
}
