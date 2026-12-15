package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfInfo
import co.buildlog.app.sketch.dxfin.DxfLayer
import co.buildlog.app.sketch.dxfin.DxfText
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.Polys
import co.buildlog.app.sketch.dxfin.Pts
import org.junit.Assert.*
import org.junit.Test

/** 0.23: «Buscar» en el plano (textos y capas del plano recibido, nombres de lo dibujado). */
class BuscarEnPlanoTest {
    private fun info() = DxfInfo("AC1032", "UTF-8", 6, null, null, emptyMap(), emptyMap(), 0, 0, 0, null, false, emptyList())

    /** Capas: 0 «0», 1 «VÍAS», 2 «Redes Acueducto» (apagada). Una línea en cada capa y los textos que se pasen (en la capa dada). */
    private fun plano(texts: List<DxfText>): DxfDrawing {
        val layers = listOf(DxfLayer("0", 0xFFFFFF, false, false), DxfLayer("VÍAS", 0xFF0000, false, false),
            DxfLayer("Redes Acueducto", 0x0000FF, true, false))
        val xy = doubleArrayOf(0.0, 0.0, 1.0, 1.0, /* VÍAS */ 10.0, 20.0, 30.0, 25.0, /* redes */ 50.0, 50.0, 60.0, 70.0)
        val polys = Polys(xy, intArrayOf(0, 2, 4, 6), intArrayOf(0, 1, 2), IntArray(3), 3)
        val pts = Pts(DoubleArray(0), IntArray(0), IntArray(0), 0)
        return DxfDrawing(layers, polys, pts, texts, info(), null)
    }

    private fun t(s: String, layer: Int, x: Double = 5.0, y: Double = 5.0) = DxfText(x, y, 1.0, 0.0, s, layer, 0)
    private val todas = booleanArrayOf(true, true, false)

    @Test fun tildesYMayusculasNoImportan() {
        assertEquals("calle nandu", PlanSearch.norm("  Calle   ÑANDÚ "))
        val d = plano(listOf(t("Pozo de inspección PZ-12", 1), t("CAJA DE INSPECCION", 0), t("Sumidero", 0)))
        val got = PlanSearch.find("inspeccion", d, Fit.ID, todas, emptyList())
        assertEquals(listOf("Pozo de inspección PZ-12", "CAJA DE INSPECCION"), got.map { it.title })
        assertTrue(got.all { it.what == PlanSearch.What.TEXT })
        assertEquals("Texto · capa VÍAS", got[0].detail)
        assertEquals(PlanSearch.find("INSPECCIÓN", d, Fit.ID, todas, emptyList()).map { it.title }, got.map { it.title })
        assertTrue(PlanSearch.find("   ", d, Fit.ID, todas, emptyList()).isEmpty())
    }

    @Test fun loDibujadoPrimeroLuegoCapasYTextos() {
        val d = plano(listOf(t("vias principales", 0)))
        val els = listOf(El(1, Kind.AXIS, listOf(P(0.0, 0.0), P(100.0, 0.0)), "Eje vía 1"), El(2, Kind.LINE, listOf(P(0.0, 0.0), P(1.0, 0.0)), ""))
        val got = PlanSearch.find("via", d, Fit.ID, todas, els)
        assertEquals(listOf(PlanSearch.What.DRAWN, PlanSearch.What.LAYER, PlanSearch.What.TEXT), got.map { it.what })
        assertEquals("Eje vía 1", got[0].title)
        assertEquals("VÍAS", got[1].title)
        assertEquals("Capa · 0 cosas", got[1].detail.substringBefore(" · oculta"))
    }

    @Test fun laCapaSeVeDondeEstaLlevadaAlEsquema() {
        // El plano corrido 1000 m al este y 500 m al norte.
        val fit = Fit(P(0.0, 0.0), P(1000.0, 500.0), 1.0, 0.0)
        val d = plano(emptyList())
        val capa = PlanSearch.find("vias", d, fit, todas, emptyList()).single()
        assertEquals(1010.0, capa.box.x0, 1e-9); assertEquals(520.0, capa.box.y0, 1e-9)
        assertEquals(1030.0, capa.box.x1, 1e-9); assertEquals(525.0, capa.box.y1, 1e-9)
        // La capa apagada también se encuentra (dice que está oculta), pero no sus textos.
        val redes = plano(listOf(t("Tubería redes 8\"", 2)))
        val got = PlanSearch.find("redes", redes, fit, todas, emptyList())
        assertEquals(listOf(PlanSearch.What.LAYER), got.map { it.what })
        assertTrue(got[0].detail.endsWith("· oculta"))
    }

    @Test fun aLoSumoCienYLaVistaConMargen() {
        val muchos = (1..500).map { t("Poste $it", 0, x = it.toDouble()) }
        val got = PlanSearch.find("poste", plano(muchos), Fit.ID, todas, emptyList())
        assertEquals(PlanSearch.MAX, got.size)
        assertEquals("Poste 1", got.first().title)
        // Un texto es un punto: la vista que se abre tiene al menos 40 m de lado, centrada en él.
        val v = PlanSearch.view(got.first().box)
        assertEquals(40.0, v.w, 1e-9); assertEquals(40.0, v.h, 1e-9)
        assertEquals(1.0, v.center.x, 1e-9); assertEquals(5.0, v.center.y, 1e-9)
        // Se puede cortar a medias (la búsqueda va fuera del hilo de la pantalla y se cancela al escribir otra cosa).
        assertTrue(PlanSearch.find("poste", plano(muchos), Fit.ID, todas, emptyList(), cancelled = { true }).isEmpty())
    }
}
