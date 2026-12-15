package co.buildlog.app

/** Buscar en Configuración (0.21): por el nombre de la opción, lo que dice debajo y otras palabras de lo que hay adentro. */
object SettingsFind {
    /** ¿[q] está en [texts]? Sin contar mayúsculas ni tildes; con varias palabras, todas tienen que estar. Vacío = todo. */
    fun matches(q: String, vararg texts: String): Boolean {
        val words = TeamRules.norm(q).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val all = TeamRules.norm(texts.joinToString(" "))
        return words.all { it in all }
    }
}
