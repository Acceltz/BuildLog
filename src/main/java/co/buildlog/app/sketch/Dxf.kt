package co.buildlog.app.sketch

import java.util.Locale

/**
 * DXF en texto, versión R12 (AC1009): la que abren todas las versiones de AutoCAD y Civil 3D (y casi cualquier programa de
 * dibujo), sin librerías. Queda como opción por si un programa viejo no abre el de [Dxf2013] (que lleva el sistema de coordenadas). Unidades: metros. Números con punto decimal. Letras en Windows-1252 (tildes y ñ).
 * Secciones: HEADER, TABLES (tipos de línea, capas, estilo de texto), BLOCKS (vacía), ENTITIES y EOF.
 */
object Dxf {
    /** Página de códigos de los textos (la que declara el encabezado). */
    val CHARSET: java.nio.charset.Charset = java.nio.charset.Charset.forName("windows-1252")

    /** Tipos de línea: nombre, descripción y tramos (m; negativo = espacio). */
    internal val LTYPES = listOf(
        Triple(Layers.CONTINUOUS, "Solid line", doubleArrayOf()),
        Triple(Layers.DASHED, "__ __ __ __", doubleArrayOf(2.0, -1.0)),
        Triple(Layers.CENTER, "____ _ ____ _", doubleArrayOf(4.0, -1.0, 1.0, -1.0)),
    )
    /** Los de «Color › Tipo de línea» (etapa 7): van a la tabla solo si algo los usa, así los DXF de antes salen iguales. */
    private val MORE_LTYPES = listOf(
        Triple(Layers.HIDDEN, "__ __ __ __ __", doubleArrayOf(1.0, -0.5)),
        Triple(Layers.DOT, ". . . . . . .", doubleArrayOf(0.0, -0.5)),
        Triple(Layers.DASHDOT, "__ . __ . __", doubleArrayOf(2.0, -0.5, 0.0, -0.5)),
    )

    /** Los tipos de línea de la tabla para estas piezas. */
    internal fun ltypes(prims: List<Prim>) = LTYPES + MORE_LTYPES.filter { (n) -> prims.any { it.layer.ltype == n || (it as? PLine)?.lt == n } }

    /** Color (62) y tipo de línea (6) propios de la pieza, si los tiene (si no, los de su capa). */
    private fun own(w: W, p: Prim) {
        val lt = (p as? PLine)?.lt.orEmpty()
        if (lt.isNotEmpty()) w.g(6, lt)
        if (p.aci != 0) w.i(62, p.aci)
    }

    fun bytes(prims: List<Prim>): ByteArray = write(prims).toByteArray(CHARSET)

    fun write(prims: List<Prim>): String {
        val w = W()
        val b = Shapes.box(prims) ?: Box(0.0, 0.0, 10.0, 10.0)
        w.g(0, "SECTION"); w.g(2, "HEADER")
        w.g(9, "\$ACADVER"); w.g(1, "AC1009")
        w.g(9, "\$DWGCODEPAGE"); w.g(3, "ANSI_1252")
        w.g(9, "\$INSBASE"); w.xyz(10, 0.0, 0.0)
        w.g(9, "\$EXTMIN"); w.xyz(10, b.x0, b.y0)
        w.g(9, "\$EXTMAX"); w.xyz(10, b.x1, b.y1)
        w.g(9, "\$LIMMIN"); w.g(10, b.x0); w.g(20, b.y0)
        w.g(9, "\$LIMMAX"); w.g(10, b.x1); w.g(20, b.y1)
        w.g(9, "\$LTSCALE"); w.g(40, 1.0)
        w.g(9, "\$TEXTSTYLE"); w.g(7, "STANDARD")
        w.g(9, "\$CLAYER"); w.g(8, "0")
        w.g(0, "ENDSEC")

        w.g(0, "SECTION"); w.g(2, "TABLES")
        val lts = ltypes(prims)
        w.g(0, "TABLE"); w.g(2, "LTYPE"); w.i(70, lts.size)
        for ((name, desc, dashes) in lts) {
            w.g(0, "LTYPE"); w.g(2, name); w.i(70, 0); w.g(3, desc); w.i(72, 65); w.i(73, dashes.size)
            w.g(40, dashes.sumOf { kotlin.math.abs(it) })
            for (d in dashes) w.g(49, d)
        }
        w.g(0, "ENDTAB")
        // La «0» va siempre primero: una capa propia llamada así quedaba dos veces y AutoCAD puede no abrirlo (auditoría 2026-12-14).
        val layers = (Layers.ALL + prims.map { it.layer }).distinctBy { it.name }.filterNot { it.name == "0" }
        w.g(0, "TABLE"); w.g(2, "LAYER"); w.i(70, layers.size + 1)
        w.g(0, "LAYER"); w.g(2, "0"); w.i(70, 0); w.i(62, 7); w.g(6, Layers.CONTINUOUS)
        for (l in layers) { w.g(0, "LAYER"); w.g(2, l.name); w.i(70, 0); w.i(62, l.aci); w.g(6, l.ltype) }
        w.g(0, "ENDTAB")
        w.g(0, "TABLE"); w.g(2, "STYLE"); w.i(70, 1)
        w.g(0, "STYLE"); w.g(2, "STANDARD"); w.i(70, 0); w.g(40, 0.0); w.g(41, 1.0); w.g(50, 0.0); w.i(71, 0); w.g(42, 1.0)
        w.g(3, "romans"); w.g(4, "")
        w.g(0, "ENDTAB")
        w.g(0, "ENDSEC")

        w.g(0, "SECTION"); w.g(2, "BLOCKS"); w.g(0, "ENDSEC")

        w.g(0, "SECTION"); w.g(2, "ENTITIES")
        for (p in prims) when (p) {
            is PLine -> line(w, p)
            is PText -> if (p.s.isNotBlank()) {
                w.g(0, "TEXT"); w.g(8, p.layer.name); own(w, p); w.xyz(10, p.at.x, p.at.y); w.g(40, p.h); w.g(1, text(p.s))
                if (p.rot != 0.0) w.g(50, p.rot)
                w.g(7, "STANDARD")
                // 72 = 4: centrado a lo ancho y a lo alto en el punto 11.
                if (p.center) { w.i(72, 4); w.xyz(11, p.at.x, p.at.y) }
            }
            is PCircle -> { w.g(0, "CIRCLE"); w.g(8, p.layer.name); own(w, p); w.xyz(10, p.c.x, p.c.y); w.g(40, p.r) }
        }
        w.g(0, "ENDSEC")
        w.g(0, "EOF")
        return w.sb.toString()
    }

    private fun line(w: W, p: PLine) {
        val pts = Geom.clean(p.pts)
        if (pts.size < 2) return
        if (pts.size == 2 && !p.closed) {
            w.g(0, "LINE"); w.g(8, p.layer.name); own(w, p); w.xyz(10, pts[0].x, pts[0].y); w.xyz(11, pts[1].x, pts[1].y)
            return
        }
        // 70: 1 = cerrada; 128 = el tipo de línea sigue de un vértice al otro (si no, una línea a trazos se ve continua en tramos cortos).
        w.g(0, "POLYLINE"); w.g(8, p.layer.name); own(w, p); w.i(66, 1); w.xyz(10, 0.0, 0.0); w.i(70, (if (p.closed) 1 else 0) or 128)
        for (q in pts) { w.g(0, "VERTEX"); w.g(8, p.layer.name); w.xyz(10, q.x, q.y) }
        w.g(0, "SEQEND"); w.g(8, p.layer.name)
    }

    /** Texto de una sola línea, sin caracteres de control; «%» se escribe «%%%» (AutoCAD lee «%%d» como «°»). */
    fun text(s: String): String = s.replace(Regex("[\\p{Cntrl}]"), " ").replace("%", "%%%").take(250)

    /** Número con punto decimal, sin notación científica y sin ceros de más: 5000000.0, 3.5, 0.125. [decimals]: a lo sumo. */
    fun num(v: Double, decimals: Int = 6): String {
        if (!v.isFinite()) return "0.0"
        var s = String.format(Locale.US, "%.${decimals}f", v).trimEnd('0')
        if (s.endsWith('.')) s += "0"
        return if (s == "-0.0") "0.0" else s
    }

    private class W {
        val sb = StringBuilder()
        fun g(code: Int, v: String) { sb.append(code.toString().padStart(3)).append("\r\n").append(v).append("\r\n") }
        fun g(code: Int, v: Double) = g(code, num(v))
        fun i(code: Int, v: Int) = g(code, v.toString().padStart(6))
        fun xyz(code: Int, x: Double, y: Double) { g(code, x); g(code + 10, y); g(code + 20, 0.0) }
    }
}
