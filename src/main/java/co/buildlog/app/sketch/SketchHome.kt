package co.buildlog.app.sketch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import co.buildlog.app.*
import co.buildlog.app.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Planos (0.23, p22 del diseño): arriba buscar y ⋮ (Bloques, Ajustes del editor, Papelera); el proyecto y «Fijados»; «Recientes» en
 * tarjetas con la vista del plano; «Llegaron al teléfono» con los DWG, DXF y LandXML de las carpetas vigiladas y sus carpetas; «Nuevo plano»
 * abre su hoja. Una carpeta se recorre como antes (sección «Archivos»); Atrás vuelve al inicio.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SketchListScreen(vm: MainVm) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Sketch>?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    // Lo que lleva más de TRASH_DAYS días en la papelera se borra del todo al abrir la lista.
    LaunchedEffect(tick) { list = withContext(Dispatchers.IO) { runCatching { SketchStore.purgeOld(ctx) }; SketchStore.list(ctx) } }
    val groups = vm.groups.collectAsStateCompat()
    // section: 0 = el inicio; 1 = Archivos (una carpeta); 2 = Bloques; 3 = Ajustes del editor (desde el ⋮).
    var section by rememberSaveable { mutableIntStateOf(0) }
    var browse by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var pinnedOnly by rememberSaveable { mutableStateOf(false) }
    val appPrefs = remember { ctx.getSharedPreferences("app", 0) }
    var groupId by rememberSaveable { mutableLongStateOf(appPrefs.getLong("planosProyecto", 0L)) }
    val group = groups.firstOrNull { it.id == groupId && it.deletedAt == 0L }
    // «Agregar › Medida del plano» (0.23): se escoge el plano para medir; el aviso dice a qué informe va y «Cancelar» vuelve a él.
    var measuringFor by remember { mutableLongStateOf(vm.measureFor) }
    val reports = vm.reports.collectAsStateCompat()
    val measuring = reports.firstOrNull { it.id == measuringFor && it.deletedAt == 0L && !it.closed }
    LaunchedEffect(measuring?.groupId) { measuring?.groupId?.takeIf { it != 0L }?.let { groupId = it } }
    var renaming by remember { mutableStateOf<Sketch?>(null) }
    var again by remember { mutableStateOf<Pair<Uri, Sketch>?>(null) }
    // Recorrido del modo Esquema: solo si se prendió en Configuración › Tutorial (no si se llegó a abrir un plano).
    val arriving = remember { vm.incomingPlan != null }
    LaunchedEffect(Unit) {
        val p = ctx.getSharedPreferences("app", 0)
        if (!arriving && Tips.on(ctx, Tips.K.SKETCH_TOUR) && !p.getBoolean("tourEsquema", false)) {
            p.edit().putBoolean("tourEsquema", true).apply()
            kotlinx.coroutines.delay(500)
            Coach.start(sketchTour(), vm, ctx)
        }
    }
    // «Abrir archivo», una carpeta, «Abrir con…», «Compartir» o «Nuevo plano › Encima de un plano recibido»: si es un DXF, un DWG o un
    // LandXML que se lee, un plano nuevo con el plano de fondo (lo abre el editor), en el proyecto escogido; si no (un DWG 2007 o un DXF binario,
    // por ejemplo), se dice por qué sin crear nada.
    var planError by remember { mutableStateOf<String?>(null) }
    val incoming = vm.incomingPlan
    LaunchedEffect(incoming) {
        val uri = incoming ?: return@LaunchedEffect
        // incomingPlan se limpia al final, sin nada que esperar después: limpiarlo antes cambia la clave de este efecto y
        // Compose lo cancela a mitad de la lectura (no se abría nada ni se avisaba; visto en el emulador).
        val gid = vm.incomingGroup; val title = vm.incomingTitle
        vm.incomingGroup = null; vm.incomingTitle = null
        val why = withContext(Dispatchers.IO) { PlanIntake.check(ctx, uri) }
        if (why != null) { vm.incomingPlan = null; planError = why; return@LaunchedEffect }
        val g = gid?.let { id -> groups.firstOrNull { it.id == id && it.deletedAt == 0L } }
        val s = withContext(Dispatchers.IO) { createOnReceived(ctx, uri, title, g) }
        vm.pendingPlan = uri
        vm.incomingPlan = null
        // Si Planos se abrió solo para recibirlo (desde el proyecto o desde otra app), el plano la reemplaza: Atrás vuelve a donde
        // se estaba, no a Planos (revisión final 0.23).
        if (arriving) vm.replace(Screen.SketchEdit(s.id)) else vm.go(Screen.SketchEdit(s.id))
    }
    val pickPlan = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { vm.incomingGroup = group?.id; vm.incomingPlan = uri }
    }
    fun openFile() = runCatching { pickPlan.launch(arrayOf("*/*")) }.onFailure { vm.message = "No hay una app para escoger archivos" }
    val addFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            SketchPrefs.setFolders(ctx, SketchPrefs.folders(ctx) + uri.toString())
            tick++
        }
    }
    planError?.let { msg ->
        AlertDialog(onDismissRequest = { planError = null }, title = { Text("No se pudo abrir el plano") }, text = { Text(msg) },
            confirmButton = { TextButton(onClick = { planError = null }) { Text("Entendido") } })
    }
    val title = when (section) { 1 -> "Archivos"; 2 -> "Bloques"; 3 -> "Ajustes del editor"; else -> "Planos" }
    var menu by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle(title) },
            navigationIcon = {
                if (section != 0) IconButton(onClick = { section = 0 }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
            },
            actions = { if (section == 0) {
                IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                    Icon(if (searching) Icons.Default.Close else Icons.Default.Search, if (searching) "Cerrar la búsqueda" else "Buscar planos")
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menú") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Bloques") }, onClick = { menu = false; section = 2 })
                        DropdownMenuItem(text = { Text("Ajustes del editor") }, onClick = { menu = false; section = 3 })
                        DropdownMenuItem(text = { Text("Carpetas y archivos") }, onClick = { menu = false; browse = null; section = 1 })
                        DropdownMenuItem(text = { Text("Papelera") }, onClick = { menu = false; vm.go(Screen.Trash) })
                    }
                }
            } })
    }, floatingActionButton = {
        if (section == 0) ExtendedFloatingActionButton(onClick = { adding = true }, modifier = Modifier.padding(bottom = co.buildlog.app.ui.LocalBarOverlap.current).coach("sk_new"), containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary, icon = { Icon(Icons.Default.Add, "Nuevo plano") },
            text = { Text("Nuevo plano", fontWeight = FontWeight.Bold) })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (section == 0 && measuring != null) Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Toca el plano donde vas a medir. La medida va a «${measuring.title}».", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    TextButton(onClick = { vm.measureFor = 0L; measuringFor = 0L; vm.back() }, Modifier.heightIn(min = 48.dp)) { Text("Cancelar") }
                }
            }
            if (section == 0 && searching) SearchField(query) { query = it }
            Box(Modifier.fillMaxSize()) {
                when (section) {
                    0 -> PlanHome(vm, list, group?.id ?: 0L, onGroup = { groupId = it; appPrefs.edit().putLong("planosProyecto", it).apply() },
                        pinnedOnly = pinnedOnly, onPinned = { pinnedOnly = it }, query = query, onOpenFile = { openFile() },
                        onAddFolder = { runCatching { addFolder.launch(null) }.onFailure { vm.message = "No hay una app para escoger carpetas" } },
                        onBrowse = { browse = it; section = 1 }, onArrived = { uri, was -> if (was != null) again = uri to was else { vm.incomingGroup = group?.id; vm.incomingPlan = uri } },
                        onRename = { renaming = it }, onChanged = { tick++ }, onBlocks = { section = 2 })
                    1 -> FilesSection(vm, list, browse, onOpenFile = { openFile() }, onRename = { renaming = it }, onChanged = { tick++ })
                    2 -> BlocksSection(onMsg = { vm.message = it })
                    else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) { SketchSettingsList() }
                }
            }
        }
    }
    if (section != 0) BackHandler { section = 0 }
    else if (searching) BackHandler { searching = false; query = "" }
    if (adding) NewPlanSheet(vm, group) { adding = false }
    again?.let { (uri, s) -> AgainDialog(s, onKeep = { again = null; vm.go(Screen.SketchEdit(s.id)) },
        onAgain = { again = null; vm.incomingGroup = group?.id; vm.incomingPlan = uri }, onCancel = { again = null }) }
    renaming?.let { s ->
        PromptDialog("Renombrar plano", "Nombre", s.title, max = Limits.SKETCH_TITLE, onOk = { t ->
            renaming = null
            scope.launch { withContext(Dispatchers.IO) { SketchStore.rename(ctx, s.id, t) }; tick++ }
        }, onCancel = { renaming = null })
    }
}

/** «Ya está abierto»: el archivo ya se abrió en [s]; seguir en ese plano o abrirlo otra vez como plano nuevo. */
@Composable
private fun AgainDialog(s: Sketch, onKeep: () -> Unit, onAgain: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(onDismissRequest = onCancel, title = { Text("Ya está abierto") },
        text = { Text("Este archivo ya se abrió en «${s.title}». ¿Seguir en ese plano o abrirlo otra vez como plano nuevo?") },
        confirmButton = { TextButton(onClick = onKeep) { Text("Seguir en el que está") } },
        dismissButton = { TextButton(onClick = onAgain) { Text("Abrir otra vez") } })
}

// ---------- Archivos ----------

/** Un archivo o carpeta de una carpeta del teléfono a la que Android dio permiso. */
/** [land]: un .xml o .zip que por dentro es (o no) un LandXML; nulo si no se miró (no es .xml ni .zip, o ya se miraron muchos). */
private data class DocItem(val name: String, val id: String, val dir: Boolean, val size: Long, val land: Boolean? = null)

private fun children(c: Context, tree: Uri, docId: String): List<DocItem> = runCatching {
    val u = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
    val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE)
    val out = mutableListOf<DocItem>()
    c.contentResolver.query(u, cols, null, null, null)?.use { cur ->
        while (cur.moveToNext() && out.size < 5000) {
            val name = cur.getString(1) ?: continue
            out += DocItem(name, cur.getString(0) ?: continue, cur.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR, if (cur.isNull(3)) 0L else cur.getLong(3))
        }
    }
    // Los .xml y .zip se miran por dentro (4 KB cada uno, a lo sumo PlanCards.MAX_LOOKS): solo los LandXML se ven como planos.
    var looks = 0
    for (i in out.indices) {
        val d = out[i]
        if (d.dir || !PlanCards.needsLook(d.name) || looks++ >= PlanCards.MAX_LOOKS) continue
        out[i] = d.copy(land = PlanIntake.isLandXml(c, DocumentsContract.buildDocumentUriUsingTree(tree, d.id)))
    }
    out.sortedWith(compareBy<DocItem>({ !it.dir }, { it.name.lowercase() }))
}.getOrDefault(emptyList())

internal fun treeName(c: Context, tree: Uri): String = runCatching {
    val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    c.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull() ?: tree.lastPathSegment?.substringAfterLast(':')?.ifBlank { null } ?: "Carpeta"

/** Se abre como plano: DWG, DXF o LandXML (un .xml o .zip que por dentro no es LandXML se ve apagado, como lo demás). */
private fun isPlan(d: DocItem) = !d.dir && PlanCards.isPlan(d.name) && d.land != false

/**
 * «Archivos» (0.19.0, une lo que antes eran Archivos y Recibidos): arriba abrir un archivo o agregar una carpeta; luego los planos ya
 * abiertos en la app (con un DWG, DXF o LandXML de fondo) y las carpetas del teléfono que se agregaron (Android pide el permiso una vez por
 * carpeta y se recuerda), con sus subcarpetas y sus DWG, DXF o LandXML. Un archivo que ya se abrió se marca, y al tocarlo se puede seguir en
 * el que ya está en vez de repetirlo.
 */
@Composable
private fun FilesSection(vm: MainVm, list: List<Sketch>?, start: String?, onOpenFile: () -> Unit, onRename: (Sketch) -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val folders = SketchPrefs.folders(ctx)
    // Dónde se está: la carpeta (permiso) y las subcarpetas (nombre, id).
    var tree by rememberSaveable { mutableStateOf(start) }
    var path by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var items by remember { mutableStateOf<List<DocItem>?>(null) }
    var allOpened by rememberSaveable { mutableStateOf(false) }
    var again by remember { mutableStateOf<Pair<Uri, Sketch>?>(null) }
    val opened = remember(list) { list.orEmpty().filter { it.base != null } }
    val byName = remember(opened) { opened.groupBy { it.base!!.name.lowercase() }.mapValues { (_, v) -> v.maxBy { it.updated } } }
    val addFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            SketchPrefs.setFolders(ctx, folders + uri.toString())
        }
    }
    val t = tree?.let(Uri::parse)
    LaunchedEffect(tree, path) {
        items = null
        if (t != null) items = withContext(Dispatchers.IO) { children(ctx, t, path.lastOrNull()?.second ?: DocumentsContract.getTreeDocumentId(t)) }
    }
    if (t != null) BackHandler { if (path.isNotEmpty()) path = path.dropLast(1) else tree = null }
    @Composable fun Head(text: String) = Text(text, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Column(Modifier.fillMaxSize()) {
        if (t == null) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onOpenFile, Modifier.weight(1f)) { Text("Abrir un archivo…") }
                    OutlinedButton(onClick = { runCatching { addFolder.launch(null) }.onFailure { vm.message = "No hay una app para escoger carpetas" } }, Modifier.weight(1f)) {
                        Text("Agregar carpeta")
                    }
                }
            }
            item { Head("Planos abiertos en la app (${opened.size})") }
            if (list == null) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
            else if (opened.isEmpty()) item {
                Text("Aquí quedan los DWG, DXF o LandXML que abras (desde aquí, «Abrir plano» o «Abrir con…» desde otra app).", Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val few = if (allOpened) opened else opened.take(4)
                items(few, key = { "s" + it.id }) { s -> SketchRow(vm, s, onRename = { onRename(s) }, onChanged = onChanged) }
                if (opened.size > 4) item {
                    TextButton(onClick = { allOpened = !allOpened }, Modifier.padding(horizontal = 8.dp)) {
                        Text(if (allOpened) "Ver menos" else "Ver todos (${opened.size})")
                    }
                }
            }
            item { Head("Carpetas del teléfono (${folders.size})") }
            if (folders.isEmpty()) item {
                Text("Agrega la carpeta donde guardas los planos (por ejemplo Descargas o la de WhatsApp): aquí verás sus DWG, DXF y LandXML " +
                    "sin buscarlos cada vez. BuildLog solo puede leerla.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(folders, key = { "f$it" }) { f ->
                val u = Uri.parse(f)
                val name = remember(f) { treeName(ctx, u) }
                ListItem(leadingContent = { SketchGlyph("folder", Modifier.size(28.dp), MaterialTheme.colorScheme.primary) },
                    headlineContent = { Text(name) },
                    trailingContent = {
                        IconButton(onClick = {
                            runCatching { ctx.contentResolver.releasePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                            SketchPrefs.setFolders(ctx, folders - f)
                        }) { Icon(Icons.Default.Close, "Quitar la carpeta") }
                    },
                    modifier = Modifier.clickable { tree = f; path = emptyList() })
                HorizontalDivider()
            }
        } else {
            val here = (listOf(treeName(ctx, t)) + path.map { it.first }).joinToString(" › ")
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (path.isNotEmpty()) path = path.dropLast(1) else tree = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Subir") }
                Text(here, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val l = items
            if (l == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (l.isEmpty()) Text("Carpeta vacía (o Android ya no da permiso: quítala y agrégala otra vez).", Modifier.padding(16.dp))
            else LazyColumn(Modifier.fillMaxSize()) {
                items(l, key = { it.id }) { d ->
                    val plan = isPlan(d)
                    val was = if (plan) byName[d.name.lowercase()] else null
                    ListItem(leadingContent = { SketchGlyph(if (d.dir) "folder" else if (plan) "plan" else "file", Modifier.size(26.dp),
                        if (d.dir || plan) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline) },
                        headlineContent = { Text(d.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (d.dir || plan) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline) },
                        supportingContent = if (d.dir) null else ({
                            Text(sizeText(d.size) + if (was != null) " · ya abierto en «${was.title}»" else "",
                                color = if (was != null) MaterialTheme.colorScheme.primary else Color.Unspecified)
                        }),
                        trailingContent = if (was != null) ({ SketchGlyph("check", Modifier.size(20.dp), MaterialTheme.colorScheme.primary) }) else null,
                        modifier = Modifier.clickable(enabled = d.dir || plan) {
                            val uri = DocumentsContract.buildDocumentUriUsingTree(t, d.id)
                            when {
                                d.dir -> path = path + (d.name to d.id)
                                was != null -> again = uri to was
                                else -> vm.incomingPlan = uri
                            }
                        })
                }
            }
        }
    }
    again?.let { (uri, s) -> AgainDialog(s, onKeep = { again = null; vm.go(Screen.SketchEdit(s.id)) },
        onAgain = { again = null; vm.incomingPlan = uri }, onCancel = { again = null }) }
}

private fun sizeText(b: Long): String = PlanCards.sizeText(b)

// ---------- Bloques ----------

/**
 * La biblioteca: los elementos predibujados (salen como bloques de AutoCAD con atributos), con su dibujo, sus atributos y sus medidas
 * de fábrica, que se pueden cambiar (las usa el editor para los nuevos).
 */
@Composable
internal fun BlocksSection(onInsert: ((BlockLib.Item) -> Unit)? = null, onMsg: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf<Kind?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        // 0.19.0: los bloques propios (creados en la app o traídos de un DXF o DWG).
        item { MyBlocks(onInsert, onMsg) }
        item {
            Text("Bloques de la app", Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), style = MaterialTheme.typography.titleMedium)
            Text("En el DXF cada uno sale como bloque de AutoCAD con atributos (doble clic en AutoCAD para cambiarlos). Toca uno para " +
                "cambiar sus medidas de fábrica.", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
        items(Blocks.KINDS, key = { it.key }) { k ->
            val e = remember(k, tick) { sample(ctx, k) }
            ListItem(leadingContent = { BlockPreview(e, Modifier.size(56.dp)) },
                headlineContent = { Text(Blocks.title(k)) },
                supportingContent = {
                    Column {
                        Text(Blocks.summary(e), style = MaterialTheme.typography.bodySmall)
                        Text("Atributos: " + Blocks.attrs(e, null).joinToString(", ") { it.first }, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                modifier = Modifier.clickable(enabled = k != Kind.POINT) { editing = k })
            HorizontalDivider()
        }
    }
    editing?.let { k ->
        val e = sample(ctx, k)
        ElDialog(e, "Medidas de fábrica: ${Blocks.title(k)}", "Guardar", onOk = { n ->
            SketchPrefs.setBlockDefault(ctx, n, k); editing = null; tick++
        }, onCancel = { editing = null })
    }
}

/** Un elemento de muestra de [k] con las medidas de fábrica (las guardadas o las de la app), para verlo en la biblioteca. */
private fun sample(c: Context, k: Kind): El {
    val base = El(1, k, emptyList(), name = if (k == Kind.POINT) "P1" else "${k.prefix} 1", h = 0.5)
    val d = SketchPrefs.blockDefault(c, k)?.copy(id = 1, name = base.name, h = base.h) ?: Blocks.factory(k, base)
    val pts = when {
        k.multi -> listOf(P(0.0, 0.0), P(12.0, 3.0), P(24.0, 2.0))
        k.two -> listOf(P(0.0, 0.0), P(5.0, 0.0))
        else -> listOf(P(0.0, 0.0))
    }
    return d.copy(pts = pts)
}

/** El dibujo del bloque, como sale en el plano. */
@Composable
fun BlockPreview(e: El, modifier: Modifier) {
    val prims = remember(e) { Shapes.of(e).filter { it !is PText } }
    Canvas(modifier) {
        val b = Shapes.box(prims) ?: return@Canvas
        val k = minOf(size.width / maxOf(b.w, 1e-3).toFloat(), size.height / maxOf(b.h, 1e-3).toFloat()) * 0.85
        val v = View2D(b.center.x, b.center.y, k, 0.0, 0.0, -k, size.width / 2.0, size.height / 2.0)
        SketchDraw.draw(drawContext.canvas.nativeCanvas, prims, v, density)
    }
}

