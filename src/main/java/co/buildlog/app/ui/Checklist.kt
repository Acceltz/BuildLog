package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import java.text.Normalizer

/**
 * Lista de chequeo del informe (0.22): una tabla ([TableData]) con una columna «Cumple». Es la misma tabla de siempre: no cambia
 * la base ni el PDF; los valores guardados siguen siendo «Sí», «No» y «N/A» (el botón dice «N. A.»).
 */
object Checklist {
    const val YES = "Sí"
    const val NO = "No"
    const val NA = "N/A"
    val answers = listOf(YES, NO, NA)

    /** Lo que dice el botón: «N. A.» para lo guardado como «N/A». */
    fun label(a: String) = if (a == NA) "N. A." else a

    /** Avance: [done] filas respondidas de [total] filas con aspecto. */
    data class Progress(val done: Int, val total: Int) {
        val text get() = "$done de $total"
        val fraction get() = if (total == 0) 0f else done.toFloat() / total
    }

    private val MARKS = Regex("\\p{M}+")
    private fun norm(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase().trim()

    /**
     * La columna de la respuesta: la primera, después del aspecto, cuyo encabezado dice «cumple» (sin importar mayúsculas ni
     * tildes); -1 si la tabla no es una lista de chequeo («Estado» no lo es). La primera columna es siempre el aspecto.
     */
    fun answerCol(t: TableData): Int = t.cols.withIndex().firstOrNull { (k, c) -> k >= 1 && "cumple" in norm(c) }?.index ?: -1

    /** La columna de la observación: la primera que dice «observ»; -1 si no hay. */
    fun noteCol(t: TableData): Int {
        val a = answerCol(t)
        return t.cols.withIndex().firstOrNull { (k, c) -> k >= 1 && k != a && "observ" in norm(c) }?.index ?: -1
    }

    fun isChecklist(t: TableData) = answerCol(t) >= 0

    /** La respuesta de la fila [row] como la guardamos («Sí», «No», «N/A») o "" si no hay (también entiende «si», «NA»…). */
    fun answerOf(t: TableData, row: Int, col: Int = answerCol(t)): String {
        if (col < 0) return ""
        return when (norm(t.rows.getOrNull(row)?.getOrNull(col) ?: "")) {
            "si" -> YES; "no" -> NO; "n/a", "na", "n.a.", "n. a." -> NA; else -> ""
        }
    }

    fun noteOf(t: TableData, row: Int, col: Int = noteCol(t)): String {
        return if (col < 0) "" else t.rows.getOrNull(row)?.getOrNull(col) ?: ""
    }

    /** Filas con aspecto (primera columna escrita): solo esas se responden y cuentan. */
    fun aspectRows(t: TableData): List<Int> = t.rows.indices.filter { t.rows[it].firstOrNull()?.isNotBlank() == true }

    fun progress(t: TableData, col: Int = answerCol(t)): Progress {
        val rows = aspectRows(t)
        return Progress(rows.count { answerOf(t, it, col) != "" }, rows.size)
    }

    private fun setCell(t: TableData, row: Int, col: Int, v: String): TableData {
        if (row !in t.rows.indices || col < 0) return t
        return t.copy(rows = t.rows.mapIndexed { r, cells ->
            if (r != row) cells else List(maxOf(cells.size, col + 1)) { k -> if (k == col) v else cells.getOrElse(k) { "" } }
        })
    }

    /** Pone la respuesta [a] en la fila; si ya era esa, la quita (tocar la escogida la quita). */
    fun withAnswer(t: TableData, row: Int, a: String): TableData {
        val col = answerCol(t)
        if (col < 0 || row !in t.rows.indices) return t
        return setCell(t, row, col, if (answerOf(t, row) == a) "" else a)
    }

    /** Escribe la observación de la fila; sin columna de observación, la tabla queda igual. */
    fun withNote(t: TableData, row: Int, note: String): TableData = setCell(t, row, noteCol(t), note)
}

/** Una opción de [ToneSegments]: lo que dice, su color y lo que lee TalkBack. */
internal data class Seg(val label: String, val tone: Tone, val desc: String)

/**
 * Botones pegados (segmentado): el escogido toma el color de su estado ([StatusColors]: Sí verde, No rojo, N. A. gris; Abierto rojo,
 * En proceso ámbar, Cerrado verde). [selected] = -1: ninguno. Cada botón mide al menos 44 dp de alto.
 */
@Composable
internal fun ToneSegments(options: List<Seg>, selected: Int, enabled: Boolean, modifier: Modifier = Modifier, height: Dp = 44.dp, onPick: (Int) -> Unit) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val shape = RoundedCornerShape(10.dp)
    val line = MaterialTheme.colorScheme.outlineVariant
    Row(modifier.height(height).clip(shape).border(1.dp, line, shape)) {
        options.forEachIndexed { k, o ->
            val on = k == selected
            val (fg, bg) = StatusColors.of(o.tone, dark)
            Box(Modifier.weight(1f).fillMaxHeight().background(if (on) bg else MaterialTheme.colorScheme.surfaceContainerLowest)
                .selectable(selected = on, enabled = enabled, role = Role.RadioButton, onClick = { onPick(k) })
                .semantics { contentDescription = o.desc }, contentAlignment = Alignment.Center) {
                Text(o.label, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, color = if (on) fg else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (k < options.lastIndex) Box(Modifier.width(1.dp).fillMaxHeight().background(line))
        }
    }
}

private val ANSWER_TONES = listOf(Tone.GREEN, Tone.RED, Tone.GRAY)

/**
 * Lo de adentro de la tarjeta de una lista de chequeo (la pantalla del informe pone la tarjeta, ↑ ↓, Editar y ⋮): título y avance,
 * barra y, por fila, el aspecto con Sí / No / N. A. Tocar guarda de una vez; con [readOnly] (informe cerrado) solo se ve.
 * «No» abre la hoja que ofrece dejarlo como hallazgo. Sin `LazyColumn` adentro: va dentro de la lista del informe.
 */
@Composable
fun ChecklistCard(vm: MainVm, item: ItemE, readOnly: Boolean) {
    val table = remember(item.body) { TableData.parse(item.body) }
    // Las columnas de respuesta y de observación se buscan una vez por tarjeta, no por fila.
    val ansCol = remember(item.body) { Checklist.answerCol(table) }
    val noteCol = remember(item.body) { Checklist.noteCol(table) }
    if (ansCol < 0) return
    val progress = Checklist.progress(table, ansCol)
    var noRow by rememberSaveable { mutableIntStateOf(-1) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(item.title.ifBlank { "Lista de chequeo" }, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2)
            Text(progress.text, Modifier.padding(start = 8.dp), fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(progress = { progress.fraction }, Modifier.fillMaxWidth().padding(vertical = 6.dp).height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.outlineVariant)
        for ((n, r) in Checklist.aspectRows(table).withIndex()) {
            val aspect = table.rows[r][0]
            val answer = Checklist.answerOf(table, r, ansCol)
            if (n > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(aspect, Modifier.weight(1f).padding(end = 8.dp), fontSize = 13.sp, maxLines = 3)
                ToneSegments(Checklist.answers.mapIndexed { k, a -> Seg(Checklist.label(a), ANSWER_TONES[k], "$aspect: ${Checklist.label(a)}") },
                    Checklist.answers.indexOf(answer), enabled = !readOnly, modifier = Modifier.width(168.dp)) { k ->
                    val a = Checklist.answers[k]
                    // Sobre la fila de AHORA (no la copia de cuando se dibujó) y con el cambio de una vez.
                    vm.editItem(item.id) { it.copy(body = Checklist.withAnswer(TableData.parse(it.body), r, a).json()) }
                    if (a == Checklist.NO && answer != Checklist.NO) noRow = r
                }
            }
        }
    }
    if (noRow in table.rows.indices) NoSheet(vm, item, noRow, table.rows[noRow][0], Checklist.noteOf(table, noRow, noteCol), noteCol >= 0) { noRow = -1 }
}

/**
 * La hoja de «No»: el «No» ya quedó marcado; aquí se escribe la observación y se escoge si queda como hallazgo (con foto, sin foto)
 * o no. Con algo escrito, tocar fuera o deslizar no la cierra sin preguntar (el «No» queda marcado de todos modos).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoSheet(vm: MainVm, item: ItemE, row: Int, aspect: String, note0: String, hasNoteCol: Boolean, onClose: () -> Unit) {
    var obs by rememberSaveable(row) { mutableStateOf(note0) }
    var askDiscard by rememberSaveable { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val dirty = obs.trim() != note0.trim()
    val dirtyNow by rememberUpdatedState(dirty)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !dirtyNow })

    /** La observación va a la columna de la tabla (si la tiene) y, según el botón, al hallazgo nuevo. Una sola vez por toque. */
    fun finish(then: () -> Unit) {
        if (done) return
        done = true
        if (hasNoteCol && dirty) vm.editItem(item.id) { it.copy(body = Checklist.withNote(TableData.parse(it.body), row, obs.trim()).json()) }
        then(); onClose()
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet, properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
        BackHandler { if (dirtyNow) askDiscard = true else onClose() }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(horizontal = 20.dp)
            .padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                val (fg, bg) = StatusColors.of(Tone.RED, dark)
                Box(Modifier.size(44.dp).background(bg, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { FlagIcon(Modifier.size(22.dp), fg) }
                Column(Modifier.weight(1f)) {
                    Text("«$aspect»: No", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 3)
                    Text("¿Queda como hallazgo para seguirlo?", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextBox(obs, { obs = it }, "Observación", TableData.MAX_CELL, voice = true, singleLine = false, minLines = 2)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { finish { vm.addFinding(item.reportId, item.id, aspect, obs, photo = true) } },
                    Modifier.weight(1.3f).heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)) {
                    Glyph("camera", Modifier.size(18.dp), MaterialTheme.colorScheme.onSecondary)
                    Spacer(Modifier.width(6.dp)); Text("Foto y hallazgo", fontWeight = FontWeight.Bold, maxLines = 1)
                }
                FilledTonalButton(onClick = { finish { vm.addFinding(item.reportId, item.id, aspect, obs, photo = false) } }, Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text("Solo hallazgo", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            TextButton(onClick = { finish { } }, Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) { Text("Solo marcar \"No\"", fontWeight = FontWeight.Bold) }
        }
    }
    if (askDiscard) AlertDialog(onDismissRequest = { askDiscard = false }, properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("¿Cerrar sin guardar lo escrito?") }, text = { Text("El «No» queda marcado, pero la observación no se guarda.") },
        confirmButton = { TextButton(onClick = { askDiscard = false; onClose() }, Modifier.heightIn(min = 48.dp)) { Text("Cerrar", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { askDiscard = false }, Modifier.heightIn(min = 48.dp)) { Text("Seguir escribiendo") } })
}
