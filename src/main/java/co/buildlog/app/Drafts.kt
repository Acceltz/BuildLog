package co.buildlog.app

import org.json.JSONObject
import java.io.File

/**
 * Borradores: lo escrito (editor de un elemento) o dibujado (anotador) que aún no se guarda, en `files/borradores/<tipo>-<id>.json`.
 * Se escribe mientras se edita y se borra al salir guardando o descartando. Si la app se cierra antes (un error, o Android la
 * cierra y no vuelve a la pantalla), al abrir otra vez ese elemento vuelve lo que había, con aviso, y se puede guardar o descartar.
 */
object Drafts {
    fun dir(c: android.content.Context) = File(c.filesDir, "borradores")
    private fun file(dir: File, kind: String, id: Long) = File(dir, "$kind-$id.json")

    /**
     * Escribe todo de una vez (archivo temporal y luego renombrar): si la app se cierra a mitad, queda el borrador anterior.
     * Nunca falla: si no se puede (teléfono sin espacio), da falso y queda el anterior (antes la app se cerraba mientras se escribía).
     */
    fun write(dir: File, kind: String, id: Long, fields: Map<String, String>): Boolean {
        val tmp = File(dir, "$kind-$id.tmp")
        return try {
            dir.mkdirs()
            tmp.writeText(JSONObject(fields).toString())
            if (!tmp.renameTo(file(dir, kind, id))) { file(dir, kind, id).delete(); tmp.renameTo(file(dir, kind, id)) } else true
        } catch (e: Exception) {
            if (tmp.isFile) tmp.delete()
            false
        }
    }

    /** El borrador de ese elemento; null si no hay o no se puede leer. */
    fun read(dir: File, kind: String, id: Long): Map<String, String>? = try {
        val f = file(dir, kind, id)
        if (!f.isFile) null else JSONObject(f.readText()).let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
    } catch (e: Exception) { null }

    fun clear(dir: File, kind: String, id: Long) { file(dir, kind, id).delete() }
}
