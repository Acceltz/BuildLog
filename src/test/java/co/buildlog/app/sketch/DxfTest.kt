package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test

/** DXF del modo Esquema (R12): secciones en orden, capas declaradas, números con punto, textos en Windows-1252 y marquilla. */
class DxfTest {
    private val sketch = Sketch("s1", "Acceso Cra 9", "PROYECTO CRA 9", 0, 1_700_000_000_000, geo = true, epsg = 9377, els = listOf(
        El(1, Kind.ROAD, listOf(P(4_879_500.25, 2_070_100.5), P(4_879_560.0, 2_070_150.0), P(4_879_600.0, 2_070_230.0)), "Calzada 1",
            w = 3.5, lanes = 2, berm = true, bw = 1.0, h = 1.0),
        El(2, Kind.WALK, listOf(P(4_879_500.0, 2_070_110.0), P(4_879_550.0, 2_070_150.0)), "Andén 1", w = 2.0, h = 1.0),
        El(3, Kind.AXIS, listOf(P(4_879_480.0, 2_070_090.0), P(4_879_620.0, 2_070_250.0)), "Alineamiento 1", step = 20.0, h = 1.0),
        El(4, Kind.TEXT, listOf(P(4_879_520.0, 2_070_160.0)), "Señal de pare 50%", h = 1.0, rot = 30.0),
        El(5, Kind.POINT, listOf(P(4_879_530.0, 2_070_170.0)), "P1", h = 0.5),
        El(6, Kind.DIM, listOf(P(4_879_500.0, 2_070_100.0), P(4_879_512.35, 2_070_100.0)), h = 0.5),
        El(7, Kind.RECT, listOf(P(4_879_580.0, 2_070_120.0)), "Rectángulo 1", w = 10.0, len = 20.0, h = 1.0),
        El(8, Kind.LINE, listOf(P(4_879_500.0, 2_070_080.0), P(4_879_540.0, 2_070_080.0))),
    ))
    private val sheet = Marquilla.sheet(sketch, "Ing. Ana Pérez", "12/12/2026")
    private val prims = Marquilla.withSheet(sketch, sheet)
    private val text = Dxf.write(prims)
    /** Pares (código, valor) del archivo. */
    private val pairs: List<Pair<Int, String>> = text.split("\r\n").dropLast(1).chunked(2).map { (c, v) -> c.trim().toInt() to v }

    @Test fun estructura_seccionesEnOrdenYFinal() {
        assertTrue(text.startsWith("  0\r\nSECTION\r\n  2\r\nHEADER\r\n"))
        assertTrue(text.endsWith("  0\r\nEOF\r\n"))
        assertEquals(0, text.split("\r\n").dropLast(1).size % 2)
        val sections = pairs.zipWithNext().filter { (a, b) -> a == (0 to "SECTION") && b.first == 2 }.map { it.second.second }
        assertEquals(listOf("HEADER", "TABLES", "BLOCKS", "ENTITIES"), sections)
        assertEquals(4, pairs.count { it == (0 to "ENDSEC") })
        val ver = pairs.indexOf(9 to "\$ACADVER")
        assertEquals(1 to "AC1009", pairs[ver + 1])
        assertEquals(3 to "ANSI_1252", pairs[pairs.indexOf(9 to "\$DWGCODEPAGE") + 1])
    }

    @Test fun capas_todasDeclaradasConColor() {
        val declared = pairs.zipWithNext().filter { (a, b) -> a == (0 to "LAYER") && b.first == 2 }.map { it.second.second }.toSet()
        for (l in Layers.ALL) assertTrue(l.name, l.name in declared)
        val ents = pairs.indexOf(2 to "ENTITIES")
        val used = pairs.drop(ents).filter { it.first == 8 }.map { it.second }.toSet()
        assertTrue(used.isNotEmpty())
        for (u in used) assertTrue("capa sin declarar: $u", u in declared)
        assertTrue(used.containsAll(listOf("CALZADA_BORDE", "CALZADA_EJE", "BERMA", "ANDEN", "ALINEAMIENTO", "ABSCISADO", "TEXTO", "COTA", "PUNTO", "RECTANGULO", "LINEA", "MARQUILLA")))
        // Los tipos de línea que usan las capas están en la tabla LTYPE.
        val ltypes = pairs.zipWithNext().filter { (a, b) -> a == (0 to "LTYPE") && b.first == 2 }.map { it.second.second }.toSet()
        for (l in Layers.ALL) assertTrue(l.ltype, l.ltype in ltypes)
    }

    @Test fun numeros_conPuntoDecimal() {
        // Coordenadas (10-39), alturas, radios y ángulos (40-59): siempre con punto y sin notación científica.
        val nums = pairs.filter { it.first in 10..59 }
        assertTrue(nums.size > 100)
        for ((c, v) in nums) {
            assertFalse("código $c: $v", v.contains(','))
            assertFalse("código $c: $v", v.contains('E') || v.contains('e'))
            assertNotNull("código $c: $v", v.toDoubleOrNull())
        }
        // Están las coordenadas del Origen Nacional, con sus decimales.
        assertTrue(pairs.contains(10 to "4879560.0"))
        assertTrue(pairs.contains(20 to "2070150.0"))
        assertTrue(pairs.contains(10 to "4879500.25"))
        assertEquals("5000000.0", Dxf.num(5_000_000.0))
        assertEquals("3.5", Dxf.num(3.5))
        assertEquals("0.0", Dxf.num(-0.0))
        assertEquals("0.0", Dxf.num(1e-9))
        assertEquals("0.125", Dxf.num(0.125))
        assertEquals("-12.000001", Dxf.num(-12.000001))
    }

    @Test fun entidades_lineasPolilineasTextosYCirculos() {
        val types = pairs.drop(pairs.indexOf(2 to "ENTITIES")).filter { it.first == 0 }.map { it.second }.toSet()
        assertTrue(types.containsAll(listOf("LINE", "POLYLINE", "VERTEX", "SEQEND", "TEXT", "CIRCLE")))
        assertEquals(pairs.count { it == (0 to "POLYLINE") }, pairs.count { it == (0 to "SEQEND") })
        // El texto de la marquilla con las medidas de la calzada (aquí la coma es parte del texto) y el «%» escapado.
        // (Desde la 0.17 las medidas van en la franja del rótulo, partidas en renglones seguidos.)
        val joined = pairs.filter { it.first == 1 }.joinToString(" ") { it.second }
        assertTrue(joined.contains("Calzada 1: 2 carriles de 3,50 m, bermas de 1,00 m, largo "))
        assertTrue(pairs.contains(1 to "Señal de pare 50%%%"))
        assertTrue(pairs.contains(1 to "Elaborado por: Ing. Ana Pérez"))
        // Desde la 0.17 el rótulo es una franja angosta: la línea larga va en dos renglones seguidos.
        assertTrue(joined.contains("Coordenadas: MAGNA-SIRGAS 2018 / Origen-Nacional (EPSG:9377), en metros"))
        assertTrue(pairs.contains(1 to "12,35 m"))
        assertTrue(pairs.any { it.first == 1 && it.second == "K0+000" })
        // Letras con tilde y ñ en Windows-1252.
        val bytes = Dxf.bytes(prims)
        assertTrue(bytes.contains(0xF1.toByte())) // ñ
        assertTrue(bytes.contains(0xE9.toByte())) // é
        assertFalse(String(bytes, Dxf.CHARSET).contains('�'))
    }

    @Test fun marquilla_hojaAlrededorDelDibujoConSusDatos() {
        val draw = Shapes.box(Shapes.all(sketch))!!
        val m = Marquilla.prims(sheet, draw)
        val box = Shapes.box(m)!!
        // Desde la 0.17 la marquilla es la hoja entera (Plancha), alrededor del dibujo; antes era una caja debajo, a la derecha.
        assertTrue("la hoja rodea el dibujo", box.x0 < draw.x0 && box.x1 > draw.x1 && box.y0 < draw.y0 && box.y1 > draw.y1)
        val texts = m.filterIsInstance<PText>().map { it.s }
        assertTrue(texts.contains("Acceso Cra 9"))
        assertTrue(texts.contains("Proyecto: PROYECTO CRA 9"))
        assertTrue(texts.contains("Fecha: 12/12/2026"))
        assertTrue(texts.contains("Escala gráfica:"))
        assertTrue(texts.contains("N"))
        assertEquals(4, sheet.items.size) // calzada, andén, eje y rectángulo (las líneas, textos, puntos y cotas no)
        val local = Marquilla.sheet(sketch.copy(geo = false), "", "12/12/2026")
        assertEquals("Coordenadas locales (metros)", local.crs)
        assertTrue(Marquilla.prims(local, draw).filterIsInstance<PText>().none { it.s == "N" })
        // Sin nada dibujado también sale (con su escala).
        assertTrue(Dxf.write(Marquilla.withSheet(Sketch("v", "Vacío"), local)).contains("MARQUILLA"))
    }
}
