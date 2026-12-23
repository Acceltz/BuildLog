package co.buildlog.app.sketch.landxml

import co.buildlog.app.Csv
import co.buildlog.app.Limits
import co.buildlog.app.TableData
import co.buildlog.app.sketch.Box
import co.buildlog.app.sketch.Coords
import co.buildlog.app.sketch.El
import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.Kind
import co.buildlog.app.sketch.LandXml
import co.buildlog.app.sketch.Layers
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.ProjectAxis
import co.buildlog.app.sketch.SkLayer
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.three.Corridor3
import java.text.Normalizer
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Lo construido contra el diseño (0.30.0): puntos medidos en obra con su cota, cuánto quedaron por encima o por debajo del diseño del
 * LandXML y si pasan la tolerancia. Los puntos son los de siempre del esquema ([Kind.POINT]) con la cota en [El.lv]; su capa dice a qué
 * grupo van (la subrasante de un tramo, un archivo de topografía). Puro; `BuiltTest`.
 */
object Built {
    /** Lo más que cabe en un plano. shortcut: son elementos del esquema y se guardan en su JSON; con más, llevarlos a un archivo aparte. */
    const val MAX = 2000
    const val NAME = 40
    /** La rasante es la cota EN el eje: hasta aquí (m) a cada lado se compara con ella (con un peralte del 8 %, 8 mm). */
    const val AXIS_OFF = 0.1
    /** Un punto tomado en la punta del eje cae a veces unos centímetros afuera (con una pendiente del 8 %, 1,6 cm). */
    private const val END = 0.2 + 1e-6
    /** Más lejos que esto (m) del diseño no es un error de obra: es otra cota de referencia, otras unidades u otra capa. */
    const val FAR = 5.0

    fun of(s: Sketch): List<El> = s.els.filter { it.kind == Kind.POINT && it.lv != null }
    fun groups(l: List<El>): List<String> = l.map { it.layer }.distinct()

    // ---------- contra qué se compara ----------

    sealed class Target {
        class Surface(val i: Int) : Target()
        /** Un eje: la línea de diseño [line] de sus secciones o, nula, la rasante [grade]. */
        class Axis(val i: Int, val line: String?, val grade: LxProfile? = null) : Target()
    }
    /** [key]: con qué se guarda en [PlanBase.built]; lleva el nombre por si se vuelve a abrir una versión del archivo con otro orden. */
    class Option(val key: String, val label: String, val target: Target)

    /** Primero lo que se pisa (superficie de diseño, línea de encima de las secciones), luego el fondo («Datum»), las rasantes y las otras superficies. */
    fun options(d: LandData, roles: Map<String, SurfRole> = emptyMap()): List<Option> {
        val s = d.surfaces.indices.filter { d.surfaces[it].nTri > 0 }.map { it to LandQuery.role(d, it, roles) }
        fun surf(l: List<Pair<Int, SurfRole>>) = l.map { (i, _) -> Option("s:$i:${d.surfaces[i].name}", "Superficie «${LandLayers.surface(d, i)}»", Target.Surface(i)) }
        fun design(low: Boolean) = surf(s.filter { it.second == SurfRole.DESIGN && LandQuery.low(d.surfaces[it.first].name) == low })
        fun lines(low: Boolean) = d.alignments.flatMapIndexed { i, a -> LandObjects.names(a, true).filter { LandQuery.low(it) == low }.map { Option("a:$i:${a.name}:$it", "Secciones de «${a.name}»: ${it.ifBlank { "diseño" }}", Target.Axis(i, it)) } }
        // Un eje puede traer también los perfiles de los bordes: cada uno con su nombre.
        val grades = d.alignments.flatMapIndexed { i, a -> a.profiles.filter { it.design }.let { l -> l.mapIndexed { k, g ->
            Option("r:$i:$k:${a.name}", "Rasante ${if (l.size > 1) "«${g.name}» " else ""}de «${a.name}» (solo en el eje)", Target.Axis(i, null, g)) } } }
        // Las armadas con puntos medidos, al final: comparar los puntos con la superficie que salió de ellos da siempre cero.
        return (design(false) + lines(false) + design(true) + lines(true) + grades + surf(s.filter { it.second == SurfRole.UNKNOWN }) + surf(s.filter { it.second == SurfRole.GROUND }))
            .sortedBy { o -> (o.target as? Target.Surface)?.let { d.surfaces[it.i].made } == true }
    }

    /** La opción guardada con [key]; si el plano se cambió por otra versión con otro orden, la única de la misma clase y nombre. Nula: ya no está. */
    fun find(l: List<Option>, key: String): Option? {
        fun bare(k: String) = k.replace(if (k.startsWith("r")) Regex("^r:\\d+:\\d+:") else Regex("^([sa]):\\d+:"), if (k.startsWith("r")) "r:" else "$1:")
        return l.firstOrNull { it.key == key } ?: l.filter { bare(it.key) == bare(key) }.singleOrNull()
    }

    // ---------- la comparación ----------

    /**
     * Un punto comparado: [at] en coordenadas del archivo, [axis] y [sta] dónde cae, [design] la cota de diseño ahí (nula: no hay, y
     * [why] dice por qué). [diff]: lo construido menos el diseño, al milímetro (positivo: quedó por encima).
     */
    class Row(val el: El, val at: P, val axis: LxAlignment?, val sta: LandQuery.Sta?, val design: Double?, val why: String?) {
        val z: Double get() = el.lv!!
        val diff: Double? = design?.let { ((el.lv!! - it) * 1000).roundToLong() / 1000.0 }
    }

    /** Lo que se acepta por encima y por debajo del diseño (m). */
    class Tol(val up: Double, val down: Double) { fun ok(diff: Double) = diff <= up + 1e-9 && diff >= -down - 1e-9 }

    /** [p] sobre el eje [a]; nulo si cae antes del comienzo o después del final. */
    fun spot(a: LxAlignment, p: P): LandQuery.Sta? {
        val s = LandQuery.station(a, p) ?: return null
        if (s.within) return s
        val (c, dir) = LandQuery.along(a, s.internal) ?: return null
        val v = p - c
        return if (abs(v.dot(dir)) <= END) LandQuery.Sta(s.internal, s.shown, v.dot(P(dir.y, -dir.x)), true) else null
    }

    /** Compara [els] (con [at]: del esquema al archivo) contra [t]. */
    fun compare(d: LandData, els: List<El>, t: Target, at: (P) -> P, cancelled: () -> Boolean = { false }): List<Row> {
        val boxes = d.alignments.map { a -> LandObjects.box(a.pts)?.grow(ProjectAxis.MAX_OFF) }
        val own = t as? Target.Axis
        val line = own?.line?.let { Sections(d.alignments[own.i], it) }
        return els.map { e ->
            if (cancelled()) throw CancellationException("Cancelado")
            val p = at(e.pts[0])
            // Contra un eje, la abscisa es la de ese eje; contra una superficie, la del eje más cercano.
            val near = (if (own != null) listOf(own.i) else d.alignments.indices.filter { i -> boxes[i].let { it != null && p.x in it.x0..it.x1 && p.y in it.y0..it.y1 } })
                .mapNotNull { i -> spot(d.alignments[i], p)?.takeIf { own != null || abs(it.off) <= ProjectAxis.MAX_OFF }?.let { d.alignments[i] to it } }.minByOrNull { abs(it.second.off) }
            val st = near?.second
            val z = when {
                t is Target.Surface -> LandQuery.surfaceZ(d.surfaces[t.i], p)
                st == null -> null
                line != null -> line.z(st, e.lv!!)
                abs(st.off) <= AXIS_OFF -> own?.grade?.let { LandQuery.grade(it, st.internal) }
                else -> null
            }
            val why = when { z != null -> null; t is Target.Surface -> "La superficie no llega hasta ahí"; st == null -> "Antes del comienzo o después del final del eje"
                line == null && abs(st.off) > AXIS_OFF -> "Está a ${Geom.num(abs(st.off))} m del eje y la rasante es la cota en el eje"
                line?.unlike == true -> "Las secciones de antes y después no se parecen ahí: no se sabe la cota entre ellas"; else -> "El diseño no llega hasta ahí" }
            Row(e, p, near?.first, st, z, why)
        }
    }

    /**
     * La línea de diseño [name] de las secciones de [a]: entre dos secciones se arma la del medio, quiebre con quiebre (así sigue el peralte
     * y el ensanche), y la rasante pone la curva vertical. No une las que están muy separadas ([Corridor3.gap]): entre ellas no se sabe qué hay.
     */
    private class Sections(val a: LxAlignment, name: String) {
        private val list = a.sections.filter { s -> s.surfs.any { it.design && !it.part && it.name == name } }
            .mapNotNull { s -> LandQuery.fromFile(a, s, design = name).design?.let { s.sta to it } }.sortedBy { it.first }
        private val gap = Corridor3.gap(list.map { it.first })
        private fun grade(s: Double) = a.design()?.let { LandQuery.grade(it, s) }

        /** El último punto no tiene cota porque sus dos secciones no se corresponden. */
        var unlike = false; private set

        /** La cota de diseño en [st]; [built]: la medida, para saber de qué lado de un escalón se tomó. */
        fun z(st: LandQuery.Sta, built: Double): Double? {
            unlike = false
            val s = st.internal
            val after = list.firstOrNull { it.first >= s - 1e-6 }; val before = list.lastOrNull { it.first <= s + 1e-6 }
            // Pegado a una sección (o en la punta del corredor), esa sola.
            val one = listOfNotNull(before, after).minByOrNull { abs(it.first - s) }?.takeIf { abs(it.first - s) <= if (before == null || after == null) END else 1e-3 }
            if (one != null) return step(one.second, st.off, built)
            if (before == null || after == null || after.first - before.first > gap) return null
            val g = grade(s); val gx = grade(before.first); val gy = grade(after.first); val on = g != null && gx != null && gy != null
            // En el eje puede haber un escalón: valen los dos lados, el más cercano a lo medido.
            val v = (if (abs(st.off) <= 0.01) listOf(true, false) else listOf(st.off >= 0)).mapNotNull { right ->
                between(before.second, after.second, (s - before.first) / (after.first - before.first), right, if (on) gx!! else 0.0, if (on) gy!! else 0.0, on)
                    ?.let { step(it, if (right) max(st.off, 0.0) else kotlin.math.min(st.off, 0.0), built - if (on) g!! else 0.0) }
            }.minByOrNull { abs(it - (built - if (on) g!! else 0.0)) }
            if (v == null) unlike = before.second.at(st.off) != null && after.second.at(st.off) != null
            return v?.plus(if (on) g!! else 0.0)
        }
    }

    /** La cota de [l] en [off]; pegado a un escalón a plomo (la cara de un bordillo), la de arriba o la de abajo: la más cercana a lo medido [built]. */
    internal fun step(l: LandQuery.Line, off: Double, built: Double): Double? {
        val m = l.at(off); val near = listOfNotNull(l.at(off - 0.01), m, l.at(off + 0.01))
        return if (m != null && near.max() - near.min() <= 0.03) m else near.minByOrNull { abs(it - built) }
    }

    /**
     * Un lado ([right]) de la sección que va a [k] (0 a 1) entre [a] y [b], con las cotas medidas desde [ga] y [gb], armada quiebre con
     * quiebre desde el eje: los que están a la misma distancia en las dos, juntos; los que se corrieron (un sobreancho), solo si de ahí en
     * adelante las dos traen las mismas piezas (calzada, bordillo, andén… con pendientes parecidas). Donde ya no se sabe cuál va con cuál,
     * la línea se acaba: mejor sin cota que una inventada. Nula si no queda nada. [level]: las cotas van desde la rasante y se pueden comparar.
     */
    internal fun between(a: LandQuery.Line, b: LandQuery.Line, k: Double, right: Boolean, ga: Double, gb: Double, level: Boolean = true): LandQuery.Line? {
        val sa = pieces(a, right, ga); val sb = pieces(b, right, gb); val same = sa.size == sb.size
        val out = ArrayList<P>()
        for ((x, y) in sa.zip(sb)) {
            val (n, whole) = pair(x, y, k, same, level)
            if (n.isNotEmpty()) { if (out.isNotEmpty()) out += P((out.last().x + n[0].x) / 2, Double.NaN); out += n }
            if (!same && !whole) break
        }
        if (out.isEmpty()) return null
        val l = if (right) out else out.reversed()
        return LandQuery.Line(DoubleArray(l.size) { if (right) l[it].x else -l[it].x }, DoubleArray(l.size) { l[it].y })
    }

    /** Un lado de [l] desde el eje hacia afuera (distancia, cota desde [g]), partido donde la línea se corta (el separador entre calzadas). */
    private fun pieces(l: LandQuery.Line, right: Boolean, g: Double): List<List<P>> {
        val out = ArrayList<ArrayList<P>>(); var now = ArrayList<P>()
        // En el eje puede haber un escalón: cada lado empieza en su cota.
        val axis = l.off.indices.filter { abs(l.off[it]) <= 1e-6 && l.z[it].isFinite() }
        ((if (right) axis.lastOrNull() else axis.firstOrNull())?.let { l.z[it] } ?: l.at(0.0))?.let { now += P(0.0, it - g) }
        for (i in if (right) l.off.indices.toList() else l.off.indices.reversed()) {
            val o = if (right) l.off[i] else -l.off[i]
            if (o <= 1e-6) continue
            if (!l.z[i].isFinite()) { if (now.isNotEmpty()) { out += now; now = ArrayList() }; continue }
            val p = P(o, l.z[i] - g)
            if (now.lastOrNull()?.let { abs(it.x - p.x) < 1e-6 && abs(it.y - p.y) < 1e-6 } != true) now += p
        }
        if (now.isNotEmpty()) out += now
        return out
    }

    /** Los vértices de [l] donde de verdad quiebra: los que se apartan más de 1 mm de la recta entre los que quedan, y las puntas. */
    private fun bends(l: List<P>): BooleanArray {
        val keep = BooleanArray(l.size); keep[0] = true; keep[l.lastIndex] = true
        val todo = ArrayDeque(listOf(0 to l.lastIndex))
        while (todo.isNotEmpty()) {
            val (i, j) = todo.removeLast(); val p = l[i]; val q = l[j]
            fun away(m: Int) = if (q.x - p.x < 1e-6) max(abs(l[m].y - p.y), abs(l[m].y - q.y)) else abs(p.y + (q.y - p.y) * (l[m].x - p.x) / (q.x - p.x) - l[m].y)
            val m = (i + 1 until j).maxByOrNull { away(it) } ?: continue
            if (away(m) > 1e-3) { keep[m] = true; todo += i to m; todo += m to j }
        }
        return keep
    }

    /** Hasta aquí (m) dos quiebres están a la misma distancia del eje; hasta aquí (radianes) dos piezas tienen pendientes parecidas (el peralte gira 8 %). */
    private const val NEAR = 0.02
    private const val TILT = 0.1

    /** Une dos tramos sin cortes; el segundo valor dice si llegó hasta el final de los dos. [loose]: puede unir quiebres corridos. */
    private fun pair(a: List<P>, b: List<P>, k: Double, loose: Boolean, level: Boolean): Pair<List<P>, Boolean> {
        val ka = bends(a); val kb = bends(b); val out = ArrayList<P>()
        fun mix(p: P, q: P) { out += p + (q - p) * k }
        fun angle(p: P, q: P) = atan2(q.y - p.y, q.x - p.x)
        var i = 0; var j = 0
        /** El quiebre [n] de [l] gira poco: puede faltar en la otra (la berma que con el peralte queda en línea con la calzada). */
        fun soft(l: List<P>, keep: BooleanArray, n: Int): Boolean {
            val next = (n + 1..l.lastIndex).firstOrNull { keep[it] } ?: return true
            return n == 0 || abs(angle(l[n], l[next]) - angle(l[n - 1], l[n])) <= TILT
        }
        while (true) {
            val x = (i..a.lastIndex).firstOrNull { ka[it] }; val y = (j..b.lastIndex).firstOrNull { kb[it] }
            if (x == null || y == null) return out to (x == null && y == null)
            val near = if (abs(a[x].x - b[y].x) <= NEAR) x to y
                else if (a[x].x < b[y].x) (j until y).firstOrNull { abs(b[it].x - a[x].x) <= NEAR }?.takeIf { soft(a, ka, x) }?.let { x to it }
                else (i until x).firstOrNull { abs(a[it].x - b[y].x) <= NEAR }?.takeIf { soft(b, kb, y) }?.let { it to y }
            if (near != null) { mix(a[near.first], b[near.second]); i = near.first + 1; j = near.second + 1; continue }
            val ra = (x..a.lastIndex).filter { ka[it] }.map { a[it] }; val rb = (y..b.lastIndex).filter { kb[it] }.map { b[it] }
            if (loose && (i == 0) == (j == 0) && ra.size == rb.size) {
                val ta = (if (i > 0) listOf(a[i - 1]) else emptyList()) + ra; val tb = (if (j > 0) listOf(b[j - 1]) else emptyList()) + rb
                val sa = ta.zipWithNext(::angle); val sb = tb.zipWithNext(::angle)
                // Las mismas piezas: pendientes parecidas y, en cada quiebre, doblan para el mismo lado.
                if (sa.zip(sb).all { (p, q) -> abs(p - q) <= TILT } && sa.zipWithNext { p, q -> q - p }.zip(sb.zipWithNext { p, q -> q - p }).all { (p, q) -> p * q > 0 }) {
                    ra.zip(rb).forEach { (p, q) -> mix(p, q) }; return out to true
                }
            }
            // Hasta el primero de los dos quiebres, las dos van derecho; si es la misma pieza (no la cuneta de una y el terraplén de la otra).
            val o = kotlin.math.min(a[x].x, b[y].x)
            if (out.isNotEmpty() && o > out.last().x + 1e-6 && i > 0 && j > 0 && abs(angle(a[i - 1], a[x]) - angle(b[j - 1], b[y])) <= TILT) {
                fun on(p: P, q: P) = P(o, if (q.x - p.x < 1e-6) q.y else p.y + (q.y - p.y) * (o - p.x) / (q.x - p.x))
                val pa = on(a[i - 1], a[x]); val pb = on(b[j - 1], b[y]); val first = a[x].x <= b[y].x
                // Una acaba ahí en un escalón y la otra ya va por el otro lado: la isla de un separador que empieza y la calzada de antes.
                val jump = (if (first) a.getOrNull(x + 1) else b.getOrNull(y + 1))?.takeIf { it.x - o <= NEAR }?.y
                val mine = if (first) pa.y else pb.y; val other = if (first) pb.y else pa.y
                if (level && jump != null && abs(other - jump) < abs(other - mine)) { if (out.size == 1) out.clear() } else mix(pa, pb)
            }
            return out to false
        }
    }

    // ---------- textos, resumen y tabla ----------

    /** Una cota al milímetro: «2.551,203». */
    fun z(v: Double) = Coords.meters(v, 3)
    /** «1,5 cm por encima». */
    fun cm(diff: Double) = if (diff == 0.0) "en la cota" else Geom.num(abs(diff) * 100, 1) + " cm " + if (diff > 0) "por encima" else "por debajo"

    /** «K0+340 · 3,50 m a la derecha»; sin eje, las coordenadas. */
    fun where(r: Row, many: Boolean): String {
        val a = r.axis; val s = r.sta
        if (a == null || s == null) return "E ${Coords.meters(r.at.x)} · N ${Coords.meters(r.at.y)}"
        return (if (many) a.name + " · " else "") + LandObjects.station(a, s.internal) + " · " + if (abs(s.off) < 0.005) "en el eje" else "${Geom.num(abs(s.off))} m a la ${if (s.off > 0) "derecha" else "izquierda"}"
    }

    class Sum(val n: Int, val seen: Int, val ok: Int, val mean: Double, val top: Double, val low: Double, val far: Int)
    fun sum(l: List<Row>, tol: Tol): Sum {
        val d = l.mapNotNull { it.diff }
        return Sum(l.size, d.size, d.count { tol.ok(it) }, if (d.isEmpty()) 0.0 else d.average(), d.maxOrNull() ?: 0.0, d.minOrNull() ?: 0.0, d.count { abs(it) > FAR })
    }

    fun rows(s: Sum): List<Pair<String, String>> = buildList {
        add("Puntos comparados" to if (s.seen == s.n) "${s.n}" else "${s.seen} de ${s.n}")
        if (s.seen == 0) return@buildList
        add("Cumplen" to "${s.ok} (${100 * s.ok / s.seen} %)"); add("No cumplen" to "${s.seen - s.ok}")
        add("Diferencia promedio" to cm((s.mean * 1000).roundToLong() / 1000.0))
        if (s.top > 0) add("El más alto" to cm(s.top)); if (s.low < 0) add("El más bajo" to cm(s.low))
    }

    val COLS = listOf("Punto", "Abscisa y distancia al eje", "Cota medida (m)", "Cota de diseño (m)", "Diferencia (cm)", "Resultado")
    /** Las tablas que van al informe: a lo sumo [TABLES]; si no caben todos los puntos, solo los que no cumplen o no se compararon. */
    const val TABLES = 5
    fun tables(l: List<Row>, tol: Tol, many: Boolean): List<TableData> {
        val room = TABLES * TableData.MAX_ROWS
        return (if (l.size <= room) l else l.filter { r -> r.diff.let { it == null || !tol.ok(it) } }.take(room)).map { r ->
            listOf(r.el.name, where(r, many), z(r.z), r.design?.let { z(it) } ?: "—", r.diff?.let { (if (it > 0) "+" else if (it < 0) "−" else "") + Geom.num(abs(it) * 100, 1) } ?: "—",
                r.diff?.let { if (tol.ok(it)) "Cumple" else "No cumple" } ?: "Sin diseño")
        }.chunked(TableData.MAX_ROWS).map { TableData(COLS, it) }
    }

    // ---------- guardar en el esquema ----------

    /** Un punto nuevo, en el sistema del esquema. [num]: su número en el archivo de topografía (vacío: no trae); nulo: escrito a mano. */
    class New(val name: String, val at: P, val z: Double, val num: String? = null)

    /**
     * [s] con [l] en el grupo [group]. Reemplaza a los que ya estaban en ese grupo (volver a abrir el archivo corregido): los de un archivo
     * se reconocen por su número, aunque cambie la descripción, o por el sitio si no lo traen; los escritos a mano, por su nombre.
     */
    fun put(s: Sketch, l: List<New>, group: String): Sketch {
        val names = l.filter { it.num == null }.map { Limits.cut(it.name, NAME) }.toHashSet(); val nums = l.mapNotNull { it.num?.ifBlank { null } }.toHashSet()
        // El sitio, en cuadritos de 1 cm y sus vecinos: al reubicar el plano las coordenadas cambian en el último decimal.
        fun cell(p: P, dx: Int = 0, dy: Int = 0) = (floor(p.x * 100).toLong() + dx) to (floor(p.y * 100).toLong() + dy)
        val places = l.filter { it.num == "" }.flatMap { q -> (-1..1).flatMap { dx -> (-1..1).map { dy -> cell(q.at, dx, dy) } } }.toHashSet()
        // El número va al comienzo del nombre («BM 1 BORDE») y puede traer espacios.
        fun known(n: String) = n in nums || n.indices.any { n[it] == ' ' && n.substring(0, it) in nums }
        val rest = s.els.filterNot { it.kind == Kind.POINT && it.lv != null && it.layer == group && (it.name in names || known(it.name) || cell(it.pts[0]) in places) }
        var num = s.copy(els = rest).lastNumber(Kind.POINT)
        val h = of(s).lastOrNull()?.h ?: 0.5
        var id = s.nextId()
        val layers = if (group.isEmpty() || s.layers.any { it.name == group } || Layers.KNOWN.any { it.name == group }) s.layers else s.layers + SkLayer(group)
        return s.copy(els = rest + l.map { El(id++, Kind.POINT, listOf(it.at), Limits.cut(it.name, NAME).ifBlank { s.numbered(Kind.POINT, ++num) }, h = h, layer = group, lv = it.z) }, layers = layers)
    }

    /** El grupo [name] en [s]: si ya hay una capa que solo cambia en mayúsculas, esa (para AutoCAD son la misma). */
    fun group(s: Sketch, name: String): String {
        val g = clean(name)
        return (s.els.map { it.layer } + s.layers.map { it.name } + Layers.KNOWN.map { it.name }).firstOrNull { it.equals(g, true) } ?: g
    }

    /** El grupo que se propone para un archivo: si no cabe, el comienzo y el final, que es donde se diferencian («… tramo 1», «… tramo 2»). */
    fun propose(file: String): String { val n = file.substringBeforeLast('.').trim(); return clean(if (n.length <= Limits.LABEL) n else n.take(11).trim() + " " + n.takeLast(8).trim()) }

    /** Sirve de capa en el DXF: sin lo que AutoCAD no acepta. */
    private fun clean(name: String) = Limits.cut(name.replace(Regex("[<>/\\\\\":;?*|,=`]"), " ").replace(Regex("\\s+"), " ").trim(), Limits.LABEL).trim()

    // ---------- devolver a Civil 3D ----------

    /** El LandXML y el texto (número, norte, este, cota, descripción) con los puntos [els], en las coordenadas del plano recibido. */
    fun files(s: Sketch, b: PlanBase, els: List<El>, app: String): Pair<String, String> {
        val m = s.copy(geo = b.epsg != 0, epsg = if (b.epsg != 0) b.epsg else s.epsg, els = els.map { e -> e.copy(pts = listOf(b.fit.inverse(e.pts[0]))) })
        val text = LandXml.content(m).second.joinToString("") { p ->
            "${p.number},${LandXml.f(p.at.y)},${LandXml.f(p.at.x)},${LandXml.f(p.z ?: 0.0)},${p.desc.replace(Regex("[,\"\\r\\n]"), " ")}\r\n" }
        return LandXml.write(m, app = app) to text
    }

    // ---------- leer el archivo de topografía ----------

    /** De qué columna sale cada dato; [name] y [desc] pueden faltar. [tail]: la descripción es lo último y puede traer el separador. */
    class Layout(val label: String, val n: Int, val e: Int, val z: Int, val name: Int?, val desc: Int?, val tail: Boolean = true)
    /** [num]: el número o nombre que trae el archivo (vacío: no trae). */
    class Pt(val name: String, val at: P, val z: Double, val num: String)
    /** Lo leído: las [layouts] posibles (una sola si el archivo trae encabezado) y las filas. */
    class Survey(val layouts: List<Layout>, private val cells: List<Csv.Row>) {
        val size get() = cells.size
        /** Los puntos leídos con [l] y las líneas que no se pudieron leer. */
        fun read(l: Layout): Pair<List<Pt>, List<Int>> {
            val bad = ArrayList<Int>()
            val out = cells.mapNotNull { r ->
                fun v(i: Int) = r.cells.getOrNull(i)?.let { number(it) }
                val n = v(l.n); val e = v(l.e); val z = v(l.z)
                // Más de 10.000 m no es una cota: es el «sin dato» de algunos programas o viene en otras unidades.
                if (n == null || e == null || z == null || abs(z) > 10_000) { bad += r.line; return@mapNotNull null }
                val num = l.name?.let { r.cells.getOrNull(it) }?.trim().orEmpty()
                val desc = l.desc?.let { d -> if (l.tail) r.cells.drop(d).joinToString(" ") else r.cells.getOrNull(d) }?.trim().orEmpty()
                Pt(listOf(num, desc).filter { it.isNotEmpty() }.distinct().joinToString(" "), P(e, n), z, num)
            }
            return out to bad
        }
    }

    private val NE = Layout("Número, norte, este, cota", 1, 2, 3, 0, 4)
    private val EN = Layout("Número, este, norte, cota", 2, 1, 3, 0, 4)
    private val HEADLESS = listOf(NE, EN, Layout("Norte, este, cota", 0, 1, 2, null, 3), Layout("Este, norte, cota", 1, 0, 2, null, 3))

    /** «2551,203», «2.070.466,80», «2,070,466.80» o «2551.203»; el separador que se repite es de miles y, si hay de los dos, el último es el decimal. */
    fun number(s: String): Double? {
        var t = s.trim(); val c = t.lastIndexOf(','); val p = t.lastIndexOf('.')
        t = when {
            c >= 0 && p >= 0 -> if (c > p) t.replace(".", "") else t.replace(",", "")
            t.count { it == ',' } > 1 -> t.replace(",", "")
            t.count { it == '.' } > 1 -> t.replace(".", "")
            else -> t
        }.replace(',', '.')
        return if (NUMBER.matches(t)) t.toDoubleOrNull()?.takeIf { it.isFinite() && abs(it) < 1e9 } else null
    }
    private val NUMBER = Regex("[+-]?\\d+(\\.\\d+)?([eE][+-]?\\d+)?")

    /** Lee [text] (CSV o texto separado por «;», tabulador, coma o espacios); nulo si no hay tres columnas de números. [IllegalArgumentException]: solo trae la cota de diseño. */
    fun survey(text: String): Survey? {
        val lines = text.removePrefix("\uFEFF")
        // En columnas: «Norte (m)   Este (m)» se parte por los espacios de a dos, salvo que deje una coordenada pegada a otra cosa; lo demás, por cualquiera.
        fun stuck(c: String) = c.split(SPACE).let { p -> p.size > 1 && (p.all { number(it) != null } || p.any { number(it) != null && (',' in it || '.' in it) }) }
        fun blanks() = lines.split('\n').mapIndexedNotNull { i, l -> l.trim().takeIf { it.isNotEmpty() }?.let { t ->
            Csv.Row(i + 1, t.split(WIDE).takeIf { it.size >= 4 && it.none(::stuck) } ?: t.split(SPACE)) } }
        fun score(l: List<Csv.Row>) = l.count { r -> r.cells.count { number(it) != null } >= 3 }
        // Si dos separadores empatan («2,069,998.000   4,880,010.500»), el que deja leer más puntos.
        val rows = listOf(Csv.parse(text, ';'), Csv.parse(text, '\t'), Csv.parse(text, ','), blanks())
            .maxWithOrNull(compareBy({ score(it) }, { r -> HEADLESS.maxOf { l -> Survey(HEADLESS, r).read(l).first.size } }))?.takeIf { score(it) > 0 } ?: return null
        var plan = false
        for ((i, r) in rows.withIndex()) {
            if (r.cells.count { number(it) != null } >= 3) break // ya empezaron los puntos
            header(r.cells)?.let { l -> Survey(l, rows.drop(i + 1)).let { s -> if (l.any { s.read(it).first.isNotEmpty() }) return s } }
            val w = r.cells.map(::plain); val ws = w.map(::words)
            fun has(k: List<String>) = ws.any { c -> c.any { it in k } }
            if (w.count { it.isNotEmpty() } >= 3 && w.any { c -> DESIGN.containsMatchIn(c) && (c.startsWith("rasante") || words(c).any { it.length > 1 && it in ELEV }) }) plan = true
            // «Norte; Este; Diseño; Obra»: una columna de diseño que no es de coordenadas.
            if (has(NORTH + "y") && has(EAST + "x") && w.indices.any { q -> DESIGN.containsMatchIn(w[q]) && ws[q].none { it in NORTH || it in EAST || it == "x" || it == "y" } }) plan = true
        }
        // Con la de diseño a la vista no se adivina: tomarla por la medida daría todo bien sin haber medido nada.
        require(!plan) { "El archivo trae la cota de diseño, pero no dice cuál columna es la medida: llámala «Cota» y ábrelo de nuevo." }
        return Survey(HEADLESS, rows)
    }

    private val SPACE = Regex("\\s+")
    private val WIDE = Regex("\\s{2,}|\\t")
    private val DESIGN = Regex("disen|\\bdis\\b|proyect|\\bproy\\b|teoric|\\brasante\\b|\\bdesign|\\btheor|\\bplanned\\b|\\bproposed\\b|\\bfg\\b|\\bfinish")
    private val NORTH = listOf("norte", "north", "northing", "n"); private val EAST = listOf("este", "east", "easting", "e")
    private val ELEV = listOf("cota", "cotas", "elev", "elevacion", "elevaciones", "elevation", "elevations", "height", "z", "nivel", "altura", "alt", "h")
    private fun plain(c: String) = Normalizer.normalize(c, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT).trim()
    private fun words(c: String) = c.split(Regex("[^a-z°º#]+")).toSet()

    /** Las columnas que dice el encabezado; nulo si [cells] no lo es. Con «X» y «Y», las dos lecturas: en muchos planos de aquí X es el norte. */
    private fun header(cells: List<String>): List<Layout>? {
        val w = cells.map(::plain); val words = w.map(::words)
        val plan = w.indices.filter { DESIGN.containsMatchIn(w[it]) }
        var used = plan.toHashSet()
        // Manda la palabra, no la columna: «N;Norte;Este» trae el número en «N».
        fun find(k: List<String>): Int? = k.firstNotNullOfOrNull { p -> words.indices.firstOrNull { it !in used && p in words[it] } }?.also { used += it }
        // Por familias: en «N;X;Y;Z» la «N» es el número, no el norte.
        fun two(a: List<String>, b: List<String>): Pair<Int, Int>? { val was = HashSet(used); find(a)?.let { n -> find(b)?.let { return n to it } }; used = was; return null }
        fun both() = two(NORTH, EAST) ?: two(listOf("y"), listOf("x"))
        // Si trae las de diseño y las medidas, las medidas; si solo dice «Norte proyecto», esas.
        val (n, e) = both() ?: run { used = HashSet(); both() } ?: return null
        used += plan
        // Con dos cotas («terreno natural» y «construida»), una lectura por cada una: la del terreno de antes o la elipsoidal, de últimas.
        val zs = words.indices.filter { i -> i !in used && words[i].any { it in ELEV } }
            .sortedWith(compareBy({ Regex("natural|terreno|elips|ellips").containsMatchIn(w[it]) }, { i -> ELEV.indexOfFirst { it in words[i] } }))
        if (zs.isEmpty()) return null
        used += zs
        val desc = find(listOf("descripcion", "description", "desc", "codigo", "code", "cod", "observacion", "observaciones", "d"))
        val name = find(listOf("punto", "pto", "pt", "point", "numero", "number", "num", "nro", "no", "n°", "nº", "#", "nombre", "name", "id", "p", "n", "item"))
        fun of(label: String, n: Int, e: Int) = zs.map { z -> Layout(label + if (zs.size > 1) " · «${cells[z].trim()}»" else "", n, e, z, name, desc, desc == w.lastIndex) }
        return if (words[n].none { it in NORTH } && words[e].none { it in EAST }) of("X = este, Y = norte", n, e) + of("X = norte, Y = este", e, n) else of("Según el encabezado", n, e)
    }

    /** Con qué columnas y en cuáles coordenadas ([maps]: de las del archivo de puntos a las del diseño) caen más puntos sobre el diseño [box]. */
    fun guess(s: Survey, box: Box?, maps: List<(P) -> P>): Pair<Layout, Int> {
        val b = box?.grow(max(20.0, max(box.w, box.h) * 0.1))
        val all = s.layouts.flatMap { l -> val pts = s.read(l).first; maps.indices.map { m -> Triple(l to m, inside(pts, b, maps[m]), pts.size) } }
        return all.maxWithOrNull(compareBy({ it.second }, { it.third }))!!.first
    }
    fun inside(l: List<Pt>, box: Box?, map: (P) -> P) = l.count { p -> val q = map(p.at); box != null && q.x in box.x0..box.x1 && q.y in box.y0..box.y1 }
}
