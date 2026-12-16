package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.block
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.doc
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.g
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.line
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.read
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import kotlin.random.Random

/**
 * El lector de DXF de la 0.24.0, con DXF hechos a mano: tipos de línea y grosores, SOLID y TRACE rellenos, sombreados sólidos y con
 * patrón, tapas de fondo (WIPEOUT), la foto guardada de lo que la app no dibuja por su cuenta, notas con flecha (MULTILEADER),
 * MLINE, líneas sin fin y mallas; y archivos dañados.
 *
 * La foto guardada y las líneas de los patrones las dibuja otra parte ([ProxyGraphics], [HatchFill]): aquí se mira lo que el lector
 * les entrega (con [DxfSpy]) y lo que queda dibujado.
 */
class DxfLector024Test {
    /** Lo que el lector le pasa a la foto guardada y a los sombreados. */
    private class Spy : DxfSpy() {
        val photos = ArrayList<Pair<String, ByteArray>>()
        var layerOrder: IntArray? = null
        var ltOrder: IntArray? = null
        val hatches = ArrayList<Triple<List<DoubleArray>, Boolean, List<PatLine>>>()
        override fun proxy(type: String, data: ByteArray, off: Int, len: Int, layerOrder: IntArray?, ltOrder: IntArray?) {
            photos += type to data.copyOfRange(off, off + len)
            this.layerOrder = layerOrder; this.ltOrder = ltOrder
        }
        override fun hatch(loops: List<DoubleArray>, solid: Boolean, pattern: List<PatLine>) {
            hatches += Triple(loops.map { it.copyOf() }, solid, pattern)
        }
    }

    private fun spied(text: String): Pair<DxfDrawing, Spy> {
        val s = Spy()
        return readDxfWithSpy(text.toByteArray(Charsets.ISO_8859_1).inputStream(), s) to s
    }

    // ---------- ayudantes ----------
    private fun table(name: String, vararg recs: String) = g(0, "TABLE", 2, name, 70, recs.size) + recs.joinToString("") + g(0, "ENDTAB")
    private fun ltype(name: String, handle: String, vararg dashes: Double) =
        g(0, "LTYPE", 5, handle, 2, name, 70, 0, 3, "", 72, 65, 73, dashes.size, 40, dashes.sumOf { abs(it) }) + dashes.joinToString("") { g(49, it, 74, 0) }
    private val ltypes = table("LTYPE", ltype("ByBlock", "14"), ltype("ByLayer", "15"), ltype("Continuous", "16"),
        ltype("TRAZOS", "1A", 0.5, -0.25), ltype("CENTRO", "1B", 1.0, -0.2, 0.2, -0.2))
    private fun capa(name: String, vararg extra: Any) = g(0, "LAYER", 2, name, 70, 0, 62, 7, *extra)

    /** Una foto guardada (little-endian): cabecera (tamaño total y número de comandos) y una polilínea (comando 6) de [xy]. */
    private fun photoPoly(vararg xy: Double): ByteArray {
        val k = xy.size / 2
        val cmd = 8 + 4 + 24 * k
        val b = ByteBuffer.allocate(8 + cmd).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(8 + cmd); b.putInt(1); b.putInt(cmd); b.putInt(6); b.putInt(k)
        for (i in 0 until k) { b.putDouble(xy[2 * i]); b.putDouble(xy[2 * i + 1]); b.putDouble(0.0) }
        return b.array()
    }
    /** Los 310 de [b], [chunk] bytes por renglón en hexadecimal (AutoCAD: 127 bytes, 254 letras). */
    private fun hex310(b: ByteArray, chunk: Int = 127) = b.toList().chunked(chunk).joinToString("") { c -> g(310, c.joinToString("") { "%02X".format(it) }) }
    /** 10 puntos: 260 bytes, tres renglones de 310. */
    private val foto = photoPoly(*DoubleArray(20) { it.toDouble() })
    /** Lo que dibuja [foto]: una polilínea de (0, 1) a (18, 19). */
    private val fotoPts = (0 until 10).map { P(2.0 * it, 2.0 * it + 1) }

    private fun near(a: P, b: P, tol: Double = 1e-9) = hypot(a.x - b.x, a.y - b.y) <= tol
    private fun assertPts(exp: List<P>, got: List<P>, tol: Double = 1e-9) {
        assertEquals("puntos: $got", exp.size, got.size)
        for (k in exp.indices) assertTrue("esperaba ${exp[k]} y llegó ${got[k]}", near(exp[k], got[k], tol))
    }
    /** Los tramos de todas las polilíneas, cada uno como el par de sus puntas (sin orden). */
    private fun segs(d: DxfDrawing): List<Set<P>> = (0 until d.lines.count).flatMap { i -> d.lines.pts(i).zipWithNext { a, b -> setOf(a, b) } }
    private fun has(d: DxfDrawing, i: Int, flag: Int) = LineStyle.has(d.lines.style(i), flag)

    // ---------- 1. tipos de línea y grosores ----------

    @Test fun tiposDeLinea_porCapaYPorEntidad_conSusEscalas() {
        val h = g(9, "\$ACADVER", 1, "AC1027", 9, "\$LTSCALE", 40, 2.0)
        val t = ltypes + table("LAYER", capa("EJES", 6, "TRAZOS", 370, 50), capa("GRUESA", 6, "Continuous", 370, 70), capa("NORMAL", 6, "Continuous", 370, -3))
        val e = line(0.0, 0.0, 10.0, 0.0, "EJES") +
            line(0.0, 1.0, 10.0, 1.0, "EJES", 6, "CENTRO", 48, 0.5) +
            line(0.0, 2.0, 10.0, 2.0, "GRUESA", 370, 35) +
            line(0.0, 3.0, 10.0, 3.0, "NORMAL") +
            line(0.0, 4.0, 10.0, 4.0, "EJES", 6, "CONTINUOUS", 370, -2)
        val d = read(doc(e, tables = t, header = h))
        val s = (0 until 5).map { d.lines.style(it) }
        // TRAZOS de la capa por $LTSCALE (2).
        assertArrayEquals(doubleArrayOf(1.0, -0.5), d.linetype(s[0])!!.dashes, 1e-12)
        assertEquals(50, LineStyle.lw(s[0]))
        // CENTRO de la entidad, por su escala (0,5) y la general (2); el grosor, el de la capa.
        assertEquals("CENTRO", d.linetype(s[1])!!.name)
        assertArrayEquals(doubleArrayOf(1.0, -0.2, 0.2, -0.2), d.linetype(s[1])!!.dashes, 1e-12)
        assertEquals(50, LineStyle.lw(s[1]))
        assertNull(d.linetype(s[2])); assertEquals(35, LineStyle.lw(s[2]))
        assertEquals("−3 en la capa: por defecto", LineStyle.LW_DEFAULT, LineStyle.lw(s[3]))
        assertNull(d.linetype(s[4])); assertEquals("por bloque en el espacio modelo: por defecto", LineStyle.LW_DEFAULT, LineStyle.lw(s[4]))
    }

    @Test fun laTablaDeCapasAntesQueLaDeTiposDeLinea() {
        val t = table("LAYER", capa("EJES", 6, "TRAZOS")) + ltypes
        val d = read(doc(line(0.0, 0.0, 10.0, 0.0, "EJES"), tables = t))
        assertArrayEquals(doubleArrayOf(0.5, -0.25), d.linetype(d.lines.style(0))!!.dashes, 1e-12)
    }

    @Test fun insertYCota_heredanPorBloque() {
        val blk = block("B", line(0.0, 0.0, 1.0, 0.0, "0", 6, "ByBlock", 370, -2)) +
            block("*D1", line(0.0, 0.0, 5.0, 0.0, "0", 6, "BYBLOCK"), flags = 1)
        val e = g(0, "INSERT", 8, "0", 6, "TRAZOS", 370, 40, 48, 2.0, 2, "B", 10, 0.0, 20, 0.0) +
            g(0, "DIMENSION", 8, "0", 6, "CENTRO", 2, "*D1", 10, 0.0, 20, 0.0, 70, 32)
        val d = read(doc(e, blocks = blk, tables = ltypes))
        assertEquals(2, d.lines.count)
        assertArrayEquals("TRAZOS del INSERT por su escala (2)", doubleArrayOf(1.0, -0.5), d.linetype(d.lines.style(0))!!.dashes, 1e-12)
        assertEquals(40, LineStyle.lw(d.lines.style(0)))
        assertEquals("la cota pasa su tipo de línea a su bloque", "CENTRO", d.linetype(d.lines.style(1))!!.name)
    }

    @Test fun polilineasYCurvas_llevanSuEstilo() {
        val st = arrayOf<Any>(6, "TRAZOS", 370, 30)
        val e = g(0, "LWPOLYLINE", 8, "0", *st, 90, 2, 70, 0, 10, 0.0, 20, 0.0, 10, 4.0, 20, 0.0) +
            g(0, "CIRCLE", 8, "0", *st, 10, 0.0, 20, 0.0, 30, 0.0, 40, 2.0) +
            g(0, "ARC", 8, "0", *st, 10, 0.0, 20, 0.0, 40, 1.0, 50, 0.0, 51, 90.0) +
            g(0, "POLYLINE", 8, "0", *st, 66, 1, 70, 0) + g(0, "VERTEX", 8, "0", 10, 0.0, 20, 0.0) + g(0, "VERTEX", 8, "0", 10, 1.0, 20, 1.0) + g(0, "SEQEND") +
            g(0, "ELLIPSE", 8, "0", *st, 10, 0.0, 20, 0.0, 11, 2.0, 21, 0.0, 40, 0.5, 41, 0.0, 42, 2 * PI) +
            g(0, "LEADER", 8, "0", *st, 10, 0.0, 20, 0.0, 10, 1.0, 20, 1.0)
        val d = read(doc(e, tables = ltypes))
        assertEquals(6, d.lines.count)
        for (i in 0 until 6) {
            assertEquals("TRAZOS", d.linetype(d.lines.style(i))?.name)
            assertEquals(30, LineStyle.lw(d.lines.style(i)))
        }
    }

    // ---------- 2. SOLID y TRACE ----------

    @Test fun solidYTrace_rellenos_3dfaceDeBorde() {
        val q = arrayOf<Any>(10, 0.0, 20, 0.0, 11, 1.0, 21, 0.0, 12, 0.0, 22, 1.0, 13, 1.0, 23, 1.0)
        val d = read(doc(g(0, "SOLID", 8, "0", *q) + g(0, "TRACE", 8, "0", *q) + g(0, "3DFACE", 8, "0", *q)))
        assertEquals(3, d.lines.count)
        for (i in 0..1) assertTrue(has(d, i, LineStyle.FILL) && has(d, i, LineStyle.NOLINE))
        assertEquals(listOf(P(0.0, 0.0), P(1.0, 0.0), P(1.0, 1.0), P(0.0, 1.0), P(0.0, 0.0)), d.lines.pts(0))
        assertFalse(has(d, 2, LineStyle.FILL) || has(d, 2, LineStyle.NOLINE))
    }

    // ---------- 3. sombreados ----------

    private fun sq(x0: Double, y0: Double, s: Double) =
        arrayOf<Any>(92, 3, 72, 0, 73, 1, 93, 4, 10, x0, 20, y0, 10, x0 + s, 20, y0, 10, x0 + s, 20, y0 + s, 10, x0, 20, y0 + s, 97, 0)

    @Test fun sombreadoSolidoYDegradado_rellenosConSusIslas() {
        val solid = g(0, "HATCH", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 2, "SOLID", 70, 1, 71, 0, 91, 2, *sq(0.0, 0.0, 10.0), *sq(4.0, 4.0, 2.0), 75, 0, 76, 1, 98, 0)
        val grad = g(0, "HATCH", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 2, "SOLID", 70, 0, 71, 0, 91, 1, *sq(20.0, 0.0, 5.0), 75, 0, 76, 1, 98, 0,
            450, 1, 451, 0, 452, 0, 453, 2, 460, 0.0, 461, 0.0, 470, "LINEAR")
        val (d, spy) = spied(doc(solid + grad))
        assertEquals(3, d.lines.count)
        assertTrue(has(d, 0, LineStyle.FILL) && has(d, 0, LineStyle.NOLINE) && !has(d, 0, LineStyle.JOIN))
        assertTrue("la isla va con el relleno de afuera", has(d, 1, LineStyle.FILL) && has(d, 1, LineStyle.JOIN))
        assertTrue("el degradado, como relleno sólido", has(d, 2, LineStyle.FILL) && !has(d, 2, LineStyle.JOIN))
        assertEquals(listOf(true, true), spy.hatches.map { it.second })
        assertEquals(2, spy.hatches[0].first.size)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0, 0.0, 0.0), spy.hatches[0].first[0], 1e-12)
        assertEquals(2, d.info.counts["HATCH"])
    }

    @Test fun sombreadoConPatron_entregaSusBordesYSusLineas() {
        fun h(dashCount: Any) = g(0, "HATCH", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 2, "ANSI31", 70, 0, 71, 0, 91, 1, *sq(0.0, 0.0, 10.0),
            75, 1, 76, 1, 52, 0.0, 41, 1.0, 77, 0, 78, 2,
            53, 45.0, 43, 0.0, 44, 0.0, 45, -2.2, 46, 2.2, 79, 0,
            53, 135.0, 43, 1.0, 44, 2.0, 45, 3.0, 46, 4.0, 79, dashCount, 49, 0.5, 49, -0.25,
            47, 0.05, 98, 1, 10, 5.0, 20, 5.0)
        val (d, spy) = spied(doc(h(2)))
        val (loops, solid, pat) = spy.hatches.single()
        assertFalse(solid)
        assertEquals(1, loops.size)
        assertEquals(2, pat.size)
        with(pat[0]) { assertEquals(45.0, angle, 0.0); assertEquals(0.0, bx, 0.0); assertEquals(0.0, by, 0.0); assertEquals(-2.2, ox, 0.0); assertEquals(2.2, oy, 0.0); assertEquals(0, dashes.size) }
        with(pat[1]) { assertEquals(135.0, angle, 0.0); assertEquals(1.0, bx, 0.0); assertEquals(2.0, by, 0.0); assertEquals(3.0, ox, 0.0); assertEquals(4.0, oy, 0.0) }
        assertArrayEquals(doubleArrayOf(0.5, -0.25), pat[1].dashes, 0.0)
        // Lo dibujado: las líneas del patrón, tramos sueltos dentro del cuadrado, a 45° (continuas) y a 135° (trazos de 0,5); ni
        // relleno ni borde (el borde va primero, sin dibujarse: es lo que queda si el patrón no cabe; revisión final).
        assertTrue(d.lines.count > 2)
        assertTrue(has(d, 0, LineStyle.PATTERN) && has(d, 0, LineStyle.NOLINE))
        assertEquals(listOf(P(0.0, 0.0), P(10.0, 0.0), P(10.0, 10.0), P(0.0, 10.0), P(0.0, 0.0)), d.lines.pts(0))
        val dirs = HashSet<Long>()
        for (i in 1 until d.lines.count) {
            assertFalse(has(d, i, LineStyle.FILL))
            assertTrue("tramo de patrón", has(d, i, LineStyle.PATTERN) && !has(d, i, LineStyle.NOLINE))
            val p = d.lines.pts(i)
            assertEquals("un tramo suelto: $p", 2, p.size)
            for (q in p) assertTrue("dentro del cuadrado: $q", q.x in -1e-9..10 + 1e-9 && q.y in -1e-9..10 + 1e-9)
            val len = hypot(p[1].x - p[0].x, p[1].y - p[0].y)
            if (len < 1e-9) continue // un trazo cortado justo en el borde puede quedar en un punto: sin dirección
            val ang = Math.round(Math.toDegrees(atan2(p[1].y - p[0].y, p[1].x - p[0].x)).mod(180.0)) % 180
            assertTrue("a 45° o a 135°: $ang $p", ang == 45L || ang == 135L)
            if (ang == 135L) assertTrue("trazo de 0,5 como mucho", len <= 0.5 + 1e-9)
            dirs += ang
        }
        assertEquals(setOf(45L, 135L), dirs)
        assertEquals(1, d.info.counts["HATCH"])
        assertEquals(0, d.info.damaged)
        // Un patrón dañado (dice 99.999 trazos): sin patrón, quedan los bordes, como antes.
        val (d2, spy2) = spied(doc(h(99_999)))
        assertTrue(spy2.hatches.single().third.isEmpty())
        assertEquals(1, d2.lines.count)
        assertEquals(listOf(P(0.0, 0.0), P(10.0, 0.0), P(10.0, 10.0), P(0.0, 10.0), P(0.0, 0.0)), d2.lines.pts(0))
        assertEquals(0, d2.info.damaged)
    }

    /** Un sombreado sólido de [paths] caminos con [arcs] círculos enteros cada uno; de radio grande: 720 puntos por círculo. */
    private fun sombreadoDeArcos(paths: Int, arcs: Int): String {
        val sb = StringBuilder(g(0, "HATCH", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 2, "SOLID", 70, 1, 71, 0, 91, paths))
        val arc = g(72, 2, 10, 0.0, 20, 0.0, 40, 1e6, 50, 0.0, 51, 360.0, 73, 1)
        repeat(paths) { sb.append(g(92, 0, 93, arcs)); repeat(arcs) { sb.append(arc) }; sb.append(g(97, 0)) }
        return sb.append(g(75, 0, 76, 1, 98, 0)).toString()
    }

    @Test(timeout = 60_000) fun sombreadoDeMillonesDePuntos_seRechazaSinLlenarLaMemoria() {
        // 140.000 círculos (casi un millón de pares): sin tope serían unos cien millones de puntos (1,6 GB). En un camino o
        // repartidos en 2.000: se rechaza entero (dañado, nada a medias) y lo que sigue se lee.
        for (s in listOf(sombreadoDeArcos(1, 140_000), sombreadoDeArcos(2_000, 70))) {
            val d = read(doc(s + line(0.0, 0.0, 1.0, 1.0)))
            assertEquals(1, d.info.damaged)
            assertEquals("solo la línea de después", 1, d.lines.count)
            assertEquals(2, d.lines.pts(0).size)
            assertEquals(1, d.info.counts["LINE"])
        }
        // Uno de 1.000 círculos (720.000 puntos) cabe y se dibuja.
        val d = read(doc(sombreadoDeArcos(1, 1_000)))
        assertEquals(0, d.info.damaged)
        assertEquals(1, d.lines.count)
    }

    // ---------- 4. tapas de fondo ----------

    private fun wipe(vararg clip: Double, type: Int = 2, ux: Double = 4.0, uy: Double = 0.0, vx: Double = 0.0, vy: Double = 2.0) =
        g(0, "WIPEOUT", 8, "0", 100, "AcDbEntity", 100, "AcDbRasterImage", 90, 0, 10, 10.0, 20, 20.0, 30, 0.0, 11, ux, 21, uy, 31, 0.0,
            12, vx, 22, vy, 32, 0.0, 13, 1.0, 23, 1.0, 340, "0", 70, 7, 280, 1, 281, 50, 282, 50, 283, 0, 360, "0", 71, type, 91, clip.size / 2) +
            clip.toList().chunked(2).joinToString("") { (x, y) -> g(14, x, 24, y) }

    @Test fun tapaDeFondo_suBordeVaEnElEspacioDeLaImagen() {
        // Imagen de 1 × 1 píxel en (10, 20), de 4 de ancho (U) y 2 de alto (V). En la imagen la Y va hacia abajo: (−½, ½) es la esquina
        // de abajo a la izquierda y (−½, −½) la de arriba.
        val tri = doubleArrayOf(-0.5, 0.5, 0.5, 0.5, -0.5, -0.5, -0.5, 0.5)
        val e = wipe(*tri) + wipe(-0.5, -0.5, 0.5, 0.5, type = 1) + wipe() + wipe(*tri, ux = 0.0, uy = 4.0, vx = -2.0, vy = 0.0)
        val d = read(doc(e))
        assertEquals(4, d.lines.count)
        assertPts(listOf(P(10.0, 20.0), P(14.0, 20.0), P(10.0, 22.0), P(10.0, 20.0)), d.lines.pts(0))
        val box = setOf(P(10.0, 20.0), P(14.0, 20.0), P(14.0, 22.0), P(10.0, 22.0))
        for (i in 1..2) {
            val p = d.lines.pts(i)
            assertEquals("rectángulo cerrado", 5, p.size); assertEquals(p.first(), p.last())
            assertEquals(if (i == 1) "dos esquinas" else "sin borde: la imagen entera", box, p.dropLast(1).toSet())
        }
        // Girada 90°: U hacia arriba, V hacia la izquierda.
        assertPts(listOf(P(10.0, 20.0), P(10.0, 24.0), P(8.0, 20.0), P(10.0, 20.0)), d.lines.pts(3))
        for (i in 0 until 4) assertTrue(has(d, i, LineStyle.WIPEOUT) && has(d, i, LineStyle.FILL) && has(d, i, LineStyle.NOLINE))
        assertEquals(4, d.info.counts["WIPEOUT"])
        assertNull(d.info.skipped["WIPEOUT"])
        // Sin sus datos no se dibuja: «no se muestra».
        val vacia = read(doc(g(0, "WIPEOUT", 8, "0")))
        assertEquals(0, vacia.lines.count); assertEquals(1, vacia.info.skipped["WIPEOUT"]); assertNull(vacia.info.counts["WIPEOUT"])
    }

    // ---------- 5. foto guardada ----------

    @Test fun fotoGuardada_losBytesDeLos310LleganEnteros() {
        val e = g(0, "AECC_TIN_SURFACE", 5, "2F0", 330, "1F", 100, "AcDbEntity", 8, "TOPO", 92, foto.size) + hex310(foto) +
            g(100, "AeccDbSurfaceTin", 90, 7, 10, 1.0, 20, 2.0) +
            g(0, "AECC_ALIGNMENT", 8, "0", 160, foto.size) + hex310(foto, 100) +
            g(0, "ACAD_PROXY_ENTITY", 8, "0", 100, "AcDbProxyEntity", 90, 498, 91, 500, 92, foto.size) + hex310(foto) +
            g(93, 64, 310, "FFFFFFFFFFFFFFFF", 330, "1F", 94, 0, 95, 0, 70, 0) +
            g(0, "AECC_PROFILE", 8, "0", 92, 100) + hex310(foto) + // dice 100: solo esos
            g(0, "AECC_X", 8, "0", 92, 5, 62, 1, 310, "0011") // el 92 no va pegado al 310: no es foto
        val blk = block("B", g(0, "AECC_POINT", 8, "0", 92, foto.size) + hex310(foto))
        val (d, spy) = spied(doc(e, blocks = blk))
        assertEquals(listOf("AECC_POINT", "AECC_TIN_SURFACE", "AECC_ALIGNMENT", "ACAD_PROXY_ENTITY", "AECC_PROFILE"), spy.photos.map { it.first })
        for (k in 0..3) assertArrayEquals("foto ${spy.photos[k].first}", foto, spy.photos[k].second)
        assertArrayEquals(foto.copyOf(100), spy.photos[4].second)
        assertEquals(1, d.info.skipped["AECC_X"])
    }

    @Test fun fotoGuardada_seCuentaSiDibuja_yLlevaElOrdenDeLasTablas() {
        val t = ltypes + table("LAYER", capa("0"), capa("VIAS"), capa("ANDEN"))
        val (d, spy) = spied(doc(g(0, "AECC_TIN_SURFACE", 8, "VIAS", 92, foto.size) + hex310(foto), tables = t))
        assertEquals(listOf("0", "VIAS", "ANDEN"), spy.layerOrder!!.map { d.layers[it].name })
        assertArrayEquals(intArrayOf(LT_BYBLOCK, LT_BYLAYER, 0, 1, 2), spy.ltOrder)
        // La foto dibujada: su polilínea, en la capa de la entidad; se cuenta como leída.
        assertEquals(1, d.lines.count)
        assertEquals(fotoPts, d.lines.pts(0))
        assertEquals("VIAS", d.layers[d.lines.layer[0]].name)
        assertEquals(1, d.info.counts["AECC_TIN_SURFACE"]); assertNull(d.info.skipped["AECC_TIN_SURFACE"])
    }

    @Test fun fotoGuardada_dañada() {
        val e = g(0, "AECC_A", 8, "0", 92, 4, 310, "ZZ00AA11") + // letra que no es hexadecimal
            g(0, "AECC_B", 8, "0", 92, 4, 310, "ABC") +           // número impar de letras
            g(0, "AECC_C", 8, "0", 92, 1000, 310, "0011223344") + // dice 1000 bytes y trae 5
            g(0, "AECC_D", 8, "0", 92, -7, 310, "0011") +         // tamaño absurdo: se toma lo que trae
            line(0.0, 0.0, 1.0, 1.0)
        val (d, spy) = spied(doc(e))
        assertEquals(listOf("AECC_C", "AECC_D"), spy.photos.map { it.first })
        assertArrayEquals(byteArrayOf(0, 0x11, 0x22, 0x33, 0x44), spy.photos[0].second)
        assertArrayEquals(byteArrayOf(0, 0x11), spy.photos[1].second)
        // Las cuatro, dañadas: las dos primeras por su hexadecimal; las otras dos, porque sus bytes no son una foto.
        assertEquals(4, d.info.damaged)
        for (t in listOf("AECC_A", "AECC_B", "AECC_C", "AECC_D")) assertEquals(t, 1, d.info.skipped[t])
        assertEquals(1, d.lines.count)
    }

    @Test fun desconocida_noGuardaTodosSusPares() {
        // Más pares de los que caben en una entidad (MAX_PAIRS): de lo desconocido solo se guarda lo necesario, así que no se daña.
        val sb = StringBuilder(g(0, "AECC_SURFACE", 8, "TOPO"))
        repeat(1_050_000) { sb.append("1000\nx\n") }
        sb.append(g(92, foto.size)).append(hex310(foto))
        val (d, spy) = spied(doc(sb.toString() + line(0.0, 0.0, 1.0, 1.0)))
        assertEquals(0, d.info.damaged)
        assertArrayEquals(foto, spy.photos.single().second)
        assertEquals(1, d.info.counts["LINE"])
    }

    @Test fun laFotoDeLoQueSeDibujaPorSuCuenta_noSeUsa() {
        val e = g(0, "LINE", 8, "0", 92, 8, 310, "0000000000000000", 10, 0.0, 20, 0.0, 11, 1.0, 21, 0.0)
        val (d, spy) = spied(doc(e))
        assertTrue(spy.photos.isEmpty())
        assertEquals(1, d.lines.count); assertEquals(0, d.info.damaged)
    }

    // ---------- 6. notas con flecha ----------

    /** Una nota con flecha con texto, como la escribe AutoCAD (2013 en adelante). [foto]: los pares de su foto guardada. */
    private fun notaTexto(foto: String = "") = g(0, "MULTILEADER", 5, "2A0", 330, "1F", 100, "AcDbEntity", 8, "NOTAS") + foto +
        g(100, "AcDbMLeader", 270, 2,
            300, "CONTEXT_DATA{", 40, 1.0, 10, 20.0, 20, 12.0, 30, 0.0, 41, 2.5, 140, 3.0, 145, 1.0, 174, 1, 175, 1, 176, 0, 177, 0,
            290, 1, 304, "POZO\\PNo. 3", 11, 0.0, 21, 0.0, 31, 1.0, 340, "11", 12, 21.0, 22, 13.25, 32, 0.0, 13, 1.0, 23, 0.0, 33, 0.0,
            42, 0.0, 43, 0.0, 44, 0.0, 45, 1.0, 170, 1, 90, -1056964608, 171, 1, 172, 5, 91, -939524096, 141, 1.5, 92, 0, 291, 0, 292, 0,
            173, 0, 293, 0, 142, 0.0, 143, 0.0, 294, 0, 295, 0, 296, 0,
            110, 0.0, 120, 0.0, 130, 0.0, 111, 1.0, 121, 0.0, 131, 0.0, 112, 0.0, 122, 1.0, 132, 0.0, 297, 0,
            302, "LEADER{", 290, 1, 291, 1, 10, 18.0, 20, 12.0, 30, 0.0, 11, 1.0, 21, 0.0, 31, 0.0, 90, 0, 40, 2.0,
            304, "LEADER_LINE{", 10, 10.0, 20, 5.0, 30, 0.0, 10, 14.0, 20, 12.0, 30, 0.0, 91, 0, 170, 1, 92, -1056964608, 340, "14",
            171, -2, 40, 0.0, 341, "0", 93, 0,
            305, "}", 271, 0, 303, "}", 272, 9, 273, 9, 301, "}",
            340, "12", 90, 0, 170, 1, 91, -1056964608, 341, "14", 171, -2, 290, 1, 291, 1, 41, 2.0, 42, 3.0, 172, 2, 343, "11",
            173, 1, 95, 1, 174, 1, 175, 0, 92, -1056964608, 292, 0, 93, -1056964608, 10, 1.0, 20, 1.0, 30, 1.0, 43, 0.0, 176, 0,
            293, 0, 294, 0, 178, 0, 179, 1, 45, 1.0, 271, 0, 272, 9, 273, 9)

    @Test fun notaConFlecha_comoLaEscribeAutoCAD() {
        val d = read(doc(notaTexto(), tables = table("LAYER", g(0, "LAYER", 2, "NOTAS", 70, 0, 62, 3))))
        assertEquals(3, d.lines.count)
        val arrow = (0 until 3).single { has(d, it, LineStyle.FILL) }
        val lines = (0 until 3).filter { it != arrow }.map { d.lines.pts(it) }
        // La directriz: de la punta de la flecha, por sus vértices, hasta su último punto; y el «dogleg», 2 hacia la derecha.
        assertTrue(lines.contains(listOf(P(10.0, 5.0), P(14.0, 12.0), P(18.0, 12.0))))
        assertTrue(lines.contains(listOf(P(18.0, 12.0), P(20.0, 12.0))))
        // La flecha: un triángulo relleno sin borde con la punta en el primer vértice, de 3 de largo hacia el segundo.
        val a = d.lines.pts(arrow)
        assertEquals(4, a.size); assertEquals(P(10.0, 5.0), a.first()); assertEquals(a.first(), a.last())
        val u = P(4.0 / sqrt(65.0), 7.0 / sqrt(65.0))
        val base = P(10.0 + 3 * u.x, 5.0 + 3 * u.y)
        assertTrue(near(P((a[1].x + a[2].x) / 2, (a[1].y + a[2].y) / 2), base, 1e-9))
        assertEquals("ancho: un tercio del largo", 1.0, hypot(a[1].x - a[2].x, a[1].y - a[2].y), 1e-9)
        assertTrue(has(d, arrow, LineStyle.NOLINE))
        // El texto del contexto: arriba a la izquierda (adjunto 1), alto 2,5, sin giro.
        val t = d.texts.single()
        assertEquals("POZO\nNo. 3", t.s)
        assertEquals(21.0, t.x, 0.0); assertEquals(13.25, t.y, 0.0); assertEquals(2.5, t.h, 0.0); assertEquals(0.0, t.rot, 1e-12)
        assertEquals(0, t.ha); assertEquals(3, t.va)
        // Colores «por bloque» en la nota: los de la nota, que va por capa (verde).
        for (i in 0 until 3) assertEquals(Aci.rgb(3), d.lines.rgb[i])
        assertEquals(Aci.rgb(3), t.rgb)
        assertEquals(1, d.info.counts["MULTILEADER"]); assertNull(d.info.skipped["MULTILEADER"])
    }

    @Test fun notaConFlecha_deBloque_porSuManejador() {
        val ctx = arrayOf<Any>(100, "AcDbMLeader", 270, 2, 300, "CONTEXT_DATA{", 40, 1.0, 41, 2.5, 140, 3.0, 290, 0, 296, 1,
            341, "1A2", 14, 0.0, 24, 0.0, 34, 1.0, 15, 30.0, 25, 40.0, 35, 0.0, 16, 2.0, 26, 2.0, 36, 1.0, 46, 0.0, 93, -1056964608,
            110, 0.0, 120, 0.0, 130, 0.0, 111, 1.0, 121, 0.0, 131, 0.0, 112, 0.0, 122, 1.0, 132, 0.0, 297, 0,
            302, "LEADER{", 290, 1, 291, 1, 10, 28.0, 20, 40.0, 30, 0.0, 11, 1.0, 21, 0.0, 31, 0.0, 90, 0, 40, 0.0,
            304, "LEADER_LINE{", 10, 20.0, 20, 40.0, 30, 0.0, 91, 0, 305, "}", 303, "}", 301, "}",
            170, 0, 172, 1, 344, "1A2") // directriz invisible (170 = 0): solo el bloque
        val circ = g(0, "CIRCLE", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 40, 1.0)
        // Por la tabla BLOCK_RECORD…
        val br = table("BLOCK_RECORD", g(0, "BLOCK_RECORD", 5, "1A2", 330, "1", 100, "AcDbSymbolTableRecord", 100, "AcDbBlockTableRecord", 2, "GLOBO"))
        val d1 = read(doc(g(0, "MULTILEADER", 8, "0", *ctx), blocks = block("GLOBO", circ), tables = br))
        // …o por el dueño (330) del BLOCK, si no viene la tabla.
        val blk = g(0, "BLOCK", 5, "1A3", 330, "1A2", 8, "0", 2, "GLOBO", 70, 0, 10, 0.0, 20, 0.0, 30, 0.0, 3, "GLOBO") + circ + g(0, "ENDBLK", 8, "0")
        val d2 = read(doc(g(0, "MULTILEADER", 8, "0", *ctx), blocks = blk))
        for (d in listOf(d1, d2)) {
            assertEquals(1, d.lines.count)
            for (p in d.lines.pts(0)) assertEquals("el círculo, a escala 2 en (30, 40)", 2.0, hypot(p.x - 30, p.y - 40), 1e-9)
            assertEquals(1, d.info.counts["MULTILEADER"])
        }
    }

    @Test fun notaConFlecha_conFoto_laUsaPrimero() {
        val (d, spy) = spied(doc(notaTexto(g(92, foto.size) + hex310(foto))))
        assertEquals("MULTILEADER", spy.photos.single().first)
        assertArrayEquals(foto, spy.photos.single().second)
        // Con la foto dibujada, solo la foto: nada de lo propio de la nota.
        assertEquals(1, d.lines.count)
        assertEquals(fotoPts, d.lines.pts(0))
        assertTrue(d.texts.isEmpty())
        assertEquals(1, d.info.counts["MULTILEADER"])
        assertEquals(0, d.info.damaged)
    }

    @Test fun notaConFlecha_conFotoDañada_seDibujaPorSuCuenta() {
        // Hexadecimal malo, o bytes que no son una foto: dañada, y la nota se dibuja por su cuenta, entera y sin restos de la foto.
        for (f in listOf(g(92, 4, 310, "ZZ00AA11"), g(92, 5, 310, "0011223344"))) {
            val d = read(doc(notaTexto(f)))
            assertEquals(1, d.info.damaged)
            assertEquals(3, d.lines.count)
            assertEquals("POZO\nNo. 3", d.texts.single().s)
            assertEquals(1, d.info.counts["MULTILEADER"]); assertNull(d.info.skipped["MULTILEADER"])
        }
    }

    @Test fun notaConFlecha_sinNada_noSeMuestra() {
        val d = read(doc(g(0, "MULTILEADER", 8, "0", 100, "AcDbMLeader", 270, 2)))
        assertEquals(0, d.lines.count + d.texts.size)
        assertEquals(1, d.info.skipped["MULTILEADER"]); assertNull(d.info.counts["MULTILEADER"])
    }

    // ---------- 7. MLINE ----------

    private val r = sqrt(0.5)
    /** Un vértice de MLINE: punto, dirección del tramo, inglete y los parámetros de cada elemento. */
    private fun mv(x: Double, y: Double, dx: Double, dy: Double, mx: Double, my: Double, vararg el: DoubleArray) =
        g(11, x, 21, y, 31, 0.0, 12, dx, 22, dy, 32, 0.0, 13, mx, 23, my, 33, 0.0) +
            el.joinToString("") { p -> g(74, p.size) + p.joinToString("") { g(41, it) } + g(75, 0) }
    private fun mline(flags: Int = 1, elements: Any = 2, first: DoubleArray = doubleArrayOf(0.5, 0.0), extra: String = "") =
        g(0, "MLINE", 8, "0", 100, "AcDbMline", 2, "STANDARD", 340, "18", 40, 1.0, 70, 1, 71, flags, 72, 3, 73, elements,
            10, 0.0, 20, 0.0, 30, 0.0, 210, 0.0, 220, 0.0, 230, 1.0) + extra +
            mv(0.0, 0.0, 1.0, 0.0, 0.0, 1.0, first, doubleArrayOf(-0.5, 0.0)) +
            // En la esquina el inglete va a 45°: para quedar a 0,5 del eje, 0,5·√2 por él.
            mv(10.0, 0.0, 0.0, 1.0, -r, r, doubleArrayOf(r, 0.0), doubleArrayOf(-r, 0.0)) +
            mv(10.0, 10.0, 0.0, 1.0, -1.0, 0.0, doubleArrayOf(0.5, 0.0), doubleArrayOf(-0.5, 0.0))

    @Test fun mline_cadaElementoPorSusVertices() {
        val d = read(doc(mline()))
        assertEquals(2, d.lines.count)
        assertPts(listOf(P(0.0, 0.5), P(9.5, 0.5), P(9.5, 10.0)), d.lines.pts(0))
        assertPts(listOf(P(0.0, -0.5), P(10.5, -0.5), P(10.5, 10.0)), d.lines.pts(1))
        assertEquals(1, d.info.counts["MLINE"]); assertNull(d.info.skipped["MLINE"])
        // Cerrada (71 & 2): vuelve al primero.
        val c = read(doc(mline(flags = 3)))
        assertPts(listOf(P(0.0, 0.5), P(9.5, 0.5), P(9.5, 10.0), P(0.0, 0.5)), c.lines.pts(0))
    }

    @Test fun mline_conCortes() {
        // El primer elemento, en el primer tramo: se dibuja de 0 a 3 y desde 5 hasta el vértice siguiente.
        val d = read(doc(mline(first = doubleArrayOf(0.5, 0.0, 3.0, 5.0))))
        assertEquals(3, d.lines.count)
        assertPts(listOf(P(0.0, 0.5), P(3.0, 0.5)), d.lines.pts(0))
        assertPts(listOf(P(5.0, 0.5), P(9.5, 0.5), P(9.5, 10.0)), d.lines.pts(1))
        assertPts(listOf(P(0.0, -0.5), P(10.5, -0.5), P(10.5, 10.0)), d.lines.pts(2))
    }

    @Test(timeout = 10_000) fun mline_conConteosAbsurdos_noSeCuelga() {
        val muchos = mline(elements = 100_000)
        val params = g(0, "MLINE", 8, "0", 71, 1, 72, 2, 73, 1, 11, 0.0, 21, 0.0, 12, 1.0, 22, 0.0, 13, 0.0, 23, 1.0, 74, 999_999_999, 41, 0.0)
        val relleno = g(0, "MLINE", 8, "0", 71, 1, 72, 2, 73, 1, 11, 0.0, 21, 0.0, 12, 1.0, 22, 0.0, 13, 0.0, 23, 1.0, 74, 1, 41, 0.0, 75, 999_999_999)
        val vertices = mline().replaceFirst("72\n3\n", "72\n2000000000\n") // el conteo de vértices no se cree: se leen los que hay
        val d = read(doc(muchos + params + relleno + vertices))
        assertEquals(3, d.info.damaged)
        assertEquals(3, d.info.skipped["MLINE"])
        assertEquals(1, d.info.counts["MLINE"])
        assertEquals(2, d.lines.count)
    }

    // ---------- 8. líneas sin fin ----------

    @Test fun xlineYRay_seRecortanAlPlano_enUnBloqueNo() {
        val e = line(0.0, 0.0, 100.0, 100.0) +
            g(0, "XLINE", 8, "0", 100, "AcDbXline", 10, 50.0, 20, 50.0, 30, 0.0, 11, 1.0, 21, 0.0, 31, 0.0) +
            g(0, "RAY", 8, "0", 100, "AcDbRay", 10, 50.0, 20, 50.0, 30, 0.0, 11, 0.0, 21, 1.0, 31, 0.0)
        val blk = block("B", g(0, "XLINE", 8, "0", 10, 0.0, 20, 0.0, 11, 1.0, 21, 0.0))
        val d = read(doc(e, blocks = blk))
        assertEquals(3, d.lines.count)
        assertPts(listOf(P(-10.0, 50.0), P(110.0, 50.0)), d.lines.pts(1))
        assertPts(listOf(P(50.0, 50.0), P(50.0, 110.0)), d.lines.pts(2))
        assertEquals(1, d.info.counts["XLINE"]); assertEquals(1, d.info.counts["RAY"])
        assertEquals("la del bloque no se muestra", 1, d.info.skipped["XLINE"])
    }

    // ---------- 9. mallas ----------

    @Test fun mallaDeCaras_lasAristasVisiblesSinRepetir() {
        fun v(x: Double, y: Double) = g(0, "VERTEX", 8, "0", 10, x, 20, y, 30, 0.0, 70, 192)
        fun f(a: Int, b: Int, c: Int) = g(0, "VERTEX", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 70, 128, 71, a, 72, b, 73, c)
        // Dos triángulos con la diagonal (1-3) invisible en los dos: queda el cuadrado.
        val pf = g(0, "POLYLINE", 8, "0", 66, 1, 10, 0.0, 20, 0.0, 30, 0.0, 70, 64, 71, 4, 72, 2) +
            v(0.0, 0.0) + v(1.0, 0.0) + v(1.0, 1.0) + v(0.0, 1.0) + f(1, 2, -3) + f(-1, 3, 4) + f(9, 99, 1) + g(0, "SEQEND", 8, "0")
        val d = read(doc(pf))
        val s = segs(d)
        assertEquals("cada arista una vez: $s", 4, s.size)
        assertEquals(setOf(setOf(P(0.0, 0.0), P(1.0, 0.0)), setOf(P(1.0, 0.0), P(1.0, 1.0)), setOf(P(1.0, 1.0), P(0.0, 1.0)), setOf(P(0.0, 1.0), P(0.0, 0.0))), s.toSet())
        assertEquals("unidas en una polilínea", 1, d.lines.count)
        assertEquals(1, d.info.counts["POLYLINE"]); assertTrue(d.info.skipped.isEmpty())
    }

    @Test fun mallaMxN_filasYColumnasConSusCierres() {
        fun mesh(flags: Int) = g(0, "POLYLINE", 8, "0", 66, 1, 10, 0.0, 20, 0.0, 30, 0.0, 70, flags, 71, 2, 72, 3) +
            listOf(0.0 to 0.0, 1.0 to 0.0, 2.0 to 0.0, 0.0 to 1.0, 1.0 to 1.0, 2.0 to 1.0).joinToString("") { (x, y) -> g(0, "VERTEX", 8, "0", 10, x, 20, y, 30, 0.0, 70, 64) } +
            g(0, "SEQEND", 8, "0")
        val d = read(doc(mesh(16)))
        assertEquals(5, d.lines.count)
        assertEquals(listOf(P(0.0, 0.0), P(1.0, 0.0), P(2.0, 0.0)), d.lines.pts(0))
        assertEquals(listOf(P(0.0, 1.0), P(1.0, 1.0), P(2.0, 1.0)), d.lines.pts(1))
        assertEquals(listOf(P(0.0, 0.0), P(0.0, 1.0)), d.lines.pts(2))
        // Cerrada en N (70 & 32): cada fila vuelve a su primer punto.
        val c = read(doc(mesh(16 or 32)))
        assertEquals(listOf(P(0.0, 0.0), P(1.0, 0.0), P(2.0, 0.0), P(0.0, 0.0)), c.lines.pts(0))
        // Más filas de las que hay vértices: dañada.
        val bad = read(doc(mesh(16).replaceFirst("71\n2\n", "71\n9\n")))
        assertEquals(0, bad.lines.count); assertEquals(1, bad.info.damaged)
    }

    @Test fun mesh_lasAristasDeSuMallaDeBase() {
        val verts = arrayOf<Any>(92, 4, 10, 0.0, 20, 0.0, 30, 0.0, 10, 2.0, 20, 0.0, 30, 0.0, 10, 2.0, 20, 2.0, 30, 0.0, 10, 0.0, 20, 2.0, 30, 0.0)
        // Con una foto guardada antes (su 92 no es el de los vértices) y sin aristas propias: las de la cara.
        val m1 = g(0, "MESH", 8, "0", 92, 8, 310, "0000000000000000", 100, "AcDbSubDMesh", 71, 2, 72, 0, 91, 0, *verts,
            93, 5, 90, 4, 90, 0, 90, 1, 90, 2, 90, 3, 94, 0, 95, 0, 90, 0)
        // Con sus aristas (94): solo esas.
        val m2 = g(0, "MESH", 8, "0", 100, "AcDbSubDMesh", 71, 2, 72, 0, 91, 0, *verts, 93, 5, 90, 4, 90, 0, 90, 1, 90, 2, 90, 3,
            94, 2, 90, 0, 90, 1, 90, 2, 90, 3, 95, 0, 90, 0)
        val d1 = read(doc(m1)); val d2 = read(doc(m2))
        assertEquals(4, segs(d1).size); assertEquals(4, segs(d1).toSet().size)
        assertEquals(setOf(setOf(P(0.0, 0.0), P(2.0, 0.0)), setOf(P(2.0, 2.0), P(0.0, 2.0))), segs(d2).toSet())
        assertEquals(1, d1.info.counts["MESH"]); assertEquals(0, d1.info.damaged)
    }

    // ---------- 10. lo que se dibuja ya no sale en «no se muestran» ----------

    @Test fun loQueSeDibuja_noSaleEnNoSeMuestran() {
        val e = g(0, "XLINE", 8, "0", 10, 0.0, 20, 0.0, 11, 1.0, 21, 0.0) + g(0, "RAY", 8, "0", 10, 0.0, 20, 0.0, 11, 0.0, 21, 1.0) +
            mline() + wipe() + notaTexto() + g(0, "SOLID", 8, "0", 10, 0.0, 20, 0.0, 11, 1.0, 21, 0.0, 12, 0.0, 22, 1.0)
        val d = read(doc(e))
        assertTrue("no se muestran: ${d.info.skipped}", d.info.skipped.isEmpty())
        for (t in listOf("XLINE", "RAY", "MLINE", "WIPEOUT", "MULTILEADER", "SOLID")) assertEquals(t, 1, d.info.counts[t])
        assertEquals(0, d.info.damaged)
    }

    // ---------- dañados ----------

    /** Todo lo nuevo junto, para dañarlo. */
    private fun rico(): String {
        val pf = g(0, "POLYLINE", 8, "0", 66, 1, 70, 64) + g(0, "VERTEX", 8, "0", 10, 0.0, 20, 0.0, 70, 192) + g(0, "VERTEX", 8, "0", 10, 1.0, 20, 0.0, 70, 192) +
            g(0, "VERTEX", 8, "0", 10, 1.0, 20, 1.0, 70, 192) + g(0, "VERTEX", 8, "0", 70, 128, 71, 1, 72, 2, 73, 3) + g(0, "SEQEND", 8, "0")
        val pat = g(0, "HATCH", 8, "0", 2, "ANSI31", 70, 0, 71, 0, 91, 1, *sq(0.0, 0.0, 10.0), 75, 1, 76, 1, 78, 1, 53, 45.0, 43, 0.0, 44, 0.0,
            45, -2.2, 46, 2.2, 79, 2, 49, 1.0, 49, -0.5, 98, 0)
        val e = line(0.0, 0.0, 10.0, 10.0, "EJES", 6, "TRAZOS", 370, 50, 48, 2.0) + notaTexto(g(92, foto.size) + hex310(foto)) + notaTexto() +
            mline(first = doubleArrayOf(0.5, 0.0, 3.0, 5.0)) + wipe(-0.5, 0.5, 0.5, 0.5, -0.5, -0.5) + pat + pf +
            g(0, "AECC_TIN_SURFACE", 8, "VIAS", 92, foto.size) + hex310(foto) + g(0, "XLINE", 8, "0", 10, 0.0, 20, 0.0, 11, 1.0, 21, 0.0) +
            g(0, "MESH", 8, "0", 100, "AcDbSubDMesh", 91, 0, 92, 3, 10, 0.0, 20, 0.0, 10, 1.0, 20, 0.0, 10, 1.0, 20, 1.0, 93, 4, 90, 3, 90, 0, 90, 1, 90, 2)
        val t = ltypes + table("LAYER", capa("EJES", 6, "TRAZOS", 370, 50), capa("VIAS"))
        return doc(e, tables = t, header = g(9, "\$LTSCALE", 40, 0.5), blocks = block("B", g(0, "AECC_POINT", 8, "0", 92, foto.size) + hex310(foto)))
    }

    @Test fun elArchivoRico_seLeeEntero() {
        val d = read(rico())
        assertEquals(0, d.info.damaged)
        assertFalse(d.info.truncated)
        assertEquals(2, d.info.counts["MULTILEADER"])
        for (t in listOf("LINE", "MLINE", "WIPEOUT", "HATCH", "POLYLINE", "XLINE", "MESH", "AECC_TIN_SURFACE")) assertEquals(t, 1, d.info.counts[t])
        assertTrue("no se muestran: ${d.info.skipped}", d.info.skipped.isEmpty())
    }

    @Test fun bloqueConPuntoBaseDañado_noTumbaLaLectura() {
        val blk = g(0, "BLOCK", 8, "0", 2, "B", 70, 0, 10, "0.A", 20, 0.0, 30, 0.0, 3, "B") + line(0.0, 0.0, 1.0, 0.0) + g(0, "ENDBLK", 8, "0")
        val d = read(doc(g(0, "INSERT", 8, "0", 2, "B", 10, 5.0, 20, 5.0), blocks = blk))
        assertEquals(1, d.info.damaged)
        assertEquals(listOf(P(5.0, 5.0), P(6.0, 5.0)), d.lines.pts(0))
    }

    @Test(timeout = 120_000) fun alAzarYCortados_noSeCuelganNiCierranLaApp() {
        val base = rico().toByteArray(Charsets.ISO_8859_1)
        val rnd = Random(24)
        val junk = "0123456789-.eE\n ZzAF".toByteArray(Charsets.ISO_8859_1)
        repeat(400) { k ->
            val b = if (k % 3 == 0) base.copyOf(rnd.nextInt(base.size)) else base.copyOf().also { c ->
                repeat(1 + rnd.nextInt(40)) { c[rnd.nextInt(c.size)] = junk[rnd.nextInt(junk.size)] }
            }
            val e = runCatching { DxfReader.read(b.inputStream()) }.exceptionOrNull()
            assertTrue("vuelta $k: $e", e == null || e is DxfError)
        }
    }
}
