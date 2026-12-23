package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.PlanIssue
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanBaseJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringWriter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/** Cambiar el diseño de un LandXML y devolverlo a Civil 3D (0.29.0). */
class LandEditTest {
    private val e0 = 4_880_000.0; private val n0 = 2_070_000.0

    private fun xml(units: String = "<Metric linearUnit=\"meter\" diameterUnit=\"millimeter\"/>", curve: String = "<ParaCurve length=\"20\">50 2561</ParaCurve>") = """<?xml version="1.0"?>
<LandXML xmlns="http://www.landxml.org/schema/LandXML-1.2" version="1.2" date="2026-12-22" time="10:00:00">
 <Units>$units</Units>
 <CoordinateSystem epsgCode="9377" desc="Origen &quot;Nacional&quot; &amp; m"/>
 <Project name="Vía de prueba"/><Application name="Autodesk Civil 3D" version="2024"/>
 <CgPoints><CgPoint name="12" code="BM">$n0 $e0 2560.5</CgPoint><CgPoint name="13" code="ARB" desc="Árbol">${n0 + 5} ${e0 + 5}</CgPoint><CgPoints name="Mojones"><CgPoint name="12" pntRef="12"/></CgPoints></CgPoints>
 <Surfaces>
  <Surface name="Terreno"><SourceData><Breaklines/></SourceData><Definition surfType="TIN" elevMax="2562" elevMin="2560" area2DSurf="4000"><Pnts>
   <P id="1">${n0 - 20} $e0 2560.123456789</P><P id="2">${n0 - 20} ${e0 + 100} 2561</P><P id="5">${n0 + 20} ${e0 + 100} 2562</P><P id="9">${n0 + 20} $e0 2560</P></Pnts>
   <Faces><F>1 2 5</F><F>1 5 9</F><F i="1">2 5 9</F></Faces></Definition></Surface>
  <Surface name="Otra"><Definition surfType="TIN"><Pnts><P id="1">$n0 $e0 1</P><P id="2">$n0 ${e0 + 9} 1</P><P id="3">${n0 + 9} $e0 1</P></Pnts><Faces><F>1 2 3</F></Faces></Definition></Surface>
 </Surfaces>
 <Alignments name="Ejes">
  <Alignment name="Vía 1" length="100" staStart="0"><CoordGeom><Line><Start pntRef="12"/><End>$n0 ${e0 + 100}</End></Line></CoordGeom>
   <Profile name="Vía 1"><ProfSurf name="EG"><PntList2D>0 2560 100 2561</PntList2D></ProfSurf>
    <ProfAlign name="Rasante 1"><PVI>0 2560</PVI>$curve<PVI>100 2560.5</PVI></ProfAlign></Profile>
   <CrossSects><CrossSect sta="50"><CrossSectSurf name="EG"><PntList2D>-10 2561 10 2561</PntList2D></CrossSectSurf>
    <DesignCrossSectSurf name="Datum"><PntList2D>-5 2560.5 5 2560.5</PntList2D></DesignCrossSectSurf></CrossSect></CrossSects></Alignment>
  <Alignment name="Vía 2" staStart="0"><CoordGeom><Line><Start>$n0 $e0</Start><End>${n0 + 50} $e0</End></Line></CoordGeom></Alignment>
 </Alignments>
 <PipeNetworks><PipeNetwork name="Pluvial" pipeNetType="storm">
  <Structs><Struct name="PZ-1" elevRim="2562" elevSump="2558"><Center>$n0 $e0</Center><CircStruct diameter="1200"/><Invert elev="2559" flowDir="out" refPipe="T-1"/></Struct>
   <Struct name="PZ-2" elevRim="2561" elevSump="2557"><Center>$n0 ${e0 + 100}</Center><Invert elev="2558" flowDir="in" refPipe="T-1"/></Struct></Structs>
  <Pipes><Pipe name="T-1" refStart="PZ-1" refEnd="PZ-2" slope="1.0" desc="Tubo de 12 pulgadas"><CircPipe diameter="300" thickness="25"/></Pipe></Pipes>
 </PipeNetwork></PipeNetworks>
</LandXML>"""

    private fun read(s: String) = LandXmlReader.read(s.byteInputStream())
    private fun send(s: String, edits: List<LandEdit>, missing: Int = 0): Pair<String, LandData> {
        val w = StringWriter()
        assertEquals(missing, LandXmlEdit.write(s.byteInputStream(), read(s), edits, w).size)
        return w.toString() to read(w.toString())
    }

    @Test fun superficie_unPuntoYUnArea_vuelvenIgualesEnElArchivo() {
        val s = xml(); val d = read(s)
        val t = d.surfaces[0]
        val (at, z) = LandEdits.vertex(t, P(e0 + 98, n0 + 18))!!
        assertEquals(P(e0 + 100, n0 + 20), at); assertEquals(2562.0, z, 0.0)
        val west = listOf(P(e0 - 1, n0 - 30), P(e0 + 1, n0 - 30), P(e0 + 1, n0 + 30), P(e0 - 1, n0 + 30))
        assertEquals(2, LandEdits.count(t, west)); assertEquals(4, LandEdits.count(t, null))
        val edits = listOf(LandEdit.Vertex("Terreno", at, 2562.75, z), LandEdit.Area("Terreno", west, false, -0.3, 2))
        val m = LandEdits.apply(d, edits)
        assertEquals(listOf(2559.823456789, 2561.0, 2562.75, 2559.7), (0..3).map { m.surfaces[0].xyz[3 * it + 2] })
        assertSame(d.surfaces[1], m.surfaces[1]); assertSame(d, m.original); assertEquals(2562.0, t.xyz[8], 0.0); assertEquals(LandEdits.NOTE, m.warnings[0])
        val (x, back) = send(s, edits)
        assertEquals(listOf("Terreno (BuildLog)"), back.surfaces.map { it.name })
        val b = back.surfaces[0]
        for (i in 0..3) { assertEquals(t.xyz[3 * i], b.xyz[3 * i], 0.0); assertEquals(t.xyz[3 * i + 1], b.xyz[3 * i + 1], 0.0); assertEquals(m.surfaces[0].xyz[3 * i + 2], b.xyz[3 * i + 2], 1e-6) }
        assertArrayEquals(t.tri, b.tri)
        assertFalse(x.contains("Breaklines")); assertFalse(x.contains("elevMax")); assertTrue(x.contains("i=\"1\"")); assertFalse(x.contains("CgPoint")); assertFalse(x.contains("Alignment"))
        assertTrue(x.contains("desc=\"Origen &quot;Nacional&quot; &amp; m\"")); assertTrue(x.contains("Vía de prueba"))
        // Dejar en una cota manda sobre lo de antes; y un punto cambiado después manda sobre el área.
        val lvl = LandEdits.add(LandEdits.add(edits, LandEdit.Area("Terreno", null, true, 2560.0, 4)), LandEdit.Vertex("Terreno", at, 2561.5, 2560.0))
        assertEquals(3, lvl.size); assertEquals(2562.0, (lvl.last() as LandEdit.Vertex).was, 0.0)
        assertEquals(listOf(2560.0, 2560.0, 2561.5, 2560.0), LandEdits.apply(d, lvl).surfaces[0].let { q -> (0..3).map { q.xyz[3 * it + 2] } })
    }

    @Test fun rasante_seMueveConSusSeccionesYVuelve() {
        val s = xml(); val d = read(s); val a = d.alignments[0]
        val l = LandEdits.pvis(a.design()!!).toMutableList(); assertEquals(Pvi(50.0, 2561.0, 10.0, 10.0), l[1])
        l[1] = l[1].copy(z = 2562.0); l.add(2, Pvi(80.0, 2561.0))
        assertNull(LandEdits.problem(a, l))
        val e = LandEdit.Grade("Vía 1", "Rasante 1", l)
        val m = LandEdits.apply(d, listOf(e)).alignments[0]
        val up = LandQuery.grade(m.design()!!, 50.0)!! - LandQuery.grade(a.design()!!, 50.0)!!
        assertTrue(up > 0.5)
        val sec = m.sections[0].surfs; val old = a.sections[0].surfs
        assertEquals(old.first { it.design }.z[0] + up, sec.first { it.design }.z[0], 1e-9); assertEquals(2561.0, sec.first { !it.design }.z[0], 0.0)
        val (x, back) = send(s, listOf(e)); val b = back.alignments.single()
        assertEquals("Vía 1 (BuildLog)", b.name); assertEquals(a.pts, b.pts); assertEquals(l, LandEdits.pvis(b.design()!!)); assertEquals("Rasante 1 (BuildLog)", b.design()!!.name)
        assertTrue(b.sections.isEmpty()); assertNull(b.ground()); assertFalse(x.contains("pntRef")); assertFalse(x.contains("Surface"))
        val told = LandEdits.tell(d, e)
        assertEquals("Rasante de «Vía 1»", told.title); assertEquals(listOf("K0+050: 2.561,00 → 2.562,00 m", "K0+080: quiebre nuevo, cota 2.561,00 m"), told.lines)
        // Lo que no se puede.
        assertTrue(LandEdits.problem(a, listOf(Pvi(0.0, 1.0), Pvi(5.0, 1.0, 10.0, 10.0), Pvi(100.0, 1.0)))!!.contains("no cabe"))
        assertNotNull(LandEdits.problem(a, listOf(Pvi(0.0, 1.0), Pvi(130.0, 1.0)))); assertNotNull(LandEdits.problem(a, listOf(Pvi(0.0, 1.0)))); assertNotNull(LandEdits.problem(a, listOf(Pvi(5.0, 1.0), Pvi(5.0, 2.0))))
    }

    @Test fun rasante_curvasCircularesYAsimetricas() {
        // Pendientes +2 % y −1 %: L = R·|sen θ2 − sen θ1|.
        val s = xml(curve = "<CircCurve length=\"20\" radius=\"666.8\">50 2561</CircCurve><UnsymParaCurve lengthIn=\"4\" lengthOut=\"6\">80 2560.6</UnsymParaCurve>")
        val d = read(s); val l = LandEdits.pvis(d.alignments[0].design()!!).toMutableList()
        assertEquals(Pvi(80.0, 2560.6, 4.0, 6.0), l[2])
        // Cambia otra parte: la circular sigue con su radio tal cual.
        val far = l.toMutableList().also { it[3] = it[3].copy(z = 2559.0) }
        val (x1, b1) = send(s, listOf(LandEdit.Grade("Vía 1", "Rasante 1", far)))
        assertTrue(x1, x1.contains("length=\"20\" radius=\"666.8\"")); assertTrue(x1.contains("lengthIn=\"4\" lengthOut=\"6\"")); assertEquals(far, LandEdits.pvis(b1.alignments[0].design()!!))
        // Cambia su cota: el radio se recalcula.
        l[1] = l[1].copy(z = 2562.0)
        val (x2, _) = send(s, listOf(LandEdit.Grade("Vía 1", "Rasante 1", l)))
        val r = Regex("CircCurve length=\"20\" radius=\"([0-9.]+)\"").find(x2)!!.groupValues[1].toDouble()
        val g1 = 2.0 / 50; val g2 = -1.4 / 30
        assertEquals(20 / abs(kotlin.math.sin(kotlin.math.atan(g2)) - kotlin.math.sin(kotlin.math.atan(g1))), r, 0.01)
    }

    @Test fun redesYPuntos() {
        val s = xml(); val d = read(s)
        assertEquals(0.01, d.pipes[0].slope!!, 1e-12)
        var l = LandEdits.add(emptyList(), LandEdit.Struct("Pluvial", "PZ-1", rim = 2562.4))
        l = LandEdits.add(l, LandEdit.Struct("Pluvial", "PZ-1", inv = mapOf("T-1" to 2560.0))); assertEquals(1, l.size)
        l = LandEdits.add(l, LandEdit.Pipe("Pluvial", "T-1", 0.45))
        l = LandEdits.add(l, LandEdit.Point("12", P(e0, n0), z = 2560.8)); l = LandEdits.add(l, LandEdit.Point("13", P(e0 + 5, n0 + 5), z = 2561.0, desc = "Árbol <alto>"))
        val m = LandEdits.apply(d, l)
        assertEquals(2560.0, m.pipes[0].invA!!, 0.0); assertEquals(0.02, m.pipes[0].slope!!, 1e-12); assertEquals(0.45, m.pipes[0].dia!!, 0.0); assertEquals(2558.0, m.structs[0].sump!!, 0.0)
        val (x, b) = send(s, l)
        assertEquals("Pluvial (BuildLog)", b.pipes.single().network); assertEquals(2, b.structs.size)
        assertEquals(2562.4, b.structs[0].rim!!, 1e-9); assertEquals(2560.0, b.structs[0].inverts["T-1"]!!, 1e-9); assertEquals(0.45, b.pipes[0].dia!!, 1e-9); assertEquals(0.02, b.pipes[0].slope!!, 1e-9)
        assertTrue("La pendiente en %, como venía", x.contains("slope=\"2\"")); assertTrue(x.contains("Tubo de 12 pulgadas · BuildLog: diámetro 450 mm")); assertTrue(x.contains("thickness=\"25\"")); assertTrue(x.contains("diameter=\"1200\""))
        assertEquals(listOf("12", "13"), b.points.map { it.name }); assertEquals(listOf(2560.8, 2561.0), b.points.map { it.z }); assertEquals("BM", b.points[0].code); assertEquals("Árbol <alto>", b.points[1].desc)
        assertEquals(1, Regex("name=\"12\"").findAll(x).count())
        assertEquals(listOf("Tapa: 2.562,00 → 2.562,40 m", "Batea de T-1: 2.559,00 → 2.560,00 m"), LandEdits.tell(d, l[0]).lines)
        assertEquals(listOf("Diámetro: 300 → 450 mm"), LandEdits.tell(d, l[1]).lines); assertEquals("Cota: sin cota → 2.561,00 m", LandEdits.tell(d, l[3]).lines[0])
    }

    @Test fun enPies_vuelveEnPies() {
        val s = xml("<Imperial linearUnit=\"foot\" diameterUnit=\"inch\"/>").replace("diameter=\"300\"", "diameter=\"12\""); val d = read(s)
        assertEquals(0.3048, d.unit, 0.0); assertEquals(0.3048, d.pipes[0].dia!!, 1e-12)
        val at = LandEdits.vertex(d.surfaces[0], d.surfaces[0].let { P(it.xyz[0], it.xyz[1]) })!!.first
        val (x, b) = send(s, listOf(LandEdit.Vertex("Terreno", at, 2570 * 0.3048, 0.0), LandEdit.Pipe("Pluvial", "T-1", 18 * 0.0254), LandEdit.Point("12", d.points[0].at, z = 304.8)))
        assertTrue(x, x.contains("> 2570</P>".drop(1))); assertTrue(x.contains("diameter=\"18\"")); assertTrue(x.contains(" 1000</CgPoint>"))
        assertEquals(d.surfaces[0].xyz[3], b.surfaces[0].xyz[3], 0.0)
    }

    @Test fun loQueNoEsta_seDice_yUnArchivoCortadoNoSeDevuelve() {
        val s = xml()
        val (x, _) = send(s, listOf(LandEdit.Pipe("Pluvial", "T-1", 0.4), LandEdit.Pipe("Pluvial", "T-9", 0.4), LandEdit.Grade("Vía 9", "R", listOf(Pvi(0.0, 1.0), Pvi(1.0, 1.0)))), missing = 2)
        assertFalse(x.contains("Alignment"))
        val cut = s.substring(0, s.indexOf("<Pipes>"))
        val e = try { LandXmlEdit.write(cut.byteInputStream(), read(s), listOf(LandEdit.Pipe("Pluvial", "T-1", 0.4)), StringWriter()); null } catch (e: DxfError) { e.message }
        assertEquals(LandXmlEdit.BROKEN, e)
        // Desde un .zip, igual.
        val zip = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("via.xml")); z.write(s.toByteArray()); z.closeEntry() } }.toByteArray()
        val w = StringWriter(); assertTrue(LandXmlEdit.write(zip.inputStream(), read(s), listOf(LandEdit.Pipe("Pluvial", "T-1", 0.4)), w).isEmpty()); assertEquals(0.4, read(w.toString()).pipes[0].dia!!, 1e-9)
    }

    @Test fun seGuardanEnElEsquema() {
        val l = listOf(LandEdit.Vertex("Terreno", P(e0 + 0.123456789, n0), 2560.1, 2560.0), LandEdit.Area("T", listOf(P(0.0, 0.0), P(1.5, 0.0), P(1.0, 1.0)), true, -2.5, 7), LandEdit.Area("T", null, false, 0.1, 9),
            LandEdit.Point("12", P(e0, n0), null, "A", ""), LandEdit.Struct("R", "PZ", 1.0, null, mapOf("T-1" to 2.5)), LandEdit.Pipe("R", "T", 0.3), LandEdit.Grade("V", "R", listOf(Pvi(0.0, 1.0), Pvi(9.5, 2.0, 1.0, 2.0), Pvi(20.0, 3.0))))
        assertEquals(l, LandEdits.read(JSONArray(LandEdits.json(l).toString())))
        val b = PlanBase("abc", "via.xml", How.MANUAL, 0, Fit.ID)
        assertFalse(PlanBaseJson.write(b).has("edits"))
        assertEquals(b.copy(edits = l), PlanBaseJson.read(JSONObject(PlanBaseJson.write(b.copy(edits = l)).toString())))
        // Lo dañado se salta; lo demás queda.
        val bad = JSONArray("""[{"t":"v","s":"T","x":1},{"t":"zz"},5,{"t":"a","s":"T","p":[1,2],"v":1},{"t":"g","s":"V","f":"R","p":[5,1,0,0,2,1,0,0]},{"t":"d","r":"R","s":"T","v":-1},{"t":"d","r":"R","s":"T","v":0.3}]""")
        assertEquals(listOf(LandEdit.Pipe("R", "T", 0.3)), LandEdits.read(bad))
        // Cambian el plano: uno emitido vuelve a borrador.
        val s = Sketch("x", "T", "", base = b)
        assertNotEquals(PlanIssue.key(s), PlanIssue.key(s.copy(base = b.copy(edits = l))))
        assertEquals("abc", LandEdits.key("abc", emptyList())); assertNotEquals(LandEdits.key("abc", l), LandEdits.key("abc", l.drop(1)))
    }

    /** Lo que encontró la revisión de la 0.29.0. */
    @Test fun rasante_deArchivosReales_yPuntasQueSeQuitan() {
        val d = read(xml()); val a = d.alignments[0]; val l = LandEdits.pvis(a.design()!!)
        // Una curva que ya venía montada, o un quiebre pasado del eje, no impiden cambiar la cota de otro; lo nuevo sí se reclama.
        val old = listOf(Pvi(0.0, 2560.0), Pvi(40.0, 2561.0, 15.0, 15.0), Pvi(60.0, 2561.0, 15.0, 15.0), Pvi(103.0, 2560.0))
        assertNotNull(LandEdits.problem(a, old)); assertNull(LandEdits.problem(a, old.map { if (it.sta == 40.0) it.copy(z = 2562.0) else it }, old))
        assertNotNull(LandEdits.problem(a, old.map { if (it.sta == 40.0) it.copy(lenOut = 16.0) else it }, old)); assertNotNull(LandEdits.problem(a, old.map { if (it.sta == 103.0) it.copy(sta = 104.0) else it }, old))
        // La rasante ya no llega a la sección: queda sin diseño, no con el de antes.
        val short = LandEdits.apply(d, listOf(LandEdit.Grade("Vía 1", "Rasante 1", listOf(Pvi(0.0, 2560.0), Pvi(30.0, 2560.5))))).alignments[0]
        assertEquals(listOf(false), short.sections[0].surfs.map { it.design })
        // La circular que solo se corre sigue siendo circular.
        val c = xml(curve = "<CircCurve length=\"20\" radius=\"666.8\">50 2561</CircCurve>")
        assertTrue(send(c, listOf(LandEdit.Grade("Vía 1", "Rasante 1", l.map { if (it.sta == 50.0) it.copy(sta = 52.0) else it }))).first.contains("<CircCurve length=\"20\""))
        // También si además se agrega otro quiebre; uno nuevo no la copia.
        val more = l.map { if (it.sta == 50.0) it.copy(sta = 52.0) else it }.toMutableList().also { it.add(2, Pvi(80.0, 2560.8, 10.0, 10.0)) }
        val x2 = send(c, listOf(LandEdit.Grade("Vía 1", "Rasante 1", more))).first
        assertTrue(x2, Regex("<CircCurve length=\"20\" radius=\"[0-9.]+\">52 2561<").containsMatchIn(x2)); assertTrue(x2, x2.contains("<ParaCurve length=\"20\">80 2560.8<"))
        // Con una ecuación hacia atrás, la abscisa escrita es la más cercana al quiebre.
        val eq = LxAlignment("E", "", 0.0, listOf(P(0.0, 0.0), P(2000.0, 0.0)), listOf(StaEq(1000.0, back = 1000.0, ahead = 900.0)), emptyList(), emptyList())
        assertEquals(950.0, eq.internalOf(950.0)!!, 1e-9); assertEquals(1050.0, eq.internalOf(950.0, 1060.0)!!, 1e-9)
    }

    @Test fun bateaDeLlegada_repetidosYSinNombre() {
        val s = xml(); val d = read(s)
        val down = listOf(LandEdit.Struct("Pluvial", "PZ-2", inv = mapOf("T-1" to 2557.0)))
        for (q in listOf(LandEdits.apply(d, down).pipes[0], send(s, down).second.pipes[0])) { assertEquals(2559.0, q.invA!!, 1e-9); assertEquals(2557.0, q.invB!!, 1e-9); assertEquals(0.02, q.slope!!, 1e-9) }
        // Un tubo horizontal que toma pendiente: de «0» no se sabe si el archivo va en % o en m/m, así que no se escribe.
        val flat = s.replace("slope=\"1.0\"", "slope=\"0\"").replace("elev=\"2559\"", "elev=\"2558\""); val (fx, fb) = send(flat, listOf(LandEdit.Struct("Pluvial", "PZ-2", inv = mapOf("T-1" to 2557.5))))
        assertFalse(fx.contains("slope")); assertEquals(0.005, fb.pipes[0].slope!!, 1e-9)
        fun hit(x: LandData, p: P) = LandQuery.tap(x, p, 1.0, emptyMap()) { true }!!
        val z1 = hit(d, d.structs[0].at); assertTrue(z1.edit is LandTarget.Struct)
        assertFalse(LandEdits.touches(d, z1, down)); assertTrue(LandEdits.touches(d, hit(d, d.structs[1].at), down))
        // Dos pozos con el mismo nombre en la misma red: no se sabe cuál es, no se cambia.
        assertNull(hit(read(s.replace("\"PZ-2\"", "\"PZ-1\"")), d.structs[1].at).edit)
        // Sin nombre en el archivo no habría cómo devolverla.
        val u = read(s.replace("<Surface name=\"Terreno\">", "<Surface>")); assertFalse(LandEdits.oneSurface(u, 0)); assertTrue(LandEdits.oneSurface(u, 1))
    }

    @Test fun enLaLista_elPuntoDiceDondeQuedo() {
        val d = read(xml()); val at = P(e0 + 100, n0 + 20)
        val v = LandEdit.Vertex("Terreno", at, 2563.0, 2562.5); val up = LandEdit.Area("Terreno", null, false, 0.5, 4)
        assertEquals("Cota de un punto: 2.562,00 → 2.563,00 m", LandEdits.tell(d, v, listOf(up, v)).lines[0]); assertEquals("Cota de un punto: 2.562,00 → 2.563,50 m", LandEdits.tell(d, v, listOf(v, up)).lines[0])
    }

    @Test fun numeros() {
        assertEquals(2551.2, LandEdits.number("2551,20")!!, 0.0); assertEquals(2551.2, LandEdits.number("2.551,20")!!, 0.0); assertEquals(2551.2, LandEdits.number("2551.20")!!, 0.0); assertNull(LandEdits.number("x"))
        assertEquals("4880123.456", LandXmlEdit.short(4880123.456)); assertEquals("0", LandXmlEdit.short(-1e-9)); assertEquals("100", LandXmlEdit.short(100.0))
    }

    /** Con los archivos públicos de verdad (si están): se cambia algo de cada clase, se devuelve y se vuelve a leer. */
    @Test fun ejemplosPublicos_idaYVuelta() {
        val dir = File("local/landxml-internet"); assumeTrue(dir.isDirectory)
        val out = File("build/tmp/landxml-devuelto").apply { deleteRecursively(); mkdirs() }
        var n = 0
        for (f in dir.walk().filter { it.extension == "xml" && it.length() < 6_000_000 }.sorted()) {
            val d = try { f.inputStream().use { LandXmlReader.read(it) } } catch (e: DxfError) { continue }
            val edits = ArrayList<LandEdit>()
            d.surfaces.indices.filter { LandEdits.oneSurface(d, it) && !d.surfaces[it].name.startsWith("Superficie ") }.take(2).forEach { i ->
                val s = d.surfaces[i]; val (at, z) = LandEdits.vertex(s, P(s.xyz[0], s.xyz[1]))!!
                edits += LandEdit.Vertex(s.name, at, z + 1.25, z); edits += LandEdit.Area(s.name, null, false, 0.5, s.nPts)
            }
            d.pipes.firstOrNull { it.invA != null && it.invB != null && it.dia != null }?.let { p ->
                edits += LandEdit.Struct(p.network, p.from!!, inv = mapOf(p.name to p.invA!! + 0.1)); edits += LandEdit.Pipe(p.network, p.name, 0.5) }
            d.points.firstOrNull { it.z != null }?.let { edits += LandEdit.Point(it.name, it.at, z = it.z!! + 0.2) }
            d.alignments.indices.firstOrNull { i -> LandEdits.oneAxis(d, i) && (d.alignments[i].design()?.size ?: 0) > 2 && !d.alignments[i].name.startsWith("Eje ") }?.let { i ->
                val a = d.alignments[i]; val l = LandEdits.pvis(a.design()!!).toMutableList(); l[1] = l[1].copy(z = l[1].z + 0.3); edits += LandEdit.Grade(a.name, a.design()!!.name, l) }
            if (edits.isEmpty()) continue
            n++
            val g = File(out, f.name); val miss = g.bufferedWriter().use { w -> f.inputStream().use { LandXmlEdit.write(it, d, edits, w) } }
            assertEquals(f.name + " " + miss, 0, miss.size)
            val m = LandEdits.apply(d, edits); val b = g.inputStream().use { LandXmlReader.read(it) }
            for (s in b.surfaces) {
                val o = m.surfaces.first { it.name + LandXmlEdit.SUFFIX == s.name }
                assertEquals(f.name, o.nPts, s.nPts); assertArrayEquals(f.name, o.tri, s.tri)
                for (k in 0 until s.nPts) { assertEquals(f.name, o.xyz[3 * k], s.xyz[3 * k], 0.0); assertEquals(o.xyz[3 * k + 1], s.xyz[3 * k + 1], 0.0); assertEquals(f.name, o.xyz[3 * k + 2], s.xyz[3 * k + 2], 1e-6) }
            }
            for (a in b.alignments) {
                val o = m.alignments.first { it.name + LandXmlEdit.SUFFIX == a.name }
                assertEquals(f.name, o.pts, a.pts)
                val p = LandEdits.pvis(o.design()!!); val q = LandEdits.pvis(a.design()!!); assertEquals(p.size, q.size)
                for (k in p.indices) { assertEquals(f.name, p[k].sta, q[k].sta, 1e-6); assertEquals(p[k].z, q[k].z, 1e-6); assertEquals(p[k].lenIn, q[k].lenIn, 1e-6) }
            }
            for (p in b.pipes) {
                val o = m.pipes.first { it.name == p.name && it.network + LandXmlEdit.SUFFIX == p.network }
                assertEquals(f.name, o.a, p.a); assertEquals(o.dia ?: 0.0, p.dia ?: 0.0, 1e-6); assertEquals(o.invA ?: 0.0, p.invA ?: 0.0, 1e-6); assertEquals(o.invB ?: 0.0, p.invB ?: 0.0, 1e-6); assertEquals("${f.name} ${p.name}", o.slope ?: 0.0, p.slope ?: 0.0, 1e-5)
            }
            assertEquals(f.name, edits.count { it is LandEdit.Point }, b.points.size)
            for (p in b.points) assertEquals(f.name, m.points.first { it.name == p.name && LandEdits.near(it.at, p.at) }.z!!, p.z!!, 1e-6)
        }
        assertTrue("$n", n >= 8)
    }
}
