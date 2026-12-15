package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/**
 * 0.21, barra de abajo: el proyecto actual y los informes abiertos hace poco (desde la 0.22 «Informe» muestra la lista:
 * [ListaInformesTest]).
 */
class ActualTest {
    private fun r(id: Long, g: Long = 1, created: Long = id, closed: Long = 0) = ReportE(id, g, "Informe $id", created, closedAt = closed)

    @Test fun recientes_elUltimoArribaSinRepetir() {
        assertEquals(listOf(3L, 1L, 2L), Current.push(listOf(1, 2, 3), 3))
        assertEquals(listOf(9L), Current.push(emptyList(), 9))
        assertEquals(30, Current.push((1L..40L).toList(), 99).size)
        assertEquals(99L, Current.push((1L..40L).toList(), 99).first())
    }

    @Test fun recientes_loGuardadoDañadoNoCierra() {
        assertEquals(listOf(3L, 4L), Current.parse("3,x,,4,-1,0"))
        assertEquals(emptyList<Long>(), Current.parse(null))
        assertEquals(emptyList<Long>(), Current.parse(""))
    }

    @Test fun hoja_muestraComoMuchoTreintaInformes() {
        val many = (1L..80L).map { r(it) }
        assertEquals(Current.MAX, Current.list(emptyList(), many, 1).size)
        // Los abiertos hace poco van primero y no se pierden por el tope.
        assertEquals(80L, Current.list(listOf(80), many, 1).first().id)
        assertEquals(5, Current.list(emptyList(), many, 1, limit = 5).size)
    }

    @Test fun abiertos_losCerradosNoSalen_yNuncaAbiertos_elMasNuevoDelProyectoPrimero() {
        val all = listOf(r(1), r(2), r(3, closed = 5))
        assertEquals(listOf(2L, 1L), Current.list(listOf(3, 2, 1), all, 0).map { it.id })
        assertEquals(listOf(5L, 4L), Current.list(emptyList(), listOf(r(4, g = 2, created = 9), r(5, g = 1, created = 1)), 1).map { it.id })
        assertTrue(Current.list(listOf(1), listOf(r(1, closed = 2)), 0).isEmpty())
    }

    @Test fun hoja_abiertosElUltimoArriba_yDeOtroProyecto() {
        val all = listOf(r(1, g = 1, created = 10), r(2, g = 2, created = 20), r(3, g = 1, created = 30), r(4, closed = 1))
        assertEquals(listOf(1L, 3L, 2L), Current.list(listOf(1, 4), all, 1).map { it.id })
    }

    @Test fun proyectoActual_soloSiSigue() {
        val gs = listOf(GroupE(1, "A", 0), GroupE(2, "B", 0, deletedAt = 5))
        assertEquals(1L, Current.valid(1, gs))
        assertEquals(0L, Current.valid(2, gs))
        assertEquals(0L, Current.valid(7, gs))
    }
}
