package co.buildlog.app.map.offline

import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Mapas sin internet (tarea 1.11), del lado de Android: dónde quedan las zonas (filesDir/mapas), el catálogo, las descargas
 * y el estilo armado. La lógica está en [Zones], [OfflineStyle] y [ZoneFiles] (probadas en el PC).
 *
 * Privacidad: para el catálogo y los paquetes la app solo pide archivos públicos (GitHub ve la dirección IP y el nombre
 * «BuildLog» del pedido); no envía ningún dato del usuario.
 */
object OfflineMaps {
    /**
     * Dirección del catálogo de zonas: la ÚNICA que hay que fijar al publicar los paquetes. Una publicación fija «mapas» en el
     * repositorio público de la app; para ampliar o actualizar zonas se cambian sus archivos, sin sacar versión de la app.
     */
    const val CATALOG_URL = "https://github.com/Acceltz/BuildLog/releases/download/mapas/zonas.json"
    /** En el APK (los deja tools/mapas/recortar.py): el estilo Liberty tal cual, letras, íconos y una copia del catálogo. */
    private const val ASSETS = "mapa"
    private const val STYLE_ASSET = "$ASSETS/liberty.json"
    private const val CATALOG_ASSET = "$ASSETS/zonas.json"
    private const val MAX_CATALOG = 1024 * 1024

    fun dir(c: Context) = File(c.applicationContext.filesDir, "mapas")
    fun files(c: Context) = ZoneFiles(dir(c))
    private fun catalogFile(c: Context) = File(dir(c), "catalogo.json")

    // ---------- lo que trae el APK ----------
    @Volatile private var readyCache: Boolean? = null
    /** El APK trae el estilo, las letras y los íconos. Sin ellos, el mapa sigue como hoy (internet o liso). */
    fun ready(c: Context): Boolean = readyCache ?: runCatching {
        val a = c.assets
        val top = a.list(ASSETS).orEmpty().toSet()
        "liberty.json" in top && a.list("$ASSETS/sprites").orEmpty().isNotEmpty() && a.list("$ASSETS/fuentes").orEmpty().isNotEmpty()
    }.getOrDefault(false).also { readyCache = it }

    // ---------- zonas instaladas (en memoria; se vuelven a leer al bajar o borrar) ----------
    @Volatile private var installedCache: List<Installed>? = null
    fun installed(c: Context): List<Installed> = installedCache ?: files(c).installed().also { installedCache = it }
    fun changed() { installedCache = null }
    fun locals(c: Context): List<Local> = installed(c).map { Local(it.zone.id, it.file.absolutePath, it.zone.box, it.zone.maxZoom) }

    /** Qué fondo usar ([OfflineStyle.pick]); si el estilo de las zonas no se puede armar, como si no hubiera zonas. */
    fun background(c: Context, net: Boolean, lat: Double?, lon: Double?, zoom: Double?): Background {
        val b = OfflineStyle.pick(net, ready(c), locals(c), lat, lon, zoom)
        if (b != Background.ZONES || styleJson(c) != null) return b
        return OfflineStyle.pick(net, false, emptyList(), lat, lon, zoom)
    }

    @Volatile private var styleCache: Pair<String, String>? = null
    /** El estilo de las zonas instaladas (JSON), o nulo si no hay zonas o el APK no trae el estilo. */
    fun styleJson(c: Context): String? {
        val zs = locals(c)
        if (zs.isEmpty() || !ready(c)) return null
        val key = zs.joinToString("|") { it.path }
        styleCache?.let { if (it.first == key) return it.second }
        return runCatching {
            val raw = c.assets.open(STYLE_ASSET).bufferedReader().use { it.readText() }
            OfflineStyle.build(raw, zs)
        }.getOrNull()?.also { styleCache = key to it }
    }

    // ---------- catálogo ----------
    /** El catálogo más nuevo entre el del APK y el bajado la última vez. */
    fun catalog(c: Context): Catalog? {
        val inApk = runCatching { c.assets.open(CATALOG_ASSET).bufferedReader().use { it.readText() } }.getOrNull()?.let { Zones.parse(it, CATALOG_URL) }
        val saved = runCatching { catalogFile(c).readText() }.getOrNull()?.let { Zones.parse(it, CATALOG_URL) }
        return Zones.newer(inApk, saved)
    }

    /** Baja el catálogo de [CATALOG_URL] y lo guarda. Devuelve el problema, o nulo si quedó al día. */
    suspend fun refresh(c: Context): String? = withContext(Dispatchers.IO) {
        try {
            val conn = connect(CATALOG_URL, 0)
            if (conn.code != 200) { conn.body.close(); return@withContext "La lista de zonas no está disponible (${conn.code})." }
            // Un catálogo de verdad pesa unos KB: más de 1 MB es un error del servidor y no se lee.
            val bytes = conn.body.use { inp ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (out.size() <= MAX_CATALOG) { val n = inp.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                out.toByteArray()
            }
            if (bytes.size > MAX_CATALOG) return@withContext "La lista de zonas llegó dañada."
            val text = String(bytes, Charsets.UTF_8)
            Zones.parse(text, CATALOG_URL) ?: return@withContext "La lista de zonas llegó dañada."
            dir(c).mkdirs()
            val tmp = File(dir(c), "catalogo.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(catalogFile(c))) { catalogFile(c).delete(); tmp.renameTo(catalogFile(c)) }
            null
        } catch (e: IOException) { "Sin conexión para traer la lista de zonas." }
    }

    // ---------- descargas ----------
    /** Descargas en curso: id de la zona → bytes bajados (Compose la observa). */
    val progress = mutableStateMapOf<String, Long>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<String, Job>()
    private val main = Handler(Looper.getMainLooper())

    fun busy(): Boolean = progress.isNotEmpty()

    /** Empieza (o sigue) la descarga de [z]. Sigue aunque se salga de la pantalla; [done] se llama en el hilo principal. */
    fun start(c: Context, z: Zone, done: (Outcome) -> Unit) {
        if (jobs[z.id]?.isActive == true) return
        val app = c.applicationContext
        progress[z.id] = files(app).partialOf(z)
        jobs[z.id] = scope.launch {
            var last = 0L
            val r = try {
                files(app).install(z, ::connect, progress = { n ->
                    val now = System.currentTimeMillis()
                    if (now - last > 250 || n == z.bytes) { last = now; main.post { if (z.id in progress) progress[z.id] = n } }
                }, cancelled = { !isActive }, wait = { Thread.sleep(3000) })
            } catch (e: Exception) { Outcome.Failed("No se pudo guardar la zona: ${e.message ?: e}") }
            main.post { progress.remove(z.id); jobs.remove(z.id); changed(); done(r) }
        }
    }

    fun cancel(id: String) { jobs[id]?.cancel() }

    fun delete(c: Context, id: String) { files(c).delete(id); changed() }
    fun discard(c: Context, id: String) { files(c).discard(id) }
    /** Quita restos (solo si no hay descargas en curso). */
    fun cleanup(c: Context) { if (!busy()) { files(c).cleanup(); changed() } }

    /** Pide [url] desde el byte [from] (sin comprimir, para que «desde el byte N» sea del archivo real). */
    private fun connect(url: String, from: Long): Fetch {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000; conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", "BuildLog")
        conn.setRequestProperty("Accept-Encoding", "identity")
        if (from > 0) conn.setRequestProperty("Range", "bytes=$from-")
        val code = conn.responseCode
        val body = if (code in 200..299) conn.inputStream else (conn.errorStream ?: ByteArrayInputStream(ByteArray(0)))
        return Fetch(code, body)
    }

    // ---------- red ----------
    /** Con datos móviles (o una red que cobra por uso): se pregunta antes de bajar. */
    fun metered(c: Context): Boolean = c.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true
}
