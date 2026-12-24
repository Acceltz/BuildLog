package co.buildlog.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Los pedidos de «Gerencial», con lo que trae Android: 10 segundos, sin seguir a otra dirección y con tope de tamaño. */
object OfficeHttp : OfficeLink.Net {
    private const val WAIT = 10_000
    private const val MAX = 5_000_000

    override fun post(url: String, headers: Map<String, String>, body: String): OfficeLink.Reply {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = WAIT; c.readTimeout = WAIT; c.instanceFollowRedirects = false; c.useCaches = false; c.doOutput = true
            c.setRequestProperty("User-Agent", "BuildLog") // el de Android diría el modelo del teléfono
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val out = ByteArrayOutputStream()
            (if (code < 400) c.inputStream else c.errorStream)?.use { s ->
                val b = ByteArray(16_384); val end = System.nanoTime() + 3L * WAIT * 1_000_000
                while (true) {
                    val n = s.read(b); if (n < 0) break
                    out.write(b, 0, n)
                    if (out.size() > MAX || System.nanoTime() > end) throw IOException("respuesta muy grande o muy lenta")
                }
            }
            return OfficeLink.Reply(code, out.toString("UTF-8"))
        } catch (e: RuntimeException) { throw IOException(e) // Android lanza algunas que no son IOException con redes raras
        } finally { c.disconnect() }
    }
}
