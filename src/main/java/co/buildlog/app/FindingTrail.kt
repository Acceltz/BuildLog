package co.buildlog.app

/**
 * Seguimiento de un hallazgo (0.22, base v14): cada cambio de estado con cuándo y quién, en [ItemE.trail]. Una línea por cambio:
 * «ESTADO|milisegundos|quién» («quién» = el nombre de Equipo Dropbox; vacío sin equipo). El estado "" es «Ya no es hallazgo».
 * No va en la huella (no cambia el PDF). Los hallazgos de antes de la v14 no tienen líneas: la ficha muestra solo su fecha.
 */
object FindingTrail {
    data class Entry(val status: String, val at: Long, val by: String)

    /** Tope de líneas: un hallazgo que cambia de estado cientos de veces no hace crecer la fila sin fin (quedan las últimas). */
    const val MAX = 50

    fun parse(s: String): List<Entry> = s.lineSequence().mapNotNull { l ->
        val p = l.split('|', limit = 3)
        if (p.size < 2) return@mapNotNull null
        val at = p[1].toLongOrNull() ?: return@mapNotNull null
        Entry(p[0].takeIf { it.isEmpty() || it in Finding.all } ?: return@mapNotNull null, at, p.getOrElse(2) { "" })
    }.toList()

    fun encode(e: List<Entry>): String = e.takeLast(MAX).joinToString("\n") { "${it.status}|${it.at}|${clean(it.by)}" }

    /** El nombre sin saltos de línea ni «|» (rompían la línea) y corto. */
    private fun clean(by: String) = by.replace('\n', ' ').replace('\r', ' ').replace('|', ' ').trim().take(80)

    /**
     * [new] con su seguimiento al día: si el estado cambió respecto de [old] (nulo = elemento nuevo), se agrega una línea con [now] y
     * [who]. Un elemento nuevo que no es hallazgo, o un cambio que no toca el estado, no agrega nada.
     */
    fun next(old: ItemE?, new: ItemE, who: String, now: Long): ItemE {
        val before = old?.status ?: ""
        if (new.status == before) return if (old != null && new.trail != old.trail) new.copy(trail = old.trail) else new
        val base = parse(old?.trail ?: new.trail)
        return new.copy(trail = encode(base + Entry(new.status, now, who)))
    }

    /** Texto de una línea para la ficha: «Abierto», «En proceso», «Cerrado» o «Ya no es hallazgo». */
    fun label(status: String) = if (status.isEmpty()) "Ya no es hallazgo" else Finding.label(status)
}
