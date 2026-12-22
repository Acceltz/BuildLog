package co.buildlog.app.sketch

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import co.buildlog.app.sketch.dxfin.DxfReader
import co.buildlog.app.sketch.landxml.LandXmlReader

/**
 * Planos que llegan de otras apps (tarea 1.9): «Abrir con…» (VIEW) desde Archivos o el correo y «Compartir» (SEND) desde WhatsApp.
 * Van a la lista de esquemas, que mira qué son ([check]) y, si es un DXF, un DWG o un LandXML (.xml o .zip, 0.25.0) que se lee, crea
 * el esquema y lo abre con el plano de fondo.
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

    /**
     * Nulo si el archivo parece un DXF de texto, un DWG o un LandXML que se lee; si no, lo que se le dice al usuario (un DWG muy viejo, un DXF
     * binario, un .zip sin LandXML, otra cosa).
     */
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
            val b = ByteArray(LandXmlReader.HEAD)
            val n = head(input, b)
            DxfReader.sniff(b, n)
        }
    }

    /**
     * ¿El archivo es un LandXML (o un .zip con uno)? Por sus primeros 4 KB; falso si no se puede leer. Para la lista «Llegaron al
     * teléfono», que solo muestra los .xml y .zip que de verdad son planos. Hacerlo fuera del hilo de la pantalla.
     */
    fun isLandXml(c: Context, uri: Uri): Boolean = try {
        isLandXml(c.contentResolver.openInputStream(uri))
    } catch (e: Exception) { false }

    /** [isLandXml] con el archivo ya abierto (nulo: no se pudo abrir). Lo cierra. */
    fun isLandXml(stream: java.io.InputStream?): Boolean {
        if (stream == null) return false
        return try {
            stream.use { input -> val b = ByteArray(LandXmlReader.HEAD); LandXmlReader.looks(b, head(input, b)) }
        } catch (e: Exception) { false }
    }

    private fun head(input: java.io.InputStream, b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = input.read(b, n, b.size - n); if (r < 0) break; n += r }
        return n
    }
}
