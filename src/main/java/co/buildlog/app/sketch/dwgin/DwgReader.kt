package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.dxfin.Aci
import co.buildlog.app.sketch.dxfin.BYBLOCK
import co.buildlog.app.sketch.dxfin.BYLAYER
import co.buildlog.app.sketch.dxfin.Bad
import co.buildlog.app.sketch.dxfin.Bag
import co.buildlog.app.sketch.dxfin.BlockDef
import co.buildlog.app.sketch.dxfin.DArr
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfText
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfOrder
import co.buildlog.app.sketch.dxfin.HojaVista
import co.buildlog.app.sketch.dxfin.IArr
import co.buildlog.app.sketch.dxfin.LT_BYBLOCK
import co.buildlog.app.sketch.dxfin.LT_BYLAYER
import co.buildlog.app.sketch.dxfin.LW_BYLAYER
import co.buildlog.app.sketch.dxfin.LineStyle
import co.buildlog.app.sketch.dxfin.MLead
import co.buildlog.app.sketch.dxfin.MlLeader
import co.buildlog.app.sketch.dxfin.OlePic
import co.buildlog.app.sketch.dxfin.PatLine
import co.buildlog.app.sketch.dxfin.PlanBuilder
import co.buildlog.app.sketch.dxfin.RawInsert
import co.buildlog.app.sketch.dxfin.RawText
import co.buildlog.app.sketch.dxfin.TextCodes
import co.buildlog.app.sketch.dxfin.TextWrap
import co.buildlog.app.sketch.dxfin.Up3
import co.buildlog.app.sketch.dxfin.Xf
import co.buildlog.app.sketch.dxfin.Xf3
import java.io.InputStream
import java.nio.channels.FileChannel
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Lector de planos DWG (R13 a 2018; las de 2007 a 2009, desde la 0.27.0): entrega lo mismo que el lector de DXF ([DxfDrawing]: el espacio modelo
 * desarmado en polilíneas, puntos y textos), con las mismas entidades. Pasado a Kotlin de un lector propio anterior, hecho con la
 * especificación pública del formato. Desde la 0.24.0 también: tipos de línea, escalas y grosores; sombreados rellenos y con patrón;
 * SOLID relleno; líneas múltiples (MLINE); líneas sin fin (XLINE, RAY); mallas (polifaz y M × N) y la «foto guardada» de lo que la
 * app no dibuja por su cuenta (notas con flecha, tapas de fondo, objetos de Civil 3D…). Todavía no lee las unidades ($INSUNITS; se
 * toman como metros) ni la ubicación GEODATA.
 */
object DwgReader {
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
        return DwgParser(sec, src.size, limits, progress, cancelled, null).run()
    }

    /** Solo para pruebas: lee las secciones [sec] ya sacadas del contenedor y le cuenta a [probe] lo que encuentra por dentro. */
    internal fun parse(sec: DwgSections, limits: DxfLimits = DxfLimits(), probe: DwgProbe? = null): DxfDrawing =
        DwgParser(sec, 0L, limits, null, { false }, probe).run()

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

/**
 * Solo para pruebas (0.24.0): lo que el lector encuentra por dentro y no queda en el dibujo. Cada método llega vacío: la prueba
 * cambia solo los que le sirven.
 */
internal interface DwgProbe {
    /**
     * Una foto guardada: tipo de la entidad ([type], como en los conteos del dibujo), su número, sus bytes y si se pasó al dibujo ([drawn];
     * falso = solo se encontró al leer el encabezado de la entidad, que puede pasar varias veces) con su capa y los órdenes de las tablas.
     */
    fun photo(type: String, handle: Long, data: ByteArray, drawn: Boolean, layer: Int, layerOrder: IntArray?, ltOrder: IntArray?) {}
    /** Un tipo de línea del archivo: nombre, trazos y el largo del patrón que dice el archivo. */
    fun linetype(name: String, dashes: DoubleArray, length: Double) {}
    /** El número de grosor (0 a 31) de una entidad o de una capa ([layer]), tal como viene. */
    fun lineweight(index: Int, layer: Boolean) {}
    /** Un sombreado: relleno sólido o las líneas de su patrón. */
    fun hatch(solid: Boolean, pattern: List<PatLine>) {}
    /**
     * Las tablas ya leídas: las capas (con su tipo de línea y grosor), $LTSCALE (nulo si no se pudo leer), los órdenes para la foto y
     * cuántas capas o entidades apuntan a un tipo de línea que no está ([ltMissing]).
     */
    fun tables(layers: List<PlanBuilder.LB>, ltScale: Double?, layerOrder: IntArray?, ltOrder: IntArray?, ltMissing: Int) {}
    /**
     * Algo que la app no dibuja por su cuenta y no quedó en el dibujo, y por qué ([why]): «sin foto», «papel» (presentaciones o
     * sin dueño conocido), «bloque sin usar», «invisible» o «nada» (su foto no dejó nada que dibujar, como la de un marcador).
     */
    fun hidden(type: String, why: String) {}
}

/** Grosores de línea del DWG: el número guardado (0 a 23) en centésimas de mm. */
private val DWG_LINEWEIGHTS = intArrayOf(0, 5, 9, 13, 15, 18, 20, 25, 30, 35, 40, 50, 53, 60, 70, 80, 90, 100, 106, 120, 140, 158, 200, 211)

/**
 * El grosor de AutoCAD (centésimas de mm; −1 por capa, −2 por bloque, −3 por defecto) del número [index] que guarda el DWG (en
 * cada entidad y en las banderas de cada capa, desde la 2000): 0 a 23 la tabla de grosores, 29 por capa, 30 por bloque, 31 y lo
 * demás por defecto.
 */
internal fun dwgLineweight(index: Int): Int = when (index) {
    in 0..23 -> DWG_LINEWEIGHTS[index]
    29 -> -1
    30 -> -2
    else -> -3
}

/**
 * El tipo de línea de una entidad (desde la 2000) por sus dos bits: 0 por capa, 1 por bloque, 2 continua, 3 el de su referencia,
 * que ya viene resuelto en [byHandle] (número de [PlanBuilder.linetype], [LT_BYLAYER] o [LT_BYBLOCK]).
 */
internal fun dwgLinetype(flags: Int, byHandle: Int): Int = when (flags) {
    0 -> LT_BYLAYER
    1 -> LT_BYBLOCK
    2 -> 0
    else -> byHandle
}

/**
 * La escala general de los tipos de línea ($LTSCALE) del encabezado del DWG (0.24.0), leyendo sus variables en el orden de la
 * especificación (sección «Header variables»). Antes de ella vienen unas 60 variables: el número fijo del comienzo y las que
 * tienen pocos valores posibles (unidades, precisiones, tipo de superficie…) se revisan todas; si una sola no cuadra, no se confía
 * en lo leído y queda nula (escala 1). $INSUNITS viene mucho después, tras cientos de variables y referencias: no se lee.
 */
internal object DwgHeader {
    /** El primer número del encabezado, siempre el mismo. */
    private const val FIRST = 412148564080.0

    fun ltScale(ver: Ver, header: ByteArray): Double? {
        if (header.size < 40) return null
        // Desde la 2010 puede haber 4 bytes más (la parte alta del tamaño) según la versión de mantenimiento: se prueban las dos.
        for (hi in if (ver >= Ver.R2010) listOf(false, true) else listOf(false)) {
            val v = try { attempt(ver, header, hi) } catch (e: DwgBad) { null }
            if (v != null) return v
        }
        return null
    }

    private fun attempt(ver: Ver, h: ByteArray, hi: Boolean): Double? {
        // 16 bytes de marca y el tamaño (RL).
        val r = Bits(h, (16 + 4 + (if (hi) 4 else 0)) * 8L)
        if (ver >= Ver.R2007) r.rl() // tamaño en bits (los textos van aparte, al final)
        if (ver >= Ver.R2013) r.bll() // REQUIREDVERSIONS
        if (r.bd() != FIRST) return null
        // Tres números, cuatro textos (desde la 2007 van aparte) y dos enteros sin nombre: sus valores cambian de un archivo a otro.
        repeat(3) { r.bd() }
        if (ver < Ver.R2007) repeat(4) { r.tv() }
        r.bl(); r.bl()
        val r14 = ver <= Ver.R14
        if (r14) r.bs()
        if (ver < Ver.R2004) r.h() // la ventana actual
        // DIMASO, DIMSHO, (DIMSAV), PLINEGEN, ORTHOMODE, REGENMODE, FILLMODE, QTEXTMODE, PSLTSCALE, LIMCHECK, (BLIPMODE), (sin nombre),
        // USRTIMER, SKPOLY, ANGDIR, SPLFRAME, (ATTREQ, ATTDIA), MIRRTEXT, WORLDVIEW, (WIREFRAME), TILEMODE, PLIMCHECK, VISRETAIN,
        // (DELOBJ), DISPSILH, PELLIPSE.
        val flags = 2 + 7 + 4 + 2 + 3 + 2 + (if (r14) 6 else 0) + (if (ver >= Ver.R2004) 1 else 0)
        repeat(flags) { r.b() }
        val proxy = r.bs()
        if (r14) r.bs() // DRAGMODE
        r.bs() // TREEDEPTH
        val lunits = r.bs(); val luprec = r.bs(); val aunits = r.bs(); val auprec = r.bs()
        if (r14) r.bs() // OSMODE
        val attmode = r.bs()
        if (r14) r.bs() // COORDS
        r.bs() // PDMODE
        if (r14) r.bs() // PICKSTYLE
        if (ver >= Ver.R2004) repeat(3) { r.bl() }
        repeat(6) { r.bs() } // USERI1 a USERI5, SPLINESEGS
        r.bs(); r.bs() // SURFU, SURFV
        val surftype = r.bs()
        r.bs(); r.bs() // SURFTAB1, SURFTAB2
        val splinetype = r.bs(); val shadedge = r.bs(); val shadedif = r.bs(); val unitmode = r.bs()
        r.bs(); r.bs() // MAXACTVP, ISOLINES
        val cmljust = r.bs(); val textqlty = r.bs()
        val lts = r.bd()
        val ok = proxy in 0..1 && lunits in 1..5 && luprec in 0..8 && aunits in 0..4 && auprec in 0..8 && attmode in 0..2 &&
            surftype in intArrayOf(5, 6, 8) && splinetype in 5..6 && shadedge in 0..3 && shadedif in 0..100 && unitmode in 0..1 &&
            cmljust in 0..2 && textqlty in 0..100
        // Una escala de más de un millón tampoco se cree: queda 1.
        return if (ok && lts > 0 && lts <= 1e6) lts else null
    }
}

private class Cls(val dxf: String, val entity: Boolean)

/**
 * De un número a otro, sin un objeto por cada uno (0.27.0): un plano grande trae más de 600.000 en su orden de dibujo, y con los mapas
 * de siempre pedía 60 MB más. El 0 no se guarda (no es el número de ningún objeto).
 */
internal class LongMap {
    private var k = LongArray(0); private var v = LongArray(0)
    var size = 0
        private set
    fun isNotEmpty() = size > 0
    fun isEmpty() = size == 0
    fun clear() { k = LongArray(0); v = LongArray(0); size = 0 }

    /** Dónde está [key], o el lugar libre donde iría. */
    private fun at(key: Long): Int {
        val m = k.size - 1
        val h = key * -0x61c8864680b583ebL
        var i = (h xor (h ushr 32)).toInt() and m
        while (k[i] != 0L && k[i] != key) i = (i + 1) and m
        return i
    }

    fun get(key: Long, none: Long): Long { if (size == 0 || key == 0L) return none; val i = at(key); return if (k[i] == key) v[i] else none }

    fun put(key: Long, value: Long) {
        if (key == 0L) return
        // Hasta tres cuartas partes lleno.
        if (4L * (size + 1) > 3L * k.size) {
            val ok = k; val ov = v
            k = LongArray(maxOf(16, ok.size * 2)); v = LongArray(k.size)
            for (j in ok.indices) if (ok[j] != 0L) { val i = at(ok[j]); k[i] = ok[j]; v[i] = ov[j] }
        }
        val i = at(key)
        if (k[i] == 0L) { k[i] = key; size++ }
        v[i] = value
    }
}

private class DwgParser(sec: DwgSections, val fileLen: Long, lim: DxfLimits, val progress: ((Long) -> Unit)?, cancelled: () -> Boolean,
                        val probe: DwgProbe?) : PlanBuilder(lim, cancelled) {
    private val ver = sec.ver
    private val buf = sec.objects
    private val header = sec.header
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
    /** Escala del tipo de línea y número de grosor (0.24.0). */
    private var ltScale = 1.0
    private var lwIndex = 29
    /** Dónde empieza la foto guardada (en bits) y cuántos bytes mide; 0 = no trae (0.24.0). */
    private var gPos = 0L
    private var gLen = 0L

    // Sus referencias.
    private var hb = LongArray(64)
    private var hn = 0
    private var owner = 0L
    private var layerH = 0L
    /** El tipo de línea de la entidad, si va por referencia (0 = no). */
    private var ltH = 0L
    private var restAt = 0

    // ---------- tablas e hijos ----------
    private val layerByHandle = HashMap<Long, Int>()
    /** Tipos de línea por su número: el de [linetype], [LT_BYLAYER] o [LT_BYBLOCK] (0.24.0). */
    private val ltByHandle = HashMap<Long, Int>()
    /** De cada capa, el número de su tipo de línea (se resuelve al terminar el primer recorrido: puede venir después). */
    private val layLt = IArr(); private val layLtH = LArr()
    /** Las referencias de las tablas de capas y de tipos de línea, en su orden (para la foto guardada). */
    private var layerCtl: LongArray? = null
    private var ltCtl: LongArray? = null
    private var layerOrder: IntArray? = null
    private var ltOrder: IntArray? = null
    /** Capas o entidades que apuntan a un tipo de línea que no está (para las pruebas). */
    private var ltMissing = 0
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
    /** El ancho de cada tramo de [xs] al comenzar y al terminar (0.27.0). */
    private val ws = DArr()
    /** La altura de cada punto de [xs] de una polilínea 3D (0.26.0). */
    private val zs = DArr(0)
    private val p3 = DoubleArray(3); private val n3 = DoubleArray(3)

    fun run(): DxfDrawing {
        if (offs.n == 0) throw DxfError("El DWG está dañado: el mapa de objetos está vacío.")
        val n = offs.n
        // 1. Tipos de todos los objetos; capas, bloques, tipos de línea y el orden de sus tablas.
        for (i in 0 until n) {
            tick(i, n, 0.10, 0.30)
            types[i] = 0
            guard {
                open(offs.a[i])
                val c = code(type)
                when (c) {
                    LAYER -> layerObj()
                    BLOCK_HEADER -> blockObj()
                    LTYPE -> ltypeObj()
                    LAYER_CONTROL -> layerCtl = controlObj()
                    LTYPE_CONTROL -> ltCtl = controlObj()
                    LAYOUT, IMAGEDEF, DIMSTYLE, SORTENTS -> later1.add(i)
                }
                types[i] = c
            }
        }
        damaged = 0
        tables()
        // Las hojas, los estilos de cota, las imágenes y el orden de dibujo (0.27.0): si alguno no se entiende, el plano sigue sin él.
        for (k in 0 until later1.n) {
            val i = later1.a[k]
            try {
                open(offs.a[i])
                when (types[i]) { LAYOUT -> layoutObj(); IMAGEDEF -> imageDef(); DIMSTYLE -> dimStyle(); SORTENTS -> sortEnts() }
            } catch (e: DwgBad) {} catch (e: Bad) {} catch (e: IndexOutOfBoundsException) {}
        }
        // 2. Vértices y atributos (son hijos de su polilínea o de su bloque insertado).
        for (i in 0 until n) {
            val c = types[i]
            if (c != VERTEX_2D && c != VERTEX_3D && c != ATTRIB && c != VERTEX_MESH && c != VERTEX_PFACE && c != VERTEX_PFACE_FACE) continue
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
                val from = place()
                val to = refBlockHandle()
                if (from != null && to != null) uses.getOrPut(from) { HashSet() } += to
            }
        }
        val todo = ArrayDeque<Long>().apply { add(MODEL) }
        while (todo.isNotEmpty()) for (b in uses[todo.removeFirst()] ?: emptySet()) if (used.add(b)) todo.add(b)
        // Los que solo usan las hojas (0.27.0): se leen después del espacio modelo, para no quitarle lugar.
        todo.addAll(paperBlocks)
        while (todo.isNotEmpty()) for (b in uses[todo.removeFirst()] ?: emptySet()) if (b !in used && usedPaper.add(b)) todo.add(b)
        // 4. Lo de esos bloques; lo del espacio modelo y lo de las hojas se anota para el final (necesitan los bloques completos). Con un
        // orden de dibujo propio (0.27.0: «traer al frente»), lo de los bloques también se anota y se dibuja en ese orden.
        val sorted = sortOf.isNotEmpty()
        val inBlocks = IArr()
        for (i in 0 until n) {
            val c = types[i]
            if (!isEntity(c)) continue
            tick(i, n, 0.50, 0.70)
            if (!handled(c) && !quiet(c)) { guard { if (!photoOwner(i, c, if (sorted) inBlocks else null)) skip(name(c)) }; continue }
            guard {
                open(offs.a[i]); entHead()
                if (quiet(c) && entmode == 2) { if (c == ATTDEF) model.add(i); return@guard }
                entHandles()
                when (val k = place()) {
                    null -> if (entmode == 1 && !quiet(c)) paper++
                    MODEL -> if (c != VIEWPORT) model.add(i)
                    in paperBlocks -> { if (entmode == 1 && !quiet(c)) paper++; sheetOf.getOrPut(k) { IArr() }.add(i) }
                    in used -> if (sorted) inBlocks.add(i) else if (!invisible) blockByHandle[k]?.let { entity(c, it.bag) }
                    in usedPaper -> later.add(i)
                }
            }
        }
        if (sorted) blockEnts(byOrder(inBlocks))
        // Todo queda en su orden de una vez: así lo que dice el orden (cientos de miles de números en un plano grande) se suelta antes de
        // armar el dibujo, que es cuando más memoria se usa.
        val model = byOrder(model)
        for (e in sheetOf) e.setValue(byOrder(e.value))
        later = byOrder(later)
        sortOf.clear()
        // 5. El espacio modelo, entidad por entidad, con los bloques desarmados.
        for (k in 0 until model.n) {
            tick(k, model.n, 0.70, 0.95)
            if (full) { leftOut++; continue }
            guard { one(model.a[k], true) }
            flush()
        }
        sheets()
        probe?.tables(layers, ltRead, layerOrder, ltOrder, ltMissing)
        return build(ver.magic, if (ver >= Ver.R2007) "UTF-16" else "windows-1252", 0, null, null, false, null)
    }

    /** Dibuja la entidad [i] (del espacio modelo o del papel de una hoja) en [scratch]. [count]: se cuenta en los datos del plano. */
    private fun one(i: Int, count: Boolean) {
        val c = types[i]
        open(offs.a[i]); entHead(); entHandles()
        if (c == ATTDEF) { if (!invisible) attdef(scratch, true); return }
        // Lo que se dibuja siempre se cuenta aunque venga dañado; lo demás, si dibujó algo.
        val own = handled(c)
        if (own && count) counts[name(c)] = (counts[name(c)] ?: 0) + 1
        if (own) { if (!invisible) entity(c, scratch); return }
        val shown = proxyShown(c, scratch)
        if (!count) return
        if (shown) counts[name(c)] = (counts[name(c)] ?: 0) + 1 else skip(name(c))
    }

    /** Las entidades de bloques [list], cada una a su bloque. */
    private fun blockEnts(list: IArr) {
        for (k in 0 until list.n) {
            if ((k and 4095) == 0 && cancelled()) throw CancellationException("Lectura cancelada")
            val i = list.a[k]
            val c = types[i]
            guard {
                open(offs.a[i]); entHead(); entHandles()
                val b = blockByHandle[owner] ?: return@guard
                if (c == ATTDEF) { if (!invisible) attdef(b.bag, false) }
                else if (handled(c)) { if (!invisible) entity(c, b.bag) }
                else if (!proxyShown(c, b.bag) && owner in used) skip(name(c))
            }
        }
    }

    // ---------- hojas (0.27.0) ----------
    /** Una presentación: su nombre, su lugar en las pestañas y su ventana principal (que es el papel mismo; 0 = no se sabe). */
    private class Tab(val name: String, val order: Long, val main: Long)
    private val tabs = HashMap<Long, Tab>()
    private val later1 = IArr()
    private var later = IArr()
    private val usedPaper = HashSet<Long>()
    /** Lo que hay en el papel de cada hoja (por el número de su bloque). */
    private val sheetOf = LinkedHashMap<Long, IArr>()
    /** El bloque de la presentación activa: lo suyo viene marcado «papel», sin dueño. */
    private var activePaper = 0L

    /** Las hojas: primero los bloques que solo ellas usan y luego cada una, con sus ventanas. */
    private fun sheets() {
        if (sheetOf.isEmpty()) return
        val dmg = damaged; val sk = HashMap(skipped)
        var bags = false
        for ((h, list) in sheetOf.entries.sortedWith(compareBy({ tabs[it.key]?.order ?: 9999L }, { it.key })).map { it.key to it.value }) {
            val tab = tabs[h]
            val views = ArrayList<HojaVista>()
            val body = IArr()
            var firstView = true
            for (k in 0 until list.n) {
                val i = list.a[k]
                if (types[i] != VIEWPORT) { body.add(i); continue }
                val first = firstView; firstView = false
                guard { open(offs.a[i]); entHead(); entHandles(); viewport(tab?.main ?: 0L, first)?.let { views += it } }
            }
            if (body.n == 0 && views.none { it.on }) continue
            sheet(tab?.name ?: "", views) {
                // Van en la primera: ahí ya rigen los topes de las hojas.
                if (!bags) { bags = true; blockEnts(later) }
                for (k in 0 until body.n) {
                    if (full) break
                    if ((k and 1023) == 0 && cancelled()) throw CancellationException("Lectura cancelada")
                    guard { one(body.a[k], false) }
                    flush()
                }
            }
        }
        // Lo de las hojas no cambia las cuentas del espacio modelo.
        damaged = dmg; skipped.clear(); skipped.putAll(sk)
    }

    /**
     * Una ventana (VIEWPORT, desde la 2000): nula si es la del papel mismo ([main]; o la primera de la hoja, con la vista igual al papel).
     */
    private fun viewport(main: Long, first: Boolean): HojaVista? {
        if (ver < Ver.R2000 || handle == main) return null
        bd3(p3)
        val cx = p3[0]; val cy = p3[1]
        val w = r.bd(); val h = r.bd()
        val tg = DoubleArray(3); bd3(tg)
        bd3(n3)
        val twist = r.bd(); val vh = r.bd()
        r.bd(); r.bd(); r.bd(); r.bd() // lente, recortes de fondo y frente, giro de la malla
        val vx = r.rd(); val vy = r.rd()
        repeat(6) { r.rd() } // malla: base, paso y separación
        r.bs()
        if (ver >= Ver.R2007) r.bs()
        val nf = r.bl().coerceIn(0, 100_000).toInt()
        val flags = r.bl()
        val same = abs(h / vh - 1) < 1e-6 && abs(vx + tg[0] - cx) < 1e-6 * maxOf(1.0, w) && abs(vy + tg[1] - cy) < 1e-6 * maxOf(1.0, h)
        if (first && main == 0L && same) return null
        val frozen = IArr()
        for (k in 0 until nf) layerByHandle[hb.getOrElse(restAt + k) { 0L }]?.let { frozen.add(it) }
        val top = abs(n3[0]) < 1e-9 * abs(n3[2]) && abs(n3[1]) < 1e-9 * abs(n3[2]) && n3[2] > 0
        val on = flags and 0x20000L == 0L && flags and 1L == 0L && top
        // Su borde, si no es un rectángulo: la polilínea, el círculo… que lo recorta.
        val clip = if (flags and 0x10000L == 0L) null else hb.getOrElse(restAt + nf) { 0L }.let { if (it != 0L && restAt + nf < hn) outline(it) else null }
        return view(cx, cy, w, h, vx, vy, vh, tg[0], tg[1], twist, clip, frozen.a.copyOf(frozen.n), on)
    }

    /** Los puntos del objeto [h] (el borde de una ventana); nulo si no es una línea cerrada que la app sepa leer. */
    private fun outline(h: Long): DoubleArray? {
        // Un objeto dañado en la búsqueda: la ventana sale con su rectángulo, no se pierde (0.27.1).
        val i = try { indexOf(h) } catch (e: DwgBad) { -1 }
        if (i < 0 || types[i] !in CLIPPERS) return null
        val b = Bag().also { it.paper = true }
        try { open(offs.a[i]); entHead(); entHandles(); entity(types[i], b) } catch (e: DwgBad) { return null } catch (e: Bad) { return null }
        if (b.layer.n == 0) return null
        return b.xy.a.copyOf(2 * b.start.a[1])
    }

    /** El objeto de número [h] en el mapa (que va ordenado por número), o −1. */
    private fun indexOf(h: Long): Int {
        var lo = 0; var hi = offs.n - 1
        while (lo <= hi) {
            val m = (lo + hi) ushr 1
            open(offs.a[m])
            if (handle == h) return m
            if (handle < h) lo = m + 1 else hi = m - 1
        }
        return -1
    }

    private fun layoutObj() {
        objHead(); readHandles()
        val block = (ownRefs() until hn).map { hb[it] }.firstOrNull { it in paperBlocks } ?: return
        val at = (0 until hn).last { hb[it] == block }
        t(); t(); r.bs()
        repeat(6) { r.bd() } // márgenes y tamaño del papel
        t(); r.bd(); r.bd()
        r.bs(); r.bs(); r.bs()
        repeat(4) { r.bd() } // la ventana que se imprime
        if (ver <= Ver.R2000) t()
        r.bd(); r.bd(); t()
        r.bs(); r.bd(); r.bd(); r.bd()
        if (ver >= Ver.R2004) { r.bs(); r.bs(); r.bs() }
        val name = t()
        val order = try { r.bl() } catch (e: DwgBad) { 9999L }
        // Desde la 2004 nombra sus ventanas: la primera es la del papel (después del bloque van la última activa y dos sistemas).
        tabs[block] = Tab(name, order, if (ver >= Ver.R2004 && at + 4 < hn) hb[at + 4] else 0L)
    }

    // ---------- orden de dibujo, estilos de cota e imágenes de afuera (0.27.0) ----------
    /** El orden de dibujo que cambió el usuario de AutoCAD: de cada entidad, el número con que se ordena (los demás, el suyo). */
    private val sortOf = LongMap()
    /** De cada estilo de cota, el tamaño de su flecha. */
    private val dimArrow = HashMap<Long, Double>()
    /** De cada imagen de afuera, su archivo. */
    private val imageFile = HashMap<Long, String>()

    private fun sortEnts() {
        objHead()
        val k = r.bl()
        if (k <= 0 || k > 2_000_000 || sortOf.size > 2_000_000) return
        val keys = LongArray(k.toInt()) { r.h() }
        readHandles()
        if (hn < keys.size) return
        for (j in keys.indices) { val e = hb[hn - keys.size + j]; if (e != keys[j]) sortOf.put(e, DxfOrder.key(keys[j])) }
    }

    /** Las entidades [list] (números del mapa) en su orden de dibujo. */
    private fun byOrder(list: IArr): IArr {
        if (sortOf.isEmpty() || list.n < 2 || list.n > 500_000) return list
        val key = LongArray(list.n) { open(offs.a[list.a[it]]); sortOf.get(handle, handle) }
        val ix = (0 until list.n).sortedBy { key[it] }
        return IArr(list.n).also { o -> for (j in ix) o.add(list.a[j]) }
    }

    private fun dimStyle() {
        if (ver < Ver.R2000) return
        objHead(); tableHead(); t(); t()
        val scale = r.bd(); val size = r.bd()
        if (size.isFinite() && size > 0) dimArrow[handle] = size * (if (scale.isFinite() && scale > 0) scale else 1.0)
    }

    private fun imageDef() {
        objHead()
        r.bl(); r.rd(); r.rd()
        imageFile[handle] = t().trim().take(260)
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

    /** Como [ownerKey], pero lo de una presentación da el número de su bloque (0.27.0). */
    private fun place(): Long? = when {
        entmode == 1 -> activePaper.takeIf { it != 0L }
        entmode != 2 && owner in paperBlocks -> owner
        else -> ownerKey()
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
    /** Lo común de los objetos que no son entidades; deja en [reactors] y [xdicMissing] lo que hace falta para sus referencias. */
    private fun objHead() {
        if (ver <= Ver.R14) setBitsize(r.rl())
        reactors = r.bl()
        xdicMissing = ver >= Ver.R2004 && r.b()
        if (ver >= Ver.R2013) r.b()
    }

    /** Dónde empiezan las referencias propias de un objeto (después de su dueño, sus reactores y su diccionario). */
    private fun ownRefs(): Int = 1 + minOf(reactors, 1000L).toInt() + (if (xdicMissing) 0 else 1)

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
        // Desde la 2000 el grosor de la capa va en los bits 5 a 9 de sus banderas (0.24.0).
        var lw = 31
        if (ver >= Ver.R2000) { val f = r.bs(); frozen = f and 1 != 0; off = f and 2 != 0; lw = (f ushr 5) and 0x1F }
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
        if (ver >= Ver.R2000) probe?.lineweight(lw, true)
        dwgLineweight(lw).let { layers[i].lw = if (it in 0..211) it else LineStyle.LW_DEFAULT }
        // Su tipo de línea: después de la referencia a la tabla, sus reactores, su diccionario, la referencia externa, el estilo de
        // impresión (desde la 2000) y el material (desde la 2007). Se resuelve en [tables].
        readHandles()
        val k = ownRefs() + 1 + (if (ver >= Ver.R2000) 1 else 0) + (if (ver >= Ver.R2007) 1 else 0)
        if (k < hn) { layLt.add(i); layLtH.add(hb[k]) }
    }

    /** Un tipo de línea (LTYPE, 0.24.0): su nombre y sus trazos, a [linetype]. */
    private fun ltypeObj() {
        objHead()
        val name = tableHead()
        t() // su descripción
        val length = r.bd()
        r.rc() // alineación
        val n = r.rc()
        val dashes = DoubleArray(n)
        for (k in 0 until n) {
            dashes[k] = r.bd()
            // Forma o texto del trazo: número, corrimiento (x, y), escala, giro y banderas.
            r.bs(); r.rd(); r.rd(); r.bd(); r.bd(); r.bs()
        }
        probe?.linetype(name, dashes, length)
        ltByHandle[handle] = when (name.trim().uppercase()) {
            "BYLAYER" -> LT_BYLAYER
            "BYBLOCK" -> LT_BYBLOCK
            // El largo del patrón es la suma de sus trazos: si no da, algo se leyó mal y queda continua.
            else -> linetype(name, if (dashes.all { it.isFinite() } && abs(dashes.sumOf { abs(it) } - length) <= 1e-6 * maxOf(1.0, abs(length))) dashes else DoubleArray(0))
        }
    }

    /**
     * La tabla de capas o de tipos de línea (LAYER_CONTROL, LTYPE_CONTROL): las referencias a sus filas, en su orden (0.24.0), sin
     * las del comienzo (su dueño, sus reactores y su diccionario). En la de tipos de línea, al final van «por bloque» y «por capa».
     * Las filas borradas quedan como referencias nulas (0), en cualquier lugar de la lista.
     */
    private fun controlObj(): LongArray {
        objHead(); readHandles()
        val s = ownRefs()
        return if (s < hn) hb.copyOfRange(s, hn) else LongArray(0)
    }

    /**
     * Al terminar el primer recorrido: el tipo de línea de cada capa, el orden de las tablas de capas y de tipos de línea para la foto
     * guardada (el mismo de la tabla del DXF: primero «por bloque» y «por capa», luego los demás) y $LTSCALE. Una fila borrada
     * (referencia nula) no cuenta, como en el DXF. Una que existe pero no se pudo leer (sin nombre, dañada, que no está) deja su
     * lugar para que las que siguen no se corran: −1 en las capas (= la capa de la entidad, ver [layerOrderFor]) y 0 (continua) en
     * los tipos de línea.
     */
    private fun tables() {
        for (k in 0 until layLt.n) {
            val c = ltByHandle[layLtH.a[k]]
            if (c == null) ltMissing++ else layers[layLt.a[k]].lt = if (c == LT_BYLAYER || c == LT_BYBLOCK) 0 else c
        }
        layerCtl?.let { hs ->
            val o = IArr()
            for (h in hs) if (h != 0L) o.add(layerByHandle[h] ?: -1)
            if (o.n == 0) return@let
            layerOrder = o.a.copyOf(o.n)
            layerHoles = layerOrder!!.any { it < 0 }
        }
        ltCtl?.let { hs ->
            val o = IArr()
            o.add(LT_BYBLOCK); o.add(LT_BYLAYER)
            for (h in hs) { if (h == 0L) continue; val c = ltByHandle[h] ?: 0; if (c != LT_BYLAYER && c != LT_BYBLOCK) o.add(c) }
            ltOrder = o.a.copyOf(o.n)
        }
        ltRead = DwgHeader.ltScale(ver, header)
        ltRead?.let { ltGlobal = it }
    }
    /** La tabla de capas tiene filas que no se pudieron leer (−1 en [layerOrder]). */
    private var layerHoles = false

    /** El orden de las capas para la foto de una entidad de la capa [lay]: las filas que no se leyeron son su misma capa. */
    private fun layerOrderFor(lay: Int): IntArray? {
        val o = layerOrder ?: return null
        return if (!layerHoles) o else IntArray(o.size) { if (o[it] < 0) lay else o[it] }
    }
    /** $LTSCALE tal como se leyó (nulo: no se pudo; queda 1). */
    private var ltRead: Double? = null

    private fun blockObj() {
        objHead()
        val name = tableHead()
        r.b(); r.b()
        val xref = r.b(); val overlaid = r.b()
        if (ver >= Ver.R2000) r.b()
        if (ver >= Ver.R2004 && !xref && !overlaid) r.bl()
        var bz = 0.0
        val (bx, by) = try { val x = r.bd(); val y = r.bd(); bz = r.bd(); x to y } catch (e: DwgBad) { 0.0 to 0.0 }
        // De una referencia externa, su archivo (va justo después del punto base): es lo que se muestra en «Lo que el plano no muestra».
        val path = if (xref || overlaid) try { t().trim().take(260) } catch (e: DwgBad) { "" } else ""
        val u = name.uppercase()
        if (u == "*MODEL_SPACE") modelH = handle else if (u.startsWith("*PAPER_SPACE")) { paperBlocks += handle; if (u == "*PAPER_SPACE" || activePaper == 0L) activePaper = handle }
        // Los bloques anónimos (cotas, tablas, sombreados…) vienen todos como «*U», «*D» o «*T», sin número: se distinguen por el suyo.
        val key = if (name.startsWith("*")) name + "#" + java.lang.Long.toHexString(handle) else name
        val def = BlockDef(key, if (bx.isFinite()) bx else 0.0, if (by.isFinite()) by else 0.0, xref || overlaid, path, if (bz.isFinite()) bz else 0.0)
        blockByHandle[handle] = def
        blocks[key.uppercase()] = def
    }

    // ---------- entidades ----------
    private fun entHead() {
        // La foto guardada (0.24.0): se anota dónde está y se salta. Más grande que el objeto o que [MAX_PHOTO]: dañado.
        gLen = 0
        if (r.b()) {
            val size = if (ver >= Ver.R2010) r.bll() else r.rl()
            if (size < 0 || size > MAX_PHOTO) throw DwgBad("foto guardada")
            gPos = r.pos; gLen = size
            r.skipBytes(size)
            probe?.photo(name(code(type)), handle, graphic(), false, -1, null, null)
        }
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
        ltScale = r.bd().let { if (it.isFinite() && it > 0) it else 1.0 }
        if (ver >= Ver.R2000) { ltFlags = r.bb(); psFlags = r.bb() }
        if (ver >= Ver.R2007) { matFlags = r.bb(); r.rc() }
        vs = 0
        if (ver >= Ver.R2010) repeat(3) { if (r.b()) vs++ }
        invisible = r.bs() and 1 != 0
        lwIndex = if (ver >= Ver.R2000) r.rc().also { probe?.lineweight(it, false) } else 29
    }

    private fun entHandles() {
        readHandles()
        var i = 0
        fun next(): Long = if (i < hn) hb[i++] else { i++; 0L }
        owner = if (entmode == 0) next() else 0L
        repeat(minOf(reactors, 1000L).toInt()) { next() }
        if (!xdicMissing) next()
        ltH = 0L
        if (ver <= Ver.R14) { layerH = next(); if (!byLayerLt) ltH = next() }
        if (ver <= Ver.R2000 && !noLinks) { next(); next() }
        if (ver >= Ver.R2004 && colorBook) next()
        if (ver >= Ver.R2000) { layerH = next(); if (ltFlags == 3) ltH = next() }
        if (ver >= Ver.R2007 && matFlags == 3) next()
        if (ver >= Ver.R2000 && psFlags == 3) next()
        if (ver >= Ver.R2010) repeat(vs) { next() }
        restAt = minOf(i, hn)
    }

    /** El estilo sin resolver de la entidad abierta: su tipo de línea y su grosor (0.24.0). */
    private fun style(): Int {
        val lt = if (ver <= Ver.R14) (if (byLayerLt) LT_BYLAYER else ltOf(ltH)) else dwgLinetype(ltFlags, if (ltFlags == 3) ltOf(ltH) else 0)
        val lw = if (ver >= Ver.R2000) lwCode(dwgLineweight(lwIndex)) else LW_BYLAYER
        return LineStyle.of(lt, lw)
    }

    /** El tipo de línea de la referencia [h] («por capa» si no está). */
    private fun ltOf(h: Long): Int = ltByHandle[h] ?: run { ltMissing++; LT_BYLAYER }

    /** Los bytes de la foto guardada de la entidad abierta. */
    private fun graphic(): ByteArray {
        val at = r.pos
        r.pos = gPos
        try { return r.bytes(gLen.toInt()) } finally { r.pos = at }
    }

    /**
     * Una entidad que la app no dibuja por su cuenta ([c], objeto número [i]), en el recorrido de los bloques (0.24.0). Sin foto
     * guardada se salta sin leer más (su primer bit lo dice). Con foto se trata como lo que la app sí dibuja: en el espacio modelo
     * se anota para el final, en un bloque usado se dibuja su foto, en las presentaciones cuenta como papel y en los bloques sin usar
     * no cuenta. Falso: va a «no se muestran» (sin foto, o su foto no dejó nada).
     */
    private fun photoOwner(i: Int, c: Int, sorted: IArr?): Boolean {
        open(offs.a[i])
        entHead()
        if (entmode == 2) { model.add(i); return true }
        entHandles()
        if (entmode == 1) paper++
        val k = place()
        if (k != null && k in paperBlocks) { sheetOf.getOrPut(k) { IArr() }.add(i); probe?.hidden(name(c), "papel"); return true }
        if (k != null && k in usedPaper) { later.add(i); return true }
        when {
            k == MODEL -> { model.add(i); return true }
            k == null -> { probe?.hidden(name(c), "papel"); return true }
            k !in used -> { probe?.hidden(name(c), "bloque sin usar"); return true }
        }
        if (sorted != null) { sorted.add(i); return true }
        val b = blockByHandle[k] ?: return true
        return proxyShown(c, b.bag)
    }

    /**
     * La foto de la entidad abierta a [bag] ([proxyEnt]); falso si no dejó nada (sin foto, o una foto que es solo un marcador). La
     * invisible no se dibuja pero no es falso: tampoco se ve en AutoCAD. A las pruebas les cuenta por qué no se dibujó.
     */
    private fun proxyShown(c: Int, bag: Bag): Boolean {
        if (invisible && gLen > 0) { probe?.hidden(name(c), "invisible"); return true }
        if (proxyEnt(c, bag) > 0) return true
        if (own(c, bag)) return true
        probe?.hidden(name(c), if (gLen <= 0) "sin foto" else "nada")
        return false
    }

    /**
     * La foto guardada de la entidad abierta (una que la app no dibuja por su cuenta) a [bag]: cuántas cosas se dibujaron (0 = nada:
     * no trae foto, es invisible o la foto no tiene nada que la app sepa dibujar).
     */
    private fun proxyEnt(c: Int, bag: Bag): Int {
        if (gLen <= 0 || invisible) return 0
        val data = graphic()
        val lay = lay()
        val order = layerOrderFor(lay)
        probe?.photo(name(c), handle, data, true, lay, order, ltOrder)
        return proxy(bag, data, 0, data.size, Xf.ID, lay, color, style(), ltScale, order, ltOrder, name(c) == "WIPEOUT", up = name(c) != "MULTILEADER",
            note = name(c) == "MULTILEADER")
    }

    /** Color: RGB, por capa ([BYLAYER]) o por bloque ([BYBLOCK]). */
    private fun colorFrom(index: Int, rgb: Long): Int {
        if (rgb >= 0) when ((rgb ushr 24).toInt() and 0xFF) {
            0xC2 -> return Aci.own((rgb and 0xFFFFFF).toInt())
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
    /** El plano de la entidad (su extrusión, en [n3]) en el espacio, a la altura [z]; nulo si no se pidió el 3D (0.26.0). */
    private fun plane3(z: Double) = if (acc3 == null) null else Xf3.ocs(n3[0], n3[1], n3[2], z)
    private fun rd2(out: DoubleArray) { out[0] = r.rd(); out[1] = r.rd() }

    /** Dibuja en [bag] la entidad abierta (de código [c]). */
    private fun entity(c: Int, bag: Bag) {
        val r2000 = ver >= Ver.R2000
        val lay = lay(); val col = color
        // Tipo de línea, grosor y escala del tipo de línea (0.24.0); los hijos que se abren después (vértices) los cambiarían.
        val st = style(); val lts = ltScale
        when (c) {
            LINE -> {
                tmp.clear()
                var z0 = 0.0; var z1 = 0.0
                if (r2000) {
                    val zz = r.b()
                    val ax = r.rd(); val bx = r.dd(ax); val ay = r.rd(); val by = r.dd(ay)
                    if (!zz) { z0 = r.rd(); z1 = r.dd(z0) }
                    tmp.add(ax); tmp.add(ay); tmp.add(bx); tmp.add(by)
                } else { bd3(p3); tmp.add(p3[0]); tmp.add(p3[1]); z0 = p3[2]; bd3(p3); tmp.add(p3[0]); tmp.add(p3[1]); z1 = p3[2] }
                addPoly(bag, Xf.ID, lay, col, st, lts)
                if (acc3 != null) { tz.clear(); tz.add(z0); tz.add(z1); line3(bag, lay, col, null, tz) }
            }
            POINT -> { bd3(p3); if (blockRoom(bag, 1)) bag.point(fin(p3[0]), fin(p3[1]), lay, col) }
            CIRCLE, ARC -> {
                bd3(p3); val rad = r.bd(); r.bt(r2000); r.be(r2000, n3)
                tmp.clear()
                if (c == CIRCLE) arc(p3[0], p3[1], rad, 0.0, 2 * PI)
                else { val a0 = fin(r.bd()) % (2 * PI); val a1 = fin(r.bd()) % (2 * PI); arc(p3[0], p3[1], rad, a0, sweep(a0, a1)) }
                addPoly(bag, Xf.ocs(n3[0], n3[1], n3[2], p3[2]), lay, col, st, lts)
                plane3(p3[2])?.let { line3(bag, lay, col, it) }
            }
            ELLIPSE -> {
                bd3(p3); val m = DoubleArray(3); bd3(m); bd3(n3)
                val ratio = r.bd(); val t0 = fin(r.bd()); val t1 = fin(r.bd())
                ellipse(fin(p3[0]), fin(p3[1]), fin(m[0]), fin(m[1]), fin(m[2]), fin(ratio), t0, t1, n3[0], n3[1], n3[2], p3[2])
                addPoly(bag, Xf.ID, lay, col, st, lts)
                if (acc3 != null) line3(bag, lay, col, null, tz)
            }
            TEXT -> textEnt(bag, lay, col)
            MTEXT -> mtext(bag, lay, col)
            INSERT, MINSERT, TABLE -> insert(c, bag, lay, col, st, lts)
            in DIM_FIRST..DIM_LAST -> refBlock()?.let { if (blockRoom(bag, 1)) bag.inserts += RawInsert(it.name, Xf.ID, 1, 1, 0.0, 0.0, 1.0, 1.0, lay, col, st, lts, Up3.NONE) }
            POLYLINE_2D -> {
                val flags = r.bs(); r.bs(); r.bd(); r.bd(); r.bt(r2000)
                val elev = r.bd(); r.be(r2000, n3)
                vertices(true)
                polyFrom(bag, xs, bs, flags and 1 != 0, Xf.ocs(n3[0], n3[1], n3[2], elev), lay, col, st, lts, plane3(elev), null, ws)
            }
            POLYLINE_3D -> {
                r.rc(); val flags = r.rc()
                vertices(false)
                polyFrom(bag, xs, bs, flags and 1 != 0, Xf.ID, lay, col, st, lts, null, zs)
            }
            SOLID, TRACE -> {
                val thick = r.bt(r2000); val z = r.bd()
                val q = DoubleArray(8)
                for (k in 0 until 4) { q[2 * k] = r.rd(); q[2 * k + 1] = r.rd() }
                r.be(r2000, n3)
                tmp.clear()
                for (k in intArrayOf(0, 1, 3, 2, 0)) { tmp.add(fin(q[2 * k])); tmp.add(fin(q[2 * k + 1])) }
                // Rellenos y sin borde, como en AutoCAD (0.24.0).
                addPoly(bag, Xf.ocs(n3[0], n3[1], n3[2], z), lay, col, st or LineStyle.FILL or LineStyle.NOLINE, lts)
                plane3(z)?.let { solid3(bag, lay, col, it, thick) }
            }
            FACE3D -> {
                val q = DoubleArray(12)
                if (r2000) {
                    val noFlags = r.b(); val zz = r.b()
                    q[0] = r.rd(); q[1] = r.rd(); q[2] = if (zz) 0.0 else r.rd()
                    for (k in 1 until 4) for (j in 0 until 3) q[3 * k + j] = r.dd(q[3 * (k - 1) + j])
                    if (!noFlags) r.bs()
                } else for (k in 0 until 4) { bd3(p3); q[3 * k] = p3[0]; q[3 * k + 1] = p3[1]; q[3 * k + 2] = p3[2] }
                tmp.clear()
                for (k in intArrayOf(0, 1, 2, 3, 0)) { tmp.add(fin(q[3 * k])); tmp.add(fin(q[3 * k + 1])) }
                addPoly(bag, Xf.ID, lay, col, st, lts)
                if (acc3 != null) {
                    tz.clear(); for (k in 0 until 4) tz.add(q[3 * k + 2])
                    face3(bag, lay, col, tmp, tz, 0, 1, 2); face3(bag, lay, col, tmp, tz, 0, 2, 3)
                }
            }
            LWPOLYLINE -> lwpolyline(bag, lay, col, st, lts)
            SPLINE -> spline(bag, lay, col, st, lts)
            LEADER -> {
                r.b(); r.bs(); val curve = r.bs() == 1
                val k = r.bl()
                if (k > 100_000) throw DwgBad("puntos")
                tmp.clear()
                repeat(k.toInt()) { bd3(p3); tmp.add(fin(p3[0])); tmp.add(fin(p3[1])) }
                // Su flecha (0.27.0), del tamaño de su estilo de cota: después de los puntos dice si va.
                val size = (restAt until hn).firstNotNullOfOrNull { dimArrow[hb[it]] } ?: 0.0
                val head = size > 0 && tmp.n >= 4 && try {
                    repeat(5) { bd3(p3) }
                    if (ver < Ver.R2010) { r.bd(); r.bd() }
                    r.b(); r.b()
                } catch (e: DwgBad) { false }
                val x0 = tmp.a[0]; val y0 = tmp.a[1]; val x1 = tmp.a[2]; val y1 = tmp.a[3]
                if (curve) smooth()
                addPoly(bag, Xf.ID, lay, col, st, lts)
                // Si no cabe en su primer tramo, AutoCAD no la pone.
                if (head && kotlin.math.hypot(x1 - x0, y1 - y0) >= size) arrowHead(bag, x0, y0, x1, y1, size, lay, col, st)
            }
            HATCH -> hatch(bag, lay, col, st, lts)
            RAY, XLINE -> {
                // Punto y dirección, en el mundo. Dentro de un bloque no se dibujan (no hay con qué recortarlas): «no se muestran».
                bd3(p3); bd3(n3)
                val ok = (n3[0] != 0.0 || n3[1] != 0.0) && ray(bag, fin(p3[0]), fin(p3[1]), fin(n3[0]), fin(n3[1]), c == XLINE, lay, col, st, lts)
                if (!ok && bag !== scratch) skip(name(c))
            }
            MLINE -> mline(bag, lay, col, st, lts)
            POLYLINE_PFACE -> pface(bag, lay, col, st, lts)
            POLYLINE_MESH -> mesh(bag, lay, col, st, lts)
        }
    }

    /**
     * Línea múltiple (MLINE, 0.24.0): cada uno de sus elementos por los vértices, corrido por la dirección del inglete según su
     * primer parámetro (los cortes de cada tramo no se dibujan). Los puntos van en el mundo.
     */
    private fun mline(bag: Bag, lay: Int, col: Int, st: Int, lts: Double) {
        r.bd(); r.rc() // escala y justificación: ya están en los parámetros
        bd3(p3); bd3(n3) // punto base y extrusión
        val closed = r.bs() and 2 != 0
        val nl = r.rc()
        val nv = r.bs()
        // Cada vértice ocupa al menos 9 dobles (2 bits cada uno) y dos conteos por elemento: si no caben, el objeto miente.
        if (nv.toLong() * nl > lim.maxVertices || nv.toLong() * (18 + 4L * nl) > r.remaining) throw DwgBad("líneas múltiples")
        if (nl == 0 || nv == 0) return
        val lines = Array(nl) { DArr(16) }
        val v = DoubleArray(3); val m = DoubleArray(3)
        repeat(nv) {
            bd3(v); bd3(n3); bd3(m)
            for (k in 0 until nl) {
                val ns = r.bs()
                var d = 0.0
                for (j in 0 until ns) { val x = r.bd(); if (j == 0) d = x }
                repeat(r.bs()) { r.bd() } // parámetros del relleno
                lines[k].add(fin(v[0] + m[0] * d)); lines[k].add(fin(v[1] + m[1] * d))
            }
        }
        for (pts in lines) {
            tmp.clear()
            for (j in 0 until pts.n) tmp.add(pts.a[j])
            if (closed && pts.n >= 4) { tmp.add(pts.a[0]); tmp.add(pts.a[1]) }
            addPoly(bag, Xf.ID, lay, col, st, lts)
        }
    }

    /**
     * Malla de caras (POLYLINE_PFACE, 0.24.0): sus vértices (VERTEX_PFACE) y sus caras (VERTEX_PFACE_FACE, hasta 4 números de vértice
     * desde 1; negativo = el lado que empieza ahí no se ve). Las aristas que se ven, sin repetir.
     */
    private fun pface(bag: Bag, lay: Int, col: Int, st: Int, lts: Double) {
        val own = handle
        val list = children(vH, vO)
        val px = DArr(); val keys = LArr()
        val f = IntArray(4)
        // Con altura (0.26.0): la de cada vértice y las caras (cuatro números cada una), que pueden venir antes que sus vértices.
        val pz = DArr(0); val quads = IArr(0)
        for (k in list) {
            val i = vI.a[k]
            val t = types[i]
            if (t != VERTEX_PFACE && t != VERTEX_PFACE_FACE) continue
            open(offs.a[i])
            if (handle != vH.a[k]) continue
            entHead()
            if (t == VERTEX_PFACE) { r.rc(); bd3(p3); px.add(fin(p3[0])); px.add(fin(p3[1])); if (acc3 != null) pz.add(p3[2]); continue }
            var m = 0
            for (j in 0 until 4) { val x = r.bs().let { if (it > 0x7FFF) it - 0x10000 else it }; if (x != 0) f[m++] = x }
            if (acc3 != null) for (j in 0 until 4) quads.add(if (j < m) f[j] else 0)
            for (j in 0 until m) {
                if (f[j] < 0) continue
                val a = abs(f[j]); val b = abs(f[(j + 1) % m])
                if (a != b) keys.add((minOf(a, b).toLong() - 1 shl 32) or (maxOf(a, b).toLong() - 1))
            }
        }
        handle = own
        edges(keys, px, bag, lay, col, st, lts)
        for (k in 0 until quads.n / 4) {
            var m = 0
            while (m < 4 && quads.a[4 * k + m] != 0) { f[m] = quads.a[4 * k + m]; m++ }
            polyface3(bag, lay, col, px, pz, f, m)
        }
    }

    /**
     * Malla de M × N vértices (POLYLINE_MESH, 0.24.0): una polilínea por fila y otra por columna, cerradas si la malla lo está en esa
     * dirección. Si está suavizada se usa la superficie suavizada (sus vértices de ajuste, densidad M × N).
     */
    private fun mesh(bag: Bag, lay: Int, col: Int, st: Int, lts: Double) {
        val flags = r.bs(); r.bs()
        val m0 = r.bs(); val n0 = r.bs(); val md = r.bs(); val nd = r.bs()
        val own = handle
        val list = children(vH, vO)
        val all = DArr(); val fit = DArr(); val ctl = DArr()
        val allZ = DArr(0); val fitZ = DArr(0); val ctlZ = DArr(0) // con altura (0.26.0)
        for (k in list) {
            val i = vI.a[k]
            if (types[i] != VERTEX_MESH) continue
            open(offs.a[i])
            if (handle != vH.a[k]) continue
            entHead()
            val vf = r.rc(); bd3(p3)
            val x = fin(p3[0]); val y = fin(p3[1])
            all.add(x); all.add(y)
            if (vf and 16 != 0) { ctl.add(x); ctl.add(y) } else { fit.add(x); fit.add(y) }
            if (acc3 != null) { allZ.add(p3[2]); (if (vf and 16 != 0) ctlZ else fitZ).add(p3[2]) }
        }
        handle = own
        val (pts, m, n) = when {
            all.n.toLong() == 2L * m0 * n0 -> Triple(all, m0, n0)
            ctl.n > 0 && fit.n.toLong() == 2L * md * nd -> Triple(fit, md, nd)
            ctl.n.toLong() == 2L * m0 * n0 -> Triple(ctl, m0, n0)
            else -> throw DwgBad("malla")
        }
        if (m < 1 || n < 1) return
        val closedM = flags and 1 != 0; val closedN = flags and 32 != 0
        for (a in 0 until m) {
            tmp.clear()
            for (b in 0 until n) { tmp.add(pts.a[2 * (a * n + b)]); tmp.add(pts.a[2 * (a * n + b) + 1]) }
            if (closedN && n > 2) { tmp.add(pts.a[2 * a * n]); tmp.add(pts.a[2 * a * n + 1]) }
            addPoly(bag, Xf.ID, lay, col, st, lts)
        }
        for (b in 0 until n) {
            tmp.clear()
            for (a in 0 until m) { tmp.add(pts.a[2 * (a * n + b)]); tmp.add(pts.a[2 * (a * n + b) + 1]) }
            if (closedM && m > 2) { tmp.add(pts.a[2 * b]); tmp.add(pts.a[2 * b + 1]) }
            addPoly(bag, Xf.ID, lay, col, st, lts)
        }
        grid3(bag, lay, col, pts, if (pts === all) allZ else if (pts === fit) fitZ else ctlZ, m, n, closedM, closedN)
    }

    /**
     * Las aristas [keys] (dos números de vértice, desde 0, en un Long: el menor arriba) sin repetir y unidas en polilíneas donde una
     * sigue a la otra, a [bag]. [px]: x, y de cada vértice; las que nombran un vértice que no está se saltan.
     */
    private fun edges(keys: LArr, px: DArr, bag: Bag, lay: Int, col: Int, st: Int, lts: Double) {
        val nv = px.n / 2
        // Ordenadas y sin repetir; fuera las que apuntan a vértices que no hay.
        java.util.Arrays.sort(keys.a, 0, keys.n)
        var m = 0
        for (k in 0 until keys.n) {
            val e = keys.a[k]
            if ((e ushr 32) >= nv || (e and 0xFFFFFFFFL) >= nv || (m > 0 && keys.a[m - 1] == e)) continue
            keys.a[m++] = e
        }
        if (m == 0) return
        fun a(e: Int) = (keys.a[e] ushr 32).toInt()
        fun b(e: Int) = (keys.a[e] and 0xFFFFFFFFL).toInt()
        // Las aristas de cada vértice, todas seguidas en [adj] (de [at][v] a [at][v + 1]).
        val at = IntArray(nv + 1)
        for (e in 0 until m) { at[a(e) + 1]++; at[b(e) + 1]++ }
        for (v in 0 until nv) at[v + 1] += at[v]
        val adj = IntArray(2 * m); val put = at.copyOf(nv)
        for (e in 0 until m) { adj[put[a(e)]++] = e; adj[put[b(e)]++] = e }
        val used = BooleanArray(m); val next = at.copyOf(nv)
        for (e0 in 0 until m) {
            if (used[e0]) continue
            used[e0] = true
            var cur = b(e0)
            tmp.clear()
            tmp.add(px.a[2 * a(e0)]); tmp.add(px.a[2 * a(e0) + 1]); tmp.add(px.a[2 * cur]); tmp.add(px.a[2 * cur + 1])
            while (true) {
                var e = -1
                while (next[cur] < at[cur + 1]) { val x = adj[next[cur]++]; if (!used[x]) { e = x; break } }
                if (e < 0) break
                used[e] = true
                cur = if (a(e) == cur) b(e) else a(e)
                tmp.add(px.a[2 * cur]); tmp.add(px.a[2 * cur + 1])
            }
            addPoly(bag, Xf.ID, lay, col, st, lts)
        }
    }

    private fun lwpolyline(bag: Bag, lay: Int, col: Int, st: Int, lts: Double) {
        val flag = r.bs()
        val cw = if (flag and 4 != 0) r.bd() else 0.0
        val elev = if (flag and 8 != 0) r.bd() else 0.0
        if (flag and 2 != 0) r.bd()
        if (flag and 1 != 0) bd3(n3) else { n3[0] = 0.0; n3[1] = 0.0; n3[2] = 1.0 }
        val np = r.bl()
        val nb = if (flag and 16 != 0) r.bl() else 0L
        val ids = if (ver >= Ver.R2010 && flag and 1024 != 0) r.bl().coerceIn(0, 1_000_000) else 0L
        val nw = if (flag and 32 != 0) r.bl() else 0L
        if (np > 1_000_000 || nb > 1_000_000 || nw > 1_000_000) throw DwgBad("puntos")
        xs.clear(); bs.clear()
        var px = 0.0; var py = 0.0
        for (i in 0 until np.toInt()) {
            if (ver < Ver.R2000 || i == 0) { px = r.rd(); py = r.rd() } else { px = r.dd(px); py = r.dd(py) }
            xs.add(fin(px)); xs.add(fin(py)); bs.add(0.0)
        }
        for (i in 0 until nb.toInt()) { val b = r.bd(); if (i < bs.n) bs.a[i] = if (b.isFinite()) b else 0.0 }
        ws.clear()
        if (cw > 0) repeat(2 * xs.n / 2) { ws.add(cw) }
        else if (nw > 0) {
            if (ver >= Ver.R2010 && flag and 1024 != 0) repeat(ids.toInt()) { r.bl() } // los números de los vértices van antes de los anchos
            for (i in 0 until nw.toInt()) { ws.add(r.bd()); ws.add(r.bd()) }
        }
        polyFrom(bag, xs, bs, flag and 512 != 0, Xf.ocs(n3[0], n3[1], n3[2], elev), lay, col, st, lts, plane3(elev), null, ws)
    }

    private fun spline(bag: Bag, lay: Int, col: Int, st: Int, lts: Double) {
        var scenario = r.bl()
        if (ver >= Ver.R2013) {
            val f1 = r.bl(); val kp = r.bl()
            if (f1 and 1L != 0L) scenario = 2
            if (kp == 15L) scenario = 1
        }
        val deg = r.bl()
        val knots = DArr(); val ctl = DArr(); val w = DArr(); val fit = DArr()
        val ctlZ = DArr(0); val fitZ = DArr(0) // con altura (0.26.0)
        var closed = false
        var weighted = false
        if (scenario and 1L != 0L) {
            r.b(); closed = r.b(); r.b(); r.bd(); r.bd()
            val nk = r.bl(); val nc = r.bl()
            weighted = r.b()
            if (nk > 1_000_000 || nc > 1_000_000) throw DwgBad("nudos")
            repeat(nk.toInt()) { knots.add(fin(r.bd())) }
            repeat(nc.toInt()) { bd3(p3); ctl.add(fin(p3[0])); ctl.add(fin(p3[1])); if (acc3 != null) ctlZ.add(p3[2]); if (weighted) w.add(fin(r.bd())) }
        }
        if (scenario and 2L != 0L) {
            r.bd(); bd3(p3); bd3(p3)
            val nf = r.bl()
            if (nf > 1_000_000) throw DwgBad("puntos")
            repeat(nf.toInt()) { bd3(p3); fit.add(fin(p3[0])); fit.add(fin(p3[1])); if (acc3 != null) fitZ.add(p3[2]) }
        }
        spline(deg.coerceIn(0, 1000).toInt(), knots, ctl, if (weighted) w else null, fit, closed)
        addPoly(bag, Xf.ID, lay, col, st, lts)
        spline3(bag, lay, col, deg.coerceIn(0, 1000).toInt(), knots, ctl, if (weighted) w else null, fit, ctlZ, fitZ)
    }

    /** TEXT (y la parte de texto de ATTRIB): punto, alineación, giro (en radianes en el DWG), alto y texto. */
    private class Txt { var x = 0.0; var y = 0.0; var ax = 0.0; var ay = 0.0; var elev = 0.0; var rot = 0.0; var h = 1.0; var ha = 0; var va = 0; var s = ""; var wf = 1.0 }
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
            o.wf = if (df and 0x10 == 0) r.rd() else 1.0
            o.s = t()
            if (df and 0x20 == 0) r.bs()
            o.ha = if (df and 0x40 == 0) r.bs() else 0
            o.va = if (df and 0x80 == 0) r.bs() else 0
        } else {
            o.elev = r.bd(); o.x = r.rd(); o.y = r.rd(); o.ax = r.rd(); o.ay = r.rd()
            r.bd3(tn); r.bd(); r.bd()
            o.rot = r.bd(); o.h = r.bd(); o.wf = r.bd()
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
            Math.toDegrees(fin(o.rot)), s, ha, va, lay, col, o.wf,
            // «Alineado» y «ajustado»: el texto mide lo que hay entre sus dos puntos (0.27.0).
            if (h72 == 3 || h72 == 5) kotlin.math.hypot(o.ax - o.x, o.ay - o.y) else 0.0)
    }

    /**
     * La definición de un atributo (ATTDEF, 0.27.0): suelta en el plano ([loose]) se ve su nombre, como en AutoCAD; dentro de un bloque,
     * solo la que es constante y con su texto.
     */
    private fun attdef(bag: Bag, loose: Boolean) {
        readText()
        val value = txt.s
        if (ver >= Ver.R2010) r.rc()
        if (ver >= Ver.R2018 && r.rc() > 1) return
        val tag = t(); r.bs()
        val flags = r.rc()
        if (!loose && (flags and 2 == 0 || flags and 1 != 0)) return
        txt.s = if (loose) tag else value
        textTo(bag, lay(), color)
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
        val room = r.bd()
        if (ver >= Ver.R2007) r.bd()
        val h = r.bd().takeIf { it > 0 } ?: 1.0
        val a = r.bs().coerceIn(1, 9)
        r.bs(); val eh = r.bd(); val ew = r.bd()
        val s = TextCodes.mtext(t()).take(2000)
        if (s.isBlank()) return
        // El espacio entre renglones, que va después del texto (desde la 2000).
        val line = DxfText.line(if (ver < Ver.R2000) 1.0 else { r.bs(); r.bd() })
        val rot = Math.toDegrees(atan2(fin(xd[1]), fin(xd[0])))
        // El alto y el ancho de lo escrito dicen cuántos renglones son y cuánto mide el más largo (0.27.0).
        val lines = if (eh.isFinite() && eh > 0) kotlin.math.round((eh - h) / (h * line)).toInt() + 1 else 0
        text(bag, Xf.ID, p3[0], p3[1], h, rot, TextWrap.wrap(s, h, room, lines.coerceIn(0, 500)), (a - 1) % 3, 3 - (a - 1) / 3, lay, col, 1.0, ew, line)
    }

    // ---------- lo que antes solo se veía por su foto guardada (0.27.0) ----------
    /** Dibuja la entidad abierta con sus propios datos, si la app los entiende. Falso: no se muestra. */
    private fun own(c: Int, bag: Bag): Boolean {
        if (invisible) return true // apagada en AutoCAD (el estado de un bloque dinámico): no falta nada
        val at = r.pos; val sat = sr.pos
        return try {
            when (name(c)) {
                "OLE2FRAME" -> ole(bag)
                "WIPEOUT" -> raster(bag, true)
                "IMAGE" -> raster(bag, false)
                "MULTILEADER" -> mleader(bag)
                "TOLERANCE" -> tolerance(bag)
                else -> false
            }
        } catch (e: DwgBad) { false } catch (e: Bad) { false } catch (e: IndexOutOfBoundsException) { false }
        finally { r.pos = at; sr.pos = sat }
    }

    /** Un objeto pegado (OLE2FRAME): su imagen ([OlePic]). */
    private fun ole(bag: Bag): Boolean {
        r.bs()
        if (ver >= Ver.R2000) r.bs()
        val len = r.bl()
        if (len < 200 || len > OlePic.MAX_BYTES || len * 8 > r.remaining) return false
        val at = r.pos
        val c = OlePic.corners(r.bytes(128)) ?: return false
        // La misma imagen repetida se reconoce por su tamaño y unas muestras (leerla entera cada vez son megas), sin sus esquinas.
        var key = len
        val step = maxOf(16L, (len - 144) / 400)
        var p = 128L
        while (p + 8 <= len) { r.pos = at + p * 8; key = key * 1_000_003 + r.rl(); p += step }
        return picture(bag, c, key, lay()) { px -> r.pos = at; OlePic.read(r.bytes(len.toInt()), px) }
    }

    /** WIPEOUT (tapa de fondo) o IMAGE (una imagen de afuera, que no viene en el archivo: su marco con su nombre). */
    private fun raster(bag: Bag, wipe: Boolean): Boolean {
        r.bl()
        val o = DoubleArray(3); val u = DoubleArray(3); val v = DoubleArray(3)
        bd3(o); bd3(u); bd3(v)
        val w = r.rd(); val h = r.rd()
        r.bs(); val clipped = r.b(); r.rc(); r.rc(); r.rc()
        if (ver >= Ver.R2010) r.b()
        val pts = DArr(16)
        val k = if (r.bs() == 1) 2L else r.bl()
        if (k > 100_000) return false
        repeat(k.toInt()) { pts.add(fin(r.rd())); pts.add(fin(r.rd())) }
        if (!clipped) pts.clear()
        val lay = lay(); val col = color; val st = style()
        if (wipe) return wipeoutInto(bag, o[0], o[1], u[0], u[1], v[0], v[1], w, h, pts, lay, col, st, ltScale)
        if (!wipeoutInto(bag, o[0], o[1], u[0], u[1], v[0], v[1], w, h, pts, lay, col, st, ltScale, 0)) return false
        val file = (restAt until hn).firstNotNullOfOrNull { imageFile[hb[it]] }?.substringAfterLast('\\')?.substringAfterLast('/').orEmpty()
        if (file.isNotBlank()) {
            warnings += "La imagen «${file.take(80)}» no viene dentro del archivo: se ve solo su marco."
            val wide = kotlin.math.hypot(u[0], u[1]) * w; val high = kotlin.math.hypot(v[0], v[1]) * h
            val size = minOf(high / 6, wide / (file.length + 2))
            if (size > 0) text(bag, Xf.ID, o[0] + (u[0] * w + v[0] * h) / 2, o[1] + (u[1] * w + v[1] * h) / 2, size, Math.toDegrees(atan2(u[1], u[0])), file, 1, 2, lay, col)
        }
        return true
    }

    /** TOLERANCE (tolerancia geométrica): su texto, con las casillas separadas por barras. */
    private fun tolerance(bag: Bag): Boolean {
        if (ver < Ver.R2000) { r.bs(); r.bd(); r.bd() }
        val o = DoubleArray(3); val d = DoubleArray(3)
        bd3(o); bd3(d); bd3(n3)
        val s = TextCodes.mtext(t().replace("%%v", " | ").replace("^J", "\\P")).trim(' ', '|')
        if (s.isBlank()) return false
        val h = (restAt until hn).firstNotNullOfOrNull { dimArrow[hb[it]] } ?: 1.0
        text(bag, Xf.ID, o[0], o[1], h, Math.toDegrees(atan2(d[1], d[0])), s, 0, 2, lay(), color)
        return true
    }

    /** Un color completo (CMC) que no es el de la entidad: RGB, por capa o por bloque. */
    private fun cmcColor(): Int {
        val i = r.bs()
        if (ver < Ver.R2004) return aci(i)
        val rgb = r.bl(); val fl = r.rc()
        if (fl and 1 != 0) t()
        if (fl and 2 != 0) t()
        return colorFrom(i, rgb)
    }

    /**
     * Una nota con flecha sin foto guardada (MULTILEADER): sus directrices, su texto o su bloque, que van en su «contexto». Todos los
     * conteos tienen tope y un valor que no cuadra corta la lectura: nunca se dibuja a medias.
     */
    private fun mleader(bag: Bag): Boolean {
        if (ver < Ver.R2000) return false
        val m = MLead()
        val late = ver >= Ver.R2010
        if (late) r.bs()
        fun few(v: Long, max: Long = 5000): Int { if (v < 0 || v > max || v > r.remaining) throw DwgBad("nota"); return v.toInt() }
        // Las referencias van todas al final, en el mismo orden en que se nombran.
        var hi = restAt
        fun ref(): Long = if (hi < hn) hb[hi++] else 0L
        repeat(few(r.bl())) {
            val l = MlLeader(); m.leaders += l
            l.hasLast = if (r.b()) 1.0 else 0.0
            r.b()
            bd3(p3); l.lx = p3[0]; l.ly = p3[1]
            bd3(p3); l.dx = p3[0]; l.dy = p3[1]
            repeat(few(r.bl())) { bd3(p3); bd3(p3) }
            r.bl(); l.len = r.bd()
            repeat(few(r.bl())) {
                val line = DArr(16)
                repeat(few(r.bl(), 100_000)) { bd3(p3); line.add(fin(p3[0])); line.add(fin(p3[1])) }
                repeat(few(r.bl())) { r.bl(); repeat(few(r.bl())) { bd3(p3); bd3(p3) } }
                r.bl()
                if (late) { r.bs(); cmcColor(); ref(); r.bl(); r.bd(); ref(); r.bl() }
                l.lines += line
            }
            if (late) r.bs()
        }
        m.scale = r.bd(); bd3(p3)
        m.th = r.bd(); m.arrow = r.bd(); r.bd()
        r.bs(); r.bs(); r.bs(); r.bs()
        m.hasText = r.b()
        if (m.hasText) {
            m.txt = t(); bd3(n3); ref()
            bd3(p3); m.tx = p3[0]; m.ty = p3[1]
            bd3(p3)
            val turn = r.bd()
            m.rot = if (kotlin.math.hypot(p3[0], p3[1]) > 1e-12) atan2(p3[1], p3[0]) else turn
            m.width = r.bd(); r.bd(); m.space = r.bd(); r.bs()
            m.tcol = cmcColor(); m.att = r.bs(); r.bs()
            cmcColor(); r.bd(); r.bl(); r.b(); r.b()
            r.bs(); r.b(); r.bd(); r.bd(); r.b()
            repeat(few(r.bl())) { r.bd() }
            r.b(); r.b()
        } else {
            m.hasBlock = r.b()
            if (m.hasBlock) {
                m.block = blockByHandle[ref()]?.name
                bd3(n3)
                bd3(p3); m.bx = p3[0]; m.by = p3[1]
                bd3(p3); m.bsx = p3[0]; m.bsy = p3[1]
                m.brot = r.bd(); m.bcol = cmcColor()
                repeat(16) { r.bd() }
            }
        }
        repeat(3) { bd3(p3) }
        r.b()
        if (late) { r.bs(); r.bs() }
        // Lo propio de la nota.
        ref(); r.bl()
        m.lineType = r.bs(); m.lcol = cmcColor().let { if (it == BYBLOCK) color else it }
        val lt = ref(); val lw = r.bl().toInt()
        m.lt = (if (lt == 0L) LT_BYBLOCK else ltByHandle[lt] ?: LT_BYBLOCK).let { if (it == LT_BYBLOCK) LineStyle.lt(style()) else it }
        m.lw = if (lw == -2) LineStyle.lw(style()) else lwCode(lw)
        m.landing = r.b(); m.dogleg = r.b(); m.mainDog = r.bd()
        ref(); m.mainArrow = r.bd()
        m.content = r.bs()
        if (m.lineType !in 0..2 || m.content !in 0..3 || !m.scale.isFinite()) throw DwgBad("nota")
        if (m.tcol == BYBLOCK) m.tcol = color
        if (m.bcol == BYBLOCK) m.bcol = color
        return mleadInto(bag, m, lay(), color, style(), ltScale)
    }

    private fun insert(c: Int, bag: Bag, lay: Int, col: Int, st: Int, lts: Double) {
        bd3(p3)
        var sx: Double; var sy: Double; val sz: Double
        if (ver >= Ver.R2000) when (r.bb()) {
            3 -> { sx = 1.0; sy = 1.0; sz = 1.0 }
            1 -> { sx = 1.0; sy = r.dd(1.0); sz = r.dd(1.0) }
            2 -> { sx = r.rd(); sy = sx; sz = sx }
            else -> { sx = r.rd(); sy = r.dd(sx); sz = r.dd(sx) }
        } else { val s = DoubleArray(3); bd3(s); sx = s[0]; sy = s[1]; sz = s[2] }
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
        if (blockRoom(bag, 1)) bag.inserts += RawInsert(def.name, xf, cols.coerceIn(1, 10_000), rows.coerceIn(1, 10_000), fin(colSp), fin(rowSp), sx, sy, lay, col, st, lts,
            insert3(bag, n3[0], n3[1], n3[2], p3[0], p3[1], p3[2], Math.toDegrees(rot), sz))
        if (hasAttr) for (k in children(aH, aO)) if (blockRoom(bag, 1)) bag.texts += aText[k]
    }

    /** Los vértices de la polilínea abierta, a [xs] y [bs]. [two]: 2D (con «bulge»). Sin vértices de control si hay de ajuste. */
    private fun vertices(two: Boolean) {
        val own = handle
        val list = children(vH, vO)
        xs.clear(); bs.clear(); zs.clear(); ws.clear()
        val pw = DArr()
        val want = if (two) VERTEX_2D else VERTEX_3D
        // Leer cada vértice abre otro objeto: lo de la polilínea ya se leyó.
        val f = IArr(); val px = DArr(); val pb = DArr(); val pz = DArr(0)
        for (k in list) {
            val i = vI.a[k]
            if (types[i] != want) continue
            open(offs.a[i])
            if (handle != vH.a[k]) continue
            entHead()
            val flags = r.rc()
            bd3(p3)
            var bulge = 0.0
            if (two) { val sw = r.bd(); val ew = if (sw >= 0) r.bd() else sw; bulge = r.bd(); pw.add(abs(sw)); pw.add(abs(ew)) }
            f.add(flags); px.add(fin(p3[0])); px.add(fin(p3[1])); pb.add(if (bulge.isFinite()) bulge else 0.0)
            if (acc3 != null) pz.add(p3[2])
        }
        handle = own
        var fit = false
        for (k in 0 until f.n) if (f.a[k] and 8 != 0) fit = true
        for (k in 0 until f.n) {
            if (fit && f.a[k] and 16 != 0) continue
            xs.add(px.a[2 * k]); xs.add(px.a[2 * k + 1]); bs.add(pb.a[k])
            if (two) { ws.add(pw.a[2 * k]); ws.add(pw.a[2 * k + 1]) }
            if (acc3 != null) zs.add(pz.a[k])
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

    /**
     * Sombreado (0.24.0): sus bordes, cada uno como un camino (x, y…, en el sistema del sombreado), y su relleno: sólido (también el
     * degradado) o las líneas de su patrón, a [hatchInto]. Si el patrón no se puede leer quedan los bordes, como antes.
     */
    private fun hatch(bag: Bag, lay: Int, col: Int, st: Int, lts: Double) {
        var gradient = false
        if (ver >= Ver.R2004) {
            gradient = r.bl() != 0L
            r.bl(); r.bd(); r.bd(); r.bl(); r.bd()
            val nc = r.bl()
            if (nc > 1000) throw DwgBad("degradado")
            repeat(nc.toInt()) { r.bd(); cmc() }
            t()
        }
        val elev = r.bd()
        bd3(n3)
        t(); val solidFill = r.b(); r.b()
        val np = r.bl()
        if (np > 100_000) throw DwgBad("contornos")
        val o = Xf.ocs(n3[0], n3[1], n3[2], elev)
        val q = DoubleArray(2); val m = DoubleArray(2)
        val loops = ArrayList<DoubleArray>()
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
            } else {
                val bulges = r.b(); val closed = r.b()
                val nv = r.bl()
                if (nv > 1_000_000) throw DwgBad("vértices")
                xs.clear(); bs.clear()
                repeat(nv.toInt()) { rd2(q); xs.add(fin(q[0])); xs.add(fin(q[1])); bs.add(if (bulges) r.bd().let { if (it.isFinite()) it else 0.0 } else 0.0) }
                // Los puntos con sus arcos, como [polyFrom], sin dibujarlos todavía.
                tmp.clear()
                val k = xs.n / 2
                if (k >= 2) {
                    tmp.add(xs.a[0]); tmp.add(xs.a[1])
                    for (s in 0 until (if (closed) k else k - 1)) { val j = (s + 1) % k; bulgeTo(xs.a[2 * s], xs.a[2 * s + 1], xs.a[2 * j], xs.a[2 * j + 1], bs.a[s]) }
                }
            }
            if (tmp.n >= 4) loops += tmp.a.copyOf(tmp.n)
            r.bl()
        }
        // El relleno: estilo, tipo de patrón y, si no es sólido, el patrón (ángulos en radianes en el DWG; en grados en [PatLine]).
        val solid = solidFill || gradient
        val pattern = ArrayList<PatLine>()
        if (!solidFill) try {
            r.bs(); r.bs(); r.bd(); r.bd(); r.b()
            val nl = r.bs()
            if (nl > 1000) throw DwgBad("patrón")
            repeat(nl) {
                val ang = r.bd(); val bx = r.bd(); val by = r.bd(); val ox = r.bd(); val oy = r.bd()
                val nd = r.bs()
                if (nd > 1000 || nd * 2L > r.remaining) throw DwgBad("patrón")
                val dashes = DoubleArray(nd) { r.bd() }
                pattern += PatLine(Math.toDegrees(ang), bx, by, ox, oy, dashes)
            }
            if (pattern.any { p -> !p.angle.isFinite() || !p.bx.isFinite() || !p.by.isFinite() || !p.ox.isFinite() || !p.oy.isFinite() || p.dashes.any { !it.isFinite() } })
                pattern.clear()
        } catch (e: DwgBad) { pattern.clear() }
        probe?.hatch(solid, pattern)
        hatchInto(bag, loops, solid, pattern, o, lay, col, st, lts)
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
            "LAYOUT" -> LAYOUT
            "IMAGEDEF" -> IMAGEDEF
            "SORTENTSTABLE" -> SORTENTS
            else -> if (c.entity) -t else 0
        }
    }

    private fun isEntity(c: Int) = c < 0 || (c != 0 && c !in NOT_ENTITIES)
    private fun handled(c: Int) = c in HANDLED || c in DIM_FIRST..DIM_LAST
    private fun quiet(c: Int) = c == ATTDEF || c == VIEWPORT

    private fun name(c: Int): String = when (c) {
        TEXT -> "TEXT"; ATTDEF -> "ATTDEF"; INSERT, MINSERT -> "INSERT"; POLYLINE_2D, POLYLINE_3D -> "POLYLINE"; ARC -> "ARC"; CIRCLE -> "CIRCLE"
        LINE -> "LINE"; in DIM_FIRST..DIM_LAST -> "DIMENSION"; POINT -> "POINT"; FACE3D -> "3DFACE"; POLYLINE_PFACE, POLYLINE_MESH -> "MALLA"
        SOLID -> "SOLID"; TRACE -> "TRACE"; 33 -> "SHAPE"; VIEWPORT -> "VIEWPORT"; ELLIPSE -> "ELLIPSE"; SPLINE -> "SPLINE"; 37 -> "REGION"
        38 -> "3DSOLID"; 39 -> "BODY"; RAY -> "RAY"; XLINE -> "XLINE"; 43 -> "OLEFRAME"; MTEXT -> "MTEXT"; LEADER -> "LEADER"; 46 -> "TOLERANCE"
        MLINE -> "MLINE"; 74 -> "OLE2FRAME"; LWPOLYLINE -> "LWPOLYLINE"; HATCH -> "HATCH"; TABLE -> "ACAD_TABLE"; PROXY -> "ACAD_PROXY_ENTITY"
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
        const val VERTEX_2D = 10; const val VERTEX_3D = 11; const val VERTEX_MESH = 12; const val VERTEX_PFACE = 13
        const val VERTEX_PFACE_FACE = 14; const val POLYLINE_2D = 15; const val POLYLINE_3D = 16
        const val ARC = 17; const val CIRCLE = 18; const val LINE = 19; const val DIM_FIRST = 20; const val DIM_LAST = 26
        const val POINT = 27; const val FACE3D = 28; const val POLYLINE_PFACE = 29; const val POLYLINE_MESH = 30
        const val SOLID = 31; const val TRACE = 32; const val VIEWPORT = 34
        const val ELLIPSE = 35; const val SPLINE = 36; const val RAY = 40; const val XLINE = 41; const val MTEXT = 44; const val LEADER = 45
        const val MLINE = 47; const val BLOCK_HEADER = 49; const val LAYER_CONTROL = 50; const val LAYER = 51; const val LTYPE_CONTROL = 56
        const val LTYPE = 57; const val LWPOLYLINE = 77; const val HATCH = 78
        /** La entidad «proxy» de número fijo (ACAD_PROXY_ENTITY): solo se ve su foto guardada. */
        const val PROXY = 498
        /** ACAD_TABLE (una clase): se dibuja como un bloque insertado. */
        const val TABLE = 1000
        /** Las presentaciones (LAYOUT), los estilos de cota y, por su clase, las imágenes de afuera y el orden de dibujo (0.27.0). */
        const val LAYOUT = 82; const val DIMSTYLE = 69; const val IMAGEDEF = 1001; const val SORTENTS = 1002
        /** Lo que puede ser el borde de una ventana de una hoja. */
        val CLIPPERS = setOf(CIRCLE, POLYLINE_2D, LWPOLYLINE, ELLIPSE, SPLINE)
        const val MAX_HANDLES = 1_000_000
        /** La foto guardada más grande que se lee (64 MB): más es un archivo dañado. */
        const val MAX_PHOTO = 64L shl 20
        /** Dueño «espacio modelo» en [ownerKey]. */
        const val MODEL = Long.MIN_VALUE
        /** Los tipos fijos que interesan: entidades, vértices y las tablas de capas, bloques y tipos de línea. */
        val FIXED = setOf(1, 2, 3, 7, 8, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36,
            37, 38, 39, 40, 41, 43, 44, 45, 46, 47, 49, 50, 51, 56, 57, DIMSTYLE, 74, 77, 78, LAYOUT, PROXY)
        /** Lo que no es una entidad dibujable por sí sola: tablas y vértices o atributos (van con su dueño). */
        val NOT_ENTITIES = setOf(LAYER, BLOCK_HEADER, LAYER_CONTROL, LTYPE_CONTROL, LTYPE, VERTEX_2D, VERTEX_3D, VERTEX_MESH, VERTEX_PFACE,
            VERTEX_PFACE_FACE, ATTRIB, LAYOUT, DIMSTYLE, IMAGEDEF, SORTENTS)
        val HANDLED = setOf(TEXT, INSERT, MINSERT, POLYLINE_2D, POLYLINE_3D, ARC, CIRCLE, LINE, POINT, FACE3D, SOLID, TRACE, ELLIPSE, SPLINE, MTEXT,
            LEADER, LWPOLYLINE, HATCH, TABLE, RAY, XLINE, MLINE, POLYLINE_PFACE, POLYLINE_MESH)
    }
}
