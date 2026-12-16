package co.buildlog.app.sketch

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.buildlog.app.MainVm
import co.buildlog.app.Screen
import co.buildlog.app.ui.collectAsStateCompat
import co.buildlog.app.ui.StatusTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * El inicio de Planos (0.23, p22 del diseño): proyecto y Fijados arriba; «Recientes» en tarjetas con la vista del plano y su estado;
 * «Llegaron al teléfono» con los DWG, DXF y LandXML de las carpetas vigiladas («Nuevo» si no se han abierto) y sus carpetas; atajos abajo.
 * [list]: todos los planos (nulo mientras se leen); [groupId]: el proyecto escogido (0 = todos); [query]: lo que se busca.
 */
@Composable
internal fun PlanHome(vm: MainVm, list: List<Sketch>?, groupId: Long, onGroup: (Long) -> Unit, pinnedOnly: Boolean, onPinned: (Boolean) -> Unit,
                      query: String, onOpenFile: () -> Unit, onAddFolder: () -> Unit, onBrowse: (String) -> Unit, onArrived: (Uri, Sketch?) -> Unit,
                      onRename: (Sketch) -> Unit, onChanged: () -> Unit, onBlocks: () -> Unit) {
    val ctx = LocalContext.current
    val groups = vm.groups.collectAsStateCompat()
    val live = groups.filter { it.deletedAt == 0L }
    val pins = SketchPrefs.pinned(ctx)
    val shown = remember(list, groupId, groups, pinnedOnly, pins, query) {
        list?.let { PlanCards.filter(it, groupId, groups, pinnedOnly, pins, query) }
    }
    var all by remember { mutableStateOf(false) }
    val folders = SketchPrefs.folders(ctx)
    // Lo que llegó a las carpetas vigiladas: se lee una vez por pantalla, fuera del hilo principal.
    val scan by produceState<Pair<List<PlanCards.Arrived>, Map<String, Pair<String, Int>>>?>(null, folders) {
        value = withContext(Dispatchers.IO) { scanFolders(ctx, folders) }
    }
    val opened = remember(list) { list.orEmpty().filter { it.base != null } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp + co.buildlog.app.ui.LocalBarOverlap.current)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                var open by remember { mutableStateOf(false) }
                Box(Modifier.weight(1f, fill = false)) {
                    AssistChip(onClick = { open = true }, label = {
                        Text(live.firstOrNull { it.id == groupId }?.name ?: "Todos los proyectos", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }, leadingIcon = { SketchGlyph("folder", Modifier.size(18.dp), MaterialTheme.colorScheme.primary) },
                        trailingIcon = { Text("▾") }, modifier = Modifier.heightIn(min = 44.dp))
                    DropdownMenu(open, { open = false }) {
                        DropdownMenuItem(text = { Text("Todos") }, onClick = { open = false; onGroup(0L) })
                        live.forEach { g -> DropdownMenuItem(text = { Text(g.name) }, onClick = { open = false; onGroup(g.id) }) }
                    }
                }
                FilterChip(pinnedOnly, { onPinned(!pinnedOnly) }, label = { Text("Fijados ${list.orEmpty().count { it.id in pins }}") },
                    leadingIcon = { SketchGlyph("pin", Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant) },
                    modifier = Modifier.heightIn(min = 44.dp))
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (pinnedOnly) "Fijados" else "Recientes", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if ((shown?.size ?: 0) > 6) TextButton(onClick = { all = !all }) { Text(if (all) "Ver menos" else "Ver todos") }
            }
        }
        val l = shown
        when {
            l == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
            l.isEmpty() -> item {
                Text(when {
                    query.isNotBlank() -> "Ningún plano con «$query»."
                    pinnedOnly -> "Aquí quedan los planos que fijes (⋮ › Fijar)."
                    else -> "Crea un plano con «Nuevo plano» o abre uno DWG, DXF o LandXML con «Abrir archivo»."
                }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            all -> items(l, key = { "r" + it.id }) { s -> SketchRow(vm, s, onRename = { onRename(s) }, onChanged = onChanged) }
            else -> item {
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(l.take(12), key = { it.id }) { s -> PlanCard(s) { vm.go(Screen.SketchEdit(s.id)) } }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Llegaron al teléfono", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = onOpenFile, Modifier.heightIn(min = 44.dp)) {
                    SketchGlyph("file", Modifier.size(18.dp), MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp)); Text("Abrir archivo")
                }
            }
        }
        item {
            val sc = scan
            val arrived = remember(sc, opened) { sc?.let { PlanCards.arrived(it.first, opened) }.orEmpty() }
            if (folders.isEmpty()) Text("Agrega la carpeta donde te llegan los planos (Descargas o la de WhatsApp): aquí verás sus DWG, DXF y LandXML " +
                "sin buscarlos. BuildLog solo puede leerla.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                if (sc == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                arrived.forEach { (a, done) ->
                    val was = if (done) opened.filter { it.base?.name.equals(a.name, ignoreCase = true) }.maxByOrNull { it.updated } else null
                    FileRow("file", a.name, PlanCards.arrivedLine(a), badge = !done) {
                        onArrived(DocumentsContract.buildDocumentUriUsingTree(Uri.parse(a.tree), a.docId), was)
                    }
                    HorizontalDivider(Modifier.padding(start = 56.dp))
                }
                folders.forEach { f ->
                    val info = sc?.second?.get(f)
                    FileRow("folder", "Carpeta: " + (info?.first ?: "…"),
                        listOfNotNull(info?.second?.let { if (it == 1) "1 plano" else "$it planos" }, "se revisa sola").joinToString(" · ")) { onBrowse(f) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = onAddFolder, label = { Text("Agregar carpeta") }, modifier = Modifier.heightIn(min = 44.dp),
                    leadingIcon = { SketchGlyph("folder", Modifier.size(16.dp), MaterialTheme.colorScheme.primary) })
                AssistChip(onClick = onBlocks, label = { Text("Bloques") }, modifier = Modifier.heightIn(min = 44.dp))
                AssistChip(onClick = { vm.go(Screen.Trash) }, label = { Text("Papelera") }, modifier = Modifier.heightIn(min = 44.dp))
            }
        }
    }
}

/** Tarjeta de un plano reciente: su vista, nombre, «Abierto hoy 7:30» y estado. */
@Composable
private fun PlanCard(s: Sketch, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val img by produceState<Bitmap?>(null, s.id, s.updated) { value = withContext(Dispatchers.IO) { PlanCards.thumb(ctx, s) } }
    val missing = remember(s.id) { PlanCards.missing(ctx, s.id) }
    Card(onClick = onOpen, modifier = Modifier.width(176.dp), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Box(Modifier.fillMaxWidth().height(96.dp).background(androidx.compose.ui.graphics.Color(0xFF1B1F24)), contentAlignment = Alignment.Center) {
            val b = img
            if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else SketchGlyph(if (s.base != null) "plan" else "road", Modifier.size(40.dp), androidx.compose.ui.graphics.Color(0xFF8FA3B8))
        }
        Column(Modifier.padding(10.dp)) {
            Text(s.title.ifBlank { "Plano" }, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(PlanCards.opened(s), fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            PlanCards.state(s, missing)?.let { (t, tone) -> Spacer(Modifier.height(6.dp)); StatusTag(t, tone) }
        }
    }
}

/** Una fila de «Llegaron al teléfono»: un archivo (con «Nuevo» si no se ha abierto) o una carpeta vigilada. */
@Composable
private fun FileRow(glyph: String, title: String, sub: String, badge: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            SketchGlyph(glyph, Modifier.size(20.dp), MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        if (badge) Text("Nuevo", Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp), color = MaterialTheme.colorScheme.onPrimaryContainer, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
    }
}

/** Cuántos .xml o .zip por carpeta se abren para ver si son LandXML (los demás no se listan): la lista no se demora. */
private const val MAX_LOOKS = 100

/**
 * Lee las carpetas vigiladas (un nivel): los DWG, DXF y LandXML con su fecha, y por carpeta su nombre y cuántos planos tiene. Un .xml
 * o un .zip solo va si sus primeros 4 KB son de un LandXML (si no se puede leer, no va). Una carpeta a la que Android ya no da permiso
 * queda con 0.
 */
private fun scanFolders(c: Context, folders: List<String>): Pair<List<PlanCards.Arrived>, Map<String, Pair<String, Int>>> {
    val files = mutableListOf<PlanCards.Arrived>()
    val info = LinkedHashMap<String, Pair<String, Int>>()
    for (f in folders) {
        val tree = Uri.parse(f)
        val name = treeName(c, tree)
        var n = 0
        runCatching {
            val u = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            c.contentResolver.query(u, cols, null, null, null)?.use { cur ->
                var seen = 0
                var looks = 0
                while (cur.moveToNext() && seen++ < 5000) {
                    val nm = cur.getString(1) ?: continue
                    if (cur.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR || !PlanCards.isPlan(nm)) continue
                    val id = cur.getString(0) ?: continue
                    if (PlanCards.needsLook(nm) &&
                        (looks++ >= MAX_LOOKS || !PlanIntake.isLandXml(c, DocumentsContract.buildDocumentUriUsingTree(tree, id)))) continue
                    n++
                    files += PlanCards.Arrived(nm, if (cur.isNull(3)) 0L else cur.getLong(3), if (cur.isNull(4)) 0L else cur.getLong(4), name, id, f)
                }
            }
        }
        info[f] = name to n
    }
    return files to info
}


/**
 * Pestaña Planos del proyecto (0.23, p10 del diseño): «Recibidos de la oficina» (con «Abrir archivo») y «Hechos en BuildLog», cada
 * plano con su vista, de dónde viene y sus etiquetas («152 no se ven» abre el plano con esa hoja). [inReports]: en cuántos informes
 * está cada plano; [onMissing]: abrir el plano con la hoja de lo que no se ve.
 */
@Composable
fun ProjectPlansTab(vm: MainVm, sketches: List<Sketch>?, inReports: Map<String, Int>, onOpenFile: () -> Unit, onMissing: (Sketch) -> Unit,
                    onRename: (Sketch) -> Unit, onChanged: () -> Unit) {
    if (sketches == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    val received = sketches.filter { it.base != null }
    val own = sketches.filter { it.base == null }
    @Composable fun Head(text: String, action: (@Composable () -> Unit)? = null) =
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            action?.invoke()
        }
    @Composable fun Group(list: List<Sketch>) = Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        list.forEachIndexed { k, s ->
            if (k > 0) HorizontalDivider(Modifier.padding(start = 96.dp))
            ProjectPlanRow(vm, s, inReports[s.id] ?: 0, onMissing = { onMissing(s) }, onRename = { onRename(s) }, onChanged = onChanged)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item {
            Head("Recibidos de la oficina") {
                OutlinedButton(onClick = onOpenFile, Modifier.heightIn(min = 44.dp)) {
                    SketchGlyph("file", Modifier.size(18.dp), MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp)); Text("Abrir archivo")
                }
            }
            if (received.isEmpty()) Text("Aquí quedan los DWG, DXF y LandXML de la oficina que abras para este proyecto.", Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Group(received)
        }
        item {
            Head("Hechos en BuildLog")
            if (own.isEmpty()) Text("Toca «Nuevo plano»: nace con los datos del proyecto en la marquilla.", Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Group(own)
        }
    }
}

/** Una fila de la pestaña Planos del proyecto: vista, nombre, «Recibido · DWG · 12 dic» o «Mío · sobre el mapa · hoy…», etiquetas y ⋮. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProjectPlanRow(vm: MainVm, s: Sketch, inReports: Int, onMissing: () -> Unit, onRename: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val img by produceState<Bitmap?>(null, s.id, s.updated) { value = withContext(Dispatchers.IO) { PlanCards.thumb(ctx, s) } }
    val missing = remember(s.id, s.updated) { PlanCards.missing(ctx, s.id) }
    Row(Modifier.fillMaxWidth().clickable { vm.go(Screen.SketchEdit(s.id)) }.padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(72.dp, 56.dp).clip(RoundedCornerShape(10.dp)).background(androidx.compose.ui.graphics.Color(0xFF1B1F24)), contentAlignment = Alignment.Center) {
            val b = img
            if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else SketchGlyph(if (s.base != null) "plan" else "road", Modifier.size(28.dp), androidx.compose.ui.graphics.Color(0xFF8FA3B8))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(listOfNotNull(s.plan.number.ifBlank { null }, s.title.ifBlank { "Plano" }).joinToString(" "), fontWeight = FontWeight.Bold, fontSize = 14.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(PlanCards.rowLine(s), fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // En renglones (a 360 dp no cabían en uno); «⚠ N no se ven» se toca en 48 dp (revisión final 0.23).
            FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
                PlanCards.tags(s, missing, inReports).forEach { t ->
                    StatusTag((if (t.missing) "⚠ " else "") + t.text, t.tone,
                        if (t.missing) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onMissing).minimumInteractiveComponentSize()
                        else Modifier.align(Alignment.CenterVertically))
                }
            }
        }
        SketchMenu(vm, s, onRename, onChanged)
    }
}
