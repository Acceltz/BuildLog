package co.buildlog.app.sketch.landxml

import co.buildlog.app.TableData
import co.buildlog.app.sketch.Box
import co.buildlog.app.sketch.Coords
import co.buildlog.app.sketch.Geom
import co.buildlog.app.sketch.P
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Los textos y las cuentas de «Objetos del diseño» (0.28.0): qué trae el LandXML, el perfil de un eje, sus secciones y las tablas de
 * volúmenes. Puro; `LandObjectsTest`.
 */
object LandObjects {
    /** Un objeto de la lista: sus datos y su caja ([box], en coordenadas del archivo) para «Ver en el plano». */
    class Item(val title: String, val rows: List<Pair<String, String>>, val box: Box?)
    class Group(val title: String, val items: List<Item>, val more: Int = 0)

    /** Cuántos objetos de cada clase se listan (los demás se cuentan). */
    const val MAX_ITEMS = 200

    fun box(pts: Iterable<P>): Box? {
        var b: Box? = null
        for (p in pts) if (p.x.isFinite() && p.y.isFinite()) { val q = Box(p.x, p.y, p.x, p.y); b = b?.union(q) ?: q }
        return b
    }

    fun axis(a: LxAlignment): Item {
        val rows = arrayListOf("Abscisas" to "${station(a, a.staStart)} a ${station(a, a.staStart + a.length)}", "Largo" to Coords.meters(a.length) + " m")
        rows += "Rasante" to (a.design()?.name?.ifBlank { "sí" } ?: "no trae")
        rows += "Secciones" to if (a.sections.isEmpty()) "no trae" else a.sections.size.toString()
        return Item(a.name.ifBlank { "Eje" }, rows, box(a.pts))
    }

    fun surface(s: LxSurface): Item {
        val used = BooleanArray(s.nPts)
        for (v in s.tri) if (v in used.indices) used[v] = true
        // Sin guardar los puntos: con una superficie de millones no cabían.
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE; var x0 = lo; var y0 = lo; var x1 = hi; var y1 = hi
        for (i in 0 until s.nPts) if (used[i]) { val z = s.xyz[3 * i + 2]; if (z.isFinite()) { lo = min(lo, z); hi = max(hi, z); val x = s.xyz[3 * i]; val y = s.xyz[3 * i + 1]
            if (x.isFinite() && y.isFinite()) { x0 = min(x0, x); y0 = min(y0, y); x1 = max(x1, x); y1 = max(y1, y) } } }
        val rows = ArrayList<Pair<String, String>>()
        if (lo <= hi) rows += "Cotas" to "${Coords.meters(lo)} a ${Coords.meters(hi)} m"
        rows += "Triángulos" to count(s.nTri)
        return Item(s.name.ifBlank { "Superficie" }, rows, if (x0 <= x1) Box(x0, y0, x1, y1) else null)
    }

    /** Lo demás del archivo: redes, puntos, parcelas y líneas de rasgo. Los ejes y las superficies van aparte. */
    fun others(d: LandData): List<Group> {
        val out = ArrayList<Group>()
        val nets = (d.pipes.map { it.network } + d.structs.map { it.network }).distinct()
        if (nets.isNotEmpty()) out += Group("Redes de tuberías", nets.map { n ->
            val p = d.pipes.filter { it.network == n }; val s = d.structs.filter { it.network == n }
            val rows = arrayListOf("Tubos" to "${count(p.size)} · ${Coords.meters(p.sumOf { (it.b - it.a).len() })} m", "Pozos y estructuras" to count(s.size))
            for ((dia, g) in p.filter { it.dia != null }.groupBy { (it.dia!! * 1000).roundToLong() }.toSortedMap().entries.take(12))
                rows += "Diámetro $dia mm" to "${count(g.size)} · ${Coords.meters(g.sumOf { (it.b - it.a).len() })} m"
            Item(n.trim().ifBlank { "Red sin nombre" }, rows, box(p.flatMap { listOf(it.a, it.b) } + s.map { it.at }))
        })
        if (d.points.isNotEmpty()) out += Group("Puntos", d.points.groupBy { it.code.trim() }.entries.sortedByDescending { it.value.size }.map { (c, g) ->
            Item(c.ifBlank { "Sin código" }, listOf("Puntos" to count(g.size)), box(g.map { it.at })) }.let { it.take(MAX_ITEMS) }, max(0, d.points.distinctBy { it.code.trim() }.size - MAX_ITEMS))
        for ((parcel, title) in listOf(true to "Parcelas", false to "Líneas de rasgo")) {
            val l = d.lines.filter { it.parcel == parcel }
            if (l.isNotEmpty()) out += Group(title, l.take(MAX_ITEMS).map { Item(it.name.trim().ifBlank { "Sin nombre" }, LandPick.lineRows(it), box(it.pts)) }, max(0, l.size - MAX_ITEMS))
        }
        return out
    }

    internal fun count(n: Int) = String.format(java.util.Locale.US, "%,d", n).replace(',', '.')
    fun station(a: LxAlignment, internal: Double): String = Geom.abscisa(a.shown(internal).let { if (abs(it - it.roundToLong()) < 0.005) it.roundToLong().toDouble() else it })

    // ---------- perfil ----------

    /** El perfil del eje: abscisas internas [sta] con el terreno y la rasante en cada una (NaN: no hay). [from]: de dónde sale el terreno. */
    class Profile(val sta: DoubleArray, val ground: DoubleArray, val design: DoubleArray, val from: String?)

    /** El perfil de [a]: su terreno, o el de la superficie [ground] cortada por el eje si no trae. Nulo si no hay nada que dibujar. */
    fun profile(a: LxAlignment, ground: LxSurface?, cancelled: () -> Boolean = { false }): Profile? {
        val g = a.ground(); val d = a.design(); val len = a.length
        if (!(len > 1e-6)) return null
        val n = 600
        val sta = (DoubleArray(n + 1) { a.staStart + len * it / n } .asIterable() + (g?.sta?.asIterable() ?: emptyList()) + (d?.sta?.asIterable() ?: emptyList()))
            .filter { it.isFinite() && it >= a.staStart - 1e-6 && it <= a.staStart + len + 1e-6 }.distinct().sorted().toDoubleArray()
        val gz = DoubleArray(sta.size) { i ->
            if (i and 255 == 0 && cancelled()) throw kotlin.coroutines.cancellation.CancellationException("Cancelado")
            (if (g != null) LandQuery.groundAt(g, sta[i]) else ground?.let { s -> LandQuery.along(a, sta[i])?.let { LandQuery.surfaceZ(s, it.first) } }) ?: Double.NaN
        }
        val dz = DoubleArray(sta.size) { d?.let { p -> LandQuery.grade(p, sta[it]) } ?: Double.NaN }
        if (gz.none { it.isFinite() } && dz.none { it.isFinite() }) return null
        return Profile(sta, gz, dz, if (gz.none { it.isFinite() }) null else if (g != null) "del perfil de terreno del archivo" else "de la superficie «${ground?.name}»")
    }

    /** Los quiebres de la rasante: abscisa, cota, largo de la curva vertical y pendiente hasta el siguiente. */
    fun breaks(a: LxAlignment): List<List<String>> {
        val p = a.design() ?: return emptyList()
        return p.sta.indices.filter { p.sta[it].isFinite() && p.z[it].isFinite() }.map { i ->
            val curve = (p.lenIn.getOrElse(i) { 0.0 } + p.lenOut.getOrElse(i) { 0.0 }).takeIf { it > 0 }
            val slope = if (i + 1 < p.size && p.sta[i + 1] - p.sta[i] > 1e-6) (p.z[i + 1] - p.z[i]) / (p.sta[i + 1] - p.sta[i]) * 100 else null
            listOf(station(a, p.sta[i]), Coords.meters(p.z[i]), curve?.let { Geom.num(it) } ?: "—", slope?.takeIf { it.isFinite() }?.let { Geom.num(it) + " %" } ?: "—")
        }
    }

    // ---------- secciones ----------

    /** Hasta dónde se cuenta a cada lado del eje. */
    sealed class Width {
        /** Lo que mide el corredor en cada sección ([LandSections.extent]). */
        object Corridor : Width()
        object All : Width()
        class Side(val m: Double) : Width()
    }

    /** Los nombres de las líneas de las secciones de [a]: de terreno o de diseño. */
    fun names(a: LxAlignment, design: Boolean): List<String> =
        a.sections.flatMap { s -> s.surfs.filter { !it.part && it.design == design }.map { it.name } }.distinct()

    /** ¿Casi todas las secciones dicen cuánto mide el corredor? */
    fun hasExtent(a: LxAlignment) = a.sections.isNotEmpty() && a.sections.count { LandSections.extent(it) != null } * 2 > a.sections.size

    /** Hasta dónde llega la app al cortar secciones, y cuántas como máximo. */
    const val MAX_CUTS = 2000

    /** Las secciones de [a] cortadas de dos superficies cada [step] m, a [half] m a cada lado: las abscisas redondas y las dos puntas. */
    fun cuts(a: LxAlignment, ground: LxSurface?, design: LxSurface?, step: Double, half: Double, cancelled: () -> Boolean = { false }): List<LandQuery.Section> {
        val end = a.staStart + a.length
        val st = max(step, a.length / MAX_CUTS)
        val sta = ArrayList<Double>(); sta += a.staStart
        var k = ceil((a.staStart + 1e-3) / st) * st
        while (k < end - 1e-3) { sta += k; k += st }
        sta += end
        return sta.mapNotNull {
            if (cancelled()) throw kotlin.coroutines.cancellation.CancellationException("Cancelado")
            // En las puntas del eje el corte cae justo sobre el borde de la superficie: 2 mm hacia adentro.
            val at = if (a.length > 0.01) it.coerceIn(a.staStart + 0.002, end - 0.002) else it
            LandQuery.cut(a, at, ground, design, half)?.let { s -> if (at == it) s else LandQuery.Section(it, s.name, s.fromFile, s.ground, s.design, s.gradeZ, s.surface) }
        }
    }

    /** Las áreas de la sección [s] en el ancho [w] ([own]: la del archivo, para el ancho del corredor); nulas si le falta una línea. */
    fun areas(s: LandQuery.Section, w: Width, own: LxSection?): LandSections.Areas? {
        var g = s.ground ?: return null; var d = s.design ?: return null
        val r = when (w) { Width.All -> null; is Width.Side -> -w.m to w.m; Width.Corridor -> own?.let { LandSections.extent(it) } ?: return null }
        if (r != null) { g = g.within(r.first, r.second); d = d.within(r.first, r.second) }
        return LandSections.areas(g, d).takeIf { it.width > 1e-6 }
    }

    // ---------- textos y tablas ----------

    fun m3(v: Double) = Coords.meters(v) + " m³"
    fun m2(v: Double) = Coords.meters(v) + " m²"

    /**
     * La tabla de volúmenes por secciones para el informe: a lo sumo las filas que caben en una tabla. Si hay más secciones, cada fila
     * junta varias: el volumen es la suma de todas y el área, la de la última. La última fila es el total.
     */
    fun table(a: LxAlignment, rows: List<LandVolume.Row>): TableData {
        val room = TableData.MAX_ROWS - 1
        val k = max(1, ceil(max(0, rows.size - 1) / (room - 1.0)).toInt())
        val out = ArrayList<List<String>>()
        var i = 0
        while (i < rows.size) {
            val to = if (i == 0) 0 else min(i + k - 1, rows.size - 1)
            val g = rows.subList(i, to + 1); val r = g.last()
            out += listOf(station(a, r.sta), r.cut?.let { Coords.meters(it) } ?: "sin datos", r.fill?.let { Coords.meters(it) } ?: "sin datos",
                Coords.meters(g.sumOf { it.vCut }), Coords.meters(g.sumOf { it.vFill }), Coords.meters(r.sumCut - r.sumFill))
            i = to + 1
        }
        rows.lastOrNull()?.let { out += listOf("Total", "", "", Coords.meters(it.sumCut), Coords.meters(it.sumFill), Coords.meters(it.sumCut - it.sumFill)) }
        return TableData(COLS, out)
    }
    val COLS = listOf("Abscisa", "Área de corte (m²)", "Área de relleno (m²)", "Corte (m³)", "Relleno (m³)", "Corte − relleno acumulado (m³)")

    /** Los datos de un volumen entre superficies, para la pantalla y el informe. */
    fun rows(r: LandVolume.Result): List<Pair<String, String>> {
        val out = arrayListOf("Corte" to m3(r.cut), "Relleno" to m3(r.fill),
            (if (r.net >= 0) "Sobra (corte − relleno)" else "Falta (relleno − corte)") to m3(abs(r.net)),
            "Área en corte" to m2(r.cutArea), "Área en relleno" to m2(r.fillArea))
        if (r.equal > 0.01) out += "Área sin cambio" to m2(r.equal)
        out += listOf(
            "Corte más alto" to Geom.num(r.maxCut) + " m", "Relleno más alto" to Geom.num(r.maxFill) + " m")
        if (r.missing > 0.005 * (r.asked ?: 0.0) + 0.01) out += "Área sin datos" to m2(r.missing)
        return out
    }

    /** Cómo queda [r] frente al volumen [v] que ya traía el archivo entre las mismas superficies; nulo si no es comparable. */
    fun compare(v: LxVolume, r: LandVolume.Result): String? {
        fun near(a: Double, b: Double) = abs(a - b) <= 0.01 * max(abs(a), abs(b)) + 0.05
        return when {
            near(v.cut, r.cut) && near(v.fill, r.fill) -> "Da lo mismo que el volumen «${v.name}» que calculó Civil 3D."
            // Pasa en el ejemplo de Autodesk: el archivo le dice corte a lo que queda encima del terreno.
            near(v.cut, r.fill) && near(v.fill, r.cut) -> "Los números son los mismos del volumen «${v.name}» de Civil 3D, pero ese archivo los trae cambiados: llama corte a lo que aquí es relleno."
            else -> "El volumen «${v.name}» de Civil 3D dice corte ${m3(v.cut)} y relleno ${m3(v.fill)}. Pregunta al diseñador qué límite usó."
        }
    }
}
