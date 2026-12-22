package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfReader
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** Los DWG de AutoCAD 2007 a 2009: su compresión, y archivos de basura o dañados, que nunca cierran la app. */
class Dwg2007Test {
    private fun un(size: Int, vararg b: Int) = ByteArray(size).also { Lz2007.decompress(ByteArray(b.size) { k -> b[k].toByte() }, b.size, it) }

    @Test fun ordenDeLosLiterales_cadaByteUnaVez() {
        for (n in 1..32) assertEquals("de $n", (0 until n).toList(), Lz2007.ORDER[n].sorted())
    }

    @Test fun literales_yCopiaDeLoAnterior() {
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), un(8, 0, 1, 2, 3, 4, 5, 6, 7, 8))
        // Cuatro veces el último byte: la copia se solapa con lo que va escribiendo.
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 8, 8, 8, 8), un(12, 0, 1, 2, 3, 4, 5, 6, 7, 8, 0x40, 0))
    }

    @Test fun copiaDesdeAntesDelComienzo_esUnError() {
        try { un(64, 0, 1, 2, 3, 4, 5, 6, 7, 8, 0x4F, 0xF8); fail("debía avisar") } catch (e: DxfError) { }
    }

    @Test fun basura_nuncaSeCae() {
        val r = Random(2007)
        repeat(3000) {
            val b = ByteArray(r.nextInt(1, 400)) { r.nextInt().toByte() }
            try { Lz2007.decompress(b, b.size, ByteArray(r.nextInt(1, 2000))) } catch (e: DxfError) { }
        }
        repeat(200) {
            val b = ByteArray(r.nextInt(6, 6000)) { r.nextInt().toByte() }
            "AC1021".forEachIndexed { k, c -> b[k] = c.code.toByte() }
            try { DxfReader.read(b.inputStream()); fail("no es un plano") } catch (e: DxfError) { }
        }
    }
}
