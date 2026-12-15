package co.buildlog.app.camera

import co.buildlog.app.*
import co.buildlog.app.photos.*
import co.buildlog.app.video.RecInfo
import co.buildlog.app.video.RecSample
import co.buildlog.app.video.VideoSaver
import co.buildlog.app.ui.*
import android.graphics.Bitmap
import android.location.Location
import android.media.AudioManager
import android.media.MediaActionSound
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Botones de volumen como disparador: los recibe MainActivity mientras la cámara de BuildLog está abierta. */
object CamKeys {
    var shutter: (() -> Unit)? = null
}

/**
 * Cámara de BuildLog (desde la 2.10, la de SelloCam con los datos de BuildLog): a toda la pantalla, de pie o acostada, con los
 * lentes del teléfono (0.6 · 1x · 2x), UHD, formatos (4:3, 16:9, 1:1, pantalla completa), linterna, temporizador, cuadrícula
 * y la marca en vivo, que se mueve con el dedo. La pantalla (desde la 0.17.0) es la de SelloCam (`camera/CameraScreen.kt` de
 * SelloCam, copiada abajo, y `SelloCamUi.kt`): barra de íconos arriba, chips sobre la imagen, miniatura, disparador y cambiar de
 * cámara abajo, su forma acostada y la franja negra de los botones del teléfono. Adaptado: el estado, la lógica, el guardado y la
 * marca son los de BuildLog; debajo de la barra, el proyecto y el informe (se eligen una vez y se cambian tocándolos) y «Listo»;
 * en los chips, los datos de la foto; el botón de los modos encima del de cambiar de cámara. Sigue con lo de BuildLog: los datos de la foto (descripción, abscisa, nota) que pasan de una foto a la
 * siguiente, GPS, dirección, brújula, enfoque y luz fijos, balance de blancos, el «antes» transparente para las fotos de
 * seguimiento y varias fotos seguidas. Cada foto se guarda limpia (la marca se dibuja al mostrarla). Con [reportId] 0 es el modo
 * Foto: las fotos van a DCIM/BuildLog/<proyecto> y, si se elige arriba un informe, también a él.
 */
@Composable
fun CameraScreen(vm: MainVm, reportId: Long, before: Long, parent: Long) {
    // Siempre oscura, como cualquier cámara (también con la app en tema claro), con los colores de SelloCam (ámbar).
    MaterialTheme(colorScheme = SelloCamColors) {
        Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            // Lo que la cámara toma del informe al abrirse (etapa 3: ya no están todos los elementos en memoria): la foto «antes»
            // de un seguimiento y cuántas fotos tiene ya el texto. Mientras se leen, la pantalla queda negra.
            // Todos los de su informe: la guía es la foto de «antes» o, si el «antes» es un texto, su primera foto ([BeforeGuide]).
            val befores = if (before == 0L) emptyList() else co.buildlog.app.ui.rememberDb(before) { itemsBeside(before) }
            val kids = if (parent == 0L) 0 else co.buildlog.app.ui.rememberDb(parent) { itemsBeside(parent) }?.count { it.parentId == parent }
            if (befores != null && kids != null) CameraBody(vm, reportId, before, parent, befores.firstOrNull { it.id == before }, BeforeGuide.photoFor(befores, before), kids)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CameraBody(vm: MainVm, reportId: Long, before: Long, parent: Long, beforeAtStart: ItemE?, guideAtStart: ItemE?, kidsAtOpen: Int) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val free = reportId == 0L
    // 0.21: se lee antes que nada, aunque la cámara no abra (el aviso es de una sola vez).
    val startVideo = rememberSaveable { CamStart.take() }
    val reports = vm.reports.collectAsStateCompat()
    val groups = vm.groups.collectAsStateCompat()
    val s = vm.settings
    val design = MarkDesign.of(s.markDesign)
    val phone = rememberPhotoTaker(vm, reportId, phoneOnly = true) { vm.back() }

    val opened = reports.firstOrNull { it.id == reportId }
    if (!free && (opened == null || opened.closed)) { CameraBlocked(vm, if (opened == null) "El informe ya no existe."
        else "El informe está cerrado: no se le pueden agregar fotos. Reábrelo desde su menú.", photoMode = false); return }
    // El modo Foto guarda en DCIM/BuildLog con MediaStore, sin permisos: eso existe desde Android 10.
    if (free && !DcimStore.available) { CameraBlocked(vm, "La cámara del botón Foto guarda las fotos en DCIM/BuildLog y necesita Android 10 o más. En este " +
        "teléfono toma las fotos desde un informe (la cámara de BuildLog funciona igual ahí).", photoMode = true); return }

    // ---------- proyecto e informe (la fila fija de arriba) ----------
    val shots = vm.shots.collectAsStateCompat()
    // La carpeta de DCIM con el nombre de antes de renombrar un proyecto no sale como otro proyecto (sus fotos ya están ligadas a él).
    val moved = remember(groups, shots) { DcimNames.renamed(shots, groups) }
    val shotFolders = shots.map { it.folder }.distinct().filter { DcimNames.key(it) !in moved }
    val projects = remember(groups, shotFolders) { DcimNames.projects(groups.map { it.name }, shotFolders) }
    var project by rememberSaveable { mutableStateOf(CamPrefs.project(ctx).ifEmpty { DcimNames.NO_PROJECT }) }
    // Si la elegida era esa carpeta vieja, las fotos nuevas van a la del nombre de hoy.
    LaunchedEffect(moved) {
        val g = moved[DcimNames.key(project)]?.let { gid -> groups.firstOrNull { it.id == gid } } ?: return@LaunchedEffect
        project = projects.firstOrNull { DcimNames.key(it.label) == DcimNames.key(g.name) }?.folder ?: DcimNames.folder(g.name)
        CamPrefs.setProject(ctx, project)
    }
    // El informe de las fotos: el de donde se abrió la cámara o, en el modo Foto, el elegido arriba (0 = ninguno).
    var picked by rememberSaveable { mutableLongStateOf(if (free) CamPrefs.report(ctx) else reportId) }
    val report = reports.firstOrNull { it.id == picked }?.takeIf { !it.closed }
    val rid = report?.id ?: 0L
    val reportGroup = report?.let { r -> groups.firstOrNull { it.id == r.groupId }?.name } ?: ""
    // En la marca, la carpeta: la del informe o, en el modo Foto sin informe, la del proyecto («Sin proyecto» no sale).
    val group = if (rid != 0L) reportGroup
        else if (DcimNames.key(project) == DcimNames.key(DcimNames.NO_PROJECT)) ""
        else projects.firstOrNull { DcimNames.key(it.folder) == DcimNames.key(project) }?.label ?: project
    /** Carpeta de DCIM/BuildLog de esta foto; nula si no va ahí (informe con la opción apagada o Android 9 o menos). */
    fun folderNow(): String? = when {
        free && rid == 0L -> project
        !DcimStore.available || (!free && !CamPrefs.dcim(ctx)) -> null
        group.isEmpty() -> DcimNames.NO_PROJECT
        else -> projects.firstOrNull { DcimNames.key(it.label) == DcimNames.key(group) }?.folder ?: DcimNames.folder(group)
    }
    /** Proyecto del consecutivo: el de la carpeta, o el del informe aunque no vaya a DCIM/BuildLog. */
    fun seqFolder() = folderNow() ?: group.ifEmpty { DcimNames.NO_PROJECT }
    var choosing by remember { mutableStateOf(false) }
    // Los ejes del proyecto del informe (o, sin informe, del proyecto elegido): para «Calcular con el GPS» de Datos de la foto.
    val axesGroup = report?.groupId ?: groups.firstOrNull { DcimNames.key(it.name) == DcimNames.key(group) }?.id ?: 0L
    val axes by co.buildlog.app.sketch.rememberProjectAxes(axesGroup, groups)

    // ---------- datos de la foto ----------
    val beforeItem = remember { beforeAtStart }
    val sticky = before == 0L
    val start = remember { if (sticky) CamFields.of(reportId) else CamShot(beforeItem?.title ?: "", beforeItem?.station ?: "") }
    var title by rememberSaveable { mutableStateOf(start.title) }
    var station by rememberSaveable { mutableStateOf(start.station) }
    var note by rememberSaveable { mutableStateOf(start.note) }
    LaunchedEffect(title, station, note) { if (sticky) CamFields.put(reportId, CamShot(title, station, note)) }
    var panel by rememberSaveable { mutableStateOf(false) }
    // La franja de la marca (paleta). Las opciones de la cámara (engranaje) y el diseño entero de la marca son las páginas de
    // Configuración › Cámara y marca: las mismas desde aquí y desde Configuración; «Atrás» vuelve a la cámara.
    var strip by rememberSaveable { mutableStateOf(false) }

    // ---------- opciones y lentes ----------
    var opts by remember { mutableStateOf(CamPrefs.load(ctx)) }
    fun setOpts(o: CamOpts) { opts = o; CamPrefs.save(ctx, o) }
    var front by rememberSaveable { mutableStateOf(false) }
    var hasFront by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var ghostOn by rememberSaveable { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var lenses by remember { mutableStateOf<List<Lens>>(emptyList()) }
    var lensKey by rememberSaveable { mutableStateOf("") }
    val mainLens = lenses.firstOrNull { it.isMain }
    val lens = if (front) null else lenses.firstOrNull { "${it.cameraId}|${it.zoom}" == lensKey } ?: mainLens
    val uhdOk = lens != null && lens.hasUhd && lens.cameraId !in opts.uhdBlocked
    // Video (de SelloCam): solo en el modo Foto (los videos no van a los informes), siempre en 16:9.
    // 0.21: «Foto» de la barra, mantenida, abre directo en Video ([CamStart.video], de una sola vez).
    var videoMode by rememberSaveable { mutableStateOf(free && startVideo) }
    val video = free && videoMode
    val rec = remember { VideoRec(ctx) }
    val recording = rec.recording != null
    var vcap by remember { mutableStateOf<androidx.camera.video.VideoCapture<androidx.camera.video.Recorder>?>(null) }
    val uhdOn = !video && opts.uhd && uhdOk && opts.res == "MAX"
    // Forma de la pantalla (lado largo / corto): la mide la pantalla de abajo.
    var screenLS by remember { mutableFloatStateOf(2f) }
    // Vista previa en 16:9 para 16:9 y para pantalla completa en teléfonos largos; si no, 4:3 (la cuadrada sale de 4:3).
    val stream16 = video || opts.aspect == "16:9" || (opts.aspect == "FULL" && screenLS >= 1.76f)
    // La foto: con la forma de la vista previa; en UHD, con todo el sensor (4:3) y recortada después.
    val shot16 = stream16 && !uhdOn
    val cropLS = when (opts.aspect) { "FULL" -> screenLS.coerceIn(1.2f, 2.4f); "1:1" -> 1f; "16:9" -> if (uhdOn) 16f / 9f else 0f; else -> 0f }

    // ---------- CameraX ----------
    val preview = remember { PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FILL_CENTER } }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var cam by remember { mutableStateOf<Camera?>(null) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var camError by remember { mutableStateOf<String?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var zMin by remember { mutableFloatStateOf(1f) }
    var zMax by remember { mutableFloatStateOf(1f) }
    var lin by remember { mutableFloatStateOf(0f) }
    fun hasCam() = ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(hasCam()) }
    // Desde un informe los permisos se piden antes de abrir la cámara; en el modo Foto, aquí (la ubicación una sola vez).
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.keys.any { it.contains("LOCATION") }) vm.locationAsked = true
        granted = hasCam()
    }
    LaunchedEffect(Unit) {
        val need = mutableListOf<String>()
        if (!granted) need += android.Manifest.permission.CAMERA
        if (vm.gps && !Geo.hasPermission(ctx) && !vm.locationAsked)
            need += listOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)
        if (free && need.isNotEmpty()) perms.launch(need.toTypedArray())
    }
    // Los lentes del teléfono (de lo que declara cada cámara, sin atarse a una marca).
    LaunchedEffect(granted) {
        if (granted) lenses = runCatching { Lenses.backLenses(ProcessCameraProvider.awaitInstance(ctx).availableCameraInfos) }.getOrDefault(emptyList())
    }
    LaunchedEffect(front, lens?.cameraId, opts.aspect, opts.res, uhdOn, stream16, retry, granted, video, opts.videoQ) {
        failed = null
        if (!granted) { failed = "Falta el permiso de cámara."; return@LaunchedEffect }
        val l0 = lens
        try {
            val b = bindCamera(ctx, owner, preview, front, l0, mainLens, stream16, shot16, opts.res, uhdOn, if (video) opts.videoQ else null)
            provider = b.provider; hasFront = b.hasFront; cam = b.cam; capture = b.photo; vcap = b.video
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) {
            cam = null; capture = null; vcap = null
            when {
                // UHD o un lente que el teléfono no deja abrir así: UHD se apaga en ese lente, o se vuelve al principal.
                uhdOn -> { setOpts(opts.copy(uhdBlocked = opts.uhdBlocked + l0.cameraId)); Toast.makeText(ctx, "UHD no funcionó en este lente: queda apagado", Toast.LENGTH_LONG).show() }
                l0 != null && l0.cameraId != mainLens?.cameraId -> { lensKey = ""; Toast.makeText(ctx, "Ese lente no se pudo abrir; uso el principal", Toast.LENGTH_LONG).show() }
                else -> failed = e.message ?: e.toString()
            }
        }
    }
    DisposableEffect(Unit) { onDispose { rec.stop(); provider?.unbindAll() } }
    // Estado de la cámara (otra app la usa, se desactivó…) y zoom.
    DisposableEffect(cam) {
        val c = cam
        val so = Observer<CameraState> { st -> camError = st.error?.let { camErrorText(it.code) } }
        val zo = Observer<ZoomState> { z -> zoom = z.zoomRatio; zMin = z.minZoomRatio; zMax = z.maxZoomRatio; lin = z.linearZoom }
        c?.cameraInfo?.cameraState?.observe(owner, so)
        c?.cameraInfo?.zoomState?.observe(owner, zo)
        onDispose { c?.cameraInfo?.cameraState?.removeObserver(so); c?.cameraInfo?.zoomState?.removeObserver(zo) }
    }
    val hasFlash = cam?.cameraInfo?.hasFlashUnit() == true
    LaunchedEffect(cam, capture, opts.flash, hasFlash) {
        capture?.flashMode = when (opts.flash) { "AUTO" -> ImageCapture.FLASH_MODE_AUTO; "ON" -> ImageCapture.FLASH_MODE_ON; else -> ImageCapture.FLASH_MODE_OFF }
        if (hasFlash) cam?.cameraControl?.enableTorch(opts.flash == "TORCH")
    }
    // Balance de blancos (solo los que tenga la cámara) y luz fija.
    var wbModes by remember { mutableStateOf(listOf("AUTO")) }
    LaunchedEffect(cam) { locked = false; wbModes = cam?.let { CamWb.available(it) } ?: listOf("AUTO") }
    LaunchedEffect(cam, opts.wb, locked, wbModes) {
        val c = cam ?: return@LaunchedEffect
        if (locked) delay(700) // la luz se fija después de medirla en el punto tocado
        CamWb.apply(c, if (opts.wb in wbModes) opts.wb else "AUTO", locked)
    }
    // La foto sale derecha aunque la pantalla no gire: se sigue cómo se tiene el teléfono (también para las fotos UHD por Camera2).
    val deviceRot by rememberDeviceRotation { r -> capture?.targetRotation = r }
    KeepScreenOn()

    // ---------- GPS, hora, dirección, brújula y minimapa ----------
    var loc by remember { mutableStateOf<Location?>(null) }
    val useGps = vm.gps && Geo.hasPermission(ctx) && granted
    LaunchedEffect(useGps) { if (useGps) Geo.updates(ctx).collect { loc = Geo.better(loc, it) } }

    // Con segundos en la marca se redibuja cada segundo; si no, cada minuto.
    val now by rememberClock(design.seconds)
    // Dirección: se busca de nuevo al moverse más de 25 m o con una ubicación mucho más precisa; sin internet, se reintenta cada 15 s.
    // Nunca se espera por ella al tomar la foto: va la que ya se tenga, si es de ahí cerca.
    var addrOn by remember { mutableStateOf(CamPrefs.address(ctx)) }
    val addrParts = remember { CamPrefs.addressParts(ctx) }
    val address = rememberAddress(addrOn && useGps, addrParts) { loc }
    fun addrFor(l: Location?): String = address.value.takeIf { (at, _) -> at != null && l != null && at.distanceTo(l) < 100f }?.second ?: ""
    // Brújula: hacia dónde mira la cámara, al norte verdadero si ya hay ubicación.
    val compass = rememberCompass()
    // 0.19.0: qué botones se ven y en qué orden («Configuración › Cámara y marca › Pantalla de la cámara»).
    val layout = remember { CamLayout.load(ctx) }
    val onlyGear = layout.top.none { layout.shows(it) }
    fun headingNow(): Double? = compass.value?.let { Compass.trueNorth(if (front) it.front else it.back, loc) }
    val calibrate by remember { derivedStateOf { compass.value?.calibrate == true } }
    // El rumbo va en la marca si se pidió en una línea o para la rosa de los vientos (etapa 7).
    val headMark by remember { derivedStateOf { if (vm.settings.stamp && (vm.settings.markHeading || MarkDesign.of(vm.settings.markDesign).rose)) headingNow()?.let { Math.round(it).toDouble() } else null } }
    // Minimapa: una imagen quieta del mapa (MapLibre); se pide otra al moverse más de 30 m. Sin internet no hay, y se reintenta.
    val miniMap by rememberMiniMap(design.map && s.stamp && useGps) { loc }

    // ---------- marca en vivo ----------
    val about = remember(report, s) { Stamp.about(ctx, s, report) }
    val logo = remember(s.markLogo) { runCatching { Stamp.logo(ctx, s) }.getOrNull() }
    fun draft(l: Location?, head: Double?, a: String, seq: Int) = ItemE(reportId = rid, position = 0, type = "photo", title = title, note = note,
        station = station.trim(), lat = l?.latitude, lon = l?.longitude, alt = l?.let { Geo.altitude(it) }, heading = head, address = a,
        seq = seq, acc = l?.takeIf { it.hasAccuracy() }?.accuracy?.toDouble())
    val style = Stamp.style(s, logo)

    // ---------- tomar fotos ----------
    val exec = rememberExecutor()
    val sound = rememberShutterSound()
    val main = remember { ContextCompat.getMainExecutor(ctx) }
    var pending by remember { mutableIntStateOf(0) }
    // Para que el botón de modos espere a estas fotos antes de cerrar la cámara.
    LaunchedEffect(pending) { cameraTaking.value = pending }
    DisposableEffect(Unit) { onDispose { cameraTaking.value = 0 } }
    var taken by rememberSaveable { mutableIntStateOf(0) }
    // Miniatura de la última foto y lo que falta por guardar: los da la cola de guardado (sigue aunque se salga de la cámara). Al abrir
    // (aún sin fotos aquí), como en SelloCam, la última foto o video del proyecto en el modo Foto; desde un informe, vacía.
    val lastShot = remember(shots, project, rid) { if (!free) null else folderNow()?.let { f -> shots.filter { DcimNames.key(it.folder) == DcimNames.key(f) }.maxByOrNull { it.takenAt } } }
    LaunchedEffect(lastShot?.uri) { if (taken == 0) ShotQueue.thumb.value = lastShot?.let { withContext(Dispatchers.IO) { Img.thumb(ctx, it.uri) } } }
    val lastThumb by ShotQueue.thumb.collectAsState()
    val videoBusy by VideoSaver.busy.collectAsState()
    val saving by ShotQueue.pending.collectAsState()
    var free0 by remember { mutableLongStateOf(Long.MAX_VALUE) }
    LaunchedEffect(taken) { free0 = withContext(Dispatchers.IO) { DcimStore.freeBytes() } }
    var blink by remember { mutableStateOf(false) }
    var count by remember { mutableIntStateOf(0) }
    var timerJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var leaving by remember { mutableStateOf(false) }
    var directBusy by remember { mutableStateOf(false) }
    // Número de la foto en la marca: las que tenía el informe más las de ahora (en el PDF sale el número real).
    val ridItems = co.buildlog.app.ui.rememberDb(rid) { reportItems(rid) } // las del informe elegido (puede cambiar en el modo Foto)
    val photosAtStart = remember(rid, ridItems != null) { ridItems?.count { it.type == "photo" } ?: 0 }
    var takenHere by remember(rid) { mutableIntStateOf(0) }
    val number = if (rid == 0L) 0 else photosAtStart + takenHere + pending + 1
    val seqNext = remember(taken, pending, project, rid, choosing) { CamSeq.peek(ctx, seqFolder()) }
    val lines = if (s.stamp) Stamp.lines(now, draft(loc, headMark, addrFor(loc), seqNext), group, s, about, number).also { (it as? MarkLines)?.map = miniMap } else emptyList()
    // Para la vista previa de «Cámara y marca»: lo que la marca lleva ahora, con los datos reales (pedido 3 del dueño).
    SideEffect { MarkLive.now = MarkLive.Now(draft(loc, headMark, addrFor(loc), seqNext), group, report, number, miniMap) }
    // Fotos de un texto: máximo MAX_TEXT_PHOTOS; foto de seguimiento: una sola y se vuelve.
    val kidsAtStart = rememberSaveable { kidsAtOpen }
    val room = when { parent != 0L -> MAX_TEXT_PHOTOS - kidsAtStart - taken - pending; before != 0L -> 1 - taken - pending; else -> Int.MAX_VALUE }
    // A dónde se va al salir (nulo = atrás). Toda salida espera las fotos en camino: si la cámara se cierra antes, se pierden
    // (auditoría 2026-12-14, hallazgo 4: el engranaje, la miniatura y «Marca» iban directo).
    var next by remember { mutableStateOf<Screen?>(null) }
    fun leave() { rec.stop(); timerJob?.cancel(); count = 0; leaving = true }
    fun goWhenSaved(to: Screen) { strip = false; next = to; leave() }
    LaunchedEffect(leaving, pending) { if (leaving && pending == 0) next?.let { vm.go(it) } ?: vm.back() }
    BackHandler { leave() }
    BackHandler(strip) { strip = false }

    fun saved(f: File, at: Long, shot: CamShot, folder: String?, mark: Pair<List<String>, Stamp.Style>?, map: File?) {
        // Sin leer la foto aquí: la cola la copia tal cual (con 500 fotos seguidas, la cámara no se frena).
        vm.addShot(rid, f, at, before, parent, shot, folder, mark, cropLS, map)
        main.execute { pending--; taken++; takenHere++; if (before != 0L) leave() }
    }
    fun takeNow() {
        val ic = capture ?: return
        if (room <= 0 || leaving || directBusy) return
        val dir = co.buildlog.app.Img.cameraDir(ctx).apply { mkdirs() }
        val ms = System.currentTimeMillis()
        val f = File(dir, "cap_$ms.jpg")
        // Lo de este momento: datos escritos, ubicación, rumbo, dirección, consecutivo (se toma al disparar) y marca.
        val l = loc
        val head = headingNow()?.let { Math.round(it * 10) / 10.0 }
        val a = addrFor(l)
        val folder = folderNow()
        val seq = CamSeq.next(ctx, seqFolder())
        val d = draft(l, head, a, seq)
        val shot = CamShot(title, station, note, d.lat, d.lon, d.alt, head, a, seq, d.acc)
        val map = miniMap?.takeIf { design.map && s.stamp }?.let { b -> File(dir, "cap_$ms.map.png").takeIf { MiniMap.write(b, it) } }
        val mark: Pair<List<String>, Stamp.Style>? = if (folder != null && CamPrefs.marked(ctx))
            Stamp.lines(ms, d, group, s, about, number).also { (it as? MarkLines)?.map = miniMap } to style else null
        pending++
        if (opts.sound && (ctx.getSystemService(AudioManager::class.java)?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL) == AudioManager.RINGER_MODE_NORMAL)
            sound?.play(MediaActionSound.SHUTTER_CLICK)
        blink = true
        val l0 = lens
        // UHD de los sensores que CameraX no alcanza: por Camera2, soltando CameraX un momento (Android 12 o más).
        if (uhdOn && l0.uhdDirect && Build.VERSION.SDK_INT >= 31 && zoom < 1.05f && opts.flash != "ON") {
            directBusy = true
            val rot = deviceRot
            scope.launch {
                provider?.unbindAll(); cam = null; capture = null
                val ok = takeUhd(ctx, l0.cameraId, rot, f)
                retry++ // vuelve a abrir CameraX
                directBusy = false
                if (ok) saved(f, ms, shot, folder, mark, map) else {
                    pending--; map?.delete()
                    setOpts(opts.copy(uhdBlocked = opts.uhdBlocked + l0.cameraId))
                    Toast.makeText(ctx, "UHD no funcionó en este lente: queda apagado. Toma la foto otra vez.", Toast.LENGTH_LONG).show()
                }
            }
            return
        }
        // Frontal: sin espejo, la foto queda como la ve otra persona (los letreros se leen); con espejo, como en la pantalla.
        takePhoto(ic, f, front && opts.mirror, exec, l0?.takeIf { uhdOn && !it.uhdDirect }, onSmall = { main.execute {
            // UHD pedido pero salió una foto de tamaño normal: el teléfono guarda UHD para su propia cámara; se apaga en ese lente.
            setOpts(opts.copy(uhdBlocked = opts.uhdBlocked + l0!!.cameraId))
            Toast.makeText(ctx, "Este teléfono no deja tomar fotos UHD con ese lente desde otras apps: queda apagado", Toast.LENGTH_LONG).show()
        } }, onSaved = { saved(f, ms, shot, folder, mark, map) }, onError = { msg ->
            map?.delete()
            main.execute { pending--; Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
        })
    }
    // ---------- grabar video: con los datos de este momento; una muestra por segundo de dónde, hacia dónde y la dirección ----------
    fun startRec() {
        val vc = vcap ?: return
        val l = loc
        val folder = folderNow() ?: return
        val info = RecInfo(System.currentTimeMillis(), folder, title, station.trim(), note, CamSeq.next(ctx, seqFolder()), l?.latitude, l?.longitude,
            l?.let { Geo.altitude(it) }, headingNow()?.let { Math.round(it * 10) / 10.0 }, addrFor(l), l?.takeIf { it.hasAccuracy() }?.accuracy?.toDouble())
        val mapNow = miniMap
        rec.start(vc, info, opts.audio, deviceRot, if (s.stamp) { list -> VideoSaver.linesAt(info, list, group, s, about, mapNow) } else null, style) { vm.message = it }
    }
    rec.Sampling { val l = loc; RecSample(System.currentTimeMillis(), l?.latitude, l?.longitude, l?.let { Geo.altitude(it) },
        headingNow()?.let { Math.round(it * 10) / 10.0 }, addrFor(l), l?.takeIf { it.hasAccuracy() }?.accuracy?.toDouble()) }
    fun shoot() {
        if (count > 0) { timerJob?.cancel(); count = 0; return } // tocar otra vez cancela el temporizador
        if (video && recording) { rec.stop(); return }
        val go = { if (video) startRec() else takeNow() }
        if (opts.timer == 0) { go(); return }
        timerJob = scope.launch { for (k in opts.timer downTo 1) { count = k; delay(1000) }; count = 0; go() }
    }
    val shootNow by rememberUpdatedState(::shoot)
    DisposableEffect(Unit) { CamKeys.shutter = { shootNow() }; onDispose { CamKeys.shutter = null } }
    LaunchedEffect(blink) { if (blink) { delay(120); blink = false } }
    // Con el cupo lleno (4 fotos del texto) se vuelve sola.
    LaunchedEffect(room, taken) { if (room <= 0 && parent != 0L && taken > 0) leave() }

    // ---------- foto «antes» para encuadrar ----------
    // La guía se carga reducida (1600 px, no la foto entera); al salir de la cámara nadie la guarda y Android la libera (reciclarla
    // con la pantalla aún dibujándose podía cerrar la app).
    val guideFile = remember { guideAtStart?.photo?.takeIf { it.isNotEmpty() } }
    val ghost by produceState<Bitmap?>(null, guideFile) {
        value = guideFile?.let { p -> withContext(Dispatchers.IO) { Img.load(Img.file(ctx, p), 1600) } }
    }

    // ---------- pantalla ----------
    var focusAt by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(focusAt, locked) { if (focusAt != null && !locked) { delay(900); focusAt = null } }
    /** Enfoca y mide la luz en [p] (en el cuadro de la vista previa); con [lock] los deja fijos hasta tocar otra vez. */
    fun focus(p: Offset, lock: Boolean) {
        val c = cam ?: return
        val b = FocusMeteringAction.Builder(preview.meteringPointFactory.createPoint(p.x, p.y), FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
        if (lock) b.disableAutoCancel() else b.setAutoCancelDuration(5, TimeUnit.SECONDS)
        c.cameraControl.startFocusAndMetering(b.build())
        locked = lock; focusAt = p
    }
    fun unlock() { cam?.cameraControl?.cancelFocusAndMetering(); locked = false; focusAt = null }
    val tapShoots by rememberUpdatedState(opts.touchShoot)
    // Dónde quedó la marca (para moverla con el dedo) y cuánto se ha movido (en fracciones del cuadro de la foto).
    val markBox = remember { arrayOfNulls<android.graphics.RectF>(1) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    // La cámara usa toda la pantalla: la barra de estado se esconde mientras está abierta (se ve deslizando). De SelloCam.
    DarkSystemBars(hideStatusBar = true)
    // La ayuda de BuildLog (a dónde va cada foto) solo unos segundos al abrir y al pasar a video; luego lo dicen el chip y la miniatura.
    var hint by remember { mutableStateOf(true) }
    LaunchedEffect(video) { hint = true; delay(5000); hint = false }
    val ctrlFor: (Boolean) -> Unit = { v ->
        videoMode = v
        if (v && opts.audio && ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            perms.launch(arrayOf(android.Manifest.permission.RECORD_AUDIO))
    }
    fun say(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()

    // ===== De aquí al final del recuadro: la pantalla de SelloCam (camera/CameraScreen.kt), con el estado y la lógica de BuildLog. =====
    // The camera never goes under the phone's own buttons (three-button bar, gesture strip) or a notch on the
    // sides: those parts stay black, and the picture, stamp and controls use the rest of the screen.
    // BuildLog: dónde empieza esta caja en la pantalla, para medir dónde quedan los botones (ver «espacio libre» abajo).
    var boxAt by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)))
            .onGloballyPositioned { boxAt = it.positionInRoot() },
    ) {
        val density = LocalDensity.current
        val dp = density.density
        val vw = constraints.maxWidth.toFloat()
        val vh = constraints.maxHeight.toFloat()
        val landscape = vw > vh
        val viewLS = maxOf(vw, vh) / minOf(vw, vh).coerceAtLeast(1f)
        LaunchedEffect(viewLS) { if (vw > 0f && vh > 0f && kotlin.math.abs(viewLS - screenLS) > 0.005f) screenLS = viewLS }
        // What still covers this area: the status bar when shown by a swipe, a notch at the top.
        val insetTop = WindowInsets.safeDrawing.getTop(density).toFloat()
        val insetBottom = 0f
        fun Float.toDpX() = with(density) { this@toDpX.toDp() }

        // ---- where the picture is: the whole screen in FULL, otherwise a frame (under the top bar when upright).
        val full = !video && opts.aspect == "FULL"
        // In split screen the window can be a thin strip: full-screen photos stay between 6:5 and 12:5 (como cropLS).
        val frameLS = if (full) viewLS.coerceIn(1.2f, 2.4f) else if (stream16) 16f / 9f else 4f / 3f
        val r = if (landscape) frameLS else 1f / frameLS
        val (fw, fh) = if (vw / vh > r) (vh * r) to vh else vw to (vw / r)
        val fx = (vw - fw) / 2f
        val fy = if (!landscape && !full) {
            val top = insetTop + 64 * dp
            if (top + fh <= vh - insetBottom) top else (vh - fh) / 2f
        } else (vh - fh) / 2f
        val sq = !video && opts.aspect == "1:1"
        var barH by remember { mutableIntStateOf(0) }
        // BuildLog (decisión del dueño, en lugar de lo que hace SelloCam de mover sus controles para no tapar el sello): los botones
        // son franjas fijas (la barra y la línea de «a dónde van» arriba; abajo los chips, los lentes, FOTO/VIDEO, el botón de los
        // modos, la miniatura, el disparador y cambiar de cámara; acostada, la columna del disparador a la derecha). La marca en vivo
        // va en su lugar real de la foto, debajo de los botones (pedido 3 del dueño, después de la 0.17.0).
        // Bordes medidos en px de esta caja: abajo de la línea de «a dónde van» y, acostada, izquierda de la columna del disparador
        // (ahí va la franja de estilos).
        var lineEnd by remember { mutableFloatStateOf(0f) }
        var sideLeft by remember { mutableFloatStateOf(Float.MAX_VALUE) }
        // De pie: dónde empieza lo de abajo de los chips (lentes, FOTO/VIDEO, disparador) y cuánto miden los chips (BuildLog).
        var lowTop by remember { mutableFloatStateOf(Float.MAX_VALUE) }
        var chipsH by remember { mutableFloatStateOf(0f) }
        fun Modifier.edge(set: (androidx.compose.ui.geometry.Rect) -> Unit) = onGloballyPositioned { set(it.boundsInRoot().translate(-boxAt)) }
        val (iw, ih) = if (sq) minOf(fw, fh) to minOf(fw, fh) else fw to fh
        val ix = fx + (fw - iw) / 2f
        val iy = fy + (fh - ih) / 2f
        val frame = Modifier.offset { IntOffset(fx.roundToInt(), fy.roundToInt()) }.size(fw.toDpX(), fh.toDpX())
        val photo = Modifier.offset { IntOffset(ix.roundToInt(), iy.roundToInt()) }.size(iw.toDpX(), ih.toDpX())

        androidx.compose.ui.viewinterop.AndroidView(factory = { preview }, modifier = frame)

        // Square mask for 1:1
        if (sq) {
            Canvas(Modifier.fillMaxSize()) {
                val mask = Color.Black.copy(alpha = 0.75f)
                if (iw < fw) {
                    drawRect(mask, Offset(fx, fy), androidx.compose.ui.geometry.Size(ix - fx, fh))
                    drawRect(mask, Offset(ix + iw, fy), androidx.compose.ui.geometry.Size(fx + fw - ix - iw, fh))
                }
                if (ih < fh) {
                    drawRect(mask, Offset(fx, fy), androidx.compose.ui.geometry.Size(fw, iy - fy))
                    drawRect(mask, Offset(fx, iy + ih), androidx.compose.ui.geometry.Size(fw, fy + fh - iy - ih))
                }
            }
        }
        // BuildLog: el calco del «antes» y el círculo del enfoque.
        val g = ghost
        // Mismo encuadre que la vista (misma proporción, recortada igual): lo que se ve en la guía se ve en la foto nueva.
        if (g != null && ghostOn) Image(g.asImageBitmap(), null, photo, contentScale = ContentScale.Crop, alpha = BeforeGuide.ALPHA)
        focusAt?.let { p -> Canvas(frame) { drawCircle(if (locked) Color(0xFFFFD600) else Color.White, 34.dp.toPx(), p, style = Stroke(2.dp.toPx())) } }
        if (opts.grid) {
            Canvas(photo) {
                val c = Color.White.copy(alpha = 0.45f)
                for (i in 1..2) {
                    drawLine(c, Offset(size.width * i / 3f, 0f), Offset(size.width * i / 3f, size.height), 2f)
                    drawLine(c, Offset(0f, size.height * i / 3f), Offset(size.width, size.height * i / 3f), 2f)
                }
            }
        }
        // Live stamp: BuildLog la dibuja con Stamp.draw (la misma de la foto, el PDF y el video), con el logo, en cada cambio de hora,
        // en su lugar real de la foto, con los botones encima (pedido 3 del dueño: ver cómo queda la foto aunque debajo de los botones
        // no se lea; se lee en la vista previa de «Cámara y marca»). Antes se corría al espacio libre entre los botones (previewAt).
        // 0.19.0: se puede ocultar de la pantalla («Pantalla de la cámara»); la foto sale con marca igual.
        if (layout.shows(CamLayout.STAMP)) Canvas(photo) {
            val w = size.width; val h = size.height
            val st = style.moved(drag.x / w, drag.y / h)
            var b: android.graphics.RectF? = null
            drawIntoCanvas { b = Stamp.draw(it.nativeCanvas, lines, 0f, 0f, w, h, st) }
            markBox[0] = b
            // Mientras se arrastra, un borde alrededor de la marca (de SelloCam).
            if (b != null && drag != Offset.Zero) drawRoundRect(Color.White.copy(alpha = 0.85f), Offset(b.left, b.top), androidx.compose.ui.geometry.Size(b.width(), b.height()),
                androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
        }
        // BuildLog: pellizcar = zoom; tocar = enfocar y medir la luz ahí (o tomar la foto, si se eligió); dejar el dedo = dejarlos fijos;
        // arrastrar la marca = moverla (queda ahí para las fotos, la copia con marca y el PDF).
        val inset = Offset(ix - fx, iy - fy)
        // Con la franja de estilos abierta, tocar la imagen solo la cierra (no enfoca ni toma la foto).
        Box(frame.cameraGestures(onTap = { p -> if (strip) strip = false else if (tapShoots) shootNow() else focus(p, false) }, onLong = { p -> focus(p, true) },
            onZoom = { z -> cam?.let { c -> c.cameraInfo.zoomState.value?.let { st -> c.cameraControl.setZoomRatio((st.zoomRatio * z).coerceIn(st.minZoomRatio, st.maxZoomRatio)) } } },
            onMark = { p -> markBox[0]?.contains(p.x - inset.x, p.y - inset.y) == true }, onDrag = { drag += it }, onDragEnd = {
                // Queda guardada donde se ve: lo que el dedo la empujó contra un borde no cuenta (antes quedaba «de más» en ox/oy y al
                // arrastrarla de vuelta parecía pegada). Se mide con Stamp.draw en un Picture, sin pintar nada.
                val st = style.moved(drag.x / iw, drag.y / ih)
                val at = Stamp.draw(android.graphics.Picture().beginRecording(iw.roundToInt(), ih.roundToInt()), lines, 0f, 0f, iw, ih, st)
                val st0 = st.moved(-st.d.ox, -st.d.oy)
                val at0 = Stamp.draw(android.graphics.Picture().beginRecording(iw.roundToInt(), ih.roundToInt()), lines, 0f, 0f, iw, ih, st0)
                val d = Stamp.style(vm.settings).d
                val mark = if (at != null && at0 != null && st0.d.ox == 0f && st0.d.oy == 0f)
                    d.copy(ox = ((at.left - at0.left) / iw).coerceIn(-1f, 1f), oy = ((at.top - at0.top) / ih).coerceIn(-1f, 1f))
                else Stamp.style(vm.settings).moved(drag.x / iw, drag.y / ih).d
                vm.updateSettings(vm.settings.copy(markDesign = mark.encode()))
                drag = Offset.Zero
            }))
        Box(photo) { CameraNotices(Modifier.align(Alignment.Center), locked, tapShoots, free0, calibrate && (opts.compass || s.markHeading) && co.buildlog.app.ui.Tips.on(ctx, co.buildlog.app.ui.Tips.K.HINTS), false) { unlock() } }

        if (blink) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.35f)))
        if (count > 0) {
            Text("$count", color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.Black, modifier = Modifier.align(Alignment.Center))
        }
        if (directBusy) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White)
                Text("Foto UHD…", color = Color.White, fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }

        // ---- top bar (while recording: only the time)
        if (recording) {
            val sec = rec.ms / 1000
            Row(
                Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .padding(top = 10.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFE53935)))
                Text("  %02d:%02d".format(sec / 60, sec % 60), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        } else Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(start = 6.dp, top = 4.dp, bottom = 4.dp, end = if (landscape) 104.dp else 6.dp)
                .onSizeChanged { barH = it.height }
                .background(Color.Black.copy(alpha = if (onlyGear) 0f else 0.35f), RoundedCornerShape(24.dp)),
            horizontalArrangement = if (onlyGear) Arrangement.End else Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
        ) {
            // 0.19.0: los botones de arriba en el orden escogido y sin los ocultos («Pantalla de la cámara»); el engranaje, siempre.
            for (key in layout.top) if (layout.shows(key)) when (key) {
            // BuildLog: el flash solo si la cámara lo tiene; en foto, apagado → automático → encendido → linterna.
            CamLayout.FLASH -> if (hasFlash) {
                if (video) TopIcon(
                    if (opts.flash == "TORCH") CamIcons.FlashlightOn else CamIcons.FlashlightOff,
                    if (opts.flash == "TORCH") "Linterna encendida" else "Linterna apagada", dim = opts.flash != "TORCH",
                ) { setOpts(opts.copy(flash = if (opts.flash == "TORCH") "OFF" else "TORCH")) }
                else TopIcon(
                    when (opts.flash) { "AUTO" -> CamIcons.FlashAuto; "ON" -> CamIcons.FlashOn; "TORCH" -> CamIcons.FlashlightOn; else -> CamIcons.FlashOff },
                    when (opts.flash) { "AUTO" -> "Flash automático"; "ON" -> "Flash encendido"; "TORCH" -> "Linterna encendida"; else -> "Flash apagado" },
                ) { setOpts(opts.copy(flash = when (opts.flash) { "OFF" -> "AUTO"; "AUTO" -> "ON"; "ON" -> "TORCH"; else -> "OFF" })) }
            }
            CamLayout.TIMER -> TopIcon(
                when (opts.timer) { 3 -> CamIcons.Timer3; 10 -> CamIcons.Timer10; else -> CamIcons.Timer },
                if (opts.timer == 0) "Temporizador apagado" else "Temporizador de ${opts.timer} segundos", dim = opts.timer == 0,
                badge = if (opts.timer == 5) "5" else null,
            ) { setOpts(opts.copy(timer = when (opts.timer) { 0 -> 3; 3 -> 5; 5 -> 10; else -> 0 })) }
            CamLayout.GRID -> TopIcon(if (opts.grid) CamIcons.Grid3x3 else CamIcons.GridOff, if (opts.grid) "Cuadrícula encendida" else "Cuadrícula apagada") {
                setOpts(opts.copy(grid = !opts.grid))
            }
            CamLayout.FORMAT -> {
            val fullLabel = if (screenLS >= 1.85f) "${(screenLS * 9).roundToInt()}:9" else "Completa"
            // Cambiar de formato reinicia la cámara: no mientras se guarda una foto ni grabando. El video siempre es 16:9.
            if (video) Pill(CamOpts.videoName(opts.videoQ), on = false, desc = "Calidad del video: " + CamOpts.videoName(opts.videoQ)) {
                val next = CamOpts.VIDEO_Q[(CamOpts.VIDEO_Q.indexOf(opts.videoQ) + 1) % CamOpts.VIDEO_Q.size]
                setOpts(opts.copy(videoQ = next))
                say("Video " + CamOpts.videoName(next))
            } else Pill(if (opts.aspect == "FULL") fullLabel else opts.aspect, on = false,
                desc = "Formato de la foto: " + if (opts.aspect == "FULL") "pantalla completa" else opts.aspect) {
                if (pending == 0) {
                    val next = CamOpts.ASPECTS[(CamOpts.ASPECTS.indexOf(opts.aspect) + 1) % CamOpts.ASPECTS.size]
                    setOpts(opts.copy(aspect = next))
                    say(when (next) { "FULL" -> "Pantalla completa ($fullLabel)"; "1:1" -> "Formato cuadrado 1:1"; else -> "Formato $next" })
                }
            }
            }
            CamLayout.UHD -> if (uhdOk && !video) {
                Pill("UHD", on = uhdOn, desc = if (uhdOn) "UHD encendido" else "UHD apagado") {
                    if (pending == 0) {
                        val turnOn = !uhdOn
                        setOpts(opts.copy(uhd = turnOn, res = "MAX"))
                        say(if (turnOn) "UHD activado: fotos de hasta ${mpLabel(lens.uhdBestMp)}; tardan un poco más" else "UHD desactivado: fotos de ${mpLabel(lens.normalMp)}")
                    }
                }
            }
            CamLayout.STYLES -> TopIcon(CamIcons.Palette, if (s.stamp) "Estilos de la marca" else "Estilos de la marca (marca apagada)", dim = !s.stamp) { strip = !strip }
            }
            TopIcon(Icons.Default.Settings, "Opciones de la cámara") { goWhenSaved(Screen.SettingsPart(SettingsPage.PHOTOS)) }
        }
        // BuildLog, debajo de la barra: «Listo» (desde un informe), a dónde van las fotos («Cambiar»), la ayuda de unos segundos y el
        // video que se está sellando.
        if (!recording) Column(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(start = 6.dp, end = if (landscape) 104.dp else 6.dp, top = 4.dp + with(density) { barH.toDp() } + 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.edge { lineEnd = it.bottom }, horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (!free) DoneChip(pending > 0) { leave() }
                if (layout.shows(CamLayout.TARGET)) TargetRow(project = if (rid != 0L) reportGroup else projects.firstOrNull { DcimNames.key(it.folder) == DcimNames.key(project) }?.label ?: project,
                    report = report?.title, seq = if (s.stamp && design.numSeq) seqNext else 0, fixed = !free || before != 0L || parent != 0L) { choosing = true }
            }
            // Foto de después con guía: un aviso corto siempre a la vista (no depende de «Consejos»).
            if (ghost != null && ghostOn && !strip) Text("Foto de después: encuadra como la de antes",
                Modifier.clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 5.dp),
                color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center)
            // Las frases de ayuda solo con Configuración › Tutorial › Consejos (apagado de fábrica); lo que dice a dónde van y cuántas
            // van, siempre (auditoría 2026-12-14, hallazgo 20).
            val tips = co.buildlog.app.ui.Tips.on(ctx, co.buildlog.app.ui.Tips.K.HINTS)
            val info = if (video) "Video: se guarda con la marca pegada en DCIM/BuildLog/${folderNow() ?: ""} (no va al informe). Toca el botón otra vez para terminar.".takeIf { tips }
                else cameraInfo(free, rid, taken, folderNow(), parent, kidsAtStart, before, opts.touchShoot, CamPrefs.marked(ctx), tips)
            if (hint && !strip && info != null && layout.shows(CamLayout.HINT)) Text(info,
                Modifier.widthIn(max = 340.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 5.dp),
                color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center)
            videoBusy?.let { Text(it, Modifier.clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 5.dp),
                color = Color.White, fontSize = 13.sp) }
        }

        // La franja de la marca: los estilos con su dibujo, debajo de la línea de «a dónde van» (acostada, sin pasar de la
        // columna de los botones): no tapa el disparador. Elegir uno lo aplica en vivo y la franja sigue abierta (pedido 3 del
        // dueño: pasar rápido de uno a otro); se cierra con la X, con «atrás» o tocando la imagen.
        if (strip && !recording) MarkStrip(vm, !landscape,
            Modifier.padding(start = 6.dp, top = with(density) { lineEnd.toDp() } + 6.dp,
                end = if (landscape && sideLeft < vw) with(density) { (vw - sideLeft).toDp() } + 8.dp else 6.dp).fillMaxWidth(),
            onMore = { goWhenSaved(Screen.SettingsPart(SettingsPage.MARK)) }) { strip = false }

        // ---- capture controls
        val thumb: @Composable () -> Unit = {
            if (!layout.shows(CamLayout.THUMB)) Box(Modifier.size(56.dp)) else Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(Color.DarkGray)
                    .border(2.dp, Color.White, RoundedCornerShape(12.dp))
                    // BuildLog: abre «Fotos» (lo de DCIM/BuildLog), como antes.
                    .clickable(onClickLabel = "Ver las fotos") { if (!recording && (free || taken > 0)) goWhenSaved(Screen.Photos) }
                    .semantics { contentDescription = if (lastThumb != null) "Última foto" else "Fotos" },
                contentAlignment = Alignment.Center,
            ) {
                lastThumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                if (saving > 0) CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 3.dp)
                // BuildLog: fotos de un texto, cuántas lleva del máximo.
                if (parent != 0L) Text("${kidsAtStart + taken}/$MAX_TEXT_PHOTOS", Modifier.align(Alignment.TopEnd).background(Amber, RoundedCornerShape(6.dp))
                    .padding(horizontal = 4.dp), color = Color(0xFF231A00), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        val shutter: @Composable () -> Unit = {
            val rec = recording
            // BuildLog: gris si la cámara no está lista; rojo mientras cuenta el temporizador (tocarlo lo cancela).
            val ready = (if (video) vcap != null else capture != null) && room > 0 && !leaving && !directBusy
            val counting = count > 0
            val label = when {
                counting -> "Cancelar el temporizador"
                !video -> "Tomar foto"
                rec -> "Detener la grabación"
                else -> "Grabar video"
            }
            Box(
                Modifier.size(78.dp).clip(CircleShape).border(5.dp, Color.White, CircleShape).padding(if (rec) 22.dp else 8.dp)
                    .clip(if (rec) RoundedCornerShape(6.dp) else CircleShape)
                    .background(when { video || counting -> Color(0xFFE53935); ready -> Color.White; else -> Color.Gray })
                    .clickable(enabled = ready || counting || rec, onClickLabel = label) { shoot() }
                    .semantics { contentDescription = label },
            )
        }
        // Photo / video switch; hidden while recording. BuildLog: solo en el modo Foto (los videos no van a los informes).
        val modeSwitch: @Composable (Boolean) -> Unit = { vertical ->
            if (!recording && free && layout.shows(CamLayout.MODE_SWITCH)) {
                val ok = pending == 0 && count == 0
                val items: @Composable () -> Unit = {
                    ModeLabel("FOTO", !video) { if (video && ok) ctrlFor(false) }
                    ModeLabel("VIDEO", video) { if (!video && ok) ctrlFor(true) }
                }
                val bg = Modifier.clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.35f)).padding(2.dp)
                if (vertical) Column(bg, horizontalAlignment = Alignment.CenterHorizontally) { items() }
                else Row(bg, verticalAlignment = Alignment.CenterVertically) { items() }
            }
        }
        val switchCam: @Composable () -> Unit = {
            // While recording the camera can't change: an empty space keeps the buttons in place.
            if (recording || !hasFront || !layout.shows(CamLayout.SWITCH)) Box(Modifier.size(56.dp)) else IconButton(onClick = { if (pending == 0 && !directBusy) front = !front },
                modifier = Modifier.size(56.dp).background(Color.Black.copy(alpha = 0.4f), CircleShape)) {
                Icon(CamIcons.Cameraswitch, if (front) "Cambiar a la cámara trasera" else "Cambiar a la cámara frontal", tint = Color.White, modifier = Modifier.size(30.dp))
            }
        }
        val lensButtons = !front && lenses.size >= 2
        val lensRow: @Composable (Boolean) -> Unit = { vertical ->
            if (!layout.shows(CamLayout.LENSES)) Unit
            else if (lensButtons && !recording) {
                LensButtons(lenses, lens, lens?.let { it.factor * zoom / it.zoom }, vertical) { l ->
                    if (pending == 0 && !directBusy) { lensKey = "${l.cameraId}|${l.zoom}"; if (l.cameraId == lens?.cameraId) cam?.cameraControl?.setZoomRatio(l.zoom) }
                }
            } else if (!lensButtons && !vertical) {
                // BuildLog: sin lentes que elegir, la barra de zoom.
                ZoomPill(lin, zoom, cam != null && zMax > zMin) { lin = it; cam?.cameraControl?.setLinearZoom(it) }
            }
        }
        // BuildLog: el calco del «antes» (foto de seguimiento), encima de los chips.
        val ghostRow: @Composable () -> Unit = {
            if (ghost != null) Box(Modifier.padding(bottom = 8.dp).semantics { contentDescription = if (ghostOn) "Guía de la foto de antes: prendida" else "Guía de la foto de antes: apagada" }) {
                CamChip("Guía", ghostOn) { ghostOn = !ghostOn }
            }
        }
        val chips: @Composable () -> Unit = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!recording && layout.shows(CamLayout.MARK)) MarkChip(s.stamp) { goWhenSaved(Screen.SettingsPart(SettingsPage.MARK)) }
                if (layout.shows(CamLayout.GPS)) GpsChip(vm.gps, Geo.hasPermission(ctx), loc, if (opts.compass && compass.value != null) ({ headingNow() }) else null, Modifier) {
                    perms.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
                }
                // BuildLog: los datos de la foto (descripción, abscisa, nota, con dictado).
                if (layout.shows(CamLayout.DATA)) DataChip(title, station, s.stationLbl()) { panel = true }
            }
        }
        // Con «tocar la imagen para tomar la foto», un toque entre los botones no toma la foto (BuildLog).
        val guard = if (tapShoots) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier

        if (!landscape) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(bottom = 18.dp).then(guard),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ghostRow()
                Box(Modifier.edge { chipsH = it.height }) { chips() }
                // BuildLog: si el borde de abajo de la imagen (4:3 en un teléfono alargado) pasa por la mitad de los chips, se ven
                // cortados; suben lo justo para quedar enteros sobre la imagen.
                val frameEnd = fy + fh
                if (frameEnd < lowTop && frameEnd > lowTop - chipsH) Spacer(Modifier.height((lowTop - frameEnd + 6 * dp).toDpX()))
                Box(Modifier.fillMaxWidth().edge { lowTop = it.top }) {
                    Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.padding(top = 10.dp, bottom = 6.dp)) { lensRow(false) }
                        Box(Modifier.padding(bottom = 10.dp)) { modeSwitch(false) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) { if (layout.swap) { switchCam(); shutter(); thumb() } else { thumb(); shutter(); switchCam() } }
            }
        } else {
            // Sideways: shutter column on the right, lenses beside it, mark, GPS and photo data at the bottom.
            Row(
                Modifier.align(Alignment.CenterEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
                    .padding(end = 16.dp).edge { sideLeft = it.left }.then(guard),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                lensRow(true)
                Column(verticalArrangement = Arrangement.spacedBy(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    modeSwitch(true)
                    if (layout.swap) { thumb(); shutter(); switchCam() } else { switchCam(); shutter(); thumb() }
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                    .padding(bottom = 10.dp).then(guard),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ghostRow()
                if (!lensButtons && !recording) Box(Modifier.padding(bottom = 6.dp)) { lensRow(false) }
                chips()
            }
        }

        // BuildLog: la cámara no arrancó o falló: decirlo claro y ofrecer la del teléfono.
        val err = failed ?: camError
        if (err != null) CameraError(err, free, granted, onPhone = { phone.camera(before, parent) },
            onRetry = { if (!granted) perms.launch(arrayOf(android.Manifest.permission.CAMERA)) else { camError = null; retry++ } }, modifier = Modifier.align(Alignment.Center))
    }

    if (choosing) TargetDialog(projects, project, reports, groups, rid, allowNone = free, fixed = !free || before != 0L || parent != 0L,
        seqFolder = seqFolder(), showSeq = s.stamp && design.numSeq, onPick = { folder, r ->
            choosing = false
            if (folder != null) { project = folder; CamPrefs.setProject(ctx, folder) }
            if (r != null && free) { picked = r; CamPrefs.setReport(ctx, r) }
        }, onCancel = { choosing = false })
    // Datos de la foto (BuildLog), en una hoja como las de las opciones: se abren con el chip de abajo.
    if (panel) ModalBottomSheet(onDismissRequest = { panel = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Datos de la foto", style = MaterialTheme.typography.titleMedium)
            FieldsPanel(vm, title, station, note, { title = it }, { station = it }, { note = it }, sticky, { title = ""; station = ""; note = "" },
                stationExtra = { StationGpsButton(axes, loc) { station = it } })
            Button(onClick = { panel = false }, Modifier.fillMaxWidth()) { Text("Listo") }
        }
    }
}
