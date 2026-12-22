package co.buildlog.app.sketch.dxfin

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.*
import kotlin.random.Random

/**
 * Lo que un DXF trae con altura ([Plan3], 0.26.0), con archivos hechos a mano: cada entidad, los bloques (escala y base en z,
 * inserción elevada, uno dentro de otro), la foto guardada, los topes, los números dañados y que pedir el 3D no cambie la planta.
 */
class Plan3Test {
    private val e0 = 4_880_100.0
    private val n0 = 2_070_200.0

    // ---------- armar un DXF ----------
    /** Una entidad: su tipo, su capa y sus pares código, valor… */
    private fun ent(type: String, vararg pairs: Any, layer: String = "VIA"): String {
        val sb = StringBuilder("0\n$type\n8\n$layer\n")
        for (k in pairs.indices step 2) sb.append(pairs[k]).append('\n').append(pairs[k + 1]).append('\n')
        return sb.toString()
    }
    private fun block(name: String, bx: Double, by: Double, bz: Double, body: String) =
        "0\nBLOCK\n8\n0\n2\n$name\n70\n0\n10\n$bx\n20\n$by\n30\n$bz\n$body" + "0\nENDBLK\n8\n0\n"
    private fun dxf(body: String, blocks: String = "") = "0\nSECTION\n2\nHEADER\n9\n\$ACADVER\n1\nAC1027\n9\n\$INSUNITS\n70\n6\n0\nENDSEC\n" +
        "0\nSECTION\n2\nTABLES\n0\nTABLE\n2\nLAYER\n0\nLAYER\n2\nVIA\n70\n0\n62\n1\n0\nLAYER\n2\nTUBO\n70\n0\n62\n5\n0\nENDTAB\n0\nENDSEC\n" +
        "0\nSECTION\n2\nBLOCKS\n$blocks" + "0\nENDSEC\n0\nSECTION\n2\nENTITIES\n$body" + "0\nENDSEC\n0\nEOF\n"

    private fun read(s: String, lim: DxfLimits = DxfLimits(three = true)) = DxfReader.read(ByteArrayInputStream(s.toByteArray()), lim)
    private fun three(body: String, blocks: String = "", lim: DxfLimits = DxfLimits(three = true)) = read(dxf(body, blocks), lim).three!!

    // ---------- mirar el resultado ----------
    private class V(val x: Double, val y: Double, val z: Double) { override fun toString() = "(%.3f %.3f %.3f)".format(x, y, z) }
    private fun Plan3.tri(i: Int) = List(3) { V(ox + face[9 * i + 3 * it], oy + face[9 * i + 3 * it + 1], oz + face[9 * i + 3 * it + 2]) }
    private fun Plan3.pts(i: Int) = (lineStart[i] until lineStart[i + 1]).map { V(ox + line[3 * it], oy + line[3 * it + 1], oz + line[3 * it + 2]) }
    private fun same(want: List<V>, got: List<V>, tol: Double = 0.002) {
        assertEquals("$want / $got", want.size, got.size)
        for (k in want.indices) assertTrue("punta $k: $want / $got",
            abs(want[k].x - got[k].x) < tol && abs(want[k].y - got[k].y) < tol && abs(want[k].z - got[k].z) < tol)
    }
    private fun p(dx: Double, dy: Double, z: Double) = V(e0 + dx, n0 + dy, z)
    private fun area(t: List<V>): Double {
        val ux = t[1].x - t[0].x; val uy = t[1].y - t[0].y; val uz = t[1].z - t[0].z
        val vx = t[2].x - t[0].x; val vy = t[2].y - t[0].y; val vz = t[2].z - t[0].z
        return sqrt((uy * vz - uz * vy).pow(2) + (uz * vx - ux * vz).pow(2) + (ux * vy - uy * vx).pow(2)) / 2
    }
    private fun Plan3.area() = (0 until faces).sumOf { area(tri(it)) }

    /** Todo lo del dibujo en planta, para comparar dos lecturas. */
    private fun plan(d: DxfDrawing): String {
        val l = d.lines; val i = d.info
        return buildString {
            for (k in 0 until l.count) { append(l.layer[k], ' ', l.rgb[k], ' ', l.style(k), ':'); for (j in 2 * l.start[k] until 2 * l.start[k + 1]) append(l.xy[j], ' '); append('\n') }
            for (k in 0 until d.points.count) append(d.points.at(k), d.points.layer[k], d.points.rgb[k])
            for (t in d.texts) append(t.x, t.y, t.h, t.rot, t.s, t.layer, t.rgb, t.order, '\n')
            append(d.layers.map { "${it.name} ${it.count} ${it.rgb}" }, i.counts.toSortedMap(), i.skipped.toSortedMap(), i.damaged, i.leftOut, i.limit, i.warnings)
        }
    }

    // ---------- líneas ----------
    @Test fun algoSueltoEnCero_noLeQuitaLosCentimetrosALaObra() {
        // Lo primero del archivo, en 0, 0; la obra en Bogotá: el origen es el de la obra.
        val t = three(ent("LINE", 10, 0.0, 20, 0.0, 30, 0.0, 11, 1.0, 21, 1.0, 31, 0.0) +
            ent("LINE", 10, e0 + 0.123, 20, n0 + 0.456, 30, 2550.789, 11, e0 + 10.321, 21, n0 + 5.654, 31, 2551.987) +
            ent("LINE", 10, e0 + 20.111, 20, n0, 30, 2550.0, 11, e0 + 30.333, 21, n0, 31, 2550.0) +
            ent("3DFACE", 10, e0 + 1.234, 20, n0, 30, 2550.5, 11, e0 + 9.876, 21, n0, 31, 2550.5, 12, e0, 22, n0 + 7.777, 32, 2552.5, 13, e0, 23, n0 + 7.777, 33, 2552.5))
        same(listOf(p(0.123, 0.456, 2550.789), p(10.321, 5.654, 2551.987)), t.pts(1)); same(listOf(p(20.111, 0.0, 2550.0), p(30.333, 0.0, 2550.0)), t.pts(2))
        same(listOf(p(1.234, 0.0, 2550.5), p(9.876, 0.0, 2550.5), p(0.0, 7.777, 2552.5)), t.tri(0))
        same(listOf(V(0.0, 0.0, 0.0), V(1.0, 1.0, 0.0)), t.pts(0), 0.6)
    }

    @Test fun linea_conSusDosCotas_yLaVerticalTambien() {
        val t = three(ent("LINE", 10, e0, 20, n0, 30, 2550.0, 11, e0 + 10, 21, n0 + 5, 31, 2551.5) +
            ent("LINE", 10, e0, 20, n0, 30, 2550.0, 11, e0, 21, n0, 31, 2540.0, layer = "TUBO") + ent("LINE", 10, e0, 20, n0, 11, e0 + 1, 21, n0))
        assertEquals(3, t.lines); assertEquals(0, t.faces); assertEquals(0, t.leftOut)
        same(listOf(p(0.0, 0.0, 2550.0), p(10.0, 5.0, 2551.5)), t.pts(0))
        same(listOf(p(0.0, 0.0, 2550.0), p(0.0, 0.0, 2540.0)), t.pts(1))
        same(listOf(p(0.0, 0.0, 0.0), p(1.0, 0.0, 0.0)), t.pts(2))
        // El origen es una punta de la obra; capa y color, los del plano.
        assertEquals(e0, t.ox, 0.0); assertEquals(n0, t.oy, 0.0); assertEquals(2550.0, t.oz, 0.0)
        assertEquals(0xFF0000, t.lineRgb[0]); assertEquals(0x0000FF, t.lineRgb[1]); assertNotEquals(t.lineLayer[0], t.lineLayer[1])
    }

    @Test fun polilineas_3dCadaPuntoConLaSuya_y2dConSuElevacion() {
        fun vx(x: Double, y: Double, z: Double, vararg more: Any) = ent("VERTEX", 10, e0 + x, 20, n0 + y, 30, z, *more)
        val t = three(
            ent("POLYLINE", 66, 1, 70, 9) + vx(0.0, 0.0, 2550.0, 70, 32) + vx(10.0, 0.0, 2552.0, 70, 32) + vx(10.0, 10.0, 2554.0, 70, 32) + ent("SEQEND") +
            ent("POLYLINE", 66, 1, 70, 0, 10, 0.0, 20, 0.0, 30, 2560.0) + vx(0.0, 0.0, 2560.0) + vx(5.0, 0.0, 2560.0) + ent("SEQEND") +
            ent("LWPOLYLINE", 90, 2, 70, 0, 38, 2575.0, 10, e0, 20, n0, 42, 1.0, 10, e0 + 4, 20, n0))
        assertEquals(3, t.lines)
        same(listOf(p(0.0, 0.0, 2550.0), p(10.0, 0.0, 2552.0), p(10.0, 10.0, 2554.0), p(0.0, 0.0, 2550.0)), t.pts(0))
        same(listOf(p(0.0, 0.0, 2560.0), p(5.0, 0.0, 2560.0)), t.pts(1))
        val arc = t.pts(2)
        assertTrue(arc.size > 10)
        for (v in arc) { assertEquals(2575.0, v.z, 0.001); assertEquals(2.0, hypot(v.x - e0 - 2, v.y - n0), 0.002) }
    }

    @Test fun arcoCirculoElipseYSpline() {
        val t = three(ent("CIRCLE", 10, e0, 20, n0, 30, 2580.0, 40, 3.0) + ent("ARC", 10, e0, 20, n0, 30, 2581.0, 40, 3.0, 50, 0.0, 51, 90.0) +
            // Elipse de pie: el eje mayor en x, la normal en y; el menor sube.
            ent("ELLIPSE", 10, e0, 20, n0, 30, 2590.0, 11, 4.0, 21, 0.0, 31, 0.0, 210, 0.0, 220, -1.0, 230, 0.0, 40, 0.5, 41, 0.0, 42, 2 * PI) +
            // Recta de grado 1 con la z de sus puntos, y una por puntos de ajuste, cerrada.
            ent("SPLINE", 70, 8, 71, 1, 40, 0.0, 40, 0.0, 40, 1.0, 40, 1.0, 10, e0, 20, n0, 30, 2550.0, 10, e0 + 16, 20, n0, 30, 2566.0) +
            ent("SPLINE", 70, 1, 71, 3, 11, e0, 21, n0, 31, 2551.0, 11, e0 + 1, 21, n0, 31, 2552.0, 11, e0 + 1, 21, n0 + 1, 31, 2553.0))
        assertEquals(5, t.lines)
        assertTrue(t.pts(0).all { abs(it.z - 2580) < 0.001 && abs(hypot(it.x - e0, it.y - n0) - 3) < 0.002 })
        same(listOf(p(3.0, 0.0, 2581.0)), t.pts(1).take(1)); same(listOf(p(0.0, 3.0, 2581.0)), t.pts(1).takeLast(1))
        val el = t.pts(2)
        assertEquals(2592.0, el.maxOf { it.z }, 0.01); assertEquals(2588.0, el.minOf { it.z }, 0.01)
        assertTrue(el.all { abs(it.y - n0) < 0.002 && abs(((it.x - e0) / 4).pow(2) + ((it.z - 2590) / 2).pow(2) - 1) < 0.01 })
        val sp = t.pts(3)
        assertTrue(sp.size > 10 && sp.all { abs((it.z - 2550) - (it.x - e0)) < 0.002 })
        same(listOf(p(0.0, 0.0, 2551.0), p(1.0, 0.0, 2552.0), p(1.0, 1.0, 2553.0), p(0.0, 0.0, 2551.0)), t.pts(4))
    }

    @Test fun extrusion_haciaAbajoYDePie() {
        val t = three(ent("CIRCLE", 10, -e0, 20, n0, 30, -2580.0, 40, 3.0, 210, 0.0, 220, 0.0, 230, -1.0) +
            // De pie, mirando al este (normal +X): x del objeto = y del mundo, y del objeto = z del mundo, elevación = x del mundo.
            ent("LWPOLYLINE", 90, 2, 70, 0, 38, e0, 10, n0, 20, 2550.0, 10, n0 + 2, 20, 2553.0, 210, 1.0, 220, 0.0, 230, 0.0))
        assertTrue(t.pts(0).all { abs(it.z - 2580) < 0.001 && abs(hypot(it.x - e0, it.y - n0) - 3) < 0.002 })
        same(listOf(p(0.0, 0.0, 2550.0), p(0.0, 2.0, 2553.0)), t.pts(1))
    }

    // ---------- caras ----------
    @Test fun cara3d_deCuatroYDeTres() {
        val four = arrayOf<Any>(10, e0, 20, n0, 30, 2550.0, 11, e0 + 4, 21, n0, 31, 2550.0, 12, e0 + 4, 22, n0 + 3, 32, 2551.0, 13, e0, 23, n0 + 3, 33, 2551.0)
        val t = three(ent("3DFACE", *four) + ent("3DFACE", *four.copyOf(18).requireNoNulls(), layer = "TUBO"))
        assertEquals(3, t.faces); assertEquals("sus aristas no van también como líneas", 0, t.lines)
        same(listOf(p(0.0, 0.0, 2550.0), p(4.0, 0.0, 2550.0), p(4.0, 3.0, 2551.0)), t.tri(0))
        same(listOf(p(0.0, 0.0, 2550.0), p(4.0, 3.0, 2551.0), p(0.0, 3.0, 2551.0)), t.tri(1))
        assertEquals(0xFF0000, t.faceRgb[0]); assertEquals(0x0000FF, t.faceRgb[2])
    }

    @Test fun solido_enSuElevacion_yConGrosor() {
        val c = arrayOf<Any>(10, e0, 20, n0, 30, 2550.0, 11, e0 + 4, 21, n0, 31, 2550.0, 12, e0, 22, n0 + 3, 32, 2550.0, 13, e0 + 4, 23, n0 + 3, 33, 2550.0)
        val flat = three(ent("SOLID", *c))
        assertEquals(2, flat.faces); assertEquals(0, flat.lines); assertEquals(12.0, flat.area(), 0.01)
        val box = three(ent("SOLID", *c, 39, 2.0))
        assertEquals(12, box.faces); assertEquals(2 * 12 + 2 * (4 + 3) * 2.0, box.area(), 0.02)
        assertEquals(2552.0, (0 until 12).maxOf { k -> box.tri(k).maxOf { it.z } }, 0.001)
    }

    @Test fun polilineaDeCaras_yMalla() {
        fun vx(x: Double, y: Double, z: Double, f: Int) = ent("VERTEX", 10, e0 + x, 20, n0 + y, 30, z, 70, f)
        fun fc(vararg v: Int) = ent("VERTEX", 10, 0.0, 20, 0.0, 30, 0.0, 70, 128, *v.flatMapIndexed { k, i -> listOf<Any>(71 + k, i) }.toTypedArray())
        val pf = three(ent("POLYLINE", 66, 1, 70, 64, 71, 4, 72, 2) + vx(0.0, 0.0, 2550.0, 192) + vx(2.0, 0.0, 2550.0, 192) + vx(2.0, 2.0, 2553.0, 192) + vx(0.0, 2.0, 2553.0, 192) +
            fc(1, 2, -3) + fc(-1, 3, 4) + fc(1, 2, 9) + ent("SEQEND"))
        // La tercera nombra un vértice que no está: no va.
        assertEquals(2, pf.faces); assertEquals(0, pf.lines)
        same(listOf(p(0.0, 0.0, 2550.0), p(2.0, 2.0, 2553.0), p(0.0, 2.0, 2553.0)), pf.tri(1))
        // Una malla de 4 × 2 que es un tubo cuadrado de 1 de lado y 5 de alto: abierta le falta una cara; cerrada en M, no.
        val ring = listOf(0.0 to 0.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0).joinToString("") { (x, y) -> vx(x, y, 2550.0, 64) + vx(x, y, 2555.0, 64) }
        val open = three(ent("POLYLINE", 66, 1, 70, 16, 71, 4, 72, 2) + ring + ent("SEQEND"))
        assertEquals(6, open.faces); assertEquals(15.0, open.area(), 0.01); assertEquals(0, open.lines)
        val shut = three(ent("POLYLINE", 66, 1, 70, 17, 71, 4, 72, 2) + ring + ent("SEQEND"))
        assertEquals(8, shut.faces); assertEquals(20.0, shut.area(), 0.01)
        // Y cerrada en N (2 × 4).
        val ringN = listOf(2550.0, 2555.0).joinToString("") { z -> listOf(0.0 to 0.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0).joinToString("") { (x, y) -> vx(x, y, z, 64) } }
        assertEquals(20.0, three(ent("POLYLINE", 66, 1, 70, 48, 71, 2, 72, 4) + ringN + ent("SEQEND")).area(), 0.01)
    }

    @Test fun mallaDeSubdivision_susCarasEnAbanico() {
        val v = listOf(0.0 to 0.0, 2.0 to 0.0, 3.0 to 1.0, 2.0 to 2.0, 0.0 to 2.0)
        val body = ArrayList<Any>().apply {
            addAll(listOf(71, 2, 72, 0, 91, 0, 92, 5))
            for ((x, y) in v) addAll(listOf(10, e0 + x, 20, n0 + y, 30, 2560.0))
            addAll(listOf(93, 6, 90, 5, 90, 0, 90, 1, 90, 2, 90, 3, 90, 4, 94, 0, 95, 0))
        }
        val t = three(ent("MESH", *body.toTypedArray()))
        assertEquals(3, t.faces); assertEquals(0, t.lines); assertEquals(5.0, t.area(), 0.01)
        assertEquals(2560.0, t.tri(0)[1].z, 0.001)
    }

    // ---------- bloques ----------
    @Test fun bloque_conEscalaBaseEInsercionEnZ_yOtroAdentro() {
        val pole = block("POSTE", 1.0, 1.0, 5.0, ent("LINE", 10, 1.0, 20, 1.0, 30, 5.0, 11, 1.0, 21, 1.0, 31, 8.0, 62, 0, layer = "0") +
            ent("3DFACE", 10, 1.0, 20, 1.0, 30, 8.0, 11, 2.0, 21, 1.0, 31, 8.0, 12, 1.0, 22, 2.0, 32, 9.0, layer = "TUBO"))
        val outer = block("RED", 0.0, 0.0, 1.0, ent("INSERT", 2, "POSTE", 10, 10.0, 20, 0.0, 30, 2.0, 43, 2.0, layer = "0"))
        val t = three(ent("INSERT", 2, "POSTE", 10, e0, 20, n0, 30, 2550.0, 41, 2.0, 42, 2.0, 43, 3.0, 62, 3) +
            ent("INSERT", 2, "RED", 10, e0, 20, n0, 30, 2560.0, 43, 10.0, 50, 90.0), pole + outer)
        assertEquals(2, t.lines); assertEquals(2, t.faces)
        // z' = 3 · (z − 5) + 2550
        same(listOf(p(0.0, 0.0, 2550.0), p(0.0, 0.0, 2559.0)), t.pts(0))
        same(listOf(p(0.0, 0.0, 2559.0), p(2.0, 0.0, 2559.0), p(0.0, 2.0, 2562.0)), t.tri(0))
        // Adentro: z1 = 2 · (z − 5) + 2 (2 y 8); afuera: 10 · (z1 − 1) + 2560. Girado 90°: x = 10 pasa a y = 10.
        same(listOf(p(0.0, 10.0, 2570.0), p(0.0, 10.0, 2630.0)), t.pts(1))
        same(listOf(p(0.0, 10.0, 2630.0), p(0.0, 11.0, 2630.0), p(-1.0, 10.0, 2650.0)), t.tri(1))
        // Capa «0» = la del INSERT; color por bloque = el suyo; lo que tiene capa propia, la suya.
        assertEquals(0x00FF00, t.lineRgb[0]); assertEquals(0xFF0000, t.lineRgb[1]); assertEquals(t.lineLayer[0], t.lineLayer[1])
        assertEquals(0x0000FF, t.faceRgb[0]); assertNotEquals(t.lineLayer[0], t.faceLayer[0])
    }

    @Test fun bloque_enFilasYColumnas_yVolteado() {
        val b = block("B", 0.0, 0.0, 0.0, ent("LINE", 10, 0.0, 20, 0.0, 30, 1.0, 11, 1.0, 21, 0.0, 31, 2.0))
        val t = three(ent("INSERT", 2, "B", 10, e0, 20, n0, 30, 2550.0, 70, 2, 71, 2, 44, 10.0, 45, 20.0) +
            ent("INSERT", 2, "B", 10, -e0, 20, n0, 30, -2550.0, 210, 0.0, 220, 0.0, 230, -1.0), b)
        assertEquals(5, t.lines)
        same(listOf(p(10.0, 20.0, 2551.0), p(11.0, 20.0, 2552.0)), t.pts(3))
        // Con la extrusión hacia abajo, x y z van al revés: x = −(−e0 + x), z = −(−2550 + z).
        same(listOf(p(0.0, 0.0, 2549.0), p(-1.0, 0.0, 2548.0)), t.pts(4))
    }

    /** Las cotas, los textos y los sombreados no van; tampoco lo de las presentaciones. */
    @Test fun loQueNoVa() {
        val b = block("*D1", 0.0, 0.0, 0.0, ent("LINE", 10, e0, 20, n0, 30, 2550.0, 11, e0 + 1, 21, n0, 31, 2550.0))
        val t = three(ent("DIMENSION", 2, "*D1", 10, e0, 20, n0, 30, 2550.0) + ent("TEXT", 10, e0, 20, n0, 30, 2550.0, 40, 1.0, 1, "Pozo 3") +
            ent("LINE", 67, 1, 10, e0, 20, n0, 30, 2550.0, 11, e0 + 1, 21, n0, 31, 2550.0), b)
        assertTrue(t.isEmpty); assertEquals(0, t.leftOut)
    }

    // ---------- foto guardada ----------
    private class Foto {
        private val cmds = ArrayList<Pair<Int, ByteArray>>()
        private fun bb(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
        fun rl(type: Int, vararg v: Int) = apply { cmds += type to bb(4 * v.size).also { b -> v.forEach { b.putInt(it) } }.array() }
        /** [head] enteros, los puntos (x, y, z…) y [tail] enteros. */
        fun pts(type: Int, head: IntArray, p: DoubleArray, tail: IntArray = IntArray(0)) = apply {
            val b = bb(4 * head.size + 8 * p.size + 4 * tail.size)
            head.forEach { b.putInt(it) }; p.forEach { b.putDouble(it) }; tail.forEach { b.putInt(it) }
            cmds += type to b.array()
        }
        fun text(s: String) = apply {
            val t = (s + "\u0000").toByteArray(Charsets.UTF_16LE)
            val b = bb(96 + (t.size + 3) / 4 * 4)
            for (v in doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 0.0, 0.0, 0.2, 1.0, 0.0)) b.putDouble(v)
            b.put(t); cmds += 36 to b.array()
        }
        fun bytes(): ByteArray {
            val size = 8 + cmds.sumOf { 8 + it.second.size }
            val b = bb(size).putInt(size).putInt(cmds.size)
            for ((t, d) in cmds) b.putInt(8 + d.size).putInt(t).put(d)
            return b.array()
        }
    }
    private fun photo(f: Foto, type: String = "AECC_TIN_SURFACE", layer: String = "VIA"): String {
        val b = f.bytes()
        return ent(type, 92, b.size, layer = layer) + b.toList().chunked(100).joinToString("") { c -> "310\n" + c.joinToString("") { "%02X".format(it) } + "\n" }
    }
    /** Mueve a Bogotá, a la cota 2550, y al doble en z. */
    private val move = doubleArrayOf(1.0, 0.0, 0.0, e0, 0.0, 1.0, 0.0, n0, 0.0, 0.0, 2.0, 2550.0, 0.0, 0.0, 0.0, 1.0)
    private val quad = doubleArrayOf(0.0, 0.0, 1.0, 2.0, 0.0, 1.0, 2.0, 2.0, 3.0, 0.0, 2.0, 3.0)

    @Test fun foto_mallaShellYPoligono_elevadosYConTransformacion() {
        // 2 × 2: los puntos de la malla van por filas (el tercero y el cuarto al revés que en un contorno).
        val grid = doubleArrayOf(0.0, 0.0, 1.0, 2.0, 0.0, 1.0, 0.0, 2.0, 3.0, 2.0, 2.0, 3.0)
        val f = Foto().pts(29, IntArray(0), move).pts(8, intArrayOf(2, 2), grid)
            .pts(9, intArrayOf(4), quad, intArrayOf(9, 4, 0, 1, 2, 3, 3, 0, 1, 2)).pts(7, intArrayOf(4), quad)
            .pts(6, intArrayOf(2), doubleArrayOf(0.0, 0.0, 5.0, 1.0, 0.0, 6.0)).pts(2, IntArray(0), doubleArrayOf(0.0, 0.0, 10.0, 2.0, 0.0, 0.0, 1.0)).rl(31)
        val t = three(photo(f))
        assertEquals(2 + 3 + 2, t.faces)
        same(listOf(p(0.0, 0.0, 2552.0), p(2.0, 0.0, 2552.0), p(2.0, 2.0, 2556.0)), t.tri(0))
        same(listOf(p(0.0, 0.0, 2552.0), p(2.0, 2.0, 2556.0), p(0.0, 2.0, 2556.0)), t.tri(3))
        same(listOf(p(0.0, 0.0, 2552.0), p(2.0, 2.0, 2556.0), p(0.0, 2.0, 2556.0)), t.tri(6))
        assertEquals("la polilínea y el círculo", 2, t.lines)
        same(listOf(p(0.0, 0.0, 2560.0), p(1.0, 0.0, 2562.0)), t.pts(0))
        assertTrue(t.pts(1).all { abs(it.z - 2570) < 0.001 && abs(hypot(it.x - e0, it.y - n0) - 2) < 0.002 })
    }

    @Test fun foto_enCero_soloLineas_yLosFondosNoVan() {
        val sq = doubleArrayOf(e0, n0, 0.0, e0 + 2, n0, 0.0, e0 + 2, n0 + 2, 0.0, e0, n0 + 2, 0.0)
        val t = three(photo(Foto().pts(7, intArrayOf(4), sq).pts(9, intArrayOf(4), sq, intArrayOf(5, 4, 0, 1, 2, 3))))
        assertEquals(0, t.faces); assertEquals(2, t.lines); assertEquals(5, t.pts(0).size)
        // Un relleno en z = 0, uno blanco elevado (el fondo de una tabla), una tapa de fondo y una nota: nada.
        val up = DoubleArray(12) { if (it % 3 == 2) 2550.0 else sq[it] }
        val no = three(photo(Foto().rl(20, 1).pts(7, intArrayOf(4), sq).rl(22, 0xC2FFFFFF.toInt()).pts(7, intArrayOf(4), up)) +
            photo(Foto().pts(7, intArrayOf(4), up), "WIPEOUT") + photo(Foto().pts(6, intArrayOf(4), up), "MULTILEADER"))
        assertTrue(no.isEmpty)
    }

    /** Un «shell» con un hueco: sus contornos como líneas (en abanico el hueco quedaría tapado). */
    @Test fun foto_caraConHueco_vaDeContorno() {
        val c = doubleArrayOf(0.0, 0.0, 9.0, 9.0, 9.0, 9.0, 0.0, 9.0, 3.0, 3.0, 6.0, 3.0, 6.0, 6.0)
        val v = DoubleArray(21) { val k = it / 3; when (it % 3) { 0 -> e0 + c[2 * k]; 1 -> n0 + c[2 * k + 1]; else -> 2560.0 } }
        val t = three(photo(Foto().pts(9, intArrayOf(7), v, intArrayOf(9, 4, 0, 1, 2, 3, -3, 4, 5, 6))))
        assertEquals(0, t.faces); assertEquals(2, t.lines)
    }

    /** La foto que es solo un marcador (recuadro y nombre de la clase) se quita también del 3D; lo de antes y lo de después queda. */
    @Test fun foto_queEsUnMarcador_noDejaNada() {
        val line = ent("LINE", 10, e0, 20, n0, 30, 2550.0, 11, e0 + 1, 21, n0, 31, 2550.0)
        val mark = photo(Foto().pts(6, intArrayOf(2), doubleArrayOf(0.0, 0.0, 1.0, 1.0, 0.0, 1.0)).pts(7, intArrayOf(4), quad).text("AcDbTinSurface"))
        val t = three(mark + line + mark + line)
        assertEquals(2, t.lines); assertEquals(0, t.faces); assertEquals("el origen es de lo que quedó", e0, t.ox, 0.0)
        // También dentro de un bloque.
        val b = three(ent("INSERT", 2, "B", 10, e0, 20, n0), block("B", 0.0, 0.0, 0.0, mark))
        assertTrue(b.isEmpty)
    }

    // ---------- dañados y topes ----------
    /** Una altura dañada solo quita del 3D esa entidad: en planta sigue. */
    @Test fun alturaDanada_noVaAl3d_yEnPlantaSigue() {
        for (bad in listOf("nan", "1e999", "basura", "1e200")) {
            val body = ent("LINE", 10, e0, 20, n0, 30, bad, 11, e0 + 1, 21, n0, 31, 2550.0) +
                ent("3DFACE", 10, e0, 20, n0, 30, 2550.0, 11, e0 + 4, 21, n0, 31, bad, 12, e0 + 4, 22, n0 + 3, 32, 2551.0) +
                ent("INSERT", 2, "B", 10, e0, 20, n0, 30, bad) + ent("INSERT", 2, "B", 10, e0, 20, n0, 43, bad) +
                ent("LINE", 10, e0, 20, n0, 30, 2550.0, 11, e0 + 1, 21, n0, 31, 2551.0)
            val b = block("B", 0.0, 0.0, 0.0, ent("LINE", 10, 0.0, 20, 0.0, 30, 1.0, 11, 1.0, 21, 0.0, 31, 2.0))
            val d = read(dxf(body, b))
            val t = d.three!!
            assertEquals(bad, 5, d.lines.count); assertEquals(bad, 0, d.info.damaged)
            assertEquals(bad, 1, t.lines); assertEquals(bad, 0, t.faces); assertEquals(bad, 0, t.leftOut)
            assertEquals(plan(read(dxf(body, b), DxfLimits())), plan(d))
        }
    }

    @Test fun topes_seCuentanAparte_yNoTocanLaPlanta() {
        val line = ent("LINE", 10, e0, 20, n0, 30, 2550.0, 11, e0 + 1, 21, n0, 31, 2550.0)
        val face = ent("3DFACE", 10, e0, 20, n0, 30, 2550.0, 11, e0 + 4, 21, n0, 31, 2550.0, 12, e0 + 4, 22, n0 + 3, 32, 2551.0)
        // Topes de 50 caras y 50 vértices de línea.
        val lim = DxfLimits(maxVertices = 100, three = true)
        val lines = read(dxf(line.repeat(40)), lim)
        assertEquals(25, lines.three!!.lines); assertEquals(15, lines.three!!.leftOut)
        assertEquals(40, lines.lines.count); assertNull(lines.info.limit); assertEquals(0, lines.info.leftOut); assertTrue(lines.info.warnings.isEmpty())
        // Lo guardado en el bloque cuenta: 10 líneas guardadas (20 vértices) y 15 dibujadas (30).
        val b = read(dxf(ent("INSERT", 2, "B", 10, e0, 20, n0).repeat(3), block("B", 0.0, 0.0, 0.0, line.repeat(10))), lim)
        assertEquals(15, b.three!!.lines); assertEquals(15, b.three!!.leftOut); assertEquals(30, b.lines.count); assertNull(b.info.limit)
        val f = read(dxf(ent("INSERT", 2, "B", 10, e0, 20, n0).repeat(3), block("B", 0.0, 0.0, 0.0, face.repeat(20))), DxfLimits(maxVertices = 100, three = true))
        assertEquals("20 guardadas y 30 dibujadas", 30, f.three!!.faces)
        // Los bloques guardan a lo sumo la mitad: un plano con casi todo en bloques no se queda sin nada que dibujar.
        val half = read(dxf(line + ent("INSERT", 2, "B", 10, e0, 20, n0), block("B", 0.0, 0.0, 0.0, line.repeat(40))), lim)
        assertEquals("12 guardadas; 1 + 12 dibujadas", 13, half.three!!.lines); assertEquals(28, half.three!!.leftOut); assertEquals(41, half.lines.count)
        // Una foto con una malla que no cabe.
        val m = read(dxf(photo(Foto().pts(8, intArrayOf(10, 10), DoubleArray(300) { if (it % 3 == 2) 2550.0 + it else it.toDouble() }))), lim).three!!
        assertEquals(50, m.faces); assertEquals(2 * 81 - 50, m.leftOut)
    }

    /**
     * Archivos chicos armados para congelar: un bloque de 20.000 líneas y caras repetido 100 millones de veces, y uno que nunca deja
     * nada (con una escala enorme sus alturas no sirven). Terminan pronto y el 3D no pasa de su tope.
     */
    @Test(timeout = 60_000) fun bloquesArmados_noCongelan() {
        val body = (ent("LINE", 10, 0.0, 20, 0.0, 30, 1.0, 11, 1.0, 21, 0.0, 31, 2.0) +
            ent("3DFACE", 10, 0.0, 20, 0.0, 30, 1.0, 11, 1.0, 21, 0.0, 31, 1.0, 12, 1.0, 22, 1.0, 32, 2.0)).repeat(10_000)
        val lim = DxfLimits(maxEntities = 200_000, maxVertices = 400_000, three = true)
        for (sz in listOf(1.0, 1e300)) {
            val d = read(dxf(ent("INSERT", 2, "B", 10, e0, 20, n0, 43, sz, 70, 10_000, 71, 10_000, 44, 1.0, 45, 1.0), block("B", 0.0, 0.0, 0.0, body)), lim)
            val t = d.three!!
            assertTrue(t.faces <= 200_000 && t.lineStart[t.lines] <= 200_000)
            if (sz > 1) assertTrue(t.isEmpty)
        }
        // Postes verticales: en planta no dejan nada, así que solo el tope del 3D los para.
        val posts = ent("LINE", 10, 0.0, 20, 0.0, 30, 1.0, 11, 0.0, 21, 0.0, 31, 2.0).repeat(20_000)
        val t = read(dxf(ent("INSERT", 2, "B", 10, e0, 20, n0, 70, 10_000, 71, 10_000, 44, 1.0, 45, 1.0), block("B", 0.0, 0.0, 0.0, posts)), lim).three!!
        assertTrue(t.lineStart[t.lines] <= 200_000); assertTrue(t.leftOut > 1_000_000)
        val none = read(dxf(ent("INSERT", 2, "B", 10, e0, 20, n0, 43, 1e11, 30, 9e11, 70, 10_000, 71, 10_000), block("B", 0.0, 0.0, -100.0, posts)), lim).three!!
        assertTrue(none.isEmpty)
    }

    /** Coordenadas grandes: menos de 2 mm de error, también en un bloque con un punto suelto en 0, 0 y lo demás en Bogotá. */
    @Test fun precision_menosDeDosMilimetros() {
        val rnd = Random(5)
        val pts = List(200) { V(e0 + rnd.nextInt(3_000_000) / 1000.0, n0 + rnd.nextInt(3_000_000) / 1000.0, 2550 + rnd.nextInt(50_000) / 1000.0) }
        val body = pts.zipWithNext().joinToString("") { (a, b) -> ent("LINE", 10, a.x, 20, a.y, 30, a.z, 11, b.x, 21, b.y, 31, b.z) }
        val far = ent("LINE", 10, 0.0, 20, 0.0, 30, 0.0, 11, 1.0, 21, 0.0, 31, 0.0)
        val direct = three(body)
        val inBlock = three(ent("LINE", 10, e0, 20, n0, 30, 2550.0, 11, e0 + 1, 21, n0, 31, 2550.0) + ent("INSERT", 2, "B", 10, 0.0, 20, 0.0), block("B", 0.0, 0.0, 0.0, far + body))
        for (k in 0 until pts.size - 1) { same(listOf(pts[k], pts[k + 1]), direct.pts(k)); same(listOf(pts[k], pts[k + 1]), inBlock.pts(k + 2)) }
    }

    // ---------- la planta no cambia ----------
    private fun mixed(): String {
        fun vx(x: Double, y: Double, z: Double, f: Int) = ent("VERTEX", 10, e0 + x, 20, n0 + y, 30, z, 70, f)
        val b = block("B", 1.0, 1.0, 3.0, ent("LINE", 10, 0.0, 20, 0.0, 30, 1.0, 11, 1.0, 21, 0.0, 31, 2.0, layer = "0") + ent("SOLID", 10, 0.0, 20, 0.0, 30, 2.0, 11, 1.0, 21, 0.0, 12, 0.0, 22, 1.0) +
            photo(Foto().pts(9, intArrayOf(4), quad, intArrayOf(5, 4, 0, 1, 2, 3))))
        return dxf(ent("INSERT", 2, "B", 10, e0, 20, n0, 30, 2550.0, 43, 2.0) + ent("CIRCLE", 10, e0, 20, n0, 30, 2580.0, 40, 3.0) +
            ent("ELLIPSE", 10, e0, 20, n0, 30, 2590.0, 11, 4.0, 21, 0.0, 31, 1.0, 210, 0.0, 220, 0.0, 230, 1.0, 40, 0.5, 41, 0.0, 42, 3.0) +
            ent("SPLINE", 70, 9, 71, 2, 40, 0.0, 40, 0.0, 40, 0.0, 40, 1.0, 40, 1.0, 40, 1.0, 10, e0, 20, n0, 30, 2550.0, 10, e0 + 16, 20, n0, 30, 2566.0, 10, e0 + 16, 20, n0 + 9, 30, 2566.0) +
            ent("POLYLINE", 66, 1, 70, 17, 71, 3, 72, 2) + vx(0.0, 0.0, 1.0, 64) + vx(1.0, 0.0, 2.0, 64) + vx(0.0, 1.0, 3.0, 64) + vx(1.0, 1.0, 4.0, 64) + vx(0.0, 2.0, 5.0, 64) + vx(1.0, 2.0, 6.0, 64) + ent("SEQEND") +
            ent("LWPOLYLINE", 90, 3, 70, 1, 38, 2575.0, 10, e0, 20, n0, 42, 1.0, 10, e0 + 4, 20, n0, 10, e0 + 4, 20, n0 + 4) + ent("TEXT", 10, e0, 20, n0, 30, 2550.0, 40, 1.0, 1, "Pozo 3") +
            photo(Foto().pts(29, IntArray(0), move).pts(8, intArrayOf(2, 2), quad).pts(7, intArrayOf(4), quad)) +
            ent("MESH", 71, 2, 72, 0, 91, 0, 92, 3, 10, e0, 20, n0, 30, 2560.0, 10, e0 + 1, 20, n0, 30, 2560.0, 10, e0 + 1, 20, n0 + 1, 30, 2561.0, 93, 4, 90, 3, 90, 0, 90, 1, 90, 2, 94, 0, 95, 0), b)
    }

    @Test fun sinPedirlo_esNulo_yLaPlantaEsLaMisma() {
        val off = read(mixed(), DxfLimits()); val on = read(mixed())
        assertNull(off.three); assertFalse(on.three!!.isEmpty)
        assertEquals(plan(off), plan(on))
        assertTrue(three("").isEmpty)
    }

    /** El mismo archivo dañado al azar (renglones cambiados, cortado): con y sin 3D da la misma planta, y ninguna otra falla. */
    @Test fun danado_conYSin3d_daLaMismaPlanta() {
        val good = mixed().split('\n')
        val rnd = Random(17)
        val junk = listOf("nan", "-1", "0", "1e308", "-1e308", "999999999", "", "x", "70", "10", "30", "2147483647", "-2147483648", "1e999")
        var some = 0
        repeat(1500) { k ->
            val l = good.toMutableList()
            repeat(1 + rnd.nextInt(4)) { l[40 + rnd.nextInt(l.size - 40)] = junk[rnd.nextInt(junk.size)] }
            val s = (if (k % 5 == 0) l.take(40 + rnd.nextInt(l.size - 40)) else l).joinToString("\n")
            val on = read(s)
            assertEquals("caso $k", plan(read(s, DxfLimits())), plan(on))
            val t = on.three!!
            for (i in 0 until 9 * t.faces) assertTrue(t.face[i].isFinite())
            for (i in 0 until 3 * t.lineStart[t.lines]) assertTrue(t.line[i].isFinite())
            for (i in 0 until t.faces) assertTrue(t.faceLayer[i] in on.layers.indices)
            for (i in 0 until t.lines) assertTrue(t.lineLayer[i] in on.layers.indices && t.lineStart[i + 1] - t.lineStart[i] >= 2)
            if (!t.isEmpty) some++
        }
        assertTrue(some > 1000)
    }

    @Test fun cancelar_sigueCortando() {
        val posts = ent("LINE", 10, 0.0, 20, 0.0, 30, 1.0, 11, 0.0, 21, 0.0, 31, 2.0).repeat(100)
        val s = dxf(ent("INSERT", 2, "B", 10, e0, 20, n0, 70, 10_000, 71, 10_000), block("B", 0.0, 0.0, 0.0, posts))
        var asked = 0
        try { DxfReader.read(ByteArrayInputStream(s.toByteArray()), DxfLimits(three = true), null) { ++asked > 3 }; fail("no se cortó") } catch (e: CancellationException) {}
    }
}
