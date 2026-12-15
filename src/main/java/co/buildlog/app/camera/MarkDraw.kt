package co.buildlog.app.camera

import co.buildlog.app.Stamp
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Las plantillas de la marca que trajo SelloCam (mínima, barra, tarjeta con mapa, informe de obra, hora grande, etiqueta y fecha
 * retro), con los datos de BuildLog, y desde la 0.17.0 las de obra de BuildLog (armadas en [MarkPlates], pintadas en [plates]).
 * El mismo código pinta la vista previa de la cámara, el PDF, la copia «-marca» y cada cuadro del video. Todo se mide en «u» =
 * 1 % del lado corto de la foto: la marca guarda sus proporciones en cualquier tamaño.
 */
object MarkDraw {
    internal const val BASE_TEXT_U = 2.8f
    private const val SHADOW_BLUR = 0.12f
    private const val SHADOW_OFFSET = 0.04f
    private const val MARGIN_U = 2.5f
    private const val PAD_U = 1.6f
    internal const val MAP_U = 24f

    private enum class Kind { DATETIME, COORDS, ADDRESS, EXTRA, CUSTOM, NUMBER }
    private fun kind(key: String) = when (key) {
        "DATE" -> Kind.DATETIME; "GPS", "EN" -> Kind.COORDS; "ADDR" -> Kind.ADDRESS; "TEXT" -> Kind.CUSTOM; "NUM" -> Kind.NUMBER; else -> Kind.EXTRA
    }

    /** Lo que se lee de las opciones para dibujar. */
    private class Look(st: Stamp.Style) {
        val d = st.d
        val text = MarkLook.text(st.color)
        val bg = MarkLook.box(st.bg)
        val bgOpacity = st.bgAlpha.coerceIn(0, 100)
        val scale = MarkLook.scale(st.size)
        val h: Int; val v: Int
        init { val (a, b) = MarkLook.hv(st.pos); h = a; v = b }
        val edge = when { d.printSafe -> 2; st.margin -> 1; else -> 0 }
        val accent = d.accent or 0xFF000000.toInt()
        val logo = st.logo
        val logoPct = MarkLook.logoPct(st.logoSize)
        val logoAlpha = st.logoAlpha.coerceIn(0, 100)
        val key = "${st.size}|${st.d.tpl}|${st.d.font}"
    }

    private class Ln(val text: String, val paint: Paint)
    private class Col(val lines: List<Ln>) {
        val width: Float = lines.maxOfOrNull { it.paint.measureText(it.text) } ?: 0f
        val height: Float = lines.sumOf { it.paint.fontSpacing.toDouble() }.toFloat()
        fun draw(c: Canvas, x: Float, y: Float, areaW: Float, hAlign: Int) {
            var top = y
            for (l in lines) {
                val lw = l.paint.measureText(l.text)
                val lx = when (hAlign) { 1 -> x + (areaW - lw) / 2f; 2 -> x + areaW - lw; else -> x }
                c.drawText(l.text, lx, top - l.paint.ascent(), l.paint)
                top += l.paint.fontSpacing
            }
        }
    }
    private class Block(val w: Float, val h: Float, val fullWidth: Boolean = false, val draw: (Canvas, Float, Float) -> Unit)

    fun typeface(f: String, bold: Boolean = false): Typeface {
        val base = when (f) {
            "SERIF" -> Typeface.SERIF
            "MONO" -> Typeface.MONOSPACE
            "CONDENSED" -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            "LIGHT" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            "BLACK" -> Typeface.create("sans-serif-black", Typeface.NORMAL)
            else -> Typeface.SANS_SERIF
        }
        return if (bold) Typeface.create(base, Typeface.BOLD) else base
    }

    private fun alpha(color: Int, pct: Int) = Color.argb(pct.coerceIn(0, 100) * 255 / 100, Color.red(color), Color.green(color), Color.blue(color))
    private fun luminance(c: Int) = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0

    private fun textPaint(k: Look, size: Float, bold: Boolean = false, color: Int = k.text): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = typeface(k.d.font, bold); textSize = size; this.color = color
            if (k.d.shadow) setShadowLayer(max(1f, size * SHADOW_BLUR), size * SHADOW_OFFSET, size * SHADOW_OFFSET, Color.argb(200, 0, 0, 0))
        }

    private fun wrap(text: String, p: Paint, maxW: Float): List<String> {
        if (maxW <= 0f || p.measureText(text) <= maxW) return listOf(text)
        val out = mutableListOf<String>()
        var cur = StringBuilder()
        for (word in text.split(' ')) {
            val cand = if (cur.isEmpty()) word else "$cur $word"
            if (p.measureText(cand) <= maxW) { cur = StringBuilder(cand); continue }
            if (cur.isNotEmpty()) out += cur.toString()
            cur = StringBuilder()
            var w = word
            while (p.measureText(w) > maxW && w.length > 1) {
                var n = p.breakText(w, true, maxW, null).coerceAtLeast(1)
                if (n >= w.length) n = w.length - 1
                out += w.substring(0, n); w = w.substring(n)
            }
            cur.append(w)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }
    private fun col(items: List<Pair<String, Paint>>, maxW: Float) = Col(items.flatMap { (t, p) -> wrap(t, p, maxW).map { Ln(it, p) } })

    /** El minimapa de [ml] si la marca lo lleva: el ya dibujado (cámara) o el guardado con la foto (PDF, copia, compartir). */
    internal fun mapFor(d: MarkDesign, ml: MarkLines): Bitmap? = if (d.map) ml.map ?: MiniMap.load(ml.mapKey) else null

    /** Lado del minimapa en una foto de [w] × [h] (el de las plantillas de SelloCam, sin achicar). */
    internal fun mapSide(d: MarkDesign, w: Float, h: Float) = MAP_U * min(w, h) / 100f * d.mapSize.coerceIn(40, 200) / 100f

    private fun drawMap(c: Canvas, k: Look, map: Bitmap, x: Float, y: Float, side: Float, radius: Float, round: Boolean = false) =
        drawMap(c, k.d, map, x, y, side, radius, round)

    /** Minimapa con su opacidad, recortado en rectángulo redondeado (o círculo). También lo usa el recuadro de BuildLog ([Stamp.draw]). */
    internal fun drawMap(c: Canvas, d: MarkDesign, map: Bitmap, x: Float, y: Float, side: Float, radius: Float, round: Boolean = false) {
        val dst = RectF(x, y, x + side, y + side)
        val a = d.mapAlpha.coerceIn(10, 100) * 255 / 100
        val path = Path().apply { if (round) addOval(dst, Path.Direction.CW) else addRoundRect(dst, radius, radius, Path.Direction.CW) }
        c.save(); c.clipPath(path)
        c.drawBitmap(map, null, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = a })
        c.restore()
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = max(1f, side * 0.015f); color = Color.WHITE; alpha = a })
    }

    /**
     * Dibuja la marca en el rectángulo (l, t, w, h) de la foto, con el logo; devuelve dónde quedó el bloque de texto (para
     * moverlo con el dedo en la cámara).
     */
    fun draw(cv: Canvas, ml: MarkLines, l: Float, t: Float, wf: Float, hf: Float, st: Stamp.Style): RectF? {
        val w = wf.toInt(); val h = hf.toInt()
        if (w <= 0 || h <= 0) return null
        val k = Look(st)
        val u = min(w, h) / 100f
        val map = mapFor(k.d, ml)
        val block = when (k.d.tpl) {
            "BAR" -> bar(k, ml, map, u, w)
            "CARD" -> card(k, ml, map, u, w)
            "REPORT" -> report(k, ml, map, u, w)
            "BIG" -> bigTime(k, ml, map, u, w)
            "TAG" -> tag(k, ml, map, u, w)
            "RETRO" -> retro(k, ml, map, u, w)
            in MarkPlates.KEYS -> plates(k, st, ml, map, w, h)
            else -> minimal(k, ml, map, u, w)
        }
        cv.save(); cv.translate(l, t)
        var r: RectF? = null
        if (block.w > 0f && block.h > 0f) {
            val (mx, my) = edgeMargins(k.edge, w, h, ts(k, u))
            val ax = if (block.fullWidth) 0f else when (k.h) { 0 -> mx; 1 -> (w - block.w) / 2f; else -> w - mx - block.w }
            val mv = if (block.fullWidth) 0f else my
            val ay = when (k.v) { 0 -> mv; 1 -> (h - block.h) / 2f; else -> h - mv - block.h }
            val x = (if (block.fullWidth) ax else ax + k.d.ox * w).coerceIn(0f, max(0f, w - block.w))
            val y = (ay + k.d.oy * h).coerceIn(0f, max(0f, h - block.h))
            block.draw(cv, x, y)
            r = RectF(l + x, t + y, l + x + block.w, t + y + block.h)
        }
        if (!MarkPlates.ownLogo(k.d.tpl)) drawLogo(cv, w, h, k)
        cv.restore()
        return r
    }

    private fun drawLogo(c: Canvas, w: Int, h: Int, k: Look) {
        val logo = k.logo?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 } ?: return
        val side = min(w, h) * k.logoPct / 100f
        val scale = side / max(logo.width, logo.height)
        val lw = logo.width * scale; val lh = logo.height * scale
        val m = MARGIN_U * min(w, h) / 100f
        val (ph, pv) = MarkLook.hv(k.d.logoPos)
        val x = when (ph) { 0 -> m; 1 -> (w - lw) / 2f; else -> w - m - lw }
        val y = when (pv) { 0 -> m; 1 -> (h - lh) / 2f; else -> h - m - lh }
        c.drawBitmap(logo, Rect(0, 0, logo.width, logo.height), RectF(x, y, x + lw, y + lh),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = k.logoAlpha * 255 / 100 })
    }

    private fun maxWidth(w: Int, u: Float): Float = min(w - 2 * MARGIN_U * u, max(0.62f * w, 95f * u))
    private fun ts(k: Look, u: Float) = BASE_TEXT_U * u * k.scale / 100f

    /**
     * Distancia al borde (horizontal, vertical): 0 = pegada; 1 = un renglón; 2 = para imprimir: dentro de un marco 3:2 centrado
     * (así no se corta en una copia de 10 × 15), más un renglón.
     */
    fun edgeMargins(mode: Int, w: Int, h: Int, size: Float): Pair<Float, Float> = when (mode) {
        0 -> 0f to 0f
        1 -> size to size
        else -> {
            val landscape = w >= h
            val long = max(w, h).toFloat(); val short = min(w, h).toFloat()
            if (2f * long > 3f * short) {
                val spare = (long - 1.5f * short) / 2f + size
                if (landscape) spare to size else size to spare
            } else {
                val spare = (short - 2f * long / 3f) / 2f + size
                if (landscape) size to spare else spare to size
            }
        }
    }

    /** Ancho más grande visto de la fecha y hora (por opciones y ancho): el bloque no baila cada segundo. */
    private val steadyWidths = java.util.concurrent.ConcurrentHashMap<String, Float>()
    private fun steadyWidth(k: Look, w: Int, measured: Float): Float {
        val key = "$w|${k.key}"
        if (steadyWidths.size > 16 && !steadyWidths.containsKey(key)) steadyWidths.clear()
        val v = max(measured, steadyWidths[key] ?: 0f)
        steadyWidths[key] = v
        return v
    }
    private fun mapSide(k: Look, u: Float) = MAP_U * u * k.d.mapSize.coerceIn(40, 200) / 100f

    private fun standardItems(k: Look, ml: MarkLines, t: Float): List<Pair<String, Paint>> {
        val normal = textPaint(k, t)
        val bold = textPaint(k, t * 1.12f, bold = true)
        return ml.rows.map { r -> r.text to (if (kind(r.key) == Kind.DATETIME) bold else normal) }
    }

    // 1. Barra de lado a lado, abajo (o arriba).
    private fun bar(k: Look, ml: MarkLines, map: Bitmap?, u: Float, w: Int): Block {
        val t = ts(k, u); val p = PAD_U * u
        val ms = if (map != null) mapSide(k, u) * 0.8f else 0f
        val textW = w - 2 * p - (if (ms > 0) ms + p else 0f)
        val col = col(standardItems(k, ml, t), textW)
        val bh = max(col.height, ms) + 2 * p
        return Block(w.toFloat(), bh, fullWidth = true) { c, x, y ->
            c.drawRect(x, y, x + w, y + bh, Paint().apply { color = alpha(k.bg, k.bgOpacity) })
            val accent = Paint().apply { color = k.accent }
            if (k.v == 0) c.drawRect(x, y + bh - 0.4f * u, x + w, y + bh, accent) else c.drawRect(x, y, x + w, y + 0.4f * u, accent)
            var tx0 = x + p
            if (map != null) { drawMap(c, k, map, x + p, y + (bh - ms) / 2f, ms, u); tx0 += ms + p }
            col.draw(c, tx0, y + (bh - col.height) / 2f, textW, k.h)
        }
    }

    // 2. Tarjeta redondeada con el minimapa a la izquierda.
    private fun card(k: Look, ml: MarkLines, map: Bitmap?, u: Float, w: Int): Block {
        val t = ts(k, u); val p = 1.8f * u
        val ms = if (map != null) mapSide(k, u) else 0f
        val maxW = maxWidth(w, u) - 2 * p - (if (ms > 0) ms + 1.5f * p else 0f)
        val col = col(standardItems(k, ml, t), maxW)
        val bw = 2 * p + (if (ms > 0) ms + 1.5f * p else 0f) + col.width
        val bh = 2 * p + max(ms, col.height)
        return Block(bw, bh) { c, x, y ->
            val r = 2f * u
            c.drawRoundRect(x, y, x + bw, y + bh, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alpha(k.bg, max(k.bgOpacity, 25)) })
            var tx0 = x + p
            if (map != null) {
                drawMap(c, k, map, x + p, y + (bh - ms) / 2f, ms, 1.2f * u)
                val ax = x + p + ms + 0.55f * p
                c.drawRoundRect(ax, y + p, ax + 0.4f * u, y + bh - p, 0.2f * u, 0.2f * u, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = k.accent })
                tx0 += ms + 1.5f * p
            }
            col.draw(c, tx0, y + (bh - col.height) / 2f, col.width, 0)
        }
    }

    // 3. Mínima: todo del mismo tamaño, la fecha en negrilla; recuadro solo si tiene opacidad; ancho quieto.
    private fun minimal(k: Look, ml: MarkLines, map: Bitmap?, u: Float, w: Int): Block {
        val t = ts(k, u)
        val paint = textPaint(k, t); val boldPaint = textPaint(k, t, bold = true)
        val pad = t * 0.5f; val gap = t * 0.18f
        fun pt(key: String) = if (kind(key) == Kind.DATETIME) boldPaint else paint
        val lines = ml.rows.flatMap { r -> wrap(r.text, pt(r.key), maxWidth(w, u) - 2 * pad).map { r.key to it } }
        val fm = paint.fontMetrics
        val lineH = fm.descent - fm.ascent
        var textW = lines.filter { kind(it.first) != Kind.DATETIME }.maxOfOrNull { paint.measureText(it.second) } ?: 0f
        val dtW = lines.filter { kind(it.first) == Kind.DATETIME }.maxOfOrNull { boldPaint.measureText(it.second) } ?: 0f
        if (dtW > 0f) textW = max(textW, steadyWidth(k, w, dtW))
        val ms = if (map != null) mapSide(k, u) * 0.75f else 0f
        val textH = if (lines.isEmpty()) 0f else lines.size * lineH + (lines.size - 1) * gap
        val mapGap = if (ms > 0 && lines.isNotEmpty()) gap else 0f
        val bw = max(textW, ms) + 2 * pad
        val bh = textH + ms + mapGap + 2 * pad
        return Block(bw, bh) { c, x, y ->
            if (k.bgOpacity > 0) c.drawRect(x, y, x + bw, y + bh, Paint().apply { color = alpha(k.bg, k.bgOpacity) })
            val inner = bw - 2 * pad
            if (map != null) {
                val mx = when (k.h) { 1 -> x + pad + (inner - ms) / 2f; 2 -> x + pad + inner - ms; else -> x + pad }
                drawMap(c, k, map, mx, y + pad, ms, 1.5f * u)
            }
            var ty = y + pad + ms + mapGap
            for ((key, s) in lines) {
                val lp = pt(key); val lw = lp.measureText(s)
                val lx = when (k.h) { 1 -> x + pad + (inner - lw) / 2f; 2 -> x + pad + inner - lw; else -> x + pad }
                c.drawText(s, lx, ty - fm.ascent, lp)
                ty += lineH + gap
            }
        }
    }

    // 4. Informe de obra: encabezado de color con el proyecto y filas con su rótulo.
    private fun report(k: Look, ml: MarkLines, map: Bitmap?, u: Float, w: Int): Block {
        val t = ts(k, u) * 0.92f; val p = 1.6f * u
        val bw = min(maxWidth(w, u), 88f * u)
        val head = ml.rows.firstOrNull { it.key == "GROUP" } ?: ml.rows.firstOrNull { it.key == "TEXT" }
        val title = (head?.value ?: "REGISTRO FOTOGRÁFICO").uppercase()
        val rows = ml.rows.filter { it !== head }
        val headText = if (luminance(k.accent) > 0.6) Color.rgb(25, 25, 25) else Color.WHITE
        val titlePaint = textPaint(k, t * 1.1f, bold = true, color = headText).apply { clearShadowLayer() }
        val labelPaint = textPaint(k, t * 0.82f, bold = true, color = k.accent)
        val valuePaint = textPaint(k, t)
        val labels = rows.mapIndexed { i, r -> if (r.label.isEmpty() || (r.key == "TEXT" && i > 0 && rows[i - 1].key == "TEXT")) "" else r.label.uppercase() }
        val labelW = (labels.maxOfOrNull { labelPaint.measureText(it) } ?: 0f) + 1.2f * u
        val ms = if (map != null) min(mapSide(k, u) * 0.85f, bw * 0.35f) else 0f
        val valueW = bw - 2 * p - labelW - (if (ms > 0) ms + p else 0f)
        val titleLines = wrap(title, titlePaint, bw - 2 * p)
        val headH = titleLines.size * titlePaint.fontSpacing + 1.4f * p
        val rowLines = rows.map { wrap(it.value, valuePaint, valueW) }
        val rowsH = rowLines.sumOf { it.size * valuePaint.fontSpacing.toDouble() }.toFloat() + max(0, rows.size - 1) * 0.35f * u
        val bh = headH + max(rowsH, ms) + 2 * p
        return Block(bw, bh) { c, x, y ->
            val r = 1.2f * u
            c.drawRoundRect(x, y, x + bw, y + bh, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alpha(k.bg, max(k.bgOpacity, 55)) })
            val hp = Path().apply { addRoundRect(RectF(x, y, x + bw, y + headH), floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW) }
            c.drawPath(hp, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = k.accent })
            var ty = y + 0.7f * p
            for (tl in titleLines) { c.drawText(tl, x + p, ty - titlePaint.ascent(), titlePaint); ty += titlePaint.fontSpacing }
            var ry = y + headH + p
            rows.indices.forEach { i ->
                val lab = labels[i]
                if (lab.isNotEmpty()) c.drawText(lab, x + p, ry - valuePaint.ascent() - (valuePaint.textSize - labelPaint.textSize) * 0.2f, labelPaint)
                for (vl in rowLines[i]) { c.drawText(vl, x + p + labelW, ry - valuePaint.ascent(), valuePaint); ry += valuePaint.fontSpacing }
                ry += 0.35f * u
            }
            if (map != null) drawMap(c, k, map, x + bw - p - ms, y + headH + p, ms, 0.8f * u)
        }
    }

    // 5. Hora grande con la fecha al lado y lo demás debajo.
    private fun bigTime(k: Look, ml: MarkLines, map: Bitmap?, u: Float, w: Int): Block {
        val t = ts(k, u); val p = 1.4f * u
        val big = textPaint(k, t * 2.7f, bold = true)
        val timeStr = ml.time ?: ""
        val side = col(listOfNotNull(ml.weekday?.let { it to textPaint(k, t * 1.05f, bold = true) }, ml.date?.let { it to textPaint(k, t) },
            ml.zone?.let { it to textPaint(k, t * 0.85f) }), maxWidth(w, u))
        val bigW = if (timeStr.isEmpty()) 0f else big.measureText(timeStr)
        val topW = bigW + (if (side.lines.isNotEmpty()) 2.2f * u + side.width else 0f)
        val topH = if (timeStr.isEmpty()) side.height else max(big.fontSpacing * 0.92f, side.height)
        val ms = if (map != null) mapSide(k, u) * 0.7f else 0f
        val rest = ml.rows.filter { kind(it.key) != Kind.DATETIME }
        val restCol = col(rest.map { it.text to textPaint(k, t * 0.9f) }, maxWidth(w, u) - 2 * p - (if (ms > 0) ms + p else 0f))
        val bw = 2 * p + max(topW, restCol.width + (if (ms > 0) ms + p else 0f))
        val bh = 2 * p + topH + (if (rest.isNotEmpty() || ms > 0) 0.8f * u + max(restCol.height, ms) else 0f)
        return Block(bw, bh) { c, x, y ->
            if (k.bgOpacity > 0) c.drawRoundRect(x, y, x + bw, y + bh, 1.5f * u, 1.5f * u, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alpha(k.bg, k.bgOpacity) })
            if (timeStr.isNotEmpty()) c.drawText(timeStr, x + p, y + p + (topH - big.fontSpacing * 0.92f) / 2f - big.ascent() * 0.92f, big)
            if (side.lines.isNotEmpty()) {
                val bx = x + p + bigW + 0.9f * u
                c.drawRect(bx, y + p, bx + 0.45f * u, y + p + topH, Paint().apply { color = k.accent })
                side.draw(c, bx + 1.3f * u, y + p + (topH - side.height) / 2f, side.width, 0)
            }
            val ry = y + p + topH + 0.8f * u
            var rx = x + p
            if (map != null) { drawMap(c, k, map, rx, ry, ms, u); rx += ms + p }
            restCol.draw(c, rx, ry, restCol.width, 0)
        }
    }

    // 6. Etiqueta compacta con franja de acento: fecha, lugar y lo demás en un renglón.
    private fun tag(k: Look, ml: MarkLines, map: Bitmap?, u: Float, w: Int): Block {
        val t = ts(k, u) * 0.9f; val p = 1.2f * u
        val date = ml.rows.firstOrNull { it.key == "DATE" }
        val loc = ml.rows.firstOrNull { it.key == "ADDR" } ?: ml.rows.firstOrNull { kind(it.key) == Kind.COORDS }
        val others = ml.rows.filter { it !== date && it !== loc }.joinToString("  ·  ") { it.text }.ifBlank { null }
        val items = listOfNotNull(date?.let { it.text to textPaint(k, t, bold = true) }, loc?.let { it.text to textPaint(k, t * 0.92f) },
            others?.let { it to textPaint(k, t * 0.92f) })
        val ms = if (map != null) t * 3.2f else 0f
        val stripe = 0.9f * u
        val c0 = col(items, maxWidth(w, u) * 0.8f)
        val bw = stripe + 2 * p + c0.width + (if (ms > 0) ms + p else 0f)
        val bh = 2 * p + max(c0.height, ms)
        return Block(bw, bh) { c, x, y ->
            val r = min(bh / 2f, 2.5f * u)
            val shape = Path().apply { addRoundRect(RectF(x, y, x + bw, y + bh), r, r, Path.Direction.CW) }
            c.drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alpha(k.bg, max(k.bgOpacity, 30)) })
            c.save(); c.clipPath(shape)
            c.drawRect(x, y, x + stripe, y + bh, Paint().apply { color = k.accent })
            c.restore()
            var tx0 = x + stripe + p
            if (map != null) { drawMap(c, k, map, tx0, y + (bh - ms) / 2f, ms, 0f, round = true); tx0 += ms + p }
            c0.draw(c, tx0, y + (bh - c0.height) / 2f, c0.width, 0)
        }
    }

    // 8 a 13. Las de obra de BuildLog: se arman en MarkPlates (sin Android, probadas en el PC) y se pintan aquí.
    private fun plates(k: Look, st: Stamp.Style, ml: MarkLines, map: Bitmap?, w: Int, h: Int): Block {
        val paints = HashMap<String, Paint>()
        fun paint(size: Float, bold: Boolean, mono: Boolean, color: Int = k.text, shadow: Boolean = false): Paint =
            paints.getOrPut("$size|$bold|$mono|$color|$shadow") {
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    typeface = typeface(if (mono) "MONO" else k.d.font, bold); textSize = size; this.color = color
                    if (shadow && k.d.shadow) setShadowLayer(max(1f, size * SHADOW_BLUR), size * SHADOW_OFFSET, size * SHADOW_OFFSET, Color.argb(200, 0, 0, 0))
                }
            }
        val logo = if (MarkPlates.ownLogo(k.d.tpl)) k.logo?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 } else null
        val pl = MarkPlates.layout(MarkPlates.spec(st, w, h, map != null, logo?.width ?: 0, logo?.height ?: 0), ml) { s, size, bold, mono ->
            paint(size, bold, mono).measureText(s)
        }
        val u = min(w, h) / 100f
        return Block(pl.w, pl.h, pl.full) { c, x, y ->
            for (op in pl.ops) when (op) {
                is MarkPlates.Fill -> {
                    val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = op.color }
                    when {
                        op.topOnly -> c.drawPath(Path().apply {
                            addRoundRect(RectF(x + op.x, y + op.y, x + op.x + op.w, y + op.y + op.h), floatArrayOf(op.r, op.r, op.r, op.r, 0f, 0f, 0f, 0f), Path.Direction.CW)
                        }, fp)
                        op.r > 0f -> c.drawRoundRect(x + op.x, y + op.y, x + op.x + op.w, y + op.y + op.h, op.r, op.r, fp)
                        else -> c.drawRect(x + op.x, y + op.y, x + op.x + op.w, y + op.y + op.h, fp)
                    }
                }
                is MarkPlates.Ring -> c.drawRoundRect(x + op.x, y + op.y, x + op.x + op.w, y + op.y + op.h, op.r, op.r,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = op.stroke; color = op.color })
                is MarkPlates.Dot -> c.drawCircle(x + op.cx, y + op.cy, op.r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = op.color })
                is MarkPlates.Txt -> c.drawText(op.text, x + op.x, y + op.y + MarkPlates.ASC * op.size, paint(op.size, op.bold, op.mono, op.color, op.shadow))
                is MarkPlates.Map -> if (map != null) drawMap(c, k, map, x + op.x, y + op.y, op.side, if (op.round) 0f else u, op.round)
                is MarkPlates.Logo -> if (logo != null) c.drawBitmap(logo, null, RectF(x + op.x, y + op.y, x + op.x + op.w, y + op.y + op.h),
                    Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = k.logoAlpha * 255 / 100 })
            }
        }
    }

    // 7. Fecha retro de rollo: números que brillan en el color de acento.
    private fun retro(k: Look, ml: MarkLines, map: Bitmap?, u: Float, w: Int): Block {
        val t = ts(k, u)
        fun rp(size: Float, bold: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = typeface("MONO", bold); textSize = size; color = k.accent; setShadowLayer(size * 0.35f, 0f, 0f, k.accent)
        }
        val main = if (ml.at > 0) {
            val tz = if (k.d.zone.isBlank()) java.util.TimeZone.getDefault() else java.util.TimeZone.getTimeZone(k.d.zone)
            (SimpleDateFormat("''yy  MM  dd", Locale.US).apply { timeZone = tz }.format(Date(ml.at)) + "   " + (ml.time ?: "")).trim()
        } else ""
        val items = mutableListOf<Pair<String, Paint>>()
        if (main.isNotEmpty()) items += main to rp(t * 1.5f, true)
        ml.rows.filter { kind(it.key) != Kind.DATETIME || main.isEmpty() }.forEach { items += it.text to rp(t * 0.8f, false) }
        val col = col(items, maxWidth(w, u))
        val ms = if (map != null) mapSide(k, u) * 0.6f else 0f
        val bw = max(col.width, ms)
        val bh = col.height + (if (ms > 0) ms + u else 0f)
        return Block(bw, bh) { c, x, y ->
            if (map != null) drawMap(c, k, map, when (k.h) { 1 -> x + (bw - ms) / 2f; 2 -> x + bw - ms; else -> x }, y, ms, u)
            col.draw(c, x, y + (if (ms > 0) ms + u else 0f), bw, k.h)
        }
    }
}
