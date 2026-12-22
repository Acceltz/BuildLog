package co.buildlog.app.sketch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import co.buildlog.app.sketch.dxfin.Aci
import co.buildlog.app.sketch.dxfin.DxfText
import co.buildlog.app.sketch.dxfin.PicData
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
    /** Los rellenos van macizos (0.27.0: una hoja, como sale impresa) y no traslúcidos. */
    override var solid = false
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()
    private val wide = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; strokeJoin = Paint.Join.MITER }
    private val image = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val from = FloatArray(8)

    /** El ancho en la pantalla de un grosor del plano: hasta 0,25 mm, una línea fina; más grueso, en proporción (hasta 4 veces). */
    fun width(lw: Int): Float = base * (lw / 25f).coerceIn(1f, 4f)

    private fun area(rgb: Int, solid: Boolean): Int {
        val own = fillCol ?: return PlanColors.area(rgb, col(rgb), wipe, solid && !this.solid)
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

    override fun wide(rgb: Int, px: Float, xy: FloatArray, n: Int, closed: Boolean) {
        val c = cv ?: return
        path.rewind()
        path.moveTo(xy[0], xy[1])
        for (k in 1 until n / 2) path.lineTo(xy[2 * k], xy[2 * k + 1])
        if (closed) path.close()
        wide.color = col(rgb); wide.strokeWidth = px
        c.drawPath(path, wide)
    }

    override fun pic(p: PicData, c: FloatArray) {
        val cv = cv ?: return
        val b = PlanPics.bitmap(p) ?: return
        val w = b.width.toFloat(); val h = b.height.toFloat()
        from[0] = 0f; from[1] = 0f; from[2] = w; from[3] = 0f; from[4] = w; from[5] = h; from[6] = 0f; from[7] = h
        if (!matrix.setPolyToPoly(from, 0, c, 0, 4)) return
        // Con la transparencia del plano.
        image.alpha = col(0xFFFFFF) ushr 24
        cv.drawBitmap(b, matrix, image)
    }

    override fun clip(xy: FloatArray?) {
        val c = cv ?: return
        if (xy == null) { c.restore(); return }
        c.save()
        path.rewind()
        for (k in 0 until xy.size / 2) if (k == 0) path.moveTo(xy[0], xy[1]) else path.lineTo(xy[2 * k], xy[2 * k + 1])
        path.close()
        c.clipPath(path)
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

/** Las imágenes pegadas del plano como las necesita Android (0.27.0): se arman la primera vez que se dibujan y sus puntos se sueltan. */
internal object PlanPics {
    fun bitmap(p: PicData): Bitmap? {
        (p.ready as? Bitmap)?.let { return it }
        return synchronized(p) {
            (p.ready as? Bitmap) ?: try {
                Bitmap.createBitmap(p.px, p.w, p.h, Bitmap.Config.ARGB_8888).also { p.ready = it; p.release() }
            } catch (e: OutOfMemoryError) { null }
        }
    }
}

/**
 * Los textos del plano en un Canvas (0.27.0: uno solo para el editor, las hojas y la imagen del informe): con lo ancho de su letra o
 * ajustados a lo que miden en AutoCAD ([DxfText.span]). Los que son muy pequeños para leerse van como una raya gris, como en AutoCAD: se
 * ve que ahí hay un texto.
 */
class PlanTexter {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var small = 0
    private var full = 0

    /** Otro cuadro: vuelven a caber [texts] textos y [bars] rayas. */
    fun start(texts: Int = 800, bars: Int = 2500) { full = texts; small = bars }

    /** Dibuja [t] en ([x], [y]), con letra de [px] píxeles de alto y girada [deg]. [min]: desde qué alto se lee. Falso: ya no caben más. */
    fun draw(cv: Canvas, t: DxfText, x: Float, y: Float, px: Float, deg: Float, color: Int, min: Float): Boolean {
        // Los que no caben, también como raya: ahí hay un texto (0.27.1: desaparecían).
        val raw = px < min || full <= 0
        if (raw && small <= 0) return full > 0
        val lines = t.s.split('\n')
        paint.textSize = px / 0.7f
        paint.color = color
        paint.textScaleX = 1f
        if (t.scaleX == 0f) {
            var k = t.wf
            if (t.span > 0) {
                // Se mide con letra grande: así no pesa el redondeo de la pequeña.
                paint.textSize = 100f
                val m = lines.maxOf { paint.measureText(it) } * 0.7f / 100f * t.h.toFloat()
                paint.textSize = px / 0.7f
                if (m > 0f) k = (t.span.toFloat() / m).coerceIn(0.35f, 2.5f)
            }
            t.scaleX = if (k.isFinite() && k > 0f) k else 1f
        }
        paint.textScaleX = t.scaleX
        val lh = px * t.line
        val total = (lines.size - 1) * lh
        val y0 = when (t.va) { 3 -> px; 2 -> px - (px + total) / 2; 1 -> -total; else -> 0f }
        cv.save()
        cv.rotate(deg, x, y)
        if (raw) {
            bar.color = (((color ushr 24) * 0.45f).toInt() shl 24) or (color and 0xFFFFFF)
            bar.strokeWidth = (px * 0.5f).coerceAtLeast(1f)
            for ((k, s) in lines.withIndex()) {
                val w = s.trim().length * px * 0.8f * t.scaleX
                val x0 = when (t.ha) { 1 -> x - w / 2; 2 -> x - w; else -> x }
                val yy = y + y0 + k * lh - px / 2
                if (w > 0f) cv.drawLine(x0, yy, x0 + w, yy, bar)
                if (--small <= 0) break
            }
        } else {
            paint.textAlign = when (t.ha) { 1 -> Paint.Align.CENTER; 2 -> Paint.Align.RIGHT; else -> Paint.Align.LEFT }
            for ((k, s) in lines.withIndex()) cv.drawText(s, x, y + y0 + k * lh, paint)
            full--
        }
        cv.restore()
        return true
    }

    companion object {
        /** Cuánto se aparta un texto de su punto, a lo sumo (para saber si se ve): [px] de alto. */
        fun reach(t: DxfText, px: Float): Float = px * (maxOf(minOf(t.s.length, 60) + 2f, if (t.h > 0) (t.span / t.h).toFloat() + 2f else 0f,
            // Una nota larga llega lejos hacia abajo.
            (t.rows + 1) * t.line))
        /** Más pequeño que esto (píxeles), ni la raya. */
        const val TINY = 1.4f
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
