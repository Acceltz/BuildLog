package co.buildlog.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A full-size photo and how its sensor is mounted (to turn it upright). */
class UhdShot(val jpeg: ByteArray, val sensorOrientation: Int)

/**
 * Traído de SelloCam: una foto UHD (todo el sensor) por Camera2, en Android 12 o más, para los sensores de 50 MP o más cuyo
 * tamaño completo CameraX no alcanza. La cámara de BuildLog suelta CameraX antes y lo vuelve a abrir después.
 * (Takes one photo in the sensor's "maximum resolution" mode (Android 12+) straight through Camera2, for the
 * 50 MP and bigger sensors whose full size CameraX cannot reach. CameraX must have let go of the camera first.
 *
 * Exposure, focus and white balance first settle on a small stream in the sensor's normal mode, then a single
 * full-size JPEG is taken. Throws when the phone refuses any step; the caller then takes a normal photo.
 */
@RequiresApi(31)
object UhdCapture {

    suspend fun take(ctx: Context, cameraId: String, timeoutMs: Long = 15_000): UhdShot {
        val manager = ctx.getSystemService(CameraManager::class.java)
        val chars = manager.getCameraCharacteristics(cameraId)
        val big = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
            ?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.width.toLong() * it.height }
            ?: throw IllegalStateException("no maximum resolution JPEG")
        val small = smallSize(chars, big)
        val canFocus = (chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) > 0f
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

        val thread = HandlerThread("uhd-capture").apply { start() }
        val handler = Handler(thread.looper)
        val executor = Executor { handler.post(it) }
        val jpegReader = ImageReader.newInstance(big.width, big.height, ImageFormat.JPEG, 1)
        val smallReader = ImageReader.newInstance(small.width, small.height, ImageFormat.PRIVATE, 4)
        smallReader.setOnImageAvailableListener({ r -> runCatching { r.acquireLatestImage()?.close() } }, handler)
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        try {
            return withTimeout(timeoutMs) {
                val dev = openWithRetry(manager, cameraId, handler).also { device = it }
                val ses = createSession(dev, jpegReader, smallReader, executor).also { session = it }

                // Let exposure, focus and white balance settle on the small stream.
                val settled = CompletableDeferred<Unit>()
                val preview = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(smallReader.surface)
                    set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                    if (canFocus) set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                }.build()
                var frames = 0
                ses.setRepeatingRequest(preview, object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                        frames++
                        val ae = result.get(CaptureResult.CONTROL_AE_STATE)
                        val af = result.get(CaptureResult.CONTROL_AF_STATE)
                        val aeOk = ae == null || ae == CameraMetadata.CONTROL_AE_STATE_CONVERGED ||
                            ae == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED || ae == CameraMetadata.CONTROL_AE_STATE_LOCKED
                        val afOk = !canFocus || af == null || af == CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
                            af == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED || af == CameraMetadata.CONTROL_AF_STATE_INACTIVE
                        if ((aeOk && afOk && frames >= 6) || frames >= 45) settled.complete(Unit)
                    }
                }, handler)
                settled.await()
                runCatching { ses.stopRepeating() }

                // One photo at the sensor's full size.
                val shot = CompletableDeferred<ByteArray>()
                jpegReader.setOnImageAvailableListener({ r ->
                    runCatching {
                        r.acquireNextImage()?.use { img ->
                            val buf = img.planes[0].buffer
                            buf.rewind()
                            shot.complete(ByteArray(buf.remaining()).also { buf.get(it) })
                        }
                    }.onFailure { shot.completeExceptionally(it) }
                }, handler)
                val still = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(jpegReader.surface)
                    set(CaptureRequest.SENSOR_PIXEL_MODE, CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
                    set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                    if (canFocus) set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    set(CaptureRequest.JPEG_QUALITY, 95.toByte())
                }.build()
                ses.capture(still, object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                        shot.completeExceptionally(IllegalStateException("capture failed (${failure.reason})"))
                    }
                }, handler)
                UhdShot(shot.await(), sensorOrientation)
            }
        } finally {
            runCatching { session?.close() }
            runCatching { device?.close() }
            runCatching { jpegReader.close() }
            runCatching { smallReader.close() }
            thread.quitSafely()
        }
    }

    /** A preview-sized stream of the sensor's normal mode, same shape as the photo when possible. */
    private fun smallSize(chars: CameraCharacteristics, big: Size): Size {
        val sizes = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.PRIVATE)
            ?.filter { it.width in 320..1920 } ?: emptyList()
        val ratio = big.width.toFloat() / big.height
        return sizes.filter { kotlin.math.abs(it.width.toFloat() / it.height - ratio) < 0.05f }.minByOrNull { kotlin.math.abs(it.width - 640) }
            ?: sizes.minByOrNull { kotlin.math.abs(it.width - 640) }
            ?: Size(640, 480)
    }

    /** CameraX closes the camera a moment after letting go of it: try again while it is still busy. */
    private suspend fun openWithRetry(manager: CameraManager, id: String, handler: Handler): CameraDevice {
        var last: Throwable? = null
        repeat(12) {
            try {
                return open(manager, id, handler)
            } catch (e: Throwable) {
                last = e
                delay(250)
            }
        }
        throw last ?: IllegalStateException("camera busy")
    }

    @SuppressLint("MissingPermission")   // only called from the camera screen, which exists after the permission
    private suspend fun open(manager: CameraManager, id: String, handler: Handler): CameraDevice =
        suspendCancellableCoroutine { cont ->
            try {
                manager.openCamera(id, object : CameraDevice.StateCallback() {
                    override fun onOpened(d: CameraDevice) {
                        if (cont.isActive) cont.resume(d) else d.close()
                    }
                    override fun onDisconnected(d: CameraDevice) {
                        d.close()
                        if (cont.isActive) cont.resumeWithException(CameraAccessException(CameraAccessException.CAMERA_DISCONNECTED))
                    }
                    override fun onError(d: CameraDevice, error: Int) {
                        d.close()
                        if (cont.isActive) cont.resumeWithException(IllegalStateException("camera error $error"))
                    }
                }, handler)
            } catch (e: Throwable) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        }

    private suspend fun createSession(dev: CameraDevice, jpeg: ImageReader, small: ImageReader, executor: Executor): CameraCaptureSession =
        suspendCancellableCoroutine { cont ->
            val big = OutputConfiguration(jpeg.surface).apply { addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION) }
            val prev = OutputConfiguration(small.surface).apply { addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_DEFAULT) }
            val cfg = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(big, prev), executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) { if (cont.isActive) cont.resume(s) else s.close() }
                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        if (cont.isActive) cont.resumeWithException(IllegalStateException("session refused"))
                    }
                })
            try { dev.createCaptureSession(cfg) } catch (e: Throwable) { if (cont.isActive) cont.resumeWithException(e) }
        }

    /** Degrees to turn a back-camera picture upright for a screen rotation (Surface.ROTATION_*). */
    fun uprightDegrees(sensorOrientation: Int, surfaceRotation: Int): Int =
        (sensorOrientation - surfaceRotation * 90 + 360) % 360
}
