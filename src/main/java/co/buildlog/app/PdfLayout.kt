package co.buildlog.app

import java.text.Normalizer

/**
 * Reglas del PDF del informe que no dependen de Android ni de PdfBox (se prueban en el PC, PdfReglasTest): el ancho de las
 * columnas de una tabla, qué columnas son de números y qué signos se cambian por uno que la letra del PDF sí tiene.
 */
object PdfLayout {
    /** Peso de cada columna: el largo de su texto más largo (encabezado o celda), entre 6 y 40 letras. */
    fun weights(cols: List<String>, rows: List<List<String>>): List<Float> =
        cols.indices.map { k -> (listOf(cols[k]) + rows.map { it.getOrElse(k) { "" } }).maxOf { it.length }.toFloat().coerceIn(6f, 40f) }

    /**
     * Ancho de cada columna en [avail] puntos. Se reparte según [weights] (la columna de observaciones tiene más espacio), pero
     * ninguna queda más angosta que su palabra más larga más [pad] (el encabezado se mide con [headWord], en negrita; las celdas
     * con [cellWord]); un número cuenta entero, para que no se parta. Una palabra larguísima (un enlace) cuenta como mucho 40 %
     * del ancho. Si ni así caben todas, queda el reparto por peso.
     */
    fun colWidths(cols: List<String>, rows: List<List<String>>, avail: Float, pad: Float = 8f,
                  headWord: (String) -> Float, cellWord: (String) -> Float): FloatArray {
        val ws = weights(cols, rows)
        val sum = ws.sum()
        val out = FloatArray(cols.size) { ws[it] / sum * avail }
        fun words(s: String) = s.split(' ', '\n').filter { it.isNotEmpty() }
        val need = FloatArray(cols.size) { k ->
            val head = words(cols[k]).maxOfOrNull(headWord) ?: 0f
            val cells = rows.maxOfOrNull { r ->
                val c = r.getOrElse(k) { "" }.trim()
                if (isNumber(c)) cellWord(c) else words(c).maxOfOrNull(cellWord) ?: 0f
            } ?: 0f
            minOf(maxOf(head, cells) + pad, avail * 0.4f)
        }
        if (need.sum() > avail) return out
        val short = out.indices.filter { out[it] < need[it] }
        if (short.isEmpty()) return out
        val deficit = short.sumOf { (need[it] - out[it]).toDouble() }.toFloat()
        val others = out.indices.filter { it !in short }
        val slack = others.sumOf { (out[it] - need[it]).toDouble() }.toFloat()
        for (k in short) out[k] = need[k]
        // Lo que les falta a las angostas sale de las demás, en proporción a lo que a cada una le sobra (ninguna baja de lo suyo).
        if (slack > 0f) for (k in others) out[k] -= deficit * (out[k] - need[k]) / slack
        return out
    }

    private val number = Regex("""^[$]?\s?[-+]?\d[\d.,]*(\s?(%|[a-zA-Zµ²³]{1,4}))?$""")

    /** Una celda con un número: «13,75», «$ 18.500», «92 %», «3,5 m³», «-3». No lo son «K0+120», «08/12/2025» ni «1/2». */
    fun isNumber(s: String): Boolean = number.matches(s.trim())

    private val blankish = setOf("", "-", "—", "–")

    /** Qué columnas son de números (van alineadas a la derecha): todas sus celdas escritas son números («—» no cuenta). */
    fun numericCols(cols: List<String>, rows: List<List<String>>): List<Boolean> = cols.indices.map { k ->
        val cells = rows.map { it.getOrElse(k) { "" }.trim() }.filter { it !in blankish }
        cells.isNotEmpty() && cells.all(::isNumber)
    }

    /**
     * Signos de teléfono que la letra del PDF no tiene, cambiados por uno equivalente de las letras de símbolos del PDF
     * (Symbol y ZapfDingbats): ✅ → ✔, ❌ → ✘, ☑ → ✔, ⭐ → ★; y las letras griegas que Symbol tiene con otro código (Δ, μ, Ω).
     */
    private val equivalent = mapOf(
        0x2705 to 0x2714, 0x2611 to 0x2714, 0x274C to 0x2718, 0x274E to 0x2718, 0x2B50 to 0x2605,
        0x0394 to 0x2206, 0x03BC to 0x00B5, 0x03A9 to 0x2126,
    )

    /**
     * Un emoji o signo de su familia (los rangos que antes quitaba «Filtrar emojis»). Con esa opción, lo que de estos no se puede
     * escribir en el PDF se deja por fuera sin avisar; lo que sí se puede (✓ ★ →) sale.
     */
    fun isEmoji(cp: Int): Boolean = cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2B00..0x2BFF ||
        cp == 0xFE0F || cp == 0x200D || cp in 0x2190..0x21FF || cp in 0xE0000..0xE007F || cp == 0x20E3

    /**
     * El texto listo para el PDF: tildes pegadas a su letra (NFC), los equivalentes de arriba y sin signos invisibles (variación
     * de emoji, unión de emojis, espacios de ancho cero), que no se ven y no deben contarse como signos perdidos.
     */
    fun prepare(t: String): String {
        val src = Normalizer.normalize(t, Normalizer.Form.NFC)
        val sb = StringBuilder(src.length)
        var i = 0
        while (i < src.length) {
            val cp = src.codePointAt(i)
            i += Character.charCount(cp)
            if (cp in 0xFE00..0xFE0F || Character.getType(cp) == Character.FORMAT.toInt()) continue
            sb.appendCodePoint(equivalent[cp] ?: cp)
        }
        return sb.toString()
    }
}
