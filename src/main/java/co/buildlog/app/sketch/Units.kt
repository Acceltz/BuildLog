package co.buildlog.app.sketch

import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Las unidades de largo que se muestran (0.19.0, pedido del usuario: «haz que se pueda cambiar las unidades»). Por dentro todo sigue
 * en metros: cambia solo cómo se escribe. Cada esquema tiene las suyas ([Sketch.units]) y cada cota las de cuando se hizo ([El.u]),
 * como el estilo de cota de AutoCAD.
 */
enum class LenUnit(val key: String, val label: String, val f: Double) {
    M("", "m", 1.0), CM("cm", "cm", 100.0), MM("mm", "mm", 1000.0);

    /** [m] metros en esta unidad, con los decimales de [dec] en metros (2 en metros = 0 en cm y en mm): «3,50 m», «350 cm». */
    fun fmt(m: Double, dec: Int = 2): String = Geom.num(m * f, maxOf(0, dec - log10(f).roundToInt())) + " " + label

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: M
    }
}

/** Las cotas que escriben un largo (llevan unidad). */
fun dimKind(k: Kind) = k == Kind.DIM || k == Kind.DIMLIN || k == Kind.DIMRAD || k == Kind.DIMDIA
