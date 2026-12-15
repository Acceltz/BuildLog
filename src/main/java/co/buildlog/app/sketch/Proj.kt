package co.buildlog.app.sketch

import kotlin.math.*

/**
 * Un sistema de coordenadas planas de Colombia (MAGNA-SIRGAS, elipsoide GRS80) en Transversa de Mercator.
 * [name]: el nombre oficial (EPSG); [short]: el nombre corto para la pantalla.
 */
data class Crs(val epsg: Int, val name: String, val short: String, val lat0: Double, val lon0: Double, val k0: Double, val fe: Double, val fn: Double,
    /** Solo en los cartesianos de ciudad («Colombia Urban», EPSG:1052): altura del plano de proyección (m). Nulo = Transversa de Mercator. */
    val h0: Double? = null) {
    /** «MAGNA-SIRGAS 2018 / Origen-Nacional (EPSG:9377)». */
    fun label() = "$name (EPSG:$epsg)"
    /** Es Transversa de Mercator (lo que saben escribir el GEODATA del DXF y el WKT del LandXML). */
    val tm get() = h0 == null
}

/**
 * Paso de latitud y longitud a Este y Norte (y al revés) en Transversa de Mercator, con las series de Krüger hasta n⁶
 * (Karney 2011): el error es de nanómetros dentro de miles de kilómetros del meridiano central, o sea muy por debajo de 1 mm
 * en todo el país. Sin librerías.
 */
object Proj {
    // Elipsoide GRS80 (el de MAGNA-SIRGAS).
    private const val A = 6378137.0
    private const val F = 1 / 298.257222101
    private val N = F / (2 - F)
    private val E2 = F * (2 - F)
    private val E = sqrt(E2)
    /** Radio rectificante: largo del meridiano dividido por 2π. */
    private val RA = A / (1 + N) * (1 + N.pow(2) / 4 + N.pow(4) / 64 + N.pow(6) / 256)
    private val ALPHA = doubleArrayOf(
        N / 2 - 2 * N.pow(2) / 3 + 5 * N.pow(3) / 16 + 41 * N.pow(4) / 180 - 127 * N.pow(5) / 288 + 7891 * N.pow(6) / 37800,
        13 * N.pow(2) / 48 - 3 * N.pow(3) / 5 + 557 * N.pow(4) / 1440 + 281 * N.pow(5) / 630 - 1983433 * N.pow(6) / 1935360,
        61 * N.pow(3) / 240 - 103 * N.pow(4) / 140 + 15061 * N.pow(5) / 26880 + 167603 * N.pow(6) / 181440,
        49561 * N.pow(4) / 161280 - 179 * N.pow(5) / 168 + 6601661 * N.pow(6) / 7257600,
        34729 * N.pow(5) / 80640 - 3418889 * N.pow(6) / 1995840,
        212378941 * N.pow(6) / 319334400,
    )
    private val BETA = doubleArrayOf(
        N / 2 - 2 * N.pow(2) / 3 + 37 * N.pow(3) / 96 - N.pow(4) / 360 - 81 * N.pow(5) / 512 + 96199 * N.pow(6) / 604800,
        N.pow(2) / 48 + N.pow(3) / 15 - 437 * N.pow(4) / 1440 + 46 * N.pow(5) / 105 - 1118711 * N.pow(6) / 3870720,
        17 * N.pow(3) / 480 - 37 * N.pow(4) / 840 - 209 * N.pow(5) / 4480 + 5569 * N.pow(6) / 90720,
        4397 * N.pow(4) / 161280 - 11 * N.pow(5) / 504 - 830251 * N.pow(6) / 7257600,
        4583 * N.pow(5) / 161280 - 108847 * N.pow(6) / 3991680,
        20648693 * N.pow(6) / 638668800,
    )

    /** Origen Nacional (CTM12): el sistema único que pide el IGAC desde 2020. Es el de fábrica. */
    val NATIONAL = Crs(9377, "MAGNA-SIRGAS 2018 / Origen-Nacional", "Origen Nacional", 4.0, -73.0, 0.9992, 5_000_000.0, 2_000_000.0)
    private const val GK_LAT0 = 4.59620041666667
    /** Origen Nacional y las cinco zonas Gauss-Krüger (los planos más viejos). */
    val ALL = listOf(
        NATIONAL,
        Crs(3114, "MAGNA-SIRGAS / Colombia Far West zone", "Zona Extremo Oeste", GK_LAT0, -80.0775079166667, 1.0, 1_000_000.0, 1_000_000.0),
        Crs(3115, "MAGNA-SIRGAS / Colombia West zone", "Zona Oeste", GK_LAT0, -77.0775079166667, 1.0, 1_000_000.0, 1_000_000.0),
        Crs(3116, "MAGNA-SIRGAS / Colombia Bogota zone", "Zona Bogotá", GK_LAT0, -74.0775079166667, 1.0, 1_000_000.0, 1_000_000.0),
        Crs(3117, "MAGNA-SIRGAS / Colombia East Central zone", "Zona Este Central", GK_LAT0, -71.0775079166667, 1.0, 1_000_000.0, 1_000_000.0),
        Crs(3118, "MAGNA-SIRGAS / Colombia East zone", "Zona Este", GK_LAT0, -68.0775079166667, 1.0, 1_000_000.0, 1_000_000.0),
    )

    /** Cartesianas de Bogotá: los planos del IDU. No es una zona: va aparte de [ALL]. */
    val BOGOTA = Crs(6247, "MAGNA-SIRGAS / Bogota urban grid", "Cartesianas de Bogotá", 4.680486111111111, -74.14659166666667, 1.0,
        92334.879, 109320.965, h0 = 2550.0)

    /** Todos los que conoce la app: [ALL] y las cartesianas de Bogotá. */
    val KNOWN = ALL + BOGOTA

    fun byEpsg(epsg: Int): Crs = KNOWN.firstOrNull { it.epsg == epsg } ?: NATIONAL

    /** ξ y η (sin escala) de un punto: la parte común de la ida y del origen de cada sistema. */
    private fun xiEta(lat: Double, dLon: Double): DoubleArray {
        val phi = Math.toRadians(lat)
        val lam = Math.toRadians(dLon)
        val s = sin(phi)
        // Tangente de la latitud conforme.
        val t = sinh(atanh(s) - E * atanh(E * s))
        val xi1 = atan2(t, cos(lam))
        val eta1 = atanh(sin(lam) / sqrt(1 + t * t))
        var xi = xi1
        var eta = eta1
        for (j in 1..6) {
            xi += ALPHA[j - 1] * sin(2 * j * xi1) * cosh(2 * j * eta1)
            eta += ALPHA[j - 1] * cos(2 * j * xi1) * sinh(2 * j * eta1)
        }
        return doubleArrayOf(xi, eta)
    }

    /** Distancia por el meridiano central desde el ecuador hasta la latitud de origen (sin escala). */
    private fun m0(crs: Crs) = RA * xiEta(crs.lat0, 0.0)[0]

    /** Latitud y longitud (grados) a Este y Norte (metros) en [crs]. */
    fun forward(crs: Crs, lat: Double, lon: Double): DoubleArray {
        crs.h0?.let { return urbanForward(crs, it, lat, lon) }
        val (xi, eta) = xiEta(lat, lon - crs.lon0)
        return doubleArrayOf(crs.fe + crs.k0 * RA * eta, crs.fn + crs.k0 * (RA * xi - m0(crs)))
    }

    /** Este y Norte (metros) en [crs] a latitud y longitud (grados). */
    fun inverse(crs: Crs, e: Double, n: Double): DoubleArray {
        crs.h0?.let { return urbanInverse(crs, it, e, n) }
        val xi = (n - crs.fn + crs.k0 * m0(crs)) / (crs.k0 * RA)
        val eta = (e - crs.fe) / (crs.k0 * RA)
        var xi1 = xi
        var eta1 = eta
        for (j in 1..6) {
            xi1 -= BETA[j - 1] * sin(2 * j * xi) * cosh(2 * j * eta)
            eta1 -= BETA[j - 1] * cos(2 * j * xi) * sinh(2 * j * eta)
        }
        val sh = sinh(eta1)
        val tau1 = sin(xi1) / sqrt(sh * sh + cos(xi1).pow(2))
        val lam = atan2(sh, cos(xi1))
        // De la latitud conforme a la geodésica: Newton (converge en 2 o 3 pasos).
        var tau = tau1 / (1 - E2)
        for (k in 0 until 10) {
            val sigma = sinh(E * atanh(E * tau / sqrt(1 + tau * tau)))
            val taui = tau * sqrt(1 + sigma * sigma) - sigma * sqrt(1 + tau * tau)
            val d = (tau1 - taui) / sqrt(1 + taui * taui) * (1 + (1 - E2) * tau * tau) / ((1 - E2) * sqrt(1 + tau * tau))
            tau += d
            if (abs(d) < 1e-14) break
        }
        return doubleArrayOf(Math.toDegrees(atan(tau)), crs.lon0 + Math.toDegrees(lam))
    }

    // ---------- Cartesianos de ciudad («Colombia Urban») ----------
    /*
     * Método «Colombia Urban» (EPSG:1052) de la nota guía 7-2 de IOGP/EPSG («Coordinate Conversions and Transformations including
     * Formulas»), el mismo de PROJ («+proj=col_urban»). Ida:
     *   E = FE + A·ν·cosφ·(λ−λ0)
     *   N = FN + G·ρ0·[(φ−φ0) + B·((λ−λ0)·ν·cosφ)²]
     * con A = 1 + h0/ν0, B = tanφ0 / (2·ρ0·ν0), G = 1 + h0/ρm; ν y ρ son los radios de curvatura (primer vertical y meridiano), ν0 y
     * ρ0 en la latitud de origen, ν en φ y ρm en la latitud media (φ+φ0)/2 (solo dentro de G); h0 es la altura del plano de
     * proyección. Comprobado contra PROJ 9 (ProjBogotaTest): menos de una micra.
     * La vuelta de la nota guía es aproximada (no tiene ρm): aquí sirve de primer paso y luego se corrige contra la ida hasta
     * menos de una centésima de milímetro, para que ida y vuelta den lo mismo.
     */
    private fun nu(phi: Double) = A / sqrt(1 - E2 * sin(phi).pow(2))
    private fun rho(phi: Double) = A * (1 - E2) / (1 - E2 * sin(phi).pow(2)).pow(1.5)

    private fun urbanForward(crs: Crs, h0: Double, lat: Double, lon: Double): DoubleArray {
        val phi = Math.toRadians(lat); val phi0 = Math.toRadians(crs.lat0)
        val l = Math.toRadians(lon - crs.lon0) * nu(phi) * cos(phi)
        val rho0 = rho(phi0); val nu0 = nu(phi0)
        val b = tan(phi0) / (2 * rho0 * nu0)
        val rhoM = rho((phi + phi0) / 2)
        return doubleArrayOf(crs.fe + (1 + h0 / nu0) * l, crs.fn + (1 + h0 / rhoM) * rho0 * ((phi - phi0) + b * l * l))
    }

    private fun urbanInverse(crs: Crs, h0: Double, e: Double, n: Double): DoubleArray {
        val phi0 = Math.toRadians(crs.lat0)
        val rho0 = rho(phi0); val nu0 = nu(phi0)
        val b = tan(phi0) / (2 * rho0 * nu0)
        val c = 1 + h0 / A
        val d = rho0 * (1 + h0 / (A * (1 - E2)))
        val x = (e - crs.fe) / c
        var phi = phi0 + (n - crs.fn) / d - b * x * x
        var lam = x / (nu(phi) * cos(phi))
        for (k in 0 until 10) {
            val f = urbanForward(crs, h0, Math.toDegrees(phi), crs.lon0 + Math.toDegrees(lam))
            val de = e - f[0]; val dn = n - f[1]
            if (abs(de) < 1e-8 && abs(dn) < 1e-8) break
            phi += dn / (rho0 * (1 + h0 / rho((phi + phi0) / 2)))
            lam += de / ((1 + h0 / nu0) * nu(phi) * cos(phi))
        }
        return doubleArrayOf(Math.toDegrees(phi), crs.lon0 + Math.toDegrees(lam))
    }

    /** Pasa un punto de un sistema a otro (por latitud y longitud). */
    fun convert(from: Crs, to: Crs, e: Double, n: Double): DoubleArray {
        if (from == to) return doubleArrayOf(e, n)
        val (lat, lon) = inverse(from, e, n)
        return forward(to, lat, lon)
    }

    /** El sistema Gauss-Krüger que le corresponde a una longitud (la zona más cercana). */
    fun zoneFor(lon: Double): Crs = ALL.drop(1).minBy { abs(it.lon0 - lon) }
}
