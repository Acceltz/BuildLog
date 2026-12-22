package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.DxfInfo
import co.buildlog.app.sketch.dxfin.DxfReadTest
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.g
import co.buildlog.app.sketch.dxfin.PlanMissing
import org.junit.Assert.*
import org.junit.Test

/** «Lo que el plano no muestra» (0.20.0): el resumen, los nombres para el residente y el pedido para la oficina. */
class PlanMissingTest {
    private fun info(skipped: Map<String, Int> = emptyMap(), paper: Int = 0, xrefs: List<String> = emptyList(), ms: Long = 0) =
        DxfInfo("R2018", "UTF-8", 6, null, null, emptyMap(), skipped, paper, 0, 0, null, false, emptyList(), xrefs, readMs = ms)

    @Test fun sinFaltantesNoHayAviso() {
        val m = PlanMissing.of(info())
        assertTrue(m.isEmpty); assertEquals(0, m.total)
    }

    @Test fun nombresParaElResidenteYNumeros() {
        val m = PlanMissing.of(info(mapOf("MULTILEADER" to 4, "WIPEOUT" to 2, "AECC_ALIGNMENT" to 3, "AECC_PROFILE" to 1, "XYZ" to 5, "OBJETO 301" to 2), paper = 7, xrefs = listOf("TOPO")))
        assertEquals(4, m.item("Notas con flecha")!!.count)
        assertEquals(2, m.item("Tapas de fondo")!!.count)
        assertEquals(7, m.item("Hojas")!!.count)
        assertEquals(4, m.item("Objetos de Civil 3D")!!.count)
        assertEquals(7, m.item("Otros objetos")!!.count)
        assertEquals(listOf("TOPO"), m.xrefs)
        assertEquals(1 + 4 + 2 + 7 + 4 + 7, m.total)
        assertEquals("Otros objetos", m.items.last().name)
    }

    @Test fun lineaDeLoLeido() {
        assertEquals("Se leyeron 12.345 cosas que se dibujan, en menos de un segundo.", PlanMissing.readLine(12345, 300))
        assertEquals("Se leyeron 3 cosas que se dibujan, en 2,5 segundos.", PlanMissing.readLine(3, 2500))
    }

    @Test fun pedidoConArchivoQueFaltaYCivil() {
        val m = PlanMissing.of(info(mapOf("AECC_ALIGNMENT" to 3), paper = 2, xrefs = listOf("C:\\Users\\jefe\\TOPO.dwg")))
        val t = PlanMissing.request(m, "/storage/emulated/0/Download/via.dwg", pdfSheets = true)
        assertTrue(t.contains("TOPO.dwg")); assertTrue(t.contains("via.dwg"))
        assertTrue(t.contains("PDF de las hojas")); assertTrue(t.contains("AeccExportCivilDrawing")); assertTrue(t.contains("PROXYGRAPHICS en 1"))
        assertFalse(t.contains("/storage")); assertFalse(t.contains("C:\\")); assertFalse(t.contains("jefe"))
        assertFalse(PlanMissing.request(m, "via.dwg", pdfSheets = false).contains("PDF de las hojas"))
    }

    @Test fun elDxfDeTextoLlenaLaLista() {
        val ents = g(0, "LINE", 8, "0", 10, 0.0, 20, 0.0, 30, 0.0, 11, 5.0, 21, 5.0, 31, 0.0) +
            g(0, "INSERT", 8, "0", 2, "TOPO", 10, 0.0, 20, 0.0, 30, 0.0) +
            g(0, "MULTILEADER", 8, "0") + g(0, "MULTILEADER", 8, "0") + g(0, "WIPEOUT", 8, "0") +
            g(0, "LINE", 8, "0", 67, 1, 10, 0.0, 20, 0.0, 30, 0.0, 11, 1.0, 21, 1.0, 31, 0.0) +
            g(0, "TEXT", 8, "0", 67, 1, 10, 0.0, 20, 0.0, 30, 0.0, 40, 2.5, 1, "hoja")
        val d = DxfReadTest.read(DxfReadTest.doc(ents, blocks = DxfReadTest.block("TOPO", "", flags = 4)))
        val m = PlanMissing.of(d.info)
        assertEquals(listOf("TOPO"), m.xrefs)
        assertEquals(2, m.item("Notas con flecha")!!.count)
        assertEquals(1, m.item("Tapas de fondo")!!.count)
        // 0.27.0: lo de la presentación ya se ve en «Hojas»: no falta.
        assertNull(m.item("Hojas"))
        assertEquals(2, d.info.paperSpace); assertEquals(1, d.sheets.size)
    }

    @Test fun elDxfSinFaltantesNoAvisa() {
        val d = DxfReadTest.read(DxfReadTest.doc(DxfReadTest.line(0.0, 0.0, 1.0, 1.0)))
        assertTrue(PlanMissing.of(d.info).isEmpty)
    }

    @Test fun elCuadroNoRepiteLoQueFalta() {
        val ents = g(0, "INSERT", 8, "0", 2, "TOPO", 10, 0.0, 20, 0.0, 30, 0.0) + g(0, "INSERT", 8, "0", 2, "NOEXISTE", 10, 0.0, 20, 0.0, 30, 0.0)
        val d = DxfReadTest.read(DxfReadTest.doc(ents, blocks = DxfReadTest.block("TOPO", "", flags = 4)))
        assertTrue("el lector sí avisa", d.info.warnings.any { it.contains("referencia externa") } && d.info.warnings.any { it.startsWith("Falta el bloque") })
        val w = PlanMissing.dialogWarnings(d.info).joinToString("\n")
        assertFalse(w.contains("referencia externa")); assertFalse(w.contains("Falta el bloque")); assertFalse(w.contains("UNIR")); assertFalse(w.contains("eTransmit"))
        // Los demás avisos (límites, partes dañadas) se quedan.
        val otros = DxfInfo("R2018", "UTF-8", 6, null, null, emptyMap(), emptyMap(), 0, 0, 0, null, false,
            listOf("Falta el bloque «A»: no viene en el archivo.", "Se saltaron 2 partes dañadas del archivo.", "Y faltan otros 30 bloques o referencias externas (no se nombran todos)."))
        assertEquals(listOf("Se saltaron 2 partes dañadas del archivo."), PlanMissing.dialogWarnings(otros))
    }

    @Test fun lineaDelCuadro() {
        assertNull(PlanMissing.dialogLine(PlanMissing.of(info())))
        assertEquals("1 cosa de este plano no se ve.", PlanMissing.dialogLine(PlanMissing.of(info(xrefs = listOf("A")))))
        assertEquals("1.200 cosas de este plano no se ven.", PlanMissing.dialogLine(PlanMissing.of(info(mapOf("WIPEOUT" to 1200)))))
    }

    @Test fun pedidoConSoloHojasSinCasillaTraeSuVineta() {
        val m = PlanMissing.of(info(paper = 3))
        val t = PlanMissing.request(m, "via.dwg", pdfSheets = false)
        assertTrue(t.contains("- Las hojas (presentaciones) no se ven."))
        assertFalse(t.contains("PDF de las hojas"))
        assertTrue(PlanMissing.request(m, "via.dwg", pdfSheets = true).contains("PDF de las hojas"))
    }

    @Test fun unBloqueQueFaltaSaleEnLaHojaYEnElPedidoNoEnElCuadro() {
        val ents = g(0, "INSERT", 8, "0", 2, "POSTE_LUZ", 10, 0.0, 20, 0.0, 30, 0.0) + g(0, "INSERT", 8, "0", 2, "POSTE_LUZ", 10, 5.0, 20, 0.0, 30, 0.0)
        val d = DxfReadTest.read(DxfReadTest.doc(ents))
        assertEquals(listOf("POSTE_LUZ"), d.info.missingBlocks)
        val m = PlanMissing.of(d.info)
        assertEquals(1, m.item(PlanMissing.PARTS)!!.count)
        assertTrue(m.item(PlanMissing.PARTS)!!.note!!.contains("«POSTE_LUZ»"))
        assertTrue(PlanMissing.request(m, "via.dxf", pdfSheets = false).contains("- Faltan partes del dibujo («POSTE_LUZ»): por favor revisen el archivo y mándenmelo de nuevo."))
        assertTrue(PlanMissing.dialogWarnings(d.info).none { it.contains("POSTE_LUZ") })
    }

    @Test fun conSoloUnBloqueQueFaltaHayAviso() {
        val d = DxfReadTest.read(DxfReadTest.doc(g(0, "INSERT", 8, "0", 2, "NOEXISTE", 10, 0.0, 20, 0.0, 30, 0.0)))
        val m = PlanMissing.of(d.info)
        assertFalse(m.isEmpty); assertTrue(m.total > 0)
        assertNotNull(PlanMissing.dialogLine(m))
    }

    @Test fun losBloquesDeMasSeCuentan() {
        val ents = (1..30).joinToString("") { g(0, "INSERT", 8, "0", 2, "B$it", 10, 0.0, 20, 0.0, 30, 0.0) }
        val d = DxfReadTest.read(DxfReadTest.doc(ents))
        assertEquals(20, d.info.missingBlocks.size); assertEquals(10, d.info.missingMore)
        val m = PlanMissing.of(d.info)
        assertEquals(30, m.total)
        assertTrue(m.item(PlanMissing.PARTS)!!.note!!.endsWith("y 10 más"))
    }

    // ---------- revisión final de la 0.20.0 ----------

    private fun ins(name: String) = g(0, "INSERT", 8, "0", 2, name, 10, 0.0, 20, 0.0, 30, 0.0)
    private fun xref(name: String, path: String? = null) =
        (if (path == null) g(0, "BLOCK", 8, "0", 2, name, 70, 4, 10, 0.0, 20, 0.0, 30, 0.0, 3, name)
        else g(0, "BLOCK", 8, "0", 2, name, 70, 4, 10, 0.0, 20, 0.0, 30, 0.0, 3, name, 1, path)) + g(0, "ENDBLK", 8, "0")

    @Test fun elPedidoNombraElArchivoDeLaReferenciaExterna() {
        val d = DxfReadTest.read(DxfReadTest.doc(ins("TOPO"), blocks = xref("TOPO", "C:\\Proyectos\\Jefe\\TOPO 2025.dwg")))
        val m = PlanMissing.of(d.info)
        assertEquals(listOf("TOPO 2025.dwg"), m.xrefs)
        val t = PlanMissing.request(m, "via.dxf", pdfSheets = false)
        assertTrue(t, t.contains("«TOPO 2025.dwg»")); assertFalse(t, t.contains("Jefe"))
        // Sin ruta en el DXF, el nombre del bloque.
        assertEquals(listOf("TOPO"), PlanMissing.of(DxfReadTest.read(DxfReadTest.doc(ins("TOPO"), blocks = xref("TOPO"))).info).xrefs)
    }

    @Test fun mayusculasYMinusculasSonElMismoBloque() {
        val d = DxfReadTest.read(DxfReadTest.doc(ins("poste") + ins("POSTE") + ins("Poste")))
        assertEquals(1, d.info.missingBlocks.size)
        assertEquals(1, PlanMissing.of(d.info).item(PlanMissing.PARTS)!!.count)
    }

    @Test fun lasReferenciasDeMasNoSeMezclanConLosBloques() {
        val names = (1..22).map { "X$it" }
        val d = DxfReadTest.read(DxfReadTest.doc(names.joinToString("") { ins(it) } + ins("FALTA"), blocks = names.joinToString("") { xref(it) }))
        assertEquals(20, d.info.xrefs.size); assertEquals(2, d.info.xrefsMore); assertEquals(0, d.info.missingMore)
        val m = PlanMissing.of(d.info)
        assertEquals(2, m.more)
        assertEquals(1, m.item(PlanMissing.PARTS)!!.count)
        assertFalse(m.item(PlanMissing.PARTS)!!.note!!.contains("más"))
        assertEquals(20 + 2 + 1, m.total)
        assertTrue(PlanMissing.request(m, "via.dxf", pdfSheets = false).contains("- Y faltan otros 2 planos pegados."))
    }

    /**
     * Revisión final de la 0.25.0: lo que el lector de LandXML deja por fuera (con sus nombres en español) sale con su nombre en la
     * hoja y en el pedido, no en «Otros datos del archivo». Del archivo de verdad: lector → dibujo → hoja.
     */
    @Test fun loQueElLandXmlNoMuestra_saleConSuNombre() {
        val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<LandXML xmlns=\"http://www.landxml.org/schema/LandXML-1.2\" version=\"1.2\">\n" +
            "<Units><Metric linearUnit=\"meter\" areaUnit=\"squareMeter\" volumeUnit=\"cubicMeter\"/></Units>\n" +
            "<Alignments><Alignment name=\"Eje 1\" staStart=\"0\"><CoordGeom><Line><Start>2070000 4880000</Start><End>2070000 4880100</End></Line>" +
            "</CoordGeom></Alignment></Alignments>\n" +
            "<Surfaces><Surface name=\"Malla\"><Definition surfType=\"grid\"/></Surface><Surface name=\"Otra\"><Definition surfType=\"grade\"/></Surface>" +
            "<Surface name=\"Solo puntos\"/></Surfaces>\n" +
            "<Survey/><GradeModel/><Monuments><Monument name=\"M-1\"/><Monument name=\"M-2\"/><Monument name=\"M-3\"/></Monuments>" +
            "<Roadways><Roadway name=\"Corredor 1\"/></Roadways>\n</LandXML>\n"
        val data = co.buildlog.app.sketch.landxml.LandXmlReader.read(java.io.ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val m = PlanMissing.of(co.buildlog.app.sketch.landxml.LandDrawing.build(data).info)
        assertNull(m.item(PlanMissing.LAND_OTHERS))
        assertEquals(1, m.item("Levantamientos topográficos")!!.count)
        assertEquals(1, m.item("Explanaciones")!!.count)
        assertEquals(3, m.item("Mojones")!!.count)
        assertEquals(1, m.item("Superficies de cuadrícula")!!.count)
        assertEquals(1, m.item("Superficies de otro tipo")!!.count)
        assertEquals(1, m.item("Superficies sin triángulos")!!.count)
        assertEquals(1, m.item(PlanMissing.CORRIDORS)!!.count)
        val pedido = PlanMissing.request(m, "via-de-prueba.xml", pdfSheets = false)
        assertFalse(pedido, pedido.contains(PlanMissing.LAND_OTHERS.lowercase()))
        assertTrue(pedido, pedido.contains("mojones (3)") && pedido.contains("superficies de cuadrícula (1)"))
    }
}
