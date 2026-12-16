package co.buildlog.app

import co.buildlog.app.ui.SENSITIVE_CLIP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Revisión de seguridad 2 (2026-12-15): los textos no deben prometer más de lo que el código del equipo protege. Con el código,
 * por fuera de la app, se puede borrar o reemplazar en la carpeta del equipo (F1) y probar cédulas hasta leer el directorio (F3);
 * la copia con el equipo lleva el código (F5); «Copiar código» va marcado como sensible (F8).
 */
class SeguridadTextosTest {
    private fun src(path: String) = File("src/main/java/co/buildlog/app/$path").readText()
    private fun policy(title: String) = privacy.first { it.first == title }.second

    @Test fun ningunTextoDiceQueElCodigoNoPermiteBorrar() {
        val promesas = listOf("no permite abrir, descargar ni borrar", "no cambia ni borra nada en Dropbox. Dropbox",
            "Este teléfono solo sube: no puede leer ni borrar el Dropbox del equipo. ", "quien lo tenga puede subir archivos a la carpeta",
            "solo se puede leer con el código del equipo y su número de cédula", "podrá subir a la carpeta del equipo)")
        val files = listOf("ui/Tours.kt", "ui/TeamUi.kt", "About.kt", "ui/SettingsUi.kt").associateWith { src(it) }
        for ((f, text) in files) for (p in promesas) assertFalse("$f todavía dice «$p»", text.contains(p))
    }

    @Test fun laPoliticaDiceLoQueElCodigoSiPermite() {
        assertTrue(policy("Equipo de Dropbox").contains("borrar o reemplazar archivos de la carpeta del equipo"))
        assertTrue(policy("Equipo de Dropbox").contains("la app no cambia ni borra nada en Dropbox"))
        assertTrue(policy("Directorio del equipo").contains("probando números de cédula"))
    }

    @Test fun laCopiaConElEquipoAvisaYElCodigoSeCopiaComoSensible() {
        assertTrue(src("ui/SettingsUi.kt").contains("La copia llevará el código del equipo"))
        assertEquals(android.content.ClipDescription.EXTRA_IS_SENSITIVE, SENSITIVE_CLIP)
        assertTrue(src("ui/TeamUi.kt").contains("putBoolean(SENSITIVE_CLIP, true)"))
    }
}
