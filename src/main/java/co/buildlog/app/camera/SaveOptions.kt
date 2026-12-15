package co.buildlog.app.camera

import co.buildlog.app.photos.DcimStore
import co.buildlog.app.ui.Sw
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

/** Dónde se guardan las fotos de la cámara de BuildLog: DCIM/BuildLog y la copia con marca. En la cámara y en Configuración › Cámara y marca. */
@Composable
fun DcimOptions() {
    val ctx = LocalContext.current
    if (!DcimStore.available) {
        Text("Guardar las fotos en DCIM/BuildLog (y la copia con marca) necesita Android 10 o más.", style = MaterialTheme.typography.bodySmall)
        return
    }
    var dcim by remember { mutableStateOf(CamPrefs.dcim(ctx)) }
    var marked by remember { mutableStateOf(CamPrefs.marked(ctx)) }
    Sw("Guardar las fotos de los informes en DCIM/BuildLog", dcim) { dcim = it; CamPrefs.setDcim(ctx, it) }
    Text("Cada foto de la cámara de BuildLog queda limpia en DCIM/BuildLog/<carpeta>, donde la ven la galería y otras apps (y la copia de Google Fotos, si la usas). " +
        "El informe guarda aparte su propia copia. Las que tomas con el botón Foto de abajo van siempre ahí.", style = MaterialTheme.typography.bodySmall)
    Sw("Guardar también la foto con marca", marked) { marked = it; CamPrefs.setMarked(ctx, it) }
    Text("Al lado de la limpia, con el mismo nombre terminado en «-marca» y la marca pegada (con las opciones de la marca). La limpia no " +
        "cambia: si después cambias los datos en «Fotos», la copia con marca se vuelve a dibujar.", style = MaterialTheme.typography.bodySmall)
}
