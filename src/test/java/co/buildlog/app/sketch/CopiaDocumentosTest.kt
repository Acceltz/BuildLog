package co.buildlog.app.sketch

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Lo que queda en Documents/BuildLog/<proyecto> al compartir o exportar un esquema: el DXF, el LandXML (etapa 3) y el PDF del
 * plano (etapa 3.5). La imagen no (sigue en «Compartir»).
 */
class CopiaDocumentosTest {
    @Test fun pdf_dxf_y_landxml_quedan_en_documents() {
        val fs = listOf("Plano.pdf", "Plano.dxf", "Plano-sobre-plano.dxf", "Plano.xml", "Plano.png", "Plano-R12.dxf", "Plano.DXF").map { File(it) }
        assertEquals(listOf("Plano.pdf" to "application/pdf", "Plano.dxf" to "application/octet-stream",
            "Plano-sobre-plano.dxf" to "application/octet-stream", "Plano.xml" to "text/xml", "Plano-R12.dxf" to "application/octet-stream",
            "Plano.DXF" to "application/octet-stream"),
            SketchFiles.toKeep(fs).map { it.first.name to it.second })
    }

    /**
     * Etapa 3.5: lo exportado de un plano emitido se llama como en Dropbox («<número> - <título> - Rev N»), así la Rev 2 no pisa a
     * la Rev 1 en Documents. El borrador sigue con el título, como antes.
     */
    @Test fun emitido_comoEnDropbox_borrador_conElTitulo() {
        val s = Sketch("p", "Andén norte", "PROYECTO CRA 9", plan = PlanInfo(number = "JP-003"),
            els = listOf(El(1, Kind.WALK, listOf(P(0.0, 0.0), P(30.0, 0.0)), "Andén 1", w = 2.0)))
        assertEquals("Andén norte", SketchFiles.fileName(s))
        val r1 = PlanIssue.issue(s, Purpose.RECORD, "", "13/12/2026", 1)
        assertEquals("JP-003 - Andén norte - Rev 1", SketchFiles.fileName(r1))
        // Cambiado después de emitir: es el borrador de la Rev 2 y se llama como antes.
        val changed = r1.copy(els = r1.els + El(2, Kind.POINT, listOf(P(5.0, 5.0)), "P1"))
        assertEquals("Andén norte", SketchFiles.fileName(changed))
        val r2 = PlanIssue.issue(changed, Purpose.RECORD, "Se agrega P1", "14/12/2026", 2)
        assertEquals("JP-003 - Andén norte - Rev 2", SketchFiles.fileName(r2))
        // Sin título ni número, como antes y como en Dropbox.
        assertEquals("esquema", SketchFiles.fileName(Sketch("v", "")))
        assertEquals("Plano - Rev 1", SketchFiles.fileName(PlanIssue.issue(Sketch("v", ""), Purpose.RECORD, "", "13/12/2026", 1)))
    }
}
