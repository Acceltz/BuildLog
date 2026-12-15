package co.buildlog.app

import android.content.Context
import android.graphics.*
import co.buildlog.app.sketch.PlanImage
import co.buildlog.app.sketch.PlanRef
import co.buildlog.app.sketch.ReportPlan
import co.buildlog.app.sketch.ReportPlans
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Genera el PDF con PdfBox. Las fotos van incrustadas como JPEG (no como PNG, que pesaba hasta 17 veces más),
 * ya reducidas a los DPI de la calidad elegida y con las anotaciones dibujadas encima.
 * Internamente las posiciones se miden desde arriba de la página (y); al dibujar se pasan al sistema del PDF (origen abajo).
 */
/** Tamaño del papel del PDF en puntos (1/72 de pulgada), en vertical: ancho a alto. */
object PdfPaper {
    fun size(paper: String): Pair<Float, Float> = when (paper) {
        "CARTA" -> 612f to 792f
        "OFICIO" -> 612.28f to 935.43f // 216 × 330 mm, el oficio de Colombia (el de EE. UU., 612 × 1008, mide 216 × 356 mm)
        else -> 595.28f to 841.89f
    }
}

class PdfExporter(private val ctx: Context, private val s: PdfSettings) {
    // Va primero: PdfBox debe saber dónde están sus fuentes ANTES de tocar PDType1Font (si no, falla para siempre en ese proceso).
    init { PDFBoxResourceLoader.init(ctx.applicationContext) }

    // Lo que pase de 16 MB va a archivos temporales: con calidad alta y una foto por página, un informe de 150 fotos
    // no cabe en la memoria de la app (y una foto que no se pudo cargar salía como «Falta la imagen»).
    private val scratch = File(ctx.cacheDir, "pdf-tmp").apply { mkdirs() }
    private val doc = PDDocument(com.tom_roush.pdfbox.io.MemoryUsageSetting.setupMixed(16L shl 20).setTempDir(scratch))
    private val regular: PDFont = PDType1Font.HELVETICA
    private val bold: PDFont = PDType1Font.HELVETICA_BOLD
    private var cs: PDPageContentStream? = null
    private var pw = 0f
    private var ph = 0f
    private var y = 0f
    private var n = 0
    private var landscape = false
    private val m = 42.5f   // margen lateral: 1,5 cm
    private val co = CompanyStore.load(ctx)
    private val logoBmp: Bitmap? = CompanyStore.logo(ctx).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    private val logoImg by lazy { logoBmp?.let { LosslessFactory.createFromImage(doc, it) } }
    private val hasHeader = co.header && (co.name.isNotBlank() || logoBmp != null)
    /** Encabezado de formato de entidad (IDU, INVIAS…): reemplaza al de la empresa. */
    private val hasForm = co.form.isNotEmpty()
    private fun png(f: File) = f.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }?.let { LosslessFactory.createFromImage(doc, it) }
    private val entityImg by lazy { png(CompanyStore.entityLogo(ctx)) }
    private val signImg by lazy { png(CompanyStore.signature(ctx)) }
    /** Membrete en imagen (sacado del PDF de la entidad) en vez del encabezado dibujado. */
    private val headBmp: Bitmap? = if (hasForm && co.formImage) CompanyStore.letterhead(ctx).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } else null
    private val headImg by lazy { headBmp?.let { LosslessFactory.createFromImage(doc, it) } }
    /** Alto del membrete a todo el ancho, máximo 110 pt. */
    private fun headH() = headBmp?.let { minOf(110f, (pw - 2 * m) * it.height / it.width) } ?: 0f
    private val mt get() = if (headBmp != null) 20f + headH() + 14f else if (hasForm) 96f else if (hasHeader) 78f else 42.5f // margen superior (más alto si hay encabezado)
    private val coverPages = HashSet<Int>()
    /** Páginas de planos (etapa 2): la hoja del plano llena la página, sin encabezado ni pie del informe. */
    private val planPages = HashSet<Int>()
    /** Los planos del informe ya armados, con su mapa ([ReportPlans.prepare]); los que falten se arman sin mapa. */
    private var plans = emptyMap<String, ReportPlan>()
    private val bottom get() = ph - 46f
    private val now = System.currentTimeMillis()
    /** Diseño de las fotos vigente: el de la configuración, o el de la última sección (texto con diseño propio). */
    private var lay = s.layout
    private var photoNo = 0
    private var group = ""
    /** Informes de este PDF (el principal y los agregados), para la marca: informe y componente de cada foto. */
    private var reports = emptyMap<Long, ReportE>()
    /** Proyecto de cada informe del PDF, para la marca de sus fotos (un informe agregado puede ser de otro proyecto). */
    private var groups = emptyMap<Long, String>()
    private val abouts = HashMap<Long, Stamp.About>()
    /** Datos de la marca de las fotos del informe [rid]; un «antes» de otro informe va sin informe ni componente. */
    private fun markAbout(rid: Long) = abouts.getOrPut(rid) { Stamp.about(ctx, s, reports[rid]) }
    private val markStyle by lazy { Stamp.style(s, logoBmp) }
    /** Número de foto de cada elemento, para la tabla de hallazgos. */
    private val numbers = HashMap<Long, Int>()
    private fun num(i: ItemE) { photoNo++; numbers[i.id] = photoNo; where = "${s.label()} $photoNo" }
    /** Gris de los datos secundarios (número de la foto, GPS, «ANTES»): más oscuro que Color.GRAY, que impreso casi no se leía. */
    private val muted = Color.rgb(90, 90, 90)

    // ---------- texto ----------
    /**
     * Letras de símbolos del PDF, para lo que Helvetica no tiene: griegas y matemáticas (≥ ≤ ≈ ∆ α →) en Symbol y marcas
     * (✓ ✔ ✘ ★) en ZapfDingbats. Son de las 14 letras que todo lector de PDF trae: no se incrustan y no pesan.
     */
    private val symbol: PDFont = PDType1Font.SYMBOL
    private val dingbats: PDFont = PDType1Font.ZAPF_DINGBATS
    /**
     * 0.20.0: la letra del propio teléfono ([SystemFont]) para lo que las tres de arriba no tienen (CO₂, ⅓, №, cirílico…). Se
     * carga solo la primera vez que hace falta y se incrusta solo con las letras usadas. Nula si el teléfono no tiene una que
     * sirva o no se pudo leer: entonces esos signos se quitan y se avisan, como antes.
     */
    private val fallback: PDFont? by lazy {
        SystemFont.file()?.takeIf(SystemFont::usable)?.let { f -> runCatching { com.tom_roush.pdfbox.pdmodel.font.PDType0Font.load(doc, f) }.getOrNull() }
    }
    /** Con qué letra sale cada signo: 0 = Helvetica (normal y negrita), 1 = Symbol, 2 = ZapfDingbats, 3 = la del teléfono, -1 = ninguna. */
    private val face = HashMap<Int, Int>()
    private fun faceOf(cp: Int): Int = face.getOrPut(cp) {
        val ch = String(Character.toChars(cp))
        fun can(f: PDFont) = try { f.encode(ch); true } catch (e: Exception) { false }
        when { can(regular) && can(bold) -> 0; can(symbol) -> 1; can(dingbats) -> 2; fallback?.let(::can) == true -> 3; else -> -1 }
    }

    /** Dónde se está escribiendo («Foto 3», «Resumen de la semana»…), para decir dónde quedaron signos por fuera. */
    private var where = ""
    /** Signos que ninguna letra del PDF tiene, ni la del teléfono (emojis, chino, hebreo, árabe…), y dónde estaban; van en [notice]. */
    private val lost = LinkedHashSet<String>()
    private val lostAt = LinkedHashSet<String>()
    /** Fotos cuyo texto no cupo y salió cortado con «…». */
    private val cutAt = LinkedHashSet<String>()
    /** Fotos que no se pudieron leer (faltan, están dañadas o no cupieron en memoria): salen como un recuadro gris. */
    private var missed = 0
    private val missedAt = LinkedHashSet<String>()

    /**
     * Deja solo lo que el PDF puede escribir. El español completo va en Helvetica; los signos técnicos que no tiene, en las letras
     * de símbolos ([PdfLayout.prepare] cambia antes ✅ por ✔ y otros); lo demás (emojis, otros alfabetos) se quita y se anota
     * para avisar al exportar. Con «Filtrar emojis» no se avisan los emojis que se quitan ([PdfLayout.isEmoji]); los signos que
     * sí se pueden escribir (✓ ★ →) salen igual (antes se borraban sin aviso: auditoría 2026-12-13).
     */
    private fun clean(t: String): String {
        val src = PdfLayout.prepare(t)
        val sb = StringBuilder()
        var i = 0
        while (i < src.length) {
            val cp = src.codePointAt(i)
            i += Character.charCount(cp)
            when (cp) {
                '\n'.code -> sb.append('\n')
                '\t'.code -> sb.append(' ')
                '\r'.code -> {}
                else -> if (faceOf(cp) >= 0) sb.appendCodePoint(cp) else if (!(s.noEmoji && PdfLayout.isEmoji(cp))) {
                    lost += String(Character.toChars(cp))
                    if (where.isNotEmpty()) lostAt += where
                }
            }
        }
        return sb.toString()
    }

    /** El texto en tramos de una misma letra; [f] es la Helvetica que toca (normal o negrita). Lo que ninguna tiene se salta. */
    private fun runs(t: String, f: PDFont): List<Pair<PDFont, String>> {
        var i = 0
        while (i < t.length) { val cp = t.codePointAt(i); if (faceOf(cp) != 0) break; i += Character.charCount(cp) }
        if (i >= t.length) return listOf(f to t) // lo de siempre: todo en Helvetica
        val out = ArrayList<Pair<PDFont, String>>()
        val sb = StringBuilder()
        var cur: PDFont? = null
        i = 0
        while (i < t.length) {
            val cp = t.codePointAt(i)
            i += Character.charCount(cp)
            val ff = when (faceOf(cp)) { 0 -> f; 1 -> symbol; 2 -> dingbats; 3 -> fallback ?: continue; else -> continue }
            if (ff !== cur && sb.isNotEmpty()) { out += cur!! to sb.toString(); sb.setLength(0) }
            cur = ff
            sb.appendCodePoint(cp)
        }
        if (sb.isNotEmpty()) out += cur!! to sb.toString()
        return out
    }

    private fun w(t: String, f: PDFont, size: Float) = runs(t, f).sumOf { (ff, r) -> ff.getStringWidth(r).toDouble() }.toFloat() / 1000f * size
    private fun lineH(size: Float) = size * 1.25f

    private fun wrap(text: String, f: PDFont, size: Float, width: Float): List<String> {
        val out = mutableListOf<String>()
        for (para in text.split('\n')) {
            var line = ""
            for (word in para.split(' ')) {
                if (word.isEmpty()) continue
                val cand = if (line.isEmpty()) word else "$line $word"
                if (w(cand, f, size) <= width) { line = cand; continue }
                if (line.isNotEmpty()) { out.add(line); line = "" }
                var wd = word
                while (w(wd, f, size) > width && wd.length > 1) { // palabra más larga que el renglón
                    var k = wd.length - 1
                    while (k > 1 && w(wd.substring(0, k), f, size) > width) k--
                    out.add(wd.substring(0, k)); wd = wd.substring(k)
                }
                line = wd
            }
            out.add(line)
        }
        return out
    }

    private fun rgb(c: Int) = floatArrayOf(Color.red(c) / 255f, Color.green(c) / 255f, Color.blue(c) / 255f)

    /**
     * Escribe una línea; [top] es la parte de arriba del renglón. Cada tramo va con su letra ([runs]). [wordSpace]: espacio de
     * más entre palabras, para justificar.
     */
    private fun text(t: String, x: Float, top: Float, f: PDFont, size: Float, c: Int = Color.BLACK, wordSpace: Float = 0f) {
        if (t.isEmpty()) return
        val k = cs!!
        val col = rgb(c)
        k.beginText()
        k.setNonStrokingColor(col[0], col[1], col[2])
        k.newLineAtOffset(x, ph - (top + size * 0.82f))
        if (wordSpace != 0f) k.setWordSpacing(wordSpace)
        for ((ff, r) in runs(t, f)) { k.setFont(ff, size); k.showText(r) }
        if (wordSpace != 0f) k.setWordSpacing(0f) // el espacio entre palabras sigue vigente después de endText
        k.endText()
    }

    private fun strokeRect(x: Float, top: Float, rw: Float, rh: Float, c: Int = Color.rgb(190, 190, 190), lw: Float = 0.6f) {
        val k = cs!!
        val col = rgb(c)
        k.setStrokingColor(col[0], col[1], col[2]); k.setLineWidth(lw)
        k.addRect(x, ph - top - rh, rw, rh); k.stroke()
    }

    private fun fillRect(x: Float, top: Float, rw: Float, rh: Float, c: Int) {
        val k = cs!!
        val col = rgb(c)
        k.setNonStrokingColor(col[0], col[1], col[2])
        k.addRect(x, ph - top - rh, rw, rh); k.fill()
    }

    private fun line(x1: Float, y1: Float, x2: Float, y2: Float, c: Int = Color.rgb(190, 190, 190), lw: Float = 0.6f) {
        val k = cs!!
        val col = rgb(c)
        k.setStrokingColor(col[0], col[1], col[2]); k.setLineWidth(lw)
        k.moveTo(x1, ph - y1); k.lineTo(x2, ph - y2); k.stroke()
    }

    // ---------- páginas ----------
    private fun baseSize(): Pair<Float, Float> = PdfPaper.size(s.paper)

    private fun finishPage() {
        cs?.close()
        cs = null
    }

    /** Pies de página al final, cuando ya se sabe el total: fecha · texto libre · «Página X de Y». La portada no lleva pie. */
    private fun footers() {
        val total = doc.numberOfPages
        val f = 8.5f
        for ((k, page) in doc.pages.withIndex()) {
            if (k in coverPages || k in planPages) continue
            pw = page.mediaBox.width; ph = page.mediaBox.height
            cs = PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)
            line(m, ph - 36f, pw - m, ph - 36f)
            text(Fmt.day(now), m, ph - 30f, regular, f, Color.DKGRAY)
            val t = if (s.pageTotal) "Página ${k + 1} de $total" else "Página ${k + 1}"
            val tr = pw - m - w(t, regular, f)
            text(t, tr, ph - 30f, regular, f, Color.DKGRAY)
            where = "el pie de página"
            val mid = clean(co.footer)
            if (mid.isNotBlank()) {
                val left = m + w(Fmt.day(now), regular, f) + 12f
                val room = tr - 12f - left
                var l = mid
                while (l.isNotEmpty() && w(l, regular, f) > room) l = l.dropLast(1)
                if (l != mid) l = l.dropLast(1) + "…"
                text(l, left + (room - w(l, regular, f)) / 2f, ph - 30f, regular, f, Color.DKGRAY)
            }
            finishPage()
        }
    }

    /** Encabezado de cada página: logo a la izquierda, empresa y sus datos al lado, y una raya. */
    private fun header() {
        val top = 22f
        val hh = 34f
        var x = m
        logoImg?.let { img ->
            val r = img.width.toFloat() / img.height
            var lh = hh; var lw = lh * r
            if (lw > 140f) { lw = 140f; lh = lw / r }
            cs!!.drawImage(img, m, ph - top - (hh + lh) / 2f, lw, lh)
            x = m + lw + 10f
        }
        val tw = pw - m - x
        if (co.name.isNotBlank()) block(clean(co.name), bold, 11f, x, top + 3f, tw, top + 3f + lineH(11f), Color.BLACK)
        val d = clean(co.details())
        if (d.isNotBlank()) block(d, regular, 8f, x, top + 19f, tw, top + 19f + lineH(8f), Color.DKGRAY)
        line(m, top + hh + 6f, pw - m, top + hh + 6f)
    }

    /** Dibuja [img] ajustada al recuadro y centrada. */
    private fun imageIn(img: com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject, x: Float, top: Float, bw: Float, bh: Float) {
        val r = img.width.toFloat() / img.height
        var iw = bw; var ih = iw / r
        if (ih > bh) { ih = bh; iw = ih * r }
        cs!!.drawImage(img, x + (bw - iw) / 2f, ph - top - (bh + ih) / 2f, iw, ih)
    }

    /**
     * Encabezado tipo formato oficial: [logo de la entidad | entidad, título del formato y empresa | código, versión y fecha].
     * Sin logo de la entidad va el de la empresa. Solo salen las líneas de código, versión y fecha que estén escritas.
     */
    private fun formHeader() {
        val top = 20f
        headImg?.let { img ->
            val h = headH()
            val w0 = minOf(pw - 2 * m, h * img.width / img.height)
            cs!!.drawImage(img, (pw - w0) / 2f, ph - top - h, w0, h)
            return
        }
        val hh = 62f
        val avail = pw - 2 * m
        val lw = 92f
        val rw = 132f
        val dark = Color.rgb(90, 90, 90)
        strokeRect(m, top, avail, hh, dark, 0.8f)
        line(m + lw, top, m + lw, top + hh, dark, 0.8f)
        line(pw - m - rw, top, pw - m - rw, top + hh, dark, 0.8f)
        (entityImg ?: logoImg)?.let { imageIn(it, m + 6f, top + 6f, lw - 12f, hh - 12f) }
        val cx = m + lw + 6f
        val cw = avail - lw - rw - 12f
        val all = listOf(
            Triple(clean(co.entity), bold, 9.5f), Triple(if (co.formNit.isBlank()) "" else clean("NIT " + co.formNit.trim()), regular, 8f),
            Triple(clean(co.formTitle), bold, 11f), Triple(clean(co.name), regular, 8f),
        ).filter { it.first.isNotBlank() }
        fun height(l: List<Triple<String, PDFont, Float>>) = l.sumOf { (t, f, z) -> wrap(t, f, z, cw).take(2).size * lineH(z).toDouble() }.toFloat()
        // Si no cabe todo, el nombre de la empresa (lo último) es lo que se quita.
        val lines = if (height(all) > hh - 4f) all.filter { it.first != clean(co.name) } else all
        val total = height(lines)
        var ty = top + (hh - total) / 2f
        for ((t, f, z) in lines) for (l in wrap(t, f, z, cw).take(2)) { text(l, cx + (cw - w(l, f, z)) / 2f, ty, f, z); ty += lineH(z) }
        val rows = listOf("Código" to co.formCode, "Versión" to co.formVersion, "Fecha" to co.formDate).filter { it.second.isNotBlank() }
        if (rows.isNotEmpty()) {
            val rh = hh / rows.size
            val rx = pw - m - rw
            for ((k, r) in rows.withIndex()) {
                if (k > 0) line(rx, top + k * rh, pw - m, top + k * rh, dark, 0.6f)
                var t = clean("${r.first}: ${r.second.trim()}")
                // Primero se achica la letra («15 de septiembre de 2026» cabe en 7,5); solo si aun así no cabe, se corta con «…».
                var z = 8.5f
                while (z > 6f && w(t, regular, z) > rw - 10f) z -= 0.25f
                if (w(t, regular, z) > rw - 10f) { while (t.length > 1 && w("$t…", regular, z) > rw - 10f) t = t.dropLast(1); t += "…" }
                text(t, rx + 5f, top + k * rh + (rh - lineH(z)) / 2f + 1f, regular, z)
            }
        }
    }

    /** Firma al final: «Elaborado por», la firma dibujada (o la raya para firmar a mano), nombre, cargo y matrícula. */
    private fun signature() {
        if (!co.sign) return
        where = "la firma"
        val bw = 220f
        // Alto real del bloque: nombre, cargo y matrícula largos ocupan varias líneas (con 118 fijos pisaban el pie de página).
        fun linesH(t: String, f: PDFont, z: Float) = if (t.isBlank()) 0f else wrap(clean(t), f, z, bw).size * lineH(z)
        val blockH = 14f + lineH(8.5f) + 2f + 52f + 2f + 4f + linesH(co.author, bold, 10f) + linesH(co.role, regular, 9f) +
            (if (co.license.isNotBlank()) linesH("Mat. prof. " + co.license.trim(), regular, 9f) else 0f)
        if (cs == null || y + blockH > bottom) newPage(landscape)
        val x = m
        y += 14f
        text("Elaborado por:", x, y, regular, 8.5f, Color.DKGRAY)
        y += lineH(8.5f) + 2f
        val imgH = 52f
        signImg?.let { imageIn(it, x, y, bw, imgH) }
        y += imgH + 2f
        line(x, y, x + bw, y, Color.BLACK, 0.7f)
        y += 4f
        fun put(t: String, f: PDFont, z: Float, c: Int) { for (l in wrap(t, f, z, bw)) { text(l, x, y, f, z, c); y += lineH(z) } }
        val gray = Color.rgb(60, 60, 60)
        if (co.author.isNotBlank()) put(clean(co.author), bold, 10f, Color.BLACK)
        if (co.role.isNotBlank()) put(clean(co.role), regular, 9f, gray)
        if (co.license.isNotBlank()) put(clean("Mat. prof. " + co.license.trim()), regular, 9f, gray)
    }

    private fun newPage(land: Boolean, cover: Boolean = false) {
        finishPage()
        val (a, b) = baseSize()
        landscape = land
        pw = if (land) b else a
        ph = if (land) a else b
        val page = PDPage(PDRectangle(pw, ph))
        doc.addPage(page)
        cs = PDPageContentStream(doc, page)
        if (cover) coverPages += n
        n++
        y = mt
        cell = -1
        if (!cover) {
            // El encabezado puede salir a mitad de una tabla o un texto: lo que falte en él se anota aparte.
            val was = where
            where = "el encabezado"
            if (hasForm) formHeader() else if (hasHeader) header()
            where = was
        }
    }

    /** Asegura una página abierta con la orientación pedida. */
    private fun ensure(land: Boolean = false) { if (cs == null || landscape != land) newPage(land) }

    /**
     * Párrafo a todo el ancho que sigue en la página siguiente si no cabe. [justify]: justificado, como el texto de un informe
     * técnico (menos el último renglón de cada párrafo y los que quedarían muy abiertos).
     */
    private fun paragraph(t: String, f: PDFont, size: Float, c: Int = Color.BLACK, gap: Float = 6f, justify: Boolean = false) {
        if (t.isBlank()) return
        val lh = lineH(size)
        val width = pw - 2 * m
        for (para in t.split('\n')) {
            val lines = wrap(para, f, size, width)
            for ((k, l) in lines.withIndex()) {
                if (y + lh > bottom) newPage(landscape)
                val spaces = if (justify && k < lines.size - 1) l.count { it == ' ' } else 0
                val extra = if (spaces > 0) (width - w(l, f, size)) / spaces else 0f
                text(l, m, y, f, size, c, wordSpace = if (extra in 0f..size * 0.6f) extra else 0f)
                y += lh
            }
        }
        y += gap
    }

    /** Veces que [block] tuvo que cortar un texto (para avisar qué fotos quedaron con el texto cortado). */
    private var cuts = 0

    /** Bloque de texto dentro de un recuadro; si no cabe lo corta con «…». Devuelve dónde terminó. */
    private fun block(t: String, f: PDFont, size: Float, x: Float, top: Float, width: Float, maxY: Float, c: Int): Float {
        if (t.isBlank()) return top
        val lh = lineH(size)
        val lines = wrap(t, f, size, width)
        var yy = top
        for ((k, l0) in lines.withIndex()) {
            if (yy + lh > maxY) { cuts++; break }
            val cut = yy + 2 * lh > maxY && k < lines.size - 1
            if (cut) cuts++
            var l = l0
            if (cut) {
                while (l.isNotEmpty() && w("$l…", f, size) > width) l = l.dropLast(1)
                l += "…"
            }
            text(l, x, yy, f, size, c)
            yy += lh
            if (cut) break
        }
        return yy
    }

    // ---------- fotos ----------
    /** JPEG de la foto con sus anotaciones, al tamaño justo para [dwPt] puntos de ancho según los DPI elegidos. */
    private fun photoJpeg(f: File, ann: String, filter: String, dwPt: Float, ratio: Float, stamp: List<String>, style: Stamp.Style = Stamp.Style()): ByteArray? {
        val targetW = (dwPt / 72f * s.effDpi()).toInt().coerceAtLeast(64)
        val targetH = (targetW / ratio).toInt().coerceAtLeast(1)
        val src = Img.load(f, maxOf(targetW, targetH)) ?: return null
        val tw = minOf(targetW, src.width)
        val th = (tw / ratio).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        c.drawBitmap(src, null, Rect(0, 0, tw, th), PhotoFilter.paint(filter))
        AnnDraw.draw(c, AnnJson.parse(ann), 0f, 0f, tw.toFloat(), th.toFloat())
        Stamp.draw(c, stamp, 0f, 0f, tw.toFloat(), th.toFloat(), style)
        src.recycle()
        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, s.effJpeg(), bos)
        out.recycle()
        return bos.toByteArray()
    }

    private fun missing(x: Float, top: Float, bw: Float, bh: Float, tag: String): Float {
        missed++
        if (tag.isNotEmpty()) missedAt += tag
        val h = minOf(bh, 160f)
        fillRect(x, top, bw, h, Color.rgb(235, 235, 235))
        val msg = "Falta la imagen"
        text(msg, x + (bw - w(msg, regular, 12f)) / 2f, top + h / 2f - 6f, regular, 12f, Color.DKGRAY)
        return h
    }

    /**
     * Dibuja la foto ajustada al recuadro (centrada a lo ancho; a lo alto si [vCenter]). Devuelve la altura usada. [tag]: cómo se
     * nombra en el aviso si no se puede leer («Foto 3»).
     */
    private fun photoFit(i: ItemE, x: Float, top: Float, bw: Float, bh: Float, vCenter: Boolean, tag: String = where): Float {
        val f = Img.file(ctx, i.photo)
        val sz = if (i.photo.isNotEmpty()) Img.size(f) else null
        if (sz == null) return missing(x, top, bw, bh, tag)
        val ratio = sz.first.toFloat() / sz.second
        var dw = bw
        var dh = dw / ratio
        if (dh > bh) { dh = bh; dw = dh * ratio }
        val stamp = if (s.stamp) Stamp.lines(ItemShare.date(ctx, i), i, groups[i.reportId] ?: group, s, markAbout(i.reportId), numbers[i.id] ?: 0)
            else emptyList()
        val bytes = photoJpeg(f, i.ann, i.filter, dw, ratio, stamp, markStyle) ?: return missing(x, top, bw, bh, tag)
        val img = JPEGFactory.createFromByteArray(doc, bytes)
        val dx = x + (bw - dw) / 2f
        val dy = if (vCenter) top + (bh - dh) / 2f else top
        cs!!.drawImage(img, dx, ph - dy - dh, dw, dh)
        return dh
    }

    /** Encabezado de la foto: «Foto 3 · 11/12/2026 14:20», según lo que se eligió mostrar. */
    private fun photoHead(i: ItemE): String = buildList {
        if (s.photoNumber) add("${s.label()} $photoNo")
        if (s.photoDate) add(Fmt.short(ItemShare.date(ctx, i)))
    }.joinToString(" · ").let { clean(it) }

    /** Hallazgo, abscisa y GPS de la foto, según las opciones: (texto, negrita, color). */
    private fun extras(i: ItemE): List<Triple<String, Boolean, Int>> = buildList {
        if (i.status.isNotEmpty()) add(Triple("Hallazgo: " + Finding.label(i.status) + (if (i.kind.isEmpty()) "" else " · " + clean(Finding.kindLabel(i.kind))),
            true, Finding.color(i.status)))
        if (s.photoStation && i.station.isNotBlank()) add(Triple(clean("${s.stationLbl()}: ${i.station.trim()}"), false, Color.rgb(40, 40, 40)))
        if (s.photoGps && i.lat != null && i.lon != null) add(Triple("GPS: " + Geo.fmt(i.lat, i.lon), false, muted))
    }

    /** Texto de la foto (encabezado, hallazgo, título, abscisa, GPS y nota) dentro de un recuadro. Si no cabe, se anota para avisar. */
    private fun caption(i: ItemE, x: Float, top: Float, tw: Float, maxY: Float) {
        val c0 = cuts
        var ty = top
        val head = photoHead(i)
        if (head.isNotBlank()) ty = block(head, bold, 9f, x, ty, tw, maxY, muted) + 1f
        val ex = extras(i)
        ex.firstOrNull()?.takeIf { it.first.startsWith("Hallazgo") }?.let { ty = block(it.first, bold, 9f, x, ty, tw, maxY, it.third) + 1f }
        if (s.photoTitle) ty = block(clean(i.title), bold, 11f, x, ty, tw, maxY, Color.BLACK) + 3f
        for (e in ex) if (!e.first.startsWith("Hallazgo")) ty = block(e.first, regular, 9f, x, ty, tw, maxY, e.third) + 1f
        if (s.notes) block(clean(i.note), regular, 9.5f, x, ty, tw, maxY, Color.rgb(60, 60, 60))
        if (cuts > c0) cutAt += where
    }

    /** Alto que necesita [caption] en un ancho [tw] (mismas letras y saltos de línea). */
    private fun captionH(i: ItemE, tw: Float): Float {
        fun h(t: String, f: PDFont, z: Float, after: Float) = if (t.isBlank()) 0f else wrap(t, f, z, tw).size * lineH(z) + after
        val ex = extras(i)
        var total = h(photoHead(i), bold, 9f, 1f)
        ex.firstOrNull()?.takeIf { it.first.startsWith("Hallazgo") }?.let { total += h(it.first, bold, 9f, 1f) }
        if (s.photoTitle) total += h(clean(i.title), bold, 11f, 0f) + 3f
        for (e in ex) if (!e.first.startsWith("Hallazgo")) total += h(e.first, regular, 9f, 1f)
        if (s.notes) total += h(clean(i.note), regular, 9.5f, 0f)
        return total
    }

    /** Diseño de filas: foto a la izquierda y su texto a la derecha; [rows] filas por página. */
    private fun photoRow(i: ItemE, rows: Int) {
        closeGrid()
        ensure(false)
        val avail = pw - 2 * m
        val gap = 8f
        val rowH = ((bottom - mt) - gap * (rows - 1)) / rows
        if (y + rowH > bottom + 0.5f) newPage(false)
        num(i)
        val pad = 6f
        val photoW = avail * (if (rows >= 4) 0.46f else 0.56f)
        val top = y
        if (s.table) {
            strokeRect(m, top, avail, rowH)
            line(m + photoW, top, m + photoW, top + rowH)
        }
        photoFit(i, m + pad, top + pad, photoW - 2 * pad, rowH - 2 * pad, vCenter = true)
        val tx = m + photoW + 10f
        caption(i, tx, top + pad, avail - photoW - 10f - pad, top + rowH - pad)
        y = top + rowH + gap
    }

    // Cuadrícula: celdas lado a lado con el texto debajo de cada foto. [cell] es la celda que sigue en la fila abierta (-1: no hay fila).
    private var cell = -1
    private var gridTop = 0f
    private var gridRowH = 0f
    private val gridGap = 8f

    /** Cierra la fila de cuadrícula abierta para que lo siguiente (texto, otra foto en fila) vaya debajo. */
    private fun closeGrid() {
        if (cell >= 0 && cs != null) y = gridTop + gridRowH + gridGap
        cell = -1
    }

    private fun photoGrid(i: ItemE, cols: Int, rows: Int, land: Boolean) {
        ensure(land)
        val avail = pw - 2 * m
        val cw = (avail - gridGap * (cols - 1)) / cols
        val rowH = ((bottom - mt) - gridGap * (rows - 1)) / rows
        if (cell < 0 || cell >= cols) {
            closeGrid()
            if (y + rowH > bottom + 0.5f) newPage(land)
            gridTop = y; gridRowH = rowH; cell = 0
        }
        num(i)
        val pad = 6f
        val x = m + cell * (cw + gridGap)
        val capH = minOf(rowH * 0.28f, 84f)
        if (s.table) strokeRect(x, gridTop, cw, rowH)
        val photoH = rowH - capH - 2 * pad
        photoFit(i, x + pad, gridTop + pad, cw - 2 * pad, photoH, vCenter = true)
        caption(i, x + pad, gridTop + pad + photoH + 4f, cw - 2 * pad, gridTop + rowH - pad)
        cell++
    }

    /** Una foto por página, en horizontal si la foto es horizontal (salvo «Forzar vertical»). */
    private fun photoFull(i: ItemE) {
        closeGrid()
        num(i)
        val sz = if (i.photo.isNotEmpty()) Img.size(Img.file(ctx, i.photo)) else null
        val ratio = if (sz != null) sz.first.toFloat() / sz.second else 4f / 3f
        newPage(!s.portrait && ratio > 1.25f)
        val avail = pw - 2 * m
        val title = if (s.photoTitle) clean(i.title) else ""
        val head = listOf(photoHead(i), title).filter { it.isNotBlank() }.joinToString(" — ")
        paragraph(head, bold, 12f, gap = 4f)
        for ((t, b, c) in extras(i)) paragraph(t, if (b) bold else regular, 10f, c, gap = 2f)
        val note = if (s.notes) clean(i.note) else ""
        val noteLines = if (note.isBlank()) 0 else minOf(wrap(note, regular, 10f, avail).size, 8)
        val noteH = noteLines * lineH(10f) + if (noteLines > 0) 8f else 0f
        val h = photoFit(i, m, y, avail, bottom - y - noteH - 4f, vCenter = false)
        y += h + 8f
        paragraph(note, regular, 10f, Color.rgb(60, 60, 60), 10f)
    }

    /** Antes y después lado a lado; el texto (del «después») va debajo. [whole]: ocupa toda la página. */
    private fun photoPair(before: ItemE, after: ItemE, whole: Boolean) {
        closeGrid()
        val land = lay == "SIDE"
        if (whole) newPage(true) else ensure(land)
        val avail = pw - 2 * m
        val gap = 8f
        val pad = 6f
        val blockH = if (whole) bottom - y else ((bottom - mt) - gap) / 2f
        if (y + blockH > bottom + 0.5f) newPage(land)
        num(after)
        val top = y
        val cw = (avail - gap) / 2f
        val labH = lineH(9f) + 3f
        val capH = minOf(blockH * 0.28f, if (whole) 110f else 80f)
        val maxH = blockH - labH - capH - 2 * pad
        // Alto real de las fotos ajustadas al ancho: lo que sobra queda para el texto (antes se cortaba la nota con «…»).
        fun fitH(it: ItemE): Float {
            val sz = if (it.photo.isNotEmpty()) Img.size(Img.file(ctx, it.photo)) else null
            return if (sz == null) minOf(maxH, 160f) else minOf(maxH, (cw - 2 * pad) * sz.second / sz.first)
        }
        val photoH = maxOf(fitH(before), fitH(after))
        if (s.table) strokeRect(m, top, avail, blockH)
        for ((k, it) in listOf(before, after).withIndex()) {
            val x = m + k * (cw + gap)
            val d = ItemShare.date(ctx, it)
            val lab = (if (k == 0) "ANTES" else "DESPUÉS") + if (d > 0) " · " + Fmt.short(d) else ""
            text(clean(lab), x + pad, top + pad, bold, 9f, if (k == 0) muted else Color.rgb(21, 101, 192))
            photoFit(it, x + pad, top + pad + labH, cw - 2 * pad, photoH, vCenter = true, tag = if (k == 0) "$where (antes)" else where)
        }
        caption(after, m + pad, top + pad + labH + photoH + 4f, avail - 2 * pad, top + blockH - pad)
        y = top + blockH + gap
    }

    /** Tabla de hallazgos al final: N.º de foto, hallazgo, abscisa, estado y fecha. */
    private fun findingsTable(items: List<ItemE>) {
        val f = items.filter { it.status.isNotEmpty() }
        if (f.isEmpty()) return
        closeGrid()
        val land = lay == "SIDE"
        ensure(land)
        val avail = pw - 2 * m
        val fs = 9f
        val lh = lineH(fs)
        val cols = floatArrayOf(42f, 0f, 92f, 66f, 62f) // el 2.º se estira
        cols[1] = avail - cols[0] - cols[2] - cols[3] - cols[4]
        val heads = listOf("N.º", "Hallazgo", s.stationLbl(), "Estado", "Fecha")
        if (y + lineH(13f) + lh * 4 > bottom) newPage(landscape)
        y += 6f
        paragraph("Resumen de hallazgos", bold, 13f, gap = 2f)
        val count = Finding.all.map { st -> "${Finding.label(st)}: ${f.count { it.status == st }}" }.joinToString(" · ")
        paragraph(count, regular, 9.5f, Color.DKGRAY, gap = 6f)
        where = "la tabla de hallazgos"
        // El encabezado se repite arriba de cada página que ocupa la tabla (antes solo salía en la primera).
        fun head() = tableRow(heads, bold, fs, cols, List(5) { Color.BLACK }, Color.rgb(235, 235, 235))
        fun row(cells: List<String>, font: PDFont, colors: List<Int>, fill: Int?) = tableRow(cells, font, fs, cols, colors, fill, maxLines = 6, onBreak = ::head)
        head()
        for (i in f) {
            val n = numbers[i.id]?.let { "${s.label()} $it" } ?: "—"
            val title = (listOf(i.title, if (i.type == "photo") i.note else i.body).firstOrNull { it.isNotBlank() } ?: "(sin título)")
                .let { t -> if (i.kind.isEmpty()) t else Finding.kindLabel(i.kind) + "\n" + t }
            val d = ItemShare.date(ctx, i)
            row(listOf(n, title, i.station.ifBlank { "—" }, Finding.label(i.status), if (d > 0) Fmt.day(d) else "—"), regular,
                listOf(Color.BLACK, Color.BLACK, Color.BLACK, Finding.color(i.status), Color.BLACK), null)
        }
        y += 10f
    }

    /**
     * Una fila de tabla a todo el ancho: celdas con su texto ajustado. Si no cabe, pasa a la página siguiente y antes de la
     * fila dibuja [onBreak] (el encabezado de la tabla). Las columnas marcadas en [right] (las de números) van a la derecha.
     */
    private fun tableRow(cells: List<String>, font: PDFont, fs: Float, cols: FloatArray, colors: List<Int>, fill: Int?, maxLines: Int = 40,
                         onBreak: (() -> Unit)? = null, right: List<Boolean> = emptyList()) {
        val lh = lineH(fs)
        val wrapped = cells.mapIndexed { k, t -> wrap(clean(t), font, fs, cols[k] - 8f).take(maxLines) }
        val rh = (wrapped.maxOf { it.size.coerceAtLeast(1) }) * lh + 8f
        if (y + rh > bottom) { newPage(landscape); onBreak?.invoke() }
        if (fill != null) fillRect(m, y, cols.sum(), rh, fill)
        var x = m
        for ((k, lines) in wrapped.withIndex()) {
            var ty = y + 4f
            val r = right.getOrElse(k) { false }
            for (l in lines) { text(l, if (r) x + cols[k] - 4f - w(l, font, fs) else x + 4f, ty, font, fs, colors[k]); ty += lh }
            strokeRect(x, y, cols[k], rh)
            x += cols[k]
        }
        y += rh
    }

    /** Tabla del informe (lista de chequeo, cantidades…): título y cuadro; el encabezado se repite en cada página. */
    private fun tableItem(i: ItemE) {
        closeGrid()
        ensure(lay == "SIDE")
        val t = TableData.parse(i.body)
        val rows = t.rows.filter { r -> r.any { it.isNotBlank() } }
        if (i.title.isBlank() && rows.isEmpty()) return
        val fs = 9.5f
        val before = headGap()
        if (y + before + lineH(13f) + lineH(fs) * 3 + 16f > bottom) newPage(landscape) else y += before // que el título no quede solo al final
        paragraph(clean(i.title), bold, 13f, gap = 3f)
        for ((x, b, c) in extras(i)) paragraph(x, if (b) bold else regular, 9.5f, c, gap = 2f)
        if (rows.isEmpty()) { y += 9f; return }
        // Ancho de cada columna según lo que trae, para que la de observaciones tenga más espacio, sin partir una palabra ni un
        // número (antes «Cantidad» salía «Cantida / d»). Los números van a la derecha, alineados.
        val avail = pw - 2 * m
        val cols = PdfLayout.colWidths(t.cols, rows, avail, pad = 9f, headWord = { w(clean(it), bold, fs) }, cellWord = { w(clean(it), regular, fs) })
        val right = PdfLayout.numericCols(t.cols, rows)
        val black = List(t.cols.size) { Color.BLACK }
        val head = Color.rgb(235, 235, 235)
        fun header() = tableRow(t.cols, bold, fs, cols, black, head, right = right)
        header()
        for (r in rows) tableRow(r, regular, fs, cols, black, null, onBreak = ::header, right = right)
        y += 12f
    }

    private fun textItem(i: ItemE) {
        closeGrid()
        ensure(lay == "SIDE") // en «lado a lado» todo va en horizontal
        val title = clean(i.title)
        val body = clean(i.body)
        if (title.isBlank() && body.isBlank()) return
        val before = headGap()
        if (y + before + lineH(13f) + lineH(10.5f) * 2 > bottom) newPage(landscape) else y += before // que el título no quede solo al final
        paragraph(title, bold, 13f, gap = 3f)
        for ((t, b, c) in extras(i)) paragraph(t, if (b) bold else regular, 9.5f, c, gap = 2f)
        paragraph(body, regular, 10.5f, gap = 12f, justify = true)
    }

    /** Aire de más arriba de un título que no empieza la página: separa la sección de lo anterior más que de su propio texto. */
    private fun headGap() = if (y > mt + 1f) 6f else 0f

    /** Alto de [paragraph] con el mismo texto, letra y espacio después. */
    private fun paraH(t: String, f: PDFont, size: Float, gap: Float) = if (t.isBlank()) 0f else wrap(t, f, size, pw - 2 * m).size * lineH(size) + gap

    /** Alto que ocupa [textItem] (sin contar un cambio de página a mitad). */
    private fun textH(i: ItemE): Float {
        val title = clean(i.title); val body = clean(i.body)
        if (title.isBlank() && body.isBlank()) return 0f
        return headGap() + paraH(title, bold, 13f, 3f) + extras(i).sumOf { (t, b, _) -> paraH(t, if (b) bold else regular, 9.5f, 2f).toDouble() }.toFloat() +
            paraH(body, regular, 10.5f, 12f)
    }

    /**
     * Un texto con fotos debajo no queda solo al final de la página con sus fotos en la siguiente: si juntos no caben aquí pero
     * sí en una página nueva, empiezan en la siguiente.
     */
    private fun keepWithPhotos(i: ItemE, kids: List<ItemE>) {
        closeGrid()
        ensure(lay == "SIDE")
        val need = textH(i) + stripDims(kids).let { (_, photoH, capH) -> photoH + capH + 2 * 4f }
        if (y > mt + 1f && y + need > bottom && mt + need <= bottom) newPage(landscape)
    }

    private fun cover(group: String, report: ReportE, items: List<ItemE>) {
        newPage(false, cover = true)
        where = "la portada"
        fun centered(t: String, f: PDFont, size: Float, c: Int = Color.BLACK) {
            if (t.isBlank()) return
            for (l in wrap(t, f, size, pw - 2 * m)) { text(l, (pw - w(l, f, size)) / 2f, y, f, size, c); y += lineH(size) }
            y += size * 0.7f
        }
        y = ph * 0.10f
        logoImg?.let { img ->
            val r = img.width.toFloat() / img.height
            var lh = 90f; var lw = lh * r
            if (lw > 220f) { lw = 220f; lh = lw / r }
            cs!!.drawImage(img, (pw - lw) / 2f, ph - y - lh, lw, lh)
            y += lh + 14f
        }
        centered(clean(co.name), bold, 14f)
        centered(clean(co.details()), regular, 9f, Color.DKGRAY)
        y = maxOf(y + 20f, ph * 0.30f)
        centered(clean(report.title), bold, 26f)
        centered(clean(group), regular, 15f)
        // La fecha del informe, sin la hora: en una portada la hora sobra.
        centered(java.text.SimpleDateFormat("d 'de' MMMM 'de' yyyy", Fmt.ES).format(java.util.Date(report.createdAt)), regular, 12f, Color.DKGRAY)
        if (co.author.isNotBlank()) { y += 10f; centered("Elaborado por: " + clean(co.author), regular, 12f) }
        // Foto de portada (la que se eligió en el informe), en el espacio que queda.
        items.firstOrNull { it.id == report.coverId && it.type == "photo" }?.let { p ->
            val top = y + 16f
            val h = bottom - top - 10f
            if (h > 120f) photoFit(p, m + 30f, top, pw - 2 * m - 60f, h, vCenter = true)
        }
        finishPage()
    }

    /**
     * Un plano (etapa 2): la revisión emitida que lleva el elemento, en su propia página horizontal del papel del informe, con
     * su marquilla y en líneas y letras de verdad. Si la revisión ya no está en el teléfono, una línea que lo dice.
     */
    private fun planItem(i: ItemE) {
        closeGrid()
        val p = plans[i.body] ?: runCatching { ReportPlans.load(ctx, i.body, s.paper) }.getOrNull()
        if (p == null) {
            ensure(lay == "SIDE")
            val rev = PlanRef.parse(i.body)?.let { " (Rev ${it.rev})" } ?: ""
            paragraph(clean("Plano «${i.title.ifBlank { "sin título" }}»$rev: no se encontró en el teléfono."), bold, 10.5f, Color.rgb(160, 0, 0), gap = 12f)
            return
        }
        finishPage()
        val (a, b) = baseSize()
        val was = landscape
        pw = b; ph = a
        val page = PDPage(PDRectangle(pw, ph))
        doc.addPage(page)
        planPages += n
        n++
        cs = PDPageContentStream(doc, page)
        PlanImage.draw(doc, cs!!, p.plan, p.prims, p.map, pw)
        finishPage()
        // Lo que sigue (la firma, por ejemplo) va en una página nueva con la orientación que traía el informe.
        landscape = was
        pw = if (was) b else a; ph = if (was) a else b
    }

    /** Ancho de cada celda, alto de las fotos y alto del texto de la fila de fotos de un texto (1 a 4). */
    private fun stripDims(kids: List<ItemE>): Triple<Float, Float, Float> {
        val n = kids.size.coerceIn(1, 4)
        val cw = (pw - 2 * m - 8f * (n - 1)) / n
        val photoH = minOf(cw * 0.75f, when (n) { 1 -> 300f; 2 -> 210f; 3 -> 160f; else -> 125f }, (bottom - mt) * 0.6f)
        // El pie mide lo que necesita la foto con más texto (antes 58 fijos: las notas se cortaban con «…»), hasta un 35 % de la página.
        val capH = maxOf(58f, minOf(kids.take(4).maxOf { captionH(it, cw - 2 * 4f) } + 6f, (bottom - mt) * 0.35f))
        return Triple(cw, photoH, capH)
    }

    /** Fotos de un texto (1 a 4) en una fila debajo de él, cada una con su texto; en la misma página si cabe. */
    private fun photoStrip(kids: List<ItemE>) {
        if (kids.isEmpty()) return
        closeGrid()
        ensure(landscape)
        val gap = 8f
        val pad = 4f
        val (cw, photoH, capH) = stripDims(kids)
        val rowH = photoH + capH + 2 * pad
        if (y + rowH > bottom + 0.5f) newPage(landscape)
        val top = y
        for ((k, i) in kids.take(4).withIndex()) {
            num(i)
            val x = m + k * (cw + gap)
            if (s.table) strokeRect(x, top, cw, rowH)
            photoFit(i, x + pad, top + pad, cw - 2 * pad, photoH, vCenter = true)
            caption(i, x + pad, top + pad + photoH + 4f, cw - 2 * pad, top + rowH - pad)
        }
        y = top + rowH + 10f
    }

    /** Cómo se nombra [i] en el aviso de signos que no salen: «Resumen de la semana», o el comienzo del texto si no tiene título. */
    private fun whereOf(i: ItemE): String {
        val t = i.title.ifBlank { i.body }.trim().replace('\n', ' ')
        return if (t.isEmpty()) "" else "«" + (if (t.length > 40) t.take(40).trimEnd() + "…" else t) + "»"
    }

    /**
     * Fotos y textos de un informe, en orden (con sus secciones). Las fotos de un texto van en fila debajo de él; la que tiene
     * «antes» va en pareja, también si es de un texto (antes se imprimía sola: auditoría 2026-12-13).
     */
    private fun body(items: List<ItemE>, lookup: Map<Long, ItemE>) {
        val texts = items.filter { it.type == "text" }.map { it.id }.toSet()
        val kids = items.filter { it.type == "photo" && it.parentId in texts }.sortedBy { it.position }.groupBy { it.parentId }
        // Fotos de los textos del proyecto: si el «antes» es un texto (hallazgo de la lista de chequeo), va su primera foto (0.22).
        val textKids by lazy { (lookup.values.asSequence() + items.asSequence()).filter { it.type == "photo" && it.parentId != 0L }.distinctBy { it.id }.groupBy { it.parentId } }
        fun beforeOf(p: ItemE) = if (s.pairs && p.type == "photo" && p.beforeId != 0L)
            Finding.beforePhoto(lookup[p.beforeId] ?: items.firstOrNull { o -> o.id == p.beforeId }) { textKids[it].orEmpty() } else null
        /** Antes y después: en su página si la foto va sola en una página o el diseño es «Una por página». */
        fun pair(b: ItemE, p: ItemE) {
            if (p.fullPage || lay == "FULL") { photoPair(b, p, whole = true); finishPage() } else photoPair(b, p, whole = false)
        }
        for (it in items) {
            if (it.parentId != 0L && it.parentId in texts) continue
            val before = beforeOf(it)
            where = whereOf(it)
            if (it.type == "text" && it.layout.isNotEmpty()) {
                // Nueva sección: empieza en otra página y las fotos que siguen usan su diseño.
                closeGrid(); finishPage(); lay = it.layout
            }
            if (it.type == "text") {
                val k = kids[it.id].orEmpty()
                val plain = k.filter { p -> beforeOf(p) == null }
                if (s.texts && s.photos && k.isNotEmpty()) keepWithPhotos(it, plain.ifEmpty { k })
                if (s.texts) textItem(it)
                if (s.photos) {
                    // En orden: las seguidas sin «antes» en fila; cada una con «antes», en pareja.
                    var run = ArrayList<ItemE>()
                    for (p in k) {
                        val b = beforeOf(p)
                        if (b == null) { run += p; continue }
                        photoStrip(run); run = ArrayList()
                        pair(b, p)
                    }
                    photoStrip(run)
                }
            }
            else if (it.type == "table") { if (s.texts) tableItem(it) }
            else if (it.type == "sketch") planItem(it)
            else if (it.type != "photo") continue // un tipo que esta versión no conoce: no se dibuja como foto
            else if (s.photos && before != null) pair(before, it)
            else if (s.photos) {
                if (it.fullPage) { photoFull(it); finishPage() } // sola en su página: lo siguiente empieza en otra
                else when (lay) {
                    "FULL" -> photoFull(it)
                    "TWO" -> photoRow(it, 2)
                    "THREE" -> photoRow(it, 3)
                    "GRID" -> photoGrid(it, 2, 2, land = false)
                    "SIDE" -> photoGrid(it, 2, 1, land = true)
                    else -> photoRow(it, 4)
                }
            }
        }
    }

    /**
     * Aviso para quien exporta, después de [export]: fotos que no se pudieron leer (salieron como un recuadro gris), signos que
     * el PDF no puede mostrar (con dónde estaban) y fotos cuyo texto no cupo y salió cortado con «…». Nulo si no hay nada que
     * avisar. La subida automática lo usa también (Sync, «w_»).
     */
    fun notice(): String? {
        fun list(l: Collection<String>, max: Int) = l.take(max).joinToString(", ") + if (l.size > max) " y ${l.size - max} más" else ""
        val parts = ArrayList<String>()
        if (missed > 0) parts += (if (missed == 1) "No se pudo leer 1 foto" else "No se pudieron leer $missed fotos") +
            (if (missedAt.isEmpty()) "" else " (${list(missedAt, 6)})") + ": salió un recuadro gris con «Falta la imagen». " +
            "Revisa que la foto siga en el teléfono y vuelve a generar el PDF."
        if (lost.isNotEmpty()) parts += "El PDF no puede mostrar estos signos y los dejó por fuera: " + lost.take(10).joinToString(" ") +
            (if (lost.size > 10) " …" else "") + (if (lostAt.isEmpty()) "" else " (en ${list(lostAt, 5)})") +
            ". Si son importantes, escríbelos con letras."
        if (cutAt.isNotEmpty()) parts += "El texto de ${list(cutAt, 6)} no cupo junto a la foto y salió cortado con «…». " +
            "Acórtalo o usa el diseño «Una por página»."
        return parts.joinToString("\n").ifEmpty { null }
    }

    /** Un PDF para anexar al final, tal cual: nombre (para el mensaje de error) y cómo abrirlo. */
    class Annex(val name: String, val open: () -> java.io.InputStream)

    /**
     * Genera el PDF. Sin [into] queda en Mis exportaciones con fecha y hora en el nombre; con [into] se escribe ahí.
     * [extra]: otros informes de la app que siguen al principal, cada uno desde una página nueva con su título.
     * [annex]: PDF que se agregan al final, con sus páginas sin cambios (sin el pie de BuildLog).
     * [whole] = false: solo un pedazo del informe (compartir una sección): sin portada, tabla de hallazgos ni firma.
     * [plans]: los planos ya armados con su mapa de fondo (etapa 2); sin ellos, cada plano va sin mapa.
     * [groupName]: nombre del proyecto de cada informe agregado (por su groupId), para la marca de sus fotos; sin él, [group].
     * Si no se puede escribir el PDF (sin espacio), no queda un archivo a medias.
     */
    fun export(group: String, report: ReportE, items: List<ItemE>, into: File? = null, lookup: Map<Long, ItemE> = emptyMap(),
               extra: List<Pair<ReportE, List<ItemE>>> = emptyList(), annex: List<Annex> = emptyList(), whole: Boolean = true,
               plans: Map<String, ReportPlan> = emptyMap(), groupName: ((Long) -> String)? = null): File {
        this.group = group
        this.plans = plans
        reports = (listOf(report) + extra.map { it.first }).associateBy { it.id }
        groups = extra.associate { (xr, _) -> xr.id to (groupName?.invoke(xr.groupId) ?: group) } + (report.id to group)
        val opened = ArrayList<PDDocument>()
        try {
            if (whole && s.cover) cover(group, report, items)
            body(items, lookup)
            for ((xr, xi) in extra) {
                closeGrid(); finishPage(); lay = s.layout
                textItem(ItemE(reportId = xr.id, position = -1, type = "text", title = xr.title, body = Fmt.long(xr.createdAt)))
                body(xi, lookup)
            }
            val all = items + extra.flatMap { it.second }
            if (whole && s.findingsTable) findingsTable(all.filter { it.type == "photo" && s.photos || it.type == "text" && s.texts })
            closeGrid()
            if (whole) signature()
            if (n == 0) newPage(lay == "SIDE")
            finishPage()
            footers()
            for (a in annex) {
                val d = try { a.open().use { PDDocument.load(it, com.tom_roush.pdfbox.io.MemoryUsageSetting.setupTempFileOnly().setTempDir(scratch)) } }
                    catch (e: Exception) { throw Exception("No se pudo anexar «${a.name}»: ${e.message}") }
                opened += d
                // Los recursos (letras, imágenes) pueden venir heredados del árbol de páginas: importPage no los copia.
                for (pg in d.pages) doc.importPage(pg).resources = pg.resources
            }
            val out = into ?: run {
                val dir = Exports.dir(ctx)
                val base = Fmt.safeFileName(report.title) + " - " + Fmt.stamp(now)
                var f = File(dir, "$base.pdf")
                var k = 2
                while (f.exists()) f = File(dir, "$base ($k).pdf").also { k++ }
                f
            }
            writeOrDelete(out) { doc.save(out) }
            return out
        } finally {
            cs?.close()
            doc.close()
            opened.forEach { it.close() }
        }
    }
}

/**
 * Letra de respaldo del PDF (0.20.0): una TrueType que ya trae el teléfono, para los signos que Helvetica, Symbol y ZapfDingbats
 * no tienen. No va dentro de la app (ni licencia ni peso nuevos). Roboto y Noto Sans traen latín completo, griego, cirílico,
 * subíndices, fracciones y №; los emojis y el chino, japonés y coreano siguen por fuera (sus letras en el teléfono no son
 * TrueType que PdfBox pueda incrustar) y se avisan.
 */
internal object SystemFont {
    /** En orden: la Roboto fija (Android 12 en adelante), la Roboto de siempre, Noto Sans y la de Android 8 a 11 de algunas marcas. */
    val PATHS = listOf("/system/fonts/RobotoStatic-Regular.ttf", "/system/fonts/Roboto-Regular.ttf",
        "/system/fonts/NotoSans-Regular.ttf", "/system/fonts/DroidSans.ttf")
    fun file(paths: List<String> = PATHS): File? = paths.map(::File).firstOrNull { it.isFile && it.canRead() }

    /**
     * Revisión final 0.20.0: la letra se puede incrustar recortada. Si su licencia (fsType de la tabla OS/2) no lo deja, PdfBox
     * fallaría al guardar y se perdería el PDF entero, no solo el signo: entonces no se usa y los signos se avisan como antes.
     */
    fun usable(f: File): Boolean = runCatching {
        com.tom_roush.fontbox.ttf.TTFParser().parse(f).use { allows(it.getOS2Windows()?.fsType?.toInt() ?: 0) }
    }.getOrDefault(false)

    /** Sin «restringida» (0x0002), «no recortar» (0x0100) ni «solo imagen» (0x0200). */
    fun allows(fsType: Int) = fsType and 0x0302 == 0
}
