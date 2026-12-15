package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.View2D
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfReader
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.PlanLines
import co.buildlog.app.sketch.dxfin.PlanPlace
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * El plano más grande del usuario (si está en este PC; nunca va al repositorio), con los topes de un teléfono de 256 y de 512 MB,
 * hasta sus líneas en la pantalla (0.18.1, pedido del usuario: «si el plano es demasiado grande tampoco renderiza líneas»; el
 * GeoJSON para el mapa de ese plano pesaba 84 MB). Deja un resumen en build/tmp/dwg-planos/grande.txt.
 */
class PlanoGrandeTest {
    private val dir = File(System.getProperty("planos.dwg") ?: "local/planos")
    private val out = File("build/tmp/dwg-planos")

    @Test fun planoGrande_seDibujaDeLejosYDeCerca() {
        val f = dir.listFiles { x -> x.name.endsWith(".dwg", ignoreCase = true) }?.maxByOrNull { it.length() }
        assumeTrue(f != null)
        out.mkdirs()
        val sb = StringBuilder()
        for (heap in listOf(256L shl 20, 512L shl 20)) {
            val lim = DxfLimits.forDevice(File("build/tmp/dwg-spill").apply { mkdirs() }, heap)
            val t0 = System.nanoTime()
            val d = f!!.inputStream().use { DxfReader.read(it, lim) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            val t1 = System.nanoTime()
            val pl = PlanLines.of(d)
            val lms = (System.nanoTime() - t1) / 1_000_000
            sb.append("heap ${heap shr 20} MB: lectura $ms ms; ${d.lines.count} polilíneas, ${d.lines.vertices} vértices; versiones ${pl.levelCount} en $lms ms\n")
            val rb = PlanPlace.robustBox(d)!!
            val c = P((rb[0] + rb[2]) / 2, (rb[1] + rb[3]) / 2)
            val all = BooleanArray(d.layers.size) { true }
            // En milímetros (0,001 m por unidad): de lejos, todo el plano en 1000 px; de cerca, 20 m.
            val fit = Fit(c, P(0.0, 0.0), 0.001, 0.0)
            val wide = (rb[2] - rb[0]) * 0.001
            for ((name, ppm) in listOf("todo" to 1000.0 / wide, "200 m" to 5.0, "20 m" to 50.0, "2 m" to 500.0)) {
                var segs = 0
                val t2 = System.nanoTime()
                pl.draw(View2D(0.0, 0.0, ppm, 0.0, 0.0, -ppm, 500.0, 400.0), fit, 1000f, 800f, all, { _, _, n -> segs += n / 4 }, { _, _, _ -> })
                val dms = (System.nanoTime() - t2) / 1_000_000
                sb.append("  $name: versión ${pl.lastLevel}, $segs segmentos en $dms ms\n")
                assertTrue("$name: $segs segmentos", segs in 1..PlanLines.MAX_VERTICES)
            }
        }
        File(out, "grande.txt").writeText(sb.toString())
        println(sb)
    }
}
