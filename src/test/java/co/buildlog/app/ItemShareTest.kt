package co.buildlog.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Qué va en el PDF al compartir una sección, también después de mover textos con fotos. */
class ItemShareTest {
    private fun it(id: Long, pos: Int, type: String, layout: String = "", parent: Long = 0) =
        ItemE(id = id, reportId = 1, position = pos, type = type, layout = layout, parentId = parent)

    @Test fun seccion_llevaLoQueSigueHastaLaProxima() {
        val all = listOf(it(1, 0, "text", "GRID"), it(2, 1, "photo"), it(3, 2, "text"), it(4, 3, "photo", parent = 3),
            it(5, 4, "text", "FOUR"), it(6, 5, "photo"))
        assertEquals(listOf(1L, 2, 3, 4), ItemShare.piece(all, all[0]).map { it.id })
        assertEquals(listOf(5L, 6), ItemShare.piece(all, all[4]).map { it.id })
    }

    /** El texto 3 se bajó a la sección 5, pero su foto 4 quedó con la posición vieja (en la sección 1). */
    @Test fun textoMovidoDeSeccion_susFotosVanConEl() {
        val all = listOf(it(1, 0, "text", "GRID"), it(2, 1, "photo"), it(4, 3, "photo", parent = 3),
            it(5, 4, "text", "FOUR"), it(3, 5, "text"), it(6, 6, "photo"))
        assertEquals(listOf(1L, 2), ItemShare.piece(all, all[0]).map { it.id })
        assertEquals(listOf(4L, 5, 3, 6), ItemShare.piece(all, all[3]).map { it.id })
    }
}
