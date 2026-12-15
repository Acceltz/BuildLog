package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/** Papel del PDF (1.14 de la lista de pendientes): el Oficio de Colombia mide 216 × 330 mm, no el de EE. UU. (216 × 356). */
class PdfPaperTest {
    private fun mm(pt: Float) = pt * 25.4 / 72

    @Test fun carta_yA4_noCambian() {
        assertEquals(612f to 792f, PdfPaper.size("CARTA"))
        assertEquals(595.28f to 841.89f, PdfPaper.size("A4"))
        assertEquals("lo desconocido es A4", PdfPaper.size("A4"), PdfPaper.size("NO_EXISTE"))
    }

    @Test fun oficio_esElDeColombia() {
        val (w, h) = PdfPaper.size("OFICIO")
        assertEquals(216.0, mm(w), 0.05)
        assertEquals(330.0, mm(h), 0.05)
    }
}
