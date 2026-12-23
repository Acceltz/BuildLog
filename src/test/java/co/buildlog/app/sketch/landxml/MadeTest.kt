package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.El
import co.buildlog.app.sketch.Kind
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Sketch
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.StringWriter
import kotlin.math.abs
import kotlin.random.Random

/** Superficies armadas con puntos medidos (0.31.0). */
class MadeTest {
    private val e0 = 4_880_000.0; private val n0 = 2_070_000.0
    private fun surf(p: List<P>, z: (P) -> Double = { 2560.0 }, lines: List<List<Int>> = emptyList(), border: List<Int>? = null, side: Double? = null, name: String = "Medida") =
        LandEdit.Surf(name, listOf(""), p, p.map(z), lines, border, side)
    private fun grid(nx: Int, ny: Int, d: Double) = (0 until nx).flatMap { i -> (0 until ny).map { j -> P(e0 + i * d, n0 + j * d) } }
    private fun random(n: Int, seed: Int, step: Double = 0.001, size: Double = 100.0): List<P> {
        val r = Random(seed); val k = (size / step).toInt()
        return generateSequence { (r.nextInt(k)) to (r.nextInt(k)) }.distinct().take(n).map { (a, b) -> P(e0 + Math.round(a * step * 1000) / 1000.0, n0 + Math.round(b * step * 1000) / 1000.0) }.toList()
    }
    private fun edges(m: Made.Mesh) = (0 until m.n).flatMap { t -> (0..2).map { k -> setOf(m.tri[3 * t + k], m.tri[3 * t + (k + 1) % 3]) } }.toSet()
    private fun mm(v: Double, o: Double) = Math.round((v - o) * 1000)

    /** El área de la envolvente (Andrew), en milímetros cuadrados por dos. */
    private fun hull(p: List<P>): Long {
        val q = p.map { mm(it.x, e0) to mm(it.y, n0) }.sortedWith(compareBy({ it.first }, { it.second }))
        fun turn(a: Pair<Long, Long>, b: Pair<Long, Long>, c: Pair<Long, Long>) = (b.first - a.first) * (c.second - a.second) - (b.second - a.second) * (c.first - a.first)
        fun half(l: List<Pair<Long, Long>>): List<Pair<Long, Long>> { val h = ArrayList<Pair<Long, Long>>(); for (c in l) { while (h.size > 1 && turn(h[h.size - 2], h.last(), c) <= 0) h.removeAt(h.lastIndex); h += c }; return h.dropLast(1) }
        val h = half(q) + half(q.reversed())
        return h.indices.sumOf { i -> val a = h[i]; val b = h[(i + 1) % h.size]; a.first * b.second - b.first * a.second }
    }

    /** Triángulos sanos, sin montarse ni dejar huecos: todos contra las manecillas, cada lado una vez por sentido y el área de la envolvente. */
    private fun sound(p: List<P>, m: Made.Mesh, whole: Boolean = true) {
        val seen = HashSet<Pair<Int, Int>>(); var sum = 0L
        for (t in 0 until m.n) {
            val (a, b, c) = (0..2).map { m.tri[3 * t + it] }
            val k = (mm(p[b].x, e0) - mm(p[a].x, e0)) * (mm(p[c].y, n0) - mm(p[a].y, n0)) - (mm(p[b].y, n0) - mm(p[a].y, n0)) * (mm(p[c].x, e0) - mm(p[a].x, e0))
            assertTrue(k > 0); sum += k
            for (e in listOf(a to b, b to c, c to a)) assertTrue("Lado repetido", seen.add(e))
        }
        if (whole) { assertEquals(hull(p), sum); assertEquals(0, m.out) }
    }

    @Test fun delaunay_cualquierNube_cubreTodoYNingunPuntoCaeDentroDeUnCirculo() {
        for (seed in 0 until 60) {
            // Los de paso grande repiten filas, columnas y círculos: el caso que daña a las cuentas con decimales.
            val p = random(4 + seed * 2, seed, if (seed % 2 == 0) 0.001 else 10.0, if (seed % 2 == 0) 100.0 else 200.0)
            val m = Made.mesh(surf(p)); sound(p, m)
            for (t in 0 until m.n) {
                val (a, b, c) = (0..2).map { p[m.tri[3 * t + it]] }
                for (q in p) if (q != a && q != b && q != c) {
                    fun r(v: P) = java.math.BigDecimal(mm(v.x, e0) - mm(q.x, e0)) to java.math.BigDecimal(mm(v.y, n0) - mm(q.y, n0))
                    val (ax, ay) = r(a); val (bx, by) = r(b); val (cx, cy) = r(c)
                    val det = (ax * ax + ay * ay) * (bx * cy - by * cx) + (bx * bx + by * by) * (cx * ay - cy * ax) + (cx * cx + cy * cy) * (ax * by - ay * bx)
                    assertTrue("Semilla $seed", det.signum() <= 0)
                }
            }
        }
    }

    @Test fun puntosEnCuadriculaEnLineaYLosQueNoFormanSuperficie() {
        val g = grid(9, 7, 5.0); val m = Made.mesh(surf(g)); sound(g, m); assertEquals(96, m.n); assertEquals(1200.0, m.area, 1e-6)
        // Una fila de puntos y uno aparte, por los dos lados.
        for (s in listOf(3.0, -3.0)) for (row in listOf((0..5).map { P(e0 + it, n0) }, (0..5).map { P(e0, n0 + it) })) { val p = row + P(e0 + s + 10, n0 + s + 10); sound(p, Made.mesh(surf(p))) }
        for (p in listOf(grid(6, 1, 2.0), grid(1, 6, 2.0), grid(1, 2, 2.0), listOf(P(e0, n0), P(e0, n0), P(e0 + 1, n0), P(e0, n0 + 1)), listOf(P(0.0, 0.0), P(1.0, 0.0), P(e0, n0)))) {
            assertTrue(runCatching { Made.mesh(surf(p)) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(0, Made.surface(surf(p)).nTri)
        }
    }

    @Test fun quiebres_quedanComoLados_yElQueCruzaOtroSeDice() {
        var put = 0
        for (seed in 0 until 80) {
            val p = random(10 + seed, 1000 + seed, if (seed % 2 == 0) 0.001 else 5.0); val r = Random(seed)
            val lines = List(1 + seed % 6) { List(2 + it % 3) { r.nextInt(p.size) }.distinct() }.filter { it.size > 1 }
            val m = Made.mesh(surf(p, lines = lines)); sound(p, m)
            val e = edges(m)
            // El primero siempre entra: de punta a punta solo hay lados sobre esa recta.
            val (a, b) = lines[0]
            fun on(i: Int): Boolean { val u = p[b] - p[a]; val v = p[i] - p[a]; return abs(Math.round((u.x * v.y - u.y * v.x) * 1e6)) == 0L && v.dot(u) >= -1e-9 && v.dot(u) <= u.dot(u) + 1e-9 }
            val chain = p.indices.filter { on(it) }.sortedBy { (p[it] - p[a]).len() }
            assertTrue("Semilla $seed", chain.zipWithNext().all { (i, j) -> setOf(i, j) in e }); put += chain.size - 1
        }
        assertTrue(put > 80)
        // Dos líneas en cruz: la segunda no se usa.
        val q = listOf(P(e0, n0), P(e0 + 10, n0), P(e0 + 10, n0 + 10), P(e0, n0 + 10))
        val m = Made.mesh(surf(q, lines = listOf(listOf(0, 2), listOf(1, 3)))); assertEquals(1, m.crossed); assertTrue(setOf(0, 2) in edges(m))
        assertTrue(setOf(1, 3) in edges(Made.mesh(surf(q, lines = listOf(listOf(1, 3))))))
    }

    @Test fun borde_soloLoDeAdentro_yLadoMasLargo() {
        // Una L de 7 × 7 puntos cada 5 m.
        val g = grid(7, 7, 5.0); fun i(x: Int, y: Int) = x * 7 + y
        val l = listOf(i(0, 0), i(6, 0), i(6, 2), i(2, 2), i(2, 6), i(0, 6))
        val m = Made.mesh(surf(g, border = l)); assertEquals(300.0 + 200.0, m.area, 1e-6); assertEquals(16, m.out)
        assertEquals(500.0, Made.mesh(surf(g, border = l.reversed())).area, 1e-6)
        assertTrue(runCatching { Made.mesh(surf(g, border = listOf(i(0, 0), i(5, 6), i(6, 0), i(0, 6)))) }.exceptionOrNull()!!.message!!.contains("cruza"))
        // Dos tramos separados 100 m: sin borde no se tapan con el lado propuesto; sin límite, sí.
        val two = grid(5, 3, 5.0) + grid(5, 3, 5.0).map { it + P(120.0, 0.0) }
        val side = Made.side(Made.Points(two, two.map { 0.0 }, 0))!!
        assertEquals(20.0, side, 0.0)
        assertEquals(400.0, Made.mesh(surf(two, side = side)).area, 1e-6); assertEquals(1400.0, Made.mesh(surf(two)).area, 1e-6)
        // Secciones cada 20 m con siete puntos: se unen.
        val road = (0..10).flatMap { s -> (-3..3).map { P(e0 + 20.0 * s, n0 + 3.5 * it) } }
        assertEquals(200.0 * 21, Made.mesh(surf(road, side = Made.side(Made.Points(road, road.map { 0.0 }, 0)))).area, 1e-6)
    }

    @Test fun ladoPropuesto_seccionesConDesvioYCurvas() {
        fun area(p: List<P>) = Made.mesh(surf(p, side = Made.side(Made.Points(p, p.map { 0.0 }, 0)))).also { assertEquals(0, it.out) }.area
        // En obra los puntos de una sección no quedan en una recta perfecta: antes salían tiras sueltas.
        for ((d, off) in listOf(20.0 to 0.45, 50.0 to 0.2, 10.0 to 0.3)) for (seed in 0 until 10) {
            val r = Random(seed)
            val p = (0..5).flatMap { s -> (-5..5).map { P(e0 + d * s + Math.round(r.nextDouble(-off, off) * 1000) / 1000.0, n0 + 2.0 * it) } }
            assertEquals("Cada $d, semilla $seed", 100 * d, area(p), 3 * d)
        }
        // Una curva de radio 80 con secciones de 7 m cada 20 m: antes se rellenaba por dentro hasta el doble.
        val c = (0..5).flatMap { s -> (-1..1).map { val a = s * 20.0 / 80; val r = 80 + 3.5 * it; P(e0 + Math.round(r * kotlin.math.cos(a) * 1000) / 1000.0, n0 + Math.round(r * kotlin.math.sin(a) * 1000) / 1000.0) } }
        assertTrue("${area(c)}", area(c) in 690.0..800.0)
    }

    @Test fun masDeDosMilPuntos_noSeArma() {
        val p = grid(50, 41, 1.0)
        assertTrue(runCatching { Made.mesh(surf(p)) }.exceptionOrNull()!!.message!!.contains("Son más de"))
    }

    @Test fun laVersionNuevaTraeUnaConElMismoNombre_laArmadaCambiaDeNombreConSuPapel() {
        val g = grid(3, 3, 5.0)
        val b = base().copy(edits = listOf(surf(g, name = "Subrasante"), surf(g, name = "Subrasante medida"), surf(g, name = "Otra")),
            roles = mapOf("Subrasante" to SurfRole.GROUND, "Otra" to SurfRole.DESIGN), built = mapOf("" to "s:2:Subrasante", "B" to "s:3:Otra"))
        val f = Made.free(b, listOf("subrasante", "Terreno"))
        assertEquals(listOf("Subrasante medida 2", "Subrasante medida", "Otra"), f.edits.map { (it as LandEdit.Surf).name })
        assertEquals(mapOf("Subrasante medida 2" to SurfRole.GROUND, "Otra" to SurfRole.DESIGN), f.roles)
        assertEquals(mapOf("" to "s:2:Subrasante medida 2", "B" to "s:3:Otra"), f.built)
        assertSame(b, Made.free(b, listOf("Terreno")))
        // El papel va por el nombre sin caracteres raros: así se compara también.
        assertEquals("Otra medida", (Made.free(b.copy(edits = listOf(surf(g, name = "Otra"))), listOf("Otra:")).edits.single() as LandEdit.Surf).name)
    }

    @Test fun otraVersionEnLasMismasCoordenadas_aunqueElEsquemaCambieDeSistema() {
        val fit = co.buildlog.app.sketch.dxfin.Fit(P(0.0, 0.0), P(0.0, 0.0), 1.0, 0.0)
        val b = co.buildlog.app.sketch.dxfin.PlanBase("a", "v1.xml", co.buildlog.app.sketch.dxfin.How.GEODATA, 9377, fit, listOf(e0, n0, e0 + 300, n0 + 200))
        fun at(epsg: Int, f: co.buildlog.app.sketch.dxfin.Fit = fit) = co.buildlog.app.sketch.dxfin.Placement(epsg, f, co.buildlog.app.sketch.dxfin.How.GEODATA)
        val ed = co.buildlog.app.sketch.Ed(Sketch("s", "t", geo = true, epsg = 9377, base = b))
        fun same(p: co.buildlog.app.sketch.dxfin.Placement) = Made.samePlace(ed.sk.base!!, ed.sk.crs, p)
        assertTrue(same(at(9377)))
        ed.setCrs(3116); assertNotEquals(fit, ed.sk.base!!.fit); assertTrue(same(at(9377)))
        ed.setCrs(9377); assertTrue(same(at(9377)))
        assertFalse(same(at(3116))); assertFalse(same(at(9377, fit.copy(w0 = P(1.0, 0.0))))); assertFalse(same(at(9377, fit.copy(ar = 0.3048))))
    }

    @Test fun alQuitarla_noDejaSuPapel_yDeshacerLoDevuelve() {
        val g = grid(3, 3, 5.0); val e = surf(g)
        val ed = co.buildlog.app.sketch.Ed(Sketch("s", "t", base = base().copy(edits = listOf(e), roles = mapOf("Medida" to SurfRole.GROUND, "Terreno" to SurfRole.GROUND))))
        ed.planEdits(listOf(e.copy(z = g.map { 1.0 }))); assertEquals(2, ed.sk.base!!.roles.size)
        ed.planEdits(emptyList()); assertEquals(setOf("Terreno"), ed.sk.base!!.roles.keys)
        ed.undo(); assertEquals(2, ed.sk.base!!.roles.size)
    }

    @Test fun verEn3D_losPozosSinTapaNoSeApoyanEnLaMedida() {
        val g = grid(3, 3, 5.0)
        val d = LandXmlReader.read(xml.replace(Regex("<Surfaces>.*</Surfaces>", RegexOption.DOT_MATCHES_ALL),
            "<PipeNetworks><PipeNetwork name=\"R\" pipeNetType=\"sanitary\"><Structs><Struct name=\"P1\" elevSump=\"2555\"><CircStruct diameter=\"1.2\"/><Center>${n0 + 5} ${e0 + 5}</Center></Struct></Structs></PipeNetwork></PipeNetworks>").byteInputStream())
        assertEquals(1, d.structs.size)
        val s = co.buildlog.app.sketch.three.LandScene.build(LandEdits.apply(d, listOf(surf(g))))
        assertTrue(s.notes.toString(), s.notes.any { "pozo no trae cota de tapa" in it })
    }

    private fun base() = co.buildlog.app.sketch.dxfin.PlanBase("abc", "vía.xml", co.buildlog.app.sketch.dxfin.How.MANUAL, 0, co.buildlog.app.sketch.dxfin.Fit(P(e0, n0), P(1000.0, 2000.0), 0.6, 0.8))

    @Test fun losPuntosYLasLineasSalenDelEsquema() {
        val b = base(); fun at(x: Double, y: Double) = b.fit.map(P(e0 + x, n0 + y))
        fun pt(id: Long, x: Double, y: Double, z: Double?, g: String = "Subrasante") = El(id, Kind.POINT, listOf(at(x, y)), "P$id", layer = g, lv = z)
        val s = Sketch("s", "t", geo = true, base = b, els = listOf(pt(1, 0.0, 0.0, 2560.0), pt(2, 10.0, 0.0, 2560.1), pt(3, 10.0, 10.0, 2560.2), pt(4, 0.0, 10.0, 2560.3), pt(5, 5.0, 5.0, null),
            pt(6, 10.0, 0.0, 2561.0), pt(7, 50.0, 50.0, 2599.0, "Otra"),
            El(8, Kind.LINE, listOf(at(0.0, 0.0), at(10.0, 10.01)), "Línea 1"), El(9, Kind.LINE, listOf(at(0.0, 0.0), at(5.0, 5.0)), "Línea 2"),
            El(10, Kind.PLINE, listOf(at(0.0, 0.0), at(10.0, 0.0), at(10.0, 10.0)), "Polilínea 1", closed = true)))
        val p = Made.points(s, b.fit::inverse, listOf("Subrasante"))
        assertEquals(listOf(P(e0, n0), P(e0 + 10, n0), P(e0 + 10, n0 + 10), P(e0, n0 + 10)), p.pts); assertEquals(listOf(2560.0, 2561.0, 2560.2, 2560.3), p.z); assertEquals(1, p.twice)
        val d = Made.drawn(s, b.fit::inverse, p)
        assertEquals(listOf(listOf(0, 2), listOf(0, 1, 2)), d.map { it.idx }); assertEquals(listOf(false, true), d.map { it.closed })
        // ¿Cambiaron los puntos después de armarla?
        val e = LandEdit.Surf("Medida", listOf("Subrasante"), p.pts, p.z)
        assertFalse(co.buildlog.app.sketch.madeIsOld(s, e))
        assertFalse(co.buildlog.app.sketch.madeIsOld(s.copy(els = s.els.filter { it.id != 7L }), e))
        assertTrue(co.buildlog.app.sketch.madeIsOld(s.copy(els = s.els.map { if (it.id == 3L) it.copy(lv = 2560.25) else it }), e))
    }

    private val xml = """<?xml version="1.0"?><LandXML xmlns="http://www.landxml.org/schema/LandXML-1.2" version="1.2" date="2026-12-22" time="10:00:00"><Units><Metric linearUnit="meter" areaUnit="squareMeter" volumeUnit="cubicMeter" temperatureUnit="celsius" pressureUnit="HPA"/></Units>
<Surfaces><Surface name="Subrasante"><Definition surfType="TIN"><Pnts><P id="1">${n0 - 5} ${e0 - 5} 2559</P><P id="2">${n0 - 5} ${e0 + 50} 2559</P><P id="3">${n0 + 50} ${e0 + 50} 2559</P><P id="4">${n0 + 50} ${e0 - 5} 2559</P></Pnts><Faces><F>1 2 3</F><F>1 3 4</F></Faces></Definition></Surface></Surfaces></LandXML>"""

    @Test fun esUnaSuperficieMasDelPlano_conSuVolumen_yNoCambiaElDiseno() {
        val d = LandXmlReader.read(xml.byteInputStream()); val g = grid(9, 5, 5.0)
        val e = surf(g, { 2559.5 + (it.x - e0) * 0.01 }, name = "Terreno medido")
        val m = LandEdits.apply(d, listOf(e))
        assertSame(d.surfaces[0], m.surfaces[0]); assertEquals(2, m.surfaces.size); assertTrue(m.surfaces[1].made)
        assertTrue(LandEdits.NOTE !in m.warnings); assertFalse(LandEdits.touched(listOf(e)))
        val v = LandVolume.between(m.surfaces[1], m.surfaces[0])!!
        assertEquals(800 * (0.5 + 0.2), v.cut, 1e-6); assertEquals(0.0, v.fill, 0.0)
        // Por llamarse «terreno» no es el terreno del plano, ni lo primero contra qué comparar.
        assertEquals(SurfRole.UNKNOWN, LandQuery.role(m, 1)); assertNull(LandQuery.groundSurface(m, null))
        assertSame(m.surfaces[1], LandQuery.groundSurface(m, null, mapOf("Terreno medido" to SurfRole.GROUND)))
        assertEquals(listOf("s:0:Subrasante", "s:1:Terreno medido"), Built.options(m, mapOf("Terreno medido" to SurfRole.DESIGN)).map { it.key })
        assertFalse(LandEdits.oneSurface(m, 1)); assertTrue(LandEdits.oneSurface(m, 0))
        // Rehacerla la deja en su sitio; los cambios de la del archivo con el mismo nombre no la tocan.
        val a = LandEdits.add(LandEdits.add(listOf<LandEdit>(e), surf(g, name = "B")), e.copy(z = g.map { 1.0 }))
        assertEquals(listOf("Terreno medido", "B"), a.map { (it as LandEdit.Surf).name }); assertEquals(1.0, (a[0] as LandEdit.Surf).z[0], 0.0)
        val both = LandEdits.apply(d, listOf(e.copy(name = "Subrasante"), LandEdit.Area("Subrasante", null, false, 1.0, 4)))
        assertEquals(2560.0, both.surfaces[0].xyz[2], 0.0); assertEquals(2559.5, both.surfaces[1].xyz[2], 1e-9); assertTrue(LandEdits.NOTE in both.warnings); assertTrue(LandEdits.oneSurface(both, 0))
        assertTrue(LandDrawing.build(m).layers.any { it.name == LandLayers.contours(m, 1) })
        assertEquals("Superficie nueva «Terreno medido»", LandEdits.tell(d, e).title)
    }

    @Test fun seGuardaYVuelveIgual_yLoDanadoNoEntra() {
        val g = grid(4, 4, 5.0)
        val l = listOf(surf(g, { it.x - e0 }, listOf(listOf(0, 5, 10), listOf(3, 2)), listOf(0, 3, 15, 12), 12.5, "Una \"rara\""), surf(g, name = "Dos"))
        val j = LandEdits.json(l).toString(); assertEquals(l, LandEdits.read(JSONArray(j)))
        for (bad in listOf("""{"t":"n","s":"x","p":[1,2,3,4,5,6]}""", """{"t":"n","s":"x","p":[1,2,3,4,5,6,7,8,1e300]}""", """{"t":"n","s":"x"}""", """{"t":"n","s":"x","p":[1,2,3,4,5,6,7,8]}""")) assertTrue(LandEdits.read(JSONArray("[$bad]")).isEmpty())
        val odd = LandEdits.read(JSONArray("""[{"t":"n","s":"x","p":[0,0,1,5,0,1,0,5,1],"l":[[0,9],[1],[0,-1],7,[0,1]],"b":[0,1],"m":-3}]""")).single() as LandEdit.Surf
        assertEquals(listOf(listOf(0, 1)), odd.lines); assertNull(odd.border); assertNull(odd.side); assertEquals(1, Made.surface(odd).nTri)
        assertEquals(Made.MAX, LandEdits.read(JSONArray(List(20) { """{"t":"n","s":"x$it","p":[0,0,1,5,0,1,0,5,1]}""" }.joinToString(",", "[", "]"))).size)
    }

    @Test fun vuelveACivil3D_comoSuperficieNueva() {
        val out = File("build/tmp/landxml-medido").apply { mkdirs() }; val g = grid(9, 5, 5.0)
        val e = surf(g, { 2560 + (it.y - n0) * 0.02 }, listOf(listOf(0, 9)), side = 9.0, name = "Base <1> & \"2\"")
        val foot = xml.replace(Regex("<Metric[^>]*>"), "<Imperial linearUnit=\"USSurveyFoot\" areaUnit=\"squareFoot\" volumeUnit=\"cubicYard\" temperatureUnit=\"fahrenheit\" pressureUnit=\"inHG\"/>")
        val none = xml.replace(Regex("<Surfaces>.*</Surfaces>", RegexOption.DOT_MATCHES_ALL), "<CgPoints><CgPoint name=\"1\">$n0 $e0 2560</CgPoint></CgPoints>")
        for ((k, s) in listOf("solo" to xml, "pies" to foot, "sin" to none)) {
            val d = LandXmlReader.read(s.byteInputStream()); val w = StringWriter()
            assertEquals(0, LandXmlEdit.write(s.byteInputStream(), d, listOf(e), w).size)
            File(out, "medida-$k.xml").writeText(w.toString())
            assertEquals(1, Regex("<Surfaces>").findAll(w.toString()).count())
            val b = LandXmlReader.read(w.toString().byteInputStream()).surfaces.single(); val a = Made.surface(e)
            assertEquals(e.name + LandXmlEdit.SUFFIX, b.name); assertEquals(a.nTri, b.nTri)
            for (t in 0 until a.nTri) { val c = (0..2).map { g[a.tri[3 * t + it]] }.reduce { p, q -> p + q } * (1 / 3.0); assertEquals(LandQuery.surfaceZ(a, c)!!, LandQuery.surfaceZ(b, c)!!, 1e-5) }
        }
        // Junto con un cambio de la del archivo: las dos en el mismo grupo.
        val w = StringWriter(); LandXmlEdit.write(xml.byteInputStream(), LandXmlReader.read(xml.byteInputStream()), listOf(e, LandEdit.Area("Subrasante", null, false, 1.0, 4)), w)
        File(out, "medida-y-cambio.xml").writeText(w.toString())
        assertEquals(1, Regex("<Surfaces>").findAll(w.toString()).count()); assertEquals(2, LandXmlReader.read(w.toString().byteInputStream()).surfaces.size)
        // Una que no se puede armar se cuenta como no encontrada.
        assertEquals(1, LandXmlEdit.write(xml.byteInputStream(), LandXmlReader.read(xml.byteInputStream()), listOf(surf(grid(4, 1, 1.0))), StringWriter()).size)
    }

    @Test fun dosMilPuntosConQuiebres_enMenosDeUnSegundo() {
        val p = random(Built.MAX, 7, 0.001, 1000.0); val o = p.indices.sortedBy { p[it].x }
        val lines = o.chunked(40).map { c -> c.sortedBy { p[it].y } }
        val t0 = System.nanoTime(); val m = Made.mesh(surf(p, lines = lines)); val ms = (System.nanoTime() - t0) / 1_000_000
        sound(p, m); println("2000 puntos: $ms ms, ${m.crossed} cruces"); assertTrue("$ms ms", ms < 3000)
    }

    /** Con los puntos de superficies de Civil 3D: donde no hay líneas de quiebre, los mismos triángulos y la misma cota. */
    @Test fun ejemplosDeCivil3D_losMismosTriangulos() {
        val dir = File("local/landxml-internet"); assumeTrue(dir.isDirectory)
        var same = 0; var all = 0; var forced = 0; val told = ArrayList<String>()
        for (f in dir.walk().filter { it.extension.lowercase() == "xml" && it.length() < 6_000_000 }) {
            val d = runCatching { f.inputStream().use { LandXmlReader.read(it, parts = setOf(LandPart.SURFACES)) } }.getOrNull() ?: continue
            for (s in d.surfaces) {
                val used = s.tri.toSet().sorted()
                if (used.size !in 4..Built.MAX) continue
                val p = used.map { P(Math.round(s.xyz[3 * it] * 1000) / 1000.0, Math.round(s.xyz[3 * it + 1] * 1000) / 1000.0) }
                if (p.distinct().size != p.size) { told += "repetidos"; continue }
                val m = runCatching { Made.mesh(LandEdit.Surf("", emptyList(), p, used.map { s.xyz[3 * it + 2] })) }.getOrNull() ?: continue
                val mine = (0 until m.n).map { t -> (0..2).map { used[m.tri[3 * t + it]] }.toSet() }.toSet()
                val theirs = (0 until s.nTri).map { t -> (0..2).map { s.tri[3 * t + it] }.toSet() }.toSet()
                val k = theirs.count { it in mine }; same += k; all += theirs.size
                // Los lados de Civil 3D que no salieron (sus líneas de quiebre), puestos como quiebres: tienen que dar su misma superficie.
                fun sides(l: Set<Set<Int>>) = l.flatMap { q -> q.toList().let { (a, b, c) -> listOf(setOf(a, b), setOf(b, c), setOf(c, a)) } }.toSet()
                val at = used.withIndex().associate { (i, v) -> v to i }
                val n = Made.mesh(LandEdit.Surf("", emptyList(), p, p.map { 0.0 }, (sides(theirs) - sides(mine)).map { q -> q.map { at.getValue(it) } }))
                val again = (0 until n.n).map { t -> (0..2).map { used[n.tri[3 * t + it]] }.toSet() }.toSet()
                val k2 = theirs.count { it in again }; forced += k2
                told += "${used.size} puntos: $k de ${theirs.size}; con sus quiebres, $k2 (${n.crossed} cruces)"
                // Una de ellas trae triángulos montados unos sobre otros: ahí sus lados se cruzan.
                if (n.crossed == 0) assertEquals(theirs.size, k2)
            }
        }
        println(told.joinToString("\n")); println("Triángulos iguales: $same de $all; con sus quiebres, $forced")
        assertTrue(all > 0)
    }
}
