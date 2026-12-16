package co.buildlog.app.sketch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import co.buildlog.app.GroupE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * La abscisa con el GPS (0.23): lo que se escribe en el campo «Abscisa» de Editar texto («Usar K12+338») y en Datos de la foto de la
 * cámara («Calcular con el GPS»), sobre los ejes del proyecto ([ProjectAxis]). Lo puro se prueba en el PC (`AbscisaGpsTest`).
 */
object AbscisaGps {
    const val NO_LOCATION = "Todavía no hay ubicación: espera la señal del GPS"
    val FAR = "Estás a más de ${ProjectAxis.MAX_OFF.toInt()} m del eje del proyecto"

    /** Lo que se escribe en el campo: «K12+338 costado izquierdo», o solo «K12+338» si va casi sobre el eje. */
    fun text(s: ProjectAxis.Station): String = if (s.side.isEmpty()) s.label else s.label + " " + s.side

    private fun norm(t: String) = t.trim().replace(Regex("\\s+"), " ").lowercase()

    /** Lo que ya dice el campo [current] es justo [s] (sin fijarse en mayúsculas ni espacios de más). */
    fun same(current: String, s: ProjectAxis.Station): Boolean = norm(current) == norm(text(s))

    /**
     * El chip «Usar K12+338»: lo que se escribiría con el punto [lat], [lon]; nulo (no sale) si no hay GPS, no hay ejes, el punto
     * queda lejos del eje o el campo [current] ya dice eso.
     */
    fun suggest(axes: List<ProjectAxis.Axis>?, lat: Double?, lon: Double?, current: String): ProjectAxis.Station? {
        if (axes.isNullOrEmpty() || lat == null || lon == null) return null
        return ProjectAxis.station(axes, lat, lon)?.takeIf { !same(current, it) }
    }

    /** Resultado de «Calcular con el GPS»: lo que se escribe, o el aviso de por qué no se pudo (uno de los dos). */
    data class Calc(val text: String?, val message: String?)

    fun calc(axes: List<ProjectAxis.Axis>, lat: Double?, lon: Double?): Calc {
        if (lat == null || lon == null || !lat.isFinite() || !lon.isFinite()) return Calc(null, NO_LOCATION)
        val s = ProjectAxis.station(axes, lat, lon) ?: return Calc(null, FAR)
        return Calc(text(s), null)
    }
}

/**
 * Los ejes del proyecto [groupId] (nulos mientras se leen; vacíos si no hay). Se leen una vez, fuera del hilo principal. Con
 * [groupId] = 0 no se lee nada.
 */
@Composable
fun rememberProjectAxes(groupId: Long, groups: List<GroupE>): State<List<ProjectAxis.Axis>?> {
    val ctx = LocalContext.current.applicationContext
    return produceState<List<ProjectAxis.Axis>?>(null, groupId) {
        value = if (groupId == 0L) emptyList() else withContext(Dispatchers.IO) {
            // Salir de la pantalla corta la lectura de los LandXML (revisión final de la 0.25.0).
            runCatching { ProjectAxis.load(ctx, groupId, groups, cancelled = { !isActive }) }.getOrDefault(emptyList())
        }
    }
}
