package co.buildlog.app.sketch.dxfin

import org.junit.Assert.*
import org.junit.Test

/**
 * Lo que comparten los dos lectores desde la 0.24.0 ([PlanBuilder]): tipos de línea y grosores (por capa, por bloque, con la escala
 * de la entidad, la general y la del bloque), el orden de los textos (para las tapas de fondo), las líneas sin fin recortadas, los
 * sombreados sólidos y lo que queda cuando el patrón no se puede dibujar.
 */
class EstiloPlanoTest {
    private class B : PlanBuilder(DxfLimits(), { false }) {
        fun line(bag: Bag, x0: Double, y0: Double, x1: Double, y1: Double, lay: Int, st: Int, lts: Double = 1.0) {
            tmp.clear(); tmp.add(x0); tmp.add(y0); tmp.add(x1); tmp.add(y1)
            addPoly(bag, Xf.ID, lay, BYLAYER, st, lts)
        }
        fun done() = build("AC1032", "UTF-8", 6, null, null, false, null)
    }

    private val dashes = doubleArrayOf(0.5, -0.25)

    @Test fun tipoDeLineaPorCapa_conLaEscalaDeLaEntidadYLaGeneral() {
        val b = B()
        val lt = b.linetype("ISO02W100", dashes)
        val capa = b.layer("EJES")
        b.layers[capa].lt = lt
        b.ltGlobal = 10.0
        b.line(b.scratch, 0.0, 0.0, 10.0, 0.0, capa, RAW_BYLAYER, lts = 2.0); b.flush()
        b.line(b.scratch, 0.0, 1.0, 10.0, 1.0, capa, LineStyle.of(0, LW_BYLAYER)); b.flush()
        val d = b.done()
        val t = d.linetype(d.lines.style(0))!!
        assertEquals("ISO02W100", t.name)
        assertArrayEquals(doubleArrayOf(10.0, -5.0), t.dashes, 1e-12)
        assertNull("continua aunque la capa no lo sea", d.linetype(d.lines.style(1)))
    }

    @Test fun porBloque_heredaElDelInsert_yLosTrazosCrecenConElBloque() {
        val b = B()
        val lt = b.linetype("OCULTA", dashes)
        val def = BlockDef("POSTE", 0.0, 0.0, false)
        b.blocks["POSTE"] = def
        b.line(def.bag, 0.0, 0.0, 1.0, 0.0, 0, LineStyle.of(LT_BYBLOCK, LW_BYBLOCK))
        b.scratch.inserts += RawInsert("POSTE", Xf.ID, 1, 1, 0.0, 0.0, 3.0, 3.0, 0, BYLAYER, LineStyle.of(lt, 50), 2.0)
        b.flush()
        val d = b.done()
        val s = d.lines.style(0)
        assertArrayEquals("escala del INSERT (2) por la del bloque (3)", doubleArrayOf(3.0, -1.5), d.linetype(s)!!.dashes, 1e-12)
        assertEquals(50, LineStyle.lw(s))
    }

    @Test fun grosores_porCapaPorBloqueYPorDefecto() {
        val b = B()
        val capa = b.layer("GRUESA")
        b.layers[capa].lw = 70
        b.line(b.scratch, 0.0, 0.0, 1.0, 0.0, capa, RAW_BYLAYER); b.flush()
        b.line(b.scratch, 0.0, 0.0, 1.0, 0.0, capa, LineStyle.of(LT_BYLAYER, LW_DEFAULT)); b.flush()
        b.line(b.scratch, 0.0, 0.0, 1.0, 0.0, capa, LineStyle.of(LT_BYLAYER, LW_BYBLOCK)); b.flush()
        b.line(b.scratch, 0.0, 0.0, 1.0, 0.0, capa, LineStyle.of(LT_BYLAYER, 35)); b.flush()
        val d = b.done()
        assertEquals(listOf(70, LineStyle.LW_DEFAULT, LineStyle.LW_DEFAULT, 35), (0 until 4).map { LineStyle.lw(d.lines.style(it)) })
        assertEquals(b.lwCode(-1), LW_BYLAYER); assertEquals(b.lwCode(-2), LW_BYBLOCK); assertEquals(b.lwCode(-3), LW_DEFAULT)
        assertEquals(b.lwCode(13), 13)
    }

    @Test fun nombresDeTiposDeLinea() {
        val b = B()
        val lt = b.linetype("Trazos", dashes)
        assertEquals(lt, b.ltCode("TRAZOS"))
        assertEquals(LT_BYLAYER, b.ltCode("ByLayer")); assertEquals(LT_BYBLOCK, b.ltCode("BYBLOCK"))
        assertEquals(0, b.ltCode("Continuous")); assertEquals(0, b.ltCode("NO_EXISTE"))
        assertEquals("sin huecos es continua", 0, b.linetype("SOLO_TRAZO", doubleArrayOf(1.0)))
    }

    @Test fun losTextosSabenCuantasLineasVanAntes() {
        val b = B()
        b.text(b.scratch, Xf.ID, 0.0, 0.0, 1.0, 0.0, "antes", 0, 0, 0, BYLAYER); b.flush()
        b.line(b.scratch, 0.0, 0.0, 1.0, 0.0, 0, RAW_BYLAYER); b.flush()
        b.text(b.scratch, Xf.ID, 0.0, 0.0, 1.0, 0.0, "después", 0, 0, 0, BYLAYER); b.flush()
        val d = b.done()
        assertEquals(listOf(0, 1), d.texts.map { it.order })
    }

    @Test fun lineasSinFin_seRecortanAlRecuadroDelPlano() {
        val b = B()
        b.line(b.scratch, 0.0, 0.0, 100.0, 100.0, 0, RAW_BYLAYER); b.flush()
        assertTrue(b.ray(b.scratch, 50.0, 50.0, 1.0, 0.0, true, 0, BYLAYER, RAW_BYLAYER, 1.0))
        assertTrue(b.ray(b.scratch, 50.0, 50.0, 0.0, 1.0, false, 0, BYLAYER, RAW_BYLAYER, 1.0))
        assertFalse("dentro de un bloque no", b.ray(BlockDef("X", 0.0, 0.0, false).bag, 0.0, 0.0, 1.0, 0.0, true, 0, BYLAYER, RAW_BYLAYER, 1.0))
        val d = b.done()
        assertEquals(3, d.lines.count)
        val xl = d.lines.pts(1)
        assertEquals(-10.0, xl[0].x, 1e-9); assertEquals(110.0, xl[1].x, 1e-9)
        val ry = d.lines.pts(2)
        assertEquals(50.0, ry[0].y, 1e-9); assertEquals(110.0, ry[1].y, 1e-9)
    }

    @Test fun sombreadoSolido_seRellenaConSusIslas_ySinPatronQuedanLosBordes() {
        val b = B()
        val fuera = doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0)
        val isla = doubleArrayOf(4.0, 4.0, 6.0, 4.0, 6.0, 6.0, 4.0, 6.0)
        b.hatchInto(b.scratch, listOf(fuera, isla), true, emptyList(), Xf.ID, 0, BYLAYER, RAW_BYLAYER, 1.0); b.flush()
        b.hatchInto(b.scratch, listOf(fuera), false, emptyList(), Xf.ID, 0, BYLAYER, RAW_BYLAYER, 1.0); b.flush()
        val d = b.done()
        assertEquals(3, d.lines.count)
        val s0 = d.lines.style(0); val s1 = d.lines.style(1); val s2 = d.lines.style(2)
        assertTrue(LineStyle.has(s0, LineStyle.FILL) && LineStyle.has(s0, LineStyle.NOLINE) && !LineStyle.has(s0, LineStyle.JOIN))
        assertTrue("la isla se une al relleno de afuera", LineStyle.has(s1, LineStyle.JOIN) && LineStyle.has(s1, LineStyle.FILL))
        assertEquals("el relleno queda cerrado", d.lines.pts(0).first(), d.lines.pts(0).last())
        assertFalse(LineStyle.has(s2, LineStyle.FILL) || LineStyle.has(s2, LineStyle.NOLINE))
    }

    @Test fun planosSinEstilos_sonContinuos() {
        val p = Polys(doubleArrayOf(0.0, 0.0, 1.0, 1.0), intArrayOf(0, 2), intArrayOf(0), intArrayOf(0), 1)
        assertEquals(LineStyle.DEFAULT, p.style(0))
        assertEquals(0, LineStyle.lt(LineStyle.DEFAULT)); assertEquals(LineStyle.LW_DEFAULT, LineStyle.lw(LineStyle.DEFAULT))
    }
}
