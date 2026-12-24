package co.buildlog.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * El directorio del equipo en este teléfono: el archivo `directorio.bld` tal como se descargó (cifrado) y quién eres
 * (la cédula, cifrada con [Secret]). Nada de esto viaja en la copia de seguridad de la app ni en la de Android.
 * Los ingenieros lo descargan del enlace compartido que trae el código del equipo, sin token: el código sigue sin poder leer Dropbox.
 */
object DirectoryStore {
    private fun p(c: Context) = c.getSharedPreferences("directorio", Context.MODE_PRIVATE)
    private fun file(c: Context) = File(c.filesDir, Directory.FILE)

    /** Cambia cuando cambia el directorio, la identidad o el equipo: las pantallas se vuelven a calcular. */
    var version by mutableIntStateOf(0)
        private set
    /** «Probar con datos de ejemplo»: la persona de ejemplo con la que se mira la app. Solo en memoria y solo cambia lo que se ve. */
    var demo by mutableStateOf<Directory.Person?>(null)

    private class State(val gated: Boolean, val person: Directory.Person?, val waiting: Boolean = false)
    @Volatile private var memo: State? = null

    @Synchronized fun changed() { memo = null; version++ }

    private fun bytes(c: Context): ByteArray? = file(c).takeIf { it.exists() }?.readBytes()

    @Synchronized private fun state(c: Context): State = memo ?: run {
        val none = State(false, null)
        val t = TeamStore.load(c) ?: return@run none
        val alone = State(false, null, waiting = t.dir.isNotBlank() && !t.admin)
        val b = bytes(c) ?: return@run alone
        val key = Directory.teamKey(t.refresh)
        if (!Directory.matches(b, key)) return@run alone // de otro código o no compatible: como si no hubiera directorio
        val person = p(c).getString("id", null)?.let { Secret.decrypt(it) }?.let { Directory.open(b, key, it) }
        State(person == null && !t.admin, person)
    }.also { memo = it }

    /** La persona identificada en este teléfono (nulo: sin directorio o sin identificar). */
    fun person(c: Context): Directory.Person? = state(c).person

    /** Hay directorio y falta decir quién eres: se pide la cédula y no se sube nada. El teléfono del administrador no la pide. */
    fun gated(c: Context): Boolean = state(c).gated
    /** El código trae directorio y aún no ha llegado. Recordado: el Inicio lo pregunta seguido, y leer el equipo lo descifra cada vez (0.33.2). */
    fun waiting(c: Context): Boolean = state(c).waiting

    /** Busca la cédula en el directorio guardado, sin recordarla todavía. */
    fun lookup(c: Context, cedula: String): Directory.Person? {
        val t = TeamStore.load(c) ?: return null
        return Directory.open(bytes(c) ?: return null, Directory.teamKey(t.refresh), cedula)
    }

    /** Recuerda la cédula (cifrada), pone el nombre de la persona como nombre en el equipo si faltaba y sincroniza. */
    fun confirm(c: Context, cedula: String) {
        p(c).edit().putString("id", Secret.encrypt(Directory.cedula(cedula))).commit()
        changed()
        val t = TeamStore.load(c) ?: return
        val me = person(c) ?: return
        if (t.member.isBlank()) TeamStore.save(c, t.copy(member = me.name))
        Sync.schedule(c)
        Sync.now(c)
    }

    /** «No soy yo»: olvida la cédula; se vuelve a pedir. */
    fun forget(c: Context) { p(c).edit().clear().commit(); changed() }

    /** Al salir del equipo. */
    fun clear(c: Context) { file(c).delete(); demo = null; forget(c) }

    private fun store(c: Context, b: ByteArray) {
        val tmp = File(c.filesDir, Directory.FILE + ".tmp")
        tmp.writeBytes(b)
        if (!tmp.renameTo(file(c))) { file(c).delete(); if (!tmp.renameTo(file(c))) throw IOException("No se pudo guardar el directorio") }
        changed()
    }

    /** Lee como mucho [max] bytes; más que eso es un error (no se carga en memoria un archivo cualquiera). */
    fun read(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("el archivo pesa más de ${max / 1024} KB")
        }
        return out.toByteArray()
    }

    /**
     * Descarga el directorio del enlace compartido (HTTPS, sin token) y lo guarda si es compatible y de este código de equipo.
     * Si no, se conserva el último bueno. Devuelve el mensaje para el usuario. No llamar en el hilo de la pantalla.
     */
    fun download(c: Context): String {
        val t = TeamStore.load(c) ?: return "Este teléfono no está en un equipo"
        if (t.dir.isBlank()) return "El código de este equipo no trae directorio"
        val url = Directory.downloadUrl(t.dir) ?: return "El enlace del directorio no es un enlace de Dropbox (https://www.dropbox.com/…)"
        val b = try {
            val h = URL(url).openConnection() as HttpURLConnection
            h.connectTimeout = 20000
            h.readTimeout = 30000
            try {
                if (h.responseCode !in 200..299) throw IOException("Dropbox respondió ${h.responseCode}")
                h.inputStream.use { read(it, Directory.MAX_BYTES) }
            } finally { h.disconnect() }
        } catch (e: IOException) { return "No se pudo descargar el directorio: ${e.message}" }
        val info = Directory.info(b) ?: return "El archivo del enlace no es un directorio compatible con esta versión; se conserva el anterior"
        if (!Directory.matches(b, Directory.teamKey(t.refresh)))
            return "El directorio del enlace se hizo con otro código de equipo; se conserva el anterior. El administrador debe subirlo de nuevo"
        if (bytes(c)?.contentEquals(b) != true) store(c, b)
        return "Directorio al día (del ${Fmt.short(info.at)}, ${info.count} personas)"
    }

    /** Al abrir la app y al cambiar de código: busca el directorio en segundo plano; sin conexión no pasa nada. */
    fun refresh(c: Context) {
        val app = c.applicationContext
        thread(name = "directorio") { runCatching { download(app) } }
    }

    /** Solo el administrador: arma el directorio, lo sube a la raíz de la carpeta del equipo (reemplaza el anterior) y lo guarda aquí. */
    fun publish(c: Context, t: TeamConfig, src: Directory.Source) {
        val b = Directory.build(src, Directory.teamKey(t.refresh), System.currentTimeMillis())
        if (b.size > Directory.MAX_BYTES) throw IOException("El directorio pesa más de 5 MB")
        val tmp = File(c.cacheDir, Directory.FILE).apply { writeBytes(b) }
        try { Dropbox.upload(Dropbox.accessToken(t), "/" + Directory.FILE, tmp, overwrite = true) } finally { tmp.delete() }
        store(c, b)
    }

    /** Estado del directorio para el administrador. */
    fun status(c: Context, t: TeamConfig): String {
        val b = bytes(c)
        val info = b?.let { Directory.info(it) } ?: return "Aún no hay un directorio subido desde este teléfono."
        return if (Directory.matches(b, Directory.teamKey(t.refresh))) "Directorio del ${Fmt.short(info.at)}: ${info.count} personas."
        else "El directorio guardado se hizo con un código anterior: súbelo de nuevo para que sirva con el código actual."
    }

    /** Personas del directorio de ejemplo (assets/directorio-ejemplo), armado y descifrado como uno real: (cédula, persona). */
    fun example(c: Context): List<Pair<String, Directory.Person>> {
        fun a(n: String) = c.assets.open("directorio-ejemplo/$n").use { Csv.decode(it.readBytes()) }
        val src = Directory.read(a("personas.csv"), a("proyectos.csv"), a("roles.csv"))
        val key = Directory.teamKey("ejemplo")
        val b = Directory.build(src, key, 0)
        return src.people.mapNotNull { m -> Directory.open(b, key, m.cedula)?.let { m.cedula to it } }
    }
}

/**
 * Acceso por rol: qué componentes, plantillas y proyectos ve quien usa este teléfono.
 * Sin directorio, sin identidad o con rol TODOS se ve todo.
 */
object Access {
    private fun person(c: Context) = DirectoryStore.demo ?: DirectoryStore.person(c)

    fun components(c: Context): List<Components.Component> = Directory.components(person(c))

    /** Plantillas de informe: las de sus componentes y las propias del usuario. */
    fun templates(c: Context): List<ReportTemplates.Template> =
        components(c).map { it.key }.let { ok -> ReportTemplates.all(c).filter { it.user || it.key in ok } }

    /** Plantilla preferida del rol, para proponerla en «Nuevo informe» ("" = en blanco). */
    fun template(c: Context): String = person(c)?.template ?: ""

    /** De las carpetas de Dropbox, las que le tocan: ninguna mientras falte identificarse. La prueba con datos de ejemplo no cuenta aquí. */
    fun projects(c: Context, folders: List<String>): List<String> =
        when {
            DirectoryStore.gated(c) -> emptyList()
            DirectoryStore.waiting(c) -> Directory.waiting(folders, Projects.links(c).values)
            else -> Directory.projects(DirectoryStore.person(c), folders)
        }
}
