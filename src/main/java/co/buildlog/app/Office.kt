package co.buildlog.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * «Gerencial» conectada (0.33.0), en el teléfono: dónde se guarda, cuándo se actualiza y el aviso de un contrato que pasa a rojo. Lo que se
 * habla con el servidor está en [OfficeLink]. Todo va cifrado ([Secret]) en noBackupFilesDir: ni la copia de la app ni la de Android lo llevan.
 */
object Office {
    /** Lo que ven las pantallas. [ready]: ya se leyó lo guardado; [on]: hay algo guardado; con [conn] null, no se pudo leer (hay que conectarse otra vez o salir). */
    data class View(val ready: Boolean = false, val on: Boolean = false, val conn: OfficeLink.Saved? = null, val trouble: OfficeLink.Trouble = OfficeLink.Trouble.NONE, val busy: Boolean = false)
    val view = MutableStateFlow(View())

    private const val HOURS = 6L
    private const val WORK = "gerencial"
    private const val CHANNEL = "gerencial"
    private const val ID = 3 // 1 = recordatorios, 2 = versiones
    private const val WARN = "gerencialAvisos"
    /** En el Intent de la notificación: abrir «Gerencial». */
    const val EXTRA = "co.buildlog.app.GERENCIAL"

    private fun file(c: Context) = File(c.noBackupFilesDir, "gerencial.bin")
    private fun pendingFile(c: Context) = File(c.noBackupFilesDir, "gerencial-invitacion.bin")

    /** Texto cifrado en un archivo, todo o nada. */
    private fun write(f: File, s: String?) {
        if (s == null) { f.delete(); return }
        val tmp = File(f.path + ".tmp"); tmp.writeText(Secret.encrypt(s))
        if (!tmp.renameTo(f)) { tmp.delete(); throw java.io.IOException("no se pudo guardar") }
    }
    private fun read(f: File): String? = runCatching { if (f.exists()) Secret.decrypt(f.readText()) else null }.getOrNull()

    /** Un número al azar de esta instalación, para que la oficina vea cuántos teléfonos hay. */
    private fun device(c: Context): String {
        val f = File(c.noBackupFilesDir, "equipo.id")
        return runCatching { UUID.fromString(f.readText().trim()).toString() }.getOrElse { UUID.randomUUID().toString().also { f.writeText(it) } }
    }

    private var link: OfficeLink? = null
    @Synchronized private fun link(c0: Context): OfficeLink = link ?: c0.applicationContext.let { c ->
        OfficeLink(object : OfficeLink.Disk { override fun read() = read(file(c)); override fun write(s: String?) = write(file(c), s) }, OfficeHttp,
            "BuildLog " + Updates.installedName(c), { device(c) }).also { link = it }
    }

    /** ¿Hay conexión? Sin descifrar nada: se pregunta al pintar el Inicio. */
    fun on(c: Context) = file(c).exists()
    /** La versión de pruebas también habla con el servidor simulado del PC. */
    fun test(c: Context) = c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    private fun show(c: Context, t: OfficeLink.Trouble? = null, busy: Boolean = false) {
        val s = link(c).saved()
        // Le quitaron el acceso: tampoco queda el nombre de un contrato en los avisos.
        if (s?.trouble == OfficeLink.Trouble.GONE) runCatching { c.getSystemService(NotificationManager::class.java).cancel(ID) }
        view.value = View(true, on(c), s, s?.trouble?.takeIf { it != OfficeLink.Trouble.NONE } ?: t ?: view.value.trouble, busy)
    }
    // Lo de abajo no va en el hilo de la pantalla: descifra o habla con el servidor.
    fun load(c: Context) = show(c)

    /** Baja lo que cambió; con [old], solo si pasaron 10 minutos (al abrir la pestaña). */
    fun refresh(c: Context, old: Boolean = false) {
        val s = link(c).saved()
        if (s == null || old && System.currentTimeMillis() - s.at in 0 until 10 * 60_000L) return show(c)
        show(c, busy = true)
        var t = OfficeLink.Trouble.SIGNAL
        try { t = runCatching { link(c).refresh() }.getOrDefault(t) } finally { show(c, t) }
    }

    /** Null si quedó conectado; si no, qué pasó. */
    fun connect(c: Context, text: String, email: String, password: String): String? {
        val inv = try { OfficeInvite.read(text, test(c)) } catch (e: OfficeInvite.Bad) { return e.message }
        runCatching { write(pendingFile(c), text) } // por si se corta: se puede reintentar sin pedirla otra vez
        val bad = runCatching { link(c).connect(inv, email, password) }.getOrElse { "No se pudo guardar en este teléfono. Revisa que tenga espacio y vuelve a intentar." }
        if (bad != null && OfficeLink.useless(bad)) pendingFile(c).delete()
        return done(c, bad)
    }
    fun again(c: Context, password: String): String? = done(c, runCatching { link(c).again(password) }.getOrElse { "No se pudo guardar en este teléfono." })
    private fun done(c: Context, bad: String?): String? {
        if (bad == null) { pendingFile(c).delete(); Gerencial.setOn(c, false); schedule(c); markSeen(c) }
        show(c, OfficeLink.Trouble.NONE)
        return bad
    }
    /** La invitación que quedó a medias; "" si no hay. */
    fun pending(c: Context): String = read(pendingFile(c)).orEmpty()

    fun leave(c: Context) {
        link(c).leave(); pendingFile(c).delete()
        WorkManager.getInstance(c).cancelUniqueWork(WORK)
        runCatching { c.getSystemService(NotificationManager::class.java).cancel(ID) }
        show(c, OfficeLink.Trouble.NONE)
    }

    // ---------- en segundo plano ----------

    /** Al abrir la app y al conectarse; si ya estaba programado, queda como estaba. */
    fun schedule(c: Context) {
        if (!on(c)) return
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<OfficeWorker>(HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }

    fun warns(c: Context) = c.getSharedPreferences("app", 0).getBoolean(WARN, false)
    fun setWarns(c: Context, v: Boolean) = c.getSharedPreferences("app", 0).edit().putBoolean(WARN, v).apply()

    private fun reds(s: OfficeLink.Saved) = Gerencial.read(s.rows, Gerencial.today()).filter { it.light == Gerencial.Light.RED }
    /** Se está viendo la lista: de esos rojos ya no se avisa. */
    fun markSeen(c: Context) { runCatching { link(c).let { l -> l.saved()?.let { l.seen(reds(it).map { r -> r.id }.toSet()) } } } }

    fun background(c: Context) {
        refresh(c)
        val l = link(c); val s = l.saved() ?: return
        val now = reds(s); val new = now.filter { it.id !in s.reds }
        if (new.isNotEmpty() && warns(c) && Reminders.canNotify(c)) notify(c, warning(new.map { it.name }))
        runCatching { l.seen(now.map { it.id }.toSet()) }
    }

    fun warning(names: List<String>) = if (names.size == 1) "«${names[0]}» pasó a rojo" else "${names.size} contratos pasaron a rojo"

    private fun notify(c: Context, text: String) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Contratos en rojo", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, ID, Intent(c, MainActivity::class.java).putExtra(EXTRA, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(ID, NotificationCompat.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle(text).setContentText("Toca para ver por qué.")
            .setContentIntent(open).setAutoCancel(true).build())
    }
}

class OfficeWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result { runCatching { Office.background(applicationContext) }; return Result.success() }
}
