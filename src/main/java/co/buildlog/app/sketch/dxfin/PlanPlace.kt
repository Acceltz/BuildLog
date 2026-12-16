package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.Crs
import co.buildlog.app.sketch.CsDef
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Proj
import kotlin.math.*

/** Cómo se ubicó el plano en el mapa. */
enum class How { GEODATA, GUESS, POINTS, MANUAL }

/**
 * Semejanza del plano al sistema del esquema: w = w0 + a·(p − p0), con a = ([ar], [ai]) un número complejo (escala y giro). Se
 * guarda con un punto de cada lado ([p0], [w0]) para no perder precisión con coordenadas de millones.
 */
data class Fit(val p0: P, val w0: P, val ar: Double, val ai: Double) {
    fun map(p: P): P { val dx = p.x - p0.x; val dy = p.y - p0.y; return P(w0.x + ar * dx - ai * dy, w0.y + ai * dx + ar * dy) }
    fun inverse(w: P): P {
        val d = ar * ar + ai * ai
        val dx = w.x - w0.x; val dy = w.y - w0.y
        return P(p0.x + (ar * dx + ai * dy) / d, p0.y + (ar * dy - ai * dx) / d)
    }
    val scale get() = hypot(ar, ai)
    val rotDeg get() = Math.toDegrees(atan2(ai, ar))
    val isIdentity get() = ar == 1.0 && ai == 0.0 && p0 == w0

    companion object {
        val ID = Fit(P(0.0, 0.0), P(0.0, 0.0), 1.0, 0.0)
        fun scale(f: Double) = Fit(P(0.0, 0.0), P(0.0, 0.0), f, 0.0)

        /** La que lleva [p1] a [w1] y [p2] a [w2]; nula si los puntos de un lado coinciden. */
        fun twoPoints(p1: P, p2: P, w1: P, w2: P): Fit? {
            val px = p2.x - p1.x; val py = p2.y - p1.y
            val wx = w2.x - w1.x; val wy = w2.y - w1.y
            val d = px * px + py * py
            if (d < 1e-18 || wx * wx + wy * wy < 1e-18) return null
            // a = (w2 − w1) / (p2 − p1)
            return Fit(p1, w1, (wx * px + wy * py) / d, (wy * px - wx * py) / d)
        }
    }
}

/** Dónde quedó el plano: en el sistema [epsg] (el del esquema) por medio de [fit]. */
data class Placement(val epsg: Int, val fit: Fit, val how: How)

/** Lo que dice el GEODATA: la ubicación, si la app conoce el sistema, y el nombre del sistema que trae. */
class GeoResult(val placement: Placement?, val name: String?)

/** Un sistema posible para el plano: con [unit] (metros por unidad del dibujo) su centro cae en ([lat], [lon]), a [km] del teléfono. */
class Candidate(val crs: Crs, val unit: Double, val lat: Double, val lon: Double, val km: Double?) {
    fun placement() = Placement(crs.epsg, if (unit == 1.0) Fit.ID else Fit.scale(unit), How.GUESS)
}

/**
 * Ubicar un plano recibido en el mapa: por su GEODATA ([fromGeo]) o adivinando el sistema por el tamaño de sus coordenadas, con el
 * GPS para desempatar ([guess]). Si nada sirve (coordenadas locales), el usuario toca dos puntos ([Fit.twoPoints]).
 */
object PlanPlace {
    /** Más lejos que esto del teléfono, la app pregunta antes de dar por buena la ubicación. */
    const val FAR_KM = 30.0

    /** Orden de preferencia cuando no hay GPS: el Origen Nacional, Bogotá y luego las zonas de más a menos pobladas. */
    private val ORDER = listOf(9377, 6247, 3116, 3115, 3117, 3118, 3114)

    /**
     * Zona de uso de cada sistema (latitud y longitud mínimas y máximas), del registro EPSG tal como lo trae PROJ 9
     * (`projinfo EPSG:xxxx`, QGIS 3.44), con 0,1° de margen al usarla.
     */
    private val AREA = mapOf(
        9377 to doubleArrayOf(-4.23, -84.77, 15.51, -66.87),
        3114 to doubleArrayOf(1.23, -79.1, 2.48, -78.58),
        3115 to doubleArrayOf(0.03, -78.59, 10.21, -75.58),
        3116 to doubleArrayOf(-2.51, -75.59, 11.82, -72.58),
        3117 to doubleArrayOf(-4.23, -72.59, 12.52, -69.58),
        3118 to doubleArrayOf(-2.25, -69.59, 6.31, -66.87),
        6247 to doubleArrayOf(4.45, -74.27, 4.85, -73.98),
    )
    private const val MARGIN = 0.1

    private fun inArea(epsg: Int, lat: Double, lon: Double): Boolean {
        val a = AREA[epsg] ?: return false
        return lat >= a[0] - MARGIN && lon >= a[1] - MARGIN && lat <= a[2] + MARGIN && lon <= a[3] + MARGIN
    }

    // ---------- GEODATA ----------

    private val ALIAS = Regex("<Alias\\s+id=\"(\\d+)\"\\s+type=\"CoordinateSystem\"")
    private val CS_ID = Regex("<(?:Projected|Geographic)CoordinateSystem\\s+id=\"([^\"]+)\"")
    private val PARAM = Regex("<OperationParameterId>([^<]+)</OperationParameterId>\\s*<Value[^>]*>([^<]+)</Value>")

    /** Nombres de sistemas que no traen el número EPSG: los de Autodesk que escribe la app y el de las cartesianas del IDU. */
    private val NAMES: Map<String, Int> = Proj.ALL.associate { CsDef.adskCode(it).uppercase() to it.epsg } + ("PCS_CARTMAGBOG" to 6247)

    /** El sistema del XML del GEODATA: por el alias EPSG, por el nombre o por sus parámetros (falso Este y Norte, meridiano). */
    fun crsOf(xml: String): Crs? {
        ALIAS.findAll(xml).mapNotNull { it.groupValues[1].toIntOrNull() }.forEach { e -> Proj.KNOWN.firstOrNull { it.epsg == e }?.let { return it } }
        CS_ID.find(xml)?.groupValues?.get(1)?.uppercase()?.let { n -> NAMES[n]?.let { return Proj.byEpsg(it) } }
        var fe: Double? = null; var fn: Double? = null; var lon0: Double? = null
        for (m in PARAM.findAll(xml)) {
            val name = m.groupValues[1].lowercase().replace('_', ' ')
            val v = m.groupValues[2].trim().toDoubleOrNull() ?: continue
            when {
                name.contains("false easting") -> fe = v
                name.contains("false northing") -> fn = v
                name.contains("longitude of") || name.contains("central meridian") -> lon0 = v
            }
        }
        if (fe == null || fn == null) return null
        return Proj.KNOWN.firstOrNull { c ->
            abs(c.fe - fe) < 0.5 && abs(c.fn - fn) < 0.5 && (lon0 == null || abs(c.lon0 - lon0) < 1e-5)
        }
    }

    // ---------- el sistema por su nombre o su WKT (0.25.0, para el LandXML) ----------

    private val EPSG_IN_TEXT = Regex("EPSG\\s*[:=]?\\s*(\\d{4,6})", RegexOption.IGNORE_CASE)
    private val WKT_AUTH = Regex("(?:AUTHORITY|ID)\\s*\\[\\s*\"EPSG\"\\s*,\\s*\"?(\\d+)\"?", RegexOption.IGNORE_CASE)
    private val WKT_PARAM = Regex("PARAMETER\\s*\\[\\s*\"([^\"]+)\"\\s*,\\s*([-+0-9.eE]+)", RegexOption.IGNORE_CASE)

    /**
     * El sistema que la app conoce por su nombre: el de Autodesk («MAGNA.Columbia-Bogota», el que escribe la app para el Origen
     * Nacional, «PCS_CARTMAGBOG»), el oficial del EPSG («MAGNA-SIRGAS / Colombia Bogota zone»), el corto o un «EPSG:9377» dentro
     * del texto. Nulo si no lo conoce.
     */
    fun crsByName(name: String): Crs? {
        val n = name.trim().uppercase()
        if (n.isEmpty()) return null
        NAMES[n]?.let { return Proj.byEpsg(it) }
        Proj.KNOWN.firstOrNull { it.name.uppercase() == n || it.label().uppercase() == n || it.short.uppercase() == n }?.let { return it }
        val e = EPSG_IN_TEXT.find(n)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return Proj.KNOWN.firstOrNull { it.epsg == e }
    }

    /**
     * El número EPSG del sistema de un WKT: el `AUTHORITY["EPSG","n"]` (o `ID["EPSG",n]`) que va directo en el sistema, no el de su
     * datum, elipsoide o unidad (esos van más adentro). Nulo si no lo trae.
     */
    fun epsgOfWkt(wkt: String): Int? {
        var found: Int? = null
        for (m in WKT_AUTH.findAll(wkt)) {
            var depth = 0
            for (i in 0 until m.range.first) when (wkt[i]) { '[', '(' -> depth++; ']', ')' -> depth-- }
            if (depth == 1) found = m.groupValues[1].toIntOrNull()
        }
        return found
    }

    /** El sistema de un WKT que la app conoce: por su número EPSG o, si no lo trae, por sus parámetros (falso Este y Norte, meridiano). */
    fun crsOfWkt(wkt: String): Crs? {
        epsgOfWkt(wkt)?.let { e -> return Proj.KNOWN.firstOrNull { it.epsg == e } }
        var fe: Double? = null; var fn: Double? = null; var lon0: Double? = null
        for (m in WKT_PARAM.findAll(wkt)) {
            val name = m.groupValues[1].lowercase().replace('_', ' ')
            val v = m.groupValues[2].toDoubleOrNull() ?: continue
            when {
                name.contains("false easting") -> fe = v
                name.contains("false northing") -> fn = v
                name.contains("central meridian") || name.contains("longitude of") -> lon0 = v
            }
        }
        if (fe == null || fn == null) return null
        return Proj.KNOWN.firstOrNull { c -> abs(c.fe - fe) < 0.5 && abs(c.fn - fn) < 0.5 && (lon0 == null || abs(c.lon0 - lon0) < 1e-5) }
    }

    /**
     * La ubicación que da el GEODATA: el punto [DxfGeo.design] del dibujo es el [DxfGeo.reference] del sistema; las unidades
     * se pasan con [DxfGeo.unitScale] y el dibujo se gira para que su dirección norte quede hacia arriba. Tipo 3 (geográfico): la
     * referencia es longitud y latitud, y se proyecta al sistema del XML o, si no lo trae, al Origen Nacional.
     */
    fun fromGeo(geo: DxfGeo): GeoResult {
        val name = CS_ID.find(geo.xml)?.groupValues?.get(1)
        val crs = crsOf(geo.xml)
        val ref: P = when {
            geo.type == 3 -> {
                val c = crs ?: Proj.NATIONAL
                val lon = geo.reference.x; val lat = geo.reference.y
                if (!(abs(lat) <= 90 && abs(lon) <= 180)) return GeoResult(null, name)
                val en = Proj.forward(c, lat, lon)
                return GeoResult(Placement(c.epsg, fit(geo, P(en[0], en[1])), How.GEODATA), name ?: c.label())
            }
            else -> geo.reference
        }
        if (crs == null) return GeoResult(null, name)
        return GeoResult(Placement(crs.epsg, fit(geo, ref), How.GEODATA), name)
    }

    private fun fit(geo: DxfGeo, ref: P): Fit {
        val s = geo.unitScale.takeIf { it.isFinite() && it > 0 } ?: 1.0
        val nx = geo.north.x; val ny = geo.north.y
        val th = if ((nx == 0.0 && ny == 0.0) || !nx.isFinite() || !ny.isFinite()) 0.0 else PI / 2 - atan2(ny, nx)
        if (th == 0.0) return if (s == 1.0 && geo.design == ref) Fit.ID else Fit(geo.design, ref, s, 0.0)
        return Fit(geo.design, ref, s * cos(th), s * sin(th))
    }

    // ---------- adivinar ----------

    /**
     * La caja del dibujo sin lo que está suelto lejos: de los percentiles 5 a 95 de sus vértices (a lo sumo 20.000, tomados parejo),
     * para que una línea perdida en el 0,0 no la estire. Nula si el dibujo está vacío.
     */
    fun robustBox(d: DxfDrawing): DoubleArray? = robust(d)

    /**
     * Metros por unidad de un plano sin sistema de coordenadas (0.18.1): sus unidades si las trae; si no, y en metros mediría más
     * de 20 km pero en milímetros entre 5 m y 20 km, milímetros (los DWG todavía no traen sus unidades a la app, y los planos de
     * arquitectura van en milímetros: un plano de 370 m quedaba de 370 km). Si no, metros.
     */
    fun guessUnit(d: DxfDrawing): Double {
        if (d.info.insUnits != 0) return DxfReader.unitToMeters(d.info.insUnits)
        val b = robustBox(d) ?: return 1.0
        val size = maxOf(b[2] - b[0], b[3] - b[1])
        return if (size > 20_000 && size * 0.001 in 5.0..20_000.0) 0.001 else 1.0
    }

    private fun robust(d: DxfDrawing): DoubleArray? {
        val total = d.lines.vertices + d.points.count
        if (total == 0) return null
        val step = max(1, total / 20_000)
        val xs = DArr(); val ys = DArr()
        var k = 0
        while (k < d.lines.vertices) { xs.add(d.lines.xy[2 * k]); ys.add(d.lines.xy[2 * k + 1]); k += step }
        k = 0
        while (k < d.points.count) { xs.add(d.points.xy[2 * k]); ys.add(d.points.xy[2 * k + 1]); k += step }
        val sx = xs.a.copyOf(xs.n).also { it.sort() }; val sy = ys.a.copyOf(ys.n).also { it.sort() }
        fun q(a: DoubleArray, f: Double) = a[(f * (a.size - 1)).roundToInt()]
        val b = doubleArrayOf(q(sx, 0.05), q(sy, 0.05), q(sx, 0.95), q(sy, 0.95))
        return b.takeIf { v -> v.all { it.isFinite() } }
    }

    /** El centro de [robustBox]. */
    fun center(d: DxfDrawing): P? = robustBox(d)?.let { P((it[0] + it[2]) / 2, (it[1] + it[3]) / 2) }

    /**
     * Los sistemas en que el plano cae dentro de su zona de uso (probando también las unidades que declara el archivo), del más
     * probable al menos: con GPS ([lat], [lon]), el que lo deja más cerca del teléfono; sin GPS, por [ORDER]. Vacía si son
     * coordenadas locales.
     */
    fun guess(d: DxfDrawing, lat: Double?, lon: Double?): List<Candidate> {
        val c = center(d) ?: return emptyList()
        val units = linkedSetOf(DxfReader.unitToMeters(d.info.insUnits), 1.0)
        val out = ArrayList<Candidate>()
        for (u in units) for (epsg in ORDER) {
            val crs = Proj.byEpsg(epsg)
            val e = c.x * u; val n = c.y * u
            val ll = runCatching { Proj.inverse(crs, e, n) }.getOrNull() ?: continue
            val la = ll[0]; val lo = ll[1]
            if (!la.isFinite() || !lo.isFinite() || !inArea(epsg, la, lo)) continue
            // Fuera del rango de la fórmula la vuelta no cuadra: se descarta.
            val back = Proj.forward(crs, la, lo)
            if (hypot(back[0] - e, back[1] - n) > 1.0) continue
            out += Candidate(crs, u, la, lo, if (lat != null && lon != null) km(lat, lon, la, lo) else null)
        }
        return if (lat != null && lon != null) out.sortedBy { it.km } else out
    }

    /** Kilómetros entre dos puntos (esfera de radio medio: basta para escoger). */
    fun km(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * 6371.0088 * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}
