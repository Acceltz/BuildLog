package co.buildlog.app.photos

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Datos EXIF de las fotos de DCIM/BuildLog: fecha de toma, GPS, altitud, rumbo (norte verdadero) y descripción, para que
 * otros programas (la galería, Google Fotos o un programa de fotos del PC) sepan dónde, cuándo y hacia dónde se tomó.
 */
object ExifData {
    /** Número como fracción EXIF con [den] de denominador (sin signo: el signo va en la referencia). 2640.4 con 100 → «264040/100». */
    fun rational(v: Double, den: Int): String = "${Math.round(Math.abs(v) * den)}/$den"

    /** Grados en grados, minutos y segundos EXIF (sin signo). 4.6097 → «4/1,36/1,349200/10000». */
    fun dms(v: Double): String {
        val a = Math.abs(v)
        var d = a.toLong()
        val minutes = (a - d) * 60
        var m = minutes.toLong()
        var s = Math.round((minutes - m) * 60 * 10000)
        if (s >= 600_000) { s -= 600_000; m++ }
        if (m >= 60) { m -= 60; d++ }
        return "$d/1,$m/1,$s/10000"
    }

    /** El EXIF solo lleva letras ASCII: se quitan las tildes («contención» → «contencion») y lo demás que no sea ASCII. */
    fun ascii(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").replace(NON_ASCII, "").trim()
    private val MARKS = Regex("\\p{M}+")
    private val NON_ASCII = Regex("[^\\x20-\\x7E]")

    /** Etiquetas de una foto (solo las que se conocen). Sin Android: se prueba en el PC. */
    fun tags(takenAt: Long, lat: Double?, lon: Double?, alt: Double?, heading: Double?, title: String,
             tz: TimeZone = TimeZone.getDefault()): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        m[ExifInterface.TAG_DATETIME_ORIGINAL] = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply { timeZone = tz }.format(Date(takenAt))
        m[ExifInterface.TAG_SUBSEC_TIME_ORIGINAL] = "%03d".format(takenAt % 1000)
        val off = tz.getOffset(takenAt) / 60_000
        m[ExifInterface.TAG_OFFSET_TIME_ORIGINAL] = (if (off < 0) "-" else "+") + "%02d:%02d".format(Math.abs(off) / 60, Math.abs(off) % 60)
        if (lat != null && lon != null) {
            m[ExifInterface.TAG_GPS_LATITUDE] = dms(lat); m[ExifInterface.TAG_GPS_LATITUDE_REF] = if (lat < 0) "S" else "N"
            m[ExifInterface.TAG_GPS_LONGITUDE] = dms(lon); m[ExifInterface.TAG_GPS_LONGITUDE_REF] = if (lon < 0) "W" else "E"
        }
        if (alt != null) { m[ExifInterface.TAG_GPS_ALTITUDE] = rational(alt, 100); m[ExifInterface.TAG_GPS_ALTITUDE_REF] = if (alt < 0) "1" else "0" }
        if (heading != null) {
            m[ExifInterface.TAG_GPS_IMG_DIRECTION] = rational((heading % 360.0 + 360.0) % 360.0, 100)
            m[ExifInterface.TAG_GPS_IMG_DIRECTION_REF] = "T"
        }
        m[ExifInterface.TAG_IMAGE_DESCRIPTION] = ascii(title)
        return m
    }

    /** Escribe [tags] en el archivo (sin volver a comprimir la foto). */
    fun write(f: File, tags: Map<String, String>) = ExifInterface(f).run { tags.forEach { (k, v) -> setAttribute(k, v.ifEmpty { null }) }; saveAttributes() }

    /** Escribe [tags] en una foto de MediaStore (la app debe poder escribirla). */
    fun write(c: Context, uri: Uri, tags: Map<String, String>) = c.contentResolver.openFileDescriptor(uri, "rw")!!.use { fd ->
        ExifInterface(fd.fileDescriptor).run { tags.forEach { (k, v) -> setAttribute(k, v.ifEmpty { null }) }; saveAttributes() }
    }

    /** Lo que se lee de una foto que la app no conoce (copiada con un administrador de archivos, o de antes de reinstalar). */
    class Read(val takenAt: Long?, val lat: Double?, val lon: Double?, val alt: Double?, val heading: Double?, val title: String)

    /**
     * Lee el EXIF de [uri]. El GPS de las fotos ajenas solo llega con el permiso de ubicación de las fotos ([withGps]); sin él,
     * Android lo borra al leer. Nulo si no se pudo leer.
     */
    fun read(c: Context, uri: Uri, withGps: Boolean): Read? = try {
        val u = if (withGps && Build.VERSION.SDK_INT >= 29) MediaStore.setRequireOriginal(uri) else uri
        c.contentResolver.openInputStream(u)!!.use { s ->
            val x = ExifInterface(s)
            val ll = x.latLong?.takeIf { (la, lo) -> la in -90.0..90.0 && lo in -180.0..180.0 && !(la == 0.0 && lo == 0.0) }
            val alt = x.getAltitude(Double.NaN).takeIf { !it.isNaN() && x.getAttribute(ExifInterface.TAG_GPS_ALTITUDE) != null }
            val head = x.getAttributeDouble(ExifInterface.TAG_GPS_IMG_DIRECTION, Double.NaN).takeIf { !it.isNaN() }
            val t = x.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
                runCatching { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(it)?.time }.getOrNull()
            }
            Read(t, ll?.get(0), ll?.get(1), alt, head, x.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.trim() ?: "")
        }
    } catch (e: Exception) { null }
}
