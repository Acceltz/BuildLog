package co.buildlog.app.photos

import co.buildlog.app.*
import co.buildlog.app.sketch.PlanIssue
import co.buildlog.app.sketch.SketchStore
import co.buildlog.app.ui.collectAsStateCompat
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lo que une una foto con lo demás (etapa 2): «Al informe», «Esquema aquí», «Ver en el mapa» y los esquemas que salieron de ella
 * (título y estado; tocarlo lo abre). Un botón nulo no sale.
 */
class PhotoLinks(
    val onReport: (() -> Unit)? = null,
    val onSketch: (() -> Unit)? = null,
    val onMap: (() -> Unit)? = null,
    val sketches: List<Pair<String, (() -> Unit)?>> = emptyList(),
)

private fun valid(lat: Double?, lon: Double?) = lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

/**
 * [PhotoViewer] de una foto de DCIM/BuildLog con sus vínculos ([PhotoLinks]). [onMap]: «Ver en el mapa» cuando ya se está en el
 * mapa (centrarlo ahí); nulo = abre el modo Mapa en la foto.
 */
@Composable
fun LinkedPhotoViewer(vm: MainVm, p: DcimNames.Photo, details: List<Pair<String, String>>, onClose: () -> Unit, onEdit: (() -> Unit)?,
                      onMap: ((Double, Double) -> Unit)? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Los datos de la foto (GPS) y los esquemas que nacieron de ella.
    val shot by produceState(p.shot, p) { if (value == null) value = PhotoLibrary.peek(ctx, p) }
    val shotId = shot?.id ?: 0L
    val born by produceState(emptyList<co.buildlog.app.sketch.Sketch>(), shotId) {
        value = if (shotId == 0L) emptyList() else withContext(Dispatchers.IO) { runCatching { SketchStore.all(ctx).filter { it.photoId == shotId } }.getOrDefault(emptyList()) }
    }
    var attaching by remember { mutableStateOf(false) }
    val s = shot
    val gps = s != null && valid(s.lat, s.lon)
    fun noGps() { vm.message = "Esta foto no tiene GPS: no se sabe dónde es" }
    val links = PhotoLinks(
        onReport = if (DcimNames.isVideo(p.name)) null else ({ attaching = true }),
        onSketch = {
            if (!gps) noGps() else scope.launch {
                // La foto necesita su fila para que el esquema la recuerde (las de otras apps no la tienen hasta ahora).
                val row = PhotoLibrary.row(ctx, p)
                vm.sketchHere(s!!.lat!!, s.lon!!, s.title, shotId = row.id)
                onClose()
            }
        },
        onMap = {
            if (!gps) noGps() else {
                onClose()
                if (onMap != null) onMap(s!!.lat!!, s.lon!!) else { vm.mapFocus = s!!.lat!! to s.lon!!; vm.go(Screen.Map) }
            }
        },
        sketches = born.map { k ->
            val name = "Esquema: «${k.title.ifBlank { "Esquema" }}» · " + PlanIssue.label(k)
            if (k.deletedAt != 0L) "$name (en la papelera)" to null
            else name to { onClose(); vm.go(Screen.SketchEdit(k.id)) }
        },
    )
    PhotoViewer(p, details, onClose, onEdit, links)
    if (attaching) ReportPickDialog(vm.groups.collectAsStateCompat(), vm.reports.collectAsStateCompat(), onPick = { r ->
        attaching = false
        scope.launch {
            val n = PhotoLibrary.attach(ctx, r.id, listOf(p), vm::importShot)
            vm.message = if (n == 1) "La foto quedó en el informe «${r.title}»" else "No se pudo agregar la foto al informe"
        }
    }, onCancel = { attaching = false }, onNew = { g ->
        attaching = false
        scope.launch {
            val r = vm.newReport(g.id)
            val n = PhotoLibrary.attach(ctx, r.id, listOf(p), vm::importShot)
            vm.message = if (n == 1) "Informe «${r.title}» creado con la foto" else "Se creó el informe «${r.title}», pero no se pudo agregar la foto"
            onClose()
            vm.go(Screen.Report(r.id))
        }
    })
}
