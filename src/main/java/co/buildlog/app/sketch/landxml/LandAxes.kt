package co.buildlog.app.sketch.landxml

import android.content.Context
import co.buildlog.app.sketch.Crs
import co.buildlog.app.sketch.PlanCache
import co.buildlog.app.sketch.ProjectAxis
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanStore
import java.io.File

/**
 * Los ejes de los planos LandXML del proyecto (0.25.0), emitidos o no: sirven de ejes del proyecto ([ProjectAxis]) para «Usar K…»
 * en Editar texto, «Calcular con el GPS» en la cámara y «Dónde estás» en la vista del plano (el mapa no los usa). Del archivo
 * guardado de cada plano se leen solo los ejes ([LandPart.ALIGNMENTS]), con caché en memoria por archivo (ruta, tamaño y fecha).
 * Lo puro se prueba en el PC (`EjeLandXmlTest`).
 */
object LandAxes {
    /** Cuántos archivos se recuerdan (los ejes pesan poco). */
    private const val KEEP = 16
    /** Cuánto del comienzo del archivo se mira para saber si es un LandXML. */
    private const val HEAD = 4096

    /**
     * Los ejes de [data] como ejes del proyecto: de [planId] ([plan] su título, [rev] su revisión emitida o 0), con sus puntos pasados
     * por [fit] al sistema [crs] del esquema; guardan el eje del archivo, [file] y [fit] para volver a sus datos, y [warnings] (los
     * avisos de la lectura del archivo). Los sin largo se saltan.
     */
    fun of(data: List<LxAlignment>, planId: String, plan: String, rev: Int, file: String, fit: Fit, crs: Crs,
           warnings: List<String> = emptyList()): List<ProjectAxis.Axis> =
        data.mapNotNull { a ->
            if (a.pts.size < 2 || !a.staStart.isFinite() || !(a.length > 1e-6) || a.pts.any { !it.x.isFinite() || !it.y.isFinite() }) null
            else ProjectAxis.Axis(planId, plan, rev, a.name.ifBlank { "Eje" }, a.staStart, a.pts.map { fit.map(it) }, crs, a.eqs, a, file, fit,
                warnings)
        }

    /** Los ejes del plano LandXML [s] ([data]: lo leído de su archivo, [warnings] sus avisos); vacío si no tiene plano de fondo o no va sobre el mapa. */
    fun of(s: Sketch, data: List<LxAlignment>, warnings: List<String> = emptyList()): List<ProjectAxis.Axis> {
        val b = s.base ?: return emptyList()
        if (!s.geo) return emptyList()
        return of(data, s.id, s.title, s.issued?.rev ?: 0, b.file, b.fit, s.crs, warnings)
    }

    /**
     * Los ejes de los planos LandXML de [sketches]: los del proyecto ([belongs]), no en la papelera, sobre el mapa y con plano de
     * fondo; [read] da los ejes del archivo de un plano (nulo si no es un LandXML o no se pudo leer: ese plano se salta) y [warn] los
     * avisos de esa lectura. Un archivo que usan varios esquemas en el mismo sitio (un duplicado) da sus ejes una vez.
     */
    fun collect(sketches: List<Sketch>, belongs: (Sketch) -> Boolean, warn: (PlanBase) -> List<String> = { emptyList() },
                read: (PlanBase) -> List<LxAlignment>?): List<ProjectAxis.Axis> {
        val seen = HashSet<Pair<String, Fit>>()
        val out = ArrayList<ProjectAxis.Axis>()
        for (s in sketches) {
            val b = s.base ?: continue
            if (s.deletedAt != 0L || !s.geo || !belongs(s)) continue
            if (!seen.add(b.file to b.fit)) continue
            val axes = runCatching { read(b) }.getOrNull() ?: continue
            out += of(s, axes, runCatching { warn(b) }.getOrNull().orEmpty())
        }
        return out
    }

    /** En el teléfono: los ejes de los planos LandXML de [sketches] del proyecto (hacerlo fuera del hilo de la pantalla). */
    fun load(c: Context, sketches: List<Sketch>, belongs: (Sketch) -> Boolean): List<ProjectAxis.Axis> {
        val dir = PlanStore.dir(c)
        return collect(sketches, belongs, { b -> PlanStore.file(dir, b.file)?.let { warnings(it) }.orEmpty() }) { b ->
            PlanStore.file(dir, b.file)?.let { alignments(it) }
        }
    }

    private class Entry(val len: Long, val at: Long, val axes: List<LxAlignment>?, val warnings: List<String>)

    private val cache = object : LinkedHashMap<String, Entry>(KEEP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > KEEP
    }

    /**
     * Los ejes del archivo [f] (nulo si no es un LandXML o no se pudo leer: nunca lanza). Se recuerda por ruta, tamaño y fecha: el
     * mismo archivo no se vuelve a leer mientras no cambie; uno que no es LandXML tampoco se vuelve a mirar.
     */
    fun alignments(f: File, limits: DxfLimits = DxfLimits.forDevice(null)): List<LxAlignment>? {
        val key = f.path
        val len = f.length(); val at = f.lastModified()
        synchronized(cache) { cache[key]?.takeIf { it.len == len && it.at == at }?.let { return it.axes } }
        val got = runCatching {
            if (!f.isFile || !looks(f)) null
            else f.inputStream().buffered(1 shl 16).use { LandXmlReader.read(it, limits, setOf(LandPart.ALIGNMENTS)) }
        }.getOrNull()
        synchronized(cache) { cache[key] = Entry(len, at, got?.alignments, got?.warnings.orEmpty()) }
        return got?.alignments
    }

    /** Los avisos de la última lectura de [f] con [alignments] (topes, partes dañadas), sin leer nada; vacío si no se ha leído. */
    fun warnings(f: File): List<String> {
        val len = f.length(); val at = f.lastModified()
        return synchronized(cache) { cache[f.path]?.takeIf { it.len == len && it.at == at }?.warnings }.orEmpty()
    }

    /** ¿El comienzo de [f] es de un LandXML (o de un .zip con uno)? */
    private fun looks(f: File): Boolean {
        val b = ByteArray(HEAD)
        var n = 0
        f.inputStream().use { i -> while (n < HEAD) { val r = i.read(b, n, HEAD - n); if (r < 0) break; n += r } }
        return n > 0 && LandXmlReader.looks(b, n)
    }

    // ---------- los datos completos de un plano (para la hoja «Dónde estás») ----------

    private var last: Pair<String, LandData>? = null

    /** Lo que ya se leyó del plano [file] con [full] (o el plano abierto hace poco), sin leer nada; nulo si no está. */
    @Synchronized fun fullCached(file: String): LandData? =
        last?.takeIf { it.first == file }?.second ?: runCatching { PlanCache.get(file)?.land }.getOrNull()

    /**
     * Ejes y superficies del plano [file] (lo que «Dónde estás» necesita de un plano LandXML que no es el abierto), con caché de uno.
     * Hacerlo fuera del hilo de la pantalla. Lanza [DxfError] con el mensaje para el usuario si no se puede leer.
     */
    fun full(c: Context, file: String, cancelled: () -> Boolean = { false }): LandData {
        fullCached(file)?.let { return it }
        val f = PlanStore.file(PlanStore.dir(c), file)?.takeIf { it.isFile }
            ?: throw DxfError("El archivo de ese plano no está en este teléfono.")
        val data = f.inputStream().buffered(1 shl 16).use {
            LandXmlReader.read(it, DxfLimits.forDevice(null), setOf(LandPart.ALIGNMENTS, LandPart.SURFACES), cancelled = cancelled)
        }
        synchronized(this) { last = file to data }
        return data
    }
}
