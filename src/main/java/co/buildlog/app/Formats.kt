package co.buildlog.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Un formato de entidad para el encabezado del PDF: datos, logo y (opcional) membrete en imagen. */
data class EntityFormat(
    val id: String, val entity: String, val nit: String = "", val title: String = "", val code: String = "",
    val version: String = "", val date: String = "",
    /** Usar el membrete (imagen sacada de un PDF) como encabezado en vez de la tabla dibujada. */
    val letterhead: Boolean = false,
) {
    val builtIn get() = id in Formats.BUILT_IN_IDS
}

/**
 * Biblioteca de formatos: IDU e INVIAS (con su nombre y NIT oficiales) y los que crea el usuario o importa de un PDF.
 * El formato activo se copia a los datos de la empresa ([CompanyInfo]); lo que se edita allí se guarda de vuelta aquí.
 * Código, versión y fecha los escribe el usuario: cambian con cada actualización del formato de la entidad.
 */
object Formats {
    val builtIn = listOf(
        // NIT verificados el 2026-12-11: IDU en documentos de la UIAF y del propio IDU; INVÍAS en invias.gov.co.
        EntityFormat("IDU", "INSTITUTO DE DESARROLLO URBANO - IDU", "899.999.081-6", "REGISTRO FOTOGRÁFICO"),
        EntityFormat("INVIAS", "INSTITUTO NACIONAL DE VÍAS - INVÍAS", "800.215.807-2", "REGISTRO FOTOGRÁFICO"),
    )
    val BUILT_IN_IDS = setOf("IDU", "INVIAS")

    fun dir(c: Context) = File(c.filesDir, "formatos").apply { mkdirs() }
    fun logoFile(c: Context, id: String) = File(dir(c), "$id-logo.png")
    fun headFile(c: Context, id: String) = File(dir(c), "$id-membrete.png")

    private fun p(c: Context) = c.getSharedPreferences("formatos", Context.MODE_PRIVATE)

    private fun saved(c: Context): List<EntityFormat> = try {
        val a = JSONArray(p(c).getString("lista", "[]"))
        (0 until a.length()).map { i ->
            a.getJSONObject(i).let {
                EntityFormat(it.getString("id"), it.optString("entity"), it.optString("nit"), it.optString("title"), it.optString("code"),
                    it.optString("version"), it.optString("date"), it.optBoolean("letterhead"))
            }
        }
    } catch (e: Exception) { emptyList() }

    /** IDU e INVIAS (con lo que el usuario les haya cambiado) y luego los propios. */
    fun all(c: Context): List<EntityFormat> {
        val s = saved(c)
        return builtIn.map { b -> s.firstOrNull { it.id == b.id } ?: b } + s.filter { it.id !in BUILT_IN_IDS }
    }

    fun byId(c: Context, id: String) = all(c).firstOrNull { it.id == id }

    fun save(c: Context, f: EntityFormat) {
        val list = saved(c).filter { it.id != f.id } + f
        val a = JSONArray()
        for (x in list) a.put(JSONObject().put("id", x.id).put("entity", x.entity).put("nit", x.nit).put("title", x.title).put("code", x.code)
            .put("version", x.version).put("date", x.date).put("letterhead", x.letterhead))
        p(c).edit().putString("lista", a.toString()).apply()
    }

    fun delete(c: Context, id: String) {
        val keep = saved(c).filter { it.id != id }
        p(c).edit().putString("lista", "[]").apply()
        keep.forEach { save(c, it) }
        logoFile(c, id).delete(); headFile(c, id).delete()
    }

    /** Logo que trae la app (hoy solo assets/logos/invias.png, de Wikimedia Commons, dominio público), si está incluido. */
    private fun bundledLogo(c: Context, id: String): ByteArray? = try {
        c.assets.open("logos/${id.lowercase()}.png").use { it.readBytes() }
    } catch (e: Exception) { null }

    /** Activa el formato: copia sus datos al encabezado del PDF y su logo y membrete a los archivos que usa el PDF. */
    fun activate(c: Context, f: EntityFormat): CompanyInfo {
        val co = CompanyStore.load(c).copy(form = f.id, entity = f.entity, formNit = f.nit, formTitle = f.title, formCode = f.code,
            formVersion = f.version, formDate = f.date, formImage = f.letterhead && headFile(c, f.id).exists())
        CompanyStore.save(c, co)
        val logo = CompanyStore.entityLogo(c)
        val own = logoFile(c, f.id)
        when {
            own.exists() -> own.copyTo(logo, overwrite = true)
            // El que trae la app viene grande (3 403 px): se guarda reducido a 800 px, como cualquier logo.
            f.id in BUILT_IN_IDS -> bundledLogo(c, f.id)?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
                ?.let { saveLogo(c, f.id, it); logoFile(c, f.id).copyTo(logo, overwrite = true) } ?: logo.delete()
            else -> logo.delete()
        }
        val head = headFile(c, f.id)
        if (head.exists()) head.copyTo(CompanyStore.letterhead(c), overwrite = true) else CompanyStore.letterhead(c).delete()
        return co
    }

    /** Guarda en la biblioteca lo que está activo (datos y logo), para no perderlo al cambiar de formato. */
    fun keepActive(c: Context, co: CompanyInfo) {
        if (co.form.isEmpty()) return
        save(c, EntityFormat(co.form, co.entity, co.formNit, co.formTitle, co.formCode, co.formVersion, co.formDate, letterhead = co.formImage))
        val logo = CompanyStore.entityLogo(c)
        if (logo.exists()) logo.copyTo(logoFile(c, co.form), overwrite = true) else logoFile(c, co.form).delete()
    }

    fun newId() = "u" + System.currentTimeMillis()

    /** Guarda un logo (de la galería o sacado de un PDF) para el formato [id], como PNG de máximo 800 px. */
    fun saveLogo(c: Context, id: String, b: Bitmap) {
        val k = minOf(1f, 800f / maxOf(b.width, b.height))
        val s = if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b
        logoFile(c, id).outputStream().use { s.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun saveLogo(c: Context, id: String, uri: Uri): Boolean = CompanyStore.setLogo(c, uri, logoFile(c, id))

    /** Recorta la franja de arriba de la página ([fraction] del alto) y la guarda como membrete del formato [id]. */
    fun saveHead(c: Context, id: String, page: Bitmap, fraction: Float) {
        val h = (page.height * fraction).toInt().coerceIn(8, page.height)
        val out = Bitmap.createBitmap(page.width, h, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(page, 0f, 0f, null) }
        headFile(c, id).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/**
 * Lectura del texto de un formato en PDF: datos del encabezado (entidad, NIT, título, código, versión, fecha) y los
 * títulos de sus secciones. Es solo texto, sin Android: se prueba en el PC.
 */
object FormatText {
    data class Fields(val entity: String = "", val nit: String = "", val title: String = "", val code: String = "",
                      val version: String = "", val date: String = "")

    private val entityWords = Regex("(?iu)\\b(instituto|alcald[ií]a|ministerio|agencia|secretar[ií]a|empresa|unidad|corporaci[óo]n|gobernaci[óo]n|consorcio|municipio|departamento|superintendencia|fondo|uni[óo]n temporal)\\b")
    private val titleWords = Regex("(?iu)\\b(formato|informe|registro|acta|bit[áa]cora|reporte|lista de chequeo|inspecci[óo]n|planilla|control)\\b")
    private val nitRx = Regex("(?iu)\\bNIT\\.?\\s*(?:N[°ºo.]\\s*)?[:.]?\\s*(\\d{1,3}(?:[.\\s]?\\d{3}){2}\\s*-\\s*\\d|\\d{9,10}(?:\\s*-\\s*\\d)?)")
    private val codeRx = Regex("(?iu)c[óo]d(?:igo|\\.)\\s*[:.]?\\s*([A-Z0-9][A-Z0-9\\-._/]{1,25})")
    private val versionRx = Regex("(?iu)versi[óo]n\\s*[:.]?\\s*(\\d{1,3}(?:\\.\\d{1,2})?)")
    private val dateRx = Regex("(?iu)fecha(?:\\s+de\\s+(?:aprobaci[óo]n|emisi[óo]n|vigencia|actualizaci[óo]n|elaboraci[óo]n))?\\s*[:.]?\\s*" +
        "(\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}|\\d{4}[/\\-.]\\d{1,2}[/\\-.]\\d{1,2}|\\d{1,2}\\s+de\\s+[a-záéíóú]+\\s+de\\s+\\d{4})")
    private val meta = Regex("(?iu)(c[óo]digo|versi[óo]n|fecha|nit\\b|p[áa]gina|p[áa]g\\.)")

    private fun lines(text: String) = text.lines().map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }

    fun fields(text: String): Fields {
        val ls = lines(text)
        val entity = ls.firstOrNull { it.length in 5..110 && entityWords.containsMatchIn(it) && !meta.containsMatchIn(it) } ?: ""
        val title = ls.firstOrNull { it.length in 5..110 && it != entity && titleWords.containsMatchIn(it) && !meta.containsMatchIn(it) } ?: ""
        fun g(rx: Regex) = rx.find(text)?.groupValues?.get(1)?.trim() ?: ""
        return Fields(entity, g(nitRx).replace(Regex("\\s*-\\s*"), "-"), title, g(codeRx), g(versionRx), g(dateRx))
    }

    /** Títulos de sección: los numerados («1. INFORMACIÓN GENERAL», «2.1 Personal») y, si no hay, las líneas en mayúsculas. */
    fun headings(text: String, skip: Set<String> = emptySet()): List<Pair<String, Boolean>> {
        val numbered = Regex("^(\\d{1,2}(?:\\.\\d{1,2}){0,2})[.)]?\\s+([A-ZÁÉÍÓÚÑ][^:]{2,80})$")
        val seen = HashSet<String>()
        val out = ArrayList<Pair<String, Boolean>>()
        val skipN = skip.map { it.lowercase() }.toSet()
        for (l0 in lines(text)) {
            val l = l0.replace(Regex("\\s*\\.{3,}\\s*\\d*$"), "").replace(Regex("\\s+\\d{1,3}$"), "").trim() // índice: «Título ..... 5»
            if (l.lowercase() in skipN || meta.containsMatchIn(l)) continue
            val m = numbered.find(l)
            val letters = l.count { it.isLetter() }
            val caps = letters >= 5 && l.count { it.isUpperCase() } >= letters * 0.85 && l.length <= 70 && l.split(' ').size <= 9
            val h = when {
                m != null -> true to l
                caps -> false to l
                else -> null
            } ?: continue
            if (seen.add(h.second.lowercase())) out += h.second to h.first
            if (out.size >= 40) break
        }
        // Si hay títulos numerados, esos mandan; las mayúsculas quedan como opción sin marcar.
        return out
    }

    /** Un título de sección pasa a parte de plantilla; los de fotos quedan como sección con 4 fotos por página. */
    fun part(h: String) = Components.Part(h, "", if (Regex("(?iu)foto|registro fotogr").containsMatchIn(h)) "FOUR" else "")
}
