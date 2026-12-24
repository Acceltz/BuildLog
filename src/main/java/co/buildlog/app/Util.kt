package co.buildlog.app

import android.content.Context
import android.graphics.*
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

object Fmt {
    /** Español, para fechas, meses y números de la app (el mismo idioma que el antiguo `Locale("es")`). */
    val ES: Locale = Locale.forLanguageTag("es")

    fun short(t: Long): String = SimpleDateFormat("dd/MM/yyyy HH:mm", ES).format(Date(t))
    fun long(t: Long): String = SimpleDateFormat("d 'de' MMMM 'de' yyyy, HH:mm", ES).format(Date(t))
    fun day(t: Long): String = SimpleDateFormat("dd/MM/yyyy", ES).format(Date(t))
    fun stamp(t: Long): String = SimpleDateFormat("yyyy-MM-dd HHmm", ES).format(Date(t))
    private val MONTHS = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

    /** «14 dic» (y el año si no es el de [now]): la manera de escribir un día en las listas. */
    fun dayShort(t: Long, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): String {
        val a = Calendar.getInstance(tz).apply { timeInMillis = t }
        val b = Calendar.getInstance(tz).apply { timeInMillis = now }
        return if (a.get(Calendar.YEAR) == b.get(Calendar.YEAR)) "${a.get(Calendar.DAY_OF_MONTH)} ${MONTHS[a.get(Calendar.MONTH)]}" else dayYear(t, tz)
    }

    /** «14 dic 2026»: el día siempre con el año (chip de la fecha de «Nuevo informe»). */
    fun dayYear(t: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val a = Calendar.getInstance(tz).apply { timeInMillis = t }
        return "${a.get(Calendar.DAY_OF_MONTH)} ${MONTHS[a.get(Calendar.MONTH)]} ${a.get(Calendar.YEAR)}"
    }

    /** «hoy 7:45 a. m.», «ayer 5:10 p. m.», «12 dic 5:52 p. m.» (y el año si no es el de [now]): siempre 12 horas. */
    fun ago(t: Long, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): String {
        val a = Calendar.getInstance(tz).apply { timeInMillis = t }
        val b = Calendar.getInstance(tz).apply { timeInMillis = now }
        val y = (b.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        fun same(x: Calendar, z: Calendar) = x.get(Calendar.YEAR) == z.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == z.get(Calendar.DAY_OF_YEAR)
        val h = a.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        val hour = "$h:%02d %s".format(a.get(Calendar.MINUTE), if (a.get(Calendar.AM_PM) == Calendar.AM) "a. m." else "p. m.")
        return when {
            same(a, b) -> "hoy $hour"
            same(a, y) -> "ayer $hour"
            else -> dayShort(t, now, tz) + " " + hour
        }
    }

    /** Pone la primera letra en mayúscula («hoy 7:45 a. m.» → «Hoy 7:45 a. m.») donde el diseño lo escribe así. */
    fun cap(s: String): String = s.replaceFirstChar { it.uppercase() }

    fun time(h: Int, m: Int): String = "%02d:%02d".format(h, m)
    /** Título para un informe sin nombre: «Informe 12-12-2026 08.30» (sin «/» ni «:», que no sirven en nombres de archivo). */
    fun titleNow(prefix: String = "Informe", t: Long = System.currentTimeMillis()): String =
        prefix.trim().ifBlank { "Informe" } + " " + SimpleDateFormat("dd-MM-yyyy HH.mm", ES).format(Date(t))

    // Armadas una sola vez: en Android armar una expresión regular es lento y esto se llama por cada foto (mapa, «Fotos»).
    private val SPACES = Regex("\\s+")
    private val FORBIDDEN = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val DOUBLE_SPACE = Regex(" {2,}")

    /** Nombre válido en Windows, Android y Dropbox: sin \ / : * ? " < > |, sin puntos al inicio ni al final. */
    fun safeFileName(title: String, empty: String = "informe"): String {
        var s = title.replace(SPACES, " ").replace(FORBIDDEN, "").replace(DOUBLE_SPACE, " ").trim().trim('.', ' ')
        if (s.length > 80) s = s.take(80).trim().trimEnd('.', ' ')
        return if (s.isEmpty()) empty else s
    }
}

/**
 * Escribe [f] con [write]; si falla (p. ej. sin espacio), borra lo que quedó a medias y deja pasar el error. Exportar con el
 * teléfono lleno dejaba un PDF de 0 bytes en la lista (etapa 3).
 */
inline fun <T> writeOrDelete(f: File, write: () -> T): T =
    try { write() } catch (e: Throwable) { f.delete(); throw e }

/** Escribe [bmp] en [f]. Con el teléfono lleno, `compress` no lanza nada: devuelve falso y deja la imagen cortada. Aquí es un error, y no queda el archivo. */
fun writeImage(f: File, bmp: Bitmap, format: Bitmap.CompressFormat, quality: Int) =
    writeOrDelete(f) { if (!f.outputStream().use { bmp.compress(format, quality, it) }) throw java.io.IOException("No hay espacio en el teléfono") }

/** Hay internet ahora (para no esperar a que falle el fondo del mapa o una descarga). */
fun hasInternet(c: Context): Boolean {
    val cm = c.getSystemService(ConnectivityManager::class.java) ?: return false
    return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}

object Img {
    fun dir(c: Context) = File(c.filesDir, "photos").apply { mkdirs() }

    /** Orientación EXIF de la imagen (1 = derecha; las que no traen EXIF, como los PNG, también dan 1). */
    fun orientation(c: Context, uri: Uri): Int = try {
        c.contentResolver.openInputStream(uri)!!.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
    } catch (e: Exception) { ExifInterface.ORIENTATION_NORMAL }

    /** Gira o voltea [bmp] según la orientación EXIF, para que quede como se ve en la galería. */
    fun upright(bmp: Bitmap, orient: Int): Bitmap {
        val m = Matrix()
        when (orient) {
            2 -> m.postScale(-1f, 1f)
            3 -> m.postRotate(180f)
            4 -> m.postScale(1f, -1f)
            5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            6 -> m.postRotate(90f)
            7 -> { m.postRotate(-90f); m.postScale(-1f, 1f) }
            8 -> m.postRotate(270f)
        }
        return if (m.isIdentity) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }
    fun file(c: Context, name: String) = File(dir(c), name)

    /** Copia la foto al almacenamiento de la app corrigiendo la orientación EXIF. Devuelve el nombre del archivo. */
    fun import(c: Context, uri: Uri): String? = try {
        val orient = c.contentResolver.openInputStream(uri)!!.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > 2600) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o2) }!!
        val out = upright(bmp, orient)
        val name = UUID.randomUUID().toString() + ".jpg"
        writeImage(file(c, name), out, Bitmap.CompressFormat.JPEG, 92)
        name
    } catch (e: Exception) { null }

    /**
     * Donde se leen las miniaturas: pocas a la vez. Al desplazar rápido un informe de 350 fotos se pedían decenas juntas (cada una
     * lee la foto a 1000 px) y la memoria subía a 355 MB en gama baja; así, las que ya salieron de la pantalla antes de empezar
     * no se leen.
     */
    val decoder = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(3)

    /** Miniaturas ya dibujadas, para no volver a leer el JPG cada vez que una tarjeta reaparece al desplazar la lista. */
    private val thumbs = object : android.util.LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 16).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    // El nombre de la foto es único y el archivo no se reescribe: con las anotaciones y el filtro basta para saber si cambió.
    private fun thumbKey(i: ItemE, maxDim: Int) = i.photo + "|" + maxDim + "|" + i.filter + "|" + i.ann

    /** La miniatura de [i] si ya está en memoria (sin leer el archivo: sirve en el hilo de la pantalla). */
    fun cachedThumb(i: ItemE, maxDim: Int): Bitmap? = if (i.photo.isEmpty()) null else thumbs.get(thumbKey(i, maxDim))

    /** Miniatura de una foto de DCIM/BuildLog si ya está en memoria. */
    fun cachedThumb(uri: String): Bitmap? = thumbs.get(uri)

    /** Miniatura de una foto de DCIM/BuildLog (la que da el sistema; Android 10 o más); la guarda en memoria. No en el hilo de la pantalla. */
    fun thumb(c: Context, uri: String): Bitmap? = thumbs.get(uri) ?: if (android.os.Build.VERSION.SDK_INT < 29) null else try {
        c.contentResolver.loadThumbnail(Uri.parse(uri), android.util.Size(256, 256), null).also { thumbs.put(uri, it) }
    } catch (e: Exception) { null }

    /** Miniatura de [i] con sus anotaciones y su filtro; la guarda en memoria. No llamar en el hilo de la pantalla. */
    fun thumb(c: Context, i: ItemE, maxDim: Int): Bitmap? {
        if (i.photo.isEmpty()) return null
        val k = thumbKey(i, maxDim)
        return thumbs.get(k) ?: withAnnotations(file(c, i.photo), i.ann, maxDim, i.filter)?.also { thumbs.put(k, it) }
    }

    /** Foto con sus anotaciones dibujadas encima, a lo sumo de [maxDim] px por lado (para miniaturas). */
    fun withAnnotations(f: File, ann: String, maxDim: Int, filter: String = ""): Bitmap? {
        val src = load(f, maxDim) ?: return null
        val k = minOf(1f, maxDim.toFloat() / maxOf(src.width, src.height))
        val w = (src.width * k).toInt().coerceAtLeast(1)
        val h = (src.height * k).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        cv.drawBitmap(src, null, Rect(0, 0, w, h), PhotoFilter.paint(filter))
        AnnDraw.draw(cv, AnnJson.parse(ann), 0f, 0f, w.toFloat(), h.toFloat())
        if (src !== out) src.recycle() // la foto leída ya no hace falta: se suelta ya y no cuando pase el recolector
        return out
    }

    /** Ancho y alto de la foto sin cargarla en memoria. */
    fun size(f: File): Pair<Int, Int>? {
        if (!f.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
    }

    /**
     * Donde la cámara deja las fotos y videos mientras se guardan (y los que esperan otro intento): fuera de la caché, que Android
     * vacía justo cuando falta espacio (auditoría 2026-12-14, hallazgo 2).
     */
    fun cameraDir(c: Context) = File(c.noBackupFilesDir, "camera")
    /** [cameraDir] y la carpeta de antes (en la caché), por lo que haya quedado ahí. */
    fun cameraDirs(c: Context) = listOf(cameraDir(c), File(c.cacheDir, "camera"))

    /** Borra las copias temporales de la cámara con más de un día (no las que esperan en la cola de guardado). */
    fun cleanCameraCache(c: Context) {
        val limit = System.currentTimeMillis() - 24L * 3600 * 1000
        cameraDirs(c).flatMap { it.listFiles()?.toList().orEmpty() }.forEach { f ->
            // Una foto con sus datos al lado (….jpg.json) espera en la cola de guardado: no se borra.
            val waiting = if (f.name.endsWith(".json")) File(f.path.removeSuffix(".json")).exists() else File(f.path + ".json").exists()
            if (f.lastModified() < limit && !waiting) f.delete()
        }
    }

    fun load(f: File, maxDim: Int): Bitmap? {
        if (!f.exists()) return null
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            if (o.outWidth <= 0) return null
            var s = 1
            while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= maxDim) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        } catch (e: Throwable) { null }
    }
}

/** Dibuja las anotaciones igual en pantalla y en el PDF (mismo código, coordenadas 0..1). */
object AnnDraw {
    fun draw(cv: Canvas, anns: List<Ann>, l: Float, t: Float, w: Float, h: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        for (a in anns) {
            val sw = maxOf(w * 0.006f * a.z, 1.5f)
            p.color = a.c
            p.style = Paint.Style.STROKE
            p.strokeWidth = sw
            fun x(i: Int) = l + a.p[i * 2] * w
            fun y(i: Int) = t + a.p[i * 2 + 1] * h
            val n = a.p.size / 2
            if (n == 0) continue
            when (a.t) {
                "pen" -> if (n == 1) { p.style = Paint.Style.FILL; cv.drawCircle(x(0), y(0), sw, p) } else {
                    // Suavizado: curvas por los puntos medios (el trazo pasa cerca de cada punto sin quiebres).
                    val path = Path(); path.moveTo(x(0), y(0))
                    if (n == 2) path.lineTo(x(1), y(1))
                    else {
                        for (i in 1 until n - 1) path.quadTo(x(i), y(i), (x(i) + x(i + 1)) / 2f, (y(i) + y(i + 1)) / 2f)
                        path.lineTo(x(n - 1), y(n - 1))
                    }
                    cv.drawPath(path, p)
                }
                "line" -> if (n >= 2) cv.drawLine(x(0), y(0), x(1), y(1), p)
                "arrow" -> if (n >= 2) {
                    cv.drawLine(x(0), y(0), x(1), y(1), p)
                    // Punta en el extremo final: dos trazos a ±28° del eje.
                    val ang = Math.atan2((y(1) - y(0)).toDouble(), (x(1) - x(0)).toDouble())
                    val len = maxOf(sw * 4.5f, w * 0.03f * a.z)
                    for (d in doubleArrayOf(Math.toRadians(152.0), Math.toRadians(-152.0))) {
                        cv.drawLine(x(1), y(1), x(1) + (len * Math.cos(ang + d)).toFloat(), y(1) + (len * Math.sin(ang + d)).toFloat(), p)
                    }
                }
                "rect" -> if (n >= 2) cv.drawRect(minOf(x(0), x(1)), minOf(y(0), y(1)), maxOf(x(0), x(1)), maxOf(y(0), y(1)), p)
                "circle" -> if (n >= 2) cv.drawOval(RectF(minOf(x(0), x(1)), minOf(y(0), y(1)), maxOf(x(0), x(1)), maxOf(y(0), y(1))), p)
                "text" -> {
                    p.style = Paint.Style.FILL
                    p.textSize = maxOf(w * 0.04f * a.z, 6f)
                    p.typeface = Typeface.DEFAULT_BOLD
                    val lines = a.s.split("\n")
                    val lh = p.fontSpacing
                    val tw = lines.maxOfOrNull { p.measureText(it) } ?: 0f
                    // Fondo que contrasta con el color del texto: texto claro sobre oscuro, texto oscuro sobre claro.
                    val lum = (0.299 * Color.red(a.c) + 0.587 * Color.green(a.c) + 0.114 * Color.blue(a.c)) / 255
                    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (lum > 0.6) Color.argb(175, 0, 0, 0) else Color.argb(215, 255, 255, 255) }
                    val pad = p.textSize * 0.25f
                    cv.drawRoundRect(x(0) - pad, y(0) - lh * 0.85f - pad / 2, x(0) + tw + pad, y(0) + lh * (lines.size - 0.85f) + pad, pad, pad, bg)
                    lines.forEachIndexed { i, s -> cv.drawText(s, x(0), y(0) + i * lh, p) }
                }
            }
        }
    }

    /** Marco punteado alrededor de la anotación escogida (solo en pantalla). */
    fun drawSelection(cv: Canvas, a: Ann, l: Float, t: Float, w: Float, h: Float) {
        val b = AnnGeom.bounds(a, w / h)
        val pad = w * 0.015f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = maxOf(w * 0.004f, 2f); color = Color.rgb(0, 200, 255)
            pathEffect = DashPathEffect(floatArrayOf(w * 0.02f, w * 0.012f), 0f)
        }
        cv.drawRect(l + b[0] * w - pad, t + b[1] * h - pad, l + b[2] * w + pad, t + b[3] * h + pad, p)
    }
}
