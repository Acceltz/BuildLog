package co.buildlog.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.contentstream.operator.state.SetGraphicsStateParameters
import com.tom_roush.pdfbox.contentstream.operator.state.SetMatrix
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.TimeZone

/**
 * Congela el PDF del informe de hoy (0.16.0): un informe fijo (portada con foto, textos, 4 fotos generadas aquí, foto dentro de
 * un texto, tabla, hallazgo con antes/después, tabla de hallazgos, firma y formato de entidad IDU) se exporta con el motor real
 * y se resume en JSON: número de páginas y, por página, su tamaño, las imágenes (píxeles, posición y tamaño en la página, en
 * orden de dibujo) y las líneas de texto. Ese resumen se compara con el dorado, texto contra texto.
 *
 * - El dorado va en el APK de prueba: src/androidTest/assets/dorados/informe-pdf.json. Si no está, se compara con el que
 *   quedó en el teléfono de una corrida anterior; si tampoco, se escribe allí y la prueba pasa avisando en el registro
 *   (`adb logcat -s Dorados`). Así se crea el primero: correr, `adb pull` (ver abajo), revisar y hacer commit.
 * - Regenerar a propósito: argumento de instrumentación `-e dorados.actualizar true` (escribe el nuevo en el teléfono).
 * - En el teléfono quedan siempre lo obtenido (informe-pdf.obtenido.json y .pdf) para comparar o abrirlo:
 *   `adb pull /sdcard/Android/data/co.buildlog.app.debug/files/dorados/ build/dorados-telefono/`.
 *
 * Lo que cambia solo, fijado aquí sin tocar la app: la fecha del pie (hoy) se reemplaza por «<HOY>»; zona horaria
 * (America/Bogota) e idioma (es-CO) fijos durante la prueba; todas las fotos con fecha (si no, se usa la del archivo).
 * El peso de cada imagen no se compara (depende del codificador JPEG de cada teléfono); sí sus píxeles.
 * Como las demás pruebas del teléfono: contexto aislado (preferencias «dorado_», archivos en cache/prueba-dorado), nunca
 * connectedAndroidTest. Ver la guía de pruebas del proyecto, «Pruebas que congelan lo de hoy».
 */
@RunWith(AndroidJUnit4::class)
class PdfDoradoDeviceTest {
    private val prefsNames = listOf("pdf", "empresa", "formatos")

    private class Isolated(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("dorado_$name", mode)
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }

    private lateinit var base: Context
    private lateinit var root: File
    private lateinit var c: Isolated
    private lateinit var tz: TimeZone
    private lateinit var locale: Locale

    @Before fun setUp() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "prueba-dorado").apply { deleteRecursively(); mkdirs() }
        c = Isolated(base, root)
        prefsNames.forEach { c.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        tz = TimeZone.getDefault(); locale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("America/Bogota"))
        Locale.setDefault(Locale.forLanguageTag("es-CO"))
    }

    @After fun tearDown() {
        TimeZone.setDefault(tz); Locale.setDefault(locale)
        prefsNames.forEach { c.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit(); base.deleteSharedPreferences("dorado_$it") }
        root.deleteRecursively()
    }

    // ---------- el informe fijo ----------
    /** Una foto de colores con su número, del tamaño pedido (el contenido no importa: el resumen usa sus píxeles). */
    private fun photo(name: String, w: Int, h: Int, color: Int, label: String): String {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(color)
            drawRect(w * 0.1f, h * 0.6f, w * 0.9f, h * 0.9f, Paint().apply { this.color = Color.DKGRAY })
            drawText(label, w * 0.1f, h * 0.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE; textSize = h * 0.2f })
        }
        Img.file(c, name).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return name
    }

    private fun png(f: File, w: Int, h: Int, draw: Canvas.() -> Unit) {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).draw()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val t0 = 1_765_200_000_000L // 8 de diciembre de 2025, 8:20 a. m. en Bogotá

    private fun empresaYFormato() {
        CompanyStore.save(c, CompanyInfo(name = "Consorcio Vías del Centro", nit = "900.123.456-7", address = "Cra 9 # 5-20, Bogotá",
            phone = "601 555 0101", email = "obra@ejemplo.co", author = "Ing. Ana Pérez", footer = "Contrato IDU-1234-2026",
            sign = true, role = "Residente de interventoría", license = "25202-123456 CND"))
        png(CompanyStore.logo(c), 400, 160) { drawColor(Color.rgb(21, 101, 192)); drawCircle(80f, 80f, 60f, Paint().apply { color = Color.WHITE }) }
        png(CompanyStore.signature(c), 600, 200) {
            drawLine(40f, 150f, 560f, 60f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; strokeWidth = 8f })
        }
        // IDU no trae logo propio en la app: el encabezado de formato usa el de la empresa.
        Formats.activate(c, Formats.builtIn.first { it.id == "IDU" }.copy(code = "FO-GC-01", version = "3", date = "01/12/2026"))
    }

    /** El «antes» está en otro informe (llega por lookup, como en la app). */
    private val antes = ItemE(id = 50, reportId = 2, position = 0, type = "photo", title = "Sumidero tapado", photo = "antes.jpg",
        note = "Lleno de lodo y basuras.", createdAt = t0 - 7 * 86_400_000L, station = "K0+150")

    private fun items(): List<ItemE> {
        photo("obra-1.jpg", 1600, 1200, Color.rgb(70, 130, 180), "1")
        photo("obra-2.jpg", 1200, 1600, Color.rgb(46, 125, 50), "2")
        photo("obra-3.jpg", 1600, 900, Color.rgb(239, 108, 0), "3")
        photo("antes.jpg", 1200, 900, Color.rgb(110, 110, 110), "A")
        photo("despues.jpg", 1200, 900, Color.rgb(0, 131, 143), "D")
        val tabla = TableData(listOf("Aspecto", "Cumple", "Observación"), listOf(
            listOf("Uso de casco y chaleco", "Sí", "Todo el personal"), listOf("Señalización de la zanja", "No", "Falta cinta en el costado sur"),
            listOf("Orden y aseo", "Sí", "")))
        return listOf(
            ItemE(id = 1, reportId = 1, position = 0, type = "text", title = "Resumen de la semana",
                body = "Se avanzó en la excavación del costado norte y en la instalación de la tubería de 24 pulgadas entre el K0+100 y el " +
                    "K0+180. El contratista cumplió el 92 % de lo programado; la lluvia del miércoles detuvo la obra cuatro horas.\n" +
                    "Se revisaron el plan de manejo de tránsito y la señalización nocturna.", createdAt = t0),
            ItemE(id = 2, reportId = 1, position = 1, type = "photo", title = "Excavación costado norte", photo = "obra-1.jpg",
                note = "Profundidad de 1,80 m con entibado.", createdAt = t0 + 60_000, station = "K0+120", lat = 4.6097, lon = -74.0817,
                status = Finding.OPEN, kind = "SST|Excavación sin señalizar"),
            ItemE(id = 3, reportId = 1, position = 2, type = "photo", title = "Tubería instalada", photo = "obra-2.jpg",
                note = "Tramo de 12 m listo para prueba hidráulica.", createdAt = t0 + 120_000, station = "K0+180"),
            ItemE(id = 4, reportId = 1, position = 3, type = "text", title = "Avance de redes", body = "Instalación de la cámara de inspección.",
                createdAt = t0 + 180_000),
            ItemE(id = 5, reportId = 1, position = 4, type = "photo", title = "Cámara de inspección", photo = "obra-3.jpg", note = "Sin tapa.",
                createdAt = t0 + 240_000, parentId = 4),
            ItemE(id = 6, reportId = 1, position = 5, type = "table", title = "Lista de chequeo SST", body = tabla.json(), createdAt = t0 + 300_000),
            ItemE(id = 7, reportId = 1, position = 6, type = "photo", title = "Sumidero limpio", photo = "despues.jpg",
                note = "Se retiró el lodo y se reparó la rejilla.", createdAt = t0 + 360_000, station = "K0+150", beforeId = 50,
                status = Finding.CLOSED, kind = "AMBIENTAL|Sumidero obstruido"),
            ItemE(id = 8, reportId = 1, position = 7, type = "text", title = "Conclusiones",
                body = "La obra avanza según lo previsto. Queda abierto el hallazgo de señalización.", createdAt = t0 + 420_000,
                status = Finding.PROGRESS),
        )
    }

    // ---------- resumen del PDF ----------
    /** Imágenes que dibuja la página, en orden: píxeles, esquina inferior izquierda y tamaño en la página (puntos). */
    private class Images : PDFStreamEngine() {
        val found = ArrayList<String>()
        init {
            addOperator(Concatenate()); addOperator(SetGraphicsStateParameters()); addOperator(Save()); addOperator(Restore()); addOperator(SetMatrix())
        }
        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            if (operator.name == "Do") {
                when (val x = resources.getXObject(operands[0] as COSName)) {
                    is PDImageXObject -> graphicsState.currentTransformationMatrix.let { m ->
                        found += "${x.width}x${x.height} px en (${f(m.translateX)}, ${f(m.translateY)}) de ${f(m.scalingFactorX)} x ${f(m.scalingFactorY)} pt"
                    }
                    is PDFormXObject -> showForm(x)
                }
                return
            }
            super.processOperator(operator, operands)
        }
    }

    private fun summary(pdf: File, today: Set<String>): String {
        val sb = StringBuilder()
        PDDocument.load(pdf).use { d ->
            sb.append("{\n  \"paginas\": ").append(d.numberOfPages).append(",\n  \"hojas\": [\n")
            for (k in 0 until d.numberOfPages) {
                val page: PDPage = d.getPage(k)
                val text = PDFTextStripper().apply { startPage = k + 1; endPage = k + 1; lineSeparator = "\n" }.getText(d)
                val lines = text.split('\n').map { l -> today.fold(l.trimEnd()) { a, t -> a.replace(t, "<HOY>") } }.filter { it.isNotBlank() }
                val imgs = Images().apply { processPage(page) }.found
                sb.append("    {\n      \"pagina\": ").append(k + 1).append(",\n")
                sb.append("      \"tamano\": ").append(q("${f(page.mediaBox.width, 2)} x ${f(page.mediaBox.height, 2)}")).append(",\n")
                sb.append("      \"imagenes\": ").append(list(imgs)).append(",\n")
                sb.append("      \"texto\": ").append(list(lines)).append("\n")
                sb.append("    }").append(if (k < d.numberOfPages - 1) ",\n" else "\n")
            }
            sb.append("  ]\n}\n")
        }
        return sb.toString()
    }

    private fun list(l: List<String>) = if (l.isEmpty()) "[]" else l.joinToString(",\n", "[\n", "\n      ]") { "        " + q(it) }

    @Test fun informeCompleto_igualAlDorado() {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(c)
        empresaYFormato()
        val r = ReportE(id = 1, groupId = 1, title = "Informe semanal de interventoría N.º 49", createdAt = t0, coverId = 2, tags = "SST")
        val out = File(c.cacheDir, "informe-dorado.pdf")
        val before = Fmt.day(System.currentTimeMillis())
        PdfExporter(c, PdfSettings()).export("PROYECTO CRA 9", r, items(), into = out, lookup = mapOf(antes.id to antes))
        val got = summary(out, setOf(before, Fmt.day(System.currentTimeMillis())))

        val dir = (base.getExternalFilesDir("dorados") ?: File(base.filesDir, "dorados")).apply { mkdirs() }
        File(dir, "informe-pdf.obtenido.json").writeText(got, Charsets.UTF_8)
        out.copyTo(File(dir, "informe-pdf.obtenido.pdf"), overwrite = true)
        val update = InstrumentationRegistry.getArguments().getString("dorados.actualizar") == "true"
        val saved = File(dir, "informe-pdf.json")
        val committed = try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("dorados/informe-pdf.json").use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: java.io.IOException) { null }
        val want = if (update) null else committed ?: saved.takeIf { it.exists() }?.readText(Charsets.UTF_8)
        if (want == null) {
            saved.writeText(got, Charsets.UTF_8)
            Log.w(TAG, (if (update) "Dorado del PDF regenerado a propósito" else "No había dorado del PDF: se escribió el primero") +
                " en ${saved.path}. Revisarlo y copiarlo a src/androidTest/assets/dorados/informe-pdf.json (adb pull ${saved.path}).")
            got.chunked(3000).forEach { Log.i(TAG, it) }
            return
        }
        assertEquals("El PDF cambió (lo obtenido: ${dir.path}/informe-pdf.obtenido.json). Si es a propósito: -e dorados.actualizar true " +
            "y copiar el nuevo a src/androidTest/assets/dorados/informe-pdf.json", want.replace("\r\n", "\n"), got)
        Log.i(TAG, "El PDF es igual al dorado (${if (committed != null) "el del APK de prueba" else saved.path}).")
    }

    private companion object {
        const val TAG = "Dorados"
        fun f(v: Float, dec: Int = 1) = String.format(Locale.US, "%.${dec}f", v)
        /** Texto JSON entre comillas (UTF-8 tal cual; solo se escapan comillas, barra invertida y caracteres de control). */
        fun q(s: String) = buildString {
            append('"')
            for (ch in s) when {
                ch == '"' || ch == '\\' -> append('\\').append(ch)
                ch < ' ' -> append(String.format(Locale.US, "\\u%04x", ch.code))
                else -> append(ch)
            }
            append('"')
        }
    }
}
