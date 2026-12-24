package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/** P4 de la pasada de caos de la 0.16.0: los textos vacíos que quedaron de «+ Agregar › Texto» se quitan al abrir el informe. */
class LeftoversTest {
    private val now = 1_800_000_000_000L
    private val old = now - 3_600_000L
    private fun text(id: Long, title: String = "", body: String = "", created: Long = old) =
        ItemE(id = id, reportId = 1, position = id.toInt(), type = "text", title = title, body = body, createdAt = created)

    private fun leftovers(items: List<ItemE>, editing: Set<Long> = emptySet(), drafts: Set<Long> = emptySet()) =
        Leftovers.emptyTexts(items, editing, now) { it in drafts }.map { it.id }

    @Test fun textoSinNada_sale() {
        assertEquals(listOf(18L), leftovers(listOf(text(1, title = "Información general"), text(18))))
    }

    @Test fun loQueTieneAlgo_quedan() {
        val items = listOf(
            text(2, title = "Título"),
            text(3, body = "Cuerpo"),
            text(4).copy(note = "nota"),
            text(5).copy(layout = "FOUR"),                // empieza una sección del PDF
            text(6).copy(status = Finding.OPEN),          // hallazgo
            text(7).copy(station = "K0+100"),
            text(8),                                      // tiene una foto (abajo)
            ItemE(id = 9, reportId = 1, position = 9, type = "photo", parentId = 8),
            ItemE(id = 10, reportId = 1, position = 10, type = "photo"),                 // fotos y tablas no son textos
            ItemE(id = 11, reportId = 1, position = 11, type = "table", body = ""),
            text(12, title = "   ", body = "\n").copy(note = "x"),
        )
        assertEquals(emptyList<Long>(), leftovers(items))
    }

    @Test fun soloEspacios_cuentaComoVacio() {
        assertEquals(listOf(13L), leftovers(listOf(text(13, title = "  ", body = " \n "))))
    }

    @Test fun elQueSeEstaEditando_oConBorrador_oRecien_creado_queda() {
        val items = listOf(text(20), text(21), text(22, created = now - 5_000), text(23))
        assertEquals(listOf(23L), leftovers(items, editing = setOf(20L), drafts = setOf(21L)))
    }

    /** 0.33.1: «Guardar» borraba un hallazgo sin título ni texto; ahora el editor usa esta misma regla. */
    @Test fun unHallazgoSinTexto_noEsVacio() {
        assertTrue(Leftovers.empty(text(1))); assertFalse(Leftovers.empty(text(1).copy(status = Finding.OPEN))); assertFalse(Leftovers.empty(text(1).copy(station = "K0+120")))
        assertFalse(Leftovers.empty(ItemE(id = 1, reportId = 1, position = 0, type = "photo")))
    }
}
