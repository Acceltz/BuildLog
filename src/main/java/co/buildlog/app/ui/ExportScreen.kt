package co.buildlog.app.ui

import co.buildlog.app.*
import co.buildlog.app.camera.*
import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * 0.22: «PDF del informe» y la hoja «PDF listo» (diseño «interfaz completa», p. 16). Las páginas que saldrán se ven antes de
 * generar ([PdfPages]); las opciones van en chips; el botón naranja de abajo genera o abre. `PdfOptions` (Configuración › PDF) y
 * `ExportActions` (Mis exportaciones) siguen con su firma.
 */

/** Las páginas de un PDF ya hecho: cuántas tiene y las primeras como mapas de bits pequeños (se liberan al salir de la pantalla). */
internal class PdfThumbs(val count: Int, val pages: List<Bitmap>)

/**
 * Abre el PDF [f] con `PdfRenderer` y devuelve su número de páginas y, de ellas, las [max] primeras de [widthPx] de ancho (con
 * [max] = 0 solo cuenta). Se llama fuera del hilo principal. Nulo si el archivo no se puede leer.
 */
internal fun renderThumbs(f: File, max: Int, widthPx: Int): PdfThumbs? = try {
    ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        val r = PdfRenderer(pfd)
        try {
            val out = ArrayList<Bitmap>()
            for (i in 0 until minOf(max, r.pageCount)) {
                val pg = r.openPage(i)
                try {
                    val bm = Bitmap.createBitmap(widthPx, (widthPx * pg.height.toFloat() / pg.width).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    bm.eraseColor(AColor.WHITE)
                    pg.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    out += bm
                } finally { pg.close() }
            }
            PdfThumbs(r.pageCount, out)
        } finally { r.close() }
    }
} catch (e: Exception) { null }

@Composable
private fun SectionLabel(t: String) =
    Text(t.uppercase(), style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Una página del esquema, dibujada con los colores del tema (no es el PDF: es cómo se reparte). */
@Composable
private fun PageSketch(p: PdfPages.Page, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val ink = cs.outline.copy(alpha = 0.55f)
    val photo = cs.primary.copy(alpha = 0.25f)
    Canvas(modifier) {
        val w = size.width; val h = size.height; val m = w * 0.12f
        fun lines(x: Float, y: Float, lw: Float, n: Int, step: Float) {
            for (i in 0 until n) drawRect(ink, Offset(x, y + i * step), Size(if (i == n - 1) lw * 0.6f else lw, 1.5.dp.toPx()))
        }
        when (p.kind) {
            PdfPages.Kind.COVER -> {
                drawRect(cs.onSurface.copy(alpha = 0.75f), Offset(m, m), Size(w * 0.5f, 3.dp.toPx()))
                drawRoundRect(photo, Offset(m, h * 0.28f), Size(w - 2 * m, h * 0.34f), CornerRadius(2.dp.toPx()))
                lines(m, h * 0.7f, w - 2 * m, 3, 5.dp.toPx())
            }
            PdfPages.Kind.TEXT -> {
                drawRect(cs.onSurface.copy(alpha = 0.75f), Offset(m, m), Size(w * 0.45f, 3.dp.toPx()))
                lines(m, m + 9.dp.toPx(), w - 2 * m, ((h - 2 * m - 9.dp.toPx()) / 5.dp.toPx()).toInt().coerceIn(1, 12), 5.dp.toPx())
            }
            PdfPages.Kind.PHOTOS -> {
                val rows = p.slots.coerceAtLeast(1)
                val cell = (h - 2 * m) / rows
                for (r in 0 until p.photos.coerceAtMost(rows)) {
                    val top = m + r * cell
                    if (rows == 1) drawRoundRect(photo, Offset(m, top), Size(w - 2 * m, cell * 0.7f), CornerRadius(2.dp.toPx()))
                    else {
                        drawRoundRect(photo, Offset(m, top + 1.dp.toPx()), Size((w - 2 * m) * 0.5f, cell - 3.dp.toPx()), CornerRadius(2.dp.toPx()))
                        lines(m + (w - 2 * m) * 0.58f, top + 3.dp.toPx(), (w - 2 * m) * 0.42f, 3, 4.dp.toPx())
                    }
                }
            }
            PdfPages.Kind.PLAN -> {
                drawRect(ink, Offset(m, m), Size(w - 2 * m, h - 2 * m), style = Stroke(1.5.dp.toPx()))
                drawLine(ink, Offset(m, h - m), Offset(w - m, m), 1.5.dp.toPx())
            }
            PdfPages.Kind.FINDINGS -> {
                drawRect(cs.onSurface.copy(alpha = 0.75f), Offset(m, m), Size(w * 0.45f, 3.dp.toPx()))
                for (r in 0 until 6) drawRect(ink, Offset(m, m + 9.dp.toPx() + r * 6.dp.toPx()), Size(w - 2 * m, 1.dp.toPx()))
            }
            PdfPages.Kind.BLANK -> Unit
        }
    }
}

private val THUMB_W = 64.dp
private val THUMB_H = 84.dp

/** Fila de páginas: las de verdad si hay PDF al día; si no, el esquema. Tocar una abre la vista previa grande. */
@Composable
private fun PagesRow(est: List<PdfPages.Page>, real: PdfThumbs?, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    val tile = Modifier.size(THUMB_W, THUMB_H).clip(shape).background(cs.surfaceContainerLowest).border(1.dp, cs.outlineVariant, shape)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (real != null && real.pages.isNotEmpty()) {
            real.pages.forEachIndexed { i, b ->
                Image(b.asImageBitmap(), "Página ${i + 1}", tile.clickable(onClick = onOpen), contentScale = ContentScale.Fit)
            }
            val more = real.count - real.pages.size
            if (more > 0) Box(tile.clickable(onClick = onOpen), contentAlignment = Alignment.Center) { Text("+$more", color = cs.onSurfaceVariant, fontWeight = FontWeight.Bold) }
        } else {
            est.take(7).forEachIndexed { i, p ->
                PageSketch(p, tile.clickable(onClick = onOpen).semantics { contentDescription = "Página ${i + 1}" })
            }
            if (est.size > 7) Box(tile.clickable(onClick = onOpen), contentAlignment = Alignment.Center) { Text("+${est.size - 7}", color = cs.onSurfaceVariant, fontWeight = FontWeight.Bold) }
        }
    }
}

/** Fotos por página que tienen chip («6» no sale: el PDF no tiene ese diseño). */
private val PHOTOS_PER_PAGE_CHIPS = listOf("FULL" to "1", "TWO" to "2", "FOUR" to "4")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExportScreen(vm: MainVm, id: Long) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val report = vm.reports.collectAsStateCompat().firstOrNull { it.id == id }
    val reports = vm.reports.collectAsStateCompat()
    val groups = vm.groups.collectAsStateCompat()
    val s = vm.settings
    // Formato de entidad en uso: escogerlo aquí hace lo mismo que en Configuración (Formats.activate).
    var form by remember { mutableStateOf(CompanyStore.load(ctx).form) }
    var formatsVer by remember { mutableIntStateOf(0) }
    val formats = remember(formatsVer) { Formats.all(ctx) }
    // Al entrar y cada vez que cambia algo que va en el PDF: ¿sigue valiendo el último PDF de este informe?
    LaunchedEffect(id, vm.settings, form, vm.exportExtras.toList(), vm.exportAnnex.toList()) { vm.openExport(id) }
    // Solo el PDF de ESTE informe (etapa 4, hallazgo 1): antes de que openExport corra, vm.exported puede ser el de otro.
    val exported = vm.exported?.takeIf { exportShows(vm.exportFor, id) }
    val upToDate = exported != null && vm.exportCurrent

    var pickingReports by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var openAfter by remember { mutableStateOf(false) }
    // La hoja «PDF listo» sube sola solo si se abre después de «Generar PDF» o «Generar con los cambios»; nunca con la vista previa.
    // Sobrevive a girar el teléfono.
    var uploadOnSheet by rememberSaveable { mutableStateOf(false) }
    var symbols by remember { mutableStateOf(false) }
    val pickPdf = rememberLauncherForActivityResultCompat(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        for (u in uris) if (vm.exportAnnex.none { it.second == u }) vm.exportAnnex += displayName(ctx, u) to u
    }

    // ---- las páginas: el esquema (fuera del hilo principal se leen los elementos) y, con PDF al día, las de verdad ----
    var items by remember(id) { mutableStateOf<List<ItemE>?>(null) }
    var extraItems by remember { mutableStateOf<List<List<ItemE>>>(emptyList()) }
    LaunchedEffect(id, vm.exportExtras.toList()) {
        val dao = Db.open(ctx).dao()
        val xs = vm.exportExtras.toList()
        withContext(Dispatchers.IO) { dao.itemsOf(id) to xs.map { dao.itemsOf(it) } }.let { items = it.first; extraItems = it.second }
    }
    val est = remember(items, extraItems, s) {
        PdfPages.of(items.orEmpty(), s) + extraItems.flatMap { PdfPages.of(it, s.copy(cover = false, findingsTable = false)) }
    }
    val lowRam = remember { ctx.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true }
    // En gama baja las páginas de verdad salen solo al tocar «Ver páginas»; el número de páginas se lee siempre.
    var wantReal by remember { mutableStateOf(!lowRam) }
    var real by remember { mutableStateOf<PdfThumbs?>(null) }
    val shown = if (upToDate) exported else null
    LaunchedEffect(shown?.path, shown?.lastModified(), wantReal) {
        real = if (shown == null) null else withContext(Dispatchers.IO) { renderThumbs(shown, if (wantReal) 4 else 0, 200) }
    }
    DisposableEffect(real) { val r = real; onDispose { r?.pages?.forEach { if (!it.isRecycled) it.recycle() } } }
    val pageCount = real?.count ?: est.size
    val exact = real != null

    fun preview() {
        val f = exported
        uploadOnSheet = false
        if (f != null && vm.exportCurrent) Exports.open(ctx, f)
        else if (report != null && !vm.exporting) { openAfter = true; vm.export(report) }
    }
    // «Vista previa grande» sin PDF al día: se genera y, al terminar, se abre (sin la hoja de «PDF listo»).
    LaunchedEffect(vm.exporting) {
        if (!vm.exporting && openAfter) {
            openAfter = false
            val f = vm.exported
            if (f != null && vm.exportCurrent && vm.exportError == null) { vm.exportSheet = false; Exports.open(ctx, f) }
        }
    }
    fun chooseFormat(fid: String) {
        scope.launch {
            withContext(Dispatchers.IO) {
                val co = CompanyStore.load(ctx)
                Formats.keepActive(ctx, co)
                if (fid.isEmpty()) CompanyStore.save(ctx, co.copy(form = "", formImage = false)) else Formats.byId(ctx, fid)?.let { Formats.activate(ctx, it) }
            }
            form = fid; formatsVer++
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("PDF del informe", fontWeight = FontWeight.ExtraBold, maxLines = 1)
                        Text("${report?.title ?: ""} · ${PdfPages.count(pageCount, exact)}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más acciones") }
                        DropdownMenu(menu, { menu = false }) {
                            if (exported != null) DropdownMenuItem({ Text("Borrar el PDF anterior") }, { menu = false; deleting = true })
                            DropdownMenuItem({ Text("Vista previa grande") }, { menu = false; preview() })
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
                Button(
                    onClick = { if (upToDate) exported?.let { Exports.open(ctx, it) } else report?.let { uploadOnSheet = true; vm.export(it) } },
                    enabled = !vm.exporting && report != null,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Text(when {
                        vm.exporting -> "Generando…"
                        upToDate -> "Abrir el PDF"
                        exported != null -> "Generar con los cambios (reemplaza el anterior)"
                        else -> "Generar PDF"
                    }, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // PÁGINAS
            PagesRow(est, real) { preview() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(when {
                    real?.pages?.isNotEmpty() == true -> "Estas son las primeras páginas del PDF."
                    upToDate && !wantReal -> "Toca «Ver páginas» para ver las del PDF."
                    else -> "Así se reparten las páginas, más o menos. Al generar, las ves de verdad."
                },
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (lowRam && upToDate && !wantReal) TextButton(onClick = { wantReal = true }) { Text("Ver páginas") }
            }
            if (exported != null && !vm.exportCurrent) Text("Cambiaste algo después de generar el PDF anterior.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)

            SectionLabel("Papel")
            Chips(listOf("CARTA" to "Carta", "OFICIO" to "Oficio", "A4" to "A4"), s.paper) { vm.updateSettings(s.copy(paper = it)) }

            SectionLabel("Fotos por página")
            Chips(PHOTOS_PER_PAGE_CHIPS, s.layout.takeIf { l -> PHOTOS_PER_PAGE_CHIPS.any { it.first == l } } ?: "") { vm.updateSettings(s.copy(layout = it)) }
            if (PHOTOS_PER_PAGE_CHIPS.none { it.first == s.layout }) Text("Ahora: ${layoutName(s.layout)}. Cámbialo en «Más…».", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionLabel("Formato")
            Chips(listOf("" to "Mi empresa") + formats.map { it.id to (if (it.builtIn) it.id else it.entity.ifBlank { "Sin nombre" }.take(24)) }, form) { chooseFormat(it) }

            SectionLabel("Calidad")
            Chips(listOf("ESTANDAR" to "Estándar 200 ppp", "ALTA" to "Alta", "PEQUENOS" to "Archivo pequeño"), s.quality) { vm.updateSettings(s.copy(quality = it)) }
            if (s.quality == "PERSONALIZADA") Text("Ahora: personalizada. Cámbiala en «Más…».", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Spacer(Modifier.height(2.dp))
            Sw("Portada con la foto del informe", s.cover) { vm.updateSettings(s.copy(cover = it)) }
            Sw("Tabla de hallazgos al final", s.findingsTable) { vm.updateSettings(s.copy(findingsTable = it)) }
            Sw("Numerar «Página X de Y»", s.pageTotal) { vm.updateSettings(s.copy(pageTotal = it)) }

            // Lo que se agrega a este PDF
            vm.exportExtras.toList().forEach { x ->
                val r = reports.firstOrNull { it.id == x }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph("report", Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(8.dp))
                    Text(r?.title ?: "(informe borrado)", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { vm.exportExtras.remove(x) }) { Icon(Icons.Default.Close, "Quitar") }
                }
            }
            vm.exportAnnex.toList().forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("PDF", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp))
                    Text(a.first, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { vm.exportAnnex.remove(a) }) { Icon(Icons.Default.Close, "Quitar") }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val cc = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.primaryContainer, labelColor = MaterialTheme.colorScheme.onPrimaryContainer)
                AssistChip(onClick = { pickingReports = true }, label = { Text("+ Informes de la app") }, colors = cc, border = null)
                AssistChip(onClick = { pickPdf.launch(arrayOf("application/pdf")) }, label = { Text("+ PDF del teléfono") }, colors = cc, border = null)
                AssistChip(onClick = { more = true }, label = { Text("Más…") }, border = AssistChipDefaults.assistChipBorder(true))
            }
            vm.exportError?.let { Text("No se pudo generar el PDF: $it", color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (pickingReports) {
        val sel = remember { mutableStateListOf<Long>().apply { addAll(vm.exportExtras) } }
        AlertDialog(onDismissRequest = { pickingReports = false }, title = { Text("Informes para agregar") },
            text = {
                LazyColumn {
                    val others = reports.filter { it.id != id }
                    if (others.isEmpty()) item { Text("No hay otros informes.") }
                    groups.forEach { g ->
                        val rs = others.filter { it.groupId == g.id }
                        if (rs.isNotEmpty()) item(key = "g" + g.id) { Text(g.name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall) }
                        items(rs, key = { "r" + it.id }) { r ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { if (r.id in sel) sel.remove(r.id) else sel.add(r.id) }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(r.id in sel, null)
                                Column(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
                                    Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(Fmt.day(r.createdAt), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.exportExtras.clear(); vm.exportExtras.addAll(sel); pickingReports = false }) { Text("Aceptar") } },
            dismissButton = { TextButton(onClick = { pickingReports = false }) { Text("Cancelar") } })
    }
    if (deleting) exported?.let { f ->
        AlertDialog(onDismissRequest = { deleting = false }, title = { Text("Borrar el PDF anterior") },
            text = { Text("¿Borrar «${f.name}» de «Mis exportaciones»? La copia de Documents, si hay, no se toca. Después puedes generar el PDF otra vez.") },
            confirmButton = { TextButton(onClick = { f.delete(); deleting = false; vm.openExport(id) }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancelar") } })
    }
    if (more) PdfMoreSheet(vm) { more = false }
    val f = exported
    if (vm.exportSheet && f != null && !openAfter) ExportSheet(vm, f, id, uploadOnSheet, report?.groupId ?: 0L, groups.firstOrNull { it.id == report?.groupId }?.name ?: "", vm.exportNotice) { vm.exportSheet = false }
}

/** «Más…»: todas las opciones del PDF que no tienen chip (diseño de las fotos, bordes, qué mostrar, etiquetas, marca, emojis…). Cada una se guarda al tocarla. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfMoreSheet(vm: MainVm, onClose: () -> Unit) {
    val s = vm.settings
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Más opciones del PDF", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
            SectionLabel("Diseño de las fotos")
            LayoutPicker(s.layout) { vm.updateSettings(s.copy(layout = it)) }
            if (s.layout == "FULL") Sw("Forzar vertical", s.portrait) { vm.updateSettings(s.copy(portrait = it)) }
            else Sw("Bordes de tabla", s.table) { vm.updateSettings(s.copy(table = it)) }
            SectionLabel("Calidad")
            Chips(listOf("ALTA" to "Alta", "ESTANDAR" to "Estándar", "PEQUENOS" to "Archivo pequeño", "PERSONALIZADA" to "Personalizada"), s.quality) { vm.updateSettings(s.copy(quality = it)) }
            PdfCustomQuality(vm)
            PdfMoreOptions(vm, inMain = false)
            TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text("Listo") }
        }
    }
}

/**
 * «Guardar en…»: elige carpeta y copia el PDF en segundo plano (un PDF grande en el hilo de la pantalla la congelaba).
 * Devuelve la acción que abre el selector.
 */
@Composable
fun rememberSaveAs(f: File): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/pdf")) { u: Uri? ->
        if (u != null) scope.launch {
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Exports.copyTo(ctx, f, u) }
            Toast.makeText(ctx, if (ok) "PDF guardado" else "No se pudo guardar el PDF", Toast.LENGTH_SHORT).show()
        }
    }
    return { pick.launch(f.name) }
}

/** Aviso del PDF recién generado (signos que no salen, textos cortados), en el color de los errores para que se vea. */
@Composable
fun NoticeText(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)

/** Una línea de estado de la hoja (ámbar o verde, con los colores de [StatusColors]) y, si hace falta, su botón. */
@Composable
private fun StatusLine(text: String, tone: Tone, modifier: Modifier = Modifier, action: Pair<String, () -> Unit>? = null, onClick: (() -> Unit)? = null) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val (fg, bg) = StatusColors.of(tone, dark)
    val click = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg).then(click).heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(if (tone == Tone.GREEN) Icons.Default.CheckCircle else Icons.Default.Warning, null, Modifier.size(18.dp), tint = fg)
        Spacer(Modifier.width(8.dp))
        Text(text, Modifier.weight(1f), color = fg, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (action != null) TextButton(onClick = action.second, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(action.first, color = fg, fontWeight = FontWeight.Bold) }
    }
}

/** La subida de la hoja «PDF listo». */
private sealed interface Up {
    object None : Up
    object Offline : Up
    object Busy : Up
    object Manual : Up
    /** Cambió algo del informe después de armar este PDF: no se sube (sería una copia de más). */
    object Stale : Up
    /** Al día pero sin subir (no se generó ahora): solo con el botón. */
    object Idle : Up
    class Done(val where: String) : Up
    class Failed(val msg: String) : Up
}

/**
 * Al terminar de generar: hoja «PDF listo» con el archivo, la subida al equipo (solo con código del equipo y proyecto ligado) y
 * lo que se hace con el PDF: Compartir (el selector de Android), Abrir y Guardar en…. [notice]: aviso de lo que no salió bien en
 * el PDF (V4 de la pasada de caos de la 0.16.0).
 *
 * Subida: con señal y el PDF al día de solo este informe, sube al abrirse la hoja con la misma subida de siempre
 * ([Sync.uploadExport]); esa mira la huella guardada y no repite un informe que la sincronización ya subió. Sin señal queda para
 * la sincronización, que lo sube sola cuando vuelva.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(vm: MainVm, f: File, rid: Long, autoUpload: Boolean, groupId: Long, project: String, notice: String?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val saveAs = rememberSaveAs(f)
    val plain = vm.exportCurrent && vm.exportIsPlain(rid)
    val linked = remember(groupId) { TeamStore.load(app)?.takeIf { !it.revoked } != null && Projects.projectOf(app, groupId) != null }
    var up by remember(f.path) { mutableStateOf<Up>(Up.None) }
    var pages by remember(f.path) { mutableStateOf<Int?>(null) }
    var showNotice by remember { mutableStateOf(false) }
    val alive = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { alive[0] = false } }

    fun upload() {
        if (vm.uploading) return
        up = Up.Busy; vm.uploading = true
        vm.viewModelScope.launch {
            val msg = try {
                withContext(Dispatchers.IO) { Sync.uploadExport(app, rid, f, plain, Db.open(app).dao(), fresh = { vm.currentPdf(rid)?.path == f.path }) }
            } catch (e: CancellationException) { vm.uploading = false; throw e
            } catch (e: Throwable) { "No se pudo subir: ${e.message ?: e}" }
            vm.uploading = false
            val ok = PdfPages.uploaded(msg)
            if (alive[0]) up = when { ok -> Up.Done(PdfPages.uploadedWhere(msg)); !hasInternet(app) -> Up.Offline; else -> Up.Failed(msg) }
            else if (!ok) vm.message = msg
        }
    }
    LaunchedEffect(f.path, f.lastModified()) {
        pages = withContext(Dispatchers.IO) { renderThumbs(f, 0, 0)?.count }
        if (!linked) { up = Up.None; return@LaunchedEffect }
        if (!plain) { up = Up.Manual; return@LaunchedEffect }
        // Otra subida en curso (otro informe, o este mismo antes de girar): «Subiendo…» y, al terminar, se mira una sola vez. Si este PDF
        // ya quedó subido, `Sync.uploadExport` lo dice sin subir otra copia (la huella guardada); si no, lo sube.
        if (vm.uploading) { up = Up.Busy; snapshotFlow { vm.uploading }.first { !it } }
        val fresh = vm.currentPdf(rid)?.path == f.path
        val online = hasInternet(app)
        up = when {
            !fresh -> Up.Stale
            !online -> Up.Offline
            PdfPages.autoUpload(fromGenerate = autoUpload, fresh = fresh, plain = plain, linked = linked, online = online) -> { upload(); Up.Busy }
            else -> Up.Idle
        }
    }

    // La hoja se abría a media pantalla y «Cerrar» quedaba debajo de la barra de 3 botones (V1 de la pasada de caos de la 0.16.0):
    // se abre entera, y si no cabe se recorre.
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.errorContainer), contentAlignment = Alignment.Center) {
                    Text("PDF", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text("PDF listo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    Text(listOfNotNull(f.name, pages?.let { "$it págs." }, sizeText(f.length())).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            when (val u = up) {
                Up.None -> Unit
                Up.Offline -> StatusLine("Sin señal: se sube solo a la carpeta del equipo cuando vuelva", Tone.AMBER)
                Up.Busy -> StatusLine("Subiendo…", Tone.AMBER)
                Up.Stale -> StatusLine("Cambió algo del informe después de armar este PDF: genéralo otra vez para subirlo.", Tone.AMBER)
                Up.Idle -> StatusLine("Todavía no está en la carpeta del equipo.", Tone.AMBER, action = "Subir ahora" to { upload() })
                Up.Manual -> StatusLine("Este PDF lleva otros informes o PDF agregados: no se sube solo.", Tone.AMBER, action = "Subir ahora" to { upload() })
                is Up.Done -> StatusLine(if (u.where.isEmpty()) "Subido a Informes/" else "Subido a ${u.where}", Tone.GREEN)
                is Up.Failed -> StatusLine(u.msg, Tone.AMBER, action = "Subir ahora" to { upload() })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { Exports.share(ctx, f) }, Modifier.weight(1.2f).heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Icon(Icons.Default.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Compartir", maxLines = 1)
                }
                OutlinedButton(onClick = { Exports.open(ctx, f) }, Modifier.weight(0.8f).heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Abrir", maxLines = 1) }
                OutlinedButton(onClick = { saveAs() }, Modifier.weight(1.1f).heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Guardar en…", maxLines = 1) }
            }
            Text("Queda también en «Mis exportaciones»" + (if (DocsStore.available && project.isNotBlank()) " y en ${DocsStore.path(project).trimEnd('/')}" else "") +
                ". Si cambias algo del informe, el botón de la pantalla dirá «Generar con los cambios».",
                style = MaterialTheme.typography.bodySmall, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PdfPages.noticeLabel(notice)?.let { StatusLine(it, Tone.AMBER, onClick = { showNotice = true }) }
            TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text("Cerrar") }
        }
    }
    if (showNotice && notice != null) AlertDialog(onDismissRequest = { showNotice = false }, title = { Text("Avisos del PDF") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(notice) } },
        confirmButton = { TextButton(onClick = { showNotice = false }) { Text("Entendido") } })
}

/** Resolución y calidad JPEG de la calidad «Personalizada». */
@Composable
private fun PdfCustomQuality(vm: MainVm) {
    val s = vm.settings
    if (s.quality != "PERSONALIZADA") return
    Text("Resolución de imagen: ${s.dpi} DPI")
    Slider(s.dpi.toFloat(), { vm.updateSettings(s.copy(dpi = it.toInt())) }, valueRange = 72f..400f)
    Text("Calidad JPEG: ${s.jpeg}")
    Slider(s.jpeg.toFloat(), { vm.updateSettings(s.copy(jpeg = it.toInt())) }, valueRange = 50f..100f)
}

/**
 * Lo de las opciones del PDF que no es papel, diseño, portada ni calidad: qué mostrar, qué sale en cada foto, etiquetas, marca,
 * seguimiento y otros. [inMain]: Configuración › PDF lo muestra completo, con la tabla de hallazgos y «Página X de Y»; en la hoja
 * «Más…» esos dos ya están en la pantalla, con interruptor.
 */
@Composable
internal fun PdfMoreOptions(vm: MainVm, inMain: Boolean) {
    val s = vm.settings
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Sw("Mostrar textos", s.texts) { vm.updateSettings(s.copy(texts = it)) }
        Sw("Mostrar fotos", s.photos) { vm.updateSettings(s.copy(photos = it)) }
        Text("Qué mostrar en cada foto", style = MaterialTheme.typography.titleSmall)
        Sw("Número («${s.label()} 1»)", s.photoNumber) { vm.updateSettings(s.copy(photoNumber = it)) }
        Sw("Título", s.photoTitle) { vm.updateSettings(s.copy(photoTitle = it)) }
        Sw("Fecha de la foto", s.photoDate) { vm.updateSettings(s.copy(photoDate = it)) }
        Sw("Notas", s.notes) { vm.updateSettings(s.copy(notes = it)) }
        Sw("Coordenadas GPS", s.photoGps) { vm.updateSettings(s.copy(photoGps = it)) }
        // Leen directo las opciones: después de «Restablecer» muestran el valor de fábrica, no el que tenían.
        OutlinedTextField(s.photoLabel, { vm.updateSettings(vm.settings.copy(photoLabel = Limits.cut(it, Limits.LABEL))) },
            label = { Text("Etiqueta de las fotos (Foto, Registro, Imagen…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(s.stationLabel, { vm.updateSettings(vm.settings.copy(stationLabel = Limits.cut(it, Limits.LABEL))) },
            label = { Text("Nombre de la ubicación (Abscisa, PR, Ubicación…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Marca sobre la foto", style = MaterialTheme.typography.titleSmall)
        MarkOptions(vm)
        Text("Seguimiento y hallazgos", style = MaterialTheme.typography.titleSmall)
        Sw("Fotos de seguimiento junto a su «antes»", s.pairs) { vm.updateSettings(s.copy(pairs = it)) }
        if (inMain) Sw("Tabla de hallazgos al final", s.findingsTable) { vm.updateSettings(s.copy(findingsTable = it)) }
        Text("Otros", style = MaterialTheme.typography.titleSmall)
        Sw("Filtrar emojis", s.noEmoji) { vm.updateSettings(s.copy(noEmoji = it)) }
        if (inMain) Sw("Numerar «Página X de Y»", s.pageTotal) { vm.updateSettings(s.copy(pageTotal = it)) }
    }
}

/** Opciones del PDF (se guardan al tocarlas y valen para todas las exportaciones y la sincronización). Las usa Configuración › PDF. */
@Composable
fun PdfOptions(vm: MainVm) {
    val s = vm.settings
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Papel", style = MaterialTheme.typography.titleSmall)
        Chips(listOf("A4" to "A4", "CARTA" to "Carta", "OFICIO" to "Oficio"), s.paper) { vm.updateSettings(s.copy(paper = it)) }
        Text("Diseño de las fotos", style = MaterialTheme.typography.titleSmall)
        LayoutPicker(s.layout) { vm.updateSettings(s.copy(layout = it)) }
        if (s.layout == "FULL") Sw("Forzar vertical", s.portrait) { vm.updateSettings(s.copy(portrait = it)) }
        else Sw("Bordes de tabla", s.table) { vm.updateSettings(s.copy(table = it)) }
        Sw("Incluir portada", s.cover) { vm.updateSettings(s.copy(cover = it)) }
        Text("Calidad", style = MaterialTheme.typography.titleSmall)
        Chips(listOf("ALTA" to "Alta", "ESTANDAR" to "Estándar", "PEQUENOS" to "Archivos pequeños", "PERSONALIZADA" to "Personalizada"), s.quality) { vm.updateSettings(s.copy(quality = it)) }
        PdfCustomQuality(vm)
        PdfMoreOptions(vm, inMain = true)
    }
}

/** Botones para un PDF: abrir, compartir, enviar a Dropbox / Drive / OneDrive, guardar en una carpeta y (opcional) borrar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportActions(f: File, uploading: Boolean, onUpload: () -> Unit, onDeleted: (() -> Unit)?) {
    val ctx = LocalContext.current
    val saveAs = rememberSaveAs(f)
    var deleting by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { Exports.open(ctx, f) }) { Text("Abrir") }
        Button(onClick = { Exports.share(ctx, f) }) { Text("Compartir") }
        OutlinedButton(onClick = onUpload, enabled = !uploading) { Text(if (uploading) "Subiendo…" else "Subir a Dropbox") }
        Exports.clouds.forEach { c -> OutlinedButton(onClick = { Exports.sendTo(ctx, f, c) }) { Text(c.name) } }
        OutlinedButton(onClick = { saveAs() }) { Text("Guardar en…") }
        if (onDeleted != null) TextButton(onClick = { deleting = true }) { Text("Borrar") }
    }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("Borrar PDF") }, text = { Text("¿Borrar «${f.name}»?") },
        confirmButton = { TextButton(onClick = { f.delete(); deleting = false; onDeleted?.invoke() }) { Text("Borrar") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancelar") } })
}
