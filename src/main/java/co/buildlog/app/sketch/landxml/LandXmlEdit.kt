package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParser.END_DOCUMENT
import org.xmlpull.v1.XmlPullParser.END_TAG
import org.xmlpull.v1.XmlPullParser.START_TAG
import org.xmlpull.v1.XmlPullParser.TEXT
import org.xmlpull.v1.XmlPullParserException
import java.io.EOFException
import java.io.InputStream
import java.io.Writer
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.sin

/**
 * El LandXML que se le devuelve al diseñador (0.29.0): SOLO los objetos cambiados, copiados del archivo original (que no se toca) con lo
 * cambiado puesto en su sitio, en las unidades del archivo. Superficies, ejes y redes van con « (BuildLog)» en el nombre: al importarlos,
 * Civil 3D no reemplaza los del diseñador. Los puntos conservan su número: Civil 3D pregunta qué hacer con los repetidos.
 * No van las secciones ni los datos de origen de la superficie (serían los de antes del cambio).
 */
internal class LandXmlEdit(private val x: XmlPullParser, private val o: LandData, private val edits: List<LandEdit>, private val w: Writer,
                           private val cancelled: () -> Boolean) {
    /** Solo para la pendiente de los tubos: las superficies no se copian otra vez. */
    private val now = LandEdits.apply(o, edits.filter { it is LandEdit.Struct || it is LandEdit.Pipe })
    private val done = HashSet<LandEdit>()
    private val points = StringBuilder()
    private val n3 = DoubleArray(3)
    private var events = 0

    private fun run(): List<LandEdit> {
        try {
            var e = next()
            while (e != START_TAG && e != END_DOCUMENT) e = next()
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            w.write(tag() + "\n")
            val end = "</${x.name}>\n"; val pre = prefix()
            each { n ->
                when (n) {
                    "Units", "CoordinateSystem", "Project", "Application" -> { copy(); w.write("\n") }
                    "Surfaces" -> group("Surface", { made(pre) }) { surface() }
                    "Alignments" -> group("Alignment") { alignment() }
                    "PipeNetworks" -> group("PipeNetwork") { network() }
                    "CgPoints" -> cgPoints()
                }
            }
            if (edits.any { it is LandEdit.Surf && it !in done }) { open = {}; w.write("<${pre}Surfaces>\n"); made(pre); w.write("</${pre}Surfaces>\n") }
            if (points.isNotEmpty()) w.write("<${pre}CgPoints name=\"BuildLog\">\n$points</${pre}CgPoints>\n")
            w.write(end)
        } catch (e: XmlPullParserException) { throw DxfError(BROKEN)
        } catch (e: EOFException) { throw DxfError(BROKEN)
        } catch (e: CancellationException) { throw e
        } catch (e: RuntimeException) { throw DxfError(BROKEN) } // el lector de XML con un archivo dañado
        return edits.filter { it !in done }
    }

    // ---------- recorrer y copiar ----------

    private fun next(): Int {
        val e = x.next()
        if ((++events and 4095) == 0 && cancelled()) throw CancellationException("Cancelado")
        if (e == START_TAG && x.depth > LandXmlParse.MAX_DEPTH) throw IllegalStateException("Demasiados niveles")
        return e
    }

    private fun bare(n: String) = n.substringAfterLast(':')
    private fun prefix() = x.name.dropLast(bare(x.name).length)
    private fun attr(n: String): String? = (0 until x.attributeCount).firstOrNull { bare(x.getAttributeName(it)) == n }?.let { x.getAttributeValue(it) }
    private fun num(n: String): Double = attr(n)?.trim()?.let { LandXmlNums.num(it, 0, it.length) } ?: Double.NaN
    private fun named() = LandXmlParse.clean(attr("name"))

    /** La etiqueta en que se está, con los atributos de [set] cambiados (o agregados) y sin los de [drop]. */
    private fun tag(set: Map<String, String> = emptyMap(), drop: Set<String> = emptySet()): String {
        val b = StringBuilder("<").append(x.name); val left = LinkedHashMap(set)
        for (i in 0 until x.attributeCount) {
            val k = x.getAttributeName(i); val n = bare(k)
            if (n !in drop) b.append(' ').append(k).append("=\"").append(esc(left.remove(n) ?: x.getAttributeValue(i))).append('"')
        }
        for ((k, v) in left) b.append(' ').append(k).append("=\"").append(esc(v)).append('"')
        return b.append('>').toString()
    }

    private fun renamed() = mapOf("name" to attr("name").orEmpty() + SUFFIX)

    /** Los hijos del elemento en que se está; lo que [fn] no lee se salta. */
    private fun each(fn: (String) -> Unit) {
        val d = x.depth
        while (true) when (next()) {
            END_DOCUMENT -> throw EOFException()
            END_TAG -> if (x.depth <= d) return
            START_TAG -> { fn(bare(x.name)); if (x.eventType == START_TAG && x.depth == d + 1) skip() }
        }
    }

    private fun skip() { var d = 1; while (d > 0) when (next()) { START_TAG -> d++; END_TAG -> d--; END_DOCUMENT -> throw EOFException() } }

    private fun text(): String {
        val b = StringBuilder(); val d = x.depth
        while (true) when (next()) { TEXT -> b.append(x.text ?: ""); START_TAG -> skip(); END_TAG -> if (x.depth <= d) return b.toString(); END_DOCUMENT -> throw EOFException() }
    }

    /** Copia el elemento en que se está, con todo lo de adentro. */
    private fun copy(set: Map<String, String> = emptyMap(), drop: Set<String> = emptySet()) {
        val d = x.depth; val end = "</${x.name}>"
        // Un punto por el nombre de un punto COGO que no va en este archivo: con sus coordenadas.
        val ref = attr("pntRef")?.trim()?.let { r -> o.points.firstOrNull { it.name == r } }
        if (ref != null) {
            w.write(tag(set, drop + "pntRef")); w.write(text().ifBlank { ne(ref.at) + (ref.z?.let { " " + z(it) } ?: "") }); w.write(end)
            return
        }
        w.write(tag(set, drop))
        while (true) when (next()) {
            TEXT -> w.write(esc(x.text ?: "", false))
            START_TAG -> copy()
            END_TAG -> if (x.depth <= d) { w.write(end); return }
            END_DOCUMENT -> throw EOFException()
        }
    }

    /** El elemento en que se está con los hijos [child] que [fn] escriba (devuelve si lo hizo ella misma, con [open] antes) y, al final, los de [more]; sin ninguno, no va. */
    private fun group(child: String, more: () -> Unit = {}, fn: () -> Unit) {
        val head = tag() + "\n"; val end = "</${x.name}>\n"; var on = false
        open = { if (!on) { on = true; w.write(head) } }
        each { if (it == child) fn() }
        more()
        if (on) w.write(end)
    }
    private var open: () -> Unit = {}

    private fun coord(v: Double) = BigDecimal(v.toString()).toPlainString()
    private fun z(m: Double) = short(m / o.unit)
    private fun ne(p: P) = short(p.y / o.unit) + " " + short(p.x / o.unit)

    // ---------- superficies ----------

    private fun surface() {
        val name = named(); val m = LandEdits.Shift(edits, name)
        if (m.isEmpty) return
        open()
        w.write(tag(renamed()) + "\n"); val end = "</${x.name}>\n"
        each { n -> when (n) {
            "SourceData", "Watersheds" -> {}
            "Definition" -> { definition(m); edits.filterTo(done) { (it as? LandEdit.Vertex)?.surface == name || (it as? LandEdit.Area)?.surface == name } }
            else -> { copy(); w.write("\n") }
        } }
        w.write(end)
    }

    /** Las superficies armadas en la app ([Made]): solo los puntos y los triángulos. */
    private fun made(pre: String) {
        for (e in edits) if (e is LandEdit.Surf && e !in done) {
            val s = Made.surface(e)
            if (s.nTri == 0) continue
            open()
            w.write("<${pre}Surface name=\"${esc(e.name + SUFFIX)}\" desc=\"${esc(s.desc)}\">\n<${pre}Definition surfType=\"TIN\">\n<${pre}Pnts>\n")
            val id = IntArray(s.nPts); var n = 0
            for (v in s.tri) if (id[v] == 0) { id[v] = ++n; w.write("<${pre}P id=\"$n\">${ne(e.pts[v])} ${z(e.z[v])}</${pre}P>\n") }
            w.write("</${pre}Pnts>\n<${pre}Faces>\n")
            for (t in 0 until s.nTri) w.write("<${pre}F>${id[s.tri[3 * t]]} ${id[s.tri[3 * t + 1]]} ${id[s.tri[3 * t + 2]]}</${pre}F>\n")
            w.write("</${pre}Faces>\n</${pre}Definition>\n</${pre}Surface>\n"); done += e
        }
    }

    private fun definition(m: LandEdits.Shift) {
        // El área y las cotas extremas serían las de antes; no son obligatorias.
        w.write(tag(drop = setOf("area3DSurf", "elevMax", "elevMin")) + "\n"); val end = "</${x.name}>\n"
        each { n ->
            if (n != "Pnts") { copy(); w.write("\n"); return@each }
            w.write(tag() + "\n"); val e2 = "</${x.name}>\n"
            each { p ->
                if (p != "P") { copy(); return@each }
                val head = tag(); val e3 = "</${x.name}>\n"; val t = text()
                w.write(head)
                if (LandXmlNums.parse(t, n3, 3) < 3 || !n3.all { it.isFinite() }) w.write(esc(t, false))
                else {
                    val was = n3[2] * o.unit; val v = m.z(n3[1] * o.unit, n3[0] * o.unit, was)
                    w.write(if (v == was) esc(t, false) else coord(n3[0]) + " " + coord(n3[1]) + " " + z(v))
                }
                w.write(e3)
            }
            w.write(e2)
        }
        w.write(end)
    }

    // ---------- ejes ----------

    private fun alignment() {
        val name = named(); val gs = edits.filter { it is LandEdit.Grade && it.axis == name }.map { it as LandEdit.Grade }
        if (gs.isEmpty()) return
        open(); val keep = open
        w.write(tag(renamed()) + "\n"); val end = "</${x.name}>\n"
        each { n -> when (n) {
            "CrossSects" -> {}
            "Profile" -> { val pname = named(); group("ProfAlign") {
                val pn = named().ifEmpty { pname.ifEmpty { "Rasante" } }
                gs.firstOrNull { it.profile == pn && it !in done }?.let { open(); profAlign(it); done += it }
            } }
            else -> { copy(); w.write("\n") }
        } }
        w.write(end); open = keep
    }

    private class Raw(val tag: String, val p: Pvi, val radius: String?)

    /** La rasante nueva. Cada quiebre conserva su clase de curva (parábola o circular); una circular que cambia lleva su radio recalculado. */
    private fun profAlign(g: LandEdit.Grade) {
        w.write(tag(renamed()) + "\n"); val end = "</${x.name}>\n"; val pre = prefix()
        val was = ArrayList<Raw>()
        each { n ->
            if (n != "PVI" && n != "ParaCurve" && n != "CircCurve" && n != "UnsymParaCurve") return@each
            val l = num("length") * o.unit / 2; val r = attr("radius")
            val a = if (n == "UnsymParaCurve") num("lengthIn") * o.unit else l; val b = if (n == "UnsymParaCurve") num("lengthOut") * o.unit else l
            if (LandXmlNums.parse(text(), n3, 2) == 2) was += Raw(n, Pvi(n3[0] * o.unit, n3[1] * o.unit, if (a > 0) a else 0.0, if (b > 0) b else 0.0), r)
        }
        was.sortBy { it.p.sta }
        fun slope(l: List<Pvi>, i: Int) = if (i < 0 || i + 1 >= l.size) Double.NaN else (l[i + 1].z - l[i].z) / (l[i + 1].sta - l[i].sta)
        val old = was.map { it.p }
        // Uno que se corrió conserva su clase: se empareja con el que ya no está, del mismo largo y más cercano.
        fun twin(a: Pvi, b: Pvi) = abs(a.lenIn - b.lenIn) < 1e-6 && abs(a.lenOut - b.lenOut) < 1e-6
        val gone = was.indices.filter { r -> g.pvis.none { abs(it.sta - was[r].p.sta) < 1e-6 } }
        val fresh = g.pvis.filter { q -> old.none { abs(it.sta - q.sta) < 1e-6 } }
        fun moved(i: Int, p: Pvi) = gone.filter { twin(old[it], p) }.minByOrNull { abs(old[it].sta - p.sta) }
            ?.takeIf { r -> fresh.filter { twin(old[r], it) }.minByOrNull { abs(it.sta - old[r].sta) } === p } ?: if (was.size == g.pvis.size && i in gone) i else -1
        for ((i, p) in g.pvis.withIndex()) {
            val j = was.indexOfFirst { abs(it.p.sta - p.sta) < 1e-6 }.let { k -> if (k < 0) moved(i, p) else k }
            val at = short(p.sta / o.unit) + " " + z(p.z)
            val g1 = slope(g.pvis, i - 1); val g2 = slope(g.pvis, i)
            val bend = abs(sin(atan(g2)) - sin(atan(g1)))
            w.write(when {
                p.lenIn <= 0 && p.lenOut <= 0 -> "<${pre}PVI>$at</${pre}PVI>\n"
                abs(p.lenIn - p.lenOut) > 1e-6 -> "<${pre}UnsymParaCurve lengthIn=\"${short(p.lenIn / o.unit)}\" lengthOut=\"${short(p.lenOut / o.unit)}\">$at</${pre}UnsymParaCurve>\n"
                j >= 0 && was[j].tag == "CircCurve" && (was[j].radius != null || bend > 1e-9) -> {
                    val same = was[j].radius != null && was[j].p == p && abs(slope(old, j - 1) - g1) < 1e-9 && abs(slope(old, j) - g2) < 1e-9
                    if (!same && !(bend > 1e-9)) "<${pre}PVI>$at</${pre}PVI>\n" // sin quiebre no hay curva circular
                    else "<${pre}CircCurve length=\"${short(2 * p.lenIn / o.unit)}\" radius=\"${if (same) esc(was[j].radius!!) else short(2 * p.lenIn / bend / o.unit)}\">$at</${pre}CircCurve>\n"
                }
                else -> "<${pre}ParaCurve length=\"${short(2 * p.lenIn / o.unit)}\">$at</${pre}ParaCurve>\n"
            })
        }
        w.write(end)
    }

    // ---------- redes ----------

    private fun network() {
        val net = named()
        val st = edits.filter { it is LandEdit.Struct && it.net == net }.associate { (it as LandEdit.Struct).name to it }
        val di = edits.filter { it is LandEdit.Pipe && it.net == net }.associate { (it as LandEdit.Pipe).name to it }
        if (st.isEmpty() && di.isEmpty()) return
        val old = o.pipes.filter { it.network == net }.associateBy { it.name }; val new = now.pipes.filter { it.network == net }.associateBy { it.name }
        open()
        w.write(tag(renamed()) + "\n"); val end = "</${x.name}>\n"
        each { n ->
            if (n != "Structs" && n != "Pipes") { copy(); w.write("\n"); return@each }
            w.write(tag() + "\n"); val e2 = "</${x.name}>\n"
            each { k -> when (k) { "Struct" -> struct(st[named()]); "Pipe" -> pipe(di[named()], old[named()], new[named()]); else -> copy() }; w.write("\n") }
            w.write(e2)
        }
        w.write(end)
    }

    private fun struct(e: LandEdit.Struct?) {
        if (e == null) return copy()
        val set = HashMap<String, String>()
        e.rim?.let { set["elevRim"] = z(it) }; e.sump?.let { set["elevSump"] = z(it) }
        w.write(tag(set) + "\n"); val end = "</${x.name}>"
        each { n -> copy(if (n == "Invert") e.inv[attr("refPipe")?.trim()]?.let { mapOf("elev" to z(it)) }.orEmpty() else emptyMap()); w.write("\n") }
        w.write(end); done += e
    }

    private fun pipe(e: LandEdit.Pipe?, old: LxPipe?, new: LxPipe?) {
        val set = HashMap<String, String>(); val drop = HashSet<String>()
        // La pendiente, en la misma unidad en que venía (m/m o %) y con su signo; de un 0 no se sabe la unidad: no va (es opcional).
        if (old?.slope != null && new?.slope != null && old.slope != new.slope) {
            val a = num("slope")
            if (a == 0.0 || old.slope == 0.0) drop += "slope" else if (a.isFinite()) set["slope"] = short(a * new.slope / old.slope)
        }
        if (e == null) return copy(set, drop)
        // «18 inch Concrete Pipe» ya no sería verdad: se le agrega el diámetro nuevo.
        set["desc"] = listOf(attr("desc").orEmpty(), "BuildLog: diámetro ${LandEdits.mm(e.dia)} mm").filter { it.isNotBlank() }.joinToString(" · ")
        w.write(tag(set, drop) + "\n"); val end = "</${x.name}>"
        each { n ->
            val k = when (n) { "CircPipe" -> "diameter"; "EggPipe", "ElliPipe", "RectPipe" -> "height"; else -> null }
            if (k != null) done += e
            copy(if (k == null) emptyMap() else mapOf(k to short(e.dia / o.diaUnit))); w.write("\n")
        }
        w.write(end)
    }

    // ---------- puntos ----------

    private fun cgPoints(): Unit = each { n ->
        if (n == "CgPoints") return@each cgPoints()
        if (n != "CgPoint") return@each
        val name = named(); val l = edits.filter { it is LandEdit.Point && it.name == name && it !in done }.map { it as LandEdit.Point }
        if (l.isEmpty()) return@each
        // Los atributos se leen antes que el texto: después ya no se está en la etiqueta.
        val heads = l.map { e -> tag(HashMap<String, String>().apply { e.code?.let { put("code", it) }; e.desc?.let { put("desc", it) } }, setOf("pntRef")) }
        val end = "</${x.name}>\n"
        val k = LandXmlNums.parse(text(), n3, 3)
        val at = if (k >= 2) P(n3[1] * o.unit, n3[0] * o.unit) else null
        val i = l.indexOfFirst { at == null || LandEdits.near(it.at, at) }
        if (i < 0) return@each
        val e = l[i]; val h = e.z ?: o.points.firstOrNull { it.name == name && LandEdits.near(it.at, e.at) }?.z
        points.append(heads[i]).append(if (at == null) ne(e.at) else coord(n3[0]) + " " + coord(n3[1])).append(h?.let { " " + z(it) } ?: "").append(end)
        done += e
    }

    companion object {
        const val SUFFIX = " (BuildLog)"
        const val BROKEN = "El LandXML original está dañado o incompleto: no se puede armar el archivo para Civil 3D. Pide el archivo otra vez."

        /**
         * Escribe en [out] (UTF-8; no lo cierra) el LandXML con los objetos de [original] que cambian [edits], copiados de [input] (el archivo
         * guardado, `.xml` o `.zip`). Devuelve los cambios que no se encontraron en el archivo.
         */
        fun write(input: InputStream, original: LandData, edits: List<LandEdit>, out: Writer, limits: DxfLimits = DxfLimits(), progress: ((Long) -> Unit)? = null,
                  cancelled: () -> Boolean = { false }): List<LandEdit> =
            LandXmlReader.open(input, limits, progress, cancelled) { x, _ -> LandXmlEdit(x, original, edits, out, cancelled).run() }.also { out.flush() }

        /** Hasta seis decimales, sin exponente. */
        internal fun short(v: Double): String = BigDecimal(v).setScale(6, RoundingMode.HALF_EVEN).stripTrailingZeros().let { if (it.signum() == 0) "0" else it.toPlainString() }

        internal fun esc(s: String, attr: Boolean = true): String {
            if (s.none { it == '&' || it == '<' || it == '>' || it == '"' || it < ' ' }) return s
            val b = StringBuilder(s.length + 16)
            for (c in s) when {
                c == '&' -> b.append("&amp;"); c == '<' -> b.append("&lt;"); c == '>' -> b.append("&gt;")
                c == '"' && attr -> b.append("&quot;")
                c == '\n' || c == '\t' -> if (attr) b.append("&#").append(c.code).append(';') else b.append(c)
                c < ' ' -> if (c == '\r' && !attr) b.append(c)
                else -> b.append(c)
            }
            return b.toString()
        }
    }
}
