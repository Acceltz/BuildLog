package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import kotlin.math.hypot

/**
 * Un dedo en un evento de toque, como lo manda Compose: dónde está ([at]) y dónde estaba en el evento anterior ([was]); [down] y
 * [wasDown]: si está y si estaba apoyado (el que se apoya llega sin «antes»; el que se levanta llega una vez sin apoyo).
 */
data class Touch(val at: Offset, val was: Offset, val down: Boolean, val wasDown: Boolean)

/**
 * Un paso de dos dedos (o más) entre dos eventos: acercar [zoom] veces alrededor de [pivot] (donde ESTABA el centro de los dedos)
 * y después correr [pan] (cuánto se movió ese centro). Así el punto que estaba bajo el centro de los dedos queda bajo el centro
 * nuevo, y cada dedo sobre lo suyo; con los dedos quietos no cambia nada.
 *
 * Etapa 5.2 («con dos dedos el dibujo se desplaza solo»): antes se acercaba alrededor del centro NUEVO y después se corría (unos
 * píxeles de más en cada gesto) y, sobre el mapa, el acercamiento llevaba el centro del mapa a los dedos (ver [MapPort.zoom]).
 */
data class Pinch(val zoom: Float, val pivot: Offset, val pan: Offset) {
    companion object {
        /** De los dedos apoyados en los dos eventos (el que se apoya o se levanta en este no cuenta); nulo si no hay ninguno. */
        fun of(ts: List<Touch>): Pinch? {
            val both = ts.filter { it.down && it.wasDown }
            if (both.isEmpty()) return null
            val c0 = both.fold(Offset.Zero) { s, t -> s + t.was } / both.size.toFloat()
            val c1 = both.fold(Offset.Zero) { s, t -> s + t.at } / both.size.toFloat()
            val s0 = both.sumOf { hypot((it.was - c0).x, (it.was - c0).y).toDouble() }
            val s1 = both.sumOf { hypot((it.at - c1).x, (it.at - c1).y).toDouble() }
            val z = if (s0 > 0 && s1 > 0) (s1 / s0).toFloat() else 1f
            return Pinch(z, c0, c1 - c0)
        }
    }
}

/**
 * La vista después de [p]: acercada [Pinch.zoom] veces alrededor de [Pinch.pivot] y corrida [Pinch.pan] (la del papel; sobre el
 * mapa hace lo mismo la cámara del mapa). Entre [minPpm] y [maxPpm] píxeles por metro: en el tope el punto de los dedos sigue quieto.
 */
fun View2D.pinched(p: Pinch, minPpm: Double = 0.002, maxPpm: Double = 3000.0): View2D {
    if (p.zoom == 1f && p.pan == Offset.Zero) return this
    val k = (ppm * p.zoom).coerceIn(minPpm, maxPpm) / ppm
    val wf = world(p.pivot.x, p.pivot.y)
    return View2D(wf.x, wf.y, a * k, b * k, c * k, d * k, (p.pivot.x + p.pan.x).toDouble(), (p.pivot.y + p.pan.y).toDouble())
}
