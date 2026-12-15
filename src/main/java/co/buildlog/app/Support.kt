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
            try { file(app).writeText(Fmt.long(System.currentTimeMillis()) + "\n" + e.stackTraceToString().take(MAX_ERROR)) } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }
    fun lastError(c: Context): String? = file(c).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }
    fun clearError(c: Context) { file(c).delete() }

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
        if (!error.isNullOrBlank()) append("\n**Último error de la app**\n\n```\n").append(error.trim().take(MAX_ERROR)).append("\n```\n")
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
