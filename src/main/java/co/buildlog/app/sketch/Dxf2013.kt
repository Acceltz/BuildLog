package co.buildlog.app.sketch

/**
 * DXF en texto, versión 2013 (AC1027), el que comparte el modo Esquema: lo abren AutoCAD y Civil 3D desde la 2013. A diferencia
 * del R12 ([Dxf]) puede llevar el sistema de coordenadas del dibujo: un objeto GEODATA en el diccionario de extensión del espacio
 * modelo (clave «ACAD_GEOGRAPHICDATA»), con la definición del sistema en el XML de Autodesk ([CsDef.autodeskXml]).
 *
 * El GEODATA es una «cuadrícula local» idéntica a la del sistema: el punto de diseño (en el dibujo) y el de referencia (en el
 * sistema) son el mismo Este y Norte, sin escala ni giro; o sea, las coordenadas del dibujo ya son las del sistema.
 *
 * Lo mínimo para AutoCAD (handles únicos, dueños que existen, $HANDSEED mayor que todos): HEADER, CLASSES, TABLES (VPORT,
 * LTYPE, LAYER, STYLE, VIEW, UCS, APPID, DIMSTYLE, BLOCK_RECORD), BLOCKS (*Model_Space y *Paper_Space), ENTITIES y OBJECTS
 * (diccionario raíz con ACAD_GROUP). Textos en UTF-8. Unidades: metros ($INSUNITS 6).
 */
object Dxf2013 {
    /** Para el GEODATA: el sistema de las coordenadas del dibujo. */
    class Geo(val crs: Crs)

    fun bytes(prims: List<Prim>, geo: Geo?, blocks: Map<Long, DxfBlocks.Info> = emptyMap(), units: Int = 6): ByteArray =
        write(prims, geo, blocks, units).toByteArray(Charsets.UTF_8)

    /**
     * [blocks] (etapa 7): lo marcado con el id de un elemento ([Prim.el]) va en un bloque propio, insertado donde está y con sus
     * atributos ([DxfBlocks]); sin [blocks] sale todo suelto, igual que antes. [units]: las unidades del dibujo ($INSUNITS; 6 = metros).
     */
    fun write(prims: List<Prim>, geo: Geo?, blocks: Map<Long, DxfBlocks.Info> = emptyMap(), units: Int = 6): String {
        val w = W()
        val blockEls = if (blocks.isEmpty()) emptyMap() else prims.filter { it.el != 0L && it.el in blocks }.groupBy { it.el }
        val loose = if (blockEls.isEmpty()) prims else prims.filter { it.el !in blockEls }
        val b = Shapes.box(prims) ?: Box(0.0, 0.0, 10.0, 10.0)
        var next = 0x20
        fun h(): String = Integer.toHexString(next++).uppercase()

        // Handles de lo que se nombra antes de escribirlo.
        val tVport = h(); val tLtype = h(); val tLayer = h(); val tStyle = h(); val tView = h(); val tUcs = h(); val tAppid = h()
        val tDim = h(); val tBlock = h()
        val brModel = h(); val brPaper = h()
        val styleStd = h(); val dimStd = h()
        val root = h(); val groups = h()
        val xdict = if (geo != null) h() else null
        val geodata = if (geo != null) h() else null

        // Todo lo demás (entradas de tablas, bloques y entidades) se escribe aparte y se le da handle al escribirlo.
        val body = W()
        fun table(name: String, handle: String, count: Int, extra: W.() -> Unit = {}, entries: W.() -> Unit) {
            body.g(0, "TABLE"); body.g(2, name); body.g(5, handle); body.g(330, "0"); body.g(100, "AcDbSymbolTable"); body.i(70, count)
            body.extra(); body.entries(); body.g(0, "ENDTAB")
        }
        fun W.record(type: String, owner: String, sub: String, handle: String = h(), handleCode: Int = 5) {
            g(0, type); g(handleCode, handle); g(330, owner); g(100, "AcDbSymbolTableRecord"); g(100, sub)
        }

        // VPORT *Active: la vista abre sobre el dibujo (no en el origen, a millones de metros).
        val c = b.center
        val vh = maxOf(b.h, b.w / 1.6, 10.0) * 1.1
        table("VPORT", tVport, 1) {
            record("VPORT", tVport, "AcDbViewportTableRecord")
            g(2, "*Active"); i(70, 0)
            g(10, 0.0); g(20, 0.0); g(11, 1.0); g(21, 1.0); g(12, c.x); g(22, c.y); g(13, 0.0); g(23, 0.0)
            g(14, 1.0); g(24, 1.0); g(15, 10.0); g(25, 10.0); g(16, 0.0); g(26, 0.0); g(36, 1.0); g(17, 0.0); g(27, 0.0); g(37, 0.0)
            g(40, vh); g(41, 1.6); g(42, 50.0); g(43, 0.0); g(44, 0.0); g(50, 0.0); g(51, 0.0)
            i(71, 0); i(72, 1000); i(73, 1); i(74, 3); i(75, 0); i(76, 0); i(77, 0); i(78, 0)
        }
        val ltypes = listOf(Triple("ByBlock", "", doubleArrayOf()), Triple("ByLayer", "", doubleArrayOf())) + Dxf.ltypes(prims)
        table("LTYPE", tLtype, ltypes.size) {
            for ((name, desc, dashes) in ltypes) {
                record("LTYPE", tLtype, "AcDbLinetypeTableRecord")
                g(2, name); i(70, 0); g(3, desc); i(72, 65); i(73, dashes.size); g(40, dashes.sumOf { kotlin.math.abs(it) })
                for (d in dashes) { g(49, d); i(74, 0) }
            }
        }
        // La «0» va siempre primero: una capa propia llamada así quedaba dos veces y AutoCAD puede no abrirlo (auditoría 2026-12-14).
        val layers = (Layers.ALL + prims.map { it.layer }).distinctBy { it.name }.filterNot { it.name == "0" }
        table("LAYER", tLayer, layers.size + 1) {
            record("LAYER", tLayer, "AcDbLayerTableRecord"); g(2, "0"); i(70, 0); i(62, 7); g(6, Layers.CONTINUOUS); i(370, -3)
            for (l in layers) { record("LAYER", tLayer, "AcDbLayerTableRecord"); g(2, l.name); i(70, 0); i(62, l.aci); g(6, l.ltype); i(370, -3) }
        }
        table("STYLE", tStyle, 1) {
            record("STYLE", tStyle, "AcDbTextStyleTableRecord", styleStd)
            g(2, "Standard"); i(70, 0); g(40, 0.0); g(41, 1.0); g(50, 0.0); i(71, 0); g(42, 1.0); g(3, "romans.shx"); g(4, "")
        }
        table("VIEW", tView, 0) {}
        table("UCS", tUcs, 0) {}
        table("APPID", tAppid, 1) { record("APPID", tAppid, "AcDbRegAppTableRecord"); g(2, "ACAD"); i(70, 0) }
        table("DIMSTYLE", tDim, 1, extra = { g(100, "AcDbDimStyleTable"); i(71, 1); g(340, dimStd) }) {
            record("DIMSTYLE", tDim, "AcDbDimStyleTableRecord", dimStd, handleCode = 105)
            g(2, "Standard"); i(70, 0); g(340, styleStd)
        }
        val brs = blockEls.keys.associateWith { h() }
        table("BLOCK_RECORD", tBlock, 2 + blockEls.size) {
            g(0, "BLOCK_RECORD"); g(5, brModel)
            if (xdict != null) { g(102, "{ACAD_XDICTIONARY"); g(360, xdict); g(102, "}") }
            g(330, tBlock); g(100, "AcDbSymbolTableRecord"); g(100, "AcDbBlockTableRecord"); g(2, "*Model_Space"); i(70, 0); i(280, 1); i(281, 0)
            record("BLOCK_RECORD", tBlock, "AcDbBlockTableRecord", brPaper); g(2, "*Paper_Space"); i(70, 0); i(280, 1); i(281, 0)
            for ((id, br) in brs) { record("BLOCK_RECORD", tBlock, "AcDbBlockTableRecord", br); g(2, blocks.getValue(id).name); i(70, 0); i(280, 1); i(281, 0) }
        }
        val tables = body.sb.toString()

        // BLOCKS
        val bw = W()
        for ((name, br, paper) in listOf(Triple("*Model_Space", brModel, false), Triple("*Paper_Space", brPaper, true))) {
            bw.g(0, "BLOCK"); bw.g(5, h()); bw.g(330, br); bw.g(100, "AcDbEntity"); if (paper) bw.i(67, 1); bw.g(8, "0")
            bw.g(100, "AcDbBlockBegin"); bw.g(2, name); bw.i(70, 0); bw.xyz(10, 0.0, 0.0); bw.g(3, name); bw.g(1, "")
            bw.g(0, "ENDBLK"); bw.g(5, h()); bw.g(330, br); bw.g(100, "AcDbEntity"); if (paper) bw.i(67, 1); bw.g(8, "0")
            bw.g(100, "AcDbBlockEnd")
        }

        // ENTITIES (todas en el espacio modelo)
        val ents = W()
        // 370: grosor de la entidad en centésimas de mm (solo el marco de la hoja, 0,70 mm); las demás, el de la capa.
        // Etapa 7: 6 y 62, el tipo de línea y el color propios (si no, los de la capa).
        fun W.ent(type: String, p: Prim, owner: String, weight: Double = 0.0) {
            g(0, type); g(5, h()); g(330, owner); g(100, "AcDbEntity"); g(8, p.layer.name)
            val lt = (p as? PLine)?.lt.orEmpty()
            if (lt.isNotEmpty()) g(6, lt)
            if (p.aci != 0) i(62, p.aci)
            if (weight > 0) i(370, Math.round(weight * 100).toInt())
        }
        // [p] en [out], corrido [d] (dentro de un bloque, relativo a su punto base) y de [owner].
        fun put(p: Prim, out: W, owner: String, d: P = P(0.0, 0.0)) {
            when (p) {
                is PLine -> {
                    val pts = Geom.clean(p.pts).map { it - d }
                    if (pts.size < 2) return
                    if (pts.size == 2 && !p.closed) {
                        out.ent("LINE", p, owner, p.weight); out.g(100, "AcDbLine"); out.xyz(10, pts[0].x, pts[0].y); out.xyz(11, pts[1].x, pts[1].y)
                    } else {
                        // 90 (vértices) va primero; 70: 1 = cerrada, 128 = el tipo de línea sigue de un vértice al otro.
                        out.ent("LWPOLYLINE", p, owner, p.weight); out.g(100, "AcDbPolyline"); out.i(90, pts.size); out.i(70, (if (p.closed) 1 else 0) or 128)
                        out.g(43, 0.0)
                        for (q in pts) { out.g(10, q.x); out.g(20, q.y) }
                    }
                }
                is PText -> if (p.s.isNotBlank()) {
                    val at = p.at - d
                    out.ent("TEXT", p, owner); out.g(100, "AcDbText"); out.xyz(10, at.x, at.y); out.g(40, p.h); out.g(1, text(p.s))
                    if (p.rot != 0.0) out.g(50, p.rot)
                    out.g(7, "Standard")
                    // 72 = 4: centrado a lo ancho y a lo alto en el punto 11.
                    if (p.center) { out.i(72, 4); out.xyz(11, at.x, at.y) }
                    out.g(100, "AcDbText"); out.i(73, 0)
                }
                is PCircle -> { val c0 = p.c - d; out.ent("CIRCLE", p, owner); out.g(100, "AcDbCircle"); out.xyz(10, c0.x, c0.y); out.g(40, p.r) }
            }
        }
        // Atributo (ATTDEF en el bloque, ATTRIB en el INSERT): [hidden] = no se ve, pero se edita en AutoCAD.
        fun W.att(type: String, owner: String, layer: String, at: P, ht: Double, value: String, rot: Double, center: Boolean, tag: String, hidden: Boolean) {
            g(0, type); g(5, h()); g(330, owner); g(100, "AcDbEntity"); g(8, layer)
            g(100, "AcDbText"); xyz(10, at.x, at.y); g(40, ht); g(1, text(value))
            if (rot != 0.0) g(50, rot)
            g(7, "Standard")
            if (center) { i(72, 4); xyz(11, at.x, at.y) }
            g(100, if (type == "ATTDEF") "AcDbAttributeDefinition" else "AcDbAttribute"); i(280, 0)
            if (type == "ATTDEF") g(3, tag.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() })
            g(2, tag); i(70, if (hidden) 1 else 0)
        }
        for (p in loose) put(p, ents, brModel)
        // Etapa 7: cada elemento de la biblioteca, su bloque (definición en BLOCKS) y su INSERT con los atributos.
        for ((id, ps) in blockEls) {
            val info = blocks.getValue(id); val br = brs.getValue(id)
            val base = when (val f = ps.first()) { is PLine -> f.pts.first(); is PText -> f.at; is PCircle -> f.c }
            val lay = (ps.firstOrNull { it !is PText } ?: ps.first()).layer.name
            val lab = ps.filterIsInstance<PText>().firstOrNull { info.label.isNotBlank() && it.s == info.label && !it.drop }
            val ht = lab?.h ?: ps.filterIsInstance<PText>().firstOrNull()?.h ?: 1.0
            bw.g(0, "BLOCK"); bw.g(5, h()); bw.g(330, br); bw.g(100, "AcDbEntity"); bw.g(8, "0")
            bw.g(100, "AcDbBlockBegin"); bw.g(2, info.name); bw.i(70, 2); bw.xyz(10, 0.0, 0.0); bw.g(3, info.name); bw.g(1, "")
            for (p in ps) if (p !== lab) put(p, bw, br, base)
            if (lab != null) bw.att("ATTDEF", br, lab.layer.name, lab.at - base, lab.h, lab.s, lab.rot, lab.center, "ROTULO", hidden = false)
            for ((tag, v) in info.attrs) bw.att("ATTDEF", br, lay, P(0.0, 0.0), ht, v, 0.0, false, tag, hidden = true)
            bw.g(0, "ENDBLK"); bw.g(5, h()); bw.g(330, br); bw.g(100, "AcDbEntity"); bw.g(8, "0"); bw.g(100, "AcDbBlockEnd")
            val ins = h()
            ents.g(0, "INSERT"); ents.g(5, ins); ents.g(330, brModel); ents.g(100, "AcDbEntity"); ents.g(8, lay)
            ents.g(100, "AcDbBlockReference"); ents.i(66, 1); ents.g(2, info.name); ents.xyz(10, base.x, base.y)
            if (lab != null) ents.att("ATTRIB", ins, lab.layer.name, lab.at, lab.h, lab.s, lab.rot, lab.center, "ROTULO", hidden = false)
            for ((tag, v) in info.attrs) ents.att("ATTRIB", ins, lay, base, ht, v, 0.0, false, tag, hidden = true)
            ents.g(0, "SEQEND"); ents.g(5, h()); ents.g(330, ins); ents.g(100, "AcDbEntity"); ents.g(8, lay)
        }

        // OBJECTS
        val objs = W()
        objs.g(0, "DICTIONARY"); objs.g(5, root); objs.g(330, "0"); objs.g(100, "AcDbDictionary"); objs.i(281, 1)
        objs.g(3, "ACAD_GROUP"); objs.g(350, groups)
        objs.g(0, "DICTIONARY"); objs.g(5, groups); objs.reactors(root); objs.g(330, root); objs.g(100, "AcDbDictionary"); objs.i(281, 1)
        if (geo != null && xdict != null && geodata != null) {
            objs.g(0, "DICTIONARY"); objs.g(5, xdict); objs.reactors(brModel); objs.g(330, brModel); objs.g(100, "AcDbDictionary")
            objs.i(280, 1); objs.i(281, 1); objs.g(3, "ACAD_GEOGRAPHICDATA"); objs.g(360, geodata)
            geoData(objs, geodata, xdict, brModel, geo.crs, c)
        }

        // HEADER al final: ya se sabe el siguiente handle libre.
        w.g(0, "SECTION"); w.g(2, "HEADER")
        w.g(9, "\$ACADVER"); w.g(1, "AC1027")
        w.g(9, "\$DWGCODEPAGE"); w.g(3, "ANSI_1252")
        w.g(9, "\$INSBASE"); w.xyz(10, 0.0, 0.0)
        w.g(9, "\$EXTMIN"); w.xyz(10, b.x0, b.y0)
        w.g(9, "\$EXTMAX"); w.xyz(10, b.x1, b.y1)
        w.g(9, "\$LIMMIN"); w.g(10, b.x0); w.g(20, b.y0)
        w.g(9, "\$LIMMAX"); w.g(10, b.x1); w.g(20, b.y1)
        w.g(9, "\$LTSCALE"); w.g(40, 1.0)
        w.g(9, "\$TEXTSTYLE"); w.g(7, "Standard")
        w.g(9, "\$CLAYER"); w.g(8, "0")
        w.g(9, "\$INSUNITS"); w.i(70, units)
        w.g(9, "\$MEASUREMENT"); w.i(70, 1)
        w.g(9, "\$LUNITS"); w.i(70, 2)
        w.g(9, "\$LUPREC"); w.i(70, 3)
        w.g(9, "\$HANDSEED"); w.g(5, Integer.toHexString(next + 0x100).uppercase())
        w.g(0, "ENDSEC")
        w.g(0, "SECTION"); w.g(2, "CLASSES")
        if (geo != null) {
            w.g(0, "CLASS"); w.g(1, "GEODATA"); w.g(2, "AcDbGeoData"); w.g(3, "ObjectDBX Classes"); w.i(90, 4095); w.i(91, 1); w.i(280, 0); w.i(281, 0)
        }
        w.g(0, "ENDSEC")
        w.g(0, "SECTION"); w.g(2, "TABLES"); w.sb.append(tables); w.g(0, "ENDSEC")
        w.g(0, "SECTION"); w.g(2, "BLOCKS"); w.sb.append(bw.sb); w.g(0, "ENDSEC")
        w.g(0, "SECTION"); w.g(2, "ENTITIES"); w.sb.append(ents.sb); w.g(0, "ENDSEC")
        w.g(0, "SECTION"); w.g(2, "OBJECTS"); w.sb.append(objs.sb); w.g(0, "ENDSEC")
        w.g(0, "EOF")
        return w.sb.toString()
    }

    /** El GEODATA (versión 2, de AutoCAD 2010 en adelante): cuadrícula local idéntica a la del sistema, con el punto [at]. */
    private fun geoData(w: W, handle: String, owner: String, model: String, crs: Crs, at: P) {
        w.g(0, "GEODATA"); w.g(5, handle); w.reactors(owner); w.g(330, owner); w.g(100, "AcDbGeoData")
        w.i(90, 2)
        w.g(330, model)
        w.i(70, 1) // cuadrícula local: el punto de referencia va en Este y Norte del sistema
        w.xyz(10, at.x, at.y) // punto de diseño (en el dibujo)
        w.xyz(11, at.x, at.y) // punto de referencia (en el sistema): el mismo
        w.g(40, 1.0); w.i(91, 6) // unidades horizontales: metros
        w.g(41, 1.0); w.i(92, 6) // verticales: metros
        w.g(210, 0.0); w.g(220, 0.0); w.g(230, 1.0) // arriba: Z
        w.g(12, 0.0); w.g(22, 1.0) // norte: Y
        w.i(95, 1) // sin escala estimada
        w.g(141, 1.0)
        w.i(294, 0); w.g(142, 0.0); w.g(143, 0.0)
        val chunks = CsDef.autodeskXml(crs).chunked(255)
        for ((k, ch) in chunks.withIndex()) w.g(if (k == chunks.lastIndex) 301 else 303, ch)
        w.g(302, ""); w.g(305, ""); w.g(306, ""); w.g(307, "")
        w.i(93, 0); w.i(96, 0)
    }

    /** Texto de una sola línea, sin caracteres de control; «%» se escribe «%%%» (AutoCAD lee «%%d» como «°»). */
    fun text(s: String): String = Dxf.text(s)

    private class W {
        val sb = StringBuilder()
        fun g(code: Int, v: String) { sb.append(code.toString().padStart(3)).append("\r\n").append(v).append("\r\n") }
        fun g(code: Int, v: Double) = g(code, Dxf.num(v))
        fun i(code: Int, v: Int) = g(code, v.toString().padStart(6))
        fun xyz(code: Int, x: Double, y: Double) { g(code, x); g(code + 10, y); g(code + 20, 0.0) }
        fun reactors(owner: String) { g(102, "{ACAD_REACTORS"); g(330, owner); g(102, "}") }
    }
}
