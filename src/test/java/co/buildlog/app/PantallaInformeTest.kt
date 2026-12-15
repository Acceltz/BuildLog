package co.buildlog.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pantalla del informe, diseño 0.22 ([ReportView]): la abscisa de arriba, dónde entra lo nuevo y a qué informe va la foto de después. */
class PantallaInformeTest {
    private fun item(id: Long, pos: Int, station: String = "", type: String = "photo", title: String = "") =
        ItemE(id = id, reportId = 1, position = pos, type = type, title = title, station = station)

    @Test fun abscisa_laDelElementoMasAbajo_siNoElTramoDelProyecto() {
        val items = listOf(item(1, 0, "K12+100"), item(2, 2, "K12+340 costado derecho "), item(3, 1, "K12+200"), item(4, 3))
        assertEquals("K12+340 costado derecho", ReportView.station(items, ProjectInfo()))
        assertEquals("K12+000 a K12+500", ReportView.station(listOf(item(4, 0)), ProjectInfo(from = "K12+000", to = "K12+500")))
        assertEquals("K12+000", ReportView.station(emptyList(), ProjectInfo(from = "K12+000")))
        assertEquals("", ReportView.station(emptyList(), ProjectInfo()))
    }

    @Test fun fotos_cuentaLasSueltasYLasDeLosTextos() {
        val items = listOf(item(1, 0), item(2, 1, type = "text"), item(3, 2).copy(parentId = 2), item(4, 3, type = "table"))
        assertEquals(2, ReportView.photos(items))
    }

    @Test fun dondeVa_alFinalODebajoDelEscogido() {
        assertEquals("Va debajo del último elemento", ReportView.where(null))
        assertEquals("Va debajo de «Excavación zapata Z-1»", ReportView.where(item(1, 0, type = "text", title = "Excavación zapata Z-1")))
        assertEquals("Va debajo de «tabla»", ReportView.where(item(1, 0, type = "table", title = "  ")))
    }

    /** Revisión final de la 0.22: «sigue en Fotos del proyecto» solo si de verdad tiene copia allá. */
    @Test fun borrar_soloDiceQueSigueEnFotosSiTieneCopia() {
        val ligada = item(1, 0).copy(photo = "a.jpg", shotId = 9)
        val vieja = item(2, 1).copy(photo = "b.jpg") // de antes de la v13: ligada por shots.itemId
        val sola = item(3, 2).copy(photo = "c.jpg")
        val shots = listOf(co.buildlog.app.photos.ShotE(id = 9, uri = "u9", folder = "P", name = "a.jpg", takenAt = 1),
            co.buildlog.app.photos.ShotE(id = 10, uri = "u10", folder = "P", name = "b.jpg", takenAt = 1, itemId = 2))
        assertEquals(0, ReportView.lost(listOf(ligada, vieja), shots, dcim = true))
        assertEquals(1, ReportView.lost(listOf(ligada, sola), shots, dcim = true))
        assertEquals(2, ReportView.lost(listOf(ligada, vieja), shots, dcim = false)) // Android 8 y 9: sin DCIM/BuildLog
        assertEquals(0, ReportView.lost(listOf(item(4, 3, type = "text")), shots, dcim = true))
        assertEquals("La foto sigue en «Fotos» del proyecto.", ReportView.deleteNote(1, 0))
        assertEquals("La foto se borra del teléfono: no tiene copia en «Fotos» del proyecto.", ReportView.deleteNote(1, 1))
        assertEquals("1 de las 3 fotos se borran del teléfono: no tienen copia en «Fotos» del proyecto.", ReportView.deleteNote(3, 1))
        assertEquals("", ReportView.deleteNote(0, 0))
    }

    /** Revisión final de la 0.22: si el «antes» es un texto (hallazgo de la lista de chequeo), en el PDF va su primera foto. */
    @Test fun antesDeTexto_esSuPrimeraFoto() {
        val texto = item(1, 0, type = "text", title = "Casco")
        val kids = listOf(item(3, 5).copy(parentId = 1, photo = "b.jpg"), item(2, 4).copy(parentId = 1, photo = "a.jpg"), item(4, 1).copy(parentId = 1))
        assertEquals(2L, Finding.beforePhoto(texto) { if (it == 1L) kids else emptyList() }?.id)
        assertEquals(null, Finding.beforePhoto(texto) { emptyList() })
        assertEquals(7L, Finding.beforePhoto(item(7, 0).copy(photo = "x.jpg")) { emptyList() }?.id)
        assertEquals(null, Finding.beforePhoto(item(8, 0)) { emptyList() }) // foto sin imagen
        assertEquals(null, Finding.beforePhoto(null) { emptyList() })
    }

    @Test fun lineaDeLosPdfAgregados() {
        assertEquals("Al final del PDF va «Acta.pdf» (mientras la app siga abierta).", ReportView.annexLine(listOf("Acta.pdf")))
        assertEquals("Al final del PDF van 4 PDF: «A.pdf», «B.pdf» y 2 más (mientras la app siga abierta).",
            ReportView.annexLine(listOf("A.pdf", "B.pdf", "C.pdf", "D.pdf")))
    }

    @Test fun fotoDeDespues_vaAlMismoInformeSiEstaAbierto_siNoAlAbiertoMasNuevoDelProyecto() {
        val cerrado = ReportE(id = 1, groupId = 7, title = "Lunes", createdAt = 100, closedAt = 500)
        val abierto = ReportE(id = 2, groupId = 7, title = "Martes", createdAt = 200)
        val nuevo = ReportE(id = 3, groupId = 7, title = "Miércoles", createdAt = 300)
        val otro = ReportE(id = 4, groupId = 8, title = "Otro proyecto", createdAt = 900)
        assertEquals(listOf(2L), ReportView.afterChoices(abierto, listOf(cerrado, abierto, nuevo, otro)).map { it.id })
        // Cerrado con dos abiertos en el proyecto: se pregunta, el más nuevo primero (0.23; antes iba sin preguntar al más nuevo).
        assertEquals(listOf(3L, 2L), ReportView.afterChoices(cerrado, listOf(cerrado, abierto, nuevo, otro)).map { it.id })
        assertEquals(listOf(3L), ReportView.afterChoices(cerrado, listOf(cerrado, nuevo, otro)).map { it.id })
        assertEquals(emptyList<Long>(), ReportView.afterChoices(cerrado, listOf(cerrado, otro)).map { it.id })
    }
}
