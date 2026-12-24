package co.buildlog.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Copia de seguridad en un .zip: la base de datos, las fotos, el logo, las preferencias y los esquemas (files/esquemas).
 * El equipo de Dropbox solo va si se pide ([write] includeTeam), porque su código permite subir a la carpeta del equipo.
 * Restaurar reemplaza todo lo de este teléfono (salvo el equipo, si la copia no lo trae).
 */
object Backup {
    private const val FORMAT = 1
    const val DB_VERSION = 14
    /**
     * Preferencias que viajan en la copia («team» va aparte y cifrado no sirve en otro teléfono: se guarda en claro solo si se pide).
     * «directorio» (quién eres) y el archivo del directorio nunca viajan: en otro teléfono se vuelve a pedir la cédula.
     */
    /**
     * Las preferencias que viajan en la copia. «planos_numeros» (los números de plano ya usados) también: si no, al restaurar en otro
     * teléfono se repetía el número de un plano borrado (auditoría 2026-12-14, hallazgo 11). «esquema» no: guarda permisos de
     * carpetas que son de ese teléfono.
     */
    internal val PREFS = listOf("pdf", "empresa", "app", "proyectos", "sync", "recordatorio", "formatos", "plantillas", "planos_numeros")
    /** Datos de paso que no se copian. */
    private val SKIP = setOf("camPath", "camReport", "camBefore")
    private val NAME = Regex("^(manifest\\.json|prefs\\.json|informes\\.db|logo\\.png|logo-entidad\\.png|firma\\.png|membrete\\.png|photos/[A-Za-z0-9._-]+|formatos/[A-Za-z0-9._-]+|esquemas/[A-Za-z0-9._-]+)$")

    class Info(val createdAt: Long, val reports: Int, val photos: Int, val hasTeam: Boolean)

    /** [checkpoint] vuelca a [dbFile] lo pendiente del registro WAL, para copiar un solo archivo completo. */
    fun write(c: Context, out: OutputStream, dbFile: File, reports: Int, includeTeam: Boolean, checkpoint: () -> Unit) {
        checkpoint()
        val photos = Img.dir(c).listFiles()?.filter { it.isFile } ?: emptyList()
        val prefs = JSONObject()
        for (n in PREFS) prefs.put(n, prefsToJson(c.getSharedPreferences(n, Context.MODE_PRIVATE)))
        val team = if (includeTeam) TeamStore.load(c) else null
        if (team != null) prefs.put("team", JSONObject().put("appKey", team.appKey).put("refresh", team.refresh).put("team", team.team)
            .put("member", team.member).put("hours", team.hours).put("wifiOnly", team.wifiOnly).put("admin", team.admin).put("dir", team.dir))
        val manifest = JSONObject().put("app", "BuildLog").put("format", FORMAT).put("dbVersion", DB_VERSION)
            .put("createdAt", System.currentTimeMillis()).put("reports", reports).put("photos", photos.size).put("team", team != null)
        ZipOutputStream(out.buffered()).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            // La fecha del archivo viaja en el zip: las fotos anteriores a la base v2 toman de ahí su fecha.
            fun put(name: String, f: File) { z.putNextEntry(ZipEntry(name).apply { time = f.lastModified() }); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
            put("manifest.json", manifest.toString().toByteArray())
            put("prefs.json", prefs.toString().toByteArray())
            put("informes.db", dbFile)
            for (f in CompanyStore.images(c)) if (f.exists()) put(f.name, f)
            for (f in photos) put("photos/" + f.name, f)
            Formats.dir(c).listFiles()?.filter { it.isFile }?.forEach { put("formatos/" + it.name, it) }
            co.buildlog.app.sketch.SketchStore.dir(c).listFiles()?.filter { it.isFile }?.forEach { put("esquemas/" + it.name, it) }
        }
    }

    /** Extrae la copia en [tmp] y la revisa (que sea de BuildLog y que solo traiga lo esperado). No toca los datos actuales. */
    fun read(input: InputStream, tmp: File): Info {
        tmp.deleteRecursively(); tmp.mkdirs()
        ZipInputStream(input.buffered()).use { z ->
            while (true) {
                // Android 14+ ya rechaza rutas con «..» (ZipException); en versiones anteriores las rechaza NAME.
                val e = try { z.nextEntry } catch (x: java.util.zip.ZipException) {
                    throw IllegalArgumentException("La copia trae un archivo inesperado (${x.message})")
                } ?: break
                if (e.isDirectory) continue
                require(NAME.matches(e.name)) { "La copia trae un archivo inesperado (${e.name})" }
                val f = File(tmp, e.name).apply { parentFile?.mkdirs() }
                f.outputStream().use { z.copyTo(it) }
                if (e.time > 0) f.setLastModified(e.time)
            }
        }
        val m = File(tmp, "manifest.json").takeIf { it.exists() }?.let { JSONObject(it.readText()) }
        require(m != null && m.optString("app") == "BuildLog" && File(tmp, "informes.db").exists()) { "El archivo no es una copia de BuildLog" }
        require(m.optInt("format") <= FORMAT && m.optInt("dbVersion") <= DB_VERSION) { "La copia es de una versión más nueva de BuildLog: actualiza la app" }
        return Info(m.optLong("createdAt"), m.optInt("reports"), m.optInt("photos"), m.optBoolean("team"))
    }

    /**
     * Reemplaza los datos de este teléfono por los de la copia ya revisada en [tmp]. La base debe estar cerrada.
     * [tmp] debe estar en la misma memoria que los datos (filesDir): los archivos se mueven, no se copian, así no hace falta
     * el doble de espacio y conservan su fecha. Antes de borrar nada se comprueba que la copia sigue ahí.
     */
    fun apply(c: Context, tmp: File, dbFile: File) {
        val newDb = File(tmp, "informes.db")
        require(newDb.length() > 0) { "La copia ya no está completa; elígela otra vez" }
        for (s in listOf("", "-wal", "-shm", "-journal")) File(dbFile.path + s).delete()
        dbFile.parentFile?.mkdirs()
        move(newDb, dbFile)
        Img.dir(c).listFiles()?.forEach { it.delete() }
        File(tmp, "photos").listFiles()?.forEach { move(it, Img.file(c, it.name)) }
        for (f in CompanyStore.images(c)) File(tmp, f.name).let { if (it.exists()) move(it, f) else f.delete() }
        Formats.dir(c).listFiles()?.forEach { it.delete() }
        File(tmp, "formatos").listFiles()?.forEach { move(it, File(Formats.dir(c), it.name)) }
        val sketches = co.buildlog.app.sketch.SketchStore.dir(c)
        // Las vistas de las tarjetas de Planos (0.23) no van en la copia: las de antes mostrarían planos que no son.
        co.buildlog.app.sketch.PlanCards.clear(c)
        sketches.listFiles()?.forEach { it.delete() }
        File(tmp, "esquemas").listFiles()?.forEach { move(it, File(sketches, it.name)) }
        // Los PDF exportados se recuerdan por id de informe: con otra base apuntarían a informes que no son.
        c.getSharedPreferences("exportados", Context.MODE_PRIVATE).edit().clear().commit()
        Drafts.dir(c).deleteRecursively() // van por número: caerían en otro texto o en otra foto
        val prefs = File(tmp, "prefs.json").takeIf { it.exists() }?.let { JSONObject(it.readText()) } ?: JSONObject()
        for (n in PREFS) jsonToPrefs(prefs.optJSONObject(n) ?: JSONObject(), c.getSharedPreferences(n, Context.MODE_PRIVATE))
        prefs.optJSONObject("team")?.let { t ->
            TeamStore.save(c, TeamConfig(t.getString("appKey"), t.getString("refresh"), t.optString("team"), t.optString("member"),
                t.optInt("hours", 6), t.optBoolean("wifiOnly", true), t.optBoolean("admin", false), t.optString("dir")))
        }
        tmp.deleteRecursively()
    }

    /** Mueve el archivo (misma memoria: instantáneo y sin espacio extra); si no se puede, lo copia con su fecha. */
    private fun move(from: File, to: File) {
        to.delete()
        if (from.renameTo(to)) return
        from.copyTo(to, overwrite = true); to.setLastModified(from.lastModified())
    }

    internal fun prefsToJson(p: SharedPreferences) = JSONObject().apply {
        for ((k, v) in p.all) {
            if (k in SKIP || v == null) continue
            val t = when (v) { is String -> "s"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is Boolean -> "b"; is Set<*> -> "ss"; else -> continue }
            put(k, JSONObject().put("t", t).put("v", if (v is Set<*>) org.json.JSONArray(v) else v))
        }
    }

    internal fun jsonToPrefs(j: JSONObject, p: SharedPreferences) {
        val e = p.edit().clear()
        for (k in j.keys()) {
            val o = j.getJSONObject(k)
            when (o.getString("t")) {
                "s" -> e.putString(k, o.getString("v"))
                "i" -> e.putInt(k, o.getInt("v"))
                "l" -> e.putLong(k, o.getLong("v"))
                "f" -> e.putFloat(k, o.getDouble("v").toFloat())
                "b" -> e.putBoolean(k, o.getBoolean("v"))
                "ss" -> e.putStringSet(k, o.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
            }
        }
        e.commit()
    }
}
