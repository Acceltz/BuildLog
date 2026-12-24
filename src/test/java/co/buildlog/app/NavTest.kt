package co.buildlog.app

import co.buildlog.app.ui.SettingsPage
import org.junit.Assert.*
import org.junit.Test

/**
 * La pantalla abierta y la pila de «Atrás» se guardan como texto corto cuando Android cierra la app (dictado, cámara o un
 * permiso encima): al volver, la app abre la misma pantalla y no Inicio (P2 y C2 de la pasada de caos de la 0.16.0).
 */
class NavTest {
    private val all = listOf(Screen.Home, Screen.Group(3), Screen.Report(12), Screen.Annotate(40), Screen.Edit(41), Screen.Templates,
        Screen.Export(12), Screen.Exports, Screen.Team, Screen.Settings, Screen.Help, Screen.About, Screen.Privacy, Screen.Trash,
        Screen.Support, Screen.Findings(3), Screen.Camera(12, 40, 41), Screen.Camera(0), Screen.Photos, Screen.PhotosFor(12), Screen.Map, Screen.ReportMap(12),
        Screen.Sketches, Screen.SketchEdit("esquema-1734000000000"), Screen.SketchEdit("con:dos puntos y espacios"),
        Screen.Reports, Screen.FindingCard(77), Screen.Contract("k:1 | a"), Screen.ContractPart("k:1 | a", "actas")) +
        SettingsPage.entries.map { Screen.SettingsPart(it) }

    @Test fun cadaPantalla_seGuardaYVuelveIgual() {
        all.forEach { s -> assertEquals(s.toString(), s, Screen.decode(s.code())) }
        assertEquals("cada pantalla con su propio texto", all.size, all.map { it.code() }.toSet().size)
    }

    @Test fun ids_grandes() {
        assertEquals(Screen.Edit(Long.MAX_VALUE), Screen.decode(Screen.Edit(Long.MAX_VALUE).code()))
    }

    @Test fun loQueNoSeEntiende_noAbreNada() {
        listOf("", "Nada", "Edit", "Edit:", "Edit:x", "Report:1:2", "Camera:1", "SettingsPart:NO_EXISTE", "Home:3", "PhotosFor:", "Photos:3", "Contract", "Contract:", "ContractPart:k", "ContractPart:k\u001F").forEach {
            assertNull(it, Screen.decode(it))
        }
    }

    /** Etapa 4 (menor): un doble toque abría la misma pantalla dos veces y había que tocar «Atrás» dos veces. */
    @Test fun dobleToque_noApilaLaMismaPantalla() {
        val stack = mutableListOf<Screen>(Screen.Home)
        assertTrue(Screen.push(stack, Screen.Group(1), Screen.Report(7)))
        assertEquals(listOf(Screen.Home, Screen.Group(1)), stack)
        assertFalse("la misma que está abierta", Screen.push(stack, Screen.Report(7), Screen.Report(7)))
        assertEquals(listOf(Screen.Home, Screen.Group(1)), stack)
        assertTrue("otra pantalla sí", Screen.push(stack, Screen.Report(7), Screen.Edit(70)))
        assertEquals(listOf(Screen.Home, Screen.Group(1), Screen.Report(7)), stack)
    }

    /** Etapa 4 (hallazgo 6): el aviso «Datos comunes» del informe recién creado también vuelve si Android cierra la app dictando. */
    @Test fun datosComunes_seGuardanYVuelvenIguales() {
        for (f in listOf(Carry.Fresh(12, listOf(120, 121, 125), "Informe SST 11-12-2026; turno «A», con comas"),
            Carry.Fresh(Long.MAX_VALUE, listOf(1), ""), Carry.Fresh(3, emptyList(), "x"))) {
            assertEquals(f, freshDecode(freshCode(f)))
        }
        listOf(null, "", "x", "12", "a;1;b", "12;x;", "12;1,y;").forEach { assertNull(it, freshDecode(it)) }
    }

    @Test fun pilaGuardada_vuelveEnOrden() {
        val pila = listOf(Screen.Home, Screen.Group(1), Screen.Report(7), Screen.Edit(70))
        assertEquals(pila, Screen.restore(pila.map { it.code() }))
        // Una pantalla que ya no existe en esta versión se salta; las demás quedan.
        assertEquals(listOf(Screen.Home, Screen.Report(7)), Screen.restore(listOf("Home", "Vieja:3", "Report:7")))
        assertEquals(emptyList<Screen>(), Screen.restore(null))
    }
}
