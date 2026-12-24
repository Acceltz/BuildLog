package co.buildlog.app

import android.content.Context
import android.os.Build
import java.io.File

/**
 * «Reportar un problema»: arma el reporte (lo que escribe la persona, la versión, el teléfono y, si quiere, el último error
 * de la app) y lo abre en GitHub, en el repositorio público de la app. Nada sale del teléfono hasta que la persona
 * lo publica allá.
 */
object Support {
    const val REPO = "Acceltz/BuildLog"
    private const val MAX_ERROR = 2500
    /** Largo máximo de la dirección que abre GitHub: con más, GitHub no abre la página. */
    const val MAX_URL = 6000
    private fun file(c: Context) = File(c.filesDir, "ultimo-error.txt")
    @Volatile private var installed = false

    /** Si la app se cae, guarda el error (fecha y dónde falló) antes de cerrarse; luego sigue como siempre. */
    fun install(c: Context) {
        if (installed) return
        installed = true
        val app = c.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            save(app, e)
            prev?.uncaughtException(t, e)
        }
    }
    /** Guarda [e] como el último error: el que cierra la app, o uno de segundo plano que no la cierra. */
    fun save(c: Context, e: Throwable) {
        try { file(c).writeText(Fmt.long(System.currentTimeMillis()) + "\n" + e.stackTraceToString().take(MAX_ERROR)) } catch (_: Throwable) {}
    }
    /** El último error guardado y los cierres que anotó Android; nulo si no hay nada. No en el hilo de la pantalla. */
    fun lastError(c: Context): String? = listOf(runCatching { file(c).readText() }.getOrDefault(""), exits(c)).filter { it.isNotBlank() }.joinToString("\n\n").ifEmpty { null }
    fun clearError(c: Context) { file(c).delete(); prefs(c).edit().putLong(CLEARED, System.currentTimeMillis()).apply() }

    private fun prefs(c: Context) = c.getSharedPreferences("app", 0)
    private const val CLEARED = "cierresBorrados"

    /**
     * Los últimos cierres que anotó Android (11 o más, 0.33.2). [install] solo ve los errores de Kotlin: que la app no respondió, que faltó
     * memoria o que falló el mapa no le llegan. Android los guarda aunque la app se actualice.
     */
    private fun exits(c: Context): String = if (Build.VERSION.SDK_INT < 30) "" else runCatching {
        val since = prefs(c).getLong(CLEARED, 0L)
        val l = c.getSystemService(android.app.ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 16)
            .filter { it.timestamp > since }.mapNotNull { x -> exitName(x.reason, x.importance)?.let { it to x } }.take(5)
        val lines = l.map { (n, x) -> "${Fmt.long(x.timestamp)}: $n (código ${x.reason}/${x.status}, ${x.rss / 1024} MB)" + x.description?.let { " " + it.take(160) }.orEmpty() }
        val hung = runCatching { l.firstOrNull { it.second.reason == 6 }?.second?.traceInputStream?.use { DirectoryStore.read(it, 4 shl 20) }?.let { mainStack(String(it)) } }.getOrNull().orEmpty()
        (lines + hung).filter { it.isNotEmpty() }.joinToString("\n")
    }.getOrDefault("")

    /** El cierre en palabras; nulo si no fue una falla (la cerró la persona, se actualizó, o Android la quitó sin estar a la vista: [importance]). */
    internal fun exitName(reason: Int, importance: Int): String? = when (reason) { // ApplicationExitInfo.REASON_…
        4 -> "se cerró por un error"; 5 -> "falló una parte del sistema o del mapa"; 6 -> "no respondió"; 7 -> "no alcanzó a abrir"
        2, 3, 9 -> if (importance > 200) null else if (reason == 3) "faltó memoria" else "Android la cerró" // 200: a la vista (IMPORTANCE_VISIBLE)
        else -> null
    }

    /** De lo que guarda Android cuando la app no responde, en qué estaba el hilo de la pantalla. */
    internal fun mainStack(trace: String): String = trace.lineSequence().dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }
        .filter { it.startsWith("\"main\"") || it.trim().startsWith("at ") || it.trim().startsWith("- waiting") }.take(25).joinToString("\n") { it.trim().take(140) }

    /** Versión de la app y del teléfono: nada de informes, nombres ni ubicación. */
    fun device(c: Context): String {
        return "BuildLog ${Updates.installedName(c)} (${runCatching { Updates.installedCode(c) }.getOrDefault(0L)})\n" +
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\nTeléfono: ${Build.MANUFACTURER} ${Build.MODEL}"
    }

    fun title(what: String) = what.trim().lineSequence().firstOrNull()?.trim()?.take(70)?.takeIf { it.isNotEmpty() }?.let { "Problema: $it" }
        ?: "Problema en BuildLog"

    fun body(what: String, device: String, error: String?): String = buildString {
        append("**¿Qué pasó?**\n\n").append(what.trim().ifEmpty { "(sin descripción)" }).append("\n\n")
        append("**Teléfono y versión**\n\n```\n").append(device.trim()).append("\n```\n")
        if (!error.isNullOrBlank()) append("\n**Último error de la app**\n\n```\n").append(error.trim().take(3 * MAX_ERROR)).append("\n```\n")
    }

    /** Página de GitHub para crear el reporte, ya llena (la persona la revisa y la publica). */
    fun url(title: String, body: String): String {
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        return "https://github.com/$REPO/issues/new?title=${enc(title)}&body=${enc(body)}"
    }

    /** [cut]: el reporte no cabía en la dirección y va recortado; el completo se copia para pegarlo en GitHub. */
    class Link(val url: String, val cut: Boolean)

    fun link(what: String, device: String, error: String?): Link {
        val title = title(what)
        url(title, body(what, device, error)).let { if (it.length <= MAX_URL) return Link(it, false) }
        var n = 1000
        var e = 1200
        while (true) {
            val u = url(title, body(what.trim().take(n) + "…", device, error?.take(e)?.plus("\n…")) +
                "\n_Recortado: el reporte completo quedó copiado en el teléfono; pégalo aquí debajo._\n")
            if (u.length <= MAX_URL || n < 50) return Link(u, true)
            n /= 2; e /= 2
        }
    }
}
