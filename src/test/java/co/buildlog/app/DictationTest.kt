package co.buildlog.app

import co.buildlog.app.ui.Dictation
import org.junit.Assert.*
import org.junit.Test

/**
 * Un dictado que llega cuando Android ya cerró y volvió a crear la app (C2 de la pasada de caos de la 0.16.0): solo lo recibe
 * la misma pantalla restaurada, nunca otra apertura del campo (p. ej. el diálogo de otra foto en la misma posición).
 */
class DictationTest {
    @Test fun elCampoQueAbrioElDictado_loRecibe() {
        assertTrue(Dictation.accept(mine = true, touched = false))
        assertTrue(Dictation.accept(mine = true, touched = true))
    }

    @Test fun laPantallaRestaurada_loRecibeSiNoSeHaTocadoNada() {
        assertTrue(Dictation.accept(mine = false, touched = false))
    }

    @Test fun otraAperturaDelCampo_noLoRecibe() {
        assertFalse(Dictation.accept(mine = false, touched = true))
    }
}
