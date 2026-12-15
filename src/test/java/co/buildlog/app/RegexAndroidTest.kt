package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Expresiones regulares que el teléfono no acepta. En el PC (Java de escritorio) funcionan, pero el motor de Android (ICU)
 * cierra la app al crearlas: así pasó en la 0.16.0 con la bandera U de `VoiceSplit` (cierre al abrir un texto y al dictar,
 * hallazgo C1 de la pasada de caos de la 0.16.0). Dentro de la expresión Android solo acepta las banderas i, d, m, s, u y x,
 * y no tiene UNICODE_CHARACTER_CLASS ni CANON_EQ. Para no distinguir mayúsculas con tildes: «(?iu)» o RegexOption.IGNORE_CASE.
 */
class RegexAndroidTest {
    private val ok = "idmsux"
    /** «(?iu)», «(?i-u:» … (no «(?:», «(?=», «(?<nombre>»). */
    private val embedded = Regex("""\(\?([a-zA-Z]+(?:-[a-zA-Z]*)?|-[a-zA-Z]+)[):]""")
    private val apiFlags = listOf("UNICODE_CHARACTER_CLASS", "CANON_EQ")

    /** Lo que Android no acepta en [line] (vacío si nada). */
    private fun problems(line: String): List<String> =
        embedded.findAll(line).filter { m -> m.groupValues[1].any { it != '-' && it !in ok } }.map { it.value }.toList() +
            apiFlags.filter { it in line }

    @Test fun laRevisionEncuentraLoQueAndroidNoAcepta() {
        assertEquals(listOf("(?iU)"), problems("""Regex("(?iU)\\s*,?\\s*\\b(además)\\b")"""))
        assertEquals(listOf("(?U)"), problems("Regex(\"(?U)\\\\w+\")"))
        assertEquals(listOf("(?i-U:"), problems("\"(?i-U:abc)\""))
        assertEquals(listOf("UNICODE_CHARACTER_CLASS"), problems("Pattern.compile(s, Pattern.UNICODE_CHARACTER_CLASS)"))
        assertEquals(listOf("CANON_EQ"), problems("Regex(s, RegexOption.CANON_EQ)"))
        assertEquals(emptyList<String>(), problems("""Regex("(?iu)\\bNIT(?:\\.)?(?=x)(?<n>\\d)(?!y)(?<=z)")"""))
        assertEquals(emptyList<String>(), problems("Regex(\"(?ims-x)a\", RegexOption.IGNORE_CASE)"))
    }

    @Test fun ningunaExpresionDeLaAppUsaBanderasQueAndroidNoAcepta() {
        val src = File("src/main/java")
        assertTrue("No encuentro el código de la app en ${src.absolutePath}", src.isDirectory)
        val bad = mutableListOf<String>()
        var seen = 0
        src.walk().filter { it.isFile && it.extension in setOf("kt", "java") }.forEach { f ->
            f.readLines().forEachIndexed { n, line ->
                seen += embedded.findAll(line).count()
                problems(line).forEach { bad += "${f.invariantSeparatorsPath}:${n + 1}: $it" }
            }
        }
        assertTrue("La revisión no encontró ninguna expresión con banderas: ¿cambió la carpeta?", seen > 0)
        assertTrue("Android no acepta estas banderas de expresiones regulares (la app se cierra al crearlas):\n" + bad.joinToString("\n"),
            bad.isEmpty())
    }
}
