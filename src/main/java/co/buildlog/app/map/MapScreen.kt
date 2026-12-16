package co.buildlog.app.map

import co.buildlog.app.*
import co.buildlog.app.camera.CamShot
import co.buildlog.app.photos.*
import co.buildlog.app.ui.*
import co.buildlog.app.map.offline.Background
import android.content.Context
import android.graphics.RectF
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.tile.TileOperation
import org.maplibre.geojson.Point
import android.location.Geocoder
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalFocusManager
import co.buildlog.app.sketch.ProjectAxis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Modo Mapa: dónde se tomó cada foto con GPS (de los informes y de DCIM/BuildLog), agrupadas cuando están cerca, y dónde estoy
 * (punto azul; «Mi ubicación» centra el mapa ahí). Tocar un grupo acerca el mapa; tocar un punto muestra la foto, su proyecto y su
 * informe. «Agregar al informe» pone lo que se ve (con los puntos y el crédito del fondo) como una foto del informe que se elija.
 * Con [reportId] (desde un informe, «+ Agregar › Mapa») muestra las fotos de ese informe (o todas) y agrega la imagen a él.
 * El fondo se descarga de OpenFreeMap solo mientras esta pantalla está abierta; si no carga, se dice por qué y se ven los puntos
 * sobre un fondo liso. Con zonas descargadas («⋮ › Mapas sin internet»), dentro de ellas el fondo sale del teléfono, con o sin
 * internet ([MapLayers.style]); al detenerse el mapa se vuelve a elegir el fondo según dónde se mira.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(vm: MainVm, reportId: Long = 0L) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    // Solo las fotos de los informes (etapa 3: no todos los elementos de todos los informes).
    val loadedItems = co.buildlog.app.ui.rememberDb { photoItems() }
    val items = loadedItems ?: emptyList()
    // El estado al día de cada hallazgo (el borde rojo, ámbar o verde del punto).
    val findingRows = co.buildlog.app.ui.rememberDb { findingRows() }
    val findings = remember(findingRows) { MapPins.findingStatus(findingRows ?: emptyList()) }
    val reports = vm.reports.collectAsStateCompat()
    val groups = vm.groups.collectAsStateCompat()
    val fromReport = reportId != 0L
    val here: Screen = if (fromReport) Screen.ReportMap(reportId) else Screen.Map
    // Se vuelve a leer al agregar una foto de DCIM a un informe (así no sale dos veces).
    var dcimTick by remember { mutableIntStateOf(0) }
    val dcim by produceState<List<ShotE>?>(null, dcimTick) { value = PhotoLibrary.forMap(ctx) }
    // Nulo hasta que llegan las dos cosas: las fotos de DCIM/BuildLog y las de los informes (de eso dependen el encuadre y los avisos).
    val shots = if (loadedItems == null) null else dcim
    val dropbox = remember(groups) { groups.mapNotNull { g -> Projects.projectOf(ctx, g.id)?.let { g.id to it } }.toMap() }
    val pins = remember(items, reports, groups, shots, dropbox, findings) { MapPins.pins(items, reports, groups, shots ?: emptyList(), dropbox, findings) }
    // Lo que se ve: proyecto, «Hallazgos», fecha y componente (se suman). Al abrir, el proyecto actual (si tiene fotos con GPS).
    var project by rememberSaveable { mutableStateOf("") }
    var onlyFindings by rememberSaveable { mutableStateOf(false) }
    var dateName by rememberSaveable { mutableStateOf(MapFilter.Date.ALL.name) }
    var component by rememberSaveable { mutableStateOf("") }
    var autoProject by rememberSaveable { mutableStateOf(!fromReport && vm.mapFocus == null) }
    val filter = MapFilter(project, onlyFindings, MapFilter.Date.valueOf(dateName), component)
    fun setFilter(f: MapFilter) { project = f.project; onlyFindings = f.findings; dateName = f.date.name; component = f.component }
    // Desde un informe: sus fotos o, si se elige, todas.
    var onlyReport by rememberSaveable { mutableStateOf(true) }
    val mine = remember(pins, reportId) { MapPins.ofReport(pins, reportId) }
    val shown = remember(pins, filter, onlyReport, mine) { if (fromReport && onlyReport) mine else filter.apply(pins) }
    val shownNow = rememberUpdatedState(shown)
    val names = remember(pins) { MapPins.projects(pins) }
    // Contados de una vez: con cientos de proyectos, contar botón por botón congelaba el mapa (ANR en gama baja).
    val counts = remember(pins) { MapPins.counts(pins) }
    var picked by remember { mutableStateOf<List<Pin>>(emptyList()) }
    var viewing by remember { mutableStateOf<Pin?>(null) }
    // La foto escogida (su tarjeta sale abajo), lo que se buscó y el sitio encontrado (abscisa o dirección).
    var selKey by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = remember(shown, selKey) { selKey?.let { k -> shown.firstOrNull { it.key == k } } }
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Pin>>(emptyList()) }
    var foundAt by remember { mutableStateOf<LatLng?>(null) }
    var searching by remember { mutableStateOf(false) }
    var toReport by remember { mutableStateOf<Pin?>(null) }
    var layersOpen by remember { mutableStateOf(false) }
    var filtersOpen by remember { mutableStateOf(false) }
    // El eje del proyecto escogido (de sus planos emitidos), leído fuera del hilo de la pantalla.
    var showAxis by rememberSaveable { mutableStateOf(true) }
    var offlineOnly by rememberSaveable { mutableStateOf(false) }
    val axisGid = when {
        fromReport && onlyReport -> reports.firstOrNull { it.id == reportId }?.groupId ?: 0L
        project.isNotEmpty() -> groups.firstOrNull { DcimNames.key(it.name) == DcimNames.key(project) }?.id ?: 0L
        else -> vm.currentProject
    }
    var axes by remember { mutableStateOf<List<ProjectAxis.Axis>>(emptyList()) }
    LaunchedEffect(axisGid, groups.size) {
        axes = emptyList()
        if (axisGid != 0L) axes = withContext(Dispatchers.IO) { runCatching { ProjectAxis.load(ctx, axisGid, groups, land = false) }.getOrDefault(emptyList()) }
    }
    // Los colores del mapa salen del tema (claro u oscuro).
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val colors = MapLayers.Colors(StatusColors.of(Tone.RED, dark).first.toArgb(), StatusColors.of(Tone.AMBER, dark).first.toArgb(),
        StatusColors.of(Tone.GREEN, dark).first.toArgb(), scheme.tertiary.toArgb(), scheme.primary.toArgb())
    val colorsNow = rememberUpdatedState(colors)
    // Al venir de buscar o de la lista: no volver a encuadrar todos los puntos encima de lo que se acaba de escoger.
    val noFit = remember { booleanArrayOf(false) }
    // «Ver en el mapa» desde una foto (etapa 2): el mapa abre ahí en vez de encuadrar todos los puntos.
    var focus by remember { mutableStateOf(vm.mapFocus.also { vm.mapFocus = null }) }

    val density = LocalDensity.current.density
    // En horizontal los filtros y la barra de arriba, uno encima del otro, dejaban el mapa en una franja (etapa 3): ahí los filtros
    // van encima del mapa.
    val wide = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    // Si el mapa no arranca en este teléfono, se dice por qué en vez de cerrar la app.
    val made = remember {
        runCatching {
            MapLibre.getInstance(ctx)
            MapView(ctx, MapLibreMapOptions.createFromAttributes(ctx).textureMode(true)).apply { onCreate(null) }
        }
    }
    val mapView = made.getOrNull()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var online by remember { mutableStateOf(hasInternet(ctx)) }
    // Por qué no se ve el fondo de internet (nulo: se ve o está cargando).
    var problem by remember { mutableStateOf(if (online) null else NO_NET) }
    var tilesBad by remember { mutableStateOf(false) }
    var loads by remember { mutableIntStateOf(0) }
    // El fondo puesto (internet, zonas descargadas o liso) y si las zonas fallaron en esta visita (entonces no se vuelven a usar).
    var bg by remember { mutableStateOf<Background?>(null) }
    var zonesBad by remember { mutableStateOf(false) }
    // El fondo se vuelve a elegir al detenerse el mapa solo después del primer encuadre (antes la cámara está en 0,0).
    val placed = remember { booleanArrayOf(false) }
    fun choose(net: Boolean, at: LatLng?, zoom: Double?) =
        if (zonesBad) (if (net && !offlineOnly) Background.ONLINE else Background.PLAIN) else MapLayers.background(ctx, net && !offlineOnly, at, zoom)
    /** Pone el fondo que toca para [at]/[zoom] (dónde se mira; nulos: donde esté la cámara). */
    fun load(m: MapLibreMap, net: Boolean, at: LatLng? = m.cameraPosition.target, zoom: Double? = m.cameraPosition.zoom) {
        style = null; tilesBad = false; loads++
        val b = choose(net, at, zoom)
        bg = b
        m.setStyle(MapLayers.builder(ctx, b)) { st ->
            MapLayers.add(st, labels = true, colorsNow.value); style = st
        }
    }
    /** El fondo de internet no cargó: se sigue con las zonas descargadas o el fondo liso, y se dice por qué. */
    fun fallBack(why: String) {
        if (!online) return
        online = false; problem = why
        map?.let { load(it, false) }
    }
    fun retry() {
        online = hasInternet(ctx); problem = if (online) null else NO_NET
        map?.let { load(it, online) }
    }
    // Un fondo que no termina de cargar (internet muy lento, servidor que no responde) no deja ver los puntos: se espera 20 s.
    LaunchedEffect(loads) {
        if (!online || loads == 0 || bg != Background.ONLINE) return@LaunchedEffect
        delay(20_000)
        if (style == null) fallBack("El mapa de fondo no cargó en 20 segundos (internet lento o el servidor no responde).")
    }
    LaunchedEffect(mapView) {
        val mv = mapView ?: return@LaunchedEffect
        mv.addOnDidFailLoadingMapListener { msg ->
            val m0 = msg?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            if (bg == Background.ZONES) {
                // El mapa descargado no abrió (archivo dañado o recursos que faltan): se sigue sin él en esta visita.
                zonesBad = true
                problem = "No se pudo abrir el mapa descargado$m0. Revísalo en ⋮ › Mapas sin internet."
                map?.let { load(it, online) }
            } else fallBack("No se pudo cargar el mapa de fondo$m0.")
        }
        // Las partes del fondo que no bajan (sin señal, bloqueadas): se avisa mientras no haya llegado ninguna.
        var tileOk = false
        mv.addOnTileActionListener { op, _, _, _, _, _, _ ->
            if (op == TileOperation.LoadFromNetwork || op == TileOperation.LoadFromCache) { if (!tileOk) { tileOk = true; mv.post { tilesBad = false } } }
            else if (op == TileOperation.Error && !tileOk) mv.post { if (online && bg == Background.ONLINE) tilesBad = true }
        }
        mv.getMapAsync { m ->
            map = m
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            // Al detenerse el mapa: si ahora se mira dentro (o fuera) de una zona descargada, se cambia el fondo.
            m.addOnCameraIdleListener {
                if (style == null || !placed[0]) return@addOnCameraIdleListener
                val cp = m.cameraPosition
                if (choose(online, cp.target, cp.zoom) != bg) load(m, online, cp.target, cp.zoom)
            }
            m.addOnMapClickListener { ll ->
                val st = m.style ?: return@addOnMapClickListener false
                val pt = m.projection.toScreenLocation(ll)
                val r = 24 * density
                val fs = m.queryRenderedFeatures(RectF(pt.x - r, pt.y - r, pt.x + r, pt.y + r), MapLayers.GROUPS, MapLayers.POINTS)
                if (fs.isEmpty()) { selKey = null; return@addOnMapClickListener false }
                val list = shownNow.value
                fun pin(f: org.maplibre.geojson.Feature) = f.getNumberProperty("n")?.toInt()?.let { list.getOrNull(it) }
                val cluster = fs.firstOrNull { it.hasProperty("point_count") }
                val src = MapLayers.source(st)
                if (cluster != null && src != null) {
                    val z = src.getClusterExpansionZoom(cluster)
                    val p = cluster.geometry() as? Point
                    // Fotos del mismo sitio no se separan al acercar: se muestran en lista.
                    if (p != null && z <= 15) m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.latitude(), p.longitude()), z.toDouble()))
                    else picked = src.getClusterLeaves(cluster, cluster.getNumberProperty("point_count")?.toLong() ?: 100L, 0).features().orEmpty().mapNotNull { pin(it) }
                } else {
                    val ps = fs.mapNotNull { pin(it) }.distinct()
                    if (ps.size == 1) selKey = ps[0].key else picked = ps
                }
                true
            }
            // Al abrir, el fondo se elige por el centro de las fotos que se van a mostrar, antes de encuadrarlas.
            val b = MapPins.bounds(shownNow.value)
            load(m, online, b?.let { LatLng((it[0] + it[2]) / 2, (it[1] + it[3]) / 2) }, null)
        }
    }
    DisposableEffect(owner, mapView) {
        val mv = mapView ?: return@DisposableEffect onDispose {}
        var at = Lifecycle.Event.ON_CREATE
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mv.onStart()
                Lifecycle.Event.ON_RESUME -> mv.onResume()
                Lifecycle.Event.ON_PAUSE -> mv.onPause()
                Lifecycle.Event.ON_STOP -> mv.onStop()
                else -> {}
            }
            at = e
        }
        owner.lifecycle.addObserver(obs)
        onDispose {
            owner.lifecycle.removeObserver(obs)
            if (at == Lifecycle.Event.ON_RESUME) mv.onPause()
            if (at == Lifecycle.Event.ON_RESUME || at == Lifecycle.Event.ON_START || at == Lifecycle.Event.ON_PAUSE) mv.onStop()
            mv.onDestroy()
        }
    }

    // ---------- mi ubicación ----------
    var hasLoc by remember { mutableStateOf(Geo.hasPermission(ctx)) }
    var me by remember { mutableStateOf<Location?>(null) }
    val meLl = me?.let { LatLng(it.latitude, it.longitude) }
    // Se tocó «Mi ubicación» sin tenerla aún: el mapa va ahí cuando llegue.
    var findMe by remember { mutableStateOf(false) }
    // El permiso lo pidió el botón (si lo niegan, se explica dónde darlo).
    var askedByButton by remember { mutableStateOf(false) }
    var autoAsked by rememberSaveable { mutableStateOf(false) }
    var locTry by remember { mutableIntStateOf(0) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.locationAsked = true
        hasLoc = Geo.hasPermission(ctx)
        if (askedByButton) {
            if (hasLoc) findMe = true
            else vm.message = "Sin el permiso de ubicación el mapa no puede mostrar dónde estás. Se da en los Ajustes del teléfono › Aplicaciones › BuildLog › Permisos."
        }
        askedByButton = false
    }
    val locPerms = arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)
    LaunchedEffect(Unit) { if (!hasLoc && !autoAsked) { autoAsked = true; perms.launch(locPerms) } }
    // GPS y red cada 2 s, solo mientras la app está a la vista (como en la cámara).
    LaunchedEffect(hasLoc, locTry) {
        if (hasLoc) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { Geo.updates(ctx).collect { me = Geo.better(me, it) } }
    }
    // Mientras se toma la imagen para el informe, el punto azul no sale.
    var taking by remember { mutableStateOf(false) }
    LaunchedEffect(style, meLl, taking) { style?.let { MapLayers.showMe(it, if (taking) null else meLl) } }
    fun myPlace() {
        val l = meLl
        when {
            !hasLoc -> { askedByButton = true; perms.launch(locPerms) }
            l != null -> map?.let { m -> m.animateCamera(CameraUpdateFactory.newLatLngZoom(l, maxOf(m.cameraPosition.zoom, 16.0))) }
            !locationOn(ctx) -> vm.message = "La ubicación del teléfono está apagada. Actívala (en los ajustes rápidos, arriba) y toca otra vez «Mi ubicación»."
            else -> { findMe = true; locTry++; co.buildlog.app.ui.Tips.hint(ctx, { vm.message = it }, "Buscando dónde estás… (al aire libre el GPS tarda menos)") }
        }
    }

    // Puntos al mapa; se encuadran todos al abrir, al terminar de leer DCIM/BuildLog y al cambiar de proyecto. Sin puntos, mi ubicación.
    var fitted by remember { mutableStateOf<String?>(null) }
    var centered by remember { mutableStateOf(false) }
    LaunchedEffect(style, shown) {
        val st = style ?: return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        MapLayers.show(st, shown)
        val k = project + "|" + onlyReport + "|" + (shots != null) + "|" + onlyFindings + "|" + dateName + "|" + component
        val skip = noFit[0]
        noFit[0] = false // pase lo que pase, solo vale para este encuadre
        if (fitted != k && skip) fitted = k
        // Un filtro que deja sin fotos no mueve el mapa (no lleva a Colombia ni a mi ubicación).
        else if (fitted != k && shown.isEmpty() && pins.isNotEmpty()) fitted = k
        else if (fitted != k) {
            fitted = k
            val at = meLl
            if (shown.isEmpty() && at != null) centered = true
            val f = focus
            // Con la foto pedida: ahí, hasta que terminen de llegar las de DCIM/BuildLog (después, como siempre).
            if (f != null) { centered = true; if (shots != null) focus = null
                mapView?.post { placed[0] = true; m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(f.first, f.second), 17.0)) } }
            // Arriba, más margen: ahí van el buscar y los chips encima del mapa.
            else mapView?.post { placed[0] = true
                MapLayers.fit(m, shown, (48 * density).toInt(), at, top = (132 * density).toInt(), bottom = (48 * density).toInt()) }
        }
    }
    // La ubicación llegó después: si no hay fotos que mostrar (o se pidió con el botón), el mapa va ahí.
    LaunchedEffect(meLl != null, style, findMe) {
        val m = map ?: return@LaunchedEffect
        val l = meLl ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        if (findMe) { findMe = false; centered = true; m.animateCamera(CameraUpdateFactory.newLatLngZoom(l, maxOf(m.cameraPosition.zoom, 16.0))) }
        else if (!centered && shots != null && shown.isEmpty()) { centered = true; m.animateCamera(CameraUpdateFactory.newLatLngZoom(l, 15.0)) }
    }

    // Al abrir, el proyecto actual (cuando ya llegaron las fotos y los proyectos): si no tiene fotos con GPS, se ven todas.
    LaunchedEffect(shots != null, groups.isNotEmpty()) {
        if (!autoProject || shots == null || groups.isEmpty()) return@LaunchedEffect
        autoProject = false
        val cur = groups.firstOrNull { it.id == vm.currentProject }?.name ?: return@LaunchedEffect
        if (MapPins.count(counts, cur) > 0) project = cur
    }
    // La foto escogida, el eje y el sitio buscado, encima del fondo (cada vez que el fondo se vuelve a poner).
    // Mientras se toma la imagen para el informe, ni la foto escogida ni lo buscado salen (como el punto azul); el eje sí.
    LaunchedEffect(style, selected, taking) { style?.let { MapLayers.showPicked(it, if (taking) null else selected) } }
    LaunchedEffect(style, axes, showAxis) {
        val st = style ?: return@LaunchedEffect
        val on = if (showAxis) axes else emptyList()
        // El GeoJSON del eje se arma fuera del hilo de la pantalla (miles de puntos en gama baja).
        val json = withContext(Dispatchers.Default) { if (on.isEmpty()) null else MapAxisJson.lines(on) to MapAxisJson.labels(on) }
        MapLayers.showAxis(st, json)
    }
    // El texto de cada foto, normalizado una vez (no en cada búsqueda).
    val searchIndex by produceState<List<String>?>(null, pins) { value = withContext(Dispatchers.Default) { MapSearch.foldAll(pins) } }
    LaunchedEffect(style, foundAt, taking) { style?.let { MapLayers.showFound(it, if (taking) null else foundAt) } }

    // ---------- escoger una foto, buscar, mandarla al informe ----------
    /** Escoge [p]: su tarjeta sale abajo y el mapa va ahí (si un filtro la escondía, se quita). */
    fun choose(p: Pin) {
        picked = emptyList(); results = emptyList()
        if (shown.none { it.key == p.key }) { noFit[0] = true; setFilter(MapFilter.NONE); onlyReport = false }
        selKey = p.key
        map?.let { m -> m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), maxOf(m.cameraPosition.zoom, 17.0))) }
    }
    fun goTo(at: LatLng) { map?.let { m -> m.animateCamera(CameraUpdateFactory.newLatLngZoom(at, maxOf(m.cameraPosition.zoom, 17.0))) } }
    val focusManager = LocalFocusManager.current
    fun search() {
        if (searching) return
        val q = query.trim()
        focusManager.clearFocus()
        searching = true
        scope.launch {
            try {
                // Buscar entre miles de fotos va fuera del hilo de la pantalla.
                val idx = searchIndex?.takeIf { it.size == pins.size }
                when (val r = withContext(Dispatchers.Default) { MapSearch.search(q, pins, axes, idx) }) {
                    is MapSearch.Result.OnAxis -> { foundAt = LatLng(r.lat, r.lon); goTo(foundAt!!); vm.message = "${r.label} · ${r.axis.name}" }
                    is MapSearch.Result.Photos -> { foundAt = null; if (r.pins.size == 1) choose(r.pins[0]) else results = r.pins }
                    is MapSearch.Result.Nada -> when {
                        r.empty -> vm.message = "Escribe una abscisa (K12+340), una dirección o parte de lo que dice una foto"
                        r.abscisa -> vm.message = "No encontré la abscisa ${MapSearch.abscisa(q)?.let { co.buildlog.app.sketch.Geom.abscisa(it) } ?: q}: ni en el eje del proyecto ni en las fotos (a 50 m o menos)"
                        // Una dirección: con el buscador del propio teléfono, solo con internet.
                        !hasInternet(ctx) -> vm.message = "Sin señal: busca por abscisa o por el texto de las fotos"
                        !Geocoder.isPresent() -> vm.message = "Este teléfono no tiene buscador de direcciones: busca por abscisa o por el texto de las fotos"
                        else -> {
                            @Suppress("DEPRECATION")
                            val res = withContext(Dispatchers.IO) { runCatching { Geocoder(ctx, Locale("es", "CO")).getFromLocationName(q, 1)?.firstOrNull() } }
                            val hit = res.getOrNull()
                            when {
                                res.isFailure -> vm.message = "No se pudo buscar la dirección: revisa la señal"
                                hit == null -> vm.message = "No encontré «$q» entre las fotos ni como dirección"
                                else -> { foundAt = LatLng(hit.latitude, hit.longitude); goTo(foundAt!!) }
                            }
                        }
                    }
                }
            } finally { searching = false }
        }
    }
    fun openPhoto(p: Pin) { if (p.itemId != 0L) vm.go(Screen.Edit(p.itemId)) else viewing = p }
    fun sendTo(p: Pin, r: ReportE) {
        val s = shots?.firstOrNull { it.uri == p.uri } ?: run { vm.message = "No encontré esa foto en el teléfono"; return }
        vm.viewModelScope.launch {
            val n = PhotoLibrary.attach(ctx, r.id, listOf(DcimNames.Photo(s.uri, s.name, s.folder, s.takenAt, true, null, s)), vm::importShot)
            if (n > 0) { vm.message = "La foto entró al informe «${r.title}»"; selKey = null; dcimTick++ } else vm.message = "No se pudo agregar la foto al informe"
        }
    }
    /** «Al informe»: el único informe abierto del proyecto de la foto; con varios se pregunta; con ninguno se avisa. */
    fun atReport(p: Pin) {
        if (p.reportId != 0L) { vm.message = "Ya está en «${p.report}»"; return }
        if (p.groupId == 0L) { vm.message = "Esta foto no es de ningún proyecto de BuildLog: no hay un informe donde ponerla"; return }
        val open = OpenReports.of(reports, p.groupId)
        val one = OpenReports.direct(open)
        when {
            one != null -> sendTo(p, one)
            open.isEmpty() -> vm.message = "El proyecto «${p.project}» no tiene informes abiertos. Crea uno nuevo con el botón Informe de abajo."
            else -> toReport = p
        }
    }

    // ---------- agregar la vista a un informe ----------
    var choosing by remember { mutableStateOf(false) }
    fun addTo(r: ReportE) {
        val mv = mapView ?: return
        val m = map ?: return
        val st = style
        if (st == null) { vm.message = "Espera a que cargue el mapa"; return }
        if (r.closed) { vm.message = "El informe «${r.title}» está cerrado: reábrelo desde su menú para agregarle cosas"; return }
        if (taking) return
        taking = true
        scope.launch {
            try {
                MapLayers.showMe(st, null); MapLayers.showPicked(st, null); MapLayers.showFound(st, null)
                val b = MapImage.take(mv, m)
                val f = b?.let { MapImage.save(ctx, it) }
                if (f == null) { vm.message = "No se pudo tomar la imagen del mapa"; return@launch }
                // El informe la recibe como cualquier foto (aunque se salga del mapa mientras tanto).
                vm.viewModelScope.launch {
                    val id = vm.importShot(r.id, Uri.fromFile(f), CamShot(title = MapPins.IMAGE_TITLE))
                    f.delete()
                    if (id == null) vm.message = "No se pudo agregar el mapa al informe"
                    else {
                        vm.message = "Se agregó el mapa al informe «${r.title}»"
                        if (vm.screen == here) { if (fromReport) vm.back() else vm.go(Screen.Report(r.id)) }
                    }
                }
            } finally { taking = false }
        }
    }
    fun addPressed() {
        when {
            style == null -> vm.message = "Espera a que cargue el mapa"
            !fromReport -> choosing = true
            else -> reports.firstOrNull { it.id == reportId }?.let { addTo(it) } ?: run { vm.message = "El informe ya no existe" }
        }
    }

    var menu by remember { mutableStateOf(false) }
    Scaffold { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (mapView == null) Text("El mapa no se pudo abrir en este teléfono: " + (made.exceptionOrNull()?.let { it.message ?: it.toString() } ?: ""),
                Modifier.align(Alignment.Center).padding(24.dp))
            else AndroidView({ mapView }, Modifier.fillMaxSize())
            if (shots != null && shown.isEmpty() && mapView != null) Text(
                when {
                    pins.isNotEmpty() && !(fromReport && onlyReport) -> "No hay fotos con estos filtros. Toca «Todos» para verlas todas."
                    fromReport && onlyReport -> "Las fotos de este informe no tienen GPS."
                    else -> "Aún no hay fotos con GPS. Las de la cámara de BuildLog guardan dónde se tomaron si la ubicación está activa (Configuración › Cámara y marca)."
                } + (if (meLl != null) " El punto azul es donde estás." else ""),
                Modifier.align(Alignment.Center).padding(24.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)).padding(12.dp),
                style = MaterialTheme.typography.bodyMedium)
            if (shots == null || taking || searching) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.BottomCenter))
            if (mapView != null) {
                // Arriba: buscar, chips y el aviso del fondo.
                Column(Modifier.align(Alignment.TopStart).widthIn(max = 520.dp).fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MapSearchBar(query, { query = it; if (it.isEmpty()) foundAt = null }, { search() }, if (fromReport) ({ vm.back() }) else null, searching,
                        menu = {
                            Box {
                                MapMenuButton { menu = true }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem(text = { Text(if (fromReport) "Agregar a este informe" else "Agregar este mapa al informe") },
                                        onClick = { menu = false; if (!taking) addPressed() })
                                    DropdownMenuItem(text = { Text(if (filter.extras > 0) "Filtros (${filter.extras})" else "Filtros") }, onClick = { menu = false; filtersOpen = true })
                                    DropdownMenuItem(text = { Text("Mapas sin internet") }, onClick = { menu = false; vm.go(Screen.SettingsPart(SettingsPage.MAPS)) })
                                }
                            }
                        })
                    if (fromReport) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(onlyReport, { onlyReport = true }, { Text("Este informe (${mine.size})") })
                        FilterChip(!onlyReport, { onlyReport = false }, { Text("Todas las fotos (${pins.size})") })
                    } else {
                        val currentName = groups.firstOrNull { it.id == vm.currentProject }?.name ?: ""
                        val chips = remember(names, counts, currentName) { MapFilter.projectOrder(names, currentName).map { it to MapPins.count(counts, it) } }
                        val inProject = remember(pins, project) { MapPins.filter(pins, project) }
                        val nFindings = remember(inProject) { inProject.count { it.finding } }
                        MapChips(chips, filter, nFindings,
                            onProject = { n -> setFilter(filter.copy(project = if (project == n) "" else n)) },
                            onFindings = { setFilter(filter.copy(findings = !onlyFindings)) },
                            onToday = { setFilter(filter.copy(date = if (filter.date == MapFilter.Date.TODAY) MapFilter.Date.ALL else MapFilter.Date.TODAY)) },
                            onAll = { setFilter(MapFilter.NONE) })
                    }
                    val why = when {
                        // Sin internet, con zonas descargadas: se ve su mapa.
                        !online && bg == Background.ZONES -> "Sin internet: se ve el mapa de las zonas descargadas (fuera de ellas, solo los puntos)."
                        problem != null && !online && bg == Background.PLAIN && problem != NO_NET -> problem + " Se ven los puntos sobre un fondo liso."
                        problem != null -> problem
                        tilesBad -> "No se pudieron descargar las partes del mapa de fondo (revisa el internet). Los puntos se ven igual."
                        online && offlineOnly && bg == Background.PLAIN -> "Fondo sin internet: aquí no hay una zona descargada, se ven solo los puntos. Cámbialo en Capas."
                        else -> null
                    }
                    if (why != null) Surface(Modifier.padding(end = 56.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(why, Modifier.weight(1f).padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            TextButton(onClick = { retry() }, Modifier.heightIn(min = 48.dp)) { Text("Reintentar") }
                        }
                    }
                }
                // A la derecha: capas, acercar, alejar y mi ubicación (acercar y alejar con un dedo: pedido del usuario, 2026-12-13).
                Column(Modifier.align(Alignment.TopEnd).padding(top = 132.dp, end = 12.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MapSideButton("Capas", { layersOpen = true }) { LayersIcon() }
                    MapSideButton("Acercar", { map?.animateCamera(CameraUpdateFactory.zoomIn()) }) { ZoomIcon(true) }
                    MapSideButton("Alejar", { map?.animateCamera(CameraUpdateFactory.zoomOut()) }) { ZoomIcon(false) }
                    MapSideButton("Mi ubicación", { myPlace() }) { MeIcon() }
                }
                selected?.let { p ->
                    val item = remember(p, items) { items.firstOrNull { it.id == p.itemId } }
                    val station = remember(p, axes, axisGid) { p.station.ifBlank { if (p.groupId == axisGid) ProjectAxis.station(axes, p.lat, p.lon)?.label ?: "" else "" } }
                    MapPhotoCard(p, item, station, onOpen = { openPhoto(p) }, onSee = { openPhoto(p) }, onReport = { atReport(p) },
                        onSketch = { vm.sketchHere(p.lat, p.lon, p.title, shotId = shots?.firstOrNull { it.uri == p.uri }?.id ?: 0L, itemId = p.itemId) },
                        modifier = Modifier.align(Alignment.BottomStart).widthIn(max = 460.dp).padding(start = 12.dp, end = if (wide) 72.dp else 12.dp, bottom = 28.dp))
                }
                // Crédito del fondo: siempre a la vista, también sin internet (lo piden OpenStreetMap, OpenMapTiles y OpenFreeMap).
                Text(MapLayers.CREDIT, Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(Color.White.copy(alpha = 0.8f)).padding(horizontal = 4.dp), color = Color.Black, style = MaterialTheme.typography.labelSmall)
            }
        }
    }

    if (layersOpen) MapLayersSheet(offline = offlineOnly || !online, onOffline = { off ->
        offlineOnly = off
        if (!off && !online) retry() else map?.let { load(it, online) }
    }, axisOn = showAxis, onAxis = { showAxis = it }, hasAxis = axes.isNotEmpty(), onClose = { layersOpen = false })
    if (filtersOpen) MapFiltersDialog(filter, remember(pins) { MapFilter.components(pins) }, { setFilter(it) }, { filtersOpen = false })
    toReport?.let { p ->
        OpenReportDialog(OpenReports.of(reports, p.groupId), "la foto", onPick = { toReport = null; sendTo(p, it) }, onCancel = { toReport = null })
    }

    if (choosing) ModalBottomSheet(onDismissRequest = { choosing = false }) {
        val list = remember(reports, groups, project) { MapPins.reportChoices(reports, groups, project) }
        Text("¿A qué informe se agrega el mapa?", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
        Text("Entra como una foto, con lo que se ve ahora en el mapa.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall)
        if (list.isEmpty()) Text("No hay informes abiertos. Crea uno con el botón Informe de abajo.", Modifier.padding(16.dp))
        LazyColumn(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            items(list, key = { it.first.id }) { (r, g) ->
                ListItem(headlineContent = { Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text("Proyecto $g · ${Fmt.day(r.createdAt)}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.clickable { choosing = false; addTo(r) })
            }
        }
    }
    if (picked.isNotEmpty()) MapPinList("${picked.size} fotos aquí", picked, { p -> items.firstOrNull { it.id == p.itemId } }, { choose(it) }, { picked = emptyList() })
    if (results.isNotEmpty()) MapPinList(if (results.size >= MapSearch.MAX) "Las primeras ${results.size} fotos" else "${results.size} fotos encontradas", results,
        { p -> items.firstOrNull { it.id == p.itemId } }, { choose(it) }, { results = emptyList() })
    viewing?.let { p ->
        val s = shots?.firstOrNull { it.uri == p.uri }
        if (s == null) viewing = null
        else LinkedPhotoViewer(vm, DcimNames.Photo(s.uri, s.name, s.folder, s.takenAt, true, null, s),
            photoDetails(s, p.project, p.report, vm.settings), { viewing = null }, null,
            onMap = { lat, lon -> picked = emptyList(); map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), 18.0)) })
    }
}

private const val NO_NET = "Sin internet: se ven los puntos, sin el mapa de fondo. Para verlo sin internet, descarga la zona en ⋮ › Mapas sin internet."

/** Ícono de «Mi ubicación» (mira con punto), dibujado: la app no trae la librería grande de íconos. Lo usan el Mapa y el Esquema. */
@Composable
internal fun MeIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        val r = size.minDimension / 2
        val w = r * 0.16f
        drawCircle(color, r * 0.62f, center, style = Stroke(width = w))
        drawCircle(color, r * 0.26f, center)
        for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f))
            drawLine(color, center + Offset(dx, dy) * (r * 0.62f), center + Offset(dx, dy) * (r * 0.98f), w)
    }
}

/** «+» (acercar) o «−» (alejar), dibujado como [MeIcon]. */
@Composable
private fun ZoomIcon(zoomIn: Boolean) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(20.dp)) {
        val r = size.minDimension / 2
        val w = r * 0.2f
        drawLine(color, center - Offset(r * 0.8f, 0f), center + Offset(r * 0.8f, 0f), w)
        if (zoomIn) drawLine(color, center - Offset(0f, r * 0.8f), center + Offset(0f, r * 0.8f), w)
    }
}

/** La ubicación del teléfono está encendida (si está apagada, el GPS no da nada aunque haya permiso). */
private fun locationOn(c: Context): Boolean = c.getSystemService(LocationManager::class.java)?.let { LocationManagerCompat.isLocationEnabled(it) } ?: false
