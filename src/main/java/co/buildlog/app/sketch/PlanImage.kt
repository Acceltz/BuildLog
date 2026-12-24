package co.buildlog.app.sketch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import co.buildlog.app.hasInternet
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.snapshotter.MapSnapshotter
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.*

/** Web Mercator de MapLibre (teselas de 512 px), para poner el mapa debajo del plano. Sin Android: se prueba en el PC. */
object WebMerc {
    const val TILE = 512.0
    private const val R = 6378137.0

    fun x(lon: Double, z: Double) = (lon + 180) / 360 * TILE * 2.0.pow(z)
    fun y(lat: Double, z: Double): Double {
        val f = Math.toRadians(lat)
        return (1 - ln(tan(f) + 1 / cos(f)) / PI) / 2 * TILE * 2.0.pow(z)
    }

    /**
     * La foto del mapa que hace falta: centro, acercamiento, tamaño (px) y dónde caen en ella las cuatro esquinas del área del
     * dibujo ([corners]: abajo-izquierda, abajo-derecha, arriba-derecha, arriba-izquierda; x, y de cada una).
     */
    class Shot(val lat: Double, val lon: Double, val zoom: Double, val w: Int, val h: Int, val corners: FloatArray)

    /** Para que el área [area] (metros de [crs]) salga a unos [outW] px de ancho; la foto no pasa de [max] px de lado. */
    fun shot(crs: Crs, area: Box, outW: Double, max: Int = 2048): Shot {
        val c = Proj.inverse(crs, area.center.x, area.center.y)
        val ll = listOf(P(area.x0, area.y0), P(area.x1, area.y0), P(area.x1, area.y1), P(area.x0, area.y1)).map { Proj.inverse(crs, it.x, it.y) }
        val mpp = area.w / outW.coerceAtLeast(1.0)
        var z = log2(2 * PI * R * cos(Math.toRadians(c[0])) / (TILE * mpp)).coerceIn(1.0, 19.0)
        while (true) {
            val cx = x(c[1], z); val cy = y(c[0], z)
            val d = ll.map { (x(it[1], z) - cx) to (y(it[0], z) - cy) }
            val w = ceil(2 * d.maxOf { abs(it.first) } + 8).toInt()
            val h = ceil(2 * d.maxOf { abs(it.second) } + 8).toInt()
            val big = max(w, h).toDouble() / max
            if (big <= 1.0 || z <= 1.0) {
                val pts = FloatArray(8) { i -> val (dx, dy) = d[i / 2]; (if (i % 2 == 0) w / 2.0 + dx else h / 2.0 + dy).toFloat() }
                return Shot(c[0], c[1], z, w.coerceAtMost(max), h.coerceAtMost(max), pts)
            }
            z = (z - log2(big) - 0.01).coerceAtLeast(1.0)
        }
    }
}

/**
 * El plano para mandar (tarea 1.8): la hoja con el mapa de fondo (aclarado) en el área del dibujo, si el esquema está sobre el
 * mapa y hay mapa ([SketchMapStyle]), y encima el dibujo y la marquilla. En imagen PNG y en PDF (líneas y letras de verdad).
 */
object PlanImage {
    /** Qué tan claro queda el mapa (blanco encima, de 0 a 255): el dibujo debe leerse primero. */
    private const val FADE = 105

    /** La foto del mapa para el área del plano y sus esquinas; nula sin mapa, sin internet o si no llega en 25 s. */
    suspend fun map(ctx: Context, s: Sketch, plan: Plan, outW: Double): Pair<Bitmap, FloatArray>? = mapAt(ctx, s, plan.area, outW)

    /**
     * La foto del mapa para [area] (metros del sistema de [s]) a unos [outW] px de ancho, y dónde caen en ella las esquinas de [area]
     * (abajo-izq., abajo-der., arriba-der., arriba-izq.); nula sin mapa, sin internet o si no llega en 25 s. La usan la hoja del plano y
     * la imagen de una medida que va al informe (0.23).
     */
    suspend fun mapAt(ctx: Context, s: Sketch, area: Box, outW: Double): Pair<Bitmap, FloatArray>? {
        if (!s.geo) return null
        val online = hasInternet(ctx)
        val shot = WebMerc.shot(s.crs, area, outW)
        val at = LatLng(shot.lat, shot.lon)
        if (!SketchMapStyle.hasMap(ctx, online, at, shot.zoom)) return null
        return withContext(Dispatchers.Main) {
            withTimeoutOrNull(25_000) {
                suspendCancellableCoroutine { cont ->
                    MapLibre.getInstance(ctx)
                    val opts = MapSnapshotter.Options(shot.w, shot.h).withStyleBuilder(SketchMapStyle.builder(ctx, online, at, shot.zoom))
                        .withCameraPosition(CameraPosition.Builder().target(LatLng(shot.lat, shot.lon)).zoom(shot.zoom).build())
                        .withPixelRatio(1f).withLogo(false).withAttribution(false)
                    val snap = MapSnapshotter(ctx, opts)
                    cont.invokeOnCancellation { runCatching { snap.cancel() } }
                    snap.start({ r ->
                        val b = runCatching { r.bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                        if (cont.isActive) cont.resume(b?.let { it to shot.corners })
                    }, { _ -> if (cont.isActive) cont.resume(null) })
                }
            }
        }
    }

    /** Las esquinas del área (abajo-izq., abajo-der., arriba-der., arriba-izq.) en píxeles de [v]. */
    private fun corners(a: Box, v: View2D) = listOf(P(a.x0, a.y0), P(a.x1, a.y0), P(a.x1, a.y1), P(a.x0, a.y1))
        .flatMap { listOf(v.sx(it), v.sy(it)) }.toFloatArray()

    /** Pone la foto del mapa en [cv] dentro de [dst] (esquinas del área), aclarada, con el crédito arriba a la izquierda. */
    private fun drawMap(cv: Canvas, map: Pair<Bitmap, FloatArray>, dst: FloatArray, textPx: Float) {
        val m = Matrix()
        if (!m.setPolyToPoly(map.second, 0, dst, 0, 4)) return
        val l = dst[0]; val b = dst[1]; val r = dst[2]; val t = dst[5]
        cv.save()
        cv.clipRect(l, t, r, b)
        cv.drawBitmap(map.first, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        cv.drawRect(l, t, r, b, Paint().apply { color = android.graphics.Color.WHITE; alpha = FADE })
        cv.drawText(SketchMapStyle.CREDIT, l + textPx * 0.6f, t + textPx * 1.4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF616161.toInt(); textSize = textPx })
        cv.restore()
    }

    /** El plano en una imagen de [maxSide] px en su lado largo (unos 300 ppp en carta). */
    fun bitmap(plan: Plan, prims: List<Prim>, map: Pair<Bitmap, FloatArray>?, maxSide: Int = 3300): Bitmap {
        val f = plan.frame
        val s = maxSide / max(f.w, f.h)
        val bmp = Bitmap.createBitmap((f.w * s).roundToInt().coerceAtLeast(1), (f.h * s).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(android.graphics.Color.WHITE)
        val v = View2D(f.x0, f.y1, s, 0.0, 0.0, -s, 0.0, 0.0)
        // Píxeles por milímetro del papel.
        val pxmm = (bmp.width / plan.paper.w).toFloat()
        if (map != null) drawMap(cv, map, corners(plan.area, v), 1.6f * pxmm)
        SketchDraw.draw(cv, prims, v, max(1f, pxmm / 6f))
        return bmp
    }

    /** Ancho (px) con que se pide el mapa para la imagen de [maxSide] px. */
    fun mapWidth(plan: Plan, maxSide: Int = 3300) = plan.area.w * maxSide / max(plan.frame.w, plan.frame.h)

    /** El plano en PDF del tamaño de la hoja: el mapa (si hay) como imagen y todo lo demás en líneas y letras. */
    fun pdf(ctx: Context, plan: Plan, prims: List<Prim>, map: Pair<Bitmap, FloatArray>?, out: File) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        PDDocument().use { doc ->
            val pw = (plan.paper.w * 72 / 25.4).toFloat()
            val ph = (plan.paper.h * 72 / 25.4).toFloat()
            val page = PDPage(PDRectangle(pw, ph))
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs -> draw(doc, cs, plan, prims, map, pw) }
            doc.save(out)
        }
    }

    /** Grosor (puntos) de [p] en el PDF; [ptPerMm]: puntos por milímetro del papel. */
    fun lineWidth(p: PLine, ptPerMm: Float): Float =
        if (p.weight > 0) (p.weight * ptPerMm).toFloat()
        else if (p.layer == Layers.CALZADA_BORDE || p.layer == Layers.ANDEN) 0.7f else if (p.layer == Layers.MARQUILLA) 0.4f else 0.5f

    /** El color y el trazo de cada figura, como en pantalla y en el DXF: los propios y, sin ellos, los de su capa. */
    internal fun color(p: Prim): Int = (if (p.aci != 0) Layers.argb(p.aci) else p.layer.argb).toInt()
    internal fun dash(p: PLine): FloatArray = when (p.lt.ifEmpty { p.layer.ltype }) {
        Layers.DASHED -> floatArrayOf(4f, 2.5f)
        Layers.CENTER -> floatArrayOf(7f, 1.8f, 1.8f, 1.8f)
        Layers.HIDDEN -> floatArrayOf(2.5f, 1.7f)
        Layers.DOT -> floatArrayOf(0.6f, 1.8f)
        Layers.DASHDOT -> floatArrayOf(4.5f, 1.8f, 0.6f, 1.8f)
        else -> floatArrayOf()
    }

    /**
     * Dibuja el plano en una página de [doc] que mide [pw] puntos de ancho (la hoja ocupa todo el ancho, desde abajo a la
     * izquierda). Lo usan el PDF del plano y la página del plano dentro del PDF del informe (etapa 2).
     */
    fun draw(doc: PDDocument, cs: PDPageContentStream, plan: Plan, prims: List<Prim>, map: Pair<Bitmap, FloatArray>?, pw: Float) {
        val font = PDType1Font.HELVETICA
        val ok = HashMap<Char, Boolean>()
        // Solo letras que tiene Helvetica (WinAnsi: tildes, ñ, ×, ², ·, —, «»); las demás salen como «?».
        fun safe(s: String) = s.map { c -> if (ok.getOrPut(c) { runCatching { font.encode(c.toString()); true }.getOrDefault(false) }) c else '?' }.joinToString("")
        val f = plan.frame
        val k = pw / f.w
        fun px(p: P) = ((p.x - f.x0) * k).toFloat()
        fun py(p: P) = ((p.y - f.y0) * k).toFloat()
        val ptmm = 72 / 25.4f
        if (map != null) {
            // El mapa enderezado al área, como JPEG.
            val a = plan.area
            val iw = 2000
            val ih = (iw * a.h / a.w).roundToInt().coerceIn(1, 4000)
            val img = Bitmap.createBitmap(iw, ih, Bitmap.Config.ARGB_8888)
            val cv = Canvas(img)
            cv.drawColor(android.graphics.Color.WHITE)
            drawMap(cv, map, floatArrayOf(0f, ih.toFloat(), iw.toFloat(), ih.toFloat(), iw.toFloat(), 0f, 0f, 0f), 1.6f * iw / (a.w * k / ptmm).toFloat())
            val bytes = ByteArrayOutputStream().also { img.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
            img.recycle()
            cs.drawImage(JPEGFactory.createFromByteArray(doc, bytes), px(P(a.x0, a.y0)), py(P(a.x0, a.y0)), (a.w * k).toFloat(), (a.h * k).toFloat())
        }
        cs.setLineCapStyle(1)
        for (p in prims) {
            val c = color(p)
            val r = android.graphics.Color.red(c) / 255f; val g = android.graphics.Color.green(c) / 255f; val b = android.graphics.Color.blue(c) / 255f
            when (p) {
                is PLine -> {
                    if (p.pts.size < 2) continue
                    cs.setStrokingColor(r, g, b)
                    cs.setLineWidth(lineWidth(p, pw / plan.paper.w.toFloat()))
                    cs.setLineDashPattern(dash(p), 0f)
                    cs.moveTo(px(p.pts[0]), py(p.pts[0]))
                    for (i in 1 until p.pts.size) cs.lineTo(px(p.pts[i]), py(p.pts[i]))
                    if (p.closed) cs.closePath()
                    cs.stroke()
                }
                is PCircle -> {
                    cs.setStrokingColor(r, g, b); cs.setLineWidth(0.5f); cs.setLineDashPattern(floatArrayOf(), 0f)
                    for (i in 0..32) {
                        val t = 2 * PI * i / 32
                        val q = P(p.c.x + p.r * cos(t), p.c.y + p.r * sin(t))
                        if (i == 0) cs.moveTo(px(q), py(q)) else cs.lineTo(px(q), py(q))
                    }
                    cs.closePath(); cs.stroke()
                }
                is PText -> {
                    val s = safe(p.s)
                    // El alto del DXF es el de las mayúsculas: en Helvetica, 0,718 del tamaño de la letra.
                    val cap = (p.h * k).toFloat()
                    val size = cap / 0.718f
                    if (size < 1.5f || s.isBlank()) continue
                    val w = font.getStringWidth(s) / 1000f * size
                    val a = Math.toRadians(p.rot)
                    val co = cos(a).toFloat(); val si = sin(a).toFloat()
                    var x = px(p.at); var y = py(p.at)
                    if (p.center) { x += -w / 2 * co + cap / 2 * si; y += -w / 2 * si - cap / 2 * co }
                    cs.beginText()
                    cs.setFont(font, size)
                    cs.setNonStrokingColor(r, g, b)
                    cs.setTextMatrix(com.tom_roush.pdfbox.util.Matrix(co, si, -si, co, x, y))
                    cs.showText(s)
                    cs.endText()
                }
            }
        }
    }
}
