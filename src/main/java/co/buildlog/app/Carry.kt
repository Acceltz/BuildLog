package co.buildlog.app

import java.text.Normalizer

/**
 * Datos comunes entre los informes de un proyecto (carpeta): al crear un informe, sus textos y tablas pueden llegar llenos
 * desde el informe anterior (el más reciente por fecha) o desde el primero, para no escribir lo mismo cada día (personal,
 * avance, datos generales…).
 *
 * Reglas:
 * - Con plantilla: cada texto o tabla de la plantilla toma lo escrito en el elemento del informe de origen que tiene el mismo
 *   título (sin contar mayúsculas, tildes ni espacios de más) y el mismo tipo; si hay varios con el mismo título, en orden.
 *   Lo del origen que la plantilla no trae no se copia.
 * - Sin plantilla: se copian los textos y tablas del informe de origen, en su orden.
 * - Nunca se copian fotos, secciones de fotos (textos con diseño de fotos, como «Registro fotográfico») ni partes vacías.
 * - Lo que es de cada día queda en blanco: en las tablas, las columnas «del día» ([dailyCol]: «Cantidad del día»); en los
 *   textos, los campos «Fecha:» y «Hora…:» ([dailyField]). Lo demás se conserva tal cual: en «Avance», Actividad, Acumulado
 *   y % de avance; en «Personal y equipo», las cantidades.
 */
object Carry {
    /** De dónde se copian los datos comunes. */
    enum class From { PREVIOUS, FIRST, NONE }

    /** Informe de origen entre los del proyecto: el más reciente por fecha o el primero. */
    fun source(reports: List<ReportE>, from: From): ReportE? = when (from) {
        From.PREVIOUS -> reports.maxByOrNull { it.createdAt }
        From.FIRST -> reports.minByOrNull { it.createdAt }
        From.NONE -> null
    }

    /** Una parte que se copia: [item] (del informe de origen) llena la parte [at] de la plantilla; sin plantilla, [at] es -1. */
    data class Match(val item: ItemE, val at: Int)

    /** Partes del origen que se pueden copiar: textos que no son sección de fotos y tablas, con algo escrito. */
    fun copyable(source: List<ItemE>): List<ItemE> = source.filter {
        when (it.type) {
            "text" -> it.layout.isEmpty() && it.body.isNotBlank()
            "table" -> !TableData.parse(it.body).isBlank()
            else -> false
        }
    }

    /** Qué parte del informe de origen corresponde a cuál del nuevo (ver las reglas arriba). [template] null = sin plantilla. */
    fun matches(template: List<Components.Part>?, source: List<ItemE>): List<Match> {
        val src = copyable(source)
        if (template == null) return src.map { Match(it, -1) }
        val used = mutableSetOf<Long>()
        return template.mapIndexedNotNull { k, p ->
            if (p.table == null && p.layout.isNotEmpty()) return@mapIndexedNotNull null
            val type = if (p.table != null) "table" else "text"
            src.firstOrNull { it.id !in used && it.type == type && key(it.title) == key(p.title) }?.let { used += it.id; Match(it, k) }
        }
    }

    /** El informe nuevo: sus partes y las posiciones de las que llegaron llenas del informe de origen. */
    data class Plan(val parts: List<Components.Part>, val copied: List<Int>) {
        /** Lo que se ofrece llenar o revisar de una vez: lo copiado; si no se copió nada, sus textos y tablas (sin secciones de fotos). */
        fun review(): List<Int> = copied.ifEmpty { parts.indices.filter { parts[it].table != null || parts[it].layout.isEmpty() } }
    }

    /**
     * Las partes del informe nuevo: las de la plantilla (o ninguna) con lo copiado de [source] (vacío = no copiar).
     * [skip]: ids de los elementos del origen que no se copian (los que el usuario desmarcó).
     */
    fun plan(template: List<Components.Part>?, source: List<ItemE>, skip: Set<Long> = emptySet()): Plan {
        val ms = matches(template, source).filter { it.item.id !in skip }
        if (template == null) return Plan(ms.map { carried(it.item, Components.Part(it.item.title)) }, ms.indices.toList())
        val byAt = ms.associateBy { it.at }
        return Plan(template.mapIndexed { k, p -> byAt[k]?.let { carried(it.item, p) } ?: p }, ms.map { it.at })
    }

    /**
     * «Datos comunes (copiar de otro)» en un informe que ya existe (0.22): cada texto o tabla de [target] que sigue vacío toma lo
     * escrito en la parte de [source] con el mismo título y el mismo tipo, sin lo que es de cada día. Lo que ya tiene algo escrito, las
     * partes sin título y las secciones de fotos no se tocan. Devuelve (id del elemento de [target], lo que queda escrito en él).
     */
    fun into(target: List<ItemE>, source: List<ItemE>): List<Pair<Long, String>> {
        val src = copyable(source)
        val used = mutableSetOf<Long>()
        return target.sortedBy { it.position }.mapNotNull { t ->
            if (!blank(t) || t.title.isBlank()) return@mapNotNull null
            val s = src.firstOrNull { it.id !in used && it.type == t.type && key(it.title) == key(t.title) } ?: return@mapNotNull null
            used += s.id
            t.id to if (t.type == "table") table(TableData.parse(s.body)).json() else text(s.body)
        }
    }

    private val LABEL_ONLY = Regex("""^\s*([^:\n]{1,40}:|[-•*]|\d{1,2}[.)])\s*$""")

    /** Las líneas que traen las plantillas tal cual («Clima: soleado / nublado / lluvia»): no cuentan como escritas. */
    private val TEMPLATE_LINES by lazy {
        Components.all.flatMap { it.template + it.sections }.flatMap { it.body.lines() }.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    /**
     * ¿La parte [i] sigue sin llenar? Un texto (que no es sección de fotos) sin nada más que los rótulos de la plantilla («Contrato:»,
     * «1.», «-», sus líneas tal cual) o en blanco; una tabla sin nada escrito fuera de la primera columna (la de los aspectos o
     * recursos de la plantilla). Una lista de chequeo nunca: sus respuestas son de cada día.
     */
    fun blank(i: ItemE): Boolean = when (i.type) {
        "text" -> i.layout.isEmpty() && i.body.lines().all { it.isBlank() || LABEL_ONLY.matches(it) || it.trim() in TEMPLATE_LINES }
        "table" -> TableData.parse(i.body).let { t -> !co.buildlog.app.ui.Checklist.isChecklist(t) && t.rows.all { r -> r.drop(1).all { it.isBlank() } } }
        else -> false
    }

    /**
     * Un informe sin textos ni tablas (hecho con fotos, o en blanco) recibe todas las partes que se pueden copiar de [source], en su
     * orden y sin lo del día; uno que ya tiene partes, ninguna (solo se llenan las vacías, con [into]).
     */
    fun missing(target: List<ItemE>, source: List<ItemE>): List<Components.Part> =
        if (target.any { (it.type == "text" && it.layout.isEmpty()) || it.type == "table" }) emptyList() else plan(null, source).parts

    /** La parte [p] (título y diseño) con lo escrito en [i], sin lo que es de cada día. */
    private fun carried(i: ItemE, p: Components.Part) =
        if (i.type == "table") Components.Part(p.title, layout = p.layout, table = table(TableData.parse(i.body)))
        else Components.Part(p.title, text(i.body), p.layout)

    /** Tabla para el informe nuevo: las mismas columnas y filas, con las columnas «del día» en blanco. De una lista de chequeo, solo los aspectos: sus respuestas y observaciones son de ese día. */
    fun table(t: TableData): TableData {
        val check = co.buildlog.app.ui.Checklist.isChecklist(t)
        return TableData(t.cols, t.rows.map { r -> r.mapIndexed { k, v -> if (check && k > 0 || dailyCol(t.cols.getOrElse(k) { "" })) "" else v } })
    }

    private val FIELD = Regex("""^(\s*[^:\n]{1,40}:).*$""")

    /** Texto para el informe nuevo: en las líneas «Campo: valor» de cada día ([dailyField]) se borra el valor. */
    fun text(s: String) = s.lines().joinToString("\n") { l ->
        FIELD.matchEntire(l)?.groupValues?.get(1)?.takeIf { dailyField(it.dropLast(1)) } ?: l
    }

    /** Columna de lo hecho ese día («Cantidad del día», «Avance de hoy», «Rendimiento diario»): en el informe nuevo va en blanco. */
    fun dailyCol(c: String): Boolean = norm(c).let { n -> "del dia" in n || "de hoy" in n || "diari" in n || n.split(' ').contains("hoy") }

    /** Campo de un texto que cambia cada día: «Fecha», «Hora de inicio», «Anotaciones del día». «Horario de trabajo» no. */
    fun dailyField(label: String): Boolean = norm(label).let { n -> n.substringBefore(' ') in setOf("fecha", "hora") || dailyCol(n) }

    /** Título para comparar: sin mayúsculas, tildes ni espacios de más. */
    fun key(title: String) = norm(title)

    private val MARKS = Regex("\\p{Mn}+")
    private fun norm(s: String) = MARKS.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "").trim().replace(Regex("\\s+"), " ")

    /** Lo recién copiado en un informe, para ofrecer revisarlo (o llenarlo) de una vez. [from]: de qué informe ("" = de ninguno). */
    data class Fresh(val reportId: Long, val items: List<Long>, val from: String)
}
