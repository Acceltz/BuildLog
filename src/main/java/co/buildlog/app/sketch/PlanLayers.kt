package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.DxfLayer
import co.buildlog.app.sketch.dxfin.PlanBase

/** Lo puro de «Capas del plano» (0.23): la lista, buscar, ocultar vacías, aislar y prender todas. Se prueba en el PC (`CapasPlanoTest`). */
object PlanLayers {
    /** Una capa del plano para la lista: su puesto en el dibujo, nombre, cuántos elementos tiene y color. */
    data class Row(val index: Int, val name: String, val count: Int, val rgb: Int, val fileVisible: Boolean)

    /** Todas las capas del dibujo, por nombre. */
    fun rows(layers: List<DxfLayer>): List<Row> =
        layers.mapIndexed { i, l -> Row(i, l.name, l.count, l.rgb, l.visible) }.sortedBy { it.name.lowercase() }

    /** «190 · 64 con algo». */
    fun counts(rows: List<Row>): Pair<Int, Int> = rows.size to rows.count { it.count > 0 }

    /** La lista que se ve: las que traen [query] en el nombre (sin mayúsculas ni espacios de más) y, con [hideEmpty], sin las de 0 elementos. */
    fun filter(rows: List<Row>, query: String, hideEmpty: Boolean): List<Row> {
        val q = query.trim().lowercase()
        return rows.filter { (q.isEmpty() || q in it.name.lowercase()) && (!hideEmpty || it.count > 0) }
    }

    /** «Aislar»: el ojo solo en [keep]; las demás apagadas. */
    fun isolate(rows: List<Row>, keep: String): Map<String, Boolean> = rows.associate { it.name to (it.name == keep) }

    /** «Prender todas»: el ojo de todas prendido (lo congelado sigue sin dibujarse). */
    fun allOn(rows: List<Row>): Map<String, Boolean> = rows.associate { it.name to true }

    /** [set] con [name] puesto o quitado. */
    fun toggle(set: Set<String>, name: String): Set<String> = if (name in set) set - name else set + name

    /** Con [b]: ¿se pueden escoger y pegar imanes en la capa? (para el editor). */
    fun snaps(b: PlanBase?, layer: String, fileDefault: Boolean): Boolean = b?.snaps(layer, fileDefault) ?: true
}
