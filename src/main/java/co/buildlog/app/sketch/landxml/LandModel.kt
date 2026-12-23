package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P

/*
 * Lo que trae un LandXML de Civil 3D (0.25.0, etapa 10.2): los datos reales del diseño, no su dibujo. Todo en metros y en el
 * sistema de coordenadas del archivo, con x = Este e y = Norte (ojo: el LandXML escribe los puntos como «Norte Este Cota»).
 * Las abscisas de los ejes, perfiles y secciones son las INTERNAS (la distancia por el eje desde [LxAlignment.staStart]); la que
 * se muestra sale de las ecuaciones de abscisa ([StaEq]), que Civil 3D exporta solo como informativas y la app aplica.
 *
 * Lo leen [LandXmlReader] (archivo → datos), [LandDrawing] (datos → el dibujo del plano) y LandQuery («Dónde estás», la sección).
 */

/** Qué partes del archivo se leen: [ALIGNMENTS] ejes con perfiles y secciones; [SURFACES]; [PIPES] redes de tuberías; [OTHERS] puntos, parcelas y líneas de rasgo. */
enum class LandPart {
    ALIGNMENTS, SURFACES, PIPES, OTHERS;

    companion object {
        val ALL: Set<LandPart> = entries.toSet()
    }
}

/**
 * Una ecuación de abscisa: desde la abscisa interna [internal] (y hasta la siguiente ecuación), la abscisa que se muestra es
 * [ahead] + (interna − [internal]). [back]: la que se mostraba justo antes (solo informativa).
 */
class StaEq(val internal: Double, val ahead: Double, val back: Double)

/**
 * Un perfil del eje. [design]: rasante (ProfAlign, con sus curvas verticales) o terreno (ProfSurf, puntos sueltos).
 * Por cada punto: abscisa interna [sta], cota [z] y, en la rasante, el largo de la curva vertical antes ([lenIn]) y después
 * ([lenOut]) de ese PVI (0 = sin curva; una parábola simétrica de largo L tiene L/2 y L/2; una curva circular se toma como
 * parábola del mismo largo). En el terreno, [lenIn] y [lenOut] van en 0 y entre puntos se interpola en línea recta.
 */
class LxProfile(val name: String, val design: Boolean, val sta: DoubleArray, val z: DoubleArray, val lenIn: DoubleArray, val lenOut: DoubleArray) {
    val size get() = sta.size
}

/**
 * Una superficie de una sección transversal: [off] desplazamientos (m; POSITIVO A LA DERECHA mirando hacia donde crecen las
 * abscisas, como Civil 3D; ojo, [co.buildlog.app.sketch.ProjectAxis.Station.off] es positivo a la izquierda) y [z] cotas.
 * [design]: la del diseño (DesignCrossSectSurf) o una de terreno (CrossSectSurf). [part]: es una pieza suelta (la forma de la
 * carpeta, un área de material…), solo para dibujarla: no es una línea de lado a lado (0.28.0, [LandSections]). Un NaN en [z]
 * corta la línea.
 */
class LxSectionSurf(val name: String, val design: Boolean, val off: DoubleArray, val z: DoubleArray, val part: Boolean = false)

/** Una sección transversal (de las líneas de muestreo de Civil 3D) en la abscisa interna [sta]. */
class LxSection(val sta: Double, val name: String, val surfs: List<LxSectionSurf>)

/**
 * Un eje (alineamiento). [pts]: el eje ya densificado (rectas, curvas circulares y espirales; un vértice al menos cada metro en
 * las curvas), en el sistema del archivo; la abscisa interna de un punto es [staStart] + lo recorrido por [pts]. [eqs]: ecuaciones
 * de abscisa en orden de abscisa interna. [profiles]: rasante(s) y terreno(s); [sections]: en orden de abscisa.
 */
class LxAlignment(
    val name: String,
    val desc: String,
    val staStart: Double,
    val pts: List<P>,
    val eqs: List<StaEq>,
    val profiles: List<LxProfile>,
    val sections: List<LxSection>,
) {
    val length: Double get() = pts.zipWithNext().sumOf { (a, b) -> (b - a).len() }
    /** La primera rasante, o nula. */
    fun design(): LxProfile? = profiles.firstOrNull { it.design }
    /** El primer perfil de terreno, o nulo. */
    fun ground(): LxProfile? = profiles.firstOrNull { !it.design }

    /** La abscisa que se muestra (la de las ecuaciones [eqs]) para la abscisa interna [internal]. Sin ecuaciones, la misma. */
    fun shown(internal: Double): Double {
        var out = internal
        for (e in eqs) if (internal >= e.internal - 1e-9) out = e.ahead + (internal - e.internal) else break
        return out
    }

    /**
     * La abscisa interna de la que se muestra [shown]: la primera, en orden por el eje, que cae dentro del eje (con ecuaciones
     * hacia atrás una abscisa mostrada puede salir dos veces) o, con [near], la más cercana a esa. Nula si ninguna cae entre [staStart] y el final.
     */
    fun internalOf(shown: Double, near: Double? = null): Double? =
        internalsOf(shown).let { l -> if (near == null) l.firstOrNull() else l.minByOrNull { kotlin.math.abs(it - near) } }

    /** Todas las internas que se muestran como [shown], en orden por el eje: con ecuaciones hacia atrás puede haber dos. */
    fun internalsOf(shown: Double): List<Double> {
        if (!shown.isFinite()) return emptyList()
        val end = staStart + length
        val from = listOf(staStart) + eqs.map { it.internal }
        val base = listOf(staStart) + eqs.map { it.ahead }
        val out = ArrayList<Double>()
        for (i in from.indices) {
            val to = if (i + 1 < from.size) from[i + 1] else end
            val k = from[i] + (shown - base[i])
            // En las puntas, 1 cm: la abscisa final se muestra redondeada al centímetro.
            if (k < from[i] - (if (i == 0) 0.01 else 1e-6) || k > to + (if (i == from.lastIndex) 0.01 else 1e-6)) continue
            val v = k.coerceIn(staStart, end)
            if (out.none { kotlin.math.abs(it - v) < 1e-3 }) out += v
        }
        return out
    }
}

/**
 * Una superficie TIN: [xyz] los vértices (x = Este, y = Norte, z = cota; tres números por vértice) y [tri] los triángulos (tres
 * índices de vértice, base 0, por triángulo; ya sin las caras ocultas del archivo). [made]: no viene en el archivo, se armó en la app
 * con puntos medidos ([Made]).
 */
class LxSurface(val name: String, val desc: String, val xyz: DoubleArray, val tri: IntArray, val made: Boolean = false) {
    val nPts get() = xyz.size / 3
    val nTri get() = tri.size / 3
}

/** Un volumen que ya venía calculado en el archivo (superficie de volumen de Civil 3D), en m³: de [base] a [compare]. */
class LxVolume(val name: String, val base: String, val compare: String, val cut: Double, val fill: Double)

/** Qué es una superficie: el terreno, algo del diseño, o no se sabe por el nombre (lo dice el usuario). */
enum class SurfRole(val label: String, val key: String) { GROUND("Terreno", "terreno"), DESIGN("Diseño", "diseno"), UNKNOWN("Sin definir", "") }

/**
 * Una estructura de una red de tuberías (pozo, sumidero, cámara…): [at] su centro; [rim] cota de la tapa; [sump] cota del fondo;
 * [size] su ancho o diámetro (m) si lo trae; [inverts] cota de batea de cada tubo que llega o sale (por nombre del tubo).
 */
class LxStruct(val name: String, val network: String, val desc: String, val at: P, val rim: Double?, val sump: Double?, val size: Double?,
               val inverts: Map<String, Double>)

/**
 * Un tubo: va de [a] a [b] (los centros de sus estructuras [from] y [to], si el archivo no trae otros puntos); [dia] diámetro
 * interior o alto (m); [invA] e [invB] cotas de batea en cada punta; [slope] pendiente (m/m, positiva si baja de [a] a [b]).
 */
class LxPipe(val name: String, val network: String, val desc: String, val from: String?, val to: String?, val a: P, val b: P,
             val dia: Double?, val material: String, val invA: Double?, val invB: Double?, val slope: Double?)

/** Un punto COGO. */
class LxPoint(val name: String, val code: String, val desc: String, val at: P, val z: Double?)

/** Una línea suelta del archivo: el borde de una parcela ([parcel]) o una línea de rasgo o de plano (feature line, plan feature). */
class LxLine(val name: String, val parcel: Boolean, val pts: List<P>, val z: DoubleArray?)

/**
 * Todo lo leído de un LandXML. [epsg]: el sistema del archivo si se reconoce (nulo: se ubica como un DXF sin GEODATA);
 * [csName]: el nombre que trae el archivo. [notShown]: lo que el archivo trae y la app no muestra, por tipo («Corredores»: 2);
 * [warnings]: avisos para el usuario (topes, partes dañadas); [truncated]: el archivo se acabó antes de tiempo.
 */
class LandData(
    val epsg: Int?,
    val csName: String?,
    val app: String,
    val alignments: List<LxAlignment>,
    val surfaces: List<LxSurface>,
    val structs: List<LxStruct>,
    val pipes: List<LxPipe>,
    val points: List<LxPoint>,
    val lines: List<LxLine>,
    val notShown: Map<String, Int> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val truncated: Boolean = false,
    val volumes: List<LxVolume> = emptyList(),
    /** Metros por unidad del archivo: en largos y cotas ([unit]) y en diámetros ([diaUnit]). Para devolverlo en sus unidades (0.29.0). */
    val unit: Double = 1.0,
    val diaUnit: Double = 0.001,
    /** Lo leído del archivo, si esto ya trae cambios hechos en la app ([LandEdits.apply]). */
    val original: LandData? = null,
    /** Los nombres que puso la app a superficies y ejes que venían sin nombre. */
    val unnamed: Set<String> = emptySet(),
) {
    val isEmpty get() = alignments.isEmpty() && surfaces.isEmpty() && structs.isEmpty() && pipes.isEmpty() && points.isEmpty() && lines.isEmpty()
}

/**
 * Los nombres de las capas del plano de un LandXML (0.25.0): los usan el dibujo ([LandDrawing]), lo que se toca ([LandPick]) y
 * «Dónde estás», y quedan guardados en lo que el usuario apaga o congela ([co.buildlog.app.sketch.dxfin.PlanBase.vis]):
 * NO CAMBIARLOS. Sin caracteres que AutoCAD no acepta en un nombre de capa.
 */
object LandLayers {
    const val AXES = "Ejes"
    const val STATIONS = "Ejes - abscisas"
    const val PIPES = "Tuberías"
    const val STRUCTS = "Pozos y estructuras"
    const val POINTS = "Puntos"
    const val PARCELS = "Parcelas"
    const val LINES = "Líneas de rasgo"

    private val BAD = Regex("[<>/\\\\\":;?*|,=`]")

    internal fun plain(n: String) = n.replace(BAD, " ").replace(Regex("\\s+"), " ").trim().take(60).ifBlank { "sin nombre" }

    /** El nombre de la superficie [i] de [data] para sus capas: sin caracteres prohibidos, corto y sin repetirse («Terreno (2)»). */
    fun surface(data: LandData, i: Int): String {
        val mine = plain(data.surfaces[i].name)
        val before = (0 until i).count { plain(data.surfaces[it].name).equals(mine, ignoreCase = true) }
        return if (before == 0) mine else "$mine (${before + 1})"
    }

    /** La capa de las curvas de nivel de la superficie [i] (se ve al abrir). */
    fun contours(data: LandData, i: Int) = "Superficie ${surface(data, i)} - curvas"

    /** La capa de los colores por cota de la superficie [i] (apagada al abrir). */
    fun colors(data: LandData, i: Int) = "Superficie ${surface(data, i)} - colores"
}
