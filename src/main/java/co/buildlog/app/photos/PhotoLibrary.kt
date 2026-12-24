package co.buildlog.app.photos

import co.buildlog.app.*
import co.buildlog.app.camera.CamShot
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Las fotos de DCIM/BuildLog con sus datos, y lo que se hace con ellas en «Fotos» (mover, agregar a un informe, editar, borrar). */
object PhotoLibrary {
    private fun granted(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    /** Permiso para ver también las fotos que no guardó la app (copiadas con un administrador de archivos, o de antes de reinstalar). */
    val readPermission get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    fun canReadAll(c: Context) = granted(c, readPermission)
    /** Permiso para leer el GPS de esas fotos (sin él, Android lo borra al leerlas). */
    fun canReadGps(c: Context) = Build.VERSION.SDK_INT >= 29 && granted(c, Manifest.permission.ACCESS_MEDIA_LOCATION)

    private fun shots(c: Context) = Db.open(c).shots()

    /**
     * Las fotos de DCIM/BuildLog con sus datos, lo más nuevo primero; borra las filas de las fotos que ya no están (solo con el
     * permiso de fotos: sin él no se ven las ajenas, p. ej. las de antes de restaurar una copia, y sus datos se perderían).
     * Nulo si MediaStore no respondió.
     */
    suspend fun load(c: Context): List<DcimNames.Photo>? = withContext(Dispatchers.IO) {
        val dao = shots(c)
        // Primero las filas: una foto que se está guardando ya tiene su archivo cuando se escribe su fila.
        val rows = dao.list()
        val entries = DcimStore.scan(c) ?: return@withContext null
        val j = DcimNames.join(entries, rows)
        // Los videos ajenos solo se ven con el permiso de videos, que la app no pide desde Android 13: sus filas no se borran ahí,
        // ni si no se vio ningún video (la consulta de videos pudo fallar).
        val keepVideos = Build.VERSION.SDK_INT >= 33 || entries.none { DcimNames.isVideo(it.name) }
        val keep = if (keepVideos) rows.filter { DcimNames.isVideo(it.name) }.map { it.id }.toSet() else emptySet()
        if (j.stale.isNotEmpty() && canReadAll(c)) j.stale.filter { it !in keep }.takeIf { it.isNotEmpty() }?.chunked(500)?.forEach { dao.delete(it) } // Android 10 y 11 aceptan máximo 999 por orden
        j.photos
    }

    private val detectLock = Mutex()

    /** Crea un proyecto por cada subcarpeta nueva de DCIM/BuildLog (y le liga sus fotos); devuelve sus nombres. */
    suspend fun detect(c: Context, photos: List<DcimNames.Photo>): List<String> = detectLock.withLock {
        withContext(Dispatchers.IO) {
            val dao = Db.open(c).dao()
            val folders = photos.map { it.folder }.distinct()
            val new = DcimNames.detected(dao.allGroups().map { it.name }, dao.trashedGroups().map { it.name }, folders, seen(c))
            val now = System.currentTimeMillis()
            new.forEach { dao.insertGroup(GroupE(name = Limits.cut(it, Limits.FOLDER), createdAt = now)) }
            if (new.isNotEmpty()) runCatching { ShotLinks.relink(c) }
            markSeen(c, folders)
            new
        }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("app", 0)
    /** Subcarpetas de DCIM/BuildLog que la app ya vio (por su clave, [DcimNames.key]). */
    private fun seen(c: Context): Set<String> = prefs(c).getStringSet("dcimSeen", null)?.toSet() ?: emptySet()
    /** Anota [folders] como vistas: al guardar una foto en ellas y al revisar DCIM/BuildLog. */
    @Synchronized fun markSeen(c: Context, folders: Collection<String>) {
        val now = seen(c)
        val add = folders.map { DcimNames.key(it) }.toSet() - now
        if (add.isNotEmpty()) prefs(c).edit().putStringSet("dcimSeen", now + add).apply()
    }

    /** Los datos de [p]: los guardados o, si la app no los tiene (foto ajena), los de su EXIF (sin guardarlos). */
    suspend fun peek(c: Context, p: DcimNames.Photo): ShotE = p.shot ?: withContext(Dispatchers.IO) {
        val x = if (DcimNames.isVideo(p.name)) null else ExifData.read(c, Uri.parse(p.uri), canReadGps(c))
        ShotE(uri = p.uri, folder = p.folder, name = p.name, takenAt = x?.takenAt ?: p.takenAt, lat = x?.lat, lon = x?.lon,
            alt = x?.alt, heading = x?.heading, title = Limits.cut(x?.title ?: "", Limits.ITEM_TITLE), marked = p.twin != null)
    }

    private val rowLock = Mutex()

    /**
     * La fila de [p]; si la app no la tenía (foto ajena), se crea con lo que diga su EXIF y el proyecto de su carpeta. Si ya se creó
     * después de leer la lista (dos toques seguidos en «Fotos» con un informe elegido), se usa esa: una foto, una fila.
     */
    suspend fun row(c: Context, p: DcimNames.Photo): ShotE = p.shot ?: rowLock.withLock {
        withContext(Dispatchers.IO) { shots(c).byUri(p.uri) } ?: peek(c, p).let { s -> withContext(Dispatchers.IO) {
            val l = s.copy(groupId = ShotLinks.groupFor(c, s.folder))
            l.copy(id = shots(c).insert(l))
        } }
    }

    /**
     * Para el mapa: los datos de las fotos que siguen en DCIM/BuildLog. Las ajenas sin datos se leen de su EXIF (y se guardan, para
     * no leerlas otra vez) si hay permiso de ubicación de las fotos; las de la app que aún no tienen fila se están guardando.
     */
    suspend fun forMap(c: Context): List<ShotE> {
        // Los videos no van al mapa.
        val ps = load(c)?.filter { !DcimNames.isVideo(it.name) } ?: return emptyList()
        val gps = canReadGps(c)
        return ps.mapNotNull { p -> p.shot ?: if (gps && !p.own) row(c, p) else null }
    }

    /** Archivos de [ps] (con sus copias con marca) que no son de la app: para cambiarlos hay que pedir permiso. */
    fun foreign(ps: List<DcimNames.Photo>): List<Uri> =
        ps.flatMap { p -> listOfNotNull(p.uri.takeIf { !p.own }, p.twin?.takeIf { !it.own }?.uri) }.map(Uri::parse)

    /** Todos los archivos de [ps], con sus copias con marca. */
    fun files(ps: List<DcimNames.Photo>): List<Uri> = ps.flatMap { listOfNotNull(it.uri, it.twin?.uri) }.map(Uri::parse)

    /** Pasa [ps] (y sus copias con marca) a DCIM/BuildLog/[folder], y al proyecto de esa carpeta; devuelve cuántas se movieron. */
    suspend fun move(c: Context, ps: List<DcimNames.Photo>, folder: String): Int = withContext(Dispatchers.IO) {
        val gid = ShotLinks.groupFor(c, folder)
        var n = 0
        for (p in ps) {
            val ok = runCatching { DcimStore.move(c, Uri.parse(p.uri), folder) }.getOrDefault(false)
            if (!ok) continue
            p.twin?.let { t -> runCatching { DcimStore.move(c, Uri.parse(t.uri), folder) } }
            p.shot?.let { shots(c).update(it.copy(folder = folder, groupId = gid)) }
            n++
        }
        n
    }

    /** Agregar y quitar de un informe, de a uno: dos toques seguidos en la misma foto no la agregan dos veces. */
    private val reportLock = Mutex()

    /**
     * Agrega [ps] al informe [rid] con sus datos ([import]: MainVm.importShot, da el id del elemento nuevo); las que ya estaban no se
     * agregan otra vez ([ReportShots.add]). Devuelve cuántas quedaron en el informe (las agregadas y las que ya estaban).
     */
    suspend fun attach(c: Context, rid: Long, ps: List<DcimNames.Photo>, import: suspend (Long, Uri, CamShot, Long) -> Long?): Int {
        var n = 0
        for (p in ps) {
            if (DcimNames.isVideo(p.name)) continue // los videos no van a los informes
            val s = row(c, p)
            if (reportLock.withLock { ReportShots.add(ShotStore(c, import), rid, s) } != null) n++
        }
        return n
    }

    /** Quita la foto [s] del informe [rid] (solo su elemento: el archivo sigue en DCIM/BuildLog); nulo si no estaba. */
    suspend fun unattach(c: Context, rid: Long, s: ShotE): ReportShots.Undo? = reportLock.withLock { ReportShots.remove(ShotStore(c), rid, s) }

    /** «Deshacer» de [unattach]: el elemento vuelve igual. Falso si la foto ya estaba otra vez en el informe. */
    suspend fun undo(c: Context, u: ReportShots.Undo): Boolean = reportLock.withLock { ReportShots.undo(ShotStore(c), u) }

    /** Ya no se puede deshacer [u]: se borra la copia de la foto que guardaba el informe, si el elemento no volvió. */
    suspend fun forget(c: Context, u: ReportShots.Undo) = reportLock.withLock { ReportShots.forget(ShotStore(c), u) }

    /**
     * [ReportShots.Store] sobre la base de la app ([db]; otra solo en las pruebas del teléfono); [adder]: el camino de siempre para
     * agregar (MainVm.importShot).
     */
    internal class ShotStore(private val c: Context, private val adder: (suspend (Long, Uri, CamShot, Long) -> Long?)? = null,
                             private val db: Db = Db.open(c)) : ReportShots.Store {
        private val dao = db.dao()
        override suspend fun items(rid: Long) = dao.itemsOf(rid)
        override suspend fun item(id: Long) = dao.item(id)
        override suspend fun shot(id: Long) = db.shots().get(id)
        override suspend fun import(rid: Long, s: ShotE): Long? =
            adder?.invoke(rid, Uri.parse(s.uri), CamShot(s.title, s.station, s.note, s.lat, s.lon, s.alt, s.heading, s.address, s.seq, s.acc), s.id)
        override suspend fun update(i: ItemE) = dao.updateItem(i)
        override suspend fun link(shotId: Long, itemId: Long) { db.shots().get(shotId)?.let { db.shots().update(it.copy(itemId = itemId)) } }
        override suspend fun delete(id: Long) = dao.deleteItem(id)
        override suspend fun insert(i: ItemE) { dao.insertItem(i) }
        override suspend fun shiftFrom(rid: Long, from: Int) = dao.shiftFrom(rid, from)
        override suspend fun deleteCopy(photo: String) { withContext(Dispatchers.IO) { Img.file(c, photo).delete() } }
    }

    /**
     * Cambia los datos de [p] (los nulos no cambian): su fila, la descripción en el EXIF y, si tiene copia con marca, la vuelve a
     * dibujar desde la foto limpia ([marks]: líneas y estilo de la marca con los datos nuevos). Falso si algo no se pudo.
     */
    suspend fun edit(c: Context, p: DcimNames.Photo, title: String?, station: String?, note: String?, address: String?,
                     marks: (ShotE) -> Pair<List<String>, Stamp.Style>): Boolean = withContext(Dispatchers.IO) {
        val old = row(c, p)
        val s = old.copy(title = title ?: old.title, station = station ?: old.station, note = note ?: old.note, address = address ?: old.address)
        shots(c).update(s)
        var ok = true
        if (s.title != old.title && !DcimNames.isVideo(p.name)) ok = runCatching { ExifData.write(c, Uri.parse(p.uri), mapOf(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_DESCRIPTION to ExifData.ascii(s.title))) }.isSuccess
        p.twin?.let { t -> val (l, st) = marks(s); if (!MarkedCopy.redo(c, s, Uri.parse(t.uri), l, st)) ok = false }
        ok
    }

    /** Después de borrarlas: olvida sus filas. */
    suspend fun forget(c: Context, ps: List<DcimNames.Photo>) = withContext(Dispatchers.IO) { ps.mapNotNull { it.shot?.id }.chunked(500).forEach { shots(c).delete(it) } }
}
