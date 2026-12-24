package co.buildlog.app.map

import android.content.Context
import android.graphics.Color
import co.buildlog.app.map.offline.Background
import co.buildlog.app.map.offline.OfflineMaps
import co.buildlog.app.map.offline.OfflineStyle
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.*
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import co.buildlog.app.Finding
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * Una fuente de lo de encima del fondo. Nula si [style] ya no es el del mapa (se está poniendo otro fondo o se salió del mapa): usarlo
 * cerraba la app («a newer style is loading», 0.33.2). Al cargar el fondo nuevo, la pantalla vuelve a poner todo.
 */
internal fun liveSource(style: Style, id: String): GeoJsonSource? = if (style.isFullyLoaded) style.getSourceAs(id) else null

/** El fondo del mapa y las capas de los puntos (agrupados cuando están cerca). */
object MapLayers {
    /** Fondo con los datos de OpenStreetMap, servido por OpenFreeMap (sin clave ni cuenta). */
    const val STYLE = "https://tiles.openfreemap.org/styles/liberty"
    /**
     * Sin internet y sin zonas descargadas: un fondo liso; los puntos se ven igual. Lleva las letras del APK para el número de
     * fotos de cada grupo (antes no lo mostraba: etapa 3).
     */
    const val OFFLINE = """{"version":8,"name":"BuildLog sin internet","glyphs":"${OfflineStyle.GLYPHS}","sources":{},"layers":[{"id":"fondo","type":"background","paint":{"background-color":"#e8e8e0"}}]}"""

    /**
     * El fondo del mapa en una línea, para el modo Mapa, el esquema y el minimapa de la cámara: la zona descargada donde la
     * hay, el mapa de internet fuera de ella si hay internet, y si no, el fondo liso (regla en [co.buildlog.app.map.offline.OfflineStyle]).
     * [net]: hay internet. [at]/[zoom]: dónde se mira y qué tan cerca, si se sabe (sin [at], con internet se usa el de internet).
     * Si el APK aún no trae los recursos del mapa sin internet (assets/mapa), es lo de siempre: [STYLE] o [OFFLINE].
     */
    fun style(c: Context, net: Boolean, at: LatLng? = null, zoom: Double? = null): Style.Builder = builder(c, background(c, net, at, zoom))

    /** Qué fondo daría [style]. */
    fun background(c: Context, net: Boolean, at: LatLng? = null, zoom: Double? = null): Background =
        runCatching { OfflineMaps.background(c, net, at?.latitude, at?.longitude, zoom) }
            .getOrElse { if (net) Background.ONLINE else Background.PLAIN }

    /** El estilo de un fondo ya elegido. */
    fun builder(c: Context, b: Background): Style.Builder = when (b) {
        Background.ONLINE -> Style.Builder().fromUri(STYLE)
        Background.ZONES -> Style.Builder().fromJson(OfflineMaps.styleJson(c) ?: OFFLINE)
        Background.PLAIN -> Style.Builder().fromJson(OFFLINE)
    }

    private const val SRC = "fotos"
    private const val ME = "yo"
    const val GROUPS = "grupos"
    /** Letra del número de fotos de cada grupo. */
    const val COUNT_FONT = "Noto Sans Bold"
    const val POINTS = "puntos"
    private val BLUE = Color.parseColor("#1565C0")
    private val ORANGE = Color.parseColor("#EF6C00")
    private val ME_BLUE = Color.parseColor("#2979FF")
    /** Crédito del fondo: siempre a la vista, también sin internet, y en la imagen del mapa (lo piden OpenStreetMap, OpenMapTiles y OpenFreeMap). */
    const val CREDIT = "© OpenStreetMap · OpenMapTiles · OpenFreeMap"

    /**
     * Colores (ARGB) de lo que se dibuja encima del fondo, del tema de la app: el borde del hallazgo según su estado (rojo, ámbar,
     * verde de `StatusColors`), el eje del proyecto y la foto escogida.
     */
    data class Colors(val open: Int, val progress: Int, val closed: Int, val axis: Int, val picked: Int)

    private const val AXIS = "eje"
    private const val AXIS_LABELS = "eje-rotulos"
    private const val PICKED = "escogida"
    private const val FOUND = "buscado"

    /** Agrega los puntos al fondo. [labels]: el número de fotos de cada grupo (necesita las letras del fondo: de internet o del APK, también en el liso). */
    fun add(style: Style, labels: Boolean, c: Colors) {
        // El eje del proyecto va debajo de todo: su línea y sus rótulos «K12+300» (cada 100 m de cerca, cada 500 m de lejos).
        style.addSource(GeoJsonSource(AXIS))
        style.addSource(GeoJsonSource(AXIS_LABELS))
        style.addLayer(LineLayer(AXIS, AXIS).withProperties(lineColor(c.axis), lineWidth(3.5f), lineCap("round"), lineJoin("round")))
        if (labels) {
            fun lab(id: String, f: org.maplibre.android.style.expressions.Expression) = SymbolLayer(id, AXIS_LABELS).withFilter(f).withProperties(
                textField(get("t")), textFont(arrayOf(COUNT_FONT)), textSize(11f), textColor(c.axis), textHaloColor(Color.WHITE), textHaloWidth(1.6f),
                textAllowOverlap(false), textOffset(arrayOf(0f, -1.1f)))
            style.addLayer(lab("$AXIS_LABELS-cerca", eq(get("far"), 0)).also { it.setMinZoom(14f) })
            style.addLayer(lab("$AXIS_LABELS-lejos", eq(get("far"), 1)).also { it.setMinZoom(10.5f) })
        }
        // Mi ubicación: punto azul claro con borde blanco y un halo, debajo de las fotos (encima tapaba la foto del mismo sitio,
        // que es justo la que se busca con «Ver en el mapa»; el halo sigue viéndose alrededor).
        style.addSource(GeoJsonSource(ME))
        style.addLayer(CircleLayer("yo-halo", ME).withProperties(circleColor(ME_BLUE), circleOpacity(0.22f), circleRadius(20f)))
        style.addLayer(CircleLayer("yo", ME).withProperties(circleColor(ME_BLUE), circleRadius(7f), circleStrokeWidth(3f), circleStrokeColor(Color.WHITE)))
        style.addSource(GeoJsonSource(SRC, GeoJsonOptions().withCluster(true).withClusterMaxZoom(15).withClusterRadius(50)))
        style.addLayer(CircleLayer(GROUPS, SRC).withFilter(has("point_count")).withProperties(
            circleColor(BLUE), circleOpacity(0.85f), circleStrokeWidth(2f), circleStrokeColor(Color.WHITE),
            circleRadius(step(get("point_count"), literal(16f), stop(10, 20f), stop(50, 26f)))))
        if (labels) style.addLayer(SymbolLayer("cuenta", SRC).withFilter(has("point_count")).withProperties(
            textField(org.maplibre.android.style.expressions.Expression.toString(get("point_count"))), textFont(arrayOf(COUNT_FONT)), textSize(12f), textColor(Color.WHITE),
            textAllowOverlap(true), textIgnorePlacement(true)))
        // Naranja: en un informe; azul: solo en DCIM/BuildLog.
        style.addLayer(CircleLayer(POINTS, SRC).withFilter(not(has("point_count"))).withProperties(
            circleColor(switchCase(eq(get("r"), 1), color(ORANGE), color(BLUE))),
            circleRadius(switchCase(has("s"), literal(9f), literal(8f))),
            // Hallazgo: borde grueso del color de su estado; foto común: borde blanco.
            circleStrokeWidth(switchCase(has("s"), literal(4f), literal(2f))),
            circleStrokeColor(match(get("s"), color(Color.WHITE), stop(Finding.OPEN, color(c.open)), stop(Finding.PROGRESS, color(c.progress)),
                stop(Finding.CLOSED, color(c.closed))))))
        // La foto escogida: más grande, con un halo, encima de todo; y el sitio que se buscó (abscisa o dirección).
        style.addSource(GeoJsonSource(PICKED))
        style.addLayer(CircleLayer("$PICKED-halo", PICKED).withProperties(circleColor(c.picked), circleOpacity(0.28f), circleRadius(24f)))
        style.addLayer(CircleLayer(PICKED, PICKED).withProperties(circleColor(c.picked), circleRadius(13f), circleStrokeWidth(4f), circleStrokeColor(Color.WHITE)))
        style.addSource(GeoJsonSource(FOUND))
        style.addLayer(CircleLayer(FOUND, FOUND).withProperties(circleColor(Color.WHITE), circleRadius(8f), circleStrokeWidth(5f), circleStrokeColor(c.picked)))
    }

    private const val EMPTY = "{\"type\":\"FeatureCollection\",\"features\":[]}"
    private fun point(lat: Double, lon: Double) = "{\"type\":\"Point\",\"coordinates\":[$lon,$lat]}"

    fun source(style: Style, id: String = SRC): GeoJsonSource? = liveSource(style, id)

    /** Pone el eje: su línea y sus rótulos ya armados ([MapAxisJson]); nulo lo quita. */
    fun showAxis(style: Style, json: Pair<String, String>?) {
        source(style, AXIS)?.setGeoJson(json?.first ?: EMPTY)
        source(style, AXIS_LABELS)?.setGeoJson(json?.second ?: EMPTY)
    }

    /** Marca la foto escogida (nulo: ninguna). */
    fun showPicked(style: Style, p: Pin?) { source(style, PICKED)?.setGeoJson(p?.let { point(it.lat, it.lon) } ?: EMPTY) }

    /** Marca el sitio buscado (nulo: ninguno). */
    fun showFound(style: Style, at: LatLng?) { source(style, FOUND)?.setGeoJson(at?.let { point(it.latitude, it.longitude) } ?: EMPTY) }

    fun show(style: Style, pins: List<Pin>) { source(style)?.setGeoJson(MapPins.geoJson(pins)) }

    /** Pone el punto de mi ubicación; nulo lo quita (p. ej. para la imagen del informe). */
    fun showMe(style: Style, me: LatLng?) {
        source(style, ME)?.setGeoJson(me?.let { "{\"type\":\"Point\",\"coordinates\":[${it.longitude},${it.latitude}]}" }
            ?: "{\"type\":\"FeatureCollection\",\"features\":[]}")
    }

    /** Muestra todos los puntos (uno solo: de cerca; ninguno: [me], mi ubicación, o si no se sabe, Colombia). [pad] en píxeles. */
    fun fit(map: MapLibreMap, pins: List<Pin>, pad: Int, me: LatLng? = null, top: Int = pad, bottom: Int = pad) {
        val b = MapPins.bounds(pins)
        map.moveCamera(when {
            b == null && me != null -> CameraUpdateFactory.newLatLngZoom(me, 15.0)
            b == null -> CameraUpdateFactory.newLatLngZoom(LatLng(4.6, -74.1), 4.5)
            b[0] == b[2] && b[1] == b[3] -> CameraUpdateFactory.newLatLngZoom(LatLng(b[0], b[1]), 16.0)
            else -> CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(b[2], b[3], b[0], b[1]), pad, top, pad, bottom)
        })
    }
}
