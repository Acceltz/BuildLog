package co.buildlog.app

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.widget.Toast
import java.io.File

/**
 * Compartir un solo elemento del informe: la foto con sus dibujos y, si se quiere,
 * una franja blanca debajo con la fecha, el título y la nota. Los textos se comparten como texto.
 */
object ItemShare {
    /**
     * Lo que va en el PDF al compartir [i]: una sección (texto con diseño de fotos) con todo lo que sigue hasta la próxima
     * sección; un texto con sus fotos; o el elemento solo (foto, tabla).
     */
    fun piece(all: List<ItemE>, i: ItemE): List<ItemE> {
        val ordered = all.sortedBy { it.position }
        if (ordered.none { it.id == i.id }) return listOf(i)
        if (i.type == "text" && i.layout.isNotEmpty()) {
            // Las fotos de un texto van con su texto, estén donde estén: al subir o bajar un texto solo cambia su posición.
            val texts = ordered.filter { it.type == "text" }.map { it.id }.toSet()
            fun kid(x: ItemE) = x.type == "photo" && x.parentId != 0L && x.parentId in texts
            val top = ordered.filterNot(::kid)
            val start = top.indexOfFirst { it.id == i.id }
            val next = top.drop(start + 1).indexOfFirst { it.type == "text" && it.layout.isNotEmpty() }
            val range = top.subList(start, if (next < 0) top.size else start + 1 + next).map { it.id }.toSet()
            return ordered.filter { it.id in range || (kid(it) && it.parentId in range) }
        }
        return ordered.filter { it.id == i.id || (i.type == "text" && it.parentId == i.id) }
    }

    /** Fecha del elemento: la de cuando se agregó o, en elementos viejos, la del archivo de la foto. */
    fun date(c: Context, i: ItemE): Long =
        if (i.createdAt > 0) i.createdAt else if (i.photo.isNotEmpty()) Img.file(c, i.photo).lastModified().takeIf { it > 0 } ?: 0L else 0L

    /** Las líneas de la franja de información: (texto, negrita, gris). */
    fun infoLines(c: Context, i: ItemE, stationLabel: String = "Abscisa"): List<Triple<String, Boolean, Boolean>> = buildList {
        val d = date(c, i)
        if (d > 0) add(Triple("Creado el: " + Fmt.long(d), false, true))
        if (i.status.isNotEmpty()) add(Triple("Hallazgo: " + Finding.label(i.status), true, false))
        if (i.title.isNotBlank()) add(Triple(i.title.trim(), true, false))
        if (i.station.isNotBlank()) add(Triple("$stationLabel: ${i.station.trim()}", false, false))
        if (i.lat != null && i.lon != null) add(Triple("GPS: " + Geo.fmt(i.lat, i.lon), false, true))
        if (i.note.isNotBlank()) add(Triple(i.note.trim(), false, false))
    }

    /** Dibuja la imagen para compartir. [maxDim]: lado mayor de la foto en píxeles. Nulo si falta la foto. */
    fun render(c: Context, i: ItemE, info: Boolean, annotations: Boolean, maxDim: Int = 2000,
               stamp: List<String> = emptyList(), stationLabel: String = "Abscisa"): Bitmap? {
        val src = Img.load(Img.file(c, i.photo), maxDim) ?: return null
        val k = minOf(1f, maxDim.toFloat() / maxOf(src.width, src.height))
        val w = (src.width * k).toInt().coerceAtLeast(1)
        val h = (src.height * k).toInt().coerceAtLeast(1)
        val pad = maxOf(w * 0.03f, 12f)
        val size = maxOf(w * 0.032f, 16f)
        val regular = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = Color.rgb(30, 30, 30) }
        val bold = Paint(regular).apply { typeface = Typeface.DEFAULT_BOLD; textSize = size * 1.1f; color = Color.BLACK }
        val gray = Paint(regular).apply { textSize = size * 0.85f; color = Color.rgb(110, 110, 110) }
        val rows = mutableListOf<Pair<String, Paint>>()
        if (info) for ((t, b, g) in infoLines(c, i, stationLabel)) {
            val p = if (b) bold else if (g) gray else regular
            for (l in wrap(t, p, w - 2 * pad)) rows += l to p
        }
        val stripH = if (rows.isEmpty()) 0f else pad * 2 + rows.sumOf { (it.second.fontSpacing).toDouble() }.toFloat()
        val out = Bitmap.createBitmap(w, h + stripH.toInt(), Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        cv.drawColor(Color.WHITE)
        cv.drawBitmap(src, null, Rect(0, 0, w, h), PhotoFilter.paint(i.filter))
        if (annotations) AnnDraw.draw(cv, AnnJson.parse(i.ann), 0f, 0f, w.toFloat(), h.toFloat())
        // La marca con el estilo y el logo de las opciones (son unas solas para el PDF, compartir y la cámara).
        if (stamp.isNotEmpty()) SettingsStore.load(c).let { st -> Stamp.draw(cv, stamp, 0f, 0f, w.toFloat(), h.toFloat(), Stamp.style(st, Stamp.logo(c, st))) }
        var y = h + pad
        for ((t, p) in rows) { y += p.fontSpacing * 0.8f; cv.drawText(t, pad, y, p); y += p.fontSpacing * 0.2f }
        return out
    }

    /** Ajusta el texto al ancho, respetando saltos de línea y cortando palabras demasiado largas. */
    fun wrap(text: String, p: Paint, width: Float): List<String> {
        val out = mutableListOf<String>()
        for (para in text.split('\n')) {
            var line = ""
            for (word in para.split(' ')) {
                if (word.isEmpty()) continue
                val cand = if (line.isEmpty()) word else "$line $word"
                if (p.measureText(cand) <= width) { line = cand; continue }
                if (line.isNotEmpty()) out += line
                var wd = word
                while (p.measureText(wd) > width && wd.length > 1) {
                    val n = p.breakText(wd, true, width, null).coerceAtLeast(1)
                    out += wd.substring(0, n); wd = wd.substring(n)
                }
                line = wd
            }
            out += line
        }
        return out
    }

    /** Guarda la imagen en cache/share (se reemplaza la anterior) y devuelve el archivo. */
    fun file(c: Context, i: ItemE, info: Boolean, annotations: Boolean, stamp: List<String> = emptyList(), stationLabel: String = "Abscisa"): File? {
        val b = render(c, i, info, annotations, stamp = stamp, stationLabel = stationLabel) ?: return null
        val dir = File(c.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, Fmt.safeFileName(i.title.ifBlank { "Foto" }) + ".jpg")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        b.recycle()
        return f
    }

    /** Abre el menú de compartir de Android. La foto va con el título y la nota como texto (WhatsApp lo pone de pie de foto). */
    fun share(c: Context, i: ItemE, info: Boolean, annotations: Boolean, stamp: List<String> = emptyList(), stationLabel: String = "Abscisa") {
        val text = listOf(i.title, when (i.type) { "text" -> i.body; "table" -> TableData.parse(i.body).toText(); "photo" -> i.note; else -> "" })
            .filter { it.isNotBlank() }.joinToString("\n")
        val send = Intent(Intent.ACTION_SEND)
        if (i.type == "photo") {
            val f = file(c, i, info, annotations, stamp, stationLabel) ?: run { Toast.makeText(c, "Falta la imagen", Toast.LENGTH_SHORT).show(); return }
            send.type = "image/jpeg"
            send.putExtra(Intent.EXTRA_STREAM, Exports.uri(c, f))
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else send.type = "text/plain"
        if (text.isNotBlank()) send.putExtra(Intent.EXTRA_TEXT, text)
        c.startActivity(Intent.createChooser(send, "Compartir").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
