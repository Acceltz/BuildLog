package co.buildlog.app.photos

import co.buildlog.app.camera.CamShot
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lo que falta por guardar de cada foto de la cámara de BuildLog, en un archivo al lado de ella (cap_….jpg.json). Si Android
 * cierra la app con fotos esperando en [ShotQueue], al abrirla otra vez se guardan ([left]). Se borra al quedar guardada.
 */
object PendingShots {
    /**
     * [mark]: líneas de la copia con marca (nulo = sin copia). [itemId]: ya entró al informe (no se vuelve a agregar). [crop]:
     * recortarla al centro con esa forma (lado largo / corto; 0 = no). [map]: su minimapa (PNG al lado, en cache).
     */
    data class P(val rid: Long, val takenAt: Long, val before: Long, val parent: Long, val folder: String?, val mark: List<String>?,
                 val shot: CamShot, val itemId: Long = 0, val crop: Float = 0f, val map: String? = null)

    fun file(photo: File) = File(photo.path + ".json")
    fun write(photo: File, p: P) { runCatching { file(photo).writeText(toJson(p)) } }
    fun done(photo: File) { file(photo).delete() }

    private val checked = AtomicBoolean()
    /** Solo la primera vez en este proceso: después, lo que hay en la carpeta ya está en la cola. */
    fun firstTime() = checked.compareAndSet(false, true)

    /** Las fotos de [dir] con sus datos, tomadas antes de [before], en el orden en que se tomaron. */
    fun left(dir: File, before: Long): List<Pair<File, P>> =
        dir.listFiles { f -> f.name.endsWith(".jpg") }.orEmpty().sortedBy { it.name }.mapNotNull { f ->
            if (f.length() == 0L) null
            else runCatching { fromJson(file(f).readText()) }.getOrNull()?.takeIf { it.takenAt < before }?.let { f to it }
        }

    fun toJson(p: P): String = JSONObject().apply {
        put("rid", p.rid); put("takenAt", p.takenAt); put("before", p.before); put("parent", p.parent); put("itemId", p.itemId)
        p.folder?.let { put("folder", it) }
        p.mark?.let { put("mark", JSONArray(it)) }
        if (p.crop > 0f) put("crop", p.crop.toDouble()); p.map?.let { put("map", it) }
        val s = p.shot
        put("title", s.title); put("station", s.station); put("note", s.note); put("address", s.address)
        s.lat?.let { put("lat", it) }; s.lon?.let { put("lon", it) }; s.alt?.let { put("alt", it) }; s.heading?.let { put("heading", it) }
        if (s.seq != 0) put("seq", s.seq); s.acc?.let { put("acc", it) }
    }.toString()

    fun fromJson(t: String): P {
        val o = JSONObject(t)
        fun d(k: String) = if (o.has(k)) o.getDouble(k) else null
        return P(o.getLong("rid"), o.getLong("takenAt"), o.optLong("before"), o.optLong("parent"), if (o.has("folder")) o.getString("folder") else null,
            o.optJSONArray("mark")?.let { a -> List(a.length()) { a.getString(it) } },
            CamShot(o.optString("title"), o.optString("station"), o.optString("note"), d("lat"), d("lon"), d("alt"), d("heading"), o.optString("address"),
                o.optInt("seq"), d("acc")),
            o.optLong("itemId"), o.optDouble("crop", 0.0).toFloat(), if (o.has("map")) o.getString("map") else null)
    }
}
