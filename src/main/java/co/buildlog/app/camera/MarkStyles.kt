package co.buildlog.app.camera

import co.buildlog.app.PdfSettings
import kotlin.math.abs

/**
 * Un estilo de la marca: cómo se ve (plantilla, color de la letra, color y opacidad del fondo, tamaño de la letra, color de
 * acento, letra y sombra). Lo que lleva (qué líneas, en qué orden, el logo, el minimapa, la numeración) y dónde va no son del
 * estilo: son los mismos en todos. Pedido 3 del dueño tras la 0.17.0: «diseño = colores, tamaños de texto predefinidos, o sea
 * estilos como tal; lo que va dentro se activa o se desactiva».
 *
 * No hay nada nuevo que guardar: el estilo se escribe en los campos de siempre (markColor, markBg, markBgAlpha, markSize) y en
 * [MarkDesign] (tpl, font, shadow, accent). El de fábrica es la marca de siempre. [color] y [bg] con los códigos de [MarkLook]
 * (W, K, Y, B o «#RRGGBB»); [accent] 0xRRGGBB.
 */
data class MarkStyle(val key: String, val name: String, val tpl: String, val color: String, val bg: String, val bgAlpha: Int,
                     val size: String = "M", val accent: Int = 0xFFB300, val font: String = "SANS", val shadow: Boolean = true)

/** Los estilos para elegir (cada plantilla con un juego de colores y un tamaño de letra), cuál tiene la marca y cómo se aplica. Sin Android. */
object MarkStyles {
    /** En este orden en la galería: primero los del recuadro de BuildLog (el primero es el de fábrica), luego los de SelloCam y los de obra. */
    val ALL = listOf(
        MarkStyle("CLASICO", "BuildLog clásico", "CLASSIC", "W", "K", 63),
        MarkStyle("CLARO", "Recuadro claro", "CLASSIC", "K", "W", 80),
        MarkStyle("AMARILLO", "Amarillo de obra", "CLASSIC", "K", "Y", 90),
        MarkStyle("GRANDE", "Letra grande", "CLASSIC", "W", "K", 75, "XL"),
        MarkStyle("SOLO_LETRA", "Solo letra", "MINIMAL", "W", "K", 0),
        MarkStyle("BARRA", "Barra oscura", "BAR", "W", "K", 70),
        MarkStyle("BARRA_AZUL", "Barra azul", "BAR", "W", "B", 85, accent = 0xFFFFFF),
        MarkStyle("TARJETA", "Tarjeta", "CARD", "W", "K", 55),
        MarkStyle("INFORME", "Informe de obra", "REPORT", "W", "K", 70),
        MarkStyle("INFORME_VERDE", "Informe verde", "REPORT", "W", "K", 70, accent = 0x43A047),
        MarkStyle("HORA", "Hora grande", "BIG", "W", "K", 0),
        MarkStyle("ETIQUETA", "Etiqueta", "TAG", "W", "K", 60, "S"),
        MarkStyle("RETRO", "Fecha de rollo", "RETRO", "W", "K", 0, accent = 0xFB8C00),
        MarkStyle("FRANJA", "Franja de obra", "STRIP", "W", "K", 70),
        MarkStyle("ESQUINA", "Esquina", "CORNER", "W", "K", 55),
        MarkStyle("FICHA", "Ficha técnica", "SHEET", "K", "W", 90, accent = 0x0D2A4A),
        MarkStyle("COORDENADAS", "Coordenadas grandes", "COORD", "W", "K", 65),
        MarkStyle("ENCABEZADO", "Encabezado azul", "HEADER", "W", "K", 60, accent = 0x1E88E5),
        MarkStyle("PLACA", "Placa amarilla", "PLATE", "K", "Y", 90, accent = 0x000000),
    )

    /** Lo que se compara de una marca: los colores ya leídos (así «Y» y «#FFD600» son el mismo). */
    private class Look(val tpl: String, val text: Int, val bg: Int, val alpha: Int, val scale: Int, val accent: Int, val font: String, val shadow: Boolean)

    private fun look(s: PdfSettings): Look {
        val d = MarkDesign.of(s.markDesign)
        return Look(d.tpl, MarkLook.text(s.markColor), MarkLook.box(s.markBg), s.markBgAlpha.coerceIn(0, 100), MarkLook.scale(s.markSize),
            d.accent and 0xFFFFFF, d.font, d.shadow)
    }
    private fun look(st: MarkStyle) = Look(st.tpl, MarkLook.text(st.color), MarkLook.box(st.bg), st.bgAlpha, MarkLook.scale(st.size),
        st.accent and 0xFFFFFF, st.font, st.shadow)

    /** De 0 (iguales) a 1 (blanco y negro). */
    private fun rgb(a: Int, b: Int): Float =
        (abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)) + abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)) + abs((a and 0xFF) - (b and 0xFF))) / 765f

    /**
     * Qué tan distinto se ve: otra plantilla pesa más que todo lo demás; luego los colores, la opacidad del fondo y el tamaño.
     * Lo que no se ve no cuenta: el color del fondo sin fondo, el acento en el recuadro de BuildLog (no lo usa).
     */
    private fun distance(a: Look, b: Look): Float {
        var d = if (a.tpl != b.tpl) 100f else 0f
        d += 10f * rgb(a.text, b.text)
        if (a.alpha > 0 || b.alpha > 0) d += 10f * rgb(a.bg, b.bg)
        d += abs(a.alpha - b.alpha) / 10f + abs(a.scale - b.scale) / 10f
        if (a.tpl != "CLASSIC" || b.tpl != "CLASSIC") d += 5f * rgb(a.accent, b.accent)
        if (a.font != b.font) d += 3f
        if (a.shadow != b.shadow) d += 2f
        return d
    }

    /** El estilo que tiene la marca de [s] tal cual; nulo si tiene algo propio (colores elegidos a mano antes de los estilos). */
    fun exact(s: PdfSettings): MarkStyle? = look(s).let { l -> ALL.firstOrNull { distance(l, look(it)) == 0f } }

    /** El estilo más parecido a la marca de [s] (para mostrarla en la galería); no cambia nada de lo guardado. */
    fun nearest(s: PdfSettings): MarkStyle = look(s).let { l -> ALL.minBy { distance(l, look(it)) } }

    /** [s] con el estilo [st]: cambia solo cómo se ve; lo que lleva, la posición, el logo, el minimapa y lo demás quedan como estaban. */
    fun apply(s: PdfSettings, st: MarkStyle): PdfSettings {
        val d = MarkDesign.of(s.markDesign).copy(tpl = st.tpl, font = st.font, shadow = st.shadow, accent = st.accent and 0xFFFFFF)
        return s.copy(markColor = st.color, markBg = st.bg, markBgAlpha = st.bgAlpha.coerceIn(0, 100), markSize = st.size, markDesign = d.encode())
    }

    /** La marca de [s] como un estilo más («Tu diseño»): para volver a ella después de probar otros. */
    fun from(s: PdfSettings): MarkStyle {
        val d = MarkDesign.of(s.markDesign)
        return MarkStyle(OWN, "Tu diseño", d.tpl, s.markColor, s.markBg, s.markBgAlpha, s.markSize, d.accent, d.font, d.shadow)
    }
    const val OWN = "PROPIO"
}
