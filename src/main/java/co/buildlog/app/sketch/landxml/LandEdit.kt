package co.buildlog.app.sketch.landxml

import co.buildlog.app.Limits
import co.buildlog.app.sketch.Coords
import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.P
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong

/**
 * Un cambio al diseño de un LandXML (0.29.0). El archivo no se toca: los cambios van en el esquema ([co.buildlog.app.sketch.dxfin.PlanBase.edits]),
 * se aplican al leerlo ([LandEdits.apply]) y vuelven a Civil 3D en un LandXML aparte ([LandXmlEdit]). Todo en metros y en las coordenadas
 * del archivo; los objetos se nombran como en el archivo. [Vertex.was]: la cota que tenía antes del primer cambio.
 */
sealed class LandEdit {
    /** La cota de un punto de una superficie. */
    data class Vertex(val surface: String, val at: P, val z: Double, val was: Double) : LandEdit()
    /** Los puntos de una superficie dentro de [shape] (nulo: todos) suben [v] m (bajan, si es negativo) o, con [level], quedan en la cota [v]. [n]: cuántos eran. */
    data class Area(val surface: String, val shape: List<P>?, val level: Boolean, val v: Double, val n: Int) : LandEdit()
    /** Un punto COGO; lo nulo no cambia. */
    data class Point(val name: String, val at: P, val z: Double? = null, val code: String? = null, val desc: String? = null) : LandEdit()
    /** Un pozo: tapa, fondo y las bateas de sus tubos (por nombre del tubo); lo nulo no cambia. */
    data class Struct(val net: String, val name: String, val rim: Double? = null, val sump: Double? = null, val inv: Map<String, Double> = emptyMap()) : LandEdit()
    data class Pipe(val net: String, val name: String, val dia: Double) : LandEdit()
    /** La rasante completa de un eje, quiebre por quiebre. */
    data class Grade(val axis: String, val profile: String, val pvis: List<Pvi>) : LandEdit()
    /**
     * Una superficie nueva, armada con los puntos medidos en obra de los grupos [groups] (0.31.0, [Made]): sus puntos ([pts], al milímetro y sin
     * repetir) y cotas ([z]) como estaban al armarla, las líneas de quiebre y el borde (números de punto) y, sin borde, el lado más largo de
     * un triángulo ([side], m; nulo: sin límite). No cambia el diseño: se suma.
     */
    data class Surf(val name: String, val groups: List<String>, val pts: List<P>, val z: List<Double>, val lines: List<List<Int>> = emptyList(),
                    val border: List<Int>? = null, val side: Double? = null) : LandEdit()
}

/** Un quiebre (PVI) de la rasante: abscisa interna, cota y el largo de su curva vertical antes y después. */
data class Pvi(val sta: Double, val z: Double, val lenIn: Double = 0.0, val lenOut: Double = 0.0)

/** Aplicar, juntar, contar y guardar los [LandEdit]. Puro; `LandEditTest`. */
object LandEdits {
    const val MAX = 500
    const val MAX_SHAPE = 500
    const val MAX_PVI = 2000
    /** Qué tan cerca (m) está un punto para ser el mismo. */
    private const val SAME = 1e-3
    const val NOTE = "Este plano tiene cambios hechos en BuildLog: algunas cotas o datos no son los del diseño original. Míralos en «Objetos del diseño»."

    /** ¿Alguno cambia el diseño? Una superficie nueva no. */
    fun touched(edits: List<LandEdit>) = edits.any { it !is LandEdit.Surf }

    /** Con qué se recuerda lo leído del archivo [file] con estos cambios. */
    fun key(file: String, edits: List<LandEdit>) = if (edits.isEmpty()) file else file + "#e" + json(edits)

    /** [list] con [e]: el último cambio de un mismo dato es el que vale. */
    fun add(list: List<LandEdit>, e: LandEdit): List<LandEdit> {
        fun swap(same: (LandEdit) -> LandEdit?): List<LandEdit> {
            var now = e
            val rest = list.filter { o -> same(o)?.let { now = it; false } ?: true }
            return rest + now
        }
        return when (e) {
            is LandEdit.Area -> list + e
            // Después de un «dejar en la cota» de toda la zona, este manda: va al final.
            is LandEdit.Vertex -> swap { o -> if (o is LandEdit.Vertex && o.surface == e.surface && near(o.at, e.at)) e.copy(was = o.was) else null }
            is LandEdit.Point -> swap { o -> if (o is LandEdit.Point && o.name == e.name && near(o.at, e.at)) o.copy(z = e.z ?: o.z, code = e.code ?: o.code, desc = e.desc ?: o.desc) else null }
            is LandEdit.Struct -> swap { o -> if (o is LandEdit.Struct && o.net == e.net && o.name == e.name) o.copy(rim = e.rim ?: o.rim, sump = e.sump ?: o.sump, inv = o.inv + e.inv) else null }
            is LandEdit.Pipe -> swap { o -> if (o is LandEdit.Pipe && o.net == e.net && o.name == e.name) e else null }
            is LandEdit.Grade -> swap { o -> if (o is LandEdit.Grade && o.axis == e.axis && o.profile == e.profile) e else null }
            // En su sitio: el orden de las superficies dice sus capas.
            is LandEdit.Surf -> if (list.any { it is LandEdit.Surf && it.name == e.name }) list.map { if (it is LandEdit.Surf && it.name == e.name) e else it } else list + e
        }
    }

    internal fun near(a: P, b: P) = hypot(a.x - b.x, a.y - b.y) <= SAME

    /** Los cambios de una superficie, listos para preguntar punto por punto (la app y el archivo que se devuelve usan los mismos). */
    class Shift(edits: List<LandEdit>, surface: String) {
        private class One(val e: LandEdit) {
            val shape = (e as? LandEdit.Area)?.shape
            val x0 = shape?.minOf { it.x } ?: 0.0; val x1 = shape?.maxOf { it.x } ?: 0.0; val y0 = shape?.minOf { it.y } ?: 0.0; val y1 = shape?.maxOf { it.y } ?: 0.0
        }
        private val list = edits.filter { (it as? LandEdit.Vertex)?.surface == surface || (it as? LandEdit.Area)?.surface == surface }.map { One(it) }
        val isEmpty get() = list.isEmpty()
        /** La cota nueva del punto ([x], [y]) que estaba en [z]. */
        fun z(x: Double, y: Double, z: Double): Double {
            var out = z
            for (o in list) when (val e = o.e) {
                is LandEdit.Vertex -> if (abs(e.at.x - x) <= SAME && abs(e.at.y - y) <= SAME && near(e.at, P(x, y))) out = e.z
                is LandEdit.Area -> if (o.shape == null || x >= o.x0 && x <= o.x1 && y >= o.y0 && y <= o.y1 && Geom.inside(P(x, y), o.shape)) out = if (e.level) e.v else out + e.v
                else -> {}
            }
            return out
        }
    }

    /** [o] con los cambios; las superficies y ejes que no cambian se comparten, y [LandData.original] queda apuntando a [o]. */
    fun apply(o: LandData, edits: List<LandEdit>): LandData {
        if (edits.isEmpty()) return o
        val surfaces = o.surfaces.map { s ->
            val m = Shift(edits, s.name)
            if (m.isEmpty) s else LxSurface(s.name, s.desc, s.xyz.copyOf().also { v -> for (i in 0 until s.nPts) v[3 * i + 2] = m.z(v[3 * i], v[3 * i + 1], v[3 * i + 2]) }, s.tri)
        } + edits.filterIsInstance<LandEdit.Surf>().map { Made.surface(it) }
        val st = edits.filterIsInstance<LandEdit.Struct>().associateBy { it.net to it.name }
        val dia = edits.filterIsInstance<LandEdit.Pipe>().associateBy { it.net to it.name }
        val structs = if (st.isEmpty()) o.structs else o.structs.map { s ->
            val e = st[s.network to s.name] ?: return@map s
            LxStruct(s.name, s.network, s.desc, s.at, e.rim ?: s.rim, e.sump ?: s.sump, s.size, s.inverts.mapValues { (k, v) -> e.inv[k] ?: v })
        }
        val pipes = if (st.isEmpty() && dia.isEmpty()) o.pipes else o.pipes.map { p ->
            val a = p.from?.let { st[p.network to it]?.inv?.get(p.name) }?.takeIf { p.invA != null }
            val b = p.to?.let { st[p.network to it]?.inv?.get(p.name) }?.takeIf { p.invB != null }
            val d = dia[p.network to p.name]?.dia
            if (a == null && b == null && d == null) return@map p
            val ia = a ?: p.invA; val ib = b ?: p.invB; val len = (p.b - p.a).len()
            val slope = if ((a != null || b != null) && ia != null && ib != null && len > 0.01) (ia - ib) / len else p.slope
            LxPipe(p.name, p.network, p.desc, p.from, p.to, p.a, p.b, d ?: p.dia, p.material, ia, ib, slope)
        }
        val pts = edits.filterIsInstance<LandEdit.Point>().groupBy { it.name }
        val points = if (pts.isEmpty()) o.points else o.points.map { p ->
            val e = pts[p.name]?.firstOrNull { near(it.at, p.at) } ?: return@map p
            LxPoint(p.name, e.code ?: p.code, e.desc ?: p.desc, p.at, e.z ?: p.z)
        }
        val grades = edits.filterIsInstance<LandEdit.Grade>()
        val axes = if (grades.isEmpty()) o.alignments else o.alignments.map { a -> grades.filter { it.axis == a.name }.fold(a) { x, g -> regrade(x, g) } }
        return LandData(o.epsg, o.csName, o.app, axes, surfaces, structs, pipes, points, o.lines, o.notShown, (if (touched(edits)) listOf(NOTE) else emptyList()) + o.warnings, o.truncated, o.volumes, o.unit, o.diaUnit, o, o.unnamed)
    }

    /**
     * El eje con su rasante nueva. El diseño de las secciones se mueve lo mismo que la rasante en cada una: es una vista previa (los
     * taludes no se vuelven a cortar con el terreno); el corredor de verdad lo rehace Civil 3D.
     */
    private fun regrade(a: LxAlignment, g: LandEdit.Grade): LxAlignment {
        val old = a.profiles.firstOrNull { it.design && it.name == g.profile } ?: return a
        val new = profile(old.name, g.pvis)
        val secs = if (old !== a.design()) a.sections else a.sections.map { s ->
            val was = LandQuery.grade(old, s.sta) ?: return@map s
            // Donde la rasante ya no llega, no hay diseño: el de antes no se queda.
            val d = (LandQuery.grade(new, s.sta) ?: return@map LxSection(s.sta, s.name, s.surfs.filter { !it.design })) - was
            if (abs(d) < 1e-9) s else LxSection(s.sta, s.name, s.surfs.map { q -> if (!q.design) q else LxSectionSurf(q.name, true, q.off, DoubleArray(q.z.size) { q.z[it] + d }, q.part) })
        }
        return LxAlignment(a.name, a.desc, a.staStart, a.pts, a.eqs, a.profiles.map { if (it === old) new else it }, secs)
    }

    // ---------- para las pantallas ----------

    /** ¿Se puede cambiar la superficie o el eje [i]? No si hay otro con el mismo nombre o si el archivo no le puso: no se sabría cuál devolver. */
    fun oneSurface(d: LandData, i: Int) = !d.surfaces[i].made && d.surfaces[i].name !in d.unnamed && d.surfaces.count { !it.made && it.name == d.surfaces[i].name } == 1
    fun oneAxis(d: LandData, i: Int) = d.alignments[i].name !in d.unnamed && d.alignments.count { it.name == d.alignments[i].name } == 1

    /** ¿Lo tocado [h] ([d]: el diseño que se ve) tiene algún cambio? */
    fun touches(d: LandData, h: LandPick.Hit, edits: List<LandEdit>): Boolean = when (val t = h.edit) {
        is LandTarget.Struct -> edits.any { it is LandEdit.Struct && it.net == t.net && it.name == t.name }
        is LandTarget.Pipe -> edits.any { it is LandEdit.Pipe && it.net == t.net && it.name == t.name || it is LandEdit.Struct && it.net == t.net && t.name in it.inv }
        is LandTarget.Point -> edits.any { it is LandEdit.Point && it.name == t.name && near(it.at, t.at) }
        is LandTarget.Surf -> t.surface?.let { !Shift(edits, d.surfaces[it].name).isEmpty } == true
        null -> h.axis?.let { i -> edits.any { it is LandEdit.Grade && it.axis == d.alignments[i].name } } == true
    }

    /** Los puntos de [s] que usa algún triángulo. */
    private fun used(s: LxSurface) = BooleanArray(s.nPts).also { u -> for (v in s.tri) if (v in u.indices) u[v] = true }

    /** El punto de la superficie más cercano a [p]: dónde está y su cota. */
    fun vertex(s: LxSurface, p: P): Pair<P, Double>? {
        val u = used(s); var best = -1; var d = Double.MAX_VALUE
        for (i in 0 until s.nPts) if (u[i]) hypot(s.xyz[3 * i] - p.x, s.xyz[3 * i + 1] - p.y).let { if (it < d) { d = it; best = i } }
        return if (best < 0) null else P(s.xyz[3 * best], s.xyz[3 * best + 1]) to s.xyz[3 * best + 2]
    }

    /** Cuántos puntos de [s] caen en [shape] (nulo: todos). */
    fun count(s: LxSurface, shape: List<P>?): Int {
        val u = used(s); val m = Shift(listOf(LandEdit.Area("", shape, false, 1.0, 0)), "")
        return (0 until s.nPts).count { u[it] && m.z(s.xyz[3 * it], s.xyz[3 * it + 1], 0.0) > 0.5 }
    }

    fun profile(name: String, l: List<Pvi>) = LxProfile(name, true, DoubleArray(l.size) { l[it].sta }, DoubleArray(l.size) { l[it].z }, DoubleArray(l.size) { l[it].lenIn }, DoubleArray(l.size) { l[it].lenOut })
    fun pvis(p: LxProfile): List<Pvi> = p.sta.indices.map { Pvi(p.sta[it], p.z[it], p.lenIn.getOrElse(it) { 0.0 }, p.lenOut.getOrElse(it) { 0.0 }) }

    /** Por qué la rasante [l] no sirve en [a]; nulo si está bien. Lo que ya venía así en [old] no se reclama: hay archivos de Civil 3D con curvas que se montan o que pasan del eje. */
    fun problem(a: LxAlignment, l: List<Pvi>, old: List<Pvi> = emptyList()): String? {
        if (l.size < 2) return "La rasante necesita al menos dos quiebres."
        if (l.size > MAX_PVI) return "Son demasiados quiebres."
        if (l.any { q -> (q.sta < a.staStart - 0.01 || q.sta > a.staStart + a.length + 0.01) && old.none { it.sta == q.sta } }) return "La abscisa está por fuera del eje."
        for (i in 1 until l.size) {
            val gap = l[i].sta - l[i - 1].sta
            if (gap < 0.01) return "Ya hay un quiebre en la ${LandObjects.station(a, l[i].sta)}."
            val same = old.any { it.sta == l[i - 1].sta && it.lenOut == l[i - 1].lenOut } && old.any { it.sta == l[i].sta && it.lenIn == l[i].lenIn }
            if (!same && l[i - 1].lenOut + l[i].lenIn > gap + 1e-6) return "La curva no cabe entre la ${LandObjects.station(a, l[i - 1].sta)} y la ${LandObjects.station(a, l[i].sta)}: hay ${Geom.num(gap)} m."
        }
        return null
    }

    /** Un número escrito en el teléfono: «2551,20», «2.551,20» o «2551.20». */
    fun number(s: String): Double? = Geom.parse(if (',' in s) s.replace(".", "") else s)

    /** Un cambio en palabras: qué objeto y, por dato, lo de antes y lo de ahora. */
    class Told(val title: String, val lines: List<String>)

    /** [all]: todos los cambios, en orden; con ellos se dice dónde quedó de verdad un punto de superficie. */
    fun tell(o: LandData, e: LandEdit, all: List<LandEdit> = listOf(e)): Told {
        fun m(v: Double?) = v?.let { Coords.meters(it) } ?: "sin cota"
        fun named(what: String, n: String) = if (n.isBlank()) what else "$what $n"
        fun row(what: String, was: Double?, now: Double?) = now?.let { "$what: ${m(was)} → ${m(it)} m" }
        return when (e) {
            is LandEdit.Vertex -> {
                val s = o.surfaces.firstOrNull { it.name == e.surface }
                val z0 = s?.let { (0 until it.nPts).firstOrNull { i -> abs(it.xyz[3 * i] - e.at.x) <= SAME && near(P(it.xyz[3 * i], it.xyz[3 * i + 1]), e.at) }?.let { i -> it.xyz[3 * i + 2] } } ?: e.was
                Told("Superficie «${e.surface}»", listOf("Cota de un punto: ${m(z0)} → ${m(Shift(all, e.surface).z(e.at.x, e.at.y, z0))} m"))
            }
            is LandEdit.Area -> {
                val where = if (e.shape == null) "Toda" else "Un área"
                Told("Superficie «${e.surface}»", listOf("$where (${LandObjects.count(e.n)} ${if (e.n == 1) "punto" else "puntos"}): " +
                    if (e.level) "queda en la cota ${m(e.v)} m" else (if (e.v < 0) "baja " else "sube ") + Coords.meters(abs(e.v)) + " m"))
            }
            is LandEdit.Point -> {
                val p = o.points.firstOrNull { it.name == e.name && near(it.at, e.at) }
                Told(named("Punto", e.name), listOfNotNull(row("Cota", p?.z, e.z), e.code?.let { "Código: ${p?.code.orEmpty()} → $it" }, e.desc?.let { "Descripción: ${p?.desc.orEmpty()} → $it" }))
            }
            is LandEdit.Struct -> {
                val s = o.structs.firstOrNull { it.network == e.net && it.name == e.name }
                Told(named("Pozo", e.name), listOfNotNull(row("Tapa", s?.rim, e.rim), row("Fondo", s?.sump, e.sump)) + e.inv.mapNotNull { (k, v) -> row("Batea de $k", s?.inverts?.get(k), v) })
            }
            is LandEdit.Surf -> Told("Superficie nueva «${e.name}»", listOf("${LandObjects.count(e.pts.size)} puntos medidos en obra" + (if (e.lines.isEmpty()) "" else if (e.lines.size == 1) ", 1 línea de quiebre" else ", ${e.lines.size} líneas de quiebre") + if (e.border != null) ", con borde" else ""))
            is LandEdit.Pipe -> Told(named("Tubo", e.name), listOf("Diámetro: ${o.pipes.firstOrNull { it.network == e.net && it.name == e.name }?.dia?.let { mm(it) } ?: "—"} → ${mm(e.dia)} mm"))
            is LandEdit.Grade -> {
                val a = o.alignments.firstOrNull { it.name == e.axis }
                val old = a?.profiles?.firstOrNull { it.design && it.name == e.profile }?.let { pvis(it) }.orEmpty()
                fun k(v: Double) = a?.let { LandObjects.station(it, v) } ?: Geom.abscisa(v)
                val out = ArrayList<String>()
                for (p in e.pvis) {
                    val q = old.firstOrNull { abs(it.sta - p.sta) < SAME }
                    val c0 = q?.let { it.lenIn + it.lenOut } ?: 0.0; val c1 = p.lenIn + p.lenOut
                    if (q == null) out += "${k(p.sta)}: quiebre nuevo, cota ${m(p.z)} m" + if (c1 > 0) ", curva de ${Geom.num(c1)} m" else ""
                    else {
                        if (abs(q.z - p.z) >= 5e-4) out += "${k(p.sta)}: ${m(q.z)} → ${m(p.z)} m"
                        if (abs(c0 - c1) >= 5e-3) out += "${k(p.sta)}: curva de ${Geom.num(c0)} → ${Geom.num(c1)} m"
                    }
                }
                for (q in old) if (e.pvis.none { abs(it.sta - q.sta) < SAME }) out += "${k(q.sta)}: se quitó el quiebre (cota ${m(q.z)} m)"
                Told("Rasante de «${e.axis}»", if (out.size <= 12) out.ifEmpty { listOf("Igual a la original") } else out.take(12) + "…y ${out.size - 12} más")
            }
        }
    }

    fun mm(v: Double) = Geom.numShort((v * 10_000).roundToLong() / 10.0)

    // ---------- guardar ----------

    fun json(l: List<LandEdit>): JSONArray = JSONArray(l.map { e ->
        fun o(t: String) = JSONObject().put("t", t)
        fun JSONObject.at(p: P) = put("x", p.x).put("y", p.y)
        when (e) {
            is LandEdit.Vertex -> o("v").put("s", e.surface).at(e.at).put("z", e.z).put("w", e.was)
            is LandEdit.Area -> o("a").put("s", e.surface).put("l", e.level).put("v", e.v).put("n", e.n).also { j -> e.shape?.let { s -> j.put("p", JSONArray(s.flatMap { listOf(it.x, it.y) })) } }
            is LandEdit.Point -> o("p").put("s", e.name).at(e.at).also { j -> e.z?.let { j.put("z", it) }; e.code?.let { j.put("c", it) }; e.desc?.let { j.put("d", it) } }
            is LandEdit.Struct -> o("s").put("r", e.net).put("s", e.name).also { j -> e.rim?.let { j.put("a", it) }; e.sump?.let { j.put("b", it) }
                if (e.inv.isNotEmpty()) j.put("i", JSONObject().apply { e.inv.forEach { (k, v) -> put(k, v) } }) }
            is LandEdit.Pipe -> o("d").put("r", e.net).put("s", e.name).put("v", e.dia)
            is LandEdit.Surf -> o("n").put("s", e.name).put("g", JSONArray(e.groups)).put("p", JSONArray(e.pts.indices.flatMap { listOf(e.pts[it].x, e.pts[it].y, e.z[it]) }))
                .put("l", JSONArray(e.lines.map { JSONArray(it) })).also { j -> e.border?.let { j.put("b", JSONArray(it)) }; e.side?.let { j.put("m", it) } }
            is LandEdit.Grade -> o("g").put("s", e.axis).put("f", e.profile).put("p", JSONArray(e.pvis.flatMap { listOf(it.sta, it.z, it.lenIn, it.lenOut) }))
        }
    })

    /** Lo guardado; un cambio dañado se salta. */
    fun read(a: JSONArray?): List<LandEdit> {
        if (a == null) return emptyList()
        val out = ArrayList<LandEdit>()
        for (i in 0 until minOf(a.length(), MAX)) a.optJSONObject(i)?.let { o -> one(o) }?.let { if (it !is LandEdit.Surf || out.count { s -> s is LandEdit.Surf } < Made.MAX) out += it }
        return out
    }

    private fun one(o: JSONObject): LandEdit? {
        fun num(k: String) = o.optDouble(k).takeIf { it.isFinite() && abs(it) < 1e9 }
        fun str(k: String) = Limits.cut(o.optString(k), 255)
        fun text(k: String) = if (o.has(k)) str(k) else null
        fun nums(k: String, group: Int, most: Int): DoubleArray? {
            val p = o.optJSONArray(k) ?: return null
            if (p.length() % group != 0 || p.length() / group > most) return null
            return DoubleArray(p.length()) { p.optDouble(it) }.takeIf { v -> v.all { it.isFinite() } }
        }
        fun at() = num("x")?.let { x -> num("y")?.let { P(x, it) } }
        return when (o.optString("t")) {
            "v" -> LandEdit.Vertex(str("s"), at() ?: return null, num("z") ?: return null, num("w") ?: return null)
            "a" -> LandEdit.Area(str("s"), if (o.has("p")) nums("p", 2, MAX_SHAPE)?.takeIf { it.size >= 6 }?.let { v -> List(v.size / 2) { P(v[2 * it], v[2 * it + 1]) } } ?: return null else null,
                o.optBoolean("l"), num("v") ?: return null, o.optInt("n"))
            "p" -> LandEdit.Point(str("s"), at() ?: return null, num("z"), text("c"), text("d"))
            "s" -> LandEdit.Struct(str("r"), str("s"), num("a"), num("b"), o.optJSONObject("i")?.let { m ->
                m.keys().asSequence().take(LandXmlParse.MAX_INVERTS).mapNotNull { k -> m.optDouble(k).takeIf { it.isFinite() }?.let { k to it } }.toMap() }.orEmpty())
            "d" -> LandEdit.Pipe(str("r"), str("s"), num("v")?.takeIf { it > 0 } ?: return null)
            "g" -> LandEdit.Grade(str("s"), str("f"), nums("p", 4, MAX_PVI)?.takeIf { it.size >= 8 }?.let { v -> List(v.size / 4) { Pvi(v[4 * it], v[4 * it + 1], v[4 * it + 2], v[4 * it + 3]) } }
                ?.takeIf { l -> l.zipWithNext().all { (p, q) -> q.sta > p.sta } && l.all { it.lenIn >= 0 && it.lenOut >= 0 } } ?: return null)
            "n" -> {
                val v = nums("p", 3, Built.MAX)?.takeIf { l -> l.size >= 9 && l.all { abs(it) < 1e9 } } ?: return null
                val n = v.size / 3
                // Un número de punto que no existe daña toda la línea; el resto de la superficie sirve.
                fun idx(a: JSONArray?, least: Int) = a?.takeIf { it.length() in least..Built.MAX }?.let { l -> List(l.length()) { l.optInt(it, -1) } }?.takeIf { l -> l.all { it in 0 until n } }
                val l = o.optJSONArray("l"); val g = o.optJSONArray("g")
                LandEdit.Surf(str("s"), List(minOf(g?.length() ?: 0, Built.MAX)) { Limits.cut(g!!.optString(it), 255) }, List(n) { P(v[3 * it], v[3 * it + 1]) }, List(n) { v[3 * it + 2] },
                    (0 until minOf(l?.length() ?: 0, Built.MAX)).mapNotNull { idx(l!!.optJSONArray(it), 2) }, idx(o.optJSONArray("b"), 3), num("m")?.takeIf { it > 0 })
            }
            else -> null
        }
    }
}
