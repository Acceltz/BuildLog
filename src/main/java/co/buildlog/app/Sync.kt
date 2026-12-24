package co.buildlog.app

import android.content.Context
import androidx.work.*
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Trae la lista de proyectos y sube el PDF de cada informe que cambió desde la última subida, los planos emitidos y los videos.
 * Rutas en Dropbox (etapa 2): /<proyecto>/Informes·Planos·Videos/<ingeniero>/…; los informes subidos antes siguen en
 * /<proyecto>/<ingeniero>/ ([TeamRules.reportFolder]). Nunca reemplaza ni borra: cada cambio queda como un archivo nuevo, así el
 * administrador conserva el historial.
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        val team = TeamStore.load(c) ?: return Result.success()
        return try {
            val r = Sync.run(c, team)
            Sync.status(c, r.message, ok = r.ok, alert = r.alert)
            if (r.cut) Result.retry() else Result.success() // un video se cortó: sigue pronto, donde iba
        } catch (e: kotlinx.coroutines.CancellationException) {
            Sync.progress(c, "") // un video a medias sigue en la próxima, donde iba
            throw e // la reemplazó «Sincronizar ahora» o Android la detuvo: no es un error
        } catch (e: Dropbox.AuthError) {
            Sync.status(c, "${e.message}. Pide un código nuevo al administrador.", ok = false)
            Result.failure()
        } catch (e: Dropbox.Rejected) {
            Sync.status(c, "${e.message}.", ok = false)
            Result.failure()
        } catch (e: IOException) {
            // 0.21 (A11): sin señal no es un error: el Inicio lo dice en ámbar («esperan señal · se suben solos»), no en rojo.
            Sync.status(c, "Sin conexión con Dropbox; se reintentará (${e.message})", ok = false, alert = false)
            Result.retry()
        } catch (e: Throwable) { // también errores graves (p. ej. del motor de PDF), para que el usuario los vea
            Sync.status(c, "Error al sincronizar: ${e.message ?: e}", ok = false)
            Result.failure()
        }
    }
}

object Sync {
    private const val PERIODIC = "sync-equipo"
    const val NOW = "sync-equipo-ahora"
    private fun p(c: Context) = c.getSharedPreferences("sync", Context.MODE_PRIVATE)

    fun lastRun(c: Context) = p(c).getLong("lastRun", 0L)
    fun lastMsg(c: Context) = p(c).getString("lastMsg", "") ?: ""
    /** La última sincronización terminó sin nada que corregir (sin internet, Dropbox lleno o algo sin vincular = falso). */
    fun lastOk(c: Context) = p(c).getBoolean("lastOk", true)
    /** La última sincronización no pudo subir algo por un problema (sin internet, código anulado, Dropbox lleno, un archivo): aviso en el Inicio. */
    fun lastAlert(c: Context) = p(c).getBoolean("lastAlert", false)
    fun status(c: Context, msg: String, ok: Boolean, alert: Boolean = !ok) {
        val now = System.currentTimeMillis()
        val log = UploadQueue.pushLog(p(c).getString("log", null), UploadQueue.LogEntry(now, msg, ok))
        p(c).edit().putLong("lastRun", now).putString("lastMsg", msg).putBoolean("lastOk", ok)
            .putBoolean("lastAlert", alert).remove("progress").putString("log", log).apply()
    }
    /** «Registro de subidas» (0.21): lo que dijeron las últimas sincronizaciones, la última primero. */
    fun log(c: Context): List<UploadQueue.LogEntry> = UploadQueue.readLog(p(c).getString("log", null))
    /** Lo que está haciendo ahora («Subiendo video 2 de 5…»); se borra al terminar ([status]). */
    fun progress(c: Context) = p(c).getString("progress", "") ?: ""
    internal fun progress(c: Context, msg: String) = p(c).edit().putString("progress", msg).apply()

    private fun constraints(t: TeamConfig) = Constraints.Builder()
        .setRequiredNetworkType(if (t.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build()

    /** Programa la sincronización periódica según el equipo guardado (o la cancela si no hay equipo). */
    fun schedule(c: Context) {
        val wm = WorkManager.getInstance(c)
        val t = TeamStore.load(c)
        if (t == null || t.member.isBlank()) { wm.cancelUniqueWork(PERIODIC); return }
        val req = PeriodicWorkRequestBuilder<SyncWorker>(t.hours.toLong(), TimeUnit.HOURS)
            .setConstraints(constraints(t))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun now(c: Context) {
        val t = TeamStore.load(c) ?: return
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancel(c: Context) {
        WorkManager.getInstance(c).cancelUniqueWork(PERIODIC)
        WorkManager.getInstance(c).cancelUniqueWork(NOW)
    }

    /**
     * Opciones del PDF para la huella. Con las opciones de la 1.4 en su valor de fábrica da el mismo texto que la 1.3:
     * si no, al actualizar la app se volverían a subir todos los informes (y Dropbox los duplicaría con «(1)»).
     */
    internal fun settingsKey(s: PdfSettings): String {
        // Las opciones se comparan normalizadas (etiquetas en blanco = la de fábrica). Todo lo agregado desde la 1.4 va
        // después de pageTotal: si está como viene de fábrica no cuenta, y la huella queda igual a la de la 1.3.
        val n = s.copy(photoLabel = s.label(), stationLabel = s.stationLbl()).toString()
        val d = PdfSettings().toString()
        val old = n.substringBefore(", photoNumber=") + ")"
        // La cola se corta en findingsTable (la última opción de la 2.4): una opción nueva agregada después no cambia la
        // huella de quien ya cambió alguna. Opciones nuevas: sumarlas aquí como «|nombre=valor» solo si no están de fábrica.
        fun tail(x: String) = x.substringAfter(", photoNumber=").substringBefore(", findingsTable=") +
            ", findingsTable=" + x.substringAfter(", findingsTable=").substringBefore(",").substringBefore(")") + ")"
        val extra = tail(n)
        val base = if (extra == tail(d)) old else "$old+$extra"
        // Lo de SelloCam (2.10) va en un solo texto: de fábrica está vacío y no cuenta.
        return base + markKey(s) + if (s.markDesign.isEmpty()) "" else "|markDesign=" + s.markDesign
    }

    /** Opciones de la marca (2.6), después de findingsTable: «|nombre=valor» solo las que no están de fábrica. */
    private fun markKey(s: PdfSettings): String =
        s.markExtras().zip(PdfSettings().markExtras()).filter { (a, b) -> a.second != b.second }.joinToString("") { (a, _) -> "|${a.first}=${a.second}" }

    /** Lo de un elemento que cambia el PDF; los campos nuevos solo cuentan si tienen algo (para no cambiar huellas viejas). */
    internal fun itemKey(i: ItemE, before: ItemE?): String {
        val sb = StringBuilder().append(i.id).append('|').append(i.position).append('|').append(i.type).append('|')
            .append(i.title).append('|').append(i.body).append('|').append(i.note).append('|').append(i.photo).append('|').append(i.ann)
        if (i.fullPage) sb.append("|full")
        if (i.station.isNotEmpty()) sb.append("|st=").append(i.station)
        if (i.lat != null && i.lon != null) sb.append("|gps=").append(i.lat).append(',').append(i.lon)
        if (i.status.isNotEmpty()) sb.append("|hz=").append(i.status)
        if (i.layout.isNotEmpty()) sb.append("|dis=").append(i.layout)
        if (i.filter.isNotEmpty()) sb.append("|fil=").append(i.filter)
        if (i.kind.isNotEmpty()) sb.append("|tipo=").append(i.kind)
        if (i.parentId != 0L) sb.append("|en=").append(i.parentId)
        if (i.address.isNotEmpty()) sb.append("|dir=").append(i.address)
        if (i.alt != null) sb.append("|alt=").append(i.alt)
        if (i.heading != null) sb.append("|rumbo=").append(i.heading)
        if (i.beforeId != 0L) sb.append("|antes=").append(i.beforeId).append(':').append(before?.photo).append(':').append(before?.ann).append(if (before?.filter.isNullOrEmpty()) "" else ":" + before?.filter)
        return sb.toString()
    }

    /**
     * Huella del contenido del informe y de las opciones del PDF: si no cambia, no se vuelve a subir. [tags] falso: la de antes de
     * la 0.18.1, sin los componentes; [textBefore] falso: la de antes de la 0.23, con el «antes» que es texto mirado como texto (ver
     * [adopted] y [adoptedAny]).
     */
    internal fun fingerprint(group: String, r: ReportE, items: List<ItemE>, s: PdfSettings, lookup: Map<Long, ItemE>, tags: Boolean = true,
                             textBefore: Boolean = true): String {
        val sb = StringBuilder().append(group).append('\u0001').append(r.title).append('\u0001').append(r.createdAt).append('\u0001').append(settingsKey(s))
        if (r.coverId != 0L) sb.append("\u0001portada=").append(r.coverId) // la foto de portada sale en la portada del PDF
        // Con la línea «Componente» en la marca, los componentes salen en cada foto del PDF (auditoría 2026-12-14, hallazgo 10). De
        // fábrica está apagada: la huella de siempre no cambia.
        if (tags && s.stamp && s.markTags && r.tags.isNotEmpty()) sb.append("\u0001tags=").append(r.tags)
        // Un «antes» que es un texto sale en el PDF con su primera foto (0.22): la huella mira esa foto, no el texto (si se anotaba
        // la foto, el PDF no se volvía a subir solo). Un texto sin fotos queda como antes.
        val kids by lazy { lookup.values.filter { it.parentId != 0L }.groupBy { it.parentId } }
        for (i in items) {
            val b = lookup[i.beforeId]
            val shown = if (textBefore && b?.type == "text") Finding.beforePhoto(b) { kids[it].orEmpty() } ?: b else b
            sb.append('\u0002').append(itemKey(i, shown))
        }
        return MessageDigest.getInstance("SHA-256").digest(sb.toString().toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /**
     * Etapa 4 (hallazgo 9): el administrador solo corrigió mayúsculas o tildes de la carpeta del proyecto. [olds]: cómo se llamaba
     * ([Projects.before] y la carpeta guardada del informe); [fp]: la huella del informe con un nombre de proyecto. Si con un nombre
     * viejo que se escribe igual ([TeamRules.norm]) la huella da la guardada ([saved]), nada más cambió y el PDF sería idéntico.
     */
    /**
     * 0.18.1: la huella lleva ahora los componentes. Un informe que estaba al día con la huella de antes ([old], sin ellos) no se
     * vuelve a subir solo por eso: al actualizar se subirían de una vez todos los que tienen componentes, repetidos en Dropbox.
     */
    internal fun adopted(saved: String?, fp: String, old: () -> String): Boolean = saved != null && saved != fp && saved == old()

    /**
     * [adopted] con las huellas de antes ([old] recibe `tags`): la de antes de la 0.18.1 y la de la 0.18.1 a la 0.22 (el «antes» que es
     * texto se miraba como texto). 0.23: un informe al día no se vuelve a subir (repetido en Dropbox) solo porque cambió la huella.
     */
    internal fun adoptedAny(saved: String?, fp: String, old: (tags: Boolean) -> String): Boolean =
        adopted(saved, fp) { old(false) } || adopted(saved, fp) { old(true) }

    internal fun onlyRespelled(saved: String?, project: String, olds: Collection<String?>, fp: (String) -> String): Boolean =
        saved != null && olds.filterNotNull().distinct()
            .any { it != project && TeamRules.norm(it) == TeamRules.norm(project) && fp(it) == saved }

    /**
     * Lo que dejó una sincronización. [uploaded]: informes subidos; [plans]: revisiones emitidas subidas; [videos]: videos subidos;
     * [videoWifi]: videos que esperan Wi‑Fi; [videoHalf]: videos a medias; [plansLoose]/[videosLoose]: sin proyecto; [unreadable]:
     * videos que no se pudieron leer; [cut]: un video se cortó por la red (conviene reintentar pronto); [noticed]: informes cuyo
     * PDF subido dejó algo por fuera (signos, textos cortados: [PdfExporter.notice]); no es un error, solo se dice.
     */
    class Result(val uploaded: Int, val created: Int, val orphans: List<String>, val unlinked: List<String>,
                 val failed: List<String> = emptyList(), val plans: Int = 0, val videos: Int = 0, val videoWifi: Int = 0,
                 val videoHalf: Int = 0, val plansLoose: Int = 0, val videosLoose: Int = 0, val unreadable: Int = 0,
                 val cut: Boolean = false, val noticed: List<String> = emptyList()) {
        val message get() = TeamRules.message(TeamRules.Summary(uploaded, plans, videos, created, orphans, unlinked, videoWifi, videoHalf,
            plansLoose, videosLoose, unreadable)) +
            (if (failed.isEmpty()) "" else " No se pudo generar o subir: " + failed.joinToString(", ") { "«$it»" } + " (los demás sí se subieron).") +
            if (noticed.isEmpty()) "" else " En el PDF subido de " + noticed.joinToString(", ") { "«$it»" } +
                " no salieron algunas fotos o signos, o se cortó algún texto: genéralo en Exportar para ver qué."
        /** Nada que corregir: lo que espera Wi‑Fi o quedó a medias no es un error. */
        val ok get() = orphans.isEmpty() && unlinked.isEmpty() && failed.isEmpty() && unreadable == 0
        /**
         * Algo no subió por un problema (aviso en el Inicio). No cuentan lo sin vincular (ya lo dice cada proyecto en el Inicio) ni
         * los videos ilegibles (no se arreglan solos: quedarían avisando siempre; se ven en Equipo Dropbox).
         */
        val alert get() = failed.isNotEmpty()
    }

    /** Una sola sincronización a la vez: la automática y «Sincronizar ahora» pueden coincidir y subirían dos veces lo mismo. */
    private val lock = Mutex()
    /** Los videos tienen su propio turno: pueden tardar, y «Subir a Dropbox» (que usa [lock]) no debe esperarlos. */
    private val videoLock = Mutex()

    /**
     * Importa proyectos y sube lo que cambió: informes, planos emitidos y videos, en ese orden (lo grande al final). Solo sube a
     * carpetas que existen hoy en Dropbox con ese nombre exacto: un ingeniero no puede crear proyectos nuevos en el Dropbox del
     * administrador (las subcarpetas Informes, Planos, Videos y la del ingeniero sí las crea Dropbox al subir). [metered]: la red es
     * de datos móviles; con «Solo con Wi‑Fi» los videos esperan.
     */
    suspend fun run(c: Context, t: TeamConfig, dao: AppDao = Db.open(c).dao(), cloud: Cloud = DropboxCloud(t),
                    metered: Boolean = metered(c)): Result {
        if (t.member.isBlank()) return Result(0, 0, emptyList(), emptyList())
        val f = lock.withLock { files(c, t, dao, cloud) }
        val v = videoLock.withLock { withContext(Dispatchers.IO) { videos(c, t, dao, cloud, f.projects, f.quiet, metered) } }
        val r = f.result
        return Result(r.uploaded, r.created, r.orphans, (r.unlinked + v.unlinked).distinct(), r.failed + v.failed, r.plans, v.up,
            v.wifi, v.half, r.plansLoose, v.loose, v.unreadable, v.cut, r.noticed)
    }

    /** Lo que dejan informes y planos: el resultado, los proyectos de esta persona y las obras que ya se avisan aparte ([quiet]). */
    private class Files(val result: Result, val projects: List<String>, val quiet: Set<Long>)

    private suspend fun files(c: Context, t: TeamConfig, dao: AppDao, cloud: Cloud): Files {
        val folders = cloud.folders()
        val projects = Access.projects(c, folders) // con directorio: solo los proyectos de esta persona
        val imported = Projects.import(c, dao, projects, folders)
        val settings = SettingsStore.load(c)
        val all = dao.allGroups()
        val groups = all.associateBy { it.id }
        val links = Projects.links(c)
        val prefs = p(c)
        // Obras sin carpeta que no se cuentan como «sin vincular»: las huérfanas (tienen su propio aviso) y las de otro rol.
        val quiet = (imported.orphans + imported.foreign).toSet()
        var uploaded = 0
        val unlinked = linkedSetOf<String>()
        val failed = mutableListOf<String>()
        val lookups = HashMap<Long, Map<Long, ItemE>>() // una lectura por obra, no una por informe
        val tmp = File(c.cacheDir, "sync").apply { mkdirs() }
        // De último, los que ya se cortaron (un PDF pesado con mala señal): si no, los livianos nunca subían (0.33.1).
        val reports = dao.allReports().sortedWith(compareBy({ prefs.getInt("n_${it.id}", 0) }, { it.id }))
        var cut: IOException? = null
        for (r in reports) {
            val g = groups[r.groupId]?.name ?: ""
            val items = dao.itemsOf(r.id)
            if (items.isEmpty()) continue
            val project = TeamRules.target(r.groupId, links, projects)
            if (project == null) { if (r.groupId !in quiet) unlinked += g; continue }
            val lookup = lookups.getOrPut(r.groupId) { dao.itemsOfGroup(r.groupId).associateBy { it.id } }
            val fp = fingerprint(project + '\u0001' + g, r, items, settings, lookup)
            val saved = prefs.getString("h_${r.id}", null)
            if (saved == fp) continue
            if (adoptedAny(saved, fp) { t -> fingerprint(project + '\u0001' + g, r, items, settings, lookup, tags = t, textBefore = false) }) {
                prefs.edit().putString("h_${r.id}", fp).apply()
                continue
            }
            // El administrador solo corrigió mayúsculas o tildes de la carpeta: queda al día sin volver a subir el mismo PDF.
            val olds = listOf(Projects.before(c, r.groupId), prefs.getString("d_${r.id}", null)?.removePrefix("/")?.substringBefore('/'))
            if (onlyRespelled(saved, project, olds) { fingerprint(it + '\u0001' + g, r, items, settings, lookup) }) {
                prefs.edit().putString("h_${r.id}", fp).apply()
                continue
            }
            val pdf = File(tmp, "r${r.id}.pdf")
            var plans = emptyMap<String, co.buildlog.app.sketch.ReportPlan>()
            progress(c, "Subiendo «${r.title}»…")
            prefs.edit().putInt("n_${r.id}", prefs.getInt("n_${r.id}", 0) + 1).apply()
            try {
                // Los planos del informe (etapa 2) con su mapa de fondo; sin planos no hace nada.
                plans = co.buildlog.app.sketch.ReportPlans.prepare(c, items, settings.paper)
                val co = company(c) // la de este PDF: puede cambiar mientras sube
                val ex = PdfExporter(c, settings)
                ex.export(g, r, items, into = pdf, lookup = lookup, plans = plans)
                // La carpeta con que se subió la vez pasada (o la de antes de la etapa 2): la nueva versión va ahí mismo.
                val folder = TeamRules.reportFolder(project, t.member, prefs.getString("d_${r.id}", null), prefs.contains("h_${r.id}"))
                val now = System.currentTimeMillis()
                val path = TeamRules.reportPath(folder, r.title, Fmt.stamp(now))
                uploadJson(c, cloud, path, r, dao, items, groups[r.groupId], project, t.member, now) // la ficha primero (0.20.0)
                // Más de 150 MiB (200 fotos en calidad Alta) va en trozos: Dropbox no lo recibe de una vez (etapa 4).
                ChunkUpload.file(cloud, path, pdf)
                // «w_»: el PDF subido dejó algo por fuera; se dice en cada resumen hasta que una versión nueva suba sin avisos.
                prefs.edit().putString("h_${r.id}", fp).putString("d_${r.id}", folder).putLong("t_r${r.id}", System.currentTimeMillis()).remove("n_${r.id}").putString("c_${r.id}", co)
                    .apply { if (ex.notice() != null) putBoolean("w_${r.id}", true) else remove("w_${r.id}") }.apply()
                uploaded++
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Dropbox.Conflict) { failed += r.title // Dropbox no acepta ESE archivo: los demás siguen (etapa 4)
            } catch (e: IOException) { cut = e; break // sin conexión o código anulado: se prueban los planos y se reintenta todo después
            } catch (e: Dropbox.Rejected) { throw e // Dropbox lleno: tampoco cabrán los demás
            } catch (e: Throwable) {
                // Un informe que no se puede generar (p. ej. sin memoria) no frena a los demás; queda para el próximo intento.
                failed += r.title
            } finally {
                pdf.delete()
                co.buildlog.app.sketch.ReportPlans.recycle(plans)
            }
        }
        val pl = plans(c, t, cloud, all, links, projects, quiet, unlinked, failed)
        cut?.let { throw it }
        val orphans = imported.orphans.mapNotNull { groups[it]?.name }
        val noticed = reports.filter { prefs.getBoolean("w_${it.id}", false) }.map { it.title }
        return Files(Result(uploaded, imported.created, orphans, unlinked.toList(), failed, plans = pl.first, plansLoose = pl.second,
            noticed = noticed), projects, quiet)
    }

    // ---------- planos emitidos (etapa 2) ----------

    /** Ya subió la Rev [n] del esquema [id] (todos sus archivos). Cada archivo, mientras tanto: «<clave>_pdf», «_dxf», «_xml». */
    private fun planKey(id: String, n: Int) = "p_${id}_$n"

    /**
     * Cada revisión emitida (la copia congelada `<id>.r<N>.rev`) sube una sola vez a Planos/<ingeniero>: PDF, DXF y, si tiene ejes o
     * puntos, LandXML, con el número, el título y la revisión en el nombre. Un borrador no sube; los esquemas de la papelera
     * tampoco. Devuelve (revisiones subidas, revisiones de esquemas sin proyecto).
     */
    private suspend fun plans(c: Context, t: TeamConfig, cloud: Cloud, groups: List<GroupE>, links: Map<Long, String>,
                              projects: List<String>, quiet: Set<Long>, unlinked: MutableSet<String>, failed: MutableList<String>): Pair<Int, Int> {
        val prefs = p(c)
        var up = 0
        var loose = 0
        val tmp = File(c.cacheDir, "sync/plano")
        for (s in co.buildlog.app.sketch.SketchStore.list(c).sortedBy { it.created }) {
            val todo = co.buildlog.app.sketch.SketchStore.frozen(c, s.id).filter { !prefs.contains(planKey(s.id, it)) }
            if (todo.isEmpty()) continue
            val gid = co.buildlog.app.sketch.SketchLinks.groupOf(s, groups)
            val project = gid?.let { TeamRules.target(it, links, projects) }
            if (project == null) {
                if (gid == null) loose += todo.size else if (gid !in quiet) groups.firstOrNull { it.id == gid }?.let { unlinked += it.name }
                continue
            }
            val folder = TeamRules.folder(project, TeamRules.PLANS, t.member)
            for (n in todo) {
                progress(c, "Subiendo el plano «${s.title}» Rev $n…")
                val rev = co.buildlog.app.sketch.SketchStore.revision(c, s.id, n)
                if (rev == null) { failed += "Rev $n de «${s.title}» (no se pudo leer)"; continue }
                val name = TeamRules.planName(rev.plan.number, rev.title, n)
                try {
                    for (ext in co.buildlog.app.sketch.PlanCloud.kinds(rev)) {
                        val key = planKey(s.id, n) + "_" + ext
                        if (prefs.contains(key)) continue // ya subió en un intento anterior que se cortó
                        val f = co.buildlog.app.sketch.PlanCloud.write(c, rev, ext, tmp)
                        try { ChunkUpload.file(cloud, "$folder/$name.$ext", f) } finally { f.delete() }
                        prefs.edit().putString(key, "$folder/$name.$ext").apply()
                    }
                    prefs.edit().putString(planKey(s.id, n), folder).putLong("t_" + planKey(s.id, n), System.currentTimeMillis())
                        .apply { co.buildlog.app.sketch.PlanCloud.ALL.forEach { remove(planKey(s.id, n) + "_" + it) } }.apply()
                    up++
                } catch (e: kotlinx.coroutines.CancellationException) { throw e
                } catch (e: Dropbox.Conflict) { failed += name
                } catch (e: IOException) { throw e
                } catch (e: Dropbox.Rejected) { throw e
                } catch (e: Throwable) {
                    failed += name
                }
            }
        }
        return up to loose
    }

    // ---------- videos (etapa 2) ----------

    /** ¿La red de ahora es de datos (medida)? Si no se sabe, sí: lo prudente para los videos. */
    fun metered(c: Context): Boolean = runCatching {
        (c.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered
    }.getOrDefault(true)

    private class Videos(val up: Int = 0, val wifi: Int = 0, val half: Int = 0, val loose: Int = 0, val unreadable: Int = 0,
                         val unlinked: List<String> = emptyList(), val failed: List<String> = emptyList(), val cut: Boolean = false)

    /**
     * Los videos de la cámara suben una sola vez («v_<id>» = la ruta) a Videos/<ingeniero>, en trozos ([ChunkUpload]): lo que va
     * subido de cada uno se guarda («vs_<id>») y, si se corta, sigue donde iba. Con «Solo con Wi‑Fi» y datos móviles esperan
     * (también con «Sincronizar ahora»: un video gasta muchos datos). En la app el video se abre de DCIM; de Dropbox no se baja nada.
     */
    private suspend fun videos(c: Context, t: TeamConfig, dao: AppDao, cloud: Cloud, projects: List<String>, quiet: Set<Long>,
                               metered: Boolean): Videos {
        val prefs = p(c)
        val todo = dao.videos().filter { !prefs.contains("v_${it.id}") }.sortedBy { it.takenAt }
        if (todo.isEmpty()) return Videos()
        val groups = dao.allGroups()
        val links = Projects.links(c)
        var loose = 0
        val unlinked = linkedSetOf<String>()
        val ready = mutableListOf<Pair<co.buildlog.app.photos.ShotE, String>>()
        for (v in todo) {
            val gid = v.groupId?.takeIf { id -> groups.any { it.id == id } } ?: co.buildlog.app.photos.DcimNames.groupFor(v.folder, groups)
            val project = gid?.let { TeamRules.target(it, links, projects) }
            when {
                project != null -> ready += v to TeamRules.videoPath(project, t.member, v.name)
                gid == null -> loose++
                gid !in quiet -> groups.firstOrNull { it.id == gid }?.let { unlinked += it.name }
            }
        }
        if (ready.isNotEmpty() && metered && t.wifiOnly) return Videos(wifi = ready.size, loose = loose, unlinked = unlinked.toList())
        var up = 0
        var unreadable = 0
        var cut = false
        val failed = mutableListOf<String>()
        val job = currentCoroutineContext()
        for ((k, pair) in ready.withIndex()) {
            val (v, path) = pair
            val label = "Subiendo video ${k + 1} de ${ready.size}"
            progress(c, "$label…")
            try {
                uploadVideo(c, cloud, v, path, label) { job.ensureActive() }
                prefs.edit().putString("v_${v.id}", path).remove("vs_${v.id}").putLong("t_v${v.id}", System.currentTimeMillis()).apply()
                up++
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Gone) { prefs.edit().remove("vs_${v.id}").apply() // se borró de la galería: no hay nada que subir
            } catch (e: ChunkUpload.Unreadable) { unreadable++ // cambió o no hay permiso: los demás siguen
            } catch (e: Dropbox.Conflict) { failed += v.name    // Dropbox no acepta ESE archivo
            } catch (e: Dropbox.AuthError) { throw e
            } catch (e: IOException) { cut = true; break }      // sin red: lo subido queda guardado y sigue en la próxima
        }
        val half = ready.count { (v, _) -> !prefs.contains("v_${v.id}") && prefs.contains("vs_${v.id}") }
        return Videos(up, 0, half, loose, unreadable, unlinked.toList(), failed, cut)
    }

    /** El video ya no está en el teléfono (se borró de la galería; en Android 13+ su fila queda): se omite sin aviso. */
    private class Gone : Exception()

    /** El nombre del archivo de [u] en el teléfono (DISPLAY_NAME de MediaStore; en las pruebas, «file:»); nulo si no se sabe. */
    private fun nameOf(c: Context, u: android.net.Uri): String? =
        if (u.scheme == "file") u.path?.let { File(it).name }
        else try {
            c.contentResolver.query(u, arrayOf(android.provider.MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: Exception) { null }

    /** Sube el video [v] (de DCIM, por su dirección de MediaStore) a [path], siguiendo la subida a medias si hay. */

    private fun uploadVideo(c: Context, cloud: Cloud, v: co.buildlog.app.photos.ShotE, path: String, label: String, check: () -> Unit) {
        val uri = android.net.Uri.parse(v.uri)
        // Etapa 4 (hallazgo 8): restaurada la copia en otro teléfono, esa dirección de la galería puede ser otro archivo (un video de
        // WhatsApp). Como con las fotos ([co.buildlog.app.photos.DcimNames]), solo es el mismo si se llama igual. Si no se sabe el
        // nombre (la fila ya no está, falta el permiso), abrirlo decide como antes: ya no está o no se puede leer.
        nameOf(c, uri)?.let { if (it != v.name) throw Gone() }
        val pfd = try { c.contentResolver.openFileDescriptor(uri, "r") }
            catch (e: java.io.FileNotFoundException) { throw Gone() }
            catch (e: Exception) { throw ChunkUpload.Unreadable("No se pudo abrir ${v.name}", e) }
            ?: throw ChunkUpload.Unreadable("No se pudo abrir ${v.name}")
        pfd.use { fd ->
            val size = fd.statSize.takeIf { it >= 0 } ?: throw ChunkUpload.Unreadable("No se sabe el tamaño de ${v.name}")
            java.io.FileInputStream(fd.fileDescriptor).channel.use { ch ->
                val read = { off: Long, buf: ByteArray, len: Int ->
                    try {
                        val bb = java.nio.ByteBuffer.wrap(buf, 0, len)
                        var at = off
                        while (bb.hasRemaining()) { val k = ch.read(bb, at); if (k < 0) throw java.io.EOFException("el video cambió"); at += k }
                    } catch (e: IOException) { throw ChunkUpload.Unreadable("No se pudo leer ${v.name}", e) }
                }
                val key = "vs_${v.id}"
                val prefs = p(c)
                ChunkUpload.upload(cloud, path, size, read, ChunkUpload.State.parse(prefs.getString(key, null)), { st ->
                    prefs.edit().apply { if (st == null) remove(key) else putString(key, st.text()) }.commit()
                    if (st != null) progress(c, "$label · ${UploadQueue.percent(st.offset, st.size)} %") // 0.21: cuánto va
                }, check = check)
            }
        }
    }

    /**
     * Informes por subir de cada proyecto (para «Sin subir» del Inicio): los que nunca se subieron y los que cambiaron después de la
     * última subida. Usa la misma huella de [run] (con el proyecto vinculado de hoy), sin armar ningún PDF ni usar la red. Los
     * informes de proyectos sin vincular cuentan como sin subir, como antes.
     */
    suspend fun pending(c: Context, dao: AppDao = Db.open(c).dao()): Map<Long, Int> {
        val (filled, sent) = sentNow(c, dao)
        return ProjectStats.unsent(filled.map { it.id to it.groupId }, sent, dao.allGroups().map { it.id })
    }

    /**
     * «Por subir» o «Subido» de cada informe (0.21, pestaña Informes del proyecto): id del informe → si ya subió y no cambió después.
     * Solo los informes con algo adentro de proyectos vinculados a Dropbox (los demás no suben: no salen). Sin red ni PDF, como [pending].
     * [only]: solo los de ese proyecto (la pantalla del proyecto no calcula la huella de los informes de los demás).
     */
    suspend fun uploaded(c: Context, dao: AppDao = Db.open(c).dao(), only: Long? = null, report: Long? = null): Map<Long, Boolean> {
        val links = Projects.links(c)
        val (filled, sent) = sentNow(c, dao, only, report)
        return filled.filter { it.groupId in links }.associate { it.id to (it.id in sent) }
    }

    /** El porcentaje de cada video a medias (id → %): solo lee las claves «vs_<id>» de las preferencias, sin base de datos ni huellas. */
    fun videoPercents(c: Context): Map<Long, Int> = UploadQueue.videoPercents(p(c).all)

    /**
     * La cola de «Equipo Dropbox y subidas» (0.21): informes, revisiones emitidas de planos y videos de los proyectos vinculados,
     * por subir, a medias o subidos. Sin red ni PDF, como [pending]; lo de proyectos sin vincular no sale (no sube).
     */
    suspend fun queue(c: Context, dao: AppDao = Db.open(c).dao()): UploadQueue.Queue {
        val links = Projects.links(c)
        if (links.isEmpty()) return UploadQueue.order(emptyList())
        val prefs = p(c)
        val rows = ArrayList<QueueRow>()
        val (filled, sent) = sentNow(c, dao)
        val reports = dao.allReports().associateBy { it.id }
        for (x in filled) {
            val r = reports[x.id] ?: continue
            if (x.groupId !in links) continue
            rows += QueueRow(QueueRow.Kind.REPORT, "r${r.id}", r.title, if (x.id in sent) QueueRow.State.DONE else QueueRow.State.WAITING,
                date = r.createdAt, at = prefs.getLong("t_r${r.id}", 0L))
        }
        val groups = dao.allGroups()
        for (s in co.buildlog.app.sketch.SketchStore.list(c)) {
            val frozen = co.buildlog.app.sketch.SketchStore.frozen(c, s.id)
            if (frozen.isEmpty()) continue
            val gid = co.buildlog.app.sketch.SketchLinks.groupOf(s, groups) ?: continue
            if (gid !in links) continue
            for (n in frozen) {
                val k = planKey(s.id, n)
                val state = when {
                    prefs.contains(k) -> QueueRow.State.DONE
                    co.buildlog.app.sketch.PlanCloud.ALL.any { prefs.contains(k + "_" + it) } -> QueueRow.State.UPLOADING
                    else -> QueueRow.State.WAITING
                }
                val title = listOf(s.plan.number, s.title).filter { it.isNotBlank() }.joinToString(" ") + " · Rev $n"
                rows += QueueRow(QueueRow.Kind.PLAN, k, title, state, date = s.created, at = prefs.getLong("t_$k", 0L))
            }
        }
        for (v in dao.videos()) {
            val gid = v.groupId?.takeIf { id -> groups.any { it.id == id } } ?: co.buildlog.app.photos.DcimNames.groupFor(v.folder, groups)
            if (gid == null || gid !in links) continue
            val half = ChunkUpload.State.parse(prefs.getString("vs_${v.id}", null))
            val state = when {
                prefs.contains("v_${v.id}") -> QueueRow.State.DONE
                half != null -> QueueRow.State.UPLOADING
                else -> QueueRow.State.WAITING
            }
            val title = "Video " + v.station.ifBlank { Fmt.ago(v.takenAt) }
            rows += QueueRow(QueueRow.Kind.VIDEO, "v${v.id}", title, state, date = v.takenAt,
                percent = half?.let { UploadQueue.percent(it.offset, it.size) } ?: 0, size = half?.size ?: 0L, at = prefs.getLong("t_v${v.id}", 0L))
        }
        return UploadQueue.order(rows)
    }

    /** Los informes con algo adentro y, de ellos, los que ya subieron y siguen al día (la huella de [run]). */
    private suspend fun sentNow(c: Context, dao: AppDao, only: Long? = null, report: Long? = null): Pair<List<ReportGroup>, Set<Long>> {
        val links = Projects.links(c)
        val settings = SettingsStore.load(c)
        val groups = dao.allGroups().associateBy { it.id }
        val reports = dao.allReports().associateBy { it.id }
        // [report]: solo ese informe (la pantalla del informe, 0.23: antes calculaba la huella de todo el proyecto).
        val filled = dao.filledReports().filter { (only == null || it.groupId == only) && (report == null || it.id == report) }
        val prefs = p(c)
        val sent = HashSet<Long>()
        for ((gid, rs) in filled.groupBy { it.groupId }) {
            val project = links[gid] ?: continue
            val g = groups[gid]?.name ?: ""
            val lookup = dao.itemsOfGroup(gid).associateBy { it.id }
            for (x in rs) {
                val saved = prefs.getString("h_${x.id}", null) ?: continue
                val r = reports[x.id] ?: continue
                val its = dao.itemsOf(x.id)
                val fp = fingerprint(project + '\u0001' + g, r, its, settings, lookup)
                if (fp == saved || adoptedAny(saved, fp) { t -> fingerprint(project + '\u0001' + g, r, its, settings, lookup, tags = t, textBefore = false) }) sent += x.id
            }
        }
        return filled to sent
    }

    /**
     * «Subir a Dropbox» desde la hoja del PDF: sube [f] a la carpeta del proyecto vinculado a la carpeta del informe, en
     * Informes/<ingeniero> o en la carpeta con que ya se subió ese informe (como la sincronización: nunca reemplaza). [plain] = el
     * PDF es solo este informe y está al día: entonces la sincronización ya no lo vuelve a subir, y si ya estaba subido no se sube
     * dos veces. [fresh] confirma, después de leer el informe para la huella, que el PDF sigue al día (etapa 4: si llegaron fotos
     * después de armarlo, sube igual pero no queda como subido). Devuelve el mensaje para el usuario.
     */
    suspend fun uploadExport(c: Context, rid: Long, f: File, plain: Boolean, dao: AppDao = Db.open(c).dao(),
                             team: TeamConfig? = TeamStore.load(c), cloud: Cloud? = null,
                             fresh: suspend () -> Boolean = { true }): String = lock.withLock {
        val t = team ?: return "Este teléfono no está en un equipo de Dropbox. Únete en Configuración › Equipo Dropbox y subidas."
        if (t.member.isBlank()) return "Falta tu nombre en Equipo Dropbox (es la carpeta donde quedan tus informes)."
        val r = dao.report(rid) ?: return "El informe ya no existe"
        val group = dao.allGroups().firstOrNull { it.id == r.groupId }
        val g = group?.name ?: ""
        try {
            val cl = cloud ?: DropboxCloud(t)
            val projects = Access.projects(c, cl.folders())
            val project = TeamRules.target(r.groupId, Projects.links(c), projects)
                ?: return "El proyecto «$g» no está vinculado a una carpeta del Dropbox del equipo. Vincúlalo en Equipo Dropbox."
            // La huella primero y después [fresh]: lo que llegue entre las dos hace que [fresh] dé falso (nunca una huella más nueva
            // que el PDF).
            val co = company(c)
            val fp = if (plain) fingerprint(project + '\u0001' + g, r, dao.itemsOf(r.id), SettingsStore.load(c),
                dao.itemsOfGroup(r.groupId).associateBy { it.id }).takeIf { fresh() } else null
            val prefs = p(c)
            // La empresa, la firma y el logo no van en la huella (cambiarlos volvería a subir todo), pero este PDF sí los trae: si cambiaron, sube.
            val same = prefs.getString("c_$rid", null) ?: prefs.getString(COMPANY0, null)
            if (fp != null && prefs.getString("h_$rid", null) == fp && (same == null || same == co)) return "Este informe ya está en Dropbox, en $project"
            // Como la sincronización: a la carpeta con que se subió este informe, o a Informes/<ingeniero> si es nuevo.
            val folder = TeamRules.reportFolder(project, t.member, prefs.getString("d_$rid", null), prefs.contains("h_$rid"))
            val now = System.currentTimeMillis()
            val path = TeamRules.reportPath(folder, r.title, Fmt.stamp(now))
            // La ficha primero (0.20.0); con un PDF de otro momento o con más que este informe, la ficha lo dice (pdfAlDia falso).
            uploadJson(c, cl, path, r, dao, dao.itemsOf(r.id), group, project, t.member, now, pdfMatches = fp != null)
            ChunkUpload.file(cl, path, f)
            // El aviso de este PDF ya se vio en Exportar: el resumen de la sincronización deja de repetirlo.
            if (fp != null) prefs.edit().putString("h_$rid", fp).putString("d_$rid", folder).remove("w_$rid").remove("n_$rid").putString("c_$rid", co).putLong("t_r$rid", now).apply()
            "Subido a Dropbox: " + folder.removePrefix("/").replace("/", " / ")
        } catch (e: Dropbox.AuthError) { "${e.message}. Pide un código nuevo al administrador."
        } catch (e: Dropbox.Rejected) { "Dropbox no lo aceptó: ${e.message}"
        } catch (e: Dropbox.Conflict) { e.message ?: "Dropbox no aceptó el archivo"
        } catch (e: IOException) { "Sin conexión con Dropbox: ${e.message}" }
    }

    /** Los datos de la empresa con que salió un PDF, en corto. */
    private fun company(c: Context) = (CompanyStore.load(c).toString() + CompanyStore.images(c).map { it.lastModified() / 2000 }).hashCode().toString() // la copia (.zip) guarda la fecha de a 2 segundos
    /** Los de cuando se instaló la 0.33.1: con ellos se comparan los informes que subieron antes de anotarlo en cada uno («c_»). */
    private const val COMPANY0 = "c_base"
    fun rememberCompany(c: Context) { val s = p(c); if (!s.contains(COMPANY0)) s.edit().putString(COMPANY0, company(c)).apply() }

    /**
     * La clave del informe [rid] para la oficina: al azar, una por informe y para siempre (el número se repite entre teléfonos). Se crea
     * la primera vez y va con las demás de «sync», que viajan en la copia de seguridad: restaurarla en otro teléfono no lo duplica.
     */
    internal fun reportKey(prefs: android.content.SharedPreferences, rid: Long): String { reportKeys(prefs, listOf(rid)); return prefs.getString("k_$rid", null).orEmpty() }

    /** Crea las que falten de [ids]. La copia de seguridad la llama con todos: si no, un informe que subió después de la copia volvía con otra clave. */
    @Synchronized fun reportKeys(prefs: android.content.SharedPreferences, ids: List<Long>) {
        val new = ids.filter { !prefs.contains("k_$it") }
        if (new.isNotEmpty()) prefs.edit().apply { new.forEach { putString("k_$it", java.util.UUID.randomUUID().toString()) } }.commit()
    }

    /**
     * 0.20.0: la ficha `.json` del informe ([ReportJson], para la app de la oficina) sube ANTES que su PDF, a la misma ruta
     * ([pdfPath]) con `.json`, en modo «add» como todo. Si no sube, lanza lo mismo que una subida y el PDF tampoco sube (se
     * reintenta todo después); si sube y luego falla el PDF, queda una ficha sin PDF, que la oficina ignora. No cambia la huella ni
     * lo guardado («h_», «d_», «w_»).
     */
    private suspend fun uploadJson(c: Context, cloud: Cloud, pdfPath: String, r: ReportE, dao: AppDao, items: List<ItemE>, group: GroupE?,
                           project: String, member: String, now: Long, pdfMatches: Boolean = true) {
        val before = items.filter { it.status.isNotEmpty() && it.beforeId != 0L }.mapNotNull { dao.item(it.beforeId) }
            .associate { it.id to ReportJson.Before(reportKey(p(c), it.reportId), it.reportId) }
        val json = ReportJson.build(r, items, pdf = pdfPath.substringAfterLast('/'), project = group?.name ?: "", folder = project,
            info = group?.projectInfo() ?: ProjectInfo(), author = member, role = DirectoryStore.person(c)?.rol ?: "",
            appVersion = Updates.installedName(c), appCode = runCatching { Updates.installedCode(c) }.getOrDefault(0L), now = now,
            date = { ItemShare.date(c, it) }, pdfMatches = pdfMatches, key = reportKey(p(c), r.id), before = before::get,
            plan = { ref -> runCatching { co.buildlog.app.sketch.SketchStore.revision(c, ref.id, ref.rev)?.let { s ->
                ReportJson.Plan(s.plan.number, s.title, TeamRules.planName(s.plan.number, s.title, ref.rev) + ".pdf") } }.getOrNull() })
        val f = File(File(c.cacheDir, "sync").apply { mkdirs() }, "r${r.id}.json")
        try {
            f.writeText(json, Charsets.UTF_8)
            cloud.upload(TeamRules.jsonPath(pdfPath), f) // pequeña: de una vez, como lo pequeño de la app
        } finally { f.delete() }
    }
}
