package co.buildlog.app.camera

import android.content.Context

/**
 * La pantalla de la cámara a gusto (0.19.0, pedido del usuario: «que yo pueda configurar manualmente la distribución de todos los
 * botones de la pantalla principal y ocultarlos, por ejemplo ver la marca de agua, ocultar todo y solo dejar el obturador y la
 * marca…; obvio el menú de configuración no se puede quitar»). [hidden]: lo que no se ve ([Item.key]); [top]: el orden de los botones
 * de la barra de arriba; [swap]: la última foto a la derecha y cambiar de cámara a la izquierda (para zurdos).
 * El obturador, el engranaje de las opciones y «Listo» (al tomar fotos para un informe) siempre se ven.
 */
data class CamLayout(val hidden: Set<String> = emptySet(), val top: List<String> = TOP, val swap: Boolean = false) {
    fun shows(k: String) = k !in hidden

    /** Un botón de arriba [k] un lugar antes ([d] = −1) o después (+1). */
    fun moved(k: String, d: Int): CamLayout {
        val i = top.indexOf(k); val j = i + d
        if (i < 0 || j !in top.indices) return this
        val l = top.toMutableList(); l[i] = l[j]; l[j] = k
        return copy(top = l)
    }

    /** Cuál de las formas listas es (nula: una propia). */
    val preset: Preset? get() = Preset.entries.firstOrNull { it.hidden == hidden }

    class Item(val key: String, val label: String, val help: String = "")

    enum class Preset(val label: String, val hidden: Set<String>) {
        ALL("Todo", emptySet()),
        SIMPLE("Sencilla", setOf(TIMER, GRID, FORMAT, UHD, HINT, GPS, MODE_SWITCH)),
        MINIMAL("Solo el obturador y la marca", ITEMS_KEYS - STAMP),
    }

    companion object {
        const val FLASH = "flash"; const val TIMER = "timer"; const val GRID = "grid"; const val FORMAT = "format"; const val UHD = "uhd"
        const val STYLES = "styles"; const val TARGET = "target"; const val HINT = "hint"; const val MARK = "markChip"; const val GPS = "gps"
        const val DATA = "data"; const val LENSES = "lenses"; const val MODE_SWITCH = "modeSwitch"
        const val THUMB = "thumb"; const val SWITCH = "switch"; const val STAMP = "stamp"

        /** Los de la barra de arriba, en el orden de fábrica (el engranaje va al final y no se quita). */
        val TOP = listOf(FLASH, TIMER, GRID, FORMAT, UHD, STYLES)

        val ITEMS = listOf(
            Item(FLASH, "Flash y linterna"), Item(TIMER, "Temporizador"), Item(GRID, "Cuadrícula"),
            Item(FORMAT, "Formato de la foto o calidad del video"), Item(UHD, "UHD", "Solo en los lentes que lo tienen."),
            Item(STYLES, "Estilos de la marca (paleta)"),
            Item(TARGET, "A dónde van las fotos", "El proyecto y el informe, arriba; tocarlo los cambia."),
            Item(HINT, "Frases de información", "Cuántas fotos van y a dónde, debajo de la barra."),
            Item(MARK, "Botón «Marca»"), Item(GPS, "Ubicación y brújula"), Item(DATA, "Datos de la foto", "Descripción, abscisa y nota."),
            Item(LENSES, "Lentes y zoom"), Item(MODE_SWITCH, "Foto / Video"),
            Item(THUMB, "Última foto"), Item(SWITCH, "Cambiar de cámara"),
            Item(STAMP, "La marca sobre la imagen", "Solo en la pantalla: la foto sale con marca igual (si la marca está puesta)."),
        )
        // 0.21: el botón de los modos se fue (la barra de la app lo reemplaza); «modes» guardado de antes se ignora en [load].
        val ITEMS_KEYS get() = ITEMS.map { it.key }.toSet()

        private fun p(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

        fun load(c: Context): CamLayout = p(c).let { s ->
            val hidden = s.getStringSet("camOcultos", null)?.filter { it in ITEMS_KEYS }?.toSet() ?: emptySet()
            CamLayout(hidden, order(s.getString("camOrdenArriba", null)), s.getBoolean("camZurdo", false))
        }

        fun save(c: Context, l: CamLayout) = p(c).edit().putStringSet("camOcultos", l.hidden)
            .putString("camOrdenArriba", l.top.joinToString(",")).putBoolean("camZurdo", l.swap).apply()

        /** El orden guardado, con los que falten (de una versión vieja) al final y sin los que ya no existen ni repetidos. */
        fun order(s: String?): List<String> {
            val saved = s.orEmpty().split(',').map { it.trim() }.filter { it in TOP }.distinct()
            return saved + TOP.filterNot { it in saved }
        }
    }
}
