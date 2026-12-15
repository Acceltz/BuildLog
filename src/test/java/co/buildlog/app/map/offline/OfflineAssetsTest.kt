package co.buildlog.app.map.offline

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Mapas sin internet (tarea 1.11): lo que tools/mapas/recortar.py dejó en src/main/assets/mapa sirve para armar el estilo.
 * Si se vuelve a correr el guion y OpenFreeMap cambió el estilo Liberty (otra fuente, otras letras, otros íconos), esto avisa
 * antes de que el mapa sin internet salga en blanco en el teléfono. Sin esos archivos (APK sin mapa sin internet) se salta.
 */
class OfflineAssetsTest {
    private val dir = File("src/main/assets/mapa")
    private val style = File(dir, "liberty.json")
    private val zonas = listOf(
        Local("barranquilla", "/data/user/0/co.buildlog.app/files/mapas/barranquilla-e447fd3be697.pmtiles", Box(-74.95, 10.85, -74.72, 11.10), 14),
        Local("colombia", "/data/user/0/co.buildlog.app/files/mapas/colombia-398b6a13ba12.pmtiles", Box(-82.0, -4.3, -66.8, 13.6), 8))

    private fun layers(s: JSONObject) = s.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    @Test fun estiloReal_quedaSinInternetYConSusFuentes() {
        assumeTrue("sin assets/mapa (aún no se corrió tools/mapas/recortar.py)", style.isFile)
        val raw = style.readText()
        val s = JSONObject(OfflineStyle.build(raw, zonas))
        assertFalse("nada del estilo armado debe apuntar a internet", s.toString().contains("http"))
        val sources = s.getJSONObject("sources").keys().asSequence().toSet()
        assertEquals(setOf("zona-barranquilla", "zona-colombia"), sources)
        for (l in layers(s)) if (l.has("source")) assertTrue(l.getString("id"), l.getString("source") in sources)
        // Cada capa de datos de Liberty sale para alguna zona (la base de lejos o la ciudad de cerca).
        val data = layers(JSONObject(raw)).filter { it.optString("source") == "openmaptiles" }.map { it.getString("id") }
        val out = layers(s).map { it.getString("id").substringBefore('@') }.toSet()
        assertTrue("Liberty sin capas de la fuente openmaptiles", data.size > 50)
        assertEquals(emptyList<String>(), data.filter { it !in out })
    }

    @Test fun letrasEIconos_estanTodosLosQuePideElEstilo() {
        assumeTrue("sin assets/mapa", style.isFile)
        val s = JSONObject(style.readText())
        val stacks = layers(s).mapNotNull { it.optJSONObject("layout")?.optJSONArray("text-font") }
            .map { a -> (0 until a.length()).joinToString(",") { a.getString(it) } }.toSet() + "Noto Sans Bold"
        for (st in stacks) for (r in listOf("0-255", "256-511", "8192-8447"))
            assertTrue("falta la letra $st/$r", File(dir, "fuentes/$st/$r.pbf").let { it.isFile && it.length() > 0 })
        val sprite = s.getString("sprite").substringAfterLast('/')
        for (suf in listOf(".json", ".png", "@2x.json", "@2x.png"))
            assertTrue("falta el ícono $sprite$suf", File(dir, "sprites/$sprite$suf").let { it.isFile && it.length() > 0 })
    }

    /**
     * Sin internet y sin zonas, el fondo liso no traía letras y el mapa no mostraba el número de fotos de cada grupo (etapa 3).
     * Ahora lleva las letras del APK y la cuenta usa una fuente que está ahí (los números van en 0-255).
     */
    @Test fun fondoLiso_conLetrasParaElNumeroDeLosGrupos() {
        val s = JSONObject(co.buildlog.app.map.MapLayers.OFFLINE)
        assertEquals(OfflineStyle.GLYPHS, s.optString("glyphs"))
        assertTrue(File(dir, "fuentes/${co.buildlog.app.map.MapLayers.COUNT_FONT}/0-255.pbf").isFile)
    }

    @Test fun catalogoDelApk_todasLasZonasSonValidas() {
        val f = File(dir, "zonas.json")
        assumeTrue("sin assets/mapa/zonas.json", f.isFile)
        val raw = JSONObject(f.readText()).getJSONArray("zonas").length()
        val c = Zones.parse(f.readText(), "https://github.com/Acceltz/BuildLog/releases/download/mapas/zonas.json")!!
        assertEquals("alguna zona del catálogo tiene datos malos y la app la saltaría", raw, c.zones.size)
        assertTrue(c.zones.all { it.url.startsWith("https://github.com/Acceltz/BuildLog/releases/download/mapas/") })
    }
}
