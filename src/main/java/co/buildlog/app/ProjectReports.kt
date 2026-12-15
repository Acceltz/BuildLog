package co.buildlog.app

import co.buildlog.app.ui.Tone
import java.util.TimeZone
import java.time.ZoneId

/**
 * Lógica pura de la pestaña «Informes» del proyecto (0.21): chips del filtro con su número, etiquetas de cada fila, la línea de la
 * fila, qué informes escogidos se pueden compartir y la búsqueda. Sin Android, para probarla en el PC ([ProyectoInformesTest]).
 */
object ProjectReports {
    /** Un chip del filtro: [tag] "" = «Todos». */
    data class Chip(val tag: String, val label: String, val count: Int)

    /**
     * Chips del filtro: «Todos» primero y luego cada etiqueta con su número de informes (la más usada primero). Solo si hay más de
     * una etiqueta o algún informe sin etiqueta (como hoy); si no, vacío.
     */
    fun chips(reports: List<ReportE>): List<Chip> {
        val tags = reports.flatMap { it.tagList().distinct() }
        val distinct = tags.distinct()
        if (distinct.isEmpty() || (distinct.size == 1 && reports.none { it.tagList().isEmpty() })) return emptyList()
        val counts = tags.groupingBy { it }.eachCount()
        return listOf(Chip("", "Todos", reports.size)) +
            distinct.sortedByDescending { counts[it] ?: 0 }.map { Chip(it, Components.tagName(it), counts[it] ?: 0) }
    }

    /** Los informes con la etiqueta [tag] ("" = todos). */
    fun filter(reports: List<ReportE>, tag: String): List<ReportE> = if (tag.isEmpty()) reports else reports.filter { tag in it.tagList() }

    /** Una etiqueta de estado de la fila. */
    data class State(val text: String, val tone: Tone)

    /**
     * Etiquetas de la fila: «Abierto» (azul) o «Cerrado» (gris) y, si [uploaded] lo sabe ([Sync.uploaded]: solo informes con algo de
     * proyectos vinculados), «Por subir» (ámbar) o «Subido» (verde). Enviado, Devuelto y Aprobado no salen: el teléfono no los sabe.
     */
    fun states(r: ReportE, uploaded: Map<Long, Boolean>): List<State> {
        val base = if (r.closed) State("Cerrado", Tone.GRAY) else State("Abierto", Tone.BLUE)
        return when (uploaded[r.id]) {
            true -> listOf(base, State("Subido", Tone.GREEN))
            false -> listOf(base, State("Por subir", Tone.AMBER))
            null -> listOf(base)
        }
    }

    private fun n(k: Int, one: String, many: String) = if (k == 1) "1 $one" else "$k $many"

    /**
     * «hoy 7:45 a. m. · 12 fotos · 1 plano»: cuándo se creó (como en todo lo demás, con [Fmt.ago]), sus fotos y, si tiene, sus planos.
     */
    fun line(createdAt: Long, photos: Int, plans: Int, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String =
        listOfNotNull(Fmt.ago(createdAt, now, TimeZone.getTimeZone(zone)), n(photos, "foto", "fotos"), if (plans > 0) n(plans, "plano", "planos") else null).joinToString(" · ")

    /** Cuántos planos («sketch») tiene cada informe (id del informe → número). */
    fun planCounts(items: List<ItemE>): Map<Long, Int> = items.filter { it.type == "sketch" }.groupingBy { it.reportId }.eachCount()

    /** De los informes escogidos, los que tienen el PDF al día ([ready]) y cuántos no. */
    data class ShareSplit(val ready: List<Long>, val missing: Int)

    fun shareSplit(ids: List<Long>, ready: Set<Long>): ShareSplit = ids.partition { it in ready }.let { (a, b) -> ShareSplit(a, b.size) }

    /** Aviso de los escogidos que no tienen el PDF al día; "" si todos lo tienen. */
    fun shareNote(missing: Int): String = when {
        missing <= 0 -> ""
        missing == 1 -> "1 informe no tiene el PDF al día: ábrelo y toca «Generar PDF»."
        else -> "$missing informes no tienen el PDF al día: ábrelos y toca «Generar PDF» en cada uno."
    }

    /** «K12+000 → K14+880 · 2,88 km · Obra» de la portada: la misma línea de abscisas y el mismo componente que la tarjeta del Inicio. */
    fun subtitle(i: ProjectInfo): String = listOf(HomeRules.routeLine(i), HomeRules.componentName(i)).filter { it.isNotEmpty() }.joinToString(" · ")

    /** Pestaña con que se abre el proyecto: la que pidió la barra o las cifras ([BarEvents][co.buildlog.app.ui.BarEvents].projectTab) o Informes. */
    fun startTab(event: Int?): Int = if (event != null && event in 0..3) event else 0

    /** Informes del proyecto que dicen [q] en su título. */
    fun byTitle(reports: List<ReportE>, q: String): List<ReportE> = if (q.isBlank()) emptyList() else reports.filter { it.title.contains(q.trim(), true) }

    /** Los informes de esos elementos, sin repetirse y en el orden en que salen. */
    fun reportsOf(items: List<ItemE>): List<Long> = items.map { it.reportId }.distinct()
}
