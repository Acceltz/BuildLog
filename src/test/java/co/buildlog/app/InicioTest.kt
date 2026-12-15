package co.buildlog.app

import co.buildlog.app.HomeRules.CloudKind
import co.buildlog.app.HomeRules.Order
import co.buildlog.app.ui.Tone
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** 0.21, Inicio: orden y filtro, aviso de subida, línea de la tarjeta, última actividad, primera vez y buscar. */
class InicioTest {
    private fun shown(id: Long, name: String, last: Long, pinned: Boolean = false, archived: Boolean = false) = ProjectStats.Shown(
        ProjectStats.Row(GroupE(id, name, 1, archivedAt = if (archived) 5 else 0, info = ProjectInfo(pinned = pinned).json()), 0, 0, 0, 0, last), last)
    private fun names(l: List<ProjectStats.Shown>) = l.map { it.g.name }

    private val all = listOf(shown(1, "Bloque B", 50), shown(2, "Árbol", 90, pinned = true), shown(3, "Canal", 70, pinned = true),
        shown(4, "Zeta", 99, archived = true), shown(5, "Avenida", 10))

    // ---------- orden y filtro ----------
    @Test fun filtro_activosYArchivadosNoSeMezclan() {
        assertEquals(listOf("Árbol", "Canal", "Bloque B", "Avenida"), names(HomeRules.arrange(all, false, Order.ACTIVITY)))
        assertEquals(listOf("Zeta"), names(HomeRules.arrange(all, true, Order.ACTIVITY)))
        assertEquals(4 to 1, HomeRules.counts(all))
    }

    @Test fun orden_porNombreSinTildesNiMayusculas() {
        assertEquals(listOf("Árbol", "Avenida", "Bloque B", "Canal"), names(HomeRules.arrange(all, false, Order.NAME)))
    }

    @Test fun orden_fijadosPrimeroYLuegoLosDemasPorActividad() {
        assertEquals(listOf("Árbol", "Canal", "Bloque B", "Avenida"), names(HomeRules.arrange(all, false, Order.PINNED)))
        val l = listOf(shown(1, "A", 100), shown(2, "B", 10, pinned = true), shown(3, "C", 50))
        assertEquals(listOf("B", "A", "C"), names(HomeRules.arrange(l, false, Order.PINNED)))
        assertEquals(listOf("A", "C", "B"), names(HomeRules.arrange(l, false, Order.ACTIVITY)))
    }

    @Test fun orden_seRecuerdaPorSuClaveYLoRaroVuelveAlDeFabrica() {
        Order.entries.forEach { assertEquals(it, Order.parse(it.key)) }
        assertEquals(Order.ACTIVITY, Order.parse(null))
        assertEquals(Order.ACTIVITY, Order.parse("xyz"))
        assertEquals("Última actividad", Order.ACTIVITY.label)
    }

    // ---------- aviso de subida ----------
    @Test fun aviso_sinEquipoNoSale() {
        assertNull(HomeRules.uploadNotice(false, true, "Dropbox lleno", mapOf(1L to 3), setOf(1L)))
        assertNull(HomeRules.uploadNotice(false, false, "", mapOf(1L to 3), setOf(1L)))
    }

    @Test fun aviso_rojoSiLaUltimaFallo() {
        val n = HomeRules.uploadNotice(true, true, "el Dropbox está lleno", emptyMap(), emptySet())!!
        assertTrue(n.red); assertEquals("Dropbox: el Dropbox está lleno", n.text)
        // También con informes esperando: el error manda.
        assertTrue(HomeRules.uploadNotice(true, true, "código anulado", mapOf(1L to 2), setOf(1L))!!.red)
        assertTrue(HomeRules.uploadNotice(true, true, "", emptyMap(), emptySet())!!.text.startsWith("Dropbox: "))
    }

    @Test fun aviso_ambarSoloPorProyectosVinculados() {
        val n = HomeRules.uploadNotice(true, false, "", mapOf(1L to 2, 2L to 5), setOf(1L))!!
        assertFalse(n.red); assertEquals("2 informes esperan señal · se suben solos", n.text)
        assertEquals("1 informe espera señal · se sube solo", HomeRules.uploadNotice(true, false, "", mapOf(1L to 1), setOf(1L))!!.text)
        // Lo que espera un proyecto sin vincular no cuenta: no se va a subir.
        assertNull(HomeRules.uploadNotice(true, false, "", mapOf(2L to 5), setOf(1L)))
        assertNull(HomeRules.uploadNotice(true, false, "", mapOf(1L to 0), setOf(1L)))
    }

    // ---------- tarjeta ----------
    @Test fun linea_abscisasYLargo() {
        assertEquals("K12+000 → K14+880 · 2,88 km", HomeRules.routeLine(ProjectInfo(from = "K12+000", to = "K14+880")))
        assertEquals("K0+000 → K0+850 · 0,85 km", HomeRules.routeLine(ProjectInfo(from = "k0+0", to = "0+850")))
        assertEquals("", HomeRules.routeLine(ProjectInfo()))
        assertEquals("", HomeRules.routeLine(ProjectInfo(from = "K12+000")))
        assertEquals("", HomeRules.routeLine(ProjectInfo(from = "K14+000", to = "K12+000")))
    }

    @Test fun nube_soloSiEstaVinculado() {
        assertEquals(HomeRules.Cloud(CloudKind.NONE, ""), HomeRules.cloud(null, false, false, 3))
        assertEquals(HomeRules.Cloud(CloudKind.OK, "☁ al día"), HomeRules.cloud("Obra 1", true, true, 0))
        assertEquals(HomeRules.Cloud(CloudKind.PENDING, "☁ 2 por subir"), HomeRules.cloud("Obra 1", true, true, 2))
    }

    @Test fun nube_losAvisosDeHoySiguen() {
        val noMine = HomeRules.cloud("Obra 1", false, true, 0)
        assertEquals(CloudKind.WARN, noMine.kind); assertEquals("Dropbox: Obra 1 (no es de tus proyectos: no se sube)", noMine.text)
        val gone = HomeRules.cloud("Obra 1", false, false, 0)
        assertEquals(CloudKind.WARN, gone.kind); assertEquals("⚠ su carpeta de Dropbox ya no existe", gone.text)
    }

    @Test fun etiquetasDeLaTarjetaCompacta() {
        assertEquals(listOf("21 informes" to Tone.GRAY, "1 hallazgo" to Tone.RED, "2 planos" to Tone.GRAY),
            HomeRules.compactTags(21, 1, 2, 0, false).map { it.text to it.tone })
        assertEquals(listOf("1 informe" to Tone.GRAY, "2 por subir" to Tone.AMBER),
            HomeRules.compactTags(1, 0, 0, 2, true).map { it.text to it.tone })
        // Sin vincular no hay «por subir».
        assertEquals(listOf("9 informes"), HomeRules.compactTags(9, 0, 0, 2, false).map { it.text })
        assertEquals("3 hallazgos", HomeRules.compactTags(0, 3, 0, 0, false)[1].text)
    }

    @Test fun componenteYActividadDeLaTarjetaCompacta() {
        assertEquals("Obra", HomeRules.componentName(ProjectInfo(component = "OBRA")))
        assertEquals("", HomeRules.componentName(ProjectInfo()))
        assertEquals("Ambiental · 12 dic", HomeRules.subline(ProjectInfo(component = "AMBIENTAL"), "12 dic"))
        assertEquals("12 dic", HomeRules.subline(ProjectInfo(), "12 dic"))
    }

    // ---------- última actividad ----------
    private val tz = TimeZone.getTimeZone("America/Bogota")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long = Calendar.getInstance(tz).apply { clear(); set(y, mo - 1, d, h, mi) }.timeInMillis

    @Test fun actividad_hoyAyerYFecha() {
        val now = at(2026, 12, 14, 10, 0)
        assertEquals("Hoy 7:45 a. m.", HomeRules.shortActivity(at(2026, 12, 14, 7, 45), now, tz))
        assertEquals("Hoy 3:05 p. m.", HomeRules.shortActivity(at(2026, 12, 14, 15, 5), now, tz))
        assertEquals("Ayer 5:10 p. m.", HomeRules.shortActivity(at(2026, 12, 13, 17, 10), now, tz))
        assertEquals("12 dic", HomeRules.shortActivity(at(2026, 12, 12, 9, 0), now, tz))
        assertEquals("3 ene", HomeRules.shortActivity(at(2026, 1, 3, 9, 0), now, tz))
        assertEquals("30 dic 2025", HomeRules.shortActivity(at(2025, 12, 30, 9, 0), now, tz))
        assertEquals("", HomeRules.shortActivity(0, now, tz))
        // Medianoche y mediodía en 12 horas.
        assertEquals("Hoy 12:30 p. m.", HomeRules.shortActivity(at(2026, 12, 14, 12, 30), now, tz))
        assertEquals("Hoy 12:05 a. m.", HomeRules.shortActivity(at(2026, 12, 14, 0, 5), now, tz))
    }

    // ---------- primera vez ----------
    @Test fun primeraVez_cadaPasoSeMarcaSolo() {
        assertEquals(listOf(false, false, false), HomeRules.stepsDone(0, false, false))
        assertEquals(listOf(true, false, false), HomeRules.stepsDone(1, false, false))
        assertEquals(listOf(true, true, false), HomeRules.stepsDone(2, true, false))
        assertEquals(listOf(true, true, true), HomeRules.stepsDone(1, true, true))
    }

    @Test fun primeraVez_desapareceAlCumplirlosTresYNoVuelve() {
        assertTrue(HomeRules.showFirstSteps(listOf(true, true, false), remembered = false))
        assertFalse(HomeRules.showFirstSteps(listOf(true, true, true), remembered = false))
        // Aunque después se borre todo, una vez cumplidos no vuelve.
        assertFalse(HomeRules.showFirstSteps(listOf(false, false, false), remembered = true))
        assertTrue(HomeRules.stepsAllDone(listOf(true, true, true)))
        assertFalse(HomeRules.stepsAllDone(listOf(true, false, true)))
    }

    // ---------- buscar ----------
    private fun g(id: Long, name: String) = GroupE(id, name, 1)
    private fun r(id: Long, gid: Long, title: String, at: Long = id, deleted: Long = 0) = ReportE(id, gid, title, at, deletedAt = deleted)

    @Test fun buscar_proyectosPorNombreSinTildesNiMayusculas() {
        val gs = listOf(g(1, "Vía de ejemplo · Tramo 2"), g(2, "Edificio Bloque B"))
        val f = HomeRules.search("VIA", gs, emptyList(), emptySet())
        assertEquals(listOf(1L), f.projects.map { it.id })
        assertTrue(f.reports.isEmpty())
    }

    @Test fun buscar_informesPorTituloOPorLoQueDiceAdentro() {
        val gs = listOf(g(1, "A"), g(2, "B"))
        val rs = listOf(r(1, 1, "Informe diario 12 dic"), r(2, 2, "Visita"), r(3, 1, "Otro", at = 30), r(4, 1, "Borrado diario", deleted = 9))
        val f = HomeRules.search("diario", gs, rs, setOf(2L, 3L))
        // El del título, y los dos que tienen adentro lo buscado; el de la papelera no; los más nuevos primero.
        assertEquals(listOf(3L, 2L, 1L), f.reports.map { it.id })
    }

    @Test fun buscar_loDeProyectosBorradosOSinProyectoNoSale() {
        val f = HomeRules.search("x", listOf(g(1, "X1")), listOf(r(1, 7, "x en otro proyecto"), r(2, 1, "x")), setOf(1L))
        assertEquals(listOf(2L), f.reports.map { it.id })
    }

    @Test fun buscar_vacioNoDaNada() {
        val f = HomeRules.search("  ", listOf(g(1, "A")), listOf(r(1, 1, "A")), setOf(1L))
        assertTrue(f.projects.isEmpty() && f.reports.isEmpty())
    }

    // ---------- vincular a Dropbox en «Nuevo proyecto» ----------
    // ---------- «Nuevo proyecto»: lo escrito no se pierde (A12-3) ----------
    @Test fun hojaNuevoProyecto_sinNadaEscritoSePuedeCerrar() {
        assertFalse(HomeRules.dirty("", ProjectInfo()))
        assertFalse(HomeRules.dirty("   ", ProjectInfo(from = "  ", contract = " ")))
        // Lo que no se escribe (portada de fábrica, fijado) no cuenta.
        assertFalse(HomeRules.dirty("", ProjectInfo(autoCover = false, pinned = true, cover = "shot:3")))
    }

    @Test fun hojaNuevoProyecto_cualquierCosaEscritaPreguntaAntesDeCerrar() {
        assertTrue(HomeRules.dirty("Canal", ProjectInfo()))
        assertTrue(HomeRules.dirty("", ProjectInfo(component = "OBRA")))
        assertTrue(HomeRules.dirty("", ProjectInfo(from = "K12+000")))
        assertTrue(HomeRules.dirty("", ProjectInfo(to = "K14+880")))
        assertTrue(HomeRules.dirty("", ProjectInfo(contract = "123-2026")))
        // «Más datos»
        assertTrue(HomeRules.dirty("", ProjectInfo(entity = "IDU")))
        assertTrue(HomeRules.dirty("", ProjectInfo(contractor = "X")))
        assertTrue(HomeRules.dirty("", ProjectInfo(supervisor = "X")))
        assertTrue(HomeRules.dirty("", ProjectInfo(town = "Tunja")))
        assertTrue(HomeRules.dirty("", ProjectInfo(code = "AC9")))
    }

    @Test fun vincular_carpetaConElMismoNombreSinTildesNiMayusculas() {
        val fs = listOf("Puente Fontibón", "Canal")
        assertEquals("Puente Fontibón", HomeRules.matchFolder("  puente  fontibon ", fs))
        assertNull(HomeRules.matchFolder("Puente", fs))
        assertNull(HomeRules.matchFolder("", fs))
        // Dos carpetas que se escriben igual: ante la duda no se vincula.
        assertNull(HomeRules.matchFolder("canal", listOf("Canal", "CANAL")))
    }

    @Test fun vincular_loQueSeEscogeManda_yNuncaSeCreaCarpeta() {
        val fs = listOf("Canal")
        assertEquals("Canal", HomeRules.linkFolder(null, null, "canal", fs))      // solo, por el nombre
        assertNull(HomeRules.linkFolder(false, null, "canal", fs))                  // apagado a mano
        assertEquals("Otra", HomeRules.linkFolder(true, "Otra", "canal", fs))       // escogida con la lista
        assertNull(HomeRules.linkFolder(true, null, "Nuevo", fs))                   // prendido sin carpeta: nada
        assertNull(HomeRules.linkFolder(null, null, "Nuevo", fs))
    }
}
