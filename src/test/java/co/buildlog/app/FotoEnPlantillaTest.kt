package co.buildlog.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Dónde entra una foto que se agrega después a un informe hecho con plantilla (etapa 3, de la prueba unida de la etapa 2): antes
 * quedaba al final, después de «Pendientes y observaciones». Ahora va al final de la sección de fotos («Registro fotográfico»),
 * antes de lo que la cierra; «Agregar aquí» sigue mandando.
 */
class FotoEnPlantillaTest {
    /** Los elementos de un informe con la plantilla [key], como los crea la app (posiciones 0, 1, 2…). */
    private fun informe(key: String): List<ItemE> = ReportTemplates.builtIn.first { it.key == key }.parts.mapIndexed { k, p ->
        ItemE(id = k + 1L, reportId = 1, position = k, type = if (p.table != null) "table" else "text", title = p.title, layout = p.layout)
    }

    private fun foto(id: Long, pos: Int) = ItemE(id = id, reportId = 1, position = pos, type = "photo", photo = "f$id.jpg")

    @Test fun obra_antesDePendientes() {
        val its = informe("OBRA")
        val pendientes = its.single { it.title == "Pendientes y observaciones" }
        assertEquals(pendientes.position, ReportTemplates.photoSlot(its))
        // La segunda foto va después de la primera (que ya corrió «Pendientes» un lugar).
        val con1 = its.map { if (it.position >= pendientes.position) it.copy(position = it.position + 1) else it } + foto(100, pendientes.position)
        assertEquals(pendientes.position + 1, ReportTemplates.photoSlot(con1))
    }

    @Test fun sst_antesDeLosHallazgos() {
        // En SST lo que cierra es una tabla («Hallazgos y acciones correctivas»).
        val its = informe("SST")
        assertEquals(its.single { it.title == "Hallazgos y acciones correctivas" }.position, ReportTemplates.photoSlot(its))
    }

    @Test fun sinSeccionDeFotos_alFinal() {
        assertNull(ReportTemplates.photoSlot(emptyList()))
        assertNull(ReportTemplates.photoSlot(listOf(ItemE(id = 1, reportId = 1, position = 0, type = "text", title = "Notas"), foto(2, 1))))
        // Si después de la sección solo hay fotos, también al final (como antes).
        val sec = ItemE(id = 1, reportId = 1, position = 0, type = "text", title = "Registro fotográfico", layout = "FOUR")
        assertNull(ReportTemplates.photoSlot(listOf(sec, foto(2, 1), foto(3, 2))))
    }

    @Test fun variasSecciones_laUltima() {
        // Con dos secciones de fotos, la nueva va al final de la última; el orden de la lista no importa (cuenta la posición).
        val its = listOf(
            ItemE(id = 1, reportId = 1, position = 0, type = "text", title = "Antes", layout = "TWO"), foto(2, 1),
            ItemE(id = 3, reportId = 1, position = 2, type = "text", title = "Después", layout = "FOUR"), foto(4, 3),
            ItemE(id = 5, reportId = 1, position = 7, type = "sketch", title = "Plano"),
            ItemE(id = 6, reportId = 1, position = 9, type = "text", title = "Cierre"),
        ).reversed()
        assertEquals(7, ReportTemplates.photoSlot(its))
    }
}
