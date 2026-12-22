package co.buildlog.app.sketch.three

import co.buildlog.app.sketch.dxfin.DxfLayer
import co.buildlog.app.sketch.dxfin.Plan3
import kotlin.math.abs
import kotlin.math.max

/**
 * De lo que un DXF o un DWG trae con altura ([Plan3]) a la escena 3D (0.26.0): una parte de caras y una de líneas por capa. Lo que va
 * a cota 0 en un plano que está mucho más arriba (las líneas dibujadas en planta) queda en una capa aparte, apagada. Sin Android.
 */
object PlanScene {
    const val NO_Z = "Lo que no trae cota (a nivel 0)"
    /** Desde esta altura (en las unidades del plano), lo demás está «mucho más arriba» que el nivel 0. */
    private const val HIGH = 20.0

    /** [visible]: si la capa se ve en el plano (así abre en 3D); [cut]: el plano no se leyó entero. */
    fun build(d: Plan3, layers: List<DxfLayer>, cut: Boolean = false, visible: (DxfLayer) -> Boolean): Scene3 {
        val notes = ArrayList<String>()
        if (d.isEmpty) return Scene3(d.ox, d.oy, d.oz, emptyList(), emptyList(), emptyList(), listOf("Este plano no trae nada que se pueda ver en 3D."))
        fun zero(z: Float) = abs(z + d.oz) < 1e-6 * max(1.0, abs(d.oz))
        val flatFace = BooleanArray(d.faces) { f -> (0 until 3).all { zero(d.face[9 * f + 3 * it + 2]) } }
        val flatLine = BooleanArray(d.lines) { i -> (d.lineStart[i] until d.lineStart[i + 1]).all { zero(d.line[3 * it + 2]) } }
        // ¿Lo que sí trae cota está lejos del nivel 0? Se mira la cota más cercana al 0 sin contar unas pocas sueltas.
        var up = 0L; var near = 0L
        for (f in 0 until d.faces) if (!flatFace[f]) for (k in 0 until 3) if (abs(d.face[9 * f + 3 * k + 2] + d.oz) > HIGH) up++ else near++
        for (i in 0 until d.lines) if (!flatLine[i]) for (k in d.lineStart[i] until d.lineStart[i + 1]) if (abs(d.line[3 * k + 2] + d.oz) > HIGH) up++ else near++
        val aside = up > 0 && up >= 9 * near
        if (up + near == 0L) notes += "Este plano no trae alturas: todo está al mismo nivel."

        val n = layers.size; val last = n
        fun face(f: Int) = if (aside && flatFace[f]) last else d.faceLayer[f].coerceIn(0, max(0, n - 1))
        fun line(i: Int) = if (aside && flatLine[i]) last else d.lineLayer[i].coerceIn(0, max(0, n - 1))
        val nf = IntArray(n + 1); val nl = IntArray(n + 1)
        for (f in 0 until d.faces) nf[face(f)]++
        for (i in 0 until d.lines) nl[line(i)] += d.lineStart[i + 1] - d.lineStart[i]
        val fv = Array(n + 1) { FloatArray(12 * nf[it]) }; val lv = Array(n + 1) { FloatArray(4 * nl[it]) }
        val fi = IntArray(n + 1); val li = IntArray(n + 1)
        for (f in 0 until d.faces) {
            val l = face(f); val v = fv[l]; val c = Part3.color(d.faceRgb[f])
            for (k in 0 until 3) { val o = fi[l]; v[o] = d.face[9 * f + 3 * k]; v[o + 1] = d.face[9 * f + 3 * k + 1]; v[o + 2] = d.face[9 * f + 3 * k + 2]; v[o + 3] = c; fi[l] += 4 }
        }
        for (i in 0 until d.lines) {
            val l = line(i); val v = lv[l]; val s = d.lineStart[i]
            for (k in s until d.lineStart[i + 1]) {
                val o = li[l]; v[o] = d.line[3 * k]; v[o + 1] = d.line[3 * k + 1]; v[o + 2] = d.line[3 * k + 2]
                v[o + 3] = if (k == s) Part3.start(d.lineRgb[i]) else Part3.color(d.lineRgb[i]); li[l] += 4
            }
        }
        val out = layers.map { Layer3(it.name, visible(it)) } + Layer3(NO_Z, false)
        val parts = ArrayList<Part3>()
        for (l in 0..n) {
            if (nf[l] > 0) parts += Part3(l, Kind3.TRIS, fv[l], ramp = l != last)
            if (nl[l] > 0) parts += Part3(l, Kind3.LINES, lv[l])
        }
        if (aside && nf[last] + nl[last] > 0) notes += "Hay partes del plano sin cota (a nivel 0): están apagadas en «Capas»."
        if (d.leftOut > 0 || cut) notes += "El plano es muy grande: en 3D se ve solo una parte."
        return Scene3(d.ox, d.oy, d.oz, out, parts, emptyList(), notes, rampOn = false)
    }
}
