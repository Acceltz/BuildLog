package co.buildlog.app

import co.buildlog.app.ui.Tone
import java.util.TimeZone

/**
 * Lógica pura del Inicio (0.21), sin pantalla: orden y filtro de la lista, aviso de subida, línea de la tarjeta, última actividad,
 * pasos de la primera vez, buscar y vincular a Dropbox en «Nuevo proyecto». Se prueba en el PC (InicioTest).
 */
object HomeRules {
    // ---------- orden y filtro ----------

    /** Cómo se ordena la lista; [key] es lo que se recuerda. */
    enum class Order(val key: String, val label: String) {
        ACTIVITY("activity", "Última actividad"), NAME("name", "Nombre"), PINNED("pinned", "Fijados primero");
        companion object { fun parse(s: String?) = entries.firstOrNull { it.key == s } ?: ACTIVITY }
    }

    /** Los proyectos activos (o, con [archived], los archivados) en el [order] escogido. Fijados primero: los fijados y luego los demás, cada grupo por actividad. */
    fun arrange(all: List<ProjectStats.Shown>, archived: Boolean, order: Order): List<ProjectStats.Shown> {
        val byActivity = compareByDescending<ProjectStats.Shown> { it.last }.thenByDescending { it.g.id }
        val pinned = if (order == Order.PINNED) all.filter { it.g.projectInfo().pinned }.map { it.g.id }.toSet() else emptySet()
        val cmp = when (order) {
            Order.ACTIVITY -> byActivity
            Order.NAME -> compareBy<ProjectStats.Shown> { TeamRules.norm(it.g.name) }.thenByDescending { it.g.id }
            Order.PINNED -> compareByDescending<ProjectStats.Shown> { it.g.id in pinned }.then(byActivity)
        }
        return all.filter { it.g.archived == archived }.sortedWith(cmp)
    }

    /** Cuántos hay activos y cuántos archivados («Activos 3 · Archivados 5»). */
    fun counts(all: List<ProjectStats.Shown>): Pair<Int, Int> = all.count { !it.g.archived } to all.count { it.g.archived }

    // ---------- aviso de subida ----------

    /** El aviso de arriba: [red] = error; si no, ámbar (espera señal). */
    data class Notice(val text: String, val red: Boolean)

    /**
     * Cuándo sale el aviso de subida y qué dice. Solo con código del equipo ([team]). Rojo si la última sincronización falló
     * ([alert], con su mensaje [alertMsg]); si no, ámbar con los informes que esperan ([unsent]: proyecto → informes sin subir) pero
     * solo de proyectos vinculados ([linked]): los de proyectos sin vincular no se van a subir. Nulo si todo está al día.
     */
    fun uploadNotice(team: Boolean, alert: Boolean, alertMsg: String, unsent: Map<Long, Int>, linked: Set<Long>): Notice? {
        if (!team) return null
        if (alert) return Notice("Dropbox: " + alertMsg.trim().ifEmpty { "no se pudo subir lo último" }, true)
        val n = unsent.filterKeys { it in linked }.values.sum()
        return when {
            n <= 0 -> null
            n == 1 -> Notice("1 informe espera señal · se sube solo", false)
            else -> Notice("$n informes esperan señal · se suben solos", false)
        }
    }

    // ---------- tarjeta del proyecto ----------

    /** «K12+000 → K14+880 · 2,88 km»; "" si el proyecto no tiene las dos abscisas. */
    fun routeLine(info: ProjectInfo): String {
        val (a, b) = info.range() ?: return ""
        return co.buildlog.app.sketch.Geom.abscisa(a) + " → " + co.buildlog.app.sketch.Geom.abscisa(b) +
            " · " + String.format(Fmt.ES, "%.2f", (b - a) / 1000) + " km"
    }

    enum class CloudKind { OK, PENDING, WARN, NONE }
    /** Lo de Dropbox de un proyecto: [text] ya dicho y [kind] para el color (verde, ámbar, aviso o nada). */
    data class Cloud(val kind: CloudKind, val text: String)

    /**
     * El estado en Dropbox de un proyecto. [folder]: la carpeta a la que está vinculado (nulo = sin vincular: no se dice nada);
     * [uploads]: esa carpeta existe hoy y es de los proyectos de esta persona (sí sube); [known]: esa carpeta existe en el equipo;
     * [unsent]: informes por subir.
     */
    fun cloud(folder: String?, uploads: Boolean, known: Boolean, unsent: Int): Cloud = when {
        folder == null -> Cloud(CloudKind.NONE, "")
        !uploads -> if (known) Cloud(CloudKind.WARN, "Dropbox: $folder (no es de tus proyectos: no se sube)")
                    else Cloud(CloudKind.WARN, "⚠ su carpeta de Dropbox ya no existe")
        unsent > 0 -> Cloud(CloudKind.PENDING, "☁ $unsent por subir")
        else -> Cloud(CloudKind.OK, "☁ al día")
    }

    data class Tag(val text: String, val tone: Tone)

    private fun n(k: Int, one: String, many: String) = if (k == 1) "1 $one" else "$k $many"

    /** Las etiquetas de la tarjeta compacta: informes, hallazgos (rojo, solo si hay), planos (solo si hay) y por subir (ámbar, solo si está vinculado). */
    fun compactTags(reports: Int, findings: Int, plans: Int, unsent: Int, linked: Boolean): List<Tag> = listOfNotNull(
        Tag(n(reports, "informe", "informes"), Tone.GRAY),
        if (findings > 0) Tag(n(findings, "hallazgo", "hallazgos"), Tone.RED) else null,
        if (plans > 0) Tag(n(plans, "plano", "planos"), Tone.GRAY) else null,
        if (linked && unsent > 0) Tag("$unsent por subir", Tone.AMBER) else null,
    )

    /** Nombre del componente principal («Obra»); "" si no se escogió. */
    fun componentName(info: ProjectInfo): String = ProjectInfo.MAIN.firstOrNull { it.first == info.component }?.second ?: ""

    /** «<componente> · <última actividad>» de la tarjeta compacta (sin componente, solo la actividad). */
    fun subline(info: ProjectInfo, activity: String): String = listOf(componentName(info), activity).filter { it.isNotEmpty() }.joinToString(" · ")

    /** Última actividad corta (la hora como [Fmt.ago]): «Hoy 7:45 a. m.», «Ayer 5:10 p. m.», y de más atrás solo el día, «12 dic» (con el año si no es el de [now]); "" si [t] es 0 (nunca). */
    fun shortActivity(t: Long, now: Long = System.currentTimeMillis(), tz: TimeZone = TimeZone.getDefault()): String =
        if (t <= 0) ""
        else Fmt.ago(t, now, tz).let { if (it.startsWith("hoy") || it.startsWith("ayer")) Fmt.cap(it) else Fmt.dayShort(t, now, tz) }

    // ---------- primera vez ----------

    /** Los tres pasos: hay un proyecto, hay una foto (de DCIM o de un informe) y hay un informe con algo adentro. */
    fun stepsDone(projects: Int, hasPhoto: Boolean, hasFilledReport: Boolean): List<Boolean> = listOf(projects > 0, hasPhoto, hasFilledReport)

    fun stepsAllDone(done: List<Boolean>) = done.size == 3 && done.all { it }

    /** La tarjeta de primera vez sale mientras falte un paso y nunca se hayan cumplido los tres ([remembered]). */
    fun showFirstSteps(done: List<Boolean>, remembered: Boolean) = !remembered && !stepsAllDone(done)

    // ---------- buscar ----------

    /** Lo que da buscar en todo: proyectos e informes (las fotos las trae la base aparte). */
    class Found(val projects: List<GroupE>, val reports: List<ReportE>)

    /**
     * Proyectos cuyo nombre dice [q] e informes cuyo título lo dice o que lo tienen adentro ([inside]: ids de informes con un texto o
     * una foto que lo dice, de la base); sin tildes ni mayúsculas. Solo de [groups] (los que no están en la papelera), los informes
     * más nuevos primero y a lo sumo [limit] de cada uno.
     */
    fun search(q: String, groups: List<GroupE>, reports: List<ReportE>, inside: Set<Long>, limit: Int = 30): Found {
        val k = TeamRules.norm(q)
        if (k.isEmpty()) return Found(emptyList(), emptyList())
        val ids = groups.map { it.id }.toSet()
        return Found(groups.filter { TeamRules.norm(it.name).contains(k) }.take(limit),
            reports.filter { it.deletedAt == 0L && it.groupId in ids && (it.id in inside || TeamRules.norm(it.title).contains(k)) }
                .sortedByDescending { it.createdAt }.take(limit))
    }

    // ---------- «Nuevo proyecto»: lo escrito no se pierde ----------

    /**
     * ¿La hoja «Nuevo proyecto» tiene algo escrito? (el nombre o cualquier dato, también los de «Más datos»). Con algo escrito, tocar
     * fuera, deslizar o Atrás no la cierran sin preguntar (A12-3).
     */
    fun dirty(name: String, info: ProjectInfo): Boolean = name.isNotBlank() ||
        listOf(info.entity, info.contract, info.contractor, info.supervisor, info.town, info.code, info.component, info.from, info.to).any { it.isNotBlank() }

    // ---------- vincular a Dropbox al crear ----------

    /** La carpeta del equipo con el mismo nombre que [name] (sin tildes ni mayúsculas); nulo si no hay o hay dos (ante la duda no se vincula). */
    fun matchFolder(name: String, folders: List<String>): String? {
        val k = TeamRules.norm(name)
        if (k.isEmpty()) return null
        return folders.filter { TeamRules.norm(it) == k }.singleOrNull()
    }

    /**
     * La carpeta con que se crea el proyecto. [on]: el interruptor a mano (nulo = como salga solo: prendido si hay una carpeta con el
     * mismo nombre); [picked]: la escogida con la lista. Nunca se crea una carpeta: las crea quien administra el equipo.
     */
    fun linkFolder(on: Boolean?, picked: String?, name: String, folders: List<String>): String? = when {
        on == false -> null
        picked != null -> picked
        else -> matchFolder(name, folders)
    }
}
