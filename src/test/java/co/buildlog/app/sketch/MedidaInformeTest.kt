package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import co.buildlog.app.ReportE
import org.junit.Assert.*
import org.junit.Test

/** 0.23, Medir con «Al informe»: las medidas, «Dónde queda» y el texto que entra al informe con la imagen. */
class MedidaInformeTest {
    private val crs = Proj.NATIONAL
    private val views = setOf(crs.epsg.toString())
    // Un rectángulo de 20 × 28,57 m en coordenadas de millones (Origen Nacional, Bogotá).
    private val o = P(4_880_372.0, 2_070_452.0)
    private val lote = listOf(o, o + P(20.0, 0.0), o + P(20.0, 28.57), o + P(0.0, 28.57))

    @Test fun areaPerimetroYLados() {
        val r = Measure.result(MTool.AREA, lote, LenUnit.M, crs, true, views)!!
        assertEquals(listOf("Área" to "571,4 m²", "Perímetro" to "97,1 m", "Lados" to "4"), r.values)
        assertEquals("571,4 m²", r.big)
        // El centro del área (para «Dónde queda» y el GPS de la foto).
        assertEquals(o.x + 10.0, r.at.x, 1e-6); assertEquals(o.y + 14.285, r.at.y, 1e-6)
        // Con menos de tres esquinas no hay área.
        assertNull(Measure.result(MTool.AREA, lote.take(2), LenUnit.M, crs, true, views))
        // El mismo punto tocado dos veces no cuenta como otro lado.
        assertEquals("4", Measure.result(MTool.AREA, lote + lote.last(), LenUnit.M, crs, true, views)!!.values.last().second)
        // La figura se ve cerrada.
        assertEquals(lote + lote.first(), Measure.ghost(MTool.AREA, lote))
    }

    @Test fun distanciaAnguloYPunto() {
        val d = Measure.result(MTool.DIST, listOf(o, o + P(30.0, 40.0)), LenUnit.M, crs, true, views)!!
        assertEquals(listOf("Distancia" to "50,00 m", "Azimut" to "36,87°", "ΔE" to "30,00 m", "ΔN" to "40,00 m"), d.values)
        assertEquals(o + P(15.0, 20.0), d.at)
        // Un tercer toque empieza otra distancia.
        assertEquals(listOf(o), Measure.add(MTool.DIST, listOf(o, o + P(1.0, 1.0)), o))
        val a = Measure.result(MTool.ANGLE, listOf(o, o + P(10.0, 0.0), o + P(0.0, 10.0)), LenUnit.M, crs, true, views)!!
        assertEquals("90,00°", a.values.single().second)
        assertEquals(o, a.at)
        assertEquals(listOf(o + P(10.0, 0.0), o, o + P(0.0, 10.0)), Measure.ghost(MTool.ANGLE, listOf(o, o + P(10.0, 0.0), o + P(0.0, 10.0))))
        val p = Measure.result(MTool.POINT, listOf(o), LenUnit.M, crs, true, views)!!
        assertTrue(p.line.startsWith("Punto: "))
        assertEquals(o, p.at)
        // En centímetros, como el resto del plano.
        assertEquals("5000 cm", Measure.result(MTool.DIST, listOf(o, o + P(30.0, 40.0)), LenUnit.CM, crs, true, views)!!.values[0].second)
    }

    @Test fun dondeQueda() {
        assertEquals("Centro: E 4.880.382,10 · N 2.070.466,80 (Origen Nacional)", Measure.where(P(4_880_382.1, 2_070_466.8), crs, true, "Centro"))
        assertEquals("Mitad: X 12,50 · Y 3,00 (metros locales)", Measure.where(P(12.5, 3.0), crs, false, "Mitad"))
        assertEquals("Frente a K12+418, 24 m a la derecha del eje", Measure.front(12_418.3, -24.2))
        assertEquals("Frente a K12+418, 3,5 m a la izquierda del eje", Measure.front(12_418.0, 3.46))
        assertEquals("Sobre el eje, en K12+418", Measure.front(12_418.0, 0.4))
        assertEquals("K0+045", Measure.stationLabel(44.6))
    }

    @Test fun loQueEntraAlInforme() {
        val r = Measure.result(MTool.AREA, lote, LenUnit.M, crs, true, views)!!
        val s = Measure.shot("  Zona de acopio  ", MTool.AREA, r, crs, true, 12_418.3 to -24.2, "PL-018")
        assertEquals("Zona de acopio", s.title)
        assertEquals("K12+418", s.station)
        val lines = s.note.lines()
        assertEquals(4, lines.size)
        assertTrue(lines[0], lines[0].startsWith("Área 571,4 m² (0,0571 ha) · perímetro 97,1 m · 4 lados"))
        assertEquals(Measure.where(r.at, crs, true, "Centro"), lines[1])
        assertTrue(lines[1], lines[1].startsWith("Centro: E 4.880.382,00 · N 2.070.466,") && lines[1].endsWith(" (Origen Nacional)"))
        assertEquals("Frente a K12+418, 24 m a la derecha del eje", lines[2])
        assertEquals("Medido en el plano «PL-018»", lines[3])
        // Sin nombre: uno que diga qué es; sin eje: sin abscisa ni «Frente a».
        val sinNombre = Measure.shot("", MTool.AREA, r, crs, true, null, "PL-018")
        assertEquals("Área medida en «PL-018»", sinNombre.title)
        assertEquals("", sinNombre.station)
        assertEquals(3, sinNombre.note.lines().size)
        // «Copiar»: el nombre y todo lo de la nota.
        assertEquals("Zona de acopio\n" + s.note, Measure.copyText("Zona de acopio", s))
        assertEquals(sinNombre.note, Measure.copyText(" ", sinNombre))
        // Un nombre larguísimo se corta al límite del título.
        assertEquals(co.buildlog.app.Limits.ITEM_TITLE, Measure.shot("x".repeat(500), MTool.AREA, r, crs, true, null, "P").title.length)
    }

    @Test fun aQueInformeVa() {
        fun rep(id: Long, gid: Long, at: Long, closed: Boolean = false) =
            ReportE(id = id, groupId = gid, title = "I$id", createdAt = at, closedAt = if (closed) 1L else 0L)
        val all = listOf(rep(1, 7, 10), rep(2, 7, 30), rep(3, 8, 40), rep(4, 7, 50, closed = true))
        // Del proyecto del plano: sus informes abiertos, el más nuevo primero.
        assertEquals(listOf(2L, 1L), ToReport.candidates(all, 7).map { it.id })
        // Un plano sin proyecto: cualquier informe abierto.
        assertEquals(listOf(3L, 2L, 1L), ToReport.candidates(all, null).map { it.id })
        assertTrue(ToReport.candidates(all, 9).isEmpty())
    }

    // ---------- el panel Medir sobre el editor ----------
    private fun px(p: P) = Offset(500f + 10f * p.x.toFloat(), 400f - 10f * p.y.toFloat())

    @Test fun elPanelJuntaLosPuntosYOtroComandoLoCierra() {
        val ed = Ed(Sketch("m", "Medir")).apply {
            dp = 1f; view = View2D.local(P(0.0, 0.0), 10.0, 1000, 800); snap = false; osnap = false
        }
        val m = MeasureUi(ed, EdUi(ed))
        ed.viewOnly = true
        m.start(MTool.AREA)
        assertTrue(m.open)
        for (q in listOf(P(0.0, 0.0), P(20.0, 0.0), P(20.0, 10.0), P(0.0, 10.0))) { ed.down(px(q)); ed.up() }
        assertEquals(4, m.pts.size)
        assertEquals("200,0 m²", m.res!!.values[0].second)
        // La figura punteada se ve cerrada mientras se mide.
        assertEquals(5, ed.ghost.size)
        // «Deshacer» quita la última esquina.
        m.undo()
        assertEquals(3, m.pts.size)
        assertEquals("100,0 m²", m.res!!.values[0].second)
        // Cambiar de herramienta empieza de cero.
        m.start(MTool.DIST)
        assertTrue(m.pts.isEmpty()); assertNull(m.res)
        // Escoger una herramienta de dibujo cierra Medir (no queda esperando toques).
        ed.viewOnly = false
        ed.pick(Kind.LINE)
        assertFalse(m.open)
        assertNull(ed.picker)
        assertTrue(ed.ghost.isEmpty())
    }
}
