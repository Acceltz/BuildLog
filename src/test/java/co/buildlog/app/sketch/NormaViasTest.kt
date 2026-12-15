package co.buildlog.app.sketch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.19.0 (pedido del usuario): curvas en los vértices de ejes, calzadas y andenes, y la revisión con la norma del INVÍAS (2008).
 */
class NormaViasTest {
    @Test fun curva_enUnGiroDe90Grados() {
        val pts = listOf(P(0.0, 0.0), P(100.0, 0.0), P(100.0, 100.0))
        val c = Curves.list(pts, 20.0).single()
        assertEquals(90.0, c.delta, 1e-9)
        assertEquals(20.0, c.r, 1e-9); assertEquals(20.0, c.t, 1e-9)
        assertEquals(80.0, c.pc.x, 1e-9); assertEquals(0.0, c.pc.y, 1e-9)
        assertEquals(100.0, c.pt.x, 1e-9); assertEquals(20.0, c.pt.y, 1e-9)
        val path = Curves.path(pts, listOf(c))
        val ctr = P(80.0, 20.0)
        for (p in path.subList(1, path.size - 1)) assertEquals(20.0, (p - ctr).len(), 1e-9)
        // El largo: dos rectas de 80 y un cuarto de círculo de radio 20 (en cuerdas de 5°: 1 cm menos).
        assertEquals(160.0 + Math.PI * 10.0, Geom.length(path), 0.02)
    }

    @Test fun curvasQueNoCaben_seAchican() {
        val pts = listOf(P(0.0, 0.0), P(10.0, 0.0), P(10.0, 10.0), P(20.0, 10.0))
        val cs = Curves.list(pts, 20.0)
        assertEquals(2, cs.size)
        // Cada una pedía 20 m de tangente y entre los dos PI hay 10: quedan de 5.
        for (c in cs) { assertEquals(5.0, c.t, 1e-9); assertEquals(5.0, c.r, 1e-9) }
        assertTrue(cs[0].delta > 0 && cs[1].delta < 0)
    }

    @Test fun tablasDeLaNorma() {
        assertEquals(113, RoadNorm.minRadius(60, RoadCat.SEC))
        assertEquals(41, RoadNorm.minRadius(40, RoadCat.PRIM1))
        assertEquals(43, RoadNorm.minRadius(40, RoadCat.TER))
        assertEquals(15, RoadNorm.minRadius(20, RoadCat.TER))
        assertEquals(832, RoadNorm.minRadius(130, RoadCat.PRIM2))
        assertNull(RoadNorm.minRadius(20, RoadCat.SEC))
        assertEquals(40..70, RoadNorm.vtr(RoadCat.SEC, Terrain.MOUNT))
        assertEquals(20..30, RoadNorm.vtr(RoadCat.TER, Terrain.STEEP))
        assertEquals(6.60, RoadNorm.laneWidth(RoadCat.SEC, Terrain.MOUNT, 40)!!, 1e-9)
        assertEquals(2.5 to 1.0, RoadNorm.berm(RoadCat.PRIM2, Terrain.FLAT, 90))
        assertEquals(85, RoadNorm.stopDistance(60))
        // Las fórmulas: R = V² / (127 (e + f)), redondeado hacia arriba como en las tablas.
        for (v in RoadNorm.speeds(RoadCat.SEC)) {
            val r = v * v / (127.0 * (0.08 + RoadNorm.friction(v, RoadCat.SEC)!!))
            assertTrue("$v km/h", RoadNorm.minRadius(v, RoadCat.SEC)!! >= r - 0.5 && RoadNorm.minRadius(v, RoadCat.SEC)!! <= r + 1)
        }
    }

    @Test fun revisar_calzadaAngostaYVerticeSinCurva() {
        val road = El(1, Kind.ROAD, listOf(P(0.0, 0.0), P(300.0, 0.0), P(300.0, 300.0)), name = "Calzada 1", w = 3.0, lanes = 2, berm = false)
        val cs = RoadNorm.review(road, RoadCat.SEC, Terrain.MOUNT, 60)
        assertTrue(cs.any { it.ok == false && it.text.startsWith("Calzada de 6,00 m") })
        assertTrue(cs.any { it.ok == false && it.text.startsWith("Sin bermas") })
        assertTrue(cs.any { it.ok == false && it.text.contains("sin curva") && it.text.contains("113 m") })
        // Con curvas de 150 m: cumple.
        val ok = RoadNorm.review(road.copy(r = 150.0, w = 3.5, berm = true, bw = 1.0), RoadCat.SEC, Terrain.MOUNT, 60)
        assertFalse(ok.joinToString("\n") { "${it.ok} ${it.text}" }, ok.any { it.ok == false })
        assertTrue(ok.any { it.ok == true && it.text.contains("radio de 150,0 m") })
    }

    @Test fun revisar_entretangenciaDeCurvasDelMismoSentido() {
        // Dos curvas a la izquierda con 100 m entre los PI: a 60 km/h la norma pide 15 s (250 m) de recta.
        val axis = El(1, Kind.AXIS, listOf(P(0.0, 0.0), P(200.0, 0.0), P(270.0, 70.0), P(270.0, 300.0)), r = 40.0)
        val cs = RoadNorm.review(axis, RoadCat.SEC, Terrain.MOUNT, 60)
        assertTrue(cs.any { it.ok == false && it.text.contains("mismo sentido") && it.text.contains("Mejor una sola curva") })
    }

    @Test fun ejeConCurvas_abscisasYJson() {
        val axis = El(1, Kind.AXIS, listOf(P(0.0, 0.0), P(100.0, 0.0), P(100.0, 100.0)), name = "Eje 1", r = 20.0)
        val sk = Sketch("n", "Norma", els = listOf(axis))
        val back = SketchJson.read(SketchJson.write(sk))
        assertEquals(20.0, back.els.single().r, 1e-9)
        assertFalse(SketchJson.write(Sketch("m", "Sin", els = listOf(axis.copy(r = 0.0)))).contains("\"r\""))
        // La abscisa del final va por la curva: 160 + 10π.
        val (_, c) = sk.chainage(P(100.0, 100.0))!!
        assertEquals(160.0 + Math.PI * 10.0, c.k, 0.02)
    }
}
