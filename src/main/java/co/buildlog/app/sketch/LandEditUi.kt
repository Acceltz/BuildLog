package co.buildlog.app.sketch

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.buildlog.app.Limits
import co.buildlog.app.NoSpace
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanStore
import co.buildlog.app.sketch.landxml.*
import co.buildlog.app.ui.TextBox
import co.buildlog.app.writeOrDelete
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/*
 * Cambiar el diseño de un LandXML desde el teléfono (0.29.0): lo tocado en el plano, las cotas de una superficie, los quiebres de la
 * rasante, la lista de cambios y el archivo que se le devuelve a Civil 3D. Las cuentas, en [LandEdits]; el archivo, en [LandXmlEdit].
 */

/** Un dato con número en un cuadro de cambio: [was] lo de ahora (m; nulo: no trae), escrito en [k] unidades por metro. */
private class Num(val label: String, val was: Double?, val k: Double = 1.0, val elev: Boolean = true) {
    val first = was?.let { if (elev) Geom.num(it) else LandEdits.mm(it) }.orEmpty()
    var text by mutableStateOf(first)
    /** Un diámetro en mm no lleva tres decimales: «1.200» son mil doscientos. */
    private fun read() = LandEdits.number(if (elev) text else text.trim().replace(Regex("\\.(?=\\d{3}(\\D|$))"), ""))
    /** Lo nuevo, o nulo si no se tocó: lo que no se toca conserva todos sus decimales. */
    val now: Double? get() = if (text.trim() == first) null else read()?.div(k)
    val bad: Boolean get() = text.trim() != first && read().let { it == null || abs(it) > 20_000 || !elev && it < 10 }
}

private const val CHECK = " Revisa el punto y la coma."

@Composable
private fun NumBox(f: Num) {
    val now = f.now; val d = if (now != null && f.was != null) now - f.was else null
    TextBox(f.text, { f.text = it }, f.label, Limits.STATION, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), hint = when {
        f.bad -> if (f.text.isBlank()) "Escribe un número" else "No es un número válido"
        now != null && f.was == null && f.elev -> "Queda en la cota ${Coords.meters(now)} m."
        d == null || !f.elev || abs(d) < 0.005 -> null
        else -> (if (d > 0) "Sube " else "Baja ") + Coords.meters(abs(d)) + " m." + if (abs(d) > 20) CHECK else ""
    })
}

@Composable
private fun EditBox(title: String, ok: Boolean, onSave: () -> Unit, onClose: () -> Unit, extra: (@Composable () -> Unit)? = null, body: @Composable ColumnScope.() -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = body) },
        confirmButton = { TextButton(onSave, enabled = ok) { Text("Guardar") } },
        dismissButton = { Row { extra?.invoke(); TextButton(onClose) { Text("Cancelar") } } })
}

/** El cuadro para cambiar [t] del diseño [data] (lo de ahora, con los cambios ya hechos). [onSave] recibe los cambios. */
@Composable
fun LandEditDialog(data: LandData, t: LandTarget, onSave: (List<LandEdit>) -> Unit, onClose: () -> Unit) {
    when (t) {
        is LandTarget.Struct -> {
            val s = remember(t) { data.structs.firstOrNull { it.network == t.net && it.name == t.name } } ?: return
            val rim = remember(t) { Num("Cota de tapa (m)", s.rim) }; val sump = remember(t) { Num("Cota de fondo (m)", s.sump) }
            val inv = remember(t) { s.inverts.entries.filter { e -> data.pipes.count { it.network == t.net && it.name == e.key } <= 1 }.sortedBy { it.key }.map { it.key to Num("Batea de ${it.key} (m)", it.value) } }
            val all = listOf(rim, sump).filter { it.was != null } + inv.map { it.second }
            EditBox("Pozo ${s.name}", all.none { it.bad } && all.any { it.now != null }, {
                onSave(listOf(LandEdit.Struct(t.net, t.name, rim.now, sump.now, inv.mapNotNull { (k, f) -> f.now?.let { k to it } }.toMap())))
            }, onClose) {
                for (f in all) NumBox(f)
                val zs = inv.mapNotNull { it.second.now ?: it.second.was }; val low = zs.minOrNull(); val high = zs.maxOrNull(); val top = rim.now ?: rim.was; val bottom = sump.now ?: sump.was
                if (high != null && top != null && high >= top) Small("Ojo: una batea queda por encima de la tapa.")
                if (low != null && bottom != null && low < bottom - 0.005) Small("Ojo: una batea queda por debajo del fondo.")
            }
        }
        is LandTarget.Pipe -> {
            val p = remember(t) { data.pipes.firstOrNull { it.network == t.net && it.name == t.name } } ?: return
            val dia = remember(t) { Num("Diámetro (mm)", p.dia, 1000.0, elev = false) }
            val a = remember(t) { Num("Batea en ${p.from ?: "el comienzo"} (m)", p.invA) }; val b = remember(t) { Num("Batea en ${p.to ?: "el final"} (m)", p.invB) }
            val all = listOf(dia, a, b).filter { it.was != null }
            EditBox("Tubo ${p.name}", all.none { it.bad } && all.any { it.now != null }, {
                onSave(listOfNotNull(dia.now?.let { LandEdit.Pipe(t.net, t.name, it) },
                    a.now?.let { v -> p.from?.let { LandEdit.Struct(t.net, it, inv = mapOf(p.name to v)) } }, b.now?.let { v -> p.to?.let { LandEdit.Struct(t.net, it, inv = mapOf(p.name to v)) } }))
            }, onClose) {
                for (f in all) NumBox(f)
                val za = a.now ?: a.was; val zb = b.now ?: b.was; val len = (p.b - p.a).len()
                if (za != null && zb != null && len > 0.01) InfoRow("Pendiente", Geom.num((za - zb) / len * 100) + " %")
                if (p.dia != null) Small("En Civil 3D el tubo toma el diámetro más parecido de la lista de piezas del dibujo.")
            }
        }
        is LandTarget.Point -> {
            val p = remember(t) { data.points.firstOrNull { it.name == t.name && it.at == t.at } } ?: return
            val z = remember(t) { Num("Cota (m)", p.z) }
            var code by remember(t) { mutableStateOf(p.code) }; var desc by remember(t) { mutableStateOf(p.desc) }
            EditBox("Punto ${p.name}", !z.bad && (z.now != null || code.trim() != p.code || desc.trim() != p.desc), {
                onSave(listOf(LandEdit.Point(t.name, t.at, z.now, code.trim().takeIf { it != p.code }, desc.trim().takeIf { it != p.desc })))
            }, onClose) {
                NumBox(z)
                TextBox(code, { code = it }, "Código", LandXmlParse.MAX_NAME)
                TextBox(desc, { desc = it }, "Descripción", LandXmlParse.MAX_NAME)
            }
        }
        is LandTarget.Surf -> if (t.at != null && t.surface != null) VertexBox(data.surfaces.getOrNull(t.surface) ?: return, t.at, onSave, onClose) else AreaBox(data, t, onSave, onClose)
    }
}

@Composable
private fun VertexBox(s: LxSurface, at: P, onSave: (List<LandEdit>) -> Unit, onClose: () -> Unit) {
    val v by produceState<Pair<P, Double>?>(null, s, at) { value = withContext(Dispatchers.Default) { LandEdits.vertex(s, at) } }
    val hit = v
    val f = remember(hit) { hit?.let { Num("Cota (m)", it.second) } }
    EditBox("Cota de «${s.name}»", f != null && !f.bad && f.now != null, { if (hit != null) f?.now?.let { onSave(listOf(LandEdit.Vertex(s.name, hit.first, it, hit.second))) } }, onClose) {
        if (hit == null || f == null) { Busy("Buscando el punto…"); return@EditBox }
        Small("Se cambia el punto de la superficie más cercano a donde tocaste: está a ${Geom.num(hypot(hit.first.x - at.x, hit.first.y - at.y))} m. Los triángulos que lo tocan se acomodan solos.")
        NumBox(f)
    }
}

/** Las cotas de una superficie completa o de un área medida: subir, bajar o dejar en una cota. */
@Composable
private fun AreaBox(data: LandData, t: LandTarget.Surf, onSave: (List<LandEdit>) -> Unit, onClose: () -> Unit) {
    val list = remember(data) { data.surfaces.indices.filter { data.surfaces[it].nTri > 0 && LandEdits.oneSurface(data, it) } }
    var i by remember { mutableStateOf(t.surface ?: list.singleOrNull()) }
    var mode by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("") }
    val s = i?.let { data.surfaces.getOrNull(it) }
    val shape = t.shape
    val long = shape != null && shape.size > LandEdits.MAX_SHAPE
    val n by produceState<Int?>(null, s, shape) { value = null; if (s != null && !long) value = withContext(Dispatchers.Default) { LandEdits.count(s, shape) } }
    val v = LandEdits.number(text)
    val fine = v != null && if (mode == 2) abs(v) <= 20_000 else v > 0 && v <= 1000
    EditBox(if (shape != null) "Cotas del área" else "Cotas de toda la superficie", s != null && fine && (n ?: 0) > 0, {
        if (s != null && v != null) onSave(listOf(LandEdit.Area(s.name, shape, mode == 2, if (mode == 1) -v else v, n ?: 0)))
    }, onClose) {
        if (t.surface == null) Pick("Superficie", s?.name, list.map { LandLayers.surface(data, it) }) { i = list[it] } else Text("«${s?.name.orEmpty()}»", style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Subir", "Bajar", "Dejar en una cota").forEachIndexed { k, l -> FilterChip(mode == k, { mode = k }, { Text(l) }, Modifier.heightIn(min = 48.dp)) }
        }
        TextBox(text, { text = it }, if (mode == 2) "Cota (m)" else "Cuánto (m)", Limits.STATION, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            hint = if (text.isNotBlank() && !fine) "No es un número válido" else if (v != null && mode < 2 && v > 20) "Son ${Coords.meters(v)} m." + CHECK
                else if (v != null && mode == 2) "Queda en la cota ${Coords.meters(v)} m." + if (s != null && abs(v - s.xyz[2]) > 20) CHECK else "" else null)
        when {
            long -> Small("El área tiene demasiadas esquinas: mídela con menos puntos.")
            list.isEmpty() -> Small("Las superficies de este plano no se pueden cambiar: no traen nombre o se llaman igual.")
            s == null -> Small("Escoge la superficie.")
            n == null -> Small("Contando los puntos…")
            n == 0 -> Small("Dentro del área no hay puntos de esta superficie. Marca un área más grande, o toca el plano para cambiar el punto más cercano.")
            else -> Small("Cambian ${LandObjects.count(n!!)} ${if (n == 1) "punto" else "puntos"} de la superficie." + if (shape != null) " Los de afuera no se mueven: en el borde queda una rampa." else "")
        }
    }
}

/** Cambiar, agregar ([k] nulo, en la abscisa [at]) o quitar un quiebre de la rasante de [a]. */
@Composable
fun PviDialog(a: LxAlignment, k: Int?, at: Double, onSave: (LandEdit) -> Unit, onClose: () -> Unit) {
    val pr = a.design() ?: return
    val l = remember(pr) { LandEdits.pvis(pr) }
    val p = remember(pr, k) { k?.let { l.getOrNull(it) } ?: Pvi(at, LandQuery.grade(pr, at) ?: (if (at > l.last().sta) l.last() else l.first()).z) }
    val end = k != null && (k == 0 || k == l.lastIndex)
    val sta0 = remember(p) { LandObjects.station(a, p.sta) }
    var sta by remember(p) { mutableStateOf(sta0) }
    val z = remember(p) { Num("Cota (m)", p.z) }
    val len0 = remember(p) { if (p.lenIn + p.lenOut > 0) Geom.num(p.lenIn + p.lenOut) else "0" }
    var len by remember(p) { mutableStateOf(len0) }
    val s = if (sta == sta0) p.sta else Geom.parseAbscisa(sta)?.let { a.internalOf(it, p.sta) }
    val c = if (len.trim() == len0) p.lenIn + p.lenOut else LandEdits.number(len)?.takeIf { it >= 0 }
    val new = if (s == null || c == null || z.bad) null else Pvi(s, z.now ?: p.z, if (len.trim() == len0) p.lenIn else c / 2, if (len.trim() == len0) p.lenOut else c / 2)
    val rest = if (k == null) l else l.filterIndexed { i, _ -> i != k }
    // El que pasa a ser punta queda sin curva; la que el archivo ya traía en una punta no se toca.
    fun ends(n: List<Pvi>) = n.mapIndexed { i, q -> if (i == 0 && q.sta != l.first().sta || i == n.lastIndex && q.sta != l.last().sta) q.copy(lenIn = 0.0, lenOut = 0.0) else q }
    val sorted = new?.let { (rest + it).sortedBy { q -> q.sta } }
    val next = sorted?.let { ends(it) }
    val i = sorted?.indexOf(new) ?: -1
    // Una punta con curva no existe: le falta una de las dos pendientes.
    val wrong = next?.let { n -> LandEdits.problem(a, n, l) ?: if (!end && (i == 0 || i == n.lastIndex) && c!! > 0) "El primer quiebre y el último no llevan curva." else null }
    fun grade(n: List<Pvi>) = LandEdit.Grade(a.name, pr.name, n)
    EditBox(if (k == null) "Quiebre nuevo" else "Quiebre de la rasante", next != null && wrong == null && (k == null || new != p), { next?.let { onSave(grade(it)) } }, onClose,
        extra = if (k != null && l.size > 2 && LandEdits.problem(a, ends(rest), l) == null) ({ TextButton({ onSave(grade(ends(rest))) }) { Text("Quitar", color = MaterialTheme.colorScheme.error) } }) else null) {
        TextBox(sta, { sta = it }, "Abscisa", Limits.STATION, placeholder = "K0+340", hint = if (s == null) "Escribe una abscisa del eje, como K0+340" else null)
        NumBox(z)
        if (!end) TextBox(len, { len = it }, "Largo de la curva (m)", Limits.STATION, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), hint = if (c == null) "No es un número válido" else "0: sin curva")
        if (next != null) {
            fun g(x: Pvi, y: Pvi) = Geom.num((y.z - x.z) / (y.sta - x.sta) * 100) + " %"
            if (wrong == null) { if (i > 0) InfoRow("Pendiente que llega", g(next[i - 1], next[i])); if (i < next.lastIndex) InfoRow("Pendiente que sale", g(next[i], next[i + 1])) }
            if (wrong == null) a.ground()?.let { LandQuery.groundAt(it, new.sta) }?.let { t -> val h = t - (LandQuery.grade(LandEdits.profile(pr.name, next), new.sta) ?: new.z); InfoRow(if (h >= 0) "Corte" else "Relleno", Geom.num(abs(h)) + " m") }
        }
        wrong?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
    }
}

/** «Cambios»: lo que se ha cambiado, quitar uno o todos, y el archivo para Civil 3D. */
@Composable
fun ChangesScreen(ed: Ed, data: LandData) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val base = ed.sk.base ?: return
    val edits = base.edits; val o = data.original ?: data
    val told by produceState<List<LandEdits.Told>?>(null, edits, o) { value = withContext(Dispatchers.Default) { edits.map { LandEdits.tell(o, it, edits) } } }
    var ask by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (edits.isEmpty()) { item { Text("No hay cambios: el plano está como llegó.", style = MaterialTheme.typography.bodyMedium) }; return@LazyColumn }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("El archivo que recibiste no se toca. Para que el diseñador vea los cambios, envíale el LandXML: trae solo lo cambiado. Las superficies, los ejes y las redes llevan «(BuildLog)» en el nombre: en Civil 3D no reemplazan los suyos.",
                    style = MaterialTheme.typography.bodyMedium)
                if (edits.any { it is LandEdit.Grade }) Small("Con la rasante cambiada, las secciones que ves aquí son aproximadas y las superficies no se mueven. El corredor lo tiene que volver a generar el diseñador.")
                if (edits.any { it is LandEdit.Surf }) Small("Las superficies armadas con puntos medidos llegan a Civil 3D como superficies nuevas, con sus triángulos.")
                if (edits.any { it is LandEdit.Point }) Small("Los puntos conservan su número: al importarlos, Civil 3D pregunta qué hacer con los repetidos.")
                Button({
                    if (!busy) {
                        busy = true; said = null
                        scope.launch {
                            said = try {
                                val (f, miss) = withContext(Dispatchers.IO) { landXmlFile(ctx, ed.sk, base, o) { !isActive }.also { SketchFiles.keep(ctx, ed.sk, listOf(it.first)) } }
                                SketchFiles.share(ctx, listOf(f), ed.sk.title)
                                if (miss == 0) null else "$miss ${if (miss == 1) "cambio no se encontró" else "cambios no se encontraron"} en el archivo original y no ${if (miss == 1) "va" else "van"} en el LandXML."
                            } catch (e: CancellationException) { throw e
                            } catch (e: DxfError) { e.message
                            } catch (e: OutOfMemoryError) { "No alcanzó la memoria del teléfono."
                            } catch (e: Exception) { if (NoSpace.matches(e)) NoSpace.MESSAGE else "No se pudo armar el LandXML." }
                            finally { busy = false }
                        }
                    }
                }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { Text(if (busy) "Armando el LandXML…" else "Enviar a Civil 3D (LandXML)") }
                said?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            }
        }
        val l = told
        if (l == null || l.size != edits.size) item { Busy("Leyendo los cambios…") }
        else items(l.size) { i ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(l[i].title, style = MaterialTheme.typography.titleSmall); for (t in l[i].lines) Text(t, style = MaterialTheme.typography.bodyMedium) }
                    TextButton({ said = null; ed.planEdits(edits.filterIndexed { k, _ -> k != i }) }, Modifier.heightIn(min = 48.dp)) { Text("Quitar") }
                }
            }
        }
        item { OutlinedButton({ ask = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Volver al diseño original") } }
    }
    if (ask) AlertDialog(onDismissRequest = { ask = false }, title = { Text("¿Volver al diseño original?") },
        text = { Text(if (edits.size == 1) "Se quita el cambio que hiciste." else "Se quitan los ${edits.size} cambios que hiciste" + (if (edits.any { it is LandEdit.Surf }) ", también las superficies que armaste con puntos medidos. Los puntos se quedan." else ".")) },
        confirmButton = { TextButton({ ask = false; said = null; ed.planEdits(emptyList()) }) { Text("Quitar los cambios") } }, dismissButton = { TextButton({ ask = false }) { Text("Cancelar") } })
}

/** El LandXML con los cambios de [b], en la carpeta de compartir, y cuántos no se encontraron en el archivo guardado. */
private fun landXmlFile(c: Context, s: Sketch, b: PlanBase, o: LandData, cancelled: () -> Boolean): Pair<File, Int> {
    val src = PlanStore.file(PlanStore.dir(c), b.file)?.takeIf { it.isFile } ?: throw DxfError("El archivo del plano no está en este teléfono: no se puede armar el LandXML.")
    val f = File(SketchFiles.dir(c), SketchFiles.fileName(s) + " - cambios BuildLog.xml")
    val miss = writeOrDelete(f) {
        src.inputStream().use { i -> f.bufferedWriter().use { w -> LandXmlEdit.write(i, o, b.edits, w, DxfLimits.forDevice(null), cancelled = cancelled) } }
            .also { if (it.size == b.edits.size) throw DxfError("Ningún cambio se encontró en el archivo original: no hay nada que enviar.") }
    }
    return f to miss.size
}
