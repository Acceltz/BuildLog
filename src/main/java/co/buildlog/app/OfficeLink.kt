package co.buildlog.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.Base64
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * La invitación de «Gerencial» (0.33.0), en texto o QR: «BD1-» + JSON {u: dirección, k: llave pública[, c: código]} en base64 URL. Con
 * código es para quien solo usa el celular; sin él, para quien ya entra a BuildDesk con su correo.
 */
data class OfficeInvite(val url: String, val key: String, val code: String?) {
    /** A dónde va, para que la persona lo confirme: solo el nombre del servidor. */
    val host: String get() = url.substringAfter("://")

    class Bad(msg: String) : Exception(msg)

    companion object {
        private const val PREFIX = "BD1-"
        /** El propio PC, solo en la versión de pruebas: el servidor simulado. */
        private val LOCAL = setOf("127.0.0.1", "10.0.2.2")

        /** La de [text] (sirve el mensaje completo; tolera los saltos de línea que mete WhatsApp). [Bad] con lo que se le dice a la persona. [test]: vale el servidor del PC. */
        fun read(text: String, test: Boolean): OfficeInvite {
            val i = text.indexOf(PREFIX)
            // Android pega donde está el cursor: con la vieja todavía ahí, se seguiría usando la vieja.
            if (i >= 0 && text.indexOf(PREFIX, i + PREFIX.length) >= 0) throw Bad("Hay dos invitaciones pegadas: borra todo y pega solo la nueva.")
            val s = if (i < 0) "" else text.substring(i + PREFIX.length)
            val b64 = { c: Char -> c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' }
            val o = decode(s.trimStart().takeWhile(b64)) ?: decode(s.filterNot { it.isWhitespace() }.takeWhile(b64)) ?: throw Bad("Esa invitación no es válida. Cópiala completa: empieza por «BD1-».")
            val key = o.optString("k")
            if (key.startsWith("sb_secret_")) throw Bad("Esa invitación trae la llave secreta del servidor. No la uses: avísale a quien te la mandó para que la cambie.")
            if (!Regex("sb_publishable_[A-Za-z0-9_-]{1,200}").matches(key)) throw Bad("Esa invitación no es válida: pide una nueva.")
            val u = runCatching { URI(o.optString("u").trim()) }.getOrNull()
            val plain = test && u?.scheme == "http" && u.host in LOCAL
            // Nada de «https://conocido.com@otro.com» ni rutas: lo que se muestra es a donde va.
            if (u?.host == null || u.userInfo != null || u.scheme != "https" && !plain || u.rawPath !in listOf("", "/") || u.rawQuery != null || u.rawFragment != null)
                throw Bad("La dirección del servidor no es segura: pide una invitación nueva.")
            return OfficeInvite("${u.scheme}://${u.host.lowercase()}" + if (u.port >= 0) ":${u.port}" else "", key, o.optString("c").trim().ifEmpty { null })
        }

        private fun decode(s: String): JSONObject? = runCatching { JSONObject(String(Base64.getUrlDecoder().decode(s), Charsets.UTF_8)).takeIf { it.has("u") && it.has("k") } }.getOrNull()
    }
}

/**
 * La conexión de «Gerencial» con el servidor de la oficina (0.33.0): entrar, renovar el pase, bajar lo que cambió y salir. Solo mira: no
 * escribe nada allá. Sigue `contrato-buildlog.md`, A2 a A6. Sin Android: el teléfono pone [Disk] y [Net] ([Office]); se prueba en el PC.
 *
 * Una sola operación de red a la vez ([net1]). «Salir» no espera: cambia [turn], y lo que venga en camino se bota al ir a guardarse.
 */
class OfficeLink(private val disk: Disk, private val net: Net, private val program: String, private val device: () -> String, private val now: () -> Long = System::currentTimeMillis) {
    /** Lo guardado, cifrado por debajo; null = nada. */
    interface Disk { fun read(): String?; fun write(s: String?) }
    class Reply(val status: Int, val body: String)
    /** POST de JSON; no sigue redirecciones. IOException: sin señal. */
    fun interface Net { @Throws(IOException::class) fun post(url: String, headers: Map<String, String>, body: String): Reply }

    enum class Trouble(val text: String) {
        NONE(""), SIGNAL("Sin señal."), ASLEEP("El servidor está dormido por falta de uso: avísale a quien administra BuildDesk."),
        QUOTA("Se acabó lo gratis de este mes: vuelve solo al empezar el otro."), PASSWORD("Escribe otra vez tu contraseña en Configuración › Gerencial."),
        /** Le quitaron el acceso: lo bajado ya se borró. */
        GONE("Ya no tienes acceso a Gerencial.")
    }

    /** Lo que queda en el teléfono. La contraseña nunca. [at]: cuándo se bajó; [reds]: los contratos en rojo que ya se avisaron o se vieron. */
    data class Saved(val url: String, val key: String, val email: String, val refresh: String, val org: String, val last: Long, val epoch: String, val rows: List<JSONObject>,
                     val at: Long, val trouble: Trouble = Trouble.NONE, val reds: Set<String> = emptySet()) {
        val host get() = url.substringAfter("://")
        fun json(): String = JSONObject().put("u", url).put("k", key).put("m", email).put("r", refresh).put("o", org).put("l", last).put("e", epoch).put("f", JSONArray(rows)).put("a", at)
            .put("t", trouble.name).put("j", JSONArray(reds.sorted())).toString()
        companion object {
            fun read(s: String): Saved? = runCatching {
                val o = JSONObject(s)
                Saved(o.getString("u"), o.getString("k"), o.getString("m"), o.getString("r"), o.optString("o"), o.getLong("l"), o.getString("e"), objects(o.optJSONArray("f")), o.getLong("a"),
                    Trouble.entries.firstOrNull { it.name == o.optString("t") } ?: Trouble.NONE, o.optJSONArray("j")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty())
            }.getOrNull()
        }
    }

    private class Pass(val token: String, val until: Long)
    private class Session(val access: Pass, val refresh: String)
    /** Una respuesta que no deja seguir. */
    private class Stop(val trouble: Trouble) : Exception()
    /** Se salió o se cambió de servidor mientras tanto: no se guarda nada. */
    private class Late : Exception()

    private val net1 = ReentrantLock()
    private val gate = Any()
    private var turn = 0
    private var pass: Pass? = null
    private var kept: Saved? = null
    private var loaded = false

    fun saved(): Saved? = synchronized(gate) { if (!loaded) { kept = disk.read()?.let(Saved::read); loaded = true }; kept }
    private fun turn() = synchronized(gate) { turn }
    private fun store(t: Int, s: Saved, p: Pass?) = synchronized(gate) { if (t != turn) throw Late(); disk.write(s.json()); kept = s; loaded = true; pass = p }

    /** «Salir de Gerencial»: borra la conexión y lo bajado, y nada más. */
    fun leave() = synchronized(gate) { turn++; pass = null; kept = null; loaded = true; disk.write(null) }

    /** Los rojos de hoy ya se vieron o se avisaron. */
    fun seen(reds: Set<String>) = synchronized(gate) { saved()?.takeIf { it.reds != reds }?.let { store(turn, it.copy(reds = reds), pass) } }

    /** Baja lo que cambió. Sin conexión no hace nada. */
    fun refresh(): Trouble = net1.withLock {
        val t = turn()
        val s = saved() ?: return Trouble.NONE
        try {
            pull(t, s)
        } catch (e: Stop) {
            // Lo bajado sigue ahí; solo «falta la contraseña» se recuerda (sin señal se vuelve a intentar).
            if (e.trouble == Trouble.PASSWORD) runCatching { store(t, saved()!!.copy(trouble = Trouble.PASSWORD), null) }
            e.trouble
        } catch (e: Late) { Trouble.NONE }
    }

    private fun pull(t: Int, s0: Saved): Trouble {
        val p0 = synchronized(gate) { pass }?.takeIf { it.until > now() }
        var s = s0; var fresh = false
        fun renew(): Pass { // el pase de renovar sirve una vez: el nuevo se guarda antes de usar nada
            val r = session(call(s, "/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", s.refresh), null)) { throw Stop(Trouble.PASSWORD) }
            // [reds] del momento: la pantalla los pudo anotar mientras tanto ([seen]).
            synchronized(gate) { s = s.copy(refresh = r.refresh, reds = kept?.reds.orEmpty()); store(t, s, r.access) }; fresh = true
            return r.access
        }
        val p = p0 ?: renew() // aparte: cambia [s], y lo que se guarda al final tiene que llevar el pase nuevo
        val got = try { download(s, p) } catch (e: Expired) {
            if (fresh) throw Stop(Trouble.PASSWORD)
            val n = renew()
            try { download(s, n) } catch (e: Expired) { throw Stop(Trouble.PASSWORD) }
        }
        synchronized(gate) { store(t, if (got.trouble == Trouble.GONE) got else got.copy(reds = kept?.reds.orEmpty()), pass) }
        return got.trouble
    }

    /**
     * Entrar con una invitación. Null si quedó conectado; si no, qué se le dice a la persona. Lo que hubiera de otro servidor se
     * reemplaza solo al final, cuando el nuevo ya contestó.
     */
    fun connect(inv: OfficeInvite, email: String, password: String): String? = net1.withLock {
        val t = turn()
        val mail = email.trim()
        val s = Saved(inv.url, inv.key, mail, "", "", 0, "", emptyList(), 0)
        val who = JSONObject().put("email", mail).put("password", password)
        try {
            val into = call(s, "/auth/v1/token?grant_type=password", who, null)
            val ses = session(into) { code ->
                if (code != "invalid_credentials") return "No se pudo entrar con ese correo. Pide ayuda a quien administra BuildDesk."
                if (inv.code == null) return "El correo o la contraseña no son los de BuildDesk."
                val up = call(s, "/auth/v1/signup", who, null)
                session(up) { c ->
                    return when {
                        up.status == 403 -> "Ese correo no tiene invitación. Si ya habías entrado antes, revisa la contraseña."
                        c == "weak_password" -> "Esa contraseña es muy fácil: escribe otra más larga."
                        c == "user_already_exists" -> "La contraseña no es la de ese correo."
                        up.status in 200..299 -> "El servidor pide confirmar tu correo. Abre el mensaje que te llegó y vuelve a intentar."
                        else -> "La contraseña está mal o ese correo no fue invitado."
                    }
                }
            }
            var used = false
            if (inv.code != null) {
                val r = call(s, "/rest/v1/rpc/bd_aceptar", JSONObject().put("p_codigo", inv.code), ses.access.token)
                when (json(r).optString("estado")) {
                    "bien" -> {}
                    "usada" -> used = true
                    "no_existe" -> return DEAD[0]
                    "anulada" -> return DEAD[1]
                    "vencida" -> return DEAD[2]
                    "otro_correo" -> return "Esa invitación es para otro correo."
                    else -> throw Stop(Trouble.SIGNAL)
                }
            }
            val got = download(s.copy(refresh = ses.refresh), ses.access)
            if (got.trouble == Trouble.GONE) {
                // La misma persona en el mismo servidor: le quitaron el acceso mientras la conexión pedía la contraseña. Lo bajado se borra.
                saved()?.let { k -> if (k.url == s.url && k.email.equals(mail, true)) store(t, got.copy(org = k.org), ses.access) }
                return if (used) "Esa invitación ya no te da acceso: te lo quitaron o ya la usó otra persona. Pide una nueva a quien administra BuildDesk." else "Ese correo no tiene acceso a Gerencial. Pídelo a quien administra BuildDesk."
            }
            synchronized(gate) { if (t != turn) throw Late(); turn++; store(turn, got, ses.access) }
            null
        } catch (e: Stop) { if (e.trouble == Trouble.SIGNAL) "Sin señal, o el servidor no contesta. Vuelve a intentar." else e.trouble.text
        } catch (e: Expired) { "No se pudo entrar con ese correo. Pide ayuda a quien administra BuildDesk."
        } catch (e: Busy) { "Muchos intentos: espera unos minutos."
        } catch (e: Moved) { MOVED
        } catch (e: Late) { "Se canceló." }
    }

    /** Otra vez la contraseña, sin perder lo bajado. */
    fun again(password: String): String? = saved()?.let { connect(OfficeInvite(it.url, it.key, null), it.email, password) }

    private class Expired : Exception()
    private class Busy : Exception()
    private class Moved : Exception()

    /** Lo que hay en [s] con lo que cambió en el servidor (contrato, A4). Pide otra vez todo si el servidor se rehízo o falta algo. */
    private fun download(s: Saved, p: Pass): Saved {
        var from = s.last; var rows = s.rows; var whole = false; var epoch = s.epoch
        while (true) {
            val o = json(call(s, "/rest/v1/rpc/bd_resumenes", JSONObject().put("p_equipo", device()).put("p_desde", from).put("p_programa", program), p.token))
            when (o.optString("estado")) {
                "bien" -> {}
                "quitado", "nadie" -> return s.copy(last = 0, epoch = "", rows = emptyList(), at = now(), trouble = Trouble.GONE, reds = emptySet())
                else -> throw Stop(Trouble.SIGNAL)
            }
            val e = o.optString("epoca")
            if (epoch.isNotEmpty() && e != epoch && !whole) { epoch = ""; rows = emptyList(); from = 0; whole = true; continue }
            val live = o.optJSONArray("vivas")?.let { a -> (0 until a.length()).map { a.optLong(it) }.toSet() } ?: throw Stop(Trouble.SIGNAL)
            fun id(r: JSONObject) = Triple(r.optString("contrato_id"), r.optString("clave"), r.optBoolean("plata"))
            val all = LinkedHashMap<Triple<String, String, Boolean>, JSONObject>()
            for (r in rows + objects(o.optJSONArray("filas"))) all[id(r)] = r
            rows = all.values.filter { it.optLong("version") in live }
            if (!whole && !rows.map { it.optLong("version") }.toSet().containsAll(live)) { from = 0; whole = true; continue }
            return s.copy(org = o.optString("nombre"), last = o.optLong("ultima"), epoch = e, rows = rows, at = now(), trouble = Trouble.NONE)
        }
    }

    /** La sesión de [r]; si el servidor la negó, [no] con su código. */
    private inline fun session(r: Reply, no: (String) -> Session): Session {
        val o = json(r)
        val a = o.optString("access_token"); val f = o.optString("refresh_token")
        if (r.status in 200..299 && a.isNotEmpty() && f.isNotEmpty()) return Session(Pass(a, now() + (o.optLong("expires_in", 3600) - 60) * 1000), f)
        return no(o.optString("error_code").ifEmpty { o.optString("error") })
    }

    private fun json(r: Reply): JSONObject = runCatching { JSONObject(r.body) }.getOrNull() ?: throw Stop(Trouble.SIGNAL) // la página de una red de hotel

    /** Manda y clasifica (contrato, A6). Vuelve solo con un 2xx o, al entrar (sin [token]), con un «no» del servidor. */
    private fun call(s: Saved, path: String, body: JSONObject, token: String?): Reply {
        val h = LinkedHashMap<String, String>().apply { put("apikey", s.key); put("Content-Type", "application/json"); if (token != null) put("Authorization", "Bearer $token") }
        val r = try { net.post(s.url + path, h, body.toString()) } catch (e: IOException) { throw Stop(Trouble.SIGNAL) }
        return when (r.status) {
            in 200..299 -> r
            in 300..399 -> throw if (s.refresh.isEmpty()) Moved() else Stop(Trouble.SIGNAL)
            540 -> throw Stop(Trouble.ASLEEP)
            402 -> throw Stop(Trouble.QUOTA)
            429 -> throw if (s.refresh.isEmpty()) Busy() else Stop(Trouble.SIGNAL)
            400, 401, 403, 422 -> if (token == null) r else throw if (r.status == 401) Expired() else Stop(Trouble.SIGNAL)
            else -> throw Stop(Trouble.SIGNAL)
        }
    }

    companion object {
        private const val MOVED = "Ese servidor manda a otra dirección: pide una invitación nueva."
        private val DEAD = listOf("Esa invitación no existe: pide una nueva.", "Esa invitación se anuló: pide una nueva.", "Esa invitación ya venció: pide una nueva.")
        /** ¿Con [bad] la invitación ya no sirve? Entonces no se guarda para reintentar. */
        fun useless(bad: String) = bad == MOVED || bad in DEAD

        private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }
}
