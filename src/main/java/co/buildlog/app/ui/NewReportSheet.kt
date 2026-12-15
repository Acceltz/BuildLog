package co.buildlog.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.buildlog.app.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Hoja «Nuevo informe» (0.22, diseño aprobado): «en <proyecto>», componente en chips (filtra las plantillas), plantillas en tarjetas
 * (la última usada escogida; «En blanco» al final y las propias en «Propias»), «Copiar los datos comunes del informe de ayer» (del
 * último informe del proyecto; lo del día queda en blanco y las fotos no se copian), la fecha y «Crear informe». El nombre es el de
 * siempre (plantilla, fecha y hora); se cambia con «Renombrar». La usan Proyecto › Informes y la lista «Informes» de la barra.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewReportSheet(vm: MainVm, gid: Long, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val group = vm.groups.collectAsStateCompat().firstOrNull { it.id == gid }
    val reports = vm.reports.collectAsStateCompat().filter { it.groupId == gid }
    val all = remember { Access.templates(ctx) }
    val comps = remember { Access.components(ctx) }
    var key by rememberSaveable {
        mutableStateOf(NewReport.initial(NewReport.last(ctx), group?.projectInfo()?.template().orEmpty(), Access.template(ctx), all.map { it.key }.toSet()))
    }
    var chip by rememberSaveable { mutableStateOf(all.firstOrNull { it.key == key && !it.user }?.tag.orEmpty()) }
    var copy by rememberSaveable { mutableStateOf(true) }
    var at by rememberSaveable { mutableLongStateOf(0L) } // 0 = hoy, a la hora de crearlo
    var picking by remember { mutableStateOf(false) }
    val tpl = all.firstOrNull { it.key == key }
    val src = Carry.source(reports, Carry.From.PREVIOUS)
    // Solo los elementos del último informe, para saber qué se copia (no los de todo el proyecto).
    val srcItems by produceState<List<ItemE>?>(null, src?.id) {
        value = src?.let { s -> withContext(Dispatchers.IO) { runCatching { Db.open(ctx).dao().itemsOf(s.id) }.getOrDefault(emptyList()) } } ?: emptyList()
    }
    val matches = remember(srcItems, key) { srcItems?.let { Carry.matches(tpl?.parts, it) }.orEmpty() }
    val builtIn = all.filter { !it.user && (chip.isEmpty() || it.tag == chip) }
    val own = all.filter { it.user && (chip.isEmpty() || it.tag == chip || it.tag.isEmpty()) }

    fun pickChip(c: String) {
        chip = if (chip == c) "" else c
        // Si la escogida ya no se ve, se escoge la del componente.
        if (chip.isNotEmpty() && key.isNotEmpty() && all.none { it.key == key && (it.tag == chip || (it.user && it.tag.isEmpty())) })
            all.firstOrNull { !it.user && it.tag == chip }?.let { key = it.key }
    }
    fun create() {
        NewReport.keep(ctx, key)
        vm.addReport(gid, "", key, if (copy && src != null && matches.isNotEmpty()) src.id else 0L, at = at)
        onDone()
    }

    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding()) {
            Text("Nuevo informe", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            if (group != null) Text("en ${group.name}", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (comps.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    comps.forEach { c -> FilterChip(chip == c.key, { pickChip(c.key) }, { Text(c.short, fontWeight = FontWeight.Bold) }) }
                }
                Label("Plantilla")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    builtIn.forEach { t -> TemplateCard(t.name, NewReport.summary(t), key == t.key) { key = t.key } }
                    if (own.isNotEmpty()) {
                        Label("Propias")
                        own.forEach { t -> TemplateCard(t.name, NewReport.summary(t), key == t.key) { key = t.key } }
                    }
                    TemplateCard("En blanco", NewReport.summary(null), key.isEmpty()) { key = "" }
                }
                if (src != null && matches.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp).toggleable(copy, role = Role.Switch) { copy = it },
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(NewReport.copyTitle(src.createdAt), fontSize = 13.sp)
                            Text(NewReport.copyParts(matches.map { it.item.title }), fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Switch(copy, null)
                    }
                    if (copy) Text("Lo del día queda en blanco. Las fotos no se copian.", fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                AssistChip(onClick = { picking = true }, label = { Text(NewReport.dayChip(if (at > 0) at else System.currentTimeMillis()), fontWeight = FontWeight.Bold) },
                    leadingIcon = { Icon(Icons.Default.DateRange, "Cambiar la fecha", Modifier.size(18.dp)) }, modifier = Modifier.heightIn(min = 48.dp))
                Spacer(Modifier.weight(1f))
                Button(onClick = ::create, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)) {
                    Text("Crear informe", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (picking) ReportDateDialog(if (at > 0) at else System.currentTimeMillis(), onOk = { at = it; picking = false }, onCancel = { picking = false })
}

@Composable
private fun Label(t: String) = Text(t.uppercase(), Modifier.padding(top = 14.dp, bottom = 6.dp), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
    letterSpacing = 0.6.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Una plantilla para escoger: su nombre y su línea («Obra · 6 secciones · lista de chequeo»); la escogida, con borde y ✓. */
@Composable
private fun TemplateCard(name: String, line: String, on: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(on, role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(12.dp), color = if (on) c.primaryContainer.copy(alpha = 0.45f) else c.surfaceContainerLowest,
        border = BorderStroke(if (on) 2.dp else 1.dp, if (on) c.primary else c.outlineVariant)) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(c.primaryContainer), contentAlignment = Alignment.Center) {
                Glyph("report", Modifier.size(18.dp), c.onPrimaryContainer)
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(name, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(line, fontSize = 11.5.sp, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (on) Icon(Icons.Default.Check, "Escogida", tint = c.primary)
        }
    }
}
