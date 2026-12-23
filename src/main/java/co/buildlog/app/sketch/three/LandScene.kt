package co.buildlog.app.sketch.three

import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.landxml.LandEdits
import co.buildlog.app.sketch.landxml.LandData
import co.buildlog.app.sketch.landxml.LandLayers
import co.buildlog.app.sketch.landxml.LandQuery
import co.buildlog.app.sketch.landxml.LxAlignment
import co.buildlog.app.sketch.landxml.LandSections
import co.buildlog.app.sketch.landxml.SurfRole
import co.buildlog.app.sketch.landxml.LxSectionSurf
import co.buildlog.app.sketch.landxml.LxSurface
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * De los datos de un LandXML a la escena 3D (0.26.0): superficies, eje a la altura de la rasante, secciones paradas en su sitio,
 * corredor ([Corridor3]), tuberías y pozos con su tamaño, puntos, parcelas y líneas de rasgo. Sin Android; `LandSceneTest`.
 * Lo que no trae cota se apoya en el terreno; si tampoco hay terreno, va al nivel más bajo y se dice ([Scene3.notes]).
 */
object LandScene {
    // Los mismos colores del plano, para reconocer cada cosa.
    private const val C_AXIS = 0xE02020
    private const val C_DESIGN = 0xC2185B
    private const val C_GROUND = 0x6D4C41
    private const val C_PIPE = 0x1E88E5
    private const val C_STRUCT = 0x3F6FB5
    private const val C_POINT = 0xC000C0
    private const val C_PARCEL = 0x8A8A10
    private const val C_LINE = 0xF57C00
    private val SURFACES = intArrayOf(0x8DAA6B, 0xC9A66B, 0x7FA7B8, 0xB58AA5, 0x9A9A9A)
    private val CORRIDORS = intArrayOf(0x8C9096, 0xA1887F, 0x90A4AE, 0xBCAAA4)
    const val SECTIONS_DESIGN = "Secciones de diseño"
    const val SECTIONS_GROUND = "Secciones de terreno"
    const val CORRIDOR = "Corredor"
    /** Pasos (m) con los que se sigue la rasante y se apoya una línea en el terreno. */
    private const val STEP = 5.0
    private const val MAX_LABELS = 3000
    /** Vértices de líneas y de sólidos chicos, como mucho (el terreno tiene su propio tope). */
    private const val MAX_EXTRA = 1_500_000

    /** Un eje con lo recorrido hasta cada vértice: dónde queda una abscisa sin volver a sumar todo el eje. */
    internal class Path(val a: LxAlignment) {
        val pts = Geom.clean(a.pts)
        val cum = DoubleArray(pts.size)
        init { for (i in 1 until pts.size) cum[i] = cum[i - 1] + (pts[i] - pts[i - 1]).len() }
        val length get() = if (cum.isEmpty()) 0.0 else cum.last()
        fun has(sta: Double) = pts.size > 1 && sta.isFinite() && sta >= a.staStart - 0.01 && sta <= a.staStart + length + 0.01
        private fun seg(s: Double): Int { var lo = 0; var hi = pts.size - 1; while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (cum[m] <= s) lo = m else hi = m }; return lo }
        /** El punto y la dirección (de largo 1) en la abscisa interna [sta]. */
        fun at(sta: Double): Pair<P, P> {
            val s = (sta - a.staStart).coerceIn(0.0, length); val i = seg(s)
            val d = pts[i + 1] - pts[i]; val l = cum[i + 1] - cum[i]; val u = P(d.x / l, d.y / l)
            return P(pts[i].x + u.x * (s - cum[i]), pts[i].y + u.y * (s - cum[i])) to u
        }
        /** Las abscisas internas para dibujar el eje: sus vértices y, entre ellos, al menos cada [STEP] m. */
        fun stations(): DoubleArray {
            val step = max(STEP, length / 50_000)
            val out = ArrayList<Double>()
            for (i in 0 until pts.size - 1) { val n = max(1, ceil((cum[i + 1] - cum[i]) / step).toInt()); for (k in 0 until n) out += a.staStart + cum[i] + (cum[i + 1] - cum[i]) * k / n }
            if (pts.isNotEmpty()) out += a.staStart + length
            return out.toDoubleArray()
        }
    }

    fun build(data: LandData, limits: DxfLimits = DxfLimits(), roles: Map<String, SurfRole> = emptyMap(), cancelled: () -> Boolean = { false }): Scene3 {
        fun stop() { if (cancelled()) throw CancellationException("Lectura cancelada") }
        val notes = ArrayList<String>()
        val layers = ArrayList<Layer3>(); val parts = ArrayList<Part3>(); val labels = ArrayList<Label3>()
        fun layer(n: String, on: Boolean = true): Int { layers += Layer3(n, on); return layers.size - 1 }

        // De dónde a dónde va todo, y a qué altura: el centro es el origen de la escena.
        val lo = P2(); val hi = P2(-Double.MAX_VALUE)
        var z0 = Double.MAX_VALUE; var z1 = -Double.MAX_VALUE
        fun xy(x: Double, y: Double) { if (x.isFinite() && y.isFinite()) { lo.x = min(lo.x, x); lo.y = min(lo.y, y); hi.x = max(hi.x, x); hi.y = max(hi.y, y) } }
        // Los ceros no cuentan: casi siempre son un dato que el archivo no trae.
        fun zz(z: Double?) { if (z != null && z.isFinite() && abs(z) > 1e-9) { z0 = min(z0, z); z1 = max(z1, z) } }
        for (s in data.surfaces) for (i in 0 until s.nPts) { xy(s.xyz[3 * i], s.xyz[3 * i + 1]); zz(s.xyz[3 * i + 2]) }
        for (a in data.alignments) { a.pts.forEach { xy(it.x, it.y) }; for (p in a.profiles) p.z.forEach { zz(it) }; for (s in a.sections) for (q in s.surfs) q.z.forEach { zz(it) } }
        for (p in data.pipes) { xy(p.a.x, p.a.y); xy(p.b.x, p.b.y); zz(p.invA); zz(p.invB) }
        for (s in data.structs) { xy(s.at.x, s.at.y); zz(s.rim); zz(s.sump) }
        for (p in data.points) { xy(p.at.x, p.at.y); zz(p.z) }
        for (l in data.lines) { l.pts.forEach { xy(it.x, it.y) }; l.z?.forEach { zz(it) } }
        // Una cota 0 en una obra que está mucho más arriba (o más abajo) es que no trae cota.
        val away = z0 <= z1 && (z0 > 20 || z1 < -20)
        fun real(z: Double?): Double? = z?.takeIf { it.isFinite() && !(away && abs(it) <= 1e-9) }
        // Todo a nivel 0 y nada más: es una obra a nivel 0, no una sin cotas.
        fun zero(v: DoubleArray) = v.any { it == 0.0 }
        if (!away && (data.surfaces.any { s -> (0 until s.nPts).any { s.xyz[3 * it + 2] == 0.0 } } || data.alignments.any { a -> a.profiles.any { zero(it.z) } || a.sections.any { s -> s.surfs.any { zero(it.z) } } } ||
                data.pipes.any { it.invA == 0.0 || it.invB == 0.0 } || data.structs.any { it.rim == 0.0 || it.sump == 0.0 } || data.points.any { it.z == 0.0 } || data.lines.any { it.z?.let(::zero) == true })) {
            z0 = min(z0, 0.0); z1 = if (z1 == -Double.MAX_VALUE) 0.0 else max(z1, 0.0)
        }
        if (lo.x > hi.x) return Scene3(0.0, 0.0, 0.0, emptyList(), emptyList(), emptyList(), listOf("El archivo no trae nada que se pueda ver en 3D."))
        val flat = z0 > z1
        if (flat) { z0 = 0.0; z1 = 0.0 }
        val ox = (lo.x + hi.x) / 2; val oy = (lo.y + hi.y) / 2; val oz = (z0 + z1) / 2
        fun fx(x: Double) = (x - ox).toFloat()
        fun fy(y: Double) = (y - oy).toFloat()
        fun fz(z: Double) = (z - oz).toFloat()

        // ---------- superficies ----------
        var room = max(limits.maxVertices, 500_000)
        for ((i, s) in data.surfaces.withIndex()) {
            stop()
            val name = LandLayers.surface(data, i)
            if (s.nTri == 0) continue
            if (s.nTri > room || s.nPts > room) { notes += "La superficie «$name» es muy grande para verla en 3D en este teléfono."; continue }
            try {
                val p = surface(s, layers.size, SURFACES[i % SURFACES.size], ox, oy, oz) ?: continue
                layer("Superficie $name"); parts += p; room -= p.triangles
            } catch (e: OutOfMemoryError) { notes += "La superficie «$name» no cupo en la memoria del teléfono." }
        }
        // Con cada eje, el terreno de ese eje; para lo demás, el primero.
        val ground0 = LandQuery.groundSurface(data, null, roles) ?: data.surfaces.firstOrNull { it.nTri > 0 && !it.made }
        fun terrain(p: P, g: LxSurface? = ground0): Double? = g?.let { LandQuery.surfaceZ(it, p) }

        var extra = 0; var over = false
        fun fits(n: Int): Boolean { if (extra + n > MAX_EXTRA) { over = true; return false }; extra += n; return true }

        // ---------- ejes, secciones y corredor ----------
        val lAxis = if (data.alignments.isNotEmpty()) layer(LandLayers.AXES) else -1
        val lSta = if (data.alignments.isNotEmpty()) layer(LandLayers.STATIONS) else -1
        val axis = FArr(); var low = 0
        val designs = FArr(); val grounds = FArr()
        class Skin(val name: String) { val v = FArr(); val t = NArr() }
        val skins = LinkedHashMap<String, Skin>(); var apart = 0; var outside = 0
        for (a in data.alignments) {
            stop()
            val path = Path(a)
            if (path.pts.size < 2) continue
            val g = LandQuery.groundSurface(data, a, roles) ?: ground0; val design = a.design(); val natural = a.ground()
            fun height(sta: Double, p: P): Double? = design?.let { LandQuery.grade(it, sta) } ?: natural?.let { LandQuery.groundAt(it, sta) } ?: terrain(p, g)
            val st = path.stations()
            if (fits(st.size)) {
                val at = Array(st.size) { path.at(st[it]).first }
                val z = DoubleArray(st.size) { if (it and 255 == 0) stop(); height(st[it], at[it]) ?: Double.NaN }
                if (fill(z)) low++
                for (k in st.indices) axis.add4(fx(at[k].x), fy(at[k].y), fz(if (z[k].isNaN()) z0 else z[k]), if (k == 0) Part3.start(C_AXIS) else Part3.color(C_AXIS))
                // Las abscisas: a lo sumo unas 30 por eje, siempre redondas (las que se muestran, con las ecuaciones).
                val step = STEPS.firstOrNull { path.length / it <= 32 } ?: STEPS.last()
                for ((sta, show) in marks(a, path.length, step, ::stop)) {
                    if (labels.size >= MAX_LABELS) break
                    val p = path.at(sta).first; val h = height(sta, p) ?: near(st, z, sta) ?: z0
                    labels += Label3(fx(p.x), fy(p.y), fz(h), Geom.abscisa(show), lSta, if (Math.floorMod(Math.round(show / step), 5L) == 0L) 1 else 2)
                }
                if (data.alignments.size > 1) { val p = at[0]; labels += Label3(fx(p.x), fy(p.y), fz(if (z[0].isNaN()) z0 else z[0]), a.name.take(40), lAxis, 0) }
            }
            // Las secciones, paradas en la perpendicular al eje.
            val rows = LinkedHashMap<String, ArrayList<Pair<Double, Corridor3.Row>>>()
            // Con las piezas del corredor, la piel sale de su línea de encima y la del fondo (no de las superficies muestreadas).
            val pieces = a.sections.any { s -> s.surfs.any { it.design && it.part } }
            for (s in a.sections) {
                if (!path.has(s.sta)) { outside++; continue }
                val (c, u) = path.at(s.sta)
                for (q in s.surfs) {
                    val n = min(q.off.size, q.z.size)
                    if (!fits(n)) continue
                    line(q, c, u, if (q.design) designs else grounds, if (q.design) C_DESIGN else C_GROUND, ::fx, ::fy, ::fz)
                    if (q.design && !q.part && (!pieces || q.name in LandSections.EDGES)) Corridor3.row(q)?.let { rows.getOrPut(q.name.trim()) { ArrayList() } += s.sta to it }
                }
            }
            for ((name, list) in rows) {
                list.sortBy { it.first }
                val gap = Corridor3.gap(list.map { it.first })
                val skin = skins.getOrPut(name) { Skin(name) }
                for (k in 0 until list.size - 1) {
                    val (s0, r0) = list[k]; val (s1, r1) = list[k + 1]
                    if (s1 - s0 < 1e-6) continue
                    if (s1 - s0 > gap + 1e-6) { apart++; continue }
                    val m = Corridor3.pairs(r0, r1); val np = m.size / 2
                    // En curva, más cortes entre las dos secciones: el corredor sigue el eje y no la cuerda.
                    val d0 = path.at(s0).second; val d1 = path.at(s1).second
                    val turn = Math.toDegrees(abs(kotlin.math.atan2(d0.x * d1.y - d0.y * d1.x, d0.x * d1.x + d0.y * d1.y)))
                    val cuts = ceil(turn / 3).toInt().coerceIn(1, 20)
                    if (!fits((cuts + 1) * np)) continue
                    val base = skin.v.n / 4
                    for (c in 0..cuts) {
                        val f = c.toDouble() / cuts; val (p, u) = path.at(s0 + (s1 - s0) * f)
                        for (j in 0 until np) {
                            val i0 = m[2 * j]; val i1 = m[2 * j + 1]
                            val off = r0.off[i0] + (r1.off[i1] - r0.off[i0]) * f; val z = r0.z[i0] + (r1.z[i1] - r0.z[i0]) * f
                            skin.v.add4(fx(p.x + u.y * off), fy(p.y - u.x * off), fz(z), Part3.color(CORRIDORS[skins.keys.indexOf(name) % CORRIDORS.size]))
                        }
                    }
                    for (c in 0 until cuts) for (j in 0 until np - 1) {
                        // Donde una de las dos se corta (un separador) no hay piel.
                        if (m[2 * j] != m[2 * j + 2] && r0.cut[m[2 * j + 2]] || m[2 * j + 1] != m[2 * j + 3] && r1.cut[m[2 * j + 3]]) continue
                        val q = base + c * np + j
                        // En las puntas, dos parejas con el mismo punto dan un triángulo sin área: no va.
                        if (c > 0 || m[2 * j] != m[2 * j + 2]) skin.t.add3(q, q + 1, q + np)
                        if (c < cuts - 1 || m[2 * j + 1] != m[2 * j + 3]) skin.t.add3(q + 1, q + np + 1, q + np)
                    }
                }
            }
        }
        if (axis.n > 0) parts += Part3(lAxis, Kind3.LINES, axis.done(), width = 3f)
        val named = skins.values.filter { it.t.n > 0 }
        for (s in named) parts += Part3(layer(if (named.size == 1 || s.name.isBlank()) CORRIDOR else "$CORRIDOR: ${s.name.take(60)}"), Kind3.TRIS, s.v.done(), s.t.done())
        if (designs.n > 0) parts += Part3(layer(SECTIONS_DESIGN), Kind3.LINES, designs.done())
        // Las de terreno van casi pegadas a la superficie: si hay, se dejan apagadas.
        if (grounds.n > 0) parts += Part3(layer(SECTIONS_GROUND, on = parts.none { it.ramp }), Kind3.LINES, grounds.done())

        // ---------- tuberías y pozos ----------
        stop()
        val sides = if (data.pipes.size + data.structs.size > 3000) 6 else 14
        val pv = FArr(); val pt = NArr(); var noPipe = 0
        val sump = HashMap<String, Double>()
        for (s in data.structs) (s.inverts.values.mapNotNull { real(it) }.minOrNull() ?: real(s.sump))?.let { sump[s.name] = it }
        for (p in data.pipes) {
            val a = real(p.invA) ?: p.from?.let { sump[it] }; val b = real(p.invB) ?: p.to?.let { sump[it] }
            if (a == null || b == null || !p.a.x.isFinite() || !p.b.x.isFinite()) { noPipe++; continue }
            val r = ((p.dia?.takeIf { it.isFinite() && it > 0 } ?: 0.2) / 2).coerceIn(0.02, 20.0)
            if (!fits(2 * sides)) continue
            tube(pv, pt, doubleArrayOf(p.a.x - ox, p.a.y - oy, a + r - oz), doubleArrayOf(p.b.x - ox, p.b.y - oy, b + r - oz), r, sides, C_PIPE, false)
        }
        if (pt.n > 0) parts += Part3(layer(LandLayers.PIPES), Kind3.TRIS, pv.done(), pt.done())
        val sv = FArr(); val stt = NArr(); var noStruct = 0
        val lStruct = layers.size
        for (s in data.structs) {
            val top = real(s.rim) ?: terrain(s.at)
            val bottom = real(s.sump) ?: s.inverts.values.mapNotNull { real(it) }.minOrNull()
            if (top == null || bottom == null || top - bottom < 1e-3) { noStruct++; continue }
            val r = ((s.size?.takeIf { it.isFinite() && it > 0 } ?: 1.2) / 2).coerceIn(0.05, 50.0)
            if (!fits(2 * sides + 1)) continue
            tube(sv, stt, doubleArrayOf(s.at.x - ox, s.at.y - oy, bottom - oz), doubleArrayOf(s.at.x - ox, s.at.y - oy, top - oz), r, sides, C_STRUCT, true)
            if (labels.size < MAX_LABELS && s.name.isNotBlank()) labels += Label3(fx(s.at.x), fy(s.at.y), fz(top), s.name.take(30), lStruct, 3)
        }
        if (stt.n > 0) { layer(LandLayers.STRUCTS); parts += Part3(lStruct, Kind3.TRIS, sv.done(), stt.done()) }

        // ---------- puntos, parcelas y líneas de rasgo ----------
        stop()
        val pts = FArr(); var noPoint = 0; val lPoint = layers.size
        for (p in data.points) {
            if (!p.at.x.isFinite() || !p.at.y.isFinite()) continue
            val z = real(p.z) ?: terrain(p.at)
            if (z == null) { noPoint++; continue }
            if (!fits(1)) continue
            pts.add4(fx(p.at.x), fy(p.at.y), fz(z), Part3.color(C_POINT))
            if (data.points.size <= 1500 && labels.size < MAX_LABELS && p.name.isNotBlank()) labels += Label3(fx(p.at.x), fy(p.at.y), fz(z), p.name.take(30), lPoint, 4)
        }
        if (pts.n > 0) { layer(LandLayers.POINTS); parts += Part3(lPoint, Kind3.POINTS, pts.done(), width = 7f) }
        var lowLines = 0
        for (parcel in listOf(true, false)) {
            val v = FArr(); val rgb = if (parcel) C_PARCEL else C_LINE
            for (l in data.lines) if (l.parcel == parcel) {
                stop()
                val p = ArrayList<P>(); val z = ArrayList<Double>(); var long = false
                for (i in l.pts.indices) {
                    if (i and 255 == 0) stop()
                    // El tope se mira mientras se arma: una línea larguísima sin cota llenaba la memoria antes de contarla.
                    if (p.size > MAX_EXTRA - extra) { long = true; break }
                    val q = l.pts[i]; if (!q.x.isFinite() || !q.y.isFinite()) continue
                    val h = real(l.z?.getOrNull(i))
                    // Sin cota propia, se apoya en el terreno: puntos intermedios para que siga el relieve.
                    if (h == null && p.isNotEmpty() && ground0 != null) {
                        val o = p.last(); val n = ceil((q - o).len() / STEP).toInt().coerceIn(1, 2000)
                        for (k in 1 until n) { val m = P(o.x + (q.x - o.x) * k / n, o.y + (q.y - o.y) * k / n); p += m; z += terrain(m) ?: Double.NaN }
                    }
                    p += q; z += h ?: terrain(q) ?: Double.NaN
                }
                if (long) { over = true; continue }
                if (p.size < 2 || !fits(p.size)) continue
                val h = z.toDoubleArray(); if (fill(h)) lowLines++
                for (i in p.indices) v.add4(fx(p[i].x), fy(p[i].y), fz(if (h[i].isNaN()) z0 else h[i]), if (i == 0) Part3.start(rgb) else Part3.color(rgb))
            }
            if (v.n > 0) parts += Part3(layer(if (parcel) LandLayers.PARCELS else LandLayers.LINES), Kind3.LINES, v.done(), width = 2f)
        }

        // ---------- lo que no se pudo poner ----------
        fun many(n: Int, one: String, more: String) = "$n " + if (n == 1) one else more
        if (flat) notes += "El archivo no trae cotas: todo se ve al mismo nivel."
        else {
            if (low > 0) notes += many(low, "eje no trae rasante ni terreno: se ve al nivel más bajo.", "ejes no traen rasante ni terreno: se ven al nivel más bajo.")
            if (lowLines > 0) notes += many(lowLines, "línea no trae cota ni tiene terreno debajo: se ve al nivel más bajo.", "líneas no traen cota ni tienen terreno debajo: se ven al nivel más bajo.")
        }
        if (noPipe > 0) notes += many(noPipe, "tubo no trae cotas: no se ve en 3D.", "tubos no traen cotas: no se ven en 3D.")
        if (noStruct > 0) notes += many(noStruct, "pozo no trae cota de tapa o de fondo: no se ve en 3D.", "pozos no traen cota de tapa o de fondo: no se ven en 3D.")
        if (noPoint > 0) notes += many(noPoint, "punto no trae cota: no se ve en 3D.", "puntos no traen cota: no se ven en 3D.")
        if (apart > 0) notes += "El corredor tiene " + many(apart, "tramo sin unir: sus secciones están muy separadas.", "tramos sin unir: sus secciones están muy separadas.")
        if (outside > 0) notes += many(outside, "sección queda por fuera de su eje: no se ve.", "secciones quedan por fuera de su eje: no se ven.")
        if (over) notes += "El archivo es muy grande: en 3D se ve solo una parte de las secciones, tuberías, puntos o líneas."
        if (LandEdits.NOTE in data.warnings) notes += LandEdits.NOTE
        val used = parts.map { it.layer }.toSet() + labels.map { it.layer }
        // Las capas vacías (las abscisas de un eje sin puntos) se quedan: los números de capa no se corren; la hoja no las muestra.
        return Scene3(ox, oy, oz, layers, parts, labels.filter { it.layer in used && it.layer < layers.size }.sortedBy { it.rank }, notes, rampOn = parts.count { it.ramp } == 1)
    }

    /**
     * Las abscisas redondas (cada [step] m) de [a] que se muestran: la interna y la que se lee. Por tramos entre ecuaciones: una
     * ecuación dañada (una abscisa de miles de millones) recorría sin fin los números de en medio.
     */
    internal fun marks(a: LxAlignment, length: Double, step: Double, stop: () -> Unit = {}): List<Pair<Double, Double>> {
        val end = a.staStart + length; val out = ArrayList<Pair<Double, Double>>()
        val at = listOf(a.staStart) + a.eqs.map { it.internal }; val base = listOf(a.staStart) + a.eqs.map { it.ahead }
        for (i in at.indices) {
            stop()
            val from = at[i]; val b = base[i]; val to = if (i + 1 < at.size) min(at[i + 1], end) else end
            if (!from.isFinite() || !b.isFinite() || abs(b) > 1e9 || from < a.staStart - 1e-6 || !(to > from)) continue
            var k = ceil(b / step - 1e-9).toLong(); val last = kotlin.math.floor((b + to - from) / step + 1e-9).toLong()
            // Lo del final de un tramo que sigue lo pone el siguiente, con su abscisa.
            while (k <= last && out.size < MAX_LABELS) { val s = from + (k * step - b); if (s < to - 1e-6 || i == at.size - 1) out += s to k * step; k++ }
        }
        return out
    }

    private class P2(var x: Double = Double.MAX_VALUE, var y: Double = x)
    private val STEPS = doubleArrayOf(10.0, 20.0, 50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0)

    /** Los huecos (NaN) de [z] toman la cota del vecino más cercano que la tenga; verdadero si ninguno la tiene. */
    internal fun fill(z: DoubleArray): Boolean {
        val ok = z.indices.filter { !z[it].isNaN() }
        if (ok.isEmpty()) return true
        if (ok.size == z.size) return false
        for (i in 0 until ok.first()) z[i] = z[ok.first()]
        for (i in ok.last() + 1 until z.size) z[i] = z[ok.last()]
        for ((a, b) in ok.zipWithNext()) for (i in a + 1 until b) z[i] = z[a] + (z[b] - z[a]) * (i - a) / (b - a)
        return false
    }

    private fun near(st: DoubleArray, z: DoubleArray, sta: Double): Double? {
        val i = java.util.Arrays.binarySearch(st, sta).let { if (it >= 0) it else min(-it - 1, st.size - 1) }
        return z.getOrNull(i)?.takeIf { !it.isNaN() }
    }

    private fun surface(s: LxSurface, layer: Int, rgb: Int, ox: Double, oy: Double, oz: Double): Part3? {
        val n = s.nPts; val v = FloatArray(4 * n); val bad = java.util.BitSet(); val c = Part3.color(rgb)
        for (i in 0 until n) {
            val x = s.xyz[3 * i]; val y = s.xyz[3 * i + 1]; val z = s.xyz[3 * i + 2]
            v[4 * i + 3] = c
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) { bad.set(i); continue }
            v[4 * i] = (x - ox).toFloat(); v[4 * i + 1] = (y - oy).toFloat(); v[4 * i + 2] = (z - oz).toFloat()
        }
        val t = IntArray(3 * s.nTri); var k = 0
        for (i in 0 until s.nTri) {
            val a = s.tri[3 * i]; val b = s.tri[3 * i + 1]; val d = s.tri[3 * i + 2]
            if (a !in 0 until n || b !in 0 until n || d !in 0 until n || a == b || b == d || a == d || bad[a] || bad[b] || bad[d]) continue
            t[k] = a; t[k + 1] = b; t[k + 2] = d; k += 3
        }
        return if (k == 0) null else Part3(layer, Kind3.TRIS, v, if (k == t.size) t else t.copyOf(k), ramp = true)
    }

    /** La línea de una sección en su sitio ([c] el eje, [u] hacia dónde va); lo que no es número la corta. */
    private fun line(s: LxSectionSurf, c: P, u: P, out: FArr, rgb: Int, fx: (Double) -> Float, fy: (Double) -> Float, fz: (Double) -> Float) {
        var on = false
        for (i in 0 until min(s.off.size, s.z.size)) {
            val o = s.off[i]; val z = s.z[i]
            if (!o.isFinite() || !z.isFinite()) { on = false; continue }
            out.add4(fx(c.x + u.y * o), fy(c.y - u.x * o), fz(z), if (on) Part3.color(rgb) else Part3.start(rgb)); on = true
        }
    }

    /** Un cilindro de [a] a [b] (relativos) de radio [r] con [n] caras; [cap]: con tapa en [b]. */
    internal fun tube(v: FArr, t: NArr, a: DoubleArray, b: DoubleArray, r: Double, n: Int, rgb: Int, cap: Boolean) {
        val dx = b[0] - a[0]; val dy = b[1] - a[1]; val dz = b[2] - a[2]
        val l = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
        if (!(l > 1e-6)) return
        val h = kotlin.math.hypot(dx, dy)
        // Dos direcciones perpendiculares al tubo: una horizontal y la otra.
        val px = if (h > 1e-9) dy / h else 1.0; val py = if (h > 1e-9) -dx / h else 0.0
        val qx = -py * dz / l; val qy = px * dz / l; val qz = (py * dx - px * dy) / l
        val base = v.n / 4; val c = Part3.color(rgb)
        for (i in 0 until n) {
            val w = 2 * PI * i / n; val s = cos(w) * r; val q = sin(w) * r
            val ax = px * s + qx * q; val ay = py * s + qy * q; val az = qz * q
            v.add4((a[0] + ax).toFloat(), (a[1] + ay).toFloat(), (a[2] + az).toFloat(), c)
            v.add4((b[0] + ax).toFloat(), (b[1] + ay).toFloat(), (b[2] + az).toFloat(), c)
        }
        for (i in 0 until n) { val p = base + 2 * i; val q = base + 2 * ((i + 1) % n); t.add3(p, q, p + 1); t.add3(q, q + 1, p + 1) }
        if (cap) { v.add4(b[0].toFloat(), b[1].toFloat(), b[2].toFloat(), c); val m = v.n / 4 - 1; for (i in 0 until n) t.add3(base + 2 * i + 1, base + 2 * ((i + 1) % n) + 1, m) }
    }
}
