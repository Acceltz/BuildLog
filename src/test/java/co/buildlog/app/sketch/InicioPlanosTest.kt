package co.buildlog.app.sketch

import co.buildlog.app.GroupE
import co.buildlog.app.ItemE
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.ui.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Inicio de Planos, pestaña Planos del proyecto y hoja «Nuevo plano» (0.23): lo que se decide sin pantalla. */
class InicioPlanosTest {
    private val recibido = PlanBase("abc123", "Planta de prueba V1.dwg", How.GUESS, 9377, Fit(P(0.0, 0.0), P(0.0, 0.0), 1.0, 0.0))
    private fun plano(id: String, title: String = "Plano", base: PlanBase? = null, rev: Int? = null, draft: Boolean = false, gid: Long? = 1L,
                      number: String = "") =
        Sketch(id, title, "Vía", 1_000L, 2_000L, groupId = gid, base = base, plan = PlanInfo(number = number)).let { s ->
            if (rev == null) s else s.copy(issued = Issued(rev, if (draft) "otra" else PlanIssue.key(s), 3_000L))
        }

    @Test fun cancelarAlAbrirUnArchivo_noDejaUnBorradorVacio() {
        // Emulador 0.25.0: cada «Cancelar» al abrir un archivo dejaba un plano vacío «Borrador» en la lista.
        assertTrue(emptyForPlan(plano("a")))
        assertFalse(emptyForPlan(plano("b", base = recibido)))
        val ed = java.io.File("src/main/java/co/buildlog/app/sketch/SketchEditor.kt").readText()
        assertTrue(ed.contains("openPlan(it, fresh = true)"))
        assertTrue(ed.contains("onCancelled = {") && ed.contains("SketchStore.purge(ctx, sid)"))
        assertTrue(ed.contains("if (!discarded && ed.sk !== saved"))
        val ui = java.io.File("src/main/java/co/buildlog/app/sketch/PlanBaseUi.kt").readText()
        assertTrue(ui.contains("if (st.cancel) { onCancelled(); return }"))
    }

    @Test fun estadoDeLaTarjeta() {
        assertEquals("1.520 no se ven" to Tone.AMBER, PlanCards.state(plano("a", base = recibido), 1520))
        assertEquals("Emitido Rev 2" to Tone.GREEN, PlanCards.state(plano("b", rev = 2), -1))
        assertEquals("Borrador" to Tone.GRAY, PlanCards.state(plano("c", rev = 2, draft = true), 0))
        assertNull(PlanCards.state(plano("d"), -1))
    }

    @Test fun etiquetasDeLaPestanaDelProyecto() {
        assertEquals(listOf("Recibido", "152 no se ven"), PlanCards.tags(plano("a", base = recibido), 152, 0).map { it.text })
        assertEquals(true, PlanCards.tags(plano("a", base = recibido), 152, 0)[1].missing)
        assertEquals(listOf("Recibido", "Todo se ve"), PlanCards.tags(plano("a", base = recibido), 0, 0).map { it.text })
        assertEquals(listOf("Recibido"), PlanCards.tags(plano("a", base = recibido), -1, 0).map { it.text }) // aún no se ha abierto
        assertEquals(listOf("Emitido Rev 2", "En 2 informes"), PlanCards.tags(plano("b", rev = 2), -1, 2).map { it.text })
        assertEquals(listOf("Borrador", "En 1 informe"), PlanCards.tags(plano("c"), -1, 1).map { it.text })
    }

    @Test fun lineaDeLaFila() {
        val now = 2_000L
        assertEquals("Recibido · DWG · " + co.buildlog.app.Fmt.dayShort(1_000L, now), PlanCards.rowLine(plano("a", base = recibido), now))
        assert(PlanCards.rowLine(plano("b").copy(geo = true), now).startsWith("Mío · sobre el mapa · "))
        assert(PlanCards.rowLine(plano("c"), now).startsWith("Mío · sin mapa · "))
    }

    @Test fun informesPorPlano() {
        fun it(rid: Long, body: String) = ItemE(reportId = rid, position = 0, type = "sketch", body = body)
        val m = PlanCards.reportsByPlan(listOf(it(1, "abc#1"), it(1, "abc#2"), it(2, "abc#1"), it(3, "xyz#1"), it(4, "no es plano")))
        assertEquals(mapOf("abc" to 2, "xyz" to 1), m)
    }

    @Test fun filtroPorProyectoFijadosYBusqueda() {
        val groups = listOf(GroupE(1, "Vía", 0L), GroupE(2, "Puente", 0L))
        val l = listOf(plano("a", "Andén K12+300", gid = 1, number = "JP-003"), plano("b", "Drenaje", base = recibido, gid = 1),
            plano("c", "Pila", gid = 2))
        assertEquals(listOf("a", "b", "c"), PlanCards.filter(l, 0, groups, false, emptySet(), "").map { it.id })
        assertEquals(listOf("a", "b"), PlanCards.filter(l, 1, groups, false, emptySet(), "").map { it.id })
        assertEquals(listOf("c"), PlanCards.filter(l, 0, groups, true, setOf("c"), "").map { it.id })
        assertEquals(listOf("a"), PlanCards.filter(l, 0, groups, false, emptySet(), "anden").map { it.id }) // sin tildes
        assertEquals(listOf("a"), PlanCards.filter(l, 0, groups, false, emptySet(), "jp-003").map { it.id }) // por el número
        assertEquals(listOf("b"), PlanCards.filter(l, 0, groups, false, emptySet(), "de prueba").map { it.id }) // por el archivo
    }

    @Test fun llegaronAlTelefono() {
        fun f(name: String, t: Long) = PlanCards.Arrived(name, 112_200_000L, t, "Descargas", "d$t", "tree")
        val files = listOf(f("viejo.dxf", 1), f("Planta de prueba V1.dwg", 5), f("foto.jpg", 9), f("PL-101 Planta ejemplo.DWG", 3))
        val r = PlanCards.arrived(files, listOf(plano("a", base = recibido)))
        assertEquals(listOf("Planta de prueba V1.dwg" to true, "PL-101 Planta ejemplo.DWG" to false, "viejo.dxf" to false),
            r.map { it.first.name to it.second })
        assertEquals("107,0 MB · DWG · Descargas", PlanCards.arrivedLine(files[1]))
        assertEquals(2, PlanCards.arrived(files, emptyList(), max = 2).size)
    }

    @Test fun nombreDelPlanoSobreUnoRecibido() {
        assertEquals("Planta de prueba V1", NewPlanKind.receivedTitle("Plano 15/12", "Plano 15/12", "Planta de prueba V1.dwg"))
        assertEquals("Andén K12+300", NewPlanKind.receivedTitle(" Andén K12+300 ", "Plano 15/12", "Layout.dwg"))
        assertEquals("Plano", NewPlanKind.receivedTitle("", "x", ".dxf"))
        assertEquals(NewPlanKind.MAP, NewPlanKind.initial(true))
        assertEquals(NewPlanKind.LOCAL, NewPlanKind.initial(false))
    }

    /** Revisión final 0.23 (A12-3): con un nombre escrito, la hoja «Nuevo plano» no se cierra al tocar fuera; con el propuesto, sí. */
    @Test fun nombreEscritoNoSePierde() {
        assertFalse(NewPlanKind.dirty("Plano 15/12", "Plano 15/12"))
        assertFalse(NewPlanKind.dirty("  ", "Plano 15/12"))
        assertFalse(NewPlanKind.dirty(" Plano 15/12 ", "Plano 15/12"))
        assertTrue(NewPlanKind.dirty("Andén K12+300", "Plano 15/12"))
    }

    /**
     * Revisión final 0.23: «Medida del plano» y «N no se ven» valen solo en Planos y en el plano; al salir a otra pantalla se
     * olvidan (si no, el próximo plano abierto desde el mapa mandaba su medida a ese informe sin preguntar).
     */
    @Test fun loQueSePasaAPlanosSeOlvidaAlSalir() {
        assertTrue(co.buildlog.app.Screen.planFlow(co.buildlog.app.Screen.Sketches))
        assertTrue(co.buildlog.app.Screen.planFlow(co.buildlog.app.Screen.SketchEdit("a")))
        assertFalse(co.buildlog.app.Screen.planFlow(co.buildlog.app.Screen.Map))
        assertFalse(co.buildlog.app.Screen.planFlow(co.buildlog.app.Screen.Report(3)))
    }

    /** Revisión final 0.23: las que todavía están entrando cuentan para el tope de 4 fotos del texto. */
    @Test fun lasQueEntranCuentanParaElTope() {
        val t = 7L
        val fotos = (1..3).map { ItemE(id = it.toLong(), reportId = 1, position = it, type = "photo", parentId = t) }
        assertFalse(co.buildlog.app.photos.TextPhotos.full(fotos, t))
        assertTrue(co.buildlog.app.photos.TextPhotos.full(fotos, t, adding = 1))
    }
}
