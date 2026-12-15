package co.buildlog.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Recordatorio para hacer el informe: hora del día, días de la semana (1 = lunes … 7 = domingo) y texto. */
data class Reminder(
    val on: Boolean = false, val hour: Int = 17, val minute: Int = 0,
    val days: Set<Int> = setOf(1, 2, 3, 4, 5), val text: String = "",
) {
    fun message() = text.trim().ifBlank { DEFAULT_TEXT }

    companion object {
        const val DEFAULT_TEXT = "Toma las fotos y arma el informe del día"

        /** Próxima vez que toca después de [now] (nunca la misma hora exacta), o null si no hay días elegidos. */
        fun next(now: LocalDateTime, r: Reminder): LocalDateTime? {
            if (r.days.isEmpty()) return null
            val today = now.toLocalDate().atTime(r.hour, r.minute)
            for (d in 0..7) {
                val t = today.plusDays(d.toLong())
                if (t.isAfter(now) && t.dayOfWeek.value in r.days) return t
            }
            return null
        }
    }
}

object Reminders {
    private const val WORK = "recordatorio"
    private const val CHANNEL = "recordatorios"
    private fun p(c: Context) = c.getSharedPreferences("recordatorio", Context.MODE_PRIVATE)

    fun load(c: Context): Reminder = p(c).let {
        Reminder(it.getBoolean("on", false), it.getInt("hour", 17), it.getInt("minute", 0),
            it.getString("days", "1,2,3,4,5")!!.split(',').mapNotNull { d -> d.trim().toIntOrNull() }.filter { d -> d in 1..7 }.toSet(),
            it.getString("text", "")!!)
    }

    fun save(c: Context, r: Reminder) {
        p(c).edit().putBoolean("on", r.on).putInt("hour", r.hour).putInt("minute", r.minute)
            .putString("days", r.days.sorted().joinToString(",")).putString("text", r.text).apply()
        schedule(c)
    }

    /** Programa el próximo aviso (o lo quita). Se llama al guardar, al abrir la app y después de cada aviso. */
    fun schedule(c: Context) {
        val wm = WorkManager.getInstance(c)
        val r = load(c)
        val now = LocalDateTime.now()
        val at = if (r.on) Reminder.next(now, r) else null
        if (at == null) { wm.cancelUniqueWork(WORK); return }
        val zone = ZoneId.systemDefault()
        val delay = at.atZone(zone).toInstant().toEpochMilli() - now.atZone(zone).toInstant().toEpochMilli()
        val req = OneTimeWorkRequestBuilder<ReminderWorker>().setInitialDelay(delay.coerceAtLeast(0), TimeUnit.MILLISECONDS).build()
        wm.enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req)
    }

    /** En Android 13 o más hay que pedir permiso para mostrar notificaciones. */
    fun canNotify(c: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(c: Context, r: Reminder) {
        if (!canNotify(c)) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Recordatorios", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, 0,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("BuildLog")
            .setContentText(r.message())
            .setStyle(NotificationCompat.BigTextStyle().bigText(r.message()))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(1, n)
    }
}

/** Muestra el aviso y deja programado el siguiente. */
class ReminderWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val r = Reminders.load(applicationContext)
        if (r.on) Reminders.show(applicationContext, r)
        Reminders.schedule(applicationContext)
        return Result.success()
    }
}
