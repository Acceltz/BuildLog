package co.buildlog.app

import co.buildlog.app.camera.CamLayout
import co.buildlog.app.camera.CamStart
import co.buildlog.app.ui.AppNav
import co.buildlog.app.ui.BarTab
import co.buildlog.app.ui.SettingsPage
import org.junit.Assert.*
import org.junit.Test

/** La barra de abajo (0.21): cuál va escogido, dónde sale, qué abren «Foto» e «Informe» y qué pantallas usan todo el ancho. */
class BarraTest {
    private fun r(id: Long, g: Long, closed: Boolean = false, deleted: Boolean = false, at: Long = id) =
        ReportE(id = id, groupId = g, title = "I$id", createdAt = at, closedAt = if (closed) 5 else 0, deletedAt = if (deleted) 5 else 0)
    private fun g(id: Long, at: Long = id, deleted: Boolean = false) = GroupE(id = id, name = "Obra $id", createdAt = at, deletedAt = if (deleted) 5 else 0)

    @Test fun cualVaEscogido() {
        assertEquals(BarTab.INICIO, AppNav.selected(Screen.Home))
        assertEquals(BarTab.INICIO, AppNav.selected(Screen.Group(1)))
        assertEquals(BarTab.INICIO, AppNav.selected(Screen.Findings(1)))
        assertEquals(BarTab.MAPA, AppNav.selected(Screen.Map))
        assertEquals(BarTab.PLANOS, AppNav.selected(Screen.Sketches))
        assertEquals(BarTab.INFORME, AppNav.selected(Screen.Report(4)))
        assertNull(AppNav.selected(Screen.Camera(0)))
    }

    @Test fun dondeSale() {
        listOf(Screen.Home, Screen.Group(1), Screen.Report(2), Screen.Findings(1), Screen.Map, Screen.Sketches).forEach { assertTrue("$it", AppNav.showsBar(it)) }
        val no = listOf(Screen.Camera(0), Screen.Camera(3, 1, 2), Screen.Photos, Screen.PhotosFor(3), Screen.Annotate(1), Screen.Edit(1), Screen.Export(1),
            Screen.ReportMap(2), Screen.SketchEdit("a"), Screen.Settings, Screen.Team, Screen.Templates, Screen.Exports, Screen.Trash, Screen.Help,
            Screen.Support, Screen.About, Screen.Privacy, Screen.Contract("k"), Screen.ContractPart("k", "actas")) + SettingsPage.entries.map { Screen.SettingsPart(it) }
        no.forEach { assertFalse("$it", AppNav.showsBar(it)); assertNull("$it", AppNav.selected(it)) }
    }

    @Test fun quePantallasUsanTodoElAncho() {
        listOf(Screen.Map, Screen.ReportMap(1), Screen.Camera(0), Screen.Annotate(1), Screen.SketchEdit("a")).forEach { assertTrue("$it", AppNav.fullWidth(it)) }
        listOf(Screen.Home, Screen.Group(1), Screen.Report(1), Screen.Sketches, Screen.Settings, Screen.Edit(1)).forEach { assertFalse("$it", AppNav.fullWidth(it)) }
        assertEquals(840, AppNav.MAX_WIDTH_DP)
    }

    @Test fun columnaALaIzquierda_conTabletaOAcostado() {
        assertFalse(AppNav.sideBar(411, false))
        assertTrue(AppNav.sideBar(600, false))
        assertTrue(AppNav.sideBar(411, true))
    }

    @Test fun foto_delInformeAbierto_oDelModoFoto() {
        val rs = listOf(r(1, 1), r(2, 1, closed = true), r(3, 1, deleted = true))
        assertEquals(Screen.Camera(1), AppNav.cameraFor(Screen.Report(1), rs))
        assertEquals(Screen.Camera(0), AppNav.cameraFor(Screen.Report(2), rs))
        assertEquals(Screen.Camera(0), AppNav.cameraFor(Screen.Report(3), rs))
        assertEquals(Screen.Camera(0), AppNav.cameraFor(Screen.Report(9), rs))
        assertEquals(Screen.Camera(0), AppNav.cameraFor(Screen.Home, rs))
        assertEquals(Screen.Camera(0), AppNav.cameraFor(Screen.Group(1), rs))
    }

    @Test fun foto_carpetaDelProyecto_yElInformeSeSuelta() {
        val gs = listOf(g(1), g(2))
        assertEquals("Obra 2", AppNav.folderOf(gs[1], gs, emptyList()))
        val rs = listOf(r(10, 1), r(20, 2))
        assertEquals(10L, AppNav.keepReport(10, rs, 1))
        assertEquals(0L, AppNav.keepReport(20, rs, 1))
        assertEquals(0L, AppNav.keepReport(99, rs, 1))
        assertEquals(0L, AppNav.keepReport(0, rs, 1))
    }

    @Test fun informe_esLaListaDeInformes_conLaBarra() {
        // 0.22 (pedido del usuario): «Informe» muestra la lista; ya no abre el más reciente ni tiene «mantener».
        assertTrue(AppNav.showsBar(Screen.Reports))
        assertEquals(BarTab.INFORME, AppNav.selected(Screen.Reports))
        assertEquals(BarTab.INFORME, AppNav.selected(Screen.Report(4)))
        assertFalse(AppNav.fullWidth(Screen.Reports))
        // La ficha del hallazgo va sin la barra.
        assertFalse(AppNav.showsBar(Screen.FindingCard(4)))
    }

    @Test fun proyectoDeNuevoInforme() {
        val gs = listOf(g(1, at = 10), g(2, at = 20), g(3, at = 30, deleted = true))
        assertEquals(1L, AppNav.projectForNew(1, gs))
        assertEquals(2L, AppNav.projectForNew(0, gs))
        assertEquals(2L, AppNav.projectForNew(3, gs)) // el actual está en la papelera
        assertEquals(0L, AppNav.projectForNew(0, emptyList()))
    }

    @Test fun fotoMantenida_avisoDeUnaSolaVez() {
        CamStart.video = true
        assertTrue(CamStart.take())
        assertFalse(CamStart.take())
    }

    @Test fun camara_yaNoTieneElBotonDeLosModos_yLoGuardadoSeIgnora() {
        assertFalse(CamLayout.ITEMS.any { it.key == "modes" })
        assertFalse("modes" in CamLayout.ITEMS_KEYS)
        // Lo guardado de antes (con «modes») se filtra con ITEMS_KEYS: el obturador y las demás siguen igual.
        val saved = setOf("modes", "grid").filter { it in CamLayout.ITEMS_KEYS }.toSet()
        assertEquals(setOf("grid"), saved)
    }

    /** MainVm no corre en el PC: se arma su pila con [Screen.push], igual que home(), go() y back() de MainVm. */
    private class Pila(var screen: Screen = Screen.Home) {
        val stack = mutableListOf<Screen>()
        fun home() { stack.clear(); screen = Screen.Home }
        fun go(s: Screen) { if (Screen.push(stack, screen, s)) screen = s }
        fun mode(s: Screen) { home(); if (s != Screen.Home) go(s) }
        fun back(): Boolean { if (stack.isEmpty()) return false; screen = stack.removeAt(stack.size - 1); return true }
    }

    @Test fun atras_desdeMapaPlanosEInforme_vuelveAlInicio_yDelInicioSale() {
        listOf(Screen.Map, Screen.Sketches).forEach { s ->
            val p = Pila(Screen.Group(3)); p.mode(s)
            assertEquals(s, p.screen)
            assertTrue(p.back()); assertEquals(Screen.Home, p.screen)
            assertFalse("del Inicio sale de la app", p.back())
        }
        // «Informe» de la barra: la lista; el informe abierto desde ella vuelve a la lista y la lista al Inicio.
        val p = Pila(Screen.Report(3)); p.mode(Screen.Reports); p.go(Screen.Report(7))
        assertTrue(p.back()); assertEquals(Screen.Reports, p.screen)
        assertTrue(p.back()); assertEquals(Screen.Home, p.screen)
        assertFalse(p.back())
        // Foto desde la barra: Atrás vuelve a donde estaba.
        val q = Pila(Screen.Group(3)); q.go(Screen.Camera(0))
        assertTrue(q.back()); assertEquals(Screen.Group(3), q.screen)
    }
}
