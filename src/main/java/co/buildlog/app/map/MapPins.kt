package co.buildlog.app.map

import co.buildlog.app.*
import co.buildlog.app.photos.DcimNames
import co.buildlog.app.photos.ShotE

/**
 * Un punto del mapa: una foto con GPS, de un informe ([itemId]) o solo de DCIM/BuildLog ([uri]). [project]: la carpeta (o la
 * subcarpeta de DCIM/BuildLog); [report] y [dropbox]: su informe y el proyecto de Dropbox de su carpeta, si está en uno.
 */
data class Pin(val key: String, val lat: Double, val lon: Double, val takenAt: Long, val title: String, val project: String,
               val report: String? = null, val reportId: Long = 0, val itemId: Long = 0, val uri: String? = null, val dropbox: String? = null,
               /** Id del proyecto de la foto (0 = una carpeta de DCIM/BuildLog que no es de ningún proyecto). */
               val groupId: Long = 0,
               /** Abscisa escrita en la foto («K12+340»); vacía si no la tiene. */
               val station: String = "",
               val note: String = "",
               /** Estado del hallazgo ([Finding.OPEN], [Finding.PROGRESS], [Finding.CLOSED]); vacío = no es hallazgo. */
               val status: String = "",
               /** Etiquetas (componentes) del informe, separadas por coma. */
               val tags: String = "") {
    val finding get() = status.isNotEmpty()
}

/** Qué fotos van al mapa y cómo se nombran. Sin Android: se prueba en el PC. */
object MapPins {
    private fun valid(lat: Double?, lon: Double?) = lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    /**
     * Los puntos: las fotos de informes con GPS ([items], [reports] y [groups] sin lo de la papelera) y las de DCIM/BuildLog con
     * GPS ([shots], solo las que siguen en el teléfono). Una foto de DCIM/BuildLog que ya está en un informe sale una sola vez,
     * como la del informe. [dropbox]: proyecto de Dropbox de cada carpeta (por id).
     */
    fun pins(items: List<ItemE>, reports: List<ReportE>, groups: List<GroupE>, shots: List<ShotE>, dropbox: Map<Long, String>,
             findings: Map<Long, String> = emptyMap()): List<Pin> {
        val rep = reports.associateBy { it.id }
        val grp = groups.associateBy { it.id }
        val out = ArrayList<Pin>()
        val shown = HashSet<Long>()
        // La hora de la toma: la de su foto de DCIM/BuildLog (la cámara de BuildLog); sin ella, la de cuando entró al informe.
        val taken = HashMap<Long, Long>()
        for (s in shots) if (s.itemId != 0L && s.takenAt > 0) taken.merge(s.itemId, s.takenAt, ::minOf)
        for (i in items) {
            if (i.type != "photo" || !valid(i.lat, i.lon)) continue
            val r = rep[i.reportId] ?: continue
            val g = grp[r.groupId] ?: continue
            // Hallazgo: la foto misma, o el texto del que cuelga (el hallazgo que tiene fotos).
            val st = findings[i.id] ?: i.status.takeIf { it.isNotEmpty() } ?: findings[i.parentId] ?: ""
            out += Pin("i${i.id}", i.lat!!, i.lon!!, taken[i.id] ?: i.createdAt, i.title.trim(), g.name, r.title, r.id, i.id, dropbox = dropbox[g.id],
                groupId = g.id, station = i.station.trim(), note = i.note.trim(), status = st, tags = r.tags)
            shown += i.id
        }
        val byKey = groups.associateBy { DcimNames.key(it.name) }
        val folderKey = HashMap<String, String>() // miles de fotos en pocas carpetas: la clave de cada carpeta, una vez
        val itemById = items.associateBy { it.id }
        for (s in shots) {
            if (!valid(s.lat, s.lon) || s.itemId in shown) continue
            // En un informe (cuya foto quedó sin GPS): con ese informe. Si no está en ninguno (o su informe está en la papelera), con su
            // proyecto, y sin Dropbox: solo los informes se suben.
            val item = if (s.itemId != 0L) itemById[s.itemId] else null
            val r = item?.let { rep[it.reportId] }
            val g = r?.let { grp[it.groupId] } ?: byKey[folderKey.getOrPut(s.folder) { DcimNames.key(s.folder) }]
            val st = if (item != null) findings[item.id] ?: item.status.takeIf { it.isNotEmpty() } ?: findings[item.parentId] ?: "" else ""
            out += Pin("s${s.id}:${s.uri}", s.lat!!, s.lon!!, s.takenAt, s.title.trim(), g?.name ?: s.folder, r?.title, r?.id ?: 0, if (r != null) s.itemId else 0,
                s.uri, if (r != null) g?.let { dropbox[it.id] } else null, groupId = g?.id ?: 0, station = s.station.trim(), note = s.note.trim(),
                status = st, tags = r?.tags ?: "")
        }
        return out
    }

    /** «Informe X · Carpeta Y · Dropbox: Z» (lo que haya). */
    fun place(p: Pin): String = listOfNotNull(p.report?.let { "Informe $it" }, "Proyecto ${p.project}", p.dropbox?.let { "Dropbox: $it" }).joinToString(" · ")

    /** Para los filtros: los proyectos con puntos (por nombre, sin repetir los que se escriben igual). */
    fun projects(pins: List<Pin>): List<String> {
        val names = pins.mapTo(LinkedHashSet()) { it.project } // con miles de fotos hay pocos nombres: cada uno se compara una vez
        return names.distinctBy { DcimNames.key(it) }.sortedBy { TeamRules.norm(it) }
    }

    /** Clave de comparación de cada nombre de proyecto de [pins], calculada una sola vez por nombre. */
    private fun keys(pins: List<Pin>): Map<String, String> = pins.mapTo(HashSet()) { it.project }.associateWith { DcimNames.key(it) }

    /** Los puntos de un proyecto ([project] vacío = todos). */
    fun filter(pins: List<Pin>, project: String): List<Pin> {
        if (project.isEmpty()) return pins
        val k = DcimNames.key(project)
        val ks = keys(pins)
        return pins.filter { ks[it.project] == k }
    }

    /**
     * Cuántos puntos tiene cada proyecto, por su clave ([DcimNames.key]), contados de una vez: el número de cada botón de filtro
     * sale con [count]. (Con cientos de proyectos, contar cada botón con [filter] congelaba el mapa.)
     */
    fun counts(pins: List<Pin>): Map<String, Int> {
        val ks = keys(pins)
        return pins.groupingBy { ks.getValue(it.project) }.eachCount()
    }

    /** Puntos del proyecto [project] según [counts]. */
    fun count(counts: Map<String, Int>, project: String): Int = counts[DcimNames.key(project)] ?: 0

    /** Los puntos de las fotos de un informe (también las de DCIM/BuildLog que se le agregaron). */
    fun ofReport(pins: List<Pin>, reportId: Long): List<Pin> = if (reportId == 0L) emptyList() else pins.filter { it.reportId == reportId }

    /** Primera línea de la tarjeta de la foto escogida: «K12+340 · 14 dic 7:52» (sin abscisa, solo la fecha y la hora). */
    fun cardTitle(p: Pin, station: String = p.station, now: Long = System.currentTimeMillis(), tz: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        val `when` = if (p.takenAt > 0) {
            val c = java.util.Calendar.getInstance(tz).apply { timeInMillis = p.takenAt }
            Fmt.dayShort(p.takenAt, now, tz) + " " + c.get(java.util.Calendar.HOUR_OF_DAY) + ":" + "%02d".format(c.get(java.util.Calendar.MINUTE))
        } else ""
        return listOf(station.trim(), `when`).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** Segunda línea de la tarjeta: «Informe Obra · Excavación zapata Z-1» (o el proyecto si la foto no está en un informe). */
    fun cardLine(p: Pin): String = listOfNotNull(p.report?.let { "Informe $it" } ?: "Proyecto ${p.project}", p.title.ifBlank { null }).joinToString(" · ")

    /** Título de la imagen del mapa en el informe. */
    const val IMAGE_TITLE = "Mapa de las fotos"

    /**
     * Informes a los que se puede agregar la imagen del mapa, con el nombre de su carpeta: los abiertos, lo más reciente primero;
     * con [project] (el filtro del mapa), primero los de esa carpeta.
     */
    fun reportChoices(reports: List<ReportE>, groups: List<GroupE>, project: String = ""): List<Pair<ReportE, String>> {
        val grp = groups.filter { it.deletedAt == 0L }.associateBy { it.id }
        val k = DcimNames.key(project)
        return reports.filter { !it.closed && it.deletedAt == 0L }.mapNotNull { r -> grp[r.groupId]?.let { r to it.name } }
            .sortedWith(compareBy<Pair<ReportE, String>> { if (project.isNotEmpty() && DcimNames.key(it.second) == k) 0 else 1 }
                .thenByDescending { it.first.createdAt })
    }

    /**
     * Los puntos en GeoJSON para el mapa: «n» = su lugar en [pins] (para saber cuál se tocó), «r» = 1 si está en un informe y, si es
     * un hallazgo, «s» = su estado (el borde del punto: rojo abierto, ámbar en proceso, verde cerrado).
     */
    fun geoJson(pins: List<Pin>): String = pins.withIndex().joinToString(",", "{\"type\":\"FeatureCollection\",\"features\":[", "]}") { (n, p) ->
        "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[${p.lon},${p.lat}]}," +
            "\"properties\":{\"n\":$n,\"r\":${if (p.report != null) 1 else 0}" + (if (p.finding) ",\"s\":\"${p.status}\"" else "") + "}}"
    }

    /**
     * El estado al día de cada hallazgo ([AppDao.findingRows]), por id: si una foto de seguimiento lo continúa (su «antes»), vale el
     * estado del seguimiento más reciente de la cadena (como [Finding.current]).
     */
    fun findingStatus(rows: List<ProjectStats.FindingRow>): Map<Long, String> {
        val next = HashMap<Long, ProjectStats.FindingRow>()
        for (r in rows) if (r.beforeId != 0L) next[r.beforeId] = r
        return rows.associate { r ->
            var cur = r
            var guard = 0
            while (guard++ < 50) cur = next[cur.id]?.takeIf { it.id != cur.id } ?: break
            r.id to cur.status
        }
    }

    /** Recuadro con todos los puntos: sur, oeste, norte, este. Nulo sin puntos. */
    fun bounds(pins: List<Pin>): DoubleArray? = if (pins.isEmpty()) null
        else doubleArrayOf(pins.minOf { it.lat }, pins.minOf { it.lon }, pins.maxOf { it.lat }, pins.maxOf { it.lon })
}
