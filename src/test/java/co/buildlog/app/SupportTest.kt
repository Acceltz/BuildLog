package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/** El reporte de «Reportar un problema». */
class SupportTest {
    @Test fun enlace_vaAlRepositorioDeVersiones_yVuelveIgual() {
        val body = Support.body("La cámara se cierra\ncon 2 fotos & más", "BuildLog 2.6 (15)", null)
        val u = Support.url(Support.title("La cámara se cierra\ncon 2 fotos"), body)
        assertTrue(u.startsWith("https://github.com/Acceltz/BuildLog/issues/new?title="))
        assertFalse(u.contains(' ') || u.contains('+') || u.contains('\n'))
        val q = u.substringAfter("&body=")
        assertEquals(body, java.net.URLDecoder.decode(q, "UTF-8"))
    }

    @Test fun reporteLargo_vaRecortadoYCabeEnLaDireccion() {
        val corto = Support.link("La cámara se cierra", "BuildLog 2.6 (15)", null)
        assertFalse(corto.cut)
        val largo = "Pasó algo con la ubicación y el número de abscisa ".repeat(60).take(2000)
        val error = "java.lang.IllegalStateException: año ñ á\n\tat co.buildlog.app.MainVm.save(MainVm.kt:10)\n".repeat(40)
        val l = Support.link(largo, "BuildLog 2.6 (15)", error)
        assertTrue(l.cut)
        assertTrue(l.url.length <= Support.MAX_URL)
        assertTrue(java.net.URLDecoder.decode(l.url.substringAfter("&body="), "UTF-8").contains("Recortado"))
        assertTrue("aun con todo en tildes cabe", Support.link("ñ".repeat(2000), "x", "á".repeat(2500)).url.length <= Support.MAX_URL)
    }

    @Test fun titulo_primeraLinea_oUnoGenerico() {
        assertEquals("Problema: La cámara se cierra", Support.title("  La cámara se cierra\nal tomar la foto"))
        assertEquals("Problema en BuildLog", Support.title("   "))
    }

    @Test fun cuerpo_sinError_noTraeLaSeccionDelError() {
        assertFalse(Support.body("x", "y", null).contains("Último error"))
        assertTrue(Support.body("x", "y", "java.lang.IllegalStateException").contains("Último error"))
        assertTrue(Support.body("", "y", null).contains("(sin descripción)"))
    }
}
