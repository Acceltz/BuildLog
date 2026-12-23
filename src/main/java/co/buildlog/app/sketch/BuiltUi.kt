package co.buildlog.app.sketch

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.buildlog.app.Components
import co.buildlog.app.Csv
import co.buildlog.app.DirectoryStore
import co.buildlog.app.Fmt
import co.buildlog.app.Limits
import co.buildlog.app.NoSpace
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.landxml.*
import co.buildlog.app.ui.TextBox
import co.buildlog.app.ui.displayName
import co.buildlog.app.writeOrDelete
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/*
 * «Lo construido» (0.30.0), dentro de «Objetos del diseño»: puntos medidos en obra, escritos o de un archivo de topografía, contra el
 * diseño del LandXML. Las cuentas, en [Built].
 */

private const val LOOSE = "Puntos sueltos"
internal fun shown(group: String) = group.ifEmpty { LOOSE }

/** [start]: un punto recién medido en el plano (en el sistema del esquema): abre de una vez el cuadro para escribir su cota. */
@Composable
fun BuiltScreen(ed: Ed, d: LandData, roles: Map<String, SurfRole>, start: P?, onSee: (Box) -> Unit, onSurface: (String) -> Unit, onReport: (DesignReport, (String) -> Unit) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val base = ed.sk.base ?: return
    val options = remember(d, roles) { Built.options(d, roles) }
    if (options.isEmpty()) { Text("Este plano no trae superficies, secciones ni rasantes: no hay cotas de diseño con qué comparar.", Modifier.padding(16.dp)); return }
    val els = remember(ed.sk.els) { Built.of(ed.sk) }
    var group by remember { mutableStateOf(els.lastOrNull()?.layer ?: "") }
    val groups = (Built.groups(els) + group).distinct()
    val found = base.built[group]?.let { Built.find(options, it) }; val opt = found ?: options[0]
    val mine = remember(els, group) { els.filter { it.layer == group } }
    val many = d.alignments.size > 1

    // Lo comparado, con contra qué: al cambiar el diseño escogido no se ve por un momento el resultado del anterior.
    var made by remember { mutableStateOf<Pair<Any, List<Built.Row>>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val key = listOf(d, group, opt.key, base.fit)
    LaunchedEffect(key, mine) {
        error = null
        try { made = key to withContext(Dispatchers.Default) { Built.compare(d, mine, opt.target, base.fit::inverse) { !isActive } } }
        catch (e: OutOfMemoryError) { error = "La comparación no cupo en la memoria de este teléfono." }
    }
    val rows = made?.takeIf { it.first == key }?.second

    val o = SketchPrefs.opts(ctx)
    var up by remember { mutableStateOf(o.tolUp) }; var down by remember { mutableStateOf(o.tolDown) }
    fun tolOf(s: String) = Built.number(s)?.takeIf { it in 0.0..100.0 }
    val tol = Built.Tol((tolOf(up) ?: tolOf(o.tolUp) ?: 0.0) / 100, (tolOf(down) ?: tolOf(o.tolDown) ?: 0.0) / 100)
    LaunchedEffect(up, down) { if (tolOf(up) != null && tolOf(down) != null) SketchPrefs.update(ctx) { it.copy(tolUp = up, tolDown = down) } }

    var add by remember { mutableStateOf(start != null) }
    /** El punto de «Medir»: es de un solo uso, el siguiente se pone en su propio sitio. */
    var from by remember { mutableStateOf(start) }
    var edit by remember { mutableStateOf<El?>(null) }
    var newGroup by remember { mutableStateOf(false) }
    var drop by remember { mutableStateOf(false) }
    var onlyBad by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var file by remember { mutableStateOf<Pair<String, Built.Survey>?>(null) }
    /** Guarda y, si el plano estaba emitido, lo dice: los puntos se ven en él. */
    fun save(s: Sketch): String {
        if (s.els == ed.sk.els && s.layers == ed.sk.layers) return ""
        val rev = ed.sk.issued?.takeIf { !PlanIssue.isDraft(ed.sk) }?.rev
        ed.commit(s)
        return if (rev != null) " El plano queda en borrador de la Rev ${rev + 1} hasta que lo emitas." else ""
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) scope.launch {
            busy = true; said = null
            try { file = withContext(Dispatchers.IO) { readSurvey(ctx, uri) } }
            catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { said = e.message }
            catch (e: Exception) { said = "No se pudo leer el archivo." }
            catch (e: OutOfMemoryError) { said = "El archivo no cupo en la memoria de este teléfono." }
            finally { busy = false }
        }
    }

    // Fijo arriba: con la lista corrida hacia abajo no se veía.
    said?.let { Text(it, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (els.isEmpty()) Text("Agrega puntos medidos en obra con su cota: la app dice cuánto quedaron por encima o por debajo del diseño y si pasan la tolerancia.", style = MaterialTheme.typography.bodyMedium)
                Button({ said = null; add = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Agregar un punto") }
                OutlinedButton({ said = null; runCatching { pick.launch(arrayOf("*/*")) }.onFailure { said = "No hay una app para escoger archivos" } }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
                    Text(if (busy) "Un momento…" else "Abrir archivo de topografía") }
                if (els.isEmpty()) Small("El archivo es un CSV o un texto con número, norte, este y cota.")
                Pick("Grupo", shown(group), groups.map { shown(it) } + "Nuevo grupo…") { if (it < groups.size) { group = groups[it]; said = null } else newGroup = true }
                Pick("Comparar contra", opt.label, options.map { it.label }) { i -> said = null; ed.sk.base?.let { b -> ed.planLook(b.copy(built = b.built + (group to options[i].key))) } }
                if (found == null && base.built[group] != null) Text("Lo que comparabas con este grupo ya no está en el plano: escoge contra qué se compara.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Text("Tolerancia de la especificación", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Por encima (cm)", up, { up = it }, if (tolOf(up) == null) "De 0 a 100" else null, Modifier.weight(1f))
                    NumField("Por debajo (cm)", down, { down = it }, if (tolOf(down) == null) "De 0 a 100" else null, Modifier.weight(1f))
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        if (mine.isEmpty()) return@LazyColumn
        if (rows == null) { if (error == null) item { Busy("Comparando…") }; return@LazyColumn }
        val sum = Built.sum(rows, tol); val notes = notes(d, opt.target, roles)
        val bad = rows.filter { r -> r.diff.let { it == null || !tol.ok(it) } }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((k, v) in Built.rows(sum)) InfoRow(k, v)
                    if (sum.far > 0) Text(far(sum.far), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    for (t in notes) Small(t)
                    Button({
                        val title = Limits.cut("Lo construido contra el diseño" + if (group.isEmpty()) "" else ": $group", Limits.ITEM_TITLE)
                        val tables = Built.tables(rows, tol, many); val shown = tables.sumOf { it.rows.size }
                        val text = listOf("Calculado por BuildLog con las cotas medidas en obra.", "Diseño: ${opt.label}.",
                            "Tolerancia: ${Geom.numShort(tol.up * 100)} cm por encima y ${Geom.numShort(tol.down * 100)} cm por debajo.") + Built.rows(sum).map { (k, v) -> "$k: $v." } +
                            notes + listOfNotNull(far(sum.far).takeIf { sum.far > 0 }, (if (tables.isEmpty()) "Todos los puntos cumplen; por ser tantos, no se pone la tabla."
                                else if (shown < bad.size) "La tabla lleva los primeros $shown de los ${bad.size} puntos que no cumplen o no se pudieron comparar."
                                else "La tabla lleva $shown de los ${rows.size} puntos: los que no cumplen o no se pudieron comparar.").takeIf { shown < rows.size })
                        onReport(DesignReport(listOf(Components.Part(title, text.joinToString("\n"))) + tables.mapIndexed { i, t -> Components.Part(if (tables.size == 1) title else "$title (${i + 1} de ${tables.size})", table = t) }, what = "la comparación")) { said = it }
                    }, Modifier.fillMaxWidth().heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)) { Text("Al informe") }
                    if (mine.size >= 3) OutlinedButton({ onSurface(group) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Armar una superficie con estos puntos") }
                    OutlinedButton({
                        if (!busy) { busy = true; said = null; scope.launch {
                            try { SketchFiles.share(ctx, withContext(Dispatchers.IO) { builtFiles(ctx, ed.sk, base, mine).also { SketchFiles.keep(ctx, ed.sk, it) } }, ed.sk.title) }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { said = if (NoSpace.matches(e)) NoSpace.MESSAGE else "No se pudieron armar los archivos." }
                            finally { busy = false }
                        } }
                    }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { Text("Enviar los puntos a Civil 3D") }
                    Small("Van en LandXML y en un texto (número, norte, este, cota, descripción), en metros. No cambian el diseño: se suman como puntos.")
                }
            }
        }
        if (bad.isNotEmpty() && bad.size < rows.size) item { FilterChip(onlyBad, { onlyBad = !onlyBad }, { Text("Solo los que no cumplen o no se compararon (${bad.size})") }, Modifier.heightIn(min = 48.dp)) }
        items(if (onlyBad && bad.isNotEmpty()) bad else rows, key = { it.el.id }) { r ->
            Card(Modifier.fillMaxWidth().clickable(onClickLabel = "Cambiar el punto") { edit = r.el }) {
                Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.el.name.ifBlank { "Punto" }, style = MaterialTheme.typography.titleSmall)
                        Small(Built.where(r, many))
                        Text("Medida ${Built.z(r.z)}" + (r.design?.let { " · diseño ${Built.z(it)}" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                        Verdict(r, tol)
                    }
                    TextButton({ onSee(Box(r.at.x, r.at.y, r.at.x, r.at.y)) }, Modifier.heightIn(min = 48.dp)) { Text("Ver") }
                }
            }
        }
        item { OutlinedButton({ drop = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Quitar los puntos de este grupo") } }
    }

    if (add) PointBox(ed, d, base, null, from, group, rows, tol, { s -> save(s).also { from = null } }) { add = false; from = null }
    edit?.let { e -> PointBox(ed, d, base, e, null, group, rows, tol, { s -> said = save(s).trim().ifEmpty { null }; "" }) { edit = null } }
    file?.let { (name, sv) -> SurveyBox(ed, d, base, name, sv, onSave = { s, g, t -> file = null; group = g; said = t + save(s) }) { file = null } }
    if (newGroup) {
        var t by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { newGroup = false }, title = { Text("Nuevo grupo") },
            text = { TextBox(t, { t = it }, "Nombre", Limits.LABEL, placeholder = "Subrasante", hint = "Cada grupo se compara contra su propio diseño.") },
            confirmButton = { TextButton({ group = Built.group(ed.sk, t); newGroup = false; said = null }, enabled = Built.group(ed.sk, t).isNotEmpty()) { Text("Crear") } },
            dismissButton = { TextButton({ newGroup = false }) { Text("Cancelar") } })
    }
    if (drop) AlertDialog(onDismissRequest = { drop = false }, title = { Text("¿Quitar los puntos?") },
        text = { Text((if (mine.size == 1) "Se quita el punto" else "Se quitan los ${mine.size} puntos") + " de «${shown(group)}» del plano. Con «Deshacer», en el editor, vuelven.") },
        confirmButton = { TextButton({ drop = false; val ids = mine.map { it.id }.toHashSet(); said = "Puntos quitados." + save(ed.sk.copy(els = ed.sk.els.filterNot { it.id in ids })) }) { Text("Quitar") } },
        dismissButton = { TextButton({ drop = false }) { Text("Cancelar") } })
}

@Composable
private fun Verdict(r: Built.Row, tol: Built.Tol) {
    val f = r.diff
    if (f == null) { Text(r.why ?: "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    val ok = tol.ok(f)
    Text(Built.cm(f).replaceFirstChar { it.uppercase() } + if (ok) " · Cumple" else " · No cumple", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
        color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
}

private fun far(n: Int) = (if (n == 1) "1 punto está" else "$n puntos están") + " a más de ${Geom.numShort(Built.FAR)} m del diseño: revisa el punto y la coma, la cota de referencia y contra qué se compara."

/** Lo que hay que saber del diseño con que se compara: va en la pantalla y en el informe. */
private fun notes(d: LandData, t: Built.Target, roles: Map<String, SurfRole>): List<String> = when (t) {
    is Built.Target.Surface -> listOfNotNull("Se compara contra el terreno y no contra el diseño: «Cumple» aquí no dice si quedó bien construido.".takeIf { LandQuery.role(d, t.i, roles) == SurfRole.GROUND },
        "Se compara contra una superficie armada con puntos medidos y no contra el diseño.".takeIf { d.surfaces[t.i].made },
        "Con cotas de superficie cambiadas en BuildLog: no es el diseño original.".takeIf { changed(d, t.i) },
        "La rasante cambiada en BuildLog no mueve las superficies: esta comparación no incluye ese cambio.".takeIf { gradeChanged(d) })
    is Built.Target.Axis -> listOfNotNull(
        if (t.line == null) "La rasante solo sirve para puntos a menos de ${Geom.num(Built.AXIS_OFF)} m del eje." else "Entre dos secciones, la cota de diseño se arma con las dos, según la distancia a cada una.",
        "Con la rasante cambiada en BuildLog: no es el diseño original.".takeIf { d.original?.alignments?.none { it === d.alignments[t.i] } == true })
}

/**
 * Agregar un punto ([old] nulo) o cambiarlo. Uno nuevo va en [at] (medido en el plano), por abscisa y distancia al eje o por coordenadas;
 * al guardarlo dice cómo quedó y sigue abierto para el siguiente.
 */
@Composable
private fun PointBox(ed: Ed, d: LandData, base: PlanBase, old: El?, at: P?, group: String, rows: List<Built.Row>?, tol: Built.Tol, save: (Sketch) -> String, onClose: () -> Unit) {
    val axes = d.alignments
    var byAxis by remember { mutableStateOf(axes.isNotEmpty()) }
    var i by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(old?.name ?: ed.sk.nextName(Kind.POINT)) }
    var z by remember { mutableStateOf(old?.lv?.let { Geom.num(it, 3) } ?: "") }
    var sta by remember { mutableStateOf("") }; var off by remember { mutableStateOf("0") }; var right by remember { mutableStateOf(true) }
    var e by remember { mutableStateOf("") }; var n by remember { mutableStateOf("") }
    var last by remember { mutableStateOf<Long?>(null) }; var note by remember { mutableStateOf("") }
    val zv = Built.number(z)?.takeIf { kotlin.math.abs(it) <= 10_000 }
    // Dónde queda, en el sistema del esquema.
    // Con una ecuación de abscisa hacia atrás la misma abscisa existe en dos sitios: hay que escoger.
    val twice = if (byAxis && axes.isNotEmpty()) Geom.parseAbscisa(sta)?.let { axes[i].internalsOf(it) }.orEmpty() else emptyList()
    var nth by remember(sta, i) { mutableStateOf<Int?>(null) }
    val k = if (twice.size > 1) nth?.let { twice.getOrNull(it) } else twice.firstOrNull()
    var full by remember { mutableStateOf(false) }
    // Las coordenadas se escriben como están en el plano recibido o, si se ubicó con otro sistema, también como las del mapa.
    val two = ed.sk.geo && !base.fit.isIdentity
    var plan by remember { mutableStateOf(!ed.sk.geo || (two && base.epsg == 0)) }
    val spot: P? = when {
        old != null -> old.pts[0]
        at != null -> at
        byAxis && axes.isNotEmpty() -> { val o = Built.number(off)?.takeIf { it >= 0 }; if (k == null || o == null) null
            else LandQuery.along(axes[i], k)?.let { (c, dir) -> base.fit.map(c + P(dir.y, -dir.x) * (if (right) o else -o)) } }
        else -> { val x = Built.number(e); val y = Built.number(n); if (x == null || y == null) null else P(x, y).let { if (plan) base.fit.map(it) else it } }
    }
    val number = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    AlertDialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(if (old != null) "Punto medido" else "Agregar un punto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows?.firstOrNull { it.el.id == last }?.let { r ->
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.medium) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) { Text("${r.el.name} guardado", style = MaterialTheme.typography.titleSmall); Small(Built.where(r, axes.size > 1)); Verdict(r, tol); if (note.isNotBlank()) Small(note.trim()) }
                    }
                }
                if (old == null && at == null) {
                    if (axes.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(byAxis, { byAxis = true }, { Text("Por abscisa") }, Modifier.heightIn(min = 48.dp))
                        FilterChip(!byAxis, { byAxis = false }, { Text("Por coordenadas") }, Modifier.heightIn(min = 48.dp))
                    }
                    if (byAxis && axes.isNotEmpty()) {
                        if (axes.size > 1) Pick("Eje", axes[i].name, axes.map { it.name }) { i = it }
                        TextBox(sta, { sta = it }, "Abscisa", Limits.STATION, placeholder = "K0+340", hint = if (sta.isNotBlank() && twice.isEmpty()) "Esa abscisa no está en el eje" else null)
                        if (twice.size > 1) {
                            Small("El eje tiene esa abscisa en dos sitios (ecuación de abscisa). ¿Cuál es?")
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                twice.forEachIndexed { q, s -> FilterChip(nth == q, { nth = q }, { Text("A ${Coords.meters(s - axes[i].staStart, 0)} m del comienzo") }, Modifier.heightIn(min = 48.dp)) }
                            }
                        }
                        TextBox(off, { off = it }, "Distancia al eje (m)", Limits.STATION, keyboard = number,
                            hint = if (off.isNotBlank() && (Built.number(off) ?: -1.0) < 0) "Un número sin signo: el lado se escoge abajo" else "Mirando hacia donde crecen las abscisas")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!right, { right = false }, { Text("Izquierda") }, Modifier.heightIn(min = 48.dp))
                            FilterChip(right, { right = true }, { Text("Derecha") }, Modifier.heightIn(min = 48.dp))
                        }
                    } else {
                        if (two) Pick("Coordenadas", if (plan) "Las del plano recibido" else "Las del mapa", listOf("Las del plano recibido", "Las del mapa (${ed.sk.crs.short})")) { plan = it == 0 }
                        TextBox(e, { e = it }, "Este (m)", Limits.STATION, keyboard = number, hint = if (e.isNotBlank() && Built.number(e) == null) "No es un número válido" else null)
                        TextBox(n, { n = it }, "Norte (m)", Limits.STATION, keyboard = number, hint = if (n.isNotBlank() && Built.number(n) == null) "No es un número válido" else if (plan) "Las del plano recibido" else "En ${ed.sk.crs.short}")
                    }
                }
                if (full) Text("Ya hay ${Coords.meters(Built.MAX.toDouble(), 0)} puntos medidos en este plano: no caben más.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                TextBox(z, { z = it }, "Cota medida (m)", Limits.STATION, keyboard = number,
                    hint = if (z.isBlank()) "La del nivel o la topografía: la altura del GPS del teléfono no sirve" else if (zv == null) "No es un número válido" else "Cota ${Built.z(zv)} m")
                TextBox(name, { name = it }, "Nombre del punto", Built.NAME,
                    hint = if (old == null && ed.sk.els.any { it.lv != null && it.kind == Kind.POINT && it.layer == group && it.name == name.trim() }) "Ya hay uno con ese nombre en el grupo: se reemplaza" else null)
            }
        },
        confirmButton = {
            TextButton({
                if (old != null) { save(ed.sk.copy(els = ed.sk.els.map { if (it.id == old.id) it.copy(name = name.trim(), lv = if (z == Geom.num(old.lv!!, 3)) old.lv else zv) else it })); onClose() }
                else if (spot != null && zv != null) {
                    val next = Built.put(ed.sk, listOf(Built.New(name.trim(), spot, zv)), group)
                    if (Built.of(next).size > Built.MAX) full = true
                    else { full = false; note = save(next); last = next.els.last().id; z = ""; name = ed.sk.nextName(Kind.POINT) }
                }
            }, enabled = zv != null && spot != null) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                if (old != null) TextButton({ save(ed.sk.copy(els = ed.sk.els.filterNot { it.id == old.id })); onClose() }) { Text("Quitar") }
                TextButton(onClose) { Text(if (last != null) "Cerrar" else "Cancelar") }
            }
        })
}

/** Lo leído del archivo de topografía antes de agregarlo: qué columnas son, en cuáles coordenadas y a qué grupo van. */
@Composable
private fun SurveyBox(ed: Ed, d: LandData, base: PlanBase, file: String, sv: Built.Survey, onSave: (Sketch, String, String) -> Unit, onClose: () -> Unit) {
    // Las coordenadas del plano recibido y, si se ubicó con otro sistema, las del mapa.
    val two = ed.sk.geo && !base.fit.isIdentity
    val maps = remember(base.fit, two) { listOf<(P) -> P>({ it }) + if (two) listOf<(P) -> P>(base.fit::inverse) else emptyList() }
    val box = base.box?.let { Box(it[0], it[1], it[2], it[3]) }
    val first = remember(sv) { Built.guess(sv, box, maps) }
    var layout by remember(sv) { mutableStateOf(first.first) }
    var m by remember(sv) { mutableIntStateOf(first.second) }
    var group by remember(sv) { mutableStateOf(Built.propose(file)) }
    val (pts, bad) = remember(sv, layout) { sv.read(layout) }
    val inside = remember(pts, m) { Built.inside(pts, box?.grow(maxOf(20.0, maxOf(box.w, box.h) * 0.1)), maps[m]) }
    // Como quedaría: así se cuentan los que se reemplazan.
    val g = Built.group(ed.sk, group)
    val next = remember(ed.sk, pts, m, g) { Built.put(ed.sk, pts.map { p -> Built.New(p.name, if (m == 0) base.fit.map(p.at) else p.at, p.z, p.num) }, g) }
    val total = Built.of(next).size; val gone = Built.of(ed.sk).size + pts.size - total
    AlertDialog(onDismissRequest = onClose, title = { Text("Puntos de topografía") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${pts.size} ${if (pts.size == 1) "punto" else "puntos"} en «$file».", style = MaterialTheme.typography.bodyLarge)
                if (sv.layouts.size > 1) Pick("Columnas", layout.label, sv.layouts.map { it.label }) { layout = sv.layouts[it] }
                if (two) Pick("Coordenadas", if (m == 0) "Las del plano recibido" else "Las del mapa", listOf("Las del plano recibido", "Las del mapa (${ed.sk.crs.short})")) { m = it }
                pts.firstOrNull()?.let { p -> Small("El primero: ${p.name.ifBlank { "sin número" }} · N ${Coords.meters(p.at.y)} · E ${Coords.meters(p.at.x)} · cota ${Built.z(p.z)}") }
                if (box != null && pts.isNotEmpty() && inside < pts.size) Text(if (inside == 0) "Ninguno cae sobre el diseño: revisa las columnas y las coordenadas." else "$inside de ${pts.size} caen sobre el diseño.",
                    style = MaterialTheme.typography.bodyMedium, color = if (inside == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if (bad.isNotEmpty()) Small("No se ${if (bad.size == 1) "pudo leer 1 línea" else "pudieron leer ${bad.size} líneas"} (la ${bad.take(5).joinToString(", ")}${if (bad.size > 5) "…" else ""}): les falta un número o la cota no es posible.")
                if (total > Built.MAX) Text("No caben: en un plano van hasta ${Coords.meters(Built.MAX.toDouble(), 0)} puntos medidos. Divide el archivo.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                TextBox(group, { group = it }, "Grupo", Limits.LABEL, hint = "Uno por capa o por tramo: subrasante, base…")
                if (gone > 0) Text("En ese grupo ya estaban $gone de estos puntos: se reemplazan. Si es otro tramo, cambia el nombre del grupo.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton({
            onSave(next, g, (if (pts.size == 1) "1 punto agregado." else "${pts.size} puntos agregados.") + if (gone > 0) " Reemplazados: $gone." else "")
        }, enabled = pts.isNotEmpty() && total <= Built.MAX) { Text("Agregar") } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}

/** El nombre y lo leído de [uri]; con [IllegalArgumentException], el mensaje para el usuario. */
private fun readSurvey(c: Context, uri: Uri): Pair<String, Built.Survey> {
    val b = try { c.contentResolver.openInputStream(uri)!!.use { DirectoryStore.read(it, 4 * 1024 * 1024) } }
        catch (e: IOException) { throw if (e.message?.startsWith("el archivo pesa") == true) IllegalArgumentException("El archivo pesa más de 4 MB y en un plano van hasta ${Coords.meters(Built.MAX.toDouble(), 0)} puntos medidos. Divide el archivo.") else e }
    require(!(b.size > 1 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte())) { "Es un libro de Excel: guárdalo como CSV y ábrelo de nuevo." }
    val s = Built.survey(Csv.decode(b))
    require(s != null) { "Ahí no hay puntos: el archivo debe traer número, norte, este y cota en columnas." }
    require(s.size <= 2 * Built.MAX) { "Trae ${Coords.meters(s.size.toDouble(), 0)} líneas y en un plano van hasta ${Coords.meters(Built.MAX.toDouble(), 0)} puntos medidos. Divide el archivo." }
    return displayName(c, uri).ifBlank { "Topografía" } to s
}

private fun builtFiles(c: Context, s: Sketch, b: PlanBase, els: List<El>): List<File> {
    val (xml, text) = Built.files(s, b, els, "BuildLog " + co.buildlog.app.Updates.installedName(c))
    val name = SketchFiles.fileName(s) + " - puntos medidos" + els.firstOrNull()?.layer.orEmpty().let { if (it.isEmpty()) "" else " - " + Fmt.safeFileName(it, "grupo") }
    return listOf(File(SketchFiles.dir(c), "$name.xml") to xml, File(SketchFiles.dir(c), "$name.csv") to text).map { (f, t) -> writeOrDelete(f) { f.writeText(t, Charsets.UTF_8) }; f }
}
