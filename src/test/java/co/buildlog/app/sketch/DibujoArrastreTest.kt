package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/**
 * Arrastrar en un esquema de miles de elementos (etapa 3, exceso). Con 3.000 elementos, en un teléfono virtual de 2 GB «Mover todo» iba a
 * unos 7 cuadros por segundo (150 ms cada uno; sin la regla de los textos, 100 ms): en cada cuadro se volvía a dibujar todo el
 * esquema y a acomodar sus textos ([Labels.fit]). Ahora ([SketchPrims]) se acomodan una vez por esquema y, mientras se arrastra:
 * - todo el dibujo («Mover todo», o mientras se pone sobre el mapa): es el mismo dibujo, corrido;
 * - un elemento: los demás quedan como estaban y el que se mueve se acomoda solo; al soltarlo se acomoda todo otra vez.
 */
class DibujoArrastreTest {
    private val eje = El(2, Kind.AXIS, listOf(P(0.0, 0.0), P(35.9, 0.0)), "Alineamiento 1", step = 20.0, k0 = 100.0, h = 2.0)
    private val calzada = El(1, Kind.ROAD, listOf(P(0.0, 0.0), P(35.9, 0.0)), "Calzada 1", w = 3.5, lanes = 2, berm = true, bw = 1.0, h = 2.0)
    private val z1 = El(3, Kind.FOOTING, listOf(P(12.0, -8.0)), "Z-1", w = 1.5, len = 1.5, h = 2.0)
    private val z2 = El(4, Kind.FOOTING, listOf(P(33.0, 6.0)), "Z-2", w = 1.5, len = 1.5, h = 2.0)
    private val chico = Sketch("c", "Choques", els = listOf(calzada, eje, z1, z2))

    /** Miles de elementos juntos, con nombres y abscisas que se montan (como `esquema-3000.json` de las pruebas del teléfono). */
    private fun grande(n: Int): Sketch {
        val els = (0 until n).map { i ->
            val x = (i % 60) * 9.0; val y = (i / 60) * 7.0
            when (i % 5) {
                0 -> El(i + 1L, Kind.AXIS, listOf(P(x, y), P(x + 40, y + 3)), "Eje $i", step = 10.0, h = 1.5)
                1 -> El(i + 1L, Kind.ROAD, listOf(P(x, y), P(x + 25, y)), "Calzada $i", w = 3.5, h = 1.5)
                2 -> El(i + 1L, Kind.POINT, listOf(P(x + 1, y + 1)), "P$i", h = 1.0)
                3 -> El(i + 1L, Kind.FOOTING, listOf(P(x + 2, y - 2)), "Z-$i", w = 1.5, len = 1.5, h = 1.2)
                else -> El(i + 1L, Kind.TEXT, listOf(P(x + 3, y + 2)), "Nota $i", h = 1.0)
            }
        }
        return Sketch("g", "Grande", els = els)
    }

    private fun Prim.shift(d: P): Prim = when (this) {
        is PLine -> copy(pts = pts.map { it + d })
        is PText -> copy(at = at + d, alt = alt.map { it.copy(at = it.at + d) })
        is PCircle -> copy(c = c + d)
    }

    /** Mismos textos, rayas y círculos en el mismo orden, en el mismo sitio (a menos de 1 mm). */
    private fun assertSame(esperado: List<Prim>, visto: List<Prim>) {
        assertEquals(esperado.size, visto.size)
        fun near(a: P, b: P) = abs(a.x - b.x) < 1e-3 && abs(a.y - b.y) < 1e-3
        for ((a, b) in esperado.zip(visto)) {
            val ok = when {
                a is PLine && b is PLine -> a.layer == b.layer && a.closed == b.closed && a.pts.size == b.pts.size && a.pts.zip(b.pts).all { (p, q) -> near(p, q) }
                a is PText && b is PText -> a.layer == b.layer && a.s == b.s && a.rot == b.rot && a.center == b.center && near(a.at, b.at)
                a is PCircle && b is PCircle -> a.layer == b.layer && abs(a.r - b.r) < 1e-9 && near(a.c, b.c)
                else -> false
            }
            assertTrue("$a ≠ $b", ok)
        }
    }

    private fun ed(sk: Sketch) = Ed(sk).apply {
        dp = 1f
        view = View2D.local(P(0.0, 0.0), 10.0, 1000, 800) // 10 px por metro; el (0, 0) en el píxel (500, 400)
        snap = false
        port = object : Port {
            override fun pan(dx: Float, dy: Float) {}
            override fun zoom(z: Float, fx: Float, fy: Float) {}
            override fun fit(b: Box?) {}
            override fun goTo(lat: Double, lon: Double) {}
        }
    }
    private fun px(p: P) = Offset(500f + 10f * p.x.toFloat(), 400f - 10f * p.y.toFloat())

    @Test fun acomodadoUnaVez_igualQueShapesAll() {
        // Con una capa oculta y un elemento de color (auditoría 2026-12-14): la pantalla igual que el PDF y el DXF.
        val conCapas = chico.copy(els = chico.els + El(9, Kind.LINE, listOf(P(0.0, 5.0), P(9.0, 5.0)), color = 1),
            layers = listOf(SkLayer(Layers.main(Kind.FOOTING).name, on = false)))
        for (s in listOf(chico, grande(300), conCapas)) {
            val sp = SketchPrims(s)
            assertEquals(Shapes.all(s), sp.all)
            assertEquals(s.els.size, sp.each.size)
            assertEquals(sp.all, sp.each.flatten())
        }
        // Lo de cada elemento: lo suyo (el eje lleva sus abscisas y su nombre).
        val sp = SketchPrims(chico)
        assertTrue(sp.each[1].filterIsInstance<PText>().any { it.s == "Alineamiento 1" })
        assertTrue(sp.each[2].filterIsInstance<PText>().all { it.s == "Z-1" })
        // La capa oculta no se dibuja y la línea roja sale roja.
        val cp = SketchPrims(conCapas)
        assertTrue(cp.each[2].none { it.layer.name == Layers.main(Kind.FOOTING).name })
        assertTrue(SketchPrims(chico).each[2].any { it.layer.name == Layers.main(Kind.FOOTING).name })
        assertEquals(1, (cp.each[4].single() as PLine).aci)
    }

    @Test fun sinArrastrar_esLoDeSiempre() {
        val e = ed(chico)
        assertEquals(Shapes.all(chico), e.prims())
        assertSame(e.prims(), e.prims()) // la segunda vez sale de lo guardado
    }

    @Test fun moverTodo_esElMismoDibujoCorrido() {
        val e = ed(chico)
        e.moveAll = true
        e.down(Offset(300f, 300f))
        e.move(Offset(350f, 320f)); e.move(Offset(400f, 340f)) // 10 m a la derecha y 4 m abajo
        val live = e.live!!
        assertSame(Shapes.all(chico).map { it.shift(P(10.0, -4.0)) }, e.prims())
        assertSame(Shapes.all(live), e.prims()) // igual que si se acomodara de nuevo
        e.up()
        assertNull(e.live)
        assertEquals(Shapes.all(e.sk), e.prims())
    }

    @Test fun arrastrarUnElemento_losDemasQuedanComoEstaban() {
        val e = ed(chico)
        e.sel = 3 // la zapata Z-1: se mueve desde su círculo azul del centro
        val from = px(e.moveHandle(z1))
        e.down(from)
        e.move(from + Offset(40f, 0f)); e.move(from + Offset(80f, 0f)) // 8 m a la derecha
        val before = SketchPrims(chico)
        val moved = e.live!!.els.single { it.id == 3L }
        assertEquals(P(20.0, -8.0), moved.pts[0])
        val now = e.prims()
        val expected = chico.els.indices.flatMap { i -> if (chico.els[i].id == 3L) Labels.fit(Shapes.of(moved)) else before.each[i] }
        assertEquals(expected, now)
        e.up()
        assertEquals(Shapes.all(e.sk), e.prims()) // al soltar se acomoda todo
    }

    @Test fun ponerSobreElMapa_esElMismoDibujoCorrido() {
        val e = ed(chico)
        e.placing = true
        val shown = e.shown
        assertTrue(shown.geo)
        assertSame(Shapes.all(shown), e.prims())
    }

    @Test fun milesDeElementos_arrastrarNoVuelveAAcomodarTodo() {
        val s = grande(3000)
        val e = ed(s)
        e.prims() // se acomoda una vez, al abrir
        repeat(2) { Shapes.all(s) } // calentar
        fun ms(f: () -> Unit): Double { val t = System.nanoTime(); f(); return (System.nanoTime() - t) / 1e6 }
        val full = (1..3).map { ms { Shapes.all(s) } }.sorted()[1]
        e.moveAll = true
        e.down(Offset(300f, 300f))
        val frames = (1..10).map { i -> e.move(Offset(300f + i * 5f, 300f)); ms { e.prims() } }.sorted()
        e.up()
        val frame = frames[5]
        assertTrue("un cuadro: $frame ms; acomodar todo: $full ms", frame < full / 2)
    }
}
