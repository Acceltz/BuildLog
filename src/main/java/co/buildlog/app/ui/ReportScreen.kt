package co.buildlog.app.ui

import co.buildlog.app.*
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.coroutines.flow.map
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun Thumb(item: ItemE) {
    val ctx = LocalContext.current
    val b = photoBitmap(item, 700)
    // «Falta la imagen» solo si de verdad no está el archivo; mientras carga, un recuadro vacío.
    val missing = remember(item.photo) { item.photo.isEmpty() || !Img.file(ctx, item.photo).exists() }
    if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 220.dp), contentScale = ContentScale.Fit)
    else Box(Modifier.fillMaxWidth().height(if (missing) 90.dp else 180.dp).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) { if (missing) Text("Falta la imagen") }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReportScreen(vm: MainVm, id: Long) {
    val ctx = LocalContext.current
    val reports = vm.reports.collectAsStateCompat()
    val report = reports.firstOrNull { it.id == id }
    // Solo lo de este informe (nulo mientras se lee: la lista no se arma vacía, así vuelve al mismo sitio al regresar del editor).
    val loaded = rememberDb(id) { reportItems(id) }
    val list = loaded ?: emptyList()
    val closed = report?.closed == true
    var deleting by remember { mutableStateOf<ItemE?>(null) }
    var sectioning by remember { mutableStateOf<ItemE?>(null) }
    var sharing by remember { mutableStateOf<ItemE?>(null) }
    var viewing by remember { mutableStateOf<ItemE?>(null) }
    var markingId by rememberSaveable { mutableLongStateOf(0L) }
    val marking = list.firstOrNull { it.id == markingId && markingId != 0L }
    // Saveable (como los demás diálogos con dictado): si Android cierra la app con el dictado encima, el diálogo vuelve.
    var renaming by rememberSaveable { mutableStateOf(false) }
    var dating by remember { mutableStateOf(false) }
    var tagging by remember { mutableStateOf(false) }
    var covering by remember { mutableStateOf(false) }
    var copying by remember { mutableStateOf(false) }
    var trashing by remember { mutableStateOf(false) }
    var afterOf by rememberSaveable { mutableLongStateOf(0L) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var whereTo by remember { mutableStateOf(false) }
    var addingSection by remember { mutableStateOf(false) }
    var addingEmpty by rememberSaveable { mutableStateOf(false) }
    var addingTable by remember { mutableStateOf(false) }
    var addingPlan by remember { mutableStateOf(false) }
    var savingTpl by rememberSaveable { mutableStateOf(false) }
    val photos = rememberPhotoTaker(vm, id)
    // «Foto o PDF del teléfono»: las fotos entran al informe; los PDF se anexan al final de su PDF.
    val pickPhone = rememberLauncherForActivityResultCompat(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        val (pdfs, imgs) = uris.partition { ctx.contentResolver.getType(it) == "application/pdf" }
        if (imgs.isNotEmpty()) vm.addPhotos(id, imgs)
        if (pdfs.isNotEmpty()) {
            vm.annexPdfs(id, pdfs.map { displayName(ctx, it) to it })
            vm.message = (if (pdfs.size == 1) "El PDF va" else "Los ${pdfs.size} PDF van") +
                " al final del PDF del informe. Genéralo antes de cerrar la app: el anexo no queda guardado en el informe."
        }
    }
    // Las fotos de un texto se ven dentro de su tarjeta, no sueltas en la lista.
    val textIds = list.filter { it.type == "text" }.map { it.id }.toSet()
    val kidsOf = list.filter { it.type == "photo" && it.parentId in textIds }.groupBy { it.parentId }
    val shown = list.filter { !(it.parentId != 0L && it.parentId in textIds) }
    val group = vm.groups.collectAsStateCompat().firstOrNull { it.id == report?.groupId }
    // «Agregar aquí»: lo nuevo entra debajo de este elemento (si sigue en el informe); si no, al final.
    val target = list.firstOrNull { it.id == vm.insertAfter && vm.insertAfter != 0L }
    val cover = report?.let { coverOf(it, list) }
    val station = remember(list, group?.info) { ReportView.station(list, ProjectInfo.parse(group?.info ?: "")) }
    // «Por subir» o «Subido»: solo en proyectos ligados a Dropbox; se mira al volver a la pantalla.
    var tick by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val uploaded by produceState(emptyMap<Long, Boolean>(), report?.groupId, tick, vm.uploading) {
        val g = report?.groupId ?: return@produceState
        value = if (Projects.projectOf(ctx, g) == null) emptyMap()
            else withContext(Dispatchers.IO) { runCatching { Sync.uploaded(ctx, only = g, report = id) }.getOrDefault(emptyMap()) }
    }
    // Al agregar un elemento (texto, fotos), la lista baja hasta él: si no, queda fuera de la pantalla.
    val listState = rememberLazyListState()
    // Textos vacíos que quedaron de «Agregar › Texto» si la app se cerró con el editor abierto (P4).
    LaunchedEffect(id) { vm.dropEmptyTexts(id) }
    val newest = list.maxOfOrNull { it.id } ?: 0L
    var seen by rememberSaveable { mutableLongStateOf(-1L) }
    LaunchedEffect(newest, loaded != null) {
        if (loaded == null) return@LaunchedEffect // todavía no se ha leído: lo de antes no es «nuevo»
        if (seen >= 0 && newest > seen) {
            val anchor = list.firstOrNull { it.id == newest }?.let { n -> if (n.parentId in textIds) n.parentId else n.id }
            shown.indexOfFirst { it.id == anchor }.takeIf { it >= 0 }?.let { listState.animateScrollToItem(it) }
        }
        seen = maxOf(seen, newest)
    }
    // Al subir o bajar un elemento, la lista se corre para que quede en el mismo lugar de la pantalla (bajo el dedo) y se
    // resalta un momento: así se ve dónde quedó y se puede seguir tocando la flecha.
    var follow by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    var moved by remember { mutableLongStateOf(0L) }
    // «Ir al informe» de la ficha del hallazgo: la lista baja una vez hasta ese elemento (o el texto que lo lleva) y lo resalta.
    LaunchedEffect(loaded != null) {
        val f = vm.reportFocus
        if (loaded == null || f == 0L) return@LaunchedEffect
        vm.reportFocus = 0L
        val it0 = list.firstOrNull { it.id == f } ?: return@LaunchedEffect
        val anchor = if (it0.parentId in textIds) it0.parentId else it0.id
        val at = shown.indexOfFirst { it.id == anchor }
        if (at >= 0) { listState.scrollToItem(at); moved = anchor }
    }
    // Un plano se abre en su editor de esquemas (etapa 2); lo demás, en el editor de elementos.
    fun open(i: ItemE) = if (i.type == "sketch") openPlanItem(vm, ctx, i) else vm.go(Screen.Edit(i.id))
    fun moveKeep(idx: Int, d: Int) {
        val id0 = shown[idx].id
        follow = id0 to (listState.layoutInfo.visibleItemsInfo.firstOrNull { v -> v.key == id0 }?.offset ?: 0)
        moved = id0
        vm.move(shown, idx, d)
    }
    val order = shown.map { it.id }
    LaunchedEffect(order) {
        val (fid, off) = follow ?: return@LaunchedEffect
        follow = null
        val at = order.indexOf(fid)
        if (at < 0) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { } // la lista ya se acomodó al nuevo orden
        val now = listState.layoutInfo.visibleItemsInfo.firstOrNull { v -> v.key == fid }
        if (now != null) listState.scrollBy((now.offset - off).toFloat())
        else { listState.scrollToItem(at); listState.scrollBy(-off.toFloat()) }
    }
    LaunchedEffect(moved) { if (moved != 0L) { kotlinx.coroutines.delay(1500); moved = 0L } }
    /** Foto de después de [i]: con la de antes de guía, en este informe si está abierto; si no, en el abierto más nuevo del proyecto. */
    fun takeAfter(i: ItemE) {
        val r = report ?: return
        val to = ReportView.afterChoices(r, reports)
        when {
            to.isEmpty() -> vm.message = "Abre o crea un informe del proyecto para la foto de después"
            to.size == 1 -> vm.go(Screen.Camera(to[0].id, before = i.id))
            else -> afterOf = i.id // varios abiertos: se pregunta a cuál
        }
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background, floatingActionButton = {
        if (!closed && report != null) ExtendedFloatingActionButton(onClick = { adding = true },
            modifier = Modifier.padding(bottom = LocalBarOverlap.current).coach("rep_text"), containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary, icon = { Icon(Icons.Default.Add, "Agregar") },
            text = { Text("Agregar", fontWeight = FontWeight.Bold) })
    }) { pad ->
        Column(Modifier.padding(pad)) {
            // Cabecera (diseño 0.22): título, «Proyecto › abscisa» (el proyecto lo abre), PDF y ⋮.
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, top = 6.dp), verticalAlignment = Alignment.Top) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
                Column(Modifier.weight(1f).padding(top = 8.dp)) {
                    Text(report?.title ?: "", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 24.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (group != null) Box(Modifier.heightIn(min = 40.dp).clickable(role = Role.Button, onClickLabel = "Abrir el proyecto") {
                            vm.upTo(Screen.Group(group.id))
                        }, contentAlignment = Alignment.CenterStart) {
                            Text(group.name + " ›", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (station.isNotEmpty()) Text(" $station", Modifier.weight(1f, fill = false), fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Surface(onClick = { vm.go(Screen.Export(id)) }, Modifier.padding(top = 4.dp).heightIn(min = 44.dp).coach("rep_export"), shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                    Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        AddGlyph("doc", Modifier.size(18.dp), MaterialTheme.colorScheme.onPrimaryContainer)
                        Text("PDF", Modifier.padding(start = 6.dp), fontWeight = FontWeight.Bold)
                    }
                }
                var menu by remember { mutableStateOf(false) }
                Box(Modifier.padding(top = 2.dp)) {
                    IconButton(onClick = { menu = true }, Modifier.coach("rep_menu")) { Icon(Icons.Default.MoreVert, "Opciones del informe") }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable fun opt(t: String, danger: Boolean = false, f: () -> Unit) = DropdownMenuItem(
                            text = { Text(t, color = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified) }, onClick = { menu = false; f() })
                        if (!closed) {
                            opt("Datos comunes (copiar de otro)") { copying = true }
                            opt("Tipo de informe (etiquetas)") { tagging = true }
                            opt("Portada del informe") { covering = true }
                            opt("Renombrar") { renaming = true }
                            opt("Cambiar fecha") { dating = true }
                        }
                        opt("Guardar como plantilla") { savingTpl = true }
                        HorizontalDivider()
                        if (report != null) opt("Hallazgos del proyecto") { vm.go(Screen.Findings(report.groupId)) }
                        if (report != null) opt(if (closed) "Reabrir informe" else "Cerrar informe") { vm.setClosed(report, !closed) }
                        if (report != null) opt("Mover a la papelera", danger = true) { trashing = true }
                    }
                }
            }
            // Estados: abierto o cerrado, por subir o subido, componentes y fotos.
            if (report != null) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProjectReports.states(report, uploaded).forEach { StatusTag(it.text, it.tone) }
                    report.tagList().forEach { t ->
                        StatusTag(Components.tagName(t), Tone.GRAY, if (closed) Modifier else Modifier.clickable(onClickLabel = "Cambiar el tipo de informe") { tagging = true })
                    }
                }
                val n = ReportView.photos(list)
                Text(if (n == 1) "1 foto" else "$n fotos", Modifier.padding(start = 8.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (report != null && closed) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Cerrado el ${Fmt.short(report.closedAt)}: solo se puede ver y exportar.", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                TextButton(onClick = { vm.setClosed(report, false) }, Modifier.heightIn(min = 48.dp)) { Text("Reabrir", fontWeight = FontWeight.Bold) }
            }
            CommonPartsBar(vm, id, closed) // recién creado o copiado: llenar o revisar de una vez sus datos comunes
            // PDF del teléfono agregados al final (0.22, se ven desde la 0.23): valen mientras la app siga abierta.
            if (vm.exportFor == id && vm.exportAnnex.isNotEmpty()) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer)
                .padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(ReportView.annexLine(vm.exportAnnex.map { it.first }), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer)
                TextButton(onClick = { vm.exportAnnex.clear() }, Modifier.heightIn(min = 48.dp)) { Text("Quitar") }
            }
            if (loaded == null) Box(Modifier.fillMaxSize())
            else LazyColumn(Modifier.fillMaxSize(), state = listState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 96.dp + LocalBarOverlap.current),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (list.isEmpty()) item {
                    Text(if (closed) "Informe vacío." else "Informe vacío. Toma fotos con «Foto» de la barra o agrega un texto, una tabla o fotos con «Agregar».",
                        Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val firstPhoto = shown.firstOrNull { p -> p.type == "photo" }?.id
                items(shown.size, key = { shown[it].id }) { idx ->
                    val it = shown[idx]
                    // Las instrucciones señalan los botones de la primera foto.
                    fun Modifier.mark(k: String) = if (it.id == firstPhoto) this.coach(k) else this
                    val kids = kidsOf[it.id].orEmpty()
                    val here = target?.id == it.id
                    val table = if (it.type == "table") remember(it.body) { TableData.parse(it.body) } else null
                    val checklist = table != null && Checklist.isChecklist(table)
                    Card(onClick = { open(it) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                        border = when {
                            moved == it.id -> androidx.compose.foundation.BorderStroke(3.dp, MaterialTheme.colorScheme.tertiary)
                            here -> androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                            else -> androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        }) {
                        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 12.dp)) {
                            Column(Modifier.padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                when (it.type) {
                                    "text" -> {
                                        TitleRow(it.title.ifBlank { "(sin título)" }, it) { vm.go(Screen.FindingCard(it.id)) }
                                        if (it.body.isNotBlank()) Text(it.body, fontSize = 13.5.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                                        if (it.layout.isNotEmpty()) Text("Sección: empieza página, " + layoutName(it.layout).lowercase(),
                                            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                        else if (it.body.isBlank() && kids.isEmpty()) Text("Título de sección (sin texto)", fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        FieldLine(vm, it)
                                        KidTiles(kids, room = !closed && kids.isNotEmpty() && kids.size < MAX_TEXT_PHOTOS, onView = { k -> viewing = k },
                                            onCamera = { photos.camera(0L, it.id) }, onGallery = { photos.gallery(it.id) })
                                    }
                                    "table" -> if (checklist) ChecklistCard(vm, it, closed) else {
                                        val tb = table!!
                                        Text(it.title.ifBlank { "(tabla sin título)" }, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text("Tabla: " + tb.cols.joinToString(" · ") + " (${tb.rows.size} ${if (tb.rows.size == 1) "fila" else "filas"})",
                                            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                        val txt = tb.toText()
                                        if (txt.isNotBlank()) Text(txt, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                                    }
                                    "sketch" -> PlanCard(vm, it, closed)
                                    "photo" -> {
                                        TitleRow(it.title.ifBlank { "(foto sin título)" }, it) { vm.go(Screen.FindingCard(it.id)) }
                                        if (cover?.id == it.id) Text(if (report?.coverId == it.id) "Portada del informe" else "Vista previa del informe (primera foto)",
                                            fontSize = 12.sp, color = MaterialTheme.colorScheme.tertiary)
                                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Ver la foto") { viewing = it }) {
                                            Thumb(it)
                                            if (it.station.isNotBlank()) StationLabel(it.station, Modifier.align(Alignment.BottomStart))
                                        }
                                        if (it.note.isNotBlank()) Text(it.note, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                        FieldLine(vm, it)
                                        val extra = listOfNotNull(it.filter.takeIf { f -> f.isNotEmpty() }?.let { f -> "Filtro: " + PhotoFilter.name(f) },
                                            if (it.fullPage) "Página completa en el PDF" else null)
                                        if (extra.isNotEmpty()) Text(extra.joinToString(" · "), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    }
                                    // Un tipo que esta versión no conoce (de una versión más nueva): se ve, no se dibuja como foto.
                                    else -> Text(it.title.ifBlank { "(elemento de otra versión de la app)" }, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                            // ↑ ↓ · Anotar · ubicación · Editar · ⋮
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                if (!closed) {
                                    IconButton(enabled = idx > 0, onClick = { moveKeep(idx, -1) }) { Icon(Icons.Default.KeyboardArrowUp, "Subir") }
                                    IconButton(enabled = idx < shown.size - 1, onClick = { moveKeep(idx, 1) }) { Icon(Icons.Default.KeyboardArrowDown, "Bajar") }
                                }
                                Spacer(Modifier.weight(1f))
                                // Anotar y el pin: los de la foto; en un texto, los de su primera foto (y la primera con GPS).
                                val shot = if (it.type == "photo") it else kids.firstOrNull()
                                val gpsOf = if (it.type == "photo") it.takeIf { p -> p.lat != null && p.lon != null }
                                    else kids.firstOrNull { p -> p.lat != null && p.lon != null }
                                if (shot != null && !closed) TextButton(onClick = { vm.go(Screen.Annotate(shot.id)) }, Modifier.mark("item_annotate")) { Text("Anotar") }
                                if (gpsOf != null) IconButton(onClick = { openMap(ctx, gpsOf.lat!!, gpsOf.lon!!, it.title.ifBlank { "Foto" }) }) {
                                    Icon(Icons.Default.LocationOn, "Abrir en mapas", tint = MaterialTheme.colorScheme.primary)
                                }
                                TextButton(onClick = { open(it) }, Modifier.mark("item_edit")) { Text(if (closed) "Ver" else "Editar", fontWeight = FontWeight.Bold) }
                                var more by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(onClick = { more = true }, Modifier.mark("item_more")) { Icon(Icons.Default.MoreVert, "Más opciones del elemento") }
                                    DropdownMenu(more, { more = false }) {
                                        @Composable fun opt(t: String, danger: Boolean = false, lead: (@Composable () -> Unit)? = null, f: () -> Unit) = DropdownMenuItem(
                                            text = { Text(t, color = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified) }, leadingIcon = lead,
                                            onClick = { more = false; f() })
                                        opt("Compartir como PDF") { vm.sharePdf(it) }
                                        if (it.type == "photo") opt("Compartir la imagen") { sharing = it }
                                        else if (it.type != "sketch") opt("Compartir como texto") { ItemShare.share(ctx, it, info = true, annotations = false) }
                                        if (it.type == "text" || it.type == "photo") {
                                            if (it.status.isNotEmpty()) opt("Ficha del hallazgo") { vm.go(Screen.FindingCard(it.id)) }
                                            else if (!closed) opt("Marcar como hallazgo") { markingId = it.id }
                                            opt("Tomar foto de después") { takeAfter(it) }
                                        }
                                        if (!closed) {
                                            if (it.type == "text") opt("Diseño de las fotos desde aquí…") { sectioning = it }
                                            if (it.type == "photo") opt("Página completa en el PDF", lead = { Checkbox(it.fullPage, null) }) {
                                                val full = !it.fullPage; vm.editItem(it.id) { x -> x.copy(fullPage = full) }
                                            }
                                            opt(if (here) "Agregar lo nuevo al final" else "Agregar lo nuevo debajo de este") { vm.setInsert(id, if (here) 0L else it.id) }
                                            HorizontalDivider()
                                            opt("Borrar elemento", danger = true) { deleting = it }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (adding && report != null) AddToReportSheet(target,
        AddKind.entries.filter { it != AddKind.PROJECT_PHOTOS || co.buildlog.app.photos.DcimStore.available },
        onWhere = { whereTo = true }, onClose = { adding = false }) { k ->
        adding = false
        when (k) {
            AddKind.TEXT -> vm.addText(id)
            AddKind.PROJECT_PHOTOS -> vm.go(Screen.PhotosFor(id))
            AddKind.PHONE -> pickPhone.launch(arrayOf("image/*", "application/pdf"))
            AddKind.TABLE -> addingTable = true
            AddKind.PRESET -> addingSection = true
            AddKind.MAP -> vm.go(Screen.ReportMap(id))
            AddKind.PLAN -> addingPlan = true
            // Planos para escoger el plano; se abre en «solo ver» con Medir y su «Al informe» vuelve aquí (0.23).
            AddKind.MEASURE -> { vm.measureFor = id; vm.go(Screen.Sketches) }
            AddKind.EMPTY -> addingEmpty = true
        }
    }
    if (whereTo) InsertPointDialog(shown, target?.id ?: 0L, onPick = { vm.setInsert(id, it); whereTo = false }, onCancel = { whereTo = false })
    if (addingTable && report != null) TablePickerDialog(report.tagList(),
        onBlank = { check ->
            addingTable = false
            if (check) vm.addTable(id, TableData(listOf("Aspecto", "Cumple", "Observación"), List(3) { List(3) { "" } }), "Lista de chequeo") else vm.addTable(id)
        },
        onPick = { p -> vm.addSection(id, p); addingTable = false }, onCancel = { addingTable = false })
    if (addingEmpty) EmptySectionDialog(vm.settings.layout, onOk = { p -> vm.addSection(id, p); addingEmpty = false }, onCancel = { addingEmpty = false })
    viewing?.let { v -> ItemPhotoDialog(vm, v, closed) { viewing = null } }
    marking?.let { m ->
        MarkFindingDialog(m, report?.tagList() ?: emptyList(), onOk = { st, kind -> vm.editItem(m.id) { x -> x.copy(status = st, kind = kind) }; markingId = 0L },
            onCancel = { markingId = 0L })
    }
    if (covering && report != null) CoverPickerDialog(list.filter { it.type == "photo" && it.photo.isNotEmpty() }, report.coverId,
        onPick = { vm.setCover(report, it); covering = false }, onCancel = { covering = false })
    if (copying && report != null) CopyCommonDialog(reports.filter { it.groupId == report.groupId && it.id != report.id && it.deletedAt == 0L }.sortedByDescending { it.createdAt },
        onPick = { vm.copyCommon(id, it.id); copying = false }, onCancel = { copying = false })
    if (trashing && report != null) AlertDialog(onDismissRequest = { trashing = false }, title = { Text("¿Mover el informe a la papelera?") },
        text = { Text("«${report.title}» se puede restaurar desde la Papelera durante $TRASH_DAYS días.") },
        confirmButton = { TextButton(onClick = { trashing = false; vm.trashReport(report); vm.back() }) { Text("Mover a la papelera") } },
        dismissButton = { TextButton(onClick = { trashing = false }) { Text("Cancelar") } })
    sharing?.let { s -> ShareItemDialog(vm, s, list) { sharing = null } }
    if (vm.sharingPdf) AlertDialog(onDismissRequest = {}, confirmButton = {}, text = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(Modifier.size(28.dp)); Text("Armando el PDF…")
        }
    })
    sectioning?.let { t ->
        var pick by remember(t.id) { mutableStateOf(t.layout.ifEmpty { vm.settings.layout }) }
        AlertDialog(onDismissRequest = { sectioning = null }, title = { Text("Diseño de las fotos desde aquí") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("«${t.title.ifBlank { "(sin título)" }}» empieza una página nueva y las fotos que siguen usan este diseño, " +
                        "hasta la próxima sección.", style = MaterialTheme.typography.bodySmall)
                    LayoutPicker(pick) { pick = it }
                    // Sobre la fila de ahora (editItem), no sobre «t», la copia de cuando se abrió el cuadro (etapa 4).
                    if (t.layout.isNotEmpty()) OutlinedButton(onClick = { vm.editItem(t.id) { it.copy(layout = "") }; sectioning = null }) {
                        Text("Quitar sección (seguir con el diseño anterior)")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { val p = pick; vm.editItem(t.id) { it.copy(layout = p) }; sectioning = null }) { Text("Aceptar") } },
            dismissButton = { TextButton(onClick = { sectioning = null }) { Text("Cancelar") } })
    }
    if (afterOf != 0L) report?.let { r ->
        OpenReportDialog(ReportView.afterChoices(r, reports), "la foto de después",
            onPick = { to -> val i = afterOf; afterOf = 0L; vm.go(Screen.Camera(to.id, before = i)) }, onCancel = { afterOf = 0L })
    }
    deleting?.let { d ->
        val pics = if (d.type == "photo") listOf(d) else kidsOf[d.id].orEmpty()
        val n = pics.size.takeIf { d.type == "text" && it > 0 }
        // Solo se dice que las fotos siguen en «Fotos» si de verdad tienen copia allá (Android 8 y 9, o sin la copia a DCIM, no la tienen).
        val lost by produceState<Int?>(null, d.id, pics.size) { value = vm.photosWithoutCopy(pics) }
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("¿Borrar este elemento?") },
            text = { Text((if (n != null) "Sale del informe este texto con sus $n ${if (n == 1) "foto" else "fotos"}." else "Sale del informe.") +
                (lost?.let { " " + ReportView.deleteNote(pics.count { it.photo.isNotEmpty() }, it) }?.trimEnd() ?: "")) },
            confirmButton = { TextButton(enabled = lost != null, onClick = { vm.deleteItem(d); deleting = null }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } })
    }
    if (renaming && report != null) PromptDialog("Renombrar informe", "Título", report.title, max = Limits.REPORT_TITLE, onOk = { vm.renameReport(report, it); renaming = false }, onCancel = { renaming = false })
    if (savingTpl && report != null) PromptDialog("Guardar como plantilla", "Nombre de la plantilla", report.title.take(Limits.TEMPLATE_NAME), max = Limits.TEMPLATE_NAME,
        onOk = { vm.saveAsTemplate(report, it); savingTpl = false }, onCancel = { savingTpl = false })
    if (dating && report != null) ReportDateDialog(report.createdAt, { vm.setReportDate(report, it); dating = false }, { dating = false })
    if (tagging && report != null) TagsDialog(report.tagList(), { vm.setTags(report, it); tagging = false }, { tagging = false })
    if (addingPlan) AddPlanDialog(vm, id) { addingPlan = false }
    if (addingSection && report != null) SectionPickerDialog(report.tagList(), vm.settings.layout,
        onPick = { p -> vm.addSection(id, p); addingSection = false }, onCancel = { addingSection = false })
}

/** Título de la tarjeta con el chip del hallazgo a la derecha («⚑ Hallazgo abierto»), que abre su ficha. */
@Composable
private fun TitleRow(title: String, i: ItemE, onFinding: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (i.status.isNotEmpty()) {
            val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
            val (fg, bg) = StatusColors.of(statusTone(i.status), dark)
            Row(Modifier.padding(start = 8.dp).heightIn(min = 32.dp).clip(RoundedCornerShape(8.dp)).background(bg)
                .clickable(role = Role.Button, onClickLabel = "Abrir la ficha del hallazgo", onClick = onFinding).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FlagIcon(Modifier.size(12.dp), fg)
                Text("Hallazgo " + Finding.label(i.status).lowercase(), Modifier.padding(start = 4.dp), color = fg, fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

/** Lo de campo, en una línea corta: tipo del hallazgo, abscisa (en los textos; en las fotos va sobre la foto) y de qué foto es seguimiento. */
@Composable
private fun FieldLine(vm: MainVm, i: ItemE) {
    val bs = if (i.beforeId == 0L) null else rememberDb(i.beforeId) { liveItem(i.beforeId).map { listOfNotNull(it) } }
    val before = when {
        i.beforeId == 0L || bs == null -> null
        bs.isEmpty() -> "Seguimiento de una foto que ya no existe"
        else -> "Después de «" + ReportView.name(bs.first()) + "»"
    }
    val parts = listOfNotNull(Finding.kindLabel(i.kind).takeIf { it.isNotEmpty() },
        i.station.takeIf { it.isNotBlank() && i.type != "photo" }?.let { "${vm.settings.stationLbl()}: $it" }, before)
    if (parts.isNotEmpty()) Text(parts.joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
        overflow = TextOverflow.Ellipsis)
}

/** La abscisa sobre la foto, abajo a la izquierda («K12+340»). */
@Composable
private fun StationLabel(s: String, modifier: Modifier) = Text(s, modifier.padding(4.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(5.dp))
    .padding(horizontal = 5.dp, vertical = 1.dp), color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)

/**
 * Las fotos de un texto en cuadros de a tres (tocar una la abre en grande) y, si cabe otra ([room]), el cuadro «+» (cámara o galería).
 * Solo en textos que ya tienen fotos: a uno sin fotos se le ponen desde «Editar texto» (así «Información general» no lleva un «+»).
 */
@Composable
private fun KidTiles(kids: List<ItemE>, room: Boolean, onView: (ItemE) -> Unit, onCamera: () -> Unit, onGallery: () -> Unit) {
    val cells: List<ItemE?> = kids + if (room) listOf(null) else emptyList()
    if (cells.isEmpty()) return
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        cells.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { k ->
                    Box(Modifier.weight(1f).aspectRatio(4f / 3f)) {
                        if (k != null) Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Ver la foto") { onView(k) }) {
                            CoverThumb(k, Modifier.fillMaxSize())
                            if (k.station.isNotBlank()) StationLabel(k.station, Modifier.align(Alignment.BottomStart))
                        } else {
                            var menu by remember { mutableStateOf(false) }
                            Box(Modifier.fillMaxSize().dashed(MaterialTheme.colorScheme.outline, 10f).clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button, onClickLabel = "Agregar una foto a este texto") { menu = true }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Add, "Agregar una foto", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Cámara") }, onClick = { menu = false; onCamera() })
                                DropdownMenuItem(text = { Text("Galería") }, onClick = { menu = false; onGallery() })
                            }
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** «Marcar como hallazgo»: el estado (Abierto de entrada) y el tipo. */
@Composable
private fun MarkFindingDialog(i: ItemE, tags: List<String>, onOk: (status: String, kind: String) -> Unit, onCancel: () -> Unit) {
    var status by rememberSaveable { mutableStateOf(Finding.OPEN) }
    var kind by rememberSaveable { mutableStateOf(i.kind) }
    var typing by rememberSaveable { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onCancel, title = { Text("Marcar como hallazgo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("«${ReportView.name(i)}» queda en los hallazgos del proyecto, con su ficha y su seguimiento.", style = MaterialTheme.typography.bodySmall)
                ToneSegments(Finding.all.map { Seg(Finding.label(it), statusTone(it), "Estado: " + Finding.label(it)) }, Finding.all.indexOf(status), true,
                    Modifier.fillMaxWidth()) { status = Finding.all[it] }
                AssistChip(onClick = { typing = true }, modifier = Modifier.heightIn(min = 44.dp),
                    label = { Text("Tipo: " + if (kind.isEmpty()) "sin escoger" else Finding.kindLabel(kind), maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        },
        confirmButton = { TextButton(onClick = { onOk(status, kind) }) { Text("Marcar") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
    if (typing) KindDialog(kind, tags, onChange = { kind = it; typing = false }, onClose = { typing = false })
}

/** Tipo de informe: componentes (SST, ambiental…) y etiquetas escritas a mano. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagsDialog(current: List<String>, onOk: (List<String>) -> Unit, onCancel: () -> Unit) {
    val sel = remember { mutableStateListOf<String>().apply { addAll(current) } }
    var other by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false), title = { Text("Tipo de informe") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Las etiquetas se ven en el proyecto y sirven para filtrar los informes.", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (Access.components(LocalContext.current).map { it.key } + sel).distinct().forEach { k ->
                        FilterChip(k in sel, { if (k in sel) sel.remove(k) else sel.add(k) }, { Text(Components.tagName(k)) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextBox(other, { other = it }, "Otra etiqueta", Limits.TAG, Modifier.weight(1f))
                    TextButton(enabled = other.isNotBlank(), onClick = { val t = other.trim().replace(",", " "); if (t !in sel) sel.add(t); other = "" }) { Text("Agregar") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onOk(sel.toList() + listOfNotNull(other.trim().replace(",", " ").takeIf { it.isNotEmpty() })) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/**
 * «+ Sección»: una vacía (solo el título, para armar el informe a mano), las genéricas y las de cada componente
 * (primero las del tipo del informe). [layout]: diseño de fotos para una sección vacía que empieza página.
 */
@Composable
fun SectionPickerDialog(tags: List<String>, layout: String, onPick: (Components.Part) -> Unit, onCancel: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var newPage by remember { mutableStateOf(false) }
    val comps = Access.components(LocalContext.current).sortedBy { if (it.key in tags) 0 else 1 }
    var expanded by remember { mutableStateOf(comps.firstOrNull { it.key in tags }?.key ?: "") }
    @Composable fun part(p: Components.Part, indent: Boolean = true) =
        Column(Modifier.fillMaxWidth().clickable { onPick(p) }.padding(start = if (indent) 12.dp else 0.dp, top = 6.dp, bottom = 6.dp)) {
            Text(p.title, style = MaterialTheme.typography.bodyLarge)
            val d = listOfNotNull(if (p.layout.isNotEmpty()) "con fotos: " + layoutName(p.layout).lowercase() else null,
                p.table?.let { "tabla: " + it.cols.joinToString(", ").lowercase() },
                p.body.lines().firstOrNull()?.takeIf { it.isNotBlank() }).joinToString(" · ")
            if (d.isNotEmpty()) Text(d, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    AlertDialog(onDismissRequest = onCancel, title = { Text("Agregar sección") },
        text = {
            LazyColumn(Modifier.heightIn(max = 520.dp)) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Sección vacía", style = MaterialTheme.typography.titleSmall)
                        Text("Solo el título, sin texto ni elementos: debajo pones lo que quieras (textos, fotos u otras secciones).",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(title, { title = Limits.cut(it, Limits.ITEM_TITLE) }, label = { Text("Título") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Registro fotográfico") })
                        Sw("Empieza en página nueva con su diseño de fotos", newPage) { newPage = it }
                        Button(onClick = { onPick(Components.Part(title.trim().ifEmpty { "Nueva sección" }, "", if (newPage) layout else "")) }) {
                            Text("Agregar sección vacía")
                        }
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        Text("Generales", style = MaterialTheme.typography.titleSmall)
                    }
                }
                items(Components.generic, key = { "g" + it.title }) { part(it) }
                for (c in comps) {
                    item(key = c.key) {
                        Row(Modifier.fillMaxWidth().clickable { expanded = if (expanded == c.key) "" else c.key }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(c.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                                color = if (c.key in tags) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            Text(if (expanded == c.key) "▲" else "▼")
                        }
                    }
                    // De cada componente: sus secciones extra y también las de su plantilla (por si se borraron).
                    if (expanded == c.key) items((c.sections + c.template).distinctBy { it.title }, key = { c.key + "|" + it.title }) { part(it) }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/** Cambia el día del informe conservando la hora. El selector entrega la fecha en UTC. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportDateDialog(current: Long, onOk: (Long) -> Unit, onCancel: () -> Unit) {
    val local = java.util.Calendar.getInstance().apply { timeInMillis = current }
    val utc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
        clear(); set(local.get(java.util.Calendar.YEAR), local.get(java.util.Calendar.MONTH), local.get(java.util.Calendar.DAY_OF_MONTH))
    }
    val st = rememberDatePickerState(initialSelectedDateMillis = utc.timeInMillis)
    DatePickerDialog(onDismissRequest = onCancel,
        confirmButton = {
            TextButton(onClick = {
                val sel = st.selectedDateMillis ?: return@TextButton onCancel()
                val d = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = sel }
                local.set(d.get(java.util.Calendar.YEAR), d.get(java.util.Calendar.MONTH), d.get(java.util.Calendar.DAY_OF_MONTH))
                onOk(local.timeInMillis)
            }) { Text("Aceptar") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } }) { DatePicker(st) }
}
