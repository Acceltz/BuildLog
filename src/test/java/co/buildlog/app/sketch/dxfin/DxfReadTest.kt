package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * El lector de DXF (tarea 1.9, etapa A): cada tipo de entidad hecho a mano, bloques (también anidados y en arreglo), capas y
 * colores, codificaciones de texto y archivos dañados o cortados. La ida y vuelta con los DXF de la app y el DXF grande van en
 * [DxfRoundTripTest] y [DxfBigTest].
 */
class DxfReadTest {
    companion object {
        /** Pares código/valor en líneas de DXF. */
        fun g(vararg kv: Any): String = kv.toList().chunked(2).joinToString("") { (c, v) -> "$c\n$v\n" }

        /** Un DXF con sus secciones (las vacías no se escriben). */
        fun doc(entities: String, blocks: String = "", tables: String = "", header: String = "", objects: String = ""): String {
            val sb = StringBuilder()
            fun sec(name: String, body: String) { if (body.isNotEmpty()) sb.append(g(0, "SECTION", 2, name)).append(body).append(g(0, "ENDSEC")) }
            sec("HEADER", header); sec("TABLES", tables); sec("BLOCKS", blocks); sec("ENTITIES", entities); sec("OBJECTS", objects)
            return sb.append(g(0, "EOF")).toString()
        }

        fun read(text: String, limits: DxfLimits = DxfLimits()) = DxfReader.read(text.toByteArray(Charsets.ISO_8859_1).inputStream(), limits)
        fun readBytes(b: ByteArray, limits: DxfLimits = DxfLimits()) = DxfReader.read(b.inputStream(), limits)

        fun layer(name: String, color: Int, flags: Int = 0) = g(0, "LAYER", 2, name, 70, flags, 62, color, 6, "CONTINUOUS")
        fun layers(vararg l: String) = g(0, "TABLE", 2, "LAYER", 70, l.size) + l.joinToString("") + g(0, "ENDTAB")
        fun line(x1: Double, y1: Double, x2: Double, y2: Double, lay: String = "0", vararg extra: Any) =
            g(0, "LINE", 8, lay, *extra, 10, x1, 20, y1, 30, 0.0, 11, x2, 21, y2, 31, 0.0)
        fun block(name: String, body: String, bx: Double = 0.0, by: Double = 0.0, flags: Int = 0) =
            g(0, "BLOCK", 8, "0", 2, name, 70, flags, 10, bx, 20, by, 30, 0.0, 3, name) + body + g(0, "ENDBLK", 8, "0")
    }

    private fun near(a: P, b: P, tol: Double = 1e-9) = hypot(a.x - b.x, a.y - b.y) <= tol
    private fun assertP(exp: P, got: P, tol: Double = 1e-9) = assertTrue("esperaba $exp y llegó $got", near(exp, got, tol))

    // ---------- entidades ----------

    @Test fun line_dosPuntosConSuCapaYColor() {
        val d = read(doc(line(1.0, 2.0, 3.0, 4.0, "VIAS", 62, 3), tables = layers(layer("VIAS", 1))))
        assertEquals(1, d.lines.count)
        assertEquals(listOf(P(1.0, 2.0), P(3.0, 4.0)), d.lines.pts(0))
        assertEquals("VIAS", d.layers[d.lines.layer[0]].name)
        assertEquals(Aci.rgb(3), d.lines.rgb[0]) // color propio (verde), no el de la capa
        assertEquals(1, d.info.counts["LINE"])
    }

    @Test fun colorPorCapa_ySinColorEsPorCapa() {
        val d = read(doc(line(0.0, 0.0, 1.0, 0.0, "A") + line(0.0, 0.0, 1.0, 0.0, "A", 62, 256), tables = layers(layer("A", 5))))
        assertEquals(Aci.rgb(5), d.lines.rgb[0])
        assertEquals(Aci.rgb(5), d.lines.rgb[1])
    }

    @Test fun capaApagadaYCongelada_seLeenPeroQuedanMarcadas() {
        val d = read(doc(line(0.0, 0.0, 1.0, 0.0, "APAGADA") + line(0.0, 0.0, 1.0, 0.0, "CONGELADA") + line(0.0, 0.0, 1.0, 0.0, "NUEVA"),
            tables = layers(layer("APAGADA", -2), layer("CONGELADA", 4, flags = 1))))
        assertEquals(3, d.lines.count)
        val by = d.layers.associateBy { it.name }
        assertTrue(by["APAGADA"]!!.off); assertFalse(by["APAGADA"]!!.frozen)
        assertEquals(Aci.rgb(2), by["APAGADA"]!!.rgb) // el color es el valor absoluto
        assertTrue(by["CONGELADA"]!!.frozen)
        // Una capa que no está en la tabla se crea (blanca/negra, prendida).
        assertFalse(by["NUEVA"]!!.off)
        assertEquals(Aci.rgb(7), by["NUEVA"]!!.rgb)
        assertEquals(1, by["NUEVA"]!!.count)
    }

    @Test fun lwpolyline_cerradaRepiteElPrimerPunto() {
        val d = read(doc(g(0, "LWPOLYLINE", 8, "0", 90, 3, 70, 1, 10, 0.0, 20, 0.0, 10, 4.0, 20, 0.0, 10, 4.0, 20, 3.0)))
        assertEquals(listOf(P(0.0, 0.0), P(4.0, 0.0), P(4.0, 3.0), P(0.0, 0.0)), d.lines.pts(0))
    }

    @Test fun lwpolyline_conBulge_esUnArco() {
        // De (0,0) a (2,0) con bulge 1: media vuelta contra el reloj, pasa por (1,-1).
        val d = read(doc(g(0, "LWPOLYLINE", 8, "0", 90, 2, 70, 0, 10, 0.0, 20, 0.0, 42, 1.0, 10, 2.0, 20, 0.0)))
        val p = d.lines.pts(0)
        assertTrue(p.size > 8)
        assertP(P(0.0, 0.0), p.first()); assertP(P(2.0, 0.0), p.last())
        for (q in p) assertEquals(1.0, hypot(q.x - 1, q.y), 1e-9)
        assertTrue(p.any { near(it, P(1.0, -1.0), 0.02) })
        assertTrue(p.all { it.y <= 1e-9 })
    }

    @Test fun polyline2d_conVerticesYBulge_y3d() {
        val pl = g(0, "POLYLINE", 8, "0", 66, 1, 10, 0.0, 20, 0.0, 30, 0.0, 70, 0) +
            g(0, "VERTEX", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 42, -1.0) + g(0, "VERTEX", 8, "0", 10, 2.0, 20, 0.0, 30, 0.0) +
            g(0, "VERTEX", 8, "0", 10, 2.0, 20, 5.0, 30, 0.0) + g(0, "SEQEND", 8, "0")
        val p3 = g(0, "POLYLINE", 8, "0", 66, 1, 10, 0.0, 20, 0.0, 30, 0.0, 70, 8 + 1) +
            g(0, "VERTEX", 8, "0", 10, 0.0, 20, 0.0, 30, 7.0, 70, 32) + g(0, "VERTEX", 8, "0", 10, 1.0, 20, 1.0, 30, 8.0, 70, 32) +
            g(0, "SEQEND", 8, "0")
        val d = read(doc(pl + p3))
        assertEquals(2, d.lines.count)
        val a = d.lines.pts(0)
        // Bulge −1: media vuelta en el sentido del reloj, por arriba (pasa por (1,1)); luego recto hasta (2,5).
        assertTrue(a.any { near(it, P(1.0, 1.0), 0.02) })
        assertP(P(2.0, 5.0), a.last())
        assertEquals(listOf(P(0.0, 0.0), P(1.0, 1.0), P(0.0, 0.0)), d.lines.pts(1))
        assertEquals(2, d.info.counts["POLYLINE"])
        assertNull(d.info.counts["VERTEX"])
    }

    @Test fun polyline_ajustadaASpline_noDibujaLosPuntosDeControl() {
        val p = g(0, "POLYLINE", 8, "0", 66, 1, 70, 4) +
            g(0, "VERTEX", 8, "0", 10, 0.0, 20, 9.0, 70, 16) + // punto de control: no se dibuja
            g(0, "VERTEX", 8, "0", 10, 0.0, 20, 0.0, 70, 8) + g(0, "VERTEX", 8, "0", 10, 1.0, 20, 0.0, 70, 8) + g(0, "SEQEND")
        assertEquals(listOf(P(0.0, 0.0), P(1.0, 0.0)), read(doc(p)).lines.pts(0))
    }

    @Test fun arc_yCircle() {
        val d = read(doc(g(0, "ARC", 8, "0", 10, 10.0, 20, 0.0, 30, 0.0, 40, 5.0, 50, 0.0, 51, 90.0) +
            g(0, "CIRCLE", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 40, 2.0)))
        val arc = d.lines.pts(0)
        assertP(P(15.0, 0.0), arc.first()); assertP(P(10.0, 5.0), arc.last())
        for (q in arc) assertEquals(5.0, hypot(q.x - 10, q.y), 1e-9)
        assertTrue(arc.all { it.x >= 10 - 1e-9 && it.y >= -1e-9 }) // contra el reloj: el primer cuadrante
        val c = d.lines.pts(1)
        assertP(c.first(), c.last())
        for (q in c) assertEquals(2.0, hypot(q.x, q.y), 1e-9)
        assertTrue(c.size >= 16)
    }

    @Test fun arc_queCruzaCero_yTolerancia() {
        // De 350° a 10°: 20 grados, cruzando el cero.
        val d = read(doc(g(0, "ARC", 8, "0", 10, 0.0, 20, 0.0, 40, 1000.0, 50, 350.0, 51, 10.0)))
        val p = d.lines.pts(0)
        assertTrue(p.all { it.x > 980 })
        // El error de la cuerda no pasa de 2 cm (unidades en metros).
        for (k in 1 until p.size) {
            val m = P((p[k].x + p[k - 1].x) / 2, (p[k].y + p[k - 1].y) / 2)
            assertTrue(1000 - hypot(m.x, m.y) <= 0.02 + 1e-9)
        }
    }

    @Test fun circle_conExtrusionNegativa_quedaEspejado() {
        // Extrusión (0,0,−1): la X del sistema del objeto es la −X del mundo.
        val d = read(doc(g(0, "CIRCLE", 8, "0", 10, 5.0, 20, 1.0, 30, 0.0, 40, 1.0, 210, 0.0, 220, 0.0, 230, -1.0) +
            g(0, "ARC", 8, "0", 10, 5.0, 20, 1.0, 30, 0.0, 40, 1.0, 50, 0.0, 51, 90.0, 210, 0.0, 220, 0.0, 230, -1.0)))
        for (q in d.lines.pts(0)) assertEquals(1.0, hypot(q.x + 5, q.y - 1), 1e-9)
        val a = d.lines.pts(1)
        assertP(P(-6.0, 1.0), a.first()); assertP(P(-5.0, 2.0), a.last())
    }

    @Test fun ellipse_completaYMedia() {
        val d = read(doc(g(0, "ELLIPSE", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 11, 2.0, 21, 0.0, 31, 0.0, 40, 0.5, 41, 0.0, 42, 2 * PI) +
            g(0, "ELLIPSE", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 11, 0.0, 21, 3.0, 31, 0.0, 40, 0.5, 41, 0.0, 42, PI)))
        val e = d.lines.pts(0)
        for (q in e) assertEquals(1.0, q.x * q.x / 4 + q.y * q.y, 1e-9)
        assertP(P(2.0, 0.0), e.first())
        assertTrue(e.any { near(it, P(0.0, 1.0), 0.05) })
        // Eje mayor hacia arriba (0,3), mitad: de (0,3) a (0,−3) por la izquierda (x = −1,5).
        val h = d.lines.pts(1)
        assertP(P(0.0, 3.0), h.first()); assertP(P(0.0, -3.0), h.last())
        assertTrue(h.any { near(it, P(-1.5, 0.0), 0.05) })
    }

    @Test fun spline_cuadraticaConNudos_yDePuntosDeAjuste() {
        // Bézier cuadrática (0,0) (1,2) (2,0): en t = ½ pasa por (1,1).
        val s = g(0, "SPLINE", 8, "0", 70, 8, 71, 2, 72, 6, 73, 3, 74, 0, 40, 0.0, 40, 0.0, 40, 0.0, 40, 1.0, 40, 1.0, 40, 1.0,
            10, 0.0, 20, 0.0, 30, 0.0, 10, 1.0, 20, 2.0, 30, 0.0, 10, 2.0, 20, 0.0, 30, 0.0)
        val f = g(0, "SPLINE", 8, "0", 70, 8, 71, 3, 72, 0, 73, 0, 74, 3, 11, 0.0, 21, 0.0, 31, 0.0, 11, 5.0, 21, 5.0, 31, 0.0, 11, 10.0, 21, 0.0, 31, 0.0)
        val d = read(doc(s + f))
        val p = d.lines.pts(0)
        assertP(P(0.0, 0.0), p.first()); assertP(P(2.0, 0.0), p.last())
        assertTrue(p.any { near(it, P(1.0, 1.0), 1e-9) })
        assertTrue(p.all { it.y <= 1.0 + 1e-9 })
        // Solo puntos de ajuste: pasa por ellos.
        val q = d.lines.pts(1)
        assertP(P(0.0, 0.0), q.first()); assertP(P(10.0, 0.0), q.last()); assertTrue(q.any { near(it, P(5.0, 5.0)) })
    }

    @Test fun point() {
        val d = read(doc(g(0, "POINT", 8, "PTOS", 10, 7.5, 20, -2.0, 30, 100.0)))
        assertEquals(1, d.points.count)
        assertEquals(P(7.5, -2.0), d.points.at(0))
        assertEquals("PTOS", d.layers[d.points.layer[0]].name)
    }

    @Test fun text_conCodigosYAlineacion() {
        val d = read(doc(g(0, "TEXT", 8, "0", 10, 1.0, 20, 2.0, 30, 0.0, 40, 0.5, 1, "K0+100 %%c0.30 45%%d %%p0.01 %%uSub%%u 100%%%", 50, 30.0) +
            g(0, "TEXT", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 40, 1.0, 1, "Centro", 72, 1, 11, 9.0, 21, 9.0, 31, 0.0, 73, 2)))
        val t = d.texts[0]
        assertEquals("K0+100 Ø0.30 45° ±0.01 Sub 100%", t.s)
        assertEquals(1.0, t.x, 0.0); assertEquals(2.0, t.y, 0.0); assertEquals(0.5, t.h, 0.0); assertEquals(30.0, t.rot, 1e-9)
        assertEquals(0, t.ha); assertEquals(0, t.va)
        // Con alineación, el punto es el segundo (11).
        val c = d.texts[1]
        assertEquals(9.0, c.x, 0.0); assertEquals(9.0, c.y, 0.0); assertEquals(1, c.ha); assertEquals(2, c.va)
    }

    @Test fun mtext_textoPlanoSinFormatos() {
        val d = read(doc(g(0, "MTEXT", 8, "0", 10, 3.0, 20, 4.0, 30, 0.0, 40, 2.5, 71, 5,
            3, "{\\fArial|b1|i0|c0|p34;Calle 26}\\PAnden \\H0.7x;nuevo\\~a ", 1, "\\S1/2; \\C1;rojo \\{x\\} \\\\ \\U+00F1", 50, PI / 2)))
        val t = d.texts.single()
        assertEquals("Calle 26\nAnden nuevo a 1/2 rojo {x} \\ ñ", t.s)
        assertEquals(90.0, t.rot, 1e-9) // MTEXT trae el giro en radianes
        assertEquals(1, t.ha); assertEquals(2, t.va) // 5 = centro en el medio
        assertEquals(2.5, t.h, 0.0)
    }

    @Test fun mtext_direccionPorVector() {
        val d = read(doc(g(0, "MTEXT", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 40, 1.0, 1, "x", 11, 0.0, 21, -1.0, 31, 0.0)))
        assertEquals(-90.0, d.texts.single().rot, 1e-9)
    }

    // ---------- bloques ----------

    @Test fun insert_conEscalaGiroYPuntoBase() {
        val blk = block("B", line(0.0, 0.0, 1.0, 0.0), bx = 0.0, by = 0.0)
        // En (10,10), escala 2, girado 90°: la línea va de (10,10) a (10,12).
        val d = read(doc(g(0, "INSERT", 8, "0", 2, "B", 10, 10.0, 20, 10.0, 30, 0.0, 41, 2.0, 42, 2.0, 50, 90.0), blocks = blk))
        val p = d.lines.pts(0)
        assertP(P(10.0, 10.0), p[0]); assertP(P(10.0, 12.0), p[1])
        assertEquals(1, d.info.counts["INSERT"])
    }

    @Test fun insert_puntoBaseDelBloque() {
        val blk = block("B", line(5.0, 5.0, 6.0, 5.0), bx = 5.0, by = 5.0)
        val p = read(doc(g(0, "INSERT", 8, "0", 2, "B", 10, 100.0, 20, 0.0), blocks = blk)).lines.pts(0)
        assertP(P(100.0, 0.0), p[0]); assertP(P(101.0, 0.0), p[1])
    }

    @Test fun insert_espejadoConEscalaNegativa() {
        val blk = block("B", g(0, "ARC", 8, "0", 10, 0.0, 20, 0.0, 40, 1.0, 50, 0.0, 51, 90.0))
        val p = read(doc(g(0, "INSERT", 8, "0", 2, "B", 10, 0.0, 20, 0.0, 41, -1.0, 42, 1.0), blocks = blk)).lines.pts(0)
        assertP(P(-1.0, 0.0), p.first()); assertP(P(0.0, 1.0), p.last())
    }

    @Test fun bloquesAnidados_capaCeroYColorPorBloque() {
        // B: una línea en la capa 0 por bloque; A: inserta B en (1,0) (también por bloque, así pasa el color de afuera) y una línea
        // en la capa «PROPIA» por capa.
        val b = block("B", line(0.0, 0.0, 1.0, 0.0, "0", 62, 0))
        val a = block("A", g(0, "INSERT", 8, "0", 62, 0, 2, "B", 10, 1.0, 20, 0.0) + line(0.0, 0.0, 0.0, 1.0, "PROPIA"))
        val d = read(doc(g(0, "INSERT", 8, "ARBOLES", 62, 1, 2, "A", 10, 100.0, 20, 100.0), blocks = b + a,
            tables = layers(layer("ARBOLES", 3), layer("PROPIA", 5))))
        assertEquals(2, d.lines.count)
        val byLay = (0 until d.lines.count).associateBy { d.layers[d.lines.layer[it]].name }
        val inB = byLay["ARBOLES"]!! // la capa 0 toma la del INSERT
        assertP(P(101.0, 100.0), d.lines.pts(inB)[0]); assertP(P(102.0, 100.0), d.lines.pts(inB)[1])
        assertEquals(Aci.rgb(1), d.lines.rgb[inB]) // por bloque: el color del INSERT
        assertEquals(Aci.rgb(5), d.lines.rgb[byLay["PROPIA"]!!])
    }

    @Test fun minsert_arregloDeFilasYColumnas() {
        val blk = block("P", g(0, "POINT", 8, "0", 10, 0.0, 20, 0.0))
        val d = read(doc(g(0, "INSERT", 8, "0", 2, "P", 10, 0.0, 20, 0.0, 70, 3, 71, 2, 44, 10.0, 45, 5.0), blocks = blk))
        assertEquals(6, d.points.count)
        val all = (0 until 6).map { d.points.at(it) }.toSet()
        assertEquals(setOf(P(0.0, 0.0), P(10.0, 0.0), P(20.0, 0.0), P(0.0, 5.0), P(10.0, 5.0), P(20.0, 5.0)), all)
    }

    @Test fun bloqueQueSeInsertaASiMismo_noSeCuelga() {
        val a = block("A", line(0.0, 0.0, 1.0, 0.0) + g(0, "INSERT", 8, "0", 2, "A", 10, 1.0, 20, 0.0))
        val d = read(doc(g(0, "INSERT", 8, "0", 2, "A", 10, 0.0, 20, 0.0), blocks = a), DxfLimits(maxDepth = 8))
        assertTrue(d.lines.count in 1..9)
        assertTrue(d.info.warnings.any { it.contains("anidad", ignoreCase = true) })
    }

    @Test fun bloqueQueNoExiste_yReferenciaExterna() {
        val x = block("BASE_IDU", "", flags = 4)
        val d = read(doc(g(0, "INSERT", 8, "0", 2, "NOEXISTE", 10, 0.0, 20, 0.0) + g(0, "INSERT", 8, "0", 2, "BASE_IDU", 10, 0.0, 20, 0.0), blocks = x))
        assertEquals(0, d.lines.count)
        assertTrue(d.info.warnings.any { it.contains("BASE_IDU") && it.contains("referencia", ignoreCase = true) })
    }

    @Test fun atributosDelInsert_comoTexto() {
        val blk = block("B", g(0, "ATTDEF", 8, "0", 10, 0.0, 20, 0.0, 40, 1.0, 1, "def", 2, "TAG", 70, 0))
        val ins = g(0, "INSERT", 8, "0", 66, 1, 2, "B", 10, 5.0, 20, 5.0) +
            g(0, "ATTRIB", 8, "0", 10, 5.0, 20, 6.0, 40, 1.0, 1, "POSTE 12", 2, "TAG", 70, 0) +
            g(0, "ATTRIB", 8, "0", 10, 5.0, 20, 6.0, 40, 1.0, 1, "oculto", 2, "TAG2", 70, 1) + g(0, "SEQEND", 8, "0")
        val d = read(doc(ins, blocks = blk))
        assertEquals(listOf("POSTE 12"), d.texts.map { it.s })
    }

    @Test fun dimension_dibujaSuBloque() {
        val blk = block("*D1", line(0.0, 0.0, 5.0, 0.0) + g(0, "MTEXT", 8, "0", 10, 2.5, 20, 0.5, 40, 0.25, 1, "5.00"), flags = 1)
        val d = read(doc(g(0, "DIMENSION", 8, "COTAS", 2, "*D1", 10, 5.0, 20, 0.0, 70, 32), blocks = blk, tables = layers(layer("COTAS", 4))))
        assertEquals(1, d.lines.count); assertEquals("5.00", d.texts.single().s)
        assertEquals("COTAS", d.layers[d.lines.layer[0]].name)
    }

    // ---------- contornos ----------

    @Test fun solid_contornoEnOrden1243() {
        val d = read(doc(g(0, "SOLID", 8, "0", 10, 0.0, 20, 0.0, 11, 1.0, 21, 0.0, 12, 0.0, 22, 1.0, 13, 1.0, 23, 1.0)))
        assertEquals(listOf(P(0.0, 0.0), P(1.0, 0.0), P(1.0, 1.0), P(0.0, 1.0), P(0.0, 0.0)), d.lines.pts(0))
    }

    @Test fun hatch_contornoDePolilineaYDeBordes() {
        val h = g(0, "HATCH", 8, "RELLENO", 10, 0.0, 20, 0.0, 30, 0.0, 2, "SOLID", 70, 1, 71, 0, 91, 2,
            // camino 1: polilínea cerrada (bit 2)
            92, 2, 72, 0, 73, 1, 93, 3, 10, 0.0, 20, 0.0, 10, 4.0, 20, 0.0, 10, 4.0, 20, 4.0, 97, 0,
            // camino 2: bordes (una línea y un arco)
            92, 1, 93, 2, 72, 1, 10, 10.0, 20, 0.0, 11, 12.0, 21, 0.0, 72, 2, 10, 11.0, 20, 0.0, 40, 1.0, 50, 0.0, 51, 180.0, 73, 1, 97, 0,
            75, 0, 76, 1, 98, 1, 10, 1.0, 20, 1.0)
        val d = read(doc(h))
        assertEquals(2, d.lines.count)
        assertEquals(listOf(P(0.0, 0.0), P(4.0, 0.0), P(4.0, 4.0), P(0.0, 0.0)), d.lines.pts(0))
        val b = d.lines.pts(1)
        assertP(P(10.0, 0.0), b.first())
        assertTrue(b.any { near(it, P(11.0, 1.0), 0.01) })
        // El punto semilla (98) no es parte del contorno.
        assertFalse(b.any { near(it, P(1.0, 1.0)) })
        assertEquals(1, d.info.counts["HATCH"])
    }

    @Test(timeout = 10_000) fun hatch_conteoDeReferenciasDañado_noSeQuedaDandoVueltas() {
        // Auditoría 2026-12-14 (hallazgo 5): un 97 con basura daba 2.000 millones de vueltas por contorno.
        val caminos = (1..200).flatMap { listOf(92, 0, 93, 0, 97, 9_999_999_999.0) }.toTypedArray()
        val h = g(0, "HATCH", 8, "RELLENO", 2, "SOLID", 70, 1, 71, 0, 91, 200, *caminos, 75, 0)
        val d = read(doc(h + g(0, "LINE", 8, "0", 10, 0.0, 20, 0.0, 11, 5.0, 21, 0.0)))
        assertEquals(1, d.info.counts["LINE"])
    }

    @Test fun milesDeBloquesQueFaltan_seNombranPocos() {
        // Auditoría 2026-12-14 (hallazgo 16): un aviso por cada bloque que falta congelaba la ventana.
        val ins = (1..5_000).joinToString("") { g(0, "INSERT", 8, "0", 2, "*D$it", 10, 0.0, 20, 0.0) }
        val d = read(doc(ins))
        assertEquals(PlanBuilder.MAX_MISSING + 1, d.info.warnings.size)
        assertTrue(d.info.warnings.last().contains("4980"))
    }

    // ---------- lo que no va ----------

    @Test fun espacioPapelInvisiblesYDesconocidas_seCuentan() {
        val d = read(doc(line(0.0, 0.0, 1.0, 1.0, "0", 67, 1) + line(0.0, 0.0, 1.0, 1.0, "0", 60, 1) +
            g(0, "AECC_ALIGNMENT", 8, "0", 10, 0.0, 20, 0.0) + g(0, "AECC_ALIGNMENT", 8, "0") + g(0, "XLINE", 8, "0") + line(0.0, 0.0, 2.0, 2.0)))
        assertEquals(1, d.lines.count)
        assertEquals(2, d.info.skipped["AECC_ALIGNMENT"])
        assertEquals(1, d.info.skipped["XLINE"])
        assertEquals(1, d.info.paperSpace)
    }

    // ---------- encabezado, GEODATA y codificación ----------

    @Test fun encabezado_versionUnidadesYExtension() {
        val h = g(9, "\$ACADVER", 1, "AC1027", 9, "\$INSUNITS", 70, 6, 9, "\$EXTMIN", 10, 1.5, 20, 2.5, 30, 0.0, 9, "\$EXTMAX", 10, 10.0, 20, 20.0, 30, 0.0)
        val d = read(doc(line(0.0, 0.0, 1.0, 1.0), header = h))
        assertEquals("AC1027", d.info.version)
        assertEquals(6, d.info.insUnits)
        assertEquals(P(1.5, 2.5), d.info.extMin); assertEquals(P(10.0, 20.0), d.info.extMax)
    }

    @Test fun geodata_seLee() {
        val xml = "<?xml version=\"1.0\"?><Dictionary><ProjectedCoordinateSystem id=\"MAGNA.Columbia-Bogota\"><Name>MAGNA.Columbia-Bogota</Name>" +
            "</ProjectedCoordinateSystem>" + "x".repeat(300) + "<Alias id=\"3116\" type=\"CoordinateSystem\"><ObjectId>MAGNA.Columbia-Bogota</ObjectId></Alias></Dictionary>"
        val chunks = xml.chunked(255)
        val parts = chunks.withIndex().flatMap { (k, c) -> listOf(if (k == chunks.lastIndex) 301 else 303, c) }.toTypedArray()
        val geo = g(0, "GEODATA", 5, "40", 100, "AcDbGeoData", 90, 2, 70, 1, 10, 100.0, 20, 200.0, 30, 0.0, 11, 1000100.0, 21, 1000200.0, 31, 0.0,
            40, 1.0, 91, 6, 41, 1.0, 92, 6, 210, 0.0, 220, 0.0, 230, 1.0, 12, 0.0, 22, 1.0, 95, 1, 141, 1.0, 294, 0, 142, 0.0, 143, 0.0, *parts, 302, "", 93, 0)
        val d = read(doc(line(0.0, 0.0, 1.0, 1.0), objects = geo))
        val gd = d.geo!!
        assertEquals(1, gd.type)
        assertEquals(P(100.0, 200.0), gd.design); assertEquals(P(1_000_100.0, 1_000_200.0), gd.reference)
        assertEquals(1.0, gd.unitScale, 0.0); assertEquals(P(0.0, 1.0), gd.north)
        assertEquals(xml, gd.xml)
    }

    @Test fun codificacion_R12enWindows1252() {
        val h = g(9, "\$ACADVER", 1, "AC1009", 9, "\$DWGCODEPAGE", 3, "ANSI_1252")
        val text = doc(g(0, "TEXT", 8, "SEÑALES", 10, 0.0, 20, 0.0, 40, 1.0, 1, "Señal ñandú"), header = h)
        val d = readBytes(text.toByteArray(charset("windows-1252")))
        assertEquals("Señal ñandú", d.texts.single().s)
        assertEquals("SEÑALES", d.layers[d.texts.single().layer].name)
    }

    @Test fun codificacion_2007enAdelanteEsUtf8() {
        val h = g(9, "\$ACADVER", 1, "AC1027", 9, "\$DWGCODEPAGE", 3, "ANSI_1252")
        val d = readBytes(doc(g(0, "TEXT", 8, "0", 10, 0.0, 20, 0.0, 40, 1.0, 1, "Señal ñandú €"), header = h).toByteArray(Charsets.UTF_8))
        assertEquals("Señal ñandú €", d.texts.single().s)
    }

    @Test fun codificacion_escapesUnicodeDel2000() {
        val h = g(9, "\$ACADVER", 1, "AC1015", 9, "\$DWGCODEPAGE", 3, "ANSI_1252")
        assertEquals("Peñalosa", read(doc(g(0, "TEXT", 8, "0", 10, 0.0, 20, 0.0, 40, 1.0, 1, "Pe\\U+00F1alosa"), header = h)).texts.single().s)
    }

    @Test fun codificacion_sinEncabezado_adivina() {
        val body = doc(g(0, "TEXT", 8, "0", 10, 0.0, 20, 0.0, 40, 1.0, 1, "Señal"))
        assertEquals("Señal", readBytes(body.toByteArray(Charsets.UTF_8)).texts.single().s)
        assertEquals("Señal", readBytes(body.toByteArray(charset("windows-1252"))).texts.single().s)
    }

    @Test fun finesDeLineaWindowsYEspacios() {
        val crlf = doc(line(1.0, 2.0, 3.0, 4.0)).lines().joinToString("\r\n") { "  $it" }
        assertEquals(listOf(P(1.0, 2.0), P(3.0, 4.0)), read(crlf).lines.pts(0))
    }

    // ---------- dañados ----------

    @Test fun archivoCortado_devuelveLoLeidoYAvisa() {
        val full = doc((0 until 50).joinToString("") { line(it.toDouble(), 0.0, it + 1.0, 0.0) })
        val cut = full.substring(0, full.length / 2)
        val d = read(cut)
        assertTrue(d.lines.count in 10..30)
        assertTrue(d.info.truncated)
        assertTrue(d.info.warnings.any { it.contains("cortado", ignoreCase = true) || it.contains("incompleto", ignoreCase = true) })
    }

    @Test fun numerosDanados_noCierranLaApp() {
        val d = read(doc(g(0, "LINE", 8, "0", 10, "abc", 20, 0.0, 11, 1.0, 21, 1.0) + g(0, "CIRCLE", 8, "0", 10, 0.0, 20, 0.0, 40, "NaN") +
            g(0, "LWPOLYLINE", 8, "0", 90, 99999999, 10, 0.0) + g("x", "y") + line(0.0, 0.0, 5.0, 5.0)))
        assertTrue(d.lines.count >= 1)
        assertTrue(d.info.damaged >= 2)
    }

    @Test fun vacioDwgYBinario_explicanQueHacer() {
        val empty = runCatching { readBytes(ByteArray(0)) }.exceptionOrNull()
        assertTrue(empty is DxfError)
        val dwg = runCatching { readBytes("AC1032\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(200)) }.exceptionOrNull()
        assertTrue(dwg is DxfError)
        assertTrue(dwg!!.message!!.contains("DWG"))
        val bin = runCatching { readBytes("AutoCAD Binary DXF\r\n\u001a\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(100)) }.exceptionOrNull()
        assertTrue(bin is DxfError)
        assertTrue(bin!!.message!!.contains("binario", ignoreCase = true))
        val txt = runCatching { read("Hola, esto no es un plano\nnada\n") }.exceptionOrNull()
        assertTrue(txt is DxfError)
    }

    // ---------- límites ----------

    @Test fun limiteDeEntidades_avisaYSigueHastaElGeodata() {
        val many = (0 until 100).joinToString("") { line(it.toDouble(), 0.0, it + 1.0, 0.0) }
        val geo = g(0, "GEODATA", 90, 2, 70, 1, 10, 0.0, 20, 0.0, 11, 5.0, 21, 6.0, 40, 1.0, 12, 0.0, 22, 1.0, 301, "<x/>")
        val d = read(doc(many, objects = geo), DxfLimits(maxEntities = 10))
        assertEquals(10, d.lines.count)
        assertEquals(90, d.info.leftOut)
        assertNotNull(d.info.limit)
        assertNotNull(d.geo)
    }

    @Test fun limiteDeVertices() {
        val pl = g(0, "LWPOLYLINE", 8, "0", 90, 50, 70, 0) + (0 until 50).joinToString("") { g(10, it.toDouble(), 20, 0.0) }
        val d = read(doc(pl + pl + pl), DxfLimits(maxVertices = 120))
        assertEquals(2, d.lines.count)
        assertNotNull(d.info.limit)
    }

    @Test fun limiteDeTamano() {
        val many = doc((0 until 1000).joinToString("") { line(it.toDouble(), 0.0, it + 1.0, 0.0) })
        val d = read(many, DxfLimits(maxBytes = many.length / 4L))
        assertTrue(d.lines.count in 1..400)
        assertNotNull(d.info.limit)
    }

    // ---------- archivos dañados que congelaban la lectura (auditoría 2026-12-13, n.º 5) ----------

    /** Un arco con el ángulo inicial en 1E20: sumar vueltas no terminaba nunca. 1E20 es 280° (resto de 360): de 280° a 10°. */
    @Test(timeout = 10_000) fun arco_conAnguloAbsurdo_noSeCuelga() {
        val d = read(doc(g(0, "ARC", 8, "0", 10, 0.0, 20, 0.0, 40, 1.0, 50, "1E20", 51, 10.0)))
        val p = d.lines.pts(0)
        assertP(P(cos(Math.toRadians(280.0)), sin(Math.toRadians(280.0))), p.first(), 1e-6)
        assertP(P(cos(Math.toRadians(10.0)), sin(Math.toRadians(10.0))), p.last(), 1e-6)
        assertTrue(p.all { it.x > 0 }) // 90° por la derecha, no la vuelta larga
    }

    /** Lo mismo en la elipse y en los bordes de un sombreado (arco y elipse). */
    @Test(timeout = 10_000) fun elipseYSombreado_conAnguloAbsurdo_noSeCuelgan() {
        val e = g(0, "ELLIPSE", 8, "0", 10, 0.0, 20, 0.0, 11, 2.0, 21, 0.0, 40, 0.5, 41, "1E20", 42, 1.0)
        val h = g(0, "HATCH", 8, "0", 2, "SOLID", 70, 1, 71, 0, 91, 1, 92, 1, 93, 2,
            72, 2, 10, 0.0, 20, 0.0, 40, 1.0, 50, "1E20", 51, 10.0, 73, 1,
            72, 3, 10, 0.0, 20, 0.0, 11, 2.0, 21, 0.0, 40, 0.5, 50, "1E20", 51, 10.0, 73, 1, 97, 0)
        val d = read(doc(e + h))
        assertEquals(2, d.lines.count)
        assertEquals(0, d.info.damaged)
    }

    /** El barrido: igual inicio y fin (o una vuelta exacta) es la vuelta completa; más de una vuelta cuenta lo que sobra. */
    @Test fun barrido_vueltaCompletaYResto() {
        val full = read(doc(g(0, "ARC", 8, "0", 10, 0.0, 20, 0.0, 40, 1.0, 50, 30.0, 51, 30.0))).lines.pts(0)
        assertP(full.first(), full.last())
        assertTrue(full.any { near(it, P(-1.0, 0.0), 0.02) })
        val more = read(doc(g(0, "ARC", 8, "0", 10, 0.0, 20, 0.0, 40, 1.0, 50, 0.0, 51, 450.0))).lines.pts(0)
        assertP(P(0.0, 1.0), more.last(), 1e-9)
        assertTrue(more.all { it.x >= -1e-9 && it.y >= -1e-9 }) // solo el primer cuadrante
        // La elipse completa escrita como 0 a 2π sigue completa.
        val el = read(doc(g(0, "ELLIPSE", 8, "0", 10, 0.0, 20, 0.0, 11, 2.0, 21, 0.0, 40, 0.5, 41, 0.0, 42, 2 * PI))).lines.pts(0)
        assertP(el.first(), el.last()); assertTrue(el.any { near(it, P(-2.0, 0.0), 1e-9) })
    }

    /** Una curva de grado absurdo (más de 25) se dibuja por sus puntos de control: el cálculo crece con el cuadrado del grado. */
    @Test fun spline_deGradoAbsurdo_usaLosPuntosDeControl() {
        val deg = 26
        val nc = deg + 1
        val knots = List(nc + deg + 1) { if (it < nc) 0.0 else 1.0 }
        val ctl = List(nc) { P(it.toDouble(), if (it % 2 == 0) 0.0 else 1.0) }
        val s = g(0, "SPLINE", 8, "0", 70, 8, 71, deg, 72, knots.size, 73, nc, 74, 0) +
            knots.joinToString("") { g(40, it) } + ctl.joinToString("") { g(10, it.x, 20, it.y, 30, 0.0) }
        assertEquals(ctl, read(doc(s)).lines.pts(0))
        // Grado 0 (inválido): también por los puntos de control, como antes.
        val z = g(0, "SPLINE", 8, "0", 70, 8, 71, 0, 72, 0, 73, 2, 74, 0, 10, 0.0, 20, 0.0, 30, 0.0, 10, 1.0, 20, 1.0, 30, 0.0)
        assertEquals(listOf(P(0.0, 0.0), P(1.0, 1.0)), read(doc(z)).lines.pts(0))
    }

    /** Miles de inserciones de un bloque que no existe dentro de otro bloque: cada una cuenta para el tope de los bloques. */
    @Test fun insercionesDeBloquesQueFaltan_cuentanParaElTope() {
        val b = block("B", (0 until 200).joinToString("") { g(0, "INSERT", 8, "0", 2, "NOEXISTE", 10, 0.0, 20, 0.0) })
        val a = block("A", (0 until 200).joinToString("") { g(0, "INSERT", 8, "0", 2, "B", 10, 0.0, 20, 0.0) })
        val d = read(doc(g(0, "INSERT", 8, "0", 2, "A", 10, 0.0, 20, 0.0), blocks = b + a), DxfLimits(maxEntities = 10))
        assertNotNull(d.info.limit)
        assertTrue(d.info.limit!!, d.info.limit!!.contains("repiten"))
    }

    /**
     * Dentro de los bloques solo se contaban los vértices: un bloque con un millón de inserciones, textos o puntos cabe en 20 MB y
     * no en la memoria de un teléfono de 2 GB (auditoría 2026-12-13, n.º 14). Ahora todo cuenta contra el mismo tope.
     */
    @Test fun bloques_insercionesTextosYPuntosCuentanParaElTope() {
        val lim = DxfLimits(maxVertices = 100)
        fun top(name: String) = g(0, "INSERT", 8, "0", 2, name, 10, 0.0, 20, 0.0)
        val pts = block("PTS", (0 until 300).joinToString("") { g(0, "POINT", 8, "0", 10, it.toDouble(), 20, 0.0) })
        val txt = block("TXT", (0 until 300).joinToString("") { g(0, "TEXT", 8, "0", 10, it.toDouble(), 20, 0.0, 40, 1.0, 1, "t$it") })
        val one = block("UNO", g(0, "POINT", 8, "0", 10, 0.0, 20, 0.0))
        val ins = block("MUCHOS", (0 until 300).joinToString("") { g(0, "INSERT", 8, "0", 2, "UNO", 10, it.toDouble(), 20, 0.0) })
        for ((d, n) in listOf(read(doc(top("PTS"), blocks = pts), lim).let { it to it.points.count },
            read(doc(top("TXT"), blocks = txt), lim).let { it to it.texts.size },
            read(doc(top("MUCHOS"), blocks = one + ins), lim).let { it to it.points.count })) {
            assertTrue("salieron $n", n <= 100)
            assertNotNull(d.info.limit)
        }
        // Debajo del tope, todo sale como siempre.
        assertEquals(300, read(doc(top("PTS"), blocks = pts)).points.count)
        assertEquals(300, read(doc(top("MUCHOS"), blocks = one + ins)).points.count)
    }

    /** «Cancelar» detiene también el desarme de los bloques (un archivo chico con arreglos enormes no pasa por la lectura). */
    @Test(timeout = 10_000) fun cancelar_detieneLosBloques() {
        val p = block("P", g(0, "POINT", 8, "0", 10, 0.0, 20, 0.0))
        val a = block("A", g(0, "INSERT", 8, "0", 2, "P", 10, 0.0, 20, 0.0, 70, 1000, 71, 1000))
        val text = doc(g(0, "INSERT", 8, "0", 2, "A", 10, 0.0, 20, 0.0, 70, 1000, 71, 1000), blocks = p + a)
        val e = runCatching {
            DxfReader.read(text.toByteArray(Charsets.ISO_8859_1).inputStream(), cancelled = { true })
        }.exceptionOrNull()
        assertTrue("debía cancelarse: $e", e is kotlin.coroutines.cancellation.CancellationException)
    }
}
