package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfReader
import co.buildlog.app.sketch.dxfin.Plan3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Lo que un DWG trae con altura ([Plan3], 0.26.0): un DWG 2000 armado a mano con una entidad de cada clase, entero y dañado al azar,
 * y los planos de `local/planos` (fuera del repositorio; sin ellos esa prueba se salta): pedir el 3D no cambia la planta.
 */
class Dwg3Test {
    private val e0 = 4_880_100.0
    private val n0 = 2_070_200.0

    /** Bits en orden, como los guarda el DWG. */
    private class W {
        private var buf = ByteArray(64)
        var size = 0; private set
        fun bit(v: Int) = apply {
            if (size == buf.size * 8) buf = buf.copyOf(buf.size * 2)
            if (v and 1 != 0) buf[size ushr 3] = (buf[size ushr 3].toInt() or (0x80 ushr (size and 7))).toByte()
            size++
        }
        fun bits(v: Int, n: Int) = apply { for (k in n - 1 downTo 0) bit(v ushr k) }
        fun rc(v: Int) = bits(v and 0xFF, 8)
        fun rs(v: Int) = apply { rc(v); rc(v ushr 8) }
        fun rl(v: Long) = apply { for (k in 0 until 4) rc((v ushr (8 * k)).toInt()) }
        fun rd(vararg v: Double) = apply { for (x in v) { val l = java.lang.Double.doubleToRawLongBits(x); for (k in 0 until 8) rc((l ushr (8 * k)).toInt()) } }
        fun bb(v: Int) = bits(v, 2)
        fun bs(v: Int) = apply { when { v == 0 -> bb(2); v in 1..255 -> { bb(1); rc(v) }; else -> { bb(0); rs(v) } } }
        fun bl(v: Long) = apply { when { v == 0L -> bb(2); v in 1..255 -> { bb(1); rc(v.toInt()) }; else -> { bb(0); rl(v) } } }
        fun bd(vararg v: Double) = apply { for (x in v) when (x) { 1.0 -> bb(1); 0.0 -> bb(2); else -> { bb(0); rd(x) } } }
        fun dd(v: Double) = apply { bb(3); rd(v) }
        fun tv(s: String) = apply { bs(s.length); s.forEach { rc(it.code) } }
        fun h(code: Int, v: Long) = apply {
            var n = 0
            while (n < 8 && (v ushr (8 * n)) != 0L) n++
            rc((code shl 4) or n)
            for (k in n - 1 downTo 0) rc((v ushr (8 * k)).toInt())
        }
        fun w(o: W) = apply { for (k in 0 until o.size) bit((o.buf[k ushr 3].toInt() ushr (7 - (k and 7))) and 1) }
        fun bytes(): ByteArray = buf.copyOf((size + 7) / 8)
    }

    /** Los objetos de un DWG 2000, en orden de número. */
    private class Dwg {
        val objs = ByteArrayOutputStream()
        val map = ArrayList<Pair<Long, Int>>()
        private var next = 0x30L

        fun obj(type: Int, handle: Long, data: W.() -> Unit, refs: W.() -> Unit = {}) {
            val head = W().bs(type)
            val body = W().h(0, handle).bs(0).apply(data)
            val b = W().w(head).rl((head.size + 32 + body.size).toLong()).w(body).apply(refs).bytes()
            map += handle to objs.size()
            objs.write(b.size and 0xFF); objs.write(b.size ushr 8); objs.write(b); objs.write(0); objs.write(0)
        }
        private fun table(type: Int, handle: Long, name: String, refs: W.() -> Unit = {}, more: W.() -> Unit) =
            obj(type, handle, { bl(0); tv(name); bit(0); bs(0); bit(0); more() }, refs)
        fun layer(handle: Long, name: String) = table(51, handle, name, { h(4, 2); h(3, 0); h(5, 0); h(5, 0); h(5, 0) }) { bs(31 shl 5); bs(7) }
        fun block(handle: Long, name: String, bz: Double = 0.0) = table(49, handle, name) { repeat(5) { bit(0) }; bd(0.0, 0.0, bz) }
        /** Una entidad del espacio modelo ([owner] 0) o de un bloque o una polilínea; [photo]: su foto guardada. Devuelve su número. */
        fun ent(type: Int, owner: Long = 0, photo: ByteArray? = null, refs: W.() -> Unit = {}, data: W.() -> Unit): Long {
            val handle = next++
            obj(type, handle, {
                if (photo != null) { bit(1); rl(photo.size.toLong()); photo.forEach { rc(it.toInt()) } } else bit(0)
                bb(if (owner == 0L) 2 else 0); bl(0); bit(1); bs(0x101 and 0xFF); bd(1.0); bb(0); bb(0); bs(0); rc(29)
                data()
            }) { if (owner != 0L) h(4, owner); h(3, 0); h(5, 0x10); refs() }
            return handle
        }
        /** Una polilínea [type] con sus hijos (tipo y datos de cada uno). */
        fun poly(type: Int, data: W.() -> Unit, kids: List<Pair<Int, W.() -> Unit>>) {
            val own = next
            ent(type, refs = { h(4, own + 1); h(4, own + kids.size); h(3, 0) }, data = data)
            for ((t, d) in kids) ent(t, own, data = d)
        }

        fun sections(objects: ByteArray = objs.toByteArray()): DwgSections {
            val body = ByteArrayOutputStream()
            var lh = 0L; var lo = 0L
            for ((h, o) in map) {
                var d = h - lh
                while (d >= 0x80) { body.write(((d and 0x7F) or 0x80).toInt()); d = d ushr 7 }
                body.write(d.toInt())
                var x = o - lo
                while (x >= 0x40) { body.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7 }
                body.write(x.toInt())
                lh = h; lo = o.toLong()
            }
            val mb = body.toByteArray()
            val size = mb.size + 2
            val handles = byteArrayOf((size ushr 8).toByte(), size.toByte()) + mb + byteArrayOf(0, 0, 0, 2, 0, 0)
            return DwgSections(Ver.R2000, 0, ByteArray(20), ByteArray(24), handles, ArrayBytes(objects))
        }
    }

    private fun kid(type: Int, data: W.() -> Unit) = type to data

    private fun sample() = Dwg().apply {
        layer(0x10, "0")
        block(0x1F, "*Model_Space"); block(0x20, "B1", 5.0)
        // LINE
        ent(19) { bit(0); rd(e0); dd(e0 + 10); rd(n0); dd(n0 + 5); rd(2550.0); dd(2551.5) }
        // CIRCLE y ARC con la extrusión hacia abajo
        ent(18) { bd(e0, n0, 2580.0, 3.0); bit(1); bit(1) }
        ent(17) { bd(-e0, n0, -2581.0, 3.0); bit(1); bit(0); bd(0.0, 0.0, -1.0); bd(0.0, PI / 2) }
        // LWPOLYLINE con elevación
        ent(77) { bs(8); bd(2575.0); bl(2); rd(e0, n0); dd(e0 + 4); dd(n0) }
        // 3DFACE de cuatro puntas
        ent(28) { bit(1); bit(0); rd(e0, n0, 2550.0); dd(e0 + 4); dd(n0); dd(2550.0); dd(e0 + 4); dd(n0 + 3); dd(2551.0); dd(e0); dd(n0 + 3); dd(2551.0) }
        // SOLID con grosor
        ent(31) { bit(0); bd(2.0); bd(2560.0); rd(e0, n0, e0 + 4, n0, e0, n0 + 3, e0 + 4, n0 + 3); bit(1) }
        // POLYLINE 3D
        poly(16, { rc(0); rc(0) }, listOf(2550.0, 2552.0, 2554.0).mapIndexed { k, z -> kid(11) { rc(32); bd(e0 + k, n0, z) } })
        // Malla de caras: dos triángulos
        poly(29, { bs(4); bs(2) }, listOf(0.0 to 0.0, 2.0 to 0.0, 2.0 to 2.0, 0.0 to 2.0).map { (x, y) -> kid(13) { rc(192); bd(e0 + x, n0 + y, 2550 + y) } } +
            listOf(kid(14) { bs(1); bs(2); bs(0x10000 - 3); bs(0) }, kid(14) { bs(0x10000 - 1); bs(3); bs(4); bs(0) }))
        // Malla de 4 × 2 cerrada en M: un tubo cuadrado de 1 × 1 × 5
        poly(30, { bs(17); bs(0); bs(4); bs(2); bs(0); bs(0) }, listOf(0.0 to 0.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0).flatMap { (x, y) ->
            listOf(2550.0, 2555.0).map { z -> kid(12) { rc(64); bd(e0 + x, n0 + y, z) } } })
        // SPLINE recta de grado 1
        ent(36) { bl(1); bl(1); bit(0); bit(0); bit(0); bd(0.0, 0.0); bl(4); bl(2); bit(0); bd(0.0, 0.0, 1.0, 1.0); bd(e0, n0, 2550.0, e0 + 16, n0, 2566.0) }
        // ELLIPSE inclinada: el eje mayor sube
        ent(35) { bd(e0, n0, 2590.0); bd(3.0, 0.0, 4.0); bd(-0.8, 0.0, 0.6); bd(0.5, 0.0, 2 * PI) }
        // INSERT del bloque (base en z = 5) con escala 2, 2, 3 en la cota 2550; adentro, una línea
        ent(7, refs = { h(5, 0x20) }) { bd(e0, n0, 2550.0); bb(0); rd(2.0); dd(2.0); dd(3.0); bd(0.0); bd(0.0, 0.0, 1.0); bit(0) }
        ent(19, owner = 0x20) { bit(0); rd(0.0); dd(1.0); rd(0.0); dd(0.0); rd(5.0); dd(8.0) }
        // Foto guardada: un polígono elevado
        val b = ByteBuffer.allocate(8 + 8 + 4 + 72).order(ByteOrder.LITTLE_ENDIAN).putInt(92).putInt(1).putInt(84).putInt(7).putInt(3)
        for (v in doubleArrayOf(e0, n0, 2560.0, e0 + 2, n0, 2560.0, e0, n0 + 2, 2561.0)) b.putDouble(v)
        ent(498, photo = b.array()) {}
    }

    private fun Plan3.z(i: Int) = (lineStart[i] until lineStart[i + 1]).map { oz + line[3 * it + 2] }
    private fun Plan3.xs(i: Int) = (lineStart[i] until lineStart[i + 1]).map { ox + line[3 * it] }
    private fun Plan3.ys(i: Int) = (lineStart[i] until lineStart[i + 1]).map { oy + line[3 * it + 1] }
    private fun near(want: List<Double>, got: List<Double>) { assertEquals("$want $got", want.size, got.size); for (k in want.indices) assertEquals("$want $got", want[k], got[k], 0.002) }
    private fun Plan3.faceZ() = (0 until faces).map { f -> (0 until 3).map { oz + face[9 * f + 3 * it + 2] } }

    private fun plan(d: DxfDrawing): String {
        val l = d.lines; val i = d.info
        return buildString {
            for (k in 0 until l.count) append(l.layer[k], ' ', l.rgb[k], ' ', l.style(k), ' ', l.start[k + 1], '\n')
            append(l.xy.copyOf(2 * l.vertices).contentHashCode(), ' ', d.points.xy.copyOf(2 * d.points.count).contentHashCode())
            for (t in d.texts) append(t.x, t.y, t.h, t.rot, t.s, t.layer, t.rgb, t.order, '\n')
            append(d.layers.map { "${it.name} ${it.count} ${it.rgb}" }, i.counts.toSortedMap(), i.skipped.toSortedMap(), i.paperSpace, i.damaged, i.leftOut, i.limit, i.warnings)
        }
    }

    @Test fun cadaEntidad_conSuAltura() {
        val d = DwgReader.parse(sample().sections(), DxfLimits(three = true))
        assertEquals(d.info.warnings.toString(), 0, d.info.damaged)
        val t = d.three!!
        assertEquals(0, t.leftOut)
        assertEquals("línea, círculo, arco, polilínea, 3D, spline, elipse y la del bloque", 8, t.lines)
        near(listOf(2550.0, 2551.5), t.z(0))
        assertTrue(t.z(1).all { abs(it - 2580) < 0.001 })
        assertTrue(t.z(2).all { abs(it - 2581) < 0.001 } && t.xs(2).indices.all { abs(hypot(t.xs(2)[it] - e0, t.ys(2)[it] - n0) - 3) < 0.002 })
        near(listOf(2575.0, 2575.0), t.z(3))
        near(listOf(2550.0, 2552.0, 2554.0), t.z(4))
        assertTrue(t.xs(5).size > 10); near(t.xs(5).map { it - e0 + 2550 }, t.z(5))
        assertEquals(2594.0, t.z(6).max(), 0.01); assertEquals(2586.0, t.z(6).min(), 0.01)
        near(listOf(2550.0, 2559.0), t.z(7)); near(listOf(e0, e0 + 2), t.xs(7))
        val f = t.faceZ()
        assertEquals("3DFACE 2, SOLID 12, malla de caras 2, tubo 8, foto 1", 25, f.size)
        near(listOf(2550.0, 2550.0, 2551.0), f[0]); near(listOf(2550.0, 2551.0, 2551.0), f[1])
        assertEquals(2560.0, f.subList(2, 14).flatten().min(), 0.001); assertEquals(2562.0, f.subList(2, 14).flatten().max(), 0.001)
        near(listOf(2550.0, 2550.0, 2552.0), f[14]); near(listOf(2550.0, 2552.0, 2552.0), f[15])
        near(listOf(2560.0, 2560.0, 2561.0), f[24])
        val off = DwgReader.parse(sample().sections())
        assertNull(off.three); assertEquals(plan(off), plan(d))
    }

    @Test fun danadoAlAzar_conYSin3d_daLaMismaPlanta() {
        val dwg = sample()
        val good = dwg.objs.toByteArray()
        val rnd = Random(23)
        var read = 0
        repeat(1500) { k ->
            val b = good.copyOf()
            repeat(1 + rnd.nextInt(6)) { b[rnd.nextInt(b.size)] = rnd.nextInt(256).toByte() }
            fun go(three: Boolean) = try { DwgReader.parse(dwg.sections(b), DxfLimits(three = three)) } catch (e: DxfError) { null }
            val off = go(false); val on = go(true)
            assertEquals("caso $k", off?.let { plan(it) }, on?.let { plan(it) })
            val t = on?.three ?: return@repeat
            read++
            for (i in 0 until 9 * t.faces) assertTrue(t.face[i].isFinite())
            for (i in 0 until 3 * t.lineStart[t.lines]) assertTrue(t.line[i].isFinite())
        }
        assertTrue(read > 1000)
    }

    /** Los planos de `local/planos`, si están: la misma planta con y sin 3D, y el 3D dentro de sus topes. */
    @Test fun planosDeLocal_laPlantaNoCambia() {
        val dir = File(System.getProperty("planos.dwg") ?: "local/planos")
        assumeTrue(dir.isDirectory)
        val files = dir.walkTopDown().filter { it.extension.lowercase() in setOf("dwg", "dxf") }.sortedBy { it.length() }.toList()
        assumeTrue(files.isNotEmpty())
        for (f in files) {
            // De cada lectura queda solo su resumen y su 3D: con los dos dibujos de un plano de 100 MB vivos a la vez, la memoria de
            // las pruebas se llenaba según lo que hubieran dejado las anteriores.
            class Read(val plan: String?, val three: Plan3?, val ms: Long)
            fun go(three: Boolean): Read {
                val t0 = System.nanoTime()
                val d = try { f.inputStream().use { DxfReader.read(it, DxfLimits(three = three)) } } catch (e: DxfError) { null }
                val ms = (System.nanoTime() - t0) / 1_000_000
                return Read(d?.let { plan(it) }, d?.three, ms)
            }
            val off = go(false); val on = go(true)
            assertEquals(off.plan, on.plan)
            val t = on.three ?: continue
            val lim = DxfLimits()
            assertTrue(t.faces <= lim.maxVertices / 2 && t.lineStart[t.lines] <= lim.maxVertices / 2)
            println("${f.length() / 1024} KB: sin 3D ${off.ms} ms, con 3D ${on.ms} ms; caras ${t.faces}, líneas ${t.lines}, por fuera ${t.leftOut}")
        }
    }
}
