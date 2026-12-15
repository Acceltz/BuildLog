package co.buildlog.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * 0.22 (pedido del usuario, 14 dic): «Informe» de la barra muestra la lista de informes en vez de abrir uno solo ([ReportList]);
 * y la hoja «Nuevo informe» del diseño ([NewReport]): la última plantilla usada escogida, su línea, el chip de la fecha y
 * «Copiar los datos comunes del informe de ayer».
 */
class ListaInformesTest {
    private val tz = TimeZone.getTimeZone("America/Bogota")
    private fun at(y: Int, m: Int, d: Int, h: Int = 9) = Calendar.getInstance(tz).apply { clear(); set(y, m - 1, d, h, 0) }.timeInMillis
    private fun r(id: Long, g: Long = 1, created: Long = id, closed: Long = 0) = ReportE(id, g, "Informe $id", created, closedAt = closed)
    private fun row(r: ReportE, photos: Int = 0) = ReportRow(r, photos)

    @Test fun delProyecto_abiertosPrimeroYElMasNuevoArriba_luegoCerrados() {
        val rows = listOf(row(r(1, created = 10)), row(r(2, created = 30, closed = 40)), row(r(3, created = 20)), row(r(4, created = 50, closed = 60)))
        val (open, closed) = ReportList.ofProject(rows)
        assertEquals(listOf(3L, 1L), open.map { it.r.id })
        assertEquals(listOf(4L, 2L), closed.map { it.r.id })
    }

    @Test fun deOtrosProyectos_soloAbiertos_losRecientesPrimero_sinLosDelActual() {
        val all = listOf(r(1, g = 1, created = 10), r(2, g = 2, created = 20), r(3, g = 3, created = 30), r(4, g = 2, created = 40, closed = 50))
        assertEquals(listOf(2L, 3L), ReportList.others(listOf(2, 1), all, 1).map { it.id })
        assertEquals(listOf(3L, 2L), ReportList.others(emptyList(), all, 1).map { it.id })
        assertEquals(5, ReportList.others(emptyList(), (1L..80L).map { r(it, g = 2) }, 1, limit = 5).size)
    }

    @Test fun plantillaEscogida_laUltimaUsada_luegoLaDelProyecto_luegoLaDelRol() {
        val keys = setOf("OBRA", "SST", "u1")
        assertEquals("SST", NewReport.initial("SST", "OBRA", "OBRA", keys))
        assertEquals("u1", NewReport.initial("u1", "OBRA", "", keys))
        // La última ya no existe (plantilla propia borrada o rol sin ese componente): la del proyecto.
        assertEquals("OBRA", NewReport.initial("u9", "OBRA", "SST", keys))
        assertEquals("SST", NewReport.initial("", "", "SST", keys))
        assertEquals("", NewReport.initial("", "", "", keys))
        // «En blanco» usada la última vez se respeta.
        assertEquals("", NewReport.initial(NewReport.BLANK, "OBRA", "SST", keys))
    }

    @Test fun lineaDeLaPlantilla() {
        val obra = ReportTemplates.builtIn.first { it.key == "OBRA" }
        val line = NewReport.summary(obra)
        assertEquals("Obra", line.substringBefore(" · "))
        val sst = ReportTemplates.builtIn.first { it.key == "SST" }
        assertEquals("SST · 4 secciones · 2 listas de chequeo · 1 tabla", NewReport.summary(sst))
        assertEquals("Sin secciones", NewReport.summary(null))
        val own = ReportTemplates.Template("u1", "Mi informe", "", "", listOf(Components.Part("Uno"), Components.Part("Dos"),
            Components.Part("T", table = TableData(listOf("A", "B"), listOf(listOf("", ""))))), user = true)
        assertEquals("Propia · 2 secciones · 1 tabla", NewReport.summary(own))
        assertEquals("Propia · 1 sección", NewReport.summary(own.copy(parts = listOf(Components.Part("Uno")))))
    }

    @Test fun chipDeLaFecha() {
        val now = at(2026, 12, 14, 10)
        assertEquals("Hoy · 14 dic 2026", NewReport.dayChip(at(2026, 12, 14, 7), now, tz))
        assertEquals("Ayer · 13 dic 2026", NewReport.dayChip(at(2026, 12, 13), now, tz))
        assertEquals("2 ene 2027", NewReport.dayChip(at(2027, 1, 2), now, tz))
        assertEquals("1 ene 2026", NewReport.dayChip(at(2026, 1, 1), now, tz))
    }

    @Test fun copiarDatosComunes_deCualInforme() {
        val now = at(2026, 12, 14, 10)
        assertEquals("Copiar los datos comunes del informe de hoy", NewReport.copyTitle(at(2026, 12, 14, 7), now, tz))
        assertEquals("Copiar los datos comunes del informe de ayer", NewReport.copyTitle(at(2026, 12, 13), now, tz))
        assertEquals("Copiar los datos comunes del informe del 9 dic", NewReport.copyTitle(at(2026, 12, 9), now, tz))
        assertEquals("(Información general, Personal)", NewReport.copyParts(listOf("Información general", "Personal")))
        assertEquals("(A, B, C y 2 más)", NewReport.copyParts(listOf("A", "B", "C", "D", "E")))
        assertEquals("(sin título)", NewReport.copyParts(listOf(" ")))
    }

    @Test fun fechaEscogida_conservaLaHoraDeAhora() {
        val now = at(2026, 12, 14, 10)
        val picked = NewReport.onDay(now, 2026, 12, 9, tz)
        assertEquals(at(2026, 12, 9, 10), picked)
    }
}
