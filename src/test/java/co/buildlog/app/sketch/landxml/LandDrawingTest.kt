package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.dxfin.DArr
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfText
import co.buildlog.app.sketch.dxfin.LineStyle
import co.buildlog.app.sketch.dxfin.PlanMissing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * El dibujo de un LandXML (0.25.0): capas y cuentas, ejes con abscisas (y ecuaciones), curvas de nivel, colores por cota, topes
 * y datos dañados. Coordenadas de ejemplo en Bogotá (Origen Nacional), nombres inventados.
 */
class LandDrawingTest {
    private val e0 = 4_880_000.0
    private val n0 = 2_070_000.0

    private fun data(
        alignments: List<LxAlignment> = emptyList(), surfaces: List<LxSurface> = emptyList(), structs: List<LxStruct> = emptyList(),
        pipes: List<LxPipe> = emptyList(), points: List<LxPoint> = emptyList(), lines: List<LxLine> = emptyList(),
        notShown: Map<String, Int> = emptyMap(), warnings: List<String> = emptyList(),
    ) = LandData(9377, "MAGNA-SIRGAS / Origen-Nacional", "Prueba", alignments, surfaces, structs, pipes, points, lines, notShown, warnings)

    /** Una superficie en rejilla de [n] × [n] vértices cada [step] m desde (e0, n0), con la cota [z] (dx, dy desde la esquina). */
    private fun grid(n: Int, step: Double, name: String = "Terreno natural", z: (Double, Double) -> Double): LxSurface {
        val xyz = DoubleArray(n * n * 3)
        for (j in 0 until n) for (i in 0 until n) {
            val k = j * n + i
            val dx = i * step; val dy = j * step
            xyz[3 * k] = e0 + dx; xyz[3 * k + 1] = n0 + dy; xyz[3 * k + 2] = z(dx, dy)
        }
        val tri = IntArray((n - 1) * (n - 1) * 6)
        var t = 0
        for (j in 0 until n - 1) for (i in 0 until n - 1) {
            val a = j * n + i; val b = a + 1; val c = a + n; val d = c + 1
            tri[t++] = a; tri[t++] = b; tri[t++] = d
            tri[t++] = a; tri[t++] = d; tri[t++] = c
        }
        return LxSurface(name, "", xyz, tri)
    }

    private fun axis(name: String, len: Double, eqs: List<StaEq> = emptyList(), start: Double = 0.0) =
        LxAlignment(name, "", start, listOf(P(e0, n0), P(e0 + len, n0)), eqs, emptyList(), emptyList())

    private fun DxfDrawing.layer(name: String) = layers.indexOfFirst { it.name == name }
    private fun DxfDrawing.polys(name: String): List<Int> { val l = layer(name); return (0 until lines.count).filter { lines.layer[it] == l } }
    private fun DxfDrawing.textsOn(name: String): List<DxfText> { val l = layer(name); return texts.filter { it.layer == l } }
    private fun DxfDrawing.closed(i: Int) = lines.size(i) >= 3 && lines.x(i, 0) == lines.x(i, lines.size(i) - 1) && lines.y(i, 0) == lines.y(i, lines.size(i) - 1)

    /** Todo lo dibujado tiene coordenadas de verdad y cabe en los topes. */
    private fun sane(d: DxfDrawing, lim: DxfLimits = DxfLimits()) {
        for (k in 0 until d.lines.vertices) assertTrue(d.lines.xy[2 * k].isFinite() && d.lines.xy[2 * k + 1].isFinite())
        for (k in 0 until d.points.count) assertTrue(d.points.xy[2 * k].isFinite() && d.points.xy[2 * k + 1].isFinite())
        for (t in d.texts) assertTrue(t.x.isFinite() && t.y.isFinite() && t.rot.isFinite() && t.layer in d.layers.indices)
        for (i in 0 until d.lines.count) assertTrue(d.lines.layer[i] in d.layers.indices)
        assertTrue(d.lines.count + d.points.count + d.texts.size <= lim.maxEntities)
        assertTrue(d.lines.vertices + d.points.count <= lim.maxVertices)
        assertTrue(d.texts.size <= lim.maxTexts)
        for (l in d.layers) assertTrue(l.count > 0)
    }

    @Test fun capasYCuentas_soloLasQueTienenAlgo() {
        val surf = grid(11, 10.0) { dx, _ -> 2550.3 + 0.19 * dx }
        val d = LandDrawing.build(data(
            alignments = listOf(axis("Eje 1", 250.0)),
            surfaces = listOf(surf),
            structs = listOf(LxStruct("PZ-1", "Red de prueba", "", P(e0 + 10, n0 + 10), 2560.0, 2557.0, null, emptyMap())),
            pipes = listOf(LxPipe("T-1", "Red de prueba", "", "PZ-1", null, P(e0 + 10, n0 + 10), P(e0 + 50, n0 + 10), 0.3, "PVC", null, null, null)),
            lines = listOf(LxLine("Lote 1", true, listOf(P(e0, n0), P(e0 + 20, n0), P(e0 + 20, n0 + 20)), null),
                LxLine("Borde", false, listOf(P(e0, n0 + 5), P(e0 + 30, n0 + 5)), null)),
        ))
        sane(d)
        assertEquals(listOf("Ejes", "Ejes - abscisas", "Superficie Terreno natural - curvas", "Superficie Terreno natural - colores",
            "Tuberías", "Pozos y estructuras", "Parcelas", "Líneas de rasgo"), d.layers.map { it.name })
        assertEquals(-1, d.layer(LandLayers.POINTS)) // sin puntos, sin capa
        assertTrue(d.layers.first { it.name.endsWith("- colores") }.off)
        assertTrue(d.layers.filter { !it.name.endsWith("- colores") }.all { it.visible })
        assertEquals(1, d.layers[d.layer("Ejes")].count)
        assertEquals(200, d.layers[d.layer("Superficie Terreno natural - colores")].count)
        assertEquals(1, d.polys("Tuberías").size)
        assertEquals(2, d.layers[d.layer("Pozos y estructuras")].count) // el círculo y su nombre
        assertEquals("PZ-1", d.textsOn("Pozos y estructuras").single().s)
        // La parcela, cerrada; la línea de rasgo, abierta.
        assertTrue(d.closed(d.polys("Parcelas").single()))
        assertFalse(d.closed(d.polys("Líneas de rasgo").single()))
        assertEquals("Lote 1", d.textsOn("Parcelas").single().s)
        // El círculo del pozo: de 1,2 m si no trae su tamaño.
        val c = d.polys("Pozos y estructuras").single()
        assertEquals(0.6, kotlin.math.hypot(d.lines.x(c, 0) - (e0 + 10), d.lines.y(c, 0) - (n0 + 10)), 1e-9)
        assertEquals("LandXML", d.info.version)
        assertEquals(1, d.info.counts["Ejes"]); assertEquals(1, d.info.counts["Superficies"]); assertEquals(200, d.info.counts["Triángulos"])
        assertEquals(1, d.info.counts["Tubos"]); assertEquals(1, d.info.counts["Parcelas"]); assertEquals(1, d.info.counts["Líneas de rasgo"])
        assertNull(d.info.counts["Puntos"])
        assertNull(d.info.limit)
        assertNotNull(d.geo)
    }

    @Test fun losDatosVanEnElDibujo_ySinSistemaNoHayGeodata() {
        val src = data(alignments = listOf(axis("Eje 1", 100.0)))
        assertSame(src, LandDrawing.build(src).land)
        val sin = LandData(null, null, "", src.alignments, emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertNull(LandDrawing.build(sin).geo)
    }

    @Test fun eje_marcasCada20_rotulosCada100_comienzoYFinal_yElNombre() {
        val d = LandDrawing.build(data(alignments = listOf(axis("Eje 1", 250.0))))
        sane(d)
        // Marcas en 0 (comienzo), 20, 40… 240 y 250 (final).
        assertEquals(14, d.polys(LandLayers.STATIONS).size)
        val labels = d.textsOn(LandLayers.STATIONS).map { it.s }
        assertEquals(listOf("Eje 1", "K0+000", "K0+250", "K0+100", "K0+200"), labels)
        // La de 100 m es larga (4 m), perpendicular al eje; la de 20 m, corta (2 m).
        val ticks = d.polys(LandLayers.STATIONS).map { d.lines.pts(it) }
        val at100 = ticks.single { abs(it[0].x - (e0 + 100)) < 1e-9 }
        assertEquals(P(e0 + 100, n0 - 2), at100[0]); assertEquals(P(e0 + 100, n0 + 2), at100[1])
        val at20 = ticks.single { abs(it[0].x - (e0 + 20)) < 1e-9 }
        assertEquals(2.0, at20[1].y - at20[0].y, 1e-9)
        // Los rótulos de abscisa no quedan de cabeza.
        for (t in d.textsOn(LandLayers.STATIONS)) assertTrue(t.rot > -90.0001 && t.rot <= 90.0001)
        assertEquals(2.0, d.textsOn(LandLayers.STATIONS).first { it.s == "K0+100" }.h, 1e-9)
    }

    @Test fun eje_conEcuacion_marcasYRotulosConLaAbscisaMostrada() {
        // En la interna 120 la abscisa salta a 200: de ahí en adelante se marca 220, 240… y el final es K0+330.
        val d = LandDrawing.build(data(alignments = listOf(axis("Vía de prueba", 250.0, listOf(StaEq(120.0, 200.0, 120.0))))))
        sane(d)
        val labels = d.textsOn(LandLayers.STATIONS).map { it.s }
        assertEquals(listOf("Vía de prueba", "K0+000", "K0+120 = K0+200", "K0+330", "K0+100", "K0+300"), labels)
        // 20…100 antes de la ecuación, 220…320 después, más comienzo, ecuación y final.
        assertEquals(5 + 6 + 3, d.polys(LandLayers.STATIONS).size)
        // K0+300 va en la interna 220 (a 220 m del comienzo).
        val ticks = d.polys(LandLayers.STATIONS).map { d.lines.pts(it) }
        val t300 = d.textsOn(LandLayers.STATIONS).first { it.s == "K0+300" }
        assertEquals(e0 + 220, t300.x, 1e-9)
        assertTrue(ticks.any { abs(it[0].x - (e0 + 220)) < 1e-9 && abs(it[1].y - it[0].y - 4.0) < 1e-9 })
        // Abscisa inicial que no es redonda: el comienzo lleva sus centímetros.
        val d2 = LandDrawing.build(data(alignments = listOf(axis("Eje 2", 50.0, start = 1012.35))))
        assertEquals(listOf("Eje 2", "K1+012,35", "K1+062,35"), d2.textsOn(LandLayers.STATIONS).map { it.s })
    }

    @Test fun eje_conEcuacionYAbscisaInicialDistintaDeCero() {
        // Empieza en la interna 1.000; en la 1.120 la abscisa salta a 1.200.
        val d = LandDrawing.build(data(alignments = listOf(axis("Eje 3", 250.0, listOf(StaEq(1120.0, 1200.0, 1120.0)), start = 1000.0))))
        sane(d)
        val t = d.textsOn(LandLayers.STATIONS)
        assertEquals(listOf("Eje 3", "K1+000", "K1+120 = K1+200", "K1+330", "K1+100", "K1+300"), t.map { it.s })
        assertEquals(e0 + 120, t.first { it.s.startsWith("K1+120") }.x, 1e-9)
        assertEquals(e0 + 220, t.first { it.s == "K1+300" }.x, 1e-9)
        assertEquals(5 + 6 + 3, d.polys(LandLayers.STATIONS).size)
        // Una ecuación antes del comienzo también vale: la interna 1.000 se muestra como 2.000 + 500.
        val d2 = LandDrawing.build(data(alignments = listOf(axis("Eje 4", 50.0, listOf(StaEq(500.0, 2000.0, 500.0)), start = 1000.0))))
        assertEquals(listOf("Eje 4", "K2+500", "K2+550"), d2.textsOn(LandLayers.STATIONS).map { it.s })
    }

    @Test fun dosSuperficies_lasMaestrasDeLasDosAntesQueLasDemasCurvas() {
        val a = grid(101, 2.0, "Terreno natural") { dx, dy -> 2575.0 + 20 * sin(dx / 40) * cos(dy / 30) }
        val b = grid(101, 2.0, "Rasante") { dx, dy -> 2565.0 + 15 * cos(dx / 35) * sin(dy / 45) }
        val src = data(surfaces = listOf(a, b))
        val ca = LandLayers.contours(src, 0); val cb = LandLayers.contours(src, 1)
        fun DxfDrawing.masters(name: String) = polys(name).filter { LineStyle.lw(lines.style(it)) > LineStyle.LW_DEFAULT }
        val all = LandDrawing.build(src)
        assertNull(all.info.limit)
        val mA = all.masters(ca); val mB = all.masters(cb)
        val mVerts = (mA + mB).sumOf { all.lines.size(it) }
        assertTrue(all.polys(ca).sumOf { all.lines.size(it) } - mA.sumOf { all.lines.size(it) } > 500)
        // Caben las maestras de las dos y casi nada más: antes, las demás curvas de la primera dejaban sin maestras a la segunda.
        val lim = DxfLimits(maxVertices = mVerts + 50)
        val d = LandDrawing.build(src, lim)
        sane(d, lim)
        assertEquals(mA.size, d.masters(ca).size)
        assertEquals(mB.size, d.masters(cb).size)
        assertTrue(d.polys(ca).size < all.polys(ca).size)
        assertEquals("La superficie «Terreno natural» es muy grande para este teléfono: se ven solo las curvas de nivel de cada 5 m.", d.info.limit)
        assertTrue(d.info.warnings.any { it.startsWith("La superficie «Rasante» es muy grande para este teléfono: se ven solo las curvas de nivel de cada") })
        assertTrue(d.info.warnings.any { it == "La superficie «Rasante» es muy grande para este teléfono: no se dibujaron sus colores por cota." })
    }

    /** Los bytes que ha reservado este hilo (−1 si la máquina no lo sabe): por reflexión, porque las pruebas compilan con android.jar. */
    private fun allocated(): Long = try {
        val mx = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val api = Class.forName("com.sun.management.ThreadMXBean")
        if (!api.isInstance(mx)) -1L
        else api.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType).invoke(mx, Thread.currentThread().id) as Long
    } catch (e: Exception) { -1L }

    @Test fun superficieSobreElTope_seSaltaConSuAviso_sinReservarMemoria() {
        val lim = DxfLimits(maxVertices = 600_000)
        val n = LandDrawing.maxTriangles(lim) + 1
        assertEquals(600_001, n)
        // Triángulos sanos (todos el mismo): sin el tope, su mapa de lados pediría unos 20 MB.
        val tri = IntArray(3 * n) { it % 3 }
        val big = LxSurface("Terreno grande", "", doubleArrayOf(e0, n0, 2550.0, e0 + 10, n0, 2551.0, e0, n0 + 10, 2552.0), tri)
        val small = grid(11, 10.0) { dx, _ -> 2550.3 + 0.19 * dx }
        val src = data(surfaces = listOf(big, small))
        val before = allocated()
        val seen = ArrayList<Int>()
        val d = LandDrawing.build(src, lim) { i, _ -> seen += i }
        val bytes = allocated()
        // La grande no se arma en ninguna pasada, y en todo el dibujo se reserva poco (si la máquina lo sabe medir).
        assertTrue(seen.isNotEmpty() && seen.all { it == 1 })
        if (before >= 0 && bytes >= 0) assertTrue("reservó ${bytes - before} bytes", bytes - before < 16L shl 20)
        sane(d, lim)
        assertEquals(-1, d.layer(LandLayers.contours(src, 0)))
        assertEquals(-1, d.layer(LandLayers.colors(src, 0)))
        assertTrue(d.polys(LandLayers.contours(src, 1)).isNotEmpty())
        assertEquals("La superficie «Terreno grande» es muy grande para este teléfono (${PlanMissing.fmt(n)} triángulos): no se dibujaron " +
            "sus curvas de nivel ni sus colores por cota.", d.info.limit)
    }

    @Test fun sinMemoriaEnUnaSuperficie_seQuitaEntera_yLoDemasSigue() {
        val a = grid(11, 10.0, "Terreno natural") { dx, _ -> 2550.3 + 0.19 * dx }
        val b = grid(11, 10.0, "Rasante") { _, dy -> 2560.0 + 0.1 * dy }
        val src = data(surfaces = listOf(a, b), alignments = listOf(axis("Eje 1", 100.0)))
        // Se acaba la memoria con los colores de la primera, cuando sus curvas ya estaban dibujadas: se quitan también.
        val d = LandDrawing.build(src, DxfLimits()) { i, phase -> if (i == 0 && phase == 2) throw OutOfMemoryError("prueba") }
        sane(d)
        assertEquals(-1, d.layer(LandLayers.contours(src, 0)))
        assertEquals(-1, d.layer(LandLayers.colors(src, 0)))
        assertTrue(d.texts.none { it.s == "2552,5" }) // ni las cotas de sus maestras
        assertTrue(d.polys(LandLayers.contours(src, 1)).isNotEmpty())
        assertEquals(200, d.polys(LandLayers.colors(src, 1)).size)
        assertEquals(1, d.polys(LandLayers.AXES).size)
        assertEquals(200 + d.polys(LandLayers.contours(src, 1)).size + 1 + d.polys(LandLayers.STATIONS).size, d.lines.count)
        assertEquals("La superficie «Terreno natural» no cupo en la memoria del teléfono: no se dibujaron sus curvas de nivel ni sus " +
            "colores por cota.", d.info.limit)
        // Si se acaba en la primera pasada, igual.
        val d2 = LandDrawing.build(src, DxfLimits()) { i, phase -> if (i == 1 && phase == 0) throw OutOfMemoryError("prueba") }
        sane(d2)
        assertEquals(-1, d2.layer(LandLayers.contours(src, 1)))
        assertEquals(200, d2.polys(LandLayers.colors(src, 0)).size)
    }

    @Test fun curvasDeUnPlanoInclinado_numeroYCotasExactas_unaPolilineaPorCota() {
        // Cota de 2.550,3 a 2.569,3 de oeste a este: intervalo 0,5 m, 38 curvas rectas de norte a sur.
        val surf = grid(11, 10.0) { dx, _ -> 2550.3 + 0.19 * dx }
        val d = LandDrawing.build(data(surfaces = listOf(surf)))
        sane(d)
        val curves = d.polys(LandLayers.contours(data(surfaces = listOf(surf)), 0))
        assertEquals(38, curves.size)
        val expected = (5101..5138).map { it * 0.5 }
        val xs = curves.map { i ->
            val pts = d.lines.pts(i)
            assertEquals(2, pts.size) // recta: el simplificado deja solo las puntas
            assertEquals(pts[0].x, pts[1].x, 1e-6)
            assertEquals(100.0, abs(pts[1].y - pts[0].y), 1e-6)
            pts[0].x
        }.sorted()
        for ((x, z) in xs.zip(expected)) assertEquals(e0 + (z - 2550.3) / 0.19, x, 1e-6)
        // Maestras (cada 2,5 m) más gruesas y con su cota.
        val thick = curves.filter { LineStyle.lw(d.lines.style(it)) > LineStyle.LW_DEFAULT }
        assertEquals(7, thick.size)
        val cotas = d.textsOn(LandLayers.contours(data(surfaces = listOf(surf)), 0)).map { it.s }.sorted()
        assertEquals(listOf("2552,5", "2555", "2557,5", "2560", "2562,5", "2565", "2567,5"), cotas)
    }

    @Test fun planoConVerticesJustoEnLaCota_sinCurvasRepetidas() {
        // Cota 2.550 + dx/10: los vértices de cada columna caen justo en una curva (intervalo 0,2 m).
        val surf = grid(11, 10.0) { dx, _ -> 2550.0 + dx / 10 }
        val d = LandDrawing.build(data(surfaces = listOf(surf)))
        sane(d)
        val curves = d.polys(LandLayers.contours(data(surfaces = listOf(surf)), 0))
        // De 2.550,2 a 2.560,0: 50 cotas, una polilínea cada una (la de 2.550,0 es el borde de abajo: no corta nada).
        assertEquals(50, curves.size)
        val xs = curves.map { d.lines.x(it, 0) }.sorted()
        for (k in 1 until xs.size) assertTrue("curvas repetidas", xs[k] - xs[k - 1] > 1.0)
        assertEquals(e0 + 2.0, xs.first(), 1e-6) // la primera, en 2.550,2 (dx = 2)
        assertEquals(e0 + 100.0, xs.last(), 1e-6) // la última, en 2.560,0: el borde de arriba
    }

    @Test fun piramide_curvasCerradas() {
        // Cima en el centro (2.590) y bordes en 2.570: cuadrados cerrados alrededor de la cima, uno por cota.
        val surf = grid(21, 5.0) { dx, dy -> 2590.0 - 0.4 * maxOf(abs(dx - 50), abs(dy - 50)) }
        val d = LandDrawing.build(data(surfaces = listOf(surf)))
        sane(d)
        val curves = d.polys(d.layers.first { it.name.endsWith("- curvas") }.name)
        assertEquals(39, curves.size) // de 2.570,5 a 2.589,5 cada 0,5 m
        for (i in curves) assertTrue("abierta: ${d.lines.pts(i)}", d.closed(i))
    }

    @Test fun intervaloAutomatico_de20a60Curvas() {
        assertEquals(0.5, LandContours.interval(2550.3, 2569.3), 0.0)
        assertEquals(0.2, LandContours.interval(2550.0, 2560.0), 0.0)
        assertEquals(0.1, LandContours.interval(2550.0, 2551.0), 0.0) // casi plana: las que haya
        assertEquals(1.0, LandContours.interval(2550.0, 2600.0), 0.0)
        assertEquals(2.5, LandContours.interval(2500.0, 2620.0), 0.0)
        assertEquals(50.0, LandContours.interval(0.0, 2000.0), 0.0)
        assertEquals(100.0, LandContours.interval(0.0, 5000.0), 0.0)
        for (r in listOf(2.0, 2.9, 6.1, 12.1, 15.1, 30.1, 60.5, 121.0, 150.5, 301.0, 601.0, 1201.0, 1501.0, 2999.0)) {
            val s = LandContours.interval(2550.0, 2550.0 + r)
            val n = LandContours.count(2550.0, 2550.0 + r, s)
            assertTrue("rango $r: $n curvas cada $s", n in 20..60)
        }
        assertEquals(0.1, LandContours.interval(Double.NaN, 1.0), 0.0)
        assertEquals("2552,25", LandContours.label(2552.25, 0.25))
        assertEquals("2555", LandContours.label(2555.0, 5.0))
    }

    @Test fun coloresPorCota_rellenosYApagadosAlAbrir() {
        val surf = grid(11, 10.0) { dx, _ -> 2550.3 + 0.19 * dx }
        val d = LandDrawing.build(data(surfaces = listOf(surf)))
        val name = LandLayers.colors(data(surfaces = listOf(surf)), 0)
        assertTrue(d.layers[d.layer(name)].off)
        val fills = d.polys(name)
        assertEquals(200, fills.size)
        for (i in fills) {
            val st = d.lines.style(i)
            assertTrue(LineStyle.has(st, LineStyle.FILL) && LineStyle.has(st, LineStyle.NOLINE))
            assertEquals(4, d.lines.size(i)); assertTrue(d.closed(i))
        }
        // Lo más bajo (oeste) con el primer color de la rampa; lo más alto (este), con el último.
        val west = fills.minByOrNull { d.lines.x(it, 0) + d.lines.x(it, 1) + d.lines.x(it, 2) }!!
        val east = fills.maxByOrNull { d.lines.x(it, 0) + d.lines.x(it, 1) + d.lines.x(it, 2) }!!
        assertEquals(LandContours.RAMP.first(), d.lines.rgb[west])
        assertEquals(LandContours.RAMP.last(), d.lines.rgb[east])
        assertTrue(d.info.warnings.isEmpty())
    }

    /**
     * Revisión final de la 0.25.0: «Cancelar» corta también el armado del dibujo (superficie, curvas y colores), no solo la
     * lectura: no sale un dibujo que el usuario canceló.
     */
    @Test fun cancelar_cortaElArmadoDelDibujo() {
        val surf = grid(201, 1.0) { dx, dy -> 2560.0 + 0.05 * dx + 0.02 * dy } // 80.000 triángulos
        val d = data(alignments = listOf(axis("Eje 1", 100.0)), surfaces = listOf(surf))
        fun cancels(block: () -> Unit) = try { block(); false } catch (e: CancellationException) { true }
        assertTrue(cancels { LandDrawing.build(d, DxfLimits(), cancelled = { true }) })
        // A mitad: después de unas cuantas consultas (armando la superficie o ya en sus curvas).
        for (after in listOf(1, 2, 5, 20)) {
            var n = 0
            assertTrue("cancelado tras $after", cancels { LandDrawing.build(d, DxfLimits(), cancelled = { ++n > after }) })
        }
        // Cada parte larga lo mira por su cuenta.
        assertTrue(cancels { LandTin.of(surf, true) { true } })
        val tin = LandTin.of(surf, true)!!
        assertTrue(cancels { tin.contours(2561.0, 0.01, DArr(16), { true }) { true } })
        assertTrue(cancels { tin.grid(1.0, 200, 200, cancelled = { true }) })
        // Sin cancelar, el mismo dibujo sale entero.
        assertTrue(LandDrawing.build(d, DxfLimits(), cancelled = { false }).lines.count > 0)
    }

    @Test fun superficieDe400milTriangulos_conLosTopesDeFabrica_enMenosDe3Segundos() {
        val surf = grid(449, 2.0) { dx, dy -> 2575.0 + 20 * sin(dx / 90) * cos(dy / 70) }
        assertTrue(surf.nTri >= 400_000)
        val src = data(surfaces = listOf(surf), alignments = listOf(axis("Eje 1", 800.0)))
        val t0 = System.nanoTime()
        val d = LandDrawing.build(src)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("LandDrawing, ${surf.nTri} triángulos: $ms ms, ${d.lines.count} polilíneas, ${d.lines.vertices} vértices, ${d.texts.size} textos")
        assertTrue("tardó $ms ms", ms <= 3000)
        sane(d)
        val curves = d.polys(LandLayers.contours(src, 0))
        assertTrue(curves.size >= 20)
        // Los colores: en cuadros (no caben 400.000 rellenos), con su aviso, y no más de los que la vista pinta.
        val fills = d.polys(LandLayers.colors(src, 0))
        assertTrue(fills.isNotEmpty() && fills.size <= LandDrawing.MAX_COLOR_FILLS)
        assertTrue(d.info.warnings.any { it.contains("Terreno natural") && it.contains("cuadros de") })
        assertNull(d.info.limit) // nada quedó por fuera
        // Los cuadros cubren la superficie: el área pintada es casi la de la superficie (896 × 896 m).
        var area = 0.0
        for (i in fills) area += (d.lines.x(i, 1) - d.lines.x(i, 0)) * (d.lines.y(i, 2) - d.lines.y(i, 1))
        assertEquals(896.0 * 896.0, area, 896.0 * 896.0 * 0.02)
    }

    @Test fun topesChicos_primeroLoDeLaObra_luegoMaestras_yAvisos() {
        val surf = grid(101, 2.0) { dx, dy -> 2575.0 + 20 * sin(dx / 40) * cos(dy / 30) }
        val pts = (0 until 300).map { LxPoint("P-$it", "", "", P(e0 + it, n0 - 5), 2560.0) }
        val src = data(surfaces = listOf(surf), alignments = listOf(axis("Eje 1", 200.0)), points = pts)
        // Sin topes caben todas las curvas (y no se avisa nada); con estos, caben los puntos, el eje y las maestras, pero no todas
        // las curvas, y nada de colores.
        val all = LandDrawing.build(src)
        val allCurves = all.polys(LandLayers.contours(src, 0))
        assertNull(all.info.limit)
        val masters = allCurves.filter { LineStyle.lw(all.lines.style(it)) > LineStyle.LW_DEFAULT }
        val masterVerts = masters.sumOf { all.lines.size(it) }
        val workVerts = 300 + all.polys(LandLayers.AXES).sumOf { all.lines.size(it) } + all.polys(LandLayers.STATIONS).sumOf { all.lines.size(it) }
        assertTrue(allCurves.sumOf { all.lines.size(it) } > masterVerts + 500)
        val lim = DxfLimits(maxEntities = 1_500, maxVertices = workVerts + masterVerts + 100)
        val d = LandDrawing.build(src, lim)
        sane(d, lim)
        assertEquals(300, d.points.count)
        assertEquals(1, d.polys(LandLayers.AXES).size)
        val curves = d.polys(LandLayers.contours(src, 0))
        // Todas las maestras y ninguna otra completa: las maestras van primero.
        assertEquals(masters.size, curves.count { LineStyle.lw(d.lines.style(it)) > LineStyle.LW_DEFAULT })
        assertTrue(curves.size < allCurves.size)
        assertEquals(-1, d.layer(LandLayers.colors(src, 0)))
        // Lo primero que no cupo, en el límite; lo demás en los avisos.
        assertEquals("La superficie «Terreno natural» es muy grande para este teléfono: se ven solo las curvas de nivel de cada 5 m.", d.info.limit)
        assertTrue(d.info.warnings.any { it == "La superficie «Terreno natural» es muy grande para este teléfono: no se dibujaron sus colores por cota." })
        assertTrue(d.info.leftOut > 0)
        // Con topes aún más chicos no caben todos los puntos: se avisa cuántos quedaron por fuera.
        val lim2 = DxfLimits(maxEntities = 250, maxVertices = 100_000)
        val d2 = LandDrawing.build(src, lim2)
        sane(d2, lim2)
        assertTrue(d2.info.limit!!.startsWith("El archivo es muy grande para este teléfono: quedaron por fuera"))
        assertTrue(d2.info.limit!!.contains("puntos"))
        // Topes de textos: los nombres de los puntos que no caben se cuentan.
        val lim3 = DxfLimits(maxTexts = 10)
        val d3 = LandDrawing.build(data(points = pts), lim3)
        sane(d3, lim3)
        assertEquals(10, d3.texts.size)
        assertTrue(d3.info.limit!!.contains("290 textos"))
    }

    @Test fun datosVacios_sinCerrarse() {
        val d = LandDrawing.build(data())
        assertTrue(d.isEmpty); assertTrue(d.layers.isEmpty()); assertNull(d.info.limit)
        // Una superficie sin triángulos o con todo dañado tampoco.
        val bad = LxSurface("Rota", "", doubleArrayOf(Double.NaN, 1.0, 2.0, e0, n0, Double.POSITIVE_INFINITY, e0, n0, 2550.0),
            intArrayOf(0, 1, 2, 0, 1, 7, -1, 0, 1, 2, 2, 1, 0))
        val d2 = LandDrawing.build(data(surfaces = listOf(bad, LxSurface("Vacía", "", DoubleArray(0), IntArray(0)))))
        sane(d2); assertTrue(d2.isEmpty)
    }

    @Test fun datosRaros_NaN_indicesFuera_ejesCortos_sinCerrarse() {
        val good = grid(6, 10.0) { dx, dy -> 2560.0 + dx * 0.1 + dy * 0.05 }
        val xyz = good.xyz.copyOf()
        xyz[3 * 7 + 2] = Double.NaN // un vértice sin cota: sus triángulos no van
        xyz[3 * 8] = 1e300
        val tri = good.tri + intArrayOf(0, 1, 999, 0, -4, 2, 3, 3, 4, 5) // fuera, negativos, repetidos y uno a medias
        val src = data(
            surfaces = listOf(LxSurface("Terreno natural", "", xyz, tri)),
            alignments = listOf(
                LxAlignment("Un punto", "", 0.0, listOf(P(e0, n0)), emptyList(), emptyList(), emptyList()),
                LxAlignment("Con NaN", "", Double.NaN, listOf(P(e0, n0), P(Double.NaN, 0.0), P(e0 + 50, n0)), listOf(StaEq(Double.NaN, 5.0, 0.0)), emptyList(), emptyList()),
                LxAlignment("Enorme", "", 1e20, listOf(P(e0, n0), P(e0 + 30, n0)), emptyList(), emptyList(), emptyList()),
            ),
            structs = listOf(LxStruct("PZ-1", "", "", P(Double.NaN, n0), 1.0, 0.0, 1.0, emptyMap()),
                LxStruct("PZ-2", "", "", P(e0, n0), null, null, Double.NaN, emptyMap())),
            pipes = listOf(LxPipe("T-1", "", "", null, null, P(e0, Double.NaN), P(e0, n0), null, "", null, null, null)),
            points = listOf(LxPoint("P-1", "", "", P(Double.POSITIVE_INFINITY, n0), null)),
            lines = listOf(LxLine("", true, listOf(P(e0, n0), P(e0, n0)), null)),
        )
        val d = LandDrawing.build(src)
        sane(d)
        assertEquals(2, d.polys(LandLayers.AXES).size) // «Con NaN» y «Enorme»; el de un punto no
        assertEquals(1, d.polys(LandLayers.STRUCTS).size)
        assertTrue(d.polys(LandLayers.PIPES).isEmpty())
        assertEquals(0, d.points.count)
        assertTrue(d.polys(LandLayers.contours(src, 0)).isNotEmpty())
    }

    @Test fun datosAlAzar_nuncaSeCierra() {
        val rnd = java.util.Random(25)
        val weird = doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1e300, -1e300, 0.0, -0.0, 1e-300)
        fun num(base: Double, span: Double) = if (rnd.nextInt(20) == 0) weird[rnd.nextInt(weird.size)] else base + rnd.nextDouble() * span
        repeat(60) {
            val np = rnd.nextInt(60)
            val xyz = DoubleArray(np * 3 + rnd.nextInt(3)) { k -> when (k % 3) { 0 -> num(e0, 200.0); 1 -> num(n0, 200.0); else -> num(2550.0, 50.0) } }
            val tri = IntArray(rnd.nextInt(200)) { rnd.nextInt(np + 10) - 5 }
            val pts = List(rnd.nextInt(5)) { P(num(e0, 300.0), num(n0, 300.0)) }
            val eqs = List(rnd.nextInt(3)) { StaEq(num(0.0, 300.0), num(0.0, 1000.0), num(0.0, 1000.0)) }
            val src = data(
                surfaces = listOf(LxSurface(if (rnd.nextBoolean()) "Terreno: natural" else "", "", xyz, tri)),
                alignments = listOf(LxAlignment("Eje 1", "", num(0.0, 1000.0), pts, eqs, emptyList(), emptyList())),
                structs = List(rnd.nextInt(3)) { LxStruct("PZ-$it", "", "", P(num(e0, 100.0), num(n0, 100.0)), num(2550.0, 10.0), null, num(0.0, 3.0), emptyMap()) },
                points = List(rnd.nextInt(3)) { LxPoint("P-$it", "", "", P(num(e0, 100.0), num(n0, 100.0)), num(2550.0, 10.0)) },
            )
            sane(LandDrawing.build(src))
        }
    }

    @Test fun mallaArmadaConTriangulosMontados_noSeDemora() {
        // 120.000 triángulos enormes, todos encima de los mismos cuatro vértices: ni el mapa de lados ni la rejilla de colores se traban.
        val xyz = doubleArrayOf(e0, n0, 2550.0, e0 + 1000, n0, 2560.0, e0, n0 + 1000, 2600.0, e0 + 1000, n0 + 1000, 2570.0)
        val tri = IntArray(3 * 120_000) { k -> intArrayOf(0, 1, 2, 1, 3, 2)[k % 6] }
        val t0 = System.nanoTime()
        val d = LandDrawing.build(data(surfaces = listOf(LxSurface("Rota", "", xyz, tri))))
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("tardó $ms ms", ms < 3000)
        sane(d)
        // La rejilla de colores tiene tope de revisiones: un millón de cuadros por 120.000 triángulos montados no se traba.
        val t1 = System.nanoTime()
        val g = LandTin.of(LxSurface("Rota", "", xyz, tri))!!.grid(1.0, 1000, 1000)
        assertTrue("tardó ${(System.nanoTime() - t1) / 1_000_000} ms", (System.nanoTime() - t1) / 1_000_000 < 3000)
        assertTrue(g.any { !it.isNaN() })
    }

    @Test fun loQueElLandXmlNoMuestra_conNombresSinJerga() {
        val shown = mapOf("Corredores" to 2, "GradeModel" to 1, "FooBar" to 3, "Alignments" to 4)
        val d = LandDrawing.build(data(alignments = listOf(axis("Eje 1", 100.0)), notShown = shown,
            warnings = listOf("Se saltaron 2 partes dañadas del archivo.")))
        assertEquals(shown, d.info.skipped)
        assertEquals("Se saltaron 2 partes dañadas del archivo.", d.info.warnings.first())
        val m = PlanMissing.of(d.info)
        assertEquals(listOf("Otros datos del archivo", "Corredores", "Explanaciones").sorted(), m.items.map { it.name }.sorted())
        assertEquals(2, m.item("Corredores")!!.count)
        assertNotNull(m.item("Corredores")!!.note)
        assertEquals(1, m.item("Explanaciones")!!.count)
        // «Alignments» (un nombre del archivo, en inglés) no sale tal cual: va con lo demás.
        assertNull(m.item("Alignments"))
        assertEquals(7, m.item("Otros datos del archivo")!!.count)
        assertEquals("Otros datos del archivo", m.items.last().name)
        assertEquals(10, m.total)
        val t = PlanMissing.request(m, "/storage/emulated/0/Download/via-prueba.xml", pdfSheets = true)
        assertTrue(t.contains("«via-prueba.xml»"))
        assertTrue(t.contains("- No se ven: corredores (2), explanaciones (1), otros datos del archivo (7)."))
        assertTrue(t.contains("exporten al LandXML la superficie de los corredores"))
        assertFalse(t.contains("PDF de las hojas"))
        // Sin nada que falte, sin aviso.
        assertTrue(PlanMissing.of(LandDrawing.build(data(alignments = listOf(axis("Eje 1", 100.0)))).info).isEmpty)
    }
}
