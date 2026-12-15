package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/**
 * «Nuevo proyecto» (0.21): hoja desde abajo. Solo el nombre es obligatorio; lo demás se puede llenar después. Con código del equipo,
 * ofrece vincular a la carpeta del equipo en Dropbox (nunca crea carpetas: las crea quien administra el equipo). «Crear» deja el
 * proyecto hecho y lo abre. Lo escrito se guarda si Android cierra la app con el dictado encima.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewProjectSheet(vm: MainVm, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Lo escrito no se pierde (A12-3): con algo escrito, tocar fuera o deslizar hacia abajo no cierran la hoja y Atrás pregunta.
    var askDiscard by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var component by rememberSaveable { mutableStateOf("") }
    var from by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf("") }
    var contract by rememberSaveable { mutableStateOf("") }
    var autoCover by rememberSaveable { mutableStateOf(true) }
    // Lo demás de «Más datos» (entidad, contratista…), como JSON de ProjectInfo.
    var more by rememberSaveable { mutableStateOf("") }
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    // Interruptor de Dropbox: 0 = como salga solo (prendido si hay carpeta con el mismo nombre), 1 = prendido, 2 = apagado a mano.
    var linkMode by rememberSaveable { mutableIntStateOf(0) }
    var picked by rememberSaveable { mutableStateOf("") }
    var pickOpen by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val team = remember { TeamStore.load(ctx) != null }
    val folders = remember { if (team) Projects.list(ctx) else emptyList() }

    fun info() = ProjectInfo.parse(more).copy(component = component, from = from, to = to, contract = contract, autoCover = autoCover)
    val dirty = HomeRules.dirty(name, info())
    // La hoja guarda la primera función que recibe: esta lee siempre el valor de ahora.
    val dirtyNow by rememberUpdatedState(dirty)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !dirtyNow })
    val folder = if (team) HomeRules.linkFolder(when (linkMode) { 1 -> true; 2 -> false; else -> null }, picked.ifEmpty { null }, name, folders) else null

    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = sheet, properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false), containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
        // Adentro de la hoja: la hoja es su propia ventana y Atrás llega a ella, no a la pantalla de abajo.
        BackHandler { if (!busy) { if (dirtyNow) askDiscard = true else onDismiss() } }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(horizontal = 20.dp)
            .padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Nuevo proyecto", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text("Un proyecto por obra o contrato. Lo demás se puede llenar después.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextBox(name, { name = it }, "Nombre", Limits.FOLDER, voice = true)
            Text("COMPONENTE PRINCIPAL", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ComponentChips(component) { component = it }
            StationFields(from, to, { from = it }, { to = it })
            TextBox(contract, { contract = it }, "Contrato", ProjectInfo.FIELD, placeholder = "Ej.: 123-2026")
            if (team) SwitchRow("Vincular a la carpeta del equipo en Dropbox", folder != null) { on ->
                if (!on) { linkMode = 2; picked = "" }
                else if (HomeRules.matchFolder(name, folders) != null) { linkMode = 1; picked = "" }
                else pickOpen = true
            }
            if (team && folder != null) Text("Carpeta: $folder", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SwitchRow("Foto de portada: la primera que tomes", autoCover) { autoCover = it }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                OutlinedButton(onClick = { moreOpen = true }, Modifier.heightIn(min = 48.dp)) { Text("Más datos") }
                // Con las abscisas a medias o al revés no se crea: se perderían en silencio (el mensaje rojo dice qué falta).
                Button(enabled = name.isNotBlank() && !busy && !ProjectInfo(from = from, to = to).stationsBad(), modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 120.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary),
                    onClick = {
                        busy = true
                        scope.launch {
                            runCatching { vm.createProject(name, info(), folder) }
                                .onSuccess { id -> onDismiss(); vm.go(Screen.Group(id)) }
                                .onFailure { e -> vm.message = "No se pudo crear el proyecto: " + (e.message ?: "intenta de nuevo"); busy = false }
                        }
                    }) { Text("Crear", fontWeight = FontWeight.Bold) }
            }
        }
    }
    if (askDiscard) AlertDialog(onDismissRequest = { askDiscard = false }, properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("¿Descartar el proyecto nuevo?") }, text = { Text("Se pierde lo que escribiste.") },
        confirmButton = { TextButton(onClick = { askDiscard = false; onDismiss() }, Modifier.heightIn(min = 48.dp)) { Text("Descartar", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { askDiscard = false }, Modifier.heightIn(min = 48.dp)) { Text("Seguir escribiendo") } })
    if (moreOpen) ProjectInfoDialog(info(), onOk = { i ->
        more = i.json(); component = i.component; from = i.from; to = i.to; contract = i.contract; moreOpen = false
    }, onCancel = { moreOpen = false })
    if (pickOpen) LinkDialog(folder, folders, onPick = { f ->
        if (f != null) { picked = f; linkMode = 1 } else { picked = ""; linkMode = 2 }
        pickOpen = false
    }, onDismiss = { pickOpen = false })
}

/** Una fila con interruptor de 48 dp o más; toda la fila lo cambia. */
@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), fontSize = 13.sp)
        Switch(on, null)
    }
}
