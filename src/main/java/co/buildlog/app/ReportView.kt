package co.buildlog.app

/**
 * Reglas de la pantalla del informe (diseño 0.22): la línea «Proyecto › abscisa» de arriba, lo que dice la hoja «Agregar al informe»
 * sobre dónde entra lo nuevo y a qué informe va la foto de después.
 */
object ReportView {
    /**
     * La abscisa de la cabecera: la del elemento más abajo en el informe que tenga una (lo último por donde se pasó); si ninguno
     * tiene, el tramo del proyecto («K12+000 a K12+500») o su abscisa inicial; "" = no se muestra.
     */
    fun station(items: List<ItemE>, info: ProjectInfo): String {
        items.filter { it.station.isNotBlank() }.maxWithOrNull(compareBy<ItemE> { it.position }.thenBy { it.id })?.let { return it.station.trim() }
        val from = info.from.trim(); val to = info.to.trim()
        return when {
            from.isNotEmpty() && to.isNotEmpty() -> "$from a $to"
            else -> from.ifEmpty { to }
        }
    }

    /**
     * Cuántas de [photos] no tienen copia en «Fotos» del proyecto (DCIM/BuildLog, [dcim] = el teléfono la tiene): ni ligadas a una toma
     * por [ItemE.shotId] ni, las de antes de la v13, por [co.buildlog.app.photos.ShotE.itemId]. Esas se pierden al borrarlas del informe.
     */
    fun lost(photos: List<ItemE>, shots: List<co.buildlog.app.photos.ShotE>, dcim: Boolean): Int {
        val ps = photos.filter { it.type == "photo" && it.photo.isNotEmpty() }
        if (!dcim) return ps.size
        val ids = shots.mapTo(HashSet()) { it.id }
        val byItem = shots.mapTo(HashSet()) { it.itemId }
        return ps.count { p -> !(if (p.shotId != 0L) p.shotId in ids else p.id in byItem) }
    }

    /** Lo que dice el cuadro de borrar sobre [photos] fotos, de las que [lost] no tienen copia en «Fotos» del proyecto. */
    fun deleteNote(photos: Int, lost: Int): String = when {
        photos == 0 -> ""
        lost == 0 -> if (photos == 1) "La foto sigue en «Fotos» del proyecto." else "Las fotos siguen en «Fotos» del proyecto."
        lost == photos -> if (photos == 1) "La foto se borra del teléfono: no tiene copia en «Fotos» del proyecto."
            else "Las $photos fotos se borran del teléfono: no tienen copia en «Fotos» del proyecto."
        else -> "$lost de las $photos fotos se borran del teléfono: no tienen copia en «Fotos» del proyecto."
    }

    /**
     * La línea de los PDF del teléfono agregados al final del PDF del informe: «Al final del PDF va «Acta.pdf» (mientras la app siga
     * abierta).» o «Al final del PDF van 3 PDF: «A.pdf», «B.pdf» y 1 más (…)».
     */
    fun annexLine(names: List<String>): String {
        val shown = names.take(2).joinToString(", ") { "«$it»" } + if (names.size > 2) " y ${names.size - 2} más" else ""
        return (if (names.size == 1) "Al final del PDF va $shown" else "Al final del PDF van ${names.size} PDF: $shown") + " (mientras la app siga abierta)."
    }

    /** Fotos del informe: las sueltas y las de los textos. */
    fun photos(items: List<ItemE>): Int = items.count { it.type == "photo" }

    /** Nombre corto de un elemento: su título o, sin título, qué es. */
    fun name(i: ItemE): String = i.title.trim().ifEmpty {
        when (i.type) { "photo" -> "foto"; "sketch" -> "plano"; "table" -> "tabla"; "text" -> "texto"; else -> "elemento" }
    }

    /** Arriba de la hoja «Agregar al informe»: dónde va lo nuevo ([target] = debajo de ese elemento; null = al final). */
    fun where(target: ItemE?): String = if (target == null) "Va debajo del último elemento" else "Va debajo de «${name(target)}»"

    /**
     * A qué informes puede ir la foto de después de un elemento de [report]: a ese mismo si está abierto; si está cerrado, a los
     * abiertos del proyecto ([projectReports]), el más nuevo primero (varios: se pregunta cuál, 0.23); vacío = hay que crear uno.
     */
    fun afterChoices(report: ReportE, projectReports: List<ReportE>): List<ReportE> =
        co.buildlog.app.ui.FichaHallazgo.afterChoices(report.id, (projectReports + report).distinctBy { it.id }.filter { it.groupId == report.groupId })
}
