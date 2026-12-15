package co.buildlog.app.ui

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf

/**
 * Configuración › Tutorial (etapa 7, pedido del usuario: «hay varios menú con mensajes, alertas o sugerencias para las secciones,
 * eso desactivado y déjalo en el apartado de tutorial en la configuración»). Todo viene APAGADO de fábrica: los recorridos de la
 * primera vez, las frases de ayuda del editor de planos y los consejos. Los avisos que no son sugerencias (falta espacio, un error,
 * algo que se guardó) siguen saliendo siempre. Se guarda en las preferencias "app" (no en los ajustes del PDF: no toca la huella).
 */
object Tips {
    enum class K(val key: String, val label: String, val about: String) {
        WELCOME("tutBienvenida", "Recorrido de bienvenida", "La primera vez que se abre la app, un recorrido por lo básico."),
        SKETCH_TOUR("tutEsquema", "Recorrido de Planos", "La primera vez que se entra a Planos."),
        PHRASES("tutFrases", "Frases de ayuda en el editor de planos", "Arriba del dibujo, qué tocar ahora («Toca dónde empieza la línea»)."),
        HINTS("tutConsejos", "Consejos", "Mensajes cortos con sugerencias: calibrar la brújula, qué hacer después de crear un plano, dónde se buscan las fotos."),
    }

    /** Lo leído, para que la pantalla cambie en cuanto se mueve un interruptor. */
    private val cache = mutableStateMapOf<String, Boolean>()

    fun on(c: Context, k: K): Boolean = cache.getOrPut(k.key) { c.getSharedPreferences("app", 0).getBoolean(k.key, false) }

    fun set(c: Context, k: K, v: Boolean) {
        c.getSharedPreferences("app", 0).edit().putBoolean(k.key, v).apply()
        cache[k.key] = v
    }

    /** Un consejo: se muestra solo si «Consejos» está prendido. */
    fun hint(c: Context, show: (String) -> Unit, text: String) { if (on(c, K.HINTS)) show(text) }
}
