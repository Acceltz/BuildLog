package co.buildlog.app.map

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.Proj
import co.buildlog.app.sketch.ProjectAxis
import org.junit.Assert.*
import org.junit.Test

/** 0.23, Mapa: «Buscar abscisa, dirección o foto» (la parte que no necesita Android). */
class MapaBuscarTest {
    private val crs = Proj.NATIONAL
    private val o = Proj.forward(crs, 4.60, -74.08).let { P(it[0], it[1]) }
    // Un eje recto de 1 km hacia el este, de K12+000 a K13+000.
    private val axis = ProjectAxis.Axis("p1", "Plano", 1, "Eje Calle 5", 12000.0, listOf(o, P(o.x + 1000.0, o.y)), crs)

    private fun pin(n: Int, title: String = "", station: String = "", note: String = "", report: String? = "Informe Obra", at: Long = n.toLong()) =
        Pin("p$n", 4.6, -74.0, at, title, "Obra", report, station = station, note = note)

    private val pins = listOf(
        pin(1, "Excavación zapata Z-1", station = "K12+340"),
        pin(2, "Cuneta revestida", station = "K12+380", note = "Falta curado del concreto"),
        pin(3, "Señalización provisional", station = "K12+900"),
        pin(4, "Fotografía del cerramiento", station = ""),
        pin(5, "Hormigón", station = "340"), // sin «+»: no es una abscisa
    )

    @Test fun abscisaConEje_vaAlPuntoDelEje() {
        val r = MapSearch.search("K12+340", pins, listOf(axis))
        assertTrue(r is MapSearch.Result.OnAxis)
        r as MapSearch.Result.OnAxis
        assertEquals("K12+340", r.label)
        val esperado = ProjectAxis.latLonAt(axis, 12340.0)!!
        assertEquals(esperado[0], r.lat, 1e-9); assertEquals(esperado[1], r.lon, 1e-9)
        // El punto vuelve a dar esa abscisa.
        assertEquals("K12+340", ProjectAxis.station(listOf(axis), r.lat, r.lon)!!.label)
    }

    @Test fun sinK_tambienVale() {
        assertEquals(12340.0, MapSearch.abscisa("12+340")!!, 1e-9)
        assertEquals(12340.0, MapSearch.abscisa(" k 12 + 340 ")!!, 1e-9)
        assertEquals(12340.5, MapSearch.abscisa("K12+340,5")!!, 1e-9)
        val r = MapSearch.search("12+340", pins, listOf(axis))
        assertTrue(r is MapSearch.Result.OnAxis)
        assertEquals("K12+340", (r as MapSearch.Result.OnAxis).label)
    }

    @Test fun unNumeroSueltoOUnTextoNoEsAbscisa() {
        assertNull(MapSearch.abscisa("340"))
        assertNull(MapSearch.abscisa("cuneta"))
        assertNull(MapSearch.abscisa("12+"))
        assertNull(MapSearch.abscisa("K1000+2000")) // los metros pasan de 999
        // «340» busca como texto: la foto que dice 340 en su abscisa.
        val r = MapSearch.search("340", pins, listOf(axis)) as MapSearch.Result.Photos
        assertTrue(r.pins.any { it.key == "p5" })
        assertFalse(r.byStation)
    }

    @Test fun abscisaSinEje_lasFotosConEsaAbscisa() {
        val r = MapSearch.search("K12+340", pins) as MapSearch.Result.Photos
        assertTrue(r.byStation)
        assertEquals(listOf("p1"), r.pins.map { it.key })
    }

    @Test fun abscisaSinEje_laMasCercanaA50m() {
        // K12+360 no está: la de K12+340 (20 m) y la de K12+380 (20 m) sirven; la de K12+900 no.
        val r = MapSearch.search("K12+360", pins) as MapSearch.Result.Photos
        assertEquals(setOf("p1", "p2"), r.pins.map { it.key }.toSet())
        // Más lejos de 50 m de todas: nada.
        val lejos = MapSearch.search("K12+600", pins)
        assertEquals(MapSearch.Result.Nada(abscisa = true), lejos)
    }

    @Test fun abscisaFueraDelEje_seBuscaEnLasFotos() {
        val r = MapSearch.search("K12+900", pins, listOf(axis)) as MapSearch.Result.OnAxis // dentro del eje (hasta K13+000)
        assertEquals("K12+900", r.label)
        val fuera = MapSearch.search("K12+380", pins, listOf(axis.copy(pts = listOf(o, P(o.x + 100.0, o.y)))))
        assertTrue(fuera is MapSearch.Result.Photos) // el eje solo llega a K12+100: sirve la foto de K12+380
    }

    @Test fun textoSinTildesNiMayusculas() {
        assertEquals(listOf("p1"), (MapSearch.search("EXCAVACION ZAPATA", pins) as MapSearch.Result.Photos).pins.map { it.key })
        assertEquals(listOf("p2"), (MapSearch.search("curado", pins) as MapSearch.Result.Photos).pins.map { it.key }) // en la nota
        assertEquals(listOf("p4"), (MapSearch.search("fotografia cerramiento", pins) as MapSearch.Result.Photos).pins.map { it.key }) // palabras sueltas
        assertEquals(listOf("p3"), (MapSearch.search("senalizacion", pins) as MapSearch.Result.Photos).pins.map { it.key })
    }

    @Test fun conElTextoYaNormalizado_daLoMismo() {
        val idx = MapSearch.foldAll(pins)
        assertEquals(pins.size, idx.size)
        for (q in listOf("EXCAVACION", "curado", "340", "zzz", "K12+340", "K12+360"))
            assertEquals(q, MapSearch.search(q, pins, listOf(axis)), MapSearch.search(q, pins, listOf(axis), idx))
        // Un índice de otra lista (tamaño distinto) se ignora, no da resultados equivocados.
        assertEquals(MapSearch.search("curado", pins), MapSearch.search("curado", pins, folded = listOf("x")))
    }

    @Test fun textoEnElNombreDelInforme() {
        val ps = listOf(pin(1, "Foto", report = "Informe semanal Puente"), pin(2, "Otra", report = "Visita"))
        assertEquals(listOf("p1"), (MapSearch.search("puente", ps) as MapSearch.Result.Photos).pins.map { it.key })
    }

    @Test fun nadaQueEncontrar() {
        assertEquals(MapSearch.Result.Nada(abscisa = false), MapSearch.search("zzz", pins))
        assertEquals(MapSearch.Result.Nada(abscisa = false, empty = true), MapSearch.search("   ", pins))
        assertEquals(MapSearch.Result.Nada(abscisa = true), MapSearch.search("K99+999", emptyList(), listOf(axis)))
    }

    @Test fun maximoCincuentaYLasMasNuevasPrimero() {
        val muchas = (1..80).map { pin(it, "Cuneta $it", at = it.toLong()) }
        val r = MapSearch.search("cuneta", muchas) as MapSearch.Result.Photos
        assertEquals(MapSearch.MAX, r.pins.size)
        assertEquals("p80", r.pins.first().key)
    }

    @Test fun miles_deFotos_rapido() {
        val miles = (1..20000).map { pin(it, "Foto de obra número $it", station = "K${it / 1000}+${it % 1000}") }
        val t0 = System.nanoTime()
        MapSearch.search("obra 19999", miles)
        MapSearch.search("K12+340", miles)
        assertTrue("tardó ${(System.nanoTime() - t0) / 1_000_000} ms", (System.nanoTime() - t0) < 3_000_000_000L)
    }
}
