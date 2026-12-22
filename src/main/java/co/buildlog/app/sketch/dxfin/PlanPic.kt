package co.buildlog.app.sketch.dxfin

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Los píxeles de una imagen pegada en el plano (0.27.0): [w] × [h] en [px] (0xAARRGGBB, de arriba hacia abajo). Sin Android, para probarla en el PC. */
class PicData(val w: Int, val h: Int, px: IntArray) {
    var px: IntArray = px; private set
    /** Suelta los puntos: ya están en [ready]. */
    fun release() { px = IntArray(0) }
    /** La imagen lista para el lienzo (un Bitmap de Android); la arma quien la dibuja, una sola vez. */
    @Volatile var ready: Any? = null
}

/**
 * Una imagen del plano en su sitio (0.27.0): su esquina de abajo a la izquierda en ([ox], [oy]), el lado de abajo ([ux], [uy]) y el
 * de la izquierda ([vx], [vy]), en las unidades del dibujo; de la capa [layer] y después de [order] polilíneas.
 */
class PlanPic(val data: PicData, val ox: Double, val oy: Double, val ux: Double, val uy: Double, val vx: Double, val vy: Double,
              val layer: Int, val order: Int)

/**
 * Saca la imagen de un objeto pegado en AutoCAD (OLE2FRAME, 0.27.0): los logos, las tablas y los detalles que se copian y se pegan. El
 * objeto trae 128 bytes de encabezado (dos de versión y las cuatro esquinas) y un archivo compuesto (el formato público MS-CFB) con la
 * imagen: un mapa de bits de Paint («\1Ole10Native» o «CONTENTS») o un metarchivo de Windows (EMF o WMF) que casi siempre lleva un
 * solo mapa de bits adentro. Se queda con el mapa de bits más grande. Lo demás (una hoja de Excel, un dibujo por líneas) no se ve.
 */
internal object OlePic {
    /** Lo más grande que se guarda de una imagen (píxeles); una más grande se reduce promediando. */
    const val MAX_PX = 1_000_000
    /** Los bytes de un objeto pegado que se leen a lo sumo. */
    const val MAX_BYTES = 48 shl 20

    /** Las cuatro esquinas del objeto (x, y de: arriba a la izquierda, arriba a la derecha, abajo a la derecha y abajo a la izquierda); nulo si no cuadran. */
    fun corners(b: ByteArray): DoubleArray? {
        if (b.size < 98) return null
        val c = DoubleArray(8)
        for (k in 0 until 4) { c[2 * k] = f64(b, 2 + 24 * k); c[2 * k + 1] = f64(b, 10 + 24 * k) }
        if (c.any { !it.isFinite() || abs(it) > 1e12 }) return null
        return c
    }

    /** La imagen de [b] (el objeto entero, con su encabezado), a lo sumo de [maxPx] píxeles; nulo si no trae un mapa de bits que se entienda. */
    fun read(b: ByteArray, maxPx: Int = MAX_PX): PicData? = try { find(b, maxPx) } catch (e: RuntimeException) { null }

    private fun find(b: ByteArray, maxPx: Int): PicData? {
        val at = cfbAt(b)
        if (at < 0) return null
        val f = Cfb(b, at)
        // Primero el original; el de «\2OlePres000» es la copia con que se muestra (a veces reducida).
        for (n in arrayOf("\u0001Ole10Native", "CONTENTS", "\u0002OlePres000")) picIn(f.stream(n) ?: continue, maxPx)?.let { return it }
        for (n in f.names().filter { it.startsWith("\u0002OlePres") }.distinct().take(8)) picIn(f.stream(n) ?: continue, maxPx)?.let { return it }
        return null
    }

    private fun cfbAt(b: ByteArray): Int {
        for (i in 0 until min(b.size - 8, 1024)) if (le32(b, i) == 0xE011CFD0.toInt() && le32(b, i + 4) == 0xE11AB1A1.toInt()) return i
        return -1
    }

    private fun picIn(s: ByteArray, maxPx: Int): PicData? {
        // Un archivo BMP, solo o después de su tamaño (4 bytes).
        for (o in intArrayOf(0, 4)) if (s.size > o + 54 && s[o] == 'B'.code.toByte() && s[o + 1] == 'M'.code.toByte())
            Dib.read(s, o + 14, o + le32(s, o + 10), maxPx)?.let { return it }
        // Un EMF: su marca « EMF» va en el byte 40 del encabezado; el objeto trae antes una copia de ese encabezado: vale el último.
        var e = -1
        for (i in 40 until min(s.size - 4, 512)) if (le32(s, i) == 0x464D4520) e = i - 40
        if (e >= 0) emf(s, e, maxPx)?.let { return it }
        // Un WMF, con el encabezado de Aldus (22 bytes) o después del de la presentación (40 bytes).
        for (o in intArrayOf(22, 40, 0)) if (s.size > o + 18 && le16(s, o) == 1 && le16(s, o + 2) == 9) wmf(s, o + 18, maxPx)?.let { return it }
        // Un DIB suelto en la presentación.
        if (s.size > 80 && le32(s, 40) == 40) Dib.read(s, 40, -1, maxPx)?.let { return it }
        return null
    }

    /**
     * El mapa de bits más grande de los que copia un EMF. Una imagen con partes transparentes (una firma) viene en dos del mismo tamaño: una
     * máscara en blanco y negro y, encima, los colores: la máscara dice qué se ve.
     */
    private fun emf(s: ByteArray, from: Int, maxPx: Int): PicData? {
        var p = from; var best = 0L; var bi = -1; var bb = -1; var alpha = false
        // La máscara: dónde está, sus puntos y si lo que se ve va en blanco.
        var mi = -1; var mb = -1; var mn = 0L; var white = true
        while (p + 8 <= s.size) {
            val type = le32(s, p); val size = le32(s, p + 4)
            if (size < 8 || size > s.size - p) break
            // Dónde dice cada registro el corrimiento de su encabezado y de sus píxeles.
            val o = when (type) { 81 -> 48; 80 -> 48; 76, 77, 114 -> 84; else -> -1 }
            if (o >= 0 && size > o + 16) {
                val hi = le32(s, p + o); val hb = le32(s, p + o + 8)
                if (hi in 1..size - 40 && hb in 1 until size) {
                    val n = abs(le32(s, p + hi + 4).toLong() * le32(s, p + hi + 8))
                    val one = le16(s, p + hi + 14) == 1
                    val rop = when (type) { 81 -> le32(s, p + 68); 76 -> le32(s, p + 40); else -> COPY }
                    if (n > best || n == best && !one && le16(s, bi + 14) == 1) {
                        best = n; bi = p + hi; bb = p + hb
                        // AlphaBlend con la transparencia en cada punto (0.27.1).
                        alpha = type == 114 && s[p + 43].toInt() == 1
                    }
                    if (one && (rop == PAINT || rop == AND) && n >= mn) { mi = p + hi; mb = p + hb; mn = n; white = rop == PAINT }
                }
            }
            if (type == 14) break
            p += size
        }
        if (bi < 0) return null
        val pic = Dib.read(s, bi, bb, maxPx, alpha) ?: return null
        if (mi < 0 || mi == bi || mn != best) return pic
        val m = Dib.read(s, mi, mb, maxPx) ?: return pic
        if (m.w != pic.w || m.h != pic.h) return pic
        return PicData(pic.w, pic.h, IntArray(pic.px.size) { val a = m.px[it] and 255; ((if (white) a else 255 - a) shl 24) or (pic.px[it] and 0xFFFFFF) })
    }

    /** Cómo pone Windows un mapa de bits: tal cual, sumando lo blanco o dejando solo lo que coincide. */
    private const val COPY = 0x00CC0020
    private const val PAINT = 0x00EE0086
    private const val AND = 0x008800C6

    private fun wmf(s: ByteArray, from: Int, maxPx: Int): PicData? {
        var p = from; var best = 0L; var bi = -1
        while (p + 6 <= s.size) {
            val size = le32(s, p).toLong() * 2; val f = le16(s, p + 4)
            if (size < 6 || size > s.size - p) break
            val o = when (f) { 0x0F43 -> 28; 0x0B41 -> 26; 0x0940 -> 22; else -> -1 }
            if (o >= 0 && size > o + 40 && le32(s, p + o) == 40) {
                val n = abs(le32(s, p + o + 4).toLong() * le32(s, p + o + 8))
                if (n > best) { best = n; bi = p + o }
            }
            if (f == 0) break
            p += size.toInt()
        }
        return if (bi >= 0) Dib.read(s, bi, -1, maxPx) else null
    }

    fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 255) or ((b[i + 1].toInt() and 255) shl 8)
    fun le32(b: ByteArray, i: Int) = le16(b, i) or (le16(b, i + 2) shl 16)
    fun f64(b: ByteArray, i: Int) = java.lang.Double.longBitsToDouble((le32(b, i).toLong() and 0xFFFFFFFFL) or (le32(b, i + 4).toLong() shl 32))
}

/** Un archivo compuesto de Windows (MS-CFB) que está en [b] desde [at]: sus flujos por nombre. Datos que no cuadran: sale una excepción de índice. */
private class Cfb(private val b: ByteArray, private val at: Int) {
    private val ss = 1 shl OlePic.le16(b, at + 30).coerceIn(7, 16)
    private val ms = 1 shl OlePic.le16(b, at + 32).coerceIn(4, 12)
    private val cutoff = OlePic.le32(b, at + 56)
    private val fat: IntArray
    private val mini: IntArray
    private class Entry(val name: String, val start: Int, val size: Int)
    private val dir = ArrayList<Entry>()
    private val root: Entry?

    init {
        val most = (b.size - at) / ss + 1
        val list = ArrayList<Int>()
        for (k in 0 until 109) list += OlePic.le32(b, at + 76 + 4 * k)
        var nx = OlePic.le32(b, at + 68)
        while (nx >= 0 && list.size < most) {
            for (k in 0 until ss / 4 - 1) list += OlePic.le32(b, sec(nx) + 4 * k)
            nx = OlePic.le32(b, sec(nx) + ss - 4)
        }
        val n = OlePic.le32(b, at + 44).coerceIn(0, min(list.size, most))
        fat = IntArray(n * (ss / 4)) { OlePic.le32(b, sec(list[it / (ss / 4)]) + 4 * (it % (ss / 4))) }
        val d = join(OlePic.le32(b, at + 48), -1)
        var r: Entry? = null
        for (k in 0 until d.size / 128) {
            val len = OlePic.le16(d, 128 * k + 64)
            if (len !in 2..64) continue
            val e = Entry(String(d, 128 * k, len - 2, Charsets.UTF_16LE), OlePic.le32(d, 128 * k + 116), OlePic.le32(d, 128 * k + 120))
            when (d[128 * k + 66].toInt()) { 5 -> r = e; 2 -> dir += e }
        }
        root = r
        val m = join(OlePic.le32(b, at + 60), -1)
        mini = IntArray(m.size / 4) { OlePic.le32(m, 4 * it) }
    }

    private fun sec(i: Int): Int { if (i < 0 || at + (i + 1L) * ss >= b.size) throw IndexOutOfBoundsException(); return at + (i + 1) * ss }

    /** Los sectores desde [first], seguidos; [size]: a lo sumo esos bytes (−1: todos). El último puede venir cortado. */
    private fun join(first: Int, size: Int): ByteArray {
        val l = ArrayList<Int>()
        var i = first
        while (i >= 0 && l.size.toLong() * ss < b.size) { l += i; i = fat[i] }
        val n = if (size >= 0) min(size.toLong(), l.size.toLong() * ss).toInt() else l.size * ss
        val o = ByteArray(n)
        for ((k, s) in l.withIndex()) { val p = k * ss; if (p >= n) break; System.arraycopy(b, sec(s), o, p, minOf(ss, n - p, b.size - sec(s))) }
        return o
    }

    fun names() = dir.map { it.name }

    fun stream(name: String): ByteArray? {
        val e = dir.firstOrNull { it.name == name } ?: return null
        if (e.size <= 0 || e.size > b.size) return null
        if (e.size >= cutoff) return join(e.start, e.size)
        val r = join(root?.start ?: return null, -1)
        val o = ByteArray(e.size)
        var i = e.start; var p = 0
        while (i >= 0 && p < o.size) { System.arraycopy(r, i * ms, o, p, min(ms, o.size - p)); p += ms; i = mini[i] }
        return o
    }
}

/** Un mapa de bits de Windows (DIB): 1, 4, 8, 16, 24 y 32 bits por punto, sin comprimir o con RLE de 8 bits. */
internal object Dib {
    /**
     * El que tiene su encabezado en [h] y sus píxeles en [bits] (−1: justo después de la paleta) de [b], reducido a [maxPx] píxeles. [alpha]: uno
     * de 32 bits trae la transparencia, con los colores ya multiplicados por ella. Nulo si no se entiende.
     */
    fun read(b: ByteArray, h: Int, bits: Int, maxPx: Int, alpha: Boolean = false): PicData? {
        val head = OlePic.le32(b, h)
        if (head < 40 || head > 200) return null
        val w = OlePic.le32(b, h + 4); val hh = OlePic.le32(b, h + 8)
        val top = hh < 0
        val ht = abs(hh)
        val bpp = OlePic.le16(b, h + 14); val comp = OlePic.le32(b, h + 16)
        if (w !in 1..30_000 || ht !in 1..30_000) return null
        if (bpp !in intArrayOf(1, 4, 8, 16, 24, 32) || !(comp == 0 || comp == 3 && bpp >= 16 || comp == 1 && bpp == 8)) return null
        var p = h + head
        // Máscaras de color: después del encabezado de 40 bytes o dentro de los más largos.
        var mr = if (bpp == 16) 0x7C00 else 0xFF0000; var mg = if (bpp == 16) 0x3E0 else 0xFF00; var mb = if (bpp == 16) 0x1F else 0xFF
        if (comp == 3) {
            mr = OlePic.le32(b, h + 40); mg = OlePic.le32(b, h + 44); mb = OlePic.le32(b, h + 48)
            if (head == 40) p += 12
        }
        var used = OlePic.le32(b, h + 32)
        if (used !in 1..256) used = if (bpp <= 8) 1 shl bpp else 0
        val pal = if (bpp <= 8) IntArray(256) { if (it < used) OlePic.le32(b, p + 4 * it) and 0xFFFFFF else 0 } else IntArray(0)
        var at = if (bits >= 0) bits else p + (if (bpp <= 8) 4 * used else 0)
        var src = b
        var row = (w.toLong() * bpp + 31) / 32 * 4
        if (comp == 1) { src = rle8(b, at, w, ht); at = 0; row = w.toLong() }
        if (at < 0 || at + row * (ht - 1) + (w.toLong() * bpp + 7) / 8 > src.size) return null
        // Se reduce promediando cuadros de [k] × [k] puntos.
        val k = max(1, ceil(sqrt(w.toDouble() * ht / maxPx.coerceAtLeast(1))).toInt())
        val ow = (w + k - 1) / k; val oh = (ht + k - 1) / k
        val out = IntArray(ow * oh)
        fun ch(v: Int, m: Int): Int {
            if (m == 0) return 0
            val s = Integer.numberOfTrailingZeros(m); val top1 = m ushr s
            return ((v and m) ushr s).let { if (top1 == 255) it else (it * 255L / top1).toInt() }
        }
        fun at(x: Int, y: Int): Int {
            val r = (at + row * (if (top) y else ht - 1 - y)).toInt()
            return when (bpp) {
                24 -> OlePic.le16(src, r + 3 * x) or ((src[r + 3 * x + 2].toInt() and 255) shl 16)
                32 -> OlePic.le32(src, r + 4 * x).let { if (mr == 0xFF0000 && mg == 0xFF00 && mb == 0xFF) (if (alpha) it else it and 0xFFFFFF) else (if (alpha) it and -0x1000000 else 0) or (ch(it, mr) shl 16) or (ch(it, mg) shl 8) or ch(it, mb) }
                16 -> OlePic.le16(src, r + 2 * x).let { (ch(it, mr) shl 16) or (ch(it, mg) shl 8) or ch(it, mb) }
                8 -> pal[src[r + x].toInt() and 255]
                4 -> pal[(src[r + x / 2].toInt() and 255) shr (if (x and 1 == 0) 4 else 0) and 15]
                else -> pal[(src[r + x / 8].toInt() and 255) shr (7 - (x and 7)) and 1]
            }
        }
        for (y in 0 until oh) for (x in 0 until ow) {
            var cr = 0; var cg = 0; var cb = 0; var ca = 0; var n = 0
            for (j in y * k until min(ht, (y + 1) * k)) for (i in x * k until min(w, (x + 1) * k)) {
                val c = at(i, j); cr += c shr 16 and 255; cg += c shr 8 and 255; cb += c and 255; ca += c ushr 24; n++
            }
            if (alpha && bpp == 32) out[y * ow + x] = if (ca == 0) 0 else
                ((ca / n) shl 24) or (min(255, cr * 255 / ca) shl 16) or (min(255, cg * 255 / ca) shl 8) or min(255, cb * 255 / ca)
            else out[y * ow + x] = (0xFF shl 24) or ((cr / n) shl 16) or ((cg / n) shl 8) or (cb / n)
        }
        return PicData(ow, oh, out)
    }

    private fun rle8(b: ByteArray, from: Int, w: Int, h: Int): ByteArray {
        if (w.toLong() * h > 64_000_000) return ByteArray(0)
        val o = ByteArray(w * h)
        var p = from; var x = 0; var y = 0
        while (p + 1 < b.size && y < h) {
            val n = b[p].toInt() and 255; val v = b[p + 1]; p += 2
            if (n > 0) { for (j in 0 until n) if (x < w) o[y * w + x++] = v; continue }
            when (val c = v.toInt() and 255) {
                0 -> { x = 0; y++ }
                1 -> return o
                2 -> { x += b[p].toInt() and 255; y += b[p + 1].toInt() and 255; p += 2 }
                else -> { for (j in 0 until c) if (x < w) o[y * w + x++] = b[p + j]; p += (c + 1) / 2 * 2 }
            }
        }
        return o
    }
}
