package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.Box
import co.buildlog.app.sketch.HojaView
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.View2D
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.block
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.doc
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.g
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.layer
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.layers
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.line
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.read
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * Lo que el visor de planos no mostraba hasta la 0.27.0, con planos inventados: hojas con sus ventanas, imágenes pegadas, líneas con
 * ancho, letra angosta, notas repartidas en renglones, tapas negras y blancas, y un bloque enorme que ya no deja el plano vacío.
 */
class HojasTest {
    // ---------- hojas ----------
    private fun viewport(id: Int, cx: Double, cy: Double, w: Double, h: Double, vx: Double, vy: Double, vh: Double, vararg extra: Any) =
        g(0, "VIEWPORT", 67, 1, 8, "0", 10, cx, 20, cy, 40, w, 41, h, 68, id, 69, id, 12, vx, 22, vy, 16, 0.0, 26, 0.0, 36, 1.0,
            17, 0.0, 27, 0.0, 45, vh, *extra)
    private val main = viewport(1, 50.0, 40.0, 100.0, 80.0, 50.0, 40.0, 80.0)

    @Test fun hoja_suPapelYSuVentana_noVanAlModelo() {
        val d = read(doc(line(500.0, 400.0, 600.0, 400.0) + line(0.0, 0.0, 100.0, 0.0, "0", 67, 1) + main +
            viewport(2, 60.0, 50.0, 80.0, 40.0, 500.0, 400.0, 400.0)))
        assertEquals("en el modelo solo va lo del modelo", 1, d.lines.count)
        assertEquals(1, d.sheets.size)
        assertEquals(1, d.info.sheets)
        val h = d.sheets[0]
        assertEquals(1, h.paper.lines.count)
        assertEquals("la ventana del papel mismo no cuenta", 1, h.views.size)
        val v = h.views[0]
        assertTrue(v.on)
        assertEquals(0.1, v.fit.scale, 1e-12)
        val p = v.fit.map(P(600.0, 400.0))
        assertEquals(70.0, p.x, 1e-9); assertEquals(50.0, p.y, 1e-9)
        assertNull("ya se ve en Hojas: no falta", PlanMissing.of(d.info).item(PlanMissing.SHEETS))
    }

    @Test fun ventana_girada_apagadaYen3D() {
        val d = read(doc(line(0.0, 0.0, 1.0, 0.0) + main +
            viewport(2, 60.0, 50.0, 80.0, 40.0, 0.0, 0.0, 40.0, 51, 90.0) + viewport(3, 60.0, 50.0, 80.0, 40.0, 0.0, 0.0, 40.0, 90, 0x20000) +
            viewport(4, 60.0, 50.0, 80.0, 40.0, 0.0, 0.0, 40.0, 16, 1.0)))
        val v = d.sheets[0].views
        assertEquals(3, v.size)
        assertEquals("la que gira, prendida; la apagada no", listOf(true, false), v.take(2).map { it.on })
        assertEquals(90.0, kotlin.math.abs(v[0].fit.rotDeg), 1e-9)
    }

    @Test fun ventana_queNoCuadra_noTumbaElPlano() {
        val d = read(doc(line(0.0, 0.0, 1.0, 0.0) + line(0.0, 0.0, 9.0, 0.0, "0", 67, 1) + viewport(2, 60.0, 50.0, 0.0, 40.0, 0.0, 0.0, 40.0) +
            viewport(3, 60.0, 50.0, 80.0, 40.0, 0.0, 0.0, 0.0)))
        assertEquals(1, d.lines.count)
        assertEquals(0, d.sheets[0].views.size)
    }

    @Test fun planoConSoloHojas_seAbreConLaPrimera() {
        val d = read(doc(line(0.0, 0.0, 100.0, 0.0, "0", 67, 1) + main))
        assertTrue(d.isEmpty)
        val o = d.orSheet()
        assertFalse(o.isEmpty)
        assertEquals(listOf(P(0.0, 0.0), P(100.0, 0.0)), o.lines.pts(0))
        // Con algo en el modelo se queda como está.
        val m = read(doc(line(0.0, 0.0, 5.0, 0.0) + line(0.0, 0.0, 100.0, 0.0, "0", 67, 1)))
        assertSame(m, m.orSheet())
    }

    @Test fun hojaDeUnaPresentacionQueNoEstaActiva_vieneEnSuBloque() {
        val d = read(doc(line(0.0, 0.0, 1.0, 0.0), blocks = block("*Paper_Space0", line(0.0, 0.0, 7.0, 0.0) + line(0.0, 1.0, 7.0, 1.0))))
        assertEquals(1, d.lines.count)
        assertEquals(2, d.sheets.single().paper.lines.count)
    }

    /** 0.27.1: en una hoja que no estaba abierta al guardar, sus ventanas pueden venir sin número ni estado (68 y 69 en 0). */
    @Test fun ventanasDeUnaHojaNoAbierta_seVen() {
        fun vp(cx: Double, cy: Double, w: Double, h: Double, vx: Double, vy: Double, vh: Double, flags: Int) =
            g(0, "VIEWPORT", 67, 1, 8, "0", 10, cx, 20, cy, 40, w, 41, h, 68, 0, 69, 0, 12, vx, 22, vy, 16, 0.0, 26, 0.0, 36, 1.0, 45, vh, 90, flags)
        val d = read(doc(line(0.0, 0.0, 1.0, 0.0), blocks = block("*Paper_Space0", vp(50.0, 40.0, 100.0, 80.0, 50.0, 40.0, 80.0, 0) +
            vp(60.0, 50.0, 80.0, 40.0, 500.0, 400.0, 400.0, 0) + vp(60.0, 50.0, 80.0, 40.0, 500.0, 400.0, 400.0, 0x20000))))
        assertEquals("la primera es el papel; la última está apagada", listOf(true, false), d.sheets.single().views.map { it.on })
    }

    private class Sink : HojaSink {
        val clips = ArrayList<FloatArray?>(); val drawn = ArrayList<List<Float>>(); val pics = ArrayList<FloatArray>(); val wides = ArrayList<Float>(); var texts = 0
        override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) { drawn += pts.take(n) }
        override fun points(rgb: Int, pts: FloatArray, n: Int) {}
        override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) {}
        override fun wide(rgb: Int, px: Float, xy: FloatArray, n: Int, closed: Boolean) { wides += px }
        override fun pic(p: PicData, c: FloatArray) { pics += c.copyOf() }
        override fun clip(xy: FloatArray?) { clips += xy?.copyOf() }
        override fun texts(d: DxfDrawing, lines: PlanLines, v: View2D, fit: Fit, visible: BooleanArray) { texts++ }
    }

    @Test fun hojaDibujada_elModeloPorSuVentana_yEncimaElPapel() {
        val d = read(doc(line(500.0, 400.0, 600.0, 400.0) + line(0.0, 0.0, 100.0, 0.0, "0", 67, 1) + main +
            viewport(2, 60.0, 50.0, 80.0, 40.0, 500.0, 400.0, 400.0)))
        val s = Sink()
        // 10 píxeles por unidad de papel; la esquina de arriba a la izquierda es (0, 100).
        HojaLines(d, d.sheets[0], PlanLines.of(d)).draw(View2D(0.0, 100.0, 10.0, 0.0, 0.0, -10.0, 0.0, 0.0), 1200f, 1000f, BooleanArray(d.layers.size) { true }, s)
        assertEquals("abre y cierra el borde de la ventana", 2, s.clips.size)
        assertNotNull(s.clips[0]); assertNull(s.clips[1])
        assertEquals("los textos del modelo y los del papel", 2, s.texts)
        assertEquals(2, s.drawn.size)
        for ((want, got) in listOf(listOf(600f, 500f, 700f, 500f), listOf(0f, 1000f, 1000f, 1000f)).zip(s.drawn))
            assertArrayEquals(want.toFloatArray(), got.toFloatArray(), 0.6f)
    }

    @Test fun capaCongeladaSoloEnUnaVentana() {
        val lay = g(0, "TABLE", 2, "LAYER", 70, 1) + g(0, "LAYER", 5, "2A", 2, "COTAS", 70, 0, 62, 3, 6, "CONTINUOUS") + g(0, "ENDTAB")
        val d = read(doc(line(0.0, 0.0, 10.0, 0.0, "COTAS") + main + viewport(2, 50.0, 40.0, 50.0, 40.0, 0.0, 0.0, 40.0, 331, "2A") +
            viewport(3, 50.0, 40.0, 50.0, 40.0, 0.0, 0.0, 40.0), tables = lay))
        val v = d.sheets[0].views
        assertEquals("COTAS", d.layers[v[0].frozen.single()].name)
        assertEquals(0, v[1].frozen.size)
        val s = Sink()
        HojaLines(d, d.sheets[0], PlanLines.of(d)).draw(View2D(0.0, 100.0, 10.0, 0.0, 0.0, -10.0, 0.0, 0.0), 1200f, 1000f, BooleanArray(d.layers.size) { true }, s)
        assertEquals("se dibuja solo en la otra", 1, s.drawn.size)
    }

    // ---------- moverse por la hoja ----------
    @Test fun acercar_dejaElPuntoBajoLosDedos_yNoPierdeLaHoja() {
        val b = Box(0.0, 0.0, 420.0, 297.0)
        val a = HojaView.all(b, 1000, 2000); val fit = HojaView.fitScale(b, 1000, 2000)
        val v = a.moved(0f, 0f, 2f, 300f, 900f, 1000, 2000, b, fit)
        assertEquals(2 * a.ppu, v.ppu, 1e-9)
        fun under(h: HojaView) = P(h.cx + (300 - 500) / h.ppu, h.cy - (900 - 1000) / h.ppu)
        assertEquals(under(a).x, under(v).x, 1e-9); assertEquals(under(a).y, under(v).y, 1e-9)
        val far = v.moved(1e7f, -1e7f, 1f, 0f, 0f, 1000, 2000, b, fit)
        assertTrue(far.cx in b.x0..b.x1 && far.cy in b.y0..b.y1)
        assertEquals("no se aleja sin fin", fit * 0.8, a.moved(0f, 0f, 1e-6f, 0f, 0f, 1000, 2000, b, fit).ppu, 1e-9)
        assertEquals("ni se acerca sin fin", fit * HojaView.MAX_ZOOM, a.moved(0f, 0f, 1e6f, 0f, 0f, 1000, 2000, b, fit).ppu, 1e-6)
    }

    // ---------- imágenes pegadas ----------
    /** Un BMP de 24 bits de 2 × 2: arriba rojo y verde, abajo azul y blanco. */
    private fun bmp(): ByteArray = ByteBuffer.allocate(54 + 16).order(ByteOrder.LITTLE_ENDIAN).apply {
        put('B'.code.toByte()); put('M'.code.toByte()); putInt(70); putInt(0); putInt(54)
        putInt(40); putInt(2); putInt(2); putShort(1); putShort(24); putInt(0); putInt(16); putInt(0); putInt(0); putInt(0); putInt(0)
        put(byteArrayOf(-1, 0, 0, -1, -1, -1, 0, 0)); put(byteArrayOf(0, 0, -1, 0, -1, 0, 0, 0))
    }.array()

    /** El objeto pegado: esquinas y un archivo compuesto con [data] en el flujo «CONTENTS». */
    private fun ole(data: ByteArray, x0: Double, y0: Double, x1: Double, y1: Double): ByteArray {
        val sec = (data.size + 511) / 512
        val b = ByteBuffer.allocate(128 + 512 * (3 + sec)).order(ByteOrder.LITTLE_ENDIAN)
        var p = 2
        for (v in doubleArrayOf(x0, y1, 0.0, x1, y1, 0.0, x1, y0, 0.0, x0, y0, 0.0)) { b.putDouble(p, v); p += 8 }
        val h = 128
        b.putInt(h, 0xE011CFD0.toInt()); b.putInt(h + 4, 0xE11AB1A1.toInt())
        b.putShort(h + 30, 9); b.putShort(h + 32, 6); b.putInt(h + 44, 1); b.putInt(h + 48, 1); b.putInt(h + 56, 0)
        b.putInt(h + 60, -2); b.putInt(h + 68, -2)
        for (k in 0 until 109) b.putInt(h + 76 + 4 * k, if (k == 0) 0 else -1)
        val fat = h + 512
        for (k in 0 until 128) b.putInt(fat + 4 * k, when { k == 0 -> -3; k == 1 -> -2; k < 1 + sec -> k + 1; k == 1 + sec -> -2; else -> -1 })
        fun entry(at: Int, name: String, type: Int, start: Int, size: Int) {
            val n = name.toByteArray(Charsets.UTF_16LE)
            for ((k, c) in n.withIndex()) b.put(at + k, c)
            b.putShort(at + 64, (n.size + 2).toShort()); b.put(at + 66, type.toByte()); b.putInt(at + 116, start); b.putInt(at + 120, size)
        }
        entry(h + 1024, "Root Entry", 5, -2, 0); entry(h + 1024 + 128, "CONTENTS", 2, 2, data.size)
        for ((k, c) in data.withIndex()) b.put(h + 1536 + k, c)
        return b.array()
    }

    private fun oleDxf(b: ByteArray) = g(0, "OLE2FRAME", 8, "LOGOS", 70, 2, 3, "Imagen", 10, 0.0, 20, 5.0, 11, 10.0, 21, 0.0, 71, 2, 72, 0, 90, b.size) +
        b.toList().chunked(127).joinToString("") { g(310, it.joinToString("") { x -> "%02X".format(x) }) } + g(1, "OLE")

    @Test fun imagenPegada_seLeeConSusColoresYEnSuSitio() {
        val d = read(doc(oleDxf(ole(bmp(), 100.0, 200.0, 110.0, 205.0))))
        val p = d.pics.single()
        assertEquals("LOGOS", d.layers[p.layer].name)
        assertEquals(2, p.data.w); assertEquals(2, p.data.h)
        assertArrayEquals(intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), -1), p.data.px)
        assertArrayEquals(doubleArrayOf(100.0, 200.0, 10.0, 0.0, 0.0, 5.0), doubleArrayOf(p.ox, p.oy, p.ux, p.uy, p.vx, p.vy), 1e-9)
        assertFalse("un plano con solo una imagen no está vacío", d.isEmpty)
        assertNull(d.info.skipped["OLE2FRAME"])
        val s = Sink()
        PlanLines.of(d).draw(View2D(100.0, 205.0, 10.0, 0.0, 0.0, -10.0, 0.0, 0.0), Fit.ID, 100f, 50f, BooleanArray(d.layers.size) { true }, s)
        assertArrayEquals("arriba izq., arriba der., abajo der., abajo izq.", floatArrayOf(0f, 0f, 100f, 0f, 100f, 50f, 0f, 50f), s.pics.single(), 0.01f)
    }

    @Test fun imagenPegada_repetida_seGuardaUnaVez_yElRecorteLaRespeta() {
        val d = read(doc(oleDxf(ole(bmp(), 0.0, 0.0, 10.0, 5.0)) + oleDxf(ole(bmp(), 100.0, 0.0, 110.0, 5.0))))
        assertEquals(2, d.pics.size)
        assertSame(d.pics[0].data, d.pics[1].data)
        val c = PlanCut.cut(d, doubleArrayOf(-1.0, -1.0, 20.0, -1.0, 20.0, 20.0, -1.0, 20.0))
        assertEquals(0.0, c.pics.single().ox, 0.0)
    }

    @Test fun imagenPegada_danada_nuncaTumbaElPlano() {
        val good = ole(bmp(), 0.0, 0.0, 10.0, 5.0); val rnd = Random(27)
        repeat(1500) {
            val b = good.copyOf(if (it % 3 == 0) rnd.nextInt(1, good.size) else good.size)
            repeat(rnd.nextInt(1, 12)) { b[rnd.nextInt(b.size)] = rnd.nextInt().toByte() }
            OlePic.corners(b); OlePic.read(b)
        }
        val d = read(doc(oleDxf(ByteArray(900) { rnd.nextInt().toByte() }) + line(0.0, 0.0, 1.0, 0.0)))
        assertEquals(1, d.lines.count)
        assertEquals(1, d.info.skipped["OLE2FRAME"])
    }

    /** Una firma: la máscara en blanco y negro ([rops] 0) y encima los colores ([rops] 1), como las guarda Windows. */
    private fun signature(maskBits: Int, vararg rops: Int): ByteArray {
        val pal = 8; val mask = 40 + pal + 4; val col = 40 + 8
        val n = 108 + (80 + mask) + (80 + col) + 20
        val b = ByteBuffer.allocate(40 + n).order(ByteOrder.LITTLE_ENDIAN); val e = 40
        b.putInt(e, 1); b.putInt(e + 4, 108); b.putInt(e + 40, 0x464D4520)
        fun rec(at: Int, dib: Int, head: Int, rop: Int) { b.putInt(at, 81); b.putInt(at + 4, 80 + dib); b.putInt(at + 48, 80); b.putInt(at + 52, head); b.putInt(at + 56, 80 + head); b.putInt(at + 60, dib - head); b.putInt(at + 68, rop) }
        fun dib(at: Int, bpp: Int) { b.putInt(at, 40); b.putInt(at + 4, 2); b.putInt(at + 8, 1); b.putShort(at + 12, 1); b.putShort(at + 14, bpp.toShort()) }
        val m = e + 108; rec(m, mask, 40 + pal, rops[0]); dib(m + 80, 1); b.putInt(m + 124, 0xFFFFFF); b.put(m + 128, maskBits.toByte())
        val c = m + 80 + mask; rec(c, col, 40, rops[1]); dib(c + 80, 24); b.put(c + 120, 200.toByte()); for (k in 3..5) b.put(c + 120 + k, -1)
        val z = c + 80 + col; b.putInt(z, 14); b.putInt(z + 4, 20)
        return b.array()
    }

    @Test fun firma_conFondoTransparente_noSaleNegra() {
        // El primer punto es azul y se ve; el segundo es el fondo, transparente.
        for (s in listOf(signature(0x80, 0xEE0086, 0x8800C6), signature(0x40, 0x8800C6, 0xEE0086))) {
            val p = OlePic.read(ole(s, 0.0, 0.0, 10.0, 5.0))!!
            assertEquals(2, p.w)
            assertEquals(0xFF0000C8.toInt(), p.px[0])
            assertEquals("transparente", 0, p.px[1] ushr 24)
        }
    }

    /** 0.27.1: un logo con la transparencia en cada punto (AlphaBlend). */
    @Test fun logo_conAlphaBlend_noSaleNegro() {
        val b = ByteBuffer.allocate(40 + 108 + 148 + 20).order(ByteOrder.LITTLE_ENDIAN); val e = 40; val a = e + 108; val h = a + 100
        b.putInt(e, 1); b.putInt(e + 4, 108); b.putInt(e + 40, 0x464D4520)
        b.putInt(a, 114); b.putInt(a + 4, 148); b.put(a + 42, -1); b.put(a + 43, 1)
        b.putInt(a + 84, 100); b.putInt(a + 88, 40); b.putInt(a + 92, 140); b.putInt(a + 96, 8)
        b.putInt(h, 40); b.putInt(h + 4, 2); b.putInt(h + 8, 1); b.putShort(h + 12, 1); b.putShort(h + 14, 32); b.putInt(h + 40, 0xFF0000C8.toInt())
        b.putInt(a + 148, 14); b.putInt(a + 152, 20)
        assertArrayEquals(intArrayOf(0xFF0000C8.toInt(), 0), OlePic.read(ole(b.array(), 0.0, 0.0, 10.0, 5.0))!!.px)
    }

    @Test fun mapaDeBits_grande_seReduce() {
        val w = 400; val h = 300; val row = 1200
        val b = ByteBuffer.allocate(40 + row * h).order(ByteOrder.LITTLE_ENDIAN).apply { putInt(40); putInt(w); putInt(h); putShort(1); putShort(24) }.array()
        for (k in 40 until b.size) b[k] = 100
        val p = Dib.read(b, 0, -1, 10_000)!!
        assertTrue("${p.w} × ${p.h}", p.w * p.h <= 10_000)
        assertTrue(p.px.all { it == 0xFF646464.toInt() })
    }

    // ---------- líneas con ancho, letra y renglones ----------
    @Test fun polilineaConAncho_vaConSuAncho() {
        val d = read(doc(g(0, "LWPOLYLINE", 8, "0", 90, 2, 70, 0, 43, 2.0, 10, 0.0, 20, 0.0, 10, 50.0, 20, 0.0) + line(0.0, 9.0, 50.0, 9.0)))
        assertEquals(2f, d.lines.wide!![0], 1e-6f); assertEquals(0f, d.lines.wide!![1], 0f)
        fun at(ppm: Double) = Sink().also {
            PlanLines.of(d).draw(View2D(0.0, 20.0, ppm, 0.0, 0.0, -ppm, 0.0, 0.0), Fit.ID, 600f, 400f, BooleanArray(d.layers.size) { true }, it)
        }
        assertEquals(listOf(20f), at(10.0).wides.map { Math.round(it).toFloat() })
        assertTrue("de lejos, una línea como las demás", at(0.2).wides.isEmpty())
    }

    @Test fun texto_conSuAnchoDeLetra() {
        val st = g(0, "TABLE", 2, "STYLE", 70, 1) + g(0, "STYLE", 2, "ANGOSTA", 70, 0, 40, 0.0, 41, 0.7) + g(0, "ENDTAB")
        val t = read(doc(g(0, "TEXT", 8, "0", 7, "ANGOSTA", 10, 0.0, 20, 0.0, 40, 2.5, 41, 0.7, 1, "K0+120"), tables = st)).texts.single()
        assertEquals(0.7, t.wf.toDouble(), 1e-6)
    }

    @Test fun nota_seReparteEnLosRenglonesDeSuCuadro() {
        assertEquals("UNO DOS", TextWrap.wrap("UNO DOS", 1.0, 0.0))
        assertEquals("TUBERIA\nEN PVC", TextWrap.wrap("TUBERIA EN PVC", 1.0, 7.5))
        assertEquals("una palabra larga no se parte", "ALCANTARILLADO", TextWrap.wrap("ALCANTARILLADO", 1.0, 3.0))
        assertEquals("los que dice el archivo", 3, TextWrap.wrap("LOSA DE CONCRETO DE VEINTE CENTIMETROS", 1.0, 16.0, 3).split('\n').size)
    }

    @Test fun nota_conSuEspacioEntreRenglones() {
        fun nota(vararg x: Any) = read(doc(g(0, "MTEXT", 8, "0", 10, 0.0, 20, 0.0, 40, 2.0, 41, 0.0, *x, 71, 1, 1, "UNO\\PDOS"))).texts.single()
        assertEquals(5f / 3, nota().line, 1e-6f)
        assertEquals(4f / 3, nota(44, 0.8).line, 1e-6f)
        assertEquals("un factor que no cuadra: el normal", 5f / 3, nota(44, 90.0).line, 1e-6f)
    }

    // ---------- lo que quedaba tapado o vacío ----------
    @Test fun unBloqueEnorme_noDejaElPlanoVacio() {
        val big = (0 until 400).joinToString("") { line(it.toDouble(), 0.0, it + 1.0, 1.0) }
        val d = read(doc(line(0.0, 0.0, 5.0, 5.0) + line(0.0, 1.0, 5.0, 6.0), blocks = block("ENORME", big)), DxfLimits(maxVertices = 300))
        assertEquals(2, d.lines.count)
    }

    @Test fun relleno_blancoDeVerdad_siguePintandoseBlanco() {
        val c = Aci.own(0xFFFFFF)
        assertNotEquals("no es el blanco que se vuelve negro sobre lo claro", 0xFFFFFF, c and 0xFFFFFF)
        assertEquals(0xFEFEFE, c and 0xFFFFFF)
    }
}
