package co.buildlog.app.sketch

import co.buildlog.app.*
import co.buildlog.app.map.Pin
import co.buildlog.app.photos.DcimThumb
import co.buildlog.app.ui.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** «Ir a…»: leer lo que se escribe (Este y Norte, latitud y longitud) y revisar que caiga en Colombia. Sin Android: se prueba en el PC. */
object GoTo {
    /**
     * Un número escrito como venga: «4879500,25», «4.879.500,25», «4,879,500.25», «4879500.25», «-74,08». Con punto y coma a la
     * vez, el último es el decimal; con varios del mismo, son de miles. Nulo si no es un número.
     */
    fun number(s0: String): Double? {
        var s = s0.trim().replace(" ", "").replace(" ", "")
        if (s.isEmpty()) return null
        val dot = s.lastIndexOf('.'); val comma = s.lastIndexOf(',')
        s = when {
            dot >= 0 && comma >= 0 -> if (comma > dot) s.replace(".", "").replace(',', '.') else s.replace(",", "")
            comma >= 0 -> if (s.count { it == ',' } > 1) s.replace(",", "") else s.replace(',', '.')
            s.count { it == '.' } > 1 -> s.replace(".", "")
            else -> s
        }
        return s.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    /** Colombia con San Andrés, de sobra (para avisar si un número está mal o es de otro sistema). */
    fun inColombia(lat: Double, lon: Double) = lat in -5.0..16.0 && lon in -83.0..-66.0

    /**
     * Latitud y longitud pegadas de cualquier lado: «4.6097, -74.0817» (Google Maps), «4,6097; -74,0817», «4.6097 -74.0817».
     * Si vienen al revés (longitud primero) y así caen en Colombia, se voltean. Nulo si no son dos números válidos.
     */
    fun latLon(s: String): Pair<Double, Double>? {
        val parts = if (s.contains(';')) s.split(';') else Regex("-?\\d+(?:[.,]\\d+)?").findAll(s).map { it.value }.toList()
        if (parts.size != 2) return null
        val a = number(parts[0]) ?: return null
        val b = number(parts[1]) ?: return null
        if (!inColombia(a, b) && inColombia(b, a)) return b to a
        return if (a in -90.0..90.0 && b in -180.0..180.0) a to b else null
    }

    /** Qué está mal en un Este y Norte de [crs] (nulo si cae en Colombia). */
    fun checkEN(crs: Crs, e: Double, n: Double): String? {
        val ll = Proj.inverse(crs, e, n)
        if (inColombia(ll[0], ll[1])) return null
        val sw = Proj.inverse(crs, n, e)
        return if (inColombia(sw[0], sw[1])) "Ese punto queda fuera de Colombia. ¿Pusiste el Norte en el Este?"
        else "Ese punto queda fuera de Colombia en ${crs.short} (EPSG:${crs.epsg}). Revisa los números o el sistema de coordenadas."
    }

    /** La cruz de «Esquema aquí» en metros de [s]; nula si [h] es de otro esquema o si [s] no está sobre el mapa. */
    fun hereMark(h: SketchHere?, s: Sketch): P? {
        if (h == null || h.id != s.id || !s.geo) return null
        val en = Proj.forward(s.crs, h.lat, h.lon)
        return P(en[0], en[1])
    }
}

/** «Esquema aquí» (etapa 3): el sitio de la foto donde nació el esquema [id]; el editor lo marca con la cruz al abrirlo. */
data class SketchHere(val id: String, val lat: Double, val lon: Double)

/**
 * «Ir a…»: llevar el mapa a un Este y Norte (en el sistema del esquema), a una latitud y longitud, o a donde se tomó una foto.
 * [onGo] recibe latitud, longitud y el punto en metros del esquema (para marcarlo).
 */
@Composable
fun GoToDialog(sk: Sketch, pins: List<Pin>?, items: List<ItemE>, onGo: (Double, Double, P) -> Unit, onCancel: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var e by rememberSaveable { mutableStateOf("") }
    var n by rememberSaveable { mutableStateOf("") }
    var ll by rememberSaveable { mutableStateOf("") }
    val crs = sk.crs
    fun go(lat: Double, lon: Double) { val en = Proj.forward(crs, lat, lon); onGo(lat, lon, P(en[0], en[1])) }
    AlertDialog(onDismissRequest = onCancel, title = { Text("Ir a un sitio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(tab == 0, { tab = 0 }, { Text("Este y Norte") })
                    FilterChip(tab == 1, { tab = 1 }, { Text("Latitud y longitud") })
                    FilterChip(tab == 2, { tab = 2 }, { Text("Una foto") })
                }
                when (tab) {
                    0 -> {
                        Text("En ${crs.short} (EPSG:${crs.epsg}), en metros.", style = MaterialTheme.typography.bodySmall)
                        TextBox(e, { e = it }, "Este (X)", Limits.STATION, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        TextBox(n, { n = it }, "Norte (Y)", Limits.STATION, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        val ev = GoTo.number(e); val nv = GoTo.number(n)
                        val err = if (ev != null && nv != null) GoTo.checkEN(crs, ev, nv) else null
                        if (err != null) Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Button(enabled = ev != null && nv != null && err == null, onClick = {
                            val q = Proj.inverse(crs, ev!!, nv!!); onGo(q[0], q[1], P(ev, nv))
                        }) { Text("Ir") }
                    }
                    1 -> {
                        TextBox(ll, { ll = it }, "Latitud, longitud", Limits.STATION, placeholder = "4.6097, -74.0817")
                        Text("Se puede pegar lo que copia Google Maps.", style = MaterialTheme.typography.bodySmall)
                        val v = GoTo.latLon(ll)
                        if (ll.isNotBlank() && v == null) Text("Escribe dos números: latitud y longitud", color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                        else if (v != null && !GoTo.inColombia(v.first, v.second)) Text("Ojo: ese punto queda fuera de Colombia",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Button(enabled = v != null, onClick = { v?.let { go(it.first, it.second) } }) { Text("Ir") }
                    }
                    else -> {
                        val list = pins
                        when {
                            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            list.isEmpty() -> Text("No hay fotos con GPS (las de la cámara de BuildLog lo guardan si la ubicación está activa).")
                            else -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                                items(list.sortedByDescending { it.takenAt }.take(300), key = { it.key }) { p ->
                                    PhotoRow(p, items.firstOrNull { it.id == p.itemId }) { go(p.lat, p.lon) }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text("Cerrar") } })
}

/** Una foto de la lista: miniatura, fecha y descripción. */
@Composable
fun PhotoRow(p: Pin, item: ItemE?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val m = Modifier.size(56.dp)
        if (item != null) CoverThumb(item, m) else p.uri?.let { DcimThumb(it, m) }
        Column(Modifier.weight(1f)) {
            if (p.takenAt > 0) Text(Fmt.short(p.takenAt), style = MaterialTheme.typography.labelMedium)
            Text(p.title.ifBlank { p.project }, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            if (p.title.isNotBlank()) Text(p.project, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
}
