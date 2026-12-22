package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.block
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.doc
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.g
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** «Traer al frente» y «Enviar atrás» en los DXF (0.27.2), con planos inventados. */
class OrdenDxfTest {
    @get:Rule val dir = TemporaryFolder()

    private fun read(s: String, lim: DxfLimits = DxfLimits()): DxfDrawing {
        val f = dir.newFile().apply { writeText(s, Charsets.ISO_8859_1) }
        return f.inputStream().use { DxfReader.read(it, lim) }
    }
    /** Una línea de largo [id], para reconocerla. */
    private fun line(h: String, id: Int, vararg extra: Any) = g(0, "LINE", 5, h, 8, "0", *extra, 10, 0.0, 20, 0.0, 11, id.toDouble(), 21, 0.0)
    private fun solid(h: String, id: Int, vararg extra: Any) = g(0, "SOLID", 5, h, 8, "0", *extra, 10, 0.0, 20, 0.0, 11, id.toDouble(), 21, 0.0, 12, 0.0, 22, 1.0, 13, id.toDouble(), 23, 1.0)
    private fun wipe(h: String, id: Int, vararg extra: Any) = g(0, "WIPEOUT", 5, h, 8, "0", *extra, 10, 0.0, 20, -5.0, 11, id.toDouble(), 21, 0.0, 12, 0.0, 22, 10.0, 13, 1, 23, 1,
        71, 2, 91, 5, 14, -0.5, 24, -0.5, 14, 0.5, 24, -0.5, 14, 0.5, 24, 0.5, 14, -0.5, 24, 0.5, 14, -0.5, 24, -0.5)
    private fun table(vararg p: Pair<String, String>) = g(0, "SORTENTSTABLE", 5, "F00", 102, "{ACAD_REACTORS", 330, "F01", 102, "}", 330, "F01", 100, "AcDbSortentsTable", 330, "1F") +
        p.joinToString("") { g(331, it.first, 5, it.second) }
    private fun Polys.ids() = (0 until count).map { i -> (0 until size(i)).maxOf { x(i, it) }.toInt() }

    @Test fun traerAlFrente_yEnviarAtras() {
        val e = line("A", 1) + line("B", 2) + line("C", 3) + line("D", 4)
        assertEquals(listOf(1, 2, 3, 4), read(doc(e)).lines.ids())
        assertEquals("la última, atrás", listOf(4, 1, 2, 3), read(doc(e, objects = table("D" to "A", "A" to "B", "B" to "C", "C" to "D"))).lines.ids())
        assertEquals("la primera, al frente; las que no están van por su número", listOf(2, 3, 4, 1), read(doc(e, objects = table("A" to "FF"))).lines.ids())
        assertEquals("el 0 es encima de todo", listOf(1, 3, 4, 2), read(doc(e, objects = table("B" to "0"))).lines.ids())
        assertEquals("primero todas las entidades y luego los números", listOf(4, 1, 2, 3),
            read(doc(e, objects = g(0, "SORTENTSTABLE", 5, "F00", 100, "AcDbSortentsTable", 330, "1F", 331, "D", 331, "A", 5, "1", 5, "A"))).lines.ids())
    }

    @Test fun sinMovimientos_quedaEnElOrdenDelArchivo() {
        // Números que no van con el archivo: sin nada movido, manda el archivo.
        val e = line("C", 1) + line("A", 2) + line("B", 3)
        assertEquals(listOf(1, 2, 3), read(doc(e, objects = table("A" to "A", "B" to "B"))).lines.ids())
        assertEquals("de una entidad de otro sitio", listOf(1, 2, 3), read(doc(e, objects = table("99" to "1"))).lines.ids())
    }

    @Test fun unaTapaEnviadaAtras_noEscondeLoSuyo() {
        val e = g(0, "TEXT", 5, "A", 8, "0", 10, 5.0, 20, 0.0, 40, 1.0, 1, "EJE") + line("B", 8) + wipe("C", 10)
        fun hidden(d: DxfDrawing) = PlanLines.of(d).textHidden(0)
        val was = read(doc(e))
        assertTrue(hidden(was)); assertEquals(listOf(8, 10), was.lines.ids())
        val now = read(doc(e, objects = table("C" to "1")))
        assertFalse("la tapa quedó debajo del texto", hidden(now)); assertEquals(listOf(10, 8), now.lines.ids())
        assertTrue(LineStyle.has(now.lines.style(0), LineStyle.WIPEOUT))
        assertEquals(1, now.texts.single().order)
    }

    @Test fun enUnBloque_tambienLosBloquesDeAdentro() {
        val blocks = block("CHICO", solid("50", 7)) + block("GRANDE", line("20", 1) + g(0, "INSERT", 5, "21", 8, "0", 2, "CHICO", 10, 0.0, 20, 0.0) + wipe("22", 3) +
            g(0, "TEXT", 5, "23", 8, "0", 10, 1.0, 20, 0.0, 40, 1.0, 1, "T"))
        val ins = { h: String, x: Double -> g(0, "INSERT", 5, h, 8, "0", 2, "GRANDE", 10, x, 20, 0.0) }
        val d = read(doc(ins("30", 0.0) + ins("31", 100.0), blocks, objects = table("22" to "1", "20" to "40")))
        assertEquals("tapa, bloque de adentro, línea: en cada copia", listOf(3, 7, 1, 103, 107, 101), d.lines.ids())
        assertEquals("el texto, después del bloque de adentro y antes de la línea", listOf(2, 5), d.texts.map { it.order })
        // El bloque que no se movió, como siempre.
        assertEquals(listOf(1, 3, 7), read(doc(ins("30", 0.0), blocks)).lines.ids())
    }

    @Test fun enLasHojas_yElBordeDeSuVentana() {
        val view = g(0, "VIEWPORT", 5, "D0", 67, 1, 8, "0", 10, 50.0, 20, 40.0, 40, 20.0, 41, 20.0, 68, 2, 69, 2, 12, 5.0, 22, 5.0, 16, 0.0, 26, 0.0, 36, 1.0, 45, 400.0, 90, 0x10000, 340, "A1")
        val e = line("1", 500) + solid("A0", 1, 67, 1) + g(0, "CIRCLE", 5, "A1", 67, 1, 8, "0", 10, 50.0, 20, 40.0, 40, 10.0) + solid("A2", 3, 67, 1) + view
        val d = read(doc(e, block("*Paper_Space0", solid("B0", 5) + line("B1", 6)), objects = table("A2" to "2", "B1" to "3")))
        assertEquals(listOf(500), d.lines.ids())
        val (a, b) = d.sheets.partition { it.paper.lines.count == 3 }
        assertEquals("la abierta", listOf(3, 1, 60), a.single().paper.lines.ids())
        assertTrue("la ventana sigue redonda", a.single().views.single().clip.let { c -> c.size > 8 && (0 until c.size / 2).all { kotlin.math.hypot(c[2 * it] - 50, c[2 * it + 1] - 40) in 9.9..10.1 } })
        assertEquals("la que no estaba abierta", listOf(6, 5), b.single().paper.lines.ids())
    }

    /** Un objeto de Civil 3D, que se ve por su foto guardada, también se mueve. */
    @Test fun objetoConFotoGuardada_tambienSeMueve() {
        val b = java.nio.ByteBuffer.allocate(68).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.putInt(68); b.putInt(1); b.putInt(60); b.putInt(6); b.putInt(2)
        for (v in doubleArrayOf(0.0, 0.0, 0.0, 9.0, 0.0, 0.0)) b.putDouble(v)
        val e = g(0, "AECC_TIN_SURFACE", 5, "A", 330, "1F", 8, "0", 92, 68, 310, b.array().joinToString("") { "%02X".format(it) }) + line("B", 1)
        assertEquals(listOf(9, 1), read(doc(e)).lines.ids())
        assertEquals(listOf(1, 9), read(doc(e, objects = table("A" to "C"))).lines.ids())
    }

    @Test fun polilineaVieja_yAtributosConSuBloque() {
        val poly = g(0, "POLYLINE", 5, "A", 8, "0", 66, 1, 70, 0) + g(0, "VERTEX", 5, "F1", 8, "0", 10, 0.0, 20, 0.0) + g(0, "VERTEX", 5, "F2", 8, "0", 10, 1.0, 20, 0.0) + g(0, "SEQEND", 5, "F3")
        val ins = g(0, "INSERT", 5, "B", 8, "0", 2, "P", 66, 1, 10, 0.0, 20, 0.0) + g(0, "ATTRIB", 5, "F4", 8, "0", 10, 0.0, 20, 0.0, 40, 1.0, 1, "N1", 2, "NOMBRE", 70, 0) + g(0, "SEQEND", 5, "F5")
        val d = read(doc(poly + ins + line("C", 3), block("P", solid("10", 2)), objects = table("A" to "C", "B" to "1", "C" to "2")))
        assertEquals(listOf(2, 3, 1), d.lines.ids())
        assertEquals("el atributo va con su bloque", 1, d.texts.single().order)
    }

    @Test fun muchasAlAzar_igualQueOrdenarlas() {
        val r = kotlin.random.Random(272)
        val n = 700
        val keys = (1..n).map { if (r.nextInt(3) == 0) it else r.nextInt(1, n) }
        val hex = { v: Int -> v.toString(16).uppercase() }
        val e = (1..n).joinToString("") { if (it % 5 == 0) wipe(hex(it), it) else if (it % 7 == 0) solid(hex(it), it) else line(hex(it), it, 370, it % 3 * 25) }
        val d = read(doc(e, objects = table(*(1..n).map { hex(it) to hex(keys[it - 1]) }.toTypedArray())))
        val want = (1..n).sortedBy { keys[it - 1] }
        assertEquals(want, d.lines.ids())
        for (i in 0 until n) assertEquals(want[i] % 5 == 0, LineStyle.has(d.lines.style(i), LineStyle.WIPEOUT))
    }

    @Test fun conLosPatronesQuitados_elOrdenNoSeCorre() {
        val hatch = g(0, "HATCH", 5, "A", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 2, "ANSI31", 70, 0, 71, 0, 91, 1, 92, 2, 72, 0, 73, 1, 93, 4,
            10, 0.0, 20, 0.0, 10, 30.0, 20, 0.0, 10, 30.0, 20, 30.0, 10, 0.0, 20, 30.0, 97, 0, 75, 0, 76, 1, 52, 0.0, 41, 1.0, 77, 0, 78, 1,
            53, 0.0, 43, 0.0, 44, 0.0, 45, 0.0, 46, 2.0, 79, 0, 98, 0)
        val e = hatch + (1..50).joinToString("") { line((0x100 + it).toString(16), 100 + it) }
        assertTrue("hay patrón", read(doc(e)).lines.count > 60)
        val d = read(doc(e, objects = table("A" to "FFFF", "101" to "FFFFF")), DxfLimits(maxEntities = 55))
        assertEquals((2..50).map { 100 + it } + 30 + 101, d.lines.ids())
    }

    @Test fun seEncuentraAunqueHayaMasSeccionesYPedazos() {
        val e = line("A", 1) + line("B", 2)
        val t = table("A" to "C")
        // El comienzo de la sección cae en cada punto del corte entre dos pedazos de 1 MB.
        for (k in 0..40 step 4) {
            val base = doc(e, objects = t).removeSuffix(g(0, "EOF"))
            val after = base.length - base.indexOf("SECTION\n2\nOBJECTS")
            val more = g(0, "SECTION", 2, "ACDSDATA")
            val pad = (1 shl 20) - after - more.length - g(0, "ENDSEC", 0, "EOF").length - 20 + k
            val s = base + more + "310\n" + "0".repeat(pad - 5) + "\n" + g(0, "ENDSEC", 0, "EOF")
            assertEquals("corte $k", listOf(2, 1), read(s).lines.ids())
        }
        assertEquals("renglones de Windows y espacios", listOf(2, 1), read(doc(e, objects = t).replace(Regex("(?m)^(\\d{1,3})$"), "  $1").replace("\n", "\r\n")).lines.ids())
    }

    @Test fun dañadoOSinOrden_seLeeIgual() {
        val e = line("A", 1) + line("B", 2)
        assertEquals(listOf(1, 2), read(doc(e)).lines.ids())
        assertEquals("números que no lo son", listOf(1, 2), read(doc(e, objects = table("ZZ" to "1", "A" to "--"))).lines.ids().sorted())
        val s = doc(e, objects = table("A" to "C"))
        for (cut in s.indexOf("OBJECTS") until s.length step 7) assertEquals("cortado en $cut", listOf(1, 2), read(s.substring(0, cut)).lines.ids().sorted())
        assertEquals("entidades sin número", listOf(1, 2, 3), read(doc(e + g(0, "LINE", 8, "0", 10, 0.0, 20, 0.0, 11, 3.0, 21, 0.0), objects = table("A" to "1"))).lines.ids())
    }
}
