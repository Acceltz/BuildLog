package co.buildlog.app.ui

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.buildlog.app.Exports
import co.buildlog.app.MainVm
import co.buildlog.app.ProjectReports
import co.buildlog.app.ReportE
import co.buildlog.app.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** El ⋮ de una fila de informe (Proyecto › Informes y la lista «Informes» de la barra). */
fun reportActions(vm: MainVm, r: ReportE, ctx: Context, scope: CoroutineScope, onRename: () -> Unit): List<Pair<String, () -> Unit>> = listOf(
    "Abrir el PDF" to { scope.launch { vm.currentPdf(r.id)?.let { Exports.open(ctx, it) } ?: vm.go(Screen.Export(r.id)) } },
    "Compartir el PDF" to { scope.launch { vm.currentPdf(r.id)?.let { Exports.share(ctx, it) } ?: vm.go(Screen.Export(r.id)) } },
    "Duplicar" to { vm.duplicateReport(r) },
    (if (r.closed) "Reabrir" else "Cerrar") to { vm.setClosed(r, !r.closed) },
    "Renombrar" to onRename,
    "Mover a la papelera" to { vm.trashReport(r) },
)

/**
 * Una fila de informe: ícono, título, [line] («hoy 7:45 a. m. · 12 fotos») y sus etiquetas de estado, con el ⋮ ([actions]). Tocar
 * hace [onClick]; mantener, [onLongClick] (escoger varios), si hay. [on]: escogida; [selecting]: se está escogiendo (sin ⋮).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReportRowView(r: ReportE, line: String, states: List<ProjectReports.State>, actions: List<Pair<String, () -> Unit>>,
                  onClick: () -> Unit, onLongClick: (() -> Unit)? = null, on: Boolean = false, selecting: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
        .background(if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .semantics(mergeDescendants = true) { if (selecting) contentDescription = (if (on) "Escogido: " else "") + r.title }
        .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = if (selecting) 12.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            if (on) Icon(Icons.Default.Check, "Escogido", tint = MaterialTheme.colorScheme.onPrimaryContainer)
            else Glyph("report", Modifier.size(22.dp), MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(r.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(line, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            states.forEach { StatusTag(it.text, it.tone) }
        }
        if (!selecting) ActionsMenu(actions, "Opciones del informe") else Spacer(Modifier.width(4.dp))
    }
}
