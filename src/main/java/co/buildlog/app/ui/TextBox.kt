package co.buildlog.app.ui

import co.buildlog.app.*
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Campo de texto de la app: no deja pasar de [max] caracteres (al acercarse muestra el contador) y, con [voice], trae el
 * micrófono para dictar (lo dictado se agrega al final; con [onDictated], lo recibe esa función). [readOnly]: solo para leer
 * (informe cerrado). [beforeDictation]: se llama al tocar el micrófono, antes de abrir el dictado (p. ej. guardar lo escrito,
 * por si Android cierra la app mientras el dictado está encima). [keyboardActions]: la tecla del teclado (0.23: «Buscar» del mapa).
 */
@Composable
fun TextBox(value: String, onChange: (String) -> Unit, label: String, max: Int, modifier: Modifier = Modifier.fillMaxWidth(),
            singleLine: Boolean = true, minLines: Int = 1, placeholder: String? = null, voice: Boolean = false, readOnly: Boolean = false,
            hint: String? = null, labelLines: Int = 1, keyboard: KeyboardOptions = KeyboardOptions.Default, onDictated: ((String) -> Unit)? = null,
            beforeDictation: (() -> Unit)? = null, keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default) {
    val dictate = if (voice && !readOnly) rememberDictation { said ->
        if (onDictated != null) onDictated(said) else onChange(Limits.cut(Dictation.join(value, said), max))
    } else null
    val counter = value.length >= max * 8 / 10
    OutlinedTextField(value, { onChange(Limits.cut(it, max)) }, modifier, readOnly = readOnly, singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines, keyboardOptions = keyboard, keyboardActions = keyboardActions,
        // Un renglón: un nombre largo agrandaba el campo a dos o tres. Los que llevan la unidad o los escribió el usuario, completos ([labelLines]).
        label = { Text(label, maxLines = labelLines, overflow = TextOverflow.Ellipsis) }, placeholder = placeholder?.let { p -> { Text(p) } },
        trailingIcon = dictate?.let { d -> { IconButton(onClick = { beforeDictation?.invoke(); d() }, Modifier.semantics { contentDescription = "Dictar: $label" }) {
            Glyph("mic", Modifier.size(22.dp), MaterialTheme.colorScheme.onSurfaceVariant) } } },
        supportingText = (if (counter) "${value.length} / $max" else hint)?.let { s -> { Text(s) } },
        isError = value.length >= max)
}

/** Buscar en una barra que flota (mapa, plano): un renglón, sin borde ni título; [hint] se va al escribir. [onSearch]: la tecla «Buscar», que además esconde el teclado. */
@Composable
fun SearchLine(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, onSearch: () -> Unit = {}) {
    val none = Color.Transparent
    TextField(value, { onChange(Limits.cut(it, Limits.SEARCH)) }, modifier.semantics { contentDescription = hint }, singleLine = true,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch(); defaultKeyboardAction(ImeAction.Done) }),
        colors = TextFieldDefaults.colors(focusedContainerColor = none, unfocusedContainerColor = none, focusedIndicatorColor = none, unfocusedIndicatorColor = none))
}

/** Una explicación larga: dos renglones y «Ver más», para que no empuje lo que importa. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    Column(modifier.clickable(enabled = more) { open = !open }) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (open) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis, onTextLayout = { if (!open) more = it.hasVisualOverflow })
        if (more) Text(if (open) "Ver menos" else "Ver más", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Dictado con el reconocedor de voz del teléfono. Devuelve null si el teléfono no tiene uno. Si Android cerró la app mientras
 * se dictaba, lo dictado llega a la pantalla restaurada o se descarta con aviso ([Dictation.accept]), nunca a otro campo.
 */
@Composable
fun rememberDictation(onText: (String) -> Unit): (() -> Unit)? {
    val ctx = LocalContext.current
    val latest by rememberUpdatedState(onText)
    // Este campo abrió el dictado. Solo en memoria: si Android vuelve a crear la pantalla, empieza en false.
    var mine by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }
        if (said != null) {
            if (Dictation.accept(mine, Dictation.touched)) latest(said)
            else Toast.makeText(ctx, "Se descartó un dictado que quedó pendiente cuando Android cerró la app. Dicta otra vez.",
                Toast.LENGTH_LONG).show()
        }
        mine = false
    }
    val available = remember { Dictation.intent().resolveActivity(ctx.packageManager) != null }
    if (!available) return null
    return {
        try { mine = true; launcher.launch(Dictation.intent()) }
        catch (e: Exception) { mine = false; Toast.makeText(ctx, "No se pudo abrir el dictado por voz", Toast.LENGTH_SHORT).show() }
    }
}

object Dictation {
    fun intent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().takeIf { it.language == "es" }?.toLanguageTag() ?: "es-CO")
        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Habla; el texto se agrega al final")

    /** Agrega lo dictado al final: con espacio, y con mayúscula si empieza el texto o una oración. */
    fun join(current: String, said: String): String = VoiceSplit.join(current, said)

    /** Se tocó la pantalla desde que Android creó (o volvió a crear) la actividad. Lo marca MainActivity. */
    @Volatile var touched = false

    /**
     * ¿Este campo recibe lo dictado? Sí si él abrió el dictado ([mine]). Si no, Android cerró la app con el dictado encima y
     * volvió a crear la pantalla: lo recibe solo si aún no se ha tocado nada (es la misma pantalla, restaurada). Si ya se tocó,
     * es otra apertura del campo (p. ej. el diálogo de otra foto en el mismo lugar) y lo dictado no le corresponde.
     */
    fun accept(mine: Boolean, touched: Boolean): Boolean = mine || !touched
}
