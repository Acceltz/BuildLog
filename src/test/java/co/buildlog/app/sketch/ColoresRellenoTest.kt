package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.Aci
import org.junit.Assert.*
import org.junit.Test

/**
 * Los colores de los rellenos y de los patrones de sombreado del plano recibido (0.24.0, revisión final): un gris claro sigue
 * claro (antes salía casi negro sobre el mapa), el blanco (el 7 de AutoCAD) se ve en los dos fondos y los rellenos son más
 * transparentes que las líneas.
 */
class ColoresRellenoTest {
    private val papel = 0xF7F6F0
    private val negro = 0x000000
    private fun lum(c: Int): Double = (0.2126 * (c shr 16 and 255) + 0.7152 * (c shr 8 and 255) + 0.0722 * (c and 255)) / 255
    private fun alpha(c: Int) = c ushr 24
    /** El color de las líneas, como en la pantalla del plano y el informe. */
    private fun linea(rgb: Int, dark: Boolean, a: Int = 0xCC) = (if (dark) Aci.onDark(rgb) else Aci.onMap(rgb)) or (a shl 24)

    @Test fun gris9_rellenoYPatron_sonClarosSobreElFondoClaro() {
        val gris = Aci.rgb(9)
        assertTrue("la línea, oscura", lum(linea(gris, false)) < 0.3)
        val relleno = PlanColors.area(gris, linea(gris, false), papel, solid = true)
        val patron = PlanColors.area(gris, linea(gris, false), papel, solid = false)
        assertTrue("relleno claro", lum(relleno) > 0.6)
        assertTrue("patrón claro", lum(patron) > 0.6)
        assertEquals(gris, relleno and 0xFFFFFF)
        assertTrue("el relleno, más transparente que la línea", alpha(relleno) < alpha(linea(gris, false)))
        assertEquals("el patrón, como la línea", alpha(linea(gris, false)), alpha(patron))
    }

    @Test fun blanco7_seVeEnLosDosFondos() {
        val blanco = Aci.rgb(7)
        val claro = PlanColors.area(blanco, linea(blanco, false), papel, solid = true)
        val oscuro = PlanColors.area(blanco, linea(blanco, true), negro, solid = true)
        assertTrue("sobre el papel, oscuro", lum(papel) - lum(claro) > 0.5)
        assertTrue("sobre el negro, claro", lum(oscuro) - lum(negro) > 0.5)
        assertTrue(alpha(claro) > 0 && alpha(oscuro) > 0)
        // El negro sobre el negro también se ve.
        val n = PlanColors.area(0x000000, linea(0x000000, true), negro, solid = false)
        assertTrue(lum(n) > 0.5)
    }

    /** Con el plano en gris (las líneas con otro color que el de siempre), los rellenos van con ese mismo color. */
    @Test fun planoEnGris_losRellenosVanConElColorDeLasLineas() {
        val gris = 0x66B3B3B3.toInt()
        val c = PlanColors.area(0xFF0000, gris, papel, solid = false)
        assertEquals(gris, c)
        assertEquals(gris and 0xFFFFFF, PlanColors.area(0xFF0000, gris, papel, solid = true) and 0xFFFFFF)
    }

    @Test fun sentidoDeUnAnillo() {
        val contra = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val conElReloj = floatArrayOf(0f, 0f, 0f, 1f, 1f, 1f, 1f, 0f)
        assertTrue(PlanColors.area2(contra, 0, 4) > 0)
        assertTrue(PlanColors.area2(conElReloj, 0, 4) < 0)
    }
}
