package co.buildlog.app.sketch

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import co.buildlog.app.CompanyStore
import co.buildlog.app.Fmt
import java.io.File
import kotlin.math.*

/**
 * Paso de metros del dibujo a píxeles: x' = a(x−ox) + b(y−oy) + tx, y' = c(x−ox) + d(y−oy) + ty. Sin mapa es una escala con
 * el norte arriba; sobre el mapa sale de la proyección del mapa (puede girar un poco: el norte de la cuadrícula no es el
 * norte del mapa). Las cuentas van en Double: las coordenadas del Origen Nacional pasan de 5 000 000.
 */
data class View2D(val ox: Double, val oy: Double, val a: Double, val b: Double, val c: Double, val d: Double, val tx: Double, val ty: Double,
                  /** Perspectiva (etapa 7, vista inclinada con el cubo): 0 y 0 = vista desde arriba (lo de siempre). */
                  val g: Double = 0.0, val h: Double = 0.0,
                  /**
                   * La altura (0.19.0, bloques en 3D: [Solids]): lo que suma cada metro hacia arriba al numerador de x, al de y y al
                   * divisor. Desde arriba, 0 (la altura no se ve). Ver [lifted].
                   */
                  val zx: Double = 0.0, val zy: Double = 0.0, val zw: Double = 0.0) {
    /** La vista está inclinada (las líneas pueden quedar detrás: ver [clip]). */
    val persp get() = g != 0.0 || h != 0.0
    /** El divisor de la perspectiva en [p]: 1 sin inclinar; ≤ 0 = detrás de quien mira. */
    fun w(p: P) = 1 + g * (p.x - ox) + h * (p.y - oy)
    fun sx(p: P): Float { val dx = p.x - ox; val dy = p.y - oy; return ((a * dx + b * dy + tx) / (1 + g * dx + h * dy)).toFloat() }
    fun sy(p: P): Float { val dx = p.x - ox; val dy = p.y - oy; return ((c * dx + d * dy + ty) / (1 + g * dx + h * dy)).toFloat() }
    /** Con altura [z] (m sobre el plano): el divisor y la pantalla ([Solids]). */
    fun w3(p: P, z: Double) = w(p) + zw * z
    fun sx3(p: P, z: Double): Float { val dx = p.x - ox; val dy = p.y - oy; return ((a * dx + b * dy + tx + zx * z) / (1 + g * dx + h * dy + zw * z)).toFloat() }
    fun sy3(p: P, z: Double): Float { val dx = p.x - ox; val dy = p.y - oy; return ((c * dx + d * dy + ty + zy * z) / (1 + g * dx + h * dy + zw * z)).toFloat() }
    /** La altura se ve (vista inclinada). */
    val tall get() = zy != 0.0 || zx != 0.0

    /**
     * Esta vista con la altura de una cámara inclinada [pitch] grados que mira a ([tx], [ty]) (el centro): sale del divisor que ya
     * tiene. La cuenta: con la cámara a D px del centro, el divisor es 1 + (s·sen f/D)·adelante − (s·cos f/D)·z y la altura sube
     * s·sen f/divisor px en la pantalla. Sin inclinar, la misma.
     */
    fun lifted(pitch: Double): View2D {
        val f = Math.toRadians(pitch.coerceIn(0.0, 89.0))
        val k = hypot(g, h)
        if (pitch <= 1e-6 || k == 0.0) return copy(zx = 0.0, zy = 0.0, zw = 0.0)
        val s = hypot(a - tx * g, b - tx * h)
        val w = -k * cos(f) / sin(f)
        return copy(zx = tx * w, zy = ty * w - s * sin(f), zw = w)
    }

    fun world(px: Float, py: Float): P {
        val m00 = a - px * g; val m01 = b - px * h; val m10 = c - py * g; val m11 = d - py * h
        val r0 = px - tx; val r1 = py - ty
        val det = m00 * m11 - m01 * m10
        return P(ox + (m11 * r0 - m01 * r1) / det, oy + (-m10 * r0 + m00 * r1) / det)
    }
    /** Píxeles por metro (en el punto de referencia: el centro de la vista). */
    val ppm get() = sqrt(abs((a - tx * g) * (d - ty * h) - (b - tx * h) * (c - ty * g)))
    /** Ángulo en la pantalla (grados, en el sentido del reloj) de una dirección del dibujo de [deg] grados. */
    fun screenDeg(deg: Double): Float {
        val r = Math.toRadians(deg)
        return Math.toDegrees(atan2((c - ty * g) * cos(r) + (d - ty * h) * sin(r), (a - tx * g) * cos(r) + (b - tx * h) * sin(r))).toFloat()
    }

    /** Esta vista vista con lupa: lo que está en ([fx], [fy]) de la pantalla, [z] veces más grande y en ([lx], [ly]). */
    fun zoomedAt(fx: Float, fy: Float, z: Double, lx: Float, ly: Float): View2D {
        val kx = lx - z * fx; val ky = ly - z * fy
        return View2D(ox, oy, z * a + kx * g, z * b + kx * h, z * c + ky * g, z * d + ky * h, z * tx + kx, z * ty + ky, g, h,
            z * zx + kx * zw, z * zy + ky * zw, zw)
    }

    /** El tramo [p]–[q] recortado a lo que queda delante de quien mira; nulo si todo queda detrás. Sin inclinar, el mismo. */
    fun clip(p: P, q: P): Pair<P, P>? {
        if (!persp) return p to q
        val wp = w(p) - MIN_W; val wq = w(q) - MIN_W
        if (wp < 0 && wq < 0) return null
        if (wp >= 0 && wq >= 0) return p to q
        val m = p + (q - p) * (wp / (wp - wq))
        return if (wp < 0) m to q else p to m
    }

    companion object {
        /** Lo que se dibuja: lo que queda al menos así de delante (con menos, sale gigante o al revés). */
        const val MIN_W = 0.05
        /** Sin mapa: [center] en el medio de una pantalla de [w]×[h] px, a [s] px por metro, norte arriba. */
        fun local(center: P, s: Double, w: Int, h: Int) = View2D(center.x, center.y, s, 0.0, 0.0, -s, w / 2.0, h / 2.0)

        /**
         * Una cámara sobre el dibujo: [center] queda en ([cx], [cy]) de la pantalla, a [s] px por metro; [bearing] grados (hacia dónde
         * mira la parte de arriba de la pantalla, desde el norte, en el sentido del reloj, como el mapa) y [pitch] grados de inclinación
         * (0 = desde arriba). [depth]: distancia de la cámara al centro, en px (el mapa usa 1,5 veces el alto de la pantalla).
         */
        fun camera(center: P, s: Double, bearing: Double, pitch: Double, cx: Double, cy: Double, depth: Double): View2D {
            val t = Math.toRadians(bearing); val f = Math.toRadians(pitch.coerceIn(0.0, 75.0))
            val k = if (pitch > 1e-6) s * sin(f) / depth else 0.0
            val g = k * sin(t); val h = k * cos(t)
            return View2D(center.x, center.y, s * cos(t) + cx * g, -s * sin(t) + cx * h, cy * g - s * cos(f) * sin(t), cy * h - s * cos(f) * cos(t), cx, cy, g, h)
                .lifted(pitch)
        }

        /**
         * La vista que lleva los cuatro puntos [world] (metros, alrededor de [o]) a los cuatro [screen] (px): la del mapa inclinado. Nula si
         * los puntos no sirven (tres en línea).
         */
        fun fit4(o: P, world: List<P>, screen: List<Pair<Float, Float>>): View2D? {
            if (world.size != 4 || screen.size != 4) return null
            // En unidades de [k] metros, para que los números de la cuenta sean parecidos.
            val k = world.maxOf { maxOf(abs(it.x - o.x), abs(it.y - o.y)) }.takeIf { it > 0 } ?: return null
            val m = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val u = (world[i].x - o.x) / k; val v = (world[i].y - o.y) / k
                val (x, y) = screen[i]
                m[2 * i] = doubleArrayOf(u, v, 1.0, 0.0, 0.0, 0.0, -u * x, -v * x, x.toDouble())
                m[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, u, v, 1.0, -u * y, -v * y, y.toDouble())
            }
            for (col in 0 until 8) {
                val piv = (col until 8).maxBy { abs(m[it][col]) }
                if (abs(m[piv][col]) < 1e-12) return null
                val tmp = m[col]; m[col] = m[piv]; m[piv] = tmp
                for (r in 0 until 8) if (r != col) {
                    val f = m[r][col] / m[col][col]
                    if (f != 0.0) for (cc in col..8) m[r][cc] -= f * m[col][cc]
                }
            }
            val x = DoubleArray(8) { m[it][8] / m[it][it] }
            if (x.any { !it.isFinite() }) return null
            return View2D(o.x, o.y, x[0] / k, x[1] / k, x[3] / k, x[4] / k, x[2], x[5], x[6] / k, x[7] / k)
        }
    }
}

/** Dibuja las figuras del esquema en un Canvas de Android: la pantalla del editor y la imagen PNG usan lo mismo. */
object SketchDraw {
    /**
     * [dp]: píxeles por dp (grosor de las líneas). [faded]: más claro (lo que se está dibujando). [tint]: todo de un color
     * (resaltar lo escogido).
     */
    /**
     * [dark]: fondo negro (etapa 7, «Estilo visual»): los colores de AutoCAD tal cual (el 7 sale blanco), como la pantalla de
     * AutoCAD; si no, los de fondo claro.
     */
    fun draw(cv: Canvas, prims: List<Prim>, v: View2D, dp: Float, faded: Boolean = false, tint: Int? = null, extraWidth: Float = 0f, dark: Boolean = false) {
        val ppm = v.ppm
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
        val text = Paint(Paint.ANTI_ALIAS_FLAG)
        val path = Path()
        for (p in prims) {
            val color = tint ?: when {
                dark -> co.buildlog.app.sketch.dxfin.Aci.rgb(if (p.aci != 0) p.aci else p.layer.aci) or 0xFF000000.toInt()
                p.aci != 0 -> Layers.argb(p.aci).toInt()
                else -> p.layer.argb.toInt()
            }
            val alpha = if (faded) 150 else 255
            when (p) {
                is PLine -> {
                    if (p.pts.size < 2) continue
                    line.color = color; line.alpha = alpha
                    line.strokeWidth = (if (p.layer == Layers.CALZADA_BORDE || p.layer == Layers.ANDEN) 2.2f else if (p.layer == Layers.MARQUILLA) 1.2f else 1.6f) * dp + extraWidth
                    line.pathEffect = if (tint != null) null else when (p.lt.ifEmpty { p.layer.ltype }) {
                        Layers.DASHED -> DashPathEffect(floatArrayOf(10 * dp, 6 * dp), 0f)
                        Layers.CENTER -> DashPathEffect(floatArrayOf(16 * dp, 4 * dp, 4 * dp, 4 * dp), 0f)
                        Layers.HIDDEN -> DashPathEffect(floatArrayOf(6 * dp, 4 * dp), 0f)
                        Layers.DOT -> DashPathEffect(floatArrayOf(1.5f * dp, 4 * dp), 0f)
                        Layers.DASHDOT -> DashPathEffect(floatArrayOf(10 * dp, 4 * dp, 1.5f * dp, 4 * dp), 0f)
                        else -> null
                    }
                    path.reset()
                    if (!v.persp) {
                        path.moveTo(v.sx(p.pts[0]), v.sy(p.pts[0]))
                        for (k in 1 until p.pts.size) path.lineTo(v.sx(p.pts[k]), v.sy(p.pts[k]))
                        if (p.closed) path.close()
                    } else {
                        // Inclinada: cada tramo recortado a lo que queda delante (lo de detrás saldría al revés).
                        val n = p.pts.size
                        var open = false
                        for (k in 0 until if (p.closed) n else n - 1) {
                            val q0 = p.pts[k]; val q1 = p.pts[(k + 1) % n]
                            val cut = v.clip(q0, q1)
                            if (cut == null) { open = false; continue }
                            if (!open || cut.first !== q0) path.moveTo(v.sx(cut.first), v.sy(cut.first))
                            path.lineTo(v.sx(cut.second), v.sy(cut.second))
                            open = cut.second === q1
                        }
                    }
                    cv.drawPath(path, line)
                }
                is PCircle -> {
                    if (v.persp && v.w(p.c) < View2D.MIN_W) continue
                    line.color = color; line.alpha = alpha; line.pathEffect = null; line.strokeWidth = 1.8f * dp + extraWidth
                    cv.drawCircle(v.sx(p.c), v.sy(p.c), max((p.r * ppm).toFloat(), 3 * dp), line)
                }
                is PText -> {
                    if (v.persp && v.w(p.at) < View2D.MIN_W) continue
                    // El alto del DXF es el de las mayúsculas (≈ 0,72 del tamaño de la letra en Android).
                    val size = (p.h * ppm / 0.72).toFloat()
                    if (size < 4f || size > 4000f) continue
                    text.color = color; text.alpha = alpha; text.textSize = size
                    text.textAlign = if (p.center) Paint.Align.CENTER else Paint.Align.LEFT
                    val x = v.sx(p.at); val y = v.sy(p.at)
                    cv.save()
                    cv.rotate(v.screenDeg(p.rot), x, y)
                    cv.drawText(p.s, x, if (p.center) y + size * 0.36f else y, text)
                    cv.restore()
                }
            }
        }
    }

    /** Imagen del esquema con su marquilla, fondo blanco, de [maxSide] px por el lado más largo. */
    fun png(prims: List<Prim>, maxSide: Int = 2400): Bitmap {
        val b0 = Shapes.box(prims) ?: Box(0.0, 0.0, 10.0, 10.0)
        val b = b0.grow(max(max(b0.w, b0.h), 1.0) * 0.03)
        val s = maxSide / max(max(b.w, b.h), 1e-6)
        val w = max(1, (b.w * s).roundToInt()); val h = max(1, (b.h * s).roundToInt())
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(android.graphics.Color.WHITE)
        draw(cv, prims, View2D(b.x0, b.y1, s, 0.0, 0.0, -s, 0.0, 0.0), max(1.5f, maxSide / 1100f))
        return bmp
    }
}

/** Archivos para compartir (DXF, LandXML e imagen) en cache/esquemas, que se comparten con el FileProvider de la app. */
object SketchFiles {
    fun dir(c: Context) = File(c.cacheDir, "esquemas").apply { mkdirs() }

    /** Quién firma hoy (Configuración): lo que se guarda al emitir. */
    fun today(c: Context): Signer = CompanyStore.load(c).let { Signer(it.author, it.name, it.role, it.license) }

    /** La hoja de [s]: un plano emitido lleva quién firmó al emitirlo ([PlanIssue.signer]); un borrador, lo de hoy. */
    fun sheet(c: Context, s: Sketch): Sheet {
        val who = PlanIssue.signer(s, today(c))
        val role = listOf(who.role, who.license.let { if (it.isBlank()) "" else "Mat. $it" }).filter { it.isNotBlank() }.joinToString(" · ")
        return Marquilla.sheet(s, who.author, Fmt.day(if (s.updated > 0) s.updated else System.currentTimeMillis()), who.company, role,
            draft = PlanIssue.isDraft(s))
    }

    fun all(c: Context, s: Sketch, tag: Boolean = false) = Marquilla.withSheet(s, sheet(c, s), tag)

    /** El DXF 2013 del plano con la hoja; con «Bloques de AutoCAD» puesto en Configuración, cada elemento de la biblioteca en su bloque. */
    fun dxfBytes(c: Context, s: Sketch): ByteArray {
        val b = SketchPrefs.opts(c).blocks
        return Dxf2013.bytes(all(c, s, b), geoFor(s), if (b) DxfBlocks.of(s) else emptyMap())
    }

    /**
     * Nombre (sin extensión) de lo que se exporta: un plano emitido se llama como en Dropbox ([co.buildlog.app.TeamRules.planName],
     * «JP-003 - Andén norte - Rev 1»), así en Documents la Rev 2 no pisa a la Rev 1; un borrador, con su título, como siempre.
     */
    fun fileName(s: Sketch): String = s.issued?.takeIf { !PlanIssue.isDraft(s) }
        ?.let { co.buildlog.app.TeamRules.planName(s.plan.number, s.title, it.rev) } ?: Fmt.safeFileName(s.title, "esquema")

    /** El sistema para el GEODATA: solo sobre el mapa y en Transversa de Mercator (la app no sabe describir las cartesianas de ciudad). */
    fun geoFor(s: Sketch): Dxf2013.Geo? = if (s.geo && s.crs.tm) Dxf2013.Geo(s.crs) else null

    /** DXF 2013: sobre el mapa lleva el sistema de coordenadas (GEODATA) para AutoCAD y Civil 3D. */
    fun dxf(c: Context, s: Sketch): File {
        val f = File(dir(c), fileName(s) + ".dxf")
        f.writeBytes(dxfBytes(c, s))
        return f
    }

    /** De [files], los que quedan en Documents (el PDF del plano, el DXF, el LandXML y los puntos en texto, con su tipo); la imagen no. */
    fun toKeep(files: List<File>): List<Pair<File, String>> = files.mapNotNull { f ->
        when {
            f.name.endsWith(".pdf", true) -> f to "application/pdf"
            f.name.endsWith(".dxf", true) -> f to "application/octet-stream"
            f.name.endsWith(".xml", true) -> f to "text/xml"
            f.name.endsWith(".csv", true) -> f to "text/csv"
            else -> null
        }
    }

    /**
     * Copia el PDF, los DXF y los LandXML de [files] en Documents/BuildLog/<proyecto> ([co.buildlog.app.DocsStore], Android 10 o más): el
     * proyecto del esquema (por id o por nombre) o, si no tiene, «Sin proyecto». Nunca falla.
     */
    suspend fun keep(c: Context, s: Sketch, files: List<File>) {
        val keep = toKeep(files)
        if (keep.isEmpty() || !co.buildlog.app.DocsStore.available) return
        val project = runCatching {
            val gs = co.buildlog.app.Db.open(c).dao().allGroups()
            SketchLinks.groupOf(s, gs)?.let { id -> gs.firstOrNull { it.id == id }?.name }
        }.getOrNull() ?: s.project.ifBlank { co.buildlog.app.photos.DcimNames.NO_PROJECT }
        keep.forEach { (f, mime) -> co.buildlog.app.DocsStore.keep(c, f, project, mime) }
    }

    /** DXF 2013 para devolver al proyecto: solo lo dibujado, en las coordenadas del plano recibido ([PlanExport]). */
    fun dxfForPlan(c: Context, s: Sketch): File {
        val f = File(dir(c), fileName(s) + "-sobre-plano.dxf")
        f.writeBytes(PlanExport.bytes(s, SketchPrefs.opts(c).blocks))
        return f
    }

    /** DXF R12, por si un programa viejo no abre el 2013 (sin el sistema de coordenadas). */
    fun dxf12(c: Context, s: Sketch): File {
        val f = File(dir(c), fileName(s) + "-R12.dxf")
        f.writeBytes(Dxf.bytes(all(c, s)))
        return f
    }

    /** LandXML para Civil 3D: alineamientos y puntos. */
    fun landXml(c: Context, s: Sketch): File {
        val f = File(dir(c), fileName(s) + ".xml")
        f.writeText(LandXml.write(s, app = "BuildLog " + co.buildlog.app.Updates.installedName(c)), Charsets.UTF_8)
        return f
    }

    /** El plano armado: la hoja alrededor del dibujo y todo lo que se dibuja (primero el dibujo). */
    fun plan(c: Context, s: Sketch): Pair<Plan, List<Prim>> {
        val draw = Shapes.all(s)
        val plan = Marquilla.plan(sheet(c, s), Shapes.box(draw))
        return plan to draw + plan.prims
    }

    /** El plano como imagen PNG (unos 300 ppp en carta), con el mapa de fondo si está sobre el mapa y hay internet. */
    suspend fun png(c: Context, s: Sketch): File {
        val f = File(dir(c), fileName(s) + ".png")
        val (plan, prims) = plan(c, s)
        val map = PlanImage.map(c, s, plan, PlanImage.mapWidth(plan))
        val b = PlanImage.bitmap(plan, prims, map)
        map?.first?.recycle()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b.recycle()
        return f
    }

    /** El plano en PDF del tamaño de la hoja, para imprimir al 100 %: líneas y letras de verdad, el mapa de fondo como imagen. */
    suspend fun pdf(c: Context, s: Sketch): File {
        val f = File(dir(c), fileName(s) + ".pdf")
        val (plan, prims) = plan(c, s)
        val map = PlanImage.map(c, s, plan, 2000.0)
        PlanImage.pdf(c, plan, prims, map, f)
        map?.first?.recycle()
        return f
    }

    /** Menú de compartir de Android con uno o varios archivos (correo, WhatsApp, Drive…). */
    fun share(c: Context, files: List<File>, subject: String) {
        val uris = files.map { co.buildlog.app.Exports.uri(c, it) }
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(mime(files[0])).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        i.putExtra(Intent.EXTRA_SUBJECT, subject).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Con ClipData la hoja de compartir puede leer el archivo y mostrar la vista previa (sin ella sale sin vista previa).
        i.clipData = ClipData.newRawUri(files[0].name, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        c.startActivity(Intent.createChooser(i, "Compartir esquema").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun mime(f: File) = when {
        f.name.endsWith(".png") -> "image/png"; f.name.endsWith(".pdf") -> "application/pdf"; f.name.endsWith(".xml") -> "application/xml"
        else -> "application/dxf"
    }

    /** Copia el archivo al destino elegido con «Guardar en…» (teléfono, Drive, Dropbox). */
    fun copyTo(c: Context, f: File, dest: Uri): Boolean = try {
        c.contentResolver.openOutputStream(dest)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
        true
    } catch (e: Exception) { false }
}
