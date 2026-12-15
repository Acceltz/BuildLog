package co.buildlog.app.camera

import co.buildlog.app.*
import android.location.Location
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/*
 * Piezas de la pantalla de la cámara copiadas de SelloCam (su camera/CameraScreen.kt y ui/Common.kt; esa carpeta se borró el 2026-12-13), con los
 * mismos nombres, tamaños y colores. Adaptado: textos solo en español; los íconos de material-icons-extended vienen de [CamIcons];
 * GpsChip lee el GPS de BuildLog (Geo) y lleva la brújula; TopIcon puede llevar un número (temporizador de 5 s, que SelloCam no
 * tiene). ProfileChip (los perfiles de la marca) se quitó con los estilos de la marca (pedido 5 del dueño).
 */

/** De SelloCam (ui/Common.kt): el color de acento. */
internal val Amber = Color(0xFFFFB300)

/**
 * De SelloCam (ui/Common.kt, SelloTheme oscuro): los colores de la cámara, también en sus hojas y diálogos. Lo que SelloCam no
 * fija (tarjetas, hojas, menús, bordes) sale del tema oscuro de BuildLog (0.19.1): antes eran los lilas de fábrica de Android.
 */
internal val SelloCamColors = co.buildlog.app.ui.appColors(dark = true).copy(
    primary = Amber, onPrimary = Color(0xFF231A00), secondary = Color(0xFF4FC3F7),
    background = Color(0xFF111418), surface = Color(0xFF111418), surfaceVariant = Color(0xFF232830),
)

/** 0.6 · 1x · 2x buttons; the lit one shows the zoom in use (e.g. 1.4x after a pinch). */
@Composable
internal fun LensButtons(lenses: List<Lens>, active: Lens?, activeFactor: Float?, vertical: Boolean, onPick: (Lens) -> Unit) {
    val items: @Composable () -> Unit = {
        lenses.forEach { l ->
            val on = l == active
            val label = if (on && activeFactor != null) zoomLabel(activeFactor) else zoomLabel(l.factor)
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable { onPick(l) }
                    .semantics { contentDescription = "Lente " + zoomLabel(l.factor) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(if (on) 40.dp else 32.dp).clip(CircleShape).background(Color.Black.copy(alpha = if (on) 0.65f else 0.4f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = if (on) Color(0xFFFFB300) else Color.White, fontSize = if (on) 13.sp else 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
    val bg = Modifier.background(Color.Black.copy(alpha = 0.25f), RoundedCornerShape(26.dp)).padding(2.dp)
    if (vertical) Column(bg, horizontalAlignment = Alignment.CenterHorizontally) { items() }
    else Row(bg, verticalAlignment = Alignment.CenterVertically) { items() }
}

/** "FOTO" / "VIDEO" choice under the shutter; amber when chosen. */
@Composable
internal fun ModeLabel(text: String, on: Boolean, onClick: () -> Unit) {
    Text(
        text, color = if (on) Color(0xFF231A00) else Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).then(if (on) Modifier.background(Color(0xFFFFB300)) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp)
            .semantics { contentDescription = text },
    )
}

/** Small text button of the top bar (format, UHD); amber when [on]. BuildLog: [desc] para TalkBack. */
@Composable
internal fun Pill(text: String, on: Boolean, desc: String = text, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text, color = if (on) Color(0xFF231A00) else Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1,
        modifier = Modifier.clip(shape).then(if (on) Modifier.background(Color(0xFFFFB300)) else Modifier.border(1.5.dp, Color.White, shape))
            .clickable(onClick = onClick).padding(horizontal = 7.dp, vertical = 4.dp)
            .semantics { contentDescription = desc },
    )
}

/**
 * Small GPS status pill. Tapping it asks for location again when it was refused. BuildLog: el estado sale de Geo (GPS apagado en
 * Configuración, sin permiso, buscando, con precisión) y, si la brújula está encendida, lleva el rumbo con una aguja (antes era la
 * brújula grande sobre la foto).
 */
@Composable
internal fun GpsChip(gps: Boolean, perm: Boolean, loc: Location?, heading: (() -> Double?)?, modifier: Modifier, onAsk: () -> Unit) {
    val (label, color) = when {
        !gps -> "GPS apagado" to Color(0xFFBDBDBD)
        !perm -> "Ubicación desactivada · tocar para activar" to Color(0xFFFF8A65)
        loc == null -> "Buscando GPS…" to Color(0xFFFFD54F)
        else -> ("GPS" + (if (loc.hasAccuracy()) " ±${loc.accuracy.roundToInt()} m" else "")) to Color(0xFF81C784)
    }
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.45f))
            .clickable(enabled = gps && !perm) { onAsk() }.padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text("  $label", color = Color.White, fontSize = 13.sp)
        if (heading != null) HeadingPart(heading)
    }
}

/** BuildLog: « · ↑ 275° O» dentro del chip del GPS; la aguja roja apunta al norte. Se redibuja sola (no rearma la pantalla). */
@Composable
private fun HeadingPart(heading: () -> Double?) {
    val h = heading() ?: return
    Text("  ·  ", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
    Canvas(Modifier.size(14.dp).semantics { contentDescription = "Brújula" }) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val w = size.width * 0.22f
        rotate(-h.toFloat(), c) {
            drawPath(Path().apply { moveTo(c.x, 0f); lineTo(c.x + w, c.y); lineTo(c.x - w, c.y); close() }, Color(0xFFFF5252))
            drawPath(Path().apply { moveTo(c.x, size.height); lineTo(c.x + w, c.y); lineTo(c.x - w, c.y); close() }, Color.White)
        }
    }
    Text(" " + Stamp.bearing(h), color = Color.White, fontSize = 13.sp)
}

/** De SelloCam. BuildLog: [badge], un número chico abajo a la derecha (el temporizador de 5 s no tiene ícono propio). */
@Composable
internal fun TopIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, dim: Boolean = false, badge: String? = null, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, label, tint = if (dim) Color.White.copy(alpha = 0.6f) else Color.White)
        if (badge != null) Text(badge, Modifier.offset(x = 9.dp, y = 8.dp), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * For the black screens (camera, viewer): the phone's own buttons sit on plain black with white icons, without
 * the see-through veil Android 15+ adds; optionally the status bar is hidden (a swipe shows it). Everything is
 * put back when the screen closes. (De SelloCam, ui/Common.kt, sin cambios.)
 */
@Composable
internal fun DarkSystemBars(hideStatusBar: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view, hideStatusBar) {
        val window = view.context.findActivity()?.window
        val c = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val lightNav = c?.isAppearanceLightNavigationBars
        val lightStatus = c?.isAppearanceLightStatusBars
        val api29 = android.os.Build.VERSION.SDK_INT >= 29
        val enforced = if (window != null && api29) window.isNavigationBarContrastEnforced else null
        if (hideStatusBar) {
            c?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c?.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        }
        c?.isAppearanceLightNavigationBars = false
        c?.isAppearanceLightStatusBars = false
        if (window != null && api29) window.isNavigationBarContrastEnforced = false
        onDispose {
            if (hideStatusBar) c?.show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            if (lightNav != null) c.isAppearanceLightNavigationBars = lightNav
            if (lightStatus != null) c.isAppearanceLightStatusBars = lightStatus
            if (window != null && enforced != null && api29) window.isNavigationBarContrastEnforced = enforced
        }
    }
}
