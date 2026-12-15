package co.buildlog.app.sketch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Etiquetas que no se montan (etapa 3, de la prueba unida de la etapa 2): en el plano se montaban las abscisas K0+226,41 y
 * K0+220, «Calzada 1» con K0+120 y «Z-2» con K0+135,90. La regla ([Labels.fit]):
 * - los textos escritos a mano, las cotas y las abscisas del comienzo y del final de un eje no se mueven;
 * - el nombre de un elemento se corre a otro sitio libre (el otro lado, otra parte del eje, otra esquina);
 * - una abscisa intermedia que queda encima de otro texto no se escribe (su raya sí queda).
 * Los casos son los de los planos de los dos teléfonos de esa prueba (`local/pruebas/etapa2-unida/plano`).
 */
class EtiquetasTest {
    private fun sk(vararg els: El) = Sketch("e", "Etiquetas", "", 0, 0, geo = false, els = els.toList())
    private fun texts(p: List<Prim>) = p.filterIsInstance<PText>()

    /** Los pares de textos que se tocan (con su margen), salvo dos que no se pueden mover. */
    private fun choques(p: List<Prim>): List<String> {
        val t = texts(p)
        val out = mutableListOf<String>()
        for (i in t.indices) for (j in i + 1 until t.size)
            if (Labels.overlap(Labels.corners(t[i]), Labels.corners(t[j]))) out += "«${t[i].s}» con «${t[j].s}»"
        return out
    }

    /** Eje recto de K0+100 a K0+135,90 con su calzada encima y dos zapatas, letra de 2 m (un teléfono virtual de 2 GB). */
    private val eje = El(2, Kind.AXIS, listOf(P(0.0, 0.0), P(35.9, 0.0)), "Alineamiento 1", step = 20.0, k0 = 100.0, h = 2.0)
    private val calzada = El(1, Kind.ROAD, listOf(P(0.0, 0.0), P(35.9, 0.0)), "Calzada 1", w = 3.5, lanes = 2, berm = true, bw = 1.0, h = 2.0)
    private val z1 = El(3, Kind.FOOTING, listOf(P(12.0, -8.0)), "Z-1", w = 1.5, len = 1.5, h = 2.0)
    private val z2 = El(4, Kind.FOOTING, listOf(P(33.0, 6.0)), "Z-2", w = 1.5, len = 1.5, h = 2.0)

    @Test fun antes_se_montaban() {
        // Lo de hoy sin la regla (cada elemento por su lado): los tres choques de la prueba unida.
        val crudo = listOf(calzada, eje, z1, z2).flatMap { Shapes.of(it) }
        val c = choques(crudo)
        assertTrue(c.toString(), c.contains("«Calzada 1» con «K0+120»"))
        assertTrue(c.toString(), c.contains("«K0+135,90» con «Z-2»"))
    }

    @Test fun nombre_de_la_calzada_y_zapata_se_corren() {
        val p = Shapes.all(sk(calzada, eje, z1, z2))
        assertEquals(emptyList<String>(), choques(p))
        // No se pierde nada: las tres abscisas, los dos nombres y las dos zapatas.
        val s = texts(p).map { it.s }
        for (x in listOf("K0+100", "K0+120", "K0+135,90", "Calzada 1", "Alineamiento 1", "Z-1", "Z-2")) assertTrue("$x en $s", x in s)
        // La calzada pasó al otro lado (las abscisas van a la izquierda del eje) y la zapata a otra esquina.
        assertTrue(texts(p).single { it.s == "Calzada 1" }.at.y < 0)
        val z = texts(p).single { it.s == "Z-2" }
        assertTrue("Z-2 a la izquierda de su zapata: ${z.at}", z.at.x + Shapes.textW("Z-2", 2.0) <= 32.25)
    }

    @Test fun abscisa_pegada_al_final_no_se_escribe() {
        // Galaxy: letra de 6 m, el final (K0+226,41) a 6,41 m de K0+220.
        val e = El(2, Kind.AXIS, listOf(P(0.0, 0.0), P(126.41, 0.0)), "Alineamiento 1", step = 20.0, k0 = 100.0, h = 6.0)
        val p = Shapes.all(sk(e))
        val ks = texts(p).filter { it.layer == Layers.ABSCISADO }.map { it.s }
        assertTrue(ks.toString(), "K0+226,41" in ks && "K0+100" in ks && "K0+200" in ks)
        assertFalse(ks.toString(), "K0+220" in ks)
        // La raya de K0+220 sí queda: 8 abscisas, 8 rayas.
        assertEquals(8, p.filterIsInstance<PLine>().count { it.layer == Layers.ABSCISADO })
        assertEquals(emptyList<String>(), choques(p))
    }

    @Test fun letra_grande_sin_choques() {
        // Galaxy completo: eje con quiebre, calzada encima y letra de 6 m (las abscisas miden 30 m de largo).
        val pts = listOf(P(0.0, 0.0), P(80.0, 0.0), P(126.0, 13.0))
        val e = El(2, Kind.AXIS, pts, "Alineamiento 1", step = 20.0, k0 = 100.0, h = 6.0)
        val r = El(1, Kind.ROAD, pts, "Calzada 1", w = 3.5, lanes = 2, berm = true, bw = 1.0, h = 6.0)
        val f1 = El(3, Kind.FOOTING, listOf(P(70.0, -30.0)), "Z-1", w = 1.5, len = 1.5, h = 6.0)
        val f2 = El(4, Kind.FOOTING, listOf(P(90.0, -30.0)), "Z-2", w = 1.5, len = 1.5, h = 6.0)
        val p = Shapes.all(sk(r, e, f1, f2))
        assertEquals(emptyList<String>(), choques(p))
        val s = texts(p).map { it.s }
        for (x in listOf("Calzada 1", "Alineamiento 1", "Z-1", "Z-2", "K0+100")) assertTrue("$x en $s", x in s)
    }

    @Test fun sin_choques_nada_cambia() {
        // Un dibujo sin textos encimados sale igual que antes de la regla (el DXF y el PDF de siempre no cambian).
        val e = El(2, Kind.AXIS, listOf(P(0.0, 0.0), P(100.0, 0.0)), "Eje", step = 20.0, k0 = 0.0, h = 1.0)
        val pt = El(5, Kind.POINT, listOf(P(50.0, -30.0)), "P1", h = 0.5)
        val t = El(6, Kind.TEXT, listOf(P(10.0, -20.0)), "Nota", h = 1.0)
        val els = listOf(e, pt, t)
        assertEquals(els.flatMap { Shapes.of(it) }, Shapes.all(sk(*els.toTypedArray())))
    }

    @Test fun textos_a_mano_no_se_mueven() {
        // Dos textos escritos a mano uno encima del otro: los dos quedan donde se pusieron.
        val a = El(1, Kind.TEXT, listOf(P(0.0, 0.0)), "Pozo", h = 1.0)
        val b = El(2, Kind.TEXT, listOf(P(0.5, 0.2)), "Tapa", h = 1.0)
        assertEquals(listOf(a, b).flatMap { Shapes.of(it) }, Shapes.all(sk(a, b)))
    }

    @Test fun miles_de_textos_rapido() {
        // 5000 puntos con nombre, muy juntos (casi todos se tocan), y un eje de 10 km: la regla no compara cada texto con todos.
        val pts = (0 until 5000).map { i -> El(10L + i, Kind.POINT, listOf(P((i % 100) * 1.5, (i / 100) * 0.8)), "P$i", h = 1.0) }
        val e = El(1, Kind.AXIS, listOf(P(0.0, -50.0), P(10_000.0, -50.0)), "Eje", step = 20.0, k0 = 0.0, h = 1.0)
        val s = sk(*(pts + e).toTypedArray())
        Shapes.all(s)
        val t0 = System.nanoTime()
        val p = Shapes.all(s)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("EtiquetasTest: 5000 textos en $ms ms")
        assertTrue("tardó $ms ms", ms < 1500)
        assertEquals(5000, p.filterIsInstance<PCircle>().size)
    }

    @Test fun rectangulos_girados() {
        // El choque se mide con el texto girado, no con su caja: dos abscisas paralelas a 3 m no se tocan con letra de 1 m.
        val a = PText(Layers.ABSCISADO, P(0.0, 0.0), 1.0, "K0+000", 90.0)
        val b = PText(Layers.ABSCISADO, P(3.0, 0.0), 1.0, "K0+003", 90.0)
        assertFalse(Labels.overlap(Labels.corners(a), Labels.corners(b)))
        assertTrue(Labels.overlap(Labels.corners(a), Labels.corners(b.copy(at = P(0.8, 0.0)))))
        // Uno acostado y otro de pie que se cruzan.
        assertTrue(Labels.overlap(Labels.corners(a), Labels.corners(PText(Layers.TEXTO, P(0.0, 1.0), 1.0, "Calzada 1"))))
    }
}
