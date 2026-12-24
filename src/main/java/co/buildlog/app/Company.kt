package co.buildlog.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File

/** Datos de la empresa que salen en el PDF (portada, encabezado y pie). Todo es opcional. */
data class CompanyInfo(
    val name: String = "", val nit: String = "", val address: String = "", val phone: String = "", val email: String = "",
    /** «Elaborado por» en la portada. */
    val author: String = "",
    /** Texto libre del pie de página (centro). */
    val footer: String = "",
    /** Encabezado con logo y empresa en cada página (no en la portada). */
    val header: Boolean = true,
    /** Encabezado de formato de entidad: "" (no), "IDU", "INVIAS" u "OTRA"; con el nombre de la entidad, título, código, versión y fecha. */
    val form: String = "", val entity: String = "", val formTitle: String = "", val formCode: String = "",
    val formVersion: String = "", val formDate: String = "",
    /** NIT de la entidad del formato; [formImage]: el encabezado es la imagen del membrete ([CompanyStore.letterhead]) tal cual. */
    val formNit: String = "", val formImage: Boolean = false,
    /** Bloque de firma al final del PDF: firma dibujada (si hay), nombre («Elaborado por»), cargo y matrícula. */
    val sign: Boolean = false, val role: String = "", val license: String = "",
) {
    /** Línea secundaria: NIT · teléfono · correo · dirección, lo que haya. */
    fun details() = listOfNotNull(nit.takeIf { it.isNotBlank() }?.let { "NIT $it" }, phone.ifBlank { null }, email.ifBlank { null }, address.ifBlank { null })
        .joinToString(" · ")
}

object CompanyStore {
    private fun p(c: Context) = c.getSharedPreferences("empresa", Context.MODE_PRIVATE)

    fun load(c: Context): CompanyInfo = p(c).let {
        CompanyInfo(
            it.getString("name", "")!!, it.getString("nit", "")!!, it.getString("address", "")!!, it.getString("phone", "")!!,
            it.getString("email", "")!!, it.getString("author", "")!!, it.getString("footer", "")!!, it.getBoolean("header", true),
            it.getString("form", "")!!, it.getString("entity", "")!!, it.getString("formTitle", "")!!, it.getString("formCode", "")!!,
            it.getString("formVersion", "")!!, it.getString("formDate", "")!!,
            it.getString("formNit", "")!!, it.getBoolean("formImage", false),
            it.getBoolean("sign", false), it.getString("role", "")!!, it.getString("license", "")!!,
        )
    }

    fun save(c: Context, i: CompanyInfo) = p(c).edit()
        .putString("name", i.name).putString("nit", i.nit).putString("address", i.address).putString("phone", i.phone)
        .putString("email", i.email).putString("author", i.author).putString("footer", i.footer).putBoolean("header", i.header)
        .putString("form", i.form).putString("entity", i.entity).putString("formTitle", i.formTitle).putString("formCode", i.formCode)
        .putString("formVersion", i.formVersion).putString("formDate", i.formDate)
        .putString("formNit", i.formNit).putBoolean("formImage", i.formImage)
        .putBoolean("sign", i.sign).putString("role", i.role).putString("license", i.license).apply()


    fun logo(c: Context) = File(c.filesDir, "logo.png")
    /** Logo de la entidad (IDU, INVIAS…) para el encabezado de formato. */
    fun entityLogo(c: Context) = File(c.filesDir, "logo-entidad.png")
    /** Firma dibujada en la app (PNG con fondo transparente). */
    fun signature(c: Context) = File(c.filesDir, "firma.png")
    /** Imágenes de la configuración que viajan en la copia de seguridad (con el mismo nombre). */
    /** Membrete sacado de un PDF (la franja de arriba de la página), para usarlo como encabezado tal cual. */
    fun letterhead(c: Context) = File(c.filesDir, "membrete.png")
    fun images(c: Context) = listOf(logo(c), entityLogo(c), signature(c), letterhead(c))

    /** Cambia cuando cambia algo de esto: los datos o una de las imágenes. */
    fun key(c: Context): String = load(c).toString() + images(c).map { it.lastModified() }

    /** Copia el logo elegido como PNG de máximo 800 px (conserva la transparencia). */
    fun setLogo(c: Context, uri: Uri, to: File = logo(c)): Boolean = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > 1600) sample *= 2
        // Un logo fotografiado con la cámara trae la orientación en el EXIF: sin girarlo salía acostado en el PDF.
        val b0 = Img.upright(c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }!!,
            Img.orientation(c, uri))
        val k = minOf(1f, 800f / maxOf(b0.width, b0.height))
        val b = if (k < 1f) Bitmap.createScaledBitmap(b0, (b0.width * k).toInt().coerceAtLeast(1), (b0.height * k).toInt().coerceAtLeast(1), true) else b0
        to.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        true
    } catch (e: Exception) { false }

    fun removeLogo(c: Context) { logo(c).delete() }
}
