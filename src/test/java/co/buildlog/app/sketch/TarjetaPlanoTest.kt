package co.buildlog.app.sketch

import androidx.compose.ui.unit.IntSize
import co.buildlog.app.sketch.dxfin.DxfReader
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.PlanLines
import co.buildlog.app.sketch.dxfin.PlanSink
import org.junit.Assert.*
import org.junit.Test

/**
 * La vista de la tarjeta de un plano recibido (0.23.0: «al salir, su tarjeta muestra lo que se veía»). Emulador 0.25.0: la tarjeta
 * de un DWG salía como un rectángulo oscuro vacío.
 */
class TarjetaPlanoTest {
    private fun g(vararg kv: Any): String = kv.toList().chunked(2).joinToString("") { (c, v) -> "$c\n$v\n" }

    /** Un plano recibido ya en Origen Nacional (Bogotá): dos líneas cerca de E 4.880.100, N 2.070.100. */
    private val dxf = g(0, "SECTION", 2, "ENTITIES",
        0, "LINE", 8, "VIAS", 10, 4_880_050.0, 20, 2_070_080.0, 11, 4_880_150.0, 21, 2_070_120.0,
        0, "LINE", 8, "VIAS", 10, 4_880_060.0, 20, 2_070_130.0, 11, 4_880_140.0, 21, 2_070_070.0,
        0, "ENDSEC", 0, "EOF")

    /** Una vista de mapa cualquiera (no la de «sin mapa»): la pone el mapa, no el editor. */
    private class MapLike : Port {
        override fun pan(dx: Float, dy: Float) {}
        override fun zoom(z: Float, fx: Float, fy: Float) {}
        override fun fit(b: Box?) {}
    }

    /** Cuenta los tramos que caen dentro de la tarjeta de 480 × 300. */
    private class Count : PlanSink {
        var inside = 0
        override fun lines(rgb: Int, lw: Int, pts: FloatArray, n: Int) {
            for (k in 0 until n / 4) {
                val x = pts[4 * k]; val y = pts[4 * k + 1]
                if (x in 0f..480f && y in 0f..300f) inside++
            }
        }
        override fun points(rgb: Int, pts: FloatArray, n: Int) {}
        override fun fill(rgb: Int, wipe: Boolean, xy: FloatArray, ring: IntArray, rings: Int) {}
    }

    /** Lo que se dibuja en la tarjeta con la vista [v] de una pantalla de [w] × [h] (la misma cuenta que `PlanCards.renderView`). */
    private fun card(pl: PlanLines, all: BooleanArray, v: View2D, w: Float, h: Float): Int {
        val z = maxOf(480f / w, 300f / h).toDouble()
        val t = v.zoomedAt(w / 2, h / 2, z, 240f, 150f)
        val c = Count()
        pl.draw(t, Fit.ID, 480f, 300f, all, c)
        return c.inside
    }

    /**
     * Al salir del editor, Compose suelta primero lo último que se compuso: el mapa, que deja la vista «sin mapa» (ajustada a lo
     * dibujado; sin nada dibujado, en 0, 0). Después el editor guardaba la tarjeta con esa vista: lejos del plano, vacía.
     */
    @Test fun alSalir_elMapaSeVaPrimero_yLaTarjetaVeLoQueSeVeia() {
        val d = DxfReader.read(dxf.byteInputStream())
        val pl = PlanLines.of(d)
        val all = BooleanArray(d.layers.size) { true }
        val ed = Ed(Sketch("t", "Plano recibido", geo = true, epsg = 9377)).apply { dp = 1f }
        ed.port = MapLike()
        ed.resize(IntSize(1080, 1900))
        // Lo que se veía en el editor: el plano en el centro, a 4 px por metro.
        ed.view = View2D.local(P(4_880_100.0, 2_070_100.0), 4.0, 1080, 1900)
        val w = ed.size.width.toFloat(); val h = ed.size.height.toFloat()
        assertTrue("con la vista del editor, el plano cae en la tarjeta", card(pl, all, ed.view, w, h) > 0)
        val before = ed.view
        // Lo que hace el mapa al irse (SketchMap, onDispose): la vista sin mapa queda lejos del plano.
        ed.mapGone()
        assertSame(ed.localPort, ed.port)
        assertEquals("sin mapa, nada del plano a la vista", 0, card(pl, all, ed.view, w, h))
        // Lo que lee después el editor para la tarjeta: lo que se veía.
        assertEquals(before, ed.seen)
        assertTrue("la tarjeta sale con el plano, no vacía", card(pl, all, ed.seen, w, h) > 0)
    }

    /** Si el editor sigue abierto sin mapa y se mueve la vista, «lo que se ve» es la vista de ahora, no la del mapa que se fue. */
    @Test fun sinMapa_alMoverLaVista_seVeLaDeAhora() {
        val ed = Ed(Sketch("t", "Plano recibido", geo = true, epsg = 9377)).apply { dp = 1f }
        ed.port = MapLike()
        ed.resize(IntSize(1080, 1900))
        ed.view = View2D.local(P(4_880_100.0, 2_070_100.0), 4.0, 1080, 1900)
        ed.mapGone()
        ed.port.pan(30f, 0f)
        assertEquals(ed.view, ed.seen)
        // Y con un mapa nuevo, la del mapa nuevo.
        ed.port = MapLike()
        ed.view = View2D.local(P(4_880_000.0, 2_070_000.0), 2.0, 1080, 1900)
        assertEquals(ed.view, ed.seen)
    }
}
