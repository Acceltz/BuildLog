package co.buildlog.app.sketch

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import co.buildlog.app.sketch.dxfin.PlanBaseJson
import co.buildlog.app.sketch.dxfin.PlanMissing
import co.buildlog.app.sketch.dxfin.PlanXref
import kotlinx.coroutines.launch

/** Lo que falta del plano de fondo abierto (nulo si no hay plano o no falta nada). */
@Composable
fun rememberMissing(st: PlanState): PlanMissing.Summary? {
    val d = st.drawing
    return remember(d) { d?.let { PlanMissing.of(it.info) }?.takeIf { !it.isEmpty } }
}

/** El aviso ámbar del editor: «N cosas no se ven». Al tocarlo se abre la hoja. */
@Composable
fun PlanMissingNotice(st: PlanState, modifier: Modifier = Modifier) {
    val m = rememberMissing(st) ?: return
    Surface({ st.missingSheet = true }, modifier.padding(start = 8.dp, top = 6.dp).heightIn(min = 44.dp), shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // 0.23 (diseño p23): «N cosas no se ven · Ver», con «Ver» en negrita (abre la hoja).
            Text(noticeText(m.total), style = MaterialTheme.typography.labelLarge)
            Text(" · Ver", style = MaterialTheme.typography.labelLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }
    }
}

/** «1 cosa no se ve» / «12 cosas no se ven»: el aviso ámbar sin el «· Ver». */
fun noticeText(total: Int): String = if (total == 1) "1 cosa no se ve" else "${PlanMissing.fmt(total)} cosas no se ven"

/** La hoja «Lo que el plano no muestra»: qué falta, con nombres sencillos, y el pedido listo para copiar y mandar a la oficina. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanMissingSheet(ed: Ed, st: PlanState, say: (String) -> Unit) {
    val d = st.drawing
    val m = rememberMissing(st)
    if (d == null || m == null) { LaunchedEffect(Unit) { st.missingSheet = false }; return }
    val ctx = LocalContext.current
    var pdf by remember { mutableStateOf(false) }
    // «Buscar el plano» de una referencia externa (0.24.0): a cuál se le busca, si se está leyendo (la hoja no se cierra mientras
    // tanto: «Cancelar» detiene la copia y la lectura) y cuánto va.
    val scope = rememberCoroutineScope()
    var forKey by rememberSaveable { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    var readPart by remember { mutableFloatStateOf(-1f) }
    val cancel = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val k = forKey
        if (uri != null && k != null && !reading) scope.launch {
            reading = true; readPart = -1f; cancel.set(false)
            try {
                val (ok, msg) = attachXref(ctx, uri, k, ed, st, cancelled = { cancel.get() }, progress = { readPart = it })
                say(msg)
                if (ok) st.missingSheet = false
            } catch (e: kotlinx.coroutines.CancellationException) {
                if (cancel.get()) say("Búsqueda cancelada") else throw e
            } finally { reading = false; readPart = -1f }
        }
    }
    val request = PlanMissing.request(m, ed.sk.base?.name ?: "", pdf && m.hasSheets)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !reading })
    ModalBottomSheet(onDismissRequest = { if (!reading) st.missingSheet = false }, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Lo que el plano no muestra", style = MaterialTheme.typography.titleLarge)
            val drawn = d.lines.count + d.points.count + d.texts.size
            Text(PlanMissing.readLine(drawn, d.info.readMs), style = MaterialTheme.typography.bodyMedium)
            if (m.xrefs.isNotEmpty()) {
                Text("Falta un plano pegado", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                Text("Este plano usa otros archivos que no vinieron con él:", style = MaterialTheme.typography.bodyMedium)
                // Los que se pueden pegar (se sabe dónde van) llevan «Buscar»; m.xrefs sale de d.info.xrefs en el mismo orden.
                val canPaste = d.xrefUses.map { it.key }.toSet()
                for ((i, x) in m.xrefs.withIndex()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("• $x", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    val k = d.info.xrefs.getOrNull(i)?.let { PlanXref.key(it) }
                    if (k != null && k in canPaste) TextButton({
                        forKey = k
                        runCatching { pick.launch(arrayOf("*/*")) }.onFailure { say("No hay una app para escoger archivos") }
                    }, Modifier.heightIn(min = 48.dp), enabled = !reading) { Text("Buscar") }
                }
                if (m.more > 0) Text("y ${PlanMissing.fmt(m.more)} más", style = MaterialTheme.typography.bodyLarge)
                if (reading) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (readPart in 0f..1f) LinearProgressIndicator({ readPart }, Modifier.weight(1f))
                    else LinearProgressIndicator(Modifier.weight(1f))
                    TextButton({ cancel.set(true) }, Modifier.heightIn(min = 48.dp)) { Text("Cancelar") }
                }
                else if (canPaste.isNotEmpty()) Text("Si ese plano está en el teléfono, búscalo: queda pegado a este, en su sitio.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PastedPlans(ed, st)
            if (m.items.isNotEmpty()) Text("Lo que no se dibuja", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            for (item in m.items) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(item.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Text(PlanMissing.fmt(item.count), style = MaterialTheme.typography.bodyLarge)
                }
                item.note?.let { n -> Text(n, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (m.hasSheets) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(pdf, role = Role.Checkbox) { pdf = it },
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(pdf, null)
                Text("Pedir el PDF de las hojas")
            }
            Text("Pedido para la oficina", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Text(request, Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            }
            Text("La app no lo envía: cópialo y mándalo por el medio que uses.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button({ copyRequest(ctx, request); say("Pedido copiado") }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Copiar el pedido") }
            TextButton({ st.missingSheet = false }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !reading) { Text("Cerrar") }
        }
    }
}

/**
 * «Planos pegados» (0.24.0): los planos de la app que se le pegaron a las referencias externas del plano, de qué esquema salieron y
 * «Quitar» (si no es el que va: un plano viejo o de otro proyecto que se llama igual). Quitado, la referencia vuelve a faltar y se
 * puede buscar el que va; «Deshacer» lo vuelve a poner.
 */
@Composable
fun PastedPlans(ed: Ed, st: PlanState) {
    val list = st.pasted
    if (list.isEmpty() || ed.sk.base == null) return
    Text("Planos pegados", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
    for (p in list) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(p.key, style = MaterialTheme.typography.bodyLarge)
            Text(p.from?.let { "Del esquema «$it», porque se llama igual" } ?: "Lo buscaste tú",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton({ ed.planXref(p.key, PlanBaseJson.NO_XREF) }, Modifier.heightIn(min = 48.dp)) { Text("Quitar") }
    }
}

private fun copyRequest(ctx: Context, s: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Pedido a la oficina", s))
}
