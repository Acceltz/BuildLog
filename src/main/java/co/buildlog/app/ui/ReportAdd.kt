package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Lo que se puede agregar desde la hoja «Agregar al informe» (diseño 0.22), en su orden. «Medida del plano» llega en 0.23. */
enum class AddKind(val title: String, val sub: String, val glyph: String) {
    TEXT("Texto", "Un párrafo con hasta 4 fotos", "text"),
    PROJECT_PHOTOS("Fotos del proyecto", "Poner y quitar tocando", "photo"),
    PHONE("Foto o PDF del teléfono", "De la galería o de Archivos", "phone"),
    TABLE("Tabla o lista de chequeo", "Sí / No / N. A., cantidades, ensayos", "table"),
    PRESET("Sección o texto prearmado", "De las plantillas del componente", "doc"),
    MAP("Mapa", "Imagen del mapa con las fotos", "map"),
    PLAN("Plano emitido", "Va en su propia página del PDF", "plan"),
    MEASURE("Medida del plano", "Medir en un plano y traerla con «Al informe»", "measure"),
    EMPTY("Sección vacía", "Un título que cambia el diseño del PDF", "section"),
}

/**
 * Hoja «Agregar al informe»: arriba, dónde entra lo nuevo («Va debajo del último elemento · cambiar»); debajo, una fila por cosa que se
 * puede agregar. [kinds]: las que se ofrecen (sin «Fotos del proyecto» en teléfonos sin la carpeta de fotos de BuildLog).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToReportSheet(target: ItemE?, kinds: List<AddKind>, onWhere: () -> Unit, onClose: () -> Unit, onPick: (AddKind) -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text("Agregar al informe", Modifier.padding(horizontal = 20.dp), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(ReportView.where(target), Modifier.weight(1f, fill = false), fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(" · ", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onWhere, contentPadding = PaddingValues(horizontal = 4.dp), modifier = Modifier.heightIn(min = 44.dp)) {
                    Text("cambiar", fontWeight = FontWeight.Bold)
                }
            }
            kinds.forEach { k ->
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button) { onPick(k) }.padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        AddGlyph(k.glyph, Modifier.size(22.dp), MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(k.title, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text(k.sub, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Íconos de la hoja «Agregar al informe», dibujados con trazos (la app no trae la librería grande de íconos). */
@Composable
internal fun AddGlyph(kind: String, modifier: Modifier, color: Color) = Canvas(modifier) {
    val w = size.width; val h = size.height
    val st = Stroke(width = w * 0.085f)
    fun line(x0: Float, y0: Float, x1: Float, y1: Float) = drawLine(color, Offset(w * x0, h * y0), Offset(w * x1, h * y1), w * 0.085f)
    fun box(x: Float, y: Float, bw: Float, bh: Float, r: Float = 0.08f) =
        drawRoundRect(color, Offset(w * x, h * y), Size(w * bw, h * bh), CornerRadius(w * r), style = st)
    when (kind) {
        "text" -> { line(0.2f, 0.18f, 0.8f, 0.18f); line(0.5f, 0.18f, 0.5f, 0.84f); line(0.38f, 0.84f, 0.62f, 0.84f) }
        "photo" -> {
            box(0.1f, 0.2f, 0.8f, 0.6f)
            line(0.18f, 0.72f, 0.42f, 0.46f); line(0.42f, 0.46f, 0.58f, 0.62f); line(0.58f, 0.62f, 0.68f, 0.52f); line(0.68f, 0.52f, 0.82f, 0.68f)
            drawCircle(color, w * 0.06f, Offset(w * 0.68f, h * 0.34f))
        }
        "phone" -> { box(0.28f, 0.08f, 0.44f, 0.84f, 0.1f); line(0.44f, 0.8f, 0.56f, 0.8f) }
        "table" -> { box(0.12f, 0.16f, 0.76f, 0.68f, 0.04f); line(0.12f, 0.39f, 0.88f, 0.39f); line(0.12f, 0.61f, 0.88f, 0.61f); line(0.38f, 0.16f, 0.38f, 0.84f) }
        "doc" -> { box(0.2f, 0.1f, 0.6f, 0.8f, 0.06f); line(0.32f, 0.34f, 0.68f, 0.34f); line(0.32f, 0.5f, 0.68f, 0.5f); line(0.32f, 0.66f, 0.56f, 0.66f) }
        "map" -> {
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.1f, h * 0.24f); lineTo(w * 0.36f, h * 0.14f); lineTo(w * 0.64f, h * 0.26f); lineTo(w * 0.9f, h * 0.16f)
                lineTo(w * 0.9f, h * 0.78f); lineTo(w * 0.64f, h * 0.88f); lineTo(w * 0.36f, h * 0.76f); lineTo(w * 0.1f, h * 0.86f); close()
            }
            drawPath(p, color, style = st); line(0.36f, 0.14f, 0.36f, 0.76f); line(0.64f, 0.26f, 0.64f, 0.88f)
        }
        "plan" -> { box(0.1f, 0.14f, 0.8f, 0.72f, 0.04f); line(0.1f, 0.66f, 0.9f, 0.66f); line(0.56f, 0.66f, 0.56f, 0.86f); line(0.22f, 0.52f, 0.5f, 0.28f) }
        "measure" -> { // una regla inclinada con sus marcas
            line(0.14f, 0.7f, 0.7f, 0.14f); line(0.3f, 0.86f, 0.86f, 0.3f); line(0.14f, 0.7f, 0.3f, 0.86f); line(0.7f, 0.14f, 0.86f, 0.3f)
            line(0.3f, 0.54f, 0.38f, 0.62f); line(0.42f, 0.42f, 0.54f, 0.54f); line(0.54f, 0.3f, 0.62f, 0.38f)
        }
        else -> { line(0.14f, 0.24f, 0.86f, 0.24f); line(0.14f, 0.42f, 0.7f, 0.42f); line(0.14f, 0.6f, 0.86f, 0.6f); line(0.14f, 0.78f, 0.58f, 0.78f) }
    }
}

/** «cambiar» de la hoja «Agregar al informe»: lo nuevo va al final o debajo del elemento que se toque. */
@Composable
fun InsertPointDialog(shown: List<ItemE>, current: Long, onPick: (Long) -> Unit, onCancel: () -> Unit) {
    AlertDialog(onDismissRequest = onCancel, title = { Text("¿Dónde va lo nuevo?") },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.RadioButton) { onPick(0L) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(current == 0L, null)
                        Text("Al final del informe", Modifier.padding(start = 8.dp), fontWeight = FontWeight.Bold)
                    }
                }
                items(shown, key = { it.id }) { i ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.RadioButton) { onPick(i.id) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(current == i.id, null)
                        Text("Debajo de «${ReportView.name(i)}»", Modifier.padding(start = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/**
 * «Tabla o lista de chequeo»: una tabla o lista en blanco (se abre en el editor) o una de las plantillas de los componentes (primero
 * las del tipo del informe, [tags]); esas entran listas para llenar en el informe.
 */
@Composable
fun TablePickerDialog(tags: List<String>, onBlank: (checklist: Boolean) -> Unit, onPick: (Components.Part) -> Unit, onCancel: () -> Unit) {
    val comps = Access.components(LocalContext.current).sortedBy { if (it.key in tags) 0 else 1 }
    val tables = remember(comps) {
        comps.flatMap { c -> (c.template + c.sections).filter { it.table != null }.distinctBy { it.title }.map { c.short.ifBlank { c.name } to it } }
    }
    @Composable fun row(title: String, sub: String, onClick: () -> Unit) =
        Column(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
            verticalArrangement = Arrangement.Center) {
            Text(title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    AlertDialog(onDismissRequest = onCancel, title = { Text("Tabla o lista de chequeo") },
        text = {
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                item { row("Lista de chequeo en blanco", "Aspecto · Sí / No / N. A. · Observación") { onBlank(true) } }
                item { row("Tabla en blanco", "Aspecto · Estado · Observación") { onBlank(false) } }
                if (tables.isNotEmpty()) item { HorizontalDivider(Modifier.padding(vertical = 6.dp)) }
                items(tables, key = { it.first + "|" + it.second.title }) { (comp, p) ->
                    val t = p.table!!
                    val what = if (Checklist.isChecklist(t)) "lista de ${t.rows.size} ${if (t.rows.size == 1) "punto" else "puntos"}" else t.cols.joinToString(" · ")
                    row(p.title, "$comp · $what") { onPick(p) }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/** «Sección vacía»: un título que empieza página nueva con su propio diseño de fotos en el PDF. */
@Composable
fun EmptySectionDialog(layout: String, onOk: (Components.Part) -> Unit, onCancel: () -> Unit) {
    var title by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var pick by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(layout) }
    AlertDialog(onDismissRequest = onCancel, properties = DialogProperties(dismissOnClickOutside = false), title = { Text("Sección vacía") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Empieza una página nueva en el PDF y las fotos que siguen usan este diseño, hasta la próxima sección.",
                    style = MaterialTheme.typography.bodySmall)
                TextBox(title, { title = it }, "Título", Limits.ITEM_TITLE, placeholder = "Registro fotográfico")
                LayoutPicker(pick) { pick = it }
            }
        },
        confirmButton = { TextButton(onClick = { onOk(Components.Part(title.trim().ifEmpty { "Nueva sección" }, "", pick)) }) { Text("Agregar") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/** «Portada del informe»: tocar una foto la deja de portada; «Automática» vuelve a la primera foto. */
@Composable
fun CoverPickerDialog(photos: List<ItemE>, current: Long, onPick: (Long) -> Unit, onCancel: () -> Unit) {
    AlertDialog(onDismissRequest = onCancel, title = { Text("Portada del informe") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (photos.isEmpty()) Text("El informe todavía no tiene fotos.")
                else {
                    Text("Va en la portada del PDF y en la tarjeta del informe.", style = MaterialTheme.typography.bodySmall)
                    LazyVerticalGrid(GridCells.Fixed(3), Modifier.heightIn(max = 380.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(photos, key = { it.id }) { p ->
                            val on = p.id == current
                            Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Usar de portada") { onPick(p.id) }) {
                                CoverThumb(p, Modifier.fillMaxSize())
                                if (on) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                                    Text("Portada", Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                                        color = MaterialTheme.colorScheme.onPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { if (current != 0L) TextButton(onClick = { onPick(0L) }) { Text("Automática (la primera)") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cerrar") } })
}

/** «Datos comunes (copiar de otro)»: de qué informe del proyecto se copian; lo más nuevo primero. */
@Composable
fun CopyCommonDialog(others: List<ReportE>, onPick: (ReportE) -> Unit, onCancel: () -> Unit) {
    AlertDialog(onDismissRequest = onCancel, title = { Text("Copiar datos comunes") },
        text = {
            Column {
                Text(if (others.isEmpty()) "El proyecto no tiene otros informes."
                    else "Se llenan los textos y tablas vacíos de este informe que se llamen igual en el otro (contrato, frente, personal). " +
                        "Lo del día queda en blanco y las fotos no se copian.", style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 8.dp)) {
                    items(others, key = { it.id }) { r ->
                        Column(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { onPick(r) }.padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.Center) {
                            Text(r.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(Fmt.ago(r.createdAt) + if (r.closed) " · cerrado" else "", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/** Una foto del informe en grande (con sus anotaciones), con sus datos; «Editar» y «Anotar» si el informe está abierto. */
@Composable
fun ItemPhotoDialog(vm: MainVm, item: ItemE, readOnly: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val big = photoBitmap(item, 1600)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    big?.let { Image(it.asImageBitmap(), item.title.ifBlank { "Foto" }, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                        ?: CircularProgressIndicator()
                }
                Column(Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (item.title.isNotBlank()) Text(item.title, fontWeight = FontWeight.Bold)
                    if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodySmall)
                    if (item.station.isNotBlank()) Text("${vm.settings.stationLbl()}: ${item.station}", style = MaterialTheme.typography.bodySmall)
                    if (item.lat != null && item.lon != null) Text("GPS: " + Geo.fmt(item.lat, item.lon), style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (item.lat != null && item.lon != null) TextButton(onClick = { openMap(ctx, item.lat, item.lon, item.title.ifBlank { "Foto" }) }) { Text("Mapa") }
                    Spacer(Modifier.weight(1f))
                    if (!readOnly) TextButton(onClick = { onClose(); vm.go(Screen.Annotate(item.id)) }) { Text("Anotar") }
                    TextButton(onClick = { onClose(); vm.go(Screen.Edit(item.id)) }) { Text(if (readOnly) "Ver datos" else "Editar") }
                    TextButton(onClick = onClose) { Text("Cerrar") }
                }
            }
        }
    }
}
