package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Ida y vuelta: un esquema exportado con los DXF de la app ([Dxf2013] con GEODATA y [Dxf] R12) y leído con [DxfReader] da la
 * misma geometría (líneas, textos y círculos, con su capa), y el GEODATA vuelve con el punto y el sistema.
 */
class DxfRoundTripTest {
    private val sketch = Sketch("rt", "Vía con tildes: Peñalosa 100%", geo = true, epsg = 9377, els = listOf(
        El(1, Kind.AXIS, listOf(P(4_879_500.0, 2_070_100.0), P(4_879_600.0, 2_070_150.0), P(4_879_700.0, 2_070_120.0)), "Eje 1", step = 20.0, h = 1.5),
        El(2, Kind.ROAD, listOf(P(4_879_500.0, 2_070_100.0), P(4_879_600.0, 2_070_150.0)), "Calzada 1", w = 3.5, lanes = 2, berm = true, bw = 1.0, h = 1.0),
        El(3, Kind.WALK, listOf(P(4_879_500.0, 2_070_110.0), P(4_879_600.0, 2_070_160.0)), "Andén 1", w = 2.0, h = 1.0),
        El(4, Kind.RECT, listOf(P(4_879_550.0, 2_070_200.0)), "Lote ñ", w = 12.0, len = 30.0, rot = 15.0, h = 1.0),
        El(5, Kind.POINT, listOf(P(4_879_530.25, 2_070_170.5)), "P1", h = 0.5),
        El(6, Kind.TEXT, listOf(P(4_879_540.0, 2_070_180.0)), "Señal 45% °", rot = 30.0, h = 0.8),
        El(7, Kind.DIM, listOf(P(4_879_500.0, 2_070_090.0), P(4_879_530.0, 2_070_090.0)), h = 0.5),
        El(8, Kind.PIT, listOf(P(4_879_560.0, 2_070_130.0)), "Caja 1", w = 0.8, len = 0.8, d = 1.2, h = 0.5),
        El(9, Kind.COLUMN, listOf(P(4_879_570.0, 2_070_130.0)), "Columna 1", w = 0.3, len = 0.3, d = 3.0, rot = 10.0, h = 0.5),
    ))
    private val prims = Shapes.all(sketch)

    /** Una polilínea como texto (capa y puntos a 6 decimales; la cerrada repite el primero), para comparar conjuntos. */
    private fun key(layer: String, pts: List<P>) = layer + ":" + pts.joinToString(";") { "%.6f,%.6f".format(java.util.Locale.US, it.x, it.y) }

    private fun expectedLines(): List<String> = prims.filterIsInstance<PLine>().mapNotNull { p ->
        val q = Geom.clean(p.pts)
        if (q.size < 2) null else key(p.layer.name, if (p.closed) q + q[0] else q)
    }.sorted()

    /** Con bloques: cada línea esperada, leída con su capa y sus puntos a menos de [tol] (dentro de un bloque van relativos a su punto base). */
    private fun checkNear(d: DxfDrawing, tol: Double) {
        val read = (0 until d.lines.count).map { d.layers[d.lines.layer[it]].name to d.lines.pts(it) }.toMutableList()
        for (p in prims.filterIsInstance<PLine>()) {
            val q = Geom.clean(p.pts)
            if (q.size < 2) continue
            val want = if (p.closed) q + q[0] else q
            val i = read.indexOfFirst { (l, pts) -> l == p.layer.name && pts.size == want.size && pts.zip(want).all { (a, b) -> hypot(a.x - b.x, a.y - b.y) < tol } }
            assertTrue("línea de ${p.layer.name} en ${want.first()}", i >= 0)
            read.removeAt(i)
        }
        assertEquals(prims.filterIsInstance<PCircle>().size, read.size) // lo que sobra son los círculos
        val texts = prims.filterIsInstance<PText>().filter { it.s.isNotBlank() }
        assertEquals(texts.size, d.texts.size)
        for (t in texts) assertNotNull("texto «${t.s}»", d.texts.firstOrNull { it.s == t.s && hypot(it.x - t.at.x, it.y - t.at.y) < tol && abs(it.rot - t.rot) < 1e-6 })
    }

    private fun check(d: DxfDrawing) {
        val circles = prims.filterIsInstance<PCircle>()
        // Las líneas: las mismas, con su capa.
        val got = (0 until d.lines.count).map { key(d.layers[d.lines.layer[it]].name, d.lines.pts(it)) }
        val exp = expectedLines()
        val gotLines = got.filter { it in exp }.sorted()
        assertEquals(exp, gotLines)
        // Lo que sobra son los círculos, convertidos en polilíneas a su radio.
        assertEquals(circles.size, got.size - gotLines.size)
        for (c in circles) {
            val i = (0 until d.lines.count).firstOrNull { i ->
                d.layers[d.lines.layer[i]].name == c.layer.name && d.lines.pts(i).all { kotlin.math.abs(hypot(it.x - c.c.x, it.y - c.c.y) - c.r) < 1e-5 }
            }
            assertNotNull("círculo de ${c.layer.name} en ${c.c}", i)
        }
        // Los textos: mismo texto, punto, alto y giro.
        val texts = prims.filterIsInstance<PText>().filter { it.s.isNotBlank() }
        assertEquals(texts.size, d.texts.size)
        for (t in texts) {
            val r = d.texts.firstOrNull { it.s == t.s && hypot(it.x - t.at.x, it.y - t.at.y) < 1e-5 }
            assertNotNull("texto «${t.s}»", r)
            assertEquals(t.h, r!!.h, 1e-6)
            assertEquals(t.rot, r.rot, 1e-6)
            assertEquals(t.layer.name, d.layers[r.layer].name)
            if (t.center) { assertEquals(1, r.ha); assertEquals(2, r.va) } else { assertEquals(0, r.ha); assertEquals(0, r.va) }
        }
        // Las capas de la tabla llegan con su color.
        val lay = d.layers.associateBy { it.name }
        for (l in Layers.ALL) assertEquals(l.name, Aci.rgb(l.aci), lay[l.name]!!.rgb)
    }

    @Test fun dxf2013_idaYVuelta() {
        val d = DxfReader.read(Dxf2013.bytes(prims, Dxf2013.Geo(Proj.NATIONAL)).inputStream())
        check(d)
        assertEquals("AC1027", d.info.version)
        assertEquals(6, d.info.insUnits)
        val g = d.geo!!
        val c = Shapes.box(prims)!!.center
        assertEquals(1, g.type)
        assertEquals(c.x, g.design.x, 1e-6); assertEquals(c.y, g.design.y, 1e-6)
        assertEquals(c.x, g.reference.x, 1e-6); assertEquals(c.y, g.reference.y, 1e-6)
        assertEquals(CsDef.autodeskXml(Proj.NATIONAL), g.xml)
        assertEquals(0, d.info.damaged)
        assertTrue(d.info.warnings.isEmpty())
    }

    @Test fun dxf2013_conBloques_mismaGeometriaYAtributos() {
        // Etapa 7: cada elemento de la biblioteca en su bloque con atributos; al leerlo se ve lo mismo que suelto.
        val info = DxfBlocks.of(sketch)
        assertEquals(setOf(1L, 2L, 3L, 4L, 5L, 8L, 9L), info.keys) // el texto y la cota van sueltos
        val geo = Dxf2013.Geo(Proj.NATIONAL)
        val text = Dxf2013.write(Shapes.all(sketch, tag = true), geo, info)
        // Muestra para abrirla en AutoCAD (como las de GeoExportTest).
        java.io.File("build/tmp/esquema-muestra").apply { mkdirs() }.resolve("bloques-2013.dxf").writeText(text, Charsets.UTF_8)
        checkNear(DxfReader.read(text.toByteArray(Charsets.UTF_8).inputStream()), 1e-5)
        val g = text.split("\r\n").dropLast(1).chunked(2).map { it[0].trim().toInt() to it[1] }
        fun count(type: String) = g.count { it.first == 0 && it.second == type }
        assertEquals(7, count("INSERT")); assertEquals(7, count("SEQEND"))
        assertEquals(9, count("BLOCK")) // *Model_Space, *Paper_Space y los 7
        assertEquals(info.values.sumOf { it.attrs.size } + 7, count("ATTRIB")) // los atributos y el rótulo de cada uno
        assertEquals(count("ATTRIB"), count("ATTDEF"))
        assertTrue(info.values.map { it.name }.containsAll(listOf("BL-COLUMNA-Columna_1", "BL-LOTE-Lote_ñ", "BL-MOJÓN-P1")))
        // La columna lleva sus medidas para editarlas en AutoCAD.
        val col = g.indices.first { g[it] == (2 to "BL-COLUMNA-Columna_1") && g[it - 1].first == 66 } // el INSERT
        val attribs = g.drop(col).takeWhile { it != (0 to "SEQEND") }
        for (v in listOf("Columna", "Columna 1", "0,30", "3,00", "10,00")) assertTrue(v, (1 to v) in attribs)
        assertTrue((2 to "ROTULO") in attribs); assertTrue((2 to "ANCHO") in attribs); assertTrue((2 to "ALTO") in attribs)
        // Handles únicos, dueños que existen y $HANDSEED mayor que todos.
        val seedAt = g.indexOfFirst { it.second == "\$HANDSEED" } + 1
        val seed = g[seedAt].second.toInt(16)
        val handles = g.filterIndexed { i, it -> i != seedAt && (it.first == 5 || it.first == 105) }.map { it.second }
        assertEquals(handles.size, handles.toSet().size)
        val owners = g.filter { it.first == 330 }.map { it.second }.toSet() - "0"
        assertTrue((owners - handles.toSet()).toString(), handles.toSet().containsAll(owners))
        assertTrue(handles.all { it.toInt(16) < seed })
        // Sin bloques (o con la opción apagada) sale igual que antes, aunque vengan marcados.
        assertEquals(Dxf2013.write(prims, geo), Dxf2013.write(Shapes.all(sketch, tag = true), geo))
    }

    @Test fun dxfR12_idaYVuelta() {
        val d = DxfReader.read(Dxf.bytes(prims).inputStream())
        check(d)
        assertEquals("AC1009", d.info.version)
        assertNull(d.geo)
        assertEquals(0, d.info.damaged)
    }
}
