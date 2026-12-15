package co.buildlog.app

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Equipo de Dropbox: una carpeta de app en el Dropbox del administrador donde cada ingeniero sube sus PDF.
 * Los ingenieros no necesitan cuenta: entran con el código del equipo, que solo da acceso a esa carpeta.
 */
data class TeamConfig(
    val appKey: String, val refresh: String, val team: String,
    val member: String = "", val hours: Int = 6, val wifiOnly: Boolean = true,
    /** Este teléfono creó el equipo: solo aquí se puede ver, compartir y cambiar el código. */
    val admin: Boolean = false,
    /** Enlace compartido del directorio del equipo (directorio.bld); viaja en el código. Vacío = el equipo no tiene directorio. */
    val dir: String = "",
    /** El administrador anuló el código y aún no autoriza el nuevo: no se muestra ni se comparte. */
    val revoked: Boolean = false,
)

object TeamStore {
    private fun p(c: Context) = c.getSharedPreferences("team", Context.MODE_PRIVATE)

    /** El nombre de esta persona en el equipo (Equipo Dropbox), sin descifrar el token; "" sin equipo. Lo usa el seguimiento de los hallazgos. */
    fun member(c: Context): String = p(c).let { if (it.getString("appKey", null) == null) "" else it.getString("member", "")!! }

    /** El token va cifrado («refreshEnc»); si quedó uno sin cifrar («refresh», versiones viejas o copia restaurada), se cifra aquí. */
    fun load(c: Context): TeamConfig? = p(c).let {
        val k = it.getString("appKey", null) ?: return null
        val r = it.getString("refreshEnc", null)?.let { e -> Secret.decrypt(e) ?: return null }
            ?: it.getString("refresh", null) ?: return null
        val t = TeamConfig(k, r, it.getString("team", "")!!, it.getString("member", "")!!, it.getInt("hours", 6),
            it.getBoolean("wifiOnly", true), it.getBoolean("admin", false), it.getString("dir", "")!!, it.getBoolean("revoked", false))
        if (it.contains("refresh")) save(c, t)
        t
    }

    fun save(c: Context, t: TeamConfig) {
        p(c).edit()
            .putString("appKey", t.appKey).putString("refreshEnc", Secret.encrypt(t.refresh)).remove("refresh").putString("team", t.team)
            .putString("member", t.member).putInt("hours", t.hours).putBoolean("wifiOnly", t.wifiOnly).putBoolean("admin", t.admin)
            .putString("dir", t.dir).putBoolean("revoked", t.revoked).commit()
        DirectoryStore.changed() // el directorio va con la llave del código
    }

    /**
     * Salir del equipo: borra el código, los vínculos de proyectos, el directorio y quién eres. El registro de lo ya subido
     * se conserva: si no, al volver a entrar se subiría otra vez todo el historial (y Dropbox lo duplicaría con «(1)»).
     */
    fun clear(c: Context) {
        p(c).edit().clear().apply()
        c.getSharedPreferences("sync", Context.MODE_PRIVATE).edit().remove("lastRun").remove("lastMsg").remove("lastOk")
            .remove("lastAlert").remove("progress").remove("log").apply()
        c.getSharedPreferences("proyectos", Context.MODE_PRIVATE).edit().clear().apply()
        DirectoryStore.clear(c)
    }

    /** Código para compartir con los ingenieros: «AVC1:» + JSON en base64. */
    fun code(t: TeamConfig): String = TeamRules.code(t.appKey, t.refresh, t.team, t.dir)

    fun parse(code: String): TeamConfig? = TeamRules.read(code)?.let { TeamConfig(it.appKey, it.refresh, it.team, dir = it.dir) }
}

/** Llamadas a la API de Dropbox con HttpURLConnection (sin bibliotecas extra). */
object Dropbox {
    class AuthError(msg: String) : IOException(msg)
    /** Dropbox no acepta el archivo y reintentar no sirve (p. ej. sin espacio). */
    class Rejected(msg: String) : Exception(msg)
    /** Dropbox no acepta ESE archivo (409: nombre no permitido, video demasiado grande…); los demás sí pueden subir. */
    class Conflict(msg: String) : IOException(msg)

    /**
     * Permisos que lleva el código del equipo: subir archivos y ver los NOMBRES de las carpetas de proyecto.
     * Sin files.content.read nadie puede descargar ni leer los informes; sin files.permanent_delete nada se borra para siempre.
     */
    const val SCOPES = "files.content.write files.metadata.read"

    // ---------- vincular (solo el administrador, una vez) ----------
    fun newVerifier(): String {
        val b = ByteArray(48); SecureRandom().nextBytes(b)
        return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun challenge(v: String): String =
        Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(v.toByteArray()), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /** Página de Dropbox donde el administrador autoriza; al final Dropbox muestra un código para copiar. */
    fun authorizeUrl(appKey: String, verifier: String) =
        "https://www.dropbox.com/oauth2/authorize?client_id=${enc(appKey)}&response_type=code" +
            "&code_challenge=${challenge(verifier)}&code_challenge_method=S256&token_access_type=offline" +
            "&scope=" + enc(SCOPES)

    /** Cambia el código que mostró Dropbox por un token de larga duración (refresh token). */
    fun exchange(appKey: String, code: String, verifier: String): String {
        val j = form("https://api.dropboxapi.com/oauth2/token", mapOf(
            "code" to code.trim(), "grant_type" to "authorization_code", "code_verifier" to verifier, "client_id" to appKey))
        return j.optString("refresh_token").ifEmpty { throw IOException("Dropbox no entregó el token") }
    }

    /** Anula el token del equipo (y con él el código que tienen los ingenieros). */
    fun revoke(t: TeamConfig) {
        val c = URL("https://api.dropboxapi.com/2/auth/token/revoke").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 20000
        c.readTimeout = 30000
        c.setRequestProperty("Authorization", "Bearer ${accessToken(t)}")
        check(c)
    }

    // ---------- uso normal ----------
    fun accessToken(t: TeamConfig): String {
        val j = form("https://api.dropboxapi.com/oauth2/token", mapOf(
            "grant_type" to "refresh_token", "refresh_token" to t.refresh, "client_id" to t.appKey))
        return j.optString("access_token").ifEmpty { throw AuthError("El código del equipo ya no es válido") }
    }

    /** Nombres de las carpetas de primer nivel (los proyectos que crea el administrador). */
    fun listFolders(token: String): List<String> {
        val names = mutableListOf<String>()
        var j = rpc(token, "https://api.dropboxapi.com/2/files/list_folder",
            JSONObject().put("path", "").put("recursive", false).put("include_deleted", false))
        while (true) {
            val e = j.getJSONArray("entries")
            for (i in 0 until e.length()) e.getJSONObject(i).let { if (it.optString(".tag") == "folder") names.add(it.getString("name")) }
            if (!j.optBoolean("has_more")) break
            j = rpc(token, "https://api.dropboxapi.com/2/files/list_folder/continue", JSONObject().put("cursor", j.getString("cursor")))
        }
        return names.sortedBy { it.lowercase() }
    }

    /**
     * Agrega un archivo nuevo. Nunca reemplaza: si el nombre existe, Dropbox le agrega « (2)». [path] empieza con «/».
     * [overwrite] solo lo usa el administrador para el directorio del equipo, que sí se reemplaza.
     */
    fun upload(token: String, path: String, f: File, overwrite: Boolean = false) {
        val c = URL("https://content.dropboxapi.com/2/files/upload").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 20000
        c.readTimeout = 120000
        c.setFixedLengthStreamingMode(f.length())
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Content-Type", "application/octet-stream")
        val arg = JSONObject().put("path", path).put("mode", if (overwrite) "overwrite" else "add").put("autorename", !overwrite).put("mute", true).toString()
        c.setRequestProperty("Dropbox-API-Arg", TeamRules.asciiJson(arg))
        c.outputStream.use { out -> f.inputStream().use { it.copyTo(out) } }
        check(c)
    }

    // ---------- sesiones de subida (videos en trozos, etapa 2; solo files.content.write) ----------
    /** Empieza una sesión con los primeros [len] bytes de [data]; devuelve su id. */
    fun sessionStart(token: String, data: ByteArray, len: Int): String =
        JSONObject(content(token, "upload_session/start", JSONObject().put("close", false), data, len)).getString("session_id")

    /** Agrega [len] bytes en [offset] (lo que Dropbox ya tiene de la sesión). */
    fun sessionAppend(token: String, session: String, offset: Long, data: ByteArray, len: Int) {
        content(token, "upload_session/append_v2", JSONObject().put("cursor", cursor(session, offset)).put("close", false), data, len)
    }

    /** Termina la sesión con lo último y guarda el archivo en [path] en modo «add»: nunca reemplaza (si existe, « (1)»). */
    fun sessionFinish(token: String, session: String, offset: Long, data: ByteArray, len: Int, path: String) {
        val commit = JSONObject().put("path", path).put("mode", "add").put("autorename", true).put("mute", true)
        content(token, "upload_session/finish", JSONObject().put("cursor", cursor(session, offset)).put("commit", commit), data, len)
    }

    private fun cursor(session: String, offset: Long) = JSONObject().put("session_id", session).put("offset", offset)

    private fun content(token: String, endpoint: String, arg: JSONObject, data: ByteArray, len: Int): String {
        val c = URL("https://content.dropboxapi.com/2/files/$endpoint").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 20000
        c.readTimeout = 120000
        c.setFixedLengthStreamingMode(len)
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.setRequestProperty("Dropbox-API-Arg", TeamRules.asciiJson(arg.toString()))
        c.outputStream.use { it.write(data, 0, len) }
        return check(c, session = true)
    }

    // ---------- utilidades ----------
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun rpc(token: String, url: String, body: JSONObject): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 20000
        c.readTimeout = 30000
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        return JSONObject(check(c))
    }

    private fun form(url: String, params: Map<String, String>): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 20000
        c.readTimeout = 30000
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(params.entries.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }.toByteArray()) }
        return JSONObject(check(c))
    }

    private fun check(c: HttpURLConnection, session: Boolean = false): String {
        val code = c.responseCode
        val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        return verdict(code, body, session)
    }

    /**
     * Lo que respondió Dropbox ([code], [body]): el texto, o el error que corresponde. En las sesiones de subida ([session]) un 409
     * dice si hay que seguir desde otro offset ([Cloud.WrongOffset]) o empezar de nuevo ([Cloud.SessionGone]).
     */
    internal fun verdict(code: Int, body: String, session: Boolean = false): String {
        if (code == 400 && body.contains("invalid_grant")) throw AuthError("El código ya no es válido o ya se usó")
        if (body.contains("missing_scope")) throw AuthError("A la app de Dropbox le faltan permisos ($SCOPES)")
        if (code == 401) throw AuthError("Dropbox rechazó el acceso")
        if (body.contains("insufficient_space")) throw Rejected("El Dropbox del administrador está lleno. Debe liberar espacio o ampliar su plan")
        if (session && code == 409) {
            Regex("\"correct_offset\"\\s*:\\s*(\\d+)").find(body)?.let { throw Cloud.WrongOffset(it.groupValues[1].toLong()) }
            if (body.contains("not_found") || body.contains("closed")) throw Cloud.SessionGone()
            throw Conflict("Dropbox no aceptó el archivo: ${body.take(200)}")
        }
        // Fuera de las sesiones también (etapa 4): un 409 es de ESE archivo (nombre no permitido…); reintentar no sirve y no debe
        // frenar a los demás. Sigue siendo IOException: donde no se distingue, se trata como antes.
        if (code == 409) throw Conflict("Dropbox no aceptó el archivo: ${body.take(200)}")
        if (code !in 200..299) throw IOException("Dropbox respondió $code: ${body.take(200)}")
        return body
    }
}

/**
 * Proyectos del equipo = carpetas de primer nivel en el Dropbox del administrador.
 * Cada proyecto queda vinculado a un grupo (obra) de la app; solo los informes de grupos vinculados se suben.
 */
object Projects {
    private fun p(c: Context) = c.getSharedPreferences("proyectos", Context.MODE_PRIVATE)

    /** Proyectos de esta persona (con directorio, los de su rol). */
    fun list(c: Context): List<String> = names(c, "list") ?: emptyList()

    /** Todas las carpetas del equipo, también las de otros roles. */
    fun all(c: Context): List<String> = names(c, "all") ?: list(c)

    private fun names(c: Context, key: String): List<String>? = try {
        p(c).getString(key, null)?.let { s -> org.json.JSONArray(s).let { a -> (0 until a.length()).map { a.getString(it) } } }
    } catch (e: Exception) { null }

    fun links(c: Context): Map<Long, String> = p(c).all.mapNotNull { (k, v) ->
        if (k.startsWith("g_") && v is String) k.removePrefix("g_").toLongOrNull()?.let { it to v } else null
    }.toMap()

    fun projectOf(c: Context, groupId: Long): String? = p(c).getString("g_$groupId", null)

    /**
     * Cómo se llamaba el proyecto de la obra antes de que el administrador le corrigiera mayúsculas o tildes («o_»): con él la
     * sincronización reconoce los informes que ya subieron y no los repite (etapa 4). Nulo si nunca cambió.
     */
    fun before(c: Context, groupId: Long): String? = p(c).getString("o_$groupId", null)

    /**
     * Vincula el grupo al proyecto (y suelta cualquier otro grupo que estuviera vinculado a ese proyecto).
     * Con [project] nulo quita el vínculo del grupo y recuerda no volver a vincular ese proyecto solo.
     */
    fun link(c: Context, groupId: Long, project: String?) {
        val e = p(c).edit()
        val old = projectOf(c, groupId)
        links(c).forEach { (g, pr) -> if (pr == project || g == groupId) e.remove("g_$g") }
        if (project != null) e.putString("g_$groupId", project).remove("x_$project")
        else if (old != null) e.putBoolean("x_$old", true)
        e.apply()
    }

    private fun ignored(c: Context): Set<String> =
        p(c).all.keys.filter { it.startsWith("x_") }.map { it.removePrefix("x_") }.toSet()

    /** [foreign]: obras vinculadas a proyectos de otros roles (no se suben, pero no es un error). */
    class Imported(val created: Int, val orphans: List<Long>, val foreign: Set<Long> = emptySet())

    /**
     * Guarda la lista y aplica [TeamRules.plan]: vincula obras de igual nombre, crea obras para proyectos nuevos,
     * sigue los cambios de mayúsculas o tildes y avisa de las obras cuyo proyecto desapareció.
     * [names]: los proyectos de esta persona; [all]: todas las carpetas del equipo (con directorio puede haber más).
     */
    suspend fun import(c: Context, dao: AppDao, names: List<String>, all: List<String> = names): Imported {
        p(c).edit().putString("list", org.json.JSONArray(names).toString()).putString("all", org.json.JSONArray(all).toString()).apply()
        val linked = links(c)
        // Una obra en la papelera conserva su vínculo: si se restaura sigue subiendo, y no se crea otra con su nombre.
        val groups = dao.allGroups() + dao.trashedGroups().filter { it.id in linked }
        // Vínculos de obras borradas del todo: se limpian para que no estorben.
        val gone = linked.keys - groups.map { it.id }.toSet()
        if (gone.isNotEmpty()) p(c).edit().apply { gone.forEach { remove("g_$it") } }.apply()
        // Obras de proyectos de otro rol: se dejan como están, sin vincular a otro proyecto ni avisar.
        val foreign = TeamRules.foreign(linked - gone, names, all)
        val plan = TeamRules.plan(names, groups.filter { it.id !in foreign }.map { TeamRules.Group(it.id, it.name) },
            linked - gone - foreign, ignored(c))
        // El nombre de antes queda en «o_» ([before]): los informes ya subidos con él no se vuelven a subir solo por esto.
        plan.respell.forEach { (g, n) -> p(c).edit().putString("g_$g", n).apply { linked[g]?.let { putString("o_$g", it) } }.apply() }
        plan.link.forEach { (g, n) -> link(c, g, n) }
        for (n in plan.create) link(c, dao.insertGroup(GroupE(name = n, createdAt = System.currentTimeMillis())), n)
        return Imported(plan.create.size, plan.orphans, foreign)
    }
}

/** Lo que la sincronización necesita de la nube. En las pruebas se cambia por una nube falsa. */
interface Cloud {
    fun folders(): List<String>
    fun upload(path: String, f: File)

    // Sesiones de subida para lo grande (videos, etapa 2), ver [ChunkUpload].
    /** Empieza una sesión con los primeros [len] bytes de [data]; devuelve su id. */
    fun start(data: ByteArray, len: Int): String
    /** Agrega [len] bytes en [offset] (lo que la nube ya tiene de la sesión). */
    fun append(session: String, offset: Long, data: ByteArray, len: Int)
    /** Termina la sesión con lo último y guarda el archivo en [path] sin reemplazar nada (modo «add»). */
    fun finish(session: String, offset: Long, data: ByteArray, len: Int, path: String)

    /** La nube tiene [correct] bytes de la sesión, no los que se mandaron: hay que seguir desde ahí. */
    class WrongOffset(val correct: Long) : IOException("Dropbox tiene $correct bytes de la subida")
    /** La sesión ya no existe (vence a los 7 días, o ya se cerró): hay que empezar de nuevo. */
    class SessionGone : IOException("La sesión de subida de Dropbox ya no existe")
}

class DropboxCloud(private val t: TeamConfig) : Cloud {
    private val token by lazy { Dropbox.accessToken(t) }
    override fun folders() = Dropbox.listFolders(token)
    override fun upload(path: String, f: File) = Dropbox.upload(token, path, f)
    override fun start(data: ByteArray, len: Int) = Dropbox.sessionStart(token, data, len)
    override fun append(session: String, offset: Long, data: ByteArray, len: Int) = Dropbox.sessionAppend(token, session, offset, data, len)
    override fun finish(session: String, offset: Long, data: ByteArray, len: Int, path: String) =
        Dropbox.sessionFinish(token, session, offset, data, len, path)
}
