package co.buildlog.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import co.buildlog.app.sketch.El
import co.buildlog.app.sketch.Kind
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.PlanRef
import co.buildlog.app.sketch.Purpose
import co.buildlog.app.sketch.SketchStore
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.Random
import java.util.TimeZone

/**
 * Muestras del PDF del informe para mirarlas (no compara nada): varios informes fijos con todos los diseños, papel, plano,
 * tabla larga, hallazgos, textos raros y marca. Quedan en el teléfono en `Android/data/co.buildlog.app.debug/files/muestras/`
 * con un `resumen.txt` (páginas, peso y tiempo de cada una). Se corren a propósito:
 * `am instrument -w -e class co.buildlog.app.PdfMuestrasDeviceTest -e pdf.muestras true …`.
 *
 * `cienFotos` (aparte, `-e pdf.cien true`): 100 fotos de 4000×3000 en un PDF, con la memoria más alta medida mientras se arma.
 * Es la prueba de memoria del teléfono de 2 GB (un teléfono virtual de 2 GB).
 *
 * Contexto aislado como PdfDoradoDeviceTest (preferencias «muestras_», archivos en cache/prueba-muestras).
 */
@RunWith(AndroidJUnit4::class)
class PdfMuestrasDeviceTest {
    private val prefsNames = listOf("pdf", "empresa", "formatos")

    private class Isolated(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("muestras_$name", mode)
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }

    private lateinit var base: Context
    private lateinit var root: File
    private lateinit var c: Isolated
    private lateinit var tz: TimeZone
    private lateinit var locale: Locale
    private lateinit var out: File
    private val log = StringBuilder()

    @Before fun setUp() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "prueba-muestras").apply { deleteRecursively(); mkdirs() }
        c = Isolated(base, root)
        prefsNames.forEach { c.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        tz = TimeZone.getDefault(); locale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("America/Bogota"))
        Locale.setDefault(Locale.forLanguageTag("es-CO"))
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(c)
        out = File(base.getExternalFilesDir(null) ?: base.filesDir, "muestras").apply { mkdirs() }
    }

    @After fun tearDown() {
        TimeZone.setDefault(tz); Locale.setDefault(locale)
        prefsNames.forEach { c.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit(); base.deleteSharedPreferences("muestras_$it") }
        root.deleteRecursively()
    }

    private fun arg(k: String) = InstrumentationRegistry.getArguments().getString(k) == "true"

    // ---------- fotos con detalle (para juzgar nitidez y compresión) ----------
    /** Una foto «de obra» sintética: cielo, terreno con textura, figuras, rayas finas y letra pequeña, del tamaño pedido. */
    private fun photo(name: String, w: Int, h: Int, seed: Int): String {
        val f = Img.file(c, name)
        if (f.exists()) return name
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        val rnd = Random(seed.toLong())
        val sky = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h * 0.45f, Color.rgb(120, 170, 220), Color.rgb(220, 235, 245), Shader.TileMode.CLAMP) }
        cv.drawRect(0f, 0f, w.toFloat(), h * 0.45f, sky)
        val ground = Paint().apply { shader = LinearGradient(0f, h * 0.45f, 0f, h.toFloat(), Color.rgb(150, 120, 90), Color.rgb(90, 75, 60), Shader.TileMode.CLAMP) }
        cv.drawRect(0f, h * 0.45f, w.toFloat(), h.toFloat(), ground)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // Textura: piedras y manchas.
        repeat(2500) {
            p.color = Color.rgb(60 + rnd.nextInt(120), 50 + rnd.nextInt(100), 40 + rnd.nextInt(80))
            cv.drawCircle(rnd.nextFloat() * w, h * 0.45f + rnd.nextFloat() * h * 0.55f, 1f + rnd.nextFloat() * w / 400f, p)
        }
        // Una «estructura»: columnas y una viga, y una señal naranja.
        p.color = Color.rgb(170, 170, 165)
        for (k in 0 until 4) cv.drawRect(w * (0.15f + k * 0.2f), h * 0.25f, w * (0.18f + k * 0.2f), h * 0.7f, p)
        cv.drawRect(w * 0.12f, h * 0.22f, w * 0.82f, h * 0.27f, p)
        p.color = Color.rgb(240, 120, 0); cv.drawCircle(w * 0.88f, h * 0.6f, w * 0.05f, p)
        // Rayas de 1 px (malla) y letra pequeña: lo que se pierde primero al bajar la resolución.
        p.color = Color.BLACK; p.strokeWidth = 1f
        for (k in 0 until 40) { val x = w * 0.05f + k * 3f; cv.drawLine(x, h * 0.78f, x, h * 0.92f, p) }
        p.textSize = h / 40f
        cv.drawText("K0+120  Concreto 3000 psi  Rejilla Ø 1/2\" c/0,20 m", w * 0.25f, h * 0.84f, p)
        p.textSize = h / 70f
        cv.drawText("Letra pequeña para ver la nitidez: abcdefghijklmnñopqrstuvwxyz 0123456789", w * 0.25f, h * 0.9f, p)
        // Ruido fino, como el de una foto real.
        val px = IntArray(w)
        for (y in 0 until h step 2) {
            b.getPixels(px, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val d = rnd.nextInt(17) - 8
                val o = px[x]
                px[x] = Color.rgb((Color.red(o) + d).coerceIn(0, 255), (Color.green(o) + d).coerceIn(0, 255), (Color.blue(o) + d).coerceIn(0, 255))
            }
            b.setPixels(px, 0, w, 0, y, w, 1)
        }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        b.recycle()
        return name
    }

    private fun png(f: File, w: Int, h: Int, draw: Canvas.() -> Unit) {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).draw()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val t0 = 1_765_200_000_000L // 8 de diciembre de 2025, 8:20 a. m. en Bogotá

    private fun empresa(form: Boolean) {
        CompanyStore.save(c, CompanyInfo(name = "Consorcio Vías del Centro", nit = "900.123.456-7", address = "Cra 9 # 5-20, Bogotá",
            phone = "601 555 0101", email = "obra@ejemplo.co", author = "Ing. Residente de prueba", footer = "Contrato IDU-1234-2026",
            sign = true, role = "Residente de interventoría", license = "25202-123456 CND"))
        png(CompanyStore.logo(c), 400, 160) {
            drawColor(Color.rgb(21, 101, 192)); drawCircle(80f, 80f, 60f, Paint().apply { color = Color.WHITE })
            drawText("CVC", 170f, 105f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 70f; isFakeBoldText = true })
        }
        png(CompanyStore.signature(c), 600, 200) {
            drawLine(40f, 150f, 560f, 60f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; strokeWidth = 8f })
        }
        if (form) Formats.activate(c, Formats.builtIn.first { it.id == "IDU" }.copy(code = "FO-GC-01", version = "3", date = "01/12/2026"))
    }

    private val antes get() = ItemE(id = 50, reportId = 2, position = 0, type = "photo", title = "Sumidero tapado", photo = photo("antes.jpg", 2400, 1800, 50),
        note = "Lleno de lodo y basuras.", createdAt = t0 - 7 * 86_400_000L, station = "K0+150")

    private fun tabla(n: Int) = TableData(listOf("Ítem", "Descripción", "Und", "Cantidad", "Valor unitario", "Observación"),
        (1..n).map { k -> listOf("$k", "Actividad de obra número $k " + if (k % 4 == 0) "con una descripción más larga que ocupa dos renglones" else "",
            if (k % 3 == 0) "m³" else "m²", String.format(Locale.US, "%,.2f", k * 13.75).replace(',', '#').replace('.', ',').replace('#', '.'),
            "$ " + String.format(Locale.US, "%,d", 18_500 * k).replace(',', '.'), if (k % 5 == 0) "Pendiente de medir" else "") })

    private fun items(extraRows: Int = 0, extraFindings: Int = 0): List<ItemE> {
        val chequeo = TableData(listOf("Aspecto", "Cumple", "Observación"), listOf(
            listOf("Uso de casco y chaleco", "Sí", "Todo el personal"), listOf("Señalización de la zanja", "No", "Falta cinta en el costado sur"),
            listOf("Orden y aseo", "Sí", "")))
        val base = listOf(
            ItemE(id = 1, reportId = 1, position = 0, type = "text", title = "Resumen de la semana",
                body = "Se avanzó en la excavación del costado norte y en la instalación de la tubería de 24 pulgadas entre el K0+100 y el " +
                    "K0+180. El contratista cumplió el 92 % de lo programado; la lluvia del miércoles detuvo la obra cuatro horas.\n" +
                    "Se revisaron el plan de manejo de tránsito y la señalización nocturna.", createdAt = t0),
            ItemE(id = 2, reportId = 1, position = 1, type = "photo", title = "Excavación costado norte", photo = photo("obra-1.jpg", 2400, 1800, 1),
                note = "Profundidad de 1,80 m con entibado. Se verificó el nivel freático y la estabilidad de los taludes antes de continuar.",
                createdAt = t0 + 60_000, station = "K0+120", lat = 4.6097, lon = -74.0817, status = Finding.OPEN, kind = "SST|Excavación sin señalizar"),
            ItemE(id = 3, reportId = 1, position = 2, type = "photo", title = "Tubería instalada", photo = photo("obra-2.jpg", 1800, 2400, 2),
                note = "Tramo de 12 m listo para prueba hidráulica.", createdAt = t0 + 120_000, station = "K0+180"),
            ItemE(id = 9, reportId = 1, position = 3, type = "photo", title = "Relleno compactado", photo = photo("obra-4.jpg", 2400, 1800, 4),
                note = "Capas de 20 cm compactadas con canguro.", createdAt = t0 + 130_000, station = "K0+140"),
            ItemE(id = 10, reportId = 1, position = 4, type = "photo", title = "Acopio de materiales", photo = photo("obra-5.jpg", 2400, 1350, 5),
                note = "", createdAt = t0 + 140_000, station = "K0+100"),
            ItemE(id = 4, reportId = 1, position = 5, type = "text", title = "Avance de redes", body = "Instalación de la cámara de inspección.",
                createdAt = t0 + 180_000),
            ItemE(id = 5, reportId = 1, position = 6, type = "photo", title = "Cámara de inspección", photo = photo("obra-3.jpg", 2400, 1350, 3), note = "Sin tapa.",
                createdAt = t0 + 240_000, parentId = 4),
            ItemE(id = 6, reportId = 1, position = 7, type = "table", title = "Lista de chequeo SST", body = chequeo.json(), createdAt = t0 + 300_000),
            ItemE(id = 7, reportId = 1, position = 8, type = "photo", title = "Sumidero limpio", photo = photo("despues.jpg", 2400, 1800, 7),
                note = "Se retiró el lodo y se reparó la rejilla.", createdAt = t0 + 360_000, station = "K0+150", beforeId = 50,
                status = Finding.CLOSED, kind = "AMBIENTAL|Sumidero obstruido"),
        )
        val more = buildList {
            if (extraRows > 0) add(ItemE(id = 20, reportId = 1, position = 20, type = "table", title = "Cantidades de obra ejecutadas", body = tabla(extraRows).json(), createdAt = t0 + 400_000))
            for (k in 0 until extraFindings) add(ItemE(id = 100L + k, reportId = 1, position = 30 + k, type = "text", title = "Hallazgo de seguimiento ${k + 1}",
                body = "Descripción corta del hallazgo ${k + 1}.", status = Finding.all[k % 3], station = "K0+${100 + k * 10}", createdAt = t0 + 500_000 + k))
        }
        val end = ItemE(id = 8, reportId = 1, position = 99, type = "text", title = "Conclusiones",
            body = "La obra avanza según lo previsto. Queda abierto el hallazgo de señalización.", createdAt = t0 + 420_000, status = Finding.PROGRESS)
        return base + more + end
    }

    private val report = ReportE(id = 1, groupId = 1, title = "Informe semanal de interventoría N.º 49", createdAt = t0, coverId = 2, tags = "SST")

    private fun pages(f: File) = com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { it.numberOfPages }

    private fun make(name: String, s: PdfSettings, list: List<ItemE> = items(), r: ReportE = report) {
        val f = File(out, "$name.pdf")
        val t = System.currentTimeMillis()
        PdfExporter(c, s).export("PROYECTO CRA 9", r, list, into = f, lookup = mapOf(antes.id to antes))
        val ms = System.currentTimeMillis() - t
        val line = "$name: ${pages(f)} páginas, ${f.length() / 1024} KB, $ms ms"
        log.append(line).append('\n'); Log.i(TAG, line)
    }

    /** Un esquema local (sin mapa) emitido: Rev 1. */
    private fun sketch(): String {
        val s = SketchStore.create(c, "Andén norte", "PROYECTO CRA 9")
        val d = s.copy(els = listOf(El(1, Kind.WALK, listOf(P(0.0, 0.0), P(30.0, 0.0)), "Andén 1", w = 2.0, h = 1.0)))
        SketchStore.issue(c, d, Purpose.RECORD, "")
        return s.id
    }

    @Test fun muestras() {
        assumeTrue("Solo a propósito: -e pdf.muestras true", arg("pdf.muestras"))
        File(out, "resumen.txt").delete()
        // 1. Sin datos de la empresa: lo que ve quien no ha configurado nada.
        make("01-sin-empresa", PdfSettings())
        // 2. Con empresa (encabezado con logo) en cada diseño.
        empresa(form = false)
        for ((k, lay) in listOf("FOUR", "THREE", "TWO", "GRID", "SIDE", "FULL").withIndex()) make("0${k + 2}-empresa-${lay.lowercase()}", PdfSettings(layout = lay))
        // 3. Formato IDU, tabla larga y muchos hallazgos, en carta.
        empresa(form = true)
        make("08-idu-carta-tabla-larga", PdfSettings(paper = "CARTA"), items(extraRows = 45, extraFindings = 30))
        // 4. Oficio, con la marca sobre la foto y calidad alta.
        make("09-idu-oficio-marca-alta", PdfSettings(paper = "OFICIO", stamp = true, quality = "ALTA"))
        // 5. Plano en medio del informe.
        val id = sketch()
        val conPlano = items().let { l -> l.take(2) + ItemE(id = 60, reportId = 1, position = 2, type = "sketch", title = "Andén norte", body = PlanRef(id, 1).body) + l.drop(2) }
        make("10-idu-plano", PdfSettings(), conPlano)
        // 6. Textos raros: emojis, otros alfabetos y símbolos técnicos.
        val raros = listOf(
            ItemE(id = 1, reportId = 1, position = 0, type = "text", title = "Obra «norte» 👷 € 1.000 ✓",
                body = "Resistencia f'c ≥ 21 MPa y asentamiento ≤ 10 cm; Δh ≈ 0,5 m; μ = 0,3; α = 30°; 3 m² y 2 m³; ±2 cm; " +
                    "✅ cumple, ❌ no cumple, ⚠️ atención, → sigue. Chino: 中文, hebreo: עברית, árabe: العربية."),
            ItemE(id = 2, reportId = 1, position = 1, type = "photo", title = "Foto 😀 con emoji", photo = photo("obra-1.jpg", 2400, 1800, 1),
                note = "Nota con ✔ y ✗ y 👍.", createdAt = t0),
        )
        make("11-textos-raros", PdfSettings(cover = false), raros, report.copy(coverId = 0))
        File(out, "resumen.txt").appendText(log.toString())
    }

    /**
     * Memoria y peso con 100 fotos de 4000×3000 (la prueba del teléfono de 2 GB). Diseño y calidad de fábrica, o los de
     * `-e pdf.cien.diseno FULL` y `-e pdf.cien.calidad ALTA`.
     */
    @Test fun cienFotos() {
        assumeTrue("Solo a propósito: -e pdf.cien true", arg("pdf.cien"))
        val lay = InstrumentationRegistry.getArguments().getString("pdf.cien.diseno") ?: PdfSettings().layout
        val q = InstrumentationRegistry.getArguments().getString("pdf.cien.calidad") ?: PdfSettings().quality
        empresa(form = true)
        // 5 fotos distintas de 4000×3000 copiadas a 100 nombres (generar 100 tarda demasiado; el PDF las lee una por una igual).
        val src = (1..5).map { photo("grande-$it.jpg", 4000, 3000, 200 + it) }
        val list = (1..100).map { k ->
            val name = "foto-$k.jpg"
            Img.file(c, src[k % 5]).copyTo(Img.file(c, name), overwrite = true)
            ItemE(id = k.toLong(), reportId = 1, position = k, type = "photo", title = "Registro $k", photo = name,
                note = "Nota de la foto $k con una descripción de dos líneas para que el pie tenga el largo de un informe real.",
                createdAt = t0 + k * 60_000L, station = "K0+${100 + k}")
        }
        val rt = Runtime.getRuntime()
        var peakJava = 0L; var peakNative = 0L
        val run = java.util.concurrent.atomic.AtomicBoolean(true)
        val watch = Thread {
            while (run.get()) {
                peakJava = maxOf(peakJava, rt.totalMemory() - rt.freeMemory())
                peakNative = maxOf(peakNative, Debug.getNativeHeapAllocatedSize())
                Thread.sleep(100)
            }
        }.apply { start() }
        val f = File(out, "cien-fotos.pdf")
        val t = System.currentTimeMillis()
        try {
            PdfExporter(c, PdfSettings(layout = lay, quality = q)).export("PROYECTO CRA 9", report.copy(coverId = 1), list, into = f)
        } finally { run.set(false); watch.join() }
        val ms = System.currentTimeMillis() - t
        val pss = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss
        val line = "cien-fotos $lay $q: ${pages(f)} páginas, ${f.length() / 1024} KB, $ms ms; pico Java ${peakJava shr 20} MB " +
            "(límite ${rt.maxMemory() shr 20} MB), pico nativo ${peakNative shr 20} MB, PSS al terminar ${pss shr 10} MB"
        Log.i(TAG, line)
        File(out, "cien-fotos.txt").appendText(line + "\n")
    }

    private companion object { const val TAG = "Muestras" }
}
