package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import co.buildlog.app.sketch.AbscisaGps
import co.buildlog.app.sketch.ProjectAxis
import co.buildlog.app.sketch.rememberProjectAxes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Editor de un elemento, a pantalla completa: texto (con sus fotos, de 1 a [MAX_TEXT_PHOTOS]), foto o tabla.
 * Lo escrito sobrevive a girar la pantalla; al salir con cambios pregunta si se guardan. Con el informe cerrado solo se lee.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ItemEditor(vm: MainVm, item: ItemE) {
    val ctx = LocalContext.current
    val all = rememberDb(item.reportId) { reportItems(item.reportId) } ?: emptyList() // lo de su informe (etapa 3)
    val rep = vm.reports.collectAsStateCompat().firstOrNull { it.id == item.reportId }
    val readOnly = rep?.closed == true
    // Borrador (P1): lo escrito sin guardar queda en un archivo mientras se edita. Si la app se cerró antes de guardar (un error,
    // o Android la cerró y no volvió a esta pantalla), al abrir otra vez este elemento vuelve lo que había.
    val drafts = remember { Drafts.dir(ctx) }
    val draft = remember { Drafts.read(drafts, "item", item.id) }
    var title by rememberSaveable { mutableStateOf(draft?.get("title") ?: item.title) }
    var body by rememberSaveable { mutableStateOf(draft?.get("body") ?: item.body) } // en las tablas, el JSON de la tabla
    var note by rememberSaveable { mutableStateOf(draft?.get("note") ?: item.note) }
    var station by rememberSaveable { mutableStateOf(draft?.get("station") ?: item.station) }
    var status by rememberSaveable { mutableStateOf(item.status) }
    var kind by rememberSaveable { mutableStateOf(item.kind) }
    var noGps by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf(draft?.get("address") ?: item.address) }
    var beforeId by rememberSaveable { mutableLongStateOf(item.beforeId) }
    var picking by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ItemE?>(null) }
    val photos = rememberPhotoTaker(vm, item.reportId)
    val kids = all.filter { it.type == "photo" && it.parentId == item.id }.sortedBy { it.position }
    val gps = if (noGps || item.lat == null || item.lon == null) null else item.lat to item.lon
    val kindName = when (item.type) { "photo" -> "foto"; "table" -> "tabla"; "sketch" -> "plano"; else -> "texto" }
    // Sobrevive a tomar una foto, a «Del proyecto» y a que Android cierre la app: lo dictado sin repartir vuelve como una sola frase «Aquí».
    val split = rememberSaveable(saver = androidx.compose.runtime.saveable.Saver<SplitState, String>({ if (it.pieces.isEmpty()) "" else it.said },
        { s -> SplitState().apply { if (s.isNotEmpty()) { said = s; pieces = listOf(VoiceSplit.Piece(s, item.id)) } } })) { SplitState() }
    val splitOn = remember { SplitPrefs.on(ctx) }

    // Lo dictado que espera en «Así lo repartiría» también cuenta: al salir queda en este texto (como «Todo aquí»), no se pierde.
    fun bodyNow() = if (split.pieces.isEmpty()) body else Limits.cut(VoiceSplit.join(body, split.said), Limits.BODY)
    fun settle() { body = bodyNow(); split.pieces = emptyList() }
    fun edited() = item.copy(title = title, body = bodyNow(), note = note, station = station.trim(), status = status,
        kind = if (status.isEmpty()) "" else kind, lat = gps?.first, lon = gps?.second, beforeId = beforeId, address = address.trim(),
        alt = if (gps == null) null else item.alt)
    val changed = !readOnly && edited() != item
    fun save() { if (changed) { settle(); vm.saveItem(edited()) } }
    fun draftNow() = mapOf("title" to title, "body" to bodyNow(), "note" to note, "station" to station, "address" to address)
    // Antes de dictar, la cámara o la galería se escribe el borrador, no el elemento (etapa 4, hallazgo 20): si Android cierra
    // la app encima, lo escrito vuelve, y «Descartar» sigue devolviendo lo de antes (antes ya se había guardado y se perdía).
    fun keepDraft() { if (changed) Drafts.write(drafts, "item", item.id, draftNow()) }
    // Un texto que quedó sin nada (p. ej. «+ Texto» y salir sin escribir) no se deja en el informe. Un hallazgo o una abscisa sin texto sí.
    fun empty(i: ItemE) = Leftovers.empty(i) && kids.isEmpty()
    var left by remember { mutableStateOf(false) }
    fun leave(keep: Boolean) {
        val gone = !readOnly && empty(item) && (!keep || empty(edited()))
        if (keep && !gone) save()
        if (gone) vm.deleteItem(item)
        left = true; Drafts.clear(drafts, "item", item.id) // guardado o descartado: ya no hay borrador
        vm.back()
    }
    // El borrador se escribe medio segundo después del último cambio y se borra cuando no hay nada sin guardar.
    LaunchedEffect(changed, title, body, note, station, address, split.pieces) {
        if (left) return@LaunchedEffect
        if (!changed) Drafts.clear(drafts, "item", item.id)
        else {
            kotlinx.coroutines.delay(500)
            if (!left) Drafts.write(drafts, "item", item.id, draftNow())
        }
    }
    // Al abrir (no al volver de que Android cerrara la app: ahí todo sigue en pantalla), avisa si volvió un borrador.
    var opened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!opened && draft != null && changed) vm.message = "Volvió lo que habías escrito sin guardar. Guárdalo o descártalo al salir."
        opened = true
    }
    BackHandler { if (changed) asking = true else leave(false) }

    var typing by rememberSaveable { mutableStateOf(false) } // «Tipo:» del hallazgo
    val ofText = item.parentId != 0L // foto de un texto: el seguimiento se hace con una foto suelta (etapa 4, hallazgo 18)
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
        // Diseño 0.22 (Editar texto): Atrás, «Editar texto» con el informe y el día debajo, y «Guardar» lleno a la derecha.
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (changed) asking = true else leave(false) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(if (readOnly) "Ver $kindName" else "Editar $kindName", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                if (rep != null) Text(rep.title + " · " + Fmt.dayShort(rep.createdAt), fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!readOnly) Button(onClick = { leave(true) }, Modifier.heightIn(min = 44.dp)) { Text("Guardar", fontWeight = FontWeight.Bold) }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (readOnly) Text("El informe está cerrado: solo se puede ver. Para cambiarlo, reábrelo desde el menú del informe.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            if (item.type == "photo") {
                Thumb(item)
                PhotoSketchLinks(vm, item)
                if (!readOnly) OutlinedButton(onClick = { save(); vm.go(Screen.Annotate(item.id)) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Anotar y filtros de la foto") }
            }
            // Antes de dictar (como antes de la cámara) va el borrador: si Android cierra la app con el dictado encima, no se pierde nada.
            // Con «{ keepDraft() }» y no «::keepDraft»: Compose se queda con la primera referencia (y su «changed» de entonces).
            TextBox(title, { title = it }, "Título", Limits.ITEM_TITLE, voice = true, readOnly = readOnly,
                placeholder = if (item.type == "text") "Observaciones, avance, conclusiones…" else null, beforeDictation = { keepDraft() })
            when (item.type) {
                "text" -> {
                    // Dictado repartido (prueba): lo dictado puede ir a otras partes del informe, después de verlo y aceptarlo.
                    // Con el interruptor apagado no se usa en absoluto (ni para mostrar la tarjeta).
                    fun parts() = VoiceSplit.parts(all, item.reportId, VoiceSplit.Part(item.id, "text", title, body))
                    TextBox(body, { body = it }, "Texto", Limits.BODY, singleLine = false, minLines = 6, voice = true, readOnly = readOnly,
                        onDictated = if (splitOn) { said -> settle(); split.dictated(said, parts(), item.id, body) { body = it } } else null,
                        beforeDictation = { keepDraft() })
                    if (splitOn) SplitCard(split, vm, all, parts(), item.id, body) { body = it }
                }
                "photo" -> TextBox(note, { note = it }, "Nota", Limits.NOTE, singleLine = false, minLines = 3, voice = true, readOnly = readOnly,
                    beforeDictation = { keepDraft() })
                "table" -> TableEditor(TableData.parse(body), readOnly, beforeDictation = { keepDraft() }) { body = it.json() }
            }
            if (!readOnly && (item.type == "text" || item.type == "photo")) SavedTexts(vm) { t ->
                fun add(x: String) = Limits.cut(if (x.isBlank()) t else x + "\n" + t, if (item.type == "text") Limits.BODY else Limits.NOTE)
                if (item.type == "text") body = add(body) else note = add(note)
            }

            if (item.type == "text") {
                Section("Fotos (${kids.size} de $MAX_TEXT_PHOTOS)")
                // Hasta 4 cuadros: las fotos del texto (con su abscisa) y, si cabe otra, «Cámara» y «Fotos».
                val room = !readOnly && kids.size < MAX_TEXT_PHOTOS
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    kids.forEach { k ->
                        Box(Modifier.weight(1f)) {
                            var open by remember { mutableStateOf(false) }
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Opciones de la foto") { open = true }) {
                                CoverThumb(k, Modifier.fillMaxSize())
                                if (k.station.isNotBlank()) Text(k.station, Modifier.align(Alignment.BottomStart).padding(4.dp)
                                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(5.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                                    color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (k.status.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(10.dp)
                                    .background(Color(Finding.color(k.status)), RoundedCornerShape(5.dp)))
                            }
                            DropdownMenu(open, { open = false }) {
                                DropdownMenuItem(text = { Text("Ver") }, onClick = { open = false; save(); vm.go(Screen.Edit(k.id)) })
                                if (!readOnly) {
                                    DropdownMenuItem(text = { Text("Anotar") }, onClick = { open = false; save(); vm.go(Screen.Annotate(k.id)) })
                                    DropdownMenuItem(text = { Text("Quitar") }, onClick = { open = false; deleting = k })
                                    if (rep != null) DropdownMenuItem(text = { Text("Usar de portada") }, leadingIcon = { Checkbox(rep.coverId == k.id, null) },
                                        onClick = { open = false; vm.setCover(rep, if (rep.coverId == k.id) 0L else k.id) })
                                    DropdownMenuItem(text = { Text("Separar del texto") }, onClick = { open = false; vm.detachPhoto(k) })
                                }
                                if (k.lat != null && k.lon != null) DropdownMenuItem(text = { Text("Abrir en mapas") },
                                    onClick = { open = false; openMap(ctx, k.lat, k.lon, k.title.ifBlank { "Foto" }) })
                            }
                        }
                    }
                    // Se guarda antes: si Android cierra la app mientras está la cámara, lo escrito no se pierde.
                    if (room) AddTile("camera", "Cámara", Modifier.weight(1f)) { keepDraft(); photos.camera(0L, item.id) }
                    // «Fotos» (0.23): del proyecto (Fotos y videos, tocar para poner) o del teléfono; sin la carpeta de BuildLog, del teléfono.
                    if (room && kids.size < MAX_TEXT_PHOTOS - 1) Box(Modifier.weight(1f)) {
                        var pick by remember { mutableStateOf(false) }
                        AddTile("grid", "Fotos", Modifier.fillMaxWidth()) {
                            keepDraft()
                            if (co.buildlog.app.photos.DcimStore.available) pick = true else photos.gallery(item.id)
                        }
                        DropdownMenu(pick, { pick = false }) {
                            DropdownMenuItem(text = { Text("Del proyecto") }, onClick = { pick = false; vm.photosParent = item.id; vm.go(Screen.PhotosFor(item.reportId)) })
                            DropdownMenuItem(text = { Text("Del teléfono") }, onClick = { pick = false; photos.gallery(item.id) })
                        }
                    }
                    val used = kids.size + (if (room) 1 else 0) + (if (room && kids.size < MAX_TEXT_PHOTOS - 1) 1 else 0)
                    repeat(MAX_TEXT_PHOTOS - used) { Spacer(Modifier.weight(1f)) }
                }
                // Con 3 fotos no cabe la ficha «Fotos»: la última se escoge igual, del proyecto o del teléfono (revisión final 0.23).
                if (room && kids.size == MAX_TEXT_PHOTOS - 1) Box {
                    var pick by remember { mutableStateOf(false) }
                    TextButton(onClick = { keepDraft(); if (co.buildlog.app.photos.DcimStore.available) pick = true else photos.gallery(item.id) },
                        Modifier.heightIn(min = 48.dp)) { Text("Escoger de las fotos") }
                    DropdownMenu(pick, { pick = false }) {
                        DropdownMenuItem(text = { Text("Del proyecto") }, onClick = { pick = false; vm.photosParent = item.id; vm.go(Screen.PhotosFor(item.reportId)) })
                        DropdownMenuItem(text = { Text("Del teléfono") }, onClick = { pick = false; photos.gallery(item.id) })
                    }
                }
            }

            if (item.type == "text" || item.type == "photo") {
                Section("Ubicación")
                TextBox(station, { station = it }, vm.settings.stationLbl(), Limits.STATION, readOnly = readOnly, placeholder = "K0+120 costado derecho")
                // GPS: el del elemento o, en un texto, el de su primera foto con GPS.
                val g = gps ?: if (item.type == "text") kids.firstOrNull { it.lat != null && it.lon != null }?.let { it.lat!! to it.lon!! } else null
                // «Usar K12+338» (0.23): la abscisa con ese GPS sobre los ejes de los planos emitidos del proyecto. Los ejes se leen una vez
                // y el cálculo va fuera del hilo principal. Informe cerrado: no sale.
                if (!readOnly && rep != null) {
                    val axes by rememberProjectAxes(rep.groupId, vm.groups.collectAsStateCompat())
                    val near by produceState<ProjectAxis.Station?>(null, axes, g) {
                        value = withContext(Dispatchers.Default) { axes?.takeIf { it.isNotEmpty() && g != null }?.let { ProjectAxis.station(it, g!!.first, g.second) } }
                    }
                    near?.takeIf { !AbscisaGps.same(station, it) }?.let { s ->
                        AssistChip(onClick = { station = Limits.cut(AbscisaGps.text(s), Limits.STATION) }, modifier = Modifier.heightIn(min = 48.dp),
                            leadingIcon = { Icon(Icons.Default.LocationOn, null, Modifier.size(18.dp)) },
                            label = { Text("Usar " + s.label, fontWeight = FontWeight.Bold) })
                    }
                }
                if (g == null) Text(if (item.type == "photo") "Sin GPS en esta foto."
                    else "Sin GPS: lo toma la cámara al tomar una foto de este texto.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    val where = (if (item.type == "photo") address else kids.firstOrNull { it.lat != null }?.address.orEmpty()).trim()
                    Text("GPS " + Geo.fmt(g.first, g.second) + if (where.isNotEmpty()) " · $where" else "", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { openMap(ctx, g.first, g.second, title.ifBlank { if (item.type == "photo") "Foto" else "Texto" }) }) { Text("Abrir en mapas") }
                    if (!readOnly && item.type == "photo") TextButton(onClick = { noGps = true }) { Text("Quitar") }
                }
                if (item.type == "photo") {
                    // Altitud y rumbo los mide la cámara de BuildLog; solo se muestran.
                    val measured = listOfNotNull(item.alt?.takeIf { gps != null }?.let { "Altitud: " + Stamp.altitude(it) },
                        item.heading?.let { "Rumbo de la cámara: " + Stamp.bearing(it) })
                    if (measured.isNotEmpty()) Text(measured.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    TextBox(address, { address = it }, "Dirección", Limits.ADDRESS, readOnly = readOnly, placeholder = "Cra. 9 #12-34, Bogotá",
                        hint = if (readOnly) null else "La llena la cámara si hay internet")
                }

                // «Es un hallazgo»: prende el estado (Abierto de entrada), el tipo y la foto «antes».
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(status.isNotEmpty(), enabled = !readOnly, role = Role.Switch) { on ->
                    status = if (on) Finding.OPEN else ""
                }, verticalAlignment = Alignment.CenterVertically) {
                    Text("Es un hallazgo", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Switch(status.isNotEmpty(), null, enabled = !readOnly)
                }
                if (status.isNotEmpty()) ToneSegments(Finding.all.map { Seg(Finding.label(it), statusTone(it), "Estado: " + Finding.label(it)) },
                    Finding.all.indexOf(status), !readOnly, Modifier.fillMaxWidth()) { status = Finding.all[it] }
                // La foto «antes» (seguimiento): en un hallazgo y en toda foto suelta (puede ser seguimiento sin ser hallazgo); la que ya
                // tiene una siempre la muestra, para poder quitarla.
                val showBefore = (!ofText || beforeId != 0L) && (status.isNotEmpty() || item.type == "photo" || beforeId != 0L)
                if (status.isNotEmpty() || showBefore) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (status.isNotEmpty()) AssistChip(onClick = { typing = true }, enabled = !readOnly, modifier = Modifier.heightIn(min = 44.dp),
                            label = { Text("Tipo: " + if (kind.isEmpty()) "sin escoger" else Finding.kindLabel(kind), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        if (showBefore) {
                            val bs = if (beforeId == 0L) null else rememberDb(beforeId) { liveItem(beforeId).map { listOfNotNull(it) } }
                            val b = bs?.firstOrNull()
                            val name = when {
                                beforeId == 0L -> "ninguna"
                                bs == null -> "…"
                                b == null -> "ya no existe"
                                else -> b.title.ifBlank { Fmt.dayShort(b.createdAt) }
                            }
                            AssistChip(onClick = { picking = true }, enabled = !readOnly && rep != null,
                                modifier = Modifier.heightIn(min = 44.dp),
                                leadingIcon = if (b != null) ({ CoverThumb(b, Modifier.size(22.dp).clip(RoundedCornerShape(4.dp))) }) else null,
                                label = { Text("Foto «antes»: $name", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                            if (beforeId != 0L && !readOnly) TextButton(onClick = { beforeId = 0L }, Modifier.heightIn(min = 44.dp)) { Text("Quitar «antes»") }
                        }
                }
                if (ofText && beforeId == 0L) Text("Es una foto de un texto: el seguimiento se hace con una foto suelta.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (typing) KindDialog(kind, rep?.tagList() ?: emptyList(), onChange = { kind = it; typing = false }, onClose = { typing = false })
    if (picking && rep != null) PickBeforeDialog(vm, rep.groupId, item.id, "Foto «antes»",
        onPick = { beforeId = it.id; picking = false }, onCancel = { picking = false })
    if (asking) AlertDialog(onDismissRequest = { asking = false }, title = { Text("¿Guardar los cambios?") },
        text = { Text(if (item.type == "text") "Cambiaste este texto y no lo has guardado." else "Cambiaste esta $kindName y no la has guardado.") },
        confirmButton = { TextButton(onClick = { asking = false; leave(true) }) { Text("Guardar") } },
        dismissButton = {
            Row {
                TextButton(onClick = { asking = false; leave(false) }) { Text("Descartar") }
                TextButton(onClick = { asking = false }) { Text("Seguir editando") }
            }
        })
    deleting?.let { d ->
        // Solo se dice que la foto sigue en «Fotos» si de verdad tiene copia allá (Android 8 y 9, o sin la copia a DCIM, no la tienen).
        val lost by produceState<Int?>(null, d.id) { value = vm.photosWithoutCopy(listOf(d)) }
        val gone = (lost ?: 1) > 0
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(if (gone) "¿Borrar esta foto del texto?" else "¿Quitar esta foto del texto?") },
            text = { Text("Sale del informe. " + (lost?.let { ReportView.deleteNote(1, it) } ?: "")) },
            confirmButton = { TextButton(enabled = lost != null, onClick = { vm.deleteItem(d); deleting = null }) { Text(if (gone) "Borrar" else "Quitar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } })
    }
}

/** Título de una parte del editor, como en el diseño: «FOTOS (2 DE 4)», «UBICACIÓN». */
@Composable
private fun Section(t: String) = Text(t.uppercase(), Modifier.padding(top = 8.dp), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
    letterSpacing = 0.6.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Cuadro para agregar una foto al texto («Cámara» o «Fotos»), del tamaño de las fotos. */
@Composable
private fun AddTile(glyph: String, label: String, modifier: Modifier, onClick: () -> Unit) =
    Column(modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer)
        .clickable(role = Role.Button, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Glyph(glyph, Modifier.size(24.dp), MaterialTheme.colorScheme.onPrimaryContainer)
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }

/** «Insertar texto guardado»: los textos que se repiten (pestaña «Textos» de Plantillas). */
@Composable
private fun SavedTexts(vm: MainVm, onPick: (String) -> Unit) {
    val templates = vm.templates.collectAsStateCompat()
    var menu by remember { mutableStateOf(false) }
    Box {
        AssistChip(onClick = { menu = true }, label = { Text("Insertar texto guardado", fontWeight = FontWeight.Bold) }, modifier = Modifier.heightIn(min = 44.dp),
            leadingIcon = { Glyph("list", Modifier.size(16.dp), MaterialTheme.colorScheme.primary) })
        DropdownMenu(menu, { menu = false }) {
            if (templates.isEmpty()) DropdownMenuItem(text = { Text("Aún no hay. Se crean en Plantillas › Textos.") }, onClick = { menu = false })
            templates.forEach { t -> DropdownMenuItem(text = { Text(t.name) }, onClick = { onPick(t.text); menu = false }) }
        }
    }
}

/**
 * Tabla a mano: encabezados arriba y cada fila como una tarjeta con un campo por columna (cabe en el teléfono aunque
 * tenga 6 columnas). En columnas de «Cumple» o «Estado» hay respuestas de un toque; en las de porcentaje y cantidades,
 * botones para subir y bajar ([Steps]). [editCols] = false: sin cambiar las columnas (solo se llenan las filas).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TableEditor(t: TableData, readOnly: Boolean, editCols: Boolean = true, beforeDictation: (() -> Unit)? = null, onChange: (TableData) -> Unit) {
    fun quick(col: String): List<String> = col.lowercase().let { c ->
        when { "cumple" in c -> listOf("Sí", "No", "N/A"); "estado" in c -> listOf("Cumple", "No cumple", "N/A"); else -> emptyList() }
    }
    fun set(r: Int, k: Int, v: String) = onChange(t.copy(rows = t.rows.mapIndexed { i, row -> if (i == r) row.mapIndexed { j, x -> if (j == k) v else x } else row }))
    fun dropCol(k: Int) = onChange(TableData(t.cols.filterIndexed { j, _ -> j != k }, t.rows.map { r -> r.filterIndexed { j, _ -> j != k } }))
    // Quitar una columna con algo escrito pregunta antes (P6): se borra lo de todas las filas.
    var dropping by remember { mutableStateOf<Int?>(null) }
    if (editCols) Section("Columnas")
    if (editCols) t.cols.forEachIndexed { k, c ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextBox(c, { v -> onChange(t.copy(cols = t.cols.mapIndexed { j, x -> if (j == k) v else x })) }, "Columna ${k + 1}", 60,
                Modifier.weight(1f), readOnly = readOnly)
            if (!readOnly && t.cols.size > 1) IconButton(onClick = { if (t.hasData(k)) dropping = k else dropCol(k) }) {
                Icon(Icons.Default.Close, "Quitar la columna ${k + 1}")
            }
        }
    }
    dropping?.let { k ->
        val name = t.cols.getOrNull(k)?.ifBlank { null } ?: "Columna ${k + 1}"
        AlertDialog(onDismissRequest = { dropping = null },
            title = { Text("¿Quitar la columna «$name»?") },
            text = { Text("Se borra lo escrito en esa columna en todas las filas.") },
            confirmButton = { TextButton(onClick = { dropping = null; if (k < t.cols.size) dropCol(k) }) { Text("Quitar") } },
            dismissButton = { TextButton(onClick = { dropping = null }) { Text("Cancelar") } })
    }
    if (editCols && !readOnly && t.cols.size < TableData.MAX_COLS) TextButton(onClick = {
        onChange(TableData(t.cols + "Columna ${t.cols.size + 1}", t.rows.map { it + "" }))
    }) { Text("+ Columna") }
    Section("Filas (${t.rows.size})")
    t.rows.forEachIndexed { r, row ->
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Fila ${r + 1}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    if (!readOnly) IconButton(onClick = { onChange(t.copy(rows = t.rows.filterIndexed { i, _ -> i != r })) }) {
                        Icon(Icons.Default.Delete, "Borrar la fila ${r + 1}")
                    }
                }
                row.forEachIndexed { k, v ->
                    val label = t.cols[k].ifBlank { "Columna ${k + 1}" }
                    val num = if (readOnly) null else Steps.kind(t.cols[k])
                    if (num != null) NumberCell(v, label, num) { set(r, k, it) }
                    else TextBox(v, { set(r, k, it) }, label, TableData.MAX_CELL, labelLines = 3, singleLine = false, voice = true, readOnly = readOnly,
                        beforeDictation = beforeDictation)
                    val q = quick(t.cols[k])
                    if (q.isNotEmpty() && !readOnly) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        q.forEach { o -> FilterChip(v == o, { set(r, k, if (v == o) "" else o) }, { Text(o) }) }
                    }
                }
            }
        }
    }
    if (!readOnly && t.rows.size < TableData.MAX_ROWS) TextButton(onClick = { onChange(t.copy(rows = t.rows + listOf(List(t.cols.size) { "" }))) }) {
        Text("+ Fila")
    }
}

/**
 * Celda con un número: se escribe a mano o se baja y sube con las flechas (porcentajes de 5 en 5, cantidades de 1 en 1);
 * los porcentajes traen además una barra. Si lo escrito no es un número, las flechas no hacen nada.
 */
@Composable
private fun NumberCell(v: String, label: String, kind: Steps.Kind, onChange: (String) -> Unit) {
    val down = Steps.bump(v, kind, false)
    val up = Steps.bump(v, kind, true)
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextBox(v, onChange, label, TableData.MAX_CELL, Modifier.weight(1f), labelLines = 3)
        IconButton(enabled = down != null && down != v, onClick = { down?.let(onChange) }) {
            Icon(Icons.Default.KeyboardArrowDown, "Bajar «$label»")
        }
        IconButton(enabled = up != null && up != v, onClick = { up?.let(onChange) }) {
            Icon(Icons.Default.KeyboardArrowUp, "Subir «$label»")
        }
    }
    val pct = if (kind == Steps.Kind.PERCENT) Steps.parse(v)?.value?.toFloat() else null
    if (pct != null) Slider(pct.coerceIn(0f, 100f), { x -> Steps.put(v, Math.round(x / 5f) * 5)?.let { if (it != v) onChange(it) } },
        valueRange = 0f..100f, steps = 19)
}
