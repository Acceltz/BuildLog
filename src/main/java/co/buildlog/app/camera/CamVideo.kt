package co.buildlog.app.camera

import co.buildlog.app.Stamp
import co.buildlog.app.video.RecInfo
import co.buildlog.app.video.RecSample
import co.buildlog.app.video.VideoSaver
import android.annotation.SuppressLint
import android.content.Context
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.File

/** Para grabar con CameraX en la calidad elegida (4K, 1080p, 720p, 480p); si el teléfono no la tiene, la más cercana. */
internal fun videoCapture(q: String): VideoCapture<Recorder> {
    val quality = when (q) { "UHD" -> Quality.UHD; "HD" -> Quality.HD; "SD" -> Quality.SD; else -> Quality.FHD }
    val sel = QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(quality))
    return VideoCapture.withOutput(Recorder.Builder().setQualitySelector(sel).build())
}

/**
 * Grabación de video de la cámara (de SelloCam): en cache/camera, con sus datos al lado y una muestra por segundo de la ubicación;
 * al terminar, [VideoSaver] le pega la marca y la guarda (aunque ya se haya cerrado la cámara).
 */
internal class VideoRec(private val ctx: Context) {
    var recording by mutableStateOf<Recording?>(null); private set
    /** Lo grabado hasta ahora, en milisegundos. */
    var ms by mutableLongStateOf(0L); private set
    private val samples = mutableListOf<RecSample>()

    fun sample(s: RecSample) = synchronized(samples) { samples += s }

    /**
     * Empieza a grabar con los datos de [info]. [marks] arma, con las muestras, las líneas de la marca en cada momento (nulo = sin
     * marca). Falso si no se pudo.
     */
    @SuppressLint("MissingPermission") // el sonido solo con el permiso del micrófono (se revisa aquí)
    fun start(vc: VideoCapture<Recorder>, info: RecInfo, wantAudio: Boolean, rotation: Int, marks: ((List<RecSample>) -> (Long) -> List<String>)?,
              style: Stamp.Style?, say: (String) -> Unit): Boolean {
        val audio = wantAudio && ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (wantAudio && !audio) say("Sin permiso del micrófono: el video se graba sin sonido")
        val f = VideoSaver.file(co.buildlog.app.Img.cameraDir(ctx).apply { mkdirs() }, info.start)
        VideoSaver.writeInfo(f, info)
        synchronized(samples) { samples.clear(); samples += RecSample(info.start, info.lat, info.lon, info.alt, info.heading, info.address, info.acc) }
        vc.targetRotation = rotation
        val app = ctx.applicationContext
        return try {
            val p = vc.output.prepareRecording(ctx, FileOutputOptions.Builder(f).build())
            if (audio) p.withAudioEnabled()
            recording = p.start(ContextCompat.getMainExecutor(ctx)) { e ->
                if (e is VideoRecordEvent.Status) ms = e.recordingStats.recordedDurationNanos / 1_000_000
                if (e is VideoRecordEvent.Finalize) {
                    recording = null; ms = 0
                    // Si la detuvo el sistema (se salió de la app, poco espacio) el archivo sirve igual; estos errores no.
                    val bad = e.hasError() && e.error in BAD
                    if (bad || !f.exists() || f.length() == 0L) { f.delete(); File(f.path + ".json").delete(); say("La grabación falló; no quedó video") }
                    else {
                        val list = synchronized(samples) { samples.toList() }
                        VideoSaver.finish(app, f, info, list, marks?.invoke(list), style, say)
                    }
                }
            }
            true
        } catch (e: Exception) {
            f.delete(); File(f.path + ".json").delete()
            say("No se pudo grabar: ${e.message ?: e.javaClass.simpleName}")
            false
        }
    }

    fun stop() { runCatching { recording?.stop() } }

    /** Mientras se graba, una muestra por segundo ([sample]: dónde, hacia dónde y la dirección de ahora). */
    @Composable
    fun Sampling(sample: () -> RecSample) {
        val now by rememberUpdatedState(sample)
        LaunchedEffect(recording != null) { while (recording != null) { kotlinx.coroutines.delay(1000); sample(now()) } }
    }

    private companion object {
        val BAD = setOf(VideoRecordEvent.Finalize.ERROR_UNKNOWN, VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED,
            VideoRecordEvent.Finalize.ERROR_RECORDER_ERROR, VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA,
            VideoRecordEvent.Finalize.ERROR_INVALID_OUTPUT_OPTIONS)
    }
}
