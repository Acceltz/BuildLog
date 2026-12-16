package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P

/**
 * Lo que se toca en un plano de LandXML (0.25.0): un pozo, un tubo o un punto, con sus datos. PENDIENTE (tarea 3 del plan de la
 * 0.25.0): por ahora solo la firma.
 */
object LandPick {
    /** Lo tocado: [title] («Pozo PZ-3»), [rows] pares (dato, valor ya con sus unidades) y [at] dónde está (coordenadas del archivo). */
    class Hit(val title: String, val rows: List<Pair<String, String>>, val at: P)

    /**
     * Lo de [data] a menos de [tol] (m, en coordenadas del archivo) de [p], solo en las capas que se ven ([visible], por el nombre
     * de [LandLayers]): primero pozos y estructuras, luego tubos, luego puntos. Nulo si no hay nada.
     */
    fun at(data: LandData, p: P, tol: Double, visible: (String) -> Boolean = { true }): Hit? = null
}
