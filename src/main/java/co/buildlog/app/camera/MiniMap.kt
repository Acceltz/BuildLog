package co.buildlog.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import co.buildlog.app.hasInternet
import co.buildlog.app.map.MapLayers
import co.buildlog.app.map.offline.Background
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import java.io.File
import kotlin.coroutines.resume

/**
 * Minimapa de la marca: una imagen quieta del mapa alrededor del lugar, hecha con el [MapSnapshotter] de MapLibre (sin osmdroid).
 * Se hace en la cámara con la zona descargada (mapas sin internet) o, si no la hay, con internet; se guarda al lado de cada foto (files/minimapas/<nombre>.png) y la marca la usa
 * después en el PDF, al compartir y en la copia «-marca». Sin internet ni zona descargada no hay minimapa: la marca sale sin él.
 */
object MiniMap {
    /**
     * El fondo del minimapa en ([lat], [lon]): la zona descargada si la hay (aunque haya internet), si no el mapa de internet;
     * nulo si no hay ni zona ni internet (la marca sale sin minimapa).
     */
    private fun style(c: Context, lat: Double, lon: Double, zoom: Int): Style.Builder? {
        val at = LatLng(lat, lon)
        val bg = MapLayers.background(c, hasInternet(c), at, zoom.toDouble())
        return if (bg == Background.PLAIN) null else MapLayers.builder(c, bg)
    }

    @Volatile private var dir: File? = null
    fun init(c: Context) { if (dir == null) dir = File(c.applicationContext.filesDir, "minimapas") }

    /** El minimapa guardado con el nombre [key] (el de la foto), o nulo. No en el hilo de la pantalla. */
    fun load(key: String): Bitmap? {
        if (key.isEmpty()) return null
        val f = File(dir ?: return null, "$key.png")
        return if (f.exists()) runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() else null
    }

    /** Guarda [src] (el minimapa de una foto, en cache) con el nombre [key]. */
    fun keep(c: Context, src: File, key: String) {
        init(c)
        if (key.isEmpty() || !src.exists()) return
        runCatching { File(dir!!.apply { mkdirs() }, "$key.png").let { src.copyTo(it, overwrite = true) } }
    }

    /**
     * Borra los minimapas que ya no son de ninguna foto ([keep]: los nombres de las fotos de los informes y de DCIM/BuildLog). Nada los
     * borraba: con el minimapa prendido quedaban dos por foto para siempre (auditoría 2026-12-14, hallazgo 18). Solo los de antes de
     * [before] (los de una foto que se está guardando ahora todavía no tienen su nombre en la base). Devuelve cuántos.
     */
    fun clean(c: Context, keep: Set<String>, before: Long): Int { init(c); return clean(dir ?: return 0, keep, before) }

    internal fun clean(dir: File, keep: Set<String>, before: Long): Int {
        var n = 0
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".png") && f.lastModified() < before && f.name.removeSuffix(".png") !in keep && f.delete()) n++
        }
        return n
    }

    /** Escribe [b] en [f] como PNG (para la foto que se acaba de tomar). */
    fun write(b: Bitmap, f: File): Boolean = runCatching { f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.getOrDefault(false)

    /**
     * Imagen de [px] × [px] alrededor de ([lat], [lon]) con [zoom], con un punto rojo en el centro y el crédito del mapa. Nula si
     * no se pudo (sin internet ni zona descargada, sin respuesta en 15 s). Se arma en el hilo de la pantalla (MapLibre lo pide así).
     */
    suspend fun snap(c: Context, lat: Double, lon: Double, zoom: Int, px: Int): Bitmap? = withContext(Dispatchers.Main) {
        withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine { cont ->
                val s = runCatching {
                    MapLibre.getInstance(c.applicationContext)
                    val st = style(c, lat, lon, zoom) ?: return@runCatching null
                    val o = MapSnapshotter.Options(px, px).withStyleBuilder(st)
                        .withCameraPosition(CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom.toDouble()).build())
                        .withLogo(false).withAttribution(false).withPixelRatio(1f)
                    MapSnapshotter(c.applicationContext, o)
                }.getOrNull()
                if (s == null) { cont.resume(null); return@suspendCancellableCoroutine }
                cont.invokeOnCancellation { runCatching { s.cancel() } }
                s.start({ snap -> if (cont.isActive) cont.resume(runCatching { mark(snap.bitmap) }.getOrNull()) },
                    { _ -> if (cont.isActive) cont.resume(null) })
            }
        }
    }

    /** Punto del lugar y crédito (lo piden OpenStreetMap y OpenMapTiles), achicado si no cabe a lo ancho. */
    private fun mark(src: Bitmap): Bitmap {
        val b = src.copy(Bitmap.Config.ARGB_8888, true)
        val cv = Canvas(b)
        val r = b.width * 0.045f
        val cx = b.width / 2f; val cy = b.height / 2f
        cv.drawCircle(cx, cy, r * 1.35f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        cv.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(229, 57, 53) })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = b.width * 0.055f; color = Color.argb(200, 40, 40, 40) }
        val t = "© OpenStreetMap © OpenMapTiles"
        if (p.measureText(t) > b.width * 0.94f) p.textSize *= b.width * 0.94f / p.measureText(t)
        val tw = p.measureText(t)
        cv.drawRect(b.width - tw - p.textSize * 0.6f, b.height - p.textSize * 1.3f, b.width.toFloat(), b.height.toFloat(),
            Paint().apply { color = Color.argb(150, 255, 255, 255) })
        cv.drawText(t, b.width - tw - p.textSize * 0.3f, b.height - p.textSize * 0.35f, p)
        return b
    }
}
