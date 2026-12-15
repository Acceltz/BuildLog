package co.buildlog.app.sketch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.19.0 (pedido del usuario): cambiar las unidades de largo. Por dentro todo sigue en metros. */
class UnidadesTest {
    @Test fun formato() {
        assertEquals("3,50 m", LenUnit.M.fmt(3.5))
        assertEquals("350 cm", LenUnit.CM.fmt(3.5))
        assertEquals("3500 mm", LenUnit.MM.fmt(3.5))
        assertEquals("35,0 cm", LenUnit.CM.fmt(0.35, 3))
    }

    @Test fun cotas_enLasUnidadesDelEsquema_yEnElJson() {
        val dim = El(1, Kind.DIM, listOf(P(0.0, 0.0), P(1.25, 0.0)))
        val ed = Ed(Sketch("u", "Unidades", els = listOf(dim)))
        ed.setUnits(LenUnit.MM, dims = false)
        assertEquals("", ed.sk.els.single().u)
        assertEquals("mm", ed.defaults(Kind.DIMLIN).u)
        assertEquals("", ed.defaults(Kind.LINE).u)
        ed.setUnits(LenUnit.MM, dims = true)
        assertEquals("mm", ed.sk.els.single().u)
        assertTrue(Shapes.of(ed.sk.els.single()).any { it is PText && it.s == "1250 mm" })
        val back = SketchJson.read(SketchJson.write(ed.sk))
        assertEquals("mm", back.units); assertEquals("mm", back.els.single().u)
        // Un esquema en metros escribe el JSON de siempre (sin «unid» ni «u»).
        val m = SketchJson.write(Sketch("m", "Metros", els = listOf(dim)))
        assertFalse(m.contains("\"unid\"")); assertFalse(m.contains("\"u\""))
        ed.undo()
        assertEquals("", ed.sk.els.single().u)
    }
}
