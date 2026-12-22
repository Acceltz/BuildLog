package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.dwgin.LongMap
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.coroutines.cancellation.CancellationException

/**
 * El orden de dibujo de un DXF (0.27.2: «Traer al frente» y «Enviar atrás» de AutoCAD): los objetos SORTENTSTABLE, con el número con que se
 * ordena cada entidad. Van al final del archivo, después de lo que ordenan, y los bloques se dibujan mientras se lee: por eso se buscan antes,
 * de atrás para adelante y sin leer lo demás.
 */
internal object DxfOrder {
    /** De cada entidad que se movió, el número con que se ordena (las demás, el suyo). Vacío si el plano no trae orden. */
    fun read(ch: FileChannel, cancelled: () -> Boolean): LongMap {
        val map = LongMap()
        val at = objects(ch, cancelled)
        if (at < 0) return map
        val lines = Lines(FileFrom(ch, at))
        val ents = LArr(); val keys = LArr()
        fun done() {
            for (i in 0 until minOf(ents.n, keys.n)) if (ents.a[i] != keys.a[i] && map.size < MAX) map.put(ents.a[i], key(keys.a[i]))
            ents.clear(); keys.clear()
        }
        var table = false; var own = false; var pairs = 0
        while (lines.next()) {
            val code = lines.word()
            if (!lines.next()) break
            if ((++pairs and 65535) == 0 && cancelled()) throw CancellationException("Lectura cancelada")
            if (code == "0") {
                if (table) done()
                val t = lines.word()
                if (t == "ENDSEC" || t == "EOF") return map
                table = t == "SORTENTSTABLE"; own = false
            } else if (table) when (code) {
                // El primer 5 es el número de la tabla misma; los suyos van después de esta marca.
                "100" -> own = lines.word() == "AcDbSortentsTable"
                "331" -> if (own && ents.n < MAX) ents.add(lines.word().toLongOrNull(16) ?: 0L)
                "5" -> if (own && keys.n < MAX) keys.add(lines.word().toLongOrNull(16) ?: 0L)
            }
        }
        return map // archivo cortado: la última tabla quedó a medias y no se usa
    }

    /** El 0 va encima de todo, no debajo (así lo hace AutoCAD). */
    fun key(k: Long) = if (k == 0L) Long.MAX_VALUE else k

    /** Dónde empieza lo de la sección OBJECTS; −1 si no hay. */
    private fun objects(ch: FileChannel, cancelled: () -> Boolean): Long {
        val size = ch.size()
        var end = size
        while (end > 0) {
            if (cancelled()) throw CancellationException("Lectura cancelada")
            val from = maxOf(0L, end - CHUNK)
            val lo = maxOf(0L, from - EDGE)
            val b = ByteArray((minOf(size, end + EDGE) - lo).toInt())
            val got = FileFrom(ch, lo).readNBytes0(b)
            for (i in (end - lo).toInt() - 1 downTo (from - lo).toInt()) {
                if (b[i] != 'S'.code.toByte() || i + WORD.length > got || WORD.indices.any { b[i + it] != WORD[it].code.toByte() }) continue
                val before = maxOf(0, i - EDGE)
                if (!ZERO.containsMatchIn(String(b, before, i - before, Charsets.ISO_8859_1))) continue
                val m = HEAD.find(String(b, i, minOf(EDGE, got - i), Charsets.ISO_8859_1)) ?: continue
                when (m.groupValues[1].uppercase()) {
                    "OBJECTS" -> return lo + i + m.value.length
                    "ENTITIES", "BLOCKS", "TABLES", "CLASSES", "HEADER" -> return -1
                }
            }
            end = from
        }
        return -1
    }

    private const val WORD = "SECTION"
    private val ZERO = Regex("(^|\n)[ \t]*0[ \t]*\r?\n[ \t]*$")
    private val HEAD = Regex("^SECTION[ \t]*\r?\n[ \t]*2[ \t]*\r?\n[ \t]*([A-Za-z]+)[ \t]*\r?\n")
    private const val CHUNK = 1L shl 20
    private const val EDGE = 64
    private const val MAX = 1_000_000

    /** El archivo desde [pos], sin mover por dónde lo va leyendo el lector. */
    private class FileFrom(private val ch: FileChannel, private var pos: Long) : InputStream() {
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 1) -1 else b[0].toInt() and 255 }
        override fun read(b: ByteArray, off: Int, len: Int): Int = ch.read(ByteBuffer.wrap(b, off, len), pos).also { if (it > 0) pos += it }
        /** Llena [b] hasta donde alcance (el `readNBytes` de Java no está en Android 8). */
        fun readNBytes0(b: ByteArray): Int { var n = 0; while (n < b.size) { val r = read(b, n, b.size - n); if (r <= 0) break; n += r }; return n }
    }
}

/**
 * Las entidades de un bloque, de una hoja o del espacio modelo, en el orden del archivo (0.27.2): con qué número se ordena cada una y dónde
 * empieza lo suyo (polilíneas, puntos, textos, imágenes y bloques insertados).
 */
internal class Ents {
    private val key = LArr()
    val poly = IArr(); private val point = IArr(); private val text = IArr(); private val pic = IArr(); private val ins = IArr()
    private var moved = false
    val n get() = key.n

    // Lo que haya antes de la primera, debajo.
    init { add(-1L, false, 0, 0, 0, 0, 0) }

    fun add(k: Long, moved: Boolean, po: Int, pt: Int, tx: Int, pc: Int, ins: Int) {
        if (moved) this.moved = true
        val i = n - 1
        // La anterior no dibujó nada: esta toma su lugar.
        if (i >= 0 && poly.a[i] == po && point.a[i] == pt && text.a[i] == tx && pic.a[i] == pc && this.ins.a[i] == ins) { key.a[i] = k; return }
        key.add(k); poly.add(po); point.add(pt); text.add(tx); pic.add(pc); this.ins.add(ins)
    }

    /** Los pedazos en su orden de dibujo; [po]… hasta dónde llega lo de la última. Nulo si ya van en orden. */
    fun sorted(po: Int, pt: Int, tx: Int, pc: Int, ins: Int): Slices? {
        if (!moved || (1 until n).all { key.a[it - 1] <= key.a[it] }) return null
        val ix = (0 until n).sortedBy { key.a[it] }.toIntArray()
        fun ends(a: IArr, end: Int) = a.a.copyOf(n + 1).also { it[n] = end }
        return Slices(ix, ends(poly, po), ends(point, pt), ends(text, tx), ends(pic, pc), ends(this.ins, ins))
    }
}

/** Lo de cada entidad e va de [poly] [e] a [poly] [e + 1] (y así lo demás); [ix]: cuál va primero. */
internal class Slices(val ix: IntArray, val poly: IntArray, val point: IntArray, val text: IntArray, val pic: IntArray, val ins: IntArray)
