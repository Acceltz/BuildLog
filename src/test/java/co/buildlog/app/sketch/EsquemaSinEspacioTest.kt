package co.buildlog.app.sketch

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Guardar un esquema (etapa 3, teléfono lleno): se escribe al lado y luego se cambia de nombre, así un fallo a mitad deja el
 * esquema anterior entero. Congela lo de hoy (antes de que el editor deje de cerrarse cuando no hay espacio).
 */
class EsquemaSinEspacioTest {
    private val dir: File = Files.createTempDirectory("esquemas").toFile()
    @After fun tearDown() { dir.deleteRecursively() }

    @Test fun guarda_yNoDejaArchivoAlLado() {
        val f = File(dir, "k1.json")
        SketchStore.write(f, "uno")
        SketchStore.write(f, "dos")
        assertEquals("dos", f.readText())
        assertEquals(listOf("k1.json"), dir.list()!!.toList())
    }

    @Test fun siNoSePuedeEscribir_quedaElAnteriorYFalla() {
        val f = File(dir, "k1.json")
        SketchStore.write(f, "uno")
        File(dir, "k1.json.tmp").mkdirs() // el archivo de al lado no se puede crear, como cuando no hay espacio
        try { SketchStore.write(f, "dos"); fail("debe fallar") } catch (e: java.io.IOException) { }
        assertEquals("uno", f.readText())
    }
}
