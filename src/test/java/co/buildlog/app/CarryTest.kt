package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/** Datos comunes entre informes de un proyecto ([Carry]): de qué informe, qué parte va en cuál y qué queda en blanco. */
class CarryTest {
    private val obra = Components.byKey("OBRA")!!.template
    private fun at(title: String) = obra.indexOfFirst { it.title == title }

    private fun text(id: Long, title: String, body: String, layout: String = "") =
        ItemE(id = id, reportId = 1, position = id.toInt(), type = "text", title = title, body = body, layout = layout)
    private fun table(id: Long, title: String, t: TableData) =
        ItemE(id = id, reportId = 1, position = id.toInt(), type = "table", title = title, body = t.json())

    private val avance = TableData(listOf("Actividad", "Cantidad del día", "Acumulado", "% de avance"),
        listOf(listOf("Excavación", "12", "120 m3", "45"), listOf("Relleno", "3,5", "40", "10%")))
    private val personal = TableData(listOf("Recurso", "Cantidad", "Observación"),
        listOf(listOf("Oficiales", "4", ""), listOf("Ayudantes", "6", "2 nuevos")))

    /** El informe de ayer, armado con la plantilla de obra y llenado. */
    private val ayer = listOf(
        text(1, "Informacion  general", "Contrato: 045-2026\nFrente / tramo: K0+100\nFecha: 11/12/2026\nHorario de trabajo: 7 a 5"),
        table(2, "Personal y equipo en obra", personal),
        text(3, "Actividades ejecutadas", ""), // vacío: no se copia
        text(4, "Avance", "Un texto que se llama como la tabla"), // otro tipo: no llena la tabla
        table(5, "Avance", avance),
        text(6, "Registro fotográfico", "Fotos del frente", layout = "FOUR"), // sección de fotos: nunca
        ItemE(id = 7, reportId = 1, position = 7, type = "photo", title = "Avance", photo = "a.jpg"), // foto: nunca
        text(8, "Notas sueltas", "Algo que la plantilla no trae"),
    )

    /** 0.22, «Datos comunes (copiar de otro)» en un informe que ya existe: llena solo lo vacío, por título y tipo, sin lo del día. */
    @Test fun intoFillsOnlyEmptyPartsOfAnExistingReport() {
        fun hoy(id: Long, type: String, title: String, body: String, layout: String = "") =
            ItemE(id = id, reportId = 2, position = id.toInt(), type = type, title = title, body = body, layout = layout)
        val hoy = listOf(
            hoy(21, "text", "Información general", ""), // vacío: se llena (sin la fecha)
            hoy(22, "table", "Personal y equipo en obra", TableData(listOf("Recurso", "Cantidad", "Observación"), listOf(listOf("", "", ""))).json()), // tabla vacía: se llena
            hoy(23, "text", "Notas sueltas", "Ya escrito hoy"), // con algo escrito: no se toca
            hoy(24, "text", "Avance", ""), // en el origen «Avance» de texto sí existe: se llena con ese
            hoy(25, "text", "Registro fotográfico", "", layout = "FOUR"), // sección de fotos: nunca
            hoy(26, "text", "", ""), // sin título: nunca
            hoy(27, "table", "Avance", TableData(listOf("Actividad"), emptyList()).json()), // la tabla «Avance» toma la tabla, sin lo del día
        )
        val out = Carry.into(hoy, ayer).toMap()
        assertEquals(setOf(21L, 22L, 24L, 27L), out.keys)
        assertEquals("Contrato: 045-2026\nFrente / tramo: K0+100\nFecha:\nHorario de trabajo: 7 a 5", out[21])
        assertEquals(personal, TableData.parse(out[22]!!))
        assertEquals("Un texto que se llama como la tabla", out[24])
        assertEquals(listOf(listOf("Excavación", "", "120 m3", "45"), listOf("Relleno", "", "40", "10%")), TableData.parse(out[27]!!).rows)
        assertTrue(Carry.into(hoy, emptyList()).isEmpty())
    }

    /**
     * Revisión final de la 0.22: un informe hecho con la plantilla de obra trae sus partes con los rótulos («Contrato:», una fila por
     * recurso): cuentan como vacías y se llenan. Antes no se copiaba nada y el aviso decía que el otro informe no tenía datos.
     */
    @Test fun intoFillsTheRealTemplatePartsWithOnlyTheirLabels() {
        val hoy = obra.mapIndexed { k, p ->
            ItemE(id = 100L + k, reportId = 2, position = k, type = if (p.table != null) "table" else "text", title = p.title,
                body = p.table?.json() ?: p.body, layout = p.layout)
        }
        val out = Carry.into(hoy, ayer).toMap()
        val byTitle = hoy.associate { it.title to it.id }
        assertTrue(out.containsKey(byTitle["Información general"]))
        assertTrue(out.containsKey(byTitle["Personal y equipo en obra"]))
        assertTrue(out.containsKey(byTitle["Avance"]))
        assertEquals(personal, TableData.parse(out[byTitle["Personal y equipo en obra"]]!!))
        // Lo que ya tiene algo escrito no se toca.
        val escrito = hoy.map { if (it.title == "Información general") it.copy(body = "Contrato: 999-2026\nFecha:") else it }
        assertFalse(Carry.into(escrito, ayer).toMap().containsKey(byTitle["Información general"]))
    }

    @Test fun blankMeansOnlyLabels() {
        fun t(body: String, layout: String = "") = ItemE(id = 1, reportId = 1, position = 0, type = "text", title = "x", body = body, layout = layout)
        assertTrue(Carry.blank(t("")))
        assertTrue(Carry.blank(t("Contrato:\nFrente / tramo: \n\n1.\n- ")))
        assertFalse(Carry.blank(t("Contrato: 045")))
        assertFalse(Carry.blank(t("Se excavó la zapata")))
        assertTrue(Carry.blank(t("Contrato:\nClima: soleado / nublado / lluvia"))) // la línea de la plantilla tal cual
        assertFalse(Carry.blank(t("Clima: lluvia")))
        assertFalse(Carry.blank(t("", layout = "FOUR"))) // sección de fotos: nunca
        // Lista de chequeo: sus respuestas son de cada día, no se llenan con las de otro informe.
        assertFalse(Carry.blank(table(1, "t", TableData(listOf("Aspecto", "Cumple", "Observación"), listOf(listOf("Casco", "", ""))))))
        assertTrue(Carry.blank(table(1, "t", TableData(listOf("Recurso", "Cantidad"), listOf(listOf("Ingenieros", ""), listOf("Maestros", ""))))))
        assertFalse(Carry.blank(table(1, "t", TableData(listOf("Recurso", "Cantidad"), listOf(listOf("Ingenieros", "2"))))))
    }

    /** Un informe sin textos ni tablas (hecho con fotos) recibe todas las partes del otro; uno con partes, ninguna. */
    @Test fun missingOnlyForAReportWithoutParts() {
        val fotos = listOf(ItemE(id = 50, reportId = 2, position = 0, type = "photo", title = "", photo = "a.jpg"))
        val parts = Carry.missing(fotos, ayer)
        assertEquals(listOf("Informacion  general", "Personal y equipo en obra", "Avance", "Avance", "Notas sueltas"), parts.map { it.title })
        assertTrue(parts.first().body.contains("Fecha:\n")) // sin lo del día
        assertTrue(Carry.missing(fotos + text(51, "Notas", ""), ayer).isEmpty())
    }

    @Test fun sourceIsLatestOrFirst() {
        val rs = listOf(ReportE(id = 1, groupId = 1, title = "Lunes", createdAt = 100), ReportE(id = 2, groupId = 1, title = "Miércoles", createdAt = 300),
            ReportE(id = 3, groupId = 1, title = "Martes", createdAt = 200))
        assertEquals(2L, Carry.source(rs, Carry.From.PREVIOUS)?.id)
        assertEquals(1L, Carry.source(rs, Carry.From.FIRST)?.id)
        assertNull(Carry.source(rs, Carry.From.NONE))
        assertNull(Carry.source(emptyList(), Carry.From.PREVIOUS))
    }

    @Test fun withTemplateByTitleAndType() {
        val ms = Carry.matches(obra, ayer)
        // Mayúsculas, tildes y espacios de más no cuentan; el texto «Avance» no llena la tabla «Avance».
        assertEquals(listOf(1L to at("Información general"), 2L to at("Personal y equipo en obra"), 5L to at("Avance")),
            ms.map { it.item.id to it.at })
    }

    @Test fun planFillsTemplateAndClearsWhatIsDaily() {
        val p = Carry.plan(obra, ayer)
        assertEquals(obra.size, p.parts.size)
        assertEquals(listOf(at("Información general"), at("Personal y equipo en obra"), at("Avance")), p.copied)
        assertEquals(p.copied, p.review())
        // Títulos y diseños de la plantilla; la fecha queda en blanco.
        assertEquals(Components.Part("Información general", "Contrato: 045-2026\nFrente / tramo: K0+100\nFecha:\nHorario de trabajo: 7 a 5"),
            p.parts[at("Información general")])
        assertEquals(personal, p.parts[at("Personal y equipo en obra")].table)
        // «Avance»: se borra la cantidad del día; actividad, acumulado y % se conservan.
        assertEquals(listOf(listOf("Excavación", "", "120 m3", "45"), listOf("Relleno", "", "40", "10%")), p.parts[at("Avance")].table!!.rows)
        // Lo que no se copió queda como en la plantilla (también la sección de fotos).
        for (k in obra.indices) if (k !in p.copied) assertEquals(obra[k], p.parts[k])
    }

    @Test fun uncheckedPartsAreNotCopied() {
        val p = Carry.plan(obra, ayer, skip = setOf(5L))
        assertEquals(listOf(at("Información general"), at("Personal y equipo en obra")), p.copied)
        assertEquals(obra[at("Avance")], p.parts[at("Avance")])
    }

    @Test fun withoutTemplateCopiesTextsAndTablesInOrder() {
        val p = Carry.plan(null, ayer)
        assertEquals(listOf("Informacion  general", "Personal y equipo en obra", "Avance", "Avance", "Notas sueltas"), p.parts.map { it.title })
        assertEquals(listOf(null, personal, null, Carry.table(avance), null), p.parts.map { it.table })
        assertTrue(p.parts.all { it.layout.isEmpty() })
        assertEquals(p.parts.indices.toList(), p.copied)
    }

    @Test fun nothingToCopy() {
        // Primer informe del proyecto o «No copiar»: la plantilla tal cual, y para llenar sus textos y tablas (sin la sección de fotos).
        val p = Carry.plan(obra, emptyList())
        assertEquals(obra, p.parts)
        assertTrue(p.copied.isEmpty())
        assertEquals(obra.indices.filter { obra[it].layout.isEmpty() }, p.review())
        assertTrue(Carry.plan(null, emptyList()).parts.isEmpty())
        // Solo fotos y partes vacías: nada.
        assertTrue(Carry.matches(null, listOf(ayer[2], ayer[5], ayer[6], table(9, "Vacía", TableData.empty()))).isEmpty())
    }

    @Test fun sameTitleTwiceMatchesInOrder() {
        val tpl = listOf(Components.Part("Observaciones", "-"), Components.Part("Datos generales", "Fecha:"), Components.Part("Observaciones", "-"))
        val src = listOf(text(1, "observaciones", "primera"), text(2, "Observaciones", "segunda"))
        assertEquals(listOf("primera", "Fecha:", "segunda"), Carry.plan(tpl, src).parts.map { it.body })
    }

    @Test fun dailyRules() {
        for (c in listOf("Cantidad del día", "cantidad del dia", "Avance de hoy", "Rendimiento diario")) assertTrue(c, Carry.dailyCol(c))
        // Una columna «Fecha» (de un compromiso, de un ensayo) no es del día: se conserva.
        for (c in listOf("Actividad", "Acumulado", "% de avance", "Cantidad", "Fecha", "Observación")) assertFalse(c, Carry.dailyCol(c))
        for (f in listOf("Fecha", "Fecha de entrega", "Hora de inicio", "Anotaciones del día")) assertTrue(f, Carry.dailyField(f))
        for (f in listOf("Horario de trabajo", "Contratista", "Frente / tramo", "Clima")) assertFalse(f, Carry.dailyField(f))
        assertEquals("Fecha:\nFrente / tramo: K0+100\nHora de inicio:\nHorario de trabajo: 7 a 5\n1. Excavación\nSin campo: fecha: hoy",
            Carry.text("Fecha: 11/12/2026\nFrente / tramo: K0+100\nHora de inicio: 7:00\nHorario de trabajo: 7 a 5\n1. Excavación\nSin campo: fecha: hoy"))
    }

    /** 0.33.1: el informe de hoy nacía con los «Sí», «No» y observaciones de la inspección de ayer. */
    @Test fun laListaDeChequeo_llegaSinLasRespuestasDeAyer() {
        val sst = Components.byKey("SST")!!.template; val epp = sst.first { it.table != null && co.buildlog.app.ui.Checklist.isChecklist(it.table!!) }
        val llena = epp.table!!.let { t -> TableData(t.cols, t.rows.map { r -> r.mapIndexed { k, v -> if (k == 0) v else "Sí" } } + listOf(listOf("Línea de vida", "No", "Rota"))) }
        val ayer = listOf(table(1, epp.title, llena), table(2, "Personal", personal))
        for (plan in listOf(Carry.plan(sst, ayer), Carry.plan(null, ayer))) {
            val t = plan.parts.first { it.title == epp.title }.table!!
            assertEquals("los aspectos, también los agregados", llena.rows.map { it[0] }, t.rows.map { it[0] }); assertTrue(t.rows.all { r -> r.drop(1).all { it.isEmpty() } })
        }
        assertEquals(personal.rows, Carry.plan(null, ayer).parts[1].table!!.rows)
        assertTrue(Carry.missing(emptyList(), ayer)[0].table!!.rows.all { r -> r.drop(1).all { it.isEmpty() } })
    }
}
