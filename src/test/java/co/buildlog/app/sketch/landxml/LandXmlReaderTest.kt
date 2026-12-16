package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.CsDef
import co.buildlog.app.sketch.El
import co.buildlog.app.sketch.Kind
import co.buildlog.app.sketch.LandXml
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Proj
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.pow

/**
 * El lector de LandXML (0.25.0, tarea 1): cada elemento con XML escrito aquí (puntos «Norte Este», unidades, rectas, curvas,
 * espirales, ecuaciones, perfiles, secciones, superficies, tuberías, sistemas), el .zip, lo armado a propósito (DOCTYPE, bombas,
 * textos larguísimos, bytes al azar), archivos cortados, topes y partes. Coordenadas de ejemplo en Bogotá (Origen Nacional) o
 * locales (0, 0); nombres inventados.
 */
class LandXmlReaderTest {
    init { LandXmlReader.newParser = { org.kxml2.io.KXmlParser() } }

    private val metric = """<Units><Metric linearUnit="meter" areaUnit="squareMeter" volumeUnit="cubicMeter" diameterUnit="millimeter" angularUnit="decimal degrees" directionUnit="decimal degrees"/></Units>"""

    private fun lx(body: String, units: String = metric, cs: String = "") =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<LandXML xmlns=\"http://www.landxml.org/schema/LandXML-1.2\" version=\"1.2\">\n" +
            "$units\n$cs\n<Application name=\"Civil 3D\" version=\"2026\"/>\n$body\n</LandXML>\n"

    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8)
    private fun read(s: String, limits: DxfLimits = DxfLimits(), parts: Set<LandPart> = LandPart.ALL) =
        LandXmlReader.read(ByteArrayInputStream(bytes(s)), limits, parts)
    private fun error(block: () -> Unit): String {
        try { block() } catch (e: DxfError) { return e.message ?: "" }
        fail("Se esperaba un DxfError"); return ""
    }

    private fun zip(vararg entries: Pair<String, ByteArray>, stored: Boolean = false): ByteArray {
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            for ((name, data) in entries) {
                val e = ZipEntry(name)
                if (stored) { e.method = ZipEntry.STORED; e.size = data.size.toLong(); e.crc = java.util.zip.CRC32().apply { update(data) }.value }
                z.putNextEntry(e); z.write(data); z.closeEntry()
            }
        }
        return bo.toByteArray()
    }

    private fun align(name: String, geom: String, extra: String = "", sta: String = "0") =
        "<Alignments><Alignment name=\"$name\" staStart=\"$sta\"><CoordGeom>$geom</CoordGeom>$extra</Alignment></Alignments>"

    /** Un punto «Norte Este» del archivo. */
    private fun ne(x: Double, y: Double) = "$y $x"

    // ---------- reconocer ----------

    @Test fun looks_reconoceElComienzo() {
        assertTrue(LandXmlReader.looks(bytes(lx(""))))
        assertTrue(LandXmlReader.looks(bytes("﻿  <!-- hecho a mano --><?xml version=\"1.0\"?>\n<!-- otro -->\n<lx:LandXML xmlns:lx=\"x\">")))
        assertTrue(LandXmlReader.looks("<?xml version=\"1.0\" encoding=\"UTF-16\"?><LandXML>".toByteArray(Charsets.UTF_16)))
        assertTrue(LandXmlReader.looks(zip("via.xml" to bytes(lx("")))))
        assertTrue(LandXmlReader.looks(zip("via.XML" to bytes(lx("")), stored = true)))
        assertFalse(LandXmlReader.looks(bytes("0\nSECTION\n2\nHEADER\n")))
        assertFalse(LandXmlReader.looks(bytes("<?xml version=\"1.0\"?><kml>")))
        assertFalse(LandXmlReader.looks(bytes("<?xml version=\"1.0\"?><!DOCTYPE LandXML [<!ENTITY a \"b\">]><LandXML>")))
        assertFalse(LandXmlReader.looks(ByteArray(0)))
        assertFalse(LandXmlReader.looks(zip("notas.txt" to bytes(lx("")))))
        // Antes del .xml, carpetas o archivos pequeños que caben enteros en la cabeza (comprimidos con «descriptor» o guardados).
        assertTrue(LandXmlReader.looks(zip("leame.txt" to bytes("hola"), "via.xml" to bytes(lx("")))))
        assertTrue(LandXmlReader.looks(zip("planos/" to ByteArray(0), "planos/via.xml" to bytes(lx("")))))
        assertTrue(LandXmlReader.looks(zip("leame.txt" to bytes("hola"), "otro.xml" to bytes("<kml/>"), "via.xml" to bytes(lx("")), stored = true)))
        // Un archivo grande primero no cabe en la cabeza: no se ve (read sí lo encuentra).
        assertFalse(LandXmlReader.looks(zip("foto.jpg" to ByteArray(10_000).also { Random(1).nextBytes(it) }, "via.xml" to bytes(lx(""))), 4096))
        // Solo los primeros n bytes cuentan.
        assertFalse(LandXmlReader.looks(bytes(lx("")), 10))
        // Nunca lanza.
        val rnd = Random(7)
        repeat(2000) {
            val b = ByteArray(rnd.nextInt(80)).also { a -> rnd.nextBytes(a) }
            if (rnd.nextBoolean() && b.size >= 4) { b[0] = 'P'.code.toByte(); b[1] = 'K'.code.toByte(); b[2] = 3; b[3] = 4 }
            LandXmlReader.looks(b, rnd.nextInt(b.size + 5))
        }
    }

    @Test fun sniffYRead_deDxfReader() {
        val ok = bytes(lx("<CgPoints><CgPoint name=\"1\">2070400 4880300</CgPoint></CgPoints>"))
        assertNull(DxfReader.sniff(ok))
        assertNull(DxfReader.sniff(zip("via.xml" to ok)))
        assertEquals(LandXmlReader.ZIP_HEAD, DxfReader.sniff(zip("foto.jpg" to ByteArray(100))))
        assertEquals(LandXmlReader.NOT_LAND, DxfReader.sniff(bytes("<?xml version=\"1.0\"?><kml></kml>")))
        assertEquals(LandXmlReader.DOCTYPE, DxfReader.sniff(bytes("<?xml version=\"1.0\"?><!DOCTYPE LandXML><LandXML/>")))
        // Lo de DXF sigue igual.
        assertNull(DxfReader.sniff(bytes("0\nSECTION\n")))
        assertEquals(LandXmlReader.NOT_LAND, DxfReader.sniff(bytes("%PDF-1.7\n")))
        // DxfReader.read lo pasa al lector de LandXML y arma el dibujo con los datos.
        val d = DxfReader.read(ByteArrayInputStream(zip("via.xml" to bytes(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 100</End></Line>"))))))
        assertNotNull(d.land)
        assertEquals(1, d.land!!.alignments.size)
        assertTrue(d.lines.count >= 1)
        assertEquals(LandXmlReader.NOT_LAND, error { DxfReader.read(ByteArrayInputStream(bytes("<html><body/></html>"))) })
        assertEquals(LandXmlReader.ZIP_NO_LAND, error { DxfReader.read(ByteArrayInputStream(zip("a.txt" to bytes("x")))) })
    }

    // ---------- puntos y unidades ----------

    @Test fun puntos_norteEste_yPntRef() {
        val d = read(lx("""<CgPoints name="Puntos">
            <CgPoint name="PZ-1" code="POZO" desc="Pozo de prueba">2070400.25 4880300.5 2575.125</CgPoint>
            <CgPoint name="2">2070410 4880310</CgPoint>
            <CgPoint name="3" pntRef="PZ-1"/>
            <CgPoints name="Grupo"><CgPoint pntRef="PZ-1"/><CgPoint name="PZ-1" pntRef="PZ-1"/></CgPoints>
            <CgPoint name="4" pntRef="no-existe"/>
        </CgPoints>"""))
        assertEquals(listOf("PZ-1", "2", "3"), d.points.map { it.name })
        val p = d.points[0]
        assertEquals(4880300.5, p.at.x, 1e-9); assertEquals(2070400.25, p.at.y, 1e-9); assertEquals(2575.125, p.z!!, 1e-9)
        assertEquals("POZO", p.code); assertEquals("Pozo de prueba", p.desc)
        assertNull(d.points[1].z)
        assertEquals(p.at, d.points[2].at)
        assertTrue(d.warnings.any { it.contains("no traen sus coordenadas") })
        assertEquals("Civil 3D 2026", d.app)
    }

    @Test fun unidades_todoAMetros() {
        val mm = """<Units><Metric linearUnit="millimeter" diameterUnit="centimeter"/></Units>"""
        val d = read(lx("""<CgPoints><CgPoint name="1">2070400000 4880300000 2575000</CgPoint></CgPoints>
            <PipeNetworks><PipeNetwork name="Red"><Structs><Struct name="A"><Center>2070400000 4880300000</Center></Struct>
            <Struct name="B"><Center>2070400000 4880310000</Center></Struct></Structs>
            <Pipes><Pipe name="T" refStart="A" refEnd="B"><CircPipe diameter="30"/></Pipe></Pipes></PipeNetwork></PipeNetworks>""", units = mm))
        assertEquals(4880300.0, d.points[0].at.x, 1e-9)
        assertEquals(2575.0, d.points[0].z!!, 1e-9)
        assertEquals(0.30, d.pipes[0].dia!!, 1e-12)
        // Pies topográficos: a metros, y el sistema no se usa (se ubica a mano).
        val ft = """<Units><Imperial linearUnit="USSurveyFoot" diameterUnit="inch"/></Units>"""
        val f = read(lx("<CgPoints><CgPoint name=\"1\">3937 1200</CgPoint></CgPoints>", units = ft,
            cs = "<CoordinateSystem epsgCode=\"9377\"/>"))
        assertEquals(1200.0 * 1200 / 3937, f.points[0].at.x, 1e-9)
        assertEquals(1200.0, f.points[0].at.y, 1e-9)
        assertNull(f.epsg)
        assertTrue(f.warnings.any { it.contains("en pies") })
        // Decímetros; una unidad que no se conoce se toma como metros, con aviso.
        val dm = read(lx("<CgPoints><CgPoint name=\"1\">20704000 48803000 25750</CgPoint></CgPoints>", units = "<Units><Metric linearUnit=\"decimeter\"/></Units>"))
        assertEquals(4880300.0, dm.points[0].at.x, 1e-6)
        assertTrue(dm.warnings.isEmpty())
        val odd = read(lx("<CgPoints><CgPoint name=\"1\">2070400 4880300</CgPoint></CgPoints>", units = "<Units><Metric linearUnit=\"rod\" diameterUnit=\"hand\"/></Units>"))
        assertEquals(4880300.0, odd.points[0].at.x, 0.0)
        assertTrue(odd.warnings.toString(), odd.warnings.any { it.contains("«rod»") && it.contains("metros") })
        assertTrue(odd.warnings.any { it.contains("«hand»") && it.contains("milímetros") })
    }

    // ---------- ejes ----------

    /** Revisa que los vértices de la curva estén en el círculo, a lo sumo cada metro y con error de cuerda de 2 cm. */
    private fun checkArc(pts: List<P>, from: Int, cx: Double, cy: Double, r: Double) {
        for (i in from until pts.size) assertEquals("radio del vértice $i", r, hypot(pts[i].x - cx, pts[i].y - cy), 1e-6)
        for (i in from + 1 until pts.size) {
            val c = hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
            assertTrue("tramo $i de $c m", c <= 1.0 + 1e-9 && c > 1e-9)
            val sag = r - kotlin.math.sqrt(r * r - c * c / 4)
            assertTrue("cuerda $i", sag <= 0.02 + 1e-12)
        }
    }

    @Test fun rectaYCurva_conCentro_sinCentro_yHaciaLaDerecha() {
        val geom = "<Line><Start>${ne(0.0, 0.0)}</Start><End>${ne(100.0, 0.0)}</End></Line>" +
            "<Curve rot=\"ccw\" radius=\"50\"><Start>${ne(100.0, 0.0)}</Start><Center>${ne(100.0, 50.0)}</Center><End>${ne(150.0, 50.0)}</End></Curve>"
        val a = read(lx(align("Eje 1", geom))).alignments.single()
        assertEquals(P(0.0, 0.0), a.pts.first())
        assertEquals(P(150.0, 50.0), a.pts.last())
        assertEquals(P(100.0, 0.0), a.pts[1])
        checkArc(a.pts, 1, 100.0, 50.0, 50.0)
        assertEquals(100 + 50 * PI / 2, a.length, 0.01)
        // Sin repetir vértices.
        for (i in 1 until a.pts.size) assertTrue(a.pts[i] != a.pts[i - 1])
        // Sin centro: desde el PI (cruce de las tangentes) y el radio da la misma curva.
        val b = read(lx(align("Eje 1", "<Curve rot=\"ccw\" radius=\"50\"><Start>${ne(100.0, 0.0)}</Start><PI>${ne(150.0, 0.0)}</PI>" +
            "<End>${ne(150.0, 50.0)}</End></Curve>"))).alignments.single()
        checkArc(b.pts, 0, 100.0, 50.0, 50.0)
        assertEquals(50 * PI / 2, b.length, 0.01)
        // Hacia la derecha (cw) y sin radio en el archivo (sale de la tangente y la deflexión).
        val c = read(lx(align("Eje 2", "<Curve rot=\"cw\"><Start>${ne(0.0, 0.0)}</Start><PI>${ne(50.0, 0.0)}</PI>" +
            "<End>${ne(50.0, -50.0)}</End></Curve>"))).alignments.single()
        checkArc(c.pts, 0, 0.0, -50.0, 50.0)
        assertTrue(c.pts.all { it.y <= 1e-9 })
    }

    /** La clotoide por su serie (curvatura 0 al comienzo, rumbo Este): A² = R·L. */
    private fun clotho(s: Double, a2: Double): P {
        val x = s - s.pow(5) / (40 * a2.pow(2)) + s.pow(9) / (3456 * a2.pow(4)) - s.pow(13) / (599040 * a2.pow(6))
        val y = s.pow(3) / (6 * a2) - s.pow(7) / (336 * a2.pow(3)) + s.pow(11) / (42240 * a2.pow(5))
        return P(x, y)
    }

    @Test fun espiral_contraLaSerie_yLlegaASuFinal() {
        val end = clotho(50.0, 100.0 * 50)
        assertEquals(49.688, end.x, 0.001); assertEquals(4.148, end.y, 0.001)
        // Sin punto final: lo calculado.
        val sp = "<Spiral length=\"50\" radiusStart=\"INF\" radiusEnd=\"100\" rot=\"ccw\" spiType=\"clothoid\"><Start>0 0</Start><PI>0 30</PI>%s</Spiral>"
        val a = read(lx(align("Eje 1", sp.format("")))).alignments.single()
        assertEquals(end.x, a.pts.last().x, 0.01); assertEquals(end.y, a.pts.last().y, 0.01)
        // En la mitad también.
        val mid = clotho(25.0, 5000.0)
        val m = a.pts.minByOrNull { hypot(it.x - mid.x, it.y - mid.y) }!!
        assertEquals(0.0, hypot(m.x - mid.x, m.y - mid.y), 0.01)
        for (i in 1 until a.pts.size) assertTrue(hypot(a.pts[i].x - a.pts[i - 1].x, a.pts[i].y - a.pts[i - 1].y) <= 1.0 + 1e-9)
        // Con su final: llega justo ahí, aunque esté corrido 4 cm.
        val e2 = P(end.x + 0.03, end.y - 0.03)
        val b = read(lx(align("Eje 1", sp.format("<End>${ne(e2.x, e2.y)}</End>")))).alignments.single()
        assertEquals(e2, b.pts.last())
        assertTrue(b.pts.size > 50)
        // Hacia la derecha, al revés (de R = 100 a recta) y con otro tipo (se avisa).
        val c = read(lx(align("Eje 2", "<Spiral length=\"50\" radiusStart=\"INF\" radiusEnd=\"100\" rot=\"cw\"><Start>0 0</Start><PI>0 30</PI></Spiral>"))).alignments.single()
        assertEquals(-end.y, c.pts.last().y, 0.01)
        val d = read(lx(align("Eje 3", "<Spiral length=\"50\" radiusStart=\"100\" radiusEnd=\"INF\" rot=\"ccw\" spiType=\"bloss\"><Start>0 0</Start><PI>0 30</PI></Spiral>")))
        val last = d.alignments.single().pts.takeLast(2)
        // Rumbo final = L / (2R) = 0,25 rad hacia la izquierda.
        assertEquals(0.25, atan2(last[1].y - last[0].y, last[1].x - last[0].x), 0.01)
        assertTrue(d.warnings.any { it.contains("espirales de un tipo") })
    }

    @Test fun huecos_seUnenConAviso_yLineaQuebrada() {
        val geom = "<Line><Start>0 0</Start><End>0 10</End></Line><Line><Start>0.5 10</Start><End>0.5 20</End></Line>" +
            "<Line><Start>0.5003 20</Start><End>0.5 30</End></Line>" +
            "<IrregularLine><Start>0.5 30</Start><End>10 40</End><PntList2D>0.5 30 5 35 10 40</PntList2D></IrregularLine>"
        val d = read(lx(align("Eje 1", geom)))
        val a = d.alignments.single()
        assertEquals(listOf(P(0.0, 0.0), P(10.0, 0.0), P(10.0, 0.5), P(20.0, 0.5), P(30.0, 0.5), P(35.0, 5.0), P(40.0, 10.0)), a.pts)
        assertTrue(d.warnings.any { it.contains("no se tocan") })
        val ok = read(lx(align("Eje 2", "<Line><Start>0 0</Start><End>0 10</End></Line><Line><Start>0.0004 10</Start><End>0 20</End></Line>")))
        assertEquals(3, ok.alignments.single().pts.size)
        assertFalse(ok.warnings.any { it.contains("no se tocan") })
    }

    @Test fun espiralTrasLineaQuebrada_sinPI_tomaSuRumbo() {
        // La línea quebrada termina hacia el Norte; la espiral sin PI sigue hacia el Norte y gira a la izquierda (hacia el Oeste).
        val geom = "<Line><Start>0 0</Start><End>0 10</End></Line><IrregularLine><PntList2D>0 10 10 10 20 10</PntList2D></IrregularLine>" +
            "<Spiral length=\"50\" radiusStart=\"INF\" radiusEnd=\"100\" rot=\"ccw\"><Start>20 10</Start></Spiral>"
        val a = read(lx(align("Eje 1", geom))).alignments.single()
        val end = clotho(50.0, 5000.0)
        assertEquals(10.0 - end.y, a.pts.last().x, 0.01)
        assertEquals(20.0 + end.x, a.pts.last().y, 0.01)
    }

    @Test fun ecuaciones_enOrden_yLasQueFaltan() {
        val eqs = "<StaEquation staInternal=\"800\" staBack=\"900\" staAhead=\"700\"/><StaEquation staInternal=\"400\" staBack=\"400\" staAhead=\"500\"/>"
        val a = read(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 1000</End></Line>", eqs, sta = "100"))).alignments.single()
        assertEquals(100.0, a.staStart, 1e-9)
        assertEquals(listOf(400.0, 800.0), a.eqs.map { it.internal })
        assertEquals(510.0, a.shown(410.0), 1e-9)
        assertEquals(710.0, a.shown(810.0), 1e-9)
        // LandXML viejo: sin la interna (sale de la de atrás) o sin la de atrás.
        val b = read(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 1000</End></Line>",
            "<StaEquation staBack=\"400\" staAhead=\"500\"/><StaEquation staInternal=\"800\" staAhead=\"1000\"/>", sta = "0"))).alignments.single()
        assertEquals(400.0, b.eqs[0].internal, 1e-9)
        assertEquals(900.0, b.eqs[1].back, 1e-9)
    }

    @Test fun perfiles_conCurvasVerticales_yTerreno() {
        val prof = """<Profile name="Perfil">
            <ProfAlign name="Rasante de prueba"><PVI>0 2560</PVI><ParaCurve length="100">200 2565</ParaCurve>
              <UnsymParaCurve lengthIn="40" lengthOut="60">400 2558</UnsymParaCurve><CircCurve length="80" radius="3000">500 2562</CircCurve><PVI>600 2563</PVI></ProfAlign>
            <ProfSurf name="Terreno natural"><PntList2D>0 2559.5 50 2561 100 2562.25</PntList2D></ProfSurf></Profile>"""
        val a = read(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 600</End></Line>", prof))).alignments.single()
        val r = a.design()!!
        assertEquals("Rasante de prueba", r.name)
        assertEquals(listOf(0.0, 200.0, 400.0, 500.0, 600.0), r.sta.toList())
        assertEquals(listOf(2560.0, 2565.0, 2558.0, 2562.0, 2563.0), r.z.toList())
        assertEquals(listOf(0.0, 50.0, 40.0, 40.0, 0.0), r.lenIn.toList())
        assertEquals(listOf(0.0, 50.0, 60.0, 40.0, 0.0), r.lenOut.toList())
        val t = a.ground()!!
        assertEquals("Terreno natural", t.name)
        // Puntos en desorden: se ordenan por abscisa (con sus curvas).
        val mixed = read(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 600</End></Line>",
            "<Profile><ProfAlign name=\"R\"><PVI>600 2563</PVI><ParaCurve length=\"100\">200 2565</ParaCurve><PVI>0 2560</PVI></ProfAlign></Profile>"))).alignments.single().design()!!
        assertEquals(listOf(0.0, 200.0, 600.0), mixed.sta.toList())
        assertEquals(listOf(2560.0, 2565.0, 2563.0), mixed.z.toList())
        assertEquals(listOf(0.0, 50.0, 0.0), mixed.lenIn.toList())
        val rnd = Random(9)
        repeat(50) {
            val k = DoubleArray(rnd.nextInt(300)) { (rnd.nextInt(40) - 20).toDouble() }
            val o = LandXmlParse.order(k)
            assertEquals(k.sorted(), o.map { k[it] })
            assertEquals(k.indices.toSet(), o.toSet())
        }
        assertEquals(listOf(0.0, 50.0, 100.0), t.sta.toList())
        assertEquals(2562.25, t.z[2], 1e-9)
    }

    @Test fun secciones_terrenoYDiseno_enOrden() {
        val cs = """<CrossSects><CrossSect sta="40" name="K0+040"><CrossSectSurf name="Terreno natural"><PntList2D>-10 2560 0 2560.5 10 2561</PntList2D></CrossSectSurf>
            <DesignCrossSectSurf name="Diseño"><CrossSectPnt code="borde">-3.5 2561.2</CrossSectPnt><CrossSectPnt>0 2561.3</CrossSectPnt><CrossSectPnt>3.5 2561.2</CrossSectPnt></DesignCrossSectSurf></CrossSect>
            <CrossSect sta="20" name="K0+020"><CrossSectSurf name="Terreno natural"><PntList2D>-10 2559 10 2560</PntList2D></CrossSectSurf></CrossSect></CrossSects>"""
        val a = read(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 100</End></Line>", cs))).alignments.single()
        assertEquals(listOf(20.0, 40.0), a.sections.map { it.sta })
        val s = a.sections[1]
        assertEquals("K0+040", s.name)
        assertEquals(listOf(false, true), s.surfs.map { it.design })
        assertEquals(listOf(-3.5, 0.0, 3.5), s.surfs[1].off.toList())
        assertEquals(2561.3, s.surfs[1].z[1], 1e-9)
    }

    // ---------- superficies ----------

    private val pnts = """<P id="10">0 0 2550</P><P id="20">0 10 2551</P><P id="30">10 10 2552</P><P id="40">10 0 2553</P>"""
    private val faces = """<F>10 20 30</F><F>10 30 40</F><F i="1">20 30 40</F><F>10 20 99</F>"""

    @Test fun superficie_idsSalteados_carasOcultas() {
        for (pts in listOf(pnts, """<P id="40">10 0 2553</P><P id="10">0 0 2550</P><P id="30">10 10 2552</P><P id="20">0 10 2551</P>""")) {
            val d = read(lx("<Surfaces><Surface name=\"Terreno natural\" desc=\"De prueba\"><Definition surfType=\"TIN\"><Pnts>$pts</Pnts><Faces>$faces</Faces></Definition></Surface></Surfaces>"))
            val s = d.surfaces.single()
            assertEquals("Terreno natural", s.name); assertEquals("De prueba", s.desc)
            assertEquals(4, s.nPts); assertEquals(2, s.nTri)
            // Cada triángulo con sus puntos (x = Este, y = Norte, z).
            fun corner(t: Int, k: Int) = s.tri[3 * t + k].let { Triple(s.xyz[3 * it], s.xyz[3 * it + 1], s.xyz[3 * it + 2]) }
            assertEquals(listOf(Triple(0.0, 0.0, 2550.0), Triple(10.0, 0.0, 2551.0), Triple(10.0, 10.0, 2552.0)), (0..2).map { corner(0, it) })
            assertEquals(listOf(Triple(0.0, 0.0, 2550.0), Triple(10.0, 10.0, 2552.0), Triple(0.0, 10.0, 2553.0)), (0..2).map { corner(1, it) })
            assertTrue(d.warnings.any { it.contains("partes dañadas") }) // la cara con el punto 99
        }
    }

    @Test fun superficie_sinCaras_oDeCuadricula_noVa() {
        val e = error { read(lx("<Surfaces><Surface name=\"Terreno natural\"><Definition surfType=\"TIN\"><Pnts>$pnts</Pnts></Definition></Surface></Surfaces>")) }
        assertTrue(e, e.contains("Puntos y caras"))
        val d = read(lx("<Surfaces><Surface name=\"Solo puntos\"><Definition surfType=\"TIN\"><Pnts>$pnts</Pnts></Definition></Surface>" +
            "<Surface name=\"Malla\"><Definition surfType=\"grid\"/></Surface></Surfaces><CgPoints><CgPoint name=\"1\">0 0</CgPoint></CgPoints>"))
        assertTrue(d.surfaces.isEmpty())
        assertEquals(1, d.notShown["Superficies sin triángulos"])
        assertEquals(1, d.notShown["Superficies de cuadrícula"])
        assertTrue(d.warnings.any { it.contains("«Solo puntos» vino sin triángulos") })
    }

    // ---------- tuberías ----------

    @Test fun tuberias_bateas_diametroEnMm_yPendiente() {
        fun net(slope: String) = """<PipeNetworks><PipeNetwork name="Alcantarillado">
            <Structs><Struct name="PZ-1" desc="Pozo" elevRim="2580" elevSump="2575"><Center>2070400 4880300</Center><CircStruct diameter="1200"/>
              <Invert elev="2576.5" flowDir="out" refPipe="T-1"/></Struct>
              <Struct name="PZ-2" elevRim="2579"><Center>2070400 4880350</Center><RectStruct length="1500" width="1000"/><Invert elev="2575.5" flowDir="in" refPipe="T-1"/></Struct></Structs>
            <Pipes><Pipe name="T-1" refStart="PZ-1" refEnd="PZ-2" $slope><CircPipe diameter="300" material="PVC"/></Pipe>
              <Pipe name="T-2" refStart="PZ-2" refEnd="PZ-9"><EggPipe height="450" span="300"/></Pipe></Pipes></PipeNetwork></PipeNetworks>"""
        val d = read(lx(net("slope=\"2\"")))
        val t = d.pipes.single()
        assertEquals("T-1", t.name); assertEquals("Alcantarillado", t.network)
        assertEquals(P(4880300.0, 2070400.0), t.a); assertEquals(P(4880350.0, 2070400.0), t.b)
        assertEquals(0.3, t.dia!!, 1e-12); assertEquals("PVC", t.material)
        assertEquals(2576.5, t.invA!!, 1e-9); assertEquals(2575.5, t.invB!!, 1e-9)
        assertEquals(0.02, t.slope!!, 1e-12) // «2» es en %: las bateas dicen 1 m en 50 m
        assertEquals(0.02, read(lx(net("slope=\"0.02\""))).pipes.single().slope!!, 1e-12)
        assertEquals(0.02, read(lx(net(""))).pipes.single().slope!!, 1e-12)
        val s = d.structs.first { it.name == "PZ-1" }
        assertEquals(1.2, s.size!!, 1e-12); assertEquals(2580.0, s.rim!!, 1e-9); assertEquals(2575.0, s.sump!!, 1e-9)
        assertEquals(2576.5, s.inverts["T-1"]!!, 1e-9)
        assertEquals(1.0, d.structs.first { it.name == "PZ-2" }.size!!, 1e-12)
        assertTrue(d.warnings.any { it.contains("no traen dónde van") }) // T-2 va a un pozo que no está
        // Sin bateas, una pendiente de más de 1 es en %.
        assertEquals(0.015, LandXmlParse.slopeOf(1.5, null, null, 50.0)!!, 1e-12)
        assertEquals(0.5, LandXmlParse.slopeOf(0.5, null, null, 50.0)!!, 1e-12)
        assertEquals(-0.02, LandXmlParse.slopeOf(2.0, 2575.0, 2576.0, 50.0)!!, 1e-12)
    }

    // ---------- parcelas y líneas ----------

    @Test fun parcelasYLineasDeRasgo() {
        val d = read(lx("""<Parcels><Parcel name="Lote 1"><CoordGeom><Line><Start>2070400 4880300</Start><End>2070400 4880330</End></Line>
            <Line><Start>2070400 4880330</Start><End>2070420 4880330</End></Line><Line><Start>2070420 4880330</Start><End>2070400 4880300</End></Line></CoordGeom></Parcel></Parcels>
            <PlanFeatures><PlanFeature name="Borde de vía"><CoordGeom><Line><Start>2070410 4880300 2561</Start><End>2070410 4880400 2562</End></Line></CoordGeom></PlanFeature></PlanFeatures>"""))
        val p = d.lines.first { it.parcel }
        assertEquals("Lote 1", p.name)
        assertEquals(4, p.pts.size)
        assertNull(p.z)
        val f = d.lines.first { !it.parcel }
        assertEquals(listOf(2561.0, 2562.0), f.z!!.toList())
        assertEquals(P(4880400.0, 2070410.0), f.pts.last())
    }

    // ---------- sistemas de coordenadas ----------

    @Test fun sistemas_porNumeroWktNombre_yDesconocido() {
        fun cs(attrs: String) = read(lx("<CgPoints><CgPoint name=\"1\">2070400 4880300</CgPoint></CgPoints>", cs = "<CoordinateSystem $attrs/>"))
        assertEquals(3116, cs("epsgCode=\"3116\" name=\"x\"").epsg)
        val wkt = CsDef.wkt(Proj.byEpsg(3115)).replace("\"", "&quot;")
        assertEquals(3115, cs("ogcWktCode=\"$wkt\"").epsg)
        // Sin número en el WKT (solo el de su elipsoide, más adentro): por sus parámetros.
        val noAuth = CsDef.wkt(Proj.byEpsg(3117)).substringBeforeLast(",AUTHORITY").plus("]").replace("\"", "&quot;")
        assertEquals(3117, cs("ogcWktCode=\"$noAuth\"").epsg)
        assertEquals(3116, cs("name=\"MAGNA.Columbia-Bogota\"").epsg)
        assertEquals(6247, cs("horizontalCoordinateSystemName=\"PCS_CARTMAGBOG\"").epsg)
        assertEquals(9377, cs("desc=\"MAGNA-SIRGAS 2018 / Origen-Nacional (EPSG:9377)\"").epsg)
        val u = cs("epsgCode=\"2193\" name=\"Sistema de otro país\"")
        assertNull(u.epsg)
        assertEquals("Sistema de otro país", u.csName)
        assertTrue(u.warnings.contains("La app no conoce el sistema de coordenadas «Sistema de otro país»: ubica el plano a mano."))
        val n = cs("name=\"Local de la obra\"")
        assertNull(n.epsg)
        assertTrue(n.warnings.any { it.contains("«Local de la obra»") })
        // Sin CoordinateSystem: sin sistema y sin aviso (se ubica como un DXF sin GEODATA).
        val none = read(lx("<CgPoints><CgPoint name=\"1\">2070400 4880300</CgPoint></CgPoints>"))
        assertNull(none.epsg); assertNull(none.csName)
        assertFalse(none.warnings.any { it.contains("sistema") })
    }

    @Test fun idaYVuelta_conElLandXmlDeLaApp() {
        val els = listOf(
            El(1, Kind.AXIS, listOf(P(4_880_300.0, 2_070_400.0), P(4_880_400.0, 2_070_450.0), P(4_880_500.0, 2_070_450.0)), "Eje 1", k0 = 120.0),
            El(2, Kind.POINT, listOf(P(4_880_310.0, 2_070_410.0)), "P1"),
            El(3, Kind.POINT, listOf(P(4_880_320.5, 2_070_420.25)), "PZ-1"),
        )
        for (epsg in listOf(9377, 3116, 6247)) {
            val s = Sketch("s1", "Vía de prueba", "Proyecto de prueba", 0, 1_700_000_000_000, geo = true, epsg = epsg, els = els)
            val d = read(LandXml.write(s))
            assertEquals(epsg, d.epsg)
            assertTrue(d.app.startsWith("BuildLog"))
            val (aligns, points) = LandXml.content(s)
            val a = d.alignments.single()
            assertEquals(aligns[0].name, a.name)
            assertEquals(120.0, a.staStart, 1e-9)
            assertEquals(aligns[0].pts.size, a.pts.size)
            for ((p, q) in aligns[0].pts.zip(a.pts)) { assertEquals(p.x, q.x, 1e-4); assertEquals(p.y, q.y, 1e-4) }
            assertEquals(points.map { it.number.toString() }, d.points.map { it.name })
            assertEquals(4_880_320.5, d.points.first { it.desc == "PZ-1" }.at.x, 1e-4)
        }
        val local = read(LandXml.write(Sketch("s2", "Sin mapa", els = els)))
        assertNull(local.epsg)
    }

    // ---------- .zip ----------

    /**
     * Revisión final de la 0.25.0: en el teléfono el tope de tamaño es de 8 GB (para copiar archivos), pero lo descomprimido de un
     * .zip tiene su propio tope, del orden del plano que el teléfono puede dibujar: un .zip armado para inflarse se rechaza pronto.
     */
    @Test fun zip_loDescomprimidoTieneSuTope_conLosTopesDelTelefono() {
        assertEquals(500L shl 20, LandXmlReader.zipBytes(DxfLimits.forDevice(null, heap = 256L shl 20))) // 2 GB: 500 MB
        assertEquals(2000L shl 20, LandXmlReader.zipBytes(DxfLimits.forDevice(null, heap = 1L shl 30)))
        assertEquals(200L shl 20, LandXmlReader.zipBytes(DxfLimits())) // los de fábrica: lo de antes
        // Con un tope de tamaño de 8 GB y pocos vértices: 64 MB. 80 MB de ceros antes del LandXML ya no se inflan enteros.
        val big = DxfLimits(maxBytes = 8L shl 30, maxVertices = 1000)
        assertEquals(64L shl 20, LandXmlReader.zipBytes(big))
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            z.putNextEntry(ZipEntry("bomba.bin")); val mb = ByteArray(1 shl 20); repeat(80) { z.write(mb) }; z.closeEntry()
            z.putNextEntry(ZipEntry("via.xml")); z.write(bytes(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 100</End></Line>")))); z.closeEntry()
        }
        val e = error { LandXmlReader.read(ByteArrayInputStream(bo.toByteArray()), big) }
        assertTrue(e, e.contains("pasa de 64 MB"))
        // Un .xml suelto no cambia: su tamaño ya lo topó la copia.
        assertEquals(1, LandXmlReader.read(ByteArrayInputStream(bytes(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 100</End></Line>")))), big).alignments.size)
    }

    /**
     * Segunda revisión de la 0.25.0: pasado el tope fijo, lo descomprimido va con lo comprimido leído (a lo sumo 100 veces). Un .zip
     * de verdad más grande que ese tope se lee entero, como el mismo archivo sin comprimir; uno armado para inflarse se para pronto.
     */
    @Test fun zip_deVerdadMasGrandeQueElTope_seLeeEntero() {
        // El tope de ahora: el fijo, luego 100 veces lo comprimido leído, nunca más que el tope de tamaño.
        var packed = 0L
        val b = LandXmlBytes(1000L shl 20, { packed }, 64L shl 20)
        assertEquals(64L shl 20, b.cap)
        packed = 1L shl 20; assertEquals(100L shl 20, b.cap)
        packed = 50L shl 20; assertEquals(1000L shl 20, b.cap)
        b.take(10); assertEquals((1000L shl 20) - 10, b.left)
        assertEquals(8L shl 30, LandXmlBytes(8L shl 30).cap) // un .xml suelto: el tope de tamaño
        // 80 MB antes del LandXML que comprimen unas 20 veces (no es una bomba): con el tope fijo de 64 MB se lee igual.
        val big = DxfLimits(maxBytes = 8L shl 30, maxVertices = 1000)
        val rnd = java.util.Random(7)
        val datos = ByteArray(80 shl 20) { if (rnd.nextInt(50) == 0) ('a' + rnd.nextInt(26)).code.toByte() else '0'.code.toByte() }
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            z.putNextEntry(ZipEntry("datos.txt")); z.write(datos); z.closeEntry()
            z.putNextEntry(ZipEntry("via.xml")); z.write(bytes(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 100</End></Line>")))); z.closeEntry()
        }
        assertTrue(bo.size() > (80 shl 20) / 100) // comprime menos de 100 veces
        assertEquals(1, LandXmlReader.read(ByteArrayInputStream(bo.toByteArray()), big).alignments.size)
    }

    @Test fun zip_bien_sinXml_bomba_yMuchasPartes() {
        val doc = bytes(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 100</End></Line>")))
        assertEquals(1, LandXmlReader.read(ByteArrayInputStream(zip("via.xml" to doc))).alignments.size)
        assertEquals(1, LandXmlReader.read(ByteArrayInputStream(zip("via.xml" to doc, stored = true))).alignments.size)
        // La primera parte no es .xml: read la busca igual.
        assertEquals(1, LandXmlReader.read(ByteArrayInputStream(zip("leame.txt" to bytes("hola"), "otro.xml" to bytes("<kml/>"), "via.xml" to doc))).alignments.size)
        assertEquals(LandXmlReader.ZIP_NO_LAND, error { LandXmlReader.read(ByteArrayInputStream(zip("notas.txt" to bytes("hola")))) })
        // Bomba: 60 MB de ceros (unos 60 KB comprimidos) con tope de 4 MB: se rechaza rápido y sin llenar la memoria.
        val zeros = ByteArray(60 shl 20)
        val bomb = zip("bomba.bin" to zeros, "via.xml" to doc)
        val small = DxfLimits(maxBytes = 4L shl 20)
        var t0 = System.nanoTime()
        val e = error { LandXmlReader.read(ByteArrayInputStream(bomb), small) }
        assertTrue(e, e.contains("pasa de 4 MB"))
        assertTrue((System.nanoTime() - t0) / 1e9 < 5)
        // Bomba dentro del .xml: un LandXML que sigue con 60 MB de espacios.
        val xmlBomb = zip("via.xml" to (bytes(lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 100</End></Line>")).removeSuffix("</LandXML>\n")) + ByteArray(60 shl 20) { ' '.code.toByte() }))
        t0 = System.nanoTime()
        val r = LandXmlReader.read(ByteArrayInputStream(xmlBomb), small)
        assertEquals(1, r.alignments.size)
        assertTrue(r.warnings.any { it.contains("pasa de 4 MB") })
        assertTrue((System.nanoTime() - t0) / 1e9 < 5)
        // 3.000 partes sin LandXML: se para en 2.000.
        val many = zip(*Array(3000) { "p$it.txt" to ByteArray(1) })
        assertEquals(LandXmlReader.ZIP_MANY, error { LandXmlReader.read(ByteArrayInputStream(many)) })
        // .zip dañado o vacío.
        assertEquals(LandXmlReader.ZIP_BAD, error { LandXmlReader.read(ByteArrayInputStream(bytes("PK\u0003\u0004basura"))) })
    }

    // ---------- armados a propósito ----------

    @Test fun doctype_seRechazaRapido() {
        val laughs = "<?xml version=\"1.0\"?>\n<!DOCTYPE LandXML [\n<!ENTITY a \"aaaaaaaaaa\">\n" +
            (1..9).joinToString("\n") { i -> "<!ENTITY ${'a' + i} \"" + "&${'a' + i - 1};".repeat(10) + "\">" } +
            "\n]>\n<LandXML><CgPoints><CgPoint name=\"&j;\">0 0</CgPoint></CgPoints></LandXML>"
        val t0 = System.nanoTime()
        assertEquals(LandXmlReader.DOCTYPE, error { read(laughs) })
        assertEquals(LandXmlReader.DOCTYPE, error { read("<?xml version=\"1.0\"?><!ENTITY x \"y\"><LandXML/>") })
        assertEquals(LandXmlReader.DOCTYPE, error { LandXmlReader.read(ByteArrayInputStream(zip("via.xml" to bytes(laughs)))) })
        assertTrue((System.nanoTime() - t0) / 1e9 < 2)
        assertFalse(LandXmlReader.looks(bytes(laughs)))
    }

    /** Un archivo que se arma mientras se lee (sin tenerlo entero en memoria): [head], luego [n] bytes [fill] y [tail]. */
    private fun endless(head: String, fill: Byte, n: Long, tail: String = ""): InputStream = object : InputStream() {
        val h = bytes(head); val t = bytes(tail)
        var pos = 0L
        override fun read(): Int {
            val p = pos++
            return when {
                p < h.size -> h[p.toInt()].toInt() and 0xFF
                p < h.size + n -> fill.toInt() and 0xFF
                p < h.size + n + t.size -> t[(p - h.size - n).toInt()].toInt() and 0xFF
                else -> -1
            }
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            var k = 0
            while (k < len) { val c = read(); if (c < 0) break; b[off + k++] = c.toByte() }
            return if (k == 0) -1 else k
        }
    }

    @Test fun textosYEtiquetasLarguisimos_noLlenanLaMemoria() {
        val start = lx(align("Eje 1", "<Line><Start>0 0</Start><End>0 100</End></Line>")).removeSuffix("</LandXML>\n")
        val t0 = System.nanoTime()
        // 40 MB de cifras en un solo punto: se para en el tope del texto, lo de antes vale.
        val a = LandXmlReader.read(endless("$start<CgPoints><CgPoint name=\"1\">", '7'.code.toByte(), 40L shl 20, "</CgPoint></CgPoints></LandXML>"))
        assertEquals(1, a.alignments.size)
        assertTrue(a.points.isEmpty())
        assertTrue(a.warnings.any { it.contains("dañado desde una parte") })
        // Una etiqueta con millones de atributos (o de espacios).
        val b = LandXmlReader.read(endless("$start<CgPoints><CgPoint ", ' '.code.toByte(), 40L shl 20, "name=\"1\">0 0</CgPoint></CgPoints></LandXML>"))
        assertEquals(1, b.alignments.size)
        // Espacios larguísimos dentro de un punto: también se para en el tope del texto.
        val c = LandXmlReader.read(endless("$start<CgPoints><CgPoint name=\"1\">1", ' '.code.toByte(), 20L shl 20, "</CgPoint></CgPoints></LandXML>"))
        assertTrue(c.points.isEmpty())
        // Miles de niveles de elementos.
        val deep = "$start<Survey>" + "<a>".repeat(5000) + "</a>".repeat(5000) + "</Survey></LandXML>"
        assertEquals(1, read(deep).alignments.size)
        assertTrue((System.nanoTime() - t0) / 1e9 < 20)
    }

    private fun sample(): String = lx(
        align("Eje 1", "<Line><Start>2070400 4880300</Start><End>2070400 4880400</End></Line>" +
            "<Curve rot=\"ccw\"><Start>2070400 4880400</Start><Center>2070500 4880400</Center><End>2070500 4880500</End></Curve>",
            "<Profile><ProfAlign name=\"Rasante\"><PVI>0 2560</PVI><ParaCurve length=\"60\">100 2565</ParaCurve><PVI>257 2562</PVI></ProfAlign></Profile>") +
            "<Surfaces><Surface name=\"Terreno natural\"><Definition surfType=\"TIN\"><Pnts>" +
            (1..200).joinToString("") { "<P id=\"$it\">${2070300 + it} ${4880300 + it % 13} ${2560 + it % 7}</P>" } + "</Pnts><Faces>" +
            (1..198).joinToString("") { "<F>$it ${it + 1} ${it + 2}</F>" } + "</Faces></Definition></Surface></Surfaces>" +
            "<PipeNetworks><PipeNetwork name=\"Red\"><Structs><Struct name=\"A\"><Center>2070400 4880300</Center></Struct><Struct name=\"B\"><Center>2070400 4880350</Center></Struct></Structs>" +
            "<Pipes><Pipe name=\"T\" refStart=\"A\" refEnd=\"B\"/></Pipes></PipeNetwork></PipeNetworks>" +
            "<CgPoints>" + (1..20).joinToString("") { "<CgPoint name=\"$it\">${2070400 + it} 4880300 2560</CgPoint>" } + "</CgPoints>")

    @Test fun cortado_loLeidoVale() {
        val s = sample()
        val cut = s.substring(0, s.indexOf("<P id=\"120\""))
        val d = read(cut)
        assertTrue(d.truncated)
        assertTrue(d.warnings.any { it.contains("cortado o incompleto") })
        assertEquals(1, d.alignments.size)
        assertEquals(1, d.alignments[0].profiles.size)
        // La superficie no alcanzó a traer sus triángulos: no va (el aviso del archivo cortado basta).
        assertTrue(d.surfaces.isEmpty())
        assertFalse(d.warnings.any { it.contains("Terreno natural") })
    }

    @Test fun cortadoEnLaSuperficie_quedaAMedias() {
        val s = sample()
        val d = read(s.substring(0, s.indexOf("<F>150 ")))
        val surf = d.surfaces.single()
        assertEquals(149, surf.nTri)
        assertTrue(d.warnings.any { it.contains("«Terreno natural» quedó a medias") })
        assertTrue(d.pipes.isEmpty())
    }

    @Test fun xmlDanado_conAlgo_seQueda_sinNada_error() {
        val s = sample()
        val bad = s.replace("<P id=\"50\">", "<P id=\"50\" <<>")
        val d = read(bad)
        assertEquals(1, d.alignments.size)
        assertTrue(d.warnings.any { it.contains("dañado desde una parte") })
        assertFalse(d.truncated)
        assertEquals(LandXmlReader.DAMAGED, error { read("<?xml version=\"1.0\"?><LandXML><Units><Metric linearUnit=\"meter\"/></Units><CgPoints><CgPoint name=\"1\"<</CgPoints>") })
        assertEquals(LandXmlReader.EMPTY, error { read(lx("")) })
        assertEquals(LandXmlReader.NOT_LAND, error { read("<?xml version=\"1.0\"?><kml><Document/></kml>") })
        assertEquals(DxfReader.EMPTY, error { read("") })
    }

    @Test fun bytesAlAzar_noSeCuelgan() {
        val base = bytes(sample())
        val rnd = Random(25)
        val t0 = System.nanoTime()
        var ok = 0
        repeat(200) { i ->
            val b: ByteArray = when (i % 4) {
                0 -> ByteArray(rnd.nextInt(5000)).also { rnd.nextBytes(it) }
                1 -> base.copyOf().also { a -> repeat(1 + rnd.nextInt(20)) { a[rnd.nextInt(a.size)] = rnd.nextInt(256).toByte() } }
                2 -> base.copyOf(rnd.nextInt(base.size))
                else -> {
                    val at = rnd.nextInt(base.size)
                    base.copyOfRange(0, at) + ByteArray(rnd.nextInt(300)).also { rnd.nextBytes(it) } + base.copyOfRange(at, base.size)
                }
            }
            val input = if (i % 10 == 9) zip("via.xml" to b) else b
            try { LandXmlReader.read(ByteArrayInputStream(input)); ok++ } catch (e: DxfError) { /* bien: dice qué pasa */ }
        }
        assertTrue("leídos $ok", ok > 20)
        assertTrue((System.nanoTime() - t0) / 1e9 < 30)
    }

    // ---------- topes, partes, cancelar y avance ----------

    @Test fun topes_dejanPorFueraConAviso() {
        // Vértices: la superficie (200 puntos) no cabe entera.
        val v = read(sample(), DxfLimits(maxVertices = 150))
        assertTrue(v.surfaces.isEmpty() || v.surfaces[0].nPts < 200)
        assertTrue(v.warnings.any { it.contains("Terreno natural") })
        // El eje (unos 160 vértices) no cabe: queda por fuera con aviso.
        val e = read(sample(), DxfLimits(maxVertices = 100))
        assertTrue(e.alignments.isEmpty())
        assertTrue(e.warnings.any { it.contains("quedaron por fuera 1 eje") })
        // Triángulos.
        assertEquals(198, read(sample(), DxfLimits(maxVertices = 1000)).surfaces[0].nTri)
        val few = read(sample(), DxfLimits(maxVertices = 400))
        assertTrue(few.surfaces.isNotEmpty())
        // Objetos: 20 puntos con tope de 10 objetos (el eje, el perfil, los pozos y el tubo también cuentan).
        val o = read(sample(), DxfLimits(maxEntities = 10))
        assertTrue(o.points.size < 20)
        assertTrue(o.warnings.any { it.contains("quedaron por fuera") && it.contains("puntos") })
        // Tamaño: lo que no se leyó también es un archivo incompleto.
        val s = read(sample(), DxfLimits(maxBytes = 4000))
        assertTrue(s.warnings.any { it.contains("pasa de") })
        assertTrue(s.surfaces.isEmpty())
        assertTrue(s.truncated)
    }

    @Test fun superficieGrande_conTopeDeTriangulos() {
        val n = 60
        val sb = StringBuilder("<Surfaces><Surface name=\"Grande\"><Definition surfType=\"TIN\"><Pnts>")
        for (j in 0 until n) for (i in 0 until n) sb.append("<P id=\"${j * n + i + 1}\">${2070000 + j} ${4880000 + i} 2560</P>")
        sb.append("</Pnts><Faces>")
        for (j in 0 until n - 1) for (i in 0 until n - 1) {
            val a = j * n + i + 1
            sb.append("<F>$a ${a + 1} ${a + n}</F><F>${a + 1} ${a + n + 1} ${a + n}</F>")
        }
        sb.append("</Faces></Definition></Surface></Surfaces>")
        val all = read(lx(sb.toString()))
        assertEquals(n * n, all.surfaces[0].nPts)
        assertEquals(2 * (n - 1) * (n - 1), all.surfaces[0].nTri)
        val cut = read(lx(sb.toString()), DxfLimits(maxVertices = 5000))
        assertEquals(3600, cut.surfaces[0].nPts)
        assertEquals(5000, cut.surfaces[0].nTri)
        assertTrue(cut.warnings.any { it.contains("«Grande» quedó a medias") })
    }

    @Test fun partes_soloLoPedido_yLoQueNoSeMuestra() {
        val s = sample().replace("</LandXML>", "<Roadways><Roadway name=\"Corredor 1\"/><Roadway name=\"Corredor 2\"/></Roadways><Survey/><GradeModel/></LandXML>")
        val a = read(s, parts = setOf(LandPart.ALIGNMENTS))
        assertEquals(1, a.alignments.size)
        assertTrue(a.surfaces.isEmpty() && a.pipes.isEmpty() && a.structs.isEmpty() && a.points.isEmpty() && a.lines.isEmpty())
        val b = read(s, parts = setOf(LandPart.SURFACES, LandPart.PIPES))
        assertTrue(b.alignments.isEmpty() && b.points.isEmpty())
        assertEquals(1, b.surfaces.size); assertEquals(1, b.pipes.size)
        val all = read(s)
        assertEquals(mapOf("Corredores" to 2, "Topografía" to 1, "Modelos de rasante" to 1), all.notShown)
        assertEquals(LandXmlReader.EMPTY, error { read(lx("<CgPoints><CgPoint name=\"1\">0 0</CgPoint></CgPoints>"), parts = setOf(LandPart.SURFACES)) })
    }

    /** Un archivo de [head], [chunk] [n] veces y [tail], armado mientras se lee. */
    private fun repeated(head: String, chunk: String, n: Int, tail: String): InputStream {
        val parts = sequence { yield(bytes(head)); val c = bytes(chunk); repeat(n) { yield(c) }; yield(bytes(tail)) }.iterator()
        return object : InputStream() {
            var cur = ByteArray(0); var pos = 0
            override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xFF }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                while (pos >= cur.size) { if (!parts.hasNext()) return -1; cur = parts.next(); pos = 0 }
                val k = minOf(len, cur.size - pos)
                System.arraycopy(cur, pos, b, off, k); pos += k
                return k
            }
        }
    }

    @Test fun muchasParcelasSinNombre_noSeDemoran() {
        // 300.000 parcelas y líneas sin nombre: el nombre que se les pone no puede recorrer la lista cada vez.
        val n = 150_000
        val head = lx("").substringBefore("</LandXML>") + "<Parcels>"
        val parcel = "<Parcel><CoordGeom><Line><Start>2070400 4880300</Start><End>2070401 4880300</End></Line></CoordGeom></Parcel>\n"
        val t0 = System.nanoTime()
        val d = LandXmlReader.read(repeated(head, parcel, n, "</Parcels><PlanFeatures>" + parcel.replace("Parcel>", "PlanFeature>").repeat(n) +
            "</PlanFeatures></LandXML>"))
        val secs = (System.nanoTime() - t0) / 1e9
        assertEquals(2 * n, d.lines.size)
        assertEquals("Parcela $n", d.lines[n - 1].name)
        assertEquals("Línea $n", d.lines.last().name)
        // En el PC tarda ~1 s; recorriendo la lista por cada nombre pasaba de 20 s.
        assertTrue("tardó $secs s", secs < 8)
        // Y se puede cancelar en medio.
        var calls = 0
        try {
            LandXmlReader.read(repeated(head, parcel, 2 * n, "</Parcels></LandXML>"), cancelled = { ++calls > 50 }); fail()
        } catch (e: CancellationException) { }
    }

    @Test fun curvaDeMillonesDeVertices_seCancela() {
        val l = LandXmlLine(LandXmlBudget(50_000_000), withZ = false, cancelled = { true })
        try { l.arc(0.0, -1e6, Double.NaN, 0.0, 0.0, 0.0, 1e6, Double.NaN, true); fail() } catch (e: CancellationException) { }
        assertTrue(l.n < 70_000)
    }

    @Test fun avisos_losDelArchivoNoSePierden() {
        // 40 ejes con huecos y el archivo cortado: el aviso del corte va primero y los demás se resumen.
        val body = (1..40).joinToString("") { "<Alignment name=\"Eje $it\"><CoordGeom><Line><Start>0 0</Start><End>0 10</End></Line>" +
            "<Line><Start>5 10</Start><End>5 20</End></Line></CoordGeom></Alignment>" }
        val d = read(lx("<Alignments>$body</Alignments>").substringBefore("</Alignments>"))
        assertEquals(40, d.alignments.size)
        assertTrue(d.warnings.first().contains("cortado"))
        assertTrue(d.warnings.size <= LandXmlParse.MAX_WARNINGS)
        assertTrue(d.warnings.last(), d.warnings.last().startsWith("Hay 20 avisos más"))
    }

    @Test fun cancelar_yAvance() {
        try { LandXmlReader.read(ByteArrayInputStream(bytes(sample())), cancelled = { true }); fail() } catch (e: CancellationException) { }
        val big = StringBuilder()
        repeat(80_000) { big.append("<CgPoint name=\"$it\">${2070000 + it % 1000} 4880300 2560</CgPoint>\n") }
        val doc = bytes(lx("<CgPoints>$big</CgPoints>"))
        assertTrue(doc.size > 3 shl 20)
        val seen = ArrayList<Long>()
        val d = LandXmlReader.read(ByteArrayInputStream(doc), progress = { seen += it })
        assertEquals(80_000, d.points.size)
        assertTrue(seen.size >= 2 && seen.zipWithNext().all { (a, b) -> b > a })
        var calls = 0
        try { LandXmlReader.read(ByteArrayInputStream(doc), cancelled = { ++calls > 20 }); fail() } catch (e: CancellationException) { }
    }

    @Test fun utf16_yPrefijos() {
        val s = "<?xml version=\"1.0\" encoding=\"UTF-16\"?><lx:LandXML xmlns:lx=\"http://www.landxml.org/schema/LandXML-1.2\">" +
            "<lx:Units><lx:Metric linearUnit=\"meter\"/></lx:Units><lx:CgPoints><lx:CgPoint lx:name=\"Ñ-1\" name=\"Ñ-1\">2070400 4880300</lx:CgPoint></lx:CgPoints></lx:LandXML>"
        val d = LandXmlReader.read(ByteArrayInputStream(s.toByteArray(Charsets.UTF_16)))
        assertEquals("Ñ-1", d.points.single().name)
        assertEquals(4880300.0, d.points.single().at.x, 0.0)
    }

    @Test fun numeros_rapidosYExactos() {
        val out = DoubleArray(8)
        val k = LandXmlNums.parse(" 2070400.123456 -4880300.5,1e3 .25 7. abc 12345678901234567890 INF", out)
        assertEquals(8, k)
        assertEquals(2070400.123456, out[0], 0.0)
        assertEquals(-4880300.5, out[1], 0.0)
        assertEquals(1000.0, out[2], 0.0)
        assertEquals(0.25, out[3], 0.0)
        assertEquals(7.0, out[4], 0.0)
        assertTrue(out[5].isNaN())
        assertEquals(1.2345678901234567e19, out[6], 1e4)
        assertTrue(out[7].isInfinite())
        val rnd = Random(3)
        repeat(20_000) {
            val v = (rnd.nextDouble() - 0.5) * 10.0.pow(rnd.nextInt(9))
            val s = String.format(java.util.Locale.US, "%.${rnd.nextInt(7)}f", v)
            assertEquals(s, s.toDouble(), LandXmlNums.num(s, 0, s.length), 0.0)
        }
        assertEquals(3, LandXmlNums.count("1 2,3"))
        assertEquals(0, LandXmlNums.count("  "))
        assertTrue(abs(LandXmlNums.num("-0", 0, 2)) == 0.0)
    }
}
