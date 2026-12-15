package co.buildlog.app

import co.buildlog.app.Steps.Kind.COUNT
import co.buildlog.app.Steps.Kind.PERCENT
import org.junit.Assert.*
import org.junit.Test

/** Botones para subir y bajar números en las tablas ([Steps]). */
class StepsTest {
    @Test fun whichColumns() {
        for (c in listOf("% de avance", "Porcentaje", "Avance", "% compactación")) assertEquals(c, PERCENT, Steps.kind(c))
        for (c in listOf("Cantidad del día", "Cantidad", "Acumulado", "Número de trabajadores", "N.º", "Cant.")) assertEquals(c, COUNT, Steps.kind(c))
        for (c in listOf("Actividad", "Recurso", "Observación", "Cumple", "No conformidad", "Fecha", "Valor unitario")) assertNull(c, Steps.kind(c))
    }

    @Test fun percentByFivesBetween0And100() {
        assertEquals("50", Steps.bump("45", PERCENT, true))
        assertEquals("40", Steps.bump("45", PERCENT, false))
        // Si no es múltiplo de 5, al siguiente o al anterior.
        assertEquals("15", Steps.bump("12", PERCENT, true))
        assertEquals("10", Steps.bump("12", PERCENT, false))
        assertEquals("15", Steps.bump("12,5", PERCENT, true))
        assertEquals("10", Steps.bump("12.5", PERCENT, false))
        assertEquals("100", Steps.bump("98", PERCENT, true))
        assertEquals("100", Steps.bump("100", PERCENT, true))
        assertEquals("100", Steps.bump("120", PERCENT, false))
        assertEquals("0", Steps.bump("3", PERCENT, false))
        assertEquals("0", Steps.bump("0", PERCENT, false))
        // El signo de porcentaje (y su espacio) se conserva.
        assertEquals("50%", Steps.bump("45%", PERCENT, true))
        assertEquals("40 %", Steps.bump("45 %", PERCENT, false))
    }

    @Test fun countsByOneKeepingDecimalsAndUnits() {
        assertEquals("3", Steps.bump("2", COUNT, true))
        assertEquals("1", Steps.bump("2", COUNT, false))
        assertEquals("3,5", Steps.bump("2,5", COUNT, true))
        assertEquals("3.5", Steps.bump("2.5", COUNT, true))
        assertEquals("3,50", Steps.bump("2,50", COUNT, true))
        assertEquals("0", Steps.bump("0,5", COUNT, false))
        assertEquals("0", Steps.bump("0", COUNT, false))
        assertEquals("121 m3", Steps.bump("120 m3", COUNT, true))
        assertEquals("1000", Steps.bump("999", COUNT, true))
        // Punto de miles, como se escribe aquí.
        assertEquals("1.251", Steps.bump("1.250", COUNT, true))
        assertEquals("10.000", Steps.bump("9.999", COUNT, true))
        assertEquals("1.249,5 m²", Steps.bump("1.250,5 m²", COUNT, false))
    }

    @Test fun emptyCountsAsZero() {
        assertEquals("5", Steps.bump("", PERCENT, true))
        assertEquals("0", Steps.bump("  ", PERCENT, false))
        assertEquals("1", Steps.bump("", COUNT, true))
        assertEquals("0", Steps.bump("", COUNT, false))
    }

    @Test fun textThatIsNotANumberIsLeftAlone() {
        for (v in listOf("N/A", "pendiente", "aprox. 5", "1,2,3", "12.", "1.250.5", "+5")) {
            assertNull(v, Steps.bump(v, PERCENT, true))
            assertNull(v, Steps.bump(v, COUNT, false))
            assertNull(v, Steps.parse(v))
        }
    }

    @Test fun sliderKeepsTheUnit() {
        assertEquals("60%", Steps.put("45%", 60))
        assertEquals("35", Steps.put("", 35))
        assertEquals("100", Steps.put("12,5", 100))
        assertNull(Steps.put("N/A", 10))
        assertEquals(12.5f, Steps.parse("12,5 %")!!.value.toFloat())
    }
}
