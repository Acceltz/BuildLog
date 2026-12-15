package co.buildlog.app.sketch

import android.content.Context
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Los archivos de una revisión emitida para el Dropbox del equipo (etapa 2): el PDF del plano (con el mapa de fondo si se puede),
 * el DXF 2013 (con GEODATA sobre el mapa) y, si tiene ejes o puntos, el LandXML. Son los mismos de «Compartir», pero de la revisión
 * congelada y en su propia carpeta (no la de compartir, que puede estar en uso).
 */
object PlanCloud {
    /** Todos los tipos que pueden subir (para limpiar lo guardado de cada uno). */
    val ALL = listOf("pdf", "dxf", "xml")

    /** Lo que sube de [s]: PDF y DXF siempre; LandXML solo si hay ejes o puntos (si no, no sirve en Civil 3D). */
    fun kinds(s: Sketch): List<String> = if (LandXml.has(s)) ALL else ALL - "xml"

    /** Escribe el archivo [ext] de [s] en [dir] y lo devuelve. Pide el mapa (el PDF): no en el hilo de la pantalla. */
    suspend fun write(c: Context, s: Sketch, ext: String, dir: File): File {
        dir.mkdirs()
        val f = File(dir, "plano.$ext")
        when (ext) {
            "pdf" -> {
                val (plan, prims) = SketchFiles.plan(c, s)
                val map = try { PlanImage.map(c, s, plan, 2000.0) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                try { PlanImage.pdf(c, plan, prims, map, f) } finally { map?.first?.recycle() }
            }
            "dxf" -> f.writeBytes(SketchFiles.dxfBytes(c, s))
            "xml" -> f.writeText(LandXml.write(s, app = "BuildLog " + co.buildlog.app.Updates.installedName(c)), Charsets.UTF_8)
            else -> error("tipo desconocido: $ext")
        }
        return f
    }
}
