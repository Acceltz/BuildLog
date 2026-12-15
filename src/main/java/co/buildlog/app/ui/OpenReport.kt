package co.buildlog.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import co.buildlog.app.Fmt
import co.buildlog.app.ReportE

/**
 * «Al informe» (0.23): a qué informe abierto va algo (una foto del mapa, una medida o un plano, la foto de después). Con uno solo
 * va directo; con varios o ninguno, se pregunta ([OpenReportDialog]). Lo puro se prueba en el PC (`InformeAbiertoTest`).
 */
object OpenReports {
    /** Los informes abiertos (ni cerrados ni en la papelera) del proyecto [groupId], el más nuevo primero. */
    fun of(reports: List<ReportE>, groupId: Long): List<ReportE> =
        reports.filter { it.groupId == groupId && !it.closed && it.deletedAt == 0L }.sortedByDescending { it.createdAt }

    /** El informe al que va sin preguntar: el único abierto; nulo si hay que preguntar (varios) o no hay ninguno. */
    fun direct(open: List<ReportE>): ReportE? = open.singleOrNull()
}

/**
 * ¿A qué informe va? [open]: los informes abiertos del proyecto ([OpenReports.of]); sin ninguno dice que no hay y ofrece [onNew]
 * si se da. [what]: lo que va, para el título («la medida», «la foto»).
 */
@Composable
fun OpenReportDialog(open: List<ReportE>, what: String, onPick: (ReportE) -> Unit, onCancel: () -> Unit, onNew: (() -> Unit)? = null) {
    AlertDialog(onDismissRequest = onCancel,
        title = { Text(if (open.isEmpty()) "No hay un informe abierto" else "¿A qué informe va $what?") },
        text = {
            if (open.isEmpty()) Text("Este proyecto no tiene informes abiertos." + if (onNew != null) " Crea uno nuevo." else " Abre o crea uno.")
            else Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                open.forEach { r ->
                    ListItem(headlineContent = { Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(Fmt.dayShort(r.createdAt)) }, modifier = Modifier.clickable { onPick(r) })
                }
            }
        },
        confirmButton = {
            if (onNew != null) TextButton(onClick = onNew, Modifier.heightIn(min = 48.dp)) { Text("Nuevo informe") }
        },
        dismissButton = { TextButton(onClick = onCancel, Modifier.heightIn(min = 48.dp)) { Text("Cancelar") } })
}
