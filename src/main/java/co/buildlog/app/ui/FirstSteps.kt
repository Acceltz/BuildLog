package co.buildlog.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Primera vez (0.21): arriba de la lista del Inicio, mientras no estén los tres pasos. «Bienvenido a BuildLog» con la portada vacía,
 * los tres pasos (cada uno se marca solo: [done]), la tarjeta del código del equipo (solo sin código: [hasTeam] falso) y el enlace
 * al tutorial. Los textos van como en el diseño, pero de «tú», como el resto de la app (decisión del usuario, 0.21.1).
 */
@Composable
fun FirstSteps(done: List<Boolean>, hasTeam: Boolean, onNewProject: () -> Unit, onTeamCode: () -> Unit, onTutorial: () -> Unit,
               modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Portada vacía: fondo liso del tema (aún no hay foto) con el saludo abajo a la izquierda.
        Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(listOf(scheme.primaryContainer, scheme.surfaceVariant)))) {
            Text("Bienvenido a BuildLog", Modifier.align(Alignment.BottomStart).padding(14.dp), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold,
                color = scheme.onSurface)
        }
        Surface(shape = RoundedCornerShape(16.dp), color = scheme.surfaceContainerLowest, border = BorderStroke(1.dp, scheme.outlineVariant)) {
            Column {
                val current = done.indexOfFirst { !it }
                Step(1, "Crea el proyecto de tu obra", "Nombre, componente y abscisas.", "folder", done.getOrElse(0) { false }, current == 0, onNewProject)
                HorizontalDivider(color = scheme.outlineVariant)
                Step(2, "Toma la primera foto", "Con el botón naranja del centro.", "camera", done.getOrElse(1) { false }, current == 1, null)
                HorizontalDivider(color = scheme.outlineVariant)
                Step(3, "Haz el informe del día", "Las fotos ya están dentro.", "report", done.getOrElse(2) { false }, current == 2, null)
            }
        }
        if (!hasTeam) Surface(shape = RoundedCornerShape(16.dp), color = scheme.surfaceContainerLowest, border = BorderStroke(1.dp, scheme.outlineVariant),
            modifier = Modifier.clickable(role = Role.Button, onClick = onTeamCode)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.Lock, null, tint = scheme.primary)
                Column(Modifier.weight(1f)) {
                    Text("¿Te dieron un código del equipo?", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("Pégalo para subir los informes a la carpeta de la oficina.", fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
                }
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TextButton(onClick = onTutorial, Modifier.heightIn(min = 48.dp)) { Text("Ver el tutorial de 1 minuto", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/** Un paso: número (o la marca de hecho), título, ayuda y su ícono; [onClick] nulo = solo informa. [current]: el que toca hacer ahora. */
@Composable
private fun Step(n: Int, title: String, sub: String, glyph: String, done: Boolean, current: Boolean, onClick: (() -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val (okFg, okBg) = StatusColors.of(Tone.GREEN, dark)
    val (bg, fg) = when {
        done -> okBg to okFg
        current -> scheme.primary to scheme.onPrimary
        else -> scheme.surfaceVariant to scheme.onSurfaceVariant
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).then(if (onClick != null && !done) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
        .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            if (done) Icon(Icons.Default.Check, "Hecho", Modifier.size(18.dp), tint = fg)
            else Text("$n", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = fg)
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(sub, fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
        }
        Glyph(glyph, Modifier.size(22.dp), scheme.primary)
    }
}
