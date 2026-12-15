package co.buildlog.app.ui

import android.content.res.Configuration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import co.buildlog.app.*
import co.buildlog.app.camera.CamPrefs
import co.buildlog.app.camera.CamStart
import co.buildlog.app.photos.DcimNames
import co.buildlog.app.photos.ShotE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fotos que la cámara abierta aún está tomando (no han llegado a la cola de guardado). Salir de la cámara espera a que lleguen: si
 * la cámara se cierra antes, esas fotos se pierden. (Antes vivía en ModeMenu.kt; la barra de abajo lo usa igual.)
 */
val cameraTaking = MutableStateFlow(0)

/** Los cinco botones de la barra de abajo (0.21). */
enum class BarTab { INICIO, MAPA, FOTO, PLANOS, INFORME }

/**
 * Lo que decide la barra de abajo, sin Android (se prueba en el PC): dónde sale, cuál va escogido, qué abre «Foto» e «Informe» y qué
 * pantallas usan todo el ancho en una tableta.
 */
object AppNav {
    /** Ancho (dp) desde el que la barra pasa a una columna a la izquierda; acostado también (A13). */
    const val WIDE_DP = 600
    /** Ancho máximo (dp) de las listas y formularios en una tableta; van centrados. */
    const val MAX_WIDTH_DP = 840

    /** Dónde sale la barra: Inicio, proyecto, informe, hallazgos, mapa y Planos. En lo demás no (cámara, visor, anotador, PDF…). */
    fun showsBar(s: Screen): Boolean = when (s) {
        Screen.Home, is Screen.Group, is Screen.Report, is Screen.Findings, Screen.Map, Screen.Sketches, Screen.Reports -> true
        else -> false
    }

    /** Cuál va escogido; nulo si la barra no sale. Inicio, proyecto y hallazgos son del Inicio. */
    fun selected(s: Screen): BarTab? = when (s) {
        Screen.Home, is Screen.Group, is Screen.Findings -> BarTab.INICIO
        Screen.Map -> BarTab.MAPA
        Screen.Sketches -> BarTab.PLANOS
        is Screen.Report, Screen.Reports -> BarTab.INFORME
        else -> null
    }

    /** Pantallas que usan todo el ancho en una tableta: el mapa (también el de un informe), la cámara, el anotador y el plano abierto. */
    fun fullWidth(s: Screen): Boolean = when (s) {
        Screen.Map, is Screen.ReportMap, is Screen.Camera, is Screen.Annotate, is Screen.SketchEdit -> true
        else -> false
    }

    /** La barra va en una columna a la izquierda: tableta (ancho de 600 dp o más) o teléfono acostado. */
    fun sideBar(widthDp: Int, landscape: Boolean) = landscape || widthDp >= WIDE_DP

    /** La cámara que abre «Foto»: la del informe si la pantalla abierta es un informe abierto (no cerrado ni borrado); si no, la del modo Foto. */
    fun cameraFor(s: Screen, reports: List<ReportE>): Screen.Camera {
        val r = (s as? Screen.Report)?.let { open -> reports.firstOrNull { it.id == open.id } }
        return Screen.Camera(if (r != null && !r.closed && r.deletedAt == 0L) r.id else 0L)
    }

    /** Carpeta de DCIM/BuildLog de [g], la que la cámara del modo Foto escoge hoy (también con el nombre de antes de renombrar). */
    fun folderOf(g: GroupE, groups: List<GroupE>, shots: List<ShotE>): String {
        val moved = DcimNames.renamed(shots, groups)
        val folders = shots.map { it.folder }.distinct().filter { DcimNames.key(it) !in moved }
        return DcimNames.projects(groups.map { it.name }, folders).firstOrNull { DcimNames.key(it.label) == DcimNames.key(g.name) }?.folder
            ?: DcimNames.folder(g.name)
    }

    /** El informe escogido en la cámara del modo Foto ([saved]) solo se queda si es del proyecto [project]; si no, 0 (ninguno). */
    fun keepReport(saved: Long, reports: List<ReportE>, project: Long): Long =
        if (reports.any { it.id == saved && it.groupId == project }) saved else 0L

    /** El proyecto de la lista «Informes» de la barra: el actual; si no hay (nunca se abrió uno), el más nuevo; 0 = no hay proyectos. */
    fun projectForNew(current: Long, groups: List<GroupE>): Long =
        Current.valid(current, groups).takeIf { it > 0 } ?: groups.filter { it.deletedAt == 0L }.maxByOrNull { it.createdAt }?.id ?: 0L
}

private val BAR_HEIGHT = 74.dp
private val FOTO_SIZE = 60.dp
private val FOTO_OVER = 22.dp
private val SIDE_WIDTH = 78.dp

/**
 * Cuánto sobresale el botón Foto sobre el contenido: 22 dp con la barra abajo; 0 en columna a la izquierda o sin barra. Lo que va
 * pegado abajo (fila del informe, botones flotantes, barra de escoger) se sube esto para que el círculo no lo tape.
 */
val LocalBarOverlap = compositionLocalOf { 0.dp }

/** Espera la cola de fotos de la cámara (a lo sumo 5 s) y hace [block]; si no hay fotos en camino, lo hace ya. */
private fun MainVm.afterShots(block: () -> Unit) {
    if (cameraTaking.value == 0) { block(); return }
    viewModelScope.launch { withTimeoutOrNull(5000) { cameraTaking.first { it == 0 } }; block() }
}

/**
 * El marco de las pantallas (0.21): la barra de abajo (a la izquierda en tableta o acostado), el ancho máximo de las listas en una
 * tableta y los bordes del teléfono. Va una sola vez, en MainActivity, y es lo que antes hacía el botón redondo de los modos.
 */
@Composable
fun AppFrame(vm: MainVm, cam: Boolean, content: @Composable () -> Unit) {
    val s = vm.screen
    val cfg = LocalConfiguration.current
    val side = AppNav.sideBar(cfg.screenWidthDp, cfg.orientation == Configuration.ORIENTATION_LANDSCAPE)
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    // Con el teclado abierto la barra se esconde (si no, subiría con él y taparía el campo).
    val keyboard = WindowInsets.ime.getBottom(density) > 0
    val bar = AppNav.showsBar(s) && !keyboard
    val navBottom = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    val startInset = with(density) { WindowInsets.safeDrawing.getLeft(density, dir).toDp() }
    val full = AppNav.fullWidth(s)
    val body = when {
        cam -> Modifier
        bar && side -> Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
            .padding(start = SIDE_WIDTH + startInset).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
        bar -> Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
            .padding(bottom = BAR_HEIGHT + navBottom).consumeWindowInsets(WindowInsets.navigationBars)
        else -> Modifier.safeDrawingPadding()
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(body), contentAlignment = Alignment.TopCenter) {
            // Listas y formularios: a lo sumo 840 dp de ancho, centrados. Mapa, cámara, anotador y plano: todo el ancho.
            // Con la barra abajo, el botón Foto sobresale sobre el contenido: las pantallas con algo pegado abajo suben lo mismo.
            CompositionLocalProvider(LocalBarOverlap provides (if (bar && !side) FOTO_OVER else 0.dp)) {
                Box(if (full) Modifier.fillMaxSize() else Modifier.widthIn(max = AppNav.MAX_WIDTH_DP.dp).fillMaxSize()) { content() }
            }
        }
        if (bar) AppBar(vm, AppNav.selected(s), side, navBottom, startInset)
    }
}

/** La barra de abajo: Inicio · Mapa · Foto · Planos · Informe. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BoxScope.AppBar(vm: MainVm, selected: BarTab?, side: Boolean, navBottom: Dp, startInset: Dp) {
    val ctx = LocalContext.current
    val groups = vm.groups.collectAsStateCompat()
    val reports = vm.reports.collectAsStateCompat()
    val shots = vm.shots.collectAsStateCompat()
    val edge = MaterialTheme.colorScheme.outlineVariant

    fun inicio() { if (vm.screen == Screen.Home) BarEvents.homeTop = true else vm.afterShots { vm.home() } }
    fun to(s: Screen) { if (vm.screen != s) vm.afterShots { vm.mode(s) } }
    fun foto(video: Boolean) {
        // Mantener: el modo Foto en Video (video solo existe ahí, sin informe). Tocar: la del informe abierto o la del modo Foto.
        val camera = if (video) Screen.Camera(0) else AppNav.cameraFor(vm.screen, reports)
        if (camera.reportId == 0L) {
            // El proyecto actual ya escogido arriba, con su carpeta de DCIM; el informe escogido se suelta si no es de ese proyecto.
            val g = groups.firstOrNull { it.id == Current.valid(vm.currentProject, groups) }
            if (g != null) {
                CamPrefs.setProject(ctx, AppNav.folderOf(g, groups, shots))
                CamPrefs.setReport(ctx, AppNav.keepReport(CamPrefs.report(ctx), reports, g.id))
            }
        }
        // Solo mantener lo prende; tocar lo apaga (si la cámara no abrió la vez anterior, no queda en Video).
        CamStart.video = video
        vm.afterShots { vm.go(camera) }
    }
    // «Informe»: la lista de informes (0.22, pedido del usuario: antes abría el abierto más reciente).
    fun informe() = to(Screen.Reports)

    if (side) {
        // Acostado o tableta: una columna a la izquierda, con Foto en el medio y del mismo tamaño.
        Column(Modifier.align(Alignment.CenterStart).fillMaxHeight().width(SIDE_WIDTH + startInset).coach("app_bar")
            .background(MaterialTheme.colorScheme.surfaceContainerLowest).drawBehind {
                drawLine(edge, Offset(size.width - 0.5f, 0f), Offset(size.width - 0.5f, size.height), 1.dp.toPx())
            }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            BarItem(BarTab.INICIO, selected, Modifier.weight(1f).widthIn(min = SIDE_WIDTH), onClick = ::inicio)
            BarItem(BarTab.MAPA, selected, Modifier.weight(1f).widthIn(min = SIDE_WIDTH), onClick = { to(Screen.Map) })
            FotoButton(Modifier.padding(vertical = 4.dp), onClick = { foto(false) }, onLongClick = { foto(true) })
            BarItem(BarTab.PLANOS, selected, Modifier.weight(1f).widthIn(min = SIDE_WIDTH), onClick = { to(Screen.Sketches) })
            BarItem(BarTab.INFORME, selected, Modifier.weight(1f).widthIn(min = SIDE_WIDTH), onClick = ::informe)
        }
    } else {
        // Abajo: la barra mide 74 dp y el botón Foto sobresale 22 dp por encima (esa franja es transparente: se ve la pantalla).
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(BAR_HEIGHT + navBottom + FOTO_OVER)) {
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(BAR_HEIGHT + navBottom).coach("app_bar")
                .background(MaterialTheme.colorScheme.surfaceContainerLowest).drawBehind { drawLine(edge, Offset(0f, 0.5f), Offset(size.width, 0.5f), 1.dp.toPx()) }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(bottom = navBottom),
                verticalAlignment = Alignment.CenterVertically) {
                BarItem(BarTab.INICIO, selected, Modifier.weight(1f).fillMaxHeight(), onClick = ::inicio)
                BarItem(BarTab.MAPA, selected, Modifier.weight(1f).fillMaxHeight(), onClick = { to(Screen.Map) })
                Spacer(Modifier.weight(1f))
                BarItem(BarTab.PLANOS, selected, Modifier.weight(1f).fillMaxHeight(), onClick = { to(Screen.Sketches) })
                BarItem(BarTab.INFORME, selected, Modifier.weight(1f).fillMaxHeight(), onClick = ::informe)
            }
            FotoButton(Modifier.align(Alignment.TopCenter), onClick = { foto(false) }, onLongClick = { foto(true) })
        }
    }
}

/** Un botón de la barra (menos Foto): su ícono (en una píldora si es el escogido) y su nombre. */
@Composable
private fun BarItem(tab: BarTab, selected: BarTab?, modifier: Modifier, onClick: () -> Unit) {
    val on = tab == selected
    val color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val name = when (tab) { BarTab.INICIO -> "Inicio"; BarTab.MAPA -> "Mapa"; BarTab.FOTO -> "Foto"; BarTab.PLANOS -> "Planos"; BarTab.INFORME -> "Informe" }
    Column(modifier.defaultMinSize(minHeight = 48.dp).semantics(mergeDescendants = true) { contentDescription = name; role = Role.Tab; this.selected = on }
        .clickable(onClickLabel = name, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(width = 56.dp, height = 30.dp).clip(RoundedCornerShape(15.dp))
            .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent), contentAlignment = Alignment.Center) {
            when (tab) {
                BarTab.INICIO -> Icon(Icons.Default.Home, null, Modifier.size(24.dp), tint = color)
                BarTab.MAPA -> Icon(Icons.Default.Place, null, Modifier.size(24.dp), tint = color)
                BarTab.PLANOS -> Glyph("sketch", Modifier.size(24.dp), color)
                else -> Glyph("report", Modifier.size(24.dp), color)
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(name, color = color, fontSize = 11.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}

/** El botón Foto: círculo naranja de 60 dp con la cámara y «Foto» debajo. Tocar abre la cámara; mantener, directo en Video. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FotoButton(modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Column(modifier.widthIn(min = 72.dp).semantics(mergeDescendants = true) { contentDescription = "Foto. Mantener para video"; role = Role.Button }
        .combinedClickable(onClickLabel = "Abrir la cámara", onLongClickLabel = "Abrir la cámara en video",
            onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() }, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(FOTO_SIZE).shadow(6.dp, CircleShape).background(MaterialTheme.colorScheme.secondary, CircleShape), contentAlignment = Alignment.Center) {
            Glyph("camera", Modifier.size(30.dp), MaterialTheme.colorScheme.onSecondary)
        }
        Spacer(Modifier.height(4.dp))
        Text("Foto", color = StatusColors.fotoLabel(MaterialTheme.colorScheme.surface.luminance() < 0.5f), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
