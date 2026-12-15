package co.buildlog.app

import java.util.Calendar
import org.junit.Assert.*
import org.junit.Test

/**
 * 0.21, «Equipo Dropbox y subidas»: la cola (qué falta, qué va a medias con su porcentaje y qué subió), el registro de subidas y
 * «Buscar» en Configuración.
 */
class ColaSubidaTest {
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, h, min) }.timeInMillis
    private val now = at(2026, 12, 14, 9, 0)
    private fun row(kind: QueueRow.Kind, key: String, state: QueueRow.State, date: Long = 0, at: Long = 0, percent: Int = 0, size: Long = 0) =
        QueueRow(kind, key, key, state, date, percent, size, at)

    @Test fun cola_aMediasPrimeroLuegoLoQueFaltaYAlFinalLoSubido() {
        val q = UploadQueue.order(listOf(
            row(QueueRow.Kind.REPORT, "r1", QueueRow.State.DONE, date = 1, at = 100),
            row(QueueRow.Kind.VIDEO, "v1", QueueRow.State.WAITING, date = 5),
            row(QueueRow.Kind.REPORT, "r3", QueueRow.State.WAITING, date = 9),
            row(QueueRow.Kind.REPORT, "r2", QueueRow.State.WAITING, date = 2),
            row(QueueRow.Kind.VIDEO, "v2", QueueRow.State.UPLOADING, date = 7, percent = 34),
            row(QueueRow.Kind.PLAN, "p1", QueueRow.State.DONE, date = 3, at = 200),
            row(QueueRow.Kind.PLAN, "p2", QueueRow.State.WAITING, date = 1),
        ))
        // a medias; por subir en el orden en que sube (informes, planos, videos; lo viejo primero); subidos, lo último arriba
        assertEquals(listOf("v2", "r2", "r3", "p2", "v1", "p1", "r1"), q.rows.map { it.key })
        assertEquals(5, q.waiting)
        assertEquals(2, q.done)
    }

    @Test fun cola_soloLosUltimosSubidosPeroLosCuentaTodos() {
        val rows = (1..40).map { row(QueueRow.Kind.REPORT, "r$it", QueueRow.State.DONE, date = it.toLong(), at = it * 10L) }
        val q = UploadQueue.order(rows)
        assertEquals(UploadQueue.DONE_MAX, q.rows.size)
        assertEquals("r40", q.rows.first().key)
        assertEquals(40, q.done)
        assertEquals(0, q.waiting)
        // Los subidos antes de la 0.21 no tienen hora: van después, por su fecha
        val mix = UploadQueue.order(listOf(row(QueueRow.Kind.REPORT, "viejo", QueueRow.State.DONE, date = 99),
            row(QueueRow.Kind.REPORT, "nuevo", QueueRow.State.DONE, date = 1, at = 5)))
        assertEquals(listOf("nuevo", "viejo"), mix.rows.map { it.key })
    }

    @Test fun porcentaje_nuncaCienMientrasFalte() {
        assertEquals(34, UploadQueue.percent(34, 100))
        assertEquals(99, UploadQueue.percent(999, 1000))
        assertEquals(0, UploadQueue.percent(5, 0))
        assertEquals(0, UploadQueue.percent(0, 48_000_000))
    }

    @Test fun lineas_comoElDiseno() {
        val video = row(QueueRow.Kind.VIDEO, "v", QueueRow.State.UPLOADING, percent = 34, size = 48_000_000)
        assertEquals("48 MB · 34 % · sigue donde iba", UploadQueue.line(video, online = true, wifiWait = false, now = now))
        val rep = row(QueueRow.Kind.REPORT, "r", QueueRow.State.WAITING)
        assertEquals("PDF + ficha · espera señal", UploadQueue.line(rep, online = false, wifiWait = false, now = now))
        assertEquals("PDF + ficha · sube en la próxima", UploadQueue.line(rep, online = true, wifiWait = true, now = now))
        val vid = row(QueueRow.Kind.VIDEO, "v", QueueRow.State.WAITING)
        assertEquals("Video · espera Wi‑Fi", UploadQueue.line(vid, online = true, wifiWait = true, now = now))
        val plan = row(QueueRow.Kind.PLAN, "p", QueueRow.State.DONE, at = at(2026, 12, 13, 18, 10))
        assertEquals("PDF + DXF · ayer 6:10 p. m.", UploadQueue.line(plan, online = true, wifiWait = false, now = now))
        val old = row(QueueRow.Kind.REPORT, "r", QueueRow.State.DONE)
        assertEquals("PDF + ficha · subido", UploadQueue.line(old, online = true, wifiWait = false, now = now))
    }

    @Test fun porcentajesDeVideos_soloLasClavesVs() {
        val prefs = mapOf<String, Any?>("vs_7" to "sesion|40|100", "vs_9" to "dañado", "v_7" to "/ruta", "h_1" to "abc", "vs_x" to "s|1|2", "vs_3" to "s|100|100")
        // 7 va al 40 %; 3 nunca marca 100 mientras falte el último trozo; lo dañado, lo que no es de video y los ids raros no cuentan.
        assertEquals(mapOf(7L to 40, 3L to 99), UploadQueue.videoPercents(prefs))
        assertTrue(UploadQueue.videoPercents(emptyMap<String, Any?>()).isEmpty())
    }

    @Test fun tamanos() {
        assertEquals("3,1 MB", UploadQueue.size(3_100_000))
        assertEquals("850 KB", UploadQueue.size(850_000))
    }

    @Test fun registro_elUltimoArribaHastaTreinta() {
        var s: String? = null
        for (i in 1..35) s = UploadQueue.pushLog(s, UploadQueue.LogEntry(i.toLong(), "Subidos $i", ok = i % 2 == 0))
        val log = UploadQueue.readLog(s)
        assertEquals(UploadQueue.LOG_MAX, log.size)
        assertEquals("Subidos 35", log.first().msg)
        assertFalse(log.first().ok)
        assertEquals(35L, log.first().at)
        // Lo guardado dañado no cierra la app: empieza de nuevo
        assertEquals(emptyList<UploadQueue.LogEntry>(), UploadQueue.readLog("{no es"))
        assertEquals(1, UploadQueue.readLog(UploadQueue.pushLog("basura", UploadQueue.LogEntry(1, "x", true))).size)
    }

    @Test fun buscarEnConfiguracion_sinTildesNiMayusculas() {
        assertTrue(SettingsFind.matches("camara", "Cámara y marca", "Estilo de la marca"))
        assertTrue(SettingsFind.matches("HUELLA", "Apariencia y seguridad", "Tema claro, oscuro o como el teléfono · huella o PIN"))
        assertTrue(SettingsFind.matches("", "lo que sea"))
        assertTrue(SettingsFind.matches("  marca  foto ", "Cámara y marca", "foto y video"))
        assertFalse(SettingsFind.matches("marca dropbox", "Cámara y marca"))
        assertFalse(SettingsFind.matches("imanes", "Empresa y firma", "Logo, autor"))
    }
}
