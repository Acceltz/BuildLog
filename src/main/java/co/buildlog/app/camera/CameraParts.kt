package co.buildlog.app.camera

import co.buildlog.app.*
import co.buildlog.app.photos.*
import co.buildlog.app.ui.*
import android.graphics.Bitmap
import android.location.Location
import android.media.AudioManager
import android.media.MediaActionSound
import android.net.Uri
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface as ViewSurface
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/* Partes de la cámara de BuildLog (pasadas tal cual desde CameraScreen.kt). */

/** Descripción, abscisa y nota de la foto, con «Borrar» y qué de esto sale en la marca. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FieldsPanel(vm: MainVm, title: String, station: String, note: String, onTitle: (String) -> Unit, onStation: (String) -> Unit,
                        onNote: (String) -> Unit, sticky: Boolean, onClear: () -> Unit, stationExtra: (@Composable () -> Unit)? = null) {
    val s = vm.settings
    Column(Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextBox(title, onTitle, "Descripción", Limits.ITEM_TITLE, voice = true)
        QuickPick("title", title, Limits.ITEM_TITLE, onTitle)
        TextBox(station, onStation, s.stationLbl(), Limits.STATION, placeholder = "K0+120 costado derecho")
        stationExtra?.invoke()
        QuickPick("station", station, Limits.STATION, onStation)
        TextBox(note, onNote, "Nota", Limits.NOTE, singleLine = false, minLines = 2, voice = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
            Text("En la marca:", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelMedium)
            FilterChip(s.markTitle, { vm.updateSettings(vm.settings.copy(markTitle = !vm.settings.markTitle)) }, { Text("Descripción") })
            FilterChip(s.stampStation, { vm.updateSettings(vm.settings.copy(stampStation = !vm.settings.stampStation)) }, { Text(s.stationLbl()) })
            FilterChip(s.markNote, { vm.updateSettings(vm.settings.copy(markNote = !vm.settings.markNote)) }, { Text("Nota") })
            TextButton(onClick = onClear, enabled = title.isNotEmpty() || station.isNotEmpty() || note.isNotEmpty()) { Text("Borrar datos") }
        }
        Text(if (sticky) "Se guardan con cada foto y siguen para la siguiente (útil para varias fotos en la misma ${s.stationLbl().lowercase()}). " +
            "Después se pueden cambiar en el informe." else "Vienen de la foto «antes»; cámbialos si hace falta.",
            style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f))
    }
}

/** Textos guardados de un campo ([kind]): elegir uno, guardar el actual, quitar o traer varios de un archivo .txt (uno por renglón). */
@Composable
internal fun QuickPick(kind: String, current: String, max: Int, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(QuickTexts.list(ctx, kind)) }
    var open by remember { mutableStateOf(false) }
    val txt = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) scope.launch {
            val lines = withContext(Dispatchers.IO) { runCatching { readText(ctx, u, 64 * 1024).lines() }.getOrNull() }
            if (lines == null) { Toast.makeText(ctx, "No se pudo leer el archivo", Toast.LENGTH_SHORT).show(); return@launch }
            val before = list.size
            QuickTexts.add(ctx, kind, lines, max)
            list = QuickTexts.list(ctx, kind)
            Toast.makeText(ctx, "Textos guardados: ${list.size} (${maxOf(0, list.size - before)} nuevos)", Toast.LENGTH_SHORT).show()
        }
    }
    Box {
        TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(if (list.isEmpty()) "Textos guardados" else "Textos guardados (${list.size})")
        }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 360.dp)) {
            if (current.isNotBlank() && current.trim() !in list) DropdownMenuItem({ Text("Guardar «${current.trim()}»", maxLines = 2, overflow = TextOverflow.Ellipsis) }, {
                QuickTexts.add(ctx, kind, listOf(current), max); list = QuickTexts.list(ctx, kind); open = false
            })
            list.forEach { t ->
                DropdownMenuItem({ Text(t, maxLines = 2, overflow = TextOverflow.Ellipsis) }, { onPick(t); open = false }, trailingIcon = {
                    IconButton(onClick = { QuickTexts.remove(ctx, kind, t); list = QuickTexts.list(ctx, kind) }) { Icon(Icons.Default.Close, "Quitar de la lista") }
                })
            }
            DropdownMenuItem({ Text("Traer de un archivo .txt (uno por renglón)") }, { open = false; txt.launch(arrayOf("text/plain")) })
        }
    }
}

/** Texto de un archivo, hasta [max] bytes (un archivo enorme no llena la memoria). */
private fun readText(ctx: android.content.Context, u: Uri, max: Int): String = ctx.contentResolver.openInputStream(u)!!.use { inp ->
    val out = java.io.ByteArrayOutputStream()
    val b = ByteArray(8192)
    while (out.size() < max) { val n = inp.read(b); if (n <= 0) break; out.write(b, 0, minOf(n, max - out.size())) }
    String(out.toByteArray(), Charsets.UTF_8)
}

/** Botón chico de texto (encendido = ámbar), como los chips de SelloCam: enfoque fijo y el calco del «antes». */
@Composable
internal fun CamChip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(label, Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Amber else Color.Black.copy(alpha = 0.45f))
        .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 5.dp),
        color = if (on) Color(0xFF231A00) else Color.White, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
}

internal fun zoomText(z: Float) = if (kotlin.math.abs(z - Math.round(z)) < 0.05f) "${Math.round(z)}×" else String.format(Fmt.ES, "%.1f×", z)

internal fun camErrorText(code: Int) = when (code) {
    CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> "Otra app está usando la cámara. Ciérrala y toca «Reintentar»."
    CameraState.ERROR_CAMERA_DISABLED -> "La cámara está desactivada en este teléfono (ajustes o política del teléfono)."
    CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> "El modo No molestar no deja abrir la cámara."
    else -> "La cámara falló (código $code)."
}
