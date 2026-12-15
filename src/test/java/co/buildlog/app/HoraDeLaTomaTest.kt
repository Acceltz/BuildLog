package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/**
 * Etapa 4 (hallazgo 17): la foto de la cámara entraba al informe con la hora en que se guardó, no la de la toma. Tras 20 fotos
 * seguidas la última salía con un minuto de atraso, y una que esperaba en la cola cuando Android cerró la app (viernes 17:50)
 * salía con la hora en que se volvió a abrir (lunes 7:30). Ahora lleva la hora de la toma; sin ella (0), la de ahora, como antes.
 */
class HoraDeLaTomaTest {
    private val viernes = 1_765_579_800_000L // 2025-12-12 17:50 en Bogotá
    private val lunes = viernes + 2 * 86_400_000L + 13 * 3_600_000L + 40 * 60_000L

    @Test fun laHoraDeLaToma_noLaDeGuardar() {
        assertEquals(viernes, shotTime(takenAt = viernes, now = lunes))
    }

    @Test fun sinHoraDeLaToma_laDeAhora() {
        assertEquals(lunes, shotTime(takenAt = 0L, now = lunes))
        assertEquals("una hora imposible tampoco cuenta", lunes, shotTime(takenAt = -5L, now = lunes))
    }
}
