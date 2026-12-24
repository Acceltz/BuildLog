package co.buildlog.app.ui

import co.buildlog.app.*
import co.buildlog.app.camera.*
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Las partes de Configuración; cada una se abre en su propia pantalla ([Screen.SettingsPart]). PHOTOS es la página «Cámara y
 * marca» (se llamó «Fotos y cámara» y luego «Cámara»; el nombre de la clave sigue, porque así se guarda la pantalla abierta).
 * MARK es la misma página abierta en la parte de la marca (antes era otra página, «Marca sobre las fotos»; se unieron por el
 * pedido 5 del dueño): la abren el botón de la marca de la cámara y «Más opciones» de los estilos; el engranaje abre PHOTOS.
 */
enum class SettingsPage(val title: String) {
    LOOK("Apariencia y seguridad"), PHOTOS("Cámara y marca"), MARK("Cámara y marca"), REMINDERS("Recordatorios"), DICTATION("Dictado por voz"),
    COMPANY("Empresa y firma"), FORMAT("Formato de la entidad"), PDF("PDF"),
    DATA("Copia y almacenamiento"), UPDATES("Actualizaciones"), MAPS("Mapas sin internet"),
    /** 0.21: los ajustes del editor de planos (antes solo dentro de Planos). */
    SKETCH("Planos"),
    OFFICE("Gerencial")
}

/**
 * Configuración (0.21, como el diseño): Buscar arriba y las partes agrupadas en General; Cámara, mapa y planos; El PDF; Equipo y
 * datos; App. Cada entrada lleva palabras de lo que hay adentro para que «Buscar» la encuentre.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainVm) {
    val ctx = LocalContext.current
    val version = remember { Updates.installedName(ctx) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var q by rememberSaveable { mutableStateOf("") }
    // «Equipo Dropbox y subidas»: el equipo y quién eres (sin contar lo que falta subir: eso se ve adentro, en la cola).
    val team = remember { TeamStore.load(ctx) }
    val teamSub = if (team == null) "Sin equipo: subir los informes a la carpeta del equipo"
        else listOf(team.team, team.member).filter { it.isNotBlank() }.joinToString(" · ")
    class E(val group: String, val title: String, val sub: String?, val words: String, val to: Screen, val icon: @Composable () -> Unit)
    @Composable fun G(kind: String) = Glyph(kind, Modifier.size(24.dp), LocalContentColor.current)
    @Composable fun I(v: ImageVector) = Icon(v, null)
    fun part(group: String, p: SettingsPage, sub: String, words: String, icon: @Composable () -> Unit) =
        E(group, p.title, sub, words, Screen.SettingsPart(p), icon)
    val entries = listOf(
        part("General", SettingsPage.LOOK, "Tema claro, oscuro o como el teléfono · huella o PIN", "bloqueo seguridad apariencia") { I(Icons.Default.Lock) },
        part("General", SettingsPage.REMINDERS, "Aviso para hacer el informe", "notificacion hora alarma") { I(Icons.Default.Notifications) },
        part("General", SettingsPage.DICTATION, "Repartir lo dictado en las partes del informe", "voz microfono hablar") { G("mic") },
        part("Cámara, mapa y planos", SettingsPage.PHOTOS, "Estilo de la marca, qué lleva, foto y video, nombres",
            "camara marca gps ubicacion dcim fotos videos lente sello estampa") { G("camera") },
        part("Cámara, mapa y planos", SettingsPage.MAPS, "Descargar el mapa de una zona para verlo sin internet", "offline zona descargar") { I(Icons.Default.Place) },
        part("Cámara, mapa y planos", SettingsPage.SKETCH, "Imanes, unidades, fondo y bloques del editor",
            "esquema editor plano dxf dwg coordenadas cinta letra") { G("sketch") },
        part("El PDF", SettingsPage.COMPANY, "Logo, autor, pie de página y firma", "empresa logo firma autor") { I(Icons.Default.AccountBox) },
        part("El PDF", SettingsPage.FORMAT, "IDU, INVIAS o uno propio", "formato entidad encabezado membrete") { G("report") },
        part("El PDF", SettingsPage.PDF, "Papel, fotos por página, calidad", "opciones del pdf papel carta oficio emojis numeros") { G("grid") },
        E("Equipo y datos", "Equipo Dropbox y subidas", teamSub, "dropbox subir sincronizar codigo equipo wifi nube cola", Screen.Team) { I(Icons.Default.Share) },
        part("Equipo y datos", SettingsPage.OFFICE, "Cómo va cada contrato, en una pestaña del Inicio", "gerencial contratos builddesk oficina ejemplo") { I(Icons.Default.CheckCircle) },
        E("Equipo y datos", "Plantillas", "Informes y textos guardados", "plantillas textos informes", Screen.Templates) { I(Icons.Default.Create) },
        part("Equipo y datos", SettingsPage.DATA, "Crear o restaurar una copia y ver cuánto ocupan las fotos y los PDF",
            "copia respaldo seguridad restaurar almacenamiento espacio") { G("folder") },
        E("Equipo y datos", "Mis exportaciones", "Los PDF y DXF que has exportado", "exportados pdf dxf", Screen.Exports) { I(Icons.AutoMirrored.Filled.Send) },
        E("Equipo y datos", "Papelera", "Proyectos e informes borrados: se pueden restaurar durante $TRASH_DAYS días", "borrados restaurar",
            Screen.Trash) { I(Icons.Default.Delete) },
        part("App", SettingsPage.UPDATES, "Instalada: BuildLog $version", "version actualizar") { I(Icons.Default.Refresh) },
        E("App", "Tutorial", "Recorridos, frases de ayuda y consejos (apagados de fábrica)", "ayuda instrucciones", Screen.Help) { I(Icons.AutoMirrored.Filled.List) },
        E("App", "Reportar un problema", null, "error falla soporte", Screen.Support) { I(Icons.Default.Warning) },
        E("App", "Acerca de y licencias", null, "licencias", Screen.About) { I(Icons.Default.Info) },
        E("App", "Privacidad", null, "datos politica", Screen.Privacy) { I(Icons.Default.Person) },
    )

    Scaffold(topBar = {
        TopAppBar(title = {
            if (searching) TextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar una opción") }, singleLine = true,
                colors = TextFieldDefaults.colors(focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent))
            else BarTitle("Configuración")
        }, navigationIcon = {
            IconButton(onClick = { if (searching) { searching = false; q = "" } else vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
        }, actions = {
            if (!searching) IconButton(onClick = { searching = true }) { Icon(Icons.Default.Search, "Buscar") }
            else if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Default.Clear, "Borrar lo escrito") }
        })
    }) { pad ->
        androidx.activity.compose.BackHandler(searching) { searching = false; q = "" }
        val shown = entries.filter { SettingsFind.matches(q, it.title, it.sub ?: "", it.words) }
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState())) {
            if (shown.isEmpty()) Text("No hay opciones con «${q.trim()}».", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            var last = ""
            for (e in shown) {
                if (q.isBlank() && e.group != last) {
                    Text(e.group.uppercase(), Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    last = e.group
                }
                ListItem(headlineContent = { Text(e.title) }, supportingContent = e.sub?.let { s -> { Text(s) } }, leadingContent = e.icon,
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) }, modifier = Modifier.clickable { vm.go(e.to) })
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Una parte de Configuración, en su propia pantalla. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPartScreen(vm: MainVm, page: SettingsPage) {
    val ctx = LocalContext.current
    val scroll = rememberScrollState()
    Scaffold(topBar = { TopAppBar(title = { BarTitle(page.title) }, navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } }) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (page) {
                SettingsPage.LOOK -> LookPart(vm)
                SettingsPage.PHOTOS -> CameraMarkPart(vm, scroll, toMark = false)
                SettingsPage.MARK -> CameraMarkPart(vm, scroll, toMark = true)
                SettingsPage.REMINDERS -> RemindersPart(vm)
                SettingsPage.DICTATION -> DictationPart()
                SettingsPage.COMPANY -> CompanyPart(vm)
                SettingsPage.FORMAT -> FormatPart(vm)
                SettingsPage.PDF -> PdfPart(vm)
                SettingsPage.DATA -> DataPart(vm)
                SettingsPage.UPDATES -> UpdatesBox(remember { Updates.installedName(ctx) })
                SettingsPage.MAPS -> co.buildlog.app.map.offline.OfflineMapsPart(vm)
                SettingsPage.SKETCH -> co.buildlog.app.sketch.SketchSettingsList(pad = 0.dp)
                SettingsPage.OFFICE -> GerencialPart(vm)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Title(t: String) = Text(t, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

/** Título de un grupo de opciones con «Restablecer»; se confirma antes. */
@Composable
private fun ResetTitle(t: String, enabled: Boolean, what: String, action: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        TextButton(enabled = enabled, onClick = { asking = true }) { Text("Restablecer") }
    }
    if (asking) AlertDialog(onDismissRequest = { asking = false }, title = { Text("Restablecer «${t.substringBefore(" (")}»") },
        text = { Text("$what\n\nNo se puede deshacer.") },
        confirmButton = { TextButton(onClick = { action(); asking = false }) { Text("Restablecer") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancelar") } })
}

@Composable
private fun Field(label: String, v: String, kb: KeyboardType = KeyboardType.Text, max: Int = Limits.COMPANY, f: (String) -> Unit) =
    OutlinedTextField(v, { f(Limits.cut(it, max)) }, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = kb), modifier = Modifier.fillMaxWidth())

@Composable
private fun LookPart(vm: MainVm) {
    val ctx = LocalContext.current
    val activity = ctx as androidx.fragment.app.FragmentActivity
    var lock by remember { mutableStateOf(AppLock.enabled(ctx)) }
    Title("Tema")
    Chips(listOf("system" to "Como el teléfono", "light" to "Claro", "dark" to "Oscuro"), vm.theme) { vm.updateTheme(it) }
    Title("Seguridad")
    Sw("Bloquear la app con huella o PIN del teléfono", lock) { on ->
        if (!on) { AppLock.setEnabled(ctx, false); AppLock.recents(activity); lock = false }
        else if (!AppLock.available(ctx)) vm.message = "Primero configura una huella o un bloqueo de pantalla en los ajustes del teléfono"
        // Para activarlo se confirma una vez: así nadie queda fuera de su propia app.
        else AppLock.authenticate(activity, "Activar el bloqueo de BuildLog") {
            AppLock.setEnabled(ctx, true); AppLock.recents(activity); AppLock.locked = false; lock = true }
    }
    Text("Pide la huella o el PIN al abrir y después de 3 minutos por fuera.", style = MaterialTheme.typography.bodySmall)
}

/**
 * «Cámara y marca», una sola página (pedido 5 del dueño: «Cámara» y «Marca sobre las fotos» no se entendían separadas): la
 * cámara (con la ubicación), el estilo de la marca, lo que lleva y dónde se guardan las fotos. [toMark]: se abre en la parte de
 * la marca (botón de la marca en la cámara), una sola vez: al volver o girar queda donde estaba.
 */
@Composable
private fun CameraMarkPart(vm: MainVm, scroll: androidx.compose.foundation.ScrollState, toMark: Boolean) {
    val ctx = LocalContext.current
    var markY by remember { mutableIntStateOf(-1) }
    var jumped by rememberSaveable { mutableStateOf(!toMark) }
    LaunchedEffect(markY) { if (!jumped && markY >= 0) { scroll.scrollTo(markY); jumped = true } }
    var camAddress by remember { mutableStateOf(CamPrefs.address(ctx)) }
    val locPerm = androidx.activity.compose.rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.locationAsked = true }
    Title("Cámara")
    CameraSettings(vm)

    Title("Pantalla de la cámara")
    CamLayoutPart()

    Title("Ubicación")
    Sw("Guardar la ubicación GPS de las fotos de la cámara", vm.gps) {
        vm.updateGps(it)
        if (it && !Geo.hasPermission(ctx)) locPerm.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    if (vm.gps && !Geo.hasPermission(ctx)) Text("Falta el permiso de ubicación: se pedirá al usar la cámara, o actívalo en los ajustes de Android.",
        style = MaterialTheme.typography.bodySmall)
    Sw("Buscar la dirección de cada foto", camAddress) { camAddress = it; CamPrefs.setAddress(ctx, it) }
    Text("Con internet, el servicio de direcciones del teléfono (en la mayoría, el de Google) recibe las coordenadas y devuelve la calle " +
        "y la ciudad. Apagado, no se manda nada y las fotos quedan sin dirección.", style = MaterialTheme.typography.bodySmall)
    AddressParts()

    Text("Marca: estilo", Modifier.padding(top = 12.dp).onGloballyPositioned { markY = it.positionInParent().y.toInt() },
        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    MarkStylePart(vm, always = true)
    Title("Marca: qué lleva")
    MarkContentsPart(vm)

    Title("Guardar")
    DcimOptions()
}

@Composable
private fun DictationPart() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(SplitPrefs.on(ctx)) }
    Sw("Repartir el dictado en el informe (prueba)", on) { on = it; SplitPrefs.set(ctx, it) }
    Hint("Al dictar en un texto del informe, BuildLog parte lo dicho en frases y propone a qué parte va cada una: personal, avance, " +
        "equipo, SST o clima, o la fila de una tabla que nombras («cinco oficiales», «la excavación va en 40 %»). Nada se guarda hasta " +
        "que tocas «Aplicar» (o «Todo aquí»), y se puede deshacer. Se hace en el teléfono, sin internet ni IA. Apagado, lo dictado se " +
        "agrega al final del texto, como antes.")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemindersPart(vm: MainVm) {
    val ctx = LocalContext.current
    var rem by remember { mutableStateOf(Reminders.load(ctx)) }
    fun updRem(r: Reminder) { rem = r; Reminders.save(ctx, r) }
    var pickingTime by remember { mutableStateOf(false) }
    val notifPerm = androidx.activity.compose.rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) vm.message = "Sin permiso de notificaciones no se pueden mostrar los recordatorios. Actívalo en los ajustes de Android."
    }
    Sw("Recordarme hacer el informe", rem.on) { on ->
        updRem(rem.copy(on = on))
        if (on && !Reminders.canNotify(ctx)) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    if (rem.on) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hora:")
            OutlinedButton(onClick = { pickingTime = true }) { Text(Fmt.time(rem.hour, rem.minute)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((d, l) in listOf(1 to "L", 2 to "M", 3 to "X", 4 to "J", 5 to "V", 6 to "S", 7 to "D"))
                FilterChip(d in rem.days, { updRem(rem.copy(days = if (d in rem.days) rem.days - d else rem.days + d)) }, { Text(l) })
        }
        if (rem.days.isEmpty()) Text("Elige al menos un día.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(rem.text, { updRem(rem.copy(text = Limits.cut(it, Limits.REMINDER))) }, label = { Text("Mensaje") }, placeholder = { Text(Reminder.DEFAULT_TEXT) },
            modifier = Modifier.fillMaxWidth())
    }
    Text("Llega como notificación; puede tardar unos minutos.",
        style = MaterialTheme.typography.bodySmall)
    if (pickingTime) {
        val st = rememberTimePickerState(rem.hour, rem.minute, android.text.format.DateFormat.is24HourFormat(ctx))
        AlertDialog(onDismissRequest = { pickingTime = false }, title = { Text("Hora del recordatorio") },
            text = { TimePicker(st) },
            confirmButton = { TextButton(onClick = { updRem(rem.copy(hour = st.hour, minute = st.minute)); pickingTime = false }) { Text("Aceptar") } },
            dismissButton = { TextButton(onClick = { pickingTime = false }) { Text("Cancelar") } })
    }
}

@Composable
private fun CompanyPart(vm: MainVm) {
    val ctx = LocalContext.current
    var co by remember { mutableStateOf(CompanyStore.load(ctx)) }
    fun upd(n: CompanyInfo) { co = n; CompanyStore.save(ctx, n) }
    var logoVer by remember { mutableIntStateOf(0) }
    val logo = remember(logoVer) { CompanyStore.logo(ctx).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } }
    val pick = rememberLauncherForActivityResultCompat(ActivityResultContracts.PickVisualMedia()) { u: Uri? ->
        if (u != null) { if (CompanyStore.setLogo(ctx, u)) logoVer++ else vm.message = "No se pudo usar esa imagen como logo" }
    }
    var signVer by remember { mutableIntStateOf(0) }
    val sign = remember(signVer) { CompanyStore.signature(ctx).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } }
    var drawing by remember { mutableStateOf(false) }
    val noCompany = CompanyInfo()

    ResetTitle("Empresa (sale en el PDF)",
        logo != null || co.copy(author = "", footer = "") != noCompany,
        "Se borran el nombre, el NIT, la dirección, el teléfono, el correo y el logo de la empresa, y vuelve el encabezado en cada página.") {
        upd(co.copy(name = "", nit = "", address = "", phone = "", email = "", header = noCompany.header))
        CompanyStore.removeLogo(ctx); logoVer++
    }
    Text("Sale en la portada y, si quieres, en cada página. Todo es opcional.", style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (logo != null) Image(logo.asImageBitmap(), "Logo", Modifier.size(72.dp))
        else Surface(Modifier.size(72.dp), tonalElevation = 2.dp) { Box(contentAlignment = Alignment.Center) { Text("Sin logo", style = MaterialTheme.typography.bodySmall) } }
        Column {
            OutlinedButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(if (logo == null) "Elegir logo" else "Cambiar logo") }
            if (logo != null) TextButton(onClick = { CompanyStore.removeLogo(ctx); logoVer++ }) { Text("Quitar logo") }
        }
    }
    Field("Nombre de la empresa", co.name) { upd(co.copy(name = it)) }
    Field("NIT", co.nit) { upd(co.copy(nit = it)) }
    Field("Dirección", co.address) { upd(co.copy(address = it)) }
    Field("Teléfono", co.phone, KeyboardType.Phone) { upd(co.copy(phone = it)) }
    Field("Correo", co.email, KeyboardType.Email) { upd(co.copy(email = it)) }
    Sw("Encabezado con logo y empresa en cada página", co.header) { upd(co.copy(header = it)) }

    ResetTitle("Autor y pie de página", co.author.isNotEmpty() || co.footer.isNotEmpty(),
        "Se borran «Elaborado por» y el texto del pie de página.") { upd(co.copy(author = "", footer = "")) }
    Field("Elaborado por (sale en la portada)", co.author) { upd(co.copy(author = it)) }
    Field("Texto del pie de página (opcional)", co.footer, max = Limits.FOOTER) { upd(co.copy(footer = it)) }

    ResetTitle("Firma", co.sign || sign != null || co.role.isNotEmpty() || co.license.isNotEmpty(),
        "Se borran la firma dibujada, el cargo y la matrícula, y el PDF deja de llevar firma.") {
        upd(co.copy(sign = false, role = "", license = "")); CompanyStore.signature(ctx).delete(); signVer++
    }
    Sw("Poner la firma al final del PDF", co.sign) { upd(co.copy(sign = it)) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // La firma es negra sobre transparente: se muestra sobre blanco para que se vea también en tema oscuro.
        Surface(Modifier.size(140.dp, 64.dp), color = androidx.compose.ui.graphics.Color.White, tonalElevation = 2.dp) {
            Box(contentAlignment = Alignment.Center) {
                if (sign != null) Image(sign.asImageBitmap(), "Firma", Modifier.padding(4.dp).fillMaxSize())
                else Text("Sin firma", style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color.DarkGray)
            }
        }
        Column {
            OutlinedButton(onClick = { drawing = true }) { Text(if (sign == null) "Dibujar firma" else "Cambiar firma") }
            if (sign != null) TextButton(onClick = { CompanyStore.signature(ctx).delete(); signVer++ }) { Text("Quitar firma") }
        }
    }
    Field("Cargo (p. ej. Residente de interventoría)", co.role) { upd(co.copy(role = it)) }
    Field("Matrícula profesional (opcional)", co.license) { upd(co.copy(license = it)) }
    Text("Bajo la firma sale «Elaborado por». Sin firma queda la raya para firmar a mano.",
        style = MaterialTheme.typography.bodySmall)
    if (drawing) SignatureDialog(CompanyStore.signature(ctx)) { saved ->
        drawing = false
        if (saved) { signVer++; if (!co.sign) upd(co.copy(sign = true)) }
    }
}

@Composable
private fun FormatPart(vm: MainVm) {
    val ctx = LocalContext.current
    var co by remember { mutableStateOf(CompanyStore.load(ctx)) }
    fun upd(n: CompanyInfo) { co = n; CompanyStore.save(ctx, n) }
    ResetTitle("Formato en uso", co.form.isNotEmpty() || co.formImage,
        "Se deja de usar el formato de entidad: vuelve el encabezado de la empresa. IDU, INVIAS y los formatos propios siguen en la lista.") {
        Formats.keepActive(ctx, co)
        upd(co.copy(form = "", formImage = false))
    }
    FormatsSection(vm, co) { upd(it) }
}

@Composable
private fun PdfPart(vm: MainVm) {
    val ctx = LocalContext.current
    val hasTeam = remember { TeamStore.load(ctx) != null }
    ResetTitle("Opciones del PDF", vm.settings != PdfSettings(),
        "Las opciones del PDF vuelven a como vienen de fábrica (4 por página, calidad estándar, sin marca…)." +
            (if (hasTeam) " En la próxima sincronización se vuelven a subir los informes del equipo con el formato nuevo." else "")) {
        vm.updateSettings(PdfSettings())
    }
    Text("Estas opciones valen para «Exportar» y para lo que se sube a Dropbox.", style = MaterialTheme.typography.bodySmall)
    PdfOptions(vm)
}

@Composable
private fun DataPart(vm: MainVm) {
    val ctx = LocalContext.current
    val hasTeam = remember { TeamStore.load(ctx) != null }
    var includeTeam by remember { mutableStateOf(false) }
    val saveBackup = rememberLauncherForActivityResultCompat(ActivityResultContracts.CreateDocument("application/zip")) { u: Uri? ->
        if (u != null) vm.backup(u, includeTeam)
    }
    val openBackup = rememberLauncherForActivityResultCompat(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) vm.prepareRestore(u) }
    var storeVer by remember { mutableIntStateOf(0) }
    val photos = remember(storeVer) { Img.dir(ctx).listFiles()?.toList() ?: emptyList() }
    val pdfs = remember(storeVer) { Exports.list(ctx) }
    var deletingPdfs by remember { mutableStateOf(false) }

    Title("Copia de seguridad")
    Hint("Guarda en un archivo .zip los proyectos, los informes, las fotos y la configuración. Guárdalo fuera del teléfono " +
        "(Drive, Dropbox, el computador): sirve si cambias de teléfono o si lo pierdes.")
    if (hasTeam) Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(includeTeam, { includeTeam = it })
        Text("Incluir el equipo de Dropbox", style = MaterialTheme.typography.bodySmall)
    }
    // Revisión de seguridad 2, F5: la copia lleva el código del equipo sin cifrar.
    if (hasTeam && includeTeam) Text("La copia llevará el código del equipo: quien tenga el archivo podrá subir, borrar o reemplazar " +
        "archivos de la carpeta del equipo y leer el directorio. Guárdala solo donde nadie más entre.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !vm.backupBusy, onClick = { saveBackup.launch("BuildLog copia ${Fmt.stamp(System.currentTimeMillis())}.zip") }) { Text("Crear copia") }
        OutlinedButton(enabled = !vm.backupBusy, onClick = { openBackup.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("Restaurar copia") }
    }
    if (vm.backupBusy) LinearProgressIndicator(Modifier.fillMaxWidth())

    Title("Almacenamiento")
    Text("Fotos: ${photos.size} · ${sizeText(photos.sumOf { it.length() })}")
    Text("PDF exportados: ${pdfs.size} · ${sizeText(pdfs.sumOf { it.length() })}")
    OutlinedButton(enabled = pdfs.isNotEmpty(), onClick = { deletingPdfs = true }) { Text("Borrar todos los PDF exportados") }
    Text("Las fotos y los informes no se borran; los PDF se pueden volver a generar.", style = MaterialTheme.typography.bodySmall)

    vm.restoreInfo?.let { info ->
        // Mientras restaura, los botones se apagan: un segundo toque empezaba otra restauración encima (etapa 4, hallazgo 4).
        AlertDialog(onDismissRequest = { if (!vm.backupBusy) vm.cancelRestore() }, title = { Text("Restaurar copia") },
            text = { Text("Copia del ${Fmt.short(info.createdAt)}: ${plural(info.reports, "informe", "informes")} y ${plural(info.photos, "foto", "fotos")}" +
                (if (info.hasTeam) ", con el equipo de Dropbox" else "") + ".\n\n" +
                "Todo lo que hay ahora en este teléfono se reemplaza por la copia. Si tienes datos nuevos, cancela y crea antes una copia de ellos. " +
                "La app se reiniciará.") },
            confirmButton = { TextButton(enabled = !vm.backupBusy, onClick = { vm.applyRestore() }) {
                Text(if (vm.backupBusy) "Restaurando…" else "Reemplazar y restaurar") } },
            dismissButton = { TextButton(enabled = !vm.backupBusy, onClick = { vm.cancelRestore() }) { Text("Cancelar") } })
    }
    if (deletingPdfs) DeleteDialog("${pdfs.size} PDF exportados", onConfirm = {
        pdfs.forEach(File::delete); deletingPdfs = false; storeVer++
    }, onCancel = { deletingPdfs = false }, detail = "Se pueden volver a generar desde cada informe. No se puede deshacer.")
}

private fun plural(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

/** Buscar e instalar la versión estable o la última publicada en GitHub. */
@Composable
private fun UpdatesBox(version: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("app", 0) }
    var stable by remember { mutableStateOf(prefs.getBoolean("canalEstable", true)) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<Updates.Release?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    val code = remember { runCatching { Updates.installedCode(ctx) }.getOrDefault(0L) }
    Text("Instalada: $version ($code). «Estable» es la versión recomendada; «Última» trae lo más nuevo, aún en prueba.",
        style = MaterialTheme.typography.bodySmall)
    fun check() {
        busy = true; msg = null; found = null; apk = null
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { Updates.pick(Updates.list(), stable) }
                when {
                    r == null -> msg = "Aún no hay versiones publicadas en este canal."
                    r.versionCode <= code -> msg = "Ya tienes la versión ${if (stable) "estable" else "más reciente"} (${r.versionName})" +
                        (if (r.versionCode < code) " o una más nueva." else ".")
                    else -> found = r
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e // salió de la pantalla
            } catch (e: Exception) { msg = if (Updates.offline(e)) Updates.OFFLINE else "No se pudo consultar GitHub: ${e.message}" }
            busy = false
        }
    }
    // Cambiar de canal ya busca en ese canal (y queda guardado).
    Chips(listOf("estable" to "Estable", "ultima" to "Última"), if (stable) "estable" else "ultima") {
        val v = it == "estable"
        if (v != stable && !busy) { stable = v; prefs.edit().putBoolean("canalEstable", v).apply(); check() }
    }
    Button(enabled = !busy, onClick = { check() }) { Text(if (busy && progress == null) "Buscando…" else "Buscar actualización") }
    msg?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    fun get(r: Updates.Release) {
        if (busy) return // un segundo toque antes de que se apague el botón no baja otra copia (etapa 4)
        if (!Updates.canInstall(ctx)) { msg = "Autoriza a BuildLog para instalar actualizaciones y vuelve a tocar el botón."; Updates.askInstallPermission(ctx); return }
        val ready = apk
        if (ready != null) { Updates.install(ctx, ready); return }
        busy = true; progress = 0f; msg = null
        // Con el alcance de esta pantalla: al salir de ella, la descarga se detiene (Updates.download revisa si sigue).
        scope.launch {
            try {
                val f = Updates.download(ctx, r) { p -> progress = p }
                val problem = withContext(Dispatchers.IO) { Updates.check(ctx, f) }
                if (problem != null) { msg = problem; f.delete() } else { apk = f; Updates.install(ctx, f) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Updates.Busy) { msg = e.message
            } catch (e: Exception) {
                msg = if (Updates.offline(e)) "Sin internet: la descarga no terminó. Inténtalo cuando tengas conexión." else "No se pudo descargar: ${e.message}"
            }
            busy = false; progress = null
        }
    }
    // Desde el aviso de versión nueva («Instalar»): ya trae la versión y empieza a bajarla.
    val offered = UpdateNotice.offer
    LaunchedEffect(offered) { if (offered != null) { UpdateNotice.offer = null; if (offered.versionCode > code) { found = offered; get(offered) } } }
    // Desde la notificación de versión nueva: busca la más nueva, estable o de prueba, y empieza a bajarla.
    val fromNotice = UpdateNotice.fromNotice
    LaunchedEffect(fromNotice) {
        if (!fromNotice) return@LaunchedEffect
        UpdateNotice.fromNotice = false
        UpdateWatch.clear(ctx)
        busy = true; msg = null; found = null
        val r = try { withContext(Dispatchers.IO) { Updates.pick(Updates.list(), stable = false) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { msg = if (Updates.offline(e)) Updates.OFFLINE else "No se pudo consultar GitHub: ${e.message}"; null }
        busy = false
        when {
            r == null -> if (msg == null) msg = "Aún no hay versiones publicadas."
            r.versionCode <= code -> msg = "Ya tienes la versión más reciente (${r.versionName})."
            else -> { found = r; get(r) }
        }
    }
    found?.let { r ->
        Text("Disponible: BuildLog ${r.versionName}${if (r.prerelease) " (de prueba)" else ""}", style = MaterialTheme.typography.titleSmall)
        if (r.notes.isNotBlank()) Text(r.notes.take(1200), style = MaterialTheme.typography.bodySmall)
        Button(enabled = !busy, onClick = { get(r) }) { Text(if (apk != null) "Instalar" else "Descargar e instalar (${sizeText(r.size)})") }
        progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
    }
}
