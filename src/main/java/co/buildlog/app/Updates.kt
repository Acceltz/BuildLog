package co.buildlog.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Actualizaciones desde GitHub Releases de [REPO], el repositorio público de la app (código y versiones juntos desde la 0.23.1;
 * antes las versiones iban en un repositorio aparte, `BuildLog-releases`). La app los lee sin llevar ninguna clave.
 * Estable = la versión más nueva que no está marcada como «pre-release»; Última = la más nueva de todas.
 * El APK de cada versión se llama «BuildLog-<versión>-<versionCode>.apk».
 */
object Updates {
    const val REPO = "Acceltz/BuildLog"
    private val ASSET = Regex("^BuildLog-(.+)-(\\d+)\\.apk$")

    class Release(val versionName: String, val versionCode: Long, val prerelease: Boolean, val notes: String, val url: String, val size: Long)

    fun installedCode(c: Context): Long = info(c.packageManager.getPackageInfo(c.packageName, 0))
    /** Nombre de la versión instalada («2.6»); «?» si Android no lo da. */
    fun installedName(c: Context): String = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "?"
    private fun info(p: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()

    /**
     * Versiones publicadas (sin borradores), de la más nueva a la más vieja. Se piden 100 (lo más que da GitHub de una vez): las
     * versiones copiadas al repositorio único tienen todas la misma fecha, y con 30 la estable podía quedar por fuera de la lista.
     */
    fun list(): List<Release> {
        val c = URL("https://api.github.com/repos/$REPO/releases?per_page=100").openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "BuildLog")
        if (c.responseCode == 404) throw IOException("No se encontró el repositorio de versiones")
        if (c.responseCode !in 200..299) throw IOException("GitHub respondió ${c.responseCode}")
        return parse(c.inputStream.bufferedReader().use { it.readText() })
    }

    /** Lee la respuesta de la API de GitHub (lista de releases). */
    fun parse(json: String): List<Release> {
        val a = JSONArray(json)
        val out = mutableListOf<Release>()
        for (k in 0 until a.length()) {
            val r = a.getJSONObject(k)
            if (r.optBoolean("draft")) continue
            val assets = r.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val x = assets.getJSONObject(j)
                val m = ASSET.matchEntire(x.optString("name")) ?: continue
                out += Release(m.groupValues[1], m.groupValues[2].toLong(), r.optBoolean("prerelease"), r.optString("body"),
                    x.getString("browser_download_url"), x.optLong("size"))
                break
            }
        }
        return out.sortedByDescending { it.versionCode }
    }

    fun pick(all: List<Release>, stable: Boolean) = all.firstOrNull { !stable || !it.prerelease }

    /** Lo que se dice sin internet (pendiente de la etapa 3: antes salía «Unable to resolve host "api.github.com"…»). */
    const val OFFLINE = "Sin internet: inténtalo cuando tengas conexión."

    /** [e] es por no tener internet (o no llegar a GitHub), no algo que respondió GitHub. */
    fun offline(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(5).any {
        it is java.net.UnknownHostException || it is java.net.SocketException || it is java.net.SocketTimeoutException
    }

    /** Ya hay una descarga en curso ([alone]). */
    class Busy : IOException("Ya se está descargando la actualización")

    private val one = kotlinx.coroutines.sync.Mutex()

    /** Hace [b] solo si no hay otro en curso; si lo hay, [Busy]: un segundo toque no empieza otra descarga encima (etapa 4). */
    suspend fun <T> alone(b: suspend () -> T): T {
        if (!one.tryLock()) throw Busy()
        try { return b() } finally { one.unlock() }
    }

    /** Copia [inp] en [out] avisando el avance (0..1 de [total]); se detiene si se cancela (al salir de la pantalla, etapa 4). */
    internal suspend fun copy(inp: java.io.InputStream, out: java.io.OutputStream, total: Long, progress: (Float) -> Unit) {
        val job = kotlinx.coroutines.currentCoroutineContext()
        val buf = ByteArray(64 * 1024); var done = 0L
        while (true) {
            job.ensureActive()
            val n = inp.read(buf); if (n < 0) break
            out.write(buf, 0, n); done += n
            if (total > 0) progress(done.toFloat() / total)
        }
    }

    /**
     * Descarga el APK a cache/updates; [progress] recibe 0..1. Una sola a la vez ([Busy]); al cancelarla (salir de la pantalla)
     * se detiene y no deja el archivo a medias.
     */
    suspend fun download(c: Context, r: Release, progress: (Float) -> Unit): File = alone {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dir = File(c.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
            val f = File(dir, "BuildLog-${r.versionName}.apk")
            val conn = URL(r.url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15000; conn.readTimeout = 60000
                conn.setRequestProperty("User-Agent", "BuildLog")
                if (conn.responseCode !in 200..299) throw IOException("La descarga falló (${conn.responseCode})")
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: r.size
                conn.inputStream.use { inp -> f.outputStream().use { out -> copy(inp, out, total, progress) } }
                f
            } catch (e: Throwable) { f.delete(); throw e } finally { conn.disconnect() }
        }
    }

    /** Revisa el APK descargado: que sea esta misma app, más nueva y firmada con la misma llave. Devuelve el problema o nulo. */
    fun check(c: Context, f: File): String? {
        val pm = c.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val apk = pm.getPackageArchiveInfo(f.path, flags) ?: return "El archivo descargado no es un APK válido"
        if (apk.packageName != c.packageName) return "El archivo es de otra app (${apk.packageName})"
        if (info(apk) <= installedCode(c)) return "Ya tienes esa versión o una más nueva"
        val mine = certs(pm.getPackageInfo(c.packageName, flags))
        val theirs = certs(apk)
        // Si Android no deja leer la firma del archivo, igual la revisa al instalar: no acepta otra llave.
        if (theirs.isNotEmpty() && mine.isNotEmpty() && theirs != mine) return "El APK no está firmado con la llave de BuildLog"
        return null
    }

    private fun certs(p: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") p.signatures
        return sigs.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    /** Android pide permiso una vez para que BuildLog instale sus actualizaciones. */
    fun canInstall(c: Context) = c.packageManager.canRequestPackageInstalls()
    fun askInstallPermission(c: Context) {
        c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun install(c: Context, f: File) {
        val uri = Exports.uri(c, f)
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
