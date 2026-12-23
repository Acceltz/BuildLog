package co.buildlog.app.sketch.landxml

import android.content.Context
import co.buildlog.app.sketch.Crs
import co.buildlog.app.sketch.PlanCache
import co.buildlog.app.sketch.ProjectAxis
import co.buildlog.app.sketch.Sketch
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanStore
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.coroutines.cancellation.CancellationException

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
           warnings: List<String> = emptyList(), roles: Map<String, SurfRole> = emptyMap(), edits: List<LandEdit> = emptyList()): List<ProjectAxis.Axis> =
        data.mapNotNull { a ->
            if (a.pts.size < 2 || !a.staStart.isFinite() || !(a.length > 1e-6) || a.pts.any { !it.x.isFinite() || !it.y.isFinite() }) null
            else ProjectAxis.Axis(planId, plan, rev, a.name.ifBlank { "Eje" }, a.staStart, a.pts.map { fit.map(it) }, crs, a.eqs, a, file, fit,
                warnings, roles, edits)
        }

    /**
     * ¿El plano de fondo de [s] está ubicado sobre el mapa? No si el esquema no va sobre el mapa, ni si el plano quedó «Sin ubicar»
     * (sin sistema y sin los dos puntos: se puso donde estaba quien lo abrió, así que sus abscisas no dicen nada del sitio;
     * revisión final de la 0.25.0).
     */
    fun located(s: Sketch): Boolean {
        val b = s.base ?: return false
        return s.geo && !(b.how == How.MANUAL && b.epsg == 0)
    }

    /**
     * Los ejes del plano LandXML [s] ([data]: lo leído de su archivo, [warnings] sus avisos); vacío si no tiene plano de fondo o no
     * está ubicado sobre el mapa ([located]). Son los que sirven con el GPS y como ejes del proyecto.
     */
    fun of(s: Sketch, data: List<LxAlignment>, warnings: List<String> = emptyList()): List<ProjectAxis.Axis> =
        if (located(s)) own(s, data, warnings) else emptyList()

    /**
     * Los ejes del plano LandXML [s] aunque esté «Sin ubicar» (vacío sin plano de fondo): para «Dónde queda» de una medida sobre el
     * mismo plano, que sí sirve sin ubicarlo porque el punto medido y el eje pasan por la misma ubicación (segunda revisión de la
     * 0.25.0). Con el GPS o como ejes del proyecto, [of].
     */
    fun own(s: Sketch, data: List<LxAlignment>, warnings: List<String> = emptyList()): List<ProjectAxis.Axis> {
        val b = s.base ?: return emptyList()
        return of(data, s.id, s.title, s.issued?.rev ?: 0, b.file, b.fit, s.crs, warnings, b.roles, b.edits)
    }

    /**
     * Los ejes de los planos LandXML de [sketches]: los del proyecto ([belongs]), no en la papelera, con plano de fondo ubicado sobre
     * el mapa ([located]); [read] da los ejes del archivo de un plano (nulo si no es un LandXML o no se pudo leer: ese plano se salta) y [warn] los
     * avisos de esa lectura. Un archivo que usan varios esquemas en el mismo sitio (un duplicado) da sus ejes una vez.
     */
    fun collect(sketches: List<Sketch>, belongs: (Sketch) -> Boolean, warn: (PlanBase) -> List<String> = { emptyList() },
                read: (PlanBase) -> List<LxAlignment>?): List<ProjectAxis.Axis> {
        val seen = HashSet<Triple<String, Fit, List<LandEdit>>>()
        val out = ArrayList<ProjectAxis.Axis>()
        for (s in sketches) {
            val b = s.base ?: continue
            if (s.deletedAt != 0L || !located(s) || !belongs(s)) continue
            if (!seen.add(Triple(b.file, b.fit, b.edits))) continue
            val axes = runCatching { read(b) }.onFailure { if (it is CancellationException) throw it }.getOrNull() ?: continue
            out += of(s, axes, runCatching { warn(b) }.getOrNull().orEmpty())
        }
        return out
    }

    /**
     * En el teléfono: los ejes de los planos LandXML de [sketches] del proyecto (hacerlo fuera del hilo de la pantalla). [cancelled]
     * corta la lectura (quien la pidió ya no la necesita: `{ !isActive }`); lo que se cortó no se recuerda.
     */
    fun load(c: Context, sketches: List<Sketch>, belongs: (Sketch) -> Boolean, cancelled: () -> Boolean = { false }): List<ProjectAxis.Axis> {
        val dir = PlanStore.dir(c)
        val out = collect(sketches, belongs, { b -> PlanStore.file(dir, b.file)?.let { warnings(it) }.orEmpty() + if (LandEdits.touched(b.edits)) listOf(LandEdits.NOTE) else emptyList() }) { b ->
            // Los cambios van después de la caché: es del archivo, que no cambia.
            PlanStore.file(dir, b.file)?.let { alignments(it, cancelled = cancelled) }?.let { l ->
                LandEdits.apply(LandData(null, null, "", l, emptyList(), emptyList(), emptyList(), emptyList(), emptyList()), b.edits.filter { it !is LandEdit.Surf }).alignments }
        }
        if (cancelled()) throw CancellationException("Lectura cancelada")
        return out
    }

    private class Entry(val len: Long, val at: Long, val axes: List<LxAlignment>?, val warnings: List<String>)

    private val cache = object : LinkedHashMap<String, Entry>(KEEP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > KEEP
    }
    /**
     * Un candado por archivo: dos pedidos del mismo archivo a la vez lo leen una sola vez (el segundo espera y usa la caché). Se
     * quita cuando nadie lo usa (segunda revisión de la 0.25.0: no queda uno por cada plano mientras viva la app).
     */
    private class Gate { val lock = ReentrantLock(); var users = 0 }
    private val gates = HashMap<String, Gate>()

    /** Cuántos candados hay (para las pruebas: cero cuando nadie lee). */
    internal val gateCount: Int get() = synchronized(cache) { gates.size }

    /** Cada cuánto mira [alignments] si lo cortaron mientras espera a que otro termine de leer el mismo archivo. */
    private const val WAIT_MS = 50L

    /**
     * Los ejes del archivo [f] (nulo si no es un LandXML o no se pudo leer: nunca lanza). Se recuerda por ruta, tamaño y fecha: el
     * mismo archivo no se vuelve a leer mientras no cambie; uno que no es LandXML (o dañado) tampoco se vuelve a mirar. Lo pasajero
     * no se recuerda (revisión final de la 0.25.0): una lectura cortada ([cancelled]), sin memoria o con un error del disco da nulo
     * esta vez y se vuelve a intentar la próxima. Dos pedidos del mismo archivo a la vez lo leen una sola vez; el que espera también
     * se puede cortar (segunda revisión de la 0.25.0: no se queda bloqueado hasta que el otro termine).
     */
    fun alignments(f: File, limits: DxfLimits = DxfLimits.forDevice(null), cancelled: () -> Boolean = { false }): List<LxAlignment>? {
        val key = f.path
        val gate = synchronized(cache) { gates.getOrPut(key) { Gate() }.also { it.users++ } }
        try {
            try {
                while (!gate.lock.tryLock(WAIT_MS, TimeUnit.MILLISECONDS)) if (cancelled()) return null
            } catch (e: InterruptedException) { Thread.currentThread().interrupt(); return null }
            try {
                return readLocked(f, key, limits, cancelled)
            } finally { gate.lock.unlock() }
        } finally {
            synchronized(cache) { if (--gate.users == 0) gates.remove(key) }
        }
    }

    private fun readLocked(f: File, key: String, limits: DxfLimits, cancelled: () -> Boolean): List<LxAlignment>? {
        val len = f.length(); val at = f.lastModified()
        synchronized(cache) { cache[key]?.takeIf { it.len == len && it.at == at }?.let { return it.axes } }
        if (cancelled()) return null
        val got = try {
            if (!f.isFile || !looks(f)) null
            else f.inputStream().buffered(1 shl 16).use { LandXmlReader.read(it, limits, setOf(LandPart.ALIGNMENTS), cancelled = cancelled) }
        } catch (e: CancellationException) { return null
        } catch (e: OutOfMemoryError) { return null
        } catch (e: IOException) { return null
        } catch (e: Exception) { null } // no es un LandXML o está dañado: eso no cambia hasta que cambie el archivo
        synchronized(cache) { cache[key] = Entry(len, at, got?.alignments, got?.warnings.orEmpty()) }
        return got?.alignments
    }

    /** Los avisos de la última lectura de [f] con [alignments] (topes, partes dañadas), sin leer nada; vacío si no se ha leído. */
    fun warnings(f: File): List<String> {
        val len = f.length(); val at = f.lastModified()
        return synchronized(cache) { cache[f.path]?.takeIf { it.len == len && it.at == at }?.warnings }.orEmpty()
    }

    /** ¿[f] es un LandXML? (para escoger la superficie de otro plano, 0.28.0). */
    fun isLand(f: File): Boolean = f.isFile && runCatching { looks(f) }.getOrDefault(false)

    /** ¿El comienzo de [f] es de un LandXML (o de un .zip con uno)? */
    private fun looks(f: File): Boolean {
        val b = ByteArray(HEAD)
        var n = 0
        f.inputStream().use { i -> while (n < HEAD) { val r = i.read(b, n, HEAD - n); if (r < 0) break; n += r } }
        return n > 0 && LandXmlReader.looks(b, n)
    }

    // ---------- los datos completos de un plano (para la hoja «Dónde estás») ----------

    /** Lo que se le dice al usuario cuando con el plano abierto ya no cabe otro (revisión final de la 0.25.0). */
    const val NO_ROOM = "Con el plano abierto ya no caben en la memoria del teléfono las cotas de ese otro plano. Ábrelo a él para verlas."

    /** Los datos de otro plano leídos con [full]: a lo sumo uno, y se sueltan al salir del editor ([forget]). */
    private var last: Pair<String, LandData>? = null

    /**
     * Lo que ya está en memoria del plano [file], sin leer nada: si es el plano abierto, sus datos ([PlanCache]; entonces la copia
     * leída con [full], si había, se suelta); si no, lo leído con [full]. Nulo si no está. [edits]: los cambios de ese plano (0.29.0).
     */
    fun fullCached(file: String, edits: List<LandEdit> = emptyList()): LandData? {
        val key = LandEdits.key(file, edits)
        val open = runCatching { PlanCache.get(key)?.land }.getOrNull()
        if (open != null) { forget(key); return open }
        return synchronized(this) { last?.takeIf { it.first == key }?.second }
    }

    /** Suelta los datos de otro plano leídos con [full]: los del archivo [file] o, sin él, los que haya. */
    @Synchronized fun forget(file: String? = null) { if (file == null || last?.first == file) last = null }

    /** El archivo cuyos datos se tienen de [full] (para las pruebas). */
    internal val held: String? @Synchronized get() = last?.first

    /**
     * Los topes para leer otro plano junto al plano [open] que ya está en memoria: lo que queda de [lim] después de sus líneas, sus
     * puntos, sus textos y sus superficies (dos planos grandes no caben a la vez en un teléfono de 2 GB, como con las referencias
     * externas). Nulo si ya no queda nada.
     */
    internal fun room(lim: DxfLimits, open: DxfDrawing?): DxfLimits? {
        if (open == null) return lim
        val surf = open.land?.surfaces?.sumOf { it.nPts.toLong() + it.nTri } ?: 0L
        val room = lim.maxVertices.toLong() - open.lines.vertices - open.points.count - surf
        val roomEnt = lim.maxEntities.toLong() - open.lines.count - open.points.count - open.texts.size
        if (room <= 0 || roomEnt <= 0) return null
        return lim.copy(maxVertices = room.toInt(), maxEntities = roomEnt.toInt())
    }

    /**
     * Ejes y superficies del plano [file] (lo que «Dónde estás» necesita de un plano LandXML que no es el abierto), leídos con lo
     * que queda de los topes del teléfono después del plano abierto [open]; se guarda a lo sumo uno (el anterior se suelta antes de
     * leer). Hacerlo fuera del hilo de la pantalla. Lanza [DxfError] con el mensaje para el usuario si no se puede leer o no cabe.
     */
    fun full(c: Context, file: String, open: DxfDrawing?, edits: List<LandEdit> = emptyList(), cancelled: () -> Boolean = { false }): LandData =
        full(file, PlanStore.file(PlanStore.dir(c), file), open, DxfLimits.forDevice(null), edits, cancelled)

    internal fun full(file: String, f: File?, open: DxfDrawing?, lim: DxfLimits, edits: List<LandEdit> = emptyList(), cancelled: () -> Boolean = { false }): LandData {
        fullCached(file, edits)?.let { return it }
        forget()
        val room = room(lim, open) ?: throw DxfError(NO_ROOM)
        val src = f?.takeIf { it.isFile } ?: throw DxfError("El archivo de ese plano no está en este teléfono.")
        val data = LandEdits.apply(src.inputStream().buffered(1 shl 16).use {
            LandXmlReader.read(it, room, setOf(LandPart.ALIGNMENTS, LandPart.SURFACES), cancelled = cancelled)
        }, edits)
        synchronized(this) { last = LandEdits.key(file, edits) to data }
        return data
    }
}
