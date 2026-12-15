package co.buildlog.app.sketch

import co.buildlog.app.Limits
import org.json.JSONArray
import org.json.JSONObject

/** Largo máximo de un dato del plano (entidad, contrato, nombres, notas). */
const val PLAN_FIELD = 120

/** Una revisión del plano: número (desde 1), fecha («dd/MM/aaaa») y qué cambió. */
data class Rev(val n: Int, val date: String, val desc: String)

/**
 * Datos del plano que no salen solos (los demás campos de la marquilla salen del esquema, de Configuración › Empresa y de la
 * fecha). Todo vacío es el valor de fábrica: un esquema sin estos datos se guarda igual que en la 0.16.
 */
data class PlanInfo(
    /** 1. Entidad o cliente (IDU, INVIAS, alcaldía…). */
    val entity: String = "",
    /** 2. Contrato No. (el proyecto es [Sketch.project]). */
    val contract: String = "",
    /** 3. Contratista o interventoría; vacío = la empresa de Configuración › Empresa. */
    val contractor: String = "",
    /** 5. Dirección o municipio (las abscisas salen solas de los ejes). */
    val location: String = "",
    /** 6. Propósito: [Purpose.key]. */
    val purpose: String = Purpose.RECORD.key,
    /** 7. Número del plano («JP-003»); vacío = se asigna al abrir el esquema. */
    val number: String = "",
    /** 11. Revisó y aprobó (nombre y cargo); vacíos = casillas para firmar. */
    val reviewer: String = "",
    val approver: String = "",
    /** 12. Revisiones, la última es la vigente; vacía = «Rev 1 · Primera emisión». */
    val revs: List<Rev> = emptyList(),
    /** 13. Notas propias (hasta 3 líneas), debajo de la nota fija. */
    val notes: List<String> = emptyList(),
    /** Hoja: [Paper.key]. */
    val paper: String = Paper.CARTA.key,
    /** Interventoría (etapa 2: llega de los datos del proyecto); vacía = no sale en la marquilla. */
    val supervisor: String = "",
    /** Sigla del proyecto («AC9»); sale junto al nombre del proyecto en la marquilla. */
    val code: String = "",
) {
    val rev: Int get() = revs.lastOrNull()?.n ?: 1

    /** Los datos del proyecto ([ProjectInfo], etapa 2) donde los del plano están vacíos. */
    fun withInfo(i: co.buildlog.app.ProjectInfo): PlanInfo = copy(
        entity = entity.ifBlank { i.entity }, contract = contract.ifBlank { i.contract }, contractor = contractor.ifBlank { i.contractor },
        location = location.ifBlank { i.town }, supervisor = supervisor.ifBlank { i.supervisor }, code = code.ifBlank { i.code })

    /**
     * Los datos del proyecto cambiaron de [old] a [new]: cada dato del plano que estaba vacío o igual al del proyecto toma el nuevo;
     * lo que el usuario cambió en el plano (distinto del dato del proyecto) se respeta.
     */
    fun reproject(old: co.buildlog.app.ProjectInfo, new: co.buildlog.app.ProjectInfo): PlanInfo {
        fun f(mine: String, o: String, n: String) = if (mine.isBlank() || mine == o) n else mine
        return copy(entity = f(entity, old.entity, new.entity), contract = f(contract, old.contract, new.contract),
            contractor = f(contractor, old.contractor, new.contractor), location = f(location, old.town, new.town),
            supervisor = f(supervisor, old.supervisor, new.supervisor), code = f(code, old.code, new.code))
    }

    /** Lo que es del proyecto (entidad, contrato, contratista, localización, interventoría y sigla), tomado de [prev] donde esté vacío. */
    fun withProject(prev: PlanInfo?): PlanInfo = if (prev == null) this else copy(
        entity = entity.ifBlank { prev.entity }, contract = contract.ifBlank { prev.contract },
        contractor = contractor.ifBlank { prev.contractor }, location = location.ifBlank { prev.location },
        supervisor = supervisor.ifBlank { prev.supervisor }, code = code.ifBlank { prev.code })
}

/** Para qué es el plano (se escribe en grande en la marquilla). */
enum class Purpose(val key: String, val label: String, val text: String) {
    RECORD("registro", "Registro de obra (lo que se hizo)", "REGISTRO DE OBRA"),
    EXECUTION("ejecucion", "Para ejecución (lo que se va a hacer)", "PARA EJECUCIÓN"),
    DRAFT("borrador", "Borrador", "BORRADOR");

    companion object { fun of(k: String) = entries.firstOrNull { it.key == k } ?: RECORD }
}

/** Hojas del plano, horizontales, en milímetros. */
enum class Paper(val key: String, val label: String, val w: Double, val h: Double) {
    CARTA("carta", "Carta (216 × 279 mm)", 279.4, 215.9),
    OFICIO("oficio", "Oficio (216 × 330 mm)", 330.0, 216.0),
    /** El papel de fábrica del PDF del informe (etapa 2: el plano va dentro del informe, en su mismo papel). */
    A4("a4", "A4 (210 × 297 mm)", 297.0, 210.0),
    MEDIO("medio", "½ pliego (500 × 700 mm)", 700.0, 500.0),
    PLIEGO("pliego", "Pliego (700 × 1000 mm)", 1000.0, 700.0);

    /** Nombre corto para «imprimir al 100 % en carta». */
    val short get() = when (this) { CARTA -> "carta"; OFICIO -> "oficio"; A4 -> "A4"; MEDIO -> "½ pliego"; PLIEGO -> "pliego" }

    companion object {
        fun of(k: String) = entries.firstOrNull { it.key == k } ?: CARTA
        /** La hoja del papel del PDF del informe ([co.buildlog.app.PdfSettings.paper]: CARTA, OFICIO o A4). */
        fun forReport(paper: String) = when (paper) { "CARTA" -> CARTA; "OFICIO" -> OFICIO; else -> A4 }
    }
}

/** Los datos del plano en el JSON del esquema (solo lo que no está vacío). */
object PlanJson {
    private fun cut(s: String) = Limits.cut(s, PLAN_FIELD)

    fun write(p: PlanInfo): JSONObject = JSONObject().apply {
        fun str(k: String, v: String) { if (v.isNotEmpty()) put(k, v) }
        str("entity", p.entity); str("contract", p.contract); str("contractor", p.contractor); str("location", p.location)
        if (p.purpose != Purpose.RECORD.key) put("purpose", p.purpose)
        str("number", p.number); str("reviewer", p.reviewer); str("approver", p.approver)
        if (p.revs.isNotEmpty()) put("revs", JSONArray().apply { p.revs.forEach { put(JSONObject().put("n", it.n).put("date", it.date).put("desc", it.desc)) } })
        if (p.notes.isNotEmpty()) put("notes", JSONArray(p.notes))
        if (p.paper != Paper.CARTA.key) put("paper", p.paper)
        str("supervisor", p.supervisor); str("code", p.code)
    }

    fun read(o: JSONObject?): PlanInfo {
        if (o == null) return PlanInfo()
        val revs = o.optJSONArray("revs")?.let { a ->
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { r -> Rev(r.optInt("n", i + 1).coerceIn(1, 999), cut(r.optString("date")), cut(r.optString("desc"))) } }
        }.orEmpty().takeLast(50)
        val notes = o.optJSONArray("notes")?.let { a -> (0 until a.length()).map { cut(a.optString(it)) } }.orEmpty().filter { it.isNotBlank() }.take(3)
        return PlanInfo(cut(o.optString("entity")), cut(o.optString("contract")), cut(o.optString("contractor")), cut(o.optString("location")),
            Purpose.of(o.optString("purpose")).key, cut(o.optString("number")), cut(o.optString("reviewer")), cut(o.optString("approver")),
            revs, notes, Paper.of(o.optString("paper")).key, cut(o.optString("supervisor")),
            Limits.cut(o.optString("code"), co.buildlog.app.ProjectInfo.CODE))
    }
}

/** Número del plano: iniciales de quien lo elabora y un consecutivo por proyecto («JP-003»). */
object PlanNumber {
    private val TITLES = setOf("ing", "arq", "dr", "dra", "sr", "sra", "tec", "tecn", "topog", "mg", "msc", "esp")

    /**
     * Iniciales de [author]: sin títulos («Ing.», «Arq.»); con dos palabras o tres (nombre y apellidos), la primera letra de las
     * dos primeras; con cuatro o más (dos nombres y dos apellidos), la del primer nombre y la del primer apellido. Sin nombre: «BL».
     */
    fun initials(author: String): String {
        val words = author.split(Regex("[\\s,]+")).map { it.trim() }.filter { w ->
            w.isNotEmpty() && w.first().isLetter() && !w.endsWith(".") && w.lowercase().trimEnd('.') !in TITLES
        }
        val pick = when {
            words.isEmpty() -> return "BL"
            words.size == 1 -> listOf(words[0])
            words.size <= 3 -> listOf(words[0], words[1])
            else -> listOf(words[0], words[2])
        }
        val s = if (pick.size == 1) pick[0].take(2) else pick.joinToString("") { it.take(1) }
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").uppercase()
    }

    /**
     * El siguiente número con [initials] entre los planos de [taken] (los números ya usados en el mismo proyecto) y [mark] (el
     * mayor que se llegó a usar, aunque ese plano ya no esté).
     */
    fun next(initials: String, taken: List<String>, mark: Int = 0): String {
        val re = Regex("^" + Regex.escape(initials) + "-(\\d+)$", RegexOption.IGNORE_CASE)
        val n = maxOf(taken.mapNotNull { re.find(it.trim())?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0, mark)
        return initials + "-" + String.format(java.util.Locale.US, "%03d", n + 1)
    }

    /**
     * Número para [s] entre [all] (los esquemas guardados): consecutivo del mismo proyecto: por el id del proyecto si los dos lo
     * tienen (un plano de antes de renombrarlo sigue contando); si no, por el nombre, sin mayúsculas. [mark]: el mayor número que
     * se usó con esas iniciales en el proyecto ([markKeys]); así un plano borrado del todo no deja su número libre.
     */
    fun forSketch(s: Sketch, all: List<Sketch>, author: String, mark: Int = 0): String {
        val key = s.project.trim().lowercase()
        fun same(o: Sketch) = if (s.groupId != null && o.groupId != null) o.groupId == s.groupId else o.project.trim().lowercase() == key
        return next(initials(author), all.filter { it.id != s.id && same(it) }.map { it.plan.number }, mark)
    }

    private val NUMBER = Regex("^([A-Za-z]{1,8})-(\\d{1,6})$")

    /** Dónde se anota el número de [s] («JP-003»): por el id del proyecto, si tiene, y por el nombre; vacío si no es de ese estilo. */
    fun marksOf(s: Sketch): List<Pair<String, Int>> {
        val m = NUMBER.matchEntire(s.plan.number.trim()) ?: return emptyList()
        val n = m.groupValues[2].toInt()
        return markKeys(s, m.groupValues[1].uppercase()).map { it to n }
    }

    /** Las claves del mayor número usado con [initials] en el proyecto de [s]: «g<id>|JP» (si tiene id) y «n<nombre>|JP». */
    fun markKeys(s: Sketch, initials: String): List<String> =
        listOfNotNull(s.groupId?.let { "g$it|$initials" }, "n" + s.project.trim().lowercase() + "|" + initials)
}
