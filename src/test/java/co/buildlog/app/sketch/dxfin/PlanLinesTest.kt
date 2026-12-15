package co.buildlog.app.sketch.dxfin

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.View2D
import org.junit.Assert.*
import org.junit.Test

/**
 * Las líneas del plano de fondo dibujadas por la app (0.18.1; antes iban al mapa como GeoJSON y un plano grande no se veía): del
 * plano al esquema y a la pantalla, con su capa y color, y de lejos una versión simplificada.
 */
class PlanLinesTest {
    private fun g(vararg kv: Any): String = kv.toList().chunked(2).joinToString("") { (c, v) -> "$c\n$v\n" }

    private val dxf = g(0, "SECTION", 2, "TABLES", 0, "TABLE", 2, "LAYER", 0, "LAYER", 2, "VIAS", 70, 0, 62, 7, 0, "LAYER", 2, "POSTES", 70, 0, 62, 1,
        0, "ENDTAB", 0, "ENDSEC") +
        g(0, "SECTION", 2, "ENTITIES",
            0, "LINE", 8, "VIAS", 10, 100_500.0, 20, 110_500.0, 11, 100_600.0, 21, 110_550.0,
            0, "POINT", 8, "POSTES", 10, 100_520.0, 20, 110_510.0,
            0, "ENDSEC", 0, "EOF")

    /** Una vista sin girar: [ppm] píxeles por metro, con ([cx], [cy]) en el centro de una pantalla de 1000 × 800. */
    private fun view(cx: Double, cy: Double, ppm: Double, g: Double = 0.0) = View2D(cx, cy, ppm, 0.0, 0.0, -ppm, 500.0, 400.0, 0.0, g)

    private class Out {
        val segs = ArrayList<FloatArray>(); val dots = ArrayList<FloatArray>(); val colors = ArrayList<Int>()
        val lines: (Int, FloatArray, Int) -> Unit = { rgb, p, n -> colors += rgb; for (k in 0 until n / 4) segs += p.copyOfRange(4 * k, 4 * k + 4) }
        val points: (Int, FloatArray, Int) -> Unit = { rgb, p, n -> colors += rgb; for (k in 0 until n / 2) dots += p.copyOfRange(2 * k, 2 * k + 2) }
    }

    /** 0.19.0: los imanes también se pegan a las líneas del plano (las de las capas que se ven). */
    @Test fun imanes_tramosCercaDelDedo() {
        val d = DxfReader.read(dxf.byteInputStream())
        val pl = PlanLines.of(d)
        val got = ArrayList<Pair<P, P>>()
        pl.near(100_550.0, 110_525.5, 1.0, BooleanArray(d.layers.size) { true }, { a, c -> got += a to c })
        assertEquals(1, got.size)
        assertEquals(P(100_500.0, 110_500.0), got[0].first)
        got.clear()
        pl.near(100_550.0, 110_540.0, 1.0, BooleanArray(d.layers.size) { true }, { a, c -> got += a to c })
        assertTrue(got.isEmpty())
        val vias = d.layers.indexOfFirst { it.name == "VIAS" }
        pl.near(100_550.0, 110_525.5, 1.0, BooleanArray(d.layers.size) { it != vias }, { a, c -> got += a to c })
        assertTrue(got.isEmpty())
    }

    /**
     * Revisión final 0.23: la imagen de la medida se dibuja fuera del hilo de la pantalla mientras el plano se dibuja en él. Con un
     * solo búfer, lo de un hilo pisaba lo del otro (la imagen salía con líneas que no eran). Aquí, a mitad de una entrega, otro hilo
     * dibuja el mismo plano con otra vista: lo entregado no cambia.
     */
    @Test fun dosHilosNoSeMezclan() {
        val d = DxfReader.read(dxf.byteInputStream())
        val pl = PlanLines.of(d)
        val all = BooleanArray(d.layers.size) { true }
        val v = view(100_550.0, 110_525.0, 2.0)
        var got: FloatArray? = null
        pl.draw(v, Fit.ID, 1000f, 800f, all, { _, pts, n ->
            val before = pts.copyOfRange(0, n)
            val t = Thread { pl.draw(view(100_500.0, 110_500.0, 7.0), Fit.ID, 1000f, 800f, all, { _, _, _ -> }, { _, _, _ -> }) }
            t.start(); t.join()
            got = pts.copyOfRange(0, n)
            assertArrayEquals(before, got, 0f)
        }, { _, _, _ -> })
        assertNotNull(got)
    }

    @Test fun lineasYPuntos_aLaPantallaConSuColor() {
        val d = DxfReader.read(dxf.byteInputStream())
        val pl = PlanLines.of(d)
        val v = view(100_550.0, 110_525.0, 2.0)
        val o = Out()
        assertEquals(1, pl.draw(v, Fit.ID, 1000f, 800f, BooleanArray(d.layers.size) { true }, o.lines, o.points))
        val s = o.segs.single()
        assertEquals(v.sx(P(100_500.0, 110_500.0)), s[0], 0.01f); assertEquals(v.sy(P(100_500.0, 110_500.0)), s[1], 0.01f)
        assertEquals(v.sx(P(100_600.0, 110_550.0)), s[2], 0.01f); assertEquals(v.sy(P(100_600.0, 110_550.0)), s[3], 0.01f)
        assertEquals(v.sx(P(100_520.0, 110_510.0)), o.dots.single()[0], 0.01f)
        assertEquals(listOf(Aci.rgb(7), Aci.rgb(1)), o.colors)
        // Capa apagada: no sale.
        val o2 = Out()
        val vias = d.layers.indexOfFirst { it.name == "VIAS" }
        assertEquals(0, pl.draw(v, Fit.ID, 1000f, 800f, BooleanArray(d.layers.size) { it != vias }, o2.lines, o2.points))
        assertTrue(o2.segs.isEmpty()); assertEquals(1, o2.dots.size)
    }

    @Test fun conLaUbicacionDeDosPuntos_giradoYEscalado() {
        val d = DxfReader.read(dxf.byteInputStream())
        // En milímetros, girado 30° y llevado a Origen Nacional.
        val a = Math.toRadians(30.0)
        val f = Fit(P(100_500.0, 110_500.0), P(4_880_000.0, 2_067_000.0), 0.001 * Math.cos(a), 0.001 * Math.sin(a))
        val v = view(4_880_000.0, 2_067_000.0, 5.0)
        val o = Out()
        PlanLines.of(d).draw(v, f, 1000f, 800f, BooleanArray(d.layers.size) { true }, o.lines, o.points)
        val s = o.segs.single()
        val q = f.map(P(100_600.0, 110_550.0))
        assertEquals(500f, s[0], 0.01f); assertEquals(400f, s[1], 0.01f)
        assertEquals(v.sx(q), s[2], 0.01f); assertEquals(v.sy(q), s[3], 0.01f)
    }

    @Test fun fueraDeLaPantalla_noSeDibuja() {
        val d = DxfReader.read(dxf.byteInputStream())
        val o = Out()
        assertEquals(0, PlanLines.of(d).draw(view(0.0, 0.0, 2.0), Fit.ID, 1000f, 800f, BooleanArray(d.layers.size) { true }, o.lines, o.points))
        assertTrue(o.dots.isEmpty())
    }

    @Test fun planoMuyGrande_deLejosVanMenosVertices() {
        // 1.000 curvas de 500 vértices a 1 cm (500.000), en coordenadas de cientos de miles, como un plano real.
        val m = 500
        val sb = StringBuilder(g(0, "SECTION", 2, "ENTITIES"))
        for (c in 0 until 1000) {
            sb.append(g(0, "LWPOLYLINE", 8, "CURVAS", 90, m, 70, 0))
            for (k in 0 until m) sb.append("10\n").append(100_000.0 + k * 0.01 + c * 0.3).append("\n20\n").append(110_000.0 + c * 0.5 + 0.2 * Math.sin(k * 0.05)).append("\n")
        }
        sb.append(g(0, "ENDSEC", 0, "EOF"))
        val d = DxfReader.read(sb.toString().byteInputStream())
        assertEquals(500_000, d.lines.vertices)
        val t0 = System.nanoTime()
        val pl = PlanLines.of(d)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("tardó $ms ms", ms < 5_000)
        assertTrue(pl.levelCount > 2)
        val all = BooleanArray(d.layers.size) { true }
        val o = Out()
        // De lejos (todo el plano, ~800 m, en 1000 px): pocos vértices, y aun así una línea por curva que se alcanza a ver.
        pl.draw(view(100_150.0, 110_250.0, 1.5), Fit.ID, 1000f, 800f, all, o.lines, o.points)
        assertTrue(pl.lastLevel > 0)
        assertTrue("${pl.lastSegments} segmentos", pl.lastSegments in 1000..50_000)
        // De cerca (2 m en la pantalla): la completa o la primera (se aparta 1,5 mm: menos de un píxel), solo lo que se ve.
        val near = Out()
        pl.draw(view(100_002.5, 110_000.1, 500.0), Fit.ID, 1000f, 800f, all, near.lines, near.points)
        assertTrue(pl.lastLevel <= 1)
        pl.draw(view(100_002.5, 110_000.1, 5000.0), Fit.ID, 1000f, 800f, all, { _, _, _ -> }, { _, _, _ -> })
        assertEquals(0, pl.lastLevel)
        assertTrue("${pl.lastSegments} segmentos", pl.lastSegments in 1..5_000)
        // Lo que sale de cerca es el plano exacto: el primer vértice de la primera curva, donde debe.
        val v = view(100_002.5, 110_000.1, 500.0)
        val p0 = P(100_000.0, 110_000.0)
        assertTrue(near.segs.any { Math.abs(it[0] - v.sx(p0)) < 0.05f && Math.abs(it[1] - v.sy(p0)) < 0.05f })
        // Las versiones van de más a menos vértices.
        val counts = (0 until pl.levelCount).map { k -> pl.level(k).let { it.start?.get(it.n) ?: d.lines.vertices } }
        assertEquals(counts.sortedDescending(), counts)
    }

    @Test fun vistaInclinada_loDeDetrasNoSeDibuja() {
        val d = DxfReader.read(dxf.byteInputStream())
        // Una perspectiva en que todo lo que está más de 20 m al norte queda detrás de la cámara (1 + h·dy ≤ 0).
        val v = view(100_550.0, 110_525.0, 2.0, g = -0.05)
        val o = Out()
        PlanLines.of(d).draw(v, Fit.ID, 1000f, 800f, BooleanArray(d.layers.size) { true }, o.lines, o.points)
        for (s in o.segs) for (x in s) assertTrue(x.isFinite())
    }

    @Test fun topesDelTelefono_crecenConLaMemoria() {
        val base = DxfLimits()
        val small = DxfLimits.forDevice(null, 192L shl 20)
        assertEquals(base.maxEntities, small.maxEntities) // nunca menos que los de fábrica
        val big = DxfLimits.forDevice(java.io.File("x"), 512L shl 20)
        assertEquals(base.maxVertices * 2, big.maxVertices)
        assertEquals(base.maxTexts * 2, big.maxTexts)
        assertEquals(base.maxEntities * 4, DxfLimits.forDevice(null, 8L shl 30).maxEntities) // hasta cuatro veces
        assertTrue(big.maxBytes >= 8L shl 30)
    }

    @Test fun colores_sobreElFondoNegroSeVen() {
        assertEquals(0xD0D0D0, Aci.onDark(0x000000))
        assertEquals(0xFF0000, Aci.onDark(0xFF0000))
        assertTrue(Aci.onDark(0x000040) and 0xFF > 0x40)
        assertEquals(0x262626, Aci.onMap(0xFFFFFF))
    }
}
