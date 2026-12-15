package co.buildlog.app.photos

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore.Images.Media
import android.provider.MediaStore
import java.io.File

/** Archivos de DCIM/BuildLog con MediaStore (Android 10 o más): las fotos que guarda la app no piden permisos. */
object DcimStore {
    val available get() = Build.VERSION.SDK_INT >= 29
    /** Con menos espacio libre que esto la cámara avisa. */
    const val LOW_SPACE = 200L * 1024 * 1024

    private fun collection(): Uri = Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    /** Los videos de la cámara (desde la 2.10) van a la colección de videos de Android, en las mismas carpetas. */
    private fun videos(): Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** Espacio libre del teléfono, en bytes. */
    fun freeBytes(): Long = try { StatFs(Environment.getExternalStorageDirectory().path).availableBytes } catch (e: Exception) { Long.MAX_VALUE }

    /**
     * Copia [f] tal cual (sin volver a comprimirla) a DCIM/BuildLog/[folder]/[name]. Mientras se copia queda oculta (pendiente):
     * las galerías no ven una foto a medias. Devuelve su dirección y el nombre con que quedó; nulo si falló.
     */
    fun copyIn(c: Context, f: File, folder: String, name: String, takenAt: Long, video: Boolean = false): Pair<Uri, String>? {
        val r = c.contentResolver
        val v = ContentValues().apply {
            put(Media.DISPLAY_NAME, name); put(Media.MIME_TYPE, if (video) "video/mp4" else "image/jpeg"); put(Media.RELATIVE_PATH, DcimNames.path(folder))
            put(Media.DATE_TAKEN, takenAt); put(Media.IS_PENDING, 1)
        }
        val u = try { r.insert(if (video) videos() else collection(), v) } catch (e: Exception) { null } ?: return null
        return try {
            r.openOutputStream(u)!!.use { out -> f.inputStream().use { it.copyTo(out, 64 * 1024) } }
            r.update(u, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null)
            u to (nameOf(c, u) ?: name)
        } catch (e: Exception) { runCatching { r.delete(u, null, null) }; null }
    }

    /** Reemplaza el contenido de [uri] por el de [f] (la copia con marca, al cambiar los datos). */
    fun replace(c: Context, uri: Uri, f: File): Boolean = try {
        c.contentResolver.openOutputStream(uri, "wt")!!.use { out -> f.inputStream().use { it.copyTo(out, 64 * 1024) } }; true
    } catch (e: Exception) { false }

    private fun nameOf(c: Context, u: Uri): String? = try {
        c.contentResolver.query(u, arrayOf(Media.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) { null }

    /**
     * Todo lo de DCIM/BuildLog que la app puede ver: lo que guardó ella y, con el permiso de fotos, también lo demás.
     * Nulo si MediaStore no respondió (entonces no se borra ninguna fila).
     */
    fun scan(c: Context): List<DcimNames.Entry>? {
        if (!available) return emptyList()
        val cols = arrayOf(Media._ID, Media.DISPLAY_NAME, Media.RELATIVE_PATH, Media.DATE_TAKEN, Media.DATE_ADDED, Media.OWNER_PACKAGE_NAME)
        // Fotos y videos. Si las fotos fallan, nulo (así no se borra ninguna fila); si fallan los videos, solo las fotos (y las filas
        // de los videos no se borran: ver PhotoLibrary.load).
        fun query(coll: Uri): List<DcimNames.Entry>? = try {
            c.contentResolver.query(coll, cols, "${Media.RELATIVE_PATH} LIKE ?", arrayOf(DcimNames.ROOT + "%"), "${Media.DATE_TAKEN} DESC")?.use { cur ->
                val out = ArrayList<DcimNames.Entry>(cur.count)
                while (cur.moveToNext()) {
                    val folder = DcimNames.folderOf(cur.getString(2) ?: "") ?: continue
                    val name = cur.getString(1) ?: continue
                    val t = cur.getLong(3).takeIf { it > 0 } ?: (cur.getLong(4) * 1000)
                    out += DcimNames.Entry(ContentUris.withAppendedId(coll, cur.getLong(0)).toString(), name, folder, t, cur.getString(5) == c.packageName)
                }
                out
            }
        } catch (e: Exception) { null }
        val photos = query(collection()) ?: return null
        val vids = query(videos()) ?: emptyList()
        return (photos + vids).sortedByDescending { it.takenAt }
    }

    /** Pasa la foto a DCIM/BuildLog/[folder]/ (mismo archivo, otra carpeta). Falla con SecurityException si no es de la app. */
    fun move(c: Context, uri: Uri, folder: String): Boolean =
        c.contentResolver.update(uri, ContentValues().apply { put(Media.RELATIVE_PATH, DcimNames.path(folder)) }, null, null) > 0

    /** Borra una foto de la app (Android 10; desde el 11 se manda a la papelera del teléfono con su permiso). */
    fun delete(c: Context, uri: Uri): Boolean = try { c.contentResolver.delete(uri, null, null) > 0 } catch (e: Exception) { false }
}
