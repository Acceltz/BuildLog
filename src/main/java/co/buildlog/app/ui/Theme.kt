package co.buildlog.app.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp

/** Los títulos de hojas, diálogos y pantallas, a 20 (0.27.1): con los 22 y 24 de fábrica se iban a dos renglones y empujaban lo que importa. */
val AppType = Typography().let { it.copy(titleLarge = it.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp),
    headlineSmall = it.headlineSmall.copy(fontSize = 20.sp, lineHeight = 26.sp), headlineMedium = it.headlineMedium.copy(fontSize = 24.sp, lineHeight = 30.sp)) }

/**
 * Los colores de la app, en claro y en oscuro (0.19.1, diseño «interfaz completa» del 2026-12-14, aprobado tal cual).
 * Se definen todos los papeles del tema: con solo el azul y el naranja, Android ponía sus lilas de fábrica en tarjetas,
 * hojas, menús, avisos y bordes. Azul = navegar y escoger; naranja = lo que se hace en obra; ámbar (tertiary) = borrador,
 * revisión nueva o algo por atender. Lo escogido (chips, pestañas, botones tonales) va en el contenedor azul, no en naranja:
 * el naranja es para actuar. Pantalla gris clara, tarjetas y hojas blancas con borde.
 */
internal fun appColors(dark: Boolean): ColorScheme = if (dark) darkColorScheme(
    primary = Color(0xFF90CAF9), onPrimary = Color(0xFF0D2A4A),
    primaryContainer = Color(0xFF1E3A5F), onPrimaryContainer = Color(0xFFD6E4F7),
    inversePrimary = Color(0xFF1565C0),
    secondary = Color(0xFFFFB74D), onSecondary = Color(0xFF3A2E10),
    secondaryContainer = Color(0xFF1E3A5F), onSecondaryContainer = Color(0xFFD6E4F7),
    tertiary = Color(0xFFF2C14E), onTertiary = Color(0xFF3A2E10),
    tertiaryContainer = Color(0xFF3A2E10), onTertiaryContainer = Color(0xFFF2C14E),
    background = Color(0xFF111418), onBackground = Color(0xFFE7EDF3),
    surface = Color(0xFF111418), onSurface = Color(0xFFE7EDF3),
    surfaceVariant = Color(0xFF232932), onSurfaceVariant = Color(0xFFAEB7C2),
    surfaceTint = Color(0xFF90CAF9),
    inverseSurface = Color(0xFFE7EDF3), inverseOnSurface = Color(0xFF17202B),
    error = Color(0xFFF3B4AE), onError = Color(0xFF4A1F1C),
    errorContainer = Color(0xFF4A1F1C), onErrorContainer = Color(0xFFF3B4AE),
    outline = Color(0xFF8A94A1), outlineVariant = Color(0xFF2E353E),
    surfaceBright = Color(0xFF2A313A), surfaceDim = Color(0xFF111418),
    surfaceContainerLowest = Color(0xFF0D1014), surfaceContainerLow = Color(0xFF1A1F26),
    surfaceContainer = Color(0xFF1A1F26), surfaceContainerHigh = Color(0xFF1A1F26),
    surfaceContainerHighest = Color(0xFF1A1F26),
) else lightColorScheme(
    primary = Color(0xFF1565C0), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E4F7), onPrimaryContainer = Color(0xFF0B3A75),
    inversePrimary = Color(0xFF90CAF9),
    secondary = Color(0xFFEF6C00), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E4F7), onSecondaryContainer = Color(0xFF0B3A75),
    tertiary = Color(0xFF8A5A00), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFF4D6), onTertiaryContainer = Color(0xFF8A5A00),
    background = Color(0xFFF4F6F8), onBackground = Color(0xFF17202B),
    surface = Color(0xFFF4F6F8), onSurface = Color(0xFF17202B),
    surfaceVariant = Color(0xFFEEF0F3), onSurfaceVariant = Color(0xFF5B6573),
    surfaceTint = Color(0xFF1565C0),
    inverseSurface = Color(0xFF17202B), inverseOnSurface = Color(0xFFE7EDF3),
    error = Color(0xFFB42318), onError = Color.White,
    errorContainer = Color(0xFFFDECEC), onErrorContainer = Color(0xFFB42318),
    outline = Color(0xFF6B7480), outlineVariant = Color(0xFFE2E6EB),
    surfaceBright = Color.White, surfaceDim = Color(0xFFE2E6EB),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color.White,
)

/** Tono de una etiqueta de estado (0.21): rojo = hallazgo abierto o error; ámbar = en proceso o espera señal; verde = cerrado o subido. */
enum class Tone { RED, AMBER, GREEN, GRAY, BLUE }

/**
 * Colores de las etiquetas de estado, del diseño «interfaz completa» (A3): en claro, letra sobre fondo pálido; en oscuro, los fondos
 * del HTML. El diseño no traía la letra en oscuro: con la de los claros se leía a 2:1, así que va la del mismo color en claro (la de
 * error y la ámbar del tema oscuro). El azul en claro, un punto más oscuro que el del diseño para llegar a 4,5:1 (emulador 0.21.0, H1).
 * Todas se miden en `TemaTest`.
 */
internal object StatusColors {
    fun of(t: Tone, dark: Boolean): Pair<Color, Color> = if (dark) when (t) {
        Tone.RED -> Color(0xFFF3B4AE) to Color(0xFF4A1F1C)
        Tone.AMBER -> Color(0xFFF2C14E) to Color(0xFF3A2E10)
        Tone.GREEN -> Color(0xFF8FD8A6) to Color(0xFF12301C)
        Tone.GRAY -> Color(0xFFC3CAD3) to Color(0xFF232932)
        Tone.BLUE -> Color(0xFFD6E4F7) to Color(0xFF1E3A5F)
    } else when (t) {
        Tone.RED -> Color(0xFFB42318) to Color(0xFFFDECEC)
        Tone.AMBER -> Color(0xFF8A5A00) to Color(0xFFFFF4D6)
        Tone.GREEN -> Color(0xFF1A7F37) to Color(0xFFE7F6EC)
        Tone.GRAY -> Color(0xFF46505C) to Color(0xFFEEF0F3)
        Tone.BLUE -> Color(0xFF1460BA) to Color(0xFFD6E4F7)
    }

    /**
     * El nombre «Foto» debajo del círculo naranja de la barra: letra chica, así que en claro va un naranja más hondo que el del círculo
     * (el del diseño, #EF6C00, da 3:1 sobre blanco). En oscuro, el naranja del tema.
     */
    fun fotoLabel(dark: Boolean): Color = if (dark) Color(0xFFFFB74D) else Color(0xFFB85200)
}
