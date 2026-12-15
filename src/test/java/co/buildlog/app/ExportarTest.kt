package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/**
 * Etapa 4 (hallazgo 1): el PDF del informe A tarda un minuto; mientras tanto se abre «Exportar» del informe B. Al terminar, B
 * mostraba el PDF de A como «PDF listo» y «Subir a Dropbox» lo subía con el título de B. Ahora el resultado solo se muestra si
 * el informe que se exportó sigue abierto en «Exportar»; el de A queda guardado para cuando se vuelva a abrir A.
 */
class ExportarTest {
    @Test fun elPdfDeOtroInforme_noSeMuestra() {
        val a = 11L; val b = 12L
        assertTrue("sigue abierto el mismo informe", exportShows(open = a, done = a))
        assertFalse("se abrió Exportar de otro informe", exportShows(open = b, done = a))
        assertFalse("no hay ningún informe abierto en Exportar", exportShows(open = 0L, done = a))
    }
}
