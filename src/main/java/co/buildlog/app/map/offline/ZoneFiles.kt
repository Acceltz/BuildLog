package co.buildlog.app.map.offline

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Respuesta del servidor a «dame el archivo desde el byte N»: 206 (desde ahí), 200 (todo, desde el principio) u otro. */
class Fetch(val code: Int, val body: InputStream)

/** Cómo terminó una descarga. */
sealed interface Outcome {
    data object Ok : Outcome
    /** Se canceló: lo bajado queda para seguir después. */
    data object Cancelled : Outcome
    data class Failed(val why: String) : Outcome
}

/** Una zona descargada: su ficha (la del catálogo cuando se bajó) y su archivo. */
data class Installed(val zone: Zone, val file: File, val installedAt: Long)

/**
 * Las zonas en el teléfono, en [dir] (filesDir/mapas). Por zona:
 * - `<id>-<sha12>.pmtiles`: el paquete (el nombre cambia con cada versión, así MapLibre nunca usa lo guardado de la vieja);
 * - `zona-<id>.json`: su ficha. Una zona está instalada solo si están las dos cosas;
 * - `<id>-<sha12>.pmtiles.part`: lo bajado de una descarga sin terminar (nunca se usa como mapa; sirve para seguir).
 * El paquete pasa a su nombre final solo después de comprobar su SHA-256, y la ficha se escribe aparte y se mueve de un
 * golpe: si la app se cierra a mitad, no queda una zona a medias, y [cleanup] quita lo que sobre.
 */
class ZoneFiles(val dir: File) {
    private fun meta(id: String) = File(dir, "zona-$id.json")
    private fun tag(z: Zone) = z.id + "-" + z.sha256.take(12)
    private fun part(z: Zone) = File(dir, tag(z) + ".pmtiles.part")
    private fun final(z: Zone) = File(dir, tag(z) + ".pmtiles")

    fun installed(): List<Installed> = dir.listFiles { f -> f.name.startsWith("zona-") && f.name.endsWith(".json") }.orEmpty()
        .mapNotNull { read(it) }.sortedBy { it.zone.name.lowercase() }

    private fun read(f: File): Installed? = runCatching {
        val o = JSONObject(f.readText())
        val z = Zones.fromJson(o, o.getString("url")) ?: return null
        val name = o.getString("archivo")
        val file = File(dir, name)
        if (name.contains('/') || name.contains('\\') || !file.isFile || "zona-${z.id}.json" != f.name) null
        else Installed(z, file, o.optLong("instalada"))
    }.getOrNull()

    /** Descargas sin terminar: id de la zona → bytes bajados. */
    fun partial(): Map<String, Long> = dir.listFiles { f -> PART.matches(f.name) }.orEmpty()
        .associate { PART.matchEntire(it.name)!!.groupValues[1] to it.length() }

    /** Bytes ya bajados de esta versión de [z] (0 si no hay). */
    fun partialOf(z: Zone): Long = part(z).length()

    /** Lo que ocupan las zonas y las descargas sin terminar. */
    fun bytes(): Long = dir.listFiles { f -> f.name.endsWith(".pmtiles") || f.name.endsWith(".part") }.orEmpty().sumOf { it.length() }

    /**
     * Baja [z] y la deja instalada (reemplaza la versión anterior). Sigue donde quedó una descarga anterior de la misma versión
     * (pide «desde el byte N»). Si la señal se cae, vuelve a intentar mientras siga avanzando y se rinde tras 3 intentos
     * seguidos sin avanzar (lo bajado queda para la próxima). [open] conecta con el servidor; [progress] recibe los bytes
     * que van; [wait] es la pausa entre intentos.
     */
    fun install(z: Zone, open: (String, Long) -> Fetch, progress: (Long) -> Unit = {}, cancelled: () -> Boolean = { false },
                wait: () -> Unit = {}): Outcome {
        dir.mkdirs()
        val part = part(z)
        // Pedazos de otra versión de la misma zona: ya no sirven.
        dir.listFiles { f -> PART.matchEntire(f.name)?.groupValues?.get(1) == z.id && f.name != part.name }.orEmpty().forEach { it.delete() }
        if (installed().any { it.zone.id == z.id && it.zone.sha256 == z.sha256 }) return Outcome.Ok
        var stuck = 0
        while (part.length() < z.bytes) {
            if (cancelled()) return Outcome.Cancelled
            val before = part.length()
            if (dir.usableSpace in 1 until z.bytes - before + SPARE) return Outcome.Failed("No hay espacio en el teléfono para esta zona.")
            try {
                val r = open(z.url, before)
                val append = when {
                    r.code == 206 && before > 0 -> true
                    r.code == 200 || r.code == 206 -> false
                    r.code == 416 -> { r.body.close(); part.delete(); throw IOException("rango") }
                    else -> { r.body.close(); if (part.length() == 0L) part.delete()
                        if (r.code >= 500) throw IOException("servidor ${r.code}") else return Outcome.Failed("El servidor respondió ${r.code}: la zona no está disponible.") }
                }
                var done = if (append) before else 0L
                r.body.use { inp -> FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > z.bytes) { out.close(); part.delete(); return Outcome.Failed("El archivo es más grande de lo anunciado: no se guardó.") }
                        out.write(buf, 0, n)
                        progress(done)
                        if (cancelled()) return Outcome.Cancelled
                    }
                } }
            } catch (e: IOException) {
                // Se cortó: se sigue en la siguiente vuelta, desde lo que quedó guardado.
            }
            if (part.length() > before) stuck = 0
            else if (++stuck >= TRIES) return Outcome.Failed("La descarga se cortó. Vuelve a intentarlo: seguirá donde quedó.")
            if (part.length() < z.bytes) wait()
        }
        if (sha256(part) != z.sha256) {
            part.delete()
            return Outcome.Failed("El archivo llegó dañado (su SHA-256 no coincide) y se borró. Vuelve a intentarlo.")
        }
        val old = installed().firstOrNull { it.zone.id == z.id }?.file
        val fin = final(z)
        move(part, fin)
        val tmp = File(dir, meta(z.id).name + ".tmp")
        tmp.writeText(Zones.toJson(z).put("archivo", fin.name).put("instalada", System.currentTimeMillis()).toString())
        move(tmp, meta(z.id))
        if (old != null && old != fin) old.delete()
        return Outcome.Ok
    }

    /** Borra la zona [id] (y lo que haya de una descarga suya sin terminar). */
    fun delete(id: String) {
        val inst = installed().firstOrNull { it.zone.id == id }
        meta(id).delete()
        inst?.file?.delete()
        discard(id)
    }

    /** Descarta lo bajado de una descarga sin terminar de la zona [id]. */
    fun discard(id: String) { dir.listFiles { f -> PART.matchEntire(f.name)?.groupValues?.get(1) == id }.orEmpty().forEach { it.delete() } }

    /** Quita lo que sobra: fichas sin paquete, paquetes sin ficha y archivos a medio escribir. No toca las descargas sin terminar. */
    fun cleanup() {
        val ok = installed()
        val keep = ok.map { it.file.name }.toSet() + ok.map { meta(it.zone.id).name }
        dir.listFiles().orEmpty().filter { f -> f.isFile && f.name !in keep &&
            (f.name.endsWith(".pmtiles") || (f.name.startsWith("zona-") && (f.name.endsWith(".json") || f.name.endsWith(".json.tmp")))) }
            .forEach { it.delete() }
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        private val PART = Regex("^([a-z0-9][a-z0-9-]*)-[0-9a-f]{12}\\.pmtiles\\.part$")
        private const val TRIES = 3
        /** Espacio que se deja libre además de la zona. */
        private const val SPARE = 20L * 1024 * 1024

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { inp -> val buf = ByteArray(64 * 1024); while (true) { val n = inp.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
