package co.buildlog.app.sketch.dxfin

import java.util.Locale

/**
 * «Lo que el plano no muestra» (0.20.0): lo que el lector saltó, con nombres que entiende el residente, y el pedido para la oficina.
 * La lista sale de [DxfInfo] (lo que el lector de verdad saltó): cuando el lector aprenda a dibujar algo, deja de salir solo.
 */
object PlanMissing {
    /** Una fila: el nombre para el usuario, cuántas hay y, a veces, un consejo. */
    class Item(val name: String, val count: Int, val note: String? = null)

    /** [more]: cuántas referencias externas más faltan sin nombre (por el tope); las de bloques van en su fila. */
    class Summary(val xrefs: List<String>, val items: List<Item>, val blocks: List<String> = emptyList(), val more: Int = 0) {
        val isEmpty get() = xrefs.isEmpty() && items.isEmpty() && more == 0
        /** Lo que se cuenta en el aviso «N cosas no se ven»: cada plano pegado que falta cuenta una. */
        val total get() = xrefs.size + more + items.sumOf { it.count }
        fun item(name: String) = items.firstOrNull { it.name == name }
        val hasSheets get() = item(SHEETS) != null
        val hasCivil get() = item(CIVIL) != null
    }

    const val SHEETS = "Hojas"
    const val CIVIL = "Objetos de Civil 3D"
    const val OTHERS = "Otros objetos"
    const val PARTS = "Partes del dibujo que no vienen en el archivo"
    /**
     * Desde la 0.24.0 la app dibuja los objetos de Civil 3D con el dibujo que guardan dentro del plano; los que quedan aquí se
     * guardaron sin él (PROXYGRAPHICS en 0) o lo traen dañado.
     */
    const val CIVIL_TIP = "Se guardaron sin su dibujo. Se ven si en el PC se guarda el plano con PROXYGRAPHICS en 1, o si se exporta a " +
        "AutoCAD (comando AeccExportCivilDrawing)."

    private val NAMES = mapOf(
        "MULTILEADER" to "Notas con flecha", "MLEADER" to "Notas con flecha", "WIPEOUT" to "Tapas de fondo",
        "IMAGE" to "Imágenes pegadas", "OLE2FRAME" to "Objetos de otros programas", "OLEFRAME" to "Objetos de otros programas",
        "MLINE" to "Líneas múltiples", "ACAD_TABLE" to "Tablas", "TABLE" to "Tablas", "TOLERANCE" to "Tolerancias",
        "REGION" to "Sólidos 3D", "3DSOLID" to "Sólidos 3D", "BODY" to "Sólidos 3D", "SURFACE" to "Sólidos 3D",
        "MALLA" to "Mallas 3D", "MESH" to "Mallas 3D", "RAY" to "Líneas sin fin", "XLINE" to "Líneas sin fin",
    )

    fun of(info: DxfInfo): Summary {
        val grouped = LinkedHashMap<String, Int>()
        var civil = 0; var others = 0
        for ((k, n) in info.skipped.entries.sortedByDescending { it.value }) {
            val u = k.uppercase()
            val nice = NAMES[u]
            when {
                u.startsWith("AECC") -> civil += n
                nice != null -> grouped[nice] = (grouped[nice] ?: 0) + n
                else -> others += n
            }
        }
        val items = ArrayList<Item>()
        for ((name, n) in grouped.entries.sortedByDescending { it.value }) items += Item(name, n)
        if (info.paperSpace > 0) items += Item(SHEETS, info.paperSpace, "Cosas dibujadas en las presentaciones; el plano muestra solo el espacio modelo.")
        if (civil > 0) items += Item(CIVIL, civil, CIVIL_TIP)
        if (others > 0) items += Item(OTHERS, others)
        // Bloques que se usan y no vienen en el archivo; los nombres de más (tope) se cuentan aparte: «y N más». Lo mismo con las
        // referencias externas, cada uno con su cuenta.
        val blocks = info.missingBlocks.map { shortName(it) }
        if (blocks.isNotEmpty()) items.add(0, Item(PARTS, blocks.size + info.missingMore, names(blocks, info.missingMore)))
        return Summary(info.xrefs.map { shortName(it) }, items, blocks, info.xrefsMore)
    }

    /** ««A», «B» y 3 más». */
    private fun names(l: List<String>, more: Int) = l.joinToString(", ") { "«$it»" } + if (more > 0) " y ${fmt(more)} más" else ""

    /** Los avisos de bloques y referencias externas que faltan: ya van en la hoja, no en el cuadro «Plano de fondo». */
    private val MISSING_WARNINGS = listOf("Falta el bloque", "El plano usa la referencia externa", "Y faltan otros")

    /** Los avisos de la lectura que sí van en el cuadro «Plano de fondo» (límites, partes dañadas…). */
    fun dialogWarnings(info: DxfInfo): List<String> = info.warnings.filter { w -> MISSING_WARNINGS.none { w.startsWith(it) } }

    /** La línea del cuadro «Plano de fondo» (nula si no falta nada). */
    fun dialogLine(m: Summary): String? = m.total.takeIf { it > 0 }?.let { if (it == 1) "1 cosa de este plano no se ve." else "${fmt(it)} cosas de este plano no se ven." }

    /** Miles con punto: 12.345. */
    fun fmt(n: Int) = String.format(Locale.US, "%,d", n).replace(',', '.')

    /** El plano ya leído a la vista: «Se leyeron 12.345 cosas que se dibujan, en menos de un segundo.» */
    fun readLine(drawn: Int, ms: Long): String {
        val t = if (ms < 1000) "menos de un segundo" else String.format(Locale("es", "CO"), "%.1f segundos", ms / 1000.0)
        return "Se leyeron ${fmt(drawn)} cosas que se dibujan, en $t."
    }

    /** Solo el nombre del archivo, sin carpetas (las del teléfono o las de la oficina no le sirven a nadie). */
    fun shortName(s: String) = s.substringAfterLast('/').substringAfterLast('\\').trim()

    /** Texto listo para mandar a la oficina. La app no lo envía: el usuario lo copia. */
    fun request(m: Summary, file: String, pdfSheets: Boolean): String {
        val sb = StringBuilder("Hola. Abrí el plano «${shortName(file)}» en el celular y le faltan cosas:")
        for (x in m.xrefs) sb.append("\n- Falta el plano pegado «$x». Por favor mándenlo, o guarden el plano con todo unido (comando UNIR o eTransmit).")
        if (m.more > 0) sb.append("\n- Y faltan otros ${fmt(m.more)} planos pegados.")
        if (m.hasCivil) sb.append("\n- Trae objetos de Civil 3D que se guardaron sin su dibujo y no se ven. Por favor guarden el plano con PROXYGRAPHICS en 1, " +
            "o expórtenlo a AutoCAD (comando AeccExportCivilDrawing), y mándenmelo de nuevo.")
        if (m.blocks.isNotEmpty()) sb.append("\n- Faltan partes del dibujo (").append(m.items.first { it.name == PARTS }.note).append("): por favor revisen el archivo y mándenmelo de nuevo.")
        val other = m.items.filter { it.name != SHEETS && it.name != CIVIL && it.name != PARTS }
        if (other.isNotEmpty()) sb.append("\n- Tampoco se ven: ").append(other.joinToString(", ") { "${it.name.replaceFirstChar { c -> c.lowercase() }} (${it.count})" }).append(".")
        if (pdfSheets && m.hasSheets) sb.append("\n- Por favor mándenme también el PDF de las hojas.")
        else if (m.hasSheets) sb.append("\n- Las hojas (presentaciones) no se ven.")
        return sb.append("\nGracias.").toString()
    }
}
