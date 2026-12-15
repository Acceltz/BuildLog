package co.buildlog.app.sketch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** El cubo de vista (etapa 7): qué cara queda bajo el dedo y qué vista da cada cara. */
class CuboTest {
    private fun at(x: Double, y: Double, bearing: Double = 0.0, pitch: Double = 0.0) = Cube.faceAt(x, y, bearing, pitch)?.label

    @Test fun desdeArribaConElNorteArribaSeVenArribaYElSur() {
        assertTrue(Cube.visible(Triple(0.0, 0.0, 1.0), 0.0, 0.0))
        assertTrue(Cube.visible(Triple(0.0, -1.0, 0.0), 0.0, 0.0))
        assertFalse(Cube.visible(Triple(0.0, 1.0, 0.0), 0.0, 0.0))
        assertEquals("Arriba", at(0.0, -0.37))
        assertEquals("S", at(0.0, 0.9))
        assertNull(at(3.0, 3.0))
    }

    @Test fun conElEsteArribaLaCaraDeAdelanteEsElOeste() {
        // Giro 90°: se mira hacia el este, así que la cara de adelante (abajo en el ícono) es la del oeste.
        assertEquals("O", at(0.0, 0.9, bearing = 90.0))
        assertEquals("N", at(0.0, 0.9, bearing = 180.0))
        assertEquals("E", at(0.0, 0.9, bearing = 270.0))
    }

    @Test fun cadaCaraMiraDesdeSuLado() {
        // Mirar desde el sur es mirar hacia el norte (giro 0); desde el norte, hacia el sur (180); y así.
        val f = Cube.FACES.associateBy { it.label }
        assertEquals(0.0, f.getValue("S").bearing!!, 0.0)
        assertEquals(180.0, f.getValue("N").bearing!!, 0.0)
        assertEquals(270.0, f.getValue("E").bearing!!, 0.0)
        assertEquals(90.0, f.getValue("O").bearing!!, 0.0)
        assertNull(f.getValue("Arriba").bearing)
        assertEquals(0.0, f.getValue("Arriba").pitch, 0.0)
        assertTrue(Cube.FACES.filter { it.label != "Arriba" }.all { it.pitch in 1.0..Ed.MAX_PITCH })
    }

    @Test fun inclinadoSeSigueViendoArriba() {
        // Con la vista inclinada al máximo, la cara de arriba sigue a la vista y se puede tocar.
        assertTrue(Cube.visible(Triple(0.0, 0.0, 1.0), 37.0, Ed.MAX_PITCH))
        val top = Cube.corners(Triple(0.0, 0.0, 1.0)).map { (a, b, c) -> Cube.project(a, b, c, 37.0, Ed.MAX_PITCH) }
        val cx = top.sumOf { it.first } / 4; val cy = top.sumOf { it.second } / 4
        assertEquals("Arriba", at(cx, cy, 37.0, Ed.MAX_PITCH))
    }

    /** 0.19.0 (pedido del usuario: «si le doy arriba que me ponga arriba»): se puede tocar cualquier lado, esquina o «Arriba». */
    @Test fun tocar_llevaALaVistaTocada() {
        fun center(n: Triple<Double, Double, Double>, b: Double, p: Double, poly: List<Triple<Double, Double, Double>> = Cube.corners(n)) =
            poly.map { (x, y, z) -> Cube.project(x, y, z, b, p) }.let { l -> l.sumOf { it.first } / 4 to l.sumOf { it.second } / 4 }
        // Inclinada desde el sur, «Arriba» la deja plana con el mismo giro; ya plana, con el norte arriba.
        val top = center(Triple(0.0, 0.0, 1.0), 30.0, 50.0)
        assertEquals(30.0 to 0.0, Cube.pick(top.first, top.second, 30.0, 50.0))
        val flat = center(Triple(0.0, 0.0, 1.0), 30.0, 0.0)
        assertEquals(0.0 to 0.0, Cube.pick(flat.first, flat.second, 30.0, 0.0))
        // Desde arriba el norte no se ve como cara, pero su pestaña sí se toca.
        val n = Triple(0.0, 1.0, 0.0)
        assertFalse(Cube.visible(n, 0.0, 0.0))
        val tab = center(n, 0.0, 0.0, Cube.tab(n))
        assertEquals(180.0 to Cube.SIDE_PITCH, Cube.pick(tab.first, tab.second, 0.0, 0.0))
        // El sur, que sí se ve, y una esquina.
        val s = center(Triple(0.0, -1.0, 0.0), 0.0, 0.0)
        assertEquals(0.0 to Cube.SIDE_PITCH, Cube.pick(s.first, s.second, 0.0, 0.0))
        val se = Cube.project(1.0, -1.0, 1.0, 0.0, 0.0)
        assertEquals(315.0 to Cube.CORNER_PITCH, Cube.pick(se.first, se.second, 0.0, 0.0))
        // Las cuatro pestañas y caras de los lados se alcanzan desde arriba.
        val got = HashSet<Double>()
        for (i in -30..30) for (j in -30..30) Cube.pick(i / 15.0, j / 15.0, 0.0, 0.0)?.let { if (it.second == Cube.SIDE_PITCH) got += it.first }
        assertEquals(setOf(0.0, 90.0, 180.0, 270.0), got)
    }
}
