package co.buildlog.app.photos

import co.buildlog.app.*
import co.buildlog.app.ui.*
import android.app.Activity
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * «Fotos»: todo lo de DCIM/BuildLog por proyecto (subcarpeta), con lo que está en algún informe. Tocar una la abre en grande;
 * dejar el dedo la elige, y con varias elegidas: mover a otro proyecto, agregar a un informe, editar los datos, compartir o borrar.
 * Una subcarpeta nueva (puesta con otra app) se vuelve proyecto de la app.
 * Con un informe elegido («Informe: …»; abierta desde un informe, [reportId] es ese): cada foto dice si está en él y tocarla la
 * agrega o la quita ([ReportShots]); dejar el dedo la abre en grande.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PhotosScreen(vm: MainVm, reportId: Long = 0L) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    if (!DcimStore.available) {
        Scaffold(topBar = { TopAppBar(title = { BarTitle("Fotos") }, navigationIcon = { BackButton(vm) }) }) { pad ->
            Text("«Fotos» muestra DCIM/BuildLog y necesita Android 10 o más. En este teléfono las fotos van solo a los informes.", Modifier.padding(pad).padding(16.dp))
        }
        return
    }
    val groups = vm.groups.collectAsStateCompat()
    val reports = vm.reports.collectAsStateCompat()
    val items = co.buildlog.app.ui.rememberDb { photoItems() } ?: emptyList() // solo las fotos de los informes (etapa 3)
    var photos by remember { mutableStateOf<List<DcimNames.Photo>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    // Se vuelve a leer al volver a la pantalla (pudo cambiar algo con otra app), al terminar de guardar las fotos de la cámara y tras cada acción.
    var trigger by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { trigger++; onPauseOrDispose { } }
    val saving by ShotQueue.pending.collectAsState()
    var wasSaving by remember { mutableStateOf(false) }
    LaunchedEffect(saving) { if (saving > 0) wasSaving = true else if (wasSaving) { wasSaving = false; trigger++ } }
    LaunchedEffect(Unit) {
        snapshotFlow { trigger }.collectLatest {
            val l = PhotoLibrary.load(ctx)
            failed = l == null
            if (l == null) return@collectLatest
            photos = l
            val new = PhotoLibrary.detect(ctx, l)
            if (new.isNotEmpty()) vm.message = new.joinToString("\n") { "Se agregó el proyecto «$it» desde DCIM/BuildLog" }
        }
    }

    val all = photos ?: emptyList()
    // La carpeta con el nombre de antes de renombrar un proyecto no sale como otro proyecto: sus fotos van en la pestaña del de hoy.
    val moved = remember(all, groups) { DcimNames.movedTabs(all, groups) }
    fun tabOf(folder: String) = DcimNames.key(folder).let { moved[it] ?: it }
    val folders = remember(all, moved) { all.map { it.folder }.distinct().filter { DcimNames.key(it) !in moved } }
    val projects = remember(groups, folders) { DcimNames.projects(groups.map { it.name }, folders) }
    fun labelOf(folder: String) = projects.firstOrNull { DcimNames.key(it.folder) == tabOf(folder) }?.label ?: folder
    val counts = remember(all, moved) { all.groupingBy { tabOf(it.folder) }.eachCount() }
    var tab by rememberSaveable { mutableStateOf("") }
    // Abierta desde un informe: la pestaña de su proyecto, una vez (si tiene fotos; si no, «Todas»).
    var tabFromReport by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(reportId, reports, groups, photos) {
        if (reportId == 0L || tabFromReport || photos == null) return@LaunchedEffect
        val gid = reports.firstOrNull { it.id == reportId }?.groupId ?: return@LaunchedEffect
        val k = groups.firstOrNull { it.id == gid }?.let { DcimNames.key(it.name) } ?: return@LaunchedEffect
        if ((counts[k] ?: 0) > 0) tab = k
        tabFromReport = true
    }
    val shown = remember(all, tab, moved) { if (tab.isEmpty()) all else all.filter { tabOf(it.folder) == tab } }
    // Informe de cada elemento (para «En: informe»).
    val reportOfItem = remember(items, reports) { val r = reports.associateBy { it.id }; items.associate { it.id to r[it.reportId] } }
    // Si su último informe ya no la tiene (se quitó de él), otro en que esté (v13: el elemento sabe de qué foto salió).
    val reportOfShot = remember(items, reportOfItem) { items.filter { it.shotId != 0L }.associate { it.shotId to reportOfItem[it.id] } }
    fun reportOf(p: DcimNames.Photo): ReportE? = p.shot?.let { s -> s.itemId.takeIf { it != 0L }?.let { reportOfItem[it] } ?: reportOfShot[s.id] }

    val sel = remember { mutableStateListOf<String>() }
    val chosen = all.filter { it.uri in sel }
    var viewing by remember { mutableStateOf<DcimNames.Photo?>(null) }
    var moving by remember { mutableStateOf(false) }
    var attaching by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<List<ShotE>?>(null) }
    var editFor by remember { mutableStateOf<List<DcimNames.Photo>>(emptyList()) }
    /** «Nuevo proyecto» abierto: falso = solo crearlo; verdadero = desde «Mover a…», crearlo y mover ahí las elegidas. */
    var naming by remember { mutableStateOf<Boolean?>(null) }

    fun done(msg: String) { vm.message = msg; sel.clear(); trigger++ }
    fun count(n: Int) = PhotoActions.count(n)
    // Mover, borrar, compartir y agregar a un informe: lo mismo que usa la pestaña «Fotos y videos» del proyecto.
    val actions = rememberPhotoActions(vm) { done(it) }

    // ---------- informe elegido: tocar una foto la agrega o la quita de él (pedido del 2026-12-13) ----------
    var target by rememberSaveable { mutableLongStateOf(reportId) }
    val targetReport = reports.firstOrNull { it.id == target }
    // El texto donde van las fotos (0.23, desde «Editar texto»): solo mientras se esté en esta pantalla.
    // Guardado aunque Android cierre la app: si no, las fotos entraban sueltas al informe (revisión final 0.23).
    val parentId = rememberSaveable { vm.photosParent.also { vm.photosParent = 0L } }
    val parentText = co.buildlog.app.ui.rememberDb(parentId) { liveItem(parentId) }?.takeIf { it.type == "text" } // [items] solo trae fotos
    LaunchedEffect(parentId) { if (parentId != 0L) vm.message = "Toca las fotos para ponerlas en el texto (hasta $MAX_TEXT_PHOTOS)." }
    var choosing by remember { mutableStateOf(false) }
    // Las fotos de los informes del proyecto del elegido: si la foto está en él, y si otra es su «después».
    val near = remember(items, reports, targetReport) {
        targetReport?.let { r -> val ids = reports.filter { it.groupId == r.groupId }.map { it.id }.toSet(); items.filter { it.reportId in ids } } ?: emptyList()
    }
    val inTarget = remember(all, near, targetReport) {
        targetReport?.let { r -> ReportShots.inReport(all.mapNotNull { it.shot }, near.filter { it.reportId == r.id }) } ?: emptyMap()
    }
    fun isIn(p: DcimNames.Photo) = p.shot?.id?.let { it in inTarget } == true
    /** Fotos que se están agregando o quitando: un segundo toque mientras tanto no hace nada. */
    val working = remember { mutableStateListOf<String>() }
    val snack = remember { SnackbarHostState() }
    /** Foto por quitar que tiene algo hecho en el informe, con lo que se perdería: se pregunta antes. */
    var asking by remember { mutableStateOf<Pair<DcimNames.Photo, List<String>>?>(null) }
    val app = ctx.applicationContext
    // «Deshacer» un rato; al irse el aviso (o la pantalla) se borra la copia que guardaba el informe, si no volvió.
    fun offerUndo(u: ReportShots.Undo, r: ReportE) = scope.launch {
        snack.currentSnackbarData?.dismiss()
        var undone = false
        try {
            val res = snack.showSnackbar("Se quitó del informe «${r.title}». La foto sigue aquí.", "Deshacer", duration = SnackbarDuration.Long)
            if (res == SnackbarResult.ActionPerformed) {
                undone = true
                vm.viewModelScope.launch {
                    if (!PhotoLibrary.undo(app, u)) vm.message = "La foto ya estaba otra vez en el informe"
                    PhotoLibrary.forget(app, u)
                }
            }
        } finally { if (!undone) vm.viewModelScope.launch { PhotoLibrary.forget(app, u) } }
    }
    fun removeNow(p: DcimNames.Photo, r: ReportE) {
        val s = p.shot ?: return
        working += p.uri
        vm.viewModelScope.launch {
            val u = PhotoLibrary.unattach(app, r.id, s)
            working -= p.uri
            if (u != null) { if (scope.isActive) offerUndo(u, r) else PhotoLibrary.forget(app, u) }
        }
    }
    fun toggle(p: DcimNames.Photo) {
        val r = targetReport ?: return
        if (p.uri in working) return
        // Desde «Editar texto › Fotos › Del proyecto»: las fotos van a ese texto (hasta 4); una que está en otra parte del informe no se quita.
        if (parentId != 0L && parentText == null) return // se está leyendo: sin él, la foto quedaría suelta
        val into = parentText?.takeIf { it.reportId == r.id }
        when (val t = ReportShots.tap(p.name, p.shot, r, near)) {
            ReportShots.Tap.Video -> vm.message = "Los videos no van a los informes"
            ReportShots.Tap.Closed -> vm.message = "El informe «${r.title}» está cerrado: reábrelo para cambiar sus fotos"
            ReportShots.Tap.Add -> {
                if (into != null && TextPhotos.full(items, into.id, working.size)) { vm.message = "El texto ya tiene $MAX_TEXT_PHOTOS fotos"; return }
                working += p.uri
                vm.viewModelScope.launch {
                    val n = if (into == null) PhotoLibrary.attach(app, r.id, listOf(p), vm::importShot)
                        else PhotoLibrary.attach(app, r.id, listOf(p)) { rid, uri, shot, sid -> vm.importShot(rid, uri, shot, sid, parentId = into.id) }
                    working -= p.uri
                    if (n == 0) vm.message = "No se pudo agregar la foto al informe"
                    if (p.shot == null) trigger++ // la de otra app ya tiene fila: se vuelve a leer para ver que está
                }
            }
            is ReportShots.Tap.Remove -> when {
                into != null && t.item.parentId != into.id -> vm.message = "Esta foto ya está en el informe, en otra parte"
                t.losses.isEmpty() -> removeNow(p, r)
                else -> asking = p to t.losses
            }
        }
    }

    // Marca de la copia «-marca» con los datos de hoy: los de su informe (número, carpeta) si está en uno, o los del proyecto.
    fun marks(s: ShotE): Pair<List<String>, Stamp.Style> {
        val item = items.firstOrNull { it.id == s.itemId }
        val report = item?.let { i -> reports.firstOrNull { it.id == i.reportId } }
        val group = report?.let { r -> groups.firstOrNull { it.id == r.groupId }?.name }
            ?: labelOf(s.folder).takeIf { DcimNames.key(s.folder) != DcimNames.key(DcimNames.NO_PROJECT) } ?: ""
        val st = vm.settings
        return MarkedCopy.lines(ctx, st, s, group, report, item?.let { Stamp.number(items, it) } ?: 0) to Stamp.style(st, Stamp.logo(ctx, st))
    }

    var canAll by remember { mutableStateOf(PhotoLibrary.canReadAll(ctx) && PhotoLibrary.canReadGps(ctx)) }
    var hideAsk by rememberSaveable { mutableStateOf(false) }
    val askRead = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        canAll = PhotoLibrary.canReadAll(ctx) && PhotoLibrary.canReadGps(ctx); trigger++
    }

    Scaffold(
        topBar = {
            if (sel.isEmpty()) TopAppBar(title = { BarTitle("Fotos · DCIM/BuildLog") }, navigationIcon = { BackButton(vm) })
            else TopAppBar(title = { BarTitle("${sel.size} elegidas") },
                navigationIcon = { IconButton(onClick = { sel.clear() }) { Icon(Icons.Default.Close, "Quitar la selección") } },
                actions = { TextButton(onClick = { shown.forEach { if (it.uri !in sel) sel += it.uri } }) { Text("Todas") } })
        },
        snackbarHost = { SnackbarHost(snack) },
        floatingActionButton = {
            if (sel.isEmpty()) ExtendedFloatingActionButton(onClick = { naming = false }, icon = { Icon(Icons.Default.Add, "Nuevo proyecto") }, text = { Text("Nuevo proyecto") })
        },
        bottomBar = {
            if (sel.isNotEmpty()) Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp)) {
                    TextButton(onClick = { moving = true }) { Text("Mover a…") }
                    TextButton(onClick = { attaching = true }) { Text("Agregar a un informe") }
                    TextButton(onClick = { val ps = chosen; scope.launch { editing = ps.map { PhotoLibrary.peek(ctx, it) }; editFor = ps } }) { Text("Editar datos") }
                    TextButton(onClick = { actions.share(chosen) }) { Text("Compartir") }
                    TextButton(onClick = { actions.delete(chosen) }) { Text("Borrar") }
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (busy || actions.busy || photos == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!canAll && !hideAsk) Card(Modifier.fillMaxWidth().padding(8.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Aquí salen las fotos que guardó BuildLog. Para ver también las que pusiste en DCIM/BuildLog con otra app (un administrador " +
                        "de archivos, el computador) o las de antes de reinstalar, Android pide el permiso de fotos, y el de ubicación de las fotos para " +
                        "leer su GPS (para el mapa). Solo se leen las de DCIM/BuildLog; no se manda nada a ninguna parte.", style = MaterialTheme.typography.bodySmall)
                    Row {
                        Button(onClick = { askRead.launch(arrayOf(PhotoLibrary.readPermission, android.Manifest.permission.ACCESS_MEDIA_LOCATION)) }) { Text("Permitir") }
                        TextButton(onClick = { hideAsk = true }) { Text("Ahora no") }
                    }
                }
            }
            if (failed) Text("No se pudo leer DCIM/BuildLog. Vuelve a intentarlo en un momento.", Modifier.padding(16.dp))
            if (all.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(tab.isEmpty(), { tab = "" }, { Text("Todas (${all.size})") })
                projects.filter { (counts[DcimNames.key(it.folder)] ?: 0) > 0 }.forEach { p ->
                    val k = DcimNames.key(p.folder)
                    FilterChip(tab == k, { tab = if (tab == k) "" else k }, { Text("${p.label} (${counts[k]})", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
            if (all.isNotEmpty() && sel.isEmpty()) {
                val tabGroup = groups.firstOrNull { DcimNames.key(it.name) == tab }
                val choices = reports.filter { !it.closed && (tabGroup == null || it.groupId == tabGroup.id) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f, fill = false)) {
                        FilterChip(targetReport != null, { choosing = true },
                            { Text("Informe: " + (targetReport?.title ?: "ninguno"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = { Icon(Icons.Default.ArrowDropDown, "Elegir el informe") })
                        DropdownMenu(choosing, { choosing = false }) {
                            DropdownMenuItem(text = { Text("Ninguno: tocar una foto la abre") }, onClick = { choosing = false; target = 0L })
                            if (choices.isEmpty()) DropdownMenuItem(text = { Text(if (tabGroup != null) "Este proyecto no tiene informes abiertos" else "No hay informes abiertos") },
                                onClick = { choosing = false }, enabled = false)
                            choices.forEach { r ->
                                DropdownMenuItem(text = {
                                    Column {
                                        Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (tabGroup == null) Text(groups.firstOrNull { it.id == r.groupId }?.name ?: "", style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }, onClick = { choosing = false; target = r.id },
                                    leadingIcon = if (r.id == target) ({ Icon(Icons.Default.Check, "Elegido") }) else null)
                            }
                        }
                    }
                    if (targetReport != null) Text(count(inTarget.size) + " en el informe", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
                if (targetReport != null) Text("Toca: poner o quitar. Deja el dedo: ver en grande.",
                    Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (photos != null && all.isEmpty()) Text("Aún no hay fotos en DCIM/BuildLog. Tómalas con el botón Foto de abajo o desde un informe.",
                Modifier.padding(16.dp))
            LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(4.dp, 4.dp, 4.dp, 88.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(shown, key = { it.uri }) { p ->
                    val on = p.uri in sel
                    val video = DcimNames.isVideo(p.name)
                    val picking = targetReport != null && sel.isEmpty()
                    val inR = picking && isIn(p)
                    Box(Modifier.aspectRatio(1f).combinedClickable(
                        onClick = { if (sel.isNotEmpty()) { if (on) sel.remove(p.uri) else sel += p.uri } else if (picking) toggle(p) else if (video) playVideo(ctx, p.uri) else viewing = p },
                        // Con un informe elegido, dejar el dedo la abre en grande (tocar ya agrega o quita).
                        onLongClick = { if (picking) { if (video) playVideo(ctx, p.uri) else viewing = p } else if (on) sel.remove(p.uri) else sel += p.uri })
                        .then(if (on || inR) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier)) {
                        DcimThumb(p.uri, Modifier.fillMaxSize())
                        if (DcimNames.isVideo(p.name)) Text("▶ Video", Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
                        if (p.twin != null) Text("M", Modifier.align(Alignment.TopStart).padding(3.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp), color = Color.White, style = MaterialTheme.typography.labelSmall)
                        if (on) Icon(Icons.Default.Check, "Elegida", Modifier.align(Alignment.TopEnd).padding(3.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape).padding(2.dp), tint = MaterialTheme.colorScheme.onPrimary)
                        // Con un informe elegido: el círculo marcado = está en él; vacío = no (los videos no van a los informes).
                        if (picking && !video) {
                            if (inR) Icon(Icons.Default.CheckCircle, "En el informe", Modifier.align(Alignment.TopEnd).padding(3.dp)
                                .background(Color.White, CircleShape), tint = MaterialTheme.colorScheme.primary)
                            else Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).background(Color.Black.copy(alpha = 0.35f), CircleShape)
                                .border(2.dp, Color.White, CircleShape).semantics { contentDescription = "No está en el informe" })
                            if (p.uri in working) CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 3.dp)
                        }
                        reportOf(p)?.let { r ->
                            Text("En: ${r.title}", Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.6f))
                                .padding(horizontal = 4.dp, vertical = 1.dp), color = Color.White, style = MaterialTheme.typography.labelSmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    asking?.let { (p, losses) ->
        val r = targetReport
        val lost = if (losses.size == 1) losses[0] else losses.dropLast(1).joinToString(", ") + " y " + losses.last()
        AlertDialog(onDismissRequest = { asking = null }, title = { Text("¿Quitar la foto del informe?") },
            text = { Text("Al quitarla de «${r?.title ?: ""}» se pierde $lost. La foto sigue en «Fotos»; si la vuelves a agregar, llega sin eso.") },
            confirmButton = { TextButton(onClick = { asking = null; if (r != null) removeNow(p, r) }) { Text("Quitar") } },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("Cancelar") } })
    }
    viewing?.let { p ->
        val details by produceState(emptyList<Pair<String, String>>(), p) {
            value = photoDetails(PhotoLibrary.peek(ctx, p), labelOf(p.folder), reportOf(p)?.title, vm.settings)
        }
        // Al cerrar se vuelve a leer: desde el visor la foto pudo ir a un informe («En: …» al día).
        LinkedPhotoViewer(vm, p, details, { viewing = null; trigger++ }, { val one = listOf(p); scope.launch { editing = one.map { PhotoLibrary.peek(ctx, it) }; editFor = one; viewing = null } })
    }
    fun moveTo(folder: String) = actions.moveTo(chosen, folder, labelOf(folder))
    if (moving) MoveDialog(projects, chosen.map { DcimNames.key(it.folder) }.toSet().takeIf { it.size == 1 } ?: emptySet(), onPick = { folder ->
        moving = false
        moveTo(folder)
    }, onCancel = { moving = false }, onNew = { moving = false; naming = true })
    // Proyecto nuevo (como «Nuevo proyecto» en Inicio): sale de una vez en «Mover a…» y en la cámara del modo Foto.
    naming?.let { move ->
        PromptDialog("Nuevo proyecto", "Nombre (por ejemplo, la obra)", max = Limits.FOLDER, onOk = { name ->
            naming = null
            val old = DcimNames.existing(name, projects)
            when {
                old != null && move -> moveTo(old.folder)
                old != null -> vm.message = "Ya existe el proyecto «${old.label}»"
                else -> scope.launch {
                    vm.addGroup(name).join()
                    if (move) moveTo(DcimNames.folder(name.trim()))
                    else vm.message = "Proyecto «${name.trim()}» creado: ya se puede elegir en la cámara y en «Mover a…»"
                }
            }
        }, onCancel = { naming = null })
    }
    if (attaching) ReportPickDialog(groups, reports, onPick = { r ->
        attaching = false
        val ps = chosen
        vm.viewModelScope.launch { actions.attach(r, ps) }
    }, onCancel = { attaching = false }, onNew = { g ->
        attaching = false
        val ps = chosen
        vm.viewModelScope.launch { actions.newReportWith(g.id, ps) }
    }, newLabel = if (chosen.size == 1) "Nuevo informe con esta foto" else "Nuevo informe con estas fotos")
    editing?.let { list ->
        EditDialog(list, vm.settings.stationLbl(), onOk = { t, st, n, a ->
            editing = null
            actions.withWrite(editFor) { ps ->
                scope.launch {
                    busy = true
                    val bad = ps.count { !PhotoLibrary.edit(ctx, it, t, st, n, a, ::marks) }
                    busy = false
                    done(if (bad == 0) "Datos guardados" else "Datos guardados; en ${count(bad)} no se pudo cambiar el archivo")
                }
            }
        }, onCancel = { editing = null })
    }
    actions.Dialogs()
}

@Composable
private fun BackButton(vm: MainVm) = IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
