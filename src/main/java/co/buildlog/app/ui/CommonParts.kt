package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// ---------- datos comunes entre los informes de un proyecto ([Carry]) ----------

/**
 * En el informe recién creado: aviso para llenar o revisar de una vez sus partes comunes (las copiadas o, si no se copió nada,
 * sus textos y tablas). Se quita con la ✕ o al guardar.
 */
@Composable
fun CommonPartsBar(vm: MainVm, reportId: Long, closed: Boolean) {
    val f = vm.fresh?.takeIf { it.reportId == reportId && !closed } ?: return
    // Saveable (etapa 4, hallazgo 6): si Android cierra la app con el dictado encima, el cuadro vuelve abierto.
    var open by rememberSaveable { mutableStateOf(false) }
    val copied = f.from.isNotEmpty()
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(if (copied) "Se copiaron ${f.items.size} ${if (f.items.size == 1) "parte" else "partes"} de «${f.from}». Revísalas de una vez."
            else "Llena de una vez los textos y tablas del informe.",
            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = { open = true }) { Text(if (copied) "Revisar" else "Llenar") }
        IconButton(onClick = { vm.fresh = null }) { Icon(Icons.Default.Close, "Quitar el aviso") }
    }
    if (open) CommonPartsDialog(vm, f) { saved -> open = false; if (saved) vm.fresh = null }
}

/** Las partes comunes una debajo de otra, para llenarlas o revisarlas de una vez; «Guardar» las guarda todas. */
@Composable
private fun CommonPartsDialog(vm: MainVm, f: Carry.Fresh, onClose: (saved: Boolean) -> Unit) {
    val all = rememberDb(f.reportId) { reportItems(f.reportId) } ?: return // se abre cuando ya se leyó su informe
    val parts = f.items.mapNotNull { id -> all.firstOrNull { it.id == id } }
    // Lo escrito también (id, texto, id, texto…): vuelve con el cuadro.
    val edits = rememberSaveable(saver = listSaver<SnapshotStateMap<Long, String>, String>(
        save = { m -> m.flatMap { (k, v) -> listOf(k.toString(), v) } },
        restore = { l -> mutableStateMapOf<Long, String>().apply { l.chunked(2).forEach { (k, v) -> k.toLongOrNull()?.let { put(it, v) } } } })
    ) { mutableStateMapOf() }
    var asking by remember { mutableStateOf(false) }
    fun changed() = parts.any { i -> edits[i.id]?.let { it != i.body } == true }
    fun save() {
        parts.forEach { i -> edits[i.id]?.takeIf { it != i.body }?.let { vm.saveItem(i.copy(body = it)) } }
        onClose(true)
    }
    fun leave() { if (changed()) asking = true else onClose(false) }
    Dialog(onDismissRequest = { leave() }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { leave() }) { Icon(Icons.Default.Close, "Cerrar") }
                    Text("Datos comunes", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { save() }) { Text("Guardar") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (f.from.isNotEmpty()) "Copiados de «${f.from}». Cambia solo lo que sea distinto en este informe."
                        else "Lo que llenes aquí queda en el informe, y el próximo informe del proyecto lo puede copiar.",
                        style = MaterialTheme.typography.bodySmall)
                    if (parts.isEmpty()) Text("Esas partes ya no están en el informe.")
                    parts.forEach { i ->
                        Text(i.title.ifBlank { "(sin título)" }, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary)
                        val b = edits[i.id] ?: i.body
                        if (i.type == "table") TableEditor(TableData.parse(b), readOnly = false, editCols = false) { edits[i.id] = it.json() }
                        else TextBox(b, { edits[i.id] = it }, "Texto", Limits.BODY, singleLine = false, minLines = 3, voice = true)
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
    if (asking) AlertDialog(onDismissRequest = { asking = false }, title = { Text("¿Guardar los cambios?") },
        text = { Text("Cambiaste los datos comunes y no los has guardado.") },
        confirmButton = { TextButton(onClick = { asking = false; save() }) { Text("Guardar") } },
        dismissButton = {
            Row {
                TextButton(onClick = { asking = false; onClose(false) }) { Text("Descartar") }
                TextButton(onClick = { asking = false }) { Text("Seguir editando") }
            }
        })
}
