package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.*

/** Datos que no cuadran en una entidad: se salta esa entidad (sin la pila, que no sirve aquí y cuesta). */
internal class Bad : Exception() { override fun fillInStackTrace() = this }

/**
 * Lo que comparten el lector de DXF y el de DWG: las capas, los bloques, las curvas pasadas a tramos rectos (arcos, «bulge»,
 * elipses y NURBS), el desarme de los bloques insertados con sus topes y el [DxfDrawing] final. Cada lector lee su formato y
 * entrega aquí entidades en un [Bag] (el de un bloque o [scratch] para el espacio modelo, que se dibuja con [flush]).
 */
internal abstract class PlanBuilder(val lim: DxfLimits, val cancelled: () -> Boolean) {
    // ---------- capas, bloques y resultado ----------
    class LB(val name: String, var rgb: Int, var off: Boolean, var frozen: Boolean) { var count = 0 }
    val layers = ArrayList<LB>()
    private val layerIdx = HashMap<String, Int>()
    val blocks = HashMap<String, BlockDef>()
    private var blockVertices = 0
    val scratch = Bag()
    private val out = Bag()
    private val texts = ArrayList<DxfText>()

    val counts = HashMap<String, Int>()
    val skipped = HashMap<String, Int>()
    var paper = 0
    var damaged = 0
    var leftOut = 0
    private var limitMsg: String? = null
    var full = false
    private var hitNow = false
    val warnings = LinkedHashSet<String>()
    /**
     * Referencias externas y bloques que faltan, para «Lo que el plano no muestra»: los primeros [MAX_MISSING] de cada uno con su
     * nombre (la clave en mayúsculas, como los busca el lector: «poste» y «POSTE» son uno) y los demás contados aparte, con tope.
     */
    private val xrefNames = LinkedHashMap<String, String>()
    private val blockNames = LinkedHashMap<String, String>()
    private val xrefMore = HashSet<String>()
    private val blockMore = HashSet<String>()
    private val t0 = System.nanoTime()
    private var work = 0L

    /** Tolerancia de los arcos (unidades del dibujo). */
    var tol = 0.02
    /** Los puntos de la curva que se está armando. */
    val tmp = DArr()

    init { layer("0") }

    /** Tolerancia de los arcos: 2 cm en las unidades del dibujo, y nunca más de 0,02 unidades (hay programas que declaran
     * pulgadas con las coordenadas en metros: GDAL, por ejemplo). */
    fun setUnits(insUnits: Int) { tol = minOf(0.02, 0.02 / DxfReader.unitToMeters(insUnits)) }

    fun layer(name: String): Int {
        val key = name.uppercase()
        layerIdx[key]?.let { return it }
        layers += LB(name.ifBlank { "0" }, Aci.rgb(7), off = false, frozen = false)
        layerIdx[key] = layers.size - 1
        return layers.size - 1
    }

    fun fin(v: Double): Double { if (!v.isFinite()) throw Bad(); return v }

    /** La polilínea de [tmp] en [bag], pasada por [xf]. */
    fun addPoly(bag: Bag, xf: Xf, lay: Int, col: Int) {
        if (blockRoom(bag, tmp.n / 2)) bag.poly(tmp, xf, lay, col)
    }

    /**
     * Lo que se guarda dentro de un bloque (vértices, puntos, textos e inserciones) cuenta contra un mismo tope: un bloque con
     * un millón de inserciones cabe en 20 MB y no en la memoria de un teléfono de 2 GB (auditoría 2026-12-13). Falso: no cabe.
     */
    fun blockRoom(bag: Bag, k: Int): Boolean {
        if (bag === scratch) return true
        if (blockVertices + k > lim.maxVertices) { setLimit("Los bloques del plano tienen demasiados vértices, textos o inserciones: se dejó por fuera una parte."); return false }
        blockVertices += k
        return true
    }

    /** Arco de centro ([cx], [cy]) y radio [r] desde [a0] (rad) barriendo [sweep] (rad, negativo = sentido del reloj), a [tmp]. */
    fun arc(cx: Double, cy: Double, r: Double, a0: Double, sweep: Double) {
        if (r <= 0 || !r.isFinite()) throw Bad()
        val k = segments(r, abs(sweep))
        val n0 = tmp.n
        for (i in 0..k) {
            val a = a0 + sweep * i / k
            tmp.add(cx + r * cos(a)); tmp.add(cy + r * sin(a))
        }
        // Vuelta completa: el último punto es exactamente el primero.
        if (abs(sweep) >= 2 * PI - 1e-12) { tmp.a[tmp.n - 2] = tmp.a[n0]; tmp.a[tmp.n - 1] = tmp.a[n0 + 1] }
    }

    /**
     * Barrido contra el reloj de [a0] a [a1] (rad), en (0, 2π], con el resto de la división: sumar vueltas hasta pasar el ángulo
     * inicial no terminaba con un ángulo de 1E20 (auditoría 2026-12-13). Igual inicio y fin (o casi) es la vuelta completa.
     */
    fun sweep(a0: Double, a1: Double): Double {
        val r = (a1 - a0) % (2 * PI)
        val s = if (r < 0) r + 2 * PI else r
        return if (s < 1e-9 || !s.isFinite()) 2 * PI else s
    }

    /** Tramos para un arco: el error de la cuerda no pasa de la tolerancia, al menos 24 por vuelta y a lo sumo 720 por arco. */
    fun segments(r: Double, sweep: Double): Int {
        val step = if (r <= tol) PI / 2 else 2 * acos(1 - tol * 0.9 / r)
        val byTol = ceil(sweep / step)
        val byTurn = ceil(sweep / (2 * PI / 24))
        return max(1.0, max(byTol, byTurn)).coerceAtMost(720.0).toInt()
    }

    /** Arco por «bulge» de (x1, y1) a (x2, y2), sin el primer punto (ya está), a [tmp]. */
    fun bulgeTo(x1: Double, y1: Double, x2: Double, y2: Double, b: Double) {
        if (abs(b) < 1e-12 || (x1 == x2 && y1 == y2)) { tmp.add(x2); tmp.add(y2); return }
        val dx = x2 - x1; val dy = y2 - y1
        val k = (1 - b * b) / (4 * b)
        val cx = (x1 + x2) / 2 - dy * k; val cy = (y1 + y2) / 2 + dx * k
        val r = hypot(x1 - cx, y1 - cy)
        val a0 = atan2(y1 - cy, x1 - cx)
        val sweep = 4 * atan(b)
        val m = segments(r, abs(sweep))
        for (i in 1 until m) { val a = a0 + sweep * i / m; tmp.add(cx + r * cos(a)); tmp.add(cy + r * sin(a)) }
        tmp.add(x2); tmp.add(y2)
    }

    /** Polilínea de los puntos [xs] con sus «bulge» [bs] (uno por punto), cerrada o no, a [bag]. */
    fun polyFrom(bag: Bag, xs: DArr, bs: DArr, closed: Boolean, xf: Xf, lay: Int, col: Int) {
        val m = xs.n / 2
        if (m < 2) return
        tmp.clear()
        tmp.add(xs.a[0]); tmp.add(xs.a[1])
        val segs = if (closed) m else m - 1
        for (s in 0 until segs) {
            val j = (s + 1) % m
            bulgeTo(xs.a[2 * s], xs.a[2 * s + 1], xs.a[2 * j], xs.a[2 * j + 1], bs.a[s])
        }
        addPoly(bag, xf, lay, col)
    }

    /**
     * Elipse de centro ([cx], [cy]) y eje mayor ([mx], [my], [mz]) (los dos en el mundo), con su [ratio] y su extrusión, de [t0] a
     * [t1] (rad), a [tmp].
     */
    fun ellipse(cx: Double, cy: Double, mx: Double, my: Double, mz: Double, ratio: Double, t0: Double, t1: Double, nx: Double, ny: Double, nz: Double) {
        val s0 = t0 % (2 * PI)
        val sw = sweep(s0, t1 % (2 * PI))
        // Eje menor = (N × M)·razón.
        val vx = (ny * mz - nz * my) * ratio; val vy = (nz * mx - nx * mz) * ratio
        val r = hypot(mx, my).coerceAtLeast(1e-12)
        // Con el eje mayor como radio el error de la cuerda queda acotado; múltiplo de 4 para pasar por los extremos de los ejes.
        val k = (segments(r, sw) + 3) / 4 * 4
        tmp.clear()
        for (i in 0..k) {
            val t = s0 + sw * i / k
            tmp.add(cx + cos(t) * mx + sin(t) * vx); tmp.add(cy + cos(t) * my + sin(t) * vy)
        }
    }

    /**
     * Una curva SPLINE a [tmp]: por sus nudos si los trae bien; si no, por los puntos de ajuste [fit]; si no, por los de control
     * [ctl]. [w]: los pesos (o nulo). Cerrada: termina en el primer punto.
     */
    fun spline(deg: Int, knots: DArr, ctl: DArr, w: DArr?, fit: DArr, closed: Boolean) {
        val nc = ctl.n / 2
        tmp.clear()
        // Un grado absurdo va por los puntos de control: el cálculo crece con el cuadrado del grado (auditoría 2026-12-13).
        if (deg in 1..MAX_DEGREE && nc >= deg + 1 && knots.n == nc + deg + 1) {
            if (!nurbs(deg, knots, ctl, if (w != null && w.n == nc) w else null)) { tmp.clear(); for (i in 0 until ctl.n) tmp.add(ctl.a[i]) }
        } else if (fit.n >= 4) for (i in 0 until fit.n) tmp.add(fit.a[i])
        else for (i in 0 until ctl.n) tmp.add(ctl.a[i])
        if (closed && tmp.n >= 4 && (tmp.a[0] != tmp.a[tmp.n - 2] || tmp.a[1] != tmp.a[tmp.n - 1])) { tmp.add(tmp.a[0]); tmp.add(tmp.a[1]) }
    }

    /** La curva NURBS por el algoritmo de De Boor: 16 puntos por tramo de nudos (a lo sumo 4.000). */
    private fun nurbs(p: Int, u: DArr, c: DArr, w: DArr?): Boolean {
        val nc = c.n / 2
        val lo = u.a[p]; val hi = u.a[nc]
        if (!(hi > lo)) return false
        val spans = (p until nc).count { u.a[it + 1] > u.a[it] }
        val per = (4000 / spans.coerceAtLeast(1)).coerceIn(2, 16)
        val dx = DoubleArray(p + 1); val dy = DoubleArray(p + 1); val dw = DoubleArray(p + 1)
        for (k in p until nc) {
            if (u.a[k + 1] <= u.a[k]) continue
            val first = tmp.n == 0
            for (s in (if (first) 0 else 1)..per) {
                val t = u.a[k] + (u.a[k + 1] - u.a[k]) * s / per
                for (j in 0..p) {
                    val ci = j + k - p
                    val wi = w?.a?.get(ci) ?: 1.0
                    dx[j] = c.a[2 * ci] * wi; dy[j] = c.a[2 * ci + 1] * wi; dw[j] = wi
                }
                for (r in 1..p) for (j in p downTo r) {
                    val den = u.a[j + 1 + k - r] - u.a[j + k - p]
                    val al = if (den == 0.0) 0.0 else (t - u.a[j + k - p]) / den
                    dx[j] = (1 - al) * dx[j - 1] + al * dx[j]; dy[j] = (1 - al) * dy[j - 1] + al * dy[j]; dw[j] = (1 - al) * dw[j - 1] + al * dw[j]
                }
                if (dw[p] == 0.0) return false
                tmp.add(dx[p] / dw[p]); tmp.add(dy[p] / dw[p])
            }
        }
        return tmp.n >= 4
    }

    /** Un texto en [bag], con su punto y su giro pasados por [o]. */
    fun text(bag: Bag, o: Xf, x: Double, y: Double, h: Double, rot: Double, s: String, ha: Int, va: Int, lay: Int, col: Int) {
        if (!blockRoom(bag, 1)) return
        if (o.identity) { bag.texts += RawText(fin(x), fin(y), fin(h), fin(rot), s, lay, col, ha, va); return }
        val r = Math.toRadians(rot)
        val dx = o.x(cos(r), sin(r)) - o.e; val dy = o.y(cos(r), sin(r)) - o.f
        bag.texts += RawText(fin(o.x(x, y)), fin(o.y(x, y)), fin(h), Math.toDegrees(atan2(dy, dx)), s, lay, col, ha, va)
    }

    /** Primer punto de un borde: si es el mismo con que terminó el anterior, no se repite. */
    fun edgePt(x: Double, y: Double) {
        if (tmp.n >= 2 && tmp.a[tmp.n - 2] == x && tmp.a[tmp.n - 1] == y) return
        tmp.add(x); tmp.add(y)
    }

    fun arcInto(cx: Double, cy: Double, r: Double, a0: Double, sweep: Double) {
        val m = segments(r, abs(sweep))
        for (q in 0..m) { val a = a0 + sweep * q / m; val px = cx + r * cos(a); val py = cy + r * sin(a); if (q == 0) edgePt(px, py) else { tmp.add(px); tmp.add(py) } }
    }

    // ---------- desarmar y guardar ----------
    fun setLimit(msg: String) { if (limitMsg == null) limitMsg = msg; full = true; hitNow = true }

    /** Dibuja lo de [scratch] (una entidad del espacio modelo) y lo vacía. */
    fun flush() {
        if (scratch.isEmpty) return
        hitNow = false
        expand(scratch, Xf.ID, -1, BYLAYER, 0)
        if (hitNow) leftOut++
        scratch.clear()
    }

    private fun resolve(c: Int, lay: Int, parent: Int) = when (c) {
        BYLAYER -> layers[lay].rgb
        BYBLOCK -> if (parent >= 0) parent else layers[lay].rgb
        else -> c
    }

    private fun expand(bag: Bag, xf: Xf, pLayer: Int, pColor: Int, depth: Int) {
        if (full) return
        if (!step()) return
        // Polilíneas.
        for (i in 0 until bag.layer.n) {
            val s = bag.start.a[i]; val e = bag.start.a[i + 1]
            if (out.layer.n + out.play.n + texts.size + 1 > lim.maxEntities) { setLimit("El plano tiene más de ${fmt(lim.maxEntities)} entidades: se muestran las primeras."); return }
            if (out.xy.n / 2 + (e - s) > lim.maxVertices) { setLimit("El plano tiene más de ${fmt(lim.maxVertices)} vértices: se muestra la primera parte."); return }
            val lay = if (bag.layer.a[i] == 0 && pLayer >= 0) pLayer else bag.layer.a[i]
            val col = resolve(bag.color.a[i], lay, pColor)
            for (k in s until e) {
                val x = bag.xy.a[2 * k]; val y = bag.xy.a[2 * k + 1]
                out.xy.add(xf.x(x, y)); out.xy.add(xf.y(x, y))
            }
            out.start.add(out.xy.n / 2); out.layer.add(lay); out.color.add(col)
            layers[lay].count++
        }
        // Puntos.
        for (i in 0 until bag.play.n) {
            if (out.layer.n + out.play.n + texts.size + 1 > lim.maxEntities) { setLimit("El plano tiene más de ${fmt(lim.maxEntities)} entidades: se muestran las primeras."); return }
            val lay = if (bag.play.a[i] == 0 && pLayer >= 0) pLayer else bag.play.a[i]
            val x = bag.pxy.a[2 * i]; val y = bag.pxy.a[2 * i + 1]
            out.point(xf.x(x, y), xf.y(x, y), lay, resolve(bag.pcol.a[i], lay, pColor))
            layers[lay].count++
        }
        // Textos.
        for (t in bag.texts) {
            if (texts.size + 1 > lim.maxTexts) { setLimit("El plano tiene más de ${fmt(lim.maxTexts)} textos: se muestran los primeros."); return }
            if (out.layer.n + out.play.n + texts.size + 1 > lim.maxEntities) { setLimit("El plano tiene más de ${fmt(lim.maxEntities)} entidades: se muestran las primeras."); return }
            val lay = if (t.layer == 0 && pLayer >= 0) pLayer else t.layer
            val r = Math.toRadians(t.rot)
            val dx = xf.a * cos(r) + xf.b * sin(r); val dy = xf.c * cos(r) + xf.d * sin(r)
            val px = -xf.a * sin(r) + xf.b * cos(r); val py = -xf.c * sin(r) + xf.d * cos(r)
            texts += DxfText(xf.x(t.x, t.y), xf.y(t.x, t.y), t.h * hypot(px, py), if (xf.identity) t.rot else Math.toDegrees(atan2(dy, dx)), t.s, lay,
                resolve(t.color, lay, pColor), t.ha, t.va)
            layers[lay].count++
        }
        // Bloques insertados.
        for (ins in bag.inserts) {
            // Cada inserción cuenta, también la de un bloque que falta (miles de esas no dibujan nada, pero se recorren).
            if (!step()) return
            val def = blocks[ins.name.uppercase()]
            if (def == null) { noteMissing(blockNames, blockMore, ins.name, ins.name); missing("Falta el bloque «${ins.name.take(80)}»: no viene en el archivo."); continue }
            if (def.xref) { noteMissing(xrefNames, xrefMore, ins.name, def.path.ifBlank { ins.name }); missing("El plano usa la referencia externa «${ins.name.take(80)}», que no viene dentro del archivo: unirla en el PC (comando UNIR/BIND o eTransmit)."); continue }
            if (depth + 1 > lim.maxDepth) { warnings += "Hay bloques anidados más de ${lim.maxDepth} niveles: lo más profundo se dejó por fuera."; continue }
            val lay = if (ins.layer == 0 && pLayer >= 0) pLayer else ins.layer
            val col = resolve(ins.color, lay, pColor)
            val base = Xf.move(-def.bx, -def.by)
            val sc = Xf.scale(ins.sx, ins.sy)
            for (r in 0 until ins.rows) for (c in 0 until ins.cols) {
                val cell = xf.after(ins.xf).after(Xf.move(c * ins.colSp, r * ins.rowSp)).after(sc).after(base)
                expand(def.bag, cell, lay, col, depth + 1)
                if (full) return
            }
        }
    }

    /**
     * Un paso del desarme de bloques. Bloques que se insertan muchas veces dentro de otros (o arreglos enormes) sin dibujar casi
     * nada también tienen tope; y «Cancelar» se mira aquí también (un archivo chico puede tener arreglos enormes). Falso: tope.
     */
    fun step(): Boolean {
        if (++work > lim.maxEntities.toLong() * 20 + 10_000) { setLimit("Los bloques del plano se repiten demasiadas veces: se dejó por fuera una parte."); return false }
        if ((work and 1023L) == 0L && cancelled()) throw CancellationException("Lectura cancelada")
        return true
    }

    fun fmt(v: Int) = String.format(java.util.Locale.US, "%,d", v).replace(',', '.')

    /**
     * Aviso de un bloque o una referencia externa que falta: los primeros [MAX_MISSING] con su nombre y los demás contados. Un DXF
     * sin los bloques de sus 200.000 cotas daba 200.000 avisos que congelaban la ventana (auditoría 2026-12-14, hallazgo 16).
     */
    private fun missing(msg: String) {
        if (msg in warnings) return
        if (missingShown < MAX_MISSING) { warnings += msg; missingShown++ } else missingMore++
    }
    /** [shown]: lo que se le muestra al usuario (de una referencia externa, su archivo si el DXF lo dice). */
    private fun noteMissing(into: MutableMap<String, String>, more: MutableSet<String>, name: String, shown: String) {
        val k = name.take(80).uppercase()
        if (k in into) return
        if (into.size < MAX_MISSING) into[k] = shown.take(80) else if (more.size < 10_000) more += k
    }
    private var missingShown = 0
    private var missingMore = 0L

    /** El dibujo final. */
    fun build(version: String, charset: String, insUnits: Int, extMin: P?, extMax: P?, truncated: Boolean, geo: DxfGeo?): DxfDrawing {
        if (missingMore > 0) warnings += "Y faltan otros $missingMore bloques o referencias externas (no se nombran todos)."
        if (damaged > 0) warnings += "Se saltaron $damaged partes dañadas del archivo."
        val ls = layers.map { DxfLayer(it.name, it.rgb, it.off, it.frozen).also { d -> d.count = it.count } }
        val lines = Polys(out.xy.a, out.start.a, out.layer.a, out.color.a, out.layer.n)
        val pts = Pts(out.pxy.a, out.play.a, out.pcol.a, out.play.n)
        val info = DxfInfo(version, charset, insUnits, extMin, extMax, counts, skipped, paper, damaged, leftOut, limitMsg, truncated, warnings.toList(),
            xrefs = xrefNames.values.toList(), missingBlocks = blockNames.values.toList(), missingMore = blockMore.size,
            xrefsMore = xrefMore.size, readMs = (System.nanoTime() - t0) / 1_000_000)
        return DxfDrawing(ls, lines, pts, texts, info, geo, if (lim.blocks) fileBlocks() else emptyList())
    }

    /** Los bloques con nombre, cada uno desarmado y con su punto base en (0, 0) (0.19.0). A lo sumo [MAX_FILE_BLOCKS]. */
    private fun fileBlocks(): List<FileBlock> {
        val out = ArrayList<FileBlock>()
        for (def in blocks.values.sortedBy { it.name.lowercase() }) {
            if (out.size >= MAX_FILE_BLOCKS) break
            if (def.xref || def.name.isBlank() || def.name.startsWith("*")) continue
            val lines = ArrayList<DoubleArray>(); val tx = ArrayList<DxfText>()
            // Tope de vértices y de inserciones recorridas (bloques vacíos repetidos miles de veces también cuentan).
            flat(def.bag, Xf.move(-def.bx, -def.by), 0, lines, tx, intArrayOf(MAX_FILE_BLOCK_VERTICES, 200_000))
            if (lines.isNotEmpty() || tx.isNotEmpty()) out += FileBlock(def.name, lines, tx)
        }
        return out
    }

    private fun flat(bag: Bag, xf: Xf, depth: Int, lines: MutableList<DoubleArray>, tx: MutableList<DxfText>, budget: IntArray) {
        for (i in 0 until bag.layer.n) {
            val s = bag.start.a[i]; val e = bag.start.a[i + 1]
            if (budget[0] < e - s) return
            budget[0] -= e - s
            val q = DoubleArray(2 * (e - s))
            for (k in s until e) { val x = bag.xy.a[2 * k]; val y = bag.xy.a[2 * k + 1]; q[2 * (k - s)] = xf.x(x, y); q[2 * (k - s) + 1] = xf.y(x, y) }
            lines += q
        }
        for (t in bag.texts) {
            if (tx.size >= 2000) break
            val r = Math.toRadians(t.rot)
            val dx = xf.a * cos(r) + xf.b * sin(r); val dy = xf.c * cos(r) + xf.d * sin(r)
            val px = -xf.a * sin(r) + xf.b * cos(r); val py = -xf.c * sin(r) + xf.d * cos(r)
            tx += DxfText(xf.x(t.x, t.y), xf.y(t.x, t.y), t.h * hypot(px, py), if (xf.identity) t.rot else Math.toDegrees(atan2(dy, dx)), t.s, 0, 0, t.ha, t.va)
        }
        for (ins in bag.inserts) {
            val def = blocks[ins.name.uppercase()] ?: continue
            if (def.xref || depth + 1 > lim.maxDepth) continue
            val base = Xf.move(-def.bx, -def.by)
            val sc = Xf.scale(ins.sx, ins.sy)
            for (r in 0 until minOf(ins.rows, 100)) for (c in 0 until minOf(ins.cols, 100)) {
                if (budget[0] <= 0 || --budget[1] <= 0) return
                flat(def.bag, xf.after(ins.xf).after(Xf.move(c * ins.colSp, r * ins.rowSp)).after(sc).after(base), depth + 1, lines, tx, budget)
            }
        }
    }

    companion object {
        /** Grado máximo de una curva SPLINE que se calcula (AutoCAD no pasa de 11). */
        const val MAX_DEGREE = 25
        /** Bloques que faltan que se nombran en los avisos; los demás se cuentan. */
        const val MAX_MISSING = 20
        /** Bloques del archivo que se ofrecen para la biblioteca, y vértices de cada uno (0.19.0). */
        const val MAX_FILE_BLOCKS = 500
        const val MAX_FILE_BLOCK_VERTICES = 60_000
    }
}
