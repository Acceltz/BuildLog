package co.buildlog.app

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Subir y bajar números de las tablas con los botones (y la barra de los porcentajes); también se pueden escribir a mano.
 * - Porcentaje (columna con «%», «porcentaje» o «avance»): de 5 en 5, entre 0 y 100. Si el valor no es múltiplo de 5, va al
 *   múltiplo siguiente o al anterior (12 → 15 o 10).
 * - Cantidad (columna con «cantidad», «acumulado», «número» o «N.º»): de 1 en 1, sin bajar de 0; conserva los decimales (2,5 → 3,5).
 * El número se lee como se escribe aquí: coma decimal («12,5») y punto de miles («1.250»); «12.5» también vale. Se devuelve con
 * la misma forma, y lo que sigue al número («%», «m³») se conserva. Vacío cuenta como 0. Lo que no es un número («N/A») no se toca.
 */
object Steps {
    enum class Kind(val step: Int, val max: Int?) { PERCENT(5, 100), COUNT(1, null) }

    /** Qué botones lleva una columna según su título; null = ninguno (es texto). */
    fun kind(col: String): Kind? {
        val c = col.lowercase()
        return when {
            "%" in c || "porcentaje" in c || "avance" in c -> Kind.PERCENT
            listOf("cantidad", "cant.", "acumulad", "número", "numero", "n.º", "nº", "n°", "no.").any { it in c } -> Kind.COUNT
            else -> null
        }
    }

    /** Un número leído de una celda: su valor, lo que lo sigue y cómo estaba escrito (coma decimal, punto de miles). */
    data class Num(val value: BigDecimal, val suffix: String, val comma: Boolean, val thousands: Boolean)

    private val MILES = """[1-9]\d{0,2}(?:\.\d{3})+(?:,\d+)?"""
    private val NUM = Regex("""^\s*(-?)($MILES|\d+(?:[.,]\d+)?)(?![\d.,])(.*)$""", RegexOption.DOT_MATCHES_ALL)

    /** El número de la celda (vacía = 0); null si no empieza con un número. */
    fun parse(v: String): Num? {
        if (v.isBlank()) return Num(BigDecimal.ZERO, "", comma = true, thousands = false)
        val m = NUM.matchEntire(v) ?: return null
        val (sign, n, rest) = m.destructured
        val thousands = Regex(MILES).matches(n)
        val plain = if (thousands) n.replace(".", "").replace(',', '.') else n.replace(',', '.')
        return Num(BigDecimal(sign + plain), rest, comma = thousands || '.' !in n, thousands = thousands)
    }

    /** El valor de [v] un paso arriba ([up]) o abajo, dentro de los límites; null si [v] no es un número. */
    fun bump(v: String, k: Kind, up: Boolean): String? {
        val p = parse(v) ?: return null
        val step = BigDecimal(k.step)
        var r = when (k) {
            Kind.PERCENT -> if (up) p.value.divide(step, 0, RoundingMode.FLOOR).add(BigDecimal.ONE).multiply(step)
                else p.value.divide(step, 0, RoundingMode.CEILING).subtract(BigDecimal.ONE).multiply(step)
            Kind.COUNT -> if (up) p.value.add(step) else p.value.subtract(step)
        }
        if (r.signum() < 0) r = BigDecimal.ZERO
        k.max?.let { if (r > BigDecimal(it)) r = BigDecimal(it) }
        return format(r, p) + p.suffix
    }

    /** [v] con el número cambiado por [n] (la barra), con la misma forma y unidad; null si [v] no es un número. */
    fun put(v: String, n: Int): String? = parse(v)?.let { format(BigDecimal(n), it) + it.suffix }

    private fun format(n: BigDecimal, like: Num): String {
        val s = n.toPlainString()
        val neg = s.startsWith("-")
        val int = s.removePrefix("-").substringBefore('.')
        val dec = s.substringAfter('.', "")
        val grouped = if (like.thousands) int.reversed().chunked(3).joinToString(".").reversed() else int
        return (if (neg) "-" else "") + grouped + if (dec.isEmpty()) "" else (if (like.comma) "," else ".") + dec
    }
}
