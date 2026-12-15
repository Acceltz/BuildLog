package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.Ed
import co.buildlog.app.sketch.El
import co.buildlog.app.sketch.Kind
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.PlanIssue
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.View2D
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Recortar el plano recibido (etapa 6.2): las líneas se cortan justo en el borde, en figuras cóncavas salen en varios pedazos, los
 * puntos y textos quedan si están adentro, las capas cuentan lo que les queda; la nube se abomba hacia afuera y pasa por las
 * puntas tocadas; el recorte va en el JSON del esquema, se mueve con el plano, se deshace y no cambia la huella del plano emitido.
 */
class PlanCutTest {
    private fun info() = DxfInfo("AC1027", "UTF-8", 6, null, null, emptyMap(), emptyMap(), 0, 0, 0, null, false, emptyList())

    /** Un plano de prueba: cada línea con su capa (0 = «0», 1 = «VIAS»). */
    private fun drawing(lines: List<Pair<Int, List<P>>>, points: List<P> = emptyList(), texts: List<P> = emptyList()): DxfDrawing {
        val layers = listOf(DxfLayer("0", 0xFFFFFF, false, false), DxfLayer("VIAS", 0xFF0000, false, false))
        val xy = ArrayList<Double>(); val start = ArrayList<Int>()
        for ((_, l) in lines) { start += xy.size / 2; l.forEach { xy += it.x; xy += it.y } }
        start += xy.size / 2
        val polys = Polys(xy.toDoubleArray(), start.toIntArray(), IntArray(lines.size) { lines[it].first }, IntArray(lines.size), lines.size)
        val pts = Pts(points.flatMap { listOf(it.x, it.y) }.toDoubleArray(), IntArray(points.size), IntArray(points.size), points.size)
        val tx = texts.mapIndexed { i, p -> DxfText(p.x, p.y, 1.0, 0.0, "T$i", 1, 0) }
        return DxfDrawing(layers, polys, pts, tx, info(), null)
    }

    private val square = doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0)
    private fun near(a: P, b: P, tol: Double = 1e-9) = assertTrue("esperaba $b y llegó $a", hypot(a.x - b.x, a.y - b.y) <= tol)

    @Test fun unaLineaQueAtraviesa_seCortaEnElBorde() {
        val r = PlanCut.cut(drawing(listOf(0 to listOf(P(-5.0, 5.0), P(15.0, 5.0)))), square)
        assertEquals(1, r.lines.count)
        assertEquals(2, r.lines.size(0))
        near(r.lines.pts(0)[0], P(0.0, 5.0)); near(r.lines.pts(0)[1], P(10.0, 5.0))
    }

    @Test fun lineaAdentro_quedaIgual_yAfuera_seVa() {
        val inside = listOf(P(1.0, 1.0), P(2.0, 3.0), P(4.0, 2.0), P(5.0, 5.0))
        val r = PlanCut.cut(drawing(listOf(0 to inside, 1 to listOf(P(20.0, 20.0), P(30.0, 25.0)))), square)
        assertEquals(1, r.lines.count)
        assertEquals(inside, r.lines.pts(0))
        assertEquals(1, r.layers[0].count)
        assertEquals("a la capa VIAS no le queda nada", 0, r.layers[1].count)
    }

    @Test fun polilineaQueSaleYVuelve_quedaEnDosPedazos() {
        val l = listOf(P(2.0, 2.0), P(12.0, 2.0), P(12.0, 8.0), P(2.0, 8.0))
        val r = PlanCut.cut(drawing(listOf(1 to l)), square)
        assertEquals(2, r.lines.count)
        assertEquals(listOf(P(2.0, 2.0), P(10.0, 2.0)), r.lines.pts(0))
        near(r.lines.pts(1)[0], P(10.0, 8.0)); near(r.lines.pts(1)[1], P(2.0, 8.0))
        assertEquals(2, r.layers[1].count)
    }

    @Test fun figuraConcava_laLineaSaleEnDosPedazos() {
        // Una U: la línea a y = 6 pasa por los dos brazos y por el hueco del medio.
        val u = doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 7.0, 10.0, 7.0, 3.0, 3.0, 3.0, 3.0, 10.0, 0.0, 10.0)
        val r = PlanCut.cut(drawing(listOf(0 to listOf(P(-1.0, 6.0), P(11.0, 6.0)))), u)
        assertEquals(2, r.lines.count)
        near(r.lines.pts(0)[0], P(0.0, 6.0)); near(r.lines.pts(0)[1], P(3.0, 6.0))
        near(r.lines.pts(1)[0], P(7.0, 6.0)); near(r.lines.pts(1)[1], P(10.0, 6.0))
    }

    @Test fun puntosYTextos_quedanSoloLosDeAdentro() {
        val d = drawing(emptyList(), points = listOf(P(5.0, 5.0), P(15.0, 5.0)), texts = listOf(P(1.0, 9.0), P(-1.0, 9.0), P(9.5, 0.5)))
        val r = PlanCut.cut(d, square)
        assertEquals(1, r.points.count)
        near(r.points.at(0), P(5.0, 5.0))
        assertEquals(listOf("T0", "T2"), r.texts.map { it.s })
        assertEquals(2, r.layers[1].count)
    }

    @Test fun nadaAdentro_anyInsideLoDice() {
        val d = drawing(listOf(0 to listOf(P(20.0, 20.0), P(30.0, 30.0))), points = listOf(P(-3.0, -3.0)))
        assertFalse(PlanCut.anyInside(d, square))
        assertTrue(PlanCut.cut(d, square).isEmpty)
        // Una línea que solo cruza (sin vértices adentro) sí cuenta.
        assertTrue(PlanCut.anyInside(drawing(listOf(0 to listOf(P(-5.0, 5.0), P(15.0, 5.0)))), square))
    }

    @Test fun nube_pasaPorLasPuntas_ySeAbombaHaciaAfuera() {
        val tapped = listOf(P(0.0, 0.0), P(100.0, 0.0), P(100.0, 60.0), P(0.0, 60.0))
        for (pts in listOf(tapped, tapped.reversed())) {
            val o = PlanCut.outline(PlanClip(pts, cloud = true))
            val ring = List(o.size / 2) { P(o[2 * it], o[2 * it + 1]) }
            for (p in pts) assertTrue("la nube pasa por $p", ring.any { hypot(it.x - p.x, it.y - p.y) < 1e-9 })
            assertTrue("encierra más que las puntas", abs(PlanCut.area(ring)) > abs(PlanCut.area(pts)))
            // Un punto un poco afuera del lado de abajo, en la punta de un arco, queda adentro de la nube.
            val bumpTop = ring.minByOrNull { it.y }!!
            assertTrue(bumpTop.y < 0)
            val d = drawing(emptyList(), points = listOf(P(bumpTop.x, bumpTop.y / 2)))
            assertEquals(1, PlanCut.cut(d, o).points.count)
        }
        // Sin nube, el borde son las puntas tal cual.
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 100.0, 0.0, 100.0, 60.0, 0.0, 60.0), PlanCut.outline(PlanClip(tapped, false)), 0.0)
    }

    @Test fun recorteGrande_nadaSaleDeLaNube() {
        // 20.000 líneas en una cuadrícula y una nube de 36 arcos: las que cruzan quedan cortadas, ninguna sale de la caja de la nube.
        val lines = (0 until 20_000).map { i -> 0 to listOf(P((i % 200) * 5.0, (i / 200) * 5.0), P((i % 200) * 5.0 + 4.0, (i / 200) * 5.0 + 3.0)) }
        val o = PlanCut.outline(PlanClip(listOf(P(100.0, 100.0), P(600.0, 120.0), P(550.0, 400.0), P(150.0, 380.0)), true))
        val r = PlanCut.cut(drawing(lines), o)
        assertTrue(r.lines.count in 1 until 20_000)
        val xs = o.filterIndexed { i, _ -> i % 2 == 0 }; val ys = o.filterIndexed { i, _ -> i % 2 == 1 }
        for (k in 0 until r.lines.vertices) {
            assertTrue(r.lines.xy[2 * k] in xs.min() - 1e-9..xs.max() + 1e-9)
            assertTrue(r.lines.xy[2 * k + 1] in ys.min() - 1e-9..ys.max() + 1e-9)
        }
    }

    // ---------- en el esquema ----------

    private val base = PlanBase("k3j9x1", "Planta.dxf", How.GUESS, 9377, Fit(P(0.0, 0.0), P(4_880_000.0, 2_067_000.0), 1.0, 0.0),
        listOf(0.0, 0.0, 1000.0, 800.0))
    private val clip = PlanClip(listOf(P(100.0, 100.0), P(300.0, 100.0), P(300.0, 250.0)), true)

    @Test fun json_idaYVuelta_yLoRaroSeDescarta() {
        val back = PlanBaseJson.read(PlanBaseJson.write(base.copy(clip = clip)))!!
        assertEquals(clip, back.clip)
        assertFalse("sin recorte, el JSON queda como antes", PlanBaseJson.write(base).has("clip"))
        fun withClip(json: String) = PlanBaseJson.read(PlanBaseJson.write(base).put("clip", JSONObject(json)))!!.clip
        assertNull(withClip("""{"pts":[1,2,3,4],"cloud":true}"""))
        assertNull(withClip("""{"pts":[1,2,3,4,5],"cloud":true}"""))
        assertNull(withClip("""{"pts":[1,2,3,4,5,"NaN"],"cloud":true}"""))
        assertEquals(PlanClip(listOf(P(1.0, 2.0), P(3.0, 4.0), P(5.0, 7.0)), false), withClip("""{"pts":[1,2,3,4,5,7],"cloud":false}"""))
    }

    private fun ed(s: Sketch) = Ed(s).apply { dp = 1f; view = View2D.local(P(0.0, 0.0), 10.0, 1000, 800) }

    @Test fun enElEditor_seDeshace_yVerTodoMiraElRecorte() {
        val e = ed(Sketch("a", "M", geo = true, epsg = 9377, base = base))
        e.planClip(clip)
        assertEquals(clip, e.sk.base?.clip)
        val b = e.planBox()!!
        assertEquals(4_880_100.0, b.x0, 1e-6); assertEquals(4_880_300.0, b.x1, 1e-6)
        assertEquals(2_067_100.0, b.y0, 1e-6); assertEquals(2_067_250.0, b.y1, 1e-6)
        e.undo()
        assertNull(e.sk.base?.clip)
    }

    @Test fun alReubicarElPlano_elRecorteSeMueveConEl() {
        val e = ed(Sketch("a", "M", geo = true, epsg = 9377, base = base.copy(clip = clip)))
        e.placePlan(How.MANUAL, 9377, Fit(P(0.0, 0.0), P(4_880_050.0, 2_067_020.0), 1.0, 0.0), 9377)
        assertEquals("el recorte está en coordenadas del plano: no cambia", clip, e.sk.base?.clip)
        assertEquals(4_880_150.0, e.planBox()!!.x0, 1e-6)
    }

    @Test fun elRecorte_noCambiaLaHuellaDelPlanoEmitido() {
        val a = El(1, Kind.POINT, listOf(P(4_880_100.0, 2_067_100.0)), "P1")
        val s = Sketch("a", "M", geo = true, epsg = 9377, els = listOf(a), base = base)
        assertEquals(PlanIssue.key(s), PlanIssue.key(s.copy(base = base.copy(clip = clip))))
    }
}
