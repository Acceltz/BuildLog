package co.buildlog.app.camera

import co.buildlog.app.*
import co.buildlog.app.ui.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Opciones de la marca sobre las fotos: el estilo ([MarkStylePart]) y lo que lleva ([MarkContentsPart]). Son unas solas: valen
 * para el PDF, para compartir y para la cámara. Aquí van seguidas (en las opciones del PDF); en «Cámara y marca» cada parte
 * tiene su título. [always]: muestra todo aunque la marca esté apagada.
 */
@Composable
fun MarkOptions(vm: MainVm, always: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MarkStylePart(vm, always)
        if (vm.settings.stamp || always) MarkContentsPart(vm)
    }
}

/**
 * Cómo se ve la marca: si va, la vista previa (con los datos de la cámara), la galería de estilos y dónde va en la foto. El
 * estilo trae la plantilla, los colores y el tamaño de la letra (pedido 3 del dueño: «diseño = estilos»).
 */
@Composable
fun MarkStylePart(vm: MainVm, always: Boolean = false) {
    val s = vm.settings
    fun upd(f: (PdfSettings) -> PdfSettings) = vm.updateSettings(f(vm.settings))
    @Composable fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
    Sw("Poner la marca sobre las fotos", s.stamp) { v -> upd { it.copy(stamp = v) } }
    if (!s.stamp && !always) return
    MarkPreview(vm)
    Label("Estilo")
    StylePicker(vm)
    Label("Posición en la foto")
    // Las 9 posiciones como en la foto: arriba, en medio y abajo; izquierda, centro y derecha.
    PosGrid(s.markPos) { k -> upd { it.copy(markPos = k) } }
    MarkMovedReset(vm)
}

/**
 * Lo que lleva la marca, igual en todos los estilos: las líneas que van y su orden, el logo y el minimapa (se prenden y se apagan
 * en la misma lista), el texto propio, la numeración, la hora y las coordenadas.
 */
@Composable
fun MarkContentsPart(vm: MainVm) {
    val s = vm.settings
    // Leen siempre las opciones del momento: dos toques seguidos no se pisan.
    fun upd(f: (PdfSettings) -> PdfSettings) = vm.updateSettings(f(vm.settings))
    @Composable fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
    Label("Qué lleva y en qué orden")
    val order = Stamp.order(s)
    order.forEachIndexed { i, k ->
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(Stamp.isOn(k, s), { v -> upd { Stamp.turn(k, it, v) } })
            Text(Stamp.lineName(k, s), Modifier.weight(1f).clickable { upd { Stamp.turn(k, it, !Stamp.isOn(k, it)) } })
            IconButton(enabled = i > 0, onClick = { upd { it.copy(markOrder = Stamp.move(it, k, -1)) } }) { Icon(Icons.Default.KeyboardArrowUp, "Subir «${Stamp.lineName(k, s)}»") }
            IconButton(enabled = i < order.size - 1, onClick = { upd { it.copy(markOrder = Stamp.move(it, k, 1)) } }) {
                Icon(Icons.Default.KeyboardArrowDown, "Bajar «${Stamp.lineName(k, s)}»")
            }
        }
    }
    // El logo y el minimapa no son líneas (van al lado del texto), pero se prenden aquí mismo.
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(s.markLogo, { v -> upd { it.copy(markLogo = v) } })
        Text("Logo de la empresa", Modifier.weight(1f).clickable { upd { it.copy(markLogo = !it.markLogo) } })
    }
    if (s.markLogo) Chips(listOf("S" to "Logo pequeño", "M" to "Mediano", "L" to "Grande"), s.markLogoSize) { v -> upd { it.copy(markLogoSize = v) } }
    MarkMapSwitch(vm)
    if (s.markOrder.isNotEmpty()) TextButton(onClick = { upd { it.copy(markOrder = "") } }) { Text("Orden de fábrica") }
    if (s.markCustom) TextBox(s.markText, { v -> upd { it.copy(markText = v) } }, "Texto propio de la marca", Limits.MARK_TEXT,
        placeholder = "Contrato 123 de 2026")

    MarkNumberOptions(vm)
    MarkClockOption(vm)
    MarkPlaceOptions(vm)
    Text("La foto guardada no cambia: la marca se dibuja con los datos de cada foto (también las de la galería) al exportar el PDF, " +
        "al compartir y en la cámara (el video y la copia «-marca» la llevan pegada). Persona: la del directorio del equipo o «Elaborado por». " +
        "Empresa y logo: los de Configuración › Empresa y firma. Dirección, altitud y rumbo: los toma la cámara de BuildLog.",
        style = MaterialTheme.typography.bodySmall)
}
