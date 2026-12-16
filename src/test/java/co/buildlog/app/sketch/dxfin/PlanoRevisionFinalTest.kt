package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.View2D
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sin

/**
 * Lo que se arregló al dibujar el plano de fondo en la revisión final de la 0.24.0: lo que va encima de las tapas de fondo no pasa
 * del tope de cada cuadro (y de lejos va simplificado); los rellenos sueltos de un color van juntos; sin tapas no se arma lo de
 * las tapas; los textos debajo de una tapa de una capa oculta se ven; una tapa recortada no deja su marco; los imanes y los
 * bloques traídos no toman los tramos de los patrones; y esos tramos llegan aparte para pintarlos con el color de los rellenos.
 */
class PlanoRevisionFinalTest {
    private fun view(cx: Double, cy: Double, ppm: Double) = View2D(cx, cy, ppm, 0.0, 0.0, -ppm, 500.0, 400.0, 0.0, 0.0)

    /** Cuenta lo que llega, sin guardarlo. */
    private class Rec : PlanSink {
        var segs = 0; var lineCalls = 0; var patSegs = 0
        var wipes = 0; val fills = ArrayList<Int>(); val batches = ArrayList<Pair<Int, Int>>() // (color, anillos)
        override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) { segs += n / 4; lineCalls++ }
        override fun pattern(rgb: Int, lw: Int, pts: FloatArray, n: Int) { patSegs += n / 4 }
        override fun points(rgb: Int, pts: FloatArray, n: Int) {}
        override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) { if (wipe) wipes++ else fills += rings }
        override fun fills(rgb: Int, xy: FloatArray, ring: IntArray, rings: Int) { batches += rgb to rings }
    }

    private class Poly(val xy: DoubleArray, val st: Int, val layer: Int = 0, val rgb: Int = 0xFFFFFF)

    private fun drawing(lines: Polys, texts: List<DxfText>, layers: Int): DxfDrawing {
        val info = DxfInfo("AC1032", "UTF-8", 6, null, null, emptyMap(), emptyMap(), 0, 0, 0, null, false, emptyList())
        return DxfDrawing(List(layers) { DxfLayer("C$it", 0xFFFFFF, false, false) }, lines, Pts(DoubleArray(0), IntArray(0), IntArray(0), 0), texts,
            info, null)
    }

    private fun plan(polys: List<Poly>, texts: List<DxfText> = emptyList(), layers: Int = 1): DxfDrawing {
        val xy = ArrayList<Double>(); val start = ArrayList<Int>()
        for (p in polys) { start += xy.size / 2; xy.addAll(p.xy.toList()) }
        start += xy.size / 2
        val n = polys.size
        return drawing(Polys(xy.toDoubleArray(), start.toIntArray(), IntArray(n) { polys[it].layer }, IntArray(n) { polys[it].rgb }, n,
            IntArray(n) { polys[it].st }), texts, layers)
    }

    private fun sq(x0: Double, y0: Double, x1: Double, y1: Double) = doubleArrayOf(x0, y0, x1, y0, x1, y1, x0, y1, x0, y0)
    private val wipe = LineStyle.of(0, 25, LineStyle.FILL or LineStyle.WIPEOUT or LineStyle.NOLINE)
    private val solid = LineStyle.of(0, 25, LineStyle.FILL or LineStyle.NOLINE)
    private val all = BooleanArray(4) { true }

    /**
     * C1: 54 tapas y 3000 curvas de 200 vértices encima. Antes, lo de encima de cada tapa se volvía a pintar con todo su detalle,
     * en cada tapa: más de cinco millones de vértices en un cuadro. Ahora no pasa del tope (contando las líneas de siempre), de
     * lejos va la versión simplificada y se pintan las tapas que caben con lo suyo encima.
     */
    @Test fun tapasConCurvasLargasEncima_noPasanDelTopeDelCuadro() {
        val tapas = 54; val curvas = 3000; val pv = 200
        val n = tapas + curvas
        val xy = DoubleArray(2 * (tapas * 5 + curvas * pv)); val start = IntArray(n + 1); val st = IntArray(n)
        var v = 0
        for (g in 0 until tapas) {
            start[g] = v
            val x0 = (g % 9) * 100.0; val y0 = (g / 9) * 100.0
            sq(x0, y0, x0 + 150, y0 + 150).copyInto(xy, 2 * v)
            v += 5
            st[g] = wipe
        }
        for (c in 0 until curvas) {
            start[tapas + c] = v
            val y = c * 0.3
            for (k in 0 until pv) { xy[2 * v] = k * 5.0; xy[2 * v + 1] = y + 2 * sin(k * 0.7); v++ }
            st[tapas + c] = LineStyle.DEFAULT
        }
        start[n] = v
        val d = drawing(Polys(xy, start, IntArray(n), IntArray(n) { 0xFFFFFF }, n, st), emptyList(), 1)
        val pl = PlanLines.of(d)
        // Todo el plano.
        val lejos = Rec()
        pl.draw(view(500.0, 450.0, 0.8), Fit.ID, 1000f, 800f, all, lejos)
        val nivel = pl.lastLevel
        assertTrue("de lejos, la versión simplificada", nivel > 0)
        assertTrue("segmentos: ${lejos.segs}", lejos.segs <= PlanLines.MAX_VERTICES)
        assertTrue("vértices: ${pl.lastVertices}", pl.lastVertices <= PlanLines.MAX_VERTICES)
        // Las que caben con lo suyo encima (aquí no todas: cada curva cruza nueve tapas).
        assertTrue("alguna tapa se pinta", lejos.wipes > 0)
        // Más cerca: las curvas con todo su detalle y lo de encima de las tapas sin pasar del tope.
        val cerca = Rec()
        pl.draw(view(150.0, 150.0, 800.0 / 300), Fit.ID, 1000f, 800f, all, cerca)
        assertTrue("más detalle", pl.lastLevel < nivel)
        assertTrue("segmentos: ${cerca.segs}", cerca.segs <= PlanLines.MAX_VERTICES)
        assertTrue("vértices: ${pl.lastVertices}", pl.lastVertices <= PlanLines.MAX_VERTICES)
        assertTrue("alguna tapa alcanzó", cerca.wipes > 0)
    }

    /** M1: los rellenos de un solo anillo van de a un color en una sola llamada; los que tienen islas, uno por uno. */
    @Test fun rellenosSueltos_vanJuntosPorColor() {
        val rojo = 0xFF0000; val azul = 0x0000FF
        val d = plan(listOf(
            Poly(sq(0.0, 0.0, 1.0, 1.0), solid, rgb = rojo),
            Poly(sq(2.0, 0.0, 3.0, 1.0), solid, rgb = azul),
            Poly(sq(4.0, 0.0, 5.0, 1.0), solid, rgb = rojo),
            Poly(sq(6.0, 0.0, 9.0, 3.0), solid, rgb = rojo),
            Poly(sq(7.0, 1.0, 8.0, 2.0), solid or LineStyle.JOIN, rgb = rojo),
            Poly(sq(0.0, 5.0, 1.0, 6.0), solid, rgb = rojo)))
        val r = Rec()
        PlanLines.of(d).draw(view(4.5, 3.0, 50.0), Fit.ID, 1000f, 800f, all, r)
        assertEquals("el que tiene isla, aparte", listOf(2), r.fills)
        assertEquals(listOf(azul to 1, rojo to 3), r.batches.sortedBy { it.first })
    }

    /** El reemplazo de siempre: cada anillo es un relleno aparte. */
    @Test fun sinPintarDeAUnColor_cadaAnilloEsUnRelleno() {
        val got = ArrayList<Int>()
        val s = object : PlanSink {
            override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) {}
            override fun points(rgb: Int, pts: FloatArray, n: Int) {}
            override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) { assertFalse(wipe); got += ring[1] - ring[0] }
        }
        s.fills(0, FloatArray(14), intArrayOf(0, 3, 7), 2)
        assertEquals(listOf(3, 4), got)
    }

    /** M2: sin tapas no se arma lo de las tapas, y dónde está cada relleno en cada versión se arma solo al dibujarla. */
    @Test fun sinTapas_nadaDeLasTapas_yLasVersionesSoloAlDibujar() {
        // Bastantes vértices para tener versiones simplificadas.
        val polys = ArrayList<Poly>()
        for (k in 0 until 400) polys += Poly(DoubleArray(400) { if (it % 2 == 0) it * 0.5 else k + sin(it * 1.0) }, LineStyle.DEFAULT)
        for (k in 0 until 50) polys += Poly(sq(k * 3.0, -10.0, k * 3.0 + 2, -8.0), solid)
        val pl = PlanLines.of(plan(polys))
        val f = PlanLines::class.java.getDeclaredField("fx").apply { isAccessible = true }.get(pl) as PlanLines.Fills
        assertNull(f.after); assertNull(f.afterStart); assertNull(f.afterFills); assertNull(f.hidBy); assertNull(f.skip)
        assertTrue("hay versiones", f.q.length() > 1)
        for (k in 0 until f.q.length()) assertNull(f.q.get(k))
        pl.draw(view(50.0, 200.0, 2.0), Fit.ID, 1000f, 800f, all, Rec())
        for (k in 0 until f.q.length()) assertEquals(k == pl.lastLevel, f.q.get(k) != null)
    }

    /** M3: una tapa de una capa oculta no tapa: el texto se ve otra vez. Con dos tapas, hasta que se ocultan las dos. */
    @Test fun tapaDeCapaOculta_elTextoSeVe() {
        val d = plan(listOf(
            Poly(sq(0.0, 0.0, 10.0, 10.0), wipe, layer = 1),
            Poly(sq(-1.0, -1.0, 11.0, 11.0), wipe, layer = 2),
            Poly(sq(20.0, 0.0, 30.0, 10.0), wipe, layer = 1)),
            texts = listOf(DxfText(5.0, 5.0, 1.0, 0.0, "bajo dos", 0, 0, order = 0), DxfText(25.0, 5.0, 1.0, 0.0, "bajo una", 0, 0, order = 0),
                DxfText(50.0, 5.0, 1.0, 0.0, "suelto", 0, 0, order = 0)),
            layers = 3)
        val pl = PlanLines.of(d)
        assertTrue(pl.textHidden(0)); assertTrue(pl.textHidden(1)); assertFalse(pl.textHidden(2))
        val todas = booleanArrayOf(true, true, true)
        assertTrue(pl.textHidden(0, todas)); assertTrue(pl.textHidden(1, todas)); assertFalse(pl.textHidden(2, todas))
        val sin1 = booleanArrayOf(true, false, true)
        assertTrue("la otra tapa lo sigue tapando", pl.textHidden(0, sin1))
        assertFalse(pl.textHidden(1, sin1))
        assertFalse(pl.textHidden(0, booleanArrayOf(true, false, false)))
        assertTrue("una capa que no está en la lista se ve", pl.textHidden(1, booleanArrayOf(true)))
    }

    /** M5: una tapa recortada no deja su marco a la vista; un relleno recortado sí queda de borde. */
    @Test fun tapaRecortada_noDejaMarco_yElRellenoQuedaDeBorde() {
        val rojo = 0xFF0000; val azul = 0x0000FF
        val d = plan(listOf(
            Poly(sq(0.0, 0.0, 10.0, 10.0), wipe, rgb = rojo),
            Poly(sq(0.0, 20.0, 10.0, 30.0), solid, rgb = azul),
            Poly(sq(1.0, 40.0, 3.0, 42.0), wipe, rgb = rojo))) // entera: sigue siendo tapa
        val c = PlanCut.cut(d, doubleArrayOf(-1.0, -1.0, 5.0, -1.0, 5.0, 50.0, -1.0, 50.0))
        val st = (0 until c.lines.count).map { c.lines.rgb[it] to c.lines.style(it) }
        val tapas = st.filter { it.first == rojo }.map { it.second }
        assertTrue(tapas.isNotEmpty())
        assertEquals("una sola tapa entera", 1, tapas.count { LineStyle.has(it, LineStyle.WIPEOUT) })
        assertTrue("lo cortado de la tapa no se dibuja", tapas.filter { !LineStyle.has(it, LineStyle.WIPEOUT) }
            .all { !LineStyle.has(it, LineStyle.FILL) && LineStyle.has(it, LineStyle.NOLINE) })
        val relleno = st.filter { it.first == azul }.map { it.second }
        assertTrue(relleno.isNotEmpty() && relleno.all { !LineStyle.has(it, LineStyle.FILL) && !LineStyle.has(it, LineStyle.NOLINE) })
        // Al dibujarlo: solo el borde del relleno y la tapa entera.
        val r = Rec()
        PlanLines.of(c).draw(view(2.0, 20.0, 15.0), Fit.ID, 1000f, 800f, all, r)
        assertEquals(1, r.wipes)
        assertTrue(r.segs in 1..8)
        var lineas = 0
        val solo = object : PlanSink {
            override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) { if (rgb == rojo) lineas += n / 4 }
            override fun points(rgb: Int, pts: FloatArray, n: Int) {}
            override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) {}
        }
        PlanLines.of(c).draw(view(2.0, 20.0, 15.0), Fit.ID, 1000f, 800f, all, solo)
        assertEquals("ningún marco de tapa", 0, lineas)
    }

    /** Los tramos de los patrones llegan aparte; el borde escondido de su sombreado no se dibuja; los imanes no los toman (M7). */
    @Test fun tramosDePatron_vanAparte_yLosImanesNoLosToman() {
        val pat = LineStyle.of(0, 25, LineStyle.PATTERN)
        val d = plan(listOf(
            Poly(sq(0.0, 0.0, 10.0, 10.0), LineStyle.of(0, 25, LineStyle.PATTERN or LineStyle.NOLINE)),
            Poly(doubleArrayOf(0.0, 5.0, 10.0, 5.0), pat),
            Poly(doubleArrayOf(0.0, 6.0, 10.0, 6.0), pat),
            Poly(doubleArrayOf(0.0, 20.0, 10.0, 20.0), LineStyle.DEFAULT)))
        val pl = PlanLines.of(d)
        val r = Rec()
        pl.draw(view(5.0, 10.0, 30.0), Fit.ID, 1000f, 800f, all, r)
        assertEquals(2, r.patSegs)
        assertEquals("solo la línea: el borde escondido no", 1, r.segs)
        val got = ArrayList<P>()
        pl.near(5.0, 5.2, 1.0, all, { a, _ -> got += a })
        assertTrue("ni el patrón ni el borde escondido", got.isEmpty())
        pl.near(5.0, 19.5, 1.0, all, { a, _ -> got += a })
        assertEquals(listOf(P(0.0, 20.0)), got)
    }

    /**
     * M6: «Traer bloques» no toma los tramos de los patrones (se comían el tope y lo de después quedaba por fuera) ni las tapas de
     * fondo (salían como rectángulos). Los bordes de los sombreados y de los rellenos sí, como antes de la 0.24.0.
     */
    @Test fun traerBloques_sinPatronesNiTapas_yConTodoLoDemas() {
        val b = object : PlanBuilder(DxfLimits(blocks = true), { false }) {}
        val def = BlockDef("ESCUDO", 0.0, 0.0, false)
        b.blocks["ESCUDO"] = def
        fun poly(st: Int, vararg xy: Double) { b.tmp.clear(); for (v in xy) b.tmp.add(v); b.addPoly(def.bag, Xf.ID, 0, BYLAYER, st, 1.0) }
        poly(wipe, 0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0, 0.0, 0.0)
        val cuadro = doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0)
        // Dos sombreados con 15 000 líneas cada uno (60 000 vértices: el tope de un bloque traído).
        val denso = listOf(PatLine(0.0, 0.0, 0.0, 0.0, 10.0 / 15_000, DoubleArray(0)))
        b.hatchInto(def.bag, listOf(cuadro), false, denso, Xf.ID, 0, BYLAYER, RAW_BYLAYER, 1.0)
        b.hatchInto(def.bag, listOf(cuadro), false, denso, Xf.ID, 0, BYLAYER, RAW_BYLAYER, 1.0)
        assertTrue("los patrones se calcularon", (0 until def.bag.layer.n).count { LineStyle.has(def.bag.style.a[it], LineStyle.PATTERN) } > 20_000)
        b.hatchInto(def.bag, listOf(cuadro), true, emptyList(), Xf.ID, 0, BYLAYER, RAW_BYLAYER, 1.0)
        poly(RAW_BYLAYER, 0.0, 0.0, 20.0, 20.0)
        val d = b.build("AC1032", "UTF-8", 6, null, null, false, null)
        val blk = d.blocks.single()
        assertEquals("los dos bordes de los patrones, el del relleno y la línea", 4, blk.lines.size)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 20.0, 20.0), blk.lines.last(), 1e-12)
    }
}
