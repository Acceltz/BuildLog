package co.buildlog.app.sketch

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Preferencias del modo Esquema (etapa 7): planos fijados, carpetas del explorador y la configuración del editor. Van en las
 * preferencias «esquema» del teléfono (las mismas de [SketchCamera]): no son parte de ningún plano ni de la huella de los informes.
 */
object SketchPrefs {
    /** Fondo del editor: el mapa, papel blanco o negro (como el espacio modelo de AutoCAD). */
    enum class Bg(val key: String, val label: String) { MAP("map", "Mapa"), PAPER("paper", "Papel blanco"), DARK("dark", "Negro (como AutoCAD)") }

    /**
     * La configuración del editor. [views]: sistemas en que se ven las coordenadas (EPSG en texto, «WGS84» = grados decimales,
     * «DMS» = grados, minutos y segundos). [showCrs]: el sistema del plano en pantalla (apagado: pedido del usuario).
     */
    data class Opts(
        val showCrs: Boolean = false,
        val showCenter: Boolean = false,
        val views: Set<String> = setOf(Proj.NATIONAL.epsg.toString(), "WGS84"),
        val bg: Bg = Bg.MAP,
        val blocks: Boolean = true,
        val newEpsg: Int = Proj.NATIONAL.epsg,
        val ortho: Boolean = false,
        val polar: Boolean = false,
        val osnap: Boolean = true,
        val magnifier: Boolean = true,
        val fills: Boolean = true,
        val names: Boolean = true,
        val planGray: Boolean = false,
        val grid: Boolean = true,
        /** «Nuevo plano» sobre el mapa (0.19.0; si no, en metros locales): se recuerda lo último escogido. */
        val newOnMap: Boolean = true,
        /** Los imanes a objetos puestos ([Snap.key]), el imán a las líneas del plano de fondo y el cursor separado del dedo (0.19.0). */
        val snaps: Set<String> = Snap.DEFAULT.map { it.key }.toSet(),
        val planSnap: Boolean = true,
        val aim: Boolean = true,
        /** Lo último escogido en «Revisar vía» (norma INVÍAS): categoría, terreno y velocidad de diseño (km/h). */
        val normCat: String = RoadCat.SEC.key,
        val normTerrain: String = Terrain.MOUNT.key,
        val normSpeed: Int = 50,
        /** Los bloques nuevos (zapatas, columnas, vigas…) se ponen en 3D (0.19.0). */
        val blocks3d: Boolean = false,
        /** La tolerancia de «Lo construido» (cm), como se escribió (0.30.0). */
        val tolUp: String = "2",
        val tolDown: String = "2",
    )

    private fun p(c: Context) = c.getSharedPreferences("esquema", Context.MODE_PRIVATE)

    private var cached by mutableStateOf<Opts?>(null)

    fun opts(c: Context): Opts = cached ?: read(c).also { cached = it }

    private fun read(c: Context): Opts {
        val s = p(c); val d = Opts()
        return Opts(
            showCrs = s.getBoolean("verSistema", d.showCrs),
            showCenter = s.getBoolean("verCentro", d.showCenter),
            views = s.getStringSet("sistemasVer", null)?.toSet()?.takeIf { it.isNotEmpty() } ?: d.views,
            bg = Bg.entries.firstOrNull { it.key == s.getString("fondo", null) } ?: d.bg,
            blocks = s.getBoolean("bloques", d.blocks),
            newEpsg = Proj.byEpsg(s.getInt("epsgNuevo", d.newEpsg)).epsg,
            ortho = s.getBoolean("orto", d.ortho),
            polar = s.getBoolean("polar", d.polar),
            osnap = s.getBoolean("imanObjetos", d.osnap),
            magnifier = s.getBoolean("lupa", d.magnifier),
            fills = s.getBoolean("rellenos", d.fills),
            names = s.getBoolean("nombres", d.names),
            planGray = s.getBoolean("planoGris", d.planGray),
            grid = s.getBoolean("cuadricula", d.grid),
            newOnMap = s.getBoolean("nuevoEnMapa", d.newOnMap),
            snaps = s.getStringSet("imanes", null)?.toSet() ?: d.snaps,
            planSnap = s.getBoolean("imanPlano", d.planSnap),
            aim = s.getBoolean("cursorSeparado", d.aim),
            blocks3d = s.getBoolean("bloques3d", d.blocks3d),
            normCat = s.getString("normaCategoria", null) ?: d.normCat,
            normTerrain = s.getString("normaTerreno", null) ?: d.normTerrain,
            normSpeed = s.getInt("normaVelocidad", d.normSpeed),
            tolUp = s.getString("toleranciaEncima", null) ?: d.tolUp,
            tolDown = s.getString("toleranciaDebajo", null) ?: d.tolDown,
        )
    }

    fun set(c: Context, o: Opts) {
        p(c).edit().putBoolean("verSistema", o.showCrs).putBoolean("verCentro", o.showCenter).putStringSet("sistemasVer", o.views)
            .putString("fondo", o.bg.key).putBoolean("bloques", o.blocks).putInt("epsgNuevo", o.newEpsg).putBoolean("orto", o.ortho)
            .putBoolean("polar", o.polar).putBoolean("imanObjetos", o.osnap).putBoolean("lupa", o.magnifier).putBoolean("rellenos", o.fills)
            .putBoolean("nombres", o.names).putBoolean("planoGris", o.planGray).putBoolean("cuadricula", o.grid)
            .putBoolean("nuevoEnMapa", o.newOnMap).putStringSet("imanes", o.snaps).putBoolean("imanPlano", o.planSnap)
            .putBoolean("cursorSeparado", o.aim).putBoolean("bloques3d", o.blocks3d).putString("normaCategoria", o.normCat).putString("normaTerreno", o.normTerrain)
            .putInt("normaVelocidad", o.normSpeed).putString("toleranciaEncima", o.tolUp).putString("toleranciaDebajo", o.tolDown).apply()
        cached = o
    }

    fun update(c: Context, f: (Opts) -> Opts) = set(c, f(opts(c)))

    // ---------- fijados ----------
    private var pins by mutableStateOf<Set<String>?>(null)
    fun pinned(c: Context): Set<String> = pins ?: (p(c).getStringSet("fijados", null)?.toSet() ?: emptySet()).also { pins = it }
    fun pin(c: Context, id: String, on: Boolean) {
        val n = if (on) pinned(c) + id else pinned(c) - id
        p(c).edit().putStringSet("fijados", n).apply(); pins = n
    }

    // ---------- la cinta del editor (0.23) ----------
    /** La última sección de la cinta que se abrió (el nombre de su [Cat]); nula si nunca. Queda abierta al pasar a «editar». */
    fun lastCat(c: Context): String? = p(c).getString("seccion", null)
    fun setLastCat(c: Context, key: String) { if (lastCat(c) != key) p(c).edit().putString("seccion", key).apply() }

    // ---------- carpetas del explorador (permiso de Android por carpeta) ----------
    private var dirs by mutableStateOf<List<String>?>(null)
    fun folders(c: Context): List<String> = dirs ?: (p(c).getString("carpetas", "") ?: "").split('\n').filter { it.isNotBlank() }.also { dirs = it }
    fun setFolders(c: Context, l: List<String>) { p(c).edit().putString("carpetas", l.distinct().joinToString("\n")).apply(); dirs = l.distinct() }

    // ---------- medidas de fábrica de los bloques (Biblioteca) ----------
    /** Las medidas que se guardaron como de fábrica para [k]; nulas = las de la app. */
    fun blockDefault(c: Context, k: Kind): El? = p(c).getString("bloque_" + k.key, null)?.let { t ->
        runCatching { SketchJson.read("""{"els":[$t]}""").els.firstOrNull()?.takeIf { it.kind == k } }.getOrNull()
    }

    fun setBlockDefault(c: Context, e: El?, k: Kind) {
        if (e == null) { p(c).edit().remove("bloque_" + k.key).apply(); return }
        val one = SketchJson.write(Sketch("x", "", els = listOf(e.copy(id = 1, pts = listOf(P(0.0, 0.0)), ks = null))))
        val el = org.json.JSONObject(one).getJSONArray("els").getJSONObject(0).toString()
        p(c).edit().putString("bloque_" + k.key, el).apply()
    }
}
