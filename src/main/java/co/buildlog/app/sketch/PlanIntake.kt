package co.buildlog.app.sketch

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import co.buildlog.app.sketch.dxfin.DxfReader

/**
 * Planos que llegan de otras apps (tarea 1.9): «Abrir con…» (VIEW) desde Archivos o el correo y «Compartir» (SEND) desde WhatsApp.
 * Van a la lista de esquemas, que mira qué son ([check]) y, si es un DXF o un DWG que se lee, crea el esquema y lo abre con el plano de fondo.
 */
object PlanIntake {
    /** El archivo que trae [i], o nulo. Solo content:// (un file:// podría apuntar a los archivos de la app). */
    fun uriOf(i: Intent?): Uri? {
        if (i == null) return null
        // Al volver desde «Recientes» Android repite el intent con que se abrió: ese plano ya se abrió.
        if (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        val u = when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> stream(i)
            else -> null
        }
        return u?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
    }

    @Suppress("DEPRECATION")
    private fun stream(i: Intent): Uri? =
        (runCatching { i.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) }.getOrNull() as? Uri)
            ?: i.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

    /** Nulo si el archivo parece un DXF de texto o un DWG que se lee; si no, lo que se le dice al usuario (DWG 2007, DXF binario, otra cosa). */
    fun check(c: Context, uri: Uri): String? = try {
        check(c.contentResolver.openInputStream(uri))
    } catch (e: SecurityException) {
        "La otra app no dejó leer el archivo. Guárdalo en el teléfono y ábrelo desde «Esquemas › Abrir plano»."
    } catch (e: Exception) {
        "No se pudo abrir el archivo."
    }

    /**
     * [check] con el archivo ya abierto (nulo: no se pudo abrir). Lo cierra. Ojo: el nulo de [DxfReader.sniff] es «está bien»;
     * antes un `?:` lo tomaba por «no se pudo abrir» y todo DXF bueno daba error.
     */
    fun check(stream: java.io.InputStream?): String? {
        if (stream == null) return "No se pudo abrir el archivo."
        return stream.use { input ->
            val b = ByteArray(4096)
            var n = 0
            while (n < b.size) { val r = input.read(b, n, b.size - n); if (r < 0) break; n += r }
            DxfReader.sniff(b, n)
        }
    }
}
