package co.buildlog.app.sketch

import co.buildlog.app.*
import co.buildlog.app.sketch.landxml.LandObjects
import co.buildlog.app.ui.*
import android.graphics.Bitmap
import android.graphics.Paint
import android.location.Location
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

/** Fondo del dibujo sin mapa (papel claro: los colores de las capas son para fondo claro, como la imagen exportada). */
private val PAPER = Color(0xFFF7F6F0)

/**
 * Editor de un esquema (modo Esquema): arriba la frase de qué hacer ahora y sus botones; en el medio el dibujo (sobre papel
 * cuadriculado o sobre el mapa); abajo las herramientas con dibujo y palabra. Todo se guarda solo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SketchEditor(vm: MainVm, id: String) {
    val ctx = LocalContext.current
    val first = remember(id) { SketchStore.load(ctx, id) }
    if (first == null) {
        LaunchedEffect(Unit) { vm.message = "No se encontró el esquema"; vm.back() }
        return
    }
    val ed = remember(id) { Ed(first) }
    ed.dp = LocalDensity.current.density

    // Se guarda solo: un momento después de cada cambio, y al salir.
    // Sin espacio en el teléfono no se guarda, pero la app no se cierra: avisa una vez y lo vuelve a intentar con el siguiente cambio.
    var saved by remember { mutableStateOf(first) }
    var full by remember { mutableStateOf(false) }
    // El plano vacío que se creó solo para abrir un archivo y se canceló: se borra y no se vuelve a guardar (emulador 0.25.0).
    var discarded by remember { mutableStateOf(false) }
    LaunchedEffect(ed.sk) {
        val s = ed.sk
        if (s === saved || discarded) return@LaunchedEffect
        delay(400)
        if (withContext(Dispatchers.IO) { co.buildlog.app.NoSpace.attempt { SketchStore.save(ctx, s) } }) { saved = s; full = false }
        else if (!full) { full = true; vm.message = co.buildlog.app.NoSpace.MESSAGE }
    }
    DisposableEffect(Unit) { onDispose { if (!discarded && ed.sk !== saved && !co.buildlog.app.NoSpace.attempt { SketchStore.save(ctx, ed.sk) }) vm.message = co.buildlog.app.NoSpace.MESSAGE } }
    // Al abrirlo: su proyecto (por el nombre, si aún no lo tiene guardado), los datos del proyecto donde los del plano estén vacíos y
    // el número del plano («JP-003») si no tiene (iniciales de quien elabora y consecutivo del proyecto).
    LaunchedEffect(id) {
        val s0 = ed.sk
        val got = withContext(Dispatchers.IO) { runCatching {
            val groups = Db.open(ctx).dao().allGroups()
            val gid = SketchLinks.groupOf(s0, groups) ?: s0.groupId
            val g = groups.firstOrNull { it.id == gid }
            val n = if (s0.plan.number.isBlank()) SketchStore.nextNumber(ctx, s0.copy(groupId = gid)) else null
            Triple(gid, g, n)
        }.getOrNull() } ?: return@LaunchedEffect
        val (gid, g, n) = got
        val s = ed.sk
        // Emitido: la marquilla queda como se emitió (ver SketchLinks.followsProject); solo se liga al proyecto.
        val follow = SketchLinks.followsProject(s)
        val p = if (!follow) s.plan
            else s.plan.withInfo(g?.projectInfo() ?: ProjectInfo()).let { if (n != null && it.number.isBlank()) it.copy(number = n) else it }
        // Ligado a un proyecto que se renombró: la marquilla dice el nombre de hoy.
        val name = if (follow && g != null && s.groupId == g.id) Limits.cut(g.name, Limits.FOLDER) else s.project
        val next = s.copy(groupId = gid, plan = p, project = name)
        if (next != s) ed.quiet(next)
    }

    // Etapa 7: el estado de la pantalla (ventanas, sección abierta) y los comandos que piden puntos van en EdUi (SketchRibbon.kt).
    val ui = remember(id) { EdUi(ed) }
    val opts = SketchPrefs.opts(ctx)
    LaunchedEffect(opts.osnap, opts.ortho, opts.polar, opts.snaps, opts.aim) {
        ed.osnap = opts.osnap; ed.ortho = opts.ortho; ed.polar = opts.polar; ed.snaps = Snap.of(opts.snaps); ed.aim = opts.aim
        ed.solid3d = opts.blocks3d
    }
    // Las medidas de fábrica de la biblioteca (Inicio › Bloques) para los elementos nuevos.
    LaunchedEffect(id) { ed.library = { k -> SketchPrefs.blockDefault(ctx, k) } }

    // Ubicación (solo con el mapa): el punto azul, «Mi ubicación» y «Donde estoy».
    var me by remember { mutableStateOf<Location?>(null) }
    var granted by remember { mutableStateOf(Geo.hasPermission(ctx)) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.locationAsked = true; granted = Geo.hasPermission(ctx)
    }
    fun askLocation() = perms.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
    LaunchedEffect(ed.showMap, granted) {
        if (ed.showMap && granted) Geo.updates(ctx).collect { me = Geo.better(me, it) }
    }
    var online by remember { mutableStateOf(hasInternet(ctx)) }
    // «Mi ubicación» sin ubicación todavía: el mapa va ahí cuando llegue (lo pidió el botón; el mapa no se mueve solo).
    var findMe by remember { mutableStateOf(false) }
    LaunchedEffect(me, findMe) {
        val m = me ?: return@LaunchedEffect
        if (findMe) { findMe = false; ed.port.goTo(m.latitude, m.longitude) }
    }
    fun goMe() {
        val m = me
        when {
            !granted -> { findMe = true; askLocation() }
            m != null -> ed.port.goTo(m.latitude, m.longitude)
            else -> { findMe = true; Tips.hint(ctx, { vm.message = it }, "Buscando dónde estás…") }
        }
    }
    LaunchedEffect(id) { if (vm.sketchAtMe) { vm.sketchAtMe = false; goMe() } }
    val site = rememberSitePhotos(vm, ui.goOpen || ui.sitePhotos)

    // Plano recibido (DXF o DWG) de fondo (tarea 1.9).
    val plan = rememberPlan(ed)
    SideEffect { plan.gray = opts.planGray }
    // Imán a las líneas del plano de fondo (0.19.0): las de las capas que se ven, del plano o de su recorte.
    val planLines = plan.lines
    // 0.23: con candado y congelar (Capas del plano), la clave es todo el plano de fondo: congelar quita la capa al momento.
    val planVis = remember(plan.drawing, ed.sk.base) {
        val dd = plan.drawing; val b = ed.sk.base
        if (dd == null || b == null) null else BooleanArray(dd.layers.size) { b.visible(dd.layers[it].name, dd.layers[it].visible) }
    }
    // El imán solo pega en las capas que se ven y no tienen candado.
    val planSnapVis = remember(plan.drawing, ed.sk.base) {
        val dd = plan.drawing; val b = ed.sk.base
        if (dd == null || b == null) null else BooleanArray(dd.layers.size) { b.snaps(dd.layers[it].name, dd.layers[it].visible) }
    }
    SideEffect {
        val b = ed.sk.base
        ed.planSnap = if (planLines == null || b == null || planSnapVis == null || !opts.planSnap) null else { w, r, g ->
            val f = b.fit
            val p = f.inverse(w)
            planLines.near(p.x, p.y, r / f.scale, planSnapVis, { a, c -> g.poly(listOf(f.map(a), f.map(c))) })
        }
    }
    // Para la tarjeta de Planos (0.23): cuántas cosas del plano recibido no se ven, al leerlo.
    LaunchedEffect(plan.drawing) {
        val d = plan.drawing ?: return@LaunchedEffect
        withContext(Dispatchers.Default) { PlanCards.setMissing(ctx, id, co.buildlog.app.sketch.dxfin.PlanMissing.of(d.info).total) }
    }
    // La etiqueta «N no se ven» de la pestaña Planos del proyecto abre el plano con esa hoja (una vez).
    LaunchedEffect(id, plan.drawing) {
        val d = plan.drawing ?: return@LaunchedEffect
        if (vm.planMissingFor != id) return@LaunchedEffect
        vm.planMissingFor = null
        if (!co.buildlog.app.sketch.dxfin.PlanMissing.of(d.info).isEmpty) plan.missingSheet = true
    }
    // La vista de la tarjeta de Planos (0.23): al salir, lo que se veía (el plano recibido y lo dibujado), fuera del hilo de la pantalla.
    val visNow by rememberUpdatedState(planVis)
    DisposableEffect(id) {
        onDispose {
            val b = ed.sk.base; val l = plan.lines; val v = visNow
            if (b != null && l != null && v != null) {
                // [Ed.seen]: el mapa ya se fue (Compose lo suelta primero) y dejó la vista sin mapa, lejos del plano.
                val prims = ed.prims(); val view = ed.seen; val w = ed.size.width.toFloat(); val h = ed.size.height.toFloat(); val dp = ed.dp
                val app = ctx.applicationContext
                vm.viewModelScope.launch(Dispatchers.Default) {
                    PlanCards.renderView(l, b.fit, v, prims, view, w, h, dp)?.let { PlanCards.saveThumb(app, id, it) }
                }
            }
        }
    }
    val scope = rememberCoroutineScope()
    fun twoPoints() = startTwoPoints(ed, plan) { vm.message = it }
    fun openPlan(uri: android.net.Uri, fresh: Boolean = false) {
        // El plano pone el esquema sobre el mapa (como «Sobre el mapa»: sin imán).
        if (!ed.sk.geo) { online = hasInternet(ctx); ed.snap = false }
        // [fresh]: el plano se creó solo para este archivo (Planos › Abrir archivo, «Abrir con…»). Si se cancela la lectura y sigue
        // vacío, se borra y se vuelve atrás: antes quedaba un «Borrador» vacío en la lista por cada «Cancelar» (emulador 0.25.0).
        scope.launch {
            importPlan(ctx, uri, ed, plan, me, onCancelled = {
                if (fresh && emptyForPlan(ed.sk)) {
                    discarded = true
                    val sid = ed.sk.id
                    scope.launch(Dispatchers.IO) { SketchStore.purge(ctx, sid) }
                    vm.back()
                }
            }) { twoPoints() }
        }
    }
    val pickPlan = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) openPlan(uri) }
    fun askPlan() {
        if (!ed.sk.geo && ed.sk.els.isNotEmpty()) {
            vm.message = "Este esquema no está sobre el mapa: abre el plano desde el inicio del Esquema («Abrir plano»)"
            return
        }
        ed.cancel()
        // Cualquier archivo: muchos programas no marcan el DXF con su tipo. El lector dice si no es un plano.
        runCatching { pickPlan.launch(arrayOf("*/*")) }.onFailure { vm.message = "No hay una app para escoger archivos" }
    }
    // El que llegó de afuera o de «Abrir plano» en la lista.
    LaunchedEffect(id) { vm.pendingPlan?.let { vm.pendingPlan = null; openPlan(it, fresh = true) } }
    // «Esquema aquí»: la cruz roja en el sitio de la foto (como «Ir a…»).
    LaunchedEffect(id) { GoTo.hereMark(vm.sketchHereMark, ed.sk)?.let { ed.mark = it; vm.sketchHereMark = null } }

    fun mapOn() {
        if (!granted) askLocation()
        online = hasInternet(ctx)
        ed.cancel()
        ed.snap = false
        if (ed.sk.els.isEmpty()) ed.commit(ed.sk.copy(geo = true)) else ed.placing = true
    }
    ui.msg = { vm.message = it }; ui.plan = plan; ui.me = me; ui.askPlan = { askPlan() }; ui.mapOn = { mapOn() }

    // ---------- 0.23: «solo ver» y «editar» ([PlanMode]) ----------
    // «Medida del plano» de «Agregar al informe» (vm.measureFor): abre en «solo ver» con Medir, y «Al informe» va a ese informe.
    // Guardado aunque Android cierre la app: «Al informe» vuelve al informe de donde se pidió la medida.
    val measureRid = rememberSaveable(id) { vm.measureFor.also { vm.measureFor = 0L } }
    var mode by rememberSaveable(id) { mutableStateOf(PlanMode.initial(first, measureRid != 0L)) }
    val view = mode == Mode.VER
    var fullScreen by rememberSaveable(id) { mutableStateOf(false) }
    var searching by rememberSaveable(id) { mutableStateOf(false) }
    // «Ver en 3D» (0.26.0): encima del editor, sin tocar el plano.
    var three by rememberSaveable(id) { mutableStateOf(false) }
    var query by rememberSaveable(id) { mutableStateOf("") }
    var mName by rememberSaveable(id) { mutableStateOf("") }
    var askCloseMeasure by remember { mutableStateOf(false) }
    var measureBusy by remember { mutableStateOf(false) }
    var reportAsk by remember { mutableStateOf<ReportAsk?>(null) }
    val measure = remember(id) { MeasureUi(ed, ui) }
    val doubleTap = remember(id) { PlanMode.DoubleTap() }
    // 0.25.0: en un plano LandXML, un toque (fuera de «Pantalla completa») dice qué se tocó: pozo, tubo, punto o la cota del terreno.
    var tapHit by remember { mutableStateOf<co.buildlog.app.sketch.landxml.LandPick.Hit?>(null) }
    var landEdit by remember { mutableStateOf<co.buildlog.app.sketch.landxml.LandTarget?>(null) }
    fun tapInfo(w: P) {
        val d = plan.drawing ?: return
        val land = d.land ?: return
        val b = ed.sk.base ?: return
        val tol = tapTol(ed.dp, ed.view.ppm, b.fit.scale)
        val vis = d.layers.associate { it.name to it.visible }
        scope.launch {
            val hit = withContext(Dispatchers.Default) {
                runCatching {
                    val p = b.fit.inverse(w)
                    // Con recorte, lo de afuera no se ve: no se toca.
                    val clip = b.clip?.let { c -> co.buildlog.app.sketch.dxfin.PlanCut.outline(c).let { o -> List(o.size / 2) { P(o[2 * it], o[2 * it + 1]) } } }
                    if (clip != null && !Geom.inside(p, clip)) null
                    else co.buildlog.app.sketch.landxml.LandQuery.tap(land, p, tol, b.roles) { n -> vis[n]?.let { b.visible(n, it) } ?: false }
                }.getOrNull()
            }
            if (hit != null) tapHit = hit
        }
    }
    SideEffect {
        ed.viewOnly = view
        measure.views = opts.views
        ed.tapped = { w ->
            if (fullScreen) { if (doubleTap.tap(System.currentTimeMillis())) fullScreen = false }
            else tapInfo(w)
        }
    }
    ui.measure = { t -> fullScreen = false; searching = false; measure.start(t) }
    LaunchedEffect(id) {
        // En «editar» abre la sección de siempre: «Obra» en un plano nuevo vacío; si no, la última usada.
        if (mode == Mode.EDITAR && ui.cat == null) ui.cat = PlanMode.openCat(ed.sk, SketchPrefs.lastCat(ctx))
        if (measureRid != 0L) measure.start(MTool.DIST)
    }
    LaunchedEffect(ui.cat) { ui.cat?.let { SketchPrefs.setLastCat(ctx, it.name) } }
    LaunchedEffect(measure.open) { if (!measure.open) mName = "" }

    // Los ejes del proyecto (planos emitidos y, desde la 0.25.0, planos LandXML), para «Tú · K12+352» y «Dónde queda» de un plano
    // sobre el mapa sin ejes propios.
    val ownAxis = remember(ed.sk) { ed.sk.els.any { it.kind == Kind.AXIS } }
    var projAxes by remember { mutableStateOf<List<ProjectAxis.Axis>>(emptyList()) }
    val needAxes = ed.sk.geo && !ownAxis && (view || measure.open)
    LaunchedEffect(needAxes, ed.sk.groupId) {
        if (!needAxes) return@LaunchedEffect
        val s0 = ed.sk
        projAxes = withContext(Dispatchers.IO) {
            runCatching {
                val groups = Db.open(ctx).dao().allGroups()
                // Los ejes del plano LandXML abierto salen de lo ya leído (planAxes): su archivo no se vuelve a leer.
                // Si el efecto vuelve a empezar (entrar o salir de «solo ver» o de Medir) o se sale del editor, la lectura se corta.
                SketchLinks.groupOf(s0, groups)?.let { ProjectAxis.load(ctx, it, groups, skip = s0.base?.file, cancelled = { !isActive }) } ?: emptyList()
            }.getOrDefault(emptyList())
        }
    }
    // 0.25.0: los ejes del plano LandXML abierto (pasados por su ubicación) van antes que los del proyecto. Se arman fuera del hilo
    // de la pantalla (un punto por vértice: con un eje de millones de vértices trababa la pantalla; revisión final de la 0.25.0).
    // planOwn: todos sus ejes, también «Sin ubicar» (para «Dónde queda» de una medida: el punto y el eje pasan por la misma
    // ubicación); planAxes: solo si el plano está ubicado (con el GPS y como ejes del proyecto; segunda revisión de la 0.25.0).
    val planLand = plan.drawing?.land
    var planOwn by remember { mutableStateOf<List<ProjectAxis.Axis>>(emptyList()) }
    LaunchedEffect(planLand, ed.sk.base?.file, ed.sk.base?.fit, ed.sk.base?.roles, ed.sk.crs, ed.sk.geo, ed.sk.title, ed.sk.issued) {
        val l = planLand; val s = ed.sk
        if (l == null) { planOwn = emptyList(); return@LaunchedEffect }
        planOwn = withContext(Dispatchers.Default) {
            runCatching { co.buildlog.app.sketch.landxml.LandAxes.own(s, l.alignments, l.warnings) }.getOrDefault(emptyList())
        }
    }
    val planAxes = if (co.buildlog.app.sketch.landxml.LandAxes.located(ed.sk)) planOwn else emptyList()
    // «Dónde estás» (0.25.0): la etiqueta «Tú · K0+338 · 3,2 m izq. · corte 1,20 m» y la hoja que abre. Se calcula fuera del hilo de
    // la pantalla y solo cuando cambia la ubicación (o llegan los ejes o los datos de un plano).
    var whereOpen by rememberSaveable(id) { mutableStateOf(false) }
    var meAt by remember { mutableStateOf<MeWhere?>(null) }
    // Los datos (ejes y superficies) del plano LandXML de un eje del proyecto que no es el abierto: se leen al abrir la hoja.
    var otherLand by remember { mutableStateOf<Pair<String, co.buildlog.app.sketch.landxml.LandData>?>(null) }
    // Al salir del editor se sueltan (no quedan en memoria con el plano siguiente; revisión final de la 0.25.0).
    DisposableEffect(Unit) { onDispose { co.buildlog.app.sketch.landxml.LandAxes.forget() } }
    LaunchedEffect(me, view, ed.sk.els, ed.sk.geo, ed.sk.crs, ed.sk.title, projAxes, planAxes, planLand, otherLand) {
        val m = me
        if (!view || m == null || !ed.sk.geo) { meAt = null; return@LaunchedEffect }
        val s = ed.sk; val pa = planAxes; val prj = projAxes; val own = planLand; val file = s.base?.file; val other = otherLand
        meAt = withContext(Dispatchers.Default) {
            runCatching {
                val en = Proj.forward(s.crs, m.latitude, m.longitude)
                MeWhere.of(s, P(en[0], en[1]), pa, prj) { a ->
                    when {
                        a.file == null -> null
                        own != null && a.file == file -> own
                        other?.first == co.buildlog.app.sketch.landxml.LandEdits.key(a.file, a.edits) -> other.second
                        else -> co.buildlog.app.sketch.landxml.LandAxes.fullCached(a.file, a.edits)
                    }
                }
            }.getOrNull()
        }
    }
    val meLabel = meAt?.label
    var whereBusy by remember { mutableStateOf(false) }
    var whereError by remember { mutableStateOf<String?>(null) }
    val whereFile = meAt?.on?.file?.takeIf { meAt?.partial == true }
    val whereKey = remember(whereFile, meAt?.on?.edits) { whereFile?.let { co.buildlog.app.sketch.landxml.LandEdits.key(it, meAt?.on?.edits.orEmpty()) } }
    LaunchedEffect(whereOpen, whereKey) {
        whereError = null
        val f = whereFile
        if (!whereOpen || f == null || whereKey == null || otherLand?.first == whereKey) return@LaunchedEffect
        whereBusy = true
        // A lo sumo los de un plano: los del anterior se sueltan antes de leer el nuevo.
        otherLand = null
        val open = plan.drawing; val edits = meAt?.on?.edits.orEmpty()
        try {
            val r = withContext(Dispatchers.IO) { runCatching { co.buildlog.app.sketch.landxml.LandAxes.full(ctx, f, open, edits) { !isActive } } }
            r.onSuccess { otherLand = whereKey to it }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                whereError = if (e is co.buildlog.app.sketch.dxfin.DxfError) e.message else "No se pudieron leer las cotas de ese plano."
            }
        } finally { whereBusy = false }
    }

    // «Buscar» (fuera del hilo de la pantalla; a lo sumo 100 resultados).
    var hits by remember { mutableStateOf<List<PlanSearch.Hit>>(emptyList()) }
    var searchBusy by remember { mutableStateOf(false) }
    LaunchedEffect(query, searching, plan.shown, plan.drawing) {
        if (!searching || query.isBlank()) { hits = emptyList(); searchBusy = false; return@LaunchedEffect }
        searchBusy = true
        delay(250)
        val d = plan.shown ?: plan.drawing
        val b = ed.sk.base
        val els = ed.sk.els
        val vis = if (d != null && b != null) BooleanArray(d.layers.size) { b.visible(d.layers[it].name, d.layers[it].visible) } else null
        hits = withContext(Dispatchers.Default) { PlanSearch.find(query, if (b == null) null else d, b?.fit, vis, els, cancelled = { !isActive }) }
        searchBusy = false
    }

    /** ¿A qué informe va? El de «Medida del plano» si vino de ahí; si no, el único abierto del proyecto, o se pregunta. */
    fun toReport(what: String, run: (ReportE) -> Unit) {
        val reports = vm.reports.value
        if (measureRid != 0L) reports.firstOrNull { it.id == measureRid && !it.closed && it.deletedAt == 0L }?.let { run(it); return }
        val open = ToReport.candidates(reports, SketchLinks.groupOf(ed.sk, vm.groups.value))
        val one = OpenReports.direct(open)
        if (one != null) run(one) else reportAsk = ReportAsk(open, what, run)
    }

    /** Lo que se escribe de la medida de ahora (título, nota y abscisa); nulo sin medida. */
    fun measureShot(): Measure.Shot? {
        val r = measure.res ?: return null
        return Measure.shot(mName, measure.tool, r, ed.sk.crs, ed.sk.geo, PlanMode.station(ed.sk, r.at, projAxes, planOwn), ed.sk.title)
    }

    /** «Al informe» de Medir: la imagen de la vista con la medida entra al informe como una foto más, con su texto. */
    fun sendMeasure() {
        val r = measure.res ?: return
        val text = measureShot() ?: return
        toReport("la medida") { rep ->
            if (measureBusy) return@toReport
            measureBusy = true
            val t = measure.tool
            val pts = measure.pts
            val circle = if (t == MTool.RADIUS && pts.size >= 2) pts[0] to (pts[1] - pts[0]).len() else null
            val ll = if (ed.sk.geo) Proj.inverse(ed.sk.crs, r.at.x, r.at.y) else null
            scope.launch {
                try {
                    val f = PlanShot.measureFile(ctx, ed, plan, opts.bg, if (t == MTool.RADIUS) pts.take(2) else Measure.ghost(t, pts),
                        t == MTool.AREA && pts.size >= 3, circle, r.big, r.at)
                    // Se espera a que entre: si no entra (sin espacio, imagen dañada), el aviso es el de la importación, no «Medida en…».
                    val n = vm.addPhotosNow(rep.id, listOf(android.net.Uri.fromFile(f)), temp = f,
                        shot = co.buildlog.app.camera.CamShot(text.title, text.station, text.note, ll?.get(0), ll?.get(1)))
                    if (n > 0) {
                        measure.sent = true
                        vm.message = "Medida en «${rep.title}»"
                        if (measureRid != 0L && rep.id == measureRid) vm.upTo(Screen.Report(rep.id))
                    }
                } catch (e: OutOfMemoryError) {
                    vm.message = "No alcanzó la memoria del teléfono para la imagen de la medida"
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    vm.message = "No se pudo llevar la medida al informe: ${e.message}"
                } finally { measureBusy = false }
            }
        }
    }

    // 0.28.0: «Objetos del diseño» (nulo: cerrado).
    var design by remember { mutableStateOf<DesignStart?>(null) }
    var designBusy by remember { mutableStateOf(false) }

    /** Lo de «Objetos del diseño» al informe: el texto, la tabla y la imagen, en ese orden. */
    fun sendDesign(d: DesignReport, done: (String) -> Unit) = toReport(d.what) { rep ->
        if (designBusy) return@toReport
        designBusy = true
        scope.launch {
            try {
                vm.addParts(rep.id, d.parts)
                d.image?.let { m ->
                    val f = withContext(Dispatchers.IO) { java.io.File.createTempFile("volumen", ".jpg", ctx.cacheDir).also { f -> f.outputStream().use { bigMap(m).compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) } } }
                    val n = vm.addPhotosNow(rep.id, listOf(android.net.Uri.fromFile(f)), temp = f, shot = co.buildlog.app.camera.CamShot(d.title, "", d.note))
                    if (n == 0) { done("El texto y la tabla quedaron en «${rep.title}», pero la imagen no se pudo agregar."); return@launch }
                }
                done("Quedó en «${rep.title}»")
            } catch (e: OutOfMemoryError) { done("No alcanzó la memoria del teléfono para la imagen")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                done(if (co.buildlog.app.NoSpace.matches(e)) co.buildlog.app.NoSpace.MESSAGE else "No se pudo llevar al informe. Intenta de nuevo.")
            } finally { designBusy = false }
        }
    }

    /** «Copiar» de Medir: el texto con todo. */
    fun copyMeasure() {
        val s = measureShot() ?: return
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("Medida", Measure.copyText(mName, s)))
        vm.message = "Medida copiada"
    }

    /** Cerrar Medir: si tiene nombre escrito y la medida no se llevó al informe, pregunta. */
    fun closeMeasure() {
        if (mName.isNotBlank() && measure.res != null && !measure.sent) askCloseMeasure = true else measure.closeNow()
    }

    /** «Editar»: saca la cinta. En un emitido, lo que cambie queda de borrador de la revisión siguiente (como siempre). */
    fun toEdit() {
        measure.closeNow(); searching = false; fullScreen = false
        val s = ed.sk
        val issued = s.issued
        if (issued != null && !PlanIssue.isDraft(s)) vm.message = "Lo que cambies queda en borrador de la Rev ${issued.rev + 1} hasta que la emitas"
        mode = Mode.EDITAR
        ui.cat = PlanMode.openCat(s, SketchPrefs.lastCat(ctx))
    }

    // «Guardar»: se guarda solo, pero el botón lo hace ya y lo dice.
    fun saveNow() {
        val s = ed.sk
        scope.launch {
            if (withContext(Dispatchers.IO) { co.buildlog.app.NoSpace.attempt { SketchStore.save(ctx, s) } }) { saved = s; vm.message = "Guardado" }
            else vm.message = co.buildlog.app.NoSpace.MESSAGE
        }
    }

    // Atrás: cierra lo abierto (pantalla completa, búsqueda, sección, Medir, comando, resultado) y no borra el trazo a medio
    // dibujar: lo termina si ya se puede, o pregunta.
    var discardAsk by remember { mutableStateOf(false) }
    BackHandler(enabled = fullScreen || searching || measure.open || ed.tool != null || ed.sel != null || ed.placing || ed.moveAll ||
        ed.picker != null || ed.many || ui.cat != null || ed.result != null) {
        when {
            fullScreen -> fullScreen = false
            searching -> searching = false
            ui.cat != null -> ui.cat = null
            measure.open && ed.tool == null -> closeMeasure()
            ed.picker != null && ed.tool == null -> ed.pickCancel?.invoke()
            ed.result != null -> { ed.result = null; ed.ghost = emptyList() }
            ed.many -> ed.clearPick()
            else -> if (ed.back() == Ed.Back.ASK) discardAsk = true
        }
    }

    /** «Volver a solo ver»: termina el trazo (o pregunta si aún no se puede), suelta lo escogido y esconde la cinta. */
    fun toView() {
        if (ed.tool != null && ed.draft.isNotEmpty() && ed.back() == Ed.Back.ASK) { discardAsk = true; return }
        measure.closeNow()
        if (ed.picker != null) ed.stopPick()
        ed.cancel(); ed.placing = false; ed.result = null; ed.ghost = emptyList()
        ui.cat = null
        mode = Mode.VER
    }

    // Estado del plano: «Borrador», «Borrador · Rev 2» o «Emitido · Rev 1» (se calcula una vez por cambio del esquema).
    // Por lo que cuenta en la huella: mover la opacidad o prender una capa no la vuelve a sacar (con miles de puntos medidos trababa la pantalla).
    val counted = remember(ed.sk) { PlanIssue.counted(ed.sk) }
    val state = remember(counted, ed.sk.issued) { PlanIssue.label(ed.sk) to PlanIssue.isDraft(ed.sk) }
    // En «solo ver»: «Recibido · DWG 2018 · solo ver», «Emitido Rev 2 · solo ver» o «Borrador · solo ver».
    val viewState = remember(counted, ed.sk.issued, plan.drawing) { PlanMode.viewState(ed.sk, plan.drawing?.info?.version) }
    val pinned = id in SketchPrefs.pinned(ctx)
    // ⋮ (0.23, diseño p23 y p24): lo mismo en los dos modos, en este orden; en «editar» además «Quitar el mapa» y «Volver a solo ver».
    // Lo que antes iba aquí y no está sigue en la cinta: Emitir (Disposición), Ir a un sitio y el plano de fondo (Herramienta), poner
    // el dibujo sobre el mapa (Estilo visual › Fondo: mapa) y el sistema de coordenadas (Configuración).
    val planMenu: @Composable ColumnScope.(() -> Unit) -> Unit = { close ->
        DropdownMenuItem(text = { Text("Datos del plano") }, onClick = { close(); ui.sheetOpen = true })
        if (plan.drawing != null) DropdownMenuItem(text = { Text("Ver en 3D") }, onClick = { close(); ed.cancel(); three = true })
        if (planLand?.isEmpty == false) DropdownMenuItem(text = { Text("Objetos del diseño") }, onClick = { close(); ed.cancel(); design = DesignStart() })
        if (ed.sk.base != null) DropdownMenuItem(text = { Text("Ubicar el plano") }, onClick = { close(); plan.system = true })
        DropdownMenuItem(text = { Text("Exportar") }, onClick = { close(); ed.cancel(); ui.exportOpen = true })
        DropdownMenuItem(text = { Text(if (pinned) "Desfijar" else "Fijar") }, onClick = {
            close(); SketchPrefs.pin(ctx, id, !pinned)
            vm.message = if (pinned) "Plano desfijado" else "Plano fijado: queda arriba en la lista"
        })
        DropdownMenuItem(text = { Text("Estado y vínculos (" + state.first + ")") }, onClick = { close(); ed.cancel(); ui.statusOpen = true })
        DropdownMenuItem(text = { Text("Ayuda") }, onClick = { close(); ui.helpOpen = true })
        if (!view) {
            if (ed.showMap && !ed.placing) DropdownMenuItem(text = { Text("Quitar el mapa (metros locales)") }, onClick = { close(); ui.offAsk = true })
            DropdownMenuItem(text = { Text("Volver a solo ver") }, onClick = { close(); toView() })
        }
    }
    val measureHead = "Midiendo · imanes " + if (opts.osnap) "prendidos" else "apagados"
    // «Dónde queda» de la medida de ahora (coordenada y abscisa).
    val mRes = measure.res
    val mWhere = remember(mRes, ed.sk.crs, ed.sk.geo) { mRes?.takeIf { it.values.isNotEmpty() }?.let { Measure.where(it.at, ed.sk.crs, ed.sk.geo, Measure.whereLabel(measure.tool)) } }
    // Recorre los vértices de los ejes: fuera del hilo de la pantalla (revisión final de la 0.25.0). Se guarda con la medida de la
    // que salió: una medida nueva no muestra la abscisa de la anterior mientras se calcula la suya (segunda revisión).
    var mFrontOf by remember { mutableStateOf<Pair<Any, String?>?>(null) }
    LaunchedEffect(mRes, ed.sk, projAxes, planOwn) {
        val r = mRes ?: return@LaunchedEffect; val s = ed.sk; val prj = projAxes; val pa = planOwn
        mFrontOf = r to withContext(Dispatchers.Default) {
            runCatching { PlanMode.station(s, r.at, prj, pa)?.let { Measure.front(it.first, it.second) } }.getOrNull()
        }
    }
    val mFront = mFrontOf?.takeIf { it.first === mRes }?.second
    val card: @Composable (String?, Modifier) -> Unit = { header, modifier ->
        MeasureCard(measure, mName, { mName = it }, mWhere, mFront, measureBusy, header,
            onClose = { closeMeasure() }, onCopy = { copyMeasure() }, onReport = { sendMeasure() }, modifier = modifier,
            onVolume = if (planLand?.surfaces?.any { it.nTri > 0 } == true) ({ design = DesignStart(area = Geom.clean(measure.pts)) }) else null,
            onLevel = ed.sk.base?.fit?.let { f -> { landEdit = co.buildlog.app.sketch.landxml.LandTarget.Surf(null, shape = Geom.clean(measure.pts).map { f.inverse(it) }) } },
            onBuilt = if (planLand?.let { l -> l.surfaces.any { it.nTri > 0 } || l.alignments.isNotEmpty() } == true) ({ design = DesignStart(point = measure.pts.firstOrNull()) }) else null)
    }

    // 0.29.0: cambiar lo tocado o el área medida del diseño.
    landEdit?.takeIf { plan.fresh(ed.sk.base) }?.let { t -> planLand?.let { d ->
        LandEditDialog(d, t, onSave = { l ->
            landEdit = null
            val now = ed.sk.base?.edits.orEmpty(); val next = l.fold(now) { a, e -> co.buildlog.app.sketch.landxml.LandEdits.add(a, e) }
            if (next.size > co.buildlog.app.sketch.landxml.LandEdits.MAX) vm.message = "Ya hay ${now.size} cambios en este plano: no caben más"
            else {
                val rev = ed.sk.issued?.takeIf { !PlanIssue.isDraft(ed.sk) }?.rev
                ed.planEdits(next)
                vm.message = if (rev != null) "Cambio guardado. El plano queda en borrador de la Rev ${rev + 1} hasta que lo emitas" else "Cambio guardado. Para enviarlo a Civil 3D: ⋮ › «Objetos del diseño» › «Cambios»"
            }
        }) { landEdit = null }
    } }
    if (plan.hoja != null) plan.drawing?.let { d -> HojasDialog(ed, plan, d) }
    design?.let { st ->
        plan.drawing?.takeIf { it.land != null }?.let { d ->
            DesignDialog(ed, d, st, fresh = { plan.fresh(ed.sk.base) }, onSee = { b ->
                design = null
                val f = ed.sk.base?.fit
                if (f != null) LandObjects.box(listOf(P(b.x0, b.y0), P(b.x1, b.y0), P(b.x1, b.y1), P(b.x0, b.y1)).map { f.map(it) })?.let { ed.port.fit(it.grow(maxOf(5.0, it.w * 0.1, it.h * 0.1))) }
            }, onReport = { r, done -> sendDesign(r, done) }) { design = null }
        }
    }
    if (three) plan.drawing?.let { d -> co.buildlog.app.sketch.three.View3Dialog(ed.sk, d, me.takeIf { co.buildlog.app.sketch.landxml.LandAxes.located(ed.sk) }) { three = false } }

    Scaffold(topBar = {
        // «Solo ver»: sin barra de arriba (las barras flotan sobre el plano).
        if (!view) Surface(tonalElevation = 2.dp) {
            // Arriba, compacto (pedido del usuario: «gastas mucho espacio con botones y menú»): guardar, deshacer, rehacer, zoom,
            // configuración y lo demás en ⋮.
            Row(Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
                Column(Modifier.weight(1f)) {
                    Text(ed.sk.title.ifBlank { "Esquema" }, Modifier.clickable { ui.sheetOpen = true }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall)
                    Text(state.first, Modifier.clickable { ed.cancel(); ui.statusOpen = true }, style = MaterialTheme.typography.labelSmall,
                        color = if (state.second) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary, maxLines = 1)
                }
                TopIcon("save", "Guardar") { saveNow() }
                TopIcon("undo", "Deshacer", enabled = ed.canUndo || ed.draft.isNotEmpty()) { ed.undo() }
                TopIcon("redo", "Rehacer", enabled = ed.canRedo) { ed.redo() }
                Box {
                    var zoom by remember { mutableStateOf(false) }
                    TopIcon("zoom", "Zoom") { zoom = true }
                    DropdownMenu(zoom, { zoom = false }) {
                        val c = { ed.size.width / 2f to ed.size.height / 2f }
                        DropdownMenuItem(text = { Text("Acercar") }, onClick = { zoom = false; val (x, y) = c(); ed.port.zoom(1.6f, x, y) })
                        DropdownMenuItem(text = { Text("Alejar") }, onClick = { zoom = false; val (x, y) = c(); ed.port.zoom(1 / 1.6f, x, y) })
                        DropdownMenuItem(text = { Text("Ver todo") }, onClick = {
                            zoom = false
                            val b = ed.allBox(); val m = me
                            if (b == null && ed.showMap && m != null) ed.port.goTo(m.latitude, m.longitude) else ed.port.fit(b)
                        })
                        if (ed.sk.els.isNotEmpty() && ed.sk.base != null) DropdownMenuItem(text = { Text("Ver lo dibujado") }, onClick = { zoom = false; ed.port.fit(Shapes.box(Shapes.all(ed.sk))) })
                        if (ed.sk.base != null) DropdownMenuItem(text = { Text("Ver el plano de fondo") }, onClick = { zoom = false; ed.port.fit(ed.planBox()) })
                        if (ed.targets().isNotEmpty()) DropdownMenuItem(text = { Text("Ver lo escogido") }, onClick = {
                            zoom = false; ed.port.fit(Shapes.box(ed.targetEls().flatMap { Shapes.of(it) }))
                        })
                        if (ed.showMap) DropdownMenuItem(text = { Text("Mi ubicación") }, onClick = { zoom = false; goMe() })
                        DropdownMenuItem(text = { Text("Vista desde arriba, norte arriba") }, onClick = { zoom = false; ed.port.orient(0.0, 0.0) })
                    }
                }
                TopIcon("gear", "Configuración", Modifier.coach("sk_map")) { ui.settingsOpen = true }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    TopIcon("more", "Más", Modifier.coach("sk_export")) { menu = true }
                    DropdownMenu(menu, { menu = false }) { planMenu(this) { menu = false } }
                }
            }
        }
    }, contentWindowInsets = if (view) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            // El área del dibujo no cambia de tamaño: lo de arriba va encima (antes la empujaba y el mapa se corría solo).
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { ed.resize(it) }) {
                val dark = opts.bg == SketchPrefs.Bg.DARK
                val dens = LocalDensity.current
                if (ed.showMap) SketchMapLayer(ed, online, { online = false }, opts.bg)
                else Box(Modifier.fillMaxSize().background(if (dark) Color.Black else PAPER))
                // El plano de fondo también sin el mapa (0.18.1: antes, al quitar el mapa, el plano dejaba de verse).
                PlanOverlay(ed, plan, dark)
                Drawing(ed, me, opts, fillGhost = measure.open && measure.tool == MTool.AREA)
                // La ventana de «Escoger varios» mientras se arrastra: azul y llena hacia la derecha (lo que quede adentro), verde y
                // punteada hacia la izquierda (también lo que toque), como en AutoCAD.
                val wa = ed.winA; val wb = ed.winB
                if (wa != null && wb != null) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    val cross = wb.x < wa.x
                    val col = if (cross) Color(0xFF2E7D32) else Color(0xFF1565C0)
                    val tl = androidx.compose.ui.geometry.Offset(minOf(wa.x, wb.x), minOf(wa.y, wb.y))
                    val sz = androidx.compose.ui.geometry.Size(kotlin.math.abs(wb.x - wa.x), kotlin.math.abs(wb.y - wa.y))
                    drawRect(col.copy(alpha = 0.12f), tl, sz)
                    drawRect(col, tl, sz, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(),
                        pathEffect = if (cross) androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14f, 10f)) else null))
                }
                if (ui.sitePhotos && ed.showMap) site?.let { SitePhotosLayer(ed, vm, it) }
                // «Tú · K12+352» al lado del punto azul (solo en «solo ver»; sin eje, solo el punto).
                if (view && !fullScreen) MeChip(ed, me, meLabel, onClick = { whereOpen = true })
                val credit = ed.showMap && opts.bg == SketchPrefs.Bg.MAP
                if (view) {
                    // ---------- «Solo ver» (diseño p23): el plano a pantalla completa y las barras que flotan encima ----------
                    var topH by remember { mutableIntStateOf(0) }
                    var bottomH by remember { mutableIntStateOf(0) }
                    val topDp = with(dens) { topH.toDp() }
                    val bottomDp = with(dens) { bottomH.toDp() }
                    if (!fullScreen) {
                        Column(Modifier.align(Alignment.TopStart).fillMaxWidth().onSizeChanged { topH = it.height; ed.topInset = it.height.toFloat() }
                            .statusBarsPadding()) {
                            if (searching && !measure.open) SearchPanel(query, { query = it }, hits, searchBusy, onPick = { h ->
                                searching = false
                                ed.port.fit(PlanSearch.view(h.box))
                                ed.mark = P((h.box.x0 + h.box.x1) / 2, (h.box.y0 + h.box.y1) / 2)
                            }, onClose = { searching = false })
                            else ViewTopBar(if (measure.open) measureHead else ed.sk.title.ifBlank { "Plano" },
                                if (measure.open) ed.sk.title.ifBlank { "Plano" } else viewState, measure.open,
                                onBack = { if (measure.open) closeMeasure() else vm.back() }, onEdit = { toEdit() }, onCloseMeasure = { closeMeasure() }, menu = planMenu)
                            if (!searching && !measure.open) PlanMissingNotice(plan)
                        }
                        // Arriba a la derecha: el cubo de vista de siempre.
                        if (!searching) Box(Modifier.align(Alignment.TopEnd).padding(top = topDp + 4.dp, end = 8.dp)) {
                            ViewCube(ed.bearing, ed.pitch, onOrient = { b, p -> ed.port.orient(b, p) },
                                onHome = { ed.port.orient(0.0, 0.0); ed.port.fit(ed.allBox()) })
                        }
                        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bottomH = it.height }
                            .navigationBarsPadding().imePadding()) {
                            // Buscando, abajo no va nada: tapaba los resultados con el teclado abierto.
                            if (!measure.open && !searching && plan.hojas.isNotEmpty()) HojaTabs(plan.hojas, null) { plan.hoja = it }
                            if (measure.open) card(null, Modifier.padding(bottom = 6.dp))
                            else if (!searching) ViewTray(onMeasure = { ui.measure(measure.tool) },
                                onLayers = {
                                    // Sin el archivo en el teléfono la hoja de capas saldría vacía: el panel del plano dice por qué y trae
                                    // «Cambiar el plano» (revisión final 0.23).
                                    if (ed.sk.base != null && plan.missing) plan.sheet = true
                                    else if (ed.sk.base != null) plan.layers = true else { toEdit(); ui.cat = Cat.LAYER }
                                },
                                missing = rememberMissing(plan) != null, onMissing = { plan.missingSheet = true },
                                photos = if (ed.showMap) ui.sitePhotos else null, onPhotos = { ui.sitePhotos = !ui.sitePhotos },
                                onShare = { ed.cancel(); ui.exportOpen = true })
                        }
                        if (!measure.open && !searching) {
                            // Abajo a la derecha: Mi ubicación, Pantalla completa y Buscar.
                            // Con el teléfono acostado, en fila: en columna tapaban ⋮ y el cubo.
                            val low = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480
                            val at = Modifier.align(Alignment.BottomEnd).padding(bottom = bottomDp + if (credit) 22.dp else 4.dp, end = 8.dp)
                            val buttons: @Composable () -> Unit = {
                                if (plan.drawing != null) RoundAction("Ver en 3D", { three = true }) { SketchGlyph("cube", Modifier.size(22.dp), LocalContentColor.current) }
                                if (ed.showMap) RoundAction("Mi ubicación", { goMe() }) { co.buildlog.app.map.MeIcon() }
                                RoundAction("Pantalla completa", { fullScreen = true; searching = false
                                    vm.message = "Toca dos veces el plano para volver" }) { FullscreenGlyph() }
                                RoundAction("Buscar en el plano", { searching = true }, on = searching) { SearchIcon() }
                            }
                            if (low) Row(at, Arrangement.spacedBy(8.dp)) { buttons() } else Column(at, Arrangement.spacedBy(8.dp)) { buttons() }
                            // Abajo a la izquierda: E, N y la escala (X e Y en metros locales).
                            val xdpi = ctx.resources.displayMetrics.xdpi.toDouble()
                            FloatChip(PlanMode.coordsLine(ed.center(), ed.sk.geo, PlanMode.scale(ed.view.ppm, xdpi)),
                                Modifier.align(Alignment.BottomStart).padding(bottom = bottomDp + if (credit) 22.dp else 4.dp, start = 8.dp, end = if (low) 232.dp else 72.dp))
                        }
                    }
                    // Crédito del fondo: siempre a la vista cuando se ve el mapa (lo piden OpenStreetMap y OpenFreeMap), también en
                    // pantalla completa.
                    if (credit) Text("© OpenStreetMap · OpenMapTiles · OpenFreeMap", Modifier.align(Alignment.BottomEnd)
                        .padding(bottom = if (fullScreen) 0.dp else bottomDp).then(if (fullScreen) Modifier.navigationBarsPadding() else Modifier).padding(4.dp)
                        .background(Color.White.copy(alpha = 0.8f)).padding(horizontal = 4.dp), color = Color.Black, style = MaterialTheme.typography.labelSmall)
                } else {
                    // ---------- «Editar» (diseño p24): la pantalla de siempre ----------
                    // Arriba a la izquierda: lo que está en curso (solo si hay algo), medidas, resultados y lo que se pidió ver.
                    Column(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(end = 100.dp)) {
                        Box(Modifier.onSizeChanged { ed.topInset = it.height.toFloat() }) {
                            // Midiendo, lo que se pide y sus botones van en la tarjeta de Medir.
                            if (!measure.open) StatusStrip(ed, ui, me, onTemplate = { k -> ui.adding = k })
                        }
                        PlanMissingNotice(plan)
                        Measures(ed, Modifier.padding(start = 8.dp, top = 6.dp))
                        ed.result?.let { r ->
                            Surface(Modifier.padding(start = 8.dp, top = 6.dp).widthIn(max = 320.dp), shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f), tonalElevation = 3.dp) {
                                Row(Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.Top) {
                                    Text(r, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium)
                                    IconButton(onClick = { ed.result = null; ed.ghost = emptyList() }, Modifier.size(32.dp)) { Text("✕") }
                                }
                            }
                        }
                        if (opts.showCrs) Chip(if (ed.sk.geo) ed.sk.crs.short + " · EPSG:" + ed.sk.epsg else "Sin mapa: metros locales") { if (ed.sk.geo) ui.crsOpen = true }
                        if (opts.showCenter) {
                            val c = ed.center()
                            Chip("Centro: " + Coords.lines(c, ed.sk.crs, ed.sk.geo, opts.views).joinToString(" · ") { it.second }) {}
                        }
                        // Sin internet, con zonas descargadas el fondo sale de ellas.
                        if (ed.showMap && !online && opts.bg == SketchPrefs.Bg.MAP) Chip(if (SketchMapStyle.hasMap(ctx, false)) "Sin internet: mapa de las zonas descargadas"
                            else "Sin internet: no se ve el mapa de fondo") {}
                    }
                    // Las opciones de la sección abierta van ENCIMA del dibujo, abajo: el área del dibujo no cambia de alto al abrirlas
                    // (pedido del usuario, 0.19.0: «abrir un menú desplegable no debe desplazar la zona del plano»).
                    // La escala y el crédito del mapa suben el alto de esas opciones (y de la tarjeta de Medir): antes tapaban el nombre
                    // de la primera (revisión del emulador, 0.20.0).
                    var tilesH by remember { mutableIntStateOf(0) }
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { tilesH = it.height }.imePadding()) {
                        if (measure.open) card(measureHead, Modifier.padding(bottom = 6.dp))
                        RibbonTiles(ui)
                        if (!measure.open && plan.hojas.isNotEmpty()) HojaTabs(plan.hojas, null) { plan.hoja = it }
                    }
                    val above = with(dens) { (if (ui.cat == null && !measure.open && plan.hojas.isEmpty()) 0 else tilesH).toDp() }
                    // Flotando a la derecha: el cubo de vista (girar e inclinar), «Mover» (un dedo mueve la vista) y «Mi ubicación».
                    Column(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ViewCube(ed.bearing, ed.pitch, onOrient = { b, p -> ed.port.orient(b, p) },
                            onHome = { ed.port.orient(0.0, 0.0); ed.port.fit(ed.allBox()) })
                        // «Mover la vista» (0.19.0): solo mientras se dibuja o se escogen puntos, que es cuando un dedo pone puntos; sin
                        // herramienta un dedo ya mueve la vista y el botón no hacía nada (el usuario no entendía para qué servía).
                        if (ed.tool != null || ed.picker != null || ed.many) SmallFloatingActionButton(onClick = { ed.hand = !ed.hand },
                            Modifier.semantics { contentDescription = if (ed.hand) "Mover la vista: puesto" else "Mover la vista con un dedo" },
                            containerColor = if (ed.hand) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                            Column(Modifier.padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                val fg = if (ed.hand) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                SketchGlyph("hand", Modifier.size(20.dp), fg)
                                Text("Mover", style = MaterialTheme.typography.labelSmall, color = fg)
                            }
                        }
                        if (ed.showMap) SmallFloatingActionButton(onClick = { goMe() }, Modifier.semantics { contentDescription = "Mi ubicación" },
                            containerColor = MaterialTheme.colorScheme.surface) { co.buildlog.app.map.MeIcon() }
                    }
                    ScaleBar(ed, Modifier.align(Alignment.BottomStart).padding(bottom = above).padding(8.dp))
                    // Crédito del fondo: siempre a la vista cuando se ve el mapa (lo piden OpenStreetMap y OpenFreeMap).
                    if (credit) Text("© OpenStreetMap · OpenMapTiles · OpenFreeMap", Modifier.align(Alignment.BottomEnd).padding(bottom = above).padding(4.dp)
                        .background(Color.White.copy(alpha = 0.8f)).padding(horizontal = 4.dp), color = Color.Black, style = MaterialTheme.typography.labelSmall)
                }
            }
            // Abajo: las secciones de edición (sus opciones se abren encima del dibujo). Sin el botón de modos (0.19.0, pedido del
            // usuario): del editor se sale con «Atrás», que guarda. En «solo ver» no hay cinta.
            if (!view) Ribbon(ui, Modifier.coach("sk_tools"))
        }
    }

    // Medir: cerrar con un nombre escrito y sin llevarla al informe.
    if (askCloseMeasure) AlertDialog(onDismissRequest = { askCloseMeasure = false }, title = { Text("¿Cerrar la medida?") },
        text = { Text("Escribiste un nombre y la medida no se ha llevado al informe.") },
        confirmButton = { TextButton(onClick = { askCloseMeasure = false; measure.closeNow() }, Modifier.heightIn(min = 48.dp)) { Text("Cerrar") } },
        dismissButton = { TextButton(onClick = { askCloseMeasure = false }, Modifier.heightIn(min = 48.dp)) { Text("Seguir midiendo") } })
    // ¿A qué informe va? (varios abiertos o ninguno).
    reportAsk?.let { a ->
        OpenReportDialog(a.open, a.what, onPick = { r -> reportAsk = null; a.run(r) }, onCancel = { reportAsk = null })
    }

    ui.adding?.let { k ->
        val title = when (k) {
            Kind.ROAD -> "Nueva calzada"; Kind.WALK -> "Nuevo andén"; Kind.AXIS -> "Nuevo eje (alineamiento)"; Kind.FOOTING -> "Nueva zapata"
            Kind.COLUMN -> "Nueva columna"; Kind.BEAM -> "Nueva viga"; Kind.PEDESTAL -> "Nuevo pedestal"; Kind.PIT -> "Nueva caja o pozo"
            else -> "Nuevo lote (rectángulo)"
        }
        val t = ed.template?.takeIf { it.kind == k && ed.tool == k } ?: ed.defaults(k)
        ElDialog(t, title, "Dibujar", onOk = { e ->
            ui.adding = null
            // 2D o 3D escogido al ponerlo: queda para los que siguen (lo mismo que «Bloques › Poner en 3D»).
            if (Solids.takes(k) && e.solid != ed.solid3d) { ed.solid3d = e.solid; SketchPrefs.update(ctx) { it.copy(blocks3d = e.solid) } }
            ed.retemplate(e)
        }, onCancel = { ui.adding = null })
    }
    ed.ask?.let { e ->
        val c = remember(e) { ed.sk.chainage(e.pts[0])?.second?.takeIf { it.within } }
        ElDialog(e, if (e.kind == Kind.POINT) "Nuevo punto" else "Nuevo texto", "Poner",
            onOk = { n -> ed.ask = null; ed.add(n, keepTool = n.kind == Kind.POINT) }, onCancel = { ed.ask = null },
            calc = remember(e) { ed.sk.chainageText(e.pts[0]) }, calcK = c?.k)
    }
    ui.editing?.let { e ->
        val c = remember(e) { ed.sk.chainage(e.pts[0])?.second?.takeIf { it.within } }
        ElDialog(e, "Medidas: " + e.name.ifBlank { e.kind.label }, "Guardar", onOk = { n -> ui.editing = null; ed.update(n) }, onCancel = { ui.editing = null },
            calc = remember(e) { ed.sk.chainageText(e.pts[0]) }, calcK = c?.k)
    }
    if (ui.sheetOpen) {
        val groups = vm.groups.collectAsStateCompat()
        val co = remember { CompanyStore.load(ctx) }
        // Entidad, contrato y demás del último esquema del mismo proyecto (para no escribirlos otra vez).
        val prev by produceState<Pair<Boolean, PlanInfo?>>(false to null) {
            value = true to withContext(Dispatchers.IO) {
                runCatching { SketchStore.list(ctx).firstOrNull { it.id != ed.sk.id && it.project.trim().equals(ed.sk.project.trim(), true) }?.plan }.getOrNull()
            }
        }
        // Si se cambia el proyecto escrito, el esquema pasa al proyecto que se llame así (o a ninguno).
        if (prev.first) PlanInfoDialog(ed.sk, co.author, co.name, groups.map { it.name }, prev.second,
            onOk = { n -> ui.sheetOpen = false
                ed.commit(if (n.project.trim() == ed.sk.project.trim()) n else n.copy(groupId = SketchLinks.byName(n.project, groups))) },
            onCancel = { ui.sheetOpen = false })
    }
    if (ui.crsOpen) {
        val suggest = if (ed.sk.geo) ed.center().let { c -> Proj.zoneFor(Proj.inverse(ed.sk.crs, c.x, c.y)[1]) } else null
        CrsDialog(ed.sk.epsg, suggest, onPick = { ui.crsOpen = false; ed.setCrs(it) }, onCancel = { ui.crsOpen = false })
    }
    if (ui.helpOpen) SketchHelpDialog { ui.helpOpen = false }
    if (discardAsk) AlertDialog(onDismissRequest = { discardAsk = false }, title = { Text("¿Descartar el trazo?") },
        text = { Text("Tiene ${ed.draft.size} " + (if (ed.draft.size == 1) "punto" else "puntos") + " y le falta al menos otro para terminarlo.") },
        confirmButton = { TextButton(onClick = { discardAsk = false; ed.cancel() }) { Text("Descartar") } },
        dismissButton = { TextButton(onClick = { discardAsk = false }) { Text("Seguir dibujando") } })
    if (ui.offAsk) AlertDialog(onDismissRequest = { ui.offAsk = false }, title = { Text("¿Quitar el mapa?") },
        text = { Text("El dibujo queda en metros locales y el DXF ya no sale en coordenadas. Se puede deshacer.") },
        confirmButton = { TextButton(onClick = { ui.offAsk = false; ed.toLocal() }) { Text("Quitar el mapa") } },
        dismissButton = { TextButton(onClick = { ui.offAsk = false }) { Text("Cancelar") } })
    if (ui.goOpen) GoToDialog(ed.sk, site?.pins, site?.items ?: emptyList(), onGo = { lat, lon, at ->
        ui.goOpen = false; ed.mark = at; ed.port.goTo(lat, lon)
    }, onCancel = { ui.goOpen = false })
    // «Al informe» (0.23, diseño p29): solo con el plano emitido sin cambios; va como plano (la revisión emitida) al informe abierto.
    val issuedClean = ed.sk.issued != null && !state.second
    if (ui.exportOpen) ExportSheet(ed.sk, onSheet = { ui.exportOpen = false; ui.sheetOpen = true }, onClose = { ui.exportOpen = false },
        onReport = if (!issuedClean) null else ({
            val s = ed.sk
            toReport("el plano") { rep -> ui.exportOpen = false; vm.addSketch(rep.id, s); vm.message = "Plano en «${rep.title}»" }
        }))
    if (ui.statusOpen) PlanStatusDialog(vm, ed.sk, onIssue = { ui.statusOpen = false; ui.issueOpen = true }, onClose = { ui.statusOpen = false })
    if (ui.issueOpen) {
        val next = rememberNextRev(ed.sk)
        IssueDialog(ed.sk, next, onIssue = { purpose, desc ->
            ui.issueOpen = false
            val s = ed.sk
            scope.launch { issueNow(vm, ctx, s, purpose, desc)?.let { e -> ed.reset(e); vm.message = "Emitido: Rev ${e.issued?.rev}. Ya se puede meter en un informe." } }
        }, onCancel = { ui.issueOpen = false })
    }
    if (ui.settingsOpen) ModalBottomSheet(onDismissRequest = { ui.settingsOpen = false }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Text("Configuración del editor", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
            SketchSettingsList(if (ed.sk.geo) ed.sk.crs else null, onChangeCrs = { ui.settingsOpen = false; ui.crsOpen = true })
        }
    }
    val importBlocks = rememberBlockImport { vm.message = it }
    LaunchedEffect(ui.importAsk) { if (ui.importAsk) { ui.importAsk = false; importBlocks() } }
    if (ui.snapsOpen) ModalBottomSheet(onDismissRequest = { ui.snapsOpen = false }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) { SnapsSection() }
    }
    if (ui.libraryOpen) ModalBottomSheet(onDismissRequest = { ui.libraryOpen = false }) {
        Text("Biblioteca de bloques", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.8f)) {
            BlocksSection(onInsert = { b -> ui.libraryOpen = false; ed.pick(Kind.INSERT, BlockLib.template(b)) }, onMsg = { vm.message = it })
        }
    }
    EdDialogs(ui)
    PlanDialogs(ed, plan) { twoPoints() }
    if (plan.missingSheet) PlanMissingSheet(ed, plan) { vm.message = it }
    if (plan.sheet) PlanSheet(ed, plan, onReplace = { askPlan() })
    // «Capas» de la bandeja o de la cinta (0.23): la hoja de capas sola; con el panel del plano abierto, ese la pone encima.
    else if (plan.layers) PlanLayersSheet(ed, plan)
    if (plan.system) PlanSystemDialog(ed, plan, me, onPoints = { twoPoints() })
    if (plan.clipAsk) PlanClipDialog(plan) { shape -> startClip(ed, plan, shape, scope) { vm.message = it } }
    // 0.25.0: «Dónde estás» y lo tocado en un plano LandXML.
    if (whereOpen && view) WhereSheet(meAt, whereBusy, meAt?.plan ?: "", whereError) { whereOpen = false }
    LaunchedEffect(view) { if (!view) { tapHit = null; whereOpen = false } }
    tapHit?.takeIf { view }?.let { h -> TapSheet(h, planLand?.let { co.buildlog.app.sketch.landxml.LandEdits.touches(it, h, ed.sk.base?.edits.orEmpty()) } == true, onAxis = { i -> tapHit = null; design = DesignStart(axis = i) }, onEdit = { tapHit = null; landEdit = it }) { tapHit = null } }
}

/** Botón chico de la barra de arriba (dibujo de 22 dp). */
@Composable
private fun TopIcon(glyph: String, what: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier.size(40.dp).semantics { contentDescription = what }, enabled = enabled) {
        SketchGlyph(glyph, Modifier.size(22.dp), if (enabled) LocalContentColor.current else LocalContentColor.current.copy(alpha = 0.38f))
    }
}

/** Etiqueta chica encima del dibujo (sistema, centro, sin internet). */
@Composable
private fun Chip(text: String, onClick: () -> Unit) {
    Text(text, Modifier.padding(start = 8.dp, top = 6.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
        .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, maxLines = 2,
        overflow = TextOverflow.Ellipsis)
}

/** Lo que se está haciendo, en corto (sin las frases de ayuda, que van en Configuración › Tutorial). */
private fun short(ed: Ed): String {
    val k = ed.tool
    val n = ed.draft.size
    return when {
        ed.picker != null && k == null -> ed.pickText
        ed.placing -> "Mueve el mapa hasta donde va el dibujo"
        ed.moveAll -> "Mover todo: arrastra con un dedo"
        k != null -> (when {
            k == Kind.PLINE && ed.shape == Ed.Shape.RECT2 -> "Rectángulo"
            k == Kind.PLINE && ed.shape == Ed.Shape.POLYGON -> "Polígono de ${ed.sides} lados"
            ed.chain == Ed.Chain.CONT -> "Cotas continuas"
            ed.chain == Ed.Chain.BASE -> "Cotas desde una línea base"
            else -> k.label
        }) + (if (n > 0) " · $n " + (if (n == 1) "punto" else "puntos") else "") + (if (ed.hand) " · moviendo la vista" else "")
        ed.many -> "${ed.picked.size} escogidos"
        else -> ed.selected()?.let { it.name.ifBlank { it.kind.label } } ?: ""
    }
}

/**
 * Arriba del dibujo, solo cuando hay algo en curso: qué se está haciendo (o la frase de ayuda, si está puesta en Configuración ›
 * Tutorial) y sus botones chicos (Listo, Cerrar, Quitar punto, Medidas, Cancelar…).
 */
@Composable
private fun StatusStrip(ed: Ed, ui: EdUi, me: Location?, onTemplate: (Kind) -> Unit) {
    val ctx = LocalContext.current
    val k = ed.tool
    val sel = ed.selected()
    if (ed.picker == null && !ed.placing && k == null && !ed.moveAll && sel == null && !ed.many) return
    val text = if (Tips.on(ctx, Tips.K.PHRASES)) ed.phrase() else short(ed)
    Surface(color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f), shape = RoundedCornerShape(bottomEnd = 12.dp),
        modifier = Modifier.coach("sk_help")) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                when {
                    ed.picker != null && k == null -> {
                        ed.pickDone?.let { done -> Mini("Listo", primary = true, enabled = ed.pickCanDone, onClick = done) }
                        ed.pickUndo?.let { undo -> Mini("Quitar punto", onClick = undo) }
                        Mini("Cancelar") { ed.pickCancel?.invoke() }
                    }
                    ed.placing -> {
                        Mini("Poner aquí", primary = true) { ed.placeHere() }
                        Mini("Cancelar") { ed.placing = false }
                    }
                    k != null -> {
                        if (k.multi) {
                            Mini("Listo", primary = true, enabled = ed.canFinish) { ed.finish() }
                            if (k == Kind.PLINE && ed.shape == Ed.Shape.FREE) Mini("Cerrar", enabled = Geom.clean(ed.draft).size >= 3) { ed.finish(close = true) }
                        }
                        if (ed.draft.isNotEmpty() && k != Kind.FREE) Mini("Quitar punto") { ed.undo() }
                        if (k.predefined || k == Kind.CLOUD) Mini("Medidas") { onTemplate(k) }
                        if (k == Kind.POINT && ed.sk.geo && me != null) Mini("Donde estoy") {
                            val en = Proj.forward(ed.sk.crs, me.latitude, me.longitude)
                            ed.placeAt(P(en[0], en[1]))
                        }
                        Mini("Cancelar") { ed.cancel() }
                    }
                    ed.moveAll -> Mini("Listo", primary = true) { ed.moveAll = false }
                    ed.many -> {
                        Mini("Mover") { ui.move(false) }
                        Mini("Copiar") { ui.move(true) }
                        Mini("Borrar") { ed.deleteTargets() }
                        Mini("Propiedades") { if (ed.targets().isNotEmpty()) ui.propsOpen = true }
                        Mini("Soltar") { ed.clearPick() }
                    }
                    sel != null -> {
                        if (sel.kind.predefined || sel.kind.written || sel.kind == Kind.POINT || sel.kind == Kind.CLOUD || sel.kind == Kind.AXIS)
                            Mini("Medidas", primary = true) { ui.editing = sel }
                        Mini("Mover") { ui.move(false) }
                        Mini("Propiedades") { ui.propsOpen = true }
                        Mini("Borrar") { ed.deleteSel() }
                        Mini("Soltar") { ed.sel = null }
                    }
                }
            }
        }
    }
}

/** El dibujo: cuadrícula, elementos, lo que se está dibujando, lo escogido y la ubicación. Recibe los toques. */
@Composable
private fun Drawing(ed: Ed, me: Location?, opts: SketchPrefs.Opts, fillGhost: Boolean = false) {
    val shown = ed.shown
    // «Nombres y medidas» apagado: sin los letreros de los elementos (quedan los textos, las cotas, la anotación y la marquilla).
    val prims = remember(shown, opts.names) {
        val all = ed.prims()
        if (opts.names) all else all.filter { it !is PText || it.layer.name in KEEP_TEXT }
    }
    // Rellenos suaves de calzadas y andenes («Estilo visual › Rellenos»).
    val fills = remember(shown, opts.fills) {
        if (!opts.fills) emptyList() else shown.els.filter { e -> shown.layers.none { l -> !l.on && l.name == e.layer.ifEmpty { Layers.main(e.kind).name } } }
            .mapNotNull { e -> Shapes.fill(e)?.let { (if (e.kind == Kind.ROAD) 0x33607D8B else 0x2E8D6E63) to it } }
    }
    val dark = opts.bg == SketchPrefs.Bg.DARK
    // Los bloques en 3D (0.19.0) de las capas que se ven.
    val solids = remember(shown) {
        shown.els.filter { e -> e.solid && shown.layers.none { l -> !l.on && l.name == e.layer.ifEmpty { Layers.main(e.kind).name } } }
    }
    val label = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER } }
    Canvas(Modifier.fillMaxSize().pointerInput(ed) {
        // Lo que hace cada dedo lo decide el editor ([Ed.down], [Ed.touches]; se prueba en el PC con DosDedosTest).
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            ed.down(down.position)
            do {
                val ev = awaitPointerEvent()
                ed.touches(ev.changes.map { Touch(it.position, it.previousPosition, it.pressed, it.previousPressed) })
                ev.changes.forEach { it.consume() }
            } while (ev.changes.any { it.pressed })
        }
    }) {
        val v = ed.view
        val dp = density
        drawIntoCanvas { c ->
            val cv = c.nativeCanvas
            if (opts.grid) grid(cv, ed, size.width, size.height, ed.showMap, dark)
            if (fills.isNotEmpty()) {
                val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                for ((col, pts) in fills) {
                    if (v.persp && pts.any { v.w(it) < View2D.MIN_W }) continue
                    val path = android.graphics.Path()
                    pts.forEachIndexed { i, q -> if (i == 0) path.moveTo(v.sx(q), v.sy(q)) else path.lineTo(v.sx(q), v.sy(q)) }
                    path.close(); fp.color = col; cv.drawPath(path, fp)
                }
            }
            val sel = shown.els.firstOrNull { it.id == ed.sel }
            if (sel != null) SketchDraw.draw(cv, Shapes.of(sel), v, dp, tint = 0x664FC3F7, extraWidth = 8 * dp)
            // Lo escogido con «Escoger varios»: resaltado en naranja.
            if (ed.picked.isNotEmpty()) for (e in shown.els) if (e.id in ed.picked) SketchDraw.draw(cv, Shapes.of(e), v, dp, tint = 0x77FF9800, extraWidth = 7 * dp)
            SketchDraw.draw(cv, prims, v, dp, faded = ed.placing, dark = dark)
            if (solids.isNotEmpty()) Solids.draw(cv, solids, v, dp, dark)
            val dot = Paint(Paint.ANTI_ALIAS_FLAG)
            // Lo que marca un comando o una medida (punteado): el tramo medido, el área, el eje del espejo.
            val gh = ed.ghost
            if (gh.isNotEmpty()) {
                // El área de Medir (0.23): rellena en naranja suave.
                if (fillGhost && gh.size >= 4 && (!v.persp || gh.all { v.w(it) >= View2D.MIN_W })) {
                    val path = android.graphics.Path()
                    gh.forEachIndexed { i, q -> if (i == 0) path.moveTo(v.sx(q), v.sy(q)) else path.lineTo(v.sx(q), v.sy(q)) }
                    path.close(); dot.style = Paint.Style.FILL; dot.color = 0x33E65100; cv.drawPath(path, dot)
                }
                dot.style = Paint.Style.STROKE; dot.strokeWidth = 2 * dp; dot.color = 0xFFE65100.toInt()
                dot.pathEffect = android.graphics.DashPathEffect(floatArrayOf(8 * dp, 5 * dp), 0f)
                for (i in 1 until gh.size) v.clip(gh[i - 1], gh[i])?.let { (a, b) -> cv.drawLine(v.sx(a), v.sy(a), v.sx(b), v.sy(b), dot) }
                dot.pathEffect = null; dot.style = Paint.Style.FILL
                for (q in gh) if (!v.persp || v.w(q) >= View2D.MIN_W) cv.drawCircle(v.sx(q), v.sy(q), 4 * dp, dot)
            }
            // Lo que se está dibujando (más claro) y la medida del tramo.
            val k = ed.tool
            val f = ed.finger
            if (k != null) {
                val pts = ed.draft + listOfNotNull(f)
                val t = ed.template?.takeIf { it.kind == k } ?: ed.defaults(k)
                if (pts.size >= (if (k.single) 1 else 2)) SketchDraw.draw(cv, Shapes.of(t.copy(pts = pts)), v, dp, faded = true)
                dot.color = 0xFF1565C0.toInt()
                for (q in ed.draft) cv.drawCircle(v.sx(q), v.sy(q), 5 * dp, dot)
                if (f != null && ed.draft.isNotEmpty() && !k.single) {
                    val a = ed.draft.last()
                    val l = (f - a).len()
                    if (l > 0) {
                        label.textSize = 14 * dp
                        val mx = (v.sx(a) + v.sx(f)) / 2; val my = (v.sy(a) + v.sy(f)) / 2 - 10 * dp
                        val s = ed.unit.fmt(l, 1)
                        label.style = Paint.Style.STROKE; label.strokeWidth = 4 * dp; label.color = android.graphics.Color.WHITE
                        cv.drawText(s, mx, my, label)
                        label.style = Paint.Style.FILL; label.color = 0xFF0D47A1.toInt()
                        cv.drawText(s, mx, my, label)
                    }
                }
            }
            // El dedo: una mira para ver dónde queda el punto (verde si se pegó a otro punto).
            if (f != null) {
                val x = v.sx(f); val y = v.sy(f)
                dot.style = Paint.Style.STROKE; dot.strokeWidth = 2 * dp
                dot.color = if (ed.snapped != null) 0xFF2E7D32.toInt() else 0xFF1565C0.toInt()
                cv.drawCircle(x, y, 16 * dp, dot)
                cv.drawLine(x - 26 * dp, y, x - 8 * dp, y, dot); cv.drawLine(x + 8 * dp, y, x + 26 * dp, y, dot)
                cv.drawLine(x, y - 26 * dp, x, y - 8 * dp, dot); cv.drawLine(x, y + 8 * dp, x, y + 26 * dp, dot)
                // Cursor separado (0.19.0): una línea fina del dedo a la mira.
                ed.fingerPx?.let { fp ->
                    dot.strokeWidth = 1.2f * dp; dot.color = 0x991565C0.toInt()
                    dot.pathEffect = android.graphics.DashPathEffect(floatArrayOf(6 * dp, 5 * dp), 0f)
                    cv.drawLine(fp.x, fp.y, x, y + 16 * dp, dot)
                    dot.pathEffect = null
                    dot.style = Paint.Style.FILL; cv.drawCircle(fp.x, fp.y, 4 * dp, dot); dot.style = Paint.Style.STROKE
                }
                // A qué se pegó (como las marcas de AutoCAD): el dibujo de su tipo y su nombre.
                ed.snapMode?.let { m ->
                    dot.strokeWidth = 2.2f * dp; dot.color = 0xFF2E7D32.toInt()
                    snapMark(cv, m, x, y, 9 * dp, dot)
                    label.textSize = 12 * dp; label.textAlign = Paint.Align.LEFT
                    label.style = Paint.Style.STROKE; label.strokeWidth = 4 * dp; label.color = android.graphics.Color.WHITE
                    cv.drawText(m.label, x + 20 * dp, y - 18 * dp, label)
                    label.style = Paint.Style.FILL; label.color = 0xFF1B5E20.toInt()
                    cv.drawText(m.label, x + 20 * dp, y - 18 * dp, label)
                    label.textAlign = Paint.Align.CENTER
                }
                dot.style = Paint.Style.FILL
            }
            // Los círculos del elemento escogido: los blancos cambian su forma; el azul con flechas lo mueve entero.
            if (sel != null) {
                for (q in ed.handles(sel)) {
                    dot.style = Paint.Style.FILL; dot.color = android.graphics.Color.WHITE
                    cv.drawCircle(v.sx(q), v.sy(q), 9 * dp, dot)
                    dot.style = Paint.Style.STROKE; dot.strokeWidth = 2.5f * dp; dot.color = 0xFF1565C0.toInt()
                    cv.drawCircle(v.sx(q), v.sy(q), 9 * dp, dot)
                    dot.style = Paint.Style.FILL
                }
                val m = ed.moveHandle(sel)
                val x = v.sx(m); val y = v.sy(m)
                dot.style = Paint.Style.FILL; dot.color = 0xFF1565C0.toInt()
                cv.drawCircle(x, y, 12 * dp, dot)
                dot.style = Paint.Style.STROKE; dot.strokeWidth = 2f * dp; dot.color = android.graphics.Color.WHITE
                cv.drawCircle(x, y, 12 * dp, dot)
                val a = 7 * dp; val t = 2.5f * dp
                cv.drawLine(x - a, y, x + a, y, dot); cv.drawLine(x, y - a, x, y + a, dot)
                for ((sx, sy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) {
                    val tx = x + sx * a; val ty = y + sy * a
                    cv.drawLine(tx, ty, tx - sx * t + sy * t, ty - sy * t + sx * t, dot); cv.drawLine(tx, ty, tx - sx * t - sy * t, ty - sy * t - sx * t, dot)
                }
                dot.style = Paint.Style.FILL
            }
            // El sitio buscado con «Ir a…»: cruz roja.
            ed.mark?.let { q ->
                val x = v.sx(q); val y = v.sy(q)
                dot.style = Paint.Style.STROKE; dot.strokeWidth = 3f * dp; dot.color = 0xFFD32F2F.toInt()
                cv.drawCircle(x, y, 10 * dp, dot)
                cv.drawLine(x - 20 * dp, y, x + 20 * dp, y, dot); cv.drawLine(x, y - 20 * dp, x, y + 20 * dp, dot)
                dot.style = Paint.Style.FILL
            }
            // Mi ubicación: punto azul con el círculo de precisión.
            if (me != null && ed.showMap) {
                val en = Proj.forward(shown.crs, me.latitude, me.longitude)
                val p = P(en[0], en[1])
                val x = v.sx(p); val y = v.sy(p)
                dot.style = Paint.Style.FILL; dot.color = 0x302196F3
                cv.drawCircle(x, y, maxOf((me.accuracy * v.ppm).toFloat(), 8 * dp), dot)
                dot.color = android.graphics.Color.WHITE; cv.drawCircle(x, y, 8 * dp, dot)
                dot.color = 0xFF2196F3.toInt(); cv.drawCircle(x, y, 6 * dp, dot)
            }
            // La lupa (Herramienta › Lupa): con el dedo en la pantalla, lo que hay bajo él tres veces más grande, en la esquina
            // de arriba contraria al dedo (el dedo tapa el punto que se pone).
            // También al escoger los puntos de un comando (medir, cotas de los comandos, escalar…), no solo al dibujar (0.19.0).
            if (f != null && (k != null || ed.picker != null) && opts.magnifier) {
                val fx = v.sx(f); val fy = v.sy(f)
                val r = 56 * dp
                val lx = if (fx > size.width / 2) r + 10 * dp else size.width - r - 10 * dp
                val ly = ed.topInset + r + 10 * dp
                val lv = v.zoomedAt(fx, fy, 3.0, lx, ly)
                cv.save()
                val clip = android.graphics.Path().apply { addCircle(lx, ly, r, android.graphics.Path.Direction.CW) }
                cv.clipPath(clip)
                cv.drawColor(if (dark) android.graphics.Color.BLACK else if (ed.showMap) 0xF0FFFFFF.toInt() else 0xFFF7F6F0.toInt())
                SketchDraw.draw(cv, prims, lv, dp, dark = dark)
                if (k != null) {
                    val t = ed.template?.takeIf { it.kind == k } ?: ed.defaults(k)
                    val pts = ed.draft + f
                    if (pts.size >= (if (k.single) 1 else 2)) SketchDraw.draw(cv, Shapes.of(t.copy(pts = pts)), lv, dp, faded = true)
                }
                cv.restore()
                dot.style = Paint.Style.STROKE; dot.strokeWidth = 2 * dp
                dot.color = 0xFF1565C0.toInt(); cv.drawCircle(lx, ly, r, dot)
                dot.color = if (ed.snapped != null) 0xFF2E7D32.toInt() else 0xFF1565C0.toInt()
                cv.drawLine(lx - 12 * dp, ly, lx + 12 * dp, ly, dot); cv.drawLine(lx, ly - 12 * dp, lx, ly + 12 * dp, dot)
                dot.style = Paint.Style.FILL
            }
        }
    }
}

/** La marca de un imán (como en AutoCAD) centrada en ([x], [y]), de medio lado [s]. */
private fun snapMark(cv: android.graphics.Canvas, m: Snap, x: Float, y: Float, s: Float, p: Paint) {
    p.style = Paint.Style.STROKE
    when (m) {
        Snap.END -> cv.drawRect(x - s, y - s, x + s, y + s, p)
        Snap.MID -> { val path = android.graphics.Path().apply { moveTo(x, y - s); lineTo(x + s, y + s * 0.8f); lineTo(x - s, y + s * 0.8f); close() }; cv.drawPath(path, p) }
        Snap.CENTER -> cv.drawCircle(x, y, s, p)
        Snap.INT -> { cv.drawLine(x - s, y - s, x + s, y + s, p); cv.drawLine(x - s, y + s, x + s, y - s, p) }
        Snap.PERP -> { cv.drawLine(x - s, y + s, x + s, y + s, p); cv.drawLine(x - s, y + s, x - s, y - s, p); cv.drawLine(x - s, y, x, y, p); cv.drawLine(x, y, x, y + s, p) }
        Snap.TAN -> { cv.drawCircle(x, y, s * 0.75f, p); cv.drawLine(x - s, y - s * 0.75f, x + s, y - s * 0.75f, p) }
        Snap.QUAD -> { val path = android.graphics.Path().apply { moveTo(x, y - s); lineTo(x + s, y); lineTo(x, y + s); lineTo(x - s, y); close() }; cv.drawPath(path, p) }
        Snap.NODE -> { cv.drawCircle(x, y, s, p); cv.drawLine(x - s * 0.7f, y - s * 0.7f, x + s * 0.7f, y + s * 0.7f, p); cv.drawLine(x - s * 0.7f, y + s * 0.7f, x + s * 0.7f, y - s * 0.7f, p) }
        Snap.NEAR -> { val path = android.graphics.Path().apply { moveTo(x - s, y - s); lineTo(x + s, y - s); lineTo(x - s, y + s); lineTo(x + s, y + s); close() }; cv.drawPath(path, p) }
    }
}

/** Los letreros que quedan con «Nombres y medidas» apagado. */
private val KEEP_TEXT = setOf(Layers.TEXTO.name, Layers.COTA.name, Layers.ANOTACION.name, Layers.MARQUILLA.name)

/** Cuadrícula en metros (líneas más fuertes cada cuatro o cinco cuadros). */
private fun grid(cv: android.graphics.Canvas, ed: Ed, w: Float, h: Float, onMap: Boolean, dark: Boolean = false) {
    val v = ed.view
    val (minor, major) = ed.grid()
    val cs = listOf(v.world(0f, 0f), v.world(w, 0f), v.world(0f, h), v.world(w, h))
    val x0 = cs.minOf { it.x }; val x1 = cs.maxOf { it.x }
    val y0 = cs.minOf { it.y }; val y1 = cs.maxOf { it.y }
    if ((x1 - x0) / minor > 400 || (y1 - y0) / minor > 400) return
    val thin = Paint().apply { strokeWidth = 1f; color = if (dark) 0x26FFFFFF else if (onMap) 0x26000000 else 0x1A000000 }
    val thick = Paint().apply { strokeWidth = 1.5f * ed.dp; color = if (dark) 0x44FFFFFF else if (onMap) 0x44000000 else 0x33000000 }
    fun major(t: Double) = abs(t / major - round(t / major)) < 1e-6
    val kx = ceil(x0 / minor).toLong(); val nx = floor(x1 / minor).toLong()
    for (i in kx..nx) {
        val x = i * minor
        cv.drawLine(v.sx(P(x, y0)), v.sy(P(x, y0)), v.sx(P(x, y1)), v.sy(P(x, y1)), if (major(x)) thick else thin)
    }
    val ky = ceil(y0 / minor).toLong(); val ny = floor(y1 / minor).toLong()
    for (i in ky..ny) {
        val y = i * minor
        cv.drawLine(v.sx(P(x0, y)), v.sy(P(x0, y)), v.sx(P(x1, y)), v.sy(P(x1, y)), if (major(y)) thick else thin)
    }
}

/** Medidas en vivo (arriba a la izquierda del dibujo). */
@Composable
private fun Measures(ed: Ed, modifier: Modifier) {
    val m = ed.measure() ?: return
    Surface(modifier.widthIn(max = 300.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), tonalElevation = 2.dp) {
        Text(m, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Escala: una barra de medida redonda y el lado del cuadro de la cuadrícula. */
@Composable
private fun ScaleBar(ed: Ed, modifier: Modifier) {
    val dens = LocalDensity.current
    val ppm = ed.view.ppm
    if (!ppm.isFinite() || ppm <= 0) return
    val l = Geom.nice(90 * dens.density / ppm)
    val px = (l * ppm).toFloat()
    Column(modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 3.dp)) {
        Text(Geom.numShort(l) + " m", style = MaterialTheme.typography.labelSmall)
        Box(Modifier.width(with(dens) { px.toDp() }).height(4.dp).background(MaterialTheme.colorScheme.onSurface))
        Text("Cuadro: " + Geom.numShort(ed.grid().first) + " m", style = MaterialTheme.typography.labelSmall)
    }
}

/** Exportar: vista previa con la marquilla, compartir el DXF, el LandXML, la imagen o todo, y guardar el DXF. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(s: Sketch, onSheet: () -> Unit, onClose: () -> Unit, onReport: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val preview by produceState<Bitmap?>(null, s) {
        value = try { withContext(Dispatchers.Default) { SketchDraw.png(SketchFiles.all(ctx, s), 1400) } } catch (e: Exception) { null }
    }
    var busy by remember { mutableStateOf(false) }
    fun run(what: suspend () -> List<java.io.File>) {
        if (busy) return
        busy = true
        scope.launch {
            try { SketchFiles.share(ctx, withContext(Dispatchers.IO) { what().also { SketchFiles.keep(ctx, s, it) } }, s.title) }
            catch (e: Exception) { Toast.makeText(ctx, "No se pudo exportar: ${e.message}", Toast.LENGTH_LONG).show() }
            busy = false
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/dxf")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { try { SketchFiles.copyTo(ctx, SketchFiles.dxf(ctx, s), uri) } catch (e: Exception) { false } }
            Toast.makeText(ctx, if (ok) "DXF guardado" else "No se pudo guardar el DXF", Toast.LENGTH_LONG).show()
        }
    }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Exportar", style = MaterialTheme.typography.titleLarge)
            Hint(if (s.geo) "El DXF va en ${s.crs.label()}, en metros, y lleva ese sistema de coordenadas asignado: al abrirlo, " +
                "AutoCAD y Civil 3D ya saben dónde está. El LandXML trae los ejes como alineamientos y los puntos."
                else "Sin mapa: el DXF va en metros, con coordenadas locales (sin ubicación real).")
            Box(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 340.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant).background(Color.White),
                contentAlignment = Alignment.Center) {
                val b = preview
                if (b != null) Image(b.asImageBitmap(), "Vista previa del plano", Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
                else CircularProgressIndicator()
            }
            val fit = remember(s) { SketchFiles.plan(ctx, s).first }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Plano en ${fit.paper.short}, escala 1:${fit.scale}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                TextButton(onClick = onSheet) { Text("Datos del plano") }
            }
            if (!fit.fits) Text("No cabe a 1:5000 en ${fit.paper.short}: en «Datos del plano» escoge una hoja más grande.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (onReport != null) Button(onClick = onReport, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)) {
                Text("Al informe")
            }
            if (s.geo) Text(if (hasInternet(ctx)) "El PDF y la imagen llevan el mapa de fondo (la vista previa no)."
                else if (SketchMapStyle.hasMap(ctx, false)) "Sin internet el mapa de fondo sale de las zonas descargadas (la vista previa no)."
                else "Sin internet el plano sale sin el mapa de fondo.", style = MaterialTheme.typography.bodySmall)
            if (s.els.isEmpty()) Text("El esquema está vacío: solo saldría la marquilla.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            val hasXml = remember(s) { LandXml.has(s) }
            Button(onClick = { run { listOf(SketchFiles.pdf(ctx, s)) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Compartir el plano en PDF") }
            OutlinedButton(onClick = { run { listOf(SketchFiles.png(ctx, s)) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Compartir el plano como imagen") }
            // Con plano recibido: lo dibujado, en las coordenadas del plano, para pegarlo encima del original.
            s.base?.let { b ->
                Button(onClick = { run { listOf(SketchFiles.dxfForPlan(ctx, s)) } }, enabled = !busy && s.els.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                    Text("DXF para devolver sobre «${b.name}» (solo lo dibujado, en sus coordenadas)")
                }
            }
            OutlinedButton(onClick = { run { listOf(SketchFiles.dxf(ctx, s)) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Compartir DXF (AutoCAD, Civil 3D)") }
            OutlinedButton(onClick = { run { listOf(SketchFiles.landXml(ctx, s)) } }, enabled = !busy && hasXml, modifier = Modifier.fillMaxWidth()) {
                Text("Compartir LandXML (alineamientos y puntos)")
            }
            if (!hasXml) Text("El LandXML lleva los ejes, los ejes de las calzadas y los puntos: este esquema no tiene ninguno.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { run { listOfNotNull(SketchFiles.pdf(ctx, s), SketchFiles.dxf(ctx, s), if (hasXml) SketchFiles.landXml(ctx, s) else null) } },
                enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Compartir todo") }
            OutlinedButton(onClick = { save.launch(SketchFiles.fileName(s) + ".dxf") }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Guardar el DXF en…") }
            TextButton(onClick = { run { listOf(SketchFiles.dxf12(ctx, s)) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("DXF R12, para programas viejos (sin el sistema de coordenadas)")
            }
            if (busy) {
                Text("Armando los archivos…", style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}
