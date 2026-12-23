package co.buildlog.app.sketch.landxml

import co.buildlog.app.Limits
import co.buildlog.app.sketch.Crs
import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.Kind
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Proj
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.dxfin.Placement
import co.buildlog.app.sketch.dxfin.PlanBase
import java.math.BigInteger
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong

/**
 * Superficies armadas en la app con los puntos medidos en obra (0.31.0): los puntos se unen en triángulos (Delaunay) respetando las líneas
 * de quiebre y el borde que se dibujaron sobre ellos. Se guardan como un cambio más del plano ([LandEdit.Surf]) y desde ahí son una
 * superficie como las del archivo: curvas de nivel, 3D, secciones, volúmenes y LandXML. Puro; `MadeTest`.
 */
object Made {
    /** Cuántas caben en un plano. shortcut: cada una guarda sus puntos en el JSON del esquema; con más, llevarlos a un archivo aparte. */
    const val MAX = 10
    /** Hasta aquí (m) la punta de una línea dibujada está sobre un punto medido. */
    private const val ON = 0.02
    /** Lo más separados (m) que pueden estar los puntos: con más, las cuentas exactas no caben (y no es una obra). */
    private const val SPAN = 100_000.0

    /** Los puntos medidos de los grupos [groups], en coordenadas del archivo y al milímetro. De dos en el mismo sitio queda el último. */
    class Points(val pts: List<P>, val z: List<Double>, val twice: Int)

    fun points(s: Sketch, at: (P) -> P, groups: Collection<String>): Points {
        val m = LinkedHashMap<P, Double>(); var n = 0
        for (e in Built.of(s)) if (e.layer in groups) { n++; m[at(e.pts[0]).let { P(mm(it.x), mm(it.y)) }] = mm(e.lv!!) }
        return Points(m.keys.toList(), m.values.toList(), n - m.size)
    }
    private fun mm(v: Double) = (v * 1000).roundToLong() / 1000.0

    /** Las líneas y polilíneas de [s] dibujadas de punto medido en punto medido, como números de [p]; las cerradas pueden ser el borde. */
    class Drawn(val name: String, val idx: List<Int>, val closed: Boolean)

    fun drawn(s: Sketch, at: (P) -> P, p: Points): List<Drawn> {
        val cells = HashMap<Pair<Long, Long>, MutableList<Int>>()
        fun c(v: Double) = Math.floor(v / ON).toLong()
        p.pts.forEachIndexed { i, q -> cells.getOrPut(c(q.x) to c(q.y)) { ArrayList(1) } += i }
        fun find(q: P): Int? {
            var best: Int? = null; var d = ON
            for (dx in -1L..1L) for (dy in -1L..1L) for (i in cells[c(q.x) + dx to c(q.y) + dy].orEmpty()) hypot(p.pts[i].x - q.x, p.pts[i].y - q.y).let { if (it <= d) { d = it; best = i } }
            return best
        }
        return s.els.filter { it.kind == Kind.LINE || it.kind == Kind.PLINE }.mapNotNull { e ->
            val idx = e.pts.map { find(at(it)) ?: return@mapNotNull null }.let { l -> l.filterIndexed { i, v -> i == 0 || l[i - 1] != v } }.toMutableList()
            val closed = idx.size > 3 && idx.first() == idx.last() || e.closed && idx.size > 2
            if (closed && idx.first() == idx.last()) idx.removeAt(idx.lastIndex)
            if (idx.size < 2) null else Drawn(e.name, idx, closed)
        }
    }

    /** Lo que salió: [tri] (tres números de punto por triángulo), los puntos que quedaron [out] de la superficie y los tramos que se [crossed] con otro y no se usaron. */
    class Mesh(val tri: IntArray, val out: Int, val crossed: Int, val area: Double) { val n get() = tri.size / 3 }

    /**
     * Los triángulos de [e]. Con borde, los de adentro; sin él, los que no tienen lados más largos que [LandEdit.Surf.side].
     * [IllegalArgumentException]: el mensaje para el usuario.
     */
    fun mesh(e: LandEdit.Surf): Mesh {
        val t = tin(e)
        var crossed = 0
        e.border?.let { b -> for (i in b.indices) require(t.join(b[i], b[(i + 1) % b.size])) { "El borde se cruza con él mismo: corrige la línea en el plano." } }
        for (l in e.lines) for (i in 1 until l.size) if (!t.join(l[i - 1], l[i])) crossed++
        val ring = e.border?.map { P(e.pts[it].x - e.pts[0].x, e.pts[it].y - e.pts[0].y) }
        val out = ArrayList<Int>(); val used = BooleanArray(e.pts.size); var area = 0.0
        t.each { a, b, c ->
            val p = e.pts[a]; val q = e.pts[b]; val r = e.pts[c]
            val keep = if (ring != null) Geom.inside(P((p.x + q.x + r.x) / 3 - e.pts[0].x, (p.y + q.y + r.y) / 3 - e.pts[0].y), ring)
                else e.side == null || (q - p).len() <= e.side && (r - q).len() <= e.side && (p - r).len() <= e.side
            if (keep) { out += a; out += b; out += c; used[a] = true; used[b] = true; used[c] = true; area += ((q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)) / 2 }
        }
        return Mesh(out.toIntArray(), used.count { !it }, crossed, area)
    }

    /**
     * El lado más largo que se propone: casi dos veces el típico, en un número redondo. Deja unir secciones cada 20 m sin tapar los huecos
     * y casi sin rellenar las curvas. Cada triángulo cuenta con su lado mayor y pesa lo que mide de alto: los aplastados que salen dentro
     * de una sección (los puntos nunca quedan en una recta perfecta) son muchos y acortaban lo típico.
     */
    fun side(p: Points): Double? {
        val l = ArrayList<Pair<Double, Double>>()
        runCatching { tin(LandEdit.Surf("", emptyList(), p.pts, p.z)).each { a, b, c ->
            val u = p.pts[b] - p.pts[a]; val v = p.pts[c] - p.pts[a]; val long = maxOf(u.len(), v.len(), (v - u).len())
            l += long to abs(u.x * v.y - u.y * v.x) / long
        } }
        if (l.isEmpty()) return null
        l.sortBy { it.first }
        val half = l.sumOf { it.second } / 2; var sum = 0.0
        return Geom.niceUp(1.9 * (l.firstOrNull { sum += it.second; sum >= half } ?: l.last()).first)
    }

    /** ¿El plano nuevo, ubicado en [p], usa las mismas coordenadas que [b]? Dos de sus puntos caen en el mismo sitio, aunque el esquema (en [crs]) haya cambiado de sistema. */
    fun samePlace(b: PlanBase, crs: Crs, p: Placement): Boolean = b.epsg == p.epsg && b.anchors().toList().all { q ->
        val w = b.fit.map(q); val c = Proj.convert(crs, Proj.byEpsg(p.epsg), w.x, w.y)
        (p.fit.map(q) - P(c[0], c[1])).len() < 0.01
    }

    /**
     * [b] con las superficies armadas que se llaman como una de [taken] (las que trae otra versión del plano) con un nombre libre, y con él lo
     * que se dijo de ellas: si no, «Terreno» pasaba a la del diseñador.
     */
    fun free(b: PlanBase, taken: List<String>): PlanBase {
        fun low(n: String) = LandLayers.plain(n).lowercase()
        val used = taken.map(::low).toMutableSet(); val mine = b.edits.filterIsInstance<LandEdit.Surf>().map { low(it.name) }
        var out = b
        for (e in b.edits) if (e is LandEdit.Surf && !used.add(low(e.name))) {
            val n = generateSequence(1) { it + 1 }.map { Limits.cut(e.name.trim(), Built.NAME - 12) + " medida" + if (it == 1) "" else " $it" }.first { low(it) !in used && low(it) !in mine }
            used += low(n)
            val was = LandLayers.plain(e.name); val role = out.roles[was]
            out = out.copy(edits = out.edits.map { if (it === e) e.copy(name = n) else it }, roles = if (role == null) out.roles else out.roles - was + (LandLayers.plain(n) to role),
                built = out.built.mapValues { (_, k) -> k.replace(Regex("^(s:\\d+:)" + Regex.escape(e.name) + "$")) { it.groupValues[1] + n } })
        }
        return out
    }

    /** [e] como una superficie del plano; sin triángulos si con lo guardado no se puede armar. */
    fun surface(e: LandEdit.Surf): LxSurface {
        val m = runCatching { mesh(e) }.getOrNull()
        return LxSurface(e.name, "Armada en BuildLog con ${e.pts.size} puntos medidos", DoubleArray(3 * e.pts.size) { i -> val p = e.pts[i / 3]; when (i % 3) { 0 -> p.x; 1 -> p.y; else -> e.z[i / 3] } }, m?.tri ?: IntArray(0), true)
    }

    private fun tin(e: LandEdit.Surf): Tin {
        require(e.pts.size >= 3) { "Hacen falta al menos tres puntos medidos." }
        require(e.pts.size <= Built.MAX) { "Son más de ${LandObjects.count(Built.MAX)} puntos: escoge menos grupos." }
        val x0 = e.pts.minOf { it.x }; val y0 = e.pts.minOf { it.y }
        require(e.pts.maxOf { it.x } - x0 <= SPAN && e.pts.maxOf { it.y } - y0 <= SPAN) { "Los puntos están a más de 100 km unos de otros: revisa las coordenadas." }
        val x = LongArray(e.pts.size) { ((e.pts[it].x - x0) * 1000).roundToLong() }; val y = LongArray(e.pts.size) { ((e.pts[it].y - y0) * 1000).roundToLong() }
        require(x.indices.distinctBy { x[it] to y[it] }.size == x.size) { "Hay puntos repetidos en el mismo sitio." }
        return Tin(x, y)
    }

    /**
     * La triangulación de Delaunay de unos puntos en milímetros enteros, sin repetir: con enteros las cuentas son exactas y una cuadrícula
     * o unos puntos en línea no la dañan. Los puntos entran en orden de x: cada uno queda por fuera de lo armado y se une a los lados que ve.
     */
    internal class Tin(private val x: LongArray, private val y: LongArray) {
        /** Cada lado con su triángulo a la izquierda: (a, b) → la tercera punta. */
        private val apex = HashMap<Long, Int>(x.size * 8)
        /** Un lado cualquiera que sale de cada punto. */
        private val some = IntArray(x.size) { -1 }
        private val fixed = HashSet<Long>()
        private fun key(a: Int, b: Int) = (a.toLong() shl 32) or b.toLong()
        private fun at(a: Int, b: Int) = apex[key(a, b)] ?: -1

        init {
            val o = x.indices.sortedWith(compareBy({ x[it] }, { y[it] }))
            val k = (2 until o.size).firstOrNull { turn(o[0], o[1], o[it]) != 0L }
            require(k != null) { "Los puntos están todos en una línea: no forman una superficie." }
            val next = IntArray(x.size); val prev = IntArray(x.size)
            fun link(a: Int, b: Int) { next[a] = b; prev[b] = a }
            val left = turn(o[0], o[1], o[k]) > 0
            for (i in 1 until k) if (left) { add(o[i - 1], o[i], o[k]); link(o[i - 1], o[i]) } else { add(o[i], o[i - 1], o[k]); link(o[i], o[i - 1]) }
            if (left) { link(o[k - 1], o[k]); link(o[k], o[0]) } else { link(o[0], o[k]); link(o[k], o[k - 1]) }
            for (i in 1 until k) settle(o[i - 1], o[i])
            for (i in k + 1 until o.size) {
                val p = o[i]; val q = o[i - 1]; val seen = ArrayList<Int>()
                var a = q
                while (turn(a, next[a], p) < 0) { add(next[a], a, p); seen += a; seen += next[a]; a = next[a] }
                var b = q
                while (turn(prev[b], b, p) < 0) { add(b, prev[b], p); seen += b; seen += prev[b]; b = prev[b] }
                link(b, p); link(p, a)
                for (j in seen.indices step 2) settle(seen[j], seen[j + 1])
            }
        }

        private fun turn(a: Int, b: Int, c: Int): Long = (x[b] - x[a]) * (y[c] - y[a]) - (y[b] - y[a]) * (x[c] - x[a])

        private fun add(a: Int, b: Int, c: Int) {
            apex[key(a, b)] = c; apex[key(b, c)] = a; apex[key(c, a)] = b
            some[a] = b; some[b] = c; some[c] = a
        }

        /** ¿[d] cae dentro del círculo de (a, b, c), contra las manecillas? Exacto. */
        private fun inCircle(a: Int, b: Int, c: Int, d: Int): Boolean {
            val ax = x[a] - x[d]; val ay = y[a] - y[d]; val bx = x[b] - x[d]; val by = y[b] - y[d]; val cx = x[c] - x[d]; val cy = y[c] - y[d]
            val aa = ax * ax + ay * ay; val bb = bx * bx + by * by; val cc = cx * cx + cy * cy
            val p = bx * cy - by * cx; val q = cx * ay - cy * ax; val r = ax * by - ay * bx
            val u = aa.toDouble() * p; val v = bb.toDouble() * q; val w = cc.toDouble() * r
            val s = u + v + w
            if (abs(s) > 1e-14 * (abs(u) + abs(v) + abs(w))) return s > 0
            fun big(m: Long, n: Long) = BigInteger.valueOf(m).multiply(BigInteger.valueOf(n))
            return big(aa, p).add(big(bb, q)).add(big(cc, r)).signum() > 0
        }

        /** Cambia el lado (a, b) por el que une las otras dos puntas de sus dos triángulos. */
        private fun flip(a: Int, b: Int) {
            val c = at(a, b); val d = at(b, a)
            apex.remove(key(a, b)); apex.remove(key(b, a))
            add(a, d, c); add(d, b, c)
        }

        /** Deja (a, b), y lo que se mueva por él, como manda Delaunay; los lados fijos no se tocan. */
        private fun settle(a: Int, b: Int) {
            val todo = ArrayDeque(listOf(key(a, b)))
            while (todo.isNotEmpty()) {
                val e = todo.removeLast(); val p = (e shr 32).toInt(); val q = e.toInt()
                val c = at(p, q); val d = at(q, p)
                if (c < 0 || d < 0 || e in fixed || !inCircle(p, q, c, d)) continue
                flip(p, q)
                todo += key(p, d); todo += key(d, q); todo += key(q, c); todo += key(c, p)
            }
        }

        /** Obliga a que haya un lado de [a] a [b] (o varios seguidos, si pasa por otros puntos). Falso si cruza uno ya fijo: no se pone. */
        fun join(a: Int, b: Int): Boolean {
            var p = a
            while (p != b) {
                val cross = ArrayDeque<Long>()
                val q = reach(p, b, cross) ?: return false
                if (cross.isNotEmpty() && !force(p, q, cross)) return false
                fixed += key(p, q); fixed += key(q, p)
                p = q
            }
            return true
        }

        /** Desde [a] hacia [b], el primer punto que se encuentra en la línea; en [cross], los lados que hay que quitar. Nulo si uno es fijo. */
        private fun reach(a: Int, b: Int, cross: ArrayDeque<Long>): Int? {
            fun ahead(u: Int) = turn(a, b, u) == 0L && (x[u] - x[a]) * (x[b] - x[a]) + (y[u] - y[a]) * (y[b] - y[a]) > 0
            // Las puntas alrededor de a, primero contra las manecillas y, si se llega a la orilla, al otro lado.
            var u = some[a]; val from = u; var r = -1; var l = -1
            while (true) {
                if (ahead(u)) return u
                val v = at(a, u)
                if (v < 0) break
                if (turn(a, b, u) < 0 && turn(a, b, v) > 0) { r = u; l = v; break }
                u = v
                if (u == from) break
            }
            if (r < 0) { u = from
                while (true) {
                    val w = at(u, a)
                    if (w < 0) break
                    if (ahead(w)) return w
                    if (turn(a, b, w) < 0 && turn(a, b, u) > 0) { r = w; l = u; break }
                    u = w
                    if (u == from) break
                }
            }
            while (true) {
                if (r < 0 || key(r, l) in fixed) return null
                cross += key(r, l)
                val w = at(l, r)
                if (w < 0) return null
                val s = turn(a, b, w)
                if (s == 0L) return w
                if (s > 0) l = w else r = w
            }
        }

        /** Voltea los lados [cross] hasta que ninguno corte la línea de [a] a [b] (Sloan, 1993). */
        private fun force(a: Int, b: Int, cross: ArrayDeque<Long>): Boolean {
            val made = ArrayList<Long>(); var left = 20L * cross.size * cross.size + 1000
            while (cross.isNotEmpty()) {
                if (left-- <= 0) return false
                val e = cross.removeFirst(); val p = (e shr 32).toInt(); val q = e.toInt(); val c = at(p, q); val d = at(q, p)
                // Solo si los dos triángulos forman una figura sin entrantes.
                if (turn(c, d, p) >= 0L || turn(c, d, q) <= 0L) { cross += e; continue }
                flip(p, q)
                if (c != a && c != b && d != a && d != b && (turn(a, b, c) > 0) != (turn(a, b, d) > 0)) cross += key(c, d) else made += key(c, d)
            }
            fixed += key(a, b); fixed += key(b, a)
            for (e in made) settle((e shr 32).toInt(), e.toInt())
            return true
        }

        /** Cada triángulo una vez, contra las manecillas y en orden: la misma superficie siempre sale igual. */
        fun each(f: (Int, Int, Int) -> Unit) {
            for (e in apex.keys.sorted()) { val a = (e shr 32).toInt(); val b = e.toInt(); val c = apex.getValue(e); if (a < b && a < c) f(a, b, c) }
        }
    }
}
