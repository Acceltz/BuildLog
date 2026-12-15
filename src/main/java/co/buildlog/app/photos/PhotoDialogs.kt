package co.buildlog.app.photos

import co.buildlog.app.*
import co.buildlog.app.ui.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Elegir el proyecto al que se mueven las fotos (las carpetas de la app también, aunque aún no tengan fotos). [onNew]: «Nuevo
 * proyecto…», para crearlo y mover ahí.
 */
@Composable
fun MoveDialog(projects: List<DcimNames.Project>, from: Set<String>, onPick: (String) -> Unit, onCancel: () -> Unit, onNew: (() -> Unit)? = null) {
    AlertDialog(onDismissRequest = onCancel, title = { Text("Mover a…") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                if (onNew != null) item {
                    ListItem(headlineContent = { Text("Nuevo proyecto…") }, supportingContent = { Text("Crearlo y mover las fotos ahí") },
                        leadingContent = { Icon(Icons.Default.Add, null) }, modifier = Modifier.clickable { onNew() })
                }
                items(projects.filter { DcimNames.key(it.folder) !in from }, key = { it.folder }) { p ->
                    ListItem(headlineContent = { Text(p.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("DCIM/BuildLog/${p.folder}") }, modifier = Modifier.clickable { onPick(p.folder) })
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/**
 * Elegir el informe al que se agregan las fotos: primero la carpeta, después el informe (los cerrados no reciben fotos). Con
 * [onNew], en la carpeta sale también «[newLabel]»: el informe nace con las fotos adentro.
 */
@Composable
fun ReportPickDialog(groups: List<GroupE>, reports: List<ReportE>, onPick: (ReportE) -> Unit, onCancel: () -> Unit,
                     onNew: ((GroupE) -> Unit)? = null, newLabel: String = "Nuevo informe con esta foto") {
    var group by remember { mutableStateOf<GroupE?>(null) }
    AlertDialog(onDismissRequest = onCancel, title = { Text(group?.let { "Informe de «${it.name}»" } ?: "Agregar a un informe: proyecto") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                val g = group
                if (g == null) items(groups, key = { it.id }) { x ->
                    ListItem(headlineContent = { Text(x.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(reports.count { it.groupId == x.id }.let { if (it == 1) "1 informe" else "$it informes" }) },
                        modifier = Modifier.clickable { group = x })
                } else {
                    val list = reports.filter { it.groupId == g.id && !it.closed }
                    if (onNew != null) item {
                        ListItem(headlineContent = { Text(newLabel) }, leadingContent = { Icon(Icons.Default.Add, null) },
                            modifier = Modifier.clickable { onNew(g) })
                    }
                    if (list.isEmpty()) item { Text(if (onNew != null) "Este proyecto aún no tiene informes abiertos."
                        else "Este proyecto no tiene informes abiertos. Crea uno con el botón Informe de abajo.") }
                    items(list, key = { it.id }) { r ->
                        ListItem(headlineContent = { Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(Fmt.day(r.createdAt)) }, modifier = Modifier.clickable { onPick(r) })
                    }
                }
            }
        },
        confirmButton = { if (group != null) TextButton(onClick = { group = null }) { Text("Otro proyecto") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/**
 * Editar descripción, abscisa, nota y dirección. Con varias fotos, cada campo muestra el valor si todas lo tienen igual; solo
 * se cambia lo que se toque ([onOk] recibe nulo en lo que no cambió).
 */
@Composable
fun EditDialog(shots: List<ShotE>, stationLabel: String, onOk: (String?, String?, String?, String?) -> Unit, onCancel: () -> Unit) {
    fun same(f: (ShotE) -> String) = shots.map(f).distinct().singleOrNull() ?: ""
    val t0 = same { it.title }; val s0 = same { it.station }; val n0 = same { it.note }; val a0 = same { it.address }
    var t by remember { mutableStateOf(t0) }
    var st by remember { mutableStateOf(s0) }
    var n by remember { mutableStateOf(n0) }
    var a by remember { mutableStateOf(a0) }
    val many = shots.size > 1
    AlertDialog(onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(if (many) "Datos de ${shots.size} fotos" else "Datos de la foto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (many) Text("Los campos vacíos tienen datos distintos en cada foto: si escribes algo, se cambia en todas.",
                    style = MaterialTheme.typography.bodySmall)
                TextBox(t, { t = it }, "Descripción", Limits.ITEM_TITLE, voice = true)
                TextBox(st, { st = it }, stationLabel, Limits.STATION, placeholder = "K0+120 costado derecho")
                TextBox(n, { n = it }, "Nota", Limits.NOTE, singleLine = false, minLines = 2, voice = true)
                TextBox(a, { a = it }, "Dirección", Limits.ADDRESS)
                Text("La foto limpia no cambia; si tiene copia con marca, se vuelve a dibujar con estos datos.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onOk(t.trim().takeIf { t != t0 }, st.trim().takeIf { st != s0 }, n.trim().takeIf { n != n0 }, a.trim().takeIf { a != a0 })
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}
