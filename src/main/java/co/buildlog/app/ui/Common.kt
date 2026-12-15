package co.buildlog.app.ui

import co.buildlog.app.*
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.catch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withContext

// ---------- diálogos ----------
@Composable
fun PromptDialog(title: String, label: String, initial: String = "", max: Int, onOk: (String) -> Unit, onCancel: () -> Unit) {
    var v by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false), title = { Text(title) },
        text = { TextBox(v, { v = it }, label, max, voice = true) },
        confirmButton = { TextButton(enabled = v.isNotBlank(), onClick = { onOk(v) }) { Text("Aceptar") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/** Borrar del todo (en la papelera): no se puede deshacer. */
@Composable
fun DeleteDialog(what: String, onConfirm: () -> Unit, onCancel: () -> Unit, detail: String = "Se borra del todo, con sus fotos. No se puede deshacer.") {
    AlertDialog(onDismissRequest = onCancel, title = { Text("Borrar $what") },
        text = { Text(detail) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Borrar del todo") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

@Composable
fun SearchField(v: String, onChange: (String) -> Unit) {
    // Sale al tocar la lupa: el cursor ya queda en el campo, sin tener que tocarlo otra vez (0.21.0, emulador).
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    OutlinedTextField(v, { onChange(Limits.cut(it, Limits.SEARCH)) }, singleLine = true, label = { Text("Buscar") },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = { if (v.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, "Borrar búsqueda") } },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).focusRequester(focus))
}

@Composable
fun RowMenu(onRename: () -> Unit, onDelete: () -> Unit, extra: List<Pair<String, () -> Unit>> = emptyList()) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "Opciones") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("Renombrar") }, onClick = { open = false; onRename() })
            extra.forEach { (t, f) -> DropdownMenuItem(text = { Text(t) }, onClick = { open = false; f() }) }
            DropdownMenuItem(text = { Text("Mover a la papelera") }, onClick = { open = false; onDelete() })
        }
    }
}

/** Ícono de carpeta o de informe (portapapeles), dibujado: la app no trae la librería grande de íconos. */
@Composable
fun Glyph(kind: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        when (kind) {
            "folder" -> {
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.06f, h * 0.22f); lineTo(w * 0.40f, h * 0.22f); lineTo(w * 0.48f, h * 0.32f); lineTo(w * 0.94f, h * 0.32f)
                    lineTo(w * 0.94f, h * 0.82f); lineTo(w * 0.06f, h * 0.82f); close()
                }
                drawPath(p, color)
            }
            "grid" -> {
                val c = w * 0.26f; val g = (w - 3 * c) / 4f
                for (i in 0..2) for (j in 0..2) drawRect(color, androidx.compose.ui.geometry.Offset(g + i * (c + g), g + j * (c + g)), androidx.compose.ui.geometry.Size(c, c))
            }
            "mic" -> {
                val st = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.08f)
                drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.37f, h * 0.08f), androidx.compose.ui.geometry.Size(w * 0.26f, h * 0.5f),
                    androidx.compose.ui.geometry.CornerRadius(w * 0.13f))
                drawArc(color, 0f, 180f, false, androidx.compose.ui.geometry.Offset(w * 0.24f, h * 0.28f), androidx.compose.ui.geometry.Size(w * 0.52f, h * 0.44f), style = st)
                drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.72f), androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.88f), w * 0.08f)
                drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.34f, h * 0.9f), androidx.compose.ui.geometry.Offset(w * 0.66f, h * 0.9f), w * 0.08f)
            }
            "camera" -> {
                val st = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.085f)
                drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.1f, h * 0.3f), androidx.compose.ui.geometry.Size(w * 0.8f, h * 0.54f),
                    androidx.compose.ui.geometry.CornerRadius(w * 0.08f), style = st)
                drawRect(color, androidx.compose.ui.geometry.Offset(w * 0.34f, h * 0.16f), androidx.compose.ui.geometry.Size(w * 0.32f, h * 0.15f))
                drawCircle(color, w * 0.15f, androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.57f), style = st)
            }
            "list" -> for (j in 0..2) drawRect(color, androidx.compose.ui.geometry.Offset(w * 0.12f, h * (0.2f + j * 0.25f)), androidx.compose.ui.geometry.Size(w * 0.76f, h * 0.1f))
            "sketch" -> { // modo Esquema: escuadra sobre una regla
                val st = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.08f, join = androidx.compose.ui.graphics.StrokeJoin.Round)
                fun tri(x0: Float, y0: Float, x1: Float, y1: Float) = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * x0, h * y0); lineTo(w * x0, h * y1); lineTo(w * x1, h * y1); close()
                }
                drawPath(tri(0.14f, 0.1f, 0.82f, 0.72f), color, style = st)
                drawPath(tri(0.3f, 0.42f, 0.5f, 0.6f), color, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.06f))
                drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.88f), androidx.compose.ui.geometry.Offset(w * 0.92f, h * 0.88f), w * 0.08f)
                for (x in listOf(0.3f, 0.5f, 0.7f)) drawLine(color, androidx.compose.ui.geometry.Offset(w * x, h * 0.88f), androidx.compose.ui.geometry.Offset(w * x, h * 0.78f), w * 0.05f)
            }
            else -> { // informe: portapapeles
                val st = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.085f)
                drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.2f, h * 0.16f), androidx.compose.ui.geometry.Size(w * 0.6f, h * 0.74f),
                    androidx.compose.ui.geometry.CornerRadius(w * 0.06f), style = st)
                drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.36f, h * 0.08f), androidx.compose.ui.geometry.Size(w * 0.28f, h * 0.15f),
                    androidx.compose.ui.geometry.CornerRadius(w * 0.04f))
            }
        }
    }
}

/** Título de la barra superior: una sola línea, cortado con «…» si no cabe. */
@Composable
fun BarTitle(t: String) = Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** La foto con sus anotaciones, a lo sumo de [maxDim] px por lado; si ya se dibujó antes, sale de la memoria sin esperar. */
@Composable
fun photoBitmap(item: ItemE, maxDim: Int): Bitmap? {
    val ctx = LocalContext.current
    val bmp by produceState(Img.cachedThumb(item, maxDim), item.photo, item.ann, item.filter) {
        value = Img.cachedThumb(item, maxDim) ?: withContext(Img.decoder) { Img.thumb(ctx, item, maxDim) }
    }
    return bmp
}

/** Miniatura recortada de una foto, para vistas previas (tarjetas de informe, listas). */
@Composable
fun CoverThumb(item: ItemE, modifier: Modifier) {
    val b = photoBitmap(item, 360)
    if (b != null) Image(b.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop)
    else Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
}

/** Foto de vista previa de un informe: la elegida como portada o, si no hay, la primera. */
fun coverOf(r: ReportE, items: List<ItemE>): ItemE? {
    val photos = items.filter { it.reportId == r.id && it.type == "photo" && it.photo.isNotEmpty() }
    return photos.firstOrNull { it.id == r.coverId } ?: photos.minByOrNull { it.position }
}

/** Etiquetas del tipo de informe, como texto corto («SST · Ambiental»). */
fun tagsText(r: ReportE) = r.tagList().joinToString(" · ") { Components.tagName(it) }

/** Tarjeta de la cuadrícula: ícono (o foto de vista previa), nombre (cortado con «…»), etiquetas y un dato debajo. */
@Composable
fun Tile(glyph: String, title: String, sub: String, onClick: () -> Unit, cover: ItemE? = null, tags: String = "", menu: @Composable () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth().aspectRatio(if (cover != null) 0.82f else 1f)) {
        Box(Modifier.fillMaxSize()) {
            if (cover != null) Column(Modifier.fillMaxSize()) {
                CoverThumb(cover, Modifier.fillMaxWidth().weight(1f))
                Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    if (tags.isNotEmpty()) Text(tags, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary)
                    if (sub.isNotEmpty()) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Glyph(glyph, Modifier.size(42.dp))
                Spacer(Modifier.height(8.dp))
                Text(title, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                if (tags.isNotEmpty()) Text(tags, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                if (sub.isNotEmpty()) Text(sub, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(Modifier.align(Alignment.TopEnd).then(if (cover != null) Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), RoundedCornerShape(50)) else Modifier)) { menu() }
        }
    }
}

/** Botones de la barra: cuadrícula o lista, y buscar. */
@Composable
fun ViewActions(vm: MainVm, onSearch: () -> Unit) {
    IconButton(onClick = { vm.updateGrid(!vm.grid) }) { Glyph(if (vm.grid) "list" else "grid", Modifier.size(22.dp)) }
    IconButton(onClick = onSearch) { Icon(Icons.Default.Search, "Buscar") }
}

@Composable
fun <T> kotlinx.coroutines.flow.StateFlow<List<T>>.collectAsStateCompat(): List<T> = collectAsState().value

/**
 * Lo que da la consulta [q] de la base (pedida una vez por [keys]); nulo mientras llega la primera respuesta (etapa 3: cada
 * pantalla pide solo lo que muestra, en vez de todos los elementos de todos los informes).
 */
@Composable
fun <T> rememberDb(vararg keys: Any?, q: AppDao.() -> kotlinx.coroutines.flow.Flow<T>): T? {
    val ctx = LocalContext.current
    // Sin espacio en el teléfono la base no se abre: la pantalla queda vacía (MainVm avisa) en vez de cerrarse la app.
    val f = remember(*keys) { Db.open(ctx).dao().q().catch { e -> if (!NoSpace.matches(e)) throw e } }
    return f.collectAsState<T, T?>(null).value
}

/** Ícono de informe en la lista: su foto de vista previa o el dibujo de informe. */
@Composable
fun ReportIcon(cover: ItemE?) {
    if (cover != null) CoverThumb(cover, Modifier.size(48.dp).background(Color.Transparent, RoundedCornerShape(6.dp)))
    else Glyph("report", Modifier.size(28.dp))
}

@Composable
fun <I, O> rememberLauncherForActivityResultCompat(c: androidx.activity.result.contract.ActivityResultContract<I, O>, cb: (O) -> Unit) =
    androidx.activity.compose.rememberLauncherForActivityResult(c, cb)

/** Nombre del archivo elegido (para mostrarlo); si el teléfono no lo da, «documento.pdf». */
fun displayName(c: Context, u: Uri): String = try {
    c.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: "documento.pdf"
} catch (e: Exception) { "documento.pdf" }

@Composable
fun Sw(label: String, v: Boolean, f: (Boolean) -> Unit) =
    // Toda la fila cambia el interruptor, también el texto (y TalkBack la lee como un solo interruptor).
    Row(Modifier.fillMaxWidth().toggleable(v, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = f),
        verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(v, null) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chips(opts: List<Pair<String, String>>, sel: String, f: (String) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { opts.forEach { (k, l) -> FilterChip(sel == k, { f(k) }, { Text(l) }) } }

fun sizeText(b: Long): String = if (b >= 1024 * 1024) String.format(Fmt.ES, "%.1f MB", b / 1048576.0) else "${(b + 1023) / 1024} KB"
