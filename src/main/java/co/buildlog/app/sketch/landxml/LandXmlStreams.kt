package co.buildlog.app.sketch.landxml

import java.io.InputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.coroutines.cancellation.CancellationException

/*
 * Lo que va entre el archivo y el lector de XML (0.25.0): contar los bytes (avance y «Cancelar»), el tope de tamaño (también lo
 * descomprimido de un .zip) y los cortes contra archivos armados para llenar la memoria; y mirar el comienzo de un archivo (¿es un
 * LandXML? ¿un .zip con uno?) sin leerlo entero.
 */

/** Cuenta los bytes leídos del archivo: [progress] cada ~1 MB y, si [cancelled], corta la lectura. */
internal class LandXmlCount(private val inp: InputStream, private val progress: ((Long) -> Unit)?,
                            private val cancelled: () -> Boolean) : InputStream() {
    var total = 0L
        private set
    private var next = 1L shl 20
    private val one = ByteArray(1)

    override fun read(): Int = if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (cancelled()) throw CancellationException("Lectura cancelada")
        val r = inp.read(b, off, len)
        if (r > 0) {
            total += r
            if (total >= next) { progress?.invoke(total); next = total + (1L shl 20) }
        }
        return r
    }
}

/**
 * Los bytes que aún se pueden leer (el tope de tamaño, compartido entre las partes de un .zip). [max]: el tope de tamaño. En un
 * .zip, además, lo descomprimido va con lo comprimido leído ([packed]): a lo sumo [LandXmlReader.ZIP_RATIO] veces eso, y nunca menos
 * de [floor] (segunda revisión de la 0.25.0: un .zip armado para inflarse se para pronto, y uno de verdad se lee entero como el
 * mismo archivo sin comprimir).
 */
internal class LandXmlBytes(private val max: Long, private val packed: (() -> Long)? = null, private val floor: Long = max) {
    var used = 0L
        private set
    /** El tope de ahora. */
    val cap: Long get() = packed?.let { p -> minOf(max, maxOf(floor, LandXmlReader.ZIP_RATIO * p())) } ?: max
    val left: Long get() = cap - used
    fun take(n: Int) { used += n }
}

/**
 * Lo que recibe el lector de XML. Se detiene (como si el archivo se acabara) al pasar el tope de tamaño ([SIZE]) o donde el archivo
 * trae un texto o una etiqueta larguísimos ([LONG]: el lector de XML los guardaría enteros en la memoria). [eof]: el archivo de
 * verdad se acabó.
 */
internal class LandXmlGuard(private val inp: InputStream, val bytes: LandXmlBytes) : InputStream() {
    var stop = 0
        private set
    var eof = false
        private set
    private val one = ByteArray(1)

    // Dónde va: fuera de las etiquetas, dentro de una, en un comentario, CDATA, instrucción o declaración.
    private var st = TEXT
    /** Bytes desde la última etiqueta (el lector de XML junta el texto de entre etiquetas, con comentarios en medio). */
    private var text = 0L
    /** Bytes de la etiqueta que se lee. */
    private var tag = 0
    /** La comilla abierta dentro de la etiqueta (0 = ninguna). */
    private var quote = 0
    /** Cuántos «-», «]» o «?» seguidos van (para «-->», «]]>» y «?>»). */
    private var run = 0
    /** Los últimos 8 bytes entregados que no son espacios ni ceros (para saber si el archivo termina en «LandXML>»). */
    private var tail = 0L

    /** El archivo, hasta donde se entregó, termina con el cierre del LandXML («</LandXML>»): estaba completo. */
    val closed get() = tail == CLOSE

    override fun read(): Int = if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (stop != 0 || eof) return -1
        if (len == 0) return 0
        if (bytes.left <= 0) {
            // Justo en el tope: si el archivo ya se acabó no es un corte.
            if (inp.read(one, 0, 1) < 0) eof = true else stop = SIZE
            return -1
        }
        val r = inp.read(b, off, minOf(len.toLong(), bytes.left).toInt())
        if (r < 0) { eof = true; return -1 }
        bytes.take(r)
        val ok = scan(b, off, r)
        return if (ok == 0 && stop != 0) -1 else ok
    }

    /** Revisa los bytes recién leídos; devuelve cuántos se entregan (menos si hay que parar). */
    private fun scan(b: ByteArray, off: Int, r: Int): Int {
        for (i in off until off + r) {
            val c = b[i].toInt() and 0xFF
            if (c > SP) tail = (tail shl 8) or c.toLong()
            when (st) {
                TEXT -> if (c == LT) st = OPEN else if (++text > MAX_TEXT) return halt(i - off)
                OPEN -> when (c) {
                    BANG -> st = DECL0
                    QM -> { st = PROC; run = 0; if (++text > MAX_TEXT) return halt(i - off) }
                    else -> { st = TAG; tag = 2; quote = 0; text = 0; if (c == '"'.code || c == '\''.code) quote = c else if (c == GT) st = TEXT }
                }
                TAG -> {
                    if (++tag > MAX_TAG) return halt(i - off)
                    if (quote != 0) { if (c == quote) quote = 0 }
                    else if (c == '"'.code || c == '\''.code) quote = c
                    else if (c == GT) st = TEXT
                }
                DECL0 -> {
                    st = when (c) { '-'.code -> DECL1; '['.code -> CDATA; else -> DECL }
                    run = 0
                    if (++text > MAX_TEXT) return halt(i - off)
                }
                DECL1 -> { st = if (c == '-'.code) COMMENT else DECL; run = 0; if (++text > MAX_TEXT) return halt(i - off) }
                else -> {
                    if (++text > MAX_TEXT) return halt(i - off)
                    when (st) {
                        COMMENT -> if (c == '-'.code) run++ else { if (c == GT && run >= 2) st = TEXT; run = 0 }
                        CDATA -> if (c == ']'.code) run++ else { if (c == GT && run >= 2) st = TEXT; run = 0 }
                        PROC -> if (c == QM) run = 1 else { if (c == GT && run == 1) st = TEXT; run = 0 }
                        DECL -> if (c == GT) st = TEXT
                    }
                }
            }
        }
        return r
    }

    private fun halt(k: Int): Int { stop = LONG; return k }

    companion object {
        private const val SP = 32
        /** «LandXML>» en 8 bytes. */
        private val CLOSE = "LandXML>".fold(0L) { a, ch -> (a shl 8) or ch.code.toLong() }
        const val SIZE = 1
        const val LONG = 2
        /** Texto (o CDATA, comentarios) seguido más largo que se acepta: unos 400.000 puntos en una lista. */
        const val MAX_TEXT = 8L shl 20
        /** Etiqueta más larga que se acepta (con sus atributos). */
        const val MAX_TAG = 64 shl 10

        private const val TEXT = 0; private const val OPEN = 1; private const val TAG = 2; private const val DECL0 = 3
        private const val DECL1 = 4; private const val COMMENT = 5; private const val CDATA = 6; private const val PROC = 7
        private const val DECL = 8
        private const val LT = '<'.code; private const val GT = '>'.code; private const val BANG = '!'.code; private const val QM = '?'.code
    }
}

/** Mirar el comienzo de un archivo: ¿LandXML?, ¿.zip?, ¿XML de otra cosa? Nunca lanza. */
internal object LandXmlHead {
    /** El comienzo es de un LandXML. */
    const val LAND = 1
    /** XML con otro elemento raíz. */
    const val OTHER = 2
    /** Trae <!DOCTYPE o <!ENTITY antes del elemento raíz. */
    const val DOCTYPE = 3
    /** No alcanzan los bytes para saber (o no es XML). */
    const val MORE = 4

    fun isZip(h: ByteArray, n: Int) = minOf(n, h.size) >= 4 && h[0] == 'P'.code.toByte() && h[1] == 'K'.code.toByte() &&
        h[2] == 3.toByte() && h[3] == 4.toByte()

    /** El texto del comienzo: UTF-8 (con o sin marca) o UTF-16 (con marca o por «<?» con ceros); lo demás como Latin-1. */
    private fun decode(h: ByteArray, n: Int): String {
        val m = minOf(n, h.size)
        fun b(i: Int) = if (i < m) h[i].toInt() and 0xFF else -1
        return when {
            b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF -> String(h, 3, m - 3, Charsets.UTF_8)
            b(0) == 0xFE && b(1) == 0xFF -> String(h, 2, (m - 2) and 1.inv(), Charsets.UTF_16BE)
            b(0) == 0xFF && b(1) == 0xFE -> String(h, 2, (m - 2) and 1.inv(), Charsets.UTF_16LE)
            b(0) == 0 && b(1) == '<'.code -> String(h, 0, m and 1.inv(), Charsets.UTF_16BE)
            b(0) == '<'.code && b(1) == 0 -> String(h, 0, m and 1.inv(), Charsets.UTF_16LE)
            else -> String(h, 0, m, Charsets.ISO_8859_1)
        }
    }

    /** ¿Empieza (tras la marca y los espacios) con «<»? Un DXF o un DWG nunca. */
    fun isXml(h: ByteArray, n: Int): Boolean = try {
        decode(h, n).trimStart().startsWith("<")
    } catch (e: Exception) { false }

    /** Qué hay antes y en el elemento raíz: [LAND], [OTHER], [DOCTYPE] o [MORE]. */
    fun prolog(h: ByteArray, n: Int): Int = try { prolog(decode(h, n)) } catch (e: Exception) { MORE }

    private fun prolog(s: String): Int {
        var i = 0
        while (true) {
            while (i < s.length && s[i].isWhitespace()) i++
            if (i >= s.length) return MORE
            if (s[i] != '<') return OTHER
            when {
                s.startsWith("<?", i) -> { val e = s.indexOf("?>", i + 2); if (e < 0) return MORE; i = e + 2 }
                s.startsWith("<!--", i) -> { val e = s.indexOf("-->", i + 4); if (e < 0) return MORE; i = e + 3 }
                s.startsWith("<!", i) -> return DOCTYPE
                else -> {
                    var e = i + 1
                    while (e < s.length && !s[e].isWhitespace() && s[e] != '>' && s[e] != '/') e++
                    if (e >= s.length) return MORE
                    return if (s.substring(i + 1, e).substringAfterLast(':') == "LandXML") LAND else OTHER
                }
            }
        }
    }

    /** Partes del comienzo de un .zip que se miran, a lo sumo. */
    private const val HEAD_ENTRIES = 8
    /** Lo que se descomprime, a lo sumo, para saltar una parte del comienzo. */
    private const val SKIP_MAX = 1 shl 20

    /**
     * Un .zip cuyo primer «.xml» empieza como un LandXML (guardado tal cual o comprimido: se descomprime lo que cabe en [h]). Antes
     * de él puede haber carpetas o archivos pequeños (un «léame»), si caben enteros en [h]. Sin clave.
     */
    fun zipLooks(h: ByteArray, n: Int): Boolean {
        val m = minOf(n, h.size)
        fun u16(i: Int) = (h[i].toInt() and 0xFF) or ((h[i + 1].toInt() and 0xFF) shl 8)
        fun u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16)
        var p = 0
        repeat(HEAD_ENTRIES) {
            if (p + 30 > m || h[p] != 'P'.code.toByte() || h[p + 1] != 'K'.code.toByte() || h[p + 2] != 3.toByte() || h[p + 3] != 4.toByte()) return false
            val flags = u16(p + 6); val method = u16(p + 8); val size = u32(p + 18); val nameLen = u16(p + 26); val extraLen = u16(p + 28)
            if (flags and 1 != 0 || p + 30 + nameLen > m) return false
            val name = String(h, p + 30, nameLen, if (flags and 0x800 != 0) Charsets.UTF_8 else Charsets.ISO_8859_1)
            val start = p + 30 + nameLen + extraLen
            if (start >= m) return false
            if (name.lowercase().endsWith(".xml") && entryLand(h, start, m, method)) return true
            // La parte siguiente: después de los datos de esta (y de su «descriptor», si lo trae).
            val end: Long = when {
                flags and 8 == 0 -> start + size
                method == 8 -> deflateEnd(h, start, m).toLong().takeIf { it >= 0 }?.let { e ->
                    e + if (e + 4 <= m && h[e.toInt()] == 'P'.code.toByte() && h[e.toInt() + 1] == 'K'.code.toByte() &&
                        h[e.toInt() + 2] == 7.toByte() && h[e.toInt() + 3] == 8.toByte()) 16 else 12
                } ?: return false
                else -> return false
            }
            if (end + 30 > m) return false
            p = end.toInt()
        }
        return false
    }

    /** ¿La parte que empieza en [start] (guardada o comprimida) es un LandXML? Con lo que haya hasta [m]. */
    private fun entryLand(h: ByteArray, start: Int, m: Int, method: Int): Boolean = when (method) {
        0 -> prolog(h.copyOfRange(start, m), m - start) == LAND
        8 -> {
            val out = ByteArray(4096)
            var k = 0
            val inf = Inflater(true)
            try {
                inf.setInput(h, start, m - start)
                while (k < out.size && !inf.finished()) {
                    val r = inf.inflate(out, k, out.size - k)
                    if (r == 0) break
                    k += r
                }
            } catch (e: DataFormatException) {
                // Lo que alcanzó a salir sirve.
            } finally { inf.end() }
            prolog(out, k) == LAND
        }
        else -> false
    }

    /** Dónde terminan los datos comprimidos que empiezan en [start], si terminan antes de [m]; -1 si no. */
    private fun deflateEnd(h: ByteArray, start: Int, m: Int): Int {
        val inf = Inflater(true)
        try {
            inf.setInput(h, start, m - start)
            val out = ByteArray(8192)
            var total = 0
            while (true) {
                val r = inf.inflate(out)
                if (inf.finished()) return m - inf.remaining
                if (r == 0) return -1
                total += r
                if (total > SKIP_MAX) return -1
            }
        } catch (e: DataFormatException) {
            return -1
        } finally { inf.end() }
    }
}
