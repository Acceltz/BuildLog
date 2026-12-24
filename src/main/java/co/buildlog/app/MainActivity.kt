package co.buildlog.app

import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import co.buildlog.app.ui.appColors
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import co.buildlog.app.ui.*
import co.buildlog.app.camera.*
import co.buildlog.app.map.MapScreen
import co.buildlog.app.photos.PhotosScreen

class MainActivity : FragmentActivity() {
    private val vm: MainVm by viewModels()
    override fun onStart() { super.onStart(); AppLock.onStart(this); AppLock.recents(this) }
    override fun onStop() { super.onStop(); AppLock.onStop() }

    /** En la cámara de BuildLog, los botones de volumen toman la foto (y no cambian el volumen). */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val shutter = CamKeys.shutter
        if (shutter != null && (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP)) {
            if (event.repeatCount == 0) shutter()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Un plano (DXF o DWG) que llega de «Abrir con…» o «Compartir» (Archivos, correo, WhatsApp): la lista de esquemas lo revisa y lo abre. */
    private fun takePlan(i: android.content.Intent?) {
        val u = co.buildlog.app.sketch.PlanIntake.uriOf(i) ?: return
        vm.incomingPlan = u
        if (vm.screen != Screen.Sketches) vm.go(Screen.Sketches)
    }

    /** Se tocó la notificación de versión nueva ([UpdateWatch]): Configuración › Actualizaciones la baja. */
    private fun takeUpdate(i: android.content.Intent?) {
        if (i?.getBooleanExtra(UpdateWatch.EXTRA, false) != true) return
        i.removeExtra(UpdateWatch.EXTRA)
        UpdateNotice.fromNotice = true
        val to = Screen.SettingsPart(SettingsPage.UPDATES)
        if (vm.screen != to) vm.go(to)
    }

    /** Se tocó la notificación de un contrato en rojo ([Office]): Inicio › Gerencial. */
    private fun takeOffice(i: android.content.Intent?) {
        if (i?.getBooleanExtra(Office.EXTRA, false) != true) return
        i.removeExtra(Office.EXTRA)
        co.buildlog.app.ui.BarEvents.office = true
        if (vm.screen != Screen.Home) vm.go(Screen.Home)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takePlan(intent)
        takeUpdate(intent)
        takeOffice(intent)
    }

    /** Cualquier toque cuenta para [Dictation.accept] (un dictado que llega tarde no va a otro campo). */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        Dictation.touched = true
        return super.dispatchTouchEvent(ev)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Dictation.touched = false
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Sin espacio en el teléfono la base no abre: en vez de cerrarse, la app lo dice (etapa 3). Con espacio no se prueba nada.
        if (NoSpace.blocks(filesDir.usableSpace) { Db.open(this).openHelper.writableDatabase }) {
            setContent { NoSpaceScreen() }
            return
        }
        // En otro hilo (0.33.2): descifran el código del equipo y escriben en la base de WorkManager, y la pantalla no los espera. Si uno falla, los demás siguen.
        val app = applicationContext
        kotlin.concurrent.thread(name = "al-abrir") {
            listOf<(android.content.Context) -> Unit>(
                Sync::rememberCompany,
                Sync::schedule, // p. ej. tras restaurar una copia con equipo
                DirectoryStore::refresh, // cada vez que abre la app busca el directorio del equipo
                Reminders::schedule, // por si cambió la hora del teléfono o se restauró una copia
                UpdateWatch::schedule, // notificación de versión nueva, también con la app cerrada (0.25.2)
                Office::schedule, // «Gerencial» conectada: unas 4 veces al día (0.33.0)
            ).forEach { try { it(app) } catch (e: Exception) { Support.save(app, e) } }
        }
        if (savedInstanceState == null) { takePlan(intent); takeUpdate(intent); takeOffice(intent) }
        setContent {
            val dark = when (vm.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            // La cámara va sobre negro también detrás de las barras del sistema (con íconos claros).
            val cam = vm.screen is Screen.Camera
            // Íconos de la barra de estado según el tema de la app (no el del teléfono): si no, en «Oscuro» quedarían negros sobre negro.
            LaunchedEffect(dark || cam) {
                val t = android.graphics.Color.TRANSPARENT
                val bars = if (dark || cam) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            MaterialTheme(colorScheme = appColors(dark), typography = AppType) {
                // El fondo va también debajo de la barra de estado y la de navegación (si no, quedan blancas en modo oscuro).
                Surface(Modifier.fillMaxSize(), color = if (cam) Color.Black else MaterialTheme.colorScheme.surface) {
                    // La cámara usa toda la pantalla (detrás de las barras del sistema) y se cuida sola de ellas; las demás van dentro de
                    // AppFrame (bordes del teléfono, barra de abajo, ancho máximo en tableta).
                    Box(Modifier.fillMaxSize()) {
                    BackHandler(enabled = vm.screen != Screen.Home || Coach.tour != null) { if (Coach.tour != null) Coach.stop() else vm.back() }
                    // Cada pantalla guarda su estado (posición de la lista, pestaña…) mientras esté en la pila: al volver de
                    // «Licencias» o de un informe, la pantalla anterior sigue donde estaba.
                    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    // También se guarda si Android cierra la app: si no, los estados de pantallas que ya no están en la pila nunca
                    // se borrarían, y al volver a abrir una de ellas recibiría lo viejo (p. ej. un dictado de antes, C2).
                    val known = androidx.compose.runtime.saveable.rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver(
                        save = { it.toList() }, restore = { it.toMutableSet() })) { mutableSetOf<String>() }
                    val key = vm.screen.toString()
                    // Anotador: la última lista de fotos, fuera del estado de cada pantalla. Al pasar a la foto siguiente la consulta nueva
                    // tarda un instante y, sin esto, la pantalla entera quedaba en blanco (etapa 4). Al salir del anotador se suelta: al volver
                    // a la misma foto salían los dibujos de antes de guardar, y guardar otra vez borraba los últimos (0.33.1).
                    val lastBeside = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<List<ItemE>>(emptyList()) }
                    LaunchedEffect(key) {
                        if (vm.screen !is Screen.Annotate) lastBeside.value = emptyList()
                        val alive = vm.alive().map { it.toString() }.toSet()
                        known.filter { it !in alive }.forEach { holder.removeState(it); known.remove(it) }
                        known += key
                    }
                    AppFrame(vm, cam) { holder.SaveableStateProvider(key) { when (val s = vm.screen) {
                        Screen.Home -> HomeScreen(vm)
                        is Screen.Group -> GroupScreen(vm, s.id)
                        is Screen.Report -> ReportScreen(vm, s.id)
                        is Screen.Annotate -> {
                            // Solo lo de su informe (etapa 3): la foto y sus vecinas para pasar de una a otra.
                            val loaded = co.buildlog.app.ui.rememberDb(s.itemId) { itemsBeside(s.itemId) }
                            androidx.compose.runtime.SideEffect { if (loaded != null) lastBeside.value = loaded }
                            val all = loaded ?: lastBeside.value.takeIf { l -> l.any { it.id == s.itemId } } ?: emptyList()
                            val item = all.firstOrNull { it.id == s.itemId }
                            if (item != null) {
                                val siblings = all.filter { it.type == "photo" }.sortedBy { it.position }
                                // key: cada foto tiene su propio estado (anotaciones, zoom); si no, se arrastraría al pasar a la siguiente.
                                androidx.compose.runtime.key(item.id) {
                                    AnnotateScreen(vm, item, siblings) { id -> vm.replace(Screen.Annotate(id)) }
                                }
                            }
                        }
                        is Screen.Edit -> co.buildlog.app.ui.rememberDb(s.itemId) { liveItem(s.itemId) }?.let { item ->
                            // Un plano (etapa 2) no se edita aquí: se abre su esquema.
                            if (item.type == "sketch") co.buildlog.app.ui.PlanItemRedirect(vm, item)
                            else androidx.compose.runtime.key(item.id) { ItemEditor(vm, item) }
                        }
                        Screen.Templates -> TemplatesScreen(vm)
                        is Screen.Export -> ExportScreen(vm, s.reportId)
                        Screen.Exports -> ExportsScreen(vm)
                        Screen.Team -> TeamScreen(vm)
                        Screen.Settings -> SettingsScreen(vm)
                        is Screen.SettingsPart -> SettingsPartScreen(vm, s.page)
                        is Screen.Findings -> FindingsScreen(vm, s.groupId)
                        is Screen.FindingCard -> FindingScreen(vm, s.itemId)
                        Screen.Reports -> ReportsScreen(vm)
                        is Screen.Camera -> CameraScreen(vm, s.reportId, s.before, s.parent)
                        Screen.Help -> HelpScreen(vm)
                        Screen.About -> AboutScreen(vm)
                        Screen.Privacy -> PrivacyScreen(vm)
                        Screen.Trash -> TrashScreen(vm)
                        Screen.Support -> SupportScreen(vm)
                        Screen.Photos -> PhotosScreen(vm)
                        is Screen.PhotosFor -> PhotosScreen(vm, s.reportId)
                        Screen.Map -> MapScreen(vm)
                        is Screen.ReportMap -> MapScreen(vm, s.reportId)
                        is Screen.Contract -> co.buildlog.app.ui.ContractScreen(vm, s.id)
                        is Screen.ContractPart -> co.buildlog.app.ui.ContractPartScreen(vm, s.id, s.key)
                        Screen.Sketches -> co.buildlog.app.sketch.SketchListScreen(vm)
                        is Screen.SketchEdit -> androidx.compose.runtime.key(s.id) { co.buildlog.app.sketch.SketchEditor(vm, s.id) }
                    } } }
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    androidx.compose.runtime.LaunchedEffect(vm.message) {
                        vm.message?.let { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show(); vm.message = null }
                    }
                    vm.shareNotice?.let { n ->
                        androidx.compose.material3.AlertDialog(onDismissRequest = { vm.shareNotice = null },
                            title = { androidx.compose.material3.Text("Lo que no salió en el PDF") },
                            text = { androidx.compose.material3.Text(n) },
                            confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.shareNotice = null }) { androidx.compose.material3.Text("Entendido") } })
                    }
                }
                CoachOverlay(vm)
                DirectoryGate()
                // Después del desbloqueo: los permisos (la primera vez) y el aviso de versión nueva.
                StartDialogs(vm)
                // La primera vez, el recorrido de primeros pasos (después de los permisos).
                val c0 = androidx.compose.ui.platform.LocalContext.current
                LaunchedEffect(Unit) {
                    val p = c0.getSharedPreferences("app", 0)
                    // Etapa 7: solo si se prendió en Configuración › Tutorial.
                    if (co.buildlog.app.ui.Tips.on(c0, co.buildlog.app.ui.Tips.K.WELCOME) && !p.getBoolean("tourInicio", false)) {
                        while (!StartPerms.done) kotlinx.coroutines.delay(300)
                        p.edit().putBoolean("tourInicio", true).apply()
                        kotlinx.coroutines.delay(600)
                        Coach.start(Tours.all(vm).first(), vm, c0)
                    }
                }
                // De último: su ventana queda encima de los cuadros abiertos (etapa 4, hallazgo 19).
                if (AppLock.locked && AppLock.enabled(this@MainActivity)) LockScreen(this@MainActivity)
                }
            }
        }
    }
}

/** El teléfono no tiene espacio y la base no abre: qué hacer, en vez de cerrarse la app. */
@androidx.compose.runtime.Composable
private fun MainActivity.NoSpaceScreen() {
    // Con los colores y el tema elegido de la app (pendiente de la etapa 3: salía con los de fábrica de Android).
    val theme = getSharedPreferences("app", 0).getString("theme", "system")
    val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = appColors(dark), typography = AppType) {
        Surface(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
                androidx.compose.material3.Text("Sin espacio", style = MaterialTheme.typography.headlineSmall)
                androidx.compose.material3.Text(NoSpace.OPEN + " Tus informes siguen guardados.")
                androidx.compose.material3.Button(onClick = {
                    runCatching { startActivity(android.content.Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }
                }) { androidx.compose.material3.Text("Abrir el almacenamiento del teléfono") }
                androidx.compose.material3.OutlinedButton(onClick = { recreate() }) { androidx.compose.material3.Text("Reintentar") }
            }
        }
    }
}
