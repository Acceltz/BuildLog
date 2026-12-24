package co.buildlog.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import co.buildlog.app.photos.ShotE
import co.buildlog.app.sketch.El
import co.buildlog.app.sketch.Kind
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Purpose
import co.buildlog.app.sketch.SketchStore
import java.io.File
import java.io.IOException

/**
 * Pruebas en el teléfono con el motor de PDF real y una nube falsa.
 * Todo va aislado: base de datos en memoria, preferencias con prefijo «prueba_» y archivos en cache/prueba.
 * Los datos reales del usuario no se leen ni se tocan.
 *
 * Correr SIN desinstalar la app (connectedAndroidTest la desinstala y borra los datos):
 *   adb install -r build/outputs/apk/debug/app-debug.apk   (es «BuildLog pruebas», co.buildlog.app.debug: no la app real)
 *   adb install -r build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 *   adb shell am instrument -w co.buildlog.app.debug.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class SyncDeviceTest {
    private val prefsNames = listOf("team", "sync", "proyectos", "pdf", "empresa")

    /** Contexto aislado: mismas fuentes y recursos de la app, pero preferencias y archivos propios de la prueba. */
    private class Isolated(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("prueba_$name", mode)
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }

    /**
     * Nube falsa: carpetas configurables y registro de lo que se sube (validando que cada archivo sea lo que dice su nombre: PDF,
     * DXF o LandXML). Las sesiones de subida (videos) guardan los bytes y validan el offset como Dropbox; [failAfter] corta la red
     * después de N trozos. Las fichas `.json` de los informes (0.20.0) van aparte, en [fichas]: [uploads] sigue contando solo PDF,
     * DXF, LandXML y videos; [all] es todo lo subido en orden.
     */
    private class FakeCloud(var folders: MutableList<String>) : Cloud {
        val uploads = mutableListOf<String>()
        val fichas = mutableListOf<String>()
        val all = mutableListOf<String>()
        val bytes = HashMap<String, ByteArray>()
        var failUploads = false
        /** Las subidas cuya ruta tiene este texto las rechaza Dropbox (409: ese archivo no, los demás sí). */
        var reject: String? = null
        /** Solo las fichas `.json` cuya ruta tiene este texto las rechaza Dropbox (409); su PDF sí se aceptaría. */
        var rejectJson: String? = null
        /** Subidas simples que quedan antes de cortar la red (-1 = sin límite). */
        var uploadsLeft = -1
        var failAfter = -1
        var chunks = 0
        private val sessions = HashMap<String, java.io.ByteArrayOutputStream>()
        override fun folders() = folders.toList()
        override fun upload(path: String, f: File) {
            if (failUploads || uploadsLeft == 0) throw IOException("sin red (simulado)")
            reject?.let { if (path.contains(it)) Dropbox.verdict(409, """{"error_summary": "path/disallowed_name/.."}""") }
            if (path.endsWith(".json")) rejectJson?.let { if (path.contains(it)) Dropbox.verdict(409, """{"error_summary": "path/disallowed_name/.."}""") }
            if (uploadsLeft > 0) uploadsLeft--
            val text = f.readBytes()
            all += path
            if (path.endsWith(".json")) { // la ficha del informe: JSON que se lee, del formato de BuildLog
                assertEquals("una ficha de BuildLog", ReportJson.FORMAT, org.json.JSONObject(String(text, Charsets.UTF_8)).getString("formato"))
                fichas += path
                bytes[path] = text
                return
            }
            when (path.substringAfterLast('.').lowercase()) {
                "pdf" -> { assertEquals("lo subido debe ser un PDF", "%PDF-", String(text, 0, 5)); assertTrue("PDF con contenido", f.length() > 1000) }
                "dxf" -> assertTrue("un DXF", String(text).contains("SECTION") && String(text).contains("EOF"))
                "xml" -> assertTrue("un LandXML", String(text).contains("<LandXML"))
                else -> fail("no se esperaba subir $path")
            }
            uploads += path
            bytes[path] = text
        }
        private fun net() {
            if (failUploads || (failAfter >= 0 && chunks >= failAfter)) throw IOException("sin red (simulado)")
            chunks++
        }
        override fun start(data: ByteArray, len: Int): String {
            net()
            val id = "s${sessions.size + 1}-${System.nanoTime()}"
            sessions[id] = java.io.ByteArrayOutputStream().apply { write(data, 0, len) }
            return id
        }
        private fun at(session: String, offset: Long) = (sessions[session] ?: throw Cloud.SessionGone()).also {
            if (it.size().toLong() != offset) throw Cloud.WrongOffset(it.size().toLong())
        }
        override fun append(session: String, offset: Long, data: ByteArray, len: Int) { net(); at(session, offset).write(data, 0, len) }
        override fun finish(session: String, offset: Long, data: ByteArray, len: Int, path: String) {
            net()
            val b = at(session, offset).apply { write(data, 0, len) }
            sessions.remove(session)
            all += path
            uploads += path
            bytes[path] = b.toByteArray()
        }
    }

    private lateinit var base: Context
    private lateinit var root: File
    private lateinit var c: Isolated
    private lateinit var db: Db
    private lateinit var dao: AppDao
    private val team get() = TeamConfig("abcde12345fghij", "x".repeat(40), "Prueba", member = "Juan")

    @Before fun setUp() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "prueba").apply { deleteRecursively(); mkdirs() }
        c = Isolated(base, root)
        clearPrefs()
        db = Room.inMemoryDatabaseBuilder(base, Db::class.java).build()
        dao = db.dao()
    }

    @After fun tearDown() {
        db.close()
        clearPrefs()
        prefsNames.forEach { base.deleteSharedPreferences("prueba_$it") }
        root.deleteRecursively()
    }

    /** Vacía en memoria y en disco (commit, no apply): borrar el archivo no basta, Android guarda una copia en memoria. */
    private fun clearPrefs() = prefsNames.forEach { c.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }

    private fun photo(name: String): String {
        val b = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(70, 130, 180)) }
        Img.file(c, name).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return name
    }

    private suspend fun group(name: String) = dao.insertGroup(GroupE(name = name, createdAt = System.currentTimeMillis()))
    private suspend fun report(gid: Long, title: String): Long {
        val r = dao.insertReport(ReportE(groupId = gid, title = title, createdAt = System.currentTimeMillis()))
        dao.insertItem(ItemE(reportId = r, position = 0, type = "photo", title = "Foto prueba", photo = photo("p$r.jpg"), note = "nota"))
        dao.insertItem(ItemE(reportId = r, position = 1, type = "text", title = "Texto", body = "Párrafo con tildes: ñandú, acción."))
        return r
    }
    private suspend fun groupNamed(n: String) = dao.allGroups().single { it.name == n }
    private fun sync(cloud: FakeCloud, t: TeamConfig = team, metered: Boolean = false) = runBlocking { Sync.run(c, t, dao, cloud, metered) }

    @Test fun dosSincronizacionesALaVez_subenUnaSolaVez() = runBlocking {
        // La automática y «Sincronizar ahora» pueden coincidir: sin candado, las dos subían el mismo informe.
        report(group("PROYECTO A"), "Informe A")
        val cloud = FakeCloud(mutableListOf("PROYECTO A"))
        val a = async(Dispatchers.Default) { Sync.run(c, team, dao, cloud) }
        val b = async(Dispatchers.Default) { Sync.run(c, team, dao, cloud) }
        assertEquals(1, a.await().uploaded + b.await().uploaded)
        assertEquals(1, cloud.uploads.size)
        assertEquals("no se repite la obra", 1, dao.allGroups().count { it.name == "PROYECTO A" })
    }

    @Test fun pdf_seGeneraEnUnProcesoNuevo() = runBlocking {
        // Antes de la versión 1.3 esto fallaba: las fuentes se cargaban antes de decirle a PdfBox dónde estaban.
        val g = group("Obra PDF")
        val r = report(g, "Informe PDF")
        val out = File(c.cacheDir, "x.pdf")
        PdfExporter(c, PdfSettings()).export("Obra PDF", dao.allReports().single { it.id == r }, dao.itemsOf(r), into = out)
        assertTrue(out.length() > 1000)
        assertEquals("%PDF-", out.readText(Charsets.ISO_8859_1).take(5))
    }

    private fun pdfText(f: File): Pair<Int, String> {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(c)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { d -> return d.numberOfPages to com.tom_roush.pdfbox.text.PDFTextStripper().getText(d) }
    }

    @Test fun pdf_conEmpresaLogoYPaginaXdeY() = runBlocking {
        CompanyStore.save(c, CompanyInfo(name = "Constructora Ejemplo", nit = "123.456.789-0", phone = "300 123 4567",
            author = "Ing. Juan Pérez", footer = "Interventoría Cra 9"))
        val logo = Bitmap.createBitmap(400, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.argb(200, 230, 120, 20)) }
        CompanyStore.logo(c).outputStream().use { logo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val g = group("Obra")
        val r = dao.insertReport(ReportE(groupId = g, title = "Informe semanal", createdAt = 0))
        repeat(6) { k -> dao.insertItem(ItemE(reportId = r, position = k, type = "photo", title = "Foto $k", photo = photo("e$k.jpg"))) }
        val out = File(c.cacheDir, "e.pdf")
        PdfExporter(c, PdfSettings(layout = "FOUR")).export("Obra", dao.allReports().single(), dao.itemsOf(r), into = out)
        val (pages, txt) = pdfText(out)
        assertEquals("portada + 2 páginas de 4 fotos", 3, pages)
        for (s in listOf("Constructora Ejemplo", "NIT 123.456.789-0", "Elaborado por: Ing. Juan Pérez", "Interventoría Cra 9", "Página 2 de 3", "Página 3 de 3"))
            assertTrue("falta «$s» en el PDF", txt.contains(s))
        assertFalse("la portada no lleva número", txt.contains("Página 1 de 3"))
        // Sin «X de Y» y sin encabezado.
        CompanyStore.save(c, CompanyInfo(name = "Constructora Ejemplo", header = false))
        CompanyStore.removeLogo(c)
        PdfExporter(c, PdfSettings(layout = "FOUR", pageTotal = false, cover = false)).export("Obra", dao.allReports().single(), dao.itemsOf(r), into = out)
        val (p2, t2) = pdfText(out)
        assertEquals(2, p2)
        assertTrue(t2.contains("Página 2") && !t2.contains(" de 2"))
        assertFalse("sin encabezado ni portada no sale la empresa", t2.contains("Constructora Ejemplo"))
    }

    @Test fun proyectoNuevo_creaObraYNoSubeObrasSinProyecto() = runBlocking {
        val propia = group("Carrera 9 Bogotá")
        report(propia, "Informe del ingeniero")
        val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9"))
        val res = sync(cloud)
        assertEquals(1, res.created)
        assertTrue("no se sube nada sin proyecto", cloud.uploads.isEmpty())
        assertEquals(listOf("Carrera 9 Bogotá"), res.unlinked)
        assertEquals("PROYECTO CRA 9", Projects.projectOf(c, groupNamed("PROYECTO CRA 9").id))
        assertNull(Projects.projectOf(c, propia))
    }

    @Test fun obraConMismoNombre_seVinculaYSube_unaSolaVez() = runBlocking {
        val g = group("Proyecto Cra 9")
        report(g, "Informe diario")
        val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9"))
        val res = sync(cloud)
        assertEquals(0, res.created)
        assertEquals(1, cloud.uploads.size)
        assertTrue(cloud.uploads[0], cloud.uploads[0].matches(Regex("/PROYECTO CRA 9/Informes/Juan/Informe diario - \\d{4}-\\d\\d-\\d\\d \\d{4}\\.pdf")))
        assertEquals("sin cambios no se vuelve a subir", 1, sync(cloud).let { cloud.uploads.size })
    }

    /** 0.32.0: lo que sube de verdad lleva la clave del informe (la misma cada vez) y el hilo de un hallazgo entre dos informes. */
    @Test fun fichaCompleta_claveFijaYHiloEntreInformes() = runBlocking {
        val g = group("PROYECTO CRA 9")
        val r1 = report(g, "Uno"); val r2 = report(g, "Dos")
        val h = dao.insertItem(FindingTrail.next(null, ItemE(reportId = r1, position = 2, type = "text", title = "Zanja", status = Finding.OPEN), "Juan", System.currentTimeMillis()))
        dao.insertItem(ItemE(reportId = r2, position = 2, type = "text", title = "Zanja", status = Finding.CLOSED, beforeId = h))
        dao.insertItem(ItemE(reportId = r2, position = 3, type = "table", title = "Personal", body = TableData(listOf("Recurso", "Cantidad"), listOf(listOf("Oficiales", "4"))).json()))
        val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9"))
        assertEquals(2, sync(cloud).uploaded)
        fun ficha(t: String) = cloud.fichas.filter { "/$t - " in it }.map { org.json.JSONObject(String(cloud.bytes.getValue(it), Charsets.UTF_8)) }
        val uno = ficha("Uno").single(); val dos = ficha("Dos").single(); val clave = uno.getJSONObject("informe").getString("clave")
        assertEquals(36, clave.length); assertNotEquals(clave, dos.getJSONObject("informe").getString("clave"))
        val antes = dos.getJSONArray("hallazgos").getJSONObject(0).getJSONObject("antes")
        assertEquals(clave, antes.getString("clave")); assertEquals(r1, antes.getLong("informe")); assertEquals(h, antes.getLong("hallazgo"))
        assertEquals("Juan", uno.getJSONArray("hallazgos").getJSONObject(0).getJSONArray("historial").getJSONObject(0).getString("quien"))
        assertEquals("Oficiales", dos.getJSONArray("tablas").getJSONObject(0).getJSONArray("filas").getJSONArray(0).getString(0))
        // Cambia y sube otra vez: la misma clave. Sin cambios, nada.
        dao.insertItem(ItemE(reportId = r1, position = 5, type = "text", title = "Otro", body = "más")); assertEquals(1, sync(cloud).uploaded); assertEquals(0, sync(cloud).uploaded)
        assertEquals(setOf(clave), cloud.fichas.filter { "/Uno - " in it }.map { org.json.JSONObject(String(cloud.bytes.getValue(it), Charsets.UTF_8)).getJSONObject("informe").getString("clave") }.toSet())
    }

    /** 0.33.1: con mala señal, el informe que se cortó va de último y no frena a los livianos. */
    @Test fun elQueSeCorto_vaDeUltimo() = runBlocking {
        val g = group("PROYECTO CRA 9"); report(g, "Pesado"); report(g, "Liviano")
        val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9")); cloud.uploadsLeft = 1 // la ficha del primero, y se cae la red en su PDF
        runCatching { sync(cloud) }; assertTrue(cloud.uploads.isEmpty())
        cloud.uploadsLeft = -1; assertEquals(2, sync(cloud).uploaded)
        assertTrue(cloud.uploads.toString(), "Liviano" in cloud.uploads[0] && "Pesado" in cloud.uploads[1]); assertEquals(0, sync(cloud).uploaded)
    }

    /** 0.33.1: corregir el NIT y volver a generar decía «ya está en Dropbox» y allá seguía el PDF viejo. */
    @Test fun cambiarLaEmpresa_subeElPdfDeNuevo_soloAMano() = runBlocking {
        val g = group("PROYECTO CRA 9"); val r = report(g, "Informe"); val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9")); sync(cloud)
        val f = File(c.cacheDir, "x.pdf"); PdfExporter(c, SettingsStore.load(c)).export("PROYECTO CRA 9", dao.report(r)!!, dao.itemsOf(r), into = f)
        suspend fun sube() = Sync.uploadExport(c, r, f, plain = true, dao = dao, team = team, cloud = cloud)
        assertTrue(sube().startsWith("Este informe ya está")); CompanyStore.save(c, CompanyInfo(name = "Constructora", nit = "900"))
        assertEquals("la automática no vuelve a subir todo", 0, sync(cloud).uploaded); assertTrue(sube().startsWith("Subido")); assertEquals(2, cloud.uploads.size); assertTrue(sube().startsWith("Este informe ya está"))
    }

    @Test fun informeEditado_seSubeOtraVezComoArchivoNuevo() = runBlocking {
        val g = group("PROYECTO CRA 9")
        val r = report(g, "Informe")
        val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9"))
        sync(cloud)
        dao.insertItem(ItemE(reportId = r, position = 2, type = "text", body = "Nuevo párrafo"))
        sync(cloud)
        assertEquals(2, cloud.uploads.size)
    }

    @Test fun nombresParecidos_noSeMezclan() = runBlocking {
        val a = group("PROYECTO CRA 90"); report(a, "De la 90")
        val b = group("Cra 9"); report(b, "De la 9 pero mal nombrada")
        val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9", "PROYECTO CRA 90"))
        val res = sync(cloud)
        assertEquals("solo se crea la obra de CRA 9; la 90 ya existía", 1, res.created)
        assertEquals(1, cloud.uploads.size)
        assertTrue(cloud.uploads[0].startsWith("/PROYECTO CRA 90/"))
        assertEquals(listOf("Cra 9"), res.unlinked)
    }

    @Test fun adminCambiaMayusculas_siguenSubiendoAlMismoProyecto() = runBlocking {
        val g = group("PROYECTO CRA 9"); val r = report(g, "Informe")
        val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9"))
        sync(cloud)
        cloud.folders = mutableListOf("Proyecto Cra 9")
        dao.insertItem(ItemE(reportId = r, position = 2, type = "text", body = "cambio"))
        val res = sync(cloud)
        assertTrue(res.orphans.isEmpty())
        assertEquals("/Proyecto Cra 9/", cloud.uploads.last().substring(0, 16))
        assertEquals("no crea una obra duplicada", 1, dao.allGroups().size)
    }

    @Test fun adminSoloCambiaMayusculas_sinEditar_noVuelveASubir() = runBlocking {
        // Etapa 4 (hallazgo 9): la prueba de arriba edita antes; aquí no. El PDF sería idéntico: no se repite en Dropbox.
        val g = group("PROYECTO CRA 9"); val a = report(g, "Informe A"); val b = report(g, "Informe B")
        val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9"))
        assertEquals(2, sync(cloud).uploaded)
        // «B» como lo dejó la 0.16.0: subido, sin carpeta guardada (el nombre viejo sale de Projects.before).
        prefs().edit().remove("d_$b").commit()
        cloud.folders = mutableListOf("Proyecto Cra 9")
        val res = sync(cloud)
        assertEquals("no se vuelve a subir ninguno", 0, res.uploaded)
        assertEquals(2, cloud.uploads.size)
        assertTrue(res.orphans.isEmpty())
        assertEquals("Proyecto Cra 9", Projects.projectOf(c, g))
        assertEquals("PROYECTO CRA 9", Projects.before(c, g))
        assertEquals("queda al día con el nombre nuevo", 0, Sync.pending(c, dao)[g])
        assertEquals(0, sync(cloud).uploaded)
        // Un cambio de verdad sí sube, a la carpeta con el nombre nuevo.
        dao.insertItem(ItemE(reportId = a, position = 2, type = "text", body = "cambio"))
        assertEquals(1, sync(cloud).uploaded)
        assertTrue(cloud.uploads.last(), cloud.uploads.last().startsWith("/Proyecto Cra 9/Informes/Juan/Informe A - "))
    }

    @Test fun adminBorraORenombraLaCarpeta_avisaYNoSubeNiCreaLaCarpetaVieja() = runBlocking {
        val g = group("PROYECTO CRA 9"); val r = report(g, "Informe")
        val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9"))
        sync(cloud)
        cloud.folders = mutableListOf("CRA 9 TRAMO 1")
        dao.insertItem(ItemE(reportId = r, position = 2, type = "text", body = "cambio"))
        val res = sync(cloud)
        assertEquals(listOf("PROYECTO CRA 9"), res.orphans)
        assertEquals(1, cloud.uploads.size)
        assertTrue(res.message.contains("PROYECTO CRA 9"))
        // Al revincular a mano, se sube al proyecto nuevo.
        Projects.link(c, g, "CRA 9 TRAMO 1")
        val vieja = groupNamed("CRA 9 TRAMO 1") // la obra que se creó sola quedó libre
        assertNull(Projects.projectOf(c, vieja.id))
        sync(cloud)
        assertTrue(cloud.uploads.last(), cloud.uploads.last().startsWith("/CRA 9 TRAMO 1/Informes/Juan/"))
    }

    @Test fun todasLasSubidasVanACarpetasQueExisten() = runBlocking {
        for (n in listOf("A", "b", "Borrado", "Otro nombre")) report(group(n), "Inf $n")
        val cloud = FakeCloud(mutableListOf("A", "B", "Nuevo"))
        sync(cloud)
        for (p in cloud.uploads) assertTrue(p, p.split("/")[1] in cloud.folders)
        assertEquals(2, cloud.uploads.size)
    }

    @Test fun nombreDeIngenieroMalicioso_noSaleDelProyecto() = runBlocking {
        report(group("P"), "Inf")
        val cloud = FakeCloud(mutableListOf("P"))
        sync(cloud, team.copy(member = "../../Otro proyecto"))
        val parts = cloud.uploads.single().split("/")
        assertEquals(5, parts.size)
        assertEquals("P", parts[1])
        assertEquals("Informes", parts[2])
        assertFalse(parts.contains(".."))
    }

    @Test fun sinRed_noMarcaComoSubidoYReintenta() = runBlocking {
        report(group("P"), "Inf")
        val cloud = FakeCloud(mutableListOf("P")).apply { failUploads = true }
        assertThrows(IOException::class.java) { sync(cloud) }
        cloud.failUploads = false
        sync(cloud)
        assertEquals(1, cloud.uploads.size)
    }

    @Test fun informeQueDropboxRechaza_quedaFallidoYLosDemasSuben() = runBlocking {
        // Etapa 4 (hallazgo 7): un 409 fuera de las sesiones era «sin conexión»: se reintentaba todo sin fin y «Bueno» no subía.
        val g = group("P")
        val rechazado = report(g, "Rechazado"); report(g, "Bueno")
        val cloud = FakeCloud(mutableListOf("P")).apply { reject = "Rechazado" }
        val res = sync(cloud)
        assertEquals(1, res.uploaded)
        assertEquals(listOf("Rechazado"), res.failed)
        assertTrue(res.message, res.alert && res.message.contains("«Rechazado»"))
        assertTrue(cloud.uploads.single(), cloud.uploads.single().contains("/Bueno - "))
        // Desde Exportar, el mismo rechazo se dice tal cual (no «sin conexión») y no queda como subido.
        val pdf = File(c.cacheDir, "rechazado.pdf")
        PdfExporter(c, PdfSettings()).export("P", dao.report(rechazado)!!, dao.itemsOf(rechazado), into = pdf)
        val msg = Sync.uploadExport(c, rechazado, pdf, plain = true, dao = dao, team = team, cloud = cloud)
        assertTrue(msg, msg.startsWith("Dropbox no aceptó el archivo"))
        assertNull(prefs().getString("h_$rechazado", null))
        cloud.reject = null
        assertEquals("el rechazado se intenta otra vez en la próxima", 1, sync(cloud).uploaded)
    }

    // ---------- ficha .json junto al PDF (0.20.0) ----------

    @Test fun fichaJson_subeAntesQueSuPdf_enLaMismaRuta() = runBlocking {
        val r = report(group("P"), "Inf")
        val cloud = FakeCloud(mutableListOf("P"))
        assertEquals(1, sync(cloud).uploaded)
        assertEquals("primero la ficha y después su PDF", 2, cloud.all.size)
        val (json, pdf) = cloud.all
        assertTrue(json, json.matches(Regex("/P/Informes/Juan/Inf - \\d{4}-\\d\\d-\\d\\d \\d{4}\\.json")))
        assertEquals("la misma ruta, otra extensión", json.removeSuffix(".json") + ".pdf", pdf)
        assertEquals(listOf(json), cloud.fichas)
        assertEquals(listOf(pdf), cloud.uploads)
        val text = String(cloud.bytes[json]!!, Charsets.UTF_8)
        val o = org.json.JSONObject(text)
        assertEquals(pdf.substringAfterLast('/'), o.getJSONObject("informe").getString("pdf"))
        assertEquals(r, o.getJSONObject("informe").getLong("id"))
        assertEquals("Juan", o.getString("autor"))
        assertEquals(1, o.getJSONArray("fotos").length())
        assertFalse("sin rutas del teléfono", text.contains("p$r.jpg"))
        // «Subir a Dropbox» desde Exportar: también la ficha primero.
        val f = File(c.cacheDir, "inf.pdf")
        PdfExporter(c, SettingsStore.load(c)).export("P", dao.report(r)!!, dao.itemsOf(r), into = f)
        Sync.uploadExport(c, r, f, plain = false, dao = dao, team = team, cloud = cloud)
        assertEquals(4, cloud.all.size)
        assertTrue(cloud.all[2], cloud.all[2].endsWith(".json"))
        assertEquals(cloud.all[2].removeSuffix(".json") + ".pdf", cloud.all[3])
    }

    @Test fun fichaJsonQueNoSube_suPdfTampocoYNoQuedaComoSubido() = runBlocking {
        // Como un PDF que Dropbox rechaza (409): ese informe queda fallido y los demás suben con su ficha.
        val g = group("P")
        val malo = report(g, "Malo"); val bueno = report(g, "Bueno")
        val cloud = FakeCloud(mutableListOf("P")).apply { rejectJson = "/Malo - " }
        val res = sync(cloud)
        assertEquals(listOf("Malo"), res.failed)
        assertEquals(1, res.uploaded)
        assertTrue("sin ficha no sube el PDF", cloud.uploads.none { it.contains("/Malo - ") })
        assertTrue(cloud.uploads.single(), cloud.uploads.single().contains("/Bueno - "))
        assertTrue(cloud.fichas.single(), cloud.fichas.single().contains("/Bueno - "))
        assertNull("no queda como subido", prefs().getString("h_$malo", null))
        assertNotNull(prefs().getString("h_$bueno", null))
        // Desde Exportar, igual: se dice que Dropbox no lo aceptó y no sube el PDF.
        val f = File(c.cacheDir, "malo.pdf")
        PdfExporter(c, SettingsStore.load(c)).export("P", dao.report(malo)!!, dao.itemsOf(malo), into = f)
        val msg = Sync.uploadExport(c, malo, f, plain = true, dao = dao, team = team, cloud = cloud)
        assertTrue(msg, msg.startsWith("Dropbox no aceptó el archivo"))
        assertEquals(1, cloud.uploads.size)
        assertNull(prefs().getString("h_$malo", null))
        // Cuando Dropbox la acepta, suben las dos.
        cloud.rejectJson = null
        assertEquals(1, sync(cloud).uploaded)
        assertEquals(2, cloud.fichas.size)
        assertEquals(2, cloud.uploads.size)
        assertNotNull(prefs().getString("h_$malo", null))
    }

    @Test fun informeVacio_noSeSube() = runBlocking {
        val g = group("P")
        dao.insertReport(ReportE(groupId = g, title = "Vacío", createdAt = 0))
        val cloud = FakeCloud(mutableListOf("P"))
        sync(cloud)
        assertTrue(cloud.uploads.isEmpty())
    }

    @Test fun sinNombreDeIngeniero_noHaceNada() = runBlocking {
        report(group("P"), "Inf")
        val cloud = FakeCloud(mutableListOf("P"))
        val res = sync(cloud, team.copy(member = ""))
        assertEquals(0, res.uploaded)
        assertTrue(cloud.uploads.isEmpty())
    }

    @Test fun desvincularAMano_noSeVuelveAVincularSola() = runBlocking {
        val g = group("P"); report(g, "Inf")
        val cloud = FakeCloud(mutableListOf("P"))
        sync(cloud)
        Projects.link(c, g, null)
        val res = sync(cloud)
        assertNull(Projects.projectOf(c, g))
        assertEquals(0, res.created)
        assertEquals(listOf("P"), res.unlinked)
    }

    @Test fun obraEnLaPapelera_conservaSuProyectoYAlRestaurarSigueSubiendo() = runBlocking {
        val g = group("PROYECTO CRA 9"); val r = report(g, "Informe")
        val cloud = FakeCloud(mutableListOf("PROYECTO CRA 9"))
        sync(cloud)
        assertEquals(1, cloud.uploads.size)
        dao.updateGroup(dao.group(g)!!.copy(deletedAt = System.currentTimeMillis()))
        val res = sync(cloud)
        assertEquals("no crea otra obra con su nombre", 0, res.created)
        assertTrue(dao.allGroups().isEmpty())
        assertEquals("PROYECTO CRA 9", Projects.projectOf(c, g))
        assertTrue(res.orphans.isEmpty() && res.unlinked.isEmpty())
        dao.updateGroup(dao.group(g)!!.copy(deletedAt = 0))
        dao.insertItem(ItemE(reportId = r, position = 2, type = "text", body = "cambio"))
        assertEquals("restaurada, sigue subiendo", 1, sync(cloud).uploaded)
        assertTrue(cloud.uploads.last().startsWith("/PROYECTO CRA 9/"))
    }

    // ---------- «Subir a Dropbox» desde la hoja del PDF (2.3) ----------
    @Test fun subirDesdeExportar_vaAlProyectoVinculadoYNoSeDuplica() = runBlocking {
        val g = group("PROYECTO B")
        val cloud = FakeCloud(mutableListOf("PROYECTO B"))
        Projects.import(c, dao, cloud.folders())              // vincula la carpeta con el proyecto del mismo nombre
        val r = report(g, "Informe exportado")
        val pdf = File(c.cacheDir, "exportado.pdf")
        PdfExporter(c, SettingsStore.load(c)).export("PROYECTO B", dao.report(r)!!, dao.itemsOf(r), into = pdf)
        val msg = Sync.uploadExport(c, r, pdf, plain = true, dao = dao, team = team, cloud = cloud)
        assertTrue(msg, msg.startsWith("Subido a Dropbox"))
        assertEquals(1, cloud.uploads.size)
        assertTrue(cloud.uploads[0], cloud.uploads[0].matches(Regex("/PROYECTO B/Informes/Juan/Informe exportado - \\d{4}-\\d\\d-\\d\\d \\d{4}\\.pdf")))
        assertTrue(msg, msg.endsWith("PROYECTO B / Informes / Juan"))
        val again = Sync.uploadExport(c, r, pdf, plain = true, dao = dao, team = team, cloud = cloud)
        assertTrue(again, again.contains("ya está en Dropbox"))
        assertEquals(0, sync(cloud).uploaded)                // la sincronización sabe que ya se subió
        assertEquals(1, cloud.uploads.size)
        // Con otros informes o PDF agregados no es «el informe»: se sube igual, como archivo nuevo.
        Sync.uploadExport(c, r, pdf, plain = false, dao = dao, team = team, cloud = cloud)
        assertEquals(2, cloud.uploads.size)
    }

    @Test fun subirDesdeExportar_unPdfQueYaNoEstaAlDia_noQuedaComoSubido() = runBlocking {
        // Etapa 4 (hallazgo 2): el PDF se armó antes de que la cola de la cámara guardara las últimas fotos. Sube, pero la huella
        // (que sí las tiene) no se guarda: la sincronización sube después el informe completo.
        val g = group("P")
        val cloud = FakeCloud(mutableListOf("P"))
        Projects.import(c, dao, cloud.folders())
        val r = report(g, "Informe")
        val pdf = File(c.cacheDir, "viejo.pdf")
        PdfExporter(c, SettingsStore.load(c)).export("P", dao.report(r)!!, dao.itemsOf(r), into = pdf)
        val msg = Sync.uploadExport(c, r, pdf, plain = true, dao = dao, team = team, cloud = cloud, fresh = { false })
        assertTrue(msg, msg.startsWith("Subido a Dropbox"))
        assertNull("no queda como subido", prefs().getString("h_$r", null))
        assertEquals("la sincronización sube el completo", 1, sync(cloud).uploaded)
        assertEquals(2, cloud.uploads.size)
    }

    @Test fun subirDesdeExportar_sinEquipoOSinProyecto_noSubeYExplica() = runBlocking {
        val propia = group("Carpeta sin proyecto")
        val r = report(propia, "Informe")
        val pdf = File(c.cacheDir, "e.pdf")
        PdfExporter(c, PdfSettings()).export("Carpeta sin proyecto", dao.report(r)!!, dao.itemsOf(r), into = pdf)
        val cloud = FakeCloud(mutableListOf("PROYECTO B"))
        assertTrue(Sync.uploadExport(c, r, pdf, true, dao, team = null, cloud = cloud).contains("no está en un equipo"))
        assertTrue(Sync.uploadExport(c, r, pdf, true, dao, team = team.copy(member = ""), cloud = cloud).contains("Falta tu nombre"))
        assertTrue(Sync.uploadExport(c, r, pdf, true, dao, team = team, cloud = cloud).contains("no está vinculado a una carpeta"))
        cloud.failUploads = true
        Projects.import(c, dao, listOf("Carpeta sin proyecto"))
        cloud.folders = mutableListOf("Carpeta sin proyecto")
        assertTrue(Sync.uploadExport(c, r, pdf, true, dao, team = team, cloud = cloud).startsWith("Sin conexión"))
        assertTrue(cloud.uploads.isEmpty())
        assertNull("si falla no queda como subido", c.getSharedPreferences("sync", Context.MODE_PRIVATE).getString("h_$r", null))
    }

    // ---------- etapa 2 («Nube»): carpetas por tipo, planos emitidos y videos ----------

    private fun prefs() = c.getSharedPreferences("sync", Context.MODE_PRIVATE)

    @Test fun informeSubidoAntes_sigueEnLaCarpetaDeAntesYNoSeVuelveASubir() = runBlocking {
        val g = group("P")
        val viejo = report(g, "Viejo"); report(g, "Nuevo")
        val cloud = FakeCloud(mutableListOf("P"))
        Projects.import(c, dao, cloud.folders())
        // Como lo dejó la 0.16.0: subido (la huella al día), sin carpeta guardada.
        val fp = Sync.fingerprint("P" + '\u0001' + "P", dao.report(viejo)!!, dao.itemsOf(viejo), SettingsStore.load(c),
            dao.itemsOfGroup(g).associateBy { it.id })
        prefs().edit().putString("h_$viejo", fp).commit()
        sync(cloud)
        assertEquals("cambiar de estructura no vuelve a subir lo ya subido", 1, cloud.uploads.size)
        assertTrue(cloud.uploads[0], cloud.uploads[0].startsWith("/P/Informes/Juan/Nuevo - "))
        // El viejo cambia: su nueva versión va a la carpeta de antes, y sigue ahí.
        dao.insertItem(ItemE(reportId = viejo, position = 2, type = "text", body = "cambio"))
        sync(cloud)
        assertTrue(cloud.uploads.last(), cloud.uploads.last().startsWith("/P/Juan/Viejo - "))
        dao.insertItem(ItemE(reportId = viejo, position = 3, type = "text", body = "otro cambio"))
        sync(cloud)
        assertTrue(cloud.uploads.last(), cloud.uploads.last().startsWith("/P/Juan/Viejo - "))
        assertEquals(3, cloud.uploads.size)
    }

    @Test fun informeCambiado_vaALaMismaCarpetaAunqueCambieElNombreDelIngeniero() = runBlocking {
        val g = group("P"); val r = report(g, "Diario")
        val cloud = FakeCloud(mutableListOf("P"))
        sync(cloud)
        assertTrue(cloud.uploads.last().startsWith("/P/Informes/Juan/Diario - "))
        dao.insertItem(ItemE(reportId = r, position = 2, type = "text", body = "cambio"))
        report(g, "Otro")
        sync(cloud, team.copy(member = "Juan Pérez"))
        assertEquals(3, cloud.uploads.size)
        // (en el mismo minuto la ruta es la misma: Dropbox le pondría « (1)»)
        assertEquals("el informe sigue en su carpeta", 2, cloud.uploads.count { it.startsWith("/P/Informes/Juan/Diario - ") })
        assertTrue("lo nuevo va con el nombre nuevo", cloud.uploads.any { it.startsWith("/P/Informes/Juan Pérez/Otro - ") })
    }

    /** Un esquema local (sin mapa: no pide internet) del proyecto [gid], con un andén y un eje (el eje lleva LandXML). */
    private fun sketch(gid: Long?, title: String = "Andén norte", axis: Boolean = true): co.buildlog.app.sketch.Sketch {
        val s = SketchStore.create(c, title, if (gid == null) "" else "P", groupId = gid)
        val els = listOf(El(1, Kind.WALK, listOf(P(0.0, 0.0), P(30.0, 0.0)), "Andén 1", w = 2.0)) +
            if (axis) listOf(El(2, Kind.AXIS, listOf(P(0.0, 5.0), P(30.0, 5.0)), "Eje 1")) else emptyList()
        return s.copy(els = els).also { SketchStore.save(c, it) }
    }

    @Test fun planoEmitido_subePdfDxfYLandXmlUnaVezPorRevision() = runBlocking {
        val g = group("P")
        val cloud = FakeCloud(mutableListOf("P"))
        val d = sketch(g)
        var res = sync(cloud)
        assertEquals("un borrador no sube", 0, res.plans)
        assertTrue(cloud.uploads.isEmpty())
        val e1 = SketchStore.issue(c, d, Purpose.RECORD, "")
        res = sync(cloud)
        assertEquals(1, res.plans)
        assertTrue(res.message, res.message.startsWith("Se subió 1 plano"))
        assertEquals(listOf("pdf", "dxf", "xml"), cloud.uploads.map { it.substringAfterLast('.') })
        val head = "/P/Planos/Juan/${e1.plan.number} - Andén norte - Rev 1."
        for (u in cloud.uploads) assertTrue(u, u.startsWith(head))
        assertTrue("el DXF lleva el eje", String(cloud.bytes[head + "dxf"]!!).contains("ALINEAMIENTO"))
        assertTrue("el LandXML lleva el eje", String(cloud.bytes[head + "xml"]!!).contains("Eje 1"))
        assertEquals("una sola vez", 0, sync(cloud).plans)
        // Cambiarlo lo vuelve borrador (Rev 2): no sube nada hasta emitirla.
        SketchStore.save(c, e1.copy(title = "Andén norte ampliado"))
        assertEquals(0, sync(cloud).plans)
        SketchStore.issue(c, SketchStore.load(c, d.id)!!, Purpose.EXECUTION, "Más largo")
        assertEquals(1, sync(cloud).plans)
        assertEquals(6, cloud.uploads.size)
        assertTrue(cloud.uploads.last(), cloud.uploads.last().startsWith("/P/Planos/Juan/${e1.plan.number} - Andén norte ampliado - Rev 2."))
    }

    @Test fun planoSinEjesNiPuntos_noLlevaLandXml() = runBlocking {
        val g = group("P")
        val cloud = FakeCloud(mutableListOf("P"))
        SketchStore.issue(c, sketch(g, "Zapatas", axis = false), Purpose.RECORD, "")
        sync(cloud)
        assertEquals(listOf("pdf", "dxf"), cloud.uploads.map { it.substringAfterLast('.') })
    }

    @Test fun planoQueSeCorta_noRepiteLoYaSubido() = runBlocking {
        val g = group("P")
        val cloud = FakeCloud(mutableListOf("P"))
        SketchStore.issue(c, sketch(g), Purpose.RECORD, "")
        cloud.uploadsLeft = 1 // sube el PDF y se corta en el DXF
        assertThrows(IOException::class.java) { sync(cloud) }
        assertEquals(1, cloud.uploads.size)
        cloud.uploadsLeft = -1
        assertEquals(1, sync(cloud).plans)
        assertEquals(listOf("pdf", "dxf", "xml"), cloud.uploads.map { it.substringAfterLast('.') })
    }

    @Test fun planoSinCarpetaOSinProyecto_noSubeYAvisa() = runBlocking {
        val q = group("Q") // no existe en Dropbox
        val cloud = FakeCloud(mutableListOf("P"))
        SketchStore.issue(c, sketch(q), Purpose.RECORD, "")
        SketchStore.issue(c, sketch(null, "Suelto"), Purpose.RECORD, "")
        val res = sync(cloud)
        assertTrue(cloud.uploads.isEmpty())
        assertEquals(listOf("Q"), res.unlinked)
        assertEquals(1, res.plansLoose)
        assertTrue(res.message, res.message.contains("1 plano emitido sin proyecto"))
        assertFalse(res.ok)
    }

    /** Un video de [size] bytes en un archivo del teléfono, con su fila de DCIM ([folder], proyecto [gid]). */
    private suspend fun video(gid: Long?, name: String, size: Int, folder: String = "P"): Pair<Long, ByteArray> {
        val data = ByteArray(size) { (it * 31 + 7).toByte() }
        val f = File(c.cacheDir, name).apply { writeBytes(data) }
        val id = db.shots().insert(ShotE(uri = android.net.Uri.fromFile(f).toString(), folder = folder, name = name,
            takenAt = System.currentTimeMillis(), groupId = gid))
        return id to data
    }

    @Test fun video_subeEnTrozosAVideosUnaSolaVez() = runBlocking {
        val g = group("P")
        val cloud = FakeCloud(mutableListOf("P"))
        val (_, data) = video(g, "BuildLog_20261213_150000_123.mp4", 9_000_000)
        val res = sync(cloud)
        assertEquals(1, res.videos)
        assertTrue(res.message, res.message.startsWith("Se subió 1 video"))
        val path = "/P/Videos/Juan/BuildLog_20261213_150000_123.mp4"
        assertArrayEquals(data, cloud.bytes[path])
        assertEquals("3 trozos de 4 MiB como máximo", 3, cloud.chunks)
        assertEquals("una sola vez", 0, sync(cloud).videos)
        assertEquals(listOf(path), cloud.uploads)
    }

    @Test fun video_cortado_sigueDondeIba() = runBlocking {
        val g = group("P")
        val cloud = FakeCloud(mutableListOf("P"))
        val (_, data) = video(g, "v.mp4", 9_000_000)
        cloud.failAfter = 2 // sube dos trozos y se corta la red
        val cut = sync(cloud)
        assertTrue(cut.cut)
        assertEquals(0, cut.videos)
        assertEquals(1, cut.videoHalf)
        assertTrue(cut.message, cut.message.contains("1 video a medias"))
        cloud.failAfter = -1
        val res = sync(cloud)
        assertEquals(1, res.videos)
        assertEquals("solo el trozo que faltaba", 3, cloud.chunks)
        assertArrayEquals(data, cloud.bytes["/P/Videos/Juan/v.mp4"])
    }

    @Test fun video_soloWifi_esperaConDatosMoviles() = runBlocking {
        val g = group("P"); report(g, "Informe")
        val cloud = FakeCloud(mutableListOf("P"))
        video(g, "v.mp4", 1000)
        val res = sync(cloud, metered = true) // «Solo con Wi‑Fi» viene activo
        assertEquals("el informe sí sube", 1, res.uploaded)
        assertEquals(0, res.videos)
        assertEquals(1, res.videoWifi)
        assertTrue(res.message, res.message.contains("1 video espera Wi‑Fi"))
        assertTrue("esperar Wi‑Fi no es un error", res.ok)
        assertEquals(1, cloud.uploads.size)
        // Sin «Solo con Wi‑Fi», sube también con datos.
        assertEquals(1, sync(cloud, team.copy(wifiOnly = false), metered = true).videos)
        assertEquals(0, sync(cloud, metered = false).videos)
    }

    @Test fun video_sinProyectoOSinCarpeta_noSubeYAvisa() = runBlocking {
        val q = group("Q")
        val cloud = FakeCloud(mutableListOf("P"))
        video(null, "suelto.mp4", 1000, folder = "Sin proyecto")
        video(q, "q.mp4", 1000, folder = "Q")
        val res = sync(cloud)
        assertTrue(cloud.uploads.isEmpty())
        assertEquals(1, res.videosLoose)
        assertEquals(listOf("Q"), res.unlinked)
        assertTrue(res.message, res.message.contains("1 video sin proyecto"))
    }

    @Test fun video_queYaNoEsta_noFrenaLosDemasNiAvisa() = runBlocking {
        val g = group("P")
        val cloud = FakeCloud(mutableListOf("P"))
        // Borrado de la galería (en Android 13+ su fila queda): no hay nada que subir ni que avisar.
        db.shots().insert(ShotE(uri = android.net.Uri.fromFile(File(c.cacheDir, "no-existe.mp4")).toString(), folder = "P",
            name = "no-existe.mp4", takenAt = 1, groupId = g))
        val (_, data) = video(g, "bueno.mp4", 5000)
        val res = sync(cloud)
        assertEquals(1, res.videos)
        assertEquals(0, res.unreadable)
        assertEquals("Se subió 1 video", res.message)
        assertArrayEquals(data, cloud.bytes["/P/Videos/Juan/bueno.mp4"])
    }

    @Test fun video_conLaDireccionDeOtroArchivo_noSeSube() = runBlocking {
        // Etapa 4 (hallazgo 8): restaurada la copia en otro teléfono, la dirección guardada puede ser otro video (uno de WhatsApp).
        // Se subía a Videos/<ingeniero> con el nombre del de BuildLog. Ahora solo sube si el archivo se llama como el guardado.
        val g = group("P")
        val cloud = FakeCloud(mutableListOf("P"))
        val ajeno = File(c.cacheDir, "VID-20261213-WA0001.mp4").apply { writeBytes(ByteArray(5000) { 1 }) }
        db.shots().insert(ShotE(uri = android.net.Uri.fromFile(ajeno).toString(), folder = "P", name = "BuildLog_20261213_150000_123.mp4",
            takenAt = 1, groupId = g))
        val (_, data) = video(g, "bueno.mp4", 5000)
        val res = sync(cloud)
        assertEquals(listOf("/P/Videos/Juan/bueno.mp4"), cloud.uploads)
        assertArrayEquals(data, cloud.bytes["/P/Videos/Juan/bueno.mp4"])
        assertEquals(1, res.videos)
        assertEquals("no es un error que avisar", 0, res.unreadable)
        assertEquals("Se subió 1 video", res.message)
    }

    @Test fun video_queNoSePuedeLeer_avisaYLosDemasSiguen() = runBlocking {
        val g = group("P")
        val cloud = FakeCloud(mutableListOf("P"))
        // Una carpeta con nombre de video: se abre, pero leerla falla.
        val dir = File(c.cacheDir, "carpeta.mp4").apply { deleteRecursively(); mkdirs() }
        db.shots().insert(ShotE(uri = android.net.Uri.fromFile(dir).toString(), folder = "P", name = "carpeta.mp4", takenAt = 1, groupId = g))
        video(g, "bueno.mp4", 5000)
        val res = sync(cloud)
        assertEquals(1, res.videos)
        assertEquals(1, res.unreadable)
        assertTrue(res.message, res.message.contains("1 video no se pudo leer"))
        assertFalse(res.ok)
        assertFalse("no queda avisando siempre en el Inicio", res.alert)
        assertEquals(listOf("/P/Videos/Juan/bueno.mp4"), cloud.uploads)
    }

    // ---------- «Sin subir» del Inicio ----------

    @Test fun sinSubir_cuentaTambienLosCambiadosDespuesDeSubir() = runBlocking {
        val g = group("P"); val a = report(g, "A"); report(g, "B")
        val cloud = FakeCloud(mutableListOf("P"))
        assertEquals("nunca subidos", 2, Sync.pending(c, dao)[g])
        sync(cloud)
        assertEquals(0, Sync.pending(c, dao)[g])
        dao.insertItem(ItemE(reportId = a, position = 2, type = "text", body = "cambio"))
        assertEquals("el que cambió después de subirse", 1, Sync.pending(c, dao)[g])
        sync(cloud)
        assertEquals(0, Sync.pending(c, dao)[g])
        // Cambiar opciones del PDF cambia la huella de todos: los dos vuelven a quedar por subir (como en la sincronización).
        SettingsStore.save(c, SettingsStore.load(c).copy(paper = "CARTA"))
        assertEquals(2, Sync.pending(c, dao)[g])
    }
}
