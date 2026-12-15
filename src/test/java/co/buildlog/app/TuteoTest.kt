package co.buildlog.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.21.1: la app le habla al usuario de «tú» (decisión del usuario). La primera vez y «Nuevo proyecto» habían llegado del diseño
 * en «usted» («Cree el proyecto de su obra», «Péguelo»…). Esto busca en los textos de la app las formas de «usted» más comunes.
 * No mira los mensajes que el usuario les manda a otros (el pedido de «Lo que el plano no muestra» va a «ustedes»).
 */
class TuteoTest {
    private val usted = Regex(
        """\b(usted|Usted|Cree|Tome|Haga|Escriba|Elija|Abra|Revise|Pida|Intente|Libere|Pegue|Toque|Péguelo|Ábralo|Tóquelo|Escríbalo|Elíjalo)\b|¿Le |\bsu obra\b|que tome\b""")

    /** Los textos entre comillas de una línea de Kotlin. Cuantificadores posesivos: con `(a|b)*` Java se desborda en líneas largas. */
    private fun strings(line: String) = Regex(""""([^"\\]*+(?:\\.[^"\\]*+)*+)"""").findAll(line).map { it.groupValues[1] }

    private fun ustedIn(text: String) = usted.containsMatchIn(text)

    @Test fun losTextosVanDeTu() {
        val files = File("src/main/java").walkTopDown().filter { it.extension == "kt" && it.name != "PlanMissing.kt" }.toList()
        assertTrue(files.size > 50)
        val found = files.flatMap { f ->
            f.readLines().withIndex().filterNot { it.value.trimStart().startsWith("//") || it.value.trimStart().startsWith("*") }
                .flatMap { (i, line) -> strings(line).filter(::ustedIn).map { "${f.name}:${i + 1}: $it" } }
        }
        assertTrue("Textos en «usted»:\n" + found.joinToString("\n"), found.isEmpty())
    }

    @Test fun laPruebaVeElUsted() {
        assertTrue(ustedIn("Cree el proyecto de su obra"))
        assertTrue(ustedIn("Péguelo para subir los informes"))
        assertTrue(ustedIn("¿Le dieron un código del equipo?"))
        assertTrue(ustedIn("Foto de portada: la primera que tome"))
        assertTrue(!ustedIn("Crea el proyecto de tu obra"))
        assertTrue(!ustedIn("Foto de portada: la primera que tomes"))
        assertTrue(!ustedIn("Un toque suma o quita uno"))
        assertTrue(!ustedIn("Cierre de vía"))
        assertTrue(strings("""Step(1, "Cree el proyecto de su obra", "Nombre, componente y abscisas.", "folder")""").count(::ustedIn) == 1)
    }
}
