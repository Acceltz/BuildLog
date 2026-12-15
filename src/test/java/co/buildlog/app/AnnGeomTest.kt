package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/** Tocar, escoger y mover anotaciones (pruebas en el PC). */
class AnnGeomTest {
    private val red = 0xFFFF0000.toInt()
    private fun pen(vararg p: Float) = Ann("pen", red, p.toList())
    private fun shape(t: String, x1: Float, y1: Float, x2: Float, y2: Float) = Ann(t, red, listOf(x1, y1, x2, y2))

    @Test fun lapizSeTocaCercaDelTrazoYNoLejos() {
        val a = pen(0.1f, 0.1f, 0.5f, 0.1f, 0.5f, 0.5f)
        assertEquals(0, AnnGeom.hit(listOf(a), 0.3f, 0.11f, 1f))
        assertEquals(0, AnnGeom.hit(listOf(a), 0.51f, 0.3f, 1f))
        assertEquals(-1, AnnGeom.hit(listOf(a), 0.2f, 0.4f, 1f))
    }

    @Test fun lineaYFlechaSeTocanSobreElSegmento() {
        for (t in listOf("line", "arrow")) {
            val a = shape(t, 0.1f, 0.1f, 0.9f, 0.9f)
            assertEquals(t, 0, AnnGeom.hit(listOf(a), 0.5f, 0.5f, 1f))
            assertEquals(t, -1, AnnGeom.hit(listOf(a), 0.9f, 0.1f, 1f))
            assertEquals(t, -1, AnnGeom.hit(listOf(a), 0.99f, 0.99f, 1f, tol = 0.01f)) // más allá de la punta
        }
    }

    @Test fun rectanguloYCirculoSeTocanPorDentro() {
        val r = shape("rect", 0.2f, 0.2f, 0.6f, 0.6f)
        assertEquals(0, AnnGeom.hit(listOf(r), 0.4f, 0.4f, 1f))
        assertEquals(-1, AnnGeom.hit(listOf(r), 0.8f, 0.8f, 1f))
        val c = shape("circle", 0.2f, 0.2f, 0.6f, 0.6f)
        assertEquals(0, AnnGeom.hit(listOf(c), 0.4f, 0.4f, 1f))
        assertEquals(-1, AnnGeom.hit(listOf(c), 0.22f, 0.22f, 1f, tol = 0.01f)) // esquina del recuadro: fuera del círculo
    }

    @Test fun rectanguloDibujadoAlReves() {
        val r = shape("rect", 0.6f, 0.6f, 0.2f, 0.2f)
        assertEquals(0, AnnGeom.hit(listOf(r), 0.4f, 0.4f, 1f))
    }

    @Test fun textoSeTocaSobreSusLetras() {
        val t = Ann("text", red, listOf(0.3f, 0.5f), "Fisura en placa", 1f)
        assertEquals(0, AnnGeom.hit(listOf(t), 0.4f, 0.48f, 1f))
        assertEquals(-1, AnnGeom.hit(listOf(t), 0.4f, 0.9f, 1f))
        val b = AnnGeom.bounds(t, 1f)
        assertTrue("el ancho crece con el texto", b[2] - b[0] > 0.2f)
    }

    @Test fun ganaLaDeMasArriba() {
        val abajo = shape("rect", 0.1f, 0.1f, 0.9f, 0.9f)
        val arriba = shape("circle", 0.4f, 0.4f, 0.6f, 0.6f)
        assertEquals(1, AnnGeom.hit(listOf(abajo, arriba), 0.5f, 0.5f, 1f))
        assertEquals(0, AnnGeom.hit(listOf(abajo, arriba), 0.2f, 0.2f, 1f))
    }

    @Test fun nadaQueTocarEnListaVaciaOAnotacionSinPuntos() {
        assertEquals(-1, AnnGeom.hit(emptyList(), 0.5f, 0.5f, 1f))
        assertEquals(-1, AnnGeom.hit(listOf(Ann("pen", red, emptyList())), 0.5f, 0.5f, 1f))
    }

    @Test fun fotoAltaMideIgualEnLosDosEjes() {
        // Foto vertical (aspecto 0,5): 0,03 de alto es la mitad de distancia real que 0,03 de ancho.
        val vertical = shape("line", 0.5f, 0.0f, 0.5f, 1.0f)
        val horizontal = shape("line", 0.0f, 0.5f, 1.0f, 0.5f)
        assertEquals(0, AnnGeom.hit(listOf(vertical), 0.53f, 0.5f, 0.5f))     // 0,03 de ancho: cerca
        assertEquals(0, AnnGeom.hit(listOf(horizontal), 0.5f, 0.515f, 0.5f))  // 0,015 de alto = 0,03 de ancho: cerca
        assertEquals(-1, AnnGeom.hit(listOf(horizontal), 0.5f, 0.53f, 0.5f))  // 0,03 de alto = 0,06 de ancho: lejos
    }

    @Test fun moverSinSalirseDeLaFoto() {
        val a = shape("rect", 0.7f, 0.7f, 0.9f, 0.9f)
        val m = AnnGeom.move(a, 0.5f, -0.1f)
        assertEquals(0.8f, m.p[0], 1e-5f); assertEquals(1.0f, m.p[2], 1e-5f) // se frena en el borde derecho
        assertEquals(0.6f, m.p[1], 1e-5f); assertEquals(0.8f, m.p[3], 1e-5f)
        val n = AnnGeom.move(a, -2f, -2f)
        assertEquals(0f, n.p[0], 1e-5f); assertEquals(0f, n.p[1], 1e-5f)
        assertEquals(0.2f, n.p[2], 1e-5f) // conserva el tamaño
        assertEquals(a.c, n.c); assertEquals(a.t, n.t)
    }

    @Test fun huellaDeSincronizacionNoCambiaConLasOpcionesDeFabrica() {
        val k = Sync.settingsKey(PdfSettings())
        assertFalse("no debe incluir campos nuevos", k.contains("photoNumber"))
        assertTrue(k.startsWith("PdfSettings(") && k.endsWith("pageTotal=true)"))
        assertNotEquals(k, Sync.settingsKey(PdfSettings(photoDate = true)))
        assertNotEquals(k, Sync.settingsKey(PdfSettings(photoLabel = "Registro")))
        assertEquals(k, Sync.settingsKey(PdfSettings(photoLabel = "  ")))
    }
}
