package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test

/** Elementos estructurales sencillos (tarea 1.6): zapata, columna, viga, pedestal y caja/pozo, en planta, en la marquilla y en el DXF. */
class StructuralTest {
    private fun near(a: P, b: P, tol: Double = 1e-9) = assertTrue("$a ≠ $b", (a - b).len() <= tol)
    private val footing = El(1, Kind.FOOTING, listOf(P(10.0, 20.0)), "Zapata 1", w = 1.5, len = 2.0, d = 0.4, h = 0.25)
    private val column = El(2, Kind.COLUMN, listOf(P(10.0, 20.0)), "Columna 1", w = 0.3, len = 0.4, d = 3.0, h = 0.25)
    private val beam = El(3, Kind.BEAM, listOf(P(10.0, 20.0), P(16.0, 20.0)), "Viga 1", w = 0.3, d = 0.45, h = 0.25)
    private val pedestal = El(4, Kind.PEDESTAL, listOf(P(16.0, 20.0)), "Pedestal 1", w = 0.5, len = 0.5, d = 1.0, h = 0.25)
    private val pit = El(5, Kind.PIT, listOf(P(30.0, 5.0)), "Caja 1", w = 0.8, len = 0.6, d = 1.2, h = 0.25)

    @Test fun tipos_comoSeDibujanYSeGuardan() {
        for (k in listOf(Kind.FOOTING, Kind.COLUMN, Kind.PEDESTAL, Kind.PIT)) { assertTrue(k.single); assertTrue(k.structural); assertTrue(k.predefined) }
        assertTrue(Kind.BEAM.two); assertTrue(Kind.BEAM.structural)
        assertFalse(Kind.RECT.structural)
        assertEquals(listOf("footing", "column", "beam", "pedestal", "pit"), listOf(Kind.FOOTING, Kind.COLUMN, Kind.BEAM, Kind.PEDESTAL, Kind.PIT).map { it.key })
        assertEquals(Kind.PIT, Kind.of("pit"))
    }

    @Test fun zapata_rectanguloConSuNombre() {
        val p = Shapes.of(footing)
        val r = p.filterIsInstance<PLine>().single()
        assertEquals(Layers.ZAPATA, r.layer)
        assertTrue(r.closed)
        assertEquals(listOf(P(9.25, 19.0), P(10.75, 19.0), P(10.75, 21.0), P(9.25, 21.0)), r.pts)
        val t = p.filterIsInstance<PText>().single()
        assertEquals("Zapata 1", t.s)
        assertTrue("a la derecha del rectángulo", t.at.x > 10.75 && !t.center)
        assertEquals("Zapata 1: 1,50 × 2,00 m, espesor 0,40 m", Shapes.describe(footing))
    }

    @Test fun columnaYPedestal_conDiagonales() {
        for (e in listOf(column, pedestal)) {
            val lines = Shapes.of(e).filterIsInstance<PLine>()
            assertEquals(3, lines.size)
            assertTrue(lines.all { it.layer == Layers.of(e.kind) })
            val diag = lines.filter { !it.closed }
            assertEquals(2, diag.size)
            // Las diagonales se cruzan en el centro.
            for (d in diag) near(e.pts[0], (d.pts[0] + d.pts[1]) * 0.5, 1e-9)
        }
        assertEquals("Columna 1: 0,30 × 0,40 m, alto 3,00 m", Shapes.describe(column))
        assertEquals("Pedestal 1: 0,50 × 0,50 m, alto 1,00 m", Shapes.describe(pedestal))
        assertEquals("Columna 1: 0,30 × 0,40 m", Shapes.describe(column.copy(d = 0.0)))
    }

    @Test fun viga_contornoDeSuAnchoEntreLosApoyos() {
        val p = Shapes.of(beam)
        val outline = p.filterIsInstance<PLine>().single()
        assertEquals(Layers.VIGA, outline.layer)
        assertEquals(listOf(P(10.0, 20.15), P(16.0, 20.15), P(16.0, 19.85), P(10.0, 19.85)), outline.pts.map { P(it.x, Math.round(it.y * 1e9) / 1e9) })
        assertEquals("Viga 1: ancho 0,30 m, alto 0,45 m, largo 6,00 m", Shapes.describe(beam))
        assertTrue(p.filterIsInstance<PText>().single().s == "Viga 1")
    }

    @Test fun caja_conTapaYProfundidad() {
        val p = Shapes.of(pit)
        val c = p.filterIsInstance<PCircle>().single()
        near(P(30.0, 5.0), c.c)
        assertEquals(0.18, c.r, 1e-12)
        assertEquals("Caja 1: 0,80 × 0,60 m, profundidad 1,20 m", Shapes.describe(pit))
    }

    @Test fun abscisaEscrita_vaEnElNombreYEnLaMarquilla() {
        val z = footing.copy(ks = 45.5)
        assertEquals("Zapata 1 · K0+045,50", Shapes.of(z).filterIsInstance<PText>().single().s)
        assertEquals("Zapata 1: 1,50 × 2,00 m, espesor 0,40 m, K0+045,50", Shapes.describe(z, z.ks))
        assertEquals("Zapata 1 · K0+000", Shapes.label(footing.copy(ks = 0.0)))
    }

    @Test fun dxf_capasDeclaradasYUsadas() {
        val s = Sketch("e", "Cimentación", els = listOf(footing, column, beam, pedestal, pit))
        val text = Dxf.write(Marquilla.withSheet(s, Marquilla.sheet(s, "Ing. Ana Pérez", "13/12/2026")))
        val pairs = text.split("\r\n").dropLast(1).chunked(2).map { (c, v) -> c.trim().toInt() to v }
        val declared = pairs.zipWithNext().filter { (a, b) -> a == (0 to "LAYER") && b.first == 2 }.map { it.second.second }.toSet()
        val used = pairs.drop(pairs.indexOf(2 to "ENTITIES")).filter { it.first == 8 }.map { it.second }.toSet()
        assertTrue(used.containsAll(listOf("ZAPATA", "COLUMNA", "VIGA", "PEDESTAL", "CAJA")))
        for (u in used) assertTrue(u, u in declared)
        assertTrue(pairs.any { it.first == 1 && it.second.startsWith("Zapata 1: 1,50 × 2,00 m") })
    }
}
