package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.Box
import co.buildlog.app.sketch.P

/*
 * Lo que sale de leer un DXF recibido (tarea 1.9, etapa A): solo el espacio modelo, en coordenadas del dibujo (las unidades del
 * DXF), ya «desarmado» en polilíneas, puntos y textos. Todo va en arreglos de números (no un objeto por vértice) para que un
 * plano de cientos de miles de entidades quepa en la memoria de un teléfono de gama baja.
 */

/** Por qué no se pudo leer el archivo, dicho para el usuario (DWG, DXF binario, no es un DXF…). */
class DxfError(message: String) : Exception(message)

/**
 * Topes contra planos enormes: tamaño del archivo, entidades (ya con los bloques desarmados), vértices, textos y niveles de
 * bloques dentro de bloques. Al pasarse se deja de guardar y se avisa qué quedó por fuera; nunca se cierra la app.
 */
data class DxfLimits(
    val maxBytes: Long = 200L * 1024 * 1024,
    val maxEntities: Int = 300_000,
    val maxVertices: Int = 2_500_000,
    val maxTexts: Int = 60_000,
    val maxDepth: Int = 8,
    /** Carpeta para lo que no cabe en la memoria (los objetos de un DWG grande); nula = lo que no cabe se rechaza con un aviso. */
    val spill: java.io.File? = null,
    /** Guardar también el dibujo de cada bloque del archivo ([DxfDrawing.blocks]), para traerlos a la biblioteca (0.19.0). */
    val blocks: Boolean = false,
    /** Guardar también lo que tiene altura ([DxfDrawing.three]), para «Ver en 3D» (0.26.0). */
    val three: Boolean = false,
) {
    companion object {
        /**
         * Los topes de este teléfono (etapa 7, pedido del usuario: «permíteme abrir un plano de cualquier tamaño»): el archivo no tiene
         * tope propio (lo pone el espacio libre: hasta 8 GB) y lo que se dibuja crece con la memoria que Android le da a la app: los
         * topes de fábrica con 256 MB, el doble con 512 MB, hasta cuatro veces. [spill]: ver arriba.
         */
        fun forDevice(spill: java.io.File?, heap: Long = Runtime.getRuntime().maxMemory()): DxfLimits {
            val k = (heap.toDouble() / (256L shl 20)).coerceIn(1.0, 4.0)
            val d = DxfLimits()
            return DxfLimits(maxBytes = 8L shl 30, maxEntities = (d.maxEntities * k).toInt(), maxVertices = (d.maxVertices * k).toInt(),
                maxTexts = (d.maxTexts * k).toInt(), spill = spill)
        }
    }
}

/** Una capa del plano: [rgb] es el color de la capa (0xRRGGBB); [off] apagada y [frozen] congelada en el archivo; [count] cuántas cosas tiene. */
class DxfLayer(val name: String, val rgb: Int, val off: Boolean, val frozen: Boolean) {
    var count = 0
        internal set
    /** Se ve al abrir el plano: ni apagada ni congelada. */
    val visible get() = !off && !frozen
}

/**
 * Polilíneas: los vértices de todas en [xy] (x, y, x, y…); la i-ésima va del vértice [start] [i] al [start] [i+1]. Una cerrada repite el primero.
 * [styles] (0.24.0): el estilo de cada una ([LineStyle]: tipo de línea, grosor y si es relleno o tapa de fondo); nulo = todas continuas.
 */
class Polys(val xy: DoubleArray, val start: IntArray, val layer: IntArray, val rgb: IntArray, val count: Int, val styles: IntArray? = null,
            /** El ancho de cada una en unidades del dibujo (0.27.0: la polilínea con ancho de AutoCAD); 0 = una línea; nulo = ninguna tiene. */
            val wide: FloatArray? = null) {
    fun wide(i: Int) = wide?.get(i) ?: 0f
    fun style(i: Int) = styles?.get(i) ?: LineStyle.DEFAULT
    val vertices get() = start[count]
    fun size(i: Int) = start[i + 1] - start[i]
    fun x(i: Int, k: Int) = xy[2 * (start[i] + k)]
    fun y(i: Int, k: Int) = xy[2 * (start[i] + k) + 1]
    fun pts(i: Int): List<P> = (0 until size(i)).map { P(x(i, it), y(i, it)) }
}

/** Puntos sueltos (entidad POINT). */
class Pts(val xy: DoubleArray, val layer: IntArray, val rgb: IntArray, val count: Int) {
    fun at(i: Int) = P(xy[2 * i], xy[2 * i + 1])
}

/**
 * Un texto (TEXT, MTEXT o atributo), ya sin códigos de formato; varias líneas van separadas por «\n». [h]: alto de la letra;
 * [rot]: giro en grados contra el reloj; [ha]: 0 izquierda, 1 centro, 2 derecha; [va]: 0 línea base, 1 abajo, 2 medio, 3 arriba.
 */
class DxfText(val x: Double, val y: Double, val h: Double, val rot: Double, val s: String, val layer: Int, val rgb: Int, val ha: Int = 0, val va: Int = 0,
              /** Cuántas polilíneas del plano van antes que este texto (0.24.0: una tapa de fondo posterior lo tapa). */
              val order: Int = Int.MAX_VALUE,
              /** Lo ancho de la letra respecto a la normal (0.27.0). */
              val wf: Float = 1f,
              /** Lo que mide su renglón más largo en unidades del dibujo, si el archivo lo dice (0.27.0; 0 = no se sabe): se ajusta a eso. */
              val span: Double = 0.0,
              /** De un renglón al siguiente, en altos de letra (0.27.0; [MTEXT_LINE] por el factor de la nota en las notas de AutoCAD). */
              val line: Float = 1.6f) {
    /** El mismo, con [order] polilíneas antes. */
    internal fun after(order: Int) = DxfText(x, y, h, rot, s, layer, rgb, ha, va, order, wf, span, line)
    /** Cuántos renglones tiene. */
    @JvmField val rows = s.count { it == '\n' } + 1
    /** Lo ancho que hay que dibujarla para que mida [span] (lo mide quien la dibuja, una vez). */
    @JvmField @Volatile var scaleX = 0f

    companion object {
        const val MTEXT_LINE = 5f / 3
        /** Lo de un renglón a otro con el factor [f] de la nota (los que no cuadran: 1). */
        fun line(f: Double) = MTEXT_LINE * (if (f.isFinite() && f in 0.25..4.0) f.toFloat() else 1f)
    }
}

/**
 * Un tipo de línea ya con su escala (0.24.0): [dashes] en unidades del dibujo, positivo = trazo, negativo = hueco, 0 = punto.
 * [length]: lo que mide el patrón completo.
 */
class LineType(val name: String, val dashes: DoubleArray) {
    val length = dashes.sumOf { kotlin.math.abs(it) }
}

/**
 * El estilo de una polilínea en un Int (0.24.0): tipo de línea en los bits 0-15 (0 = continua; k = [DxfDrawing.linetypes] [k − 1]),
 * grosor en los bits 16-23 (centésimas de milímetro, 0 a 211) y marcas en los bits 24-31.
 */
object LineStyle {
    /** Es parte de un relleno: se pinta por dentro (sombreado sólido, SOLID, polígono relleno de una foto guardada). */
    const val FILL = 1 shl 24
    /** Se une al relleno de la polilínea anterior (las islas de un sombreado van juntas, par-impar). */
    const val JOIN = 1 shl 25
    /** Tapa de fondo (WIPEOUT): se pinta con el color del fondo y tapa lo que va antes. */
    const val WIPEOUT = 1 shl 26
    /** No se dibuja su borde (el borde de un sombreado o de una tapa). */
    const val NOLINE = 1 shl 27
    /**
     * Tramo del patrón de un sombreado (0.24.0, revisión final): se pinta con el color de los rellenos, el imán no lo toma y no va a
     * «Traer bloques». Con [NOLINE] es el borde de un sombreado con patrón, que no se ve mientras se ve su patrón.
     */
    const val PATTERN = 1 shl 28
    const val FLAGS = -0x1000000 // 0xFF000000
    /** Grosor por defecto: 0,25 mm (el LWDEFAULT de AutoCAD). */
    const val LW_DEFAULT = 25
    fun of(lt: Int, lw: Int, flags: Int = 0) = (lt and 0xFFFF) or ((lw and 0xFF) shl 16) or (flags and FLAGS)
    fun lt(s: Int) = s and 0xFFFF
    fun lw(s: Int) = (s ushr 16) and 0xFF
    fun has(s: Int, flag: Int) = s and flag != 0
    /** Continua, grosor por defecto, sin marcas. */
    val DEFAULT = of(0, LW_DEFAULT)
}

/**
 * El objeto GEODATA (dónde está el dibujo en la Tierra): [type] 1 cuadrícula local, 2 proyectada, 3 geográfica; [design] el
 * punto en el dibujo y [reference] el mismo punto en el sistema ([xml], de Autodesk); [unitScale] unidades del dibujo a las del
 * sistema; [north] la dirección del norte en el dibujo.
 */
class DxfGeo(val type: Int, val design: P, val reference: P, val unitScale: Double, val units: Int, val north: P, val xml: String)

/**
 * Datos del archivo y de la lectura. [counts]: entidades leídas por tipo (las del archivo, sin contar lo que sale de los
 * bloques); [skipped]: las que no se dibujan, por tipo; [paperSpace]: las de las presentaciones (no van); [damaged]: entidades o
 * renglones dañados que se saltaron; [leftOut]: entidades que quedaron por fuera por un tope ([limit] dice cuál);
 * [truncated]: el archivo se acabó antes de tiempo; [warnings]: avisos para el usuario; [xrefs]: nombres de las referencias
 * externas que no vienen dentro del archivo (0.20.0); [missingBlocks]: nombres de los bloques que se usan
 * y no vienen en el archivo; [missingMore] y [xrefsMore]: cuántos bloques y referencias externas más no se nombran por el tope;
 * [readMs]: lo que tardó
 * la lectura.
 */
class DxfInfo(
    val version: String,
    val charset: String,
    val insUnits: Int,
    val extMin: P?,
    val extMax: P?,
    val counts: Map<String, Int>,
    val skipped: Map<String, Int>,
    val paperSpace: Int,
    val damaged: Int,
    val leftOut: Int,
    val limit: String?,
    val truncated: Boolean,
    val warnings: List<String>,
    val xrefs: List<String> = emptyList(),
    val missingBlocks: List<String> = emptyList(),
    val missingMore: Int = 0,
    val xrefsMore: Int = 0,
    val readMs: Long = 0,
    /** Cuántas hojas se pueden ver (0.27.0): si hay, lo de las presentaciones ya no es algo que falte. */
    val sheets: Int = 0,
)

/** El plano leído. */
class DxfDrawing(val layers: List<DxfLayer>, val lines: Polys, val points: Pts, val texts: List<DxfText>, val info: DxfInfo, val geo: DxfGeo?,
                 /** Con [DxfLimits.blocks]: los bloques con nombre del archivo (sin los anónimos ni las referencias externas). */
                 val blocks: List<FileBlock> = emptyList(),
                 /** Los tipos de línea que usan las polilíneas ([LineStyle.lt]), ya con su escala (0.24.0). */
                 val linetypes: List<LineType> = emptyList(),
                 /** Dónde va cada referencia externa que no viene en el archivo (0.24.0): para pegarle otro plano ([PlanXref]). */
                 val xrefUses: List<XrefUse> = emptyList(),
                 /**
                  * Los datos de un LandXML (0.25.0): ejes con perfiles y secciones, superficies, tuberías… El dibujo de arriba sale de ellos
                  * ([co.buildlog.app.sketch.landxml.LandDrawing]); nulo en un DXF o un DWG. Recortar o pegar planos no los cambia.
                  */
                 val land: co.buildlog.app.sketch.landxml.LandData? = null,
                 /** Con [DxfLimits.three]: las caras y las líneas con su altura (0.26.0); nulo si no se pidió. */
                 val three: Plan3? = null,
                 /** Las imágenes pegadas que vienen dentro del archivo (0.27.0). */
                 val pics: List<PlanPic> = emptyList(),
                 /** Sus hojas (las presentaciones de AutoCAD), en su orden (0.27.0). */
                 val sheets: List<PlanHoja> = emptyList()) {
    /** El tipo de línea de un estilo, o nulo si es continua. */
    fun linetype(style: Int): LineType? = LineStyle.lt(style).let { if (it == 0) null else linetypes.getOrNull(it - 1) }
    val isEmpty get() = lines.count == 0 && points.count == 0 && texts.isEmpty() && pics.isEmpty()

    /**
     * El plano que no tiene nada en el espacio modelo (0.27.0): lo que trae su primera hoja con algo, para que se pueda abrir; los
     * demás, tal cual. Sin sus referencias externas: pegar una mezclaría el terreno con las medidas del papel (0.27.1).
     * shortcut: si ese plano llega después a la app con el mismo nombre, se pega solo al reabrir y hay que ubicarlo otra vez; guardar en la
     * base que se abrió como hoja, si a alguien le pasa.
     */
    fun orSheet(): DxfDrawing {
        if (!isEmpty) return this
        val h = sheets.firstOrNull { !it.paper.isEmpty } ?: return this
        val p = h.paper
        val i = info
        val ls = layers.map { DxfLayer(it.name, it.rgb, it.off, it.frozen) }
        for (k in 0 until p.lines.count) ls[p.lines.layer[k]].count++
        for (k in 0 until p.points.count) ls[p.points.layer[k]].count++
        for (t in p.texts) ls[t.layer].count++
        for (g in p.pics) ls[g.layer].count++
        return DxfDrawing(ls, p.lines, p.points, p.texts, DxfInfo(i.version, i.charset, i.insUnits, null, null, i.counts, i.skipped, i.paperSpace, i.damaged, i.leftOut,
            i.limit ?: if (h.cut) "La hoja es muy grande: se muestra una parte." else null, i.truncated, i.warnings + "El plano no tiene nada en el espacio modelo: se muestra su hoja «${h.name}».", i.xrefs, i.missingBlocks,
            i.missingMore, i.xrefsMore, i.readMs, i.sheets), null, blocks, p.linetypes, emptyList(), land, three, p.pics,
            // Sus ventanas miran un espacio modelo vacío.
            sheets.map { PlanHoja(it.name, it.paper, emptyList(), it.cut) })
    }

    /** Rectángulo de todo lo dibujado (nulo si no hay nada). */
    fun box(): Box? {
        var x0 = Double.MAX_VALUE; var y0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var y1 = -Double.MAX_VALUE
        fun add(x: Double, y: Double) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
        for (k in 0 until lines.vertices) add(lines.xy[2 * k], lines.xy[2 * k + 1])
        for (k in 0 until points.count) add(points.xy[2 * k], points.xy[2 * k + 1])
        for (t in texts) add(t.x, t.y)
        for (g in pics) { add(g.ox, g.oy); add(g.ox + g.ux, g.oy + g.uy); add(g.ox + g.vx, g.oy + g.vy); add(g.ox + g.ux + g.vx, g.oy + g.uy + g.vy) }
        return if (x0 > x1) null else Box(x0, y0, x1, y1)
    }
}

/**
 * Una inserción de una referencia externa (0.24.0): [key] su nombre corto ([PlanXref.key]), [shown] como se nombra en «Lo que el
 * plano no muestra», [a] a [f] cómo pasa su dibujo al de este plano (x' = a·x + b·y + e, y' = c·x + d·y + f) y [layer] la capa
 * de la inserción (la capa «0» del plano pegado va en ella).
 */
class XrefUse(val key: String, val shown: String, val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double,
              val layer: Int)

/**
 * Un bloque del archivo (0.19.0, para la biblioteca de bloques propios): sus líneas (x, y, x, y…) y textos con el punto base en
 * (0, 0), en las unidades del dibujo; los bloques de adentro ya van desarmados.
 */
class FileBlock(val name: String, val lines: List<DoubleArray>, val texts: List<DxfText>) {
    val vertices get() = lines.sumOf { it.size / 2 }
}

/**
 * Una hoja del plano (0.27.0; una presentación de AutoCAD): lo dibujado en el papel ([paper]: rótulo, notas, tablas; con las mismas
 * capas del plano) y sus ventanas [views], por las que se ve el espacio modelo. [cut]: no cupo todo.
 */
class PlanHoja(val name: String, val paper: DxfDrawing, val views: List<HojaVista>, val cut: Boolean = false) {
    /**
     * Rectángulo de la hoja: lo dibujado en el papel y sus ventanas. Algo suelto tan lejos que la dejaría de un punto (más de [FAR] veces) no
     * cuenta (0.27.1).
     */
    fun box(): Box? {
        val views = viewsBox()
        val all = paper.box()?.let { if (views == null) it else it.union(views) } ?: return views
        val seed = views ?: PlanPlace.robustBox(paper)?.let { Box(it[0], it[1], it[2], it[3]) } ?: return all
        fun size(b: Box) = maxOf(b.w, b.h)
        if (!(size(seed) > 0) || size(all) <= FAR * size(seed)) return all
        // De lo que seguro es la hoja hacia afuera: lo que queda a menos de tres anchos de lo que ya va, también es la hoja.
        val parts = parts()
        var b = seed
        repeat(50) {
            val g = b.grow(3 * size(b))
            val n = parts.fold(b) { a, p -> if (p.x1 < g.x0 || p.x0 > g.x1 || p.y1 < g.y0 || p.y0 > g.y1) a else a.union(p) }
            if (n == b) return if (size(all) > FAR * size(b)) b else all
            b = n
        }
        return all
    }

    /** El rectángulo de cada cosa del papel. */
    private fun parts(): List<Box> {
        val o = ArrayList<Box>()
        val l = paper.lines
        for (i in 0 until l.count) {
            var b: Box? = null
            for (k in 0 until l.size(i)) { val x = l.x(i, k); val y = l.y(i, k); val p = Box(x, y, x, y); b = b?.union(p) ?: p }
            b?.let { o += it }
        }
        for (k in 0 until paper.points.count) paper.points.at(k).let { o += Box(it.x, it.y, it.x, it.y) }
        for (t in paper.texts) o += Box(t.x, t.y, t.x, t.y)
        for (g in paper.pics) o += Box(g.ox, g.oy, g.ox, g.oy).union(Box(g.ox + g.ux + g.vx, g.oy + g.uy + g.vy, g.ox + g.ux + g.vx, g.oy + g.uy + g.vy))
        return o
    }

    private fun viewsBox(): Box? {
        var b: Box? = null
        for (v in views) if (v.on) for (k in 0 until v.clip.size / 2) {
            val x = v.clip[2 * k]; val y = v.clip[2 * k + 1]
            b = b?.union(Box(x, y, x, y)) ?: Box(x, y, x, y)
        }
        return b
    }

    private companion object { const val FAR = 200 }
}

/**
 * Una ventana de una hoja (0.27.0; VIEWPORT): [clip] su borde en el papel (x, y…), [fit] cómo pasa el espacio modelo al papel (escala
 * y giro) y [frozen] las capas congeladas solo en ella. [on]: está encendida y mira el plano desde arriba (una vista 3D no se dibuja).
 */
class HojaVista(val clip: DoubleArray, val fit: Fit, val frozen: IntArray, val on: Boolean)
