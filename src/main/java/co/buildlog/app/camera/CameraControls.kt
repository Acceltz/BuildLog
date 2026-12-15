package co.buildlog.app.camera

import co.buildlog.app.*
import co.buildlog.app.photos.*
import co.buildlog.app.ui.*
import android.graphics.Bitmap
import android.location.Location
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/* Lo de BuildLog dentro de la pantalla de SelloCam (CameraScreen.kt), con el aspecto de los chips de SelloCam (SelloCamUi.kt):
   a dónde van las fotos («Cambiar»), «Listo», los datos de la foto, el botón de los modos, la barra de zoom y opciones rápidas. */

/** La marca movida con el dedo, en vivo ([dx], [dy] en fracciones del ancho y el alto de la foto). */
fun Stamp.Style.moved(dx: Float, dy: Float): Stamp.Style = if (dx == 0f && dy == 0f) this
    else Stamp.Style(pos, size, color, bg, bgAlpha, margin, logo, logoSize, logoAlpha,
        d.copy(ox = (d.ox + dx).coerceIn(-1f, 1f), oy = (d.oy + dy).coerceIn(-1f, 1f)))

/**
 * Solo para la marca en vivo de la cámara (decisión del dueño): la foto entera se muestra «apretada» en el espacio libre
 * [freeLo, freeHi] de un eje (entre la barra de arriba y la franja de botones de abajo, o a la izquierda de la columna del disparador),
 * así la marca nunca queda bajo un botón: arriba de la foto = arriba del espacio libre, abajo de la foto = justo encima de la franja.
 * [pos] es dónde empieza la marca en la foto, [size] lo que mide, [len] lo que mide la foto y [shown] lo que mide en la pantalla
 * (más chica si no cabe, ver [previewFit]). Devuelve dónde mostrarla. La foto, la copia con marca, el PDF y el video la llevan
 * donde dice su posición (Stamp.draw no cambia).
 *
 * Desde el pedido 3 del dueño (tras la 0.17.0) la cámara ya no la usa: la marca en vivo va en su lugar real, debajo de los
 * botones (ver las pruebas de estilos de la marca). Se deja, con sus pruebas en CamaraTest, por si se vuelve a la marca corrida.
 */
internal fun previewAt(pos: Float, size: Float, len: Float, freeLo: Float, freeHi: Float, shown: Float = size): Float = when {
    freeHi <= freeLo -> pos
    freeHi - freeLo <= shown -> freeLo
    else -> freeLo + (if (len > size) (pos / (len - size)).coerceIn(0f, 1f) else 0f) * (freeHi - freeLo - shown)
}

/** Al arrastrar la marca en vivo: cuánto se mueve en la foto por cada píxel que el dedo la mueve en el espacio libre (ver [previewAt]). */
internal fun previewScale(size: Float, len: Float, freeLo: Float, freeHi: Float, shown: Float = size): Float =
    if (freeHi - freeLo > shown && len > size) (len - size) / (freeHi - freeLo - shown) else 1f

/**
 * Solo en la vista de la cámara: si la marca ([w] × [h]) no cabe en el espacio libre (por ejemplo, una franja de lado a lado con
 * la foto acostada, que pasaría bajo la columna del disparador), se muestra más chica hasta caber; si cabe, de su tamaño.
 */
internal fun previewFit(w: Float, h: Float, freeL: Float, freeR: Float, freeT: Float, freeB: Float): Float {
    var f = 1f
    if (freeR > freeL && w > 0f) f = minOf(f, (freeR - freeL) / w)
    if (freeB > freeT && h > 0f) f = minOf(f, (freeB - freeT) / h)
    return f.coerceAtLeast(0.1f)
}

/**
 * A qué proyecto e informe van las fotos, en un chip como los de SelloCam, debajo de la barra de arriba. Se toca para cambiarlos (y el
 * consecutivo); [fixed]: abierta desde un informe, solo se ven.
 */
@Composable
internal fun TargetRow(project: String, report: String?, seq: Int, fixed: Boolean, onClick: () -> Unit) {
    val where = project.ifEmpty { DcimNames.NO_PROJECT } + " · " + (report ?: "Sin informe")
    Row(Modifier.clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.45f))
        .clickable(onClickLabel = if (fixed) "Ver a dónde van las fotos" else "Cambiar a dónde van las fotos", onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = "Fotos a: $where" + (if (seq > 0) ", número $seq" else "") }
        .padding(start = 12.dp, end = if (fixed) 12.dp else 4.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(where, Modifier.weight(1f, fill = false), color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (seq > 0) Text(" · Nº $seq", color = Color.White, fontSize = 13.sp, maxLines = 1)
        if (!fixed) {
            Text("  Cambiar", color = Amber, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Icon(Icons.Default.ArrowDropDown, null, tint = Amber, modifier = Modifier.size(20.dp))
        }
    }
}

/** «Listo» (cámara abierta desde un informe): vuelve al informe cuando terminan de llegar las fotos. */
@Composable
internal fun DoneChip(saving: Boolean, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(16.dp)).background(Amber).clickable(onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = if (saving) "Guardando las fotos; luego vuelve al informe" else "Listo: volver al informe" }
        .padding(start = 8.dp, end = 12.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Check, null, tint = Color(0xFF231A00), modifier = Modifier.size(20.dp))
        Text(if (saving) " Guardando…" else " Listo", color = Color(0xFF231A00), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * El botón «Marca» de abajo, junto a los de tomar la foto (pedido 3 del dueño): acceso directo a la parte de la marca de
 * Configuración › Cámara y marca (estilo y qué lleva, con la vista previa que se lee); «atrás» vuelve a la cámara. La paleta de
 * arriba abre solo los estilos, sin salir de la cámara. Ícono ámbar si la marca va, gris si está apagada.
 */
@Composable
internal fun MarkChip(on: Boolean, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.45f)).clickable(onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = "Marca: estilo y qué lleva" + if (on) "" else " (está apagada)" }
        .padding(start = 10.dp, end = 12.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Edit, null, tint = if (on) Amber else Color(0xFFBDBDBD), modifier = Modifier.size(18.dp))
        Text("  Marca", color = Color.White, fontSize = 13.sp, maxLines = 1)
    }
}

/** Abre los datos de la foto (descripción, abscisa, nota, con dictado); muestra lo escrito. Chip como los de SelloCam. */
@Composable
internal fun DataChip(title: String, station: String, stationLbl: String, onClick: () -> Unit) {
    val sum = listOf(station.trim(), title.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
    Row(Modifier.widthIn(max = 220.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.45f)).clickable(onClick = onClick)
        .semantics(mergeDescendants = true) {
            contentDescription = "Datos de la foto: descripción, ${stationLbl.lowercase()} y nota" + (if (sum.isEmpty()) "" else ". Ahora: $sum")
        }.padding(start = 10.dp, end = 12.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(CamIcons.EditNote, null, tint = if (sum.isEmpty()) Color.White else Amber, modifier = Modifier.size(18.dp))
        Text("  " + sum.ifEmpty { "Datos de la foto" }, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Sin lentes que elegir (frontal o un solo lente): barra de zoom, de la mínima a la máxima del teléfono, en una píldora como la de los lentes. */
@Composable
internal fun ZoomPill(lin: Float, zoom: Float, enabled: Boolean, onLin: (Float) -> Unit) {
    Row(Modifier.background(Color.Black.copy(alpha = 0.25f), RoundedCornerShape(26.dp)).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Slider(lin, onLin, Modifier.width(170.dp).height(36.dp).semantics { contentDescription = "Zoom" }, enabled = enabled)
        Text(zoomText(zoom), Modifier.widthIn(min = 36.dp).padding(start = 6.dp), color = Amber, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Elegir el proyecto y el informe (modo Foto) o solo ver el informe (cámara abierta desde un informe), y el próximo número del
 * consecutivo del proyecto. [onPick] recibe la carpeta elegida (o nula si no cambió) y el informe (0 = ninguno; nulo = igual).
 */
@Composable
internal fun TargetDialog(projects: List<DcimNames.Project>, project: String, reports: List<ReportE>, groups: List<GroupE>, report: Long,
                          allowNone: Boolean, fixed: Boolean, seqFolder: String, showSeq: Boolean,
                          onPick: (String?, Long?) -> Unit, onCancel: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var p by remember { mutableStateOf(project) }
    var r by remember { mutableLongStateOf(report) }
    var next by remember { mutableStateOf(CamSeq.peek(ctx, seqFolder).toString()) }
    val label = projects.firstOrNull { DcimNames.key(it.folder) == DcimNames.key(p) }?.label ?: p
    val open = reports.filter { !it.closed && groups.firstOrNull { g -> g.id == it.groupId }?.let { g -> DcimNames.key(g.name) == DcimNames.key(label) } == true }
        .sortedByDescending { it.createdAt }
    AlertDialog(onDismissRequest = onCancel,
        title = { Text(if (allowNone && !fixed) "¿A dónde van las fotos?" else "Fotos de este informe") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (allowNone && !fixed) {
                    Text("Proyecto (carpeta de DCIM/BuildLog)", style = MaterialTheme.typography.labelLarge)
                    projects.forEach { pr ->
                        val on = DcimNames.key(pr.folder) == DcimNames.key(p)
                        Row(Modifier.fillMaxWidth().selectable(on) { if (!on) { p = pr.folder; r = 0L } }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(on, null); Spacer(Modifier.width(8.dp)); Text(pr.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Informe (opcional)", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.fillMaxWidth().selectable(r == 0L) { r = 0L }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(r == 0L, null); Spacer(Modifier.width(8.dp)); Text("Ninguno: solo DCIM/BuildLog")
                    }
                    open.forEach { rp ->
                        Row(Modifier.fillMaxWidth().selectable(r == rp.id) { r = rp.id }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(r == rp.id, null); Spacer(Modifier.width(8.dp)); Text(rp.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (open.isEmpty()) Text("Este proyecto no tiene informes abiertos.", style = MaterialTheme.typography.bodySmall)
                    Text("Con un informe, cada foto entra también a él (como si se tomara desde el informe).", style = MaterialTheme.typography.bodySmall)
                } else Text("Las fotos van a este informe. Para cambiarlo, vuelve y abre la cámara desde otro informe o con el botón Foto de abajo.",
                    style = MaterialTheme.typography.bodyMedium)
                if (showSeq) {
                    Spacer(Modifier.height(8.dp))
                    TextBox(next, { v -> next = v.filter { it.isDigit() }.take(6) }, "Próximo número del consecutivo", 6, singleLine = true)
                    Text("El consecutivo es de cada proyecto y sale en la marca.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                next.toIntOrNull()?.takeIf { showSeq && it > 0 }?.let { CamSeq.setNext(ctx, if (DcimNames.key(p) == DcimNames.key(project)) seqFolder else p, it) }
                onPick(p.takeIf { allowNone && !fixed && DcimNames.key(it) != DcimNames.key(project) }, r.takeIf { allowNone && !fixed })
            }) { Text("Listo") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/** La ayuda que sale unos segundos al abrir la cámara (y al pasar a video): a dónde va cada foto y cuántas van. */
internal fun cameraInfo(free: Boolean, rid: Long, taken: Int, folder: String?, parent: Long, kidsAtStart: Int, before: Long, touch: Boolean, marked: Boolean,
                        tips: Boolean = true): String? {
    val dest = folder?.let { "DCIM/BuildLog/$it" }
    // Sin «Consejos» solo lo que dice cuántas van (fotos de un texto, guardadas); las frases de ayuda no.
    if (!tips && parent == 0L && taken == 0) return null
    return when {
        parent != 0L -> "Fotos del texto: ${kidsAtStart + taken} de $MAX_TEXT_PHOTOS"
        before != 0L -> "Foto de seguimiento (después): al tomarla vuelve al informe"
        taken > 0 -> "$taken ${if (taken == 1) "foto guardada" else "fotos guardadas"}" + (if (rid != 0L) " en el informe" else "") +
            (dest?.let { (if (rid != 0L) " y en " else " en ") + it } ?: "") + ". Toca la miniatura para verlas."
        free && rid == 0L -> "Cada foto se guarda limpia en $dest" + (if (marked) " y también con la marca." else ".") + " Toca la miniatura para ver las fotos."
        touch -> "Toca la imagen para tomar la foto. Deja el dedo para fijar el enfoque y la luz. La marca se mueve con el dedo."
        else -> "Cada foto se guarda en el informe al tomarla. Botones de volumen: tomar foto. La marca se mueve con el dedo."
    }
}

/** La cámara no arrancó o falló: decirlo claro y ofrecer la del teléfono. */
@Composable
internal fun CameraError(err: String, free: Boolean, granted: Boolean, onPhone: () -> Unit, onRetry: () -> Unit, modifier: Modifier) {
    Column(modifier.padding(24.dp).background(Color(0xEE202020), RoundedCornerShape(12.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("La cámara de BuildLog no está funcionando", style = MaterialTheme.typography.titleMedium)
        Text(err, style = MaterialTheme.typography.bodyMedium)
        if (!free) {
            Text("Puedes tomar esta foto con la cámara del teléfono (sin marca en vivo; la marca sale igual en el PDF). " +
                "Para usarla siempre: Configuración › Cámara y marca.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = onPhone, Modifier.fillMaxWidth()) { Text("Usar la cámara del teléfono") }
        }
        OutlinedButton(onClick = onRetry, Modifier.fillMaxWidth()) { Text(if (granted) "Reintentar" else "Dar el permiso de cámara") }
    }
}

/**
 * «Calcular con el GPS» (0.23), junto al campo de la abscisa en Datos de la foto: pone la abscisa con la ubicación de ese momento sobre
 * los ejes del proyecto del informe. No sale si el proyecto no tiene plano emitido con eje ([axes] nulo o vacío). El cálculo va fuera
 * del hilo principal; los avisos («Todavía no hay ubicación…», «Estás a más de 60 m…») salen debajo del botón.
 */
@Composable
internal fun StationGpsButton(axes: List<co.buildlog.app.sketch.ProjectAxis.Axis>?, loc: Location?, onStation: (String) -> Unit) {
    if (axes.isNullOrEmpty()) return
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    // El aviso es de ese momento: sale cuando llega la ubicación que faltaba o cuando te moviste más de 25 m (no con cada lectura del GPS).
    var at by remember { mutableStateOf<Location?>(null) }
    LaunchedEffect(loc) { if (message != null && loc != null && (at == null || at!!.distanceTo(loc) > 25f)) message = null }
    Column {
        OutlinedButton(onClick = {
            val l = loc; at = l
            scope.launch {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    co.buildlog.app.sketch.AbscisaGps.calc(axes, l?.latitude, l?.longitude)
                }
                message = r.message
                r.text?.let { onStation(Limits.cut(it, Limits.STATION)) }
            }
        }, Modifier.heightIn(min = 48.dp)) { Text("Calcular con el GPS", fontWeight = FontWeight.Bold) }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}
