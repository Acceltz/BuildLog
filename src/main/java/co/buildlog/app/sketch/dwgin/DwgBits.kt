package co.buildlog.app.sketch.dwgin

/**
 * Lector de los tipos «por bits» del DWG (B, BB, BS, BL, BD, DD, MC, MS, H, T…), según la especificación pública del formato
 * (Open Design Alliance, «Open Design Specification for .dwg files»). Pasado a Kotlin de un lector propio anterior. Las posiciones van en bits ([pos], [end]) y en Long: una sección de objetos de más de 256 MB pasa de
 * 2.147 millones de bits.
 */
internal class Bits(val data: Bytes, var pos: Long = 0, end: Long = data.size * 8L) {
    constructor(data: ByteArray, pos: Long = 0, end: Long = data.size * 8L) : this(ArrayBytes(data), pos, end)

    var end: Long = minOf(end, data.size * 8L)

    val remaining get() = end - pos

    fun b(): Boolean {
        if (pos >= end) throw DwgBad("se acabaron los datos")
        val byte = data[pos ushr 3].toInt()
        val bit = (byte shr (7 - (pos and 7).toInt())) and 1
        pos++
        return bit == 1
    }

    fun bits(n: Int): Int { var v = 0; repeat(n) { v = (v shl 1) or (if (b()) 1 else 0) }; return v }

    /** Un byte (RC), sin signo. */
    fun rc(): Int {
        if (pos + 8 > end) throw DwgBad("se acabaron los datos")
        val i = pos ushr 3
        val s = (pos and 7).toInt()
        val v = if (s == 0) data[i].toInt() and 0xFF
        else {
            val a = (data[i].toInt() shl s) and 0xFF
            val c = if (i + 1 < data.size) (data[i + 1].toInt() and 0xFF) ushr (8 - s) else 0
            a or c
        }
        pos += 8
        return v
    }

    fun skipBytes(n: Long) { if (n < 0 || pos + n * 8 > end) throw DwgBad("salto fuera de los datos"); pos += n * 8 }

    /** [n] bytes seguidos (RC), alineados o no (la foto guardada de una entidad no empieza en un byte entero; 0.24.0). */
    fun bytes(n: Int): ByteArray {
        if (n < 0 || pos + n * 8L > end) throw DwgBad("bytes fuera de los datos")
        val out = ByteArray(n)
        if (pos and 7 == 0L) { val i = pos ushr 3; for (k in 0 until n) out[k] = data[i + k]; pos += n * 8L }
        else for (k in 0 until n) out[k] = rc().toByte()
        return out
    }
    fun rs(): Int = rc() or (rc() shl 8)
    fun rl(): Long = rs().toLong() or (rs().toLong() shl 16)
    fun rd(): Double {
        var v = 0L
        for (k in 0 until 8) v = v or (rc().toLong() shl (8 * k))
        return java.lang.Double.longBitsToDouble(v)
    }
    fun bb(): Int = bits(2)
    fun bs(): Int = when (bb()) { 0 -> rs(); 1 -> rc(); 2 -> 0; else -> 256 }
    fun bl(): Long = when (bb()) { 0 -> rl(); 1 -> rc().toLong(); else -> 0L }
    fun bll(): Long { val n = bits(3); var v = 0L; for (i in 0 until n) v = v or (rc().toLong() shl (8 * i)); return v }
    fun bd(): Double = when (bb()) { 0 -> rd(); 1 -> 1.0; 2 -> 0.0; else -> throw DwgBad("BD raro") }

    /** Doble con valor por defecto (DD): se cambian solo algunos bytes de [def]. */
    fun dd(def: Double): Double {
        val raw = java.lang.Double.doubleToRawLongBits(def)
        return when (bb()) {
            0 -> def
            1 -> { var v = raw and 0xFFFFFFFFL.inv(); for (i in 0 until 4) v = v or (rc().toLong() shl (8 * i)); java.lang.Double.longBitsToDouble(v) }
            2 -> {
                val b4 = rc().toLong(); val b5 = rc().toLong()
                var v = raw and 0x0000FFFFFFFFFFFFL.inv() or (b4 shl 32) or (b5 shl 40)
                v = v and 0xFFFFFFFFL.inv()
                for (i in 0 until 4) v = v or (rc().toLong() shl (8 * i))
                java.lang.Double.longBitsToDouble(v)
            }
            else -> rd()
        }
    }

    fun bd3(out: DoubleArray) { out[0] = bd(); out[1] = bd(); out[2] = bd() }
    /** Espesor (BT): desde la 2000 un bit dice si es 0. */
    fun bt(r2000: Boolean): Double = if (r2000 && b()) 0.0 else bd()
    /** Extrusión (BE): desde la 2000 un bit dice si es (0, 0, 1). */
    fun be(r2000: Boolean, out: DoubleArray) { if (r2000 && b()) { out[0] = 0.0; out[1] = 0.0; out[2] = 1.0 } else bd3(out) }

    /** Carácter modular (MC) con signo. */
    fun mc(): Long {
        var v = 0L; var shift = 0
        repeat(10) {
            val c = rc()
            if (c and 0x80 != 0) { v = v or ((c and 0x7F).toLong() shl shift); shift += 7 }
            else { v = v or ((c and 0x3F).toLong() shl shift); return if (c and 0x40 != 0) -v else v }
        }
        throw DwgBad("MC raro")
    }

    /** Carácter modular sin signo. */
    fun umc(): Long {
        var v = 0L; var shift = 0
        repeat(10) {
            val c = rc()
            v = v or ((c and 0x7F).toLong() shl shift); shift += 7
            if (c and 0x80 == 0) return v
        }
        throw DwgBad("UMC raro")
    }

    /** Corto modular (MS). */
    fun ms(): Long {
        var v = 0L; var shift = 0
        repeat(4) {
            val w = rs()
            if (w and 0x8000 != 0) { v = v or ((w and 0x7FFF).toLong() shl shift); shift += 15 }
            else { v = v or (w.toLong() shl shift); return v }
        }
        throw DwgBad("MS raro")
    }

    /** Una referencia a otro objeto (H): código y valor; [absolute] la resuelve. */
    fun h(): Long {
        val c = rc()
        val n = c and 0x0F
        if (n > 8) throw DwgBad("referencia rara")
        var v = 0L
        repeat(n) { v = (v shl 8) or rc().toLong() }
        lastCode = c ushr 4
        return v
    }
    /** El código de la última referencia leída con [h]. */
    var lastCode = 0; private set

    /** Tipo de objeto (desde la 2010). */
    fun ot(): Int = when (bb()) { 0 -> rc(); 1 -> rc() + 0x1F0; else -> rs() }

    /** Texto de 8 bits (hasta la 2004), Windows-1252 con «\U+XXXX». */
    fun tv(): String {
        val n = bs()
        if (pos + n * 8L > end) throw DwgBad("texto fuera de los datos")
        val sb = StringBuilder(n)
        for (k in 0 until n) { val c = rc(); if (c == 0) { skipBytes((n - k - 1).toLong()); break }; sb.append(cp1252(c)) }
        return sb.toString()
    }

    /** Texto Unicode (desde la 2007). */
    fun tu(): String {
        val n = bs()
        if (pos + n * 16L > end) throw DwgBad("texto fuera de los datos")
        val ch = CharArray(n) { rs().toChar() }
        var m = n
        while (m > 0 && ch[m - 1] == '\u0000') m--
        return String(ch, 0, m)
    }

    companion object {
        private val HI = intArrayOf(0x20AC, 0x81, 0x201A, 0x192, 0x201E, 0x2026, 0x2020, 0x2021, 0x2C6, 0x2030, 0x160, 0x2039, 0x152, 0x8D,
            0x17D, 0x8F, 0x90, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x2DC, 0x2122, 0x161, 0x203A, 0x153, 0x9D, 0x17E, 0x178)
        fun cp1252(c: Int): Char = if (c in 0x80..0x9F) HI[c - 0x80].toChar() else c.toChar()

        /** Referencia [v] (con código [code]) a número de objeto, según el número [own] del objeto que la tiene. */
        fun absolute(code: Int, v: Long, own: Long): Long = when (code) {
            0x6 -> own + 1
            0x8 -> own - 1
            0xA -> own + v
            0xC -> own - v
            else -> v
        }
    }
}

/** Datos de un objeto que no cuadran: se salta ese objeto (sin la pila, que no sirve aquí y cuesta). */
internal class DwgBad(msg: String) : Exception(msg) { override fun fillInStackTrace(): Throwable = this }

/**
 * Los bytes de una sección del DWG: en memoria ([ArrayBytes]) o, si no caben, en un archivo temporal mapeado ([MappedBytes]; etapa 7,
 * pedido del usuario: «permíteme abrir un plano de cualquier tamaño»). Las posiciones van en Long.
 */
internal abstract class Bytes {
    abstract val size: Long
    abstract operator fun get(i: Long): Byte
}

internal class ArrayBytes(private val a: ByteArray) : Bytes() {
    override val size get() = a.size.toLong()
    override fun get(i: Long): Byte = a[i.toInt()]
}

/** [parts]: el archivo mapeado de a 1 GB (un MappedByteBuffer llega hasta 2 GB). */
internal class MappedBytes(private val parts: Array<java.nio.MappedByteBuffer>, override val size: Long) : Bytes() {
    override fun get(i: Long): Byte = parts[(i ushr 30).toInt()].get((i and 0x3FFFFFFFL).toInt())
}
