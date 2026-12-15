package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.dxfin.Bad
import co.buildlog.app.sketch.dxfin.Bag
import co.buildlog.app.sketch.dxfin.BlockDef
import co.buildlog.app.sketch.dxfin.BYBLOCK
import co.buildlog.app.sketch.dxfin.BYLAYER
import co.buildlog.app.sketch.dxfin.Aci
import co.buildlog.app.sketch.dxfin.DArr
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.IArr
import co.buildlog.app.sketch.dxfin.PlanBuilder
import co.buildlog.app.sketch.dxfin.RawInsert
import co.buildlog.app.sketch.dxfin.RawText
import co.buildlog.app.sketch.dxfin.TextCodes
import co.buildlog.app.sketch.dxfin.Xf
import java.io.InputStream
import java.nio.channels.FileChannel
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.atan2

/**
 * Lector de planos DWG (R13 a 2018, menos 2007-2009), versión básica: entrega lo mismo que el lector de DXF ([DxfDrawing]: el
 * espacio modelo desarmado en polilíneas, puntos y textos), con las mismas entidades. Pasado a Kotlin de
 * un lector propio anterior, hecho con la especificación pública del formato. Todavía no lee: las unidades ($INSUNITS; se
 * toman como metros), la ubicación GEODATA, las líneas múltiples (MLINE) ni los objetos de Civil 3D.
 */
object DwgReader {
    const val V2007 = "Es un DWG de AutoCAD 2007-2009, una versión que la app todavía no lee. En el PC ábrelo y guárdalo como DWG 2010, " +
        "2013 o 2018 (o como DXF) y compártelo otra vez."
    const val OLD = "Es un DWG de una versión muy vieja (anterior a AutoCAD R13) que la app no lee. En el PC ábrelo y guárdalo como DWG 2018 " +
        "o como DXF y compártelo otra vez."

    /** Los primeros bytes son de un DWG («AC1015»…). */
    fun isDwg(head: ByteArray, n: Int = head.size): Boolean {
        if (minOf(n, head.size) < 6) return false
        if (head[0] != 'A'.code.toByte() || head[1] != 'C'.code.toByte()) return false
        return (2 until 6).all { head[it] in '0'.code.toByte()..'9'.code.toByte() }
    }

    /** Nulo si la app lee esta versión de DWG; si no, lo que se le dice al usuario. */
    fun check(head: ByteArray, n: Int = head.size): String? {
        val v = Ver.of(String(head, 0, minOf(6, n, head.size), Charsets.ISO_8859_1))
        return when (v) {
            null -> OLD
            Ver.R2007 -> V2007
            else -> null
        }
    }

    /**
     * Lee el DWG de [input] (no lo cierra). [channel]: el mismo archivo en el disco, si lo es (así no se carga entero: se leen solo
     * sus páginas). [progress] y [cancelled] como en el lector de DXF: [progress] recibe «bytes» (la parte hecha por el tamaño del
     * archivo).
     */
    fun read(input: InputStream, channel: FileChannel? = null, limits: DxfLimits = DxfLimits(), progress: ((Long) -> Unit)? = null,
             cancelled: () -> Boolean = { false }): DxfDrawing {
        // Por el disco solo si el canal es de veras el archivo desde su comienzo (un descriptor con desplazamiento, o una tubería, no).
        val disk = channel?.let { ch -> runCatching { ChannelSrc(ch).takeIf { it.size > 0 && isDwg(it.read(0, 6), 6) } }.getOrNull() }
        val src = disk ?: ArraySrc(readAll(input, minOf(limits.maxBytes, Runtime.getRuntime().maxMemory() / 4)))
        if (src.size > limits.maxBytes) throw tooBig(limits.maxBytes)
        val head = src.read(0, 6)
        check(head, head.size)?.let { throw DxfError(it) }
        progress?.invoke(src.size / 20)
        if (cancelled()) throw CancellationException("Lectura cancelada")
        val sec = DwgFile.sections(src, maxSection(limits), limits.spill, cancelled)
        progress?.invoke(src.size / 10)
        return DwgParser(sec, src.size, limits, progress, cancelled).run()
    }

    /**
     * Tope de la sección de objetos ya descomprimida: el doble del tope de archivo y no más de la mitad de la memoria que Android le
     * da a la app (lo demás es para lo que se dibuja): así un plano enorme se rechaza con un aviso en vez de agotar la memoria.
     */
    fun maxSection(limits: DxfLimits) = minOf(limits.maxBytes * 2, Runtime.getRuntime().maxMemory() / (if (limits.spill != null) 8 else 2))

    private fun readAll(input: InputStream, max: Long): ByteArray {
        var b = ByteArray(1 shl 20)
        var n = 0
        while (true) {
            if (n == b.size) {
                if (n.toLong() >= max) { if (input.read() < 0) break; throw tooBig(max) }
                b = b.copyOf(minOf(max, n.toLong() * 2).toInt())
            }
            val r = input.read(b, n, b.size - n)
            if (r < 0) break
            n += r
        }
        return if (n == b.size) b else b.copyOf(n)
    }

    private fun tooBig(max: Long) = DxfError("El plano pasa de ${max / (1024 * 1024)} MB: es muy grande para el teléfono. En el PC guarda solo la " +
        "parte que necesitas (comando BLOQUEDISC/WBLOCK o «Guardar como» con lo seleccionado).")
}

/** Arreglo de Long que crece. */
internal class LArr(cap: Int = 256) {
    var a = LongArray(cap); var n = 0
    fun add(v: Long) { if (n == a.size) a = a.copyOf(n + (n shr 1) + 16); a[n++] = v }
    /** Posición de [v] (el arreglo va ordenado), o negativo. */
    fun search(v: Long) = java.util.Arrays.binarySearch(a, 0, n, v)
    /** La primera posición con un valor mayor o igual a [v]. */
    fun lower(v: Long): Int { var lo = 0; var hi = n; while (lo < hi) { val m = (lo + hi) ushr 1; if (a[m] < v) lo = m + 1 else hi = m }; return lo }
}

private class Cls(val dxf: String, val entity: Boolean)

private class DwgParser(sec: DwgSections, val fileLen: Long, lim: DxfLimits, val progress: ((Long) -> Unit)?, cancelled: () -> Boolean) :
    PlanBuilder(lim, cancelled) {
    private val ver = sec.ver
    private val buf = sec.objects
    private val classes = classes(sec)
    private val offs = objectMap(sec.handles)
    private val types = IntArray(offs.n)

    // ---------- el objeto abierto ----------
    private val r = Bits(buf)
    private val sr = Bits(buf)
    private val hr = Bits(buf)
    private var hasS = false
    private var handle = 0L
    private var type = 0
    private var dataStart = 0L
    private var hstart = 0L
    private var hend = 0L

    // Encabezado de la entidad.
    private var entmode = 0
    private var reactors = 0L
    private var xdicMissing = false
    private var byLayerLt = false
    private var noLinks = false
    private var color = BYLAYER
    private var colorBook = false
    private var ltFlags = 0
    private var psFlags = 0
    private var matFlags = 0
    private var vs = 0
    private var invisible = false

    // Sus referencias.
    private var hb = LongArray(64)
    private var hn = 0
    private var owner = 0L
    private var layerH = 0L
    private var restAt = 0

    // ---------- tablas e hijos ----------
    private val layerByHandle = HashMap<Long, Int>()
    private val blockByHandle = HashMap<Long, BlockDef>()
    private val paperBlocks = HashSet<Long>()
    private var modelH = -1L
    /** Vértices (VERTEX_2D y 3D): número, dueño, dónde está y tipo; en el orden del mapa (por número). */
    // Solo el número del objeto en el mapa (de ahí salen dónde está y su tipo): con millones de vértices son 4 bytes menos por cada
    // uno, y los dos índices tienen tope (auditoría 2026-12-14, hallazgo 14).
    private val vH = LArr(); private val vO = LArr(); private val vI = IArr()
    /** Atributos (ATTRIB) visibles: número, dueño y el texto ya en el mundo. */
    private val aH = LArr(); private val aO = LArr(); private val aText = ArrayList<RawText>()
    private val model = IArr()
    private val used = HashSet<Long>()
    private val xs = DArr(); private val bs = DArr()
    private val p3 = DoubleArray(3); private val n3 = DoubleArray(3)

    fun run(): DxfDrawing {
        if (offs.n == 0) throw DxfError("El DWG está dañado: el mapa de objetos está vacío.")
        val n = offs.n
        // 1. Tipos de todos los objetos; capas y bloques.
        for (i in 0 until n) {
            tick(i, n, 0.10, 0.30)
            types[i] = 0
            guard {
                open(offs.a[i])
                val c = code(type)
                if (c == LAYER) layerObj() else if (c == BLOCK_HEADER) blockObj()
                types[i] = c
            }
        }
        damaged = 0
        // 2. Vértices y atributos (son hijos de su polilínea o de su bloque insertado).
        for (i in 0 until n) {
            val c = types[i]
            if (c != VERTEX_2D && c != VERTEX_3D && c != ATTRIB) continue
            tick(i, n, 0.30, 0.40)
            guard {
                open(offs.a[i]); entHead(); entHandles()
                if (entmode == 0) {
                    if (c == ATTRIB) attrib()
                    else if (vH.n < lim.maxVertices) { vH.add(handle); vO.add(owner); vI.add(i) }
                    else warnings += "El plano tiene más de ${lim.maxVertices} vértices de polilíneas viejas: las más largas salen incompletas."
                }
            }
        }
        // 3. Los bloques que usa el espacio modelo (también dentro de otros bloques): los demás no se leen.
        val uses = HashMap<Long, HashSet<Long>>()
        for (i in 0 until n) {
            val c = types[i]
            if (c != INSERT && c != MINSERT && c != TABLE && c !in DIM_FIRST..DIM_LAST) continue
            tick(i, n, 0.40, 0.50)
            guard {
                open(offs.a[i]); entHead(); entHandles()
                val from = ownerKey()
                val to = refBlockHandle()
                if (from != null && to != null) uses.getOrPut(from) { HashSet() } += to
            }
        }
        val todo = ArrayDeque<Long>().apply { add(MODEL) }
        while (todo.isNotEmpty()) for (b in uses[todo.removeFirst()] ?: emptySet()) if (used.add(b)) todo.add(b)
        // 4. Lo de esos bloques; lo del espacio modelo se anota para el final (necesita los bloques completos).
        for (i in 0 until n) {
            val c = types[i]
            if (!isEntity(c)) continue
            tick(i, n, 0.50, 0.70)
            if (!handled(c)) { if (!quiet(c)) skip(name(c)); continue }
            guard {
                open(offs.a[i]); entHead(); entHandles()
                when (val k = ownerKey()) {
                    null -> if (entmode == 1) paper++
                    MODEL -> model.add(i)
                    in used -> if (!invisible) blockByHandle[k]?.let { entity(c, it.bag) }
                }
            }
        }
        // 5. El espacio modelo, entidad por entidad, con los bloques desarmados.
        for (k in 0 until model.n) {
            tick(k, model.n, 0.70, 1.0)
            if (full) { leftOut++; continue }
            val i = model.a[k]
            val c = types[i]
            guard {
                open(offs.a[i]); entHead(); entHandles()
                counts[name(c)] = (counts[name(c)] ?: 0) + 1
                if (!invisible) entity(c, scratch)
            }
            flush()
        }
        return build(ver.magic, if (ver >= Ver.R2007) "UTF-16" else "windows-1252", 0, null, null, false, null)
    }

    /** Lee un objeto: si sus datos no cuadran se cuenta como dañado y se sigue con el siguiente. */
    private inline fun guard(body: () -> Unit) {
        try { body() }
        catch (e: CancellationException) { throw e }
        catch (e: DwgBad) { damaged++ } catch (e: Bad) { damaged++ } catch (e: RuntimeException) { damaged++ }
    }

    /** De quién es la entidad abierta: [MODEL] (espacio modelo), el número de su bloque o nulo (presentaciones o ningún bloque). */
    private fun ownerKey(): Long? = when {
        entmode == 2 -> MODEL
        entmode == 1 -> null
        owner == modelH -> MODEL
        owner in paperBlocks -> null
        owner in blockByHandle -> owner
        else -> null
    }

    private fun tick(i: Int, n: Int, from: Double, to: Double) {
        if (i and 4095 != 0) return
        if (cancelled()) throw CancellationException("Lectura cancelada")
        progress?.invoke((fileLen * (from + (to - from) * i / n.coerceAtLeast(1))).toLong())
    }

    private fun skip(t: String) { skipped[t] = (skipped[t] ?: 0) + 1 }

    // ---------- abrir un objeto ----------
    private fun open(off: Int) {
        r.pos = off * 8L; r.end = buf.size * 8L
        val size = r.ms()
        val hs = if (ver >= Ver.R2010) r.umc() else 0L
        val start = r.pos
        val end = start + size * 8
        if (size == 0L || end > buf.size * 8L) throw DwgBad("tamaño del objeto")
        r.end = end
        dataStart = start; hend = end; hstart = 0; hasS = false
        type = if (ver >= Ver.R2010) r.ot() else r.bs()
        if (ver >= Ver.R2010) { if (hs > size * 8) throw DwgBad("referencias"); setBitsize(size * 8 - hs) }
        else if (ver >= Ver.R2000) setBitsize(r.rl())
        handle = r.h()
        // Datos extendidos (EED): se saltan.
        while (true) {
            val k = r.bs()
            if (k == 0) break
            r.h(); r.skipBytes(k.toLong())
        }
    }

    private fun setBitsize(bits: Long) { hstart = dataStart + bits; strings() }

    /** Desde la 2007 los textos van aparte, al final de los datos del objeto. */
    private fun strings() {
        if (ver < Ver.R2007 || hstart <= dataStart || hstart > buf.size * 8L) return
        var p = hstart - 1
        sr.pos = p; sr.end = hstart
        if (!sr.b()) return
        p -= 16
        if (p < dataStart) return
        sr.pos = p; sr.end = hstart
        var len = sr.rs().toLong()
        if (len and 0x8000L != 0L) {
            p -= 16
            if (p < dataStart) return
            sr.pos = p
            val hi = sr.rs().toLong()
            len = (len and 0x7FFF) or (hi shl 15)
        }
        p -= len
        if (p >= dataStart) { sr.pos = p; sr.end = p + len; hasS = true }
    }

    private fun t(): String {
        val s = if (ver >= Ver.R2007) (if (hasS) sr.tu() else "") else r.tv()
        return if (s.contains("\\U+") || s.contains("\\u+")) TextCodes.unicode(s) else s
    }

    private fun readHandles() {
        hn = 0
        if (hstart <= 0 || hstart >= hend) return
        hr.pos = hstart; hr.end = hend
        while (hr.remaining >= 8 && hn < MAX_HANDLES) {
            val v = try { hr.h() } catch (e: DwgBad) { break }
            if (hn == hb.size) hb = hb.copyOf(hn * 2)
            hb[hn++] = Bits.absolute(hr.lastCode, v, handle)
        }
    }

    // ---------- tablas ----------
    private fun objHead() {
        if (ver <= Ver.R14) setBitsize(r.rl())
        r.bl()
        if (ver >= Ver.R2004) r.b()
        if (ver >= Ver.R2013) r.b()
    }

    private fun tableHead(): String {
        val name = t()
        r.b()
        if (ver < Ver.R2007) r.bs()
        r.b()
        return name
    }

    private fun layerObj() {
        objHead()
        val name = tableHead().ifBlank { return }
        var off: Boolean
        val frozen: Boolean
        if (ver >= Ver.R2000) { val f = r.bs(); frozen = f and 1 != 0; off = f and 2 != 0 }
        else { frozen = r.b(); off = !r.b(); r.b(); r.b() }
        var idx = r.bs()
        var rgb = -1L
        if (ver >= Ver.R2004) { rgb = r.bl(); val fl = r.rc(); if (fl and 1 != 0) t(); if (fl and 2 != 0) t() }
        // Un índice negativo también es capa apagada.
        if (idx > 0x7FFF) { idx = 0x10000 - idx; off = true }
        val c = colorFrom(idx, rgb)
        val i = layer(name)
        layers[i].rgb = if (c >= 0) c else Aci.rgb(7)
        layers[i].off = off
        layers[i].frozen = frozen
        layerByHandle[handle] = i
    }

    private fun blockObj() {
        objHead()
        val name = tableHead()
        r.b(); r.b()
        val xref = r.b(); val overlaid = r.b()
        if (ver >= Ver.R2000) r.b()
        if (ver >= Ver.R2004 && !xref && !overlaid) r.bl()
        val (bx, by) = try { val x = r.bd(); val y = r.bd(); r.bd(); x to y } catch (e: DwgBad) { 0.0 to 0.0 }
        val u = name.uppercase()
        if (u == "*MODEL_SPACE") modelH = handle else if (u.startsWith("*PAPER_SPACE")) paperBlocks += handle
        // Los bloques anónimos (cotas, tablas, sombreados…) vienen todos como «*U», «*D» o «*T», sin número: se distinguen por el suyo.
        val key = if (name.startsWith("*")) name + "#" + java.lang.Long.toHexString(handle) else name
        val def = BlockDef(key, if (bx.isFinite()) bx else 0.0, if (by.isFinite()) by else 0.0, xref || overlaid)
        blockByHandle[handle] = def
        blocks[key.uppercase()] = def
    }

    // ---------- entidades ----------
    private fun entHead() {
        if (r.b()) r.skipBytes(if (ver >= Ver.R2010) r.bll() else r.rl()) // la vista previa
        if (ver <= Ver.R14) setBitsize(r.rl())
        entmode = r.bb()
        reactors = r.bl()
        xdicMissing = ver >= Ver.R2004 && r.b()
        if (ver >= Ver.R2013) r.b()
        byLayerLt = ver <= Ver.R14 && r.b()
        noLinks = ver <= Ver.R2000 && r.b()
        colorBook = false
        if (ver >= Ver.R2004) {
            val idx = r.bs()
            val flags = idx shr 8
            var rgb = -1L
            // Con 0x40 el color está en otro objeto (de un libro de colores): el RGB no viene aquí y se usa el índice.
            if (flags and 0x40 != 0) colorBook = true
            else if (flags and 0x80 != 0) rgb = r.bl()
            if (flags and 0x20 != 0) r.bl()
            color = colorFrom(idx and 0x1FF, rgb)
        } else color = colorFrom(r.bs(), -1)
        r.bd()
        if (ver >= Ver.R2000) { ltFlags = r.bb(); psFlags = r.bb() }
        if (ver >= Ver.R2007) { matFlags = r.bb(); r.rc() }
        vs = 0
        if (ver >= Ver.R2010) repeat(3) { if (r.b()) vs++ }
        invisible = r.bs() and 1 != 0
        if (ver >= Ver.R2000) r.rc()
    }

    private fun entHandles() {
        readHandles()
        var i = 0
        fun next(): Long = if (i < hn) hb[i++] else { i++; 0L }
        owner = if (entmode == 0) next() else 0L
        repeat(minOf(reactors, 1000L).toInt()) { next() }
        if (!xdicMissing) next()
        if (ver <= Ver.R14) { layerH = next(); if (!byLayerLt) next() }
        if (ver <= Ver.R2000 && !noLinks) { next(); next() }
        if (ver >= Ver.R2004 && colorBook) next()
        if (ver >= Ver.R2000) { layerH = next(); if (ltFlags == 3) next() }
        if (ver >= Ver.R2007 && matFlags == 3) next()
        if (ver >= Ver.R2000 && psFlags == 3) next()
        if (ver >= Ver.R2010) repeat(vs) { next() }
        restAt = minOf(i, hn)
    }

    /** Color: RGB, por capa ([BYLAYER]) o por bloque ([BYBLOCK]). */
    private fun colorFrom(index: Int, rgb: Long): Int {
        if (rgb >= 0) when ((rgb ushr 24).toInt() and 0xFF) {
            0xC2 -> return (rgb and 0xFFFFFF).toInt()
            0xC3 -> return aci((rgb and 0xFF).toInt())
            0xC0 -> return BYLAYER
            0xC1 -> return BYBLOCK
        }
        return aci(index)
    }

    private fun aci(i: Int) = when (i) { 0 -> BYBLOCK; in 1..255 -> Aci.rgb(i); else -> BYLAYER }

    private fun lay() = layerByHandle[layerH] ?: 0

    /** El primer bloque al que apunta la entidad (INSERT, cota, tabla). */
    private fun refBlockHandle(): Long? { for (k in restAt until hn) if (hb[k] in blockByHandle) return hb[k]; return null }
    private fun refBlock(): BlockDef? = refBlockHandle()?.let { blockByHandle[it] }

    private fun bd3(out: DoubleArray) = r.bd3(out)
    private fun rd2(out: DoubleArray) { out[0] = r.rd(); out[1] = r.rd() }

    /** Dibuja en [bag] la entidad abierta (de código [c]). */
    private fun entity(c: Int, bag: Bag) {
        val r2000 = ver >= Ver.R2000
        val lay = lay(); val col = color
        when (c) {
            LINE -> {
                tmp.clear()
                if (r2000) {
                    val zz = r.b()
                    val ax = r.rd(); val bx = r.dd(ax); val ay = r.rd(); val by = r.dd(ay)
                    if (!zz) { val az = r.rd(); r.dd(az) }
                    tmp.add(ax); tmp.add(ay); tmp.add(bx); tmp.add(by)
                } else { bd3(p3); tmp.add(p3[0]); tmp.add(p3[1]); bd3(p3); tmp.add(p3[0]); tmp.add(p3[1]) }
                addPoly(bag, Xf.ID, lay, col)
            }
            POINT -> { bd3(p3); if (blockRoom(bag, 1)) bag.point(fin(p3[0]), fin(p3[1]), lay, col) }
            CIRCLE, ARC -> {
                bd3(p3); val rad = r.bd(); r.bt(r2000); r.be(r2000, n3)
                tmp.clear()
                if (c == CIRCLE) arc(p3[0], p3[1], rad, 0.0, 2 * PI)
                else { val a0 = fin(r.bd()) % (2 * PI); val a1 = fin(r.bd()) % (2 * PI); arc(p3[0], p3[1], rad, a0, sweep(a0, a1)) }
                addPoly(bag, Xf.ocs(n3[0], n3[1], n3[2], p3[2]), lay, col)
            }
            ELLIPSE -> {
                bd3(p3); val m = DoubleArray(3); bd3(m); bd3(n3)
                val ratio = r.bd(); val t0 = fin(r.bd()); val t1 = fin(r.bd())
                ellipse(fin(p3[0]), fin(p3[1]), fin(m[0]), fin(m[1]), fin(m[2]), fin(ratio), t0, t1, n3[0], n3[1], n3[2])
                addPoly(bag, Xf.ID, lay, col)
            }
            TEXT -> textEnt(bag, lay, col)
            MTEXT -> mtext(bag, lay, col)
            INSERT, MINSERT, TABLE -> insert(c, bag, lay, col)
            in DIM_FIRST..DIM_LAST -> refBlock()?.let { if (blockRoom(bag, 1)) bag.inserts += RawInsert(it.name, Xf.ID, 1, 1, 0.0, 0.0, 1.0, 1.0, lay, col) }
            POLYLINE_2D -> {
                val flags = r.bs(); r.bs(); r.bd(); r.bd(); r.bt(r2000)
                val elev = r.bd(); r.be(r2000, n3)
                vertices(true)
                polyFrom(bag, xs, bs, flags and 1 != 0, Xf.ocs(n3[0], n3[1], n3[2], elev), lay, col)
            }
            POLYLINE_3D -> {
                r.rc(); val flags = r.rc()
                vertices(false)
                polyFrom(bag, xs, bs, flags and 1 != 0, Xf.ID, lay, col)
            }
            SOLID, TRACE -> {
                r.bt(r2000); val z = r.bd()
                val q = DoubleArray(8)
                for (k in 0 until 4) { q[2 * k] = r.rd(); q[2 * k + 1] = r.rd() }
                r.be(r2000, n3)
                tmp.clear()
                for (k in intArrayOf(0, 1, 3, 2, 0)) { tmp.add(fin(q[2 * k])); tmp.add(fin(q[2 * k + 1])) }
                addPoly(bag, Xf.ocs(n3[0], n3[1], n3[2], z), lay, col)
            }
            FACE3D -> {
                val q = DoubleArray(12)
                if (r2000) {
                    val noFlags = r.b(); val zz = r.b()
                    q[0] = r.rd(); q[1] = r.rd(); q[2] = if (zz) 0.0 else r.rd()
                    for (k in 1 until 4) for (j in 0 until 3) q[3 * k + j] = r.dd(q[3 * (k - 1) + j])
                    if (!noFlags) r.bs()
                } else for (k in 0 until 4) { bd3(p3); q[3 * k] = p3[0]; q[3 * k + 1] = p3[1] }
                tmp.clear()
                for (k in intArrayOf(0, 1, 2, 3, 0)) { tmp.add(fin(q[3 * k])); tmp.add(fin(q[3 * k + 1])) }
                addPoly(bag, Xf.ID, lay, col)
            }
            LWPOLYLINE -> lwpolyline(bag, lay, col)
            SPLINE -> spline(bag, lay, col)
            LEADER -> {
                r.b(); r.bs(); r.bs()
                val k = r.bl()
                if (k > 100_000) throw DwgBad("puntos")
                tmp.clear()
                repeat(k.toInt()) { bd3(p3); tmp.add(fin(p3[0])); tmp.add(fin(p3[1])) }
                addPoly(bag, Xf.ID, lay, col)
            }
            HATCH -> hatch(bag, lay, col)
        }
    }

    private fun lwpolyline(bag: Bag, lay: Int, col: Int) {
        val flag = r.bs()
        if (flag and 4 != 0) r.bd()
        val elev = if (flag and 8 != 0) r.bd() else 0.0
        if (flag and 2 != 0) r.bd()
        if (flag and 1 != 0) bd3(n3) else { n3[0] = 0.0; n3[1] = 0.0; n3[2] = 1.0 }
        val np = r.bl()
        val nb = if (flag and 16 != 0) r.bl() else 0L
        if (ver >= Ver.R2010 && flag and 1024 != 0) r.bl()
        if (flag and 32 != 0) r.bl()
        if (np > 1_000_000 || nb > 1_000_000) throw DwgBad("puntos")
        xs.clear(); bs.clear()
        var px = 0.0; var py = 0.0
        for (i in 0 until np.toInt()) {
            if (ver < Ver.R2000 || i == 0) { px = r.rd(); py = r.rd() } else { px = r.dd(px); py = r.dd(py) }
            xs.add(fin(px)); xs.add(fin(py)); bs.add(0.0)
        }
        for (i in 0 until nb.toInt()) { val b = r.bd(); if (i < bs.n) bs.a[i] = if (b.isFinite()) b else 0.0 }
        polyFrom(bag, xs, bs, flag and 512 != 0, Xf.ocs(n3[0], n3[1], n3[2], elev), lay, col)
    }

    private fun spline(bag: Bag, lay: Int, col: Int) {
        var scenario = r.bl()
        if (ver >= Ver.R2013) {
            val f1 = r.bl(); val kp = r.bl()
            if (f1 and 1L != 0L) scenario = 2
            if (kp == 15L) scenario = 1
        }
        val deg = r.bl()
        val knots = DArr(); val ctl = DArr(); val w = DArr(); val fit = DArr()
        var closed = false
        var weighted = false
        if (scenario and 1L != 0L) {
            r.b(); closed = r.b(); r.b(); r.bd(); r.bd()
            val nk = r.bl(); val nc = r.bl()
            weighted = r.b()
            if (nk > 1_000_000 || nc > 1_000_000) throw DwgBad("nudos")
            repeat(nk.toInt()) { knots.add(fin(r.bd())) }
            repeat(nc.toInt()) { bd3(p3); ctl.add(fin(p3[0])); ctl.add(fin(p3[1])); if (weighted) w.add(fin(r.bd())) }
        }
        if (scenario and 2L != 0L) {
            r.bd(); bd3(p3); bd3(p3)
            val nf = r.bl()
            if (nf > 1_000_000) throw DwgBad("puntos")
            repeat(nf.toInt()) { bd3(p3); fit.add(fin(p3[0])); fit.add(fin(p3[1])) }
        }
        spline(deg.coerceIn(0, 1000).toInt(), knots, ctl, if (weighted) w else null, fit, closed)
        addPoly(bag, Xf.ID, lay, col)
    }

    /** TEXT (y la parte de texto de ATTRIB): punto, alineación, giro (en radianes en el DWG), alto y texto. */
    private class Txt { var x = 0.0; var y = 0.0; var ax = 0.0; var ay = 0.0; var elev = 0.0; var rot = 0.0; var h = 1.0; var ha = 0; var va = 0; var s = "" }
    private val txt = Txt()
    private val tn = DoubleArray(3)

    private fun readText() {
        val o = txt
        if (ver >= Ver.R2000) {
            val df = r.rc()
            o.elev = if (df and 1 == 0) r.rd() else 0.0
            o.x = r.rd(); o.y = r.rd()
            if (df and 2 == 0) { o.ax = r.dd(o.x); o.ay = r.dd(o.y) } else { o.ax = o.x; o.ay = o.y }
            r.be(true, tn); r.bt(true)
            if (df and 4 == 0) r.rd()
            o.rot = if (df and 8 == 0) r.rd() else 0.0
            o.h = r.rd()
            if (df and 0x10 == 0) r.rd()
            o.s = t()
            if (df and 0x20 == 0) r.bs()
            o.ha = if (df and 0x40 == 0) r.bs() else 0
            o.va = if (df and 0x80 == 0) r.bs() else 0
        } else {
            o.elev = r.bd(); o.x = r.rd(); o.y = r.rd(); o.ax = r.rd(); o.ay = r.rd()
            r.bd3(tn); r.bd(); r.bd()
            o.rot = r.bd(); o.h = r.bd(); r.bd()
            o.s = t()
            r.bs(); o.ha = r.bs(); o.va = r.bs()
        }
    }

    /** El texto leído con [readText], como en el lector de DXF: el punto de alineación si no va a la izquierda en la línea base. */
    private fun textTo(bag: Bag, lay: Int, col: Int) {
        val o = txt
        val s = TextCodes.plain(o.s).take(2000)
        if (s.isBlank()) return
        val h72 = o.ha; val v = o.va
        val use11 = (h72 != 0 || v != 0) && h72 != 3 && h72 != 5
        val ha = when (h72) { 1, 4 -> 1; 2 -> 2; else -> 0 }
        val va = if (h72 == 4) 2 else v.coerceIn(0, 3)
        text(bag, Xf.ocs(tn[0], tn[1], tn[2], o.elev), if (use11) o.ax else o.x, if (use11) o.ay else o.y, o.h.takeIf { it > 0 } ?: 1.0,
            Math.toDegrees(fin(o.rot)), s, ha, va, lay, col)
    }

    private fun textEnt(bag: Bag, lay: Int, col: Int) { readText(); textTo(bag, lay, col) }

    /** Un ATTRIB visible, ya en el mundo, para el bloque insertado que es su dueño. */
    private fun attrib() {
        readText()
        val flags = try {
            if (ver >= Ver.R2010) r.rc()
            if (ver >= Ver.R2018 && r.rc() > 1) 0 else { t(); r.bs(); r.rc() }
        } catch (e: DwgBad) { 0 }
        if (flags and 1 != 0 || invisible) return
        // Se arma en [scratch] (que no cuenta contra el tope de los bloques) y se saca de ahí.
        textTo(scratch, lay(), color)
        val rt = scratch.texts.lastOrNull()
        scratch.clear()
        if (rt == null) return
        if (aText.size >= lim.maxTexts) { warnings += "El plano tiene más de ${lim.maxTexts} atributos de bloques: los demás no se muestran."; return }
        aH.add(handle); aO.add(owner); aText += rt
    }

    private fun mtext(bag: Bag, lay: Int, col: Int) {
        bd3(p3); r.bd3(n3)
        val xd = DoubleArray(3); bd3(xd)
        r.bd()
        if (ver >= Ver.R2007) r.bd()
        val h = r.bd()
        val a = r.bs().coerceIn(1, 9)
        r.bs(); r.bd(); r.bd()
        val s = TextCodes.mtext(t()).take(2000)
        if (s.isBlank()) return
        val rot = Math.toDegrees(atan2(fin(xd[1]), fin(xd[0])))
        text(bag, Xf.ID, p3[0], p3[1], h.takeIf { it > 0 } ?: 1.0, rot, s, (a - 1) % 3, 3 - (a - 1) / 3, lay, col)
    }

    private fun insert(c: Int, bag: Bag, lay: Int, col: Int) {
        bd3(p3)
        var sx: Double; var sy: Double
        if (ver >= Ver.R2000) when (r.bb()) {
            3 -> { sx = 1.0; sy = 1.0 }
            1 -> { sx = 1.0; sy = r.dd(1.0); r.dd(1.0) }
            2 -> { sx = r.rd(); sy = sx }
            else -> { sx = r.rd(); sy = r.dd(sx); r.dd(sx) }
        } else { val s = DoubleArray(3); bd3(s); sx = s[0]; sy = s[1] }
        val rot = r.bd()
        r.be(false, n3)
        val hasAttr = r.b()
        if (ver >= Ver.R2004 && hasAttr) r.bl()
        var cols = 1; var rows = 1; var colSp = 0.0; var rowSp = 0.0
        if (c == MINSERT) { cols = r.bs(); rows = r.bs(); colSp = r.bd(); rowSp = r.bd() }
        val def = refBlock() ?: throw DwgBad("bloque")
        if (!sx.isFinite() || sx == 0.0) sx = 1.0
        if (!sy.isFinite() || sy == 0.0) sy = 1.0
        val xf = Xf.ocs(n3[0], n3[1], n3[2]).after(Xf.move(fin(p3[0]), fin(p3[1]))).after(Xf.rot(Math.toDegrees(fin(rot))))
        if (blockRoom(bag, 1)) bag.inserts += RawInsert(def.name, xf, cols.coerceIn(1, 10_000), rows.coerceIn(1, 10_000), fin(colSp), fin(rowSp), sx, sy, lay, col)
        if (hasAttr) for (k in children(aH, aO)) if (blockRoom(bag, 1)) bag.texts += aText[k]
    }

    /** Los vértices de la polilínea abierta, a [xs] y [bs]. [two]: 2D (con «bulge»). Sin vértices de control si hay de ajuste. */
    private fun vertices(two: Boolean) {
        val own = handle
        val list = children(vH, vO)
        xs.clear(); bs.clear()
        val want = if (two) VERTEX_2D else VERTEX_3D
        // Leer cada vértice abre otro objeto: lo de la polilínea ya se leyó.
        val f = IArr(); val px = DArr(); val pb = DArr()
        for (k in list) {
            val i = vI.a[k]
            if (types[i] != want) continue
            open(offs.a[i])
            if (handle != vH.a[k]) continue
            entHead()
            val flags = r.rc()
            bd3(p3)
            var bulge = 0.0
            if (two) { val sw = r.bd(); if (sw >= 0) r.bd(); bulge = r.bd() }
            f.add(flags); px.add(fin(p3[0])); px.add(fin(p3[1])); pb.add(if (bulge.isFinite()) bulge else 0.0)
        }
        handle = own
        var fit = false
        for (k in 0 until f.n) if (f.a[k] and 8 != 0) fit = true
        for (k in 0 until f.n) {
            if (fit && f.a[k] and 16 != 0) continue
            xs.add(px.a[2 * k]); xs.add(px.a[2 * k + 1]); bs.add(pb.a[k])
        }
    }

    /**
     * Los hijos (vértices o atributos, en [hs] con sus dueños [os]) de la entidad abierta: los que nombran sus referencias; hasta
     * la 2000 solo nombran el primero y el último, y se toman todos los del medio. Si no nombra ninguno, los que siguen a la entidad.
     */
    private fun children(hs: LArr, os: LArr): IntArray {
        val own = handle
        val found = IArr()
        for (k in restAt until hn) { val j = hs.search(hb[k]); if (j >= 0 && os.a[j] == own) found.add(j) }
        val out = IArr()
        if (found.n >= 2 && ver < Ver.R2004) {
            var lo = found.a[0]; var hi = found.a[0]
            for (k in 0 until found.n) { lo = minOf(lo, found.a[k]); hi = maxOf(hi, found.a[k]) }
            for (j in lo..hi) if (os.a[j] == own) out.add(j)
        } else if (found.n > 0) for (k in 0 until found.n) out.add(found.a[k])
        else { var j = hs.lower(own + 1); while (j < hs.n && os.a[j] == own) out.add(j++) }
        return out.a.copyOf(out.n)
    }

    private fun cmc() {
        r.bs()
        if (ver >= Ver.R2004) { r.bl(); val fl = r.rc(); if (fl and 1 != 0) t(); if (fl and 2 != 0) t() }
    }

    private fun hatch(bag: Bag, lay: Int, col: Int) {
        if (ver >= Ver.R2004) {
            r.bl(); r.bl(); r.bd(); r.bd(); r.bl(); r.bd()
            val nc = r.bl()
            if (nc > 1000) throw DwgBad("degradado")
            repeat(nc.toInt()) { r.bd(); cmc() }
            t()
        }
        val elev = r.bd()
        bd3(n3)
        t(); r.b(); r.b()
        val np = r.bl()
        if (np > 100_000) throw DwgBad("contornos")
        val o = Xf.ocs(n3[0], n3[1], n3[2], elev)
        val q = DoubleArray(2); val m = DoubleArray(2)
        repeat(np.toInt()) {
            val flag = r.bl()
            if (flag and 2L == 0L) {
                val ns = r.bl()
                if (ns > 1_000_000) throw DwgBad("bordes")
                tmp.clear()
                repeat(ns.toInt()) {
                    when (r.rc()) {
                        1 -> { rd2(q); edgePt(fin(q[0]), fin(q[1])); rd2(q); tmp.add(fin(q[0])); tmp.add(fin(q[1])) }
                        2 -> {
                            rd2(q); val rad = r.bd(); val a0 = fin(r.bd()) % (2 * PI); val a1 = fin(r.bd()) % (2 * PI); val ccw = r.b()
                            val sw = sweep(a0, a1)
                            if (ccw) arcInto(fin(q[0]), fin(q[1]), fin(rad), a0, sw) else arcInto(fin(q[0]), fin(q[1]), fin(rad), -a0, -sw)
                        }
                        3 -> {
                            rd2(q); rd2(m); val ra = fin(r.bd()); val a0 = fin(r.bd()) % (2 * PI); val a1 = fin(r.bd()) % (2 * PI); val ccw = r.b()
                            val sw = sweep(a0, a1)
                            val t0 = if (ccw) a0 else -a0
                            val s = if (ccw) sw else -sw
                            val cx = fin(q[0]); val cy = fin(q[1]); val mx = fin(m[0]); val my = fin(m[1])
                            val k = segments(kotlin.math.hypot(mx, my), kotlin.math.abs(s))
                            for (j in 0..k) {
                                val tt = t0 + s * j / k
                                val px = cx + kotlin.math.cos(tt) * mx - kotlin.math.sin(tt) * my * ra
                                val py = cy + kotlin.math.cos(tt) * my + kotlin.math.sin(tt) * mx * ra
                                if (j == 0) edgePt(px, py) else { tmp.add(px); tmp.add(py) }
                            }
                        }
                        4 -> {
                            // Spline del borde: se usan sus puntos de control, como en el DXF.
                            r.bl(); val rational = r.b(); r.b()
                            val nk = r.bl(); val ncp = r.bl()
                            if (nk > 100_000 || ncp > 100_000) throw DwgBad("borde")
                            repeat(nk.toInt()) { r.bd() }
                            for (j in 0 until ncp.toInt()) { rd2(q); if (j == 0) edgePt(fin(q[0]), fin(q[1])) else { tmp.add(fin(q[0])); tmp.add(fin(q[1])) }; if (rational) r.bd() }
                            if (ver >= Ver.R2010) { val nf = r.bl(); if (nf > 100_000) throw DwgBad("borde"); if (nf > 0) { repeat(nf.toInt()) { rd2(q) }; rd2(q); rd2(q) } }
                        }
                        else -> throw DwgBad("borde")
                    }
                }
                addPoly(bag, o, lay, col)
            } else {
                val bulges = r.b(); val closed = r.b()
                val nv = r.bl()
                if (nv > 1_000_000) throw DwgBad("vértices")
                xs.clear(); bs.clear()
                repeat(nv.toInt()) { rd2(q); xs.add(fin(q[0])); xs.add(fin(q[1])); bs.add(if (bulges) r.bd().let { if (it.isFinite()) it else 0.0 } else 0.0) }
                polyFrom(bag, xs, bs, closed, o, lay, col)
            }
            r.bl()
        }
    }

    // ---------- tipos ----------
    private fun code(t: Int): Int {
        if (t < 500) return if (t in FIXED) t else 0
        val c = classes[t] ?: return 0
        return when (c.dxf) {
            "LWPOLYLINE", "LWPLINE" -> LWPOLYLINE
            "HATCH" -> HATCH
            "ACAD_TABLE" -> TABLE
            "ARC_DIMENSION", "LARGE_RADIAL_DIMENSION" -> DIM_FIRST
            else -> if (c.entity) -t else 0
        }
    }

    private fun isEntity(c: Int) = c < 0 || (c != 0 && c != LAYER && c != BLOCK_HEADER && c != VERTEX_2D && c != VERTEX_3D && c != ATTRIB)
    private fun handled(c: Int) = c in HANDLED || c in DIM_FIRST..DIM_LAST
    private fun quiet(c: Int) = c == ATTDEF || c == VIEWPORT

    private fun name(c: Int): String = when (c) {
        TEXT -> "TEXT"; ATTDEF -> "ATTDEF"; INSERT, MINSERT -> "INSERT"; POLYLINE_2D, POLYLINE_3D -> "POLYLINE"; ARC -> "ARC"; CIRCLE -> "CIRCLE"
        LINE -> "LINE"; in DIM_FIRST..DIM_LAST -> "DIMENSION"; POINT -> "POINT"; FACE3D -> "3DFACE"; 29, 30 -> "MALLA"; SOLID -> "SOLID"
        TRACE -> "TRACE"; 33 -> "SHAPE"; VIEWPORT -> "VIEWPORT"; ELLIPSE -> "ELLIPSE"; SPLINE -> "SPLINE"; 37 -> "REGION"; 38 -> "3DSOLID"
        39 -> "BODY"; 40 -> "RAY"; 41 -> "XLINE"; 43 -> "OLEFRAME"; MTEXT -> "MTEXT"; LEADER -> "LEADER"; 46 -> "TOLERANCE"; 47 -> "MLINE"
        74 -> "OLE2FRAME"; LWPOLYLINE -> "LWPOLYLINE"; HATCH -> "HATCH"; TABLE -> "ACAD_TABLE"
        else -> if (c < 0) classes[-c]?.dxf ?: "OBJETO $c" else "OBJETO $c"
    }

    // ---------- secciones ----------
    private fun objectMap(b: ByteArray): IArr {
        val out = IArr(4096)
        var p = 0
        val br = Bits(b)
        while (p + 2 <= b.size) {
            val size = ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)
            if (size <= 2) break
            val end = minOf(p + size, b.size)
            br.pos = (p + 2) * 8L; br.end = end * 8L
            var off = 0L
            while (br.remaining >= 8) {
                try { br.umc(); off += br.mc() } catch (e: DwgBad) { break }
                if (off in 0 until buf.size) out.add(off.toInt())
            }
            p += size + 2
        }
        return out
    }

    private fun classes(s: DwgSections): Map<Int, Cls> {
        val b = s.classes
        if (b.size < 24) return emptyMap()
        val size = (b[16].toInt() and 0xFF) or ((b[17].toInt() and 0xFF) shl 8) or ((b[18].toInt() and 0xFF) shl 16) or ((b[19].toInt() and 0xFF) shl 24)
        if (s.ver < Ver.R2004) {
            val out = HashMap<Int, Cls>()
            val cr = Bits(b, 20 * 8L, minOf(20L + (size.toLong() and 0xFFFFFFFFL), b.size.toLong()) * 8)
            while (cr.remaining > 16) {
                try {
                    val num = cr.bs(); cr.bs(); cr.tv(); cr.tv(); val dxf = cr.tv(); cr.b(); val id = cr.bs()
                    out[num] = Cls(dxf.uppercase(), id == 0x1F2)
                } catch (e: DwgBad) { break }
            }
            return out
        }
        fun attempt(hsize: Boolean): Map<Int, Cls> {
            val out = HashMap<Int, Cls>()
            val off = if (hsize) 24 else 20
            val cr = Bits(b, off * 8L)
            var str: Bits? = null
            if (s.ver >= Ver.R2007) {
                val bits = try { cr.rl() } catch (e: DwgBad) { return out }
                val endBit = off * 8L + bits
                if (endBit > b.size * 8L || endBit == 0L) return out
                var p = endBit - 1
                val fr = Bits(b, p)
                if (fr.b()) {
                    p -= 16
                    if (p < 0) return out
                    var len = Bits(b, p).rs().toLong()
                    if (len and 0x8000L != 0L) {
                        p -= 16
                        val hi = Bits(b, maxOf(0L, p)).rs().toLong()
                        len = (len and 0x7FFF) or (hi shl 15)
                    }
                    p -= len
                    if (p < 0) return out
                    str = Bits(b, p, p + len)
                }
                cr.end = endBit
            }
            try {
                val maxNum = cr.bs(); cr.rc(); cr.rc(); cr.b()
                repeat((maxNum - 499).coerceIn(0, 2000)) {
                    val num = cr.bs(); cr.bs()
                    val tx: () -> String = { str?.tu() ?: cr.tv() }
                    tx(); tx(); val dxf = tx()
                    cr.b(); val id = cr.bs()
                    repeat(5) { cr.bl() }
                    out[num] = Cls(dxf.uppercase(), id == 0x1F2)
                }
            } catch (e: DwgBad) { }
            return out
        }
        fun plausible(m: Map<Int, Cls>) = m.values.count { c -> c.dxf.isNotEmpty() && c.dxf.all { it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '$' } }
        val a = attempt(false)
        val c = attempt(true)
        return if (plausible(c) > plausible(a)) c else a
    }

    companion object {
        const val TEXT = 1; const val ATTRIB = 2; const val ATTDEF = 3; const val INSERT = 7; const val MINSERT = 8
        const val VERTEX_2D = 10; const val VERTEX_3D = 11; const val POLYLINE_2D = 15; const val POLYLINE_3D = 16
        const val ARC = 17; const val CIRCLE = 18; const val LINE = 19; const val DIM_FIRST = 20; const val DIM_LAST = 26
        const val POINT = 27; const val FACE3D = 28; const val SOLID = 31; const val TRACE = 32; const val VIEWPORT = 34
        const val ELLIPSE = 35; const val SPLINE = 36; const val MTEXT = 44; const val LEADER = 45; const val BLOCK_HEADER = 49
        const val LAYER = 51; const val LWPOLYLINE = 77; const val HATCH = 78
        /** ACAD_TABLE (una clase): se dibuja como un bloque insertado. */
        const val TABLE = 1000
        const val MAX_HANDLES = 100_000
        /** Dueño «espacio modelo» en [ownerKey]. */
        const val MODEL = Long.MIN_VALUE
        /** Los tipos fijos que interesan: entidades y las tablas de capas y bloques. */
        val FIXED = setOf(1, 2, 3, 7, 8, 10, 11, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39,
            40, 41, 43, 44, 45, 46, 47, 49, 51, 74, 77, 78)
        val HANDLED = setOf(TEXT, INSERT, MINSERT, POLYLINE_2D, POLYLINE_3D, ARC, CIRCLE, LINE, POINT, FACE3D, SOLID, TRACE, ELLIPSE, SPLINE, MTEXT,
            LEADER, LWPOLYLINE, HATCH, TABLE)
    }
}
