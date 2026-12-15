package co.buildlog.app.sketch

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import co.buildlog.app.Limits
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfReader
import co.buildlog.app.ui.TextBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Traer bloques de un DXF o DWG (0.19.0): escoger el archivo, leerlo y escoger cuáles bloques van a la biblioteca. Devuelve la función
 * que abre el selector de archivos. [onMsg]: lo que se le dice al usuario al terminar.
 */
@Composable
fun rememberBlockImport(onMsg: (String) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<List<BlockImport.Found>?>(null) }
    var unit by remember { mutableDoubleStateOf(1.0) }
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val d = withContext(Dispatchers.IO) {
                    // Copiado a un temporal: así un DWG grande se lee por partes desde el disco, como al abrir un plano.
                    val tmp = java.io.File(ctx.cacheDir, "bloques-tmp").apply { mkdirs() }
                    val lim = DxfLimits.forDevice(java.io.File(ctx.cacheDir, "planos-tmp")).copy(blocks = true)
                    val f = java.io.File(tmp, "archivo")
                    try {
                        val input = ctx.contentResolver.openInputStream(uri) ?: throw DxfError("No se pudo abrir el archivo")
                        input.use { i -> f.outputStream().use { o ->
                            val buf = ByteArray(1 shl 16); var n = 0L
                            while (true) { val r = i.read(buf); if (r < 0) break; n += r; if (n > lim.maxBytes) throw DxfError("El archivo es muy grande"); o.write(buf, 0, r) }
                        } }
                        f.inputStream().use { DxfReader.read(it, lim) }
                    } finally { f.delete() }
                }
                val f = BlockImport.found(d)
                if (f.isEmpty()) onMsg("Ese archivo no trae bloques ni un dibujo que se pueda traer")
                else { unit = BlockImport.unitOf(d); found = f }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: DxfError) { onMsg(e.message ?: "No se pudo leer el archivo")
            } catch (e: OutOfMemoryError) { onMsg("El archivo es muy grande para traer sus bloques en este teléfono")
            } catch (e: Exception) { onMsg("No se pudo leer el archivo: " + (e.message ?: e.javaClass.simpleName))
            } finally { busy = false }
        }
    }
    if (busy) AlertDialog(onDismissRequest = {}, confirmButton = {}, title = { Text("Leyendo el archivo…") },
        text = { LinearProgressIndicator(Modifier.fillMaxWidth()) })
    found?.let { list ->
        BlockImportDialog(list, unit, onOk = { sel, k ->
            found = null
            val n = BlockLib.add(ctx, sel.map { BlockLib.Item(it.name, BlockImport.parts(it, k)) }.filter { it.parts.isNotEmpty() })
            onMsg(if (n == sel.size) "Se agregaron $n bloques a la biblioteca" else "Se agregaron $n de ${sel.size} (la biblioteca tiene tope de ${BlockLib.MAX_ITEMS})")
        }, onCancel = { found = null })
    }
    return { pick.launch(arrayOf("*/*")) }
}

/** Escoger qué bloques del archivo se traen y en qué unidades está dibujado. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlockImportDialog(list: List<BlockImport.Found>, fileUnit: Double, onOk: (List<BlockImport.Found>, Double) -> Unit, onCancel: () -> Unit) {
    val chosen = remember { mutableStateListOf<Int>().apply { if (list.size == 1) add(0) } }
    var k by remember { mutableDoubleStateOf(fileUnit) }
    // Con muchos bloques, buscar por el nombre («Todos» escoge los que se ven).
    var q by remember { mutableStateOf("") }
    val shown = list.indices.filter { q.isBlank() || list[it].name.contains(q.trim(), ignoreCase = true) }
    val units = listOf(1.0 to "m", 0.01 to "cm", 0.001 to "mm")
    AlertDialog(onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text("Traer bloques (${list.size})") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text("Dibujado en", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((v, l) in units) FilterChip(kotlin.math.abs(k - v) < 1e-12, onClick = { k = v }, label = { Text(l) })
                }
                if (list.size > 8) TextBox(q, { q = it }, "Buscar por el nombre", Limits.LABEL)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { for (i in shown) if (i !in chosen) chosen.add(i) }) { Text(if (q.isBlank()) "Todos" else "Los ${shown.size}") }
                    TextButton(onClick = { chosen.clear() }) { Text("Ninguno") }
                    Text("${chosen.size} escogidos", style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(shown, key = { it }) { i ->
                        val f = list[i]
                        val prev = remember(f, k) { El(1, Kind.INSERT, listOf(P(0.0, 0.0)), w = 1.0, parts = BlockImport.parts(f, k).take(400)) }
                        Row(Modifier.fillMaxWidth().clickable { if (i in chosen) chosen.remove(i) else chosen.add(i) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(i in chosen, null)
                            BlockPreview(prev, Modifier.size(44.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.name, maxLines = 2)
                                Text("${f.lines.size} líneas" + (if (f.texts.isNotEmpty()) " · ${f.texts.size} textos" else ""),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = { onOk(chosen.sorted().map { list[it] }, k) }) { Text("Traer") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/**
 * «Mis bloques» de la biblioteca (0.19.0): los propios, para ponerlos ([onInsert], en el editor), cambiarles el nombre o quitarlos,
 * y el botón de traerlos de un archivo.
 */
@Composable
fun MyBlocks(onInsert: ((BlockLib.Item) -> Unit)?, onMsg: (String) -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val all = remember(tick) { BlockLib.all(ctx) }
    var q by remember { mutableStateOf("") }
    val items = all.filter { q.isBlank() || it.name.contains(q.trim(), ignoreCase = true) }
    val import = rememberBlockImport { m -> onMsg(m); tick++ }
    var menu by remember { mutableStateOf<BlockLib.Item?>(null) }
    var renaming by remember { mutableStateOf<BlockLib.Item?>(null) }
    var deleting by remember { mutableStateOf<BlockLib.Item?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Mis bloques (${all.size})", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = import) { Text("Traer de un archivo") }
        }
        if (all.size > 6) TextBox(q, { q = it }, "Buscar en mis bloques", Limits.LABEL)
        Text(if (all.isEmpty()) "Trae bloques de un DXF o DWG, o crea uno: en un plano, escoge lo que va en el bloque y toca «Bloques › Crear bloque»."
            else if (onInsert != null) "Toca uno para ponerlo en el plano." else "Se ponen desde un plano, en «Bloques».",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (b in items) {
            val prev = remember(b) { BlockLib.template(b).copy(id = 1, pts = listOf(P(0.0, 0.0))) }
            Row(Modifier.fillMaxWidth().clickable(enabled = onInsert != null) { onInsert?.invoke(b) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                BlockPreview(prev, Modifier.size(48.dp))
                Spacer(Modifier.width(12.dp))
                Text(b.name, Modifier.weight(1f))
                Box {
                    TextButton(onClick = { menu = b }) { Text("⋮") }
                    DropdownMenu(expanded = menu == b, onDismissRequest = { menu = null }) {
                        DropdownMenuItem(text = { Text("Cambiar el nombre") }, onClick = { menu = null; renaming = b })
                        DropdownMenuItem(text = { Text("Quitar de la biblioteca") }, onClick = { menu = null; deleting = b })
                    }
                }
            }
            HorizontalDivider()
        }
        Spacer(Modifier.height(8.dp))
    }
    renaming?.let { b ->
        var n by remember(b) { mutableStateOf(b.name) }
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text("Nombre del bloque") },
            text = { TextBox(n, { n = it }, "Nombre", Limits.LABEL) },
            confirmButton = { TextButton(enabled = n.isNotBlank(), onClick = { BlockLib.rename(ctx, b.name, n.trim()); renaming = null; tick++ }) { Text("Guardar") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancelar") } })
    }
    deleting?.let { b ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("¿Quitar «${b.name}»?") },
            text = { Text("Sale de la biblioteca. Los que ya están puestos en planos no cambian.") },
            confirmButton = { TextButton(onClick = { BlockLib.remove(ctx, b.name); deleting = null; tick++ }) { Text("Quitar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } })
    }
}

/** El nombre de un bloque nuevo (al crearlo desde lo escogido). */
@Composable
fun BlockNameDialog(onOk: (String) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    var n by remember { mutableStateOf(BlockLib.freeName(BlockLib.all(ctx), "Bloque")) }
    AlertDialog(onDismissRequest = onCancel, title = { Text("Crear bloque") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextBox(n, { n = it }, "Nombre del bloque", Limits.LABEL)
                Text("Lo escogido pasa a ser un solo bloque y queda en la biblioteca («Bloques › Biblioteca») para ponerlo en otros planos.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = n.isNotBlank(), onClick = { onOk(n.trim()) }) { Text("Crear") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}
