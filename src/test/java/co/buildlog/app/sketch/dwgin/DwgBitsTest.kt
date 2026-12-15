package co.buildlog.app.sketch.dwgin

import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import kotlin.random.Random

/** Las piezas del lector de DWG que no necesitan un plano: los tipos por bits, la descompresión y los errores del contenedor. */
class DwgBitsTest {

    /** Escribe bits en orden (el más alto primero), como los guarda el DWG. */
    private class W {
        private val bits = ArrayList<Int>()
        fun bit(v: Int) = apply { bits += v and 1 }
        fun bits(v: Int, n: Int) = apply { for (k in n - 1 downTo 0) bit(v ushr k) }
        fun byte(v: Int) = bits(v, 8)
        fun bytes(vararg v: Int) = apply { v.forEach { byte(it) } }
        fun le(v: Long, n: Int) = apply { for (k in 0 until n) byte((v ushr (8 * k)).toInt() and 0xFF) }
        fun reader(): Bits {
            val out = ByteArray((bits.size + 7) / 8)
            for ((i, b) in bits.withIndex()) if (b == 1) out[i / 8] = (out[i / 8].toInt() or (0x80 ushr (i % 8))).toByte()
            return Bits(out, 0, bits.size.toLong())
        }
    }

    @Test fun cortosYLargos_lasCuatroFormas() {
        val r = W().bits(0, 2).le(0x1234, 2).bits(1, 2).byte(200).bits(2, 2).bits(3, 2)
            .bits(0, 2).le(0x12345678, 4).bits(1, 2).byte(7).bits(2, 2).reader()
        assertEquals(0x1234, r.bs()); assertEquals(200, r.bs()); assertEquals(0, r.bs()); assertEquals(256, r.bs())
        assertEquals(0x12345678L, r.bl()); assertEquals(7L, r.bl()); assertEquals(0L, r.bl())
        assertEquals(0L, r.remaining)
    }

    @Test fun dobles_conYSinValorPorDefecto() {
        val pi = java.lang.Double.doubleToRawLongBits(Math.PI)
        val r = W().bits(1, 2).bits(2, 2).bits(0, 2).le(pi, 8)
            .bits(0, 2).bits(3, 2).le(pi, 8).bits(1, 2).le(pi and 0xFFFFFFFFL, 4).reader()
        assertEquals(1.0, r.bd(), 0.0); assertEquals(0.0, r.bd(), 0.0); assertEquals(Math.PI, r.bd(), 0.0)
        assertEquals(2.5, r.dd(2.5), 0.0)
        assertEquals(Math.PI, r.dd(2.5), 0.0)
        // Con el mismo exponente, cambiar los 4 bytes bajos da el número exacto.
        val near = java.lang.Double.longBitsToDouble(pi xor 0xFFL)
        assertEquals(Math.PI, r.dd(near), 0.0)
    }

    @Test fun modulares_ejemplosDeLaEspecificacion() {
        // MC 4610 = 10000010 00100100; con el bit 0x40 del último byte es negativo.
        assertEquals(4610L, W().bytes(0x82, 0x24).reader().mc())
        assertEquals(-1L, W().bytes(0x41).reader().mc())
        assertEquals(624485L, W().bytes(0xE5, 0x8E, 0x26).reader().umc())
        // MS de 100000: 15 bits por palabra.
        assertEquals(100000L, W().bytes(0xA0, 0x86, 0x03, 0x00).reader().ms())
    }

    @Test fun referencias_codigoYValor() {
        val r = W().bytes(0x52, 0x01, 0x02).bytes(0x40).reader()
        assertEquals(0x0102L, r.h()); assertEquals(5, r.lastCode)
        assertEquals(0L, r.h()); assertEquals(4, r.lastCode)
        assertEquals(11L, Bits.absolute(0x6, 0, 10)); assertEquals(9L, Bits.absolute(0x8, 0, 10))
        assertEquals(13L, Bits.absolute(0xA, 3, 10)); assertEquals(7L, Bits.absolute(0xC, 3, 10)); assertEquals(3L, Bits.absolute(0x4, 3, 10))
    }

    @Test fun bytesSinAlinear_yTextos() {
        val r = W().bits(5, 3).byte(0xAB).bits(1, 2).byte(3).byte('o'.code).byte(0x80).byte('!'.code)
            .bits(1, 2).byte(2).le('ñ'.code.toLong(), 2).le(0, 2).reader()
        assertEquals(5, r.bits(3)); assertEquals(0xAB, r.rc())
        assertEquals("o€!", r.tv())
        assertEquals("ñ", r.tu())
    }

    @Test fun datosQueSeAcaban_danDwgBad() {
        for (read in listOf<(Bits) -> Unit>({ it.bs() }, { it.rd() }, { it.tv() }, { it.umc(); it.umc() }, { it.h() })) {
            try { read(W().bits(0, 2).byte(9).reader()); fail("debía fallar") } catch (e: DwgBad) { }
        }
        try { W().bytes(0x81, 0x81, 0x81, 0x81, 0x81, 0x81, 0x81, 0x81, 0x81, 0x81, 0x81).reader().mc(); fail() } catch (e: DwgBad) { }
    }

    // ---------- descompresión ----------

    private fun lz(vararg b: Int, max: Int = 64): String {
        val src = ByteArray(b.size) { b[it].toByte() }
        val dst = ByteArray(max)
        Lz.decompress(src, 0, src.size, dst, 0, max)
        return String(dst, Charsets.ISO_8859_1).trimEnd('\u0000')
    }

    @Test fun lz_literalesYCopiasQueSeSolapan() {
        // «ABCD», copiar 8 bytes desde 4 atrás (se solapa), fin.
        assertEquals("ABCDABCDABCD", lz(0x01, 'A'.code, 'B'.code, 'C'.code, 'D'.code, 0x26, 0x0C, 0x00, 0x11))
        // Código corto (≥ 0x40) con un literal pegado.
        assertEquals("XYZWXYZW!", lz(0x01, 'X'.code, 'Y'.code, 'Z'.code, 'W'.code, 0x5D, 0x00, '!'.code, 0x11))
        // El tope de salida corta la copia sin salirse.
        assertEquals("ABCDAB", lz(0x01, 'A'.code, 'B'.code, 'C'.code, 'D'.code, 0x26, 0x0C, 0x00, 0x11, max = 6))
    }

    @Test fun lz_danado_daDxfError() {
        for (bad in listOf(intArrayOf(0x01, 'A'.code, 'B'.code), intArrayOf(0x01, 1, 2, 3, 4, 0x26, 0x40, 0x00, 0x11), intArrayOf(0x01, 1, 2, 3, 4, 0x05))) {
            try { lz(*bad); fail("debía fallar: ${bad.toList()}") } catch (e: DxfError) { }
        }
    }

    // ---------- contenedor y archivo completo ----------

    private fun file(magic: String, size: Int, fill: (ByteArray) -> Unit = {}) =
        ByteArray(size).also { magic.toByteArray(Charsets.ISO_8859_1).copyInto(it); fill(it) }

    private fun message(b: ByteArray): String = try {
        DxfReader.read(ByteArrayInputStream(b)); "sin error"
    } catch (e: DxfError) { e.message ?: "" }

    @Test fun versiones() {
        assertTrue(DwgReader.isDwg("AC1032".toByteArray(), 6))
        assertTrue(!DwgReader.isDwg("AC10".toByteArray(), 4))
        assertNull(DwgReader.check("AC1018".toByteArray(), 6))
        assertEquals(DwgReader.V2007, DwgReader.check("AC1021".toByteArray(), 6))
        assertEquals(DwgReader.OLD, DwgReader.check("AC1009".toByteArray(), 6))
    }

    @Test fun archivosQueNoSonUnPlano_avisanSinCaerse() {
        assertTrue(message(file("AC1032", 100)).contains("pequeño"))
        assertTrue(message(file("AC1032", 4096)).contains("dañado"))
        assertEquals(DwgReader.V2007, message(file("AC1021", 4096)))
        assertTrue(message(file("AC1015", 4096)).contains("dañado"))
    }

    @Test fun basuraConFirmaDeDwg_siempreDxfErrorONada() {
        val rnd = Random(7)
        for (k in 0 until 300) {
            val magic = listOf("AC1015", "AC1018", "AC1024", "AC1027", "AC1032", "AC1012")[k % 6]
            val b = file(magic, rnd.nextInt(0x100, 20_000)) { a -> for (i in 6 until a.size) a[i] = rnd.nextInt(256).toByte() }
            try { DxfReader.read(ByteArrayInputStream(b)) } catch (e: DxfError) { } catch (e: Throwable) { fail("$magic caso $k: $e") }
        }
    }
}
