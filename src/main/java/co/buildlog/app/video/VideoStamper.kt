package co.buildlog.app.video

import co.buildlog.app.Stamp
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Traído de SelloCam: pega la marca a un video grabado, con Media3 Transformer. La marca es una imagen transparente del tamaño del
 * cuadro que se vuelve a dibujar cada segundo de video ([Stamp.draw], la misma de las fotos y el PDF), para que la hora avance.
 */
@OptIn(UnstableApi::class)
object VideoStamper {
    private class MarkOverlay(val style: Stamp.Style, val linesAt: (videoMs: Long) -> List<String>) : BitmapOverlay() {
        private var size: Size? = null
        private var lastSecond = Long.MIN_VALUE
        private var current: Bitmap? = null

        override fun configure(videoSize: Size) {
            super.configure(videoSize)
            size = videoSize
        }

        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            val sec = presentationTimeUs / 1_000_000L
            current?.let { if (sec == lastSecond) return it }
            val w = (size?.width ?: 1280).coerceAtLeast(2)
            val h = (size?.height ?: 720).coerceAtLeast(2)
            // Una imagen nueva cada segundo, para que el efecto suba la nueva.
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Stamp.draw(Canvas(bmp), linesAt(sec * 1000L), 0f, 0f, w.toFloat(), h.toFloat(), style)
            current = bmp
            lastSecond = sec
            return bmp
        }
    }

    /** En el hilo principal. [onProgress]: 0 a 100. Lanza la excepción de Media3 si no se pudo. */
    suspend fun stamp(c: Context, input: File, output: File, style: Stamp.Style, linesAt: (videoMs: Long) -> List<String>,
                      onProgress: (Int) -> Unit) = suspendCancellableCoroutine<Unit> { cont ->
        val overlay: TextureOverlay = MarkOverlay(style, linesAt)
        val effects = Effects(emptyList(), listOf(OverlayEffect(ImmutableList.of(overlay))))
        val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(input))).setEffects(effects).build()
        val handler = Handler(Looper.getMainLooper())
        lateinit var transformer: Transformer
        val poll = object : Runnable {
            val holder = ProgressHolder()
            override fun run() {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                handler.postDelayed(this, 400)
            }
        }
        transformer = Transformer.Builder(c).addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                handler.removeCallbacks(poll)
                onProgress(100)
                if (cont.isActive) cont.resume(Unit)
            }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                handler.removeCallbacks(poll)
                if (cont.isActive) cont.resumeWithException(exportException)
            }
        }).build()
        cont.invokeOnCancellation { handler.post { runCatching { transformer.cancel() }; handler.removeCallbacks(poll) } }
        transformer.start(item, output.absolutePath)
        handler.post(poll)
    }
}
