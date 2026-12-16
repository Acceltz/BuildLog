package co.buildlog.app.ui

import co.buildlog.app.*
import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Encima de toda la app (como el bloqueo): si el equipo tiene directorio y este teléfono no ha dicho quién es, pide la
 * cédula; después muestra la bienvenida. También el aviso de «prueba con datos de ejemplo».
 */
@Composable
fun DirectoryGate() {
    val ctx = LocalContext.current
    val gated = remember(DirectoryStore.version) { DirectoryStore.gated(ctx) }
    var found by remember { mutableStateOf<Pair<String, Directory.Person>?>(null) }
    val f = found
    if (f != null) Cover { Welcome(f.second, "No soy yo", onStart = { DirectoryStore.confirm(ctx, f.first); found = null }, onBack = { found = null }) }
    else if (gated) Cover { WhoAreYou { ced, p -> found = ced to p } }
    DirectoryStore.demo?.let { p ->
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Surface(Modifier.align(Alignment.BottomStart).padding(12.dp).widthIn(max = 230.dp).clickable { DirectoryStore.demo = null },
                shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.tertiaryContainer, shadowElevation = 4.dp) {
                Text("Prueba: ${p.name} · Salir", Modifier.padding(horizontal = 14.dp, vertical = 8.dp), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Pantalla completa que tapa la app y no deja pasar los toques; «Atrás» manda la app al fondo. */
@Composable
private fun Cover(content: @Composable ColumnScope.() -> Unit) {
    val ctx = LocalContext.current
    BackHandler { (ctx as? Activity)?.moveTaskToBack(true) }
    Surface(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), content = content)
    }
}

@Composable
private fun WhoAreYou(onFound: (String, Directory.Person) -> Unit) {
    val ctx = LocalContext.current
    val team = remember { TeamStore.load(ctx)?.team ?: "" }
    var ced by remember { mutableStateOf("") }
    var missing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    Text("¿Quién eres?", style = MaterialTheme.typography.headlineMedium)
    Text("El equipo «$team» tiene un directorio de personas. Escribe tu número de cédula para entrar con tu nombre, " +
        "tus proyectos y los informes de tu cargo.")
    OutlinedTextField(ced, { ced = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ' ' }.take(20); missing = false },
        label = { Text("Número de cédula") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    if (missing) Text("Esa cédula no está en el directorio del equipo. Revisa el número o pide al administrador que te agregue. " +
        "Mientras tanto no puedes usar las funciones del equipo.", color = MaterialTheme.colorScheme.error)
    Button(enabled = Directory.cedula(ced).length >= 5, modifier = Modifier.fillMaxWidth(), onClick = {
        val p = DirectoryStore.lookup(ctx, ced)
        if (p == null) missing = true else onFound(ced, p)
    }) { Text("Entrar") }
    Text("Tu cédula se guarda cifrada solo en este teléfono, para no pedirla cada vez.", style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { leaving = true }) { Text("Salir del equipo") }
    if (leaving) AlertDialog(onDismissRequest = { leaving = false }, title = { Text("Salir del equipo") },
        text = { Text("Este teléfono dejará de subir informes y la app queda sin equipo, con tus informes como están. Lo ya subido sigue en Dropbox.") },
        confirmButton = { TextButton(onClick = { leaving = false; Sync.cancel(ctx); TeamStore.clear(ctx) }) { Text("Salir") } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancelar") } })
}

/** Qué ve la persona: componentes y proyectos, en una línea cada uno. */
private fun componentsText(p: Directory.Person) =
    if (p.components == null) "Todos los componentes" else Directory.components(p).joinToString(", ") { it.short }.ifEmpty { "Ninguno" }

@Composable
private fun Welcome(p: Directory.Person, back: String, onStart: () -> Unit, onBack: () -> Unit) {
    Text("Hola, ${p.name}", style = MaterialTheme.typography.headlineMedium)
    Text(listOf(p.cargo, p.empresa).filter { it.isNotEmpty() }.joinToString(" · "))
    Text("Rol: ${p.rol}", style = MaterialTheme.typography.titleSmall)
    Text("Tus informes: " + componentsText(p) +
        (Components.byKey(p.template)?.let { ". Al crear un informe se propone la plantilla «${it.name}»." } ?: "."))
    Text(if (p.allProjects) "Tus proyectos: todos los del equipo" else "Tus proyectos", style = MaterialTheme.typography.titleSmall)
    p.projects.forEach { pr ->
        Column {
            Text(pr.name, style = MaterialTheme.typography.bodyLarge)
            val d = listOf("Contrato" to pr.contrato, "Objeto" to pr.objeto, "Contratista" to pr.contratista, "Interventoría" to pr.interventoria,
                "Entidad" to pr.entidad, "Ubicación" to pr.ubicacion).filter { it.second.isNotEmpty() }.joinToString("\n") { it.first + ": " + it.second }
            if (d.isNotEmpty()) Text(d, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Empezar") }
    TextButton(onClick = onBack) { Text(back) }
}

/** En «Equipo Dropbox»: quién eres y, en el teléfono del administrador, armar y subir el directorio y probar los niveles. */
@Composable
fun DirectorySection(t: TeamConfig, onSave: (TeamConfig) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val me = remember(DirectoryStore.version) { DirectoryStore.person(ctx) }
    if (!t.admin && t.dir.isBlank() && me == null) return
    var checking by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf("") }
    Text("Directorio del equipo", style = MaterialTheme.typography.titleSmall)
    if (me != null) {
        Text("Eres ${me.name}" + (if (me.cargo.isEmpty()) "" else ", ${me.cargo}") + " (${me.rol}).")
        Text("Ves: " + componentsText(me) + ". Proyectos: " + (if (me.allProjects) "todos" else me.projects.joinToString(", ") { it.name }) + ".",
            style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { DirectoryStore.forget(ctx) }) { Text("No soy yo / cambiar de persona") }
    }
    if (t.admin) AdminDirectory(t, onSave)
    if (t.dir.isNotBlank()) {
        OutlinedButton(enabled = !checking, onClick = {
            checking = true
            scope.launch { checked = withContext(Dispatchers.IO) { runCatching { DirectoryStore.download(ctx) }.getOrElse { "Error: ${it.message}" } }; checking = false }
        }) { Text(if (checking) "Buscando…" else "Buscar cambios del directorio") }
        if (checked.isNotEmpty()) Text(checked, style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider()
}

@Composable
private fun AdminDirectory(t: TeamConfig, onSave: (TeamConfig) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val texts = remember { mutableStateMapOf<String, String>() } // "personas" | "proyectos" | "roles" → contenido del CSV
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var link by rememberSaveable(t.dir) { mutableStateOf(t.dir) }
    val status = remember(DirectoryStore.version, t) { DirectoryStore.status(ctx, t) }
    val pick = rememberLauncherForActivityResultCompat(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val bad = ArrayList<String>()
        for (u in uris) {
            val text = runCatching { ctx.contentResolver.openInputStream(u)!!.use { Csv.decode(DirectoryStore.read(it, 2 * 1024 * 1024)) } }.getOrNull()
            val k = text?.let { Directory.kind(it) }
            if (k == null) bad += displayName(ctx, u) else texts[k] = text
        }
        note = if (bad.isEmpty()) "" else "No se reconoció: ${bad.joinToString(", ")}. La primera fila debe traer los encabezados (cedula…, proyecto…, rol…)."
    }
    Text("1. Prepara personas.csv, proyectos.csv y roles.csv (en Excel: «CSV UTF-8»). 2. Elígelos aquí y sube el directorio. " +
        "3. En Dropbox, en la carpeta de la app, crea un enlace para compartir el archivo directorio.bld y pégalo abajo (una sola vez). " +
        "4. Envía de nuevo el código del equipo: ahora lleva el enlace.", style = MaterialTheme.typography.bodySmall)
    Text(status, style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text("Elegir los archivos CSV") }
    if (texts.isNotEmpty()) Text(listOf("personas", "proyectos", "roles").joinToString(" · ") { it + ".csv " + if (it in texts) "✓" else "falta" },
        style = MaterialTheme.typography.bodySmall)
    val src = if (texts.size == 3) remember(texts["personas"], texts["proyectos"], texts["roles"]) {
        Directory.read(texts.getValue("personas"), texts.getValue("proyectos"), texts.getValue("roles"))
    } else null
    if (src != null && src.errors.isNotEmpty()) {
        Text("Corrige estos errores y vuelve a elegir los archivos:", color = MaterialTheme.colorScheme.error)
        src.errors.take(12).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (src.errors.size > 12) Text("…y ${src.errors.size - 12} más.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    if (src != null && src.errors.isEmpty()) {
        Text("Sin errores: ${src.people.size} personas, ${src.projects.size} proyectos y ${src.roles.size} roles.")
        Button(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                note = try {
                    withContext(Dispatchers.IO) { DirectoryStore.publish(ctx, t, src) }
                    texts.clear()
                    "Directorio subido a Dropbox (directorio.bld)." + if (t.dir.isBlank()) " Falta el paso 3: el enlace." else ""
                } catch (e: Exception) { "No se pudo subir el directorio: ${e.message}" }
                busy = false
            }
        }) { Text(if (busy) "Subiendo…" else "Subir el directorio") }
    }
    if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(link, { link = it.trim() }, label = { Text("Enlace compartido de directorio.bld") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Button(enabled = link != t.dir, onClick = {
        if (link.isNotEmpty() && Directory.downloadUrl(link) == null)
            Toast.makeText(ctx, "Ese no es un enlace de Dropbox (https://www.dropbox.com/…)", Toast.LENGTH_LONG).show()
        else {
            onSave(t.copy(dir = link))
            Toast.makeText(ctx, "Enlace guardado. Envía de nuevo el código del equipo a los ingenieros.", Toast.LENGTH_LONG).show()
        }
    }) { Text("Guardar enlace") }

    // ---------- prueba con datos de ejemplo ----------
    var people by remember { mutableStateOf<List<Pair<String, Directory.Person>>?>(null) }
    var trying by remember { mutableStateOf<Directory.Person?>(null) }
    val demo = DirectoryStore.demo
    if (demo != null) {
        Text("Prueba activa: ves la app como ${demo.name} (${demo.rol}). Solo cambia lo que se ve; la sincronización sigue igual.")
        Button(onClick = { DirectoryStore.demo = null }) { Text("Salir de la prueba") }
    }
    OutlinedButton(onClick = {
        people = if (people != null) null else runCatching { DirectoryStore.example(ctx) }.getOrElse { emptyList() }
    }) { Text(if (people == null) "Probar con datos de ejemplo" else "Ocultar los datos de ejemplo") }
    people?.let { list ->
        Text("Personas de ejemplo (inventadas). Entra como cada una para ver su nivel: plantillas, secciones, etiquetas y tipos de hallazgo.",
            style = MaterialTheme.typography.bodySmall)
        list.forEach { (ced, p) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name)
                    Text("${p.rol} · cédula $ced", style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { trying = p }) { Text("Entrar") }
            }
        }
    }
    trying?.let { p ->
        Dialog(onDismissRequest = { trying = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                    Welcome(p, "Volver", onStart = { DirectoryStore.demo = p; trying = null }, onBack = { trying = null })
                }
            }
        }
    }
}

/** El administrador cambió el código: se pega el nuevo y se conserva todo lo demás (nombre, proyectos, vínculos y lo ya subido). */
@Composable
fun NewCodeButton(t: TeamConfig, onSave: (TeamConfig) -> Unit) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    /** Un código de otra app de Dropbox que espera el «sí» ([TeamRules.otherAccount]). */
    var other by remember { mutableStateOf<TeamConfig?>(null) }
    fun save(n: TeamConfig) {
        onSave(t.copy(appKey = n.appKey, refresh = n.refresh, team = n.team.ifEmpty { t.team }, dir = n.dir))
        open = false; code = ""
        Sync.now(ctx)
        Toast.makeText(ctx, "Código nuevo guardado. Tus proyectos y lo ya subido se conservan.", Toast.LENGTH_LONG).show()
    }
    fun use(c: String) {
        val n = TeamStore.parse(c)
        if (n == null) { Toast.makeText(ctx, "Ese código no es válido", Toast.LENGTH_LONG).show(); return }
        if (TeamRules.otherAccount(t.appKey, n.appKey)) other = n else save(n)
    }
    val scan = rememberLauncherForActivityResultCompat(ScanContract()) { r -> r.contents?.let { use(it) } }
    OutlinedButton(onClick = { open = true }) { Text("Pegar código nuevo") }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("Código nuevo del equipo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Si el administrador cambió el código, pega aquí el nuevo (sirve el mensaje completo) o escanea el QR. " +
                    "Se conservan tu nombre, tus proyectos y el registro de lo ya subido: no se vuelve a subir nada.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(code, { code = it }, label = { Text("Código (AVC1:…)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = {
                    scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Escanea el código del equipo")
                        .setBeepEnabled(false).setOrientationLocked(false))
                }) { Text("Escanear el código QR") }
            }
        },
        confirmButton = { TextButton(enabled = code.isNotBlank(), onClick = { use(code) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancelar") } })
    other?.let { n ->
        AlertDialog(onDismissRequest = { other = null }, title = { Text("¿Te lo mandó el administrador?") },
            text = {
                Text("Este código lleva a otra carpeta de Dropbox, no a la del equipo de siempre. Cuando el administrador cambia el " +
                    "código, normalmente sigue en la misma. Úsalo solo si el administrador te confirmó el cambio: desde ahora tus " +
                    "informes, planos y videos se subirían allá.")
            },
            confirmButton = { TextButton(onClick = { other = null; save(n) }) { Text("Usar este código") } },
            dismissButton = { TextButton(onClick = { other = null }) { Text("Cancelar") } })
    }
}
