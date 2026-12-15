package co.buildlog.app

/**
 * «Informe» de la barra (0.22, pedido del usuario el 14 dic): la lista de informes del proyecto actual y, debajo, los abiertos en
 * otros proyectos. Antes abría solo el abierto más reciente. Sin Android, para probarla en el PC ([ListaInformesTest]).
 */
object ReportList {
    /** Los del proyecto: abiertos (el más nuevo arriba) y cerrados (también el más nuevo arriba). */
    fun ofProject(rows: List<ReportRow>): Pair<List<ReportRow>, List<ReportRow>> =
        rows.sortedByDescending { it.r.createdAt }.partition { !it.r.closed }

    /** Abiertos en otros proyectos: los abiertos hace poco primero, luego el más nuevo; a lo sumo [limit]. */
    fun others(recent: List<Long>, reports: List<ReportE>, project: Long, limit: Int = Current.MAX): List<ReportE> =
        Current.list(recent, reports.filter { it.groupId != project }, project, limit)
}
