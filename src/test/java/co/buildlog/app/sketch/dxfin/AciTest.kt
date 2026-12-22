package co.buildlog.app.sketch.dxfin

import org.junit.Assert.*
import org.junit.Test

/** Colores de AutoCAD (ACI) a RGB, y su versión para verse sobre el mapa claro. */
class AciTest {
    private fun rgb(r: Int, g: Int, b: Int) = (r shl 16) or (g shl 8) or b

    @Test fun losNueveFijos() {
        assertEquals(rgb(255, 0, 0), Aci.rgb(1)); assertEquals(rgb(255, 255, 0), Aci.rgb(2)); assertEquals(rgb(0, 255, 0), Aci.rgb(3))
        assertEquals(rgb(0, 255, 255), Aci.rgb(4)); assertEquals(rgb(0, 0, 255), Aci.rgb(5)); assertEquals(rgb(255, 0, 255), Aci.rgb(6))
        assertEquals(rgb(255, 255, 255), Aci.rgb(7)); assertEquals(rgb(128, 128, 128), Aci.rgb(8)); assertEquals(rgb(192, 192, 192), Aci.rgb(9))
    }

    @Test fun laRuedaDeColores() {
        // Tono cada 15°, cinco brillos (1, 0,65, 0,5, 0,3, 0,15) y los impares a media saturación.
        assertEquals(rgb(255, 0, 0), Aci.rgb(10)); assertEquals(rgb(255, 127, 127), Aci.rgb(11))
        assertEquals(rgb(165, 0, 0), Aci.rgb(12)); assertEquals(rgb(165, 82, 82), Aci.rgb(13))
        assertEquals(rgb(255, 127, 0), Aci.rgb(30)); assertEquals(rgb(255, 191, 127), Aci.rgb(31))
        assertEquals(rgb(76, 38, 0), Aci.rgb(36)); assertEquals(rgb(38, 19, 0), Aci.rgb(38))
        assertEquals(rgb(0, 0, 255), Aci.rgb(170))
        assertEquals(rgb(51, 51, 51), Aci.rgb(250)); // El 255 es blanco de verdad (0.27.0): un punto menos que el 7, que sobre el papel se ve negro.
        assertEquals(rgb(254, 254, 254), Aci.rgb(255))
        // Fuera de rango: el de fábrica (blanco/negro).
        assertEquals(Aci.rgb(7), Aci.rgb(0)); assertEquals(Aci.rgb(7), Aci.rgb(999))
    }

    @Test fun sobreElMapa_loClaroSeOscurece() {
        // El blanco (7) se ve negro, como en el papel; el amarillo se oscurece; el azul queda igual.
        assertEquals(0x262626, Aci.onMap(Aci.rgb(7)))
        val y = Aci.onMap(Aci.rgb(2))
        assertTrue((y shr 16 and 255) < 200)
        assertEquals(Aci.rgb(5), Aci.onMap(Aci.rgb(5)))
    }
}
