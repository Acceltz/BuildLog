package co.buildlog.app

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint

/** Filtros de color de una foto. No cambian el archivo: se aplican al mostrarla, compartirla y en el PDF. */
object PhotoFilter {
    /** Clave guardada en [ItemE.filter] y nombre que ve el usuario. */
    val all = listOf("" to "Original", "LIGHT" to "Más luz", "CONTRAST" to "Contraste", "VIVID" to "Vivo",
        "WARM" to "Cálido", "COOL" to "Frío", "BW" to "Blanco y negro", "DOC" to "Documento")

    fun name(k: String) = all.firstOrNull { it.first == k }?.second ?: "Original"

    /** Contraste [c] alrededor del gris medio y brillo [b] (−255..255). */
    private fun cb(c: Float, b: Float) = ColorMatrix(floatArrayOf(
        c, 0f, 0f, 0f, 128f * (1 - c) + b,
        0f, c, 0f, 0f, 128f * (1 - c) + b,
        0f, 0f, c, 0f, 128f * (1 - c) + b,
        0f, 0f, 0f, 1f, 0f))

    private fun sat(v: Float) = ColorMatrix().apply { setSaturation(v) }
    private fun gains(r: Float, g: Float, b: Float, add: Float) = ColorMatrix(floatArrayOf(
        r, 0f, 0f, 0f, add, 0f, g, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
    private fun ColorMatrix.then(o: ColorMatrix) = apply { postConcat(o) }

    /** Matriz del filtro; nula si es el original o una clave desconocida. */
    fun matrix(k: String): ColorMatrix? = when (k) {
        "LIGHT" -> cb(1.08f, 28f)
        "CONTRAST" -> cb(1.35f, 0f)
        "VIVID" -> sat(1.6f).then(cb(1.08f, 0f))
        "WARM" -> gains(1.10f, 1.02f, 0.86f, 6f)
        "COOL" -> gains(0.90f, 1.0f, 1.12f, 4f)
        "BW" -> sat(0f).then(cb(1.12f, 0f))
        "DOC" -> sat(0f).then(cb(1.9f, 38f)) // papel casi blanco y letra negra: remisiones, facturas, planos
        else -> null
    }

    /** Pincel para dibujar la foto con el filtro. */
    fun paint(k: String) = Paint(Paint.FILTER_BITMAP_FLAG).apply { matrix(k)?.let { colorFilter = ColorMatrixColorFilter(it) } }
}
