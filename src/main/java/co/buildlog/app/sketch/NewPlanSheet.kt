package co.buildlog.app.sketch

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import co.buildlog.app.Fmt
import co.buildlog.app.GroupE
import co.buildlog.app.Limits
import co.buildlog.app.MainVm
import co.buildlog.app.Screen
import co.buildlog.app.ui.AddGlyph
import co.buildlog.app.ui.TextBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Dónde nace un plano nuevo (hoja «Nuevo plano», 0.23, p22 del diseño). */
enum class NewPlanKind(val title: String, val glyph: String) {
    MAP("Sobre el mapa, donde estoy", "map"),
    PHOTO("Sobre el mapa, en una foto", "photo"),
    RECEIVED("Encima de un plano recibido", "plan"),
    LOCAL("Sin mapa (metros locales)", "section");

    /** La línea de abajo de cada opción; [crs]: el sistema de los planos nuevos («Origen Nacional»). */
    fun sub(crs: String): String = when (this) {
        MAP -> "Coordenadas reales $crs · sale DXF georreferenciado"
        PHOTO -> "Nace en el punto de la foto, ligado a ella y a su informe"
        RECEIVED -> "Para marcar y devolver sobre el DWG, DXF o LandXML"
        LOCAL -> "Croquis a escala, sin ubicación real"
    }

    companion object {
        /** La opción que se ofrece primero: la última usada entre mapa y sin mapa. */
        fun initial(onMap: Boolean) = if (onMap) MAP else LOCAL
        /**
         * El nombre del plano que nace encima de un plano recibido: el escrito, o el del archivo si se dejó el que la app propone
         * ([proposed]).
         */
        fun receivedTitle(typed: String, proposed: String, file: String): String =
            typed.trim().takeIf { it.isNotEmpty() && it != proposed } ?: file.substringBeforeLast('.').ifBlank { "Plano" }

        /** Hay un nombre escrito a mano (no el propuesto): tocar fuera o deslizar no cierra la hoja y Atrás pregunta (A12-3). */
        fun dirty(typed: String, proposed: String): Boolean = typed.isNotBlank() && typed.trim() != proposed
    }
}

/**
 * Hoja «Nuevo plano» (0.23): sobre el mapa donde estoy, en una foto, encima de un plano recibido o sin mapa; el nombre y el número que
 * le toca. [group]: el proyecto donde nace (desde el proyecto o el escogido en Planos); nulo = sin proyecto.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewPlanSheet(vm: MainVm, group: GroupE?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val opts = SketchPrefs.opts(ctx)
    val proposed = remember { Fmt.titleNow("Plano") }
    var name by rememberSaveable { mutableStateOf(proposed) }
    var kind by rememberSaveable { mutableStateOf(NewPlanKind.initial(opts.newOnMap)) }
    val number by produceState("", group?.id) {
        value = withContext(Dispatchers.IO) {
            runCatching { SketchStore.nextNumber(ctx, Sketch("", "", group?.name.orEmpty(), groupId = group?.id)) }.getOrDefault("")
        }
    }
    val pickPlan = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.incomingGroup = group?.id
            vm.incomingTitle = NewPlanKind.receivedTitle(name, proposed, planName(ctx, uri))
            vm.incomingPlan = uri
            onClose()
            if (vm.screen != Screen.Sketches) vm.go(Screen.Sketches)
        }
    }
    fun create() {
        when (kind) {
            NewPlanKind.PHOTO -> {
                onClose()
                vm.message = "Toca la foto y luego «Plano aquí»: el plano nace en ese punto."
                vm.go(Screen.Photos)
            }
            NewPlanKind.RECEIVED -> runCatching { pickPlan.launch(arrayOf("*/*")) }.onFailure { vm.message = "No hay una app para escoger archivos" }
            else -> {
                val onMap = kind == NewPlanKind.MAP
                SketchPrefs.update(ctx) { it.copy(newOnMap = onMap) }
                onClose()
                scope.launch {
                    val s = withContext(Dispatchers.IO) { createPlan(ctx, name, group, onMap) }
                    // Sobre el mapa: el editor lo abre donde estás (una vez).
                    vm.sketchAtMe = onMap
                    vm.go(Screen.SketchEdit(s.id))
                }
            }
        }
    }
    // Lo escrito no se pierde (A12-3), como en «Nuevo proyecto»: con un nombre escrito, tocar fuera o deslizar no la cierran.
    var askDiscard by rememberSaveable { mutableStateOf(false) }
    val dirtyNow by rememberUpdatedState(NewPlanKind.dirty(name, proposed))
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !dirtyNow })
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet, properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false)) {
        // Adentro de la hoja: la hoja es su propia ventana y Atrás llega a ella.
        BackHandler { if (dirtyNow) askDiscard = true else onClose() }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.padding(horizontal = 4.dp)) {
                Text("Nuevo plano", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Text(group?.name?.let { "en $it" } ?: "Sin proyecto", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            NewPlanKind.entries.forEach { k ->
                val on = k == kind
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface)
                    .border(BorderStroke(if (on) 1.5.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        RoundedCornerShape(14.dp))
                    .clickable(role = Role.RadioButton) { kind = k }.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AddGlyph(k.glyph, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(k.title, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                        Text(k.sub(Proj.byEpsg(opts.newEpsg).short), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    RadioButton(on, onClick = null)
                }
            }
            if (kind != NewPlanKind.PHOTO) TextBox(name, { name = it }, "Nombre", Limits.SKETCH_TITLE, voice = true)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (kind != NewPlanKind.PHOTO && number.isNotBlank()) "Número: $number (automático)" else "", Modifier.weight(1f).padding(start = 4.dp),
                    fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { create() }, enabled = kind == NewPlanKind.PHOTO || name.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)) {
                    Text(when (kind) { NewPlanKind.PHOTO -> "Escoger la foto"; NewPlanKind.RECEIVED -> "Escoger el plano"; else -> "Crear" }, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (askDiscard) AlertDialog(onDismissRequest = { askDiscard = false }, properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("¿Descartar el plano nuevo?") }, text = { Text("Se pierde el nombre que escribiste.") },
        confirmButton = { TextButton(onClick = { askDiscard = false; onClose() }, Modifier.heightIn(min = 48.dp)) { Text("Descartar", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { askDiscard = false }, Modifier.heightIn(min = 48.dp)) { Text("Seguir escribiendo") } })
}

/** Crea el plano en [group] (con los datos del proyecto en la marquilla), sobre el mapa o en metros locales. */
internal fun createPlan(c: Context, title: String, group: GroupE?, onMap: Boolean): Sketch {
    val s = SketchStore.create(c, title, group?.name.orEmpty(), group?.id, group?.let { PlanInfo().withInfo(it.projectInfo()) } ?: PlanInfo())
    val n = s.copy(epsg = SketchPrefs.opts(c).newEpsg, geo = onMap)
    return if (n != s) n.also { SketchStore.save(c, it) } else s
}

/** Sin nada propio: ni plano de fondo ni dibujo. El que se creó para abrir un archivo y se canceló se borra (emulador 0.25.0). */
internal fun emptyForPlan(s: Sketch): Boolean = s.base == null && s.els.isEmpty()

/** Un plano recibido ([uri], ya revisado con [PlanIntake.check]) en un plano nuevo de [group] con el nombre [title]. */
internal fun createOnReceived(c: Context, uri: Uri, title: String?, group: GroupE?): Sketch {
    val t = title?.takeIf { it.isNotBlank() } ?: planName(c, uri).substringBeforeLast('.').ifBlank { "Plano" }
    return createPlan(c, t, group, onMap = false)
}
