package co.buildlog.app

import org.json.JSONObject

/**
 * Datos del proyecto para la marquilla de los planos (etapa 2): se escriben una vez en el proyecto y cada plano del proyecto los
 * toma donde los suyos estén vacíos. Se guardan en `groups.info` como JSON, solo lo que tiene algo ("" = sin datos).
 */
data class ProjectInfo(
    /** Entidad o cliente (IDU, INVIAS, alcaldía…). */
    val entity: String = "",
    /** Contrato No. */
    val contract: String = "",
    /** Contratista de la obra. */
    val contractor: String = "",
    /** Interventoría. */
    val supervisor: String = "",
    /** Municipio (o dirección). */
    val town: String = "",
    /** Sigla del proyecto («AC9»). */
    val code: String = "",
    /**
     * Componente principal (0.21): clave de [Components] («OBRA», «SST», «AMBIENTAL», «SOCIAL») u «OTRO»; "" = sin escoger. Escoge la
     * plantilla del primer informe.
     */
    val component: String = "",
    /** Abscisas inicial y final, como se escribieron («K12+000»); "" = sin abscisas. Con las dos sale «Fotos por abscisa». */
    val from: String = "", val to: String = "",
    /** Portada escogida: «shot:<id>» (foto de DCIM/BuildLog) o «item:<id>» (foto de un informe); "" = la automática. */
    val cover: String = "",
    /** Sin portada escogida, la primera foto del proyecto queda de portada («Foto de portada: la primera que tome»). */
    val autoCover: Boolean = true,
    /** «Fijar arriba» en el inicio. */
    val pinned: Boolean = false,
) {
    val isEmpty get() = this == ProjectInfo()

    /** Sin espacios de más y con el largo máximo de cada dato. */
    fun clean() = ProjectInfo(cut(entity, FIELD), cut(contract, FIELD), cut(contractor, FIELD), cut(supervisor, FIELD), cut(town, FIELD), cut(code, CODE),
        cut(component, 20), cut(from, STATION), cut(to, STATION), cut(cover, 40), autoCover, pinned)

    /** Abscisas inicial y final en metros, si las dos se entienden y la final va después; nulo si no. */
    fun range(): Pair<Double, Double>? {
        val a = co.buildlog.app.sketch.Geom.parseAbscisa(from) ?: return null
        val b = co.buildlog.app.sketch.Geom.parseAbscisa(to) ?: return null
        return if (b > a) a to b else null
    }

    /** Hay algo escrito en las abscisas, pero falta una, no se entiende o la final va antes de la inicial: no se deja guardar así. */
    fun stationsBad() = (from.isNotBlank() || to.isNotBlank()) && range() == null

    private fun coverId(kind: String) = cover.takeIf { it.startsWith("$kind:") }?.substringAfter(':')?.toLongOrNull() ?: 0L
    /** Id de la foto de DCIM/BuildLog escogida de portada; 0 = ninguna. */
    fun coverShot() = coverId("shot")
    /** Id de la foto de informe escogida de portada; 0 = ninguna. */
    fun coverItem() = coverId("item")

    /** Plantilla que sale escogida en el primer informe: la del componente principal; "" = la de siempre. */
    fun template(): String = component.takeIf { c -> Components.byKey(c) != null } ?: ""

    fun json(): String {
        val c = clean()
        if (c.isEmpty) return ""
        val o = JSONObject()
        fun add(k: String, v: String) { if (v.isNotEmpty()) o.put(k, v) }
        add("entity", c.entity); add("contract", c.contract); add("contractor", c.contractor)
        add("supervisor", c.supervisor); add("town", c.town); add("code", c.code)
        add("component", c.component); add("from", c.from); add("to", c.to); add("cover", c.cover)
        // Solo lo que no es de fábrica: un proyecto de antes da el mismo texto.
        if (!c.autoCover) o.put("autoCover", false)
        if (c.pinned) o.put("pinned", true)
        return o.toString()
    }

    companion object {
        /** Largo máximo de cada dato (el mismo de los datos del plano). */
        const val FIELD = 120
        /** Largo máximo de la sigla. */
        const val CODE = 20
        /** Largo máximo de una abscisa escrita. */
        const val STATION = 20
        /** Componentes principales de «Nuevo proyecto», en el orden del diseño (clave → nombre del botón). */
        val MAIN = listOf("OBRA" to "Obra", "SST" to "SST", "AMBIENTAL" to "Ambiental", "SOCIAL" to "Social", "OTRO" to "Otro")
        fun shotCover(id: Long) = "shot:$id"
        fun itemCover(id: Long) = "item:$id"
        private fun cut(s: String, max: Int) = Limits.cut(s.trim(), max).trim()

        /** Lo guardado en `groups.info`; lo vacío o dañado da los datos vacíos (nunca falla). */
        fun parse(s: String): ProjectInfo {
            if (s.isBlank()) return ProjectInfo()
            val o = try { JSONObject(s) } catch (e: Exception) { return ProjectInfo() }
            return ProjectInfo(o.optString("entity"), o.optString("contract"), o.optString("contractor"), o.optString("supervisor"),
                o.optString("town"), o.optString("code"), o.optString("component"), o.optString("from"), o.optString("to"),
                o.optString("cover"), o.optBoolean("autoCover", true), o.optBoolean("pinned", false)).clean()
        }
    }
}

/** Lo que muestra el inicio de cada proyecto: contadores, última actividad y el estado de Dropbox (sin preguntarle nada a la nube). */
object ProjectStats {
    /**
     * Un proyecto con sus contadores, de una sola consulta ([AppDao.projectRows]): informes, fotos y videos de DCIM/BuildLog ligados
     * a él, fotos dentro de sus informes y la última actividad (creado, informe nuevo, elemento agregado o foto tomada).
     */
    data class Row(@androidx.room.Embedded val g: GroupE, val reports: Int, val photos: Int, val videos: Int, val reportPhotos: Int, val activity: Long)

    /** Un proyecto del inicio: [row] y su última actividad contando también los planos ([last]). */
    data class Shown(val row: Row, val last: Long) { val g get() = row.g }

    private fun n(k: Int, one: String, many: String) = if (k == 1) "1 $one" else "$k $many"

    /** «3 informes · 120 fotos · 2 videos · 1 plano» (los videos solo si hay). */
    fun counts(reports: Int, photos: Int, videos: Int, plans: Int): String = listOfNotNull(n(reports, "informe", "informes"),
        n(photos, "foto", "fotos"), if (videos > 0) n(videos, "video", "videos") else null, n(plans, "plano", "planos")).joinToString(" · ")

    /**
     * Separa los activos de los archivados, cada lista por la última actividad (la más reciente primero). [plans]: la última vez que
     * se cambió un plano de cada proyecto (id del proyecto → fecha).
     */
    fun split(rows: List<Row>, plans: Map<Long, Long>): Pair<List<Shown>, List<Shown>> {
        val sorted = rows.map { Shown(it, maxOf(it.activity, plans[it.g.id] ?: 0L)) }
            .sortedWith(compareByDescending<Shown> { it.last }.thenByDescending { it.g.id })
        return sorted.filter { !it.g.archived } to sorted.filter { it.g.archived }
    }

    /**
     * Informes sin subir de cada proyecto de [groups]: los que tienen algo adentro ([reports]: id del informe → id del proyecto) y
     * no están al día en Dropbox ([sent]: los subidos que no cambiaron después, [Sync.pending]).
     */
    fun unsent(reports: List<Pair<Long, Long>>, sent: Set<Long>, groups: List<Long>): Map<Long, Int> {
        val by = reports.filter { it.first !in sent }.groupingBy { it.second }.eachCount()
        return groups.associateWith { by[it] ?: 0 }
    }

    /** «Dropbox: <carpeta> · 2 informes sin subir». */
    fun cloudText(folder: String, unsent: Int): String =
        "Dropbox: $folder" + if (unsent > 0) " · " + n(unsent, "informe sin subir", "informes sin subir") else ""

    // ---------- 0.21: tarjeta del proyecto (Inicio y portada del proyecto) ----------

    /** Las cifras de la tarjeta: informes, fotos, hallazgos abiertos (en rojo) y planos. Cada una abre su pestaña del proyecto. */
    data class Figures(val reports: Int, val photos: Int, val findings: Int, val plans: Int) {
        /** Número (con punto de miles) y nombre de cada cifra, en el orden de las pestañas. */
        fun cells(): List<Pair<String, String>> {
            fun num(k: Int) = String.format(Fmt.ES, "%,d", k)
            fun one(k: Int, s: String, p: String) = num(k) to (if (k == 1) s else p)
            return listOf(one(reports, "informe", "informes"), one(photos, "foto", "fotos"),
                one(findings, "hallazgo abierto", "hallazgos abiertos"), one(plans, "plano", "planos"))
        }
    }

    /** Un hallazgo marcado, de [AppDao.findingRows]: su proyecto, su id, la foto «antes» que sigue y su estado. */
    data class FindingRow(val groupId: Long, val id: Long, val beforeId: Long, val status: String, val station: String)

    /** Los hallazgos vigentes que no están cerrados (abiertos o en proceso): los que ya tienen seguimiento no cuentan ([Finding.current]). */
    fun openFindingRows(rows: List<FindingRow>): List<FindingRow> {
        val superseded = rows.map { it.beforeId }.filter { it != 0L }.toSet()
        return rows.filter { it.id !in superseded && it.status != Finding.CLOSED }
    }

    /** Hallazgos abiertos de cada proyecto que tiene alguno marcado (los demás no salen: 0). */
    fun openFindings(rows: List<FindingRow>): Map<Long, Int> {
        val open = openFindingRows(rows).groupingBy { it.groupId }.eachCount()
        return rows.map { it.groupId }.distinct().associateWith { open[it] ?: 0 }
    }

    /** Abscisa de una foto (de un informe o de DCIM/BuildLog) y dónde se tomó, de [AppDao.stationRows]. */
    data class StationRow(val groupId: Long, val station: String, val lat: Double? = null, val lon: Double? = null)

    /**
     * Dónde abrir el mapa para la abscisa [at] (metros): el punto GPS de la foto con abscisa más cercana a [at] de [rows] (las de un
     * proyecto); nulo si ninguna tiene GPS.
     */
    fun near(rows: List<StationRow>, at: Double): Pair<Double, Double>? = rows.mapNotNull { r ->
        val k = co.buildlog.app.sketch.Geom.parseAbscisa(r.station) ?: return@mapNotNull null
        if (r.lat == null || r.lon == null) null else Triple(kotlin.math.abs(k - at), r.lat, r.lon)
    }.minByOrNull { it.first }?.let { it.second to it.third }

    /**
     * «Fotos por abscisa»: el tramo del proyecto en [n] partes iguales; [bins] dice cuáles tienen al menos una foto, [red] dónde hay
     * hallazgos abiertos (de 0 a 1 a lo largo del tramo), [percent] cuánto del tramo tiene fotos y [gap] el tramo sin fotos más largo
     * (en metros; nulo si todo tiene fotos).
     */
    data class Strip(val from: Double, val to: Double, val bins: List<Boolean>, val red: List<Float>, val percent: Int, val gap: Pair<Double, Double>?) {
        /** «Sin fotos: K13+810 a K14+250»; "" si todo el tramo tiene fotos. */
        fun gapText(): String = gap?.let { (a, b) ->
            "Sin fotos: " + co.buildlog.app.sketch.Geom.abscisa(Math.round(a).toDouble()) + " a " + co.buildlog.app.sketch.Geom.abscisa(Math.round(b).toDouble())
        } ?: ""
    }

    /** [Strip] del tramo [range] (metros) con las abscisas de las fotos [photos] y de los hallazgos abiertos [findings] (metros). */
    fun strip(range: Pair<Double, Double>, photos: List<Double>, findings: List<Double>, n: Int = 40): Strip {
        val (a, b) = range
        val len = b - a
        val bins = BooleanArray(n)
        if (len > 0) photos.filter { it in a..b }.forEach { k -> bins[((k - a) / len * n).toInt().coerceIn(0, n - 1)] = true }
        val red = if (len > 0) findings.filter { it in a..b }.map { ((it - a) / len).toFloat() } else emptyList()
        var best: Pair<Int, Int>? = null
        var i = 0
        while (i < n) {
            if (bins[i]) { i++; continue }
            var j = i
            while (j + 1 < n && !bins[j + 1]) j++
            if (best == null || j - i > best.second - best.first) best = i to j
            i = j + 1
        }
        val w = len / n
        return Strip(a, b, bins.toList(), red, Math.round(bins.count { it } * 100f / n), best?.let { (s, e) -> a + s * w to a + (e + 1) * w })
    }

    /** Las abscisas que se entienden, en metros. */
    fun meters(stations: List<String>): List<Double> = stations.mapNotNull { co.buildlog.app.sketch.Geom.parseAbscisa(it) }

    /** Portada del proyecto: una foto de DCIM/BuildLog, una foto de un informe o ninguna. */
    sealed class Cover {
        data class Shot(val shot: co.buildlog.app.photos.ShotE) : Cover()
        data class Item(val item: ItemE) : Cover()
        data object None : Cover()
    }

    /**
     * La portada: la escogida ([chosenShot] o [chosenItem], si todavía existe) o, con la portada automática, la primera foto del
     * proyecto ([firstShot] de DCIM/BuildLog o [firstItem] de un informe, la que se tomó antes).
     */
    fun pickCover(info: ProjectInfo, chosenShot: co.buildlog.app.photos.ShotE?, chosenItem: ItemE?,
                  firstShot: co.buildlog.app.photos.ShotE?, firstItem: ItemE?): Cover {
        if (info.coverShot() > 0 && chosenShot != null && chosenShot.id == info.coverShot()) return Cover.Shot(chosenShot)
        if (info.coverItem() > 0 && chosenItem != null && chosenItem.id == info.coverItem()) return Cover.Item(chosenItem)
        if (!info.autoCover) return Cover.None
        return when {
            firstShot != null && (firstItem == null || firstShot.takenAt <= firstItem.createdAt) -> Cover.Shot(firstShot)
            firstItem != null -> Cover.Item(firstItem)
            else -> Cover.None
        }
    }
}
