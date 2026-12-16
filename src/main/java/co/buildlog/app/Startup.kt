package co.buildlog.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import java.net.SocketException
import java.net.UnknownHostException
import java.util.TimeZone

/**
 * Permisos al abrir la app: la primera vez (y una vez después de esta actualización para quien ya la tenía) se explican en una línea
 * cada uno y se piden todos juntos. Lo que ya está dado no se vuelve a pedir.
 */
object StartPerms {
    /** Ya se explicaron y se pidieron (clave nueva: también la ve una vez quien ya tenía la app). */
    const val KEY = "permisosInicio"
    const val CAMERA = "android.permission.CAMERA"
    const val FINE = "android.permission.ACCESS_FINE_LOCATION"
    const val COARSE = "android.permission.ACCESS_COARSE_LOCATION"
    const val READ_IMAGES = "android.permission.READ_MEDIA_IMAGES"
    const val READ_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
    const val MEDIA_LOCATION = "android.permission.ACCESS_MEDIA_LOCATION"
    const val NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"

    /** Un permiso (o varios que van juntos) con su nombre y para qué sirve. */
    class Need(val label: String, val why: String, val perms: List<String>)

    /**
     * Los del manifiesto que sirven en este Android ([sdk]): la ubicación solo si se guarda el GPS de las fotos ([gps]); las fotos
     * desde el 10 («Fotos» necesita DCIM/BuildLog); las notificaciones desde el 13 (antes no se piden). El micrófono no: el
     * dictado usa el reconocedor de voz del teléfono.
     */
    fun wanted(sdk: Int, gps: Boolean): List<Need> = buildList {
        add(Need("Cámara", "para tomar las fotos de los informes y de la cámara del botón Foto.", listOf(CAMERA)))
        if (gps) add(Need("Ubicación", "para guardar dónde se tomó cada foto (GPS, dirección y mapa).", listOf(FINE, COARSE)))
        if (sdk >= 29) add(Need("Fotos", "para ver en «Fotos» también las de DCIM/BuildLog que puso otra app o el computador, y dónde se tomaron.",
            listOf(if (sdk >= 33) READ_IMAGES else READ_STORAGE, MEDIA_LOCATION)))
        if (sdk >= 33) add(Need("Notificaciones", "para los recordatorios de hacer el informe y el aviso de versiones nuevas.", listOf(NOTIFICATIONS)))
    }

    /** Los que faltan (la ubicación aproximada ya cuenta como dada, como en [Geo.hasPermission]). */
    fun missing(c: Context, gps: Boolean): List<Need> = wanted(Build.VERSION.SDK_INT, gps).filter { n ->
        n.perms.none { ContextCompat.checkSelfPermission(c, it) == PackageManager.PERMISSION_GRANTED }
    }

    /** Ya pasó lo de los permisos en esta apertura (el recorrido de primeros pasos y el aviso de versión esperan). */
    var done by mutableStateOf(false)
    fun finish(c: Context) { c.getSharedPreferences("app", 0).edit().putBoolean(KEY, true).putBoolean(NOTICES_KEY, true).apply(); done = true }

    /**
     * El permiso de notificaciones para el aviso de versiones nuevas (0.25.2) se pide una sola vez a quien ya tenía la app
     * ([NOTICES_KEY]): a quien la instala, [wanted] ya se lo pide con los demás.
     */
    const val NOTICES_KEY = "permisoAvisoVersion"
    fun askNotices(sdk: Int, granted: Boolean, asked: Boolean) = sdk >= 33 && !granted && !asked
}

/**
 * Aviso de versión nueva al abrir la app: como máximo una consulta a GitHub al día, en segundo plano, de la versión más nueva,
 * estable o de prueba (desde la 0.25.2; antes, solo estables). Sin red o si falla, no se muestra nada; la misma versión no se
 * vuelve a avisar el mismo día. Con la app cerrada avisa la notificación de [UpdateWatch].
 */
object UpdateNotice {
    private const val CHECKED = "avisoDia"
    private const val SHOWN_CODE = "avisoVersion"
    private const val SHOWN_DAY = "avisoVersionDia"

    /** Día (en la hora del teléfono) de [t], para comparar «el mismo día». */
    fun day(t: Long, tz: TimeZone = TimeZone.getDefault()) = Math.floorDiv(t + tz.getOffset(t), 86_400_000L)

    /** Toca consultar: la última consulta fue otro día (también si el reloj se atrasó). */
    fun due(lastDay: Long, today: Long) = lastDay != today

    /** Avisar de la estable publicada ([published], nula si no hay): es más nueva que la instalada y hoy no se avisó de esa misma. */
    fun shouldShow(installed: Long, published: Long?, shownCode: Long, shownDay: Long, today: Long) =
        published != null && published > installed && !(published == shownCode && shownDay == today)

    /** Versión que se avisó; «Instalar» la deja aquí para que Configuración › Actualizaciones la baje de una vez (y la quite). */
    var offer by mutableStateOf<Updates.Release?>(null)

    /** Se tocó la notificación de versión nueva: Actualizaciones busca la más nueva (estable o de prueba) y la baja. */
    var fromNotice by mutableStateOf(false)

    /**
     * Consulta GitHub si toca y devuelve la versión para avisar (nula: nada). Llamar fuera del hilo de la pantalla; de a una
     * (si se abre dos veces seguidas, la segunda espera y ya no consulta).
     */
    @Synchronized
    fun check(c: Context, now: Long = System.currentTimeMillis()): Updates.Release? {
        val p = c.getSharedPreferences("app", 0)
        val today = day(now)
        if (!due(p.getLong(CHECKED, Long.MIN_VALUE), today)) return null
        val r = try { Updates.pick(Updates.list(), stable = false) }
            // Sin red no llegó a GitHub: se vuelve a intentar la próxima vez que se abra la app.
            catch (e: UnknownHostException) { return null }
            catch (e: SocketException) { return null }
            catch (e: Exception) { p.edit().putLong(CHECKED, today).commit(); return null }
        p.edit().putLong(CHECKED, today).commit()
        val installed = runCatching { Updates.installedCode(c) }.getOrNull() ?: return null
        if (r == null || !shouldShow(installed, r.versionCode, p.getLong(SHOWN_CODE, 0L), p.getLong(SHOWN_DAY, Long.MIN_VALUE), today)) return null
        p.edit().putLong(SHOWN_CODE, r.versionCode).putLong(SHOWN_DAY, today).commit()
        return r
    }
}
