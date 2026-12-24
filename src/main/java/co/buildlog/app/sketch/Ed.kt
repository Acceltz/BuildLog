package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanClip
import co.buildlog.app.sketch.dxfin.PlanPlace
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.*

/** Cómo se mueve la vista: sin mapa, la escala del editor; sobre el mapa, la cámara del mapa. */
interface Port {
    fun pan(dx: Float, dy: Float)
    fun zoom(z: Float, fx: Float, fy: Float)
    /** Muestra todo [b] (m); nulo: no hay nada dibujado. */
    fun fit(b: Box?)
    /** Lleva el mapa a esa latitud y longitud (sin mapa no hace nada). */
    fun goTo(lat: Double, lon: Double) {}
    /**
     * Gira e inclina la vista (etapa 7, cubo de vista): [bearing] grados (hacia dónde mira la parte de arriba de la pantalla, desde el
     * norte, en el sentido del reloj) y [pitch] grados de inclinación (0 = desde arriba; hasta [Ed.MAX_PITCH]).
     */
    fun orient(bearing: Double, pitch: Double) {}
    /** Un paso de dos dedos ([Pinch]): acercar alrededor de [Pinch.pivot] y después correr [Pinch.pan]. */
    fun pinch(p: Pinch) {
        if (p.zoom != 1f) zoom(p.zoom, p.pivot.x, p.pivot.y)
        if (p.pan != Offset.Zero) pan(p.pan.x, p.pan.y)
    }
}

/*
 * Cómo se mueve el dibujo (tarea 1.4). Antes: un dedo siempre dibujaba (mover pedía dos dedos), el mapa saltaba solo a tu
 * ubicación cuando llegaba el GPS si no lo habías movido, y el área del dibujo cambiaba de alto con la barra de ayuda (el mapa se
 * corría). Ahora:
 *  - «Mover» (sin herramienta): un dedo mueve el mapa; un toque escoge; lo escogido solo se mueve desde sus círculos (los
 *    blancos mueven cada punto o esquina, el azul con flechas lo mueve entero), así nada se corre sin querer.
 *  - Dibujando: un dedo pone puntos; dos dedos mueven y acercan; «Mover el mapa» ([hand]) deja mover con un dedo sin perder
 *    los puntos ya tocados.
 *  - La vista solo cambia por los dedos o por un botón ([Port]); nunca sola.
 */

/**
 * Estado del editor de esquemas: el esquema, deshacer y rehacer, la herramienta, lo que se está dibujando, lo escogido y
 * la vista. Los toques llegan a [down], [move] y [up]; dos dedos mueven la vista con [port].
 */
class Ed(first: Sketch) {
    var sk by mutableStateOf(first); private set
    private val undoStack = ArrayList<Sketch>()
    private val redoStack = ArrayList<Sketch>()
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    /** Herramienta: nula = «Escoger» (tocar para escoger y arrastrar para mover). */
    var tool by mutableStateOf<Kind?>(null); private set
    /** Medidas del elemento predefinido que se va a dibujar (las de la ventana de «Agregar»). */
    var template by mutableStateOf<El?>(null); private set
    /** Puntos ya tocados del elemento que se está dibujando. */
    var draft by mutableStateOf<List<P>>(emptyList()); private set
    /** Dónde está el dedo mientras se pone un punto (se ve antes de soltar). */
    var finger by mutableStateOf<P?>(null); private set
    /** El punto de otro elemento al que se pegó el dedo (se marca con un círculo). */
    var snapped by mutableStateOf<P?>(null); private set
    var sel by mutableStateOf<Long?>(null)
    /** El esquema mientras se arrastra algo (al soltar se guarda en el historial). */
    var live by mutableStateOf<Sketch?>(null); private set
    var moveAll by mutableStateOf(false)
    /** Dibujando: un dedo mueve el mapa en vez de poner puntos (los puntos ya tocados se conservan). */
    var hand by mutableStateOf(false)
    /** Un sitio buscado con «Ir a…» (cruz roja), en metros del dibujo; nulo = ninguno. */
    var mark by mutableStateOf<P?>(null)
    /** Lo que tapa la barra de ayuda arriba del dibujo (px): el centro «visible» queda más abajo. */
    var topInset = 0f
    /** Imán: los puntos se pegan a la cuadrícula. */
    var snap by mutableStateOf(!first.geo)
    /** Se está poniendo un dibujo sin mapa sobre el mapa («Poner aquí»). */
    var placing by mutableStateOf(false)
    /** Punto o texto tocado que espera su nombre o su texto (ventana). */
    var ask by mutableStateOf<El?>(null)
    var view by mutableStateOf(View2D.local(P(0.0, 0.0), 10.0, 1, 1))
    /** Giro y la inclinación de la vista ahora (los pone la vista: [LocalPort] o el mapa); los muestra el cubo de vista. */
    var bearing by mutableStateOf(0.0)
    var pitch by mutableStateOf(0.0)
    /**
     * «Solo ver» (0.23): un dedo solo mueve la vista y un toque no escoge nada (ni se arrastra lo dibujado); con [picker] (Medir) el
     * toque entrega el punto. [tapped]: un toque en el plano sin [picker], con el punto tocado en el sistema del esquema (dos
     * seguidos salen de «Pantalla completa»; uno, en un plano LandXML, dice qué se tocó: 0.25.0).
     */
    var viewOnly by mutableStateOf(false)
    var tapped: ((P) -> Unit)? = null

    // ---------- etapa 7: escoger varios, comandos, capas y ayudas ----------
    /** «Escoger varios»: cada toque agrega o quita; los comandos de «Editar» toman [picked] (o, si está vacío, [sel]). */
    var many by mutableStateOf(false)
    /** «Escoger varios» arrastrando (0.19.0): las esquinas de la ventana en la pantalla mientras se arrastra; nulas si no. */
    var winA by mutableStateOf<Offset?>(null)
    var winB by mutableStateOf<Offset?>(null)
    var picked by mutableStateOf<Set<Long>>(emptySet())
    /** Lo provisional de un comando (los puntos ya tocados), en punteado. */
    var ghost by mutableStateOf<List<P>>(emptyList())
    /** Resultado de «Medir» (tarjeta arriba del dibujo); nulo = ninguno. */
    var result by mutableStateOf<String?>(null)
    /** Lo nuevo va en esta capa, con este color, tipo y grosor de línea ("" y 0 = los de su tipo). */
    var curLayer by mutableStateOf("")
    var curColor by mutableStateOf(0)
    var curLt by mutableStateOf("")
    var curLw by mutableStateOf(0.0)
    /** Ayudas al dibujar: imán a objetos (puntas, mitades, centros), orto (90°) y polar (cada 15°). */
    var osnap by mutableStateOf(true)
    /** Los imanes a objetos puestos (0.19.0, como los de AutoCAD: [Snap]) y a qué se pegó el punto ahora (para su marca). */
    var snaps: Set<Snap> = Snap.DEFAULT
    var snapMode by mutableStateOf<Snap?>(null); private set
    /** Imán al plano de fondo: agrega a [SnapGeo] las líneas del plano cerca del punto (radio en m); lo pone el editor. */
    var planSnap: ((P, Double, SnapGeo) -> Unit)? = null
    /**
     * Cursor separado del dedo (0.19.0, pedido del usuario: «guiar el cursor no exactamente sobre el punto»): el punto va [AIM_DP]
     * arriba del dedo, que así no lo tapa; se suelta para ponerlo. [fingerPx]: dónde está el dedo (para la línea que los une).
     */
    var aim by mutableStateOf(false)
    var fingerPx by mutableStateOf<Offset?>(null); private set
    var ortho by mutableStateOf(false)
    var polar by mutableStateOf(false)
    /** Los toques de [picker] se pegan como al dibujar (comandos de «Editar» y «Medir»; no al ubicar un plano). */
    var pickSnap = false
    /** El punto desde el que se mide orto o polar en un comando (el punto base de «Mover», por ejemplo). */
    var pickBase: P? = null
    /** Forma de la polilínea: libre (punto por punto), rectángulo por dos esquinas o polígono regular de [sides] lados. */
    enum class Shape { FREE, RECT2, POLYGON }
    var shape by mutableStateOf(Shape.FREE); private set
    var sides by mutableStateOf(6)
    /** Cotas seguidas («Marcación»): continua (cada una desde la anterior) o desde una línea base (todas desde el primer punto). */
    enum class Chain { NONE, CONT, BASE }
    var chain by mutableStateOf(Chain.NONE); private set
    var size = IntSize.Zero; private set
    /** Píxeles por dp. */
    var dp = 1f
    val localPort: Port = LocalPort()
    var port: Port = localPort
    /** Las últimas medidas de cada tipo (la próxima calzada sale igual a la anterior). */
    private val last = mutableMapOf<Kind, El>()

    companion object {
        /** Copias nuevas que puede hacer un comando de una vez (matriz): más congela el teléfono (auditoría 2026-12-14, hallazgo 13). */
        const val MAX_COPIES = 10_000
        /** Cuánto más arriba del dedo va el cursor separado (dp). */
        const val AIM_DP = 72f
        /** Radio (dp) de lo que toma el dedo en un círculo de lo escogido: un blanco de 48 dp (se dibuja más chico). */
        const val GRIP = 24f
        /** Lado más chico (m) que queda al arrastrar la esquina de un rectángulo. */
        const val MIN_SIDE = 0.01
        /** Lo más que se inclina la vista (como el mapa). */
        const val MAX_PITCH = 60.0
    }

    /** Lo que se ve: el esquema, el que se arrastra o el que se está poniendo sobre el mapa. */
    val shown: Sketch get() = live ?: if (placing) placed() else sk

    /** Lo dibujado de [sk], con sus textos acomodados una sola vez por esquema ([SketchPrims]). */
    private var drawnCache: SketchPrims? = null
    private fun drawn(): SketchPrims = drawnCache?.takeIf { it.sk === sk } ?: SketchPrims(sk).also { drawnCache = it }
    /** Cuánto se corrió todo con «Mover todo» mientras se arrastra (nulo si se arrastra otra cosa). */
    private var liveShift: P? = null

    /**
     * Lo que se dibuja de [shown], sin acomodar otra vez todos los textos en cada cuadro de un arrastre (con miles de elementos
     * se volvía lento): todo corrido, o los elementos que no cambiaron como estaban ([SketchPrims]).
     */
    fun prims(): List<Prim> {
        val l = live
        val d = drawn()
        return when {
            l != null -> liveShift?.let { d.moved(it) } ?: d.with(l)
            placing -> placeShift()?.let { d.moved(it) } ?: d.all
            else -> d.all
        }
    }
    val showMap get() = sk.geo || placing
    fun selected(): El? = shown.els.firstOrNull { it.id == sel }

    // ---------- historial ----------
    fun commit(n: Sketch) {
        undoStack.add(sk)
        if (undoStack.size > 100) undoStack.removeAt(0)
        redoStack.clear()
        sk = n.copy(updated = System.currentTimeMillis())
        flags()
    }

    /** Cambia el esquema sin pasar por el historial: datos que pone la app sola (el número del plano al abrirlo). */
    fun quiet(n: Sketch) { sk = n }

    /**
     * Después de emitir (etapa 2): el esquema emitido y el historial vacío. Deshacer no cruza una emisión: volvería a un
     * esquema que no sabe que ya se emitió (la copia congelada sí existe y el número no se repite, pero se perdería la fila).
     */
    fun reset(n: Sketch) { undoStack.clear(); redoStack.clear(); sk = n; live = null; flags() }

    /** Deshacer: mientras se dibuja, quita el último punto tocado. */
    fun undo() {
        if (draft.isNotEmpty()) { draft = draft.dropLast(1); return }
        val p = undoStack.removeLastOrNull() ?: return
        redoStack.add(sk); sk = looks(p); fix(); flags()
    }

    fun redo() {
        val n = redoStack.removeLastOrNull() ?: return
        undoStack.add(sk); sk = looks(n); fix(); flags()
    }

    /** [n] con el plano de fondo como se ve ahora: apagar capas, la opacidad y contra qué se compara no son del historial ([planLook]). */
    private fun looks(n: Sketch): Sketch {
        val now = sk.base ?: return n; val b = n.base?.takeIf { it.file == now.file } ?: return n
        return n.copy(base = b.copy(vis = now.vis, lock = now.lock, freeze = now.freeze, alpha = now.alpha, built = now.built))
    }

    private fun fix() {
        if (sk.els.none { it.id == sel }) sel = null
        if (picked.isNotEmpty()) picked = picked.filter { id -> sk.els.any { it.id == id } }.toSet()
        live = null
    }
    private fun flags() { canUndo = undoStack.isNotEmpty(); canRedo = redoStack.isNotEmpty() }

    // ---------- herramientas ----------
    /** Elige herramienta ([t]: las medidas que se pusieron en la ventana de «Agregar»). */
    fun pick(k: Kind?, t: El? = null) {
        if (k != null && picker != null) stopPick()
        tool = k; template = t; draft = emptyList(); finger = null; snapped = null; sel = null; moveAll = false; hand = false
        shape = Shape.FREE; chain = Chain.NONE; many = false; picked = emptySet()
    }

    /** Cotas seguidas: continua o desde una línea base. */
    fun pickChain(c: Chain) { pick(Kind.DIM); chain = c }

    /** Polilínea con forma: rectángulo por dos esquinas o polígono (centro y un vértice). */
    fun pickShape(s: Shape) { pick(Kind.PLINE); shape = s }

    /** Cambia las medidas de lo que se está dibujando sin perder los puntos ya tocados. */
    fun retemplate(t: El) { if (tool == t.kind) template = t else pick(t.kind, t) }

    /** Vuelve a «Escoger» sin dibujar nada. */
    fun cancel() { pick(null) }

    /** Qué hizo «Atrás»: [DONE] soltó algo sin perder nada; [FINISHED] terminó el trazo; [ASK] hay que preguntar antes de descartarlo. */
    enum class Back { DONE, FINISHED, ASK }

    /**
     * «Atrás» (el botón o el gesto). Antes descartaba el trazo a medio dibujar sin preguntar (hallazgo P5 del agente caótico):
     * ahora, si el trazo ya tiene los puntos mínimos, lo termina como «Listo»; si no, pide preguntar ([Back.ASK]) y no toca nada.
     */
    fun back(): Back {
        if (placing) { placing = false; return Back.DONE }
        if (tool != null && draft.isNotEmpty()) {
            if (!canFinish) return Back.ASK
            finish(); hand = false
            return Back.FINISHED
        }
        cancel()
        return Back.DONE
    }

    /** Alto de letra que se lee bien con el acercamiento de ahora (≈ 14 dp). */
    fun defaultH(): Double = Geom.niceFine(14 * dp / view.ppm).coerceIn(0.05, 500.0)

    /** Las unidades que se muestran en este esquema. */
    val unit get() = LenUnit.of(sk.units)

    /** Medidas iniciales de un elemento nuevo: las del último de su tipo, o las de fábrica; las cotas, en las unidades de ahora. */
    fun defaults(k: Kind): El = defaultsOf(k).let { if (dimKind(k)) it.copy(u = sk.units) else it }
        .let { if (solid3d && Solids.takes(it.kind)) it.copy(solid = true) else it }

    /** Los bloques nuevos van en 3D («Bloques › En 3D», 0.19.0); se puede cambiar en cada uno. */
    var solid3d by mutableStateOf(false)

    /**
     * Cambia las unidades del esquema y, con [dims], también las de las cotas que ya están (si no, quedan como se hicieron), en un
     * solo paso de deshacer.
     */
    fun setUnits(u: LenUnit, dims: Boolean) {
        if (u.key == sk.units && !dims) return
        commit(sk.copy(units = u.key, els = if (!dims) sk.els else sk.els.map { if (dimKind(it.kind) && it.u != u.key) it.copy(u = u.key) else it }))
    }

    private fun defaultsOf(k: Kind): El {
        val name = if (k == Kind.TEXT || k == Kind.LINE || k == Kind.DIM) "" else sk.nextName(k)
        // Las medidas del último, no su capa, color, tipo ni grosor: esos los pone lo escogido para lo nuevo (auditoría 2026-12-14,
        // hallazgo 12: después de volver a «Por capa» lo siguiente seguía saliendo rojo). Tampoco la cota medida de un punto: es de ese.
        last[k]?.let { return it.copy(id = 0, pts = emptyList(), name = name, ks = null, lv = if (k == Kind.POINT) null else it.lv, layer = "", color = 0, lt = "", lw = 0.0) }
        val base = El(0, k, emptyList(), name = name, h = defaultH())
        // Etapa 7: las medidas guardadas en la biblioteca (Inicio › Bloques), si las hay; si no, las de la app.
        library(k)?.let { return it.copy(id = 0, pts = emptyList(), name = name, h = base.h, ks = null) }
        return Blocks.factory(k, base)
    }

    /** Medidas de fábrica guardadas en la biblioteca de bloques (las pone la pantalla del editor); nulas = las de la app. */
    var library: (Kind) -> El? = { null }

    private fun newEl(k: Kind, pts: List<P>): El {
        val t = template?.takeIf { it.kind == k } ?: defaults(k)
        // Varias zapatas (o columnas…) seguidas con las mismas medidas: cada una con su número.
        val name = if (k.structural && sk.els.any { it.kind == k && it.name == t.name }) sk.nextName(k) else t.name
        // 2D o 3D: lo que diga «Bloques › Poner en 3D» al ponerlo (0.19.0).
        val e = t.copy(id = sk.nextId(), pts = pts, name = name, solid = Solids.takes(k) && solid3d)
        // Etapa 7: con capa, color, tipo o grosor escogidos para lo nuevo.
        return if (curLayer.isEmpty() && curColor == 0 && curLt.isEmpty() && curLw == 0.0) e
            else e.copy(layer = curLayer, color = curColor, lt = curLt, lw = curLw)
    }

    fun add(e: El, keepTool: Boolean) {
        commit(sk.copy(els = sk.els + e))
        last[e.kind] = e
        draft = emptyList(); finger = null
        // La abscisa escrita al agregar es de este elemento, no de los siguientes.
        if (template?.ks != null) template = template?.copy(ks = null)
        if (!keepTool) { tool = null; template = null; sel = e.id }
    }

    /** Pone el punto [p] según la herramienta. */
    private fun place(p: P) {
        val k = tool ?: return
        when {
            k == Kind.PLINE && shape != Shape.FREE -> if (draft.isEmpty()) draft = listOf(p) else {
                shaped(draft[0], p)?.let { add(newEl(k, it).copy(closed = true), keepTool = true) }
                draft = emptyList()
            }
            k.three -> { draft = draft + p; if (draft.size >= 3) add(newEl(k, draft.take(3)), keepTool = true) }
            k == Kind.COORD -> add(newEl(k, listOf(p)), keepTool = true)
            k.two -> if (draft.isEmpty()) draft = listOf(p) else {
                val a = draft[0]
                if ((p - a).len() > 1e-6) add(newEl(k, listOf(a, p)), keepTool = true)
                draft = when {
                    k == Kind.DIM && chain == Chain.CONT -> listOf(p)
                    k == Kind.DIM && chain == Chain.BASE -> listOf(a)
                    else -> emptyList()
                }
            }
            k.multi -> draft = draft + p
            k == Kind.RECT -> add(newEl(k, listOf(p)), keepTool = false)
            k.structural -> add(newEl(k, listOf(p)), keepTool = true) // se ponen varias seguidas
            k == Kind.INSERT -> add(newEl(k, listOf(p)), keepTool = true) // un bloque propio: varios seguidos
            else -> ask = newEl(k, listOf(p)) // punto o texto: falta el nombre o el texto
        }
    }

    /** Pone un punto sin tocar la pantalla (p. ej. «Donde estoy»). */
    fun placeAt(p: P) = place(p)

    /** Rectángulo (derecho en la pantalla) o polígono de [a] a [b]; nulo si no tiene tamaño. */
    private fun shaped(a: P, b: P): List<P>? {
        if ((b - a).len() < 1e-6) return null
        return when (shape) {
            Shape.RECT2 -> {
                val t = Math.toRadians(bearing)
                val right = P(cos(t), -sin(t)); val up = P(sin(t), cos(t))
                val x = (b - a).dot(right); val y = (b - a).dot(up)
                if (abs(x) < 1e-6 || abs(y) < 1e-6) null else listOf(a, a + right * x, b, a + up * y)
            }
            Shape.POLYGON -> Draw2.polygon(a, b, sides)
            Shape.FREE -> null
        }
    }

    /**
     * «Listo»: termina el eje, la calzada, el andén o la polilínea (con dos puntos o más; la nube, con tres). [close]: la polilínea
     * queda cerrada. El texto con flecha pide su texto.
     */
    fun finish(close: Boolean = false) {
        val k = tool ?: return
        var pts = Geom.clean(draft)
        // Cerrar tocando el primer punto (el imán lo pega encima) dejaba el primer vértice repetido al final: Paralela fallaba y
        // Descomponer hacía una línea de largo cero (auditoría 2026-12-14, hallazgo 15).
        if ((close || k == Kind.CLOUD) && pts.size > 3 && (pts.last() - pts.first()).len() <= 1e-9) pts = pts.dropLast(1)
        if (!k.multi || pts.size < minPts(k)) return
        when (k) {
            Kind.LEADER -> { ask = newEl(k, pts); draft = emptyList(); finger = null }
            Kind.PLINE -> add(newEl(k, pts).copy(closed = close && pts.size >= 3), keepTool = true)
            Kind.CLOUD -> add(newEl(k, pts), keepTool = true)
            else -> add(newEl(k, pts), keepTool = false)
        }
    }

    private fun minPts(k: Kind) = if (k == Kind.CLOUD) 3 else 2

    /** Puede terminar el elemento que se está dibujando. */
    val canFinish get() = tool?.let { it.multi && Geom.clean(draft).size >= minPts(it) } == true

    // ---------- etapa 7: «Editar» sobre lo escogido ----------
    /** Lo que toman los comandos: los escogidos con «Escoger varios» o, si no hay, el escogido. */
    fun targets(): Set<Long> = picked.ifEmpty { setOfNotNull(sel) }
    fun targetEls(): List<El> { val t = targets(); return sk.els.filter { it.id in t } }

    /** «Todo»: escoge todo lo que no está en capas bloqueadas u ocultas. */
    fun selectAll() { sel = null; many = true; picked = sk.els.filterNot { Shapes.locked(it, sk) }.map { it.id }.toSet() }
    fun clearPick() { many = false; picked = emptySet(); winA = null; winB = null }

    /**
     * Escoge con la ventana de la pantalla [a]-[b] (se suma a lo ya escogido): de izquierda a derecha, lo que queda entero adentro; de
     * derecha a izquierda, también lo que la toca. Devuelve cuántos se sumaron.
     */
    fun pickWindow(a: Offset, b: Offset): Int {
        val q = listOf(view.world(a.x, a.y), view.world(b.x, a.y), view.world(b.x, b.y), view.world(a.x, b.y))
        if (q.any { !it.x.isFinite() || !it.y.isFinite() }) return 0
        val ids = Window.pick(sk.els.filterNot { Shapes.locked(it, sk) }, q, crossing = b.x < a.x) { Shapes.of(it) }
        val before = picked.size
        sel = null; many = true; picked = picked + ids
        return picked.size - before
    }

    /** Cambia lo escogido con [f] (un solo paso de «Deshacer»). */
    fun editTargets(f: (El) -> El) {
        val t = targets()
        if (t.isEmpty()) return
        commit(sk.copy(els = sk.els.map { if (it.id in t) f(it) else it }))
    }

    /**
     * Escala [f] veces alrededor de [c] lo escogido y, con [plan], también el plano de fondo (0.19.0, «escalar con referencia»: una
     * cota del plano recibido da la medida real), en un solo paso de deshacer. El recorte del plano va en sus coordenadas: no cambia.
     */
    fun scaleWith(c: P, f: Double, plan: Boolean) {
        if (!(f > 0) || !f.isFinite()) return
        val t = targets()
        val b = sk.base
        val nb = if (plan && b != null) b.copy(fit = Fit(b.fit.p0, P(c.x + f * (b.fit.w0.x - c.x), c.y + f * (b.fit.w0.y - c.y)), b.fit.ar * f, b.fit.ai * f)) else b
        if (t.isEmpty() && nb == b) return
        commit(sk.copy(els = sk.els.map { if (it.id in t) EditOps.scale(it, c, f) else it }, base = nb))
    }

    /**
     * «Crear bloque» (0.19.0): lo escogido pasa a ser un bloque [name] con el punto base [base], puesto donde estaba (un solo paso de
     * deshacer). Devuelve el bloque (para guardarlo en la biblioteca) o nulo si no había nada.
     */
    fun makeBlock(name: String, base: P): El? {
        val t = targets()
        val els = sk.els.filter { it.id in t }
        if (els.isEmpty()) return null
        val b = Inserts.make(name, els, base).copy(id = sk.nextId(), layer = curLayer)
        val still = allFixed()
        commit(sk.copy(els = sk.els.filterNot { it.id in t } + b)); fix(listOf(b.id), still)
        sel = b.id; many = false; picked = emptySet()
        return b
    }

    fun deleteTargets() {
        val t = targets()
        if (t.isEmpty()) return
        commit(sk.copy(els = sk.els.filterNot { it.id in t }))
        sel = null; picked = emptySet()
    }

    /** Los nombres que se numeran solos (la copia de «Zapata Z-1» sale «Z-2»). */
    private fun renames(k: Kind) = k != Kind.TEXT && k != Kind.LINE && k != Kind.DIM && k.ordinal <= Kind.PIT.ordinal

    /** Todo lo escogido ya estaba antes de abrir el plano: lo que sale de ahí (copias, piezas, un bloque) tampoco se mueve con él. */
    private fun allFixed(): Boolean = fixedNow().let { f -> f.isNotEmpty() && targets().let { t -> t.isNotEmpty() && f.containsAll(t) } }
    /** Un número se puede volver a usar: lo nuevo queda fijo o no por lo que es, no por el de antes. */
    private fun fix(ids: List<Long>, still: Boolean) { sk.base?.let { fixed[it.file] = if (still) fixedNow() + ids else fixedNow() - ids.toSet() } }

    /** [base] con [made] agregados (ids nuevos y nombres numerados), y lo nuevo queda escogido. */
    private fun commitMade(base: Sketch, made: List<El>) {
        if (made.isEmpty()) return
        val still = allFixed()
        // Ids y números contados una vez, y una sola lista: antes cada copia recorría y copiaba todo el dibujo (una matriz de 100 × 100
        // congelaba la app; auditoría 2026-12-14, hallazgo 13).
        var id = base.nextId()
        val next = HashMap<Kind, Int>()
        val out = ArrayList<El>(base.els.size + made.size).apply { addAll(base.els) }
        val ids = ArrayList<Long>(made.size)
        for (m in made) {
            val name = if (renames(m.kind) && m.name.isNotBlank()) {
                val n = (next[m.kind] ?: base.lastNumber(m.kind)) + 1
                next[m.kind] = n
                base.numbered(m.kind, n)
            } else m.name
            val e = m.copy(id = id++, name = name)
            out += e; ids += e.id
        }
        commit(base.copy(els = out)); fix(ids, still)
        if (ids.size == 1) { sel = ids[0]; picked = emptySet(); many = false } else { sel = null; picked = ids.toSet(); many = true }
    }

    /** Agrega copias hechas afuera (reflejar dejando el original) y las deja escogidas. */
    fun addCopies(made: List<El>) = commitMade(sk, made)

    /** «Copiar»: lo escogido corrido [d]. */
    fun copyTargets(d: P) = commitMade(sk, targetEls().map { it.moved(d) })

    /** «Matriz»: [rows] × [cols] copias cada [dx], [dy] m. */
    fun arrayTargets(rows: Int, cols: Int, dx: Double, dy: Double) = commitMade(sk, targetEls().flatMap { EditOps.array(it, rows, cols, dx, dy, 0) })

    /** «Paralela» de lo escogido a [d] m del lado de [side]; falso si no se pudo. */
    fun offsetTargets(d: Double, side: P): Boolean {
        val made = targetEls().mapNotNull { EditOps.offset(it, d, side, 0) }
        commitMade(sk, made)
        return made.isNotEmpty()
    }

    /** «Descomponer»: cada escogido en piezas sueltas; falso si no había nada que descomponer. */
    fun explodeTargets(): Boolean {
        val t = targetEls().filter { EditOps.canExplode(it.kind) }
        if (t.isEmpty()) return false
        val ids = t.map { it.id }.toSet()
        commitMade(sk.copy(els = sk.els.filterNot { it.id in ids }), t.flatMap { EditOps.explode(it, 0) })
        return true
    }

    /** Las capas del plano: las que usa el dibujo y las propias (con lo cambiado). */
    fun layerNames(): List<String> = (Shapes.all(sk).map { it.layer.name } + sk.layers.map { it.name } + listOfNotNull(curLayer.ifBlank { null })).distinct()

    /** La capa [name] como está (la de fábrica si no se ha cambiado). */
    fun layer(name: String): SkLayer = sk.layers.firstOrNull { it.name == name }
        ?: Layers.KNOWN.firstOrNull { it.name == name }?.let { SkLayer(it.name, it.aci, if (it.ltype == Layers.CONTINUOUS) "" else it.ltype) }
        ?: SkLayer(name)

    /** Cambia una capa (ver, bloquear, color, tipo de línea): un paso de «Deshacer». */
    fun setLayer(l: SkLayer) {
        val rest = sk.layers.filterNot { it.name == l.name }
        commit(sk.copy(layers = rest + l))
    }

    /** Cambia varias capas de una vez («Aislar», «Ver todas»). */
    fun setLayers(ls: List<SkLayer>) { if (ls != sk.layers) commit(sk.copy(layers = ls)) }

    fun deleteSel() {
        val id = sel ?: return
        commit(sk.copy(els = sk.els.filterNot { it.id == id }))
        sel = null
    }

    fun update(e: El) {
        commit(sk.copy(els = sk.els.map { if (it.id == e.id) e else it }))
        last[e.kind] = e
    }

    /** Lo dibujado con el centro en el centro de la pantalla (mientras se pone sobre el mapa). */
    private fun placed(): Sketch {
        val d = placeShift() ?: return sk.copy(geo = true)
        return sk.copy(geo = true, els = sk.els.map { it.moved(d) }, base = baseMoved(d))
    }
    private fun placeShift(): P? = Shapes.box(drawn().all)?.let { center() - it.center }

    /** El centro de lo que se ve (debajo de la barra de ayuda). */
    fun center(): P = view.world(size.width / 2f, (topInset + size.height) / 2f)

    /** «Poner aquí»: el dibujo queda sobre el mapa, donde se ve ahora. */
    fun placeHere() { val p = placed(); placing = false; commit(p) }

    /**
     * Quita el mapa: el dibujo pasa a metros locales, con la esquina de abajo a la izquierda cerca de (0, 0) (redondeada a
     * 10 m), para que los números no sean de millones.
     */
    fun toLocal() {
        val b = Shapes.box(Shapes.all(sk))
        val d = if (b == null) P(0.0, 0.0) else P(-floor(b.x0 / 10) * 10, -floor(b.y0 / 10) * 10)
        commit(sk.copy(geo = false, els = sk.els.map { it.moved(d) }, base = baseMoved(d)))
        snap = true
    }

    /**
     * El plano de fondo corrido [d] junto con el dibujo: si no, el «DXF para devolver sobre el plano» y «Ver todo» lo dejaban donde
     * estaba (auditoría 2026-12-14, hallazgo 8).
     */
    private fun baseMoved(d: P) = sk.base?.let { it.copy(fit = it.fit.copy(w0 = it.fit.w0 + d)) }

    /** Cambia el sistema de coordenadas: los puntos se recalculan (quedan en el mismo sitio del mapa). */
    fun setCrs(epsg: Int) {
        val to = Proj.byEpsg(epsg)
        val from = sk.crs
        if (from == to) return
        if (!sk.geo) { commit(sk.copy(epsg = to.epsg)); return }
        commit(sk.copy(epsg = to.epsg, els = sk.els.map { e ->
            e.copy(pts = e.pts.map { q -> Proj.convert(from, to, q.x, q.y).let { P(it[0], it[1]) } })
        }, base = sk.base?.let { refit(it, from, to) }))
    }

    // ---------- plano de fondo (tarea 1.9) ----------
    /** Si no es nulo, un toque (sin herramienta) no escoge: entrega el punto tocado. Para ubicar el plano con dos puntos. */
    var picker by mutableStateOf<((P) -> Unit)?>(null)
    /** La frase de arriba mientras [picker] espera un toque. */
    var pickText by mutableStateOf("")
    /** «Cancelar» mientras [picker] espera un toque. */
    var pickCancel: (() -> Unit)? = null
    /** «Listo» y «Quitar punto» mientras [picker] junta varios puntos (recortar el plano); nulos si no van. Se ponen antes que [picker]. */
    var pickDone: (() -> Unit)? = null
    var pickUndo: (() -> Unit)? = null
    var pickCanDone by mutableStateOf(false)

    /** Deja todo lo de un comando de toques como al principio: el punto base, el imán, la guía y los botones. */
    fun endPick() {
        picker = null; pickDone = null; pickUndo = null; pickCancel = null
        pickSnap = false; pickBase = null; ghost = emptyList(); pickCanDone = false
    }

    /**
     * Termina el comando de toques que esté en curso (con su «Cancelar») antes de empezar otro o de escoger una herramienta: si no,
     * el punto base, el imán y «Listo» del anterior seguían vivos (auditoría 2026-12-14, hallazgo 9).
     */
    fun stopPick() { val c = pickCancel; endPick(); c?.invoke(); endPick() }

    /** Al abrir el mapa, mirar aquí primero (el plano que se acaba de abrir); se usa una vez. */
    var fitFirst: Box? = null

    /** La caja del plano de fondo en el sistema del esquema; nula sin plano (o sin su caja). */
    fun planBox(): Box? {
        val b = sk.base ?: return null
        // Con recorte, la caja es la del recorte (lo demás no se ve).
        val q = b.clip?.pts?.let { c -> listOf(c.minOf { it.x }, c.minOf { it.y }, c.maxOf { it.x }, c.maxOf { it.y }) }
            ?: b.box?.takeIf { it.size == 4 } ?: return null
        val cs = listOf(P(q[0], q[1]), P(q[2], q[1]), P(q[0], q[3]), P(q[2], q[3])).map { b.fit.map(it) }
        return Box(cs.minOf { it.x }, cs.minOf { it.y }, cs.maxOf { it.x }, cs.maxOf { it.y })
    }

    /** Lo dibujado y el plano de fondo («Ver todo»). */
    fun allBox(): Box? = listOfNotNull(Shapes.box(Shapes.all(sk)), planBox()).reduceOrNull { a, c -> a.union(c) }

    /**
     * Pone el plano [b] de fondo. [b].fit lleva el plano al sistema [sketchEpsg]: el esquema pasa a ese sistema y lo que ya tenía se
     * convierte sin moverse del mapa. [same]: es el mismo plano u otra versión en el mismo sitio; lo dibujado encima sigue siendo suyo.
     */
    fun attachPlan(b: PlanBase, sketchEpsg: Int = if (b.epsg != 0) b.epsg else sk.epsg, same: Boolean = false) {
        val from = sk.crs
        val to = Proj.byEpsg(sketchEpsg)
        val els = if (sk.geo && from != to) sk.els.map { e -> e.copy(pts = e.pts.map { q -> Proj.convert(from, to, q.x, q.y).let { P(it[0], it[1]) } }) }
        else sk.els
        fixed[b.file] = if (same) fixedNow() else sk.els.map { it.id }.toSet()
        commit(sk.copy(geo = true, epsg = to.epsg, els = els, base = b))
    }

    /**
     * Reubica el plano: ahora es del sistema [planEpsg] (0 = local) y [fit] lo lleva al sistema [sketchEpsg] del esquema. Lo dibujado
     * encima se mueve con el plano (se hizo sobre él): cada punto pasa por el plano con la ubicación vieja y vuelve con la nueva. Lo que ya
     * estaba al abrir el plano ([fixed]) no: tiene su sitio propio (el GPS, el mapa).
     */
    fun placePlan(how: How, planEpsg: Int, fit: Fit, sketchEpsg: Int) {
        val b = sk.base ?: return
        val old = b.fit
        val dRot = fit.rotDeg - old.rotDeg
        val fix = fixedNow(); val from = sk.crs; val to = Proj.byEpsg(sketchEpsg)
        val els = sk.els.map { e ->
            if (e.id in fix) return@map if (from == to) e else e.copy(pts = e.pts.map { q -> Proj.convert(from, to, q.x, q.y).let { P(it[0], it[1]) } })
            val turned = if (dRot != 0.0 && (e.kind == Kind.RECT || e.kind == Kind.TEXT || (e.kind.structural && e.kind.single)))
                ((e.rot + dRot) % 360.0) else e.rot
            e.copy(pts = e.pts.map { fit.map(old.inverse(it)) }, rot = turned)
        }
        commit(sk.copy(geo = true, epsg = Proj.byEpsg(sketchEpsg).epsg, els = els, base = b.copy(how = how, epsg = planEpsg, fit = fit)))
    }

    /** Lo que estaba dibujado antes de abrir cada plano de fondo, por su archivo (en esta sesión): al deshacer vuelve lo de ese plano. */
    private val fixed = HashMap<String, Set<Long>>()
    private fun fixedNow(): Set<Long> = fixed[sk.base?.file].orEmpty()

    /** A cuántos km de ([lat], [lon]) queda el centro del plano de fondo; nulo sin plano o sin mapa. */
    fun planKm(lat: Double, lon: Double): Double? {
        val b = planBox() ?: return null
        if (!sk.geo) return null
        val ll = Proj.inverse(sk.crs, (b.x0 + b.x1) / 2, (b.y0 + b.y1) / 2)
        return PlanPlace.km(ll[0], ll[1], lat, lon).takeIf { it.isFinite() }
    }

    /**
     * Trae el plano de fondo a [here] (en el sistema del esquema): su centro queda ahí, con el mismo giro y la misma escala, y queda
     * «sin ubicar» hasta tocar dos puntos. Lo dibujado no se mueve: se trae justo al abrirlo, antes de dibujar encima.
     */
    fun bringPlan(here: P) {
        val b = sk.base ?: return
        val box = planBox() ?: return
        val p0 = b.fit.inverse(P((box.x0 + box.x1) / 2, (box.y0 + box.y1) / 2))
        commit(sk.copy(base = b.copy(how = How.MANUAL, epsg = 0, fit = Fit(p0, here, b.fit.ar, b.fit.ai))))
    }

    /** Cambia cómo se ve el plano (capas, opacidad) sin pasar por el historial: no es parte del dibujo. */
    fun planLook(b: PlanBase) { if (sk.base != null) sk = sk.copy(base = b) }

    /** Pone o quita ([c] nulo) el recorte del plano; con «Deshacer», como lo demás del dibujo. */
    fun planClip(c: PlanClip?) { val b = sk.base ?: return; if (b.clip != c) commit(sk.copy(base = b.copy(clip = c))) }

    /** Pega el plano [file] a la referencia externa [key] que falta (0.24.0); con «Deshacer». */
    fun planXref(key: String, file: String) { val b = sk.base ?: return; commit(sk.copy(base = b.copy(xrefs = b.xrefs + (key to file)))) }

    /** Los cambios al diseño del LandXML (0.29.0); con «Deshacer». Una superficie armada que se quita no deja su «Terreno» o «Diseño» a la próxima que se llame igual. */
    fun planEdits(l: List<co.buildlog.app.sketch.landxml.LandEdit>) {
        val b = sk.base ?: return
        if (b.edits == l) return
        fun names(e: List<co.buildlog.app.sketch.landxml.LandEdit>) = e.filterIsInstance<co.buildlog.app.sketch.landxml.LandEdit.Surf>().map { co.buildlog.app.sketch.landxml.LandLayers.plain(it.name) }.toSet()
        commit(sk.copy(base = b.copy(edits = l, roles = b.roles - (names(b.edits) - names(l)))))
    }

    /** Quita el plano de fondo (el archivo queda hasta que ningún esquema lo use). */
    fun removePlan() { if (sk.base != null) commit(sk.copy(base = null)) }

    /** La ubicación del plano llevada de [from] a [to] sin moverlo del mapa: una semejanza que acierta en dos puntos del plano. */
    private fun refit(b: PlanBase, from: Crs, to: Crs): PlanBase {
        val (a, c) = b.anchors()
        fun go(q: P) = b.fit.map(q).let { w -> Proj.convert(from, to, w.x, w.y) }.let { P(it[0], it[1]) }
        val f = Fit.twoPoints(a, c, go(a), go(c)) ?: return b
        return b.copy(fit = f)
    }

    // ---------- imán ----------
    /** Cuadrícula: lado del cuadro chico (al menos ~22 dp) y del grande (m). */
    fun grid(): Pair<Double, Double> {
        val minor = Geom.niceUp(22 * dp / view.ppm)
        return minor to Geom.niceUp(minor * 4)
    }

    /** Los puntos a los que se pega el dedo: esquinas y centro; puntas y mitades de los tramos (etapa 7). */
    private fun corners(e: El): List<P> = when {
        EditOps.boxy(e.kind) -> Geom.rect(e.pts[0], e.w, e.len, e.rot) + e.pts[0]
        e.kind == Kind.FREE -> listOfNotNull(e.pts.firstOrNull(), e.pts.lastOrNull())
        e.kind.multi || e.kind == Kind.LINE || e.kind == Kind.BEAM -> e.pts + e.pts.zipWithNext { a, b -> (a + b) * 0.5 } +
            if (e.closed && e.pts.size >= 3) listOf((e.pts.last() + e.pts.first()) * 0.5) else emptyList()
        else -> e.pts
    }

    /**
     * Pega el punto a un punto cercano de otro elemento (con el imán a objetos); si no hay, con orto o polar lo endereza desde el
     * punto anterior; si no, con el imán puesto, a la cuadrícula.
     */
    fun snapP(w: P, skip: Long? = null): P {
        val r = 20 * dp / view.ppm
        val hit = if (osnap) {
            val g = snapGeo(skip)
            val withDraft = if (draft.isEmpty() && planSnap == null) g else SnapGeo().also { x ->
                x.segs += g.segs; x.circs += g.circs; x.ends += g.ends; x.mids += g.mids; x.centers += g.centers; x.nodes += g.nodes
                x.poly(draft)
                planSnap?.invoke(w, r, x)
            }
            Osnap.find(withDraft, w, r, snaps, base = if (tool != null) draft.lastOrNull() else pickBase)
        } else null
        snapped = hit?.p; snapMode = hit?.mode
        if (hit != null) return hit.p
        constrained(w)?.let { return it }
        if (!snap) return w
        val s = grid().first
        return P(round(w.x / s) * s, round(w.y / s) * s)
    }

    /** Con orto (90°) o polar (15°): [w] llevado a la dirección permitida más cercana desde el punto anterior; nulo si no aplica. */
    private fun constrained(w: P): P? {
        if (!ortho && !polar) return null
        val a = (if (tool != null) draft.lastOrNull() else pickBase) ?: return null
        val d = w - a
        if (d.len() < 1e-9) return null
        val step = if (ortho) 90.0 else 15.0
        // Orto va con la pantalla (como el cursor de AutoCAD con el SCP girado a la vista).
        val off = if (ortho) -bearing else 0.0
        val ang = Math.toDegrees(atan2(d.y, d.x)) - off
        val r = Math.toRadians(round(ang / step) * step + off)
        val u = P(cos(r), sin(r))
        return a + u * d.dot(u)
    }

    /** La geometría de los imanes, armada una vez por cambio del esquema (sin [skip], el que se está arrastrando). */
    private var geoKey: Pair<Sketch, Long?>? = null
    private var geoCache = SnapGeo()
    private fun snapGeo(skip: Long?): SnapGeo {
        val key = sk to skip
        if (geoKey?.first === sk && geoKey?.second == skip) return geoCache
        val ls = sk.layers.isNotEmpty()
        geoCache = SnapGeo.of(sk.els.filter { it.id != skip && !(ls && Shapes.locked(it, sk)) })
        geoKey = key
        return geoCache
    }

    /**
     * Dónde apunta el dedo en [pos]: con el cursor separado y ya arrastrando, [AIM_DP] más arriba (un toque sin arrastrar pone el
     * punto donde se tocó).
     */
    private fun aimAt(pos: Offset): P = if (aim && gMoved) view.world(pos.x, pos.y - AIM_DP * dp) else view.world(pos.x, pos.y)

    // ---------- tocar ----------
    /**
     * Qué tan lejos (m) está [w] de un elemento; si está dentro de una calzada, un andén o un rectángulo, [inside] (así una
     * línea o un eje dibujado encima se puede escoger igual).
     */
    fun dist(e: El, w: P, inside: Double = 0.0): Double {
        val pts = Geom.clean(e.pts)
        val area = when (e.kind) {
            Kind.ROAD -> pts.size >= 2 && Geom.polyDist(w, pts) <= Shapes.outer(e)
            Kind.WALK -> pts.size >= 2 && Geom.polyDist(w, pts) <= e.w / 2
            Kind.RECT, Kind.FOOTING, Kind.COLUMN, Kind.PEDESTAL, Kind.PIT -> Geom.inside(w, Geom.rect(pts[0], e.w, e.len, e.rot))
            Kind.BEAM -> pts.size >= 2 && Geom.polyDist(w, pts) <= e.w / 2
            else -> false
        }
        if (area) return inside
        return Shapes.of(e).minOfOrNull { p ->
            when (p) {
                is PLine -> Geom.polyDist(w, p.pts, p.closed)
                is PCircle -> max(0.0, (w - p.c).len() - p.r)
                is PText -> Shapes.box(p).let { b -> if (w.x in b.x0..b.x1 && w.y in b.y0..b.y1) 0.0 else Double.MAX_VALUE }
            }
        } ?: Double.MAX_VALUE
    }

    /** El elemento tocado (el de encima si hay varios). */
    fun hit(w: P): El? {
        val tol = 18 * dp / view.ppm
        var best: El? = null
        var bd = Double.MAX_VALUE
        val ls = sk.layers.isNotEmpty()
        for (e in sk.els) {
            if (ls && Shapes.locked(e, sk)) continue // capa bloqueada u oculta: no se escoge
            val d = dist(e, w, inside = tol * 0.6); if (d <= tol && d <= bd) { best = e; bd = d }
        }
        return best
    }

    /** Rectángulo, zapata, columna, pedestal o caja: un centro, ancho, largo y giro (sus puntos son las cuatro esquinas). */
    private fun boxy(k: Kind) = k == Kind.RECT || (k.structural && k.single)

    /**
     * Los puntos que se pueden arrastrar (etapa 5.1): los de una línea, cota, viga, eje, calzada o andén; las cuatro esquinas de un
     * rectángulo, zapata, columna, pedestal o caja. El punto y el texto no tienen: el círculo azul los mueve.
     */
    private fun points(e: El): List<P> = when {
        e.kind == Kind.FREE -> emptyList()
        e.kind.multi || e.kind.two || e.kind.three -> e.pts
        boxy(e.kind) && e.pts.isNotEmpty() -> Geom.rect(e.pts[0], e.w, e.len, e.rot)
        else -> emptyList()
    }

    /**
     * [e] con su punto [i] en [q]. En un rectángulo (o zapata…) la esquina [i] va a [q] y la de enfrente queda quieta: cambian el
     * centro, el ancho y el largo, no el giro (sigue siendo un rectángulo; el JSON no cambia de forma).
     */
    private fun withPoint(e: El, i: Int, q: P): El {
        if (!boxy(e.kind)) return e.copy(pts = e.pts.toMutableList().also { it[i] = q })
        val r = Math.toRadians(e.rot)
        val ux = P(cos(r), sin(r)); val uy = P(-sin(r), cos(r))
        val o = Geom.rect(e.pts[0], e.w, e.len, e.rot)[(i + 2) % 4]
        val dx = (q - o).dot(ux); val dy = (q - o).dot(uy)
        val w = max(abs(dx), MIN_SIDE); val l = max(abs(dy), MIN_SIDE)
        val c = o + ux * ((if (dx < 0) -w else w) / 2) + uy * ((if (dy < 0) -l else l) / 2)
        return e.copy(pts = listOf(c) + e.pts.drop(1), w = w, len = l)
    }

    /**
     * Los círculos blancos del elemento escogido: sus puntos, menos los que caerían encima del azul (a menos de un dedo, 48 dp).
     * Así un elemento chico o lejano se mueve entero; acercando aparecen.
     */
    fun handles(e: El): List<P> = grips(e).map { it.value }

    private fun grips(e: El): List<IndexedValue<P>> {
        val m = moveHandle(e)
        val mx = view.sx(m); val my = view.sy(m)
        return points(e).withIndex().filter { (_, q) -> hypot(view.sx(q) - mx, view.sy(q) - my) >= 2 * GRIP * dp }
    }

    /**
     * El círculo azul con flechas que mueve el elemento entero: en su punto (punto, texto, rectángulo, zapata…) o a mitad del tramo
     * más largo (líneas, ejes, calzadas, vigas). Antes iba a mitad del largo total, que en un eje simétrico cae justo en su punto
     * del medio: el azul tapaba ese punto.
     */
    fun moveHandle(e: El): P {
        if (e.pts.size == 1) return e.pts[0]
        val q = Geom.clean(e.pts)
        if (q.size < 2) return e.pts[0]
        val (a, b) = q.zipWithNext().maxBy { (a, b) -> (b - a).len() }
        return (a + b) * 0.5
    }

    private fun near(q: P, pos: Offset) = hypot(view.sx(q) - pos.x, view.sy(q) - pos.y)

    /** El punto (índice de [points]) cuyo círculo blanco está bajo el dedo; -1 si ninguno. */
    private fun handleAt(e: El, pos: Offset): Int =
        grips(e).filter { (_, q) -> near(q, pos) <= GRIP * dp }.minByOrNull { (_, q) -> near(q, pos) }?.index ?: -1

    private enum class G { NONE, TAP, PAN, PLACE, DRAG_EL, DRAG_VERTEX, MOVE_ALL, FREE, WIN, AIM }
    private var g = G.NONE
    private var gStart = Offset.Zero
    private var gLast = Offset.Zero
    private var gMoved = false
    private var gEl = 0L
    private var gVertex = -1
    /** Se tocó la pantalla: decide qué hace el dedo según la herramienta y lo que hay debajo. */
    fun down(pos: Offset) {
        gStart = pos; gLast = pos; gMoved = false; multi = false
        val w = view.world(pos.x, pos.y)
        g = when {
            placing -> G.PAN
            // «Mover» flotante: un dedo solo mueve la vista (dibujando o no).
            hand -> G.PAN
            // «Solo ver»: nada se dibuja, se escoge ni se arrastra; Medir escoge sus puntos como siempre.
            viewOnly -> if (picker != null && aim) { fingerPx = null; val a = aimAt(pos); finger = if (pickSnap) snapP(a) else a; G.AIM } else G.TAP
            // Trazo a mano: el dedo dibuja mientras se arrastra.
            tool == Kind.FREE -> { draft = listOf(w); G.FREE }
            tool != null -> { fingerPx = null; finger = snapP(aimAt(pos)); G.PLACE }
            // Escogiendo puntos de un comando con el cursor separado: se apunta arrastrando y se suelta para ponerlo.
            picker != null && aim -> { fingerPx = null; val a = aimAt(pos); finger = if (pickSnap) snapP(a) else a; G.AIM }
            moveAll -> G.MOVE_ALL
            // «Escoger varios»: un toque escoge o suelta; arrastrar abre una ventana (dos dedos mueven la vista).
            many && picker == null -> G.WIN
            else -> {
                // Lo escogido solo se mueve desde sus círculos; tocar en otra parte (aunque sea encima de él) mueve el mapa.
                val s = sk.els.firstOrNull { it.id == sel }
                val vi = if (s != null) handleAt(s, pos) else -1
                when {
                    s != null && near(moveHandle(s), pos) <= GRIP * dp && (vi < 0 || near(moveHandle(s), pos) < near(points(s)[vi], pos)) -> { gEl = s.id; G.DRAG_EL }
                    s != null && vi >= 0 -> { gEl = s.id; gVertex = vi; G.DRAG_VERTEX }
                    else -> G.TAP
                }
            }
        }
    }

    fun move(pos: Offset) {
        val first = !gMoved && (pos - gStart).getDistance() > 8 * dp
        if (first) gMoved = true
        val w = view.world(pos.x, pos.y)
        when (g) {
            G.TAP, G.PAN -> if (gMoved) {
                val d = if (first) pos - gStart else pos - gLast
                port.pan(d.x, d.y)
                g = G.PAN
            }
            G.PLACE -> { if (aim && gMoved) fingerPx = pos; finger = snapP(aimAt(pos)) }
            G.AIM -> { if (gMoved) fingerPx = pos; val a = aimAt(pos); finger = if (pickSnap) snapP(a) else a }
            G.WIN -> if (gMoved) { winA = gStart; winB = pos }
            G.FREE -> { val l = draft.lastOrNull(); if (l == null || (w - l).len() > 3 * dp / view.ppm) draft = draft + w }
            G.DRAG_EL -> if (gMoved) {
                val e = sk.els.firstOrNull { it.id == gEl }
                if (e != null) {
                    val raw = w - view.world(gStart.x, gStart.y)
                    val ref = moveHandle(e)
                    val d = snapP(ref + raw, skip = e.id) - ref
                    liveShift = null
                    live = sk.copy(els = sk.els.map { if (it.id == e.id) it.moved(d) else it })
                }
            }
            G.DRAG_VERTEX -> if (gMoved) {
                val e = sk.els.firstOrNull { it.id == gEl }
                if (e != null && gVertex in points(e).indices) {
                    val q = snapP(w, skip = e.id)
                    liveShift = null
                    live = sk.copy(els = sk.els.map { if (it.id == e.id) withPoint(it, gVertex, q) else it })
                }
            }
            G.MOVE_ALL -> if (gMoved) {
                val d = w - view.world(gStart.x, gStart.y)
                liveShift = d
                live = sk.copy(els = sk.els.map { it.moved(d) })
            }
            G.NONE -> {}
        }
        gLast = pos
    }

    fun up() {
        when (g) {
            G.TAP -> if (!gMoved) {
                val w = view.world(gStart.x, gStart.y)
                val pk = picker
                when {
                    pk != null -> pk(if (pickSnap) snapP(w) else w)
                    viewOnly -> tapped?.invoke(w)
                    many -> hit(w)?.let { e -> picked = if (e.id in picked) picked - e.id else picked + e.id }
                    else -> sel = hit(w)?.id
                }
            }
            G.PLACE -> finger?.let { place(it) }
            G.AIM -> { val f = finger; val pk = picker; if (f != null && pk != null) pk(f) }
            G.WIN -> {
                val a = winA; val b = winB
                if (!gMoved || a == null || b == null) hit(view.world(gStart.x, gStart.y))?.let { e -> picked = if (e.id in picked) picked - e.id else picked + e.id }
                else pickWindow(a, b)
                winA = null; winB = null
            }
            G.FREE -> {
                val q = Draw2.simplify(Geom.clean(draft), dp / view.ppm)
                if (q.size >= 2) add(newEl(Kind.FREE, q), keepTool = true) else draft = emptyList()
            }
            G.DRAG_EL, G.DRAG_VERTEX, G.MOVE_ALL -> live?.let { commit(it) }
            else -> {}
        }
        live = null; finger = null; snapped = null; snapMode = null; fingerPx = null; g = G.NONE
    }

    /** Entró un segundo dedo: se suelta lo que hacía el primero (los dos dedos mueven y acercan la vista). */
    fun twoFingers() {
        if (g == G.FREE) draft = emptyList()
        live = null; finger = null; snapped = null; snapMode = null; fingerPx = null; winA = null; winB = null; g = G.NONE
    }

    /** Desde que se apoya el segundo dedo hasta que se levantan todos: el gesto ya no dibuja, ni escoge, ni arrastra. */
    private var multi = false

    /**
     * Cada evento de los dedos después del primero ([down]): con uno, [move]; con dos o más, solo mueven y acercan la vista
     * ([Pinch], [Port.pinch]); al levantarse todos, [up] (si nunca hubo dos dedos).
     */
    fun touches(ts: List<Touch>) {
        val pressed = ts.filter { it.down }
        if (pressed.size >= 2) {
            if (!multi) { multi = true; twoFingers() }
            Pinch.of(ts)?.takeIf { it.zoom.isFinite() && it.zoom > 0f }?.let { port.pinch(it) }
        } else if (!multi && pressed.size == 1) move(pressed[0].at)
        if (pressed.isEmpty()) { if (!multi) up(); multi = false }
    }

    // ---------- vista sin mapa ----------
    fun resize(s: IntSize) {
        val old = size
        size = s
        if (port !== localPort) return
        if (old.width == 0 || old.height == 0) fitLocal() else (localPort as LocalPort).apply()
    }

    fun fitLocal() { localPort.fit(Shapes.box(Shapes.all(sk))) }

    /**
     * El mapa se va (al soltarse [SketchMapLayer]): la vista vuelve a ser la del editor, ajustada a lo dibujado. Al salir del editor
     * Compose suelta el mapa antes que el resto, y la tarjeta de Planos salía con esa vista (lejos del plano recibido: vacía, emulador
     * 0.25.0); por eso se recuerda la que había ([seen]).
     */
    fun mapGone() {
        val v = view
        port = localPort; fitLocal()
        mapLeft = v
    }
    /** La vista del mapa que se fue ([mapGone]); se olvida en cuanto se mueve la vista sin mapa. */
    private var mapLeft: View2D? = null
    /** Lo que se veía en la pantalla: la vista de ahora o, recién ido el mapa, la que tenía (la tarjeta de Planos al salir). */
    val seen: View2D get() = if (port === localPort) mapLeft ?: view else view

    /**
     * Sin mapa, la vista es una cámara sobre el dibujo (etapa 7): su centro [c] (m) queda en el medio de la pantalla, a [s] px por metro,
     * con el giro y la inclinación de [bearing] y [pitch]. Sin girar ni inclinar es la vista de siempre (norte arriba).
     */
    private inner class LocalPort : Port {
        var c = P(0.0, 0.0)
        var s = 10.0
        fun mid() = max(size.width, 1) / 2f to max(size.height, 1) / 2f
        fun apply() {
            mapLeft = null
            val (cx, cy) = mid()
            view = View2D.camera(c, s, bearing, pitch, cx.toDouble(), cy.toDouble(), 1.5 * max(size.height, 1))
        }
        override fun pan(dx: Float, dy: Float) {
            val (x, y) = mid()
            c = c + (view.world(x - dx, y - dy) - view.world(x, y)); apply()
        }
        override fun zoom(z: Float, fx: Float, fy: Float) {
            val w0 = view.world(fx, fy)
            s = (s * z).coerceIn(0.002, 3000.0); apply()
            c = c + (w0 - view.world(fx, fy)); apply()
        }
        override fun fit(b: Box?) {
            val w = max(size.width, 1); val h = max(size.height, 1)
            if (b == null) { c = P(0.0, 0.0); s = w / 40.0; apply(); return }
            val bw = max(b.w, 10.0); val bh = max(b.h, 10.0)
            // En lo que se ve: debajo de la barra de ayuda. Girada, la caja ocupa más.
            val top = topInset.toDouble().coerceIn(0.0, h * 0.6)
            val t = Math.toRadians(bearing)
            val ex = abs(bw * cos(t)) + abs(bh * sin(t)); val ey = (abs(bw * sin(t)) + abs(bh * cos(t))) * cos(Math.toRadians(pitch))
            s = min(w / (ex * 1.25), (h - top) / (max(ey, 1e-6) * 1.25)).coerceIn(0.002, 3000.0)
            c = b.center; apply()
            // El centro de la caja, en el centro de lo que se ve (no en el de la pantalla).
            val (mx, my) = mid()
            c = c + (view.world(mx, my) - view.world(mx, ((top + h) / 2).toFloat())); apply()
        }
        override fun orient(bearing: Double, pitch: Double) {
            val (mx, my) = mid()
            val keep = view.world(mx, my)
            this@Ed.bearing = ((bearing % 360) + 360) % 360
            this@Ed.pitch = pitch.coerceIn(0.0, MAX_PITCH)
            c = keep; apply()
        }
    }

    // ---------- textos de ayuda ----------
    /** La frase de arriba: qué hacer ahora. */
    fun phrase(): String {
        val n = Geom.clean(draft).size
        return when {
            picker != null && tool == null -> pickText
            placing -> "Mueve el mapa hasta donde va tu dibujo y toca «Poner aquí»"
            moveAll -> "Arrastra con un dedo para mover todo el dibujo"
            tool != null && hand -> "Un dedo mueve el mapa. Toca «Seguir dibujando» para poner puntos"
            tool == Kind.LINE -> if (n == 0) "Toca dónde empieza la línea" else "Toca dónde termina la línea"
            tool == Kind.DIM -> if (n == 0) "Toca el primer punto de la medida" else "Toca el segundo punto de la medida"
            tool == Kind.AXIS -> when (n) { 0 -> "Toca dónde empieza el eje (K0+000)"; 1 -> "Toca el siguiente punto del eje"; else -> "Toca otro punto o «Listo»" }
            tool == Kind.ROAD -> when (n) { 0 -> "Toca dónde empieza la calzada (por su eje)"; 1 -> "Toca el siguiente punto del eje de la calzada"; else -> "Toca otro punto o «Listo»" }
            tool == Kind.WALK -> when (n) { 0 -> "Toca dónde empieza el andén (por su centro)"; 1 -> "Toca el siguiente punto del andén"; else -> "Toca otro punto o «Listo»" }
            tool == Kind.RECT -> "Toca dónde va el centro del rectángulo"
            tool == Kind.POINT -> "Toca dónde va el punto"
            tool == Kind.TEXT -> "Toca dónde va el texto"
            tool == Kind.BEAM -> if (n == 0) "Toca dónde empieza la viga (un apoyo)" else "Toca dónde termina la viga"
            tool == Kind.PLINE && shape == Shape.RECT2 -> if (n == 0) "Toca una esquina del rectángulo" else "Toca la esquina de enfrente"
            tool == Kind.PLINE && shape == Shape.POLYGON -> if (n == 0) "Toca el centro del polígono ($sides lados)" else "Toca dónde va un vértice"
            tool == Kind.PLINE -> if (n < 2) "Toca los puntos de la polilínea" else "Toca otro punto, «Listo» o «Cerrar»"
            tool == Kind.CIRCLE -> if (n == 0) "Toca el centro del círculo" else "Toca un punto del borde"
            tool == Kind.ARC -> when (n) { 0 -> "Toca dónde empieza el arco"; 1 -> "Toca un punto por donde pasa"; else -> "Toca dónde termina" }
            tool == Kind.CLOUD -> if (n < 3) "Toca las esquinas de la zona que encierra la nube" else "Toca otra esquina o «Listo»"
            tool == Kind.FREE -> "Dibuja arrastrando el dedo"
            tool == Kind.LEADER -> if (n == 0) "Toca a dónde apunta la flecha" else "Toca dónde va el texto y «Listo»"
            tool == Kind.DIMLIN -> when (n) { 0 -> "Toca el primer punto"; 1 -> "Toca el segundo punto"; else -> "Toca dónde va la línea de cota" }
            tool == Kind.DIMANG -> when (n) { 0 -> "Toca el vértice del ángulo"; 1 -> "Toca un punto del primer lado"; else -> "Toca un punto del segundo lado" }
            tool == Kind.DIMRAD || tool == Kind.DIMDIA -> if (n == 0) "Toca el centro" else "Toca un punto del borde"
            tool == Kind.COORD -> "Toca el punto del que quieres las coordenadas"
            many -> "Toca lo que quieres escoger (otra vez para soltarlo) o arrastra una ventana: hacia la derecha, lo que quede adentro; " +
                "hacia la izquierda, también lo que toque. ${picked.size} escogidos"
            tool?.structural == true -> "Toca dónde va el centro de: ${tool?.label?.lowercase()}. Puedes poner varias"
            sel != null -> "Arrastra el círculo azul para moverlo; cada blanco mueve ese punto"
            sk.els.isEmpty() -> "Elige abajo qué quieres dibujar. Un dedo mueve el dibujo"
            else -> "Un dedo mueve el dibujo. Toca algo para escogerlo"
        }
    }

    /** Medidas en vivo: lo que se está dibujando, lo que se arrastra o lo escogido. */
    fun measure(): String? {
        val k = tool
        if (k != null) {
            val pts = Geom.clean(draft + listOfNotNull(finger))
            return when {
                k == Kind.RECT || (k.structural && k.single) -> (template ?: defaults(k)).let { "${unit.fmt(it.w)} × ${unit.fmt(it.len)}" }
                pts.size < 2 -> null
                k.two -> "Largo: ${unit.fmt((pts[1] - pts[0]).len())}"
                else -> {
                    val t = template ?: defaults(k)
                    val seg = (pts.last() - pts[pts.size - 2]).len()
                    "Tramo: ${unit.fmt(seg)} · Total: ${unit.fmt(Geom.length(pts))}" + when (k) {
                        Kind.ROAD -> " · Ancho: ${unit.fmt(2 * Shapes.half(t))}"
                        Kind.WALK -> " · Ancho: ${unit.fmt(t.w)}"
                        else -> ""
                    }
                }
            }
        }
        val e = selected() ?: return null
        return listOfNotNull(selectedMeasure(e), if (e.kind.takesStation && e.ks == null) shown.chainageText(e.pts[0])?.let { "Abscisa calculada: $it" } else null)
            .joinToString("\n").ifBlank { null }
    }

    /** Lo que mide un elemento (para «Medir › Lista»). */
    fun describeEl(e: El): String? = selectedMeasure(e)

    private fun selectedMeasure(e: El): String? {
        return when (e.kind) {
            Kind.LINE -> "Línea: largo ${unit.fmt(Geom.length(e.pts))}"
            Kind.DIM -> "Cota: ${unit.fmt(Geom.length(e.pts))}"
            Kind.POINT -> Shapes.label(e) + (if (shown.geo) " · E ${Geom.num(e.pts[0].x)} · N ${Geom.num(e.pts[0].y)}" else "")
            Kind.TEXT -> "Texto: «${e.name}»"
            Kind.ROAD -> (Shapes.describe(e, e.ks) ?: "") + " · ancho total ${Geom.num(2 * Shapes.outer(e))} m"
            Kind.PLINE, Kind.FREE, Kind.CLOUD -> {
                val q = Geom.clean(e.pts)
                val l = Geom.length(q) + if (e.closed || e.kind == Kind.CLOUD) (q.last() - q.first()).len() else 0.0
                "${e.kind.label}: ${if (e.closed || e.kind == Kind.CLOUD) "perímetro" else "largo"} ${unit.fmt(l)}" +
                    if ((e.closed || e.kind == Kind.CLOUD) && q.size >= 3) " · área ${Geom.num(abs(Draw2.shoelace(q)))} m²" else ""
            }
            Kind.CIRCLE -> if (e.pts.size >= 2) (e.pts[1] - e.pts[0]).len().let { r -> "Círculo: radio ${unit.fmt(r)} · área ${Geom.num(Math.PI * r * r)} m²" } else null
            Kind.ARC -> Draw2.circle(e.pts[0], e.pts[1], e.pts[2])?.let { (_, r) -> "Arco: radio ${unit.fmt(r)} · largo ${unit.fmt(Geom.length(Draw2.arc(e.pts[0], e.pts[1], e.pts[2])))}" }
            Kind.COORD -> "E ${Geom.num(e.pts[0].x)} · N ${Geom.num(e.pts[0].y)}"
            else -> Shapes.describe(e, e.ks)
        }
    }
}
