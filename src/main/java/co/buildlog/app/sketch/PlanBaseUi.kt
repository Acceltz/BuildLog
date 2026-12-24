package co.buildlog.app.sketch

import android.content.Context
import android.location.Location
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import co.buildlog.app.Geo
import co.buildlog.app.Limits
import co.buildlog.app.sketch.dxfin.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import kotlin.math.abs

/** El último plano leído queda en memoria: volver al esquema no lo lee otra vez. */
object PlanCache {
    private var id: String? = null
    private var d: DxfDrawing? = null
    private var pasted: List<Pasted> = emptyList()
    @Synchronized fun get(id: String): DxfDrawing? = if (this.id == id) d else null
    /** Los planos que se le pegaron al dibujo guardado con [id] (0.24.0). */
    @Synchronized fun pasted(id: String): List<Pasted> = if (this.id == id) pasted else emptyList()
    fun put(id: String, d: DxfDrawing, pasted: List<Pasted> = emptyList()) {
        synchronized(this) { this.id = id; this.d = d; this.pasted = pasted }
        // Si «Dónde estás» tenía leído este mismo plano, esa copia se suelta: ya está aquí (fuera del candado: LandAxes también mira aquí).
        co.buildlog.app.sketch.landxml.LandAxes.forget(id)
    }
}

/** Los textos del plano en el sistema del esquema (se dibujan encima del mapa: el fondo sin internet puede no traer letras). */
class PlanTextsWorld(val x: DoubleArray, val y: DoubleArray, val h: DoubleArray, val rot: DoubleArray, val rgb: IntArray, val t: List<DxfText>) {
    companion object {
        fun of(d: DxfDrawing, fit: Fit): PlanTextsWorld {
            val n = d.texts.size
            val x = DoubleArray(n); val y = DoubleArray(n); val h = DoubleArray(n); val r = DoubleArray(n); val c = IntArray(n)
            for (i in 0 until n) {
                val t = d.texts[i]
                val w = fit.map(P(t.x, t.y))
                x[i] = w.x; y[i] = w.y; h[i] = t.h * fit.scale; r[i] = t.rot + fit.rotDeg
                c[i] = t.rgb
            }
            return PlanTextsWorld(x, y, h, r, c, d.texts)
        }
    }
}

/** El plano de fondo en el editor: lo leído del archivo, sus líneas listas para dibujar y lo que se está mostrando (avisos, panel, diálogos). */
class PlanState {
    var drawing by mutableStateOf<DxfDrawing?>(null)
    var drawingId: String? = null
    var busy by mutableStateOf<String?>(null)
    var progress by mutableFloatStateOf(-1f)
    /** El usuario tocó «Cancelar» mientras se leía. */
    @Volatile var cancel = false
    /** ¿Lo que se ve ya tiene los cambios guardados en [b]? Mientras no, no se abre otro cambio: saldría de datos viejos (0.29.0). */
    fun fresh(b: PlanBase?) = b != null && drawingId == planKey(b)
    /** Se está aplicando un cambio al diseño (0.29.0): es corto y no se cancela. */
    var applying by mutableStateOf(false)
    /** La última lectura que empezó: una cancelada no apaga el aviso de la que sigue. */
    var turn: Any? = null
    var missing by mutableStateOf(false)
    /** Las líneas de lo que se muestra, con sus versiones para ver de lejos (0.18.1: ya no van al mapa como GeoJSON). */
    var lines by mutableStateOf<PlanLines?>(null)
    var texts by mutableStateOf<PlanTextsWorld?>(null)
    var report by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var sheet by mutableStateOf(false)
    /** La hoja «Capas del plano» (0.23). */
    var layers by mutableStateOf(false)
    /** La hoja «Lo que el plano no muestra» (0.20.0). */
    var missingSheet by mutableStateOf(false)
    /** Los planos que se le pegaron a sus referencias externas (0.24.0): se ven y se quitan en «Capas del plano». */
    var pasted by mutableStateOf<List<Pasted>>(emptyList())
    /** La hoja abierta a pantalla completa (0.27.0); nulo: se ve el modelo. */
    var hoja by mutableStateOf<Int?>(null)
    /** El dibujo (entero, sin recorte) del que salieron [lines]. */
    var linesOf by mutableStateOf<DxfDrawing?>(null)
    /** Las hojas que se pueden abrir: con las líneas de este dibujo ya listas, para no armarlas dos veces a la vez. */
    val hojas get() = drawing?.takeIf { lines != null && it === linesOf }?.sheets.orEmpty()
    var system by mutableStateOf(false)
    /** Dos puntos: la semejanza salió con otra escala; se pregunta qué hacer. */
    var scaleAsk by mutableStateOf<Pair<Fit, Double>?>(null)
    /** Los puntos ya tocados al ubicar con dos puntos (en el sistema del esquema). */
    var marks by mutableStateOf<List<P>>(emptyList())
    /** Lo que va al mapa: el plano entero o, con recorte, solo lo de adentro. */
    var shown by mutableStateOf<DxfDrawing?>(null)
    /** Se está tocando un recorte nuevo: se ve el plano entero y [clipDraft] (en el sistema del esquema). */
    var editingClip by mutableStateOf(false)
    var clipDraft by mutableStateOf<List<P>>(emptyList())
    var clipCloud by mutableStateOf(true)
    /** Escoger la forma del recorte. */
    var clipAsk by mutableStateOf(false)
    /** El plano abierto quedó lejos de quien lo abre: a cuántos km y dónde está la persona (en el sistema del esquema). */
    var far by mutableStateOf<Pair<Double, P>?>(null)

    /** «Plano en gris» (etapa 7): lo pone la pantalla del editor según sus ajustes. */
    var gray by mutableStateOf(false)
}

/** Lee el plano del esquema (si tiene) y prepara sus líneas (cuando cambia el recorte) y sus textos (cuando cambia la ubicación). */
@Composable
fun rememberPlan(ed: Ed): PlanState {
    val ctx = LocalContext.current
    val st = remember { PlanState() }
    val base = ed.sk.base
    val file = base?.file
    // Con los planos pegados a mano a sus referencias externas (0.24.0): cambiar uno vuelve a armar el dibujo.
    val key = remember(base?.file, base?.xrefs, base?.edits) { base?.let { planKey(it) } }
    LaunchedEffect(key) {
        st.missing = false
        if (file == null || key == null) { st.drawing = null; st.drawingId = null; st.lines = null; st.texts = null; st.shown = null; st.pasted = emptyList(); return@LaunchedEffect }
        if (st.drawingId == key && st.drawing != null) return@LaunchedEffect
        PlanCache.get(key)?.let { st.drawing = it; st.drawingId = key; st.pasted = PlanCache.pasted(key); return@LaunchedEffect }
        val f = PlanStore.file(PlanStore.dir(ctx), file)
        if (f == null || !f.exists()) {
            st.missing = true; st.drawing = null
            st.error = "El archivo del plano «${base.name}» no está en este teléfono (por ejemplo, si el esquema llegó en una copia de " +
                "seguridad: los planos no van en ella). Lo dibujado está completo; para ver el plano, ábrelo otra vez en «Plano › Cambiar el plano»."
            return@LaunchedEffect
        }
        // Otro archivo: el de antes no se queda en pantalla con la ubicación de este (0.27.1).
        if (st.drawingId?.substringBefore('#') != file) { st.drawing = null; st.drawingId = null; st.pasted = emptyList() }
        // Solo cambió el diseño del LandXML (0.29.0): sale de lo que ya se leyó.
        val src = st.drawing?.takeIf { base.xrefs.isEmpty() && st.drawingId?.substringBefore('#') == file }?.land?.let { it.original ?: it }
        val me = Any(); st.turn = me
        st.cancel = false; st.applying = src != null
        // En un plano normal se aplica en un parpadeo: el aviso solo si se demora.
        val wait = if (src == null) { st.busy = "Leyendo el plano…"; null } else launch { delay(400); st.busy = "Aplicando el cambio…" }
        val len = f.length().coerceAtLeast(1L)
        val r = try {
            withContext(Dispatchers.IO) {
                runCatching {
                    val lim = DxfLimits.forDevice(java.io.File(ctx.cacheDir, "planos-tmp"))
                    if (src != null) return@runCatching co.buildlog.app.sketch.landxml.LandDrawing.build(co.buildlog.app.sketch.landxml.LandEdits.apply(src, base.edits), lim) { !isActive } to emptyList<Pasted>()
                    val d0 = f.inputStream().use { DxfReader.read(it, lim, progress = { b -> st.progress = b.toFloat() / len }, edits = base.edits, cancelled = { st.cancel }) }
                    withXrefs(ctx, d0, file, ed.sk.project, base.xrefs, lim) { st.cancel }.let { (dd, p) -> dd.orSheet() to p }
                }
            }
        } finally { wait?.cancel(); if (st.turn === me) { st.busy = null; st.progress = -1f; st.applying = false } }
        r.onSuccess { (dd, p) -> PlanCache.put(key, dd, p); st.drawing = dd; st.pasted = p; st.drawingId = key }
            .onFailure { e ->
                if (e is CancellationException && !st.cancel) throw e
                // El dibujo de antes no dice lo que ya quedó cambiado: no se deja en pantalla.
                if (src != null) { st.drawing = null; st.drawingId = null; st.error = "No alcanzó la memoria del teléfono para aplicar el cambio. Deshazlo o vuelve a abrir el plano."; return@onFailure }
                if (!st.cancel) st.error = e.message ?: "No se pudo leer el plano"
            }
    }
    val d = st.drawing
    val fit = base?.fit
    // Mientras se toca un recorte nuevo se ve el plano entero.
    val clip = if (st.editingClip) null else base?.clip
    // Las líneas no dependen de dónde esté el plano: moverlo o girarlo es inmediato (antes se reescribía el GeoJSON entero).
    LaunchedEffect(d, clip, file) {
        st.linesOf = null
        if (d == null || file == null) { st.lines = null; st.texts = null; st.shown = null; return@LaunchedEffect }
        val shown = if (clip == null) d else withContext(Dispatchers.Default) { PlanCut.cut(d, PlanCut.outline(clip)) }
        st.shown = shown
        st.lines = withContext(Dispatchers.Default) {
            // Sin memoria para las versiones de lejos: sin líneas (con aviso), pero la app sigue.
            try { PlanLines.of(shown) { !isActive } } catch (e: OutOfMemoryError) { st.error = "El plano es muy grande para la memoria de este teléfono: no se ven sus líneas."; null }
        }
        st.linesOf = d
    }
    val shown = st.shown
    LaunchedEffect(shown, fit) {
        st.texts = if (shown == null || fit == null) null else withContext(Dispatchers.Default) { PlanTextsWorld.of(shown, fit) }
    }
    return st
}

/** Con qué se guarda en [PlanCache] el dibujo del plano de [b]: su archivo y los planos pegados a sus referencias externas. */
fun planKey(b: PlanBase): String = if (b.xrefs.isEmpty()) co.buildlog.app.sketch.landxml.LandEdits.key(b.file, b.edits) else b.file + "#" + b.xrefs.entries.sortedBy { it.key }.joinToString(",") { it.key + "=" + it.value }

/** Un plano pegado a una referencia externa (0.24.0): su nombre corto, su archivo y el título del esquema del que se tomó por llamarse
 * igual (nulo: lo buscó el usuario). */
class Pasted(val key: String, val file: String, val from: String?)

/**
 * Para cada nombre corto ([PlanXref.key]), el plano recibido que se pega solo a una referencia que se llama igual (0.24.0): sin los de
 * la papelera ni el archivo [self]; primero los del mismo [project] y, entre ellos, el último cambiado (si llegó un plano nuevo con el
 * mismo nombre, se pega ese y no el viejo).
 */
internal fun sameName(all: List<Sketch>, self: String, project: String): Map<String, Sketch> {
    val best = HashMap<String, Sketch>()
    for (s in all) {
        if (s.deletedAt != 0L) continue
        val b = s.base ?: continue
        if (b.file == self) continue
        val k = PlanXref.key(b.name)
        val o = best[k]
        if (o == null || compareValuesBy(s, o, { project.isNotEmpty() && it.project == project }, { it.updated }) > 0) best[k] = s
    }
    return best
}

/**
 * [d] con los planos de sus referencias externas que faltan (0.24.0): los que se buscaron a mano ([xrefs]; [PlanBaseJson.NO_XREF]: el
 * usuario lo quitó) y, si no, otro plano recibido en la app que se llame igual ([sameName]). Cada uno se lee con lo que queda de los
 * topes del teléfono después de [d] (dos planos grandes no caben a la vez); uno que no cabe entero no se pega a medias. Lo que no se
 * pueda leer o no quepa sigue faltando. Devuelve también los que se pegaron, para decir de dónde salieron.
 */
fun withXrefs(c: Context, d: DxfDrawing, self: String, project: String, xrefs: Map<String, String>, lim: DxfLimits,
              cancelled: () -> Boolean): Pair<DxfDrawing, List<Pasted>> {
    val keys = PlanXref.keys(d)
    // Antes de salir sin nada que pegar: un plano cancelado mientras se armaba su dibujo no se pone (revisión final de la 0.25.0).
    if (cancelled()) throw CancellationException("Lectura cancelada")
    if (keys.isEmpty()) return d to emptyList()
    val dir = PlanStore.dir(c)
    val byName by lazy { sameName(SketchStore.all(c), self, project) }
    val found = HashMap<String, DxfDrawing>()
    val from = ArrayList<Pasted>()
    var room = lim.maxVertices.toLong() - d.lines.vertices - d.points.count
    var roomEnt = lim.maxEntities.toLong() - d.lines.count - d.points.count - d.texts.size
    for (k in keys) {
        if (cancelled() || room <= 0 || roomEnt <= 0) break
        val manual = xrefs[k]
        if (manual == PlanBaseJson.NO_XREF) continue
        val s = if (manual == null) byName[k] else null
        val id = manual ?: s?.base?.file ?: continue
        val f = PlanStore.file(dir, id)?.takeIf { id != self && it.exists() } ?: continue
        // Uno que no se puede leer (dañado, o sin memoria) sigue en «Lo que el plano no muestra».
        val x = try {
            f.inputStream().use { DxfReader.read(it, lim.copy(maxVertices = room.toInt(), maxEntities = roomEnt.toInt()), edits = s?.base?.edits.orEmpty(), cancelled = cancelled) }
        } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
        if (x == null || x.info.limit != null || x.info.truncated) continue
        found[k] = x; from += Pasted(k, id, s?.title)
        room -= x.lines.vertices + x.points.count; roomEnt -= x.lines.count + x.points.count + x.texts.size
    }
    if (cancelled()) throw CancellationException("Lectura cancelada")
    if (found.isEmpty()) return d to emptyList()
    // Sin memoria para juntarlos: el plano solo, como antes de pegarle nada.
    val m = try { PlanXref.merge(d, found, lim.maxVertices) } catch (e: OutOfMemoryError) { return d to emptyList() }
    found.clear()
    val before = d.xrefUses.groupingBy { it.key }.eachCount(); val after = m.xrefUses.groupingBy { it.key }.eachCount()
    return m to from.filter { (after[it.key] ?: 0) < (before[it.key] ?: 0) }
}

/**
 * «Buscar el plano» (0.24.0): copia [uri] a la app, lo lee y lo pega a la referencia externa [key] del plano abierto, que queda
 * pegada en el esquema. Lo lee con lo que queda de los topes del teléfono después del plano; [cancelled] detiene la copia y la
 * lectura. Devuelve si quedó pegado y lo que se le dice al usuario.
 */
suspend fun attachXref(c: Context, uri: Uri, key: String, ed: Ed, st: PlanState, cancelled: () -> Boolean = { false },
                       progress: (Float) -> Unit = {}): Pair<Boolean, String> {
    val d = st.drawing ?: return false to "El plano no está abierto"
    val base = ed.sk.base ?: return false to "El plano no está abierto"
    val name = withContext(Dispatchers.IO) { planName(c, uri) }
    val limits = DxfLimits.forDevice(java.io.File(c.cacheDir, "planos-tmp"))
    val room = limits.maxVertices.toLong() - d.lines.vertices - d.points.count
    val roomEnt = limits.maxEntities.toLong() - d.lines.count - d.points.count - d.texts.size
    if (room <= 0 || roomEnt <= 0) return false to "Con este plano ya no cabe otro en la memoria del teléfono."
    val dir = PlanStore.dir(c)
    var id: String? = null
    val merged = try {
        withContext(Dispatchers.IO) {
            val input = c.contentResolver.openInputStream(uri) ?: throw java.io.IOException("No se pudo abrir el archivo")
            id = input.use { PlanStore.save(dir, it, limits.maxBytes, cancelled) }
            val f = PlanStore.file(dir, id!!)!!
            val len = f.length().coerceAtLeast(1L)
            val x = f.inputStream().use {
                DxfReader.read(it, limits.copy(maxVertices = room.toInt(), maxEntities = roomEnt.toInt()),
                    progress = { b -> progress(b.toFloat() / len) }, cancelled = cancelled)
            }
            if (x.isEmpty) throw DxfError("«$name» no tiene nada dibujado en el espacio modelo.")
            if (x.info.limit != null || x.info.truncated) throw DxfError("«$name» no cabe entero en la memoria del teléfono junto con este plano.")
            PlanXref.merge(d, mapOf(key to x), limits.maxVertices)
        }
    } catch (e: CancellationException) {
        id?.let { PlanStore.file(dir, it)?.delete() }
        throw e
    } catch (e: Throwable) {
        id?.let { PlanStore.file(dir, it)?.delete() }
        return false to when (e) {
            is DxfError -> e.message ?: "No se pudo leer «$name»"
            is OutOfMemoryError -> "«$name» no cabe en la memoria del teléfono."
            else -> "No se pudo leer «$name»: ${e.message ?: "archivo dañado"}"
        }
    }
    if (merged.xrefUses.count { it.key == key } == d.xrefUses.count { it.key == key }) {
        id?.let { PlanStore.file(dir, it)?.delete() }
        return false to "«$name» no cabe en la memoria del teléfono junto con este plano."
    }
    // El dibujo ya armado queda listo con la clave nueva: no se vuelve a leer el plano.
    val nb = base.copy(xrefs = base.xrefs + (key to id!!))
    val pasted = st.pasted.filter { it.key != key } + Pasted(key, id!!, null)
    PlanCache.put(planKey(nb), merged, pasted)
    st.drawing = merged; st.pasted = pasted; st.drawingId = planKey(nb)
    ed.planXref(key, id!!)
    return true to if (merged.xrefUses.any { it.key == key }) "«$name» quedó pegado, pero no en todos sus sitios: no cabe en la memoria del teléfono."
    else "Plano pegado: «$name»"
}

/** El color de una línea o un texto del plano sobre el fondo: el mapa o el papel ([dark] falso) o el negro. */
fun planColor(rgb: Int, dark: Boolean): Int = if (dark) Aci.onDark(rgb) else Aci.onMap(rgb)

/**
 * El plano de fondo (sus líneas, 0.18.1, y sus textos) y las marcas de los dos puntos, encima del mapa o del papel. Los
 * textos que no se alcanzan a leer van como rayas ([PlanTexter]). [dark]: fondo negro.
 */
@Composable
fun PlanOverlay(ed: Ed, st: PlanState, dark: Boolean) {
    val base = ed.sk.base ?: return
    val d = st.drawing
    val tw = st.texts
    val visible = remember(d, base.vis, base.freeze) { d?.let { dd -> BooleanArray(dd.layers.size) { base.visible(dd.layers[it].name, dd.layers[it].visible) } } }
    val texter = remember { PlanTexter() }
    val painter = remember { PlanCanvas(1f, 1f, { it }, 0) }
    val pl = st.lines
    val v = ed.view
    val marks = st.marks
    // El borde del recorte en el sistema del esquema (la nube roja); mientras se toca uno nuevo, no se ve el de antes.
    val edge = remember(base.clip, base.fit) {
        base.clip?.let { c -> PlanCut.outline(c).let { o -> List(o.size / 2) { base.fit.map(P(o[2 * it], o[2 * it + 1])) } } }
    }
    val draft = st.clipDraft
    Canvas(Modifier.fillMaxSize()) {
        val a = (base.alpha * 255).toInt().coerceIn(0, 255)
        fun col(rgb: Int) = (if (st.gray) 0x8A8A8A else planColor(rgb, dark)) or (a shl 24)
        if (pl != null && visible != null && !st.missing) drawIntoCanvas { c ->
            painter.cv = c.nativeCanvas
            painter.base = 1.2.dp.toPx(); painter.dotWidth = 5.dp.toPx(); painter.col = ::col
            // Las tapas de fondo (WIPEOUT) con el color del fondo de la pantalla: negro o el papel.
            painter.wipe = ((if (dark) 0x000000 else 0xF7F6F0) or (a shl 24))
            pl.draw(v, base.fit, size.width, size.height, visible, painter)
            painter.cv = null
        }
        if (tw != null && visible != null) drawIntoCanvas { c ->
            val cv = c.nativeCanvas
            val ppm = v.ppm
            texter.start()
            for (i in tw.x.indices) {
                val t = tw.t[i]
                if (t.layer !in visible.indices || !visible[t.layer]) continue
                if (pl != null && pl.textHidden(i, visible)) continue
                val px = (tw.h[i] * ppm).toFloat()
                if (px < PlanTexter.TINY || px > 400f) continue
                val p = P(tw.x[i], tw.y[i])
                val sx = v.sx(p); val sy = v.sy(p)
                val reach = PlanTexter.reach(t, px)
                if (sx < -reach || sy < -reach || sx > size.width + reach || sy > size.height + reach) continue
                if (!texter.draw(cv, t, sx, sy, px, v.screenDeg(tw.rot[i]), col(tw.rgb[i]), 6f)) break
            }
        }
        val red = Color(0xFFD32F2F)
        if (edge != null && !st.editingClip && edge.size >= 3) {
            val path = androidx.compose.ui.graphics.Path()
            for ((k, w) in edge.withIndex()) if (k == 0) path.moveTo(v.sx(w), v.sy(w)) else path.lineTo(v.sx(w), v.sy(w))
            path.close()
            drawPath(path, red, style = Stroke(3.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
        if (draft.isNotEmpty()) {
            val pts = draft.map { Offset(v.sx(it), v.sy(it)) }
            for (k in 1 until pts.size) drawLine(red, pts[k - 1], pts[k], 3.dp.toPx())
            if (pts.size >= 3) drawLine(red.copy(alpha = 0.5f), pts.last(), pts.first(), 2.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(18f, 12f)))
            for (o in pts) drawCircle(red, 6.dp.toPx(), o)
        }
        for ((k, m) in marks.withIndex()) {
            val o = Offset(v.sx(m), v.sy(m))
            val col = if (k % 2 == 0) Color(0xFFD32F2F) else Color(0xFF1565C0)
            drawCircle(col, 14f, o, style = Stroke(4f))
            drawLine(col, o - Offset(22f, 0f), o + Offset(22f, 0f), 3f)
            drawLine(col, o - Offset(0f, 22f), o + Offset(0f, 22f), 3f)
        }
    }
}

/** El nombre con que llegó el archivo (o «plano.dxf»). */
fun planName(c: Context, uri: Uri): String {
    val n = runCatching {
        c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    return Limits.cut(n?.takeIf { it.isNotBlank() } ?: "plano.dxf", PlanBaseJson.NAME_MAX)
}

private fun fmtInt(n: Int) = PlanMissing.fmt(n)
private fun fmtKm(km: Double) = if (km < 10) String.format(Locale.US, "%.1f", km).replace('.', ',') else fmtInt(km.toInt())

/** De dónde sale el sistema del plano, para el usuario: «el plano (GEODATA)» o, en un LandXML (0.25.0), «el LandXML». */
private fun geoSource(b: PlanBase) = if (PlanCards.needsLook(b.name)) "el LandXML" else "el plano (GEODATA)"

/** Lo que se le dice al usuario de cómo quedó ubicado el plano. */
fun placeText(b: PlanBase, sketchEpsg: Int): String = when (b.how) {
    How.GEODATA -> "Ubicado con el sistema que trae " + geoSource(b) + ": " + Proj.byEpsg(sketchEpsg).label()
    How.GUESS -> "Ubicado por el tamaño de sus coordenadas: " + Proj.byEpsg(b.epsg.takeIf { it != 0 } ?: sketchEpsg).label()
    How.POINTS -> "Ubicado con dos puntos tocados en el plano y en el mapa"
    How.MANUAL -> if (b.epsg != 0) "Sistema escogido a mano: " + Proj.byEpsg(b.epsg).label() else "Sin ubicar: falta tocar dos puntos"
}

/**
 * Abre el plano [uri]: lo copia a la app sin cambiarlo, lo lee, lo ubica (GEODATA; si no, por el tamaño de las coordenadas con el
 * GPS; si no, deja que el usuario toque dos puntos) y lo pone de fondo del esquema. [me]: dónde está el teléfono, si se sabe.
 * [onCancelled]: el usuario tocó «Cancelar» y el plano no se puso.
 */
suspend fun importPlan(c: Context, uri: Uri, ed: Ed, st: PlanState, me: Location?, onCancelled: () -> Unit = {}, onPoints: () -> Unit) {
    val name = withContext(Dispatchers.IO) { planName(c, uri) }
    val limits = DxfLimits.forDevice(java.io.File(c.cacheDir, "planos-tmp"))
    val dir = PlanStore.dir(c)
    st.cancel = false
    var id: String? = null
    // Planos de la app pegados a sus referencias externas por llamarse igual (0.24.0).
    var pasted = emptyList<Pasted>()
    val d = try {
        st.busy = "Guardando el plano…"; st.progress = -1f
        id = withContext(Dispatchers.IO) {
            val input = c.contentResolver.openInputStream(uri) ?: throw java.io.IOException("No se pudo abrir el archivo")
            input.use { PlanStore.save(dir, it, limits.maxBytes) { st.cancel } }
        }
        val f = PlanStore.file(dir, id)!!
        st.busy = "Leyendo «$name»…"
        val len = f.length().coerceAtLeast(1L)
        val r = withContext(Dispatchers.IO) {
            val d0 = f.inputStream().use { DxfReader.read(it, limits, progress = { b -> st.progress = b.toFloat() / len }, cancelled = { st.cancel }) }
            // Sus referencias externas, si en la app hay planos que se llamen igual (0.24.0).
            withXrefs(c, d0, id!!, ed.sk.project, emptyMap(), limits) { st.cancel }.let { (dd, p) -> pasted = p; dd.orSheet() }
        }
        if (r.isEmpty) throw DxfError(when {
            r.xrefUses.isNotEmpty() -> "«$name» solo trae otros planos pegados (referencias externas) que no vinieron con él. Abre primero " +
                "cada uno de esos planos en la app como plano de fondo y luego este, o pide el plano con todo unido (comando UNIR o eTransmit)."
            else -> "«$name» no tiene nada dibujado en el espacio modelo" + (if (r.info.paperSpace > 0) " (lo que trae está en las presentaciones)." else ".")
        })
        r
    } catch (e: CancellationException) {
        id?.let { PlanStore.file(dir, it)?.delete() }
        if (st.cancel) { onCancelled(); return } else throw e
    } catch (e: Throwable) {
        // También sin memoria (un archivo armado a propósito), como ya hace la carga del plano: se avisa en vez de cerrar la app.
        id?.let { PlanStore.file(dir, it)?.delete() }
        st.error = when (e) {
            is DxfError -> e.message
            is OutOfMemoryError -> "«$name» no cabe en la memoria del teléfono. En el PC guarda solo la parte que necesitas."
            else -> "No se pudo leer «$name»: ${e.message ?: "archivo dañado"}"
        }
        return
    } finally {
        st.busy = null; st.progress = -1f
    }
    val id0 = id!!
    // El archivo faltaba (una copia de seguridad restaurada) y se vuelve a abrir: los cambios al diseño siguen (0.29.0). Lo que se
    // dijo de sus superficies y contra qué se compara cada grupo de puntos medidos pasa también a una versión nueva: va por nombre.
    val box = PlanPlace.robustBox(d)?.toList()
    // Si es el mismo archivo, queda donde estaba: los puntos medidos y lo dibujado encima van con esa ubicación.
    val was = ed.sk.base?.takeIf { d.land != null }
    val prev = was?.let { co.buildlog.app.sketch.landxml.Made.free(it, d.land!!.surfaces.map { s -> s.name }) }
    val old = prev?.takeIf { st.missing }
    val same = prev?.takeIf { o -> val a = o.box; a != null && box != null && a.size == box.size && a.indices.all { abs(a[it] - box[it]) <= 0.001 } }
    st.busy = "Ubicando el plano…"
    val geo = d.geo?.let { PlanPlace.fromGeo(it) }
    val gps: Location?
    val guess: List<Candidate>
    try {
        gps = me ?: if (Geo.hasPermission(c)) withTimeoutOrNull(4000) { runCatching { Geo.current(c, 4000) }.getOrNull() } else null
        guess = if (geo?.placement == null) withContext(Dispatchers.Default) { PlanPlace.guess(d, gps?.latitude, gps?.longitude) } else emptyList()
    } finally { st.busy = null }
    PlanCache.put(id0, d, pasted)
    st.drawing = d; st.pasted = pasted; st.drawingId = id0 // el plano nuevo no tiene planos pegados a mano: su clave es su archivo (planKey)
    val placed = geo?.placement ?: guess.firstOrNull()?.placement()
    // Otra versión del mismo diseño, sin coordenadas del mapa: la ubicación del anterior, para que los puntos medidos sigan sobre él.
    val near = prev?.takeIf { o -> val a = o.box; a != null && box != null && a.size == 4 && box.size == 4 && a[0] <= box[2] && box[0] <= a[2] && a[1] <= box[3] && box[1] <= a[3] }
    // Las superficies armadas con puntos medidos no son del archivo: siguen si las coordenadas del plano son las mismas (0.31.0).
    val stay = prev != null && (same != null || (if (placed == null) near != null else ed.sk.geo && co.buildlog.app.sketch.landxml.Made.samePlace(prev, ed.sk.crs, placed)))
    val keep = prev?.edits.orEmpty().filter { if (it is co.buildlog.app.sketch.landxml.LandEdit.Surf) stay else old != null }
    val gone = (ed.sk.base?.edits?.size ?: 0) - keep.size
    // Lo que se dijo de una armada que no pasa tampoco pasa: la próxima que se llame igual no nace como terreno.
    val roles = prev?.let { o -> o.roles - (o.edits - keep.toSet()).filterIsInstance<co.buildlog.app.sketch.landxml.LandEdit.Surf>().map { co.buildlog.app.sketch.landxml.LandLayers.plain(it.name) }.toSet() }.orEmpty()
    val lines = ArrayList<String>()
    lines += "«$name»: ${fmtInt(d.lines.count)} líneas, ${fmtInt(d.points.count)} puntos, ${fmtInt(d.texts.size)} textos y " +
        "${fmtInt(d.layers.count { it.count > 0 })} capas."
    if (keep.isNotEmpty()) lines += "Se conservaron ${if (old != null) "los cambios al diseño que tenía este esquema" else "las superficies armadas con puntos medidos"} (${keep.size}): revísalos en «Objetos del diseño» › «Cambios»."
    for ((a, b) in was?.edits.orEmpty().zip(prev?.edits.orEmpty())) if (a is co.buildlog.app.sketch.landxml.LandEdit.Surf && b is co.buildlog.app.sketch.landxml.LandEdit.Surf && a.name != b.name && b in keep)
        lines += "El plano trae una superficie «${a.name}»: la que armaste con puntos medidos se llama ahora «${b.name}»."
    if (gone > 0) lines += "Los cambios y las superficies armadas que tenía el plano anterior ($gone) no pasan a este. Si los necesitas, toca «Deshacer» antes de salir."
    if (same != null) {
        ed.attachPlan(same.copy(file = id0, name = name, box = box, edits = keep), ed.sk.epsg, same = true)
        lines += "Quedó donde lo tenías ubicado."
    } else if (placed == null && near != null) {
        ed.attachPlan(PlanBase(id0, name, near.how, near.epsg, near.fit, box, edits = keep, roles = near.roles, built = near.built), ed.sk.epsg, same = true)
        lines += "Quedó con la ubicación del plano anterior. Si no coincide, ubícalo con dos puntos."
    } else if (placed != null) {
        val how = if (geo?.placement != null) How.GEODATA else How.GUESS
        val b = PlanBase(id0, name, how, placed.epsg, placed.fit, box, edits = keep, roles = roles, built = prev?.built.orEmpty())
        ed.attachPlan(b, placed.epsg)
        lines += placeText(b, placed.epsg) + "."
        val g = guess.firstOrNull()
        if (how == How.GUESS && g != null) {
            if (g.km != null) lines += "Queda a ${fmtKm(g.km)} km de ti" + (if (g.km > PlanPlace.FAR_KM) ": revisa que sea el sistema correcto." else ".")
            if (guess.size > 1 && g.km == null) lines += "Sin tu ubicación también podría ser otro sistema: revísalo en «Plano de fondo»."
        }
        if (geo != null && geo.placement != null && geo.name != null) lines += "Sistema del archivo: ${geo.name}."
    } else {
        if (geo?.name != null) lines += "El plano dice estar en «${geo.name}», un sistema que la app todavía no conoce."
        lines += "No trae coordenadas del mapa (o no se reconocen): ubícalo tocando dos puntos."
        // Mientras tanto, en el centro de lo que se ve (o donde estás, o donde quedó el mapa), con sus unidades.
        val u = PlanPlace.guessUnit(d)
        if (d.info.insUnits == 0 && u == 0.001) box?.let { b ->
            lines += "El archivo no dice sus unidades: se tomó en milímetros (mide unos ${fmtInt(((b[2] - b[0]) * u).toInt())} × " +
                "${fmtInt(((b[3] - b[1]) * u).toInt())} m). Si no es así, ubícalo con dos puntos: la escala sale sola."
        }
        val c0 = PlanPlace.center(d) ?: P(0.0, 0.0)
        val here = if (ed.sk.geo && ed.port !== ed.localPort) ed.center() else {
            val ll = gps?.let { it.latitude to it.longitude } ?: SketchCamera.load(c)?.let { it.first to it.second } ?: (4.6 to -74.1)
            Proj.forward(ed.sk.crs, ll.first, ll.second).let { P(it[0], it[1]) }
        }
        ed.attachPlan(PlanBase(id0, name, How.MANUAL, 0, Fit(c0, here, u, 0.0), box, edits = keep, roles = roles, built = prev?.built.orEmpty()), ed.sk.epsg)
    }
    if (d.sheets.isNotEmpty()) lines += (if (d.sheets.size == 1) "Trae una hoja de presentación (como sale impreso): ábrela en las pestañas de abajo."
        else "Trae ${d.sheets.size} hojas de presentación (como sale impreso): ábrelas en las pestañas de abajo.")
    d.info.limit?.let { lines += it }
    for (p in pasted.take(5)) lines += "Se le pegó «${p.key}», el plano del esquema «${p.from ?: p.key}», porque se llama igual. " +
        "Si no es el que va, quítalo en «Capas del plano»."
    if (pasted.size > 5) lines += "Y ${pasted.size - 5} planos pegados más."
    lines += PlanMissing.dialogWarnings(d.info)
    // Lo que no se dibuja ya no se lista aquí: una línea y el botón «Ver qué falta» (hoja «Lo que el plano no muestra»).
    PlanMissing.dialogLine(PlanMissing.of(d.info))?.let { lines += it }
    ed.planBox()?.let { b -> ed.fitFirst = b; ed.port.fit(b) }
    st.report = lines.joinToString("\n")
    if (same != null || (placed == null && near != null)) return
    if (placed == null) { onPoints(); return }
    // Ubicado lejos de quien lo abre (pedido del usuario: «se queda allá en lugar de mi ubicación»): se pregunta si traerlo.
    if (gps != null) ed.planKm(gps.latitude, gps.longitude)?.takeIf { it > PlanPlace.FAR_KM }?.let { km ->
        val en = Proj.forward(ed.sk.crs, gps.latitude, gps.longitude)
        st.far = km to P(en[0], en[1])
    }
}

/**
 * Ubicar el plano con dos puntos: se toca un punto del plano y dónde queda en el mapa, y luego otro. Con el primero el plano se
 * corre; con el segundo se gira (y se escala solo si el usuario lo acepta).
 */
fun startTwoPoints(ed: Ed, st: PlanState, say: (String) -> Unit) {
    if (ed.sk.base == null) return
    ed.cancel(); ed.stopPick(); ed.sel = null
    var p1: P? = null; var w1: P? = null; var p2: P? = null
    val unit = ed.sk.base?.fit?.scale ?: 1.0
    fun end() { ed.picker = null; ed.pickCancel = null; st.marks = emptyList() }
    ed.pickCancel = { end() }
    ed.pickText = "1 de 4 · Toca un punto del plano que reconozcas en el mapa (una esquina, un poste, un sardinel)"
    ed.picker = { w ->
        val cur = ed.sk.base?.fit
        when {
            cur == null -> end()
            p1 == null -> {
                p1 = cur.inverse(w); st.marks = listOf(w)
                ed.pickText = "2 de 4 · Ahora toca dónde queda ese punto en el mapa"
            }
            w1 == null -> {
                w1 = w
                ed.placePlan(How.MANUAL, 0, Fit(p1!!, w, cur.ar, cur.ai), ed.sk.epsg)
                st.marks = listOf(w)
                ed.pickText = "3 de 4 · Toca otro punto del plano, lejos del primero"
            }
            p2 == null -> {
                val q = cur.inverse(w)
                if (hypotP(q, p1!!) * cur.scale < 2.0) say("Ese punto está muy cerca del primero: toca uno más lejos")
                else { p2 = q; st.marks = listOf(w1!!, w); ed.pickText = "4 de 4 · Toca dónde queda ese segundo punto en el mapa" }
            }
            else -> {
                val f = Fit.twoPoints(p1!!, p2!!, w1!!, w)
                if (f == null) say("Los dos puntos del mapa coinciden: toca otro sitio")
                else {
                    end()
                    val k = f.scale / unit
                    if (abs(k - 1) > 0.02) st.scaleAsk = f to unit
                    else placePoints(ed, Fit(f.p0, f.w0, f.ar / k, f.ai / k))
                }
            }
        }
    }
}

private fun hypotP(a: P, b: P) = kotlin.math.hypot(a.x - b.x, a.y - b.y)

/** Deja el plano ubicado con [f] (dos puntos) y lo muestra. */
fun placePoints(ed: Ed, f: Fit) {
    ed.placePlan(How.POINTS, 0, f, ed.sk.epsg)
    ed.planBox()?.let { ed.port.fit(it) }
}

/** Avisos de la lectura, «Leyendo…» y errores del plano. */
@Composable
fun PlanDialogs(ed: Ed, st: PlanState, onPoints: () -> Unit = {}) {
    st.busy?.let { msg ->
        AlertDialog(onDismissRequest = {}, title = { Text(msg) }, text = {
            if (st.progress in 0f..1f) LinearProgressIndicator(progress = { st.progress }, Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }, confirmButton = { if (!st.applying) TextButton(onClick = { st.cancel = true }, enabled = !st.cancel) { Text("Cancelar") } })
    }
    st.error?.let { msg ->
        AlertDialog(onDismissRequest = { st.error = null }, title = { Text("No se pudo abrir el plano") }, text = { Text(msg) },
            confirmButton = { TextButton(onClick = { st.error = null }) { Text("Entendido") } })
    }
    st.report?.let { msg ->
        AlertDialog(onDismissRequest = { st.report = null }, title = { Text("Plano de fondo") },
            text = {
                Column {
                    Text(msg, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
                    // «Ver qué falta» va aquí y no entre los botones de abajo: así no se aprietan con letra grande.
                    if (st.drawing?.let { PlanMissing.of(it.info).total } ?: 0 > 0)
                        TextButton(onClick = { st.report = null; st.missingSheet = true }) { Text("Ver qué falta") }
                }
            },
            confirmButton = { TextButton(onClick = { st.report = null }) { Text("Listo") } },
            dismissButton = if (ed.sk.base?.how == How.GUESS) ({ TextButton(onClick = { st.report = null; st.system = true }) { Text("Cambiar el sistema") } }) else null)
    }
    // Después del resumen: el plano quedó lejos de quien lo abre.
    st.far?.takeIf { st.report == null && st.busy == null && !st.system }?.let { (km, here) ->
        AlertDialog(onDismissRequest = { st.far = null }, title = { Text("El plano queda lejos de ti") },
            text = { Text("Según sus coordenadas queda a ${fmtKm(km)} km de donde estás. Puedes traerlo a tu ubicación (y luego afinarlo " +
                "tocando dos puntos) o dejarlo donde dicen sus coordenadas.") },
            confirmButton = { TextButton(onClick = {
                st.far = null; ed.bringPlan(here); ed.planBox()?.let { ed.port.fit(it) }; onPoints()
            }) { Text("Traerlo a mi ubicación") } },
            dismissButton = { TextButton(onClick = { st.far = null }) { Text("Dejarlo donde va") } })
    }
    st.scaleAsk?.let { (f, unit) ->
        val k = f.scale / unit
        AlertDialog(onDismissRequest = { st.scaleAsk = null }, title = { Text("La escala no cuadra") },
            text = { Text("Con esos dos puntos el plano queda ${String.format(Locale.US, "%.3f", k).replace('.', ',')} veces más grande. " +
                "Si el plano está a escala, lo normal es dejar su escala (quizá un punto quedó corrido); si no, estirarlo.") },
            confirmButton = { TextButton(onClick = { st.scaleAsk = null; placePoints(ed, Fit(f.p0, f.w0, f.ar / k, f.ai / k)) }) { Text("Dejar su escala") } },
            dismissButton = { TextButton(onClick = { st.scaleAsk = null; placePoints(ed, f) }) { Text("Estirarlo") } })
    }
}

/** El panel del plano de fondo: cómo quedó ubicado, capas, opacidad, ver todo y quitar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanSheet(ed: Ed, st: PlanState, onReplace: () -> Unit) {
    val b = ed.sk.base ?: run { st.sheet = false; return }
    val d = st.drawing
    // Las capas con lo que les queda dentro del recorte (las que quedan vacías no salen en la lista).
    val shown = st.shown ?: d
    var removeAsk by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = { st.sheet = false }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp)) {
            Text(b.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(placeText(b, ed.sk.epsg), style = MaterialTheme.typography.bodyMedium)
            if (st.missing) Text("El archivo del plano no está en este teléfono (por ejemplo, si el esquema llegó en una copia de seguridad). " +
                "Ábrelo otra vez con «Cambiar el plano».", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { st.sheet = false; st.system = true }, enabled = d != null) { Text("Ubicación") }
                OutlinedButton(onClick = { st.sheet = false; ed.planBox()?.let { ed.port.fit(it) } }) { Text("Ver todo") }
                OutlinedButton(onClick = { removeAsk = true }) { Text("Quitar") }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (b.clip == null) OutlinedButton(onClick = { st.sheet = false; st.clipAsk = true }, enabled = d != null) { Text("Recortar") }
                else {
                    OutlinedButton(onClick = { st.sheet = false; st.clipAsk = true }, enabled = d != null) { Text("Cambiar el recorte") }
                    OutlinedButton(onClick = { ed.planClip(null) }) { Text("Quitar el recorte") }
                }
            }
            Text(if (b.clip == null) "Recortar: deja en el mapa solo una parte del plano, dentro de una nube roja o de otra figura."
                else "En el mapa va solo lo de adentro del recorte. Se puede deshacer.", style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Opacidad", Modifier.width(88.dp))
                Slider(b.alpha, { ed.planLook(b.copy(alpha = it)) }, Modifier.weight(1f), valueRange = 0.15f..1f)
            }
            if (shown != null) OutlinedButton(onClick = { st.layers = true }, Modifier.heightIn(min = 48.dp)) { Text("Capas del plano") }
            TextButton(onClick = { st.sheet = false; onReplace() }) { Text("Cambiar el plano (abrir otro DWG, DXF o LandXML)") }
            Spacer(Modifier.height(8.dp))
        }
    }
    // «Capas del plano»: desde aquí se abre encima de este panel; desde la barra del plano la pone el editor (solo si este panel está cerrado).
    if (st.layers) PlanLayersSheet(ed, st)
    if (removeAsk) AlertDialog(onDismissRequest = { removeAsk = false }, title = { Text("¿Quitar el plano de fondo?") },
        text = { Text("Lo dibujado se queda. Se puede deshacer.") },
        confirmButton = { TextButton(onClick = { removeAsk = false; st.sheet = false; ed.removePlan() }) { Text("Quitar") } },
        dismissButton = { TextButton(onClick = { removeAsk = false }) { Text("Cancelar") } })
}

/** Escoger cómo se ubica el plano: los sistemas en que cae dentro de Colombia (con la distancia al teléfono) o dos puntos. */
@Composable
fun PlanSystemDialog(ed: Ed, st: PlanState, me: Location?, onPoints: () -> Unit) {
    val b = ed.sk.base ?: run { st.system = false; return }
    val d = st.drawing ?: run { st.system = false; return }
    val cands by produceState<List<Candidate>?>(null, d, me) {
        value = withContext(Dispatchers.Default) { PlanPlace.guess(d, me?.latitude, me?.longitude) }
    }
    val geo = remember(d) { d.geo?.let { PlanPlace.fromGeo(it) } }
    AlertDialog(onDismissRequest = { st.system = false }, title = { Text("¿Dónde va el plano?") }, text = {
        Column {
            Text("El sistema de coordenadas en que se dibujó el plano. Lo que dibujaste encima se mueve con él.", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            val list = cands
            if (list == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                geo?.placement?.let { g ->
                    item {
                        Option("Lo que dice " + geoSource(b) + ": ${Proj.byEpsg(g.epsg).label()}", b.how == How.GEODATA) {
                            st.system = false; ed.placePlan(How.GEODATA, g.epsg, g.fit, g.epsg); ed.planBox()?.let { ed.port.fit(it) }
                        }
                    }
                }
                items(list) { c ->
                    val unit = if (c.unit == 1.0) "" else " · en " + when (c.unit) { 0.001 -> "milímetros"; 0.01 -> "centímetros"; 0.0254 -> "pulgadas"; 0.3048 -> "pies"; else -> "otras unidades" }
                    val far = c.km?.let { " · a ${fmtKm(it)} km de ti" } ?: ""
                    val now = b.epsg == c.crs.epsg && b.how != How.POINTS && abs(b.fit.scale - c.unit) < 1e-12
                    Option(c.crs.label() + unit + far, now) {
                        st.system = false
                        val p = c.placement()
                        ed.placePlan(How.MANUAL, c.crs.epsg, p.fit, c.crs.epsg)
                        ed.planBox()?.let { ed.port.fit(it) }
                    }
                }
                item {
                    Option("Con dos puntos (coordenadas locales, o si queda corrido)", b.how == How.POINTS) { st.system = false; onPoints() }
                }
                if (list.isEmpty()) item {
                    Text("Sus coordenadas no caen en Colombia en ningún sistema conocido: son locales.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { st.system = false }) { Text("Cerrar") } })
}

@Composable
private fun Option(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Formas del recorte del plano (etapa 6.2). */
enum class ClipShape { CLOUD, RECT, POLY }

/** Escoger con qué forma se recorta el plano. */
@Composable
fun PlanClipDialog(st: PlanState, onPick: (ClipShape) -> Unit) {
    AlertDialog(onDismissRequest = { st.clipAsk = false }, title = { Text("Recortar el plano") }, text = {
        Column {
            Text("Solo lo de adentro queda en el mapa. Lo que ya dibujaste no cambia.", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            for ((shape, title, how) in listOf(
                Triple(ClipShape.CLOUD, "Nube", "Tocas puntos alrededor; el borde queda como nube roja"),
                Triple(ClipShape.RECT, "Rectángulo", "Tocas dos esquinas"),
                Triple(ClipShape.POLY, "Polígono", "Tocas puntos alrededor; lados rectos en rojo"))) {
                Column(Modifier.fillMaxWidth().clickable { st.clipAsk = false; onPick(shape) }.padding(vertical = 8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(how, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { st.clipAsk = false }) { Text("Cancelar") } })
}

/**
 * Tocar el recorte del plano: el rectángulo con dos esquinas (con los lados Este-Norte); la nube y el polígono con los puntos que
 * se toquen y «Listo». Se ve el plano entero mientras tanto. Un recorte que no encierra nada del plano no se acepta.
 */
fun startClip(ed: Ed, st: PlanState, shape: ClipShape, scope: kotlinx.coroutines.CoroutineScope, say: (String) -> Unit) {
    if (ed.sk.base == null) return
    ed.cancel(); ed.stopPick(); ed.sel = null
    val pts = ArrayList<P>()
    val noun = if (shape == ClipShape.CLOUD) "la nube" else "la figura"
    fun end() {
        ed.picker = null; ed.pickCancel = null; ed.pickDone = null; ed.pickUndo = null; ed.pickCanDone = false
        st.clipDraft = emptyList(); st.editingClip = false
    }
    fun show() {
        st.clipDraft = pts.toList()
        ed.pickCanDone = pts.size >= 3
        ed.pickText = when {
            shape == ClipShape.RECT -> if (pts.isEmpty()) "1 de 2 · Toca una esquina de la parte del plano que quieres dejar"
                else "2 de 2 · Toca la esquina opuesta"
            pts.size < 3 -> "Toca puntos alrededor de la parte del plano que quieres dejar (${pts.size} de al menos 3)"
            else -> "${pts.size} puntos · Toca más o «Listo» para cerrar $noun"
        }
    }
    /** Falso si la figura casi no encierra nada (se sigue tocando). */
    fun finish(world: List<P>): Boolean {
        val cur = ed.sk.base ?: run { end(); return true }
        if (abs(PlanCut.area(world)) < 1.0) { say("La figura casi no encierra nada: toca puntos más separados"); return false }
        val clip = PlanClip(world.map { cur.fit.inverse(it) }, shape == ClipShape.CLOUD)
        val d = st.drawing
        end()
        scope.launch {
            val some = d == null || withContext(Dispatchers.Default) { PlanCut.anyInside(d, PlanCut.outline(clip)) }
            if (!some) { say("Dentro de esa figura no hay nada del plano: no se recortó. Prueba otra vez."); return@launch }
            ed.planClip(clip)
            ed.planBox()?.let { ed.port.fit(it) }
        }
        return true
    }
    st.clipCloud = shape == ClipShape.CLOUD
    st.editingClip = true
    ed.pickCancel = { end() }
    if (shape != ClipShape.RECT) {
        ed.pickDone = { if (pts.size >= 3) finish(pts.toList()) }
        ed.pickUndo = { if (pts.isNotEmpty()) { pts.removeAt(pts.lastIndex); show() } }
    }
    show()
    ed.picker = { w ->
        pts += w
        if (shape == ClipShape.RECT && pts.size == 2) {
            val a = pts[0]; val c = pts[1]
            if (!finish(listOf(a, P(c.x, a.y), c, P(a.x, c.y)))) pts.removeAt(1)
        } else if (pts.size >= PlanCut.MAX_PTS) finish(pts.toList())
        if (ed.picker != null) show()
    }
}
