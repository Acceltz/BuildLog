package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Rojo, naranja, amarillo, verde, cian, azul, café, negro, blanco. */
val annColors = listOf(0xFFE53935, 0xFFFB8C00, 0xFFFDD835, 0xFF43A047, 0xFF00BCD4, 0xFF1E88E5, 0xFF795548, 0xFF000000, 0xFFFFFFFF).map { it.toInt() }

private val tools = listOf("move" to "Mover", "edit" to "Editar", "pen" to "Lápiz", "arrow" to "Flecha", "line" to "Línea",
    "rect" to "Rectángulo", "circle" to "Círculo", "text" to "Nota", "filter" to "Filtros")

/** Anotaciones rápidas: un toque las pone en el centro de la foto, listas para arrastrarlas a su sitio. */
private val quickNotes = listOf("Fisura", "Grieta", "Hundimiento", "Bache", "Humedad", "Filtración", "Desprendimiento",
    "Falta señalización", "Material", "Pendiente", "No conforme", "Corregido", "Conforme ✓", "Ver detalle")
private val sizes = listOf(0.6f to "Pequeño", 1f to "Mediano", 1.6f to "Grande", 2.4f to "Muy grande")

/**
 * Fotos ya leídas en el anotador (la de ahora y sus vecinas). Al pasar de una foto a otra (‹ ›) se veía un cuadro vacío
 * mientras se leía la nueva (etapa 3); ahora la siguiente y la anterior se leen antes y salen enseguida. Hasta 1/8 de la
 * memoria de la app (máx. 48 MB; cada foto leída ocupa unos 12 MB); se vacía al salir del anotador.
 */
private object AnnPhotos {
    private val cache = object : android.util.LruCache<String, android.graphics.Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).coerceIn(8L shl 20, 48L shl 20).toInt()) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.byteCount
    }
    private fun key(f: java.io.File) = f.path + "|" + f.lastModified()
    fun peek(f: java.io.File): android.graphics.Bitmap? = cache.get(key(f))
    fun load(f: java.io.File): android.graphics.Bitmap? = peek(f) ?: Img.load(f, 2000)?.also { cache.put(key(f), it) }
    /** Caben [n] fotos como [b] a la vez. */
    fun fits(b: android.graphics.Bitmap, n: Int) = cache.maxSize().toLong() >= n.toLong() * b.byteCount
    fun clear() = cache.evictAll()
}

/**
 * Anotar una foto. [siblings]: las fotos del mismo informe en orden, para pasar a la anterior o la siguiente
 * (los cambios se guardan solos al pasar). [onOpen] abre otra foto en esta misma pantalla.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnnotateScreen(vm: MainVm, item: ItemE, siblings: List<ItemE>, onOpen: (Long) -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState(remember(item.photo) { AnnPhotos.peek(Img.file(ctx, item.photo)) }, item.photo) {
        if (value == null) value = withContext(Dispatchers.IO) { AnnPhotos.load(Img.file(ctx, item.photo)) }
    }
    val original = remember { AnnJson.parse(item.ann) }
    // Borrador (P3): los trazos sin guardar quedan en un archivo mientras se dibuja. Si Android vuelve a crear la pantalla (tamaño
    // de letra, pantalla dividida) o la app se cierra antes de guardar, vuelven al abrir otra vez esta foto.
    val drafts = remember { Drafts.dir(ctx) }
    val draft = remember { Drafts.read(drafts, "ann", item.id) }
    val anns = remember { mutableStateListOf<Ann>().apply { addAll(draft?.get("ann")?.let(AnnJson::parse) ?: original) } }
    var size by remember { mutableFloatStateOf(1f) }
    var askDiscard by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(draft?.get("filter") ?: item.filter) }
    val dirty = anns.toList() != original || filter != item.filter
    var left by remember { mutableStateOf(false) }
    /** Se sale de la foto (guardando o descartando): ya no hay borrador. */
    fun drop() { left = true; Drafts.clear(drafts, "ann", item.id) }
    LaunchedEffect(anns.toList(), filter) {
        if (left) return@LaunchedEffect
        if (!dirty) Drafts.clear(drafts, "ann", item.id)
        else { kotlinx.coroutines.delay(400); if (!left) Drafts.write(drafts, "ann", item.id, mapOf("ann" to AnnJson.write(anns), "filter" to filter)) }
    }
    var opened by rememberSaveable { mutableStateOf(false) } // al volver a crear la pantalla no se avisa: no se perdió nada
    LaunchedEffect(Unit) { if (!opened && draft != null && dirty) vm.message = "Volvieron las anotaciones sin guardar de esta foto."; opened = true }
    var tool by remember { mutableStateOf("pen") }
    var color by remember { mutableIntStateOf(annColors[0]) }
    var preview by remember { mutableStateOf<Ann?>(null) }
    var sel by remember { mutableIntStateOf(-1) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    var textPos by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var textEdit by remember { mutableIntStateOf(-1) } // índice de la nota que se está editando, -1 = nueva
    var textVal by remember { mutableStateOf("") }
    var sharing by remember { mutableStateOf(false) }
    val idx = siblings.indexOfFirst { it.id == item.id }
    // Con la foto ya a la vista se leen la siguiente y (si cabe en la memoria) la anterior.
    LaunchedEffect(bmp != null, idx) {
        val b = bmp ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            siblings.getOrNull(idx + 1)?.let { AnnPhotos.load(Img.file(ctx, it.photo)) }
            if (AnnPhotos.fits(b, 3)) siblings.getOrNull(idx - 1)?.let { AnnPhotos.load(Img.file(ctx, it.photo)) }
        }
    }

    fun current() = item.copy(ann = AnnJson.write(anns), filter = filter)
    fun save() { if (dirty) vm.saveItem(current()); drop() } // siempre antes de salir de la foto
    fun leave() { if (dirty) askDiscard = true else { drop(); AnnPhotos.clear(); vm.back() } }
    fun open(j: Int) { if (j in siblings.indices) { save(); onOpen(siblings[j].id) } }
    androidx.activity.compose.BackHandler { leave() }

    Scaffold(topBar = {
        // Con varias fotos, al lado de Cancelar, las flechas, Compartir y Guardar no cabe ni «2/5» con la letra grande (V3 de
        // la pasada de caos de la 0.16.0): el número de la foto va sobre la foto, y la barra queda sin título.
        TopAppBar(title = { if (siblings.size <= 1) Text("Anotar", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            navigationIcon = { TextButton(onClick = { leave() }) { Text("Cancelar") } },
            actions = {
                if (siblings.size > 1) {
                    IconButton(enabled = idx > 0, onClick = { open(idx - 1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Foto anterior") }
                    IconButton(enabled = idx in 0 until siblings.size - 1, onClick = { open(idx + 1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Foto siguiente") }
                }
                IconButton(onClick = { sharing = true }) { Icon(Icons.Default.Share, "Compartir") }
                TextButton(onClick = { save(); AnnPhotos.clear(); vm.back() }) { Text("Guardar") }
            })
    }) { pad ->
        // Herramientas: arriba de la foto (de pie) o en una columna a su lado (acostado; V2 de la pasada de caos de la 0.16.0: arriba y
        // abajo se comían casi todo el alto y la foto quedaba diminuta).
        val toolsUi: @Composable ColumnScope.() -> Unit = {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tools.forEach { (k, l) -> FilterChip(selected = tool == k, onClick = { tool = k; if (k != "edit") sel = -1 }, label = { Text(l) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                annColors.forEach { c ->
                    Box(Modifier.size(30.dp).background(Color(c), CircleShape)
                        .border(if (c == color) 3.dp else 1.dp, if (c == color) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape)
                        .pointerInput(c, sel) { detectTapGestures { color = c; if (sel in anns.indices) anns[sel] = anns[sel].copy(c = c) } })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                sizes.forEach { (z, l) ->
                    FilterChip(selected = size == z, onClick = { size = z; if (sel in anns.indices) anns[sel] = anns[sel].copy(z = z) }, label = { Text(l) })
                }
                TextButton(enabled = anns.isNotEmpty(), onClick = { anns.removeAt(anns.size - 1); sel = -1 }) { Text("Deshacer") }
                TextButton(onClick = { scale = 1f; offset = Offset.Zero }) { Text("Restablecer zoom") }
            }
            // Fila de altura fija: si cambiara de alto, la foto se correría bajo el dedo y el arrastre caería en otro sitio.
            Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (tool == "filter") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PhotoFilter.all.forEach { (k, l) -> FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text(l) }) }
                    }
                } else if (sel in anns.indices) {
                    Text("Arrástrala para moverla.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    if (anns[sel].t == "text") TextButton(onClick = { textEdit = sel; textVal = anns[sel].s; textPos = anns[sel].p[0] to anns[sel].p[1] }) { Text("Editar texto") }
                    TextButton(onClick = { anns.removeAt(sel); sel = -1 }) { Text("Borrar", color = MaterialTheme.colorScheme.error) }
                } else Text(when (tool) {
                    "edit" -> "Toca una anotación para escogerla y cambiarle color o tamaño."
                    "move" -> "Pellizca con dos dedos para acercar; arrastra para recorrer."
                    "text" -> "Toca la foto donde va la nota."
                    else -> "Dibuja con un dedo; pellizca con dos para acercar."
                }, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
        }
        val photoUi: @Composable (Modifier) -> Unit = { m ->
            Box(m.background(Color(0xFF222222)).onSizeChanged { area = it }) {
                val b = bmp
                if (b == null) {
                    if (!Img.file(ctx, item.photo).exists()) Text("Falta la imagen", color = Color.White, modifier = Modifier.align(Alignment.Center))
                } else {
                    val s0 = minOf(area.width.toFloat() / b.width, area.height.toFloat() / b.height)
                    val iw = b.width * s0
                    val ih = b.height * s0
                    val il = (area.width - iw) / 2f
                    val it = (area.height - ih) / 2f
                    val aspect = b.width.toFloat() / b.height
                    fun rel(pos: Offset): Pair<Float, Float> {
                        val cx = (pos.x - offset.x) / scale
                        val cy = (pos.y - offset.y) / scale
                        return ((cx - il) / iw).coerceIn(0f, 1f) to ((cy - it) / ih).coerceIn(0f, 1f)
                    }
                    Box(Modifier.fillMaxSize().pointerInput(tool, color, size, area) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var multi = false
                            var cur: Ann? = null
                            val start = rel(down.position)
                            var last = start
                            if (tool == "pen") cur = Ann("pen", color, listOf(start.first, start.second), z = size)
                            if (tool in listOf("line", "arrow", "rect", "circle")) cur = Ann(tool, color, listOf(start.first, start.second, start.first, start.second), z = size)
                            if (tool == "edit") {
                                // Tocar sobre la escogida la mueve; tocar otra la escoge; tocar en vacío suelta.
                                val h = AnnGeom.hit(anns, start.first, start.second, aspect)
                                if (h != sel) sel = h
                            }
                            preview = cur
                            var moved = false
                            var penAt = down.position
                            do {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.filter { c -> c.pressed }
                                if (pressed.size >= 2) {
                                    if (!multi) { multi = true; cur = null; preview = null }
                                    val z = ev.calculateZoom()
                                    val pan = ev.calculatePan()
                                    val cen = ev.calculateCentroid()
                                    val ns = (scale * z).coerceIn(1f, 8f)
                                    offset = cen - (cen - offset) * (ns / scale) + pan
                                    scale = ns
                                    if (scale == 1f) offset = Offset.Zero
                                    ev.changes.forEach { c -> c.consume() }
                                } else if (!multi && pressed.size == 1) {
                                    val ch = pressed[0]
                                    if ((ch.position - down.position).getDistance() > 8f) moved = true
                                    val r = rel(ch.position)
                                    when (tool) {
                                        "move" -> if (scale > 1f) offset += (ch.position - ch.previousPosition)
                                        "edit" -> if (sel in anns.indices) anns[sel] = AnnGeom.move(anns[sel], r.first - last.first, r.second - last.second)
                                        "pen" -> if ((ch.position - penAt).getDistance() > 5f) {
                                            cur = cur?.copy(p = cur!!.p + listOf(r.first, r.second)); penAt = ch.position
                                        }
                                        "line", "arrow", "rect", "circle" -> cur = cur?.copy(p = listOf(start.first, start.second, r.first, r.second))
                                    }
                                    last = r
                                    preview = cur
                                    ch.consume()
                                }
                            } while (ev.changes.any { c -> c.pressed })
                            if (tool == "pen" && cur != null && cur!!.p.size >= 4 && (last.first != cur!!.p[cur!!.p.size - 2] || last.second != cur!!.p.last()))
                                cur = cur!!.copy(p = cur!!.p + listOf(last.first, last.second)) // que termine donde se levantó el dedo
                            val done = cur
                            // Una figura sin arrastrar (un toque) no se guarda, salvo el punto del lápiz.
                            if (!multi && done != null && (moved || done.t == "pen")) anns.add(done)
                            if (!multi && tool == "text" && !moved) { textEdit = -1; textPos = start; textVal = "" }
                            preview = null
                        }
                    }) {
                        Canvas(Modifier.fillMaxSize().graphicsLayer {
                            scaleX = scale; scaleY = scale
                            translationX = offset.x; translationY = offset.y
                            transformOrigin = TransformOrigin(0f, 0f)
                        }) {
                            drawIntoCanvas { c ->
                                c.nativeCanvas.drawBitmap(b, null, android.graphics.RectF(il, it, il + iw, it + ih), PhotoFilter.paint(filter))
                                // Recortado al borde de la foto: así se ve lo mismo que en el PDF (un texto que se sale queda cortado ahí también).
                                c.nativeCanvas.save()
                                c.nativeCanvas.clipRect(il, it, il + iw, it + ih)
                                AnnDraw.draw(c.nativeCanvas, anns.toList() + listOfNotNull(preview), il, it, iw, ih)
                                c.nativeCanvas.restore()
                                if (sel in anns.indices) AnnDraw.drawSelection(c.nativeCanvas, anns[sel], il, it, iw, ih)
                            }
                        }
                    }
                }
                if (siblings.size > 1 && idx >= 0) Text("${idx + 1}/${siblings.size}", Modifier.align(Alignment.TopStart).padding(8.dp)
                    .background(Color(0x99000000), androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                    color = Color.White, style = MaterialTheme.typography.titleMedium)
            }
        }
        val quickUi: @Composable ColumnScope.() -> Unit = {
            Text("Anotación rápida (toca una y arrástrala a su sitio)", Modifier.padding(start = 12.dp, top = 4.dp), style = MaterialTheme.typography.labelSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                quickNotes.forEach { q ->
                    AssistChip(onClick = {
                        anns.add(Ann("text", color, listOf(0.35f, 0.5f), q, size))
                        tool = "edit"; sel = anns.size - 1
                    }, label = { Text(q) })
                }
            }
        }
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            val side = minOf(340.dp, maxWidth * 0.45f)
            if (maxWidth > maxHeight) Row(Modifier.fillMaxSize()) {
                Column(Modifier.width(side).fillMaxHeight().verticalScroll(rememberScrollState())) { toolsUi(); quickUi() }
                photoUi(Modifier.weight(1f).fillMaxHeight())
            } else Column(Modifier.fillMaxSize()) {
                toolsUi()
                photoUi(Modifier.weight(1f).fillMaxWidth())
                quickUi()
            }
        }
    }
    if (textPos != null) {
        AlertDialog(onDismissRequest = { textPos = null }, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false), 
            title = { Text(if (textEdit >= 0) "Editar nota" else "Nota de texto") },
            text = { TextBox(textVal, { textVal = it }, "Texto", Limits.ANN_TEXT, singleLine = false, voice = true) },
            confirmButton = {
                TextButton(onClick = {
                    val p = textPos!!
                    if (textEdit in anns.indices) {
                        if (textVal.isNotBlank()) anns[textEdit] = anns[textEdit].copy(s = textVal) else { anns.removeAt(textEdit); sel = -1 }
                    } else if (textVal.isNotBlank()) anns.add(Ann("text", color, listOf(p.first, p.second), textVal, size))
                    textPos = null; textEdit = -1
                }) { Text(if (textEdit >= 0) "Guardar" else "Añadir") }
            },
            dismissButton = { TextButton(onClick = { textPos = null; textEdit = -1 }) { Text("Cancelar") } })
    }
    if (sharing) ShareItemDialog(vm, current(), siblings) { sharing = false }
    if (askDiscard) {
        AlertDialog(onDismissRequest = { askDiscard = false },
            title = { Text("¿Descartar cambios?") },
            text = { Text("Hiciste anotaciones que no has guardado.") },
            confirmButton = { TextButton(onClick = { askDiscard = false; save(); AnnPhotos.clear(); vm.back() }) { Text("Guardar") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { askDiscard = false; drop(); AnnPhotos.clear(); vm.back() }) { Text("Descartar") }
                    TextButton(onClick = { askDiscard = false }) { Text("Seguir editando") }
                }
            })
    }
}

/**
 * Compartir un elemento: vista previa y los interruptores «Información», «Anotaciones» y «Marca».
 * [mates]: lo del informe de [item] (para el número de la foto en la marca).
 */
@Composable
fun ShareItemDialog(vm: MainVm, item: ItemE, mates: List<ItemE>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val st = vm.settings
    var info by remember { mutableStateOf(true) }
    var ann by remember { mutableStateOf(true) }
    var stamp by remember { mutableStateOf(st.stamp) }
    val group = vm.groupNameOf(item)
    val reports = vm.reports.collectAsStateCompat()
    val lines = if (stamp) Stamp.lines(ctx, item, group, st, reports.firstOrNull { it.id == item.reportId },
        Stamp.number(mates, item)) else emptyList()
    val isPhoto = item.type == "photo"
    val prev by produceState<android.graphics.Bitmap?>(null, item, info, ann, lines) {
        value = if (!isPhoto) null else withContext(Dispatchers.IO) { ItemShare.render(ctx, item, info, ann, 700, lines, st.stationLbl()) }
    }
    AlertDialog(onDismissRequest = onClose, title = { Text("Compartir") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isPhoto) {
                    prev?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 300.dp)) }
                        ?: Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    Sw("Información (fecha, título y nota)", info) { info = it }
                    Sw("Anotaciones", ann) { ann = it }
                    Sw("Marca (${Stamp.summary(st)})", stamp) { stamp = it }
                } else Text(listOf(item.title, item.body).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { "(texto vacío)" }, maxLines = 8)
            }
        },
        confirmButton = { TextButton(onClick = { ItemShare.share(ctx, item, info, ann, lines, st.stationLbl()); onClose() }) { Text("Compartir") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } })
}
