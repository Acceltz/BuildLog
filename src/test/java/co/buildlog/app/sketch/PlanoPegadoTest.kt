package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanBaseJson
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Qué plano de la app se pega solo a una referencia externa que se llama igual (0.24.0, revisión final): ni uno de la papelera,
 * primero el del mismo proyecto y, entre ellos, el último que llegó (antes ganaba el primero de la lista: un plano viejo u otro
 * proyecto con una «Topografia» cualquiera). Y «Quitar» queda guardado en el esquema.
 */
class PlanoPegadoTest {
    private fun sk(id: String, file: String, name: String, project: String, updated: Long, deleted: Long = 0L) =
        Sketch(id, "Esquema $id", project, updated = updated, deletedAt = deleted, base = PlanBase(file, name, How.MANUAL, 0, Fit.ID))

    @Test fun elDelMismoProyecto_yElMasNuevo_sinLaPapelera() {
        val all = listOf(
            sk("a", "f1", "Topo.dwg", "OBRA 1", updated = 100),
            sk("b", "f2", "TOPO.dxf", "OBRA 2", updated = 900),
            sk("c", "f3", "Topo.dwg", "OBRA 1", updated = 500),
            sk("d", "f4", "Topo.dwg", "OBRA 1", updated = 999, deleted = 1000),
            sk("e", "self", "Topo.dwg", "OBRA 1", updated = 2000),
        )
        assertEquals("c", sameName(all, "self", "OBRA 1")["TOPO"]?.id)
        // Sin proyecto, el último que llegó (de cualquier proyecto, sin la papelera).
        assertEquals("b", sameName(all, "self", "")["TOPO"]?.id)
        // De otro proyecto, si es el único.
        assertEquals("b", sameName(all.filter { it.id == "b" }, "self", "OBRA 1")["TOPO"]?.id)
    }

    @Test fun quitarElPlanoPegado_quedaGuardado() {
        val b = PlanBase("abc", "Plano.dwg", How.MANUAL, 0, Fit.ID, xrefs = mapOf("TOPO" to PlanBaseJson.NO_XREF, "RED" to "y2"))
        val back = PlanBaseJson.read(JSONObject(PlanBaseJson.write(b).toString()))!!
        assertEquals(mapOf("TOPO" to PlanBaseJson.NO_XREF, "RED" to "y2"), back.xrefs)
    }
}
