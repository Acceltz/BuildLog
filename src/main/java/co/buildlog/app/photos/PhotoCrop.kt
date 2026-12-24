package co.buildlog.app.photos

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Formatos de SelloCam que no son los del sensor: «pantalla completa» y «cuadrada». La cámara toma la foto entera y aquí se
 * recorta al centro, a lo mismo que se veía en la pantalla, antes de guardarla. También endereza las fotos UHD.
 */
object PhotoCrop {
    /**
     * El rectángulo (izquierda, arriba, derecha, abajo) del centro de una foto de [w] × [h] con lado largo / lado corto = [ls]
     * (1 = cuadrada); nulo si ya tiene esa forma. Vale igual para la foto acostada o de pie. Sin Android: se prueba en el PC.
     */
    fun rect(w: Int, h: Int, ls: Float): IntArray? {
        val long = max(w, h); val short = min(w, h)
        if (short <= 0 || ls < 1f) return null
        val cur = long.toFloat() / short
        if (abs(cur - ls) < 0.01f) return null
        return if (cur > ls) {
            val nl = (short * ls).roundToInt(); val off = (long - nl) / 2
            if (w >= h) intArrayOf(off, 0, off + nl, h) else intArrayOf(0, off, w, off + nl)
        } else {
            val ns = (long / ls).roundToInt(); val off = (short - ns) / 2
            if (w >= h) intArrayOf(0, off, w, off + ns) else intArrayOf(off, 0, off + ns, h)
        }
    }

    private val KEEP = listOf(ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_SOFTWARE)

    /** Recorta [f] (JPEG) al centro con la forma [ls], con su EXIF. Falso si no se pudo (p. ej. sin memoria): queda entera. */
    fun crop(f: File, ls: Float): Boolean = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        val r = rect(o.outWidth, o.outHeight, ls)
        if (r == null) true else {
            @Suppress("DEPRECATION")
            val dec = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(f.path) else BitmapRegionDecoder.newInstance(f.path, false)
            val b = dec!!.decodeRegion(Rect(r[0], r[1], r[2], r[3]), null)
            dec.recycle()
            val tmp = File(f.path + ".recorte")
            co.buildlog.app.writeImage(tmp, b, Bitmap.CompressFormat.JPEG, 95) // reemplaza la original: cortada no sirve
            b.recycle()
            val src = ExifInterface(f.path)
            val dst = ExifInterface(tmp.path)
            KEEP.forEach { k -> src.getAttribute(k)?.let { dst.setAttribute(k, it) } }
            dst.saveAttributes()
            f.delete()
            tmp.renameTo(f)
        }
    } catch (e: Throwable) { File(f.path + ".recorte").delete(); false }

    /** Deja [f] derecha girándola [deg] grados (0, 90, 180, 270) en su EXIF, sin volver a comprimirla. */
    fun setUpright(f: File, deg: Int) = runCatching {
        val e = ExifInterface(f.path)
        e.setAttribute(ExifInterface.TAG_ORIENTATION, when ((deg % 360 + 360) % 360) {
            90 -> ExifInterface.ORIENTATION_ROTATE_90; 180 -> ExifInterface.ORIENTATION_ROTATE_180
            270 -> ExifInterface.ORIENTATION_ROTATE_270; else -> ExifInterface.ORIENTATION_NORMAL
        }.toString())
        e.saveAttributes()
    }.isSuccess
}
