package co.buildlog.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Plantillas de informe: las de cada componente ([Components]) y las que crea el usuario (por ejemplo, a partir de un PDF).
 * Al crear un informe con una de ellas se agregan sus textos, secciones y tablas, y se le pone su etiqueta. Después se
 * editan, mueven o borran como cualquier otro elemento.
 */
object ReportTemplates {
    data class Template(val key: String, val name: String, val description: String, val tag: String,
                        val parts: List<Components.Part>, val user: Boolean = false)

    /** Las que trae la app: una por componente. */
    val builtIn = Components.all.map { Template(it.key, it.name, it.description, it.key, it.template) }

    private fun p(c: Context) = c.getSharedPreferences("plantillas", Context.MODE_PRIVATE)

    fun user(c: Context): List<Template> = try {
        val a = JSONArray(p(c).getString("lista", "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val ps = o.getJSONArray("parts")
            Template(o.getString("key"), o.getString("name"), o.optString("description"), o.optString("tag"),
                (0 until ps.length()).map { k -> ps.getJSONObject(k).let { Components.Part(it.getString("title"), it.optString("body"), it.optString("layout"),
                    it.optString("table").takeIf { s -> s.isNotEmpty() }?.let { s -> TableData.parse(s) }) } },
                user = true)
        }
    } catch (e: Exception) { emptyList() }

    fun all(c: Context) = builtIn + user(c)

    /** Comienzo del nombre automático de un informe sin título: «Informe SST», el nombre de la propia o «Informe». */
    fun titlePrefix(t: Template?) = when {
        t == null -> "Informe"
        t.user -> t.name
        else -> "Informe " + Components.tagName(t.tag)
    }
    fun byKey(c: Context, k: String) = all(c).firstOrNull { it.key == k }

    fun saveUser(c: Context, t: Template) {
        val list = user(c).filter { it.key != t.key } + t
        val a = JSONArray()
        for (x in list) a.put(JSONObject().put("key", x.key).put("name", x.name).put("description", x.description).put("tag", x.tag)
            .put("parts", JSONArray().apply { x.parts.forEach {
                put(JSONObject().put("title", it.title).put("body", it.body).put("layout", it.layout).apply { it.table?.let { tb -> put("table", tb.json()) } })
            } }))
        p(c).edit().putString("lista", a.toString()).apply()
    }

    /** Clave para una plantilla propia nueva. */
    fun newKey() = "U" + System.currentTimeMillis()

    /**
     * La estructura de un informe como plantilla: textos, secciones y tablas (de las tablas, los encabezados y la primera
     * columna; lo demás en blanco). Las fotos y los planos no van. Para [Components.Part] de texto se guarda lo escrito tal cual.
     */
    fun fromItems(items: List<ItemE>): List<Components.Part> = items.filter { it.type == "text" || it.type == "table" }.map {
        if (it.type == "table") Components.Part(it.title, table = TableData.parse(it.body).cleared())
        else Components.Part(it.title, it.body, it.layout)
    }

    /**
     * Dónde entra una foto nueva sin «Agregar aquí» (etapa 3): al final de la última sección de fotos del informe (un texto con
     * diseño de fotos, como «Registro fotográfico» de las plantillas), antes del texto, la tabla o el plano que sigue («Pendientes y
     * observaciones», «Hallazgos y acciones…»). Antes quedaba al final, después del cierre. Devuelve la posición que toma (lo de ahí
     * en adelante se corre uno); nula = al final: sin sección de fotos, o si después de ella solo hay fotos.
     */
    fun photoSlot(items: List<ItemE>): Int? {
        val its = items.sortedBy { it.position }
        val sec = its.indexOfLast { it.type == "text" && it.layout.isNotEmpty() }
        if (sec < 0) return null
        return its.drop(sec + 1).firstOrNull { it.type != "photo" }?.position
    }

    fun deleteUser(c: Context, key: String) {
        val keep = user(c).filter { it.key != key }
        p(c).edit().putString("lista", "[]").apply()
        keep.forEach { saveUser(c, it) }
    }
}
