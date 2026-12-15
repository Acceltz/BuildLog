package co.buildlog.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * Tabla de un informe (elemento de tipo "table"; se guarda como JSON en [ItemE.body]): encabezados y filas.
 * Sirve para listas de chequeo (SST: aspecto / cumple / observación) y cuadros de cantidades.
 */
data class TableData(val cols: List<String>, val rows: List<List<String>>) {
    /** Filas con tantas celdas como columnas (las que sobran se cortan, las que faltan quedan vacías). */
    fun normalized(): TableData {
        val n = cols.size.coerceIn(1, MAX_COLS)
        return TableData(cols.take(n).map { it.take(MAX_CELL) },
            rows.take(MAX_ROWS).map { r -> List(n) { k -> r.getOrElse(k) { "" }.take(MAX_CELL) } })
    }

    fun json(): String = normalized().let { t ->
        JSONObject().put("c", JSONArray(t.cols)).put("r", JSONArray(t.rows.map { JSONArray(it) })).toString()
    }

    fun isBlank() = rows.all { r -> r.all { it.isBlank() } }

    /** Si en la columna [k] hay algo escrito (para preguntar antes de quitarla). */
    fun hasData(k: Int): Boolean = rows.any { r -> r.getOrElse(k) { "" }.isNotBlank() }

    /** En texto, para compartir y para la vista previa: una fila por línea, «columna: valor» separados por « · ». */
    fun toText(): String = rows.filter { r -> r.any { it.isNotBlank() } }.joinToString("\n") { r ->
        r.withIndex().filter { it.value.isNotBlank() }.joinToString(" · ") { (k, v) -> if (k == 0) v else "${cols.getOrElse(k) { "" }}: $v" }
    }

    /** La misma estructura sin lo escrito: se conservan los encabezados y la primera columna (los aspectos). */
    fun cleared() = TableData(cols, rows.map { r -> r.mapIndexed { k, v -> if (k == 0) v else "" } })

    companion object {
        const val MAX_COLS = 6
        const val MAX_ROWS = 80
        const val MAX_CELL = 400

        fun parse(s: String): TableData = try {
            val o = JSONObject(s)
            val c = o.getJSONArray("c")
            val r = o.optJSONArray("r") ?: JSONArray()
            TableData((0 until c.length()).map { c.optString(it) },
                (0 until r.length()).map { i -> r.optJSONArray(i)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList() }
            ).normalized()
        } catch (e: Exception) { empty() }

        /** Tabla nueva vacía: 3 columnas y 3 filas. */
        fun empty() = TableData(listOf("Aspecto", "Estado", "Observación"), List(3) { List(3) { "" } })

        /** Lista de chequeo: una fila por aspecto, con las columnas dadas (la primera es el aspecto). */
        fun checklist(cols: List<String>, aspects: List<String>) = TableData(cols, aspects.map { a -> listOf(a) + List(cols.size - 1) { "" } }).normalized()
    }
}
