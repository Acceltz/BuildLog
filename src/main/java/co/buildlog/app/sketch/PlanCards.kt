package co.buildlog.app.sketch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import co.buildlog.app.Fmt
import co.buildlog.app.GroupE
import co.buildlog.app.ui.Tone
import java.io.File
import java.text.Normalizer

/**
 * Las tarjetas del inicio de Planos (0.23, p22 del diseño): la vista del plano, «Abierto hoy 7:30» y su estado («152 no se ven» o
 * «Emitido Rev 2»). Lo puro (estado, filtro, archivos que llegaron) se prueba en el PC (`InicioPlanosTest`).
 */
object PlanCards {
    // ---------- la vista del plano ----------
    private fun dir(c: Context) = File(SketchStore.dir(c), "vistas").apply { mkdirs() }
    private fun thumbFile(c: Context, id: String) = File(dir(c), "$id.png")

    /** Guarda [b] como la vista del plano [id] (la deja el editor al salir, con el plano recibido de fondo). */
    fun saveThumb(c: Context, id: String, b: Bitmap) {
        runCatching {
            val f = thumbFile(c, id)
            val tmp = File(f.path + ".tmp")
            tmp.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    /** Borra la vista guardada (al borrar el plano del todo). */
    fun dropThumb(c: Context, id: String) { thumbFile(c, id).delete() }

    /** Al restaurar una copia: sin vistas ni cuentas de «no se ven» de los planos de antes (se rehacen al abrirlos). */
    fun clear(c: Context) {
        dir(c).listFiles()?.forEach { it.delete() }
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    /**
     * La vista del plano [s]: la guardada si es de después del último cambio; si no y el plano tiene dibujo propio sin plano de fondo,
     * una hecha con lo dibujado (se guarda); si no, la guardada aunque sea vieja; nula si no hay nada. Hacerlo fuera del hilo principal.
     */
    fun thumb(c: Context, s: Sketch): Bitmap? {
        val f = thumbFile(c, s.id)
        if (f.exists() && f.lastModified() >= s.updated) decode(f)?.let { return it }
        if (s.base == null && s.els.isNotEmpty()) render(s, c.resources.displayMetrics.density)?.let { saveThumb(c, s.id, it); return it }
        return if (f.exists()) decode(f) else null
    }

    private fun decode(f: File): Bitmap? = runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()

    /** Lo dibujado de [s] en una imagen de 480 × 300, sobre fondo oscuro (como el editor en «solo ver»). */
    private fun render(s: Sketch, density: Float): Bitmap? = runCatching {
        val prims = s.els.flatMap { Shapes.of(it) }
        val b = Shapes.box(prims) ?: return null
        val w = 480; val h = 300
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        cv.drawColor(0xFF1B1F24.toInt())
        val k = minOf(w / maxOf(b.w, 1e-3), h / maxOf(b.h, 1e-3)) * 0.88
        val v = View2D(b.center.x, b.center.y, k, 0.0, 0.0, -k, w / 2.0, h / 2.0)
        SketchDraw.draw(cv, prims, v, density.coerceIn(1f, 2f), dark = true)
        bmp
    }.getOrNull()

    /**
     * Lo que se veía en el editor al salir ([v] en una pantalla de [w] × [h]), en 480 × 300 y sobre fondo oscuro: el plano recibido
     * [pl] (puesto con [fit], con sus capas [visible]) y lo dibujado [prims]. Es la vista de la tarjeta de un plano recibido.
     */
    fun renderView(pl: co.buildlog.app.sketch.dxfin.PlanLines?, fit: co.buildlog.app.sketch.dxfin.Fit?, visible: BooleanArray?, prims: List<Prim>,
                   v: View2D, w: Float, h: Float, density: Float): Bitmap? = runCatching {
        if (w <= 0f || h <= 0f) return null
        val tw = 480; val th = 300
        val z = maxOf(tw / w, th / h).toDouble()
        val t = v.zoomedAt(w / 2, h / 2, z, tw / 2f, th / 2f)
        val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        cv.drawColor(0xFF1B1F24.toInt())
        if (pl != null && fit != null && visible != null) {
            val painter = PlanCanvas(1f, 1f, { rgb -> planColor(rgb, true) or (0xFF shl 24) }, 0xFF1B1F24.toInt())
            painter.cv = cv
            pl.draw(t, fit, tw.toFloat(), th.toFloat(), visible, painter)
        }
        if (prims.isNotEmpty()) SketchDraw.draw(cv, prims, t, density.coerceIn(1f, 2f), dark = true)
        bmp
    }.getOrNull()

    // ---------- lo que el plano no muestra ----------
    private const val PREFS = "planos_tarjetas"
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Cuántas cosas del plano recibido [id] no se ven (lo anota el editor al leerlo); -1 = no se sabe todavía (no se ha abierto). */
    fun missing(c: Context, id: String): Int = prefs(c).getInt("m_$id", -1)

    /** Lo anota el editor cuando lee el plano recibido. */
    fun setMissing(c: Context, id: String, n: Int) {
        if (missing(c, id) != n) prefs(c).edit().putInt("m_$id", n.coerceAtLeast(0)).apply()
    }

    /**
     * El estado de la tarjeta: «152 no se ven» (ámbar) si al plano recibido le falta algo; «Emitido Rev 2» (verde) si está emitido sin
     * cambios; «Borrador» (gris) si cambió después de emitir; nulo si nunca se emitió y no le falta nada.
     */
    fun state(s: Sketch, missing: Int): Pair<String, Tone>? = when {
        missing > 0 -> "${co.buildlog.app.sketch.dxfin.PlanMissing.fmt(missing)} no se ven" to Tone.AMBER
        s.issued != null && !PlanIssue.isDraft(s) -> "Emitido Rev ${s.issued.rev}" to Tone.GREEN
        s.issued != null -> "Borrador" to Tone.GRAY
        else -> null
    }

    /** «Abierto hoy 7:30 a. m.», «Abierto ayer…»: cuándo se trabajó por última vez. */
    fun opened(s: Sketch, now: Long = System.currentTimeMillis()): String = "Abierto " + Fmt.ago(s.updated, now)

    /** Las etiquetas de una fila de la pestaña Planos del proyecto (p10), con la que abre «Lo que el plano no muestra» marcada. */
    data class Tag(val text: String, val tone: Tone, val missing: Boolean = false)

    /**
     * Recibido: «Recibido» y «152 no se ven» (o «Todo se ve» si ya se sabe que no le falta nada). Hecho en BuildLog: «Emitido Rev 2» o
     * «Borrador», y «En 2 informes» si está en alguno. [missing]: como [missing] (-1 = no se sabe); [inReports]: en cuántos informes.
     */
    fun tags(s: Sketch, missing: Int, inReports: Int): List<Tag> {
        val out = mutableListOf<Tag>()
        if (s.base != null) {
            out += Tag("Recibido", Tone.BLUE)
            if (missing > 0) out += Tag("${co.buildlog.app.sketch.dxfin.PlanMissing.fmt(missing)} no se ven", Tone.AMBER, missing = true)
            else if (missing == 0) out += Tag("Todo se ve", Tone.GREEN)
        } else out += if (s.issued != null && !PlanIssue.isDraft(s)) Tag("Emitido Rev ${s.issued.rev}", Tone.GREEN) else Tag("Borrador", Tone.GRAY)
        if (inReports > 0) out += Tag(if (inReports == 1) "En 1 informe" else "En $inReports informes", Tone.GRAY)
        return out
    }

    /** «Recibido · DWG · 12 dic» (o «LandXML») o «Mío · sobre el mapa · hoy 7:30 a. m.». */
    fun rowLine(s: Sketch, now: Long = System.currentTimeMillis()): String =
        if (s.base != null) listOf("Recibido", kind(s.base.name), Fmt.dayShort(s.created.takeIf { it > 0 } ?: s.updated, now))
            .filter { it.isNotBlank() }.joinToString(" · ")
        else "Mío · " + (if (s.geo) "sobre el mapa" else "sin mapa") + " · " + Fmt.ago(s.updated, now)

    /** En cuántos informes está cada plano: por los elementos «sketch» ([PlanRef] en el cuerpo) de los informes vivos. */
    fun reportsByPlan(items: List<co.buildlog.app.ItemE>): Map<String, Int> =
        items.mapNotNull { i -> PlanRef.parse(i.body)?.let { it.id to i.reportId } }.distinct().groupingBy { it.first }.eachCount()

    // ---------- la lista ----------
    private fun norm(t: String) = Normalizer.normalize(t.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

    /**
     * Los planos que se muestran: del proyecto [groupId] (0 = todos), solo los fijados si [pinnedOnly], y los que tengan [query] en el
     * nombre, el número o el archivo recibido (sin tildes ni mayúsculas). [list] ya viene del más reciente al más viejo.
     */
    fun filter(list: List<Sketch>, groupId: Long, groups: List<GroupE>, pinnedOnly: Boolean, pins: Set<String>, query: String): List<Sketch> {
        val q = norm(query)
        return list.filter { s ->
            (groupId == 0L || SketchLinks.belongs(s, groupId, groups)) && (!pinnedOnly || s.id in pins) &&
                (q.isEmpty() || listOfNotNull(s.title, s.plan.number, s.base?.name).any { norm(it).contains(q) })
        }
    }

    // ---------- lo que llegó al teléfono ----------
    /** Un DWG, DXF o LandXML de una carpeta vigilada: nombre, tamaño, cuándo llegó y de qué carpeta. */
    data class Arrived(val name: String, val size: Long, val modified: Long, val folder: String, val docId: String, val tree: String)

    /**
     * Si [name] es un plano que se abre: DWG, DXF o LandXML (.xml, o .zip con un LandXML adentro; esos dos se revisan por dentro
     * antes de listarlos, [needsLook]).
     */
    fun isPlan(name: String) = name.lowercase().let { it.endsWith(".dwg") || it.endsWith(".dxf") || it.endsWith(".xml") || it.endsWith(".zip") }

    /** Cuántos .xml o .zip por carpeta se abren para ver si son LandXML: la lista no se demora. */
    const val MAX_LOOKS = 100

    /** Un .xml o un .zip: es un plano solo si por dentro es un LandXML ([PlanIntake.isLandXml]). */
    fun needsLook(name: String) = name.lowercase().let { it.endsWith(".xml") || it.endsWith(".zip") }

    /** El tipo de plano para el usuario: «DWG», «DXF» o «LandXML» (un .xml o un .zip). */
    fun kind(name: String): String = if (needsLook(name)) "LandXML" else name.substringAfterLast('.', "").uppercase()

    /**
     * Los planos que llegaron a las carpetas vigiladas, el más nuevo primero (máx. [max]), y si cada uno ya se abrió en la app (por el
     * nombre del archivo del plano de fondo, como «ya abierto en…» de la carpeta).
     */
    fun arrived(files: List<Arrived>, opened: List<Sketch>, max: Int = 5): List<Pair<Arrived, Boolean>> {
        val names = opened.mapNotNull { it.base?.name?.lowercase() }.toSet()
        return files.filter { isPlan(it.name) }.sortedByDescending { it.modified }.take(max).map { it to (it.name.lowercase() in names) }
    }

    /** «107 MB · DWG · Descargas»: tamaño, tipo («LandXML» para un .xml o .zip) y carpeta. */
    fun arrivedLine(a: Arrived): String =
        listOf(sizeText(a.size), kind(a.name), a.folder).filter { it.isNotBlank() }.joinToString(" · ")

    fun sizeText(b: Long): String = when {
        b <= 0 -> ""
        b >= 1 shl 20 -> String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0).replace('.', ',')
        b >= 1024 -> "${b / 1024} KB"
        else -> "$b bytes"
    }
}
