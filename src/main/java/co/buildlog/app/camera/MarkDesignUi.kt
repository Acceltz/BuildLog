package co.buildlog.app.camera

import co.buildlog.app.*
import co.buildlog.app.ui.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Lee las opciones del momento y guarda lo nuevo de la marca ([MarkDesign]) en ellas. */
private fun design(vm: MainVm) = MarkDesign.of(vm.settings.markDesign)
private fun setDesign(vm: MainVm, f: (MarkDesign) -> MarkDesign) = vm.updateSettings(vm.settings.copy(markDesign = f(design(vm)).encode()))

@Composable private fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))

/** Foto de muestra (cielo, edificios y calle) para ver la marca sin tomar una foto. */
private fun DrawScope.samplePhoto() {
    drawRect(Brush.verticalGradient(listOf(Color(0xFF6FA8DC), Color(0xFFBFD9EF)), 0f, size.height * 0.55f), size = size.copy(height = size.height * 0.55f))
    drawRect(Color(0xFF9E9E9E), Offset(0f, size.height * 0.55f), size.copy(height = size.height * 0.45f))
    listOf(0.05f to 0.25f, 0.3f to 0.12f, 0.55f to 0.3f, 0.78f to 0.18f).forEach { (x, top) ->
        drawRect(Color(0xFF8D6E63), Offset(size.width * x, size.height * top), androidx.compose.ui.geometry.Size(size.width * 0.18f, size.height * (0.55f - top)))
    }
}

/** Minimapa de muestra (manzanas, una calle, un río y el punto), dibujado aquí: sin internet. */
private fun sampleMap(): android.graphics.Bitmap {
    val b = android.graphics.Bitmap.createBitmap(160, 160, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(b)
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    c.drawColor(0xFFEDE8DC.toInt())
    p.color = 0xFFCDE6C3.toInt(); c.drawRect(10f, 96f, 70f, 150f, p)
    p.color = 0xFFAAD3DF.toInt(); p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = 14f
    c.drawPath(android.graphics.Path().apply { moveTo(0f, 30f); cubicTo(60f, 10f, 90f, 60f, 160f, 40f) }, p)
    p.color = 0xFFFFFFFF.toInt(); p.strokeWidth = 10f
    c.drawLine(0f, 120f, 160f, 70f, p); c.drawLine(100f, 0f, 115f, 160f, p)
    p.style = android.graphics.Paint.Style.FILL; p.color = 0xFFE53935.toInt(); c.drawCircle(80f, 88f, 9f, p)
    return b
}

/** Datos de ejemplo de una foto y de su informe. */
private val SAMPLE = ItemE(reportId = 0, position = 0, type = "photo", title = "Muro de contención", note = "Fisura en la junta", station = "K0+120",
    lat = 4.60971, lon = -74.08175, alt = 2640.0, heading = 45.0, address = "Cra. 7 #24-89, Bogotá", seq = 42, acc = 4.0)
private val SAMPLE_ABOUT = Stamp.About("Informe semanal", listOf("SST"), "Ana Gómez", "Interventoría SAS")
private const val SAMPLE_GROUP = "Obra Cra 9"

/** Las líneas de la marca con las opciones de hoy y datos de ejemplo (con el minimapa de muestra si la marca lo lleva). */
@Composable
private fun sampleLines(vm: MainVm): List<String> {
    val s = vm.settings
    val now = remember { System.currentTimeMillis() }
    val map = remember { sampleMap() }
    return Stamp.lines(now, SAMPLE, SAMPLE_GROUP, s, SAMPLE_ABOUT, 3).also { if (design(vm).map) (it as? MarkLines)?.map = map }
}

/**
 * Lo que la cámara de BuildLog pone en la marca ahora: la foto en borrador (descripción, abscisa, nota, ubicación, dirección,
 * consecutivo), el proyecto, el informe, el número y el minimapa. La vista previa de «Configuración › Cámara y marca» lo usa para
 * verse con los datos reales (pedido 3 del dueño); lo pone la cámara cada vez que dibuja la marca. Nulo si no se ha abierto.
 */
object MarkLive {
    class Now(val item: ItemE, val group: String, val report: ReportE?, val number: Int, val map: android.graphics.Bitmap?)
    @Volatile var now: Now? = null
}

/**
 * Vista de la marca como saldrá, sobre una foto de muestra: con lo que tiene la cámara (a dónde van las fotos y los datos de la
 * foto, [MarkLive]); lo que aún no tiene sale de ejemplo, para que se vea cada línea prendida. Tocarla la acerca a la marca para
 * leerla (y otra vez la muestra entera).
 */
@Composable
fun MarkPreview(vm: MainVm, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val s = vm.settings
    val live = remember { MarkLive.now }
    val logo = remember(s.markLogo) { runCatching { Stamp.logo(ctx, s) }.getOrNull() }
    val about = remember(live?.report, s.markPerson, s.markCompany) { live?.let { runCatching { Stamp.about(ctx, s, it.report) }.getOrNull() } }
    val lines = if (live == null) sampleLines(vm) else {
        val now = remember { System.currentTimeMillis() }
        val mapSample = remember { sampleMap() }
        val i = live.item; val x = SAMPLE; val a = about ?: SAMPLE_ABOUT
        val item = i.copy(title = i.title.ifBlank { x.title }, station = i.station.ifBlank { x.station }, note = i.note.ifBlank { x.note },
            lat = i.lat ?: x.lat, lon = i.lon ?: x.lon, alt = i.alt ?: x.alt, heading = i.heading ?: x.heading,
            address = i.address.ifBlank { x.address }, acc = i.acc ?: x.acc, seq = if (i.seq > 0) i.seq else x.seq)
        val about2 = Stamp.About(a.report.ifBlank { SAMPLE_ABOUT.report }, a.tags.ifEmpty { SAMPLE_ABOUT.tags },
            a.person.ifBlank { SAMPLE_ABOUT.person }, a.company.ifBlank { SAMPLE_ABOUT.company })
        Stamp.lines(now, item, live.group.ifBlank { SAMPLE_GROUP }, s, about2, live.number.takeIf { it > 0 } ?: 3)
            .also { if (design(vm).map) (it as? MarkLines)?.map = live.map ?: mapSample }
    }
    val st = Stamp.style(s, logo)
    var close by rememberSaveable { mutableStateOf(false) }
    Canvas(modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(8.dp))
        .clickable(onClickLabel = if (close) "Ver la foto entera" else "Acercar la marca para leerla") { close = !close }
        .semantics { contentDescription = "Vista previa de la marca" }) {
        if (!s.stamp) { samplePhoto(); return@Canvas }
        val pic = android.graphics.Picture()
        val pc = pic.beginRecording(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
        val at = Stamp.draw(pc, lines, 0f, 0f, size.width, size.height, st)
        pic.endRecording()
        // De cerca: la marca llena el cuadro (hasta 3 veces), centrada.
        val k = if (close && at != null) minOf(size.width * 0.94f / at.width(), size.height * 0.94f / at.height(), 3f).coerceAtLeast(1f) else 1f
        // Centrada en la marca, pero sin salirse de la foto (si no, al lado queda un hueco en blanco).
        val cx = (at?.centerX() ?: 0f).coerceIn(size.width / (2 * k), size.width - size.width / (2 * k))
        val cy = (at?.centerY() ?: 0f).coerceIn(size.height / (2 * k), size.height - size.height / (2 * k))
        // La foto de muestra se acerca con la marca, para verla sobre ella.
        withTransform({ if (k > 1f) { translate(size.width / 2f - cx, size.height / 2f - cy); scale(k, k, Offset(cx, cy)) } }) {
            samplePhoto()
            drawIntoCanvas { it.nativeCanvas.drawPicture(pic) }
        }
    }
    Text(when {
        !s.stamp -> "La marca está apagada: las fotos salen sin ella."
        live == null -> "Con datos de ejemplo. Toca la muestra para acercar la marca."
        else -> "Con lo que tiene la cámara; lo que aún no tiene sale de ejemplo. Toca la muestra para acercar la marca."
    }, style = MaterialTheme.typography.bodySmall)
}

/**
 * La galería de estilos: un dibujo de cada uno (la foto de muestra con la marca de ese estilo, dibujada con Stamp.draw, con lo
 * que lleva la marca hoy y datos de ejemplo) y su nombre. Elegir uno lo aplica en vivo y no cierra nada: se pasa de uno a otro
 * para comparar (pedido 3 del dueño). La misma en la página «Cámara y marca» (en filas) y en la franja de la cámara ([row]: en
 * una fila que se corre de lado). Si la marca tenía algo propio al abrir (colores de antes de los estilos), primero va «Tu
 * diseño», para volver a ella. [portrait]: fotos paradas. [turnOn]: elegir uno prende la marca.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StylePicker(vm: MainVm, row: Boolean = false, portrait: Boolean = false, turnOn: Boolean = false) {
    val ctx = LocalContext.current
    val s = vm.settings
    val own = remember { if (MarkStyles.exact(vm.settings) == null) MarkStyles.from(vm.settings) else null }
    val list = if (own != null) listOf(own) + MarkStyles.ALL else MarkStyles.ALL
    val on = MarkStyles.exact(s)?.key ?: own?.takeIf { MarkStyles.from(s) == it }?.key
    val logo = remember(s.markLogo) { runCatching { Stamp.logo(ctx, s) }.getOrNull() }
    val lines = sampleLines(vm)
    val sel = MaterialTheme.colorScheme.primary
    val line = MaterialTheme.colorScheme.outline
    // La foto de muestra mide esto (como una de 1200 × 900): la marca sale con sus proporciones aunque el dibujo sea chico.
    val pw = if (portrait) 900f else 1200f; val ph = if (portrait) 1200f else 900f
    @Composable fun Thumb(style: MarkStyle, w: Dp) {
        val picked = style.key == on
        val st = remember(s, style, logo) { Stamp.style(MarkStyles.apply(s, style), logo) }
        val name = if (style.key == MarkStyles.OWN) "Tu diseño" else style.name
        Column(Modifier.width(w).clip(RoundedCornerShape(10.dp))
            .selectable(picked, role = Role.RadioButton) {
                val now = MarkStyles.apply(vm.settings, style)
                vm.updateSettings(if (turnOn) now.copy(stamp = true) else now)
            }
            .semantics(mergeDescendants = true) { contentDescription = "Estilo $name" }.padding(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                Canvas(Modifier.fillMaxWidth().aspectRatio(pw / ph).clip(RoundedCornerShape(8.dp))
                    .border(if (picked) 3.dp else 1.dp, if (picked) sel else line, RoundedCornerShape(8.dp))) {
                    samplePhoto()
                    drawIntoCanvas { c ->
                        val nc = c.nativeCanvas
                        nc.save(); nc.scale(size.width / pw, size.height / ph)
                        Stamp.draw(nc, lines, 0f, 0f, pw, ph, st)
                        nc.restore()
                    }
                }
                if (picked) Icon(Icons.Default.CheckCircle, null, Modifier.align(Alignment.TopEnd).padding(3.dp).size(18.dp).background(Color.White, CircleShape), tint = sel)
            }
            Text(name, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2, minLines = 2,
                color = if (row) Color.White else Color.Unspecified, modifier = Modifier.padding(top = 2.dp))
        }
    }
    if (row) {
        val state = rememberLazyListState((list.indexOfFirst { it.key == on } - 1).coerceAtLeast(0))
        LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.key }) { Thumb(it, if (portrait) 72.dp else 92.dp) }
        }
    } else BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = maxOf(3, (maxWidth / 112.dp).toInt())
        val w = (maxWidth - 8.dp * (cols - 1)) / cols - 1.dp // un poco menos: si no, el redondeo pasa la última a otra fila
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            list.forEach { Thumb(it, w) }
        }
    }
    if (own != null && !row) Text("«Tu diseño» es la marca como estaba (se parece a «${MarkStyles.nearest(own.let { o -> MarkStyles.apply(s, o) }).name}»): " +
        "queda así hasta que se elija un estilo.", style = MaterialTheme.typography.bodySmall)
}

/**
 * La franja de la cámara para la marca: prenderla o apagarla y la misma galería de estilos ([StylePicker]); elegir uno lo aplica
 * en vivo y la franja sigue abierta, para pasar de uno a otro. Se cierra con la X, con «atrás» o tocando la imagen. «Más
 * opciones» ([onMore]) lleva a la parte de la marca de «Cámara y marca». Va sobre la imagen, sin tapar los botones.
 */
@Composable
fun MarkStrip(vm: MainVm, portrait: Boolean, modifier: Modifier, onMore: () -> Unit, onClose: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.75f)).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.toggleable(vm.settings.stamp, role = Role.Switch) { on -> vm.updateSettings(vm.settings.copy(stamp = on)) }
                .padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Marca", color = Color.White, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(end = 8.dp))
                Switch(vm.settings.stamp, null)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onMore) { Text("Más opciones", color = Amber) }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Cerrar los estilos de la marca", tint = Color.White) }
        }
        StylePicker(vm, row = true, portrait = portrait, turnOn = true)
    }
}

/** «Volver la marca a su lugar», si se movió con el dedo en la cámara. */
@Composable
fun MarkMovedReset(vm: MainVm) {
    val d = design(vm)
    if (d.ox != 0f || d.oy != 0f) TextButton(onClick = { setDesign(vm) { it.copy(ox = 0f, oy = 0f) } }) { Text("Volver la marca a su posición (se movió con el dedo)") }
}

/** Las 9 posiciones como en la foto. */
@Composable
fun PosGrid(sel: String, onPick: (String) -> Unit) {
    Column(Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (v in "TMB") Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (h in "LCR") {
                val k = "$v$h"
                Box(Modifier.size(width = 44.dp, height = 32.dp).clip(RoundedCornerShape(4.dp))
                    .background(if (sel == k) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant).clickable { onPick(k) })
            }
        }
    }
}

/** La hora: de 24 o de 12. La fecha sale siempre día/mes/año (los demás formatos, segundos, día y zona se quitaron). */
@Composable
fun MarkClockOption(vm: MainVm) {
    val d = design(vm)
    val now = remember { System.currentTimeMillis() }
    Label("Hora")
    Chips(listOf("" to "24 horas", "12" to "12 horas (a. m. / p. m.)"), if (d.clock == "12") "12" else "") { v -> setDesign(vm) { it.copy(clock = v) } }
    Text("Así sale: " + MarkText.date(now, PdfSettings().markDateFmt, d).full, style = MaterialTheme.typography.bodySmall)
}

/** Coordenadas (decimales o grados), precisión y sistema del Este/Norte. El minimapa se prende en «Qué lleva». */
@Composable
fun MarkPlaceOptions(vm: MainVm) {
    val d = design(vm)
    Label("Coordenadas GPS")
    Chips(listOf("D" to "Decimales (4.609710, -74.081750)", "G" to "Grados, minutos, segundos"), if (d.dms) "G" else "D") { v -> setDesign(vm) { it.copy(dms = v == "G") } }
    Sw("Con la precisión del GPS (± metros)", d.acc) { v -> setDesign(vm) { it.copy(acc = v) } }
    Label("Este y Norte (línea «Este y Norte»)")
    Chips(co.buildlog.app.sketch.Proj.ALL.map { it.epsg.toString() to it.short }, d.crs.toString()) { v -> setDesign(vm) { it.copy(crs = v.toInt()) } }
}

/** Prender o apagar el minimapa en la marca (va con «Qué lleva»: igual en todos los estilos). */
@Composable
fun MarkMapSwitch(vm: MainVm) {
    val d = design(vm)
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(d.map, { v -> setDesign(vm) { it.copy(map = v) } })
        Text("Minimapa del lugar (aparte, en su esquina)", Modifier.weight(1f).clickable { setDesign(vm) { it.copy(map = !it.map) } })
    }
    // Etapa 7: la rosa de los vientos, girada con el rumbo de la foto; como el minimapa, va aparte de la marca.
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(d.rose, { v -> setDesign(vm) { it.copy(rose = v) } })
        Text("Rosa de los vientos (con el rumbo de la foto)", Modifier.weight(1f).clickable { setDesign(vm) { it.copy(rose = !it.rose) } })
    }
    if (d.map) Text("El mapa (de OpenStreetMap, servido por OpenFreeMap) se pide con internet al usar la cámara, o sale de las zonas de " +
        "«Mapas sin internet»; sin internet ni zona descargada la foto sale sin minimapa.", style = MaterialTheme.typography.bodySmall)
}

/** Numeración: consecutivo del proyecto (de SelloCam) o el número en el informe. */
@Composable
fun MarkNumberOptions(vm: MainVm) {
    val s = vm.settings
    val d = design(vm)
    Label("Número (línea «Número» de arriba)")
    Chips(listOf("R" to "Número en el informe («${s.label()} 3»)", "S" to "Consecutivo del proyecto («Nº 42»)"), if (d.numSeq) "S" else "R") { v ->
        setDesign(vm) { it.copy(numSeq = v == "S") }
    }
    if (d.numSeq) {
        TextBox(d.numPrefix, { v -> setDesign(vm) { it.copy(numPrefix = v) } }, "Antes del número", 12, placeholder = "Nº")
        Chips((1..6).map { it.toString() to "1".padStart(it, '0') }, d.numDigits.toString()) { v -> setDesign(vm) { it.copy(numDigits = v.toInt()) } }
        Text("Cada proyecto lleva su propio consecutivo, que se toma al disparar (fotos y videos) y no se repite. El siguiente número se " +
            "cambia tocando la fila del proyecto, arriba en la cámara.", style = MaterialTheme.typography.bodySmall)
    }
}
