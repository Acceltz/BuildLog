package co.buildlog.app.sketch

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * «Medir › Revisar vía» (0.19.0): un eje, una calzada o un andén contra lo que limita y recomienda la norma del INVÍAS para la
 * categoría, el terreno y la velocidad escogidos (se recuerdan). [onRadius]: poner el radio mínimo en sus curvas.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoadNormDialog(e: El, unit: LenUnit, onRadius: (Double) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val o = SketchPrefs.opts(ctx)
    val cat = RoadCat.of(o.normCat)
    val ter = Terrain.of(o.normTerrain)
    val v = o.normSpeed
    fun up(f: (SketchPrefs.Opts) -> SketchPrefs.Opts) = SketchPrefs.update(ctx, f)
    val checks = remember(e, cat, ter, v, unit) { RoadNorm.review(e, cat, ter, v, unit) }
    val rMin = RoadNorm.minRadius(v, cat)
    AlertDialog(onDismissRequest = onClose, title = { Text("Revisar con la norma") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${e.name.ifBlank { e.kind.label }} · ${RoadNorm.SOURCE}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Categoría", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in RoadCat.entries) FilterChip(c == cat, onClick = {
                        up { it.copy(normCat = c.key, normSpeed = fit(it.normSpeed, c, Terrain.of(it.normTerrain))) }
                    }, label = { Text(c.label) })
                }
                Text("Terreno", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (t in Terrain.entries) FilterChip(t == ter, onClick = {
                        up { it.copy(normTerrain = t.key, normSpeed = fit(it.normSpeed, RoadCat.of(it.normCat), t)) }
                    }, label = { Text(t.label) })
                }
                val range = RoadNorm.vtr(cat, ter)
                Text("Velocidad de diseño (km/h) · la norma usa de ${range.first} a ${range.last}", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in RoadNorm.speeds(cat)) FilterChip(s == v, onClick = { up { it.copy(normSpeed = s) } }, label = {
                        Text("$s", fontWeight = if (s in range) FontWeight.Bold else FontWeight.Normal)
                    })
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                for (c in checks) Row(verticalAlignment = androidx.compose.ui.Alignment.Top) {
                    Text(when (c.ok) { true -> "✓"; false -> "✗"; null -> "•" }, Modifier.width(20.dp), fontWeight = FontWeight.Bold,
                        color = when (c.ok) { true -> Color(0xFF2E7D32); false -> MaterialTheme.colorScheme.error; null -> MaterialTheme.colorScheme.onSurfaceVariant })
                    Text(c.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            if (rMin != null && e.r + 1e-6 < rMin) TextButton(onClick = { onRadius(rMin.toDouble()) }) { Text("Curvas de $rMin m") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cerrar") } })
}

/** [v] si la tabla de radios de [c] la trae; si no, la más cercana dentro del rango de la norma. */
private fun fit(v: Int, c: RoadCat, t: Terrain): Int {
    val ok = RoadNorm.speeds(c)
    if (v in ok) return v
    val r = RoadNorm.vtr(c, t)
    return ok.filter { it in r }.minByOrNull { kotlin.math.abs(it - v) } ?: ok.minBy { kotlin.math.abs(it - v) }
}
