package co.buildlog.app.map

import co.buildlog.app.Components
import co.buildlog.app.photos.DcimNames
import java.util.Calendar
import java.util.TimeZone

/**
 * Lo que el Mapa deja ver (0.23): proyecto, «Hallazgos», fecha («Hoy», «Esta semana», «Todo») y componente (la etiqueta del informe).
 * Cada cosa suma a las otras; [MapFilter.NONE] (el chip «Todos») no quita nada. Sin Android: se prueba en el PC (`MapaFiltrosTest`).
 */
data class MapFilter(val project: String = "", val findings: Boolean = false, val date: Date = Date.ALL, val component: String = "") {
    enum class Date { ALL, TODAY, WEEK }

    /** Los puntos de [pins] que pasan el filtro. [now] y [tz]: para «Hoy» y «Esta semana» (desde el lunes). */
    fun apply(pins: List<Pin>, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): List<Pin> {
        var out = if (project.isEmpty()) pins else MapPins.filter(pins, project)
        if (findings) out = out.filter { it.finding }
        if (component.isNotEmpty()) out = out.filter { p -> p.tags.split(',').any { it.trim() == component } }
        if (date != Date.ALL) {
            val from = since(date, now, tz)
            out = out.filter { it.takenAt in from..now + DAY } // una foto con la hora adelantada hasta un día se cuenta
        }
        return out
    }

    /** Cuántos filtros hay puestos aparte del proyecto (para marcar «Filtros» en el menú). */
    val extras get() = (if (date != Date.ALL) 1 else 0) + (if (component.isNotEmpty()) 1 else 0)

    companion object {
        val NONE = MapFilter()
        private const val DAY = 24L * 3600 * 1000

        /** El comienzo (ms) de «Hoy» (las 00:00) o de «Esta semana» (el lunes a las 00:00). */
        fun since(d: Date, now: Long, tz: TimeZone): Long {
            val c = Calendar.getInstance(tz).apply { timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            if (d == Date.WEEK) c.add(Calendar.DAY_OF_YEAR, -((c.get(Calendar.DAY_OF_WEEK) + 5) % 7)) // lunes = 0
            return if (d == Date.ALL) 0L else c.timeInMillis
        }

        /** Los componentes (claves de etiqueta) que tienen puntos en [pins], con su nombre corto, por nombre. */
        fun components(pins: List<Pin>): List<Pair<String, String>> =
            pins.flatMapTo(LinkedHashSet()) { p -> p.tags.split(',').map { it.trim() }.filter { it.isNotEmpty() } }
                .map { it to (Components.byKey(it)?.short ?: it) }.sortedBy { it.second }

        /**
         * Los chips de proyecto en orden: el actual ([current], su nombre) primero y los demás por nombre. Con el actual sin puntos no
         * sale. [names]: [MapPins.projects].
         */
        fun projectOrder(names: List<String>, current: String): List<String> {
            if (current.isEmpty()) return names
            val k = DcimNames.key(current)
            return names.filter { DcimNames.key(it) == k } + names.filter { DcimNames.key(it) != k }
        }
    }
}
