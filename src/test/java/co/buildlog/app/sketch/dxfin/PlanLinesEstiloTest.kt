package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.View2D
import org.junit.Assert.*
import org.junit.Test

/**
 * El plano de fondo con estilos (0.24.0): trazos de los tipos de línea en la pantalla (continuos si el patrón no se alcanza a
 * ver), grosores, rellenos con islas, bordes que no se dibujan, tapas de fondo con lo de después encima y textos tapados, y el
 * recorte que conserva todo eso.
 */
class PlanLinesEstiloTest {
    /** Una vista sin girar: [ppm] píxeles por unidad, con ([cx], [cy]) en el centro de una pantalla de 1000 × 800. */
    private fun view(cx: Double, cy: Double, ppm: Double) = View2D(cx, cy, ppm, 0.0, 0.0, -ppm, 500.0, 400.0, 0.0, 0.0)

    private class Rec : PlanSink {
        val segs = ArrayList<FloatArray>(); val lws = ArrayList<Int>(); val order = ArrayList<String>()
        val fills = ArrayList<Pair<Boolean, Int>>() // (tapa, anillos)
        override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) {
            for (k in 0 until n / 4) { segs += pts.copyOfRange(4 * k, 4 * k + 4); lws += lw }
            order += "lineas"
        }
        override fun points(rgb: Int, pts: FloatArray, n: Int) { order += "puntos" }
        override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) {
            fills += wipe to rings; order += if (wipe) "tapa" else "relleno"
        }
    }

    /** Un plano hecho a mano: polilíneas (x, y…) con su estilo, y textos. */
    private fun plan(polys: List<Pair<DoubleArray, Int>>, texts: List<DxfText> = emptyList(), lts: List<LineType> = emptyList()): DxfDrawing {
        val xy = ArrayList<Double>(); val start = ArrayList<Int>()
        for ((p, _) in polys) { start += xy.size / 2; xy.addAll(p.toList()) }
        start += xy.size / 2
        val n = polys.size
        val lines = Polys(xy.toDoubleArray(), start.toIntArray(), IntArray(n), IntArray(n) { 0xFFFFFF }, n, IntArray(n) { polys[it].second })
        val info = DxfInfo("AC1032", "UTF-8", 6, null, null, emptyMap(), emptyMap(), 0, 0, 0, null, false, emptyList())
        return DxfDrawing(listOf(DxfLayer("0", 0xFFFFFF, false, false)), lines, Pts(DoubleArray(0), IntArray(0), IntArray(0), 0), texts, info, null,
            linetypes = lts)
    }

    private val all = BooleanArray(1) { true }
    private fun sq(x0: Double, y0: Double, x1: Double, y1: Double) = doubleArrayOf(x0, y0, x1, y0, x1, y1, x0, y1, x0, y0)

    @Test fun trazos_seVenDeCerca_yDeLejosEsContinua() {
        // Línea de 100 unidades con trazo 2 y hueco 1 (patrón de 3).
        val d = plan(listOf(doubleArrayOf(0.0, 0.0, 100.0, 0.0) to LineStyle.of(1, 25)), lts = listOf(LineType("TRAZOS", doubleArrayOf(2.0, -1.0))))
        val pl = PlanLines.of(d)
        val cerca = Rec()
        pl.draw(view(50.0, 0.0, 8.0), Fit.ID, 1000f, 800f, all, cerca)
        assertEquals("100 / 3 trazos", 34, cerca.segs.size)
        assertEquals(16f, cerca.segs[0][2] - cerca.segs[0][0], 1e-3f) // 2 unidades × 8 px
        val lejos = Rec()
        pl.draw(view(50.0, 0.0, 1.0), Fit.ID, 1000f, 800f, all, lejos) // el patrón mide 3 px: no se alcanza a ver
        assertEquals(1, lejos.segs.size)
    }

    /** Muy de cerca, una línea larga: solo se calculan los trazos de lo que se ve, y siguen el mismo patrón que de lejos. */
    @Test fun trazos_soloLoQueSeVe_yElPatronNoSeCorre() {
        val d = plan(listOf(doubleArrayOf(0.0, 0.0, 1_000_000.0, 0.0) to LineStyle.of(1, 25)), lts = listOf(LineType("TRAZOS", doubleArrayOf(2.0, -1.0))))
        val r = Rec()
        // La pantalla va de x = 499.951 a 500.051, a mil kilómetros del comienzo de la línea.
        PlanLines.of(d).draw(view(500_001.0, 0.0, 10.0), Fit.ID, 1000f, 800f, all, r)
        assertTrue("solo lo de la pantalla (unos 100 / 3)", r.segs.size in 30..40)
        // Cada trazo empieza donde el patrón lo pone: en un múltiplo de 3.
        for (sg in r.segs) {
            val x0 = 500_001.0 + (sg[0] - 500.0) / 10.0
            val m = ((x0 % 3.0) + 3.0) % 3.0
            assertTrue("trazo en $x0", m < 1e-3 || m > 3 - 1e-3 || sg[0] <= 0.5f)
        }
    }

    @Test fun puntosDelPatron_sonTrazosCortisimos() {
        val d = plan(listOf(doubleArrayOf(0.0, 0.0, 10.0, 0.0) to LineStyle.of(1, 25)), lts = listOf(LineType("PUNTOS", doubleArrayOf(0.0, -1.0))))
        val r = Rec()
        PlanLines.of(d).draw(view(5.0, 0.0, 20.0), Fit.ID, 1000f, 800f, all, r)
        assertEquals(10, r.segs.size)
        assertTrue(r.segs.all { it[2] - it[0] in 1f..2f })
    }

    @Test fun grosor_llegaConCadaTramo() {
        val d = plan(listOf(doubleArrayOf(0.0, 0.0, 1.0, 0.0) to LineStyle.of(0, 70), doubleArrayOf(0.0, 1.0, 1.0, 1.0) to LineStyle.of(0, 25)))
        val r = Rec()
        PlanLines.of(d).draw(view(0.5, 0.5, 100.0), Fit.ID, 1000f, 800f, all, r)
        assertEquals(setOf(25, 70), r.lws.toSet())
    }

    @Test fun relleno_conIsla_vaDebajo_ySinBorde() {
        val d = plan(listOf(
            sq(0.0, 0.0, 10.0, 10.0) to LineStyle.of(0, 25, LineStyle.FILL or LineStyle.NOLINE),
            sq(4.0, 4.0, 6.0, 6.0) to LineStyle.of(0, 25, LineStyle.FILL or LineStyle.NOLINE or LineStyle.JOIN),
            doubleArrayOf(0.0, 20.0, 10.0, 20.0) to LineStyle.DEFAULT))
        val r = Rec()
        PlanLines.of(d).draw(view(5.0, 10.0, 20.0), Fit.ID, 1000f, 800f, all, r)
        assertEquals(listOf(false to 2), r.fills)
        assertEquals("relleno", r.order.first())
        assertEquals("solo la línea suelta: los bordes del relleno no", 1, r.segs.size)
    }

    @Test fun tapaDeFondo_loDeDespuesVaEncima_yTapaLosTextosDeAntes() {
        val d = plan(listOf(
            doubleArrayOf(-5.0, 5.0, 15.0, 5.0) to LineStyle.DEFAULT, // antes: queda debajo de la tapa
            sq(0.0, 0.0, 10.0, 10.0) to LineStyle.of(0, 25, LineStyle.FILL or LineStyle.WIPEOUT or LineStyle.NOLINE),
            doubleArrayOf(-5.0, 6.0, 15.0, 6.0) to LineStyle.DEFAULT), // después: encima
            texts = listOf(DxfText(5.0, 5.0, 1.0, 0.0, "tapado", 0, 0, order = 0), DxfText(5.0, 5.0, 1.0, 0.0, "encima", 0, 0, order = 2),
                DxfText(50.0, 50.0, 1.0, 0.0, "lejos", 0, 0, order = 0)))
        val pl = PlanLines.of(d)
        val r = Rec()
        pl.draw(view(5.0, 5.0, 20.0), Fit.ID, 1000f, 800f, all, r)
        assertEquals(listOf(true to 1), r.fills)
        val tapa = r.order.indexOf("tapa")
        assertTrue("la tapa va después de las líneas", tapa > r.order.indexOf("lineas"))
        assertEquals("la línea de después se pinta otra vez encima", "lineas", r.order.getOrNull(tapa + 1))
        assertEquals(3, r.segs.size)
        assertTrue(pl.textHidden(0)); assertFalse(pl.textHidden(1)); assertFalse(pl.textHidden(2))
    }

    @Test fun recorte_conservaEstilos_yUnRellenoCortadoQuedaDeBorde() {
        val lt = listOf(LineType("TRAZOS", doubleArrayOf(2.0, -1.0)))
        val d = plan(listOf(
            sq(0.0, 0.0, 10.0, 10.0) to LineStyle.of(0, 25, LineStyle.FILL or LineStyle.NOLINE),
            sq(30.0, 0.0, 40.0, 10.0) to LineStyle.of(0, 25, LineStyle.FILL or LineStyle.NOLINE),
            doubleArrayOf(0.0, 20.0, 50.0, 20.0) to LineStyle.of(1, 50)),
            texts = listOf(DxfText(1.0, 21.0, 1.0, 0.0, "t", 0, 0, order = 2)), lts = lt)
        val c = PlanCut.cut(d, doubleArrayOf(-1.0, -1.0, 35.0, -1.0, 35.0, 30.0, -1.0, 30.0))
        assertEquals(lt, c.linetypes)
        val styles = (0 until c.lines.count).map { c.lines.style(it) }
        assertTrue("el que queda entero sigue relleno", LineStyle.has(styles[0], LineStyle.FILL))
        assertTrue("el cortado queda de borde", styles.drop(1).dropLast(1).all { !LineStyle.has(it, LineStyle.FILL) && !LineStyle.has(it, LineStyle.NOLINE) })
        assertEquals(1, LineStyle.lt(styles.last())); assertEquals(50, LineStyle.lw(styles.last()))
        assertEquals("el texto sigue después de los rellenos", c.lines.count - 1, c.texts.single().order)
    }

    /** Si el borde corta una isla, el relleno entero queda de borde (si no, la isla saldría rellena). */
    @Test fun recorte_islaCortada_todoElRellenoQuedaDeBorde() {
        val f = LineStyle.FILL or LineStyle.NOLINE
        val d = plan(listOf(sq(0.0, 0.0, 10.0, 10.0) to LineStyle.of(0, 25, f), sq(4.0, 4.0, 12.0, 6.0) to LineStyle.of(0, 25, f or LineStyle.JOIN)))
        val c = PlanCut.cut(d, doubleArrayOf(-1.0, -1.0, 11.0, -1.0, 11.0, 11.0, -1.0, 11.0))
        assertTrue((0 until c.lines.count).none { LineStyle.has(c.lines.style(it), LineStyle.FILL) || LineStyle.has(c.lines.style(it), LineStyle.NOLINE) })
    }
}
