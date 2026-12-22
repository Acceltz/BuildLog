package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.PlanTexter
import co.buildlog.app.sketch.View2D
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.block
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.doc
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.g
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.line
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.read
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Lo que encontró la revisión del visor de planos en la 0.27.1, con planos inventados. */
class Visor0271Test {
    private fun paper(x0: Double, y0: Double, x1: Double, y1: Double, lay: String = "0") = line(x0, y0, x1, y1, lay, 67, 1)
    private fun paperLines(n: Int) = (0 until n).joinToString("") { paper(0.0, it.toDouble(), 9.0, it.toDouble()) }

    // ---------- topes de las hojas ----------
    @Test fun hojaMuyCargada_noDejaElPlanoComoIncompleto() {
        val d = read(doc((0 until 5).joinToString("") { line(0.0, it.toDouble(), 5.0, it.toDouble()) } + paperLines(30)), DxfLimits(maxEntities = 40))
        assertNull("el plano sí cupo: se puede pegar a otro", d.info.limit)
        assertEquals(0, d.info.leftOut)
        assertEquals(5, d.lines.count)
        assertTrue("la hoja lo dice", d.sheets.single().cut)
    }

    @Test fun hojaCortadaAlLeer_loDice() {
        val d = read(doc(line(0.0, 0.0, 1.0, 0.0), blocks = block("*Paper_Space0", (0 until 20).joinToString("") { line(0.0, it.toDouble(), 9.0, it.toDouble()) })),
            DxfLimits(maxVertices = 40))
        assertTrue(d.sheets.single().let { it.paper.lines.count < 20 && it.cut })
    }

    @Test fun sombreadosDeUnaHoja_noCambianLaCuentaDeLasCapas() {
        val hatch = g(0, "HATCH", 67, 1, 8, "MUROS", 10, 0.0, 20, 0.0, 30, 0.0, 2, "ANSI31", 70, 0, 71, 0, 91, 1, 92, 2, 72, 0, 73, 1, 93, 4,
            10, 0.0, 20, 0.0, 10, 10.0, 20, 0.0, 10, 10.0, 20, 10.0, 10, 0.0, 20, 10.0, 97, 0, 75, 0, 76, 1, 52, 0.0, 41, 1.0, 77, 0, 78, 1,
            53, 0.0, 43, 0.0, 44, 0.0, 45, 0.0, 46, 1.0, 79, 0, 98, 0)
        val d = read(doc(line(0.0, 0.0, 1.0, 0.0, "MUROS") + hatch + paperLines(30)), DxfLimits(maxEntities = 100))
        assertTrue("se quitaron los tramos para que quepa lo demás", d.sheets.single().paper.lines.count >= 25)
        assertEquals(1, d.layers.single { it.name == "MUROS" }.count)
    }

    // ---------- ventanas ----------
    @Test fun ventanaRedonda_enUnaHojaNoAbierta() {
        val d = read(doc(line(0.0, 0.0, 1.0, 0.0), blocks = block("*Paper_Space0", g(0, "CIRCLE", 5, "A1", 8, "0", 10, 60.0, 20, 50.0, 40, 20.0) +
            g(0, "VIEWPORT", 8, "0", 10, 60.0, 20, 50.0, 40, 40.0, 41, 40.0, 68, 0, 69, 0, 12, 5.0, 22, 5.0, 16, 0.0, 26, 0.0, 36, 1.0, 45, 400.0, 90, 0x10000, 340, "A1"))))
        assertTrue("su borde es el círculo", d.sheets.single().views.single().clip.size > 8)
    }

    @Test fun ventanaNumerada_igualAlPapel_noSePierde() {
        val v = g(0, "VIEWPORT", 67, 1, 8, "0", 10, 50.0, 20, 40.0, 40, 100.0, 41, 80.0, 68, 2, 69, 2, 12, 50.0, 22, 40.0, 16, 0.0, 26, 0.0, 36, 1.0, 45, 80.0, 90, 0)
        assertEquals(1, read(doc(line(0.0, 0.0, 1.0, 0.0) + v)).sheets.single().views.size)
    }

    @Test fun hojasDeUnPlanoConElModeloPorFuera_noMezclanPapelYTerreno() {
        val s = g(0, "SECTION", 2, "BLOCKS", 0, "BLOCK", 8, "0", 2, "Topo", 70, 4, 10, 0.0, 20, 0.0, 1, "Topo.dwg", 0, "ENDBLK", 0, "ENDSEC") +
            g(0, "SECTION", 2, "ENTITIES") + g(0, "INSERT", 8, "0", 2, "Topo", 10, 0.0, 20, 0.0) + paperLines(3) + g(0, "ENDSEC", 0, "EOF")
        val d = read(s)
        assertEquals(1, d.xrefUses.size)
        val o = d.orSheet()
        assertEquals("se puede ver su hoja", 3, o.lines.count)
        assertTrue("sin ofrecer pegarle el plano que falta", o.xrefUses.isEmpty())
        assertEquals("pero se dice que falta", listOf("Topo.dwg"), o.info.xrefs)
    }

    @Test fun algoSueltoMuyLejos_noDejaLaHojaDeUnPunto() {
        fun h(vararg p: String) = read(doc(line(0.0, 0.0, 1.0, 0.0) + p.joinToString(""))).sheets.single().box()!!
        val frame = (0..30).joinToString("") { paper(0.0, it * 9.9, 420.0, it * 9.9) }
        val far = h(frame, paper(4_880_000.0, 2_070_000.0, 4_880_010.0, 2_070_000.0))
        assertEquals(420.0, far.w, 1e-6); assertEquals(297.0, far.h, 1e-6)
        // Un logo diminuto con miles de vértices no recorta la hoja.
        val logo = h((0..2000).joinToString("") { paper(5.0 + it * 0.001, 5.0, 5.0 + it * 0.001, 7.0) }, paper(0.0, 0.0, 420.0, 0.0), paper(420.0, 0.0, 420.0, 297.0))
        assertEquals(420.0, logo.w, 1e-6); assertEquals(297.0, logo.h, 1e-6)
    }

    // ---------- lo que va encima ----------
    private class Rec(override val solid: Boolean = false) : PlanSink {
        val o = ArrayList<String>()
        override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) { o += "linea %06X".format(rgb and 0xFFFFFF) }
        override fun points(rgb: Int, pts: FloatArray, n: Int) {}
        override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) { o += if (wipe) "tapa" else "relleno %06X".format(rgb and 0xFFFFFF) }
        override fun wide(rgb: Int, px: Float, xy: FloatArray, n: Int, closed: Boolean) { o += "franja %06X".format(rgb and 0xFFFFFF) }
        override fun pic(p: PicData, c: FloatArray) { o += "imagen" }
        override fun clip(xy: FloatArray?) { o += if (xy == null) "fin" else "dentro" }
    }
    private class L(val xy: DoubleArray, val rgb: Int, val style: Int = LineStyle.DEFAULT, val wide: Float = 0f)
    private fun sq(x0: Double, y0: Double, x1: Double, y1: Double) = doubleArrayOf(x0, y0, x1, y0, x1, y1, x0, y1, x0, y0)
    private fun plan(ls: List<L>, pics: List<PlanPic> = emptyList(), lts: List<LineType> = emptyList()): DxfDrawing {
        val start = IntArray(ls.size + 1); for (i in ls.indices) start[i + 1] = start[i] + ls[i].xy.size / 2
        val p = Polys(ls.flatMap { it.xy.toList() }.toDoubleArray(), start, IntArray(ls.size), IntArray(ls.size) { ls[it].rgb }, ls.size,
            IntArray(ls.size) { ls[it].style }, FloatArray(ls.size) { ls[it].wide })
        return DxfDrawing(listOf(DxfLayer("0", 0xFFFFFF, false, false)), p, Pts(DoubleArray(0), IntArray(0), IntArray(0), 0), emptyList(),
            DxfInfo("AC1032", "UTF-8", 6, null, null, emptyMap(), emptyMap(), 0, 0, 0, null, false, emptyList()), null, linetypes = lts, pics = pics)
    }
    private fun draw(d: DxfDrawing, solid: Boolean = false, ppm: Double = 8.0) = Rec(solid).also {
        PlanLines.of(d).draw(View2D(50.0, 40.0, ppm, 0.0, 0.0, -ppm, 500.0, 400.0), Fit.ID, 1000f, 800f, BooleanArray(1) { true }, it)
    }.o
    private val fill = LineStyle.of(0, 25, LineStyle.FILL or LineStyle.NOLINE)
    private val wipe = LineStyle.of(0, 25, LineStyle.FILL or LineStyle.NOLINE or LineStyle.WIPEOUT)
    private fun photo(order: Int) = PlanPic(PicData(1, 1, IntArray(1)), 0.0, 0.0, 50.0, 0.0, 0.0, 50.0, 0, order)

    @Test fun franjaAncha_noTapaElEjeQueVaEncima() {
        val o = draw(plan(listOf(L(doubleArrayOf(0.0, 40.0, 100.0, 40.0), 0xC0C0C0, wide = 7f), L(doubleArrayOf(0.0, 40.0, 100.0, 40.0), 0x0000FF))))
        assertEquals(listOf("franja C0C0C0", "linea 0000FF"), o)
    }

    @Test fun demarcacionSegmentadaConAncho_noSaleContinua() {
        val o = draw(plan(listOf(L(doubleArrayOf(0.0, 40.0, 100.0, 40.0), 0xFFFFFF, LineStyle.of(1, 25), 1f)), lts = listOf(LineType("TRAZOS", doubleArrayOf(3.0, -5.0)))))
        assertFalse(o.any { it.startsWith("franja") }); assertTrue(o.isNotEmpty())
    }

    @Test fun rellenosEImagenes_enUnaHoja_vanEnSuOrden() {
        val fondo = L(sq(0.0, 0.0, 90.0, 70.0), 0xFFFF00, fill); val figura = L(sq(10.0, 10.0, 30.0, 30.0), 0xFF0000, fill)
        assertEquals("el fondo va debajo aunque su color vaya después", listOf("relleno FFFF00", "relleno FF0000"), draw(plan(listOf(fondo, figura)), solid = true))
        assertEquals("en el editor, de a un color", listOf("relleno FF0000", "relleno FFFF00"), draw(plan(listOf(fondo, figura))))
        assertEquals("la flecha va encima de la foto", listOf("relleno FFFF00", "imagen", "relleno FF0000"), draw(plan(listOf(fondo, figura), listOf(photo(1)))))
        assertEquals("sin rellenos la foto también sale", listOf("imagen"), draw(plan(listOf(L(doubleArrayOf(900.0, 0.0, 901.0, 0.0), 0)), listOf(photo(0)))))
        val isla = LineStyle.of(0, 25, LineStyle.FILL or LineStyle.NOLINE or LineStyle.JOIN)
        assertEquals("una letra con hueco, encima de su fondo", listOf("relleno 0000FF", "relleno FFFFFF"),
            draw(plan(listOf(L(sq(0.0, 0.0, 90.0, 70.0), 0x0000FF, fill), L(sq(10.0, 10.0, 30.0, 30.0), 0xFFFFFF, fill), L(sq(15.0, 15.0, 25.0, 25.0), 0xFFFFFF, isla))), solid = true))
    }

    @Test fun loDeEncimaDeUnaTapa_seRepintaSoloDentroDeElla() {
        val o = draw(plan(listOf(L(sq(10.0, 10.0, 20.0, 20.0), 0, wipe), L(sq(0.0, 0.0, 90.0, 70.0), 0xFFFF00, fill), L(doubleArrayOf(60.0, 60.0, 80.0, 60.0), 0x0000FF))), solid = true)
        assertEquals(listOf("relleno FFFF00", "linea 0000FF", "tapa", "dentro", "relleno FFFF00", "fin"), o)
    }

    @Test fun tapaConDemasiadoEncima_noSePinta() {
        fun o(n: Int) = draw(plan(listOf(L(sq(10.0, 10.0, 20.0, 20.0), 0, wipe)) + List(n) { L(doubleArrayOf(5.0, 15.0, 25.0, 15.0), 0x0000FF) }))
        assertTrue("tapa" in o(PlanLines.MAX_AFTER))
        assertFalse("taparía la que no cupo", "tapa" in o(PlanLines.MAX_AFTER + 1))
    }

    @Test fun tapasDescartadas_noGastanElCupoDeLasDemas() {
        val big = List(5) { L(sq(10.0, 10.0, 20.0, 20.0), 0, wipe) }
        val ok = L(sq(60.0, 60.0, 70.0, 70.0), 0, wipe)
        val o = draw(plan(big + ok + List(PlanLines.MAX_AFTER + 1) { L(doubleArrayOf(5.0, 15.0, 25.0, 15.0), 0x0000FF) } + L(doubleArrayOf(55.0, 65.0, 75.0, 65.0), 0x0000FF)))
        assertEquals(1, o.count { it == "tapa" })
    }

    @Test fun conLaFotoFueraDeLaVista_losRellenosVanDeAUnColor() {
        val ls = List(20) { L(sq(it.toDouble(), 0.0, it + 0.5, 5.0), if (it % 2 == 0) 0xFF0000 else 0x00FF00, fill) }
        fun calls(p: PlanPic): Int { var n = 0
            PlanLines.of(plan(ls, listOf(p))).draw(View2D(10.0, 0.0, 8.0, 0.0, 0.0, -8.0, 500.0, 400.0), Fit.ID, 1000f, 800f, BooleanArray(1) { true }, object : PlanSink {
                override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) {}
                override fun points(rgb: Int, pts: FloatArray, n: Int) {}
                override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) {}
                override fun fills(rgb: Int, xy: FloatArray, ring: IntArray, rings: Int) { n++ }
            })
            return n
        }
        assertEquals(2, calls(PlanPic(PicData(1, 1, IntArray(1)), 5000.0, 0.0, 5.0, 0.0, 0.0, 5.0, 0, 3)))
        assertEquals("a la vista, en su orden", 20, calls(photo(3)))
    }

    @Test fun notaDeMuchosRenglones_seVeHastaElFinal() {
        val t = DxfText(0.0, 0.0, 1.0, 0.0, List(80) { "NOTA $it" }.joinToString("\n"), 0, 0, va = 3, line = DxfText.MTEXT_LINE)
        assertTrue(PlanTexter.reach(t, 12f) >= 79 * 12 * DxfText.MTEXT_LINE)
    }

    @Test fun recortarAlrededorDeUnaImagen() {
        val d = plan(listOf(L(doubleArrayOf(900.0, 0.0, 901.0, 0.0), 0)), listOf(photo(0)))
        assertTrue(PlanCut.anyInside(d, sq(-5.0, -5.0, 60.0, 60.0)))
        assertFalse(PlanCut.anyInside(d, sq(200.0, 200.0, 260.0, 260.0)))
    }

    @Test fun imagenDeUnPlanoPegado_vaEncimaDeSuTapa() {
        val host = read(g(0, "SECTION", 2, "BLOCKS", 0, "BLOCK", 8, "0", 2, "Topo", 70, 4, 10, 0.0, 20, 0.0, 1, "Topo.dwg", 0, "ENDBLK", 0, "ENDSEC") +
            g(0, "SECTION", 2, "ENTITIES") + g(0, "INSERT", 8, "0", 2, "Topo", 10, 0.0, 20, 0.0) + line(0.0, 0.0, 1.0, 0.0) + g(0, "ENDSEC", 0, "EOF"))
        val m = PlanXref.merge(host, mapOf("TOPO" to plan(listOf(L(sq(0.0, 0.0, 60.0, 60.0), 0, wipe)), listOf(photo(1)))), 1_000_000)
        val o = draw(m)
        assertTrue("$o", o.lastIndexOf("imagen") > o.indexOf("tapa"))
    }

    // ---------- imágenes pegadas ----------
    @Test fun imagenPegada_queDiceMedirGigas_noPideMemoria() {
        val b = ByteBuffer.allocate(128 + 512 * 4).order(ByteOrder.LITTLE_ENDIAN); val h = 128
        b.putInt(h, 0xE011CFD0.toInt()); b.putInt(h + 4, 0xE11AB1A1.toInt()); b.putShort(h + 30, 9); b.putShort(h + 32, 6); b.putInt(h + 44, 1); b.putInt(h + 48, 1)
        b.putInt(h + 56, 0x7FFFFFFF); b.putInt(h + 60, -2); b.putInt(h + 68, -2)
        for (k in 0 until 109) b.putInt(h + 76 + 4 * k, if (k == 0) 0 else -1)
        // El directorio (sector 1) sigue en sí mismo: una cadena que no acaba.
        for (k in 0 until 128) b.putInt(h + 512 + 4 * k, if (k == 1) 1 else -1)
        for ((k, n) in listOf("Root Entry", "CONTENTS").withIndex()) {
            val at = h + 1024 + 128 * k; val u = n.toByteArray(Charsets.UTF_16LE)
            for ((j, c) in u.withIndex()) b.put(at + j, c)
            b.putShort(at + 64, (u.size + 2).toShort()); b.put(at + 66, if (k == 0) 5 else 2); b.putInt(at + 116, -2); b.putInt(at + 120, 0x70000000)
        }
        assertNull(OlePic.read(b.array()))
    }

    @Test fun logoConTransparencia_noSaleConFondoNegro() {
        val h = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN)
        h.putInt(40); h.putInt(3); h.putInt(1); h.putShort(1); h.putShort(32)
        // Azul entero, transparente, y rojo a la mitad (ya multiplicado).
        val d = h.array() + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array()
        val b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN); b.putInt(40, 0xFF0000C8.toInt()); b.putInt(44, 0); b.putInt(48, 0x80800000.toInt())
        assertArrayEquals(intArrayOf(0xFF0000C8.toInt(), 0, 0x80FF0000.toInt()), Dib.read(d, 0, 40, 1000, alpha = true)!!.px)
        val q = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN).apply { putInt(40); putInt(2); putInt(2); putShort(1); putShort(32); putInt(40, 0xFFFF0000.toInt()) }.array()
        assertEquals("al reducirla se promedia sin borde oscuro", 0x3FFF0000, Dib.read(q, 0, 40, 1, alpha = true)!!.px.single())
        assertEquals("sin transparencia, como siempre", 0xFF000000.toInt(), Dib.read(d, 0, 40, 1000)!!.px[1])
    }
}
