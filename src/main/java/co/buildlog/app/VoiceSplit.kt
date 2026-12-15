package co.buildlog.app

import java.text.Normalizer
import java.util.Locale

/**
 * «Dictado repartido» (prueba): lo dictado en un texto del informe se parte en frases y cada una va a la parte del informe que le
 * corresponde. Sin IA y sin red, solo con palabras:
 * - las filas de las tablas del informe («Oficiales», «Excavación», «Casco»…) y los campos «Etiqueta:» de sus textos;
 * - los temas: personal, avance, equipo, SST y clima, con sus palabras («oficiales», «fundida», «volqueta», «arnés», «lluvia»…),
 *   que llevan a la parte con ese título.
 * Lo que no encaja se queda en el texto abierto, que además gana si es del mismo tema. Nada se guarda sin que el usuario lo vea
 * y lo acepte (ui/VoiceSplitUi.kt). Se apaga en Configuración › Dictado por voz. Para quitarlo: este archivo, VoiceSplitUi.kt y
 * el parámetro onDictated de TextBox.
 */
object VoiceSplit {
    /** Una parte del informe que puede recibir frases: un texto (que no es sección de fotos) o una tabla (JSON en [body]). */
    data class Part(val id: Long, val type: String, val title: String, val body: String)

    /** Una frase y la parte a la que va ([to]: su id; el del texto abierto = se queda ahí). */
    data class Piece(val text: String, val to: Long)

    /** Las partes del informe [reportId] que reciben frases, en su orden. [here]: el texto abierto, con lo que tiene ahora. */
    fun parts(items: List<ItemE>, reportId: Long, here: Part): List<Part> =
        items.filter { it.reportId == reportId && it.id != here.id && (it.type == "table" || (it.type == "text" && it.layout.isEmpty())) }
            .sortedBy { it.position }.map { Part(it.id, it.type, it.title, it.body) } + here

    // ---------- frases ----------

    private val CONNECTORS = listOf("y además", "además", "y también", "también", "por otro lado", "por otra parte", "asimismo",
        "igualmente", "por último", "finalmente")
    private val CUT = Regex("(?iu)\\s*,?\\s*\\b(" + CONNECTORS.joinToString("|") { Regex.escape(it) } + ")\\b\\s*,?\\s*")

    /** Las frases de lo dictado: se corta en los puntos y antes de «además», «también», «por otro lado»… (que se quitan). */
    fun sentences(said: String): List<String> = said.split(Regex("[.;!?\\n]+"))
        .flatMap { CUT.split(it.trim()) }.map { it.trim(' ', ',') }.filter { it.isNotBlank() }

    // ---------- palabras ----------

    private val MARKS = Regex("\\p{Mn}+")
    /** Sin tildes ni mayúsculas («Señalización» → «senalizacion»). */
    fun norm(s: String): String = MARKS.replace(Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")

    private val TOKEN = Regex("""\d+(?:[.,]\d+)?|[a-z]+|%""")
    fun tokens(s: String): List<String> = TOKEN.findAll(norm(s)).map { it.value }.toList()

    /** Palabras que no sirven para reconocer una fila, un campo o un título (salen en casi todo). */
    private val VAGUE = setOf("trabajo", "trabajos", "obra", "obras", "plan", "manejo", "general", "generales", "otros", "otro", "total",
        "elementos", "elemento", "datos", "social", "para", "como", "esta", "este", "sobre", "entre", "desde", "hasta", "cada",
        "personal", "seguridad", "proteccion", "equipo", "equipos")

    /** Raíz simple: «oficiales» → «oficial», «volquetas» → «volqueta». */
    private fun stem(w: String) = when {
        w.length > 5 && w.endsWith("es") && w[w.length - 3] !in "aeiou" -> w.dropLast(2)
        w.length > 3 && w.endsWith("s") -> w.dropLast(1)
        else -> w
    }

    /** La misma palabra: igual raíz, o una empieza con la otra si tiene 5 letras o más («retro» y «retroexcavadora»). */
    private fun same(a: String, b: String): Boolean {
        val x = stem(a); val y = stem(b)
        return x == y || (minOf(x.length, y.length) >= 5 && (x.startsWith(y) || y.startsWith(x)))
    }

    /** Palabras de un nombre que sirven para reconocerlo (4 letras o más, no vagas). */
    private fun keyWords(name: String) = tokens(name).filter { it.length >= 4 && it !in VAGUE && it.any(Char::isLetter) }

    /** Posición en [t] de la primera palabra de [name] que aparece; null si ninguna. */
    private fun hit(name: String, t: List<String>): Int? {
        val ks = keyWords(name)
        return t.indices.firstOrNull { i -> ks.any { same(it, t[i]) } }
    }

    // ---------- temas ----------

    enum class Topic { PERSONAL, AVANCE, EQUIPO, SST, CLIMA }

    private val TOPIC_WORDS = mapOf(
        Topic.PERSONAL to listOf("oficial", "ayudante", "maestro", "cuadrilla", "obrero", "trabajador", "ingeniero", "residente",
            "inspector", "operario", "operador", "topograf", "celador", "paletero", "auxiliar", "personal"),
        Topic.AVANCE to listOf("excav", "fundi", "vacia", "vacio", "concret", "rellen", "compact", "metro", "avance", "avanz", "instal",
            "armad", "formalet", "demol", "paviment", "asfalt", "tuberia", "zanja", "placa", "column", "viga", "muro", "subbase",
            "sardinel", "cuneta", "losa", "acero", "ejecut", "termin"),
        Topic.EQUIPO to listOf("retro", "volqueta", "vibrador", "vibrocompact", "compactador", "mezcladora", "motonivel", "bulldozer",
            "buldozer", "grua", "minicargador", "cargador", "maquina", "carrotanque", "rodillo", "canguro", "equipo"),
        Topic.SST to listOf("casco", "arnes", "senal", "epp", "bota", "guante", "gafa", "chaleco", "sst", "seguridad", "accidente",
            "incidente", "botiquin", "extintor", "baranda", "andamio", "altura", "charla", "induccion", "cerramiento", "polisombra",
            "lesion", "furat", "eslinga"),
        Topic.CLIMA to listOf("lluvia", "llovi", "llueve", "lloviendo", "llovizna", "sol", "soleado", "nublado", "clima", "aguacero",
            "tormenta", "viento", "granizo", "calor"))

    private val TOPIC_TITLES = mapOf(
        Topic.PERSONAL to listOf("personal", "recurso", "mano de obra", "cuadrilla"),
        Topic.AVANCE to listOf("avance", "actividad", "ejecutad", "cantidades"),
        Topic.EQUIPO to listOf("equipo", "maquinaria"),
        Topic.SST to listOf("sst", "seguridad", "epp", "salud"),
        Topic.CLIMA to listOf("clima", "meteorolog"))

    /** Palabra corta: igual; larga: que empiece así («llovió» → «llovi»). */
    private fun isWord(key: String, w: String) = if (key.length <= 3) w == key else w.startsWith(key)

    /** El tema de la frase (el de más palabras; null si ninguno). Un porcentaje cuenta como avance. */
    fun topic(t: List<String>): Topic? {
        val score = Topic.entries.associateWith { tp -> t.count { w -> TOPIC_WORDS.getValue(tp).any { isWord(it, w) } } }.toMutableMap()
        if ("%" in t || t.windowed(2).any { it == listOf("por", "ciento") }) score[Topic.AVANCE] = score.getValue(Topic.AVANCE) + 1
        return score.filter { it.value > 0 }.maxByOrNull { it.value }?.key
    }

    /** Los temas de un título («Personal y equipo en obra» → personal y equipo; «Protección personal (EPP)» → SST). */
    fun titleTopics(title: String): Set<Topic> {
        val n = norm(title).replace("proteccion personal", "epp")
        return Topic.entries.filter { tp -> TOPIC_TITLES.getValue(tp).any { it in n } }.toSet()
    }

    // ---------- números ----------

    /** Un número dicho: su valor, dónde está, si es porcentaje y su unidad («m³», «m»…). */
    data class Num(val value: Double, val at: Int, val percent: Boolean, val unit: String, val loose: Boolean)

    private val UNITS = mapOf("cero" to 0, "un" to 1, "uno" to 1, "una" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5,
        "seis" to 6, "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10, "once" to 11, "doce" to 12, "trece" to 13, "catorce" to 14,
        "quince" to 15, "dieciseis" to 16, "diecisiete" to 17, "dieciocho" to 18, "diecinueve" to 19, "veinte" to 20, "veintiun" to 21,
        "veintiuno" to 21, "veintiuna" to 21, "veintidos" to 22, "veintitres" to 23, "veinticuatro" to 24, "veinticinco" to 25,
        "veintiseis" to 26, "veintisiete" to 27, "veintiocho" to 28, "veintinueve" to 29)
    private val TENS = mapOf("treinta" to 30, "cuarenta" to 40, "cincuenta" to 50, "sesenta" to 60, "setenta" to 70, "ochenta" to 80,
        "noventa" to 90)
    private val HUNDREDS = mapOf("cien" to 100, "ciento" to 100, "doscientos" to 200, "doscientas" to 200, "trescientos" to 300,
        "trescientas" to 300, "cuatrocientos" to 400, "cuatrocientas" to 400, "quinientos" to 500, "quinientas" to 500,
        "seiscientos" to 600, "seiscientas" to 600, "setecientos" to 700, "setecientas" to 700, "ochocientos" to 800,
        "ochocientas" to 800, "novecientos" to 900, "novecientas" to 900)

    /** Los números de la frase, en cifras («40», «12,5») o en palabras («treinta y dos», «dos y medio»). */
    fun numbers(t: List<String>): List<Num> {
        val out = ArrayList<Num>()
        var i = 0
        while (i < t.size) {
            val start = i
            var v: Double? = null
            if (t[i][0].isDigit()) {
                v = t[i].let { if (Regex("""\d{1,3}\.\d{3}""").matches(it)) it.replace(".", "") else it.replace(',', '.') }.toDoubleOrNull()
                i++
            } else {
                var n = 0; var any = false
                HUNDREDS[t[i]]?.let { n += it; any = true; i++ }
                if (i < t.size && TENS[t[i]] != null) {
                    n += TENS.getValue(t[i]); any = true; i++
                    if (i + 1 < t.size && t[i] == "y" && (UNITS[t[i + 1]] ?: 0) in 1..9) { n += UNITS.getValue(t[i + 1]); i += 2 }
                } else if (i < t.size && UNITS[t[i]] != null) { n += UNITS.getValue(t[i]); any = true; i++ }
                if (any) v = n.toDouble()
            }
            if (v == null) { i++; continue }
            if (i + 1 < t.size && t[i] == "y" && (t[i + 1] == "medio" || t[i + 1] == "media")) { v += 0.5; i += 2 }
            var percent = false; var unit = ""
            when {
                i < t.size && t[i] == "%" -> { percent = true; i++ }
                i + 1 < t.size && t[i] == "por" && t[i + 1] == "ciento" -> { percent = true; i += 2 }
                i + 1 < t.size && t[i] == "metros" && t[i + 1].startsWith("cubic") -> { unit = "m³"; i += 2 }
                i + 1 < t.size && t[i] == "metros" && t[i + 1].startsWith("cuadrad") -> { unit = "m²"; i += 2 }
                i + 1 < t.size && t[i] == "m" && t[i + 1] == "3" -> { unit = "m³"; i += 2 }
                i + 1 < t.size && t[i] == "m" && t[i + 1] == "2" -> { unit = "m²"; i += 2 }
                i < t.size && (t[i] == "metros" || t[i] == "metro" || t[i] == "ml") -> { unit = "m"; i++ }
                i < t.size && t[i].startsWith("kilometro") -> { unit = "km"; i++ }
                i < t.size && t[i].startsWith("tonelada") -> { unit = "t"; i++ }
                i < t.size && t[i] == "viajes" -> { unit = "viajes"; i++ }
            }
            // «un», «una»: casi siempre artículo; solo cuentan pegados a lo que cuentan («una volqueta»).
            out += Num(v, start, percent, unit, loose = t[start] in setOf("un", "una", "uno"))
        }
        return out
    }

    /** El número escrito como en las tablas de la app: sin decimales si es entero, con coma si no. */
    fun format(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else v.toString().replace('.', ',')

    // ---------- a dónde va cada frase ----------

    /** Campos «Etiqueta: valor» de un texto, con su línea. */
    private val FIELD = Regex("""^(\s*)([^:\n]{1,40}):(.*)$""")

    private data class Field(val line: Int, val label: String, val value: String)
    private fun fields(body: String) = body.lines().mapIndexedNotNull { k, l -> FIELD.matchEntire(l)?.let { Field(k, it.groupValues[2].trim(), it.groupValues[3].trim()) } }

    /** Campos que son del tema y nada más («Clima:», «Personal:»); «Charla de seguridad:» no es «de SST» para esto. */
    private val TOPIC_FIELDS = mapOf(Topic.CLIMA to setOf("clima", "tiempo", "estado del tiempo", "condiciones climaticas"),
        Topic.PERSONAL to setOf("personal", "personal en obra", "mano de obra"), Topic.EQUIPO to setOf("equipo", "equipos", "maquinaria"),
        Topic.AVANCE to setOf("avance", "avance de obra"), Topic.SST to setOf("sst", "epp"))
    private fun topicField(label: String, tp: Topic?) = tp != null && norm(label).trim() in TOPIC_FIELDS.getValue(tp)

    /**
     * Qué tan bien le queda la frase a una parte (0 = nada): filas o campos que nombra (2 cada uno), título (1) y tema (1). Una
     * tabla que ya le queda y tiene columna de cantidad o porcentaje suma 1 si la frase trae un número.
     */
    private fun score(p: Part, t: List<String>, tp: Topic?): Int {
        var s = 0
        val tbl = if (p.type == "table") TableData.parse(p.body) else null
        if (tbl != null) s += 2 * tbl.rows.count { r -> r.firstOrNull()?.let { hit(it, t) } != null }
        else s += 2 * fields(p.body).count { f -> hit(f.label, t) != null || topicField(f.label, tp) }
        if (hit(p.title, t) != null) s++
        if (tp != null && tp in titleTopics(p.title)) s++
        if (s > 0 && tbl != null && tbl.cols.any { Steps.kind(it) != null } && numbers(t).any { !it.loose }) s++
        return s
    }

    /**
     * La parte a la que va una frase: la que más le queda ([score]); el texto abierto gana los empates y se queda con lo que no
     * le queda a ninguna. [parts] trae también el texto abierto ([here]).
     */
    fun guess(sentence: String, parts: List<Part>, here: Long): Long {
        val t = tokens(sentence)
        val tp = topic(t)
        val mine = parts.firstOrNull { it.id == here }?.let { score(it, t, tp) } ?: 0
        val best = parts.filter { it.id != here }.map { it to score(it, t, tp) }.maxByOrNull { it.second } ?: return here
        return if (best.second > mine) best.first.id else here
    }

    /** Lo dictado repartido en frases, con su parte. */
    fun plan(said: String, parts: List<Part>, here: Long): List<Piece> = sentences(said).map { Piece(it, guess(it, parts, here)) }

    // ---------- aplicar ----------

    /** El resultado: el texto abierto ([here]), los demás cuerpos que cambian (id → cuerpo) y qué se hizo con cada frase. */
    data class Applied(val here: String, val bodies: Map<Long, String>, val notes: List<String>)

    /**
     * Aplica las frases en orden. [hereBody]: lo que tiene ahora el texto abierto. Lo que va a una tabla llena las filas que nombra
     * (la cantidad, el porcentaje o la observación) o agrega una fila; lo que va a otro texto llena su campo «Etiqueta:» o un
     * renglón vacío («2.», «-»), o va al final. Si una tabla ya está llena (máximo de filas), la frase se queda en el texto abierto.
     */
    fun apply(pieces: List<Piece>, parts: List<Part>, here: Long, hereBody: String): Applied {
        val bodies = LinkedHashMap<Long, String>()
        var mine = hereBody
        val notes = pieces.map { pc ->
            val p = parts.firstOrNull { it.id == pc.to && it.id != here }
            val body = p?.let { bodies[it.id] ?: it.body }
            val done = when (p?.type) {
                "table" -> fillTable(TableData.parse(body!!), pc.text)?.let { (nt, note) -> bodies[p.id] = nt.json(); note }
                "text" -> fillText(body!!, pc.text).let { (nb, note) -> bodies[p.id] = Limits.cut(nb, Limits.BODY); note }
                else -> null
            }
            if (done == null) { mine = Limits.cut(join(mine, pc.text), Limits.BODY); "Aquí, al final" }
            else "«${p!!.title.ifBlank { "Sin título" }}»: $done"
        }
        return Applied(mine, bodies, notes)
    }

    /** Lo dictado al final de un texto: con espacio, y con mayúscula si empieza el texto o una oración (como el dictado normal). */
    fun join(current: String, said: String): String {
        val s = said.trim()
        val base = current.trimEnd()
        val cap = base.isEmpty() || base.last() in ".!?\n:"
        val add = if (cap) s.replaceFirstChar { it.uppercase() } else s
        return if (base.isEmpty()) add else if (current.endsWith("\n")) current + add else "$base $add"
    }

    private fun cap(s: String) = s.trim().replaceFirstChar { it.uppercase() }

    /** La tabla con la frase puesta y qué se hizo; null si no cabe (máximo de filas). */
    fun fillTable(tbl: TableData, sentence: String): Pair<TableData, String>? {
        val t = tokens(sentence)
        val nums = numbers(t).toMutableList()
        val kinds = tbl.cols.map { Steps.kind(it) }
        val obs = tbl.cols.indexOfFirst { norm(it).startsWith("observ") }
        val unitCol = tbl.cols.indexOfFirst { norm(it).startsWith("unidad") }
        val wantsTotal = t.any { it.startsWith("acumulad") }
        fun column(n: Num): Int {
            val pct = kinds.indexOf(Steps.Kind.PERCENT)
            val counts = kinds.indices.filter { kinds[it] == Steps.Kind.COUNT }
            val total = counts.firstOrNull { norm(tbl.cols[it]).contains("acumulad") }
            return when {
                n.percent && pct >= 0 -> pct
                wantsTotal && total != null -> total
                else -> counts.firstOrNull { it != total } ?: total ?: if (pct >= 0 && !n.percent && n.unit.isEmpty() && n.value <= 100) pct else -1
            }
        }
        fun value(n: Num, col: Int) = format(n.value) + when {
            n.percent || kinds[col] == Steps.Kind.PERCENT -> "%"
            n.unit.isNotEmpty() && unitCol < 0 -> " " + n.unit
            else -> ""
        }
        val rows = tbl.rows.map { it.toMutableList() }.toMutableList()
        val did = ArrayList<String>()
        for (r in rows) {
            val at = r.firstOrNull()?.let { hit(it, t) } ?: continue
            // El número más cerca de la fila, a 5 palabras o menos (antes gana en empate); «un/una» solo pegado.
            val n = nums.filter { kotlin.math.abs(it.at - at) <= (if (it.loose) 1 else 5) }
                .minWithOrNull(compareBy<Num>({ kotlin.math.abs(it.at - at) }, { if (it.at < at) 0 else 1 }))
            val col = n?.let { column(it) } ?: -1
            if (n != null && col > 0) {
                nums.remove(n)
                r[col] = value(n, col)
                if (unitCol > 0 && n.unit.isNotEmpty() && r[unitCol].isBlank()) r[unitCol] = n.unit
                did += "${r[0].trim()} ${r[col]}"
            } else if (obs > 0) {
                r[obs] = Limits.cut(if (r[obs].isBlank()) cap(sentence) else r[obs].trimEnd() + "; " + sentence.trim(), TableData.MAX_CELL)
                did += "${r[0].trim()} (observación)"
            }
        }
        if (did.isNotEmpty()) return TableData(tbl.cols, rows) to did.joinToString(", ")
        if (rows.size >= TableData.MAX_ROWS) return null
        // Ninguna fila la nombra: fila nueva con la frase y su primer número.
        val row = MutableList(tbl.cols.size) { "" }
        row[0] = Limits.cut(cap(sentence), TableData.MAX_CELL)
        nums.firstOrNull { !it.loose }?.let { n -> column(n).takeIf { it > 0 }?.let { c -> row[c] = value(n, c); if (unitCol > 0 && n.unit.isNotEmpty()) row[unitCol] = n.unit } }
        // Una fila vacía de la plantilla se usa en vez de agregar otra.
        val empty = rows.indexOfFirst { r -> r.all { it.isBlank() } }
        if (empty >= 0) rows[empty] = row else rows += row
        return TableData(tbl.cols, rows) to "fila nueva"
    }

    /** El texto con la frase puesta y dónde: en su campo «Etiqueta:», en un renglón vacío («2.», «-») o al final. */
    fun fillText(body: String, sentence: String): Pair<String, String> {
        val t = tokens(sentence)
        val tp = topic(t)
        val lines = body.lines().toMutableList()
        val fs = fields(body)
        val f = fs.firstOrNull { hit(it.label, t) != null } ?: fs.firstOrNull { topicField(it.label, tp) }
        if (f != null) {
            val m = FIELD.matchEntire(lines[f.line])!!
            // Un valor de plantilla («soleado / nublado / lluvia», «-») se reemplaza; uno escrito se conserva y se agrega.
            val keep = f.value.isNotBlank() && f.value != "-" && " / " !in f.value
            lines[f.line] = m.groupValues[1] + f.label + ": " + if (keep) f.value + "; " + sentence.trim() else cap(sentence)
            return lines.joinToString("\n") to f.label
        }
        val blank = lines.indexOfFirst { it.trim() == "-" || Regex("""\s*\d+[.)]\s*""").matches(it) }
        if (blank >= 0) {
            lines[blank] = lines[blank].trimEnd().let { if (it == "-" || it.trim() == "-") "" else "$it " } + cap(sentence)
            return lines.joinToString("\n") to "renglón ${blank + 1}"
        }
        return (if (body.isBlank()) cap(sentence) else body.trimEnd() + "\n" + cap(sentence)) to "al final"
    }
}
