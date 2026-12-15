package co.buildlog.app.sketch.dxfin

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Un DXF sintético grande (200.000 entidades: líneas, polilíneas, textos, círculos y bloques insertados) para medir tiempo y
 * memoria del lector. Deja el resultado en build/tmp/dxf-grande.txt. Los topes son holgados (el PC de pruebas es lento y la
 * máquina virtual de las pruebas comparte memoria con Gradle): lo que importa es el número que queda anotado.
 */
class DxfBigTest {
    @Test fun dxfDe200milEntidades() {
        val dir = File("build/tmp").apply { mkdirs() }
        val f = File(dir, "dxf-grande.dxf")
        val n = writeBig(f)
        assertEquals(200_000, n)
        val rt = Runtime.getRuntime()
        System.gc(); Thread.sleep(200); System.gc()
        val before = rt.totalMemory() - rt.freeMemory()
        val t0 = System.nanoTime()
        val d = f.inputStream().use { DxfReader.read(it) }
        val ms = (System.nanoTime() - t0) / 1e6
        System.gc(); Thread.sleep(200); System.gc()
        val after = rt.totalMemory() - rt.freeMemory()
        val mb = (after - before) / 1e6
        // 100.000 líneas + 50.000 polilíneas + 10.000 círculos + 10.000 inserciones × 4 líneas = 200.000 polilíneas; 30.000 textos.
        assertEquals(200_000, d.lines.count)
        assertEquals(30_000, d.texts.size)
        assertNull(d.info.limit)
        assertEquals(0, d.info.damaged)
        val report = "DXF grande: ${f.length() / 1_000_000} MB, $n entidades en el archivo; leídas ${d.lines.count} polilíneas con ${d.lines.vertices} vértices " +
            "y ${d.texts.size} textos en ${ms.toLong()} ms; memoria del resultado ≈ ${"%.1f".format(java.util.Locale.US, mb)} MB " +
            "(máx. de la JVM de prueba ${rt.maxMemory() / 1_000_000} MB)"
        // Y sus líneas listas para dibujar (0.18.1: antes, un GeoJSON para el mapa).
        val t1 = System.nanoTime()
        val pl = PlanLines.of(d)
        val gms = (System.nanoTime() - t1) / 1e6
        val report2 = "Líneas para dibujar: ${d.lines.count} polilíneas en ${pl.levelCount} versiones, en ${gms.toLong()} ms"
        File(dir, "dxf-grande.txt").writeText(report + "\n" + report2 + "\n")
        println(report); println(report2)
        assertTrue(pl.levelCount >= 1)
        assertTrue("tardó $ms ms", ms < 60_000)
        assertTrue("usó $mb MB", mb < 200)
        f.delete()
    }

    /** Escribe el DXF sin tenerlo entero en memoria. Devuelve cuántas entidades tiene la sección ENTITIES. */
    private fun writeBig(f: File): Int {
        var count = 0
        f.bufferedWriter(Charsets.UTF_8).use { w ->
            fun g(c: Int, v: Any) { w.write(c.toString()); w.write("\n"); w.write(v.toString()); w.write("\n") }
            g(0, "SECTION"); g(2, "HEADER"); g(9, "\$ACADVER"); g(1, "AC1027"); g(9, "\$INSUNITS"); g(70, 6); g(0, "ENDSEC")
            g(0, "SECTION"); g(2, "TABLES"); g(0, "TABLE"); g(2, "LAYER"); g(70, 20)
            for (l in 0 until 20) { g(0, "LAYER"); g(2, "CAPA_$l"); g(70, 0); g(62, l % 255 + 1) }
            g(0, "ENDTAB"); g(0, "ENDSEC")
            g(0, "SECTION"); g(2, "BLOCKS")
            g(0, "BLOCK"); g(8, "0"); g(2, "POSTE"); g(70, 0); g(10, 0.0); g(20, 0.0)
            for ((a, b) in listOf(0.0 to 0.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0).zipWithNext() + listOf((0.0 to 1.0) to (0.0 to 0.0))) {
                g(0, "LINE"); g(8, "0"); g(10, a.first); g(20, a.second); g(11, b.first); g(21, b.second)
            }
            g(0, "ENDBLK"); g(0, "ENDSEC")
            g(0, "SECTION"); g(2, "ENTITIES")
            val e0 = 4_880_000.0; val n0 = 2_070_000.0
            fun x(i: Int) = e0 + (i % 1000) * 3.123
            fun y(i: Int) = n0 + (i / 1000) * 2.457
            for (i in 0 until 100_000) {
                g(0, "LINE"); g(8, "CAPA_${i % 20}"); g(10, x(i)); g(20, y(i)); g(30, 0.0); g(11, x(i) + 1.5); g(21, y(i) + 0.75); g(31, 0.0); count++
            }
            for (i in 0 until 50_000) {
                g(0, "LWPOLYLINE"); g(8, "CAPA_${i % 20}"); g(90, 5); g(70, 0)
                for (k in 0 until 5) { g(10, x(i) + k * 0.5); g(20, y(i) + (k % 2) * 0.3) }
                count++
            }
            for (i in 0 until 30_000) {
                g(0, "TEXT"); g(8, "TEXTOS"); g(10, x(i)); g(20, y(i)); g(30, 0.0); g(40, 0.5); g(1, "K0+${i % 1000} Señal ñ $i"); count++
            }
            for (i in 0 until 10_000) { g(0, "CIRCLE"); g(8, "CAPA_1"); g(10, x(i)); g(20, y(i)); g(40, 0.5); count++ }
            for (i in 0 until 10_000) { g(0, "INSERT"); g(8, "POSTES"); g(2, "POSTE"); g(10, x(i)); g(20, y(i)); g(50, (i % 360).toDouble()); count++ }
            g(0, "ENDSEC"); g(0, "EOF")
        }
        return count
    }
}
