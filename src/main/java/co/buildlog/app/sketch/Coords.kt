package co.buildlog.app.sketch

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * Un punto en varios sistemas a la vez (etapa 7, «no me interesa solo poder ver 1 sistema»): los MAGNA-SIRGAS que conoce [Proj],
 * grados decimales y grados-minutos-segundos. Cuáles se ven lo elige el usuario ([SketchPrefs.Opts.views]). Sin Android.
 */
object Coords {
    /** Clave y nombre de cada sistema que se puede ver: los EPSG de [Proj.KNOWN], «WGS84» y «DMS». */
    val CHOICES: List<Pair<String, String>> = Proj.KNOWN.map { it.epsg.toString() to "${it.short} (EPSG:${it.epsg})" } +
        listOf("WGS84" to "Grados decimales (latitud, longitud)", "DMS" to "Grados, minutos y segundos")

    /** «4.877.123,45»: metros con puntos de miles y [dec] decimales. */
    fun meters(v: Double, dec: Int = 2): String = String.format(Locale.US, "%,.${dec}f", v).replace(',', ' ').replace('.', ',').replace(' ', '.')

    fun dms(v: Double, pos: String, neg: String): String {
        val a = abs(v)
        var d = floor(a).toInt(); var m = floor((a - d) * 60).toInt()
        var s = ((a - d) * 60 - m) * 60
        if (s >= 59.995) { s = 0.0; m++ }
        if (m >= 60) { m = 0; d++ }
        return "$d° ${m.toString().padStart(2, '0')}' ${String.format(Locale.US, "%05.2f", s).replace('.', ',')}\" ${if (v < 0) neg else pos}"
    }

    /**
     * [p] (metros del sistema [crs] del plano) en cada sistema de [views], en el orden de [CHOICES]: pares (nombre, valor). Con
     * [geo] falso el plano no está sobre el mapa: solo sus metros locales.
     */
    fun lines(p: P, crs: Crs, geo: Boolean, views: Set<String>): List<Pair<String, String>> {
        if (!geo) return listOf("Coordenadas del dibujo" to "X ${meters(p.x)} · Y ${meters(p.y)}")
        val ll = Proj.inverse(crs, p.x, p.y)
        val lat = ll[0]; val lon = ll[1]
        val out = mutableListOf<Pair<String, String>>()
        for ((key, label) in CHOICES) {
            if (key !in views) continue
            when (key) {
                "WGS84" -> out += "Lat, Lon" to String.format(Locale.US, "%.7f, %.7f", lat, lon)
                "DMS" -> out += "Lat, Lon" to "${dms(lat, "N", "S")}, ${dms(lon, "E", "O")}"
                else -> {
                    val c = Proj.byEpsg(key.toInt())
                    val en = if (c == crs) doubleArrayOf(p.x, p.y) else Proj.forward(c, lat, lon)
                    out += label.substringBefore(" (") to "E ${meters(en[0])} · N ${meters(en[1])}"
                }
            }
        }
        return out
    }
}
