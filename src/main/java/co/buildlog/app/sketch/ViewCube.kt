package co.buildlog.app.sketch

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Cubo de vista (etapa 7, como el ViewCube de AutoCAD): muestra hacia dónde se mira y deja girar e inclinar el dibujo.
 * Tocar «Arriba» = vista desde arriba (sin inclinar; tocarla otra vez deja el norte arriba); tocar un lado = mirar desde ese lado,
 * inclinado (0.19.0: los lados que no se ven son pestañas junto a «Arriba», así siempre se pueden tocar los cuatro); tocar una
 * esquina = mirar desde esa esquina; tocar una letra del anillo = esa dirección arriba en la pantalla; arrastrar el cubo = girar (a
 * los lados) e inclinar (arriba y abajo).
 * El dibujo del cubo va siempre un poco inclinado para que sus caras se puedan tocar (es un ícono); el giro es el de la vista.
 */
object Cube {
    /** Una cara: su nombre, su normal (este, norte, arriba) y la vista que da al tocarla (giro, inclinación). */
    data class Face(val label: String, val n: Triple<Double, Double, Double>, val bearing: Double?, val pitch: Double)

    /** Inclinación de las vistas de lado. */
    const val SIDE_PITCH = 60.0
    val FACES = listOf(
        Face("Arriba", Triple(0.0, 0.0, 1.0), null, 0.0),
        Face("S", Triple(0.0, -1.0, 0.0), 0.0, SIDE_PITCH),
        Face("N", Triple(0.0, 1.0, 0.0), 180.0, SIDE_PITCH),
        Face("E", Triple(1.0, 0.0, 0.0), 270.0, SIDE_PITCH),
        Face("O", Triple(-1.0, 0.0, 0.0), 90.0, SIDE_PITCH),
    )

    /** Inclinación con la que se dibuja el ícono (un poco más que la vista, para que se vean los lados). */
    fun iconPitch(pitch: Double) = 22.0 + pitch * 0.7

    /** Un punto del cubo (este, norte, arriba; de -1 a 1) en la pantalla del ícono (relativo al centro, en unidades del cubo). */
    fun project(x: Double, y: Double, z: Double, bearing: Double, pitch: Double): Pair<Double, Double> {
        val t = Math.toRadians(bearing); val f = Math.toRadians(iconPitch(pitch))
        val r = x * cos(t) - y * sin(t)
        val fw = x * sin(t) + y * cos(t)
        return r to -(fw * cos(f) + z * sin(f))
    }

    /** Se ve la cara de normal [n] (apunta hacia quien mira). */
    fun visible(n: Triple<Double, Double, Double>, bearing: Double, pitch: Double): Boolean {
        val t = Math.toRadians(bearing); val f = Math.toRadians(iconPitch(pitch))
        val fw = n.first * sin(t) + n.second * cos(t)
        return n.third * cos(f) - fw * sin(f) > 1e-6
    }

    /** Las cuatro esquinas de la cara [n] (en el cubo). */
    fun corners(n: Triple<Double, Double, Double>): List<Triple<Double, Double, Double>> {
        val (a, b, c) = n
        return when {
            c != 0.0 -> listOf(Triple(-1.0, -1.0, c), Triple(1.0, -1.0, c), Triple(1.0, 1.0, c), Triple(-1.0, 1.0, c))
            b != 0.0 -> listOf(Triple(-1.0, b, -1.0), Triple(1.0, b, -1.0), Triple(1.0, b, 1.0), Triple(-1.0, b, 1.0))
            else -> listOf(Triple(a, -1.0, -1.0), Triple(a, 1.0, -1.0), Triple(a, 1.0, 1.0), Triple(a, -1.0, 1.0))
        }
    }

    /** Inclinación de las vistas desde una esquina. */
    const val CORNER_PITCH = 45.0

    /** Las esquinas de arriba: su nombre, dónde están (este, norte) y el giro de la vista desde ahí (mirando hacia el centro). */
    val CORNERS = listOf(Triple("SE", P(1.0, -1.0), 315.0), Triple("SO", P(-1.0, -1.0), 45.0),
        Triple("NE", P(1.0, 1.0), 225.0), Triple("NO", P(-1.0, 1.0), 135.0))

    /** La pestaña de un lado que no se ve: una franja junto al borde de «Arriba», hacia ese lado. */
    fun tab(n: Triple<Double, Double, Double>): List<Triple<Double, Double, Double>> {
        val (a, b, _) = n
        return if (b != 0.0) listOf(Triple(-1.0, b, 1.0), Triple(1.0, b, 1.0), Triple(1.0, b * 1.45, 1.0), Triple(-1.0, b * 1.45, 1.0))
        else listOf(Triple(a, -1.0, 1.0), Triple(a, 1.0, 1.0), Triple(a * 1.45, 1.0, 1.0), Triple(a * 1.45, -1.0, 1.0))
    }

    /**
     * La vista que da tocar el punto ([x], [y]) del ícono (relativo al centro, en unidades del cubo): giro e inclinación, o nula si no
     * hay nada ahí. Las esquinas primero (son chicas), luego las caras que se ven y las pestañas de los lados que no se ven.
     * «Arriba» ya plana deja el norte arriba.
     */
    fun pick(x: Double, y: Double, bearing: Double, pitch: Double): Pair<Double, Double>? {
        val q = P(x, y)
        for ((_, at, b) in CORNERS) {
            val (sx, sy) = project(at.x, at.y, 1.0, bearing, pitch)
            if (hypot(x - sx, y - sy) < 0.32) return b to CORNER_PITCH
        }
        faceAt(x, y, bearing, pitch)?.let { f -> return if (f.bearing == null) (if (pitch < 1.0) 0.0 else bearing) to 0.0 else f.bearing to f.pitch }
        for (f in FACES) if (f.bearing != null && !visible(f.n, bearing, pitch)) {
            val poly = tab(f.n).map { (a, b, c) -> project(a, b, c, bearing, pitch).let { P(it.first, it.second) } }
            if (Geom.inside(q, poly)) return f.bearing to f.pitch
        }
        return null
    }

    /** La cara visible bajo el punto ([x], [y]) relativo al centro, en unidades del cubo; nula si no hay. */
    fun faceAt(x: Double, y: Double, bearing: Double, pitch: Double): Face? = FACES.filter { visible(it.n, bearing, pitch) }.firstOrNull { f ->
        val poly = corners(f.n).map { (a, b, c) -> project(a, b, c, bearing, pitch).let { P(it.first, it.second) } }
        Geom.inside(P(x, y), poly)
    }
}

/** El cubo de vista; [onOrient] gira e inclina la vista, [onHome] la deja desde arriba, con el norte arriba y todo a la vista. */
@Composable
fun ViewCube(bearing: Double, pitch: Double, onOrient: (Double, Double) -> Unit, onHome: () -> Unit, modifier: Modifier = Modifier, size: Dp = 84.dp,
             maxPitch: Double = Ed.MAX_PITCH) {
    val fg = MaterialTheme.colorScheme.onSurface
    val faceColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
    val accent = MaterialTheme.colorScheme.primary
    val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    // Los gestos se arman una vez: leen el giro, la inclinación y las acciones de ahora.
    val now by rememberUpdatedState(bearing to pitch)
    val orient by rememberUpdatedState(onOrient)
    val home by rememberUpdatedState(onHome)
    // El arrastre parte de la vista que había (y no de la que llega a medias): giro e inclinación acumulados.
    val drag = remember { doubleArrayOf(0.0, 0.0) }
    Canvas(modifier.size(size).semantics { contentDescription = "Cubo de vista: girar e inclinar el dibujo" }
        .pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { home() }) { o ->
                val c = this.size.width / 2f; val u = this.size.width * 0.2f
                val dx = (o.x - c).toDouble(); val dy = (o.y - c).toDouble()
                val rr = hypot(dx, dy) / c
                if (rr > 0.78) {
                    // El anillo: la letra tocada queda arriba (N = 0°, E = 90°…), sin cambiar la inclinación.
                    val ang = (Math.toDegrees(kotlin.math.atan2(dx, -dy)) + now.first + 360) % 360
                    val snap = Math.round(ang / 90.0) * 90.0 % 360
                    orient(snap, now.second)
                    return@detectTapGestures
                }
                val v = Cube.pick(dx / u, dy / u, now.first, now.second) ?: return@detectTapGestures
                orient(v.first, v.second)
            }
        }
        .pointerInput(Unit) {
            detectDragGestures(onDragStart = { drag[0] = now.first; drag[1] = now.second }) { ch, d ->
                ch.consume()
                drag[0] = (drag[0] - d.x * 0.6 + 360) % 360
                drag[1] = (drag[1] + d.y * 0.4).coerceIn(0.0, maxPitch)
                orient(drag[0], drag[1])
            }
        }) {
        val c = this.size.width / 2f
        val u = this.size.width * 0.2f
        // Anillo con los puntos cardinales (el norte en rojo).
        drawCircle(faceColor, radius = c * 0.97f)
        drawCircle(fg.copy(alpha = 0.35f), radius = c * 0.86f, style = Stroke(1.5f * density))
        drawIntoCanvas { cv ->
            txt.textSize = 10.5f * density
            for ((l, az) in listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "O" to 270.0)) {
                val a = Math.toRadians(az - bearing)
                val x = c + (c * 0.86f) * sin(a).toFloat(); val y = c - (c * 0.86f) * cos(a).toFloat()
                txt.color = if (l == "N") Color(0xFFD32F2F).toArgb() else fg.toArgb()
                txt.isFakeBoldText = l == "N"
                cv.nativeCanvas.drawText(l, x, y + txt.textSize * 0.36f, txt)
            }
        }
        // Caras visibles, de atrás hacia adelante (las del lado primero, arriba al final).
        val faces = Cube.FACES.filter { Cube.visible(it.n, bearing, pitch) }.sortedBy { if (it.n.third != 0.0) 1 else 0 }
        // Los lados que no se ven, como pestañas junto a «Arriba» (se pueden tocar).
        for (f in Cube.FACES) if (f.bearing != null && f !in faces) drawTab(f, bearing, pitch, c, u, faceColor, fg, txt)
        for (f in faces) drawFace(f, bearing, pitch, c, u, faceColor, fg, accent, txt)
        // Las esquinas de arriba: un punto para mirar desde ahí.
        for ((_, at, _) in Cube.CORNERS) {
            val (sx, sy) = Cube.project(at.x, at.y, 1.0, bearing, pitch)
            drawCircle(fg.copy(alpha = 0.55f), radius = 2.6f * density, center = Offset(c + u * sx.toFloat(), c + u * sy.toFloat()))
        }
    }
}

private fun DrawScope.drawTab(f: Cube.Face, bearing: Double, pitch: Double, c: Float, u: Float, fill: Color, fg: Color, txt: Paint) {
    val pts = Cube.tab(f.n).map { (a, b, cc) -> Cube.project(a, b, cc, bearing, pitch).let { Offset(c + u * it.first.toFloat(), c + u * it.second.toFloat()) } }
    val path = Path().apply { moveTo(pts[0].x, pts[0].y); for (i in 1 until 4) lineTo(pts[i].x, pts[i].y); close() }
    drawPath(path, fill.copy(alpha = 0.55f))
    drawPath(path, fg.copy(alpha = 0.35f), style = Stroke(1f * density))
    val mx = pts.sumOf { it.x.toDouble() }.toFloat() / 4; val my = pts.sumOf { it.y.toDouble() }.toFloat() / 4
    drawIntoCanvas { cv ->
        txt.textSize = 8f * density; txt.color = fg.copy(alpha = 0.75f).toArgb(); txt.isFakeBoldText = false
        cv.nativeCanvas.drawText(f.label, mx, my + txt.textSize * 0.36f, txt)
    }
}

private fun DrawScope.drawFace(f: Cube.Face, bearing: Double, pitch: Double, c: Float, u: Float, fill: Color, fg: Color, accent: Color, txt: Paint) {
    val pts = Cube.corners(f.n).map { (a, b, cc) -> Cube.project(a, b, cc, bearing, pitch).let { Offset(c + u * it.first.toFloat(), c + u * it.second.toFloat()) } }
    val path = Path().apply { moveTo(pts[0].x, pts[0].y); for (i in 1 until 4) lineTo(pts[i].x, pts[i].y); close() }
    val top = f.n.third != 0.0
    drawPath(path, if (top) fill else fill.copy(alpha = 0.8f))
    drawPath(path, if (top && pitch < 1.0) accent else fg.copy(alpha = 0.7f), style = Stroke(1.4f * density))
    val mx = pts.sumOf { it.x.toDouble() }.toFloat() / 4; val my = pts.sumOf { it.y.toDouble() }.toFloat() / 4
    drawIntoCanvas { cv ->
        txt.textSize = (if (top) 9.5f else 9f) * density
        txt.color = fg.toArgb(); txt.isFakeBoldText = false
        cv.nativeCanvas.drawText(f.label, mx, my + txt.textSize * 0.36f, txt)
    }
}
