package co.buildlog.app.sketch

import java.util.Locale

/**
 * Los elementos predibujados como bloques (etapa 7, pedido del usuario: «van a ser bloques reales de autocad con anotaciones que
 * yo pueda modificar y usar en el autocad original»). Aquí: cuáles son, sus medidas de fábrica y sus atributos (etiqueta de AutoCAD
 * → valor). El DXF 2013 los escribe como BLOCK con ATTDEF e INSERT con ATTRIB ([Dxf2013]); en AutoCAD se cambian con doble clic.
 */
object Blocks {
    /** Los de la biblioteca, en el orden del menú «Bloques». */
    val KINDS = listOf(Kind.ROAD, Kind.WALK, Kind.AXIS, Kind.FOOTING, Kind.COLUMN, Kind.BEAM, Kind.PEDESTAL, Kind.PIT, Kind.RECT, Kind.POINT)

    fun isBlock(k: Kind) = k in KINDS

    /** Nombre en la biblioteca (el rectángulo es el lote y el punto, el mojón). */
    fun title(k: Kind) = when (k) { Kind.RECT -> "Lote"; Kind.POINT -> "Mojón"; else -> k.label }

    /** Medidas de fábrica de un elemento nuevo de [k] (las de la app; la biblioteca puede guardar otras). */
    fun factory(k: Kind, base: El): El = when (k) {
        Kind.ROAD -> base.copy(w = 3.5, lanes = 2, berm = true, bw = 1.0)
        Kind.WALK -> base.copy(w = 2.0, d = 0.1)
        Kind.RECT -> base.copy(w = 10.0, len = 20.0)
        Kind.AXIS -> base.copy(step = 20.0, k0 = 0.0)
        Kind.FOOTING -> base.copy(w = 1.5, len = 1.5, d = 0.4)
        Kind.COLUMN -> base.copy(w = 0.3, len = 0.3, d = 3.0)
        Kind.BEAM -> base.copy(w = 0.3, d = 0.4)
        Kind.PEDESTAL -> base.copy(w = 0.4, len = 0.4, d = 1.0)
        Kind.PIT -> base.copy(w = 0.8, len = 0.8, d = 1.0)
        else -> base
    }

    /** Número para un atributo: punto decimal y sin ceros de más («3.5», «0.40» → «0.4»). */
    fun n(v: Double): String = String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }

    /**
     * Los atributos de [e] en el orden en que salen: NOMBRE, sus medidas y su ABSCISA ([station]: la escrita o la calculada; nula =
     * vacía). Las etiquetas no llevan espacios ni tildes (AutoCAD las pide así).
     */
    fun attrs(e: El, station: Double?): List<Pair<String, String>> {
        val l = Geom.length(Curves.of(e))
        val out = mutableListOf("NOMBRE" to e.name)
        when (e.kind) {
            Kind.ROAD -> {
                out += "CARRILES" to e.lanes.toString(); out += "ANCHO_CARRIL" to n(e.w); out += "BERMAS" to if (e.berm) "SI" else "NO"
                out += "ANCHO_BERMA" to (if (e.berm) n(e.bw) else "0"); out += "ANCHO_TOTAL" to n(2 * Shapes.outer(e)); out += "LARGO" to n(l)
            }
            Kind.WALK -> { out += "ANCHO" to n(e.w); out += "ESPESOR" to n(e.d); out += "LARGO" to n(l) }
            Kind.AXIS -> { out += "ABSCISA_INICIAL" to Geom.abscisa(e.k0); out += "ABSCISADO_CADA" to n(e.step); out += "LARGO" to n(l) }
            Kind.FOOTING -> { out += "ANCHO" to n(e.w); out += "LARGO" to n(e.len); out += "ESPESOR" to n(e.d) }
            Kind.COLUMN, Kind.PEDESTAL -> { out += "ANCHO" to n(e.w); out += "LARGO" to n(e.len); out += "ALTO" to n(e.d) }
            Kind.BEAM -> { out += "ANCHO" to n(e.w); out += "ALTO" to n(e.d); out += "LARGO" to n(l) }
            Kind.PIT -> { out += "ANCHO" to n(e.w); out += "LARGO" to n(e.len); out += "PROFUNDIDAD" to n(e.d) }
            Kind.RECT -> { out += "ANCHO" to n(e.w); out += "LARGO" to n(e.len); out += "AREA" to n(e.w * e.len) }
            Kind.POINT -> { out += "ESTE" to n(e.pts[0].x); out += "NORTE" to n(e.pts[0].y) }
            else -> {}
        }
        if (e.kind != Kind.AXIS) out += "ABSCISA" to (station?.let { Geom.abscisa(it) } ?: "")
        return out
    }

    /** Lo que dice cada atributo en AutoCAD (el «prompt» del ATTDEF). */
    fun prompt(tag: String): String = when (tag) {
        "NOMBRE" -> "Nombre"; "CARRILES" -> "Carriles"; "ANCHO_CARRIL" -> "Ancho de cada carril (m)"; "BERMAS" -> "Bermas (SI/NO)"
        "ANCHO_BERMA" -> "Ancho de cada berma (m)"; "ANCHO_TOTAL" -> "Ancho total (m)"; "LARGO" -> "Largo (m)"; "ANCHO" -> "Ancho (m)"
        "ESPESOR" -> "Espesor (m)"; "ALTO" -> "Alto (m)"; "PROFUNDIDAD" -> "Profundidad (m)"; "AREA" -> "Área (m2)"
        "ABSCISA_INICIAL" -> "Abscisa inicial"; "ABSCISADO_CADA" -> "Abscisado cada (m)"; "ABSCISA" -> "Abscisa"
        "ESTE" -> "Este (m)"; "NORTE" -> "Norte (m)"; else -> tag
    }

    /**
     * Nombre del bloque en el DXF. Zapatas, columnas, pedestales y cajas de iguales medidas comparten bloque (se insertan girados);
     * lo demás tiene forma única y lleva su propio bloque con el número del elemento.
     */
    fun name(e: El): String {
        val tipo = when (e.kind) {
            Kind.ROAD -> "CALZADA"; Kind.WALK -> "ANDEN"; Kind.AXIS -> "EJE"; Kind.FOOTING -> "ZAPATA"; Kind.COLUMN -> "COLUMNA"
            Kind.BEAM -> "VIGA"; Kind.PEDESTAL -> "PEDESTAL"; Kind.PIT -> "CAJA"; Kind.RECT -> "LOTE"; Kind.POINT -> "MOJON"; else -> "ELEMENTO"
        }
        return if (shared(e.kind)) "BL_${tipo}_${n(e.w)}x${n(e.len)}x${n(e.d)}" else "BL_${tipo}_${e.id}"
    }

    /** El bloque se comparte entre elementos de iguales medidas (se dibuja centrado en su punto, sin giro, y se inserta girado). */
    fun shared(k: Kind) = k == Kind.FOOTING || k == Kind.COLUMN || k == Kind.PEDESTAL || k == Kind.PIT

    /** «2 carriles de 3,50 m, bermas de 1,00 m» y lo así: las medidas de [e] para la biblioteca. */
    fun summary(e: El): String = attrs(e, null).filter { (t, v) -> t != "NOMBRE" && t != "ABSCISA" && t != "LARGO" && t != "AREA" && t != "ESTE" && t != "NORTE" && v.isNotBlank() }
        .joinToString(" · ") { (t, v) -> prompt(t).substringBefore(" (").lowercase() + " " + v }
}
