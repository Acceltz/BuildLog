package co.buildlog.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * Una fila de la cola de «Equipo Dropbox y subidas» (0.21). [key]: «r<id>» (informe), la clave del plano o «v<id>» (video);
 * [date]: la fecha del informe o del video (0 si no se sabe); [size]: bytes del video, si se saben; [at]: cuándo subió (0 si
 * subió antes de la 0.21 o no ha subido).
 */
data class QueueRow(val kind: Kind, val key: String, val title: String, val state: State, val date: Long = 0L,
                    val percent: Int = 0, val size: Long = 0L, val at: Long = 0L) {
    enum class Kind { REPORT, PLAN, VIDEO }
    enum class State { WAITING, UPLOADING, DONE }
}

/** Lo que muestra la cola de subida y el registro de subidas (0.21), sin Android: se prueba en el PC. */
object UploadQueue {
    /** Subidos que se muestran (los últimos); los demás solo se cuentan. */
    const val DONE_MAX = 15
    /** Entradas del registro de subidas que se guardan (las últimas). */
    const val LOG_MAX = 30

    /** [rows] en orden, [waiting] por subir o a medias y [done] subidos en total (aunque no salgan todos). */
    data class Queue(val rows: List<QueueRow>, val waiting: Int, val done: Int)

    /**
     * Primero lo que va a medias, luego lo que falta (en el orden en que sube: informes, planos y videos, lo más viejo primero)
     * y al final lo subido, lo último arriba, solo los [DONE_MAX] más recientes.
     */
    fun order(rows: List<QueueRow>): Queue {
        val half = rows.filter { it.state == QueueRow.State.UPLOADING }.sortedBy { it.date }
        val todo = rows.filter { it.state == QueueRow.State.WAITING }.sortedWith(compareBy({ it.kind.ordinal }, { it.date }))
        val done = rows.filter { it.state == QueueRow.State.DONE }.sortedWith(compareByDescending<QueueRow> { it.at }.thenByDescending { it.date })
        return Queue(half + todo + done.take(DONE_MAX), half.size + todo.size, done.size)
    }

    /** Porcentaje subido de un video a medias: nunca 100 mientras falte el último trozo. */
    fun percent(offset: Long, size: Long): Int = if (size <= 0L) 0 else (offset * 100 / size).toInt().coerceIn(0, 99)

    /** Los porcentajes de los videos a medias (id → %) a partir de las preferencias «sync»: solo se miran las claves «vs_<id>». */
    fun videoPercents(prefs: Map<String, *>): Map<Long, Int> = prefs.mapNotNull { (k, v) ->
        if (!k.startsWith("vs_")) return@mapNotNull null
        val id = k.removePrefix("vs_").toLongOrNull() ?: return@mapNotNull null
        val st = ChunkUpload.State.parse(v as? String) ?: return@mapNotNull null
        id to percent(st.offset, st.size)
    }.toMap()

    /** «48 MB», «850 KB». */
    fun size(bytes: Long): String = when {
        bytes >= 1_000_000L -> String.format(Fmt.ES, "%,.1f MB", bytes / 1_000_000.0).replace(",0 MB", " MB")
        else -> "${(bytes / 1000L).coerceAtLeast(1L)} KB"
    }

    /**
     * La segunda línea de una fila. [online]: hay internet ahora; [wifiWait]: los videos esperan Wi‑Fi (están con datos y «Solo
     * con Wi‑Fi»).
     */
    fun line(r: QueueRow, online: Boolean, wifiWait: Boolean, now: Long): String {
        val what = when (r.kind) {
            QueueRow.Kind.REPORT -> "PDF + ficha"
            QueueRow.Kind.PLAN -> "PDF + DXF"
            QueueRow.Kind.VIDEO -> if (r.size > 0L) size(r.size) else "Video"
        }
        val tail = when (r.state) {
            QueueRow.State.DONE -> if (r.at > 0L) Fmt.ago(r.at, now) else "subido"
            QueueRow.State.UPLOADING -> if (r.kind == QueueRow.Kind.VIDEO) "${r.percent} % · sigue donde iba" else "sigue donde iba"
            QueueRow.State.WAITING -> when {
                !online -> "espera señal"
                wifiWait && r.kind == QueueRow.Kind.VIDEO -> "espera Wi‑Fi"
                else -> "sube en la próxima"
            }
        }
        return "$what · $tail"
    }

    // ---------- registro de subidas ----------

    data class LogEntry(val at: Long, val msg: String, val ok: Boolean)

    /** El registro guardado [old] con [e] al principio, hasta [LOG_MAX]. Si [old] está dañado, empieza de nuevo. */
    fun pushLog(old: String?, e: LogEntry): String {
        val list = listOf(e) + readLog(old)
        return JSONArray().apply {
            list.take(LOG_MAX).forEach { put(JSONObject().put("t", it.at).put("m", it.msg).put("ok", it.ok)) }
        }.toString()
    }

    fun readLog(s: String?): List<LogEntry> = runCatching {
        val a = JSONArray(s ?: return emptyList())
        (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { LogEntry(it.optLong("t"), it.optString("m"), it.optBoolean("ok", true)) }
        }
    }.getOrDefault(emptyList())
}
