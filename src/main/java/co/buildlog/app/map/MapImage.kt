package co.buildlog.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.TextureView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import java.io.File
import kotlin.coroutines.resume

/** La imagen del mapa para un informe: lo que se ve ahora, con los puntos y el crédito del fondo dibujado (es obligatorio). */
object MapImage {
    /**
     * Foto de lo que muestra el mapa: espera a que termine de dibujarse (máximo unos segundos) y la toma con MapLibre; si eso no
     * responde, la toma de la vista (el mapa se dibuja en un TextureView). Nula si no se pudo.
     */
    suspend fun take(view: MapView, map: MapLibreMap): Bitmap? {
        withTimeoutOrNull(4000) {
            suspendCancellableCoroutine<Unit> { cont ->
                val l = object : MapView.OnDidBecomeIdleListener {
                    override fun onDidBecomeIdle() { view.removeOnDidBecomeIdleListener(this); if (cont.isActive) cont.resume(Unit) }
                }
                view.addOnDidBecomeIdleListener(l)
                cont.invokeOnCancellation { view.post { view.removeOnDidBecomeIdleListener(l) } }
                map.triggerRepaint()
            }
        }
        val shot = withTimeoutOrNull(5000) {
            suspendCancellableCoroutine<Bitmap?> { cont -> map.snapshot { b -> if (cont.isActive) cont.resume(b) } }
        }
        return shot ?: (0 until view.childCount).map { view.getChildAt(it) }.filterIsInstance<TextureView>().firstOrNull()?.bitmap
    }

    /** Copia de [b] con el crédito del fondo abajo a la derecha, en letra negra sobre blanco (como en la pantalla). */
    fun withCredit(b: Bitmap): Bitmap {
        val out = b.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK; typeface = Typeface.DEFAULT
            textSize = maxOf(14f, out.width / 48f)
        }
        val pad = p.textSize * 0.35f
        val w = p.measureText(MapLayers.CREDIT)
        val fm = p.fontMetrics
        val h = fm.descent - fm.ascent
        val left = out.width - w - 3 * pad
        val top = out.height - h - 3 * pad
        c.drawRect(left, top, out.width - pad, out.height - pad, Paint().apply { color = android.graphics.Color.argb(215, 255, 255, 255) })
        c.drawText(MapLayers.CREDIT, left + pad, top + pad - fm.ascent, p)
        return out
    }

    /** Guarda [b] con el crédito como JPG en la caché (para pasarla al informe como cualquier foto). Nulo si no se pudo. */
    suspend fun save(c: Context, b: Bitmap): File? = withContext(Dispatchers.IO) {
        runCatching {
            val img = withCredit(b)
            val dir = File(c.cacheDir, "mapa").apply { mkdirs() }
            val f = File(dir, "mapa_${System.currentTimeMillis()}.jpg")
            f.outputStream().use { img.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            img.recycle()
            f
        }.getOrNull()
    }
}
