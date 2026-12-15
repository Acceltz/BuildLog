package co.buildlog.app.ui

import co.buildlog.app.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Formatos de entidad en Configuración: IDU, INVIAS (con su NIT), los propios y «Nuevo»; datos, logo y membrete del activo;
 * e «Importar desde un PDF». Lo que se edita se guarda en el formato, así no se pierde al cambiar de uno a otro.
 */
@Composable
fun FormatsSection(vm: MainVm, co: CompanyInfo, setCo: (CompanyInfo) -> Unit) {
    val ctx = LocalContext.current
    var ver by remember { mutableIntStateOf(0) }
    val formats = remember(ver) { Formats.all(ctx) }
    val logo = remember(ver, co.form) { CompanyStore.entityLogo(ctx).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } }
    val head = remember(ver, co.form) { CompanyStore.letterhead(ctx).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } }
    var importing by remember { mutableStateOf<Uri?>(null) }
    var deleting by remember { mutableStateOf(false) }
    // Un formato de versiones anteriores («OTRA») entra a la biblioteca la primera vez.
    LaunchedEffect(Unit) { if (co.form.isNotEmpty() && formats.none { it.id == co.form }) { Formats.keepActive(ctx, co); ver++ } }
    fun edit(n: CompanyInfo) { setCo(n); Formats.keepActive(ctx, n) }
    fun choose(id: String) {
        Formats.keepActive(ctx, co)
        when (id) {
            "" -> { setCo(co.copy(form = "", formImage = false)) }
            "+" -> {
                val f = EntityFormat(Formats.newId(), "", title = "REGISTRO FOTOGRÁFICO")
                Formats.save(ctx, f); setCo(Formats.activate(ctx, f))
            }
            else -> Formats.byId(ctx, id)?.let { setCo(Formats.activate(ctx, it)) }
        }
        ver++
    }
    val pickLogo = rememberLauncherForActivityResultCompat(ActivityResultContracts.PickVisualMedia()) { u: Uri? ->
        if (u != null) {
            if (CompanyStore.setLogo(ctx, u, CompanyStore.entityLogo(ctx))) { Formats.keepActive(ctx, co); ver++ }
            else vm.message = "No se pudo usar esa imagen como logo"
        }
    }
    val pickPdf = rememberLauncherForActivityResultCompat(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) importing = u }

    Text("Encabezado como el de los formatos oficiales: logo de la entidad, nombre y NIT, título, y código, versión y fecha. " +
        "Reemplaza al encabezado de la empresa.", style = MaterialTheme.typography.bodySmall)
    Chips(listOf("" to "Ninguno") + formats.map { it.id to (if (it.builtIn) it.id else it.entity.ifBlank { "Sin nombre" }.take(28)) } +
        listOf("+" to "+ Nuevo"), co.form) { choose(it) }
    OutlinedButton(onClick = { pickPdf.launch(arrayOf("application/pdf")) }, Modifier.fillMaxWidth()) { Text("Importar desde un PDF…") }
    Text("Abre un formato en PDF (por ejemplo, el de la entidad): BuildLog lee sus datos, sus logos, su membrete y sus secciones, " +
        "y con eso crea el formato y, si quieres, una plantilla de informe.", style = MaterialTheme.typography.bodySmall)

    val cur = formats.firstOrNull { it.id == co.form }
    if (co.form.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (logo != null) Image(logo.asImageBitmap(), "Logo de la entidad", Modifier.size(72.dp))
            else Surface(Modifier.size(72.dp), tonalElevation = 2.dp) { Box(contentAlignment = Alignment.Center) { Text("Sin logo", style = MaterialTheme.typography.bodySmall) } }
            Column {
                OutlinedButton(onClick = { pickLogo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Text(if (logo == null) "Logo de la entidad" else "Cambiar logo")
                }
                if (logo != null) TextButton(onClick = { CompanyStore.entityLogo(ctx).delete(); Formats.keepActive(ctx, co); ver++ }) { Text("Quitar logo") }
            }
        }
        if (logo == null && cur?.builtIn == true) Text("Para el logo oficial: importa un formato en PDF de la entidad (se toma de ahí) o elige la imagen del logo.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        @Composable fun F(label: String, v: String, f: (String) -> Unit) =
            OutlinedTextField(v, { f(Limits.cut(it, Limits.COMPANY)) }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        F("Entidad", co.entity) { edit(co.copy(entity = it)) }
        F("NIT de la entidad", co.formNit) { edit(co.copy(formNit = it)) }
        F("Título del formato", co.formTitle) { edit(co.copy(formTitle = it)) }
        F("Código", co.formCode) { edit(co.copy(formCode = it)) }
        F("Versión", co.formVersion) { edit(co.copy(formVersion = it)) }
        F("Fecha del formato", co.formDate) { edit(co.copy(formDate = it)) }
        Text("Copia el código, la versión y la fecha tal como están en el formato vigente de tu contrato: cambian con cada actualización de la entidad. " +
            "Sin logo de la entidad va el de la empresa.", style = MaterialTheme.typography.bodySmall)
        if (head != null) {
            Sw("Usar el membrete del PDF tal cual (imagen)", co.formImage) { edit(co.copy(formImage = it)) }
            Image(head.asImageBitmap(), "Membrete", Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant), contentScale = ContentScale.FillWidth)
            Text(if (co.formImage) "Cada página lleva esta imagen arriba en vez del encabezado dibujado." else "Cada página lleva el encabezado dibujado con los datos de arriba.",
                style = MaterialTheme.typography.bodySmall)
        }
        if (cur != null && !cur.builtIn) TextButton(onClick = { deleting = true }) { Text("Borrar este formato") }
    }
    importing?.let { u -> FormatImportDialog(vm, u, onDone = { n -> importing = null; if (n != null) { setCo(n); ver++ } }) }
    if (deleting && cur != null) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("Borrar formato") },
        text = { Text("¿Borrar el formato «${cur.entity.ifBlank { "Sin nombre" }}» con su logo y membrete? Los PDF ya generados no cambian.") },
        confirmButton = {
            TextButton(onClick = {
                Formats.delete(ctx, cur.id)
                CompanyStore.entityLogo(ctx).delete(); CompanyStore.letterhead(ctx).delete()
                setCo(co.copy(form = "", formImage = false)); deleting = false; ver++
            }) { Text("Borrar") }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancelar") } })
}

/**
 * Importar un formato desde un PDF, con variantes: solo los datos del encabezado (dibujado), el membrete tal cual
 * (imagen recortada de la primera página), el logo que se elija de sus imágenes, y una plantilla de informe con sus secciones.
 * Se guarda en un formato nuevo o en el de IDU o INVIAS.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FormatImportDialog(vm: MainVm, uri: Uri, onDone: (CompanyInfo?) -> Unit) {
    val ctx = LocalContext.current
    val name = remember(uri) { displayName(ctx, uri).removeSuffix(".pdf").removeSuffix(".PDF") }
    var error by remember { mutableStateOf<String?>(null) }
    val res by produceState<FormatImport.Result?>(null, uri) {
        value = try { withContext(Dispatchers.IO) { FormatImport.analyze(ctx, uri) } } catch (e: Throwable) { error = e.message ?: e.toString(); null }
    }
    Dialog(onDismissRequest = { onDone(null) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onDone(null) }) { Icon(Icons.Default.Close, "Cerrar") }
                    Text("Importar formato", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                }
                val r = res
                when {
                    error != null -> Text("No se pudo leer el PDF: $error", Modifier.padding(16.dp))
                    r == null -> Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(); Spacer(Modifier.height(12.dp)); Text("Leyendo «$name»…")
                    }
                    else -> ImportForm(vm, r, name, onDone)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImportForm(vm: MainVm, r: FormatImport.Result, fileName: String, onDone: (CompanyInfo?) -> Unit) {
    val ctx = LocalContext.current
    val f = r.fields
    var entity by remember { mutableStateOf(f.entity) }
    var nit by remember { mutableStateOf(f.nit) }
    var title by remember { mutableStateOf(f.title.ifBlank { "REGISTRO FOTOGRÁFICO" }) }
    var code by remember { mutableStateOf(f.code) }
    var version by remember { mutableStateOf(f.version) }
    var date by remember { mutableStateOf(f.date) }
    // Dónde se guarda: formato nuevo, o el de IDU / INVIAS si el PDF es de ellos.
    val guess = when {
        Regex("(?iu)\\bIDU\\b|desarrollo urbano").containsMatchIn(entity + " " + r.fields.title) -> "IDU"
        Regex("(?iu)INV[IÍ]AS|nacional de v[ií]as").containsMatchIn(entity) -> "INVIAS"
        else -> ""
    }
    var target by remember { mutableStateOf(guess) }
    var logoIdx by remember { mutableIntStateOf(if (r.images.isNotEmpty()) 0 else -1) }
    var useHead by remember { mutableStateOf(r.page != null && (r.noText || r.images.isNotEmpty())) }
    var frac by remember { mutableFloatStateOf(if (r.page != null) 0.13f else 0f) }
    val checked = remember {
        val numbered = r.headings.any { it.second }
        mutableStateListOf<Boolean>().apply { addAll(r.headings.map { !numbered || it.second }) }
    }
    var makeTemplate by remember { mutableStateOf(r.headings.isNotEmpty()) }
    var tplName by remember { mutableStateOf(fileName.take(60)) }
    var tag by remember { mutableStateOf("") }
    val crop = remember(frac, r.page) {
        r.page?.let { p -> Bitmap.createBitmap(p, 0, 0, p.width, (p.height * frac).toInt().coerceIn(8, p.height)) }
    }

    @Composable fun H(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 10.dp))
    @Composable fun F(label: String, v: String, set: (String) -> Unit) =
        OutlinedTextField(v, { set(Limits.cut(it, Limits.COMPANY)) }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("«$fileName» · ${r.pages} ${if (r.pages == 1) "página" else "páginas"}. Revisa lo que se encontró y escoge qué usar.",
                style = MaterialTheme.typography.bodySmall)
            if (r.noText) Text("Este PDF no trae texto (parece escaneado): escribe los datos a mano o usa el membrete tal cual.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)

            H("1. Datos del encabezado")
            F("Entidad", entity) { entity = it }
            F("NIT", nit) { nit = it }
            F("Título del formato", title) { title = it }
            F("Código", code) { code = it }
            F("Versión", version) { version = it }
            F("Fecha del formato", date) { date = it }

            H("2. Logo de la entidad")
            if (r.images.isEmpty()) Text("No hay imágenes en la primera página. Podrás elegir el logo después en Configuración › Formato de la entidad.", style = MaterialTheme.typography.bodySmall)
            else {
                Text("Toca el logo (imágenes de la primera página).", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    r.images.forEachIndexed { k, b ->
                        Image(b.asImageBitmap(), "Imagen ${k + 1}", Modifier.size(96.dp).background(Color.White)
                            .border(if (logoIdx == k) 3.dp else 1.dp, if (logoIdx == k) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                            .clickable { logoIdx = k }.padding(4.dp), contentScale = ContentScale.Fit)
                    }
                    Box(Modifier.size(96.dp).border(if (logoIdx == -1) 3.dp else 1.dp, if (logoIdx == -1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                        .clickable { logoIdx = -1 }, contentAlignment = Alignment.Center) { Text("Ninguno") }
                }
            }

            H("3. Encabezado de cada página")
            Chips(listOf("D" to "Dibujado con los datos", "M" to "Membrete del PDF tal cual"), if (useHead) "M" else "D") { useHead = it == "M" }
            if (r.page == null) Text("No se pudo dibujar la página del PDF: solo sirve el encabezado dibujado.", style = MaterialTheme.typography.bodySmall)
            else if (useHead) {
                Text("Ajusta hasta dónde llega el membrete (la franja de arriba de la primera página).", style = MaterialTheme.typography.bodySmall)
                Slider(frac, { frac = it }, valueRange = 0.04f..0.4f)
                crop?.let { Image(it.asImageBitmap(), "Membrete", Modifier.fillMaxWidth().background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    contentScale = ContentScale.FillWidth) }
            } else Text("Se dibuja una tabla con el logo, la entidad, el NIT, el título, y el código, la versión y la fecha.", style = MaterialTheme.typography.bodySmall)

            H("4. Plantilla de informe")
            if (r.headings.isEmpty()) Text("No se encontraron títulos de sección en el PDF.", style = MaterialTheme.typography.bodySmall)
            else {
                Sw("Crear una plantilla con las secciones del PDF", makeTemplate) { makeTemplate = it }
                if (makeTemplate) {
                    F("Nombre de la plantilla", tplName) { tplName = it }
                    Text("Tipo de informe (etiqueta)", style = MaterialTheme.typography.titleSmall)
                    Chips(listOf("" to "Ninguna") + Access.components(ctx).map { it.key to it.short }, tag) { tag = it }
                    Text("Secciones (las de fotos quedan con 4 fotos por página):", style = MaterialTheme.typography.bodySmall)
                    r.headings.forEachIndexed { k, h ->
                        Row(Modifier.fillMaxWidth().clickable { checked[k] = !checked[k] }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked[k], { checked[k] = it })
                            Text(h.first, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            H("5. Guardar en")
            Chips(listOf("" to "Formato nuevo", "IDU" to "IDU", "INVIAS" to "INVIAS"), target) { target = it }
            Text(if (target.isEmpty()) "Queda como un formato más en la lista y se activa." else "Reemplaza los datos, el logo y el membrete del formato $target y lo activa.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            TextButton(onClick = { onDone(null) }) { Text("Cancelar") }
            Button(onClick = {
                val id = target.ifEmpty { Formats.newId() }
                val ef = EntityFormat(id, entity.trim(), nit.trim(), title.trim(), code.trim(), version.trim(), date.trim(), letterhead = useHead && r.page != null)
                Formats.save(ctx, ef)
                if (logoIdx in r.images.indices) Formats.saveLogo(ctx, id, r.images[logoIdx])
                else if (target.isEmpty()) Formats.logoFile(ctx, id).delete()
                if (r.page != null) Formats.saveHead(ctx, id, r.page, frac.coerceAtLeast(0.04f))
                var msg = "Formato «${entity.ifBlank { "Sin nombre" }}» creado y activado"
                val parts = r.headings.filterIndexed { k, _ -> checked.getOrElse(k) { false } }.map { FormatText.part(it.first) }
                if (makeTemplate && parts.isNotEmpty()) {
                    ReportTemplates.saveUser(ctx, ReportTemplates.Template("u" + System.currentTimeMillis(), tplName.trim().ifBlank { fileName },
                        "Creada desde «$fileName»", tag, parts, user = true))
                    msg += " · plantilla «${tplName.trim().ifBlank { fileName }}» lista en Nuevo informe"
                }
                vm.message = msg
                onDone(Formats.activate(ctx, ef))
            }) { Text("Guardar y usar") }
        }
    }
}
