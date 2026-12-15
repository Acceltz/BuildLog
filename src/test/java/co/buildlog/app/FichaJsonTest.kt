package co.buildlog.app

import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * 0.20.0: la ficha `.json` que sube junto a cada PDF de informe, para que la app de escritorio de la oficina lea el informe sin
 * abrir el PDF ([ReportJson]). Campos en español sin tildes; nada de rutas del teléfono ni de otros informes. La huella no cambia
 * (eso lo cuida HuellaTest, sin tocarlo).
 */
class FichaJsonTest {
    private val bogota = ZoneId.of("America/Bogota")
    private val dia = 1_765_719_000_000L // 2025-12-14 08:30 en Bogotá
    private val ahora = dia + 2 * 3_600_000L // 10:30

    private val informe = ReportE(id = 7, groupId = 3, title = "Informe diario", createdAt = dia, tags = "SST,Cierre de vía")
    private val info = ProjectInfo(entity = "IDU", contract = "IDU-123-2025", contractor = "Consorcio Vías", town = "Bogotá")

    private fun ficha(items: List<ItemE>, r: ReportE = informe, p: ProjectInfo = info, role: String = "Residente SST",
                      date: (ItemE) -> Long = { it.createdAt }): String =
        ReportJson.build(r, items, pdf = "Informe diario - 2025-12-14 1030.pdf", project = "Calle 8", folder = "PROYECTO CRA 9",
            info = p, author = "Juan", role = role, appVersion = "0.20.0", appCode = 27, now = ahora, zone = bogota, date = date)

    private fun foto(id: Long, pos: Int) =
        ItemE(id = id, reportId = 7, position = pos, type = "photo", title = "Foto $id", photo = "fotos/f$id.jpg", createdAt = dia + id * 60_000L)

    private fun texto(id: Long, pos: Int, title: String, body: String = "", status: String = "", station: String = "", kind: String = "") =
        ItemE(id = id, reportId = 7, position = pos, type = "text", title = title, body = body, status = status, station = station, kind = kind)

    @Test fun camposYTipos() {
        val items = listOf(
            texto(10, 0, "Datos generales", "Frente: calzada norte"),
            foto(11, 1).copy(lat = 4.6097, lon = -74.0817, station = "K0+120", note = "Cerramiento completo"),
            foto(12, 2).copy(status = Finding.OPEN, beforeId = 5, station = "K0+140", kind = "SST|Trabajo en alturas sin protección"),
        )
        val json = ficha(items)
        val o = JSONObject(json)
        assertTrue("con sangría de 2", json.contains("\n  \"formato\""))
        assertEquals("buildlog-informe", o.getString("formato"))
        assertEquals(1, o.get("version"))
        assertEquals("0.20.0", o.getJSONObject("app").getString("version"))
        assertEquals(27L, o.getJSONObject("app").getLong("versionCode"))
        assertTrue(o.getJSONObject("app").get("versionCode") is Number)
        assertEquals("Calle 8", o.getString("proyecto"))
        assertEquals("PROYECTO CRA 9", o.getString("carpeta"))
        assertEquals("IDU-123-2025", o.getString("contrato"))
        assertEquals("IDU", o.getString("entidad"))
        assertEquals("Consorcio Vías", o.getString("contratista"))
        assertEquals("Bogotá", o.getString("municipio"))
        assertFalse("lo vacío del proyecto no va", o.has("interventoria"))
        assertFalse(o.has("sigla"))

        val inf = o.getJSONObject("informe")
        assertEquals(7L, inf.getLong("id"))
        assertTrue(inf.get("id") is Number)
        assertEquals("Informe diario", inf.getString("titulo"))
        assertEquals("2025-12-14", inf.getString("fecha"))
        assertEquals("Informe diario - 2025-12-14 1030.pdf", inf.getString("pdf"))
        assertEquals(listOf("SST", "Cierre de vía"), strings(inf.getJSONArray("componentes")))

        assertEquals("Juan", o.getString("autor"))
        assertEquals("Residente SST", o.getString("rol"))
        assertEquals("2025-12-14T10:30:00-05:00", o.getString("generado"))

        val fotos = o.getJSONArray("fotos")
        assertEquals("solo las fotos, no los textos", 2, fotos.length())
        val f1 = fotos.getJSONObject(0)
        assertEquals(11L, f1.getLong("id"))
        assertEquals("Foto 11\nCerramiento completo", f1.getString("texto"))
        assertEquals("K0+120", f1.getString("abscisa"))
        assertEquals(4.6097, f1.getDouble("lat"), 0.0)
        assertEquals(-74.0817, f1.getDouble("lon"), 0.0)
        assertEquals("2025-12-14T08:41:00-05:00", f1.getString("fecha"))
        assertEquals("", f1.getString("hallazgo"))
        assertTrue("sin «antes»: null", f1.has("antes") && f1.isNull("antes"))
        val f2 = fotos.getJSONObject(1)
        assertEquals(Finding.OPEN, f2.getString("hallazgo"))
        assertEquals(5L, f2.getLong("antes"))

        val hz = o.getJSONArray("hallazgos")
        assertEquals(1, hz.length())
        val h = hz.getJSONObject(0)
        assertEquals(12L, h.getLong("id"))
        assertEquals(Finding.OPEN, h.getString("estado"))
        assertEquals("Foto 12", h.getString("texto"))
        assertEquals("K0+140", h.getString("abscisa"))
        assertEquals("SST", h.getString("componente"))
        assertEquals("Trabajo en alturas sin protección", h.getString("tipo"))
        assertTrue(h.isNull("lat") && h.isNull("lon"))
        assertEquals(listOf(12L), longs(h.getJSONArray("fotos")))
    }

    @Test fun informeSinFotos() {
        val o = JSONObject(ficha(listOf(texto(10, 0, "Solo texto", "Nada que mostrar")), r = informe.copy(tags = ""),
            p = ProjectInfo(), role = ""))
        assertEquals(0, o.getJSONArray("fotos").length())
        assertEquals(0, o.getJSONArray("hallazgos").length())
        assertEquals(0, o.getJSONObject("informe").getJSONArray("componentes").length())
        assertEquals("sin directorio, el rol va vacío", "", o.getString("rol"))
        for (k in listOf("contrato", "entidad", "contratista", "interventoria", "municipio", "sigla")) assertFalse(k, o.has(k))
    }

    @Test fun fotoSinGps_null() {
        val f = JSONObject(ficha(listOf(foto(11, 0), foto(12, 1).copy(lat = 4.6))))
            .getJSONArray("fotos")
        for (n in 0 until f.length()) {
            val x = f.getJSONObject(n)
            assertTrue("lat presente y null", x.has("lat") && x.isNull("lat"))
            assertTrue("lon presente y null", x.has("lon") && x.isNull("lon"))
        }
    }

    @Test fun fotoSinFecha_null_yLaFechaQueDaLaApp() {
        val vieja = foto(11, 0).copy(createdAt = 0)
        assertTrue(JSONObject(ficha(listOf(vieja))).getJSONArray("fotos").getJSONObject(0).isNull("fecha"))
        // En la app, las fotos viejas toman la fecha del archivo (ItemShare.date): la ficha usa la que le pasen.
        val f = JSONObject(ficha(listOf(vieja), date = { dia })).getJSONArray("fotos").getJSONObject(0)
        assertEquals("2025-12-14T08:30:00-05:00", f.getString("fecha"))
    }

    @Test fun hallazgoSinFoto_yConFotosDeSuTexto() {
        val items = listOf(
            texto(20, 0, "Andén roto", "Frente al colegio", status = Finding.PROGRESS, station = "K1+010"),
            texto(21, 1, "Otro hallazgo sin fotos", status = Finding.CLOSED),
            foto(22, 2).copy(parentId = 20),
            foto(23, 3).copy(parentId = 20),
            foto(24, 4),
        )
        val hz = JSONObject(ficha(items)).getJSONArray("hallazgos")
        assertEquals(2, hz.length())
        val a = hz.getJSONObject(0)
        assertEquals(20L, a.getLong("id"))
        assertEquals(Finding.PROGRESS, a.getString("estado"))
        assertEquals("Andén roto\nFrente al colegio", a.getString("texto"))
        assertEquals("K1+010", a.getString("abscisa"))
        assertEquals("", a.getString("componente"))
        assertEquals("", a.getString("tipo"))
        assertEquals("las fotos debajo del texto", listOf(22L, 23L), longs(a.getJSONArray("fotos")))
        val b = hz.getJSONObject(1)
        assertEquals(21L, b.getLong("id"))
        assertEquals(0, b.getJSONArray("fotos").length())
        assertTrue(b.isNull("lat"))
    }

    @Test fun textosConComillasSaltosYEmojis() {
        val raro = "Muro \"A\" del K0+100\nsegunda línea \\ con barra 👷‍♂️🚧 y ñ"
        val r = informe.copy(title = raro, tags = "SST,\"Otro\" 🚧")
        val o = JSONObject(ficha(listOf(foto(11, 0).copy(title = raro, station = raro)), r = r, p = info.copy(contract = raro)))
        assertEquals(raro, o.getJSONObject("informe").getString("titulo"))
        assertEquals(listOf("SST", "\"Otro\" 🚧"), strings(o.getJSONObject("informe").getJSONArray("componentes")))
        assertEquals(raro, o.getString("contrato"))
        val f = o.getJSONArray("fotos").getJSONObject(0)
        assertEquals(raro, f.getString("texto"))
        assertEquals(raro, f.getString("abscisa"))
    }

    /** Revisión final 0.20.0: la oficina sabe si el PDF que acompaña la ficha es este informe tal cual o no. */
    @Test fun pdfAlDia_dichoEnLaFicha() {
        assertTrue(JSONObject(ficha(listOf(foto(1, 0)))).getJSONObject("informe").getBoolean("pdfAlDia"))
        val viejo = ReportJson.build(informe, listOf(foto(1, 0)), pdf = "x.pdf", project = "Calle 8", folder = "P", info = info,
            author = "Juan", role = "", appVersion = "0.20.0", appCode = 27, now = ahora, zone = bogota, pdfMatches = false)
        assertFalse(JSONObject(viejo).getJSONObject("informe").getBoolean("pdfAlDia"))
    }

    @Test fun laRutaJson_saleDeLaDelPdf() {
        val pdf = TeamRules.reportPath("/P/Informes/Juan", "Informe diario", "2025-12-14 1030")
        assertEquals("/P/Informes/Juan/Informe diario - 2025-12-14 1030.json", TeamRules.jsonPath(pdf))
        // Un título que termina en «.pdf» no confunde: solo cambia la extensión del final.
        val raro = TeamRules.reportPath("/P/Juan", "Acta.pdf", "s")
        assertEquals("/P/Juan/Acta.pdf - s.json", TeamRules.jsonPath(raro))
    }

    @Test fun sinRutasDelTelefonoNiOtrosInformes() {
        val f = foto(11, 0).copy(photo = "/data/user/0/co.buildlog.app/files/fotos/IMG_20251214_083000.jpg",
            ann = "[{\"t\":\"flecha\"}]")
        val ajeno = foto(99, 1).copy(reportId = 8, title = "De otro informe")
        val json = ficha(listOf(f, ajeno))
        for (x in listOf("IMG_20251214", "co.buildlog.app", "/data/", "flecha", "De otro informe")) assertFalse(x, json.contains(x))
        val o = JSONObject(json)
        assertEquals(1, o.getJSONArray("fotos").length())
    }

    private fun strings(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
    private fun longs(a: JSONArray) = (0 until a.length()).map { a.getLong(it) }
}
