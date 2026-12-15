package co.buildlog.app.sketch

import co.buildlog.app.*
import co.buildlog.app.ui.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * «Datos del plano» (tarea 1.7): lo que va en la marquilla y no sale solo. Título y proyecto; entidad, contrato, contratista,
 * interventoría, localización y sigla (los llenan los datos del proyecto al abrir el esquema; si siguen vacíos se toman del último
 * esquema del mismo proyecto: [prev]); propósito, número, revisó y aprobó, hoja y notas (las revisiones salen al emitir,
 * [IssueDialog]). Elaboró, fecha, escala y coordenadas salen solos.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanInfoDialog(s: Sketch, author: String, company: String, obras: List<String>, prev: PlanInfo?, onOk: (Sketch) -> Unit, onCancel: () -> Unit) {
    val p0 = remember { s.plan.withProject(prev) }
    var title by rememberSaveable { mutableStateOf(s.title) }
    var project by rememberSaveable { mutableStateOf(s.project) }
    var entity by rememberSaveable { mutableStateOf(p0.entity) }
    var contract by rememberSaveable { mutableStateOf(p0.contract) }
    var contractor by rememberSaveable { mutableStateOf(p0.contractor) }
    var location by rememberSaveable { mutableStateOf(p0.location) }
    var supervisor by rememberSaveable { mutableStateOf(p0.supervisor) }
    var code by rememberSaveable { mutableStateOf(p0.code) }
    var purpose by rememberSaveable { mutableStateOf(p0.purpose) }
    var number by rememberSaveable { mutableStateOf(p0.number) }
    var reviewer by rememberSaveable { mutableStateOf(p0.reviewer) }
    var approver by rememberSaveable { mutableStateOf(p0.approver) }
    var paper by rememberSaveable { mutableStateOf(p0.paper) }
    var n1 by rememberSaveable { mutableStateOf(p0.notes.getOrElse(0) { "" }) }
    var n2 by rememberSaveable { mutableStateOf(p0.notes.getOrElse(1) { "" }) }
    var n3 by rememberSaveable { mutableStateOf(p0.notes.getOrElse(2) { "" }) }
    val revs = p0.revs
    fun plan() = PlanInfo(entity.trim(), contract.trim(), contractor.trim(), location.trim(), purpose, number.trim(), reviewer.trim(),
        approver.trim(), revs, listOf(n1, n2, n3).map { it.trim() }.filter { it.isNotEmpty() }, paper, supervisor.trim(), code.trim())
    // La escala que queda con esta hoja (y si no cabe).
    val fit = remember(paper) {
        val sk = s.copy(plan = s.plan.copy(paper = paper))
        Marquilla.plan(Marquilla.sheet(sk, "", ""), Shapes.box(Shapes.all(sk)))
    }
    val small = MaterialTheme.typography.bodySmall
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text("Datos del plano") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextBox(title, { title = it }, "Título del plano", Limits.SKETCH_TITLE)
                TextBox(project, { project = it }, "Proyecto u obra", Limits.FOLDER)
                if (obras.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    obras.take(8).forEach { o -> AssistChip(onClick = { project = Limits.cut(o, Limits.FOLDER) }, label = { Text(o, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
                }
                TextBox(entity, { entity = it }, "Entidad o cliente", PLAN_FIELD, placeholder = "IDU, INVIAS, alcaldía…")
                TextBox(contract, { contract = it }, "Contrato No.", PLAN_FIELD)
                TextBox(contractor, { contractor = it }, "Contratista", PLAN_FIELD, placeholder = company.ifBlank { null })
                if (company.isNotBlank()) Text("Vacío: «$company» (Configuración › Empresa).", style = small, color = soft)
                TextBox(supervisor, { supervisor = it }, "Interventoría", PLAN_FIELD)
                TextBox(code, { code = it }, "Sigla del proyecto", ProjectInfo.CODE, placeholder = "AC9")
                TextBox(location, { location = it }, "Localización (dirección o municipio)", PLAN_FIELD)
                Text("Las abscisas salen solas de los ejes.", style = small, color = soft)
                Text("Para qué es", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // «Borrador» no es un propósito: es el estado del plano hasta que se emite (etapa 2).
                    Purpose.entries.filter { it != Purpose.DRAFT }.forEach { u -> FilterChip(purpose == u.key, { purpose = u.key }, { Text(u.label) }) }
                }
                TextBox(number, { number = it }, "Plano No.", Limits.LABEL, placeholder = "JP-001")
                Text("Iniciales de quien elabora y un consecutivo por proyecto. ${PlanIssue.label(s)} · Plancha 1 de 1.",
                    style = small, color = soft)
                // Las revisiones salen al emitir (⋮ › Emitir): antes se agregaban aquí a mano.
                revs.takeLast(3).forEach { r -> Text("Rev ${r.n} · ${r.date} · ${r.desc}", style = small) }
                Text("Las revisiones se crean al emitir el plano (⋮ › Emitir).", style = small, color = soft)
                TextBox(reviewer, { reviewer = it }, "Revisó (nombre y cargo)", Limits.PERSON)
                TextBox(approver, { approver = it }, "Aprobó (nombre y cargo)", Limits.PERSON)
                Text("Vacíos: queda la raya para firmar en papel.", style = small, color = soft)
                Text("Hoja", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Paper.entries.forEach { h -> FilterChip(paper == h.key, { paper = h.key }, { Text(h.label) }) }
                }
                Text(if (fit.fits) "Escala 1:${fit.scale} (imprimir al 100 % en ${fit.paper.short})"
                    else "No cabe a 1:5000 en ${fit.paper.short}: queda a 1:${fit.scale}. Escoge una hoja más grande.",
                    style = small, color = if (fit.fits) soft else MaterialTheme.colorScheme.error)
                Text("Notas (además de la fija: «${Plancha.NOTE}»)", style = MaterialTheme.typography.labelLarge)
                TextBox(n1, { n1 = it }, "Nota 1", PLAN_FIELD)
                TextBox(n2, { n2 = it }, "Nota 2", PLAN_FIELD)
                TextBox(n3, { n3 = it }, "Nota 3", PLAN_FIELD)
                Text("Elaborado por: " + author.ifBlank { "(sin nombre)" }, style = MaterialTheme.typography.bodyMedium)
                Text("Se cambia en Configuración › Empresa y firma. La fecha es la del último cambio del esquema.", style = small, color = soft)
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank(), onClick = { onOk(s.copy(title = title.trim(), project = project.trim(), plan = plan())) }) { Text("Aceptar") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}
