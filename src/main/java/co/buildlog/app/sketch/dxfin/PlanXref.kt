package co.buildlog.app.sketch.dxfin

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Las referencias externas que no vienen en el archivo (0.24.0): si en la app hay otro plano recibido que se llama igual, o uno
 * que el usuario buscó desde «Lo que el plano no muestra», su dibujo se pega donde va, como en AutoCAD. Solo un nivel: lo que
 * el plano pegado a su vez pega no se busca.
 */
object PlanXref {
    /** El nombre corto de un plano o de una referencia: sin carpeta ni extensión, en mayúsculas («C:\x\Topo.dwg» → «TOPO»). */
    fun key(nameOrPath: String): String = short(nameOrPath).uppercase()

    /** Los nombres cortos de las referencias que faltan en [d], cada uno una vez. */
    fun keys(d: DxfDrawing): List<String> = d.xrefUses.map { it.key }.distinct()

    /**
     * [d] con los planos [found] (por nombre corto, de [key]) pegados donde van. Las capas del plano pegado llegan como «NOMBRE|capa»
     * (como en AutoCAD); su capa «0», en la capa de la inserción. Lo pegado va debajo de lo del plano (antes en el orden de dibujo,
     * como suele verse en AutoCAD): las tapas de fondo del plano tapan lo pegado y no al revés. Si con lo pegado pasa de
     * [maxVertices] vértices, lo que no cabe queda por fuera (con aviso); si no cabe nada, el dibujo queda igual, sin copiarlo.
     * Las referencias pegadas en todas sus inserciones dejan de estar en [DxfInfo.xrefs].
     */
    fun merge(d: DxfDrawing, found: Map<String, DxfDrawing>, maxVertices: Int): DxfDrawing {
        if (d.xrefUses.none { found.containsKey(it.key) }) return d
        val ls = d.lines; val ps = d.points
        // Primero se decide qué cabe, sin copiar nada: así los arreglos salen de su tamaño justo (un plano grande no se copia dos veces).
        var vertices = ls.vertices.toLong()
        val put = ArrayList<XrefUse>(); val left = ArrayList<XrefUse>()
        var leftOut = 0
        var nl = ls.count; var nv = ls.vertices; var np = ps.count; var nt = d.texts.size
        for (u in d.xrefUses) {
            val x = found[u.key]
            if (x == null) { left += u; continue }
            val need = x.lines.vertices.toLong() + x.points.count
            if (vertices + need > maxVertices) { leftOut++; left += u; continue }
            vertices += need; put += u
            nl += x.lines.count; nv += x.lines.vertices; np += x.points.count; nt += x.texts.size
        }
        val warnings = ArrayList(d.info.warnings)
        if (leftOut > 0) warnings += "Los planos pegados no caben todos en la memoria del teléfono: " +
            (if (leftOut == 1) "1 copia de ellos no se ve." else "$leftOut copias de ellos no se ven.")
        if (put.isEmpty()) return DxfDrawing(d.layers, ls, ps, d.texts, info(d.info, d.info.xrefs, warnings), d.geo, d.blocks, d.linetypes, d.xrefUses, d.land, pics = d.pics, sheets = d.sheets)

        val layers = d.layers.map { DxfLayer(it.name, it.rgb, it.off, it.frozen).also { n -> n.count = it.count } }.toMutableList()
        val layerIx = HashMap<String, Int>().apply { layers.forEachIndexed { i, l -> putIfAbsent(l.name.uppercase(), i) } }
        val xy = DoubleArray(nv * 2); val start = IntArray(nl + 1); val lay = IntArray(nl); val rgb = IntArray(nl); val sty = IntArray(nl)
        val pxy = DoubleArray(np * 2); val play = IntArray(np); val prgb = IntArray(np)
        val texts = ArrayList<DxfText>(nt)
        val pics = ArrayList<PlanPic>()
        val wide = if (ls.wide != null || put.any { found.getValue(it.key).lines.wide != null }) FloatArray(nl) else null
        val linetypes = ArrayList(d.linetypes)
        var line = 0; var v = 0; var pt = 0
        for (u in put) {
            val x = found.getValue(u.key)
            val xl = x.lines
            val scale = sqrt(abs(u.a * u.d - u.b * u.c))
            // Capas: «NOMBRE|capa»; la «0», la de la inserción.
            val map = IntArray(x.layers.size) { li ->
                val l = x.layers[li]
                if (l.name == "0" && u.layer in layers.indices) u.layer
                else {
                    val name = (short(u.shown) + "|" + l.name).take(255)
                    layerIx.getOrPut(name.uppercase()) { layers += DxfLayer(name, l.rgb, l.off, l.frozen); layers.size - 1 }
                }
            }
            fun layerOf(li: Int) = if (li in map.indices) map[li] else u.layer.coerceIn(0, layers.size - 1)
            // Tipos de línea: los del plano pegado, con la escala de la inserción.
            val ltMap = IntArray(x.linetypes.size) { k ->
                if (linetypes.size >= 0xFFFE) 0 else {
                    val t = x.linetypes[k]
                    linetypes += if (abs(scale - 1.0) < 1e-9) t else LineType(t.name, DoubleArray(t.dashes.size) { t.dashes[it] * scale })
                    linetypes.size
                }
            }
            val first = line
            for (i in 0 until xl.count) {
                start[line] = v
                val li = layerOf(xl.layer[i]); lay[line] = li; rgb[line] = xl.rgb[i]
                val s0 = xl.style(i); val lt = LineStyle.lt(s0)
                wide?.set(line, (xl.wide(i) * scale).toFloat())
                sty[line] = LineStyle.of(if (lt in 1..ltMap.size) ltMap[lt - 1] else 0, LineStyle.lw(s0), s0 and LineStyle.FLAGS)
                for (k in xl.start[i] until xl.start[i + 1]) {
                    val px = xl.xy[2 * k]; val py = xl.xy[2 * k + 1]
                    xy[2 * v] = u.a * px + u.b * py + u.e; xy[2 * v + 1] = u.c * px + u.d * py + u.f; v++
                }
                line++
                if (li in layers.indices) layers[li].count++
            }
            val xp = x.points
            for (i in 0 until xp.count) {
                val px = xp.xy[2 * i]; val py = xp.xy[2 * i + 1]
                pxy[2 * pt] = u.a * px + u.b * py + u.e; pxy[2 * pt + 1] = u.c * px + u.d * py + u.f
                val li = layerOf(xp.layer[i]); play[pt] = li; prgb[pt] = xp.rgb[i]; pt++
                if (li in layers.indices) layers[li].count++
            }
            for (t in x.texts) {
                val r = Math.toRadians(t.rot)
                val dx = u.a * cos(r) + u.b * sin(r); val dy = u.c * cos(r) + u.d * sin(r)
                val qx = -u.a * sin(r) + u.b * cos(r); val qy = -u.c * sin(r) + u.d * cos(r)
                val li = layerOf(t.layer)
                texts += DxfText(u.a * t.x + u.b * t.y + u.e, u.c * t.x + u.d * t.y + u.f, t.h * hypot(qx, qy), Math.toDegrees(atan2(dy, dx)),
                    t.s, li, t.rgb, t.ha, t.va, order = first + t.order.coerceIn(0, xl.count),
                    wf = (t.wf * hypot(dx, dy) / hypot(qx, qy)).toFloat().let { if (it.isFinite() && it > 0f) it else 1f }, span = t.span * hypot(dx, dy), line = t.line)
                if (li in layers.indices) layers[li].count++
            }
        }
        for (u in put) for (g in found.getValue(u.key).pics) {
            val x = found.getValue(u.key)
            val name = (short(u.shown) + "|" + x.layers[g.layer].name).take(255)
            val li = if (x.layers[g.layer].name == "0") u.layer.coerceIn(0, layers.size - 1) else layerIx[name.uppercase()] ?: continue
            pics += PlanPic(g.data, u.a * g.ox + u.b * g.oy + u.e, u.c * g.ox + u.d * g.oy + u.f, u.a * g.ux + u.b * g.uy, u.c * g.ux + u.d * g.uy,
                u.a * g.vx + u.b * g.vy, u.c * g.vx + u.d * g.vy, li, 0)
            layers[li].count++
        }
        // Lo del plano, encima: sus textos cuentan también las polilíneas pegadas que van antes.
        val head = line
        for (i in 0 until ls.count) {
            start[line] = v; lay[line] = ls.layer[i]; rgb[line] = ls.rgb[i]; sty[line] = ls.style(i); wide?.set(line, ls.wide(i))
            for (k in ls.start[i] until ls.start[i + 1]) { xy[2 * v] = ls.xy[2 * k]; xy[2 * v + 1] = ls.xy[2 * k + 1]; v++ }
            line++
        }
        start[nl] = v
        for (i in 0 until ps.count) { pxy[2 * pt] = ps.xy[2 * i]; pxy[2 * pt + 1] = ps.xy[2 * i + 1]; play[pt] = ps.layer[i]; prgb[pt] = ps.rgb[i]; pt++ }
        for (t in d.texts) texts += if (t.order == Int.MAX_VALUE) t
            else DxfText(t.x, t.y, t.h, t.rot, t.s, t.layer, t.rgb, t.ha, t.va, order = (t.order.toLong() + head).coerceAtMost(Int.MAX_VALUE - 1L).toInt(), wf = t.wf, span = t.span, line = t.line)
        for (g in d.pics) pics += PlanPic(g.data, g.ox, g.oy, g.ux, g.uy, g.vx, g.vy, g.layer, g.order + head)
        // Ya no falta la referencia que se pegó en todas sus inserciones.
        val missing = left.map { it.key }.toSet()
        val pasted = put.map { it.key }.toSet() - missing
        return DxfDrawing(layers, Polys(xy, start, lay, rgb, nl, sty, wide), Pts(pxy, play, prgb, np), texts,
            info(d.info, d.info.xrefs.filter { key(it) !in pasted }, warnings), d.geo, d.blocks, linetypes, left, d.land,
            pics = pics, sheets = d.sheets)
    }

    /** [i] con otras referencias que faltan y otros avisos. */
    private fun info(i: DxfInfo, xrefs: List<String>, warnings: List<String>) = DxfInfo(i.version, i.charset, i.insUnits, i.extMin, i.extMax,
        i.counts, i.skipped, i.paperSpace, i.damaged, i.leftOut, i.limit, i.truncated, warnings, xrefs, i.missingBlocks, i.missingMore,
        i.xrefsMore, i.readMs, i.sheets)

    /** El nombre del archivo sin carpeta ni extensión, como viene. */
    private fun short(s: String) = s.substringAfterLast('/').substringAfterLast('\\').trim().let { n -> n.substringBeforeLast('.').ifBlank { n } }
}
