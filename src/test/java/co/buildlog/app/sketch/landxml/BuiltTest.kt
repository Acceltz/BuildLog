package co.buildlog.app.sketch.landxml

import co.buildlog.app.TableData
import co.buildlog.app.sketch.*
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanBaseJson
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Lo construido contra el diseño (0.30.0). */
class BuiltTest {
    private val e0 = 4_880_000.0; private val n0 = 2_070_000.0

    /** Un eje de 100 m hacia el este: rasante al 1 % desde 2.560; secciones en 0, 50 y 100 con el bombeo que gira de −2 % a +2 % a la derecha. */
    private val d = LandXmlReader.read("""<?xml version="1.0"?>
<LandXML xmlns="http://www.landxml.org/schema/LandXML-1.2" version="1.2"><Units><Metric linearUnit="meter"/></Units>
 <Surfaces>
  <Surface name="Terreno natural"><Definition surfType="TIN"><Pnts><P id="1">${n0 - 20} $e0 2558</P><P id="2">${n0 - 20} ${e0 + 100} 2558</P><P id="3">${n0 + 20} ${e0 + 100} 2558</P></Pnts><Faces><F>1 2 3</F></Faces></Definition></Surface>
  <Surface name="Diseño terminado"><Definition surfType="TIN"><Pnts><P id="1">${n0 - 10} $e0 2560</P><P id="2">${n0 - 10} ${e0 + 100} 2561</P><P id="3">${n0 + 10} ${e0 + 100} 2561</P><P id="4">${n0 + 10} $e0 2560</P></Pnts><Faces><F>1 2 3</F><F>1 3 4</F></Faces></Definition></Surface>
 </Surfaces>
 <Alignments><Alignment name="Vía 1" length="100" staStart="0"><CoordGeom><Line><Start>$n0 $e0</Start><End>$n0 ${e0 + 100}</End></Line></CoordGeom>
  <Profile><ProfAlign name="Rasante"><PVI>0 2560</PVI><PVI>100 2561</PVI></ProfAlign></Profile>
  <CrossSects>${listOf(0 to -0.02, 50 to 0.0, 100 to 0.02).joinToString("") { (s, p) -> val z = 2560 + s * 0.01
        """<CrossSect sta="$s"><DesignCrossSectSurf name="Top"><PntList2D>-5 $z 0 $z 5 ${z + 5 * p}</PntList2D></DesignCrossSectSurf></CrossSect>""" }}</CrossSects>
 </Alignment></Alignments>
</LandXML>""".byteInputStream())

    private fun opt(what: String) = Built.options(d).first { what in it.label }.target
    private fun at(sta: Double, off: Double) = P(e0 + sta, n0 - off) // a la derecha de un eje hacia el este es el sur
    private fun pts(vararg p: Triple<Double, Double, Double>) = p.mapIndexed { i, (s, o, z) -> El(i + 1L, Kind.POINT, listOf(at(s, o)), "P${i + 1}", lv = z) }
    private fun one(what: String, s: Double, o: Double, z: Double) = Built.compare(d, pts(Triple(s, o, z)), opt(what), { it }).single()

    @Test fun opciones_primeroElDisenoYAlFinalElTerreno() =
        assertEquals(listOf("s:1:Diseño terminado", "a:0:Vía 1:Top", "r:0:0:Vía 1", "s:0:Terreno natural"), Built.options(d).map { it.key })

    @Test fun contraLaSuperficie_abscisaLadoYDiferencia() {
        val r = one("terminado", 40.0, 3.5, 2560.415)
        assertEquals(2560.4, r.design!!, 1e-6); assertEquals(0.015, r.diff!!, 0.0); assertEquals("K0+040 · 3,50 m a la derecha", Built.where(r, false))
        assertEquals("Vía 1 · K0+040 · 3,50 m a la izquierda", Built.where(one("terminado", 40.0, -3.5, 2560.4), true)); assertEquals("1,5 cm por encima", Built.cm(r.diff!!))
        val out = one("terminado", 40.0, 12.0, 2560.0); assertNull(out.diff); assertEquals("La superficie no llega hasta ahí", out.why)
        // Fuera del eje, sin abscisa pero con cota de diseño donde la hay; las coordenadas en vez de la abscisa.
        val far = Built.compare(d, listOf(El(1, Kind.POINT, listOf(P(e0 + 300, n0)), "P1", lv = 1.0)), opt("terminado"), { it }).single()
        assertNull(far.sta); assertEquals("E 4.880.300,00 · N 2.070.000,00", Built.where(far, true))
    }

    @Test fun contraLasSecciones_siguenElPeralteYLaRasante() {
        assertEquals(2560.0 - 0.1, one("Secciones", 0.0, 5.0, 2560.0).design!!, 1e-6)
        // A mitad entre K0+000 (−2 %) y K0+050 (0 %): −1 % sobre la rasante de K0+025.
        assertEquals(2560.25 - 0.05, one("Secciones", 25.0, 5.0, 2560.0).design!!, 1e-6)
        assertEquals(2560.75 + 0.05, one("Secciones", 75.0, 5.0, 2560.0).design!!, 1e-6)
        assertEquals("El diseño no llega hasta ahí", one("Secciones", 25.0, 5.2, 2560.0).why)
        // Tomado 20 cm antes del comienzo sirve; a 2 m, no.
        assertEquals(2560.0, one("Secciones", -0.2, -3.0, 2560.0).design!!, 1e-6); assertNotNull(one("Secciones", -2.0, 0.0, 2560.0).why)
    }

    @Test fun contraLaRasante_soloEnElEje() {
        assertEquals(2560.3, one("Rasante", 30.0, 0.05, 2560.0).design!!, 1e-6)
        assertNotNull(one("Rasante", 30.0, 0.4, 2560.0).why) // con un peralte del 8 % serían 3 cm que no son error de obra
        assertTrue(one("Rasante", 30.0, 3.0, 2560.0).why!!.startsWith("Está a 3,00 m del eje"))
    }

    @Test fun tolerancia_alMilimetroYConSusDosLados() {
        val tol = Built.Tol(0.01, 0.02)
        // 2560,41 − 2560,4 no da 0,01 exacto en la máquina: en el límite cumple.
        val l = Built.compare(d, pts(Triple(40.0, 0.0, 2560.41), Triple(40.0, 1.0, 2560.411), Triple(40.0, 2.0, 2560.38), Triple(40.0, 3.0, 2560.379), Triple(40.0, 30.0, 2560.0), Triple(40.0, 4.0, 2551.0)), opt("terminado"), { it })
        assertEquals(listOf(true, false, true, false, null, false), l.map { r -> r.diff?.let { tol.ok(it) } })
        val s = Built.sum(l, tol); assertEquals(listOf(6, 5, 2, 1), listOf(s.n, s.seen, s.ok, s.far))
        assertTrue(Built.rows(s).contains("Puntos comparados" to "5 de 6")); assertTrue(Built.rows(s).contains("Cumplen" to "2 (40 %)"))
        val t = Built.tables(l, tol, false).single()
        assertEquals(listOf("P2", "K0+040 · 1,00 m a la derecha", "2.560,411", "2.560,400", "+1,1", "No cumple"), t.rows[1]); assertEquals("Sin diseño", t.rows[4][5]); assertEquals("−2,0", t.rows[2][4])
        // Muchos puntos: varias tablas y, si no caben todas, solo lo que no cumple.
        val many = List(90) { l[0] }; assertEquals(listOf(80, 10), Built.tables(many, tol, false).map { it.rows.size })
        val lots = List(Built.TABLES * TableData.MAX_ROWS) { l[0] } + l[1]; assertEquals(listOf("P2"), Built.tables(lots, tol, false).flatMap { it.rows }.map { it[0] })
    }

    @Test fun archivo_lasFormasEnQueLlega() {
        val box = Box(e0, n0 - 10, e0 + 100, n0 + 10); val id = listOf<(P) -> P>({ it })
        fun read(t: String): List<Built.Pt> { val s = Built.survey(t)!!; return s.read(Built.guess(s, box, id).first).first }
        val want = P(e0 + 10.5, n0 - 2)
        for (t in listOf("101,2069998.000,4880010.500,2560.105,BORDE\r\n102,2069999,4880020,2560.2,EJE", // Civil 3D: PNEZD
            "101;2069998,000;4880010,500;2560,105;BORDE\n102;2069999;4880020;2560,2;EJE", "101\t4880010.5\t2069998\t2560.105\tBORDE", "101 2069998,0 4880010,5 2560,105 BORDE",
            "Levantamiento;;;;\nPunto;Este;Norte;Cota de diseño;Cota;Descripción\n101;4.880.010,50;2.069.998,00;2560;2.560,105;BORDE\n", "\"N°\",\"Norte (m)\",\"Este (m)\",\"Elevación\",\"Código\"\n101,\"2,069,998.00\",\"4,880,010.50\",\"2,560.105\",BORDE")) {
            val p = read(t)[0]; assertEquals(t, "101 BORDE", p.name); assertEquals(t, want, p.at); assertEquals(t, 2560.105, p.z, 0.0)
        }
        // Sin número: norte, este, cota. Y lo que falta se dice con su línea.
        read("2069998;4880010,5;2560,105").single().let { assertEquals("", it.name); assertEquals(want, it.at) }
        val s = Built.survey("1,2069998,4880010.5,2560\n2,2069998,4880010.5,\n\n3,2069998,4880010.5,2561")!!
        assertEquals(listOf(2), s.read(s.layouts[0]).second); assertEquals(2, s.read(s.layouts[0]).first.size)
        assertNull(Built.survey("hola\nesto no trae puntos")); assertNull(Built.survey(""))
        assertNull(Built.number("12d")); assertNull(Built.number("NaN")); assertNull(Built.number("1,2,3.4.5"))
        // El plano se ubicó corrido: el archivo viene en las coordenadas del mapa.
        val sv = Built.survey("1,5,10.5,2560")!!; assertEquals(1, Built.guess(sv, box, listOf({ p -> p }, { p -> P(p.x + e0, p.y + n0 - 7) })).second)
    }

    @Test fun guardar_reemplazaPorNombreEnSuGrupoYNoTocaLoDemas() {
        val s0 = Sketch("a", "Vía", geo = true, els = listOf(El(1, Kind.POINT, listOf(P(1.0, 1.0)), "101"), El(2, Kind.LINE, listOf(P(0.0, 0.0), P(1.0, 0.0)))))
        val a = Built.put(s0, listOf(Built.New("101", P(5.0, 5.0), 10.0), Built.New("102", P(6.0, 5.0), 11.0)), "Base")
        val b = Built.put(Built.put(a, listOf(Built.New("101", P(5.0, 5.0), 12.0)), "Base"), listOf(Built.New("101", P(5.0, 5.0), 9.0)), "Subbase")
        assertEquals(listOf("Base" to 11.0, "Base" to 12.0, "Subbase" to 9.0), Built.of(b).map { it.layer to it.lv }); assertEquals(5, b.els.size); assertEquals(5, b.els.map { it.id }.distinct().size)
        assertEquals(listOf("Base", "Subbase"), b.layers.map { it.name })
        // Sin número: se numeran, y volver a abrir el mismo archivo no los repite.
        val u = listOf(Built.New("", P(1.0, 2.0), 3.0, ""), Built.New("", P(1.0, 3.0), 3.0, "")); val c = Built.put(Built.put(s0, u, "X"), u, "X"); assertEquals(listOf("P102", "P103"), Built.of(c).map { it.name })
        assertEquals("Lote 1 base", Built.group(s0, " Lote:1  base ")); assertEquals("Base", Built.group(b, "BASE")); assertEquals("101 · 12,000", Shapes.label(Built.of(b)[1]))
        assertEquals(b.els, SketchJson.read(SketchJson.write(b)).els)
    }

    private fun line(vararg p: Pair<Double, Double>) = LandQuery.Line(DoubleArray(p.size) { p[it].first }, DoubleArray(p.size) { p[it].second })

    /** Un sardinel que se abre de 3,65 a 5,15 m (sobreancho): a mitad de camino está en 4,40, no hay medio sardinel en 3,65 y otro medio en 5,15. */
    @Test fun entreSecciones_cadaQuiebreConElSuyo() {
        fun curb(o: Double) = line(-3.0 to 0.0, 0.0 to 0.0, o to 0.0, o to 0.15, o + 1 to 0.15)
        val m = Built.between(curb(3.65), curb(5.15), 0.5, true, 0.0, 0.0)!!
        assertEquals(0.0, Built.step(m, 4.2, 0.0)!!, 1e-9); assertEquals(0.15, Built.step(m, 4.6, 0.0)!!, 1e-9); assertNull(m.at(-1.0))
        // En la cara del sardinel vale la de arriba o la de abajo, la que se midió.
        assertEquals(0.15, Built.step(m, 4.4, 0.14)!!, 1e-9); assertEquals(0.0, Built.step(m, 4.4, 0.02)!!, 1e-9); assertEquals(0.15, Built.step(m, 4.405, 0.16)!!, 1e-9)
        // Un quiebre de más en línea recta no cambia nada; a la izquierda, igual.
        val x = Built.between(line(-6.0 to -0.12, -3.0 to -0.06, 0.0 to 0.0), line(-6.0 to 0.12, 0.0 to 0.0), 0.5, false, 0.0, 0.0)!!; assertEquals(0.0, x.at(-4.5)!!, 1e-9)
        // Una trae cuneta y la otra no: hasta donde coinciden hay cota, más allá no se inventa.
        val y = Built.between(line(0.0 to 0.0, 3.65 to -0.07, 4.65 to -0.3), line(0.0 to 0.0, 3.65 to -0.07), 0.5, true, 0.0, 0.0)!!
        assertEquals(-0.07, y.at(3.65)!!, 1e-9); assertNull(y.at(4.0))
    }

    /** Segunda revisión: parejas falsas, líneas cortadas, puntos repetidos, curvas suaves y escalones en el eje. */
    @Test fun entreSecciones_noInventaNiPierde() {
        fun z(a: LandQuery.Line, b: LandQuery.Line, off: Double, built: Double = 0.0) = Built.between(a, b, 0.5, off >= 0, 0.0, 0.0)?.let { Built.step(it, off, built) }
        // La misma cantidad de quiebres, pero no los mismos: una con cuneta, la otra con un punto de más en la calzada.
        val a = line(0.0 to 0.0, 3.65 to -0.073, 4.65 to -0.373); val b = line(0.0 to 0.0, 1.80 to -0.036, 3.65 to -0.073)
        assertEquals(-0.07, z(a, b, 3.5)!!, 1e-3); assertNull(z(a, b, 4.2))
        // Una sección contra ella misma da lo mismo que ella, también con el separador a un lado, al otro o en el eje.
        for (l in listOf(line(-7.0 to -0.12, -1.0 to 0.0, 1.0 to Double.NaN, 3.0 to 0.0, 9.0 to -0.12), line(-9.0 to -0.12, -3.0 to 0.0, -1.0 to Double.NaN, 1.0 to 0.0, 7.0 to -0.12),
            line(-6.0 to -0.1, -1.0 to 0.0, 0.0 to Double.NaN, 1.0 to 0.0, 6.0 to -0.1), line(0.0 to 0.0, 3.65 to -0.07, 4.15 to Double.NaN, 4.65 to -0.05, 6.0 to -0.07)))
            for (o in listOf(-8.5, -5.0, -2.0, -0.9, 0.5, 2.0, 3.6, 3.9, 5.0, 8.5)) assertEquals("$o", l.at(o) ?: 99.0, z(l, l, o, l.at(o) ?: 0.0) ?: 99.0, 1e-6)
        // El borde repetido (carril y berma pegados) sigue siendo un quiebre.
        val c = line(0.0 to 0.0, 3.65 to -0.073, 3.65 to -0.073, 5.0 to -0.2); val e = line(0.0 to 0.0, 2.0 to -0.04, 3.65 to -0.073, 3.65 to -0.073, 5.0 to -0.2)
        assertEquals(-0.073, z(c, e, 3.65)!!, 1e-6); assertEquals(-0.06, z(c, e, 3.0)!!, 1e-3)
        // Bombeo en curva con 16 y con 17 puntos: sin cota o la de la curva, nunca la de la cuerda.
        fun arc(n: Int) = line(*Array(n) { val o = 3.65 * it / (n - 1); o to -0.073 * (o / 3.65) * (o / 3.65) })
        z(arc(16), arc(17), 1.825)?.let { assertEquals(-0.01825, it, 0.003) }; assertEquals(-0.01825, z(arc(17), arc(17), 1.825)!!, 0.002)
        // Con el peralte la berma queda en línea con la calzada en una de las dos: el borde sigue ahí.
        assertEquals((-0.073 - 0.146) / 2, z(line(0.0 to 0.0, 3.65 to -0.073, 5.0 to -0.127), line(0.0 to 0.0, 3.65 to -0.146, 5.0 to -0.2), 3.65)!!, 1e-6)
        // Escalón justo en el eje: a la izquierda la calzada, a la derecha el andén.
        val f = line(-3.0 to 0.0, 0.0 to 0.0, 0.0 to 0.15, 3.0 to 0.15)
        assertEquals(0.0, z(f, f, -1.5)!!, 1e-9); assertEquals(0.0, z(f, f, -0.02)!!, 1e-9); assertEquals(0.15, z(f, f, 0.5)!!, 1e-9)
    }

    @Test fun entreSecciones_noMezclaPiezasDistintas() {
        fun z(a: LandQuery.Line, b: LandQuery.Line, off: Double) = Built.between(a, b, 0.5, true, 0.0, 0.0)?.at(off)
        // De corte con cuneta a terraplén: hasta la berma, que es igual, hay cota; de ahí en adelante no.
        val cut = line(0.0 to 0.0, 3.65 to -0.073, 5.15 to -0.133, 5.65 to -0.333, 6.15 to -0.133, 9.15 to 2.867); val fill = line(0.0 to 0.0, 3.65 to -0.073, 5.15 to -0.133, 9.65 to -3.133)
        assertEquals(-0.127, z(cut, fill, 5.0)!!, 1e-6); assertNull(z(cut, fill, 5.4)); assertNull(z(cut, fill, 8.0))
        // Donde empieza un separador con bordillo sobre el eje: ni calzada ni isla.
        val road = line(0.0 to 0.0, 9.0 to -0.18); val isle = line(0.0 to 0.15, 1.0 to 0.15, 1.0 to -0.02, 9.0 to -0.18)
        assertNull(z(road, isle, 0.0)); assertNull(z(road, isle, 0.3)); assertNull(z(isle, road, 0.3))
        // El bordillo de una sola sección no quita la calzada.
        assertEquals(-0.06, z(line(0.0 to 0.0, 3.65 to -0.073, 3.65 to 0.077, 5.0 to 0.05), line(0.0 to 0.0, 9.0 to -0.18), 3.0)!!, 1e-6)
    }

    @Test fun opciones_siElPlanoCambiaDeVersion() {
        val l = Built.options(d); assertEquals("s:1:Diseño terminado", Built.find(l, "s:4:Diseño terminado")!!.key); assertEquals("a:0:Vía 1:Top", Built.find(l, "a:2:Vía 1:Top")!!.key)
        assertEquals("r:0:0:Vía 1", Built.find(l, "r:3:1:Vía 1")!!.key); assertNull(Built.find(l, "s:1:Subrasante"))
    }

    @Test fun abscisaRepetida_conUnaEcuacionHaciaAtras() {
        val a = LxAlignment("Vía 1", "", 0.0, listOf(P(e0, n0), P(e0 + 1000, n0)), listOf(StaEq(500.0, 400.0, 500.0)), emptyList(), emptyList())
        assertEquals(listOf(450.0, 550.0), a.internalsOf(450.0)); assertEquals(450.0, a.internalOf(450.0)!!, 0.0); assertEquals(550.0, a.internalOf(450.0, 560.0)!!, 0.0); assertEquals(1, a.internalsOf(100.0).size)
        assertTrue(a.internalsOf(5000.0).isEmpty())
        // La del final, redondeada como se muestra.
        assertEquals(1000.0, a.internalsOf(900.004).single(), 1e-9)
    }

    @Test fun rasantes_cadaPerfilDeDisenoAparte() {
        val g = d.alignments[0].profiles.first { it.design }; val v = d.alignments[0]
        val a = LxAlignment(v.name, "", 0.0, v.pts, v.eqs, listOf(g, LxProfile("Borde", true, g.sta, g.z, g.lenIn, g.lenOut)), v.sections)
        val o = Built.options(LandData(null, null, "", listOf(a), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())).filter { it.key.startsWith("r:") }
        assertEquals(listOf("r:0:0:Vía 1", "r:0:1:Vía 1"), o.map { it.key }); assertEquals("Rasante «Borde» de «Vía 1» (solo en el eje)", o[1].label)
    }

    @Test fun archivo_encabezadosQueConfunden() {
        fun first(t: String) = Built.survey(t)!!.let { s -> assertEquals(1, s.layouts.size); s.read(s.layouts[0]).first[0] }
        val want = P(e0 + 10.5, n0 - 2)
        // «N» es el número cuando hay «Norte»; «P» también; la rasante de proyecto no es la cota medida, la subrasante sí.
        for (t in listOf("N;Norte;Este;Cota\n101;2069998;4880010,5;2560,105", "P,N,E,Z,D\n101,2069998,4880010.5,2560.105,", "Item;Punto;Norte;Este;Rasante;Cota subrasante\n1;101;2069998;4880010,5;2561;2560,105",
            "Punto   Norte (m)   Este (m)   Cota (m)\n101     2069998     4880010.5  2560.105")) first(t).let { assertEquals(t, "101", it.name); assertEquals(t, want, it.at); assertEquals(t, 2560.105, it.z, 0.0) }
        // Solo trae la de diseño: no se toma por la medida.
        assertThrows(IllegalArgumentException::class.java) { Built.survey("Punto;Norte;Este;Cota de diseño\n101;2069998;4880010,5;2560") }
        assertThrows(IllegalArgumentException::class.java) { Built.survey("Point,Northing,Easting,Design Elevation\n101,2069998,4880010.5,2560") }
        // Encabezado en dos filas, un título con «norte» y «este», «Height», y la de diseño (también en inglés) al lado de la medida.
        fun near(t: String) = Built.survey(t)!!.let { s -> val b = Box(e0, n0 - 10, e0 + 100, n0 + 10); s.read(Built.guess(s, b, listOf { p: P -> p }).first).first[0] }
        for (t in listOf("PUNTO;COORDENADAS;;COTA;DESCRIPCIÓN\n;NORTE;ESTE;;\n101;2069998;4880010,5;2560,105;", "COORDENADAS NORTE Y ESTE ORIGEN NACIONAL\nPunto Norte Este Cota\n101 2069998 4880010.5 2560.105",
            "Point ID,Easting,Northing,Ortho. Height,Code\n101,4880010.5,2069998,2560.105,", "Point,Northing,Easting,Design Elevation,Elevation\n101,2069998,4880010.5,2561,2560.105",
            "Punto;Norte diseño;Este diseño;Cota diseño;Norte;Este;Cota\n101;2069990;4880000;2561;2069998;4880010,5;2560,105", "Punto;Norte proyecto;Este proyecto;Cota\n101;2069998;4880010,5;2560,105",
            "Punto;X;Y;Z\n101;2069998;4880010,5;2560,105", "Punto;X;Y;Z\n101;4880010,5;2069998;2560,105", // aquí X es el norte en muchos planos
            "Punto;Norte;Este;Cota proyectada;Cota ejecutada\n101;2069998;4880010,5;2561;2560,105", "Punto;Norte;Este;Cota Proy.;Cota Obra\n101;2069998;4880010,5;2561;2560,105",
            "Punto;Norte;Este;Cota terreno natural;Cota construida\n101;2069998;4880010,5;2561;2560,105", "Punto;Norte;Este;Cota;Altura\n101;2069998;4880010,5;2560,105;1,8", "N;X;Y;Z\n101;4880010,5;2069998;2560,105", "N. Pto;X;Y;Z\n101;4880010,5;2069998;2560,105",
            "101      2069998.000 4880010.500  2560.105", "101   2,069,998.000   4,880,010.500   2,560.105")) near(t).let { assertEquals(t, "101", it.name); assertEquals(t, want, it.at); assertEquals(t, 2560.105, it.z, 0.0) }
        for (t in listOf("PUNTO;COORDENADAS;;COTAS;\n;NORTE;ESTE;DISEÑO;OBRA\n101;2069998;4880010,5;2560;2560,105", "Point;Northing;Easting;Design;As-built\n101;2069998;4880010,5;2560;2560,105")) assertThrows(t, IllegalArgumentException::class.java) { Built.survey(t) }
        near(" 101  2069998.000  4880010.500  2560.105 BORDE DER").let { assertEquals("101 BORDE DER", it.name); assertEquals(want, it.at); assertEquals(2560.105, it.z, 0.0) }
        // Un «sin dato» no es una cota.
        assertEquals(listOf(2), Built.survey("1,2069998,4880010.5,2560\n2,2069998,4880010.5,-99999")!!.let { it.read(it.layouts[0]).second })
        assertEquals("Punto;1", co.buildlog.app.Csv.decode("Punto;1".toByteArray(Charsets.UTF_16))); assertEquals("Diseño", co.buildlog.app.Csv.decode("Diseño".toByteArray()))
        assertEquals("Levantamien tramo 2", Built.propose("Levantamiento topográfico tramo 2.csv"))
    }

    @Test fun guardar_elArchivoCorregidoReemplazaPorNumero() {
        val s = Sketch("a", "Vía", geo = true); fun n(name: String, num: String?, z: Double) = Built.New(name, P(z, 1.0), z, num)
        val a = Built.put(s, listOf(n("BM 1 BORDE", "BM 1", 1.0), n("BM 2 EJE", "BM 2", 2.0), n("7", null, 3.0)), "Base")
        // Cambió la descripción del 1; el 2 y el escrito a mano quedan.
        val b = Built.put(a, listOf(n("BM 1 BORDE DER", "BM 1", 5.0)), "Base"); assertEquals(listOf("BM 2 EJE", "7", "BM 1 BORDE DER"), Built.of(b).map { it.name })
        // Un grupo que se llama como una capa de la app usa esa capa: en el DXF no puede haber dos «ZAPATA».
        val k = Layers.KNOWN.first().name; assertEquals(k, Built.group(s, k.lowercase())); assertTrue(Built.put(s, listOf(n("1", null, 1.0)), k).layers.isEmpty())
        // Sin número, por el sitio, aunque al reubicar el plano cambie el último decimal.
        val u = Built.put(s, listOf(Built.New("", P(e0 + 1.1, n0), 1.0, "")), "Base"); assertEquals(1, Built.of(Built.put(u, listOf(Built.New("", P(e0 + 1.1 + 1e-9, n0 - 1e-9), 2.0, "")), "Base")).size)
        // Dos grupos numerados desde 1: el que cambia de número lleva el suyo en la descripción.
        val two = Built.put(Built.put(s, listOf(n("1 BORDE", "1", 1.0)), "Base"), listOf(n("1 EJE", "1", 2.0)), "Subbase"); assertEquals(listOf("BORDE", "1 EJE"), LandXml.content(two).second.map { it.desc })
        // El siguiente punto no hereda la cota medida del anterior.
        assertNull(Ed(b.copy(els = Built.of(b).takeLast(1))).defaults(Kind.POINT).lv)
    }

    @Test fun base_guardaContraQueSeComparaSinCambiarLoEmitido() {
        val b = PlanBase("0123456789abcdef.xml", "v.xml", How.MANUAL, 9377, Fit.ID); val c = b.copy(built = mapOf("Base" to "a:0:Top", "" to "r:0"))
        PlanBaseJson.read(PlanBaseJson.write(c))?.let { assertEquals(c.built, it.built) }
        assertFalse(PlanBaseJson.write(b).has("built"))
        val s = Sketch("a", "Vía", base = b); assertEquals(PlanIssue.key(s), PlanIssue.key(s.copy(base = c)))
    }

    @Test fun devolver_enLasCoordenadasDelPlanoRecibido() {
        // El plano llegó en coordenadas locales y se ubicó corrido en el mapa.
        val b = PlanBase("0123456789abcdef.xml", "v.xml", How.POINTS, 0, Fit(P(0.0, 0.0), P(e0, n0), 1.0, 0.0))
        val els = listOf(El(1, Kind.POINT, listOf(P(e0 + 10, n0 + 20)), "101 BORDE, der", lv = 2560.105), El(2, Kind.POINT, listOf(P(e0 + 11, n0 + 20)), "P7", lv = 2561.0))
        val (xml, text) = Built.files(Sketch("a", "Vía", geo = true, els = els + El(3, Kind.POINT, listOf(P(0.0, 0.0)), "P9")), b, els, "BuildLog")
        assertEquals("101,20,10,2560.105,BORDE  der\r\n7,20,11,2561,P7\r\n", text); assertFalse(xml.contains("CoordinateSystem"))
        val back = LandXmlReader.read(xml.byteInputStream()).points
        assertEquals(listOf("101", "7"), back.map { it.name }); assertEquals(P(10.0, 20.0), back[0].at); assertEquals(2560.105, back[0].z!!, 0.0)
        // Queda una muestra para validarla con el esquema oficial de LandXML.
        File("build/tmp/esquema-muestra").apply { mkdirs() }.resolve("puntos-medidos.xml").writeText(xml)
        assertTrue(Built.files(Sketch("a", "Vía", geo = true), b.copy(epsg = 9377, fit = Fit.ID), els, "x").first.contains("epsgCode=\"9377\""))
    }

    /** En los ejemplos públicos, a mitad de camino y donde las dos secciones vecinas dan la misma cota, la armada da esa o ninguna. */
    @Test fun ejemplosPublicos_entreSeccionesNoSaleOtraCota() {
        val dir = File("local/landxml-internet"); assumeTrue(dir.isDirectory)
        var n = 0; var none = 0; var bad = 0; var all = 0; var blank = 0
        for (f in dir.walk().filter { it.extension == "xml" && it.length() < 12_000_000 }) {
            val x = runCatching { f.inputStream().use { LandXmlReader.read(it) } }.getOrNull() ?: continue
            for (a in x.alignments) for (name in LandObjects.names(a, true)) {
                val l = a.sections.mapNotNull { s -> LandQuery.fromFile(a, s, design = name).design?.let { s.sta to it } }
                for ((p, q) in l.zipWithNext()) { if (q.first - p.first > 60) continue
                    fun g(s: Double) = a.design()?.let { LandQuery.grade(it, s) }
                    val g1 = g(p.first); val g2 = g(q.first); val on = g1 != null && g2 != null
                    val ga = if (on) g1!! else 0.0; val gb = if (on) g2!! else 0.0
                    for (o in (p.second.off.toList() + q.second.off.toList()).map { it * 0.99 }) { val za = p.second.at(o) ?: continue; val zb = q.second.at(o) ?: continue
                        val z = Built.between(p.second, q.second, 0.5, o >= 0, ga, gb)?.at(o); all++; if (z == null) blank++
                        if (kotlin.math.abs((za - ga) - (zb - gb)) > 0.01) continue
                        n++; if (z == null) none++ else if (kotlin.math.abs(z - (za - ga)) > 0.03) bad++ } }
            }
        }
        println("entre secciones: $all puntos, $blank sin cota; donde las dos dan igual $n: $none sin cota, $bad con otra"); assertTrue(n > 0); assertTrue("$bad de $n", bad * 1000 <= n) // los que quedan: cunetas corridas que se cruzan justo ahí
    }

    private fun inside(s: LxSurface, k: Int, p: P): Boolean {
        val q = (0..2).map { P(s.xyz[3 * s.tri[3 * k + it]], s.xyz[3 * s.tri[3 * k + it] + 1]) }
        val c = (0..2).map { i -> val a = q[i]; val b = q[(i + 1) % 3]; (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x) }
        return c.all { it >= 0 } || c.all { it <= 0 }
    }

    /** En los ejemplos públicos de Civil 3D, un punto puesto en un vértice de una sección o de una superficie da diferencia cero. */
    @Test fun ejemplosPublicos_unPuntoDelDisenoDaCero() {
        val dir = File("local/landxml-internet"); assumeTrue(dir.isDirectory)
        var secs = 0; var tins = 0; var bad = 0; var folded = 0
        for (f in dir.walk().filter { it.extension == "xml" && it.length() < 12_000_000 }) {
            val x = runCatching { f.inputStream().use { LandXmlReader.read(it) } }.getOrNull() ?: continue
            for (o in Built.options(x)) when (val t = o.target) {
                is Built.Target.Surface -> { val s = x.surfaces[t.i]
                    val els = (0 until s.nTri step maxOf(1, s.nTri / 20)).map { k -> val c = { q: Int -> (0..2).sumOf { s.xyz[3 * s.tri[3 * k + it] + q] } / 3 }; El(k + 1L, Kind.POINT, listOf(P(c(0), c(1))), "", lv = c(2)) }
                    for (r in Built.compare(x, els, t, { it })) { tins++
                        // Un ejemplo trae triángulos montados unos sobre otros (no es una superficie de verdad): ahí hay varias cotas y vale cualquiera de ellas.
                        if (r.diff != 0.0 && (0 until s.nTri).count { k -> inside(s, k, r.at) } > 1) { folded++; continue }
                        if (r.diff != 0.0) { bad++; println("${f.name} ${o.label} ${r.el.id} ${r.z} ${r.design}") } } }
                is Built.Target.Axis -> { val a = x.alignments[t.i]; val line = t.line ?: continue
                    for (s in a.sections.take(40)) { val l = LandQuery.fromFile(a, s, design = line).design ?: continue; val (c, dir2) = LandQuery.along(a, s.sta) ?: continue
                        val m = l.off.size / 2; val z = l.at(l.off[m] + 0.013) ?: continue; val p = c + P(dir2.y, -dir2.x) * (l.off[m] + 0.013)
                        // En una curva cerrada la perpendicular puede caer más cerca de otro tramo del eje: esos no sirven de prueba.
                        if (LandQuery.station(a, p)!!.let { kotlin.math.abs(it.internal - s.sta) > 1e-3 }) continue
                        secs++; val r = Built.compare(x, listOf(El(1, Kind.POINT, listOf(p), "", lv = z)), t, { it }).single(); if (r.diff?.let { kotlin.math.abs(it) < 0.002 } != true) { bad++; println("${f.name} ${o.label} ${s.sta} ${r.diff} ${r.why}") } } }
            }
        }
        println("lo construido: $tins puntos de superficie, $secs de sección, $folded con triángulos montados, $bad distintos"); assertTrue(tins > 0 && secs > 0); assertEquals(0, bad)
    }
}
