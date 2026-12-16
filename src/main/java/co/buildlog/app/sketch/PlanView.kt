package co.buildlog.app.sketch

import android.location.Location
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.buildlog.app.Limits
import co.buildlog.app.ui.TextBox
import kotlin.math.roundToInt

/*
 * Lo de «solo ver» (0.23, p23 del diseño): las barras que flotan sobre el plano —arriba Atrás, nombre y estado, «Editar» y ⋮; abajo
 * la bandeja de cinco (Medir, Capas, No se ve, Fotos, Compartir)—, los botones redondos de la derecha, la línea de coordenadas y
 * escala, el letrero «Tú · K12+352» y «Buscar». La pantalla que los junta es [SketchEditor].
 */

/** El color de lo que flota sobre el plano: el de las hojas, con algo de transparencia. */
@Composable
fun floatColor() = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f)

/** Un botón redondo de 48 dp que flota sobre el plano. */
@Composable
fun RoundAction(what: String, onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false, icon: @Composable () -> Unit) {
    Surface(onClick, modifier.size(48.dp).semantics { contentDescription = what }, shape = CircleShape,
        color = if (on) MaterialTheme.colorScheme.primaryContainer else floatColor(),
        contentColor = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface, shadowElevation = 3.dp) {
        Box(contentAlignment = Alignment.Center) { icon() }
    }
}

/**
 * La barra de arriba en «solo ver»: Atrás, el nombre y su estado ([state]: «Recibido · DWG 2018 · solo ver»), «Editar» (azul) y ⋮
 * ([menu]). Midiendo ([measuring]): en vez de «Editar» y ⋮, el ✕ que cierra Medir.
 */
@Composable
fun ViewTopBar(title: String, state: String, measuring: Boolean, onBack: () -> Unit, onEdit: () -> Unit, onCloseMeasure: () -> Unit,
               menu: @Composable ColumnScope.(close: () -> Unit) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RoundAction("Atrás", onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
        Surface(Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(24.dp), color = floatColor(), shadowElevation = 3.dp) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 5.dp), verticalArrangement = Arrangement.Center) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(state, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (measuring) RoundAction("Cerrar Medir", onCloseMeasure) { Icon(Icons.Filled.Close, null) }
        else {
            Button(onEdit, Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(24.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
                Icon(Icons.Filled.Edit, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Editar")
            }
            Box {
                var open by remember { mutableStateOf(false) }
                RoundAction("Más opciones", { open = true }) { Icon(Icons.Filled.MoreVert, null) }
                DropdownMenu(open, { open = false }) { menu(this) { open = false } }
            }
        }
    }
}

/** Un botón de la bandeja de abajo: dibujo y nombre; apagado si no hay nada que mostrar. */
@Composable
private fun RowScope.TrayItem(label: String, enabled: Boolean = true, on: Boolean = false, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        on -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    // «Fotos» puesto o quitado: TalkBack lo dice (no solo el color).
    Column(Modifier.weight(1f).heightIn(min = 56.dp).semantics { if (on) selected = true }
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
        icon(fg)
        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp), color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** La bandeja de cinco de «solo ver»: Medir, Capas, No se ve, Fotos y Compartir. */
@Composable
fun ViewTray(onMeasure: () -> Unit, onLayers: () -> Unit, missing: Boolean, onMissing: () -> Unit, photos: Boolean?, onPhotos: () -> Unit,
             onShare: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), shape = RoundedCornerShape(24.dp), color = floatColor(), shadowElevation = 4.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            TrayItem("Medir", onClick = onMeasure) { SketchGlyph("measure", Modifier.size(22.dp), it) }
            TrayItem("Capas", onClick = onLayers) { SketchGlyph("layers", Modifier.size(22.dp), it) }
            TrayItem("No se ve", enabled = missing, onClick = onMissing) { Icon(Icons.Filled.Warning, null, Modifier.size(22.dp), tint = it) }
            TrayItem("Fotos", enabled = photos != null, on = photos == true, onClick = onPhotos) { SketchGlyph("photos", Modifier.size(22.dp), it) }
            TrayItem("Compartir", onClick = onShare) { Icon(Icons.Filled.Share, null, Modifier.size(22.dp), tint = it) }
        }
    }
}

/** El dibujo de «Pantalla completa»: las cuatro esquinas. */
@Composable
fun FullscreenGlyph(color: Color = LocalContentColor.current) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width; val s = w * 0.32f; val sw = w * 0.1f
        fun l(a: Offset, b: Offset) = drawLine(color, a, b, sw, StrokeCap.Round)
        l(Offset(0f, s), Offset(0f, 0f)); l(Offset(0f, 0f), Offset(s, 0f))
        l(Offset(w - s, 0f), Offset(w, 0f)); l(Offset(w, 0f), Offset(w, s))
        l(Offset(w, w - s), Offset(w, w)); l(Offset(w, w), Offset(w - s, w))
        l(Offset(s, w), Offset(0f, w)); l(Offset(0f, w), Offset(0f, w - s))
    }
}

/** El búsqueda en el plano: un ícono. */
@Composable
fun SearchIcon() = Icon(Icons.Filled.Search, null)

/** Una etiqueta chica que flota sobre el plano (coordenadas y escala, sin internet). */
@Composable
fun FloatChip(text: String, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(12.dp), color = floatColor()) {
        Text(text, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * «Tú · K12+352 · 3,2 m izq.» al lado del punto azul de la ubicación (sobre el mapa); nada si no hay ubicación o abscisa ([label]
 * nulo). Con [onClick] (0.25.0) se toca y abre «Dónde estás»: el área que se toca es de 48 dp de alto aunque la etiqueta sea chica.
 */
@Composable
fun MeChip(ed: Ed, me: Location?, label: String?, onClick: (() -> Unit)? = null) {
    if (me == null || label == null || !ed.showMap) return
    val v = ed.view
    val en = remember(me, ed.sk.crs) { Proj.forward(ed.sk.crs, me.latitude, me.longitude) }
    val p = P(en[0], en[1])
    if (v.persp && v.w(p) < View2D.MIN_W) return
    val x = v.sx(p); val y = v.sy(p)
    val d = LocalDensity.current
    val gap = with(d) { 14.dp.toPx() }
    // [box]: lo que ocupa en pantalla (con onClick, el área de 48 dp para el dedo); [chip]: la pastilla que se ve, centrada en [box].
    // La esquina de abajo a la izquierda de la pastilla queda a [gap] del punto, como antes de tener el toque.
    var box by remember { mutableStateOf(IntSize.Zero) }
    var chip by remember { mutableStateOf(IntSize.Zero) }
    val at = Modifier.offset {
        IntOffset((x + gap - (box.width - chip.width) / 2f).roundToInt(), (y - gap - (box.height + chip.height) / 2f).roundToInt())
    }.onSizeChanged { box = it }
    val shape = RoundedCornerShape(10.dp)
    val text: @Composable () -> Unit = {
        Text(label, Modifier.onSizeChanged { chip = it }.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold)
    }
    if (onClick == null) Surface(at, shape = shape, color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) { text() }
    // Surface con onClick ya da el área de 48 dp para el dedo (con guantes) y TalkBack lo lee como botón.
    else Surface(onClick, at.semantics { contentDescription = "$label. Ver dónde estás" }, shape = shape, color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary) { text() }
}

/**
 * «Buscar» (0.23): el campo arriba y la lista de resultados ([PlanSearch], máximo 100). Tocar uno acerca la vista ahí ([onPick]).
 * [busy]: se está buscando.
 */
@Composable
fun SearchPanel(query: String, onQuery: (String) -> Unit, hits: List<PlanSearch.Hit>, busy: Boolean, onPick: (PlanSearch.Hit) -> Unit,
                onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 4.dp) {
            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextBox(query, onQuery, "Buscar en el plano", Limits.SEARCH, Modifier.weight(1f), placeholder = "Textos, capas o nombres")
                IconButton(onClick = onClose, Modifier.size(48.dp)) { Icon(Icons.Filled.Close, "Cerrar la búsqueda") }
            }
        }
        if (query.isNotBlank()) Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 4.dp) {
            when {
                busy && hits.isEmpty() -> Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Buscando…", style = MaterialTheme.typography.bodyMedium)
                }
                hits.isEmpty() -> Text("Nada con «${query.trim()}» en este plano", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                else -> LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(hits) { h ->
                        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onPick(h) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(h.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(h.detail, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (hits.size >= PlanSearch.MAX) item {
                        Text("Se muestran los primeros ${PlanSearch.MAX}: escribe más para afinar", Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
