package co.buildlog.app.ui

import co.buildlog.app.*
import co.buildlog.app.camera.*
import android.net.Uri
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import java.io.File

/** Cámara y galería de un informe. [parent]: texto al que van las fotos (0 = sueltas); [before]: foto de la que es seguimiento. */
class PhotoTaker(val camera: (before: Long, parent: Long) -> Unit, val gallery: (parent: Long) -> Unit)

/**
 * Lo mismo para la pantalla del informe y para el editor: permisos (la primera vez también la ubicación, sin insistir),
 * la foto pendiente de la cámara (sobrevive si Android cierra la app mientras está la cámara) y a dónde va cada foto.
 * La cámara es siempre la de BuildLog (con marca, [Screen.Camera]); la opción de usar la del teléfono se quitó (2026-12-13).
 * [phoneOnly]: la del teléfono, solo como respaldo cuando la de BuildLog no arranca; [onPhoneDone]: al volver de ella.
 */
@Composable
fun rememberPhotoTaker(vm: MainVm, reportId: Long, phoneOnly: Boolean = false, onPhoneDone: () -> Unit = {}): PhotoTaker {
    val ctx = LocalContext.current
    val phoneDone by rememberUpdatedState(onPhoneDone)
    var pendingCam by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingBefore by rememberSaveable { mutableLongStateOf(0L) }
    var pendingParent by rememberSaveable { mutableLongStateOf(0L) }
    val gallery = rememberLauncherForActivityResultCompat(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.addPhotos(reportId, uris)
    }
    val galleryKids = rememberLauncherForActivityResultCompat(ActivityResultContracts.PickMultipleVisualMedia(MAX_TEXT_PHOTOS)) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.addPhotos(reportId, uris, parentId = pendingParent)
        pendingParent = 0L
    }
    val camera = rememberLauncherForActivityResultCompat(ActivityResultContracts.TakePicture()) { ok: Boolean ->
        val p = pendingCam
        pendingCam = null
        // Una sola vez (etapa 4): si Android cerró la app con la cámara encima, al abrir también la recupera MainVm; la agrega (o
        // la borra) quien la reclame primero.
        if (p != null && vm.claimCamera(p)) {
            val f = File(p)
            if (ok && f.length() > 0) vm.addPhotos(reportId, listOf(Exports.uri(ctx, f)), temp = f,
                beforeId = pendingBefore, parentId = pendingParent)
            else f.delete()
        }
        pendingBefore = 0L
        pendingParent = 0L
        phoneDone()
    }
    fun launchCamera() {
        if (!phoneOnly) {
            vm.go(Screen.Camera(reportId, pendingBefore, pendingParent))
            pendingBefore = 0L; pendingParent = 0L
            return
        }
        vm.prefetchLocation()
        val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "cap_${System.currentTimeMillis()}.jpg")
        pendingCam = f.path
        vm.cameraStarted(f.path, reportId, pendingBefore, pendingParent)
        try { camera.launch(Exports.uri(ctx, f)) }
        catch (e: Exception) { vm.cameraDone(); Toast.makeText(ctx, "No se pudo abrir la cámara", Toast.LENGTH_SHORT).show() }
    }
    fun granted(p: String) = androidx.core.content.ContextCompat.checkSelfPermission(ctx, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var toSettings by remember { mutableStateOf(false) }
    val perms = rememberLauncherForActivityResultCompat(ActivityResultContracts.RequestMultiplePermissions()) { res: Map<String, Boolean> ->
        if (res.keys.any { k -> k.contains("LOCATION") }) vm.locationAsked = true
        if (granted(android.Manifest.permission.CAMERA)) launchCamera()
        // Negado para siempre, Android ya no pregunta: se ofrece ir a Ajustes (V9 de la pasada de caos de la 0.16.0).
        else if ((ctx as? android.app.Activity)?.let { !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(it, android.Manifest.permission.CAMERA) } == true) toSettings = true
        else Toast.makeText(ctx, "Se necesita el permiso de cámara para tomar fotos", Toast.LENGTH_LONG).show()
    }
    if (toSettings) AlertDialog(onDismissRequest = { toSettings = false },
        title = { Text("Falta el permiso de cámara") },
        text = { Text("Android ya no lo vuelve a pedir. Para tomar fotos, actívalo en Ajustes › Permisos › Cámara.") },
        confirmButton = { TextButton(onClick = {
            toSettings = false
            try { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }
            catch (e: Exception) { Toast.makeText(ctx, "No se pudieron abrir los Ajustes", Toast.LENGTH_SHORT).show() }
        }) { Text("Abrir Ajustes") } },
        dismissButton = { TextButton(onClick = { toSettings = false }) { Text("Cancelar") } })
    return PhotoTaker(
        camera = { before, parent ->
            pendingBefore = before
            pendingParent = parent
            val need = mutableListOf<String>()
            if (!granted(android.Manifest.permission.CAMERA)) need += android.Manifest.permission.CAMERA
            if (vm.gps && !Geo.hasPermission(ctx) && !vm.locationAsked)
                need += listOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)
            if (need.isEmpty()) launchCamera() else perms.launch(need.toTypedArray())
        },
        gallery = { parent ->
            val req = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            if (parent == 0L) gallery.launch(req) else { pendingParent = parent; galleryKids.launch(req) }
        })
}
