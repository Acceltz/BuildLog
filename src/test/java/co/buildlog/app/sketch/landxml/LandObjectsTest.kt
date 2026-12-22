package co.buildlog.app.sketch.landxml

import co.buildlog.app.TableData
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.PlanIssue
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanBaseJson
import org.junit.Assert.*
import org.junit.Test

/** «Objetos del diseño» (0.28.0): los datos de la lista, el perfil, las secciones cortadas y las tablas del informe. */
class LandObjectsTest {
    private val e0 = 4_880_000.0; private val n0 = 2_070_000.0
    private fun flat(name: String, w: Double, h: Double, z: (Double, Double) -> Double): LxSurface {
        val c = listOf(0.0 to -h, w to -h, w to h, 0.0 to h)
        return LxSurface(name, "", c.flatMap { (x, y) -> listOf(e0 + x, n0 + y, z(x, y)) }.toDoubleArray(), intArrayOf(0, 1, 2, 0, 2, 3))
    }
    private fun rasante() = LxProfile("R", true, doubleArrayOf(0.0, 50.0, 100.0), doubleArrayOf(2560.0, 2561.0, 2560.5), doubleArrayOf(0.0, 10.0, 0.0), doubleArrayOf(0.0, 10.0, 0.0))
    private fun eje(secs: List<LxSection> = emptyList(), profiles: List<LxProfile> = listOf(rasante())) = LxAlignment("Vía 1", "", 0.0, listOf(P(e0, n0), P(e0 + 100, n0)), emptyList(), profiles, secs)
    private fun data(a: LxAlignment, s: List<LxSurface>, lines: List<LxLine> = emptyList()) = LandData(null, null, "", listOf(a), s, emptyList(), emptyList(), emptyList(), lines)

    @Test fun seccionesCortadas_danElMismoVolumenQueLasSuperficies() {
        val t = flat("Terreno", 100.0, 20.0) { x, _ -> 2562 + x * 0.01 }; val d = flat("Diseño", 100.0, 20.0) { _, y -> 2560 + y * 0.02 }
        val a = eje()
        val cuts = LandObjects.cuts(a, t, d, 20.0, 20.0)
        assertEquals(listOf(0.0, 20.0, 40.0, 60.0, 80.0, 100.0), cuts.map { it.sta })
        val rows = LandVolume.sections(cuts.map { it.sta to LandObjects.areas(it, LandObjects.Width.All, null) })
        assertEquals(LandVolume.between(t, d)!!.cut, rows.last().sumCut, 0.5)
        // La mitad del ancho, la mitad del volumen (el diseño es simétrico).
        val half = LandVolume.sections(cuts.map { it.sta to LandObjects.areas(it, LandObjects.Width.Side(10.0), null) })
        assertEquals(rows.last().sumCut / 2, half.last().sumCut, 0.5)
    }

    @Test fun tablaDelInforme_cabeYSumaIgual() {
        val many = LandVolume.sections((0..500).map { it * 20.0 to LandSections.Areas(1.0 + it % 7, 0.5, 10.0) })
        val t = LandObjects.table(eje(), many)
        assertTrue("${t.rows.size}", t.rows.size <= TableData.MAX_ROWS)
        fun n(s: String) = s.replace(".", "").replace(',', '.').toDouble()
        assertEquals(many.last().sumCut, t.rows.dropLast(1).sumOf { n(it[3]) }, 1.0)
        assertEquals("Total", t.rows.last()[0]); assertEquals(many.last().sumCut, n(t.rows.last()[3]), 0.01)
        assertEquals("K10+000", t.rows[t.rows.size - 2][0])
        val few = LandObjects.table(eje(), many.take(4)); assertEquals(5, few.rows.size); assertEquals(LandObjects.COLS.size, few.rows[0].size)
        assertEquals(TableData.MAX_ROWS, LandObjects.table(eje(), many.take(79)).rows.size)
        assertTrue(LandObjects.table(eje(), many.take(80)).rows.size <= TableData.MAX_ROWS)
    }

    @Test fun perfil_terrenoDeLaSuperficieSiElEjeNoTrae() {
        val t = flat("Terreno", 60.0, 20.0) { x, _ -> 2562 + x * 0.01 }
        val p = LandObjects.profile(eje(), t)!!
        assertEquals(2562.3, p.ground[p.sta.indexOfFirst { it >= 30.0 }], 0.01); assertTrue(p.ground.last().isNaN()); assertTrue(p.from!!.contains("Terreno"))
        assertEquals(listOf("K0+050", "2.561,00", "20,00", "-1,00 %"), LandObjects.breaks(eje())[1])
        assertNull(LandObjects.profile(eje(profiles = emptyList()), null))
    }

    @Test fun anchoDelCorredor_deLasPiezas() {
        fun line(n: String, d: Boolean, z: Double) = LxSectionSurf(n, d, doubleArrayOf(-30.0, 30.0), doubleArrayOf(z, z))
        val s = LxSection(20.0, "", listOf(line("Terreno", false, 2562.0), line("Datum", true, 2560.0), LxSectionSurf("Material", false, doubleArrayOf(-6.0, 8.0, 8.0, -6.0), doubleArrayOf(2560.0, 2560.0, 2562.0, 2562.0), true)))
        val a = eje(listOf(s)); val sec = LandQuery.fromFile(a, s)
        assertTrue(LandObjects.hasExtent(a)); assertEquals(28.0, LandObjects.areas(sec, LandObjects.Width.Corridor, s)!!.cut, 1e-9)
        assertEquals(120.0, LandObjects.areas(sec, LandObjects.Width.All, s)!!.cut, 1e-9)
        assertNull(LandObjects.areas(sec, LandObjects.Width.Corridor, null))
        assertEquals(listOf("Terreno"), LandObjects.names(a, false)); assertEquals(listOf("Datum"), LandObjects.names(a, true))
    }

    @Test fun tocarUnEjeYUnaParcela() {
        val parcel = LxLine("Lote 4", true, listOf(P(e0, n0 + 50), P(e0 + 20, n0 + 50), P(e0 + 20, n0 + 80), P(e0, n0 + 80), P(e0, n0 + 50)), null)
        val d = data(eje(), listOf(flat("Terreno", 100.0, 100.0) { _, _ -> 2562.0 }), listOf(parcel))
        val h = LandQuery.tap(d, P(e0 + 40, n0 + 1), 2.0) { true }!!
        assertEquals("Eje Vía 1", h.title); assertEquals(0, h.axis); assertEquals("Abscisa" to "K0+040", h.rows[0])
        val p = LandQuery.tap(d, P(e0 + 19.5, n0 + 60), 2.0) { true }!!
        assertEquals("Parcela Lote 4", p.title); assertEquals("Área" to "600,00 m²", p.rows[0])
        assertTrue(LandQuery.tap(d, P(e0 + 40, n0 + 20), 2.0) { true }!!.title.startsWith("Cota del terreno"))
        assertTrue("con el eje apagado no se toca", LandQuery.tap(d, P(e0 + 40, n0 + 1), 2.0) { it != LandLayers.AXES }!!.title.startsWith("Cota del terreno"))
    }

    @Test fun loQueDijoElUsuario_seGuardaYNoCambiaLoEmitido() {
        val b = PlanBase("p1", "plano.xml", How.MANUAL, 0, Fit.ID)
        assertFalse(PlanBaseJson.write(b).has("roles"))
        val r = b.copy(roles = mapOf("Superficie 1" to SurfRole.GROUND, "Superficie 2" to SurfRole.DESIGN))
        assertEquals(r.roles, PlanBaseJson.read(PlanBaseJson.write(r))!!.roles)
        val s = Sketch("s", "Plano", "", base = b)
        assertEquals(PlanIssue.key(s), PlanIssue.key(s.copy(base = r)))
    }

    @Test fun compararConCivil3D() {
        val r = LandVolume.Result(100.0, 20.0, 1.0, 1.0, null, 1.0, 1.0)
        assertTrue(LandObjects.compare(LxVolume("V", "", "", 100.2, 20.0), r)!!.startsWith("Da lo mismo"))
        assertTrue(LandObjects.compare(LxVolume("V", "", "", 20.0, 100.2), r)!!.contains("cambiados"))
        assertTrue(LandObjects.compare(LxVolume("V", "", "", 50.0, 20.0), r)!!.contains("límite"))
    }

    @Test fun datosDeLaLista() {
        val d = data(eje(), listOf(flat("T", 100.0, 20.0) { x, _ -> 2562 + x * 0.01 }))
        assertEquals("Abscisas" to "K0+000 a K0+100", LandObjects.axis(d.alignments[0]).rows[0])
        val s = LandObjects.surface(d.surfaces[0]); assertEquals("Cotas" to "2.562,00 a 2.563,00 m", s.rows[0]); assertEquals(100.0, s.box!!.w, 1e-9)
        assertTrue(LandObjects.others(d).isEmpty())
    }
}
