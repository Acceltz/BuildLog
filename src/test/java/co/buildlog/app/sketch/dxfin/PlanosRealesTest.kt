package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.View2D
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.DataOutputStream
import java.io.File
import java.util.TreeMap

/**
 * Mide el visor con planos de verdad: lee los de `local/planos-muestra` (fuera del repositorio), dice qué trae cada uno y qué no se ve, y
 * dibuja cada uno como en la app en `build/tmp/planos-muestra`. Solo corre si está `local/planos-muestra/correr.txt`; adentro, los números de
 * los planos que se quieren (vacío = todos).
 */
class PlanosRealesTest {
    private val dir = File("local/planos-muestra")
    private val out = File("build/tmp/planos-muestra")

    @Test fun medir() {
        val go = File(dir, "correr.txt")
        assumeTrue(go.exists())
        val only = go.readText().split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
        out.mkdirs()
        val files = dir.listFiles { f -> f.extension.lowercase() in setOf("dwg", "dxf") }!!.sortedBy { it.name }.filter { only.isEmpty() || it.nameWithoutExtension in only }
        val sk = TreeMap<String, IntArray>(); val ct = TreeMap<String, Int>()
        val sb = StringBuilder()
        fun <K> bump(m: TreeMap<K, IntArray>, k: K, n: Int) { val a = m.getOrPut(k) { IntArray(2) }; a[0]++; a[1] += n }
        for (f in files) {
            val n = f.nameWithoutExtension
            val t0 = System.nanoTime()
            try {
                val d = f.inputStream().use { DxfReader.read(it) }
                val ms = (System.nanoTime() - t0) / 1_000_000
                val i = d.info
                for ((k, v) in i.skipped) bump(sk, k, v)
                for ((k, v) in i.counts) ct[k] = (ct[k] ?: 0) + v
                if (i.paperSpace > 0) bump(sk, "(papel)", i.paperSpace)
                if (i.xrefs.isNotEmpty()) bump(sk, "(xref)", i.xrefs.size)
                if (i.missingBlocks.isNotEmpty()) bump(sk, "(bloque que falta)", i.missingBlocks.size)
                if (i.damaged > 0) bump(sk, "(dañadas)", i.damaged)
                if (i.limit != null) bump(sk, "(tope)", i.leftOut)
                if (d.isEmpty) bump(sk, "(vacío)", 1)
                sb.append("$n ${i.version} ${f.length() / 1024}KB ${ms}ms pol=${d.lines.count} v=${d.lines.vertices} txt=${d.texts.size} papel=${i.paperSpace} xref=${i.xrefs.size} dañ=${i.damaged} " +
                    "tope=${i.limit != null} no=${i.skipped} si=${i.counts}\n")
                if (!d.isEmpty) draw(d, File(out, "$n.bin"))
            } catch (e: Throwable) {
                bump(sk, "(ERROR) " + (e.message ?: e.javaClass.simpleName).take(90), 1)
                sb.append("$n ERROR ${e.javaClass.simpleName} ${e.message?.take(120)}\n")
            }
        }
        val head = "PLANOS ${files.size}\n" + sk.entries.sortedByDescending { it.value[0] }.joinToString("\n") { "  ${it.key}: en ${it.value[0]} planos, ${it.value[1]} en total" } + "\nSE DIBUJAN $ct\n\n"
        File(out, "resumen${if (only.isEmpty()) "" else "-parte"}.txt").writeText(head + sb)
    }

    /**
     * El plano como en la app sobre el papel, encuadrado a la mayor parte de lo dibujado: lo que recibiría la pantalla (líneas, rellenos,
     * puntos y textos en píxeles), para que `tools/planos/Pintar.java` haga la imagen.
     */
    private fun draw(d: DxfDrawing, f: File, w: Int = 1600) {
        val b = PlanPlace.robustBox(d)
        val all = d.box()!!
        var x0 = all.x0; var y0 = all.y0; var x1 = all.x1; var y1 = all.y1
        if (b != null) {
            // Lo suelto lejos no encoge el plano: si la caja es más de 6 veces la de la mayor parte, esa con margen.
            val bw = b[2] - b[0]; val bh = b[3] - b[1]
            if (x1 - x0 > 6 * bw && bw > 0) { x0 = b[0] - bw * .15; x1 = b[2] + bw * .15 }
            if (y1 - y0 > 6 * bh && bh > 0) { y0 = b[1] - bh * .15; y1 = b[3] + bh * .15 }
        }
        val dx = (x1 - x0).coerceAtLeast(1e-6); val dy = (y1 - y0).coerceAtLeast(1e-6)
        val h = (w * dy / dx).coerceIn(300.0, 1600.0).toInt()
        val s = minOf(w / dx, h / dy) * 0.97
        val v = View2D((x0 + x1) / 2, (y0 + y1) / 2, s, 0.0, 0.0, -s, w / 2.0, h / 2.0)
        val vis = BooleanArray(d.layers.size) { d.layers[it].visible }
        val pl = PlanLines.of(d)
        DataOutputStream(f.outputStream().buffered(1 shl 16)).use { o ->
            o.writeInt(w); o.writeInt(h)
            pl.draw(v, Fit(P(0.0, 0.0), P(0.0, 0.0), 1.0, 0.0), w.toFloat(), h.toFloat(), vis, Sink(o))
            for ((i, t) in d.texts.withIndex()) {
                if (!vis[t.layer] || pl.textHidden(i, vis)) continue
                val px = t.h * s
                if (px < 2.5 || px > 400) continue
                val p = P(t.x, t.y)
                o.writeByte(4); o.writeInt(Aci.onMap(t.rgb)); o.writeFloat(v.sx(p)); o.writeFloat(v.sy(p)); o.writeFloat(px.toFloat()); o.writeFloat(t.rot.toFloat()); o.writeFloat(1f)
                o.writeByte(t.ha); o.writeByte(t.va); val u = t.s.toByteArray(); o.writeInt(u.size); o.write(u)
            }
            o.writeByte(0)
        }
    }

    private class Sink(val o: DataOutputStream) : PlanSink {
        private fun head(k: Int, rgb: Int, w: Float, n: Int, a: FloatArray) { o.writeByte(k); o.writeInt(rgb and 0xFFFFFF); o.writeFloat(w); o.writeInt(n); for (i in 0 until n) o.writeFloat(a[i]) }
        override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) = head(1, Aci.onMap(rgb), (lw / 25f).coerceIn(1f, 4f), n, pts)
        override fun points(rgb: Int, pts: FloatArray, n: Int) = head(2, Aci.onMap(rgb), 1f, n, pts)
        override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) {
            head(3, if (wipe) 0xF7F6F0 else Aci.fill(rgb, false), if (wipe) 1f else 0.5f, 2 * ring[rings], xy)
            o.writeInt(rings); for (k in 0..rings) o.writeInt(ring[k])
        }
    }
}
