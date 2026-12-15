package co.buildlog.app.camera

import co.buildlog.app.*
import co.buildlog.app.ui.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable private fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
@Composable private fun Help(t: String) = Text(t, style = MaterialTheme.typography.bodySmall)

fun aspectName(a: String) = when (a) { "16:9" -> "16:9"; "1:1" -> "Cuadrada 1:1"; "FULL" -> "Pantalla completa"; else -> "4:3 (todo el sensor)" }

/**
 * La parte «Cámara» de Configuración › Cámara y marca (también con el engranaje de la cámara): formato, UHD, tocar para tomar,
 * brújula y el sonido del video. Lo demás que trajo SelloCam se quitó por ser de poco uso (pedido 5 del dueño, ver
 * las pruebas de estilos de la marca): resolución (siempre la más alta), balance de blancos (automático), sonido del obturador (el
 * del teléfono), espejo de la frontal (sin espejo), patrón del nombre (el de siempre) y la calidad del video (se elige en la
 * cámara). La dirección se arma aquí ([AddressParts]).
 */
@Composable
fun CameraSettings(vm: MainVm) {
    val ctx = LocalContext.current
    var o by remember { mutableStateOf(CamPrefs.load(ctx)) }
    fun set(n: CamOpts) { o = n; CamPrefs.save(ctx, n) }

    Label("Formato de la foto")
    Chips(CamOpts.ASPECTS.map { it to aspectName(it) }, o.aspect) { set(o.copy(aspect = it)) }
    Help("Pantalla completa y cuadrada recortan la foto a lo que se ve en la pantalla; 4:3 guarda todo lo que ve el sensor.")
    Sw("UHD: todo el sensor (50 MP o más, si el lente lo tiene)", o.uhd) { set(o.copy(uhd = it)) }
    Help("Las fotos UHD tardan un poco más y pesan varias veces más. En la cámara sale el botón UHD solo en los lentes que lo tienen.")
    if (o.uhdBlocked.isNotEmpty()) TextButton(onClick = { set(o.copy(uhdBlocked = emptySet())) }) { Text("Volver a probar UHD en los lentes donde falló") }
    Sw("Tocar la imagen para tomar la foto", o.touchShoot) { set(o.copy(touchShoot = it)) }
    Sw("Brújula en la pantalla", o.compass) { set(o.copy(compass = it)) }
    Sw("Grabar el sonido en los videos", o.audio) { set(o.copy(audio = it)) }
    Help("El video sale con la marca pegada (la hora avanza cada segundo) y se guarda en DCIM/BuildLog/<proyecto>, como las fotos. " +
        "La calidad se elige en la cámara.")
}

/** La dirección de la marca: completa o por partes (calle, barrio, ciudad, país). */
@Composable
fun AddressParts() {
    val ctx = LocalContext.current
    Label("Dirección en la marca")
    var parts by remember { mutableStateOf(CamPrefs.addressParts(ctx)) }
    fun setParts(v: String) { parts = v; CamPrefs.setAddressParts(ctx, v) }
    Chips(listOf("" to "Completa", "P" to "Por partes"), if (parts.isEmpty()) "" else "P") { setParts(if (it.isEmpty()) "" else "street,hood,city") }
    if (parts.isNotEmpty()) {
        val on = parts.split(',').filter { it.isNotEmpty() }.toSet()
        listOf("street" to "Calle y número", "hood" to "Barrio", "city" to "Ciudad", "country" to "País").forEach { (k, l) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(k in on, { v -> setParts((if (v) on + k else on - k).ifEmpty { setOf("city") }.joinToString(",")) })
                Text(l)
            }
        }
    }
    Help("Se usa en las fotos que se tomen desde ahora (la dirección se guarda con cada foto).")
}

/**
 * «Pantalla de la cámara» (0.19.0): una forma lista (todo, sencilla, solo el obturador y la marca) o a mano: qué se ve, el orden de
 * los botones de arriba y de qué lado va la última foto. Con un dibujo de cómo queda. Se aplica al volver a la cámara.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CamLayoutPart() {
    val ctx = LocalContext.current
    var l by remember { mutableStateOf(CamLayout.load(ctx)) }
    fun set(n: CamLayout) { l = n; CamLayout.save(ctx, n) }
    Help("El obturador, el engranaje de las opciones y «Listo» (al tomar fotos para un informe) siempre se ven.")
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) { LayoutSketch(l, Modifier) }
    Label("Forma")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (p in CamLayout.Preset.entries) FilterChip(l.preset == p, onClick = { set(l.copy(hidden = p.hidden)) }, label = { Text(p.label) })
        if (l.preset == null) FilterChip(true, onClick = {}, label = { Text("Propia") })
    }
    Label("Qué se ve")
    for (it in CamLayout.ITEMS) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(it.label)
                if (it.help.isNotEmpty()) Text(it.help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(l.shows(it.key), { v -> set(l.copy(hidden = if (v) l.hidden - it.key else l.hidden + it.key)) })
        }
    }
    Label("Orden de los botones de arriba")
    val names = CamLayout.ITEMS.associate { it.key to it.label }
    l.top.forEachIndexed { i, k ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}. ${names[k] ?: k}" + if (!l.shows(k)) " (oculto)" else "", Modifier.weight(1f),
                color = if (l.shows(k)) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
            TextButton(onClick = { set(l.moved(k, -1)) }, enabled = i > 0) { Text("▲") }
            TextButton(onClick = { set(l.moved(k, 1)) }, enabled = i < l.top.size - 1) { Text("▼") }
        }
    }
    Help("El engranaje va siempre al final.")
    Sw("Última foto a la derecha y cambiar de cámara a la izquierda", l.swap) { set(l.copy(swap = it)) }
    if (l != CamLayout()) TextButton(onClick = { set(CamLayout()) }) { Text("Volver a la de fábrica") }
}

/** Un dibujo sencillo de la pantalla de la cámara con lo que se ve. */
@Composable
private fun LayoutSketch(l: CamLayout, modifier: Modifier) {
    val short = mapOf(CamLayout.FLASH to "⚡", CamLayout.TIMER to "⏱", CamLayout.GRID to "#", CamLayout.FORMAT to "4:3", CamLayout.UHD to "UHD",
        CamLayout.STYLES to "🎨")
    val fg = androidx.compose.ui.graphics.Color.White
    val chip = Modifier.background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.18f), androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
        .padding(horizontal = 4.dp, vertical = 1.dp)
    @Composable fun T(t: String, m: Modifier = chip) = Text(t, m, color = fg, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    Box(modifier.size(170.dp, 300.dp).background(androidx.compose.ui.graphics.Color(0xFF37474F), androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).padding(8.dp)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (k in l.top) if (l.shows(k)) T(short[k] ?: k)
                T("⚙")
            }
            if (l.shows(CamLayout.TARGET)) T("Proyecto · informe", Modifier.padding(top = 4.dp).align(Alignment.CenterHorizontally).then(chip))
            if (l.shows(CamLayout.HINT)) T("3 fotos van a…", Modifier.padding(top = 2.dp).align(Alignment.CenterHorizontally))
            Spacer(Modifier.weight(1f))
            if (l.shows(CamLayout.STAMP)) Column(Modifier.padding(bottom = 6.dp).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f)).padding(3.dp)) {
                T("14/12/2026 09:41", Modifier); T("Marca de la foto", Modifier)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)) {
                if (l.shows(CamLayout.MARK)) T("Marca"); if (l.shows(CamLayout.GPS)) T("GPS"); if (l.shows(CamLayout.DATA)) T("Datos")
            }
            if (l.shows(CamLayout.LENSES)) T(".6  1x  2", Modifier.padding(top = 3.dp).align(Alignment.CenterHorizontally).then(chip))
            if (l.shows(CamLayout.MODE_SWITCH)) T("FOTO  VIDEO", Modifier.padding(top = 3.dp).align(Alignment.CenterHorizontally))
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                val left = if (l.swap) CamLayout.SWITCH else CamLayout.THUMB
                val right = if (l.swap) CamLayout.THUMB else CamLayout.SWITCH
                @Composable fun Side(k: String) = if (l.shows(k)) T(if (k == CamLayout.THUMB) "▣" else "⟲") else Spacer(Modifier.width(16.dp))
                Side(left)
                Box(Modifier.size(30.dp).border(3.dp, fg, androidx.compose.foundation.shape.CircleShape))
                Side(right)
            }
        }
    }
}
