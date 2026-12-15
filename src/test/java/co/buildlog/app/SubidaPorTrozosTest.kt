package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * Etapa 2 («Nube»): el video sube en trozos con las sesiones de Dropbox (start, append_v2 y finish en modo «add»). Si se corta,
 * sigue donde iba con la sesión guardada; si Dropbox tiene otra cantidad de bytes, sigue desde la que dice; si la sesión venció,
 * empieza de nuevo. Nube falsa en memoria y trozos de pocos bytes.
 */
class SubidaPorTrozosTest {
    /** Nube falsa: guarda los bytes de cada sesión y valida el offset como Dropbox. [failAt]: falla la llamada número N (desde 1). */
    private class Fake : Cloud {
        val sessions = HashMap<String, java.io.ByteArrayOutputStream>()
        val files = LinkedHashMap<String, ByteArray>()
        val calls = mutableListOf<String>()
        var failAt = 0
        private var n = 0
        private fun tick(what: String) {
            calls += what
            if (++n == failAt) throw IOException("sin red (simulado)")
        }
        override fun folders() = listOf("P")
        override fun upload(path: String, f: File) { calls += "upload"; files[path] = f.readBytes() }
        override fun start(data: ByteArray, len: Int): String {
            tick("start")
            val id = "s${sessions.size + 1}"
            sessions[id] = java.io.ByteArrayOutputStream().apply { write(data, 0, len) }
            return id
        }
        private fun cursor(session: String, offset: Long): java.io.ByteArrayOutputStream {
            val b = sessions[session] ?: throw Cloud.SessionGone()
            if (offset != b.size().toLong()) throw Cloud.WrongOffset(b.size().toLong())
            return b
        }
        override fun append(session: String, offset: Long, data: ByteArray, len: Int) {
            tick("append@$offset")
            cursor(session, offset).write(data, 0, len)
        }
        override fun finish(session: String, offset: Long, data: ByteArray, len: Int, path: String) {
            tick("finish@$offset")
            val b = cursor(session, offset).apply { write(data, 0, len) }
            files[path] = b.toByteArray()
            sessions.remove(session)
        }
    }

    private val video = ByteArray(10) { (it + 1).toByte() }
    private fun read(src: ByteArray): (Long, ByteArray, Int) -> Unit = { off, buf, len -> System.arraycopy(src, off.toInt(), buf, 0, len) }
    private var state: ChunkUpload.State? = null
    private fun up(cloud: Fake, src: ByteArray = video, chunk: Int = 4) =
        ChunkUpload.upload(cloud, "/P/Videos/Juan/v.mp4", src.size.toLong(), read(src), state, { state = it }, chunk)

    @Test fun subeEnTrozosYTermina() {
        val cloud = Fake()
        up(cloud)
        assertArrayEquals(video, cloud.files["/P/Videos/Juan/v.mp4"])
        assertEquals(listOf("start", "append@4", "finish@8"), cloud.calls)
        assertNull("terminada, no queda estado", state)
    }

    @Test fun videoQueCabeEnUnTrozo() {
        val cloud = Fake()
        up(cloud, chunk = 64)
        assertArrayEquals(video, cloud.files.values.single())
        assertEquals(listOf("start", "finish@10"), cloud.calls)
    }

    @Test fun justoMultiploDelTrozo() {
        val cloud = Fake()
        up(cloud, ByteArray(8) { it.toByte() })
        // El último trozo va con «finish»: sin una llamada vacía de más.
        assertEquals(listOf("start", "finish@4"), cloud.calls)
        assertEquals(8, cloud.files.values.single().size)
    }

    @Test fun siSeCorta_sigueDondeIba() {
        val cloud = Fake().apply { failAt = 3 } // se corta al terminar
        assertThrows(IOException::class.java) { up(cloud) }
        assertEquals("guardó la sesión y lo que Dropbox ya tiene", ChunkUpload.State("s1", 8, 10), state)
        assertTrue(cloud.files.isEmpty())
        cloud.failAt = 0
        up(cloud)
        assertArrayEquals(video, cloud.files.values.single())
        assertEquals("no vuelve a mandar lo que ya estaba", listOf("start", "append@4", "finish@8", "finish@8"), cloud.calls)
        assertEquals("una sola sesión", 1, cloud.calls.count { it == "start" })
    }

    @Test fun siSeCortaAlEmpezar_noQuedaNada() {
        val cloud = Fake().apply { failAt = 1 }
        assertThrows(IOException::class.java) { up(cloud) }
        assertNull(state)
        cloud.failAt = 0
        up(cloud)
        assertArrayEquals(video, cloud.files.values.single())
    }

    @Test fun dropboxTieneMasBytes_sigueDesdeLosQueDice() {
        // Un trozo llegó pero su respuesta se perdió: Dropbox dice cuántos tiene y se sigue desde ahí.
        val cloud = Fake()
        val src = ByteArray(12) { it.toByte() }
        cloud.failAt = 2 // el primer append llega a Dropbox, pero la respuesta no
        // Simula que el append sí llegó: se agrega a mano después de la falla.
        assertThrows(IOException::class.java) { up(cloud, src) }
        cloud.sessions["s1"]!!.write(src, 4, 4)
        cloud.failAt = 0
        up(cloud, src)
        assertArrayEquals(src, cloud.files.values.single())
        assertTrue(cloud.calls.toString(), cloud.calls.contains("append@4") && cloud.calls.last() == "finish@8")
    }

    @Test fun sesionVencida_empiezaDeNuevo() {
        val cloud = Fake()
        state = ChunkUpload.State("vieja", 4, 10)
        up(cloud)
        assertArrayEquals(video, cloud.files.values.single())
        assertEquals(1, cloud.calls.count { it == "start" })
    }

    @Test fun sesionVencidaDosVeces_noSeQuedaDandoVueltas() {
        val cloud = object : Cloud by Fake() {
            override fun start(data: ByteArray, len: Int) = "s"
            override fun append(session: String, offset: Long, data: ByteArray, len: Int) = throw Cloud.SessionGone()
            override fun finish(session: String, offset: Long, data: ByteArray, len: Int, path: String) = throw Cloud.SessionGone()
        }
        assertThrows(Cloud.SessionGone::class.java) {
            ChunkUpload.upload(cloud, "/x.mp4", 10, read(video), null, { state = it }, 4)
        }
        assertNull(state)
    }

    @Test fun estadoDeOtroTamano_noSeUsa() {
        // El archivo cambió (otro tamaño): no se sigue una sesión con bytes de otro archivo.
        val cloud = Fake()
        state = ChunkUpload.State("s9", 4, 99)
        up(cloud)
        assertArrayEquals(video, cloud.files.values.single())
        assertEquals("start", cloud.calls.first())
    }

    @Test fun offsetImposible_noSeQuedaDandoVueltas() {
        val cloud = object : Cloud by Fake() {
            override fun start(data: ByteArray, len: Int) = "s"
            override fun append(session: String, offset: Long, data: ByteArray, len: Int) = throw Cloud.WrongOffset(offset)
            override fun finish(session: String, offset: Long, data: ByteArray, len: Int, path: String) = throw Cloud.WrongOffset(999)
        }
        assertThrows(IOException::class.java) { ChunkUpload.upload(cloud, "/x.mp4", 10, read(video), null, { state = it }, 4) }
        assertNull("sin estado: la próxima empieza de nuevo", state)
    }

    @Test fun archivoIlegible_noEsUnProblemaDeRed() {
        val cloud = Fake()
        val e = runCatching {
            ChunkUpload.upload(cloud, "/x.mp4", 10, { _, _, _ -> throw ChunkUpload.Unreadable("se borró") }, null, { state = it }, 4)
        }.exceptionOrNull()
        assertTrue(e.toString(), e is ChunkUpload.Unreadable)
        assertTrue(cloud.calls.isEmpty())
    }

    @Test fun estadoGuardado_idaYVuelta() {
        val s = ChunkUpload.State("pid:AAEAAAAAAAAAAQ", 8_388_608, 52_428_800)
        assertEquals(s, ChunkUpload.State.parse(s.text()))
        for (bad in listOf(null, "", "x", "a|b|c", "s|-1|10", "s|11|10", "|0|10", "s|0|-5")) assertNull(bad, ChunkUpload.State.parse(bad))
    }

    @Test fun cancelarEntreTrozos_dejaElEstadoGuardado() {
        val cloud = Fake()
        var checks = 0
        assertThrows(IllegalStateException::class.java) {
            ChunkUpload.upload(cloud, "/x.mp4", 10, read(video), null, { state = it }, 4) { if (++checks == 3) error("cancelada") }
        }
        assertEquals(ChunkUpload.State("s1", 8, 10), state)
    }

    // ---------- respuestas de Dropbox ----------

    @Test fun respuestasDeLasSesiones() {
        val e1 = runCatching { Dropbox.verdict(409, """{"error_summary": "incorrect_offset/..", "error": {".tag": "incorrect_offset", "correct_offset": 8388608}}""", session = true) }
        assertEquals(8_388_608L, (e1.exceptionOrNull() as Cloud.WrongOffset).correct)
        val e2 = runCatching { Dropbox.verdict(409, """{"error_summary": "lookup_failed/incorrect_offset/.", "error": {".tag": "lookup_failed", "lookup_failed": {".tag": "incorrect_offset", "correct_offset": 4194304}}}""", session = true) }
        assertEquals(4_194_304L, (e2.exceptionOrNull() as Cloud.WrongOffset).correct)
        val e3 = runCatching { Dropbox.verdict(409, """{"error_summary": "not_found/...", "error": {".tag": "not_found"}}""", session = true) }
        assertTrue(e3.exceptionOrNull() is Cloud.SessionGone)
        val e4 = runCatching { Dropbox.verdict(409, """{"error_summary": "lookup_failed/closed/..", "error": {}}""", session = true) }
        assertTrue(e4.exceptionOrNull() is Cloud.SessionGone)
        val e5 = runCatching { Dropbox.verdict(409, """{"error_summary": "path/insufficient_space/.."}""", session = true) }
        assertTrue("Dropbox lleno", e5.exceptionOrNull() is Dropbox.Rejected)
        val e6 = runCatching { Dropbox.verdict(409, """{"error_summary": "path/disallowed_name/.."}""", session = true) }
        assertTrue("un 409 de un solo archivo", e6.exceptionOrNull() is Dropbox.Conflict)
        assertEquals("""{"session_id": "abc"}""", Dropbox.verdict(200, """{"session_id": "abc"}""", session = true))
        // Fuera de las sesiones, un 409 no es «sesión vencida» (ver fueraDeLasSesiones_un409_esElRechazoDeEseArchivo).
        val e7 = runCatching { Dropbox.verdict(409, """{"error_summary": "path/not_found/.."}""") }.exceptionOrNull()
        assertTrue(e7 is IOException && e7 !is Cloud.SessionGone)
        assertTrue(runCatching { Dropbox.verdict(401, "") }.exceptionOrNull() is Dropbox.AuthError)
    }

    // ---------- etapa 4, hallazgo 7: un archivo que Dropbox rechaza no frena lo demás ----------

    @Test fun fueraDeLasSesiones_un409_esElRechazoDeEseArchivo() {
        // Antes era «sin conexión»: la sincronización reintentaba sin fin y los informes, planos y videos que seguían no subían.
        val e = runCatching { Dropbox.verdict(409, """{"error_summary": "path/disallowed_name/.."}""") }.exceptionOrNull()
        assertTrue(e.toString(), e is Dropbox.Conflict)
        assertTrue("Dropbox lleno sigue frenando todo",
            runCatching { Dropbox.verdict(409, """{"error_summary": "path/insufficient_space/.."}""") }.exceptionOrNull() is Dropbox.Rejected)
        for (code in listOf(429, 500, 503)) {
            val x = runCatching { Dropbox.verdict(code, "") }.exceptionOrNull()
            assertTrue("$code: se reintenta después, como antes", x is IOException && x !is Dropbox.Conflict)
        }
    }

    @Test fun pdfDeMasDe150MiB_vaEnTrozos() {
        assertEquals("lo que Dropbox recibe de una vez", 150L * 1024 * 1024, ChunkUpload.SIMPLE_MAX)
        val f = File.createTempFile("informe", ".pdf").apply { writeBytes(video); deleteOnExit() }
        val big = Fake()
        ChunkUpload.file(big, "/P/Informes/Juan/grande.pdf", f, limit = 8, chunk = 4)
        assertArrayEquals(video, big.files["/P/Informes/Juan/grande.pdf"])
        assertEquals(listOf("start", "append@4", "finish@8"), big.calls)
        // Hasta el límite, de una vez (como siempre).
        val small = Fake()
        ChunkUpload.file(small, "/P/Informes/Juan/chico.pdf", f, limit = 10, chunk = 4)
        assertEquals(listOf("upload"), small.calls)
        assertArrayEquals(video, small.files["/P/Informes/Juan/chico.pdf"])
    }

    @Test fun pdfQueNoSePuedeLeer_noEsUnProblemaDeRed() {
        val gone = File(System.getProperty("java.io.tmpdir"), "no-existe-${System.nanoTime()}.pdf")
        val e = runCatching { ChunkUpload.file(Fake(), "/P/x.pdf", gone, limit = -1, chunk = 4) }.exceptionOrNull()
        assertTrue(e.toString(), e is ChunkUpload.Unreadable)
    }
}
