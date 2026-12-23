package co.buildlog.app.sketch

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Capa del DXF: [aci] es el color de AutoCAD (1 rojo, 2 amarillo, 3 verde, 4 cian, 5 azul, 6 magenta, 7 blanco/negro,
 * 8 gris, 30 naranja); [ltype] el tipo de línea; [argb] el color en la pantalla y en la imagen (sobre fondo claro).
 */
data class Layer(val name: String, val aci: Int, val ltype: String, val argb: Long)

object Layers {
    const val CONTINUOUS = "CONTINUOUS"
    const val DASHED = "DASHED"
    const val CENTER = "CENTER"

    val LINEA = Layer("LINEA", 7, CONTINUOUS, 0xFF263238)
    val ALINEAMIENTO = Layer("ALINEAMIENTO", 1, CONTINUOUS, 0xFFD32F2F)
    val ABSCISADO = Layer("ABSCISADO", 6, CONTINUOUS, 0xFF8E24AA)
    val CALZADA_BORDE = Layer("CALZADA_BORDE", 7, CONTINUOUS, 0xFF212121)
    val CALZADA_EJE = Layer("CALZADA_EJE", 2, CENTER, 0xFFE6A100)
    val CALZADA_CARRIL = Layer("CALZADA_CARRIL", 2, DASHED, 0xFFB8860B)
    val BERMA = Layer("BERMA", 8, CONTINUOUS, 0xFF757575)
    val ANDEN = Layer("ANDEN", 3, CONTINUOUS, 0xFF2E7D32)
    val RECTANGULO = Layer("RECTANGULO", 5, CONTINUOUS, 0xFF1565C0)
    val PUNTO = Layer("PUNTO", 30, CONTINUOUS, 0xFFEF6C00)
    val TEXTO = Layer("TEXTO", 7, CONTINUOUS, 0xFF212121)
    val COTA = Layer("COTA", 4, CONTINUOUS, 0xFF00838F)
    val MARQUILLA = Layer("MARQUILLA", 7, CONTINUOUS, 0xFF212121)
    // 0.17: elementos estructurales, cortes y grilla de coordenadas (al final, para no cambiar el orden de las de antes).
    val ZAPATA = Layer("ZAPATA", 32, CONTINUOUS, 0xFF795548)
    val COLUMNA = Layer("COLUMNA", 12, CONTINUOUS, 0xFFB71C1C)
    val VIGA = Layer("VIGA", 150, CONTINUOUS, 0xFF283593)
    val PEDESTAL = Layer("PEDESTAL", 222, CONTINUOUS, 0xFF6A1B9A)
    val CAJA = Layer("CAJA", 94, CONTINUOUS, 0xFF00695C)
    val CORTE = Layer("CORTE", 7, CONTINUOUS, 0xFF37474F)
    val GRILLA = Layer("GRILLA", 8, CONTINUOUS, 0xFF757575)
    // Etapa 7: observaciones de interventoría (nube de revisión, texto con flecha), en rojo.
    val ANOTACION = Layer("ANOTACION", 1, CONTINUOUS, 0xFFD32F2F)

    val ALL = listOf(LINEA, ALINEAMIENTO, ABSCISADO, CALZADA_BORDE, CALZADA_EJE, CALZADA_CARRIL, BERMA, ANDEN, RECTANGULO, PUNTO, TEXTO, COTA, MARQUILLA,
        ZAPATA, COLUMNA, VIGA, PEDESTAL, CAJA, CORTE, GRILLA)
    /** Las de fábrica, con las de la etapa 7 (estas van al DXF solo si se usan: los DXF de antes no cambian). */
    val KNOWN = ALL + ANOTACION

    /** Tipos de línea que se pueden escoger (los de fábrica y los de «Color › Tipo de línea»). */
    const val HIDDEN = "HIDDEN"
    const val DOT = "DOT"
    const val DASHDOT = "DASHDOT"
    val LTYPES = listOf(CONTINUOUS, DASHED, CENTER, HIDDEN, DOT, DASHDOT)

    /** La capa principal de cada tipo (la que se bloquea o se oculta con él en «Capa»). */
    fun main(k: Kind): Layer = when (k) {
        Kind.LINE, Kind.PLINE, Kind.CIRCLE, Kind.ARC, Kind.FREE, Kind.INSERT -> LINEA
        Kind.AXIS -> ALINEAMIENTO; Kind.ROAD -> CALZADA_BORDE; Kind.WALK -> ANDEN; Kind.RECT -> RECTANGULO; Kind.POINT -> PUNTO
        Kind.TEXT -> TEXTO; Kind.CLOUD, Kind.LEADER -> ANOTACION
        Kind.DIM, Kind.DIMLIN, Kind.DIMANG, Kind.DIMRAD, Kind.DIMDIA, Kind.COORD -> COTA
        Kind.FOOTING, Kind.COLUMN, Kind.BEAM, Kind.PEDESTAL, Kind.PIT -> of(k)
    }

    /** Color de pantalla (fondo claro) de un color de AutoCAD. */
    fun argb(aci: Int): Long = (co.buildlog.app.sketch.dxfin.Aci.onMap(co.buildlog.app.sketch.dxfin.Aci.rgb(aci)).toLong() and 0xFFFFFF) or 0xFF000000

    /** Capa del dibujo en planta de cada elemento estructural. */
    fun of(k: Kind): Layer = when (k) {
        Kind.FOOTING -> ZAPATA; Kind.COLUMN -> COLUMNA; Kind.BEAM -> VIGA; Kind.PEDESTAL -> PEDESTAL; Kind.PIT -> CAJA
        else -> LINEA
    }
}

/** Lo que se dibuja (en la pantalla, en la imagen y en el DXF): polilíneas, textos y círculos, en metros. */
sealed class Prim {
    abstract val layer: Layer
    /** Color propio de AutoCAD (etapa 7); 0 = el de la capa. */
    abstract val aci: Int
    /** El elemento al que pertenece, solo al escribir el DXF con bloques ([DxfBlocks]); 0 = suelto. */
    abstract val el: Long
}
/**
 * Polilínea; [weight]: grosor al imprimir, en mm del papel (0 = el de su capa; el marco de la hoja, NTC-ISO 5457). [lt]: tipo de
 * línea propio ("" = el de la capa).
 */
data class PLine(override val layer: Layer, val pts: List<P>, val closed: Boolean = false, val weight: Double = 0.0, override val aci: Int = 0,
                 val lt: String = "", override val el: Long = 0) : Prim()
/**
 * Texto de alto [h] (m) girado [rot] grados; [center]: centrado en [at]; si no, [at] es el comienzo de la línea base.
 * Si queda encima de otro texto ([Labels.fit]): [alt] son otros sitios donde puede ir (el nombre de un elemento); con [drop] no se
 * escribe (una abscisa intermedia). Sin ninguno de los dos no se mueve (lo escrito a mano, las cotas, el comienzo y el final del eje).
 */
data class PText(override val layer: Layer, val at: P, val h: Double, val s: String, val rot: Double = 0.0, val center: Boolean = true,
                 val alt: List<PText> = emptyList(), val drop: Boolean = false, override val aci: Int = 0, override val el: Long = 0) : Prim()
data class PCircle(override val layer: Layer, val c: P, val r: Double, override val aci: Int = 0, override val el: Long = 0) : Prim()

/** Rectángulo que encierra algo, en metros. */
data class Box(val x0: Double, val y0: Double, val x1: Double, val y1: Double) {
    val w get() = x1 - x0
    val h get() = y1 - y0
    val center get() = P((x0 + x1) / 2, (y0 + y1) / 2)
    fun union(o: Box) = Box(min(x0, o.x0), min(y0, o.y0), max(x1, o.x1), max(y1, o.y1))
    fun grow(d: Double) = Box(x0 - d, y0 - d, x1 + d, y1 + d)
}

object Shapes {
    /** Ancho aproximado de un texto (la letra romans de AutoCAD es un poco más angosta que su alto). */
    fun textW(s: String, h: Double) = s.length * h * 0.85

    /** Todo el dibujo del esquema (sin la marquilla), con los textos sin montarse unos sobre otros ([Labels.fit]). */
    fun all(s: Sketch, tag: Boolean = false): List<Prim> = Labels.fit(s.els.flatMap { e ->
        styled(e, s).let { ps -> if (tag && DxfBlocks.blocky(e.kind)) ps.map { it.tagged(e.id) } else ps }
    })

    /**
     * Lo que dibuja [e] en el plano [sk] (etapa 7): con su capa, color, tipo y grosor de línea propios, y sin lo que va en capas ocultas.
     * Sin nada propio ni capas cambiadas es lo mismo que [of].
     */
    fun styled(e: El, sk: Sketch): List<Prim> {
        val base = of(e)
        if (e.layer.isEmpty() && e.color == 0 && e.lt.isEmpty() && e.lw == 0.0 && sk.layers.isEmpty()) return base
        return base.mapNotNull { p ->
            val name = e.layer.ifEmpty { p.layer.name }
            val sl = sk.layers.firstOrNull { it.name == name }
            if (sl?.on == false) return@mapNotNull null
            // La de fábrica con ese nombre (la de la pieza si no tiene capa propia).
            val factory = if (e.layer.isEmpty()) p.layer else Layers.KNOWN.firstOrNull { it.name == name }
            val lay = when {
                sl != null -> Layer(name, sl.aci, sl.lt.ifEmpty { factory?.ltype ?: Layers.CONTINUOUS }, Layers.argb(sl.aci))
                factory != null -> factory
                else -> Layer(name, 7, Layers.CONTINUOUS, Layers.argb(7))
            }
            when (p) {
                is PLine -> p.copy(layer = lay, aci = e.color, lt = e.lt, weight = if (e.lw > 0) e.lw else p.weight)
                is PText -> p.copy(layer = lay, aci = e.color, alt = p.alt.map { it.copy(layer = lay, aci = e.color) })
                is PCircle -> p.copy(layer = lay, aci = e.color)
            }
        }
    }

    /**
     * Relleno de una calzada o un andén («Estilo visual › Rellenos», etapa 7): el contorno entre sus dos bordes; nulo en lo demás.
     * Solo se ve en pantalla (no va al DXF ni al PDF).
     */
    fun fill(e: El): List<P>? {
        val lay = when (e.kind) { Kind.ROAD -> Layers.CALZADA_BORDE; Kind.WALK -> Layers.ANDEN; else -> return null }
        val ls = of(e).filterIsInstance<PLine>().filter { it.layer == lay && it.pts.size >= 2 }
        ls.firstOrNull { it.closed }?.let { return it.pts }
        if (ls.size < 2) return null
        val a = ls[0].pts; val b = ls[1].pts
        return a + if ((b.first() - a.first()).len() <= (b.last() - a.first()).len()) b.reversed() else b
    }

    /** Si [e] está en una capa bloqueada (no se escoge) u oculta. */
    fun locked(e: El, sk: Sketch): Boolean = sk.layers.isNotEmpty() &&
        sk.layers.firstOrNull { it.name == e.layer.ifEmpty { Layers.main(e.kind).name } }?.let { it.locked || !it.on } == true

    /** Lo que dibuja un elemento. */
    fun of(e: El): List<Prim> {
        // Ejes, calzadas y andenes con radio: con sus curvas (0.19.0).
        val pts = if (e.r > 0 && Curves.takes(e.kind)) Curves.of(e) else Geom.clean(e.pts)
        val h = e.h
        return when (e.kind) {
            Kind.LINE -> if (pts.size >= 2) listOf(PLine(Layers.LINEA, pts)) else emptyList()
            Kind.AXIS -> axis(e, pts)
            Kind.ROAD -> road(e, pts)
            Kind.WALK -> walk(e, pts)
            Kind.RECT -> {
                val c = pts[0]
                listOf(PLine(Layers.RECTANGULO, Geom.rect(c, e.w, e.len, e.rot), closed = true)) +
                    label(e).let { if (it.isNotBlank()) listOf(PText(Layers.TEXTO, c, h, it, Geom.readable(e.rot))) else emptyList() }
            }
            Kind.POINT -> listOf(PCircle(Layers.PUNTO, pts[0], h * 0.3)) +
                label(e).let { if (it.isNotBlank()) listOf(corner(Layers.PUNTO, it, h, pts[0].x, pts[0].y, pts[0].x, pts[0].y, h * 0.5, h * 0.4)) else emptyList() }
            Kind.TEXT -> if (e.name.isBlank()) emptyList() else listOf(PText(Layers.TEXTO, pts[0], h, e.name, e.rot))
            Kind.DIM -> dim(e, pts)
            Kind.FOOTING, Kind.COLUMN, Kind.PEDESTAL, Kind.PIT -> block(e, pts[0])
            Kind.BEAM -> beam(e, pts)
            Kind.PLINE, Kind.FREE -> if (pts.size >= 2) listOf(PLine(Layers.LINEA, pts, closed = e.closed && pts.size >= 3)) else emptyList()
            Kind.CIRCLE -> if (pts.size >= 2 && (pts[1] - pts[0]).len() > 0) listOf(PCircle(Layers.LINEA, pts[0], (pts[1] - pts[0]).len())) else emptyList()
            Kind.ARC -> if (e.pts.size >= 3) listOf(PLine(Layers.LINEA, Draw2.arc(e.pts[0], e.pts[1], e.pts[2]))) else emptyList()
            Kind.CLOUD -> Draw2.cloud(pts, e.w)?.let { listOf(PLine(Layers.ANOTACION, it, closed = true)) } ?: emptyList()
            Kind.LEADER -> Draw2.leader(e, pts)
            Kind.DIMLIN -> if (e.pts.size >= 3) Draw2.dimLinear(e.pts[0], e.pts[1], e.pts[2], h, LenUnit.of(e.u)) else emptyList()
            Kind.DIMANG -> if (e.pts.size >= 3) Draw2.dimAngle(e.pts[0], e.pts[1], e.pts[2], h) else emptyList()
            Kind.DIMRAD, Kind.DIMDIA -> if (pts.size >= 2) Draw2.dimRadius(pts[0], pts[1], h, e.kind == Kind.DIMDIA, LenUnit.of(e.u)) else emptyList()
            Kind.COORD -> Draw2.coord(pts[0], h)
            Kind.INSERT -> Inserts.placed(e).flatMap { of(it) }
        }
    }

    /**
     * Zapata, columna, pedestal o caja en planta: el rectángulo de [El.w] × [El.len] con centro en [c], girado [El.rot]. La columna y
     * el pedestal (se cortan en planta) llevan las dos diagonales; la caja, un círculo de tapa. El nombre va arriba a la derecha.
     */
    private fun block(e: El, c: P): List<Prim> {
        val lay = Layers.of(e.kind)
        val r = Geom.rect(c, e.w, e.len, e.rot)
        val out = mutableListOf<Prim>(PLine(lay, r, closed = true))
        when (e.kind) {
            Kind.COLUMN, Kind.PEDESTAL -> { out += PLine(lay, listOf(r[0], r[2])); out += PLine(lay, listOf(r[1], r[3])) }
            Kind.PIT -> out += PCircle(lay, c, min(e.w, e.len) * 0.3)
            else -> {}
        }
        val label = label(e)
        if (label.isNotBlank())
            out += corner(Layers.TEXTO, label, e.h, r.minOf { it.x }, r.minOf { it.y }, r.maxOf { it.x }, r.maxOf { it.y }, e.h * 0.3, e.h * 0.2)
        return out
    }

    /**
     * Un nombre arriba a la derecha de la caja [x0]..[x1] × [y0]..[y1], a [gx] de su lado y [gy] por encima; si ahí se monta sobre
     * otro texto, puede ir arriba a la izquierda, abajo a la derecha o abajo a la izquierda.
     */
    private fun corner(lay: Layer, s: String, h: Double, x0: Double, y0: Double, x1: Double, y1: Double, gx: Double, gy: Double): PText {
        val w = textW(s, h)
        fun t(x: Double, y: Double) = PText(lay, P(x, y), h, s, center = false)
        return t(x1 + gx, y1 + gy).copy(alt = listOf(t(x0 - gx - w, y1 + gy), t(x1 + gx, y0 - gy - h), t(x0 - gx - w, y0 - gy - h)))
    }

    /** Viga en planta: su contorno de [El.w] de ancho, de un apoyo al otro, con el nombre al lado. */
    private fun beam(e: El, pts: List<P>): List<Prim> {
        if (pts.size < 2) return emptyList()
        val l = Geom.offset(pts, e.w / 2)
        val r = Geom.offset(pts, -e.w / 2)
        val label = label(e)
        return listOf(PLine(Layers.VIGA, l + r.reversed(), closed = true)) +
            if (label.isNotBlank()) listOf(nameLabel(label, pts, e.w / 2 + e.h * 1.2, e.h)) else emptyList()
    }

    /** Lo que se escribe al lado de un elemento: su nombre y, si se escribió a mano, su abscisa (y la cota de un punto medido en obra) («Zapata 1 · K0+045»). */
    fun label(e: El): String = listOfNotNull(e.name.takeIf { it.isNotBlank() }, e.ks?.let { Geom.abscisa(it) },
        e.lv?.takeIf { e.kind == Kind.POINT }?.let { Coords.meters(it, 3) }).joinToString(" · ")

    private fun axis(e: El, pts: List<P>): List<Prim> {
        if (pts.size < 2) return emptyList()
        val out = mutableListOf<Prim>(PLine(Layers.ALINEAMIENTO, pts))
        val h = e.h
        val sts = Geom.stations(pts, e.step, e.k0)
        for ((i, st) in sts.withIndex()) {
            val n = P(-st.dir.y, st.dir.x)
            out += PLine(Layers.ABSCISADO, listOf(st.at - n * h, st.at + n * h))
            val label = st.label
            val dist = h * 1.3 + textW(label, h) / 2
            // La del comienzo y la del final siempre se escriben; las de en medio, si no caen sobre otro texto.
            out += PText(Layers.ABSCISADO, st.at + n * dist, h, label, Geom.readable(Geom.angle(n)), drop = i != 0 && i != sts.lastIndex)
        }
        if (e.name.isNotBlank()) out += nameLabel(e.name, pts, -(h * 1.5), h)
        return out
    }

    /**
     * Nombre del elemento a mitad de camino, al lado [side] (m; positivo a la izquierda), a lo largo del eje. Si ahí se monta sobre
     * otro texto: al otro lado, o a un cuarto o a tres cuartos del camino.
     */
    private fun nameLabel(name: String, pts: List<P>, side: Double, h: Double): PText {
        val l = Geom.length(pts)
        fun t(f: Double, sd: Double): PText {
            val (p, d) = Geom.at(pts, l * f)
            return PText(Layers.TEXTO, p + P(-d.y, d.x) * sd, h, name, Geom.readable(Geom.angle(d)))
        }
        return t(0.5, side).copy(alt = listOf(t(0.5, -side), t(0.25, side), t(0.75, side), t(0.25, -side), t(0.75, -side)))
    }

    /** Medio ancho de la calzada (sin bermas). */
    fun half(e: El) = e.lanes * e.w / 2
    /** Medio ancho total, con las bermas si tiene. */
    fun outer(e: El) = half(e) + if (e.berm) e.bw else 0.0

    private fun road(e: El, pts: List<P>): List<Prim> {
        if (pts.size < 2) return emptyList()
        val hw = half(e)
        val l = Geom.offset(pts, hw)
        val r = Geom.offset(pts, -hw)
        val out = mutableListOf<Prim>(
            PLine(Layers.CALZADA_BORDE, l), PLine(Layers.CALZADA_BORDE, r),
            PLine(Layers.CALZADA_BORDE, listOf(l.first(), r.first())), PLine(Layers.CALZADA_BORDE, listOf(l.last(), r.last())),
            PLine(Layers.CALZADA_EJE, pts),
        )
        // Líneas entre carriles (las que no caen sobre el eje).
        for (i in 1 until e.lanes) {
            val d = -hw + i * e.w
            if (abs(d) > 1e-6) out += PLine(Layers.CALZADA_CARRIL, Geom.offset(pts, d))
        }
        if (e.berm && e.bw > 0) {
            val bl = Geom.offset(pts, hw + e.bw)
            val br = Geom.offset(pts, -hw - e.bw)
            out += PLine(Layers.BERMA, bl); out += PLine(Layers.BERMA, br)
            out += PLine(Layers.BERMA, listOf(l.first(), bl.first())); out += PLine(Layers.BERMA, listOf(l.last(), bl.last()))
            out += PLine(Layers.BERMA, listOf(r.first(), br.first())); out += PLine(Layers.BERMA, listOf(r.last(), br.last()))
        }
        if (label(e).isNotBlank()) out += nameLabel(label(e), pts, outer(e) + e.h * 1.2, e.h)
        return out
    }

    private fun walk(e: El, pts: List<P>): List<Prim> {
        if (pts.size < 2) return emptyList()
        val l = Geom.offset(pts, e.w / 2)
        val r = Geom.offset(pts, -e.w / 2)
        return listOf(PLine(Layers.ANDEN, l + r.reversed(), closed = true)) +
            if (label(e).isNotBlank()) listOf(nameLabel(label(e), pts, e.w / 2 + e.h * 1.2, e.h)) else emptyList()
    }

    private fun dim(e: El, pts: List<P>): List<Prim> {
        if (pts.size < 2) return emptyList()
        val a = pts[0]; val b = pts[pts.size - 1]
        val d = b - a
        val l = d.len()
        if (l == 0.0) return emptyList()
        val u = d * (1 / l)
        val n = P(-u.y, u.x)
        val t = e.h * 0.5
        // Marcas inclinadas a 45° en los extremos, como en los planos.
        val slash = (u + n) * (t / 1.4142)
        val text = LenUnit.of(e.u).fmt(l)
        val rot = Geom.readable(Geom.angle(u))
        // El texto va encima de la línea (del lado hacia donde «arriba» del texto).
        val up = Geom.readable(Geom.angle(u)).let { r -> P(-kotlin.math.sin(Math.toRadians(r)), kotlin.math.cos(Math.toRadians(r))) }
        return listOf(PLine(Layers.COTA, listOf(a, b)), PLine(Layers.COTA, listOf(a - slash, a + slash)), PLine(Layers.COTA, listOf(b - slash, b + slash)),
            PText(Layers.COTA, (a + b) * 0.5 + up * (e.h * 0.9), e.h, text, rot))
    }

    /** Lo que ocupa una figura (los textos, aproximado). */
    fun box(p: Prim): Box = when (p) {
        is PLine -> Box(p.pts.minOf { it.x }, p.pts.minOf { it.y }, p.pts.maxOf { it.x }, p.pts.maxOf { it.y })
        is PCircle -> Box(p.c.x - p.r, p.c.y - p.r, p.c.x + p.r, p.c.y + p.r)
        is PText -> {
            val w = textW(p.s, p.h)
            if (abs(p.rot) < 1e-6) {
                if (p.center) Box(p.at.x - w / 2, p.at.y - p.h / 2, p.at.x + w / 2, p.at.y + p.h / 2)
                else Box(p.at.x, p.at.y, p.at.x + w, p.at.y + p.h)
            } else {
                val r = if (p.center) max(w, p.h) / 2 else max(w, p.h)
                Box(p.at.x - r, p.at.y - r, p.at.x + r, p.at.y + r)
            }
        }
    }

    fun box(prims: List<Prim>): Box? = prims.filter { it !is PLine || it.pts.isNotEmpty() }.map { box(it) }.reduceOrNull { a, b -> a.union(b) }

    /** Una línea para la marquilla con las medidas de un elemento predefinido; nula para los demás. */
    fun describe(e: El): String? {
        val l = Geom.length(Curves.of(e))
        return when (e.kind) {
            Kind.ROAD -> "${e.name}: ${e.lanes} ${if (e.lanes == 1) "carril" else "carriles"} de ${Geom.num(e.w)} m, " +
                (if (e.berm) "bermas de ${Geom.num(e.bw)} m" else "sin bermas") + ", largo ${Geom.num(l, 1)} m"
            Kind.WALK -> "${e.name}: ancho ${Geom.num(e.w)} m, largo ${Geom.num(l, 1)} m"
            Kind.RECT -> "${e.name}: ${Geom.num(e.w)} × ${Geom.num(e.len)} m, área ${Geom.num(e.w * e.len, 1)} m²"
            Kind.AXIS -> "${e.name}: largo ${Geom.num(l, 1)} m, de ${Geom.abscisa(e.k0)} a ${Geom.abscisa(e.k0 + l)}, abscisado cada ${Geom.numShort(e.step)} m"
            Kind.FOOTING -> "${e.name}: ${Geom.num(e.w)} × ${Geom.num(e.len)} m" + depth(e, "espesor")
            Kind.COLUMN, Kind.PEDESTAL -> "${e.name}: ${Geom.num(e.w)} × ${Geom.num(e.len)} m" + depth(e, "alto")
            Kind.BEAM -> "${e.name}: ancho ${Geom.num(e.w)} m" + depth(e, "alto") + ", largo ${Geom.num(l, 2)} m"
            Kind.PIT -> "${e.name}: ${Geom.num(e.w)} × ${Geom.num(e.len)} m" + depth(e, "profundidad")
            else -> null
        }
    }

    private fun depth(e: El, what: String) = if (e.d > 0) ", $what ${Geom.num(e.d)} m" else ""

    /** La línea de la marquilla con su abscisa [k] (la escrita a mano o la calculada sobre un eje), si la hay. */
    fun describe(e: El, k: Double?): String? = describe(e)?.let { d -> if (k == null) d else "$d, ${Geom.abscisa(k)}" }
}
