package co.buildlog.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La subida automática a Dropbox no avisaba lo que no salió en el PDF (signos, textos cortados). Ahora lo dice el resumen de la
 * sincronización (Equipo Dropbox), sin aviso en el Inicio: no es un error y el PDF sí subió (etapa 3).
 */
class AvisoSubidaTest {
    @Test fun sinAvisos_igualQueAntes() {
        val r = Sync.Result(1, 0, emptyList(), emptyList())
        assertEquals("Se subió 1 informe", r.message)
    }

    @Test fun conAvisos_loDiceSinAlarma() {
        val r = Sync.Result(0, 0, emptyList(), emptyList(), noticed = listOf("Informe 12", "Visita SST"))
        assertTrue(r.message, r.message.startsWith("Todo al día"))
        assertTrue(r.message, r.message.contains("«Informe 12», «Visita SST»"))
        assertTrue(r.message, r.message.contains("Exportar"))
        assertTrue(r.ok)
        assertFalse(r.alert)
    }
}
