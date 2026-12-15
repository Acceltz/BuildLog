package co.buildlog.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class ReminderTest {
    // 2026-12-11 es viernes.
    private val friday = LocalDateTime.of(2026, 12, 11, 10, 0)

    @Test fun mismoDiaSiTodaviaNoPasaLaHora() =
        assertEquals(LocalDateTime.of(2026, 12, 11, 17, 0), Reminder.next(friday, Reminder(on = true)))

    @Test fun siYaPasoSaltaAlSiguienteDiaElegido() =
        // Viernes 18:00, solo lunes a viernes: el siguiente es el lunes 14.
        assertEquals(LocalDateTime.of(2026, 12, 14, 17, 0), Reminder.next(friday.withHour(18), Reminder(on = true)))

    @Test fun laHoraExactaNoCuentaOtraVez() =
        assertEquals(LocalDateTime.of(2026, 12, 14, 17, 0), Reminder.next(friday.withHour(17), Reminder(on = true)))

    @Test fun unSoloDiaALaSemana() =
        // Solo viernes, ya pasó la hora: el viernes siguiente.
        assertEquals(LocalDateTime.of(2026, 12, 18, 7, 30),
            Reminder.next(friday, Reminder(on = true, hour = 7, minute = 30, days = setOf(5))))

    @Test fun finDeSemana() =
        assertEquals(LocalDateTime.of(2026, 12, 12, 8, 0), Reminder.next(friday, Reminder(on = true, hour = 8, days = setOf(6, 7))))

    @Test fun sinDiasNoHayAviso() = assertNull(Reminder.next(friday, Reminder(on = true, days = emptySet())))

    @Test fun textoPorDefecto() {
        assertEquals(Reminder.DEFAULT_TEXT, Reminder(text = "  ").message())
        assertEquals("Fotos del frente 2", Reminder(text = " Fotos del frente 2 ").message())
    }
}
