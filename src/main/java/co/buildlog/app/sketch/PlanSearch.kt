package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.Fit
import java.text.Normalizer
import java.util.Locale

/**
 * «Buscar» del plano en «solo ver» (0.23): los textos y las capas del plano recibido y los nombres de lo dibujado encima. Tildes y
 * mayúsculas no importan. Sin Android: se prueba en el PC (`BuscarEnPlanoTest`). Recorre todo el plano: llamarlo fuera del hilo
 * de la pantalla.
 *
 * Los bloques del plano recibido no se pueden buscar todavía: el lector los desarma en líneas y textos al leer y no guarda dónde
 * quedó cada uno.
 */
object PlanSearch {
    /** Lo más que se muestra. */
    const val MAX = 100

    /** Qué se encontró: algo dibujado en la app, una capa del plano recibido o un texto suyo. */
    enum class What { DRAWN, LAYER, TEXT }

    /** Un resultado: [title] y [detail] para la lista y [box] dónde queda (metros del esquema) para acercar la vista ahí. */
    class Hit(val what: What, val title: String, val detail: String, val box: Box)

    private val MARKS = Regex("\\p{Mn}+")
    private val SPACES = Regex("\\s+")

    /** Sin tildes, en minúsculas y con un solo espacio entre palabras: «Calle  Ñandú» → «calle nandu». */
    fun norm(s: String): String =
        SPACES.replace(MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), ""), " ").lowercase(Locale.ROOT).trim()

    /**
     * Lo que dice [query] en lo dibujado ([els]), en las capas y en los textos del plano recibido [d] (llevado al esquema con [fit];
     * [visible]: las capas que se ven, por número; los textos de las ocultas no salen). Primero lo dibujado, después las capas y al
     * final los textos; a lo sumo [max]. Vacío si [query] no tiene nada.
     */
    fun find(query: String, d: DxfDrawing?, fit: Fit?, visible: BooleanArray?, els: List<El>, max: Int = MAX,
             cancelled: () -> Boolean = { false }): List<Hit> {
        val q = norm(query)
        if (q.isEmpty() || max <= 0) return emptyList()
        val out = ArrayList<Hit>()
        for (e in els) {
            if (out.size >= max) return out
            if (e.name.isBlank() || q !in norm(e.name)) continue
            val b = boxOf(e.pts) ?: continue
            out += Hit(What.DRAWN, e.name.replace('\n', ' '), e.kind.label, b)
        }
        if (d == null || fit == null) return out
        // Las capas: su caja con todo lo que tienen (una sola pasada por el plano para todas las que coinciden).
        val hit = BooleanArray(d.layers.size) { q in norm(d.layers[it].name) }
        if (hit.any { it }) {
            val x0 = DoubleArray(d.layers.size) { Double.MAX_VALUE }; val y0 = DoubleArray(d.layers.size) { Double.MAX_VALUE }
            val x1 = DoubleArray(d.layers.size) { -Double.MAX_VALUE }; val y1 = DoubleArray(d.layers.size) { -Double.MAX_VALUE }
            fun add(l: Int, x: Double, y: Double) {
                if (l !in hit.indices || !hit[l]) return
                if (x < x0[l]) x0[l] = x; if (x > x1[l]) x1[l] = x; if (y < y0[l]) y0[l] = y; if (y > y1[l]) y1[l] = y
            }
            val ln = d.lines
            for (i in 0 until ln.count) {
                if (i % 4096 == 0 && cancelled()) return out
                val l = ln.layer[i]
                if (l !in hit.indices || !hit[l]) continue
                for (k in ln.start[i] until ln.start[i + 1]) add(l, ln.xy[2 * k], ln.xy[2 * k + 1])
            }
            val pt = d.points
            for (i in 0 until pt.count) add(pt.layer[i], pt.xy[2 * i], pt.xy[2 * i + 1])
            for (t in d.texts) add(t.layer, t.x, t.y)
            for (l in d.layers.indices) {
                if (out.size >= max) return out
                if (!hit[l]) continue
                val layer = d.layers[l]
                val shown = visible?.getOrNull(l) ?: layer.visible
                val n = layer.count
                val detail = "Capa · " + (if (n == 1) "1 cosa" else "$n cosas") + if (shown) "" else " · oculta"
                val b = if (x0[l] <= x1[l]) mapped(Box(x0[l], y0[l], x1[l], y1[l]), fit) else continue
                out += Hit(What.LAYER, layer.name, detail, b)
            }
        }
        for ((i, t) in d.texts.withIndex()) {
            if (out.size >= max) return out
            if (i % 4096 == 0 && cancelled()) return out
            if (visible != null && (t.layer !in visible.indices || !visible[t.layer])) continue
            if (t.s.isBlank() || q !in norm(t.s)) continue
            val at = fit.map(P(t.x, t.y))
            val layer = d.layers.getOrNull(t.layer)?.name
            out += Hit(What.TEXT, t.s.replace('\n', ' ').trim().take(120), if (layer == null) "Texto" else "Texto · capa $layer", Box(at.x, at.y, at.x, at.y))
        }
        return out
    }

    /** La caja de unos puntos; nula sin puntos. */
    private fun boxOf(pts: List<P>): Box? = if (pts.isEmpty()) null
        else Box(pts.minOf { it.x }, pts.minOf { it.y }, pts.maxOf { it.x }, pts.maxOf { it.y })

    /** La caja [b] del plano recibido, llevada al esquema con [fit] (girada, la caja de sus cuatro esquinas). */
    private fun mapped(b: Box, fit: Fit): Box =
        boxOf(listOf(P(b.x0, b.y0), P(b.x1, b.y0), P(b.x1, b.y1), P(b.x0, b.y1)).map { fit.map(it) })!!

    /**
     * Lo que se ve al tocar un resultado: la caja con un margen, y al menos [min] m de lado (un texto es un punto: se ve con lo que
     * tiene alrededor).
     */
    fun view(b: Box, min: Double = 40.0): Box {
        val c = b.center
        val w = maxOf(b.w * 1.2, min); val h = maxOf(b.h * 1.2, min)
        return Box(c.x - w / 2, c.y - h / 2, c.x + w / 2, c.y + h / 2)
    }
}
