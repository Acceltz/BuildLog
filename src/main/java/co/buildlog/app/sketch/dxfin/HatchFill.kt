package co.buildlog.app.sketch.dxfin

/**
 * Una línea del patrón de un sombreado (0.24.0), ya con la escala y el giro del sombreado (como vienen en el DXF y el DWG):
 * [angle] en grados, por el punto ([bx], [by]); las paralelas se repiten cada ([ox], [oy]); [dashes] como [LineType.dashes]
 * (vacío = continua).
 */
internal class PatLine(val angle: Double, val bx: Double, val by: Double, val ox: Double, val oy: Double, val dashes: DoubleArray)

/**
 * Las líneas del patrón de un sombreado dentro de sus bordes.
 * TODO(0.24.0, tarea 1): implementar. Hasta entonces devuelve −1 (el sombreado queda con sus bordes, como antes).
 */
internal object HatchFill {
    /**
     * Las líneas de [pattern] dentro de los bordes [loops] (x, y… de cada uno, cerrados o no; par-impar: un borde dentro de otro es
     * una isla), entregadas tramo por tramo a [out] (x0, y0, x1, y1). Devuelve cuántos tramos salieron, o −1 si pasarían de [max]
     * (entonces no entrega nada) o si no se puede.
     */
    fun lines(loops: List<DoubleArray>, pattern: List<PatLine>, max: Int, out: (Double, Double, Double, Double) -> Unit): Int = -1
}
