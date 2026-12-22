package co.buildlog.app.sketch.three

import android.content.Context
import android.graphics.Paint
import android.graphics.RectF
import android.location.Location
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import co.buildlog.app.sketch.Coords
import co.buildlog.app.sketch.FloatChip
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Proj
import co.buildlog.app.sketch.RoundAction
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.SketchGlyph
import co.buildlog.app.sketch.TrayItem
import co.buildlog.app.sketch.ViewCube
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfReader
import co.buildlog.app.sketch.dxfin.PlanStore
import co.buildlog.app.sketch.floatColor
import co.buildlog.app.sketch.landxml.LandContours
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Cuántas veces se puede exagerar la altura (las vías son casi planas: a ×1 el relieve casi no se nota). */
private val TALL = doubleArrayOf(1.0, 2.0, 5.0, 10.0)

/**
 * La escena 3D del plano recibido de [s]: de sus datos si es un LandXML (ya están leídos en [d]) o leyendo el archivo otra vez, ahora
 * con las alturas, si es un DXF o un DWG. Ya puesta en el sistema del esquema. Lanza [DxfError] con lo que se le dice al usuario.
 */
internal fun loadScene(c: Context, s: Sketch, d: DxfDrawing, progress: (Float) -> Unit, cancelled: () -> Boolean): Scene3 {
    val base = s.base ?: throw DxfError("El plano no está abierto.")
    val lim = DxfLimits.forDevice(File(c.cacheDir, "planos-tmp"))
    // Un LandXML ya está en metros: su ubicación no cambia las cotas.
    d.land?.let { return LandScene.build(it, lim, base.roles, cancelled).placed(base.fit) }
    val f = PlanStore.file(PlanStore.dir(c), base.file)?.takeIf { it.exists() } ?: throw DxfError("El archivo del plano no está en este teléfono.")
    val len = f.length().coerceAtLeast(1L)
    // El plano de siempre sigue en memoria: esta lectura va con lo que queda.
    val room = (lim.maxVertices - d.lines.vertices / 2).coerceAtLeast(lim.maxVertices / 4)
    val x = f.inputStream().use { DxfReader.read(it, lim.copy(three = true, maxVertices = room), progress = { b -> progress(b.toFloat() / len) }, cancelled = cancelled) }
    if (cancelled()) throw CancellationException("Lectura cancelada")
    val three = x.three ?: throw DxfError("Este plano no trae nada que se pueda ver en 3D.")
    return PlanScene.build(three, x.layers, cut = x.info.limit != null || x.info.leftOut > 0) { l -> base.visible(l.name, l.visible) }.placed(base.fit, Scene3.units(base.fit.scale, x.info.insUnits.takeIf { it != 0 }?.let(DxfReader::unitToMeters)))
}

/** «Ver en 3D» (0.26.0): a pantalla completa, encima del editor; no cambia el plano. [me]: dónde está quien mira (solo con el plano sobre el mapa). */
@Composable
fun View3Dialog(s: Sketch, d: DxfDrawing, me: Location?, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            val ctx = LocalContext.current
            var scene by remember { mutableStateOf<Scene3?>(null) }
            var error by remember { mutableStateOf<String?>(null) }
            var progress by remember { mutableFloatStateOf(-1f) }
            LaunchedEffect(Unit) {
                if (!Gl3View.works(ctx)) { error = "Este teléfono no puede mostrar planos en 3D."; return@LaunchedEffect }
                // Cerrar la pantalla cancela la lectura.
                try {
                    val r = withContext(Dispatchers.IO) { loadScene(ctx, s, d, { progress = it }) { !isActive } }
                    if (r.isEmpty) error = r.notes.firstOrNull() ?: "Este plano no trae nada que se pueda ver en 3D." else scene = r
                } catch (e: CancellationException) { throw e }
                catch (e: DxfError) { error = e.message }
                catch (e: OutOfMemoryError) { error = "El plano en 3D no cupo en la memoria de este teléfono." }
                catch (e: Exception) { error = "No se pudo armar el plano en 3D." }
            }
            val sc = scene; val er = error
            when {
                er != null -> Waiting(er, null, "Volver", onClose)
                sc == null -> Waiting("Armando el plano en 3D…", progress, "Cancelar", onClose)
                else -> Viewer(sc, s, me, onClose) { error = it }
            }
        }
    }
}

@Composable
private fun Waiting(text: String, progress: Float?, button: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (progress != null) { if (progress in 0f..1f) CircularProgressIndicator({ progress }) else CircularProgressIndicator() }
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        OutlinedButton(onClick, Modifier.heightIn(min = 48.dp)) { Text(button) }
    }
}

@Composable
private fun Viewer(scene: Scene3, s: Sketch, me: Location?, onClose: () -> Unit, onError: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val back = MaterialTheme.colorScheme.surfaceContainerLowest
    val dark = back.luminance() < 0.5f
    val fg = MaterialTheme.colorScheme.onSurface
    var cam by remember { mutableStateOf<Camera3?>(null) }
    val on = remember { mutableStateListOf<Boolean>().apply { addAll(scene.layers.map { it.on }) } }
    var ramp by rememberSaveable { mutableStateOf(scene.rampOn) }
    var curves by rememberSaveable { mutableStateOf(true) }
    var names by rememberSaveable { mutableStateOf(true) }
    var glass by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(false) }
    var hit by remember { mutableStateOf<Hit3?>(null) }
    val step = remember { if (scene.hasSurface) LandContours.interval(scene.zMin.toDouble(), scene.zMax.toDouble()) else 0.0 }

    // «Tú» sobre la superficie (con el plano sobre el mapa): la cota se busca fuera del hilo de la pantalla.
    var you by remember { mutableStateOf<Hit3?>(null) }
    val shown = on.toList()
    // Lo que está prendido ahora: lo que se encuadra y hasta dónde se dibuja.
    val full = remember(shown) { scene.full { shown.getOrElse(it) { false } } }
    LaunchedEffect(full) { val m = Camera3.far(full); cam = cam?.let { if (it.maxDist < m) it.copy(maxDist = m) else it } }
    fun all(c: Camera3) = c.fit(scene.box { on.getOrElse(it) { false } })
    LaunchedEffect(me?.latitude, me?.longitude, shown) {
        val m = me
        you = if (m == null || !s.geo) null else withContext(Dispatchers.Default) {
            val en = Proj.forward(s.crs, m.latitude, m.longitude); val x = en[0] - scene.ox; val y = en[1] - scene.oy
            scene.zAt(x, y) { shown.getOrElse(it) { false } }?.let { Hit3(x, y, it, -1, true) }
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { z -> if (z.width > 0 && z.height > 0) cam = cam?.size(z.width, z.height) ?: Camera3.open(scene, z.width, z.height) }) {
        var view by remember { mutableStateOf<Gl3View?>(null) }
        AndroidView({ c -> Gl3View(c, scene, onError).also { view = it } }, Modifier.fillMaxSize())
        val c = cam
        if (c != null) view?.let { v ->
            val f = Frame3(c, shown.toBooleanArray(), ramp, if (curves) step else 0.0, dark, back.toArgb(), density, full, glass)
            SideEffect { v.show(f) }
        }
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner, view) {
            val v = view
            val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE) v?.onPause() else if (e == Lifecycle.Event.ON_RESUME) v?.onResume() }
            owner.lifecycle.addObserver(o)
            onDispose { owner.lifecycle.removeObserver(o) }
        }

        // Los gestos y los letreros, encima de la vista.
        val glassNow by rememberUpdatedState(glass)
        val txt = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true } }
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Plano en 3D: un dedo gira, dos dedos mueven y acercan" }.pointerInput(scene) {
            var lastUp = 0L; var lastAt = Offset.Zero
            awaitEachGesture {
                val first = awaitFirstDown()
                var moved = false; var many = false; var sum = Offset.Zero
                while (true) {
                    val e = awaitPointerEvent()
                    val down = e.changes.filter { it.pressed && it.previousPressed }
                    if (down.size >= 2) {
                        many = true
                        val a = down[0]; val b = down[1]
                        val p0 = (a.previousPosition + b.previousPosition) / 2f; val p1 = (a.position + b.position) / 2f
                        val d0 = (a.previousPosition - b.previousPosition).getDistance(); val d1 = (a.position - b.position).getDistance()
                        val z = if (d0 > 1f && d1 > 1f) (d1 / d0).toDouble() else 1.0
                        cam = cam?.pinch(p0.x.toDouble(), p0.y.toDouble(), (p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble(), z)
                    } else if (down.size == 1 && !many) {
                        val d = down[0].position - down[0].previousPosition
                        sum += d
                        if (!moved && sum.getDistance() > viewConfiguration.touchSlop) moved = true
                        // Después de dos dedos, el que queda no gira (la vista saltaba al levantar uno).
                        if (moved) cam = cam?.orbit(d.x.toDouble(), d.y.toDouble())
                    }
                    e.changes.forEach { if (it.positionChanged()) it.consume() }
                    if (e.changes.none { it.pressed }) {
                        val up = e.changes[0]
                        val k = cam
                        if (!moved && !many && k != null && up.uptimeMillis - first.uptimeMillis < 500) {
                            val twice = up.uptimeMillis - lastUp < 320 && (up.position - lastAt).getDistance() < 40 * density
                            lastUp = if (twice) 0 else up.uptimeMillis; lastAt = up.position
                            val at = up.position; val vis = on.toList()
                            scope.launch {
                                val h = withContext(Dispatchers.Default) { Pick3.at(scene, k, at.x.toDouble(), at.y.toDouble(), 14.0 * density, glassNow) { vis.getOrElse(it) { false } } }
                                hit = h
                                // Dos toques: ese punto queda en el centro y más cerca.
                                if (twice && h != null) cam = cam?.let { x -> x.look(h.x, h.y, h.z).copy(dist = (x.dist / 2).coerceIn(x.minDist, x.maxDist)) }
                            }
                        }
                        break
                    }
                }
            }
        }) {
            val k = cam ?: return@Canvas
            val out = DoubleArray(3)
            drawIntoCanvas { cv ->
                val nc = cv.nativeCanvas
                fun put(t: String, x: Float, y: Float, color: Int) {
                    txt.style = Paint.Style.STROKE; txt.strokeWidth = 3.5f * density; txt.color = back.toArgb(); nc.drawText(t, x, y, txt)
                    txt.style = Paint.Style.FILL; txt.color = color; nc.drawText(t, x, y, txt)
                }
                txt.textSize = 11.5f * density
                if (names) {
                    // Los de menor rango primero; ni muchos en pantalla ni miles de intentos por cuadro.
                    val taken = ArrayList<RectF>(); var tries = 0
                    for (l in scene.labels) {
                        if (taken.size >= 90 || tries >= 600) break
                        if (shown.getOrNull(l.layer) != true || !k.project(l.x.toDouble(), l.y.toDouble(), l.z.toDouble(), out)) continue
                        val x = out[0].toFloat() + 5 * density; val y = out[1].toFloat() - 5 * density
                        if (x < 0 || y < 0 || x > size.width || y > size.height) continue
                        tries++
                        val r = RectF(x - 6 * density, y - 15 * density, x + txt.measureText(l.text) + 6 * density, y + 6 * density)
                        if (taken.any { RectF.intersects(it, r) }) continue
                        taken += r
                        put(l.text, x, y, fg.toArgb())
                    }
                }
                you?.let { p ->
                    if (k.project(p.x, p.y, p.z, out)) {
                        val o = Offset(out[0].toFloat(), out[1].toFloat())
                        drawCircle(Color.White, 8 * density, o); drawCircle(Color(0xFF1A73E8), 6 * density, o)
                        put("Tú · cota " + Coords.meters(p.z + scene.oz), o.x + 11 * density, o.y + 4 * density, Color(0xFF1A73E8).toArgb())
                    }
                }
                hit?.let { p ->
                    if (k.project(p.x, p.y, p.z, out)) {
                        val x = out[0].toFloat(); val y = out[1].toFloat(); val r = 9 * density
                        for ((col, w) in listOf(Color.White to 4f, Color(0xFFD32F2F) to 2f)) {
                            drawLine(col, Offset(x - r, y), Offset(x + r, y), w * density, StrokeCap.Round); drawLine(col, Offset(x, y - r), Offset(x, y + r), w * density, StrokeCap.Round)
                        }
                    }
                }
            }
        }

        // ---------- barras ----------
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().safeDrawingPadding().padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
            RoundAction("Atrás", onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
            Surface(Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(24.dp), color = floatColor(), shadowElevation = 3.dp) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 5.dp), verticalArrangement = Arrangement.Center) {
                    Text(s.title.ifBlank { "Plano" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Vista 3D · solo ver", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            if (c != null) ViewCube(c.bearing, c.pitch, onOrient = { b, p -> cam = cam?.orient(b, p) }, onHome = { cam = cam?.orient(0.0, 0.0)?.let { all(it) } },
                maxPitch = Camera3.MAX_PITCH)
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            hit?.let { p ->
                val w = P(scene.ox + p.x, scene.oy + p.y)
                Surface(shape = RoundedCornerShape(16.dp), color = floatColor(), shadowElevation = 3.dp) {
                    Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f, fill = false).padding(vertical = 8.dp)) {
                            Text("Cota ${Coords.meters(p.z + scene.oz)} m", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                            Text((if (s.geo) "E ${Coords.meters(w.x)} · N ${Coords.meters(w.y)}" else "X ${Coords.meters(w.x)} · Y ${Coords.meters(w.y)}"),
                                style = MaterialTheme.typography.bodySmall)
                            scene.layers.getOrNull(p.layer)?.let { Text(it.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        IconButton({ hit = null }, Modifier.size(48.dp).semantics { contentDescription = "Cerrar la cota" }) { Text("✕") }
                    }
                }
            } ?: FloatChip("Un dedo gira · dos mueven y acercan · toca para ver la cota")
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = floatColor(), shadowElevation = 4.dp) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    val ex = c?.ex ?: 1.0
                    TrayItem("Altura ×${ex.toInt()}", on = ex > 1.0, onClick = { cam = cam?.tall(TALL[(TALL.indexOfFirst { it == ex } + 1) % TALL.size]) }) { TallGlyph(it) }
                    TrayItem("Capas", onClick = { sheet = true }) { SketchGlyph("layers", Modifier.size(22.dp), it) }
                    TrayItem("Ver todo", onClick = { cam = cam?.let { all(it) } }) { SketchGlyph("zoom", Modifier.size(22.dp), it) }
                }
            }
        }
        if (sheet) Layers(scene, on, ramp, { ramp = it }, curves, { curves = it }, step, glass, { glass = it }, names, { names = it }) { sheet = false }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Layers(scene: Scene3, on: MutableList<Boolean>, ramp: Boolean, onRamp: (Boolean) -> Unit, curves: Boolean, onCurves: (Boolean) -> Unit, step: Double,
                   glass: Boolean, onGlass: (Boolean) -> Unit, names: Boolean, onNames: (Boolean) -> Unit, onClose: () -> Unit) {
    // Solo las capas con algo.
    val used = remember(scene) { val u = scene.parts.map { it.layer }.toSet() + scene.labels.map { it.layer }; scene.layers.indices.filter { it in u } }
    ModalBottomSheet(onDismissRequest = onClose) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text("Capas del 3D", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold) }
            if (scene.hasSurface) {
                item { Switched("Colores por cota", "De verde (${Coords.meters(scene.zMin + scene.oz)} m) a claro (${Coords.meters(scene.zMax + scene.oz)} m)", ramp, onRamp) }
                item { Switched("Curvas de nivel", "Cada ${LandContours.label(step, step)} m", curves, onCurves) }
            }
            if (scene.hasSurface) item { Switched("Terreno transparente", "Para ver lo que va enterrado", glass, onGlass) }
            if (scene.labels.isNotEmpty()) item { Switched("Nombres y abscisas", null, names, onNames) }
            item { HorizontalDivider(Modifier.padding(vertical = 6.dp)) }
            if (used.size > 3) item {
                Row { TextButton({ used.forEach { on[it] = true } }, Modifier.heightIn(min = 48.dp)) { Text("Prender todas") }
                    TextButton({ used.forEach { on[it] = false } }, Modifier.heightIn(min = 48.dp)) { Text("Apagar todas") } }
            }
            items(used) { i -> Switched(scene.layers[i].name, null, on[i]) { on[i] = it } }
            if (scene.notes.isNotEmpty()) {
                item { HorizontalDivider(Modifier.padding(vertical = 6.dp)); Text("Lo que falta en 3D", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
                items(scene.notes) { Text("• $it", Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun Switched(name: String, sub: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(value, role = Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, null)
    }
}

/** El ícono de «Altura»: un relieve con una flecha hacia arriba y hacia abajo. */
@Composable
private fun TallGlyph(color: Color) = Canvas(Modifier.size(22.dp)) {
    val w = size.width; val sw = w * 0.085f
    fun l(ax: Float, ay: Float, bx: Float, by: Float) = drawLine(color, Offset(ax * w, ay * w), Offset(bx * w, by * w), sw, StrokeCap.Round)
    l(.05f, .85f, .3f, .4f); l(.3f, .4f, .45f, .62f); l(.45f, .62f, .55f, .5f); l(.55f, .5f, .68f, .85f)
    l(.86f, .15f, .86f, .85f); l(.76f, .27f, .86f, .15f); l(.96f, .27f, .86f, .15f); l(.76f, .73f, .86f, .85f); l(.96f, .73f, .86f, .85f)
}
