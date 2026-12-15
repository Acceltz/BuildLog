package co.buildlog.app

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Bloqueo opcional de la app con la huella o el PIN/patrón del teléfono.
 * Se bloquea al abrir la app y al volver después de [AFTER_MS] fuera de ella.
 */
object AppLock {
    private const val AFTER_MS = 3 * 60_000L
    private fun p(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun enabled(c: Context) = p(c).getBoolean("lock", false)
    fun setEnabled(c: Context, v: Boolean) { p(c).edit().putBoolean("lock", v).apply() }

    /** Bloqueada ahora (por proceso: girar la pantalla o cambiar el tema no la vuelve a bloquear). */
    var locked by mutableStateOf(true)
    private var stoppedAt = 0L

    fun onStop() { stoppedAt = System.currentTimeMillis() }
    fun onStart(c: Context) {
        // Sin huella ni bloqueo de pantalla (se quitó, o la copia se restauró en otro teléfono) no hay cómo desbloquear:
        // no se bloquea. Quitar el bloqueo del teléfono ya exige su PIN, así que esto no abre una puerta.
        if (!enabled(c) || !available(c)) { locked = false; return }
        if (stoppedAt > 0 && System.currentTimeMillis() - stoppedAt > AFTER_MS) locked = true
    }

    /**
     * Con el bloqueo puesto, la vista de Recientes no muestra la última pantalla de la app (Android 13 o más; etapa 4,
     * hallazgo 19). En Android 8 a 12 no hay cómo sin prohibir también las capturas de pantalla: se deja así.
     */
    fun recents(a: android.app.Activity) {
        if (android.os.Build.VERSION.SDK_INT >= 33) a.setRecentsScreenshotEnabled(!enabled(a))
    }

    /** El teléfono tiene huella o bloqueo de pantalla configurado. */
    fun available(c: Context) =
        BiometricManager.from(c).canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

    fun authenticate(a: FragmentActivity, title: String, onError: (String) -> Unit = {}, onOk: () -> Unit) {
        val prompt = BiometricPrompt(a, ContextCompat.getMainExecutor(a), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
            override fun onAuthenticationError(code: Int, msg: CharSequence) {
                if (code != BiometricPrompt.ERROR_USER_CANCELED && code != BiometricPrompt.ERROR_NEGATIVE_BUTTON && code != BiometricPrompt.ERROR_CANCELED) onError(msg.toString())
            }
        })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(title)
            .setSubtitle("Usa tu huella o el bloqueo de pantalla del teléfono")
            .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL).build())
    }
}
