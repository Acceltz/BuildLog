package co.buildlog.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** PDF exportados: viven en files/exports y se abren, comparten o envían a la nube desde aquí. */
object Exports {
    fun dir(c: Context) = File(c.filesDir, "exports").apply { mkdirs() }
    fun list(c: Context): List<File> = dir(c).listFiles { f -> f.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun uri(c: Context, f: File): Uri = FileProvider.getUriForFile(c, c.packageName + ".fileprovider", f)

    fun open(c: Context, f: File) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri(c, f), "application/pdf")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try { c.startActivity(i) } catch (e: ActivityNotFoundException) {
            Toast.makeText(c, "No hay ninguna app para abrir PDF. Usa Compartir.", Toast.LENGTH_LONG).show()
        }
    }

    private fun sendIntent(c: Context, f: File) = Intent(Intent.ACTION_SEND).setType("application/pdf")
        .putExtra(Intent.EXTRA_STREAM, uri(c, f))
        .putExtra(Intent.EXTRA_SUBJECT, f.nameWithoutExtension)
        .putExtra(Intent.EXTRA_TITLE, f.name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun share(c: Context, f: File) {
        c.startActivity(Intent.createChooser(sendIntent(c, f), "Compartir informe").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Comparte varios PDF a la vez (escoger varios informes en el proyecto). Con uno solo es lo mismo que [share]. */
    fun shareMany(c: Context, files: List<File>) {
        if (files.size == 1) { share(c, files[0]); return }
        if (files.isEmpty()) return
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).setType("application/pdf")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files.map { uri(c, it) }))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        c.startActivity(Intent.createChooser(i, "Compartir informes").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Nubes con app propia en el teléfono: el PDF se entrega a esa app, que pregunta la carpeta de destino. Dropbox va directo al del equipo ([Sync.uploadExport]). */
    data class Cloud(val name: String, val pkg: String)
    val clouds = listOf(
        Cloud("Google Drive", "com.google.android.apps.docs"),
        Cloud("OneDrive", "com.microsoft.skydrive"),
    )

    fun sendTo(c: Context, f: File, cloud: Cloud) {
        val i = sendIntent(c, f).setPackage(cloud.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (i.resolveActivity(c.packageManager) != null) { c.startActivity(i); return }
        Toast.makeText(c, "${cloud.name} no está instalado en este teléfono", Toast.LENGTH_LONG).show()
        try {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${cloud.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) { }
    }

    /** Copia el PDF al destino elegido con «Guardar en…» (sirve para cualquier carpeta de Dropbox, Drive, OneDrive o el teléfono). */
    fun copyTo(c: Context, f: File, dest: Uri): Boolean = try {
        c.contentResolver.openOutputStream(dest)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
        true
    } catch (e: Exception) { false }
}
