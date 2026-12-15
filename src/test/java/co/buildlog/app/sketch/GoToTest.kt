package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test

/** «Ir a…» (tarea 1.4): números escritos de cualquier forma, latitud y longitud pegadas, y el aviso si el punto no cae en Colombia. */
class GoToTest {
    @Test fun numeros_comoVengan() {
        assertEquals(4_879_500.25, GoTo.number("4879500,25")!!, 1e-9)
        assertEquals(4_879_500.25, GoTo.number("4.879.500,25")!!, 1e-9)
        assertEquals(4_879_500.25, GoTo.number("4,879,500.25")!!, 1e-9)
        assertEquals(4_879_500.25, GoTo.number(" 4879500.25 ")!!, 1e-9)
        assertEquals(2_070_100.0, GoTo.number("2 070 100")!!, 1e-9)
        assertEquals(-74.08, GoTo.number("-74,08")!!, 1e-12)
        assertNull(GoTo.number("norte"))
        assertNull(GoTo.number(""))
    }

    @Test fun latitudYLongitud_pegadas() {
        assertEquals(4.6097 to -74.0817, GoTo.latLon("4.6097, -74.0817"))
        assertEquals(4.6097 to -74.0817, GoTo.latLon("4,6097; -74,0817"))
        assertEquals(4.6097 to -74.0817, GoTo.latLon("4.6097 -74.0817"))
        assertEquals(4.6097 to -74.0817, GoTo.latLon("4.6097,-74.0817"))
        // Al revés (longitud primero): se voltea si así cae en Colombia.
        assertEquals(10.96 to -74.8, GoTo.latLon("-74.8, 10.96"))
        assertNull(GoTo.latLon("4.6097"))
        assertNull(GoTo.latLon("4°36'35\" N 74°04'54\" W"))
        assertNull(GoTo.latLon("95, 10"))
    }

    @Test fun esteYNorte_seRevisanContraColombia() {
        val nal = Proj.NATIONAL
        // Bogotá en el Origen Nacional (unos 4 880 000 E, 2 070 000 N).
        val en = Proj.forward(nal, 4.6097, -74.0817)
        assertNull(GoTo.checkEN(nal, en[0], en[1]))
        assertTrue(GoTo.checkEN(nal, en[1], en[0])!!.contains("Norte en el Este"))
        assertNotNull(GoTo.checkEN(nal, 500_000.0, 500_000.0))
        // Las mismas coordenadas en la zona Bogotá (EPSG:3116) caen en otro lado: el aviso nombra el sistema.
        assertTrue(GoTo.checkEN(Proj.byEpsg(3116), en[0], en[1])!!.contains("EPSG:3116"))
    }

    @Test fun esquemaAqui_marcaElSitio() {
        // «Esquema aquí» (etapa 3): el editor marca con la cruz el sitio de la foto, en metros del esquema.
        val s = Sketch("nuevo", "Esquema", geo = true)
        val m = GoTo.hereMark(SketchHere("nuevo", 4.6097, -74.0817), s)!!
        val ll = Proj.inverse(s.crs, m.x, m.y)
        assertEquals(4.6097, ll[0], 1e-8)
        assertEquals(-74.0817, ll[1], 1e-8)
        // Solo en el esquema que nació ahí y sobre el mapa.
        assertNull(GoTo.hereMark(SketchHere("otro", 4.6097, -74.0817), s))
        assertNull(GoTo.hereMark(SketchHere("nuevo", 4.6097, -74.0817), s.copy(geo = false)))
        assertNull(GoTo.hereMark(null, s))
    }
}
