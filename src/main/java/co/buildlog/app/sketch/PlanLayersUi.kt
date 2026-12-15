package co.buildlog.app.sketch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.buildlog.app.sketch.dxfin.Aci
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.PlanMissing
import co.buildlog.app.ui.TextBox

/**
 * La hoja «Capas del plano» (0.23, p27): la abre «Capas» de la barra del plano (`st.layers = true`). Con [DxfDrawing] ya leído en
 * [st] (`st.shown ?: st.drawing`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanLayersSheet(ed: Ed, st: PlanState) {
    ModalBottomSheet(onDismissRequest = { st.layers = false }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp)) {
            PlanLayersPanel(ed, st.shown ?: st.drawing, withTitle = true)
            PastedPlans(ed, st)
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * Las capas del plano de fondo: conteo, buscar, «Aislar <capa>», «Prender todas», «Ocultar vacías», opacidad y por fila el color,
 * el nombre con su conteo, el ojo, el candado (no se escoge ni se le pegan los imanes) y congelar (no se dibuja). Tocar la fila la
 * escoge para aislar. Lo que cuesta (la lista de hasta miles de capas) se arma una vez por dibujo.
 */
@Composable
fun PlanLayersPanel(ed: Ed, d: DxfDrawing?, withTitle: Boolean = false) {
    val b = ed.sk.base ?: return
    if (d == null) return
    val all = remember(d) { PlanLayers.rows(d.layers) }
    val (total, withStuff) = remember(all) { PlanLayers.counts(all) }
    var query by rememberSaveable { mutableStateOf("") }
    var hideEmpty by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val list = remember(all, query, hideEmpty) { PlanLayers.filter(all, query, hideEmpty) }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Capas del plano", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
            Text("$total · $withStuff con algo", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextBox(query, { query = it }, "Buscar capa", 80, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            picked?.takeIf { p -> all.any { it.name == p } }?.let { p ->
                FilterChip(false, { ed.planLook(b.copy(vis = PlanLayers.isolate(all, p))) }, { Text("Aislar $p", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    Modifier.heightIn(min = 44.dp).weight(1f, fill = false))
            }
            FilterChip(false, { ed.planLook(b.copy(vis = PlanLayers.allOn(all))) }, { Text("Prender todas") }, Modifier.heightIn(min = 44.dp))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(hideEmpty, { hideEmpty = !hideEmpty }, { Text("Ocultar vacías") }, Modifier.heightIn(min = 44.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Opacidad del plano", Modifier.width(120.dp), fontSize = 12.sp)
            Slider(b.alpha, { ed.planLook(b.copy(alpha = it)) }, Modifier.weight(1f), valueRange = 0.15f..1f)
            Text("${(b.alpha * 100).toInt()}%", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (list.isEmpty()) Text("Ninguna capa se llama así.", Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.4f).dp)) {
            items(list, key = { it.index }) { l ->
                val on = b.visible(l.name, l.fileVisible)
                val locked = l.name in b.lock
                val frozen = l.name in b.freeze
                val sel = picked == l.name
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (sel) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .clickable(onClickLabel = "Escoger la capa para aislarla") { picked = if (sel) null else l.name }.padding(start = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    // El color de la capa tal como se ve en el mapa (dibujo del plano, no del tema).
                    Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(Color(Aci.onMap(l.rgb) or (0xFF shl 24))))
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text(l.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${PlanMissing.fmt(l.count)} " + if (l.count == 1) "elemento" else "elementos", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    LayerToggle(LayerIcon.EYE, on, if (on) "Ocultar ${l.name}" else "Ver ${l.name}", !frozen) {
                        ed.planLook(b.copy(vis = b.vis + (l.name to !on)))
                    }
                    LayerToggle(LayerIcon.LOCK, locked, if (locked) "Quitar el candado de ${l.name}" else "Poner candado a ${l.name}", true) {
                        ed.planLook(b.copy(lock = PlanLayers.toggle(b.lock, l.name)))
                    }
                    LayerToggle(LayerIcon.FREEZE, frozen, if (frozen) "Descongelar ${l.name}" else "Congelar ${l.name}", true) {
                        ed.planLook(b.copy(freeze = PlanLayers.toggle(b.freeze, l.name)))
                    }
                }
            }
        }
        Text("Candado: la capa se ve, pero no se escoge ni se le pegan los imanes. Congelar: no se dibuja (el plano va más rápido en teléfonos de 2 GB).",
            Modifier.padding(top = 6.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private enum class LayerIcon { EYE, LOCK, FREEZE }

/** Botón de 48 dp con el ícono de ojo, candado o copo; [on] lo pinta con el color del tema. */
@Composable
private fun LayerToggle(icon: LayerIcon, on: Boolean, label: String, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    // Ojo: prendido = se ve. Candado y copo: prendidos = puestos.
    val tint = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.38f)
        icon == LayerIcon.EYE -> if (on) scheme.onSurface else scheme.onSurfaceVariant.copy(alpha = 0.6f)
        on -> scheme.primary
        else -> scheme.onSurfaceVariant.copy(alpha = 0.6f)
    }
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        Canvas(Modifier.size(22.dp)) {
            val w = size.width; val h = size.height
            val sw = w * 0.09f
            val st = Stroke(sw, cap = StrokeCap.Round)
            when (icon) {
                LayerIcon.EYE -> {
                    val p = androidx.compose.ui.graphics.Path().apply {
                        moveTo(w * 0.04f, h * 0.5f); quadraticBezierTo(w * 0.5f, h * -0.1f, w * 0.96f, h * 0.5f)
                        quadraticBezierTo(w * 0.5f, h * 1.1f, w * 0.04f, h * 0.5f); close()
                    }
                    drawPath(p, tint, style = st)
                    drawCircle(tint, w * 0.14f, Offset(w * 0.5f, h * 0.5f))
                    if (!on) drawLine(tint, Offset(w * 0.12f, h * 0.9f), Offset(w * 0.88f, h * 0.1f), sw, StrokeCap.Round)
                }
                LayerIcon.LOCK -> {
                    drawRoundRect(tint, Offset(w * 0.18f, h * 0.45f), Size(w * 0.64f, h * 0.45f), CornerRadius(w * 0.08f), if (on) androidx.compose.ui.graphics.drawscope.Fill else st)
                    val x = 0.3f
                    drawArc(tint, 180f, 180f, false, Offset(w * x, h * 0.08f), Size(w * 0.4f, h * 0.7f), style = st)
                    if (!on) drawLine(scheme.surface, Offset(w * 0.62f, h * 0.43f), Offset(w * 0.78f, h * 0.43f), sw * 2)
                }
                LayerIcon.FREEZE -> for (k in 0..2) {
                    val a = Math.toRadians(k * 60.0)
                    val dx = (Math.cos(a) * w * 0.45).toFloat(); val dy = (Math.sin(a) * h * 0.45).toFloat()
                    drawLine(tint, Offset(w / 2 - dx, h / 2 - dy), Offset(w / 2 + dx, h / 2 + dy), sw, StrokeCap.Round)
                }
            }
        }
    }
}
