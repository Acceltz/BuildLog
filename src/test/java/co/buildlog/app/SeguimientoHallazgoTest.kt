package co.buildlog.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.22 (v14): el seguimiento del hallazgo anota cada cambio de estado con cuándo y quién, y nada más ([FindingTrail]). */
class SeguimientoHallazgoTest {
    private val base = ItemE(id = 7, reportId = 1, position = 0, type = "photo")

    @Test fun cambiarElEstadoAnotaCuandoYQuien() {
        val abierto = FindingTrail.next(base, base.copy(status = Finding.OPEN), "Ing. Pérez", 1000)
        assertEquals(listOf(FindingTrail.Entry(Finding.OPEN, 1000, "Ing. Pérez")), FindingTrail.parse(abierto.trail))
        val cerrado = FindingTrail.next(abierto, abierto.copy(status = Finding.CLOSED), "", 2000)
        assertEquals(listOf(Finding.OPEN, Finding.CLOSED), FindingTrail.parse(cerrado.trail).map { it.status })
        assertEquals(2000, FindingTrail.parse(cerrado.trail).last().at)
        val ya = FindingTrail.next(cerrado, cerrado.copy(status = "", kind = ""), "x", 3000)
        assertEquals("", FindingTrail.parse(ya.trail).last().status)
        assertEquals("Ya no es hallazgo", FindingTrail.label(""))
    }

    @Test fun sinCambioDeEstadoNoAnotaYNoPisaLoAnotado() {
        val abierto = FindingTrail.next(base, base.copy(status = Finding.OPEN), "", 1000)
        // Otro cambio (el título) no agrega línea.
        assertEquals(abierto.trail, FindingTrail.next(abierto, abierto.copy(title = "Zanja"), "", 2000).trail)
        // Una copia vieja del elemento (abierta en el editor antes del cambio) no borra lo anotado mientras tanto.
        assertEquals(abierto.trail, FindingTrail.next(abierto, base.copy(status = Finding.OPEN, title = "Zanja"), "", 2000).trail)
        // Un elemento nuevo que no es hallazgo no lleva nada; uno que nace hallazgo, su primera línea.
        assertEquals("", FindingTrail.next(null, base, "", 1).trail)
        assertEquals(1, FindingTrail.parse(FindingTrail.next(null, base.copy(status = Finding.OPEN), "", 1).trail).size)
    }

    @Test fun nombresRarosYLineasDanadasNoRompenNada() {
        val raro = FindingTrail.next(base, base.copy(status = Finding.OPEN), "Ana|López\nresidente", 5)
        assertEquals("Ana López residente", FindingTrail.parse(raro.trail).single().by)
        assertEquals(listOf(FindingTrail.Entry(Finding.CLOSED, 9, "")), FindingTrail.parse("basura\nOTRO|3|x\n|abc|y\nCERRADO|9|"))
    }

    @Test fun tieneTope() {
        var i = base
        repeat(FindingTrail.MAX + 20) { k -> i = FindingTrail.next(i, i.copy(status = if (k % 2 == 0) Finding.OPEN else Finding.CLOSED), "", k.toLong()) }
        val e = FindingTrail.parse(i.trail)
        assertEquals(FindingTrail.MAX, e.size)
        assertTrue(e.last().at == (FindingTrail.MAX + 19).toLong())
    }

    @Test fun noCambiaLaHuella() {
        val a = base.copy(status = Finding.OPEN)
        assertEquals(Sync.itemKey(a, null), Sync.itemKey(FindingTrail.next(base, a, "Ing.", 1), null))
    }
}
