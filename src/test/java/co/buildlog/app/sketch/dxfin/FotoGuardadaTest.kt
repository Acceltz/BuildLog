package co.buildlog.app.sketch.dxfin

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import kotlin.math.*
import kotlin.random.Random

/**
 * La «foto guardada» (proxy graphics, 0.24.0): cada comando armado a mano, el estado (colores, capas, tipos de línea, grosores,
 * relleno, transformaciones), los arcos con su tolerancia, los textos, y los archivos dañados (tamaños que mienten, cortados, al
 * azar) que deben dar [Bad] sin colgarse. Si están las fotos sacadas de los planos del usuario (local/planos/foto-guardada, fuera
 * del repositorio), se leen todas enteras.
 */
class FotoGuardadaTest {
    // ---------- armar fotos a mano ----------
    /** Los datos de un comando; el relleno hasta múltiplo de 4 va con basura, como en los archivos reales. */
    private class Cmd {
        private val b = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        fun rl(vararg v: Int) = apply { v.forEach { b.putInt(it) } }
        fun rd(vararg v: Double) = apply { v.forEach { b.putDouble(it) } }
        fun pt(x: Double, y: Double, z: Double = 0.0) = rd(x, y, z)
        fun pus(s: String) = apply { b.put(s.toByteArray(Charsets.UTF_16LE)); b.putShort(0); pad() }
        fun ps(s: String) = apply { b.put(s.toByteArray(CP1252)); b.put(0); pad() }
        fun pad() { while (b.position() % 4 != 0) b.put(0x4F) }
        fun bytes(): ByteArray { pad(); return b.array().copyOf(b.position()) }
    }

    private class Foto {
        private val body = ByteArrayOutputStream()
        private var n = 0
        fun cmd(type: Int, f: Cmd.() -> Unit = {}): Foto {
            val data = Cmd().apply(f).bytes()
            body.write(le(8 + data.size, type)); body.write(data); n++
            return this
        }
        /** Un comando con el tamaño que se quiera (para los que mienten). */
        fun raw(size: Int, type: Int, data: ByteArray = ByteArray(0)): Foto { body.write(le(size, type)); body.write(data); n++; return this }
        fun bytes(): ByteArray { val b = body.toByteArray(); return le(8 + b.size, n) + b }
        fun poly(vararg xy: Double) = cmd(6) { rl(xy.size / 2); for (i in 0 until xy.size / 2) pt(xy[2 * i], xy[2 * i + 1]) }
        fun polygon(vararg xy: Double) = cmd(7) { rl(xy.size / 2); for (i in 0 until xy.size / 2) pt(xy[2 * i], xy[2 * i + 1]) }
        fun push(vararg m: Double) = cmd(29) { rd(*m) }
        fun pop() = cmd(31)
    }

    /** Lo que entrega el decodificador, con el estado de cada cosa. */
    private class Rec : ProxySink {
        class Poly(val xy: DoubleArray, val closed: Boolean, val fill: Boolean, val color: Int, val layer: Int) {
            val n get() = xy.size / 2
            fun x(i: Int) = xy[2 * i]
            fun y(i: Int) = xy[2 * i + 1]
            val shut get() = closed || (n > 2 && x(0) == x(n - 1) && y(0) == y(n - 1))
        }
        class Txt(val x: Double, val y: Double, val h: Double, val rot: Double, val s: String, val ha: Int, val va: Int)
        val polys = ArrayList<Poly>()
        val texts = ArrayList<Txt>()
        val colors = ArrayList<Int>(); val layers = ArrayList<Int>(); val lts = ArrayList<Int>(); val lws = ArrayList<Int>()
        private var color = -99; private var layer = -1
        override fun poly(xy: DoubleArray, count: Int, closed: Boolean, fill: Boolean) {
            assertTrue(2 * count <= xy.size)
            for (k in 0 until 2 * count) assertTrue("número que no es número", xy[k].isFinite())
            polys += Poly(xy.copyOf(2 * count), closed, fill, color, layer)
        }
        override fun text(x: Double, y: Double, h: Double, rot: Double, s: String, ha: Int, va: Int) { texts += Txt(x, y, h, rot, s, ha, va) }
        override fun color(c: Int) { color = c; colors += c }
        override fun layer(index: Int) { layer = index; layers += index }
        override fun linetype(index: Int) { lts += index }
        override fun lineweight(lw: Int) { lws += lw }
    }

    private fun dec(b: ByteArray, tol: Double = 0.01): Pair<Int, Rec> { val r = Rec(); return ProxyGraphics.decode(b, 0, b.size, tol, r) to r }
    private fun bad(b: ByteArray, off: Int = 0, len: Int = b.size): Rec {
        val r = Rec()
        try { ProxyGraphics.decode(b, off, len, 0.01, r); fail("debía dar Bad") } catch (e: Bad) {}
        return r
    }

    // ---------- cabecera y comandos ----------
    @Test fun desconocidosSeSaltanPorSuTamano_yCuentaLoQueEntendio() {
        val f = Foto()
            .cmd(51) { rl(0) }
            .cmd(21)
            .cmd(99) { rl(1, 2, 3); rd(1e300) }
            .cmd(33) { rl(5, 6, 7) }
            .poly(0.0, 0.0, 3.0, 4.0)
            .bytes()
        val (ok, r) = dec(f)
        assertEquals("el 21 y la polilínea", 2, ok)
        assertEquals(1, r.polys.size)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 3.0, 4.0), r.polys[0].xy, 0.0)
        assertFalse(r.polys[0].closed || r.polys[0].fill)
    }

    @Test fun fotoEnMedioDeOtrosDatos() {
        val f = Foto().poly(1.0, 2.0, 3.0, 4.0).bytes()
        val big = ByteArray(7) { 0x55 } + f + ByteArray(13) { 0x77 }
        val r = Rec()
        assertEquals(1, ProxyGraphics.decode(big, 7, f.size + 13, 0.01, r))
        assertArrayEquals(doubleArrayOf(1.0, 2.0, 3.0, 4.0), r.polys[0].xy, 0.0)
    }

    @Test fun polilineaYPoligono_conElRelleno() {
        val f = Foto()
            .polygon(0.0, 0.0, 1.0, 0.0, 1.0, 1.0)
            .cmd(20) { rl(1) }
            .polygon(0.0, 0.0, 2.0, 0.0, 2.0, 2.0)
            .poly(5.0, 5.0, 6.0, 6.0)
            .cmd(20) { rl(0) }
            .polygon(0.0, 0.0, 3.0, 0.0, 3.0, 3.0)
            .cmd(32) { rl(3); pt(0.0, 0.0); pt(1.0, 0.0); pt(1.0, 5.0); rd(0.0, 0.0, 1.0) }
            .bytes()
        val (_, r) = dec(f)
        assertEquals(5, r.polys.size)
        assertTrue("polígono sin relleno: cerrado", r.polys[0].closed && !r.polys[0].fill)
        assertTrue("con el relleno activo: relleno", r.polys[1].closed && r.polys[1].fill)
        assertFalse("una polilínea no se rellena", r.polys[2].fill || r.polys[2].closed)
        assertFalse("relleno apagado", r.polys[3].fill)
        assertArrayEquals("32: la normal no es un punto", doubleArrayOf(0.0, 0.0, 1.0, 0.0, 1.0, 5.0), r.polys[4].xy, 0.0)
    }

    // ---------- estado ----------
    @Test fun colores_aciYVerdadero() {
        val f = Foto()
            .cmd(14) { rl(1) }.cmd(14) { rl(0) }.cmd(14) { rl(256) }
            .cmd(22) { rl(0xC2123456.toInt()) }.cmd(22) { rl(0xC3000005.toInt()) }
            .cmd(22) { rl(0xC0000000.toInt()) }.cmd(22) { rl(0xC1000000.toInt()) }
            .cmd(22) { rl(0xC8000000.toInt()) }
            .poly(0.0, 0.0, 1.0, 1.0)
            .bytes()
        val (ok, r) = dec(f)
        assertEquals(9, ok)
        assertEquals(listOf(Aci.rgb(1), BYBLOCK, BYLAYER, 0x123456, Aci.rgb(5), BYLAYER, BYBLOCK), r.colors)
        assertEquals("«ninguno» no cambia el color", BYBLOCK, r.polys[0].color)
    }

    @Test fun capasTiposDeLineaYGrosores() {
        val f = Foto()
            .cmd(16) { rl(7) }
            .cmd(18) { rl(3) }.cmd(18) { rl(32767) }.cmd(18) { rl(-1) }.cmd(18) { rl(-2) }
            .cmd(23) { rl(50) }.cmd(23) { rl(-1) }.cmd(23) { rl(-2) }.cmd(23) { rl(-3) }.cmd(23) { rl(500) }.cmd(23) { rl(0) }
            .poly(0.0, 0.0, 1.0, 1.0)
            .bytes()
        val (_, r) = dec(f)
        assertEquals(listOf(7), r.layers)
        assertEquals(7, r.polys[0].layer)
        assertEquals(listOf(3, ProxyGraphics.LT_BYLAYER_INDEX, ProxyGraphics.LT_BYLAYER_INDEX, ProxyGraphics.LT_BYBLOCK_INDEX), r.lts)
        assertEquals(listOf(50, LW_BYLAYER, LW_BYBLOCK, LW_DEFAULT, LW_DEFAULT, 0), r.lws)
    }

    // ---------- transformaciones ----------
    private val id = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)
    private fun move(x: Double, y: Double) = id.copyOf().also { it[3] = x; it[7] = y }

    @Test fun pilaDeTransformaciones_matrizPorFilas() {
        val rot90 = doubleArrayOf(0.0, -1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)
        val f = Foto()
            .push(*move(10.0, 20.0)).poly(0.0, 0.0, 1.0, 0.0)
            .push(*rot90).poly(1.0, 0.0, 2.0, 0.0)
            .cmd(36) { pt(1.0, 0.0); pt(0.0, 0.0, 1.0); pt(1.0, 0.0); rd(2.0, 1.0, 0.0); pus("A") }
            .pop().poly(1.0, 0.0, 1.0, 1.0)
            .pop().poly(1.0, 0.0, 1.0, 1.0)
            .pop().poly(2.0, 0.0, 2.0, 1.0)
            .bytes()
        val (_, r) = dec(f)
        assertArrayEquals(doubleArrayOf(10.0, 20.0, 11.0, 20.0), r.polys[0].xy, 1e-12)
        assertArrayEquals("girada y luego movida", doubleArrayOf(10.0, 21.0, 10.0, 22.0), r.polys[1].xy, 1e-12)
        assertArrayEquals(doubleArrayOf(11.0, 20.0, 11.0, 21.0), r.polys[2].xy, 1e-12)
        assertArrayEquals(doubleArrayOf(1.0, 0.0, 1.0, 1.0), r.polys[3].xy, 1e-12)
        assertArrayEquals("quitar sin nada apilado no hace nada", doubleArrayOf(2.0, 0.0, 2.0, 1.0), r.polys[4].xy, 1e-12)
        val t = r.texts.single()
        assertEquals(10.0, t.x, 1e-12); assertEquals(21.0, t.y, 1e-12)
        assertEquals("el giro sale de la dirección transformada", 90.0, t.rot, 1e-9)
        assertEquals(2.0, t.h, 1e-12)
    }

    @Test fun laEscalaAgrandaElTextoYLosArcos() {
        val x3 = doubleArrayOf(3.0, 0.0, 0.0, 0.0, 0.0, 3.0, 0.0, 0.0, 0.0, 0.0, 3.0, 0.0, 0.0, 0.0, 0.0, 1.0)
        val f = Foto().push(*x3)
            .cmd(36) { pt(1.0, 1.0); pt(0.0, 0.0, 1.0); pt(1.0, 0.0); rd(2.0, 1.0, 0.0); pus("B") }
            .cmd(2) { pt(0.0, 0.0); rd(10.0); pt(0.0, 0.0, 1.0) }
            .bytes()
        val (_, r) = dec(f, tol = 0.01)
        assertEquals(6.0, r.texts[0].h, 1e-12)
        assertEquals(3.0, r.texts[0].x, 1e-12)
        val c = r.polys[0]
        for (i in 0 until c.n) assertEquals(30.0, hypot(c.x(i), c.y(i)), 1e-9)
        // La tolerancia vale en el dibujo final (radio 30), no en el de la foto (radio 10).
        assertTrue(maxSagitta(c, 0.0, 0.0, 30.0) <= 0.01 + 1e-12)
    }

    @Test fun pilaSinFin_esDanada() {
        val ok = Foto().apply { repeat(ProxyGraphics.MAX_STACK) { push(*move(1.0, 0.0)) } }.poly(0.0, 0.0, 1.0, 0.0).bytes()
        val (_, r) = dec(ok)
        assertEquals(64.0, r.polys[0].x(0), 1e-9)
        bad(Foto().apply { repeat(ProxyGraphics.MAX_STACK + 1) { push(*move(1.0, 0.0)) } }.bytes())
    }

    // ---------- arcos y círculos ----------
    private fun maxSagitta(p: Rec.Poly, cx: Double, cy: Double, r: Double): Double {
        var worst = 0.0
        for (i in 0 until p.n - 1) {
            val mx = (p.x(i) + p.x(i + 1)) / 2; val my = (p.y(i) + p.y(i + 1)) / 2
            worst = max(worst, r - hypot(mx - cx, my - cy))
        }
        return worst
    }

    @Test fun circulo_conSuTolerancia() {
        val f = Foto()
            .cmd(2) { pt(5.0, 5.0); rd(10.0); pt(0.0, 0.0, 1.0) }
            .cmd(2) { pt(0.0, 0.0); rd(0.1); pt(0.0, 0.0, 1.0) }
            .cmd(2) { pt(0.0, 0.0); rd(1e6); pt(0.0, 0.0, 1.0) }
            .cmd(2) { pt(0.0, 0.0); rd(0.0); pt(0.0, 0.0, 1.0) }
            .bytes()
        val (_, r) = dec(f, tol = 0.01)
        assertEquals("el de radio 0 no se dibuja", 3, r.polys.size)
        val c = r.polys[0]
        for (i in 0 until c.n) assertEquals(10.0, hypot(c.x(i) - 5, c.y(i) - 5), 1e-9)
        assertEquals("cerrado: el último es el primero", c.x(0), c.x(c.n - 1), 0.0)
        assertEquals(c.y(0), c.y(c.n - 1), 0.0)
        assertTrue(maxSagitta(c, 5.0, 5.0, 10.0) <= 0.01)
        assertTrue("al menos 24 tramos por vuelta", r.polys[1].n - 1 >= 24)
        assertTrue("a lo sumo 720", r.polys[2].n - 1 <= 720)
    }

    @Test fun arcos_abiertoSectorYCuerda_yLaNormal() {
        fun arc(kind: Int, nz: Double = 1.0) = Foto().cmd(4) { pt(0.0, 0.0); rd(2.0); pt(0.0, 0.0, nz); pt(1.0, 0.0); rd(PI / 2); rl(kind) }
        val (_, a) = dec(arc(0).bytes())
        val p = a.polys.single()
        assertFalse(p.closed)
        assertEquals(2.0, p.x(0), 1e-12); assertEquals(0.0, p.y(0), 1e-12)
        assertEquals(0.0, p.x(p.n - 1), 1e-12); assertEquals(2.0, p.y(p.n - 1), 1e-12)
        val (_, sector) = dec(arc(1).bytes())
        assertTrue(sector.polys[0].closed)
        assertEquals("el sector empieza en el centro", 0.0, hypot(sector.polys[0].x(0), sector.polys[0].y(0)), 1e-12)
        val (_, cuerda) = dec(arc(2).bytes())
        assertTrue(cuerda.polys[0].closed)
        assertEquals(2.0, cuerda.polys[0].x(0), 1e-12)
        val (_, abajo) = dec(arc(0, nz = -1.0).bytes())
        val q = abajo.polys[0]
        assertEquals("normal hacia abajo: gira al otro lado", -2.0, q.y(q.n - 1), 1e-12)
        val (_, relleno) = dec(Foto().cmd(20) { rl(1) }.cmd(4) { pt(0.0, 0.0); rd(2.0); pt(0.0, 0.0, 1.0); pt(1.0, 0.0); rd(PI / 2); rl(1) }.bytes())
        assertTrue("sector con relleno", relleno.polys[0].fill)
    }

    @Test fun circuloYArcoPorTresPuntos() {
        val f = Foto()
            .cmd(3) { pt(1.0, 0.0); pt(0.0, 1.0); pt(-1.0, 0.0) }
            .cmd(5) { pt(1.0, 0.0); pt(0.0, 1.0); pt(-1.0, 0.0); rl(0) }
            .cmd(5) { pt(-1.0, 0.0); pt(0.0, -1.0); pt(1.0, 0.0); rl(0) }
            .cmd(5) { pt(0.0, 0.0); pt(1.0, 1.0); pt(2.0, 2.0); rl(0) }
            .cmd(3) { pt(0.0, 0.0); pt(1.0, 1.0); pt(2.0, 2.0) }
            .bytes()
        val (ok, r) = dec(f)
        assertEquals(5, ok)
        assertEquals("el círculo por tres puntos en línea no se dibuja", 4, r.polys.size)
        val c = r.polys[0]
        for (i in 0 until c.n) assertEquals(1.0, hypot(c.x(i), c.y(i)), 1e-9)
        assertTrue(c.shut)
        val up = r.polys[1]
        assertEquals(1.0, up.x(0), 1e-12); assertEquals(-1.0, up.x(up.n - 1), 1e-12)
        for (i in 0 until up.n) assertTrue("pasa por arriba", up.y(i) >= -1e-9)
        val down = r.polys[2]
        for (i in 0 until down.n) assertTrue("pasa por abajo", down.y(i) <= 1e-9)
        assertArrayEquals("en línea: el tramo recto", doubleArrayOf(0.0, 0.0, 1.0, 1.0, 2.0, 2.0), r.polys[3].xy, 0.0)
    }

    // ---------- textos ----------
    @Test fun textos_unicodeYDeUnByte() {
        val f = Foto()
            .cmd(36) { pt(1.0, 2.0); pt(0.0, 0.0, 1.0); pt(0.0, 1.0); rd(2.5, 1.0, 0.0); pus("Ñandú 25° ü") }
            .cmd(38) { pt(0.0, 0.0); pt(0.0, 0.0, 1.0); pt(1.0, 1.0); pus("Cota %%d"); rl(-1, 0); rd(1.5, 1.0, 0.0, 1.0); rl(0, 0, 0, 0, 0); rl(0, 0, 1, 34); pus("Letra"); pus(""); pus("") }
            .cmd(38) { pt(0.0, 0.0); pt(0.0, 0.0, 1.0); pt(1.0, 0.0); pus("50%%d"); rl(-1, 1); rd(1.0, 1.0, 0.0, 1.0); rl(0, 0, 0, 0, 0) }
            .cmd(38) { pt(0.0, 0.0); pt(0.0, 0.0, 1.0); pt(1.0, 0.0); pus("ABCDEFG"); rl(4, 1); rd(1.0, 1.0, 0.0, 1.0); rl(0, 0, 0, 0, 0) }
            .cmd(10) { pt(3.0, 4.0); pt(0.0, 0.0, 1.0); pt(-1.0, 0.0); rd(0.5, 1.0, 0.0); ps("Año 2%%p1") }
            .cmd(11) { pt(0.0, 0.0); pt(0.0, 0.0, 1.0); pt(1.0, 0.0); ps("Ca\\U+00F1o"); rl(-1, 1); rd(0.7, 1.0, 0.0, 1.0); rl(0, 0, 0, 0, 0); ps("letra.shx"); ps("") }
            .bytes()
        val (ok, r) = dec(f)
        assertEquals(6, ok)
        val t = r.texts
        assertEquals(listOf("Ñandú 25° ü", "Cota °", "50%%d", "ABCD", "Año 2±1", "Caño"), t.map { it.s })
        assertEquals(1.0, t[0].x, 0.0); assertEquals(2.0, t[0].y, 0.0); assertEquals(2.5, t[0].h, 0.0)
        assertEquals(90.0, t[0].rot, 1e-12)
        assertEquals(45.0, t[1].rot, 1e-12); assertEquals(1.5, t[1].h, 0.0)
        assertEquals(180.0, t[4].rot, 1e-12); assertEquals(0.5, t[4].h, 0.0)
        assertTrue("línea base a la izquierda", t.all { it.ha == 0 && it.va == 0 })
    }

    // ---------- caras y mallas ----------
    /** Cuadrado de dos triángulos (0, 1, 2) y (0, 2, 3); [edges]: los datos de las aristas (o nada); [fillOn]: relleno activo. */
    private fun square(edges: Cmd.() -> Unit, vararg faces: Int, fillOn: Boolean = false) =
        Foto().apply { if (fillOn) cmd(20) { rl(1) } }.cmd(9) {
            rl(4); pt(0.0, 0.0); pt(1.0, 0.0); pt(1.0, 1.0); pt(0.0, 1.0)
            rl(faces.size); rl(*faces)
            edges()
        }

    @Test fun shell_aristasInvisiblesNoSeDibujan() {
        val faces = intArrayOf(3, 0, 1, 2, 3, 0, 2, 3)
        // Como en las fotos reales: 0x60 = marcas de selección y visibilidad, un RL por arista; la diagonal no se ve.
        val vis: Cmd.() -> Unit = { rl(0x60); rl(1, 2, 3, 4, 5, 6); rl(1, 1, 0, 0, 1, 1); rl(0, 0) }
        val (_, r) = dec(square(vis, *faces).bytes())
        assertEquals(2, r.polys.size)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0), r.polys[0].xy, 0.0)
        assertArrayEquals(doubleArrayOf(1.0, 1.0, 0.0, 1.0, 0.0, 0.0), r.polys[1].xy, 0.0)
        assertTrue(r.polys.none { it.closed || it.fill })
        // Con el relleno activo: cada cara es un polígono relleno.
        val (_, f) = dec(square(vis, *faces, fillOn = true).bytes())
        assertEquals(2, f.polys.size)
        assertTrue(f.polys.all { it.fill && it.closed && it.n == 3 })
        // Sin datos de aristas: se ven todas, una polilínea cerrada por cara.
        val (_, all) = dec(square({}, *faces).bytes())
        assertEquals(2, all.polys.size)
        assertTrue(all.polys.all { it.closed && !it.fill })
    }

    @Test fun shell_conHueco_quedaDeBordes() {
        val f = Foto().cmd(20) { rl(1) }.cmd(9) {
            rl(8)
            pt(0.0, 0.0); pt(4.0, 0.0); pt(4.0, 4.0); pt(0.0, 4.0)
            pt(1.0, 1.0); pt(2.0, 1.0); pt(2.0, 2.0); pt(1.0, 2.0)
            rl(10); rl(4, 0, 1, 2, 3); rl(-4, 4, 5, 6, 7)
        }.bytes()
        val (_, r) = dec(f)
        assertEquals(2, r.polys.size)
        assertTrue("una cara con hueco no se rellena (la app no lo sabe pintar desde aquí)", r.polys.all { it.closed && !it.fill })
    }

    @Test fun shell_danado() {
        bad(square({}, 3, 0, 1, 9).bytes())
        bad(square({}, 5, 0, 1, 2).bytes())
        bad(square({}, Int.MIN_VALUE, 0, 1, 2).bytes())
        bad(Foto().cmd(9) { rl(1000); pt(0.0, 0.0) }.bytes())
        bad(Foto().cmd(9) { rl(1); pt(0.0, 0.0); rl(-1) }.bytes())
    }

    @Test fun malla_filasYColumnas() {
        val f = Foto().cmd(8) {
            rl(2, 3)
            pt(0.0, 0.0); pt(1.0, 0.0); pt(2.0, 0.0)
            pt(0.0, 1.0); pt(1.0, 1.0); pt(2.0, 1.0)
        }.bytes()
        val (_, r) = dec(f)
        assertEquals(5, r.polys.size)
        assertEquals(listOf(3, 3, 2, 2, 2), r.polys.map { it.n })
        assertArrayEquals(doubleArrayOf(2.0, 0.0, 2.0, 1.0), r.polys[4].xy, 0.0)
        bad(Foto().cmd(8) { rl(100000, 100000); pt(0.0, 0.0) }.bytes())
        bad(Foto().cmd(8) { rl(-1, 3) }.bytes())
    }

    /** Revisión 0.24.0: 0 filas por 2 000 millones de columnas (16 bytes) recorría las columnas vacías una por una. */
    @Test(timeout = 1_000) fun mallaConUnaMedidaEnCero_esDanadaYNoSeDemora() {
        bad(Foto().cmd(8) { rl(0, Int.MAX_VALUE) }.bytes())
        bad(Foto().cmd(8) { rl(Int.MAX_VALUE, 0) }.bytes())
        val (ok, r) = dec(Foto().cmd(8) { rl(0, 0) }.bytes())
        assertEquals(1, ok)
        assertTrue(r.polys.isEmpty())
    }

    /** Revisión 0.24.0: con cifras enormes el largo daba infinito y la foto se rompía a medias, ya entregada una parte. */
    @Test fun lineasSinFin_conCifrasEnormes_quedanFinitas_yLaFotoEntera() {
        for (big in doubleArrayOf(1e307, 1e308)) {
            val f = Foto()
                .poly(-big, 0.0, big, 0.0)
                .cmd(12) { pt(0.0, 0.0); pt(0.0, 1.0) }
                .cmd(13) { pt(0.0, 0.0); pt(1.0, 1.0) }
                .poly(0.0, 0.0, 1.0, 1.0)
                .bytes()
            val (_, r) = dec(f)
            assertEquals("todo: lo de antes y lo de después de las líneas sin fin", 4, r.polys.size)
            for (p in r.polys) for (v in p.xy) assertTrue(v.isFinite())
            assertEquals(2e100, hypot(r.polys[1].x(1) - r.polys[1].x(0), r.polys[1].y(1) - r.polys[1].y(0)), 1e88)
        }
    }

    @Test fun lineasSinFin_milVecesLoDemas() {
        val f = Foto()
            .poly(0.0, 0.0, 10.0, 0.0)
            .cmd(12) { pt(0.0, 0.0); pt(0.0, 1.0) }
            .cmd(13) { pt(5.0, 5.0); pt(6.0, 5.0) }
            .cmd(12) { pt(3.0, 3.0); pt(3.0, 3.0) }
            .bytes()
        val (ok, r) = dec(f)
        assertEquals(4, ok)
        assertEquals("la de dos puntos iguales no se dibuja", 3, r.polys.size)
        assertArrayEquals(doubleArrayOf(0.0, -10000.0, 0.0, 10000.0), r.polys[1].xy, 1e-9)
        assertArrayEquals(doubleArrayOf(5.0, 5.0, 10005.0, 5.0), r.polys[2].xy, 1e-9)
    }

    // ---------- dañados ----------
    @Test fun tamanosMentirosos_sonDanados() {
        val good = Foto().poly(0.0, 0.0, 1.0, 1.0).bytes()
        bad(good, 0, 7)
        bad(good, -1, good.size)
        bad(good, 4, good.size)
        bad(le(good.size + 1, 1) + good.copyOfRange(8, good.size))
        bad(le(4, 0))
        bad(le(good.size, -1) + good.copyOfRange(8, good.size))
        bad(le(good.size, 1_000_000) + good.copyOfRange(8, good.size))
        bad(le(good.size, 2) + good.copyOfRange(8, good.size))
        bad(Foto().raw(4, 6).bytes())
        bad(Foto().raw(1000, 6, ByteArray(8)).bytes())
        bad(Foto().raw(-8, 6).bytes())
        bad(Foto().cmd(6) { rl(1000); pt(0.0, 0.0) }.bytes())
        bad(Foto().cmd(6) { rl(-1) }.bytes())
        bad(Foto().cmd(6) { rl(Int.MAX_VALUE) }.bytes())
        bad(Foto().cmd(29) { rd(1.0, 0.0) }.bytes())
        bad(Foto().cmd(14).bytes())
        // Antes de dibujar se revisa toda la foto: si la última parte está dañada, no se entrega nada.
        val r = bad(Foto().poly(0.0, 0.0, 1.0, 1.0).cmd(6) { rl(2); pt(0.0, Double.NaN); pt(1.0, 1.0) }.bytes())
        assertTrue(r.polys.isEmpty())
        // Una cifra enorme que se vuelve infinita al transformarla.
        bad(Foto().push(*id.copyOf().also { it[0] = 1e300 }).poly(1e300, 0.0, 0.0, 0.0).bytes())
    }

    /** Una foto con un poco de todo. */
    private fun rich(): ByteArray = Foto()
        .cmd(22) { rl(0xC3000006.toInt()) }.cmd(16) { rl(3) }.cmd(18) { rl(32767) }.cmd(23) { rl(25) }
        .push(*move(100.0, 200.0))
        .cmd(20) { rl(1) }
        .polygon(0.0, 0.0, 1.0, 0.0, 1.0, 1.0)
        .cmd(2) { pt(0.0, 0.0); rd(2.0); pt(0.0, 0.0, 1.0) }
        .cmd(4) { pt(0.0, 0.0); rd(2.0); pt(0.0, 0.0, 1.0); pt(1.0, 0.0); rd(1.0); rl(2) }
        .cmd(5) { pt(1.0, 0.0); pt(0.0, 1.0); pt(-1.0, 0.0); rl(0) }
        .cmd(9) { rl(3); pt(0.0, 0.0); pt(1.0, 0.0); pt(1.0, 1.0); rl(4); rl(3, 0, 1, 2); rl(0x40); rl(1, 0, 1) }
        .cmd(8) { rl(2, 2); pt(0.0, 0.0); pt(1.0, 0.0); pt(0.0, 1.0); pt(1.0, 1.0) }
        .cmd(38) { pt(0.0, 0.0); pt(0.0, 0.0, 1.0); pt(1.0, 0.0); pus("Texto"); rl(-1, 0); rd(1.0, 1.0, 0.0, 1.0); rl(0, 0, 0, 0, 0) }
        .cmd(36) { pt(0.0, 0.0); pt(0.0, 0.0, 1.0); pt(1.0, 0.0); rd(1.0, 1.0, 0.0); pus("Otro") }
        .cmd(12) { pt(0.0, 0.0); pt(1.0, 1.0) }
        .pop()
        .poly(0.0, 0.0, 5.0, 5.0, 9.0, 1.0)
        .cmd(51) { rl(0) }
        .bytes()

    @Test(timeout = 60_000) fun cortadosCambiadosYAlAzar_soloDanBadYNoSeCuelgan() {
        val good = rich()
        val (ok, r) = dec(good)
        assertTrue(ok > 15 && r.polys.size > 5 && r.texts.size == 2)
        fun tryIt(b: ByteArray, off: Int = 0, len: Int = b.size) {
            try { ProxyGraphics.decode(b, off, len, 0.01, Rec()) } catch (e: Bad) { }
        }
        // Cortada en cada byte: con la cabecera de antes y con la cabecera corregida.
        for (n in 0..good.size) {
            tryIt(good, 0, n)
            if (n >= 8) {
                val cut = good.copyOf(n)
                cut[0] = n.toByte(); cut[1] = (n shr 8).toByte(); cut[2] = 0; cut[3] = 0
                tryIt(cut)
            }
        }
        // Bytes cambiados al azar (incluidos tamaños y conteos).
        val rnd = Random(2412)
        repeat(20_000) {
            val b = good.copyOf()
            repeat(1 + rnd.nextInt(6)) { b[rnd.nextInt(b.size)] = rnd.nextInt(256).toByte() }
            tryIt(b)
        }
        // Basura completa, con una cabecera que a veces cuadra.
        repeat(5_000) {
            val b = rnd.nextBytes(rnd.nextInt(0, 400))
            if (b.size >= 8 && rnd.nextBoolean()) { val h = le(b.size, rnd.nextInt(0, b.size / 8 + 1)); h.copyInto(b) }
            tryIt(b)
        }
    }

    // ---------- con el que la llama ----------
    private class B : PlanBuilder(DxfLimits(), { false }) {
        fun done() = build("AC1032", "UTF-8", 6, null, null, false, null)
    }

    @Test fun conPlanBuilder_tapaRellenaYTexto() {
        val tapa = Foto().poly(0.0, 0.0, 4.0, 0.0, 4.0, 2.0, 0.0, 2.0, 0.0, 0.0).bytes()
        val nota = Foto().cmd(22) { rl(0xC3000001.toInt()) }.cmd(23) { rl(35) }.poly(0.0, 0.0, 1.0, 1.0)
            .cmd(36) { pt(1.0, 1.0); pt(0.0, 0.0, 1.0); pt(1.0, 0.0); rd(0.5, 1.0, 0.0); pus("Nota") }.bytes()
        val b = B()
        assertEquals(1, b.proxy(b.scratch, tapa, 0, tapa.size, Xf.ID, 0, BYLAYER, RAW_BYLAYER, 1.0, null, null, true)); b.flush()
        assertEquals(2, b.proxy(b.scratch, nota, 0, nota.size, Xf.move(10.0, 0.0), 0, BYLAYER, RAW_BYLAYER, 1.0, null, null, false)); b.flush()
        val d = b.done()
        val s0 = d.lines.style(0)
        assertTrue(LineStyle.has(s0, LineStyle.WIPEOUT) && LineStyle.has(s0, LineStyle.FILL) && LineStyle.has(s0, LineStyle.NOLINE))
        assertEquals(Aci.rgb(1), d.lines.rgb[1])
        assertEquals(35, LineStyle.lw(d.lines.style(1)))
        assertEquals(10.0, d.lines.pts(1)[0].x, 1e-12)
        assertEquals("Nota", d.texts.single().s)
    }

    // ---------- fotos reales ----------
    @Test fun fotosDeLosPlanosDelUsuario_seLeenEnteras() {
        val dir = File("local/planos/foto-guardada")
        assumeTrue(dir.isDirectory)
        val files = dir.listFiles { f -> f.name.endsWith(".bin") }?.sortedBy { it.name } ?: emptyList()
        assumeTrue(files.isNotEmpty())
        var notaTextos = 0
        for ((i, f) in files.withIndex()) {
            val b = f.readBytes()
            val kind = KINDS.firstOrNull { f.name.contains(it) } ?: "otro"
            val r = Rec()
            val ok = try { ProxyGraphics.decode(b, 0, b.size, 0.01, r) } catch (e: Bad) { fail("muestra $i ($kind): Bad"); 0 }
            val lines = r.polys.count { !it.fill }
            // Solo cuentas: ni el nombre del archivo ni sus textos salen en la prueba.
            println("muestra $i ($kind): ${b.size} bytes, $ok comandos entendidos, ${r.polys.size} líneas (${r.polys.count { it.fill }} rellenas), ${r.texts.size} textos")
            when (kind) {
                "WIPEOUT" -> {
                    assertEquals("muestra $i: una tapa es un polígono", 1, r.polys.size)
                    val p = r.polys[0]
                    assertTrue("muestra $i: cerrado", p.shut && p.n >= 4)
                }
                "MULTILEADER" -> {
                    assertTrue("muestra $i: la nota tiene líneas", lines >= 1)
                    notaTextos += r.texts.size
                }
                "ACAD_TABLE" -> {
                    assertTrue("muestra $i: la tabla tiene líneas", lines >= 1)
                    assertTrue("muestra $i: la tabla tiene textos", r.texts.isNotEmpty())
                }
            }
            assertTrue(r.texts.all { it.h > 0 })
        }
        if (files.any { it.name.contains("MULTILEADER") }) assertTrue("las notas con flecha traen textos", notaTextos > 0)
    }

    private companion object {
        val CP1252: Charset = Charset.forName("windows-1252")
        val KINDS = listOf("WIPEOUT", "MULTILEADER", "ACAD_TABLE")
        fun le(vararg v: Int): ByteArray { val b = ByteBuffer.allocate(4 * v.size).order(ByteOrder.LITTLE_ENDIAN); v.forEach { b.putInt(it) }; return b.array() }
    }
}
