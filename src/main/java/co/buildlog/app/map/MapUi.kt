package co.buildlog.app.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import co.buildlog.app.ItemE
import co.buildlog.app.Limits
import co.buildlog.app.photos.DcimThumb
import co.buildlog.app.ui.CoverThumb
import co.buildlog.app.ui.TextBox

/** Las piezas de la pantalla del Mapa (0.23): la barra de buscar, los chips, la tarjeta de la foto escogida, las capas y los filtros. */

/** Fondo de lo que flota sobre el mapa: el color de las hojas con algo de transparencia (se sigue viendo el mapa por detrás). */
@Composable
private fun floatColor() = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f)

/** Barra de arriba: [back] (desde un informe) o la lupa, el texto a buscar y el ⋮ del mapa ([menu] dibuja su menú). */
@Composable
fun MapSearchBar(query: String, onQuery: (String) -> Unit, onSearch: () -> Unit, back: (() -> Unit)?, busy: Boolean, menu: @Composable () -> Unit,
                 modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(24.dp), color = floatColor(), shadowElevation = 3.dp) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back != null) IconButton(onClick = back, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
            IconButton(onClick = onSearch, Modifier.size(48.dp), enabled = !busy) { Icon(Icons.Default.Search, "Buscar") }
            // La tecla «Buscar» del teclado hace lo mismo que la lupa (search() no corre dos veces a la vez).
            TextBox(query, onQuery, "Buscar abscisa, dirección o foto", Limits.SEARCH, Modifier.weight(1f),
                keyboard = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { if (!busy) onSearch() }))
            menu()
        }
    }
}

/** El botón ⋮ del mapa. */
@Composable
fun MapMenuButton(onClick: () -> Unit) = IconButton(onClick = onClick, Modifier.size(48.dp)) { Icon(Icons.Default.MoreVert, "Menú del mapa") }

/**
 * Chips de debajo del buscar: los proyectos con su número de fotos (el actual primero), «Hallazgos N», «Hoy» y «Todos».
 * [projects]: (nombre, fotos) en su orden.
 */
@Composable
fun MapChips(projects: List<Pair<String, Int>>, f: MapFilter, findings: Int, onProject: (String) -> Unit, onFindings: () -> Unit,
             onToday: () -> Unit, onAll: () -> Unit, modifier: Modifier = Modifier) {
    val on = FilterChipDefaults.filterChipColors(containerColor = floatColor(),
        selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = MaterialTheme.colorScheme.onPrimary)
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        projects.forEach { (n, c) ->
            FilterChip(f.project == n, { onProject(n) }, { Text("$n $c", maxLines = 1, overflow = TextOverflow.Ellipsis) }, colors = on)
        }
        FilterChip(f.findings, onFindings, { Text("Hallazgos $findings") }, colors = on)
        FilterChip(f.date == MapFilter.Date.TODAY, onToday, { Text("Hoy") }, colors = on)
        FilterChip(f == MapFilter.NONE, onAll, { Text("Todos") }, colors = on)
    }
}

/** Un botón cuadrado de la columna de la derecha (Capas, Acercar, Alejar, Mi ubicación). */
@Composable
fun MapSideButton(name: String, onClick: () -> Unit, content: @Composable () -> Unit) =
    SmallFloatingActionButton(onClick = onClick, Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = name }, containerColor = floatColor(),
        contentColor = MaterialTheme.colorScheme.onSurface) { content() }

/** Ícono de «Capas»: dos rombos apilados, dibujado (la app no trae la librería grande de íconos). */
@Composable
fun LayersIcon() {
    val color = androidx.compose.material3.LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        val w = size.width; val h = size.height; val st = Stroke(width = w * 0.09f)
        fun diamond(dy: Float) = Path().apply {
            moveTo(w * 0.5f, h * (0.08f + dy)); lineTo(w * 0.94f, h * (0.3f + dy)); lineTo(w * 0.5f, h * (0.52f + dy)); lineTo(w * 0.06f, h * (0.3f + dy)); close()
        }
        drawPath(diamond(0.4f), color, style = st)
        drawPath(diamond(0.2f), color, style = st)
        drawPath(diamond(0f), color)
    }
}

/** La tarjeta de la foto escogida: miniatura, abscisa y fecha, informe y descripción, y sus tres botones. */
@Composable
fun MapPhotoCard(p: Pin, item: ItemE?, station: String, onOpen: () -> Unit, onSee: () -> Unit, onReport: () -> Unit, onSketch: () -> Unit,
                 modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(24.dp), color = floatColor(), shadowElevation = 4.dp) {
        // Los tres botones van en su propia fila, a todo el ancho: al lado de la foto no cabían en un teléfono de 360 dp (0.23).
        Column(Modifier.clickable(onClick = onOpen).padding(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val m = Modifier.size(72.dp).clip(RoundedCornerShape(14.dp))
                if (item != null) CoverThumb(item, m) else p.uri?.let { DcimThumb(it, m) } ?: Box(m.background(MaterialTheme.colorScheme.surfaceVariant))
                Column(Modifier.weight(1f)) {
                    Text(MapPins.cardTitle(p, station).ifEmpty { "Foto" }, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall)
                    Text(MapPins.cardLine(p), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val pad = PaddingValues(horizontal = 6.dp)
                FilledTonalButton(onClick = onSee, Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = pad) { Text("Ver", maxLines = 1) }
                Button(onClick = onReport, Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = pad,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)) {
                    Text("Al informe", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                FilledTonalButton(onClick = onSketch, Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = pad) {
                    Text("Plano aquí", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** Lista de fotos (el resultado de buscar, o varias en el mismo sitio): tocar una la escoge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapPinList(title: String, pins: List<Pin>, itemOf: (Pin) -> ItemE?, onPick: (Pin) -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Text(title, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            items(pins, key = { it.key }) { p ->
                ListItem(headlineContent = { Text(MapPins.cardTitle(p).ifEmpty { "Foto" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(MapPins.cardLine(p), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    leadingContent = {
                        val m = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp))
                        val it = itemOf(p)
                        if (it != null) CoverThumb(it, m) else p.uri?.let { u -> DcimThumb(u, m) }
                    },
                    modifier = Modifier.heightIn(min = 64.dp).clickable { onPick(p) })
            }
        }
    }
}

/** «Capas»: el fondo (en línea o zonas sin internet) y el eje del proyecto. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapLayersSheet(offline: Boolean, onOffline: (Boolean) -> Unit, axisOn: Boolean, onAxis: (Boolean) -> Unit, hasAxis: Boolean, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("Capas", style = MaterialTheme.typography.titleMedium)
            Text("Fondo", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for ((off, name) in listOf(false to "En línea", true to "Sin internet (zonas descargadas)")) Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onOffline(off) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(offline == off, { onOffline(off) })
                Text(name, Modifier.padding(start = 8.dp))
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Eje del proyecto")
                    Text(if (hasAxis) "Con sus abscisas, del plano emitido." else "Este proyecto no tiene un plano emitido con eje.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(axisOn, onAxis, Modifier.semantics { contentDescription = "Eje del proyecto" }, enabled = hasAxis)
            }
        }
    }
}

/** «Filtros» del ⋮: fecha y componente (se suman al proyecto y a «Hallazgos»). */
@Composable
fun MapFiltersDialog(f: MapFilter, comps: List<Pair<String, String>>, onChange: (MapFilter) -> Unit, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text("Filtros") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Fecha", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((d, n) in listOf(MapFilter.Date.TODAY to "Hoy", MapFilter.Date.WEEK to "Esta semana", MapFilter.Date.ALL to "Todo"))
                        FilterChip(f.date == d, { onChange(f.copy(date = d)) }, { Text(n) })
                }
                Text("Componente", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge)
                if (comps.isEmpty()) Text("Los informes de estas fotos no tienen etiquetas de componente.", style = MaterialTheme.typography.bodySmall)
                else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(f.component.isEmpty(), { onChange(f.copy(component = "")) }, { Text("Todos") })
                    comps.forEach { (k, n) -> FilterChip(f.component == k, { onChange(f.copy(component = k)) }, { Text(n) }) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose, Modifier.heightIn(min = 48.dp)) { Text("Listo") } },
        dismissButton = {
            if (f.extras > 0) TextButton(onClick = { onChange(f.copy(date = MapFilter.Date.ALL, component = "")) }, Modifier.heightIn(min = 48.dp)) { Text("Quitar filtros") }
        })
}
