package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.dwgin.DwgReader
import co.buildlog.app.sketch.dwgin.LongMap
import co.buildlog.app.sketch.landxml.LandDrawing
import co.buildlog.app.sketch.landxml.LandEdit
import co.buildlog.app.sketch.landxml.LandEdits
import co.buildlog.app.sketch.landxml.LandPart
import co.buildlog.app.sketch.landxml.LandXmlReader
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
    private val GRAYS = intArrayOf(51, 80, 105, 130, 190, 254)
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

    /**
     * Un color verdadero: el blanco queda un punto más oscuro (0.27.0) para distinguirlo del 7, que se imprime negro. Un relleno blanco (el
     * fondo de las celdas de una tabla) salía casi negro.
     */
    fun own(rgb: Int) = if (rgb == 0xFFFFFF) 0xFEFEFE else rgb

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

    /**
     * El color de un relleno o de un patrón de sombreado (0.24.0, revisión final) sobre el fondo claro ([dark] falso) o el negro: los
     * claros siguen claros y los oscuros oscuros, como en el plano impreso (con [onMap] un relleno gris claro salía casi negro). Solo
     * el blanco sobre el fondo claro (el 7 de AutoCAD) o el negro sobre el negro toman el color de las líneas, para que se vean.
     */
    fun fill(rgb: Int, dark: Boolean): Int {
        val c = rgb and 0xFFFFFF
        return if (dark) { if (c == 0) onDark(c) else c } else { if (c == 0xFFFFFF) onMap(c) else c }
    }
}

/**
 * Lector de DXF de texto (R12 a 2018) hecho en casa, sin bibliotecas: lee el archivo una sola vez, por partes (nunca lo tiene
 * entero en memoria), y entrega solo el espacio modelo ya desarmado en polilíneas, puntos y textos ([DxfDrawing]).
 *
 * Entidades: LINE, LWPOLYLINE, POLYLINE (2D con arcos por «bulge», 3D), ARC, CIRCLE, ELLIPSE, SPLINE (la curva por sus nudos; si no
 * los trae, por los puntos de ajuste o de control), POINT, TEXT, MTEXT (texto plano), ATTRIB, INSERT (bloques desarmados con
 * escala, giro, arreglo de filas y columnas y bloques dentro de bloques hasta [DxfLimits.maxDepth] niveles), DIMENSION (su
 * bloque), SOLID, TRACE, 3DFACE, HATCH y LEADER. Desde la 0.24.0: tipos de línea y grosores (por capa, por bloque y de la
 * entidad, con sus escalas), SOLID y TRACE rellenos, HATCH sólido o con su patrón, WIPEOUT (tapa de fondo), MULTILEADER, MLINE,
 * XLINE y RAY, mallas (POLYLINE de caras y de M × N, MESH: sus aristas) y, de lo que la app no dibuja por su cuenta, la foto
 * guardada (proxy graphics: 92 o 160 y sus 310). Lo demás se cuenta en [DxfInfo.skipped].
 *
 * Textos: ANSI_xxxx o UTF-8 según $ACADVER (2007 en adelante siempre UTF-8) y $DWGCODEPAGE; «\U+XXXX» de los 2000–2004. Lo
 * dañado se salta y se cuenta; un archivo cortado entrega lo que alcanzó a leer. Un DWG (de R13 en adelante) lo lee
 * [DwgReader]; un DWG anterior a R13 y un DXF binario dan [DxfError] con lo que hay que hacer en el PC.
 */
object DxfReader {
    /**
     * Lee [input] (no lo cierra): un DXF de texto o, si empieza como un DWG, con [DwgReader]; un LandXML, un `.zip` o cualquier XML
     * (0.25.0), con [LandXmlReader] (el dibujo lo arma [LandDrawing] y los datos van en [DxfDrawing.land]). [progress]: bytes leídos
     * (cada ~1 MB); [edits]: los cambios al diseño hechos en la app (0.29.0); [cancelled]: se consulta seguido y, si da verdadero, la lectura se corta con [CancellationException].
     */
    fun read(input: InputStream, limits: DxfLimits = DxfLimits(), progress: ((Long) -> Unit)? = null, edits: List<LandEdit> = emptyList(), cancelled: () -> Boolean = { false }): DxfDrawing {
        val inp = if (input.markSupported()) input else BufferedInputStream(input, 1 shl 16)
        inp.mark(LandXmlReader.HEAD + 16)
        val head = ByteArray(LandXmlReader.HEAD)
        var n = 0
        while (n < head.size) { val r = inp.read(head, n, head.size - n); if (r < 0) break; n += r }
        inp.reset()
        if (DwgReader.isDwg(head, n)) return DwgReader.read(inp, (input as? FileInputStream)?.channel, limits, progress, cancelled)
        if (LandXmlReader.isLandFile(head, n)) {
            // «Cancelar» también mientras se arma el dibujo (curvas de nivel y colores de una superficie grande: segundos en un
            // teléfono; revisión final de la 0.25.0), y una última vez al terminar.
            val d = LandDrawing.build(LandEdits.apply(LandXmlReader.read(inp, limits, LandPart.ALL, progress, cancelled), edits), limits, cancelled)
            if (cancelled()) throw CancellationException("Lectura cancelada")
            return d
        }
        // Lo que no es ni DXF de texto se dice como al recibirlo (teléfono virtual 0.25.0: «Buscar» con un «.dwg» que no era un
        // plano decía «no es un plano DXF»).
        sniff(head, n)?.let { throw DxfError(it) }
        // El orden de dibujo (0.27.2); si no se puede leer, el plano sigue en el orden del archivo.
        val sort = try { (input as? FileInputStream)?.channel?.let { DxfOrder.read(it, cancelled) } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
        return Parser(inp, limits, progress, cancelled, sort = sort?.takeIf { it.isNotEmpty() }).run()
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
     * grupo: «0» o «999»), un DWG que la app lee o un LandXML (suelto o en un `.zip`, 0.25.0); si no, lo que se le dice al usuario.
     * Para no crear un esquema con un archivo que no se va a poder leer.
     */
    fun sniff(head: ByteArray, n: Int = head.size): String? {
        val m = minOf(n, head.size)
        if (LandXmlReader.looks(head, m)) return null
        LandXmlReader.refuse(head, m)?.let { return it }
        val s = String(head, 0, m, Charsets.ISO_8859_1)
        if (s.startsWith("AutoCAD Binary DXF")) return BINARY_HELP
        if (DwgReader.isDwg(head, m)) return DwgReader.check(head, m)
        if (s.startsWith("AC1") || s.startsWith("AC2")) return DwgReader.OLD
        val t = s.removePrefix("\u00EF\u00BB\u00BF").trimStart()
        if (t.isEmpty()) return EMPTY
        val first = t.substringBefore('\n').trim()
        // Ni DXF ni DWG ni LandXML: se nombran los tres (revisión final de la 0.25.0: decía solo «DXF»).
        return if (first.isNotEmpty() && first.length <= 6 && first.all { it.isDigit() || it == '-' }) null else LandXmlReader.NOT_LAND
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

internal class RawText(val x: Double, val y: Double, val h: Double, val rot: Double, val s: String, val layer: Int, val color: Int, val ha: Int, val va: Int,
                       val wf: Float = 1f, val span: Double = 0.0, val line: Float = 1.6f)
/** Una imagen en un bloque (0.27.0): como [PlanPic], en las coordenadas del bloque. */
internal class RawPic(val data: PicData, val ox: Double, val oy: Double, val ux: Double, val uy: Double, val vx: Double, val vy: Double, val layer: Int, val at: Int)
/**
 * Un INSERT: [xf] lleva el punto de inserción y el giro; la escala va aparte porque el arreglo de filas y columnas no se escala.
 * [style] y [lts] (0.24.0): su estilo sin resolver y su escala de tipo de línea (lo heredan las entidades «por bloque»).
 */
internal class RawInsert(val name: String, val xf: Xf, val cols: Int, val rows: Int, val colSp: Double, val rowSp: Double, val sx: Double, val sy: Double,
    val layer: Int, val color: Int, val style: Int = RAW_BYLAYER, val lts: Double = 1.0,
    /** Su altura (0.26.0): nulo = nada especial o no se pidió el 3D; [Up3.NONE] = no va en él. */
    val up: Up3? = null)

/** Lo que tiene un bloque (o una entidad suelta antes de dibujarla): en las coordenadas del bloque, con capa y color sin resolver. */
internal class Bag {
    val xy = DArr(); val start = IArr().apply { add(0) }; val layer = IArr(); val color = IArr()
    /** De cada polilínea: su estilo sin resolver y su escala de tipo de línea (0.24.0). */
    val style = IArr(); val lts = DArr()
    val pxy = DArr(); val play = IArr(); val pcol = IArr()
    val texts = ArrayList<RawText>(); val inserts = ArrayList<RawInsert>()
    val pics = ArrayList<RawPic>(0)
    /** El ancho de cada polilínea en unidades del dibujo (0.27.0); nulo mientras ninguna tenga. */
    var wide: DArr? = null
    /** Es lo dibujado en el papel de una hoja (0.27.0): tiene su propio tope. */
    var paper = false
    fun wide(i: Int) = wide?.let { if (i < it.n) it.a[i] else 0.0 } ?: 0.0
    /** Pone el ancho [w] a la última polilínea. */
    fun setWide(w: Double) {
        if (w == 0.0 && wide == null) return
        val d = wide ?: DArr(maxOf(16, layer.n)).also { wide = it }
        while (d.n < layer.n) d.add(0.0)
        if (layer.n > 0) d.a[layer.n - 1] = w
    }
    /** De un bloque, sus caras y sus líneas con altura (0.26.0); nulo si no tiene o no se pidieron. */
    var up3: Soup3? = null
    /** Las entidades que lo forman mientras se lee, si el plano trae orden de dibujo; y ya leído, en qué orden van (0.27.2). */
    var ents: Ents? = null
    var slices: Slices? = null
    fun sort() { ents?.let { slices = it.sorted(layer.n, play.n, texts.size, pics.size, inserts.size) }; ents = null }
    val vertices get() = xy.n / 2
    fun clear() { xy.clear(); start.clear(); start.add(0); layer.clear(); color.clear(); style.clear(); lts.clear(); pxy.clear(); play.clear(); pcol.clear(); texts.clear(); inserts.clear(); pics.clear(); wide?.clear() }
    val isEmpty get() = layer.n == 0 && play.n == 0 && texts.isEmpty() && inserts.isEmpty() && pics.isEmpty()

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
internal class BlockDef(val name: String, val bx: Double, val by: Double, val xref: Boolean, val path: String = "", val bz: Double = 0.0) { val bag = Bag() }

/** El archivo, renglón por renglón, en bytes (sin pasar todo a texto). */
internal class Lines(private val inp: InputStream) {
    private val chunk = ByteArray(1 shl 16)
    private var pos = 0
    private var lim = 0
    var line = ByteArray(256); var len = 0
    var total = 0L
    /** Bytes ya entregados como renglones. */
    val consumed get() = total - (lim - pos)
    /** El primer bloque leído (para reconocer DWG y DXF binario). */
    var head: ByteArray? = null

    /** El renglón, sin espacios a los lados. */
    fun word() = String(line, 0, len, Charsets.ISO_8859_1).trim()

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

/** Arreglo de enteros largos que crece (las aristas de las mallas, 0.24.0). */
internal class LArr(cap: Int = 64) {
    var a = LongArray(cap); var n = 0
    fun add(v: Long) { if (n == a.size) a = a.copyOf(n + (n shr 1) + 16); a[n++] = v }
    fun clear() { n = 0 }
}

/**
 * Solo para las pruebas (0.24.0): ve lo que el lector de DXF le pasa a [PlanBuilder.proxy] (la foto guardada, con los bytes de sus
 * 310 ya juntos) y a [PlanBuilder.hatchInto] (los bordes y las líneas del patrón), aunque todavía no se dibujen.
 */
internal open class DxfSpy {
    open fun proxy(type: String, data: ByteArray, off: Int, len: Int, layerOrder: IntArray?, ltOrder: IntArray?) {}
    open fun hatch(loops: List<DoubleArray>, solid: Boolean, pattern: List<PatLine>) {}
}

/** Lee un DXF de texto con [spy] mirando (solo pruebas). */
internal fun readDxfWithSpy(input: InputStream, spy: DxfSpy, limits: DxfLimits = DxfLimits()): DxfDrawing =
    Parser(input, limits, null, { false }, spy).run()

private class Parser(input: InputStream, lim: DxfLimits, val progress: ((Long) -> Unit)?, cancelled: () -> Boolean,
                     private val spy: DxfSpy? = null,
                     /** El orden de dibujo ([DxfOrder]); nulo si el plano no trae. */
                     private var sort: LongMap? = null) : PlanBuilder(lim, cancelled) {
    private val lines = Lines(input)
    init { if (sort != null) ents = Ents() }

    // ---------- la entidad que se está leyendo: pares código/valor ----------
    private var type: String? = null
    private var storing = false
    private var codes = IntArray(64)
    private var nums = DoubleArray(64)
    private var strs = arrayOfNulls<String>(64)
    private var n = 0
    private var overflow = false
    private var sectionName: String? = null
    /** El código del par anterior: un 92 o 160 seguido de 310 es el tamaño de una foto guardada. */
    private var lastCode = 0
    /** Dónde va la lectura de los pares en orden (sombreados, MLINE, MESH). */
    private var cur = 0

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

    // ---------- tablas (0.24.0) ----------
    /** Las capas en el orden de la tabla LAYER y los tipos de línea en el de la tabla LTYPE: los números de la foto guardada. */
    private val layerTable = IArr()
    private val ltTable = IArr()
    private var layerArr: IntArray? = null
    private var ltArr: IntArray? = null
    /** El tipo de línea de cada capa por su nombre: se vuelve a buscar al terminar las tablas (LTYPE puede venir después). */
    private val layerLtNames = ArrayList<Pair<Int, String>>()
    /** Manejador → nombre del bloque (BLOCK_RECORD y el dueño de cada BLOCK) y → tipo de línea (LTYPE): las notas con flecha los usan. */
    private val blockByHandle = HashMap<String, String>()
    private val ltByHandle = HashMap<String, Int>()

    // ---------- estilo de la entidad que se dibuja (0.24.0) ----------
    /** Su estilo sin resolver (6 y 370) y su escala de tipo de línea (48). */
    private var est = RAW_BYLAYER
    private var elts = 1.0

    // ---------- foto guardada de la entidad que se lee (0.24.0) ----------
    /** La entidad puede traer foto guardada (la app no la dibuja por su cuenta, o la prefiere); [filtered]: guardar solo [keep]. */
    private var capture = false
    private var filtered = false
    /** Los bytes de los 310, en un búfer propio (no en los pares: pueden ser megas). */
    private var photo = ByteArray(4096)
    private var photoLen = 0
    private var photoBad = false
    /** 0: todavía no; 1: leyendo sus 310; 2: ya pasó. */
    private var photoState = 0
    /** Lo guardado son los datos de un objeto pegado, no una foto (0.27.0). */
    private var oleData = false
    /** El tamaño que dice el 92 o 160 (−1: no se sabe). */
    private var photoWant = -1L
    private var sizeSeen = -1L

    // POLYLINE con sus VERTEX hasta SEQEND. [st] y [lts]: su estilo; [m], [nn], [sm], [sn]: el tamaño de una malla (71 a 74).
    private class PendingPoly(val skip: Boolean, val flags: Int, val layer: Int, val color: Int, val ocs: Xf, val bag: Bag?, val top: Boolean,
                              val st: Int = RAW_BYLAYER, val lts: Double = 1.0, val m: Int = 0, val nn: Int = 0, val sm: Int = 0, val sn: Int = 0,
                              /** El plano de una 2D en el espacio (0.26.0; nulo = no se pidió o va en el mundo). */
                              val m3: Xf3? = null,
                              /** El ancho con que empieza y termina un tramo que no trae el suyo (0.27.0). */
                              val w0: Double = 0.0, val w1: Double = 0.0) {
        val v = DArr(); val bulge = DArr(); val w = DArr(0)
        /** La altura de cada vértice, si se pidió el 3D (0.26.0). */
        val z = DArr(0)
        /** De una malla de caras: los cuatro índices de cada cara (71 a 74; negativo = la arista que empieza ahí no se ve). */
        val faces = IArr()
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
        sort = null
        sortModel()
        sheets()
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
        val prev = lastCode
        lastCode = code
        if (capture && photoPair(code, prev)) return
        if (code == 310) {
            // Datos binarios (vistas previas, la foto de lo que la app dibuja por su cuenta): no se guardan, pueden ser megas. Si un 92
            // o un 160 iba justo antes, era su tamaño: tampoco (un MESH usa el 92 para otra cosa).
            if ((prev == 92 || prev == 160) && n > 0 && codes[n - 1] == prev) n--
            return
        }
        if (filtered && !keep(code)) return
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

    /** De una entidad que la app no dibuja por su cuenta se guarda solo esto: su número, capa, color, tipo de línea, escala, grosor, hoja y si se ve. */
    private fun keep(c: Int) = c == 5 || c == 8 || c == 62 || c == 420 || c == 6 || c == 48 || c == 370 || c == 67 || c == 60 ||
        type == "OLE2FRAME" && (c == 10 || c == 20 || c == 11 || c == 21)

    // ---------- foto guardada (0.24.0) ----------
    /**
     * Los pares de la foto guardada: un 92 (o un 160 desde 2010) con su tamaño en bytes y, justo después, los 310 en hexadecimal.
     * Verdadero si el par era de la foto (no se guarda). Los 310 que vienen después de otro código (los datos propios de un
     * ACAD_PROXY_ENTITY, tras su 93) no son de la foto.
     */
    private fun photoPair(code: Int, prev: Int): Boolean {
        if (photoState == 1) {
            if (code == 310) { hexInto(); return true }
            photoState = 2
        }
        if (photoState == 0) {
            // Un objeto pegado (OLE2FRAME, 0.27.0) trae los suyos después de un 90: no son una foto, pero se guardan igual.
            if (code == 310 && (prev == 92 || prev == 160 || type == "OLE2FRAME")) {
                photoState = 1
                oleData = prev != 92 && prev != 160
                photoWant = if (oleData) -1L else sizeSeen
                // El 92 de una nota con flecha (que guarda todos sus pares) no es el color de su texto.
                if (!oleData && n > 0 && codes[n - 1] == prev) n--
                hexInto()
                return true
            }
            if (code == 92 || code == 160) {
                val v = number()
                sizeSeen = if (v.isFinite() && v >= 1 && v <= MAX_PHOTO) v.toLong() else -1L
            }
        }
        return false
    }

    /** Un renglón de 310 (hexadecimal) al búfer de la foto, sin pasar del tamaño que dice el 92 ni de [MAX_PHOTO]. */
    private fun hexInto() {
        if (photoBad) return
        val b = lines.line; var i = 0; var e = lines.len
        while (i < e && (b[i] == SP || b[i] == TAB)) i++
        while (e > i && (b[e - 1] == SP || b[e - 1] == TAB)) e--
        if ((e - i) and 1 != 0) { photoBad = true; return }
        var k = (e - i) / 2
        if (photoWant > 0) k = minOf(k.toLong(), photoWant - photoLen).toInt()
        if (k <= 0) return
        if (photoLen.toLong() + k > MAX_PHOTO) { photoBad = true; return }
        if (photoLen + k > photo.size) {
            // Con el tamaño que dice el 92 (o 160; ya revisado contra [MAX_PHOTO]), una sola vez y de ese tamaño; sin él, se dobla.
            val cap = if (photoWant > 0) photoWant else minOf(maxOf(photo.size * 2L, photoLen.toLong() + k), MAX_PHOTO.toLong())
            photo = photo.copyOf(cap.toInt())
        }
        for (q in 0 until k) {
            val hi = hexDigit(b[i + 2 * q]); val lo = hexDigit(b[i + 2 * q + 1])
            if (hi < 0 || lo < 0) { photoBad = true; return }
            photo[photoLen++] = ((hi shl 4) or lo).toByte()
        }
    }

    private fun hexDigit(c: Byte): Int = when (val x = c.toInt()) {
        in 48..57 -> x - 48
        in 65..70 -> x - 55
        in 97..102 -> x - 87
        else -> -1
    }

    private fun resetPhoto() {
        photoLen = 0; photoBad = false; photoState = 0; oleData = false; photoWant = -1L; sizeSeen = -1L
        // Una foto de muchos megas no se queda ocupando memoria hasta el final.
        if (photo.size > (4 shl 20)) photo = ByteArray(4096)
    }

    /** La foto guardada de la entidad [t] a [bag]: cuántas cosas dibujó (0 = nada). Hexadecimal dañado o datos que no cuadran: [Bad]. */
    private fun photoTo(bag: Bag, t: String): Int {
        if (photoBad) throw Bad()
        if (photoLen == 0) return 0
        val lo = layerOrder(); val to = ltOrder()
        spy?.proxy(t, photo, 0, photoLen, lo, to)
        return proxy(bag, photo, 0, photoLen, Xf.ID, entLayer(), color(), est, elts, lo, to, t == "WIPEOUT", up = t !in PHOTO_FIRST)
    }

    private fun layerOrder(): IntArray? = if (layerTable.n == 0) null else layerArr ?: layerTable.a.copyOf(layerTable.n).also { layerArr = it }
    private fun ltOrder(): IntArray? = if (ltTable.n == 0) null else ltArr ?: ltTable.a.copyOf(ltTable.n).also { ltArr = it }

    // ---------- leer los pares guardados ----------
    private fun idx(code: Int): Int { for (i in 0 until n) if (codes[i] == code) return i; return -1 }
    private fun has(code: Int) = idx(code) >= 0
    private fun num(code: Int): Double { val i = idx(code); if (i < 0) throw Bad(); val v = nums[i]; if (!v.isFinite()) throw Bad(); return v }
    private fun num(code: Int, def: Double): Double { val i = idx(code); if (i < 0) return def; val v = nums[i]; if (!v.isFinite()) throw Bad(); return v }
    private fun int(code: Int, def: Int): Int { val i = idx(code); if (i < 0) return def; val v = nums[i]; return if (v.isFinite()) v.toInt() else def }
    private fun str(code: Int, def: String = ""): String { val i = idx(code); return if (i < 0) def else strs[i] ?: def }

    // ---------- registros ----------
    private fun startRecord(t: String) {
        type = t; n = 0; overflow = false; sectionName = null; lastCode = 0
        resetPhoto()
        val ents = section == "ENTITIES" || section == "BLOCKS"
        storing = when (section) {
            null -> t == "SECTION"
            "TABLES" -> t == "LAYER" || t == "LTYPE" || t == "BLOCK_RECORD" || t == "DIMSTYLE"
            "BLOCKS", "ENTITIES" -> true
            "OBJECTS" -> t == "GEODATA" || t == "LAYOUT" || t == "IMAGEDEF"
            else -> false
        }
        // Lo que la app no dibuja por su cuenta: solo lo necesario y su foto guardada (0.24.0).
        filtered = ents && t !in HANDLED && t !in SEQ && t !in QUIET && t != "SECTION" && t != "ENDSEC"
        capture = filtered || (ents && t in PHOTO_FIRST)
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
                if (section == "TABLES") tablesDone()
                section = null
            }
            section == "TABLES" -> when (t) {
                "LAYER" -> tableLayer()
                "LTYPE" -> tableLtype()
                "BLOCK_RECORD" -> tableBlockRecord()
                "DIMSTYLE" -> tableDimStyle()
            }
            section == "BLOCKS" -> when (t) {
                "BLOCK" -> startBlock()
                "ENDBLK" -> { poly?.let { finishPoly(it) }; block?.bag?.sort(); block = null }
                else -> entity(t, top = false)
            }
            section == "ENTITIES" -> entity(t, top = true)
            section == "OBJECTS" -> when (t) { "GEODATA" -> geodata(); "LAYOUT" -> layoutObj(); "IMAGEDEF" -> imageDef() }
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
                "\$LTSCALE" -> if (c == 40 && nums[i].isFinite()) ltGlobal = nums[i]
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
        // 0.24.0: su tipo de línea (6) y su grosor (370; −3 = por defecto).
        val lt = str(6)
        l.lt = layerLt(lt)
        if (lt.isNotBlank()) layerLtNames += i to lt
        l.lw = int(370, -3).let { if (it in 0..211) it else LineStyle.LW_DEFAULT }
        layerTable.add(i); layerArr = null
        str(5).trim().takeIf { it.isNotEmpty() && layerByHandle.size < MAX_HANDLES }?.let { layerByHandle[it.uppercase()] = i }
    }

    /** El tipo de línea de una capa: «por capa» o «por bloque» no tienen sentido ahí (continua). */
    private fun layerLt(name: String) = ltCode(name).let { if (it == LT_BYLAYER || it == LT_BYBLOCK) 0 else it }

    /** Un tipo de línea (LTYPE): sus trazos (49) a [linetype]; su número en la tabla, para la foto guardada; su manejador. */
    private fun tableLtype() {
        val name = str(2).ifBlank { return }
        val d = DArr(8)
        for (i in 0 until n) if (codes[i] == 49 && nums[i].isFinite()) d.add(nums[i])
        val code = when (name.trim().uppercase()) {
            "BYLAYER" -> LT_BYLAYER
            "BYBLOCK" -> LT_BYBLOCK
            // Más de 64 trazos no se acepta (continua): no hace falta copiar más.
            else -> linetype(name, d.a.copyOf(minOf(d.n, 65)))
        }
        ltTable.add(code); ltArr = null
        str(5).trim().takeIf { it.isNotEmpty() && ltByHandle.size < MAX_HANDLES }?.let { ltByHandle[it.uppercase()] = code }
    }

    /** Un BLOCK_RECORD: su manejador (5) y su nombre (2), para encontrar el bloque de una nota con flecha. */
    private fun tableBlockRecord() {
        val h = str(5).trim(); val name = str(2)
        if (h.isNotEmpty() && name.isNotBlank() && blockByHandle.size < MAX_HANDLES) blockByHandle[h.uppercase()] = name
    }

    /** Al terminar las tablas: el tipo de línea de cada capa otra vez (la tabla LTYPE puede venir después de la de capas). */
    private fun tablesDone() {
        for ((i, name) in layerLtNames) layers[i].lt = layerLt(name)
        layerLtNames.clear()
    }

    /** Color de la entidad: RGB propio, por capa o por bloque. */
    private fun color(): Int {
        if (has(420)) return Aci.own(int(420, 0) and 0xFFFFFF)
        return when (val c = int(62, 256)) { 0 -> BYBLOCK; 256 -> BYLAYER; else -> Aci.rgb(abs(c)) }
    }

    private fun entLayer() = layer(str(8, "0"))
    /** Una altura (0.26.0): 0 si no viene; un número dañado sale tal cual y solo se pierde el 3D de esa entidad, no su dibujo en planta. */
    private fun alt(code: Int): Double { val i = idx(code); return if (i < 0) 0.0 else nums[i] }
    /** El plano del objeto en el espacio, a la altura que diga el código [code]; nulo si no se pidió el 3D. */
    private fun plane3(code: Int) = if (acc3 == null) null else Xf3.ocs(num(210, 0.0), num(220, 0.0), num(230, 1.0), alt(code))
    private fun extrusion(z: Double = 0.0) = Xf.ocs(num(210, 0.0), num(220, 0.0), num(230, 1.0), z)

    private fun startBlock() {
        val name = str(2).ifBlank { str(3) }
        val flags = int(70, 0)
        val xref = flags and (4 or 8) != 0
        // Un punto base dañado no tumba la lectura: el bloque queda en 0, 0 y se cuenta como dañado.
        val (bx, by) = try { num(10, 0.0) to num(20, 0.0) } catch (e: Bad) { damaged++; 0.0 to 0.0 }
        val b = BlockDef(name, bx, by, xref, if (xref) str(1).take(260) else "", alt(30).let { if (it.isFinite()) it else 0.0 })
        blocks[name.uppercase()] = b
        block = b
        if (name.uppercase().startsWith("*PAPER_SPACE")) { b.bag.paper = true; papers.getOrPut(name.uppercase()) { Paper(b.bag) } }
        // Su dueño (330) es su BLOCK_RECORD: por si el archivo no trae esa tabla.
        val h = str(330).trim()
        if (h.isNotEmpty() && name.isNotBlank() && blockByHandle.size < MAX_HANDLES) blockByHandle.putIfAbsent(h.uppercase(), name)
    }

    /** El estilo sin resolver de la entidad (tipo de línea 6, grosor 370) y su escala de tipo de línea (48). */
    private fun entStyle() {
        // Una sola pasada por los pares (el primero de cada código, como [idx]).
        var i6 = -1; var i370 = -1; var i48 = -1
        for (i in 0 until n) when (codes[i]) {
            6 -> if (i6 < 0) i6 = i
            370 -> if (i370 < 0) i370 = i
            48 -> if (i48 < 0) i48 = i
        }
        val lt = if (i6 < 0) LT_BYLAYER else ltCode(strs[i6] ?: "")
        val lw = if (i370 >= 0 && nums[i370].isFinite()) nums[i370].toInt() else -1
        est = LineStyle.of(lt, lwCode(lw))
        elts = if (i48 >= 0 && nums[i48].isFinite() && nums[i48] > 0) nums[i48] else 1.0
    }

    private fun count(t: String) { counts[t] = (counts[t] ?: 0) + 1 }
    private fun skip(t: String) { if (block?.bag?.paper != true) skipped[t] = (skipped[t] ?: 0) + 1 }

    // ---------- entidades ----------
    private fun entity(t: String, top: Boolean) {
        if (t == "VERTEX") { poly?.let { vertex(it) }; return }
        if (t == "SEQEND") { poly?.let { finishPoly(it) }; return }
        poly?.let { finishPoly(it) }
        // Lo de la presentación activa va en ENTITIES con 67 = 1; lo de las demás, en su bloque (0.27.0).
        val sheet = if (top) { if (int(67, 0) == 1) active() else null } else papers[block?.name?.uppercase() ?: ""]
        if (t == "VIEWPORT") { sheet?.let { sh -> try { viewport(sh) } catch (e: Bad) {} }; return }
        // Los atributos van con su bloque insertado, que viene justo antes.
        if (sort != null && t != "ATTRIB") mark(if (top && sheet == null) null else sheet?.bag ?: block?.bag ?: return)
        if (t == "ATTDEF") { if (int(60, 0) != 1 && !(top && full)) try { entStyle(); attdef(sheet?.bag ?: if (top) scratch else block?.bag ?: return, top || sheet != null) } catch (e: Bad) {}
            if (top && sheet == null) flush(); return }
        if (t in QUIET) return
        if (top && sheet != null) { paper++; onSheet(t, sheet); return }
        val old = t in OLD
        // Lo que la app no dibuja por su cuenta y no trae foto guardada: como antes, «no se muestra».
        if (!old && t !in NEW && photoLen == 0 && !photoBad) { skip(t); return }
        if (top) {
            if (full) { leftOut++; if (t == "POLYLINE") poly = PendingPoly(true, 0, 0, 0, Xf.ID, null, true); return }
            if (old) count(t)
        }
        val bag = if (top) scratch else block?.bag
        if (bag == null || int(60, 0) == 1) {
            if (t == "POLYLINE") poly = PendingPoly(true, 0, 0, 0, Xf.ID, null, top)
            if (top && !old) count(t)
            return
        }
        val before = bag.layer.n
        val shown = drawEnt(t, bag, top)
        if (sheet != null) clipper(t, sheet, before)
        if (!old) { if (!shown) skip(t) else if (top) count(t) }
        if (top && t != "POLYLINE") flush()
    }

    /** Aquí empieza lo de la entidad leída, en [bag] (nulo: el espacio modelo). Sin número, va con la anterior. */
    private fun mark(bag: Bag?) {
        val h = str(5).trim().toLongOrNull(16) ?: return
        val k = sort!!.get(h, h)
        if (bag == null) { if (!full) markModel(k, k != h) }
        else (bag.ents ?: Ents().also { bag.ents = it }).add(k, k != h, bag.layer.n, bag.play.n, bag.texts.size, bag.pics.size, bag.inserts.size)
    }

    /** Dibuja en [bag] la entidad leída. Lo de la 0.24.0 se cuenta si dibujó algo; si no (le faltan datos, o la foto no dibuja nada), «no se muestra»: falso. */
    private fun drawEnt(t: String, bag: Bag, top: Boolean): Boolean {
        entStyle()
        var shown = true
        try {
            when (t) {
                "LINE" -> { tmp.clear(); tmp.add(num(10)); tmp.add(num(20)); tmp.add(num(11)); tmp.add(num(21)); addPoly(bag, Xf.ID)
                    if (acc3 != null) { tz.clear(); tz.add(alt(30)); tz.add(alt(31)); line3(bag, entLayer(), color(), null, tz) }
                }
                "POINT" -> addPoint(bag, num(10), num(20))
                "CIRCLE" -> { tmp.clear(); arc(num(10), num(20), num(40), 0.0, 2 * PI); addPoly(bag, extrusion(num(30, 0.0)))
                    plane3(30)?.let { line3(bag, entLayer(), color(), it) }
                }
                "ARC" -> {
                    val a0 = Math.toRadians(num(50) % 360.0)
                    tmp.clear(); arc(num(10), num(20), num(40), a0, sweep(a0, Math.toRadians(num(51) % 360.0))); addPoly(bag, extrusion(num(30, 0.0)))
                    plane3(30)?.let { line3(bag, entLayer(), color(), it) }
                }
                "ELLIPSE" -> ellipse(bag)
                "LWPOLYLINE" -> lwpolyline(bag)
                "POLYLINE" -> {
                    // Las 3D y las mallas van en el mundo; las 2D, en el sistema del objeto.
                    val f = int(70, 0)
                    val o = if (f and (8 or 16 or 64) != 0) Xf.ID else extrusion(num(30, 0.0))
                    poly = PendingPoly(false, f, entLayer(), color(), o, bag, top, est, elts, int(71, 0), int(72, 0), int(73, 0), int(74, 0),
                        m3 = if (f and (8 or 16 or 64) != 0) null else plane3(30), w0 = num(40, 0.0), w1 = num(41, 0.0))
                }
                "SPLINE" -> spline(bag)
                "TEXT", "ATTRIB" -> textEnt(bag, t == "ATTRIB")
                "MTEXT" -> mtext(bag)
                "INSERT" -> insert(bag)
                // La cota hereda como un INSERT de su bloque (color, tipo de línea y grosor «por bloque»).
                "DIMENSION" -> str(2).takeIf { it.isNotBlank() && blockRoom(bag, 1) }?.let {
                    bag.inserts += RawInsert(it, Xf.ID, 1, 1, 0.0, 0.0, 1.0, 1.0, entLayer(), color(), est, elts, Up3.NONE)
                }
                "SOLID", "TRACE" -> {
                    tmp.clear()
                    val x3 = num(13, num(12)); val y3 = num(23, num(22))
                    for ((x, y) in listOf(num(10) to num(20), num(11) to num(21), x3 to y3, num(12) to num(22), num(10) to num(20))) { tmp.add(x); tmp.add(y) }
                    addPoly(bag, extrusion(num(30, 0.0)), entLayer(), color(), est or LineStyle.FILL or LineStyle.NOLINE, elts)
                    plane3(30)?.let { solid3(bag, entLayer(), color(), it, alt(39)) }
                }
                "3DFACE" -> {
                    tmp.clear()
                    for ((x, y) in listOf(num(10) to num(20), num(11) to num(21), num(12) to num(22), num(13, num(12)) to num(23, num(22)), num(10) to num(20))) { tmp.add(x); tmp.add(y) }
                    addPoly(bag, Xf.ID)
                    if (acc3 != null) {
                        tz.clear(); tz.add(alt(30)); tz.add(alt(31)); tz.add(alt(32)); tz.add(if (has(33) || has(13)) alt(33) else alt(32))
                        val l = entLayer(); val c = color()
                        face3(bag, l, c, tmp, tz, 0, 1, 2); face3(bag, l, c, tmp, tz, 0, 2, 3)
                    }
                }
                "LEADER" -> {
                    tmp.clear(); for (i in 0 until n) if (codes[i] == 10) { tmp.add(fin(nums[i])); tmp.add(fin(nums[nextOf(i, 20)])) }
                    val x0 = tmp.a[0]; val y0 = tmp.a[1]; val x1 = tmp.a[2]; val y1 = tmp.a[3]
                    val head = tmp.n >= 4 && int(71, 1) == 1
                    if (int(72, 0) == 1) smooth()
                    addPoly(bag, Xf.ID)
                    // Su flecha (0.27.0), si cabe en el primer tramo.
                    val size = dimArrow[str(3).trim().uppercase()] ?: 0.0
                    if (head && size > 0 && hypot(x1 - x0, y1 - y0) >= size) arrowHead(bag, x0, y0, x1, y1, size, entLayer(), color(), est)
                }
                "HATCH" -> hatch(bag)
                "WIPEOUT" -> shown = wipeout(bag)
                "MULTILEADER", "MLEADER" -> shown = mleader(bag)
                "MLINE" -> shown = mline(bag)
                "MESH" -> shown = meshEnt(bag)
                "XLINE", "RAY" -> shown = rayEnt(t, bag)
                "OLE2FRAME" -> shown = ole(bag)
                "IMAGE" -> shown = image(bag)
                "TOLERANCE" -> shown = (if (photoLen > 0) photoTo(bag, t) > 0 else false) || tolerance(bag)
                else -> shown = photoTo(bag, t) > 0
            }
        } catch (e: Bad) { damaged++; shown = false }
        catch (e: CancellationException) { throw e }
        catch (e: RuntimeException) { damaged++; shown = false } // datos que no cuadran (índices, conteos): se salta la entidad
        return shown
    }

    // ---------- hojas (0.27.0) ----------
    /** El papel de una presentación: lo dibujado, sus ventanas y los bordes que las recortan (por su manejador). */
    private class Paper(val bag: Bag) { val views = ArrayList<RawView>(); val edges = HashMap<String, Int>(); var name = ""; var order = Int.MAX_VALUE; var first = true }
    private class RawView(val v: HojaVista, val clip: String)
    private val papers = LinkedHashMap<String, Paper>()
    private val layerByHandle = HashMap<String, Int>()
    private val dimArrow = HashMap<String, Double>()
    /** Imágenes de afuera: su archivo por el manejador de la definición; y las que usa el plano. */
    private val imageFile = HashMap<String, String>()
    private val imageUsed = LinkedHashSet<String>()

    /** La presentación activa. */
    private fun active() = papers.getOrPut("*PAPER_SPACE") { Paper(Bag().also { it.paper = true }) }

    /** Una entidad de la presentación activa: a su papel, sin cambiar las cuentas del espacio modelo. */
    private fun onSheet(t: String, sh: Paper) {
        if (int(60, 0) == 1 || (t !in HANDLED && photoLen == 0)) { if (t == "POLYLINE") poly = PendingPoly(true, 0, 0, 0, Xf.ID, null, false); return }
        val d = damaged; val before = sh.bag.layer.n
        drawEnt(t, sh.bag, false)
        damaged = d
        clipper(t, sh, before)
    }

    /** Lo que se acaba de dibujar en el papel [sh] (desde [before]) puede ser el borde de una ventana: se anota por su manejador. */
    private fun clipper(t: String, sh: Paper, before: Int) {
        val h = str(5).trim()
        if (sh.bag.layer.n == before + 1 && h.isNotEmpty() && t in CLIPPERS && sh.edges.size < MAX_HANDLES) sh.edges[h.uppercase()] = before
    }

    /**
     * Una ventana (VIEWPORT). La que tiene 69 = 1 es la del papel mismo. En las hojas que no estaban abiertas al guardar, el número (69) y el
     * estado (68) pueden venir en 0: ahí la del papel es la primera, con la vista igual al papel, y si está apagada lo dicen las marcas (90).
     */
    private fun viewport(sh: Paper) {
        val first = sh.first; sh.first = false
        if (int(69, 0) == 1 || !has(12) || !has(45)) return
        val w = num(40); val h = num(41)
        if (first && int(69, 0) <= 0 && abs(h - num(45)) < 1e-6 * h && abs(num(10) - num(12)) < 1e-6 * maxOf(1.0, w) && abs(num(20) - num(22)) < 1e-6 * maxOf(1.0, h)) return
        val frozen = IArr()
        for (i in 0 until n) if (codes[i] == 331 || codes[i] == 341) layerByHandle[strs[i]?.trim()?.uppercase() ?: ""]?.let { frozen.add(it) }
        val dx = num(16, 0.0); val dy = num(26, 0.0); val dz = num(36, 1.0)
        val flags = int(90, 0)
        val on = flags and 0x20000 == 0 && (has(90) || int(68, 1) != 0) && flags and 1 == 0 && dz > 0 && abs(dx) < 1e-9 * dz && abs(dy) < 1e-9 * dz
        val v = view(num(10), num(20), num(40), num(41), num(12), num(22), num(45), num(17, 0.0), num(27, 0.0), Math.toRadians(num(51, 0.0)), null,
            frozen.a.copyOf(frozen.n), on) ?: return
        if (sh.views.size < 1000) sh.views += RawView(v, if (flags and 0x10000 != 0) str(340).trim().uppercase() else "")
    }

    private fun layoutObj() {
        val k = (0 until n).firstOrNull { codes[it] == 100 && strs[it]?.trim() == "AcDbLayout" } ?: return
        var name = ""; var order = Int.MAX_VALUE; var rec = ""
        for (i in k + 1 until n) when (codes[i]) {
            1 -> if (name.isEmpty()) name = strs[i] ?: ""
            71 -> if (nums[i].isFinite()) order = nums[i].toInt()
            330 -> if (rec.isEmpty()) rec = strs[i]?.trim() ?: ""
        }
        papers[blockByHandle[rec.uppercase()]?.uppercase() ?: return]?.let { it.name = name; it.order = order }
    }

    private fun imageDef() { val h = str(5).trim(); if (h.isNotEmpty() && imageFile.size < MAX_HANDLES) imageFile[h.uppercase()] = str(1).trim().take(260) }

    private fun tableDimStyle() {
        val size = num(41, 0.18); val scale = num(40, 1.0)
        if (size > 0 && dimArrow.size < MAX_HANDLES) dimArrow[str(2).trim().uppercase()] = size * (if (scale > 0) scale else 1.0)
    }

    /** Las hojas, ya leído todo. */
    private fun sheets() {
        for (h in imageUsed) imageFile[h]?.takeIf { it.isNotBlank() }?.let {
            warnings += "La imagen «${it.substringAfterLast('\\').substringAfterLast('/').take(80)}» no viene dentro del archivo: se ve solo su marco."
        }
        for (p in papers.values.sortedBy { it.order }) {
            val b = p.bag
            b.sort()
            val vs = p.views.map { r ->
                val k = p.edges[r.clip]
                if (k == null) r.v else HojaVista(b.xy.a.copyOfRange(2 * b.start.a[k], if (k + 1 < b.layer.n) 2 * b.start.a[k + 1] else b.xy.n), r.v.fit, r.v.frozen, r.v.on)
            }
            if (b.isEmpty && vs.none { it.on }) continue
            sheet(p.name, vs) { paperBag(b) }
        }
    }

    /** La definición de un atributo: suelta ([loose]) se ve su nombre, como en AutoCAD; en un bloque, solo la que es constante, con su texto. */
    private fun attdef(bag: Bag, loose: Boolean) {
        val f = int(70, 0)
        if (!loose && (f and 2 == 0 || f and 1 != 0)) return
        textEnt(bag, true, if (loose) str(2) else str(1))
    }

    /** Un objeto pegado (OLE2FRAME): su imagen. */
    private fun ole(bag: Bag): Boolean {
        if (!oleData) return photoTo(bag, "OLE2FRAME") > 0
        if (photoBad || photoLen < 200) return false
        val b = photo
        // Sus esquinas van en sus datos; si no cuadran, las del DXF (arriba a la izquierda y abajo a la derecha).
        val c = OlePic.corners(b)?.takeIf { it[0] != it[2] || it[1] != it[3] }
            ?: doubleArrayOf(num(10), num(20), num(11), num(20), num(11), num(21), num(10), num(21))
        var key = photoLen.toLong()
        for (k in 128 until photoLen step maxOf(1, photoLen / 4000)) key = key * 1_000_003 + b[k]
        return picture(bag, c, key, entLayer()) { px -> OlePic.read(b.copyOf(photoLen), px) }
    }

    /** IMAGE (una imagen de afuera, que no viene en el archivo): con foto, la foto; si no, su marco. */
    private fun image(bag: Bag): Boolean {
        if (photoLen > 0 && !photoBad && photoTo(bag, "IMAGE") > 0) return true
        if (!has(10) || !has(11) || !has(12)) return false
        if (imageUsed.size < 200) imageUsed += str(340).trim().uppercase()
        return wipeout(bag, 0)
    }

    /** TOLERANCE (tolerancia geométrica): su texto, con las casillas separadas por barras. */
    private fun tolerance(bag: Bag): Boolean {
        val s = TextCodes.mtext(str(1).replace("%%v", " | ").replace("^J", "\\P")).trim(' ', '|')
        if (s.isBlank()) return false
        text(bag, Xf.ID, num(10), num(20), dimArrow[str(3).trim().uppercase()] ?: 1.0, Math.toDegrees(atan2(num(21, 0.0), num(11, 1.0))), s, 0, 2)
        return true
    }

    private fun nextOf(i: Int, code: Int): Int { for (k in i + 1 until n) { if (codes[k] == code) return k; if (codes[k] == codes[i]) break }; throw Bad() }

    /** La altura (código [code]) del punto que empieza en el par [i]: 0 si no la trae. */
    private fun altAfter(i: Int, code: Int): Double { for (k in i + 1 until n) { if (codes[k] == code) return nums[k]; if (codes[k] == codes[i]) break }; return 0.0 }

    private fun addPoly(bag: Bag, xf: Xf) = addPoly(bag, xf, entLayer(), color(), est, elts)

    private fun addPoint(bag: Bag, x: Double, y: Double) { if (blockRoom(bag, 1)) bag.point(x, y, entLayer(), color()) }

    private fun lwpolyline(bag: Bag) {
        val xs = DArr(); val bs = DArr(); val ws = DArr()
        val all = num(43, 0.0)
        var i = 0
        while (i < n) {
            if (codes[i] == 10) {
                val x = fin(nums[i]); val y = fin(nums[nextOf(i, 20)])
                xs.add(x); xs.add(y); bs.add(0.0); ws.add(all); ws.add(all)
            } else if (codes[i] == 40 && ws.n > 0) ws.a[ws.n - 2] = nums[i]
            else if (codes[i] == 41 && ws.n > 0) ws.a[ws.n - 1] = nums[i]
             else if (codes[i] == 42 && bs.n > 0) bs.a[bs.n - 1] = if (nums[i].isFinite()) nums[i] else 0.0
            i++
        }
        polyFrom(bag, xs, bs, int(70, 0) and 1 != 0, extrusion(num(38, 0.0)), entLayer(), color(), est, elts, plane3(38), null, ws)
    }

    private fun vertex(p: PendingPoly) {
        if (p.skip) return
        val f = int(70, 0)
        if (f and 16 != 0) return // punto de control de una polilínea ajustada a spline: no se dibuja
        if (f and 128 != 0 && f and 64 == 0) { // cara de una malla de caras: sus cuatro índices
            if (p.flags and 64 != 0) { p.faces.add(int(71, 0)); p.faces.add(int(72, 0)); p.faces.add(int(73, 0)); p.faces.add(int(74, 0)) }
            return
        }
        try { p.v.add(num(10)); p.v.add(num(20)); p.bulge.add(num(42, 0.0)); p.w.add(num(40, p.w0)); p.w.add(num(41, p.w1)); if (acc3 != null) p.z.add(alt(30)) } catch (e: Bad) { damaged++ }
    }

    private fun finishPoly(p: PendingPoly) {
        poly = null
        if (p.skip || p.bag == null) return
        try {
            when {
                p.flags and 64 != 0 -> polyface(p, p.bag)
                p.flags and 16 != 0 -> mesh(p, p.bag)
                else -> polyFrom(p.bag, p.v, p.bulge, p.flags and 1 != 0, p.ocs, p.layer, p.color, p.st, p.lts,
                    p.m3, if (p.m3 == null) p.z else null, if (p.flags and 8 == 0) p.w else null)
            }
        } catch (e: Bad) { damaged++ }
        catch (e: CancellationException) { throw e }
        catch (e: RuntimeException) { damaged++ }
        if (p.top) flush()
    }

    /** Malla de caras (POLYLINE 70 & 64): las aristas visibles de sus caras, cada una una sola vez. */
    private fun polyface(p: PendingPoly, bag: Bag) {
        val nv = p.v.n / 2
        val e = LArr()
        val q = IntArray(4)
        val f = p.faces
        for (k in 0 until f.n / 4) {
            var c = 0
            for (j in 0 until 4) { val v = f.a[4 * k + j]; if (v != 0) q[c++] = v }
            if (c < 2) continue
            for (j in 0 until c) {
                val a = q[j]
                if (a < 0) continue // negativo: la arista que empieza en ese vértice no se ve
                edge(e, a - 1, abs(q[(j + 1) % c]) - 1, nv)
            }
        }
        drawEdges(bag, p.v, e, p.ocs, p.layer, p.color, p.st, p.lts)
        if (acc3 != null && p.z.n == nv) for (k in 0 until f.n / 4) {
            var c = 0
            for (j in 0 until 4) { val v = f.a[4 * k + j]; if (v != 0) q[c++] = v }
            polyface3(bag, p.layer, p.color, p.v, p.z, q, c)
        }
    }

    /**
     * Malla de M × N (POLYLINE 70 & 16): sus filas y sus columnas, cerradas en M con 70 & 1 y en N con 70 & 32. Suavizada (70 & 4),
     * los vértices que quedan (sin los de control) son los de la superficie: 73 × 74.
     */
    private fun mesh(p: PendingPoly, bag: Bag) {
        val nv = p.v.n / 2
        var m = p.m; var nn = p.nn
        if (p.flags and 4 != 0 && p.sm > 1 && p.sn > 1 && p.sm.toLong() * p.sn == nv.toLong()) { m = p.sm; nn = p.sn }
        if (m < 1 || nn < 1 || m.toLong() * nn > nv) throw Bad()
        val cm = p.flags and 1 != 0; val cn = p.flags and 32 != 0
        fun put(k: Int) { tmp.add(p.v.a[2 * k]); tmp.add(p.v.a[2 * k + 1]) }
        if (nn > 1) for (r in 0 until m) {
            tmp.clear(); for (c in 0 until nn) put(r * nn + c); if (cn && nn > 2) put(r * nn)
            addPoly(bag, p.ocs, p.layer, p.color, p.st, p.lts)
        }
        if (m > 1) for (c in 0 until nn) {
            tmp.clear(); for (r in 0 until m) put(r * nn + c); if (cm && m > 2) put(c)
            addPoly(bag, p.ocs, p.layer, p.color, p.st, p.lts)
        }
        if (p.z.n == nv) grid3(bag, p.layer, p.color, p.v, p.z, m, nn, cm, cn)
    }

    /** La arista de [a] a [b] (índices de vértices, de 0 a [nv] − 1) a [e], la menor primero; las que no cuadran no van. */
    private fun edge(e: LArr, a: Int, b: Int, nv: Int) {
        if (a < 0 || b < 0 || a >= nv || b >= nv || a == b) return
        e.add((minOf(a, b).toLong() shl 32) or maxOf(a, b).toLong())
    }

    /**
     * Las aristas [e] entre los vértices [xy], sin repetir y unidas en polilíneas largas: se sigue de arista en arista mientras
     * haya una sin dibujar en el vértice al que se llega (una polilínea por arista pesa mucho más en una superficie de miles de caras).
     */
    private fun drawEdges(bag: Bag, xy: DArr, e: LArr, xf: Xf, lay: Int, col: Int, st: Int, lts: Double) {
        if (e.n == 0) return
        java.util.Arrays.sort(e.a, 0, e.n)
        var m = 0
        for (k in 0 until e.n) if (m == 0 || e.a[m - 1] != e.a[k]) e.a[m++] = e.a[k]
        val nv = xy.n / 2
        // Las aristas de cada vértice, juntas: las de v van de off[v] a off[v + 1] en adj.
        val off = IntArray(nv + 1)
        for (k in 0 until m) { off[(e.a[k] ushr 32).toInt() + 1]++; off[(e.a[k] and 0xFFFFFFFFL).toInt() + 1]++ }
        for (v in 0 until nv) off[v + 1] += off[v]
        val at = off.copyOf(nv)
        val adj = IntArray(2 * m)
        for (k in 0 until m) { adj[at[(e.a[k] ushr 32).toInt()]++] = k; adj[at[(e.a[k] and 0xFFFFFFFFL).toInt()]++] = k }
        System.arraycopy(off, 0, at, 0, nv)
        val used = BooleanArray(m)
        fun put(v: Int) { tmp.add(xy.a[2 * v]); tmp.add(xy.a[2 * v + 1]) }
        for (k in 0 until m) {
            if (used[k]) continue
            used[k] = true
            tmp.clear()
            put((e.a[k] ushr 32).toInt())
            var v = (e.a[k] and 0xFFFFFFFFL).toInt()
            put(v)
            while (true) {
                var next = -1
                while (at[v] < off[v + 1]) { val q = adj[at[v]++]; if (!used[q]) { next = q; break } }
                if (next < 0) break
                used[next] = true
                val a = (e.a[next] ushr 32).toInt()
                v = if (a == v) (e.a[next] and 0xFFFFFFFFL).toInt() else a
                put(v)
            }
            addPoly(bag, xf, lay, col, st, lts)
            if ((k and 1023) == 0 && cancelled()) throw CancellationException("Lectura cancelada")
        }
    }

    private fun ellipse(bag: Bag) {
        ellipse(num(10), num(20), num(11), num(21), num(31, 0.0), num(40, 1.0), num(41, 0.0), num(42, 2 * PI), num(210, 0.0), num(220, 0.0), num(230, 1.0),
            alt(30))
        addPoly(bag, Xf.ID)
        if (acc3 != null) line3(bag, entLayer(), color(), null, tz)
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
        if (acc3 == null) return
        val cz = DArr(ctl.n / 2); val fz = DArr(fit.n / 2)
        for (i in 0 until n) if (codes[i] == 10) cz.add(altAfter(i, 30)) else if (codes[i] == 11) fz.add(altAfter(i, 31))
        spline3(bag, entLayer(), color(), int(71, 3), knots, ctl, w, fit, cz, fz)
    }

    /** [own]: el texto que va (el de un ATTDEF); nulo: el del registro. */
    private fun textEnt(bag: Bag, attrib: Boolean, own: String? = null) {
        if (own == null && attrib && int(70, 0) and 1 != 0) return
        val raw = own ?: str(1)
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
        text(bag, o, x, y, num(40, 1.0).takeIf { it > 0 } ?: 1.0, num(50, 0.0), s, ha, va, num(41, 1.0),
            // «Alineado» y «ajustado»: el texto mide lo que hay entre sus dos puntos (0.27.0).
            if ((h72 == 3 || h72 == 5) && has(11)) hypot(num(11) - num(10), num(21) - num(20)) else 0.0)
    }

    private fun mtext(bag: Bag) {
        val sb = StringBuilder()
        for (i in 0 until n) if (codes[i] == 3) sb.append(strs[i] ?: "")
        sb.append(str(1))
        val s0 = TextCodes.mtext(sb.toString()).take(2000)
        if (s0.isBlank()) return
        // Sus renglones (0.27.0): el ancho de su cuadro (41) y, si vienen, lo que mide lo escrito (42 el ancho y 43 el alto).
        val h = num(40, 1.0).takeIf { it > 0 } ?: 1.0
        val eh = num(43, 0.0); val ew = num(42, 0.0)
        val line = DxfText.line(num(44, 1.0))
        val s = TextWrap.wrap(s0, h, num(41, 0.0), if (eh > 0) (Math.round((eh - h) / (h * line)).toInt() + 1).coerceIn(0, 500) else 0)
        val a = int(71, 1).coerceIn(1, 9)
        val rot = if (has(11)) Math.toDegrees(atan2(num(21), num(11))) else Math.toDegrees(num(50, 0.0))
        // La posición y la dirección (11) ya van en el mundo; el giro de 50 va en el sistema del objeto.
        val o = if (has(11)) Xf.ID else extrusion().let { Xf(it.a, it.b, it.c, it.d, 0.0, 0.0) }
        val x = num(10); val y = num(20)
        if (o.identity) text(bag, Xf.ID, x, y, h, rot, s, (a - 1) % 3, 3 - (a - 1) / 3, 1.0, ew, line)
        else {
            val r = Math.toRadians(rot)
            val dx = o.x(cos(r), sin(r)); val dy = o.y(cos(r), sin(r))
            text(bag, Xf.ID, x, y, h, Math.toDegrees(atan2(dy, dx)), s, (a - 1) % 3, 3 - (a - 1) / 3, 1.0, ew, line)
        }
    }

    /** Un texto en [bag], con su punto y su giro pasados por [o]. */
    private fun text(bag: Bag, o: Xf, x: Double, y: Double, h: Double, rot: Double, s: String, ha: Int, va: Int, wf: Double = 1.0, span: Double = 0.0, line: Float = 1.6f) =
        text(bag, o, x, y, h, rot, s, ha, va, entLayer(), color(), wf, span, line)

    private fun insert(bag: Bag) {
        val name = str(2).ifBlank { throw Bad() }
        val sx = num(41, 1.0).takeIf { it != 0.0 } ?: 1.0
        val sy = num(42, 1.0).takeIf { it != 0.0 } ?: 1.0
        val xf = extrusion().after(Xf.move(num(10, 0.0), num(20, 0.0))).after(Xf.rot(num(50, 0.0)))
        if (!blockRoom(bag, 1)) return
        bag.inserts += RawInsert(name, xf, int(70, 1).coerceIn(1, 10_000), int(71, 1).coerceIn(1, 10_000), num(44, 0.0), num(45, 0.0), sx, sy,
            entLayer(), color(), est, elts,
            if (acc3 == null) null else insert3(bag, num(210, 0.0), num(220, 0.0), num(230, 1.0), num(10, 0.0), num(20, 0.0), alt(30),
                num(50, 0.0), if (has(43)) alt(43) else 1.0))
    }

    // ---------- lectura de los pares en orden ----------
    private fun need(code: Int): Double { if (cur >= n || codes[cur] != code) throw Bad(); return fin(nums[cur++]) }
    private fun opt(code: Int) { if (cur < n && codes[cur] == code) cur++ }

    /**
     * HATCH (0.24.0): sus caminos de borde (polilínea con «bulge» o bordes sueltos: líneas, arcos, elipses y splines) se juntan,
     * uno por camino, y van a [hatchInto] con el relleno sólido (70 = 1, o degradado: 450 = 1) o con las líneas de su patrón.
     * Los puntos de todos los bordes juntos tienen tope ([MAX_HATCH_POINTS]): un sombreado armado a propósito (miles de círculos
     * enteros, de 720 puntos cada uno) no llena la memoria; si pasa del tope se rechaza entero (dañado), sin dibujar nada a medias.
     */
    private fun hatch(bag: Bag) {
        val i91 = idx(91)
        if (i91 < 0) return
        val paths = nums[i91].toInt()
        cur = i91 + 1
        val o = extrusion(num(30, 0.0))
        val lay = entLayer(); val col = color()
        val loops = ArrayList<DoubleArray>()
        val cap = minOf(lim.maxVertices, MAX_HATCH_POINTS)
        var held = 0
        for (pth in 0 until paths) {
            while (cur < n && codes[cur] != 92) cur++
            if (cur >= n) break
            val flags = nums[cur++].toInt()
            tmp.clear()
            if (flags and 2 != 0) {
                val hasB = if (cur < n && codes[cur] == 72) nums[cur++].toInt() != 0 else false
                val closed = if (cur < n && codes[cur] == 73) nums[cur++].toInt() != 0 else true
                val cnt = need(93).toInt()
                val xs = DArr(); val bs = DArr()
                for (k in 0 until cnt) {
                    xs.add(need(10)); xs.add(need(20))
                    bs.add(if (hasB && cur < n && codes[cur] == 42) fin(nums[cur++]) else 0.0)
                }
                bulgeLoop(xs, bs, closed, cap - held)
            } else {
                val edges = need(93).toInt()
                for (k in 0 until edges) {
                    when (need(72).toInt()) {
                        1 -> { val x1 = need(10); val y1 = need(20); val x2 = need(11); val y2 = need(21); edgePt(x1, y1); tmp.add(x2); tmp.add(y2) }
                        2 -> {
                            val cx = need(10); val cy = need(20); val r = need(40); val a0 = Math.toRadians(need(50) % 360.0); val a1 = Math.toRadians(need(51) % 360.0)
                            val ccw = if (cur < n && codes[cur] == 73) nums[cur++].toInt() != 0 else true
                            val sw = sweep(a0, a1)
                            if (ccw) arcInto(cx, cy, r, a0, sw) else arcInto(cx, cy, r, -a0, -sw)
                        }
                        3 -> {
                            val cx = need(10); val cy = need(20); val mx = need(11); val my = need(21); val ra = need(40)
                            val a0 = Math.toRadians(need(50) % 360.0); val a1 = Math.toRadians(need(51) % 360.0)
                            val ccw = if (cur < n && codes[cur] == 73) nums[cur++].toInt() != 0 else true
                            val sw = sweep(a0, a1)
                            val t0 = if (ccw) a0 else -a0
                            val s = if (ccw) sw else -sw
                            val m = segments(hypot(mx, my), abs(s))
                            for (q in 0..m) { val t = t0 + s * q / m; val px = cx + cos(t) * mx - sin(t) * my * ra; val py = cy + cos(t) * my + sin(t) * mx * ra; if (q == 0) edgePt(px, py) else { tmp.add(px); tmp.add(py) } }
                        }
                        4 -> {
                            // Spline del borde: se usan sus puntos de control (o de ajuste).
                            need(94); opt(73); opt(74)
                            val nk = need(95).toInt(); val ncp = need(96).toInt()
                            repeat(nk) { need(40) }
                            for (q in 0 until ncp) { val x = need(10); val y = need(20); if (q == 0) edgePt(x, y) else { tmp.add(x); tmp.add(y) }; opt(42) }
                            if (cur < n && codes[cur] == 97) { val nf = nums[cur++].toInt(); repeat(nf) { need(11); need(21) } }
                            if (cur < n && codes[cur] == 12) { cur += 2 }
                            if (cur < n && codes[cur] == 13) { cur += 2 }
                        }
                        else -> throw Bad()
                    }
                    if (held + tmp.n / 2 > cap) throw Bad()
                }
            }
            if (tmp.n >= 4) { loops += tmp.a.copyOf(tmp.n); held += tmp.n / 2 }
            // Objetos de origen del contorno (97 y sus 330).
            // Solo los 330 que de verdad siguen: un 97 dañado (miles de millones) no puede dar vueltas en falso (auditoría 2026-12-14, hallazgo 5).
            if (cur < n && codes[cur] == 97) { var left = nums[cur++].toLong(); while (left-- > 0 && cur < n && codes[cur] == 330) cur++ }
        }
        val solid = int(70, 0) == 1 || int(450, 0) == 1
        val pattern = if (solid) emptyList() else patternLines()
        spy?.hatch(loops, solid, pattern)
        hatchInto(bag, loops, solid, pattern, o, lay, col, est, elts)
    }

    /** El borde de una polilínea con «bulge» a [tmp] (como [polyFrom], sin dibujarlo); más de [room] puntos: [Bad]. */
    private fun bulgeLoop(xs: DArr, bs: DArr, closed: Boolean, room: Int) {
        tmp.clear()
        val m = xs.n / 2
        if (m < 2) return
        tmp.add(xs.a[0]); tmp.add(xs.a[1])
        val segs = if (closed) m else m - 1
        for (s in 0 until segs) {
            val j = (s + 1) % m
            bulgeTo(xs.a[2 * s], xs.a[2 * s + 1], xs.a[2 * j], xs.a[2 * j + 1], bs.a[s])
            if (tmp.n / 2 > room) throw Bad()
        }
    }

    /**
     * Las líneas del patrón del sombreado (78 y, de cada una, 53 ángulo, 43/44 punto base, 45/46 desplazamiento, 79 y sus 49 los
     * trazos), ya con su escala y su giro como vienen. Si algo no cuadra, ninguna (quedan los bordes).
     */
    private fun patternLines(): List<PatLine> {
        while (cur < n && codes[cur] != 78) cur++
        if (cur >= n) return emptyList()
        val count = nums[cur++].let { if (it.isFinite()) it.toInt() else 0 }
        if (count <= 0 || count > (n - cur) / 5) return emptyList()
        val out = ArrayList<PatLine>(count)
        return try {
            repeat(count) {
                val a = need(53); val bx = need(43); val by = need(44); val ox = need(45); val oy = need(46)
                val nd = if (cur < n && codes[cur] == 79) need(79).toInt() else 0
                if (nd < 0 || nd > n - cur) throw Bad()
                val d = DoubleArray(nd) { need(49) }
                out += PatLine(a, bx, by, ox, oy, d)
            }
            out
        } catch (e: Bad) { emptyList() }
    }

    // ---------- WIPEOUT, notas con flecha, MLINE, MESH, líneas sin fin (0.24.0) ----------
    /**
     * WIPEOUT (tapa de fondo): su borde de recorte (71: 1 rectángulo por dos esquinas, 2 polígono; los 14/24) va en el espacio de la
     * imagen: en píxeles, con el (0, 0) en el centro del píxel de arriba a la izquierda y la Y hacia abajo; la imagen mide 13 × 23
     * píxeles (1 × 1 en las tapas). Al dibujo: 10 + U·(x + ½) + V·(alto − ½ − y), con U (11) y V (12) el lado de un píxel en el
     * mundo. Sin borde, la imagen entera. Falso si le faltan datos o no queda nada.
     */
    private fun wipeout(bag: Bag, flags: Int = LineStyle.WIPEOUT or LineStyle.FILL or LineStyle.NOLINE): Boolean {
        if (!has(10) || !has(11) || !has(12)) return false
        val ox = num(10); val oy = num(20); val ux = num(11); val uy = num(21); val vx = num(12); val vy = num(22)
        val w = num(13, 1.0); val h = num(23, 1.0)
        val pts = DArr()
        for (i in 0 until n) if (codes[i] == 14) { pts.add(fin(nums[i])); pts.add(fin(nums[nextOf(i, 24)])) }
        return wipeoutInto(bag, ox, oy, ux, uy, vx, vy, w, h, pts, entLayer(), color(), est, elts, flags)
    }

    /**
     * MULTILEADER (nota con flecha): con foto guardada, la foto; si no trae o no dibuja nada, lo suyo: las líneas de cada directriz
     * hasta su último punto, el «dogleg», la flecha (triángulo relleno en la punta, del tamaño del contexto), el texto (MTEXT del
     * contexto) o el bloque (como un INSERT; se busca por su manejador). Falso si no queda nada.
     */
    private fun mleader(bag: Bag): Boolean {
        if (photoLen > 0 || photoBad) {
            val m = mark(bag)
            // Foto dañada: se cuenta como dañada (como en las demás) y se dibuja la nota por su cuenta.
            val got = try { photoTo(bag, "MULTILEADER") } catch (e: Bad) { damaged++; 0 }
                catch (e: CancellationException) { throw e } catch (e: RuntimeException) { damaged++; 0 }
            if (got > 0) return true
            rollback(bag, m)
        }
        val lay = entLayer(); val col = color()
        // 0: la nota; 1: su contexto (CONTEXT_DATA{); 2: una directriz (LEADER{); 3: una línea de la directriz (LEADER_LINE{).
        var sect = 0
        var scale = 1.0; var arrow = Double.NaN; var txt: String? = null; var hasText = -1
        var tx = Double.NaN; var ty = Double.NaN; var tdx = Double.NaN; var tdy = Double.NaN; var trot = 0.0; var th = Double.NaN; var tatt = 1
        var tcol = Double.NaN; var wide = 0.0; var space = 1.0
        var hasBlock = -1; var bh = ""; var bx = Double.NaN; var by = Double.NaN; var bsx = 1.0; var bsy = 1.0; var brot = 0.0; var bcol = Double.NaN
        var lineType = 1; var lcol = Double.NaN; var ltH = ""; var lw = Int.MIN_VALUE; var landing = 1; var dogleg = 1; var mainDog = Double.NaN
        var arrowH = ""; var mainArrow = Double.NaN; var content = -1; var mainTcol = Double.NaN; var mainBh = ""; var mainBcol = Double.NaN
        val leaders = ArrayList<MlLeader>()
        var ld = MlLeader(); var ln = DArr(0)
        for (i in 0 until n) {
            val c = codes[i]; val v = nums[i]; val s = strs[i]?.trim() ?: ""
            when (sect) {
                0 -> when (c) {
                    300 -> if (s.startsWith("CONTEXT_DATA")) sect = 1
                    170 -> if (v.isFinite()) lineType = v.toInt()
                    91 -> lcol = v
                    341 -> ltH = s
                    171 -> if (v.isFinite()) lw = v.toInt()
                    290 -> if (v.isFinite()) landing = v.toInt()
                    291 -> if (v.isFinite()) dogleg = v.toInt()
                    41 -> mainDog = v
                    342 -> arrowH = s
                    42 -> mainArrow = v
                    172 -> if (v.isFinite()) content = v.toInt()
                    92 -> mainTcol = v
                    344 -> mainBh = s
                    93 -> mainBcol = v
                }
                1 -> when (c) {
                    302 -> if (s.startsWith("LEADER{")) { ld = MlLeader(); leaders += ld; sect = 2 }
                    301 -> sect = 0
                    40 -> if (v.isFinite() && v > 0) scale = v
                    140 -> arrow = v
                    41 -> th = v
                    290 -> if (v.isFinite()) hasText = v.toInt()
                    304 -> txt = strs[i]
                    12 -> tx = v
                    22 -> ty = v
                    13 -> tdx = v
                    23 -> tdy = v
                    42 -> trot = v
                    43 -> if (v.isFinite()) wide = v
                    45 -> if (v.isFinite()) space = v
                    90 -> tcol = v
                    171 -> if (v.isFinite()) tatt = v.toInt()
                    296 -> if (v.isFinite()) hasBlock = v.toInt()
                    341 -> bh = s
                    15 -> bx = v
                    25 -> by = v
                    16 -> bsx = v
                    26 -> bsy = v
                    46 -> brot = v
                    93 -> bcol = v
                }
                2 -> when (c) {
                    304 -> if (s.startsWith("LEADER_LINE{")) { ln = DArr(16); ld.lines += ln; sect = 3 }
                    303 -> sect = 1
                    10 -> ld.lx = v
                    20 -> ld.ly = v
                    290 -> ld.hasLast = v
                    11 -> ld.dx = v
                    21 -> ld.dy = v
                    40 -> ld.len = v
                }
                3 -> when (c) {
                    305 -> sect = 2
                    10 -> { ln.add(fin(v)); ln.add(fin(nums[nextOf(i, 20)])) }
                }
            }
        }
        val m = MLead()
        m.scale = scale; m.arrow = arrow; m.txt = txt; m.hasText = hasText != 0; m.tx = tx; m.ty = ty
        m.rot = if (tdx.isFinite() && tdy.isFinite() && hypot(tdx, tdy) > 1e-12) atan2(tdy, tdx) else trot
        m.th = th; m.att = tatt; m.tcol = mlColor(if (tcol.isFinite()) tcol else mainTcol, col)
        m.hasBlock = hasBlock == 1; m.block = blockByHandle[bh.uppercase()] ?: blockByHandle[mainBh.uppercase()]
        m.bx = bx; m.by = by; m.bsx = bsx; m.bsy = bsy; m.brot = brot; m.bcol = mlColor(if (bcol.isFinite()) bcol else mainBcol, col)
        m.lineType = lineType; m.lcol = mlColor(lcol, col); m.lt = mlLt(ltH)
        m.lw = if (lw == Int.MIN_VALUE || lw == -2) LineStyle.lw(est) else lwCode(lw)
        m.width = wide; m.space = space; m.landing = landing != 0; m.dogleg = dogleg != 0; m.mainDog = mainDog; m.mainArrow = mainArrow; m.content = content
        m.noArrow = blockByHandle[arrowH.uppercase()]?.trim()?.uppercase() == "_NONE"
        m.leaders += leaders
        return mleadInto(bag, m, lay, col, est, elts)
    }

    /** Un color de las notas con flecha (32 bits; el byte alto dice cómo): por capa, por bloque (el de la nota), RGB o ACI. */
    private fun mlColor(v: Double, ent: Int): Int {
        if (!v.isFinite()) return ent
        val c = v.toLong().toInt()
        return when ((c ushr 24) and 0xFF) {
            0xC0 -> BYLAYER
            0xC2 -> Aci.own(c and 0xFFFFFF)
            0xC3 -> (c and 0xFF).let { if (it in 1..255) Aci.rgb(it) else ent }
            else -> ent
        }
    }

    /** El tipo de línea de las directrices por su manejador; «por bloque» o sin él, el de la nota. */
    private fun mlLt(h: String): Int {
        val code = if (h.isBlank()) null else ltByHandle[h.uppercase()]
        return if (code == null || code == LT_BYBLOCK) LineStyle.lt(est) else code
    }

    /** Cuánto había en [b] (para quitar lo que dibujó una foto que no sirvió). */
    private class Mark(val xy: Int, val polys: Int, val pts: Int, val texts: Int, val inserts: Int)
    private fun mark(b: Bag) = Mark(b.xy.n, b.layer.n, b.play.n, b.texts.size, b.inserts.size)
    private fun rollback(b: Bag, m: Mark) {
        b.xy.n = m.xy; b.start.n = m.polys + 1; b.layer.n = m.polys; b.color.n = m.polys; b.style.n = m.polys; b.lts.n = m.polys
        b.pxy.n = 2 * m.pts; b.play.n = m.pts; b.pcol.n = m.pts
        while (b.texts.size > m.texts) b.texts.removeAt(b.texts.size - 1)
        while (b.inserts.size > m.inserts) b.inserts.removeAt(b.inserts.size - 1)
    }

    /**
     * MLINE: cada elemento por sus vértices (el vértice más la dirección del inglete por el primer parámetro del elemento), cerrada
     * con 71 & 2. Los demás parámetros de un tramo son sus cortes, medidos desde el comienzo del elemento en ese tramo: dónde empieza
     * a dibujarse, dónde para, dónde vuelve a empezar…; el último que empieza llega al vértice siguiente. Falso si no queda nada.
     */
    private fun mline(bag: Bag): Boolean {
        val ne = int(73, 0)
        if (ne < 1 || ne > MAX_MLINE_ELEMENTS) throw Bad()
        cur = idx(11)
        if (cur < 0) return false
        val v = DArr(); val mit = DArr()
        val p0 = DArr()                        // el primer parámetro de cada vértice y elemento
        val cutAt = IArr(); val cuts = DArr()  // los demás: de cutAt[k] a cutAt[k + 1] en cuts
        cutAt.add(0)
        while (cur < n && codes[cur] == 11) {
            v.add(need(11)); v.add(need(21)); opt(31)
            need(12); need(22); opt(32)
            mit.add(need(13)); mit.add(need(23)); opt(33)
            for (e in 0 until ne) {
                val np = need(74).toInt()
                if (np < 0 || np > n - cur) throw Bad()
                p0.add(if (np > 0) need(41) else 0.0)
                for (q in 1 until np) cuts.add(need(41))
                cutAt.add(cuts.n)
                val nf = need(75).toInt()
                if (nf < 0 || nf > n - cur) throw Bad()
                repeat(nf) { need(42) }
            }
        }
        val nv = v.n / 2
        if (nv < 2) return false
        val closed = int(71, 0) and 2 != 0
        val lay = entLayer(); val col = color()
        val before = bag.layer.n
        fun flushRun() { if (tmp.n >= 4) addPoly(bag, Xf.ID, lay, col, est, elts); tmp.clear() }
        fun piece(ax: Double, ay: Double, bx: Double, by: Double) {
            if (tmp.n >= 2 && (tmp.a[tmp.n - 2] != ax || tmp.a[tmp.n - 1] != ay)) flushRun()
            if (tmp.n == 0) { tmp.add(ax); tmp.add(ay) }
            tmp.add(bx); tmp.add(by)
        }
        for (e in 0 until ne) {
            tmp.clear()
            val segs = if (closed) nv else nv - 1
            for (s in 0 until segs) {
                val j = (s + 1) % nv
                val x0 = v.a[2 * s] + mit.a[2 * s] * p0.a[s * ne + e]; val y0 = v.a[2 * s + 1] + mit.a[2 * s + 1] * p0.a[s * ne + e]
                val x1 = v.a[2 * j] + mit.a[2 * j] * p0.a[j * ne + e]; val y1 = v.a[2 * j + 1] + mit.a[2 * j + 1] * p0.a[j * ne + e]
                val c0 = cutAt.a[s * ne + e]; val c1 = cutAt.a[s * ne + e + 1]
                val len = hypot(x1 - x0, y1 - y0)
                if (!hasCuts(cuts, c0, c1) || !(len > 1e-12)) { piece(x0, y0, x1, y1); continue }
                val ux = (x1 - x0) / len; val uy = (y1 - y0) / len
                var k = c0
                while (k < c1) {
                    val a = cuts.a[k].coerceIn(0.0, len); val b = if (k + 1 < c1) cuts.a[k + 1].coerceIn(0.0, len) else len
                    if (b > a) piece(if (a == 0.0) x0 else x0 + ux * a, if (a == 0.0) y0 else y0 + uy * a,
                        if (b == len) x1 else x0 + ux * b, if (b == len) y1 else y0 + uy * b)
                    k += 2
                }
            }
            flushRun()
        }
        return bag.layer.n > before
    }

    /** Si los parámetros de un tramo cortan el elemento: sin ninguno o con solo un 0 va entero; en desorden, también entero. */
    private fun hasCuts(c: DArr, from: Int, to: Int): Boolean {
        if (to - from == 0 || (to - from == 1 && c.a[from] <= 0.0)) return false
        for (k in from + 1 until to) if (c.a[k] < c.a[k - 1]) return false
        return true
    }

    /** MESH (malla de subdivisión): las aristas de su malla de base (sin suavizar), sin repetir. Falso si no trae vértices. */
    private fun meshEnt(bag: Bag): Boolean {
        var i = 0
        while (i < n - 1 && !(codes[i] == 92 && codes[i + 1] == 10)) i++
        if (i >= n - 1) return false
        val nv = nums[i].toInt()
        cur = i + 1
        if (nv <= 0 || nv > (n - cur) / 2) throw Bad()
        val xy = DArr(2 * nv)
        val zs = DArr(0)
        repeat(nv) {
            xy.add(need(10)); xy.add(need(20))
            if (acc3 != null) zs.add(if (cur < n && codes[cur] == 30) nums[cur] else 0.0)
            opt(30)
        }
        val e = LArr()
        var faceFrom = -1; var faceTo = -1
        if (cur < n && codes[cur] == 93) {
            val size = need(93).toInt()
            if (size < 0 || size > n - cur) throw Bad()
            faceFrom = cur; faceTo = cur + size; cur = faceTo
        }
        // Las aristas que trae (94); si no trae, las de sus caras (cada cara: cuántos vértices y cuáles).
        if (cur < n && codes[cur] == 94) {
            val ne = need(94).toInt()
            if (ne < 0 || ne > (n - cur) / 2) throw Bad()
            repeat(ne) { edge(e, need(90).toInt(), need(90).toInt(), nv) }
        }
        if (e.n == 0 && faceFrom >= 0) {
            var j = faceFrom
            while (j < faceTo) {
                if (codes[j] != 90) throw Bad()
                val k = fin(nums[j]).toInt()
                if (k < 0 || j + 1 + k > faceTo) throw Bad()
                for (q in 0 until k) {
                    if (codes[j + 1 + q] != 90) throw Bad()
                    edge(e, fin(nums[j + 1 + q]).toInt(), fin(nums[j + 1 + (q + 1) % k]).toInt(), nv)
                }
                j += 1 + k
            }
        }
        val before = bag.layer.n
        drawEdges(bag, xy, e, Xf.ID, entLayer(), color(), est, elts)
        if (acc3 != null && faceFrom >= 0) meshFaces3(bag, xy, zs, faceFrom, faceTo)
        return bag.layer.n > before
    }

    /** Las caras de un MESH (pares [from] a [to]: cuántos vértices y cuáles), en abanico; al primer número que no cuadra se deja ahí. */
    private fun meshFaces3(bag: Bag, xy: DArr, zs: DArr, from: Int, to: Int) {
        val lay = entLayer(); val col = color()
        fun v(j: Int) = if (codes[j] == 90 && nums[j].isFinite()) nums[j].toInt() else -1
        var j = from
        while (j < to) {
            val k = v(j)
            if (k < 0 || k > to - j - 1) return
            for (q in 2 until k) face3(bag, lay, col, xy, zs, v(j + 1), v(j + q), v(j + q + 1))
            j += 1 + k
        }
    }

    /** XLINE (sin fin) y RAY (semirrecta): del espacio modelo, a [ray]; dentro de un bloque o sin sus puntos, falso (no se muestra). */
    private fun rayEnt(t: String, bag: Bag): Boolean {
        if (!has(10) || !has(11)) return false
        return ray(bag, num(10), num(20), num(11), num(21), t == "XLINE", entLayer(), color(), est, elts)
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
        /** Lo que se dibujaba antes de la 0.24.0: se cuenta al leerlo (aunque esté dañado). */
        val OLD = setOf("LINE", "POINT", "CIRCLE", "ARC", "ELLIPSE", "LWPOLYLINE", "POLYLINE", "SPLINE", "TEXT", "MTEXT", "ATTRIB",
            "INSERT", "DIMENSION", "SOLID", "TRACE", "3DFACE", "LEADER", "HATCH")
        /** Lo que se dibuja desde la 0.24.0: se cuenta si sale algo; si no, «no se muestra». */
        val NEW = setOf("WIPEOUT", "MULTILEADER", "MLEADER", "MLINE", "MESH", "XLINE", "RAY", "IMAGE", "TOLERANCE")
        val HANDLED = OLD + NEW
        /** Lo que se dibuja con su foto guardada si la trae y, si no, por su cuenta. */
        val PHOTO_FIRST = setOf("MULTILEADER", "MLEADER", "IMAGE", "TOLERANCE")
        /** Lo que puede ser el borde de una ventana de una hoja (0.27.0). */
        val CLIPPERS = setOf("LWPOLYLINE", "CIRCLE", "ELLIPSE", "SPLINE")
        /** La foto guardada más grande que se lee (más: dañada). */
        const val MAX_PHOTO = 32 shl 20
        /** Puntos de los bordes de un sombreado, todos sus caminos juntos (16 MB): más, se rechaza (ver [hatch]). */
        const val MAX_HATCH_POINTS = 1_000_000
        /** Elementos de una MLINE (AutoCAD no pasa de 16). */
        const val MAX_MLINE_ELEMENTS = 16
        /** Manejadores de bloques y tipos de línea que se recuerdan. */
        const val MAX_HANDLES = 200_000
        val SEQ = setOf("VERTEX", "SEQEND")
        /** Lo que no se avisa si no se dibuja: definiciones de atributos y ventanas de las presentaciones (van aparte, ver [entity]). */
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
