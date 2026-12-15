package co.buildlog.app.camera

import co.buildlog.app.PdfSettings
import co.buildlog.app.photos.DcimNames
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Perfiles de la marca (de SelloCam): un nombre con todo lo de la marca (qué líneas, orden, diseño y lo nuevo) para pasar de
 * uno a otro, p. ej. «Interventoría IDU» y «Obra privada». Encender o apagar la marca no va en el perfil. Se guardan en las
 * preferencias «app» (viajan en la copia de seguridad).
 */
object MarkProfiles {
    const val MAX = 20
    private const val KEY = "markProfiles"
    private const val ACTIVE = "markProfile"

    /** Lo de la marca en [s], con los nombres con que se guarda. */
    fun snapshot(s: PdfSettings): JSONObject = JSONObject().apply {
        put("stampDate", s.stampDate); put("stampGroup", s.stampGroup); put("markStation", s.stampStation); put("stampGps", s.stampGps)
        for ((k, v) in s.markExtras()) put(k, v)
        put("markDesign", s.markDesign)
    }

    /** [s] con lo de la marca de [o]; lo que falta o no sirve queda como está. */
    fun apply(s: PdfSettings, o: JSONObject): PdfSettings {
        var r = s
        fun b(k: String, f: (Boolean) -> PdfSettings) { if (o.opt(k) is Boolean) r = f(o.getBoolean(k)) }
        fun t(k: String, f: (String) -> PdfSettings) { if (o.opt(k) is String) r = f(o.getString(k)) }
        fun i(k: String, f: (Int) -> PdfSettings) { if (o.opt(k) is Number) r = f(o.getInt(k).coerceIn(0, 100)) }
        b("stampDate") { r.copy(stampDate = it) }; b("stampGroup") { r.copy(stampGroup = it) }
        b("markStation") { r.copy(stampStation = it) }; b("stampGps") { r.copy(stampGps = it) }
        b("markReport") { r.copy(markReport = it) }; b("markTags") { r.copy(markTags = it) }; b("markTitle") { r.copy(markTitle = it) }
        b("markNote") { r.copy(markNote = it) }; b("markPerson") { r.copy(markPerson = it) }; b("markCompany") { r.copy(markCompany = it) }
        b("markAddress") { r.copy(markAddress = it) }; b("markAlt") { r.copy(markAlt = it) }; b("markHeading") { r.copy(markHeading = it) }
        b("markNumber") { r.copy(markNumber = it) }; b("markCustom") { r.copy(markCustom = it) }
        t("markText") { r.copy(markText = it.take(co.buildlog.app.Limits.MARK_TEXT)) }; t("markDateFmt") { r.copy(markDateFmt = it) }
        t("markOrder") { r.copy(markOrder = it) }; t("markPos") { r.copy(markPos = it) }; t("markSize") { r.copy(markSize = it) }
        t("markColor") { r.copy(markColor = it) }; t("markBg") { r.copy(markBg = it) }; i("markBgAlpha") { r.copy(markBgAlpha = it) }
        b("markMargin") { r.copy(markMargin = it) }; b("markLogo") { r.copy(markLogo = it) }; t("markLogoSize") { r.copy(markLogoSize = it) }
        i("markLogoAlpha") { r.copy(markLogoAlpha = it) }; t("markDesign") { r.copy(markDesign = it) }
        return r
    }

    class Profile(val name: String, val mark: JSONObject)

    /** Perfiles guardados en el texto [json] (lo que no se puede leer se salta). */
    fun parse(json: String?): List<Profile> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o -> o.optString("name").trim().ifEmpty { null }?.let { Profile(it, o.optJSONObject("mark") ?: JSONObject()) } } }
    }.getOrDefault(emptyList())

    fun encode(list: List<Profile>): String = JSONArray().apply { list.forEach { put(JSONObject().put("name", it.name).put("mark", it.mark)) } }.toString()

    /** Si [s] tiene ya lo de [p] (para marcar el perfil en uso o avisar que hay cambios sin guardar). */
    fun same(s: PdfSettings, p: Profile) = apply(s, p.mark) == s

    private fun prefs(c: Context) = c.getSharedPreferences("app", 0)
    fun list(c: Context) = parse(prefs(c).getString(KEY, null))
    fun active(c: Context): String = prefs(c).getString(ACTIVE, "") ?: ""
    fun setActive(c: Context, name: String) = prefs(c).edit().putString(ACTIVE, name).apply()

    /** Guarda (o reemplaza) el perfil [name] con lo de la marca de hoy y lo deja en uso. */
    fun save(c: Context, name: String, s: PdfSettings) {
        val n = name.trim().take(40).ifEmpty { return }
        val l = list(c).filter { it.name != n } + Profile(n, snapshot(s))
        prefs(c).edit().putString(KEY, encode(l.takeLast(MAX))).putString(ACTIVE, n).apply()
    }

    fun delete(c: Context, name: String) {
        prefs(c).edit().putString(KEY, encode(list(c).filter { it.name != name })).apply()
        if (active(c) == name) setActive(c, "")
    }
}

/**
 * Número consecutivo de cada proyecto (de SelloCam): se toma al disparar, foto o video, y no se repite aunque se borren fotos.
 * Se guarda por proyecto (por su clave, [DcimNames.key]) en las preferencias «app».
 */
object CamSeq {
    private const val KEY = "markSeq"

    /** El último número de cada proyecto en [json]. */
    fun parse(json: String?): Map<String, Int> = runCatching {
        val o = JSONObject(json ?: return emptyMap())
        o.keys().asSequence().associateWith { o.optInt(it) }.filterValues { it > 0 }
    }.getOrDefault(emptyMap())

    /** [last] con el número siguiente de [folder] ya tomado; da los dos. */
    fun take(last: Map<String, Int>, folder: String): Pair<Int, Map<String, Int>> {
        val k = DcimNames.key(folder)
        val n = (last[k] ?: 0) + 1
        return n to (last + (k to n))
    }

    private fun prefs(c: Context) = c.getSharedPreferences("app", 0)
    private fun all(c: Context) = parse(prefs(c).getString(KEY, null))

    /** El número que tendrá la próxima foto de [folder] (sin tomarlo). */
    fun peek(c: Context, folder: String) = (all(c)[DcimNames.key(folder)] ?: 0) + 1

    /** Toma el número de esta foto o video de [folder]. */
    @Synchronized fun next(c: Context, folder: String): Int {
        val (n, m) = take(all(c), folder)
        prefs(c).edit().putString(KEY, JSONObject(m).toString()).apply()
        return n
    }

    /** La próxima foto de [folder] tendrá el número [n] (1 = volver a empezar). */
    @Synchronized fun setNext(c: Context, folder: String, n: Int) {
        val m = all(c) + (DcimNames.key(folder) to (n - 1).coerceAtLeast(0))
        prefs(c).edit().putString(KEY, JSONObject(m.filterValues { it > 0 }).toString()).apply()
    }
}
