package co.buildlog.app

import co.buildlog.app.photos.DcimNames
import co.buildlog.app.photos.ProjectPhotoRules
import co.buildlog.app.photos.ProjectPhotoRules.Filter
import co.buildlog.app.photos.ShotE
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

/** 0.22: pestaña «Fotos y videos» del proyecto: filtros con su número, grupos por día y duración de los videos. */
class FotosProyectoTest {
    private val tz = TimeZone.getTimeZone("America/Bogota")
    private fun at(y: Int, m: Int, d: Int, h: Int = 10, min: Int = 0) =
        Calendar.getInstance(tz).apply { clear(); set(y, m - 1, d, h, min) }.timeInMillis
    private val now = at(2026, 12, 14, 18)

    private fun shot(id: Long, itemId: Long = 0) = ShotE(id = id, uri = "u$id", folder = "Obra", name = "BuildLog_$id.jpg", takenAt = 0, itemId = itemId)
    private fun photo(id: Long, t: Long, video: Boolean = false, row: ShotE? = shot(id)) =
        DcimNames.Photo("u$id", if (video) "v$id.mp4" else "BuildLog_$id.jpg", "Obra", t, true, null, row)
    private fun item(id: Long, shotId: Long = 0, type: String = "photo", status: String = "") =
        ItemE(id = id, reportId = 1, position = 0, type = type, photo = "f$id.jpg", shotId = shotId, status = status)

    @Test fun enUnInforme_porShotId_porItemIdViejo_yNoLasDeOtros() {
        val ps = listOf(photo(1, 1), photo(2, 1, row = shot(2, itemId = 50)), photo(3, 1), photo(4, 1, row = null))
        val l = ProjectPhotoRules.links(ps, items = listOf(item(10, shotId = 1), item(50)), findings = emptyList())
        assertEquals(setOf("u1", "u2"), l.inReport)
        // El elemento 50 ya tiene shotId de otra foto: shots.itemId viejo no cuenta.
        val l2 = ProjectPhotoRules.links(ps, items = listOf(item(10, shotId = 1), item(50, shotId = 9)), findings = emptyList())
        assertEquals(setOf("u1"), l2.inReport)
    }

    @Test fun hallazgos_porShotIdOPorShotItemId() {
        val ps = listOf(photo(1, 1), photo(2, 1, row = shot(2, itemId = 50)), photo(3, 1))
        val items = listOf(item(10, shotId = 1, status = Finding.OPEN), item(50, status = Finding.CLOSED), item(11, shotId = 3))
        val l = ProjectPhotoRules.links(ps, items, findings = items.filter { it.status.isNotEmpty() })
        assertEquals(setOf("u1", "u2"), l.finding)
    }

    @Test fun fotoHijaDeUnTextoHallazgo_cuentaComoHallazgo() {
        val ps = listOf(photo(1, 1), photo(2, 1), photo(3, 1))
        val txt = item(7, type = "text", status = Finding.OPEN)
        val hija = item(20, shotId = 1).copy(parentId = 7)
        val otraHija = item(21, shotId = 3).copy(parentId = 8) // texto 8 no es hallazgo
        val items = listOf(hija, otraHija, item(22, shotId = 2))
        val l = ProjectPhotoRules.links(ps, items, listOf(txt))
        assertEquals(setOf("u1"), l.finding)
        assertEquals(setOf("u1", "u2", "u3"), l.inReport)
    }

    @Test fun textoHallazgoSinFotos_noMarcaNada() {
        val ps = listOf(photo(1, 1, row = shot(1, itemId = 7)))
        val txt = item(7, type = "text", status = Finding.OPEN)
        assertTrue(ProjectPhotoRules.links(ps, emptyList(), listOf(txt)).finding.isEmpty())
    }

    @Test fun filtrosYNumeros() {
        val ps = listOf(photo(1, 1), photo(2, 1), photo(3, 1), photo(4, 1, video = true), photo(5, 1, video = true))
        val l = ProjectPhotoRules.Links(inReport = setOf("u1"), finding = setOf("u1", "u2"))
        assertEquals(listOf("u1", "u2", "u3", "u4", "u5"), ProjectPhotoRules.apply(Filter.ALL, ps, l).map { it.uri })
        assertEquals(listOf("u2", "u3"), ProjectPhotoRules.apply(Filter.NO_REPORT, ps, l).map { it.uri })
        assertEquals(listOf("u4", "u5"), ProjectPhotoRules.apply(Filter.VIDEOS, ps, l).map { it.uri })
        assertEquals(listOf("u1", "u2"), ProjectPhotoRules.apply(Filter.FINDINGS, ps, l).map { it.uri })
        assertEquals(mapOf(Filter.ALL to 5, Filter.NO_REPORT to 2, Filter.VIDEOS to 2, Filter.FINDINGS to 2), ProjectPhotoRules.counts(ps, l))
    }

    @Test fun diasConTitulo_hoyAyerYFecha() {
        val ps = listOf(photo(1, at(2026, 12, 14, 9)), photo(2, at(2026, 12, 14, 8)), photo(3, at(2026, 12, 13, 17)),
            photo(4, at(2026, 12, 12, 8)), photo(5, at(2025, 12, 30, 8)))
        val g = ProjectPhotoRules.days(ps, now, tz)
        assertEquals(listOf("Hoy · 14 dic", "Ayer · 13 dic", "12 dic", "30 dic 2025"), g.map { it.title })
        assertEquals(listOf(listOf("u1", "u2"), listOf("u3"), listOf("u4"), listOf("u5")), g.map { d -> d.photos.map { it.uri } })
    }

    @Test fun diasMedianoche_perteneceAlDiaLocal() {
        val g = ProjectPhotoRules.days(listOf(photo(1, at(2026, 12, 14, 0, 1)), photo(2, at(2026, 12, 13, 23, 59))), now, tz)
        assertEquals(listOf("Hoy · 14 dic", "Ayer · 13 dic"), g.map { it.title })
    }

    @Test fun conteoDelDia_fotosYVideos() {
        val ps = (1L..12L).map { photo(it, 1) } + photo(20, 1, video = true)
        assertEquals("12 fotos · 1 video", ProjectPhotoRules.countLabel(ps))
        assertEquals("31 fotos", ProjectPhotoRules.countLabel((1L..31L).map { photo(it, 1) }))
        assertEquals("1 foto", ProjectPhotoRules.countLabel(listOf(photo(1, 1))))
        assertEquals("2 videos", ProjectPhotoRules.countLabel(listOf(photo(1, 1, video = true), photo(2, 1, video = true))))
        assertEquals("1 foto · 2 videos", ProjectPhotoRules.countLabel(listOf(photo(1, 1), photo(2, 1, video = true), photo(3, 1, video = true))))
    }

    @Test fun duracionDelVideo() {
        assertEquals("0:42", ProjectPhotoRules.duration(42_000))
        assertEquals("1:05", ProjectPhotoRules.duration(65_400))
        assertEquals("0:00", ProjectPhotoRules.duration(300))
        assertEquals("1:02:03", ProjectPhotoRules.duration(3_723_000))
        assertNull(ProjectPhotoRules.duration(-1))
        assertNull(ProjectPhotoRules.duration(0))
    }

    @Test fun escogerUnDia_todasONinguna() {
        val day = listOf(photo(1, 1), photo(2, 1))
        assertEquals(setOf("u1", "u2", "u9"), ProjectPhotoRules.toggleDay(setOf("u9"), day))
        assertEquals(setOf("u9"), ProjectPhotoRules.toggleDay(setOf("u9", "u1", "u2"), day))
        assertEquals(setOf("u1", "u2"), ProjectPhotoRules.toggleDay(setOf("u1"), day))
    }
}
