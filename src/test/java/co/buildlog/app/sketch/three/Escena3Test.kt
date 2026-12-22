package co.buildlog.app.sketch.three

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.dxfin.DxfLayer
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.Plan3
import co.buildlog.app.sketch.landxml.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** La escena de «Ver en 3D»: superficies, eje, secciones, corredor, tuberías, puntos y lo que no trae cota. Todo inventado. */
class Escena3Test {
    private val e0 = 4_880_000.0; private val n0 = 2_070_000.0
    /** Un plano inclinado: 2.560 en el origen y sube 1 m cada 100 m al este. */
    private fun ground(x: Double) = 2560 + (x - e0) / 100
    private fun surface(name: String = "Terreno natural") = LxSurface(name, "", doubleArrayOf(
        e0 - 50, n0 - 50, ground(e0 - 50), e0 + 250, n0 - 50, ground(e0 + 250), e0 + 250, n0 + 50, ground(e0 + 250), e0 - 50, n0 + 50, ground(e0 - 50)), intArrayOf(0, 1, 2, 0, 2, 3))
    private fun flat(sta0: Double, sta1: Double, z0: Double, z1: Double) = LxProfile("Rasante", true, doubleArrayOf(sta0, sta1), doubleArrayOf(z0, z1), DoubleArray(2), DoubleArray(2))
    private fun section(sta: Double, z: Double, half: Double = 5.0) = LxSection(sta, "", listOf(LxSectionSurf("Top", true, doubleArrayOf(-half, 0.0, half), doubleArrayOf(z - .1, z, z - .1))))
    private fun axis(secs: List<LxSection> = emptyList(), profs: List<LxProfile> = listOf(flat(1000.0, 1200.0, 2570.0, 2574.0)), pts: List<P> = listOf(P(e0, n0), P(e0 + 200, n0)), eqs: List<StaEq> = emptyList()) =
        LxAlignment("Eje 1", "", 1000.0, pts, eqs, profs, secs)
    private fun data(al: List<LxAlignment> = emptyList(), su: List<LxSurface> = emptyList(), st: List<LxStruct> = emptyList(), pi: List<LxPipe> = emptyList(),
                     po: List<LxPoint> = emptyList(), li: List<LxLine> = emptyList()) = LandData(9377, "", "", al, su, st, pi, po, li)

    private fun Scene3.part(name: String) = parts.single { layers[it.layer].name == name }
    private fun Scene3.has(name: String) = parts.any { layers[it.layer].name == name }
    private fun Scene3.at(p: Part3, i: Int) = Triple(p.v[4 * i] + ox, p.v[4 * i + 1] + oy, p.v[4 * i + 2] + oz)
    private fun Scene3.zs(p: Part3) = (0 until p.vertices).map { at(p, it).third }

    @Test fun superficie_enSuSitio_yLaCotaTocada() {
        val s = LandScene.build(data(su = listOf(surface())))
        val p = s.part("Superficie Terreno natural")
        assertEquals(2, p.triangles); assertTrue(p.ramp); assertTrue(s.rampOn)
        val (x, y, z) = s.at(p, 1); assertEquals(e0 + 250, x, 1e-3); assertEquals(n0 - 50, y, 1e-3); assertEquals(2562.5, z, 1e-3)
        assertEquals(ground(e0 + 33), s.zAt(e0 + 33 - s.ox, n0 + 7 - s.oy) { true }!! + s.oz, 1e-3)
        assertNull(s.zAt(e0 + 900 - s.ox, 0.0) { true }); assertNull(s.zAt(e0 + 33 - s.ox, n0 + 7 - s.oy) { false })
        // Tocar: el píxel de un punto del terreno devuelve ese punto, también con la altura exagerada.
        for (ex in listOf(1.0, 5.0)) {
            val c = Camera3.open(s, 1080, 2000, ex); val o = DoubleArray(3)
            val px = e0 + 60 - s.ox; val py = n0 - 20 - s.oy; val pz = ground(e0 + 60) - s.oz
            c.project(px, py, pz, o)
            val h = Pick3.at(s, c, o[0], o[1], 20.0) { true }!!
            assertEquals(px, h.x, 0.01); assertEquals(py, h.y, 0.01); assertEquals(pz, h.z, 0.01); assertTrue(h.surface)
            assertNull(Pick3.at(s, c, 2.0, 2.0, 5.0) { true })
        }
    }

    @Test fun superficieDanada_soloLoBueno() {
        val g = surface()
        val s = LandScene.build(data(su = listOf(LxSurface("A", "", g.xyz + doubleArrayOf(Double.NaN, 0.0, 0.0), intArrayOf(0, 1, 2, 0, 1, 99, 0, 1, 4, -1, 2, 3, 2, 2, 3)))))
        assertEquals(1, s.part("Superficie A").triangles)
        assertTrue(s.parts.all { p -> p.v.all { it.isFinite() } })
    }

    @Test fun eje_aLaAlturaDeLaRasante_yFueraDeElla_laMasCercana() {
        val s = LandScene.build(data(al = listOf(axis()), su = listOf(surface())))
        val p = s.part(LandLayers.AXES)
        assertEquals(2570.0, s.at(p, 0).third, 1e-3); assertEquals(2574.0, s.at(p, p.vertices - 1).third, 1e-3)
        assertTrue("sigue la rasante cada 5 m", p.vertices >= 40)
        assertEquals(1, (0 until p.vertices).count { p.v[4 * it + 3] < 0 })
        val k = s.labels.first { it.text == "K1+100" }
        assertEquals(e0 + 100, k.x + s.ox, 1e-2); assertEquals(2572.0, k.z + s.oz, 1e-2)
        // Sin rasante, el terreno.
        val t = LandScene.build(data(al = listOf(axis(profs = emptyList())), su = listOf(surface())))
        assertEquals(ground(e0 + 200), t.zs(t.part(LandLayers.AXES)).last(), 1e-3)
    }

    @Test fun abscisas_conEcuacion_lasQueSeMuestran() {
        val s = LandScene.build(data(al = listOf(axis(eqs = listOf(StaEq(1100.0, 1150.0, 1100.0))))))
        val k = s.labels.first { it.text == "K1+200" }
        assertEquals(e0 + 150, k.x + s.ox, 1e-2)
    }

    @Test fun seccion_perpendicular_yALaDerechaDelEje() {
        val s = LandScene.build(data(al = listOf(axis(listOf(section(1050.0, 2571.0))))))
        val p = s.part(LandScene.SECTIONS_DESIGN)
        val (x, y, z) = s.at(p, 2)
        // El eje va al este: la derecha es el sur.
        assertEquals(e0 + 50, x, 1e-3); assertEquals(n0 - 5, y, 1e-3); assertEquals(2570.9, z, 1e-3)
        assertFalse(s.has(LandScene.CORRIDOR))
    }

    @Test fun corredor_uneSeccionesSeguidas_yNoLasSeparadas() {
        val secs = listOf(1000.0, 1020.0, 1040.0, 1150.0, 1170.0).map { section(it, 2570 + (it - 1000) / 50) }
        val s = LandScene.build(data(al = listOf(axis(secs))))
        val p = s.part(LandScene.CORRIDOR)
        assertEquals(3 * 4, p.triangles)
        // Ningún triángulo cruza el hueco de 110 m.
        for (t in 0 until p.triangles) { val xs = (0 until 3).map { p.v[4 * p.idx!![3 * t + it]] }; assertTrue(xs.max() - xs.min() <= 20.01f) }
        assertTrue(s.notes.any { "1 tramo sin unir" in it })
        // El área en planta: 3 tramos de 20 × 10 m.
        assertEquals(600.0, area(p), 0.5)
        // A media distancia, la cota de la mitad.
        val h = Scene3(s.ox, s.oy, s.oz, s.layers, listOf(Part3(p.layer, p.kind, p.v, p.idx, true)), emptyList(), emptyList())
        assertEquals(2570.2, h.zAt(e0 + 10 - s.ox, n0 - s.oy) { true }!! + s.oz, 1e-2)
    }

    private fun area(p: Part3): Double = (0 until p.triangles).sumOf { t ->
        val a = 4 * p.idx!![3 * t]; val b = 4 * p.idx[3 * t + 1]; val c = 4 * p.idx[3 * t + 2]; val v = p.v
        kotlin.math.abs(((v[b] - v[a]).toDouble() * (v[c + 1] - v[a + 1]) - (v[b + 1] - v[a + 1]).toDouble() * (v[c] - v[a])) / 2)
    }

    @Test fun corredor_enCurva_sigueElEje() {
        val r = 50.0
        val pts = (0..90).map { val a = Math.toRadians(it.toDouble()); P(e0 + r * sin(a), n0 + r * cos(a)) }
        val len = pts.zipWithNext().sumOf { (a, b) -> (b - a).len() }
        val secs = listOf(1000.0, 1000 + len / 3, 1000 + 2 * len / 3, 1000 + len).map { section(it, 2570.0) }
        val s = LandScene.build(data(al = listOf(axis(secs, listOf(flat(1000.0, 1100.0, 2570.0, 2570.0)), pts))))
        val p = s.part(LandScene.CORRIDOR)
        // Todos los puntos quedan entre los dos bordes (a 45 y 55 m del centro), no en la cuerda.
        for (i in 0 until p.vertices) { val (x, y, _) = s.at(p, i); assertTrue(hypot(x - e0, y - n0) in 44.9..55.1) }
        assertTrue(p.vertices > 40)
    }

    @Test fun parejas_deSeccionesDistintas_deBordeABorde() {
        fun row(vararg o: Double) = Corridor3.row(LxSectionSurf("", true, o, DoubleArray(o.size)))!!
        assertEquals(listOf(0, 0, 1, 1, 2, 2), Corridor3.pairs(row(-5.0, 0.0, 5.0), row(-6.0, 0.0, 7.0)).toList())
        val a = row(-5.0, 0.0, 5.0); val b = row(-9.0, -7.0, -3.0, 0.0, 4.0, 8.0); val m = Corridor3.pairs(a, b)
        assertEquals(0, m[0]); assertEquals(0, m[1]); assertEquals(2, m[m.size - 2]); assertEquals(5, m[m.size - 1])
        for (k in 2 until m.size) assertTrue(m[k] - m[k - 2] in 0..1)
        // El eje de una va con el eje de la otra.
        assertTrue((0 until m.size / 2).any { m[2 * it] == 1 && m[2 * it + 1] == 3 })
        // De derecha a izquierda en el archivo, con un dato dañado: igual.
        val c = Corridor3.row(LxSectionSurf("", true, doubleArrayOf(5.0, Double.NaN, 0.0, -5.0), doubleArrayOf(1.0, 1.0, 2.0, 3.0)))!!
        assertEquals(listOf(-5.0, 0.0, 5.0), c.off.toList()); assertEquals(listOf(3.0, 2.0, 1.0), c.z.toList())
        assertNull(Corridor3.row(LxSectionSurf("", true, doubleArrayOf(1.0), doubleArrayOf(1.0))))
        assertEquals(44.0, Corridor3.gap(listOf(0.0, 20.0, 40.0, 60.0)), 1e-9); assertEquals(100.0, Corridor3.gap(listOf(0.0, 80.0, 160.0)), 1e-9)
    }

    @Test fun tuberiasYPozos_conSuTamanoYSuCota() {
        val st = listOf(LxStruct("P1", "", "", P(e0, n0), 2562.0, 2559.0, 1.2, mapOf("T1" to 2559.2)), LxStruct("P2", "", "", P(e0 + 60, n0), 2562.5, 2558.5, 1.2, emptyMap()),
            LxStruct("P3", "", "", P(e0 + 90, n0), null, null, null, emptyMap()))
        val pi = listOf(LxPipe("T1", "", "", "P1", "P2", P(e0, n0), P(e0 + 60, n0), 0.4, "", 2559.2, 2558.7, null), LxPipe("T2", "", "", null, null, P(e0, n0), P(e0, n0 + 9), 0.4, "", null, null, null))
        val s = LandScene.build(data(st = st, pi = pi))
        val z = s.zs(s.part(LandLayers.PIPES)); assertEquals(2558.7, z.min(), 0.01); assertEquals(2559.6, z.max(), 0.01)
        val q = s.zs(s.part(LandLayers.STRUCTS)); assertEquals(2558.5, q.min(), 1e-3); assertEquals(2562.5, q.max(), 1e-3)
        assertTrue(s.notes.any { it.startsWith("1 tubo no trae cotas") }); assertTrue(s.notes.any { it.startsWith("1 pozo no trae") })
        assertEquals(listOf("P1", "P2"), s.labels.map { it.text })
    }

    @Test fun tubo_redondoYDelRadioPedido() {
        val v = FArr(); val t = NArr()
        LandScene.tube(v, t, doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(3.0, 4.0, 5.0), 0.5, 8, 0x112233, true)
        // Cada punto del borde, a medio metro de la línea del tubo.
        val l = Math.sqrt(50.0)
        for (i in 0 until 16) {
            val p = doubleArrayOf(v.a[4 * i].toDouble(), v.a[4 * i + 1].toDouble(), v.a[4 * i + 2].toDouble()); val k = (p[0] * 3 + p[1] * 4 + p[2] * 5) / l
            assertEquals(0.5, Math.sqrt(p.sumOf { it * it } - k * k), 1e-4)
        }
        assertEquals(24, t.n / 3); assertTrue(t.done().all { it < v.n / 4 })
        val n = v.n; LandScene.tube(v, t, DoubleArray(3), DoubleArray(3), 1.0, 8, 0, true); assertEquals(n, v.n)
    }

    @Test fun puntosYLineas_sinCota_seApoyanEnElTerreno() {
        val s = LandScene.build(data(su = listOf(surface()), po = listOf(LxPoint("1", "", "", P(e0 + 50, n0), null), LxPoint("2", "", "", P(e0 + 50, n0), 2580.0), LxPoint("3", "", "", P(e0 + 70, n0), 0.0),
            LxPoint("4", "", "", P(e0 + 900, n0), null)), li = listOf(LxLine("L", true, listOf(P(e0, n0), P(e0 + 100, n0)), null), LxLine("R", false, listOf(P(e0, n0), P(e0 + 100, n0)), doubleArrayOf(2575.0, 2576.0)))))
        assertEquals(listOf(2560.5, 2580.0, 2560.7), s.zs(s.part(LandLayers.POINTS)).map { Math.round(it * 1000) / 1000.0 })
        val z = s.zs(s.part(LandLayers.PARCELS)); assertTrue(z.size >= 20); assertEquals(2560.0, z.first(), 1e-3); assertEquals(2561.0, z.last(), 1e-3)
        assertEquals(listOf(2575.0, 2576.0), s.zs(s.part(LandLayers.LINES)).map { Math.round(it * 1000) / 1000.0 })
        assertTrue(s.notes.any { it.startsWith("1 punto no trae cota") })
    }

    @Test fun sinNingunaCota_todoAlMismoNivel_yVacio() {
        val s = LandScene.build(data(al = listOf(axis(profs = emptyList()))))
        assertTrue(s.zs(s.part(LandLayers.AXES)).all { it == 0.0 }); assertTrue(s.notes.single().startsWith("El archivo no trae cotas"))
        assertTrue(LandScene.build(data()).isEmpty)
    }

    @Test(expected = CancellationException::class) fun cancelar() { LandScene.build(data(su = listOf(surface()))) { true } }

    @Test fun loSueltoLejos_noAlejaLaVista() {
        val g = surface(); val xyz = DoubleArray(3 * 2500) { val i = it / 3; when (it % 3) { 0 -> e0 + i % 50; 1 -> n0 + i / 50; else -> 2560.0 + i % 7 } }
        val s = LandScene.build(data(su = listOf(LxSurface("A", "", xyz, intArrayOf(0, 1, 51))), po = listOf(LxPoint("lejos", "", "", P(e0 + 90_000, n0), 2561.0))))
        assertTrue(s.box.x1 - s.box.x0 < 100); assertTrue(s.full.x1 - s.full.x0 > 80_000); assertNotNull(g)
    }

    // ---------- DXF y DWG ----------

    private fun plan(face: FloatArray, faceL: IntArray, line: FloatArray, start: IntArray, lineL: IntArray, oz: Double = 2560.0) =
        Plan3(e0, n0, oz, face, faceL, IntArray(faceL.size) { 0x8DAA6B }, faceL.size, line, start, lineL, IntArray(lineL.size) { 0xFFFFFF }, lineL.size)
    private val ls = listOf(DxfLayer("0", 0, false, false), DxfLayer("TERRENO", 0, false, false), DxfLayer("VIEJO", 0, true, false))

    @Test fun dxf_porCapa_yLoQueVaANivelCeroAparte() {
        val d = plan(floatArrayOf(0f, 0f, 0f, 10f, 0f, 1f, 0f, 10f, 2f), intArrayOf(1),
            floatArrayOf(0f, 0f, 3f, 5f, 5f, 4f, 0f, 0f, -2560f, 9f, 9f, -2560f, 1f, 1f, 1f, 2f, 2f, 2f), intArrayOf(0, 2, 4, 6), intArrayOf(0, 0, 2))
        val s = PlanScene.build(d, ls) { it.visible }
        assertEquals(1, s.part("TERRENO").triangles); assertTrue(s.part("TERRENO").ramp)
        assertEquals(listOf(2563.0, 2564.0), s.zs(s.part("0")))
        val z = s.part(PlanScene.NO_Z); assertFalse(s.layers[z.layer].on); assertEquals(2, z.vertices)
        assertFalse(s.layers[s.part("VIEJO").layer].on)
        assertTrue(s.notes.single().startsWith("Hay partes del plano sin cota")); assertTrue(s.box.z0 >= 0)
        assertTrue(s.part("0").v[3] < 0 && s.part("0").v[7] >= 0)
    }

    @Test fun dxf_plano_seVeIgual_yLoDice() {
        val s = PlanScene.build(plan(FloatArray(0), IntArray(0), floatArrayOf(0f, 0f, 0f, 5f, 5f, 0f), intArrayOf(0, 2), intArrayOf(0), 0.0), ls) { it.visible }
        assertTrue(s.has("0")); assertTrue(s.notes.single().startsWith("Este plano no trae alturas")); assertFalse(s.hasSurface)
        assertTrue(PlanScene.build(plan(FloatArray(0), IntArray(0), FloatArray(0), intArrayOf(0), IntArray(0)), ls) { true }.isEmpty)
    }

    @Test fun ubicacion_enMilimetrosYGirado() {
        // Un plano en mm girado 90° y puesto en Bogotá: x del plano = norte, y la cota también pasa a metros.
        val f = Fit(P(e0, n0), P(e0 + 10, n0 + 20), 0.0, 0.001)
        val s = PlanScene.build(plan(FloatArray(0), IntArray(0), floatArrayOf(0f, 0f, 0f, 5000f, 0f, 2000f), intArrayOf(0, 2), intArrayOf(0), 1000.0), ls) { true }.placed(f, Scene3.units(f.scale))
        val (x, y, z) = s.at(s.part("0"), 1)
        assertEquals(e0 + 10, x, 1e-3); assertEquals(n0 + 25, y, 1e-3); assertEquals(3.0, z, 1e-3)
    }

    @Test fun tocarUnaLinea_daLaCotaDelTramo_yNoLaQueEstaDetras() {
        val line = Part3(0, Kind3.LINES, floatArrayOf(-50f, 0f, 0f, Part3.start(0), 50f, 0f, 10f, 0f))
        val s = Scene3(0.0, 0.0, 0.0, listOf(Layer3("L"), Layer3("S")), listOf(line), emptyList(), emptyList())
        val c = Camera3(0.0, 0.0, 5.0, 150.0, 60.0, 70.0, 1.0, 1000, 1000); val o = DoubleArray(3)
        c.project(20.0, 0.0, 7.0, o)
        val h = Pick3.at(s, c, o[0], o[1] + 4, 14.0) { true }!!
        assertEquals(7.0, h.z, 0.4); assertEquals(20.0, h.x, 4.0)
        // Con una pared delante, no.
        val e = c.eye(); val m = doubleArrayOf((e[0] + 20) / 2, e[1] / 2, (e[2] + 7) / 2)
        val wall = Part3(1, Kind3.TRIS, floatArrayOf((m[0] - 300).toFloat(), (m[1] + 300).toFloat(), m[2].toFloat(), 0f, (m[0] + 300).toFloat(), (m[1] + 300).toFloat(), m[2].toFloat(), 0f, m[0].toFloat(), (m[1] - 600).toFloat(), m[2].toFloat(), 0f))
        val w = Scene3(0.0, 0.0, 0.0, s.layers, listOf(line, wall), emptyList(), emptyList())
        assertEquals(1, Pick3.at(w, c, o[0], o[1] + 4, 14.0) { true }!!.layer)
    }

    // ---------- de la revisión final de la 0.26.0 ----------
    @Test(timeout = 5000) fun ecuacionDanada_noRecorreSinFin() {
        for (ahead in listOf(1e12, 1e300, -1e12, 9e8)) {
            val a = axis(eqs = listOf(StaEq(1100.0, ahead, 1100.0)))
            val m = LandScene.marks(a, 200.0, 10.0)
            assertTrue("$ahead: ${m.size}", m.size in 10..22); assertTrue(m.all { it.first in 999.9..1200.1 })
            assertFalse(LandScene.build(data(al = listOf(a))).isEmpty)
        }
    }

    @Test fun abscisasConEcuacion_mismasParejasQueElEje() {
        val a = axis(eqs = listOf(StaEq(1095.0, 2000.0, 1095.0)))
        val m = LandScene.marks(a, 200.0, 10.0)
        assertEquals(10, m.count { it.second < 1100 }); assertEquals(11, m.count { it.second >= 2000 })
        for ((sta, show) in m) assertEquals(show, a.shown(sta), 1e-6)
    }

    @Test fun ubicadoConLaEscalaDeOtroSistema_laCotaNoCambia() {
        val s = LandScene.build(data(su = listOf(surface())))
        val z = s.part("Superficie Terreno natural").let { s.at(it, 1).third }
        val q = s.placed(Fit(P(e0, n0), P(e0 + 10, n0 + 20), 0.9994, 0.0))
        assertEquals(z, q.at(q.part("Superficie Terreno natural"), 1).third, 1e-3)
    }

    @Test fun unidades_porLaEscala_yNoPorElEstirado() {
        assertEquals(1.0, Scene3.units(0.9994), 0.0); assertEquals(1.0, Scene3.units(1.05), 0.0)
        assertEquals(0.001, Scene3.units(0.0009994), 0.0); assertEquals(0.01, Scene3.units(0.01), 0.0); assertEquals(0.3048, Scene3.units(0.3048), 0.0)
        assertEquals("estirado al doble, en milímetros", 0.001, Scene3.units(0.002), 0.0); assertEquals(1.0, Scene3.units(0.5), 0.0)
        assertEquals("manda lo que declara el archivo", 0.3048, Scene3.units(0.5, 0.3048), 0.0)
    }

    @Test fun unPozoConFondoEnCero_noSeHundeHastaElCero() {
        val s = LandScene.build(data(su = listOf(surface()), st = listOf(LxStruct("P1", "", "", P(e0, n0), 2562.0, 0.0, 1.2, emptyMap())), po = listOf(LxPoint("1", "", "", P(e0 + 10, n0), 0.0))))
        assertTrue("${s.full.z0 + s.oz}", s.full.z0 + s.oz > 2500)
    }

    @Test fun obraANivelCero_seDibujaANivelCero() {
        val s = LandScene.build(data(po = listOf(LxPoint("1", "", "", P(e0, n0), 0.0), LxPoint("2", "", "", P(e0 + 10, n0), 5.0))))
        assertEquals(0.0, (s.full.z0 + s.oz).toDouble(), 1.0); assertTrue(s.notes.toString(), s.notes.none { "cota" in it })
    }

    @Test fun loApagadoQueSePrende_entraEnLaVista() {
        val far = Part3(1, Kind3.LINES, floatArrayOf(0f, 0f, -2550f, -1f, 100f, 0f, -2550f, 1f), null)
        val near = Part3(0, Kind3.LINES, floatArrayOf(0f, 0f, 0f, -1f, 100f, 100f, 5f, 1f), null)
        val s = Scene3(0.0, 0.0, 0.0, listOf(Layer3("A"), Layer3("B", on = false)), listOf(near, far), emptyList(), emptyList())
        assertEquals(0f, s.full.z0); assertEquals(0f, s.full { it == 0 }.z0)
        assertEquals(-2550f, s.full { true }.z0); assertEquals(5f, s.full { true }.z1); assertEquals(-2550f, s.box { it == 1 }.z1)
        assertEquals("nada prendido: lo de abrir", s.full, s.full { false })
        assertTrue(Camera3.far(s.full { true }) > Camera3.far(s.full))
    }

    @Test fun terrenoTransparente_seTocaLoEnterrado() {
        val top = Part3(0, Kind3.TRIS, floatArrayOf(-50f, -50f, 5f, 0f, 50f, -50f, 5f, 0f, 0f, 80f, 5f, 0f), null, true)
        val tube = Part3(1, Kind3.LINES, floatArrayOf(-10f, 0f, 0f, -1f, 10f, 0f, 0f, 1f), null)
        val s = Scene3(0.0, 0.0, 0.0, listOf(Layer3("T"), Layer3("Tubo")), listOf(top, tube), emptyList(), emptyList())
        val c = Camera3.open(s, 1000, 1000); val o = DoubleArray(3); c.project(0.0, 0.0, 0.0, o)
        assertEquals(0, Pick3.at(s, c, o[0], o[1], 14.0) { true }!!.layer)
        assertEquals(1, Pick3.at(s, c, o[0], o[1], 14.0, glass = true) { true }!!.layer)
        assertEquals("sin nada debajo, el terreno", 0, Pick3.at(s, c, o[0], o[1] - 200, 14.0, glass = true) { true }?.layer ?: 0)
    }

    @Test fun lineaLarguisimaSinCota_paraAntesDeLlenarLaMemoria() {
        val zig = List(20_000) { P(e0 + if (it % 2 == 0) 0.0 else 10_000.0, n0 + it * 0.01) }
        val s = LandScene.build(data(su = listOf(surface()), li = listOf(LxLine("L", false, zig, null))))
        assertTrue(s.parts.sumOf { it.vertices } < 1_600_000)
    }

    @Test fun planoLeidoAMedias_loDice() {
        val pl = plan(FloatArray(0), IntArray(0), floatArrayOf(0f, 0f, 1f, 5f, 0f, 2f), intArrayOf(0, 2), intArrayOf(0), 0.0)
        val ls = listOf(DxfLayer("A", 0, false, false))
        assertTrue(PlanScene.build(pl, ls, cut = true) { true }.notes.size > PlanScene.build(pl, ls) { true }.notes.size)
    }
}
