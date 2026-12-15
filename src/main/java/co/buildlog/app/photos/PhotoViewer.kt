package co.buildlog.app.photos

import co.buildlog.app.*
import co.buildlog.app.ui.*
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Miniatura recortada de una foto de DCIM/BuildLog. */
@Composable
fun DcimThumb(uri: String, modifier: Modifier) {
    val ctx = LocalContext.current
    val b by produceState(Img.cachedThumb(uri), uri) { if (value == null) value = withContext(Img.decoder) { Img.thumb(ctx, uri) } }
    b?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop) } ?: Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
}

/** Comparte fotos de DCIM/BuildLog con otra app (WhatsApp, correo…). */
fun sharePhotos(c: Context, uris: List<Uri>) {
    if (uris.isEmpty()) return
    val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    // Fotos, videos o de los dos (los videos de la cámara también están en «Fotos»).
    i.type = uris.map { c.contentResolver.getType(it) ?: "image/jpeg" }.distinct().singleOrNull() ?: "*/*"
    i.clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    c.startActivity(Intent.createChooser(i, "Compartir fotos").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Lo que se sabe de una foto, para leer: fecha, proyecto, informe, descripción, abscisa, nota, dirección, GPS, altitud y rumbo. */
fun photoDetails(s: ShotE, project: String, report: String?, settings: PdfSettings): List<Pair<String, String>> = listOfNotNull(
    "Fecha" to Fmt.long(s.takenAt),
    "Proyecto" to project,
    report?.let { "En el informe" to it },
    s.title.takeIf { it.isNotBlank() }?.let { "Descripción" to it },
    s.station.takeIf { it.isNotBlank() }?.let { settings.stationLbl() to it },
    s.note.takeIf { it.isNotBlank() }?.let { "Nota" to it },
    s.address.takeIf { it.isNotBlank() }?.let { "Dirección" to it },
    if (s.lat != null && s.lon != null) "GPS" to Geo.fmt(s.lat, s.lon) else null,
    s.alt?.let { "Altitud" to Stamp.altitude(it) },
    s.heading?.let { "Rumbo" to Stamp.bearing(it) },
    "Archivo" to "DCIM/BuildLog/${s.folder}/${s.name}",
)

/** Abre un video de DCIM/BuildLog con el reproductor del teléfono. */
fun playVideo(c: Context, uri: String) {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try { c.startActivity(i) } catch (e: Exception) { android.widget.Toast.makeText(c, "No hay una app para ver videos en este teléfono", android.widget.Toast.LENGTH_LONG).show() }
}

/**
 * Una foto de DCIM/BuildLog en grande (o su copia con marca), con sus datos. [onEdit] nulo = sin «Editar datos». [links]: lo que
 * la une con informes, esquemas y el mapa (etapa 2, [LinkedPhotoViewer]); nulo = nada de eso.
 */
@Composable
fun PhotoViewer(p: DcimNames.Photo, details: List<Pair<String, String>>, onClose: () -> Unit, onEdit: (() -> Unit)?, links: PhotoLinks? = null) {
    val ctx = LocalContext.current
    var marked by remember { mutableStateOf(false) }
    val uri = if (marked) p.twin?.uri ?: p.uri else p.uri
    val big by produceState<Bitmap?>(null, uri) { value = withContext(Dispatchers.IO) { large(ctx, Uri.parse(uri)) } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    big?.let { Image(it.asImageBitmap(), p.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: CircularProgressIndicator()
                }
                Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    details.forEach { (k, v) -> Text("$k: $v", style = MaterialTheme.typography.bodySmall) }
                    links?.sketches?.forEach { (t, open) ->
                        if (open != null) Text(t, Modifier.clickable(onClick = open), style = MaterialTheme.typography.bodySmall, color = Color(0xFF90CAF9))
                        else Text(t, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    }
                }
                if (links != null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    links.onReport?.let { TextButton(onClick = it) { Text("Al informe") } }
                    links.onSketch?.let { TextButton(onClick = it) { Text("Plano aquí") } }
                    links.onMap?.let { TextButton(onClick = it) { Text("Ver en el mapa") } }
                }
                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (p.twin != null) FilterChip(marked, { marked = !marked }, { Text("Con marca") })
                    Spacer(Modifier.weight(1f))
                    if (onEdit != null) TextButton(onClick = onEdit) { Text("Editar datos") }
                    TextButton(onClick = { sharePhotos(ctx, listOf(Uri.parse(uri))) }) { Text("Compartir") }
                    TextButton(onClick = onClose) { Text("Cerrar") }
                }
            }
        }
    }
}

/** La foto derecha, de máximo unos 2000 px por lado (para verla en pantalla sin llenar la memoria). */
private fun large(c: Context, u: Uri): Bitmap? = try {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    c.contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, o) }
    var s = 1
    while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 2000) s *= 2
    c.contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
        ?.let { b -> Img.upright(b, Img.orientation(c, u)).also { if (it !== b) b.recycle() } }
} catch (e: Throwable) { null }
