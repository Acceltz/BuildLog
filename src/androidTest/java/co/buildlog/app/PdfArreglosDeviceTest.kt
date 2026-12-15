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
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.TimeZone

/**
 * Arreglos del PDF de la auditoría del 2026-12-13 (etapa 4), con el motor real de PdfBox: «Filtrar emojis» (n.º 15), fotos que
 * no se pueden leer (n.º 16), el «antes» de una foto de un texto (n.º 18) y el proyecto de los informes agregados (menor).
 * Contexto aislado como PdfCalidadDeviceTest (preferencias «arreglos_», archivos en cache/prueba-arreglos).
 */
@RunWith(AndroidJUnit4::class)
class PdfArreglosDeviceTest {
    private class Isolated(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("arreglos_$name", mode)
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }

    private lateinit var base: Context
    private lateinit var root: File
    private lateinit var c: Isolated
    private lateinit var tz: TimeZone

    @Before fun setUp() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "prueba-arreglos").apply { deleteRecursively(); mkdirs() }
        c = Isolated(base, root)
        tz = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("America/Bogota"))
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(c)
    }

    @After fun tearDown() {
        TimeZone.setDefault(tz)
        listOf("pdf", "empresa", "formatos").forEach { base.deleteSharedPreferences("arreglos_$it") }
        root.deleteRecursively()
    }

    private val t0 = 1_765_200_000_000L // 8 de diciembre de 2025, 8:20 a. m. en Bogotá
    private val r = ReportE(id = 1, groupId = 1, title = "Informe de arreglos", createdAt = t0)
    private val sinPortada = PdfSettings(cover = false)

    private fun photo(name: String, color: Int = Color.rgb(70, 130, 180)): String {
        val b = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        Canvas(b).drawColor(color)
        Img.file(c, name).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return name
    }

    private fun text(id: Long, pos: Int, title: String, body: String) =
        ItemE(id = id, reportId = 1, position = pos, type = "text", title = title, body = body, createdAt = t0)

    private fun ph(id: Long, pos: Int, title: String, file: String = photo("f$id.jpg"), parent: Long = 0, before: Long = 0, report: Long = 1) =
        ItemE(id = id, reportId = report, position = pos, type = "photo", title = title, photo = file, parentId = parent, beforeId = before, createdAt = t0)

    private fun export(s: PdfSettings, items: List<ItemE>, lookup: Map<Long, ItemE> = emptyMap()): Pair<File, PdfExporter> {
        val out = File(c.cacheDir, "a${System.nanoTime()}.pdf")
        val ex = PdfExporter(c, s)
        ex.export("PROYECTO CRA 9", r, items, into = out, lookup = lookup)
        return out to ex
    }

    private fun pages(f: File): List<String> = PDDocument.load(f).use { d ->
        (1..d.numberOfPages).map { k -> PDFTextStripper().apply { startPage = k; endPage = k; lineSeparator = "\n" }.getText(d) }
    }

    /** n.º 15: con «Filtrar emojis» los signos que el PDF sabe escribir salen; solo se deja de avisar lo que es un emoji. */
    @Test fun filtrarEmojis_escribeLosSignosYCallaLosEmojis() {
        val (f, ex) = export(sinPortada.copy(noEmoji = true), listOf(text(1, 0, "Lista", "✓ cumple ★ → sigue ✅ listo 👷 obra 中文")))
        val p = pages(f).joinToString(" ").replace('\n', ' ')
        for (s in listOf("✓ cumple", "★", "→ sigue", "✔ listo")) assertTrue("falta «$s» en: $p", p.contains(s))
        val n = ex.notice()
        assertNotNull(n)
        assertTrue(n!!, n.contains("中") && !n.contains("👷"))
        // Sin la opción, el emoji también se avisa (como siempre).
        assertTrue(export(sinPortada, listOf(text(1, 0, "Lista", "obra 👷"))).second.notice()!!.contains("👷"))
    }

    /** n.º 16: una foto que falta o no se puede leer sale como un recuadro gris; ahora se cuenta y se nombra en el aviso. */
    @Test fun fotoQueNoSePuedeLeer_seAvisa() {
        File(Img.dir(c), "rota.jpg").writeBytes(ByteArray(300) { it.toByte() })
        val items = listOf(ph(1, 0, "Buena"), ph(2, 1, "Perdida", file = "no-esta.jpg"), ph(3, 2, "Rota", file = "rota.jpg"))
        val (f, ex) = export(sinPortada, items)
        assertTrue(pages(f).joinToString("\n").contains("Falta la imagen"))
        val n = ex.notice()
        assertNotNull(n)
        assertTrue(n!!, n.contains("2 fotos") && n.contains("Foto 2") && n.contains("Foto 3") && !n.contains("Foto 1"))
        // Con todas las fotos, nada que avisar.
        assertNull(export(sinPortada, listOf(ph(1, 0, "Buena"))).second.notice())
    }

    /** n.º 18: una foto de un texto con «antes» sale en pareja (antes se imprimía sola, sin aviso). */
    @Test fun fotoDeUnTextoConAntes_saleEnPareja() {
        val antes = ph(50, 0, "Sumidero tapado", file = photo("antes.jpg", Color.GRAY), report = 2)
        val items = listOf(text(1, 0, "Seguimiento del sumidero", "Se limpió."), ph(2, 1, "Sumidero limpio", parent = 1, before = 50))
        val (f, _) = export(sinPortada, items, lookup = mapOf(50L to antes))
        val p = pages(f).joinToString("\n")
        assertTrue(p, p.contains("ANTES") && p.contains("DESPUÉS") && p.contains("Sumidero limpio"))
        PDDocument.load(f).use { d -> assertEquals(2, d.pages.sumOf { pg -> pg.resources.xObjectNames.count { pg.resources.isImageXObject(it) } }) }
        // Con «Antes y después» apagado, sola como antes.
        val (g, _) = export(sinPortada.copy(pairs = false), items, lookup = mapOf(50L to antes))
        assertFalse(pages(g).joinToString("\n").contains("ANTES"))
    }

    /** Menor: un informe agregado de otro proyecto lleva en la marca de sus fotos su propio proyecto, no el del principal. */
    @Test fun agregadoDeOtroProyecto_selladoConSuProyecto() {
        val s = sinPortada.copy(stamp = true)
        val main = listOf(ph(1, 0, "Foto principal"))
        val xr = ReportE(id = 2, groupId = 2, title = "Informe de otra obra", createdAt = t0)
        val xi = listOf(ph(10, 0, "Foto de la otra obra", report = 2))
        fun imgs(name: (Long) -> String): List<Bitmap> {
            val out = File(c.cacheDir, "g${System.nanoTime()}.pdf")
            PdfExporter(c, s).export("PROYECTO CRA 9", r, main, into = out, extra = listOf(xr to xi), groupName = name)
            return PDDocument.load(out).use { d ->
                d.pages.flatMap { pg -> pg.resources.xObjectNames.mapNotNull { (pg.resources.getXObject(it) as? PDImageXObject)?.image } }
            }
        }
        val own = imgs { if (it == 2L) "Otra obra" else "PROYECTO CRA 9" }
        val same = imgs { "PROYECTO CRA 9" }
        assertEquals(2, own.size)
        assertTrue("la foto del informe principal no cambia", own[0].sameAs(same[0]))
        assertFalse("la foto del agregado debe llevar su proyecto", own[1].sameAs(same[1]))
    }
}
