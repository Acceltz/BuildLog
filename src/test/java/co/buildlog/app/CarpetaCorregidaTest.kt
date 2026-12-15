package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/**
 * Etapa 4 (hallazgo 9): si el administrador solo corrige mayúsculas o tildes de la carpeta del proyecto en Dropbox («PROYECTO CRA 9»
 * → «Proyecto Cra 9»), la huella de cada informe cambia porque lleva el nombre del proyecto. Sin cambios en el informe, el PDF
 * es idéntico: se guarda la huella nueva sin volver a subir. La huella misma no cambia (HuellaTest).
 */
class CarpetaCorregidaTest {
    private val r = ReportE(id = 7, groupId = 1, title = "Informe diario", createdAt = 1_700_000_000_000)
    private val items = listOf(ItemE(id = 70, reportId = 7, position = 0, type = "text", title = "Avance", body = "Fundida la placa"))
    private fun fp(project: String, its: List<ItemE> = items) =
        Sync.fingerprint(project + '\u0001' + "Obra Cra 9", r, its, PdfSettings(), emptyMap())

    @Test fun soloMayusculasOTildes_noSeVuelveASubir() {
        val saved = fp("PROYECTO CRA 9")
        assertTrue(Sync.onlyRespelled(saved, "Proyecto Cra 9", listOf("PROYECTO CRA 9")) { fp(it) })
        assertTrue("tildes", Sync.onlyRespelled(fp("Fontibon"), "Fontibón", listOf(null, "Fontibon")) { fp(it) })
    }

    @Test fun conOtroCambio_siSeSube() {
        val saved = fp("PROYECTO CRA 9")
        val edited = items + ItemE(id = 71, reportId = 7, position = 1, type = "text", body = "cambio")
        assertFalse(Sync.onlyRespelled(saved, "Proyecto Cra 9", listOf("PROYECTO CRA 9")) { fp(it, edited) })
    }

    @Test fun otroProyecto_noCuenta() {
        // Aunque la huella con el nombre viejo coincida, «CRA 90» no es «Cra 9» escrito de otra forma: es otra carpeta.
        val saved = fp("PROYECTO CRA 90")
        assertFalse(Sync.onlyRespelled(saved, "Proyecto Cra 9", listOf("PROYECTO CRA 90")) { fp(it) })
    }

    @Test fun nuncaSubido_oSinNombreViejo_seSube() {
        assertFalse(Sync.onlyRespelled(null, "Proyecto Cra 9", listOf("PROYECTO CRA 9")) { fp(it) })
        assertFalse(Sync.onlyRespelled(fp("PROYECTO CRA 9"), "Proyecto Cra 9", listOf(null)) { fp(it) })
        assertFalse(Sync.onlyRespelled(fp("PROYECTO CRA 9"), "Proyecto Cra 9", emptyList()) { fp(it) })
    }

    @Test fun laHuellaNoCambia() {
        // Lo que se guarda es la huella de siempre con el nombre nuevo: la próxima sincronización ya la encuentra igual.
        assertNotEquals(fp("PROYECTO CRA 9"), fp("Proyecto Cra 9"))
        assertEquals(fp("Proyecto Cra 9"), Sync.fingerprint("Proyecto Cra 9" + '\u0001' + "Obra Cra 9", r, items, PdfSettings(), emptyMap()))
    }
}
