package co.buildlog.app.sketch.landxml

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Las secciones transversales como de verdad las escribe Civil 3D (0.28.0; se vio con los ejemplos públicos de Autodesk):
 *  - el diseño no viene como una línea sino en PIEZAS: formas cerradas (carpeta, base, bordillo…) y tramos sueltos, con las cotas
 *    medidas DESDE LA RASANTE y no desde el nivel del mar. Aquí se suben a su cota y se saca la línea de encima y la del fondo;
 *  - las superficies muestreadas (terreno y las del corredor) vienen con el nombre pegado a la línea de muestreo («SLG-1 - SL-5 -
 *    EG(1)») y todas como si fueran terreno;
 *  - una superficie que no llega a la sección viene con cotas 0, y las áreas de material, revueltas con las superficies.
 * Lo que ya viene como líneas de diseño (otros programas) queda igual. Puro; `LandSectionsTest`.
 */
object LandSections {
    const val TOP = "Diseño (encima)"
    const val LOW = "Diseño (fondo)"
    /** El diseño cuando la línea de encima y la del fondo son la misma. */
    const val ONE = "Diseño"
    val EDGES = setOf(TOP, LOW, ONE)

    /** Lo que sale: las secciones listas y cuántas quedaron sin diseño por no traer su rasante. */
    class Out(val sections: List<LxSection>, val noGrade: Int)

    /** [civil]: el archivo lo escribió Civil 3D (sus piezas siempre van medidas desde la rasante). [profiles]: los del eje. */
    fun clean(raw: List<LxSection>, profiles: List<LxProfile>, civil: Boolean, cancelled: () -> Boolean = { false }): Out {
        val grade = profiles.firstOrNull { it.design && it.size >= 2 }
        val pieces = raw.any { s -> s.surfs.any { it.design && (closed(it) || it.name.isBlank()) } }
        val relative = pieces && relative(raw, grade, civil)
        val short = shortNames(raw)
        var noGrade = 0
        val out = raw.mapIndexed { i, s ->
            if (i and 63 == 0 && cancelled()) throw kotlin.coroutines.cancellation.CancellationException("Lectura cancelada")
            val surfs = ArrayList<LxSectionSurf>()
            val seen = s.surfs.filter { !it.design }.map { LxSectionSurf(short[it.name] ?: it.name, false, it.off, it.z, part = if (civil) zigzag(it) else closed(it)) }
            surfs += join(seen.filter { !it.part }).filterNot { empty(it, s.surfs, grade?.let { g -> LandQuery.grade(g, s.sta) }) }
            surfs += seen.filter { it.part }
            val design = s.surfs.filter { it.design }
            if (!pieces) surfs += join(design)
            else if (design.isNotEmpty()) {
                val up = if (relative) grade?.let { LandQuery.grade(it, s.sta) } else 0.0
                if (up == null) noGrade++
                else {
                    val placed = design.map { LxSectionSurf(it.name, true, it.off, DoubleArray(it.z.size) { k -> it.z[k] + up }, part = true) }
                    surfs += lines(placed, cancelled)
                    surfs += placed
                }
            }
            LxSection(s.sta, s.name, surfs)
        }
        return Out(roles(if (pieces) sameNames(out) else out, pieces), noGrade)
    }

    /** Si en alguna sección la línea de encima y la del fondo son distintas, en todas van las dos: se escogen por el nombre para todo el eje. */
    private fun sameNames(list: List<LxSection>): List<LxSection> {
        if (list.none { s -> s.surfs.any { it.name == TOP } }) return list
        return list.map { s -> LxSection(s.sta, s.name, s.surfs.flatMap { q ->
            if (q.name == ONE && q.design && !q.part) listOf(LxSectionSurf(TOP, true, q.off, q.z), LxSectionSurf(LOW, true, q.off, q.z)) else listOf(q) }) }
    }

    private fun closed(s: LxSectionSurf): Boolean {
        val n = s.off.size
        return n > 3 && abs(s.off[0] - s.off[n - 1]) < 1e-6 && abs(s.z[0] - s.z[n - 1]) < 1e-6
    }

    /** Los desplazamientos van y vuelven: es un área (de corte, de relleno…), no una superficie. */
    private fun zigzag(s: LxSectionSurf): Boolean {
        val up = (1 until s.off.size).any { s.off[it] > s.off[it - 1] + 1e-6 }
        val down = (1 until s.off.size).any { s.off[it] < s.off[it - 1] - 1e-6 }
        return up && down
    }

    /** Todo en cota 0 cuando lo demás de la sección no lo está: Civil 3D pone eso donde la superficie no llega. */
    private fun empty(s: LxSectionSurf, all: List<LxSectionSurf>, grade: Double?) =
        s.z.all { it == 0.0 } && (abs(grade ?: 0.0) > 0.5 || all.any { o -> !o.design && o.z.any { abs(it) > 0.5 } })

    /** ¿Las cotas de las piezas van medidas desde la rasante? En Civil 3D, siempre; en otros, si el diseño en el eje queda más cerca de 0 que de la rasante. */
    private fun relative(raw: List<LxSection>, grade: LxProfile?, civil: Boolean): Boolean {
        if (civil) return true
        if (grade == null) return false
        var zero = 0.0; var near = 0.0
        for (s in raw) {
            val g = LandQuery.grade(grade, s.sta) ?: continue
            val (q, i) = s.surfs.filter { it.design }.flatMap { q -> q.off.indices.map { q to it } }.minByOrNull { (q, i) -> abs(q.off[i]) } ?: continue
            val m = q.z[i]
            zero += abs(m); near += abs(m - g)
        }
        return zero < near
    }

    /**
     * «SLG-1 - SL-5 - EG(1)» → «EG»: se quita el número del final y, del comienzo, lo que cambia de una sección a otra (el grupo y la
     * línea de muestreo). Un nombre que ya se repite igual en las secciones queda como está.
     */
    private fun shortNames(raw: List<LxSection>): Map<String, String> {
        val names = raw.flatMap { s -> s.surfs.filter { !it.design }.map { it.name }.distinct() }
        val count = names.groupingBy { it }.eachCount()
        val number = Regex("\\(\\d+\\)$")
        fun tails(n: String): List<String> {
            val b = n.replace(number, "").trim()
            return listOf(b) + Regex(" - ").findAll(b).map { b.substring(it.range.last + 1) }.filter { it.isNotBlank() }
        }
        val odd = count.filter { it.value == 1 && " - " in it.key }.keys
        val shared = odd.flatMap { tails(it).distinct() }.groupingBy { it }.eachCount()
        return odd.associateWith { n ->
            val t = tails(n)
            // Con una sola sección no hay con qué comparar: se quita «grupo - SL-n - ».
            t.firstOrNull { (shared[it] ?: 0) > 1 } ?: t[0].replace(Regex("^.* - SL-\\d+ - "), "")
        }
    }

    /** Los pedazos de una misma línea (izquierda y derecha, o punto por punto) en una sola, si no se montan. */
    private fun join(list: List<LxSectionSurf>): List<LxSectionSurf> {
        if (list.size < 2) return list
        return list.groupBy { it.name }.flatMap { (name, g) ->
            if (g.size < 2) return@flatMap g
            val by = g.sortedBy { it.off.min() }
            if ((1 until by.size).any { by[it].off.min() < by[it - 1].off.max() - 1e-6 }) return@flatMap g
            val pts = ArrayList<Pair<Double, Double>>(); var before: LxSectionSurf? = null
            for (s in by) {
                // Un separador entre las dos calzadas no es diseño: ahí se corta. Si uno de los dos llega al eje es el mismo carril (hay
                // programas que escriben el punto del eje una sola vez), y los que dan punto por punto van seguidos.
                before?.let { b ->
                    val l = b.off.max(); val r = s.off.min()
                    if (s.design && b.off.size > 1 && s.off.size > 1 && r - l > 0.01 && abs(l) > 0.01 && abs(r) > 0.01) pts += (l + r) / 2 to Double.NaN
                }
                for (i in LandQuery.order(s.off)) pts += s.off[i] to s.z[i]
                before = s
            }
            listOf(LxSectionSurf(name, g[0].design, DoubleArray(pts.size) { pts[it].first }, DoubleArray(pts.size) { pts[it].second }))
        }
    }

    /** La línea de encima y la del fondo de las piezas [parts] (una sola si son la misma). */
    private fun lines(parts: List<LxSectionSurf>, cancelled: () -> Boolean): List<LxSectionSurf> {
        val top = edge(parts, true, cancelled) ?: return emptyList()
        val low = edge(parts, false, cancelled) ?: return emptyList()
        val same = top.off.contentEquals(low.off) && top.z.indices.all { !(abs(top.z[it] - low.z[it]) > 1e-3) }
        return if (same) listOf(LxSectionSurf(ONE, true, top.off, top.z)) else listOf(LxSectionSurf(TOP, true, top.off, top.z), LxSectionSurf(LOW, true, low.off, low.z))
    }

    /**
     * El borde de encima ([up]) o el del fondo de las piezas. Entre dos desplazamientos seguidos manda el tramo más alto (o el más
     * bajo) a la mitad; un escalón a plomo queda con dos puntos en el mismo sitio y donde no hay nada va un NaN que corta la línea.
     * shortcut: dos tramos que se cruzan entre dos vértices se toman por el de la mitad; hallar el cruce si se ve que hace falta.
     */
    private fun edge(parts: List<LxSectionSurf>, up: Boolean, cancelled: () -> Boolean): LandQuery.Line? {
        // Tramos de izquierda a derecha: x0, z0, x1, z1.
        val seg = ArrayList<DoubleArray>()
        for (p in parts) for (i in 1 until p.off.size) {
            val a = p.off[i - 1]; val b = p.off[i]
            if (abs(a - b) < 1e-4) continue
            seg += if (a < b) doubleArrayOf(a, p.z[i - 1], b, p.z[i]) else doubleArrayOf(b, p.z[i], a, p.z[i - 1])
        }
        if (seg.isEmpty()) return null
        seg.sortBy { it[0] }
        val xs = ArrayList<Double>()
        for (x in seg.flatMap { listOf(it[0], it[2]) }.sorted()) if (xs.isEmpty() || x - xs.last() > 1e-3) xs += x
        if (xs.size < 2) return null
        val off = ArrayList<Double>(); val z = ArrayList<Double>()
        fun add(o: Double, v: Double) {
            if (off.isNotEmpty() && off.last() == o && (z.last() == v || abs(z.last() - v) < 1e-4)) return
            off += o; z += v
        }
        fun at(s: DoubleArray, x: Double) = s[1] + (s[3] - s[1]) * ((x - s[0]) / (s[2] - s[0])).coerceIn(0.0, 1.0)
        // Los tramos que pasan por aquí: entran en orden y salen al acabarse (sección de miles de piezas).
        val live = ArrayList<DoubleArray>(); var next = 0
        for (i in 1 until xs.size) {
            if (i and 255 == 0 && cancelled()) throw kotlin.coroutines.cancellation.CancellationException("Lectura cancelada")
            val a = xs[i - 1]; val b = xs[i]; val m = (a + b) / 2
            while (next < seg.size && seg[next][0] <= m) live += seg[next++]
            live.removeAll { it[2] < m }
            var best: DoubleArray? = null; var bz = 0.0
            for (s in live) {
                val v = at(s, m)
                if (best == null || (if (up) v > bz else v < bz)) { best = s; bz = v }
            }
            if (best == null) add(m, Double.NaN) else { add(a, at(best, a)); add(b, at(best, b)) }
        }
        return LandQuery.Line(off.toDoubleArray(), z.toDoubleArray())
    }

    /**
     * Cuáles de las superficies muestreadas son del diseño. Con piezas de diseño: las que van pegadas a la línea de encima o a la del
     * fondo (así «Corridor surface», que era el terreno, no se confunde por el nombre). Sin piezas: por el nombre.
     */
    private fun roles(sections: List<LxSection>, pieces: Boolean): List<LxSection> {
        val names = sections.flatMap { s -> s.surfs.filter { !it.design && !it.part }.map { it.name } }.distinct()
        if (names.isEmpty()) return sections
        val design = names.filter { n ->
            if (LandQuery.isGround(n)) return@filter false
            if (!pieces) return@filter LandQuery.isDesign(n)
            val d = ArrayList<Double>()
            for (s in sections) {
                val q = s.surfs.firstOrNull { it.name == n && !it.design } ?: continue
                val line = LandQuery.Line(q.off, q.z)
                val edges = s.surfs.filter { it.design && !it.part }.map { LandQuery.Line(it.off, it.z) }
                d += edges.mapNotNull { e ->
                    val lo = e.off.first(); val hi = e.off.last()
                    listOf(0.3, 0.5, 0.7).mapNotNull { f -> val o = lo + (hi - lo) * f; e.at(o)?.let { a -> line.at(o)?.let { b -> abs(a - b) } } }.maxOrNull()
                }.minOrNull() ?: continue
            }
            d.isNotEmpty() && d.sorted()[d.size / 2] < 0.05
        }.toSet()
        if (design.isEmpty()) return sections
        return sections.map { s -> LxSection(s.sta, s.name, s.surfs.map { if (!it.design && !it.part && it.name in design) LxSectionSurf(it.name, true, it.off, it.z) else it }) }
    }

    /**
     * El ancho del corredor en la sección [s] (desplazamientos del primero y del último punto de sus piezas o de sus áreas de material),
     * o nulo si no trae. Una superficie muestreada sigue más allá del corredor, y ahí ya no es de la vía: se comprobó con los
     * ejemplos de Autodesk que Civil 3D solo cuenta este ancho.
     */
    fun extent(s: LxSection): Pair<Double, Double>? {
        val o = s.surfs.filter { it.part }.flatMap { listOf(it.off.min(), it.off.max()) }
        return if (o.isEmpty()) null else o.min() to o.max()
    }

    /** Área (m²) de corte (el terreno [g] encima del diseño [d]) y de relleno, en el ancho donde están los dos ([width]). */
    class Areas(val cut: Double, val fill: Double, val width: Double)

    fun areas(g: LandQuery.Line, d: LandQuery.Line): Areas {
        val xs = (g.off.asIterable() + d.off.asIterable()).filter { it.isFinite() }.sorted()
        var cut = 0.0; var fill = 0.0; var width = 0.0
        for (i in 1 until xs.size) {
            val a = xs[i - 1]; val b = xs[i]; val w = b - a
            if (w < 1e-9) continue
            // Por dentro del tramo (los dos son rectos ahí): un escalón a plomo en la punta no cuenta para el tramo de al lado.
            val p = a + w * 0.25; val q = a + w * 0.75
            val gp = g.at(p); val gq = g.at(q); val dp = d.at(p); val dq = d.at(q)
            if (gp == null || gq == null || dp == null || dq == null) continue
            val hp = gp - dp; val hq = gq - dq
            val h0 = hp - (hq - hp) / 2; val h1 = hq + (hq - hp) / 2
            width += w
            if (h0 >= 0 && h1 >= 0) cut += w * (h0 + h1) / 2
            else if (h0 <= 0 && h1 <= 0) fill -= w * (h0 + h1) / 2
            else {
                val t = h0 / (h0 - h1)
                val one = abs(h0) * w * t / 2; val two = abs(h1) * w * (1 - t) / 2
                if (h0 > 0) { cut += one; fill += two } else { fill += one; cut += two }
            }
        }
        return Areas(max(cut, 0.0), max(fill, 0.0), min(width, 1e9))
    }
}
