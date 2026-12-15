package co.buildlog.app.sketch

import kotlin.math.max

/**
 * Cortes de los elementos predefinidos (tarea 1.7): una sección sencilla con sus medidas, para la franja de cortes del plano.
 * Calzada: carriles y bermas con el eje; andén: ancho × espesor; zapata, viga: ancho × espesor o alto; columna y pedestal:
 * alzado ancho × alto; caja o pozo: ancho × profundidad bajo el terreno. Los iguales (mismo tipo y medidas) van en un solo corte.
 * Sin alto, espesor o profundidad no hay corte (no hay nada que mostrar). Se dibuja en milímetros del papel ([draw]).
 */
data class Cut(
    val kind: Kind,
    /** Los elementos que muestra (los iguales van juntos). */
    val names: List<String>,
    /** Ancho (m): total de la calzada o del elemento. */
    val w: Double,
    /** Alto, espesor o profundidad (m); en la calzada, 0. */
    val d: Double,
    /** Calzada: carriles, ancho de cada uno y bermas. */
    val lanes: Int = 0, val lw: Double = 0.0, val bw: Double = 0.0,
) {
    val title: String get() = "Corte: " + when {
        names.size <= 2 -> names.joinToString(", ")
        else -> names.take(2).joinToString(", ") + " y ${names.size - 2} más"
    }
}

object Cortes {
    /** Escalas de los cortes (1:5 a 1:2000): la mayor que deje caber el corte en su casilla. */
    private val SCALES = intArrayOf(5, 10, 20, 25, 50, 100, 200, 500, 1000, 2000)

    fun of(s: Sketch): List<Cut> {
        val out = LinkedHashMap<String, Cut>()
        for (e in s.els) {
            val name = e.name.ifBlank { e.kind.label }
            val c = when (e.kind) {
                Kind.ROAD -> if (e.w > 0 && e.lanes > 0) Cut(e.kind, listOf(name), 2 * Shapes.outer(e), 0.0, e.lanes, e.w, if (e.berm) e.bw else 0.0) else null
                Kind.WALK, Kind.FOOTING, Kind.COLUMN, Kind.PEDESTAL, Kind.BEAM, Kind.PIT ->
                    if (e.w > 0 && e.d > 0) Cut(e.kind, listOf(name), e.w, e.d) else null
                else -> null
            } ?: continue
            val key = "${c.kind.key}|${Geom.num(c.w, 3)}|${Geom.num(c.d, 3)}|${c.lanes}|${Geom.num(c.lw, 3)}|${Geom.num(c.bw, 3)}"
            out[key] = out[key]?.let { it.copy(names = it.names + name) } ?: c
        }
        return out.values.toList()
    }

    /** Ancho y alto del corte en metros (la calzada no tiene alto: solo cuenta su ancho). */
    private fun extent(c: Cut) = when (c.kind) {
        Kind.ROAD -> c.w to 0.0
        Kind.PIT -> c.w * 1.5 to c.d
        else -> c.w to c.d
    }

    /** La escala (1:n) más grande que deja caber [c] en [aw] × [ah] mm. */
    fun scale(c: Cut, aw: Double, ah: Double): Int {
        val (w, h) = extent(c)
        return SCALES.firstOrNull { n -> w * 1000 / n <= aw && h * 1000 / n <= ah } ?: SCALES.last()
    }

    /**
     * El corte [c] en milímetros del papel, centrado abajo en la casilla [x0]..[x1] × [y0]..[y1] (sin el título), con letras de [t] mm.
     * Devuelve las figuras y la escala usada.
     */
    fun draw(c: Cut, x0: Double, y0: Double, x1: Double, y1: Double, t: Double): Pair<List<Prim>, Int> {
        // Espacio para las cotas: abajo y arriba (calzada) o a la derecha.
        val cota = t * 3.2
        val aw = x1 - x0 - 2 * cota
        val ah = y1 - y0 - 2 * cota
        val n = scale(c, aw, ah)
        val f = 1000.0 / n
        val w = c.w * f
        val h = max(c.d * f, 0.0)
        val cx = (x0 + x1) / 2
        val out = ArrayList<Prim>()
        val lay = Layers.CORTE
        fun rect(ax: Double, ay: Double, bx: Double, by: Double) = PLine(lay, listOf(P(ax, ay), P(bx, ay), P(bx, by), P(ax, by)), closed = true)
        when (c.kind) {
            Kind.ROAD -> {
                // Rasante con el espesor dibujado, divisiones de carril, bermas y el eje; cotas de cada tramo arriba y total abajo.
                val y = (y0 + y1) / 2 - t
                val l = cx - w / 2
                val bw = c.bw * f
                val th = t * 0.8
                out += rect(l + bw, y - th, l + w - bw, y)
                if (bw > 0) { out += rect(l, y - th * 0.6, l + bw, y); out += rect(l + w - bw, y - th * 0.6, l + w, y) }
                val marks = ArrayList<Double>()
                marks += l; if (bw > 0) marks += l + bw
                for (i in 1 until c.lanes) marks += l + bw + i * c.lw * f
                marks += l + w - bw; if (bw > 0) marks += l + w
                for (x in marks.drop(1).dropLast(1)) out += PLine(lay, listOf(P(x, y - th), P(x, y + t * 0.6)))
                out += PLine(Layers.CALZADA_EJE, listOf(P(cx, y - th - t), P(cx, y + t * 2.2)))
                out += PText(lay, P(cx, y + t * 2.9), t * 0.8, "Eje")
                val widths = ArrayList<Double>()
                if (bw > 0) widths += c.bw
                repeat(c.lanes) { widths += c.lw }
                if (bw > 0) widths += c.bw
                var x = l
                for (v in widths) { out += cotaH(x, x + v * f, y + t * 1.0, Geom.num(v), t, above = true); x += v * f }
                out += cotaH(l, l + w, y - th - t * 1.6, Geom.num(c.w), t, above = false)
            }
            Kind.PIT -> {
                // Terreno a los dos lados y la caja abierta hacia arriba.
                val top = (y0 + y1) / 2 + h / 2
                val l = cx - w / 2
                out += PLine(lay, listOf(P(l - w * 0.25, top), P(l, top), P(l, top - h), P(l + w, top - h), P(l + w, top), P(l + w * 1.25, top)))
                out += PText(lay, P(l - w * 0.25, top + t * 0.4), t * 0.7, "Terreno", center = false)
                out += cotaH(l, l + w, top - h - t * 1.2, Geom.num(c.w), t, above = false)
                out += cotaV(l + w * 1.25 + t * 0.8, top - h, top, Geom.num(c.d), t)
            }
            else -> {
                val b = (y0 + y1) / 2 - h / 2
                val l = cx - w / 2
                out += rect(l, b, l + w, b + h)
                if (c.kind == Kind.COLUMN || c.kind == Kind.PEDESTAL || c.kind == Kind.FOOTING) {
                    // La base: el nivel donde se apoya (sin salirse de la casilla).
                    val ext = minOf(w * 0.3, t * 3)
                    out += PLine(lay, listOf(P(l - ext, b), P(l + w + ext, b)))
                }
                out += cotaH(l, l + w, b - t * 1.2, Geom.num(c.w), t, above = false)
                out += cotaV(l + w + t * 1.2, b, b + h, Geom.num(c.d), t)
            }
        }
        return out to n
    }

    /** Cota horizontal de [a] a [b] en [y], con el texto arriba o abajo de la línea. */
    private fun cotaH(a: Double, b: Double, y: Double, s: String, t: Double, above: Boolean): List<Prim> {
        val k = t * 0.35
        val lay = Layers.COTA
        return listOf(PLine(lay, listOf(P(a, y), P(b, y))), PLine(lay, listOf(P(a - k, y - k), P(a + k, y + k))),
            PLine(lay, listOf(P(b - k, y - k), P(b + k, y + k))),
            PText(lay, P((a + b) / 2, if (above) y + t * 0.9 else y - t * 0.9), t * 0.8, s))
    }

    /** Cota vertical de [a] a [b] en [x], con el texto a la derecha, girado. */
    private fun cotaV(x: Double, a: Double, b: Double, s: String, t: Double): List<Prim> {
        val k = t * 0.35
        val lay = Layers.COTA
        return listOf(PLine(lay, listOf(P(x, a), P(x, b))), PLine(lay, listOf(P(x - k, a - k), P(x + k, a + k))),
            PLine(lay, listOf(P(x - k, b - k), P(x + k, b + k))), PText(lay, P(x + t * 0.9, (a + b) / 2), t * 0.8, s, 90.0))
    }
}
