package co.buildlog.app.map

import org.junit.Assert.*
import org.junit.Test
import java.util.GregorianCalendar
import java.util.TimeZone

/** 0.23, Mapa: los chips (proyecto, Hallazgos, Hoy, Todos) y «Filtros» del ⋮ (fecha, componente). */
class MapaFiltrosTest {
    private val tz = TimeZone.getTimeZone("America/Bogota")
    // Miércoles 16 de diciembre de 2026, 10:00.
    private fun at(d: Int, h: Int = 12) = GregorianCalendar(tz).apply { set(2026, 11, d, h, 0, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
    private val now = at(16, 10)
    private fun pin(n: Int, project: String = "Obra", status: String = "", tags: String = "", t: Long = now) =
        Pin("p$n", 4.6, -74.0, t, "F$n", project, status = status, tags = tags)
    private val pins = listOf(
        pin(1, t = at(16, 8)), // hoy
        pin(2, status = "ABIERTO", t = at(14)), // el lunes: esta semana
        pin(3, "Puente", status = "CERRADO", tags = "SST,OBRA", t = at(10)), // la semana pasada
        pin(4, "Puente", tags = "SST", t = at(16, 9)),
    )
    private fun keys(f: MapFilter) = f.apply(pins, now, tz).map { it.key }

    @Test fun todos_noQuitaNada() = assertEquals(listOf("p1", "p2", "p3", "p4"), keys(MapFilter.NONE))

    @Test fun hallazgos_soloLosPuntosConEstado() = assertEquals(listOf("p2", "p3"), keys(MapFilter(findings = true)))

    @Test fun hoy_yEstaSemana() {
        assertEquals(listOf("p1", "p4"), keys(MapFilter(date = MapFilter.Date.TODAY)))
        assertEquals(listOf("p1", "p2", "p4"), keys(MapFilter(date = MapFilter.Date.WEEK))) // desde el lunes 14
    }

    @Test fun laSemanaEmpiezaElLunes_tambienUnDomingo() {
        val domingo = at(20, 10)
        assertEquals(at(14, 0), MapFilter.since(MapFilter.Date.WEEK, domingo, tz))
        assertEquals(at(16, 0), MapFilter.since(MapFilter.Date.TODAY, now, tz))
    }

    @Test fun componente() {
        assertEquals(listOf("p3", "p4"), keys(MapFilter(component = "SST")))
        assertEquals(listOf("p3"), keys(MapFilter(component = "OBRA")))
        assertEquals(emptyList<String>(), keys(MapFilter(component = "SOCIAL")))
    }

    @Test fun seSuman() {
        assertEquals(listOf("p3"), keys(MapFilter(project = "puente", findings = true)))
        assertEquals(listOf("p4"), keys(MapFilter(project = "Puente", date = MapFilter.Date.TODAY, component = "SST")))
        assertEquals(2, MapFilter(date = MapFilter.Date.WEEK, component = "SST").extras)
    }

    @Test fun losComponentesQueHay() {
        assertEquals(listOf("OBRA", "SST"), MapFilter.components(pins).map { it.first }.sorted())
        assertTrue(MapFilter.components(emptyList()).isEmpty())
    }

    @Test fun elProyectoActualVaPrimero() {
        assertEquals(listOf("Puente", "Alfa", "Zeta"), MapFilter.projectOrder(listOf("Alfa", "Puente", "Zeta"), "puente"))
        assertEquals(listOf("Alfa", "Zeta"), MapFilter.projectOrder(listOf("Alfa", "Zeta"), "Otro")) // el actual sin fotos no sale
        assertEquals(listOf("Alfa", "Zeta"), MapFilter.projectOrder(listOf("Alfa", "Zeta"), ""))
    }
}
