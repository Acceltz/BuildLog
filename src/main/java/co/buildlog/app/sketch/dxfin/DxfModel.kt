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

/** Polilíneas: los vértices de todas en [xy] (x, y, x, y…); la i-ésima va del vértice [start] [i] al [start] [i+1]. Una cerrada repite el primero. */
class Polys(val xy: DoubleArray, val start: IntArray, val layer: IntArray, val rgb: IntArray, val count: Int) {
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
class DxfText(val x: Double, val y: Double, val h: Double, val rot: Double, val s: String, val layer: Int, val rgb: Int, val ha: Int = 0, val va: Int = 0)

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
)

/** El plano leído. */
class DxfDrawing(val layers: List<DxfLayer>, val lines: Polys, val points: Pts, val texts: List<DxfText>, val info: DxfInfo, val geo: DxfGeo?,
                 /** Con [DxfLimits.blocks]: los bloques con nombre del archivo (sin los anónimos ni las referencias externas). */
                 val blocks: List<FileBlock> = emptyList()) {
    val isEmpty get() = lines.count == 0 && points.count == 0 && texts.isEmpty()

    /** Rectángulo de todo lo dibujado (nulo si no hay nada). */
    fun box(): Box? {
        var x0 = Double.MAX_VALUE; var y0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var y1 = -Double.MAX_VALUE
        fun add(x: Double, y: Double) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
        for (k in 0 until lines.vertices) add(lines.xy[2 * k], lines.xy[2 * k + 1])
        for (k in 0 until points.count) add(points.xy[2 * k], points.xy[2 * k + 1])
        for (t in texts) add(t.x, t.y)
        return if (x0 > x1) null else Box(x0, y0, x1, y1)
    }
}

/**
 * Un bloque del archivo (0.19.0, para la biblioteca de bloques propios): sus líneas (x, y, x, y…) y textos con el punto base en
 * (0, 0), en las unidades del dibujo; los bloques de adentro ya van desarmados.
 */
class FileBlock(val name: String, val lines: List<DoubleArray>, val texts: List<DxfText>) {
    val vertices get() = lines.sumOf { it.size / 2 }
}
