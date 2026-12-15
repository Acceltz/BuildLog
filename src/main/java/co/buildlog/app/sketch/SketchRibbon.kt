package co.buildlog.app.sketch

import android.content.Context
import android.location.Location
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import co.buildlog.app.Limits
import co.buildlog.app.ui.TextBox
import co.buildlog.app.sketch.dxfin.Aci

/**
 * El editor de planos por categorías (etapa 7, pedido del usuario): abajo las secciones de edición, cada una se despliega con sus
 * opciones. Aquí van las secciones, sus opciones y los comandos que piden puntos o números (mover, girar, medir…).
 *
 * 0.23 (diseño aprobado el 14 dic): «Obra» (antes «Bloques», el mismo contenido) va primero; luego Dibujar, Anotación, Editar, Medir,
 * Capa, Marcación, Color, Herramienta, Disposición y Estilo visual. Los nombres de las constantes no cambian: la última sección
 * usada se guarda por su nombre ([SketchPrefs.lastCat]).
 */
enum class Cat(val label: String, val glyph: String) {
    BLOCKS("Obra", "road"), DRAW("Dibujar", "pline"), ANNOTATE("Anotación", "leader"), EDIT("Editar", "move"), MEASURE("Medir", "measure"),
    LAYER("Capa", "layers"), DIMENSION("Marcación", "dimlin"), COLOR("Color", "color"), TOOL("Herramienta", "osnap"),
    LAYOUT("Disposición", "sheet"), STYLE("Estilo visual", "style"),
}

/** Una opción de una sección: su dibujo, su nombre, si está puesta ([on]) y qué hace. [keep]: el panel sigue abierto después. */
class Tile(val glyph: String, val label: String, val on: Boolean = false, val keep: Boolean = false, val action: () -> Unit)

/** Una pregunta de números (girar, escalar, matriz…): sus campos (nombre y valor inicial) y qué hacer con los valores. */
class NumAsk(val title: String, val fields: List<Pair<String, String>>, val positive: Boolean = false, val onOk: (List<Double>) -> Unit)

/** Una pregunta de opciones (tipo de línea, grosor): el título, las opciones y qué hacer con la escogida (su índice). */
class Choice(val title: String, val options: List<String>, val onPick: (Int) -> Unit)

/** Una pregunta de dos botones. */
class Ask2(val title: String, val text: String, val yes: String, val no: String, val onYes: () -> Unit, val onNo: () -> Unit)

/** El estado de la pantalla del editor (ventanas abiertas, sección desplegada) y los comandos que piden puntos. */
class EdUi(val ed: Ed) {
    var cat by mutableStateOf<Cat?>(null)
    var adding by mutableStateOf<Kind?>(null)
    var editing by mutableStateOf<El?>(null)
    var sheetOpen by mutableStateOf(false)
    var crsOpen by mutableStateOf(false)
    var exportOpen by mutableStateOf(false)
    var helpOpen by mutableStateOf(false)
    var offAsk by mutableStateOf(false)
    var goOpen by mutableStateOf(false)
    var statusOpen by mutableStateOf(false)
    var issueOpen by mutableStateOf(false)
    var sitePhotos by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
    var layersOpen by mutableStateOf(false)
    var newLayerOpen by mutableStateOf(false)
    var propsOpen by mutableStateOf(false)
    var libraryOpen by mutableStateOf(false)
    /** La ventana de los imanes a objetos (0.19.0). */
    var snapsOpen by mutableStateOf(false)
    /** La vía que se revisa con la norma (0.19.0). */
    var normFor by mutableStateOf<El?>(null)
    /** Bloques propios (0.19.0): el punto base del bloque que se está creando, y abrir el selector para traer de un archivo. */
    var blockNameAt by mutableStateOf<P?>(null)
    var importAsk by mutableStateOf(false)
    var num by mutableStateOf<NumAsk?>(null)
    var choice by mutableStateOf<Choice?>(null)
    var ask2 by mutableStateOf<Ask2?>(null)
    /** Escoger un color de AutoCAD: el título y qué hacer con él. */
    var color by mutableStateOf<Pair<String, (Int) -> Unit>?>(null)

    // Lo que pone la pantalla en cada composición.
    var msg: (String) -> Unit = {}
    var plan: PlanState? = null
    var me: Location? = null
    var askPlan: () -> Unit = {}
    var mapOn: () -> Unit = {}
    /** 0.23: abre el panel Medir con esa herramienta (la sección Medir de la cinta lo abre; [PlanMeasure.kt]). */
    var measure: (MTool) -> Unit = {}

    // ---------- comandos que piden puntos ----------
    private fun need(): Boolean {
        if (ed.targets().isNotEmpty()) return true
        msg("Escoge primero qué cambiar: toca un elemento o usa «Escoger varios»")
        return false
    }

    /** Espera toques con [onPick]; [done] y [undo]: los botones «Listo» y «Quitar punto» (nulos si no van). */
    fun startPick(text: String, snap: Boolean = true, done: (() -> Unit)? = null, undo: (() -> Unit)? = null, onPick: (P) -> Unit) {
        if (ed.tool != null) ed.cancel()
        ed.stopPick()
        ed.result = null
        ed.pickDone = done; ed.pickUndo = undo; ed.pickCanDone = false
        ed.pickCancel = { endPick() }
        ed.pickSnap = snap
        ed.pickText = text
        ed.picker = onPick
    }

    fun endPick() = ed.endPick()

    /** Dos toques (de [a] a [b]); [first] y [second]: lo que se pide en cada uno. */
    private fun twoPoints(first: String, second: String, snap: Boolean = true, then: (P, P) -> Unit) {
        startPick(first, snap) { a ->
            ed.pickBase = a; ed.ghost = listOf(a); ed.pickText = second
            ed.picker = { b -> endPick(); then(a, b) }
        }
    }

    fun move(copy: Boolean) {
        if (!need()) return
        val w = if (copy) "Copiar" else "Mover"
        twoPoints("$w: toca el punto base", "$w: toca a dónde va") { a, b -> if (copy) ed.copyTargets(b - a) else ed.editTargets { it.moved(b - a) } }
    }

    fun rotate() {
        if (!need()) return
        startPick("Girar: toca el centro del giro") { c ->
            endPick()
            num = NumAsk("Girar", listOf("Ángulo (grados, contra el reloj)" to "90")) { v -> ed.editTargets { EditOps.rotate(it, c, v[0]) } }
        }
    }

    /**
     * Escalar (0.19.0: también con una medida conocida, como «Referencia» en AutoCAD, y el plano de fondo): sin nada escogido y con
     * plano de fondo, escala el plano.
     */
    fun scale() {
        val plan = ed.sk.base != null
        if (ed.targets().isEmpty() && !plan) { need(); return }
        val what = if (ed.targets().isEmpty()) "Escalar el plano de fondo" else "Escalar"
        startPick("$what: toca el punto que no se mueve") { c ->
            endPick()
            choice = Choice(what, listOf("Por un factor (2 = el doble)", "Con una medida conocida (una cota, un lado)")) { i ->
                if (i == 0) num = NumAsk(what, listOf("Factor (2 = el doble; 0,5 = la mitad)" to "2"), positive = true) { v -> scaleBy(c, v[0]) }
                else twoPoints("Referencia: toca un extremo de la medida que conoces", "Referencia: toca el otro extremo") { a, b ->
                    val l = (b - a).len()
                    if (l < 1e-9) { msg("Los dos puntos son el mismo: toca los dos extremos de la medida"); return@twoPoints }
                    num = NumAsk("Medida real", listOf("En el dibujo mide ${Geom.num(l, 3)} m. ¿Cuánto mide de verdad? (m)" to Geom.num(l, 3)), positive = true) { v ->
                        scaleBy(c, v[0] / l)
                    }
                }
            }
        }
    }

    /** Escala [f] alrededor de [c]: con plano de fondo y algo escogido, pregunta si el plano también. */
    private fun scaleBy(c: P, f: Double) {
        val els = ed.targets().isNotEmpty(); val plan = ed.sk.base != null
        if (plan && els) ask2 = Ask2("Escalar", "¿Escalar también el plano de fondo?", "También el plano", "Solo lo escogido",
            onYes = { ed.scaleWith(c, f, true) }, onNo = { ed.scaleWith(c, f, false) })
        else ed.scaleWith(c, f, plan)
        msg("Escala × " + Geom.num(f, 4).trimEnd('0').trimEnd(','))
    }

    fun mirror() {
        if (!need()) return
        twoPoints("Reflejar: toca un punto del eje del espejo", "Reflejar: toca otro punto del eje") { a, b ->
            if ((b - a).len() < 1e-9) return@twoPoints
            val made = ed.targetEls().map { EditOps.mirror(it, a, b) }
            ask2 = Ask2("Reflejar", "¿Dejar también el original?", "Dejar el original", "Quitarlo",
                onYes = { ed.addCopies(made) },
                onNo = { val ids = made.associateBy { it.id }; ed.editTargets { ids[it.id] ?: it } })
        }
    }

    fun offset() {
        if (!need()) return
        num = NumAsk("Paralela", listOf("Distancia (m)" to "1"), positive = true) { v ->
            startPick("Paralela: toca de qué lado va", snap = false) { side ->
                endPick()
                if (!ed.offsetTargets(v[0], side)) msg("A eso no se le saca paralela: sí a líneas, polilíneas, ejes, círculos, arcos, rectángulos y nubes")
            }
        }
    }

    fun array() {
        if (!need()) return
        num = NumAsk("Matriz", listOf("Filas" to "2", "Columnas" to "3", "Entre columnas (m, hacia el este)" to "5", "Entre filas (m, hacia el norte)" to "5")) { v ->
            val r = v[0].toInt(); val c = v[1].toInt()
            if (r < 1 || c < 1 || r * c < 2 || r > 100 || c > 100) msg("Filas y columnas de 1 a 100, y al menos 2 en total")
            // Con lo escogido, no más de 10.000 copias nuevas (auditoría 2026-12-14, hallazgo 13).
            else if (ed.targetEls().size.toLong() * (r * c - 1) > Ed.MAX_COPIES) msg("Serían más de ${Ed.MAX_COPIES} copias: escoge menos o pide menos filas y columnas")
            else ed.arrayTargets(r, c, v[2], v[3])
        }
    }

    fun match() {
        val src = ed.targetEls().singleOrNull()
        if (src == null) { msg("Escoge un solo elemento: el que tiene la capa y el color que quieres copiar"); return }
        startPick("Igualar: toca lo que quieres igualar; «Listo» al terminar", snap = false, done = { endPick() }) { p ->
            ed.hit(p)?.let { e -> if (e.id != src.id) ed.update(EditOps.match(src, e)) }
        }
        ed.pickCanDone = true
    }

    // ---------- medir ----------
    // 0.23: Distancia, Área, Ángulo, Coordenadas, Radio y Lista van en el panel Medir ([MeasureUi], PlanMeasure.kt).

    /** «Crear bloque» (0.19.0): lo escogido, con un punto base, pasa a ser un bloque de la biblioteca. */
    fun createBlock() {
        if (!need()) return
        startPick("Crear bloque: toca el punto base (por donde se agarra al ponerlo)") { p -> endPick(); blockNameAt = p }
    }

    /** «Revisar vía» (0.19.0): el eje, la calzada o el andén escogido, o el que se toque. */
    fun reviewRoad() {
        ed.selected()?.takeIf { Curves.takes(it.kind) }?.let { normFor = it; return }
        startPick("Revisar vía: toca un eje, una calzada o un andén", snap = false) { p ->
            endPick()
            val e = ed.hit(p)
            if (e == null || !Curves.takes(e.kind)) msg("Ahí no hay un eje, una calzada ni un andén") else normFor = e
        }
    }

    /** Lo que dice «Lista» de [els]: nombre, capa, color, tipo, grosor y medidas de cada uno (los primeros 30). */
    fun listText(els: List<El>): String = els.take(30).joinToString("\n") { e ->
        val lay = e.layer.ifEmpty { Layers.main(e.kind).name }
        listOfNotNull(e.name.ifBlank { e.kind.label }, "capa $lay", if (e.color != 0) "color ${e.color}" else null,
            e.lt.ifBlank { null }, if (e.lw > 0) "${Geom.num(e.lw)} mm" else null, ed.describeEl(e)).joinToString(" · ")
    } + if (els.size > 30) "\n… y ${els.size - 30} más" else ""

    // ---------- color, tipo y grosor ----------
    private fun forTargetsOrNew(what: String) = if (ed.targets().isNotEmpty()) "$what de lo escogido (${ed.targets().size})" else "$what para lo que dibujes"

    fun lineType() {
        val opts = listOf("Por capa") + Layers.LTYPES
        choice = Choice(forTargetsOrNew("Tipo de línea"), opts) { i ->
            val lt = if (i == 0) "" else opts[i]
            if (ed.targets().isNotEmpty()) ed.editTargets { it.copy(lt = lt) } else ed.curLt = lt
        }
    }

    fun lineWeight() {
        val mm = listOf(0.0, 0.13, 0.18, 0.25, 0.35, 0.5, 0.7, 1.0)
        choice = Choice(forTargetsOrNew("Grosor"), mm.map { if (it == 0.0) "Por capa" else Geom.num(it) + " mm" }) { i ->
            if (ed.targets().isNotEmpty()) ed.editTargets { it.copy(lw = mm[i]) } else ed.curLw = mm[i]
        }
    }

    fun byLayer() {
        if (ed.targets().isNotEmpty()) ed.editTargets { it.copy(color = 0, lt = "", lw = 0.0) }
        ed.curColor = 0; ed.curLt = ""; ed.curLw = 0.0
        msg("Color, tipo y grosor: los de la capa")
    }

    // ---------- capas ----------
    fun isolate() {
        if (!need()) return
        val keep = ed.targetEls().flatMap { Shapes.styled(it, ed.sk) }.map { it.layer.name }.toSet()
        val all = ed.layerNames()
        ed.setLayers(all.map { n -> ed.layer(n).copy(on = n in keep) } + ed.sk.layers.filter { it.name !in all })
    }

    fun showAll() = ed.setLayers(ed.sk.layers.map { it.copy(on = true) })

    /** Cambiar las unidades (0.19.0): las de lo que se muestra y, si se quiere, también las cotas que ya están. */
    fun units() {
        val all = LenUnit.entries
        choice = Choice("Unidades de largo", all.map { u -> when (u) { LenUnit.M -> "Metros (m)"; LenUnit.CM -> "Centímetros (cm)"; LenUnit.MM -> "Milímetros (mm)" } }) { i ->
            val u = all[i]
            val dims = ed.sk.els.any { dimKind(it.kind) && it.u != u.key }
            if (dims) ask2 = Ask2("Unidades", "¿Pasar también a ${u.label} las cotas que ya están dibujadas?", "También las cotas", "Solo lo nuevo",
                onYes = { ed.setUnits(u, true) }, onNo = { ed.setUnits(u, false) })
            else ed.setUnits(u, false)
        }
    }

    /** Las opciones de la sección [c]. */
    fun tiles(c: Cat, ctx: Context): List<Tile> {
        val o = SketchPrefs.opts(ctx)
        val k = ed.tool
        fun tool(kind: Kind, label: String = kind.label) = Tile(glyphOf(kind), label, on = k == kind && ed.shape == Ed.Shape.FREE && ed.chain == Ed.Chain.NONE) {
            if (kind.predefined) adding = kind else ed.pick(kind)
        }
        val base = ed.sk.base != null
        val map = ed.showMap
        return when (c) {
            Cat.ANNOTATE -> listOf(tool(Kind.TEXT, "Texto"), tool(Kind.LEADER, "Texto con flecha"), tool(Kind.COORD, "Coordenadas"),
                tool(Kind.CLOUD, "Nube"), tool(Kind.FREE, "A mano"))
            Cat.DRAW -> listOf(tool(Kind.LINE, "Línea"), tool(Kind.PLINE, "Polilínea"),
                Tile("rect2", "Rectángulo", on = k == Kind.PLINE && ed.shape == Ed.Shape.RECT2) { ed.pickShape(Ed.Shape.RECT2) },
                tool(Kind.CIRCLE, "Círculo"), tool(Kind.ARC, "Arco (3 puntos)"),
                Tile("polygon", "Polígono", on = k == Kind.PLINE && ed.shape == Ed.Shape.POLYGON) {
                    num = NumAsk("Polígono", listOf("Lados (3 a 64)" to ed.sides.toString())) { v ->
                        val n = v[0].toInt()
                        if (n !in 3..64) msg("De 3 a 64 lados") else { ed.sides = n; ed.pickShape(Ed.Shape.POLYGON) }
                    }
                },
                tool(Kind.CLOUD, "Nube"), tool(Kind.FREE, "A mano"), tool(Kind.POINT, "Punto"))
            Cat.EDIT -> listOf(
                Tile("selmany", "Escoger varios", on = ed.many, keep = true) { if (ed.many) ed.clearPick() else { ed.cancel(); ed.many = true } },
                Tile("selall", "Todo", keep = true) { ed.cancel(); ed.selectAll() },
                Tile("move", "Mover") { move(false) }, Tile("copy", "Copiar") { move(true) },
                Tile("rotate", "Girar") { rotate() }, Tile("scale", "Escalar") { scale() }, Tile("mirror", "Reflejar") { mirror() },
                Tile("offset", "Paralela") { offset() }, Tile("array", "Matriz") { array() },
                Tile("explode", "Descomponer") { if (need() && !ed.explodeTargets()) msg("Eso ya está suelto: no hay nada que descomponer") },
                Tile("erase", "Borrar") { if (need()) ed.deleteTargets() },
                Tile("props", "Propiedades") { if (need()) propsOpen = true },
                Tile("match", "Igualar") { match() },
                Tile("moveall", "Mover todo", on = ed.moveAll) { ed.cancel(); ed.moveAll = !ed.moveAll })
            Cat.LAYER -> listOfNotNull(
                Tile("layers", "Capas" + (if (ed.curLayer.isNotBlank()) " (${ed.curLayer})" else "")) { layersOpen = true },
                Tile("layernew", "Nueva capa") { newLayerOpen = true },
                Tile("bylayer", "Pasar a la actual") {
                    if (ed.curLayer.isBlank()) msg("Primero escoge la capa actual en «Capas»") else if (need()) ed.editTargets { it.copy(layer = ed.curLayer) }
                },
                Tile("isolate", "Aislar") { isolate() },
                Tile("eye", "Ver todas") { showAll() },
                if (base) Tile("plan", "Capas del plano") { plan?.layers = true } else null)
            // 0.23: cada una abre el panel Medir con esa herramienta (con «Al informe»); «Revisar vía» sigue como antes.
            Cat.MEASURE -> listOf(Tile("measure", "Distancia") { measure(MTool.DIST) }, Tile("area", "Área y perímetro") { measure(MTool.AREA) },
                Tile("angle", "Ángulo") { measure(MTool.ANGLE) }, Tile("coord", "Coordenadas") { measure(MTool.POINT) },
                Tile("radius", "Radio") { measure(MTool.RADIUS) }, Tile("list", "Lista") { measure(MTool.LIST) },
                Tile("road", "Revisar vía (norma)") { reviewRoad() })
            Cat.DIMENSION -> listOf(tool(Kind.DIM, "Alineada"), tool(Kind.DIMLIN, "Lineal"), tool(Kind.DIMANG, "Angular"),
                tool(Kind.DIMRAD, "Radio"), tool(Kind.DIMDIA, "Diámetro"), tool(Kind.COORD, "Coordenada"),
                Tile("dimcont", "Continua", on = ed.chain == Ed.Chain.CONT) { ed.pickChain(Ed.Chain.CONT) },
                Tile("dimbase", "Línea base", on = ed.chain == Ed.Chain.BASE) { ed.pickChain(Ed.Chain.BASE) })
            Cat.COLOR -> listOf(
                Tile("color", "Del escogido") { if (need()) color = "Color de lo escogido (${ed.targets().size})" to { a -> ed.editTargets { it.copy(color = a) } } },
                Tile("color", "Para lo nuevo" + if (ed.curColor != 0) " (${ed.curColor})" else "") { color = "Color para lo que dibujes" to { a -> ed.curColor = a } },
                Tile("lweight", "Grosor") { lineWeight() }, Tile("ltype", "Tipo de línea") { lineType() },
                Tile("bylayer", "Por capa") { byLayer() })
            Cat.TOOL -> listOfNotNull(
                Tile("magnet", "Imán a la cuadrícula", on = ed.snap, keep = true) { ed.snap = !ed.snap },
                Tile("osnap", "Imán a objetos", on = o.osnap, keep = true) { SketchPrefs.update(ctx) { it.copy(osnap = !it.osnap) } },
                Tile("osnap", "Cuáles imanes…") { snapsOpen = true },
                Tile("aim", "Cursor separado", on = o.aim, keep = true) { SketchPrefs.update(ctx) { it.copy(aim = !it.aim) } },
                Tile("units", "Unidades: " + ed.unit.label) { units() },
                Tile("ortho", "Orto", on = o.ortho, keep = true) { SketchPrefs.update(ctx) { it.copy(ortho = !it.ortho, polar = false) } },
                Tile("polar", "Polar 15°", on = o.polar, keep = true) { SketchPrefs.update(ctx) { it.copy(polar = !it.polar, ortho = false) } },
                Tile("magnifier", "Lupa", on = o.magnifier, keep = true) { SketchPrefs.update(ctx) { it.copy(magnifier = !it.magnifier) } },
                Tile("keyboard", "Escribir un punto") { typePoint() },
                if (map) Tile("goto", "Ir a…") { goOpen = true } else null,
                if (map) Tile("photos", "Fotos del sitio", on = sitePhotos, keep = true) { sitePhotos = !sitePhotos } else null,
                if (base) Tile("clip", "Recortar el plano") { plan?.clipAsk = true } else null,
                if (base) Tile("place", "Ubicar el plano") { plan?.system = true } else null,
                Tile("file", if (base) "Cambiar el plano de fondo" else "Abrir un plano de fondo") { askPlan() })
            Cat.LAYOUT -> listOfNotNull(
                Tile("sheet", "Hoja (vista previa)") { ed.cancel(); exportOpen = true },
                Tile("props", "Datos del plano") { sheetOpen = true },
                Tile("check", "Estado: " + PlanIssue.label(ed.sk)) { ed.cancel(); statusOpen = true },
                if (PlanIssue.isDraft(ed.sk)) Tile("issue", "Emitir…") { ed.cancel(); issueOpen = true } else null,
                Tile("export", "Exportar") { ed.cancel(); exportOpen = true })
            Cat.STYLE -> listOfNotNull(
                // 0.19.0: en un plano sin mapa (metros locales), «Fondo: mapa» lo pone sobre el mapa (antes no hacía nada).
                Tile("bg", "Fondo: mapa", on = o.bg == SketchPrefs.Bg.MAP && map, keep = true) {
                    SketchPrefs.update(ctx) { it.copy(bg = SketchPrefs.Bg.MAP) }
                    if (!map) { cat = null; mapOn() }
                },
                Tile("bg", "Fondo: papel", on = o.bg == SketchPrefs.Bg.PAPER, keep = true) { SketchPrefs.update(ctx) { it.copy(bg = SketchPrefs.Bg.PAPER) } },
                Tile("bg", "Fondo: negro", on = o.bg == SketchPrefs.Bg.DARK, keep = true) { SketchPrefs.update(ctx) { it.copy(bg = SketchPrefs.Bg.DARK) } },
                Tile("fill", "Rellenos", on = o.fills, keep = true) { SketchPrefs.update(ctx) { it.copy(fills = !it.fills) } },
                Tile("names", "Nombres y medidas", on = o.names, keep = true) { SketchPrefs.update(ctx) { it.copy(names = !it.names) } },
                Tile("grid", "Cuadrícula", on = o.grid, keep = true) { SketchPrefs.update(ctx) { it.copy(grid = !it.grid) } },
                if (base) Tile("plan", "Plano en gris", on = o.planGray, keep = true) { SketchPrefs.update(ctx) { it.copy(planGray = !it.planGray) } } else null,
                if (base) Tile("layers", "Plano: capas y opacidad") { plan?.sheet = true } else null)
            Cat.BLOCKS -> listOf(Tile("cube3d", if (o.blocks3d) "Poner en 3D" else "Poner en 2D", on = o.blocks3d, keep = true) {
                    SketchPrefs.update(ctx) { it.copy(blocks3d = !it.blocks3d) }
                    msg(if (!o.blocks3d) "Las zapatas, columnas, vigas, pedestales, cajas y andenes nuevos van en 3D (se ven al inclinar la vista)"
                        else "Los bloques nuevos van en 2D (solo la planta)")
                }) + Blocks.KINDS.map { kk -> tool(kk, Blocks.title(kk)) } +
                // 0.19.0: los propios (los primeros 12; todos en «Biblioteca»), crear uno y traerlos de un archivo.
                BlockLib.all(ctx).take(12).map { b ->
                    Tile("blocks", b.name, on = k == Kind.INSERT && ed.template?.name == b.name) { ed.pick(Kind.INSERT, BlockLib.template(b)) }
                } + listOf(
                Tile("blocknew", "Crear bloque") { createBlock() },
                Tile("file", "Traer bloques") { importAsk = true },
                Tile("attrib", "Editar atributos") {
                    val s = ed.selected()
                    if (s != null && s.kind.predefined) editing = s else msg("Toca primero un bloque (calzada, andén, eje, zapata…)")
                },
                Tile("blocks", "Biblioteca") { libraryOpen = true })
        }
    }

    /** «Escribir un punto»: dibujando, pone el punto; si no, lleva la vista ahí y lo marca. */
    private fun typePoint() {
        val geo = ed.sk.geo
        num = NumAsk("Escribir un punto", listOf((if (geo) "Este (m)" else "X (m)") to "", (if (geo) "Norte (m)" else "Y (m)") to "")) { v ->
            val p = P(v[0], v[1])
            if (ed.tool != null) ed.placeAt(p)
            else { ed.mark = p; ed.port.fit(Box(p.x - 25, p.y - 25, p.x + 25, p.y + 25)) }
        }
    }
}

/** La barra de abajo: las secciones (se deslizan). Sus opciones van en [RibbonTiles], encima del dibujo. */
@Composable
fun Ribbon(ui: EdUi, modifier: Modifier = Modifier) {
    val c = ui.cat
    Surface(modifier, tonalElevation = 3.dp) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (k in Cat.entries) CatButton(k, k == c) { ui.cat = if (ui.cat == k) null else k }
        }
    }
}

/** Las opciones de la sección abierta: una franja encima del dibujo (no le quita alto al área del dibujo). */
@Composable
fun RibbonTiles(ui: EdUi, modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val c = ui.cat ?: return
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f), tonalElevation = 4.dp, shadowElevation = 4.dp) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (t in ui.tiles(c, ctx)) TileButton(t) { t.action(); if (!t.keep) ui.cat = null }
        }
    }
}

@Composable
private fun CatButton(c: Cat, on: Boolean, onClick: () -> Unit) {
    val fg = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    // 0.19.0 (pedido del usuario: que los dibujos y sus nombres no se mezclen ni queden muy juntos): más ancho y más aire.
    Column(Modifier.width(76.dp).clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
        .clickable(onClick = onClick).padding(horizontal = 2.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SketchGlyph(c.glyph, Modifier.size(20.dp), fg)
        Text(c.label, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TileButton(t: Tile, onClick: () -> Unit) {
    val bg = if (t.on) MaterialTheme.colorScheme.primary else Color.Transparent
    val fg = if (t.on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Column(Modifier.width(80.dp).clip(RoundedCornerShape(10.dp)).background(bg).clickable(onClick = onClick).padding(vertical = 6.dp, horizontal = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SketchGlyph(t.glyph, Modifier.size(22.dp), fg)
        Text(t.label, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 2, textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis, lineHeight = MaterialTheme.typography.labelSmall.fontSize * 1.1)
    }
}

/** Botón chico de la barra de estado (Listo, Cerrar, Quitar punto…). */
@Composable
fun Mini(text: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val bg = when { !enabled -> MaterialTheme.colorScheme.surfaceVariant; primary -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.surface }
    val fg = when { !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f); primary -> MaterialTheme.colorScheme.onPrimary; else -> MaterialTheme.colorScheme.primary }
    Text(text, Modifier.clip(RoundedCornerShape(16.dp)).background(bg).border(1.dp, if (primary) Color.Transparent else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 5.dp), color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
}

// ---------- ventanas de los comandos ----------

@Composable
fun EdDialogs(ui: EdUi) {
    val ed = ui.ed
    val ctx = androidx.compose.ui.platform.LocalContext.current
    ui.blockNameAt?.let { base ->
        BlockNameDialog(onOk = { n ->
            ui.blockNameAt = null
            val b = ed.makeBlock(n, base)
            if (b == null) ui.msg("No quedó nada escogido") else {
                BlockLib.add(ctx, listOf(BlockLib.Item(b.name, b.parts)))
                ui.msg("Bloque «${b.name}» creado y guardado en la biblioteca")
            }
        }, onCancel = { ui.blockNameAt = null })
    }
    ui.normFor?.let { e0 ->
        val e = ed.sk.els.firstOrNull { it.id == e0.id } ?: e0
        // En «solo ver» (0.23) el plano no se cambia: para poner las curvas hay que pasar a «editar».
        RoadNormDialog(e, ed.unit, onRadius = { r ->
            if (ed.viewOnly) ui.msg("Para poner las curvas, toca «Editar»")
            else { ed.update(e.copy(r = r)); ui.msg("Curvas de ${Geom.numShort(r)} m en los vértices") }
        },
            onClose = { ui.normFor = null })
    }
    ui.num?.let { a ->
        val vals = remember(a) { mutableStateListOf(*a.fields.map { it.second }.toTypedArray()) }
        val parsed = vals.map { Geom.parse(it) }
        val ok = parsed.all { it != null && (!a.positive || it > 0) }
        AlertDialog(onDismissRequest = { ui.num = null }, title = { Text(a.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    a.fields.forEachIndexed { i, (label, _) -> NumField(label, vals[i], { vals[i] = it }, if (vals[i].isNotBlank() && parsed[i] == null) "Escribe un número" else null) }
                }
            },
            confirmButton = { TextButton(enabled = ok, onClick = { ui.num = null; a.onOk(parsed.map { it!! }) }) { Text("Aceptar") } },
            dismissButton = { TextButton(onClick = { ui.num = null }) { Text("Cancelar") } })
    }
    ui.choice?.let { c ->
        AlertDialog(onDismissRequest = { ui.choice = null }, title = { Text(c.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    c.options.forEachIndexed { i, s ->
                        Text(s, Modifier.fillMaxWidth().clickable { ui.choice = null; c.onPick(i) }.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }, confirmButton = {}, dismissButton = { TextButton(onClick = { ui.choice = null }) { Text("Cancelar") } })
    }
    ui.ask2?.let { a ->
        AlertDialog(onDismissRequest = { ui.ask2 = null }, title = { Text(a.title) }, text = { Text(a.text) },
            confirmButton = { TextButton(onClick = { ui.ask2 = null; a.onYes() }) { Text(a.yes) } },
            dismissButton = { TextButton(onClick = { ui.ask2 = null; a.onNo() }) { Text(a.no) } })
    }
    ui.color?.let { (title, f) -> AciDialog(title, onPick = { ui.color = null; f(it) }, onCancel = { ui.color = null }) }
    if (ui.layersOpen) LayersDialog(ed) { ui.layersOpen = false }
    if (ui.newLayerOpen) NewLayerDialog(ed) { ui.newLayerOpen = false }
    if (ui.propsOpen) PropsDialog(ui) { ui.propsOpen = false }
}

/** Los colores más usados de AutoCAD (1 a 9) y algunos más; 0 = el de la capa. */
private val ACI_PICK = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 30, 40, 50, 90, 130, 150, 170, 190, 210, 230, 250, 252, 254)

@Composable
fun AciDialog(title: String, onPick: (Int) -> Unit, onCancel: () -> Unit, allowByLayer: Boolean = true) {
    AlertDialog(onDismissRequest = onCancel, title = { Text(title) },
        text = {
            Column {
                if (allowByLayer) TextButton(onClick = { onPick(0) }) { Text("El de la capa") }
                LazyVerticalGrid(GridCells.Adaptive(40.dp), Modifier.heightIn(max = 260.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ACI_PICK) { a ->
                        Box(Modifier.size(40.dp).clip(CircleShape).background(Color(Aci.rgb(a) or 0xFF000000.toInt()))
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable { onPick(a) }, contentAlignment = Alignment.Center) {
                            Text("$a", style = MaterialTheme.typography.labelSmall, color = if (a in listOf(2, 3, 4, 7, 9, 50, 90, 130, 254)) Color.Black else Color.White)
                        }
                    }
                }
            }
        }, confirmButton = {}, dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } })
}

/** «Capas»: cada capa del plano con ver/ocultar, bloquear, su color y cuál es la actual (donde va lo nuevo). */
@Composable
private fun LayersDialog(ed: Ed, onClose: () -> Unit) {
    var colorFor by remember { mutableStateOf<String?>(null) }
    val names = remember(ed.sk) { ed.layerNames() }
    AlertDialog(onDismissRequest = onClose, title = { Text("Capas") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().selectable(ed.curLayer.isBlank()) { ed.curLayer = "" }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(ed.curLayer.isBlank(), null); Spacer(Modifier.width(6.dp)); Text("Cada cosa en la suya (calzada en CALZADA_…)")
                }
                for (n in names) {
                    val l = ed.layer(n)
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(ed.curLayer == n, { ed.curLayer = n })
                        Box(Modifier.size(18.dp).clip(CircleShape).background(Color(Aci.rgb(l.aci) or 0xFF000000.toInt()))
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable { colorFor = n })
                        Text(n, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { ed.setLayer(l.copy(on = !l.on)) }, Modifier.size(36.dp)) {
                            SketchGlyph("eye", Modifier.size(20.dp), if (l.on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                        }
                        IconButton(onClick = { ed.setLayer(l.copy(locked = !l.locked)) }, Modifier.size(36.dp)) {
                            SketchGlyph("lock", Modifier.size(20.dp), if (l.locked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline)
                        }
                    }
                }
                Text("Ojo: ver u ocultar. Candado: no se escoge ni se mueve. Círculo: su color. Lo oculto no sale en el PDF ni en el DXF.",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }, confirmButton = { TextButton(onClick = onClose) { Text("Listo") } })
    colorFor?.let { n ->
        AciDialog("Color de $n", onPick = { a -> colorFor = null; ed.setLayer(ed.layer(n).copy(aci = a)) }, onCancel = { colorFor = null }, allowByLayer = false)
    }
}

@Composable
private fun NewLayerDialog(ed: Ed, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var aci by remember { mutableIntStateOf(1) }
    var pick by remember { mutableStateOf(false) }
    // AutoCAD no acepta < > / \ " : ; ? * | , = ` en los nombres de capa (la coma faltaba; auditoría 2026-12-14, hallazgo 19), y la
    // capa «0» ya está en todo plano.
    val clean = name.trim().uppercase().replace(Regex("[<>/\\\\\":;?*|,=`]"), "_")
    val taken = clean in ed.layerNames() || clean == "0"
    AlertDialog(onDismissRequest = onClose, title = { Text("Nueva capa") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextBox(name, { name = it }, "Nombre (por ejemplo REDES o OBSERVACIONES)", Limits.LABEL)
                if (taken) Text("Ya hay una capa con ese nombre", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Color", Modifier.weight(1f))
                    Box(Modifier.size(28.dp).clip(CircleShape).background(Color(Aci.rgb(aci) or 0xFF000000.toInt())).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable { pick = true })
                }
                Text("Queda como la actual: lo que dibujes va en ella.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = clean.isNotEmpty() && !taken, onClick = { ed.setLayer(SkLayer(clean, aci)); ed.curLayer = clean; onClose() }) { Text("Crear") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } })
    if (pick) AciDialog("Color de la capa", onPick = { aci = it; pick = false }, onCancel = { pick = false }, allowByLayer = false)
}

/** «Propiedades» de lo escogido: capa, color, tipo y grosor de línea; y las medidas, si es uno solo. */
@Composable
private fun PropsDialog(ui: EdUi, onClose: () -> Unit) {
    val ed = ui.ed
    val els = ed.targetEls()
    if (els.isEmpty()) { onClose(); return }
    val one = els.singleOrNull()
    fun same(f: (El) -> Any) = els.map(f).distinct().singleOrNull()
    var layerPick by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onClose, title = { Text(if (one != null) "Propiedades: " + one.name.ifBlank { one.kind.label } else "Propiedades (${els.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                one?.let { e -> ed.describeEl(e)?.let { Text(it, style = MaterialTheme.typography.bodySmall) } }
                @Composable fun RowP(label: String, value: String, onClick: () -> Unit) =
                    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
                        Text(label, Modifier.weight(1f)); Text(value, color = MaterialTheme.colorScheme.primary)
                    }
                RowP("Capa", (same { it.layer } as? String)?.ifBlank { "la de su tipo" } ?: "varias") { layerPick = true }
                RowP("Color", (same { it.color } as? Int)?.let { if (it == 0) "el de la capa" else "$it" } ?: "varios") {
                    ui.color = "Color" to { a -> ed.editTargets { it.copy(color = a) } }
                }
                RowP("Tipo de línea", (same { it.lt } as? String)?.ifBlank { "el de la capa" } ?: "varios") { ui.lineType() }
                RowP("Grosor", (same { it.lw } as? Double)?.let { if (it == 0.0) "el de la capa" else Geom.num(it) + " mm" } ?: "varios") { ui.lineWeight() }
                if (one != null && (one.kind.predefined || one.kind.written || one.kind == Kind.POINT || one.kind == Kind.CLOUD))
                    TextButton(onClick = { onClose(); ui.editing = one }) { Text("Medidas y texto…") }
            }
        }, confirmButton = { TextButton(onClick = onClose) { Text("Listo") } })
    if (layerPick) {
        val names = remember { listOf("") + ed.layerNames() }
        AlertDialog(onDismissRequest = { layerPick = false }, title = { Text("Capa") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (n in names) Text(n.ifBlank { "La de su tipo (de fábrica)" }, Modifier.fillMaxWidth().clickable {
                        layerPick = false; ed.editTargets { it.copy(layer = n) }
                    }.padding(vertical = 12.dp))
                }
            }, confirmButton = {}, dismissButton = { TextButton(onClick = { layerPick = false }) { Text("Cancelar") } })
    }
}
