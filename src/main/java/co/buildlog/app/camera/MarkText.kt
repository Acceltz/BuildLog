package co.buildlog.app.camera

import co.buildlog.app.sketch.Proj
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/** Una línea de la marca: [key] de [co.buildlog.app.Stamp.LINES]; [label] y [value] para la plantilla «Informe de obra»; [text] tal como sale. */
data class MarkRow(val key: String, val label: String, val value: String, val text: String)

/**
 * Las líneas de la marca. Como lista son los textos de siempre (lo que se compara en las pruebas y se guarda con cada foto
 * pendiente); además llevan lo que necesitan las plantillas de SelloCam: de qué es cada línea, la fecha y la hora por separado
 * ([at] 0 = sin fecha) y el minimapa ([map] ya dibujado, o el guardado con el nombre [mapKey], ver [MiniMap]).
 */
class MarkLines(val rows: List<MarkRow>, val at: Long = 0, val date: String? = null, val time: String? = null, val weekday: String? = null,
                val zone: String? = null, val mapKey: String = "", var map: android.graphics.Bitmap? = null,
                /** Rumbo de la foto (grados desde el norte verdadero) para la rosa de los vientos; nulo = no se midió. */
                val heading: Double? = null) : AbstractList<String>() {
    override val size get() = rows.size
    override fun get(index: Int) = rows[index].text

    companion object {
        /** Líneas sueltas (de una foto pendiente de antes): cada una como texto propio. */
        fun plain(l: List<String>): MarkLines = l as? MarkLines ?: MarkLines(l.map { MarkRow("TEXT", "", it, it) })
    }
}

/** Textos de la marca que trajo SelloCam: fecha y hora con sus opciones, coordenadas, Este/Norte y numeración. Sin Android. */
object MarkText {
    private val CO = Locale.forLanguageTag("es-CO")

    class DateParts(val date: String, val time: String, val weekday: String?, val zone: String?) {
        /** «Sábado 12/12/2026 08:05 GMT-05:00»: con las opciones de fábrica, el mismo texto de antes. */
        val full get() = listOfNotNull(weekday, "$date $time", zone).joinToString(" ")
    }

    /**
     * Fecha y hora de [t]: [fmt] de [co.buildlog.app.PdfSettings.markDateFmt] (D, T, ISO y las nuevas MDY, DOT, LONG, SYS) con
     * las opciones de [d]. De fábrica: D = 12/12/2026 08:05, T = 12 dic 2026 8:05 a. m., ISO = 2026-12-12 08:05 (como antes).
     */
    fun date(t: Long, fmt: String, d: MarkDesign): DateParts {
        val tz = if (d.zone.isBlank()) TimeZone.getDefault() else TimeZone.getTimeZone(d.zone)
        val (dp, loc) = when (fmt) {
            "T" -> "d MMM yyyy" to CO
            "ISO" -> "yyyy-MM-dd" to Locale.US
            "MDY" -> "MM/dd/yyyy" to CO
            "DOT" -> "dd.MM.yyyy" to CO
            "LONG" -> "d 'de' MMMM 'de' yyyy" to CO
            "SYS" -> ((java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, CO) as? SimpleDateFormat)?.toPattern() ?: "dd/MM/yyyy") to CO
            else -> "dd/MM/yyyy" to co.buildlog.app.Fmt.ES
        }
        val h12 = when (d.clock) { "12" -> true; "24" -> false; else -> fmt == "T" }
        val tp = (if (h12) "h:mm" else "HH:mm") + (if (d.seconds) ":ss" else "") + (if (h12) " a" else "")
        fun f(p: String, l: Locale) = SimpleDateFormat(p, l).apply { timeZone = tz }.format(Date(t))
        return DateParts(f(dp, loc), f(tp, loc), if (d.weekday) f("EEEE", CO).replaceFirstChar { it.titlecase(CO) } else null,
            if (d.zoneShow) "GMT" + f("XXX", Locale.US).let { if (it == "Z") "+00:00" else it } else null)
    }

    /**
     * Grados, minutos y segundos con centésimas y la letra del hemisferio (N, S, E, O) en vez del signo. Se redondea una sola vez,
     * en centésimas de segundo, antes de partir: nunca sale «60 segundos».
     */
    fun dms(v: Double, isLat: Boolean): String {
        val hemi = if (isLat) (if (v >= 0) "N" else "S") else (if (v >= 0) "E" else "O")
        val cs = Math.round(abs(v) * 360_000.0)
        val deg = cs / 360_000
        val m = cs / 6_000 % 60
        val s = cs % 6_000
        return "$deg°$m'${s / 100}.${(s % 100).toString().padStart(2, '0')}\"$hemi"
    }

    /** Coordenadas: las de siempre (6 decimales) o en grados, minutos y segundos; con la precisión si se pidió y se sabe. */
    fun coords(lat: Double, lon: Double, acc: Double?, d: MarkDesign): String =
        (if (d.dms) "${dms(lat, true)} ${dms(lon, false)}" else co.buildlog.app.Geo.fmt(lat, lon)) +
            if (d.acc && acc != null) " ±${Math.round(acc)} m" else ""

    /** Este y Norte en el sistema MAGNA-SIRGAS [crs] (EPSG), al centímetro: «E 4880123.45 N 2071456.78 (Origen Nacional)». */
    fun en(lat: Double, lon: Double, crs: Int): String {
        val c = Proj.byEpsg(crs)
        val (e, n) = Proj.forward(c, lat, lon).let { it[0] to it[1] }
        return String.format(Locale.US, "E %.2f N %.2f", e, n) + " (${c.short})"
    }

    /** Número de la foto: el consecutivo del proyecto con prefijo y cifras, o (sin consecutivo) «Foto 3» en el informe; nulo si no hay. */
    fun number(seq: Int, label: String, num: Int, d: MarkDesign): String? = when {
        d.numSeq && seq > 0 -> listOf(d.numPrefix.trim(), seq.toString().padStart(d.numDigits.coerceIn(1, 6), '0')).filter { it.isNotEmpty() }.joinToString(" ")
        num > 0 -> "$label $num"
        else -> null
    }
}
