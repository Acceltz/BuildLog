package co.buildlog.app

import co.buildlog.app.photos.ShotE
import org.junit.Assert.*
import org.junit.Test

/**
 * 0.21, Inicio y proyecto: las cifras de cada proyecto (informes, fotos, hallazgos abiertos y planos), «Fotos por abscisa» (qué tramos
 * tienen fotos, dónde hay hallazgos abiertos y el tramo sin fotos más largo) y la portada.
 */
class TramosTest {
    @Test fun tramos_cubiertosYPorcentaje() {
        val s = ProjectStats.strip(0.0 to 1000.0, listOf(10.0, 15.0, 510.0, 999.0, 1000.0), emptyList(), n = 10)
        assertEquals(listOf(true, false, false, false, false, true, false, false, false, true), s.bins)
        assertEquals(30, s.percent)
    }

    @Test fun tramos_fueraDelTramoNoCuentan() {
        val s = ProjectStats.strip(12000.0 to 13000.0, listOf(5.0, 13500.0, -3.0), listOf(20000.0), n = 4)
        assertEquals(0, s.percent)
        assertTrue(s.red.isEmpty())
        // Sin fotos: todo el tramo.
        assertEquals("Sin fotos: K12+000 a K13+000", s.gapText())
    }

    @Test fun tramos_elHuecoMasLargo() {
        val s = ProjectStats.strip(0.0 to 1000.0, listOf(50.0, 450.0, 950.0), emptyList(), n = 10)
        // Tramos 1-3 vacíos (100 a 400) y 5-8 vacíos (500 a 900): el más largo es el segundo.
        assertEquals(500.0 to 900.0, s.gap)
        assertEquals("Sin fotos: K0+500 a K0+900", s.gapText())
        assertNull(ProjectStats.strip(0.0 to 100.0, listOf(10.0, 60.0), emptyList(), n = 2).gap)
    }

    @Test fun tramos_hallazgosEnRojo() {
        val s = ProjectStats.strip(1000.0 to 2000.0, emptyList(), listOf(1250.0, 1999.0, 3000.0), n = 10)
        assertEquals(listOf(0.25f, 0.999f), s.red.map { Math.round(it * 1000) / 1000f })
    }

    @Test fun hallazgosAbiertos_sinLosQueYaTienenSeguimiento() {
        val rows = listOf(
            ProjectStats.FindingRow(1, 10, 0, Finding.OPEN, ""),
            ProjectStats.FindingRow(1, 11, 10, Finding.CLOSED, ""),     // cierra el 10
            ProjectStats.FindingRow(1, 12, 0, Finding.PROGRESS, "K0+100"),
            ProjectStats.FindingRow(2, 20, 0, Finding.CLOSED, ""),
        )
        assertEquals(mapOf(1L to 1, 2L to 0), ProjectStats.openFindings(rows))
        assertEquals(listOf("K0+100"), ProjectStats.openFindingRows(rows).map { it.station })
    }

    @Test fun cifras_comoElDiseno() {
        val f = ProjectStats.Figures(48, 1264, 7, 5)
        assertEquals(listOf("48" to "informes", "1.264" to "fotos", "7" to "hallazgos abiertos", "5" to "planos"), f.cells())
        assertEquals(listOf("1" to "informe", "1" to "foto", "1" to "hallazgo abierto", "1" to "plano"), ProjectStats.Figures(1, 1, 1, 1).cells())
    }

    @Test fun tramo_tocado_abreElMapaEnLaFotoMasCercana() {
        val rows = listOf(ProjectStats.StationRow(1, "K0+100", 4.1, -74.1), ProjectStats.StationRow(1, "K0+900", 4.9, -74.9),
            ProjectStats.StationRow(1, "K0+500"), ProjectStats.StationRow(1, "no se entiende", 1.0, 1.0))
        assertEquals(4.9 to -74.9, ProjectStats.near(rows, 700.0))
        assertEquals(4.1 to -74.1, ProjectStats.near(rows, 0.0))
        assertNull(ProjectStats.near(listOf(ProjectStats.StationRow(1, "K0+500")), 10.0))
    }

    @Test fun buscar_loEscritoTalCual() {
        assertEquals("%K12+3%", likeArg(" K12+3 "))
        assertEquals("%50\\%%", likeArg("50%"))
        assertEquals("%a\\_b%", likeArg("a_b"))
    }

    // ---------- portada ----------
    private fun shot(id: Long, at: Long) = ShotE(id, "content://x/$id", "OBRA", "f$id.jpg", at)
    private fun item(id: Long, at: Long) = ItemE(id, 1, 0, "photo", photo = "p$id.jpg", createdAt = at)

    @Test fun portada_laEscogidaPrimero() {
        val c = ProjectStats.pickCover(ProjectInfo(cover = "shot:5"), shot(5, 9), null, shot(1, 1), item(2, 0))
        assertEquals(5L, (c as ProjectStats.Cover.Shot).shot.id)
        val i = ProjectStats.pickCover(ProjectInfo(cover = "item:3"), null, item(3, 9), shot(1, 1), null)
        assertEquals(3L, (i as ProjectStats.Cover.Item).item.id)
    }

    @Test fun portada_automatica_laPrimeraFoto() {
        assertEquals(2L, (ProjectStats.pickCover(ProjectInfo(), null, null, shot(1, 50), item(2, 10)) as ProjectStats.Cover.Item).item.id)
        assertEquals(1L, (ProjectStats.pickCover(ProjectInfo(), null, null, shot(1, 5), item(2, 10)) as ProjectStats.Cover.Shot).shot.id)
        // La escogida ya no existe: la automática.
        assertEquals(1L, (ProjectStats.pickCover(ProjectInfo(cover = "shot:9"), null, null, shot(1, 5), null) as ProjectStats.Cover.Shot).shot.id)
    }

    @Test fun portada_apagada_ninguna() {
        assertEquals(ProjectStats.Cover.None, ProjectStats.pickCover(ProjectInfo(autoCover = false), null, null, shot(1, 5), item(2, 1)))
        assertEquals(ProjectStats.Cover.None, ProjectStats.pickCover(ProjectInfo(), null, null, null, null))
    }

    /** 0.33.1: lo que escribe «Usar K…» («K12+338 costado izquierdo») no contaba. */
    @Test fun abscisaConElCostado_cuentaYSeEncuentra() {
        assertEquals(listOf(12338.0, 120.5, 45.0), ProjectStats.meters(listOf("K12+338 costado izquierdo", "k0 + 120,5, eje", "45", "Piso 3, eje B", "K0+1200 raro")))
        assertEquals(4.9 to -74.9, ProjectStats.near(listOf(ProjectStats.StationRow(1, "K0+900 costado derecho", 4.9, -74.9)), 700.0))
        assertNull("los campos de solo número siguen estrictos", co.buildlog.app.sketch.Geom.parseAbscisa("K12+338 costado izquierdo"))
    }
}
