package co.buildlog.app.sketch

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Bloques en 3D (0.19.0, pedido del usuario: «haz que los bloques también estén en 3D con secciones reales, pero que pueda elegir
 * entre meter el bloque en 2D o 3D»). Zapatas, columnas, pedestales, vigas, cajas y andenes con [El.solid] se ven con su volumen
 * (las medidas que tienen: ancho, largo y alto o espesor) cuando la vista está inclinada; desde arriba se ven igual que en 2D.
 * Las caras se pintan de la más lejana a la más cercana (sin tapar mal en lo normal de una obra: cajas separadas).
 */
object Solids {
    private val KINDS = setOf(Kind.FOOTING, Kind.COLUMN, Kind.PEDESTAL, Kind.BEAM, Kind.PIT, Kind.WALK)

    /** Puede ir en 3D. */
    fun takes(k: Kind) = k in KINDS

    /** El alto que se usa si no tiene dato ([El.d] = 0), m. */
    fun fallback(k: Kind) = when (k) {
        Kind.FOOTING -> 0.4; Kind.COLUMN -> 3.0; Kind.PEDESTAL -> 1.0; Kind.BEAM -> 0.4; Kind.PIT -> 1.0; Kind.WALK -> 0.10
        else -> 0.0
    }

    fun height(e: El) = if (e.d > 0) e.d else fallback(e.kind)

    /**
     * El nivel de la base de fábrica (m; 0 = el plano): la zapata y la caja van bajo el terreno, la viga arriba de una columna de
     * fábrica, lo demás sobre el plano.
     */
    fun base(e: El): Double = e.lv ?: when (e.kind) {
        Kind.FOOTING, Kind.PIT -> -height(e)
        Kind.BEAM -> fallback(Kind.COLUMN) - height(e)
        else -> 0.0
    }

    /** Una cara: sus puntos en planta con su altura, y el tono (1 = de frente a la luz). */
    class Face(val pts: List<P>, val z: DoubleArray, val tone: Double, val argb: Int)

    private fun color(k: Kind): Int = when (k) {
        Kind.FOOTING -> 0xFF8D6E63.toInt(); Kind.COLUMN -> 0xFF78909C.toInt(); Kind.PEDESTAL -> 0xFF90A4AE.toInt()
        Kind.BEAM -> 0xFF5C6BC0.toInt(); Kind.PIT -> 0xFF6D8B74.toInt(); else -> 0xFFBCAAA4.toInt()
    }

    /** Las caras de [e] (vacío si no va en 3D o no tiene medidas). */
    fun faces(e: El): List<Face> {
        if (!e.solid || !takes(e.kind) || e.pts.isEmpty()) return emptyList()
        val z0 = base(e); val z1 = z0 + height(e)
        val col = color(e.kind)
        return when (e.kind) {
            Kind.BEAM, Kind.WALK -> {
                val pts = Geom.clean(e.pts)
                val w = if (e.w > 0) e.w else 0.3
                if (pts.size < 2) return emptyList()
                // Un tramo a la vez: así una viga o un andén con quiebres sale bien.
                (0 until pts.size - 1).flatMap { i ->
                    val a = pts[i]; val b = pts[i + 1]
                    val l = Geom.offset(listOf(a, b), w / 2); val r = Geom.offset(listOf(a, b), -w / 2)
                    prism(listOf(l[0], l[1], r[1], r[0]), z0, z1, col)
                }
            }
            Kind.PIT -> {
                if (!(e.w > 0) || !(e.len > 0)) return emptyList()
                val t = minOf(0.15, e.w / 4, e.len / 4)
                val out = Geom.rect(e.pts[0], e.w, e.len, e.rot)
                val inn = Geom.rect(e.pts[0], e.w - 2 * t, e.len - 2 * t, e.rot)
                // Las cuatro paredes (huecas por dentro) y el fondo.
                prism(out, z0, z1, col, top = false) + prism(inn, z0 + t, z1, col, top = false, inward = true) +
                    (0 until 4).map { i -> Face(listOf(out[i], out[(i + 1) % 4], inn[(i + 1) % 4], inn[i]), DoubleArray(4) { z1 }, 1.0, col) } +
                    Face(inn, DoubleArray(4) { z0 + t }, 0.55, col)
            }
            else -> if (e.w > 0 && e.len > 0) prism(Geom.rect(e.pts[0], e.w, e.len, e.rot), z0, z1, col) else emptyList()
        }
    }

    /**
     * Un prisma de base [poly] entre [z0] y [z1]: las caras de los lados (con su tono según hacia dónde miran) y la tapa.
     * [inward]: las caras miran hacia adentro (el hueco de una caja).
     */
    private fun prism(poly: List<P>, z0: Double, z1: Double, col: Int, top: Boolean = true, inward: Boolean = false): List<Face> {
        val n = poly.size
        val ccw = Draw2.shoelace(poly) > 0
        val out = ArrayList<Face>(n + 1)
        for (i in 0 until n) {
            val p = poly[i]; val q = poly[(i + 1) % n]
            val d = q - p
            val len = d.len().takeIf { it > 0 } ?: continue
            // Normal hacia afuera (o adentro) en planta; la luz viene del sur-oeste, un poco de arriba.
            var nx = d.y / len; var ny = -d.x / len
            if (!ccw) { nx = -nx; ny = -ny }
            if (inward) { nx = -nx; ny = -ny }
            val tone = 0.62 + 0.28 * (nx * -0.6 + ny * -0.8).coerceIn(-1.0, 1.0)
            out += Face(listOf(p, q, q, p), doubleArrayOf(z0, z0, z1, z1), tone, col)
        }
        if (top) out += Face(poly, DoubleArray(n) { z1 }, 1.0, col)
        return out
    }

    private fun shade(argb: Int, t: Double, dark: Boolean): Int {
        val k = t * (if (dark) 0.85 else 1.0)
        val r = ((argb shr 16 and 0xFF) * k).toInt().coerceIn(0, 255)
        val g = ((argb shr 8 and 0xFF) * k).toInt().coerceIn(0, 255)
        val b = ((argb and 0xFF) * k).toInt().coerceIn(0, 255)
        return (0xE6 shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Dibuja los elementos en 3D de [els] con la vista [v] (solo si la altura se ve: vista inclinada). Las caras detrás de quien mira
     * se saltan. [maxFaces]: tope de caras por cuadro (lo de más no se pinta).
     */
    fun draw(cv: Canvas, els: List<El>, v: View2D, dp: Float, dark: Boolean, maxFaces: Int = 6000) {
        if (!v.tall) return
        val faces = ArrayList<Pair<Double, Face>>()
        for (e in els) {
            if (!e.solid) continue
            for (f in faces(e)) {
                var wsum = 0.0; var bad = false
                for (i in f.pts.indices) { val w = v.w3(f.pts[i], f.z[i]); if (w < View2D.MIN_W) { bad = true; break }; wsum += w }
                if (!bad) faces += wsum / f.pts.size to f
                if (faces.size >= maxFaces) break
            }
            if (faces.size >= maxFaces) break
        }
        if (faces.isEmpty()) return
        faces.sortByDescending { it.first }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = max(1f, 0.8f * dp); color = if (dark) 0xFFE0E0E0.toInt() else 0xFF37474F.toInt()
        }
        val path = Path()
        for ((_, f) in faces) {
            path.reset()
            for (i in f.pts.indices) {
                val x = v.sx3(f.pts[i], f.z[i]); val y = v.sy3(f.pts[i], f.z[i])
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            fill.color = shade(f.argb, f.tone, dark)
            cv.drawPath(path, fill)
            cv.drawPath(path, edge)
        }
    }

    /** Alto de [e] en 3D para mostrarlo («de −1,40 a 0,00 m»). */
    fun range(e: El): String {
        val z0 = base(e); val z1 = z0 + height(e)
        return "de ${Geom.num(min(z0, z1), 2)} a ${Geom.num(max(z0, z1), 2)} m" + if (abs(e.d) == 0.0) " (alto de fábrica)" else ""
    }
}
