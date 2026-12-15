package co.buildlog.app

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import java.io.File

/**
 * Archivos «dorados» de las pruebas del PC: la salida de hoy guardada en src/test/resources/dorados/ (UTF-8, fin de línea \n),
 * comparada texto contra texto con el fin de línea normalizado (git guarda los textos con \n: `.gitattributes`).
 *
 * - Si falta el dorado, se escribe y la prueba falla: hay que revisarlo (git diff) y volver a correr.
 * - Si no coincide, la prueba falla y muestra desde qué línea cambió; lo obtenido queda en build/dorados-obtenidos/.
 * - Para regenerarlos a propósito (el cambio es intencional): `./gradlew testDebugUnitTest -Ddorados.actualizar=true`
 *   y revisar el diff antes del commit. Ver la guía de pruebas del proyecto, «Pruebas que congelan lo de hoy».
 */
object Dorados {
    /** Las pruebas del PC corren en la carpeta del proyecto. */
    val dir = File("src/test/resources/dorados")

    /** `-Ddorados.actualizar=true` en Gradle (build.gradle.kts lo pasa a las pruebas). */
    val actualizar get() = System.getProperty("dorados.actualizar") == "true"

    fun norm(s: String) = s.replace("\r\n", "\n").replace('\r', '\n')

    fun check(name: String, actual: String) {
        val f = File(dir, name)
        val got = norm(actual)
        if (actualizar || !f.exists()) {
            val nuevo = !f.exists()
            f.parentFile?.mkdirs()
            f.writeText(got, Charsets.UTF_8)
            if (nuevo && !actualizar) fail("No había dorado: se escribió ${f.path}. Revísalo y vuelve a correr las pruebas.")
            println("Dorado reescrito a propósito: ${f.path}")
            return
        }
        val want = norm(f.readText(Charsets.UTF_8))
        if (want == got) return
        val out = File("build/dorados-obtenidos", name).apply { parentFile?.mkdirs(); writeText(got, Charsets.UTF_8) }
        val a = want.split('\n')
        val b = got.split('\n')
        val k = (0 until maxOf(a.size, b.size)).firstOrNull { a.getOrNull(it) != b.getOrNull(it) } ?: 0
        fun around(l: List<String>) = l.subList(minOf(maxOf(0, k - 3), l.size), minOf(l.size, k + 4)).joinToString("\n")
        assertEquals("$name cambió desde la línea ${k + 1} (lo obtenido completo: ${out.path}). " +
            "Si el cambio es a propósito, regenerar con -Ddorados.actualizar=true", around(a), around(b))
    }
}
