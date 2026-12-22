package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.LT_BYBLOCK
import co.buildlog.app.sketch.dxfin.LT_BYLAYER
import co.buildlog.app.sketch.dxfin.LineStyle
import co.buildlog.app.sketch.dxfin.PatLine
import co.buildlog.app.sketch.dxfin.PlanBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.random.Random

/**
 * El lector de DWG de la 0.24.0 con bytes armados a mano: grosores, banderas de tipo de línea, $LTSCALE del encabezado y un DWG 2000
 * pequeño hecho aquí (capas, tipos de línea, sus tablas y una entidad de cada clase nueva: SOLID, sombreados, MLINE, mallas, XLINE,
 * RAY y fotos guardadas, también con tamaños que mienten), entero y dañado al azar.
 */
class DwgLector024Test {

    /** Escribe bits en orden (el más alto primero), como los guarda el DWG. */
    private class W {
        private var buf = ByteArray(64)
        var size = 0; private set
        fun bit(v: Int) = apply {
            if (size == buf.size * 8) buf = buf.copyOf(buf.size * 2)
            if (v and 1 != 0) buf[size ushr 3] = (buf[size ushr 3].toInt() or (0x80 ushr (size and 7))).toByte()
            size++
        }
        fun bits(v: Int, n: Int) = apply { for (k in n - 1 downTo 0) bit(v ushr k) }
        fun rc(v: Int) = bits(v and 0xFF, 8)
        fun rs(v: Int) = apply { rc(v); rc(v ushr 8) }
        fun rl(v: Long) = apply { for (k in 0 until 4) rc((v ushr (8 * k)).toInt()) }
        fun rd(v: Double) = apply { val l = java.lang.Double.doubleToRawLongBits(v); for (k in 0 until 8) rc((l ushr (8 * k)).toInt()) }
        fun bb(v: Int) = bits(v, 2)
        fun bs(v: Int) = apply { when { v == 0 -> bb(2); v == 256 -> bb(3); v in 1..255 -> { bb(1); rc(v) }; else -> { bb(0); rs(v) } } }
        fun bl(v: Long) = apply { when { v == 0L -> bb(2); v in 1..255 -> { bb(1); rc(v.toInt()) }; else -> { bb(0); rl(v) } } }
        fun bd(v: Double) = apply { when (v) { 1.0 -> bb(1); 0.0 -> bb(2); else -> { bb(0); rd(v) } } }
        /** Doble con valor por defecto, siempre entero (el código 3). */
        fun dd(v: Double) = apply { bb(3); rd(v) }
        fun bd3(x: Double, y: Double, z: Double = 0.0) = apply { bd(x); bd(y); bd(z) }
        fun tv(s: String) = apply { bs(s.length); s.forEach { rc(it.code) } }
        fun h(code: Int, v: Long) = apply {
            var n = 0
            while (n < 8 && (v ushr (8 * n)) != 0L) n++
            rc((code shl 4) or n)
            for (k in n - 1 downTo 0) rc((v ushr (8 * k)).toInt())
        }
        fun w(o: W) = apply { for (k in 0 until o.size) bit((o.buf[k ushr 3].toInt() ushr (7 - (k and 7))) and 1) }
        fun bytes(): ByteArray = buf.copyOf((size + 7) / 8)
    }

    private fun le32(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

    /** Un DWG 2000 armado a mano, sección por sección: objetos (en orden de número), mapa, clases y encabezado. */
    private class Dwg {
        val objs = java.io.ByteArrayOutputStream()
        val map = ArrayList<Pair<Long, Int>>()
        val classes = ArrayList<Pair<Int, String>>()

        fun obj(type: Int, handle: Long, data: W.() -> Unit, refs: W.() -> Unit = {}) {
            val head = W().bs(type)
            val body = W().h(0, handle).bs(0).apply(data)
            val b = W().w(head).rl((head.size + 32 + body.size).toLong()).w(body).apply(refs).bytes()
            require(b.size < 0x8000)
            map += handle to objs.size()
            objs.write(b.size and 0xFF); objs.write(b.size ushr 8)
            objs.write(b); objs.write(0); objs.write(0)
        }

        /** Objeto de tabla: lo común (sin reactores) y el nombre. */
        fun table(type: Int, handle: Long, name: String, more: W.() -> Unit, refs: W.() -> Unit = {}) =
            obj(type, handle, { bl(0); tv(name); bit(0); bs(0); bit(0); more() }, refs)

        fun layer(handle: Long, name: String, lt: Long, lwIndex: Int = 31) =
            table(51, handle, name, { bs(lwIndex shl 5); bs(7) }) { h(4, 2); h(3, 0); h(5, 0); h(5, 0); h(5, lt) }

        fun ltype(handle: Long, name: String, length: Double, vararg dashes: Double) =
            table(57, handle, name, { tv(""); bd(length); rc(65); rc(dashes.size); for (d in dashes) { bd(d); bs(0); rd(0.0); rd(0.0); bd(1.0); bd(0.0); bs(0) } })

        fun control(type: Int, handle: Long, vararg entries: Long) =
            obj(type, handle, { bl(0); bs(entries.size) }) { h(4, 0); h(3, 0); for (e in entries) h(2, e) }

        fun block(handle: Long, name: String) = table(49, handle, name, { bit(0); bit(0); bit(0); bit(0); bit(0); bd3(0.0, 0.0) })

        /**
         * Entidad: en el espacio modelo ([owner] 0), en un bloque o en las presentaciones ([paper]); con foto guardada ([photo]) o solo
         * su tamaño ([photoSize], miente); visible o no.
         */
        fun ent(type: Int, handle: Long, layer: Long, owner: Long = 0, ltFlags: Int = 0, ltH: Long = 0, lts: Double = 1.0, lw: Int = 29,
                photo: ByteArray? = null, photoSize: Long = photo?.size?.toLong() ?: 0, paper: Boolean = false, invisible: Boolean = false,
                refs: W.() -> Unit = {}, data: W.() -> Unit = {}) =
            obj(type, handle, {
                if (photoSize > 0) { bit(1); rl(photoSize); photo?.forEach { rc(it.toInt()) } } else bit(0)
                bb(if (paper) 1 else if (owner == 0L) 2 else 0); bl(0); bit(1); bs(256); bd(lts); bb(ltFlags); bb(0); bs(if (invisible) 1 else 0); rc(lw)
                data()
            }) { if (owner != 0L) h(4, owner); h(3, 0); h(5, layer); if (ltFlags == 3) h(5, ltH); refs() }

        fun sections(header: ByteArray): DwgSections {
            val cw = W()
            for ((num, dxf) in classes) { cw.bs(num); cw.bs(0); cw.tv("App"); cw.tv("AcDbCosa"); cw.tv(dxf); cw.bit(0); cw.bs(0x1F2) }
            val cb = cw.bytes()
            val cls = ByteArray(16) + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(cb.size).array() + cb + ByteArray(2)
            val body = java.io.ByteArrayOutputStream()
            var lh = 0L; var lo = 0L
            for ((h, o) in map) {
                var d = h - lh
                while (d >= 0x80) { body.write(((d and 0x7F) or 0x80).toInt()); d = d ushr 7 }
                body.write(d.toInt())
                var x = o - lo
                while (x >= 0x40) { body.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7 }
                body.write(x.toInt())
                lh = h; lo = o.toLong()
            }
            val mb = body.toByteArray()
            val size = mb.size + 2
            val handles = byteArrayOf((size ushr 8).toByte(), size.toByte()) + mb + byteArrayOf(0, 0, 0, 2, 0, 0)
            return DwgSections(Ver.R2000, 0, header, cls, handles, ArrayBytes(objs.toByteArray()))
        }
    }

    /** El encabezado hasta $LTSCALE (y uno más), como lo escribe [ver]; [shadedge] fuera de 0 a 3 lo hace no creíble. */
    private fun header(ver: Ver, lts: Double, shadedge: Int = 3): ByteArray {
        val w = W()
        if (ver >= Ver.R2007) w.rl(0)
        if (ver >= Ver.R2013) w.bits(0, 3)
        w.bd(412148564080.0); w.bd(1.0); w.bd(1.0); w.bd(1.0)
        if (ver < Ver.R2007) { w.tv("m"); w.tv(""); w.tv(""); w.tv("") }
        w.bl(24); w.bl(0)
        if (ver < Ver.R2004) w.h(5, 0)
        repeat(if (ver >= Ver.R2004) 21 else 20) { w.bit(1) }
        for (v in intArrayOf(0, 3020, 2, 4, 0, 0, 1, 0)) w.bs(v)
        if (ver >= Ver.R2004) repeat(3) { w.bl(0) }
        for (v in intArrayOf(0, 0, 0, 0, 0, 8, 6, 6, 6, 6, 6, 6, shadedge, 70, 0, 64, 4, 0, 50)) w.bs(v)
        w.bd(lts); w.bd(0.2)
        val b = w.bytes()
        return ByteArray(16) + le32(b.size) + (if (ver >= Ver.R2010) le32(0) else ByteArray(0)) + b + ByteArray(32)
    }

    /** Una foto guardada con los comandos [cmds] (tipo y datos de cada uno). */
    private fun pg(vararg cmds: Pair<Int, ByteArray>): ByteArray {
        val size = 8 + cmds.sumOf { 8 + it.second.size }
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).putInt(size).putInt(cmds.size)
        for ((t, d) in cmds) b.putInt(8 + d.size).putInt(t).put(d)
        return b.array()
    }
    private fun buf(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
    /** Comando con un entero: 16 capa, 18 tipo de línea… */
    private fun cmd(t: Int, v: Int) = t to le32(v)
    /** Comando 6: polilínea de los puntos [pts] (x, y…). */
    private fun poly(vararg pts: Double): Pair<Int, ByteArray> {
        val b = buf(4 + 12 * pts.size).putInt(pts.size / 2)
        for (k in 0 until pts.size / 2) b.putDouble(pts[2 * k]).putDouble(pts[2 * k + 1]).putDouble(0.0)
        return 6 to b.array()
    }
    /** Comando 10: texto de una línea en (x, y). */
    private fun text(x: Double, y: Double, s: String): Pair<Int, ByteArray> {
        val chars = (s.length + 4) / 4 * 4
        val b = buf(9 * 8 + 8 + 16 + chars)
        for (v in doubleArrayOf(x, y, 0.0, 0.0, 0.0, 1.0, 1.0, 0.0, 0.0, 0.5, 1.0, 0.0)) b.putDouble(v)
        s.forEach { b.put(it.code.toByte()) }
        return 10 to b.array()
    }
    private fun photo(vararg pts: Double) = pg(poly(*pts))

    // Fotos del DWG de muestra.
    private val wipe = photo(50.0, 0.0, 51.0, 0.0, 51.0, 1.0, 50.0, 1.0, 50.0, 0.0)
    private val prox = photo(60.0, 0.0, 61.0, 1.0)
    /** Nombra capas y tipos de línea por su lugar en las tablas: el 3 de capas (TRAZOS) y el 4 de tipos (DASHED), y luego el 2 de
     * capas, que no se pudo leer (queda la de la entidad), y «por capa». */
    private val named = pg(cmd(16, 3), cmd(18, 4), poly(70.0, 0.0, 71.0, 0.0), cmd(16, 2), cmd(18, 32767), poly(70.0, 1.0, 71.0, 1.0))
    /** Lo que AutoCAD guarda cuando no supo dibujar el objeto: un recuadro y el nombre técnico de la clase. */
    private val marker = pg(poly(80.0, 0.0, 81.0, 0.0, 81.0, 1.0, 80.0, 1.0, 80.0, 0.0), text(80.0, 0.0, "AcDbMLeader"))

    private fun sample(): Dwg = Dwg().apply {
        classes += 500 to "WIPEOUT"; classes += 501 to "AECC_COSA"; classes += 502 to "MULTILEADER"
        // La tabla de capas, con una sin nombre (0x21) en el tercer lugar y una borrada (referencia nula, no cuenta) en el cuarto.
        control(50, 0x02, 0x10, 0x19, 0x21, 0x00, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18, 0x00)
        // La tabla de tipos de línea: los suyos (uno que no está, 0x7F) y al final «por bloque» y «por capa» (como en los DWG reales).
        control(56, 0x05, 0x1C, 0x7F, 0x00, 0x1D, 0x1E, 0x00, 0x1A, 0x1B)
        layer(0x10, "0", 0x1C)
        layer(0x11, "TRAZOS", 0x1D, lwIndex = 5)
        layer(0x12, "RELLENO", 0x1C); layer(0x13, "SOMBRA", 0x1C); layer(0x14, "PATRON", 0x1C); layer(0x15, "MULTI", 0x1C)
        layer(0x16, "CARAS", 0x1C); layer(0x17, "MALLA", 0x1C); layer(0x18, "SINFIN", 0x1C); layer(0x19, "FOTO", 0x1C)
        ltype(0x1A, "ByBlock", 0.0); ltype(0x1B, "ByLayer", 0.0); ltype(0x1C, "Continuous", 0.0)
        ltype(0x1D, "DASHED", 0.75, 0.5, -0.25)
        // Su largo no es la suma de sus trazos: queda continua.
        ltype(0x1E, "MALO", 3.0, 0.5, -0.25)
        block(0x1F, "*Model_Space"); block(0x20, "B1")
        layer(0x21, "", 0x1C)
        // Un bloque que nadie inserta.
        block(0x22, "SIN_USAR")
        fun line(h: Long, layer: Long, y: Double, flags: Int, ltH: Long = 0, lts: Double = 1.0, lw: Int = 29) =
            ent(19, h, layer, ltFlags = flags, ltH = ltH, lts = lts, lw = lw) { bit(1); rd(0.0); dd(4.0); rd(y); dd(y) }
        line(0x30, 0x11, 0.0, 3, 0x1D, lts = 2.0, lw = 9)
        line(0x31, 0x11, 1.0, 0)
        line(0x32, 0x10, 2.0, 1, lw = 30)
        line(0x33, 0x10, 3.0, 2, lw = 31)
        line(0x34, 0x10, 4.0, 3, 0x1E, lw = 0)
        ent(31, 0x35, 0x12) { bit(1); bd(0.0); rd(0.0); rd(0.0); rd(1.0); rd(0.0); rd(0.0); rd(1.0); rd(1.0); rd(1.0); bit(1) }
        // Sombreado sólido: un borde de polilínea cerrada.
        ent(78, 0x36, 0x13) {
            bd(0.0); bd3(0.0, 0.0, 1.0); tv("SOLID"); bit(1); bit(0); bl(1)
            bl(2); bit(0); bit(1); bl(4); for ((x, y) in listOf(10.0 to 10.0, 12.0 to 10.0, 12.0 to 12.0, 10.0 to 12.0)) { rd(x); rd(y) }
            bl(0); bs(0); bs(1)
        }
        // Sombreado con patrón (una línea a 45°, con trazo y hueco): un borde de cuatro lados.
        ent(78, 0x37, 0x14) {
            bd(0.0); bd3(0.0, 0.0, 1.0); tv("ANSI31"); bit(0); bit(0); bl(1)
            bl(1); bl(4)
            val c = listOf(20.0 to 10.0, 22.0 to 10.0, 22.0 to 12.0, 20.0 to 12.0)
            for (k in 0 until 4) { rc(1); rd(c[k].first); rd(c[k].second); rd(c[(k + 1) % 4].first); rd(c[(k + 1) % 4].second) }
            bl(0); bs(1); bs(1); bd(0.0); bd(1.0); bit(0); bs(1)
            bd(PI / 4); bd(0.0); bd(0.0); bd(-2.245); bd(2.245); bs(2); bd(1.0); bd(-0.5)
        }
        // Líneas múltiples: una abierta de dos elementos (±1) y una cerrada de un elemento.
        ent(47, 0x38, 0x15) {
            bd(1.0); rc(0); bd3(0.0, 20.0); bd3(0.0, 0.0, 1.0); bs(1); rc(2); bs(3)
            for (x in listOf(0.0, 10.0, 20.0)) { bd3(x, 20.0); bd3(1.0, 0.0); bd3(0.0, 1.0); for (d in listOf(1.0, -1.0)) { bs(2); bd(d); bd(0.0); bs(0) } }
        }
        ent(47, 0x39, 0x15) {
            bd(1.0); rc(0); bd3(0.0, 40.0); bd3(0.0, 0.0, 1.0); bs(3); rc(1); bs(4)
            for ((x, y) in listOf(0.0 to 40.0, 10.0 to 40.0, 10.0 to 50.0, 0.0 to 50.0)) { bd3(x, y); bd3(1.0, 0.0); bd3(0.0, 1.0); bs(1); bd(0.0); bs(0) }
        }
        // Malla de caras: un cuadrado en dos triángulos, con la diagonal escondida.
        ent(29, 0x3A, 0x16, refs = { h(4, 0x3B); h(4, 0x40); h(3, 0x41) }) { bs(4); bs(2) }
        for ((k, p) in listOf(30.0 to 0.0, 31.0 to 0.0, 31.0 to 1.0, 30.0 to 1.0).withIndex())
            ent(13, 0x3BL + k, 0x16, owner = 0x3A) { rc(192); bd3(p.first, p.second) }
        ent(14, 0x3F, 0x16, owner = 0x3A) { bs(1); bs(2); bs(0x10000 - 3); bs(0) }
        ent(14, 0x40, 0x16, owner = 0x3A) { bs(0x10000 - 1); bs(3); bs(4); bs(0) }
        // Malla de 2 × 3.
        ent(30, 0x42, 0x17, refs = { h(4, 0x43); h(4, 0x48); h(3, 0x49) }) { bs(16); bs(0); bs(2); bs(3); bs(0); bs(0) }
        for (a in 0 until 2) for (b in 0 until 3) ent(12, 0x43L + a * 3 + b, 0x17, owner = 0x42) { rc(64); bd3(40.0 + b, a.toDouble()) }
        ent(41, 0x4A, 0x18) { bd3(5.0, 5.0); bd3(1.0, 1.0) }
        ent(40, 0x4B, 0x18) { bd3(5.0, 5.0); bd3(0.0, 1.0) }
        // Fotos guardadas: tapa de fondo, entidad «proxy» y un objeto de otro programa sin foto.
        ent(500, 0x4C, 0x19, photo = wipe)
        ent(498, 0x4D, 0x19, photo = prox)
        ent(501, 0x4E, 0x19)
        // Tamaños que mienten: más que el objeto y más de 64 MB.
        ent(500, 0x4F, 0x19, photoSize = 5000)
        ent(501, 0x50, 0x19, photoSize = 65L shl 20)
        // El bloque B1, insertado en el espacio modelo: adentro una línea sin fin (no se muestra) y una tapa de fondo.
        ent(7, 0x51, 0x10, refs = { h(5, 0x20) }) { bd3(0.0, 0.0); bb(3); bd(0.0); bd3(0.0, 0.0, 1.0); bit(0) }
        ent(41, 0x52, 0x10, owner = 0x20) { bd3(1.0, 1.0); bd3(1.0, 0.0) }
        ent(500, 0x53, 0x19, owner = 0x20, photo = wipe)
        // Línea múltiple con conteos absurdos (65.535 vértices de 255 elementos en unos pocos bytes).
        ent(47, 0x55, 0x15) { bd(1.0); rc(0); bd3(0.0, 0.0); bd3(0.0, 0.0, 1.0); bs(1); rc(255); bs(65535) }
        // Foto que nombra capas y tipos de línea; foto que es solo un marcador; línea con un tipo de línea que no está (0x7E).
        ent(498, 0x56, 0x19, photo = named)
        ent(502, 0x57, 0x19, photo = marker)
        line(0x58, 0x11, 5.0, 3, 0x7E)
        // Tapas de fondo con foto en las presentaciones, en el bloque sin usar e invisible: como lo que la app dibuja por su cuenta.
        ent(500, 0x59, 0x19, paper = true, photo = wipe)
        ent(500, 0x5B, 0x19, owner = 0x22, photo = wipe)
        ent(500, 0x5C, 0x19, photo = wipe, invisible = true)
    }

    private class Seen : DwgProbe {
        val photos = ArrayList<Triple<String, Long, ByteArray>>()
        val layers = HashMap<Long, Int>()
        val hatches = ArrayList<Pair<Boolean, List<PatLine>>>()
        val hidden = java.util.TreeMap<String, Int>()
        override fun hidden(type: String, why: String) { val k = "$type $why"; hidden[k] = (hidden[k] ?: 0) + 1 }
        var ltScale: Double? = null; var layerOrder: IntArray? = null; var ltOrder: IntArray? = null; var ltMissing = -1
        override fun photo(type: String, handle: Long, data: ByteArray, drawn: Boolean, layer: Int, layerOrder: IntArray?, ltOrder: IntArray?) {
            if (drawn) { photos += Triple(type, handle, data); layers[handle] = layer }
        }
        override fun hatch(solid: Boolean, pattern: List<PatLine>) { hatches += solid to pattern }
        override fun tables(layers: List<PlanBuilder.LB>, ltScale: Double?, layerOrder: IntArray?, ltOrder: IntArray?, ltMissing: Int) {
            this.ltScale = ltScale; this.layerOrder = layerOrder; this.ltOrder = ltOrder; this.ltMissing = ltMissing
        }
    }

    private fun DxfDrawing.on(layer: String): List<Int> { val l = layers.indexOfFirst { it.name == layer }; return (0 until lines.count).filter { lines.layer[it] == l } }
    private fun DxfDrawing.lay(name: String) = layers.indexOfFirst { it.name == name }

    // ---------- piezas sueltas ----------

    @Test fun grosores_tablaDelDwg() {
        val want = intArrayOf(0, 5, 9, 13, 15, 18, 20, 25, 30, 35, 40, 50, 53, 60, 70, 80, 90, 100, 106, 120, 140, 158, 200, 211)
        for (i in want.indices) assertEquals("número $i", want[i], dwgLineweight(i))
        assertEquals(-1, dwgLineweight(29)); assertEquals(-2, dwgLineweight(30)); assertEquals(-3, dwgLineweight(31))
        // Lo que no está en la tabla (24 a 28, o un byte raro) es «por defecto».
        for (i in listOf(24, 27, 28, 32, 255, -1)) assertEquals(-3, dwgLineweight(i))
    }

    @Test fun tipoDeLinea_porSusBanderas() {
        assertEquals(LT_BYLAYER, dwgLinetype(0, 7)); assertEquals(LT_BYBLOCK, dwgLinetype(1, 7))
        assertEquals(0, dwgLinetype(2, 7)); assertEquals(7, dwgLinetype(3, 7))
    }

    @Test fun bytesSeguidos_alineadosOno() {
        val w = W().rc(0xAB).rc(0xCD).rc(0xEF)
        val a = Bits(w.bytes(), 0, w.size.toLong())
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0xCD.toByte()), a.bytes(2))
        assertEquals(0xEF, a.rc())
        val u = W().bit(1).rc(0x12).rc(0x34).bit(0)
        val b = Bits(u.bytes(), 0, u.size.toLong())
        assertTrue(b.b())
        assertArrayEquals(byteArrayOf(0x12, 0x34), b.bytes(2))
        try { Bits(u.bytes(), 1, u.size.toLong()).bytes(3); fail("se pasaba del final") } catch (e: DwgBad) { }
        try { b.bytes(-1); fail() } catch (e: DwgBad) { }
    }

    @Test fun ltscale_delEncabezado() {
        assertEquals(2.5, DwgHeader.ltScale(Ver.R2000, header(Ver.R2000, 2.5))!!, 0.0)
        assertEquals(0.5, DwgHeader.ltScale(Ver.R2004, header(Ver.R2004, 0.5))!!, 0.0)
        assertEquals(10.0, DwgHeader.ltScale(Ver.R2018, header(Ver.R2018, 10.0))!!, 0.0)
        // Una variable de antes fuera de sus valores posibles, una escala absurda o un encabezado corto: no se confía.
        assertNull(DwgHeader.ltScale(Ver.R2000, header(Ver.R2000, 2.5, shadedge = 9)))
        assertNull(DwgHeader.ltScale(Ver.R2000, header(Ver.R2000, -1.0)))
        assertNull(DwgHeader.ltScale(Ver.R2000, header(Ver.R2000, 2e6)))
        assertEquals(1e6, DwgHeader.ltScale(Ver.R2000, header(Ver.R2000, 1e6))!!, 0.0)
        assertNull(DwgHeader.ltScale(Ver.R2018, header(Ver.R2000, 2.5)))
        assertNull(DwgHeader.ltScale(Ver.R2000, ByteArray(20)))
        val rnd = Random(3)
        repeat(200) { DwgHeader.ltScale(Ver.entries[it % Ver.entries.size], ByteArray(rnd.nextInt(0, 300)).also { b -> rnd.nextBytes(b) }) }
    }

    // ---------- un DWG armado a mano ----------

    @Test fun dwgArmado_estilosRellenosMallasYFotos() {
        val seen = Seen()
        val d = DwgReader.parse(sample().sections(header(Ver.R2000, 2.0)), probe = seen)
        // Las dos fotos que mienten y la línea múltiple absurda (que se cuenta antes de ver que miente): dañadas; lo demás se lee.
        assertEquals(3, d.info.damaged)
        // La línea con un tipo de línea que no está: «por capa».
        assertEquals(1, seen.ltMissing)
        assertEquals(2.0, seen.ltScale!!, 0.0)
        assertEquals(mapOf("LINE" to 6, "SOLID" to 1, "HATCH" to 2, "MLINE" to 3, "MALLA" to 2, "XLINE" to 1, "RAY" to 1, "INSERT" to 1),
            d.info.counts.filterKeys { it !in setOf("WIPEOUT", "ACAD_PROXY_ENTITY") })
        assertEquals(1, d.info.skipped["AECC_COSA"]); assertEquals(1, d.info.skipped["XLINE"]); assertEquals(1, d.info.skipped["MULTILEADER"])
        assertTrue(d.info.skipped.keys.none { it in setOf("MLINE", "MALLA", "RAY", "SOLID", "HATCH") })

        // Tipos de línea: el del objeto (escala 2 de la entidad × 2 del dibujo) y el de la capa (× 2 del dibujo); grosores.
        val tr = d.on("TRAZOS")
        assertEquals(4, tr.size)
        assertArrayEquals(doubleArrayOf(2.0, -1.0), d.linetype(d.lines.style(tr[0]))!!.dashes, 1e-12)
        assertEquals(35, LineStyle.lw(d.lines.style(tr[0])))
        assertArrayEquals(doubleArrayOf(1.0, -0.5), d.linetype(d.lines.style(tr[1]))!!.dashes, 1e-12)
        assertEquals(18, LineStyle.lw(d.lines.style(tr[1])))
        val lost = tr.single { d.lines.y(it, 0) == 5.0 }
        assertArrayEquals(doubleArrayOf(1.0, -0.5), d.linetype(d.lines.style(lost))!!.dashes, 1e-12)
        // En la capa 0: «por bloque» en el espacio modelo y continua (grosor por defecto) y el tipo que no cuadra (continua, grosor 0).
        val z = d.on("0")
        assertEquals(listOf(0, 0, 0), z.map { LineStyle.lt(d.lines.style(it)) })
        assertEquals(listOf(25, 25, 0), z.map { LineStyle.lw(d.lines.style(it)) })

        // SOLID y sombreado sólido: rellenos y sin borde.
        for (layer in listOf("RELLENO", "SOMBRA")) {
            val p = d.on(layer)
            assertEquals(layer, 1, p.size)
            assertTrue(layer, LineStyle.has(d.lines.style(p[0]), LineStyle.FILL) && LineStyle.has(d.lines.style(p[0]), LineStyle.NOLINE))
            assertEquals(layer, 5, d.lines.size(p[0]))
        }
        // Sombreado con patrón: su línea de definición (en grados) llega entera; lo que se dibuja no es relleno.
        val pat = seen.hatches.single { !it.first }.second.single()
        assertEquals(45.0, pat.angle, 1e-9); assertEquals(-2.245, pat.ox, 0.0); assertEquals(2.245, pat.oy, 0.0)
        assertArrayEquals(doubleArrayOf(1.0, -0.5), pat.dashes, 0.0)
        assertTrue(seen.hatches.single { it.first }.second.isEmpty())
        assertTrue(d.on("PATRON").isNotEmpty() && d.on("PATRON").none { LineStyle.has(d.lines.style(it), LineStyle.FILL) })

        // Líneas múltiples: dos elementos corridos ±1 por el inglete, y una cerrada.
        val ml = d.on("MULTI")
        assertEquals(3, ml.size)
        assertEquals(listOf(21.0, 21.0, 21.0), (0 until 3).map { d.lines.y(ml[0], it) })
        assertEquals(listOf(19.0, 19.0, 19.0), (0 until 3).map { d.lines.y(ml[1], it) })
        assertEquals(5, d.lines.size(ml[2]))
        assertEquals(d.lines.pts(ml[2]).first(), d.lines.pts(ml[2]).last())

        // Malla de caras: el borde del cuadrado en una sola polilínea, sin la diagonal escondida.
        val pf = d.on("CARAS")
        assertEquals(1, pf.size)
        assertEquals(5, d.lines.size(pf[0]))
        val pts = d.lines.pts(pf[0])
        for (k in 0 until 4) assertEquals(1.0, abs(pts[k + 1].x - pts[k].x) + abs(pts[k + 1].y - pts[k].y), 1e-12)
        // Malla de 2 × 3: dos filas de 3 y tres columnas de 2.
        assertEquals(listOf(3, 3, 2, 2, 2), d.on("MALLA").map { d.lines.size(it) })

        // XLINE por (5, 5) a 45°, recortada más allá de lo dibujado; RAY desde (5, 5) hacia arriba.
        val sf = d.on("SINFIN")
        assertEquals(2, sf.size)
        val (a, b) = d.lines.pts(sf[0])
        assertEquals(b.x - a.x, b.y - a.y, 1e-6); assertEquals(a.x - 5, a.y - 5, 1e-6)
        assertTrue(a.x < 0 && b.x > 42)
        val r = d.lines.pts(sf[1])
        assertEquals(5.0, r[0].x, 0.0); assertEquals(5.0, r[0].y, 0.0); assertEquals(5.0, r[1].x, 0.0); assertTrue(r[1].y > 50)

        // Fotos guardadas: las que se pasan al dibujo, enteras (también la del bloque), con su capa y los órdenes de las tablas.
        assertEquals(listOf(0x4CL, 0x4DL, 0x53L, 0x56L, 0x57L), seen.photos.map { it.second }.sorted())
        assertArrayEquals(wipe, seen.photos.first { it.second == 0x4CL }.third)
        assertArrayEquals(prox, seen.photos.first { it.second == 0x4DL }.third)
        assertEquals("ACAD_PROXY_ENTITY", seen.photos.first { it.second == 0x4DL }.first)
        assertEquals(d.lay("FOTO"), seen.layers[0x4CL]); assertEquals(d.lay("FOTO"), seen.layers[0x53L])
        // La foto nombra la capa por su lugar en la tabla de capas, y el tipo de línea por el suyo (primero «por bloque» y «por capa»).
        // Lo que no se pudo leer guarda su lugar: −1 en las capas, 0 (continua) en los tipos de línea.
        assertEquals(listOf(d.lay("0"), d.lay("FOTO"), -1, d.lay("TRAZOS"), d.lay("RELLENO")), seen.layerOrder!!.take(5))
        val dashedLt = LineStyle.lt(d.lines.style(tr[1]))
        assertEquals("DASHED", d.linetypes[dashedLt - 1].name)
        // (Los números del orden son los del lector; el dibujo terminado los cambia al escalar cada tipo de línea.)
        val lo = seen.ltOrder!!.toList()
        assertEquals(listOf(LT_BYBLOCK, LT_BYLAYER, 0, 0), lo.take(4)); assertTrue(lo[4] > 0); assertEquals(listOf(0), lo.drop(5))
        // Con esos órdenes, la foto [named]: la primera línea en TRAZOS y con trazos (DASHED × 2 del dibujo); la segunda en la capa
        // de la entidad, continua.
        val n0 = tr.single { d.lines.x(it, 0) == 70.0 }
        assertArrayEquals(doubleArrayOf(1.0, -0.5), d.linetype(d.lines.style(n0))!!.dashes, 1e-12)
        val n1 = d.on("FOTO").single { d.lines.x(it, 0) == 70.0 }
        assertEquals(1.0, d.lines.y(n1, 0), 0.0)
        assertEquals(0, LineStyle.lt(d.lines.style(n1)))
        // Las tapas de fondo (la del espacio modelo y la del bloque): rellenas, de tapa y sin borde, cerradas.
        val wipes = d.on("FOTO").filter { LineStyle.has(d.lines.style(it), LineStyle.WIPEOUT) }
        assertEquals(2, wipes.size)
        for (w in wipes) {
            val st = d.lines.style(w)
            assertTrue(LineStyle.has(st, LineStyle.FILL) && LineStyle.has(st, LineStyle.NOLINE))
            assertEquals(5, d.lines.size(w)); assertEquals(50.0, d.lines.x(w, 0), 0.0)
        }
        // La invisible cuenta como las demás entidades invisibles (no se dibuja); la de las presentaciones va al papel; la del bloque
        // sin usar no cuenta. Ninguna va a «no se muestran».
        assertEquals(2, d.info.counts["WIPEOUT"]); assertNull(d.info.skipped["WIPEOUT"]); assertEquals(1, d.info.paperSpace)
        assertEquals(mapOf("AECC_COSA sin foto" to 1, "MULTILEADER nada" to 1, "WIPEOUT bloque sin usar" to 1, "WIPEOUT invisible" to 1,
            "WIPEOUT papel" to 1), seen.hidden)
        // La entidad «proxy» y la de las capas se dibujan; el marcador no deja nada (ni su recuadro).
        assertEquals(2, d.info.counts["ACAD_PROXY_ENTITY"]); assertNull(d.info.skipped["ACAD_PROXY_ENTITY"])
        assertTrue(d.on("FOTO").none { d.lines.x(it, 0) == 80.0 })
    }

    /** 0.27.0: una hoja con su ventana girada en cero, a 1:10, y una tapa de fondo sin foto guardada, dibujada con sus propios datos. */
    @Test fun hojaConVentana_yTapaPropia() {
        val dwg = Dwg().apply {
            classes += 500 to "WIPEOUT"
            layer(0x10, "0", 0x1C); layer(0x11, "COTAS", 0x1C); layer(0x12, "TAPA", 0x1C)
            ltype(0x1C, "Continuous", 0.0)
            block(0x1F, "*Model_Space"); block(0x20, "*Paper_Space")
            ent(19, 0x30, 0x10) { bit(1); rd(500.0); dd(600.0); rd(400.0); dd(400.0) }
            // Origen (10, 10), lados de 4 × 2, sin recorte.
            ent(500, 0x31, 0x12) { bl(0); bd3(10.0, 10.0); bd3(4.0, 0.0); bd3(0.0, 2.0); rd(1.0); rd(1.0); bs(7); bit(0); rc(50); rc(50); rc(0); bs(1); rd(-0.5); rd(-0.5); rd(0.5); rd(0.5) }
            ent(19, 0x40, 0x10, paper = true) { bit(1); rd(0.0); dd(100.0); rd(0.0); dd(0.0) }
            fun view(handle: Long, cx: Double, cy: Double, w: Double, h: Double, vx: Double, vy: Double, vh: Double, frozen: Long = 0) =
                ent(34, handle, 0x10, paper = true, refs = { if (frozen != 0L) h(5, frozen) }) {
                    bd3(cx, cy); bd(w); bd(h); bd3(0.0, 0.0); bd3(0.0, 0.0, 1.0); bd(0.0); bd(vh); bd(50.0); bd(0.0); bd(0.0); bd(0.0)
                    rd(vx); rd(vy); repeat(6) { rd(0.0) }; bs(1000); bl(if (frozen != 0L) 1 else 0); bl(32800); tv(""); rc(0)
                }
            view(0x41, 50.0, 40.0, 100.0, 80.0, 50.0, 40.0, 80.0)
            view(0x42, 60.0, 50.0, 80.0, 40.0, 500.0, 400.0, 400.0, frozen = 0x11)
        }
        val d = DwgReader.parse(dwg.sections(header(Ver.R2000, 1.0)))
        assertEquals(1, d.on("0").size)
        val tapa = d.on("TAPA").single()
        assertTrue("es una tapa", d.lines.style(tapa) and LineStyle.WIPEOUT != 0)
        val ps = d.lines.pts(tapa)
        assertEquals(10.0, ps.minOf { it.x }, 1e-9); assertEquals(14.0, ps.maxOf { it.x }, 1e-9)
        assertEquals(10.0, ps.minOf { it.y }, 1e-9); assertEquals(12.0, ps.maxOf { it.y }, 1e-9)
        val h = d.sheets.single()
        assertEquals(1, h.paper.lines.count)
        val v = h.views.single()
        assertTrue(v.on)
        assertEquals(0.1, v.fit.scale, 1e-12)
        assertEquals("COTAS", d.layers[v.frozen.single()].name)
        assertEquals(70.0, v.fit.map(co.buildlog.app.sketch.P(600.0, 400.0)).x, 1e-9)
        assertEquals(0, d.info.damaged)
    }

    @Test fun encabezadoQueNoCuadra_escalaUno() {
        val seen = Seen()
        val d = DwgReader.parse(sample().sections(header(Ver.R2000, 2.0, shadedge = 9)), probe = seen)
        assertNull(seen.ltScale)
        assertArrayEquals(doubleArrayOf(1.0, -0.5), d.linetype(d.lines.style(d.on("TRAZOS")[0]))!!.dashes, 1e-12)
        assertNotNull(d.linetype(d.lines.style(d.on("TRAZOS")[1])))
    }

    /** El DWG armado, con bytes cambiados al azar o cortado: o se lee o da un aviso ([DxfError]); nunca otra falla ni se cuelga. */
    @Test fun dwgArmadoDanado_nuncaSeCae() {
        val good = sample()
        val base = good.sections(header(Ver.R2000, 2.0))
        val objs = good.objs.toByteArray()
        val rnd = Random(24)
        val t0 = System.nanoTime()
        repeat(400) { k ->
            val b = if (k % 4 == 0) objs.copyOf(rnd.nextInt(1, objs.size)) else objs.copyOf().also { a ->
                repeat(1 + rnd.nextInt(12)) { val i = rnd.nextInt(a.size); a[i] = rnd.nextInt(256).toByte() }
            }
            try { DwgReader.parse(DwgSections(base.ver, 0, base.header, base.classes, base.handles, ArrayBytes(b))) }
            catch (e: DxfError) { }
            catch (e: Throwable) { throw AssertionError("caso $k: $e", e) }
        }
        assertTrue("tardó demasiado", (System.nanoTime() - t0) / 1_000_000 < 60_000)
    }

    /** El orden de dibujo de un plano enorme (0.27.0): lo mismo que un mapa de siempre, sin un objeto por número. */
    @Test fun longMap_igualQueUnMapa_yCabeEnPocaMemoria() {
        val r = kotlin.random.Random(27); val m = LongMap(); val h = HashMap<Long, Long>()
        assertTrue(m.isEmpty()); assertEquals(7L, m.get(5, 7))
        repeat(40_000) { val k = if (it % 3 == 0) r.nextLong() else r.nextLong(1, 30_000); val v = r.nextLong(); if (k != 0L) { m.put(k, v); h[k] = v } }
        assertEquals(h.size, m.size)
        for ((k, v) in h) assertEquals(v, m.get(k, v + 1))
        for (k in 30_000L..40_000L) assertEquals(h[k] ?: -1L, m.get(k, -1L))
        m.clear(); assertEquals(0, m.size); assertEquals(3L, m.get(h.keys.first(), 3))
    }
}
