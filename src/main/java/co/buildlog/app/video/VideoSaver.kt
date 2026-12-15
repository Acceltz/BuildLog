package co.buildlog.app.video

import co.buildlog.app.*
import co.buildlog.app.camera.CamPrefs
import co.buildlog.app.camera.MarkLines
import co.buildlog.app.camera.MarkProfiles
import co.buildlog.app.photos.*
import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Datos de un video al empezar a grabarlo: a qué proyecto va, los datos de la foto escritos en la cámara, el consecutivo y dónde
 * empezó. Van al lado del archivo («rec_<ms>.mp4.json») por si la app se cierra antes de guardarlo.
 */
data class RecInfo(val start: Long, val folder: String, val title: String = "", val station: String = "", val note: String = "", val seq: Int = 0,
                   val lat: Double? = null, val lon: Double? = null, val alt: Double? = null, val heading: Double? = null, val address: String = "",
                   val acc: Double? = null)

/** Una muestra por segundo mientras se graba: dónde, hacia dónde y la dirección (la marca del video avanza con ellas). */
data class RecSample(val t: Long, val lat: Double? = null, val lon: Double? = null, val alt: Double? = null, val heading: Double? = null,
                     val address: String = "", val acc: Double? = null)

/**
 * Videos de la cámara (de SelloCam): al terminar de grabar se les pega la marca (uno a la vez: los teléfonos tienen pocos
 * codificadores) y se guardan en DCIM/BuildLog/<proyecto>, con su fila en «Fotos», como las fotos. No van a los informes.
 * Si la marca falla se guarda sin ella, y lo que quedó a medias al cerrarse la app se guarda sin marca al abrirla: nunca se
 * pierde lo grabado (el que no se puede reproducir se aparta, ver [recover]).
 */
object VideoSaver {
    /** «Procesando video… 40 %» mientras se pega la marca; nulo si no hay nada. */
    val busy = MutableStateFlow<String?>(null)
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val REC = Regex("rec_(\\d+)\\.mp4")

    fun file(dir: File, start: Long) = File(dir, "rec_$start.mp4")
    private fun side(f: File) = File(f.path + ".json")

    fun toJson(i: RecInfo): String = JSONObject().apply {
        put("start", i.start); put("folder", i.folder); put("title", i.title); put("station", i.station); put("note", i.note); put("seq", i.seq)
        i.lat?.let { put("lat", it) }; i.lon?.let { put("lon", it) }; i.alt?.let { put("alt", it) }; i.heading?.let { put("heading", it) }
        put("address", i.address); i.acc?.let { put("acc", it) }
    }.toString()

    fun fromJson(s: String): RecInfo? = try {
        val o = JSONObject(s)
        fun d(k: String) = if (o.has(k) && !o.isNull(k)) o.getDouble(k) else null
        RecInfo(o.getLong("start"), o.optString("folder", DcimNames.NO_PROJECT).ifBlank { DcimNames.NO_PROJECT }, o.optString("title"),
            o.optString("station"), o.optString("note"), o.optInt("seq"), d("lat"), d("lon"), d("alt"), d("heading"), o.optString("address"), d("acc"))
    } catch (e: Exception) { null }

    fun writeInfo(f: File, i: RecInfo) = runCatching { side(f).writeText(toJson(i)) }.isSuccess

    /** La muestra del momento [t] (la última de antes; al comienzo, la primera). */
    fun at(samples: List<RecSample>, t: Long): RecSample? = samples.lastOrNull { it.t <= t } ?: samples.firstOrNull()

    /** El elemento con que se arma la marca del video en el momento de [s] (sin número de foto: los videos no van al informe). */
    fun item(i: RecInfo, s: RecSample?) = ItemE(reportId = 0, position = 0, type = "photo", title = i.title, note = i.note, station = i.station,
        lat = s?.lat ?: i.lat, lon = s?.lon ?: i.lon, alt = s?.alt ?: i.alt, heading = s?.heading ?: i.heading,
        address = s?.address?.ifEmpty { null } ?: i.address, seq = i.seq, acc = s?.acc ?: i.acc)

    /** Las líneas de la marca en cada momento del video ([map]: el minimapa del comienzo). */
    fun linesAt(i: RecInfo, samples: List<RecSample>, group: String, s: PdfSettings, about: Stamp.About, map: Bitmap?): (Long) -> List<String> = { ms ->
        val t = i.start + ms
        Stamp.lines(t, item(i, at(samples, t)), group, s, about, 0).also { (it as? MarkLines)?.map = map }
    }

    /**
     * Al terminar de grabar [f]: le pega la marca ([linesAt] nulo = sin marca) y lo guarda. [say]: el aviso para el usuario. Sigue
     * aunque se cierre la cámara.
     */
    fun finish(c: Context, f: File, info: RecInfo, samples: List<RecSample>, linesAt: ((Long) -> List<String>)?, style: Stamp.Style?, say: (String) -> Unit) {
        // Sin ubicación al empezar: la primera que llegó mientras se grababa.
        val first = samples.firstOrNull { it.lat != null }
        val i = if (info.lat == null && first != null) info.copy(lat = first.lat, lon = first.lon, alt = first.alt, acc = first.acc) else info
        scope.launch {
            val out = File(f.parentFile, "stamped_${System.currentTimeMillis()}.mp4")
            var saved = false
            try {
                lock.withLock {
                    busy.value = "Procesando video…"
                    val stamped = linesAt != null && style != null && try {
                        VideoStamper.stamp(c, f, out, style, linesAt) { p -> busy.value = "Procesando video… $p %" }; true
                    } catch (e: CancellationException) { throw e } catch (e: Throwable) { false }
                    saved = withContext(Dispatchers.IO) { save(c, if (stamped) out else f, i) }
                    say(when {
                        !saved -> "No se pudo guardar el video en DCIM/BuildLog (¿falta espacio?). Se vuelve a intentar al abrir la app."
                        stamped || linesAt == null -> "Video guardado en DCIM/BuildLog/${i.folder}"
                        else -> "No se pudo pegar la marca al video: se guardó sin marca en DCIM/BuildLog/${i.folder}"
                    })
                }
            } finally {
                busy.value = null
                out.delete()
                if (saved) { f.delete(); side(f).delete() }
            }
        }
    }

    /** Copia [src] a DCIM/BuildLog/<proyecto> con el nombre elegido y le crea su fila. Falso si no se pudo. No en el hilo de la pantalla. */
    private suspend fun save(c: Context, src: File, i: RecInfo): Boolean {
        val name = DcimNames.fileName(i.start, CamPrefs.names(c), i.folder, MarkProfiles.active(c), i.seq, ext = "mp4")
        val (uri, saved) = DcimStore.copyIn(c, src, i.folder, name, i.start, video = true) ?: return false
        val s = ShotE(uri = uri.toString(), folder = i.folder, name = saved, takenAt = i.start, lat = i.lat, lon = i.lon, alt = i.alt,
            heading = i.heading, address = Limits.cut(i.address.trim(), Limits.ADDRESS), title = i.title.trim(), station = i.station.trim(),
            note = i.note.trim(), seq = i.seq, acc = i.acc, groupId = runCatching { ShotLinks.groupFor(c, i.folder) }.getOrNull())
        runCatching { Db.open(c).shots().insert(s) }
        PhotoLibrary.markSeen(c, listOf(i.folder))
        Img.thumb(c, uri.toString())?.let { ShotQueue.thumb.value = it }
        return true
    }

    /** Lo que hizo [recover]: videos guardados sin marca y videos a medias que no se pueden reproducir (se apartaron). */
    data class Recovered(val saved: Int, val broken: Int)

    /** Donde se apartan los videos a medias: se ve desde el PC por USB (Android/data/…/files/videos-a-medias). */
    fun brokenDir(c: Context): File = c.getExternalFilesDir("videos-a-medias") ?: File(c.cacheDir, "videos-a-medias")
    private const val KEEP_BROKEN = 3

    /**
     * Al abrir la app: los videos que quedaron sin guardar (la app se cerró mientras se grababan o se les pegaba la marca) se
     * guardan sin marca con los datos de su comienzo; lo vacío y lo que sobró se borra.
     * Si la app se cerró grabando, el teléfono no alcanzó a escribir el índice del MP4 y no se puede reproducir: ese no va a DCIM
     * ni a «Fotos», se aparta en [brokenDir] (los [KEEP_BROKEN] más nuevos) por si se puede reparar en el PC.
     */
    suspend fun recover(c: Context): Recovered = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        var n = 0
        var broken = 0
        co.buildlog.app.Img.cameraDirs(c).flatMap { it.listFiles()?.toList().orEmpty() }.forEach { f ->
            val ms = REC.matchEntire(f.name)?.groupValues?.get(1)?.toLongOrNull()
            when {
                ms != null && ms < now && f.length() > 0L && !Mp4Check.playable(f) -> {
                    val dir = brokenDir(c).apply { mkdirs() }
                    val to = File(dir, f.name)
                    if (f.renameTo(to) || runCatching { f.copyTo(to, overwrite = true); f.delete() }.isSuccess) broken++
                    side(f).delete()
                    dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP_BROKEN)?.forEach { it.delete() }
                }
                ms != null && ms < now && f.length() > 0L -> {
                    val info = side(f).takeIf { it.exists() }?.let { fromJson(it.readText()) } ?: RecInfo(ms, DcimNames.NO_PROJECT)
                    if (save(c, f, info)) { f.delete(); side(f).delete(); n++ }
                }
                ms != null -> { f.delete(); side(f).delete() }
                f.name.startsWith("stamped_") && f.name.endsWith(".mp4") -> f.delete()
            }
        }
        Recovered(n, broken)
    }
}
