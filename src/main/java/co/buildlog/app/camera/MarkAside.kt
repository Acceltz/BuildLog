package co.buildlog.app.camera

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.min

/**
 * Piezas aparte de la marca (etapa 7, pedido del usuario: «el mapa es un icono aparte que complementa la marquilla, así como la
 * cruz de vientos»): el minimapa y la rosa de los vientos van en su propia esquina de la foto, una encima de la otra, sin entrar
 * al recuadro de la marca. La esquina es la del otro lado de la marca a lo ancho (en su mismo lado a lo alto); si ahí se montan
 * sobre la marca, la siguiente que quede libre ([corner]).
 */
object MarkAside {
    /** Lado del minimapa como pieza aparte, en porcentaje del lado corto de la foto. */
    const val MAP_PCT = 19f
    /** La rosa de los vientos, en proporción al minimapa. */
    const val ROSE_K = 0.62f
    private const val MARGIN_PCT = 2.5f

    fun draw(cv: Canvas, d: MarkDesign, ml: MarkLines, l: Float, t: Float, w: Float, h: Float, mark: RectF?) {
        val map = MarkDraw.mapFor(d, ml)
        val head = ml.heading?.takeIf { d.rose && it.isFinite() }
        if (map == null && head == null) return
        val u = min(w, h) / 100f
        val ms = MAP_PCT * u
        val rs = ms * ROSE_K
        val gap = 1.2f * u
        val pw = if (map != null) ms else rs
        val ph = (if (map != null) ms else 0f) + (if (head != null) rs else 0f) + (if (map != null && head != null) gap else 0f)
        val m = MARGIN_PCT * u
        val box = mark?.let { floatArrayOf(it.left - l, it.top - t, it.right - l, it.bottom - t) }
        val (x, y, top) = corner(w, h, box, pw, ph, m)
        cv.save(); cv.translate(l, t)
        // La rosa queda hacia el borde de la foto (arriba si la pieza está arriba).
        var cy = y
        val roseFirst = top
        fun rose() { if (head != null) { drawRose(cv, x + (pw - rs) / 2f, cy, rs, head); cy += rs + gap } }
        fun mapNow() { if (map != null) { MarkDraw.drawMap(cv, d, map, x, cy, ms, 1.5f * u); cy += ms + gap } }
        if (roseFirst) { rose(); mapNow() } else { mapNow(); rose() }
        cv.restore()
    }

    /**
     * Dónde va una pieza de [pw] × [ph] en una foto de [w] × [h] con la marca en [mark] (izquierda, arriba, derecha, abajo; nula =
     * sin marca), a [m] del borde. Devuelve x, y y si quedó arriba. Orden: del otro lado de la marca a lo ancho y en su mismo lado a
     * lo alto; luego el otro lado a lo alto; luego las esquinas del lado de la marca. Si todas se montan, la primera.
     */
    fun corner(w: Float, h: Float, mark: FloatArray?, pw: Float, ph: Float, m: Float): Triple<Float, Float, Boolean> {
        val mcx = mark?.let { (it[0] + it[2]) / 2f } ?: 0f
        val mcy = mark?.let { (it[1] + it[3]) / 2f } ?: h
        val right = mcx < w / 2f
        val bottom = mcy >= h / 2f
        val order = listOf(right to bottom, right to !bottom, !right to !bottom, !right to bottom)
        fun at(r: Boolean, b: Boolean) = Triple(if (r) w - m - pw else m, if (b) h - m - ph else m, !b)
        fun free(p: Triple<Float, Float, Boolean>) = mark == null ||
            p.first + pw <= mark[0] || p.first >= mark[2] || p.second + ph <= mark[1] || p.second >= mark[3]
        return order.map { (r, b) -> at(r, b) }.firstOrNull(::free) ?: at(order[0].first, order[0].second)
    }

    /** Rosa de los vientos de lado [s] en (x, y): el norte (rojo, con la N) apunta al norte de la foto según el rumbo [head]. */
    private fun drawRose(cv: Canvas, x: Float, y: Float, s: Float, head: Double) {
        val c = s / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        cv.save(); cv.translate(x + c, y + c)
        p.color = Color.argb(140, 0, 0, 0)
        cv.drawCircle(0f, 0f, c, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.025f; p.color = Color.argb(220, 255, 255, 255)
        cv.drawCircle(0f, 0f, c * 0.94f, p)
        p.style = Paint.Style.FILL
        // El norte de la foto está [head] grados a la izquierda de «arriba».
        cv.rotate(-head.toFloat())
        val r = c * 0.78f; val k = c * 0.16f
        fun arm(deg: Float, len: Float, color: Int) {
            cv.save(); cv.rotate(deg)
            p.color = color
            cv.drawPath(Path().apply { moveTo(0f, -len); lineTo(k, 0f); lineTo(-k, 0f); close() }, p)
            cv.restore()
        }
        for (a in listOf(45f, 135f, 225f, 315f)) arm(a, r * 0.55f, Color.argb(200, 220, 220, 220))
        arm(90f, r, Color.WHITE); arm(180f, r, Color.WHITE); arm(270f, r, Color.WHITE)
        arm(0f, r * 0.68f, Color.rgb(229, 57, 53))
        // La N, centrada justo encima de la punta roja (dentro del círculo).
        p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER; p.textSize = s * 0.2f; p.typeface = Typeface.DEFAULT_BOLD
        cv.drawText("N", 0f, -r * 0.88f + p.textSize * 0.36f, p)
        cv.restore()
    }
}
