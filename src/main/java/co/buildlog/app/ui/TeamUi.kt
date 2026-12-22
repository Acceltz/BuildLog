package co.buildlog.app.ui

import co.buildlog.app.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeamScreen(vm: MainVm) {
    val ctx = LocalContext.current
    var team by remember(DirectoryStore.version) { mutableStateOf(TeamStore.load(ctx)) } // la pantalla «¿Quién eres?» también lo cambia
    fun save(t: TeamConfig?) {
        val firstTime = t != null && t.member.isNotBlank() && team?.member.isNullOrBlank()
        if (t == null) { Sync.cancel(ctx); TeamStore.clear(ctx) } else TeamStore.save(ctx, t)
        if (t != null && (t.refresh != team?.refresh || t.dir != team?.dir)) DirectoryStore.refresh(ctx)
        team = t
        Sync.schedule(ctx)
        if (firstTime) Sync.now(ctx) // trae la lista de proyectos de una vez
    }
    var menu by remember { mutableStateOf(false) }
    var showLog by rememberSaveable { mutableStateOf(false) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle("Equipo Dropbox y subidas") },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
            actions = {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más") }
                    DropdownMenu(menu, { menu = false }) {
                        if (team != null) DropdownMenuItem(text = { Text("Registro de subidas") }, onClick = { menu = false; showLog = true })
                        DropdownMenuItem(text = { Text("Ayuda") }, onClick = { menu = false; showHelp = true })
                    }
                }
            })
    }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val t = team
            if (t == null) NoTeam(vm) { save(it) }
            else if (t.member.isBlank()) MemberName(t) { save(it) }
            else TeamStatus(vm, t, { save(it) }, { save(null) })
        }
    }
    if (showLog) UploadLogDialog { showLog = false }
    if (showHelp) AlertDialog(onDismissRequest = { showHelp = false }, title = { Text("Cómo suben los archivos") },
        text = { Text(helpText(team)) }, confirmButton = { TextButton(onClick = { showHelp = false }) { Text("Entendido") } })
}

/** Lo que explica «Ayuda» del ⋮ (antes iba siempre a la vista, arriba de la pantalla). */
private fun helpText(t: TeamConfig?): String {
    val me = t?.member?.takeIf { it.isNotBlank() }?.let { TeamRules.memberFolder(it) } ?: "<tu nombre>"
    return "Con un equipo, cada ingeniero sube sus informes en PDF a una carpeta del Dropbox del administrador, solo con un código. " +
        "Los ingenieros no necesitan cuenta de Dropbox.\n\nEn la carpeta de Dropbox de cada proyecto vinculado se suben: los informes a " +
        "Informes › $me, los planos emitidos (PDF, DXF y LandXML) a Planos › $me y los videos de la cámara a Videos › $me. Cada cambio " +
        "sube un archivo nuevo; nada se reemplaza ni se borra.\n\nLa app solo sube archivos y lee los nombres de las carpetas de proyecto: no cambia ni borra nada del Dropbox del equipo. Pero el código, " +
        "usado por fuera de la app, sí permitiría borrar o reemplazar archivos de la carpeta del equipo (Dropbox guarda lo borrado al " +
        "menos 30 días): no lo compartas fuera del equipo. " +
        "Si se corta la señal, lo que falta sube solo cuando vuelva, y un video a medias sigue donde iba."
}

/** «Registro de subidas»: lo que dijeron las últimas sincronizaciones. */
@Composable
private fun UploadLogDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val log = remember { Sync.log(ctx) }
    val now = remember { System.currentTimeMillis() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Registro de subidas") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (log.isEmpty()) Text("Todavía no hay subidas registradas en esta versión.")
                log.forEach { e ->
                    Column {
                        Text(Fmt.ago(e.at, now), style = MaterialTheme.typography.labelMedium,
                            color = if (e.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                        Text(e.msg, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } })
}

@Composable
private fun NoTeam(vm: MainVm, onTeam: (TeamConfig) -> Unit) {
    val mode = vm.teamMode
    Text("Con un equipo, cada ingeniero sube sus informes en PDF a una carpeta del Dropbox del administrador, " +
        "solo con un código. Los ingenieros no necesitan cuenta de Dropbox.", style = MaterialTheme.typography.bodyMedium)
    if (mode == "") {
        Button(onClick = { vm.teamMode = "join" }, Modifier.fillMaxWidth().coach("team_join")) { Text("Unirme a un equipo con un código") }
        OutlinedButton(onClick = { vm.teamMode = "admin" }, Modifier.fillMaxWidth().coach("team_admin")) { Text("Crear un equipo (administrador)") }
    }
    if (mode == "join") JoinTeam(onTeam) { vm.teamMode = "" }
    if (mode == "admin") CreateTeam(onTeam, onCancel = { vm.teamMode = "" })
}

@Composable
private fun JoinTeam(onTeam: (TeamConfig) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    var code by rememberSaveable { mutableStateOf("") }
    fun use(c: String) {
        val t = TeamStore.parse(c)
        if (t == null) Toast.makeText(ctx, "Ese código no es válido", Toast.LENGTH_LONG).show() else onTeam(t)
    }
    val scan = rememberLauncherForActivityResultCompat(ScanContract()) { r -> r.contents?.let { use(it) } }
    Text("Unirme a un equipo", style = MaterialTheme.typography.titleMedium)
    Text("Al unirte, tus informes en PDF (con sus fotos, fechas y, si está activa, la ubicación GPS), tus planos emitidos y los " +
        "videos de la cámara se suben al Dropbox del administrador del equipo. Únete solo a equipos de tu empresa o contratante.",
        style = MaterialTheme.typography.bodySmall)
    Button(onClick = {
        scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Escanea el código del equipo")
            .setBeepEnabled(false).setOrientationLocked(false))
    }, Modifier.fillMaxWidth().coach("team_scan")) { Text("Escanear el código QR") }
    OutlinedTextField(code, { code = it }, label = { Text("…o pega el código") }, modifier = Modifier.fillMaxWidth().coach("team_paste"), minLines = 2)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = code.isNotBlank(), onClick = { use(code) }) { Text("Unirme") }
        TextButton(onClick = onCancel) { Text("Cancelar") }
    }
}

/** Crear el equipo o, con [renew], volver a autorizar para tener un código nuevo (el anterior ya se anuló). */
@Composable
private fun CreateTeam(onTeam: (TeamConfig) -> Unit, onCancel: () -> Unit, renew: TeamConfig? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var appKey by rememberSaveable { mutableStateOf(renew?.appKey ?: "") }
    var verifier by rememberSaveable { mutableStateOf(Dropbox.newVerifier()) }
    var code by rememberSaveable { mutableStateOf("") }
    var teamName by rememberSaveable { mutableStateOf(renew?.team ?: "") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Text(if (renew == null) "Crear un equipo" else "Código nuevo del equipo", style = MaterialTheme.typography.titleMedium)
    if (renew != null) Text("El código anterior ya no sirve. Autoriza de nuevo en Dropbox con la misma cuenta para crear el código nuevo.",
        style = MaterialTheme.typography.bodySmall)
    Text("1. Copia el «App key» de tu app en dropbox.com/developers.")
    OutlinedTextField(appKey, { appKey = it.trim() }, label = { Text("App key") }, singleLine = true, modifier = Modifier.fillMaxWidth().coach("team_appkey"))
    Text("2. Autoriza en Dropbox. Al final Dropbox te muestra un código: cópialo.")
    Button(enabled = appKey.isNotBlank(), modifier = Modifier.coach("team_authorize"), onClick = {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Dropbox.authorizeUrl(appKey, verifier))))
    }) { Text("Abrir Dropbox para autorizar") }
    Text("3. Pega el código y ponle nombre al equipo.")
    OutlinedTextField(code, { code = it.trim() }, label = { Text("Código de Dropbox") }, singleLine = true, modifier = Modifier.fillMaxWidth().coach("team_code"))
    OutlinedTextField(teamName, { teamName = it }, label = { Text("Nombre del equipo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(enabled = !busy && appKey.isNotBlank() && code.isNotBlank() && teamName.isNotBlank(), onClick = {
            busy = true; error = null
            scope.launch {
                try {
                    val refresh = withContext(Dispatchers.IO) { Dropbox.exchange(appKey, code, verifier) }
                    onTeam(renew?.copy(appKey = appKey, refresh = refresh, team = teamName.trim(), admin = true, revoked = false)
                        ?: TeamConfig(appKey, refresh, teamName.trim(), admin = true))
                } catch (e: Exception) {
                    error = "No se pudo vincular: ${e.message}. Vuelve a autorizar (paso 2) y pega el código nuevo."
                    verifier = Dropbox.newVerifier(); code = ""
                }
                busy = false
            }
        }) { Text(if (busy) "Vinculando…" else "Vincular") }
        TextButton(onClick = onCancel) { Text("Cancelar") }
    }
}

@Composable
private fun MemberName(t: TeamConfig, onSave: (TeamConfig) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    Text("Equipo «${t.team}»", style = MaterialTheme.typography.titleMedium)
    Text("¿Con qué nombre aparecerán tus archivos? En la carpeta de Dropbox de cada proyecto se crean carpetas con ese nombre " +
        "(en Informes, Planos y Videos).")
    OutlinedTextField(name, { name = it }, label = { Text("Tu nombre (p. ej. Ing. Pérez)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Button(enabled = name.isNotBlank(), onClick = { onSave(t.copy(member = name.trim())) }) { Text("Guardar") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamStatus(vm: MainVm, t: TeamConfig, onSave: (TeamConfig) -> Unit, onLeave: () -> Unit) {
    val ctx = LocalContext.current
    val works by WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(Sync.NOW).collectAsState(emptyList())
    val running = works.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
    // En cola sin correr: Android espera la red que pide («Sincronizar ahora» pide cualquier conexión).
    val waiting = works.any { it.state == WorkInfo.State.ENQUEUED } && works.none { it.state == WorkInfo.State.RUNNING }
    val last = remember(works) { Triple(Sync.lastRun(ctx), Sync.lastMsg(ctx), Sync.lastOk(ctx)) }
    var progress by remember { mutableStateOf("") }
    LaunchedEffect(running) { while (running) { progress = Sync.progress(ctx); kotlinx.coroutines.delay(1500) }; progress = "" }
    val scope = rememberCoroutineScope()
    var showCode by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var confirmRenew by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // Código anulado y todavía sin autorizar el nuevo: queda guardado así, para que al volver a esta pantalla no se muestre ni se envíe el viejo.
    if (t.revoked) {
        CreateTeam({ onSave(it); showCode = true }, { vm.back() }, renew = t)
        return
    }

    StatusCard(t, last)
    UploadOptions(vm, t, onSave)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Cola de subida", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        FilledTonalButton(enabled = !running, onClick = { Sync.now(ctx) }, modifier = Modifier.heightIn(min = 48.dp).coach("team_sync")) {
            Text(if (running) "Subiendo…" else "Subir ahora")
        }
    }
    if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (waiting) Text("Esperando conexión a internet…", style = MaterialTheme.typography.bodySmall)
    else if (running && progress.isNotEmpty()) Text(progress, style = MaterialTheme.typography.bodySmall)
    QueueList(t, works)
    if (last.first > 0) Text("Última vez: ${Fmt.ago(last.first)} — ${last.second}", style = MaterialTheme.typography.bodySmall,
        color = if (last.third) Color.Unspecified else MaterialTheme.colorScheme.error)
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text("Más opciones del equipo", style = MaterialTheme.typography.titleSmall)
    Text("Subir cada", style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(1 to "1 hora", 6 to "6 horas", 12 to "12 horas", 24 to "Día").forEach { (h, l) ->
            FilterChip(t.hours == h, { onSave(t.copy(hours = h)) }, { Text(l) })
        }
    }
    HorizontalDivider()
    ProjectLinks(vm, works)
    HorizontalDivider()
    DirectorySection(t, onSave)
    if (!t.admin) Text("El código del equipo lo comparte solo el administrador, desde su teléfono.", style = MaterialTheme.typography.bodySmall)
    if (!t.admin) NewCodeButton(t, onSave)
    if (t.admin) OutlinedButton(onClick = { showCode = !showCode }, modifier = Modifier.coach("team_show_code")) { Text(if (showCode) "Ocultar el código del equipo" else "Mostrar el código del equipo") }
    if (t.admin && showCode) {
        val code = remember(t) { TeamStore.code(t) }
        val qr = remember(code) { runCatching<Bitmap> { BarcodeEncoder().encodeBitmap(code, BarcodeFormat.QR_CODE, 640, 640) }.getOrNull() }
        Text("Compártelo solo con tu equipo y en privado: quien lo tenga podría, por fuera de la app, borrar o reemplazar archivos de la " +
            "carpeta del equipo y leer el directorio. Si alguien sale del equipo, cambia el código.", style = MaterialTheme.typography.bodySmall)
        qr?.let { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Image(it.asImageBitmap(), "Código QR del equipo", Modifier.size(240.dp)) } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { copy(ctx, code) }) { Text("Copiar código") }
            Button(onClick = {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "Código del equipo «${t.team}» en BuildLog (Menú › Equipo Dropbox › Unirme):\n$code")
                ctx.startActivity(Intent.createChooser(i, "Enviar código"))
            }) { Text("Enviar código") }
        }
    }
    if (t.admin) TextButton(enabled = !busy, onClick = { confirmRenew = true }, modifier = Modifier.coach("team_renew"),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
        Text(if (busy) "Anulando el código…" else "Cambiar el código del equipo…")
    }
    if (confirmRenew) AlertDialog(onDismissRequest = { confirmRenew = false }, title = { Text("Cambiar el código del equipo") },
        text = { Text("El código actual deja de funcionar en todos los teléfonos, incluido este, hasta que autorices de nuevo. " +
            "Después tendrás que enviar el código nuevo a cada ingeniero que siga en el equipo. Úsalo cuando alguien sale del equipo " +
            "o si el código llegó a quien no debía.") },
        confirmButton = { TextButton(onClick = {
            confirmRenew = false; busy = true
            scope.launch {
                try {
                    // Se guarda «anulado» aunque el usuario salga de la pantalla mientras Dropbox responde.
                    withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                        try { Dropbox.revoke(t) } catch (e: Dropbox.AuthError) { /* ya estaba anulado */ }
                        TeamStore.save(ctx, t.copy(revoked = true))
                    }
                    onSave(t.copy(revoked = true))
                } catch (e: Exception) {
                    Toast.makeText(ctx, "No se pudo anular el código: ${e.message}. Revisa la conexión.", Toast.LENGTH_LONG).show()
                }
                busy = false
            }
        }) { Text("Anular y crear uno nuevo") } },
        dismissButton = { TextButton(onClick = { confirmRenew = false }) { Text("Cancelar") } })
    TextButton(onClick = { leaving = true }) { Text("Salir del equipo") }
    if (leaving) AlertDialog(onDismissRequest = { leaving = false }, title = { Text("Salir del equipo") },
        text = { Text("Este teléfono dejará de subir informes. Lo ya subido sigue en Dropbox.") },
        confirmButton = { TextButton(onClick = { leaving = false; onLeave() }) { Text("Salir") } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancelar") } })
}

/** Arriba: el equipo, quién es este teléfono y que solo sube (0.21). */
@Composable
private fun StatusCard(t: TeamConfig, last: Triple<Long, String, Boolean>) {
    val ctx = LocalContext.current
    val role = remember(t) { if (t.admin) "Administrador del equipo" else DirectoryStore.person(ctx)?.rol?.takeIf { it.isNotBlank() } ?: "Ingeniero" }
    val failed = last.first > 0 && !last.third && Sync.lastAlert(ctx)
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val (fg, bg) = StatusColors.of(if (failed) Tone.RED else Tone.GREEN, MaterialTheme.colorScheme.surface.luminance() < 0.5f)
                Box(Modifier.size(44.dp).background(bg, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                    Icon(if (failed) Icons.Default.Warning else Icons.Default.CheckCircle, null, tint = fg)
                }
                Column(Modifier.weight(1f)) {
                    Text("Conectado al equipo ${t.team}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("${t.member} · $role", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(buildAnnotatedString {
                append("Este teléfono "); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("solo sube") }
                append(": aparte de los nombres de las carpetas de proyecto, no lee ni cambia nada del Dropbox del equipo.")
            }, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp)).padding(10.dp),
                style = MaterialTheme.typography.bodySmall)
            if (failed) Text(last.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** «Subir solo con Wi‑Fi» y la carpeta del proyecto en que se está trabajando (0.21). */
@Composable
private fun UploadOptions(vm: MainVm, t: TeamConfig, onSave: (TeamConfig) -> Unit) {
    val ctx = LocalContext.current
    val groups = vm.groups.collectAsStateCompat()
    val g = groups.firstOrNull { it.id == Current.valid(vm.currentProject, groups) }
    var version by remember { mutableIntStateOf(0) }
    val folder = remember(g?.id, version, vm.message) { g?.let { Projects.links(ctx)[it.id] } }
    var pick by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Subir solo con Wi‑Fi")
                    Text(if (t.wifiOnly) "Los videos esperan Wi‑Fi, también con «Subir ahora»: con datos móviles solo suben informes y planos."
                        else "Los videos también suben con datos móviles: pueden gastar muchos datos.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(t.wifiOnly, { onSave(t.copy(wifiOnly = it)) })
            }
            if (g != null) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Carpeta de este proyecto")
                        Text(if (folder != null) "$folder/${TeamRules.REPORTS}/${TeamRules.memberFolder(t.member)}/"
                            else "«${g.name}» no está vinculado: no sube", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FilledTonalButton(onClick = { pick = true }, Modifier.heightIn(min = 48.dp)) { Text(if (folder != null) "Cambiar" else "Escoger") }
                }
            }
        }
    }
    if (pick && g != null) LinkDialog(folder, remember { Projects.list(ctx) }, onPick = { f -> pick = false; vm.linkProject(g, f); version++ },
        onDismiss = { pick = false })
}

/** La cola: lo por subir, lo que va a medias (con su porcentaje) y lo último subido (0.21). */
@Composable
private fun QueueList(t: TeamConfig, works: List<WorkInfo>) {
    val ctx = LocalContext.current
    var queue by remember { mutableStateOf<UploadQueue.Queue?>(null) }
    suspend fun load() { queue = withContext(Dispatchers.IO) { runCatching { Sync.queue(ctx) }.getOrNull() } }
    // La cola completa (con las huellas de los informes) se lee solo cuando cambia el trabajo; mientras sube (RUNNING, no mientras
    // espera señal) cada 4 s se refresca solo el porcentaje de los videos, leyendo únicamente sus claves «vs_<id>».
    var percents by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    LaunchedEffect(works) { load(); percents = emptyMap() }
    val uploading = works.any { it.state == WorkInfo.State.RUNNING }
    LaunchedEffect(uploading) {
        while (uploading) { kotlinx.coroutines.delay(4000); percents = withContext(Dispatchers.IO) { Sync.videoPercents(ctx) } }
    }
    val q = queue?.let { b ->
        if (percents.isEmpty()) b else b.copy(rows = b.rows.map { r ->
            val p = if (r.kind == QueueRow.Kind.VIDEO && r.state == QueueRow.State.UPLOADING) percents[r.key.removePrefix("v").toLongOrNull()] else null
            if (p == null) r else r.copy(percent = p)
        })
    }
    if (q == null) { Text("Revisando qué falta por subir…", style = MaterialTheme.typography.bodySmall); return }
    if (q.rows.isEmpty()) {
        Text("Nada en la cola: los proyectos vinculados no tienen informes, planos emitidos ni videos.", style = MaterialTheme.typography.bodySmall)
        return
    }
    val now = remember(q) { System.currentTimeMillis() }
    val online = remember(q) { online(ctx) }
    val wifiWait = remember(q, t.wifiOnly) { t.wifiOnly && Sync.metered(ctx) }
    Text(when {
        q.waiting == 0 -> "Todo al día."
        q.waiting == 1 -> "1 por subir."
        else -> "${q.waiting} por subir."
    } + if (q.done > UploadQueue.DONE_MAX) " Abajo, los últimos ${UploadQueue.DONE_MAX} subidos de ${q.done}." else "",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        q.rows.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 12.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    val c = MaterialTheme.colorScheme.onPrimaryContainer
                    when (r.kind) {
                        QueueRow.Kind.REPORT -> Glyph("report", Modifier.size(22.dp), c)
                        QueueRow.Kind.PLAN -> Glyph("sketch", Modifier.size(22.dp), c)
                        QueueRow.Kind.VIDEO -> Icon(Icons.Default.PlayArrow, null, tint = c)
                    }
                }
                Column(Modifier.weight(1f)) {
                    val title = if (r.kind == QueueRow.Kind.REPORT && r.date > 0L) r.title + " · " + Fmt.dayShort(r.date, now) else r.title
                    Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(UploadQueue.line(r, online, wifiWait, now), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when (r.state) {
                    QueueRow.State.WAITING -> StatusTag("Por subir", Tone.AMBER)
                    QueueRow.State.UPLOADING -> StatusTag("Subiendo", Tone.BLUE)
                    QueueRow.State.DONE -> StatusTag("Subido", Tone.GREEN)
                }
            }
        }
    }
}

/** ¿Hay internet ahora? (para decir «espera señal»). Si no se sabe, sí. */
private fun online(c: Context): Boolean = runCatching {
    val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}.getOrDefault(true)

/** `ClipDescription.EXTRA_IS_SENSITIVE` (Android 13): se escribe el texto para que compile y sirva desde Android 8. */
internal const val SENSITIVE_CLIP = "android.content.extra.IS_SENSITIVE"

/**
 * Copia el código del equipo marcado como dato sensible (revisión de seguridad 2, F8): desde Android 13 el teclado y el aviso
 * de «copiado» no lo muestran ni lo guardan en su historial. En Android 8 a 12 la marca no hace nada y no estorba.
 */
private fun copy(ctx: Context, s: String) {
    val clip = ClipData.newPlainText("Código del equipo", s)
    clip.description.extras = android.os.PersistableBundle().apply { putBoolean(SENSITIVE_CLIP, true) }
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
    Toast.makeText(ctx, "Código copiado", Toast.LENGTH_SHORT).show()
}

/** Carpetas del equipo en Dropbox y el proyecto de la app vinculado a cada una (se puede cambiar). */
@Composable
private fun ProjectLinks(vm: MainVm, refresh: Any) {
    val ctx = LocalContext.current
    val groups = vm.groups.collectAsStateCompat()
    var version by remember { mutableIntStateOf(0) }
    val projects = remember(refresh, version) { Projects.list(ctx) }
    val links = remember(refresh, version, groups) { Projects.links(ctx) }
    Text("Carpetas del equipo", style = MaterialTheme.typography.titleSmall, modifier = Modifier.coach("team_projects"))
    if (projects.isEmpty()) {
        Text("Aún no hay carpetas. El administrador crea una carpeta por proyecto en el Dropbox del equipo; " +
            "aparecen aquí al sincronizar.", style = MaterialTheme.typography.bodySmall)
        return
    }
    projects.forEach { pr ->
        val gid = links.entries.firstOrNull { it.value == pr }?.key
        val gname = groups.firstOrNull { it.id == gid }?.name
        var menu by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(pr)
                Text(when { gname != null -> "Proyecto: $gname"; gid != null -> "Su proyecto está en la papelera (no se sube)"; else -> "Sin proyecto vinculado (no se sube)" },
                    style = MaterialTheme.typography.bodySmall)
            }
            Box {
                TextButton(onClick = { menu = true }) { Text("Cambiar") }
                DropdownMenu(menu, { menu = false }) {
                    groups.forEach { g ->
                        DropdownMenuItem(text = { Text(g.name) }, onClick = { menu = false; Projects.link(ctx, g.id, pr); version++ })
                    }
                    if (gid != null) DropdownMenuItem(text = { Text("Quitar vínculo") }, onClick = {
                        menu = false; Projects.link(ctx, gid, null); version++
                    })
                }
            }
        }
    }
}
