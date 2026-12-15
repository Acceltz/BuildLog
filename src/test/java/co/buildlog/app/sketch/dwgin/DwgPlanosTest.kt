package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.dxfin.Aci
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfReader
import co.buildlog.app.sketch.dxfin.PlanPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Los DWG reales del usuario (planos de obra en AutoCAD 2018), si están en este PC: la carpeta queda fuera del repositorio y los
 * archivos nunca se suben. Sin la carpeta, la prueba se salta. Deja en build/tmp/dwg-planos un resumen (qué se leyó, tiempo y
 * memoria) y un dibujo SVG de cada plano para compararlo con el de AutoCAD.
 */
class DwgPlanosTest {
    private val dir = File(System.getProperty("planos.dwg") ?: "local/planos")
    private val out = File("build/tmp/dwg-planos")

    @Test fun planosDelUsuario_seLeenSinDanos() {
        assumeTrue(dir.isDirectory)
        val files = dir.listFiles { f -> f.name.endsWith(".dwg", ignoreCase = true) }?.sortedBy { it.length() } ?: emptyList()
        assumeTrue(files.isNotEmpty())
        out.mkdirs()
        val sb = StringBuilder()
        val bad = ArrayList<String>()
        val rt = Runtime.getRuntime()
        for (f in files) {
            System.gc()
            val base = rt.totalMemory() - rt.freeMemory()
            // La memoria más alta mientras lee, mirada cada 2 ms (aproximada).
            var peakB = base
            val spy = Thread { try { while (true) { peakB = maxOf(peakB, rt.totalMemory() - rt.freeMemory()); Thread.sleep(2) } } catch (e: InterruptedException) {} }
            spy.start()
            val t0 = System.nanoTime()
            val d = f.inputStream().use { DxfReader.read(it) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            spy.interrupt(); spy.join()
            val peak = (peakB - base) / (1024 * 1024)
            val i = d.info
            val box = PlanPlace.robustBox(d)
            sb.append("${f.name} (${f.length() / 1024} KB, ${i.version}) en $ms ms, memoria máxima ≈ $peak MB más\n")
            sb.append("  polilíneas ${d.lines.count}, vértices ${d.lines.vertices}, puntos ${d.points.count}, textos ${d.texts.size}, capas ${d.layers.size}\n")
            sb.append("  caja (percentiles 5-95) ${box?.joinToString { "%.1f".format(it) }}; sistemas ${PlanPlace.guess(d, null, null).map { "EPSG:${it.crs.epsg} %.4f,%.4f".format(it.lat, it.lon) }}\n")
            sb.append("  entidades ${i.counts.toSortedMap()}\n")
            sb.append("  no se muestran ${i.skipped.toSortedMap()}; papel ${i.paperSpace}; dañadas ${i.damaged}; por fuera ${i.leftOut}; tope ${i.limit}\n")
            sb.append("  avisos ${i.warnings}\n")
            sb.append("  textos: ${d.texts.take(8).joinToString(" | ") { it.s.replace('\n', ' ').take(40) }}\n")
            if (d.isEmpty || i.damaged > 0) bad += f.name
            draw(d, File(out, f.nameWithoutExtension + ".svg"))
        }
        File(out, "resumen.txt").writeText(sb.toString())
        println(sb)
        assertEquals("Vacíos o con partes dañadas", emptyList<String>(), bad)
    }

    /**
     * Etapa 7 («de cualquier tamaño»): los objetos que no caben en la memoria van a un archivo temporal mapeado y se leen igual que en
     * la memoria, byte por byte; el temporal no queda (o queda para borrarse al cerrar, en Windows, que no deja borrar lo mapeado).
     */
    @Test fun objetosEnElDisco_sonLosMismosQueEnLaMemoria() {
        assumeTrue(dir.isDirectory)
        val f = dir.listFiles { x -> x.name.endsWith(".dwg", ignoreCase = true) }?.maxByOrNull { it.length() }
        assumeTrue(f != null)
        val tmp = File("build/tmp/dwg-spill").apply { deleteRecursively(); mkdirs() }
        java.io.RandomAccessFile(f!!, "r").use { raf ->
            val mem = DwgFile.sections(ChannelSrc(raf.channel), Long.MAX_VALUE)
            // Tope de memoria: la mitad de los objetos (el mapa de objetos y lo demás sí caben).
            val disk = DwgFile.sections(ChannelSrc(raf.channel), mem.objects.size / 2, tmp)
            assertTrue(disk.objects is MappedBytes)
            assertEquals(mem.objects.size, disk.objects.size)
            for (i in 0 until mem.objects.size) if (mem.objects[i] != disk.objects[i]) throw AssertionError("byte $i distinto")
            // Y el lector de bits da lo mismo en los dos.
            val a = Bits(mem.objects); val b = Bits(disk.objects)
            repeat(10_000) { assertEquals(a.rc(), b.rc()) }
        }
    }

    /** El plano más pequeño, cortado y con bytes cambiados al azar: o se lee o da un aviso ([DxfError]), nunca otra falla. */
    @Test fun planoDanado_avisaOLeeLoQuePuede() {
        assumeTrue(dir.isDirectory)
        val f = dir.listFiles { x -> x.name.endsWith(".dwg", ignoreCase = true) }?.minByOrNull { it.length() }
        assumeTrue(f != null)
        val good = f!!.readBytes()
        val rnd = kotlin.random.Random(11)
        val cases = ArrayList<ByteArray>()
        for (k in 1..10) cases += good.copyOf(good.size * k / 11)
        repeat(40) {
            val b = good.copyOf()
            repeat(1 + rnd.nextInt(40)) { val i = rnd.nextInt(0x80, b.size); b[i] = rnd.nextInt(256).toByte() }
            cases += b
        }
        var read = 0; var warned = 0; val msgs = sortedSetOf<String>()
        for ((k, b) in cases.withIndex()) {
            try { DxfReader.read(java.io.ByteArrayInputStream(b)); read++ }
            catch (e: co.buildlog.app.sketch.dxfin.DxfError) { warned++; msgs += e.message ?: "" }
            catch (e: Throwable) { throw AssertionError("caso $k: $e", e) }
        }
        println("dañados: $read se leyeron, $warned dieron aviso: $msgs")
    }

    /** El plano (su caja central y un poco más) en un SVG de 1600 px, con los colores que tendrá sobre el mapa. */
    private fun draw(d: DxfDrawing, f: File) {
        val b = PlanPlace.robustBox(d) ?: return
        val w = 1600.0
        val cx = (b[0] + b[2]) / 2; val cy = (b[1] + b[3]) / 2
        val s = minOf(w / (b[2] - b[0]).coerceAtLeast(1e-9), w / (b[3] - b[1]).coerceAtLeast(1e-9)) / 1.3
        fun px(x: Double) = "%.1f".format(java.util.Locale.US, w / 2 + (x - cx) * s)
        fun py(y: Double) = "%.1f".format(java.util.Locale.US, w / 2 - (y - cy) * s)
        f.bufferedWriter().use { o ->
            o.write("<svg xmlns='http://www.w3.org/2000/svg' width='1600' height='1600'><rect width='1600' height='1600' fill='white'/>\n")
            val ls = d.lines
            for (i in 0 until ls.count) {
                if (!d.layers[ls.layer[i]].visible) continue
                o.write("<polyline fill='none' stroke-width='0.6' stroke='#%06x' points='".format(Aci.onMap(ls.rgb[i])))
                for (k in 0 until ls.size(i)) { o.write(px(ls.x(i, k))); o.write(","); o.write(py(ls.y(i, k))); o.write(" ") }
                o.write("'/>\n")
            }
            for (t in d.texts) if (d.layers[t.layer].visible) o.write("<rect x='${px(t.x)}' y='${py(t.y)}' width='2' height='2' fill='#c62828'/>\n")
            o.write("</svg>\n")
        }
    }
}
