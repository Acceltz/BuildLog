package co.buildlog.app.ui

import co.buildlog.app.*
import co.buildlog.app.sketch.IssueDialog
import co.buildlog.app.sketch.PlanIssue
import co.buildlog.app.sketch.PlanRef
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.SketchGlyph
import co.buildlog.app.sketch.SketchLinks
import co.buildlog.app.sketch.SketchStore
import co.buildlog.app.sketch.issueNow
import co.buildlog.app.sketch.rememberNextRev
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Planos dentro del informe (etapa 2). El elemento «sketch» guarda «<id>#<rev>»: la revisión emitida que lleva. Aquí: la tarjeta
 * del informe, «+ Agregar › Esquema» y abrir el esquema desde el informe.
 */

/** Lo que la tarjeta sabe del plano: el esquema de hoy (nulo = se borró del todo) y si la revisión del informe sigue guardada. */
private class PlanCardInfo(val sketch: Sketch?, val frozen: Sketch?)

/** El contenido de la tarjeta de un plano en el informe: título, número y revisión, «Hay Rev N · Actualizar» y si se borró. */
@Composable
fun PlanCard(vm: MainVm, item: ItemE, closed: Boolean) {
    val ctx = LocalContext.current
    val ref = remember(item.body) { PlanRef.parse(item.body) }
    // Se vuelve a mirar al volver al informe (el esquema se pudo emitir o borrar mientras tanto).
    val info by produceState<PlanCardInfo?>(null, item.body, vm.screen) {
        value = withContext(Dispatchers.IO) { ref?.let { PlanCardInfo(SketchStore.load(ctx, it.id), SketchStore.revision(ctx, it.id, it.rev)) } }
    }
    val gone = MaterialTheme.colorScheme.outline
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SketchGlyph("road", Modifier.size(36.dp), MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(item.title.ifBlank { "Plano" }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val number = (info?.frozen ?: info?.sketch)?.plan?.number?.takeIf { it.isNotBlank() }
            Text("Plano" + (number?.let { " $it" } ?: "") + (ref?.let { " · Rev ${it.rev}" } ?: "") + " · va en su propia página del PDF",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
    val i = info ?: return
    val s = i.sketch
    when {
        ref == null -> Text("(plano dañado: no se puede leer)", color = gone, style = MaterialTheme.typography.bodySmall)
        s == null -> Text(if (i.frozen != null) "(borrado) El esquema ya no está; en el PDF va la Rev ${ref.rev} que se emitió."
            else "(borrado) La Rev ${ref.rev} ya no está en el teléfono: en el PDF sale un aviso.", color = gone, style = MaterialTheme.typography.bodySmall)
        s.deletedAt != 0L -> Text("(en la papelera) Para abrirlo, restáuralo desde la Papelera. En el PDF va la Rev ${ref.rev}.",
            color = gone, style = MaterialTheme.typography.bodySmall)
        else -> {
            val newer = PlanIssue.newer(ref, s)
            if (newer != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Hay Rev $newer", Modifier.weight(1f), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodyMedium)
                if (!closed) TextButton(onClick = { vm.updateSketch(item, s, newer); vm.message = "El informe lleva ahora la Rev $newer" }) { Text("Actualizar") }
            } else if (PlanIssue.isDraft(s)) Text("El esquema tiene cambios sin emitir: el informe sigue con la Rev ${ref.rev}.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Abre el esquema del plano [item] del informe; si se borró o está en la papelera, lo dice. */
fun openPlanItem(vm: MainVm, c: Context, item: ItemE) {
    val ref = PlanRef.parse(item.body) ?: run { vm.message = "Este plano está dañado: no se puede abrir"; return }
    vm.viewModelScope.launch {
        val s = withContext(Dispatchers.IO) { SketchStore.load(c, ref.id) }
        when {
            s == null -> vm.message = "El esquema se borró del teléfono. En el informe queda como está."
            s.deletedAt != 0L -> vm.message = "El esquema está en la papelera: restáuralo para abrirlo"
            else -> vm.go(Screen.SketchEdit(s.id))
        }
    }
}

/** Un plano no se edita en el editor de elementos: si se llega ahí (pantalla guardada), se va al esquema. */
@Composable
fun PlanItemRedirect(vm: MainVm, item: ItemE) {
    val ctx = LocalContext.current
    LaunchedEffect(item.id) { vm.back(); openPlanItem(vm, ctx, item) }
}

/**
 * «+ Agregar › Esquema»: escoger un esquema. Entra su revisión emitida; si es un borrador, primero se emite (al informe solo va
 * lo emitido: así un informe cerrado nunca cambia solo). Si tiene cambios después de emitir, se escoge entre la emitida y emitir
 * la siguiente. «Esquema nuevo» crea uno ligado a este informe.
 */
@Composable
fun AddPlanDialog(vm: MainVm, rid: Long, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val list by produceState<List<Sketch>?>(null) { value = withContext(Dispatchers.IO) { runCatching { SketchStore.list(ctx) }.getOrDefault(emptyList()) } }
    var choosing by remember { mutableStateOf<Sketch?>(null) }
    var issuing by remember { mutableStateOf<Sketch?>(null) }
    val groups = vm.groups.collectAsStateCompat()
    fun add(s: Sketch) { vm.addSketch(rid, s); vm.message = "Plano «${s.title}» Rev ${s.issued?.rev} en el informe"; onClose() }
    fun pick(s: Sketch) = when {
        !PlanIssue.isDraft(s) -> add(s)
        s.issued != null -> choosing = s
        else -> issuing = s
    }
    AlertDialog(onDismissRequest = onClose, title = { Text("Agregar un esquema") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Entra como una página del PDF, con su marquilla. Va la revisión emitida: si después cambias el esquema, el " +
                    "informe sigue igual hasta que toques «Actualizar».", style = MaterialTheme.typography.bodySmall)
                val l = list
                when {
                    l == null -> CircularProgressIndicator()
                    l.isEmpty() -> Text("No hay esquemas. Toca «Esquema nuevo» para hacer uno.")
                    else -> LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(l, key = { it.id }) { s ->
                            ListItem(headlineContent = { Text(s.title.ifBlank { "Esquema" }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = {
                                    Text(listOf(s.plan.number, PlanIssue.label(s), SketchLinks.projectLabel(s, groups)).filter { it.isNotBlank() }.joinToString(" · "),
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                },
                                leadingContent = { SketchGlyph("road", Modifier.size(28.dp)) },
                                modifier = Modifier.clickable { pick(s) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onClose()
                vm.viewModelScope.launch {
                    val g = vm.reports.value.firstOrNull { it.id == rid }?.let { r -> vm.groups.value.firstOrNull { it.id == r.groupId } }
                    val s = withContext(Dispatchers.IO) {
                        SketchStore.create(ctx, "Plano " + Fmt.day(System.currentTimeMillis()), g?.name ?: "", g?.id).also { SketchStore.save(ctx, it.copy(reportId = rid)) }
                    }
                    Tips.hint(ctx, { vm.message = it }, "Cuando lo termines: ⋮ › Emitir, y en el informe «+ Agregar › Esquema»")
                    vm.go(Screen.SketchEdit(s.id))
                }
            }) { Text("Esquema nuevo") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } })
    choosing?.let { s ->
        val rev = s.issued!!.rev
        AlertDialog(onDismissRequest = { choosing = null }, title = { Text("«${s.title}» tiene cambios sin emitir") },
            text = { Text("¿Va la Rev $rev (la emitida) o emites ahora la Rev ${rev + 1} con los cambios?") },
            confirmButton = { TextButton(onClick = { choosing = null; issuing = s }) { Text("Emitir Rev ${rev + 1}") } },
            dismissButton = { TextButton(onClick = { choosing = null; add(s) }) { Text("La Rev $rev") } })
    }
    issuing?.let { s ->
        val next = rememberNextRev(s)
        IssueDialog(s, next, onIssue = { purpose, desc ->
            issuing = null
            scope.launch { issueNow(vm, ctx, s, purpose, desc)?.let { add(it) } }
        }, onCancel = { issuing = null }, action = "Emitir y agregar")
    }
}

/**
 * En el editor de una foto del informe: los esquemas que nacieron de ella con «Esquema aquí» (si la foto es de la cámara de
 * BuildLog: el esquema guarda su foto de DCIM/BuildLog). En la papelera sale en gris y no se abre.
 */
@Composable
fun PhotoSketchLinks(vm: MainVm, item: ItemE) {
    val ctx = LocalContext.current
    val shots = vm.shots.collectAsStateCompat()
    val shotId = shots.firstOrNull { it.itemId == item.id }?.id ?: 0L
    val born by produceState(emptyList<Sketch>(), shotId) {
        value = if (shotId == 0L) emptyList() else withContext(Dispatchers.IO) { runCatching { SketchStore.all(ctx).filter { it.photoId == shotId } }.getOrDefault(emptyList()) }
    }
    born.forEach { k ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            val t = "Esquema de esta foto: «${k.title.ifBlank { "Esquema" }}» · " + PlanIssue.label(k)
            if (k.deletedAt != 0L) Text("$t (en la papelera)", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            else {
                Text(t, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { vm.go(Screen.SketchEdit(k.id)) }) { Text("Abrir") }
            }
        }
    }
}
