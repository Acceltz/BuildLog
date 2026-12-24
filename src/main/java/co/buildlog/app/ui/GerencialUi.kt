package co.buildlog.app.ui

import co.buildlog.app.*
import co.buildlog.app.Gerencial.Light
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/*
 * «Gerencial» (0.32.0; conectada desde la 0.33.0): la lista de contratos (pestaña del Inicio), un contrato y un componente. Solo muestra lo que arma la oficina
 * ([Gerencial]); una sola pantalla sirve para cualquier componente, también para uno que esta versión no conozca.
 */

/** Lo que se pinta: los contratos vistos [today] y de dónde salen ([sample]: los de ejemplo; [office]: la conexión). */
private class Shown(val today: LocalDate, val list: List<Gerencial.Contract>, val sample: Boolean, val office: Office.View)

/** Lo último armado: al pasar de una pantalla a otra no se queda en blanco mientras se vuelve a leer. */
private var last: Triple<LocalDate, Any?, List<Gerencial.Contract>>? = null

/** Los contratos vistos hoy; null mientras se leen. Al volver a la app otro día se arman de nuevo. */
@Composable
private fun rememberContracts(): Shown? {
    val ctx = LocalContext.current
    val v by Office.view.collectAsState()
    var today by remember { mutableStateOf(Gerencial.today()) }
    LifecycleResumeEffect(Unit) { today = Gerencial.today(); onPauseOrDispose { } }
    val sample = remember(v) { !Office.on(ctx) }
    LaunchedEffect(sample) { if (!sample && !v.ready) withContext(Dispatchers.IO) { runCatching { Office.load(ctx) } } }
    if (!sample && !v.ready) return null
    val rows: Any? = if (sample) null else v.conn?.rows
    fun kept() = last?.takeIf { it.first == today && it.second === rows }?.third
    val list by produceState(kept(), today, rows) {
        value = kept() ?: withContext(Dispatchers.IO) { runCatching { if (sample) Gerencial.sample(ctx, today) else Gerencial.read(v.conn?.rows.orEmpty(), today) }.getOrDefault(emptyList()) }.also { last = Triple(today, rows, it) }
    }
    return list?.let { Shown(today, it, sample, v) }
}

@Composable
private fun LightTag(l: Light) {
    if (l != Light.NONE) StatusTag(l.label, tone(l))
}

private fun tone(l: Light) = when (l) { Light.RED -> Tone.RED; Light.AMBER -> Tone.AMBER; Light.GREEN -> Tone.GREEN; else -> Tone.GRAY }

/** Una franja de aviso: los datos de ejemplo o los que están viejos. */
@Composable
private fun Band(text: String, t: Tone) {
    val (fg, bg) = StatusColors.of(t, MaterialTheme.colorScheme.surface.luminance() < 0.5f)
    Surface(Modifier.fillMaxWidth(), color = bg, shape = RoundedCornerShape(12.dp)) { Text(text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = fg) }
}

@Composable
private fun SampleBand() = Band("Datos de ejemplo: estos contratos no existen.", Tone.BLUE)

@Composable
private fun Card(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }

@Composable
private fun Soft(text: String) = Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Head(text: String) = Text(text, Modifier.padding(top = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Un renglón con algo a la derecha (la etiqueta, la fecha); con [onClick], toda la fila se toca y lleva la flecha. */
@Composable
private fun Line(onClick: (() -> Unit)? = null, end: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).heightIn(min = if (onClick != null) 48.dp else 32.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), content = content)
        end()
        if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }

/** Lo ejecutado (la barra) contra lo programado (la raya). */
@Composable
private fun ProgressLine(p: Gerencial.Progress) {
    val scheme = MaterialTheme.colorScheme
    val done = "Ejecutado ${Gerencial.number(p.done)} %"; val plan = "Programado ${Gerencial.number(p.planned)} %"
    Column(Modifier.clearAndSetSemantics { contentDescription = "$done. $plan." }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Soft(done); Soft(plan) }
        Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            fun x(v: Double) = (v / 100).coerceIn(0.0, 1.0).toFloat() * size.width
            val h = 8.dp.toPx(); val top = (size.height - h) / 2; val r = CornerRadius(h / 2)
            drawRoundRect(scheme.surfaceVariant, Offset(0f, top), Size(size.width, h), r)
            drawRoundRect(scheme.primary, Offset(0f, top), Size(x(p.done), h), r)
            val w = 2.dp.toPx(); drawRect(scheme.onSurface, Offset((x(p.planned) - w / 2).coerceIn(0f, size.width - w), 0f), Size(w, size.height))
        }
    }
}

/** La pestaña: los contratos, lo peor primero. Conectada, se actualiza al abrirla (si pasaron 10 minutos) y al deslizar hacia abajo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GerencialList(vm: MainVm, state: LazyListState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val x = rememberContracts() ?: return
    if (x.sample) return Contracts(vm, state, x)
    LifecycleResumeEffect(Unit) {
        val job = scope.launch(Dispatchers.IO) { Office.refresh(ctx, old = true); ensureActive(); Office.markSeen(ctx) }
        onPauseOrDispose { job.cancel() }
    }
    // [pulling] dura un instante aunque falle enseguida (sin señal): si no, la flecha se quedaba pegada sobre la lista.
    var pulling by remember { mutableStateOf(false) }
    PullToRefreshBox(pulling || x.office.busy, {
        pulling = true
        scope.launch { try { withContext(Dispatchers.IO) { Office.refresh(ctx); ensureActive(); Office.markSeen(ctx) }; delay(300) } finally { pulling = false } }
    }, Modifier.fillMaxSize()) { Contracts(vm, state, x) }
}

/** De cuándo es lo que se ve y, si algo falló, qué: siempre arriba de la lista. */
@Composable
private fun Freshness(vm: MainVm, v: Office.View) {
    val s = v.conn ?: return
    val t = v.trouble
    if (t == OfficeLink.Trouble.NONE) return Soft("Actualizado ${Fmt.ago(s.at)}")
    Band(t.text + if (t == OfficeLink.Trouble.GONE) "" else " Ves lo que bajó ${Fmt.ago(s.at)}", Tone.AMBER)
    if (t == OfficeLink.Trouble.PASSWORD) TextButton({ vm.go(Screen.SettingsPart(SettingsPage.OFFICE)) }) { Text("Escribir la contraseña") }
}

/** Cuando no hay contratos que mostrar, por qué. */
private fun nothing(v: Office.View): Pair<String, String> = when {
    v.conn == null -> "Vuelve a conectar Gerencial" to "No se pudo leer lo que estaba guardado en este teléfono. Conéctate otra vez en Configuración › Gerencial."
    v.trouble == OfficeLink.Trouble.GONE -> "Ya no tienes acceso a Gerencial" to "Lo que habías bajado se borró de este teléfono. Tus informes, fotos y planos siguen aquí."
    else -> "Todavía no tienes contratos para ver aquí" to "Quien administra BuildDesk escoge qué contratos ve cada persona."
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Contracts(vm: MainVm, state: LazyListState, x: Shown) {
    val today = x.today; val all = x.list
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 24.dp + LocalBarOverlap.current), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { if (x.sample) SampleBand() else Column { if (x.office.trouble != OfficeLink.Trouble.GONE) Freshness(vm, x.office) } }
        if (all.isEmpty()) item { val (a, b) = nothing(x.office); Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Text(a, fontSize = 16.sp, fontWeight = FontWeight.Bold); Soft(b) } }
        else item { FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Gerencial.counts(all).forEach { (l, t) -> StatusTag(t, tone(l)) } } }
        items(all, key = { it.id }) { c ->
            Card({ vm.go(Screen.Contract(c.id)) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(c.name, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    LightTag(c.light)
                }
                if (!c.unread) Soft(listOf(c.side, Gerencial.ends(c, today)).filter { it.isNotEmpty() }.joinToString(" · "))
                c.progress?.let { ProgressLine(it) }
                Gerencial.headline(c).takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                if (c.stale) Soft(Gerencial.stale(c, today))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Page(vm: MainVm, title: String, light: Light, sample: Boolean, content: @Composable ColumnScope.() -> Unit) =
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle(title) }, navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
            actions = { LightTag(light); Spacer(Modifier.width(12.dp)) })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (sample) SampleBand()
            content()
            Spacer(Modifier.height(12.dp))
        }
    }

/** De cuándo es lo que se ve; si la oficina lleva días sin revisarlo, como aviso. */
@Composable
private fun AsOf(c: Gerencial.Contract, today: LocalDate) {
    if (c.stale) Band(Gerencial.stale(c, today), Tone.AMBER) else c.asOf?.let { Soft("Datos del ${Gerencial.say(it, today)}.") }
    if (c.update) Band("Este contrato trae algo que esta versión no entiende: actualiza BuildLog para verlo completo.", Tone.AMBER)
}

/** Cifras en recuadros, de a dos por fila. */
@Composable
private fun Figures(l: List<Pair<String, String>>) = l.chunked(2).forEach { row ->
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        row.forEach { (name, v) ->
            Surface(Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.padding(10.dp)) { Text(v, fontSize = 17.sp, fontWeight = FontWeight.Bold); Soft(name) }
            }
        }
        if (row.size == 1) Spacer(Modifier.weight(1f))
    }
}

/** Un contrato: por qué está en ese color, sus cifras, lo que viene y sus componentes. */
@Composable
fun ContractScreen(vm: MainVm, id: String) {
    val x = rememberContracts() ?: return
    val today = x.today
    val c = x.list.firstOrNull { it.id == id } ?: return Page(vm, "Contrato", Light.NONE, x.sample) { Text("Este contrato ya no está aquí.") }
    fun open(key: String): (() -> Unit)? = if (c.parts.any { it.key == key }) ({ vm.go(Screen.ContractPart(id, key)) }) else null
    Page(vm, c.name, c.light, x.sample) {
        Text(c.name, fontSize = 16.sp, fontWeight = FontWeight.Bold) // completo: arriba se corta
        listOf(c.code, c.side, c.place, c.state).filter { it.isNotEmpty() }.joinToString(" · ").takeIf { it.isNotEmpty() }?.let { Soft(it) }
        AsOf(c, today)
        if (c.unread) return@Page
        if (c.reasons.isNotEmpty() || c.hidden > 0) {
            Head(if (c.light == Light.RED || c.light == Light.AMBER) "Por qué está en ${c.light.label.lowercase()}" else "Por atender")
            Card {
                c.reasons.forEach { r -> Line(open(r.part), { LightTag(r.light) }) { Text(r.text, fontSize = 14.sp) } }
                if (c.hidden > 0) Soft(Gerencial.hidden(c.hidden))
                if (c.more > 0) Soft("Y ${c.more} más, en BuildDesk.")
            }
        }
        if (c.missing.isNotEmpty()) Soft("Le falta a la ficha: ${c.missing.replaceFirstChar { it.lowercase() }}.")
        val days = Gerencial.days(c, today)
        Figures(listOfNotNull(
            c.progress?.let { "de ${Gerencial.number(it.planned)} % programado" to "${Gerencial.number(it.done)} %" } ?: ("de avance" to "Sin datos"),
            if (days == null) "de terminación" to "Sin fecha" else (if (days < 0) "desde que terminó" else "para terminar") to "${kotlin.math.abs(days)} ${if (kotlin.math.abs(days) == 1L) "día" else "días"}",
            if (c.money) "por cobrar" to Gerencial.millions(c.due) else null,
            "${if (c.findings == 1) "hallazgo" else "hallazgos"} sin cerrar" to "${c.findings}"))
        if (c.next.isNotEmpty()) {
            Head("Lo que viene")
            Card { c.next.forEach { n -> Line(open(n.part), { Soft(Gerencial.say(n.date, today)) }) { Text(n.text, fontSize = 14.sp) } } }
        }
        if (c.parts.isNotEmpty()) {
            Head("Componentes")
            Card { c.parts.forEach { p -> Line(open(p.key), { LightTag(p.light) }) { Text(p.title, fontSize = 14.sp, fontWeight = FontWeight.Bold); if (p.text.isNotEmpty()) Soft(p.text) } } }
        }
    }
}

/** Un componente cualquiera del contrato: sus cifras y sus renglones, como llegaron. */
@Composable
fun ContractPartScreen(vm: MainVm, id: String, key: String) {
    val x = rememberContracts() ?: return
    val today = x.today
    val c = x.list.firstOrNull { it.id == id }
    val p = c?.parts?.firstOrNull { it.key == key } ?: return Page(vm, "Contrato", Light.NONE, x.sample) { Text("Esto ya no está en el contrato.") }
    Page(vm, p.title, p.light, x.sample) {
        Soft(c.name)
        AsOf(c, today)
        if (p.text.isNotEmpty()) Text(p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Figures(p.figures)
        if (p.lines.isEmpty() && p.figures.isEmpty()) Soft("No hay más detalle.")
        if (p.lines.isNotEmpty()) Card {
            p.lines.forEach { l ->
                Line(end = { LightTag(l.light) }) {
                    Text(l.title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (l.sub.isNotEmpty()) Soft(l.sub)
                    // «Hecho» y «falta» con su palabra: el visto solo no lo lee TalkBack.
                    l.steps.forEach { s -> Soft((if (s.done) "✓ " else "○ ") + s.name + (s.date?.let { ": ${Gerencial.say(it, today)}" } ?: if (s.done) "" else ": falta")) }
                }
            }
        }
        if (p.more > 0) Soft("Y ${p.more} más, en BuildDesk.")
    }
}

/** Configuración › Gerencial: los datos de ejemplo, conectarse con la invitación, actualizar, avisar y salir. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GerencialPart(vm: MainVm) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val v by Office.view.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { Office.load(ctx) } } }
    Text("La pestaña «Gerencial» muestra cómo va cada contrato, con lo que se lleva en BuildDesk: qué está en rojo y por qué, avance, pólizas, actas, oficios y hallazgos. Es solo para mirar.",
        Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
    if (!v.ready) return
    val s = v.conn
    if (s == null && v.on) {
        Text("No se pudo leer lo que estaba guardado en este teléfono. Conéctate otra vez o sal de Gerencial.", Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error)
        ConnectForm(null) { vm.message = "Listo: «Gerencial» está en el Inicio" }
        TextButton({ scope.launch(Dispatchers.IO) { runCatching { Office.leave(ctx) } } }, Modifier.heightIn(min = 48.dp)) { Text("Salir de Gerencial", color = MaterialTheme.colorScheme.error) }
        return
    }
    if (s == null) {
        var on by remember { mutableStateOf(Gerencial.sampleOn(ctx)) }
        Sw("Ver con datos de ejemplo", on) { on = it; Gerencial.setOn(ctx, it) }
        Text(if (on) "Está en Inicio, arriba, al lado de «Obra». Los contratos son inventados y no se mezclan con tus proyectos." else "Agrega la pestaña al Inicio, con contratos inventados. No usa internet y no toca tus proyectos.",
            style = MaterialTheme.typography.bodySmall)
        Text("Conectar con BuildDesk", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ConnectForm(null) { vm.message = "Listo: «Gerencial» está en el Inicio" }
        return
    }
    Text(if (v.trouble == OfficeLink.Trouble.GONE) "Sin acceso" else "Conectada", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Text(listOf(s.org, s.email, s.host).filter { it.isNotBlank() }.joinToString("\n"), style = MaterialTheme.typography.bodyMedium)
    if (v.trouble == OfficeLink.Trouble.PASSWORD) PasswordAgain()
    else {
        Freshness(vm, v)
        OutlinedButton({ scope.launch(Dispatchers.IO) { Office.refresh(ctx) } }, enabled = !v.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (v.busy) "Actualizando…" else "Actualizar ahora") }
    }
    var warns by remember { mutableStateOf(Office.warns(ctx)) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) vm.message = "Sin permiso de notificaciones no se puede avisar. Actívalo en los ajustes de Android." }
    Sw("Avisarme si un contrato pasa a rojo", warns) { warns = it; Office.setWarns(ctx, it); if (it && !Reminders.canNotify(ctx)) perm.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    Text("Se actualiza unas cuatro veces al día. El aviso muestra el nombre del contrato.", style = MaterialTheme.typography.bodySmall)
    var changing by rememberSaveable { mutableStateOf(false) } // el escáner puede hacer que Android cierre la app
    var connecting by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    if (changing) { Text("Usar otra invitación", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary); ConnectForm(s.host, { connecting = it }) { changing = false; vm.message = "Listo: «Gerencial» quedó con la invitación nueva" } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Mientras se conecta no hay marcha atrás: «Cancelar» no lo cortaría.
        TextButton({ changing = !changing }, Modifier.heightIn(min = 48.dp), enabled = !connecting) { Text(if (changing) "Cancelar" else "Usar otra invitación") }
        TextButton({ leaving = true }, Modifier.heightIn(min = 48.dp)) { Text("Salir de Gerencial", color = MaterialTheme.colorScheme.error) }
    }
    if (leaving) AlertDialog({ leaving = false }, title = { Text("¿Salir de Gerencial?") },
        text = { Text("Se borran de este teléfono la conexión y los contratos que bajaste. Tus informes, fotos y planos no se tocan. Para volver necesitas la invitación.") },
        confirmButton = { TextButton({ leaving = false; scope.launch(Dispatchers.IO) { runCatching { Office.leave(ctx) } } }) { Text("Salir") } }, dismissButton = { TextButton({ leaving = false }) { Text("Cancelar") } })
}

/** La invitación (pegada o escaneada), a qué servidor va, el correo y la contraseña. [current]: el servidor de ahora, si se cambia. La contraseña no se guarda ni si Android cierra la app. */
@Composable
private fun ConnectForm(current: String?, onBusy: (Boolean) -> Unit = {}, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { if (text.isEmpty()) withContext(Dispatchers.IO) { Office.pending(ctx) }.let { if (text.isEmpty()) text = it } }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var bad by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    val scan = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let { text = it; bad = null } }
    val (inv, why) = remember(text) { try { OfficeInvite.read(text, Office.test(ctx)) to null } catch (e: OfficeInvite.Bad) { null to e.message } }
    Text("Pide la invitación a quien administra BuildDesk en tu empresa.", style = MaterialTheme.typography.bodySmall)
    OutlinedButton({
        scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Escanea la invitación de BuildDesk").setBeepEnabled(false).setOrientationLocked(false))
    }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { Text("Escanear el código QR") }
    OutlinedTextField(text, { text = Limits.cut(it, 4000); bad = null }, Modifier.fillMaxWidth(), label = { Text("…o pega la invitación") }, maxLines = 3, enabled = !busy,
        trailingIcon = if (text.isNotEmpty() && !busy) ({ IconButton({ text = ""; bad = null }) { Icon(Icons.Default.Clear, "Borrar la invitación") } }) else null, isError = text.isNotBlank() && inv == null,
        supportingText = if (text.isNotBlank() && why != null) ({ Text(why) }) else null)
    if (inv != null) {
        Text("Servidor: ${inv.host}", fontWeight = FontWeight.Bold)
        Text(if (inv.code != null) "Si es la primera vez, inventa una contraseña de 8 letras o más. Si ya entraste antes, escribe la misma." else "Entra con el mismo correo y la misma contraseña de BuildDesk.", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(email, { email = Limits.cut(it, 200); bad = null }, Modifier.fillMaxWidth(), label = { Text("Correo") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        PasswordField(password, !busy) { password = it; bad = null }
        bad?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        fun go() {
            busy = true; onBusy(true); bad = null
            scope.launch {
                bad = withContext(Dispatchers.IO) { Office.connect(ctx, text, email, password) }
                busy = false; onBusy(false)
                if (bad == null) { password = ""; onDone() }
            }
        }
        Button({ if (current != null) asking = true else go() }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy && '@' in email && password.length >= 8) { Text(if (busy) "Conectando…" else "Conectar a ${inv.host}") }
        if (asking) AlertDialog({ asking = false }, title = { Text("¿Cambiar a este servidor?") }, text = { Text("Ahora estás en $current. Si entras a ${inv.host}, los contratos de ahora se reemplazan.") },
            confirmButton = { TextButton({ asking = false; go() }) { Text("Cambiar") } }, dismissButton = { TextButton({ asking = false }) { Text("Cancelar") } })
    }
}

@Composable
private fun PasswordField(v: String, enabled: Boolean, onChange: (String) -> Unit) = OutlinedTextField(v, { onChange(Limits.cut(it, 200)) }, Modifier.fillMaxWidth(), label = { Text("Contraseña") }, singleLine = true, enabled = enabled,
    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))

/** El pase ya no sirve: la contraseña otra vez, sin perder lo bajado. */
@Composable
private fun PasswordAgain() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var bad by remember { mutableStateOf<String?>(null) }
    Text("Escribe otra vez tu contraseña para seguir actualizando. Lo que ya bajaste sigue aquí.", style = MaterialTheme.typography.bodyMedium)
    PasswordField(password, !busy) { password = it; bad = null }
    bad?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button({ busy = true; scope.launch { bad = withContext(Dispatchers.IO) { Office.again(ctx, password) }; busy = false; if (bad == null) password = "" } }, Modifier.heightIn(min = 48.dp), enabled = !busy && password.length >= 8) {
        Text(if (busy) "Entrando…" else "Entrar")
    }
}
