package co.buildlog.app

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

/** 0.21: una sola manera de escribir la hora en toda la app (`Fmt.ago`, `Fmt.dayShort`, `Fmt.cap`). */
class FechasTest {
    private val tz = TimeZone.getTimeZone("America/Bogota")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) =
        Calendar.getInstance(tz).apply { clear(); set(y, m - 1, d, h, min) }.timeInMillis
    private val now = at(2026, 12, 14, 9, 0)

    @Test fun hora_hoyAyerYFecha_siempreEn12Horas() {
        assertEquals("hoy 7:45 a. m.", Fmt.ago(at(2026, 12, 14, 7, 45), now, tz))
        assertEquals("hoy 5:10 p. m.", Fmt.ago(at(2026, 12, 14, 17, 10), now, tz))
        assertEquals("ayer 5:10 p. m.", Fmt.ago(at(2026, 12, 13, 17, 10), now, tz))
        assertEquals("12 dic 5:52 p. m.", Fmt.ago(at(2026, 12, 12, 17, 52), now, tz))
        assertEquals("30 dic 2025 9:00 a. m.", Fmt.ago(at(2025, 12, 30, 9, 0), now, tz))
    }

    @Test fun hora_medianocheYMediodia() {
        assertEquals("hoy 12:05 a. m.", Fmt.ago(at(2026, 12, 14, 0, 5), now, tz))
        assertEquals("hoy 12:30 p. m.", Fmt.ago(at(2026, 12, 14, 12, 30), now, tz))
        assertEquals("ayer 12:30 a. m.", Fmt.ago(at(2026, 12, 13, 0, 30), now, tz))
    }

    @Test fun dia_corto() {
        assertEquals("14 dic", Fmt.dayShort(at(2026, 12, 14, 7, 0), now, tz))
        assertEquals("3 ene", Fmt.dayShort(at(2026, 1, 3, 7, 0), now, tz))
        assertEquals("3 ene 2025", Fmt.dayShort(at(2025, 1, 3, 7, 0), now, tz))
    }

    @Test fun mayuscula_solo_la_primera_letra() {
        assertEquals("Hoy 7:45 a. m.", Fmt.cap("hoy 7:45 a. m."))
        assertEquals("12 dic", Fmt.cap("12 dic"))
        assertEquals("", Fmt.cap(""))
    }

    @Test fun losMesesSonLosDelDiseno() {
        val dec = "ene feb mar abr may jun jul ago sep oct nov dic".split(" ")
        for (m in 1..12) assertEquals("5 ${dec[m - 1]}", Fmt.dayShort(at(2026, m, 5, 8, 0), at(2026, 6, 6, 8, 0), tz))
    }
}
