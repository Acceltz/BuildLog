package co.buildlog.app.sketch

import android.content.Context
import android.graphics.Bitmap
import co.buildlog.app.ItemE
import kotlinx.coroutines.CancellationException

/**
 * Un plano dentro del informe (etapa 2): la revisión emitida que lleva el informe, armada en la hoja del papel del PDF del
 * informe (horizontal), con su marquilla y, si se pudo, el mapa de fondo.
 */
class ReportPlan(val sketch: Sketch, val plan: Plan, val prims: List<Prim>, val map: Pair<Bitmap, FloatArray>? = null)

object ReportPlans {
    /** La revisión de [body] («<id>#<rev>») en la hoja de [paper] (CARTA, OFICIO o A4), sin mapa; nula si ya no está en el teléfono. */
    fun load(c: Context, body: String, paper: String): ReportPlan? {
        val ref = PlanRef.parse(body) ?: return null
        val s = SketchStore.revision(c, ref.id, ref.rev) ?: return null
        // Es una revisión emitida: su marquilla nunca dice «BORRADOR» (cambiar la hoja no la vuelve borrador).
        val sh = SketchFiles.sheet(c, s).let { it.copy(plan = it.plan.copy(paper = Paper.forReport(paper).key), draft = false) }
        val draw = Shapes.all(s)
        val plan = Marquilla.plan(sh, Shapes.box(draw))
        return ReportPlan(s, plan, draw + plan.prims)
    }

    /**
     * Los planos de [items] listos para el PDF, con el mapa de fondo (lo pide al mapa: hay que llamarlo antes de armar el PDF).
     * Sin internet, o si el mapa no llega a tiempo, el plano va sin mapa. Sin planos, vacío y sin hacer nada.
     */
    suspend fun prepare(c: Context, items: List<ItemE>, paper: String): Map<String, ReportPlan> {
        val out = LinkedHashMap<String, ReportPlan>()
        for (i in items) {
            if (i.type != "sketch" || i.body in out) continue
            val p = runCatching { load(c, i.body, paper) }.getOrNull() ?: continue
            val map = try { PlanImage.map(c, p.sketch, p.plan, 2000.0) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            out[i.body] = ReportPlan(p.sketch, p.plan, p.prims, map)
        }
        return out
    }

    /** Suelta las imágenes del mapa (después de armar el PDF). */
    fun recycle(plans: Map<String, ReportPlan>) = plans.values.forEach { it.map?.first?.recycle() }
}
