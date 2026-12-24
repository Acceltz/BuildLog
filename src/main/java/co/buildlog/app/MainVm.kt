package co.buildlog.app

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.io.File
import co.buildlog.app.camera.*
import co.buildlog.app.photos.PendingShots
import co.buildlog.app.photos.ShotQueue
import co.buildlog.app.photos.ShotSaver

sealed class Screen {
    data object Home : Screen()
    data class Group(val id: Long) : Screen()
    data class Report(val id: Long) : Screen()
    data class Annotate(val itemId: Long) : Screen()
    /** Editor de un texto, foto o tabla. */
    data class Edit(val itemId: Long) : Screen()
    data object Templates : Screen()
    data class Export(val reportId: Long) : Screen()
    data object Exports : Screen()
    data object Team : Screen()
    data object Settings : Screen()
    /** Una parte de Configuración (Fotos, Empresa y firma, PDF…). */
    data class SettingsPart(val page: co.buildlog.app.ui.SettingsPage) : Screen()
    data object Help : Screen()
    data object About : Screen()
    data object Privacy : Screen()
    /** Papelera: carpetas e informes borrados, que se pueden restaurar durante [TRASH_DAYS] días. */
    data object Trash : Screen()
    /** Reportar un problema (en GitHub). */
    data object Support : Screen()
    /** Hallazgos vigentes de un grupo (obra). */
    data class Findings(val groupId: Long) : Screen()
    /** Ficha del hallazgo [itemId] (0.22): antes y después, estado, descripción y seguimiento. */
    data class FindingCard(val itemId: Long) : Screen()
    /** «Informe» de la barra (0.22): los informes del proyecto actual y los abiertos de los demás. */
    data object Reports : Screen()
    /**
     * Cámara de BuildLog (con marca) para el informe; [before] y [parent] como en [MainVm.addPhotos]. Con [reportId] 0 es el modo
     * Foto: sin informe, las fotos van a DCIM/BuildLog/<proyecto>.
     */
    data class Camera(val reportId: Long, val before: Long = 0L, val parent: Long = 0L) : Screen()
    /** Fotos de DCIM/BuildLog por proyecto (modo Foto). */
    data object Photos : Screen()
    /** «Fotos» abierta desde un informe: ese informe es el elegido, y tocar una foto la agrega o la quita de él. */
    data class PhotosFor(val reportId: Long) : Screen()
    /** Mapa de las fotos con GPS (modo Mapa). */
    data object Map : Screen()
    /** Mapa desde un informe («+ Agregar › Mapa»): sus fotos y «Agregar a este informe». */
    data class ReportMap(val reportId: Long) : Screen()
    /** Lista de esquemas (modo Esquema): dibujos sencillos en 2D que se exportan en DXF. */
    data object Sketches : Screen()
    /** Un contrato de «Gerencial» (0.32) y uno de sus componentes (pólizas, actas…). */
    data class Contract(val id: String) : Screen()
    data class ContractPart(val id: String, val key: String) : Screen()
    /** Editor de un esquema (archivo [id].json en files/esquemas). */
    data class SketchEdit(val id: String) : Screen()

    /**
     * La pantalla como texto corto («Edit:41»), para guardarla cuando Android cierra la app con el dictado, la cámara o un
     * permiso encima; [decode] la vuelve a armar. Solo ids: lo escrito lo guarda cada pantalla (rememberSaveable).
     */
    fun code(): String = when (this) {
        Home -> "Home"; Templates -> "Templates"; Exports -> "Exports"; Team -> "Team"; Settings -> "Settings"; Help -> "Help"
        About -> "About"; Privacy -> "Privacy"; Trash -> "Trash"; Support -> "Support"; Photos -> "Photos"; Map -> "Map"
        Sketches -> "Sketches"; Reports -> "Reports"
        is Group -> "Group:$id"; is Report -> "Report:$id"; is Annotate -> "Annotate:$itemId"; is Edit -> "Edit:$itemId"
        is Export -> "Export:$reportId"; is Findings -> "Findings:$groupId"; is ReportMap -> "ReportMap:$reportId"
        is PhotosFor -> "PhotosFor:$reportId"; is FindingCard -> "FindingCard:$itemId"
        is Camera -> "Camera:$reportId:$before:$parent"; is SettingsPart -> "SettingsPart:${page.name}"; is SketchEdit -> "SketchEdit:$id"
        is Contract -> "Contract:$id"; is ContractPart -> "ContractPart:$id$SEP$key"
    }

    companion object {
        /** Entre los dos textos de [ContractPart]: un carácter que no va en un id. */
        private const val SEP = '\u001F'

        /** La pantalla de [code]; null si no se entiende (p. ej. de otra versión). */
        fun decode(s: String): Screen? {
            val name = s.substringBefore(':')
            val arg = if (':' in s) s.substringAfter(':') else null
            val n = arg?.split(':')?.map { it.toLongOrNull() }
            fun one(f: (Long) -> Screen) = n?.singleOrNull()?.let(f)
            return when (name) {
                "Home" -> Home; "Templates" -> Templates; "Exports" -> Exports; "Team" -> Team; "Settings" -> Settings; "Help" -> Help
                "About" -> About; "Privacy" -> Privacy; "Trash" -> Trash; "Support" -> Support; "Photos" -> Photos; "Map" -> Map
                "Sketches" -> Sketches; "Reports" -> Reports
                "Group" -> one(::Group); "Report" -> one(::Report); "Annotate" -> one(::Annotate); "Edit" -> one(::Edit)
                "Export" -> one(::Export); "Findings" -> one(::Findings); "ReportMap" -> one(::ReportMap)
                "PhotosFor" -> one(::PhotosFor); "FindingCard" -> one(::FindingCard)
                "Camera" -> n?.takeIf { it.size == 3 && null !in it }?.let { Camera(it[0]!!, it[1]!!, it[2]!!) }
                "SettingsPart" -> co.buildlog.app.ui.SettingsPage.entries.firstOrNull { it.name == arg }?.let(::SettingsPart)
                "SketchEdit" -> arg?.takeIf { it.isNotEmpty() }?.let(::SketchEdit)
                "Contract" -> arg?.takeIf { it.isNotEmpty() }?.let(::Contract)
                "ContractPart" -> arg?.split(SEP)?.takeIf { it.size == 2 && "" !in it }?.let { ContractPart(it[0], it[1]) }
                else -> null
            }?.takeIf { arg == null || it.code() == s } // «Home:3» o «Report:1:2» no son pantallas
        }
        /** La pila guardada (la última es la pantalla abierta); lo que no se entiende se salta. */
        fun restore(codes: List<String>?): List<Screen> = codes.orEmpty().mapNotNull(::decode)

        /**
         * Abrir [s] encima de [cur]: [cur] pasa a la pila de «Atrás». Falso (y nada cambia) si [s] ya es la abierta: un doble
         * toque no la apila dos veces (etapa 4).
         */
        /** Planos y el plano abierto: donde siguen valiendo [MainVm.measureFor] y [MainVm.planMissingFor] (0.23). */
        fun planFlow(s: Screen): Boolean = s == Sketches || s is SketchEdit
        fun push(stack: MutableList<Screen>, cur: Screen, s: Screen): Boolean {
            if (s == cur) return false
            stack.add(cur)
            return true
        }
    }
}

/** Fotos que puede llevar un texto (en fila debajo de él). */
const val MAX_TEXT_PHOTOS = 4

/** Clave de la pila de pantallas en el estado que Android guarda al cerrar la app ([Screen.code]). */
private const val NAV = "pantallas"
/** Clave de [MainVm.fresh] en ese mismo estado ([freshCode]). */
private const val FRESH = "datosComunes"

/** Hora con que entra al informe una foto de la cámara: la de la toma (etapa 4, hallazgo 17); sin ella, la de ahora. */
internal fun shotTime(takenAt: Long, now: Long) = if (takenAt > 0) takenAt else now

/**
 * [Carry.Fresh] como texto para el estado que Android guarda al cerrar la app (etapa 4, hallazgo 6): «<informe>;<ids>;<de qué
 * informe>» (el título va al final: puede tener «;» y comas).
 */
internal fun freshCode(f: Carry.Fresh): String = "${f.reportId};${f.items.joinToString(",")};${f.from}"

/** Lo de [freshCode]; nulo si no se entiende. */
internal fun freshDecode(s: String?): Carry.Fresh? {
    val parts = s?.split(';', limit = 3)?.takeIf { it.size == 3 } ?: return null
    val rid = parts[0].toLongOrNull() ?: return null
    val ids = if (parts[1].isEmpty()) emptyList() else parts[1].split(',').map { it.toLongOrNull() ?: return null }
    return Carry.Fresh(rid, ids, parts[2])
}

/**
 * Etapa 4 (hallazgo 1): el PDF del informe [done] que termina de armarse se muestra en «Exportar» solo si ese informe sigue abierto
 * ahí ([open]); si no, B mostraba el PDF de A y lo subía con el título de B. El de [done] queda guardado para cuando se abra.
 */
internal fun exportShows(open: Long, done: Long) = open != 0L && open == done

class MainVm(app: Application, private val state: androidx.lifecycle.SavedStateHandle) : AndroidViewModel(app) {
    private val db = Db.open(app)
    private val dao = db.dao()
    /** Mensaje corto para mostrar al usuario (se muestra como Toast y se limpia). Antes que las listas: ellas lo pueden usar. */
    var message by mutableStateOf<String?>(null)
    // Sin espacio en el teléfono la base no se puede abrir: se avisa y las listas quedan vacías, en vez de cerrarse la app (etapa 3).
    private fun <T> kotlinx.coroutines.flow.Flow<List<T>>.st() =
        catch { e -> if (NoSpace.matches(e)) message = NoSpace.OPEN else throw e }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList<T>())
    val groups = dao.groups().st()
    val reports = dao.reports().st()
    // Los elementos ya no se traen todos (etapa 3, exceso: con miles, cada cambio volvía a leerlos todos): cada pantalla pide
    // solo lo suyo con rememberDb (lo de un informe, las fotos, los planos puestos en informes).
    val templates = dao.templates().st()
    val trashGroups = dao.trashGroups().st()
    val trashReports = dao.trashReports().st()
    /** Fotos de la cámara guardadas en DCIM/BuildLog (sus datos; los archivos los ve «Fotos»). */
    val shots = db.shots().all().st()

    // La pantalla abierta y la pila de «Atrás» se guardan en [state]: si Android cierra la app mientras el dictado, la cámara o
    // un permiso están encima, al volver abre la misma pantalla (con lo escrito, que guarda cada pantalla) y no Inicio.
    private val saved = Screen.restore(state.get<ArrayList<String>>(NAV))
    var screen by mutableStateOf(saved.lastOrNull() ?: Screen.Home)
        private set
    private val stack = saved.dropLast(1).toMutableList()
    private fun keep() {
        state[NAV] = ArrayList((stack + screen).map { it.code() }); track(screen)
        // Lo que se pasa de una pantalla a Planos o al plano vale solo mientras se sigue ahí (0.23): si se sale sin abrir un plano,
        // el próximo plano que se abra (desde el mapa, otro proyecto…) no mide para ese informe ni abre «Lo que no se ve».
        if (!Screen.planFlow(screen)) { measureFor = 0L; planMissingFor = null }
    }
    /** Proyecto actual (0.21, [Current]): el último proyecto abierto o el del último informe abierto; 0 = ninguno todavía. */
    var currentProject by mutableStateOf(Current.project(app))
        private set
    /** Abre el mapa encima de la pantalla actual, con [gid] de proyecto actual y centrado en [at] si se sabe dónde. */
    fun openMapAt(gid: Long, at: Pair<Double, Double>?) {
        pickProject(gid); mapFocus = at; go(Screen.Map)
    }
    /** «Cambiar» el proyecto actual sin abrirlo (lista «Informes» de la barra). */
    fun pickProject(gid: Long) { Current.openedProject(getApplication(), gid); currentProject = gid }
    /** Abrir un proyecto o un informe lo deja de proyecto actual; el informe pasa a los recientes («Informe» de la barra). */
    private fun track(s: Screen) {
        val app = getApplication<Application>()
        when (s) {
            is Screen.Group -> { Current.openedProject(app, s.id); currentProject = s.id }
            is Screen.Report -> io { dao.report(s.id)?.let { r -> Current.openedReport(app, r.id, r.groupId); currentProject = r.groupId } }
            else -> {}
        }
    }
    fun go(s: Screen) { if (Screen.push(stack, screen, s)) { screen = s; keep() } }
    /** Cambia de pantalla sin apilar (p. ej. pasar a la foto siguiente: «Atrás» vuelve al informe). */
    fun replace(s: Screen) { screen = s; keep() }
    /** Vuelve al inicio (lo usan las instrucciones). */
    fun home() { stack.clear(); screen = Screen.Home; keep() }
    /** Cambia de modo (menú de abajo): Informe es el inicio; Foto y Mapa se abren encima de él, así «Atrás» vuelve al inicio. */
    fun mode(s: Screen) { home(); if (s != Screen.Home) go(s) }
    /** Sección abierta en «Equipo Dropbox» sin equipo: "" (elegir), "join" o "admin". La cambian también las instrucciones. */
    var teamMode by mutableStateOf("")
    /** Vuelve a [s] si está en la pila (como «Atrás» varias veces); si no, la abre en lugar de la actual. */
    fun upTo(s: Screen) {
        val i = stack.lastIndexOf(s)
        if (i < 0) { screen = s; keep(); return }
        while (stack.size > i + 1) stack.removeAt(stack.size - 1)
        screen = stack.removeAt(i); keep()
    }
    /** Pantallas vivas (la actual y las de atrás): las demás pierden su estado guardado (posición de la lista…). */
    fun alive(): List<Screen> = stack + screen
    fun back(): Boolean {
        if (stack.isEmpty()) return false
        screen = stack.removeAt(stack.size - 1); keep(); return true
    }

    /** Candado de [claimCamera]. */
    private val camLock = Any()

    init {
        appPrefs.getString("restoreError", null)?.let {
            appPrefs.edit().remove("restoreError").apply()
            message = "No se pudo restaurar la copia: $it"
        }
    }

    // ---------- foto de cámara pendiente ----------
    // Mientras la cámara está abierta, Android puede cerrar la app. Al volver arranca en Inicio y nadie recibe la foto:
    // por eso se anota en preferencias qué foto se espera, de qué informe y de qué foto «antes», y se recupera al abrir.
    fun cameraStarted(path: String, reportId: Long, beforeId: Long, parentId: Long = 0L) =
        appPrefs.edit().putString("camPath", path).putLong("camReport", reportId).putLong("camBefore", beforeId).putLong("camParent", parentId).commit()
    fun cameraDone() = appPrefs.edit().remove("camPath").remove("camReport").remove("camBefore").remove("camParent").commit()

    /**
     * Se queda con la foto [path] de la cámara del teléfono: verdadero una sola vez (etapa 4). Si Android cerró la app, al volver
     * la reciben la vuelta de la cámara ([co.buildlog.app.ui.rememberPhotoTaker]) y también [recoverCamera]; antes entraba dos veces.
     */
    fun claimCamera(path: String): Boolean = synchronized(camLock) {
        if (appPrefs.getString("camPath", null) != path) false else { cameraDone(); true }
    }

    private suspend fun recoverCamera() {
        val path = appPrefs.getString("camPath", null) ?: return
        val rid = appPrefs.getLong("camReport", 0L)
        val before = appPrefs.getLong("camBefore", 0L)
        val parent = appPrefs.getLong("camParent", 0L)
        if (!claimCamera(path)) return // ya la recibió la vuelta de la cámara
        val f = File(path)
        if (f.length() > 0 && dao.report(rid) != null) {
            // La hora del archivo es la de la toma (se recupera al volver a abrir, quizás días después).
            importPhotos(rid, listOf(Uri.fromFile(f)), temp = f, beforeId = before, parentId = parent, at = shotTime(f.lastModified(), System.currentTimeMillis()))
            message = "Se recuperó la última foto de la cámara"
        } else f.delete()
    }

    var settings by mutableStateOf(SettingsStore.load(app))
    fun updateSettings(s: PdfSettings) { settings = s; SettingsStore.save(getApplication(), s) }

    /** Carpetas e informes en cuadrícula o en lista. */

    /** Tema de la app: "system" (como el teléfono), "light" o "dark". */
    var theme by mutableStateOf(app.getSharedPreferences("app", 0).getString("theme", "system") ?: "system")
    fun updateTheme(t: String) { theme = t; getApplication<Application>().getSharedPreferences("app", 0).edit().putString("theme", t).apply() }

    private val appPrefs get() = getApplication<Application>().getSharedPreferences("app", 0)
    /** Guardar la ubicación GPS de las fotos de la cámara. */
    var gps by mutableStateOf(appPrefs.getBoolean("gps", true))
    fun updateGps(v: Boolean) { gps = v; appPrefs.edit().putBoolean("gps", v).apply() }
    /** Ya se pidió el permiso de ubicación una vez (no se insiste en cada foto). */
    var locationAsked: Boolean
        get() = appPrefs.getBoolean("locAsked", false)
        set(v) { appPrefs.edit().putBoolean("locAsked", v).apply() }

    /** Plano que llegó de «Abrir con…» o «Compartir», o se escogió en «Abrir plano»: la lista de esquemas lo revisa y crea el esquema. */
    var incomingPlan by mutableStateOf<android.net.Uri?>(null)
    /** Plano DXF o DWG (ya revisado) que espera que el editor del esquema recién creado lo abra. */
    var pendingPlan: android.net.Uri? = null
    /** «Nuevo plano › Encima de un plano recibido» (0.23): el proyecto y el nombre del plano que nace con [incomingPlan]; se usan una vez. */
    var incomingGroup: Long? = null
    var incomingTitle: String? = null
    /** «Editar texto › Fotos › Del proyecto» (0.23): el texto donde van las fotos que se toquen en «Fotos y videos»; 0 = el informe. */
    var photosParent = 0L
    /** Abrir el plano con la hoja «Lo que el plano no muestra» (la etiqueta «152 no se ven» de la pestaña Planos del proyecto, 0.23). */
    var planMissingFor: String? = null

    /** Nombre del grupo (obra) de un elemento. */
    fun groupNameOf(i: ItemE): String {
        val gid = reports.value.firstOrNull { it.id == i.reportId }?.groupId ?: return ""
        return groups.value.firstOrNull { it.id == gid }?.name ?: ""
    }

    // La ubicación se empieza a buscar al abrir la cámara: cuando vuelve la foto normalmente ya está lista.
    private var locJob: kotlinx.coroutines.Deferred<android.location.Location?>? = null
    fun prefetchLocation() {
        if (!gps || !Geo.hasPermission(getApplication())) { locJob = null; return }
        locJob = viewModelScope.async(Dispatchers.IO) { Geo.current(getApplication()) }
    }

    /** En segundo plano. Sin espacio en el teléfono avisa en vez de cerrar la app ([NoSpace]); otro error la cierra como antes. */
    private fun io(b: suspend () -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        try { b() } catch (e: Exception) { if (e !is kotlinx.coroutines.CancellationException && NoSpace.matches(e)) message = NoSpace.MESSAGE else throw e }
    }

    // Proyecto nuevo o renombrado: las fotos sin proyecto de la carpeta de DCIM con ese nombre quedan ligadas a él.
    fun addGroup(name: String) = io {
        dao.insertGroup(GroupE(name = name.trim(), createdAt = System.currentTimeMillis()))
        runCatching { co.buildlog.app.photos.ShotLinks.relink(getApplication()) }
    }
    fun renameGroup(g: GroupE, name: String) = io {
        dao.group(g.id)?.let { dao.updateGroup(it.copy(name = name.trim())) }
        runCatching { co.buildlog.app.photos.ShotLinks.relink(getApplication()) }
        // Sus planos dicen el nombre nuevo en la marquilla (siguen ligados por id).
        runCatching {
            val app = getApplication<Application>()
            co.buildlog.app.sketch.SketchLinks.toSync(co.buildlog.app.sketch.SketchStore.all(app), dao.allGroups())
                .forEach { co.buildlog.app.sketch.SketchStore.save(app, it) }
        }
    }
    /** «Archivar» ([on]) o «Sacar de archivados»: solo cambia dónde sale en el inicio; no borra nada y sigue sincronizando. */
    fun archiveGroup(g: GroupE, on: Boolean) = io {
        dao.group(g.id)?.let { dao.updateGroup(it.copy(archivedAt = if (on) System.currentTimeMillis() else 0)) }
        message = if (on) "El proyecto «${g.name}» quedó en «Archivados» (al final del inicio)" else "El proyecto «${g.name}» volvió al inicio"
    }
    /**
     * Guarda los datos del proyecto (marquilla de los planos) y los pasa a sus planos: cada dato del plano que estaba vacío o igual al
     * de antes toma el nuevo; lo que se cambió en el plano se respeta.
     */
    fun saveProjectInfo(g: GroupE, info: ProjectInfo) = io {
        val now = dao.group(g.id) ?: return@io
        val old = now.projectInfo()
        val new = info.clean()
        dao.updateGroup(now.copy(info = new.json()))
        val app = getApplication<Application>()
        runCatching {
            val groups = dao.allGroups()
            co.buildlog.app.sketch.SketchStore.all(app).filter { co.buildlog.app.sketch.SketchLinks.belongs(it, g.id, groups) }.forEach { s ->
                val p = if (co.buildlog.app.sketch.SketchLinks.followsProject(s)) s.plan.reproject(old, new) else s.plan
                if (p != s.plan || s.groupId != g.id) co.buildlog.app.sketch.SketchStore.save(app, s.copy(plan = p, groupId = g.id))
            }
        }
        message = "Datos del proyecto guardados"
    }
    // ---------- 0.21: nuevo proyecto, tarjeta y filas de informes ----------
    /**
     * Crea un proyecto con sus datos ([info]: componente, abscisas, contrato, portada) y, si se escogió, lo vincula a la carpeta
     * [folder] del Dropbox del equipo. Las fotos sin proyecto de la carpeta de DCIM con ese nombre quedan ligadas a él. Devuelve su id.
     */
    suspend fun createProject(name: String, info: ProjectInfo, folder: String?): Long = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        val id = dao.insertGroup(GroupE(name = Limits.cut(name.trim(), Limits.FOLDER), createdAt = System.currentTimeMillis(), info = info.clean().json()))
        runCatching { co.buildlog.app.photos.ShotLinks.relink(app) }
        if (folder != null) Projects.link(app, id, folder)
        id
    }
    private fun changeInfo(g: GroupE, f: (ProjectInfo) -> ProjectInfo) = io {
        dao.group(g.id)?.let { now -> dao.updateGroup(now.copy(info = f(now.projectInfo()).clean().json())) }
    }
    /** «Fijar arriba» o «Soltar» en el inicio. */
    fun setPinned(g: GroupE, on: Boolean) = changeInfo(g) { it.copy(pinned = on) }
    /** Portada escogida ([ProjectInfo.shotCover] o [ProjectInfo.itemCover]); "" = vuelve a la automática. */
    fun setProjectCover(g: GroupE, cover: String) = changeInfo(g) { it.copy(cover = cover, autoCover = it.autoCover || cover.isEmpty()) }
    /** Vincula el proyecto a la carpeta [folder] del Dropbox del equipo; nulo = sin vincular (no sube). */
    fun linkProject(g: GroupE, folder: String?) {
        Projects.link(getApplication(), g.id, folder)
        message = if (folder != null) "«${g.name}» sube a la carpeta «$folder»" else "«${g.name}» ya no sube a Dropbox"
    }
    /**
     * «Duplicar» un informe: otro igual en el mismo proyecto, con sus textos y tablas (sin fotos ni planos: son de ese día), sus
     * etiquetas y «(copia)» en el nombre. Abre la copia.
     */
    fun duplicateReport(r: ReportE) = io {
        val now = System.currentTimeMillis()
        val title = Limits.cut(r.title.trim() + " (copia)", Limits.REPORT_TITLE)
        val rid = dao.insertReport(ReportE(groupId = r.groupId, title = title, createdAt = now, tags = r.tags))
        dao.itemsOf(r.id).filter { it.type == "text" || it.type == "table" }.sortedBy { it.position }.forEachIndexed { k, i ->
            dao.insertItem(i.copy(id = 0, reportId = rid, position = k, createdAt = now, parentId = 0, beforeId = 0, status = "", kind = "",
                photo = "", ann = "[]", shotId = 0, trail = ""))
        }
        withContext(Dispatchers.Main) { go(Screen.Report(rid)) }
    }
    /** Pasa los informes [ids] al proyecto [gid] (escoger varios › Mover). */
    fun moveReports(ids: Collection<Long>, gid: Long) = io {
        val to = dao.group(gid) ?: return@io
        ids.forEach { id -> dao.report(id)?.takeIf { it.groupId != gid }?.let { dao.updateReport(it.copy(groupId = gid)) } }
        message = (if (ids.size == 1) "El informe pasó" else "${ids.size} informes pasaron") + " a «${to.name}»"
    }
    /** Manda los informes [ids] a la papelera (escoger varios). */
    fun trashReports(ids: Collection<Long>) = io {
        val t = System.currentTimeMillis()
        ids.forEach { id -> dao.report(id)?.let { dao.updateReport(it.copy(deletedAt = t)) } }
        message = (if (ids.size == 1) "El informe quedó" else "${ids.size} informes quedaron") + " en la papelera (Inicio › ⋮ › Papelera)"
    }
    /** El último PDF de [rid] si sigue al día (sin agregados); nulo = hay que generarlo en «PDF del informe». */
    suspend fun currentPdf(rid: Long): File? = withContext(Dispatchers.IO) {
        val r = dao.report(rid) ?: return@withContext null
        val f = lastExports.getString("f$rid", null)?.let(::File)?.takeIf { it.exists() } ?: return@withContext null
        f.takeIf { lastExports.getString("k$rid", null) == exportKey(r, emptyList(), emptyList()) }
    }

    // ---------- papelera ----------
    // Borrar manda a la papelera (sin escribir BORRAR): se puede restaurar durante TRASH_DAYS días; después, al abrir la app,
    // se borra del todo con sus fotos. Lo de la papelera no sale en las listas ni se sincroniza.
    fun trashGroup(g: GroupE) = io {
        dao.group(g.id)?.let { dao.updateGroup(it.copy(deletedAt = System.currentTimeMillis())) }
        message = "El proyecto «${g.name}» quedó en la papelera (Inicio › ⋮ › Papelera)"
    }
    fun trashReport(r: ReportE) = io {
        dao.report(r.id)?.let { dao.updateReport(it.copy(deletedAt = System.currentTimeMillis())) }
        message = "El informe «${r.title}» quedó en la papelera (Inicio › ⋮ › Papelera)"
    }
    fun restoreGroup(g: GroupE) = io { dao.group(g.id)?.let { dao.updateGroup(it.copy(deletedAt = 0)) }; message = "El proyecto «${g.name}» volvió al inicio" }
    fun restoreReport(r: ReportE) = io { dao.report(r.id)?.let { dao.updateReport(it.copy(deletedAt = 0)) }; message = "El informe «${r.title}» volvió a su proyecto" }
    /** Borra del todo (con sus fotos); no se puede deshacer. */
    fun deleteGroup(g: GroupE) = io { Trash.purgeGroup(dao, Img.dir(getApplication()), g.id) }
    fun deleteReport(r: ReportE) = io { Trash.purgeReport(dao, Img.dir(getApplication()), r.id) }
    fun emptyTrash() = io { Trash.purge(dao, Img.dir(getApplication()), Long.MAX_VALUE) }
    /**
     * Informe nuevo; con [template] (clave de [ReportTemplates]) trae ya sus textos y su etiqueta. Sin nombre se llama
     * con la fecha y la hora («Informe SST 12-12-2026 08.30»). Con [copyFrom] (id de otro informe del proyecto) sus textos y
     * tablas llegan llenos con los datos comunes de ese informe ([Carry]); [copySkip]: ids de sus elementos que no se copian.
     * [at]: fecha del informe (la hoja «Nuevo informe» deja cambiarla); 0 = ahora.
     */
    fun addReport(gid: Long, title: String, template: String = "", copyFrom: Long = 0L, copySkip: Set<Long> = emptySet(), at: Long = 0L) = io {
        val now = if (at > 0L) at else System.currentTimeMillis()
        val tpl = ReportTemplates.byKey(getApplication(), template)
        val name = title.trim().ifEmpty { Fmt.titleNow(ReportTemplates.titlePrefix(tpl), now) }
        val rid = dao.insertReport(ReportE(groupId = gid, title = name, createdAt = now, tags = tpl?.tag ?: ""))
        val src = if (copyFrom != 0L) dao.report(copyFrom)?.takeIf { it.groupId == gid } else null
        val plan = Carry.plan(tpl?.parts, src?.let { dao.itemsOf(it.id) } ?: emptyList(), copySkip)
        val ids = plan.parts.mapIndexed { k, p -> dao.insertItem(partItem(rid, p, now).copy(position = k)) }
        val review = plan.review().map { ids[it] }
        withContext(Dispatchers.Main) {
            fresh = if (review.isEmpty()) null else Carry.Fresh(rid, review, if (plan.copied.isEmpty() || src == null) "" else src.title)
            go(Screen.Report(rid))
        }
    }
    /**
     * Informe nuevo y vacío del proyecto [gid], con la fecha y la hora por nombre, para las fotos que lo crean desde el visor o
     * «Fotos» («Nuevo informe con esta foto»); quien llama le pone las fotos y lo abre.
     */
    suspend fun newReport(gid: Long): ReportE = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val r = ReportE(groupId = gid, title = Fmt.titleNow(t = now), createdAt = now)
        r.copy(id = dao.insertReport(r))
    }
    /**
     * Lo recién creado con [addReport], para ofrecer en el informe llenarlo o revisarlo de una vez; null = nada. Va también en
     * [state] (etapa 4, hallazgo 6): si Android cierra la app mientras se dicta en «Datos comunes», al volver sigue ahí.
     */
    var fresh: Carry.Fresh?
        get() = freshNow
        set(v) {
            freshNow = v
            // El estado guardado se toca solo en el hilo de la pantalla (addReport lo pone desde otro hilo).
            val code = v?.let(::freshCode)
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) state[FRESH] = code
            else viewModelScope.launch(Dispatchers.Main) { state[FRESH] = code }
        }
    private var freshNow by mutableStateOf(freshDecode(state.get<String>(FRESH)))
    /** Elemento nuevo de una parte de plantilla: texto (o sección) o tabla. */
    private fun partItem(rid: Long, p: Components.Part, now: Long) = ItemE(reportId = rid, position = 0, type = if (p.table != null) "table" else "text",
        title = Limits.cut(p.title, Limits.ITEM_TITLE), body = p.table?.json() ?: Limits.cut(p.body, Limits.BODY), layout = p.layout, createdAt = now)
    /** Cerrar (para no cambiarlo sin querer) o reabrir el informe. */
    fun setClosed(r: ReportE, closed: Boolean) = io { dao.report(r.id)?.let { dao.updateReport(it.copy(closedAt = if (closed) System.currentTimeMillis() else 0L)) } }
    /** Guarda la estructura del informe (sin fotos) como plantilla propia. */
    fun saveAsTemplate(r: ReportE, name: String) = io {
        val parts = ReportTemplates.fromItems(dao.itemsOf(r.id))
        ReportTemplates.saveUser(getApplication(), ReportTemplates.Template(ReportTemplates.newKey(), Limits.cut(name.trim(), Limits.TEMPLATE_NAME),
            "A partir del informe «${r.title}»", r.tagList().firstOrNull() ?: "", parts, user = true))
        withContext(Dispatchers.Main) { message = "Plantilla «${name.trim()}» guardada (${parts.size} partes)" }
    }
    fun setCover(r: ReportE, itemId: Long) = io { dao.report(r.id)?.let { dao.updateReport(it.copy(coverId = itemId)) } }
    fun setTags(r: ReportE, tags: List<String>) = io {
        dao.report(r.id)?.let { dao.updateReport(it.copy(tags = tags.map { t -> t.trim().replace(",", " ") }.filter { t -> t.isNotEmpty() }.distinct().joinToString(","))) }
    }
    // Sobre la fila de ahora, no la copia de cuando se abrió el cuadro (etapa 4; ver [editItem]).
    fun renameReport(r: ReportE, t: String) = io { dao.report(r.id)?.let { dao.updateReport(it.copy(title = t.trim())) } }
    fun setReportDate(r: ReportE, t: Long) = io { dao.report(r.id)?.let { dao.updateReport(it.copy(createdAt = t)) } }

    private fun delPhoto(i: ItemE) {
        if (i.photo.isNotEmpty()) Img.file(getApplication(), i.photo).delete()
    }

    private suspend fun nextPos(rid: Long) = (dao.itemsOf(rid).maxOfOrNull { it.position } ?: -1) + 1

    /**
     * «Agregar aquí»: id del elemento debajo del cual entra lo nuevo (textos, secciones y fotos); 0 = al final.
     * Después de agregar pasa a lo agregado, así varias cosas seguidas quedan en orden.
     */
    var insertAfter by mutableLongStateOf(0L)
    private var insertFor = 0L
    fun setInsert(rid: Long, itemId: Long) { insertFor = rid; insertAfter = itemId }

    /** Posición para lo nuevo: debajo del elemento elegido (corriendo los de abajo) o al final. */
    private suspend fun newPos(rid: Long, photo: Boolean = false): Int {
        val after = if (insertFor == rid && insertAfter != 0L) dao.item(insertAfter)?.takeIf { it.reportId == rid } else null
        if (after == null) {
            // Una foto va al final de la sección de fotos, no después de «Pendientes» (ReportTemplates.photoSlot).
            val slot = if (photo) ReportTemplates.photoSlot(dao.itemsOf(rid)) else null
            if (slot == null) return nextPos(rid)
            dao.shiftFrom(rid, slot)
            return slot
        }
        dao.shiftFrom(rid, after.position + 1)
        return after.position + 1
    }
    private suspend fun insertNew(i: ItemE): Long {
        val id = dao.insertItem(withTrail(null, i).copy(position = newPos(i.reportId, photo = i.type == "photo")))
        if (insertFor == i.reportId && insertAfter != 0L) insertAfter = id
        return id
    }

    /** Texto nuevo: se abre de una vez en el editor (si se sale sin escribir nada, no queda). */
    fun addText(rid: Long) = io {
        val id = insertNew(ItemE(reportId = rid, position = 0, type = "text", title = "", createdAt = System.currentTimeMillis()))
        withContext(Dispatchers.Main) { go(Screen.Edit(id)) }
    }
    /** Tabla nueva ([t]; de entrada aspecto / estado / observación, 3 filas): se abre de una vez en el editor. */
    fun addTable(rid: Long, t: TableData = TableData.empty(), title: String = "Tabla") = io {
        val id = insertNew(ItemE(reportId = rid, position = 0, type = "table", title = title, body = t.json(), createdAt = System.currentTimeMillis()))
        withContext(Dispatchers.Main) { go(Screen.Edit(id)) }
    }
    /** Sección, texto o tabla prearmados (de un componente, genéricos o vacío: solo el título). */
    fun addSection(rid: Long, p: Components.Part) = io { insertNew(partItem(rid, p, System.currentTimeMillis())) }
    /** Varias seguidas y en orden (0.28.0: los volúmenes del diseño); vuelve cuando ya quedaron. */
    suspend fun addParts(rid: Long, parts: List<Components.Part>) = withContext(Dispatchers.IO) { for (p in parts) insertNew(partItem(rid, p, System.currentTimeMillis())) }
    /**
     * «Datos comunes (copiar de otro)» del menú del informe (0.22): lo vacío del informe [rid] se llena con lo escrito en [src] (otro
     * informe del mismo proyecto, [Carry.into]); lo copiado se ofrece arriba para revisarlo de una vez. Si no había nada que copiar, lo dice.
     */
    fun copyCommon(rid: Long, src: Long) = io {
        val r = dao.report(rid)?.takeIf { !it.closed } ?: return@io
        val s = dao.report(src)?.takeIf { it.groupId == r.groupId && it.id != rid } ?: return@io
        val target = dao.itemsOf(rid)
        val source = dao.itemsOf(s.id)
        val fills = Carry.into(target, source)
        for ((id, body) in fills) dao.item(id)?.let { old -> dao.updateItem(withTrail(old, old.copy(body = body))) }
        // Un informe sin textos ni tablas las recibe todas, arriba de lo que ya tiene.
        val parts = Carry.missing(target, source)
        val now = System.currentTimeMillis()
        if (parts.isNotEmpty()) target.forEach { dao.updateItem(it.copy(position = it.position + parts.size)) }
        val added = parts.mapIndexed { k, p -> dao.insertItem(partItem(rid, p, now).copy(position = k)) }
        val ids = fills.map { it.first } + added
        withContext(Dispatchers.Main) {
            if (ids.isEmpty()) message = "No hay partes vacías que se llamen igual en «${s.title}»."
            else fresh = Carry.Fresh(rid, ids, s.title)
        }
    }
    /** Cuántas de [photos] no tienen copia en «Fotos» del proyecto (DCIM/BuildLog): al borrarlas del informe se pierden ([ReportView.lost]). */
    suspend fun photosWithoutCopy(photos: List<ItemE>): Int = withContext(Dispatchers.IO) {
        val dcim = co.buildlog.app.photos.DcimStore.available
        val shots = if (dcim && photos.isNotEmpty()) runCatching { Db.open(getApplication()).shots().list() }.getOrDefault(emptyList()) else emptyList()
        ReportView.lost(photos, shots, dcim)
    }
    /**
     * «Foto o PDF del teléfono» (0.22): los PDF escogidos se anexan al final del PDF del informe [rid] (como «+ PDF del teléfono» en
     * «PDF del informe»), sin repetir. Valen mientras la app siga abierta: el anexo no se guarda con el informe.
     */
    fun annexPdfs(rid: Long, pdfs: List<Pair<String, Uri>>) {
        if (exportFor != rid) { exportFor = rid; exportExtras.clear(); exportAnnex.clear(); exported = null; exportCurrent = false }
        for (a in pdfs) if (exportAnnex.none { it.second == a.second }) exportAnnex += a
    }

    // ---------- planos en informes y fotos (etapa 2) ----------
    /** «+ Agregar › Esquema»: la revisión emitida de [s] entra al informe [rid] («<id>#<rev>»; en el PDF va como una página). */
    fun addSketch(rid: Long, s: co.buildlog.app.sketch.Sketch) = io {
        val rev = s.issued?.rev ?: return@io
        insertNew(ItemE(reportId = rid, position = 0, type = "sketch", title = planTitle(s, rev), body = co.buildlog.app.sketch.PlanRef(s.id, rev).body,
            createdAt = System.currentTimeMillis()))
    }
    /** «Actualizar»: el plano del informe pasa a la Rev [rev] (el informe se vuelve a subir porque cambia su huella). */
    fun updateSketch(i: ItemE, s: co.buildlog.app.sketch.Sketch, rev: Int) = io {
        val title = planTitle(s, rev)
        dao.item(i.id)?.let { dao.updateItem(it.copy(title = title, body = co.buildlog.app.sketch.PlanRef(s.id, rev).body)) }
    }
    /** El título de la Rev [rev] tal como se emitió (el esquema de hoy puede tener otro, sin emitir). */
    private fun planTitle(s: co.buildlog.app.sketch.Sketch, rev: Int) =
        co.buildlog.app.sketch.SketchStore.revision(getApplication(), s.id, rev)?.title ?: s.title
    /** «Ir al informe» de la ficha del hallazgo (0.22): el informe que se abre baja hasta este elemento (una vez); 0 = ninguno. */
    var reportFocus = 0L
    /**
     * «Medida del plano» de «Agregar al informe» (0.23): el plano que se abre después va en «solo ver» con Medir abierto, y su «Al
     * informe» lleva la medida a este informe sin preguntar. Lo lee (y lo pone en 0) el editor al abrir; 0 = ninguno.
     */
    var measureFor = 0L
    /** «Ver en el mapa» desde una foto: el mapa abre ahí (lo usa una vez [co.buildlog.app.map.MapScreen]). */
    var mapFocus: Pair<Double, Double>? = null
    /** «Esquema aquí»: el sitio de la foto, que el editor del esquema nuevo marca con la cruz (una vez). */
    var sketchHereMark: co.buildlog.app.sketch.SketchHere? = null
    /** Plano nuevo «sobre el mapa» (0.19.0): el editor lo abre donde está el usuario (una vez; después el mapa no se mueve solo). */
    var sketchAtMe = false
    /**
     * «Esquema aquí»: esquema nuevo sobre el mapa, abierto en [lat]/[lon], que nace ligado a la foto ([shotId], de DCIM/BuildLog;
     * o la de un informe, [itemId]) y a su informe; y a su proyecto: el del informe, el de la foto o el de su carpeta de DCIM.
     */
    fun sketchHere(lat: Double, lon: Double, title: String, shotId: Long = 0L, itemId: Long = 0L) = io {
        val app = getApplication<Application>()
        val shots = db.shots()
        val shot = if (shotId != 0L) shots.get(shotId) else if (itemId != 0L) shots.list().firstOrNull { it.itemId == itemId } else null
        val item = (if (itemId != 0L) itemId else shot?.itemId ?: 0L).takeIf { it != 0L }?.let { dao.item(it) }
        val report = item?.let { dao.report(it.reportId) }?.takeIf { it.deletedAt == 0L }
        // Sin informe: el proyecto de la foto o, si no lo tiene, el de su subcarpeta de DCIM/BuildLog (por el nombre).
        val groups = dao.allGroups()
        val gid = report?.groupId ?: shot?.groupId?.takeIf { id -> groups.any { it.id == id } }
            ?: shot?.folder?.let { co.buildlog.app.photos.DcimNames.groupFor(it, groups) }
        val project = gid?.let { id -> groups.firstOrNull { it.id == id }?.name }
            ?: shot?.folder?.takeIf { co.buildlog.app.photos.DcimNames.key(it) != co.buildlog.app.photos.DcimNames.key(co.buildlog.app.photos.DcimNames.NO_PROJECT) } ?: ""
        val name = title.ifBlank { "Plano " + Fmt.day(System.currentTimeMillis()) }
        val s = co.buildlog.app.sketch.SketchStore.create(app, name, project, gid)
        co.buildlog.app.sketch.SketchStore.save(app, s.copy(geo = true, photoId = shot?.id ?: 0L, reportId = report?.id ?: 0L))
        // El editor abre el mapa donde quedó la última vez: aquí, cerca (unos 50 m a lo ancho de la pantalla).
        co.buildlog.app.sketch.SketchCamera.save(app, lat, lon, 19.0)
        sketchHereMark = co.buildlog.app.sketch.SketchHere(s.id, lat, lon)
        withContext(Dispatchers.Main) { go(Screen.SketchEdit(s.id)) }
    }
    /**
     * Como [addPhotos], pero esperando: cuántas fotos entraron (0 = ninguna; el aviso ya lo dio la importación). Para la medida del
     * plano (0.23), que solo dice «Medida en…» si de verdad entró.
     */
    suspend fun addPhotosNow(rid: Long, uris: List<Uri>, temp: File? = null, shot: CamShot? = null): Int = withContext(Dispatchers.IO) {
        try { importPhotos(rid, uris, temp, shot = shot).size }
        catch (e: Exception) { if (e !is kotlinx.coroutines.CancellationException && NoSpace.matches(e)) { message = NoSpace.MESSAGE; 0 } else throw e }
    }
    /**
     * Importa fotos; [temp] es la copia de la cámara, que se borra al terminar. Avisa si alguna falla.
     * GPS: el de los datos de la foto o, si viene de la cámara, el del teléfono. [before]: la foto nueva es su seguimiento
     * (hereda título, abscisa y estado de hallazgo; si está en el mismo informe, queda justo después).
     */
    fun addPhotos(rid: Long, uris: List<Uri>, temp: File? = null, beforeId: Long = 0L, parentId: Long = 0L, shot: CamShot? = null,
                  at: Long = System.currentTimeMillis()) = io {
        importPhotos(rid, uris, temp, beforeId, parentId, shot, at)
    }
    /**
     * Lo de [addPhotos], esperando; devuelve los ids de los elementos nuevos. [at]: la hora con que entran (la de la toma si viene
     * de la cámara, [shotTime]; si no, la de ahora).
     */
    private suspend fun importPhotos(rid: Long, uris: List<Uri>, temp: File? = null, beforeId: Long = 0L, parentId: Long = 0L, shot: CamShot? = null,
                                     at: Long = System.currentTimeMillis(), shotId: Long = 0L): List<Long> {
        val ids = mutableListOf<Long>()
        var failed = 0
        // Fotos de un texto: máximo 4, en fila debajo de él (van después de las que ya tiene).
        val parent = if (parentId != 0L) dao.item(parentId)?.takeIf { it.reportId == rid && it.type == "text" } else null
        var room = Int.MAX_VALUE
        var skipped = 0
        if (parent != null) {
            room = MAX_TEXT_PHOTOS - dao.itemsOf(rid).count { it.parentId == parent.id }
        }
        val app = getApplication<Application>()
        val before = if (beforeId != 0L) dao.item(beforeId) else null
        // La cámara de BuildLog ya trae la ubicación del momento ([shot]); la del teléfono se busca al abrirla.
        val phoneLoc = if (shot == null && temp != null && gps) try { locJob?.await() } catch (e: Exception) { null } else null
        if (shot == null) locJob = null
        for (u in uris) {
            if (parent != null && room <= 0) { skipped++; continue }
            val exif = Geo.fromExif(app, u)
            val name = Img.import(app, u)
            if (name == null) { failed++; continue }
            val lat = exif?.first ?: shot?.lat ?: phoneLoc?.latitude
            val lon = exif?.second ?: shot?.lon ?: phoneLoc?.longitude
            val photo = ItemE(reportId = rid, position = 0, type = "photo", photo = name, createdAt = at, lat = lat, lon = lon,
                beforeId = before?.id ?: 0, title = shot?.title?.trim() ?: before?.title ?: "", station = shot?.station?.trim() ?: before?.station ?: "",
                note = shot?.note?.trim() ?: "", status = before?.status ?: "", kind = before?.kind ?: "",
                alt = shot?.alt, heading = shot?.heading, address = Limits.cut(shot?.address?.trim() ?: "", Limits.ADDRESS),
                seq = shot?.seq ?: 0, acc = shot?.acc, shotId = shotId).let { withTrail(null, it) }
            ids += if (parent != null) {
                val sib = dao.itemsOf(rid).filter { it.id == parent.id || it.parentId == parent.id }
                val pos = sib.maxOf { it.position } + 1; dao.shiftFrom(rid, pos)
                dao.insertItem(photo.copy(position = pos, parentId = parent.id)).also { room-- }
            } else if (before != null && before.reportId == rid) {
                val pos = before.position + 1; dao.shiftFrom(rid, pos)
                dao.insertItem(photo.copy(position = pos))
            } else insertNew(photo)
        }
        temp?.delete()
        if (failed > 0) message = if (failed == 1) "No se pudo importar 1 foto" else "No se pudieron importar $failed fotos"
        else if (skipped > 0) message = "Un texto lleva máximo $MAX_TEXT_PHOTOS fotos: " + (if (skipped == 1) "1 no se agregó" else "$skipped no se agregaron")
        return ids
    }
    /**
     * Agrega una foto de DCIM/BuildLog al informe [rid] con sus datos; el elemento recuerda de qué foto salió ([shotId], su fila en
     * `shots`; v13). Devuelve el id del elemento (nulo si no se pudo).
     */
    suspend fun importShot(rid: Long, uri: Uri, shot: CamShot, shotId: Long = 0L, parentId: Long = 0L): Long? =
        withContext(Dispatchers.IO) {
            // Con la hora de la toma, no la de agregarla (auditoría 2026-12-14, hallazgo 3); sin fila (la imagen del mapa), la de ahora.
            val taken = if (shotId == 0L) 0L else runCatching { Db.open(getApplication<Application>()).shots().get(shotId)?.takenAt }.getOrNull() ?: 0L
            importPhotos(rid, listOf(uri), parentId = parentId, shot = shot, shotId = shotId, at = shotTime(taken, System.currentTimeMillis())).firstOrNull()
        }
    /**
     * Guarda una foto de la cámara de BuildLog: [f] (en cache/camera; se borra al terminar), tomada en [takenAt], con lo escrito en
     * la cámara y la ubicación del momento ([shot]). Va limpia a DCIM/BuildLog/[folder] (nulo = no va) y, si [rid] no es 0, al
     * informe. [mark]: líneas y estilo de la copia con marca (nulo = sin copia). Se guardan en orden, en [ShotQueue].
     */
    fun addShot(rid: Long, f: File, takenAt: Long, beforeId: Long, parentId: Long, shot: CamShot, folder: String?, mark: Pair<List<String>, Stamp.Style>?,
                crop: Float = 0f, map: File? = null) {
        val p = PendingShots.P(rid, takenAt, beforeId, parentId, folder, mark?.first, shot, crop = crop, map = map?.path)
        // Al lado de la foto, por si Android cierra la app antes de que la cola llegue a ella.
        PendingShots.write(f, p)
        queueShot(f, p, mark?.second)
    }
    private fun queueShot(f: File, p: PendingShots.P, style: Stamp.Style?) {
        val app = getApplication<Application>()
        ShotQueue.add {
            val toReport: (suspend () -> Long?)? = when {
                p.rid == 0L -> null
                p.itemId != 0L -> { { p.itemId } } // ya había entrado al informe antes de que se cerrara la app
                else -> { {
                    if (dao.report(p.rid) == null) null
                    // Con la hora de la toma (también las que se recuperan al abrir: van por aquí), no la de guardar.
                    else importPhotos(p.rid, listOf(Uri.fromFile(f)), beforeId = p.before, parentId = p.parent, shot = p.shot,
                        at = shotTime(p.takenAt, System.currentTimeMillis())).firstOrNull()
                        ?.also { PendingShots.write(f, p.copy(itemId = it)) }
                } }
            }
            ShotSaver.save(app, f, p.takenAt, p.folder, p.shot, if (p.mark != null && style != null) p.mark to style else null, toReport,
                p.crop, p.map?.let { File(it) })?.let { message = it }
        }
    }
    /** Fotos de la cámara que esperaban en la cola cuando Android cerró la app: se guardan ahora. */
    private fun recoverShots() {
        if (!PendingShots.firstTime()) return
        val app = getApplication<Application>()
        // Videos que quedaron a medias (la app se cerró grabando o pegándoles la marca): se guardan sin marca.
        viewModelScope.launch {
            val (n, broken) = try { co.buildlog.app.video.VideoSaver.recover(app) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Support.save(app, e); return@launch }
            if (n > 0) message = if (n == 1) "Se guardó sin marca 1 video que había quedado a medias" else "Se guardaron sin marca $n videos que habían quedado a medias"
            if (broken > 0) message = (if (broken == 1) "Un video quedó cortado porque la app se cerró mientras grababa: no se puede reproducir"
                else "$broken videos quedaron cortados porque la app se cerró mientras grababa: no se pueden reproducir") +
                ". No se puso en «Fotos»; se guardó aparte, en Android/data/${app.packageName}/files/videos-a-medias, por si se puede reparar en el PC."
        }
        val left = Img.cameraDirs(app).flatMap { PendingShots.left(it, System.currentTimeMillis()) }
        if (left.isEmpty()) return
        val s = settings
        val style = if (left.any { it.second.mark != null }) Stamp.style(s, runCatching { Stamp.logo(app, s) }.getOrNull()) else null
        left.forEach { (f, p) -> queueShot(f, p, style) }
        message = if (left.size == 1) "Se está guardando 1 foto de la cámara que había quedado pendiente"
            else "Se están guardando ${left.size} fotos de la cámara que habían quedado pendientes"
    }
    /** La foto deja de ser del texto y queda suelta, en su mismo lugar. */
    fun detachPhoto(i: ItemE) = editItem(i.id) { it.copy(parentId = 0) }
    fun saveItem(i: ItemE) = io { dao.updateItem(withTrail(dao.item(i.id), i)) }
    /** [new] con el seguimiento del hallazgo al día ([FindingTrail]): si cambió el estado, cuándo y quién (el nombre de Equipo Dropbox). */
    private fun withTrail(old: ItemE?, new: ItemE) = FindingTrail.next(old, new, TeamStore.member(getApplication()), System.currentTimeMillis())
    /**
     * «No» en una lista de chequeo (0.22): un texto marcado hallazgo Abierto justo debajo de [afterId] (la tabla), con [title] y la
     * observación en [body]. Con [photo] abre la cámara del informe para ese texto: la foto entra en su fila.
     */
    fun addFinding(rid: Long, afterId: Long, title: String, body: String, photo: Boolean) = io {
        val after = dao.item(afterId)?.takeIf { it.reportId == rid }
        val pos = if (after == null) nextPos(rid) else {
            val p = dao.itemsOf(rid).filter { it.id == after.id || it.parentId == after.id }.maxOf { it.position } + 1
            dao.shiftFrom(rid, p); p
        }
        val now = System.currentTimeMillis()
        val id = dao.insertItem(withTrail(null, ItemE(reportId = rid, position = pos, type = "text", title = Limits.cut(title.trim(), Limits.ITEM_TITLE),
            body = Limits.cut(body.trim(), Limits.BODY), status = Finding.OPEN, createdAt = now)))
        if (photo) withContext(Dispatchers.Main) { go(Screen.Camera(rid, 0L, id)) }
    }
    /**
     * Cambia el elemento [id] sobre su fila de AHORA (etapa 4): un cuadro guarda la copia de cuando se abrió, y si mientras tanto
     * una foto nueva corrió las posiciones, guardar esa copia devolvía el elemento a su lugar viejo (una foto quedaba después de
     * «Pendientes»).
     */
    /**
     * Cambia el elemento [id] sobre la fila de AHORA. Con candado: dos toques seguidos (la lista de chequeo en un teléfono lento) no
     * leen la misma fila y el segundo no borra lo del primero (revisión final de la 0.22).
     */
    fun editItem(id: Long, change: (ItemE) -> ItemE) = io { editLock.withLock { dao.item(id)?.let { old -> dao.updateItem(withTrail(old, change(old))) } } }
    private val editLock = kotlinx.coroutines.sync.Mutex()
    /** Quita los textos vacíos que quedaron en el informe [rid] (ver [Leftovers]); no en un informe cerrado. */
    fun dropEmptyTexts(rid: Long) {
        val editing = alive().filterIsInstance<Screen.Edit>().map { it.itemId }.toSet()
        io {
            if (dao.report(rid)?.closed != false) return@io
            val dir = Drafts.dir(getApplication())
            Leftovers.emptyTexts(dao.itemsOf(rid), editing, System.currentTimeMillis()) { Drafts.read(dir, "item", it) != null }
                .forEach { dao.deleteItem(it.id) }
        }
    }
    /** Borra el elemento; si es un texto, también sus fotos. */
    fun deleteItem(i: ItemE) = io {
        if (i.type == "text") dao.itemsOf(i.reportId).filter { it.parentId == i.id }.forEach { delPhoto(it); dao.deleteItem(it.id) }
        delPhoto(i); dao.deleteItem(i.id)
    }
    fun move(list: List<ItemE>, idx: Int, d: Int) = io {
        val j = idx + d
        if (j !in list.indices) return@io
        dao.updateItems(listOf(list[idx].copy(position = list[j].position), list[j].copy(position = list[idx].position)))
    }

    /** Se está armando el PDF de un elemento para compartirlo. */
    var sharingPdf by mutableStateOf(false)
    /**
     * Aviso del PDF de un elemento compartido (signos que no salen, textos cortados): va en un cuadro que queda hasta cerrarlo;
     * en el mensaje corto de Android se cortaba o se iba antes de leerlo (etapa 3).
     */
    var shareNotice by mutableStateOf<String?>(null)
    /**
     * Comparte un elemento como PDF (con el encabezado del informe): un texto con sus fotos, una tabla, una foto, o una
     * sección con todo lo que tiene debajo hasta la siguiente ([ItemShare.piece]).
     */
    fun sharePdf(i: ItemE) {
        if (sharingPdf) return
        sharingPdf = true
        io {
            val app = getApplication<Application>()
            try {
                val r = dao.report(i.reportId) ?: return@io
                val g = dao.group(r.groupId)?.name ?: ""
                val dir = File(app.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
                val name = i.title.ifBlank { when (i.type) { "photo" -> "Foto"; "sketch" -> "Plano"; else -> "Sección" } }
                val f = File(dir, Fmt.safeFileName("${r.title} - $name") + ".pdf")
                val piece = ItemShare.piece(dao.itemsOf(r.id), i)
                val plans = co.buildlog.app.sketch.ReportPlans.prepare(app, piece, settings.paper)
                val ex = PdfExporter(app, settings)
                try {
                    ex.export(g, r, piece, into = f,
                        lookup = dao.itemsOfGroup(r.groupId).associateBy { it.id }, whole = false, plans = plans)
                } finally { co.buildlog.app.sketch.ReportPlans.recycle(plans) }
                withContext(Dispatchers.Main) { Exports.share(app, f) }
                ex.notice()?.let { shareNotice = it } // signos que no salieron o textos cortados, como al exportar el informe
            } catch (e: Exception) { message = "No se pudo armar el PDF: ${e.message ?: e}" }
            finally { sharingPdf = false }
        }
    }

    fun addTemplate(name: String, text: String) = io { dao.insertTemplate(TemplateE(name = name.trim(), text = text)) }
    fun saveTemplate(t: TemplateE) = io { dao.updateTemplate(t) }
    fun deleteTemplate(t: TemplateE) = io { dao.deleteTemplate(t.id) }

    // ---------- copia de seguridad ----------
    var backupBusy by mutableStateOf(false)
    /** Copia elegida para restaurar, ya revisada (falta confirmar). */
    var restoreInfo by mutableStateOf<Backup.Info?>(null)
    // En filesDir (no en la caché): Android puede vaciar la caché mientras se confirma, y desde aquí los archivos se mueven.
    private val restoreTmp get() = File(getApplication<Application>().filesDir, "restaurar")
    private val dbFile get() = getApplication<Application>().getDatabasePath("informes.db")

    fun backup(uri: Uri, includeTeam: Boolean) {
        backupBusy = true
        io {
            val app = getApplication<Application>()
            message = try {
                Sync.reportKeys(app.getSharedPreferences("sync", 0), dao.reportIds())
                app.contentResolver.openOutputStream(uri)!!.use { out ->
                    Backup.write(app, out, dbFile, dao.allReports().size, includeTeam) {
                        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
                    }
                }
                "Copia de seguridad guardada"
            } catch (e: Exception) { "No se pudo crear la copia: ${e.message}" }
            backupBusy = false
        }
    }

    fun prepareRestore(uri: Uri) {
        backupBusy = true
        io {
            try {
                restoreInfo = getApplication<Application>().contentResolver.openInputStream(uri)!!.use { Backup.read(it, restoreTmp) }
            } catch (e: Exception) { message = e.message ?: "No se pudo leer la copia"; restoreTmp.deleteRecursively() }
            backupBusy = false
        }
    }

    /** Ya se está restaurando: un segundo toque no empieza otra restauración encima, ni «Cancelar» borra lo que se está moviendo. */
    private var restoring = false

    fun cancelRestore() { if (restoring) return; restoreInfo = null; io { restoreTmp.deleteRecursively() } }

    /** Reemplaza los datos y reinicia la app (la base y las listas en memoria quedan viejas si no). Una sola vez (etapa 4, hallazgo 4). */
    fun applyRestore() {
        if (restoring) return
        restoring = true
        val app = getApplication<Application>()
        backupBusy = true
        io {
            Sync.cancel(app)
            Db.closeShared()
            try { Backup.apply(app, restoreTmp, dbFile) } catch (e: Exception) {
                // La app se reinicia igual: con la base nueva si alcanzó a moverse, o con la actual si no se tocó.
                app.getSharedPreferences("app", 0).edit().putString("restoreError", e.message ?: e.toString()).commit()
            }
            withContext(Dispatchers.Main) {
                app.startActivity(android.content.Intent.makeRestartActivityTask(android.content.ComponentName(app, MainActivity::class.java)))
                Runtime.getRuntime().exit(0)
            }
        }
    }

    // ---------- subir el PDF al Dropbox del equipo ----------
    var uploading by mutableStateOf(false)
    /** Sube [f] al proyecto vinculado a la carpeta del informe [rid]; [plain]: es solo ese informe y está al día. */
    fun uploadToTeam(f: File, rid: Long, plain: Boolean) {
        if (uploading) return
        uploading = true
        io {
            // Etapa 4 (hallazgo 2): «al día» se confirma al subir: la huella guardada con el PDF sigue siendo la de ahora. Si llegaron
            // fotos después (la cola de la cámara), sube igual pero no queda como subido: la sincronización sube el completo.
            val still: suspend () -> Boolean = {
                dao.report(rid)?.let { r -> lastExports.getString("k$rid", null) == exportKey(r, emptyList(), emptyList()) } == true
            }
            message = try { Sync.uploadExport(getApplication(), rid, f, plain, dao, fresh = still) } catch (e: Throwable) { "No se pudo subir: ${e.message ?: e}" }
            uploading = false
        }
    }
    /** Informe de un PDF de «Mis exportaciones» (0 si no se sabe: PDF de una versión anterior). */
    fun reportOfExport(f: File): Long = lastExports.all.entries.firstOrNull { it.key.startsWith("f") && it.value == f.path }
        ?.key?.removePrefix("f")?.toLongOrNull() ?: 0L
    /** El PDF guardado de [rid] es solo ese informe (sin otros informes ni PDF agregados). */
    fun exportIsPlain(rid: Long) = lastExports.getBoolean("p$rid", false)

    var exporting by mutableStateOf(false)
    var exported by mutableStateOf<File?>(null)
    var exportError by mutableStateOf<String?>(null)
    /** Aviso del último PDF generado: signos que el PDF no puede mostrar o textos de fotos cortados ([PdfExporter.notice]). */
    var exportNotice by mutableStateOf<String?>(null)
    /** Mostrar la hoja de «PDF listo» (compartir, subir a la nube) al terminar de generar. */
    var exportSheet by mutableStateOf(false)
    /** Informe abierto en «Exportar» y lo que se le agrega al PDF: otros informes de la app y PDF del teléfono. */
    var exportFor by mutableLongStateOf(0L)
        private set
    val exportExtras = mutableStateListOf<Long>()
    val exportAnnex = mutableStateListOf<Pair<String, Uri>>()
    /** El PDF ya generado sigue valiendo (nada cambió desde entonces): no hace falta volver a generarlo. */
    var exportCurrent by mutableStateOf(false)

    private val lastExports get() = getApplication<Application>().getSharedPreferences("exportados", 0)

    /** Huella de lo que va en el PDF: informe, agregados, opciones y datos de la empresa (logo, firma). */
    private suspend fun exportKey(r: ReportE, ids: List<Long>, ann: List<Pair<String, Uri>>): String {
        val app = getApplication<Application>()
        val gname = { id: Long -> groups.value.firstOrNull { it.id == id }?.name ?: "" }
        val sb = StringBuilder(Sync.fingerprint(gname(r.groupId), r, dao.itemsOf(r.id), settings, dao.itemsOfGroup(r.groupId).associateBy { it.id }))
        for (x in ids) dao.report(x)?.let { xr ->
            sb.append('+').append(Sync.fingerprint(gname(xr.groupId), xr, dao.itemsOf(xr.id), settings, dao.itemsOfGroup(xr.groupId).associateBy { it.id }))
        }
        ann.forEach { sb.append('#').append(it.second) }
        sb.append(CompanyStore.key(app))
        return sb.toString()
    }

    /** Al entrar a «Exportar»: si el último PDF de este informe sigue al día, se muestra en vez de pedir generarlo otra vez. */
    fun openExport(rid: Long) {
        // Otro informe: el PDF del anterior no se muestra aquí ni un instante (se subiría con este título).
        if (exportFor != rid) { exportFor = rid; exportExtras.clear(); exportAnnex.clear(); exported = null; exportCurrent = false }
        exportError = null; exportSheet = false; exportNotice = null
        refreshExport()
    }

    /** Vuelve a mirar si el PDF guardado de este informe sigue al día (después de cambiar opciones o agregados). */
    fun refreshExport() {
        val rid = exportFor
        val ids = exportExtras.toList(); val ann = exportAnnex.toList()
        io {
            val r = dao.report(rid) ?: return@io
            val path = lastExports.getString("f$rid", null)
            val f = path?.let(::File)?.takeIf { it.exists() }
            val current = f != null && lastExports.getString("k$rid", null) == exportKey(r, ids, ann)
            if (!exportShows(exportFor, rid)) return@io // mientras tanto se abrió otro informe
            exported = f
            exportCurrent = current
        }
    }

    fun export(r: ReportE) {
        exporting = true; exportError = null; exportNotice = null
        val app = getApplication<Application>()
        val ids = exportExtras.toList(); val ann = exportAnnex.toList()
        val annex = ann.map { (n, u) -> PdfExporter.Annex(n) { app.contentResolver.openInputStream(u)!! } }
        viewModelScope.launch {
            try {
                var notice: String? = null
                var current = true
                val (f, key) = withContext(Dispatchers.IO) {
                    val gname = { id: Long -> groups.value.firstOrNull { it.id == id }?.name ?: "" }
                    // Etapa 4 (hallazgo 2): la huella va ANTES de leer los elementos. Si la cola de la cámara guarda fotos mientras
                    // tanto, la huella queda vieja (el PDF dice «cambiaste algo») y no al revés: un PDF sin esas fotos con la huella
                    // que sí las tiene, que la sincronización daba por subido.
                    val key = exportKey(r, ids, ann)
                    val extra = ids.mapNotNull { x -> dao.report(x)?.let { it to dao.itemsOf(it.id) } }
                    val lookup = (listOf(r.groupId) + extra.map { it.first.groupId }).distinct().flatMap { dao.itemsOfGroup(it) }.associateBy { it.id }
                    val items = dao.itemsOf(r.id)
                    // Los planos del informe con su mapa de fondo (sin planos no hace nada).
                    val plans = co.buildlog.app.sketch.ReportPlans.prepare(app, items + extra.flatMap { it.second }, settings.paper)
                    val ex = PdfExporter(app, settings)
                    val out = try {
                        ex.export(gname(r.groupId), r, items, lookup = lookup, extra = extra, annex = annex, plans = plans, groupName = gname)
                    } finally { co.buildlog.app.sketch.ReportPlans.recycle(plans) }
                    notice = ex.notice()
                    // Copia en Documents/BuildLog/<proyecto> (Android 10 o más); la de antes de este informe se reemplaza.
                    DocsStore.keep(app, out, gname(r.groupId), "application/pdf")?.let { u ->
                        lastExports.getString("d${r.id}", null)?.takeIf { it != u.toString() }?.let { DocsStore.delete(app, Uri.parse(it)) }
                        lastExports.edit().putString("d${r.id}", u.toString()).apply()
                    }
                    // ¿Llegó algo mientras se armaba? Entonces «PDF anterior: cambiaste algo», no «PDF listo».
                    current = dao.report(r.id)?.let { exportKey(it, ids, ann) } == key
                    out to key
                }
                // El PDF anterior de este mismo informe se reemplaza: así no se acumulan copias en Mis exportaciones.
                lastExports.getString("f${r.id}", null)?.let { old -> if (old != f.path) File(old).delete() }
                lastExports.edit().putString("f${r.id}", f.path).putString("k${r.id}", key).putBoolean("p${r.id}", ids.isEmpty() && ann.isEmpty()).apply()
                // Solo si sigue abierto este informe en Exportar (hallazgo 1); si no, queda guardado para cuando se abra.
                if (exportShows(exportFor, r.id)) { exported = f; exportCurrent = current; exportSheet = true; exportNotice = notice }
                else message = "Listo el PDF de «${r.title}»: está en Exportar de ese informe y en Mis exportaciones"
            } catch (e: Throwable) {
                val why = if (NoSpace.matches(e)) NoSpace.MESSAGE else e.message ?: e.toString()
                if (exportShows(exportFor, r.id)) exportError = why else message = "No se pudo exportar «${r.title}»: $why"
            }
            exporting = false
        }
    }

    // La limpieza y lo que quedó a medias, al abrir. De último en la clase: corre en otro hilo y usa lo de arriba, que antes podía no existir
    // todavía. Es de mantenimiento: si algo falla, queda en «Reportar un problema» y la app abre igual (0.33.2; antes la cerraba).
    init {
        viewModelScope.launch(Dispatchers.IO) {
            listOf<suspend () -> Unit>(
                // La copia descomprimida de una restauración que no se confirmó (Android cerró la app con el cuadro abierto): al abrir
                // aún no hay ninguna elegida, así que sobra (etapa 4).
                { restoreTmp.deleteRecursively() },
                // Los GeoJSON del plano de fondo de antes de la 0.18.1 (ya no se usan: el plano lo dibuja la app).
                { File(app.cacheDir, "planos").deleteRecursively() },
                { recoverCamera() },
                { recoverShots() },
                { Trash.purge(dao, Img.dir(app), System.currentTimeMillis() - TRASH_DAYS * 86_400_000L) },
                { Img.cleanCameraCache(app) },
                {
                    val keep = HashSet<String>().apply { addAll(dao.photoNames()); addAll(dao.shotNames()) }
                    co.buildlog.app.camera.MiniMap.clean(app, keep, System.currentTimeMillis() - 86_400_000L)
                },
            ).forEach {
                try { it() } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { if (NoSpace.matches(e)) message = NoSpace.MESSAGE else Support.save(app, e) }
            }
        }
    }
}
