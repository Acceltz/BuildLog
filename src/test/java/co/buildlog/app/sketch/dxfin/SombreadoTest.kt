package co.buildlog.app.sketch.dxfin

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * Las líneas de los patrones de sombreado (0.24.0, [HatchFill]): cuántas y dónde, las islas vacías, los trazos y los puntos con
 * su fase desde el punto base, el tope (−1 sin entregar nada), los datos que no sirven y los bordes abiertos.
 */
class SombreadoTest {
    private val cuadrado = doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0, 0.0, 0.0)
    /** ANSI31 a escala 1: líneas a 45° cada 3,175 (el desplazamiento viene ya girado, como en el DXF). */
    private val ansi31 = PatLine(45.0, 0.0, 0.0, -3.175 / sqrt(2.0), 3.175 / sqrt(2.0), DoubleArray(0))

    private fun run(loops: List<DoubleArray>, pat: List<PatLine>, max: Int = 10_000): Pair<Int, List<DoubleArray>> {
        val segs = ArrayList<DoubleArray>()
        val n = HatchFill.lines(loops, pat, max) { x0, y0, x1, y1 -> segs += doubleArrayOf(x0, y0, x1, y1) }
        return n to segs
    }

    private fun len(s: DoubleArray) = hypot(s[2] - s[0], s[3] - s[1])

    @Test fun cuadradoConAnsi31_cincoLineasA45Grados() {
        val (n, segs) = run(listOf(cuadrado), listOf(ansi31))
        assertEquals(5, n)
        assertEquals(5, segs.size)
        val step = 3.175 * sqrt(2.0)
        // Cada tramo está sobre y − x = k · 4,49 y va de borde a borde.
        val ks = segs.map { s ->
            val c0 = s[1] - s[0]; val c1 = s[3] - s[2]
            assertEquals("tramo recto a 45°", c0, c1, 1e-9)
            for (v in s) assertTrue(v >= -1e-9 && v <= 10 + 1e-9)
            for (e in 0..1) {
                val x = s[2 * e]; val y = s[2 * e + 1]
                assertTrue("termina en el borde", min(min(x, 10 - x), min(y, 10 - y)) < 1e-9)
            }
            (c0 / step).roundToInt().also { assertEquals(it * step, c0, 1e-9) }
        }
        assertEquals(listOf(-2, -1, 0, 1, 2), ks.sorted())
        val diag = segs.single { abs(it[1] - it[0]) < 1e-9 }
        assertEquals("la diagonal pasa por dos esquinas y sale entera", 10 * sqrt(2.0), len(diag), 1e-9)
    }

    @Test fun bordeAbierto_seCierraSolo() {
        val abierto = cuadrado.copyOf(8)
        val (n, segs) = run(listOf(abierto), listOf(ansi31))
        val (_, cerrado) = run(listOf(cuadrado), listOf(ansi31))
        assertEquals(5, n)
        assertEquals(cerrado.map { len(it) }.sorted(), segs.map { len(it) }.sorted())
    }

    @Test fun isla_quedaVacia() {
        val isla = doubleArrayOf(3.0, 3.0, 7.0, 3.0, 7.0, 7.0, 3.0, 7.0)
        val (n, segs) = run(listOf(cuadrado, isla), listOf(ansi31))
        assertEquals("la diagonal se parte en dos", 6, n)
        for (s in segs) for (k in 1..9) {
            val x = s[0] + (s[2] - s[0]) * k / 10; val y = s[1] + (s[3] - s[1]) * k / 10
            assertFalse("nada dentro de la isla", x > 3 + 1e-9 && x < 7 - 1e-9 && y > 3 + 1e-9 && y < 7 - 1e-9)
        }
        val diag = segs.filter { abs(it[1] - it[0]) < 1e-9 }.sortedBy { it[0] }
        assertEquals(2, diag.size)
        assertEquals(3.0, max(diag[0][0], diag[0][2]), 1e-9)
        assertEquals(7.0, min(diag[1][0], diag[1][2]), 1e-9)
    }

    /** Rectángulo de x 0 a 10 donde solo cabe la paralela y = 1. */
    private val franja = doubleArrayOf(0.0, 0.5, 10.0, 0.5, 10.0, 1.5, 0.0, 1.5)
    private fun xs(segs: List<DoubleArray>) = segs.map { min(it[0], it[2]) to max(it[0], it[2]) }.sortedBy { it.first }

    @Test fun trazos_conSuFaseDesdeElPuntoBase() {
        val (n, segs) = run(listOf(franja), listOf(PatLine(0.0, 0.0, 0.0, 0.0, 1.0, doubleArrayOf(2.0, -1.0))))
        assertEquals(4, n)
        val got = xs(segs)
        val want = listOf(0.0 to 2.0, 3.0 to 5.0, 6.0 to 8.0, 9.0 to 10.0)
        for ((g, w) in got.zip(want)) { assertEquals(w.first, g.first, 1e-9); assertEquals(w.second, g.second, 1e-9) }
        assertTrue(segs.all { abs(it[1] - 1) < 1e-12 && abs(it[3] - 1) < 1e-12 })
        // El punto base corrido medio paso a la derecha: los trazos también.
        val (n2, segs2) = run(listOf(franja), listOf(PatLine(0.0, 0.5, 0.0, 0.0, 1.0, doubleArrayOf(2.0, -1.0))))
        assertEquals(4, n2)
        assertEquals(listOf(0.5, 3.5, 6.5, 9.5), xs(segs2).map { (it.first * 1e9).roundToLong() / 1e9 })
    }

    @Test fun puntos_sonTramosMuyCortos() {
        val franja2 = doubleArrayOf(0.5, 0.5, 10.5, 0.5, 10.5, 1.5, 0.5, 1.5)
        val (n, segs) = run(listOf(franja2), listOf(PatLine(0.0, 0.0, 0.0, 0.0, 1.0, doubleArrayOf(0.0, -1.0))))
        assertEquals(10, n)
        for ((i, s) in xs(segs).withIndex()) {
            assertEquals("un punto en cada x entera", (i + 1).toDouble(), (s.first + s.second) / 2, 1e-9)
            assertTrue(s.second - s.first > 0 && s.second - s.first <= 0.01 + 1e-12)
        }
    }

    /**
     * Revisión 0.24.0: puntos y trazos sin huecos ya no salen como línea continua: cada punto va donde dice el patrón. Si el patrón
     * mide 0 (solo puntos, sin nada entre ellos) sí es continua.
     */
    @Test fun puntosSinHuecos_vanDondeDiceElPatron_yUnPatronDeLargoCeroEsContinuo() {
        val (n, segs) = run(listOf(franja), listOf(PatLine(0.0, 0.0, 0.0, 0.0, 1.0, doubleArrayOf(2.0, 0.0))))
        assertEquals("5 trazos de 2 y 4 puntos entre ellos", 9, n)
        val got = xs(segs)
        val (dots, dashes) = got.partition { it.second - it.first < 0.1 }
        assertEquals(listOf(2.0, 4.0, 6.0, 8.0), dots.map { ((it.first + it.second) / 2 * 1e9).roundToLong() / 1e9 })
        assertEquals(5, dashes.size)
        assertTrue(dashes.all { abs(it.second - it.first - 2.0) < 1e-9 })
        for (cero in listOf(doubleArrayOf(0.0), doubleArrayOf(0.0, 0.0))) {
            val (m, s) = run(listOf(franja), listOf(PatLine(0.0, 0.0, 0.0, 0.0, 1.0, cero)))
            assertEquals(1, m)
            assertEquals(10.0, len(s[0]), 1e-9)
        }
    }

    @Test fun elDesplazamientoALoLargo_correLosTrazosDeCadaParalela() {
        val caja = doubleArrayOf(0.0, 0.5, 10.0, 0.5, 10.0, 2.5, 0.0, 2.5)
        val (n, segs) = run(listOf(caja), listOf(PatLine(0.0, 0.0, 0.0, 1.0, 1.0, doubleArrayOf(1.0, -1.0))))
        assertEquals(10, n)
        val y1 = xs(segs.filter { abs(it[1] - 1) < 1e-9 }); val y2 = xs(segs.filter { abs(it[1] - 2) < 1e-9 })
        assertEquals(5, y1.size); assertEquals(5, y2.size)
        assertEquals(1.0, y1[0].first, 1e-9)
        assertEquals("la de arriba corrida un paso", 0.0, y2[0].first, 1e-9)
    }

    @Test fun verticeSobreLaParalela_cuentaUnaVez() {
        val rombo = doubleArrayOf(0.0, -1.0, 1.0, 0.0, 0.0, 1.0, -1.0, 0.0)
        val horiz = listOf(PatLine(0.0, 0.0, 0.0, 0.0, 1.0, DoubleArray(0)))
        val (n, segs) = run(listOf(rombo), horiz)
        assertEquals("solo y = 0, de punta a punta; las puntas de arriba y abajo no", 1, n)
        assertEquals(2.0, len(segs[0]), 1e-12)
        val tri = doubleArrayOf(0.0, 0.0, 2.0, 1.0, 4.0, 0.0)
        val (m, _) = run(listOf(tri), horiz)
        assertEquals("la punta que toca y = 1 desde abajo no dibuja nada", 1, m)
    }

    @Test fun tope_devuelveMenosUno_sinEntregarNada() {
        var calls = 0
        assertEquals(-1, HatchFill.lines(listOf(cuadrado), listOf(ansi31), 4) { _, _, _, _ -> calls++ })
        assertEquals(0, calls)
        assertEquals(5, HatchFill.lines(listOf(cuadrado), listOf(ansi31), 5) { _, _, _, _ -> calls++ })
        assertEquals(5, calls)
        val trazos = PatLine(45.0, 0.0, 0.0, -3.175 / sqrt(2.0), 3.175 / sqrt(2.0), doubleArrayOf(0.1, -0.1))
        assertEquals(-1, HatchFill.lines(listOf(cuadrado), listOf(trazos), 100) { _, _, _, _ -> calls++ })
        assertEquals(5, calls)
    }

    @Test(timeout = 5_000) fun datosQueNoSirven_oDemasiados_devuelvenMenosUnoRapido() {
        fun r(loops: List<DoubleArray>, p: PatLine, max: Int = 20_000) = HatchFill.lines(loops, listOf(p), max) { _, _, _, _ -> }
        assertEquals("separación 0: desplazamiento a lo largo", -1, r(listOf(cuadrado), PatLine(0.0, 0.0, 0.0, 1.0, 0.0, DoubleArray(0))))
        assertEquals("sin desplazamiento", -1, r(listOf(cuadrado), PatLine(30.0, 0.0, 0.0, 0.0, 0.0, DoubleArray(0))))
        assertEquals(-1, r(listOf(cuadrado), PatLine(Double.NaN, 0.0, 0.0, 0.0, 1.0, DoubleArray(0))))
        assertEquals(-1, r(listOf(cuadrado), PatLine(0.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 1.0, DoubleArray(0))))
        assertEquals(-1, r(listOf(cuadrado), PatLine(0.0, 0.0, 0.0, 0.0, 1.0, doubleArrayOf(1.0, Double.NaN))))
        assertEquals(-1, r(listOf(doubleArrayOf(0.0, 0.0, Double.NaN, 1.0, 1.0, 1.0)), ansi31))
        assertEquals("sin bordes", -1, r(emptyList(), ansi31))
        assertEquals("bordes de un punto", -1, r(listOf(doubleArrayOf(1.0, 1.0)), ansi31))
        assertEquals("sin patrón", -1, HatchFill.lines(listOf(cuadrado), emptyList(), 100) { _, _, _, _ -> })
        // Paralelas casi pegadas o trazos diminutos: no caben, y se sabe sin recorrerlos.
        assertEquals(-1, r(listOf(cuadrado), PatLine(0.0, 0.0, 0.0, 0.0, 1e-9, DoubleArray(0))))
        assertEquals(-1, r(listOf(cuadrado), PatLine(0.0, 0.0, 0.0, 0.0, 1.0, doubleArrayOf(1e-9, -1e-9))))
        assertEquals(-1, r(listOf(cuadrado), PatLine(0.0, 0.0, 0.0, 0.0, 1.0, doubleArrayOf(1e-12, -1e-12)), Int.MAX_VALUE))
        // Coordenadas grandes, como las de un plano real, con el punto base en el origen: sigue cuadrando.
        val lejos = DoubleArray(cuadrado.size) { cuadrado[it] + if (it % 2 == 0) 5_000_000.0 else 2_000_000.0 }
        assertTrue("4 o 5 líneas, según dónde caigan", r(listOf(lejos), ansi31) in 4..5)
    }

    @Test fun variasLineasDePatron_seSuman() {
        val cruzado = listOf(ansi31, PatLine(135.0, 0.0, 0.0, -3.175 / sqrt(2.0), -3.175 / sqrt(2.0), DoubleArray(0)))
        val (n, segs) = run(listOf(cuadrado), cruzado)
        // A 135° la paralela que pasa por la esquina (0, 0) solo la toca: no dibuja nada.
        assertEquals(5 + 4, n)
        assertEquals(9, segs.size)
    }
}
