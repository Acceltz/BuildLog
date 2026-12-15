package co.buildlog.app

import co.buildlog.app.ui.Tone
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 0.21, proyecto › pestaña Informes: chips del filtro con su número, etiquetas de cada fila (Abierto o Cerrado; Por subir o Subido),
 * la línea de la fila, qué informes escogidos se pueden compartir y la búsqueda.
 */
class ProyectoInformesTest {
    private fun r(id: Long, tags: String = "", closed: Long = 0, created: Long = id) =
        ReportE(id, 1, "Informe $id", created, tags = tags, closedAt = closed)

    // ---------- chips ----------
    @Test fun chips_todosPrimeroConSuNumero_yElMasGrandePrimero() {
        val l = listOf(r(1, "SST"), r(2, "OBRA"), r(3, "OBRA"), r(4, "OBRA"), r(5, "SST"), r(6, "AMBIENTAL"))
        val c = ProjectReports.chips(l)
        assertEquals(listOf("" to 6, "OBRA" to 3, "SST" to 2, "AMBIENTAL" to 1), c.map { it.tag to it.count })
        assertEquals("Todos", c[0].label)
        assertEquals(Components.tagName("OBRA"), c[1].label)
    }

    @Test fun chips_unaSolaEtiquetaYTodosLaTienen_noSalen() {
        assertTrue(ProjectReports.chips(listOf(r(1, "OBRA"), r(2, "OBRA"))).isEmpty())
        assertTrue(ProjectReports.chips(emptyList()).isEmpty())
        assertTrue(ProjectReports.chips(listOf(r(1), r(2))).isEmpty())
    }

    @Test fun chips_unaEtiquetaYAlgunoSinEtiqueta_salen() {
        val c = ProjectReports.chips(listOf(r(1, "OBRA"), r(2)))
        assertEquals(listOf("" to 2, "OBRA" to 1), c.map { it.tag to it.count })
    }

    @Test fun chips_unInformeConVariasEtiquetasCuentaEnCadaUna() {
        val c = ProjectReports.chips(listOf(r(1, "OBRA,SST"), r(2, "OBRA")))
        assertEquals(listOf("" to 2, "OBRA" to 2, "SST" to 1), c.map { it.tag to it.count })
    }

    @Test fun filtro_porEtiqueta() {
        val l = listOf(r(1, "SST"), r(2, "OBRA,SST"), r(3))
        assertEquals(listOf(1L, 2L), ProjectReports.filter(l, "SST").map { it.id })
        assertEquals(3, ProjectReports.filter(l, "").size)
    }

    // ---------- etiquetas de la fila ----------
    @Test fun estados_abiertoPorSubir() {
        val s = ProjectReports.states(r(1), mapOf(1L to false))
        assertEquals(listOf("Abierto" to Tone.BLUE, "Por subir" to Tone.AMBER), s.map { it.text to it.tone })
    }

    @Test fun estados_cerradoSubido() {
        val s = ProjectReports.states(r(1, closed = 5), mapOf(1L to true))
        assertEquals(listOf("Cerrado" to Tone.GRAY, "Subido" to Tone.GREEN), s.map { it.text to it.tone })
    }

    @Test fun estados_sinVincularOVacio_soloAbiertoOCerrado() {
        assertEquals(listOf("Abierto"), ProjectReports.states(r(1), emptyMap()).map { it.text })
        assertEquals(listOf("Cerrado"), ProjectReports.states(r(2, closed = 9), mapOf(1L to true)).map { it.text })
    }

    @Test fun estados_nuncaEnviadoDevueltoNiAprobado() {
        val all = listOf(r(1), r(2, closed = 1)).flatMap { ProjectReports.states(it, mapOf(1L to true, 2L to false)) }.map { it.text }
        assertTrue(all.none { it in listOf("Enviado", "Devuelto", "Aprobado") })
    }

    // ---------- línea de la fila ----------
    private val zone = ZoneId.of("America/Bogota")
    private fun ms(y: Int, m: Int, d: Int, h: Int, min: Int) = ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun linea_hoy() {
        val now = ms(2026, 12, 14, 18, 0)
        assertEquals("hoy 7:45 a. m. · 12 fotos · 1 plano", ProjectReports.line(ms(2026, 12, 14, 7, 45), 12, 1, now, zone))
    }

    @Test fun linea_singularYSinPlanos() {
        val now = ms(2026, 12, 14, 18, 0)
        assertEquals("hoy 5:05 p. m. · 1 foto", ProjectReports.line(ms(2026, 12, 14, 17, 5), 1, 0, now, zone))
        assertEquals("hoy 7:45 a. m. · 0 fotos · 3 planos", ProjectReports.line(ms(2026, 12, 14, 7, 45), 0, 3, now, zone))
    }

    @Test fun linea_ayerOtroDiaYOtroAnio() {
        val now = ms(2026, 12, 14, 18, 0)
        assertTrue(ProjectReports.line(ms(2026, 12, 13, 23, 59), 2, 0, now, zone).startsWith("ayer 11:59 p. m. · "))
        assertEquals("9 dic 8:00 a. m. · 2 fotos", ProjectReports.line(ms(2026, 12, 9, 8, 0), 2, 0, now, zone))
        assertEquals("9 ene 2026 8:00 a. m. · 2 fotos", ProjectReports.line(ms(2026, 1, 9, 8, 0), 2, 0, ms(2027, 3, 1, 8, 0), zone))
    }

    @Test fun linea_horaDeMedianoche() {
        val now = ms(2026, 12, 14, 18, 0)
        assertTrue(ProjectReports.line(ms(2026, 12, 14, 0, 5), 0, 0, now, zone).startsWith("hoy 12:05 a. m. · "))
    }

    // ---------- planos por informe ----------
    @Test fun planos_cuentaSoloLosSketchPorInforme() {
        val items = listOf(ItemE(1, 10, 0, "sketch"), ItemE(2, 10, 1, "sketch"), ItemE(3, 11, 0, "sketch"), ItemE(4, 10, 2, "photo"))
        assertEquals(mapOf(10L to 2, 11L to 1), ProjectReports.planCounts(items))
    }

    // ---------- compartir varios ----------
    @Test fun compartir_separaLosQueTienenPdfAlDia() {
        val s = ProjectReports.shareSplit(listOf(1, 2, 3, 4), setOf(2, 4))
        assertEquals(listOf(2L, 4L), s.ready)
        assertEquals(2, s.missing)
        assertTrue(ProjectReports.shareNote(2).contains("2 informes"))
        assertTrue(ProjectReports.shareNote(1).contains("1 informe "))
        assertEquals("", ProjectReports.shareNote(0))
    }

    @Test fun compartir_ningunoListo() {
        val s = ProjectReports.shareSplit(listOf(1, 2), emptySet())
        assertTrue(s.ready.isEmpty()); assertEquals(2, s.missing)
    }

    // ---------- cabecera ----------
    @Test fun subtitulo_abscisasYComponente() {
        assertEquals("K12+000 → K14+880 · 2,88 km · Obra", ProjectReports.subtitle(ProjectInfo(from = "K12+000", to = "K14+880", component = "OBRA")))
        assertEquals("SST", ProjectReports.subtitle(ProjectInfo(component = "SST")))
        assertEquals("K12+000 → K14+880 · 2,88 km", ProjectReports.subtitle(ProjectInfo(from = "K12+000", to = "K14+880")))
        assertEquals("", ProjectReports.subtitle(ProjectInfo()))
        // La misma línea que la tarjeta del Inicio: normalizada («k12+0 → 14880»), y solo si el tramo es válido (la final después de la inicial).
        assertEquals("K12+000 → K14+880 · 2,88 km", ProjectReports.subtitle(ProjectInfo(from = "k12+0", to = "14880")))
        assertEquals("", ProjectReports.subtitle(ProjectInfo(from = "K14+880", to = "K12+000")))
        assertEquals(HomeRules.routeLine(ProjectInfo(from = "K1+0", to = "K3+0")), ProjectReports.subtitle(ProjectInfo(from = "K1+0", to = "K3+0")))
        // Una sola abscisa no se muestra.
        assertEquals("", ProjectReports.subtitle(ProjectInfo(from = "K12+000")))
    }

    @Test fun pestanaInicial_deLaBarraOInformes() {
        assertEquals(0, ProjectReports.startTab(null))
        assertEquals(3, ProjectReports.startTab(3))
        assertEquals(0, ProjectReports.startTab(9))
        assertEquals(0, ProjectReports.startTab(-1))
    }

    // ---------- buscar ----------
    @Test fun buscar_informesPorTitulo_yElInformeDeCadaElemento() {
        val l = listOf(r(1).copy(title = "Informe Obra 14 dic"), r(2).copy(title = "Semanal"))
        assertEquals(listOf(1L), ProjectReports.byTitle(l, "obra").map { it.id })
        assertEquals(emptyList<ReportE>(), ProjectReports.byTitle(l, "  "))
        val items = listOf(ItemE(5, 2, 0, "text"), ItemE(6, 1, 0, "photo"), ItemE(7, 2, 1, "text"))
        assertEquals(listOf(2L, 1L), ProjectReports.reportsOf(items))
    }
}
