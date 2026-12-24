package co.buildlog.app.photos

import co.buildlog.app.Fmt
import co.buildlog.app.TeamRules
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nombres en DCIM/BuildLog: una carpeta por proyecto (DCIM/BuildLog/<proyecto>/) con las fotos limpias
 * («BuildLog_20261212_083015_123.jpg») y, al lado, la copia con la marca («BuildLog_20261212_083015_123-marca.jpg»).
 * Sin Android: se prueba en el PC.
 */
object DcimNames {
    const val ROOT = "DCIM/BuildLog/"
    const val NO_PROJECT = "Sin proyecto"
    private const val MARK = "-marca"

    /** Carpeta de un proyecto: su nombre, válido como nombre de archivo; vacío = «Sin proyecto». */
    fun folder(name: String) = Fmt.safeFileName(name, NO_PROJECT)

    /** Ruta de MediaStore de la carpeta del proyecto («DCIM/BuildLog/Obra Cra 9/»). */
    fun path(folder: String) = ROOT + folder(folder) + "/"

    /** Proyecto (la primera subcarpeta) de una ruta de MediaStore; las fotos sueltas en DCIM/BuildLog son de «Sin proyecto». Nulo si no es de ahí. */
    fun folderOf(relPath: String): String? {
        val p = relPath.replace('\\', '/')
        if (!p.startsWith(ROOT, ignoreCase = true)) return null
        return p.substring(ROOT.length).substringBefore('/').trim().ifEmpty { NO_PROJECT }
    }

    fun fileName(t: Long) = "BuildLog_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(t)) + ".jpg"

    /**
     * Nombre de una foto o video ([ext]) con un patrón (de SelloCam; ya no se elige en Configuración y llega vacío):
     * {fecha} = 20261213, {hora} = 150000, {proyecto}, {perfil} (de la marca) y {n} (consecutivo, 0003). Patrón vacío = el de
     * siempre, «BuildLog_20261213_150000_123». Lo que no puede ir en un nombre de archivo se cambia por «_».
     */
    fun fileName(t: Long, pattern: String, project: String = "", profile: String = "", n: Int = 0, ext: String = "jpg",
                 tz: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        if (pattern.isBlank()) return fileName(t).substringBeforeLast('.') + "." + ext
        fun f(p: String) = SimpleDateFormat(p, Locale.US).apply { timeZone = tz }.format(Date(t))
        val raw = pattern.replace("{fecha}", f("yyyyMMdd")).replace("{hora}", f("HHmmss")).replace("{proyecto}", project.trim())
            .replace("{perfil}", profile.trim()).replace("{n}", n.toString().padStart(4, '0'))
        val clean = raw.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").replace(Regex("_{2,}"), "_").trim('_', '.', ' ').take(80)
            .removeSuffix(MARK) // «-marca» al final es de las copias con marca
        return (clean.ifEmpty { fileName(t).substringBeforeLast('.') }) + "." + ext
    }

    /** Videos de la cámara (desde la 2.10): en «Fotos» se abren con otra app y no van a los informes ni al mapa. */
    fun isVideo(name: String) = name.endsWith(".mp4", ignoreCase = true)

    /** Nombre de la copia con marca de la foto [name]. */
    fun markedName(name: String) = name.substringBeforeLast('.') + MARK + ".jpg"
    fun isMarked(name: String) = name.substringBeforeLast('.').endsWith(MARK, ignoreCase = true)
    /** Nombre de la foto limpia de la copia con marca [marked]. */
    fun cleanName(marked: String) = marked.substringBeforeLast('.').dropLast(MARK.length) + "." + marked.substringAfterLast('.', "jpg")

    /** Para comparar proyectos: como queda el nombre en una carpeta, sin tildes, mayúsculas ni espacios de más. */
    fun key(name: String) = TeamRules.norm(folder(name))

    /** Proyecto: su carpeta en DCIM/BuildLog y la carpeta de la app con ese nombre (nula si no hay). */
    data class Project(val folder: String, val group: String?) {
        val label get() = group ?: folder
    }

    /**
     * Proyectos: «Sin proyecto», las subcarpetas de DCIM/BuildLog ([folders]) y las carpetas de la app ([groups]); las que se
     * escriben igual (sin tildes ni mayúsculas) son el mismo proyecto y usan la subcarpeta que ya existe. Por nombre.
     */
    fun projects(groups: List<String>, folders: List<String>): List<Project> {
        val out = LinkedHashMap<String, Project>()
        out[key(NO_PROJECT)] = Project(NO_PROJECT, null)
        for (f in folders) out.getOrPut(key(f)) { Project(f, null) }
        for (g in groups) {
            val k = key(g)
            val p = out[k]
            if (p == null) out[k] = Project(folder(g), g) else if (p.group == null && p.folder != NO_PROJECT) out[k] = p.copy(group = g)
        }
        return out.values.sortedWith(compareBy<Project> { it.folder != NO_PROJECT }.thenBy { TeamRules.norm(it.label) })
    }

    /**
     * Proyecto que ya hay con el nombre [name] para «Nuevo proyecto» (escrito igual sin tildes ni mayúsculas): uno con carpeta de la
     * app, o «Sin proyecto». Nulo si es nuevo, o si es solo una subcarpeta de DCIM/BuildLog (crearlo le pone su carpeta de la app).
     */
    fun existing(name: String, projects: List<Project>): Project? =
        projects.firstOrNull { key(it.folder) == key(name) && (it.group != null || it.folder == NO_PROJECT) }

    /**
     * Subcarpetas de DCIM/BuildLog que no son de ninguna carpeta de la app (ni de la papelera, [trashed]) y que la app nunca había
     * visto ([seen], por su [key]): son proyectos nuevos y se crea su carpeta. «Sin proyecto» nunca. Las ya vistas no: así no
     * vuelve la carpeta de antes al renombrar una, ni una borrada del todo cuyas fotos siguen en DCIM.
     */
    fun detected(groups: List<String>, trashed: List<String>, folders: List<String>, seen: Set<String>): List<String> {
        val known = (groups + trashed + NO_PROJECT).map { key(it) }.toSet() + seen
        return folders.filter { key(it) !in known }.distinctBy { key(it) }
    }

    /**
     * Carpetas de DCIM/BuildLog que quedaron con el nombre de antes de renombrar su proyecto: ningún proyecto ([groups], los que no
     * están en la papelera) se llama así, no es «Sin proyecto» y todas sus fotos y videos ([shots]) están ligados por id a un
     * proyecto que existe. Devuelve su [key] → el proyecto al que pasaron (el de la foto más nueva). La cámara no las ofrece como otro
     * proyecto; sus fotos siguen en el proyecto por el id. Si alguna foto no está ligada, la carpeta sigue saliendo (no queda suelta).
     */
    fun renamed(shots: List<ShotE>, groups: List<co.buildlog.app.GroupE>): Map<String, Long> {
        val live = groups.map { it.id }.toSet()
        val names = groups.map { key(it.name) }.toSet() + key(NO_PROJECT)
        return shots.groupBy { key(it.folder) }
            .filter { (k, rows) -> k !in names && rows.all { it.groupId != null && it.groupId in live } }
            .mapValues { (_, rows) -> rows.maxBy { it.takenAt }.groupId!! }
    }

    /**
     * En «Fotos», las carpetas de [renamed] (con el nombre de antes de renombrar su proyecto) salen en la pestaña del proyecto de
     * hoy: su [key] → la [key] del nombre de hoy. Si alguna de sus fotos o videos ([photos]) no tiene fila en la base (puesta con
     * otra app), la carpeta se queda con su nombre: no se sabe de qué proyecto es.
     */
    fun movedTabs(photos: List<Photo>, groups: List<co.buildlog.app.GroupE>): Map<String, String> {
        val loose = photos.filter { it.shot == null }.map { key(it.folder) }.toSet()
        val byId = groups.associateBy { it.id }
        return renamed(photos.mapNotNull { it.shot }, groups).filterKeys { it !in loose }
            .mapNotNull { (k, gid) -> byId[gid]?.let { k to key(it.name) } }.toMap()
    }

    /**
     * Proyecto (id) cuya carpeta en DCIM/BuildLog es [folder], por el nombre (sin tildes ni mayúsculas, como [key]). Entre [groups]
     * prefiere los que no están en la papelera y, entre iguales, el más nuevo (el mismo que muestra «Fotos»). «Sin proyecto» y una
     * carpeta sin proyecto con ese nombre dan nulo.
     */
    fun groupFor(folder: String, groups: List<co.buildlog.app.GroupE>): Long? {
        val k = key(folder)
        if (k == key(NO_PROJECT)) return null
        return groups.filter { key(it.name) == k }
            .sortedWith(compareBy<co.buildlog.app.GroupE> { it.deletedAt != 0L }.thenByDescending { it.createdAt }.thenByDescending { it.id })
            .firstOrNull()?.id
    }

    /**
     * Las fotos y videos del proyecto [gid] (que se llama [name]): las ligadas a él por id y, de las que no tienen proyecto guardado
     * (de antes de la base v12 o puestas con otra app), las de la carpeta con su nombre. Una ligada a otro proyecto no entra
     * aunque esté en esa carpeta.
     */
    fun ofProject(photos: List<Photo>, gid: Long, name: String): List<Photo> {
        val k = key(name); val same = HashMap<String, Boolean>() // miles de fotos, pocas carpetas (0.33.2)
        return photos.filter { p -> p.shot?.groupId?.let { it == gid } ?: same.getOrPut(p.folder) { key(p.folder) == k } }
    }

    /** Un archivo de DCIM/BuildLog según MediaStore. */
    data class Entry(val uri: String, val name: String, val folder: String, val takenAt: Long, val own: Boolean)

    /** Una foto: la limpia (o una copia con marca que perdió su limpia), su copia con marca ([twin]) y sus datos ([shot], si la app los tiene). */
    data class Photo(val uri: String, val name: String, val folder: String, val takenAt: Long, val own: Boolean, val twin: Entry?, val shot: ShotE?)

    /**
     * Une los archivos con las filas guardadas: cada copia con marca va con su foto limpia de la misma carpeta, y cada fila con su
     * archivo (misma dirección y nombre). [stale]: filas cuyo archivo ya no está (se borran). Lo más nuevo primero.
     */
    fun join(entries: List<Entry>, rows: List<ShotE>): Joined {
        val byName = entries.associateBy { it.folder.lowercase() + "/" + it.name.lowercase() }
        val twins = HashMap<String, Entry>()
        val clean = ArrayList<Entry>()
        for (e in entries) {
            val c = if (isMarked(e.name)) byName[e.folder.lowercase() + "/" + cleanName(e.name).lowercase()] else null
            if (c != null) twins[c.uri] = e else clean += e
        }
        val rowOf = rows.associateBy { it.uri }
        val photos = clean.map { e ->
            val r = rowOf[e.uri]?.takeIf { it.name == e.name }
            Photo(e.uri, e.name, e.folder, r?.takenAt ?: e.takenAt, e.own, twins[e.uri], r)
        }.sortedByDescending { it.takenAt }
        val used = photos.mapNotNull { it.shot?.id }.toSet()
        return Joined(photos, rows.filter { it.id !in used }.map { it.id })
    }
    class Joined(val photos: List<Photo>, val stale: List<Long>)
}
