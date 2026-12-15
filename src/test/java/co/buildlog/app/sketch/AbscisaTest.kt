package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test

/** Tarea 1.5: abscisa escrita a mano al agregar un elemento, además de la calculada sobre el eje. */
class AbscisaTest {
    private val eje = El(1, Kind.AXIS, listOf(P(0.0, 0.0), P(100.0, 0.0), P(100.0, 50.0)), "Eje 1", step = 20.0, k0 = 1000.0)

    @Test fun leerLaAbscisaEscrita() {
        assertEquals(45.0, Geom.parseAbscisa("K0+045")!!, 1e-9)
        assertEquals(1200.5, Geom.parseAbscisa("K1+200,50")!!, 1e-9)
        assertEquals(45.5, Geom.parseAbscisa(" k0 + 45.5 ")!!, 1e-9)
        assertEquals(1200.0, Geom.parseAbscisa("1+200")!!, 1e-9)
        assertEquals(45.0, Geom.parseAbscisa("45")!!, 1e-9)
        assertEquals(45.5, Geom.parseAbscisa("45,5")!!, 1e-9)
        assertEquals(0.0, Geom.parseAbscisa("K0+000")!!, 0.0)
        assertNull(Geom.parseAbscisa("K0+1200"))
        assertNull(Geom.parseAbscisa("pozo"))
        assertNull(Geom.parseAbscisa(""))
        assertNull(Geom.parseAbscisa("-5"))
        // Ida y vuelta con el formato de la app.
        for (v in listOf(0.0, 45.0, 1200.5, 12345.67)) assertEquals(v, Geom.parseAbscisa(Geom.abscisa(v))!!, 1e-9)
    }

    @Test fun calculada_sobreElEjeConSuLado() {
        val a = Geom.chainage(eje.pts, eje.k0, P(30.0, 4.0))!!
        assertEquals(1030.0, a.k, 1e-9); assertEquals(4.0, a.off, 1e-9); assertTrue(a.within)
        val b = Geom.chainage(eje.pts, eje.k0, P(30.0, -2.5))!!
        assertEquals(-2.5, b.off, 1e-9)
        // Después del quiebre: 100 m del primer tramo + 20 del segundo; a la derecha (al oriente) del tramo que sube.
        val c = Geom.chainage(eje.pts, eje.k0, P(103.0, 20.0))!!
        assertEquals(1120.0, c.k, 1e-9); assertEquals(-3.0, c.off, 1e-9); assertTrue(c.within)
        // Antes del comienzo: fuera del eje.
        assertFalse(Geom.chainage(eje.pts, eje.k0, P(-10.0, 0.0))!!.within)
        assertFalse(Geom.chainage(eje.pts, eje.k0, P(100.0, 60.0))!!.within)
        assertNull(Geom.chainage(listOf(P(1.0, 1.0)), 0.0, P(0.0, 0.0)))
    }

    @Test fun abscisaDelElemento_escritaOCalculada() {
        val z = El(2, Kind.FOOTING, listOf(P(45.0, 6.0)), "Zapata 1", w = 1.5, len = 1.5, d = 0.4)
        val s = Sketch("a", "a", els = listOf(eje, z))
        assertEquals(1045.0, s.station(z)!!, 1e-9)
        assertEquals(500.0, s.station(z.copy(ks = 500.0))!!, 0.0)
        assertNull(s.station(z.copy(pts = listOf(P(-30.0, 0.0)))))
        assertNull(Sketch("b", "b", els = listOf(z)).station(z))
        assertEquals("K1+045 sobre «Eje 1», a 6,00 m a la izquierda", s.chainageText(z.pts[0]))
        // En la marquilla: la de la zapata, calculada; la del rectángulo, solo si se escribió.
        val r = El(3, Kind.RECT, listOf(P(50.0, 10.0)), "Lote", w = 10.0, len = 5.0)
        val items = Marquilla.sheet(s.copy(els = listOf(eje, z, r, r.copy(id = 4, name = "Lote 2", ks = 1050.0))), "", "").items
        assertTrue(items.contains("Zapata 1: 1,50 × 1,50 m, espesor 0,40 m, K1+045"))
        assertTrue(items.contains("Lote: 10,00 × 5,00 m, área 50,0 m²"))
        assertTrue(items.contains("Lote 2: 10,00 × 5,00 m, área 50,0 m², K1+050"))
    }

    @Test fun laEscritaAlAgregar_esSoloDelPrimero() {
        val ed = Ed(Sketch("c", "c", els = listOf(eje)))
        ed.dp = 1f
        ed.view = View2D.local(P(50.0, 0.0), 10.0, 1000, 800)
        ed.snap = false
        ed.pick(Kind.PIT, ed.defaults(Kind.PIT).copy(ks = 777.0))
        fun tap(p: P) { val o = Offset(500f + 10f * (p.x - 50).toFloat(), 400f - 10f * p.y.toFloat()); ed.down(o); ed.up() }
        tap(P(40.0, 8.0)); tap(P(60.0, 8.0))
        val pits = ed.sk.els.filter { it.kind == Kind.PIT }
        assertEquals(listOf(777.0, null), pits.map { it.ks })
        assertEquals(1060.0, ed.sk.station(pits[1])!!, 1e-6)
        // El siguiente que se agrega (con las medidas del último) tampoco la hereda.
        assertNull(ed.defaults(Kind.PIT).ks)
    }
}
