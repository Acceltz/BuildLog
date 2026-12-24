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
            "solo se puede leer con el código del equipo y su número de cédula", "podrá subir a la carpeta del equipo)",
            // Revisión final de la 0.25.0: la app sí lee los nombres de las carpetas de proyecto (como dice la política).
            "no lee ni borra nada del Dropbox",
            // Teléfono virtual 0.25.0: la tarjeta del equipo conectado decía que no puede leer nada.
            "no puede leer ni borrar el Dropbox del equipo")
        val files = listOf("ui/Tours.kt", "ui/TeamUi.kt", "About.kt", "ui/SettingsUi.kt").associateWith { src(it) }
        for ((f, text) in files) for (p in promesas) assertFalse("$f todavía dice «$p»", text.contains(p))
    }

    @Test fun laPoliticaDiceLoQueElCodigoSiPermite() {
        assertTrue(policy("Equipo de Dropbox").contains("borrar o reemplazar archivos de la carpeta del equipo"))
        assertTrue(policy("Equipo de Dropbox").contains("la app no cambia ni borra nada en Dropbox"))
        assertTrue(policy("Directorio del equipo").contains("probando números de cédula"))
    }

    @Test fun laAyudaDelEquipoDiceLoMismoQueLaPolitica() {
        assertTrue(policy("Equipo de Dropbox").contains("lee los nombres de las carpetas de proyecto"))
        assertTrue(src("ui/TeamUi.kt").contains("lee los nombres de las carpetas de proyecto: no cambia ni borra nada del Dropbox del equipo"))
        assertTrue(src("ui/TeamUi.kt").contains("aparte de los nombres de las carpetas de proyecto, no lee ni cambia nada del Dropbox del equipo"))
    }

    @Test fun laCopiaConElEquipoAvisaYElCodigoSeCopiaComoSensible() {
        assertTrue(src("ui/SettingsUi.kt").contains("La copia llevará el código del equipo"))
        assertEquals(android.content.ClipDescription.EXTRA_IS_SENSITIVE, SENSITIVE_CLIP)
        assertTrue(src("ui/TeamUi.kt").contains("putBoolean(SENSITIVE_CLIP, true)"))
    }

    /** 0.33.0: «Gerencial» sí manda datos a un servidor: la política lo dice, y lo bajado no va en ninguna copia. */
    @Test fun gerencialDiceQueMandaYNoVaEnLasCopias() {
        val p = policy("Gerencial")
        for (x in listOf("tu correo, tu contraseña", "la dirección IP", "no va en las copias de seguridad", "No le llegan tus proyectos")) assertTrue(x, p.contains(x))
        assertTrue(src("Office.kt").contains("File(c.noBackupFilesDir, \"gerencial.bin\")")); assertFalse("gerencial" in Backup.PREFS)
    }
}
