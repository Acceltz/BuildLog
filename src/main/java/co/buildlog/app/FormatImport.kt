package co.buildlog.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/**
 * Análisis de un formato en PDF para crear un formato de entidad y una plantilla de informe:
 * texto (datos del encabezado y títulos de sección), imágenes de la primera página (posibles logos)
 * y la primera página como imagen (para recortar el membrete). Todo queda en el teléfono.
 */
object FormatImport {
    class Result(
        val fields: FormatText.Fields,
        /** Títulos de sección encontrados: (texto, numerado). */
        val headings: List<Pair<String, Boolean>>,
        /** Imágenes de la primera página, de la más grande a la más chica (máximo 8). */
        val images: List<Bitmap>,
        /** Primera página dibujada (1 240 px de ancho), o null si Android no pudo dibujarla. */
        val page: Bitmap?,
        val pages: Int,
        /** El PDF no trae texto (p. ej. un escaneo): solo sirven la imagen de la página y el membrete. */
        val noText: Boolean,
    )

    fun analyze(c: Context, uri: Uri): Result {
        PDFBoxResourceLoader.init(c.applicationContext)
        val f = File(c.cacheDir, "formato-importado.pdf")
        try {
            c.contentResolver.openInputStream(uri)!!.use { inp -> f.outputStream().use { inp.copyTo(it) } }
            val (text, first, imgs, pages) = PDDocument.load(f).use { d ->
                val st = PDFTextStripper().apply { sortByPosition = true }
                st.startPage = 1; st.endPage = 1
                val first = st.getText(d)
                st.endPage = minOf(15, d.numberOfPages)
                val all = st.getText(d)
                val out = ArrayList<Bitmap>()
                if (d.numberOfPages > 0) collect(d.getPage(0).resources, out, 0)
                Quad(all, first, out, d.numberOfPages)
            }
            val fields = FormatText.fields(first)
            val skip = setOf(fields.entity, fields.title).filter { it.isNotEmpty() }.toSet()
            return Result(fields, FormatText.headings(text, skip), imgs.sortedByDescending { it.width * it.height }.take(8),
                render(f), pages, text.isBlank())
        } finally {
            f.delete()
        }
    }

    private data class Quad(val a: String, val b: String, val c: List<Bitmap>, val d: Int)

    /** Imágenes de la página (y de los grupos que tenga dentro, hasta 3 niveles); las muy chicas no sirven de logo. */
    private fun collect(res: PDResources?, out: MutableList<Bitmap>, depth: Int) {
        if (res == null || depth > 3 || out.size >= 20) return
        for (name in res.xObjectNames) {
            val x = try { res.getXObject(name) } catch (e: Exception) { null } ?: continue
            when (x) {
                // Hasta 4 MP: los logos son chicos; una página escaneada a 400 dpi (15 MP) agotaba la memoria y no sirve de logo.
                is PDImageXObject -> try {
                    if (x.width >= 40 && x.height >= 20 && x.width * x.height <= 4_000_000) x.image?.let { out += shrink(it) }
                } catch (e: Throwable) { }
                is PDFormXObject -> collect(x.resources, out, depth + 1)
            }
        }
    }

    private fun shrink(b: Bitmap): Bitmap {
        val k = minOf(1f, 900f / maxOf(b.width, b.height))
        return if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b
    }

    /** Dibuja la primera página con el visor de PDF de Android (fondo blanco). */
    private fun render(f: File): Bitmap? = try {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                if (r.pageCount == 0) null else r.openPage(0).use { p ->
                    val w = 1240
                    val h = (w.toFloat() * p.height / p.width).toInt().coerceIn(1, 4000)
                    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    b.eraseColor(Color.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    b
                }
            }
        }
    } catch (e: Exception) { null }
}
