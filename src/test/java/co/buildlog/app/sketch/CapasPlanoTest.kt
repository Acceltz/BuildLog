package co.buildlog.app.sketch

import co.buildlog.app.sketch.PlanLayers.Row
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanBaseJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.23: candado y congelar de las capas del plano de fondo, y la lista (buscar, ocultar vacías, aislar). */
class CapasPlanoTest {
    private val base = PlanBase("abc123", "Planta.dxf", How.GUESS, 9377, Fit(P(0.0, 0.0), P(4_880_000.0, 2_067_000.0), 1.0, 0.0),
        listOf(0.0, 0.0, 100.0, 100.0))

    @Test fun candadoYCongeladoVanYVuelvenPorElJson() {
        val b = base.copy(lock = setOf("ANDEN", "CUNETA"), freeze = setOf("TEXTOS"))
        val back = PlanBaseJson.read(PlanBaseJson.write(b))!!
        assertEquals(b.lock, back.lock)
        assertEquals(b.freeze, back.freeze)
    }

    @Test fun unPlanSinEllosEscribeElMismoJsonDeAntes() {
        val o = PlanBaseJson.write(base)
        assertFalse(o.has("lock")); assertFalse(o.has("freeze"))
        val back = PlanBaseJson.read(o)!!
        assertTrue(back.lock.isEmpty() && back.freeze.isEmpty())
        assertEquals(o.toString(), PlanBaseJson.write(back).toString())
    }

    @Test fun lasListasSeLeenConLimiteYSinBasura() {
        val o = PlanBaseJson.write(base)
        o.put("lock", org.json.JSONArray((0 until 6000).map { "c$it" } + "" ))
        o.put("freeze", org.json.JSONArray(listOf("A".repeat(400))))
        val b = PlanBaseJson.read(o)!!
        assertEquals(5000, b.lock.size)
        assertEquals(255, b.freeze.single().length)
    }

    @Test fun congeladaNoSeVeYConCandadoSeVeperoNoPegaImanes() {
        val b = base.copy(lock = setOf("L"), freeze = setOf("F"))
        assertFalse(b.visible("F", true)); assertFalse(b.snaps("F", true))
        assertTrue(b.visible("L", true)); assertFalse(b.snaps("L", true))
        assertTrue(b.visible("X", true)); assertTrue(b.snaps("X", true))
        assertFalse(b.snaps("X", false)) // apagada: no se ve, no pega
        assertFalse(base.copy(freeze = setOf("F"), vis = mapOf("F" to true)).visible("F", true))
    }

    @Test fun laHuellaNoCambiaConCandadoOCongelado() {
        val s = Sketch("a", "Plano", base = base)
        val k = PlanIssue.key(s)
        assertEquals(k, PlanIssue.key(s.copy(base = base.copy(lock = setOf("A")))))
        assertEquals(k, PlanIssue.key(s.copy(base = base.copy(freeze = setOf("A"), lock = setOf("B"), vis = mapOf("C" to false)))))
    }

    private val rows = listOf(Row(0, "EJE VIA", 412, 1, true), Row(1, "Anden", 88, 2, true), Row(2, "Defpoints", 0, 3, false), Row(3, "ALCANTARILLAS", 81, 4, true))

    @Test fun buscarYOcultarVacias() {
        assertEquals(4, PlanLayers.filter(rows, "", false).size)
        assertEquals(listOf("Anden"), PlanLayers.filter(rows, "  AND ", false).map { it.name })
        assertEquals(listOf("EJE VIA", "Anden", "ALCANTARILLAS"), PlanLayers.filter(rows, "", true).map { it.name })
        assertTrue(PlanLayers.filter(rows, "defp", true).isEmpty())
        assertEquals(4 to 3, PlanLayers.counts(rows))
    }

    @Test fun aislarYPrenderTodas() {
        val iso = PlanLayers.isolate(rows, "Anden")
        assertEquals(listOf("Anden"), iso.filterValues { it }.keys.toList())
        assertEquals(4, iso.size)
        assertTrue(PlanLayers.allOn(rows).values.all { it })
        assertEquals(setOf("A"), PlanLayers.toggle(emptySet(), "A"))
        assertEquals(emptySet<String>(), PlanLayers.toggle(setOf("A"), "A"))
    }
}
