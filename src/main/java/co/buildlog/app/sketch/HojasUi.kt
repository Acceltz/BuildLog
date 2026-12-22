package co.buildlog.app.sketch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import co.buildlog.app.sketch.dxfin.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Qué parte de la hoja se ve: el punto ([cx], [cy]) del papel en el centro y [ppu] píxeles por unidad. */
internal data class HojaView(val cx: Double, val cy: Double, val ppu: Double) {
    fun view(w: Int, h: Int) = View2D(cx, cy, ppu, 0.0, 0.0, -ppu, w / 2.0, h / 2.0)

    /** Después de mover los dedos: la vista se corre ([dx], [dy]) y se agranda [z] alrededor de ([x], [y]), sin perder la hoja [b] de vista. */
    fun moved(dx: Float, dy: Float, z: Float, x: Float, y: Float, w: Int, h: Int, b: Box, fit: Double): HojaView {
        val p1 = (ppu * z).coerceIn(fit * 0.8, fit * MAX_ZOOM)
        // El punto del papel que estaba bajo los dedos sigue bajo ellos.
        val px = cx + (x - w / 2.0) / ppu; val py = cy - (y - h / 2.0) / ppu
        val nx = px - (x + dx - w / 2.0) / p1; val ny = py + (y + dy - h / 2.0) / p1
        return HojaView(nx.coerceIn(b.x0, b.x1), ny.coerceIn(b.y0, b.y1), p1)
    }

    companion object {
        const val MAX_ZOOM = 80.0
        fun fitScale(b: Box, w: Int, h: Int) = minOf(w / b.w.coerceAtLeast(1e-9), h / b.h.coerceAtLeast(1e-9)) * 0.96
        fun all(b: Box, w: Int, h: Int) = HojaView((b.x0 + b.x1) / 2, (b.y0 + b.y1) / 2, fitScale(b, w, h))
    }
}

/** Pinta una hoja en un lienzo: papel blanco y todo con los colores de siempre sobre lo claro. */
internal class HojaPainter(private val cv: Canvas, private val w: Int, private val h: Int, dp: Float) : HojaSink {
    private val p = PlanCanvas(0.9f * dp, 3 * dp, { rgb -> planColor(rgb, false) or OPAQUE }, OPAQUE or 0xFFFFFF).also {
        it.cv = cv
        // Impreso: los rellenos, macizos.
        it.solid = true
    }
    private val tx = PlanTexter()
    private val min = 2.6f * dp
    override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) = p.lines(rgb, lw, pts, n)
    override fun pattern(rgb: Int, lw: Int, pts: FloatArray, n: Int) = p.pattern(rgb, lw, pts, n)
    override fun points(rgb: Int, pts: FloatArray, n: Int) = p.points(rgb, pts, n)
    override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) = p.fill(rgb, wipe, xy, ring, rings)
    override fun fills(rgb: Int, xy: FloatArray, ring: IntArray, rings: Int) = p.fills(rgb, xy, ring, rings)
    override fun wide(rgb: Int, px: Float, xy: FloatArray, n: Int, closed: Boolean) = p.wide(rgb, px, xy, n, closed)
    override fun pic(p: PicData, c: FloatArray) = this.p.pic(p, c)

    override fun clip(xy: FloatArray?) = p.clip(xy)
    override val solid get() = true

    override fun texts(d: DxfDrawing, lines: PlanLines, v: View2D, fit: Fit, visible: BooleanArray) {
        val k = v.ppm * fit.scale
        val turn = fit.rotDeg
        tx.start(6000, 12_000)
        for ((i, t) in d.texts.withIndex()) {
            if (t.layer in visible.indices && !visible[t.layer]) continue
            val px = (t.h * k).toFloat()
            if (px < PlanTexter.TINY || px > 1500f) continue
            val q = fit.map(P(t.x, t.y))
            val x = v.sx(q); val y = v.sy(q)
            val reach = PlanTexter.reach(t, px)
            if (x < -reach || y < -reach || x > w + reach || y > h + reach || lines.textHidden(i, visible)) continue
            if (!tx.draw(cv, t, x, y, px, v.screenDeg(t.rot + turn), planColor(t.rgb, false) or OPAQUE, min)) break
        }
    }

    private companion object { const val OPAQUE = -0x1000000 }
}

/** Las pestañas de abajo, como en AutoCAD (0.27.1): «Modelo» y una por hoja. [at]: la hoja abierta (nulo: el modelo). */
@Composable
fun HojaTabs(sheets: List<PlanHoja>, at: Int?, onPick: (Int?) -> Unit) {
    val on = if (at == null) 0 else at + 1
    ScrollableTabRow(on, edgePadding = 8.dp) {
        Tab(on == 0, { onPick(null) }, text = { Text("Modelo", maxLines = 1) })
        sheets.forEachIndexed { k, s -> Tab(on == k + 1, { onPick(k) }, text = { Text(s.name, Modifier.widthIn(max = 200.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
    }
}

/**
 * Las hojas del plano recibido (0.27.0), a pantalla completa y encima del editor: cada una como sale impresa, con su rótulo, sus notas y sus
 * ventanas. No cambia el plano. La hoja se dibuja en una imagen fuera del hilo de la pantalla; mientras se mueven los dedos se ve esa imagen
 * corrida o agrandada y, al parar, se dibuja otra vez con todo su detalle.
 */
@Composable
fun HojasDialog(ed: Ed, st: PlanState, d: DxfDrawing) {
    val onClose = { st.hoja = null }
    // Las líneas del plano ya están listas en el editor; con recorte se arman las del plano entero, una sola vez para todas las hojas.
    var noRoom by remember(d) { mutableStateOf(false) }
    val model by produceState(st.lines?.takeIf { it.d === d }, d) {
        if (value?.d !== d) value = st.lines?.takeIf { it.d === d } ?: withContext(Dispatchers.Default) {
            try { PlanLines.of(d) { !isActive } } catch (e: OutOfMemoryError) { noRoom = true; null }
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            val at = st.hoja ?: return@Surface
            val h = d.sheets.getOrNull(at) ?: return@Surface
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClose, Modifier.heightIn(min = 48.dp)) { Text("Volver") }
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(h.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = listOfNotNull(if (d.sheets.size > 1) "Hoja ${at + 1} de ${d.sheets.size}" else null, if (h.cut) "no cupo completa" else null)
                        if (sub.isNotEmpty()) Text(sub.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                }
                key(at) { HojaPage(ed, model, noRoom, d, h, Modifier.weight(1f).fillMaxWidth()) }
                HojaTabs(d.sheets, at) { st.hoja = it }
            }
        }
    }
}

private const val NO_ROOM = "Esta hoja no cupo en la memoria de este teléfono."

private class Shot(val bmp: Bitmap, val v: HojaView)

@Composable
private fun HojaPage(ed: Ed, model: PlanLines?, noRoom: Boolean, d: DxfDrawing, h: PlanHoja, modifier: Modifier) {
    val dp = LocalDensity.current.density
    var size by remember { mutableStateOf(IntSize.Zero) }
    var view by remember { mutableStateOf<HojaView?>(null) }
    var shot by remember { mutableStateOf<Shot?>(null) }
    var whole by remember { mutableStateOf<Shot?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    val base = ed.sk.base
    val visible = remember(d, base?.vis, base?.freeze) { BooleanArray(d.layers.size) { base?.visible(d.layers[it].name, d.layers[it].visible) ?: d.layers[it].visible } }
    val hoja by produceState<HojaLines?>(null, d, h, model) {
        val m = model?.takeIf { it.d === d }
        value = if (m == null) null else withContext(Dispatchers.Default) {
            try { HojaLines(d, h, m) } catch (e: OutOfMemoryError) { error = NO_ROOM; null }
        }
    }
    val box = hoja?.box
    LaunchedEffect(hoja, size, visible) {
        val hl = hoja ?: return@LaunchedEffect
        val b = hl.box
        if (b == null || !(b.w > 0) || !(b.h > 0)) { error = "Esta hoja está vacía."; busy = false; return@LaunchedEffect }
        if (size.width < 10 || size.height < 10) return@LaunchedEffect
        if (view == null) view = HojaView.all(b, size.width, size.height)
        suspend fun render(v: HojaView): Shot? = withContext(Dispatchers.Default) {
            try {
                val bmp = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
                val cv = Canvas(bmp)
                val vv = v.view(size.width, size.height)
                // El papel, con un borde blanco alrededor de lo dibujado.
                val m = 0.01 * maxOf(b.w, b.h)
                val a = P(b.x0 - m, b.y1 + m); val z = P(b.x1 + m, b.y0 - m)
                cv.drawRect(vv.sx(a), vv.sy(a), vv.sx(z), vv.sy(z), Paint().apply { color = android.graphics.Color.WHITE })
                hl.draw(vv, size.width.toFloat(), size.height.toFloat(), visible, HojaPainter(cv, size.width, size.height, dp)) { !isActive }
                if (isActive) { error = null; Shot(bmp, v) } else null
            // Al acercar sin memoria se sigue viendo la hoja entera; el aviso, solo si ni ella cupo.
            } catch (e: OutOfMemoryError) { if (whole == null) error = NO_ROOM; null }
        }
        // La hoja entera queda siempre debajo: al correr la vista no se ve un hueco.
        whole = render(HojaView.all(b, size.width, size.height))
        busy = false
        snapshotFlow { view }.collectLatest { v ->
            if (v == null) return@collectLatest
            if (whole?.v == v) { shot = null; return@collectLatest }
            delay(90)
            render(v)?.let { shot = it }
        }
    }
    val back = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier.background(back).clipToBounds().onSizeChanged { if (it != size) { size = it; view = null; shot = null; whole = null } }
        .pointerInput(box, size) {
            val b = box ?: return@pointerInput
            val fit = HojaView.fitScale(b, size.width, size.height)
            detectTransformGestures { c, pan, zoom, _ -> view = view?.moved(pan.x, pan.y, zoom, c.x, c.y, size.width, size.height, b, fit) }
        }
        .pointerInput(box, size) {
            val b = box ?: return@pointerInput
            val fit = HojaView.fitScale(b, size.width, size.height)
            detectTapGestures(onDoubleTap = { o: Offset ->
                val v = view ?: return@detectTapGestures
                // Dos toques acercan a ese punto; ya muy cerca, vuelven a la hoja entera.
                view = if (v.ppu > fit * 12) HojaView.all(b, size.width, size.height)
                else v.moved(size.width / 2f - o.x, size.height / 2f - o.y, 3f, o.x, o.y, size.width, size.height, b, fit)
            })
        }) {
        Canvas(Modifier.fillMaxSize()) {
            val v = view ?: return@Canvas
            drawIntoCanvas { c ->
                val m = Matrix(); val pt = Paint(Paint.FILTER_BITMAP_FLAG)
                fun put(s: Shot) {
                    // De la vista con que se hizo la imagen a la de ahora.
                    val k = (v.ppu / s.v.ppu).toFloat()
                    m.setScale(k, k)
                    m.postTranslate(((s.v.cx - v.cx) * v.ppu + size.width / 2.0 - k * size.width / 2.0).toFloat(), ((v.cy - s.v.cy) * v.ppu + size.height / 2.0 - k * size.height / 2.0).toFloat())
                    c.nativeCanvas.drawBitmap(s.bmp, m, pt)
                }
                val s = shot
                val w = whole
                if (w != null && (s == null || s.v != v)) put(w)
                if (s != null) put(s)
            }
        }
        val er = error ?: if (noRoom) NO_ROOM else null
        if (er != null) Text(er, Modifier.align(Alignment.Center).padding(24.dp), style = MaterialTheme.typography.bodyLarge)
        else if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
    }
}
