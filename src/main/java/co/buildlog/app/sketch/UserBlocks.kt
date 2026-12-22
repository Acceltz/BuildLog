package co.buildlog.app.sketch

import android.content.Context
import co.buildlog.app.Limits
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Bloques propios (0.19.0, pedido del usuario: «permite que podamos crear más bloques en la biblioteca o importarlos desde un
 * archivo, y si es un archivo con muchos bloques, elegir los que se importan»). Un bloque puesto en el plano es un [Kind.INSERT] que
 * lleva su dibujo ([El.parts], con el punto base en 0, 0): así el esquema se abre igual en otro teléfono aunque no tenga la
 * biblioteca. Al exportar sale como sus líneas y textos (descompuesto).
 */
object Inserts {
    /** Lo que se dibuja de un bloque: a lo sumo esto (las piezas de más no se ven). */
    const val MAX_VERTICES = 60_000

    /** Las piezas de [e] donde van en el plano: escaladas ([El.w]; 0 = 1), giradas ([El.rot]) y en su punto ([El.pts] 0). */
    fun placed(e: El): List<El> {
        val at = e.pts.firstOrNull() ?: return emptyList()
        val s = if (e.w > 0) e.w else 1.0
        val o = P(0.0, 0.0)
        return e.parts.map { q ->
            val k = if (s == 1.0) q else EditOps.scale(q, o, s)
            val r = if (e.rot == 0.0) k else EditOps.rotate(k, o, e.rot)
            r.moved(at)
        }
    }

    /** Un bloque con las piezas [els] (en el plano) y el punto base [base]: las piezas quedan relativas a él; los bloques de adentro, sueltos. */
    fun make(name: String, els: List<El>, base: P): El {
        var vertices = 0
        val parts = els.flatMap { if (it.kind == Kind.INSERT) placed(it) else listOf(it) }
            .takeWhile { vertices += it.pts.size; vertices <= MAX_VERTICES }
            .take(SketchJson.MAX_PARTS)
            .mapIndexed { i, q -> q.moved(P(-base.x, -base.y)).copy(id = i + 1L, ks = null) }
        return El(0, Kind.INSERT, listOf(base), name = name, w = 1.0, parts = parts)
    }
}

/** La biblioteca de bloques propios: un JSON en la carpeta de la app (va en la copia de seguridad con los esquemas). */
object BlockLib {
    data class Item(val name: String, val parts: List<El>)

    const val MAX_ITEMS = 300

    fun file(c: Context) = File(c.filesDir, "esquemas/bloques-propios.bib")

    /** Lo último leído y la fecha del archivo (la cinta la pide en cada cuadro). */
    @Volatile private var cache: Pair<Long, List<Item>>? = null

    fun all(c: Context): List<Item> {
        val f = file(c)
        if (!f.isFile) return emptyList()
        val t = f.lastModified()
        cache?.let { (k, v) -> if (k == t) return v }
        val v = runCatching { read(f.readText()) }.getOrDefault(emptyList())
        cache = t to v
        return v
    }

    internal fun read(text: String): List<Item> {
        val a = JSONObject(text).optJSONArray("bloques") ?: return emptyList()
        return (0 until minOf(a.length(), MAX_ITEMS)).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val name = Limits.cut(o.optString("n"), Limits.LABEL).ifBlank { return@mapNotNull null }
            val pa = o.optJSONArray("parts") ?: return@mapNotNull null
            val parts = (0 until minOf(pa.length(), SketchJson.MAX_PARTS)).mapNotNull { j -> pa.optJSONObject(j)?.let { SketchJson.el(it, j, true) } }
            if (parts.isEmpty()) null else Item(name, parts)
        }.distinctBy { it.name.lowercase() }
    }

    internal fun write(items: List<Item>): String = JSONObject().put("v", 1).put("bloques", JSONArray().apply {
        for (b in items) put(JSONObject().put("n", b.name).put("parts", JSONArray().apply { for (q in b.parts) put(SketchJson.elJson(q)) }))
    }).toString()

    private fun save(c: Context, items: List<Item>) {
        val f = file(c); f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(write(items))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        cache = f.lastModified() to items
    }

    /** Un nombre que no esté: [name], o «[name] (2)»… */
    fun freeName(items: List<Item>, name: String): String {
        val base = Limits.cut(name.trim(), Limits.LABEL - 6).ifBlank { "Bloque" }
        val used = items.map { it.name.lowercase() }.toSet()
        var n = base; var k = 2
        while (n.lowercase() in used) n = "$base (${k++})"
        return n
    }

    /** Agrega los bloques [add] (con un nombre libre cada uno); devuelve cuántos entraron (hay tope de [MAX_ITEMS]). */
    fun add(c: Context, add: List<Item>): Int {
        val items = all(c).toMutableList()
        var n = 0
        for (b in add) {
            if (items.size >= MAX_ITEMS || b.parts.isEmpty()) break
            items += b.copy(name = freeName(items, b.name)); n++
        }
        save(c, items)
        return n
    }

    fun remove(c: Context, name: String) = save(c, all(c).filterNot { it.name == name })

    fun rename(c: Context, from: String, to: String) {
        val items = all(c)
        val others = items.filterNot { it.name == from }
        save(c, items.map { if (it.name == from) it.copy(name = freeName(others, to)) else it })
    }

    /** Para poner [b] en el plano (escala 1, sin giro). */
    fun template(b: Item) = El(0, Kind.INSERT, emptyList(), name = b.name, w = 1.0, parts = b.parts)
}

/** Traer bloques de un DXF o DWG a la biblioteca (0.19.0): los bloques con nombre del archivo y, si no es enorme, todo el dibujo. */
object BlockImport {
    /** Lo que se ofrece: [lines] y [texts] en unidades del archivo con el punto base en (0, 0). */
    class Found(val name: String, val lines: List<DoubleArray>, val texts: List<co.buildlog.app.sketch.dxfin.DxfText>, val whole: Boolean = false) {
        val vertices get() = lines.sumOf { it.size / 2 }
    }

    const val WHOLE = "Todo el dibujo del archivo"

    /** Los bloques de [d] (leído con [co.buildlog.app.sketch.dxfin.DxfLimits.blocks]) y, si cabe, todo su dibujo como uno más. */
    fun found(d: co.buildlog.app.sketch.dxfin.DxfDrawing): List<Found> {
        val out = d.blocks.map { Found(it.name, it.lines, it.texts) }.toMutableList()
        val ls = d.lines
        if (ls.vertices in 1..Inserts.MAX_VERTICES && d.texts.size <= 2000) {
            val b = d.box()
            val bx = b?.x0 ?: 0.0; val by = b?.y0 ?: 0.0
            // Sin los tramos del patrón de los sombreados ni las tapas de fondo (revisión final 0.24.0, como «Traer bloques»).
            val skip = co.buildlog.app.sketch.dxfin.LineStyle.PATTERN or co.buildlog.app.sketch.dxfin.LineStyle.WIPEOUT
            val lines = (0 until ls.count).filter { ls.style(it) and skip == 0 }.map { i ->
                val s = ls.start[i]; val e = ls.start[i + 1]
                DoubleArray(2 * (e - s)) { k -> if (k % 2 == 0) ls.xy[2 * s + k] - bx else ls.xy[2 * s + k] - by }
            }
            val texts = d.texts.map { t -> co.buildlog.app.sketch.dxfin.DxfText(t.x - bx, t.y - by, t.h, t.rot, t.s, t.layer, t.rgb, t.ha, t.va,
                wf = t.wf, span = t.span, line = t.line) }
            out.add(0, Found(WHOLE, lines, texts, whole = true))
        }
        return out
    }

    /** Metros por unidad del archivo según su $INSUNITS; sin unidades, metros (se puede cambiar al importar). */
    fun unitOf(d: co.buildlog.app.sketch.dxfin.DxfDrawing): Double =
        if (d.info.insUnits == 0) 1.0 else co.buildlog.app.sketch.dxfin.DxfReader.unitToMeters(d.info.insUnits)

    /** [f] como piezas de un bloque, en metros ([k] metros por unidad). Las polilíneas que vuelven al comienzo quedan cerradas. */
    fun parts(f: Found, k: Double): List<El> {
        val out = ArrayList<El>()
        var id = 1L
        for (l in f.lines) {
            if (out.size >= SketchJson.MAX_PARTS) break
            var pts = (0 until l.size / 2).map { P(l[2 * it] * k, l[2 * it + 1] * k) }
            if (pts.size < 2) continue
            val closed = pts.size >= 4 && (pts.first() - pts.last()).len() < 1e-9
            if (closed) pts = pts.dropLast(1)
            out += if (pts.size == 2 && !closed) El(id++, Kind.LINE, pts) else El(id++, Kind.PLINE, pts, closed = closed)
        }
        for (t in f.texts) {
            if (out.size >= SketchJson.MAX_PARTS) break
            val s = Limits.cut(t.s.trim(), Limits.SKETCH_TEXT)
            if (s.isEmpty() || !(t.h > 0)) continue
            val h = t.h * k
            // Los textos de la app van centrados: el que iba a la izquierda (lo más común) se corre a su centro.
            val r = Math.toRadians(t.rot)
            val at = P(t.x * k, t.y * k) + if (t.ha == 0) P(kotlin.math.cos(r), kotlin.math.sin(r)) * (Shapes.textW(s, h) / 2) else P(0.0, 0.0)
            out += El(id++, Kind.TEXT, listOf(at), name = s, h = h, rot = t.rot)
        }
        return out
    }
}
