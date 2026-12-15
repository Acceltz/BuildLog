package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * «Abrir con…» un DXF desde Archivos con BuildLog ya abierta (etapa 3, caos): se abría una segunda BuildLog encima de Archivos,
 * con su propia lista y su propio editor (dos ventanas del mismo esquema, cada una guardando lo suyo). Con «singleTask» el
 * plano llega a la BuildLog que ya está abierta ([MainActivity.onNewIntent]).
 */
class UnaSolaVentanaTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test fun laActividadEsUnaSola() {
        val main = Regex("""<activity\s[^>]*android:name="\.MainActivity"[^>]*>""").find(manifest)?.value
        assertNotNull("No encuentro MainActivity en el manifiesto", main)
        assertTrue(main, main!!.contains("""android:launchMode="singleTask""""))
    }

    @Test fun elPlanoQueLlegaSeRecibeEnLaQueYaEstaAbierta() {
        val src = File("src/main/java/co/buildlog/app/MainActivity.kt").readText()
        assertTrue(Regex("""override fun onNewIntent\([^)]*\)\s*\{[^}]*takePlan\(intent\)""").containsMatchIn(src))
    }
}
