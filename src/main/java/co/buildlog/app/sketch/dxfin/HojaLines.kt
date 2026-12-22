package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.Box
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.View2D
import kotlin.math.max
import kotlin.math.min

/** Lo que recibe el dibujo de una hoja (0.27.0): lo de un plano y, además, el borde de cada ventana y los textos. */
interface HojaSink : PlanSink {
    /** Desde aquí solo se pinta dentro del polígono [xy] (x, y… en la pantalla); nulo: en todo el lienzo. */
    fun clip(xy: FloatArray?)
    /** Los textos de [d] (dibujado con [lines]) que se ven con la vista [v] y puestos con [fit], de las capas [visible]. */
    fun texts(d: DxfDrawing, lines: PlanLines, v: View2D, fit: Fit, visible: BooleanArray)
}

/**
 * Dibuja una hoja [h] del plano [d] (0.27.0) como sale impresa: por cada ventana, el espacio modelo a su escala, con su giro y sin las capas
 * que tiene congeladas; encima, lo dibujado en el papel. [model]: las líneas del plano, ya preparadas (son las mismas de la pantalla).
 */
class HojaLines(private val d: DxfDrawing, val h: PlanHoja, private val model: PlanLines) {
    private val paper = PlanLines.of(h.paper)
    val box: Box? = h.box()

    /** La vista [v] pasa del papel a la pantalla de [w] × [hh]. [visible]: las capas que se ven. [cancelled]: se deja a medias. */
    fun draw(v: View2D, w: Float, hh: Float, visible: BooleanArray, sink: HojaSink, cancelled: () -> Boolean = { false }) {
        for (a in h.views) {
            if (!a.on || cancelled()) continue
            val c = FloatArray(a.clip.size)
            var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
            for (k in 0 until c.size / 2) {
                val p = P(a.clip[2 * k], a.clip[2 * k + 1])
                c[2 * k] = v.sx(p); c[2 * k + 1] = v.sy(p)
                x0 = min(x0, c[2 * k]); x1 = max(x1, c[2 * k]); y0 = min(y0, c[2 * k + 1]); y1 = max(y1, c[2 * k + 1])
            }
            x0 = max(x0, 0f); y0 = max(y0, 0f); x1 = min(x1, w); y1 = min(y1, hh)
            if (!(x1 - x0 > 1f) || !(y1 - y0 > 1f)) continue
            val vis = if (a.frozen.isEmpty()) visible else visible.copyOf().also { for (l in a.frozen) if (l in it.indices) it[l] = false }
            sink.clip(c)
            // Los trazos se miden en el papel, no en el terreno (PSLTSCALE = 1, lo de fábrica).
            model.draw(v, a.fit, x0, y0, x1, y1, vis, sink, 1 / a.fit.scale)
            sink.texts(d, model, v, a.fit, vis)
            sink.clip(null)
        }
        if (cancelled()) return
        paper.draw(v, Fit.ID, w, hh, visible, sink)
        sink.texts(h.paper, paper, v, Fit.ID, visible)
    }
}
