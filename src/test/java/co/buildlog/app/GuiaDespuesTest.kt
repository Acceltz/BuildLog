package co.buildlog.app

import co.buildlog.app.camera.BeforeGuide
import org.junit.Assert.*
import org.junit.Test

/** 0.22: la foto de «antes» que sirve de guía al tomar la de «después». */
class GuiaDespuesTest {
    private fun photo(id: Long, pos: Int, file: String = "f$id.jpg", parent: Long = 0) =
        ItemE(id = id, reportId = 1, position = pos, type = "photo", photo = file, parentId = parent)
    private fun text(id: Long, pos: Int) = ItemE(id = id, reportId = 1, position = pos, type = "text", title = "Texto")

    @Test fun fotoAntes_esLaGuia() {
        val items = listOf(text(1, 0), photo(2, 1), photo(3, 2))
        assertEquals(2L, BeforeGuide.photoFor(items, 2L)?.id)
    }

    @Test fun textoAntes_usaSuPrimeraFoto() {
        val items = listOf(text(1, 0), photo(5, 3, parent = 1), photo(4, 1, parent = 1), photo(9, 2, parent = 8))
        assertEquals(4L, BeforeGuide.photoFor(items, 1L)?.id)
    }

    @Test fun textoSinFotos_ningunaYNoSaleElBoton() {
        assertNull(BeforeGuide.photoFor(listOf(text(1, 0), photo(2, 1, parent = 7)), 1L))
    }

    @Test fun fotoSinImagen_ninguna() {
        assertNull(BeforeGuide.photoFor(listOf(photo(2, 0, file = "")), 2L))
        assertNull(BeforeGuide.photoFor(listOf(text(1, 0), photo(2, 1, file = " ", parent = 1)), 1L))
    }

    @Test fun elementoQueNoExisteOSinAntes_ninguna() {
        assertNull(BeforeGuide.photoFor(listOf(photo(2, 0)), 99L))
        assertNull(BeforeGuide.photoFor(listOf(photo(2, 0)), 0L))
        assertNull(BeforeGuide.photoFor(emptyList(), 2L))
    }

    @Test fun laTransparenciaEsDeUnTercio() { assertEquals(0.35f, BeforeGuide.ALPHA, 0f) }
}
