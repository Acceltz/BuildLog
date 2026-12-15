package co.buildlog.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.21.0 (emulador, L2): el botón extendido de Material 3 (ícono + texto) esconde su texto a TalkBack, que lo anunciaba sin nombre.
 * El nombre va en el ícono (`Icon(…, "Nuevo proyecto")`) o en el modificador (`contentDescription`). Esto revisa todos los de la app.
 */
class BotonesConNombreTest {
    /** El texto de cada llamada a [name], de su paréntesis de apertura al de cierre. */
    private fun calls(src: String, name: String): List<String> {
        val out = mutableListOf<String>()
        var i = src.indexOf("$name(")
        while (i >= 0) {
            var depth = 0; var j = i + name.length
            while (j < src.length) {
                when (src[j]) { '(' -> depth++; ')' -> { depth--; if (depth == 0) break } }
                j++
            }
            out += src.substring(i, minOf(j + 1, src.length))
            i = src.indexOf("$name(", j)
        }
        return out
    }

    private fun named(call: String) = "contentDescription" in call || Regex("""Icon\([^()]*(\([^()]*\))?[^()]*,(?!\s*null\b)[^,)]+""").containsMatchIn(call)

    @Test fun losBotonesExtendidosTienenNombre() {
        val files = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue(files.isNotEmpty())
        var seen = 0
        val sin = files.flatMap { f ->
            calls(f.readText(), "ExtendedFloatingActionButton").filter { "text =" in it }.onEach { seen++ }.filterNot(::named).map { "${f.name}: ${it.take(90)}" }
        }
        assertTrue("se esperaban varios botones, hubo $seen", seen >= 8)
        assertTrue("Sin nombre para TalkBack:\n" + sin.joinToString("\n"), sin.isEmpty())
    }

    @Test fun laPruebaVeUnoSinNombre() {
        assertTrue(!named("""ExtendedFloatingActionButton(onClick = { }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("Nuevo") })"""))
        assertTrue(named("""ExtendedFloatingActionButton(onClick = { }, icon = { Icon(Icons.Default.Add, "Nuevo") }, text = { Text("Nuevo") })"""))
        assertTrue(named("""ExtendedFloatingActionButton(onClick = { }, icon = { Icon(Icons.Default.Add, if (a) "Uno" else "Dos") }, text = { Text("x") })"""))
    }
}
