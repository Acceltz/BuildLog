package co.buildlog.app.sketch

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Los dos estados del editor de planos (0.23): [VER] = «solo ver» (el plano a pantalla completa, sin la cinta; nada lo cambia sin
 * tocar «Editar») y [EDITAR] = la pantalla de siempre, con la cinta.
 */
enum class Mode { VER, EDITAR }

/** Lo puro de «solo ver» y «editar» (sin Android): se prueba en el PC (`PlanoSoloVerTest`). */
object PlanMode {
    /**
     * Cómo abre un plano: con [measure] (vino de «Agregar al informe › Medida del plano») en «solo ver» con Medir abierto; uno
     * recibido sin nada dibujado encima o uno emitido sin cambios, en «solo ver»; lo demás (borrador, plano nuevo vacío), en «editar».
     */
    fun initial(s: Sketch, measure: Boolean): Mode = when {
        measure -> Mode.VER
        s.base != null && s.els.isEmpty() -> Mode.VER
        s.issued != null && !PlanIssue.isDraft(s) -> Mode.VER
        else -> Mode.EDITAR
    }

    /** Plano nuevo vacío: sin plano de fondo y sin nada dibujado. */
    fun isNewEmpty(s: Sketch) = s.base == null && s.els.isEmpty()

    /**
     * La sección de la cinta que queda abierta al pasar a «editar»: en un plano nuevo vacío, «Obra»; si no, la última usada ([last]:
     * el nombre de su [Cat], guardado en [SketchPrefs]) o, si no hay, «Obra».
     */
    fun openCat(s: Sketch, last: String?): Cat =
        if (isNewEmpty(s)) Cat.BLOCKS else Cat.entries.firstOrNull { it.name == last } ?: Cat.BLOCKS

    /**
     * «DWG 2018», «DXF 2013»: el tipo del archivo recibido (por su extensión) y el año de AutoCAD de su versión ([version]: «AC1032»);
     * «LandXML» para un .xml o un .zip, o si lo leído es un LandXML (como la tarjeta de Planos, [PlanCards.kind]).
     */
    fun fileKind(name: String, version: String?): String {
        if (PlanCards.needsLook(name) || version == co.buildlog.app.sketch.dxfin.PlanMissing.LANDXML) return co.buildlog.app.sketch.dxfin.PlanMissing.LANDXML
        val kind = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) { "dwg" -> "DWG"; "dxf" -> "DXF"; else -> "Plano" }
        val year = when (version?.trim()?.uppercase(Locale.ROOT)) {
            "AC1009" -> "R12"; "AC1012" -> "R13"; "AC1014" -> "R14"; "AC1015" -> "2000"; "AC1018" -> "2004"; "AC1021" -> "2007"
            "AC1024" -> "2010"; "AC1027" -> "2013"; "AC1032" -> "2018"; else -> null
        }
        return if (year == null) kind else "$kind $year"
    }

    /**
     * El estado debajo del nombre en «solo ver»: «Emitido Rev 2 · solo ver», «Recibido · DWG 2018 · solo ver» o «Borrador · solo ver»
     * («Borrador · Rev 3 · solo ver» si cambió después de emitir la 2). [version]: la del archivo recibido, cuando ya se leyó.
     */
    fun viewState(s: Sketch, version: String?): String {
        val issued = s.issued
        val head = when {
            issued != null && !PlanIssue.isDraft(s) -> "Emitido Rev ${issued.rev}"
            s.base != null && s.els.isEmpty() && issued == null -> "Recibido · " + fileKind(s.base.name, version)
            else -> PlanIssue.label(s)
        }
        return "$head · solo ver"
    }

    /**
     * La escala de la pantalla (el «500» de 1:500): [ppm] píxeles por metro del plano y [dpi] puntos por pulgada de la pantalla,
     * redondeada a dos cifras (1:487 → 1:490). Nula si no se puede calcular.
     */
    fun scale(ppm: Double, dpi: Double): Long? {
        if (!ppm.isFinite() || ppm <= 0 || !dpi.isFinite() || dpi <= 0) return null
        val n = dpi / (ppm * 0.0254)
        if (!n.isFinite() || n <= 0) return null
        if (n < 10) return maxOf(1L, n.roundToLong())
        val step = 10.0.pow(floor(log10(n)) - 1)
        return ((n / step).roundToLong() * step).roundToLong()
    }

    /** Un entero con puntos de miles: 4880372 → «4.880.372». */
    fun thousands(v: Long): String = String.format(Locale.US, "%,d", v).replace(',', '.')

    /**
     * La línea de abajo a la izquierda: «E 4.880.372 · N 2.070.481 · 1:500» (sobre el mapa, en metros enteros del sistema del plano)
     * o «X 12,50 · Y 40,20 · 1:500» (metros locales).
     */
    fun coordsLine(p: P, geo: Boolean, scale: Long?): String {
        val at = if (geo) "E ${thousands(p.x.roundToLong())} · N ${thousands(p.y.roundToLong())}"
            else "X ${Coords.meters(p.x)} · Y ${Coords.meters(p.y)}"
        return if (scale == null) at else "$at · 1:${thousands(scale)}"
    }

    /**
     * «Tú · K12+352 · 3,2 m izq. · corte 1,20 m»: donde está quien mira. [k] la abscisa (redondeada al metro); [off] la distancia al
     * eje (m, positiva a la izquierda; redondeada a 0,1 m: «en el eje» si da 0); [cut] el corte (positivo: el terreno queda arriba
     * de la rasante) o el relleno (negativo), redondeado a 0,01 m («en rasante» si da 0). Lo que no se sabe (nulo) no sale; nula
     * sin abscisa (solo se ve el punto).
     */
    fun meLabel(k: Double?, off: Double? = null, cut: Double? = null): String? {
        val kk = k?.takeIf { it.isFinite() } ?: return null
        val parts = mutableListOf("Tú", Geom.abscisa(kk.roundToLong().toDouble()))
        off?.takeIf { it.isFinite() }?.let { o ->
            val d = abs(o * 10).roundToLong() / 10.0
            parts += if (d < 0.05) "en el eje" else "${Geom.num(d, 1)} m ${if (o > 0) "izq." else "der."}"
        }
        cut?.takeIf { it.isFinite() }?.let { c ->
            val d = abs(c * 100).roundToLong() / 100.0
            parts += when { d < 0.005 -> "en rasante"; c > 0 -> "corte ${Geom.num(d, 2)} m"; else -> "relleno ${Geom.num(d, 2)} m" }
        }
        return parts.joinToString(" · ")
    }

    /**
     * La abscisa y la distancia al eje (m; positiva a la izquierda) de [p] (en el sistema de [s]): primero los ejes del propio plano;
     * si no tiene (o el punto queda lejos de ellos) y va sobre el mapa, los ejes del plano LandXML abierto ([plan], 0.25.0) y si no
     * los del proyecto ([project], de [ProjectAxis]). Solo si cae entre el comienzo y el final de un eje y a menos de
     * [ProjectAxis.MAX_OFF] m. Nula si no hay. La abscisa es la que se muestra (con las ecuaciones de abscisa del eje).
     */
    fun station(s: Sketch, p: P, project: List<ProjectAxis.Axis>, plan: List<ProjectAxis.Axis> = emptyList()): Pair<Double, Double>? {
        s.chainage(p)?.second?.takeIf { it.within && abs(it.off) <= ProjectAxis.MAX_OFF }?.let { return it.k to it.off }
        return onAxes(s, p, plan, project)?.let { it.k to it.off }
    }

    /** Lo de [station] sin los ejes propios del plano: sobre los de [plan] y, si no, los de [project], con el eje; nula sin mapa. */
    fun onAxes(s: Sketch, p: P, plan: List<ProjectAxis.Axis>, project: List<ProjectAxis.Axis>): ProjectAxis.Station? {
        if (!s.geo || (plan.isEmpty() && project.isEmpty())) return null
        val ll = Proj.inverse(s.crs, p.x, p.y)
        return ProjectAxis.station(plan, ll[0], ll[1]) ?: ProjectAxis.station(project, ll[0], ll[1])
    }

    /** Dos toques seguidos (menos de [window] ms entre uno y otro) en el plano: salir de «Pantalla completa». */
    class DoubleTap(private val window: Long = 350L) {
        private var last = -1L
        /** Un toque a la hora [now] (ms); verdadero si con el anterior hace dos toques (y vuelve a empezar). */
        fun tap(now: Long): Boolean {
            val two = last >= 0 && now - last in 0..window
            last = if (two) -1L else now
            return two
        }
    }
}
