package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Etapa 5.2: «cuando pongo dos dedos en la pantalla del esquema se desplaza solo, sobretodo si muevo los dedos».
 * Causa: sobre el mapa, `CameraUpdateFactory.zoomBy(z, punto)` de MapLibre lleva el CENTRO del mapa al punto de los dedos (no lo
 * deja quieto): cada temblor de los dedos corría el mapa. Sin mapa, se acercaba alrededor del centro nuevo de los dedos y después
 * se corría lo que se movieron (orden al revés: unos píxeles de más en cada gesto).
 * Ahora cada paso de dos dedos ([Pinch]) acerca alrededor de donde ESTABA el centro de los dedos y corre lo que se movió: lo que
 * está bajo los dedos sigue bajo los dedos; dedos quietos no mueven nada; dos dedos nunca dibujan, escogen ni mueven un elemento.
 */
class DosDedosTest {
    /** Una vista que anota qué le piden y hace lo mismo que la pantalla (para ver dónde queda cada punto). */
    private class FakePort(var v: View2D) : Port {
        val calls = ArrayList<String>()
        override fun pan(dx: Float, dy: Float) { calls += "pan $dx $dy"; v = v.copy(tx = v.tx + dx, ty = v.ty + dy) }
        override fun zoom(z: Float, fx: Float, fy: Float) { calls += "zoom $z $fx $fy"; v = v.pinched(Pinch(z, Offset(fx, fy), Offset.Zero)) }
        override fun fit(b: Box?) { calls += "fit" }
    }

    /** Dedos como los manda Compose: el que se apoya llega sin «antes»; el que se levanta llega una vez sin apoyo. */
    private class Hand(val ed: Ed) {
        private val now = LinkedHashMap<Int, Offset>()
        fun step(vararg ch: Pair<Int, Offset?>) {
            val before = LinkedHashMap(now)
            for ((id, p) in ch) if (p == null) now.remove(id) else now[id] = p
            if (before.isEmpty()) { ed.down(now.values.first()); return } // awaitFirstDown
            val ids = (before.keys + now.keys).distinct()
            ed.touches(ids.map { id -> Touch(now[id] ?: before.getValue(id), before[id] ?: now.getValue(id), id in now, id in before) })
        }
    }

    private val local = View2D.local(P(0.0, 0.0), 10.0, 1000, 800)
    private lateinit var ed: Ed

    @Before fun setUp() {
        ed = Ed(Sketch("d", "Dos dedos", els = listOf(
            El(1, Kind.LINE, listOf(P(-20.0, 0.0), P(20.0, 0.0))),
            El(2, Kind.POINT, listOf(P(10.0, 10.0)), "P1"))))
        ed.dp = 1f
        ed.view = local
        ed.snap = false
    }

    private fun onScreen(v: View2D, w: P) = Offset(v.sx(w), v.sy(w))
    private fun assertNear(msg: String, a: Offset, b: Offset, tol: Float = 0.01f) =
        assertTrue("$msg: $a ≠ $b", hypot(a.x - b.x, a.y - b.y) <= tol)

    // ---------- la cuenta (pura) ----------

    @Test fun dedosQuietos_noCambianLaVista() {
        val t = listOf(Touch(Offset(300f, 300f), Offset(300f, 300f), true, true), Touch(Offset(600f, 500f), Offset(600f, 500f), true, true))
        val p = Pinch.of(t)!!
        assertEquals(1f, p.zoom, 0f); assertEquals(Offset.Zero, p.pan)
        assertEquals(local, local.pinched(p))
    }

    @Test fun elPuntoBajoElCentroDeLosDedos_quedaBajoElCentroNuevo() {
        // Un solo paso grande: se abren al doble y se corren (100, -40).
        val before = listOf(Offset(400f, 400f), Offset(600f, 400f))
        val after = listOf(Offset(500f, 160f), Offset(900f, 160f))
        val p = Pinch.of(before.zip(after) { b, a -> Touch(a, b, true, true) })!!
        assertEquals(2f, p.zoom, 1e-6f)
        assertEquals(Offset(500f, 400f), p.pivot)
        assertEquals(Offset(200f, -240f), p.pan)
        val w = local.world(500f, 400f)
        assertNear("el centro", onScreen(local.pinched(p), w), Offset(700f, 160f), 1e-3f)
        // Y cada dedo sigue sobre lo suyo.
        for ((b, a) in before.zip(after)) assertNear("un dedo", onScreen(local.pinched(p), local.world(b.x, b.y)), a, 1e-3f)
    }

    @Test fun pinzaYCorrerEnMuchosPasos_cadaDedoSigueSobreLoSuyo_tambienEnLaVistaGiradaDelMapa() {
        val g = Math.toRadians(1.3); val s = 0.05
        val mapa = View2D(4_880_000.0, 2_070_000.0, s * cos(g), s * sin(g), s * sin(g), -s * cos(g), 540.0, 900.0)
        for (v0 in listOf(local, mapa)) {
            var v = v0
            val f1 = Offset(300f, 500f); val f2 = Offset(500f, 600f)
            val w1 = v0.world(f1.x, f1.y); val w2 = v0.world(f2.x, f2.y)
            val c = (f1 + f2) / 2f
            fun at(t: Float, f: Offset) = c + Offset(150f, 90f) * t + (f - c) * (1 + 1.5f * t)
            for (i in 1..40) {
                val a = i / 40f; val b = (i - 1) / 40f
                v = v.pinched(Pinch.of(listOf(Touch(at(a, f1), at(b, f1), true, true), Touch(at(a, f2), at(b, f2), true, true)))!!)
            }
            assertNear("dedo 1", onScreen(v, w1), at(1f, f1), 0.05f)
            assertNear("dedo 2", onScreen(v, w2), at(1f, f2), 0.05f)
        }
    }

    @Test fun temblorDeLosDedos_noDejaNadaCorrido() {
        var v = local
        for (i in 0 until 400) {
            val s = if (i % 2 == 0) 2f else -2f
            val t = listOf(Touch(Offset(300f + s, 300f - s), Offset(300f - s, 300f + s), true, true),
                Touch(Offset(600f - s, 500f + s), Offset(600f + s, 500f - s), true, true))
            v = v.pinched(Pinch.of(t)!!)
        }
        for (w in listOf(P(0.0, 0.0), P(40.0, -30.0), P(-45.0, 35.0))) assertNear("$w", onScreen(v, w), onScreen(local, w), 0.05f)
    }

    @Test fun conUnSoloDedoApoyadoEnLosDosEventos_noHayPinza() {
        assertNull(Pinch.of(listOf(Touch(Offset(1f, 1f), Offset(1f, 1f), true, false), Touch(Offset(5f, 5f), Offset(5f, 5f), true, false))))
        val p = Pinch.of(listOf(Touch(Offset(10f, 0f), Offset(0f, 0f), true, true), Touch(Offset(50f, 50f), Offset(50f, 50f), true, false)))!!
        assertEquals(1f, p.zoom, 0f); assertEquals(Offset(10f, 0f), p.pan)
    }

    // ---------- en el editor ----------

    @Test fun enElMapa_seAcercaAlrededorDeDondeEstabanLosDedos_yLuegoSeCorre() {
        val port = FakePort(local); ed.port = port
        val h = Hand(ed)
        h.step(1 to Offset(400f, 400f)); h.step(2 to Offset(600f, 400f))
        h.step(1 to Offset(300f, 300f), 2 to Offset(700f, 300f))
        assertEquals(listOf("zoom 2.0 500.0 400.0", "pan 0.0 -100.0"), port.calls)
    }

    @Test fun dedosQuietos_noLePidenNadaALaVista() {
        val port = FakePort(local); ed.port = port
        val h = Hand(ed)
        h.step(1 to Offset(300f, 300f)); h.step(2 to Offset(600f, 500f))
        repeat(50) { h.step(1 to Offset(300f, 300f), 2 to Offset(600f, 500f)) }
        h.step(1 to null); h.step(2 to null)
        assertTrue(port.calls.toString(), port.calls.isEmpty())
    }

    @Test fun sinMapa_loDeDebajoDeLosDedosSigueDebajo() {
        val h = Hand(ed)
        val f1 = Offset(300f, 500f); val f2 = Offset(500f, 600f)
        val w1 = local.world(f1.x, f1.y); val w2 = local.world(f2.x, f2.y)
        h.step(1 to f1); h.step(2 to f2)
        val c = (f1 + f2) / 2f
        fun at(t: Float, f: Offset) = c + Offset(150f, 90f) * t + (f - c) * (1 + 1.5f * t)
        for (i in 1..30) h.step(1 to at(i / 30f, f1), 2 to at(i / 30f, f2))
        assertNear("dedo 1", onScreen(ed.view, w1), at(1f, f1), 0.05f)
        assertNear("dedo 2", onScreen(ed.view, w2), at(1f, f2), 0.05f)
        h.step(1 to null, 2 to null)
        assertNear("al soltar no se corre", onScreen(ed.view, w1), at(1f, f1), 0.05f)
    }

    @Test fun dibujando_dosDedosNoPonenPuntos_aunqueUnoLlegueAntes() {
        ed.pick(Kind.LINE)
        val h = Hand(ed)
        h.step(1 to Offset(300f, 300f))
        for (i in 1..4) h.step(1 to Offset(300f + 5 * i, 300f)) // el primero se corre un poco antes que llegue el otro
        h.step(2 to Offset(600f, 500f))
        for (i in 1..10) h.step(1 to Offset(320f + 3 * i, 300f), 2 to Offset(600f - 3 * i, 500f))
        h.step(2 to null)
        for (i in 1..5) h.step(1 to Offset(350f + 20 * i, 300f)) // el que queda se mueve solo
        h.step(1 to null)
        assertTrue("sin puntos tocados", ed.draft.isEmpty())
        assertNull(ed.finger)
        assertEquals(2, ed.sk.els.size)
        assertFalse(ed.canUndo)
    }

    @Test fun dosDedosSobreUnElemento_noLoEscogen() {
        val h = Hand(ed)
        val p1 = Offset(ed.view.sx(P(10.0, 10.0)), ed.view.sy(P(10.0, 10.0)))
        h.step(1 to p1); h.step(2 to Offset(700f, 600f))
        h.step(1 to null, 2 to null)
        assertNull(ed.sel)
    }

    @Test fun dosDedosNoMuevenElPuntoQueSeArrastraba() {
        ed.sel = 1L
        val port = FakePort(local); ed.port = port
        val h = Hand(ed)
        val end = Offset(ed.view.sx(P(20.0, 0.0)), ed.view.sy(P(20.0, 0.0)))
        val before = ed.sk
        h.step(1 to end)
        for (i in 1..4) h.step(1 to end + Offset(0f, 10f * i))
        assertNotNull("se estaba arrastrando", ed.live)
        h.step(2 to Offset(200f, 600f))
        assertNull(ed.live)
        for (i in 1..5) h.step(1 to end + Offset(0f, 40f + 10 * i), 2 to Offset(200f, 600f - 10 * i))
        h.step(1 to null); h.step(2 to null)
        assertSame(before, ed.sk)
        assertFalse(ed.canUndo)
    }

    @Test fun alLevantarUnDedo_elOtroYaNoMueveLaVista() {
        val port = FakePort(local); ed.port = port
        val h = Hand(ed)
        h.step(1 to Offset(300f, 300f)); h.step(2 to Offset(600f, 500f))
        h.step(1 to Offset(320f, 310f), 2 to Offset(620f, 510f))
        val n = port.calls.size
        h.step(1 to null)
        for (i in 1..10) h.step(2 to Offset(620f + 15 * i, 510f))
        h.step(2 to null)
        assertEquals(n, port.calls.size)
    }

    @Test fun losDosALaVez_tampocoDibujan() {
        ed.pick(Kind.POINT)
        val port = FakePort(local); ed.port = port
        val h = Hand(ed)
        h.step(1 to Offset(300f, 300f), 2 to Offset(600f, 500f))
        h.step(1 to Offset(280f, 280f), 2 to Offset(620f, 520f))
        h.step(1 to null, 2 to null)
        assertNull(ed.ask); assertTrue(ed.draft.isEmpty()); assertEquals(2, ed.sk.els.size)
        assertTrue(port.calls.any { it.startsWith("zoom") })
    }

    @Test fun unDedo_sigueComoAntes() {
        val port = FakePort(local); ed.port = port
        val h = Hand(ed)
        h.step(1 to Offset(100f, 700f))
        for (i in 1..5) h.step(1 to Offset(100f + 12 * i, 700f - 6 * i))
        h.step(1 to null)
        assertEquals(60f, (port.v.tx - local.tx).toFloat(), 1e-3f); assertEquals(-30f, (port.v.ty - local.ty).toFloat(), 1e-3f)
        // Un toque escoge.
        val p1 = Offset(port.v.sx(P(10.0, 10.0)), port.v.sy(P(10.0, 10.0)))
        ed.view = port.v
        h.step(1 to p1); h.step(1 to null)
        assertEquals(2L, ed.sel)
    }
}
