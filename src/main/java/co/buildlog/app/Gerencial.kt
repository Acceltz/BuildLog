package co.buildlog.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * «Gerencial» (0.32.0): el resumen de cada contrato que arma la oficina (BuildDesk). Aquí no se calcula nada: color, motivos, cifras y
 * textos llegan listos; solo se escoge lo de hoy, se juntan las dos portadas (la de plata llega aparte, a quien la ve) y se ordena.
 * Todo texto es de otras personas: se pinta como texto. Sin Android, salvo [on] y [sample]: se prueba en el PC (GerencialTest).
 */
object Gerencial {
    /** Versión de las filas que esta app entiende; una mayor no se pinta y se pide actualizar. */
    const val VERSION = 1
    private val BOGOTA: ZoneId = ZoneId.of("America/Bogota")
    fun today(): LocalDate = LocalDate.now(BOGOTA)

    /** El color, siempre con su palabra; el orden es de lo peor a lo mejor. [NONE]: hay algo que contar, pero no cambia el color. */
    enum class Light(val label: String) { RED("Rojo"), AMBER("Amarillo"), GRAY("Sin datos"), GREEN("Bien"), NONE("") }

    data class Reason(val light: Light, val text: String, val part: String)
    data class Next(val date: LocalDate, val text: String, val part: String)
    data class Progress(val planned: Double, val done: Double)
    data class Step(val name: String, val date: LocalDate?, val done: Boolean)
    data class Line(val title: String, val sub: String, val light: Light, val steps: List<Step>)
    data class Part(val key: String, val order: Int, val title: String, val light: Light, val text: String, val figures: List<Pair<String, String>>,
                    val lines: List<Line>, val more: Int)

    /** Un contrato como se ve [today]. [stale]: la oficina lleva días sin revisarlo; [hidden]: motivos que su rol no ve; [money]: su rol ve plata; [update]: trae algo que esta versión no entiende. */
    data class Contract(val id: String, val code: String, val name: String, val side: String, val place: String, val state: String, val ends: LocalDate?,
                        val asOf: LocalDate?, val stale: Boolean, val light: Light, val reasons: List<Reason>, val hidden: Int, val more: Int, val progress: Progress?,
                        val next: List<Next>, val findings: Int, val missing: String, val money: Boolean, val due: Double?, val parts: List<Part>, val update: Boolean) {
        /** Ni la portada se entiende: hay que actualizar la app. */
        val unread get() = update && code.isEmpty() && asOf == null
    }

    /** Las filas ([rows], como bajan del servidor) de cada contrato, vistas el día [today]; lo peor primero. */
    fun read(rows: JSONArray, today: LocalDate): List<Contract> = read(objects(rows), today)
    fun read(rows: List<JSONObject>, today: LocalDate): List<Contract> = rows.groupBy { str(it, "contrato_id") }.mapNotNull { (id, l) -> contract(id, l, today) }
        .sortedWith(compareBy({ it.light }, { TeamRules.norm(it.name) }))

    private fun contract(id: String, rows: List<JSONObject>, today: LocalDate): Contract? {
        val known = rows.filter { (it.optJSONObject("datos") ?: return@filter false).optInt("v", 1) <= VERSION }
        fun cover(money: Boolean) = known.firstOrNull { str(it, "clave") == "portada" && it.optBoolean("plata") == money }?.getJSONObject("datos")
        val update = known.size < rows.size
        // Si la portada de plata llegó, su rol la ve, aunque esta versión no la entienda.
        val sees = rows.any { str(it, "clave") == "portada" && it.optBoolean("plata") }
        val p = cover(false) ?: return if (!update) null else Contract(id, "", "Contrato por actualizar", "", "", "", null, null, false, Light.NONE, emptyList(), 0, 0, null, emptyList(), 0, "", false, null, emptyList(), true)
        val m = cover(true)
        val day = day(p, today); val moneyDay = m?.let { day(it, today) }
        val stale = date(p, "fresco_hasta")?.let { today > it } == true
        val light = light(str(day, "color")).let { if (it == Light.NONE || stale && it == Light.GREEN) Light.GRAY else it }
        fun reasons(d: JSONObject?) = objects(d?.optJSONArray("motivos")).map { Reason(light(str(it, "color")), str(it, "texto"), str(it, "componente")) }
        fun next(d: JSONObject?) = objects(d?.optJSONArray("viene")).mapNotNull { x -> date(x, "fecha")?.takeIf { it >= today }?.let { Next(it, str(x, "texto"), str(x, "componente")) } }
        val a = p.optJSONObject("avance"); val h = p.optJSONObject("hallazgos")
        return Contract(id, str(p, "codigo"), str(p, "nombre").ifBlank { str(p, "codigo") }, when (str(p, "lado")) { "obra" -> "Obra"; "interventoria" -> "Interventoría"; else -> "" },
            str(p, "lugar"), str(p, "estado"), date(p, "termina"), runCatching { Instant.parse(str(p, "calculado")).atZone(BOGOTA).toLocalDate() }.getOrNull(), stale, light,
            (reasons(day) + reasons(moneyDay)).sortedBy { it.light }, if (sees) 0 else day?.optInt("ocultos") ?: 0, (day?.optInt("mas") ?: 0) + (moneyDay?.optInt("mas") ?: 0),
            if (a == null) null else num(a, "programado")?.let { x -> num(a, "ejecutado")?.let { Progress(x, it) } },
            (next(p) + next(m)).sortedBy { it.date }, (h?.optInt("abiertos") ?: 0) + (h?.optInt("en_proceso") ?: 0), str(p, "falta"), sees, m?.let { num(it, "por_cobrar") },
            known.filter { str(it, "clave") != "portada" }.map { part(str(it, "clave"), it.getJSONObject("datos")) }
                .map { if (stale && it.light == Light.GREEN) it.copy(light = Light.GRAY) else it }.sortedWith(compareBy({ it.light }, { it.order })), update)
    }

    private fun part(key: String, d: JSONObject) = Part(key, d.optInt("orden"), str(d, "titulo").ifBlank { key }, light(str(d, "color")), str(d, "texto"),
        d.optJSONArray("cifras")?.let { a -> (0 until a.length()).mapNotNull { k -> a.optJSONArray(k)?.let { text(it.opt(0)) to text(it.opt(1)) } } }.orEmpty(),
        objects(d.optJSONArray("lineas")).map { l -> Line(str(l, "titulo"), str(l, "sub"), light(str(l, "color")),
            objects(l.optJSONArray("pasos")).map { Step(str(it, "t"), date(it, "fecha"), it.optBoolean("hecho")) }) }, d.optInt("mas"))

    /** Lo del día [today]: el último con `desde` hasta hoy (viene calculado para un mes). */
    private fun day(d: JSONObject, today: LocalDate): JSONObject? = objects(d.optJSONArray("dias")).mapNotNull { x -> date(x, "desde")?.let { it to x } }
        .filter { it.first <= today }.maxByOrNull { it.first }?.second

    private fun light(s: String) = when (s) { "rojo" -> Light.RED; "amarillo" -> Light.AMBER; "gris" -> Light.GRAY; "verde" -> Light.GREEN; else -> Light.NONE }

    private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    private fun text(v: Any?) = if (v == null || v == JSONObject.NULL) "" else Limits.cut(v.toString().trim(), 300)
    private fun str(o: JSONObject?, k: String) = text(o?.opt(k))
    private fun num(o: JSONObject, k: String): Double? = o.optDouble(k).takeIf { it.isFinite() }
    private fun date(o: JSONObject, k: String): LocalDate? = runCatching { LocalDate.parse(str(o, k)) }.getOrNull()

    // ---------- cómo se dice ----------

    private val MONTHS = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
    /** «15 de febrero», con el año si no es el de [today]. */
    fun say(d: LocalDate, today: LocalDate): String = "${d.dayOfMonth} de ${MONTHS[d.monthValue - 1]}" + if (d.year == today.year) "" else " de ${d.year}"

    fun days(c: Contract, today: LocalDate): Long? = c.ends?.let { ChronoUnit.DAYS.between(today, it) }

    /** «Termina el 15 de febrero (54 días)», «Terminó el 24 de octubre», «Sin fecha de terminación». */
    fun ends(c: Contract, today: LocalDate): String {
        val n = days(c, today) ?: return "Sin fecha de terminación"
        return when { n < 0 -> "Terminó el ${say(c.ends!!, today)}"; n == 0L -> "Termina hoy"; else -> "Termina el ${say(c.ends!!, today)} ($n ${if (n == 1L) "día" else "días"})" }
    }

    /** «41», «41,5». */
    fun number(v: Double): String = String.format(Fmt.ES, "%,.1f", v).removeSuffix(",0")
    fun millions(v: Double?): String = if (v == null) "Sin datos" else "$ ${number(v)} M"

    /** Lo principal de la tarjeta: el peor motivo y cuántos más hay, lo que le falta a la ficha o que no hay nada. */
    fun headline(c: Contract): String {
        val rest = c.reasons.size - 1 + c.hidden + c.more
        return when {
            c.unread -> "Actualiza BuildLog para ver este contrato."
            c.reasons.isNotEmpty() -> c.reasons[0].text + if (rest > 0) " · y $rest más" else ""
            c.hidden > 0 -> hidden(c.hidden)
            c.missing.isNotEmpty() -> "Falta: ${c.missing.replaceFirstChar { it.lowercase() }}"
            c.stale || c.light == Light.GRAY -> ""
            else -> "Sin nada pendiente"
        }
    }

    fun hidden(n: Int) = if (n == 1) "Hay 1 motivo que tu rol no ve." else "Hay $n motivos que tu rol no ve."
    fun stale(c: Contract, today: LocalDate) = "Sin datos recientes" + (c.asOf?.let { ": lo último es del ${say(it, today)}" } ?: "") + "."

    /** «2 en rojo», «1 sin datos», «2 bien»: cuántos contratos hay de cada color. */
    fun counts(l: List<Contract>): List<Pair<Light, String>> = Light.entries.filter { it != Light.NONE }.mapNotNull { x -> l.count { it.light == x }.takeIf { it > 0 }?.let { n ->
        x to when (x) { Light.GRAY -> "$n sin datos"; Light.GREEN -> "$n bien"; else -> "$n en ${x.label.lowercase()}" } } }

    // ---------- los datos de ejemplo ----------

    private const val KEY = "gerencialEjemplo"
    /** ¿Sale la pestaña? Con la oficina conectada ([Office]) o con los datos de ejemplo. */
    fun on(c: Context) = Office.on(c) || sampleOn(c)
    fun sampleOn(c: Context) = c.getSharedPreferences("app", 0).getBoolean(KEY, false)
    fun setOn(c: Context, v: Boolean) = c.getSharedPreferences("app", 0).edit().putBoolean(KEY, v).apply()

    /** Seis contratos inventados, los del servidor simulado, con las fechas corridas a [today]. */
    fun sample(c: Context, today: LocalDate = today()): List<Contract> =
        read(JSONArray(shift(c.assets.open("gerencial-ejemplo.json").use { it.readBytes().toString(Charsets.UTF_8) }, today)), today)

    /** En el archivo, los días van contados desde hoy: `@3@` es la fecha, `#3#` la fecha escrita y `!0!` la hora en que se calculó. */
    internal fun shift(json: String, today: LocalDate): String = Regex("([@#!])(-?\\d+)\\1").replace(json) { m ->
        val d = today.plusDays(m.groupValues[2].toLong())
        when (m.groupValues[1]) { "@" -> d.toString(); "#" -> say(d, today); else -> "${d}T12:00:00Z" }
    }
}
