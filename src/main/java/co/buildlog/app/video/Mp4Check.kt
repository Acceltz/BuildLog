package co.buildlog.app.video

import java.io.File
import java.io.RandomAccessFile

/**
 * ¿El MP4 se puede reproducir? Mira solo las cajas de primer nivel: sin la caja «moov» (el índice, que el teléfono escribe al
 * terminar de grabar) ningún reproductor lo abre. Pasa cuando la app se cierra mientras graba.
 */
object Mp4Check {
    fun playable(f: File): Boolean = try {
        RandomAccessFile(f, "r").use { r ->
            val len = r.length()
            var pos = 0L
            var boxes = 0
            while (pos + 8 <= len && boxes++ < 10_000) {
                r.seek(pos)
                val small = r.readInt().toLong() and 0xFFFFFFFFL
                val type = ByteArray(4).also { r.readFully(it) }.toString(Charsets.ISO_8859_1)
                val size = when (small) {
                    1L -> if (pos + 16 <= len) r.readLong() else return@use false
                    0L -> len - pos // hasta el final del archivo: lo que sigue no es el índice
                    else -> small
                }
                if (type == "moov") return@use size >= 8 && pos + size <= len
                if (size < 8) return@use false
                pos += size
            }
            false
        }
    } catch (e: Exception) { false }
}
