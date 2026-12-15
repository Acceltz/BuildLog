package co.buildlog.app.camera

import co.buildlog.app.*
import co.buildlog.app.photos.DcimStore
import co.buildlog.app.ui.*
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.LifecycleOwner
import co.buildlog.app.photos.PhotoCrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executor
import android.location.Location
import android.view.OrientationEventListener
import android.view.Surface as ViewSurface
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sqrt

/* Piezas de la cámara que no necesitan el resto de la pantalla (para que CameraScreen.kt no pase de 500 líneas). */

/**
 * Vista previa y foto para CameraX. La vista previa en 16:9 o 4:3 ([stream16]); la foto en [shot16] (en UHD, 4:3: todo el sensor)
 * con la resolución [res] («MAX» o megapíxeles, de SelloCam: el tamaño más cercano por debajo; si no hay, el de arriba).
 */
internal fun cameraUses(preview: PreviewView, stream16: Boolean, shot16: Boolean, res: String, uhd: Boolean): Pair<Preview, ImageCapture> {
    fun ratio(r16: Boolean) = if (r16) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
    val pv = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio(stream16)).build()).build()
        .also { it.setSurfaceProvider(preview.surfaceProvider) }
    val rs = ResolutionSelector.Builder().setAspectRatioStrategy(ratio(shot16))
    if (res == "MAX") {
        rs.setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
        // UHD: CameraX deja usar los tamaños lentos de todo el sensor (50 MP o más), que de fábrica no ofrece.
        if (uhd) rs.setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
    } else {
        val mp = res.toIntOrNull() ?: 2
        val (rw, rh) = if (shot16) 16.0 to 9.0 else 4.0 to 3.0
        val w = sqrt(mp * 1_000_000.0 * rw / rh)
        rs.setResolutionStrategy(ResolutionStrategy(android.util.Size(w.roundToInt(), (w * rh / rw).roundToInt()), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
    }
    return pv to ImageCapture.Builder().setResolutionSelector(rs.build()).setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
}

/** Cómo se tiene el teléfono (Surface.ROTATION_*), aunque la pantalla no gire: para que la foto salga derecha. */
@Composable
internal fun rememberDeviceRotation(onChange: (Int) -> Unit): State<Int> {
    val ctx = LocalContext.current
    val rot = remember { mutableIntStateOf(ViewSurface.ROTATION_0) }
    val cb by rememberUpdatedState(onChange)
    DisposableEffect(Unit) {
        val l = object : OrientationEventListener(ctx) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                val r = when (o) { in 45 until 135 -> ViewSurface.ROTATION_270; in 135 until 225 -> ViewSurface.ROTATION_180
                    in 225 until 315 -> ViewSurface.ROTATION_90; else -> ViewSurface.ROTATION_0 }
                rot.intValue = r; cb(r)
            }
        }
        if (l.canDetectOrientation()) l.enable()
        onDispose { l.disable() }
    }
    return rot
}

/**
 * Dirección de la ubicación: se busca de nuevo al moverse más de 25 m o con una ubicación mucho más precisa; sin internet, se
 * reintenta cada 15 s. Da el lugar donde se buscó y la dirección. Nunca se espera por ella al tomar la foto.
 */
@Composable
internal fun rememberAddress(on: Boolean, parts: String, loc: () -> Location?): State<Pair<Location?, String>> {
    val ctx = LocalContext.current
    val out = remember { mutableStateOf<Pair<Location?, String>>(null to "") }
    LaunchedEffect(on, parts) {
        out.value = null to ""
        if (!on) return@LaunchedEffect
        snapshotFlow { loc() }.collect { l ->
            if (l == null) return@collect
            val at = out.value.first
            if (at != null && at.distanceTo(l) < 25f && !(at.accuracy > 40f && l.accuracy < at.accuracy / 2)) return@collect
            val a = CamAddress.lookup(ctx, l.latitude, l.longitude, parts)
            if (a.isNotEmpty()) out.value = l to a else delay(15_000)
        }
    }
    return out
}

/** Minimapa: una imagen quieta del mapa (MapLibre); otra al moverse más de 30 m. Sin internet ni zona descargada no hay, y se reintenta cada 20 s. */
@Composable
internal fun rememberMiniMap(on: Boolean, loc: () -> Location?): State<Bitmap?> {
    val ctx = LocalContext.current
    val out = remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(on) {
        if (!on) { out.value = null; return@LaunchedEffect }
        var at: Location? = null
        val z = CamPrefs.mapZoom(ctx)
        snapshotFlow { loc() }.collect { l ->
            val a = at
            if (l == null || (a != null && a.distanceTo(l) < 30f)) return@collect
            val b = MiniMap.snap(ctx, l.latitude, l.longitude, z, 360)
            if (b != null) { out.value = b; at = l } else delay(20_000)
        }
    }
    return out
}

/** Aviso de una sola vez de la barra de abajo a la cámara: «Foto» mantenida abre directo en Video (0.21). */
object CamStart {
    @Volatile var video = false
    /** Lo lee la cámara al abrirse; queda apagado para la próxima vez. */
    fun take(): Boolean { val v = video; video = false; return v }
}

/** Informe cerrado o borrado, o modo Foto en Android 9 o menos: no hay cámara. */
@Composable
internal fun CameraBlocked(vm: MainVm, text: String, photoMode: Boolean) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text)
        Spacer(Modifier.height(16.dp))
        if (photoMode) {
            Button(onClick = { vm.home() }) { Text("Ir a los informes") }
        } else Button(onClick = { vm.back() }) { Text("Volver") }
    }
}

/** Avisos en el centro: enfoque fijo, poco espacio, calibrar la brújula y la foto UHD en curso. */
@Composable
internal fun CameraNotices(modifier: Modifier, locked: Boolean, tapShoots: Boolean, freeBytes: Long, calibrate: Boolean, uhdBusy: Boolean, onUnlock: () -> Unit) {
    Column(modifier.padding(horizontal = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (locked) CamChip(if (tapShoots) "Enfoque y luz fijos · toca aquí para soltar" else "Enfoque y luz fijos · toca para soltar", true, onUnlock)
        if (freeBytes < DcimStore.LOW_SPACE) Text("Queda poco espacio en el teléfono: ${sizeText(freeBytes)} libres",
            Modifier.background(Color(0xCCB71C1C), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
        if (calibrate) Text("Mueve el teléfono en forma de 8 para calibrar la brújula",
            Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
        if (uhdBusy) { CircularProgressIndicator(color = Color.White); Text("Foto UHD…") }
    }
}

/**
 * Gestos sobre la imagen de la cámara: tocar, dejar el dedo, pellizcar (zoom) y arrastrar la marca. El arrastre solo empieza si el
 * dedo cae sobre la marca ([onMark]) y se pasa del margen de un toque; así un toque sobre la marca sigue enfocando.
 */
internal fun Modifier.cameraGestures(onTap: (Offset) -> Unit, onLong: (Offset) -> Unit, onZoom: (Float) -> Unit,
                                     onMark: (Offset) -> Boolean, onDrag: (Offset) -> Unit, onDragEnd: () -> Unit): Modifier = composed {
    val tap by rememberUpdatedState(onTap); val long by rememberUpdatedState(onLong); val zoom by rememberUpdatedState(onZoom)
    val mark by rememberUpdatedState(onMark); val drag by rememberUpdatedState(onDrag); val end by rememberUpdatedState(onDragEnd)
    pointerInput(Unit) { detectTapGestures(onTap = { tap(it) }, onLongPress = { long(it) }) }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val onIt = mark(down.position)
                var moved = Offset.Zero
                var dragging = false
                do {
                    val ev = awaitPointerEvent()
                    if (ev.changes.size > 1) {
                        val z = ev.calculateZoom()
                        if (z != 1f) { zoom(z); ev.changes.forEach { it.consume() } }
                    } else if (onIt) {
                        val p = ev.calculatePan()
                        moved += p
                        if (!dragging && moved.getDistance() > viewConfiguration.touchSlop) { dragging = true; drag(moved) }
                        else if (dragging) drag(p)
                        if (dragging) ev.changes.forEach { it.consume() }
                    }
                } while (ev.changes.any { it.pressed })
                if (dragging) end()
            }
        }
}

/** Lo que quedó abierto: la cámara, con la foto o el video. */
internal class CamBound(val provider: ProcessCameraProvider, val cam: Camera, val photo: ImageCapture?, val video: VideoCapture<Recorder>?, val hasFront: Boolean)

/**
 * Abre la cámara de adelante ([front]) o el lente [lens] (el principal con el selector de siempre; los otros por su id) con la vista
 * previa y la foto, o el video si hay [videoQ]. Lanza la excepción de CameraX si no se pudo.
 */
internal suspend fun bindCamera(ctx: Context, owner: LifecycleOwner, preview: PreviewView, front: Boolean, lens: Lens?, mainLens: Lens?,
                                stream16: Boolean, shot16: Boolean, res: String, uhd: Boolean, videoQ: String?): CamBound {
    val pr = ProcessCameraProvider.awaitInstance(ctx)
    val hasFront = pr.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
    val back = pr.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
    if (!back && !hasFront) throw IllegalStateException("el teléfono no tiene cámara")
    val sel = when {
        front && hasFront || !back -> CameraSelector.DEFAULT_FRONT_CAMERA
        lens == null || lens.cameraId == mainLens?.cameraId -> CameraSelector.DEFAULT_BACK_CAMERA
        else -> Lenses.selectorFor(lens.cameraId).takeIf { runCatching { pr.hasCamera(it) }.getOrDefault(false) } ?: CameraSelector.DEFAULT_BACK_CAMERA
    }
    val (pv, ic) = cameraUses(preview, stream16, shot16, res, uhd)
    val vc = videoQ?.let { videoCapture(it) }
    pr.unbindAll()
    val c = pr.bindToLifecycle(owner, sel, pv, vc ?: ic)
    if (!front && lens != null && lens.zoom != 1f) c.cameraControl.setZoomRatio(lens.zoom)
    return CamBound(pr, c, ic.takeIf { vc == null }, vc, hasFront)
}

/**
 * Foto por CameraX en [f] ([mirrored]: frontal como se ve en la pantalla). [uhdLens]: si se pidió UHD por CameraX en ese lente;
 * si la foto sale de tamaño normal se avisa con [onSmall] (el teléfono guarda UHD para su propia cámara). Las respuestas llegan en [exec];
 * [onError] recibe el aviso completo, en español ([PhotoError]).
 */
internal fun takePhoto(ic: ImageCapture, f: File, mirrored: Boolean, exec: Executor, uhdLens: Lens?, onSmall: () -> Unit, onSaved: () -> Unit, onError: (String) -> Unit) {
    val meta = ImageCapture.Metadata().apply { isReversedHorizontal = mirrored }
    ic.takePicture(ImageCapture.OutputFileOptions.Builder(f).setMetadata(meta).build(), exec, object : ImageCapture.OnImageSavedCallback {
        override fun onImageSaved(out: ImageCapture.OutputFileResults) {
            if (uhdLens != null) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, o)
                if (o.outWidth.toLong() * o.outHeight < uhdLens.uhdMp * 600_000f) onSmall()
            }
            onSaved()
        }
        override fun onError(e: ImageCaptureException) {
            f.delete()
            onError(PhotoError.text(e.imageCaptureError, e.message, runCatching { (f.parentFile ?: f).usableSpace }.getOrDefault(-1L)))
        }
    })
}

/** Foto UHD por Camera2 (Android 12 o más; CameraX debe estar suelto) en [f], derecha para el giro [rot]. Falso si el teléfono no la dejó tomar. */
internal suspend fun takeUhd(ctx: Context, cameraId: String, rot: Int, f: File): Boolean {
    if (Build.VERSION.SDK_INT < 31) return false
    val sh = try { UhdCapture.take(ctx, cameraId) } catch (e: CancellationException) { throw e } catch (e: Throwable) { return false }
    return withContext(Dispatchers.IO) {
        runCatching {
            f.writeBytes(sh.jpeg)
            val exifRot = runCatching { ExifInterface(f.path).rotationDegrees }.getOrDefault(0)
            PhotoCrop.setUpright(f, UhdCapture.uprightDegrees(sh.sensorOrientation, rot) + exifRot)
        }.isSuccess
    }
}

/** La pantalla queda encendida mientras la cámara esté abierta. */
@Composable
internal fun KeepScreenOn() {
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
}

/** La hora de la marca en vivo: cada segundo si la marca lleva segundos; si no, al cambiar el minuto. */
@Composable
internal fun rememberClock(seconds: Boolean): State<Long> {
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(seconds) {
        while (true) { val t = System.currentTimeMillis(); now.longValue = t; delay(if (seconds) 1000 - t % 1000 + 5 else 60_000 - t % 60_000 + 50) }
    }
    return now
}

/** Brújula: hacia dónde mira el teléfono (y si hay que calibrarla). */
@Composable
internal fun rememberCompass(): State<Compass.Reading?> {
    val ctx = LocalContext.current
    val r = remember { mutableStateOf<Compass.Reading?>(null) }
    LaunchedEffect(Unit) { Compass.updates(ctx).collect { r.value = it } }
    return r
}

/** Un hilo para las respuestas de CameraX, que se cierra con la cámara. */
@Composable
internal fun rememberExecutor(): java.util.concurrent.ExecutorService {
    val e = remember { java.util.concurrent.Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { e.shutdown() } }
    return e
}

/** El sonido del disparador del teléfono (nulo si no hay). */
@Composable
internal fun rememberShutterSound(): android.media.MediaActionSound? {
    val s = remember { runCatching { android.media.MediaActionSound().apply { load(android.media.MediaActionSound.SHUTTER_CLICK) } }.getOrNull() }
    DisposableEffect(Unit) { onDispose { s?.release() } }
    return s
}
