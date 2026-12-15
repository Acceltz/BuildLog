package co.buildlog.app

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Borradores (P1 y P3 de la pasada de caos de la 0.16.0): lo escrito o dibujado sin guardar queda en un archivo mientras se
 * edita, para recuperarlo si la app se cierra antes de guardar.
 */
class DraftsTest {
    private val dir: File = Files.createTempDirectory("borradores").toFile()
    @After fun tearDown() { dir.deleteRecursively() }

    @Test fun loEscrito_vaYVuelve() {
        val f = mapOf("title" to "Fisura viga", "note" to "Línea 1\nLínea 2 «comillas» 👷 \"x\"", "body" to "")
        Drafts.write(dir, "item", 11, f)
        assertEquals(f, Drafts.read(dir, "item", 11))
        assertNull("otro elemento no tiene borrador", Drafts.read(dir, "item", 12))
        assertNull("otro tipo no tiene borrador", Drafts.read(dir, "ann", 11))
    }

    @Test fun elUltimoReemplazaAlAnterior_yBorrarLoQuita() {
        Drafts.write(dir, "ann", 5, mapOf("ann" to "[1]"))
        Drafts.write(dir, "ann", 5, mapOf("ann" to "[1,2]"))
        assertEquals(mapOf("ann" to "[1,2]"), Drafts.read(dir, "ann", 5))
        Drafts.clear(dir, "ann", 5)
        assertNull(Drafts.read(dir, "ann", 5))
        Drafts.clear(dir, "ann", 5) // borrar lo que no está no falla
        assertEquals("no quedan archivos a medias", emptyList<String>(), dir.list()!!.toList())
    }

    @Test fun archivoDanado_noSeUsa() {
        dir.mkdirs()
        File(dir, "item-3.json").writeText("{ esto no es")
        assertNull(Drafts.read(dir, "item", 3))
    }

    @Test fun sinCarpetaTodavia_seCrea() {
        val sub = File(dir, "no-existe")
        Drafts.write(sub, "item", 1, mapOf("title" to "a"))
        assertEquals(mapOf("title" to "a"), Drafts.read(sub, "item", 1))
    }

    /**
     * Teléfono sin espacio (etapa 3): escribir el borrador fallaba con «ENOSPC» en el hilo de la pantalla y la app se cerraba
     * mientras se escribía en el editor. Ahora no falla: dice que no se pudo y queda el borrador anterior.
     */
    @Test fun sinPoderEscribir_noFallaYQuedaElAnterior() {
        assertTrue(Drafts.write(dir, "item", 7, mapOf("title" to "antes")))
        // El archivo temporal no se puede crear (en su lugar hay una carpeta), como cuando no queda espacio.
        File(dir, "item-7.tmp").mkdirs()
        assertFalse(Drafts.write(dir, "item", 7, mapOf("title" to "después")))
        assertEquals(mapOf("title" to "antes"), Drafts.read(dir, "item", 7))
        // Ni siquiera la carpeta: tampoco falla.
        val noDir = File(dir, "archivo").apply { writeText("x") }
        assertFalse(Drafts.write(File(noDir, "sub"), "item", 1, mapOf("title" to "a")))
    }
}
