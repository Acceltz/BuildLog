package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Proj
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.PlanMissing
import co.buildlog.app.sketch.dxfin.PlanPlace
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParser.END_DOCUMENT
import org.xmlpull.v1.XmlPullParser.END_TAG
import org.xmlpull.v1.XmlPullParser.START_TAG
import org.xmlpull.v1.XmlPullParser.TEXT
import java.io.EOFException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sign

/**
 * La lectura de un LandXML ya abierto en [x] (0.25.0; la arma [LandXmlReader]). Recorre el archivo una vez, elemento por elemento,
 * y guarda solo lo de [parts]. Los nombres se toman sin prefijo; los puntos vienen «Norte Este [Cota]» y se guardan con x = Este;
 * todo pasa a metros con las unidades del archivo (`Units`). Los topes de [lim] se miran antes de guardar: lo que no cabe se deja
 * por fuera con un aviso. Si el archivo se corta o se daña a mitad, lo leído vale (con aviso). [g]: lo que entrega el archivo,
 * para saber por qué se acabó.
 */
internal class LandXmlParse(private val x: XmlPullParser, private val g: LandXmlGuard, private val lim: DxfLimits,
                            private val parts: Set<LandPart>, private val cancelled: () -> Boolean) {
    // ---------- topes ----------
    private val vtx = LandXmlBudget(lim.maxVertices.toLong())
    private val tri = LandXmlBudget(lim.maxVertices.toLong())
    private val ents = LandXmlBudget(lim.maxEntities.toLong())
    /** Lo que las superficies dejan libre en el tope de vértices para los ejes y las líneas (si se leen). */
    private val keep = if (LandPart.ALIGNMENTS in parts || LandPart.OTHERS in parts) min(lim.maxVertices / 10L, 200_000L) else 0L

    // ---------- lo leído ----------
    private val aligns = ArrayList<LxAlignment>()
    private val surfaces = ArrayList<LxSurface>()
    private val structs = ArrayList<LxStruct>()
    private val pipes = ArrayList<LxPipe>()
    private val points = ArrayList<LxPoint>()
    private val lines = ArrayList<LxLine>()
    private val notShown = LinkedHashMap<String, Int>()
    /** Avisos de un eje, una superficie… (a lo sumo [MAX_ITEM_WARNINGS]; los demás solo se cuentan en [moreWarnings]). */
    private val warnings = object : LinkedHashSet<String>() {
        override fun add(element: String): Boolean {
            if (contains(element)) return false
            if (size >= MAX_ITEM_WARNINGS) { moreWarnings++; return false }
            return super.add(element)
        }
    }
    private var moreWarnings = 0
    /** Avisos de todo el archivo (unidades); van antes que los de cada elemento. */
    private val general = ArrayList<String>()
    /** Parcelas y líneas de rasgo guardadas (para nombrar las que no traen nombre). */
    private var nParcels = 0
    private var nFeatures = 0
    /** Lo que quedó por fuera por los topes, por clase («ejes» → 2). */
    private val unnamed = HashSet<String>()
    private val left = LinkedHashMap<String, Int>()
    private var epsg: Int? = null
    private var csName: String? = null
    private var app = ""
    private var imperial = false
    /** Metros por unidad del archivo (largos y cotas) y por unidad de los diámetros. */
    private var lin = 1.0
    private var diaU = 0.001
    private var volU = 1.0
    private val volumes = ArrayList<LxVolume>()
    /** Puntos COGO por nombre (para «pntRef»). */
    private val cg = HashMap<String, LxPoint>()
    private var bad = 0
    private var unplaced = 0
    private var unresolved = 0
    private var noFaces: String? = null
    /** Por qué se acabó antes de tiempo: 0 no se acabó; [SIZE], [CUT] o [BAD]. */
    private var abort = 0
    private var events = 0

    // ---------- lo que se está armando: si el archivo se corta, lo leído vale ----------
    private var curAlign: AlignB? = null
    private var curSurf: SurfB? = null
    private var curNet: NetB? = null
    private var curLine: LineB? = null

    private val n3 = DoubleArray(3)
    /** Start, End, Center y PI del elemento que se lee (x, y, z de cada uno) y cuáles trae. */
    private val gp = DoubleArray(12)
    private var gmask = 0

    fun run(): LandData {
        try {
            var e = next()
            while (e != START_TAG && e != END_DOCUMENT) e = next()
            if (e == END_DOCUMENT || name() != "LandXML") throw DxfError(LandXmlReader.NOT_LAND)
            root()
        } catch (e: CancellationException) {
            throw e
        } catch (e: DxfError) {
            throw e
        } catch (e: Exception) {
            // El lector de XML no sigue (archivo cortado, dañado o armado a propósito): lo leído vale. Cortado = se acabó sin el
            // cierre «</LandXML>» (el lector de XML lee por adelantado: que el archivo se haya acabado no dice que el error sea el final).
            abort = when {
                g.stop == LandXmlGuard.SIZE -> SIZE
                g.stop == LandXmlGuard.LONG -> BAD
                (g.eof || e is EOFException || e.cause is EOFException) && !g.closed -> CUT
                else -> BAD
            }
            flushPartial()
        }
        return result()
    }

    // ---------- recorrer el XML ----------

    private fun next(): Int {
        val e = x.next()
        if ((++events and 4095) == 0 && cancelled()) throw CancellationException("Lectura cancelada")
        if (e == START_TAG && x.depth > MAX_DEPTH) throw IllegalStateException("Demasiados niveles")
        return e
    }

    /** El nombre del elemento sin prefijo. */
    private fun name(): String = x.name.let { val i = it.lastIndexOf(':'); if (i >= 0) it.substring(i + 1) else it }

    /** Un atributo por su nombre sin prefijo. */
    private fun attr(n: String): String? {
        for (i in 0 until x.attributeCount) {
            val a = x.getAttributeName(i)
            if (a == n || (a.length > n.length && a.endsWith(n) && a[a.length - n.length - 1] == ':')) return x.getAttributeValue(i)
        }
        return null
    }

    private fun dbl(n: String): Double = attr(n)?.trim()?.let { if (it.isEmpty()) Double.NaN else LandXmlNums.num(it, 0, it.length) } ?: Double.NaN

    /** Un largo o una cota del archivo, en metros. */
    private fun len(n: String) = dbl(n) * lin

    /** Un diámetro o un ancho, en metros; nulo si no viene o no es un número positivo. */
    private fun dia(n: String) = (dbl(n) * diaU).takeIf { it.isFinite() && it > 0 }

    /** Texto para el usuario: sin caracteres de control y corto. */
    private fun clean(s: String?) = Companion.clean(s)

    /** Los hijos del elemento en que se está: [fn] recibe el nombre de cada uno; lo que [fn] no lee se salta. */
    private fun each(fn: (String) -> Unit) {
        val d = x.depth
        while (true) {
            when (next()) {
                END_DOCUMENT -> throw EOFException()
                END_TAG -> if (x.depth <= d) return
                START_TAG -> if (x.depth == d + 1) {
                    fn(name())
                    if (x.eventType == START_TAG && x.depth == d + 1) skip()
                } else skip()
            }
        }
    }

    /** Salta el elemento en que se está (con todo lo de adentro). */
    private fun skip() {
        var d = 1
        while (d > 0) when (next()) { START_TAG -> d++; END_TAG -> d--; END_DOCUMENT -> throw EOFException() }
    }

    /** El texto del elemento en que se está (hasta su cierre), sin el de los elementos de adentro. */
    private fun text(): String {
        val d = x.depth
        var first: String? = null
        var sb: StringBuilder? = null
        while (true) {
            when (next()) {
                TEXT -> {
                    val t = x.text ?: ""
                    if (first == null) first = t
                    else {
                        val s = sb ?: StringBuilder(first).also { sb = it }
                        if (s.length + t.length <= LandXmlGuard.MAX_TEXT) s.append(t)
                    }
                }
                START_TAG -> skip()
                END_TAG -> if (x.depth <= d) return sb?.toString() ?: first ?: ""
                END_DOCUMENT -> throw EOFException()
            }
        }
    }

    /** Un punto «N E [Z]» (o el punto COGO de su «pntRef») en [a] desde [i] como x = Este, y = Norte, z (NaN si no trae). */
    private fun pt(a: DoubleArray, i: Int): Boolean {
        val ref = attr("pntRef")?.trim()
        val t = text()
        val k = LandXmlNums.parse(t, n3, 3)
        if (k >= 2 && n3[0].isFinite() && n3[1].isFinite()) {
            a[i] = n3[1] * lin; a[i + 1] = n3[0] * lin; a[i + 2] = if (k >= 3 && n3[2].isFinite()) n3[2] * lin else Double.NaN
            return true
        }
        val o = ref?.let { cg[it] } ?: return false
        a[i] = o.at.x; a[i + 1] = o.at.y; a[i + 2] = o.z ?: Double.NaN
        return true
    }

    // ---------- el archivo ----------

    private fun root() = each { n ->
        when (n) {
            "Units" -> units()
            "CoordinateSystem" -> coordSys()
            "Application" -> app = listOf(attr("name"), attr("version")).map { clean(it) }.filter { it.isNotEmpty() }.joinToString(" ").take(80)
            "Alignments" -> if (LandPart.ALIGNMENTS in parts) each { if (it == "Alignment") alignment() }
            "Surfaces" -> if (LandPart.SURFACES in parts) each { if (it == "Surface") surface() else if (it == "SurfVolumes") each { v -> if (v == "SurfVolume") volume() } }
            "PipeNetworks" -> if (LandPart.PIPES in parts) each { if (it == "PipeNetwork") network() }
            "CgPoints" -> if (LandPart.OTHERS in parts) cgPoints()
            "Parcels" -> if (LandPart.OTHERS in parts) parcels()
            "PlanFeatures" -> if (LandPart.OTHERS in parts) planFeatures()
            "Roadways" -> countChildren("Roadway", "Corredores")
            "Survey" -> note("Topografía")
            "GradeModel" -> note("Modelos de rasante")
            "Monuments" -> countChildren("Monument", "Monumentos")
        }
    }

    private fun note(what: String, k: Int = 1) { notShown[what] = (notShown[what] ?: 0) + k }
    private fun out(what: String) { left[what] = (left[what] ?: 0) + 1 }
    private fun countChildren(child: String, what: String) {
        var k = 0
        each { if (it == child) k++ }
        if (k > 0) note(what, k)
    }

    private fun units() = each { n ->
        fun key(s: String?) = s?.lowercase()?.filter { it.isLetter() } ?: ""
        /** Metros por unidad; nulo si no se conoce. */
        fun meters(s: String) = when (s) {
            "kilometer" -> 1000.0; "meter" -> 1.0; "decimeter" -> 0.1; "centimeter" -> 0.01; "millimeter" -> 0.001
            "foot", "internationalfoot" -> 0.3048; "ussurveyfoot" -> FT_US; "inch" -> 0.0254; "mile" -> 1609.344; else -> null
        }
        fun unit(raw: String?, def: Double, defName: String, what: String): Double {
            val k = key(raw)
            if (k.isEmpty()) return def
            return meters(k) ?: def.also {
                general += "$what vienen en una unidad que la app no conoce («${clean(raw).take(40)}»): se tomaron en $defName."
            }
        }
        /** Metros cúbicos por unidad; un volumen en una unidad que no se conoce no se muestra. */
        fun cubic(s: String, def: Double) = when (s) {
            "" -> def; "cubicmeter" -> 1.0; "liter" -> 0.001; "hectaremeter" -> 10_000.0
            "cubicfeet", "cubicfoot" -> 0.3048 * 0.3048 * 0.3048; "cubicyard", "cubicyards" -> 0.9144 * 0.9144 * 0.9144
            "acrefeet" -> 1233.48183754752; "usgallon" -> 0.003785411784; "impgallon" -> 0.00454609; else -> Double.NaN
        }
        when (n) {
            "Metric" -> {
                imperial = false
                lin = unit(attr("linearUnit"), 1.0, "metros", "Los largos y las cotas")
                diaU = unit(attr("diameterUnit"), 0.001, "milímetros", "Los diámetros")
                volU = cubic(key(attr("volumeUnit")), 1.0)
            }
            "Imperial" -> {
                imperial = true
                lin = unit(attr("linearUnit"), 0.3048, "pies", "Los largos y las cotas")
                diaU = unit(attr("diameterUnit"), 0.0254, "pulgadas", "Los diámetros")
                volU = cubic(key(attr("volumeUnit")), Double.NaN)
            }
        }
    }

    /**
     * El sistema: por `epsgCode`; si no, por el EPSG final del WKT (`ogcWktCode`). Si el archivo da un número, ese manda (aunque la
     * app no lo conozca: un sistema parecido de otro datum correría el plano). Sin número: por el nombre o por los parámetros del WKT.
     */
    private fun coordSys() {
        val code = attr("epsgCode")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val wkt = attr("ogcWktCode")?.takeIf { it.isNotBlank() }
        val names = listOf(attr("name"), attr("horizontalCoordinateSystemName"), attr("desc")).map { clean(it) }.filter { it.isNotEmpty() }
        csName = names.firstOrNull() ?: wkt?.let { WKT_NAME.find(it)?.groupValues?.get(1)?.let { n -> clean(n) } } ?: code?.let { "EPSG:$it" }
        val auth = code ?: wkt?.let { PlanPlace.epsgOfWkt(it) }
        epsg = if (auth != null) Proj.KNOWN.firstOrNull { it.epsg == auth }?.epsg
        else (names.firstNotNullOfOrNull { PlanPlace.crsByName(it) } ?: wkt?.let { PlanPlace.crsOfWkt(it) })?.epsg
    }

    // ---------- ejes ----------

    private class Eq(val internal: Double, val ahead: Double, val back: Double)

    private class AlignB(val name: String, val desc: String, val sta0: Double, val line: LandXmlLine) {
        val eqs = ArrayList<Eq>()
        val profiles = ArrayList<LxProfile>()
        val sections = ArrayList<LxSection>()
        /** No cupo su trazado. */
        var full = false
        var superelev = false
        /** Vértices (perfiles y secciones) y objetos tomados de los topes. */
        var taken = 0L
        var objs = 0L
    }

    private fun alignment() {
        val name = clean(attr("name")).ifEmpty { "Eje ${aligns.size + (left["ejes"] ?: 0) + 1}".also { unnamed += it } }
        val desc = clean(attr("desc"))
        val sta0 = len("staStart").takeIf { it.isFinite() } ?: 0.0
        if (!ents.take(1)) { out("ejes"); return }
        val b = AlignB(name, desc, sta0, LandXmlLine(vtx, withZ = false, cancelled))
        curAlign = b
        each { n ->
            when (n) {
                "CoordGeom" -> if (!b.full && !coordGeom(b.line, "El eje «$name»")) b.full = true
                "StaEquation" -> if (b.eqs.size < MAX_EQS) {
                    val ahead = len("staAhead")
                    if (ahead.isFinite()) b.eqs += Eq(len("staInternal"), ahead, len("staBack")) else bad++
                }
                "Profile" -> profile(b)
                "CrossSects" -> each { if (it == "CrossSect") crossSect(b) }
                "Superelevation" -> b.superelev = true
            }
        }
        curAlign = null
        finishAlign(b)
    }

    private fun finishAlign(b: AlignB) {
        val l = b.line
        if (b.full || l.n < 2) {
            l.release(); vtx.give(b.taken); ents.give(1 + b.objs)
            if (b.full) out("ejes") else warnings += "El eje «${b.name}» no trae su trazado: no se muestra."
            return
        }
        if (l.gaps > 0) warnings += "El eje «${b.name}» tiene tramos que no se tocan: se unieron con una recta."
        if (l.offSpirals > 0) warnings += "El eje «${b.name}» tiene espirales que no llegan a su punto final: se ajustaron."
        if (b.superelev) note("Peraltes")
        // Civil 3D escribe también el perfil del terreno como ProfAlign («EG - Surface (1)»): por el nombre, y sin curvas, es terreno.
        // Si es lo único que hay de rasante y el terreno ya viene aparte, se queda de rasante («Mejoramiento vía existente»).
        fun natural(p: LxProfile) = p.design && LandQuery.isGround(p.name) && !LandQuery.isDesign(p.name, false) && p.lenIn.all { !(it > 0) } && p.lenOut.all { !(it > 0) }
        if (b.profiles.any { it.design && !natural(it) } || b.profiles.none { !it.design })
            for ((i, p) in b.profiles.withIndex()) if (natural(p)) b.profiles[i] = LxProfile(p.name, false, p.sta, p.z, p.lenIn, p.lenOut)
        val secs = LandSections.clean(b.sections.sortedBy { it.sta }, b.profiles, app.contains("Civil 3D", ignoreCase = true), cancelled)
        if (secs.noGrade > 0) warnings += "En el eje «${b.name}», ${fmt(secs.noGrade)} " + (if (secs.noGrade == 1) "sección trae" else "secciones traen") +
            " el diseño medido desde una rasante que no vino en el archivo: ahí no se muestra el diseño."
        aligns += LxAlignment(b.name, b.desc, b.sta0, l.pts(), equations(b), b.profiles, secs.sections)
    }

    /**
     * Las ecuaciones en orden de abscisa interna. Si una no trae su abscisa interna (LandXML viejo), sale de su abscisa de atrás y
     * de las anteriores, en el orden del archivo; si no trae la de atrás, es la que se mostraba justo antes.
     */
    private fun equations(b: AlignB): List<StaEq> {
        val out = ArrayList<StaEq>()
        var prevInt = b.sta0; var prevAhead = b.sta0
        for (e in b.eqs) {
            var i = e.internal
            if (!i.isFinite() && e.back.isFinite()) i = prevInt + (e.back - prevAhead)
            if (!i.isFinite()) { bad++; continue }
            val back = if (e.back.isFinite()) e.back else prevAhead + (i - prevInt)
            out += StaEq(i, e.ahead, back)
            prevInt = i; prevAhead = e.ahead
        }
        out.sortBy { it.internal }
        return out
    }

    /**
     * Los elementos de un `CoordGeom` en orden, a [line]. [what]: «El eje «X»», para los avisos. Falso si no cupo en el tope de
     * vértices (la línea no va).
     */
    private fun coordGeom(line: LandXmlLine, what: String): Boolean {
        var full = false
        var odd = false
        each { n ->
            if (full) return@each
            try {
                when (n) {
                    "Line" -> {
                        geomPts()
                        if (has(0) && has(1)) line.line(gp[0], gp[1], gp[2], gp[3], gp[4], gp[5]) else bad++
                    }
                    "Curve" -> curve(line)
                    "Spiral" -> if (spiral(line)) odd = true
                    "IrregularLine" -> irregular(line)
                    // «Chain» (puntos por nombre) casi no sale de Civil 3D: no se lee.
                }
            } catch (e: LandXmlFull) { full = true }
        }
        if (odd) warnings += "$what tiene espirales de un tipo que la app no conoce: se dibujaron como clotoides."
        return !full
    }

    /** Lee Start, End, Center y PI del elemento en que se está ([gp], [gmask]). */
    private fun geomPts() {
        gmask = 0
        gp.fill(Double.NaN)
        each { n ->
            val k = when (n) { "Start" -> 0; "End" -> 1; "Center" -> 2; "PI" -> 3; else -> -1 }
            if (k >= 0 && pt(gp, 3 * k)) gmask = gmask or (1 shl k)
        }
    }

    private fun has(k: Int) = gmask and (1 shl k) != 0

    private fun rotOf(s: String?): Boolean? = when (s?.trim()?.lowercase()) { "ccw" -> true; "cw" -> false; else -> null }

    /** Curva circular: con su centro o, si no lo trae, desde el PI y el radio. */
    private fun curve(line: LandXmlLine) {
        val rot = rotOf(attr("rot"))
        val r = abs(len("radius"))
        geomPts()
        if (!has(0) || !has(1)) { bad++; return }
        val sx = gp[0]; val sy = gp[1]; val ex = gp[3]; val ey = gp[4]
        val c: Triple<Double, Double, Boolean>? = if (has(2)) {
            val cx = gp[6]; val cy = gp[7]
            // Sin sentido en el archivo: el que da el PI o, si no, el arco menor.
            val ccw = rot ?: if (has(3)) cross(gp[9] - sx, gp[10] - sy, ex - gp[9], ey - gp[10]) > 0
            else cross(sx - cx, sy - cy, ex - cx, ey - cy) > 0
            Triple(cx, cy, ccw)
        } else LandXmlLine.center(sx, sy, ex, ey, gp[9], gp[10], r, rot)
        if (c == null) line.line(sx, sy, gp[2], ex, ey, gp[5])
        else line.arc(sx, sy, gp[2], c.first, c.second, ex, ey, gp[5], c.third)
    }

    private fun cross(ax: Double, ay: Double, bx: Double, by: Double) = ax * by - ay * bx

    /**
     * Espiral: clotoide de `length`, de `radiusStart` a `radiusEnd` (INF = recta), en el sentido `rot`. La tangente inicial va de
     * Start al PI (si no, la del final de lo anterior). Verdadero si es de otro tipo (`spiType`) y se tomó como clotoide.
     */
    private fun spiral(line: LandXmlLine): Boolean {
        val l = len("length")
        val r0 = radius(attr("radiusStart")); val r1 = radius(attr("radiusEnd"))
        val rot = rotOf(attr("rot"))
        val type = attr("spiType")?.trim()?.lowercase()
        geomPts()
        if (!has(0)) { bad++; return false }
        val sx = gp[0]; val sy = gp[1]; val ex = gp[3]; val ey = gp[4]
        val th = when {
            has(3) && hypot(gp[9] - sx, gp[10] - sy) > 1e-9 -> atan2(gp[10] - sy, gp[9] - sx)
            line.n > 0 && line.dir.isFinite() && hypot(line.lastX - sx, line.lastY - sy) <= 1e-3 -> line.dir
            has(1) -> atan2(ey - sy, ex - sx)
            else -> Double.NaN
        }
        val ccw = rot ?: if (has(3) && has(1)) cross(gp[9] - sx, gp[10] - sy, ex - gp[9], ey - gp[10]) > 0 else true
        val s = if (ccw) 1.0 else -1.0
        val k0 = if (r0.isInfinite()) 0.0 else s / r0
        val k1 = if (r1.isInfinite()) 0.0 else s / r1
        line.spiral(sx, sy, gp[2], th, l, k0, k1, has(1), ex, ey, gp[5])
        return type != null && type.isNotEmpty() && type != "clothoid"
    }

    /** Un radio de espiral en metros; «INF», vacío o 0 = infinito (recta). */
    private fun radius(s: String?): Double {
        val t = s?.trim() ?: return Double.POSITIVE_INFINITY
        if (t.isEmpty()) return Double.POSITIVE_INFINITY
        val v = abs(LandXmlNums.num(t, 0, t.length))
        return if (v.isNaN() || v == 0.0 || v.isInfinite()) Double.POSITIVE_INFINITY else v * lin
    }

    /** Línea quebrada: su lista de puntos («N E» o «N E Z»); sin lista, de Start a End. */
    private fun irregular(line: LandXmlLine) {
        var list: DoubleArray? = null
        var dim = 2
        var count = 0
        gmask = 0
        gp.fill(Double.NaN)
        each { n ->
            when (n) {
                "PntList2D", "PntList3D" -> if (list == null) {
                    val t = text()
                    dim = if (n == "PntList3D") 3 else 2
                    val k = LandXmlNums.count(t)
                    line.need(k / dim + 1.0)
                    val a = DoubleArray(k)
                    count = LandXmlNums.parse(t, a) / dim
                    list = a
                }
                "Start" -> if (pt(gp, 0)) gmask = gmask or 1
                "End" -> if (pt(gp, 3)) gmask = gmask or 2
            }
        }
        val a = list
        if (a == null || count < 1) {
            if (has(0) && has(1)) line.line(gp[0], gp[1], gp[2], gp[3], gp[4], gp[5]) else bad++
            return
        }
        var first = true
        for (i in 0 until count) {
            val nn = a[dim * i] * lin; val ee = a[dim * i + 1] * lin
            val zz = if (dim == 3) a[dim * i + 2] * lin else Double.NaN
            if (!nn.isFinite() || !ee.isFinite()) { bad++; continue }
            if (first) { line.begin(ee, nn, zz); first = false } else line.to(ee, nn, zz)
        }
        // Lo que siga (una espiral sin PI) arranca con el rumbo del último tramo.
        line.aim()
    }

    /** Un perfil: rasantes (ProfAlign) y terrenos (ProfSurf). */
    private fun profile(b: AlignB) {
        val pname = clean(attr("name"))
        each { n ->
            when (n) {
                "ProfAlign" -> profAlign(b, pname)
                "ProfSurf" -> profSurf(b, pname)
            }
        }
    }

    /** Arreglos que crecen para un perfil o una sección (sus puntos ya están en el tope de vértices). */
    private class Cols(val k: Int) {
        var a = Array(k) { DoubleArray(16) }
        var n = 0
        private fun room() { if (n == a[0].size) a = Array(k) { a[it].copyOf(n * 2) } }
        fun add(v0: Double, v1: Double) { room(); a[0][n] = v0; a[1][n] = v1; n++ }
        fun add(v0: Double, v1: Double, v2: Double, v3: Double) { room(); a[0][n] = v0; a[1][n] = v1; a[2][n] = v2; a[3][n] = v3; n++ }
        fun col(i: Int) = a[i].copyOf(n)
    }

    /** La rasante: PVI sueltos y con curva vertical (parábola, parábola asimétrica o circular, que se toma como parábola). */
    private fun profAlign(b: AlignB, pname: String) {
        val name = clean(attr("name")).ifEmpty { pname.ifEmpty { "Rasante" } }
        val c = Cols(4)
        var full = false
        each { n ->
            if (full) return@each
            var li: Double; var lo: Double
            when (n) {
                "PVI" -> { li = 0.0; lo = 0.0 }
                "ParaCurve", "CircCurve" -> { val l = len("length"); li = l / 2; lo = l / 2 }
                "UnsymParaCurve" -> { li = len("lengthIn"); lo = len("lengthOut") }
                else -> return@each
            }
            val k = LandXmlNums.parse(text(), n3, 2)
            if (k < 2 || !n3[0].isFinite() || !n3[1].isFinite()) { bad++; return@each }
            if (!vtx.take(1)) { full = true; return@each }
            c.add(n3[0] * lin, n3[1] * lin, if (li.isFinite() && li > 0) li else 0.0, if (lo.isFinite() && lo > 0) lo else 0.0)
        }
        addProfile(b, name, true, c, full)
    }

    /** El perfil del terreno: pares «abscisa cota». */
    private fun profSurf(b: AlignB, pname: String) {
        val name = clean(attr("name")).ifEmpty { pname.ifEmpty { "Terreno" } }
        val c = Cols(4)
        var full = false
        each { n ->
            if (full || (n != "PntList2D")) return@each
            val t = text()
            val k = LandXmlNums.count(t)
            if (!vtx.take(k / 2L)) { full = true; return@each }
            val a = DoubleArray(k)
            LandXmlNums.parse(t, a)
            var used = 0
            for (i in 0 until k / 2) {
                if (!a[2 * i].isFinite() || !a[2 * i + 1].isFinite()) { bad++; continue }
                c.add(a[2 * i] * lin, a[2 * i + 1] * lin, 0.0, 0.0); used++
            }
            vtx.give((k / 2 - used).toLong())
        }
        addProfile(b, name, false, c, full)
    }

    private fun addProfile(b: AlignB, name: String, design: Boolean, c: Cols, full: Boolean) {
        if (full || c.n == 0 || !ents.take(1)) {
            vtx.give(c.n.toLong())
            if (full || c.n > 0) out("perfiles")
            return
        }
        b.taken += c.n; b.objs++
        var sta = c.col(0); var z = c.col(1); var li = c.col(2); var lo = c.col(3)
        if ((1 until c.n).any { sta[it] < sta[it - 1] }) {
            val o = order(sta)
            sta = DoubleArray(c.n) { sta[o[it]] }; z = DoubleArray(c.n) { z[o[it]] }
            li = DoubleArray(c.n) { li[o[it]] }; lo = DoubleArray(c.n) { lo[o[it]] }
        }
        b.profiles += LxProfile(name, design, sta, z, li, lo)
    }

    /** Una sección transversal: sus superficies de terreno y de diseño («desplazamiento cota»). */
    private fun crossSect(b: AlignB) {
        val sta = len("sta")
        val name = clean(attr("name"))
        if (!sta.isFinite()) { bad++; return }
        val surfs = ArrayList<LxSectionSurf>()
        var full = false
        var taken = 0L
        each { n ->
            if (full) return@each
            val design = when (n) { "CrossSectSurf" -> attr("state")?.trim() == "proposed"; "DesignCrossSectSurf" -> true; else -> return@each }
            val sname = clean(attr("name"))
            val c = Cols(2)
            each { m ->
                if (full) return@each
                when (m) {
                    "PntList2D" -> {
                        val t = text()
                        val k = LandXmlNums.count(t)
                        if (!vtx.take(k / 2L)) { full = true; return@each }
                        taken += k / 2
                        val a = DoubleArray(k)
                        LandXmlNums.parse(t, a)
                        for (i in 0 until k / 2) if (a[2 * i].isFinite() && a[2 * i + 1].isFinite()) c.add(a[2 * i] * lin, a[2 * i + 1] * lin) else bad++
                    }
                    "CrossSectPnt" -> {
                        // Pendiente y distancia, no desplazamiento y cota: no se inventa una cota con eso.
                        if (attr("dataFormat")?.trim().equals("Slope Distance", ignoreCase = true)) return@each
                        val k = LandXmlNums.parse(text(), n3, 2)
                        if (k < 2 || !n3[0].isFinite() || !n3[1].isFinite()) { bad++; return@each }
                        if (!vtx.take(1)) { full = true; return@each }
                        taken++
                        c.add(n3[0] * lin, n3[1] * lin)
                    }
                }
            }
            if (c.n > 0) surfs += LxSectionSurf(sname, design, c.col(0), c.col(1))
        }
        if (full || surfs.isEmpty() || b.sections.size >= MAX_SECTIONS || !ents.take(1)) {
            vtx.give(taken)
            if (full || surfs.isNotEmpty()) out("secciones")
            return
        }
        b.taken += taken; b.objs++
        b.sections += LxSection(sta, name, surfs)
    }

    // ---------- superficies ----------

    private fun surface() {
        val name = clean(attr("name")).ifEmpty { "Superficie ${surfaces.size + 1}".also { unnamed += it } }
        val desc = clean(attr("desc"))
        var def = false
        each { n -> if (n == "Definition") { def = true; definition(name, desc) } }
        if (!def) noFacesFor(name)
    }

    private fun volume() {
        val cut = dbl("volCut") * volU; val fill = dbl("volFill") * volU
        if (cut.isFinite() && fill.isFinite() && volumes.size < MAX_VOLUMES)
            volumes += LxVolume(clean(attr("name")).ifEmpty { "Volumen" }, clean(attr("surfBase")), clean(attr("surfCompare")), cut, fill)
    }

    private fun noFacesFor(name: String) {
        val w = "La superficie «$name» vino sin triángulos: en Civil 3D, al exportar a LandXML, escoge Superficie = «Puntos y caras»."
        warnings += w
        if (noFaces == null) noFaces = w
        note("Superficies sin triángulos")
    }

    /** Una superficie TIN: puntos «N E Z» con su id y caras «a b c» con los ids de sus puntos (las ocultas, i="1", se saltan). */
    private fun definition(name: String, desc: String) {
        val type = attr("surfType")?.trim()
        if (type != null && type.isNotEmpty() && !type.equals("TIN", ignoreCase = true)) {
            note(if (type.equals("grid", ignoreCase = true)) "Superficies de cuadrícula" else "Superficies de otro tipo")
            return
        }
        val s = SurfB(name, desc)
        curSurf = s
        each { n ->
            when (n) {
                "Pnts" -> each { m -> if (m == "P") s.point(attr("id"), text()) }
                "Faces" -> each { m -> if (m == "F" && attr("i")?.trim() != "1") s.face(text()) }
            }
        }
        curSurf = null
        finishSurf(s)
    }

    private inner class SurfB(val name: String, val desc: String) {
        var xyz = DoubleArray(3 * 256)
        var ids = IntArray(256)
        var np = 0
        var raw = IntArray(3 * 256)
        var nf = 0
        var seenP = 0L
        var seenF = 0L
        var cutP = false
        var cutF = false
        /** Se cortó el archivo a mitad de la superficie. */
        var partial = false
        /** Los ids vienen crecientes (búsqueda binaria sin tabla aparte). */
        var rising = true

        fun point(id: String?, t: String) {
            seenP++
            if (cutP) return
            val k = LandXmlNums.parse(t, n3, 3)
            if (k < 3 || !n3[0].isFinite() || !n3[1].isFinite() || !n3[2].isFinite()) { bad++; return }
            if (vtx.left <= keep || !vtx.take(1)) { cutP = true; return }
            if (3 * np + 3 > xyz.size) xyz = xyz.copyOf(grow(xyz.size, 3 * np + 3, 3 * (vtx.left - keep)))
            if (np + 1 > ids.size) ids = ids.copyOf(grow(ids.size, np + 1, vtx.left - keep))
            xyz[3 * np] = n3[1] * lin; xyz[3 * np + 1] = n3[0] * lin; xyz[3 * np + 2] = n3[2] * lin
            val v = id?.trim()?.toIntOrNull() ?: (np + 1)
            if (np > 0 && v <= ids[np - 1]) rising = false
            ids[np++] = v
        }

        fun face(t: String) {
            seenF++
            if (cutF) return
            val k = LandXmlNums.parse(t, n3, 3)
            if (k < 3 || !whole(n3[0]) || !whole(n3[1]) || !whole(n3[2])) { bad++; return }
            if (!tri.take(1)) { cutF = true; return }
            if (3 * nf + 3 > raw.size) raw = raw.copyOf(grow(raw.size, 3 * nf + 3, 3 * tri.left))
            raw[3 * nf] = n3[0].toInt(); raw[3 * nf + 1] = n3[1].toInt(); raw[3 * nf + 2] = n3[2].toInt()
            nf++
        }

        private fun whole(v: Double) = v.isFinite() && v == floor(v) && abs(v) < 2e9

        /** El índice del punto de id [id], o -1. */
        fun lookup(): (Int) -> Int {
            if (np == 0) return { -1 }
            if (rising && ids[0] == 1 && ids[np - 1] == np) return { if (it in 1..np) it - 1 else -1 }
            if (rising) return { v -> java.util.Arrays.binarySearch(ids, 0, np, v).let { if (it >= 0) it else -1 } }
            // Ids en desorden: (id, índice) en un solo número, ordenados.
            val key = LongArray(np) { (ids[it].toLong() shl 32) or it.toLong() }
            key.sort()
            return { v ->
                var lo = 0; var hi = np - 1; var found = -1
                while (lo <= hi) {
                    val m = (lo + hi) ushr 1
                    val kv = (key[m] shr 32).toInt()
                    if (kv < v) lo = m + 1 else { if (kv == v) found = m; hi = m - 1 }
                }
                if (found < 0) -1 else (key[found] and 0xFFFFFFFFL).toInt()
            }
        }
    }

    /** Capacidad nueva de un arreglo: el doble, sin pasar de lo que aún cabe en el tope ([room] números más). */
    private fun grow(old: Int, need: Int, room: Long): Int {
        val most = (need.toLong() + room.coerceAtLeast(0)).coerceAtMost(Int.MAX_VALUE - 8L)
        return maxOf(need.toLong(), minOf(maxOf(old * 2L, 256L), most)).toInt()
    }

    private fun finishSurf(s: SurfB) {
        // Las caras con los índices de sus puntos (las que nombran un punto que no está, o se repiten, se dejan).
        var m = 0
        if (s.np > 0 && s.nf > 0) {
            val idx = s.lookup()
            val r = s.raw
            for (f in 0 until s.nf) {
                if ((f and 0xFFFF) == 0xFFFF && cancelled()) throw CancellationException("Lectura cancelada")
                val a = idx(r[3 * f]); val b = idx(r[3 * f + 1]); val c = idx(r[3 * f + 2])
                if (a < 0 || b < 0 || c < 0 || a == b || b == c || a == c) { bad++; continue }
                r[3 * m] = a; r[3 * m + 1] = b; r[3 * m + 2] = c; m++
            }
        }
        tri.give((s.nf - m).toLong())
        if (s.np == 0 || m == 0) {
            vtx.give(s.np.toLong()); tri.give(m.toLong())
            when {
                // El archivo se acabó antes de sus triángulos: ya hay aviso de eso.
                s.partial -> {}
                s.seenF == 0L -> noFacesFor(s.name)
                s.cutP || s.cutF -> out("superficies")
                s.seenP > 0 || s.seenF > 0 -> warnings += "La superficie «${s.name}» está dañada: no se muestra."
            }
            return
        }
        surfaces += LxSurface(s.name, s.desc, s.xyz.copyOf(3 * s.np), s.raw.copyOf(3 * m))
        if (s.cutP || s.cutF) warnings += "La superficie «${s.name}» quedó a medias: es muy grande para este teléfono."
        else if (s.partial) warnings += "La superficie «${s.name}» quedó a medias: el archivo se acabó antes."
    }

    // ---------- tuberías ----------

    private class RawStruct(val name: String, val desc: String, val at: P, val rim: Double?, val sump: Double?, val size: Double?,
                            val ins: Map<String, Double>, val outs: Map<String, Double>, val any: Map<String, Double>)

    private class RawPipe(val name: String, val desc: String, val from: String?, val to: String?, val a: P?, val b: P?, val dia: Double?,
                          val material: String, val slope: Double)

    private class NetB(val name: String) {
        val structs = ArrayList<RawStruct>()
        val pipes = ArrayList<RawPipe>()
    }

    private fun network() {
        val nb = NetB(clean(attr("name")))
        curNet = nb
        each { n ->
            when (n) {
                "Structs" -> each { if (it == "Struct") struct(nb) }
                "Pipes" -> each { if (it == "Pipe") pipe(nb) }
            }
        }
        curNet = null
        finishNet(nb)
    }

    private fun struct(nb: NetB) {
        val name = clean(attr("name"))
        val desc = clean(attr("desc"))
        val rim = len("elevRim").takeIf { it.isFinite() }
        val sump = len("elevSump").takeIf { it.isFinite() }
        var at: P? = null
        var size: Double? = null
        val ins = HashMap<String, Double>(); val outs = HashMap<String, Double>(); val any = HashMap<String, Double>()
        each { n ->
            when (n) {
                "Center" -> if (pt(gp, 0)) at = P(gp[0], gp[1])
                "CircStruct" -> size = dia("diameter")
                "RectStruct" -> size = dia("width") ?: dia("length")
                "Invert" -> {
                    val e = len("elev")
                    val ref = attr("refPipe")?.trim()
                    if (e.isFinite() && !ref.isNullOrEmpty() && ins.size + outs.size + any.size < MAX_INVERTS) {
                        when (attr("flowDir")?.trim()?.lowercase()) { "in" -> ins[ref] = e; "out" -> outs[ref] = e; else -> any[ref] = e }
                    }
                }
            }
        }
        val p = at ?: run { unplaced++; return }
        if (!ents.take(1)) { out("estructuras"); return }
        nb.structs += RawStruct(name, desc, p, rim, sump, size, ins, outs, any)
    }

    private fun pipe(nb: NetB) {
        val name = clean(attr("name"))
        val desc = clean(attr("desc"))
        val from = attr("refStart")?.trim()?.takeIf { it.isNotEmpty() }
        val to = attr("refEnd")?.trim()?.takeIf { it.isNotEmpty() }
        val slope = dbl("slope")
        var material = clean(attr("material"))
        var d: Double? = null
        var a: P? = null; var b: P? = null
        each { n ->
            when (n) {
                "CircPipe" -> { d = dia("diameter"); material = clean(attr("material")).ifEmpty { material } }
                "EggPipe", "ElliPipe", "RectPipe" -> { d = dia("height"); material = clean(attr("material")).ifEmpty { material } }
                "Start" -> if (pt(gp, 0)) a = P(gp[0], gp[1])
                "End" -> if (pt(gp, 0)) b = P(gp[0], gp[1])
            }
        }
        if (!ents.take(1)) { out("tubos"); return }
        nb.pipes += RawPipe(name, desc, from, to, a, b, d, material, slope)
    }

    /** Los tubos van de centro a centro de sus estructuras (o de sus propios puntos, si los trae), con sus bateas en cada punta. */
    private fun finishNet(nb: NetB) {
        val byName = HashMap<String, RawStruct>()
        for (s in nb.structs) byName.putIfAbsent(s.name, s)
        for (p in nb.pipes) {
            val s0 = p.from?.let { byName[it] }
            val s1 = p.to?.let { byName[it] }
            val a = p.a ?: s0?.at
            val b = p.b ?: s1?.at
            if (a == null || b == null) { unplaced++; ents.give(1); continue }
            val invA = s0?.let { it.outs[p.name] ?: it.any[p.name] ?: it.ins[p.name] }
            val invB = s1?.let { it.ins[p.name] ?: it.any[p.name] ?: it.outs[p.name] }
            pipes += LxPipe(p.name, nb.name, p.desc, p.from, p.to, a, b, p.dia, p.material, invA, invB,
                slopeOf(p.slope, invA, invB, hypot(b.x - a.x, b.y - a.y)))
        }
        for (s in nb.structs) structs += LxStruct(s.name, nb.name, s.desc, s.at, s.rim, s.sump, s.size, s.any + s.ins + s.outs)
    }

    // ---------- puntos, parcelas y líneas ----------

    private fun cgPoints(): Unit = each { n ->
        when (n) {
            "CgPoint" -> cgPoint()
            "CgPoints" -> cgPoints() // grupos dentro de grupos
        }
    }

    private fun cgPoint() {
        val name = clean(attr("name"))
        val code = clean(attr("code"))
        val desc = clean(attr("desc"))
        val ref = attr("pntRef")?.trim()?.takeIf { it.isNotEmpty() }
        val k = LandXmlNums.parse(text(), n3, 3)
        val at: P
        val z: Double?
        if (k >= 2 && n3[0].isFinite() && n3[1].isFinite()) {
            at = P(n3[1] * lin, n3[0] * lin)
            z = if (k >= 3 && n3[2].isFinite()) n3[2] * lin else null
            // El mismo punto otra vez (en un grupo): no se repite.
            cg[name]?.let { o -> if (name.isNotEmpty() && hypot(o.at.x - at.x, o.at.y - at.y) < 1e-6) return }
        } else if (ref != null) {
            val o = cg[ref] ?: run { unresolved++; return }
            // Un grupo que nombra un punto que ya está: no se repite.
            if (name.isEmpty() || name == o.name) return
            at = o.at; z = o.z
        } else { unresolved++; return }
        if (!ents.take(1)) { out("puntos"); return }
        val p = LxPoint(name, code, desc, at, z)
        points += p
        if (name.isNotEmpty()) cg.putIfAbsent(name, p)
    }

    private class LineB(val name: String, val parcel: Boolean, val line: LandXmlLine)

    private fun parcels(): Unit = each { n ->
        when (n) {
            "Parcel" -> {
                val name = clean(attr("name")).ifEmpty { "Parcela ${nParcels + 1}" }
                each { m ->
                    when (m) {
                        "CoordGeom" -> geomLine(name, parcel = true)
                        "Parcels" -> parcels()
                    }
                }
            }
            "Parcels" -> parcels()
        }
    }

    private fun planFeatures(): Unit = each { n ->
        when (n) {
            "PlanFeature" -> {
                val name = clean(attr("name")).ifEmpty { "Línea ${nFeatures + 1}" }
                each { m -> if (m == "CoordGeom") geomLine(name, parcel = false) }
            }
            "PlanFeatures" -> planFeatures()
        }
    }

    private fun geomLine(name: String, parcel: Boolean) {
        if (!ents.take(1)) { out("líneas"); return }
        val b = LineB(name, parcel, LandXmlLine(vtx, withZ = true, cancelled))
        curLine = b
        val ok = coordGeom(b.line, (if (parcel) "La parcela «" else "La línea «") + name + "»")
        curLine = null
        finishLine(b, !ok)
    }

    private fun finishLine(b: LineB, full: Boolean) {
        val l = b.line
        if (full || l.n < 2) {
            l.release(); ents.give(1)
            if (full) out("líneas")
            return
        }
        if (l.gaps > 0) warnings += (if (b.parcel) "La parcela «" else "La línea «") + b.name + "» tiene tramos que no se tocan: se unieron con una recta."
        lines += LxLine(b.name, b.parcel, l.pts(), l.z())
        if (b.parcel) nParcels++ else nFeatures++
    }

    // ---------- al final ----------

    /** Lo que se estaba armando cuando el archivo se acabó o se dañó: lo leído vale. */
    private fun flushPartial() {
        curLine?.let { b -> runCatching { finishLine(b, false) } }
        curAlign?.let { b -> runCatching { finishAlign(b) }.onFailure { if (it is kotlin.coroutines.cancellation.CancellationException) throw it } }
        curSurf?.let { s -> s.partial = true; runCatching { finishSurf(s) } }
        curNet?.let { nb -> runCatching { finishNet(nb) } }
        curLine = null; curAlign = null; curSurf = null; curNet = null
    }

    private fun result(): LandData {
        val mb = LandXmlReader.mb(g.bytes.cap) // en un .zip, el tope de lo descomprimido
        // Primero lo de todo el archivo (que no se pierda con el tope de avisos), luego lo de cada elemento.
        val all = ArrayList<String>()
        when (abort) {
            SIZE -> all += "El archivo pasa de $mb MB: se leyó solo la primera parte."
            CUT -> all += "El archivo está cortado o incompleto: se muestra lo que se alcanzó a leer."
            BAD -> all += "El archivo está dañado desde una parte: se muestra lo que se alcanzó a leer."
        }
        var e = epsg
        if (imperial) {
            e = null
            all += "El LandXML está en pies: la app lo pasó a metros, pero tienes que ubicar el plano a mano."
        } else if (e == null && csName != null) all += "La app no conoce el sistema de coordenadas «$csName»: ubica el plano a mano."
        all += general.distinct().take(4)
        if (left.isNotEmpty()) all += "No todo cabe en este teléfono: quedaron por fuera " + leftText() + "."
        if (unplaced > 0) all += "${fmt(unplaced)} tubos o estructuras no traen dónde van: no se muestran."
        if (unresolved > 0) all += "${fmt(unresolved)} puntos no traen sus coordenadas: no se muestran."
        if (bad > 0) all += "Se saltaron ${fmt(bad)} partes dañadas del archivo."
        all += warnings
        if (moreWarnings > 0) all += "Hay ${fmt(moreWarnings)} avisos más como los de arriba."
        val d = LandData(e, csName, app, aligns, surfaces, structs, pipes, points, lines, LinkedHashMap(notShown), all.take(MAX_WARNINGS),
            truncated = abort == CUT || abort == SIZE, volumes = volumes, unit = lin, diaUnit = diaU, unnamed = unnamed)
        if (d.isEmpty) throw DxfError(when {
            abort == SIZE -> "El archivo pasa de $mb MB y en esa parte no hay ejes, superficies, tuberías ni puntos."
            abort != 0 -> LandXmlReader.DAMAGED
            noFaces != null -> noFaces!!
            left.isNotEmpty() -> "El LandXML no cabe en este teléfono: quedaron por fuera " + leftText() + "."
            else -> LandXmlReader.EMPTY
        })
        return d
    }

    private fun fmt(n: Int) = PlanMissing.fmt(n)

    /** «3 ejes, 120 puntos y 1 línea». */
    private fun leftText(): String {
        val items = left.map { (k, v) -> fmt(v) + " " + if (v == 1) ONE[k] ?: k else k }
        return if (items.size == 1) items[0] else items.dropLast(1).joinToString(", ") + " y " + items.last()
    }

    companion object {
        const val SIZE = 1
        const val CUT = 2
        const val BAD = 3
        /** Niveles de elementos, a lo sumo (un LandXML de Civil 3D usa unos 8). */
        const val MAX_DEPTH = 64
        const val MAX_NAME = 200
        const val MAX_WARNINGS = 30
        /** Avisos de elementos sueltos (un eje, una superficie…) que se guardan, a lo sumo. */
        const val MAX_ITEM_WARNINGS = 20
        const val MAX_EQS = 10_000
        const val MAX_SECTIONS = 100_000
        const val MAX_INVERTS = 64
        const val MAX_VOLUMES = 200
        /** Un nombre del archivo como lo guarda la app. */
        internal fun clean(s: String?): String {
            if (s == null) return ""
            val b = StringBuilder(minOf(s.length, MAX_NAME))
            for (c in s) { if (b.length >= MAX_NAME) break; if (!c.isISOControl()) b.append(c) }
            return b.toString().trim()
        }
        const val FT_US = 1200.0 / 3937.0
        private val WKT_NAME = Regex("^\\s*(?:PROJCS|PROJCRS|GEOGCS|GEOGCRS)\\s*\\[\\s*\"([^\"]+)\"")
        private val ONE = mapOf("ejes" to "eje", "perfiles" to "perfil", "secciones" to "sección", "superficies" to "superficie",
            "estructuras" to "estructura", "tubos" to "tubo", "puntos" to "punto", "líneas" to "línea")

        /** Los índices de [key] en orden de menor a mayor (estable; mezcla de abajo arriba, sin números en cajas). */
        internal fun order(key: DoubleArray): IntArray {
            val n = key.size
            var a = IntArray(n) { it }
            var b = IntArray(n)
            var w = 1
            while (w < n) {
                var lo = 0
                while (lo < n) {
                    val mid = minOf(lo + w, n); val hi = minOf(lo + 2 * w, n)
                    var i = lo; var j = mid; var k = lo
                    while (i < mid && j < hi) b[k++] = if (key[a[j]] < key[a[i]]) a[j++] else a[i++]
                    while (i < mid) b[k++] = a[i++]
                    while (j < hi) b[k++] = a[j++]
                    lo = hi
                }
                val t = a; a = b; b = t
                w *= 2
            }
            return a
        }

        /**
         * La pendiente de un tubo en m/m, positiva si baja de su punta A a la B. El archivo la trae en `slope`, que según quién lo
         * escribe va en m/m o en %: se toma la lectura que más se parece a la que dan las bateas y el largo; sin bateas, más de 1
         * (45°) se toma como %. El signo, el de las bateas si las hay.
         */
        internal fun slopeOf(attr: Double, invA: Double?, invB: Double?, len: Double): Double? {
            val geo = if (invA != null && invB != null && len > 0.01) (invA - invB) / len else null
            if (!attr.isFinite()) return geo
            if (geo == null) return if (abs(attr) > 1.0) attr / 100 else attr
            val c = if (abs(abs(attr) - abs(geo)) <= abs(abs(attr / 100) - abs(geo))) attr else attr / 100
            return if (geo != 0.0) abs(c) * sign(geo) else c
        }
    }
}
