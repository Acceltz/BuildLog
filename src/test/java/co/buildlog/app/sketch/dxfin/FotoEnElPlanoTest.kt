package co.buildlog.app.sketch.dxfin

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * La foto guardada al pasar al plano (0.24.0, revisión de la tarea 1): un relleno blanco es una tapa de fondo; «por bloque» dentro
 * de la foto es lo del objeto; el tipo de línea 32767 es «por capa»; y una foto que es solo un marcador (un recuadro y el nombre
 * técnico de la clase) no se pone.
 */
class FotoEnElPlanoTest {
    /** Una foto hecha a mano: comandos (tipo, datos) en little-endian, cada uno con su tamaño y relleno hasta 4. */
    private class Foto {
        private val cmds = ArrayList<Pair<Int, ByteArray>>()
        private fun bb(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
        fun rl(type: Int, v: Int) = apply { cmds += type to bb(4).putInt(v).array() }
        fun polygon(vararg xy: Double) = apply {
            val n = xy.size / 2
            val b = bb(4 + 24 * n).putInt(n)
            for (k in 0 until n) { b.putDouble(xy[2 * k]); b.putDouble(xy[2 * k + 1]); b.putDouble(0.0) }
            cmds += 7 to b.array()
        }
        fun polyline(vararg xy: Double) = apply {
            val n = xy.size / 2
            val b = bb(4 + 24 * n).putInt(n)
            for (k in 0 until n) { b.putDouble(xy[2 * k]); b.putDouble(xy[2 * k + 1]); b.putDouble(0.0) }
            cmds += 6 to b.array()
        }
        fun text(x: Double, y: Double, h: Double, s: String) = apply {
            val t = (s + "\u0000").toByteArray(Charsets.UTF_16LE)
            val pad = (4 - (72 + 24 + t.size) % 4) % 4
            val b = bb(72 + 24 + t.size + pad)
            for (v in doubleArrayOf(x, y, 0.0, 0.0, 0.0, 1.0, 1.0, 0.0, 0.0, h, 1.0, 0.0)) b.putDouble(v)
            b.put(t)
            cmds += 36 to b.array()
        }
        fun bytes(): ByteArray {
            val body = cmds.sumOf { 8 + it.second.size }
            val b = bb(8 + body).putInt(8 + body).putInt(cmds.size)
            for ((type, data) in cmds) { b.putInt(8 + data.size); b.putInt(type); b.put(data) }
            return b.array()
        }
    }

    private class B : PlanBuilder(DxfLimits(), { false }) {
        fun done() = build("AC1032", "UTF-8", 6, null, null, false, null)
    }

    private fun draw(f: ByteArray, col: Int = BYLAYER, st: Int = RAW_BYLAYER): Pair<Int, DxfDrawing> {
        val b = B()
        val n = b.proxy(b.scratch, f, 0, f.size, Xf.ID, 0, col, st, 1.0, null, null, false)
        b.flush()
        return n to b.done()
    }

    @Test fun rellenoBlanco_esTapaDeFondo_yElDeColorNo() {
        val f = Foto().rl(20, 1).rl(22, 0xC2FFFFFF.toInt()).polygon(0.0, 0.0, 4.0, 0.0, 4.0, 2.0)
            .rl(22, 0xC2FF0000.toInt()).polygon(5.0, 0.0, 6.0, 0.0, 6.0, 1.0).bytes()
        val d = draw(f).second
        assertEquals(2, d.lines.count)
        assertTrue(LineStyle.has(d.lines.style(0), LineStyle.WIPEOUT))
        assertTrue(LineStyle.has(d.lines.style(1), LineStyle.FILL))
        assertFalse(LineStyle.has(d.lines.style(1), LineStyle.WIPEOUT))
    }

    /**
     * Revisión final: el 7 de AutoCAD (C3 000007, la punta de la flecha de una nota) relleno es un relleno que se ve, no una tapa;
     * solo el blanco de color verdadero (C2 FFFFFF) lo es. Tampoco el 7 por número de color (comando 14).
     */
    @Test fun relleno7DeAutocad_esRellenoNormal_yElBlancoVerdaderoEsTapa() {
        val f = Foto().rl(20, 1).rl(22, 0xC3000007.toInt()).polygon(0.0, 0.0, 1.0, 0.0, 0.5, 1.0)
            .rl(22, 0xC2FFFFFF.toInt()).polygon(2.0, 0.0, 6.0, 0.0, 6.0, 2.0)
            .rl(14, 7).polygon(7.0, 0.0, 8.0, 0.0, 7.5, 1.0)
            .rl(22, 0xC2FFFFFF.toInt()).rl(22, 0xC3000007.toInt()).polygon(9.0, 0.0, 10.0, 0.0, 9.5, 1.0).bytes()
        val d = draw(f).second
        assertEquals(4, d.lines.count)
        val tapa = (0 until 4).map { LineStyle.has(d.lines.style(it), LineStyle.WIPEOUT) }
        assertEquals(listOf(false, true, false, false), tapa)
        assertTrue((0 until 4).all { LineStyle.has(d.lines.style(it), LineStyle.FILL) })
        assertEquals(0xFFFFFF, d.lines.rgb[0])
    }

    @Test fun porBloque_dentroDeLaFoto_esLoDelObjeto() {
        // El objeto es rojo, con grosor 0,50 mm; la foto pide «por bloque» en color y grosor.
        val f = Foto().rl(22, 0xC1000000.toInt()).rl(23, -2).polyline(0.0, 0.0, 1.0, 0.0).bytes()
        val d = draw(f, col = 0xFF0000, st = LineStyle.of(LT_BYLAYER, 50)).second
        assertEquals(0xFF0000, d.lines.rgb[0])
        assertEquals(50, LineStyle.lw(d.lines.style(0)))
    }

    @Test fun tipoDeLinea32767_esPorCapa() {
        val b = B()
        val dash = b.linetype("TRAZOS", doubleArrayOf(1.0, -0.5))
        // La capa 0 tiene trazos; el objeto es continuo; la foto pide «por capa».
        b.layers[b.layer("0")].lt = dash
        val f = Foto().rl(18, ProxyGraphics.LT_BYLAYER_INDEX).polyline(0.0, 0.0, 1.0, 0.0).bytes()
        b.proxy(b.scratch, f, 0, f.size, Xf.ID, 0, BYLAYER, LineStyle.of(0, LW_BYLAYER), 1.0, null, null, false)
        b.flush()
        val d = b.done()
        assertEquals("TRAZOS", d.linetype(d.lines.style(0))?.name)
    }

    @Test fun fotoQueEsSoloUnMarcador_noSePone() {
        val f = Foto().polyline(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0, 0.0, 0.0).text(0.1, 0.1, 0.2, "AcDbMLeader").bytes()
        val (n, d) = draw(f)
        assertEquals(0, n)
        assertTrue(d.isEmpty)
        // Como lo escribe AutoCAD en los planos reales: con la clase entre paréntesis (revisión final 0.24.0; antes salía de texto).
        for (name in listOf("AcDbMLeader (ACDB_MLEADER_CLASS)", "AcDbWipeout (WIPEOUT)")) {
            val (k, dk) = draw(Foto().polyline(0.0, 0.0, 1.0, 0.0, 1.0, 1.0).text(0.1, 0.1, 0.2, name).bytes())
            assertEquals(name, 0, k)
            assertTrue(name, dk.texts.none { it.s.startsWith("AcDb") })
        }
        // Una nota de verdad sí.
        val (n2, d2) = draw(Foto().polyline(0.0, 0.0, 1.0, 1.0).text(1.0, 1.0, 0.2, "Pozo 3").bytes())
        assertEquals(2, n2)
        assertEquals("Pozo 3", d2.texts.single().s)
    }
}
