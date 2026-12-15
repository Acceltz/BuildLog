package co.buildlog.app.sketch

import android.content.Context
import android.graphics.PointF
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import co.buildlog.app.map.MapLayers
import co.buildlog.app.map.offline.Background
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import android.os.SystemClock
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * El fondo de mapa del modo Esquema: el ÚNICO lugar que decide de dónde sale (lo usan el editor y la imagen del plano). Hoy:
 * OpenFreeMap con internet, liso sin internet. Para el mapa sin internet basta cambiar esta función.
 */
object SketchMapStyle {
    /**
     * El fondo: el de internet, las zonas descargadas (mapas sin internet) o el liso, según [MapLayers.style].
     * [at]/[zoom]: dónde se mira, si se sabe; con ellos se usa la zona descargada aunque haya internet.
     */
    fun builder(c: Context, online: Boolean, at: LatLng? = null, zoom: Double? = null): Style.Builder =
        MapLayers.style(c, online, at, zoom)

    /** Si el fondo tiene un mapa de verdad (si no, el plano sale sin mapa de fondo). */
    fun hasMap(c: Context, online: Boolean, at: LatLng? = null, zoom: Double? = null): Boolean =
        MapLayers.background(c, online, at, zoom) != Background.PLAIN

    /** Un fondo liso de [color] (sin mapa). */
    fun plain(color: String) = """{"version":8,"sources":{},"layers":[{"id":"fondo","type":"background","paint":{"background-color":"$color"}}]}"""

    /** Crédito del fondo, siempre a la vista y en la imagen (lo piden OpenStreetMap y OpenFreeMap). */
    const val CREDIT = MapLayers.CREDIT
}

/** Dónde quedó el mapa del esquema la última vez: un esquema vacío abre ahí (y no salta solo a ningún lado). */
object SketchCamera {
    private fun p(c: Context) = c.getSharedPreferences("esquema", Context.MODE_PRIVATE)
    fun save(c: Context, lat: Double, lon: Double, zoom: Double) {
        if (lat.isFinite() && lon.isFinite() && zoom.isFinite()) p(c).edit().putFloat("lat", lat.toFloat()).putFloat("lon", lon.toFloat()).putFloat("zoom", zoom.toFloat()).apply()
    }
    /** Latitud, longitud y acercamiento; nulo la primera vez. */
    fun load(c: Context): Triple<Double, Double, Double>? = p(c).takeIf { it.contains("lat") }?.let {
        Triple(it.getFloat("lat", 4.6f).toDouble(), it.getFloat("lon", -74.1f).toDouble(), it.getFloat("zoom", 5f).toDouble())
    }
}

/**
 * Fondo de mapa del editor ([SketchMapStyle]), con su ciclo de vida. Los toques no van al mapa: el editor los recibe y mueve la
 * cámara con [MapPort]; cada vez que la cámara se mueve se recalcula [Ed.view] desde la proyección del mapa.
 * El mapa NUNCA se mueve solo: abre sobre el dibujo (o donde quedó la última vez) y después solo lo mueven los dedos y los
 * botones («Mi ubicación», «Ir a…», «Ver todo»). Antes saltaba a tu ubicación cuando llegaba el GPS.
 */
@Composable
fun SketchMapLayer(ed: Ed, online: Boolean, onOffline: () -> Unit, bg: SketchPrefs.Bg = SketchPrefs.Bg.MAP) {
    val ctx = LocalContext.current
    val mapView = remember {
        MapLibre.getInstance(ctx)
        MapView(ctx, MapLibreMapOptions.createFromAttributes(ctx).textureMode(true)).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    val onlineNow = rememberUpdatedState(online)
    // Si el mapa se quita antes de estar listo, su aviso de «listo» ya no debe tocar el editor.
    val alive = remember { booleanArrayOf(true) }
    fun load(m: MapLibreMap, net: Boolean) {
        // Etapa 7, «Estilo visual»: con fondo de papel o negro el mapa no se ve, pero el plano de fondo sigue encima.
        val b = if (bg == SketchPrefs.Bg.MAP) SketchMapStyle.builder(ctx, net)
            else Style.Builder().fromJson(SketchMapStyle.plain(if (bg == SketchPrefs.Bg.DARK) "#000000" else "#F7F6F0"))
        m.setStyle(b)
    }
    LaunchedEffect(bg) { map?.let { load(it, onlineNow.value) } }
    LaunchedEffect(mapView) {
        mapView.addOnDidFailLoadingMapListener { if (onlineNow.value) { onOffline(); map?.let { load(it, false) } } }
        mapView.getMapAsync { m ->
            if (!alive[0]) return@getMapAsync
            map = m
            m.uiSettings.setAllGesturesEnabled(false)
            m.uiSettings.setLogoEnabled(false)
            m.uiSettings.setAttributionEnabled(false)
            m.uiSettings.setCompassEnabled(false)
            m.setMaxZoomPreference(22.0)
            m.setMaxPitchPreference(Ed.MAX_PITCH)
            // Donde quedó el mapa la última vez (o donde lo dejó «Esquema aquí»): se lee ya, antes de que el mapa, aún en su vista de
            // fábrica (todo el mundo), avise que se detuvo y la guarde encima. Hasta ponerlo en su sitio no se guarda nada.
            val last = SketchCamera.load(ctx)
            var placed = false
            val update: () -> Unit = {
                mapView2D(m, ed.sk.crs, mapView.width, mapView.height)?.let { ed.view = it }
                ed.bearing = m.cameraPosition.bearing; ed.pitch = m.cameraPosition.tilt
            }
            // El dibujo sigue al mapa cuando el mapa termina de pintar un cuadro, no cuando se mueve la cámara: el mapa se pinta en su
            // propio hilo, uno o dos cuadros después, y el dibujo se adelantaba y se veía correrse un poco al mover la vista (pedido
            // del usuario, 0.18.1). Si el mapa no está pintando (sin estilo todavía), de una vez.
            val frame = longArrayOf(0L)
            mapView.addOnDidFinishRenderingFrameListener(object : MapView.OnDidFinishRenderingFrameListener {
                override fun onDidFinishRenderingFrame(fully: Boolean, encoding: Double, rendering: Double) {
                    if (alive[0]) { frame[0] = SystemClock.uptimeMillis(); update() }
                }
            })
            val follow: () -> Unit = { if (SystemClock.uptimeMillis() - frame[0] > 250) update() }
            m.addOnCameraMoveListener { follow() }
            m.addOnCameraIdleListener {
                update()
                if (placed) m.cameraPosition.target?.let { t -> SketchCamera.save(ctx, t.latitude, t.longitude, m.cameraPosition.zoom) }
            }
            mapView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (alive[0]) update() }
            val port = MapPort(m, ed, { mapView.width to mapView.height }, update, follow)
            ed.port = port
            load(m, online)
            mapView.post {
                if (!alive[0]) return@post
                // Al abrir: sobre el plano recién abierto, o sobre el dibujo y su plano de fondo; sin nada, donde quedó el mapa la
                // última vez (o Colombia). Después, nunca solo.
                val b = ed.fitFirst?.also { ed.fitFirst = null } ?: if (ed.sk.geo) ed.allBox() else null
                when {
                    b != null -> port.fit(b)
                    last != null -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(last.first, last.second), last.third))
                    else -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(4.6, -74.1), 5.0))
                }
                placed = true
                update()
            }
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        var at = Lifecycle.Event.ON_CREATE
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
            at = e
        }
        owner.lifecycle.addObserver(obs)
        onDispose {
            alive[0] = false
            owner.lifecycle.removeObserver(obs)
            if (at == Lifecycle.Event.ON_RESUME) mapView.onPause()
            if (at == Lifecycle.Event.ON_RESUME || at == Lifecycle.Event.ON_START || at == Lifecycle.Event.ON_PAUSE) mapView.onStop()
            mapView.onDestroy()
            // Sin mapa, la vista vuelve a ser la del editor.
            ed.port = ed.localPort
            ed.fitLocal()
        }
    }
    AndroidView({ mapView }, Modifier.fillMaxSize())
}

/**
 * Metros del sistema [crs] a píxeles del mapa como está ahora (con el centro de la pantalla de referencia). Etapa 7: con el mapa girado o
 * inclinado la vista es una perspectiva; se saca de cuatro puntos alrededor del centro ([View2D.fit4]).
 */
fun mapView2D(m: MapLibreMap, crs: Crs, w: Int, h: Int): View2D? {
    if (w <= 0 || h <= 0) return null
    val pr = m.projection
    val c = pr.fromScreenLocation(PointF(w / 2f, h / 2f))
    if (!c.latitude.isFinite() || !c.longitude.isFinite()) return null
    val en = Proj.forward(crs, c.latitude, c.longitude)
    val d = (pr.getMetersPerPixelAtLatitude(c.latitude).takeIf { it > 0 && it.isFinite() } ?: 1.0) * 100
    fun scr(e: Double, n: Double): PointF { val ll = Proj.inverse(crs, e, n); return pr.toScreenLocation(LatLng(ll[0], ll[1])) }
    val o = P(en[0], en[1])
    val world = listOf(P(o.x - d, o.y - d), P(o.x + d, o.y - d), P(o.x + d, o.y + d), P(o.x - d, o.y + d))
    val v = View2D.fit4(o, world, world.map { q -> scr(q.x, q.y).let { it.x to it.y } })
    // 0.19.0: con la altura de la cámara del mapa (los bloques en 3D).
    return v?.takeIf { it.ppm.isFinite() && it.ppm > 0 }?.lifted(m.cameraPosition.tilt)
}

/**
 * La vista sobre el mapa: los dedos y los botones mueven y acercan la cámara del mapa (nada más la mueve). [update]: la vista del
 * dibujo ya (saltos: ver todo, girar, ir a un sitio); [follow]: con los dedos, cuando el mapa pinte (ver arriba).
 */
class MapPort(private val m: MapLibreMap, private val ed: Ed, private val size: () -> Pair<Int, Int>, private val update: () -> Unit,
              private val follow: () -> Unit = update) : Port {
    override fun pan(dx: Float, dy: Float) { m.scrollBy(dx, dy); follow() }
    /**
     * Acerca dejando quieto el punto ([fx], [fy]) de la pantalla, como los dedos del propio MapLibre. Etapa 5.2: NO usar
     * `CameraUpdateFactory.zoomBy(z, punto)`: en MapLibre 13 pone el CENTRO del mapa en ese punto, y con dos dedos (que nunca
     * están del todo quietos) el mapa se iba solo.
     */
    override fun zoom(z: Float, fx: Float, fy: Float) {
        m.setZoom(m.zoom + ln(z.toDouble()) / ln(2.0), PointF(fx, fy), 0)
        follow()
    }
    override fun fit(b: Box?) {
        if (b == null) return
        val crs = ed.sk.crs
        val ll = listOf(P(b.x0, b.y0), P(b.x1, b.y0), P(b.x0, b.y1), P(b.x1, b.y1)).map { Proj.inverse(crs, it.x, it.y) }
        val n = ll.maxOf { it[0] }; val s = ll.minOf { it[0] }; val e = ll.maxOf { it[1] }; val w = ll.minOf { it[1] }
        val (sw, sh) = size()
        val pad = (minOf(sw, sh) * 0.12).roundToInt()
        // Arriba, además, lo que tapa la barra de ayuda.
        val top = pad + ed.topInset.roundToInt().coerceIn(0, sh / 2)
        val cam = m.cameraPosition
        if (n - s < 1e-6 || e - w < 1e-6) goTo((n + s) / 2, (e + w) / 2)
        // Girado o inclinado, se queda así (antes «Ver todo» lo enderezaba).
        else m.getCameraForLatLngBounds(LatLngBounds.from(n, e, s, w), intArrayOf(pad, top, pad, pad), cam.bearing, cam.tilt)
            ?.let { m.moveCamera(CameraUpdateFactory.newCameraPosition(it)) }
            ?: m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(n, e, s, w), pad, top, pad, pad))
        update()
    }
    override fun orient(bearing: Double, pitch: Double) {
        m.moveCamera(CameraUpdateFactory.newCameraPosition(org.maplibre.android.camera.CameraPosition.Builder(m.cameraPosition)
            .bearing(((bearing % 360) + 360) % 360).tilt(pitch.coerceIn(0.0, Ed.MAX_PITCH)).build()))
        update()
    }
    override fun goTo(lat: Double, lon: Double) {
        m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), maxOf(m.cameraPosition.zoom, 18.0)))
        // El sitio queda en el centro de lo que se ve (debajo de la barra de ayuda).
        val top = ed.topInset.roundToInt().coerceIn(0, size().second / 2)
        if (top > 0) m.scrollBy(0f, top / 2f)
        update()
    }
}
