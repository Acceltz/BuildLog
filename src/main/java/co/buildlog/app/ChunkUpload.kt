package co.buildlog.app

/**
 * Subida en trozos con las sesiones de subida de Dropbox (videos, etapa 2): `upload_session/start`, `append_v2` y `finish` en modo
 * «add» (nunca reemplaza). Después de cada trozo guarda la sesión y cuántos bytes ya tiene Dropbox ([State]): una subida cortada
 * sigue donde iba. Sin Android: se prueba en el PC (SubidaPorTrozosTest).
 */
object ChunkUpload {
    /** 4 MiB por trozo: múltiplo de 4 MiB, como pide Dropbox, y poco que repetir si se corta en datos lentos. */
    const val CHUNK = 4 * 1024 * 1024

    /** Lo guardado de una subida a medias: la sesión, los bytes que Dropbox ya tiene y el tamaño del archivo. */
    data class State(val session: String, val offset: Long, val size: Long) {
        fun text() = "$session|$offset|$size"

        companion object {
            /** Nulo si no hay o está dañado. */
            fun parse(s: String?): State? {
                if (s == null) return null
                val size = s.substringAfterLast('|', "").toLongOrNull() ?: return null
                val head = s.substringBeforeLast('|', "")
                val off = head.substringAfterLast('|', "").toLongOrNull() ?: return null
                val session = head.substringBeforeLast('|', "")
                if (session.isBlank() || size < 0 || off !in 0..size) return null
                return State(session, off, size)
            }
        }
    }

    /** Lo más grande que Dropbox recibe de una vez (`files/upload`): 150 MiB. Lo que pasa de ahí va en trozos ([file]). */
    const val SIMPLE_MAX = 150L * 1024 * 1024

    /**
     * Sube el archivo [f] (un PDF o un plano) a [path]: de una vez hasta [limit] y, más grande, en trozos en una sesión nueva (etapa 4:
     * un informe de 200 fotos en calidad Alta pasa de 150 MiB y Dropbox no lo recibía). La sesión no se guarda: el PDF se vuelve a
     * armar en el próximo intento. Si el archivo no se puede leer, [Unreadable].
     */
    fun file(cloud: Cloud, path: String, f: java.io.File, limit: Long = SIMPLE_MAX, chunk: Int = CHUNK, check: () -> Unit = {}) {
        val size = f.length()
        if (size <= limit) { cloud.upload(path, f); return }
        val raf = try { java.io.RandomAccessFile(f, "r") } catch (e: java.io.IOException) { throw Unreadable("No se pudo abrir ${f.name}", e) }
        raf.use {
            upload(cloud, path, size, { off, buf, len ->
                try { raf.seek(off); raf.readFully(buf, 0, len) } catch (e: java.io.IOException) { throw Unreadable("No se pudo leer ${f.name}", e) }
            }, null, {}, chunk, check)
        }
    }

    /** El archivo ya no se puede leer (se borró, cambió o falta el permiso): no es un problema de la red. */
    class Unreadable(msg: String, cause: Throwable? = null) : Exception(msg, cause)

    /** Correcciones de offset seguidas que se aceptan antes de rendirse (no quedarse dando vueltas). */
    private const val MAX_FIX = 5

    /**
     * Sube los [size] bytes que da [read] a [path] en [cloud]. [read](offset, buf, len) llena `buf[0, len)` desde offset, o lanza
     * [Unreadable]. [saved]: la subida a medias que había (si es de otro tamaño, no sirve); [save] guarda el estado después de cada
     * trozo (nulo = ya no hay subida a medias). [check] se llama antes de cada trozo (para poder cancelar sin perder lo subido).
     * Si Dropbox dice que la sesión ya no existe (vence a los 7 días), empieza de nuevo una vez. Los errores de red salen tal cual,
     * con el estado guardado.
     */
    fun upload(cloud: Cloud, path: String, size: Long, read: (Long, ByteArray, Int) -> Unit, saved: State?, save: (State?) -> Unit,
               chunk: Int = CHUNK, check: () -> Unit = {}) {
        require(chunk > 0 && size >= 0)
        var st = saved?.takeIf { it.size == size && it.offset in 0..size }
        if (saved != null && st == null) save(null)
        val buf = ByteArray(minOf(chunk.toLong(), maxOf(size, 1L)).toInt())
        var restarted = false
        var fixes = 0
        while (true) {
            check()
            val cur = st
            try {
                if (cur == null) {
                    val n = minOf(chunk.toLong(), size).toInt()
                    if (n > 0) read(0, buf, n)
                    st = State(cloud.start(buf, n), n.toLong(), size)
                    save(st)
                    continue
                }
                val n = minOf(chunk.toLong(), size - cur.offset).toInt()
                if (n > 0) read(cur.offset, buf, n)
                if (cur.offset + n >= size) {
                    cloud.finish(cur.session, cur.offset, buf, n, path)
                    save(null)
                    return
                }
                cloud.append(cur.session, cur.offset, buf, n)
                st = cur.copy(offset = cur.offset + n)
                save(st)
                fixes = 0
            } catch (e: Cloud.WrongOffset) {
                // Dropbox tiene otra cantidad (p. ej. llegó un trozo cuya respuesta se perdió): se sigue desde la que dice.
                if (cur == null || e.correct !in 0..size || e.correct == cur.offset || ++fixes > MAX_FIX) { save(null); throw e }
                st = cur.copy(offset = e.correct)
                save(st)
            } catch (e: Cloud.SessionGone) {
                save(null)
                if (restarted) throw e
                restarted = true
                st = null
            } catch (e: Unreadable) {
                save(null)
                throw e
            }
        }
    }
}
