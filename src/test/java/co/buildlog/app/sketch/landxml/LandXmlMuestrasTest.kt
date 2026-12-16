package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.CsDef
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Proj
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.Writer
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Muestras de LandXML para mirar a mano (y para las otras tareas de la 0.25.0) en `build/tmp/landxml-muestra/` (fuera de git):
 * una vía de prueba en Bogotá (Origen Nacional, EPSG:9377) con eje de recta, espiral, curva, espiral y recta, una ecuación de
 * abscisa, rasante con dos curvas verticales, terreno, secciones cada 20 m, una superficie TIN que pasa bajo el eje, una red de
 * 4 pozos y 3 tubos, 10 puntos, 2 parcelas y una línea de rasgo; la misma en .zip; la misma sin sistema de coordenadas; y una
 * superficie grande (unos 400.000 triángulos) para los topes. Cada una se vuelve a leer aquí. Todo inventado.
 */
class LandXmlMuestrasTest {
    init { LandXmlReader.newParser = { org.kxml2.io.KXmlParser() } }

    private val dir = File("build/tmp/landxml-muestra").apply { mkdirs() }

    private fun f(v: Double) = String.format(Locale.US, "%.4f", v)
    /** «Norte Este» (y la cota, si va). */
    private fun ne(p: P, z: Double? = null) = f(p.y) + " " + f(p.x) + (z?.let { " " + f(it) } ?: "")

    // ---------- la vía, calculada aquí por su cuenta (no con el lector) ----------

    private val start = P(4_880_050.0, 2_070_350.0)
    private val staStart = 1000.0
    private val lineIn = 200.0
    private val spiralL = 50.0
    private val radius = 400.0
    private val curveL = 100.0
    private val lineOut = 200.0
    private val length = lineIn + spiralL + curveL + spiralL + lineOut

    /** El relieve: suave, entre 2.555 y 2.565. */
    private fun ground(x: Double, y: Double) = 2560.0 + 3 * sin((x - 4_880_000) / 90) + 2 * cos((y - 2_070_300) / 60)

    /** Un punto del eje con su rumbo. */
    private class Pose(val x: Double, val y: Double, val th: Double)

    /** Avanza [s] por una clotoide desde [p] con curvatura de [k0] a [k1] en [l] metros (Simpson con pasos de 5 cm). */
    private fun clothoid(p: Pose, k0: Double, k1: Double, l: Double, s: Double): Pose {
        val n = maxOf(2, (s / 0.05).toInt()).let { if (it % 2 == 1) it + 1 else it }
        val h = s / n
        fun th(t: Double) = p.th + k0 * t + (k1 - k0) / l * t * t / 2
        var sx = 0.0; var sy = 0.0
        for (i in 0..n) {
            val w = if (i == 0 || i == n) 1.0 else if (i % 2 == 1) 4.0 else 2.0
            sx += w * cos(th(i * h)); sy += w * sin(th(i * h))
        }
        return Pose(p.x + sx * h / 3, p.y + sy * h / 3, th(s))
    }

    private val k = 1 / radius
    private val p0 = Pose(start.x, start.y, 0.0)
    private val p1 = Pose(start.x + lineIn, start.y, 0.0)
    private val p2 = clothoid(p1, 0.0, k, spiralL, spiralL)
    private val center = P(p2.x - radius * sin(p2.th), p2.y + radius * cos(p2.th))
    private val p3 = (p2.th + curveL / radius).let { th -> Pose(center.x + radius * sin(th), center.y - radius * cos(th), th) }
    private val p4 = clothoid(p3, k, 0.0, spiralL, spiralL)
    private val p5 = Pose(p4.x + lineOut * cos(p4.th), p4.y + lineOut * sin(p4.th), p4.th)

    /** El punto del eje a [s] metros de su comienzo. */
    private fun at(s: Double): Pose {
        var t = s
        if (t <= lineIn) return Pose(p0.x + t, p0.y, 0.0)
        t -= lineIn
        if (t <= spiralL) return clothoid(p1, 0.0, k, spiralL, t)
        t -= spiralL
        if (t <= curveL) return (p2.th + t / radius).let { th -> Pose(center.x + radius * sin(th), center.y - radius * cos(th), th) }
        t -= curveL
        if (t <= spiralL) return clothoid(p3, k, 0.0, spiralL, t)
        t -= spiralL
        return Pose(p4.x + t * cos(p4.th), p4.y + t * sin(p4.th), p4.th)
    }

    /** El punto a [off] metros a la derecha del eje en [s]. */
    private fun side(s: Double, off: Double) = at(s).let { P(it.x + off * sin(it.th), it.y - off * cos(it.th)) }

    // La rasante: PVI (abscisa interna, cota, largo de la curva vertical).
    private val pvis = listOf(Triple(1000.0, 2561.0, 0.0), Triple(1200.0, 2566.0, 120.0), Triple(1420.0, 2560.5, 160.0), Triple(1600.0, 2563.0, 0.0))
    private fun design(sta: Double): Double {
        val i = pvis.indexOfLast { it.first <= sta }.coerceIn(0, pvis.size - 2)
        val (s0, z0) = pvis[i]; val (s1, z1) = pvis[i + 1]
        return z0 + (z1 - z0) * (sta - s0) / (s1 - s0)
    }

    private val manholes = listOf(1050.0, 1200.0, 1350.0, 1500.0)

    private fun Writer.via(withCs: Boolean) {
        write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        write("<LandXML xmlns=\"http://www.landxml.org/schema/LandXML-1.2\" version=\"1.2\" date=\"2026-12-15\" time=\"10:00:00\">\n")
        write("  <Units><Metric areaUnit=\"squareMeter\" linearUnit=\"meter\" volumeUnit=\"cubicMeter\" temperatureUnit=\"celsius\" pressureUnit=\"milliBars\" diameterUnit=\"millimeter\" angularUnit=\"decimal degrees\" directionUnit=\"decimal degrees\"/></Units>\n")
        if (withCs) {
            val c = Proj.byEpsg(9377)
            write("  <CoordinateSystem name=\"${c.name}\" epsgCode=\"9377\" horizontalDatum=\"MAGNA-SIRGAS\" horizontalCoordinateSystemName=\"${CsDef.adskCode(c)}\"/>\n")
        }
        write("  <Project name=\"Vía de prueba\"/>\n  <Application name=\"Civil 3D\" version=\"2026\"/>\n")
        // Puntos.
        write("  <CgPoints name=\"Puntos de prueba\">\n")
        for (i in 1..10) {
            val p = side(i * 55.0, if (i % 2 == 0) 8.0 else -8.0)
            write("    <CgPoint name=\"$i\" code=\"${if (i % 2 == 0) "BM" else "ARBOL"}\" desc=\"Punto de prueba $i\">${ne(p, ground(p.x, p.y))}</CgPoint>\n")
        }
        write("  </CgPoints>\n")
        // Superficie TIN de 700 × 200 m, cada 5 m.
        val nx = 141; val ny = 41
        write("  <Surfaces><Surface name=\"Terreno natural\" desc=\"Superficie de prueba\"><Definition surfType=\"TIN\"><Pnts>\n")
        for (j in 0 until ny) for (i in 0 until nx) {
            val x = 4_880_000.0 + 5 * i; val y = 2_070_300.0 + 5 * j
            write("<P id=\"${j * nx + i + 1}\">${ne(P(x, y), ground(x, y))}</P>\n")
        }
        write("</Pnts><Faces>\n")
        for (j in 0 until ny - 1) for (i in 0 until nx - 1) {
            val a = j * nx + i + 1
            write("<F>$a ${a + 1} ${a + nx + 1}</F>\n<F>$a ${a + nx + 1} ${a + nx}</F>\n")
        }
        write("</Faces></Definition></Surface></Surfaces>\n")
        // Eje.
        write("  <Alignments name=\"Ejes\"><Alignment name=\"Eje 1\" desc=\"Vía de prueba\" length=\"${f(length)}\" staStart=\"${f(staStart)}\">\n    <CoordGeom>\n")
        write("      <Line length=\"${f(lineIn)}\"><Start>${ne(P(p0.x, p0.y))}</Start><End>${ne(P(p1.x, p1.y))}</End></Line>\n")
        val pi1 = P(p1.x + 2 * spiralL / 3, p1.y) // un punto en la tangente inicial (lo que se usa es su dirección)
        write("      <Spiral length=\"${f(spiralL)}\" radiusStart=\"INF\" radiusEnd=\"${f(radius)}\" rot=\"ccw\" spiType=\"clothoid\"><Start>${ne(P(p1.x, p1.y))}</Start><PI>${ne(pi1)}</PI><End>${ne(P(p2.x, p2.y))}</End></Spiral>\n")
        write("      <Curve rot=\"ccw\" radius=\"${f(radius)}\" length=\"${f(curveL)}\"><Start>${ne(P(p2.x, p2.y))}</Start><Center>${ne(center)}</Center><End>${ne(P(p3.x, p3.y))}</End></Curve>\n")
        val pi2 = P(p3.x + 20 * cos(p3.th), p3.y + 20 * sin(p3.th))
        write("      <Spiral length=\"${f(spiralL)}\" radiusStart=\"${f(radius)}\" radiusEnd=\"INF\" rot=\"ccw\" spiType=\"clothoid\"><Start>${ne(P(p3.x, p3.y))}</Start><PI>${ne(pi2)}</PI><End>${ne(P(p4.x, p4.y))}</End></Spiral>\n")
        write("      <Line length=\"${f(lineOut)}\"><Start>${ne(P(p4.x, p4.y))}</Start><End>${ne(P(p5.x, p5.y))}</End></Line>\n    </CoordGeom>\n")
        write("    <StaEquation staInternal=\"1300\" staBack=\"1300\" staAhead=\"1310\" desc=\"Ecuación de prueba\"/>\n")
        write("    <Profile name=\"Perfiles\">\n      <ProfAlign name=\"Rasante\">")
        for ((s, z, l) in pvis) write(if (l > 0) "<ParaCurve length=\"${f(l)}\">${f(s)} ${f(z)}</ParaCurve>" else "<PVI>${f(s)} ${f(z)}</PVI>")
        write("</ProfAlign>\n      <ProfSurf name=\"Terreno natural\"><PntList2D>")
        var s = 0.0
        while (s <= length + 1e-9) { val p = at(s); write("${f(staStart + s)} ${f(ground(p.x, p.y))} "); s += 10 }
        write("</PntList2D></ProfSurf>\n    </Profile>\n    <CrossSects>\n")
        s = 0.0
        while (s <= length + 1e-9) {
            val sta = staStart + s
            write("      <CrossSect sta=\"${f(sta)}\" name=\"Sección ${sta.toInt()}\"><CrossSectSurf name=\"Terreno natural\"><PntList2D>")
            for (o in -15..15 step 5) { val q = side(s, o.toDouble()); write("${o} ${f(ground(q.x, q.y))} ") }
            val z = design(sta)
            write("</PntList2D></CrossSectSurf><DesignCrossSectSurf name=\"Diseño\">")
            for ((o, dz) in listOf(-5.0 to -0.15, -3.5 to -0.07, 0.0 to 0.0, 3.5 to -0.07, 5.0 to -0.15)) write("<CrossSectPnt>${f(o)} ${f(z + dz)}</CrossSectPnt>")
            write("</DesignCrossSectSurf></CrossSect>\n")
            s += 20
        }
        write("    </CrossSects>\n  </Alignment></Alignments>\n")
        // Red de alcantarillado: 4 pozos a 3 m a la derecha del eje y 3 tubos.
        write("  <PipeNetworks><PipeNetwork name=\"Alcantarillado de prueba\" pipeNetType=\"sanitary\">\n    <Structs>\n")
        val inv = DoubleArray(4)
        for ((i, sta) in manholes.withIndex()) {
            val p = side(sta - staStart, 3.0)
            val rim = ground(p.x, p.y)
            inv[i] = if (i == 0) rim - 1.8 else minOf(rim - 1.8, inv[i - 1] - 0.01 * 150 - 0.05)
            write("      <Struct name=\"PZ-${i + 1}\" desc=\"Pozo de prueba\" elevRim=\"${f(rim)}\" elevSump=\"${f(inv[i] - 0.3)}\"><Center>${ne(p)}</Center><CircStruct diameter=\"1200\"/>")
            if (i > 0) write("<Invert elev=\"${f(inv[i] + 0.05)}\" flowDir=\"in\" refPipe=\"T-$i\"/>")
            if (i < 3) write("<Invert elev=\"${f(inv[i])}\" flowDir=\"out\" refPipe=\"T-${i + 1}\"/>")
            write("</Struct>\n")
        }
        write("    </Structs>\n    <Pipes>\n")
        for (i in 0 until 3) {
            val len = hypot(side(manholes[i + 1] - staStart, 3.0).x - side(manholes[i] - staStart, 3.0).x,
                side(manholes[i + 1] - staStart, 3.0).y - side(manholes[i] - staStart, 3.0).y)
            val slope = (inv[i] - (inv[i + 1] + 0.05)) / len * 100 // en %
            write("      <Pipe name=\"T-${i + 1}\" refStart=\"PZ-${i + 1}\" refEnd=\"PZ-${i + 2}\" slope=\"${f(slope)}\"><CircPipe diameter=\"${300 + 50 * i}\" material=\"PVC\"/></Pipe>\n")
        }
        write("    </Pipes>\n  </PipeNetwork></PipeNetworks>\n")
        // Dos lotes al norte de la vía y el borde de la vía.
        write("  <Parcels name=\"Lotes\">\n")
        for ((i, x0) in listOf(4_880_080.0, 4_880_140.0).withIndex()) {
            val c = listOf(P(x0, 2_070_370.0), P(x0 + 40, 2_070_370.0), P(x0 + 40, 2_070_400.0), P(x0, 2_070_400.0))
            write("    <Parcel name=\"Lote ${i + 1}\" area=\"1200\"><CoordGeom>")
            for (j in 0 until 4) write("<Line><Start>${ne(c[j])}</Start><End>${ne(c[(j + 1) % 4])}</End></Line>")
            write("</CoordGeom></Parcel>\n")
        }
        write("  </Parcels>\n  <PlanFeatures name=\"Líneas\"><PlanFeature name=\"Borde de vía\"><CoordGeom>")
        val b0 = side(0.0, 3.5); val b1 = side(100.0, 3.5); val b2 = side(200.0, 3.5)
        write("<Line><Start>${ne(b0, ground(b0.x, b0.y))}</Start><End>${ne(b1, ground(b1.x, b1.y))}</End></Line>")
        write("<Line><Start>${ne(b1, ground(b1.x, b1.y))}</Start><End>${ne(b2, ground(b2.x, b2.y))}</End></Line>")
        write("</CoordGeom></PlanFeature></PlanFeatures>\n</LandXML>\n")
    }

    private fun file(name: String, body: Writer.() -> Unit): File {
        val out = File(dir, name)
        out.bufferedWriter(Charsets.UTF_8, 1 shl 16).use { it.body() }
        return out
    }

    private fun read(f: File, limits: DxfLimits = DxfLimits()) = FileInputStream(f).use { LandXmlReader.read(it, limits) }

    /** Distancia del punto (x, y) al tramo u-v. */
    private fun segDist(x: Double, y: Double, u: P, v: P): Double {
        val dx = v.x - u.x; val dy = v.y - u.y
        val t = (((x - u.x) * dx + (y - u.y) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return hypot(x - u.x - t * dx, y - u.y - t * dy)
    }

    /** Lo que debe traer la vía de prueba. */
    private fun checkVia(d: LandData) {
        val a = d.alignments.single()
        assertEquals("Eje 1", a.name)
        assertEquals(staStart, a.staStart, 1e-9)
        assertEquals(length, a.length, 0.05)
        assertEquals(p5.x, a.pts.last().x, 0.01); assertEquals(p5.y, a.pts.last().y, 0.01)
        // A mitad de la curva el eje está en su círculo.
        val mid = at(lineIn + spiralL + curveL / 2)
        assertEquals(0.0, a.pts.zipWithNext().minOf { (u, v) -> segDist(mid.x, mid.y, u, v) }, 0.02)
        for (i in 1 until a.pts.size) assertTrue(hypot(a.pts[i].x - a.pts[i - 1].x, a.pts[i].y - a.pts[i - 1].y) <= 1.0 + 1e-6 || i == 1 || i == a.pts.size - 1)
        assertEquals(listOf(1300.0), a.eqs.map { it.internal })
        assertEquals(1320.0, a.shown(1310.0), 1e-9)
        assertEquals(pvis.map { it.first }, a.design()!!.sta.toList())
        assertEquals(61, a.ground()!!.size)
        assertEquals(31, a.sections.size)
        assertTrue(a.sections.all { s -> s.surfs.map { it.design } == listOf(false, true) })
        val t = d.surfaces.single()
        assertEquals(141 * 41, t.nPts); assertEquals(2 * 140 * 40, t.nTri)
        assertEquals(4, d.structs.size); assertEquals(3, d.pipes.size)
        for (p in d.pipes) {
            assertNotNull(p.invA); assertNotNull(p.invB)
            assertTrue("pendiente de ${p.name}: ${p.slope}", p.slope!! > 0.005 && p.slope!! < 0.05)
        }
        for ((p, dia) in d.pipes.zip(listOf(0.3, 0.35, 0.4))) assertEquals(dia, p.dia!!, 1e-9)
        assertEquals(10, d.points.size)
        assertEquals(2, d.lines.count { it.parcel }); assertEquals(1, d.lines.count { !it.parcel })
        assertNotNull(d.lines.first { !it.parcel }.z)
        assertEquals("Civil 3D 2026", d.app)
        assertFalse(d.truncated)
        assertTrue(d.warnings.toString(), d.warnings.isEmpty())
    }

    @Test fun viaDePrueba() {
        val xml = file("via-de-prueba.xml") { via(withCs = true) }
        val d = read(xml)
        checkVia(d)
        assertEquals(9377, d.epsg)
        // Por DxfReader, como la abre la app.
        val head = ByteArray(4096).let { b -> FileInputStream(xml).use { it.read(b) }; b }
        assertNull(DxfReader.sniff(head))
        val dr = FileInputStream(xml).use { DxfReader.read(it) }
        assertNotNull(dr.land)
        assertTrue(dr.lines.count >= 1)
        // En .zip.
        val zip = File(dir, "via-de-prueba.zip")
        ZipOutputStream(FileOutputStream(zip)).use { z -> z.putNextEntry(ZipEntry("via-de-prueba.xml")); xml.inputStream().use { it.copyTo(z) }; z.closeEntry() }
        val zd = read(zip)
        checkVia(zd)
        assertTrue(LandXmlReader.looks(FileInputStream(zip).use { s -> ByteArray(4096).also { s.read(it) } }))
    }

    @Test fun viaSinSistema() {
        val d = read(file("via-sin-sistema.xml") { via(withCs = false) })
        checkVia(d)
        assertNull(d.epsg); assertNull(d.csName)
    }

    @Test fun superficieGrande_yTopes() {
        val n = 448
        val xml = file("superficie-grande.xml") {
            write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<LandXML xmlns=\"http://www.landxml.org/schema/LandXML-1.2\" version=\"1.2\">\n")
            write("<Units><Metric linearUnit=\"meter\" diameterUnit=\"millimeter\"/></Units>\n<CoordinateSystem epsgCode=\"9377\"/>\n")
            write("<Surfaces><Surface name=\"Superficie grande\"><Definition surfType=\"TIN\"><Pnts>\n")
            val sb = StringBuilder()
            for (j in 0 until n) {
                sb.setLength(0)
                for (i in 0 until n) {
                    val x = 4_880_000.0 + 2.2 * i; val y = 2_070_000.0 + 2.2 * j
                    sb.append("<P id=\"").append(j * n + i + 1).append("\">").append(ne(P(x, y), ground(x, y))).append("</P>\n")
                }
                write(sb.toString())
            }
            write("</Pnts><Faces>\n")
            for (j in 0 until n - 1) {
                sb.setLength(0)
                for (i in 0 until n - 1) {
                    val a = j * n + i + 1
                    sb.append("<F>").append(a).append(' ').append(a + 1).append(' ').append(a + n + 1).append("</F>\n")
                    sb.append("<F>").append(a).append(' ').append(a + n + 1).append(' ').append(a + n).append("</F>\n")
                }
                write(sb.toString())
            }
            write("</Faces></Definition></Surface></Surfaces>\n</LandXML>\n")
        }
        val t0 = System.nanoTime()
        val d = read(xml)
        val secs = (System.nanoTime() - t0) / 1e9
        val s = d.surfaces.single()
        assertEquals(n * n, s.nPts)
        assertEquals(2 * (n - 1) * (n - 1), s.nTri)
        assertTrue("tardó $secs s", secs < 30)
        assertTrue(d.warnings.isEmpty())
        // Con topes de un teléfono pequeño: queda a medias, con aviso, sin cerrarse.
        val small = read(xml, DxfLimits(maxVertices = 100_000))
        assertTrue(small.surfaces.single().nTri <= 100_000)
        assertTrue(small.warnings.any { it.contains("«Superficie grande» quedó a medias") })
    }
}
