package co.buildlog.app.sketch.dxfin

import android.content.Context
import co.buildlog.app.Limits
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Proj
import co.buildlog.app.sketch.landxml.LandEdit
import co.buildlog.app.sketch.landxml.LandEdits
import co.buildlog.app.sketch.landxml.LandLayers
import co.buildlog.app.sketch.landxml.SurfRole
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream

/**
 * Un plano recibido (DXF) de fondo del esquema. El archivo se guarda en la app tal como llegó ([PlanStore]) y aquí va solo cómo se
 * ubica y cómo se ve: va en el JSON del esquema como «base» (solo si hay plano; la 0.16 lo ignora).
 *
 * [epsg]: el sistema propio del plano (0 = coordenadas locales); [fit]: del plano al sistema del esquema; [box]: la caja del
 * dibujo en coordenadas del plano (x0, y0, x1, y1), sin lo suelto lejos; [vis]: capas que el usuario prendió o apagó (lo demás,
 * como venga en el archivo); [alpha]: opacidad del plano; [clip]: si no es nulo, solo lo de adentro va al mapa (etapa 6.2).
 */
data class PlanBase(
    val file: String,
    val name: String,
    val how: How,
    val epsg: Int,
    val fit: Fit,
    val box: List<Double>? = null,
    val vis: Map<String, Boolean> = emptyMap(),
    val alpha: Float = 0.8f,
    val clip: PlanClip? = null,
    /** Capas con candado: se ven, pero no se escogen ni se les pegan los imanes (0.23). */
    val lock: Set<String> = emptySet(),
    /** Capas congeladas: no se dibujan (más rápido en teléfonos de 2 GB) (0.23). */
    val freeze: Set<String> = emptySet(),
    /**
     * Planos pegados a mano a las referencias externas que faltan (0.24.0): nombre corto de la referencia ([PlanXref.key]) → el
     * archivo en [PlanStore]. Las que no están aquí se buscan entre los planos recibidos con el mismo nombre.
     */
    val xrefs: Map<String, String> = emptyMap(),
    /** Lo que el usuario dijo que es cada superficie de un LandXML ([LandLayers.surface] → terreno o diseño) (0.28.0). */
    val roles: Map<String, SurfRole> = emptyMap(),
    /** Los cambios al diseño de un LandXML hechos en la app (0.29.0): el archivo no se toca. */
    val edits: List<LandEdit> = emptyList(),
    /** Contra qué se compara cada grupo de puntos medidos en obra (0.30.0): el grupo → [co.buildlog.app.sketch.landxml.Built.Option.key]. */
    val built: Map<String, String> = emptyMap(),
) {
    /** Si la capa [layer] se ve: lo que escogió el usuario o, si no escogió, lo del archivo ([fileDefault]); congelada, nunca. */
    fun visible(layer: String, fileDefault: Boolean): Boolean = layer !in freeze && (vis[layer] ?: fileDefault)

    /** Si a la capa [layer] se le pegan los imanes y se puede escoger: se ve y no tiene candado. */
    fun snaps(layer: String, fileDefault: Boolean): Boolean = visible(layer, fileDefault) && layer !in lock

    /** Dos puntos del plano bien separados (las esquinas de [box], o alrededor del punto fijo de [fit]). */
    fun anchors(): Pair<P, P> {
        val b = box
        if (b != null && b.size == 4 && (b[2] - b[0] > 1e-6 || b[3] - b[1] > 1e-6)) return P(b[0], b[1]) to P(b[2], b[3])
        return P(fit.p0.x - 500, fit.p0.y - 500) to P(fit.p0.x + 500, fit.p0.y + 500)
    }
}

/** El campo «base» del JSON del esquema. */
object PlanBaseJson {
    private fun how(s: String) = when (s) { "geodata" -> How.GEODATA; "guess" -> How.GUESS; "points" -> How.POINTS; else -> How.MANUAL }
    private fun key(h: How) = when (h) { How.GEODATA -> "geodata"; How.GUESS -> "guess"; How.POINTS -> "points"; How.MANUAL -> "manual" }

    fun write(b: PlanBase): JSONObject {
        val f = b.fit
        val o = JSONObject().put("file", b.file).put("name", b.name).put("how", key(b.how)).put("epsg", b.epsg)
            .put("fit", JSONArray(listOf(f.p0.x, f.p0.y, f.w0.x, f.w0.y, f.ar, f.ai).map { it + 0.0 }))
            .put("alpha", b.alpha.toDouble())
        b.box?.let { l -> o.put("box", JSONArray(l.map { it + 0.0 })) }
        if (b.vis.isNotEmpty()) o.put("vis", JSONObject().apply { b.vis.forEach { (k, v) -> put(k, v) } })
        // Solo si hay algo: los planos de antes escriben el mismo JSON de siempre.
        if (b.lock.isNotEmpty()) o.put("lock", JSONArray(b.lock.toList()))
        if (b.freeze.isNotEmpty()) o.put("freeze", JSONArray(b.freeze.toList()))
        b.clip?.let { c -> o.put("clip", JSONObject().put("cloud", c.cloud).put("pts", JSONArray(c.pts.flatMap { listOf(it.x, it.y) }))) }
        if (b.xrefs.isNotEmpty()) o.put("xrefs", JSONObject().apply { b.xrefs.forEach { (k, v) -> put(k, v) } })
        if (b.roles.isNotEmpty()) o.put("roles", JSONObject().apply { b.roles.forEach { (k, v) -> put(k, v.key) } })
        if (b.edits.isNotEmpty()) o.put("edits", LandEdits.json(b.edits))
        if (b.built.isNotEmpty()) o.put("built", JSONObject().apply { b.built.forEach { (k, v) -> put(k, v) } })
        return o
    }

    /** Lo que viene raro se arregla o se descarta; un archivo con un nombre que no es de la app deja el esquema sin plano. */
    fun read(o: JSONObject?): PlanBase? {
        if (o == null) return null
        val file = o.optString("file")
        if (!PlanStore.validId(file)) return null
        val fa = o.optJSONArray("fit")
        val nums = if (fa != null && fa.length() == 6) DoubleArray(6) { fa.optDouble(it) } else null
        val fit = nums?.takeIf { v -> v.all { it.isFinite() } && (v[4] != 0.0 || v[5] != 0.0) }
            ?.let { Fit(P(it[0], it[1]), P(it[2], it[3]), it[4], it[5]) } ?: Fit.ID
        val ba = o.optJSONArray("box")
        val box = if (ba != null && ba.length() == 4) List(4) { ba.optDouble(it) }.takeIf { v -> v.all { it.isFinite() } } else null
        val vis = LinkedHashMap<String, Boolean>()
        o.optJSONObject("vis")?.let { v -> v.keys().asSequence().take(5000).forEach { k -> vis[Limits.cut(k, 255)] = v.optBoolean(k, true) } }
        val lock = names(o.optJSONArray("lock"))
        val freeze = names(o.optJSONArray("freeze"))
        val epsg = o.optInt("epsg").takeIf { e -> Proj.KNOWN.any { it.epsg == e } } ?: 0
        val alpha = o.optDouble("alpha", 0.8).takeIf { it.isFinite() } ?: 0.8
        return PlanBase(file, Limits.cut(o.optString("name"), NAME_MAX), how(o.optString("how")), epsg, fit, box, vis,
            alpha.coerceIn(0.1, 1.0).toFloat(), clip(o.optJSONObject("clip")), lock, freeze, xrefs(o.optJSONObject("xrefs")), roles(o.optJSONObject("roles")),
            LandEdits.read(o.optJSONArray("edits")), o.optJSONObject("built")?.let { j -> j.keys().asSequence().take(XREFS_MAX).associate { Limits.cut(it, 255) to Limits.cut(j.optString(it), 300) } }.orEmpty())
    }

    private fun roles(o: JSONObject?): Map<String, SurfRole> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, SurfRole>()
        for (k in o.keys().asSequence().take(XREFS_MAX)) SurfRole.entries.firstOrNull { it.key.isNotEmpty() && it.key == o.optString(k) }?.let { out[Limits.cut(k, 255)] = it }
        return out
    }

    /** Los planos pegados: hasta [XREFS_MAX], con nombres de hasta [NAME_MAX] letras y archivos que son de la app. */
    private fun xrefs(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (k in o.keys().asSequence().take(XREFS_MAX)) {
            val id = o.optString(k)
            if (k.isNotBlank() && (PlanStore.validId(id) || id == NO_XREF)) out[Limits.cut(k, NAME_MAX)] = id
        }
        return out
    }

    /** Una lista de nombres de capa (candado, congeladas): con el mismo límite que [PlanBase.vis] (5000 de hasta 255 letras). */
    private fun names(a: JSONArray?): Set<String> {
        if (a == null) return emptySet()
        val out = LinkedHashSet<String>()
        for (i in 0 until minOf(a.length(), 5000)) a.optString(i).takeIf { it.isNotEmpty() }?.let { out += Limits.cut(it, 255) }
        return out
    }

    /** El recorte: de 3 a [PlanCut.MAX_PTS] puntas con números de verdad; si no, sin recorte (se ve el plano entero). */
    private fun clip(o: JSONObject?): PlanClip? {
        val a = o?.optJSONArray("pts") ?: return null
        if (a.length() % 2 != 0 || a.length() < 6 || a.length() > 2 * PlanCut.MAX_PTS) return null
        val v = DoubleArray(a.length()) { a.optDouble(it) }
        if (!v.all { it.isFinite() }) return null
        return PlanClip(List(v.size / 2) { P(v[2 * it], v[2 * it + 1]) }, o.optBoolean("cloud", true))
    }

    const val NAME_MAX = 120
    const val XREFS_MAX = 200
    /** En [PlanBase.xrefs]: el usuario quitó el plano pegado a esa referencia; no se vuelve a pegar uno que se llame igual. */
    const val NO_XREF = "-"
}

/**
 * Los planos recibidos, guardados tal como llegaron en `files/planos/<id>.dxf`. Un plano puede servir a varios esquemas (al
 * duplicar uno se comparte); se borra cuando ningún esquema, ni en la papelera, lo usa ([clean]).
 */
object PlanStore {
    /** Espacio que se deja libre al copiar un plano: las fotos y la sincronización también necesitan. */
    const val KEEP_FREE = 256L shl 20

    private val ID = Regex("[A-Za-z0-9_-]{1,64}")

    fun dir(c: Context) = File(c.filesDir, "planos").apply { mkdirs() }

    fun validId(id: String) = ID.matches(id)

    /** El archivo del plano [id]; nulo si el id no es de los que pone la app. */
    fun file(dir: File, id: String): File? = if (validId(id)) File(dir, "$id.dxf") else null

    /**
     * Copia [input] a la carpeta sin cambiarlo y devuelve su id. Si pasa de [maxBytes] no deja nada y lanza [DxfError]. No cierra
     * [input].
     */
    fun save(dir: File, input: InputStream, maxBytes: Long, cancelled: () -> Boolean = { false }): String {
        dir.mkdirs()
        val id = java.lang.Long.toString(System.currentTimeMillis(), 36) + java.lang.Long.toString((Math.random() * 1e9).toLong(), 36)
        val tmp = File(dir, "$id.tmp")
        try {
            tmp.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                var total = 0L
                while (true) {
                    val r = input.read(buf)
                    if (r < 0) break
                    total += r
                    // «Cancelar» y el espacio libre también mientras se copia: un DWG de 1,5 GB no se podía cancelar y dejaba el
                    // teléfono sin espacio (auditoría 2026-12-14, hallazgo 17).
                    if (cancelled()) throw java.util.concurrent.CancellationException("Copia cancelada")
                    if (total and ((16L shl 20) - 1) < r && dir.usableSpace in 1 until KEEP_FREE) throw DxfError("No hay espacio en el teléfono para " +
                        "guardar este plano: deja libres al menos ${KEEP_FREE shr 20} MB más y vuelve a intentarlo.")
                    if (total > maxBytes) throw DxfError("El plano pasa de ${maxBytes / (1024 * 1024)} MB: es muy grande para el teléfono. " +
                        "En el PC guarda solo la parte que necesitas (comando EXPORTAR o «Guardar como» con lo seleccionado).")
                    out.write(buf, 0, r)
                }
            }
            val f = File(dir, "$id.dxf")
            if (!tmp.renameTo(f)) throw java.io.IOException("No se pudo guardar el plano")
            return id
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    /**
     * Borra los planos que no están en [used] y lo que quedó a medias, si tienen más de un día: así no se borra el plano que se
     * acaba de abrir en un esquema que todavía no se ha guardado, ni el que se quitó y se puede deshacer.
     */
    fun clean(dir: File, used: Set<String>, now: Long = System.currentTimeMillis()) {
        dir.listFiles()?.forEach { f ->
            if (!f.isFile || f.lastModified() > now - 86_400_000L) return@forEach
            if (f.name.endsWith(".tmp") || f.name.substringBeforeLast('.') !in used) f.delete()
        }
    }
}
