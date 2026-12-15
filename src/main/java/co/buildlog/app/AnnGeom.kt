package co.buildlog.app

import kotlin.math.hypot

/**
 * Geometría de las anotaciones (sin Android, se prueba en el PC): tocar una para escogerla, su recuadro y moverla.
 * Las coordenadas son relativas a la foto (0..1). Para medir distancias parejas se pasa todo a «anchos de foto»:
 * X = x, Y = y / aspecto (aspecto = ancho / alto de la foto).
 */
object AnnGeom {
    /** Recuadro aproximado (x1, y1, x2, y2) en coordenadas relativas. */
    fun bounds(a: Ann, aspect: Float): FloatArray {
        if (a.t == "text") {
            val lines = a.s.split("\n")
            val size = 0.04f * a.z                     // alto de letra en anchos de foto (igual que AnnDraw)
            val w = (lines.maxOfOrNull { it.length } ?: 0) * size * 0.6f
            val lh = size * 1.2f * aspect              // en unidades de alto de foto
            val x = a.p.getOrElse(0) { 0f }; val y = a.p.getOrElse(1) { 0f }
            return floatArrayOf(x, y - lh, x + w, y + lh * (lines.size - 1) + lh * 0.3f)
        }
        val xs = a.p.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = a.p.filterIndexed { i, _ -> i % 2 == 1 }
        if (xs.isEmpty()) return floatArrayOf(0f, 0f, 0f, 0f)
        return floatArrayOf(xs.min(), ys.min(), xs.max(), ys.max())
    }

    private fun segDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    /** Distancia (en anchos de foto) del punto a la anotación; 0 si está dentro de una figura cerrada o de un texto. */
    fun distance(a: Ann, x: Float, y: Float, aspect: Float): Float {
        val X = x; val Y = y / aspect
        fun px(i: Int) = a.p[i * 2]
        fun py(i: Int) = a.p[i * 2 + 1] / aspect
        val n = a.p.size / 2
        if (n == 0) return Float.MAX_VALUE
        return when (a.t) {
            "pen" -> if (n == 1) hypot(X - px(0), Y - py(0)) else (1 until n).minOf { segDist(X, Y, px(it - 1), py(it - 1), px(it), py(it)) }
            "line", "arrow" -> if (n < 2) Float.MAX_VALUE else segDist(X, Y, px(0), py(0), px(1), py(1))
            "rect" -> {
                if (n < 2) return Float.MAX_VALUE
                val x1 = minOf(px(0), px(1)); val x2 = maxOf(px(0), px(1)); val y1 = minOf(py(0), py(1)); val y2 = maxOf(py(0), py(1))
                if (X in x1..x2 && Y in y1..y2) 0f
                else minOf(segDist(X, Y, x1, y1, x2, y1), segDist(X, Y, x2, y1, x2, y2), segDist(X, Y, x2, y2, x1, y2), segDist(X, Y, x1, y2, x1, y1))
            }
            "circle" -> {
                if (n < 2) return Float.MAX_VALUE
                val cx = (px(0) + px(1)) / 2; val cy = (py(0) + py(1)) / 2
                val rx = maxOf(kotlin.math.abs(px(1) - px(0)) / 2, 1e-4f); val ry = maxOf(kotlin.math.abs(py(1) - py(0)) / 2, 1e-4f)
                val k = hypot((X - cx) / rx, (Y - cy) / ry)
                if (k <= 1f) 0f else (k - 1f) * minOf(rx, ry)
            }
            "text" -> {
                val b = bounds(a, aspect)
                val bx1 = b[0]; val bx2 = b[2]; val by1 = b[1] / aspect; val by2 = b[3] / aspect
                val dx = maxOf(bx1 - X, 0f, X - bx2); val dy = maxOf(by1 - Y, 0f, Y - by2)
                hypot(dx, dy)
            }
            else -> Float.MAX_VALUE
        }
    }

    /** Índice de la anotación tocada (la de más arriba, es decir la última dibujada), o -1 si no hay ninguna cerca. */
    fun hit(anns: List<Ann>, x: Float, y: Float, aspect: Float, tol: Float = 0.035f): Int {
        for (i in anns.indices.reversed()) if (distance(anns[i], x, y, aspect) <= tol) return i
        return -1
    }

    /** Mueve la anotación sin que se salga de la foto. */
    fun move(a: Ann, dx: Float, dy: Float): Ann {
        val xs = a.p.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = a.p.filterIndexed { i, _ -> i % 2 == 1 }
        if (xs.isEmpty()) return a
        val mx = dx.coerceIn(-xs.min(), 1f - xs.max())
        val my = dy.coerceIn(-ys.min(), 1f - ys.max())
        return a.copy(p = a.p.mapIndexed { i, v -> if (i % 2 == 0) v + mx else v + my })
    }
}
