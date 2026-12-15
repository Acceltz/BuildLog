package co.buildlog.app.ui

import co.buildlog.app.*
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- piezas de campo: abscisa, GPS, seguimiento (antes/después) y hallazgos ----------

/** Etiqueta de color con el estado del hallazgo. */
@Composable
fun StatusBadge(status: String) {
    if (status.isEmpty()) return
    Text("Hallazgo: " + Finding.label(status), color = Color.White, style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.background(Color(Finding.color(status)), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
}

/** Tipo de hallazgo («SST · Trabajo en alturas sin protección»). */
@Composable
fun KindText(kind: String) {
    if (kind.isNotEmpty()) Text("Tipo: " + Finding.kindLabel(kind), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
}

/**
 * Tipo de hallazgo: los de cada componente (primero los de las etiquetas del informe) o uno escrito a mano.
 * [tags]: etiquetas del informe, para ordenar los componentes.
 */
@Composable
fun KindPicker(kind: String, tags: List<String>, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (kind.isEmpty()) "Sin tipo" else Finding.kindLabel(kind), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { open = true }) { Text(if (kind.isEmpty()) "Elegir tipo" else "Cambiar") }
        if (kind.isNotEmpty()) TextButton(onClick = { onChange("") }) { Text("Quitar") }
    }
    if (open) KindDialog(kind, tags, onChange) { open = false }
}

/** El cuadro de [KindPicker] solo (lo abre también la ficha del hallazgo desde su ⋮): [onClose] al escoger o cancelar. */
@Composable
fun KindDialog(kind: String, tags: List<String>, onChange: (String) -> Unit, onClose: () -> Unit) {
    val comps = Access.components(LocalContext.current).sortedBy { if (it.key in tags) 0 else 1 }
    var expanded by remember { mutableStateOf(comps.firstOrNull { it.key in tags }?.key ?: kind.substringBefore('|', "")) }
    var other by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false), title = { Text("Tipo de hallazgo") },
        text = {
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                for (c in comps) {
                    item(key = c.key) {
                        Row(Modifier.fillMaxWidth().clickable { expanded = if (expanded == c.key) "" else c.key }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(c.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                                color = if (c.key in tags) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            Text(if (expanded == c.key) "▲" else "▼")
                        }
                    }
                    if (expanded == c.key) items(c.findings, key = { c.key + "|" + it }) { f ->
                        val k = c.key + "|" + f
                        Row(Modifier.fillMaxWidth().clickable { onChange(k); onClose() }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(kind == k, null); Text(f, Modifier.padding(start = 6.dp))
                        }
                    }
                }
                item {
                    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextBox(other, { other = it }, "Otro tipo (escríbelo)", Limits.KIND)
                        TextButton(enabled = other.isNotBlank(), onClick = {
                            onChange((tags.firstOrNull { Components.byKey(it) != null } ?: "") + "|" + other.trim().replace("|", " ")); onClose()
                        }) { Text("Usar este tipo") }
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } })
}

/** Lo de campo que se ve en la tarjeta del elemento: hallazgo, abscisa, GPS y de qué foto es seguimiento. */
@Composable
fun ItemFieldInfo(vm: MainVm, i: ItemE) {
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.padding(vertical = 3.dp)) {
        StatusBadge(i.status)
        KindText(i.kind)
        if (i.station.isNotBlank()) Text("${vm.settings.stationLbl()}: ${i.station}", style = MaterialTheme.typography.bodyMedium)
        if (i.lat != null && i.lon != null) Text("GPS: " + Geo.fmt(i.lat, i.lon), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        // La foto «antes» (puede ser de otro informe del proyecto): nulo mientras se lee; vacío si ya no existe.
        val bs = if (i.beforeId == 0L) null else rememberDb(i.beforeId) { liveItem(i.beforeId).map { listOfNotNull(it) } }
        if (bs != null) {
            val b = bs.firstOrNull()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (b != null) CoverThumb(b, Modifier.size(44.dp))
                Text(if (b == null) "Seguimiento de una foto que ya no existe"
                    else "Después de: «${b.title.ifBlank { "foto" }}» (${Fmt.short(ItemShare.date(ctx, b))})",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Selector de estado de hallazgo: No / Abierto / En proceso / Cerrado. */
@Composable
fun StatusChips(v: String, f: (String) -> Unit) =
    Chips(listOf("" to "No es hallazgo") + Finding.all.map { it to Finding.label(it) }, v, f)

/** Escoger una foto del grupo (obra) como «antes». [exclude]: la propia foto. */
@Composable
fun PickBeforeDialog(vm: MainVm, groupId: Long, exclude: Long, title: String, onPick: (ItemE) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val reports = vm.reports.collectAsStateCompat().filter { it.groupId == groupId }
    val byId = reports.associateBy { it.id }
    // Solo las fotos de este proyecto (etapa 3), cada una con su fecha. La fecha de una foto vieja sale de su archivo: se lee fuera
    // del hilo de la pantalla (con cientos de fotos, el cuadro tardaba en abrir).
    val loaded = rememberDb(groupId) { groupPhotos(groupId).map { ps -> ps.map { it to ItemShare.date(ctx, it) } }.flowOn(Dispatchers.IO) }
    val photos = (loaded ?: emptyList())
        // Tampoco las que ya son seguimiento de esta: dos fotos «antes» la una de la otra desaparecían de Hallazgos.
        .filter { (it, _) -> it.type == "photo" && it.reportId in byId && it.id != exclude && (exclude == 0L || it.beforeId != exclude) && it.photo.isNotEmpty() }
        .sortedByDescending { it.second }
    AlertDialog(onDismissRequest = onCancel, title = { Text(title) },
        text = {
            if (loaded == null) Box(Modifier.height(64.dp))
            else if (photos.isEmpty()) Text("No hay otras fotos en este proyecto.")
            else LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(photos, key = { it.first.id }) { (p, date) ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(p) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CoverThumb(p, Modifier.size(64.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.title.ifBlank { "(foto sin título)" }, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                            if (p.station.isNotBlank()) Text("${vm.settings.stationLbl()}: ${p.station}", style = MaterialTheme.typography.bodySmall)
                            Text((byId[p.reportId]?.title ?: "") + " · " + Fmt.short(date), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            StatusBadge(p.status)
                        }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/** Abre la ubicación en la app de mapas. */
fun openMap(c: android.content.Context, lat: Double, lon: Double, label: String) {
    val q = Uri.encode("$lat,$lon($label)")
    try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$q"))) }
    catch (e: Exception) { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=$lat,$lon"))) }
}

/** Hallazgos vigentes del proyecto (de todos sus informes), con filtro por estado; se cambia el estado tocando la etiqueta. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindingsScreen(vm: MainVm, groupId: Long) {
    val group = vm.groups.collectAsStateCompat().firstOrNull { it.id == groupId }
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle("Hallazgos · " + (group?.name ?: "")) },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } })
    }) { pad -> FindingsList(vm, groupId, Modifier.padding(pad)) }
}

/**
 * Los hallazgos del proyecto [groupId] (pantalla «Hallazgos» y pestaña «Hallazgos» del proyecto, 0.22): resumen de tres cuadros
 * (tocar uno filtra), chips «Pendientes» / «Todos» / componente y una fila por hallazgo vigente con su antes y su después.
 * Pide a la base solo lo marcado en sus informes y las fotos de los textos marcados; las fechas de archivo, fuera del hilo principal.
 */
@Composable
fun FindingsList(vm: MainVm, groupId: Long, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val reports = vm.reports.collectAsStateCompat().filter { it.groupId == groupId }.associateBy { it.id }
    val marked by remember(groupId) { Db.open(ctx).dao().findingsOf(groupId) }.collectAsState(emptyList())
    val current = remember(marked) { Finding.current(marked) }
    // Cadena de cada hallazgo y de qué texto salen sus fotos (un texto marcado usa la primera foto suya como «antes»).
    // Los mapas de las cadenas se arman una vez para toda la lista y fuera del hilo principal.
    val chained by produceState(Pair(emptyMap<Long, List<ItemE>>(), emptySet<Long>()), marked, current) {
        value = withContext(Dispatchers.Default) {
            val ch = FichaHallazgo.chains(marked, current.map { it.id })
            ch to ch.values.filter { it.isNotEmpty() }.map { FichaHallazgo.beforeSource(it) }.filter { it.type == "text" }.map { it.id }.toSet()
        }
    }
    val chains = chained.first
    val textIds = chained.second
    // Sin textos marcados no se pide nada; con ellos, se filtra fuera del hilo principal.
    val kids by remember(groupId, textIds) {
        if (textIds.isEmpty()) kotlinx.coroutines.flow.flowOf(emptyMap())
        else Db.open(ctx).dao().groupPhotos(groupId).map { ps -> ps.filter { it.parentId in textIds }.groupBy { it.parentId } }.flowOn(Dispatchers.Default)
    }.collectAsState(emptyMap<Long, List<ItemE>>())
    val dates by produceState(emptyMap<Long, Long>(), current.map { it.id }) {
        value = withContext(Dispatchers.IO) { current.associate { it.id to ItemShare.date(ctx, it) } }
    }
    fun dateOf(i: ItemE) = dates[i.id] ?: i.createdAt
    var filter by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("PENDIENTES") }
    var comp by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var compMenu by remember { mutableStateOf(false) }
    val comps = current.map { it.kind.substringBefore('|', "") }.filter { it.isNotEmpty() }.distinct()
    val count = Finding.all.associateWith { s -> current.count { it.status == s } }
    val pending = (count[Finding.OPEN] ?: 0) + (count[Finding.PROGRESS] ?: 0)
    val shown = current.filter {
        when (filter) { "PENDIENTES" -> it.status != Finding.CLOSED; "TODOS" -> true; else -> it.status == filter }
    }.filter { comp.isEmpty() || it.kind.substringBefore('|', "") == comp }.sortedByDescending { dateOf(it) }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "resumen") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (s in Finding.all) {
                    val (fg, bg) = StatusColors.of(statusTone(s), dark)
                    val on = filter == s
                    val label = when (s) { Finding.OPEN -> "Abiertos"; Finding.PROGRESS -> "En proceso"; else -> "Cerrados" }
                    Column(Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).background(bg)
                        .then(if (on) Modifier.border(2.dp, fg, RoundedCornerShape(12.dp)) else Modifier)
                        .selectable(selected = on, role = Role.Button, onClick = { filter = if (on) "PENDIENTES" else s })
                        .semantics { contentDescription = "$label: ${count[s]}" }.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.Center) {
                        Text("${count[s]}", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = fg)
                        Text(label, fontSize = 11.5.sp, color = fg, maxLines = 1)
                    }
                }
            }
        }
        item(key = "chips") {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(filter == "PENDIENTES", { filter = "PENDIENTES" }, { Text("Pendientes $pending") })
                FilterChip(filter == "TODOS", { filter = "TODOS" }, { Text("Todos ${current.size}") })
                if (comps.isNotEmpty()) Box {
                    FilterChip(comp.isNotEmpty(), { compMenu = true }, { Text((if (comp.isEmpty()) "Todos los componentes" else Components.tagName(comp)) + " ▾") })
                    DropdownMenu(compMenu, { compMenu = false }) {
                        DropdownMenuItem({ Text("Todos los componentes") }, onClick = { comp = ""; compMenu = false })
                        for (c in comps) DropdownMenuItem({ Text(Components.tagName(c)) }, onClick = { comp = c; compMenu = false })
                    }
                }
            }
        }
        if (current.isEmpty()) item(key = "vacia") {
            Text("Este proyecto no tiene hallazgos. En el informe, toca «Editar» en una foto o un texto y marca «Es un hallazgo».",
                Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (shown.isEmpty()) item(key = "nada") { Text("Nada con este filtro.", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(shown, key = { it.id }) { i ->
            val chain = chains[i.id]?.takeIf { it.isNotEmpty() } ?: listOf(i)
            val sides = remember(chain, kids) { FichaHallazgo.sides(chain) { id -> kids[id] ?: emptyList() } }
            BlancaCard(Modifier.fillMaxWidth(), onClick = { vm.go(Screen.FindingCard(i.id)) }) {
                Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val box = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))
                        if (sides.before != null) CoverThumb(sides.before, box) else Box(box.background(MaterialTheme.colorScheme.surfaceVariant))
                        if (sides.after != null) CoverThumb(sides.after, box)
                        else Box(box.dashed(MaterialTheme.colorScheme.outline, 8f), contentAlignment = Alignment.Center) {
                            Glyph("camera", Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(i.title.ifBlank { "(sin título)" }, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOf(i.station.trim(), reports[i.reportId]?.title ?: "", dateOf(i).takeIf { it > 0 }?.let { Fmt.dayShort(it) } ?: "")
                            .filter { it.isNotBlank() }.joinToString(" · "),
                            fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        StatusTag(Finding.label(i.status), statusTone(i.status))
                    }
                }
            }
        }
    }
}
