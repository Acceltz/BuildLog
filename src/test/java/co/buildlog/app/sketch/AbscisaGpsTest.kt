package co.buildlog.app.sketch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.23: «Usar K12+338» (Editar texto) y «Calcular con el GPS» (Datos de la foto): qué se escribe y cuándo no sale. */
class AbscisaGpsTest {
    private val crs = Proj.NATIONAL
    private val o = Proj.forward(crs, 4.60, -74.08).let { P(it[0], it[1]) }
    private val axis = El(1, Kind.AXIS, listOf(o, o + P(1000.0, 0.0)), name = "Eje", k0 = 12000.0)
    private val axes: List<ProjectAxis.Axis> = run {
        val s = Sketch("a", "Plano", geo = true, epsg = crs.epsg, els = listOf(axis), groupId = 7L)
        ProjectAxis.axes(listOf(s.copy(issued = Issued(1, PlanIssue.key(s), 1L))), 7)
    }
    private fun at(de: Double, dn: Double) = Proj.inverse(crs, o.x + de, o.y + dn)

    @Test fun escribeLaAbscisaConElLado() {
        val p = at(338.0, 5.0) // al norte yendo hacia el este: izquierda
        assertEquals("K12+338 costado izquierdo", AbscisaGps.text(ProjectAxis.station(axes, p[0], p[1])!!))
        val q = at(338.0, -5.0)
        assertEquals("K12+338 costado derecho", AbscisaGps.text(ProjectAxis.station(axes, q[0], q[1])!!))
    }

    @Test fun sobreElEjeEscribeSoloLaAbscisa() {
        val p = at(338.0, 0.3)
        assertEquals("K12+338", AbscisaGps.text(ProjectAxis.station(axes, p[0], p[1])!!))
    }

    @Test fun elChipNoSaleSinGpsSinEjesLejosOSiElCampoYaLoDice() {
        val p = at(338.0, 5.0)
        assertNotNull(AbscisaGps.suggest(axes, p[0], p[1], ""))
        assertNotNull(AbscisaGps.suggest(axes, p[0], p[1], "K12+300"))
        assertNull(AbscisaGps.suggest(axes, null, null, ""))
        assertNull(AbscisaGps.suggest(null, p[0], p[1], ""))
        assertNull(AbscisaGps.suggest(emptyList(), p[0], p[1], ""))
        val far = at(338.0, 500.0)
        assertNull(AbscisaGps.suggest(axes, far[0], far[1], ""))
        assertNull(AbscisaGps.suggest(axes, p[0], p[1], "K12+338 costado izquierdo"))
        assertNull(AbscisaGps.suggest(axes, p[0], p[1], "  k12+338   Costado  izquierdo "))
    }

    @Test fun calcularConElGpsDaLosAvisos() {
        assertEquals("Todavía no hay ubicación: espera la señal del GPS", AbscisaGps.calc(axes, null, null).message)
        val far = at(338.0, 500.0)
        val lejos = AbscisaGps.calc(axes, far[0], far[1])
        assertEquals("Estás a más de 60 m del eje del proyecto", lejos.message)
        assertNull(lejos.text)
        val p = at(338.0, 5.0)
        val ok = AbscisaGps.calc(axes, p[0], p[1])
        assertEquals("K12+338 costado izquierdo", ok.text)
        assertNull(ok.message)
        assertTrue(AbscisaGps.calc(axes, Double.NaN, 1.0).message != null)
    }
}
