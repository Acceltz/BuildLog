package co.buildlog.app.photos

import co.buildlog.app.*
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import java.io.File

/**
 * Copia con la marca pegada («…-marca.jpg», al lado de la foto limpia en DCIM/BuildLog). Siempre se arma desde la foto limpia:
 * si cambian los datos, se vuelve a dibujar con los nuevos.
 */
object MarkedCopy {
    /** Lado mayor de la copia, en px. */
    const val MAX = 3000

    /** La foto [src] derecha (según su EXIF), de máximo [MAX] px por lado, con la marca. Nula si no se pudo leer. */
    fun render(c: Context, src: Uri, lines: List<String>, st: Stamp.Style): Bitmap? = try {
        val r = c.contentResolver
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        r.openInputStream(src)!!.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0) null else {
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / sample > MAX) sample *= 2
            val b = r.openInputStream(src)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample; inMutable = true }) }
            b?.let {
                val up = Img.upright(it, Img.orientation(c, src))
                if (up !== it) it.recycle()
                val bmp = if (up.isMutable) up else up.copy(Bitmap.Config.ARGB_8888, true).also { up.recycle() }
                Stamp.draw(Canvas(bmp), lines, 0f, 0f, bmp.width.toFloat(), bmp.height.toFloat(), st)
                bmp
            }
        }
    } catch (e: Throwable) { null } // también sin memoria: la foto limpia ya está guardada

    /**
     * Las líneas de la marca de una foto de DCIM/BuildLog con sus datos de hoy; [report] y [num]: los de su informe, si está en uno.
     * La copia con marca se pidió aparte: lleva las líneas elegidas aunque «Poner la marca sobre las fotos» esté apagado.
     */
    fun lines(c: Context, s: PdfSettings, shot: ShotE, group: String, report: ReportE?, num: Int): List<String> =
        Stamp.lines(shot.takenAt, draft(shot), group, s, Stamp.about(c, s, report), num)

    /** La foto como elemento de informe, solo para dibujar la marca. */
    fun draft(s: ShotE) = ItemE(reportId = 0, position = 0, type = "photo", title = s.title, note = s.note, station = s.station,
        lat = s.lat, lon = s.lon, alt = s.alt, heading = s.heading, address = s.address, seq = s.seq, acc = s.acc,
        photo = s.name) // con el nombre se encuentra su minimapa (files/minimapas)

    /** El JPEG de la copia, con el EXIF de la foto, en un archivo temporal. Nulo si no se pudo armar. */
    private fun file(c: Context, shot: ShotE, lines: List<String>, st: Stamp.Style): File? {
        val bmp = render(c, Uri.parse(shot.uri), lines, st) ?: return null
        val f = File(File(c.cacheDir, "camera").apply { mkdirs() }, "marca_${System.nanoTime()}.jpg")
        return try {
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            runCatching { ExifData.write(f, ExifData.tags(shot.takenAt, shot.lat, shot.lon, shot.alt, shot.heading, shot.title)) }
            f
        } catch (e: Exception) { f.delete(); null } finally { bmp.recycle() }
    }

    /** Crea la copia con marca de [shot] en su carpeta. */
    fun create(c: Context, shot: ShotE, lines: List<String>, st: Stamp.Style): Boolean {
        val f = file(c, shot, lines, st) ?: return false
        return try { DcimStore.copyIn(c, f, shot.folder, DcimNames.markedName(shot.name), shot.takenAt) != null } finally { f.delete() }
    }

    /** Vuelve a dibujar la copia con marca [twin] desde la foto limpia, con los datos de hoy. */
    fun redo(c: Context, shot: ShotE, twin: Uri, lines: List<String>, st: Stamp.Style): Boolean {
        val f = file(c, shot, lines, st) ?: return false
        return try { DcimStore.replace(c, twin, f) } finally { f.delete() }
    }
}
