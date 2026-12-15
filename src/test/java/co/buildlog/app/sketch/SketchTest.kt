package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test

/** Modo Esquema: geometría de calzada y andén, abscisado, medidas de la marquilla y el archivo JSON (ida y vuelta). */
class SketchTest {
    private fun near(a: P, b: P, tol: Double = 1e-9) = assertTrue("$a ≠ $b", (a - b).len() <= tol)
    private fun road(pts: List<P>, lanes: Int = 2, lw: Double = 3.5, berm: Boolean = true, bw: Double = 1.0) =
        El(1, Kind.ROAD, pts, "Calzada 1", w = lw, lanes = lanes, berm = berm, bw = bw, h = 1.0)
    private fun lines(prims: List<Prim>, layer: Layer) = prims.filterIsInstance<PLine>().filter { it.layer == layer }

    @Test fun paralela_rectaYEnEle() {
        val recta = listOf(P(0.0, 0.0), P(100.0, 0.0))
        assertEquals(listOf(P(0.0, 3.5), P(100.0, 3.5)), Geom.offset(recta, 3.5))
        assertEquals(listOf(P(0.0, -3.5), P(100.0, -3.5)), Geom.offset(recta, -3.5))
        // Giro a la izquierda: por dentro la esquina se acorta, por fuera se alarga (se cortan las paralelas).
        val ele = listOf(P(0.0, 0.0), P(100.0, 0.0), P(100.0, 100.0))
        val izq = Geom.offset(ele, 3.5)
        near(P(0.0, 3.5), izq[0]); near(P(96.5, 3.5), izq[1], 1e-6); near(P(96.5, 100.0), izq[2])
        val der = Geom.offset(ele, -3.5)
        near(P(103.5, -3.5), der[1], 1e-6); near(P(103.5, 100.0), der[2])
        // Un punto repetido (doble toque) no daña la paralela.
        assertEquals(3, Geom.offset(listOf(P(0.0, 0.0), P(100.0, 0.0), P(100.0, 0.0), P(100.0, 100.0)), 3.5).size)
    }

    @Test fun calzada_bordesBermasEjeYLargos() {
        val prims = Shapes.of(road(listOf(P(0.0, 0.0), P(100.0, 0.0))))
        val bordes = lines(prims, Layers.CALZADA_BORDE)
        // Dos bordes a ±3,50 m y las dos líneas de los extremos.
        assertTrue(bordes.any { it.pts == listOf(P(0.0, 3.5), P(100.0, 3.5)) })
        assertTrue(bordes.any { it.pts == listOf(P(0.0, -3.5), P(100.0, -3.5)) })
        assertTrue(bordes.any { it.pts == listOf(P(0.0, 3.5), P(0.0, -3.5)) })
        assertEquals(4, bordes.size)
        val bermas = lines(prims, Layers.BERMA)
        assertTrue(bermas.any { it.pts == listOf(P(0.0, 4.5), P(100.0, 4.5)) })
        assertTrue(bermas.any { it.pts == listOf(P(0.0, -4.5), P(100.0, -4.5)) })
        assertEquals(listOf(P(0.0, 0.0), P(100.0, 0.0)), lines(prims, Layers.CALZADA_EJE).single().pts)
        assertTrue("con 2 carriles la línea entre carriles es el eje", lines(prims, Layers.CALZADA_CARRIL).isEmpty())
        for (b in bordes.take(2)) assertEquals(100.0, Geom.length(b.pts), 1e-9)
        assertEquals(3.5, Shapes.half(road(emptyList())), 0.0)
        assertEquals(4.5, Shapes.outer(road(emptyList())), 0.0)

        // Tres carriles de 3,65 sin bermas: líneas de carril a ±1,825 y bordes a ±5,475.
        val tres = Shapes.of(road(listOf(P(0.0, 0.0), P(50.0, 0.0)), lanes = 3, lw = 3.65, berm = false))
        val carriles = lines(tres, Layers.CALZADA_CARRIL).map { it.pts[0].y }.sorted()
        assertEquals(2, carriles.size)
        assertEquals(-1.825, carriles[0], 1e-9); assertEquals(1.825, carriles[1], 1e-9)
        assertTrue(lines(tres, Layers.CALZADA_BORDE).any { it.pts[0].y == 5.475 })
        assertTrue(lines(tres, Layers.BERMA).isEmpty())
    }

    @Test fun calzada_enCurvaYSuDescripcion() {
        val e = road(listOf(P(0.0, 0.0), P(30.0, 40.0), P(30.0, 75.3)))
        assertEquals(85.3, Geom.length(e.pts), 1e-9)
        assertEquals("Calzada 1: 2 carriles de 3,50 m, bermas de 1,00 m, largo 85,3 m", Shapes.describe(e))
        assertEquals("Calzada 1: 1 carril de 3,00 m, sin bermas, largo 85,3 m", Shapes.describe(e.copy(lanes = 1, w = 3.0, berm = false)))
        // Cada borde queda a 3,50 m del eje en todo su recorrido.
        val izq = Geom.offset(e.pts, 3.5)
        for (p in izq) assertEquals(3.5, Geom.polyDist(p, e.pts), 1e-6)
    }

    @Test fun andenYRectangulo() {
        val a = El(2, Kind.WALK, listOf(P(0.0, 0.0), P(40.0, 0.0)), "Andén 1", w = 2.0)
        val poly = (Shapes.of(a).first() as PLine)
        assertTrue(poly.closed)
        assertEquals(listOf(P(0.0, 1.0), P(40.0, 1.0), P(40.0, -1.0), P(0.0, -1.0)), poly.pts)
        assertEquals("Andén 1: ancho 2,00 m, largo 40,0 m", Shapes.describe(a))
        val r = El(3, Kind.RECT, listOf(P(0.0, 0.0)), "Rectángulo 1", w = 10.0, len = 20.0)
        assertEquals(listOf(P(-5.0, -10.0), P(5.0, -10.0), P(5.0, 10.0), P(-5.0, 10.0)), Geom.rect(P(0.0, 0.0), 10.0, 20.0, 0.0))
        val girado = Geom.rect(P(0.0, 0.0), 10.0, 20.0, 90.0)
        // Girado 90°: el ancho queda de abajo hacia arriba.
        near(P(10.0, -5.0), girado[0], 1e-9); near(P(10.0, 5.0), girado[1], 1e-9)
        assertEquals("Rectángulo 1: 10,00 × 20,00 m, área 200,0 m²", Shapes.describe(r))
        assertNull(Shapes.describe(El(4, Kind.LINE, listOf(P(0.0, 0.0), P(1.0, 1.0)))))
    }

    @Test fun abscisado_cadaVeinteMetros() {
        val eje = listOf(P(0.0, 0.0), P(30.0, 40.0)) // 50 m
        val st = Geom.stations(eje, 20.0, 0.0)
        assertEquals(listOf("K0+000", "K0+020", "K0+040", "K0+050"), st.map { it.label })
        near(P(12.0, 16.0), st[1].at, 1e-9)
        near(P(0.6, 0.8), st[1].dir, 1e-12)
        // Empieza en K1+015: la siguiente es la redonda K1+020.
        assertEquals(listOf("K1+015", "K1+020", "K1+040", "K1+060", "K1+065"), Geom.stations(eje, 20.0, 1015.0).map { it.label })
        assertEquals(listOf(0.0, 5.0, 25.0, 45.0, 50.0), Geom.stations(eje, 20.0, 1015.0).map { it.s })
        // Con quiebre: la abscisa sigue el recorrido.
        val quiebre = Geom.stations(listOf(P(0.0, 0.0), P(10.0, 0.0), P(10.0, 30.0)), 20.0, 0.0)
        near(P(10.0, 10.0), quiebre[1].at, 1e-9)
        assertEquals("K0+040", quiebre.last().label)
    }

    @Test fun abscisa_formato() {
        assertEquals("K0+000", Geom.abscisa(0.0))
        assertEquals("K0+085,30", Geom.abscisa(85.3))
        assertEquals("K2+005", Geom.abscisa(2005.0))
        assertEquals("K1+000", Geom.abscisa(999.996))
        assertEquals("K12+345,68", Geom.abscisa(12345.678))
        val eje = El(5, Kind.AXIS, listOf(P(0.0, 0.0), P(0.0, 120.5)), "Alineamiento 1", step = 20.0, k0 = 0.0, h = 1.0)
        assertEquals("Alineamiento 1: largo 120,5 m, de K0+000 a K0+120,50, abscisado cada 20 m", Shapes.describe(eje))
        // Rayas y textos de las abscisas en su capa.
        val p = Shapes.of(eje)
        assertEquals(8, p.filterIsInstance<PText>().count { it.layer == Layers.ABSCISADO })
        assertTrue(p.filterIsInstance<PText>().any { it.s == "K0+120,50" })
    }

    @Test fun numerosConComa() {
        assertEquals(3.5, Geom.parse("3,5")!!, 0.0)
        assertEquals(3.5, Geom.parse(" 3.50 ")!!, 0.0)
        assertNull(Geom.parse("tres"))
        assertNull(Geom.parse(""))
        assertEquals("3,50", Geom.num(3.5))
        assertEquals("20", Geom.numShort(20.0))
        assertEquals("12,50", Geom.numShort(12.5))
        assertEquals(5.0, Geom.nice(7.3), 0.0)
        assertEquals(10.0, Geom.niceUp(7.3), 0.0)
        assertEquals(0.2, Geom.niceUp(0.15), 1e-12)
        assertEquals(2.5, Geom.niceFine(2.7), 0.0)
    }

    @Test fun nombres_seNumeran() {
        val s = Sketch("x", "Prueba", els = listOf(road(listOf(P(0.0, 0.0), P(1.0, 0.0))),
            El(7, Kind.POINT, listOf(P(0.0, 0.0)), "P4"), El(8, Kind.ROAD, listOf(P(0.0, 0.0)), "Calzada 3")))
        assertEquals("Calzada 4", s.nextName(Kind.ROAD))
        assertEquals("P5", s.nextName(Kind.POINT))
        assertEquals("Andén 1", s.nextName(Kind.WALK))
        assertEquals("", s.nextName(Kind.TEXT))
        assertEquals(9L, s.nextId())
    }

    @Test fun json_idaYVuelta() {
        val s = Sketch("abc123", "Vía de acceso ñ", "PROYECTO CRA 9", 1_700_000_000_000, 1_700_000_100_000, geo = true, epsg = 3116, els = listOf(
            road(listOf(P(1_000_123.456789, 1_000_987.654321), P(1_000_200.0, 1_001_000.0))),
            El(2, Kind.WALK, listOf(P(0.0, 0.0), P(5.0, 5.0)), "Andén 1", w = 2.25, h = 0.5),
            El(3, Kind.RECT, listOf(P(10.0, 10.0)), "Lote", w = 12.0, len = 30.0, rot = 15.0),
            El(4, Kind.AXIS, listOf(P(0.0, 0.0), P(0.0, 50.0), P(20.0, 80.0)), "Alineamiento 1", step = 10.0, k0 = 1250.0, h = 2.0),
            El(5, Kind.POINT, listOf(P(3.0, 4.0)), "P1", h = 0.25),
            El(6, Kind.TEXT, listOf(P(-3.0, -4.0)), "Pozo «A» 50%", rot = -30.0, h = 1.5),
            El(7, Kind.DIM, listOf(P(0.0, 0.0), P(12.35, 0.0)), h = 0.8),
            El(8, Kind.LINE, listOf(P(0.0, 0.0), P(1.0, 2.0))),
        ))
        val back = SketchJson.read(SketchJson.write(s))
        assertEquals(s, back)
        // Un tipo que no se conoce (de una versión más nueva) se salta sin dañar lo demás; los textos largos se cortan.
        val raro = """{"v":9,"id":"z","title":"${"x".repeat(500)}","els":[{"id":1,"k":"nube","p":[0,0]},{"id":2,"k":"line","p":[0,0,1,1]}]}"""
        val r = SketchJson.read(raro)
        assertEquals(1, r.els.size)
        assertEquals(co.buildlog.app.Limits.SKETCH_TITLE, r.title.length)
        assertEquals(9377, r.epsg)
        assertFalse(r.geo)
    }
}
