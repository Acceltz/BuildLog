package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.dwgin.DwgReader
import java.io.BufferedInputStream
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.*

/**
 * Colores de AutoCAD (ACI, 1 a 255) a RGB. Los nueve primeros son fijos; del 10 al 249 es una rueda de colores (tono cada 15°,
 * cinco brillos y los impares a media saturación), calculada aquí y no copiada de una tabla; del 250 al 255, grises.
 */
object Aci {
    private val LEVELS = doubleArrayOf(1.0, 0.65, 0.5, 0.3, 0.15)
    private val GRAYS = intArrayOf(51, 80, 105, 130, 190, 255)
    private val FIXED = intArrayOf(0xFF0000, 0xFFFF00, 0x00FF00, 0x00FFFF, 0x0000FF, 0xFF00FF, 0xFFFFFF, 0x808080, 0xC0C0C0)
    private val TABLE = IntArray(256) { i ->
        when (i) {
            in 1..9 -> FIXED[i - 1]
            in 10..249 -> {
                val h = ((i - 10) / 10) * 15.0
                val v = LEVELS[(i % 10) / 2]
                val s = if (i % 2 == 0) 1.0 else 0.5
                fun ch(n: Int): Int {
                    val k = (n + h / 60) % 6
                    val f = v - v * s * max(0.0, minOf(k, 4 - k, 1.0))
                    return (255 * f + 1e-9).toInt()
                }
                (ch(5) shl 16) or (ch(3) shl 8) or ch(1)
            }
            in 250..255 -> GRAYS[i - 250].let { (it shl 16) or (it shl 8) or it }
            else -> 0xFFFFFF
        }
    }

    /** El RGB (0xRRGGBB) del color [aci]; fuera de 1–255, el blanco/negro (7). */
    fun rgb(aci: Int): Int = if (aci in 1..255) TABLE[aci] else TABLE[7]

    /**
     * El color para dibujarlo sobre el mapa claro: el blanco y los grises claros se ven casi negros (como en el plano impreso) y
     * los colores muy claros (amarillo, cian) se oscurecen para que se lean.
     */
    fun onMap(rgb: Int): Int {
        val r = rgb shr 16 and 255; val g = rgb shr 8 and 255; val b = rgb and 255
        val lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255
        if (lum <= 0.6) return rgb and 0xFFFFFF
        if (max(r, max(g, b)) - min(r, min(g, b)) < 24) return 0x262626
        val k = 0.6 / lum
        return ((r * k).toInt() shl 16) or ((g * k).toInt() shl 8) or (b * k).toInt()
    }

    /** Lo contrario de [onMap], para el fondo negro (como en AutoCAD): el negro y los grises oscuros se ven claros. */
    fun onDark(rgb: Int): Int {
        val r = rgb shr 16 and 255; val g = rgb shr 8 and 255; val b = rgb and 255
        val lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255
        if (lum >= 0.35) return rgb and 0xFFFFFF
        if (max(r, max(g, b)) - min(r, min(g, b)) < 24) return 0xD0D0D0
        val k = 0.35 / maxOf(lum, 0.02)
        return (minOf(255, (r * k).toInt()) shl 16) or (minOf(255, (g * k).toInt()) shl 8) or minOf(255, (b * k).toInt())
    }
}

/**
 * Lector de DXF de texto (R12 a 2018) hecho en casa, sin bibliotecas: lee el archivo una sola vez, por partes (nunca lo tiene
 * entero en memoria), y entrega solo el espacio modelo ya desarmado en polilíneas, puntos y textos ([DxfDrawing]).
 *
 * Entidades: LINE, LWPOLYLINE, POLYLINE (2D con arcos por «bulge», 3D), ARC, CIRCLE, ELLIPSE, SPLINE (la curva por sus nudos; si no
 * los trae, por los puntos de ajuste o de control), POINT, TEXT, MTEXT (texto plano), ATTRIB, INSERT (bloques desarmados con
 * escala, giro, arreglo de filas y columnas y bloques dentro de bloques hasta [DxfLimits.maxDepth] niveles), DIMENSION (su
 * bloque), SOLID, TRACE, 3DFACE y HATCH (solo el contorno) y LEADER. Lo demás se cuenta en [DxfInfo.skipped].
 *
 * Textos: ANSI_xxxx o UTF-8 según $ACADVER (2007 en adelante siempre UTF-8) y $DWGCODEPAGE; «\U+XXXX» de los 2000–2004. Lo
 * dañado se salta y se cuenta; un archivo cortado entrega lo que alcanzó a leer. Un DWG (2004 en adelante, y de R13 a 2000) lo lee
 * [DwgReader]; un DWG 2007-2009 o anterior a R13 y un DXF binario dan [DxfError] con lo que hay que hacer en el PC.
 */
object DxfReader {
    /**
     * Lee [input] (no lo cierra): un DXF de texto o, si empieza como un DWG, con [DwgReader]. [progress]: bytes leídos (cada ~1 MB);
     * [cancelled]: se consulta seguido y, si da verdadero, la lectura se corta con [CancellationException].
     */
    fun read(input: InputStream, limits: DxfLimits = DxfLimits(), progress: ((Long) -> Unit)? = null, cancelled: () -> Boolean = { false }): DxfDrawing {
        val inp = if (input.markSupported()) input else BufferedInputStream(input, 1 shl 16)
        inp.mark(16)
        val head = ByteArray(6)
        var n = 0
        while (n < head.size) { val r = inp.read(head, n, head.size - n); if (r < 0) break; n += r }
        inp.reset()
        if (DwgReader.isDwg(head, n)) return DwgReader.read(inp, (input as? FileInputStream)?.channel, limits, progress, cancelled)
        return Parser(inp, limits, progress, cancelled).run()
    }

    /** Unidades de $INSUNITS a metros (0 = sin unidades: se toman como metros). */
    fun unitToMeters(insUnits: Int): Double = when (insUnits) {
        1 -> 0.0254; 2 -> 0.3048; 3 -> 1609.344; 4 -> 0.001; 5 -> 0.01; 6 -> 1.0; 7 -> 1000.0; 8 -> 0.0000000254; 9 -> 0.0000254
        10 -> 0.9144; 14 -> 0.1; 15 -> 10.0; 16 -> 100.0; 21 -> 1200.0 / 3937.0
        else -> 1.0
    }

    const val BINARY_HELP = "Es un DXF binario y la app solo lee DXF de texto. En AutoCAD o Civil 3D ábrelo y usa «Guardar como» › DXF sin la " +
        "opción «Binario» (en «Herramientas › Opciones» de esa ventana)."
    const val NOT_DXF = "Este archivo no es un plano DXF."
    const val EMPTY = "El archivo está vacío."

    /**
     * Qué es un archivo por sus primeros [n] bytes (bastan unos 4 KB): nulo si parece un DXF de texto (empieza con un código de
     * grupo: «0» o «999») o un DWG que la app lee; si no, lo que se le dice al usuario. Para no crear un esquema con un archivo que
     * no se va a poder leer.
     */
    fun sniff(head: ByteArray, n: Int = head.size): String? {
        val m = minOf(n, head.size)
        val s = String(head, 0, m, Charsets.ISO_8859_1)
        if (s.startsWith("AutoCAD Binary DXF")) return BINARY_HELP
        if (DwgReader.isDwg(head, m)) return DwgReader.check(head, m)
        if (s.startsWith("AC1") || s.startsWith("AC2")) return DwgReader.OLD
        val t = s.removePrefix("\u00EF\u00BB\u00BF").trimStart()
        if (t.isEmpty()) return EMPTY
        val first = t.substringBefore('\n').trim()
        return if (first.isNotEmpty() && first.length <= 6 && first.all { it.isDigit() || it == '-' }) null else NOT_DXF
    }
}

/** Una transformación del plano: x' = a·x + b·y + e; y' = c·x + d·y + f. */
internal class Xf(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    fun x(x: Double, y: Double) = a * x + b * y + e
    fun y(x: Double, y: Double) = c * x + d * y + f
    /** Esta después de [o] (primero [o]). */
    fun after(o: Xf) = Xf(a * o.a + b * o.c, a * o.b + b * o.d, c * o.a + d * o.c, c * o.b + d * o.d, a * o.e + b * o.f + e, c * o.e + d * o.f + f)
    val identity get() = a == 1.0 && b == 0.0 && c == 0.0 && d == 1.0 && e == 0.0 && f == 0.0

    companion object {
        val ID = Xf(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        fun move(x: Double, y: Double) = Xf(1.0, 0.0, 0.0, 1.0, x, y)
        fun rot(deg: Double): Xf { val r = Math.toRadians(deg); val c = cos(r); val s = sin(r); return Xf(c, -s, s, c, 0.0, 0.0) }
        fun scale(sx: Double, sy: Double) = Xf(sx, 0.0, 0.0, sy, 0.0, 0.0)

        /**
         * Del sistema del objeto (OCS, por su extrusión [nx], [ny], [nz]) al mundo, quitando la Z: el «algoritmo del eje arbitrario»
         * de la referencia DXF. [z]: la elevación del objeto (cuenta si la extrusión está inclinada).
         */
        fun ocs(nx: Double, ny: Double, nz: Double, z: Double = 0.0): Xf {
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l < 1e-12 || (abs(nx) < 1e-12 && abs(ny) < 1e-12 && nz > 0)) return ID
            val n0 = nx / l; val n1 = ny / l; val n2 = nz / l
            // Ax = (Wy × N) si N está cerca del eje Z del mundo; si no, (Wz × N).
            var ax0: Double; var ax1: Double; var ax2: Double
            if (abs(n0) < 1.0 / 64 && abs(n1) < 1.0 / 64) { ax0 = n2; ax1 = 0.0; ax2 = -n0 } else { ax0 = -n1; ax1 = n0; ax2 = 0.0 }
            val la = sqrt(ax0 * ax0 + ax1 * ax1 + ax2 * ax2); ax0 /= la; ax1 /= la; ax2 /= la
            // Ay = N × Ax
            var ay0 = n1 * ax2 - n2 * ax1; var ay1 = n2 * ax0 - n0 * ax2; val ay2 = n0 * ax1 - n1 * ax0
            val lb = sqrt(ay0 * ay0 + ay1 * ay1 + ay2 * ay2); ay0 /= lb; ay1 /= lb
            return Xf(ax0, ay0, ax1, ay1, z * n0, z * n1)
        }
    }
}

/** Arreglo de números que crece (para no crear un objeto por vértice). */
internal class DArr(cap: Int = 256) {
    var a = DoubleArray(cap); var n = 0
    fun add(v: Double) { if (n == a.size) a = a.copyOf(n + (n shr 1) + 16); a[n++] = v }
    fun clear() { n = 0 }
}

internal class IArr(cap: Int = 64) {
    var a = IntArray(cap); var n = 0
    fun add(v: Int) { if (n == a.size) a = a.copyOf(n + (n shr 1) + 16); a[n++] = v }
    fun clear() { n = 0 }
}

/** Color guardado en un bloque: RGB (≥ 0), por capa o por bloque. */
internal const val BYLAYER = -1
internal const val BYBLOCK = -2

/*
 * Estilo sin resolver (0.24.0), en el mismo Int que [LineStyle]: el tipo de línea es 0 (continua), k (el k-ésimo registrado con
 * [PlanBuilder.linetype], a escala 1), [LT_BYLAYER] o [LT_BYBLOCK]; el grosor, centésimas de mm (0 a 211), [LW_BYLAYER],
 * [LW_BYBLOCK] o [LW_DEFAULT]. Se resuelve al desarmar los bloques, como el color.
 */
internal const val LT_BYLAYER = 0xFFFF
internal const val LT_BYBLOCK = 0xFFFE
internal const val LW_BYLAYER = 255
internal const val LW_BYBLOCK = 254
internal const val LW_DEFAULT = 253
/** Lo que no dice nada: tipo de línea y grosor de la capa. */
internal val RAW_BYLAYER = LineStyle.of(LT_BYLAYER, LW_BYLAYER)

internal class RawText(val x: Double, val y: Double, val h: Double, val rot: Double, val s: String, val layer: Int, val color: Int, val ha: Int, val va: Int)
/**
 * Un INSERT: [xf] lleva el punto de inserción y el giro; la escala va aparte porque el arreglo de filas y columnas no se escala.
 * [style] y [lts] (0.24.0): su estilo sin resolver y su escala de tipo de línea (lo heredan las entidades «por bloque»).
 */
internal class RawInsert(val name: String, val xf: Xf, val cols: Int, val rows: Int, val colSp: Double, val rowSp: Double, val sx: Double, val sy: Double,
    val layer: Int, val color: Int, val style: Int = RAW_BYLAYER, val lts: Double = 1.0)

/** Lo que tiene un bloque (o una entidad suelta antes de dibujarla): en las coordenadas del bloque, con capa y color sin resolver. */
internal class Bag {
    val xy = DArr(); val start = IArr().apply { add(0) }; val layer = IArr(); val color = IArr()
    /** De cada polilínea: su estilo sin resolver y su escala de tipo de línea (0.24.0). */
    val style = IArr(); val lts = DArr()
    val pxy = DArr(); val play = IArr(); val pcol = IArr()
    val texts = ArrayList<RawText>(); val inserts = ArrayList<RawInsert>()
    val vertices get() = xy.n / 2
    fun clear() { xy.clear(); start.clear(); start.add(0); layer.clear(); color.clear(); style.clear(); lts.clear(); pxy.clear(); play.clear(); pcol.clear(); texts.clear(); inserts.clear() }
    val isEmpty get() = layer.n == 0 && play.n == 0 && texts.isEmpty() && inserts.isEmpty()

    /** Agrega la polilínea [pts] (x, y…, [n] puntos) pasada por [xf], sin puntos repetidos seguidos; con menos de 2 puntos no queda. */
    fun poly(pts: DArr, xf: Xf, lay: Int, col: Int, st: Int = RAW_BYLAYER, ltScale: Double = 1.0) {
        val n0 = xy.n
        var lx = Double.NaN; var ly = Double.NaN
        for (k in 0 until pts.n / 2) {
            val px = pts.a[2 * k]; val py = pts.a[2 * k + 1]
            val x = xf.x(px, py); val y = xf.y(px, py)
            if (x == lx && y == ly) continue
            xy.add(x); xy.add(y); lx = x; ly = y
        }
        if ((xy.n - n0) / 2 < 2) { xy.n = n0; return }
        start.add(xy.n / 2); layer.add(lay); color.add(col); style.add(st); lts.add(if (ltScale.isFinite() && ltScale > 0) ltScale else 1.0)
    }

    fun point(x: Double, y: Double, lay: Int, col: Int) { pxy.add(x); pxy.add(y); play.add(lay); pcol.add(col) }
}

/** [path]: de una referencia externa, el archivo que usa (código 1 del DXF; "" si no se sabe, como en el DWG). */
internal class BlockDef(val name: String, val bx: Double, val by: Double, val xref: Boolean, val path: String = "") { val bag = Bag() }

/** El archivo, renglón por renglón, en bytes (sin pasar todo a texto). */
private class Lines(private val inp: InputStream) {
    private val chunk = ByteArray(1 shl 16)
    private var pos = 0
    private var lim = 0
    var line = ByteArray(256); var len = 0
    var total = 0L
    /** Bytes ya entregados como renglones. */
    val consumed get() = total - (lim - pos)
    /** El primer bloque leído (para reconocer DWG y DXF binario). */
    var head: ByteArray? = null

    fun next(): Boolean {
        len = 0
        var any = false
        while (true) {
            if (pos >= lim) {
                val r = inp.read(chunk)
                if (r <= 0) { lim = 0; pos = 0; break }
                if (head == null) head = chunk.copyOf(minOf(r, 64))
                lim = r; pos = 0; total += r
            }
            any = true
            var i = pos
            while (i < lim && chunk[i] != NL) i++
            val n = i - pos
            // Un renglón larguísimo (archivo dañado) no se guarda entero.
            val keep = minOf(n, MAX_LINE - len).coerceAtLeast(0)
            if (len + keep > line.size) line = line.copyOf(maxOf(line.size * 2, len + keep))
            System.arraycopy(chunk, pos, line, len, keep); len += keep
            if (i < lim) { pos = i + 1; break }
            pos = lim
        }
        if (!any) return false
        if (len > 0 && line[len - 1] == CR) len--
        return true
    }

    companion object {
        const val NL = '\n'.code.toByte()
        const val CR = '\r'.code.toByte()
        const val MAX_LINE = 1 shl 16
    }
}

private class Parser(input: InputStream, lim: DxfLimits, val progress: ((Long) -> Unit)?, cancelled: () -> Boolean) : PlanBuilder(lim, cancelled) {
    private val lines = Lines(input)

    // ---------- la entidad que se está leyendo: pares código/valor ----------
    private var type: String? = null
    private var storing = false
    private var codes = IntArray(64)
    private var nums = DoubleArray(64)
    private var strs = arrayOfNulls<String>(64)
    private var n = 0
    private var overflow = false
    private var sectionName: String? = null

    // ---------- estado del archivo ----------
    private var section: String? = null
    private var charsetName = "auto"
    private var cs: Charset? = null // nulo = adivinar en cada texto
    private val cp1252: Charset = Charset.forName("windows-1252")
    private val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    private var version = ""
    private var codepage = ""
    private var insUnits = 0
    private var extMin: P? = null
    private var extMax: P? = null

    // ---------- bloque que se está leyendo y ubicación ----------
    private var block: BlockDef? = null
    private var geo: DxfGeo? = null

    private var sawEof = false
    private var stopped = false
    private var sawSection = false
    private var pairs = 0L
    private var nextProgress = 1L shl 20

    // POLYLINE con sus VERTEX hasta SEQEND.
    private class PendingPoly(val skip: Boolean, val flags: Int, val layer: Int, val color: Int, val ocs: Xf, val bag: Bag?, val top: Boolean) {
        val v = DArr(); val bulge = DArr(); var meshFaces = false
    }
    private var poly: PendingPoly? = null

    fun run(): DxfDrawing {
        if (!lines.next()) throw DxfError(DxfReader.EMPTY)
        checkSignature()
        var first = true
        var code = 0
        var haveCode = true
        while (true) {
            if (!haveCode) { if (!lines.next()) break }
            haveCode = false
            code = parseCode()
            if (first) {
                if (code == BAD_CODE) throw DxfError(DxfReader.NOT_DXF)
                first = false
            }
            if (!lines.next()) break
            if (lines.consumed > lim.maxBytes) {
                setLimit("El archivo pasa de ${fmt((lim.maxBytes / (1024 * 1024)).toInt())} MB: se leyó solo la primera parte.")
                leftOut++
                stopped = true
                break
            }
            if ((++pairs and 4095L) == 0L) {
                if (cancelled()) throw CancellationException("Lectura cancelada")
                if (lines.consumed >= nextProgress) { progress?.invoke(lines.consumed); nextProgress = lines.consumed + (1L shl 20) }
            }
            if (code == BAD_CODE) { damaged++; continue }
            if (code == 0) {
                val t = text(trim = true).uppercase()
                finishRecord()
                if (t == "EOF") { sawEof = true; break }
                startRecord(t)
            } else if (storing) addPair(code)
        }
        // Lo que quedó a medias: si se paró por el tamaño se deja; si el archivo se acabó, se intenta.
        if (!sawEof && !stopped) finishRecord()
        if (!stopped) poly?.let { finishPoly(it) }
        if (!sawSection) throw DxfError(DxfReader.NOT_DXF)
        val truncated = !sawEof && !stopped && section != null
        if (truncated) warnings += "El archivo está cortado o incompleto: se muestra lo que se alcanzó a leer."
        return build(version, charsetName, insUnits, extMin, extMax, truncated, geo)
    }

    private fun checkSignature() {
        val h = lines.head ?: return
        val s = String(h, Charsets.ISO_8859_1)
        if (s.startsWith("AutoCAD Binary DXF")) throw DxfError(DxfReader.BINARY_HELP)
        if (s.startsWith("AC1") || s.startsWith("AC2")) throw DxfError(DwgReader.OLD)
        // Marca de UTF-8 al comienzo: se quita.
        if (lines.len >= 3 && lines.line[0] == 0xEF.toByte() && lines.line[1] == 0xBB.toByte() && lines.line[2] == 0xBF.toByte()) {
            System.arraycopy(lines.line, 3, lines.line, 0, lines.len - 3); lines.len -= 3
        }
    }

    // ---------- pares ----------
    private fun parseCode(): Int {
        val b = lines.line; var i = 0; var e = lines.len
        while (i < e && (b[i] == SP || b[i] == TAB)) i++
        while (e > i && (b[e - 1] == SP || b[e - 1] == TAB)) e--
        if (i >= e || e - i > 6) return BAD_CODE
        var neg = false
        if (b[i] == MINUS) { neg = true; i++ }
        if (i >= e) return BAD_CODE
        var v = 0
        while (i < e) { val c = b[i] - ZERO; if (c < 0 || c > 9) return BAD_CODE; v = v * 10 + c; i++ }
        return if (neg) -v else v
    }

    /** El valor del renglón como texto, con la codificación del archivo. */
    private fun text(trim: Boolean): String {
        val b = lines.line; var i = 0; var e = lines.len
        if (trim) {
            while (i < e && (b[i] == SP || b[i] == TAB)) i++
            while (e > i && (b[e - 1] == SP || b[e - 1] == TAB)) e--
        }
        var ascii = true
        for (k in i until e) if (b[k] < 0) { ascii = false; break }
        var s = if (ascii) String(b, i, e - i, Charsets.ISO_8859_1) else decode(b, i, e - i)
        if (s.contains("\\U+") || s.contains("\\u+")) s = TextCodes.unicode(s)
        return s
    }

    /** Texto con letras no ASCII: UTF-8 si es UTF-8 válido (aunque el archivo diga ANSI: hay programas que se equivocan); si no, la del archivo. */
    private fun decode(b: ByteArray, off: Int, len: Int): String {
        val u = try { utf8.reset(); utf8.decode(ByteBuffer.wrap(b, off, len)).toString() } catch (e: CharacterCodingException) { null }
        return u ?: String(b, off, len, cs?.takeIf { it != Charsets.UTF_8 } ?: cp1252)
    }

    private fun number(): Double {
        val b = lines.line; var i = 0; var e = lines.len
        while (i < e && (b[i] == SP || b[i] == TAB)) i++
        while (e > i && (b[e - 1] == SP || b[e - 1] == TAB)) e--
        val i0 = i
        if (i >= e) return Double.NaN
        var neg = false
        if (b[i] == MINUS) { neg = true; i++ } else if (b[i] == PLUS) i++
        var mant = 0L; var digits = 0; var exp = 0; var any = false
        while (i < e) {
            val c = b[i] - ZERO; if (c < 0 || c > 9) break
            any = true
            if (digits < 18) { if (mant != 0L || c != 0) { mant = mant * 10 + c; digits++ } } else exp++
            i++
        }
        if (i < e && b[i] == DOT) {
            i++
            while (i < e) {
                val c = b[i] - ZERO; if (c < 0 || c > 9) break
                any = true
                if (digits < 18) { if (mant != 0L || c != 0) { mant = mant * 10 + c; digits++ }; exp-- }
                i++
            }
        }
        if (!any) return slow(i0, e)
        if (i < e && (b[i] == 'e'.code.toByte() || b[i] == 'E'.code.toByte())) {
            i++
            var eneg = false
            if (i < e && b[i] == MINUS) { eneg = true; i++ } else if (i < e && b[i] == PLUS) i++
            var ev = 0; var ed = false
            while (i < e) { val c = b[i] - ZERO; if (c < 0 || c > 9) break; ev = minOf(ev * 10 + c, 9999); ed = true; i++ }
            if (!ed) return slow(i0, e)
            exp += if (eneg) -ev else ev
        }
        if (i != e || mant >= (1L shl 53)) return slow(i0, e)
        var v = mant.toDouble()
        v = when {
            mant == 0L -> 0.0
            exp == 0 -> v
            exp in 1..22 -> v * POW10[exp]
            exp in -22..-1 -> v / POW10[-exp]
            else -> return slow(i0, e)
        }
        return if (neg) -v else v
    }

    private fun slow(i: Int, e: Int): Double = String(lines.line, i, e - i, Charsets.ISO_8859_1).toDoubleOrNull() ?: Double.NaN

    private fun addPair(code: Int) {
        if (type == "SECTION") {
            if (code == 2 && sectionName == null) sectionName = text(trim = true).uppercase()
            if (sectionName != "HEADER") return
        }
        if (n >= MAX_PAIRS) { if (!overflow) { damaged++; overflow = true }; return }
        if (n == codes.size) {
            val m = minOf(n * 2, MAX_PAIRS)
            codes = codes.copyOf(m); nums = nums.copyOf(m); strs = strs.copyOf(m)
        }
        codes[n] = code
        if (isNumber(code)) { nums[n] = number(); strs[n] = null }
        else { strs[n] = text(trim = code != 1 && code != 3 && code != 301 && code != 303); nums[n] = Double.NaN }
        n++
    }

    private fun isNumber(c: Int) = c in 10..99 || c in 110..149 || c in 160..179 || c in 210..239 || c in 270..299 || c in 370..389 ||
        c in 400..409 || c in 420..429 || c in 440..469 || c in 1010..1071

    // ---------- leer los pares guardados ----------
    private fun idx(code: Int): Int { for (i in 0 until n) if (codes[i] == code) return i; return -1 }
    private fun has(code: Int) = idx(code) >= 0
    private fun num(code: Int): Double { val i = idx(code); if (i < 0) throw Bad(); val v = nums[i]; if (!v.isFinite()) throw Bad(); return v }
    private fun num(code: Int, def: Double): Double { val i = idx(code); if (i < 0) return def; val v = nums[i]; if (!v.isFinite()) throw Bad(); return v }
    private fun int(code: Int, def: Int): Int { val i = idx(code); if (i < 0) return def; val v = nums[i]; return if (v.isFinite()) v.toInt() else def }
    private fun str(code: Int, def: String = ""): String { val i = idx(code); return if (i < 0) def else strs[i] ?: def }

    // ---------- registros ----------
    private fun startRecord(t: String) {
        type = t; n = 0; overflow = false; sectionName = null
        storing = when (section) {
            null -> t == "SECTION"
            "TABLES" -> t == "LAYER"
            "BLOCKS" -> t == "BLOCK" || t == "ENDBLK" || t in HANDLED || t in SEQ
            "ENTITIES" -> t in HANDLED || t in SEQ
            "OBJECTS" -> t == "GEODATA"
            else -> false
        }
        if (t == "SECTION") { storing = true; sawSection = true }
        if (t == "ENDSEC") storing = true
    }

    private fun finishRecord() {
        val t = type ?: return
        type = null
        when {
            t == "SECTION" -> {
                section = sectionName
                if (section == "HEADER") header()
            }
            t == "ENDSEC" -> {
                poly?.let { finishPoly(it) }
                if (section == "BLOCKS") block = null
                section = null
            }
            section == "TABLES" -> if (t == "LAYER") tableLayer()
            section == "BLOCKS" -> when (t) {
                "BLOCK" -> startBlock()
                "ENDBLK" -> { poly?.let { finishPoly(it) }; block = null }
                else -> entity(t, top = false)
            }
            section == "ENTITIES" -> entity(t, top = true)
            section == "OBJECTS" -> if (t == "GEODATA") geodata()
        }
        n = 0
    }

    private fun header() {
        var v = ""
        for (i in 0 until n) {
            val c = codes[i]
            if (c == 9) { v = strs[i] ?: ""; continue }
            when (v) {
                "\$ACADVER" -> if (c == 1) version = strs[i] ?: ""
                "\$DWGCODEPAGE" -> if (c == 3) codepage = strs[i] ?: ""
                "\$INSUNITS" -> if (c == 70 && nums[i].isFinite()) insUnits = nums[i].toInt()
                "\$EXTMIN" -> if (c == 10) extMin = P(nums[i], extMin?.y ?: 0.0) else if (c == 20) extMin = P(extMin?.x ?: 0.0, nums[i])
                "\$EXTMAX" -> if (c == 10) extMax = P(nums[i], extMax?.y ?: 0.0) else if (c == 20) extMax = P(extMax?.x ?: 0.0, nums[i])
            }
        }
        if (extMin?.let { !it.x.isFinite() || !it.y.isFinite() || abs(it.x) > 1e19 } == true) extMin = null
        if (extMax?.let { !it.x.isFinite() || !it.y.isFinite() || abs(it.x) > 1e19 } == true) extMax = null
        // 2007 (AC1021) en adelante: siempre UTF-8. Antes: la página de códigos del encabezado.
        val ver = version.removePrefix("AC").toIntOrNull() ?: 0
        if (ver >= 1021) { cs = Charsets.UTF_8; charsetName = "UTF-8" }
        else if (codepage.isNotBlank()) {
            val name = codepage.uppercase().removePrefix("ANSI_").removePrefix("DOS")
            cs = listOf("windows-$name", "cp$name", "x-windows-$name").firstNotNullOfOrNull { runCatching { Charset.forName(it) }.getOrNull() } ?: cp1252
            charsetName = cs!!.name()
        } else if (version.isNotBlank()) { cs = cp1252; charsetName = cp1252.name() }
        setUnits(insUnits)
    }

    private fun tableLayer() {
        val name = str(2).ifBlank { return }
        val i = layer(name)
        val c = int(62, 7)
        val l = layers[i]
        l.off = c < 0
        l.rgb = if (has(420)) int(420, 0) and 0xFFFFFF else Aci.rgb(abs(c))
        l.frozen = int(70, 0) and 1 != 0
    }

    /** Color de la entidad: RGB propio, por capa o por bloque. */
    private fun color(): Int {
        if (has(420)) return int(420, 0) and 0xFFFFFF
        return when (val c = int(62, 256)) { 0 -> BYBLOCK; 256 -> BYLAYER; else -> Aci.rgb(abs(c)) }
    }

    private fun entLayer() = layer(str(8, "0"))
    private fun extrusion(z: Double = 0.0) = Xf.ocs(num(210, 0.0), num(220, 0.0), num(230, 1.0), z)

    private fun startBlock() {
        val name = str(2).ifBlank { str(3) }
        val flags = int(70, 0)
        val xref = flags and (4 or 8) != 0
        val b = BlockDef(name, num(10, 0.0), num(20, 0.0), xref, if (xref) str(1).take(260) else "")
        blocks[name.uppercase()] = b
        block = b
    }

    // ---------- entidades ----------
    private fun entity(t: String, top: Boolean) {
        if (t == "VERTEX") { poly?.let { vertex(it) }; return }
        if (t == "SEQEND") { poly?.let { finishPoly(it) }; return }
        poly?.let { finishPoly(it) }
        if (t !in HANDLED) { if (t !in QUIET) skipped[t] = (skipped[t] ?: 0) + 1; return }
        if (top) {
            if (int(67, 0) == 1) { paper++; if (t == "POLYLINE") poly = PendingPoly(true, 0, 0, 0, Xf.ID, null, true); return }
            if (full) { leftOut++; if (t == "POLYLINE") poly = PendingPoly(true, 0, 0, 0, Xf.ID, null, true); return }
            counts[t] = (counts[t] ?: 0) + 1
        }
        val bag = if (top) scratch else block?.bag
        if (bag == null || int(60, 0) == 1) { if (t == "POLYLINE") poly = PendingPoly(true, 0, 0, 0, Xf.ID, null, top); return }
        try {
            when (t) {
                "LINE" -> { tmp.clear(); tmp.add(num(10)); tmp.add(num(20)); tmp.add(num(11)); tmp.add(num(21)); addPoly(bag, Xf.ID) }
                "POINT" -> addPoint(bag, num(10), num(20))
                "CIRCLE" -> { tmp.clear(); arc(num(10), num(20), num(40), 0.0, 2 * PI); addPoly(bag, extrusion(num(30, 0.0))) }
                "ARC" -> {
                    val a0 = Math.toRadians(num(50) % 360.0)
                    tmp.clear(); arc(num(10), num(20), num(40), a0, sweep(a0, Math.toRadians(num(51) % 360.0))); addPoly(bag, extrusion(num(30, 0.0)))
                }
                "ELLIPSE" -> ellipse(bag)
                "LWPOLYLINE" -> lwpolyline(bag)
                "POLYLINE" -> poly = PendingPoly(false, int(70, 0), entLayer(), color(), if (int(70, 0) and 8 != 0) Xf.ID else extrusion(num(30, 0.0)), bag, top)
                "SPLINE" -> spline(bag)
                "TEXT", "ATTRIB" -> textEnt(bag, t == "ATTRIB")
                "MTEXT" -> mtext(bag)
                "INSERT" -> insert(bag)
                "DIMENSION" -> str(2).takeIf { it.isNotBlank() && blockRoom(bag, 1) }?.let { bag.inserts += RawInsert(it, Xf.ID, 1, 1, 0.0, 0.0, 1.0, 1.0, entLayer(), color()) }
                "SOLID", "TRACE" -> {
                    tmp.clear()
                    val x3 = num(13, num(12)); val y3 = num(23, num(22))
                    for ((x, y) in listOf(num(10) to num(20), num(11) to num(21), x3 to y3, num(12) to num(22), num(10) to num(20))) { tmp.add(x); tmp.add(y) }
                    addPoly(bag, extrusion(num(30, 0.0)))
                }
                "3DFACE" -> {
                    tmp.clear()
                    for ((x, y) in listOf(num(10) to num(20), num(11) to num(21), num(12) to num(22), num(13, num(12)) to num(23, num(22)), num(10) to num(20))) { tmp.add(x); tmp.add(y) }
                    addPoly(bag, Xf.ID)
                }
                "LEADER" -> { tmp.clear(); for (i in 0 until n) if (codes[i] == 10) { tmp.add(fin(nums[i])); tmp.add(fin(nums[nextOf(i, 20)])) }; addPoly(bag, Xf.ID) }
                "HATCH" -> hatch(bag)
            }
        } catch (e: Bad) { damaged++ }
        catch (e: CancellationException) { throw e }
        catch (e: RuntimeException) { damaged++ } // datos que no cuadran (índices, conteos): se salta la entidad
        if (top && t != "POLYLINE") flush()
    }

    private fun nextOf(i: Int, code: Int): Int { for (k in i + 1 until n) { if (codes[k] == code) return k; if (codes[k] == codes[i]) break }; throw Bad() }

    private fun addPoly(bag: Bag, xf: Xf) = addPoly(bag, xf, entLayer(), color())

    private fun addPoint(bag: Bag, x: Double, y: Double) { if (blockRoom(bag, 1)) bag.point(x, y, entLayer(), color()) }

    private fun lwpolyline(bag: Bag) {
        val xs = DArr(); val bs = DArr()
        var i = 0
        while (i < n) {
            if (codes[i] == 10) {
                val x = fin(nums[i]); val y = fin(nums[nextOf(i, 20)])
                xs.add(x); xs.add(y); bs.add(0.0)
            } else if (codes[i] == 42 && bs.n > 0) bs.a[bs.n - 1] = if (nums[i].isFinite()) nums[i] else 0.0
            i++
        }
        polyFrom(bag, xs, bs, int(70, 0) and 1 != 0, extrusion(num(38, 0.0)), entLayer(), color())
    }

    private fun vertex(p: PendingPoly) {
        if (p.skip) return
        val f = int(70, 0)
        if (f and 16 != 0) return // punto de control de una polilínea ajustada a spline: no se dibuja
        if (f and 128 != 0 && f and 64 == 0) { p.meshFaces = true; return } // cara de una malla
        try { p.v.add(num(10)); p.v.add(num(20)); p.bulge.add(num(42, 0.0)) } catch (e: Bad) { damaged++ }
    }

    private fun finishPoly(p: PendingPoly) {
        poly = null
        if (p.skip || p.bag == null) return
        if (p.flags and (16 or 64) != 0) { skipped["MALLA"] = (skipped["MALLA"] ?: 0) + 1; return }
        polyFrom(p.bag, p.v, p.bulge, p.flags and 1 != 0, p.ocs, p.layer, p.color)
        if (p.top) flush()
    }

    private fun ellipse(bag: Bag) {
        ellipse(num(10), num(20), num(11), num(21), num(31, 0.0), num(40, 1.0), num(41, 0.0), num(42, 2 * PI), num(210, 0.0), num(220, 0.0), num(230, 1.0))
        addPoly(bag, Xf.ID)
    }

    private fun spline(bag: Bag) {
        val knots = DArr(); val w = DArr(); val ctl = DArr(); val fit = DArr()
        for (i in 0 until n) when (codes[i]) {
            40 -> knots.add(fin(nums[i]))
            41 -> w.add(fin(nums[i]))
            10 -> { ctl.add(fin(nums[i])); ctl.add(fin(nums[nextOf(i, 20)])) }
            11 -> { fit.add(fin(nums[i])); fit.add(fin(nums[nextOf(i, 21)])) }
        }
        spline(int(71, 3), knots, ctl, w, fit, int(70, 0) and 1 != 0)
        addPoly(bag, Xf.ID)
    }

    private fun textEnt(bag: Bag, attrib: Boolean) {
        if (attrib && int(70, 0) and 1 != 0) return
        val raw = str(1)
        val s = TextCodes.plain(raw).take(2000)
        if (s.isBlank()) return
        val h72 = int(72, 0)
        val v = if (attrib) int(74, 0) else int(73, 0)
        val use11 = (h72 != 0 || v != 0) && h72 != 3 && h72 != 5 && has(11)
        val x = if (use11) num(11) else num(10)
        val y = if (use11) num(21) else num(20)
        val ha = when (h72) { 1, 4 -> 1; 2 -> 2; else -> 0 }
        val va = if (h72 == 4) 2 else v.coerceIn(0, 3)
        val o = extrusion(num(30, 0.0))
        text(bag, o, x, y, num(40, 1.0).takeIf { it > 0 } ?: 1.0, num(50, 0.0), s, ha, va)
    }

    private fun mtext(bag: Bag) {
        val sb = StringBuilder()
        for (i in 0 until n) if (codes[i] == 3) sb.append(strs[i] ?: "")
        sb.append(str(1))
        val s = TextCodes.mtext(sb.toString()).take(2000)
        if (s.isBlank()) return
        val a = int(71, 1).coerceIn(1, 9)
        val rot = if (has(11)) Math.toDegrees(atan2(num(21), num(11))) else Math.toDegrees(num(50, 0.0))
        // La posición y la dirección (11) ya van en el mundo; el giro de 50 va en el sistema del objeto.
        val o = if (has(11)) Xf.ID else extrusion().let { Xf(it.a, it.b, it.c, it.d, 0.0, 0.0) }
        val x = num(10); val y = num(20)
        if (o.identity) text(bag, Xf.ID, x, y, num(40, 1.0).takeIf { it > 0 } ?: 1.0, rot, s, (a - 1) % 3, 3 - (a - 1) / 3)
        else {
            val r = Math.toRadians(rot)
            val dx = o.x(cos(r), sin(r)); val dy = o.y(cos(r), sin(r))
            text(bag, Xf.ID, x, y, num(40, 1.0).takeIf { it > 0 } ?: 1.0, Math.toDegrees(atan2(dy, dx)), s, (a - 1) % 3, 3 - (a - 1) / 3)
        }
    }

    /** Un texto en [bag], con su punto y su giro pasados por [o]. */
    private fun text(bag: Bag, o: Xf, x: Double, y: Double, h: Double, rot: Double, s: String, ha: Int, va: Int) =
        text(bag, o, x, y, h, rot, s, ha, va, entLayer(), color())

    private fun insert(bag: Bag) {
        val name = str(2).ifBlank { throw Bad() }
        val sx = num(41, 1.0).takeIf { it != 0.0 } ?: 1.0
        val sy = num(42, 1.0).takeIf { it != 0.0 } ?: 1.0
        val xf = extrusion().after(Xf.move(num(10, 0.0), num(20, 0.0))).after(Xf.rot(num(50, 0.0)))
        if (!blockRoom(bag, 1)) return
        bag.inserts += RawInsert(name, xf, int(70, 1).coerceIn(1, 10_000), int(71, 1).coerceIn(1, 10_000), num(44, 0.0), num(45, 0.0), sx, sy,
            entLayer(), color())
    }

    private fun hatch(bag: Bag) {
        var i = idx(91)
        if (i < 0) return
        val paths = nums[i].toInt()
        i++
        val o = extrusion(num(30, 0.0))
        val lay = entLayer(); val col = color()
        fun need(code: Int): Double { if (i >= n || codes[i] != code) throw Bad(); return fin(nums[i++]) }
        fun skipTo(vararg c: Int) { while (i < n && codes[i] !in c) i++ }
        for (pth in 0 until paths) {
            skipTo(92)
            if (i >= n) break
            val flags = nums[i++].toInt()
            tmp.clear()
            if (flags and 2 != 0) {
                val hasB = if (i < n && codes[i] == 72) nums[i++].toInt() != 0 else false
                val closed = if (i < n && codes[i] == 73) nums[i++].toInt() != 0 else true
                val cnt = need(93).toInt()
                val xs = DArr(); val bs = DArr()
                for (k in 0 until cnt) {
                    xs.add(need(10)); xs.add(need(20))
                    bs.add(if (hasB && i < n && codes[i] == 42) fin(nums[i++]) else 0.0)
                }
                polyFrom(bag, xs, bs, closed, o, lay, col)
            } else {
                val edges = need(93).toInt()
                for (k in 0 until edges) {
                    val et = need(72).toInt()
                    when (et) {
                        1 -> { val x1 = need(10); val y1 = need(20); val x2 = need(11); val y2 = need(21); edgePt(x1, y1); tmp.add(x2); tmp.add(y2) }
                        2 -> {
                            val cx = need(10); val cy = need(20); val r = need(40); val a0 = Math.toRadians(need(50) % 360.0); val a1 = Math.toRadians(need(51) % 360.0)
                            val ccw = if (i < n && codes[i] == 73) nums[i++].toInt() != 0 else true
                            val sw = sweep(a0, a1)
                            if (ccw) arcInto(cx, cy, r, a0, sw) else arcInto(cx, cy, r, -a0, -sw)
                        }
                        3 -> {
                            val cx = need(10); val cy = need(20); val mx = need(11); val my = need(21); val ra = need(40)
                            val a0 = Math.toRadians(need(50) % 360.0); val a1 = Math.toRadians(need(51) % 360.0)
                            val ccw = if (i < n && codes[i] == 73) nums[i++].toInt() != 0 else true
                            val sw = sweep(a0, a1)
                            val t0 = if (ccw) a0 else -a0
                            val s = if (ccw) sw else -sw
                            val m = segments(hypot(mx, my), abs(s))
                            for (q in 0..m) { val t = t0 + s * q / m; val px = cx + cos(t) * mx - sin(t) * my * ra; val py = cy + cos(t) * my + sin(t) * mx * ra; if (q == 0) edgePt(px, py) else { tmp.add(px); tmp.add(py) } }
                        }
                        4 -> {
                            // Spline del borde: se usan sus puntos de control (o de ajuste).
                            need(94); if (i < n && codes[i] == 73) i++; if (i < n && codes[i] == 74) i++
                            val nk = need(95).toInt(); val ncp = need(96).toInt()
                            repeat(nk) { need(40) }
                            for (q in 0 until ncp) { val x = need(10); val y = need(20); if (q == 0) edgePt(x, y) else { tmp.add(x); tmp.add(y) }; if (i < n && codes[i] == 42) i++ }
                            if (i < n && codes[i] == 97) { val nf = nums[i++].toInt(); repeat(nf) { need(11); need(21) } }
                            if (i < n && codes[i] == 12) { i += 2 }
                            if (i < n && codes[i] == 13) { i += 2 }
                        }
                        else -> throw Bad()
                    }
                }
                addPoly(bag, o, lay, col)
            }
            // Objetos de origen del contorno (97 y sus 330).
            // Solo los 330 que de verdad siguen: un 97 dañado (miles de millones) no puede dar vueltas en falso (auditoría 2026-12-14, hallazgo 5).
            if (i < n && codes[i] == 97) { var left = nums[i++].toLong(); while (left-- > 0 && i < n && codes[i] == 330) i++ }
        }
    }

    private fun geodata() {
        val xml = StringBuilder()
        for (i in 0 until n) if (codes[i] == 303 || codes[i] == 301) xml.append(strs[i] ?: "")
        try {
            geo = DxfGeo(int(70, 1), P(num(10, 0.0), num(20, 0.0)), P(num(11, 0.0), num(21, 0.0)), num(40, 1.0), int(91, 0),
                P(num(12, 0.0), num(22, 1.0)), xml.toString())
        } catch (e: Bad) { damaged++ }
    }

    companion object {
        const val BAD_CODE = Int.MIN_VALUE
        const val MAX_PAIRS = 1_000_000
        const val SP = ' '.code.toByte()
        const val TAB = '\t'.code.toByte()
        const val MINUS = '-'.code.toByte()
        const val PLUS = '+'.code.toByte()
        const val DOT = '.'.code.toByte()
        const val ZERO = '0'.code.toByte().toInt()
        val POW10 = DoubleArray(23) { 10.0.pow(it) }
        val HANDLED = setOf("LINE", "POINT", "CIRCLE", "ARC", "ELLIPSE", "LWPOLYLINE", "POLYLINE", "SPLINE", "TEXT", "MTEXT", "ATTRIB",
            "INSERT", "DIMENSION", "SOLID", "TRACE", "3DFACE", "LEADER", "HATCH")
        val SEQ = setOf("VERTEX", "SEQEND")
        /** Lo que no se dibuja y tampoco se avisa: definiciones de atributos y ventanas de las presentaciones. */
        val QUIET = setOf("ATTDEF", "VIEWPORT", "BLOCK", "ENDBLK")
    }
}

/** Códigos de los textos de AutoCAD a texto plano. */
object TextCodes {
    private val UNI = Regex("\\\\[Uu]\\+([0-9A-Fa-f]{4})")

    /** «\U+00F1» → «ñ». */
    fun unicode(s: String): String = UNI.replace(s) { m -> m.groupValues[1].toInt(16).toChar().toString() }

    /** TEXT: «%%d» °, «%%p» ±, «%%c» Ø, «%%%» %, «%%nnn» el carácter nnn; «%%u» y «%%o» (subrayado) se quitan. */
    fun plain(s: String): String {
        if (!s.contains("%%")) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '%' && i + 2 < s.length && s[i + 1] == '%') {
                val c = s[i + 2]
                when (c.lowercaseChar()) {
                    'd' -> { sb.append('°'); i += 3; continue }
                    'p' -> { sb.append('±'); i += 3; continue }
                    'c' -> { sb.append('Ø'); i += 3; continue }
                    '%' -> { sb.append('%'); i += 3; continue }
                    'u', 'o', 'k' -> { i += 3; continue }
                }
                if (c.isDigit()) {
                    var j = i + 2
                    while (j < s.length && j < i + 5 && s[j].isDigit()) j++
                    sb.append(s.substring(i + 2, j).toInt().coerceIn(1, 0xFFFF).toChar()); i = j; continue
                }
            }
            sb.append(s[i]); i++
        }
        return sb.toString()
    }

    /** MTEXT: sin formatos (letra, alto, color, ancho…); «\P» salto de línea; fracciones «\S1/2;» como «1/2». */
    fun mtext(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' && i + 1 < s.length -> {
                    val d = s[i + 1]
                    when (d) {
                        'P', 'N' -> { sb.append('\n'); i += 2 }
                        '~' -> { sb.append(' '); i += 2 }
                        '\\', '{', '}' -> { sb.append(d); i += 2 }
                        'S' -> {
                            val e = s.indexOf(';', i + 2).let { if (it < 0) s.length else it }
                            sb.append(s.substring(i + 2, e).replace('^', '/').replace('#', '/')); i = e + 1
                        }
                        'L', 'l', 'O', 'o', 'K', 'k', 'X' -> i += 2
                        'U' -> if (i + 6 < s.length + 0 && s.getOrNull(i + 2) == '+') {
                            val hex = s.substring(i + 3, minOf(i + 7, s.length))
                            val v = hex.toIntOrNull(16)
                            if (v != null && hex.length == 4) { sb.append(v.toChar()); i += 7 } else { sb.append(d); i += 2 }
                        } else { sb.append(d); i += 2 }
                        'f', 'F', 'H', 'h', 'C', 'c', 'T', 'Q', 'W', 'A', 'p', 'M' -> {
                            val e = s.indexOf(';', i + 2)
                            i = if (e < 0) s.length else e + 1
                        }
                        else -> { sb.append(d); i += 2 }
                    }
                }
                c == '{' || c == '}' -> i++
                else -> { sb.append(c); i++ }
            }
        }
        return plain(sb.toString()).trim()
    }
}
