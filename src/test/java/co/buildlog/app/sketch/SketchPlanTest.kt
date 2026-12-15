package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.dxfin.PlanStore
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.hypot

/**
 * El plano recibido guardado junto al esquema (tarea 1.9): el campo «base» del JSON (v2, solo si hay plano), las anotaciones que
 * se mueven con el plano al reubicarlo, el cambio de sistema del esquema con plano, y la carpeta de planos.
 */
class SketchPlanTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun near(a: P, b: P, tol: Double) = assertTrue("esperaba $b y llegó $a", hypot(a.x - b.x, a.y - b.y) <= tol)

    private val base = PlanBase("k3j9x1", "Planta IDU.dxf", How.GUESS, 6247, Fit.ID, listOf(100_000.0, 110_000.0, 101_000.0, 111_000.0),
        mapOf("COTAS" to false, "TEXTO" to true), 0.6f)

    // ---------- JSON ----------

    @Test fun sinPlano_elJsonQuedaComoAntes() {
        val o = JSONObject(SketchJson.write(Sketch("a", "Sin plano")))
        assertFalse(o.has("base"))
        assertEquals(2, o.getInt("v"))
        assertNull(SketchJson.read(o.toString()).base)
    }

    @Test fun conPlano_idaYVuelta() {
        val f = Fit(P(10.0, 20.0), P(4_880_000.0, 2_067_000.0), 0.999, 0.0123)
        val s = Sketch("a", "Con plano", geo = true, epsg = 9377, base = base.copy(how = How.POINTS, epsg = 0, fit = f))
        val back = SketchJson.read(SketchJson.write(s))
        assertEquals(s.base, back.base)
        assertEquals(2, JSONObject(SketchJson.write(s)).getInt("v"))
    }

    @Test fun cartesianasDeBogota_quedanComoSistemaDelEsquema() {
        val s = Sketch("a", "Bogotá", geo = true, epsg = 6247, base = base)
        assertEquals(6247, SketchJson.read(SketchJson.write(s)).epsg)
    }

    @Test fun datosRaros_noDananNiSalenDeLaCarpeta() {
        fun read(b: String) = SketchJson.read("""{"v":2,"id":"x","title":"t","els":[],"base":$b}""").base
        assertNull(read("""{"file":"../../shared_prefs/x","name":"a.dxf"}"""))
        assertNull(read("""{"name":"a.dxf"}"""))
        val r = read("""{"file":"ok_1-2","name":"${"n".repeat(500)}","how":"marciano","epsg":32618,"fit":[1,2,3,"NaN",0,0],"alpha":7,"box":[1,2]}""")!!
        assertEquals(How.MANUAL, r.how)
        assertEquals(0, r.epsg)
        assertEquals(Fit.ID, r.fit)
        assertEquals(1f, r.alpha)
        assertNull(r.box)
        assertTrue(r.name.length <= 120)
    }

    @Test fun capas_visibles() {
        assertFalse(base.visible("COTAS", fileDefault = true))
        assertTrue(base.visible("TEXTO", fileDefault = false))
        assertTrue(base.visible("OTRA", fileDefault = true)); assertFalse(base.visible("OTRA", fileDefault = false))
    }

    // ---------- el editor ----------

    private fun ed(s: Sketch) = Ed(s).apply { dp = 1f; view = View2D.local(P(0.0, 0.0), 10.0, 1000, 800) }

    @Test fun reubicarElPlano_mueveLasAnotacionesConEl() {
        val a = El(1, Kind.POINT, listOf(P(100_500.0, 110_500.0)), "P1")
        val e = ed(Sketch("a", "M", geo = true, epsg = 6247, els = listOf(a), base = base))
        // El plano estaba en cartesianas de Bogotá; en realidad es local: se ubica con dos puntos (corrido 10 m al Este).
        val f = Fit(P(0.0, 0.0), P(10.0, 0.0), 1.0, 0.0)
        e.placePlan(How.POINTS, 0, f, 6247)
        near(e.sk.els.single().pts.single(), P(100_510.0, 110_500.0), 1e-9)
        assertEquals(How.POINTS, e.sk.base!!.how); assertEquals(0, e.sk.base!!.epsg)
        e.undo()
        near(e.sk.els.single().pts.single(), P(100_500.0, 110_500.0), 1e-9)
        assertEquals(How.GUESS, e.sk.base!!.how)
    }

    @Test fun reinterpretarElSistema_lasAnotacionesSiguenPegadasAlPlano() {
        // Se adivinó Origen Nacional y el usuario dice que es otro sistema: el plano y lo dibujado encima van juntos.
        val a = El(1, Kind.LINE, listOf(P(4_880_000.0, 2_067_000.0), P(4_880_010.0, 2_067_000.0)))
        val e = ed(Sketch("a", "M", geo = true, epsg = 9377, els = listOf(a), base = base.copy(epsg = 9377)))
        e.placePlan(How.MANUAL, 3116, Fit.ID, 3116)
        assertEquals(3116, e.sk.epsg)
        assertEquals(a.pts, e.sk.els.single().pts)
    }

    @Test fun cambiarElSistemaDelEsquema_elPlanoNoSeMueveDelMapa() {
        val q = P(4_880_100.0, 2_067_100.0) // un punto del plano, en Origen Nacional
        val e = ed(Sketch("a", "M", geo = true, epsg = 9377, base = base.copy(epsg = 9377, box = listOf(4_880_000.0, 2_067_000.0, 4_880_500.0, 2_067_400.0))))
        e.setCrs(3116)
        assertEquals(3116, e.sk.epsg)
        val want = Proj.convert(Proj.NATIONAL, Proj.byEpsg(3116), q.x, q.y).let { P(it[0], it[1]) }
        near(e.sk.base!!.fit.map(q), want, 0.01)
        assertEquals(9377, e.sk.base!!.epsg) // el sistema propio del plano no cambia
    }

    @Test fun ponerPlano_enUnEsquemaConCosasEnOtroSistema() {
        val a = El(1, Kind.POINT, listOf(P(4_880_061.559067, 2_067_458.018362)), "P1")
        val e = ed(Sketch("a", "M", geo = true, epsg = 9377, els = listOf(a)))
        e.attachPlan(base) // plano en cartesianas de Bogotá
        assertEquals(6247, e.sk.epsg)
        near(e.sk.els.single().pts.single(), P(99_538.254058, 101_490.501157), 0.001) // mismo sitio del mapa (PROJ 9)
        assertEquals(base, e.sk.base)
        assertTrue(e.sk.geo)
    }

    @Test fun planoLejos_seTraeAMiUbicacionSinMoverLoDibujado() {
        // Etapa 7: el plano abre en sus coordenadas (Bogotá) y quien lo abre está en Barranquilla: se trae su centro a donde está.
        val a = El(1, Kind.POINT, listOf(P(100_500.0, 110_500.0)), "P1")
        val e = ed(Sketch("a", "M", geo = true, epsg = 6247, els = listOf(a), base = base))
        val km = e.planKm(10.98, -74.79)!!
        assertTrue("lejos: $km km", km > 600)
        assertTrue(e.planKm(4.70, -74.05)!! < 40)
        val here = P(500_000.0, 1_400_000.0)
        e.bringPlan(here)
        val b = e.planBox()!!
        near(P((b.x0 + b.x1) / 2, (b.y0 + b.y1) / 2), here, 1e-6)
        assertEquals(1000.0, b.x1 - b.x0, 1e-6) // el mismo tamaño
        assertEquals(How.MANUAL, e.sk.base!!.how) // queda por afinar con dos puntos
        assertEquals(a, e.sk.els.single())
        e.undo()
        assertEquals(base, e.sk.base)
    }

    @Test fun quitarElMapa_elPlanoVaConElDibujo() {
        // Auditoría 2026-12-14 (hallazgo 8): el dibujo pasaba a metros locales y el plano se quedaba en sus coordenadas.
        val a = El(1, Kind.LINE, listOf(P(100_200.0, 110_300.0), P(100_260.0, 110_330.0)))
        val s = Sketch("a", "M", geo = true, epsg = 6247, els = listOf(a), base = base)
        val antes = PlanExport.prims(s).filterIsInstance<PLine>().single().pts
        val e = ed(s)
        e.toLocal()
        assertTrue(e.sk.els.single().pts.first().x < 1000) // metros locales
        // El DXF para devolver sobre el plano sale en el mismo sitio del plano.
        val despues = PlanExport.prims(e.sk).filterIsInstance<PLine>().single().pts
        antes.zip(despues).forEach { (x, y) -> near(y, x, 1e-6) }
        // Y el plano quedó debajo del dibujo.
        val b = e.planBox()!!
        assertTrue(b.x0 < 1000 && b.y0 < 1000)
    }

    @Test fun quitarPlano_yDeshacer() {
        val e = ed(Sketch("a", "M", geo = true, epsg = 6247, base = base))
        e.removePlan()
        assertNull(e.sk.base)
        e.undo()
        assertEquals(base, e.sk.base)
    }

    @Test fun tocarUnPunto_entregaElSitioYNoEscoge() {
        val a = El(1, Kind.POINT, listOf(P(0.0, 0.0)), "P1")
        val e = ed(Sketch("a", "M", els = listOf(a)))
        var got: P? = null
        e.picker = { got = it }
        e.pickText = "Toca un punto del plano"
        assertEquals("Toca un punto del plano", e.phrase())
        // Un toque justo sobre P1 (en el píxel 500, 400 está el 0,0).
        e.down(androidx.compose.ui.geometry.Offset(500f, 400f)); e.up()
        near(got!!, P(0.0, 0.0), 1e-9)
        assertNull(e.sel)
        e.picker = null
        e.down(androidx.compose.ui.geometry.Offset(500f, 400f)); e.up()
        assertEquals(1L, e.sel)
    }

    @Test fun cajaDelPlano_enElSistemaDelEsquema_yVerTodo() {
        // Plano local de 100 × 50 m girado 90° y llevado a Origen Nacional.
        val f = Fit(P(0.0, 0.0), P(4_880_000.0, 2_067_000.0), 0.0, 1.0)
        val e = ed(Sketch("a", "M", geo = true, epsg = 9377, base = base.copy(epsg = 0, fit = f, box = listOf(0.0, 0.0, 100.0, 50.0))))
        val b = e.planBox()!!
        assertEquals(4_879_950.0, b.x0, 1e-6); assertEquals(4_880_000.0, b.x1, 1e-6)
        assertEquals(2_067_000.0, b.y0, 1e-6); assertEquals(2_067_100.0, b.y1, 1e-6)
        // «Ver todo»: el plano y lo dibujado.
        e.commit(e.sk.copy(els = listOf(El(1, Kind.LINE, listOf(P(4_880_100.0, 2_067_050.0), P(4_880_200.0, 2_067_050.0))))))
        assertEquals(4_880_200.0, e.allBox()!!.x1, 1e-6)
        assertEquals(4_879_950.0, e.allBox()!!.x0, 1e-6)
        assertNull(ed(Sketch("b", "Sin plano")).planBox())
    }

    // ---------- carpeta de planos ----------

    @Test fun guardarCopiaSinCambiar_yLimpiarLoQueNadieUsa() {
        val dir = tmp.newFolder("planos")
        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        val id = PlanStore.save(dir, bytes.inputStream(), 1_000_000)
        assertTrue(PlanStore.validId(id))
        assertArrayEquals(bytes, PlanStore.file(dir, id)!!.readBytes())
        val other = PlanStore.save(dir, "0\nEOF\n".byteInputStream(), 1_000_000)
        // Recién guardado no se borra (puede ser de un esquema abierto que no se ha guardado); pasado un día, sí.
        PlanStore.clean(dir, setOf(id))
        assertTrue(PlanStore.file(dir, other)!!.exists())
        PlanStore.clean(dir, setOf(id), now = System.currentTimeMillis() + 2 * 86_400_000L)
        assertTrue(PlanStore.file(dir, id)!!.exists())
        assertFalse(PlanStore.file(dir, other)!!.exists())
        assertNull(PlanStore.file(dir, "../x"))
    }

    @Test fun guardar_muyGrande_noDejaNada() {
        val dir = tmp.newFolder("planos")
        val r = runCatching { PlanStore.save(dir, ByteArray(5000).inputStream(), 1000) }
        assertTrue(r.isFailure)
        assertEquals(0, dir.listFiles()!!.size)
    }
}
