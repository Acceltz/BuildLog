package co.buildlog.app

/**
 * Textos vacíos que quedaron en un informe: «+ Agregar › Texto» crea el texto antes de abrir el editor, y el editor lo quita
 * al salir si sigue vacío. Si la app se cerró antes de salir, queda un texto sin nada (P4 de la pasada de caos de la 0.16.0).
 */
object Leftovers {
    /** Margen para no tocar un texto que se acaba de crear y cuyo editor todavía se está abriendo. */
    private const val FRESH_MS = 60_000L

    /**
     * Los textos de [items] sin título, cuerpo, nota, sección, hallazgo, abscisa ni fotos, que no se están editando ([editing]),
     * no tienen borrador sin guardar ([hasDraft]) y no se crearon hace menos de un minuto.
     */
    fun emptyTexts(items: List<ItemE>, editing: Set<Long>, now: Long, hasDraft: (Long) -> Boolean): List<ItemE> {
        val parents = items.filter { it.parentId != 0L }.map { it.parentId }.toSet()
        return items.filter {
            it.type == "text" && it.title.isBlank() && it.body.isBlank() && it.note.isBlank() && it.layout.isEmpty() &&
                it.status.isEmpty() && it.station.isBlank() && it.id !in parents && it.id !in editing &&
                now - it.createdAt >= FRESH_MS && !hasDraft(it.id)
        }
    }
}
