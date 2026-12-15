package co.buildlog.app

import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test

/** Canales de actualización: estable = más nueva sin «pre-release»; última = más nueva de todas. */
class UpdatesTest {
    private fun rel(tag: String, pre: Boolean, asset: String?, draft: Boolean = false) =
        """{"tag_name":"$tag","prerelease":$pre,"draft":$draft,"body":"Notas $tag","assets":[""" +
            (asset?.let { """{"name":"$it","browser_download_url":"https://x/$it","size":123}""" } ?: "") + "]}"

    private val json = "[" + listOf(
        rel("v2.2", true, "BuildLog-2.2-9.apk"),
        rel("v2.3", false, "BuildLog-2.3-10.apk", draft = true),   // borrador: no cuenta
        rel("v2.1", false, "BuildLog-2.1-8.apk"),
        rel("v2.0", false, "BuildLog-2.0-7.apk"),
        rel("v1.9", false, "otra-cosa.zip"),                        // sin APK con el nombre esperado: no cuenta
        rel("v1.8", false, null),
    ).joinToString(",") + "]"

    @Test fun estableYUltima() {
        val all = Updates.parse(json)
        assertEquals(listOf(9L, 8L, 7L), all.map { it.versionCode })
        assertEquals("2.1", Updates.pick(all, stable = true)!!.versionName)
        val last = Updates.pick(all, stable = false)!!
        assertEquals("2.2", last.versionName); assertTrue(last.prerelease)
        assertEquals("https://x/BuildLog-2.2-9.apk", last.url)
    }

    @Test fun sinVersiones() {
        assertNull(Updates.pick(Updates.parse("[]"), stable = true))
        assertNull(Updates.pick(Updates.parse("[" + rel("v3", true, "BuildLog-3.0-11.apk") + "]"), stable = true))
    }

    // ---------- etapa 4: sin internet, salir de la pantalla y un segundo toque ----------

    /** Pendiente de la etapa 3: sin internet decía «No se pudo consultar GitHub: Unable to resolve host "api.github.com"…». */
    @Test fun sinInternet_seDiceSencillo() {
        val sinRed = listOf(java.net.UnknownHostException("Unable to resolve host \"api.github.com\": No address associated with hostname"),
            java.net.ConnectException("failed to connect"), java.net.SocketTimeoutException("timeout"),
            java.net.SocketException("Software caused connection abort"), java.io.IOException("x", java.net.UnknownHostException("y")))
        sinRed.forEach { assertTrue(it.toString(), Updates.offline(it)) }
        assertFalse("lo que respondió GitHub no es «sin internet»", Updates.offline(java.io.IOException("GitHub respondió 403")))
        assertFalse(Updates.offline(IllegalStateException("otro")))
        assertFalse("sin jerga", Updates.OFFLINE.contains("host"))
    }

    /** Salir de «Actualizaciones» no detenía la descarga: seguía bajando el APK entero en segundo plano. */
    @Test fun alCancelar_laDescargaSeDetiene() = kotlinx.coroutines.runBlocking {
        val chunk = 64 * 1024
        var reads = 0
        val apk = object : java.io.InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int { if (reads >= 160) return -1; reads++; return minOf(len, chunk) }
        }
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = launch(kotlinx.coroutines.Dispatchers.IO) {
            Updates.copy(apk, java.io.OutputStream.nullOutputStream(), 160L * chunk) { started.complete(Unit); Thread.sleep(5) }
        }
        started.await()
        job.cancel(); job.join()
        assertTrue("se detuvo cerca de donde iba ($reads de 160 trozos)", reads < 20)
    }

    /** Otro toque (o volver a la pantalla) mientras baja no empieza una segunda descarga encima de la primera. */
    @Test fun unaSolaDescargaALaVez() = kotlinx.coroutines.runBlocking {
        val first = kotlinx.coroutines.CompletableDeferred<Unit>()
        val running = kotlinx.coroutines.CompletableDeferred<Unit>()
        val a = async(kotlinx.coroutines.Dispatchers.Default) { Updates.alone { running.complete(Unit); first.await(); "primera" } }
        running.await()
        val second = runCatching { Updates.alone { "segunda" } }.exceptionOrNull()
        assertTrue(second.toString(), second is Updates.Busy)
        first.complete(Unit)
        assertEquals("primera", a.await())
        assertEquals("ya terminó: se puede otra vez", "tercera", Updates.alone { "tercera" })
    }
}
