package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.dxfin.DArr
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfGeo
import co.buildlog.app.sketch.dxfin.DxfInfo
import co.buildlog.app.sketch.dxfin.DxfLayer
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfText
import co.buildlog.app.sketch.dxfin.IArr
import co.buildlog.app.sketch.dxfin.LineStyle
import co.buildlog.app.sketch.dxfin.PlanMissing
import co.buildlog.app.sketch.dxfin.Polys
import co.buildlog.app.sketch.dxfin.Pts
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * El dibujo del plano a partir de los datos de un LandXML (0.25.0): el mismo [DxfDrawing] de los DXF, así «Capas», el recorte y
 * las medidas siguen sirviendo. Capas ([LandLayers]): ejes; marcas y rótulos de abscisa (la que se MUESTRA, con las ecuaciones);
 * de cada superficie, curvas de nivel (se ven al abrir) y colores por cota (apagados al abrir); tuberías; pozos y estructuras;
 * puntos; parcelas; líneas de rasgo. Solo las capas que tienen algo.
 *
 * Topes ([DxfLimits]): el total de polilíneas, puntos y textos no pasa [DxfLimits.maxEntities], ni sus vértices
 * [DxfLimits.maxVertices], ni los textos [DxfLimits.maxTexts]. Primero entra lo de la obra (ejes, tuberías, pozos, puntos,
 * parcelas, líneas), luego las curvas (las maestras antes que las demás) y al final los colores; lo que no cabe se avisa.
 */
object LandDrawing {
    /** La versión que va en [DxfInfo.version] de un plano de LandXML (la usa «Lo que el plano no muestra»). */
    const val VERSION = PlanMissing.LANDXML

    // Colores del dibujo (RGB del plano, no del tema de la app).
    private const val C_AXES = 0xFF0000
    private const val C_STATIONS = 0xFF0000
    private const val C_CONTOURS = 0xA0522D
    private const val C_PIPES = 0x0070FF
    private const val C_STRUCTS = 0x0040A0
    private const val C_POINTS = 0xD000D0
    private const val C_PARCELS = 0x7A7A00
    private const val C_LINES = 0xFF8000

    /** Alturas de texto (m del plano): rótulos de abscisa, nombre del eje, cotas de las curvas, nombres y puntos. */
    const val H_STATION = 2.0
    const val H_AXIS = 2.5
    const val H_CONTOUR = 1.0
    const val H_NAME = 1.5
    const val H_POINT = 0.8

    /** Marcas de abscisa cada [TICK] m (abscisa mostrada); las de cada [MAJOR] m, más largas y con rótulo. */
    const val TICK = 20.0
    const val MAJOR = 100.0
    /** Media marca (m), corta y larga. */
    const val TICK_HALF = 1.0
    const val MAJOR_HALF = 2.0
    /** Un rótulo de cada 100 m no va a menos de esto (m) del comienzo, del final o de una ecuación (se montarían). */
    private const val LABEL_GAP = 10.0
    /** Rótulos de cota de las maestras: el primero a [CONTOUR_LABEL_FIRST] m del comienzo y luego cada [CONTOUR_LABEL_STEP] m. */
    const val CONTOUR_LABEL_FIRST = 30.0
    const val CONTOUR_LABEL_STEP = 150.0
    /** Simplificación de las curvas de nivel (m). */
    const val CONTOUR_TOL = 0.02
    /** El ancho de un pozo que no lo trae (m). */
    const val STRUCT_SIZE = 1.2
    /** Lados del círculo de un pozo. */
    private const val CIRCLE_SIDES = 24
    /**
     * Rellenos de los colores de una superficie (la vista pinta a lo sumo 60.000 rellenos por cuadro): con más triángulos, los
     * colores van en una rejilla de cuadros.
     */
    const val MAX_COLOR_FILLS = 50_000
    /** Menos cuadros que esto en la rejilla de colores no se dibujan (no se distingue nada). */
    private const val MIN_COLOR_CELLS = 2_000
    /** Largo máximo de un texto del archivo en el plano. */
    private const val MAX_TEXT = 80

    // Armada una sola vez: en Android armar una expresión regular es lento y esto va por cada texto.
    private val SPACES = Regex("\\s+")

    private val THIN = LineStyle.DEFAULT
    private val THICK = LineStyle.of(0, 50)
    private val FILLED = LineStyle.of(0, LineStyle.LW_DEFAULT, LineStyle.FILL or LineStyle.NOLINE)

    // Lo que puede quedar por fuera, en el aviso (singular y plural).
    private const val L_AXIS = 0
    private const val L_TICK = 1
    private const val L_PIPE = 2
    private const val L_STRUCT = 3
    private const val L_POINT = 4
    private const val L_PARCEL = 5
    private const val L_LINE = 6
    private const val L_TEXT = 7
    private val WHAT = arrayOf("eje" to "ejes", "marca de abscisa" to "marcas de abscisa", "tubo" to "tubos", "pozo" to "pozos",
        "punto" to "puntos", "parcela" to "parcelas", "línea de rasgo" to "líneas de rasgo", "texto" to "textos")

    /**
     * El dibujo de [data] con los topes [limits]. [cancelled] (revisión final de la 0.25.0: «Cancelar» no paraba aquí) se consulta
     * en cada superficie y cada cota, y cada [CHECK_EVERY] triángulos al armar la superficie, sacarle curvas o colores: si da
     * verdadero, se corta con [CancellationException].
     */
    fun build(data: LandData, limits: DxfLimits = DxfLimits(), cancelled: () -> Boolean = { false }): DxfDrawing = make(data, limits, null, cancelled)

    /**
     * Lo mismo; [hook] es solo para las pruebas: se llama antes de cada superficie en cada pasada (0 maestras, 1 las demás
     * curvas, 2 colores) y puede tirar un [OutOfMemoryError] de mentira.
     */
    internal fun build(data: LandData, limits: DxfLimits, hook: ((surface: Int, phase: Int) -> Unit)?): DxfDrawing = make(data, limits, hook) { false }

    private fun make(data: LandData, limits: DxfLimits, hook: ((surface: Int, phase: Int) -> Unit)?, cancelled: () -> Boolean): DxfDrawing {
        val t0 = System.nanoTime()
        val names = ArrayList<String>(); val colors = ArrayList<Int>(); val offs = ArrayList<Boolean>()
        fun layer(n: String, rgb: Int, off: Boolean = false): Int { names += n; colors += rgb; offs += off; return names.size - 1 }
        val lAxes = layer(LandLayers.AXES, C_AXES)
        val lSta = layer(LandLayers.STATIONS, C_STATIONS)
        val nS = data.surfaces.size
        val lCurves = IntArray(nS); val lColors = IntArray(nS)
        for (i in 0 until nS) {
            lCurves[i] = layer(LandLayers.contours(data, i), C_CONTOURS)
            lColors[i] = layer(LandLayers.colors(data, i), LandContours.RAMP[2], off = true)
        }
        val lPipes = layer(LandLayers.PIPES, C_PIPES)
        val lStructs = layer(LandLayers.STRUCTS, C_STRUCTS)
        val lPoints = layer(LandLayers.POINTS, C_POINTS)
        val lParcels = layer(LandLayers.PARCELS, C_PARCELS)
        val lLines = layer(LandLayers.LINES, C_LINES)

        val o = Out(limits, names.size)
        // Lo de la obra primero.
        axes(data, o, lAxes, lSta)
        pipes(data, o, lPipes)
        structs(data, o, lStructs)
        points(data, o, lPoints)
        lines(data, o, lParcels, lLines)

        // Las superficies (revisión de la tarea 3), de a una en memoria y con el orden de los topes entre todas: primero las
        // maestras de todas, luego las demás curvas de todas y al final los colores. Con varias superficies, cada pasada vuelve
        // a armar la de turno en vez de guardarlas todas a la vez.
        val sf = Array(nS) { Surf(LandLayers.surface(data, it)) }
        val maxTri = maxTriangles(limits)
        for (i in 0 until nS) {
            val s = data.surfaces[i]
            // Antes de reservar nada: una superficie de más triángulos (o vértices) que el tope no se arma.
            if (s.nTri > maxTri || s.nPts > maxTri) {
                sf[i].skip = true
                o.leftOut += s.nTri
                sf[i].lost += "La superficie «${sf[i].name}» es muy grande para este teléfono (${PlanMissing.fmt(s.nTri)} triángulos): " +
                    "no se dibujaron sus curvas de nivel ni sus colores por cota."
            }
        }
        var cur: LandTin? = null; var curI = -1
        var full = false
        for (phase in 0 until 3) for (i in 0 until nS) {
            stopIf(cancelled)
            val st = sf[i]
            if (st.skip || st.failed) continue
            try {
                hook?.invoke(i, phase)
                // Ya no caben curvas: las de esta superficie quedan por fuera sin armarla.
                if (phase < 2 && full) { st.notDrawn(phase == 0); continue }
                val twins = phase < 2
                val have = cur
                val tin = if (curI == i && have != null && (have.hasTwins || !twins)) have else {
                    cur = null; curI = -1 // la anterior se suelta antes de armar la siguiente
                    LandTin.of(data.surfaces[i], twins, cancelled).also { cur = it; curI = i }
                }
                if (tin == null) { st.skip = true; continue } // ningún triángulo sano
                if (phase < 2) full = contourPass(st, tin, phase == 0, o, lCurves[i], cancelled)
                else colorsOf(st, tin, o, lColors[i], cancelled)
            } catch (e: OutOfMemoryError) {
                // Último recurso: esa superficie (sus curvas y sus colores) se quita; lo demás sigue.
                cur = null; curI = -1
                st.failed = true
            }
        }
        cur = null
        val msgs = ArrayList<String>()
        var curves = 0
        for ((i, st) in sf.withIndex()) {
            if (st.failed) {
                o.per[lCurves[i]] = 0; o.per[lColors[i]] = 0
                o.lost += "La superficie «${st.name}» no cupo en la memoria del teléfono: no se dibujaron sus curvas de nivel ni sus colores por cota."
                continue
            }
            o.lost += st.lost
            if (st.left) {
                o.leftOut += st.levelsLeft
                o.lost += if (st.mastersOk && !st.step.isNaN()) "La superficie «${st.name}» es muy grande para este teléfono: se ven solo las curvas de " +
                    "nivel de cada ${LandContours.label(st.step * LandContours.MASTER_EVERY, st.step)} m."
                else "La superficie «${st.name}» es muy grande para este teléfono: no se dibujaron todas sus curvas de nivel."
            }
            st.colorLost?.let { o.lost += it }
            msgs += st.notes
            curves += st.curves
        }

        // Los avisos de los topes: lo de la obra que no cupo, primero. El primero de lo que quedó por fuera va en [DxfInfo.limit]
        // (como en un DXF); los demás, con los del lector, en los avisos.
        val left = WHAT.indices.filter { o.left[it] > 0 }.map { val (one, many) = WHAT[it]; val n = o.left[it]; "${PlanMissing.fmt(n)} ${if (n == 1) one else many}" }
        val lost = ArrayList<String>()
        if (left.isNotEmpty()) lost += "El archivo es muy grande para este teléfono: quedaron por fuera ${and(left)}."
        lost += o.lost
        val limitMsg = lost.firstOrNull()
        val warnings = data.warnings + lost.drop(1) + msgs

        // Solo las capas que tienen algo (las de una superficie que no cupo en la memoria se sacan del todo).
        val map = IntArray(names.size) { -1 }
        val layers = ArrayList<DxfLayer>()
        for (i in names.indices) if (o.per[i] > 0) {
            map[i] = layers.size
            layers += DxfLayer(names[i], colors[i], offs[i], false).also { it.count = o.per[i] }
        }
        o.compact(map)
        val texts = o.texts.filter { map[it.layer] >= 0 }.map { DxfText(it.x, it.y, it.h, it.rot, it.s, map[it.layer], it.rgb, it.ha, it.va) }
        o.start.add(o.xy.n / 2)
        val polys = Polys(o.xy.a, o.start.a, o.lay.a, o.rgb.a, o.lay.n, o.sty.a)
        val pts = Pts(o.pxy.a, o.play.a, o.prgb.a, o.play.n)

        val counts = LinkedHashMap<String, Int>()
        fun count(k: String, n: Int) { if (n > 0) counts[k] = n }
        count("Ejes", data.alignments.size)
        count("Perfiles", data.alignments.sumOf { it.profiles.size })
        count("Secciones transversales", data.alignments.sumOf { it.sections.size })
        count("Superficies", nS)
        count("Triángulos", data.surfaces.sumOf { it.nTri })
        count("Curvas de nivel", curves)
        count("Tubos", data.pipes.size)
        count("Pozos y estructuras", data.structs.size)
        count("Puntos", data.points.size)
        count("Parcelas", data.lines.count { it.parcel })
        count("Líneas de rasgo", data.lines.count { !it.parcel })
        val info = DxfInfo(VERSION, "UTF-8", 6, null, null, counts, data.notShown.filterValues { it > 0 }, 0, 0, o.leftOut, limitMsg,
            data.truncated, warnings, readMs = (System.nanoTime() - t0) / 1_000_000)
        return DxfDrawing(layers, polys, pts, texts, info, LandGeo.of(data.epsg), land = data)
    }

    /**
     * Tope de triángulos (y de vértices) de una superficie, del mismo orden que el de vértices del plano: más que eso no se arma
     * (sus curvas piden unos 32 bytes por triángulo mientras se arman). Es un tope de memoria, no de dibujo: con topes de dibujo
     * más chicos que los de fábrica (las pruebas) no baja de [MIN_TRI_CEILING], unos 16 MB.
     */
    internal fun maxTriangles(limits: DxfLimits) = max(limits.maxVertices, MIN_TRI_CEILING)
    internal const val MIN_TRI_CEILING = 500_000

    /** Cómo va cada superficie en las pasadas de [build]. */
    private class Surf(val name: String) {
        /** No se arma: pasa del tope o no tiene triángulos sanos. */
        var skip = false
        /** No cupo en la memoria: se quita entera. */
        var failed = false
        /** El intervalo de sus curvas (NaN hasta armarla). */
        var step = Double.NaN
        var mastersOk = true
        /** Quedaron curvas por fuera ([levelsLeft] cotas, o más si no se alcanzó a armar). */
        var left = false
        var levelsLeft = 0
        var curves = 0
        val lost = ArrayList<String>()
        var colorLost: String? = null
        val notes = ArrayList<String>()

        fun leftLevel(master: Boolean) { left = true; levelsLeft++; if (master) mastersOk = false }
        /** Las curvas de una pasada (las maestras con [masters]) no se alcanzaron a buscar. */
        fun notDrawn(masters: Boolean) { left = true; levelsLeft++; if (masters) mastersOk = false }
    }

    /** El radio con que se dibuja (y se toca) un pozo: la mitad de su ancho, o de [STRUCT_SIZE] si no lo trae o es raro. */
    internal fun radius(s: LxStruct): Double = (s.size?.takeIf { it.isFinite() && it >= 0.05 && it <= 50.0 } ?: STRUCT_SIZE) / 2

    /** Un punto con coordenadas de verdad (no NaN ni cifras de un archivo dañado). */
    internal fun ok(p: P) = p.x.isFinite() && p.y.isFinite() && abs(p.x) <= LandTin.MAX_XY && abs(p.y) <= LandTin.MAX_XY

    /** «a, b y c». */
    private fun and(l: List<String>) = if (l.size <= 1) l.joinToString("") else l.dropLast(1).joinToString(", ") + " y " + l.last()

    /** Los puntos sanos de [pts] en [xy] (sin repetidos seguidos) y lo recorrido hasta cada uno en [cum] (si no es nulo). */
    private fun clean(pts: List<P>, xy: DArr, cum: DArr?) {
        xy.clear(); cum?.clear()
        var d = 0.0
        for (p in pts) {
            if (!ok(p)) continue
            if (xy.n >= 2) {
                val l = hypot(p.x - xy.a[xy.n - 2], p.y - xy.a[xy.n - 1])
                if (l <= 1e-9) continue
                d += l
            }
            xy.add(p.x); xy.add(p.y); cum?.add(d)
        }
    }

    private fun axes(data: LandData, o: Out, lAxes: Int, lSta: Int) {
        val xy = DArr(); val cum = DArr()
        val drawn = BooleanArray(data.alignments.size)
        for ((i, a) in data.alignments.withIndex()) {
            clean(a.pts, xy, null)
            if (xy.n < 4) continue
            if (o.line(xy.a, 0, xy.n / 2, lAxes, C_AXES, THICK)) drawn[i] = true else o.miss(L_AXIS)
        }
        // Las abscisas después de todos los ejes: un eje larguísimo no deja sin dibujar a los demás.
        for ((i, a) in data.alignments.withIndex()) {
            if (!drawn[i]) continue
            clean(a.pts, xy, cum)
            stations(a, xy, cum, o, lSta)
        }
    }

    /** Dónde va la abscisa interna que está a [d] m del comienzo del eje [xy]: el punto y la dirección del eje ahí. */
    private class Along(val xy: DArr, val cum: DArr) {
        var x = 0.0; var y = 0.0; var tx = 1.0; var ty = 0.0
        fun at(d: Double) {
            val n = cum.n
            var lo = 0; var hi = n - 1
            while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (cum.a[m] <= d) lo = m else hi = m }
            val l = cum.a[hi] - cum.a[lo]
            val f = if (l > 0) ((d - cum.a[lo]) / l).coerceIn(0.0, 1.0) else 0.0
            val x0 = xy.a[2 * lo]; val y0 = xy.a[2 * lo + 1]; val x1 = xy.a[2 * hi]; val y1 = xy.a[2 * hi + 1]
            x = x0 + f * (x1 - x0); y = y0 + f * (y1 - y0)
            if (l > 0) { tx = (x1 - x0) / l; ty = (y1 - y0) / l }
        }
    }

    /**
     * Las marcas del eje [a]: cada [TICK] m de la abscisa mostrada (con las ecuaciones), las de [MAJOR] m más largas y con su
     * rótulo; el comienzo, el final y cada ecuación («K0+400 = K0+500») siempre; el nombre del eje antes del comienzo.
     */
    private fun stations(a: LxAlignment, xy: DArr, cum: DArr, o: Out, l: Int) {
        val n = cum.n
        val s0 = if (a.staStart.isFinite() && abs(a.staStart) < 1e9) a.staStart else 0.0
        val end = s0 + cum.a[n - 1]
        val at = Along(xy, cum)
        // Los tramos entre ecuaciones: en cada uno la abscisa mostrada crece igual que la interna.
        val cuts = (listOf(s0) + a.eqs.map { it.internal }.filter { it.isFinite() && it > s0 + 1e-6 && it < end - 1e-6 }.sorted().distinct() + end)
        val base = cuts.map { shown(a, it) }

        fun tick(s: Double, major: Boolean, label: String?): Boolean {
            at.at(s - s0)
            val nx = -at.ty; val ny = at.tx
            val h = if (major) MAJOR_HALF else TICK_HALF
            if (!o.seg(at.x - nx * h, at.y - ny * h, at.x + nx * h, at.y + ny * h, l, C_STATIONS, THIN)) { o.miss(L_TICK); return false }
            if (label != null) {
                val deg = Math.toDegrees(atan2(ny, nx))
                val r = Geom.readable(deg)
                val flip = cos(Math.toRadians(deg - r)) < 0
                if (!o.text(at.x + nx * (h + 0.5), at.y + ny * (h + 0.5), H_STATION, r, label, l, C_STATIONS, if (flip) 2 else 0, 2)) o.miss(L_TEXT)
            }
            return true
        }

        // El nombre, antes del comienzo y en la dirección del eje.
        if (a.name.isNotBlank()) {
            at.at(0.0)
            val deg = Math.toDegrees(atan2(at.ty, at.tx))
            val r = Geom.readable(deg)
            val flip = cos(Math.toRadians(deg - r)) < 0
            if (!o.text(at.x - at.tx * 1.0, at.y - at.ty * 1.0, H_AXIS, r, a.name, l, C_STATIONS, if (flip) 0 else 2, 2)) o.miss(L_TEXT)
        }
        if (!tick(s0, true, sta(base[0]))) return
        for (k in 1 until cuts.size - 1) {
            val before = sta(base[k - 1] + (cuts[k] - cuts[k - 1])); val after = sta(base[k])
            if (!tick(cuts[k], true, if (before != null && after != null) "$before = $after" else null)) return
        }
        if (!tick(end, true, sta(shown(a, end)))) return
        for (r in 0 until cuts.size - 1) {
            val from = cuts[r]; val to = cuts[r + 1]; val b = base[r]
            if (!b.isFinite() || abs(b) > 1e9) continue
            var k = ceil(b / TICK - 1e-9).toLong()
            val kEnd = floor((b + (to - from)) / TICK + 1e-9).toLong()
            while (k <= kEnd) {
                val v = k * TICK
                val s = from + (v - b)
                k++
                if (s - from < 1e-6 || to - s < 1e-6) continue // el comienzo, el final y las ecuaciones ya tienen la suya
                val major = abs(v / MAJOR - Math.round(v / MAJOR)) < 1e-9
                val label = if (major && cuts.none { abs(it - s) < LABEL_GAP }) Geom.abscisa(v) else null
                if (!tick(s, major, label)) { o.miss(L_TICK, (kEnd - k + 1).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()); return }
            }
        }
    }

    /** La abscisa mostrada de la interna [s] (la del modelo, con sus ecuaciones). */
    private fun shown(a: LxAlignment, s: Double) = a.shown(s)

    /** «K0+100»; nulo si la abscisa no es un número de verdad (ecuaciones dañadas). */
    private fun sta(v: Double) = if (v.isFinite() && abs(v) < 1e9) Geom.abscisa(v) else null

    private fun pipes(data: LandData, o: Out, l: Int) {
        for (p in data.pipes) {
            if (!ok(p.a) || !ok(p.b)) continue
            if (!o.seg(p.a.x, p.a.y, p.b.x, p.b.y, l, C_PIPES, THICK)) o.miss(L_PIPE)
        }
    }

    private fun structs(data: LandData, o: Out, l: Int) {
        val ring = DoubleArray(2 * (CIRCLE_SIDES + 1))
        for (s in data.structs) {
            if (!ok(s.at)) continue
            val r = radius(s)
            for (k in 0..CIRCLE_SIDES) {
                val t = 2 * Math.PI * k / CIRCLE_SIDES
                ring[2 * k] = s.at.x + r * cos(t); ring[2 * k + 1] = s.at.y + r * sin(t)
            }
            ring[2 * CIRCLE_SIDES] = ring[0]; ring[2 * CIRCLE_SIDES + 1] = ring[1]
            if (!o.line(ring, 0, CIRCLE_SIDES + 1, l, C_STRUCTS, THICK)) { o.miss(L_STRUCT); continue }
            if (!o.text(s.at.x + r + 0.4, s.at.y, H_NAME, 0.0, s.name, l, C_STRUCTS, 0, 2)) o.miss(L_TEXT)
        }
    }

    private fun points(data: LandData, o: Out, l: Int) {
        for (p in data.points) {
            if (!ok(p.at)) continue
            if (!o.point(p.at.x, p.at.y, l, C_POINTS)) { o.miss(L_POINT); continue }
            val code = p.code.trim()
            val label = when {
                p.name.isBlank() -> code
                code.isEmpty() || code == p.name.trim() -> p.name
                else -> "${p.name} ($code)"
            }
            if (!o.text(p.at.x + 0.3, p.at.y + 0.3, H_POINT, 0.0, label, l, C_POINTS, 0, 1)) o.miss(L_TEXT)
        }
    }

    private fun lines(data: LandData, o: Out, lParcels: Int, lLines: Int) {
        val xy = DArr()
        for (ln in data.lines) {
            clean(ln.pts, xy, null)
            var n = xy.n / 2
            if (n < 2) continue
            if (ln.parcel) {
                if (n < 3) continue
                // Cerrada: termina donde empieza.
                if (xy.a[0] != xy.a[2 * n - 2] || xy.a[1] != xy.a[2 * n - 1]) { xy.add(xy.a[0]); xy.add(xy.a[1]); n++ }
                if (!o.line(xy.a, 0, n, lParcels, C_PARCELS, THIN)) { o.miss(L_PARCEL); continue }
                centroid(xy, n - 1)?.let { c -> if (!o.text(c.x, c.y, H_NAME, 0.0, ln.name, lParcels, C_PARCELS, 1, 2)) o.miss(L_TEXT) }
            } else if (!o.line(xy.a, 0, n, lLines, C_LINES, THIN)) o.miss(L_LINE)
        }
    }

    /** El centro de un polígono de [n] vértices (el de su área; si no tiene, el promedio de los vértices). */
    private fun centroid(xy: DArr, n: Int): P? {
        if (n < 1) return null
        val x0 = xy.a[0]; val y0 = xy.a[1]
        var a2 = 0.0; var cx = 0.0; var cy = 0.0; var mx = 0.0; var my = 0.0
        for (k in 0 until n) {
            val xa = xy.a[2 * k] - x0; val ya = xy.a[2 * k + 1] - y0
            val j = (k + 1) % n
            val xb = xy.a[2 * j] - x0; val yb = xy.a[2 * j + 1] - y0
            val c = xa * yb - xb * ya
            a2 += c; cx += (xa + xb) * c; cy += (ya + yb) * c
            mx += xa; my += ya
        }
        return if (abs(a2) > 1e-9) P(x0 + cx / (3 * a2), y0 + cy / (3 * a2)) else P(x0 + mx / n, y0 + my / n)
    }

    /**
     * Las curvas de nivel de una pasada de una superficie en la capa [l], con el intervalo automático: las maestras ([masters]:
     * cada quinta, más gruesas y con su cota) o las demás, hasta donde quepan. Verdadero si una ya no cupo (no se buscan más
     * curvas en ninguna superficie).
     */
    private fun contourPass(st: Surf, tin: LandTin, masters: Boolean, o: Out, l: Int, cancelled: () -> Boolean): Boolean {
        if (st.step.isNaN()) st.step = LandContours.interval(tin.zmin, tin.zmax)
        val step = st.step
        val buf = DArr(4096)
        var full = false
        for (k in LandContours.ks(tin.zmin, tin.zmax, step)) {
            val master = Math.floorMod(k, LandContours.MASTER_EVERY) == 0L
            if (master != masters) continue
            if (full) { st.leftLevel(master); continue }
            stopIf(cancelled)
            val z = LandContours.level(k, step)
            val label = LandContours.label(z, step)
            tin.contours(z, CONTOUR_TOL, buf, cancelled) { b ->
                if (!o.line(b.a, 0, b.n / 2, l, C_CONTOURS, if (master) THICK else THIN)) { full = true; false }
                else { st.curves++; if (master) contourLabels(b, label, o, l); true }
            }
            if (full) st.leftLevel(master)
        }
        return full
    }

    /** Los rótulos de cota de una curva maestra (la polilínea en [b]), en la dirección de la curva y sin quedar de cabeza. */
    private fun contourLabels(b: DArr, label: String, o: Out, l: Int) {
        val n = b.n / 2
        var len = 0.0
        for (k in 1 until n) len += hypot(b.a[2 * k] - b.a[2 * k - 2], b.a[2 * k + 1] - b.a[2 * k - 1])
        if (len < 8.0) return
        var next = if (len < 2 * CONTOUR_LABEL_FIRST) len / 2 else CONTOUR_LABEL_FIRST
        var d = 0.0
        for (k in 1 until n) {
            val x0 = b.a[2 * k - 2]; val y0 = b.a[2 * k - 1]
            val dx = b.a[2 * k] - x0; val dy = b.a[2 * k + 1] - y0
            val s = hypot(dx, dy)
            while (s > 0 && next <= d + s) {
                val f = (next - d) / s
                val r = Geom.readable(Math.toDegrees(atan2(dy, dx)))
                if (!o.text(x0 + f * dx, y0 + f * dy, H_CONTOUR, r, label, l, C_CONTOURS, 1, 2)) { o.miss(L_TEXT); return }
                next += CONTOUR_LABEL_STEP
            }
            d += s
        }
    }

    /**
     * Los colores por cota de una superficie en la capa [l] (apagada al abrir): cada triángulo relleno con el color de su cota
     * media; si son más de los que caben ([MAX_COLOR_FILLS] o lo que quede de los topes), una rejilla de cuadros con la cota de
     * su centro (solo los que caen en la superficie), los vecinos del mismo color de una fila juntos, y un aviso.
     */
    private fun colorsOf(st: Surf, tin: LandTin, o: Out, l: Int, cancelled: () -> Boolean) {
        val room = min(MAX_COLOR_FILLS.toLong(), min(o.entRoom, o.vertRoom / 5)).toInt()
        // Con muy poco lugar, una rejilla de unos pocos cuadros no le sirve a nadie: mejor sin colores y con el aviso.
        if (room <= 0 || (tin.triangles > room && room < MIN_COLOR_CELLS)) {
            o.leftOut += tin.triangles
            st.colorLost = "La superficie «${st.name}» es muy grande para este teléfono: no se dibujaron sus colores por cota."
            return
        }
        val z0 = tin.zmin; val z1 = tin.zmax
        val r = DoubleArray(10)
        // Si algo no cabe (no debería: [room] sale de lo que queda), se dice.
        fun short(n: Int) {
            o.leftOut += n
            st.colorLost = "La superficie «${st.name}» es muy grande para este teléfono: no se dibujaron todos sus colores por cota."
        }
        if (tin.triangles <= room) {
            val ok = tin.ok; val tri = tin.tri; val xyz = tin.xyz
            for (q in ok.indices) {
                if (q and (CHECK_EVERY - 1) == 0) stopIf(cancelled)
                val t = ok[q]
                val a = tri[3 * t]; val b = tri[3 * t + 1]; val c = tri[3 * t + 2]
                r[0] = xyz[3 * a]; r[1] = xyz[3 * a + 1]; r[2] = xyz[3 * b]; r[3] = xyz[3 * b + 1]; r[4] = xyz[3 * c]; r[5] = xyz[3 * c + 1]
                r[6] = r[0]; r[7] = r[1]
                val z = (xyz[3 * a + 2] + xyz[3 * b + 2] + xyz[3 * c + 2]) / 3
                if (!o.line(r, 0, 4, l, LandContours.color(z, z0, z1), FILLED)) { short(ok.size - q); return }
            }
            return
        }
        val w = tin.xmax - tin.xmin; val h = tin.ymax - tin.ymin
        val cell = LandContours.cell(w, h, room) ?: return
        val nx = ceil(w / cell).toInt().coerceAtLeast(1); val ny = ceil(h / cell).toInt().coerceAtLeast(1)
        val g = tin.grid(cell, nx, ny, cancelled = cancelled)
        for (k in 0 until ny) {
            var i = 0
            while (i < nx) {
                val z = g[k * nx + i]
                if (z.isNaN()) { i++; continue }
                val c = LandContours.color(z.toDouble(), z0, z1)
                var j = i + 1
                while (j < nx && !g[k * nx + j].isNaN() && LandContours.color(g[k * nx + j].toDouble(), z0, z1) == c) j++
                val xa = tin.xmin + i * cell; val xb = tin.xmin + j * cell
                val ya = tin.ymin + k * cell; val yb = ya + cell
                r[0] = xa; r[1] = ya; r[2] = xb; r[3] = ya; r[4] = xb; r[5] = yb; r[6] = xa; r[7] = yb; r[8] = xa; r[9] = ya
                if (!o.line(r, 0, 5, l, c, FILLED)) { short(1); return }
                i = j
            }
        }
        st.notes += "La superficie «${st.name}» tiene muchos triángulos: sus colores por cota se dibujan en cuadros de ${Geom.num(cell, 1)} m."
    }

    /** Lo que va saliendo, en arreglos que crecen, con los topes: cada cosa se agrega solo si cabe. */
    private class Out(val lim: DxfLimits, layers: Int) {
        val xy = DArr(1 shl 14); val start = IArr(1024); val lay = IArr(1024); val rgb = IArr(1024); val sty = IArr(1024)
        val pxy = DArr(1024); val play = IArr(256); val prgb = IArr(256)
        val texts = ArrayList<DxfText>()
        /** Cuántas cosas tiene cada capa. */
        val per = IntArray(layers)
        /** Lo que no cupo, por clase ([WHAT]). */
        val left = IntArray(WHAT.size)
        var leftOut = 0
        /** Los avisos de lo que quedó por fuera de las superficies (curvas o colores que no cupieron). */
        val lost = ArrayList<String>()

        val entities get() = lay.n.toLong() + play.n + texts.size
        val vertices get() = xy.n / 2L + play.n
        val entRoom get() = (lim.maxEntities - entities).coerceAtLeast(0)
        val vertRoom get() = (lim.maxVertices - vertices).coerceAtLeast(0)
        fun fits(v: Int, e: Int = 1) = entities + e <= lim.maxEntities && vertices + v <= lim.maxVertices

        fun miss(what: Int, n: Int = 1) { left[what] += n; leftOut += n }

        /**
         * La polilínea de [n] vértices de [src] desde el número [from] (x, y, x, y…). Falso si no cabe. Primero se hace lugar en
         * todos los arreglos y después se escribe: si la memoria se acaba, no queda nada a medias.
         */
        fun line(src: DoubleArray, from: Int, n: Int, l: Int, c: Int, st: Int): Boolean {
            if (n < 2) return true
            if (!fits(n)) return false
            xy.room(2 * n); start.room(2); lay.room(1); rgb.room(1); sty.room(1)
            start.a[start.n++] = xy.n / 2
            System.arraycopy(src, from, xy.a, xy.n, 2 * n); xy.n += 2 * n
            lay.a[lay.n++] = l; rgb.a[rgb.n++] = c; sty.a[sty.n++] = st
            per[l]++
            return true
        }

        private val s4 = DoubleArray(4)
        fun seg(x0: Double, y0: Double, x1: Double, y1: Double, l: Int, c: Int, st: Int): Boolean {
            s4[0] = x0; s4[1] = y0; s4[2] = x1; s4[3] = y1
            return line(s4, 0, 2, l, c, st)
        }

        fun point(x: Double, y: Double, l: Int, c: Int): Boolean {
            if (!fits(1)) return false
            pxy.room(2); play.room(1); prgb.room(1)
            pxy.a[pxy.n++] = x; pxy.a[pxy.n++] = y; play.a[play.n++] = l; prgb.a[prgb.n++] = c
            per[l]++
            return true
        }

        /** Un texto ([ha] y [va] como en [DxfText]); uno en blanco no cuenta. Falso si no cabe. */
        fun text(x: Double, y: Double, h: Double, rot: Double, s: String, l: Int, c: Int, ha: Int, va: Int): Boolean {
            val t = s.trim().replace(SPACES, " ").take(MAX_TEXT)
            if (t.isEmpty()) return true
            if (texts.size >= lim.maxTexts || !fits(0)) return false
            texts += DxfText(x, y, h, rot, t, l, c, ha, va)
            per[l]++
            return true
        }

        /**
         * Las capas pasan a su número final ([map]); las polilíneas y los puntos de las capas que no quedan (−1: una superficie que
         * no cupo en la memoria) se sacan, corriendo lo demás en el mismo arreglo.
         */
        fun compact(map: IntArray) {
            var w = 0; var wv = 0
            for (k in 0 until lay.n) {
                val m = map[lay.a[k]]
                val s = start.a[k]; val e = if (k + 1 < lay.n) start.a[k + 1] else xy.n / 2
                if (m < 0) continue
                if (wv != s) System.arraycopy(xy.a, 2 * s, xy.a, 2 * wv, 2 * (e - s))
                start.a[w] = wv; lay.a[w] = m; rgb.a[w] = rgb.a[k]; sty.a[w] = sty.a[k]
                wv += e - s; w++
            }
            lay.n = w; start.n = w; rgb.n = w; sty.n = w; xy.n = 2 * wv
            var p = 0
            for (k in 0 until play.n) {
                val m = map[play.a[k]]
                if (m < 0) continue
                pxy.a[2 * p] = pxy.a[2 * k]; pxy.a[2 * p + 1] = pxy.a[2 * k + 1]; play.a[p] = m; prgb.a[p] = prgb.a[k]; p++
            }
            play.n = p; pxy.n = 2 * p; prgb.n = p
        }
    }
}

/** Hace lugar para [k] números más (sin escribirlos). */
private fun DArr.room(k: Int) { if (n + k > a.size) a = a.copyOf(maxOf(n + k, n + (n shr 1) + 16)) }
private fun IArr.room(k: Int) { if (n + k > a.size) a = a.copyOf(maxOf(n + k, n + (n shr 1) + 16)) }

/**
 * Dónde está un LandXML en la Tierra: sus coordenadas ya son las del sistema [epsg], así que se arma un GEODATA «de identidad»
 * (el punto 0,0 del dibujo es el 0,0 del sistema, en metros, con el norte hacia arriba) que [co.buildlog.app.sketch.dxfin.PlanPlace.fromGeo]
 * entiende. Sin sistema (o uno que la app no conoce), nulo: el plano se ubica como un DXF sin GEODATA.
 */
object LandGeo {
    fun of(epsg: Int?): DxfGeo? = epsg?.let {
        DxfGeo(2, P(0.0, 0.0), P(0.0, 0.0), 1.0, 6, P(0.0, 1.0), "<Alias id=\"$it\" type=\"CoordinateSystem\"/>")
    }
}
