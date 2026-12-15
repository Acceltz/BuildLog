package co.buildlog.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.TimeZone

/**
 * Pasada de calidad del PDF (etapa 2): cortes de página, tablas, signos y avisos, con el motor real de PdfBox.
 * Contexto aislado como PdfDoradoDeviceTest (preferencias «calidad_», archivos en cache/prueba-calidad).
 */
@RunWith(AndroidJUnit4::class)
class PdfCalidadDeviceTest {
    private class Isolated(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("calidad_$name", mode)
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }

    private lateinit var base: Context
    private lateinit var root: File
    private lateinit var c: Isolated
    private lateinit var tz: TimeZone

    @Before fun setUp() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "prueba-calidad").apply { deleteRecursively(); mkdirs() }
        c = Isolated(base, root)
        tz = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("America/Bogota"))
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(c)
    }

    @After fun tearDown() {
        TimeZone.setDefault(tz)
        listOf("pdf", "empresa", "formatos").forEach { base.deleteSharedPreferences("calidad_$it") }
        root.deleteRecursively()
    }

    private val t0 = 1_765_200_000_000L // 8 de diciembre de 2025, 8:20 a. m. en Bogotá
    private val r = ReportE(id = 1, groupId = 1, title = "Informe de calidad", createdAt = t0)
    private val sinPortada = PdfSettings(cover = false)

    private fun photo(name: String, w: Int = 1200, h: Int = 900): String {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).drawColor(Color.rgb(70, 130, 180))
        Img.file(c, name).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return name
    }

    private fun text(id: Long, pos: Int, title: String, body: String, status: String = "", parent: Long = 0) =
        ItemE(id = id, reportId = 1, position = pos, type = "text", title = title, body = body, status = status, parentId = parent, createdAt = t0)

    private fun ph(id: Long, pos: Int, title: String, parent: Long = 0, note: String = "") =
        ItemE(id = id, reportId = 1, position = pos, type = "photo", title = title, photo = photo("f$id.jpg"), parentId = parent, note = note, createdAt = t0)

    private fun export(s: PdfSettings, items: List<ItemE>, report: ReportE = r): Pair<File, PdfExporter> {
        val out = File(c.cacheDir, "c${System.nanoTime()}.pdf")
        val ex = PdfExporter(c, s)
        ex.export("PROYECTO CRA 9", report, items, into = out)
        return out to ex
    }

    private fun pages(f: File): List<String> = PDDocument.load(f).use { d ->
        (1..d.numberOfPages).map { k -> PDFTextStripper().apply { startPage = k; endPage = k; lineSeparator = "\n" }.getText(d) }
    }

    /** Cada palabra de la página con su borde izquierdo y derecho (puntos). */
    private fun words(f: File, page: Int): List<Triple<String, Float, Float>> = PDDocument.load(f).use { d ->
        val out = ArrayList<Triple<String, Float, Float>>()
        object : PDFTextStripper() {
            override fun writeString(text: String, pos: MutableList<TextPosition>) {
                var start = -1
                for (k in 0..pos.size) {
                    val sp = k == pos.size || pos[k].unicode.isBlank()
                    if (!sp && start < 0) start = k
                    if (sp && start >= 0) {
                        val w = pos.subList(start, k)
                        out += Triple(w.joinToString("") { it.unicode }, w.first().xDirAdj, w.last().xDirAdj + w.last().widthDirAdj)
                        start = -1
                    }
                }
            }
        }.apply { startPage = page; endPage = page; sortByPosition = true }.getText(d)
        out
    }

    // ---------- tablas ----------
    /** La tabla de hallazgos larga repite su encabezado en cada página (antes solo salía en la primera). */
    @Test fun hallazgos_encabezadoEnCadaPagina() {
        val items = (0 until 70).map { k -> text(100L + k, k, "Hallazgo $k", "", status = Finding.all[k % 3]) }
        val (f, _) = export(sinPortada, items)
        val p = pages(f)
        val withRows = p.filter { it.contains("Hallazgo 69") || Regex("— Hallazgo \\d+").containsMatchIn(it) }
        assertTrue("la tabla ocupa más de una página: ${withRows.size}", withRows.size >= 2)
        for ((k, t) in withRows.withIndex()) assertTrue("página de la tabla ${k + 1} sin encabezado:\n$t", t.contains("N.º Hallazgo Abscisa Estado Fecha"))
    }

    /** Los números de una tabla van a la derecha, alineados por su borde; el encabezado «Cantidad» no se parte. */
    @Test fun tabla_numerosALaDerecha() {
        val t = TableData(listOf("Ítem", "Descripción", "Und", "Cantidad", "Valor unitario", "Observación"),
            (1..6).map { k -> listOf("$k", "Actividad de obra número $k con una descripción larga", "m²", if (k % 2 == 0) "13,75" else "1.110,00", "$ 18.500", "Sin novedad") })
        val (f, _) = export(sinPortada, listOf(ItemE(id = 1, reportId = 1, position = 0, type = "table", title = "Cantidades", body = t.json())))
        val p = pages(f).first()
        assertTrue(p, p.contains("Cantidad"))
        assertFalse("«Cantidad» partida:\n$p", p.contains("Cantida\n"))
        val w = words(f, 1)
        val right = w.filter { it.first == "13,75" || it.first == "1.110,00" }.map { it.third }
        assertEquals(6, right.size)
        assertTrue("bordes derechos: $right", right.max() - right.min() < 0.6f)
        val left = w.filter { it.first == "13,75" || it.first == "1.110,00" }.map { it.second }
        assertTrue("los números no empiezan todos en el mismo sitio (están a la derecha): $left", left.max() - left.min() > 5f)
        // Los textos siguen a la izquierda.
        val desc = w.filter { it.first == "Actividad" }.map { it.second }
        assertTrue(desc.max() - desc.min() < 0.6f)
    }

    // ---------- cortes de página ----------
    /** Un texto con sus fotos no queda solo al final de la página con las fotos en la siguiente: pasa con ellas. */
    @Test fun seccionConFotos_noQuedaSolaAlFinal() {
        val largo = (1..95).joinToString(" ") { "Palabra de relleno número $it para ocupar la página." }
        val items = listOf(text(1, 0, "Relleno", largo), text(2, 1, "Sección con foto", "Texto corto de la sección."),
            ph(3, 2, "Foto de la sección", parent = 2))
        val (f, _) = export(sinPortada.copy(layout = "FULL"), items)
        val p = pages(f)
        val sec = p.indexOfFirst { it.contains("Sección con foto") }
        val foto = p.indexOfFirst { it.contains("Foto de la sección") }
        assertTrue("sección en ${sec + 1}, foto en ${foto + 1}", sec >= 0 && sec == foto)
    }

    // ---------- signos ----------
    /** Los signos técnicos que Helvetica no tiene salen con las letras de símbolos del PDF (antes se borraban: «f'c 21 MPa»). */
    @Test fun signosTecnicos_seConservan() {
        val body = "f'c ≥ 21 MPa; asentamiento ≤ 10 cm; Δh ≈ 0,5 m; μ = 0,3; α = 30°; → sigue; ✓ y ✔ cumple, ✘ no; ✅ listo; ❌ falta."
        val (f, ex) = export(sinPortada, listOf(text(1, 0, "Signos ≥ ✓", body)))
        val p = pages(f).joinToString("\n").replace('\n', ' ') // el renglón puede partirse en cualquier espacio
        for (s in listOf("≥ 21", "≤ 10", "∆h", "≈ 0,5", "µ = 0,3", "α = 30°", "→ sigue", "✓", "✔ cumple", "✘ no", "✔ listo", "✘ falta", "Signos ≥ ✓"))
            assertTrue("falta «$s» en:\n$p", p.contains(s))
        assertNull(ex.notice())
    }

    /** 0.20.0: lo que Helvetica y las letras de símbolos no tienen sale con la letra del teléfono (Roboto o Noto), sin aviso. */
    @Test fun signosConLaLetraDelTelefono() {
        org.junit.Assume.assumeTrue("este teléfono no trae Roboto ni Noto Sans", SystemFont.file() != null)
        val body = "CO₂ y H₂O; ⅓ de la vía; № 5; Привет; f'c ≥ 21 MPa ✓."
        val (f, ex) = export(sinPortada, listOf(text(1, 0, "Signos raros ₂", body)))
        val p = pages(f).joinToString("\n").replace('\n', ' ')
        for (s in listOf("CO₂", "H₂O", "⅓ de la vía", "№ 5", "Привет", "≥ 21", "✓", "Signos raros ₂"))
            assertTrue("falta «$s» en:\n$p", p.contains(s))
        assertNull(ex.notice())
    }

    /** Lo que no se puede escribir (emojis, chino, hebreo, árabe) se quita, pero se avisa con dónde estaba. */
    @Test fun signosQueNoSePueden_seAvisan() {
        val items = listOf(text(1, 0, "Obra norte 👷", "Chino: 中文, hebreo: עברית."), ph(2, 1, "Foto con emoji 😀"))
        val (f, ex) = export(sinPortada, items)
        val p = pages(f).joinToString("\n")
        assertTrue(p.contains("Obra norte")); assertFalse(p.contains("中"))
        val n = ex.notice()
        assertNotNull(n)
        assertTrue(n!!, n.contains("«Obra norte 👷»") && n.contains("Foto 1"))
        assertTrue(n, n.contains("👷") && n.contains("中"))
    }

    /** Una nota que no cabe junto a su foto sale cortada con «…»: se avisa cuál. */
    @Test fun notaCortada_seAvisa() {
        val larga = (1..120).joinToString(" ") { "nota$it" }
        val (_, ex) = export(sinPortada, listOf(ph(1, 0, "Corta", note = "Bien."), ph(2, 1, "Larga", note = larga)))
        val n = ex.notice()
        assertNotNull(n)
        assertTrue(n!!, n.contains("Foto 2") && !n.contains("Foto 1"))
        // Con «Una por página» la nota sigue en la página siguiente: no se corta ni se avisa.
        assertNull(export(sinPortada.copy(layout = "FULL"), listOf(ph(2, 0, "Larga", note = larga))).second.notice())
    }

    // ---------- portada ----------
    /** La portada lleva la fecha del informe sin la hora. */
    @Test fun portada_fechaSinHora() {
        val (f, _) = export(PdfSettings(), listOf(text(1, 0, "Texto", "Algo.")))
        val p = pages(f).first()
        assertTrue(p, p.contains("8 de diciembre de 2025"))
        assertFalse(p, p.contains("08:20"))
    }
}
