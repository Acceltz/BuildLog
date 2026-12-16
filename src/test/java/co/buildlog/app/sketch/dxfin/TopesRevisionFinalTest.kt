package co.buildlog.app.sketch.dxfin

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Los topes del plano en la revisión final de la 0.24.0: los tramos de los patrones de sombreado nunca dejan por fuera las líneas
 * del plano (ni en un bloque insertado muchas veces: si no caben, el sombreado queda con su borde, como antes), y una foto guardada
 * enorme (una superficie de Civil 3D) para en el tope sin guardarse entera antes.
 */
class TopesRevisionFinalTest {
    private class B(lim: DxfLimits) : PlanBuilder(lim, { false }) {
        fun line(bag: Bag, x0: Double, y0: Double, x1: Double, y1: Double) {
            tmp.clear(); tmp.add(x0); tmp.add(y0); tmp.add(x1); tmp.add(y1)
            addPoly(bag, Xf.ID, 0, BYLAYER, RAW_BYLAYER, 1.0)
        }
        fun done() = build("AC1032", "UTF-8", 6, null, null, false, null)
    }

    private val cuadro = doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0)
    /** Unas cien líneas horizontales en el cuadro. */
    private val rayado = listOf(PatLine(0.0, 0.0, 0.05, 0.0, 0.1, DoubleArray(0)))

    private fun has(d: DxfDrawing, i: Int, f: Int) = LineStyle.has(d.lines.style(i), f)
    private fun tramos(d: DxfDrawing) = (0 until d.lines.count).count { has(d, it, LineStyle.PATTERN) && !has(d, it, LineStyle.NOLINE) }
    private fun bordesEscondidos(d: DxfDrawing) = (0 until d.lines.count).count { has(d, it, LineStyle.PATTERN) && has(d, it, LineStyle.NOLINE) }
    /** Bordes de sombreado a la vista: polilíneas de 4 o 5 vértices sin marcas. */
    private fun bordes(d: DxfDrawing) = (0 until d.lines.count).count { i ->
        (d.lines.style(i) and LineStyle.FLAGS) == 0 && d.lines.start[i + 1] - d.lines.start[i] >= 4
    }
    /** Las líneas sueltas de y ≥ 1000. */
    private fun lineas(d: DxfDrawing) = (0 until d.lines.count).count { d.lines.xy[2 * d.lines.start[it] + 1] >= 1000.0 }

    /**
     * I1: 50 sombreados de unas cien líneas y después 1500 líneas, con un tope de 2000 entidades. Antes, los tramos llenaban el
     * tope y las líneas quedaban por fuera con el aviso del tope. Ahora están todas, sin aviso: los patrones dejaron su lugar y los
     * sombreados quedaron con sus bordes.
     */
    @Test fun muchosSombreadosConPatron_noDejanPorFueraLasLineas() {
        val b = B(DxfLimits(maxEntities = 2000, maxVertices = 200_000))
        repeat(50) { b.hatchInto(b.scratch, listOf(cuadro), false, rayado, Xf.move(it * 20.0, 0.0), 0, BYLAYER, RAW_BYLAYER, 1.0); b.flush() }
        repeat(1500) { b.line(b.scratch, 0.0, 1000.0 + it, 5.0, 1000.0 + it); b.flush() }
        val d = b.done()
        assertNull(d.info.limit)
        assertEquals(0, d.info.leftOut)
        assertEquals(1500, lineas(d))
        assertEquals("sin patrones", 0, tramos(d))
        assertEquals("cada sombreado con su borde a la vista", 50, bordes(d))
    }

    /** Con lugar de sobra para las líneas, los primeros sombreados (hasta su parte del tope) van con patrón y los demás con su borde. */
    @Test fun sombreadosConPatron_hastaSuParte_yLosDemasConSuBorde() {
        val b = B(DxfLimits(maxEntities = 2000, maxVertices = 200_000))
        repeat(50) { b.hatchInto(b.scratch, listOf(cuadro), false, rayado, Xf.move(it * 20.0, 0.0), 0, BYLAYER, RAW_BYLAYER, 1.0); b.flush() }
        repeat(100) { b.line(b.scratch, 0.0, 1000.0 + it, 5.0, 1000.0 + it); b.flush() }
        val d = b.done()
        assertNull(d.info.limit)
        assertEquals(100, lineas(d))
        val con = bordesEscondidos(d)
        assertTrue("algunos con patrón: $con", con in 1..49)
        assertTrue("a lo sumo un tercio del tope", tramos(d) <= 2000 / 3)
        assertEquals(50 - con, bordes(d))
    }

    /** I1: un bloque con un sombreado denso insertado 50 veces (cada inserción cuenta) y 1500 líneas después. */
    @Test fun bloqueConSombreadoInsertadoMuchasVeces_noDejaPorFueraLasLineas() {
        val b = B(DxfLimits(maxEntities = 2000, maxVertices = 200_000))
        val def = BlockDef("REJILLA", 0.0, 0.0, false)
        b.blocks["REJILLA"] = def
        b.hatchInto(def.bag, listOf(cuadro), false, rayado, Xf.ID, 0, BYLAYER, RAW_BYLAYER, 1.0)
        b.scratch.inserts += RawInsert("REJILLA", Xf.ID, 50, 1, 20.0, 0.0, 1.0, 1.0, 0, BYLAYER)
        b.flush()
        repeat(1500) { b.line(b.scratch, 0.0, 1000.0 + it, 5.0, 1000.0 + it); b.flush() }
        val d = b.done()
        assertNull(d.info.limit)
        assertEquals(1500, lineas(d))
        assertEquals("las 50 rejillas, con su borde", 50, bordes(d))
    }

    /** Una «shell» de [g] × [g] vértices (2 (g − 1)² triángulos) rellena, hecha a mano. */
    private fun superficie(g: Int): ByteArray {
        val nv = g * g; val caras = 2 * (g - 1) * (g - 1)
        val shell = 4 + 24 * nv + 4 + 16 * caras
        val total = 8 + (8 + 4) + (8 + shell)
        val b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(total).putInt(2)
        b.putInt(12).putInt(20).putInt(1) // relleno
        b.putInt(8 + shell).putInt(9).putInt(nv)
        for (i in 0 until g) for (j in 0 until g) { b.putDouble(j.toDouble()); b.putDouble(i.toDouble()); b.putDouble(0.0) }
        b.putInt(4 * caras)
        for (i in 0 until g - 1) for (j in 0 until g - 1) {
            val v = i * g + j
            b.putInt(3).putInt(v).putInt(v + 1).putInt(v + g)
            b.putInt(3).putInt(v + 1).putInt(v + g + 1).putInt(v + g)
        }
        return b.array()
    }

    /** Lo que este hilo lleva pedido a la memoria (la API de Java no está en la de Android con que se compilan las pruebas). */
    private fun allocated(): Long {
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val m = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        return m.invoke(bean, Thread.currentThread().id) as Long
    }

    /**
     * I3: una foto con un millón de triángulos y un tope de 20 000 entidades. Antes se guardaba entera antes de mirar el tope (un
     * objeto por triángulo: en un teléfono de 2 GB no cabía). Ahora para en el tope, rápido y sin llenar la memoria, con lo de antes
     * y lo que alcanzó a entrar, y el plano dice que llegó al tope.
     */
    @Test fun fotoDeUnMillonDeTriangulos_paraEnElTope() {
        val foto = superficie(708)
        val b = B(DxfLimits(maxEntities = 20_000))
        repeat(100) { b.line(b.scratch, 0.0, 1000.0 + it, 5.0, 1000.0 + it); b.flush() }
        val a0 = allocated(); val t0 = System.nanoTime()
        val n = b.proxy(b.scratch, foto, 0, foto.size, Xf.ID, 0, BYLAYER, RAW_BYLAYER, 1.0, null, null, false)
        b.flush()
        val ms = (System.nanoTime() - t0) / 1e6
        val bytes = allocated() - a0
        val d = b.done()
        assertNotNull("avisa del tope", d.info.limit)
        assertEquals("lo de antes sigue", 100, lineas(d))
        assertTrue("lo que alcanzó a entrar: $n", n > 10_000)
        assertTrue(d.lines.count <= 20_000)
        assertTrue((100 until d.lines.count).all { has(d, it, LineStyle.FILL) })
        assertTrue("memoria: ${bytes shr 20} MB", bytes < 64L shl 20)
        assertTrue("tiempo: $ms ms", ms < 5000)
    }
}
