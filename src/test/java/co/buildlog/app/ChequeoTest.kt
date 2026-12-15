package co.buildlog.app

import co.buildlog.app.ui.Checklist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.22: la lista de chequeo del informe (tabla con columna «Cumple»): cuál es la respuesta, el avance y cómo se cambia. */
class ChequeoTest {
    private val cols = listOf("Aspecto", "Cumple", "Observación")
    private fun tabla(vararg filas: List<String>) = TableData(cols, filas.toList())
    private val sst = tabla(
        listOf("Trabajo en alturas", "Sí", ""), listOf("Excavación con entibado", "No", "Sin entibado"),
        listOf("Señalización", "", ""), listOf("Orden y aseo", "N/A", ""))

    @Test fun laColumnaDeRespuestaSeReconoceSinMayusculasNiTildes() {
        assertEquals(1, Checklist.answerCol(TableData(listOf("Aspecto", "Cumple", "Obs"), emptyList())))
        assertEquals(1, Checklist.answerCol(TableData(listOf("Aspecto", "CUMPLE", "Obs"), emptyList())))
        assertEquals(2, Checklist.answerCol(TableData(listOf("Aspecto", "Fecha", "¿Cúmple?"), emptyList())))
        assertEquals(1, Checklist.answerCol(TableData(listOf("Aspecto", "Cumple (Sí/No)"), emptyList())))
    }

    @Test fun estadoNoEsListaDeChequeo() {
        val t = TableData(TableData.empty().cols, List(3) { List(3) { "" } })   // Aspecto, Estado, Observación
        assertFalse(Checklist.isChecklist(t))
        assertEquals(-1, Checklist.answerCol(t))
        assertTrue(Checklist.isChecklist(sst))
    }

    @Test fun laPrimeraColumnaEsElAspectoYNoSirveDeRespuesta() {
        assertFalse(Checklist.isChecklist(TableData(listOf("Cumple", "Estado"), listOf(listOf("a", "b")))))
        assertEquals(2, Checklist.answerCol(TableData(listOf("Cumple", "Estado", "Cumple"), emptyList())))
    }

    @Test fun laObservacionEsLaPrimeraColumnaQueDiceObserv() {
        assertEquals(2, Checklist.noteCol(sst))
        assertEquals(3, Checklist.noteCol(TableData(listOf("Aspecto", "Cumple", "Responsable", "Observaciones"), emptyList())))
        assertEquals(-1, Checklist.noteCol(TableData(listOf("Aspecto", "Cumple"), emptyList())))
    }

    @Test fun elAvanceCuentaFilasRespondidasSobreFilasConAspecto() {
        val p = Checklist.progress(sst)
        assertEquals(3, p.done); assertEquals(4, p.total)
        assertEquals("3 de 4", p.text)
        assertEquals(0.75f, p.fraction, 0.001f)
        // Una fila sin aspecto no cuenta, ni respondida ni sin responder.
        val t = tabla(listOf("A", "Sí", ""), listOf("", "No", ""), listOf("", "", ""), listOf("B", "", ""))
        assertEquals(1, Checklist.progress(t).done); assertEquals(2, Checklist.progress(t).total)
        assertEquals(0f, Checklist.progress(tabla()).fraction, 0f)
    }

    @Test fun lasRespuestasGuardadasSonLasDeSiempre() {
        assertEquals(listOf("Sí", "No", "N/A"), Checklist.answers)
        assertEquals("N. A.", Checklist.label("N/A")); assertEquals("Sí", Checklist.label("Sí"))
        val t = Checklist.withAnswer(tabla(listOf("A", "", "")), 0, Checklist.NA)
        assertEquals("N/A", t.rows[0][1])          // el PDF y los informes viejos siguen igual
        assertTrue(t.json().contains("N/A"))
    }

    @Test fun lasRespuestasViejasSeEntiendenConOSinTilde() {
        assertEquals("Sí", Checklist.answerOf(tabla(listOf("A", "si", "")), 0))
        assertEquals("Sí", Checklist.answerOf(tabla(listOf("A", " SÍ ", "")), 0))
        assertEquals("No", Checklist.answerOf(tabla(listOf("A", "no", "")), 0))
        assertEquals("N/A", Checklist.answerOf(tabla(listOf("A", "n/a", "")), 0))
        assertEquals("N/A", Checklist.answerOf(tabla(listOf("A", "NA", "")), 0))
        assertEquals("", Checklist.answerOf(tabla(listOf("A", "Parcial", "")), 0))
        assertEquals("", Checklist.answerOf(tabla(listOf("A", "", "")), 5))
    }

    @Test fun tocarLaEscogidaLaQuita() {
        var t = Checklist.withAnswer(sst, 2, Checklist.YES)
        assertEquals("Sí", t.rows[2][1])
        t = Checklist.withAnswer(t, 2, Checklist.YES)
        assertEquals("", t.rows[2][1])
        t = Checklist.withAnswer(t, 1, Checklist.YES)       // de «No» a «Sí»: cambia, no quita
        assertEquals("Sí", t.rows[1][1])
        // Una respuesta escrita a mano como «si» cuenta como escogida: tocar «Sí» la quita.
        assertEquals("", Checklist.withAnswer(tabla(listOf("A", "si", "")), 0, Checklist.YES).rows[0][1])
    }

    @Test fun cambiarUnaFilaNoTocaLasOtras() {
        val t = Checklist.withAnswer(sst, 0, Checklist.NO)
        assertEquals(sst.rows.drop(1), t.rows.drop(1))
        assertEquals(sst.cols, t.cols)
        assertEquals("Trabajo en alturas", t.rows[0][0]); assertEquals("", t.rows[0][2])
    }

    @Test fun laObservacionVaEnSuColumna() {
        val t = Checklist.withNote(sst, 2, "Falta la cinta")
        assertEquals("Falta la cinta", t.rows[2][2])
        assertEquals("Falta la cinta", Checklist.noteOf(t, 2))
        assertEquals("Sin entibado", Checklist.noteOf(sst, 1))
        // Sin columna de observación no se escribe en ningún lado.
        val sinObs = TableData(listOf("Aspecto", "Cumple"), listOf(listOf("A", "")))
        assertEquals(sinObs, Checklist.withNote(sinObs, 0, "x"))
        assertEquals("", Checklist.noteOf(sinObs, 0))
    }

    @Test fun filasQueNoExistenNoCambianNada() {
        assertEquals(sst, Checklist.withAnswer(sst, 9, Checklist.NO))
        assertEquals(sst, Checklist.withAnswer(sst, -1, Checklist.NO))
        assertEquals(sst, Checklist.withNote(sst, 9, "x"))
        val noChequeo = TableData(listOf("Aspecto", "Estado"), listOf(listOf("A", "")))
        assertEquals(noChequeo, Checklist.withAnswer(noChequeo, 0, Checklist.NO))
    }

    @Test fun conOchentaFilasSigueCabiendo() {
        val t = TableData.checklist(cols, List(TableData.MAX_ROWS) { "Aspecto $it" })
        assertEquals(80, Checklist.progress(t).total)
        var x = t
        for (i in 0 until 80) x = Checklist.withAnswer(x, i, if (i % 2 == 0) Checklist.YES else Checklist.NO)
        assertEquals("80 de 80", Checklist.progress(x).text)
        assertEquals(80, TableData.parse(x.json()).rows.size)
    }
}
