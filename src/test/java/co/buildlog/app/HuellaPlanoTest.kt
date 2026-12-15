package co.buildlog.app

import co.buildlog.app.sketch.PlanRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Etapa 2: la huella de sincronización con planos en el informe. Un informe sin planos da la misma huella de siempre
 * (HuellaTest la congela); el plano cuenta por su «<id>#<rev>»: al cambiar de revisión (o quitarlo) el informe se vuelve a subir,
 * y con la misma revisión no (la copia emitida no cambia). Las opciones del PDF ([Sync.settingsKey]) no cambian.
 */
class HuellaPlanoTest {
    private val r = ReportE(id = 3, groupId = 1, title = "Informe semanal", createdAt = 1_765_000_000_000)
    private val texto = ItemE(id = 8, reportId = 3, position = 0, type = "text", title = "Avance", body = "Se fundió la placa.")
    private val foto = ItemE(id = 9, reportId = 3, position = 1, type = "photo", title = "Placa", photo = "c.jpg")
    private fun plano(rev: Int) = ItemE(id = 10, reportId = 3, position = 2, type = "sketch", title = "Andén norte", body = PlanRef("mzq81x0a3b", rev).body)
    private fun huella(items: List<ItemE>) = Sync.fingerprint("PROYECTO CRA 9", r, items, PdfSettings(), emptyMap())

    @Test fun elPlanoCuentaPorSuRevision() {
        assertEquals("10|2|sketch|Andén norte|mzq81x0a3b#1|||[]", Sync.itemKey(plano(1), null))
        assertEquals("10|2|sketch|Andén norte|mzq81x0a3b#2|||[]", Sync.itemKey(plano(2), null))
    }

    @Test fun cambiaSoloCuandoCambiaElPlano() {
        val sin = huella(listOf(texto, foto))
        val rev1 = huella(listOf(texto, foto, plano(1)))
        val rev2 = huella(listOf(texto, foto, plano(2)))
        assertNotEquals(sin, rev1)
        assertNotEquals(rev1, rev2)
        // Misma revisión, misma huella: no se vuelve a subir.
        assertEquals(rev1, huella(listOf(texto, foto, plano(1))))
        // Quitar el plano deja la huella de antes.
        assertEquals(sin, huella(listOf(texto, foto)))
    }

    @Test fun lasOpcionesNoCambian() {
        // El plano no agrega opciones al PDF: el texto de fábrica es el mismo que congela HuellaTest.
        assertEquals("PdfSettings(paper=A4, portrait=false, cover=true, quality=ESTANDAR, dpi=150, jpeg=70, texts=true, photos=true, " +
            "notes=true, noEmoji=false, layout=FOUR, table=true, pageTotal=true)", Sync.settingsKey(PdfSettings()))
    }
}
