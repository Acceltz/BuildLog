package co.buildlog.app.camera

import java.util.Locale

/**
 * Lo que trajo SelloCam a la marca: plantilla, letra, sombra, color de acento, lugar arrastrado con el dedo, margen para
 * imprimir, fecha y hora, coordenadas en grados-minutos-segundos, precisión, Este/Norte MAGNA-SIRGAS, minimapa, lugar del
 * logo y numeración consecutiva. Va en [co.buildlog.app.PdfSettings.markDesign] como «clave=valor;…» con solo lo que no está de
 * fábrica: de fábrica es "" y la marca, el PDF y la huella de sincronización quedan como antes. Lo de antes (qué líneas, orden,
 * posición, tamaño, colores, recuadro, logo) sigue en los campos mark* de [co.buildlog.app.PdfSettings], con los mismos valores.
 * Plantilla, letra, sombra y acento los pone el estilo elegido ([MarkStyles]). Sin Android: se prueba en el PC.
 *
 * Quitadas de la configuración (pedido 5 del dueño tras la 0.17.0, ver las pruebas de estilos de la marca): margen para imprimir,
 * segundos, día de la semana, zona horaria, tamaño y opacidad del minimapa y lugar del logo. Siguen aquí con su valor de fábrica
 * (las usan el dibujo y las pruebas), pero ya no se leen ni se guardan: lo guardado por la 0.17.0 se lee sin romper nada y vale
 * lo de fábrica, y el texto guardado no cambia (ni la huella) hasta que se cambie algo de la marca.
 */
data class MarkDesign(
    /** CLASSIC = el recuadro de BuildLog (el de siempre); de MINIMAL a RETRO, las de SelloCam; las demás, las de obra ([MarkPlates]). */
    val tpl: String = "CLASSIC",
    val font: String = "SANS",
    val shadow: Boolean = true,
    /** Color de acento (franjas, encabezado, fecha retro), 0xRRGGBB. */
    val accent: Int = 0xFFB300,
    /** Lugar movido con el dedo, en fracciones del ancho y del alto de la foto (0 = donde dice la posición). */
    val ox: Float = 0f, val oy: Float = 0f,
    /** Margen para que la marca no se corte al imprimir en 10 × 15 (quitada: siempre de fábrica). */
    val printSafe: Boolean = false,
    /** Hora: "" = la del formato elegido; "24" o "12". */
    val clock: String = "",
    /** Segundos y día de la semana (quitadas: siempre de fábrica). */
    val seconds: Boolean = false, val weekday: Boolean = false,
    /** Mostrar la zona horaria (GMT-05:00) y cuál usar ("" = la del teléfono) (quitadas: siempre de fábrica). */
    val zoneShow: Boolean = false, val zone: String = "",
    /** Coordenadas en grados, minutos y segundos (si no, decimales) y con la precisión del GPS. */
    val dms: Boolean = false, val acc: Boolean = false,
    /** Línea Este/Norte en un sistema MAGNA-SIRGAS ([crs]: EPSG; 9377 = Origen Nacional). */
    val en: Boolean = false, val crs: Int = 9377,
    /** Minimapa; su tamaño (porcentaje) y opacidad (porcentaje) quedaron siempre de fábrica. */
    val map: Boolean = false, val mapSize: Int = 100, val mapAlpha: Int = 60,
    /** Rosa de los vientos (etapa 7): como el minimapa, una pieza aparte de la marca, girada con el rumbo de la foto. */
    val rose: Boolean = false,
    /** Dónde va el logo en las plantillas de SelloCam (en la de BuildLog va dentro del recuadro) (quitada: siempre de fábrica). */
    val logoPos: String = "TR",
    /** Número: consecutivo del proyecto tomado al disparar (si no, el de la foto en el informe), con prefijo y cifras. */
    val numSeq: Boolean = false, val numPrefix: String = "Nº", val numDigits: Int = 1,
) {
    /** «clave=valor;…» con lo que no está de fábrica, siempre en el mismo orden; "" si todo está de fábrica. */
    fun encode(): String {
        val d = DEFAULT
        val out = mutableListOf<String>()
        fun add(k: String, v: Any, dv: Any) { if (v != dv) out += k + "=" + esc(v.toString()) }
        add("tpl", tpl, d.tpl); add("font", font, d.font); add("shadow", shadow, d.shadow)
        if (accent != d.accent) out += "accent=" + hex(accent)
        if (ox != d.ox) out += "ox=" + num(ox); if (oy != d.oy) out += "oy=" + num(oy)
        // Las quitadas (print, sec, wd, tzShow, tz, mapSize, mapAlpha, logoPos) ya no se guardan.
        add("clock", clock, d.clock); add("dms", dms, d.dms); add("acc", acc, d.acc)
        add("en", en, d.en); add("crs", crs, d.crs); add("map", map, d.map); add("rose", rose, d.rose)
        add("numSeq", numSeq, d.numSeq); add("numPre", numPrefix, d.numPrefix); add("numDig", numDigits, d.numDigits)
        return out.joinToString(";")
    }

    companion object {
        val DEFAULT = MarkDesign()
        val TEMPLATES = listOf("CLASSIC", "MINIMAL", "BAR", "CARD", "REPORT", "BIG", "TAG", "RETRO") + MarkPlates.KEYS
        val FONTS = listOf("SANS", "SERIF", "MONO", "CONDENSED", "LIGHT", "BLACK")
        val POSITIONS = listOf("TL", "TC", "TR", "ML", "MC", "MR", "BL", "BC", "BR")
        val CLOCKS = listOf("", "24", "12")

        @Volatile private var last: Pair<String, MarkDesign> = "" to DEFAULT

        /**
         * Lee [s]; una clave desconocida o quitada, o un valor que no sirve, se ignoran (queda el de fábrica de esa opción, lo
         * demás se conserva). Recuerda la última leída: se lee una vez por foto al exportar.
         */
        fun of(s: String): MarkDesign {
            val l = last
            if (l.first == s) return l.second
            var d = DEFAULT
            for (part in s.split(';')) {
                val i = part.indexOf('=')
                if (i <= 0) continue
                val k = part.substring(0, i)
                val v = unesc(part.substring(i + 1))
                fun b() = when (v) { "true" -> true; "false" -> false; else -> null }
                fun n(lo: Int, hi: Int) = v.toIntOrNull()?.takeIf { it in lo..hi }
                fun f() = v.toFloatOrNull()?.takeIf { !it.isNaN() && it in -1f..1f }
                d = when (k) {
                    "tpl" -> if (v in TEMPLATES) d.copy(tpl = v) else d
                    "font" -> if (v in FONTS) d.copy(font = v) else d
                    "shadow" -> b()?.let { d.copy(shadow = it) } ?: d
                    "accent" -> v.removePrefix("#").toIntOrNull(16)?.takeIf { v.length == 7 }?.let { d.copy(accent = it) } ?: d
                    "ox" -> f()?.let { d.copy(ox = it) } ?: d
                    "oy" -> f()?.let { d.copy(oy = it) } ?: d
                    "clock" -> if (v in CLOCKS) d.copy(clock = v) else d
                    "dms" -> b()?.let { d.copy(dms = it) } ?: d
                    "acc" -> b()?.let { d.copy(acc = it) } ?: d
                    "en" -> b()?.let { d.copy(en = it) } ?: d
                    "crs" -> n(1000, 99999)?.let { d.copy(crs = it) } ?: d
                    "map" -> b()?.let { d.copy(map = it) } ?: d
                    "rose" -> b()?.let { d.copy(rose = it) } ?: d
                    "numSeq" -> b()?.let { d.copy(numSeq = it) } ?: d
                    "numPre" -> d.copy(numPrefix = v.take(12))
                    "numDig" -> n(1, 6)?.let { d.copy(numDigits = it) } ?: d
                    else -> d
                }
            }
            last = s to d
            return d
        }

        private fun num(f: Float) = String.format(Locale.US, "%.3f", f)
        private fun hex(c: Int) = "#" + String.format(Locale.US, "%06X", c and 0xFFFFFF)
        /** ; = y % no pueden ir tal cual en un valor (el prefijo y la zona los escribe el usuario). */
        private fun esc(v: String) = v.replace("%", "%25").replace(";", "%3B").replace("=", "%3D")
        private fun unesc(v: String) = v.replace("%3D", "=").replace("%3B", ";").replace("%25", "%")
    }
}

/**
 * Cómo se leen las opciones de antes (letras de [co.buildlog.app.PdfSettings]) y las nuevas que caben en los mismos campos:
 * tamaño en letras (XS…XL) o en porcentaje («120»); colores en letras (W, Y, K, B) o «#RRGGBB». Colores en 0xAARRGGBB.
 */
object MarkLook {
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private const val YELLOW = 0xFFFFD600.toInt()
    private const val BLUE = 0xFF0D2A4A.toInt()

    private fun hex(code: String): Int? = if (code.length == 7 && code[0] == '#') code.substring(1).toIntOrNull(16)?.let { it or BLACK } else null

    fun text(code: String): Int = when (code) { "Y" -> YELLOW; "K" -> BLACK; "W" -> WHITE; else -> hex(code) ?: WHITE }
    fun box(code: String): Int = when (code) { "W" -> WHITE; "B" -> BLUE; "Y" -> YELLOW; "K" -> BLACK; else -> hex(code) ?: BLACK }
    fun code(argb: Int): String = when (argb or BLACK) {
        WHITE -> "W"; BLACK -> "K"; YELLOW -> "Y"; BLUE -> "B"; else -> "#" + String.format(Locale.US, "%06X", argb and 0xFFFFFF)
    }

    /** Tamaño de la letra en porcentaje de la mediana. */
    fun scale(size: String): Int = when (size) { "XS" -> 60; "S" -> 76; "M" -> 100; "L" -> 130; "XL" -> 165; else -> size.toIntOrNull()?.coerceIn(40, 300) ?: 100 }
    /** Factor de la letra en la plantilla de BuildLog (fracción del lado corto): el de siempre para las letras. */
    fun classicFactor(size: String): Float = when (size) {
        "XS" -> 0.02f; "S" -> 0.026f; "M" -> 0.034f; "L" -> 0.044f; "XL" -> 0.056f
        else -> 0.034f * scale(size) / 100f
    }
    /** Logo en las plantillas de SelloCam: lado en porcentaje del lado corto de la foto. */
    fun logoPct(size: String): Int = when (size) { "S" -> 12; "M" -> 18; "L" -> 26; else -> size.toIntOrNull()?.coerceIn(5, 60) ?: 18 }
    /** Posición «BR» → (columna 0 izquierda / 1 centro / 2 derecha, fila 0 arriba / 1 en medio / 2 abajo). */
    fun hv(pos: String): Pair<Int, Int> =
        when (pos.getOrElse(1) { 'R' }) { 'L' -> 0; 'C' -> 1; else -> 2 } to when (pos.getOrElse(0) { 'B' }) { 'T' -> 0; 'M' -> 1; else -> 2 }

    /** Nombres para las opciones. */
    val TEMPLATE_NAMES = mapOf("CLASSIC" to "BuildLog (recuadro)", "MINIMAL" to "Mínima", "BAR" to "Barra", "CARD" to "Tarjeta con mapa",
        "REPORT" to "Informe de obra", "BIG" to "Hora grande", "TAG" to "Etiqueta", "RETRO" to "Fecha retro",
        "STRIP" to "Franja de obra", "CORNER" to "Esquina", "SHEET" to "Ficha técnica", "COORD" to "Coordenadas grandes",
        "HEADER" to "Encabezado de informe", "PLATE" to "Placa de obra")
    val FONT_NAMES = mapOf("SANS" to "Normal", "SERIF" to "Con remates", "MONO" to "Máquina", "CONDENSED" to "Angosta",
        "LIGHT" to "Delgada", "BLACK" to "Gruesa")
}
