package co.buildlog.app

/**
 * Teléfono sin espacio (etapa 3): con el almacenamiento lleno, guardar un cambio o abrir la base fallaba con «ENOSPC»,
 * «SQLITE_FULL» o «SQLITE_IOERR_SHMSIZE» (no se puede agrandar el archivo de la base) y la app se cerraba. Esos errores se
 * reconocen para avisar ([MESSAGE]) en vez de cerrarse; los demás siguen cerrando la app como antes. Sin Android: se prueba en el PC.
 */
object NoSpace {
    const val MESSAGE = "El teléfono no tiene espacio libre: no se pudo guardar. Libera espacio (fotos, videos, apps) y vuelve a intentarlo."
    const val OPEN = "El teléfono no tiene espacio libre: BuildLog no puede leer sus datos. Libera espacio (fotos, videos, apps) y vuelve a abrirla."
    private val SIGNS = listOf("ENOSPC", "No space left on device", "SQLITE_FULL", "SQLITE_IOERR_SHMSIZE")

    /** Con menos de esto libre se prueba si la base abre antes de mostrar la app. */
    const val LOW = 2L shl 20

    /**
     * Si al abrir la app hay que mostrar la pantalla «Sin espacio»: con [usable] bytes libres por debajo de [LOW] se prueba
     * [open] (abrir la base); si falla por falta de espacio, sí. Con espacio, [open] no se llama.
     */
    fun blocks(usable: Long, open: () -> Unit): Boolean {
        if (usable >= LOW) return false
        return try { open(); false } catch (e: Exception) { matches(e) }
    }

    /** Hace [b]; si falla por falta de espacio da falso (sin cerrar la app). Otro error sigue fallando como antes. */
    inline fun attempt(b: () -> Unit): Boolean = try { b(); true } catch (e: Exception) { if (matches(e)) false else throw e }

    /** Si [e] (o lo que lo causó) es por falta de espacio. */
    fun matches(e: Throwable): Boolean {
        var t: Throwable? = e
        var n = 0
        while (t != null && n++ < 10) {
            if (t.javaClass.simpleName == "SQLiteFullException") return true
            val m = t.message ?: ""
            if (SIGNS.any { m.contains(it) }) return true
            t = t.cause
        }
        return false
    }
}
