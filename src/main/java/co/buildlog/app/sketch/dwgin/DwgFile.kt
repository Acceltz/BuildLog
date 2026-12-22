package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.dxfin.DxfError

/** Versiones del DWG por su firma («AC1032»…). */
internal enum class Ver(val magic: String, val label: String) {
    R13("AC1012", "AutoCAD R13"), R14("AC1014", "AutoCAD R14"), R2000("AC1015", "AutoCAD 2000-2002"), R2004("AC1018", "AutoCAD 2004-2006"),
    R2007("AC1021", "AutoCAD 2007-2009"), R2010("AC1024", "AutoCAD 2010-2012"), R2013("AC1027", "AutoCAD 2013-2017"), R2018("AC1032", "AutoCAD 2018 o más nuevo");

    companion object { fun of(m: String) = entries.firstOrNull { it.magic == m } }
}

/** Las secciones que hacen falta: encabezado, clases, mapa de objetos y objetos ([objects]: a donde apunta el mapa). */
internal class DwgSections(val ver: Ver, val maint: Int, val header: ByteArray, val classes: ByteArray, val handles: ByteArray, val objects: Bytes)

/** El archivo: en memoria ([ArraySrc]) o en el disco ([ChannelSrc], que lee solo las páginas que hacen falta). */
internal abstract class Src {
    abstract val size: Long
    /** [len] bytes desde [pos] (menos si el archivo se acaba antes). */
    abstract fun read(pos: Long, len: Int): ByteArray
    /** Todo el archivo (hasta la 2000 los objetos están sueltos en él). */
    open fun all(): ByteArray = read(0, size.toInt())
}

internal class ArraySrc(private val b: ByteArray) : Src() {
    override val size get() = b.size.toLong()
    override fun read(pos: Long, len: Int): ByteArray =
        if (pos < 0 || pos >= b.size || len <= 0) ByteArray(0) else b.copyOfRange(pos.toInt(), minOf(b.size.toLong(), pos + len).toInt())
    override fun all() = b
}

internal class ChannelSrc(private val ch: java.nio.channels.FileChannel) : Src() {
    override val size: Long = ch.size()
    // Lee de a 1 MB: las páginas van casi siempre en orden, y así el disco lee seguido en vez de saltar miles de veces.
    private var win = ByteArray(0)
    private var winAt = -1L

    override fun read(pos: Long, len: Int): ByteArray {
        if (pos < 0 || pos >= size || len <= 0) return ByteArray(0)
        val n = minOf(size - pos, len.toLong()).toInt()
        if (winAt < 0 || pos < winAt || pos + n > winAt + win.size) {
            winAt = pos
            win = fill(pos, maxOf(n, WINDOW))
        }
        val from = (pos - winAt).toInt()
        return win.copyOfRange(from, minOf(win.size, from + n))
    }

    /** Todo el archivo de una vez, sin guardarlo también en la ventana (serían dos copias en la memoria). */
    override fun all(): ByteArray = fill(0, size.toInt())

    private fun fill(pos: Long, len: Int): ByteArray {
        val out = ByteArray(minOf(size - pos, len.toLong()).toInt())
        val buf = java.nio.ByteBuffer.wrap(out)
        while (buf.hasRemaining()) if (ch.read(buf, pos + buf.position()) < 0) break
        return if (buf.hasRemaining()) out.copyOf(buf.position()) else out
    }

    private companion object { const val WINDOW = 1 shl 20 }
}

/**
 * El contenedor del DWG: el localizador de secciones de R13 a 2000 y las páginas cifradas y comprimidas de 2004 en adelante
 * (también 2010, 2013 y 2018). Pasado a Kotlin de un lector propio anterior. La 2007 tiene otro contenedor: [Dwg2007].
 */
internal object DwgFile {
    /** [spill]: carpeta para los objetos que pasan de [maxSection] (no caben en la memoria); nula = se rechazan. */
    fun sections(src: Src, maxSection: Long, spill: java.io.File? = null, cancelled: () -> Boolean = { false }): DwgSections {
        if (src.size < 0x100) throw DxfError("El archivo es muy pequeño para ser un plano DWG: puede estar cortado.")
        val head = src.read(0, 0x100)
        val magic = String(head, 0, 6, Charsets.ISO_8859_1)
        val ver = Ver.of(magic) ?: throw DxfError(DwgReader.OLD)
        return when (ver) {
            Ver.R13, Ver.R14, Ver.R2000 -> {
                // Hasta la 2000 los objetos van sueltos en el archivo y se leen en la memoria (no usan el temporal): con [spill] el
                // tope es la octava parte de la memoria, así que aquí vale el de antes, la mitad (auditoría 2026-12-14, hallazgo 6).
                val cap = if (spill != null) maxSection * 4 else maxSection
                if (src.size > cap) throw tooBig(cap)
                r2000(src.all(), ver)
            }
            Ver.R2007 -> r2007(src, head, maxSection, spill, cancelled)
            else -> r2004(src, head, ver, maxSection, spill, cancelled)
        }
    }

    private fun tooBig(max: Long) = DxfError("El plano es muy grande para la memoria de este teléfono (sus objetos pasan de ${max / (1024 * 1024)} MB). " +
        "En el PC guarda solo la parte que necesitas (comando BLOQUEDISC/WBLOCK) o ábrelo en un teléfono con más memoria.")

    private fun rl(b: ByteArray, o: Int): Long = if (o < 0 || o + 4 > b.size) 0L else
        (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)
    private fun rll(b: ByteArray, o: Int): Long = if (o < 0 || o + 8 > b.size) 0L else rl(b, o) or (rl(b, o + 4) shl 32)

    // ---------- R13 a 2000 ----------
    private fun r2000(file: ByteArray, ver: Ver): DwgSections {
        val n = rl(file, 0x15).toInt().coerceIn(0, 16)
        val recs = HashMap<Int, Pair<Int, Int>>()
        for (i in 0 until n) {
            val o = 0x19 + i * 9
            recs[file[o].toInt() and 0xFF] = rl(file, o + 1).toInt() to rl(file, o + 5).toInt()
        }
        fun get(k: Int): ByteArray {
            val (s, z) = recs[k] ?: return ByteArray(0)
            if (s < 0 || z < 0 || s >= file.size) return ByteArray(0)
            return file.copyOfRange(s, minOf(file.size.toLong(), s.toLong() + z).toInt())
        }
        val handles = get(2)
        if (handles.isEmpty()) throw DxfError("El DWG está dañado: no se encontró el mapa de objetos.")
        return DwgSections(ver, file[0x0b].toInt() and 0xFF, get(0), get(1), handles, ArrayBytes(file))
    }

    // ---------- 2004 en adelante ----------
    private fun decryptHeader(head: ByteArray): ByteArray {
        val out = head.copyOfRange(0x80, 0x80 + 0x6c)
        var seed = 1
        for (i in out.indices) {
            seed = seed * 0x343fd + 0x269ec3
            out[i] = (out[i].toInt() xor (seed ushr 16)).toByte()
        }
        return out
    }

    private class Desc(val name: String, val maxSize: Int, val compressed: Int, val pages: List<LongArray>, val size: Long)

    private fun r2004(src: Src, head: ByteArray, ver: Ver, maxSection: Long, spill: java.io.File?, cancelled: () -> Boolean): DwgSections {
        val hdr = decryptHeader(head)
        if (String(hdr, 0, 11, Charsets.ISO_8859_1) != "AcFssFcAJMB") throw DxfError("El DWG está dañado o cifrado con contraseña.")
        val pageMapAddr = rll(hdr, 0x54) + 0x100
        val sectionMapId = rl(hdr, 0x5c).toInt()
        val pageMap = system(src, pageMapAddr)
        val pages = HashMap<Int, Long>() // número de página → dónde empieza
        val sizes = HashMap<Int, Long>() // y cuánto ocupa
        var addr = 0x100L
        var o = 0
        while (o + 8 <= pageMap.size) {
            val id = rl(pageMap, o).toInt()
            val size = rl(pageMap, o + 4)
            o += 8
            if (id < 0) o += 16 else { pages[id] = addr; sizes[id] = size }
            addr += size
        }
        val smapAddr = pages[sectionMapId] ?: throw DxfError("El DWG está dañado: falta el mapa de secciones.")
        val smap = system(src, smapAddr)
        val nsec = rl(smap, 0).toInt().coerceIn(0, 1000)
        o = 20
        val descs = ArrayList<Desc>()
        for (s in 0 until nsec) {
            if (o + 96 > smap.size) break
            val size = rll(smap, o)
            val npages = rl(smap, o + 8).toInt()
            val maxSize = rl(smap, o + 12).toInt()
            val compressed = rl(smap, o + 20).toInt()
            var e = o + 32
            while (e < o + 96 && smap[e] != 0.toByte()) e++
            val name = String(smap, o + 32, e - (o + 32), Charsets.ISO_8859_1)
            o += 96
            val pg = ArrayList<LongArray>()
            for (k in 0 until npages.coerceIn(0, 1_000_000)) {
                if (o + 16 > smap.size) break
                pg += longArrayOf(rl(smap, o), rl(smap, o + 4), rll(smap, o + 8))
                o += 16
            }
            descs += Desc(name, maxSize, compressed, pg, size)
        }
        fun sizeOf(d: Desc): Long {
            if (d.maxSize <= 0 || d.maxSize > (64 shl 20)) throw DxfError("El DWG está dañado (páginas de tamaño raro).")
            // Sin tamaño declarado: el de todas sus páginas.
            return if (d.size > 0) d.size else d.pages.size.toLong() * d.maxSize
        }
        // Cada página de [d], ya descomprimida: dónde va, sus bytes y cuántos. Cada página se comprime sola (sus referencias hacia
        // atrás no salen de ella), así que se descomprime aparte y se pone en su sitio (en la memoria o en el disco).
        fun pagesOf(d: Desc, total: Long, use: (Long, ByteArray, Int) -> Unit) {
            val scratch = ByteArray(d.maxSize)
            for (p in d.pages) {
                // «Cancelar» también mientras se descomprime (con 2 GB eran minutos sin salida; auditoría 2026-12-14, hallazgo 17).
                if (cancelled()) throw java.util.concurrent.CancellationException("Lectura cancelada")
                val paddr = pages[p[0].toInt()] ?: continue
                val start = p[2]
                if (start < 0 || start >= total) continue
                // La página entera de una vez (encabezado de 32 bytes y datos).
                val psize = (sizes[p[0].toInt()] ?: 0L).coerceIn(0L, 64L shl 20).toInt()
                val page = src.read(paddr, psize)
                if (page.size < 32) continue
                // El encabezado de cada página va cifrado con su dirección.
                val mask = 0x4164536bL xor (paddr and 0xFFFFFFFFL)
                val compSize = (rl(page, 8) xor mask).toInt()
                if (compSize < 0) continue
                val to = minOf(page.size.toLong(), 32L + compSize).toInt()
                val room = minOf(total - start, d.maxSize.toLong()).toInt()
                // Una página dañada queda en ceros: lo que tenga se cuenta luego como dañado y se lee lo demás.
                java.util.Arrays.fill(scratch, 0, room, 0)
                val n = if (d.compressed == 2) { try { Lz.decompress(page, 32, to, scratch, 0, room) } catch (e: RuntimeException) { }; room }
                    else minOf(to - 32, p[1].toInt(), room).coerceAtLeast(0).also { System.arraycopy(page, 32, scratch, 0, it) }
                use(start, scratch, n)
            }
        }
        fun read(name: String): ByteArray {
            val d = descs.firstOrNull { it.name == name } ?: return ByteArray(0)
            val size = sizeOf(d)
            if (size < 0 || size > maxSection) throw tooBig(maxSection)
            val out = ByteArray(size.toInt())
            pagesOf(d, size) { start, data, n -> System.arraycopy(data, 0, out, start.toInt(), n) }
            return out
        }
        val handles = read("AcDb:Handles")
        val classes = read("AcDb:Classes")
        val header = read("AcDb:Header")
        val od = descs.firstOrNull { it.name == "AcDb:AcDbObjects" }
        val objects: Bytes = if (od != null && spill != null && sizeOf(od) > maxSection) spillTo(sizeOf(od), spill) { use -> pagesOf(od, sizeOf(od), use) } else ArrayBytes(read("AcDb:AcDbObjects"))
        if (handles.isEmpty() || objects.size == 0L) throw DxfError("El DWG está dañado: faltan sus objetos.")
        return DwgSections(ver, head[0x0b].toInt() and 0xFF, header, classes, handles, objects)
    }

    // Los objetos que no caben en la memoria van a un archivo temporal mapeado (se borra al terminar; Android lo deja leer mientras
    // siga mapeado). Hasta 2 GB descomprimidos: el mapa de objetos guarda las posiciones en Int. [pages] entrega cada página con su lugar.
    private fun spillTo(size: Long, dir: java.io.File, pages: ((Long, ByteArray, Int) -> Unit) -> Unit): Bytes {
        val max = Int.MAX_VALUE.toLong() - 8
        if (size < 0 || size > max) throw tooBig(max)
        dir.mkdirs()
        // Lo que quedó de una lectura que se cortó (la app se cerró a la mitad) se borra: eran hasta 2 GB para siempre (hallazgo 18).
        dir.listFiles()?.forEach { it.delete() }
        if (dir.usableSpace in 1 until size + (64L shl 20)) throw DxfError("No hay espacio en el teléfono para abrir este plano: necesita " +
            "unos ${(size shr 20) + 64} MB libres.")
        val f = java.io.File.createTempFile("dwg-objetos", ".tmp", dir)
        try {
            java.io.RandomAccessFile(f, "rw").use { raf ->
                raf.setLength(size)
                pages { start, data, n -> raf.seek(start); raf.write(data, 0, n) }
                val ch = raf.channel
                val parts = Array(((size + (1L shl 30) - 1) ushr 30).toInt()) { k ->
                    val at = k.toLong() shl 30
                    ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, at, minOf(1L shl 30, size - at))
                }
                return MappedBytes(parts, size)
            }
        } finally { if (!f.delete()) f.deleteOnExit() }
    }

    // ---------- 2007 a 2009 (0.27.0) ----------
    private fun r2007(src: Src, head: ByteArray, maxSection: Long, spill: java.io.File?, cancelled: () -> Boolean): DwgSections {
        val f = Dwg2007.open(src, cancelled)
        fun desc(name: String) = f.descs.firstOrNull { it.name == name }
        fun read(name: String): ByteArray {
            val d = desc(name) ?: return ByteArray(0)
            if (d.size < 0 || d.size > maxSection) throw tooBig(maxSection)
            val out = ByteArray(d.size.toInt())
            f.each(d) { start, data, n -> System.arraycopy(data, 0, out, start.toInt(), n) }
            return out
        }
        val handles = read("AcDb:Handles")
        val od = desc("AcDb:AcDbObjects")
        val objects: Bytes = if (od != null && spill != null && od.size > maxSection) spillTo(od.size, spill) { use -> f.each(od, use) } else ArrayBytes(read("AcDb:AcDbObjects"))
        if (handles.isEmpty() || objects.size == 0L) throw DxfError("El DWG está dañado: faltan sus objetos.")
        return DwgSections(Ver.R2007, head[0x0b].toInt() and 0xFF, read("AcDb:Header"), read("AcDb:Classes"), handles, objects)
    }

    /** Una sección del sistema (mapa de páginas o de secciones): encabezado de 20 bytes y datos, comprimidos si el tipo es 2. */
    private fun system(src: Src, addr: Long): ByteArray {
        val h = src.read(addr, 20)
        if (addr < 0 || h.size < 20) throw DxfError("El DWG está dañado: una sección queda fuera del archivo.")
        val dsize = rl(h, 4).toInt()
        val csize = rl(h, 8).toInt()
        val type = rl(h, 12).toInt()
        if (dsize < 0 || dsize > (64 shl 20) || csize < 0 || csize > (64 shl 20)) throw DxfError("El DWG está dañado (sección del sistema rara).")
        val data = src.read(addr + 20, csize)
        if (type != 2) return data
        val out = ByteArray(dsize)
        Lz.decompress(data, 0, data.size, out, 0, dsize)
        return out
    }
}

/**
 * La compresión de las páginas desde la 2004 (una variante de LZ77, descrita en la especificación pública). Escribe en [dst]
 * desde [d0] a lo sumo [max] bytes; lo que falte queda en cero. Datos dañados: [DxfError].
 */
internal object Lz {
    fun decompress(src: ByteArray, s0: Int, s1: Int, dst: ByteArray, d0: Int, max: Int) {
        var i = s0
        var d = d0
        val dEnd = d0 + max
        fun get(): Int { if (i >= s1) throw DxfError("El DWG está dañado (datos comprimidos cortados)."); return src[i++].toInt() and 0xFF }
        var op = 0
        /** Largo de los literales; si el byte es un código de copia, queda en [op] y da 0. */
        fun litLen(): Int {
            if (i >= s1) return 0
            val b = src[i++].toInt() and 0xFF
            op = 0
            if (b in 1..0x0F) return b + 3
            if (b == 0) {
                var total = 0x0F
                while (true) { val c = get(); if (c == 0) total += 0xFF else return total + c + 3 }
            }
            op = b
            return 0
        }
        fun longOff(): Int {
            var b = get()
            if (b != 0) return b
            var total = 0xFF
            while (true) { b = get(); if (b != 0) return total + b; total += 0xFF }
        }
        var lit = 0
        fun twoByte(): Int { val a = get(); val b = get(); lit = a and 3; return (a ushr 2) or (b shl 6) }
        fun literal(n: Int) {
            if (i + n > s1) throw DxfError("El DWG está dañado (datos comprimidos cortados).")
            val k = minOf(n, dEnd - d).coerceAtLeast(0)
            System.arraycopy(src, i, dst, d, k)
            i += n; d += k
        }
        lit = litLen()
        literal(lit)
        while (i < s1 && d < dEnd) {
            if (op == 0) op = get()
            val count: Int
            val off: Int
            when {
                op >= 0x40 -> {
                    count = (op ushr 4) - 1
                    off = (get() shl 2) or ((op and 0x0C) ushr 2)
                    if (op and 3 != 0) { lit = op and 3; op = 0 } else lit = litLen()
                }
                op in 0x21..0x3F -> { count = op - 0x1E; off = twoByte(); if (lit != 0) op = 0 else lit = litLen() }
                op == 0x20 -> { count = longOff() + 0x21; off = twoByte(); if (lit != 0) op = 0 else lit = litLen() }
                op == 0x11 -> break
                op in 0x10..0x1F -> {
                    count = if (op and 7 == 0) longOff() + 9 else (op and 7) + 2
                    off = twoByte() + 0x3FFF + ((op and 8) shl 11)
                    if (lit != 0) op = 0 else lit = litLen()
                }
                else -> throw DxfError("El DWG está dañado (código de compresión raro).")
            }
            val back = off + 1
            if (back > d - d0) throw DxfError("El DWG está dañado (referencia hacia atrás fuera de los datos).")
            var from = d - back
            val n = minOf(count, dEnd - d)
            // Copia byte a byte: el origen puede solaparse con lo que se va escribiendo.
            for (k in 0 until n) dst[d++] = dst[from++]
            literal(lit)
        }
    }
}
