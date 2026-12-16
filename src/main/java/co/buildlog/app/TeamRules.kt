package co.buildlog.app

import org.json.JSONObject
import java.text.Normalizer
import java.util.Base64
import java.util.Locale

/**
 * Reglas del equipo Dropbox que no dependen de Android: cómo se emparejan las carpetas de proyecto con las obras,
 * a dónde se sube cada PDF y cómo se arma el código del equipo. Se prueban en el PC (src/test/TeamRulesTest.kt).
 *
 * Principio: ante la duda NO se vincula. Un informe que no se sube se ve en pantalla y se corrige;
 * un informe subido al proyecto equivocado le llega al administrador como si fuera de otra obra.
 */
object TeamRules {
    const val PREFIX = "AVC1:"

    /** Forma de comparar nombres: sin tildes, sin mayúsculas y con espacios simples. «Puente  Fontibón » = «puente fontibon». */
    fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT).replace(SPACES, " ").trim()
    // Armadas una sola vez (en Android armar una expresión regular es lento y [norm] se llama por cada foto del mapa).
    private val MARKS = Regex("\\p{M}+")
    private val SPACES = Regex("\\s+")

    /**
     * Nombre con que existe hoy en Dropbox el proyecto [linked]: el mismo, o el único que se escribe igual sin
     * tildes, mayúsculas ni espacios de más (el administrador solo corrigió la escritura). Nulo si ya no existe o si es ambiguo.
     */
    fun resolve(linked: String, projects: List<String>): String? {
        if (linked in projects) return linked
        return projects.filter { norm(it) == norm(linked) }.singleOrNull()
    }

    data class Group(val id: Long, val name: String)

    data class Plan(
        /** Obra existente → proyecto con el que se vincula sola (mismo nombre). */
        val link: Map<Long, String>,
        /** Proyectos sin obra parecida: se crea una obra nueva con su nombre. */
        val create: List<String>,
        /** Obra vinculada → nueva escritura del mismo proyecto (el administrador cambió mayúsculas o tildes). */
        val respell: Map<Long, String>,
        /** Obras vinculadas a un proyecto que ya no está (carpeta borrada o renombrada): sus informes no se suben. */
        val orphans: List<Long>,
    )

    /**
     * Decide qué hacer con la lista de carpetas que trae Dropbox.
     * - Una obra vinculada sigue con su proyecto aunque cambie mayúsculas o tildes; si desaparece queda «huérfana».
     * - Un proyecto nuevo se vincula a una obra existente solo si el nombre es igual (exacto, o igual sin tildes,
     *   mayúsculas ni espacios) y hay UNA sola candidata. «Cra 9» nunca se vincula con «PROYECTO CRA 9» ni con «CRA 90».
     * - Si dos carpetas solo se diferencian en tildes («Fontibón» y «Fontibon») solo vale el nombre exacto.
     * - Los proyectos que el usuario desvinculó a mano ([ignored]) no se vuelven a vincular solos.
     */
    fun plan(projects: List<String>, groups: List<Group>, links: Map<Long, String>, ignored: Set<String>): Plan {
        val ids = groups.map { it.id }.toSet()
        val live = links.filterKeys { it in ids } // vínculos de obras que siguen existiendo
        val link = LinkedHashMap<Long, String>()
        val create = mutableListOf<String>()
        val respell = LinkedHashMap<Long, String>()
        val orphans = mutableListOf<Long>()
        val taken = HashSet<String>()
        for ((g, p) in live) {
            val r = resolve(p, projects)
            if (r == null || r in taken) { orphans += g; continue }
            taken += r
            if (r != p) respell[g] = r
        }
        val ign = ignored.map(::norm).toSet()
        val free = groups.filter { it.id !in live.keys }.toMutableList()
        for (n in projects) {
            if (n in taken || norm(n) in ign) continue
            val twins = projects.count { norm(it) == norm(n) } > 1
            val exact = free.filter { it.name.trim() == n.trim() }
            val loose = if (twins) emptyList() else free.filter { norm(it.name) == norm(n) }
            val g = exact.singleOrNull() ?: if (exact.isEmpty()) loose.singleOrNull() else null
            if (g != null) { link[g.id] = n; free.remove(g) } else create += n
            taken += n
        }
        return Plan(link, create, respell, orphans)
    }

    /**
     * Obras vinculadas a un proyecto que existe en Dropbox pero no es de esta persona ([mine]: los de su rol en el directorio;
     * [all]: todas las carpetas). No se suben, pero tampoco son huérfanas: su carpeta sigue ahí.
     */
    fun foreign(links: Map<Long, String>, mine: List<String>, all: List<String>): Set<Long> =
        links.filterValues { resolve(it, mine) == null && resolve(it, all) != null }.keys

    /** Proyecto al que se suben los informes de la obra, solo si la carpeta existe hoy con ese nombre exacto. */
    fun target(groupId: Long, links: Map<Long, String>, projects: List<String>): String? =
        links[groupId]?.takeIf { it in projects }

    /** Carpeta del ingeniero dentro del proyecto. Nunca vacía ni con «/», así nadie puede salirse del proyecto. */
    fun memberFolder(member: String) = Fmt.safeFileName(member, empty = "ingeniero")

    /** Ruta de antes de la etapa 2 (/<proyecto>/<ingeniero>/<informe> - <fecha hora>.pdf): ahí siguen los informes ya subidos. */
    fun uploadPath(project: String, member: String, title: String, stamp: String) = reportPath(oldFolder(project, member), title, stamp)

    // ---------- carpetas por tipo (etapa 2) ----------
    // Lo nuevo va a /<proyecto>/Informes·Planos·Videos/<ingeniero>/. Lo ya subido no se mueve: cada informe guarda la carpeta con que
    // se subió y su nueva versión va ahí mismo. Dropbox crea solo las subcarpetas; el proyecto tiene que existir ([target]).

    const val REPORTS = "Informes"
    const val PLANS = "Planos"
    const val VIDEOS = "Videos"

    /** Carpeta del ingeniero para [kind] ([REPORTS], [PLANS] o [VIDEOS]): «/PROYECTO CRA 9/Informes/Juan». */
    fun folder(project: String, kind: String, member: String) = "/" + project + "/" + kind + "/" + memberFolder(member)

    /** La carpeta de antes de la etapa 2, donde quedaron los informes ya subidos: «/PROYECTO CRA 9/Juan». */
    fun oldFolder(project: String, member: String) = "/" + project + "/" + memberFolder(member)

    /** El PDF del informe en [folder]: «<título> - <fecha hora>.pdf» (cada versión es un archivo nuevo). */
    fun reportPath(folder: String, title: String, stamp: String) = folder + "/" + Fmt.safeFileName(title) + " - " + stamp + ".pdf"

    /** La ficha `.json` del informe ([ReportJson]): la misma ruta del PDF [pdfPath] con `.json` en vez de `.pdf` (0.20.0). */
    fun jsonPath(pdfPath: String) = pdfPath.removeSuffix(".pdf") + ".json"

    /**
     * Carpeta del PDF de un informe en [project] (el nombre que tiene hoy en Dropbox):
     * - con carpeta guardada ([saved], la de la última subida): ahí mismo; si el proyecto cambió de nombre o de carpeta, cambia
     *   solo el proyecto y se conserva el resto («/Viejo/Informes/Juan» → «/Nuevo/Informes/Juan»);
     * - sin carpeta guardada pero ya subido ([before]: tiene huella): se subió antes de la etapa 2, en la carpeta de antes;
     * - nuevo: «/<proyecto>/Informes/<ingeniero>».
     */
    fun reportFolder(project: String, member: String, saved: String?, before: Boolean): String {
        val rest = saved?.let { inside(it) }
        return when {
            rest != null -> "/$project/$rest"
            before -> oldFolder(project, member)
            else -> folder(project, REPORTS, member)
        }
    }

    /**
     * Lo que va después del proyecto en una carpeta guardada («Informes/Juan» o «Juan»), solo si cada parte es un nombre que la
     * app pudo haber escrito (sin «..», «.», vacíos ni «\»); si no, nulo. Así nada guardado puede sacar un archivo del proyecto.
     */
    private fun inside(path: String): String? {
        val parts = path.split('/')
        if (parts.size !in 3..4 || parts[0].isNotEmpty() || parts[1].isBlank()) return null
        val rest = parts.drop(2)
        if (rest.any { it.isEmpty() || Fmt.safeFileName(it, "") != it }) return null
        return rest.joinToString("/")
    }

    /**
     * Nombre (sin extensión) de los archivos de una revisión emitida: «JP-003 - Andén norte - Rev 1». Lo que no cabe se corta del
     * título, nunca la revisión.
     */
    fun planName(number: String, title: String, rev: Int): String {
        val head = Fmt.safeFileName(listOf(number, title).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" - "), "")
            .take(64).trimEnd('.', ' ', '-').ifEmpty { "Plano" }
        return "$head - Rev $rev"
    }

    /** El video en Videos/<ingeniero>, con el nombre que tiene en el teléfono (DCIM). */
    fun videoPath(project: String, member: String, name: String): String {
        val n = Fmt.safeFileName(name, "video.mp4").let { if (it.endsWith(".mp4", true)) it else "$it.mp4" }
        return folder(project, VIDEOS, member) + "/" + n
    }

    /** Mensaje de estado tras sincronizar (solo informes, como antes de la etapa 2). */
    fun message(uploaded: Int, created: Int, orphans: List<String>, unlinked: List<String>): String =
        message(Summary(reports = uploaded, created = created, orphans = orphans, unlinked = unlinked))

    /**
     * Lo que dejó una sincronización: lo subido, los proyectos traídos, lo que no se sube y por qué. [videoWifi]: videos que esperan
     * Wi‑Fi; [videoHalf]: videos a medias (siguen en la próxima); [plansLoose] y [videosLoose]: sin proyecto; [unreadable]: videos
     * que el teléfono no deja leer.
     */
    data class Summary(val reports: Int = 0, val plans: Int = 0, val videos: Int = 0, val created: Int = 0,
                       val orphans: List<String> = emptyList(), val unlinked: List<String> = emptyList(),
                       val videoWifi: Int = 0, val videoHalf: Int = 0, val plansLoose: Int = 0, val videosLoose: Int = 0,
                       val unreadable: Int = 0)

    private fun n(k: Int, one: String, many: String) = if (k == 1) "1 $one" else "$k $many"

    /** El aviso para el usuario: qué se subió, qué falta y por qué. Sin planos ni videos dice lo mismo que antes. */
    fun message(s: Summary): String {
        val sent = listOfNotNull(
            if (s.reports > 0) n(s.reports, "informe", "informes") else null,
            if (s.plans > 0) n(s.plans, "plano", "planos") else null,
            if (s.videos > 0) n(s.videos, "video", "videos") else null)
        val total = s.reports + s.plans + s.videos
        val parts = mutableListOf<String>()
        when {
            sent.isNotEmpty() -> parts += (if (total == 1) "Se subió " else "Se subieron ") +
                if (sent.size == 1) sent[0] else sent.dropLast(1).joinToString(", ") + " y " + sent.last()
            s.videoWifi + s.videoHalf == 0 -> parts += "Todo al día"
        }
        if (s.created > 0) parts += n(s.created, "proyecto nuevo traído de Dropbox", "proyectos nuevos traídos de Dropbox")
        if (s.videoWifi > 0) parts += n(s.videoWifi, "video espera", "videos esperan") + " Wi‑Fi («Solo con Wi‑Fi» está activo)"
        if (s.videoHalf > 0) parts += n(s.videoHalf, "video a medias: sigue", "videos a medias: siguen") + " en la próxima sincronización"
        if (s.orphans.isNotEmpty()) parts += "Sin carpeta en Dropbox (se renombró o borró): " + s.orphans.joinToString(", ") + ". Vincúlalos de nuevo"
        if (s.unlinked.isNotEmpty()) parts += "No se suben por no tener carpeta en Dropbox: " + s.unlinked.joinToString(", ")
        if (s.plansLoose > 0) parts += n(s.plansLoose, "plano emitido sin proyecto: no se sube", "planos emitidos sin proyecto: no se suben")
        if (s.videosLoose > 0) parts += n(s.videosLoose, "video sin proyecto: no se sube", "videos sin proyecto: no se suben")
        if (s.unreadable > 0) parts += n(s.unreadable, "video no se pudo leer en el teléfono", "videos no se pudieron leer en el teléfono")
        return parts.joinToString(" · ")
    }

    // ---------- código del equipo ----------

    /** Lo que trae el código del equipo. [dir]: enlace compartido del directorio («d», opcional: los códigos viejos no lo traen). */
    data class Code(val appKey: String, val refresh: String, val team: String, val dir: String = "")

    /** Código para compartir: «AVC1:» + JSON {k, r, t[, d]} en base64 URL sin relleno. */
    fun code(appKey: String, refresh: String, team: String, dir: String = ""): String {
        val j = JSONObject().put("k", appKey).put("r", refresh).put("t", team)
        if (dir.isNotBlank()) j.put("d", dir.trim())
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(j.toString().toByteArray(Charsets.UTF_8))
    }

    /**
     * Nulo si el código está mal copiado. Se lee desde «AVC1:», así sirve pegar el mensaje completo de «Enviar código».
     * Tolera espacios y saltos de línea dentro del código (WhatsApp los mete) o texto después de él.
     */
    fun read(code: String): Code? {
        val i = code.indexOf(PREFIX)
        if (i < 0) return null
        val s = code.substring(i + PREFIX.length)
        val b64 = { c: Char -> c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' || c == '=' }
        return decode(s.filterNot { it.isWhitespace() }.takeWhile(b64)) ?: decode(s.trimStart().takeWhile(b64))
    }

    private fun decode(b64: String): Code? = try {
        val j = JSONObject(String(Base64.getUrlDecoder().decode(b64), Charsets.UTF_8))
        val k = j.getString("k"); val r = j.getString("r")
        require(k.matches(Regex("[A-Za-z0-9]{5,40}")) && r.length >= 20 && r.none { it.isWhitespace() })
        Code(k, r, j.optString("t").trim(), j.optString("d").trim())
    } catch (e: Exception) { null }

    /**
     * ¿El código nuevo es de otra app de Dropbox que la del equipo (revisión de seguridad 2, F9)? Al cambiar el código, el
     * administrador conserva su App key; uno con otra App key subiría todo a la carpeta de otra persona: se pregunta antes.
     * Sin App key guardada (no debería pasar) no se pregunta.
     */
    fun otherAccount(oldAppKey: String, newAppKey: String): Boolean = oldAppKey.isNotBlank() && newAppKey.trim() != oldAppKey.trim()

    /** (appKey, refresh, equipo) o nulo si el código está mal copiado. */
    fun parse(code: String): Triple<String, String, String>? = read(code)?.let { Triple(it.appKey, it.refresh, it.team) }

    /** Dropbox exige que el encabezado JSON sea ASCII: tildes, eñes y emojis van como \uXXXX. */
    fun asciiJson(s: String) = buildString {
        for (ch in s) if (ch.code in 0x20..0x7E) append(ch) else append(String.format(Locale.ROOT, "\\u%04x", ch.code))
    }
}
