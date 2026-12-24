package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.PlanStore
import android.content.Context
import co.buildlog.app.CompanyStore
import co.buildlog.app.Db
import co.buildlog.app.Fmt
import co.buildlog.app.Limits
import co.buildlog.app.TRASH_DAYS
import java.io.File

/**
 * Los esquemas guardados: un JSON por esquema en files/esquemas (viajan en la copia de seguridad). No van en la base de
 * datos: son pocos, chicos y se leen enteros.
 */
object SketchStore {
    fun dir(c: Context) = File(c.filesDir, "esquemas").apply { mkdirs() }
    private fun file(c: Context, id: String) = File(dir(c), "$id.json")

    /** Identificador nuevo: solo letras y números (sirve de nombre de archivo y pasa el filtro de la copia de seguridad). */
    fun newId(): String = java.lang.Long.toString(System.currentTimeMillis(), 36) + java.lang.Long.toString((Math.random() * 1e6).toLong(), 36)

    /** Lo ya leído de cada archivo, mientras no cambie ni falte memoria (Android suelta las referencias blandas antes de quedarse sin ella). */
    private class Read(val size: Long, val time: Long, val sketch: java.lang.ref.SoftReference<Sketch>)
    private val cache = HashMap<String, Read>()

    /**
     * Todos los archivos, también los de la papelera. Un archivo dañado no impide ver los demás. Solo se leen los que cambiaron: Inicio,
     * el proyecto y la subida lo piden cada vez que se abren, y leer todos los planos completos trababa la app (0.33.2).
     */
    fun all(c: Context): List<Sketch> = all(dir(c))
    internal fun all(dir: File): List<Sketch> = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().let { fs ->
        synchronized(cache) {
            cache.keys.retainAll(fs.map { it.path }.toSet())
            fs.mapNotNull { f ->
                val size = f.length(); val time = f.lastModified()
                cache[f.path]?.takeIf { it.size == size && it.time == time }?.sketch?.get()
                    ?: try { SketchJson.read(f.readText()).copy(id = f.nameWithoutExtension).also { cache[f.path] = Read(size, time, java.lang.ref.SoftReference(it)) } } catch (e: Exception) { null }
            }
        }
    }

    /** Los de la lista (sin los de la papelera), el último cambiado primero. */
    fun list(c: Context): List<Sketch> = all(c).filter { it.deletedAt == 0L }.sortedByDescending { it.updated }

    /** Los de la papelera, el último borrado primero. */
    fun trashed(c: Context): List<Sketch> = all(c).filter { it.deletedAt != 0L }.sortedByDescending { it.deletedAt }

    /** El identificador es el nombre del archivo (aunque el JSON diga otro). */
    fun load(c: Context, id: String): Sketch? = try { SketchJson.read(file(c, id).readText()).copy(id = id) } catch (e: Exception) { null }

    /** Guarda sin dejar el archivo a medias: escribe al lado y luego lo cambia de nombre (de a uno: el editor guarda también al salir). */
    @Synchronized
    fun save(c: Context, s: Sketch) = write(file(c, s.id), SketchJson.write(s)).also { synchronized(cache) { cache.remove(file(c, s.id).path) } }

    /** Escribe [text] en [f] al lado y luego cambia el nombre; si falla (sin espacio), queda el anterior y no queda nada al lado. */
    fun write(f: File, text: String) {
        val tmp = File(f.path + ".tmp")
        try { tmp.writeText(text) } catch (e: Exception) { if (tmp.isFile) tmp.delete(); throw e }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** Esquema nuevo de [project] (el nombre del proyecto); con [groupId] (desde «Planos» del proyecto) queda ligado a él. */
    fun create(c: Context, title: String, project: String = "", groupId: Long? = null, plan: PlanInfo = PlanInfo()): Sketch {
        val now = System.currentTimeMillis()
        val s = Sketch(newId(), Limits.cut(title.trim(), Limits.SKETCH_TITLE), Limits.cut(project.trim(), Limits.FOLDER), now, now,
            plan = plan, groupId = groupId)
        save(c, s)
        return s
    }

    fun rename(c: Context, id: String, title: String) {
        val s = load(c, id) ?: return
        save(c, s.copy(title = Limits.cut(title.trim(), Limits.SKETCH_TITLE), updated = System.currentTimeMillis()))
    }

    fun duplicate(c: Context, id: String): Sketch? {
        val s = load(c, id) ?: return null
        val now = System.currentTimeMillis()
        // La copia es otro plano: número nuevo (se asigna al abrirla), sin revisiones y en borrador.
        val d = PlanIssue.forCopy(s).copy(id = newId(), title = Limits.cut(s.title + " (copia)", Limits.SKETCH_TITLE), created = now, updated = now,
            deletedAt = 0L)
        save(c, d)
        return d
    }

    /** «Borrar»: a la papelera (se restaura durante [TRASH_DAYS] días; después se borra del todo, ver [purgeOld]). */
    fun trash(c: Context, id: String, now: Long = System.currentTimeMillis()) {
        val s = load(c, id) ?: return
        save(c, s.copy(deletedAt = now))
    }

    fun restore(c: Context, id: String) {
        val s = load(c, id) ?: return
        save(c, s.copy(deletedAt = 0L))
    }

    /**
     * Borra el archivo del todo (desde la papelera), con sus revisiones congeladas menos las que están en algún informe (el
     * informe es un documento cerrado: sigue mostrando su revisión). No se puede deshacer.
     */
    fun purge(c: Context, id: String) {
        load(c, id)?.let { keepNumber(c, it) }; file(c, id).delete(); dropRevs(c, setOf(id)); PlanCards.dropThumb(c, id); cleanPlans(c)
    }

    /** Borra los planos recibidos que ya no usa ningún esquema (ni en la papelera, ni una revisión congelada). */
    fun cleanPlans(c: Context) {
        // También los planos pegados a las referencias externas (0.24.0).
        runCatching { PlanStore.clean(PlanStore.dir(c), (all(c) + frozenAll(c)).flatMap { s -> s.base?.let { listOf(it.file) + it.xrefs.values }.orEmpty() }.toSet()) }
    }

    /** Borra del todo lo que entró a la papelera antes de [before] (con Long.MAX_VALUE: «Vaciar»). */
    fun purgeOld(c: Context, before: Long = System.currentTimeMillis() - TRASH_DAYS * 86_400_000L) {
        expired(trashed(c), before).forEach { keepNumber(c, it); file(c, it.id).delete(); PlanCards.dropThumb(c, it.id) }
        // Las copias congeladas de esquemas que ya no están (borrados antes, o cuyo informe se borró después).
        val names = dir(c).list().orEmpty().toList()
        val have = names.filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.toSet()
        dropRevs(c, names.mapNotNull { revOf(it)?.first }.toSet() - have)
        cleanPlans(c)
    }

    // ---------- revisiones emitidas (etapa 2) ----------

    /** Nombre de la copia congelada de la Rev [n]: «<id>.r<n>.rev» (no termina en .json: no sale en la lista ni se edita). */
    fun revName(id: String, n: Int) = "$id.r$n.rev"

    /** El número de revisión si [name] es una copia congelada de [id]. */
    fun revNumber(name: String, id: String): Int? = revOf(name)?.takeIf { it.first == id }?.second

    /** «<id>.r<n>.rev» → (id, n); otro archivo → nulo. */
    fun revOf(name: String): Pair<String, Int>? = REV.matchEntire(name)?.let { m ->
        m.groupValues[2].toIntOrNull()?.takeIf { it >= 1 }?.let { m.groupValues[1] to it }
    }
    private val REV = Regex("^([A-Za-z0-9_-]+)\\.r(\\d{1,4})\\.rev$")

    /** De [files], las copias congeladas de [ids] que no lleva ningún informe ([used]: los «<id>#<rev>» de los informes). */
    fun revsToDrop(files: List<String>, ids: Set<String>, used: Set<String>): List<String> {
        val keep = used.mapNotNull { PlanRef.parse(it) }.toSet()
        return files.filter { f -> revOf(f)?.let { (id, n) -> id in ids && PlanRef(id, n) !in keep } ?: false }
    }

    /** Las revisiones que están en algún informe (también en la papelera); nulo si no se pudo leer la base: no se borra nada. */
    private fun inReports(c: Context): Set<String>? = runCatching { Db.open(c).dao().sketchRefs().toSet() }.getOrNull()

    private fun dropRevs(c: Context, ids: Set<String>) {
        if (ids.isEmpty()) return
        val names = dir(c).list().orEmpty().toList()
        if (names.none { n -> revOf(n)?.first in ids }) return
        val used = inReports(c) ?: return
        revsToDrop(names, ids, used).forEach { File(dir(c), it).delete() }
    }

    /** Las revisiones congeladas de [id] que hay en el teléfono, de menor a mayor. */
    fun frozen(c: Context, id: String): List<Int> = dir(c).list().orEmpty().mapNotNull { revNumber(it, id) }.sorted()

    /** Todas las copias congeladas (para no borrar el plano de fondo que usan). */
    private fun frozenAll(c: Context): List<Sketch> = dir(c).listFiles { f -> f.isFile && revOf(f.name) != null }.orEmpty()
        .mapNotNull { f -> try { SketchJson.read(f.readText()) } catch (e: Exception) { null } }

    /** La Rev [n] de [id] tal como se emitió; nula si ya no está. */
    fun revision(c: Context, id: String, n: Int): Sketch? =
        try { SketchJson.read(File(dir(c), revName(id, n)).readText()).copy(id = id) } catch (e: Exception) { null }

    /**
     * Emite [s] (el del editor, con lo último): le pone número si no tiene, congela la Rev N en su archivo (que nunca se
     * reescribe) y guarda el esquema. Devuelve el esquema emitido.
     */
    @Synchronized
    fun issue(c: Context, s: Sketch, purpose: Purpose, desc: String, now: Long = System.currentTimeMillis()): Sketch {
        var t = s
        if (t.plan.number.isBlank()) t = t.copy(plan = t.plan.copy(number = nextNumber(c, t)))
        val e = PlanIssue.issue(t, purpose, desc, Fmt.day(now), now, frozen(c, s.id).maxOrNull() ?: 0, SketchFiles.today(c))
        val f = File(dir(c), revName(e.id, e.issued!!.rev))
        check(!f.exists()) { "La Rev ${e.issued.rev} ya estaba emitida" }
        val tmp = File(f.path + ".tmp")
        tmp.writeText(SketchJson.write(e))
        if (!tmp.renameTo(f)) { tmp.delete(); throw java.io.IOException("No se pudo guardar la Rev ${e.issued.rev}") }
        save(c, e)
        keepNumber(c, e)
        return e
    }

    // ---------- números de plano (auditoría 2026-12-13) ----------
    /** El mayor número de plano usado por proyecto e iniciales ([PlanNumber.markKeys]): sigue aunque el plano se borre del todo. */
    private fun marks(c: Context) = c.getSharedPreferences("planos_numeros", Context.MODE_PRIVATE)

    /** Anota el número de [s] como usado en su proyecto (al emitir y antes de borrarlo del todo): ese número no vuelve a salir. */
    fun keepNumber(c: Context, s: Sketch) {
        val p = marks(c)
        val up = PlanNumber.marksOf(s).filter { (k, n) -> n > p.getInt(k, 0) }
        if (up.isNotEmpty()) p.edit().apply { up.forEach { (k, n) -> putInt(k, n) } }.apply()
    }

    /** Número para [s]: el siguiente de su proyecto con las iniciales de quien elabora, sin repetir los de planos ya borrados. */
    fun nextNumber(c: Context, s: Sketch): String {
        val author = CompanyStore.load(c).author
        val p = marks(c)
        val mark = PlanNumber.markKeys(s, PlanNumber.initials(author)).maxOf { p.getInt(it, 0) }
        return PlanNumber.forSketch(s, all(c), author, mark)
    }

    /** Los de [list] que están en la papelera desde antes de [before]. */
    fun expired(list: List<Sketch>, before: Long): List<Sketch> = list.filter { it.deletedAt != 0L && it.deletedAt < before }
}
