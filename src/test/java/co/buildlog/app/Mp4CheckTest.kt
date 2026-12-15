package co.buildlog.app

import co.buildlog.app.video.Mp4Check
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/**
 * Video que quedó a medias (la app se cerró grabando, prueba unida de la etapa 1): el MP4 no tiene su índice («moov») y ningún
 * reproductor lo abre. Antes se publicaba igual en DCIM; ahora se mira antes.
 */
class Mp4CheckTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun box(type: String, body: Int = 8, size: Long? = null, large: Boolean = false): ByteArray {
        val o = ByteArrayOutputStream(); val d = DataOutputStream(o)
        if (large) { d.writeInt(1); d.writeBytes(type); d.writeLong(size ?: (16L + body)) }
        else { d.writeInt((size ?: (8L + body)).toInt()); d.writeBytes(type) }
        d.write(ByteArray(body)); return o.toByteArray()
    }
    private fun file(vararg parts: ByteArray) = tmp.newFile().apply { writeBytes(parts.fold(ByteArray(0)) { a, b -> a + b }) }

    @Test fun completo_con_el_indice_al_final_o_al_comienzo() {
        assertTrue(Mp4Check.playable(file(box("ftyp"), box("mdat", 100), box("moov", 40))))
        assertTrue(Mp4Check.playable(file(box("ftyp"), box("moov", 40), box("mdat", 100))))
        // mdat de más de 4 GB se escribe con tamaño de 64 bits.
        assertTrue(Mp4Check.playable(file(box("ftyp"), box("mdat", 100, large = true), box("moov", 40))))
    }

    @Test fun a_medias_no_sirve() {
        // Así lo deja el teléfono si la app se cierra grabando: espacio reservado («free») y datos sin índice.
        assertFalse(Mp4Check.playable(file(box("ftyp"), box("free", 64), box("mdat", 100))))
        // mdat «hasta el final del archivo» (tamaño 0) o más largo que el archivo.
        assertFalse(Mp4Check.playable(file(box("ftyp"), box("mdat", 100, size = 0))))
        assertFalse(Mp4Check.playable(file(box("ftyp"), box("mdat", 100, size = 5000))))
        // El índice empezó a escribirse pero no terminó.
        assertFalse(Mp4Check.playable(file(box("ftyp"), box("mdat", 100), box("moov", 40, size = 400))))
    }

    @Test fun vacio_o_basura_no_sirve() {
        assertFalse(Mp4Check.playable(file()))
        assertFalse(Mp4Check.playable(file(ByteArray(3))))
        assertFalse(Mp4Check.playable(file(box("ftyp"), ByteArray(4))))
        assertFalse(Mp4Check.playable(file(box("ftyp"), box("xxxx", 0, size = 2))))
        assertFalse(Mp4Check.playable(tmp.root.resolve("no-existe.mp4")))
    }
}
