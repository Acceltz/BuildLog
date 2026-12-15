package co.buildlog.app.sketch

import java.util.IdentityHashMap

/**
 * Lo que se dibuja de un esquema ([Shapes.all]), calculado una vez y guardado por elemento, para el editor (etapa 3, exceso):
 * con miles de elementos, acomodar los textos ([Labels.fit]) en cada cuadro de un arrastre lo volvía lento. Mientras se arrastra:
 * - todo el dibujo corrido ([moved]): «Mover todo» y «Poner aquí» (los textos quedan igual: la regla no depende del sitio);
 * - algunos elementos cambiados ([with]): los demás quedan como estaban y los cambiados se acomodan solos; al soltar, el esquema
 *   nuevo se acomoda entero.
 */
class SketchPrims(val sk: Sketch) {
    /** Lo de cada elemento de [sk], en su orden, con los textos ya acomodados entre todos. */
    val each: List<List<Prim>>
    /** Todo, igual que [Shapes.all]. */
    val all: List<Prim>

    init {
        // Con capas, colores y tipos de línea, como el PDF y el DXF (auditoría 2026-12-14, hallazgo 1).
        val raw = sk.els.map { Shapes.styled(it, sk) }
        val fitted = Labels.fitEach(raw.flatten())
        var k = 0
        each = raw.map { l -> l.mapNotNull { fitted[k++] } }
        all = each.flatten()
    }

    /** Todo el dibujo corrido [d] metros. */
    fun moved(d: P): List<Prim> = all.map { it.moved(d) }

    /** [live]: [sk] con algunos elementos cambiados (los que no cambiaron son los mismos objetos). */
    fun with(live: Sketch): List<Prim> {
        val same = IdentityHashMap<El, List<Prim>>(sk.els.size)
        sk.els.forEachIndexed { i, e -> same[e] = each[i] }
        return live.els.flatMap { e -> same[e] ?: Labels.fit(Shapes.styled(e, live)) }
    }
}

/** El mismo dibujo corrido [d] metros. */
fun Prim.moved(d: P): Prim = when (this) {
    is PLine -> copy(pts = pts.map { it + d })
    is PText -> copy(at = at + d, alt = alt.map { it.copy(at = it.at + d) })
    is PCircle -> copy(c = c + d)
}
