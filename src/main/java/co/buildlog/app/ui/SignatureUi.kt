package co.buildlog.app.ui

import co.buildlog.app.*
import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.io.File

/** Recuadro para firmar con el dedo. Al guardar escribe la firma recortada, en PNG con fondo transparente, en [to]. */
@Composable
fun SignatureDialog(to: File, onDone: (saved: Boolean) -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var cur by remember { mutableStateOf<List<Offset>>(emptyList()) }
    val strokePx = with(LocalDensity.current) { 3.dp.toPx() }
    AlertDialog(onDismissRequest = { onDone(false) }, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false), title = { Text("Firma") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Firma con el dedo dentro del recuadro. Sale al final del PDF, sobre tu nombre.", style = MaterialTheme.typography.bodySmall)
                Box(Modifier.fillMaxWidth().height(200.dp).background(Color.White).border(1.dp, Color.Gray)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { cur = listOf(it) },
                            onDragEnd = { if (cur.size > 1) strokes.add(cur); cur = emptyList() },
                            onDragCancel = { cur = emptyList() },
                        ) { ch, _ -> cur = cur + ch.position }
                    }) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawLine(Color.LightGray, Offset(16f, size.height * 0.78f), Offset(size.width - 16f, size.height * 0.78f), 2f)
                        for (s in strokes + listOf(cur)) if (s.size > 1) drawPath(Path().apply {
                            moveTo(s[0].x, s[0].y)
                            for (i in 1 until s.size - 1) quadraticTo(s[i].x, s[i].y, (s[i].x + s[i + 1].x) / 2f, (s[i].y + s[i + 1].y) / 2f)
                            lineTo(s.last().x, s.last().y)
                        }, Color.Black, style = Stroke(strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = strokes.isNotEmpty(), onClick = { onDone(runCatching { save(strokes, strokePx, to) }.isSuccess) }) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                TextButton(enabled = strokes.isNotEmpty(), onClick = { strokes.clear() }) { Text("Borrar") }
                TextButton(onClick = { onDone(false) }) { Text("Cancelar") }
            }
        })
}

/** Dibuja los trazos recortados a lo que ocupan (con un margen) en un PNG transparente. */
private fun save(strokes: List<List<Offset>>, strokePx: Float, to: File) {
    val pts = strokes.flatten()
    val pad = strokePx * 2
    val left = pts.minOf { it.x } - pad; val top = pts.minOf { it.y } - pad
    val w = (pts.maxOf { it.x } + pad - left).toInt().coerceAtLeast(1)
    val h = (pts.maxOf { it.y } + pad - top).toInt().coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK; style = Paint.Style.STROKE; strokeWidth = strokePx
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    for (s in strokes) {
        val p = android.graphics.Path()
        // Suavizado igual que en pantalla: curvas por los puntos medios.
        p.moveTo(s[0].x - left, s[0].y - top)
        for (i in 1 until s.size - 1) p.quadTo(s[i].x - left, s[i].y - top, (s[i].x + s[i + 1].x) / 2f - left, (s[i].y + s[i + 1].y) / 2f - top)
        p.lineTo(s.last().x - left, s.last().y - top)
        c.drawPath(p, paint)
    }
    to.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
