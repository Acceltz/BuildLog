package co.buildlog.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Etapa 2: el tipo nuevo de elemento, «sketch» (un plano: body = «<id>#<rev>»). Regla de CLAUDE.md: lo que no es foto no es
 * «else». Aquí, los lugares del informe que preguntan el tipo y no deben tratar un plano como texto ni como foto: la plantilla,
 * copiar de un informe anterior, el dictado repartido, el número de foto, compartir un pedazo, los textos vacíos y el mapa.
 * Lo de hoy (textos, tablas y fotos) queda igual.
 */
class PlanTipoTest {
    private val texto = ItemE(id = 1, reportId = 3, position = 0, type = "text", title = "Avance", body = "Se fundió la placa.")
    private val seccion = ItemE(id = 2, reportId = 3, position = 1, type = "text", title = "Registro", layout = "TWO")
    private val foto = ItemE(id = 3, reportId = 3, position = 2, type = "photo", title = "Placa", photo = "a.jpg", lat = 4.6, lon = -74.1)
    private val plano = ItemE(id = 4, reportId = 3, position = 3, type = "sketch", title = "Andén norte", body = "k1#1", lat = 4.6, lon = -74.1)
    private val foto2 = ItemE(id = 5, reportId = 3, position = 4, type = "photo", title = "Andén", photo = "b.jpg")
    private val tabla = ItemE(id = 6, reportId = 3, position = 5, type = "table", title = "Chequeo",
        body = TableData(listOf("Aspecto", "Cumple"), listOf(listOf("Casco", "Sí"))).json())
    private val todo = listOf(texto, seccion, foto, plano, foto2, tabla)

    @Test fun plantilla_sinFotosNiPlanos() {
        val parts = ReportTemplates.fromItems(todo)
        assertEquals(listOf("Avance", "Registro", "Chequeo"), parts.map { it.title })
        assertEquals("Se fundió la placa.", parts[0].body)
        assertEquals("TWO", parts[1].layout)
        assertTrue(parts[2].table != null)
    }

    @Test fun copiarDeOtroInforme_soloTextosYTablas() {
        assertEquals(listOf(1L, 6L), Carry.copyable(todo).map { it.id })
    }

    @Test fun dictadoRepartido_noVaAUnPlano() {
        val here = VoiceSplit.Part(1, "text", "Avance", "")
        assertEquals(listOf(6L, 1L), VoiceSplit.parts(todo, 3, here).map { it.id })
    }

    @Test fun numeroDeFoto_noCuentaElPlano() {
        assertEquals(1, Stamp.number(todo, foto))
        assertEquals(2, Stamp.number(todo, foto2))
    }

    @Test fun compartirUnPedazo() {
        // El plano solo.
        assertEquals(listOf(4L), ItemShare.piece(todo, plano).map { it.id })
        // Una sección lleva lo que sigue hasta la próxima: también el plano.
        assertEquals(listOf(2L, 3L, 4L, 5L, 6L), ItemShare.piece(todo, seccion).map { it.id })
    }

    @Test fun textosVacios_noBorranUnPlano() {
        val vacio = plano.copy(title = "", body = "", createdAt = 0)
        assertEquals(emptyList<ItemE>(), Leftovers.emptyTexts(listOf(vacio), emptySet(), Long.MAX_VALUE) { false })
    }

    @Test fun mapa_soloFotos() {
        val r = ReportE(id = 3, groupId = 1, title = "Informe", createdAt = 1)
        val g = GroupE(id = 1, name = "Obra", createdAt = 1)
        assertEquals(listOf(3L), co.buildlog.app.map.MapPins.pins(todo, listOf(r), listOf(g), emptyList(), emptyMap()).map { it.itemId })
    }
}
