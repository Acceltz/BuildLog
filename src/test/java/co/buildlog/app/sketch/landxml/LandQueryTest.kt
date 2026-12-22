package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * «Dónde estás» con los datos de un LandXML (0.25.0): abscisa, rasante con curvas verticales, terreno de la superficie, sección,
 * corte y relleno. Datos hechos a mano en Bogotá (Origen Nacional, E 4.880.000, N 2.070.000; cotas de 2.550 a 2.600).
 */
class LandQueryTest {
    private val e0 = 4_880_000.0
    private val n0 = 2_070_000.0

    private fun prof(design: Boolean, vararg v: Double, lenIn: DoubleArray? = null, lenOut: DoubleArray? = null): LxProfile {
        val n = v.size / 2
        return LxProfile(if (design) "Rasante" else "Terreno natural", design, DoubleArray(n) { v[2 * it] }, DoubleArray(n) { v[2 * it + 1] },
            lenIn ?: DoubleArray(n), lenOut ?: DoubleArray(n))
    }

    /** Un eje recto hacia el Este por N0 + 50, de E0 + 10 a E0 + 190, que empieza en la abscisa interna [k0]. */
    private fun eje(k0: Double = 0.0, profiles: List<LxProfile> = emptyList(), sections: List<LxSection> = emptyList(), eqs: List<StaEq> = emptyList()) =
        LxAlignment("Eje 1", "", k0, listOf(P(e0 + 10, n0 + 50), P(e0 + 190, n0 + 50)), eqs, profiles, sections)

    /** Superficie en cuadrícula de [w] × [h] m cada [step] m desde E0, N0 con la cota [z] (x, y relativos); dos triángulos por celda. */
    private fun grid(name: String, w: Int, h: Int, step: Double, z: (Double, Double) -> Double): LxSurface {
        val nx = (w / step).toInt() + 1; val ny = (h / step).toInt() + 1
        val xyz = DoubleArray(nx * ny * 3)
        for (j in 0 until ny) for (i in 0 until nx) {
            val k = 3 * (j * nx + i); val x = i * step; val y = j * step
            xyz[k] = e0 + x; xyz[k + 1] = n0 + y; xyz[k + 2] = z(x, y)
        }
        val tri = IntArray((nx - 1) * (ny - 1) * 6)
        var t = 0
        for (j in 0 until ny - 1) for (i in 0 until nx - 1) {
            val a = j * nx + i; val b = a + 1; val c = a + nx + 1; val d = a + nx
            tri[t++] = a; tri[t++] = b; tri[t++] = c
            tri[t++] = a; tri[t++] = c; tri[t++] = d
        }
        return LxSurface(name, "", xyz, tri)
    }

    /** El terreno de las pruebas: un plano inclinado (sube 1 cm por metro al Este y 5 cm por metro al Norte). */
    private val plano: (Double, Double) -> Double = { x, y -> 2560.0 + 0.01 * x + 0.05 * y }

    private fun data(alignments: List<LxAlignment>, surfaces: List<LxSurface> = emptyList()) =
        LandData(9377, null, "", alignments, surfaces, emptyList(), emptyList(), emptyList(), emptyList())

    // ---------- abscisa ----------

    @Test fun abscisaYDesplazamientoACadaLado() {
        val a = eje(k0 = 1000.0)
        val izq = LandQuery.station(a, P(e0 + 100, n0 + 53.2))!!
        assertEquals(1090.0, izq.internal, 1e-9)
        assertEquals(1090.0, izq.shown, 1e-9)
        assertEquals(-3.2, izq.off, 1e-9) // al norte, yendo al Este: a la izquierda (negativo: el contrato es positivo a la derecha)
        assertTrue(izq.within)
        val der = LandQuery.station(a, P(e0 + 150, n0 + 40))!!
        assertEquals(10.0, der.off, 1e-9)
        assertEquals(1140.0, der.internal, 1e-9)
        // Antes del comienzo: la del comienzo, pero fuera del eje.
        assertFalse(LandQuery.station(a, P(e0, n0 + 50))!!.within)
        // Eje sin largo o punto que no es un número.
        assertNull(LandQuery.station(LxAlignment("x", "", 0.0, listOf(P(e0, n0), P(e0, n0)), emptyList(), emptyList(), emptyList()), P(e0, n0)))
        assertNull(LandQuery.station(a, P(Double.NaN, n0)))
    }

    @Test fun ecuacionesDeAbscisa_laQueSeMuestra() {
        // En la interna 1050 la abscisa salta a 2050.
        val a = eje(k0 = 1000.0, eqs = listOf(StaEq(1050.0, 2050.0, 1050.0)))
        val s = LandQuery.station(a, P(e0 + 100, n0 + 50))!!
        assertEquals(1090.0, s.internal, 1e-9)
        assertEquals(2090.0, s.shown, 1e-9)
        assertEquals(1030.0, LandQuery.station(a, P(e0 + 40, n0 + 50))!!.shown, 1e-9)
    }

    // ---------- rasante ----------

    // PVI en 0 (2.560), 200 (2.564) y 400 (2.560): sube al 2 % y baja al 2 % (cresta).
    private val sta = doubleArrayOf(0.0, 200.0, 400.0)

    @Test fun rasanteEnRecta() {
        val p = prof(true, 0.0, 2560.0, 200.0, 2564.0, 400.0, 2560.0)
        assertEquals(2562.0, LandQuery.grade(p, 100.0)!!, 1e-9)
        assertEquals(2564.0, LandQuery.grade(p, 200.0)!!, 1e-9) // sin curva, el PVI
        assertEquals(2562.0, LandQuery.grade(p, 300.0)!!, 1e-9)
        assertEquals(2560.0, LandQuery.grade(p, 0.0)!!, 1e-9)
        assertNull(LandQuery.grade(p, -1.0))
        assertNull(LandQuery.grade(p, 401.0))
    }

    @Test fun rasanteEnCurvaVerticalSimetrica_comoAMano() {
        // Curva de 100 m en el PVI de 200 (50 y 50). A = −4 %: flecha e = A·L/800 = −0,50 m.
        val p = prof(true, 0.0, 2560.0, 200.0, 2564.0, 400.0, 2560.0, lenIn = doubleArrayOf(0.0, 50.0, 0.0), lenOut = doubleArrayOf(0.0, 50.0, 0.0))
        assertEquals(2563.5, LandQuery.grade(p, 200.0)!!, 1e-9)
        // A 25 m del PCV (abscisa 175): z = zPCV + g1·x + (g2 − g1)/(2L)·x² = 2.563 + 0,5 − 0,125.
        assertEquals(2563.375, LandQuery.grade(p, 175.0)!!, 1e-9)
        assertEquals(2563.375, LandQuery.grade(p, 225.0)!!, 1e-9) // simétrica
        // En el PCV y el PTV la curva toca las tangentes; fuera de la curva, las tangentes.
        assertEquals(2563.0, LandQuery.grade(p, 150.0)!!, 1e-9)
        assertEquals(2563.0, LandQuery.grade(p, 250.0)!!, 1e-9)
        assertEquals(2562.0, LandQuery.grade(p, 100.0)!!, 1e-9)
    }

    @Test fun rasanteEnCurvaVerticalAsimetrica_comoAMano() {
        // 40 m antes y 80 m después del PVI: e = l1·l2·(g2 − g1) / (2·(l1 + l2)) = 40·80·(−0,04)/240 = −0,5333 m.
        val p = prof(true, 0.0, 2560.0, 200.0, 2564.0, 400.0, 2560.0, lenIn = doubleArrayOf(0.0, 40.0, 0.0), lenOut = doubleArrayOf(0.0, 80.0, 0.0))
        val e = 40.0 * 80.0 * -0.04 / 240.0
        assertEquals(2564.0 + e, LandQuery.grade(p, 200.0)!!, 1e-9)
        // Abscisa 180: 20 m del PCV (en 160); tangente 2.563,6 más e·(20/40)².
        assertEquals(2563.6 + e * 0.25, LandQuery.grade(p, 180.0)!!, 1e-9)
        // Abscisa 240: 40 m antes del PTV (en 280); tangente 2.563,2 más e·(40/80)².
        assertEquals(2563.2 + e * 0.25, LandQuery.grade(p, 240.0)!!, 1e-9)
        // Sin saltos ni quiebres: en los extremos toca las tangentes y en el PVI las dos ramas tienen la misma pendiente.
        assertEquals(2563.2, LandQuery.grade(p, 160.0)!!, 1e-9)
        assertEquals(2562.4, LandQuery.grade(p, 280.0)!!, 1e-9)
        val h = 1e-4
        val izq = (LandQuery.grade(p, 200.0)!! - LandQuery.grade(p, 200.0 - h)!!) / h
        val der = (LandQuery.grade(p, 200.0 + h)!! - LandQuery.grade(p, 200.0)!!) / h
        assertEquals(izq, der, 1e-4)
    }

    @Test fun rasanteEnBatea_curvaHaciaArriba() {
        // Baja al 3 % y sube al 1 %: la curva queda por encima de las tangentes.
        val p = prof(true, 0.0, 2570.0, 100.0, 2567.0, 200.0, 2568.0, lenIn = doubleArrayOf(0.0, 30.0, 0.0), lenOut = doubleArrayOf(0.0, 30.0, 0.0))
        assertEquals(2567.0 + 60 * 0.04 / 8, LandQuery.grade(p, 100.0)!!, 1e-9)
    }

    @Test fun perfilDeTerreno_enLineaRecta() {
        val p = prof(false, 0.0, 2555.0, 10.0, 2556.0, 30.0, 2552.0)
        assertEquals(2555.5, LandQuery.groundAt(p, 5.0)!!, 1e-9)
        assertEquals(2554.0, LandQuery.groundAt(p, 20.0)!!, 1e-9)
        assertNull(LandQuery.groundAt(p, 31.0))
        assertNull(LandQuery.groundAt(prof(false), 0.0))
    }

    // ---------- superficies ----------

    @Test fun tinDeDosTriangulos_adentroEnUnaAristaYFuera() {
        // Cuadrado de 10 m con la diagonal de (0, 0) a (10, 10); el triángulo de arriba con otra pendiente.
        val xyz = doubleArrayOf(e0, n0, 2560.0, e0 + 10, n0, 2561.0, e0 + 10, n0 + 10, 2563.0, e0, n0 + 10, 2570.0)
        val s = LxSurface("Terreno natural", "", xyz, intArrayOf(0, 1, 2, 0, 2, 3))
        // Abajo: z = 2.560 + 0,1·x + 0,2·y; arriba: z = 2.560 − 0,7·x + y.
        assertEquals(2561.2, LandQuery.surfaceZ(s, P(e0 + 8, n0 + 2))!!, 1e-9)
        assertEquals(2566.6, LandQuery.surfaceZ(s, P(e0 + 2, n0 + 8))!!, 1e-9)
        // En la diagonal (arista de los dos) y en el borde: la cota de la arista.
        assertEquals(2561.5, LandQuery.surfaceZ(s, P(e0 + 5, n0 + 5))!!, 1e-9)
        assertEquals(2561.8, LandQuery.surfaceZ(s, P(e0 + 10, n0 + 4))!!, 1e-9)
        assertEquals(2563.0, LandQuery.surfaceZ(s, P(e0 + 10, n0 + 10))!!, 1e-9) // un vértice
        // Fuera.
        assertNull(LandQuery.surfaceZ(s, P(e0 + 10.01, n0 + 5)))
        assertNull(LandQuery.surfaceZ(s, P(e0 - 50, n0 - 50)))
        assertNull(LandQuery.surfaceZ(s, P(Double.NaN, n0)))
    }

    @Test fun tinDe20000Triangulos_rapidoYConMemoriaAcotada() {
        val s = grid("Terreno natural", 500, 500, 5.0, plano) // 100 × 100 celdas = 20.000 triángulos
        assertEquals(20_000, s.nTri)
        val t0 = System.nanoTime()
        val tin = LandQuery.tin(s)
        assertSame(tin, LandQuery.tin(s)) // armado una vez
        val r = Random(7)
        repeat(20_000) {
            val x = r.nextDouble() * 500; val y = r.nextDouble() * 500
            assertEquals(plano(x, y), LandQuery.surfaceZ(s, P(e0 + x, n0 + y))!!, 1e-7)
        }
        assertTrue("tardó ${(System.nanoTime() - t0) / 1_000_000} ms", System.nanoTime() - t0 < 3_000_000_000L)
        // La celda sale del tamaño de los triángulos (5 m): cada uno toca a lo sumo 2 × 2 celdas y cada celda tiene los de sus
        // vecinas, nada más. Con celdas más chicas habría más referencias; con más grandes, celdas llenas.
        assertTrue("${tin.refs} referencias", tin.refs <= 4 * 20_000)
        assertTrue("${tin.most()} triángulos en una celda", tin.most() <= 8)
        assertNull(LandQuery.surfaceZ(s, P(e0 + 500.5, n0 + 10)))
    }

    @Test(timeout = 10_000) fun tinDeTriangulosLargosYDelgados_laRejillaSeAgranda() {
        // Un abanico de 4.000 triángulos de 0,25 m de base y 1.000 m de alto, todos al mismo vértice de arriba. Con la rejilla del
        // primer intento (4.000 / 2 = 2.000 celdas, unas 45 × 45) cada uno tocaría cientos de celdas: más referencias que el tope
        // (4 por triángulo + 1.000.000), así que la celda se duplica hasta que caben.
        val n = 4000
        val xyz = DoubleArray(3 * (n + 2))
        for (i in 0..n) { val x = i * 0.25; xyz[3 * i] = e0 + x; xyz[3 * i + 1] = n0; xyz[3 * i + 2] = plano(x, 0.0) }
        val top = n + 1
        xyz[3 * top] = e0 + 500; xyz[3 * top + 1] = n0 + 1000; xyz[3 * top + 2] = plano(500.0, 1000.0)
        val tri = IntArray(3 * n)
        for (i in 0 until n) { tri[3 * i] = i; tri[3 * i + 1] = i + 1; tri[3 * i + 2] = top }
        val tin = LandQuery.buildTin(xyz, tri)
        assertTrue("${tin.cells} celdas", tin.cells < 1000)
        // Y sigue dando bien la cota: todos los vértices están en el plano inclinado.
        val s = LxSurface("Terreno natural", "", xyz, tri)
        val r = Random(3)
        repeat(2000) {
            val y = 1 + r.nextDouble() * 980
            val lo = 500 * y / 1000; val hi = 1000 - lo
            val x = lo + (hi - lo) * (0.01 + 0.98 * r.nextDouble())
            assertEquals(plano(x, y), LandQuery.surfaceZ(s, P(e0 + x, n0 + y))!!, 1e-6)
        }
        assertNull(LandQuery.surfaceZ(s, P(e0 + 10, n0 + 900)))
    }

    @Test(timeout = 10_000) fun tinConCoordenadasEnormes_noSeCuelgaNiLanza() {
        // Un triángulo bueno en Bogotá y basura de un archivo dañado.
        val xyz = doubleArrayOf(
            e0, n0, 2560.0, e0 + 10, n0, 2561.0, e0 + 10, n0 + 10, 2563.0, // 0-2: el bueno
            -1e308, -1e308, 0.0, 1e308, 1e308, 0.0, 1e308, -1e308, 0.0, // 3-5: el área no es número (infinito − infinito)
            -1e154, -1e154, 0.0, -1e154 + 1e140, -1e154, 0.0, -1e154, -1e154 + 1e140, 0.0, // 6-8: lejos, con área
            1e154, 1e154, 0.0, 1e154 + 1e140, 1e154, 0.0, 1e154, 1e154 + 1e140, 0.0, // 9-11: lejos al otro lado (ancho × alto se desborda)
            Double.POSITIVE_INFINITY, n0, 0.0, e0, Double.NaN, 0.0, // 12-13: infinito y NaN
        )
        // El bueno va 9 veces (montados), para que la rejilla pida varias celdas.
        val tri = IntArray(27) { it % 3 } + intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 0, 1, 12, 0, 13, 2)
        val tin = LandQuery.buildTin(xyz, tri)
        // Quedan los 11 con área de verdad. La caja (±1e154) es finita aunque ancho × alto se desborde: la rejilla tiene varias celdas.
        // Con el de área NaN adentro, o con √(ancho × alto), la celda saldría infinita y todo iría a una sola.
        assertTrue("${tin.cells} celdas", tin.cells > 1)
        assertTrue("${tin.refs} referencias", tin.refs in 11..4 * 11)
        val s = LxSurface("rota", "", xyz, tri)
        assertEquals(2561.2, LandQuery.surfaceZ(s, P(e0 + 8, n0 + 2))!!, 1e-9)
        assertNull(LandQuery.surfaceZ(s, P(1e308, 1e308)))
        assertNull(LandQuery.surfaceZ(s, P(-1e308, 0.0)))
        assertNull(LandQuery.surfaceZ(s, P(Double.POSITIVE_INFINITY, n0)))
        assertNull(LandQuery.surfaceZ(s, P(e0 + 8, Double.NaN)))
        // Solo basura: ninguno queda, y no lanza.
        val basura = LandQuery.buildTin(xyz, intArrayOf(3, 4, 5, 0, 1, 12, 0, 13, 2))
        assertEquals(0, basura.refs)
        assertNull(basura.z(e0 + 8, n0 + 2))
    }

    @Test fun tinDanado_noSeCierraYUsaLoBueno() {
        val xyz = doubleArrayOf(e0, n0, 2560.0, e0 + 10, n0, 2561.0, e0 + 10, n0 + 10, 2563.0, Double.NaN, n0, 2560.0)
        // Un triángulo con un índice fuera, uno con un vértice NaN, uno sin área y uno bueno.
        val s = LxSurface("x", "", xyz, intArrayOf(0, 1, 99, 0, 1, 3, 0, 0, 1, 0, 1, 2, 7))
        assertEquals(2561.2, LandQuery.surfaceZ(s, P(e0 + 8, n0 + 2))!!, 1e-9)
        assertNull(LandQuery.surfaceZ(LxSurface("vacía", "", DoubleArray(0), IntArray(0)), P(e0, n0)))
        assertNull(LandQuery.surfaceZ(LxSurface("rota", "", doubleArrayOf(1.0, 2.0), intArrayOf(0, 0, 0)), P(1.0, 2.0)))
    }

    @Test fun superficieDelTerreno_porNombre() {
        fun s(n: String) = LxSurface(n, "", doubleArrayOf(e0, n0, 0.0, e0 + 1, n0, 0.0, e0, n0 + 1, 0.0), intArrayOf(0, 1, 2))
        val diseno = s("Rasante final"); val tn = s("TN 2026"); val eg = s("EG"); val legal = s("Lote legal"); val nada = LxSurface("Terreno vacío", "", DoubleArray(0), IntArray(0))
        // La que nombra el perfil de terreno del eje.
        val a = eje(profiles = listOf(LxProfile("EG", false, DoubleArray(0), DoubleArray(0), DoubleArray(0), DoubleArray(0))))
        assertSame(eg, LandQuery.groundSurface(data(listOf(a), listOf(diseno, tn, eg)), a))
        // Si no: por las palabras (sin tildes ni mayúsculas); «EG» y «TN» solo como palabra suelta.
        assertSame(tn, LandQuery.groundSurface(data(emptyList(), listOf(legal, diseno, tn)), null))
        assertSame(tn, LandQuery.groundSurface(data(emptyList(), listOf(nada, diseno, tn)), eje()))
        assertTrue(LandQuery.isGround("Superficie EXISTENTE"))
        assertTrue(LandQuery.isGround("Existing Ground"))
        assertFalse(LandQuery.isGround("Lote legal"))
        // Si no, la primera con triángulos que no sea del diseño: con solo el diseño no hay terreno (0.28.0).
        assertSame(legal, LandQuery.groundSurface(data(emptyList(), listOf(nada, diseno, legal)), null))
        assertNull(LandQuery.groundSurface(data(emptyList(), listOf(nada, diseno)), null))
        // Lo que dice el usuario manda sobre el nombre.
        val solo = data(emptyList(), listOf(diseno, tn))
        assertSame(diseno, LandQuery.groundSurface(solo, null, mapOf("Rasante final" to SurfRole.GROUND, "TN 2026" to SurfRole.DESIGN)))
        assertNull(LandQuery.groundSurface(data(emptyList(), listOf(nada)), null))
    }

    // ---------- secciones ----------

    private fun seccion(sta: Double, vararg surfs: LxSectionSurf) = LxSection(sta, "S-${sta.toInt()}", surfs.toList())

    private fun corona(z: Double) = LxSectionSurf("Diseño", true, doubleArrayOf(-5.0, 0.0, 5.0), doubleArrayOf(z - 0.1, z, z - 0.1))
    private fun ladera(z: Double) = LxSectionSurf("Terreno natural", false, doubleArrayOf(-20.0, 20.0), doubleArrayOf(z + 1, z - 1))

    @Test fun seccionDelLandXml_laMasCercanaAMenosDe25m() {
        val a = eje(sections = listOf(seccion(100.0, ladera(2562.0), corona(2561.0)), seccion(120.0, corona(2561.2))))
        val s = LandQuery.section(a, 108.0, null)!!
        assertTrue(s.fromFile)
        assertEquals(100.0, s.sta, 1e-9)
        assertEquals("S-100", s.name)
        assertEquals(2562.0, s.ground!!.at(0.0)!!, 1e-9)
        assertEquals(2560.94, s.design!!.at(3.0)!!, 1e-9)
        assertNull(s.design!!.at(6.0)) // el diseño no llega
        assertEquals(120.0, LandQuery.section(a, 112.0, null)!!.sta, 1e-9)
        // A más de 25 m de todas y sin superficie: no hay sección.
        assertNull(LandQuery.section(a, 150.0, null))
    }

    @Test fun seccionCortadaDeLaSuperficie() {
        val surf = grid("Terreno natural", 200, 100, 5.0, plano)
        val a = eje(profiles = listOf(prof(true, 0.0, 2561.0, 180.0, 2561.0)))
        val s = LandQuery.section(a, 50.0, surf)!!
        assertFalse(s.fromFile)
        assertEquals("Terreno natural", s.surface)
        assertEquals(121, s.ground!!.off.size) // de −30 a +30 cada 0,5 m
        assertEquals(-30.0, s.ground!!.off.first(), 1e-9)
        // En la abscisa interna 50 el eje pasa por E0 + 60, N0 + 50; la derecha (yendo al Este) es el Sur.
        assertEquals(plano(60.0, 40.0), s.ground!!.at(10.0)!!, 1e-7)
        assertEquals(plano(60.0, 60.0), s.ground!!.at(-10.0)!!, 1e-7)
        assertEquals(2561.0, s.gradeZ!!, 1e-9)
        assertNull(s.design)
    }

    // ---------- «Dónde estás» ----------

    @Test fun corteYRelleno() {
        val surf = grid("Terreno natural", 200, 100, 5.0, plano)
        val a = eje(profiles = listOf(prof(true, 0.0, 2561.0, 180.0, 2561.0)))
        val d = data(listOf(a), listOf(surf))
        // 3 m a la derecha de la abscisa 50: terreno 2.562,95 sobre la rasante 2.561 → corte 1,95.
        val w = LandQuery.where(d, a, P(e0 + 60, n0 + 47))!!
        assertEquals(50.0, w.sta.internal, 1e-9)
        assertEquals(3.0, w.sta.off, 1e-9)
        assertEquals(2561.0, w.grade!!, 1e-9)
        assertEquals(LandQuery.From.AXIS, w.gradeFrom)
        assertEquals(2562.95, w.ground!!, 1e-7)
        assertEquals(LandQuery.From.SURFACE, w.groundFrom)
        assertEquals("Terreno natural", w.surface)
        assertEquals(1.95, w.cut!!, 1e-7)
        assertNotNull(w.section)
        // Con la rasante más alta que el terreno: relleno (negativo).
        val alta = eje(profiles = listOf(prof(true, 0.0, 2563.0, 180.0, 2563.0)))
        assertEquals(2561.1 - 2563.0, LandQuery.where(data(listOf(alta), listOf(surf)), alta, P(e0 + 60, n0 + 10))!!.cut!!, 1e-7)
    }

    @Test fun rasanteDeLaSeccionDeDiseno_corregidaPorLaPendiente() {
        // Rasante al 1 %: en la 50 va 0,10 m más baja que en la 60, donde está la sección de diseño (corona 2.561,6 en el eje).
        val p = prof(true, 0.0, 2561.0, 180.0, 2562.8)
        val a = eje(profiles = listOf(p), sections = listOf(seccion(60.0, ladera(2563.0), corona(2561.6))))
        val w = LandQuery.where(data(listOf(a)), a, P(e0 + 60, n0 + 47))!!
        assertEquals(LandQuery.From.SECTION, w.gradeFrom)
        assertEquals(60.0, w.gradeSta!!, 1e-9)
        // En el desplazamiento 3 (derecha) la corona da 2.561,54; menos la diferencia de rasante (0,10) = 2.561,44.
        assertEquals(2561.54 - 0.1, w.grade!!, 1e-9)
        // Sin superficie, el terreno sale del perfil de terreno en el eje (si lo hay).
        assertNull(w.ground)
        val conPerfil = eje(profiles = listOf(p, prof(false, 0.0, 2563.0, 180.0, 2563.0)))
        val w2 = LandQuery.where(data(listOf(conPerfil)), conPerfil, P(e0 + 60, n0 + 47))!!
        assertEquals(2563.0, w2.ground!!, 1e-9)
        assertEquals(LandQuery.From.PROFILE, w2.groundFrom)
        assertEquals(2563.0 - 2561.5, w2.cut!!, 1e-9)
    }

    @Test fun ejeSinPerfiles_noSeCierraYDiceLoQueSabe() {
        val surf = grid("Terreno natural", 200, 100, 5.0, plano)
        val a = eje()
        val w = LandQuery.where(data(listOf(a), listOf(surf)), a, P(e0 + 60, n0 + 47))!!
        assertNull(w.grade); assertNull(w.gradeFrom); assertNull(w.cut)
        assertEquals(2562.95, w.ground!!, 1e-7)
        // Sin nada de nada: la abscisa sí.
        val solo = LandQuery.where(data(listOf(a)), a, P(e0 + 60, n0 + 47))!!
        assertEquals(50.0, solo.sta.internal, 1e-9)
        assertNull(solo.ground); assertNull(solo.section)
    }

    @Test fun toque_laCotaDelTerrenoSoloSiLaSuperficieSeVe() {
        val surf = grid("Terreno natural", 200, 100, 5.0, plano)
        val d = data(emptyList(), listOf(surf))
        val curvas = LandLayers.contours(d, 0)
        val hit = LandQuery.tap(d, P(e0 + 60, n0 + 47), 1.0) { it == curvas }!!
        assertEquals("Cota del terreno: 2.562,95 m", hit.title)
        assertEquals(listOf("Superficie" to "Terreno natural"), hit.rows)
        assertNull(LandQuery.tap(d, P(e0 + 60, n0 + 47), 1.0) { false })
        assertNull(LandQuery.tap(d, P(e0 - 60, n0 + 47), 1.0) { true })
    }

    @Test fun toque_conSuperficiesMontadas_primeroLaDelTerreno() {
        // La de diseño va primero en el archivo, pero el toque da la del terreno (la misma de «Dónde estás»).
        val diseno = grid("Diseño final", 200, 100, 5.0) { _, _ -> 2555.0 }
        val tn = grid("Terreno natural", 200, 100, 5.0, plano)
        val d = data(emptyList(), listOf(diseno, tn))
        val hit = LandQuery.tap(d, P(e0 + 60, n0 + 47), 1.0) { true }!!
        assertEquals("Cota del terreno: 2.562,95 m", hit.title)
        assertEquals(listOf("Superficie" to "Terreno natural"), hit.rows)
        // Si la del terreno no se ve, la otra.
        val curvasDiseno = LandLayers.contours(d, 0)
        val otra = LandQuery.tap(d, P(e0 + 60, n0 + 47), 1.0) { it == curvasDiseno }!!
        assertEquals("Cota del diseño: 2.555,00 m", otra.title)
        assertEquals(listOf("Superficie" to "Diseño final"), otra.rows)
    }

    /**
     * Revisión final de la 0.25.0: el índice de una superficie que no cupo en la memoria se recuerda vacío (sin cota del terreno) y no
     * se vuelve a armar en cada ubicación del GPS.
     */
    @Test fun indiceSinMemoria_seRecuerdaVacio_yNoSeVuelveAArmar() {
        val s = grid("Terreno natural", 20, 20, 5.0) { _, _ -> 2560.0 }
        var builds = 0
        val t = LandQuery.tin(s) { _, _ -> builds++; throw OutOfMemoryError("prueba") }
        assertNull(t.z(e0 + 12.0, n0 + 12.0))
        val again = LandQuery.tin(s) { x, tri -> builds++; LandQuery.buildTin(x, tri) }
        assertSame(t, again)
        assertEquals(1, builds)
        assertNull(LandQuery.surfaceZ(s, P(e0 + 12.0, n0 + 12.0)))
        // Otra superficie sana sí da su cota.
        assertEquals(2560.0, LandQuery.surfaceZ(grid("Otra", 20, 20, 5.0) { _, _ -> 2560.0 }, P(e0 + 12.0, n0 + 12.0))!!, 1e-9)
    }
}
