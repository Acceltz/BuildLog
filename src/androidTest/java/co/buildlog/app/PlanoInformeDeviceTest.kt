package co.buildlog.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import co.buildlog.app.sketch.El
import co.buildlog.app.sketch.Kind
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.PlanRef
import co.buildlog.app.sketch.Purpose
import co.buildlog.app.sketch.SketchStore
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Etapa 2: el plano dentro del PDF del informe. Un elemento «sketch» con «<id>#<rev>» sale como una página horizontal del papel
 * del informe, con la marquilla de esa revisión emitida y sin el encabezado ni el pie del informe; los demás elementos siguen
 * igual. Una revisión que ya no está en el teléfono sale como una línea que lo dice (no rompe el PDF).
 * Contexto aislado (archivos en cache/prueba-plano, preferencias «plano_»), como PdfDoradoDeviceTest.
 */
@RunWith(AndroidJUnit4::class)
class PlanoInformeDeviceTest {
    private class Isolated(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("plano_$name", mode)
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }

    private lateinit var base: Context
    private lateinit var root: File
    private lateinit var c: Isolated

    @Before fun setUp() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "prueba-plano").apply { deleteRecursively(); mkdirs() }
        c = Isolated(base, root)
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(c)
    }

    @After fun tearDown() {
        listOf("pdf", "empresa", "formatos").forEach { base.deleteSharedPreferences("plano_$it") }
        root.deleteRecursively()
    }

    private val r = ReportE(id = 1, groupId = 1, title = "Informe con plano", createdAt = 1_765_200_000_000)
    private fun text(id: Long, pos: Int, t: String) = ItemE(id = id, reportId = 1, position = pos, type = "text", title = t, body = "Texto de $t.")
    private fun plan(id: Long, pos: Int, body: String) = ItemE(id = id, reportId = 1, position = pos, type = "sketch", title = "Andén norte", body = body)

    /** Un esquema local (sin mapa) emitido dos veces: Rev 1 y Rev 2. */
    private fun sketch(): String {
        val s = SketchStore.create(c, "Andén norte", "PROYECTO CRA 9")
        val d = s.copy(els = listOf(El(1, Kind.WALK, listOf(P(0.0, 0.0), P(30.0, 0.0)), "Andén 1", w = 2.0, h = 1.0)))
        val e1 = SketchStore.issue(c, d, Purpose.RECORD, "")
        SketchStore.issue(c, e1.copy(title = "Andén norte ampliado"), Purpose.EXECUTION, "Más largo")
        return s.id
    }

    private fun pages(f: File): List<Pair<String, Pair<Float, Float>>> = PDDocument.load(f).use { d ->
        (1..d.numberOfPages).map { k ->
            val st = PDFTextStripper().apply { startPage = k; endPage = k }
            val box = d.getPage(k - 1).mediaBox
            st.getText(d) to (box.width to box.height)
        }
    }

    @Test fun planoEnSuPaginaHorizontal() {
        val id = sketch()
        val items = listOf(text(1, 0, "Antes"), plan(2, 1, PlanRef(id, 1).body), text(3, 2, "Después"))
        val out = File(c.cacheDir, "con-plano.pdf")
        PdfExporter(c, PdfSettings(cover = false)).export("PROYECTO CRA 9", r, items, into = out)
        val p = pages(out)
        assertEquals(3, p.size)
        // A4 horizontal, del tamaño del papel del informe.
        assertEquals(841.89f, p[1].second.first, 0.1f)
        assertEquals(595.28f, p[1].second.second, 0.1f)
        assertEquals(595.28f, p[0].second.first, 0.1f)
        val plano = p[1].first
        assertTrue(plano, plano.contains("REGISTRO DE OBRA"))
        assertTrue(plano, plano.contains("Rev 1"))
        assertTrue(plano, plano.contains("Andén norte"))
        assertFalse(plano, plano.contains("BORRADOR"))
        assertFalse("El plano no lleva el pie del informe", plano.contains("Página"))
        assertTrue(p[0].first.contains("Página 1 de 3"))
        assertTrue(p[2].first.contains("Página 3 de 3"))
        assertTrue(p[2].first.contains("Después"))
        assertEquals("Lo que sigue al plano vuelve a vertical", 595.28f, p[2].second.first, 0.1f)
    }

    @Test fun cadaInformeMuestraSuRevision() {
        val id = sketch()
        val out = File(c.cacheDir, "rev2.pdf")
        PdfExporter(c, PdfSettings(cover = false, paper = "CARTA")).export("PROYECTO CRA 9", r, listOf(plan(2, 0, PlanRef(id, 2).body)), into = out)
        val p = pages(out).single()
        assertEquals(792f, p.second.first, 0.1f)
        assertTrue(p.first, p.first.contains("PARA EJECUCIÓN"))
        assertTrue(p.first, p.first.contains("Rev 2"))
        assertTrue(p.first, p.first.contains("Andén norte ampliado"))
    }

    /** La firma después de un plano va en una página vertical, como venía el informe (no en la horizontal del plano). */
    @Test fun despuesDelPlanoSigueVertical() {
        val id = sketch()
        CompanyStore.save(c, CompanyInfo(sign = true, author = "Residente de obra", role = "Ingeniero residente"))
        val out = File(c.cacheDir, "firma.pdf")
        PdfExporter(c, PdfSettings(cover = false)).export("PROYECTO CRA 9", r, listOf(text(1, 0, "Antes"), plan(2, 1, PlanRef(id, 1).body)), into = out)
        val p = pages(out)
        assertEquals(3, p.size)
        assertEquals(841.89f, p[1].second.first, 0.1f)
        assertEquals("La firma va en vertical", 595.28f, p[2].second.first, 0.1f)
        assertTrue(p[2].first, p[2].first.contains("Elaborado por"))
    }

    @Test fun revisionQueYaNoEsta() {
        val out = File(c.cacheDir, "sin-plano.pdf")
        PdfExporter(c, PdfSettings(cover = false)).export("PROYECTO CRA 9", r, listOf(text(1, 0, "Antes"), plan(2, 1, "noexiste#3")), into = out)
        val p = pages(out)
        assertEquals(1, p.size)
        assertTrue(p[0].first, p[0].first.contains("no se encontró en el teléfono"))
        assertTrue(p[0].first, p[0].first.contains("Rev 3"))
    }
}
