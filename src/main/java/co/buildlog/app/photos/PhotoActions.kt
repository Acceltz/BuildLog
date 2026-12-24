package co.buildlog.app.photos

import co.buildlog.app.*
import co.buildlog.app.ui.*
import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Lo que «Fotos» hace con las fotos elegidas (cambiar con permiso de Android, mover, borrar, compartir, agregar a un informe),
 * sacado de [PhotosScreen] para usarlo igual en la pestaña «Fotos y videos» del proyecto ([ProjectPhotos]). Se crea con
 * [rememberPhotoActions]; [Dialogs] dibuja los avisos que pueda necesitar (compartir con o sin marca, borrar en Android 10).
 * [onDone] se llama al terminar cada acción con el mensaje para el usuario (quien la usa vuelve a leer la lista y suelta la selección).
 */
class PhotoActions internal constructor(private val ctx: Context, private val vm: MainVm, private val scope: CoroutineScope) {
    var onDone: (String) -> Unit = {}
    /** Hay una acción larga en curso (mover, agregar): se puede mostrar un progreso. */
    var busy by mutableStateOf(false)
        private set

    internal var writeReq: ActivityResultLauncher<IntentSenderRequest>? = null
    internal var trashReq: ActivityResultLauncher<IntentSenderRequest>? = null
    private var afterWrite: (() -> Unit)? = null
    private var trashing: List<DcimNames.Photo> = emptyList()
    private var deleting by mutableStateOf<List<DcimNames.Photo>?>(null)
    private var sharing by mutableStateOf<List<DcimNames.Photo>?>(null)

    internal fun writeResult(ok: Boolean) {
        val f = afterWrite; afterWrite = null
        if (ok) f?.invoke() else vm.message = "No se cambió nada: falta el permiso de Android"
    }

    internal fun trashResult(ok: Boolean) {
        val ps = trashing; trashing = emptyList()
        if (ok) scope.launch { PhotoLibrary.forget(ctx, ps); onDone("${count(ps.size)} en la papelera del teléfono") }
    }

    /** Las fotos que no guardó la app se cambian con permiso de Android (desde el 11 se pide para todas juntas). */
    fun withWrite(ps: List<DcimNames.Photo>, run: (List<DcimNames.Photo>) -> Unit) {
        val foreign = PhotoLibrary.foreign(ps)
        when {
            foreign.isEmpty() -> run(ps)
            Build.VERSION.SDK_INT >= 30 -> {
                afterWrite = { run(ps) }
                writeReq?.launch(IntentSenderRequest.Builder(MediaStore.createWriteRequest(ctx.contentResolver, foreign).intentSender).build())
            }
            else -> {
                vm.message = "En Android 10, BuildLog solo cambia las fotos que guardó ella: las demás quedaron igual"
                ps.filter { it.own && it.twin?.own != false }.takeIf { it.isNotEmpty() }?.let(run)
            }
        }
    }

    /** Pasa [ps] a la carpeta [folder] (de [label]); [after] recibe cuántas se movieron. */
    fun moveTo(ps: List<DcimNames.Photo>, folder: String, label: String, after: () -> Unit = {}) = withWrite(ps) { allowed ->
        scope.launch { busy = true; val n = PhotoLibrary.move(ctx, allowed, folder); busy = false; after(); onDone("${count(n)} en «$label»") }
    }

    /** Borrar: desde Android 11 van a la papelera del teléfono (Android pregunta); en el 10 se borran las de la app, con aviso antes. */
    fun delete(ps: List<DcimNames.Photo>) {
        if (Build.VERSION.SDK_INT >= 30) {
            trashing = ps
            trashReq?.launch(IntentSenderRequest.Builder(MediaStore.createTrashRequest(ctx.contentResolver, PhotoLibrary.files(ps), true).intentSender).build())
        } else deleting = ps
    }

    /** Compartir: si alguna tiene copia con marca, pregunta con cuál; si no, comparte de una vez. */
    fun share(ps: List<DcimNames.Photo>) { if (ps.any { it.twin != null }) sharing = ps else sharePhotos(ctx, ps.map { Uri.parse(it.uri) }) }

    /** Agrega [ps] al informe [r] (los videos no entran) y avisa. Con vm.viewModelScope, no con el de la pantalla: al cambiar de pestaña se cortaba a la mitad. */
    suspend fun attach(r: ReportE, ps: List<DcimNames.Photo>) {
        busy = true
        val n = PhotoLibrary.attach(ctx, r.id, ps, vm::importShot)
        busy = false
        val vids = ps.count { DcimNames.isVideo(it.name) }
        onDone((if (n == ps.size) "${count(n)} en el informe «${r.title}»" else "Se agregaron $n de ${ps.size} fotos a «${r.title}»") +
            if (vids > 0) " (los videos no van a los informes)" else "")
    }

    /** Informe nuevo del proyecto [gid] con [ps] adentro; lo abre. */
    suspend fun newReportWith(gid: Long, ps: List<DcimNames.Photo>) {
        busy = true
        val from = vm.screen
        val r = vm.newReport(gid)
        val n = PhotoLibrary.attach(ctx, r.id, ps, vm::importShot)
        busy = false
        onDone("Informe «${r.title}» creado con ${count(n)}" + if (ps.any { DcimNames.isVideo(it.name) }) " (los videos no van a los informes)" else "")
        if (vm.screen == from) vm.go(Screen.Report(r.id)) // si ya está en otra cosa, no se le cambia la pantalla
    }

    @Composable
    fun Dialogs() {
        sharing?.let { ps ->
            AlertDialog(onDismissRequest = { sharing = null }, title = { Text("Compartir") },
                text = { Text("Las que tienen copia con marca se pueden compartir con ella.") },
                confirmButton = { TextButton(onClick = { sharing = null; sharePhotos(ctx, ps.map { Uri.parse(it.twin?.uri ?: it.uri) }) }) { Text("Con marca") } },
                dismissButton = { TextButton(onClick = { sharing = null; sharePhotos(ctx, ps.map { Uri.parse(it.uri) }) }) { Text("Sin marca") } })
        }
        deleting?.let { ps ->
            DeleteDialog(count(ps.size), onConfirm = {
                deleting = null
                val own = ps.filter { it.own }
                scope.launch {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PhotoLibrary.files(own).forEach { DcimStore.delete(ctx, it) } }
                    PhotoLibrary.forget(ctx, own)
                    onDone(if (own.size == ps.size) "${count(own.size)} borradas" else "${count(own.size)} borradas; las que no guardó BuildLog quedaron (Android 10)")
                }
            }, onCancel = { deleting = null },
                detail = "Se borran del teléfono (la limpia y su copia con marca). No se puede deshacer. Los informes guardan su propia copia: ahí no cambian.")
        }
    }

    companion object {
        fun count(n: Int) = if (n == 1) "1 foto" else "$n fotos"
    }
}

@Composable
fun rememberPhotoActions(vm: MainVm, onDone: (String) -> Unit): PhotoActions {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val a = remember(vm) { PhotoActions(ctx, vm, scope) }
    a.onDone = onDone
    a.writeReq = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { a.writeResult(it.resultCode == Activity.RESULT_OK) }
    a.trashReq = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { a.trashResult(it.resultCode == Activity.RESULT_OK) }
    return a
}
