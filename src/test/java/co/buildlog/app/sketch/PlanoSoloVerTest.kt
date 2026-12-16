package co.buildlog.app.sketch

import androidx.compose.ui.geometry.Offset
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import org.junit.Assert.*
import org.junit.Test

/** 0.23: el plano en «solo ver» y en «editar», la cinta con «Obra» primero y lo de las barras que flotan. */
class PlanoSoloVerTest {
    private val fondo = PlanBase("abc123", "Planta vial.dwg", How.GUESS, 9377, Fit.ID, listOf(0.0, 0.0, 100.0, 100.0))
    private val linea = El(1, Kind.LINE, listOf(P(0.0, 0.0), P(10.0, 0.0)), "Bordillo")
    private fun emitido(s: Sketch) = PlanIssue.issue(s, Purpose.RECORD, "", "15/12/2026", 1)

    @Test fun comoAbreCadaPlano() {
        val nuevo = Sketch("n", "Nuevo")
        assertEquals(Mode.EDITAR, PlanMode.initial(nuevo, measure = false))
        // «Medida del plano» (desde «Agregar al informe»): siempre en «solo ver», con Medir abierto.
        assertEquals(Mode.VER, PlanMode.initial(nuevo, measure = true))
        // Recibido sin nada dibujado encima: «solo ver»; con algo dibujado, «editar».
        val recibido = Sketch("r", "Recibido", base = fondo)
        assertEquals(Mode.VER, PlanMode.initial(recibido, false))
        assertEquals(Mode.EDITAR, PlanMode.initial(recibido.copy(els = listOf(linea)), false))
        // Borrador: «editar»; emitido sin cambios: «solo ver»; emitido y cambiado después: borrador otra vez, «editar».
        val borrador = Sketch("b", "Borrador", els = listOf(linea))
        assertEquals(Mode.EDITAR, PlanMode.initial(borrador, false))
        val e = emitido(borrador)
        assertFalse(PlanIssue.isDraft(e))
        assertEquals(Mode.VER, PlanMode.initial(e, false))
        val cambiado = e.copy(els = e.els + linea.copy(id = 2, pts = listOf(P(0.0, 5.0), P(10.0, 5.0))))
        assertTrue(PlanIssue.isDraft(cambiado))
        assertEquals(Mode.EDITAR, PlanMode.initial(cambiado, false))
        assertEquals(Mode.VER, PlanMode.initial(cambiado, true))
        // Ocultar capas del fondo o bajarle la opacidad no lo vuelve borrador (11-errores-corregidos): sigue en «solo ver».
        val conFondo = emitido(Sketch("f", "Con fondo", base = fondo, els = listOf(linea)))
        assertEquals(Mode.VER, PlanMode.initial(conFondo.copy(base = fondo.copy(alpha = 0.3f, vis = mapOf("VIAS" to false))), false))
    }

    @Test fun laCintaEmpiezaPorObra() {
        assertEquals(listOf("Obra", "Dibujar", "Anotación", "Editar", "Medir", "Capa", "Marcación", "Color", "Herramienta", "Disposición",
            "Estilo visual"), Cat.entries.map { it.label })
        // Las constantes no cambian de nombre: la última sección usada se guarda por su nombre.
        assertEquals(Cat.BLOCKS, Cat.entries.first())
        assertEquals(setOf("ANNOTATE", "DRAW", "EDIT", "LAYER", "MEASURE", "DIMENSION", "COLOR", "TOOL", "LAYOUT", "STYLE", "BLOCKS"),
            Cat.entries.map { it.name }.toSet())
    }

    @Test fun laUltimaSeccionUsadaQuedaAbierta() {
        val vacio = Sketch("n", "Nuevo")
        val conAlgo = Sketch("b", "Borrador", els = listOf(linea))
        // Plano nuevo vacío: «Obra», aunque la última haya sido otra.
        assertEquals(Cat.BLOCKS, PlanMode.openCat(vacio, Cat.LAYER.name))
        assertEquals(Cat.LAYER, PlanMode.openCat(conAlgo, Cat.LAYER.name))
        assertEquals(Cat.MEASURE, PlanMode.openCat(Sketch("r", "Recibido", base = fondo), Cat.MEASURE.name))
        // Nunca abrió ninguna (o lo guardado ya no existe): «Obra».
        assertEquals(Cat.BLOCKS, PlanMode.openCat(conAlgo, null))
        assertEquals(Cat.BLOCKS, PlanMode.openCat(conAlgo, "BLOQUES_VIEJO"))
    }

    @Test fun elEstadoDebajoDelNombre() {
        assertEquals("Recibido · DWG 2018 · solo ver", PlanMode.viewState(Sketch("r", "R", base = fondo), "AC1032"))
        assertEquals("Recibido · DWG · solo ver", PlanMode.viewState(Sketch("r", "R", base = fondo), null))
        assertEquals("DXF 2013", PlanMode.fileKind("Planta.DXF", "AC1027"))
        assertEquals("DXF R12", PlanMode.fileKind("viejo.dxf", "AC1009"))
        assertEquals("Plano", PlanMode.fileKind("sin-extension", "raro"))
        // Revisión final de la 0.25.0: un LandXML (.xml o .zip, o leído como LandXML) dice «LandXML», como la tarjeta de Planos.
        assertEquals("Recibido · LandXML · solo ver", PlanMode.viewState(Sketch("x", "X", base = fondo.copy(name = "via-de-prueba.xml")), "LandXML"))
        assertEquals("Recibido · LandXML · solo ver", PlanMode.viewState(Sketch("x", "X", base = fondo.copy(name = "via-de-prueba.zip")), null))
        assertEquals("LandXML", PlanMode.fileKind("via-de-prueba.XML", null))
        assertEquals("LandXML", PlanMode.fileKind("sin-extension", "LandXML"))
        assertEquals(PlanCards.kind("via-de-prueba.zip"), PlanMode.fileKind("via-de-prueba.zip", "LandXML"))
        val e = emitido(Sketch("b", "B", els = listOf(linea)))
        assertEquals("Emitido Rev 1 · solo ver", PlanMode.viewState(e, null))
        assertEquals("Borrador · solo ver", PlanMode.viewState(Sketch("b", "B", els = listOf(linea)), null))
    }

    @Test fun coordenadasYEscalaAbajoALaIzquierda() {
        // 160 ppp: 1:500 es 12,6 px por metro.
        assertEquals(500L, PlanMode.scale(160 / (500 * 0.0254), 160.0))
        assertEquals(490L, PlanMode.scale(160 / (487 * 0.0254), 160.0))
        assertEquals(12_000L, PlanMode.scale(160 / (12_345 * 0.0254), 160.0))
        assertNull(PlanMode.scale(0.0, 160.0))
        assertNull(PlanMode.scale(Double.NaN, 160.0))
        assertEquals("E 4.880.372 · N 2.070.481 · 1:500", PlanMode.coordsLine(P(4_880_372.4, 2_070_480.6), true, 500))
        assertEquals("X 12,50 · Y 40,20 · 1:1.500", PlanMode.coordsLine(P(12.5, 40.2), false, 1500))
        assertEquals("E 1 · N 2", PlanMode.coordsLine(P(1.0, 2.0), true, null))
    }

    @Test fun tuYTuAbscisa() {
        assertEquals("Tú · K12+352", PlanMode.meLabel(12_352.4))
        assertNull(PlanMode.meLabel(null))
        val crs = Proj.NATIONAL
        val o = Proj.forward(crs, 4.60, -74.08).let { P(it[0], it[1]) }
        val eje = El(1, Kind.AXIS, listOf(o, o + P(1000.0, 0.0)), name = "Eje Calle 5", k0 = 12000.0)
        // Con eje propio: su abscisa y la distancia al eje (positiva a la izquierda).
        val propio = Sketch("p", "Propio", geo = true, epsg = crs.epsg, els = listOf(eje))
        val (k, off) = PlanMode.station(propio, o + P(352.0, -24.0), emptyList())!!
        assertEquals(12_352.0, k, 0.01); assertEquals(-24.0, off, 0.01)
        // Lejos del eje (más de 60 m) o fuera de él: nada.
        assertNull(PlanMode.station(propio, o + P(352.0, -80.0), emptyList()))
        assertNull(PlanMode.station(propio, o + P(1500.0, 0.0), emptyList()))
        // Sin eje propio, sobre el mapa: el del proyecto (un plano emitido del mismo proyecto).
        val delProyecto = Sketch("x", "Eje", geo = true, epsg = crs.epsg, els = listOf(eje), groupId = 7).let { s ->
            s.copy(issued = Issued(1, PlanIssue.key(s), 1L))
        }
        val ejes = ProjectAxis.axes(listOf(delProyecto), 7)
        val solo = Sketch("s", "Sin eje", geo = true, epsg = crs.epsg, groupId = 7)
        assertEquals(12_352.0, PlanMode.station(solo, o + P(352.0, 10.0), ejes)!!.first, 0.5)
        // Sin mapa (metros locales) no se usa el del proyecto.
        assertNull(PlanMode.station(solo.copy(geo = false), o + P(352.0, 10.0), ejes))
    }

    @Test fun dosToquesSalenDePantallaCompleta() {
        val t = PlanMode.DoubleTap(350)
        assertFalse(t.tap(1_000))
        assertTrue(t.tap(1_200))
        // El tercero empieza otra vez.
        assertFalse(t.tap(1_400))
        assertFalse(t.tap(2_000))
        assertTrue(t.tap(2_300))
    }

    // ---------- el editor en «solo ver» ----------
    private fun px(p: P) = Offset(500f + 10f * p.x.toFloat(), 400f - 10f * p.y.toFloat())

    private fun editor(): Ed = Ed(Sketch("v", "Ver", els = listOf(El(1, Kind.FOOTING, listOf(P(0.0, 0.0)), "Z-1", w = 1.5, len = 1.5)))).apply {
        dp = 1f
        view = View2D.local(P(0.0, 0.0), 10.0, 1000, 800)
        snap = false
    }

    @Test fun enSoloVerUnToqueNoEscogeNiArrastraLoDibujado() {
        val ed = editor()
        ed.viewOnly = true
        var toques = 0
        ed.tapped = { toques++ }
        ed.down(px(P(0.0, 0.0))); ed.up()
        assertNull(ed.sel)
        assertEquals(1, toques)
        // Aunque algo quedara escogido de «editar», arrastrar desde su círculo mueve la vista, no el elemento.
        ed.sel = 1L
        val antes = ed.sk
        val h = px(ed.moveHandle(ed.sk.els.first()))
        ed.down(h); ed.move(h + Offset(60f, 0f)); ed.up()
        assertSame(antes, ed.sk)
        // En «editar» el toque sí escoge (con la vista de antes: el arrastre la corrió).
        ed.view = View2D.local(P(0.0, 0.0), 10.0, 1000, 800)
        ed.viewOnly = false; ed.sel = null
        ed.down(px(P(0.0, 0.0))); ed.up()
        assertEquals(1L, ed.sel)
    }

    @Test fun enSoloVerMedirRecibeLosPuntos() {
        val ed = editor()
        ed.viewOnly = true
        var punto: P? = null
        var toques = 0
        ed.tapped = { toques++ }
        ed.picker = { punto = it }
        ed.down(px(P(5.0, 5.0))); ed.up()
        assertEquals(5.0, punto!!.x, 1e-6); assertEquals(5.0, punto!!.y, 1e-6)
        assertEquals(0, toques)
        assertNull(ed.sel)
    }
}
