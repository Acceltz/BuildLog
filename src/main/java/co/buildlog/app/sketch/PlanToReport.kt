package co.buildlog.app.sketch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import co.buildlog.app.ReportE
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.PlanLines
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** «Al informe» del plano (0.23): a qué informes abiertos puede ir una medida o el plano emitido. Sin Android: `MedidaInformeTest`. */
object ToReport {
    /**
     * Los informes abiertos a los que puede ir: los del proyecto del plano ([gid], [co.buildlog.app.ui.OpenReports.of]); un plano sin
     * proyecto puede ir a cualquier informe abierto (el más nuevo primero).
     */
    fun candidates(reports: List<ReportE>, gid: Long?): List<ReportE> =
        if (gid != null) co.buildlog.app.ui.OpenReports.of(reports, gid)
        else reports.filter { !it.closed && it.deletedAt == 0L }.sortedByDescending { it.createdAt }
}

/** Una pregunta de «¿A qué informe va…?» pendiente: los informes abiertos, qué va («la medida», «el plano») y qué hacer con el escogido. */
class ReportAsk(val open: List<ReportE>, val what: String, val run: (ReportE) -> Unit)

/** El plano recibido como se ve ahora, para pintarlo en la imagen de una medida. */
class PlanPaint(val lines: PlanLines?, val texts: PlanTextsWorld?, val fit: Fit, val visible: BooleanArray, val alpha: Float, val gray: Boolean)

/**
 * La imagen de la vista de ahora con la medida (0.23, «Al informe» de Medir): el fondo (el mapa si se ve y se consigue, si no el papel
 * o el negro), el plano recibido, lo dibujado y la figura medida con su resultado. Sin la cuadrícula ni los botones.
 */
object PlanShot {
    /** Lo más largo de la imagen (px): de sobra para el informe y liviano en un teléfono de 2 GB. */
    const val MAX = 1800

    /** El fondo de papel del editor (como [SketchEditor]). */
    private const val PAPER = 0xFFF7F6F0.toInt()
    private const val FIGURE = 0xFFE65100.toInt()

    /**
     * Pinta la vista [v] (ya a la escala de la imagen de [w]×[h] px; [dp] = px por dp en la imagen). [map]: la foto del mapa y las
     * esquinas de su área en ella; [mapDst]: esas esquinas en la imagen. [figure]: la figura medida ([closed]: un área); [circle]: el
     * círculo de «Radio»; [label] en [labelAt]: lo que mide.
     */
    fun render(w: Int, h: Int, v: View2D, dp: Float, dark: Boolean, map: Pair<Bitmap, FloatArray>?, mapDst: FloatArray?, plan: PlanPaint?,
               prims: List<Prim>, figure: List<P>, closed: Boolean, circle: Pair<P, Double>?, label: String, labelAt: P?): Bitmap {
        val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(if (dark) android.graphics.Color.BLACK else PAPER)
        if (map != null && mapDst != null) {
            val m = Matrix()
            if (m.setPolyToPoly(map.second, 0, mapDst, 0, 4)) cv.drawBitmap(map.first, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        if (plan != null) drawPlan(cv, w, h, v, dp, dark, plan)
        SketchDraw.draw(cv, prims, v, dp, dark = dark)
        drawFigure(cv, v, dp, figure, closed, circle)
        if (label.isNotBlank() && labelAt != null) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 20 * dp; typeface = Typeface.DEFAULT_BOLD }
            val x = v.sx(labelAt); val y = v.sy(labelAt) + 7 * dp
            p.style = Paint.Style.STROKE; p.strokeWidth = 5 * dp; p.color = android.graphics.Color.WHITE
            cv.drawText(label, x, y, p)
            p.style = Paint.Style.FILL; p.color = 0xFFBF360C.toInt()
            cv.drawText(label, x, y, p)
        }
        if (map != null) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10 * dp; color = 0xFF424242.toInt() }
            val tw = p.measureText(SketchMapStyle.CREDIT)
            val bg = Paint().apply { color = 0xCCFFFFFF.toInt() }
            cv.drawRect(w - tw - 8 * dp, h - 16 * dp, w.toFloat(), h.toFloat(), bg)
            cv.drawText(SketchMapStyle.CREDIT, w - tw - 4 * dp, h - 4 * dp, p)
        }
        return bmp
    }

    /** Las líneas y los textos del plano recibido (como [PlanOverlay]: a lo sumo 400 textos, los que se alcanzan a leer). */
    private fun drawPlan(cv: Canvas, w: Int, h: Int, v: View2D, dp: Float, dark: Boolean, pl: PlanPaint) {
        val a = (pl.alpha * 255).toInt().coerceIn(0, 255)
        fun col(rgb: Int) = (if (pl.gray) 0x8A8A8A else planColor(rgb, dark)) or (a shl 24)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; strokeWidth = 1.2f * dp }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 5 * dp }
        pl.lines?.draw(v, pl.fit, w.toFloat(), h.toFloat(), pl.visible,
            { rgb, pts, n -> line.color = col(rgb); cv.drawLines(pts, 0, n, line) },
            { rgb, pts, n -> dot.color = col(rgb); cv.drawPoints(pts, 0, n, dot) })
        val tw = pl.texts ?: return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val ppm = v.ppm
        var drawn = 0
        for (i in tw.x.indices) {
            val t = tw.t[i]
            if (t.layer !in pl.visible.indices || !pl.visible[t.layer]) continue
            val px = (tw.h[i] * ppm).toFloat()
            if (px < 2.2f * dp || px > 400f) continue
            val p = P(tw.x[i], tw.y[i])
            val sx = v.sx(p); val sy = v.sy(p)
            val reach = px * (minOf(t.s.length, 60) + 2)
            if (sx < -reach || sy < -reach || sx > w + reach || sy > h + reach) continue
            paint.textSize = px / 0.7f
            paint.color = col(tw.rgb[i])
            paint.textAlign = when (t.ha) { 1 -> Paint.Align.CENTER; 2 -> Paint.Align.RIGHT; else -> Paint.Align.LEFT }
            val lines = t.s.split('\n')
            val lh = px * 1.6f
            val total = (lines.size - 1) * lh
            val y0 = when (t.va) { 3 -> px; 2 -> px - (px + total) / 2; 1 -> -total; else -> 0f }
            cv.save()
            cv.rotate(v.screenDeg(tw.rot[i]), sx, sy)
            for ((k, s) in lines.withIndex()) cv.drawText(s, sx, sy + y0 + k * lh, paint)
            cv.restore()
            if (++drawn >= 400) break
        }
    }

    /** La figura medida: naranja, rellena si es un área, con sus puntos en blanco. */
    private fun drawFigure(cv: Canvas, v: View2D, dp: Float, figure: List<P>, closed: Boolean, circle: Pair<P, Double>?) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (closed && figure.size >= 4) {
            val path = android.graphics.Path()
            figure.forEachIndexed { i, q -> if (i == 0) path.moveTo(v.sx(q), v.sy(q)) else path.lineTo(v.sx(q), v.sy(q)) }
            path.close()
            p.style = Paint.Style.FILL; p.color = 0x44E65100
            cv.drawPath(path, p)
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * dp; p.color = FIGURE
        if (circle != null) cv.drawCircle(v.sx(circle.first), v.sy(circle.first), (circle.second * v.ppm).toFloat(), p)
        for (i in 1 until figure.size) v.clip(figure[i - 1], figure[i])?.let { (a, b) -> cv.drawLine(v.sx(a), v.sy(a), v.sx(b), v.sy(b), p) }
        for (q in figure) {
            if (v.persp && v.w(q) < View2D.MIN_W) continue
            p.style = Paint.Style.FILL; p.color = android.graphics.Color.WHITE
            cv.drawCircle(v.sx(q), v.sy(q), 5 * dp, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2f * dp; p.color = FIGURE
            cv.drawCircle(v.sx(q), v.sy(q), 5 * dp, p)
        }
    }

    /**
     * La imagen de la vista de [ed] con la medida, en un PNG temporal (en cache/medidas; lo borra [co.buildlog.app.MainVm.addPhotos]
     * al terminar). Lo de la pantalla se toma aquí (llamar en el hilo de la pantalla); el mapa (si se ve, sin inclinar y se consigue)
     * y el dibujo, fuera de él.
     */
    suspend fun measureFile(ctx: Context, ed: Ed, plan: PlanState, bg: SketchPrefs.Bg, figure: List<P>, closed: Boolean,
                            circle: Pair<P, Double>?, label: String, labelAt: P?): File {
        val sw = max(ed.size.width, 1); val sh = max(ed.size.height, 1)
        val k = minOf(1.0, MAX.toDouble() / max(sw, sh))
        val w = (sw * k).roundToInt().coerceAtLeast(1); val h = (sh * k).roundToInt().coerceAtLeast(1)
        val v0 = ed.view
        val v = if (k < 1.0) v0.zoomedAt(0f, 0f, k, 0f, 0f) else v0
        val dp = (ed.dp * k).toFloat()
        val s = ed.shown
        val prims = ed.prims()
        val dark = bg == SketchPrefs.Bg.DARK
        val base = s.base
        val d = plan.shown ?: plan.drawing
        val paint = if (base == null || d == null || plan.missing) null else PlanPaint(plan.lines, plan.texts, base.fit,
            BooleanArray(d.layers.size) { base.visible(d.layers[it].name, d.layers[it].visible) }, base.alpha, plan.gray)
        // El mapa solo de frente (sin inclinar) y con «Fondo: mapa».
        var map: Pair<Bitmap, FloatArray>? = null
        var dst: FloatArray? = null
        if (bg == SketchPrefs.Bg.MAP && s.geo && !v.persp) {
            val cs = listOf(v.world(0f, 0f), v.world(w.toFloat(), 0f), v.world(w.toFloat(), h.toFloat()), v.world(0f, h.toFloat()))
            val area = Box(cs.minOf { it.x }, cs.minOf { it.y }, cs.maxOf { it.x }, cs.maxOf { it.y })
            // Salir del editor a mitad de la foto del mapa cancela todo: la medida no llega al informe.
            map = try { PlanImage.mapAt(ctx, s, area, w.toDouble()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            if (map != null) dst = listOf(P(area.x0, area.y0), P(area.x1, area.y0), P(area.x1, area.y1), P(area.x0, area.y1))
                .flatMap { listOf(v.sx(it), v.sy(it)) }.toFloatArray()
        }
        return withContext(Dispatchers.Default) {
            val bmp = try { render(w, h, v, dp, dark, map, dst, paint, prims, figure, closed, circle, label, labelAt) } finally { map?.first?.recycle() }
            withContext(Dispatchers.IO) {
                val dir = File(ctx.cacheDir, "medidas").apply { mkdirs() }
                val now = System.currentTimeMillis()
                // Las de antes que no alcanzaron a entrar al informe (la app se cerró): no se acumulan.
                dir.listFiles()?.filter { it.lastModified() < now - 86_400_000L }?.forEach { it.delete() }
                val f = File(dir, "medida-$now.png")
                try { f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { bmp.recycle() }
                f
            }
        }
    }
}
