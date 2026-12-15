package co.buildlog.app.ui

import co.buildlog.app.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity

/**
 * Pantalla de bloqueo, encima de la app (la app sigue viva debajo: p. ej. recibe la foto de la cámara). Va en su propia ventana
 * de pantalla completa (etapa 4, hallazgo 19): un cuadro abierto (el visor de fotos, un aviso) es otra ventana y quedaba encima
 * del bloqueo, a la vista y tocable. Se pone de último en MainActivity para que su ventana quede arriba de las que ya están.
 */
@Composable
fun LockScreen(a: FragmentActivity) {
    var error by remember { mutableStateOf("") }
    fun unlock() = AppLock.authenticate(a, "Desbloquear BuildLog", onError = { error = it }) { AppLock.locked = false }
    LaunchedEffect(Unit) { unlock() }
    // «Atrás» deja la app en segundo plano (no cierra el bloqueo).
    Dialog(onDismissRequest = { a.moveTaskToBack(true) }, properties = DialogProperties(dismissOnBackPress = true,
        dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // La ventana del cuadro tiene sus propias barras del sistema: íconos según el fondo (en claro salían blancos sobre blanco).
        val view = LocalView.current
        val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                WindowCompat.getInsetsController(w, w.decorView).run { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light }
                if (android.os.Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
            }
        }
        Surface(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("BuildLog", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                Text("La app está bloqueada.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                Spacer(Modifier.height(24.dp))
                Button(onClick = { unlock() }) { Text("Desbloquear") }
                if (error.isNotEmpty()) Text(error, Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
        }
    }
}
