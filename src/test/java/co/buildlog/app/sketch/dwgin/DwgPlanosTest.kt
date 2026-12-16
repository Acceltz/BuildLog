package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.dxfin.Aci
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfReader
import co.buildlog.app.sketch.dxfin.LineStyle
import co.buildlog.app.sketch.dxfin.PlanPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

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

    /**
     * 0.24.0, con los planos del usuario: la foto guardada se saca entera (cada foto de MULTILEADER y WIPEOUT empieza con su tamaño,
     * igual al largo sacado; las muestras de `local/planos/foto-guardada`, si están, salen byte por byte de su plano), las capas que
     * nombra la foto existen, los tipos de línea cuadran con su largo, los grosores son números conocidos, $LTSCALE se lee y los
     * sombreados con patrón traen sus líneas. Deja un resumen en build/tmp/dwg-planos/estilos.txt.
     */
    @Test fun planosDelUsuario_fotoGuardadaYEstilos() {
        assumeTrue(dir.isDirectory)
        val files = dir.listFiles { f -> f.name.endsWith(".dwg", ignoreCase = true) }?.sortedBy { it.length() } ?: emptyList()
        assumeTrue(files.isNotEmpty())
        out.mkdirs()
        val sb = StringBuilder()
        val samples = File(dir, "foto-guardada").listFiles { f -> f.name.endsWith(".bin") }?.toList() ?: emptyList()
        val found = HashSet<String>()
        var dashedLayers = 0; var dashedTypes = 0; var mlSkipped = 0; var wpSkipped = 0
        for ((n, f) in files.withIndex()) {
            val photos = HashMap<Long, Pair<String, ByteArray>>()
            val passed = ArrayList<Pair<String, ByteArray>>()
            var layerHits = 0; var layerSame = 0; var layerOut = 0
            val lwEnt = java.util.TreeMap<Int, Int>(); val lwLay = java.util.TreeMap<Int, Int>()
            var ltOk = 0; var ltBad = 0
            var solid = 0; var patterned = 0; var noPattern = 0
            var tables: Array<Any?> = arrayOfNulls(5)
            val hidden = java.util.TreeMap<String, Int>()
            val probe = object : DwgProbe {
                override fun photo(type: String, handle: Long, data: ByteArray, drawn: Boolean, layer: Int, layerOrder: IntArray?, ltOrder: IntArray?) {
                    val old = photos[handle]
                    if (old != null) assertTrue("la misma foto da lo mismo", old.second.contentEquals(data)) else photos[handle] = type to data
                    if (!drawn) return
                    passed += type to data
                    // Las capas que nombra la foto (comando 16): una de la tabla; se cuenta cuántas son la de la entidad.
                    for (v in commands(data, 16)) {
                        layerHits++
                        if (layerOrder == null || v !in layerOrder.indices) layerOut++ else if (layerOrder[v] == layer) layerSame++
                    }
                }
                override fun linetype(name: String, dashes: DoubleArray, length: Double) {
                    if (dashes.isEmpty()) return
                    if (abs(dashes.sumOf { abs(it) } - length) <= 1e-6 * maxOf(1.0, abs(length))) ltOk++ else ltBad++
                }
                override fun lineweight(index: Int, layer: Boolean) { val m = if (layer) lwLay else lwEnt; m[index] = (m[index] ?: 0) + 1 }
                override fun hatch(solid0: Boolean, pattern: List<co.buildlog.app.sketch.dxfin.PatLine>) {
                    if (solid0) solid++ else if (pattern.isNotEmpty()) patterned++ else noPattern++
                    if (pattern.isNotEmpty() && patterned <= 3) sb.append("  patrón: " + pattern.joinToString { p -> "%.1f° (%.3f, %.3f) cada (%.3f, %.3f) %s".format(p.angle, p.bx, p.by, p.ox, p.oy, p.dashes.joinToString("/") { "%.3f".format(it) }) } + "\n")
                }
                override fun hidden(type: String, why: String) { val k = "$type $why"; hidden[k] = (hidden[k] ?: 0) + 1 }
                override fun tables(layers: List<co.buildlog.app.sketch.dxfin.PlanBuilder.LB>, ltScale: Double?, layerOrder: IntArray?, ltOrder: IntArray?, ltMissing: Int) {
                    tables = arrayOf(layers.count { it.lt != 0 }, ltScale, layerOrder?.size, ltOrder?.take(3), ltMissing, layerOrder?.count { it < 0 }, ltOrder?.size)
                    dashedLayers += layers.count { it.lt != 0 }
                }
            }
            val d = DwgReader.parse(DwgFile.sections(ArraySrc(f.readBytes()), Long.MAX_VALUE), probe = probe)
            dashedTypes += d.linetypes.size
            // Cada foto de nota con flecha o tapa de fondo empieza con su tamaño total (= lo que se sacó).
            for ((type, b) in photos.values) if (type == "MULTILEADER" || type == "WIPEOUT")
                assertEquals("$type: tamaño de la foto", b.size.toLong(), le32(b, 0))
            // Las muestras sacadas de este plano (su nombre empieza igual) son una de sus fotos, byte por byte.
            val key = f.name.replace(' ', '_')
            for (s in samples) {
                val prefix = samplePlan(s.name) ?: continue
                if (!key.startsWith(prefix)) continue
                val bytes = s.readBytes()
                if (photos.values.any { it.second.contentEquals(bytes) }) found += s.name
            }
            val lws = (0 until d.lines.count).map { LineStyle.lw(d.lines.style(it)) }.groupingBy { it }.eachCount().toSortedMap()
            val lts = (0 until d.lines.count).count { LineStyle.lt(d.lines.style(it)) != 0 }
            val fills = (0 until d.lines.count).count { LineStyle.has(d.lines.style(it), LineStyle.FILL) }
            sb.append("plano $n (${d.info.version}): fotos ${photos.values.groupingBy { it.first }.eachCount().toSortedMap()}, pasadas al dibujo " +
                "${passed.groupingBy { it.first }.eachCount().toSortedMap()}\n")
            sb.append("  capas de la foto: $layerHits, la de la entidad $layerSame, fuera de la tabla $layerOut\n")
            sb.append("  tablas: capas con tipo de línea ${tables[0]}, LTSCALE ${tables[1]}, orden capas ${tables[2]} (sin leer ${tables[5]}), " +
                "orden tipos ${tables[6]} ${tables[3]}, " +
                "sin tipo ${tables[4]}; tipos de línea cuadran $ltOk, no cuadran $ltBad\n")
            sb.append("  grosores (número del DWG) entidades $lwEnt, capas $lwLay; en el dibujo $lws; polilíneas con trazos $lts, rellenas $fills\n")
            sb.append("  sombreados: sólidos $solid, con patrón $patterned, patrón sin leer $noPattern; tipos de línea ${d.linetypes.size}\n")
            sb.append("  entidades ${d.info.counts.toSortedMap()}; no se muestran ${d.info.skipped.toSortedMap()}; dañadas ${d.info.damaged}\n")
            sb.append("  sin dibujar, por qué: $hidden; papel ${d.info.paperSpace}\n")
            sb.append("  referencias externas ${d.info.xrefs.size} (terminan en ${d.info.xrefs.map { it.takeLast(4) }})\n")
            File(out, "estilos.txt").writeText(sb.toString())
            assertEquals("partes dañadas", 0, d.info.damaged)
            assertEquals("capas o entidades con un tipo de línea que no está", 0, tables[4])
            assertEquals("tipos de línea que no cuadran con su largo", 0, ltBad)
            assertEquals("sombreados con patrón que no se pudo leer", 0, noPattern)
            assertEquals("capas de la foto fuera de la tabla", 0, layerOut)
            if (layerHits > 0) assertTrue("alguna capa de la foto es la de su entidad", layerSame > 0)
            // Las referencias externas se nombran por su archivo (el que trae el DWG).
            assertTrue("referencias externas por su archivo: ${d.info.xrefs.map { it.takeLast(4) }}", d.info.xrefs.all { it.endsWith(".dwg", ignoreCase = true) })
            assertTrue("\$LTSCALE leída", tables[1] != null)
            // Las notas con flecha y las tapas de fondo se dibujan por su foto. Las que van a «no se muestran» son marcadores (un recuadro
            // con el nombre de la clase, «AcDbMLeader (ACDB_MLEADER_CLASS)»: revisión final 0.24.0), que no se ponen en el plano: en
            // estos planos, 6 notas y 1 tapa. Las de bloques sin usar no cuentan.
            assertTrue("tapas de fondo sin foto: $hidden", hidden.keys.none { it == "WIPEOUT sin foto" })
            mlSkipped += d.info.skipped["MULTILEADER"] ?: 0
            wpSkipped += d.info.skipped["WIPEOUT"] ?: 0
            // 28 aparece en algún plano: no está en la tabla de la especificación y se toma como «por defecto».
            assertTrue("grosores de entidad conocidos: $lwEnt", lwEnt.keys.all { it in 0..23 || it in 28..31 })
            assertTrue("grosores de capa conocidos: $lwLay", lwLay.keys.all { it in 0..23 || it == 31 })
            assertTrue("grosores del dibujo: $lws", lws.keys.all { it in 0..211 })
        }
        File(out, "estilos.txt").writeText(sb.toString())
        println(sb)
        // Toda muestra que salió de uno de estos planos se encontró.
        val mine = samples.filter { s -> val p = samplePlan(s.name); p != null && files.any { it.name.replace(' ', '_').startsWith(p) } }
        assertEquals("muestras de la foto guardada encontradas", mine.map { it.name }.toSortedSet(), found.toSortedSet())
        assertTrue("notas con flecha sin dibujar: $mlSkipped", mlSkipped <= 6)
        assertTrue("tapas de fondo sin dibujar: $wpSkipped", wpSkipped <= 1)
        // Si el plano tiene tipos de línea con trazos, alguna capa los usa.
        if (dashedTypes > 0) assertTrue("capas con tipo de línea no continuo", dashedLayers > 0)
    }

    /**
     * De qué plano sale una muestra de foto guardada: su nombre es «<plano>-<TIPO>-<n>.bin» y se devuelve «<plano>» (nulo si el
     * nombre no tiene esa forma).
     */
    private fun samplePlan(name: String): String? {
        val parts = name.removeSuffix(".bin").split('-')
        return if (parts.size < 3) null else parts.dropLast(2).joinToString("-").ifEmpty { null }
    }

    /** Entero de 32 bits (little-endian) en [o]. */
    private fun le32(b: ByteArray, o: Int): Long = java.nio.ByteBuffer.wrap(b, o, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL

    /** Los valores (el primer entero de sus datos) de los comandos [type] de una foto guardada. */
    private fun commands(b: ByteArray, type: Int): List<Int> {
        val out = ArrayList<Int>()
        if (b.size < 8) return out
        var o = 8
        repeat(le32(b, 4).toInt().coerceIn(0, 100_000)) {
            if (o + 8 > b.size) return out
            val size = le32(b, o).toInt(); val t = le32(b, o + 4).toInt()
            if (size < 8 || o + size > b.size) return out
            if (t == type && size >= 12) out += le32(b, o + 8).toInt()
            o += size
        }
        return out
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
