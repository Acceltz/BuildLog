package co.buildlog.app.sketch

import co.buildlog.app.*
import co.buildlog.app.ui.collectAsStateCompat
import co.buildlog.app.ui.photoBitmap
import co.buildlog.app.map.MapPins
import co.buildlog.app.map.Pin
import co.buildlog.app.photos.DcimNames
import co.buildlog.app.photos.PhotoLibrary
import co.buildlog.app.photos.PhotoViewer
import co.buildlog.app.photos.ShotE
import co.buildlog.app.photos.photoDetails
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Las fotos con GPS que ya existen (las de los informes y las de DCIM/BuildLog): los puntos y las fotos de DCIM (para verlas). */
class SiteData(val pins: List<Pin>, val shots: List<ShotE>, val items: List<ItemE> = emptyList())

/** Qué fotos se ven en el esquema (tarea 1.10). Sin Android: se prueba en el PC. */
object SitePins {
    /**
     * Las fotos que caen dentro de [area] (metros de [crs]), con su punto en el esquema: primero las más cercanas al centro,
     * hasta [max] (para no llenar la pantalla).
     */
    fun inArea(pins: List<Pin>, crs: Crs, area: Box, max: Int = 150): List<Pair<Pin, P>> {
        val c = area.center
        return pins.map { p -> Proj.forward(crs, p.lat, p.lon).let { e -> p to P(e[0], e[1]) } }
            .filter { (_, q) -> q.x in area.x0..area.x1 && q.y in area.y0..area.y1 }
            .sortedBy { (_, q) -> hypot(q.x - c.x, q.y - c.y) }
            .take(max)
    }
}

/**
 * Las fotos con GPS (como en el modo Mapa, [MapPins]). Solo se leen: el esquema no cambia ninguna foto. Nulo mientras se leen;
 * con [enabled] falso no se leen todavía (no gastar si no se piden).
 */
@Composable
fun rememberSitePhotos(vm: MainVm, enabled: Boolean): SiteData? {
    val ctx = LocalContext.current
    // Las fotos de los informes, solo si se piden (etapa 3).
    val items = if (enabled) co.buildlog.app.ui.rememberDb { photoItems() } else null
    val reports = vm.reports.collectAsStateCompat()
    val groups = vm.groups.collectAsStateCompat()
    var shots by remember { mutableStateOf<List<ShotE>?>(null) }
    LaunchedEffect(enabled) {
        if (enabled && shots == null) shots = withContext(Dispatchers.IO) { runCatching { PhotoLibrary.forMap(ctx) }.getOrDefault(emptyList()) }
    }
    return remember(items, reports, groups, shots) {
        val its = items ?: return@remember null
        shots?.let { SiteData(MapPins.pins(its, reports, groups, it, emptyMap()), it, its) }
    }
}

/**
 * «Fotos del sitio» sobre el dibujo: un punto naranja con cámara por foto, en su ubicación. Tocar uno muestra las fotos de ahí
 * (las que están a menos de un dedo) y tocar una la abre para verla, sin cambiarla.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SitePhotosLayer(ed: Ed, vm: MainVm, data: SiteData) {
    val density = LocalDensity.current
    val v = ed.view
    val sz = ed.size
    // Lo que se ve en la pantalla, en metros del esquema.
    val area = remember(v, sz) {
        val w = sz.width.toFloat(); val h = sz.height.toFloat()
        val ps = listOf(v.world(0f, 0f), v.world(w, 0f), v.world(w, h), v.world(0f, h))
        Box(ps.minOf { it.x }, ps.minOf { it.y }, ps.maxOf { it.x }, ps.maxOf { it.y })
    }
    val crs = ed.sk.crs
    val shown = remember(data, area, crs) { SitePins.inArea(data.pins, crs, area) }
    var picked by remember { mutableStateOf<List<Pin>>(emptyList()) }
    var open by remember { mutableStateOf<Pin?>(null) }
    val r = 14.dp
    val rPx = with(density) { r.toPx() }
    for ((p, q) in shown) {
        val x = v.sx(q); val y = v.sy(q)
        androidx.compose.foundation.layout.Box(Modifier.offset { IntOffset((x - rPx).roundToInt(), (y - rPx).roundToInt()) }.size(r * 2)
            .background(Color(0xFFEF6C00), CircleShape).border(2.dp, Color.White, CircleShape)
            .clickable {
                // Las fotos de ese mismo sitio (a menos de un dedo).
                val near = shown.filter { (_, o) -> hypot((v.sx(o) - x).toDouble(), (v.sy(o) - y).toDouble()) < rPx * 1.6 }.map { it.first }
                if (near.size <= 1) open = p else picked = near
            }, contentAlignment = Alignment.Center) {
            SketchGlyph("photos", Modifier.size(16.dp), Color.White)
        }
    }
    val items = data.items
    if (picked.isNotEmpty()) ModalBottomSheet(onDismissRequest = { picked = emptyList() }) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            item { Text("${picked.size} fotos aquí", style = MaterialTheme.typography.titleMedium) }
            items(picked.sortedByDescending { it.takenAt }, key = { it.key }) { p ->
                PhotoRow(p, items.firstOrNull { it.id == p.itemId }) { open = p }
            }
        }
    }
    open?.let { p ->
        val item = items.firstOrNull { it.id == p.itemId }
        val shot = data.shots.firstOrNull { it.uri == p.uri }
        when {
            item != null -> ItemPhotoDialog(item, p) { open = null }
            shot != null -> PhotoViewer(DcimNames.Photo(shot.uri, shot.name, shot.folder, shot.takenAt, true, null, shot),
                photoDetails(shot, p.project, p.report, vm.settings), { open = null }, null)
            else -> LaunchedEffect(p) { open = null }
        }
    }
}

/** Una foto de un informe, solo para verla: la foto, su descripción, su abscisa, el informe y la fecha. */
@Composable
private fun ItemPhotoDialog(item: ItemE, p: Pin, onClose: () -> Unit) {
    val b = photoBitmap(item, 1600)
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("Cerrar") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (b != null) Image(b.asImageBitmap(), item.title.ifBlank { "Foto" }, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
                else androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                if (item.title.isNotBlank()) Text(item.title, style = MaterialTheme.typography.bodyLarge)
                if (item.station.isNotBlank()) Text(item.station, style = MaterialTheme.typography.bodyMedium)
                Text(listOfNotNull(p.report, p.project.ifBlank { null }, if (p.takenAt > 0) Fmt.short(p.takenAt) else null).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        })
}
