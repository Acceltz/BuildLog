package co.buildlog.app

import android.content.Context
import java.util.Calendar
import java.util.TimeZone

/**
 * Hoja «Nuevo informe» (0.22, diseño del 14 dic): componente en chips, plantillas en tarjetas (la última usada escogida), copiar los
 * datos comunes del último informe del proyecto y la fecha. El nombre ya no se escribe aquí: es el de siempre (plantilla, fecha y
 * hora) y se cambia con «Renombrar». Lo que no usa Android se prueba en el PC ([ListaInformesTest]).
 */
object NewReport {
    /** Lo que se guarda cuando la última vez se escogió «En blanco» (la clave de «En blanco» es ""). */
    const val BLANK = "-"
    private fun p(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

    /** La plantilla usada la última vez ("" = nunca; [BLANK] = «En blanco»). */
    fun last(c: Context): String = p(c).getString("lastTemplate", "") ?: ""
    fun keep(c: Context, key: String) { p(c).edit().putString("lastTemplate", key.ifEmpty { BLANK }).apply() }

    /**
     * La plantilla que sale escogida: la última usada si sigue ([keys]: las que ve quien usa el teléfono); si no, la del componente del
     * proyecto; si no, la del rol; si no, «En blanco» ("").
     */
    fun initial(last: String, project: String, role: String, keys: Set<String>): String = when {
        last == BLANK -> ""
        last in keys -> last
        project in keys -> project
        role in keys -> role
        else -> ""
    }

    private fun n(k: Int, one: String, many: String) = if (k == 1) "1 $one" else "$k $many"
    private fun isChecklist(t: TableData) = t.cols.any { it.contains("cumple", ignoreCase = true) }

    /** «Obra · 6 secciones · lista de chequeo»: de quién es, sus textos y sus tablas; [t] nula = «En blanco». */
    fun summary(t: ReportTemplates.Template?): String {
        if (t == null) return "Sin secciones"
        val who = if (t.user && t.tag.isEmpty()) "Propia" else if (t.user) "Propia · " + Components.tagName(t.tag) else Components.tagName(t.tag)
        val tables = t.parts.mapNotNull { it.table }
        val checks = tables.count(::isChecklist)
        val texts = t.parts.count { it.table == null }
        return listOfNotNull(who, if (texts > 0) n(texts, "sección", "secciones") else null,
            when (checks) { 0 -> null; 1 -> "lista de chequeo"; else -> "$checks listas de chequeo" },
            (tables.size - checks).takeIf { it > 0 }?.let { n(it, "tabla", "tablas") }).joinToString(" · ")
    }

    private fun cal(t: Long, tz: TimeZone) = Calendar.getInstance(tz).apply { timeInMillis = t }
    private fun sameDay(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    private fun yesterday(now: Long, tz: TimeZone) = cal(now, tz).apply { add(Calendar.DAY_OF_YEAR, -1) }

    /** «Hoy · 14 dic 2026», «Ayer · 13 dic 2026» o «9 dic 2026»: el chip de la fecha. */
    fun dayChip(t: Long, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): String {
        val a = cal(t, tz)
        val d = Fmt.dayYear(t, tz)
        return when {
            sameDay(a, cal(now, tz)) -> "Hoy · $d"
            sameDay(a, yesterday(now, tz)) -> "Ayer · $d"
            else -> d
        }
    }

    /** «Copiar los datos comunes del informe de ayer» (de hoy, del 9 dic): el informe de origen es el último del proyecto. */
    fun copyTitle(source: Long, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): String {
        val a = cal(source, tz)
        val which = when {
            sameDay(a, cal(now, tz)) -> "de hoy"
            sameDay(a, yesterday(now, tz)) -> "de ayer"
            else -> "del " + Fmt.dayShort(source, now, tz)
        }
        return "Copiar los datos comunes del informe $which"
    }

    /** «(Información general, Personal y 2 más)»: lo que se copia, por el nombre de cada parte. */
    fun copyParts(titles: List<String>): String {
        val names = titles.map { it.trim().ifEmpty { "sin título" } }
        val shown = names.take(3).joinToString(", ")
        return "(" + shown + (if (names.size > 3) " y ${names.size - 3} más" else "") + ")"
    }

    /** El día escogido ([y], [m] de 1 a 12, [d]) a la hora de [now]: el informe queda con esa fecha y la hora de crearlo. */
    fun onDay(now: Long, y: Int, m: Int, d: Int, tz: TimeZone = TimeZone.getDefault()): Long =
        cal(now, tz).apply { set(y, m - 1, d) }.timeInMillis
}
