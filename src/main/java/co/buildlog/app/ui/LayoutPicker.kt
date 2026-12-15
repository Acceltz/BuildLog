package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Diseños del PDF: clave guardada en [PdfSettings.layout] y nombre que se muestra. */
val PDF_LAYOUTS = listOf(
    "FOUR" to "4 por página", "THREE" to "3 por página", "TWO" to "2 por página",
    "GRID" to "Cuadrícula 2×2", "SIDE" to "2 lado a lado", "FULL" to "Una por página",
)

/** Nombre del diseño [k] («2 por página»…). */
fun layoutName(k: String) = PDF_LAYOUTS.firstOrNull { it.first == k }?.second ?: k

/** Elegir el diseño viendo un esquema de cómo queda la página (fotos y líneas de texto), como en la app original. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LayoutPicker(sel: String, onPick: (String) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((k, label) in PDF_LAYOUTS) {
            val on = sel == k
            val cs = MaterialTheme.colorScheme
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (on) cs.secondaryContainer else cs.surface,
                border = BorderStroke(if (on) 2.dp else 1.dp, if (on) cs.primary else cs.outlineVariant),
                modifier = Modifier.width(100.dp).selectable(on, role = Role.RadioButton) { onPick(k) },
            ) {
                Column(Modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.height(74.dp), contentAlignment = Alignment.Center) {
                        val land = k == "SIDE"
                        Canvas(Modifier.size(if (land) 74.dp else 52.dp, if (land) 52.dp else 74.dp)) { page(k) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                        color = if (on) cs.onSecondaryContainer else cs.onSurface)
                }
            }
        }
    }

private val PAPER = Color(0xFFFBF8EE)
private val EDGE = Color(0xFF8A8A8A)
private val SKY = Color(0xFFBFE3F5)
private val INK = Color(0xFF6E6E6E)
private val HILLS = listOf(Color(0xFF2E7D32), Color(0xFFD32F2F), Color(0xFFF2B630), Color(0xFF8E5BD6))

/** Dibuja la hoja del diseño [k] con las mismas proporciones que usa [PdfExporter]. */
private fun DrawScope.page(k: String) {
    val w = size.width; val h = size.height
    drawRect(Color.Black.copy(alpha = 0.18f), Offset(2.dp.toPx(), 2.dp.toPx()), size)
    drawRect(PAPER)
    drawRect(EDGE, style = Stroke(1f))
    val m = w * 0.09f
    val aw = w - 2 * m
    val gap = h * 0.025f
    fun rows(n: Int, frac: Float) {
        val rh = (h - 2 * m - gap * (n - 1)) / n
        for (r in 0 until n) {
            val top = m + r * (rh + gap)
            val pw = aw * frac
            val ph = minOf(rh, pw * 0.75f)
            photo(m, top + (rh - ph) / 2f, pw, ph, r)
            lines(m + pw + aw * 0.07f, top + rh * 0.12f, aw * (0.93f - frac), rh * 0.8f, if (n >= 4) 3 else 4)
        }
    }
    fun cells(cols: Int, rowsN: Int) {
        val cw = (aw - gap * (cols - 1)) / cols
        val rh = (h - 2 * m - gap * (rowsN - 1)) / rowsN
        for (r in 0 until rowsN) for (c in 0 until cols) {
            val x = m + c * (cw + gap); val top = m + r * (rh + gap)
            val ph = minOf(rh * 0.62f, cw * 0.75f)
            photo(x, top, cw, ph, r * cols + c)
            lines(x, top + ph + rh * 0.08f, cw, rh - ph - rh * 0.08f, 2)
        }
    }
    when (k) {
        "THREE" -> rows(3, 0.56f)
        "TWO" -> rows(2, 0.56f)
        "GRID" -> cells(2, 2)
        "SIDE" -> cells(2, 1)
        "FULL" -> {
            drawLine(INK, Offset(m, m + 2f), Offset(m + aw * 0.7f, m + 2f), strokeWidth = 2.2f)
            val top = m + h * 0.06f
            val ph = aw * 0.75f
            photo(m, top, aw, ph, 0)
            lines(m, top + ph + h * 0.05f, aw, h - top - ph - h * 0.05f - m, 3)
        }
        else -> rows(4, 0.46f)
    }
}

/** Foto de muestra: cielo con montañas de color, como los iconos de la app original. */
private fun DrawScope.photo(x: Float, y: Float, w: Float, h: Float, idx: Int) {
    drawRect(SKY, Offset(x, y), Size(w, h))
    val hill = HILLS[idx % HILLS.size]
    val base = y + h
    drawPath(Path().apply {
        moveTo(x, base); lineTo(x + w * 0.32f, y + h * 0.35f); lineTo(x + w * 0.55f, y + h * 0.7f)
        lineTo(x + w * 0.75f, y + h * 0.45f); lineTo(x + w, base); close()
    }, hill)
    drawRect(Color(0xFF3A3A3A), Offset(x, y), Size(w, h), style = Stroke(1f))
}

/** [n] líneas de texto de muestra dentro del recuadro; la última más corta. */
private fun DrawScope.lines(x: Float, y: Float, w: Float, h: Float, n: Int) {
    if (w <= 0f || h <= 0f) return
    val step = minOf(h / n, 4.dp.toPx())
    for (i in 0 until n) {
        val ly = y + step * i + step / 2f
        val lw = if (i == n - 1) w * 0.6f else w
        drawLine(INK, Offset(x, ly), Offset(x + lw, ly), strokeWidth = 1.4f)
    }
}
