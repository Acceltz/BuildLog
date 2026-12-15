package co.buildlog.app

import co.buildlog.app.ui.FichaHallazgo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.22: lo puro de la ficha del hallazgo: la cadena antes → después, cuál es el vigente, qué fotos van y las líneas del seguimiento. */
class FichaHallazgoTest {
    private fun foto(id: Long, rid: Long = 1, before: Long = 0, status: String = Finding.OPEN, trail: String = "", pos: Int = id.toInt(), parent: Long = 0, photo: String = "f$id.jpg") =
        ItemE(id = id, reportId = rid, position = pos, type = "photo", photo = photo, beforeId = before, status = status, trail = trail, parentId = parent)
    private fun texto(id: Long, rid: Long = 1, status: String = Finding.OPEN, trail: String = "") =
        ItemE(id = id, reportId = rid, position = id.toInt(), type = "text", title = "T$id", status = status, trail = trail)
    private fun ids(l: List<ItemE>) = l.map { it.id }
    private val sinHijos: (Long) -> List<ItemE> = { emptyList() }

    @Test fun laCadenaVaDelAntesAlDespuesDesdeCualquierEslabon() {
        val a = foto(1); val b = foto(2, before = 1); val c = foto(3, before = 2)
        val todos = listOf(c, a, b)
        for (id in 1L..3L) assertEquals(listOf(1L, 2L, 3L), ids(FichaHallazgo.chain(todos, id)))
    }

    @Test fun elVigenteEsElMasNuevoDeLaCadena() {
        val a = foto(1); val b = foto(2, before = 1)
        assertEquals(2L, FichaHallazgo.chain(listOf(a, b), 1).last().id)
        assertEquals(1L, FichaHallazgo.chain(listOf(a), 1).last().id)
    }

    @Test fun conVariosDespuesDeUnoSigueElMasNuevo() {
        val a = foto(1); val b = foto(2, before = 1); val c = foto(3, before = 1)
        assertEquals(listOf(1L, 3L), ids(FichaHallazgo.chain(listOf(a, b, c), 1)))
    }

    @Test fun unDespuesQueYaNoEsHallazgoNoEntraEnLaCadena() {
        val a = foto(1); val b = foto(2, before = 1, status = "")
        assertEquals(listOf(1L), ids(FichaHallazgo.chain(listOf(a, b), 1)))
    }

    @Test fun unElementoQueNoEstaDaCadenaVacia() = assertTrue(FichaHallazgo.chain(listOf(foto(1)), 9).isEmpty())

    @Test fun unaCadenaEnCirculoNoSeCuelga() {
        val a = foto(1, before = 2); val b = foto(2, before = 1)
        assertEquals(2, FichaHallazgo.chain(listOf(a, b), 1).size)
    }

    @Test fun unaFotoSolaEsElAntesYFaltaElDespues() {
        val s = FichaHallazgo.sides(listOf(foto(1)), sinHijos)
        assertEquals(1L, s.before?.id); assertNull(s.after)
    }

    @Test fun conSeguimientoElAntesEsLaAnteriorYElDespuesLaVigente() {
        val s = FichaHallazgo.sides(listOf(foto(1), foto(2, before = 1), foto(3, before = 2)), sinHijos)
        assertEquals(2L, s.before?.id); assertEquals(3L, s.after?.id)
    }

    @Test fun unTextoUsaSuPrimeraFotoComoAntes() {
        val hijos = mapOf(5L to listOf(foto(8, parent = 5, pos = 9), foto(7, parent = 5, pos = 3), foto(6, parent = 5, pos = 4, photo = "")))
        val s = FichaHallazgo.sides(listOf(texto(5)), { hijos[it] ?: emptyList() })
        assertEquals(7L, s.before?.id); assertNull(s.after)
    }

    @Test fun unTextoSinFotosDiceSinFoto() {
        val s = FichaHallazgo.sides(listOf(texto(5)), sinHijos)
        assertNull(s.before); assertNull(s.after)
    }

    @Test fun elDespuesDeUnTextoTieneComoAntesLaFotoDelTexto() {
        val hijos = mapOf(5L to listOf(foto(7, parent = 5)))
        val s = FichaHallazgo.sides(listOf(texto(5), foto(9, before = 5)), { hijos[it] ?: emptyList() })
        assertEquals(7L, s.before?.id); assertEquals(9L, s.after?.id)
        assertEquals(5L, FichaHallazgo.beforeSource(listOf(texto(5), foto(9, before = 5))).id)
    }

    // ----- seguimiento -----

    private fun linea(estado: String, at: Long, quien: String = "") = "$estado|$at|$quien"

    @Test fun lasLineasDeTodaLaCadenaVanLaMasNuevaArriba() {
        val a = foto(1, rid = 1, trail = linea("ABIERTO", 1000, "Ana"))
        val b = foto(2, rid = 2, before = 1, trail = linea("ABIERTO", 3000, "Luis") + "\n" + linea("CERRADO", 5000, "Luis"))
        val l = FichaHallazgo.trail(listOf(a, b), { 0L })
        assertEquals(listOf(5000L, 3000L, 1000L), l.map { it.at })
        assertEquals(listOf(2L, 2L, 1L), l.map { it.reportId })
        assertEquals("CERRADO", l[0].status)
    }

    @Test fun sinLineasDeLaV14HayUnaSolaMarcado() {
        val l = FichaHallazgo.trail(listOf(foto(1, rid = 4), foto(2, rid = 4, before = 1)), { 777L })
        assertEquals(1, l.size)
        assertTrue(l[0].marked); assertEquals(777L, l[0].at); assertEquals(4L, l[0].reportId)
        assertEquals("Marcado en Informe A · " + Fmt.dayShort(777L), FichaHallazgo.lineTitle(l[0], "Informe A"))
        assertEquals("", FichaHallazgo.lineSub(l[0]))
    }

    @Test fun elTextoDeUnaLineaLlevaElInformeElDiaLaPersonaYLaHora() {
        val l = FichaHallazgo.TrailLine("ABIERTO", 1_700_000_000_000L, "Ing. residente", 1)
        assertEquals("Abierto en Informe Obra · " + Fmt.dayShort(l.at), FichaHallazgo.lineTitle(l, "Informe Obra"))
        assertEquals("Ing. residente · " + Fmt.ago(l.at), FichaHallazgo.lineSub(l))
    }

    @Test fun sinQuienSoloLaHora() {
        val l = FichaHallazgo.TrailLine("EN_PROCESO", 1_700_000_000_000L, "  ", 1)
        assertEquals(Fmt.ago(l.at), FichaHallazgo.lineSub(l))
        assertEquals("En proceso", FichaHallazgo.lineTitle(l.copy(at = 0), ""))
        assertEquals("Ya no es hallazgo", FichaHallazgo.lineTitle(l.copy(status = "", at = 0), ""))
    }

    // ----- foto de después -----

    private fun informe(id: Long, creado: Long, cerrado: Long = 0, borrado: Long = 0) = ReportE(id = id, groupId = 1, title = "I$id", createdAt = creado, closedAt = cerrado, deletedAt = borrado)

    @Test fun laFotoDeDespuesVaAlInformeDelHallazgoSiEstaAbierto() {
        val r = listOf(informe(1, 100), informe(2, 200))
        assertEquals(1L, FichaHallazgo.reportForAfter(1, r)?.id)
    }

    @Test fun siEstaCerradoVaAlAbiertoMasReciente() {
        val r = listOf(informe(1, 100, cerrado = 5), informe(2, 200), informe(3, 300), informe(4, 400, borrado = 9))
        assertEquals(3L, FichaHallazgo.reportForAfter(1, r)?.id)
    }

    /** 0.23 (revisión final de la 0.22): con el suyo cerrado y varios abiertos, se pregunta a cuál; el más nuevo primero. */
    @Test fun conVariosAbiertosSePregunta() {
        val r = listOf(informe(1, 100, cerrado = 5), informe(2, 200), informe(3, 300), informe(4, 400, borrado = 9))
        assertEquals(listOf(3L, 2L), FichaHallazgo.afterChoices(1, r).map { it.id })
        assertEquals(listOf(2L), FichaHallazgo.afterChoices(2, r).map { it.id }) // el suyo abierto: directo
        assertTrue(FichaHallazgo.afterChoices(1, listOf(informe(1, 100, cerrado = 5))).isEmpty())
    }

    @Test fun sinInformeAbiertoNoHayDondeIr() {
        assertNull(FichaHallazgo.reportForAfter(1, listOf(informe(1, 100, cerrado = 5))))
        assertNull(FichaHallazgo.reportForAfter(1, emptyList()))
    }

    @Test fun elNombreDelTipoNoLlevaElComponente() {
        assertEquals("Fisura", FichaHallazgo.kindName("SST|Fisura"))
        assertEquals("", FichaHallazgo.kindName(""))
    }

    // ----- revisión: lista, informe cerrado y «Ya no es hallazgo» -----

    @Test fun lasCadenasDeTodaLaListaSalenIgualQueUnaPorUna() {
        val todos = listOf(foto(1), foto(2, before = 1), foto(3), foto(4, before = 3), foto(5, before = 4))
        val juntas = FichaHallazgo.chains(todos, listOf(2, 5, 9))
        assertEquals(listOf(1L, 2L), ids(juntas.getValue(2)))
        assertEquals(listOf(3L, 4L, 5L), ids(juntas.getValue(5)))
        assertTrue(juntas.getValue(9).isEmpty())
        for (id in 1L..5L) assertEquals(ids(FichaHallazgo.chain(todos, id)), ids(FichaHallazgo.Index(todos).chain(id)))
    }

    @Test fun unInformeCerradoOBorradoNoSeToca() {
        assertTrue(!FichaHallazgo.locked(informe(1, 100)))
        assertTrue(FichaHallazgo.locked(informe(1, 100, cerrado = 5)))
        assertTrue(FichaHallazgo.locked(informe(1, 100, borrado = 5)))
        assertTrue(FichaHallazgo.locked(null))
    }

    @Test fun yaNoEsHallazgoApagaLosDeInformesAbiertos() {
        val cadena = listOf(foto(1, rid = 1), foto(2, rid = 2, before = 1), foto(3, rid = 3, before = 2))
        val informes = listOf(informe(1, 100, cerrado = 5), informe(2, 200), informe(3, 300))
        assertEquals(listOf(2L, 3L), ids(FichaHallazgo.clearTargets(cadena, informes)))
        assertTrue(FichaHallazgo.clearTargets(cadena, listOf(informe(1, 100, cerrado = 5))).isEmpty())
        assertEquals(listOf(1L, 2L, 3L), ids(FichaHallazgo.clearTargets(cadena, listOf(informe(1, 1), informe(2, 2), informe(3, 3)))))
    }
}
