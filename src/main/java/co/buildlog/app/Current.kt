package co.buildlog.app

import android.content.Context

/**
 * El proyecto actual y los informes abiertos hace poco (0.21, barra de abajo). Proyecto actual: el último proyecto abierto, o el del
 * último informe abierto; la cámara de la barra y la lista «Informes» lo toman (desde la 0.22 «Informe» muestra la lista y ya no abre
 * el abierto más reciente). Lo anota [MainVm] al abrir un proyecto o un informe.
 */
object Current {
    /** Cuántos informes recientes se recuerdan. */
    const val MAX = 30
    private fun p(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

    /** Id del proyecto actual; 0 = ninguno todavía (o se borró: ver [valid]). */
    fun project(c: Context): Long = p(c).getLong("currentProject", 0L)
    /** Ids de los informes abiertos hace poco, el último primero. */
    fun recent(c: Context): List<Long> = parse(p(c).getString("recentReports", null))

    fun openedProject(c: Context, gid: Long) { if (gid > 0 && project(c) != gid) p(c).edit().putLong("currentProject", gid).apply() }
    fun openedReport(c: Context, rid: Long, gid: Long) {
        p(c).edit().putString("recentReports", push(recent(c), rid).joinToString(",")).putLong("currentProject", gid).apply()
    }

    /** [id] queda primero, sin repetirse, y a lo sumo [max]. */
    fun push(list: List<Long>, id: Long, max: Int = MAX): List<Long> = (listOf(id) + list.filter { it != id }).take(max)

    /** Lo guardado («3,1,2»); lo que no se entiende se salta. */
    fun parse(s: String?): List<Long> = s.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.filter { it > 0 }

    /**
     * Informes abiertos para escoger ([ReportList.others]): los abiertos (no cerrados), primero los abiertos hace poco (el último arriba),
     * luego los demás, los del proyecto [current] primero y el más nuevo antes. También salen los de otros proyectos, a lo sumo [limit].
     * [reports]: los de fuera de la papelera ([MainVm.reports]).
     */
    fun list(recent: List<Long>, reports: List<ReportE>, current: Long, limit: Int = MAX): List<ReportE> {
        val open = reports.filter { !it.closed && it.deletedAt == 0L }
        val byId = open.associateBy { it.id }
        val first = recent.mapNotNull { byId[it] }.distinctBy { it.id }
        val seen = first.map { it.id }.toSet()
        val rest = open.filter { it.id !in seen }.sortedWith(compareByDescending<ReportE> { it.groupId == current }.thenByDescending { it.createdAt })
        return (first + rest).take(limit)
    }

    /** [saved] si ese proyecto sigue (no está en la papelera); si no, 0. */
    fun valid(saved: Long, groups: List<GroupE>): Long = if (groups.any { it.id == saved && it.deletedAt == 0L }) saved else 0L
}
