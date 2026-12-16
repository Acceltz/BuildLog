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
        assertEquals(co.buildlog.app.sketch.landxml.LandXmlReader.NOT_LAND, PlanIntake.check(stream("%PDF-1.4\n")))
        assertNull(PlanIntake.check(stream("AC1032\u0000\u0000")))
        assertEquals(co.buildlog.app.sketch.dwgin.DwgReader.V2007, PlanIntake.check(stream("AC1021\u0000\u0000")))
        assertEquals(DxfReader.EMPTY, PlanIntake.check(stream("")))
    }

    @Test fun sinArchivo_noSePudoAbrir() {
        assertEquals("No se pudo abrir el archivo.", PlanIntake.check(null as java.io.InputStream?))
        assertFalse(PlanIntake.isLandXml(null as java.io.InputStream?))
    }

    // ---------- LandXML (0.25.0) ----------

    private val land = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<LandXML xmlns=\"http://www.landxml.org/schema/LandXML-1.2\" version=\"1.2\">" +
        "<CgPoints><CgPoint name=\"1\">2070400 4880300</CgPoint></CgPoints></LandXML>"

    private fun zip(name: String, data: String): ByteArrayInputStream {
        val bo = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bo).use { z -> z.putNextEntry(java.util.zip.ZipEntry(name)); z.write(data.toByteArray()); z.closeEntry() }
        return ByteArrayInputStream(bo.toByteArray())
    }

    @Test fun landXml_xmlYZip_pasan() {
        assertNull(PlanIntake.check(stream(land)))
        assertNull(PlanIntake.check(zip("via.xml", land)))
        assertTrue(PlanIntake.isLandXml(stream(land)))
        assertTrue(PlanIntake.isLandXml(zip("via.xml", land)))
    }

    @Test fun xmlQueNoEsLandXml_noPasa() {
        val kml = "<?xml version=\"1.0\"?><kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document/></kml>"
        assertEquals(co.buildlog.app.sketch.landxml.LandXmlReader.NOT_LAND, PlanIntake.check(stream(kml)))
        assertFalse(PlanIntake.isLandXml(stream(kml)))
        assertEquals(co.buildlog.app.sketch.landxml.LandXmlReader.ZIP_HEAD, PlanIntake.check(zip("fotos.txt", "hola")))
        assertFalse(PlanIntake.isLandXml(zip("fotos.txt", "hola")))
        // Un DXF no es un LandXML (en «Llegaron al teléfono» solo se miran los .xml y .zip).
        assertFalse(PlanIntake.isLandXml(stream("0\nSECTION\n")))
    }

    @Test fun lista_xmlYZipSeMiranPorDentro() {
        assertTrue(PlanCards.isPlan("via.XML") && PlanCards.isPlan("via.zip") && PlanCards.isPlan("plano.dwg"))
        assertFalse(PlanCards.isPlan("foto.jpg"))
        assertTrue(PlanCards.needsLook("Via.Xml") && PlanCards.needsLook("via.zip"))
        assertFalse(PlanCards.needsLook("plano.dxf"))
        assertEquals("LandXML", PlanCards.kind("via.xml"))
        assertEquals("LandXML", PlanCards.kind("via.zip"))
        assertEquals("DWG", PlanCards.kind("plano.dwg"))
        assertEquals("2,0 MB · LandXML · Descargas",
            PlanCards.arrivedLine(PlanCards.Arrived("via.xml", 2L * 1024 * 1024, 0L, "Descargas", "d", "t")))
    }
}
