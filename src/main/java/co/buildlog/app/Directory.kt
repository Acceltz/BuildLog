package co.buildlog.app

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Lector de CSV como los guarda Excel: separado por «;» o «,», con comillas, con o sin BOM. */
object Csv {
    /** [line]: línea del archivo donde empieza la fila (para los mensajes de error). */
    class Row(val line: Int, val cells: List<String>)

    /** Excel guarda «CSV UTF-8» o, en el CSV corriente, Windows-1252: si no es UTF-8 válido se lee como Windows-1252. */
    fun decode(b: ByteArray): String = if (b.size > 1 && (b[0].toInt() and b[1].toInt() and 0xFE) == 0xFE && b[0] != b[1]) String(b, Charsets.UTF_16) // «Texto Unicode» de Excel
    else try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(b)).toString()
    } catch (e: CharacterCodingException) { String(b, charset("windows-1252")) }

    /** Filas con algo escrito. El separador es [by] o, si no se dice, el que más aparece en la primera línea. */
    fun parse(text: String, by: Char? = null): List<Row> {
        val t = text.removePrefix("\uFEFF")
        val first = t.lineSequence().firstOrNull { it.isNotBlank() } ?: return emptyList()
        val sep = by ?: if (first.count { it == ';' } >= first.count { it == ',' }) ';' else ','
        val rows = ArrayList<Row>()
        var cells = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var line = 1
        var start = 1
        fun endRow() {
            cells.add(cur.toString().trim()); cur.setLength(0)
            if (cells.any { it.isNotEmpty() }) rows.add(Row(start, cells))
            cells = ArrayList()
        }
        var i = 0
        while (i < t.length) {
            val ch = t[i]
            when {
                quoted -> when {
                    ch == '"' && i + 1 < t.length && t[i + 1] == '"' -> { cur.append('"'); i++ }
                    ch == '"' -> quoted = false
                    else -> { if (ch == '\n') line++; cur.append(ch) }
                }
                ch == '"' && cur.isBlank() -> { cur.setLength(0); quoted = true }
                ch == sep -> { cells.add(cur.toString().trim()); cur.setLength(0) }
                ch == '\n' -> { endRow(); line++; start = line }
                ch != '\r' -> cur.append(ch)
            }
            i++
        }
        endRow()
        // Excel a veces pone «sep=;» en la primera línea.
        return if (rows.firstOrNull()?.cells?.firstOrNull()?.startsWith("sep=") == true) rows.drop(1) else rows
    }

    /** Tabla con encabezados: se comparan sin tildes ni mayúsculas («Cédula» = «cedula»). */
    class Table(text: String) {
        private val all = parse(text)
        val header = all.firstOrNull()?.cells?.map { TeamRules.norm(it) } ?: emptyList()
        val rows = all.drop(1)
        fun get(r: Row, col: String) = r.cells.getOrElse(header.indexOf(col)) { "" }
    }
}

/**
 * Directorio del equipo: personas (cédula, nombre, cargo, rol, proyectos, empresa), proyectos con sus datos y roles
 * (qué componentes ve cada rol). El administrador lo arma con tres CSV y sube UN archivo cifrado, `directorio.bld`.
 *
 * Privacidad: lo de cada persona va cifrado (AES-GCM) con una llave que sale de la llave del equipo + su cédula, y se
 * busca por HMAC(llave del equipo, cédula). Sin el código del equipo y una cédula que esté en la lista no se lee nada,
 * ni siquiera cuántos proyectos hay. Todo es Kotlin/Java puro: se prueba en el PC (src/test/DirectoryTest.kt).
 */
object Directory {
    const val FILE = "directorio.bld"
    /** Primera línea del archivo. Otra versión = archivo no compatible: se ignora y se sigue con el último bueno. */
    private const val MAGIC = "BLD1\n"
    const val MAX_BYTES = 5 * 1024 * 1024
    private val COMPANIES = listOf("Contratista", "Interventoría", "Entidad")

    data class Project(val name: String, val contrato: String = "", val objeto: String = "", val contratista: String = "",
                       val interventoria: String = "", val entidad: String = "", val ubicacion: String = "")
    /** [components] nulo = TODOS. [template]: clave de la plantilla preferida ("" = ninguna). */
    data class Role(val name: String, val components: List<String>?, val template: String = "")
    /** [projects] nulo = TODOS. */
    data class Member(val cedula: String, val name: String, val cargo: String, val rol: String, val projects: List<String>?, val empresa: String)
    /** Los tres CSV ya leídos. Con [errors] no se puede armar el directorio. */
    class Source(val people: List<Member>, val projects: List<Project>, val roles: List<Role>, val errors: List<String>)

    /** Lo que se descifra con una cédula válida. [components] nulo = todos; [allProjects] = también los que no están en la lista. */
    data class Person(val name: String, val cargo: String, val rol: String, val empresa: String, val allProjects: Boolean,
                      val projects: List<Project>, val components: List<String>?, val template: String)

    // ---------- los tres CSV ----------

    /** Cuál de los tres archivos es, por sus encabezados: "personas", "proyectos", "roles" o nulo. */
    fun kind(text: String): String? = Csv.Table(text).header.let {
        when {
            "cedula" in it -> "personas"
            "componentes" in it -> "roles"
            "proyecto" in it -> "proyectos"
            else -> null
        }
    }

    private fun all(s: String) = TeamRules.norm(s).let { it == "todos" || it == "todas" }
    private fun list(s: String) = s.split('|').map { it.trim() }.filter { it.isNotEmpty() }

    /** Clave del componente escrita como clave («PMT») o como nombre corto («Tránsito», «Lluvias»); nulo si no existe. */
    fun componentKey(s: String): String? = TeamRules.norm(s).let { n ->
        Components.all.firstOrNull { TeamRules.norm(it.key) == n || TeamRules.norm(it.short) == n }?.key
    }

    /** Lee y revisa los tres CSV. Cada error dice el archivo y la línea. */
    fun read(personas: String, proyectos: String, roles: String): Source {
        val errors = ArrayList<String>()
        fun table(file: String, text: String, vararg need: String): Csv.Table {
            val t = Csv.Table(text)
            if (t.header.isEmpty()) errors += "$file: está vacío"
            else need.filter { it !in t.header }.forEach { errors += "$file: falta la columna «$it» en la primera fila" }
            return t
        }
        /** Registra los repetidos de una columna que debe ser única. */
        fun unique(file: String, what: String, seen: HashMap<String, Int>, key: String, line: Int): Boolean {
            val before = seen.put(key, line) ?: return true
            errors += "$file, línea $line: $what repetido (ya está en la línea $before)"
            return false
        }

        val rt = table("roles.csv", roles, "rol", "componentes")
        val roleList = ArrayList<Role>()
        val seenRoles = HashMap<String, Int>()
        for (r in rt.rows) {
            val at = "roles.csv, línea ${r.line}"
            val name = rt.get(r, "rol")
            if (name.isEmpty()) { errors += "$at: falta el rol"; continue }
            if (!unique("roles.csv", "rol «$name»", seenRoles, TeamRules.norm(name), r.line)) continue
            val raw = rt.get(r, "componentes")
            val comps = if (all(raw)) null else list(raw).mapNotNull { c ->
                componentKey(c) ?: null.also { errors += "$at: el componente «$c» no existe. Valen: ${Components.all.joinToString(", ") { it.key }} o TODOS" }
            }.distinct()
            if (comps != null && list(raw).isEmpty()) errors += "$at: faltan los componentes del rol «$name» (o TODOS)"
            val tplRaw = rt.get(r, "plantilla")
            val tpl = if (tplRaw.isEmpty()) "" else componentKey(tplRaw) ?: "".also { errors += "$at: la plantilla «$tplRaw» no existe (es la clave de un componente)" }
            if (tpl.isNotEmpty() && comps != null && tpl !in comps) errors += "$at: la plantilla «$tplRaw» no está entre los componentes del rol"
            roleList += Role(name, comps, tpl)
        }

        val pt = table("proyectos.csv", proyectos, "proyecto")
        val projectList = ArrayList<Project>()
        val seenProjects = HashMap<String, Int>()
        for (r in pt.rows) {
            val name = pt.get(r, "proyecto")
            if (name.isEmpty()) { errors += "proyectos.csv, línea ${r.line}: falta el nombre del proyecto"; continue }
            if ('/' in name || '\\' in name) { errors += "proyectos.csv, línea ${r.line}: el nombre «$name» no puede llevar «/» (debe ser igual al de la carpeta de Dropbox)"; continue }
            if (!unique("proyectos.csv", "proyecto «$name»", seenProjects, TeamRules.norm(name), r.line)) continue
            projectList += Project(name, pt.get(r, "contrato"), pt.get(r, "objeto"), pt.get(r, "contratista"),
                pt.get(r, "interventoria"), pt.get(r, "entidad"), pt.get(r, "ubicacion"))
        }

        val et = table("personas.csv", personas, "cedula", "nombre", "rol", "proyectos")
        val people = ArrayList<Member>()
        val seenPeople = HashMap<String, Int>()
        for (r in et.rows) {
            val at = "personas.csv, línea ${r.line}"
            val raw = et.get(r, "cedula")
            val ced = raw.filterNot { it == '.' || it == ',' || it == ' ' || it == ' ' || it == '\'' }
            if (ced.length !in 5..12 || !ced.all { it in '0'..'9' }) {
                errors += "$at: la cédula «$raw» no es un número válido (en Excel, deja la columna como texto)"; continue
            }
            if (!unique("personas.csv", "cédula $ced", seenPeople, ced, r.line)) continue
            val name = et.get(r, "nombre")
            if (name.isEmpty()) errors += "$at: falta el nombre"
            val rol = et.get(r, "rol")
            if (TeamRules.norm(rol) !in seenRoles) errors += "$at: el rol «$rol» no está en roles.csv"
            val prRaw = et.get(r, "proyectos")
            val prs = if (all(prRaw)) null else list(prRaw)
            if (prs != null && prs.isEmpty()) errors += "$at: faltan los proyectos (o TODOS)"
            prs?.filter { TeamRules.norm(it) !in seenProjects }?.forEach { errors += "$at: el proyecto «$it» no está en proyectos.csv" }
            val emp = et.get(r, "empresa")
            val empresa = if (emp.isEmpty()) "" else COMPANIES.firstOrNull { TeamRules.norm(it) == TeamRules.norm(emp) }
                ?: "".also { errors += "$at: empresa «$emp» no vale. Valen: ${COMPANIES.joinToString(", ")}" }
            people += Member(ced, name, et.get(r, "cargo"), rol, prs, empresa)
        }
        if (errors.isEmpty() && people.isEmpty()) errors += "personas.csv: no tiene personas"
        return Source(people, projectList, roleList, errors)
    }

    // ---------- llaves ----------

    private fun hmac(key: ByteArray, vararg data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); data.forEach { update(it) }; doFinal() }

    /** HKDF-SHA256 (RFC 5869) con sal de ceros y un solo bloque de salida (32 bytes). */
    private fun hkdf(ikm: ByteArray, info: String) = hmac(hmac(ByteArray(32), ikm), info.toByteArray(), byteArrayOf(1))

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Llave del equipo: sale del token del código del equipo. Si el administrador cambia el código, hay que volver a subir el directorio. */
    fun teamKey(refresh: String): ByteArray = hkdf(refresh.toByteArray(), "BuildLog directorio v1")

    /** La cédula como se compara: solo los dígitos («1.000.000.001» = «1000000001»). */
    fun cedula(s: String) = s.filter { it in '0'..'9' }

    // shortcut: una cédula tiene pocos dígitos; quien tenga el código del equipo Y el archivo puede probarlas todas.
    // Si el directorio va a llevar datos más delicados, cambiar a una clave por persona entregada por el administrador.
    private fun id(key: ByteArray, cedula: String) = hex(hmac(key, cedula.toByteArray()))
    private fun personKey(key: ByteArray, cedula: String) = SecretKeySpec(hkdf(key + cedula.toByteArray(), "persona"), "AES")
    /** Dice con qué llave de equipo se hizo el archivo, sin revelar nada de las personas. */
    private fun check(key: ByteArray) = hex(hmac(key, "comprobacion".toByteArray()))

    // ---------- archivo ----------

    private fun json(p: Project) = JSONObject().put("n", p.name).put("c", p.contrato).put("o", p.objeto).put("k", p.contratista)
        .put("i", p.interventoria).put("e", p.entidad).put("u", p.ubicacion)

    /** Arma `directorio.bld`. [src] no puede traer errores. */
    fun build(src: Source, key: ByteArray, now: Long, rnd: SecureRandom = SecureRandom()): ByteArray {
        require(src.errors.isEmpty()) { src.errors.first() }
        val roles = src.roles.associateBy { TeamRules.norm(it.name) }
        val projects = src.projects.associateBy { TeamRules.norm(it.name) }
        val people = JSONObject()
        for (m in src.people) {
            val role = roles.getValue(TeamRules.norm(m.rol))
            val mine = m.projects?.map { projects.getValue(TeamRules.norm(it)) } ?: src.projects
            val j = JSONObject().put("n", m.name).put("c", m.cargo).put("r", role.name).put("e", m.empresa)
                .put("all", m.projects == null).put("p", JSONArray(mine.map(::json))).put("t", role.template)
            if (role.components != null) j.put("k", JSONArray(role.components))
            val pid = id(key, m.cedula)
            val iv = ByteArray(12).also(rnd::nextBytes)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, personKey(key, m.cedula), GCMParameterSpec(128, iv)); updateAAD(pid.toByteArray())
            }
            people.put(pid, Base64.getEncoder().encodeToString(iv + c.doFinal(j.toString().toByteArray())))
        }
        return (MAGIC + JSONObject().put("v", 1).put("c", check(key)).put("at", now).put("p", people)).toByteArray()
    }

    /** Datos a la vista del archivo: cuándo se hizo y cuántas personas trae. */
    class Info(val at: Long, val count: Int, internal val check: String, internal val people: JSONObject)

    /** Nulo si el archivo no es un directorio compatible (otra cosa, otra versión, dañado o demasiado grande). */
    fun info(bytes: ByteArray): Info? = try {
        require(bytes.size <= MAX_BYTES)
        val s = String(bytes, Charsets.UTF_8)
        require(s.startsWith(MAGIC))
        val j = JSONObject(s.substring(MAGIC.length))
        require(j.getInt("v") == 1)
        val p = j.getJSONObject("p")
        Info(j.optLong("at"), p.length(), j.getString("c"), p)
    } catch (e: Exception) { null }

    /** El archivo es compatible y se hizo con esta llave de equipo (el código actual). */
    fun matches(bytes: ByteArray, key: ByteArray) = info(bytes)?.check == check(key)

    /** Los datos de la persona de esa cédula, o nulo si no está en el directorio (o el archivo no es de este equipo). */
    fun open(bytes: ByteArray, key: ByteArray, cedula: String): Person? = try {
        val ced = cedula(cedula)
        val pid = id(key, ced)
        val b = Base64.getDecoder().decode(info(bytes)!!.people.getString(pid))
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, personKey(key, ced), GCMParameterSpec(128, b, 0, 12)); updateAAD(pid.toByteArray())
        }
        val j = JSONObject(String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8))
        val ps = j.getJSONArray("p")
        val ks = j.optJSONArray("k")
        Person(j.getString("n"), j.optString("c"), j.optString("r"), j.optString("e"), j.optBoolean("all"),
            (0 until ps.length()).map { ps.getJSONObject(it).let { o ->
                Project(o.getString("n"), o.optString("c"), o.optString("o"), o.optString("k"), o.optString("i"), o.optString("e"), o.optString("u"))
            } },
            ks?.let { a -> (0 until a.length()).map { a.getString(it) } }, j.optString("t"))
    } catch (e: Exception) { null }

    // ---------- qué ve cada persona ----------

    /** Componentes que ve la persona: todos sin directorio, sin identidad o con rol TODOS. */
    fun components(p: Person?): List<Components.Component> =
        if (p?.components == null) Components.all else Components.all.filter { it.key in p.components }

    /** De las carpetas de Dropbox, las de los proyectos de la persona (todas sin directorio o con TODOS). Se compara sin tildes ni mayúsculas. */
    fun projects(p: Person?, folders: List<String>): List<String> {
        if (p == null || p.allProjects) return folders
        val mine = p.projects.map { TeamRules.norm(it.name) }.toSet()
        return folders.filter { TeamRules.norm(it) in mine }
    }

    /** Mientras el directorio no llega (código nuevo o recién unido): solo las carpetas que este teléfono ya tenía ([linked]), no las de toda la empresa. */
    fun waiting(folders: List<String>, linked: Collection<String>): List<String> = linked.map { TeamRules.norm(it) }.toSet().let { l -> folders.filter { TeamRules.norm(it) in l } }

    /** Dirección para descargar el archivo de un enlace compartido de Dropbox (con dl=1), o nulo si no es un enlace https de dropbox.com. */
    fun downloadUrl(link: String): String? = try {
        val u = java.net.URI(link.trim())
        val host = u.host.lowercase()
        require(u.scheme == "https" && u.userInfo == null && u.port == -1 && (host == "dropbox.com" || host.endsWith(".dropbox.com")))
        val q = (u.rawQuery ?: "").split('&').filter { it.isNotEmpty() && !it.startsWith("dl=") } + "dl=1"
        "https://" + host + u.rawPath + "?" + q.joinToString("&")
    } catch (e: Exception) { null }
}
