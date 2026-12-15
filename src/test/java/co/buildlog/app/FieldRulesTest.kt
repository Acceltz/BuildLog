package co.buildlog.app

import co.buildlog.app.ui.PDF_LAYOUTS

import org.junit.Assert.*
import org.junit.Test

/** Hallazgos vigentes y huellas de sincronización (pruebas en el PC). */
class FieldRulesTest {
    private fun item(id: Long, status: String = "", before: Long = 0) =
        ItemE(id = id, reportId = 1, position = id.toInt(), type = "photo", status = status, beforeId = before)

    @Test fun hallazgosVigentes_elSeguimientoReemplazaAlAnterior() {
        val a = item(1, Finding.OPEN)
        val b = item(2, Finding.CLOSED, before = 1)   // seguimiento de 1: ya cerrado
        val c = item(3, Finding.PROGRESS)
        val d = item(4)                                // no es hallazgo
        val cur = Finding.current(listOf(a, b, c, d)).map { it.id }
        assertEquals(listOf(2L, 3L), cur)
    }

    @Test fun seguimientoQueNoEsHallazgoNoOcultaAlOriginal() {
        val a = item(1, Finding.OPEN)
        val b = item(2, "", before = 1) // foto de seguimiento sin marcar como hallazgo
        assertEquals(listOf(1L), Finding.current(listOf(a, b)).map { it.id })
    }

    @Test fun cadenaDeSeguimientos_quedaSoloElUltimo() {
        val l = listOf(item(1, Finding.OPEN), item(2, Finding.PROGRESS, 1), item(3, Finding.CLOSED, 2))
        assertEquals(listOf(3L), Finding.current(l).map { it.id })
    }

    @Test fun etiquetasYColoresDeEstado() {
        assertEquals("Abierto", Finding.label(Finding.OPEN))
        assertEquals("En proceso", Finding.label(Finding.PROGRESS))
        assertEquals("Cerrado", Finding.label(Finding.CLOSED))
        assertEquals("", Finding.label(""))
        assertEquals(3, Finding.all.map { Finding.color(it) }.toSet().size)
    }

    @Test fun huellaDeOpciones_igualALa13ConTodoDeFabrica() {
        val k = Sync.settingsKey(PdfSettings())
        assertTrue(k.endsWith("pageTotal=true)"))
        assertEquals(k, Sync.settingsKey(PdfSettings(stationLabel = " ")))
        for (s in listOf(PdfSettings(stamp = true), PdfSettings(photoGps = true), PdfSettings(stationLabel = "PR"),
            PdfSettings(pairs = false), PdfSettings(findingsTable = false), PdfSettings(photoStation = false)))
            assertNotEquals(s.toString(), k, Sync.settingsKey(s))
    }

    /** Quien cambió alguna opción conserva la huella de la 2.4 aunque se agreguen opciones nuevas (auditoría, hallazgo 2). */
    @Test fun huellaDeOpciones_conOpcionesCambiadas_igualALa24() {
        assertEquals("PdfSettings(paper=A4, portrait=false, cover=true, quality=ESTANDAR, dpi=150, jpeg=70, texts=true, photos=true, " +
            "notes=true, noEmoji=false, layout=FOUR, table=true, pageTotal=true)+true, photoTitle=true, photoDate=false, photoLabel=Foto, " +
            "stationLabel=Abscisa, photoStation=true, photoGps=false, stamp=true, stampDate=true, stampGroup=true, stampStation=true, " +
            "stampGps=true, pairs=true, findingsTable=true)", Sync.settingsKey(PdfSettings(stamp = true)))
        assertTrue(Sync.settingsKey(PdfSettings(findingsTable = false)).endsWith("findingsTable=false)"))
    }

    /** Si se sube la versión de la base y no la de la copia, una copia nueva se restauraría en una app vieja y no abriría. */
    @Test fun versionDeLaCopia_igualALaDeLaBase() {
        val last = java.io.File("schemas/co.buildlog.app.Db").list()!!.maxOf { it.substringBefore('.').toInt() }
        assertEquals(last, Backup.DB_VERSION)
    }

    /** Auditoría 2026-12-14 (hallazgo 11): los números de plano ya usados viajan en la copia; los permisos de carpetas no. */
    @Test fun laCopiaLlevaLosNumerosDePlano() {
        assertTrue("planos_numeros" in Backup.PREFS)
        assertFalse("esquema" in Backup.PREFS)
    }

    @Test fun huellaDeElemento_noCambiaSiLosCamposNuevosEstanVacios() {
        val i = ItemE(id = 7, reportId = 1, position = 2, type = "photo", title = "t", note = "n", photo = "a.jpg", ann = "[]")
        // Mismo texto que calculaba la 1.4 para este elemento.
        assertEquals("7|2|photo|t||n|a.jpg|[]", Sync.itemKey(i, null))
        assertNotEquals(Sync.itemKey(i, null), Sync.itemKey(i.copy(station = "K0+100"), null))
        assertNotEquals(Sync.itemKey(i, null), Sync.itemKey(i.copy(status = Finding.OPEN), null))
        assertNotEquals(Sync.itemKey(i, null), Sync.itemKey(i.copy(lat = 4.6, lon = -74.0), null))
        // Sección (2.1): sin diseño propio la huella sigue igual; con diseño cambia y el informe se vuelve a subir.
        val t = ItemE(id = 8, reportId = 1, position = 3, type = "text", title = "Sección", body = "b")
        assertEquals("8|3|text|Sección|b|||[]", Sync.itemKey(t, null))
        assertNotEquals(Sync.itemKey(t, null), Sync.itemKey(t.copy(layout = "TWO"), null))
        val b = ItemE(id = 3, reportId = 1, position = 0, type = "photo", photo = "b.jpg")
        val withBefore = Sync.itemKey(i.copy(beforeId = 3), b)
        assertNotEquals(withBefore, Sync.itemKey(i.copy(beforeId = 3), b.copy(ann = "[x]"))) // si anotan el «antes», se vuelve a subir
        // Filtro (2.2): sin filtro la huella no cambia; con filtro sí (en la foto y en su «antes»).
        assertEquals("7|2|photo|t||n|a.jpg|[]", Sync.itemKey(i.copy(filter = ""), null))
        assertNotEquals(Sync.itemKey(i, null), Sync.itemKey(i.copy(filter = "BW"), null))
        assertEquals(withBefore, Sync.itemKey(i.copy(beforeId = 3), b.copy(filter = "")))
        assertNotEquals(withBefore, Sync.itemKey(i.copy(beforeId = 3), b.copy(filter = "DOC")))
    }

    @Test fun plantillasDeInforme_clavesYDisenosValidos() {
        val keys = ReportTemplates.builtIn.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(listOf("OBRA", "SST", "AMBIENTAL", "SOCIAL", "PMT", "CALIDAD", "LLUVIA", "COMPRA").all { k -> ReportTemplates.builtIn.any { it.key == k } })
        val layouts = PDF_LAYOUTS.map { it.first }
        for (t in ReportTemplates.builtIn) {
            assertTrue(t.name, t.parts.isNotEmpty())
            assertEquals("la etiqueta de la plantilla es su componente", t.key, t.tag)
            for (p in t.parts) assertTrue("${t.name}: ${p.title}", p.layout.isEmpty() || p.layout in layouts)
        }
        for (c in Components.all) {
            assertTrue("${c.name}: tipos de hallazgo", c.findings.isNotEmpty())
            assertTrue("${c.name}: secciones", c.sections.isNotEmpty())
            assertEquals("${c.name}: tipos repetidos", c.findings.size, c.findings.toSet().size)
            assertFalse("${c.name}: «|» separa componente y tipo", c.findings.any { '|' in it })
            for (p in c.sections) assertTrue("${c.name}: ${p.title}", p.layout.isEmpty() || p.layout in layouts)
        }
        for (p in Components.generic) assertTrue(p.title, p.layout.isEmpty() || p.layout in layouts)
    }

    @Test fun informeSinNombre_fechaYHoraSinCaracteresProhibidos() {
        val t = java.util.Calendar.getInstance().apply { set(2026, 11, 12, 8, 5) }.timeInMillis
        assertEquals("Informe 12-12-2026 08.05", Fmt.titleNow("Informe", t))
        assertEquals("Informe 12-12-2026 08.05", Fmt.titleNow("  ", t))
        assertEquals(Fmt.titleNow("Informe SST", t), Fmt.safeFileName(Fmt.titleNow("Informe SST", t)))
        assertEquals("Informe", ReportTemplates.titlePrefix(null))
        assertEquals("Informe SST", ReportTemplates.titlePrefix(ReportTemplates.builtIn.first { it.key == "SST" }))
        val own = ReportTemplates.Template("u1", "Acta IDU", "", "", emptyList(), user = true)
        assertEquals("Acta IDU", ReportTemplates.titlePrefix(own))
    }

    @Test fun tipoDeHallazgoYPortada_soloCambianLaHuellaSiTienenAlgo() {
        val i = ItemE(id = 7, reportId = 1, position = 2, type = "photo", title = "t", note = "n", photo = "a.jpg")
        assertEquals(Sync.itemKey(i, null), Sync.itemKey(i.copy(kind = ""), null))
        assertNotEquals(Sync.itemKey(i, null), Sync.itemKey(i.copy(kind = "SST|Trabajo en alturas sin protección"), null))
        val r = ReportE(id = 1, groupId = 1, title = "Informe", createdAt = 5)
        val s = PdfSettings()
        val base = Sync.fingerprint("g", r, listOf(i), s, emptyMap())
        assertEquals(base, Sync.fingerprint("g", r.copy(tags = "SST"), listOf(i), s, emptyMap())) // la etiqueta no va en el PDF
        assertNotEquals(base, Sync.fingerprint("g", r.copy(coverId = 7), listOf(i), s, emptyMap()))
        // Fotos de un texto (v7): sin texto la huella no cambia; al ponerla en un texto, sí.
        assertEquals(Sync.itemKey(i, null), Sync.itemKey(i.copy(parentId = 0), null))
        assertNotEquals(Sync.itemKey(i, null), Sync.itemKey(i.copy(parentId = 3), null))
        assertEquals("SST · Uso de EPP", Finding.kindLabel("SST|Uso de EPP"))
        assertEquals("Otro", Finding.kindLabel("|Otro"))
        assertEquals("", Finding.kindLabel(""))
    }

    @Test fun etiquetas() {
        assertEquals(listOf("SST", "AMBIENTAL"), ReportE(groupId = 1, title = "x", createdAt = 0, tags = "SST, AMBIENTAL,,").tagList())
        assertEquals("SST", Components.tagName("SST"))
        assertEquals("Vías", Components.tagName("Vías"))
    }

    @Test fun formatoEnPdf_datosDelEncabezado() {
        val text = """
            INSTITUTO DE DESARROLLO URBANO
            NIT. 899.999.081 - 6
            FORMATO REGISTRO FOTOGRÁFICO DE OBRA
            CÓDIGO: FO-IN-04   VERSIÓN: 3   FECHA: 15/03/2024
            Página 1 de 3
        """.trimIndent()
        val f = FormatText.fields(text)
        assertEquals("INSTITUTO DE DESARROLLO URBANO", f.entity)
        assertEquals("899.999.081-6", f.nit)
        assertEquals("FORMATO REGISTRO FOTOGRÁFICO DE OBRA", f.title)
        assertEquals("FO-IN-04", f.code)
        assertEquals("3", f.version)
        assertEquals("15/03/2024", f.date)
        assertEquals(FormatText.Fields(), FormatText.fields(""))
    }

    @Test fun formatoEnPdf_titulosDeSeccion() {
        val text = """
            INSTITUTO DE DESARROLLO URBANO
            CONTENIDO
            1. INFORMACIÓN GENERAL ........ 2
            2. ACTIVIDADES EJECUTADAS ...... 3
            Se ejecutaron actividades de excavación en el costado norte.
            2.1 Personal en obra
            3. REGISTRO FOTOGRÁFICO
            1. INFORMACIÓN GENERAL
            Código: FO-1
        """.trimIndent()
        val h = FormatText.headings(text, setOf("INSTITUTO DE DESARROLLO URBANO"))
        val titles = h.map { it.first }
        assertTrue(titles.toString(), "1. INFORMACIÓN GENERAL" in titles)
        assertTrue("2.1 Personal en obra" in titles)
        assertEquals("sin repetir", titles.size, titles.toSet().size)
        assertFalse("sin el párrafo", titles.any { it.startsWith("Se ejecutaron") })
        assertFalse("sin datos del formato", titles.any { it.startsWith("Código") })
        assertTrue(h.first { it.first == "1. INFORMACIÓN GENERAL" }.second)
        assertEquals("FOUR", FormatText.part("3. REGISTRO FOTOGRÁFICO").layout)
        assertEquals("", FormatText.part("1. INFORMACIÓN GENERAL").layout)
    }
}
