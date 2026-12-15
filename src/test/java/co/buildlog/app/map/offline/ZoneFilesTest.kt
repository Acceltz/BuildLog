package co.buildlog.app.map.offline

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.random.Random

/**
 * Mapas sin internet (tarea 1.11): bajar una zona a filesDir/mapas, comprobar su SHA-256, seguir donde quedó si se corta,
 * y nunca dejar una zona a medias como si estuviera lista. Sin internet: el «servidor» es un arreglo de bytes inventado.
 */
class ZoneFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val v1 = Random(1).nextBytes(150_000)
    private val v2 = Random(2).nextBytes(120_000)
    private fun zone(data: ByteArray, sha: String = hex(data)) = Zone("barranquilla", "Barranquilla y su área metropolitana", "Atlántico", "",
        Box(-74.95, 10.85, -74.72, 11.10), 0, 14, data.size.toLong(), sha, "2026-11-22", "https://example.org/barranquilla.pmtiles")

    /** Servidor que respeta «desde el byte N» (206). Anota desde dónde se le pidió cada vez. */
    private class Server(val data: ByteArray) {
        val asked = mutableListOf<Long>()
        fun open(url: String, from: Long): Fetch { asked += from; return Fetch(if (from > 0) 206 else 200, ByteArrayInputStream(data, from.toInt(), data.size - from.toInt())) }
    }
    /** Corriente que se corta (como al perder la señal) después de [cut] bytes. */
    private class Cuts(val inner: InputStream, var cut: Int) : InputStream() {
        override fun read(): Int { if (cut-- <= 0) throw IOException("se cayó la señal"); return inner.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (cut <= 0) throw IOException("se cayó la señal")
            val n = inner.read(b, off, minOf(len, cut)); if (n > 0) cut -= n; return n
        }
    }

    @Test fun descarga_completa_quedaInstaladaSinRestos() {
        val f = ZoneFiles(tmp.root)
        val z = zone(v1)
        val seen = mutableListOf<Long>()
        assertEquals(Outcome.Ok, f.install(z, Server(v1)::open, progress = { seen += it }))
        val inst = f.installed().single()
        assertEquals(z, inst.zone)
        assertEquals("barranquilla-${z.sha256.take(12)}.pmtiles", inst.file.name)
        assertArrayEquals(v1, inst.file.readBytes())
        assertEquals(v1.size.toLong(), seen.last())
        assertEquals(setOf(inst.file.name, "zona-barranquilla.json"), tmp.root.list()!!.toSet())
        assertTrue(f.partial().isEmpty())
    }

    @Test fun descarga_cortada_seguiraDondeQuedo() {
        val f = ZoneFiles(tmp.root)
        val z = zone(v1)
        // Primera vez: baja 40.000 bytes y se cae la señal; los reintentos tampoco conectan.
        var calls = 0
        val down = { _: String, from: Long ->
            calls++
            if (calls == 1) Fetch(200, Cuts(ByteArrayInputStream(v1), 40_000)) else throw IOException("sin señal")
        }
        val r = f.install(z, down)
        assertTrue(r is Outcome.Failed)
        assertTrue("reintenta antes de rendirse", calls > 1)
        assertTrue(f.installed().isEmpty())
        assertEquals(mapOf("barranquilla" to 40_000L), f.partial())
        // Segunda vez: pide desde el byte 40.000 y termina.
        val s = Server(v1)
        assertEquals(Outcome.Ok, f.install(z, s::open))
        assertEquals(listOf(40_000L), s.asked)
        assertArrayEquals(v1, f.installed().single().file.readBytes())
        assertTrue(f.partial().isEmpty())
    }

    @Test fun descarga_servidorQueIgnoraDesdeDonde_empiezaDeCero() {
        val f = ZoneFiles(tmp.root)
        val z = zone(v1)
        f.install(z, { _, _ -> Fetch(200, Cuts(ByteArrayInputStream(v1), 10_000)) }, wait = {})
        // Responde 200 (todo el archivo) aunque se le pida desde el 10.000: se reescribe desde el principio, no se pega.
        assertEquals(Outcome.Ok, f.install(z, { _, _ -> Fetch(200, ByteArrayInputStream(v1)) }))
        assertArrayEquals(v1, f.installed().single().file.readBytes())
    }

    @Test fun descarga_danada_noSeInstalaYSeBorra() {
        val f = ZoneFiles(tmp.root)
        val z = zone(v1, sha = hex(v2))
        val r = f.install(z, Server(v1)::open)
        assertTrue(r is Outcome.Failed)
        assertTrue((r as Outcome.Failed).why.contains("SHA-256"))
        assertTrue(f.installed().isEmpty())
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun descarga_masGrandeDeLoAnunciado_seCorta() {
        val f = ZoneFiles(tmp.root)
        val z = zone(v1).copy(bytes = 1000)
        assertTrue(f.install(z, Server(v1)::open) is Outcome.Failed)
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun descarga_servidorQueNoLaTiene_noReintenta() {
        val f = ZoneFiles(tmp.root)
        var calls = 0
        val r = f.install(zone(v1), { _, _ -> calls++; Fetch(404, ByteArrayInputStream(ByteArray(0))) })
        assertTrue(r is Outcome.Failed)
        assertEquals(1, calls)
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun descarga_cancelada_guardaLoBajadoSinInstalar() {
        val f = ZoneFiles(tmp.root)
        var stop = false
        val r = f.install(zone(v1), Server(v1)::open, progress = { if (it >= 50_000) stop = true }, cancelled = { stop })
        assertEquals(Outcome.Cancelled, r)
        assertTrue(f.installed().isEmpty())
        assertTrue(f.partial()["barranquilla"]!! in 50_000L until v1.size.toLong())
        f.discard("barranquilla")
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun actualizar_reemplazaLaVersionVieja() {
        val f = ZoneFiles(tmp.root)
        f.install(zone(v1), Server(v1)::open)
        val old = f.installed().single().file
        // Mientras baja la nueva, la vieja sigue instalada.
        f.install(zone(v2), { _, _ -> Fetch(200, Cuts(ByteArrayInputStream(v2), 5_000)) }, wait = {})
        assertEquals(old, f.installed().single().file)
        assertEquals(Outcome.Ok, f.install(zone(v2), Server(v2)::open))
        val now = f.installed().single()
        assertEquals(hex(v2), now.zone.sha256)
        assertArrayEquals(v2, now.file.readBytes())
        assertFalse(old.exists())
        assertEquals(setOf(now.file.name, "zona-barranquilla.json"), tmp.root.list()!!.toSet())
    }

    @Test fun borrar_quitaLaZona() {
        val f = ZoneFiles(tmp.root)
        f.install(zone(v1), Server(v1)::open)
        f.delete("barranquilla")
        assertTrue(f.installed().isEmpty())
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun limpiar_quitaArchivosSinZonaYPedazosDeOtraVersion() {
        val f = ZoneFiles(tmp.root)
        f.install(zone(v1), Server(v1)::open)
        // Un paquete sin su ficha (la app se cerró justo entre los dos pasos) y una ficha a medio escribir.
        tmp.newFile("bogota-012345678901.pmtiles").writeBytes(ByteArray(10))
        tmp.newFile("zona-bogota.json.tmp").writeText("{")
        // Una ficha cuyo paquete ya no está no cuenta como instalada.
        tmp.newFile("zona-cartagena.json").writeText(ZoneFilesTestData.meta("cartagena", "cartagena-dddddddddddd.pmtiles"))
        // El catálogo guardado (y el que se está escribiendo) no son de las zonas: no se tocan.
        tmp.newFile("catalogo.json").writeText("{}")
        tmp.newFile("catalogo.json.tmp").writeText("{")
        f.cleanup()
        assertTrue(java.io.File(tmp.root, "catalogo.json").exists())
        assertTrue(java.io.File(tmp.root, "catalogo.json.tmp").exists())
        java.io.File(tmp.root, "catalogo.json").delete(); java.io.File(tmp.root, "catalogo.json.tmp").delete()
        assertEquals(listOf("barranquilla"), f.installed().map { it.zone.id })
        assertEquals(setOf(f.installed().single().file.name, "zona-barranquilla.json"), tmp.root.list()!!.toSet())
        // Al bajar otra versión, el pedazo de la versión anterior se borra.
        f.install(zone(v2), { _, _ -> Fetch(200, Cuts(ByteArrayInputStream(v2), 5_000)) }, wait = {})
        tmp.newFile("barranquilla-ffffffffffff.pmtiles.part").writeBytes(ByteArray(7))
        f.install(zone(v2), Server(v2)::open)
        assertFalse(tmp.root.list()!!.any { it.endsWith(".part") })
    }

    @Test fun pedazo_soloCuentaElDeEsaVersion() {
        val f = ZoneFiles(tmp.root)
        f.install(zone(v1), { _, _ -> Fetch(200, Cuts(ByteArrayInputStream(v1), 5_000)) }, wait = {})
        assertEquals(5_000L, f.partialOf(zone(v1)))
        // Si el catálogo ya trae otra versión, lo bajado de la vieja no sirve: se empieza de cero.
        assertEquals(0L, f.partialOf(zone(v2)))
    }

    @Test fun ocupado_sumaZonasYPedazos() {
        val f = ZoneFiles(tmp.root)
        f.install(zone(v1), Server(v1)::open)
        f.install(zone(v2), { _, _ -> Fetch(200, Cuts(ByteArrayInputStream(v2), 5_000)) }, wait = {})
        assertEquals(v1.size + 5_000L, f.bytes())
    }
}

private object ZoneFilesTestData {
    fun meta(id: String, file: String) = """{"id":"$id","nombre":"$id","lugar":"","buscar":"","recuadro":[-75.57,10.30,-75.43,10.46],"zoom":[0,14],
        "bytes":10,"sha256":"${"d".repeat(64)}","datos":"2026-11-22","url":"https://example.org/$id.pmtiles","archivo":"$file","instalada":1}"""
}
