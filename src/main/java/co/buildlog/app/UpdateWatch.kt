package co.buildlog.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Notificación de versión nueva (0.25.2, pedido del usuario): cada [HOURS] horas, con internet y aunque la app esté cerrada, se
 * mira en GitHub la versión más nueva publicada, estable o de prueba. Si es más nueva que la instalada y no se avisó antes de esa
 * misma, sale una notificación; al tocarla se abre Configuración › Actualizaciones, que la descarga y Android pide instalarla.
 */
object UpdateWatch {
    const val HOURS = 6L
    private const val WORK = "avisoVersionNueva"
    private const val CHANNEL = "versiones"
    private const val ID = 2 // 1 = recordatorios
    private const val NOTIFIED = "notificadaVersion"
    /** En el Intent de la notificación: abrir Actualizaciones y bajar la versión nueva. */
    const val EXTRA = "co.buildlog.app.ACTUALIZAR"

    /** Se llama al abrir la app; si ya estaba programado, lo deja como estaba. */
    fun schedule(c: Context) {
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Notificar [published] (nula: no hay nada publicado): es más nueva que la instalada y de esa misma aún no se notificó. */
    fun shouldNotify(installed: Long, published: Long?, notified: Long) =
        published != null && published > installed && published != notified

    fun title(r: Updates.Release) = "BuildLog ${r.versionName} disponible"
    fun text(r: Updates.Release) =
        (if (r.prerelease) "Hay una versión nueva de prueba." else "Hay una versión estable nueva.") + " Toca para descargarla e instalarla."

    /** Consulta GitHub y notifica si toca. Sin internet o si GitHub falla, nada: se vuelve a mirar en la próxima vuelta. */
    fun run(c: Context) {
        val r = runCatching { Updates.pick(Updates.list(), stable = false) }.getOrNull() ?: return
        val installed = runCatching { Updates.installedCode(c) }.getOrNull() ?: return
        val p = c.getSharedPreferences("app", 0)
        if (!shouldNotify(installed, r.versionCode, p.getLong(NOTIFIED, 0L))) return
        if (!Reminders.canNotify(c)) return // sin permiso: se avisa al abrir la app (UpdateNotice), y se notifica si lo dan después
        show(c, r)
        p.edit().putLong(NOTIFIED, r.versionCode).apply()
    }

    private fun show(c: Context, r: Updates.Release) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Versiones nuevas", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, ID,
            Intent(c, MainActivity::class.java).putExtra(EXTRA, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title(r))
            .setContentText(text(r))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text(r)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(ID, n)
    }

    /** Quita la notificación (ya se abrió Actualizaciones o el aviso dentro de la app). */
    fun clear(c: Context) { runCatching { c.getSystemService(NotificationManager::class.java).cancel(ID) } }

    /** El aviso dentro de la app ya mostró la versión [code]: se quita la notificación y de esa ya no se notifica. */
    fun seen(c: Context, code: Long) {
        clear(c)
        c.getSharedPreferences("app", 0).edit().putLong(NOTIFIED, code).apply()
    }
}

class UpdateWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        UpdateWatch.run(applicationContext)
        return Result.success()
    }
}
