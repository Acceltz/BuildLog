package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.DxfReader
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * Lo que mira la lista de esquemas antes de crear uno con el plano que llegó («Abrir plano», «Abrir con…», «Compartir»).
 * En el emulador (prueba unida de la etapa 1) todo DXF bueno daba «No se pudo abrir el archivo.»: el «está bien» del lector
 * (nulo) se confundía con «no se pudo abrir el archivo» (también nulo).
 */
class PlanIntakeTest {
    private fun stream(s: String) = ByteArrayInputStream(s.toByteArray(Charsets.ISO_8859_1))

    @Test fun dxfBueno_pasa() {
        assertNull(PlanIntake.check(stream("  0\r\nSECTION\r\n  2\r\nHEADER\r\n  9\r\n\$ACADVER\r\n  1\r\nAC1009\r\n")))
        assertNull(PlanIntake.check(stream("0\nSECTION\n2\nENTITIES\n0\nLINE\n")))
    }

    @Test fun loQueNoEsDxf_diceQueEs() {
        assertEquals(DxfReader.NOT_DXF, PlanIntake.check(stream("%PDF-1.4\n")))
        assertNull(PlanIntake.check(stream("AC1032\u0000\u0000")))
        assertEquals(co.buildlog.app.sketch.dwgin.DwgReader.V2007, PlanIntake.check(stream("AC1021\u0000\u0000")))
        assertEquals(DxfReader.EMPTY, PlanIntake.check(stream("")))
    }

    @Test fun sinArchivo_noSePudoAbrir() {
        assertEquals("No se pudo abrir el archivo.", PlanIntake.check(null as java.io.InputStream?))
    }
}
