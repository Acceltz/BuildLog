package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.dxfin.DxfError

/**
 * El contenedor de los DWG de AutoCAD 2007 a 2009 (AC1021, 0.27.0), distinto al de todas las demás versiones: páginas con código
 * Reed-Solomon entrelazado y otra compresión. Hecho con la especificación pública del formato. Los códigos Reed-Solomon solo sirven para
 * reparar un archivo dañado: aquí se toman los datos, que van enteros antes de sus códigos, y no se corrige nada.
 */
internal object Dwg2007 {
    /** Una sección: su tamaño, si sus páginas van entrelazadas (4) y sus páginas (dónde va, número, tamaño y comprimida). */
    class Desc(val name: String, val size: Long, val coding: Long, val pages: List<LongArray>)

    private const val START = 0x480L
    private const val MAX = 256L shl 20

    private fun bad(what: String) = DxfError("El DWG está dañado ($what).")
    private fun rll(b: ByteArray, o: Int): Long {
        if (o < 0 || o + 8 > b.size) throw bad("un dato queda fuera")
        var v = 0L
        for (k in 7 downTo 0) v = (v shl 8) or (b[o + k].toLong() and 0xFF)
        return v
    }

    /** Los datos de [blocks] bloques de 255 bytes ([k] de datos cada uno) entrelazados desde [at]. */
    private fun deinterleave(b: ByteArray, blocks: Int, k: Int): ByteArray {
        val out = ByteArray(blocks * k)
        for (j in 0 until blocks) for (i in 0 until k) { val s = j + i * blocks; if (s < b.size) out[j * k + i] = b[s] }
        return out
    }

    /** Una página del sistema (mapa de páginas o de secciones): [comp] bytes comprimidos, repetidos [factor] veces, que dan [size]. */
    private fun system(src: Src, at: Long, comp: Long, size: Long, factor: Long): ByteArray {
        if (comp <= 0 || size <= 0 || comp > MAX || size > MAX || factor !in 1..64) throw bad("mapa raro")
        val blocks = (((comp + 7) and 7L.inv()) * factor + 238) / 239
        if (blocks * 255 > MAX) throw bad("mapa raro")
        val d = deinterleave(src.read(at, (blocks * 255).toInt()), blocks.toInt(), 239)
        return unpack(d, comp, size)
    }

    /** [comp] bytes de [d] descomprimidos a [size]; si no se comprimieron (iguales o más), tal cual. */
    private fun unpack(d: ByteArray, comp: Long, size: Long): ByteArray {
        if (comp >= size) return d.copyOf(size.toInt())
        val out = ByteArray(size.toInt())
        Lz2007.decompress(d, minOf(comp.toInt(), d.size), out)
        return out
    }

    /** Las secciones del archivo y cómo leer las páginas de una. */
    class Pages(private val src: Src, private val pages: Map<Long, LongArray>, val descs: List<Desc>, private val cancelled: () -> Boolean) {
        /** Cada página de [d], ya descomprimida: dónde va en la sección, sus bytes y cuántos. Una dañada queda en ceros. */
        fun each(d: Desc, use: (Long, ByteArray, Int) -> Unit) {
            for (p in d.pages) {
                if (cancelled()) throw java.util.concurrent.CancellationException("Lectura cancelada")
                val (at, psize) = pages[p[1]] ?: continue
                val start = p[0]; val size = p[2]; val comp = p[3]
                if (start < 0 || start >= d.size || size <= 0 || size > MAX || comp <= 0 || comp > MAX || psize > MAX) continue
                val raw = src.read(at, psize.toInt())
                val blocks = ((((comp + 7) and 7L.inv()) + 250) / 251).toInt()
                val data = try {
                    unpack(if (d.coding == 4L) deinterleave(raw, blocks, 251) else ByteArray(blocks * 251).also { o ->
                        for (j in 0 until blocks) { val s = j * 255; if (s < raw.size) System.arraycopy(raw, s, o, j * 251, minOf(251, raw.size - s)) }
                    }, comp, size)
                } catch (e: DxfError) { continue }
                use(start, data, minOf(size, d.size - start).toInt())
            }
        }
    }

    fun open(src: Src, cancelled: () -> Boolean): Pages {
        // El encabezado: tres bloques entrelazados desde 0x80; adentro, comprimido, dónde están los dos mapas.
        val h = deinterleave(src.read(0x80, 0x400), 3, 239)
        val comp = (rll(h, 24) and 0xFFFFFFFFL).toInt()
        val hd = if (comp < 0) h.copyOfRange(32, minOf(h.size, 32 + 0x110)) else ByteArray(0x110).also { Lz2007.decompress(h.copyOfRange(32, h.size), minOf(comp, h.size - 32), it) }
        if (rll(hd, 0) != 0x70L) throw DxfError("El DWG está dañado o cifrado con contraseña.")
        val pm = system(src, START + rll(hd, 0x38), rll(hd, 0x50), rll(hd, 0x58), rll(hd, 0x18))
        val pages = HashMap<Long, LongArray>()
        var at = START
        for (o in 0..pm.size - 16 step 16) {
            val size = rll(pm, o)
            if (size < 0) break
            pages[rll(pm, o + 8)] = longArrayOf(at, size)
            at += size
        }
        val smAt = pages[rll(hd, 0xC0)] ?: throw bad("falta el mapa de secciones")
        val sm = system(src, smAt[0], rll(hd, 0xB0), rll(hd, 0xC8), rll(hd, 0xD8))
        val descs = ArrayList<Desc>()
        var o = 0
        while (o + 64 <= sm.size && descs.size < 1000) {
            val size = rll(sm, o); val nameLen = rll(sm, o + 32); val coding = rll(sm, o + 48); val n = rll(sm, o + 56)
            o += 64
            if (nameLen < 0 || nameLen > 1024 || n < 0 || n > (sm.size - o) / 56) break
            val name = String(sm, o, minOf(nameLen.toInt(), sm.size - o), Charsets.UTF_16LE).trimEnd('\u0000')
            o += nameLen.toInt()
            val pg = ArrayList<LongArray>()
            for (k in 0 until n.toInt()) {
                if (o + 56 > sm.size) break
                pg += longArrayOf(rll(sm, o), rll(sm, o + 16), rll(sm, o + 24), rll(sm, o + 32))
                o += 56
            }
            descs += Desc(name, size, coding, pg)
        }
        return Pages(src, pages, descs, cancelled)
    }
}

/**
 * La compresión de los DWG 2007 (otra variante de LZ77): los literales no van en su orden, sino por trozos de atrás hacia adelante
 * según cuántos sean ([ORDER]). Lo que falte queda en cero; datos que no cuadran: [DxfError].
 */
internal object Lz2007 {
    /** De cada largo de 1 a 31: los trozos que se copian, en su orden (desde dónde y cuántos bytes). */
    private val PIECES = arrayOf("0,1", "0,2", "0,3", "0,4", "4,1 0,4", "5,1 1,4 0,1", "5,2 1,4 0,1", "0,8", "8,1 0,8", "9,1 1,8 0,1", "9,2 1,8 0,1", "8,4 0,8",
        "12,1 8,4 0,8", "13,1 9,4 1,8 0,1", "13,2 9,4 1,8 0,1", "8,8 0,8", "9,8 8,1 0,8", "17,1 1,16 0,1", "16,3 0,16", "16,4 0,16", "20,1 16,4 0,16",
        "20,2 16,4 0,16", "20,3 16,4 0,16", "16,8 0,16", "17,8 16,1 0,16", "25,1 17,8 16,1 0,16", "25,2 17,8 16,1 0,16", "24,4 16,8 0,16",
        "28,1 24,4 16,8 0,16", "28,2 24,4 16,8 0,16", "30,1 26,4 18,8 2,16 0,2")
    /** De qué byte sale cada uno: [ORDER] [n][k] es el lugar en el archivo del byte k de un trozo de n (de 1 a 32). */
    val ORDER = Array(33) { n ->
        if (n == 0) IntArray(0) else if (n == 32) IntArray(32) { (3 - it / 8) * 8 + it % 8 } else ArrayList<Int>().also { l ->
            for (p in PIECES[n - 1].split(' ')) {
                val (o, k) = p.split(',').map { it.toInt() }
                when (k) {
                    2, 3 -> for (j in k - 1 downTo 0) l += o + j
                    16 -> for (j in 0 until 16) l += o + (j + 8) % 16
                    else -> for (j in 0 until k) l += o + j
                }
            }
        }.toIntArray()
    }

    fun decompress(src: ByteArray, end: Int, dst: ByteArray) {
        var i = 0; var d = 0
        fun get(): Int { if (i >= end) throw DxfError("El DWG está dañado (datos comprimidos cortados)."); return src[i++].toInt() and 0xFF }
        if (end <= 0) return
        var n = 0; var off = 0
        var op = get()
        if (op and 0xF0 == 0x20) { get(); get(); n = get() and 7 }
        /** El largo y la distancia de una copia, según su código [op] (que cambia: sus últimos bits dicen cuántos literales siguen). */
        fun instruction() {
            when (op ushr 4) {
                0 -> { n = (op and 0xF) + 0x13; off = get(); op = get(); n += (op ushr 3) and 0x10; off += ((op and 0x78) shl 5) + 1 }
                1 -> { n = (op and 0xF) + 3; off = get(); op = get(); off += ((op and 0xF8) shl 5) + 1 }
                2 -> {
                    off = get(); off = off or (get() shl 8); n = op and 7
                    if (op and 8 == 0) { op = get(); n += op and 0xF8 }
                    else { off++; n += get() shl 3; op = get(); n += ((op and 0xF8) shl 8) + 0x100 }
                }
                else -> { n = op ushr 4; off = op and 0xF; op = get(); off += ((op and 0xF8) shl 1) + 1 }
            }
        }
        while (i < end && d < dst.size) {
            if (n == 0) {
                n = op + 8
                if (n == 0x17) {
                    var k = get(); n += k
                    if (k == 0xFF) do { k = get(); k = k or (get() shl 8); n += k } while (k == 0xFFFF && i < end)
                }
            }
            if (n < 0 || i + n > end) throw DxfError("El DWG está dañado (datos comprimidos cortados).")
            while (n > 0) {
                val m = minOf(n, 32); val o = ORDER[m]
                for (k in 0 until minOf(m, dst.size - d)) dst[d + k] = src[i + o[k]]
                i += m; d = minOf(d + m, dst.size); n -= m
            }
            if (i >= end) break
            op = get(); instruction()
            while (true) {
                if (off > d) throw DxfError("El DWG está dañado (referencia hacia atrás fuera de los datos).")
                // Byte a byte: el origen puede solaparse con lo que se va escribiendo.
                for (k in 0 until minOf(n, dst.size - d)) { dst[d] = dst[d - off]; d++ }
                n = op and 7
                if (n != 0 || i >= end) break
                op = get()
                if (op ushr 4 == 0) break
                if (op ushr 4 == 15) op = op and 15
                instruction()
            }
        }
    }
}
