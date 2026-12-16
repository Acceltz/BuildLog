package co.buildlog.app.sketch

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import co.buildlog.app.sketch.dxfin.Aci
import co.buildlog.app.sketch.dxfin.PlanSink
import kotlin.math.roundToInt

/**
 * Pinta el plano recibido en un Canvas de Android (0.24.0), igual en la pantalla, en la tarjeta de Planos y en la imagen del
 * informe: cada línea con su grosor, los rellenos (sombreados sólidos, SOLID, polígonos rellenos de la foto guardada) y las tapas
 * de fondo con el color del fondo. [base]: el ancho de una línea fina (px); [dotWidth]: el de un punto suelto; [col]: el color en
 * la pantalla (con su transparencia) de un color del plano; [wipe]: el color del fondo, para las tapas.
 *
 * Revisión final: los rellenos y los patrones de sombreado van con [PlanColors.area] (un gris claro sigue claro; con el color de
 * las líneas salía casi negro), los rellenos más transparentes que las líneas, y los de un color, de una vez ([fills]).
 */
class PlanCanvas(var base: Float, var dotWidth: Float, var col: (Int) -> Int, var wipe: Int) : PlanSink {
    /** El lienzo de este cuadro. */
    var cv: Canvas? = null
    /**
     * El color (con su transparencia) de los rellenos y los patrones; nulo: el de [PlanColors.area], que sale de [col] y del fondo
     * [wipe]. A los rellenos se les baja la transparencia ([PlanColors.FILL_ALPHA]).
     */
    var fillCol: ((Int) -> Int)? = null
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()

    /** El ancho en la pantalla de un grosor del plano: hasta 0,25 mm, una línea fina; más grueso, en proporción (hasta 4 veces). */
    fun width(lw: Int): Float = base * (lw / 25f).coerceIn(1f, 4f)

    private fun area(rgb: Int, solid: Boolean): Int {
        val own = fillCol ?: return PlanColors.area(rgb, col(rgb), wipe, solid)
        val c = own(rgb)
        return if (solid) PlanColors.faded(c) else c
    }

    override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) {
        val c = cv ?: return
        line.color = col(rgb); line.strokeWidth = width(lw)
        c.drawLines(pts, 0, n, line)
    }

    override fun pattern(rgb: Int, lw: Int, pts: FloatArray, n: Int) {
        val c = cv ?: return
        line.color = area(rgb, false); line.strokeWidth = width(lw)
        c.drawLines(pts, 0, n, line)
    }

    override fun points(rgb: Int, pts: FloatArray, n: Int) {
        val c = cv ?: return
        dot.color = col(rgb); dot.strokeWidth = dotWidth
        c.drawPoints(pts, 0, n, dot)
    }

    override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) {
        val c = cv ?: return
        path.rewind()
        path.fillType = Path.FillType.EVEN_ODD
        for (k in 0 until rings) {
            val s = ring[k]; val e = ring[k + 1]
            if (e - s < 3) continue
            path.moveTo(xy[2 * s], xy[2 * s + 1])
            for (j in s + 1 until e) path.lineTo(xy[2 * j], xy[2 * j + 1])
            path.close()
        }
        fill.color = if (wipe) this.wipe else area(rgb, true)
        c.drawPath(path, fill)
    }

    /** Rellenos sueltos de un color: todos en el mismo sentido y «WINDING», así dos que se montan no se anulan. */
    override fun fills(rgb: Int, xy: FloatArray, ring: IntArray, rings: Int) {
        val c = cv ?: return
        path.rewind()
        path.fillType = Path.FillType.WINDING
        for (k in 0 until rings) {
            val s = ring[k]; val e = ring[k + 1]
            if (e - s < 3) continue
            if (PlanColors.area2(xy, s, e) >= 0f) {
                path.moveTo(xy[2 * s], xy[2 * s + 1])
                for (j in s + 1 until e) path.lineTo(xy[2 * j], xy[2 * j + 1])
            } else {
                path.moveTo(xy[2 * (e - 1)], xy[2 * (e - 1) + 1])
                for (j in e - 2 downTo s) path.lineTo(xy[2 * j], xy[2 * j + 1])
            }
            path.close()
        }
        fill.color = area(rgb, true)
        c.drawPath(path, fill)
    }
}

/** Los colores de los rellenos y los patrones del plano recibido (revisión final), sin Android para probarlos en el PC. */
internal object PlanColors {
    /** Cuánto se ve un relleno respecto a sus líneas: el mapa y las líneas que tiene debajo se siguen leyendo. */
    const val FILL_ALPHA = 0.5f

    /**
     * El color (con su transparencia) de un relleno ([solid]) o de un tramo de patrón del color [rgb] del plano, sobre el fondo [bg]
     * (claro o negro), si las líneas de ese color van de [line] (con su transparencia). Con los colores de siempre ([Aci.onMap] o
     * [Aci.onDark]) va [Aci.fill]: los claros siguen claros y solo el blanco (o el negro sobre el negro) toma el de las líneas. Con
     * otros (el plano en gris), el de las líneas.
     */
    fun area(rgb: Int, line: Int, bg: Int, solid: Boolean): Int {
        val r = bg shr 16 and 255; val g = bg shr 8 and 255; val b = bg and 255
        val dark = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255 < 0.5
        val std = if (dark) Aci.onDark(rgb) else Aci.onMap(rgb)
        val c = (if ((line and 0xFFFFFF) == std) Aci.fill(rgb, dark) else line and 0xFFFFFF) or (line and -0x1000000)
        return if (solid) faded(c) else c
    }

    /** [c] con la transparencia de un relleno. */
    fun faded(c: Int): Int = (((c ushr 24) * FILL_ALPHA).roundToInt() shl 24) or (c and 0xFFFFFF)

    /** El doble del área con signo del anillo de [s] a [e] − 1 de [xy] (positiva contra el reloj en x hacia la derecha, y hacia arriba). */
    fun area2(xy: FloatArray, s: Int, e: Int): Float {
        var a = 0f
        for (j in s until e) {
            val k = if (j + 1 < e) j + 1 else s
            a += xy[2 * j] * xy[2 * k + 1] - xy[2 * k] * xy[2 * j + 1]
        }
        return a
    }
}
