package co.buildlog.app.sketch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.23: el eje del proyecto (planos emitidos) y la abscisa calculada con el GPS. */
class EjeProyectoTest {
    private val crs = Proj.NATIONAL
    // Un punto en Bogotá y un eje recto de 1 km hacia el este que empieza en K12+000.
    private val o = Proj.forward(crs, 4.60, -74.08).let { P(it[0], it[1]) }
    private val axis = El(1, Kind.AXIS, listOf(o, o + P(1000.0, 0.0)), name = "Eje Calle 5", k0 = 12000.0)

    private fun plan(id: String, gid: Long?, els: List<El> = listOf(axis), geo: Boolean = true, issuedAt: Long = 1L, draft: Boolean = false): Sketch {
        val s = Sketch(id, "Plano $id", geo = geo, epsg = crs.epsg, els = els, groupId = gid)
        val iss = Issued(1, if (draft) "otra" else PlanIssue.key(s), issuedAt)
        return s.copy(issued = iss)
    }

    private fun latLon(e: Double, n: Double) = Proj.inverse(crs, e, n)

    @Test fun soloLosPlanosEmitidosDelProyectoSobreElMapa() {
        val list = listOf(
            plan("a", 7), // sirve
            plan("b", 8), // otro proyecto
            plan("c", 7, geo = false), // metros locales
            plan("d", 7).copy(issued = null), // nunca emitido
            plan("e", 7).copy(deletedAt = 5L), // en la papelera
            plan("f", 7, draft = true), // con cambios sin emitir y sin la copia congelada
        )
        assertEquals(listOf("a"), ProjectAxis.axes(list, 7).map { it.planId })
        // Con la copia congelada de la revisión emitida, el borrador sí cuenta (con lo emitido, no con lo que se dibuja).
        val frozen = plan("f", 7, els = listOf(axis.copy(name = "Emitido")))
        val got = ProjectAxis.axes(list, 7, issuedOf = { if (it.id == "f") frozen else null })
        assertEquals(setOf("a", "f"), got.map { it.planId }.toSet())
        assertEquals("Emitido", got.first { it.planId == "f" }.name)
    }

    @Test fun elMasRecienteVaPrimeroYLosEjesSinLargoNoCuentan() {
        val corto = El(2, Kind.AXIS, listOf(o, o), k0 = 0.0)
        val list = listOf(plan("viejo", 7, issuedAt = 10L), plan("nuevo", 7, els = listOf(axis, corto), issuedAt = 20L))
        assertEquals(listOf("nuevo", "viejo"), ProjectAxis.axes(list, 7).map { it.planId })
    }

    @Test fun abscisaConElGps() {
        val axes = ProjectAxis.axes(listOf(plan("a", 7)), 7)
        val izq = latLon(o.x + 338.4, o.y + 5.0) // 5 m al norte: a la izquierda yendo hacia el este
        val st = ProjectAxis.station(axes, izq[0], izq[1])
        assertNotNull(st)
        assertEquals("K12+338", st!!.label)
        assertEquals(12338.4, st.k, 0.05)
        assertEquals(5.0, st.off, 0.05)
        assertEquals("costado izquierdo", st.side)
        val der = latLon(o.x + 500.0, o.y - 20.0)
        assertEquals("costado derecho", ProjectAxis.station(axes, der[0], der[1])!!.side)
        val encima = latLon(o.x + 10.0, o.y + 0.3)
        assertEquals("", ProjectAxis.station(axes, encima[0], encima[1])!!.side)
        // Lejos del eje, antes de su comienzo o sin ejes: no hay abscisa.
        val lejos = latLon(o.x + 300.0, o.y + 200.0)
        assertNull(ProjectAxis.station(axes, lejos[0], lejos[1]))
        val antes = latLon(o.x - 50.0, o.y)
        assertNull(ProjectAxis.station(axes, antes[0], antes[1]))
        assertNull(ProjectAxis.station(emptyList(), izq[0], izq[1]))
        assertNull(ProjectAxis.station(axes, Double.NaN, izq[1]))
    }

    @Test fun puntoEnUnaAbscisaYVueltaAlGps() {
        val a = ProjectAxis.axes(listOf(plan("a", 7)), 7).single()
        assertEquals(13000.0, a.kEnd, 1e-6)
        val p = ProjectAxis.pointAt(a, 12340.0)!!
        assertEquals(o.x + 340.0, p.x, 1e-6)
        assertNull(ProjectAxis.pointAt(a, 11999.0))
        assertNull(ProjectAxis.pointAt(a, 13001.0))
        val ll = ProjectAxis.latLonAt(a, 12340.0)!!
        assertEquals("K12+340", ProjectAxis.station(listOf(a), ll[0], ll[1])!!.label)
        assertEquals(a, ProjectAxis.find(listOf(a), 12500.0))
        assertNull(ProjectAxis.find(listOf(a), 14000.0))
    }

    @Test fun rotulosDelEje() {
        val a = ProjectAxis.axes(listOf(plan("a", 7, els = listOf(axis.copy(k0 = 12010.0)))), 7).single()
        // Comienzo K12+010, las redondas cada 100 m y el final K13+010 (sin K13+000, que queda a 10 m del final).
        assertEquals(listOf(12010.0, 12100.0, 12200.0, 12300.0, 12400.0, 12500.0, 12600.0, 12700.0, 12800.0, 12900.0, 13010.0),
            ProjectAxis.ticks(a))
        val many = ProjectAxis.ticks(a, every = 1.0, max = 50)
        assertTrue(many.size <= 51)
        assertEquals(13010.0, many.last(), 1e-9)
    }
}
