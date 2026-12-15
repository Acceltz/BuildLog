package co.buildlog.app.sketch

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * Dibujos de los botones del editor de planos y del inicio del Esquema (etapa 7). La app no trae la librería grande de íconos:
 * se dibujan con líneas, como [SketchGlyph]. Devuelve falso si no conoce [kind].
 */
fun DrawScope.cadGlyph(kind: String, color: Color): Boolean {
    val w = size.width; val h = size.height
    val sw = w * 0.08f
    val st = Stroke(width = sw, cap = StrokeCap.Round)
    fun o(x: Float, y: Float) = Offset(w * x, h * y)
    fun ln(x1: Float, y1: Float, x2: Float, y2: Float, width: Float = sw, fx: PathEffect? = null) =
        drawLine(color, o(x1, y1), o(x2, y2), width, StrokeCap.Round, fx)
    fun poly(vararg p: Float, close: Boolean = false, fill: Boolean = false) {
        val path = Path().apply { moveTo(w * p[0], h * p[1]); for (i in 2 until p.size step 2) lineTo(w * p[i], h * p[i + 1]); if (close) close() }
        if (fill) drawPath(path, color) else drawPath(path, color, style = st)
    }
    fun box(x: Float, y: Float, bw: Float, bh: Float) = drawRect(color, o(x, y), Size(w * bw, h * bh), style = st)
    fun circ(x: Float, y: Float, r: Float, fill: Boolean = false) = if (fill) drawCircle(color, w * r, o(x, y)) else drawCircle(color, w * r, o(x, y), style = st)
    val dash = PathEffect.dashPathEffect(floatArrayOf(w * 0.1f, w * 0.08f))
    when (kind) {
        "cube3d" -> { ln(0.2f, 0.36f, 0.5f, 0.2f); ln(0.5f, 0.2f, 0.8f, 0.36f); ln(0.8f, 0.36f, 0.5f, 0.52f); ln(0.5f, 0.52f, 0.2f, 0.36f); ln(0.2f, 0.36f, 0.2f, 0.7f); ln(0.8f, 0.36f, 0.8f, 0.7f); ln(0.5f, 0.52f, 0.5f, 0.88f); ln(0.2f, 0.7f, 0.5f, 0.88f); ln(0.8f, 0.7f, 0.5f, 0.88f) }
        "blocknew" -> { box(0.1f, 0.1f, 0.34f, 0.34f); box(0.56f, 0.1f, 0.34f, 0.34f); box(0.1f, 0.56f, 0.34f, 0.34f); ln(0.73f, 0.58f, 0.73f, 0.9f, sw * 1.3f); ln(0.57f, 0.74f, 0.89f, 0.74f, sw * 1.3f) }
        "units" -> { box(0.06f, 0.34f, 0.88f, 0.32f); for (i in 1..7) ln(0.06f + i * 0.11f, 0.34f, 0.06f + i * 0.11f, if (i % 2 == 0) 0.52f else 0.44f) }
        "aim" -> { circ(0.5f, 0.3f, 0.16f); ln(0.5f, 0.06f, 0.5f, 0.54f, sw * 0.7f); ln(0.26f, 0.3f, 0.74f, 0.3f, sw * 0.7f); ln(0.5f, 0.6f, 0.5f, 0.78f, sw * 0.6f, dash); circ(0.5f, 0.86f, 0.07f, true) }
        "home" -> { poly(0.12f, 0.5f, 0.5f, 0.14f, 0.88f, 0.5f); poly(0.24f, 0.42f, 0.24f, 0.86f, 0.76f, 0.86f, 0.76f, 0.42f); box(0.42f, 0.6f, 0.16f, 0.26f) }
        "folder" -> poly(0.08f, 0.24f, 0.4f, 0.24f, 0.48f, 0.34f, 0.92f, 0.34f, 0.92f, 0.82f, 0.08f, 0.82f, close = true)
        "file" -> { poly(0.22f, 0.08f, 0.6f, 0.08f, 0.8f, 0.28f, 0.8f, 0.92f, 0.22f, 0.92f, close = true); poly(0.6f, 0.08f, 0.6f, 0.28f, 0.8f, 0.28f) }
        "plan" -> { box(0.1f, 0.14f, 0.8f, 0.72f); ln(0.1f, 0.62f, 0.9f, 0.62f); ln(0.62f, 0.62f, 0.62f, 0.86f); ln(0.24f, 0.24f, 0.5f, 0.5f); ln(0.5f, 0.24f, 0.24f, 0.5f) }
        "blocks" -> { box(0.1f, 0.1f, 0.34f, 0.34f); box(0.56f, 0.1f, 0.34f, 0.34f); box(0.1f, 0.56f, 0.34f, 0.34f); circ(0.73f, 0.73f, 0.17f) }
        "gear" -> { circ(0.5f, 0.5f, 0.16f); for (i in 0 until 8) { val a = Math.toRadians(i * 45.0); ln(0.5f + 0.26f * kotlin.math.cos(a).toFloat(), 0.5f + 0.26f * kotlin.math.sin(a).toFloat(), 0.5f + 0.4f * kotlin.math.cos(a).toFloat(), 0.5f + 0.4f * kotlin.math.sin(a).toFloat(), sw * 1.6f) }; circ(0.5f, 0.5f, 0.3f) }
        "pin" -> { poly(0.34f, 0.12f, 0.66f, 0.12f, 0.62f, 0.44f, 0.76f, 0.58f, 0.24f, 0.58f, 0.38f, 0.44f, close = true); ln(0.5f, 0.58f, 0.5f, 0.92f) }
        "save" -> { poly(0.12f, 0.12f, 0.74f, 0.12f, 0.88f, 0.26f, 0.88f, 0.88f, 0.12f, 0.88f, close = true); box(0.3f, 0.12f, 0.38f, 0.24f); box(0.26f, 0.56f, 0.48f, 0.32f) }
        "zoom" -> { circ(0.42f, 0.42f, 0.28f); ln(0.62f, 0.62f, 0.9f, 0.9f, sw * 1.4f); ln(0.3f, 0.42f, 0.54f, 0.42f); ln(0.42f, 0.3f, 0.42f, 0.54f) }
        "more" -> { circ(0.5f, 0.2f, 0.07f, true); circ(0.5f, 0.5f, 0.07f, true); circ(0.5f, 0.8f, 0.07f, true) }
        "back" -> { ln(0.2f, 0.5f, 0.85f, 0.5f); ln(0.2f, 0.5f, 0.45f, 0.25f); ln(0.2f, 0.5f, 0.45f, 0.75f) }
        // Dibujar
        "pline" -> { poly(0.1f, 0.8f, 0.3f, 0.3f, 0.6f, 0.62f, 0.9f, 0.2f); circ(0.3f, 0.3f, 0.06f, true); circ(0.6f, 0.62f, 0.06f, true) }
        "circle" -> { circ(0.5f, 0.5f, 0.38f); circ(0.5f, 0.5f, 0.05f, true) }
        "arc" -> { drawArc(color, 200f, 140f, false, o(0.12f, 0.24f), Size(w * 0.76f, h * 0.76f), style = st); circ(0.15f, 0.73f, 0.05f, true); circ(0.85f, 0.73f, 0.05f, true) }
        "polygon" -> poly(0.5f, 0.08f, 0.9f, 0.38f, 0.75f, 0.88f, 0.25f, 0.88f, 0.1f, 0.38f, close = true)
        "rect2" -> { box(0.12f, 0.26f, 0.76f, 0.5f); circ(0.12f, 0.26f, 0.06f, true); circ(0.88f, 0.76f, 0.06f, true) }
        "cloud" -> { for (i in 0 until 4) drawArc(color, 180f, 180f, false, o(0.06f + i * 0.22f, 0.2f), Size(w * 0.22f, h * 0.22f), style = st)
            for (i in 0 until 4) drawArc(color, 0f, 180f, false, o(0.06f + i * 0.22f, 0.58f), Size(w * 0.22f, h * 0.22f), style = st)
            drawArc(color, 90f, 180f, false, o(0.0f, 0.31f), Size(w * 0.16f, h * 0.38f), style = st); drawArc(color, -90f, 180f, false, o(0.84f, 0.31f), Size(w * 0.16f, h * 0.38f), style = st) }
        "free" -> { val p = Path().apply { moveTo(w * 0.1f, h * 0.7f); cubicTo(w * 0.3f, h * 0.1f, w * 0.45f, h * 0.95f, w * 0.62f, h * 0.45f); cubicTo(w * 0.72f, h * 0.15f, w * 0.85f, h * 0.35f, w * 0.92f, h * 0.25f) }; drawPath(p, color, style = st) }
        "leader" -> { ln(0.12f, 0.86f, 0.52f, 0.36f); poly(0.12f, 0.86f, 0.14f, 0.66f, 0.3f, 0.78f, close = true, fill = true); ln(0.52f, 0.36f, 0.92f, 0.36f); ln(0.58f, 0.2f, 0.9f, 0.2f, sw * 0.8f) }
        "coord" -> { ln(0.12f, 0.88f, 0.12f, 0.12f); ln(0.12f, 0.88f, 0.88f, 0.88f); circ(0.56f, 0.44f, 0.07f, true); ln(0.56f, 0.44f, 0.56f, 0.88f, sw * 0.6f, dash); ln(0.12f, 0.44f, 0.56f, 0.44f, sw * 0.6f, dash) }
        // Editar
        "copy" -> { box(0.1f, 0.1f, 0.52f, 0.52f); box(0.38f, 0.38f, 0.52f, 0.52f) }
        "rotate" -> { drawArc(color, -60f, 290f, false, o(0.16f, 0.16f), Size(w * 0.68f, h * 0.68f), style = st); poly(0.62f, 0.06f, 0.78f, 0.2f, 0.58f, 0.3f) }
        "scale" -> { box(0.1f, 0.42f, 0.48f, 0.48f); ln(0.42f, 0.58f, 0.88f, 0.12f); poly(0.62f, 0.12f, 0.88f, 0.12f, 0.88f, 0.38f) }
        "mirror" -> { ln(0.5f, 0.06f, 0.5f, 0.94f, sw * 0.7f, dash); poly(0.4f, 0.2f, 0.4f, 0.8f, 0.1f, 0.8f, close = true); poly(0.6f, 0.2f, 0.6f, 0.8f, 0.9f, 0.8f, close = true) }
        "offset" -> { poly(0.1f, 0.6f, 0.4f, 0.3f, 0.9f, 0.3f); poly(0.1f, 0.86f, 0.5f, 0.52f, 0.9f, 0.52f) }
        "array" -> { for (i in 0 until 3) for (j in 0 until 3) box(0.08f + i * 0.31f, 0.08f + j * 0.31f, 0.22f, 0.22f) }
        "explode" -> { for (a in listOf(0.0, 90.0, 180.0, 270.0)) { val r = Math.toRadians(a + 45); ln(0.5f + 0.16f * kotlin.math.cos(r).toFloat(), 0.5f + 0.16f * kotlin.math.sin(r).toFloat(), 0.5f + 0.42f * kotlin.math.cos(r).toFloat(), 0.5f + 0.42f * kotlin.math.sin(r).toFloat()) }; circ(0.5f, 0.5f, 0.08f, true) }
        "erase" -> { ln(0.2f, 0.2f, 0.8f, 0.8f, sw * 1.4f); ln(0.8f, 0.2f, 0.2f, 0.8f, sw * 1.4f) }
        "props" -> { box(0.14f, 0.1f, 0.72f, 0.8f); ln(0.26f, 0.3f, 0.74f, 0.3f); ln(0.26f, 0.5f, 0.74f, 0.5f); ln(0.26f, 0.7f, 0.56f, 0.7f) }
        "match" -> { poly(0.2f, 0.9f, 0.2f, 0.56f, 0.5f, 0.56f); box(0.4f, 0.1f, 0.24f, 0.46f); ln(0.52f, 0.56f, 0.52f, 0.9f) }
        "selmany" -> { box(0.08f, 0.08f, 0.6f, 0.6f); drawRect(color, o(0.32f, 0.32f), Size(w * 0.6f, h * 0.6f), style = Stroke(sw, pathEffect = dash)) }
        "selall" -> { drawRect(color, o(0.08f, 0.08f), Size(w * 0.84f, h * 0.84f), style = Stroke(sw, pathEffect = dash)); circ(0.35f, 0.35f, 0.1f, true); box(0.5f, 0.5f, 0.24f, 0.24f) }
        "move" -> { ln(0.5f, 0.1f, 0.5f, 0.9f); ln(0.1f, 0.5f, 0.9f, 0.5f); poly(0.38f, 0.22f, 0.5f, 0.1f, 0.62f, 0.22f); poly(0.38f, 0.78f, 0.5f, 0.9f, 0.62f, 0.78f); poly(0.22f, 0.38f, 0.1f, 0.5f, 0.22f, 0.62f); poly(0.78f, 0.38f, 0.9f, 0.5f, 0.78f, 0.62f) }
        // Capa, color, estilo
        "layers" -> { poly(0.5f, 0.12f, 0.9f, 0.32f, 0.5f, 0.52f, 0.1f, 0.32f, close = true); poly(0.1f, 0.5f, 0.5f, 0.7f, 0.9f, 0.5f); poly(0.1f, 0.68f, 0.5f, 0.88f, 0.9f, 0.68f) }
        "layernew" -> { poly(0.42f, 0.16f, 0.82f, 0.36f, 0.42f, 0.56f, 0.02f, 0.36f, close = true); poly(0.02f, 0.6f, 0.42f, 0.8f, 0.6f, 0.71f); ln(0.82f, 0.6f, 0.82f, 0.94f); ln(0.65f, 0.77f, 0.99f, 0.77f) }
        "eye" -> { val p = Path().apply { moveTo(w * 0.06f, h * 0.5f); quadraticTo(w * 0.5f, h * 0.05f, w * 0.94f, h * 0.5f); quadraticTo(w * 0.5f, h * 0.95f, w * 0.06f, h * 0.5f) }; drawPath(p, color, style = st); circ(0.5f, 0.5f, 0.13f, true) }
        "isolate" -> { poly(0.5f, 0.3f, 0.86f, 0.48f, 0.5f, 0.66f, 0.14f, 0.48f, close = true); ln(0.1f, 0.12f, 0.9f, 0.88f) }
        "color" -> { circ(0.5f, 0.5f, 0.4f); circ(0.36f, 0.36f, 0.07f, true); circ(0.62f, 0.32f, 0.07f, true); circ(0.7f, 0.56f, 0.07f, true); circ(0.38f, 0.64f, 0.1f) }
        "lweight" -> { ln(0.1f, 0.24f, 0.9f, 0.24f, sw * 0.6f); ln(0.1f, 0.5f, 0.9f, 0.5f, sw * 1.2f); ln(0.1f, 0.78f, 0.9f, 0.78f, sw * 2.2f) }
        "ltype" -> { ln(0.08f, 0.26f, 0.92f, 0.26f); ln(0.08f, 0.52f, 0.92f, 0.52f, fx = dash); ln(0.08f, 0.78f, 0.92f, 0.78f, fx = PathEffect.dashPathEffect(floatArrayOf(w * 0.26f, w * 0.08f, w * 0.04f, w * 0.08f))) }
        "bylayer" -> { poly(0.5f, 0.2f, 0.9f, 0.4f, 0.5f, 0.6f, 0.1f, 0.4f, close = true); circ(0.5f, 0.82f, 0.1f, true) }
        "style" -> { box(0.1f, 0.1f, 0.8f, 0.8f); drawRect(color, o(0.1f, 0.1f), Size(w * 0.4f, h * 0.8f)) }
        "fill" -> { poly(0.12f, 0.88f, 0.4f, 0.12f, 0.88f, 0.4f, 0.6f, 0.88f, close = true, fill = true) }
        "names" -> { ln(0.12f, 0.3f, 0.6f, 0.3f, sw * 1.2f); ln(0.36f, 0.3f, 0.36f, 0.8f, sw * 1.2f); ln(0.6f, 0.62f, 0.92f, 0.62f); ln(0.76f, 0.46f, 0.76f, 0.8f) }
        "grid" -> { for (i in 0..3) { val v = 0.12f + i * 0.253f; ln(v, 0.1f, v, 0.9f, sw * 0.6f); ln(0.1f, v, 0.9f, v, sw * 0.6f) } }
        "bg" -> { drawRoundRect(color, o(0.1f, 0.14f), Size(w * 0.8f, h * 0.72f), CornerRadius(w * 0.06f)); }
        // Medir y acotar
        "measure" -> { box(0.06f, 0.34f, 0.88f, 0.32f); for (i in 1..5) ln(0.06f + i * 0.147f, 0.34f, 0.06f + i * 0.147f, if (i % 2 == 0) 0.52f else 0.46f, sw * 0.7f) }
        "area" -> { poly(0.12f, 0.8f, 0.2f, 0.22f, 0.66f, 0.12f, 0.9f, 0.62f, close = true); ln(0.3f, 0.6f, 0.5f, 0.4f, sw * 0.6f); ln(0.4f, 0.7f, 0.7f, 0.42f, sw * 0.6f) }
        "angle" -> { ln(0.12f, 0.86f, 0.9f, 0.86f); ln(0.12f, 0.86f, 0.7f, 0.18f); drawArc(color, -50f, 50f, false, o(-0.18f, 0.56f), Size(w * 0.6f, h * 0.6f), style = st) }
        "radius" -> { circ(0.5f, 0.5f, 0.38f); ln(0.5f, 0.5f, 0.78f, 0.24f); circ(0.5f, 0.5f, 0.05f, true) }
        "diameter" -> { circ(0.5f, 0.5f, 0.38f); ln(0.22f, 0.76f, 0.78f, 0.24f) }
        "dimlin" -> { ln(0.1f, 0.3f, 0.9f, 0.3f); ln(0.1f, 0.14f, 0.1f, 0.86f, sw * 0.6f); ln(0.9f, 0.14f, 0.9f, 0.86f, sw * 0.6f); box(0.1f, 0.56f, 0.8f, 0.3f) }
        "dimcont" -> { ln(0.06f, 0.36f, 0.94f, 0.36f); for (x in listOf(0.06f, 0.36f, 0.64f, 0.94f)) ln(x, 0.2f, x, 0.8f, sw * 0.6f) }
        "dimbase" -> { ln(0.06f, 0.24f, 0.94f, 0.24f); ln(0.06f, 0.5f, 0.6f, 0.5f); ln(0.06f, 0.1f, 0.06f, 0.9f, sw * 0.6f); ln(0.6f, 0.4f, 0.6f, 0.9f, sw * 0.6f); ln(0.94f, 0.1f, 0.94f, 0.9f, sw * 0.6f) }
        "list" -> { for (i in 0..3) { ln(0.3f, 0.18f + i * 0.21f, 0.9f, 0.18f + i * 0.21f); circ(0.14f, 0.18f + i * 0.21f, 0.05f, true) } }
        // Herramienta
        "ortho" -> { ln(0.2f, 0.12f, 0.2f, 0.84f); ln(0.2f, 0.84f, 0.9f, 0.84f); box(0.2f, 0.66f, 0.18f, 0.18f) }
        "polar" -> { for (a in listOf(0.0, 30.0, 60.0, 90.0)) { val r = Math.toRadians(a); ln(0.14f, 0.86f, 0.14f + 0.76f * kotlin.math.cos(r).toFloat(), 0.86f - 0.76f * kotlin.math.sin(r).toFloat(), sw * 0.8f) } }
        "osnap" -> { box(0.3f, 0.3f, 0.4f, 0.4f); ln(0.06f, 0.5f, 0.3f, 0.5f); ln(0.7f, 0.5f, 0.94f, 0.5f) }
        "magnifier" -> { circ(0.42f, 0.42f, 0.3f); ln(0.64f, 0.64f, 0.9f, 0.9f, sw * 1.6f); ln(0.42f, 0.24f, 0.42f, 0.6f, sw * 0.6f); ln(0.24f, 0.42f, 0.6f, 0.42f, sw * 0.6f) }
        "keyboard" -> { drawRoundRect(color, o(0.06f, 0.24f), Size(w * 0.88f, h * 0.52f), CornerRadius(w * 0.08f), style = st); for (i in 0..3) circ(0.22f + i * 0.19f, 0.42f, 0.04f, true); ln(0.26f, 0.6f, 0.74f, 0.6f) }
        "clip" -> { drawRect(color, o(0.1f, 0.1f), Size(w * 0.8f, h * 0.8f), style = Stroke(sw, pathEffect = dash)); poly(0.3f, 0.7f, 0.5f, 0.3f, 0.7f, 0.7f, close = true) }
        "place" -> { circ(0.5f, 0.4f, 0.24f); circ(0.5f, 0.4f, 0.07f, true); ln(0.32f, 0.56f, 0.5f, 0.92f); ln(0.68f, 0.56f, 0.5f, 0.92f) }
        // Disposición
        "model" -> { box(0.08f, 0.16f, 0.84f, 0.68f); ln(0.2f, 0.7f, 0.5f, 0.3f); ln(0.5f, 0.3f, 0.8f, 0.6f) }
        "sheet" -> { box(0.14f, 0.08f, 0.72f, 0.84f); box(0.5f, 0.66f, 0.36f, 0.26f) }
        "issue" -> { poly(0.18f, 0.5f, 0.42f, 0.74f, 0.86f, 0.26f) }
        "export" -> { ln(0.5f, 0.62f, 0.5f, 0.08f); poly(0.3f, 0.28f, 0.5f, 0.08f, 0.7f, 0.28f); poly(0.16f, 0.5f, 0.16f, 0.9f, 0.84f, 0.9f, 0.84f, 0.5f) }
        "layouts" -> { box(0.06f, 0.2f, 0.52f, 0.66f); box(0.42f, 0.12f, 0.52f, 0.66f) }
        "attrib" -> { box(0.1f, 0.18f, 0.8f, 0.64f); ln(0.22f, 0.38f, 0.5f, 0.38f, sw * 1.1f); ln(0.22f, 0.6f, 0.78f, 0.6f, sw * 0.7f) }
        "cube" -> { poly(0.5f, 0.1f, 0.88f, 0.3f, 0.5f, 0.5f, 0.12f, 0.3f, close = true); poly(0.12f, 0.3f, 0.12f, 0.72f, 0.5f, 0.92f, 0.88f, 0.72f, 0.88f, 0.3f); ln(0.5f, 0.5f, 0.5f, 0.92f) }
        "me" -> { circ(0.5f, 0.5f, 0.3f); circ(0.5f, 0.5f, 0.12f, true); ln(0.5f, 0.04f, 0.5f, 0.18f); ln(0.5f, 0.82f, 0.5f, 0.96f); ln(0.04f, 0.5f, 0.18f, 0.5f); ln(0.82f, 0.5f, 0.96f, 0.5f) }
        "lock" -> { drawRoundRect(color, o(0.18f, 0.44f), Size(w * 0.64f, h * 0.46f), CornerRadius(w * 0.06f), style = st); drawArc(color, 180f, 180f, false, o(0.3f, 0.14f), Size(w * 0.4f, h * 0.6f), style = st) }
        "check" -> poly(0.16f, 0.52f, 0.4f, 0.76f, 0.86f, 0.24f)
        else -> return false
    }
    return true
}
