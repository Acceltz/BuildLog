package co.buildlog.app.ui

import co.buildlog.app.ItemE
import co.buildlog.app.PdfSettings

/**
 * 0.22: el esquema de páginas de «PDF del informe»: cuántas páginas saldrán y de qué tipo (portada, textos, fotos, hallazgos),
 * calculado con lo que lleva el informe y las opciones, antes de generar. Sin Android: se prueba en el PC. Es un cálculo
 * aproximado (el PDF real acomoda cada texto según su largo): por eso la pantalla dice «unas N páginas».
 */
object PdfPages {
    enum class Kind { COVER, TEXT, PHOTOS, PLAN, FINDINGS, BLANK }

    /** [photos] fotos puestas de [slots] lugares de la página (en las páginas de fotos). */
    data class Page(val kind: Kind, val photos: Int = 0, val slots: Int = 0)

    /** Textos que caben en una página (un cálculo medio: hay textos de una línea y de un párrafo). */
    const val TEXTS_PER_PAGE = 6
    /** Filas de la tabla de hallazgos por página. */
    const val FINDINGS_PER_PAGE = 20

    /** Fotos que caben en una página según el diseño de [PdfSettings.layout] (o el número, si se pide por número). */
    fun perPage(layout: String): Int = when (layout) {
        "FULL" -> 1
        "TWO", "SIDE" -> 2
        "THREE" -> 3
        "FOUR", "GRID" -> 4
        else -> 4
    }

    fun photoPages(photos: Int, perPage: Int): Int = if (photos <= 0) 0 else (photos + perPage - 1) / perPage

    fun estimate(cover: Boolean, texts: Int, photos: Int, layout: String, findings: Int = 0, findingsTable: Boolean = false,
                 plans: Int = 0): List<Page> {
        val out = ArrayList<Page>()
        if (cover) out += Page(Kind.COVER)
        repeat((texts + TEXTS_PER_PAGE - 1) / TEXTS_PER_PAGE) { out += Page(Kind.TEXT) }
        val per = perPage(layout)
        var left = photos
        while (left > 0) { val n = minOf(left, per); out += Page(Kind.PHOTOS, n, per); left -= n }
        repeat(plans) { out += Page(Kind.PLAN) }
        if (findingsTable && findings > 0) repeat((findings + FINDINGS_PER_PAGE - 1) / FINDINGS_PER_PAGE) { out += Page(Kind.FINDINGS) }
        if (out.isEmpty()) out += Page(Kind.BLANK)
        return out
    }

    /** El esquema del informe con sus elementos [items] y las opciones [s] (lo que no se muestra no cuenta). */
    fun of(items: List<ItemE>, s: PdfSettings): List<Page> {
        val texts = if (s.texts) items.count { it.type == "text" || it.type == "table" } else 0
        val photos = if (s.photos) items.count { it.type == "photo" } else 0
        val finds = items.count { it.status.isNotEmpty() && (it.type == "photo" && s.photos || it.type == "text" && s.texts) }
        return estimate(s.cover, texts, photos, s.layout, finds, s.findingsTable, items.count { it.type == "sketch" })
    }

    /** «9 páginas», «1 página»; «unas 9 páginas» cuando es el cálculo y no el PDF de verdad. */
    fun count(n: Int, exact: Boolean): String {
        val t = if (n == 1) "1 página" else "$n páginas"
        return if (exact) t else "unas $t"
    }

    // ---------- hoja «PDF listo» ----------

    /**
     * ¿La hoja «PDF listo» sube sola el PDF al abrirse? Solo si se abrió después de «Generar» ([fromGenerate]: nunca con la vista
     * previa ni al abrir un PDF que ya estaba), el PDF en disco es el del informe de ahora ([fresh]: si no, sería una copia de más en
     * Dropbox), es solo de ese informe ([plain]), hay equipo y proyecto ligado ([linked]) y hay señal ([online]).
     */
    fun autoUpload(fromGenerate: Boolean, fresh: Boolean, plain: Boolean, linked: Boolean, online: Boolean): Boolean =
        fromGenerate && fresh && plain && linked && online

    /** ¿Lo que devolvió la subida ([co.buildlog.app.Sync.uploadExport]) quiere decir que el PDF ya está en la carpeta del equipo? */
    fun uploaded(msg: String): Boolean = msg.startsWith("Subido a Dropbox") || msg.startsWith("Este informe ya está en Dropbox")

    /** Dónde quedó, para «Subido a …»: «Proyecto/Informes/Ana». Vacío si no se sabe. */
    fun uploadedWhere(msg: String): String = when {
        msg.startsWith("Subido a Dropbox:") -> msg.removePrefix("Subido a Dropbox:")
        msg.startsWith("Este informe ya está en Dropbox, en ") -> msg.removePrefix("Este informe ya está en Dropbox, en ")
        else -> ""
    }.split('/').joinToString("/") { it.trim() }.trim('/')

    /**
     * El aviso amarillo de la hoja a partir del aviso del PDF ([co.buildlog.app.PdfExporter.notice]): «3 símbolos no salen: ver
     * cuáles»; si además hay fotos que no se leyeron o textos cortados, «El PDF tiene avisos: ver». Nulo si no hay aviso.
     */
    fun noticeLabel(notice: String?): String? {
        if (notice.isNullOrBlank()) return null
        val lines = notice.lines().filter { it.isNotBlank() }
        val lost = lines.firstOrNull { it.startsWith("El PDF no puede mostrar estos signos") }
        if (lost == null || lines.size > 1) return "El PDF tiene avisos: ver"
        val list = lost.substringAfter("por fuera: ").substringBefore(" (en ").substringBefore(". Si son")
        val more = list.trimEnd().endsWith("…")
        val n = list.removeSuffix("…").trim().split(' ').count { it.isNotBlank() }
        return when {
            more -> "Más de $n símbolos no salen: ver cuáles"
            n == 1 -> "1 símbolo no sale: ver cuál"
            else -> "$n símbolos no salen: ver cuáles"
        }
    }
}
