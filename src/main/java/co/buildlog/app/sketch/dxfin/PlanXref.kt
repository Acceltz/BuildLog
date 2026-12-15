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
     * (como en AutoCAD); su capa «0», en la capa de la inserción. Si con lo pegado pasa de [maxVertices] vértices, lo que no cabe
     * queda por fuera (con aviso). Las referencias pegadas dejan de estar en [DxfInfo.xrefs].
     */
    fun merge(d: DxfDrawing, found: Map<String, DxfDrawing>, maxVertices: Int): DxfDrawing {
        if (d.xrefUses.none { found.containsKey(it.key) }) return d
        val ls = d.lines
        val layers = d.layers.map { DxfLayer(it.name, it.rgb, it.off, it.frozen).also { n -> n.count = it.count } }.toMutableList()
        val layerIx = HashMap<String, Int>().apply { layers.forEachIndexed { i, l -> putIfAbsent(l.name.uppercase(), i) } }
        val xy = DArr(ls.vertices * 2 + 16); val start = IArr(ls.count + 16); val lay = IArr(ls.count + 16); val rgb = IArr(ls.count + 16)
        val sty = IArr(ls.count + 16)
        for (i in 0 until ls.count) { start.add(xy.n / 2); lay.add(ls.layer[i]); rgb.add(ls.rgb[i]); sty.add(ls.style(i)) }
        for (k in 0 until ls.vertices * 2) xy.add(ls.xy[k])
        val pxy = DArr(); val play = IArr(); val prgb = IArr()
        val ps = d.points
        for (i in 0 until ps.count) { pxy.add(ps.xy[2 * i]); pxy.add(ps.xy[2 * i + 1]); play.add(ps.layer[i]); prgb.add(ps.rgb[i]) }
        val texts = ArrayList(d.texts)
        val linetypes = ArrayList(d.linetypes)
        val warnings = ArrayList(d.info.warnings)
        var vertices = ls.vertices.toLong()
        // Las inserciones que no se pegan (sin plano, o sin espacio).
        val left = ArrayList<XrefUse>()
        var leftOut = 0
        for (u in d.xrefUses) {
            val x = found[u.key]
            if (x == null) { left += u; continue }
            val xl = x.lines
            if (vertices + xl.vertices + x.points.count > maxVertices) { leftOut++; left += u; continue }
            vertices += xl.vertices + x.points.count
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
            val first = lay.n
            for (i in 0 until xl.count) {
                start.add(xy.n / 2)
                val li = layerOf(xl.layer[i]); lay.add(li); rgb.add(xl.rgb[i])
                val s0 = xl.style(i); val lt = LineStyle.lt(s0)
                sty.add(LineStyle.of(if (lt in 1..ltMap.size) ltMap[lt - 1] else 0, LineStyle.lw(s0), s0 and LineStyle.FLAGS))
                for (k in xl.start[i] until xl.start[i + 1]) {
                    val px = xl.xy[2 * k]; val py = xl.xy[2 * k + 1]
                    xy.add(u.a * px + u.b * py + u.e); xy.add(u.c * px + u.d * py + u.f)
                }
                if (li in layers.indices) layers[li].count++
            }
            val xp = x.points
            for (i in 0 until xp.count) {
                val px = xp.xy[2 * i]; val py = xp.xy[2 * i + 1]
                pxy.add(u.a * px + u.b * py + u.e); pxy.add(u.c * px + u.d * py + u.f)
                val li = layerOf(xp.layer[i]); play.add(li); prgb.add(xp.rgb[i])
                if (li in layers.indices) layers[li].count++
            }
            for (t in x.texts) {
                val r = Math.toRadians(t.rot)
                val dx = u.a * cos(r) + u.b * sin(r); val dy = u.c * cos(r) + u.d * sin(r)
                val qx = -u.a * sin(r) + u.b * cos(r); val qy = -u.c * sin(r) + u.d * cos(r)
                val li = layerOf(t.layer)
                texts += DxfText(u.a * t.x + u.b * t.y + u.e, u.c * t.x + u.d * t.y + u.f, t.h * hypot(qx, qy), Math.toDegrees(atan2(dy, dx)),
                    t.s, li, t.rgb, t.ha, t.va, order = first + t.order.coerceIn(0, xl.count))
                if (li in layers.indices) layers[li].count++
            }
        }
        start.add(xy.n / 2)
        if (leftOut > 0) warnings += "Con los planos pegados el dibujo pasa del tope del teléfono: $leftOut inserciones de referencias externas quedaron por fuera."
        val info0 = d.info
        // Ya no falta la referencia que se pegó en todas sus inserciones.
        val missing = left.map { it.key }.toSet()
        val pasted = d.xrefUses.map { it.key }.toSet() - missing
        val xrefs = info0.xrefs.filter { key(it) !in pasted }
        val info = DxfInfo(info0.version, info0.charset, info0.insUnits, info0.extMin, info0.extMax, info0.counts, info0.skipped, info0.paperSpace,
            info0.damaged, info0.leftOut, info0.limit, info0.truncated, warnings, xrefs, info0.missingBlocks, info0.missingMore, info0.xrefsMore,
            info0.readMs)
        return DxfDrawing(layers, Polys(xy.a.copyOf(xy.n), start.a.copyOf(start.n), lay.a.copyOf(lay.n), rgb.a.copyOf(rgb.n), lay.n, sty.a.copyOf(sty.n)),
            Pts(pxy.a.copyOf(pxy.n), play.a.copyOf(play.n), prgb.a.copyOf(prgb.n), play.n), texts, info, d.geo, d.blocks, linetypes,
            left)
    }

    /** El nombre del archivo sin carpeta ni extensión, como viene. */
    private fun short(s: String) = s.substringAfterLast('/').substringAfterLast('\\').trim().let { n -> n.substringBeforeLast('.').ifBlank { n } }
}
