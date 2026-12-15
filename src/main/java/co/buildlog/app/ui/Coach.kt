package co.buildlog.app.ui

import co.buildlog.app.*
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Instrucciones guiadas: oscurece la app, resalta el elemento del paso con un recuadro y lo explica en una tarjeta.
 * Cada paso señala un elemento marcado con [coach] (o es solo una tarjeta centrada). [CoachStep.go] lleva a la pantalla del paso.
 */
data class CoachStep(
    val target: String?,
    val title: String,
    val text: String,
    /** Se ejecuta al llegar al paso (navegar, abrir una sección). */
    val go: (MainVm) -> Unit = {},
    /** Si da falso, el paso se salta (p. ej. los de crear equipo cuando ya hay uno). */
    val show: (Context) -> Boolean = { true },
)

data class Tour(val id: String, val title: String, val about: String, val steps: List<CoachStep>)

object Coach {
    var tour by mutableStateOf<Tour?>(null)
    var step by mutableIntStateOf(0)
    /** Dónde está cada elemento señalable (en coordenadas de la ventana). */
    val rects = mutableStateMapOf<String, Rect>()
    val active: CoachStep? get() = tour?.steps?.getOrNull(step)

    fun start(t: Tour, vm: MainVm, c: Context) { tour = t; step = -1; next(vm, c) }
    fun stop() { tour = null }

    fun next(vm: MainVm, c: Context) {
        val t = tour ?: return
        var k = step + 1
        while (k < t.steps.size && !t.steps[k].show(c)) k++
        if (k >= t.steps.size) { stop(); return }
        step = k
        t.steps[k].go(vm)
    }
}

/** Marca un elemento para que las instrucciones lo puedan señalar; si es el del paso actual, se desplaza para que se vea. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.coach(key: String): Modifier = composed {
    val req = remember { BringIntoViewRequester() }
    DisposableEffect(key) { onDispose { Coach.rects.remove(key) } }
    val isActive = Coach.active?.target == key
    LaunchedEffect(isActive) { if (isActive) { delay(120); runCatching { req.bringIntoView() } } }
    this.bringIntoViewRequester(req).onGloballyPositioned { Coach.rects[key] = it.boundsInRoot() }
}

@Composable
fun CoachOverlay(vm: MainVm) {
    val t = Coach.tour ?: return
    val s = Coach.active ?: return
    val ctx = LocalContext.current
    val dens = LocalDensity.current
    val target = s.target?.let { Coach.rects[it] }
    // Si el elemento no aparece enseguida (otra pantalla, oculto), el paso se muestra como tarjeta centrada.
    var waited by remember(Coach.step) { mutableStateOf(s.target == null) }
    LaunchedEffect(Coach.step) { if (s.target != null) { delay(700); waited = true } }
    if (target == null && !waited) return
    val appear by animateFloatAsState(1f, tween(200), label = "coach")
    var size by remember { mutableStateOf(IntSize.Zero) }
    val total = t.steps.count { it.show(ctx) }
    val idx = t.steps.take(Coach.step + 1).count { it.show(ctx) }
    val last = t.steps.drop(Coach.step + 1).none { it.show(ctx) }
    val hole = target?.inflate(with(dens) { 6.dp.toPx() })
    val primary = MaterialTheme.colorScheme.primary
    // Los toques fuera de la tarjeta no hacen nada: se avanza solo con los botones.
    Box(Modifier.fillMaxSize().onSizeChanged { size = it }.pointerInput(Unit) { detectTapGestures { } }) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = appear }) {
            drawRect(Color.Black.copy(alpha = 0.6f))
            if (hole != null) {
                val r = CornerRadius(12.dp.toPx())
                drawRoundRect(Color.Transparent, hole.topLeft, hole.size, r, blendMode = BlendMode.Clear)
                drawRoundRect(primary, hole.topLeft, hole.size, r, style = Stroke(2.dp.toPx()))
            }
        }
        // Tarjeta: debajo del recuadro si está en la mitad de arriba, encima si está abajo, al centro si no hay recuadro.
        val gap = with(dens) { 12.dp.toPx() }
        val card = @Composable { m: Modifier -> CoachCard(s, idx, total, last, m, onNext = { Coach.next(vm, ctx) }) }
        val side = Modifier.fillMaxWidth().widthIn(max = 480.dp).padding(horizontal = 16.dp)
        when {
            hole == null -> Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) { card(side) }
            hole.center.y < size.height * 0.5f -> Box(Modifier.fillMaxSize().padding(top = with(dens) { (hole.bottom + gap).toDp() }),
                contentAlignment = Alignment.TopCenter) { card(side) }
            else -> Box(Modifier.fillMaxSize().padding(bottom = with(dens) { (size.height - hole.top + gap).toDp() }),
                contentAlignment = Alignment.BottomCenter) { card(side) }
        }
    }
}

@Composable
private fun CoachCard(s: CoachStep, idx: Int, total: Int, last: Boolean, modifier: Modifier, onNext: () -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            Text("Paso $idx de $total", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(s.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(end = 8.dp))
            Spacer(Modifier.height(6.dp))
            Text(s.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!last) TextButton(onClick = { Coach.stop() }) { Text("Omitir") }
                Spacer(Modifier.weight(1f))
                Button(onClick = onNext) { Text(if (last) "Finalizar" else "Siguiente") }
            }
        }
    }
}

/** Lista de recorridos de instrucciones. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(vm: MainVm) {
    val ctx = LocalContext.current
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle("Tutorial") }, navigationIcon = {
            IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
        })
    }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Etapa 7: los avisos, recorridos y frases de ayuda vienen apagados; aquí se prenden.
            Text("Ayudas automáticas (vienen apagadas)", style = MaterialTheme.typography.titleSmall)
            for (k in Tips.K.entries) Column {
                Sw(k.label, Tips.on(ctx, k)) { Tips.set(ctx, k, it) }
                Text(k.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
            // 0.19.0: las instrucciones de lo nuevo (pedido del usuario: «actualiza el menú de instrucciones»).
            Text("Instrucciones", style = MaterialTheme.typography.titleSmall)
            var sketchHelp by remember { mutableStateOf(false) }
            Card(onClick = { sketchHelp = true }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Editor de planos", style = MaterialTheme.typography.titleMedium)
                    Text("Mover, escoger con ventana, cubo de vista, imanes, cursor separado, unidades, escalar con una medida, revisar " +
                        "vías con la norma, bloques en 3D y bloques propios. También en el editor: «Más (⋮) › Ayuda».", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (sketchHelp) co.buildlog.app.sketch.SketchHelpDialog { sketchHelp = false }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Pantalla de la cámara", style = MaterialTheme.typography.titleMedium)
                    Text("En «Configuración › Cámara y marca › Pantalla de la cámara» escoges qué botones se ven (hasta dejar solo el " +
                        "obturador y la marca), el orden de los de arriba y de qué lado va la última foto. El obturador, el engranaje y " +
                        "«Listo» siempre se ven; ocultar la marca de la pantalla no la quita de la foto.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            HorizontalDivider()
            Text("Recorridos", style = MaterialTheme.typography.titleSmall)
            Text("Cada recorrido señala los botones sobre la app, paso a paso. No modifica tus datos.",
                style = MaterialTheme.typography.bodyMedium)
            for (t in Tours.all(vm)) {
                Card(onClick = { Coach.start(t, vm, ctx) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(t.title, style = MaterialTheme.typography.titleMedium)
                        Text(t.about, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
