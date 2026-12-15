package co.buildlog.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Pruebas de la versión 1.4 en el teléfono: migración de la base de datos, imagen para compartir y diseños del PDF.
 * Igual que SyncDeviceTest: todo aislado (base en memoria, preferencias «prueba_», archivos en cache/prueba2) y sin connectedAndroidTest.
 */
@RunWith(AndroidJUnit4::class)
class FeaturesDeviceTest {
    private val prefsNames = listOf("pdf", "empresa", "formatos", "plantillas")

    private class Isolated(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("prueba_$name", mode)
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }

    private val migrationDb = "prueba_migracion.db" // nombre propio: nunca toca la base real (informes.db)

    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), Db::class.java)

    private lateinit var base: Context
    private lateinit var root: File
    private lateinit var c: Isolated
    private lateinit var db: Db
    private lateinit var dao: AppDao

    @Before fun setUp() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "prueba2").apply { deleteRecursively(); mkdirs() }
        c = Isolated(base, root)
        prefsNames.forEach { c.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        db = Room.inMemoryDatabaseBuilder(base, Db::class.java).build()
        dao = db.dao()
    }

    @After fun tearDown() {
        db.close()
        prefsNames.forEach { c.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit(); base.deleteSharedPreferences("prueba_$it") }
        base.deleteDatabase(migrationDb)
        root.deleteRecursively()
    }

    // ---------- migración ----------
    @Test fun migracion1a2_conservaLosDatosYPoneValoresPorDefecto() {
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 1).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'obra', 100)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'y', 200)")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann) VALUES (1, 1, 0, 'photo', 'uffb', '', 'a.jpg', 'nota', '[]')")
            close()
        }
        val m = helper.runMigrationsAndValidate(migrationDb, 2, true, Db.MIGRATION_1_2)
        m.query("SELECT title, photo, note, fullPage, createdAt FROM items WHERE id = 1").use { cur ->
            assertTrue(cur.moveToFirst())
            assertEquals("uffb", cur.getString(0)); assertEquals("a.jpg", cur.getString(1)); assertEquals("nota", cur.getString(2))
            assertEquals(0, cur.getInt(3)); assertEquals(0L, cur.getLong(4))
        }
        m.query("SELECT name FROM groups").use { cur -> assertTrue(cur.moveToFirst()); assertEquals("obra", cur.getString(0)) }
        m.close()
    }

    // ---------- datos de prueba ----------
    private fun photo(name: String, w: Int = 1200, h: Int = 900): String {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(70, 130, 180)) }
        Img.file(c, name).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return name
    }

    private suspend fun reportWith(vararg items: ItemE): Pair<ReportE, List<ItemE>> {
        val g = dao.insertGroup(GroupE(name = "Obra prueba", createdAt = 1))
        val r = dao.insertReport(ReportE(groupId = g, title = "Informe diseños", createdAt = System.currentTimeMillis()))
        items.forEachIndexed { k, it -> dao.insertItem(it.copy(reportId = r, position = k)) }
        return dao.allReports().single { it.id == r } to dao.itemsOf(r)
    }

    private fun ph(n: Int, full: Boolean = false, created: Long = 0) =
        ItemE(reportId = 0, position = 0, type = "photo", title = "Título $n", photo = photo("f$n.jpg"), note = "Nota $n", fullPage = full, createdAt = created)

    private class Pdf(val pages: Int, val text: String, val landscape: List<Boolean>)

    private fun pdf(s: PdfSettings, vararg items: ItemE, lookup: Map<Long, ItemE> = emptyMap()): Pdf = runBlocking {
        val (r, list) = reportWith(*items)
        val out = File(c.cacheDir, "d${System.nanoTime()}.pdf")
        PdfExporter(c, s).export("Obra prueba", r, list, into = out, lookup = lookup)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(out).use { d ->
            Pdf(d.numberOfPages, com.tom_roush.pdfbox.text.PDFTextStripper().getText(d), d.pages.map { it.mediaBox.width > it.mediaBox.height })
        }
    }

    private val sinPortada = PdfSettings(cover = false)

    // ---------- diseños ----------
    @Test fun cuadricula2x2_cuatroPorPagina() {
        val p = pdf(sinPortada.copy(layout = "GRID"), ph(1), ph(2), ph(3), ph(4), ph(5))
        assertEquals(2, p.pages)
        assertTrue(p.landscape.none { it })
        for (n in 1..5) assertTrue("falta Foto $n", p.text.contains("Foto $n"))
    }

    @Test fun ladoALado_dosPorPaginaHorizontal() {
        val p = pdf(sinPortada.copy(layout = "SIDE"), ph(1), ph(2), ph(3), ph(4), ph(5))
        assertEquals(3, p.pages)
        assertTrue("todas horizontales", p.landscape.all { it })
    }

    @Test fun tresPorPagina() {
        assertEquals(2, pdf(sinPortada.copy(layout = "THREE"), ph(1), ph(2), ph(3), ph(4)).pages)
        assertEquals(1, pdf(sinPortada.copy(layout = "THREE"), ph(1), ph(2), ph(3)).pages)
    }

    @Test fun textoEntreFotosDeLaCuadriculaVaDebajoDeLaFila() {
        val t = ItemE(reportId = 0, position = 0, type = "text", title = "Observación", body = "Texto entre fotos.")
        val p = pdf(sinPortada.copy(layout = "GRID"), ph(1), t, ph(2))
        // Las filas miden media página: tras el texto, la fila de la foto 2 ya no cabe y pasa a la página siguiente.
        assertEquals(2, p.pages)
        val a = p.text.indexOf("Foto 1"); val b = p.text.indexOf("Observación"); val d = p.text.indexOf("Foto 2")
        assertTrue("orden: foto 1, texto, foto 2 ($a, $b, $d)", a in 0 until b && b < d)
    }

    @Test fun paginaCompleta_vaSolaEnSuPagina() {
        assertEquals(1, pdf(sinPortada, ph(1), ph(2), ph(3)).pages)
        val p = pdf(sinPortada, ph(1), ph(2, full = true), ph(3))
        assertEquals(3, p.pages)
        assertTrue(p.text.contains("Foto 2 — Título 2"))
    }

    @Test fun camposOcultosYEtiquetaPropia() {
        val p = pdf(sinPortada.copy(photoNumber = false, photoTitle = false, notes = false), ph(1))
        assertFalse(p.text.contains("Foto 1")); assertFalse(p.text.contains("Título 1")); assertFalse(p.text.contains("Nota 1"))
        val q = pdf(sinPortada.copy(photoLabel = "Registro", layout = "GRID"), ph(1))
        assertTrue(q.text.contains("Registro 1")); assertFalse(q.text.contains("Foto 1"))
    }

    @Test fun fechaDeLaFoto() {
        val t = java.util.Calendar.getInstance().apply { set(2026, 11, 3, 9, 15) }.timeInMillis
        val p = pdf(sinPortada.copy(photoDate = true), ph(1, created = t))
        assertTrue(p.text, p.text.contains("03/12/2026 09:15"))
        assertFalse(pdf(sinPortada, ph(2, created = t)).text.contains("03/12/2026 09:15"))
    }

    // ---------- compartir un elemento ----------
    private fun reddish(b: Bitmap): Int {
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return px.count { Color.red(it) > 180 && Color.green(it) < 90 && Color.blue(it) < 90 }
    }

    @Test fun imagenParaCompartir_infoYAnotaciones() {
        val ann = AnnJson.write(listOf(Ann("rect", Color.RED, listOf(0.25f, 0.25f, 0.75f, 0.75f))))
        val i = ph(1, created = System.currentTimeMillis()).copy(ann = ann)
        val sola = ItemShare.render(c, i, info = false, annotations = false, maxDim = 800)!!
        val conInfo = ItemShare.render(c, i, info = true, annotations = false, maxDim = 800)!!
        val conAnn = ItemShare.render(c, i, info = false, annotations = true, maxDim = 800)!!
        assertEquals(800, sola.width); assertEquals(600, sola.height)
        assertTrue("la información agrega una franja debajo", conInfo.height > sola.height)
        assertEquals(sola.height, conAnn.height)
        assertEquals(0, reddish(sola))
        assertTrue("las anotaciones se dibujan", reddish(conAnn) > 200)
        val f = ItemShare.file(c, i, info = true, annotations = true)!!
        assertTrue(f.exists() && f.length() > 1000 && f.name.endsWith(".jpg"))
    }

    @Test fun imagenParaCompartir_sinFotoDaNulo() {
        val i = ItemE(reportId = 0, position = 0, type = "photo", title = "x", photo = "no-existe.jpg")
        assertNull(ItemShare.render(c, i, info = true, annotations = true))
    }

    // ---------- 1.5: abscisa, GPS, seguimiento, hallazgos, sello ----------
    @Test fun migracion2a3_yDe1a3() {
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 1).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'obra', 100)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'y', 200)")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann) VALUES (1, 1, 0, 'photo', 'uffb', '', 'a.jpg', 'nota', '[]')")
            close()
        }
        val m = helper.runMigrationsAndValidate(migrationDb, 3, true, Db.MIGRATION_1_2, Db.MIGRATION_2_3)
        m.query("SELECT title, fullPage, station, lat, lon, beforeId, status FROM items WHERE id = 1").use { cur ->
            assertTrue(cur.moveToFirst())
            assertEquals("uffb", cur.getString(0)); assertEquals(0, cur.getInt(1)); assertEquals("", cur.getString(2))
            assertTrue(cur.isNull(3)); assertTrue(cur.isNull(4)); assertEquals(0L, cur.getLong(5)); assertEquals("", cur.getString(6))
        }
        m.close()
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 2).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'g', 1)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'r', 1)")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann, fullPage, createdAt) VALUES (5, 1, 0, 'text', 't', 'b', '', '', '[]', 1, 99)")
            close()
        }
        helper.runMigrationsAndValidate(migrationDb, 3, true, Db.MIGRATION_2_3).apply {
            query("SELECT fullPage, createdAt, status FROM items WHERE id = 5").use { cur ->
                assertTrue(cur.moveToFirst()); assertEquals(1, cur.getInt(0)); assertEquals(99L, cur.getLong(1)); assertEquals("", cur.getString(2))
            }
            close()
        }
    }

    @Test fun abscisaYGpsEnElPdf() {
        val i = ph(1).copy(station = "K0+120 costado derecho", lat = 4.609710, lon = -74.081750)
        val p = pdf(sinPortada, i)
        assertTrue(p.text, p.text.contains("Abscisa: K0+120 costado derecho"))
        assertFalse("GPS apagado por defecto", p.text.contains("4.609710"))
        val q = pdf(sinPortada.copy(photoGps = true, stationLabel = "PR"), ph(2).copy(station = "18+300", lat = 4.609710, lon = -74.081750))
        assertTrue(q.text.contains("PR: 18+300")); assertTrue(q.text.contains("GPS: 4.609710, -74.081750"))
        assertFalse(pdf(sinPortada.copy(photoStation = false), ph(3).copy(station = "K9")).text.contains("K9"))
    }

    @Test fun tablaDeHallazgosAlFinal() {
        val p = pdf(sinPortada, ph(1).copy(status = Finding.OPEN, station = "K1"), ph(2), ph(3).copy(status = Finding.CLOSED),
            ItemE(reportId = 0, position = 0, type = "text", title = "Andén roto", body = "x", status = Finding.PROGRESS))
        assertTrue(p.text.contains("Resumen de hallazgos"))
        assertTrue(p.text, p.text.contains("Abierto: 1 · En proceso: 1 · Cerrado: 1"))
        assertTrue(p.text.contains("Hallazgo: Abierto"))
        assertTrue(p.text.contains("Andén roto"))
        assertTrue(p.text.indexOf("Resumen de hallazgos") > p.text.indexOf("Título 3"))
        assertFalse(pdf(sinPortada, ph(4), ph(5)).text.contains("Resumen de hallazgos"))
        assertFalse(pdf(sinPortada.copy(findingsTable = false), ph(6).copy(status = Finding.OPEN)).text.contains("Resumen de hallazgos"))
    }

    @Test fun antesYDespues_conLaFotoAntesEnOtroInforme() {
        val antes = runBlocking {
            val (_, l) = reportWith(ph(1, created = 1_700_000_000_000).copy(title = "Sumidero tapado"))
            l.single()
        }
        val despues = ph(2).copy(title = "Sumidero limpio", beforeId = antes.id)
        val p = pdf(sinPortada, despues, lookup = mapOf(antes.id to antes))
        assertTrue(p.text, p.text.contains("ANTES") && p.text.contains("DESPUÉS"))
        assertTrue(p.text.contains("Sumidero limpio"))
        val sinPares = pdf(sinPortada.copy(pairs = false), despues.copy(id = 0), lookup = mapOf(antes.id to antes))
        assertFalse(sinPares.text.contains("ANTES"))
        // El «antes» ya no existe: sale como foto normal, sin fallar.
        assertFalse(pdf(sinPortada, ph(3).copy(beforeId = 999_999)).text.contains("ANTES"))
    }

    @Test fun selloSobreLaFoto() {
        val i = ph(1, created = System.currentTimeMillis()).copy(station = "K0+500", lat = 4.6, lon = -74.0)
        val st = PdfSettings(stamp = true)
        val lines = Stamp.lines(c, i, "Obra prueba", st)
        assertEquals(4, lines.size)
        assertTrue(lines[1] == "Obra prueba" && lines[2] == "Abscisa: K0+500" && lines[3].startsWith("GPS: 4.600000"))
        assertEquals(1, Stamp.lines(c, i, "Obra", st.copy(stampGroup = false, stampStation = false, stampGps = false)).size)
        val sin = ItemShare.render(c, i, info = false, annotations = false, maxDim = 800)!!
        val con = ItemShare.render(c, i, info = false, annotations = false, maxDim = 800, stamp = lines)!!
        // Esquina inferior derecha: el recuadro del sello la oscurece; la esquina de arriba queda igual.
        fun lum(b: Bitmap, x: Int, y: Int) = b.getPixel(x, y).let { Color.red(it) + Color.green(it) + Color.blue(it) }
        assertTrue(lum(con, 780, 590) < lum(sin, 780, 590) - 60)
        assertEquals(lum(sin, 10, 10), lum(con, 10, 10))
        // En el PDF no falla y la foto guardada no cambia.
        val before = Img.file(c, i.photo).readBytes().contentHashCode()
        assertEquals(1, pdf(sinPortada.copy(stamp = true), i).pages)
        assertEquals(before, Img.file(c, i.photo).readBytes().contentHashCode())
    }

    // ---------- 2.1: secciones con diseño propio ----------
    @Test fun migracion3a4_yDe1a4() {
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 3).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'g', 1)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'r', 1)")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann, fullPage, createdAt, station, beforeId, status) " +
                "VALUES (9, 1, 0, 'text', 'Avance', 'b', '', '', '[]', 0, 50, 'K0+100', 0, 'ABIERTO')")
            close()
        }
        helper.runMigrationsAndValidate(migrationDb, 4, true, Db.MIGRATION_3_4).apply {
            query("SELECT title, createdAt, station, status, layout FROM items WHERE id = 9").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Avance", cur.getString(0)); assertEquals(50L, cur.getLong(1)); assertEquals("K0+100", cur.getString(2))
                assertEquals("ABIERTO", cur.getString(3)); assertEquals("", cur.getString(4))
            }
            close()
        }
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 1).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'obra', 100)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'y', 200)")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann) VALUES (1, 1, 0, 'photo', 'uffb', '', 'a.jpg', 'nota', '[]')")
            close()
        }
        helper.runMigrationsAndValidate(migrationDb, 4, true, Db.MIGRATION_1_2, Db.MIGRATION_2_3, Db.MIGRATION_3_4).apply {
            query("SELECT photo, note, layout FROM items WHERE id = 1").use { cur ->
                assertTrue(cur.moveToFirst()); assertEquals("a.jpg", cur.getString(0)); assertEquals("nota", cur.getString(1)); assertEquals("", cur.getString(2))
            }
            close()
        }
    }

    @Test fun migracion4a5_filtroVacio() {
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 4).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'g', 1)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'r', 1)")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann, fullPage, createdAt, station, beforeId, status, layout) " +
                "VALUES (9, 1, 0, 'photo', 'Bache', '', 'a.jpg', 'n', '[]', 0, 50, 'K0+100', 0, 'ABIERTO', '')")
            close()
        }
        helper.runMigrationsAndValidate(migrationDb, 5, true, Db.MIGRATION_4_5).apply {
            query("SELECT title, photo, station, status, filter FROM items WHERE id = 9").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Bache", cur.getString(0)); assertEquals("a.jpg", cur.getString(1)); assertEquals("K0+100", cur.getString(2))
                assertEquals("ABIERTO", cur.getString(3)); assertEquals("", cur.getString(4))
            }
            close()
        }
    }

    @Test fun informesAgregadosYPdfAnexado() = runBlocking<Unit> {
        val (r, list) = reportWith(ph(1), ph(2))
        val (r2, list2) = reportWith(ItemE(reportId = 0, position = 0, type = "text", title = "Texto del segundo"), ph(3))
        // Un PDF de 2 páginas para anexar.
        val annex = File(c.cacheDir, "anexo${System.nanoTime()}.pdf")
        com.tom_roush.pdfbox.pdmodel.PDDocument().use { d -> repeat(2) { d.addPage(com.tom_roush.pdfbox.pdmodel.PDPage()) }; d.save(annex) }
        val out = File(c.cacheDir, "x${System.nanoTime()}.pdf")
        PdfExporter(c, sinPortada).export("Obra prueba", r, list, into = out, extra = listOf(r2 to list2),
            annex = listOf(PdfExporter.Annex("anexo.pdf") { annex.inputStream() }))
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(out).use { d ->
            val t = com.tom_roush.pdfbox.text.PDFTextStripper().getText(d)
            // 1: fotos 1-2 · 2: título del segundo informe, su texto y la foto 3 · 3 y 4: el anexo.
            assertEquals(4, d.numberOfPages)
            assertTrue(t.indexOf("Foto 2") < t.indexOf("Texto del segundo"))
            assertTrue(t.contains("Foto 3"))
        }
        annex.delete(); out.delete()
    }

    @Test fun filtroDeFotoCambiaLaImagenDelPdf() = runBlocking<Unit> {
        val (r, list) = reportWith(ph(1))
        fun bytes(l: List<ItemE>): Long {
            val out = File(c.cacheDir, "f${System.nanoTime()}.pdf")
            PdfExporter(c, sinPortada).export("Obra prueba", r, l, into = out)
            return out.length().also { out.delete() }
        }
        assertNotEquals(bytes(list), bytes(list.map { it.copy(filter = "BW") }))
        for ((k, _) in PhotoFilter.all) assertEquals(k.isEmpty(), PhotoFilter.matrix(k) == null)
    }

    private fun sec(title: String, layout: String) = ItemE(reportId = 0, position = 0, type = "text", title = title, body = "Texto de $title", layout = layout)

    @Test fun seccionesConDisenoPropio() {
        // General: 4 por página. «Sección A» = una por página (horizontales), «Sección B» = cuadrícula 2×2.
        val p = pdf(sinPortada, ph(1), ph(2), sec("Sección A", "FULL"), ph(3), ph(4), sec("Sección B", "GRID"), ph(5), ph(6), ph(7), ph(8))
        // 1: fotos 1-2 · 2: título A · 3 y 4: fotos 3 y 4 solas · 5: título B y fila 5-6 · 6: fila 7-8.
        assertEquals(6, p.pages)
        assertEquals(listOf(false, false, true, true, false, false), p.landscape)
        val idx = listOf("Foto 2", "Sección A", "Foto 3", "Sección B", "Foto 5").map { p.text.indexOf(it) }
        assertTrue("orden $idx", idx.all { it >= 0 } && idx == idx.sorted())
    }

    @Test fun textoSinSeccionNoCambiaNada() {
        val t = ItemE(reportId = 0, position = 0, type = "text", title = "Nota", body = "b")
        assertEquals(1, pdf(sinPortada, ph(1), t, ph(2)).pages)
    }

    // ---------- 2.3: portada, tipo de hallazgo, etiquetas y formato de entidad ----------
    @Test fun migracion5a6_portadaEtiquetasYTipoVacios() {
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 5).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'g', 1)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'Informe viejo', 7)")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann, fullPage, createdAt, station, beforeId, status, layout, filter) " +
                "VALUES (9, 1, 0, 'photo', 'Bache', '', 'a.jpg', 'n', '[]', 0, 50, 'K0+100', 0, 'ABIERTO', '', 'BW')")
            close()
        }
        helper.runMigrationsAndValidate(migrationDb, 6, true, Db.MIGRATION_5_6).apply {
            query("SELECT title, createdAt, coverId, tags FROM reports WHERE id = 1").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Informe viejo", cur.getString(0)); assertEquals(7L, cur.getLong(1))
                assertEquals(0L, cur.getLong(2)); assertEquals("", cur.getString(3))
            }
            query("SELECT title, status, filter, kind FROM items WHERE id = 9").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Bache", cur.getString(0)); assertEquals("ABIERTO", cur.getString(1)); assertEquals("BW", cur.getString(2))
                assertEquals("", cur.getString(3))
            }
            close()
        }
    }

    private fun images(d: com.tom_roush.pdfbox.pdmodel.PDDocument, page: Int): Int {
        val res = d.getPage(page).resources
        return res.xObjectNames.count { res.isImageXObject(it) }
    }

    @Test fun portadaConFotoYTipoDeHallazgoEnElPdf() = runBlocking<Unit> {
        val (r, list) = reportWith(ph(1).copy(status = Finding.OPEN, kind = "SST|Trabajo en alturas sin protección"), ph(2))
        val out = File(c.cacheDir, "p${System.nanoTime()}.pdf")
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(c)
        // Sin portada elegida: la portada no lleva foto.
        PdfExporter(c, PdfSettings(cover = true, findingsTable = true)).export("Obra prueba", r, list, into = out)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(out).use { d -> assertEquals(0, images(d, 0)) }
        // Con la foto 2 como portada: sale en la primera página.
        PdfExporter(c, PdfSettings(cover = true, findingsTable = true)).export("Obra prueba", r.copy(coverId = list[1].id), list, into = out)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(out).use { d ->
            assertEquals(1, images(d, 0))
            val t = com.tom_roush.pdfbox.text.PDFTextStripper().getText(d)
            assertTrue(t, t.contains("SST · Trabajo en alturas sin protección"))
        }
    }

    @Test fun formatoDeEntidad_nitYMembreteEnImagen() = runBlocking<Unit> {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(c)
        val idu = Formats.builtIn.first { it.id == "IDU" }
        Formats.activate(c, idu)
        val (r, list) = reportWith(ph(1))
        val out = File(c.cacheDir, "f${System.nanoTime()}.pdf")
        PdfExporter(c, sinPortada).export("Obra prueba", r, list, into = out)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(out).use { d ->
            val t = com.tom_roush.pdfbox.text.PDFTextStripper().getText(d)
            assertTrue(t, t.contains("NIT 899.999.081-6"))
            assertTrue(t, t.contains("INSTITUTO DE DESARROLLO URBANO"))
        }
        // Membrete: la franja de arriba de una «página» roja; con él, el encabezado es esa imagen y no el texto.
        val page = Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        Formats.saveHead(c, "IDU", page, 0.12f)
        Formats.activate(c, idu.copy(letterhead = true))
        assertTrue(CompanyStore.load(c).formImage)
        PdfExporter(c, sinPortada).export("Obra prueba", r, list, into = out)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(out).use { d ->
            val t = com.tom_roush.pdfbox.text.PDFTextStripper().getText(d)
            assertFalse(t, t.contains("NIT 899.999.081-6"))
            assertEquals("membrete + foto", 2, images(d, 0))
        }
        // Lo editado en el formato activo se guarda en la biblioteca.
        Formats.keepActive(c, CompanyStore.load(c).copy(formCode = "FO-PRUEBA"))
        assertEquals("FO-PRUEBA", Formats.byId(c, "IDU")!!.code)
    }

    // ---------- 2.4: fotos dentro de un texto ----------
    @Test fun migracion6a7_fotosSueltas() {
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 6).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'g', 1)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt, coverId, tags) VALUES (1, 1, 'r', 1, 9, 'SST')")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann, fullPage, createdAt, station, beforeId, status, layout, filter, kind) " +
                "VALUES (9, 1, 0, 'photo', 'Bache', '', 'a.jpg', 'n', '[]', 0, 50, 'K0+100', 0, 'ABIERTO', '', '', 'SST|EPP')")
            close()
        }
        helper.runMigrationsAndValidate(migrationDb, 7, true, Db.MIGRATION_6_7).apply {
            query("SELECT title, kind, parentId FROM items WHERE id = 9").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Bache", cur.getString(0)); assertEquals("SST|EPP", cur.getString(1)); assertEquals(0L, cur.getLong(2))
            }
            query("SELECT coverId, tags FROM reports WHERE id = 1").use { cur ->
                assertTrue(cur.moveToFirst()); assertEquals(9L, cur.getLong(0)); assertEquals("SST", cur.getString(1))
            }
            close()
        }
    }

    @Test fun migracion7a8_informeAbierto() {
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 7).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'g', 1)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt, coverId, tags) VALUES (1, 1, 'r', 1, 0, 'SST')")
            close()
        }
        helper.runMigrationsAndValidate(migrationDb, 8, true, Db.MIGRATION_7_8).apply {
            query("SELECT title, tags, closedAt FROM reports WHERE id = 1").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("r", cur.getString(0)); assertEquals("SST", cur.getString(1)); assertEquals(0L, cur.getLong(2))
            }
            close()
        }
    }

    @Test fun migracion8a9_nadaEnLaPapelera() {
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 8).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'g', 1)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt, coverId, tags, closedAt) VALUES (1, 1, 'r', 1, 0, 'SST', 5)")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann, fullPage, createdAt, station, lat, lon, beforeId, " +
                "status, layout, filter, kind, parentId) VALUES (3, 1, 0, 'photo', 'Muro', '', 'a.jpg', '', '[]', 0, 7, 'K0+1', 4.6, -74.0, 0, '', '', '', '', 0)")
            close()
        }
        helper.runMigrationsAndValidate(migrationDb, 9, true, Db.MIGRATION_8_9).apply {
            query("SELECT r.title, r.closedAt, r.deletedAt, g.deletedAt FROM reports r JOIN groups g ON g.id = r.groupId WHERE r.id = 1").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("r", cur.getString(0)); assertEquals(5L, cur.getLong(1)); assertEquals(0L, cur.getLong(2)); assertEquals(0L, cur.getLong(3))
            }
            // Rumbo, altitud y dirección de las fotos (cámara de BuildLog): vacíos en las fotos de antes.
            query("SELECT title, lat, heading, alt, address FROM items WHERE id = 3").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Muro", cur.getString(0)); assertEquals(4.6, cur.getDouble(1), 0.0)
                assertTrue(cur.isNull(2)); assertTrue(cur.isNull(3)); assertEquals("", cur.getString(4))
            }
            close()
        }
    }

    @Test fun migracion9a10_tablaDeFotosVaciaYLoDemasIgual() {
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 9).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'g', 1)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'r', 1)")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann, lat, lon) " +
                "VALUES (3, 1, 0, 'photo', 'Muro', '', 'a.jpg', '', '[]', 4.6, -74.0)")
            close()
        }
        helper.runMigrationsAndValidate(migrationDb, 10, true, Db.MIGRATION_9_10).apply {
            query("SELECT title, photo, lat FROM items WHERE id = 3").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Muro", cur.getString(0)); assertEquals("a.jpg", cur.getString(1)); assertEquals(4.6, cur.getDouble(2), 0.0)
            }
            // Las fotos de DCIM/BuildLog: tabla nueva, vacía, que recibe una foto sin GPS ni informe.
            query("SELECT COUNT(*) FROM shots").use { cur -> assertTrue(cur.moveToFirst()); assertEquals(0, cur.getInt(0)) }
            execSQL("INSERT INTO shots (uri, folder, name, takenAt, address, title, station, note, itemId, marked) " +
                "VALUES ('content://m/1', 'Sin proyecto', 'BuildLog_20261212_083015_123.jpg', 5, '', 'Muro', '', '', 0, 0)")
            query("SELECT id, folder, lat, title FROM shots").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals(1L, cur.getLong(0)); assertEquals("Sin proyecto", cur.getString(1)); assertTrue(cur.isNull(2)); assertEquals("Muro", cur.getString(3))
            }
            close()
        }
    }

    @Test fun migracion10a11_numeroYPrecisionVaciosYLoDemasIgual() {
        base.deleteDatabase(migrationDb)
        helper.createDatabase(migrationDb, 10).apply {
            execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'g', 1)")
            execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'r', 1)")
            execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann, lat, lon) " +
                "VALUES (3, 1, 0, 'photo', 'Muro', '', 'a.jpg', '', '[]', 4.6, -74.0)")
            execSQL("INSERT INTO shots (uri, folder, name, takenAt, address, title, station, note, itemId, marked) " +
                "VALUES ('content://m/1', 'Obra', 'BuildLog_20261212_083015_123.jpg', 5, '', 'Muro', '', '', 3, 1)")
            close()
        }
        helper.runMigrationsAndValidate(migrationDb, 11, true, Db.MIGRATION_10_11).apply {
            query("SELECT title, photo, lat, seq, acc FROM items WHERE id = 3").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Muro", cur.getString(0)); assertEquals("a.jpg", cur.getString(1)); assertEquals(4.6, cur.getDouble(2), 0.0)
                assertEquals(0, cur.getInt(3)); assertTrue(cur.isNull(4))
            }
            query("SELECT folder, itemId, marked, seq, acc FROM shots").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Obra", cur.getString(0)); assertEquals(3L, cur.getLong(1)); assertEquals(1, cur.getInt(2))
                assertEquals(0, cur.getInt(3)); assertTrue(cur.isNull(4))
            }
            close()
        }
    }

    /** v11 con proyectos y fotos de DCIM/BuildLog: la v12 liga cada foto a su proyecto por el nombre de la carpeta. */
    private fun v11ConFotos(v: Int) = helper.createDatabase(migrationDb, v).apply {
        execSQL("INSERT INTO groups (id, name, createdAt, deletedAt) VALUES (1, 'Obra Cra 9', 1, 0), (2, 'Puente', 2, 50), (3, 'PUENTE', 3, 0), " +
            "(4, 'Sin proyecto', 4, 0)")
        execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'r', 1)")
        val shot = "INSERT INTO shots (uri, folder, name, takenAt, address, title, station, note, itemId, marked) VALUES "
        execSQL(shot + "('content://m/1', 'Obra Cra 9', 'a.jpg', 5, '', 'Muro', '', '', 0, 0), " +
            "('content://m/2', 'obra cra 9', 'b.mp4', 6, '', '', '', '', 0, 0), " +
            "('content://m/3', 'Puente', 'c.jpg', 7, '', '', '', '', 0, 1), " +
            "('content://m/4', 'Sin proyecto', 'd.jpg', 8, '', '', '', '', 0, 0), " +
            "('content://m/5', 'Otra', 'e.jpg', 9, '', '', '', '', 0, 0)")
        close()
    }

    private fun assertLigadas(m: androidx.sqlite.db.SupportSQLiteDatabase) {
        val got = m.query("SELECT uri, groupId FROM shots ORDER BY uri").use { cur ->
            buildList { while (cur.moveToNext()) add(cur.getString(0) to (if (cur.isNull(1)) null else cur.getLong(1))) }
        }
        // Sin tildes ni mayúsculas; entre «Puente» (en la papelera) y «PUENTE», el que está vivo; «Sin proyecto» y «Otra», sin ligar.
        assertEquals(listOf("content://m/1" to 1L, "content://m/2" to 1L, "content://m/3" to 3L, "content://m/4" to null, "content://m/5" to null), got)
        m.query("SELECT title, marked FROM shots WHERE uri = 'content://m/1'").use { cur ->
            assertTrue(cur.moveToFirst()); assertEquals("Muro", cur.getString(0)); assertEquals(0, cur.getInt(1))
        }
        m.query("SELECT name, deletedAt, archivedAt, info FROM groups ORDER BY id").use { cur ->
            val gs = buildList { while (cur.moveToNext()) add(listOf(cur.getString(0), cur.getLong(1), cur.getLong(2), cur.getString(3))) }
            assertEquals(listOf(listOf("Obra Cra 9", 0L, 0L, ""), listOf("Puente", 50L, 0L, ""), listOf("PUENTE", 0L, 0L, ""),
                listOf("Sin proyecto", 0L, 0L, "")), gs)
        }
    }

    @Test fun migracion11a12_ligaLasFotosASuProyecto() {
        base.deleteDatabase(migrationDb)
        v11ConFotos(11)
        helper.runMigrationsAndValidate(migrationDb, 12, true, Db.MIGRATION_11_12).apply { assertLigadas(this); close() }
    }

    /** Una copia de seguridad de la 0.15 (base v10) se sigue abriendo: pasa por la v11 y llega a la v12. */
    @Test fun migracion10a12_copiaVieja() {
        base.deleteDatabase(migrationDb)
        v11ConFotos(10)
        helper.runMigrationsAndValidate(migrationDb, 12, true, Db.MIGRATION_10_11, Db.MIGRATION_11_12).apply {
            assertLigadas(this)
            query("SELECT seq, acc FROM shots LIMIT 1").use { cur -> assertTrue(cur.moveToFirst()); assertEquals(0, cur.getInt(0)); assertTrue(cur.isNull(1)) }
            close()
        }
    }

    /** Etapa 2: lo que muestran el inicio y la pantalla del proyecto sale de consultas por proyecto, sin cargar todos los elementos. */
    @Test fun proyecto_contadoresPorProyecto() = runBlocking<Unit> {
        val g1 = dao.insertGroup(GroupE(name = "Obra 1", createdAt = 10))
        val g2 = dao.insertGroup(GroupE(name = "Obra 2", createdAt = 20, archivedAt = 30))
        val r1 = dao.insertReport(ReportE(groupId = g1, title = "uno", createdAt = 100))
        val r2 = dao.insertReport(ReportE(groupId = g1, title = "dos", createdAt = 200))
        dao.insertReport(ReportE(groupId = g1, title = "borrado", createdAt = 900, deletedAt = 1))
        val f1 = dao.insertItem(ItemE(reportId = r1, position = 1, type = "photo", photo = "a.jpg", createdAt = 150))
        val f0 = dao.insertItem(ItemE(reportId = r1, position = 0, type = "photo", photo = "b.jpg", createdAt = 140, status = "Abierto"))
        dao.insertItem(ItemE(reportId = r1, position = 2, type = "text", body = "x", createdAt = 160))
        val shots = db.shots()
        shots.insert(co.buildlog.app.photos.ShotE(uri = "u1", folder = "Obra 1", name = "a.jpg", takenAt = 500, groupId = g1))
        shots.insert(co.buildlog.app.photos.ShotE(uri = "u2", folder = "Obra 1", name = "v.mp4", takenAt = 50, groupId = g1))
        shots.insert(co.buildlog.app.photos.ShotE(uri = "u3", folder = "Otra", name = "c.jpg", takenAt = 999))
        val rows = dao.projectRows().first().associateBy { it.g.id }
        assertEquals(2, rows.size)
        fun nums(r: ProjectStats.Row) = listOf(r.reports.toLong(), r.photos.toLong(), r.videos.toLong(), r.reportPhotos.toLong(), r.activity)
        assertEquals(listOf(2L, 1L, 1L, 2L, 500L), nums(rows.getValue(g1)))
        assertEquals(listOf(0L, 0L, 0L, 0L, 20L), nums(rows.getValue(g2)))
        assertTrue(rows.getValue(g2).g.archived)
        assertEquals(listOf("dos" to 0, "uno" to 2), dao.reportRows(g1).first().map { it.r.title to it.photos })
        // Sin portada elegida, la primera foto por posición; con portada, esa.
        assertEquals(listOf(f0), dao.covers(g1).first().map { it.id })
        dao.updateReport(dao.report(r1)!!.copy(coverId = f1))
        assertEquals(listOf(f1), dao.covers(g1).first().map { it.id })
        assertEquals(listOf(f0), dao.findingsOf(g1).first().map { it.id })
        assertEquals(listOf(r1), dao.filledReports().map { it.id })
        // Al borrar el proyecto del todo, sus fotos de DCIM quedan sin proyecto.
        dao.unlinkShots(g1)
        assertEquals(0, dao.projectRows().first().first { it.g.id == g1 }.photos)
    }

    /** Lo de la papelera no sale en las listas ni en lo que se sincroniza; la carpeta en la papelera se lleva sus informes. */
    @Test fun papelera_noSaleNiSeSincroniza() = runBlocking<Unit> {
        val g1 = dao.insertGroup(GroupE(name = "Obra 1", createdAt = 1))
        val g2 = dao.insertGroup(GroupE(name = "Obra 2", createdAt = 2, deletedAt = 100))
        val vivo = dao.insertReport(ReportE(groupId = g1, title = "vivo", createdAt = 1))
        val borrado = dao.insertReport(ReportE(groupId = g1, title = "borrado", createdAt = 2, deletedAt = 100))
        val enCarpetaBorrada = dao.insertReport(ReportE(groupId = g2, title = "en carpeta borrada", createdAt = 3))
        listOf(vivo, borrado, enCarpetaBorrada).forEach { dao.insertItem(ItemE(reportId = it, position = 0, type = "photo", photo = "x$it.jpg")) }
        assertEquals(listOf("Obra 1"), dao.groups().first().map { it.name })
        assertEquals(listOf(vivo), dao.reports().first().map { it.id })
        assertEquals(listOf(vivo), dao.items().first().map { it.reportId })
        assertEquals(listOf(vivo), dao.allReports().map { it.id })
        assertEquals(listOf(g1), dao.allGroups().map { it.id })
        val tg = dao.trashGroups().first(); assertEquals(1, tg.size); assertEquals(1, tg[0].reports)
        val tr = dao.trashReports().first(); assertEquals(listOf(borrado), tr.map { it.r.id }); assertEquals("Obra 1", tr[0].folder); assertEquals(1, tr[0].photos)
        // Restaurar la carpeta trae su informe.
        dao.updateGroup(dao.group(g2)!!.copy(deletedAt = 0))
        assertEquals(setOf(vivo, enCarpetaBorrada), dao.allReports().map { it.id }.toSet())
    }

    /** Al abrir la app: lo que lleva más de 30 días en la papelera se borra con sus fotos; lo demás no se toca. */
    @Test fun papelera_borraSoloLoVencidoConSusFotos() = runBlocking<Unit> {
        val photos = File(root, "fotos").apply { mkdirs() }
        val now = 1_000L * 86_400_000L
        val day = 86_400_000L
        val vivaG = dao.insertGroup(GroupE(name = "Viva", createdAt = 1))
        val vencidaG = dao.insertGroup(GroupE(name = "Vencida", createdAt = 1, deletedAt = now - 31 * day))
        val recienteG = dao.insertGroup(GroupE(name = "Reciente", createdAt = 1, deletedAt = now - 29 * day))
        val vivo = dao.insertReport(ReportE(groupId = vivaG, title = "vivo", createdAt = 1))
        val vencido = dao.insertReport(ReportE(groupId = vivaG, title = "vencido", createdAt = 1, deletedAt = now - 31 * day))
        val reciente = dao.insertReport(ReportE(groupId = vivaG, title = "reciente", createdAt = 1, deletedAt = now - 29 * day))
        val enVencida = dao.insertReport(ReportE(groupId = vencidaG, title = "en carpeta vencida", createdAt = 1))
        val enReciente = dao.insertReport(ReportE(groupId = recienteG, title = "en carpeta reciente", createdAt = 1))
        val all = listOf(vivo, vencido, reciente, enVencida, enReciente)
        all.forEach { r -> File(photos, "f$r.jpg").writeText("x"); dao.insertItem(ItemE(reportId = r, position = 0, type = "photo", photo = "f$r.jpg")) }
        Trash.purge(dao, photos, now - TRASH_DAYS * day)
        assertEquals(setOf(vivaG, recienteG), (dao.allGroups() + dao.trashedGroups()).map { it.id }.toSet())
        assertEquals(setOf(vivo, reciente, enReciente), all.filter { dao.report(it) != null }.toSet())
        all.forEach { r -> assertEquals("foto del informe $r", dao.report(r) != null, File(photos, "f$r.jpg").exists()) }
        // «Vaciar»: todo lo de la papelera, nada de lo vivo.
        Trash.purge(dao, photos, Long.MAX_VALUE)
        assertEquals(listOf(vivaG), (dao.allGroups() + dao.trashedGroups()).map { it.id })
        assertEquals(listOf(vivo), all.filter { dao.report(it) != null })
        assertTrue(File(photos, "f$vivo.jpg").exists())
    }

    /** Compartir una sección: ella y lo que tiene debajo hasta la próxima sección; un texto, con sus fotos. */
    @Test fun compartirSeccion_queVaEnElPdf() {
        fun it(id: Long, pos: Int, type: String, layout: String = "", parent: Long = 0) =
            ItemE(id = id, reportId = 1, position = pos, type = type, layout = layout, parentId = parent)
        val all = listOf(it(1, 0, "text", "GRID"), it(2, 1, "photo"), it(3, 2, "text"), it(4, 3, "photo", parent = 3), it(5, 4, "table"),
            it(6, 5, "text", "FOUR"), it(7, 6, "photo"))
        assertEquals(listOf(1L, 2, 3, 4, 5), ItemShare.piece(all, all[0]).map { it.id })
        assertEquals(listOf(3L, 4), ItemShare.piece(all, all[2]).map { it.id })
        assertEquals(listOf(6L, 7), ItemShare.piece(all, all[5]).map { it.id })
        assertEquals(listOf(5L), ItemShare.piece(all, all[4]).map { it.id })
        val d = pdf(sinPortada, *ItemShare.piece(all, all[2]).map { x -> if (x.type == "photo") ph(1).copy(id = x.id, position = x.position, parentId = x.parentId) else x.copy(title = "Texto con foto") }.toTypedArray())
        assertTrue(d.text.contains("Texto con foto"))
    }

    /** Una tabla en el PDF: título, encabezado y filas; las filas vacías no salen. */
    @Test fun tablaEnElPdf() {
        val t = TableData(listOf("Aspecto", "Cumple", "Observación"), listOf(listOf("Casco", "Sí", "Todos"), listOf("", "", ""), listOf("Arnés", "No", "Falta uno")))
        val d = pdf(sinPortada, ItemE(reportId = 0, position = 0, type = "table", title = "Lista de chequeo", body = t.json()))
        assertTrue(d.text.contains("Lista de chequeo")); assertTrue(d.text.contains("Observación"))
        assertTrue(d.text.contains("Casco")); assertTrue(d.text.contains("Falta uno"))
    }

    /** Emojis, comillas latinas, € y un texto muy largo: el PDF se genera, conserva lo que la letra puede mostrar y sigue en otra página. */
    @Test fun textoRaroYMuyLargo() {
        val largo = (1..400).joinToString(" ") { "palabra$it" }
        val d = pdf(sinPortada, ItemE(reportId = 0, position = 0, type = "text", title = "Obra «norte» 👷 € 1.000", body = largo + " 🚧✅ fin"),
            ph(1).copy(note = "Nota «con» comillas 😀 y € $largo"))
        assertTrue(d.text.contains("«norte»")); assertTrue(d.text.contains("€ 1.000"))
        assertTrue(d.text.contains("palabra400")); assertTrue(d.pages >= 2)
    }

    @Test fun textoConTresFotos_enFilaDebajoYSinRepetir() = runBlocking<Unit> {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(c)
        val g = dao.insertGroup(GroupE(name = "Obra prueba", createdAt = 1))
        val r = dao.insertReport(ReportE(groupId = g, title = "Informe mixto", createdAt = System.currentTimeMillis()))
        val t = dao.insertItem(ItemE(reportId = r, position = 0, type = "text", title = "Registro fotográfico", body = "Frente norte"))
        // Las fotos del texto quedan al final de la lista a propósito: igual salen debajo de su texto.
        dao.insertItem(ItemE(reportId = r, position = 1, type = "text", title = "Conclusiones", body = "Sin novedad"))
        for (n in 1..3) dao.insertItem(ph(n).copy(reportId = r, position = 1 + n, parentId = t))
        dao.insertItem(ph(4).copy(reportId = r, position = 9))
        val out = File(c.cacheDir, "m${System.nanoTime()}.pdf")
        PdfExporter(c, sinPortada.copy(layout = "FULL")).export("Obra prueba", dao.report(r)!!, dao.itemsOf(r), into = out)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(out).use { d ->
            assertEquals("las 3 fotos del texto en la primera página", 3, images(d, 0))
            val p1 = com.tom_roush.pdfbox.text.PDFTextStripper().apply { startPage = 1; endPage = 1 }.getText(d)
            assertTrue(p1, p1.indexOf("Frente norte") < p1.indexOf("Título 1") && p1.indexOf("Título 3") < p1.indexOf("Conclusiones"))
            val all = com.tom_roush.pdfbox.text.PDFTextStripper().getText(d)
            assertEquals("cada foto una sola vez", 1, Regex("Título 2").findAll(all).count())
            assertTrue("la foto suelta sigue con su diseño", all.contains("Título 4"))
        }
    }

    /**
     * Dictado repartido con el motor de expresiones de Android (ICU), que no es el del PC: en la 0.16.0 una bandera que solo
     * acepta Java de escritorio cerraba la app al abrir cualquier texto y al recibir cualquier dictado (C1 de caos-0.16.0.md).
     */
    @Test fun dictadoRepartido_conElMotorDeAndroid() {
        assertEquals(listOf("hay cinco oficiales", "la excavación va en 40%", "llovió en la tarde"),
            VoiceSplit.sentences("hay cinco oficiales ADEMÁS la excavación va en 40%, TAMBIÉN llovió en la tarde"))
        assertEquals("Se fundió la placa. Hay cinco oficiales", VoiceSplit.join("Se fundió la placa.", "hay cinco oficiales"))
        assertEquals("Hola mundo", co.buildlog.app.ui.Dictation.join("Hola", "mundo"))
        val tabla = TableData(listOf("Recurso", "Cantidad", "Observación"), listOf(listOf("Oficiales", "", ""))).json()
        val items = listOf(ItemE(id = 1, reportId = 7, position = 0, type = "table", title = "Personal", body = tabla),
            ItemE(id = 2, reportId = 7, position = 1, type = "text", title = "Pendientes"))
        val parts = VoiceSplit.parts(items, 7, VoiceSplit.Part(2, "text", "Pendientes", ""))
        assertEquals(listOf(1L, 2L), parts.map { it.id })
        val plan = VoiceSplit.plan("hay cinco oficiales además revisar la programación", parts, 2)
        assertEquals(listOf(1L, 2L), plan.map { it.to })
        val a = VoiceSplit.apply(plan, parts, 2, "")
        assertEquals("5", TableData.parse(a.bodies.getValue(1)).rows[0][1])
    }

    /**
     * Etapa 3 (exceso): cada pantalla pide solo lo suyo. Las consultas nuevas dan lo mismo que traer todo con items() y filtrar
     * (lo de hoy), también con informes y proyectos en la papelera; y avisan cuando algo cambia.
     */
    @Test fun consultasPorPantalla_igualQueFiltrarTodo() = runBlocking {
        dao.insertGroup(GroupE(id = 1, name = "Obra", createdAt = 1))
        dao.insertGroup(GroupE(id = 2, name = "Puente", createdAt = 2))
        dao.insertGroup(GroupE(id = 3, name = "Borrada", createdAt = 3, deletedAt = 50))
        val groupOf = mapOf(10L to 1L, 11L to 1L, 12L to 2L, 13L to 1L, 14L to 3L)
        dao.insertReport(ReportE(id = 10, groupId = 1, title = "Lunes", createdAt = 10))
        dao.insertReport(ReportE(id = 11, groupId = 1, title = "Martes", createdAt = 11))
        dao.insertReport(ReportE(id = 12, groupId = 2, title = "Visita", createdAt = 12))
        dao.insertReport(ReportE(id = 13, groupId = 1, title = "En la papelera", createdAt = 13, deletedAt = 60))
        dao.insertReport(ReportE(id = 14, groupId = 3, title = "De la obra borrada", createdAt = 14))
        val types = listOf("text", "photo", "table", "photo", "sketch", "photo")
        var id = 100L
        for (r in groupOf.keys) for ((k, t) in types.withIndex())
            // Posiciones al revés del orden de alta: el orden sale de la posición, no del id.
            dao.insertItem(ItemE(id = id++, reportId = r, position = types.size - k, type = t, title = "$t $k", body = if (t == "sketch") "s$r#1" else "",
                photo = if (t == "photo") "f$id.jpg" else "", createdAt = id))
        val all = dao.items().first()
        assertEquals(3 * types.size, all.size) // lo de los informes 13 y 14 no sale
        for (r in groupOf.keys) assertEquals("informe $r", all.filter { it.reportId == r }, dao.reportItems(r).first())
        for (x in 100L until id + 2) {
            val i = all.firstOrNull { it.id == x }
            assertEquals("elemento $x", i, dao.liveItem(x).first())
            assertEquals("junto a $x", i?.let { y -> all.filter { it.reportId == y.reportId } } ?: emptyList<ItemE>(), dao.itemsBeside(x).first())
        }
        assertEquals(all.filter { it.type == "photo" }, dao.photoItems().first())
        for (g in 1L..4L) assertEquals("proyecto $g", all.filter { it.type == "photo" && groupOf[it.reportId] == g }, dao.groupPhotos(g).first())
        assertEquals(all.filter { it.type == "sketch" }, dao.sketchItems().first())
        // Avisan al cambiar: una foto nueva en el informe 10 sale en su lista y en las fotos.
        dao.insertItem(ItemE(id = 500, reportId = 10, position = 99, type = "photo", title = "nueva", photo = "n.jpg", createdAt = 500))
        assertEquals(500L, dao.reportItems(10).first().last().id)
        assertTrue(dao.photoItems().first().any { it.id == 500L })
        assertEquals(dao.items().first().filter { it.reportId == 10L }, dao.itemsBeside(500).first())
    }
}
