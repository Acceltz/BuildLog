package co.buildlog.app

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import co.buildlog.app.camera.SelloCamColors
import androidx.compose.ui.graphics.luminance
import co.buildlog.app.ui.StatusColors
import co.buildlog.app.ui.Tone
import co.buildlog.app.ui.appColors
import org.junit.Assert.*
import org.junit.Test

/**
 * 0.19.1: el tema define todos sus colores. Antes solo tenía el azul y el naranja, y Android ponía sus lilas de fábrica en
 * tarjetas, hojas, menús, avisos y bordes (también en la cámara). Si alguien quita un color del tema, vuelve el lila y esto falla.
 */
class TemaTest {
    private fun roles(s: ColorScheme) = listOf(
        "primary" to s.primary, "onPrimary" to s.onPrimary, "primaryContainer" to s.primaryContainer,
        "onPrimaryContainer" to s.onPrimaryContainer, "inversePrimary" to s.inversePrimary,
        "secondary" to s.secondary, "onSecondary" to s.onSecondary, "secondaryContainer" to s.secondaryContainer,
        "onSecondaryContainer" to s.onSecondaryContainer, "tertiary" to s.tertiary, "onTertiary" to s.onTertiary,
        "tertiaryContainer" to s.tertiaryContainer, "onTertiaryContainer" to s.onTertiaryContainer,
        "background" to s.background, "onBackground" to s.onBackground, "surface" to s.surface, "onSurface" to s.onSurface,
        "surfaceVariant" to s.surfaceVariant, "onSurfaceVariant" to s.onSurfaceVariant, "surfaceTint" to s.surfaceTint,
        "inverseSurface" to s.inverseSurface, "inverseOnSurface" to s.inverseOnSurface, "error" to s.error,
        "onError" to s.onError, "errorContainer" to s.errorContainer, "onErrorContainer" to s.onErrorContainer,
        "outline" to s.outline, "outlineVariant" to s.outlineVariant, "scrim" to s.scrim,
        "surfaceBright" to s.surfaceBright, "surfaceDim" to s.surfaceDim, "surfaceContainer" to s.surfaceContainer,
        "surfaceContainerHigh" to s.surfaceContainerHigh, "surfaceContainerHighest" to s.surfaceContainerHighest,
        "surfaceContainerLow" to s.surfaceContainerLow, "surfaceContainerLowest" to s.surfaceContainerLowest,
    )

    /** Lila o morado: tono entre 250° y 330° con algo de color (los grises azulados de la app están cerca de 215°). */
    private fun lila(c: Color): Boolean {
        val mx = maxOf(c.red, c.green, c.blue); val mn = minOf(c.red, c.green, c.blue); val d = mx - mn
        if (mx == 0f || d / mx < 0.08f) return false
        val h = when (mx) {
            c.red -> 60f * (((c.green - c.blue) / d) % 6f)
            c.green -> 60f * ((c.blue - c.red) / d + 2f)
            else -> 60f * ((c.red - c.green) / d + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return h in 250f..330f
    }

    private fun sinLilas(nombre: String, s: ColorScheme) = roles(s).forEach { (rol, c) ->
        assertFalse("$nombre: «$rol» quedó lila ($c)", lila(c))
    }

    @Test fun claroSinLilas() = sinLilas("claro", appColors(false))
    @Test fun oscuroSinLilas() = sinLilas("oscuro", appColors(true))
    @Test fun camaraSinLilas() = sinLilas("cámara", SelloCamColors)

    @Test fun laPruebaReconoceElLilaDeFabrica() {
        // El primaryContainer de fábrica en claro (#EADDFF) y en oscuro (#4F378B) son los lilas que se veían.
        assertTrue(lila(Color(0xFFEADDFF))); assertTrue(lila(Color(0xFF4F378B)))
        assertFalse(lila(Color(0xFF5B6573))); assertFalse(lila(Color(0xFFEF6C00)))
    }

    @Test fun losColoresDeLaMarcaSiguen() {
        assertEquals(Color(0xFF1565C0), appColors(false).primary); assertEquals(Color(0xFFEF6C00), appColors(false).secondary)
        assertEquals(Color(0xFF90CAF9), appColors(true).primary); assertEquals(Color(0xFFFFB74D), appColors(true).secondary)
        // Pantalla gris clara, tarjetas y hojas blancas (diseño «interfaz completa»).
        assertEquals(Color(0xFFF4F6F8), appColors(false).surface); assertEquals(Color.White, appColors(false).surfaceContainerHighest)
        assertEquals(Color(0xFF111418), appColors(true).surface); assertEquals(Color(0xFF1A1F26), appColors(true).surfaceContainerHigh)
    }

    /** Razón de contraste WCAG entre dos colores (1 a 21). */
    private fun contraste(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05; val lb = b.luminance() + 0.05
        return maxOf(la, lb).toDouble() / minOf(la, lb).toDouble()
    }

    /**
     * 0.21.0 (emulador, H1): las etiquetas de estado se leen en claro y en oscuro (4,5:1, letra chica). En oscuro llevaban la letra
     * de los claros y quedaban en 2:1 (rojo), 2,2:1 (ámbar) y 2,8:1 (verde); el azul en claro, en 4,46:1.
     */
    @Test fun lasEtiquetasSeLeen() {
        for (dark in listOf(false, true)) for (t in Tone.values()) {
            val (fg, bg) = StatusColors.of(t, dark)
            val r = contraste(fg, bg)
            assertTrue("${if (dark) "oscuro" else "claro"} $t: $r", r >= 4.5)
        }
    }

    /** El nombre «Foto» de la barra (letra chica) se lee sobre el fondo de la barra; el círculo naranja sigue igual. */
    @Test fun elNombreFotoSeLee() {
        for (dark in listOf(false, true)) {
            val r = contraste(StatusColors.fotoLabel(dark), appColors(dark).surfaceContainerLowest)
            assertTrue("${if (dark) "oscuro" else "claro"}: $r", r >= 4.5)
        }
        assertEquals(Color(0xFFEF6C00), appColors(false).secondary)
    }

    /** «Nuevo proyecto» y «Nuevo informe» (blanco en negrilla sobre el naranja): letra grande en negrilla pide 3:1. */
    @Test fun losBotonesNaranjaLleganATres() {
        assertTrue(contraste(appColors(false).onSecondary, appColors(false).secondary) >= 3.0)
        assertTrue(contraste(appColors(true).onSecondary, appColors(true).secondary) >= 4.5)
    }
}
