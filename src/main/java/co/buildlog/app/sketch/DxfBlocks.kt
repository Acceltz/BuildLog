package co.buildlog.app.sketch

/**
 * Bloques reales de AutoCAD para los elementos de la biblioteca (etapa 7, pedido del usuario: «van a ser bloques reales de autocad
 * con anotaciones que yo pueda modificar»). En el DXF 2013 cada calzada, andén, eje, zapata, columna, viga, pedestal, caja, lote o
 * mojón va como un bloque propio (su dibujo dentro) insertado donde está, con atributos: el rótulo que se ve (ROTULO) y, sin verse,
 * TIPO, NOMBRE y sus medidas. En AutoCAD se cambian con doble clic (editor de atributos) y salen en «Extracción de datos».
 * Con «Bloques de AutoCAD» apagado en Configuración el DXF sale como antes: todo suelto.
 */
object DxfBlocks {
    /** Lo de un elemento: el nombre del bloque, el texto que se ve y pasa a ser el atributo ROTULO, y los demás atributos. */
    class Info(val name: String, val label: String, val attrs: List<Pair<String, String>>)

    /** Los tipos que salen como bloque. */
    fun blocky(k: Kind) = k.predefined || k == Kind.POINT

    /** Un bloque por elemento de la biblioteca, por su id. */
    fun of(s: Sketch): Map<Long, Info> {
        val used = HashSet<String>()
        val out = LinkedHashMap<Long, Info>()
        for (e in s.els) {
            if (!blocky(e.kind)) continue
            val base = clean("BL-" + Blocks.title(e.kind).uppercase() + "-" + e.name.ifBlank { e.id.toString() })
            var name = base
            var i = 2
            while (!used.add(name.uppercase())) name = base + "-" + i++
            out[e.id] = Info(name, label(e), attrs(e))
        }
        return out
    }

    /** El texto del rótulo que dibuja el elemento (el que se vuelve atributo visible). */
    private fun label(e: El): String = if (e.kind == Kind.AXIS) e.name else Shapes.label(e)

    private fun m(v: Double) = Geom.num(v, 2)

    /** TIPO, NOMBRE y las medidas que tiene cada tipo (las mismas de «Medidas» en la app). */
    fun attrs(e: El): List<Pair<String, String>> {
        val a = ArrayList<Pair<String, String>>()
        a += "TIPO" to Blocks.title(e.kind)
        a += "NOMBRE" to e.name
        when (e.kind) {
            Kind.ROAD -> {
                a += "CARRILES" to e.lanes.toString(); a += "ANCHO_CARRIL" to m(e.w)
                a += "BERMAS" to if (e.berm) "SI" else "NO"; if (e.berm) a += "ANCHO_BERMA" to m(e.bw)
                a += "LARGO" to m(Geom.length(Curves.of(e)))
            }
            Kind.WALK -> { a += "ANCHO" to m(e.w); if (e.d > 0) a += "ESPESOR" to m(e.d); a += "LARGO" to m(Geom.length(Curves.of(e))) }
            Kind.AXIS -> { a += "ABSCISA_INICIAL" to Geom.abscisa(e.k0); a += "ABSCISADO_CADA" to m(e.step); a += "LARGO" to m(Geom.length(Curves.of(e))) }
            Kind.BEAM -> { a += "ANCHO" to m(e.w); if (e.d > 0) a += "ALTO" to m(e.d); a += "LARGO" to m(Geom.length(e.pts)) }
            Kind.FOOTING, Kind.COLUMN, Kind.PEDESTAL, Kind.PIT, Kind.RECT -> {
                a += "ANCHO" to m(e.w); a += "LARGO" to m(e.len)
                if (e.kind != Kind.RECT && e.d > 0) a += depthLabel(e.kind).uppercase() to m(e.d)
                if (e.rot != 0.0) a += "GIRO" to m(e.rot)
            }
            else -> {}
        }
        e.ks?.let { a += "ABSCISA" to Geom.abscisa(it) }
        return a
    }

    /** Nombre aceptado por AutoCAD: sin < > / \ " : ; ? * | , = ` y sin espacios a los lados. */
    fun clean(s: String): String = s.trim().replace(Regex("[<>/\\\\\":;?*|,=`]"), "_").replace(Regex("\\s+"), "_").take(200)
}

/** [p] marcado como parte del elemento [id] (para armar su bloque al escribir el DXF). */
fun Prim.tagged(id: Long): Prim = when (this) {
    is PLine -> copy(el = id)
    is PText -> copy(el = id, alt = alt.map { it.copy(el = id) })
    is PCircle -> copy(el = id)
}
