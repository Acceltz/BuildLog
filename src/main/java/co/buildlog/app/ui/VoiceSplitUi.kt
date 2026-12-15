package co.buildlog.app.ui

import co.buildlog.app.*
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Interruptor del dictado repartido (Configuración › Dictado por voz); encendido de fábrica. */
object SplitPrefs {
    private const val KEY = "dictadoRepartido"
    fun on(c: Context) = c.getSharedPreferences("app", 0).getBoolean(KEY, true)
    fun set(c: Context, v: Boolean) = c.getSharedPreferences("app", 0).edit().putBoolean(KEY, v).apply()
}

/** Lo del dictado repartido en el editor de un texto: lo dictado, cómo se repartiría y lo que se puede deshacer. */
class SplitState {
    var said by mutableStateOf("")
    var pieces by mutableStateOf<List<VoiceSplit.Piece>>(emptyList())
    var undo by mutableStateOf<Undo?>(null)
    /** Cómo estaban el texto abierto y las otras partes antes de aplicar. */
    class Undo(val body: String, val items: List<ItemE>)

    /** Lo recién dictado: si todo se queda aquí, se agrega como siempre; si no, se muestra cómo se repartiría. */
    fun dictated(said: String, parts: List<VoiceSplit.Part>, here: Long, body: String, setBody: (String) -> Unit) {
        val plan = VoiceSplit.plan(said, parts, here)
        if (plan.all { it.to == here }) setBody(Limits.cut(VoiceSplit.join(body, said), Limits.BODY))
        else { this.said = said; pieces = plan }
    }
}

/**
 * «Así lo repartiría:»: cada frase con su destino, y «Aplicar», «Todo aquí» (como el dictado de siempre) o «Cambiar» (elegir el
 * destino de cada frase). Después de aplicar, «Deshacer» durante unos segundos.
 */
@Composable
fun SplitCard(st: SplitState, vm: MainVm, all: List<ItemE>, parts: List<VoiceSplit.Part>, here: Long, body: String, setBody: (String) -> Unit) {
    st.undo?.let { u ->
        LaunchedEffect(u) { delay(8000); if (st.undo === u) st.undo = null }
        Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium) {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(if (u.items.isEmpty()) "Agregado aquí." else "Repartido en ${u.items.size + 1} partes del informe.",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { u.items.forEach { vm.saveItem(it) }; setBody(u.body); st.undo = null }) { Text("Deshacer") }
            }
        }
    }
    if (st.pieces.isEmpty()) return
    val applied = remember(st.pieces, parts, body) { VoiceSplit.apply(st.pieces, parts, here, body) }
    var changing by remember(st.said) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Así lo repartiría:", style = MaterialTheme.typography.titleSmall)
            st.pieces.forEachIndexed { k, pc ->
                Column {
                    Text("«${pc.text}»", style = MaterialTheme.typography.bodyMedium)
                    if (changing) TargetPick(parts, here, pc.to) { to -> st.pieces = st.pieces.toMutableList().also { it[k] = pc.copy(to = to) } }
                    else Text("→ " + applied.notes.getOrElse(k) { "" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val now = VoiceSplit.apply(st.pieces, parts, here, body)
                    val olds = now.bodies.keys.mapNotNull { id -> all.firstOrNull { it.id == id } }
                    olds.forEach { o -> vm.saveItem(o.copy(body = now.bodies.getValue(o.id))) }
                    st.undo = SplitState.Undo(body, olds)
                    setBody(now.here)
                    st.pieces = emptyList()
                }) { Text("Aplicar") }
                OutlinedButton(onClick = { setBody(Limits.cut(VoiceSplit.join(body, st.said), Limits.BODY)); st.pieces = emptyList() }) { Text("Todo aquí") }
                TextButton(onClick = { changing = !changing }) { Text(if (changing) "Listo" else "Cambiar") }
            }
        }
    }
}

/** A qué parte va una frase: «Aquí (este texto)» o cualquier texto o tabla del informe. */
@Composable
private fun TargetPick(parts: List<VoiceSplit.Part>, here: Long, to: Long, onPick: (Long) -> Unit) {
    var open by remember { mutableStateOf(false) }
    fun label(p: VoiceSplit.Part?) = if (p == null || p.id == here) "Aquí (este texto)"
        else (p.title.ifBlank { "Sin título" }) + if (p.type == "table") " (tabla)" else ""
    Box {
        OutlinedButton(onClick = { open = true }) { Text("→ " + label(parts.firstOrNull { it.id == to }) + " ▾", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        DropdownMenu(open, { open = false }) {
            (listOfNotNull(parts.firstOrNull { it.id == here }) + parts.filter { it.id != here }).forEach { p ->
                DropdownMenuItem({ Text(label(p), maxLines = 2, overflow = TextOverflow.Ellipsis) }, { onPick(p.id); open = false })
            }
        }
    }
}
