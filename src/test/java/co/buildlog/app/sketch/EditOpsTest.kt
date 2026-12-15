package co.buildlog.app.sketch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Etapa 7: «Dibujar» (arco, nube, cotas) y «Editar» (girar, escalar, reflejar, paralela, matriz, descomponer, igualar). */
class EditOpsTest {
    private fun near(a: P, b: P, tol: Double = 1e-6) = assertTrue("$a ≠ $b", (a - b).len() <= tol)

    @Test fun arco_porTresPuntos() {
        val pts = Draw2.arc(P(1.0, 0.0), P(0.0, 1.0), P(-1.0, 0.0))
        near(pts.first(), P(1.0, 0.0)); near(pts.last(), P(-1.0, 0.0))
        // Pasa por arriba (por el punto del medio), con radio 1.
        assertTrue(pts.all { abs(it.len() - 1) < 1e-9 && it.y >= -1e-9 })
        // En línea: la recta.
        assertEquals(2, Draw2.arc(P(0.0, 0.0), P(1.0, 0.0), P(2.0, 0.0)).size)
    }

    @Test fun nube_cerradaHaciaAfuera_comoCadCraft() {
        val sq = listOf(P(0.0, 0.0), P(10.0, 0.0), P(10.0, 10.0), P(0.0, 10.0))
        val c = Draw2.cloud(sq, 2.0)!!
        // 4 lados de 10 m con arcos de 2 m: 20 arcos de 8 tramos.
        assertEquals(20 * 8, c.size)
        // Las panzas salen del cuadrado (hacia afuera), nunca hacia adentro.
        assertTrue(c.any { it.y < -0.1 }); assertTrue(c.none { it.x > 0.5 && it.x < 9.5 && it.y > 0.5 && it.y < 9.5 })
        // Igual en el otro sentido (se endereza contra el reloj).
        assertEquals(c.size, Draw2.cloud(sq.reversed(), 2.0)!!.size)
        assertNull(Draw2.cloud(listOf(P(0.0, 0.0), P(1.0, 0.0), P(2.0, 0.0)), 1.0))
        // El bulge de CADCraft es un arco de unos 110°.
        assertEquals(110.0, Math.toDegrees(4 * kotlin.math.atan(Draw2.CLOUD_BULGE)), 0.5)
    }

    @Test fun cotas_miden() {
        val lin = Draw2.dimLinear(P(0.0, 0.0), P(12.5, 3.0), P(6.0, 8.0), 1.0)
        assertTrue(lin.filterIsInstance<PText>().any { it.s == "12,50 m" })
        val ver = Draw2.dimLinear(P(0.0, 0.0), P(12.5, 3.0), P(20.0, 1.5), 1.0)
        assertTrue(ver.filterIsInstance<PText>().any { it.s == "3,00 m" })
        val ang = Draw2.dimAngle(P(0.0, 0.0), P(10.0, 0.0), P(0.0, 10.0), 1.0)
        assertTrue(ang.filterIsInstance<PText>().any { it.s == "90,0°" })
        assertTrue(Draw2.dimRadius(P(0.0, 0.0), P(3.0, 4.0), 1.0, dia = true).filterIsInstance<PText>().any { it.s == "Ø 10,00 m" })
        assertEquals(90.0, Draw2.angleDeg(P(0.0, 0.0), P(5.0, 0.0), P(0.0, 2.0)), 1e-9)
        assertTrue(Draw2.areaText(listOf(P(0.0, 0.0), P(10.0, 0.0), P(10.0, 10.0), P(0.0, 10.0))).startsWith("Área: 100,00 m²"))
    }

    @Test fun girarEscalarReflejar() {
        val r = El(1, Kind.RECT, listOf(P(10.0, 0.0)), w = 4.0, len = 2.0, rot = 10.0)
        val g = EditOps.rotate(r, P(0.0, 0.0), 90.0)
        near(g.pts[0], P(0.0, 10.0)); assertEquals(100.0, g.rot, 1e-9)
        val s = EditOps.scale(r, P(0.0, 0.0), 2.0)
        near(s.pts[0], P(20.0, 0.0)); assertEquals(8.0, s.w, 1e-9); assertEquals(4.0, s.len, 1e-9)
        val l = El(2, Kind.LINE, listOf(P(1.0, 1.0), P(3.0, 2.0)))
        val m = EditOps.mirror(l, P(0.0, 0.0), P(0.0, 5.0))
        near(m.pts[0], P(-1.0, 1.0)); near(m.pts[1], P(-3.0, 2.0))
        // Un texto reflejado se sigue leyendo igual.
        val t = El(3, Kind.TEXT, listOf(P(2.0, 0.0)), name = "N", rot = 30.0)
        assertEquals(30.0, EditOps.mirror(t, P(0.0, 0.0), P(0.0, 1.0)).rot, 1e-9)
    }

    @Test fun paralela() {
        val l = El(1, Kind.LINE, listOf(P(0.0, 0.0), P(10.0, 0.0)))
        val up = EditOps.offset(l, 2.0, P(5.0, 7.0), 9)!!
        near(up.pts[0], P(0.0, 2.0)); near(up.pts[1], P(10.0, 2.0)); assertEquals(9L, up.id)
        val dn = EditOps.offset(l, 2.0, P(5.0, -1.0), 9)!!
        near(dn.pts[0], P(0.0, -2.0))
        // Polilínea en L: la esquina en inglete.
        val pl = El(2, Kind.PLINE, listOf(P(0.0, 0.0), P(10.0, 0.0), P(10.0, 10.0)))
        val o = EditOps.offset(pl, 1.0, P(5.0, 3.0), 9)!!
        near(o.pts[1], P(9.0, 1.0))
        // Círculo: afuera crece, adentro achica; sin tamaño, nada.
        val c = El(3, Kind.CIRCLE, listOf(P(0.0, 0.0), P(5.0, 0.0)))
        assertEquals(7.0, EditOps.offset(c, 2.0, P(9.0, 0.0), 9)!!.pts.let { (it[1] - it[0]).len() }, 1e-9)
        assertEquals(3.0, EditOps.offset(c, 2.0, P(1.0, 0.0), 9)!!.pts.let { (it[1] - it[0]).len() }, 1e-9)
        assertNull(EditOps.offset(c, 6.0, P(1.0, 0.0), 9))
        // Rectángulo: afuera, 2 m más por lado.
        val r = El(4, Kind.RECT, listOf(P(0.0, 0.0)), w = 4.0, len = 2.0)
        assertEquals(8.0, EditOps.offset(r, 2.0, P(10.0, 0.0), 9)!!.w, 1e-9)
        assertNull(EditOps.offset(El(5, Kind.TEXT, listOf(P(0.0, 0.0)), name = "x"), 1.0, P(1.0, 1.0), 9))
    }

    @Test fun matrizYDescomponer() {
        val z = El(1, Kind.FOOTING, listOf(P(0.0, 0.0)), name = "Z-1", w = 1.5, len = 1.5)
        val m = EditOps.array(z, 2, 3, 4.0, 5.0, 100)
        assertEquals(5, m.size)
        assertEquals((100L until 105L).toList(), m.map { it.id })
        near(m.last().pts[0], P(8.0, 5.0))
        val road = El(2, Kind.ROAD, listOf(P(0.0, 0.0), P(50.0, 0.0)), name = "Calzada 1", w = 3.5, lanes = 2, h = 1.0)
        val parts = EditOps.explode(road, 10)
        assertTrue(parts.size >= 3)
        assertTrue(parts.any { it.layer == Layers.CALZADA_BORDE.name })
        assertTrue(parts.none { EditOps.canExplode(it.kind) && it.kind != Kind.PLINE })
        // Una polilínea cerrada de 4 lados: 4 líneas.
        val pl = El(3, Kind.PLINE, listOf(P(0.0, 0.0), P(1.0, 0.0), P(1.0, 1.0), P(0.0, 1.0)), closed = true)
        assertEquals(4, EditOps.explode(pl, 10).count { it.kind == Kind.LINE })
        assertFalse(EditOps.canExplode(Kind.LINE))
    }

    @Test fun igualarYEstilo_enLoDibujado() {
        val a = El(1, Kind.LINE, listOf(P(0.0, 0.0), P(1.0, 0.0)), layer = "REDES", color = 3, lt = "DASHED", lw = 0.5)
        val b = EditOps.match(a, El(2, Kind.PLINE, listOf(P(0.0, 0.0), P(1.0, 1.0))))
        assertEquals("REDES", b.layer); assertEquals(3, b.color); assertEquals("DASHED", b.lt); assertEquals(0.5, b.lw, 0.0)
        val sk = Sketch("1", "t", els = listOf(a, b), layers = listOf(SkLayer("REDES", aci = 5)))
        val ps = Shapes.styled(a, sk).filterIsInstance<PLine>()
        assertEquals("REDES", ps[0].layer.name); assertEquals(5, ps[0].layer.aci); assertEquals(3, ps[0].aci); assertEquals("DASHED", ps[0].lt)
        // Capa apagada: no se dibuja ni se escoge.
        val off = sk.copy(layers = listOf(SkLayer("REDES", on = false)))
        assertTrue(Shapes.styled(a, off).isEmpty()); assertTrue(Shapes.locked(a, off))
        // Sin nada propio, lo de siempre.
        val plain = El(4, Kind.LINE, listOf(P(0.0, 0.0), P(1.0, 0.0)))
        assertEquals(Shapes.of(plain), Shapes.styled(plain, sk.copy(layers = emptyList())))
        assertNotNull(EditOps.center(listOf(a, b)))
    }

    @Test fun json_guardaLoNuevoSoloSiHay() {
        val sk = Sketch("1", "t", els = listOf(
            El(1, Kind.PLINE, listOf(P(0.0, 0.0), P(1.0, 0.0), P(1.0, 1.0)), closed = true, layer = "REDES", color = 3, lt = "DASHED", lw = 0.35),
            El(2, Kind.CLOUD, listOf(P(0.0, 0.0), P(4.0, 0.0), P(4.0, 4.0)), w = 1.0),
            El(3, Kind.LINE, listOf(P(0.0, 0.0), P(1.0, 0.0)))),
            layers = listOf(SkLayer("REDES", 5, "DASHED", on = true, locked = true)))
        val j = SketchJson.write(sk)
        val back = SketchJson.read(j)
        assertEquals(sk.els, back.els); assertEquals(sk.layers, back.layers)
        // La línea sin nada nuevo se escribe como antes.
        assertFalse(j.substringAfter("\"id\":3").contains("\"lay\""))
    }
}
