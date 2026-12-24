package co.buildlog.app.ui

import co.buildlog.app.*
import co.buildlog.app.Gerencial.Light
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/*
 * «Gerencial» (0.32.0): la lista de contratos (pestaña del Inicio), un contrato y un componente. Solo muestra lo que arma la oficina
 * ([Gerencial]); una sola pantalla sirve para cualquier componente, también para uno que esta versión no conozca.
 */

/** Lo último leído: al pasar de una pantalla a otra no se queda en blanco mientras se vuelve a leer. */
private var last: Pair<LocalDate, List<Gerencial.Contract>>? = null

/** Los contratos vistos hoy; null mientras se leen. Al volver a la app otro día se arman de nuevo. */
@Composable
private fun rememberContracts(): Pair<LocalDate, List<Gerencial.Contract>>? {
    val ctx = LocalContext.current
    var today by remember { mutableStateOf(Gerencial.today()) }
    LifecycleResumeEffect(Unit) { today = Gerencial.today(); onPauseOrDispose { } }
    return produceState<Pair<LocalDate, List<Gerencial.Contract>>?>(last?.takeIf { it.first == today }, today) {
        value = (today to withContext(Dispatchers.IO) { runCatching { Gerencial.sample(ctx, today) }.getOrDefault(emptyList()) }).also { last = it }
    }.value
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

/** La pestaña: los contratos, lo peor primero. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GerencialList(vm: MainVm, state: LazyListState) {
    val (today, all) = rememberContracts() ?: return
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 24.dp + LocalBarOverlap.current), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { SampleBand() }
        item { FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Gerencial.counts(all).forEach { (l, t) -> StatusTag(t, tone(l)) } } }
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
private fun Page(vm: MainVm, title: String, light: Light, content: @Composable ColumnScope.() -> Unit) =
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle(title) }, navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
            actions = { LightTag(light); Spacer(Modifier.width(12.dp)) })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SampleBand()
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
    val (today, all) = rememberContracts() ?: return
    val c = all.firstOrNull { it.id == id } ?: return Page(vm, "Contrato", Light.NONE) { Text("Este contrato ya no está aquí.") }
    fun open(key: String): (() -> Unit)? = if (c.parts.any { it.key == key }) ({ vm.go(Screen.ContractPart(id, key)) }) else null
    Page(vm, c.name, c.light) {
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
    val (today, all) = rememberContracts() ?: return
    val c = all.firstOrNull { it.id == id }
    val p = c?.parts?.firstOrNull { it.key == key } ?: return Page(vm, "Contrato", Light.NONE) { Text("Esto ya no está en el contrato.") }
    Page(vm, p.title, p.light) {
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

/** Configuración › Gerencial. */
@Composable
fun GerencialPart() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(Gerencial.on(ctx)) }
    Text("La pestaña «Gerencial» muestra cómo va cada contrato, con lo que se lleva en BuildDesk: qué está en rojo y por qué, avance, pólizas, actas, oficios y hallazgos. Es solo para mirar.",
        Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
    Sw("Ver con datos de ejemplo", on) { on = it; Gerencial.setOn(ctx, it) }
    Text(if (on) "Está en Inicio, arriba, al lado de «Obra». Los contratos son inventados y no se mezclan con tus proyectos." else "Agrega la pestaña al Inicio, con contratos inventados. No usa internet y no toca tus proyectos.",
        style = MaterialTheme.typography.bodySmall)
    Text("Conectarla con tus contratos llega en una próxima versión.", style = MaterialTheme.typography.bodySmall)
}
