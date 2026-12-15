package co.buildlog.app.sketch

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import co.buildlog.app.sketch.dxfin.PlanSink

/**
 * Pinta el plano recibido en un Canvas de Android (0.24.0), igual en la pantalla, en la tarjeta de Planos y en la imagen del
 * informe: cada línea con su grosor, los rellenos (sombreados sólidos, SOLID, polígonos rellenos de la foto guardada) y las tapas
 * de fondo con el color del fondo. [base]: el ancho de una línea fina (px); [dotWidth]: el de un punto suelto; [col]: el color en
 * la pantalla (con su transparencia) de un color del plano; [wipe]: el color del fondo, para las tapas.
 */
class PlanCanvas(var base: Float, var dotWidth: Float, var col: (Int) -> Int, var wipe: Int) : PlanSink {
    /** El lienzo de este cuadro. */
    var cv: Canvas? = null
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()

    /** El ancho en la pantalla de un grosor del plano: hasta 0,25 mm, una línea fina; más grueso, en proporción (hasta 4 veces). */
    fun width(lw: Int): Float = base * (lw / 25f).coerceIn(1f, 4f)

    override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) {
        val c = cv ?: return
        line.color = col(rgb); line.strokeWidth = width(lw)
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
        fill.color = if (wipe) this.wipe else col(rgb)
        c.drawPath(path, fill)
    }
}
