package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

class TableTest {
    @Test fun roundTrip() {
        val t = TableData.checklist(listOf("Aspecto", "Cumple", "Observación"), listOf("Casco", "Botas"))
        val back = TableData.parse(t.json())
        assertEquals(t, back)
        assertEquals(listOf("Casco", "", ""), back.rows[0])
        assertTrue(back.isBlank().not())
    }

    @Test fun ragged() {
        val t = TableData.parse("""{"c":["A","B"],"r":[["1"],["1","2","3"]]}""")
        assertEquals(listOf(listOf("1", ""), listOf("1", "2")), t.rows)
    }

    @Test fun limitsAndGarbage() {
        val many = TableData(List(9) { "c$it" }, List(200) { List(9) { "x".repeat(1000) } }).normalized()
        assertEquals(TableData.MAX_COLS, many.cols.size)
        assertEquals(TableData.MAX_ROWS, many.rows.size)
        assertEquals(TableData.MAX_CELL, many.rows[0][0].length)
        assertEquals(TableData.empty(), TableData.parse("no es json"))
        assertEquals(TableData.empty(), TableData.parse(""))
        assertTrue(TableData.empty().isBlank())
    }

    /** P6 (la pasada de caos de la 0.16.0): «Quitar la columna» pregunta solo si en esa columna hay algo escrito. */
    @Test fun columnaConDatos() {
        val t = TableData(listOf("Aspecto", "Cumple", "Obs"), listOf(listOf("Casco", "", " "), listOf("Botas", "Sí", "")))
        assertTrue(t.hasData(0))
        assertTrue(t.hasData(1))
        assertFalse("solo espacios no cuenta", t.hasData(2))
        assertFalse("columna que no existe", t.hasData(5))
        assertFalse(TableData(listOf("A"), emptyList()).hasData(0))
    }
}
