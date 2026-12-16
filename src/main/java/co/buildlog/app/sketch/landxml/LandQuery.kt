package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.Coords
import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.P
import java.text.Normalizer
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * «Dónde estás» con los datos de un LandXML (0.25.0): abscisa y desplazamiento sobre un eje, cota de la rasante (perfil con sus
 * curvas verticales), cota del terreno (superficie TIN o perfil de terreno), corte o relleno y la sección transversal. Puro (sin
 * Android) y todo en las coordenadas del archivo (x = Este, y = Norte); las abscisas son las INTERNAS salvo [Sta.shown] y los
 * desplazamientos son POSITIVOS A LA DERECHA, como en el contrato ([LxSectionSurf]). Se prueba en el PC (`LandQueryTest`).
 */
object LandQuery {
    /** Una sección del LandXML sirve si está a menos de esto (m) de la abscisa. */
    const val NEAR = 25.0
    /** La sección cortada de la superficie: hasta esto (m) a cada lado del eje, cada [STEP] m. */
    const val HALF = 30.0
    const val STEP = 0.5

    /**
     * Dónde cae un punto sobre un eje: abscisa interna [internal], la que se muestra [shown] (con las ecuaciones de abscisa),
     * desplazamiento [off] (m; POSITIVO A LA DERECHA mirando hacia donde crecen las abscisas) y si cae entre el comienzo y el final.
     */
    class Sta(val internal: Double, val shown: Double, val off: Double, val within: Boolean)

    /** La abscisa de [p] sobre [a] (la del punto más cercano del eje); nula si el eje no tiene largo. */
    fun station(a: LxAlignment, p: P): Sta? {
        // Geom.chainage da el desplazamiento positivo a la IZQUIERDA: aquí se voltea.
        val c = Geom.chainage(a.pts, a.staStart, p) ?: return null
        return Sta(c.k, a.shown(c.k), -c.off, c.within)
    }

    // ---------- perfiles ----------

    /**
     * La cota de la rasante [pr] en la abscisa interna [sta]: entre los PVI en línea recta y, cerca de un PVI con curva vertical, la
     * parábola (asimétrica si [LxProfile.lenIn] ≠ [LxProfile.lenOut]: dos parábolas que se unen en la abscisa del PVI, con la flecha
     * e = lenIn·lenOut·(g2 − g1) / (2·(lenIn + lenOut))). Nula fuera del perfil.
     * El primer y el último PVI no tienen curva (les falta una de las dos pendientes); si dos curvas se montan, manda la primera.
     */
    fun grade(pr: LxProfile, sta: Double): Double? {
        val n = pr.size
        if (n < 2 || !sta.isFinite()) return groundAt(pr, sta)
        val s = pr.sta; val z = pr.z
        if (sta < s[0] - 1e-6 || sta > s[n - 1] + 1e-6) return null
        for (i in 1 until n - 1) {
            val li = pr.lenIn.getOrElse(i) { 0.0 }.takeIf { it.isFinite() && it > 0 } ?: 0.0
            val lo = pr.lenOut.getOrElse(i) { 0.0 }.takeIf { it.isFinite() && it > 0 } ?: 0.0
            if (li + lo <= 1e-9 || sta < s[i] - li - 1e-9 || sta > s[i] + lo + 1e-9) continue
            val g1 = slope(s, z, i - 1, i); val g2 = slope(s, z, i, i + 1)
            val e = li * lo * (g2 - g1) / (2 * (li + lo))
            val v = if (sta <= s[i]) {
                val x = sta - (s[i] - li)
                z[i] - g1 * (s[i] - sta) + if (li > 0) e * (x / li) * (x / li) else 0.0
            } else {
                val x = s[i] + lo - sta
                z[i] + g2 * (sta - s[i]) + if (lo > 0) e * (x / lo) * (x / lo) else 0.0
            }
            return v.takeIf { it.isFinite() }
        }
        return linear(s, z, sta)
    }

    /** La cota del perfil de terreno [pr] en la abscisa interna [sta]: en línea recta entre sus puntos. Nula fuera del perfil. */
    fun groundAt(pr: LxProfile, sta: Double): Double? {
        val n = pr.size
        if (n == 0 || !sta.isFinite()) return null
        if (n == 1) return pr.z[0].takeIf { it.isFinite() && abs(sta - pr.sta[0]) <= 1e-6 }
        return linear(pr.sta, pr.z, sta)
    }

    private fun slope(s: DoubleArray, z: DoubleArray, i: Int, j: Int): Double {
        val d = s[j] - s[i]
        return if (abs(d) < 1e-9) 0.0 else (z[j] - z[i]) / d
    }

    /** En línea recta entre los dos puntos de [s] que rodean [sta] (búsqueda binaria: los perfiles de terreno pueden ser largos). */
    private fun linear(s: DoubleArray, z: DoubleArray, sta: Double): Double? {
        val n = min(s.size, z.size)
        if (n == 0 || sta < s[0] - 1e-6 || sta > s[n - 1] + 1e-6) return null
        var lo = 0; var hi = n - 1
        while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (s[m] <= sta) lo = m else hi = m }
        val d = s[hi] - s[lo]
        val v = if (abs(d) < 1e-9) z[hi] else z[lo] + (z[hi] - z[lo]) * ((sta - s[lo]) / d).coerceIn(0.0, 1.0)
        return v.takeIf { it.isFinite() }
    }

    // ---------- superficies ----------

    /**
     * Índice de rejilla de una superficie: por celda, los triángulos cuya caja la toca, en dos arreglos ([start], [items]) sin un
     * objeto por triángulo. Los triángulos dañados (índices fuera, coordenadas que no son números, sin área) no entran.
     */
    class Tin internal constructor(
        private val xyz: DoubleArray, private val tri: IntArray, private val x0: Double, private val y0: Double, private val cell: Double,
        private val nx: Int, private val ny: Int, private val start: IntArray, private val items: IntArray,
    ) {
        /** Cuántas referencias de triángulo guarda (para las pruebas de memoria). */
        val refs get() = items.size
        /** Cuántas celdas tiene la rejilla (para las pruebas). */
        internal val cells get() = nx * ny
        /** Cuántos triángulos tiene la celda más llena (para las pruebas). */
        internal fun most(): Int = (0 until nx * ny).maxOfOrNull { start[it + 1] - start[it] } ?: 0

        /** La cota en [x], [y] (interpolada en el triángulo que lo contiene, con las aristas incluidas); nula fuera. */
        fun z(x: Double, y: Double): Double? {
            if (nx == 0 || !x.isFinite() || !y.isFinite()) return null
            val ix = floor((x - x0) / cell).toInt(); val iy = floor((y - y0) / cell).toInt()
            if (ix !in 0 until nx || iy !in 0 until ny) return null
            val c = iy * nx + ix
            for (k in start[c] until start[c + 1]) {
                val t = items[k] * 3
                val a = tri[t] * 3; val b = tri[t + 1] * 3; val d = tri[t + 2] * 3
                val cx = xyz[d]; val cy = xyz[d + 1]
                val ax = xyz[a] - cx; val ay = xyz[a + 1] - cy
                val bx = xyz[b] - cx; val by = xyz[b + 1] - cy
                val px = x - cx; val py = y - cy
                val det = ax * by - ay * bx
                if (abs(det) < 1e-12) continue
                val l1 = (px * by - py * bx) / det
                val l2 = (ax * py - ay * px) / det
                val l3 = 1 - l1 - l2
                if (l1 >= -EDGE && l2 >= -EDGE && l3 >= -EDGE) return l1 * xyz[a + 2] + l2 * xyz[b + 2] + l3 * xyz[d + 2]
            }
            return null
        }
    }

    /** Tolerancia (en coordenadas baricéntricas) para que un punto justo en una arista cuente. */
    private const val EDGE = 1e-9
    /** Celdas de la rejilla como máximo, y cuántas por triángulo se buscan (con eso cada celda tiene unos pocos triángulos). */
    private const val MAX_CELLS = 1 shl 20
    private const val MAX_SIDE = 4096

    private val tins = WeakHashMap<LxSurface, Tin>()

    /**
     * El índice de [s]: se arma una vez y queda guardado mientras la superficie exista. Si no cupo en la memoria, se recuerda uno
     * vacío (sin cota del terreno: la etiqueta y la hoja la omiten) y no se vuelve a intentar en cada ubicación del GPS (revisión
     * final de la 0.25.0). [make] es para las pruebas.
     */
    fun tin(s: LxSurface, make: (DoubleArray, IntArray) -> Tin = ::buildTin): Tin = synchronized(tins) {
        tins[s] ?: (try { make(s.xyz, s.tri) } catch (e: OutOfMemoryError) { NO_TIN }).also { tins[s] = it }
    }

    /** El índice de una superficie que no cupo en la memoria: no responde ninguna cota. */
    private val NO_TIN = Tin(DoubleArray(0), IntArray(0), 0.0, 0.0, 1.0, 0, 0, IntArray(1), IntArray(0))

    /** La cota de la superficie [s] en [p]; nula fuera de ella. */
    fun surfaceZ(s: LxSurface, p: P): Double? = tin(s).z(p.x, p.y)

    internal fun buildTin(xyz: DoubleArray, tri: IntArray): Tin {
        val np = xyz.size / 3
        val nt = tri.size / 3
        // Los buenos: índices dentro, números de verdad y con área. Se marcan en un arreglo de bits.
        val ok = java.util.BitSet(nt)
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        var good = 0
        fun fine(v: Int) = xyz[3 * v].isFinite() && xyz[3 * v + 1].isFinite() && xyz[3 * v + 2].isFinite()
        for (t in 0 until nt) {
            val a = tri[3 * t]; val b = tri[3 * t + 1]; val c = tri[3 * t + 2]
            if (a !in 0 until np || b !in 0 until np || c !in 0 until np || !fine(a) || !fine(b) || !fine(c)) continue
            val area = (xyz[3 * b] - xyz[3 * a]) * (xyz[3 * c + 1] - xyz[3 * a + 1]) - (xyz[3 * b + 1] - xyz[3 * a + 1]) * (xyz[3 * c] - xyz[3 * a])
            // Sin área, o con un área que no es número (coordenadas enormes de un archivo dañado): fuera.
            if (!(abs(area) >= 1e-12) || !area.isFinite()) continue
            ok.set(t); good++
            minX = min(minX, min(xyz[3 * a], min(xyz[3 * b], xyz[3 * c]))); maxX = max(maxX, max(xyz[3 * a], max(xyz[3 * b], xyz[3 * c])))
            minY = min(minY, min(xyz[3 * a + 1], min(xyz[3 * b + 1], xyz[3 * c + 1]))); maxY = max(maxY, max(xyz[3 * a + 1], max(xyz[3 * b + 1], xyz[3 * c + 1])))
        }
        if (good == 0) return Tin(xyz, tri, 0.0, 0.0, 1.0, 0, 0, IntArray(1), IntArray(0))
        val w = maxX - minX; val h = maxY - minY
        val target = (good / 2).coerceIn(1, MAX_CELLS).toDouble()
        // √w·√h y no √(w·h): con coordenadas enormes el producto se desborda. Si aun así el ancho no es un número (puntos a ±1e308),
        // todo va en una sola celda: se responde igual, solo que más despacio.
        var cell = if (w.isFinite() && h.isFinite()) max(max(sqrt(w) * sqrt(h), 1e-6) / sqrt(target), max(w, h) / MAX_SIDE).coerceAtLeast(1e-6)
        else Double.POSITIVE_INFINITY
        // Tope de referencias: unas pocas por triángulo; si los triángulos son largos y tocan muchas celdas, la rejilla se agranda.
        val cap = 4L * good + 1_000_000L
        val r = IntArray(4)
        while (true) {
            val nx = (floor(w / cell).toInt() + 1).coerceIn(1, MAX_SIDE)
            val ny = (floor(h / cell).toInt() + 1).coerceIn(1, MAX_SIDE)
            val count = IntArray(nx * ny + 1)
            var total = 0L
            var t = ok.nextSetBit(0)
            while (t >= 0) {
                cells(xyz, tri, t, minX, minY, cell, nx, ny, r)
                total += (r[2] - r[0] + 1).toLong() * (r[3] - r[1] + 1)
                if (total > cap) break
                for (iy in r[1]..r[3]) for (ix in r[0]..r[2]) count[iy * nx + ix]++
                t = ok.nextSetBit(t + 1)
            }
            if (total > cap) { cell *= 2; continue }
            // De cuántos a dónde empieza cada celda; luego se llenan.
            val start = IntArray(nx * ny + 1)
            for (c in 0 until nx * ny) start[c + 1] = start[c] + count[c]
            val fill = start.copyOf(nx * ny)
            val items = IntArray(total.toInt())
            t = ok.nextSetBit(0)
            while (t >= 0) {
                cells(xyz, tri, t, minX, minY, cell, nx, ny, r)
                for (iy in r[1]..r[3]) for (ix in r[0]..r[2]) { val c = iy * nx + ix; items[fill[c]++] = t }
                t = ok.nextSetBit(t + 1)
            }
            return Tin(xyz, tri, minX, minY, cell, nx, ny, start, items)
        }
    }

    /** Las celdas que toca la caja del triángulo [t], en [out]: ix0, iy0, ix1, iy1. */
    private fun cells(xyz: DoubleArray, tri: IntArray, t: Int, x0: Double, y0: Double, cell: Double, nx: Int, ny: Int, out: IntArray) {
        val a = 3 * tri[3 * t]; val b = 3 * tri[3 * t + 1]; val c = 3 * tri[3 * t + 2]
        val lx = min(xyz[a], min(xyz[b], xyz[c])); val hx = max(xyz[a], max(xyz[b], xyz[c]))
        val ly = min(xyz[a + 1], min(xyz[b + 1], xyz[c + 1])); val hy = max(xyz[a + 1], max(xyz[b + 1], xyz[c + 1]))
        out[0] = floor((lx - x0) / cell).toInt().coerceIn(0, nx - 1); out[1] = floor((ly - y0) / cell).toInt().coerceIn(0, ny - 1)
        out[2] = floor((hx - x0) / cell).toInt().coerceIn(0, nx - 1); out[3] = floor((hy - y0) / cell).toInt().coerceIn(0, ny - 1)
    }

    private val GROUND_WORDS = listOf("terreno", "natural", "existente", "existing", "ground")
    private val GROUND_TOKENS = setOf("eg", "tn")

    private fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT).trim()

    /** El nombre dice que es el terreno: «Terreno natural», «TN», «EG», «Existing ground»… («EG» y «TN» solo como palabra suelta). */
    fun isGround(name: String): Boolean {
        val f = fold(name)
        return GROUND_WORDS.any { it in f } || f.split(Regex("[^a-z0-9]+")).any { it in GROUND_TOKENS }
    }

    /**
     * La superficie del terreno de [data] (solo las que tienen triángulos): la que nombra un perfil de terreno de [a]; si no, la que
     * tiene en el nombre terreno, natural, existente, EG, TN, existing o ground; si no, la primera. Nula si no hay.
     */
    fun groundSurface(data: LandData, a: LxAlignment?): LxSurface? {
        val list = data.surfaces.filter { it.nTri > 0 }
        if (list.isEmpty()) return null
        val names = a?.profiles.orEmpty().filter { !it.design }.map { fold(it.name) }.filter { it.isNotEmpty() }
        for (n in names) list.firstOrNull { fold(it.name) == n }?.let { return it }
        for (n in names) list.firstOrNull { val s = fold(it.name); s.length >= 2 && s in n }?.let { return it }
        return list.firstOrNull { isGround(it.name) } ?: list.first()
    }

    // ---------- secciones ----------

    /** Una línea de la sección: desplazamientos (m; positivos a la derecha) en orden y sus cotas; un NaN corta la línea. */
    class Line(val off: DoubleArray, val z: DoubleArray) {
        /** La cota en el desplazamiento [o], en línea recta entre los dos puntos que lo rodean; nula fuera o en un corte. */
        fun at(o: Double): Double? {
            val n = min(off.size, z.size)
            if (n == 0 || !o.isFinite() || o < off[0] - 1e-6 || o > off[n - 1] + 1e-6) return null
            if (n == 1) return z[0].takeIf { it.isFinite() }
            var lo = 0; var hi = n - 1
            while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (off[m] <= o) lo = m else hi = m }
            val d = off[hi] - off[lo]
            val v = if (abs(d) < 1e-9) z[hi] else z[lo] + (z[hi] - z[lo]) * ((o - off[lo]) / d).coerceIn(0.0, 1.0)
            return v.takeIf { it.isFinite() }
        }
    }

    /**
     * La sección para dibujar: [fromFile] la del LandXML (la más cercana, en la abscisa interna [sta], llamada [name]) o, si no, el
     * terreno cortado de la superficie [surface] en la perpendicular al eje en [sta]. [ground] terreno, [design] diseño (solo en la
     * del archivo), [gradeZ] la rasante en el eje en [sta].
     */
    class Section(val sta: Double, val name: String, val fromFile: Boolean, val ground: Line?, val design: Line?, val gradeZ: Double?,
                  val surface: String?)

    /**
     * La sección de [a] en la abscisa interna [sta]: la del LandXML más cercana si está a menos de [NEAR] m; si no, el terreno de
     * [surface] cortado en la perpendicular (de −[half] a +[half] m cada [STEP] m) con la rasante en el eje. Nula si no hay ninguna.
     */
    fun section(a: LxAlignment, sta: Double, surface: LxSurface?, half: Double = HALF): Section? {
        if (!sta.isFinite()) return null
        val design = a.design()
        val near = a.sections.filter { it.surfs.isNotEmpty() && it.sta.isFinite() }.minByOrNull { abs(it.sta - sta) }?.takeIf { abs(it.sta - sta) < NEAR }
        if (near != null) {
            val grounds = near.surfs.filter { !it.design }
            val g = grounds.firstOrNull { surface != null && fold(it.name) == fold(surface.name) } ?: grounds.firstOrNull { isGround(it.name) } ?: grounds.firstOrNull()
            val d = near.surfs.firstOrNull { it.design }
            return Section(near.sta, near.name, true, g?.let { line(it) }, d?.let { line(it) }, design?.let { grade(it, near.sta) }, g?.name)
        }
        if (surface == null) return null
        val (c, dir) = along(a, sta) ?: return null
        val right = P(dir.y, -dir.x)
        val h = if (half.isFinite() && half > 0) min(half, 500.0) else HALF
        val n = (2 * h / STEP).roundToInt() + 1
        val off = DoubleArray(n) { -h + it * STEP }
        val z = DoubleArray(n) { surfaceZ(surface, c + right * off[it]) ?: Double.NaN }
        val ground = if (z.any { it.isFinite() }) Line(off, z) else null
        val gz = design?.let { grade(it, sta) }
        if (ground == null && gz == null) return null
        return Section(sta, "", false, ground, null, gz, surface.name)
    }

    /** Una superficie de una sección del archivo como línea en orden de desplazamiento (sin los puntos que no son números). */
    private fun line(s: LxSectionSurf): Line {
        val n = min(s.off.size, s.z.size)
        val idx = (0 until n).filter { s.off[it].isFinite() && s.z[it].isFinite() }.sortedBy { s.off[it] }
        return Line(DoubleArray(idx.size) { s.off[idx[it]] }, DoubleArray(idx.size) { s.z[idx[it]] })
    }

    /** El punto del eje en la abscisa interna [sta] y su dirección (de largo 1); nulo fuera del eje. */
    fun along(a: LxAlignment, sta: Double): Pair<P, P>? {
        val len = a.length
        if (a.pts.size < 2 || len <= 1e-9 || !sta.isFinite() || sta < a.staStart - 1e-6 || sta > a.staStart + len + 1e-6) return null
        return Geom.at(Geom.clean(a.pts), (sta - a.staStart).coerceIn(0.0, len))
    }

    // ---------- «Dónde estás» ----------

    /** De dónde sale una cota: la sección de diseño, la rasante en el eje, la superficie o el perfil de terreno en el eje. */
    enum class From { SECTION, AXIS, SURFACE, PROFILE }

    /**
     * Lo que se sabe de un punto sobre un eje: [sta] la abscisa; [grade] la cota de la rasante y de dónde sale ([gradeFrom]; con la
     * sección de diseño, la de la abscisa [gradeSta]); [ground] la cota del terreno y de dónde sale ([groundFrom], [surface]);
     * [section] para dibujar. [cut]: el terreno menos la rasante (positivo = corte, negativo = relleno); nulo si falta alguna.
     */
    class Where(val sta: Sta, val axis: String, val grade: Double?, val gradeFrom: From?, val gradeSta: Double?, val ground: Double?,
                val groundFrom: From?, val surface: String?, val section: Section?) {
        val cut: Double? get() = if (grade != null && ground != null) ground - grade else null
    }

    /**
     * Dónde está [p] (coordenadas del archivo) sobre el eje [a] de [data]: abscisa y desplazamiento; la rasante (si hay una sección de
     * diseño a menos de [NEAR] m que llegue a ese desplazamiento, la cota de diseño ahí corregida por la diferencia de rasante entre
     * las dos abscisas; si no, la del eje); el terreno (la superficie; si no, el perfil de terreno en el eje); y la sección. Nulo si
     * el eje no tiene largo.
     */
    fun where(data: LandData, a: LxAlignment, p: P): Where? {
        val st = station(a, p) ?: return null
        val prof = a.design()
        val onAxis = prof?.let { grade(it, st.internal) }
        val surf = groundSurface(data, a)
        // Que «Tú» quepa en la sección cortada aunque esté a más de 30 m del eje.
        val sec = section(a, st.internal, surf, max(HALF, floor(abs(st.off)) + 5))
        var grade = onAxis
        var gradeFrom = if (onAxis != null) From.AXIS else null
        var gradeSta: Double? = null
        val dz = sec?.takeIf { it.fromFile }?.design?.at(st.off)
        if (dz != null) {
            val atSec = prof?.let { grade(it, sec.sta) }
            grade = if (onAxis != null && atSec != null) dz + (onAxis - atSec) else dz
            gradeFrom = From.SECTION; gradeSta = sec.sta
        }
        val zs = surf?.let { surfaceZ(it, p) }
        val zp = if (zs == null) a.profiles.filter { !it.design }.firstNotNullOfOrNull { groundAt(it, st.internal) } else null
        val groundFrom = when { zs != null -> From.SURFACE; zp != null -> From.PROFILE; else -> null }
        return Where(st, a.name, grade, gradeFrom, gradeSta, zs ?: zp, groundFrom, surf?.name?.takeIf { zs != null }, sec)
    }

    // ---------- toques en «solo ver» ----------

    /**
     * Lo tocado en [p] (coordenadas del archivo): lo de [LandPick] (pozos, tubos, puntos) o, si no hay nada, la cota del terreno si el
     * toque cae dentro de una superficie cuyas curvas o colores se ven ([visible], por el nombre de capa). Si varias se montan, primero
     * la del terreno ([groundSurface], la misma de «Dónde estás»). Nulo si no hay nada.
     */
    fun tap(data: LandData, p: P, tol: Double, visible: (String) -> Boolean): LandPick.Hit? {
        LandPick.at(data, p, tol, visible)?.let { return it }
        val first = groundSurface(data, null)?.let { g -> data.surfaces.indexOfFirst { it === g } } ?: -1
        val order = if (first < 0) data.surfaces.indices.toList() else listOf(first) + data.surfaces.indices.filter { it != first }
        for (i in order) {
            if (!visible(LandLayers.contours(data, i)) && !visible(LandLayers.colors(data, i))) continue
            val z = surfaceZ(data.surfaces[i], p) ?: continue
            return LandPick.Hit("Cota del terreno: ${Coords.meters(z)} m", listOf("Superficie" to LandLayers.surface(data, i)), p)
        }
        return null
    }
}
