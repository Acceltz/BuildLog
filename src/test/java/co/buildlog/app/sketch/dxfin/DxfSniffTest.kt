package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.dwgin.DwgReader
import org.junit.Assert.*
import org.junit.Test

/**
 * Mirar el comienzo de un archivo que llega de afuera («Abrir con…», «Compartir») antes de crear un esquema: si es un DWG, un DXF
 * binario o algo que no es un DXF, se dice de una vez (sin dejar un esquema vacío).
 */
class DxfSniffTest {
    private fun sniff(s: String) = DxfReader.sniff(s.toByteArray(Charsets.ISO_8859_1))

    @Test fun dxfDeTexto_pasa() {
        assertNull(sniff("  0\nSECTION\n  2\nHEADER\n"))
        assertNull(sniff("999\nhecho con otro programa\n  0\nSECTION\n"))
        assertNull(sniff("0\r\nSECTION\r\n"))
    }

    @Test fun conMarcaUtf8_pasa() {
        assertNull(DxfReader.sniff(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "  0\nSECTION\n".toByteArray()))
    }

    @Test fun dwgQueSeLee_pasa() {
        assertNull(DxfReader.sniff("AC1032".toByteArray() + ByteArray(40) { 0 }))
        for (v in listOf("AC1012", "AC1014", "AC1015", "AC1018", "AC1024", "AC1027")) assertNull(v, sniff("$v\u0000\u0000\u0000"))
    }

    @Test fun dwgQueNoSeLee_diceQueHacer() {
        assertEquals(DwgReader.V2007, sniff("AC1021\u0000\u0000"))
        assertEquals(DwgReader.OLD, sniff("AC1009\u0000\u0000"))
        assertEquals(DwgReader.OLD, sniff("AC2.10\u0000\u0000"))
    }

    @Test fun dxfBinario_daSuAyuda() {
        assertEquals(DxfReader.BINARY_HELP, sniff("AutoCAD Binary DXF\r\n\u001a\u0000"))
    }

    @Test fun otraCosa_noEsDxf() {
        // Revisión final de la 0.25.0: el aviso nombra los tres tipos que la app abre, no solo el DXF.
        val no = co.buildlog.app.sketch.landxml.LandXmlReader.NOT_LAND
        assertTrue(no, no.contains("DWG, DXF o LandXML"))
        assertEquals(no, sniff("%PDF-1.7\n"))
        assertEquals(no, DxfReader.sniff(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals(no, sniff("SECTION\n0\n"))
    }

    @Test fun leerAlgoQueNoEsPlano_diceLoMismoQueAlRecibirlo() {
        // Teléfono virtual 0.25.0: «Buscar» con un «.dwg» de bytes al azar decía «no es un plano DXF».
        val basura = ByteArray(5000) { ((it * 37 + 11) % 251).toByte() }
        val e = runCatching { DxfReader.read(basura.inputStream()) }.exceptionOrNull()
        org.junit.Assert.assertEquals(co.buildlog.app.sketch.landxml.LandXmlReader.NOT_LAND, e?.message)
    }

    @Test fun vacio_loDice() {
        assertEquals(DxfReader.EMPTY, DxfReader.sniff(ByteArray(0)))
        assertEquals(DxfReader.EMPTY, sniff("  \n\n"))
    }

    @Test fun soloMiraLosPrimerosN() {
        val b = "  0\nSECTION\n".toByteArray() + ByteArray(5000) { 0 }
        assertNull(DxfReader.sniff(b, 12))
    }
}
