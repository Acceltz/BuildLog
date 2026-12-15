package co.buildlog.app

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import co.buildlog.app.photos.DcimNames
import java.io.File

/**
 * Copia de los archivos que entrega la app (el PDF del informe; el PDF, el DXF y el LandXML del plano) en Documents/BuildLog/<proyecto>, donde los
 * encuentra el administrador de archivos y el computador por cable. Igual que las fotos ([co.buildlog.app.photos.DcimStore]): con
 * MediaStore, sin pedir permisos, desde Android 10; en Android 8 y 9 no se copia (siguen en la app: «Mis exportaciones» y Compartir).
 */
object DocsStore {
    val available get() = Build.VERSION.SDK_INT >= 29
    const val ROOT = "Documents/BuildLog/"

    /** Carpeta del proyecto [project] (mismo nombre que su carpeta en DCIM/BuildLog). */
    fun path(project: String) = ROOT + DcimNames.folder(project) + "/"

    private fun collection(): Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /**
     * Copia [f] a Documents/BuildLog/[project]/ con su mismo nombre; si la app ya había dejado ahí uno con ese nombre, lo reemplaza.
     * Devuelve su dirección; nulo si no se pudo o si el teléfono tiene Android 8 o 9. Nunca falla: el archivo de la app ya está.
     */
    fun keep(c: Context, f: File, project: String, mime: String): Uri? {
        if (!available || !f.isFile) return null
        val r = c.contentResolver
        val rel = path(project)
        return try {
            val old = r.query(collection(), arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(rel, f.name), null)
                ?.use { if (it.moveToFirst()) android.content.ContentUris.withAppendedId(collection(), it.getLong(0)) else null }
            if (old != null && runCatching { r.openOutputStream(old, "wt")!!.use { out -> f.inputStream().use { it.copyTo(out, 64 * 1024) } } }.isSuccess)
                return old
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, f.name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, rel); put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val u = r.insert(collection(), v) ?: return null
            try {
                r.openOutputStream(u)!!.use { out -> f.inputStream().use { it.copyTo(out, 64 * 1024) } }
                r.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                u
            } catch (e: Exception) { runCatching { r.delete(u, null, null) }; null }
        } catch (e: Exception) { null }
    }

    /** Borra una copia que dejó la app (la versión anterior del PDF de un informe). */
    fun delete(c: Context, uri: Uri) { runCatching { c.contentResolver.delete(uri, null, null) } }
}
