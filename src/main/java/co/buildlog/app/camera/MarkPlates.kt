package co.buildlog.app.camera

import co.buildlog.app.Stamp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Plantillas de obra de BuildLog (0.17.0), además de las 7 de SelloCam: franja de obra, esquina, ficha técnica, coordenadas
 * grandes, encabezado de informe y placa de obra. Aquí solo se arma el dibujo (rectángulos, renglones, minimapa y logo, con sus
 * medidas), sin Android: así se prueba en el PC que nada se sale. Lo pinta [MarkDraw], el mismo código de la cámara, la copia
 * «-marca», el PDF, compartir y el video. Si no cabe en la foto se achica entera; si ni así, salen las primeras líneas.
 * Todo se mide en «u» = 1 % del lado corto de la foto, como las de SelloCam.
 */
object MarkPlates {
    val KEYS = listOf("STRIP", "CORNER", "SHEET", "COORD", "HEADER", "PLATE")
    /** Las que llevan el logo adentro (en las demás va en una esquina de la foto, «Lugar del logo»). */
    fun ownLogo(tpl: String) = tpl == "STRIP" || tpl == "SHEET" || tpl == "HEADER"
    /** Las que van de lado a lado de la foto. */
    fun full(tpl: String) = tpl == "STRIP" || tpl == "HEADER"

    /** De lo alto del renglón a la línea base, y alto del renglón, en tamaños de letra. */
    const val ASC = 0.93f
    const val LH = 1.18f

    /** Cómo se mide un texto: en el teléfono con Paint; en el PC con una regla de prueba. */
    fun interface Meter { fun width(text: String, size: Float, bold: Boolean, mono: Boolean): Float }

    sealed class Op
    /** Rectángulo lleno; [topOnly]: solo las esquinas de arriba redondeadas. */
    class Fill(val x: Float, val y: Float, val w: Float, val h: Float, val color: Int, val r: Float = 0f, val topOnly: Boolean = false) : Op()
    /** Borde de un rectángulo, con el trazo centrado en él. */
    class Ring(val x: Float, val y: Float, val w: Float, val h: Float, val color: Int, val stroke: Float, val r: Float = 0f) : Op()
    class Dot(val cx: Float, val cy: Float, val r: Float, val color: Int) : Op()
    /** Un renglón; [y] = lo alto del renglón. */
    class Txt(val text: String, val x: Float, val y: Float, val size: Float, val bold: Boolean, val color: Int,
              val mono: Boolean = false, val shadow: Boolean = true) : Op()
    class Map(val x: Float, val y: Float, val side: Float, val round: Boolean = false) : Op()
    class Logo(val x: Float, val y: Float, val w: Float, val h: Float) : Op()

    /** El bloque armado: su tamaño y lo que se pinta, desde su esquina de arriba a la izquierda. */
    class Plate(val w: Float, val h: Float, val full: Boolean, val ops: List<Op>)

    /** Lo que se lee de las opciones para armarla; [maxW] y [maxH]: lo que puede ocupar en la foto (sin los márgenes). */
    class Spec(val tpl: String, val w: Int, val h: Int, val t: Float, val text: Int, val bg: Int, val bgOpacity: Int, val accent: Int,
               val hAlign: Int, val vAlign: Int, val mapSide: Float, val logoW: Int, val logoH: Int, val logoPct: Int,
               val maxW: Float, val maxH: Float) {
        val u = min(w, h) / 100f
    }

    /** [Spec] de una foto de [w] × [h] con las opciones [st]; [hasMap]: hay minimapa; [logoW] × [logoH]: el logo (0 = sin logo). */
    fun spec(st: Stamp.Style, w: Int, h: Int, hasMap: Boolean, logoW: Int = 0, logoH: Int = 0): Spec {
        val d = st.d
        val u = min(w, h) / 100f
        val t = MarkDraw.BASE_TEXT_U * u * MarkLook.scale(st.size) / 100f
        val (hh, vv) = MarkLook.hv(st.pos)
        val edge = when { d.printSafe -> 2; st.margin -> 1; else -> 0 }
        val (mx, my) = MarkDraw.edgeMargins(edge, w, h, t)
        val f = full(d.tpl)
        val logo = ownLogo(d.tpl) && logoW > 0 && logoH > 0
        return Spec(d.tpl, w, h, t, MarkLook.text(st.color), MarkLook.box(st.bg), st.bgAlpha.coerceIn(0, 100), d.accent or OPAQUE, hh, vv,
            if (hasMap) MarkDraw.MAP_U * u * d.mapSize.coerceIn(40, 200) / 100f else 0f, if (logo) logoW else 0, if (logo) logoH else 0,
            MarkLook.logoPct(st.logoSize), if (f) w.toFloat() else max(0f, w - 2 * mx), if (f) h.toFloat() else max(0f, h - 2 * my))
    }

    /** Arma la plantilla [Spec.tpl] con las líneas [ml]; se achica (y si no basta, deja las primeras líneas) hasta que quepa. */
    fun layout(s: Spec, ml: MarkLines, m: Meter): Plate {
        var rows = ml.rows
        var k = 1f
        while (true) {
            val p = build(B(s, m, k, rows.size), rows, ml)
            if (p.h <= s.maxH + 0.5f && p.w <= s.maxW + 0.5f) return p
            when {
                k > 0.5f -> k = max(0.5f, k * min(0.92f, if (p.h > 0f) s.maxH / p.h else 0.92f))
                rows.isNotEmpty() -> rows = rows.dropLast(1)
                else -> return p
            }
        }
    }

    private fun build(b: B, rows: List<MarkRow>, ml: MarkLines): Plate = when (b.s.tpl) {
        "STRIP" -> strip(b, rows)
        "SHEET" -> sheet(b, rows)
        "COORD" -> coord(b, rows, ml)
        "HEADER" -> header(b, rows)
        "PLATE" -> plate(b, rows)
        else -> corner(b, rows)
    }

    // 8. Franja de obra: de lado a lado; la abscisa (o el número) en un bloque de color, el proyecto grande, y a la derecha la
    // fecha y las coordenadas (en una foto angosta, todo en la columna del medio).
    private fun strip(b: B, rows: List<MarkRow>): Plate {
        val s = b.s; val u = b.u; val t = b.t
        val w = s.w.toFloat(); val p = 1.4f * u
        fun side(x: Float) = if (x > 0f) x + p else 0f
        val chip = b.take(rows, "STATION") ?: b.take(rows, "NUM")
        val labS = 0.7f * t; val valS = 1.6f * t
        var chipW = 0f; var chipLab = emptyList<String>(); var chipVal = emptyList<String>()
        if (chip != null) {
            chipW = min(0.3f * w, max(b.tw(chip.label.uppercase(), labS, true), b.tw(chip.value, valS, true)) + 2 * p)
            chipLab = b.wrap(chip.label.uppercase(), labS, true, chipW - 2 * p, 1)
            chipVal = b.wrap(chip.value, valS, true, chipW - 2 * p, 2)
        }
        val chipH = b.hOf(chipLab, labS) + b.hOf(chipVal, valS)
        val (lgW, lgH) = b.logo(2.6f * t, 0.15f * w)
        val ms = if (s.mapSide > 0f) min(s.mapSide * 0.8f, 0.2f * w) else 0f
        fun sizeOf(r: MarkRow) = if (r.key == "DATE") t else 0.85f * t
        val free = rows.indices.filter { !b.used[it] }
        var rightI = if (w >= 120f * u) free.filter { rows[it].key == "DATE" } + free.filter { rows[it].key == "GPS" || rows[it].key == "EN" } else emptyList()
        var rw = if (rightI.isEmpty()) 0f else min(0.3f * w, rightI.maxOf { b.tw(rows[it].text, sizeOf(rows[it]), rows[it].key == "DATE") })
        fun midWidth() = max(0f, w - chipW - 2 * p - side(rw) - side(ms) - side(lgW))
        if (rightI.isNotEmpty() && midWidth() < 0.3f * w) { rightI = emptyList(); rw = 0f }
        val midW = midWidth()
        rightI.forEach { b.used[it] = true }
        val right = rightI.map { val r = rows[it]; Piece(b.wrap(r.text, sizeOf(r), r.key == "DATE", rw, 2), sizeOf(r), r.key == "DATE", s.text) }
        val mid = mutableListOf<Piece>()
        b.take(rows, "DATE")?.let { mid += Piece(b.wrap(it.text, t, true, midW, 2), t, true, s.text) }
        b.take(rows, "GROUP")?.let { mid += Piece(b.wrap(it.value, 1.25f * t, true, midW, 2), 1.25f * t, true, s.text) }
        val rest = b.rest(rows)
        if (rest.isNotEmpty()) mid += Piece(b.wrap(rest.joinToString("  ·  ") { it.text }, 0.85f * t, false, midW, max(3, rest.size)), 0.85f * t, false, s.text)
        val midH = stackH(mid); val rightH = stackH(right)
        val bh = maxOf(chipH, midH, rightH, ms, lgH) + 2 * p
        b.fill(0f, 0f, w, bh, alpha(s.bg, max(s.bgOpacity, 45)))
        val line = 0.35f * u
        if (s.vAlign == 0) b.fill(0f, bh - line, w, line, s.accent) else b.fill(0f, 0f, w, line, s.accent)
        if (chip != null) {
            b.fill(0f, 0f, chipW, bh, s.accent)
            var y = (bh - chipH) / 2f
            y += b.put(chipLab, p, y, chipW - 2 * p, labS, true, alpha(b.onAccent, 85), 1, shadow = false)
            b.put(chipVal, p, y, chipW - 2 * p, valS, true, b.onAccent, 1, shadow = false)
        }
        b.stack(mid, chipW + p, (bh - midH) / 2f, midW, 0)
        var x = w - p
        if (lgW > 0f) { x -= lgW; b.ops += Logo(x, (bh - lgH) / 2f, lgW, lgH); x -= p }
        if (ms > 0f) { x -= ms; b.ops += Map(x, (bh - ms) / 2f, ms); x -= p }
        if (rw > 0f) { x -= rw; b.stack(right, x, (bh - rightH) / 2f, rw, 2) }
        return Plate(w, bh, true, b.ops)
    }

    // 9. Esquina: compacta, con dos escuadras de color (la de la esquina de la foto y la opuesta); la fecha en negrilla y lo
    // demás debajo, alineado hacia el borde; el minimapa redondo hacia adentro.
    private fun corner(b: B, rows: List<MarkRow>): Plate {
        val s = b.s; val u = b.u; val t = b.t; val p = 1.2f * u
        val ms = if (s.mapSide > 0f) min(3.4f * t, s.mapSide) else 0f
        val maxW = min(s.maxW, max(0.46f * s.w, 44f * u))
        val textMax = max(0f, maxW - 2 * p - (if (ms > 0f) ms + p else 0f))
        val items = rows.map { r -> val big = r.key == "DATE"; val sz = if (big) t else 0.85f * t; Piece(b.wrap(r.text, sz, big, textMax, 2), sz, big, s.text) }
        val cw = items.maxOfOrNull { b.widest(it) } ?: 0f
        val ch = stackH(items)
        val bw = 2 * p + cw + (if (ms > 0f) ms + p else 0f)
        val bh = 2 * p + max(ch, ms)
        b.fill(0f, 0f, bw, bh, alpha(s.bg, max(s.bgOpacity, 35)))
        val arm = minOf(4f * u, bw / 3f, bh / 2f); val th = 0.55f * u
        fun bracket(r: Boolean, btm: Boolean) {
            b.fill(if (r) bw - arm else 0f, if (btm) bh - th else 0f, arm, th, s.accent)
            b.fill(if (r) bw - th else 0f, if (btm) bh - arm else 0f, th, arm, s.accent)
        }
        val r = s.hAlign == 2; val btm = s.vAlign == 2
        bracket(r, btm); bracket(!r, !btm)
        val tx = if (s.hAlign == 0 || ms == 0f) p else p + ms + p
        b.stack(items, tx, (bh - ch) / 2f, cw, s.hAlign)
        if (ms > 0f) b.ops += Map(if (s.hAlign == 0) bw - p - ms else p, (bh - ms) / 2f, ms, round = true)
        return Plate(bw, bh, false, b.ops)
    }

    // 10. Ficha técnica: encabezado de color con el logo, el proyecto, el informe y el número; debajo una tabla de rótulo y
    // valor con sus rayas, y el minimapa en su propia columna.
    private fun sheet(b: B, rows: List<MarkRow>): Plate {
        val s = b.s; val u = b.u; val t = b.t
        val bw = min(s.maxW, 92f * u); val p = 1.2f * u; val cp = 0.8f * u
        fun side(x: Float) = if (x > 0f) x + p else 0f
        val group = b.take(rows, "GROUP"); val rep = b.take(rows, "REPORT"); val num = b.take(rows, "NUM")
        val (lgW, lgH) = b.logo(2.4f * t, 0.28f * bw)
        val numS = 0.95f * t
        val numW = if (num == null) 0f else min(b.tw(num.value, numS, true) + 2 * cp, 0.3f * bw)
        val numL = if (num == null) emptyList() else b.wrap(num.value, numS, true, numW - 2 * cp, 1)
        val numH = if (num == null) 0f else b.hOf(numL, numS) + cp
        val titleW = max(0f, bw - 2 * p - side(lgW) - side(numW))
        val titleS = 1.1f * t; val subS = 0.8f * t
        val title = b.wrap((group?.value ?: "Ficha fotográfica").uppercase(), titleS, true, titleW, 2)
        val sub = if (rep == null) emptyList() else b.wrap(rep.value, subS, false, titleW, 2)
        val titleH = b.hOf(title, titleS) + b.hOf(sub, subS)
        val headH = maxOf(titleH, lgH, numH) + 2 * p
        val trows = b.rest(rows)
        val ms = if (s.mapSide > 0f) min(s.mapSide * 0.85f, bw * 0.3f) else 0f
        val mapCol = if (ms > 0f) ms + 2 * cp else 0f
        val labS = 0.68f * t; val valS = 0.9f * t
        val labels = trows.map { it.label.uppercase() }
        val labMax = labels.maxOfOrNull { b.tw(it, labS, true) } ?: 0f
        val labW = if (labMax <= 0f) 0f else min(labMax, 0.3f * bw) + 2 * cp
        val valW = max(0f, bw - labW - mapCol - 2 * cp)
        class R(val lab: List<String>, val v: List<String>, val h: Float)
        val rs = trows.mapIndexed { i, r ->
            val l = if (labW > 0f) b.wrap(labels[i], labS, true, labW - 2 * cp, 2) else emptyList()
            val v = b.wrap(r.value, valS, false, valW, 3)
            R(l, v, max(b.hOf(l, labS), b.hOf(v, valS)) + 2 * cp)
        }
        val tableH = max(rs.sumOf { it.h.toDouble() }.toFloat(), if (ms > 0f) ms + 2 * cp else 0f)
        val bh = headH + tableH
        val r = 0.8f * u
        b.fill(0f, 0f, bw, bh, alpha(s.bg, max(s.bgOpacity, 75)), r)
        b.ops += Fill(0f, 0f, bw, headH, s.accent, r, topOnly = tableH > 0f)
        var x = p
        if (lgW > 0f) { b.ops += Logo(x, (headH - lgH) / 2f, lgW, lgH); x += lgW + p }
        var y = (headH - titleH) / 2f
        y += b.put(title, x, y, titleW, titleS, true, b.onAccent, shadow = false)
        b.put(sub, x, y, titleW, subS, false, alpha(b.onAccent, 85), shadow = false)
        if (num != null) {
            val nx = bw - p - numW; val ny = (headH - numH) / 2f
            b.fill(nx, ny, numW, numH, b.onAccent, 0.5f * u)
            b.put(numL, nx + cp, ny + cp / 2f, numW - 2 * cp, numS, true, s.accent, 1, shadow = false)
        }
        y = headH
        val rule = 0.12f * u; val ruleC = alpha(s.text, 30)
        rs.forEachIndexed { i, row ->
            if (i > 0) b.fill(0f, y, bw - mapCol, rule, ruleC)
            b.put(row.lab, cp, y + cp, labW - 2 * cp, labS, true, b.labelOnBg)
            b.put(row.v, labW + cp, y + cp, valW, valS, false, s.text)
            y += row.h
        }
        if (labW > 0f && rs.isNotEmpty()) b.fill(labW, headH, rule, tableH, ruleC)
        if (ms > 0f) {
            if (rs.isNotEmpty()) b.fill(bw - mapCol, headH, rule, tableH, ruleC)
            b.ops += Map(bw - cp - ms, headH + cp, ms)
        }
        val st = 0.3f * u
        b.ops += Ring(st / 2f, st / 2f, bw - st, bh - st, s.accent, st, r)
        return Plate(bw, bh, false, b.ops)
    }

    private val EN_RE = Regex("""^E (\S+) N (\S+)(?: \((.+)\))?$""")
    private val DEC_RE = Regex("""^(-?\d+(?:\.\d+)?), (-?\d+(?:\.\d+)?)(.*)$""")
    private val DMS_RE = Regex("""^(\S+[NS]) (\S+[EO])(.*)$""")

    /** «4880123.45» → «4 880 123.45» (se lee mejor en grande); lo que no es número queda igual. */
    fun group3(x: String): String {
        val m = Regex("""^(-?)(\d+)(\.\d+)?$""").find(x) ?: return x
        val (sign, int, frac) = m.destructured
        return sign + int.reversed().chunked(3).joinToString(" ").reversed() + frac
    }

    // 11. Coordenadas grandes: Este y Norte (o latitud y longitud) en números grandes con su rótulo de color; arriba el
    // sistema, al lado el minimapa y debajo lo demás. Sin coordenadas, la hora grande.
    private fun coord(b: B, rows: List<MarkRow>, ml: MarkLines): Plate {
        val s = b.s; val u = b.u; val t = b.t; val p = 1.6f * u
        val maxW = min(s.maxW, max(0.62f * s.w, 95f * u))
        var head = ""
        var pairs = emptyList<Pair<String, String>>()
        val ei = rows.indexOfFirst { it.key == "EN" }; val gi = rows.indexOfFirst { it.key == "GPS" }
        val em = if (ei >= 0) EN_RE.find(rows[ei].value) else null
        if (em != null) {
            b.used[ei] = true
            pairs = listOf("E" to group3(em.groupValues[1]), "N" to group3(em.groupValues[2]))
            head = "Este / Norte · " + em.groupValues[3].ifEmpty { "MAGNA-SIRGAS" }
        } else if (gi >= 0) {
            val m = DEC_RE.find(rows[gi].value) ?: DMS_RE.find(rows[gi].value)
            if (m != null) {
                b.used[gi] = true
                pairs = listOf("LAT" to m.groupValues[1], "LON" to m.groupValues[2])
                head = "Coordenadas GPS" + m.groupValues[3].trim().let { if (it.isEmpty()) "" else " · $it" }
            }
        }
        var single: String? = null
        if (pairs.isEmpty()) {
            val di = rows.indexOfFirst { it.key == "DATE" }
            if (di >= 0 && ml.time != null) { b.used[di] = true; single = ml.time; head = listOfNotNull(ml.weekday, ml.date, ml.zone).joinToString(" ") }
            else if (rows.isNotEmpty()) { b.used[0] = true; single = rows[0].value; head = rows[0].label }
        }
        val ms = if (s.mapSide > 0f) min(s.mapSide * 0.7f, 0.4f * maxW) else 0f
        val avail = max(0f, maxW - 2 * p - (if (ms > 0f) ms + p else 0f))
        val gap = 0.6f * u
        var bs = 2.1f * t
        if (pairs.isNotEmpty()) {
            val w0 = pairs.maxOf { b.tw(it.first, 0.6f * bs, true) } + gap + pairs.maxOf { b.tw(it.second, bs, true, true) }
            if (w0 > avail) bs *= avail / w0 * 0.98f
        }
        val labS = 0.6f * bs
        val labW = if (pairs.isEmpty()) 0f else pairs.maxOf { b.tw(it.first, labS, true) }
        val singleL = single?.let { b.wrap(it, bs, true, avail, 2, true) } ?: emptyList()
        val bigH = if (pairs.isNotEmpty()) pairs.size * bs * LH else b.hOf(singleL, bs)
        val bigW = if (pairs.isNotEmpty()) labW + gap + pairs.maxOf { b.tw(it.second, bs, true, true) } else b.widest(singleL, bs, true, true)
        val headS = 0.75f * t
        val headL = b.wrap(head, headS, true, maxW - 2 * p, 2)
        val restS = 0.85f * t
        val rest = b.rest(rows).map { r -> Piece(b.wrap(r.text, restS, r.key == "DATE", maxW - 2 * p, 2), restS, r.key == "DATE", s.text) }
        val restH = stackH(rest)
        val headH = b.hOf(headL, headS)
        val headGap = if (headH > 0f) 0.4f * u else 0f
        val midH = max(bigH, ms)
        val div = 0.25f * u; val dgap = 0.8f * u
        val bw = 2 * p + maxOf(b.widest(headL, headS, true), bigW + (if (ms > 0f) ms + p else 0f), rest.maxOfOrNull { b.widest(it) } ?: 0f)
        val bh = 2 * p + headH + headGap + midH + (if (rest.isNotEmpty()) 2 * dgap + div + restH else 0f)
        b.fill(0f, 0f, bw, bh, alpha(s.bg, max(s.bgOpacity, 45)), 1.2f * u)
        var y = p
        y += b.put(headL, p, y, bw - 2 * p, headS, true, b.labelOnBg) + headGap
        val by = y + (midH - bigH) / 2f
        if (pairs.isNotEmpty()) pairs.forEachIndexed { i, (l, v) ->
            val ly = by + i * bs * LH
            b.ops += Txt(l, p, ly + (bs - labS) * ASC, labS, true, b.labelOnBg)
            b.ops += Txt(v, p + labW + gap, ly, bs, true, s.text, mono = true)
        } else b.put(singleL, p, by, bigW, bs, true, s.text, mono = true)
        if (ms > 0f) b.ops += Map(bw - p - ms, y + (midH - ms) / 2f, ms)
        y += midH
        if (rest.isNotEmpty()) {
            y += dgap; b.fill(p, y, bw - 2 * p, div, s.accent); y += div + dgap
            b.stack(rest, p, y, bw - 2 * p, 0)
        }
        return Plate(bw, bh, false, b.ops)
    }

    // 12. Encabezado de informe: de lado a lado; arriba una banda de color con el logo, el proyecto y el informe, y a la
    // derecha la fecha y el número; debajo lo demás en casillas de rótulo y valor (2 a 4 columnas) y el minimapa.
    private fun header(b: B, rows: List<MarkRow>): Plate {
        val s = b.s; val u = b.u; val t = b.t
        val w = s.w.toFloat(); val p = 1.3f * u
        fun side(x: Float) = if (x > 0f) x + p else 0f
        val group = b.take(rows, "GROUP"); val rep = b.take(rows, "REPORT"); val date = b.take(rows, "DATE"); val num = b.take(rows, "NUM")
        val (lgW, lgH) = b.logo(2.2f * t, 0.18f * w)
        val dS = 0.95f * t; val nS = 0.85f * t
        val items = listOfNotNull(date?.let { Triple(it.text, dS, true) }, num?.let { Triple(it.value, nS, false) })
        val rw = if (items.isEmpty()) 0f else min(0.4f * w, items.maxOf { b.tw(it.first, it.second, it.third) })
        val right = items.map { (x, sz, bold) -> Piece(b.wrap(x, sz, bold, rw, 2), sz, bold, b.onAccent, shadow = false) }
        val leftW = max(0f, w - 2 * p - side(lgW) - side(rw))
        val tS = 1.15f * t; val sS = 0.85f * t
        val title = b.wrap(((group ?: rep)?.value ?: "Registro fotográfico").uppercase(), tS, true, leftW, 2)
        val sub = if (group != null && rep != null) b.wrap(rep.value, sS, false, leftW, 2) else emptyList()
        val tH = b.hOf(title, tS) + b.hOf(sub, sS)
        val rH = stackH(right)
        val t1 = maxOf(tH, rH, lgH) + 2 * p
        val cells = b.rest(rows)
        val ms = if (s.mapSide > 0f) min(s.mapSide * 0.75f, 0.22f * w) else 0f
        val avail = max(0f, w - 2 * p - side(ms))
        val cols = if (cells.isEmpty()) 1 else floor(avail / (40f * u)).toInt().coerceIn(1, 4).coerceAtMost(cells.size)
        val cellW = max(0f, (avail - (cols - 1) * p) / cols)
        val labS = 0.66f * t; val vS = 0.85f * t
        class C(val l: List<String>, val v: List<String>) { val h = b.hOf(l, labS) + b.hOf(v, vS) }
        val grid = cells.map { C(b.wrap(it.label.uppercase(), labS, true, cellW, 1), b.wrap(it.value, vS, false, cellW, 2)) }.chunked(cols)
        val rowGap = 0.7f * u
        val gridH = grid.sumOf { r -> r.maxOf { it.h }.toDouble() }.toFloat() + max(0, grid.size - 1) * rowGap
        val t2 = if (cells.isEmpty() && ms == 0f) 0f else max(gridH, ms) + 2 * p
        if (t2 > 0f) b.fill(0f, t1, w, t2, alpha(s.bg, max(s.bgOpacity, 50)))
        b.fill(0f, 0f, w, t1, s.accent)
        var x = p
        if (lgW > 0f) { b.ops += Logo(x, (t1 - lgH) / 2f, lgW, lgH); x += lgW + p }
        var y = (t1 - tH) / 2f
        y += b.put(title, x, y, leftW, tS, true, b.onAccent, shadow = false)
        b.put(sub, x, y, leftW, sS, false, alpha(b.onAccent, 85), shadow = false)
        if (rw > 0f) b.stack(right, w - p - rw, (t1 - rH) / 2f, rw, 2)
        y = t1 + p
        grid.forEach { r ->
            r.forEachIndexed { j, c ->
                val cx = p + j * (cellW + p)
                val cy = y + b.put(c.l, cx, y, cellW, labS, true, b.labelOnBg)
                b.put(c.v, cx, cy, cellW, vS, false, s.text)
            }
            y += r.maxOf { it.h } + rowGap
        }
        if (ms > 0f) b.ops += Map(w - p - ms, t1 + p, ms)
        return Plate(w, t1 + t2, true, b.ops)
    }

    // 13. Placa de obra: como una placa atornillada, con marco de color y cuatro tornillos; centrada: el proyecto, una raya,
    // la abscisa grande con su rótulo, lo demás y el minimapa.
    private fun plate(b: B, rows: List<MarkRow>): Plate {
        val s = b.s; val u = b.u; val t = b.t; val p = 2.4f * u
        val maxC = max(0f, min(s.maxW, 72f * u) - 2 * p)
        val group = b.take(rows, "GROUP"); val st = b.take(rows, "STATION")
        val gS = 1.1f * t; val lS = 0.7f * t; val vS = 1.9f * t; val oS = 0.85f * t
        val g = group?.let { b.wrap(it.value.uppercase(), gS, true, maxC, 2) } ?: emptyList()
        val sl = st?.let { b.wrap(it.label.uppercase(), lS, true, maxC, 1) } ?: emptyList()
        val sv = st?.let { b.wrap(it.value, vS, true, maxC, 1) } ?: emptyList()
        val others = b.rest(rows).map { r -> Piece(b.wrap(r.text, oS, r.key == "DATE", maxC, 2), oS, r.key == "DATE", s.text) }
        val ms = if (s.mapSide > 0f) min(s.mapSide * 0.6f, maxC) else 0f
        val cw = min(maxC, maxOf(b.widest(g, gS, true), b.widest(sl, lS, true), b.widest(sv, vS, true), others.maxOfOrNull { b.widest(it) } ?: 0f, ms, 24f * u))
        val gap = 0.6f * u
        val dv = 0.3f * u; val dvGap = 0.7f * u
        val hasStation = sv.isNotEmpty()
        val afterGroup = hasStation || others.isNotEmpty() || ms > 0f
        val sections = mutableListOf<Float>()
        if (g.isNotEmpty()) sections += b.hOf(g, gS) + (if (afterGroup) dv + 2 * dvGap - gap else 0f)
        if (hasStation) sections += b.hOf(sl, lS) + b.hOf(sv, vS)
        if (others.isNotEmpty()) sections += stackH(others)
        if (ms > 0f) sections += ms
        val ch = sections.sum() + max(0, sections.size - 1) * gap
        val bw = cw + 2 * p; val bh = ch + 2 * p
        b.fill(0f, 0f, bw, bh, alpha(s.bg, max(s.bgOpacity, 60)), 2.2f * u)
        val ri = 0.9f * u; val rs = 0.45f * u
        b.ops += Ring(ri, ri, bw - 2 * ri, bh - 2 * ri, s.accent, rs, 1.6f * u)
        val si = 1.9f * u; val sr = 0.42f * u; val sc = alpha(s.text, 55)
        listOf(si to si, bw - si to si, si to bh - si, bw - si to bh - si).forEach { (cx, cy) -> b.ops += Dot(cx, cy, sr, sc) }
        var y = p
        if (g.isNotEmpty()) {
            y += b.put(g, p, y, cw, gS, true, s.text, 1)
            if (afterGroup) { y += dvGap; val dw = 0.5f * cw; b.fill(p + (cw - dw) / 2f, y, dw, dv, s.accent); y += dv + dvGap } else y += gap
        }
        if (hasStation) {
            y += b.put(sl, p, y, cw, lS, true, b.labelOnBg, 1)
            y += b.put(sv, p, y, cw, vS, true, s.text, 1) + gap
        }
        if (others.isNotEmpty()) y += b.stack(others, p, y, cw, 1) + gap
        if (ms > 0f) b.ops += Map(p + (cw - ms) / 2f, y, ms)
        return Plate(bw, bh, false, b.ops)
    }

    /** Renglones ya partidos, con su letra. */
    private class Piece(val lines: List<String>, val size: Float, val bold: Boolean, val color: Int, val mono: Boolean = false, val shadow: Boolean = true) {
        val h get() = lines.size * size * LH
    }
    private fun stackH(ps: List<Piece>) = ps.sumOf { it.h.toDouble() }.toFloat()

    /** Lo de una armada: medidas a la escala [k], lo que va saliendo y qué líneas ya se usaron. */
    private class B(val s: Spec, val m: Meter, k: Float, n: Int) {
        val u = s.u
        val t = s.t * k
        val ops = mutableListOf<Op>()
        val used = BooleanArray(n)
        /** Letra sobre el color de acento. */
        val onAccent = if (lum(s.accent) > 0.6) DARK else WHITE
        /** Rótulos: el acento si se lee sobre el recuadro; si no, la letra un poco más suave. */
        val labelOnBg = if (abs(lum(s.accent) - lum(s.bg)) > 0.35) s.accent else alpha(s.text, 75)

        fun take(rows: List<MarkRow>, key: String): MarkRow? {
            val i = rows.indices.firstOrNull { rows[it].key == key && !used[it] } ?: return null
            used[i] = true
            return rows[i]
        }
        fun rest(rows: List<MarkRow>): List<MarkRow> = rows.filterIndexed { i, _ -> !used[i] }
        fun tw(x: String, size: Float, bold: Boolean = false, mono: Boolean = false) = if (x.isEmpty()) 0f else m.width(x, size, bold, mono)
        fun widest(ls: List<String>, size: Float, bold: Boolean, mono: Boolean = false) = ls.maxOfOrNull { tw(it, size, bold, mono) } ?: 0f
        fun widest(p: Piece) = widest(p.lines, p.size, p.bold, p.mono)
        fun hOf(ls: List<String>, size: Float) = ls.size * size * LH

        /** Logo de [h0] de alto (por el tamaño elegido), sin pasar de [maxW] de ancho: (ancho, alto); (0, 0) sin logo. */
        fun logo(h0: Float, maxW: Float): Pair<Float, Float> {
            if (s.logoW <= 0 || s.logoH <= 0) return 0f to 0f
            var h = h0 * s.logoPct / 18f
            var w = h * s.logoW / s.logoH
            if (w > maxW) { w = maxW; h = w * s.logoH / s.logoW }
            return w to h
        }

        /**
         * Parte [text] en renglones de hasta [maxW]; una palabra más larga se corta; si quedan más de [maxLines], el último
         * termina en «…». Nunca parte un emoji por la mitad.
         */
        fun wrap(text: String, size: Float, bold: Boolean, maxW: Float, maxLines: Int, mono: Boolean = false): List<String> {
            val words = text.replace('\n', ' ').split(' ').filter { it.isNotEmpty() }
            if (words.isEmpty() || maxW <= 0f || maxLines <= 0) return emptyList()
            fun fits(x: String) = tw(x, size, bold, mono) <= maxW
            val out = mutableListOf<String>()
            var cur = ""
            for (word in words) {
                if (out.size > maxLines) break
                val cand = if (cur.isEmpty()) word else "$cur $word"
                if (fits(cand)) { cur = cand; continue }
                if (cur.isNotEmpty()) out += cur
                var w = word
                while (!fits(w) && w.length > 1) { val n = longest(w, ::fits); out += w.substring(0, n); w = w.substring(n) }
                cur = w
            }
            if (cur.isNotEmpty()) out += cur
            if (out.size <= maxLines) return out
            val last = out[maxLines - 1]
            val n = longest(last + "…") { x -> x.length <= last.length && fits(x.trimEnd() + "…") }
            return out.take(maxLines - 1) + ((if (fits(last + "…")) last else last.substring(0, n).trimEnd()) + "…")
        }

        /** Cuántas letras del comienzo de [w] caben (al menos 1), sin partir un par de un emoji. */
        private fun longest(w: String, fits: (String) -> Boolean): Int {
            var lo = 1; var hi = w.length - 1
            while (lo < hi) { val mid = (lo + hi + 1) / 2; if (fits(w.substring(0, mid))) lo = mid else hi = mid - 1 }
            if (lo in 1 until w.length && Character.isHighSurrogate(w[lo - 1]) && lo > 1) lo--
            return lo
        }

        fun fill(x: Float, y: Float, w: Float, h: Float, color: Int, r: Float = 0f) { ops += Fill(x, y, w, h, color, r) }

        /** Pone los renglones [ls] desde ([x], [y]) en un ancho [areaW] (0 izquierda, 1 centro, 2 derecha); devuelve el alto. */
        fun put(ls: List<String>, x: Float, y: Float, areaW: Float, size: Float, bold: Boolean, color: Int, align: Int = 0,
                mono: Boolean = false, shadow: Boolean = true): Float {
            var yy = y
            for (l in ls) {
                val lw = tw(l, size, bold, mono)
                val lx = when (align) { 1 -> x + (areaW - lw) / 2f; 2 -> x + areaW - lw; else -> x }
                ops += Txt(l, lx, yy, size, bold, color, mono, shadow)
                yy += size * LH
            }
            return yy - y
        }
        fun stack(ps: List<Piece>, x: Float, y: Float, areaW: Float, align: Int): Float {
            var yy = y
            for (p in ps) yy += put(p.lines, x, yy, areaW, p.size, p.bold, p.color, align, p.mono, p.shadow)
            return yy - y
        }
    }

    private const val OPAQUE = 0xFF000000.toInt()
    private const val DARK = 0xFF191919.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    /** [c] con [pct] % de opacidad (0xAARRGGBB). */
    fun alpha(c: Int, pct: Int) = ((pct.coerceIn(0, 100) * 255 / 100) shl 24) or (c and 0xFFFFFF)
    private fun lum(c: Int) = (0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)) / 255.0
}
