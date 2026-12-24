package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Inicio pide todos los planos cada vez que se abre: solo se leen los que cambiaron (0.33.2). */
class PlanosGuardadosTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun put(id: String, title: String, at: Long) = java.io.File(tmp.root, "$id.json").apply { writeText(SketchJson.write(Sketch(id, title, "", 1L, 1L))); setLastModified(at) }

    @Test fun soloLeeLosQueCambiaron() {
        put("a", "Uno", 1_000_000L); val b = put("b", "Dos", 1_000_000L)
        val v1 = SketchStore.all(tmp.root).associateBy { it.id }
        assertEquals(setOf("Uno", "Dos"), v1.values.map { it.title }.toSet())
        assertSame("sin cambios no se vuelve a leer", v1["a"], SketchStore.all(tmp.root).first { it.id == "a" })
        put("a", "Una", 2_000_000L); b.delete(); java.io.File(tmp.root, "c.json").writeText("{dañado")
        assertEquals(listOf("Una"), SketchStore.all(tmp.root).map { it.title })
    }
}
