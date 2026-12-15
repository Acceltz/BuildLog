package co.buildlog.app.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.os.Build
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Traído de SelloCam. Un botón de la fila de lentes (0.6 · 1x · 2x): qué cámara del teléfono abrir y con qué zoom.
 * (One button of the lens row: which camera of the phone to open and at what zoom.)
 * [factor] is the view compared with the main camera (0.6 = wider, 2 = closer).
 * [normalMp] is the biggest ordinary photo; [uhdMp] the biggest one the sensor can give in UHD mode.
 */
data class Lens(
    val cameraId: String,
    val zoom: Float,
    val factor: Float,
    val isMain: Boolean,
    val normalMp: Float,
    val uhdMp: Float,
    /** Long side over short side of the sensor area (4:3 on most phones). */
    val sensorLS: Float,
    /**
     * Photo size of the sensor's "maximum resolution" mode (Android 12+), which phones with 50 MP and bigger
     * sensors often keep apart from the sizes above. CameraX cannot use it: those photos are taken straight
     * through Camera2 ([UhdCapture]). 0 when the lens has no such mode, or it is a zoom of another lens.
     */
    val directMp: Float = 0f,
) {
    /** Biggest photo UHD gives on this lens. */
    val uhdBestMp: Float get() = maxOf(uhdMp, directMp)
    val hasUhd: Boolean get() = uhdBestMp > normalMp * 1.3f
    /** UHD needs the sensor's maximum resolution mode, so the photo is taken through Camera2. */
    val uhdDirect: Boolean get() = directMp > uhdMp * 1.1f && directMp > normalMp * 1.3f
}

/** "0.6", "1x", "2x", "2.5x". */
fun zoomLabel(f: Float): String {
    val r = (f * 10).roundToInt() / 10f
    return when {
        r < 1f -> String.format(Locale.US, "%.1f", r)
        abs(r - r.roundToInt()) < 0.05f -> "${r.roundToInt()}x"
        else -> String.format(Locale.US, "%.1fx", r)
    }
}

/** "50 MP", "12.5 MP". */
fun mpLabel(mp: Float): String =
    if (mp >= 20f) "${mp.roundToInt()} MP" else String.format(Locale.US, "%.1f MP", mp).replace(".0 MP", " MP")

/**
 * Traído de SelloCam: busca los lentes de atrás de cualquier teléfono con lo que declara cada cámara, sin atarse a una marca.
 * (Finds the back lenses of any phone from what each camera declares (focal length, sensor size, zoom range
 * and output sizes), so nothing is tied to one brand.
 *
 * - Phones whose main camera is a "logical" camera reach the ultra-wide by zooming below 1x: that gives the 0.6 button.
 * - Phones that list the other lenses as separate cameras get one button per lens, labelled by their view.
 * - Helper sensors (depth, 2 MP macro) are left out.
 */
@OptIn(ExperimentalCamera2Interop::class)
object Lenses {
    fun id(info: CameraInfo): String? = runCatching { Camera2CameraInfo.from(info).cameraId }.getOrNull()

    private fun <T> CameraInfo.ch(key: CameraCharacteristics.Key<T>): T? =
        runCatching { Camera2CameraInfo.from(this).getCameraCharacteristic(key) }.getOrNull()

    fun selectorFor(cameraId: String): CameraSelector =
        CameraSelector.Builder().addCameraFilter { all -> all.filter { id(it) == cameraId } }.build()

    /** How wide a camera sees: sensor diagonal over focal length (bigger = wider). */
    private fun view(c: CameraInfo): Float? {
        val f = c.ch(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull() ?: return null
        val s = c.ch(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        if (f <= 0f) return null
        return hypot(s.width, s.height) / f
    }

    private fun mp(sizes: Array<Size>?): Float = (sizes?.maxOfOrNull { it.width.toLong() * it.height } ?: 0L) / 1_000_000f

    private fun normalMp(c: CameraInfo): Float =
        mp(c.ch(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.JPEG))

    /**
     * Biggest photo in UHD: the slow high-resolution sizes the phone lists for apps (where 50/108/200 MP
     * sensors usually show their full size). The separate "maximum resolution" sensor mode of Android 12+
     * is left out on purpose: CameraX 1.4 cannot switch the sensor into it, so counting it would show a
     * UHD button that does nothing.
     */
    private fun uhdMp(c: CameraInfo): Float {
        val high = mp(c.ch(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getHighResolutionOutputSizes(ImageFormat.JPEG))
        return maxOf(high, normalMp(c))
    }

    /** Biggest photo of the sensor's "maximum resolution" mode (Android 12+), or 0. */
    private fun directMp(c: CameraInfo): Float {
        if (Build.VERSION.SDK_INT < 31) return 0f
        val caps = c.ch(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return 0f
        if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR !in caps) return 0f
        return mp(c.ch(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)?.getOutputSizes(ImageFormat.JPEG))
    }

    fun sensorLS(c: CameraInfo): Float {
        val a = c.ch(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return 4f / 3f
        return if (minOf(a.width(), a.height()) <= 0) 4f / 3f else maxOf(a.width(), a.height()).toFloat() / minOf(a.width(), a.height())
    }

    private fun zoomRange(c: CameraInfo): Pair<Float, Float> {
        if (Build.VERSION.SDK_INT >= 30) c.ch(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { return it.lower to it.upper }
        return 1f to (c.ch(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
    }

    /** Back lenses from widest to closest. The 1x one is the camera the phone gives apps by default. */
    fun backLenses(all: List<CameraInfo>): List<Lens> {
        val back = all.filter { it.ch(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
        val main = back.firstOrNull() ?: return emptyList()
        val mainId = id(main) ?: return emptyList()
        val (minZ, maxZ) = zoomRange(main)
        val nMp = normalMp(main)
        val uMp = uhdMp(main)
        val mLS = sensorLS(main)
        val out = mutableListOf(Lens(mainId, 1f, 1f, true, nMp, uMp, mLS, directMp(main)))
        if (minZ < 0.95f) out += Lens(mainId, minZ, minZ, false, nMp, uMp, mLS)
        val mainView = view(main)
        if (mainView != null) for (c in back.drop(1)) {
            val cid = id(c) ?: continue
            val v = view(c) ?: continue
            val n = normalMp(c)
            if (n < 3f) continue
            val f = mainView / v
            if (abs(f - 1f) < 0.2f) continue
            if (out.any { abs(it.factor - f) / f < 0.2f }) continue
            out += Lens(cid, 1f, f, false, n, uhdMp(c), sensorLS(c), directMp(c))
        }
        // No closer lens: offer 2x on the main sensor, like most phone cameras do.
        if (out.none { it.factor >= 1.8f } && maxZ >= 2f) out += Lens(mainId, 2f, 2f, false, nMp, uMp, mLS)
        return out.sortedBy { it.factor }
    }
}
