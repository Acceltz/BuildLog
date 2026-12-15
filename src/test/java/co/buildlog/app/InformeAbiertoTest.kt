package co.buildlog.app

import co.buildlog.app.ui.OpenReports
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 0.23, «Al informe»: a qué informe abierto va (uno solo: directo; varios o ninguno: se pregunta). */
class InformeAbiertoTest {
    private fun r(id: Long, gid: Long, at: Long, closed: Boolean = false, deleted: Long = 0L) =
        ReportE(id = id, groupId = gid, title = "I$id", createdAt = at, closedAt = if (closed) 1L else 0L, deletedAt = deleted)

    @Test fun soloLosAbiertosDelProyecto_elMasNuevoPrimero() {
        val all = listOf(r(1, 7, 10), r(2, 7, 30), r(3, 7, 40, closed = true), r(4, 7, 50, deleted = 9), r(5, 8, 60), r(6, 7, 20))
        assertEquals(listOf(2L, 6L, 1L), OpenReports.of(all, 7).map { it.id })
    }

    @Test fun directoSoloConUno() {
        assertEquals(2L, OpenReports.direct(listOf(r(2, 7, 30)))?.id)
        assertNull(OpenReports.direct(listOf(r(2, 7, 30), r(1, 7, 10))))
        assertNull(OpenReports.direct(emptyList()))
    }
}
