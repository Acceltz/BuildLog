package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lo común del LandXML (0.25.0): ecuaciones de abscisa, nombres de capa y el lector de XML de las pruebas. */
class LandBaseTest {
    private fun eje(vararg eqs: StaEq) = LxAlignment("Eje 1", "", 100.0, listOf(P(0.0, 0.0), P(1000.0, 0.0)), eqs.toList(), emptyList(), emptyList())

    @Test fun sinEcuaciones_laMisma() {
        val a = eje()
        assertEquals(350.0, a.shown(350.0), 1e-9)
        assertEquals(350.0, a.internalOf(350.0)!!, 1e-9)
        assertNull(a.internalOf(1200.0))
    }

    @Test fun ecuacionHaciaAdelanteYHaciaAtras() {
        // En la interna 400 la abscisa salta a 500 (adelante); en la interna 800 vuelve a 700 (atrás: 700 a 900 salen dos veces).
        val a = eje(StaEq(400.0, 500.0, 400.0), StaEq(800.0, 700.0, 900.0))
        assertEquals(399.0, a.shown(399.0), 1e-9)
        assertEquals(510.0, a.shown(410.0), 1e-9)
        assertEquals(710.0, a.shown(810.0), 1e-9)
        assertEquals(410.0, a.internalOf(510.0)!!, 1e-9)
        assertEquals(750.0, a.internalOf(850.0)!!, 1e-9) // la primera vez que sale K0+850
        assertEquals(700.0, a.internalOf(800.0)!!, 1e-9) // K0+800 sale en la interna 700 y otra vez en la 900: la primera
        assertNull(a.internalOf(450.0)) // K0+450 no existe: el salto de 400 a 500
    }

    @Test fun nombresDeCapa_sinCaracteresProhibidosNiRepetidos() {
        fun s(n: String) = LxSurface(n, "", DoubleArray(0), IntArray(0))
        val d = LandData(9377, null, "", emptyList(), listOf(s("Terreno: natural"), s("terreno natural"), s("  ")), emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals("Terreno natural", LandLayers.surface(d, 0))
        assertEquals("terreno natural (2)", LandLayers.surface(d, 1))
        assertEquals("Superficie sin nombre - curvas", LandLayers.contours(d, 2))
    }

    @Test fun elLectorDeXmlDeLasPruebasFunciona() {
        val x = org.kxml2.io.KXmlParser()
        x.setInput(java.io.StringReader("<LandXML><Units/></LandXML>"))
        assertEquals(org.xmlpull.v1.XmlPullParser.START_TAG, x.next())
        assertTrue(x.name == "LandXML")
    }
}
