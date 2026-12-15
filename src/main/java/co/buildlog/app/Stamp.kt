package co.buildlog.app

import co.buildlog.app.camera.MarkDesign
import co.buildlog.app.camera.MarkDraw
import co.buildlog.app.camera.MarkLines
import co.buildlog.app.camera.MarkLook
import co.buildlog.app.camera.MarkRow
import co.buildlog.app.camera.MarkText
import co.buildlog.app.camera.MiniMap
import android.content.Context
import android.graphics.*
import java.util.Locale

/**
 * Marca sobre la foto (antes «sello»): número, fecha, dirección, carpeta, informe, componente, abscisa, descripción, nota,
 * GPS, altitud, rumbo, persona, empresa, un texto propio y el logo, en el orden y el lugar que se elijan. No cambia la foto
 * guardada: se dibuja con los datos de cada foto donde se muestre (PDF, compartir, vista previa de la cámara), así que si
 * cambias la descripción después, la marca cambia; y vale también para las fotos de la galería. Solo la copia opcional para
 * la galería del teléfono la lleva pegada. Las opciones son unas solas para todo (las de [PdfSettings]). Desde la 2.10 se dibuja
 * con el recuadro de siempre (plantilla «BuildLog») o con una de las plantillas de SelloCam ([MarkDraw], opciones en [MarkDesign]).
 */
object Stamp {
    /** Claves de las líneas, en el orden de fábrica (fecha, carpeta, abscisa y GPS quedan en el orden del sello de antes). */
    val LINES = listOf("NUM", "DATE", "ADDR", "GROUP", "REPORT", "TAGS", "STATION", "TITLE", "NOTE", "GPS", "EN", "ALT", "HEAD", "PERSON", "COMPANY", "TEXT")

    /** Nombre de cada línea en las opciones. */
    fun lineName(k: String, s: PdfSettings) = when (k) {
        "NUM" -> "Número («${s.label()} 3»)"; "DATE" -> "Fecha y hora"; "ADDR" -> "Dirección"; "GROUP" -> "Proyecto"; "REPORT" -> "Informe"
        "TAGS" -> "Componente"; "STATION" -> s.stationLbl(); "TITLE" -> "Descripción"; "NOTE" -> "Nota"; "GPS" -> "Coordenadas GPS"
        "EN" -> "Este y Norte (MAGNA-SIRGAS)"; "ALT" -> "Altitud"; "HEAD" -> "Rumbo (brújula)"; "PERSON" -> "Persona"; "COMPANY" -> "Empresa"; else -> "Texto propio"
    }

    /** Si la línea [k] va en la marca. */
    fun isOn(k: String, s: PdfSettings) = when (k) {
        "NUM" -> s.markNumber; "DATE" -> s.stampDate; "ADDR" -> s.markAddress; "GROUP" -> s.stampGroup; "REPORT" -> s.markReport
        "TAGS" -> s.markTags; "STATION" -> s.stampStation; "TITLE" -> s.markTitle; "NOTE" -> s.markNote; "GPS" -> s.stampGps
        "EN" -> MarkDesign.of(s.markDesign).en; "ALT" -> s.markAlt; "HEAD" -> s.markHeading; "PERSON" -> s.markPerson; "COMPANY" -> s.markCompany; else -> s.markCustom
    }

    /** Prende o apaga la línea [k]. */
    fun turn(k: String, s: PdfSettings, v: Boolean) = when (k) {
        "NUM" -> s.copy(markNumber = v); "DATE" -> s.copy(stampDate = v); "ADDR" -> s.copy(markAddress = v); "GROUP" -> s.copy(stampGroup = v)
        "REPORT" -> s.copy(markReport = v); "TAGS" -> s.copy(markTags = v); "STATION" -> s.copy(stampStation = v); "TITLE" -> s.copy(markTitle = v)
        "NOTE" -> s.copy(markNote = v); "GPS" -> s.copy(stampGps = v)
        "EN" -> s.copy(markDesign = MarkDesign.of(s.markDesign).copy(en = v).encode()); "ALT" -> s.copy(markAlt = v); "HEAD" -> s.copy(markHeading = v)
        "PERSON" -> s.copy(markPerson = v); "COMPANY" -> s.copy(markCompany = v); else -> s.copy(markCustom = v)
    }

    /** Orden de las líneas: el elegido (claves conocidas, sin repetir) y al final las que falten, en el orden de fábrica. */
    fun order(s: PdfSettings): List<String> {
        val own = s.markOrder.split(',').map { it.trim() }.filter { it in LINES }.distinct()
        return own + LINES.filter { it !in own }
    }

    /** Sube ([d] = -1) o baja (+1) la línea [k]; devuelve el orden nuevo para [PdfSettings.markOrder]. */
    fun move(s: PdfSettings, k: String, d: Int): String {
        val o = order(s).toMutableList()
        val i = o.indexOf(k); val j = i + d
        if (i < 0 || j !in o.indices) return s.markOrder
        o[i] = o[j]; o[j] = k
        return if (o == LINES) "" else o.joinToString(",")
    }

    /** Datos de la marca que no son de la foto: informe, componentes (etiquetas), persona y empresa. */
    data class About(val report: String = "", val tags: List<String> = emptyList(), val person: String = "", val company: String = "")

    /** Rumbo para leer: «45° NE». */
    fun bearing(deg: Double): String {
        val d = ((Math.round(deg) % 360 + 360) % 360).toInt()
        val names = listOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
        return "$d° " + names[((d + 22.5) / 45).toInt() % 8]
    }

    /** Altitud para leer: «2.640 m». */
    fun altitude(m: Double): String = String.format(Locale.forLanguageTag("es-CO"), "%,.0f m", m)

    /**
     * Líneas de la marca, en el orden elegido; [date] 0 = sin fecha; [num] número de la foto en el informe (0 = no se sabe).
     * Como lista son los textos de siempre; llevan además lo que usan las plantillas de SelloCam ([MarkLines]). Sin Android: se
     * prueba en el PC.
     */
    fun lines(date: Long, i: ItemE, group: String, s: PdfSettings, a: About = About(), num: Int = 0): List<String> {
        val d = MarkDesign.of(s.markDesign)
        // El formato de la fecha se quitó de la configuración (pedido 5 del dueño): siempre día/mes/año; la hora, de 24 o de 12.
        val dt = if (date > 0) MarkText.date(date, PdfSettings().markDateFmt, d) else null
        fun row(k: String, label: String, v: String?, text: String? = null) = v?.trim()?.ifEmpty { null }?.let { MarkRow(k, label, it, text ?: it) }
        val rows = order(s).mapNotNull { k ->
            if (!isOn(k, s)) null else when (k) {
                "NUM" -> MarkText.number(i.seq, s.label(), num, d)?.let { MarkRow(k, s.label(), it, it) }
                "DATE" -> dt?.let { MarkRow(k, "Fecha", it.full, it.full) }
                "ADDR" -> row(k, "Dirección", i.address)
                "GROUP" -> row(k, "Proyecto", group)
                "REPORT" -> row(k, "Informe", a.report)
                "TAGS" -> if (a.tags.isEmpty()) null else row(k, "Componente", a.tags.joinToString(" · ") { Components.tagName(it) })
                "STATION" -> if (i.station.isBlank()) null else row(k, s.stationLbl(), i.station, "${s.stationLbl()}: ${i.station.trim()}")
                "TITLE" -> row(k, "Descripción", i.title)
                "NOTE" -> row(k, "Nota", i.note)
                "GPS" -> if (i.lat != null && i.lon != null) MarkText.coords(i.lat, i.lon, i.acc, d).let { MarkRow(k, "GPS", it, "GPS: $it") } else null
                "EN" -> if (i.lat != null && i.lon != null) MarkText.en(i.lat, i.lon, d.crs).let { MarkRow(k, "Este/Norte", it, it) } else null
                "ALT" -> i.alt?.let { altitude(it) }?.let { MarkRow(k, "Altitud", it, "Altitud: $it") }
                "HEAD" -> i.heading?.let { bearing(it) }?.let { MarkRow(k, "Rumbo", it, "Rumbo: $it") }
                "PERSON" -> row(k, "Persona", a.person)
                "COMPANY" -> row(k, "Empresa", a.company)
                else -> row(k, "Texto", s.markText)
            }
        }
        return MarkLines(rows, date, dt?.date, dt?.time, dt?.weekday, dt?.zone, i.photo, heading = i.heading)
    }

    /** Número de la foto en su informe: su lugar entre las fotos, por orden (1, 2, 3…); 0 si no está. */
    fun number(items: List<ItemE>, i: ItemE): Int =
        items.filter { it.reportId == i.reportId && it.type == "photo" }.sortedBy { it.position }.indexOfFirst { it.id == i.id } + 1

    /**
     * Las líneas de una foto guardada: su fecha y sus campos, y los datos de su informe ([report] nulo = sin informe ni
     * componente); [num] su número en el informe.
     */
    fun lines(c: Context, i: ItemE, group: String, s: PdfSettings, report: ReportE? = null, num: Int = 0): List<String> =
        lines(ItemShare.date(c, i), i, group, s, about(c, s, report), num)

    /** Informe y componentes de [r]; persona (la del directorio o, si no, «Elaborado por») y empresa, solo si la marca las lleva. */
    fun about(c: Context, s: PdfSettings, r: ReportE?): About {
        MiniMap.init(c) // antes de dibujar marcas: así el PDF encuentra los minimapas guardados con las fotos
        val who = s.markPerson || s.markCompany
        val co = if (who) CompanyStore.load(c) else null
        val me = if (who) runCatching { DirectoryStore.person(c) }.getOrNull() else null
        return About(r?.title ?: "", r?.tagList() ?: emptyList(), me?.name ?: co?.author ?: "",
            co?.name?.ifBlank { null } ?: me?.empresa ?: "")
    }

    /** Cómo se dibuja (ver [PdfSettings]): posición, letra, recuadro, margen, logo (nulo = sin logo) y lo de SelloCam ([d]). */
    class Style(val pos: String = "BR", val size: String = "M", val color: String = "W", val bg: String = "K", val bgAlpha: Int = 63,
                val margin: Boolean = true, val logo: Bitmap? = null, val logoSize: String = "M", val logoAlpha: Int = 100,
                val d: MarkDesign = MarkDesign.DEFAULT)

    /** «Separada del borde» y la opacidad del logo se quitaron de la configuración (pedido 5 del dueño): valen lo de fábrica. */
    fun style(s: PdfSettings, logo: Bitmap? = null) = PdfSettings().let { f ->
        Style(s.markPos, s.markSize, s.markColor, s.markBg, s.markBgAlpha, f.markMargin,
            if (s.markLogo) logo else null, s.markLogoSize, f.markLogoAlpha, MarkDesign.of(s.markDesign))
    }

    /** El logo de la empresa, si la marca lo lleva y hay logo. */
    fun logo(c: Context, s: PdfSettings): Bitmap? =
        if (!s.markLogo) null else CompanyStore.logo(c).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    /** Qué lleva la marca, para el interruptor de compartir («fecha, carpeta, abscisa…»). */
    fun summary(s: PdfSettings): String =
        (order(s).filter { isOn(it, s) }.map { lineName(it, s).substringBefore(" (").lowercase().replace("gps", "GPS") } +
            listOfNotNull("logo".takeIf { s.markLogo })).joinToString(", ").ifEmpty { "nada" }

    /**
     * Dibuja la marca en el rectángulo de la foto (l, t, w, h) y dice dónde quedó (nulo = nada). Con una plantilla de SelloCam la
     * dibuja [MarkDraw]; con la de BuildLog, cada línea larga se parte en hasta 3 renglones; si no caben todas, salen las primeras.
     * El logo va al lado del texto, hacia el borde (sin líneas no se dibuja nada).
     */
    fun draw(cv: Canvas, lines: List<String>, l: Float, t: Float, w: Float, h: Float, st: Style = Style()): RectF? {
        if (lines.isEmpty() || w <= 0f || h <= 0f) return null
        // Etapa 7: el minimapa y la rosa de los vientos ya no van dentro de la marca: son piezas aparte ([MarkAside]).
        val ml = MarkLines.plain(lines)
        val inner = if (st.d.map) Style(st.pos, st.size, st.color, st.bg, st.bgAlpha, st.margin, st.logo, st.logoSize, st.logoAlpha, st.d.copy(map = false)) else st
        val r = if (st.d.tpl != "CLASSIC") MarkDraw.draw(cv, ml, l, t, w, h, inner) else classic(cv, lines, l, t, w, h, inner)
        co.buildlog.app.camera.MarkAside.draw(cv, st.d, ml, l, t, w, h, r)
        return r
    }

    private fun classic(cv: Canvas, lines: List<String>, l: Float, t: Float, w: Float, h: Float, st: Style): RectF? {
        val size = maxOf(minOf(w, h) * MarkLook.classicFactor(st.size), 9f)
        val textColor = MarkLook.text(st.color)
        val bgAlpha = st.bgAlpha.coerceIn(0, 100) * 255 / 100
        val box = bgAlpha > 0
        val dark = Color.red(textColor) * 0.299 + Color.green(textColor) * 0.587 + Color.blue(textColor) * 0.114 < 128
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; color = textColor
            typeface = if (st.d.font == "SANS") Typeface.DEFAULT_BOLD else MarkDraw.typeface(st.d.font, true)
            // Con poco recuadro la letra lleva sombra (oscura, o clara si la letra es oscura) para leerse sobre cualquier foto.
            if (bgAlpha < 64 && st.d.shadow) setShadowLayer(size * 0.2f, 0f, size * 0.06f,
                if (dark) Color.argb(230, 255, 255, 255) else Color.argb(230, 0, 0, 0))
        }
        val pad = size * 0.5f
        val lh = size * 1.25f
        val gap = if (st.margin) size * 0.4f else 0f
        val (gx, gy) = if (st.d.printSafe) MarkDraw.edgeMargins(2, w.toInt(), h.toInt(), size) else gap to gap
        // Logo: 1,8 / 2,6 / 3,6 renglones de alto; máximo un cuarto (o un tercio, si es grande) del ancho de la foto.
        val logo = st.logo?.takeIf { it.width > 0 && it.height > 0 }
        var logoH = 0f
        var logoW = 0f
        if (logo != null) {
            logoH = size * when (st.logoSize) { "S" -> 1.8f; "L" -> 3.6f; else -> 2.6f }
            logoW = logoH * logo.width / logo.height
            val maxW = w * (if (st.logoSize == "L") 0.33f else 0.25f)
            if (logoW > maxW) { logoW = maxW; logoH = logoW * logo.height / logo.width }
        }
        val side = if (logo != null) logoW + pad else 0f
        // Minimapa (pedido 3 del dueño: lo que lleva la marca es igual en todos los estilos): del otro lado del logo, hacia
        // adentro. Sin minimapa (de fábrica) todo mide lo de siempre.
        val map = MarkDraw.mapFor(st.d, MarkLines.plain(lines))
        val mapS = if (map != null) minOf(MarkDraw.mapSide(st.d, w, h) * 0.8f, w * 0.3f) else 0f
        val mapSide = if (map != null) mapS + pad else 0f
        val maxText = maxOf(w * 0.85f - 2 * pad - side - mapSide, size * 4)
        val maxRows = ((h * 0.9f - 2 * pad + (lh - size)) / lh).toInt().coerceAtLeast(1)
        val rows = mutableListOf<String>()
        for (s in lines) {
            val wrapped = ItemShare.wrap(s, p, maxText).filter { it.isNotBlank() }
            val take = wrapped.take(3).toMutableList()
            if (wrapped.size > 3) take[2] = take[2] + " …"
            for (r in take) if (rows.size < maxRows) rows += ellipsize(r, p, maxText)
        }
        if (rows.isEmpty()) return null
        val textW = rows.maxOf { p.measureText(it) }
        val textH = lh * rows.size - (lh - size)
        val contentH = maxOf(textH, logoH, mapS)
        val bw = textW + side + mapSide + 2 * pad
        val bh = contentH + 2 * pad
        val hp = st.pos.getOrElse(1) { 'R' }
        val vp = st.pos.getOrElse(0) { 'B' }
        var left = when (hp) { 'L' -> l + gx; 'C' -> l + (w - bw) / 2f; else -> l + w - bw - gx }
        var top = when (vp) { 'T' -> t + gy; 'M' -> t + (h - bh) / 2f; else -> t + h - bh - gy }
        // Movida con el dedo en la cámara: sin salirse de la foto.
        if (st.d.ox != 0f) left = (left + st.d.ox * w).coerceIn(l, maxOf(l, l + w - bw))
        if (st.d.oy != 0f) top = (top + st.d.oy * h).coerceIn(t, maxOf(t, t + h - bh))
        val r = RectF(left, top, left + bw, top + bh)
        if (box) {
            val bg = MarkLook.box(st.bg)
            cv.drawRoundRect(r, size * 0.3f, size * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg; alpha = bgAlpha })
        }
        // Logo hacia el borde de la foto: a la izquierda, salvo en las posiciones de la derecha.
        val right = hp == 'R'
        if (logo != null) {
            val lx = if (right) r.right - pad - logoW else r.left + pad
            val ly = r.top + pad + (contentH - logoH) / 2f
            cv.drawBitmap(logo, null, RectF(lx, ly, lx + logoW, ly + logoH),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = st.logoAlpha.coerceIn(0, 100) * 255 / 100 })
        }
        if (map != null) MarkDraw.drawMap(cv, st.d, map, if (right) r.left + pad else r.right - pad - mapS,
            r.top + pad + (contentH - mapS) / 2f, mapS, size * 0.3f)
        // En el recuadro el texto va a la izquierda (como el sello de antes) o centrado; sin recuadro, hacia el borde de la foto.
        val tx0 = if (right) r.left + pad + mapSide else r.left + pad + side
        var y = r.top + pad + (contentH - textH) / 2f + size * 0.82f
        for (s in rows) {
            val sw = p.measureText(s)
            val x = when {
                hp == 'C' -> tx0 + (textW - sw) / 2f
                right && !box -> tx0 + textW - sw
                else -> tx0
            }
            cv.drawText(s, x, y, p); y += lh
        }
        return r
    }

    private fun ellipsize(s: String, p: Paint, max: Float): String =
        if (p.measureText(s) <= max) s else s.substring(0, p.breakText(s, true, max - p.measureText("…"), null).coerceAtLeast(1)).trimEnd() + "…"
}
