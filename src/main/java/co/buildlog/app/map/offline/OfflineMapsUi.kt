package co.buildlog.app.map.offline

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import co.buildlog.app.Limits
import co.buildlog.app.MainVm
import co.buildlog.app.hasInternet
import co.buildlog.app.ui.TextBox
import co.buildlog.app.ui.sizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * «Configuración › Mapas sin internet» (también desde el mapa, «⋮»): las zonas descargadas (tamaño, fecha de los datos,
 * actualizar, borrar) y las del catálogo para descargar, con un filtro por ciudad o departamento. Antes de bajar dice cuánto
 * pesa y, con datos móviles, lo advierte.
 */
@Composable
fun OfflineMapsPart(vm: MainVm) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ready = remember { OfflineMaps.ready(ctx) }
    val running = OfflineMaps.progress
    var tick by remember { mutableIntStateOf(0) }
    var catalog by remember { mutableStateOf<Catalog?>(null) }
    var installed by remember { mutableStateOf<List<Installed>>(emptyList()) }
    var partial by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var used by remember { mutableLongStateOf(0L) }
    var loaded by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var listProblem by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf<Zone?>(null) }
    var deleting by remember { mutableStateOf<Installed?>(null) }

    // Se vuelve a leer al abrir, al terminar una descarga y al borrar.
    LaunchedEffect(tick, running.size) {
        val first = !loaded
        val r = withContext(Dispatchers.IO) {
            if (first) OfflineMaps.cleanup(ctx)
            val f = OfflineMaps.files(ctx)
            val cat = OfflineMaps.catalog(ctx)
            // Solo lo bajado de la versión que trae el catálogo (lo de una versión vieja se descarta al bajar).
            val parts = cat?.zones.orEmpty().associate { it.id to f.partialOf(it) }.filterValues { it > 0 }
            listOf(cat, OfflineMaps.installed(ctx), parts, f.bytes())
        }
        @Suppress("UNCHECKED_CAST")
        run { catalog = r[0] as Catalog?; installed = r[1] as List<Installed>; partial = r[2] as Map<String, Long>; used = r[3] as Long }
        loaded = true
    }
    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch { listProblem = OfflineMaps.refresh(ctx); refreshing = false; tick++ }
    }
    // La lista de zonas al día, si hay internet.
    LaunchedEffect(Unit) { if (hasInternet(ctx)) refresh() }

    Text("Descarga una vez el mapa de la zona donde trabajas y se verá sin internet en el modo Mapa, en los esquemas y en el " +
        "minimapa de la marca de la cámara. Fuera de las zonas descargadas, el mapa se ve con internet, como siempre.",
        style = MaterialTheme.typography.bodyMedium)
    if (!ready) Text("Esta versión de BuildLog todavía no trae las letras y los íconos del mapa sin internet: por ahora el mapa " +
        "sigue usando internet y las descargas están apagadas.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

    Head("Descargadas")
    if (loaded && installed.isEmpty()) Text("Todavía no hay zonas descargadas.", style = MaterialTheme.typography.bodySmall)
    installed.forEach { i ->
        val z = i.zone
        val newer = catalog?.zones?.firstOrNull { it.id == z.id && it.sha256 != z.sha256 }
        ZoneCard(z.name, listOf(z.place, sizeText(i.file.length()), "datos del " + day(z.dataDate)).filter { it.isNotBlank() }.joinToString(" · ")) {
            val now = running[z.id]
            if (now != null) Progress(now, newer?.bytes ?: z.bytes) { OfflineMaps.cancel(z.id) }
            else Row(verticalAlignment = Alignment.CenterVertically) {
                if (newer != null) TextButton(enabled = ready, onClick = { ask = newer }) {
                    Text(if (partial[z.id] != null) "Seguir actualizando" else "Actualizar (datos del ${day(newer.dataDate)})")
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { deleting = i }) { Text("Borrar") }
            }
        }
    }
    if (used > 0) Text("Ocupan ${sizeText(used)} en el teléfono.", style = MaterialTheme.typography.bodySmall)

    Head("Zonas para descargar")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(when {
            refreshing -> "Buscando la lista de zonas…"
            catalog == null -> "Sin la lista de zonas: conéctate a internet y toca «Actualizar la lista»."
            else -> "Lista de zonas del " + day(catalog!!.made)
        }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(enabled = !refreshing, onClick = { refresh() }) { Text("Actualizar la lista") }
    }
    listProblem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    val free = catalog?.zones.orEmpty().filter { z -> installed.none { it.zone.id == z.id } }
    if (free.isNotEmpty()) TextBox(query, { query = it }, "Buscar ciudad o departamento", Limits.SEARCH)
    val shown = Zones.filter(free, query)
    if (query.isNotBlank() && shown.isEmpty()) Text("Ninguna zona coincide con «${query.trim()}».", style = MaterialTheme.typography.bodySmall)
    shown.forEach { z ->
        ZoneCard(z.name, listOf(z.place, sizeText(z.bytes), "datos del " + day(z.dataDate)).filter { it.isNotBlank() }.joinToString(" · ")) {
            val now = running[z.id]
            val have = partial[z.id]
            when {
                now != null -> Progress(now, z.bytes) { OfflineMaps.cancel(z.id) }
                have != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sin terminar: ${sizeText(have)} de ${sizeText(z.bytes)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { OfflineMaps.discard(ctx, z.id); tick++ }) { Text("Descartar") }
                    TextButton(enabled = ready, onClick = { ask = z }) { Text("Seguir") }
                }
                else -> Row { Spacer(Modifier.weight(1f)); TextButton(enabled = ready, onClick = { ask = z }) { Text("Descargar") } }
            }
        }
    }

    ask?.let { z ->
        val metered = remember(z) { OfflineMaps.metered(ctx) }
        val have = partial[z.id] ?: 0L
        val left = z.bytes - have
        AlertDialog(onDismissRequest = { ask = null }, title = { Text("Descargar «${z.name}»") },
            text = { Text((if (have > 0) "Faltan ${sizeText(left)} de ${sizeText(z.bytes)}." else "Pesa ${sizeText(z.bytes)}.") +
                " Queda guardada en el teléfono y el mapa de esa zona se verá sin internet." +
                (if (metered) "\n\nEstás con datos móviles: la descarga gasta tu plan. Si puedes, conéctate a una red wifi." else "")) },
            confirmButton = { TextButton(onClick = {
                ask = null
                val space = OfflineMaps.dir(ctx).apply { mkdirs() }.usableSpace
                when {
                    !hasInternet(ctx) -> vm.message = "Sin internet: conéctate para descargar la zona."
                    space in 1 until left + 20L * 1024 * 1024 -> vm.message = "No hay espacio en el teléfono: la zona necesita ${sizeText(left)} libres."
                    else -> OfflineMaps.start(ctx, z) { r ->
                        vm.message = when (r) {
                            Outcome.Ok -> "Listo: el mapa de «${z.name}» ya se ve sin internet."
                            Outcome.Cancelled -> "Descarga detenida: puedes seguirla después donde quedó."
                            is Outcome.Failed -> r.why
                        }
                    }
                }
            }) { Text(if (metered) "Descargar con datos móviles" else "Descargar") } },
            dismissButton = { TextButton(onClick = { ask = null }) { Text("Cancelar") } })
    }
    deleting?.let { i ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Borrar «${i.zone.name}»") },
            text = { Text("Libera ${sizeText(i.file.length())}. Sin internet, el mapa de esa zona dejará de verse; se puede volver a descargar.") },
            confirmButton = { TextButton(onClick = {
                OfflineMaps.cancel(i.zone.id)
                OfflineMaps.delete(ctx, i.zone.id); deleting = null; tick++
                vm.message = "Se borró el mapa de «${i.zone.name}»."
            }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } })
    }
}

@Composable
private fun Head(t: String) = Text(t, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun ZoneCard(title: String, sub: String, actions: @Composable () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(sub, style = MaterialTheme.typography.bodySmall)
            actions()
        }
    }
}

@Composable
private fun Progress(done: Long, total: Long, cancel: () -> Unit) {
    Column(Modifier.padding(top = 6.dp, end = 8.dp)) {
        LinearProgressIndicator(progress = { if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Descargando: ${sizeText(done)} de ${sizeText(total)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = cancel) { Text("Cancelar") }
        }
    }
}

/** «2026-11-22» (o «2026-12-13T12:00:00Z») → «22/11/2026». */
private fun day(iso: String): String = Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(iso)?.destructured?.let { (y, m, d) -> "$d/$m/$y" } ?: iso
