package co.buildlog.app.sketch.three

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Desde dónde se mira la escena 3D: gira alrededor de un punto ([tx], [ty], [tz]: relativo a la escena y ya con la altura exagerada)
 * a [dist] metros. [bearing] y [pitch] como en el plano y el cubo de vista ([co.buildlog.app.sketch.ViewCube]): hacia dónde queda
 * «arriba» en la pantalla (0 = norte, en el sentido del reloj) y la inclinación (0 = desde arriba). [ex]: cuántas veces se
 * exagera la altura. No cambia: cada movimiento da otra cámara. Sin Android; se prueba en el PC.
 */
data class Camera3(val tx: Double, val ty: Double, val tz: Double, val dist: Double, val bearing: Double, val pitch: Double, val ex: Double,
                   val w: Int, val h: Int, val minDist: Double = 0.5, val maxDist: Double = 1e6) {
    private val t = Math.toRadians(bearing); private val f = Math.toRadians(pitch)
    // Derecha, arriba y hacia adelante de la pantalla, en la escena.
    private val rx = cos(t); private val ry = -sin(t)
    private val ux = sin(t) * cos(f); private val uy = cos(t) * cos(f); private val uz = sin(f)
    private val dx = sin(t) * sin(f); private val dy = cos(t) * sin(f); private val dz = -cos(f)
    /** Píxeles por unidad a una unidad de distancia. */
    private val focal = min(max(w, 1), max(h, 1)) / 2.0 / tan(Math.toRadians(FOV / 2))

    /** Dónde está el ojo. */
    fun eye() = doubleArrayOf(tx - dx * dist, ty - dy * dist, tz - dz * dist)

    /** La dirección (de largo 1) del rayo que pasa por el píxel ([sx], [sy]). */
    fun ray(sx: Double, sy: Double): DoubleArray {
        val a = (sx - w / 2.0) / focal; val b = (h / 2.0 - sy) / focal
        val x = dx + rx * a + ux * b; val y = dy + ry * a + uy * b; val z = dz + uz * b
        val l = sqrt(x * x + y * y + z * z)
        return doubleArrayOf(x / l, y / l, z / l)
    }

    /** El píxel del punto ([x], [y], [z]) relativo a la escena, en [out] (x, y y la profundidad); falso si queda detrás del ojo. */
    fun project(x: Double, y: Double, z: Double, out: DoubleArray): Boolean {
        val a = x - tx; val b = y - ty; val c = z * ex - tz
        val deep = a * dx + b * dy + c * dz + dist
        if (deep < dist * 0.01) return false
        out[0] = w / 2.0 + focal * (a * rx + b * ry) / deep
        out[1] = h / 2.0 - focal * (a * ux + b * uy + c * uz) / deep
        out[2] = deep
        return true
    }

    /** A cuánto está el punto (relativo a la escena) del ojo, en línea recta. */
    fun depth(x: Double, y: Double, z: Double): Double { val e = eye(); val a = x - e[0]; val b = y - e[1]; val c = z * ex - e[2]; return sqrt(a * a + b * b + c * c) }

    /** Metros por píxel a la distancia del punto que se mira. */
    val mpp get() = dist / focal

    fun orient(b: Double, p: Double) = copy(bearing = ((b % 360) + 360) % 360, pitch = p.coerceIn(0.0, MAX_PITCH))
    /** Un dedo: a los lados gira, arriba y abajo inclina. */
    fun orbit(px: Double, py: Double) = orient(bearing + px * TURN / max(w, 1), pitch - py * TURN / max(h, 1))

    /** Dos dedos: lo que estaba en ([sx], [sy]) queda corrido ([px], [py]) y [z] veces más grande. */
    fun pinch(sx: Double, sy: Double, px: Double, py: Double, z: Double): Camera3 {
        if (!z.isFinite() || z <= 0) return this
        val nd = (dist / z).coerceIn(minDist, maxDist); val k = nd / dist
        // Corrimiento del punto que se mira, en píxeles de la vista nueva.
        val qx = sx - w / 2.0; val qy = sy - h / 2.0
        val mx = (qx / k - qx - px) * nd / focal; val my = -(qy / k - qy - py) * nd / focal
        return copy(tx = tx + rx * mx + ux * my, ty = ty + ry * mx + uy * my, tz = tz + uz * my, dist = nd)
    }

    /** Mirar hacia el punto (relativo a la escena), sin cambiar lo demás. */
    fun look(x: Double, y: Double, z: Double) = copy(tx = x, ty = y, tz = z * ex)

    /** Otra exageración de la altura, mirando el mismo punto de la obra. */
    fun tall(n: Double) = copy(ex = n, tz = tz / ex * n)
    fun size(nw: Int, nh: Int) = copy(w = nw, h = nh)

    /** Toda la caja [b] a la vista con el giro y la inclinación de ahora. */
    fun fit(b: Box3): Camera3 {
        val cx = (b.x0 + b.x1) / 2.0; val cy = (b.y0 + b.y1) / 2.0; val cz = (b.z0 + b.z1) / 2.0 * ex
        val hw = max(w * 0.46, 1.0); val hh = max(h * 0.36, 1.0)
        var need = minDist
        for (i in 0 until 8) {
            val x = (if (i and 1 == 0) b.x0 else b.x1) - cx; val y = (if (i and 2 == 0) b.y0 else b.y1) - cy; val z = (if (i and 4 == 0) b.z0 else b.z1) * ex - cz
            val deep = x * dx + y * dy + z * dz
            need = max(need, focal * kotlin.math.abs(x * rx + y * ry) / hw - deep)
            need = max(need, focal * kotlin.math.abs(x * ux + y * uy + z * uz) / hh - deep)
        }
        return copy(tx = cx, ty = cy, tz = cz, dist = need.coerceIn(minDist, maxDist))
    }

    /**
     * La matriz (por columnas, como la pide OpenGL) para puntos ya restados del que se mira ([tx], [ty], [tz]); [full] pone lo más cerca
     * y lo más lejos que se dibuja.
     */
    fun matrix(full: Box3): FloatArray {
        val (near, far) = planes(full)
        val kx = 2 * focal / max(w, 1); val ky = 2 * focal / max(h, 1)
        val zz = (far + near) / (far - near); val zw = -2 * far * near / (far - near)
        return floatArrayOf(
            (kx * rx).toFloat(), (ky * ux).toFloat(), (zz * dx).toFloat(), dx.toFloat(),
            (kx * ry).toFloat(), (ky * uy).toFloat(), (zz * dy).toFloat(), dy.toFloat(),
            0f, (ky * uz).toFloat(), (zz * dz).toFloat(), dz.toFloat(),
            0f, 0f, (zz * dist + zw).toFloat(), dist.toFloat(),
        )
    }

    /** Lo que se le suma a la profundidad de líneas y puntos: se ven como un 0,2 % más cerca, y la superficie en la que se apoyan no los tapa. */
    fun pull(full: Box3): Float { val (near, far) = planes(full); return (-2 * far * near / (far - near) * 0.002).toFloat() }

    private fun planes(full: Box3): Pair<Double, Double> {
        val a = max(kotlin.math.abs(full.x0 - tx), kotlin.math.abs(full.x1 - tx)); val b = max(kotlin.math.abs(full.y0 - ty), kotlin.math.abs(full.y1 - ty))
        val c = max(kotlin.math.abs(full.z0 * ex - tz), kotlin.math.abs(full.z1 * ex - tz))
        val r = sqrt(a * a + b * b + c * c) * 1.02 + 1
        val near = max(dist * 0.01, dist - r)
        return near to max(dist + r, near * 1.1)
    }

    companion object {
        const val FOV = 40.0
        /** Casi de lado: del todo de lado (90°) una vía plana no se ve. */
        const val MAX_PITCH = 88.0
        /** Lo más lejos que uno se puede alejar de lo que ocupa [b]. */
        fun far(b: Box3) = max(max(b.x1 - b.x0, b.y1 - b.y0), b.z1 - b.z0).toDouble().coerceAtLeast(2.0) * 8
        private const val TURN = 200.0

        /** La vista con la que se abre: inclinada, con todo a la vista. */
        fun open(s: Scene3, w: Int, h: Int, ex: Double = 1.0): Camera3 {
            val b = s.full
            val big = max(max(b.x1 - b.x0, b.y1 - b.y0), b.z1 - b.z0).toDouble().coerceAtLeast(2.0)
            val c = Camera3(0.0, 0.0, 0.0, big, 30.0, 55.0, ex, w, h, minDist = 0.5, maxDist = big * 8)
            // Mirando hacia el norte, un poco al este o al oeste: como la obra se vea más grande en esta pantalla.
            return listOf(30.0, 330.0, 60.0, 300.0).map { c.orient(it, 55.0).fit(s.box) }.minByOrNull { it.dist }!!
        }
    }
}
