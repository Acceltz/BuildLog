package co.buildlog.app.sketch

import co.buildlog.app.*
import co.buildlog.app.ui.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * «Emitir Rev N» (etapa 2): congela el plano como está. Se escoge para qué es (registro de obra o para ejecución) y, desde la
 * Rev 2, qué cambió. [next]: el número que va a tener ([PlanIssue.nextRev]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IssueDialog(s: Sketch, next: Int, onIssue: (Purpose, String) -> Unit, onCancel: () -> Unit, action: String = "Emitir Rev $next") {
    var purpose by rememberSaveable { mutableStateOf(Purpose.of(s.plan.purpose).takeIf { it != Purpose.DRAFT } ?: Purpose.RECORD) }
    var desc by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onCancel, title = { Text("Emitir «${s.title.ifBlank { "Esquema" }}» Rev $next") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Emitir congela el plano como está ahora: la Rev $next ya no cambia y es la que va en los informes. " +
                    "Si después lo cambias, queda en borrador la Rev ${next + 1}.", style = MaterialTheme.typography.bodySmall)
                Text("Para qué es", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(Purpose.RECORD, Purpose.EXECUTION).forEach { u -> FilterChip(purpose == u, { purpose = u }, { Text(u.label) }) }
                }
                if (next > 1) TextBox(desc, { desc = it }, "Qué cambió en la Rev $next", PLAN_FIELD, placeholder = "Se agrega la caja de inspección")
            }
        },
        confirmButton = { TextButton(onClick = { onIssue(purpose, desc) }) { Text(action) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/** Lo que el editor sabe del plano para «Estado y vínculos»: la foto y el informe de origen y los informes que lo llevan. */
private class PlanLinks(val photo: String?, val photoGone: Boolean, val origin: ReportE?, val originGone: Boolean,
                        val usedIn: List<Pair<ItemE, ReportE?>>)

/**
 * «Estado y vínculos» del plano (etapa 2): si es borrador o qué revisión está emitida, las revisiones, «Emitir», de qué foto e
 * informe salió y en qué informes está. Lo borrado o en la papelera sale en gris, «(borrado)», y no se abre.
 */
@Composable
fun PlanStatusDialog(vm: MainVm, s: Sketch, onIssue: () -> Unit, onClose: () -> Unit) {
    val items = co.buildlog.app.ui.rememberDb { sketchItems() } ?: emptyList() // los planos puestos en informes (etapa 3)
    val reports = vm.reports.collectAsStateCompat()
    val shots = vm.shots.collectAsStateCompat()
    val links = remember(s.photoId, s.reportId, s.id, items, reports, shots) {
        val shot = if (s.photoId != 0L) shots.firstOrNull { it.id == s.photoId } else null
        val photo = shot?.let { it.title.ifBlank { it.name } + " · " + Fmt.short(it.takenAt) }
        val origin = if (s.reportId != 0L) reports.firstOrNull { it.id == s.reportId } else null
        // sketchItems() y vm.reports no traen lo de la papelera: un informe que no está ahí se muestra como borrado.
        val used = PlanIssue.usedIn(items, s.id).map { it to reports.firstOrNull { r -> r.id == it.reportId } }
        PlanLinks(photo, s.photoId != 0L && shot == null, origin, s.reportId != 0L && origin == null, used)
    }
    val draft = PlanIssue.isDraft(s)
    val next = rememberNextRev(s)
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val gone = MaterialTheme.colorScheme.outline
    AlertDialog(onDismissRequest = onClose, title = { Text("Estado y vínculos") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(PlanIssue.label(s), style = MaterialTheme.typography.titleMedium,
                    color = if (draft) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)
                Text(if (draft) "La marquilla dice «BORRADOR». A los informes va solo lo emitido." +
                        (s.issued?.let { " Los informes que tienen la Rev ${it.rev} la siguen mostrando igual." } ?: "")
                    else "Congelado: es el que va en los informes. Si lo cambias, queda en borrador la Rev ${s.issued!!.rev + 1}.",
                    style = MaterialTheme.typography.bodySmall, color = soft)
                if (draft) Button(onClick = onIssue) { Text("Emitir Rev $next") }
                if (s.plan.revs.isNotEmpty() && s.issued != null) {
                    Text("Revisiones", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                    s.plan.revs.takeLast(6).forEach { r -> Text("Rev ${r.n} · ${r.date} · ${r.desc}", style = MaterialTheme.typography.bodySmall) }
                }
                Text("Vínculos", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                if (links.photo == null && !links.photoGone && links.origin == null && !links.originGone && links.usedIn.isEmpty())
                    Text("Este plano no está en ningún informe. Para meterlo: en el informe, «+ Agregar › Esquema».", style = MaterialTheme.typography.bodySmall, color = soft)
                when {
                    links.photo != null -> Text("Foto de origen: ${links.photo}", style = MaterialTheme.typography.bodySmall)
                    links.photoGone -> Text("Foto de origen: (borrada)", style = MaterialTheme.typography.bodySmall, color = gone)
                }
                when {
                    links.origin != null -> LinkRow("Informe de origen: «${links.origin.title}»") { onClose(); vm.go(Screen.Report(links.origin.id)) }
                    links.originGone -> Text("Informe de origen: (borrado)", style = MaterialTheme.typography.bodySmall, color = gone)
                }
                links.usedIn.forEach { (i, r) ->
                    val rev = PlanRef.parse(i.body)?.rev
                    if (r == null) Text("En un informe: (borrado)", style = MaterialTheme.typography.bodySmall, color = gone)
                    else LinkRow("En «${r.title}» · Rev $rev" + (PlanIssue.newer(PlanRef(s.id, rev ?: 0), s)?.let { " (hay Rev $it)" } ?: "")) {
                        onClose(); vm.go(Screen.Report(r.id))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cerrar") } })
}

@Composable
private fun LinkRow(text: String, onOpen: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = onOpen) { Text("Abrir") }
    }
}

/** Emite [s] (guarda la copia congelada) y devuelve el esquema emitido; nulo si no se pudo (con el aviso en [vm]). */
suspend fun issueNow(vm: MainVm, c: android.content.Context, s: Sketch, purpose: Purpose, desc: String): Sketch? =
    withContext(Dispatchers.IO) {
        try { SketchStore.issue(c, s, purpose, desc) } catch (e: Exception) { vm.message = "No se pudo emitir: ${e.message ?: e}"; null }
    }

/** El número de la próxima emisión de [s], mirando las copias congeladas que ya hay. */
@Composable
fun rememberNextRev(s: Sketch): Int {
    val ctx = LocalContext.current
    return remember(s) { PlanIssue.nextRev(s, SketchStore.frozen(ctx, s.id).maxOrNull() ?: 0) }
}
