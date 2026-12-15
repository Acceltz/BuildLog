package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test

/**
 * Etapa 2: la marquilla dice si el plano es borrador o qué revisión emitida es, y el plano cabe en la hoja del informe
 * (carta, oficio o A4, horizontal) para ir como una página del PDF del informe.
 */
class PlanchaEstadoTest {
    private val sk = Sketch("p", "Acceso Cra 9", "PROYECTO CRA 9", 0, 1_765_100_000_000, geo = false,
        els = listOf(El(1, Kind.WALK, listOf(P(0.0, 0.0), P(30.0, 0.0)), "Andén 1", w = 2.0, h = 1.0)),
        plan = PlanInfo(number = "JP-003"))

    private fun texts(sh: Sheet) = Marquilla.plan(sh, Shapes.box(Shapes.all(sk))).prims.filterIsInstance<PText>().map { it.s }

    @Test fun borrador_dice_BORRADOR_y_sinRevision() {
        val t = texts(Marquilla.sheet(sk, "Ing. Ana Pérez", "13/12/2026", draft = true))
        assertTrue(t.toString(), "BORRADOR" in t)
        assertFalse("REGISTRO DE OBRA" in t)
        assertTrue(t.toString(), "Plano No. JP-003 · Borrador · Plancha 1 de 1" in t)
        assertTrue(t.toString(), "Sin emitir" in t)
        assertFalse(t.toString(), "Primera emisión" in t)
    }

    @Test fun borradorDespuesDeEmitir_muestraLasEmitidas() {
        val e = PlanIssue.issue(sk, Purpose.EXECUTION, "", "13/12/2026", 1)
        val t = texts(Marquilla.sheet(e.copy(title = "Acceso Cra 9 (cambio)"), "Ing. Ana Pérez", "14/12/2026", draft = true))
        assertTrue("BORRADOR" in t)
        assertFalse("PARA EJECUCIÓN" in t)
        assertTrue("Primera emisión" in t)
        assertFalse("Sin emitir" in t)
    }

    @Test fun emitido_comoAntes() {
        val e = PlanIssue.issue(sk, Purpose.EXECUTION, "", "13/12/2026", 1)
        val t = texts(Marquilla.sheet(e, "Ing. Ana Pérez", "13/12/2026"))
        assertTrue("PARA EJECUCIÓN" in t)
        assertTrue(t.toString(), "Plano No. JP-003 · Rev 1 · Plancha 1 de 1" in t)
        assertFalse("BORRADOR" in t)
    }

    @Test fun papelDelInforme() {
        assertEquals(Paper.CARTA, Paper.forReport("CARTA"))
        assertEquals(Paper.OFICIO, Paper.forReport("OFICIO"))
        assertEquals(Paper.A4, Paper.forReport("A4"))
        assertEquals(Paper.A4, Paper.forReport("otro"))
        // Las medidas de la página del PDF del informe (PdfPaper), en horizontal: el plano la llena sin escalar.
        assertEquals(841.89, Paper.A4.w * 72 / 25.4, 0.01)
        assertEquals(595.28, Paper.A4.h * 72 / 25.4, 0.01)
        assertEquals(935.43, Paper.OFICIO.w * 72 / 25.4, 0.01)
        assertEquals(612.28, Paper.OFICIO.h * 72 / 25.4, 0.01)
        assertEquals(792.0, Paper.CARTA.w * 72 / 25.4, 0.01)
        assertEquals("A4", Paper.A4.short)
        assertEquals(Paper.A4, Paper.of("a4"))
    }

    @Test fun planoEnA4() {
        val sh = Marquilla.sheet(sk.copy(plan = sk.plan.copy(paper = Paper.A4.key)), "Ing. Ana Pérez", "13/12/2026")
        val plan = Marquilla.plan(sh, Shapes.box(Shapes.all(sk)))
        assertEquals(Paper.A4, plan.paper)
        assertEquals(297.0 * plan.scale / 1000, plan.frame.w, 1e-6)
        assertEquals(210.0 * plan.scale / 1000, plan.frame.h, 1e-6)
        assertTrue(plan.prims.filterIsInstance<PText>().any { it.s.contains("imprimir al 100 % en A4") })
    }
}
