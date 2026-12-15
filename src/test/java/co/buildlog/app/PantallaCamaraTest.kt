package co.buildlog.app

import co.buildlog.app.camera.CamLayout
import org.junit.Assert.*
import org.junit.Test

/**
 * 0.19.0 (pedido del usuario): la pantalla de la cámara a gusto: qué botones se ven, el orden de los de arriba y de qué lado va la
 * última foto. De fábrica, todo como antes.
 */
class PantallaCamaraTest {
    @Test fun deFabrica_todoSeVeYEnElOrdenDeAntes() {
        val l = CamLayout()
        assertTrue(CamLayout.ITEMS.all { l.shows(it.key) })
        assertEquals(listOf("flash", "timer", "grid", "format", "uhd", "styles"), l.top)
        assertEquals(CamLayout.Preset.ALL, l.preset)
        assertFalse(l.swap)
    }

    @Test fun soloObturadorYMarca_ocultaTodoMenosLaMarca() {
        val l = CamLayout(hidden = CamLayout.Preset.MINIMAL.hidden)
        assertEquals(listOf(CamLayout.STAMP), CamLayout.ITEMS.map { it.key }.filter { l.shows(it) })
        assertEquals(CamLayout.Preset.MINIMAL, l.preset)
        // A mano, una propia.
        assertNull(CamLayout(hidden = setOf(CamLayout.GPS)).preset)
    }

    @Test fun ordenDeArriba_moverYLeerLoGuardado() {
        val l = CamLayout().moved(CamLayout.STYLES, -1)
        assertEquals(listOf("flash", "timer", "grid", "format", "styles", "uhd"), l.top)
        assertSame(l, l.moved(CamLayout.FLASH, -1)) // el primero no sube más
        assertSame(l, l.moved("engranaje", 1))      // lo que no está, nada
        // Lo guardado por una versión vieja o dañado: sin repetidos ni desconocidos, y lo que falte al final.
        assertEquals(listOf("grid", "flash", "timer", "format", "uhd", "styles"), CamLayout.order("grid,flash,grid,xx"))
        assertEquals(CamLayout.TOP, CamLayout.order(null))
    }
}
