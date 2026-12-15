package co.buildlog.app

import org.json.JSONArray
import org.json.JSONObject

/** Anotación con coordenadas relativas a la foto (0..1). t: pen, line, rect, text. p: x,y,x,y... z: tamaño relativo (1 = normal). */
data class Ann(val t: String, val c: Int, val p: List<Float>, val s: String = "", val z: Float = 1f)

object AnnJson {
    fun parse(s: String): List<Ann> = try {
        val a = JSONArray(s)
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            val pa = o.getJSONArray("p")
            Ann(o.getString("t"), o.getInt("c"), (0 until pa.length()).map { i -> pa.getDouble(i).toFloat() }, o.optString("s"),
                o.optDouble("z", 1.0).toFloat())
        }
    } catch (e: Exception) { emptyList() }

    fun write(l: List<Ann>): String {
        val a = JSONArray()
        l.forEach { n ->
            a.put(JSONObject().put("t", n.t).put("c", n.c).put("s", n.s).put("z", n.z.toDouble()).put("p", JSONArray(n.p.map { it.toDouble() })))
        }
        return a.toString()
    }
}
