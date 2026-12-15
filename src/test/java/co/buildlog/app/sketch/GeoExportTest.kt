package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * DXF 2013 con el sistema de coordenadas (GEODATA) y LandXML del modo Esquema. Deja muestras en build/tmp/esquema-muestra
 * para revisarlas con otros programas (LibreDWG, AutoCAD).
 */
class GeoExportTest {
    private val els = listOf(
        El(1, Kind.ROAD, listOf(P(4_879_500.25, 2_070_100.5), P(4_879_560.0, 2_070_150.0), P(4_879_600.0, 2_070_230.0)), "Calzada 1",
            w = 3.5, lanes = 2, berm = true, bw = 1.0, h = 1.0),
        El(2, Kind.WALK, listOf(P(4_879_500.0, 2_070_110.0), P(4_879_550.0, 2_070_150.0)), "Andén 1", w = 2.0, h = 1.0),
        El(3, Kind.AXIS, listOf(P(4_879_480.0, 2_070_090.0), P(4_879_620.0, 2_070_250.0), P(4_879_700.0, 2_070_260.0)), "Eje Cra 9 & Cl 5",
            step = 20.0, k0 = 120.0, h = 1.0),
        El(4, Kind.TEXT, listOf(P(4_879_520.0, 2_070_160.0)), "Señal de pare 50%", h = 1.0, rot = 30.0),
        El(5, Kind.POINT, listOf(P(4_879_530.0, 2_070_170.0)), "P1", h = 0.5),
        El(6, Kind.POINT, listOf(P(4_879_531.5, 2_070_171.25)), "Pozo", h = 0.5),
        El(7, Kind.DIM, listOf(P(4_879_500.0, 2_070_100.0), P(4_879_512.35, 2_070_100.0)), h = 0.5),
        El(8, Kind.RECT, listOf(P(4_879_580.0, 2_070_120.0)), "Rectángulo 1", w = 10.0, len = 20.0, h = 1.0),
        El(9, Kind.AXIS, listOf(P(4_879_400.0, 2_070_000.0), P(4_879_450.0, 2_070_000.0)), "Eje Cra 9 & Cl 5", h = 1.0),
    )
    private val geo = Sketch("s1", "Acceso Cra 9", "PROYECTO CRA 9", 0, 1_700_000_000_000, geo = true, epsg = 9377, els = els)
    private fun prims(s: Sketch) = Marquilla.withSheet(s, Marquilla.sheet(s, "Ing. Ana Pérez", "12/12/2026"))

    private fun pairs(text: String): List<Pair<Int, String>> = text.split("\r\n").dropLast(1).chunked(2).map { (c, v) -> c.trim().toInt() to v }

    /** Los objetos del DXF: cada uno con sus pares, desde su «0». */
    private fun objects(p: List<Pair<Int, String>>): List<List<Pair<Int, String>>> {
        val out = ArrayList<List<Pair<Int, String>>>()
        var cur = ArrayList<Pair<Int, String>>()
        for (x in p) { if (x.first == 0) { if (cur.isNotEmpty()) out += cur; cur = ArrayList() }; cur += x }
        if (cur.isNotEmpty()) out += cur
        return out
    }
    private fun List<Pair<Int, String>>.v(code: Int) = firstOrNull { it.first == code }?.second
    private fun handle(o: List<Pair<Int, String>>) = o.v(5) ?: o.v(105)

    private fun xml(s: String): Element = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(InputSource(StringReader(s))).documentElement

    @Test fun dxf2013_estructuraYVersion() {
        val text = Dxf2013.write(prims(geo), Dxf2013.Geo(geo.crs))
        val p = pairs(text)
        assertTrue(text.endsWith("  0\r\nEOF\r\n"))
        val sections = p.zipWithNext().filter { (a, b) -> a == (0 to "SECTION") && b.first == 2 }.map { it.second.second }
        assertEquals(listOf("HEADER", "CLASSES", "TABLES", "BLOCKS", "ENTITIES", "OBJECTS"), sections)
        assertEquals(1 to "AC1027", p[p.indexOf(9 to "\$ACADVER") + 1])
        assertEquals(70 to "     6", p[p.indexOf(9 to "\$INSUNITS") + 1])
        for (t in listOf("VPORT", "LTYPE", "LAYER", "STYLE", "VIEW", "UCS", "APPID", "DIMSTYLE", "BLOCK_RECORD"))
            assertTrue(t, p.zipWithNext().any { (a, b) -> a == (0 to "TABLE") && b == (2 to t) })
        // Textos en UTF-8 con tildes, y «%» escapado.
        assertTrue(text.contains("Señal de pare 50%%%"))
        assertTrue(String(Dxf2013.bytes(prims(geo), null), Charsets.UTF_8).contains("Andén 1"))
    }

    @Test fun dxf2013_handlesUnicosYDuenosQueExisten() {
        for (g in listOf(Dxf2013.Geo(geo.crs), null)) {
            val p = pairs(Dxf2013.write(prims(geo), g))
            val objs = objects(p)
            val handles = objs.mapNotNull { o -> if (o.first().second in setOf("SECTION", "ENDSEC", "EOF", "ENDTAB")) null else handle(o) }
            assertEquals("handles repetidos", handles.size, handles.toSet().size)
            val all = handles.toSet()
            // Todo apuntador (330 dueño, 340/350/360) va a algo que existe (o a «0», el dueño de las tablas y del diccionario raíz).
            for (o in objs) for ((c, v) in o) if (c in setOf(330, 340, 350, 360) && v != "0") assertTrue("${o.first().second} → $v", v in all)
            val seed = p[p.indexOf(9 to "\$HANDSEED") + 1].second.toLong(16)
            assertTrue(all.all { it.toLong(16) < seed })
            // Las entidades son del espacio modelo.
            val model = objs.first { it.first() == (0 to "BLOCK_RECORD") && it.v(2) == "*Model_Space" }.let { handle(it) }
            val ents = p.subList(p.indexOf(2 to "ENTITIES"), p.indexOf(2 to "OBJECTS"))
            val owners = objects(ents).filter { it.first().second in setOf("LINE", "LWPOLYLINE", "TEXT", "CIRCLE") }.map { it.v(330) }.toSet()
            assertEquals(setOf(model), owners)
            // LWPOLYLINE: el 90 (vértices) es lo primero de AcDbPolyline y cuadra con los vértices.
            for (o in objects(ents).filter { it.first().second == "LWPOLYLINE" }) {
                val k = o.indexOf(100 to "AcDbPolyline")
                assertEquals(90, o[k + 1].first)
                assertEquals(o[k + 1].second.trim().toInt(), o.count { it.first == 10 })
            }
        }
    }

    @Test fun dxf2013_geodataEnElEspacioModelo() {
        val prims = prims(geo)
        val p = pairs(Dxf2013.write(prims, Dxf2013.Geo(geo.crs)))
        val objs = objects(p)
        assertTrue(p.contains(2 to "AcDbGeoData"))
        val model = objs.first { it.first() == (0 to "BLOCK_RECORD") && it.v(2) == "*Model_Space" }
        val x = model.indexOf(102 to "{ACAD_XDICTIONARY")
        assertTrue(x > 0)
        val xdictHandle = model[x + 1].second
        val xdict = objs.first { it.first() == (0 to "DICTIONARY") && handle(it) == xdictHandle }
        assertEquals(handle(model), xdict.last { it.first == 330 }.second)
        val k = xdict.indexOf(3 to "ACAD_GEOGRAPHICDATA")
        assertEquals(360, xdict[k + 1].first)
        val gd = objs.first { it.first() == (0 to "GEODATA") }
        assertEquals(xdict[k + 1].second, handle(gd))
        // Dueño: el diccionario de extensión; anfitrión (el segundo 330): el espacio modelo.
        val owners330 = gd.filter { it.first == 330 }.map { it.second }
        assertEquals(listOf(xdictHandle, xdictHandle, handle(model)), owners330)
        assertEquals("     2", gd.v(90))
        assertEquals("     1", gd.v(70))
        // Punto de diseño = punto de referencia = centro del dibujo, en Este y Norte.
        val c = Shapes.box(prims)!!.center
        assertEquals(c.x, gd.v(10)!!.toDouble(), 1e-6); assertEquals(c.y, gd.v(20)!!.toDouble(), 1e-6)
        assertEquals(c.x, gd.v(11)!!.toDouble(), 1e-6); assertEquals(c.y, gd.v(21)!!.toDouble(), 1e-6)
        assertEquals("     6", gd.v(91))
        // El XML: trozos de 255 como máximo, el último con 301, y se lee como XML.
        val parts = gd.filter { it.first == 303 || it.first == 301 }
        assertTrue(parts.size > 1)
        assertTrue(parts.dropLast(1).all { it.first == 303 && it.second.length == 255 } && parts.last().first == 301)
        val root = xml(parts.joinToString("") { it.second })
        assertEquals("Dictionary", root.localName)
        val pcs = root.getElementsByTagNameNS("*", "ProjectedCoordinateSystem").item(0) as Element
        assertEquals("MAGNA.Colombia-CTM12", pcs.getAttribute("id"))
        assertEquals("Transverse Mercator", root.getElementsByTagNameNS("*", "OperationMethodId").item(0).textContent)
        val params = root.getElementsByTagNameNS("*", "ParameterValue")
        val byName = (0 until params.length).associate { i ->
            val e = params.item(i) as Element
            e.getElementsByTagNameNS("*", "OperationParameterId").item(0).textContent to e.getElementsByTagNameNS("*", "Value").item(0).textContent.toDouble()
        }
        assertEquals(-73.0, byName.getValue("Longitude of natural origin"), 0.0)
        assertEquals(4.0, byName.getValue("Latitude of false origin"), 0.0)
        assertEquals(0.9992, byName.getValue("Scaling factor for coord differences"), 0.0)
        assertEquals(5_000_000.0, byName.getValue("False easting"), 0.0)
        assertEquals(2_000_000.0, byName.getValue("False northing"), 0.0)
        val alias = root.getElementsByTagNameNS("*", "Alias").item(0) as Element
        assertEquals("9377", alias.getAttribute("id"))
        // La clase GEODATA está declarada.
        assertTrue(p.zipWithNext().any { (a, b) -> a == (0 to "CLASS") && b == (1 to "GEODATA") })
    }

    @Test fun dxf2013_sinMapa_sinGeodata() {
        val local = geo.copy(geo = false)
        val p = pairs(Dxf2013.write(prims(local), null))
        assertFalse(p.any { it == (0 to "GEODATA") })
        assertFalse(p.any { it == (102 to "{ACAD_XDICTIONARY") })
        assertFalse(p.any { it == (0 to "CLASS") })
    }

    @Test fun xmlDeAutodesk_zonasConNombreDeLaBiblioteca() {
        for ((epsg, code) in listOf(3114 to "MAGNA.Columbia-FarWest", 3115 to "MAGNA.Columbia-West", 3116 to "MAGNA.Columbia-Bogota",
            3117 to "MAGNA.Columbia-EastCtrl", 3118 to "MAGNA.Columbia-East")) {
            val c = Proj.byEpsg(epsg)
            assertEquals(code, CsDef.adskCode(c))
            val root = xml(CsDef.autodeskXml(c))
            assertEquals(code, (root.getElementsByTagNameNS("*", "ProjectedCoordinateSystem").item(0) as Element).getAttribute("id"))
            assertTrue(CsDef.autodeskXml(c).all { it.code < 128 })
        }
        assertTrue(CsDef.wkt(Proj.NATIONAL).contains("PROJECTION[\"Transverse_Mercator\"]"))
        assertTrue(CsDef.wkt(Proj.NATIONAL).contains("PARAMETER[\"central_meridian\",-73.0]"))
        assertTrue(CsDef.wkt(Proj.NATIONAL).startsWith("PROJCS[\"MAGNA-SIRGAS 2018 / Origen-Nacional\""))
    }

    /**
     * Los parámetros del sistema iban con 6 decimales: en Zona Bogotá (EPSG:3116) un programa que armara el sistema con ellos
     * corría los puntos unos 4,6 cm (auditoría 2026-12-13, n.º 13). Ahora van con 12 decimales, sin ceros sobrantes.
     */
    @Test fun parametrosDelSistema_conDoceDecimales() {
        for (epsg in listOf(3114, 3115, 3116, 3117, 3118, 9377)) {
            val c = Proj.byEpsg(epsg)
            val x = CsDef.autodeskXml(c)
            fun v(name: String) = Regex("<OperationParameterId>$name</OperationParameterId><Value uom=\"[^\"]+\">([^<]+)</Value>").find(x)!!.groupValues[1].toDouble()
            assertEquals(c.lon0, v("Longitude of natural origin"), 1e-12)
            assertEquals(c.lat0, v("Latitude of false origin"), 1e-12)
            assertEquals(c.k0, v("Scaling factor for coord differences"), 1e-12)
            val semiMinor = Regex("<SemiMinorAxis uom=\"meter\">([^<]+)<").find(x)!!.groupValues[1].toDouble()
            assertEquals(6378137.0 * (1 - 1 / 298.257222101), semiMinor, 1e-9)
        }
        assertTrue(CsDef.wkt(Proj.byEpsg(3116)).contains("PARAMETER[\"central_meridian\",-74.077507916667]"))
        assertTrue(CsDef.wkt(Proj.byEpsg(3116)).contains("PARAMETER[\"latitude_of_origin\",4.596200416667]"))
        // Sin ceros sobrantes: el Origen Nacional queda igual que antes.
        assertTrue(CsDef.wkt(Proj.NATIONAL).contains("PARAMETER[\"central_meridian\",-73.0],PARAMETER[\"scale_factor\",0.9992]"))
    }

    /**
     * En el LandXML los puntos iban numerados 1, 2, 3… en orden, aunque en el dibujo se llamaran P1, P3 (se borró el P2). Ahora
     * un punto «P<n>» lleva el número n si está libre; los demás, el menor número libre (auditoría 2026-12-13, menores).
     */
    @Test fun landXml_puntosConElNumeroDelDibujo() {
        fun pt(id: Long, name: String) = El(id, Kind.POINT, listOf(P(id.toDouble(), 0.0)), name)
        val s = geo.copy(els = listOf(pt(1, "P1"), pt(2, "P3"), pt(3, "Pozo"), pt(4, "P3"), pt(5, "P0"), pt(6, "p 7")))
        assertEquals(listOf(1 to "P1", 3 to "P3", 2 to "Pozo", 4 to "P3", 5 to "P0", 7 to "p 7"),
            LandXml.content(s).second.map { it.number to it.desc })
        // Sin nombres «P<n>»: 1, 2, 3… como antes.
        val t = geo.copy(els = listOf(pt(1, "Pozo"), pt(2, ""), pt(3, "Poste")))
        assertEquals(listOf(1, 2, 3), LandXml.content(t).second.map { it.number })
    }

    @Test fun landXml_alineamientosYPuntos() {
        val text = LandXml.write(geo)
        val root = xml(text)
        assertEquals("LandXML", root.localName)
        assertEquals("http://www.landxml.org/schema/LandXML-1.2", root.namespaceURI)
        assertEquals("1.2", root.getAttribute("version"))
        val metric = root.getElementsByTagNameNS("*", "Metric").item(0) as Element
        assertEquals("meter", metric.getAttribute("linearUnit"))
        val cs = root.getElementsByTagNameNS("*", "CoordinateSystem").item(0) as Element
        assertEquals("9377", cs.getAttribute("epsgCode"))
        assertEquals("MAGNA.Colombia-CTM12", cs.getAttribute("horizontalCoordinateSystemName"))
        val aligns = root.getElementsByTagNameNS("*", "Alignment")
        val names = (0 until aligns.length).map { (aligns.item(it) as Element).getAttribute("name") }
        // El eje de la calzada también va; nombres repetidos se vuelven únicos.
        assertEquals(listOf("Calzada 1 - eje", "Eje Cra 9 & Cl 5", "Eje Cra 9 & Cl 5 (2)"), names)
        val eje = aligns.item(1) as Element
        assertEquals(120.0, eje.getAttribute("staStart").toDouble(), 0.0)
        val len = Geom.length(els[2].pts)
        assertEquals(len, eje.getAttribute("length").toDouble(), 1e-4)
        val lines = eje.getElementsByTagNameNS("*", "Line")
        assertEquals(2, lines.length)
        // Primero el Norte y luego el Este.
        val start = (lines.item(0) as Element).getElementsByTagNameNS("*", "Start").item(0).textContent
        assertEquals("2070090 4879480", start)
        val second = lines.item(1) as Element
        assertEquals(120.0 + (els[2].pts[1] - els[2].pts[0]).len(), second.getAttribute("staStart").toDouble(), 1e-4)
        val pts = root.getElementsByTagNameNS("*", "CgPoint")
        assertEquals(2, pts.length)
        val p2 = pts.item(1) as Element
        assertEquals("2", p2.getAttribute("name")); assertEquals("Pozo", p2.getAttribute("desc"))
        assertEquals("2070171.25 4879531.5", p2.textContent)
    }

    @Test fun landXml_sinMapa_sinSistema() {
        val local = geo.copy(geo = false)
        val root = xml(LandXml.write(local))
        assertEquals(0, root.getElementsByTagNameNS("*", "CoordinateSystem").length)
        assertFalse(LandXml.has(local.copy(els = listOf(els[1], els[3]))))
        assertTrue(LandXml.has(local))
    }

    @Test fun muestras_paraRevisarAfuera() {
        val dir = File("build/tmp/esquema-muestra").apply { mkdirs() }
        File(dir, "origen-nacional.dxf").writeBytes(Dxf2013.bytes(prims(geo), Dxf2013.Geo(geo.crs)))
        val bogota = geo.copy(epsg = 3116, els = els.map { e -> e.copy(pts = e.pts.map { q ->
            Proj.convert(Proj.NATIONAL, Proj.byEpsg(3116), q.x, q.y).let { P(it[0], it[1]) } }) })
        File(dir, "zona-bogota.dxf").writeBytes(Dxf2013.bytes(prims(bogota), Dxf2013.Geo(bogota.crs)))
        File(dir, "local.dxf").writeBytes(Dxf2013.bytes(prims(geo.copy(geo = false)), null))
        File(dir, "origen-nacional-R12.dxf").writeBytes(Dxf.bytes(prims(geo)))
        File(dir, "origen-nacional.xml").writeText(LandXml.write(geo), Charsets.UTF_8)
        assertTrue(File(dir, "origen-nacional.dxf").length() > 1000)
    }
}
