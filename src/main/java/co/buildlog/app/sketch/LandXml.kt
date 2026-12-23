package co.buildlog.app.sketch

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * LandXML 1.2 del esquema, para Civil 3D (Insertar › LandXML): los ejes como alineamientos (con su abscisa inicial) y los puntos
 * como puntos COGO. También va el eje de cada calzada como alineamiento. Las coordenadas van como en LandXML: primero el Norte
 * y después el Este, en metros. Sobre el mapa lleva el sistema de coordenadas (EPSG, nombre de Autodesk y WKT); Civil 3D no
 * transforma lo que importa a un dibujo, así que el dibujo de destino debe estar en el mismo sistema.
 */
object LandXml {
    /** Un alineamiento: nombre, puntos (Este, Norte) y abscisa del primero. */
    data class Align(val name: String, val pts: List<P>, val sta: Double)
    /** Un punto COGO: número, descripción, dónde y, si es uno medido en obra (0.30.0), su cota. */
    data class Pt(val number: Int, val desc: String, val at: P, val z: Double? = null)

    /** Lo que va al LandXML: ejes y ejes de calzadas (alineamientos) y puntos. Nombres sin repetir, como pide Civil 3D. */
    fun content(s: Sketch): Pair<List<Align>, List<Pt>> {
        val used = HashSet<String>()
        fun unique(n: String): String {
            val base = n.trim().ifBlank { "Alineamiento" }
            var name = base; var k = 2
            while (!used.add(name.lowercase())) name = "$base (${k++})"
            return name
        }
        val aligns = s.els.mapNotNull { e ->
            val pts = Curves.of(e)
            if (pts.size < 2) return@mapNotNull null
            when (e.kind) {
                Kind.AXIS -> Align(unique(e.name), pts, e.k0)
                Kind.ROAD -> Align(unique(e.name.ifBlank { "Calzada" } + " - eje"), pts, 0.0)
                else -> null
            }
        }
        // Número del punto: el de su nombre en el dibujo («P3» → 3) si está libre; los demás, el menor número libre.
        val pts = s.els.filter { it.kind == Kind.POINT }
        val taken = HashSet<Int>()
        val own = pts.map { e -> (if (e.lv == null) POINT_NAME else BUILT_NAME).matchEntire(e.name.trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it >= 1 && taken.add(it) } }
        var free = 1
        val points = pts.mapIndexed { k, e ->
            val n = own[k] ?: run { while (free in taken) free++; free.also { taken.add(it) } }
            Pt(n, if (e.lv == null || own[k] == null) e.name else BUILT_NAME.matchEntire(e.name.trim())?.groupValues?.get(2)?.trim()?.ifBlank { null } ?: e.name, e.pts[0], e.lv)
        }
        return aligns to points
    }

    private val POINT_NAME = Regex("^[Pp]\\s*(\\d{1,9})$")
    /** Los de topografía: «101», «101 BORDE» (número y descripción) o «P3». */
    private val BUILT_NAME = Regex("^[Pp]?\\s*(\\d{1,9})(\\s.*)?$")

    /** ¿Hay algo para el LandXML? (si no, el botón no sirve). */
    fun has(s: Sketch) = content(s).let { (a, p) -> a.isNotEmpty() || p.isNotEmpty() }

    fun write(s: Sketch, now: Date = Date(), app: String = "BuildLog"): String {
        val (aligns, points) = content(s)
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<LandXML xmlns=\"http://www.landxml.org/schema/LandXML-1.2\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"")
        sb.append(" xsi:schemaLocation=\"http://www.landxml.org/schema/LandXML-1.2 http://www.landxml.org/schema/LandXML-1.2/LandXML-1.2.xsd\"")
        sb.append(" version=\"1.2\" date=\"").append(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now))
        sb.append("\" time=\"").append(SimpleDateFormat("HH:mm:ss", Locale.US).format(now)).append("\" readOnly=\"false\" language=\"English\">\n")
        sb.append("  <Units>\n    <Metric areaUnit=\"squareMeter\" linearUnit=\"meter\" volumeUnit=\"cubicMeter\" temperatureUnit=\"celsius\"")
        sb.append(" pressureUnit=\"milliBars\" diameterUnit=\"millimeter\" angularUnit=\"decimal degrees\" directionUnit=\"decimal degrees\"/>\n  </Units>\n")
        if (s.geo) {
            val c = s.crs
            sb.append("  <CoordinateSystem name=\"").append(esc(c.name)).append("\" desc=\"").append(esc(c.label())).append("\"")
            sb.append(" epsgCode=\"").append(c.epsg).append("\" horizontalDatum=\"MAGNA-SIRGAS\"")
            // El nombre de Autodesk y el WKT solo existen aquí para Transversa de Mercator; las cartesianas de ciudad van con su nombre EPSG.
            sb.append(" horizontalCoordinateSystemName=\"").append(esc(if (c.tm) CsDef.adskCode(c) else c.name)).append("\"")
            if (c.tm) sb.append(" ogcWktCode=\"").append(esc(CsDef.wkt(c))).append("\"")
            sb.append("/>\n")
        }
        sb.append("  <Project name=\"").append(esc(s.title.ifBlank { "Esquema" })).append("\"")
        if (s.project.isNotBlank()) sb.append(" desc=\"").append(esc(s.project)).append("\"")
        sb.append("/>\n")
        sb.append("  <Application name=\"").append(esc(app)).append("\" manufacturer=\"BuildLog\" desc=\"Modo Esquema\"/>\n")
        if (points.isNotEmpty()) {
            sb.append("  <CgPoints name=\"").append(esc(s.title.ifBlank { "Puntos" })).append("\">\n")
            for (p in points) {
                sb.append("    <CgPoint name=\"").append(p.number).append("\"")
                if (p.desc.isNotBlank()) sb.append(" desc=\"").append(esc(p.desc)).append("\"")
                sb.append(">").append(ne(p.at)); p.z?.let { sb.append(" ").append(f(it)) }; sb.append("</CgPoint>\n")
            }
            sb.append("  </CgPoints>\n")
        }
        if (aligns.isNotEmpty()) {
            sb.append("  <Alignments name=\"").append(esc(s.title.ifBlank { "Alineamientos" })).append("\">\n")
            for (a in aligns) {
                val len = Geom.length(a.pts)
                sb.append("    <Alignment name=\"").append(esc(a.name)).append("\" length=\"").append(f(len))
                sb.append("\" staStart=\"").append(f(a.sta)).append("\">\n      <CoordGeom>\n")
                var sta = a.sta
                for ((p, q) in a.pts.zipWithNext()) {
                    val l = (q - p).len()
                    sb.append("        <Line staStart=\"").append(f(sta)).append("\" length=\"").append(f(l)).append("\">")
                    sb.append("<Start>").append(ne(p)).append("</Start><End>").append(ne(q)).append("</End></Line>\n")
                    sta += l
                }
                sb.append("      </CoordGeom>\n    </Alignment>\n")
            }
            sb.append("  </Alignments>\n")
        }
        sb.append("</LandXML>\n")
        return sb.toString()
    }

    /** «Norte Este», como van los puntos en LandXML. */
    private fun ne(p: P) = f(p.y) + " " + f(p.x)

    /** Número con punto y hasta 4 decimales (décimas de milímetro). */
    fun f(v: Double): String {
        if (!v.isFinite()) return "0"
        val s = String.format(Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')
        return if (s == "-0") "0" else s
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .replace(Regex("[\\p{Cntrl}]"), " ")
}
