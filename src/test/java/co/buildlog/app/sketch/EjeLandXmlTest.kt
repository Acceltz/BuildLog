package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.landxml.LandAxes
import co.buildlog.app.sketch.landxml.LandData
import co.buildlog.app.sketch.landxml.LandDrawing
import co.buildlog.app.sketch.landxml.LandQuery
import co.buildlog.app.sketch.landxml.LandXmlReader
import co.buildlog.app.sketch.landxml.LxAlignment
import co.buildlog.app.sketch.landxml.LxProfile
import co.buildlog.app.sketch.landxml.LxSurface
import co.buildlog.app.sketch.landxml.StaEq
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.25.0: los ejes de los planos LandXML como ejes del proyecto (con sus ecuaciones de abscisa), «Usar K…» y «Calcular con el GPS»
 * con ellos, la etiqueta «Tú · K0+338 · 3,2 m izq. · corte 1,20 m» y lo que dice la hoja «Dónde estás». Datos inventados en Bogotá
 * (Origen Nacional, E 4.880.000, N 2.070.000).
 */
class EjeLandXmlTest {
    private val crs = Proj.NATIONAL
    private val e0 = 4_880_000.0
    private val n0 = 2_070_000.0

    /** Un eje recto de 180 m hacia el Este por N0 + 50 que empieza en la abscisa interna 1000 (K1+000). */
    private fun lx(eqs: List<StaEq> = emptyList(), profiles: List<LxProfile> = emptyList()) =
        LxAlignment("Eje 1", "", 1000.0, listOf(P(e0 + 10, n0 + 50), P(e0 + 190, n0 + 50)), eqs, profiles, emptyList())

    private fun ll(e: Double, n: Double) = Proj.inverse(crs, e, n)

    private fun plano(id: String, gid: Long?, fit: Fit = Fit.ID, file: String = "via$id", geo: Boolean = true) =
        Sketch(id, "Vía de prueba $id", geo = geo, epsg = crs.epsg, groupId = gid, base = PlanBase(file, "via-de-prueba.xml", How.GEODATA, crs.epsg, fit))

    @Test fun ejeLandXml_conUbicacionDeIdentidad() {
        val a = LandAxes.of(plano("a", 7), listOf(lx())).single()
        assertEquals("Eje 1", a.name)
        assertEquals("Vía de prueba a", a.plan)
        assertEquals("viaa", a.file)
        assertEquals(1000.0, a.k0, 1e-9)
        assertEquals(1180.0, a.kEnd, 1e-9)
        assertEquals(P(e0 + 10, n0 + 50), a.pts.first())
        val p = ll(e0 + 100, n0 + 45)
        val st = ProjectAxis.station(listOf(a), p[0], p[1])!!
        assertEquals(1090.0, st.k, 1e-3)
        assertEquals(1090.0, st.internal, 1e-3)
        assertEquals(-5.0, st.off, 1e-3) // al sur yendo al Este: a la derecha (negativo en ProjectAxis)
        assertEquals("K1+090", st.label)
        assertEquals("costado derecho", st.side)
    }

    @Test fun ejeLandXml_conUnaUbicacionGirada_yOtraEscala() {
        // El plano se ubicó girado 30° y con escala 1,0005 (dos puntos): la abscisa es la del archivo, no la del dibujo escalado.
        val r = Math.toRadians(30.0); val k = 1.0005
        val fit = Fit(P(e0, n0), P(e0 + 300, n0 + 200), k * Math.cos(r), k * Math.sin(r))
        val a = LandAxes.of(plano("g", 7, fit), listOf(lx())).single()
        assertEquals(fit.map(P(e0 + 190, n0 + 50)).x, a.pts.last().x, 1e-6)
        val enArchivo = P(e0 + 100, n0 + 47) // 3 m a la derecha de la interna 1090
        val w = fit.map(enArchivo)
        val p = ll(w.x, w.y)
        val st = ProjectAxis.station(listOf(a), p[0], p[1])!!
        assertEquals(1090.0, st.k, 1e-3)
        assertEquals(-3.0, st.off, 1e-3)
        // El punto de una abscisa vuelve al mismo sitio.
        val q = ProjectAxis.pointAt(a, 1090.0)!!
        val esperado = fit.map(P(e0 + 100, n0 + 50))
        assertEquals(esperado.x, q.x, 1e-6); assertEquals(esperado.y, q.y, 1e-6)
        assertEquals(180.0, a.length, 1e-9) // el largo del archivo
    }

    @Test fun ecuacionDeAbscisa_kEsLaQueSeMuestra() {
        // En la interna 1050 la abscisa salta a 2050 (K1+050 → K2+050).
        val a = LandAxes.of(plano("e", 7), listOf(lx(listOf(StaEq(1050.0, 2050.0, 1050.0))))).single()
        assertEquals(1, a.eqs.size)
        assertEquals(2180.0, a.kEnd, 1e-9)
        val p = ll(e0 + 100, n0 + 50)
        val st = ProjectAxis.station(listOf(a), p[0], p[1])!!
        assertEquals(2090.0, st.k, 1e-3)
        assertEquals(1090.0, st.internal, 1e-3)
        assertEquals("K2+090", st.label)
        val antes = ll(e0 + 40, n0 + 50)
        assertEquals("K1+030", ProjectAxis.station(listOf(a), antes[0], antes[1])!!.label)
    }

    @Test fun puntoYBuscarConEcuaciones() {
        val a = LandAxes.of(plano("e", 7), listOf(lx(listOf(StaEq(1050.0, 2050.0, 1050.0))))).single()
        val q = ProjectAxis.pointAt(a, 2090.0)!!
        assertEquals(e0 + 100, q.x, 1e-6); assertEquals(n0 + 50, q.y, 1e-6)
        val r = ProjectAxis.pointAt(a, 1030.0)!!
        assertEquals(e0 + 40, r.x, 1e-6)
        assertNull(ProjectAxis.pointAt(a, 1500.0)) // K1+500 no existe: el salto
        assertNull(ProjectAxis.pointAt(a, 2181.0))
        assertSame(a, ProjectAxis.find(listOf(a), 2090.0))
        assertSame(a, ProjectAxis.find(listOf(a), 1020.0))
        assertNull(ProjectAxis.find(listOf(a), 1500.0))
        // Del punto de una abscisa al GPS y de vuelta.
        val ll = ProjectAxis.latLonAt(a, 2120.0)!!
        assertEquals("K2+120", ProjectAxis.station(listOf(a), ll[0], ll[1])!!.label)
        // Los rótulos: el comienzo, la de la ecuación (K2+050), las redondas y el final, todas como se muestran.
        assertEquals(listOf(1000.0, 2050.0, 2100.0, 2180.0), ProjectAxis.ticks(a, 100.0))
    }

    @Test fun dosEcuaciones_rotulosPuntoYAbscisa() {
        // En la interna 1050 salta a K2+050 y en la 1120 (K2+120) salta a K3+000: tres tramos, de 1000 a 1050, de 2050 a 2120 y de
        // 3000 a 3060.
        val a = LandAxes.of(plano("d", 7), listOf(lx(listOf(StaEq(1050.0, 2050.0, 1050.0), StaEq(1120.0, 3000.0, 2120.0))))).single()
        assertEquals(3060.0, a.kEnd, 1e-9)
        // El fin de un tramo no se rotula (es el mismo sitio que el comienzo del siguiente); el del último sí.
        assertEquals(listOf(1000.0, 2050.0, 3000.0, 3060.0), ProjectAxis.ticks(a, 100.0))
        assertEquals(listOf(1000.0, 1020.0, 1040.0, 2050.0, 2060.0, 2080.0, 2100.0, 3000.0, 3020.0, 3040.0, 3060.0), ProjectAxis.ticks(a, 20.0))
        // Cada rótulo cae donde dice.
        for (k in ProjectAxis.ticks(a, 20.0)) {
            val q = ProjectAxis.pointAt(a, k)!!
            val g = Proj.inverse(crs, q.x, q.y)
            assertEquals(k, ProjectAxis.station(listOf(a), g[0], g[1])!!.k, 1e-3)
        }
        assertEquals(e0 + 160, ProjectAxis.pointAt(a, 3030.0)!!.x, 1e-6) // interna 1150
        assertEquals(e0 + 120, ProjectAxis.pointAt(a, 2110.0)!!.x, 1e-6) // interna 1110
        assertNull(ProjectAxis.pointAt(a, 2500.0)) // entre K2+120 y K3+000 no hay eje
        val p = ll(e0 + 160, n0 + 50)
        assertEquals("K3+030", ProjectAxis.station(listOf(a), p[0], p[1])!!.label)
    }

    @Test fun ecuacionHaciaAtras_laAbscisaRepetidaSaleUnaVez() {
        // En la interna 1100 vuelve a K1+050: de K1+050 a K1+100 salen dos veces; la primera es la que vale.
        val a = LandAxes.of(plano("b", 7), listOf(lx(listOf(StaEq(1100.0, 1050.0, 1100.0))))).single()
        val q = ProjectAxis.pointAt(a, 1080.0)!!
        assertEquals(e0 + 90, q.x, 1e-6)
        val t = ProjectAxis.ticks(a, 50.0)
        assertEquals(t.size, t.toSet().size)
        assertEquals(1000.0, t.first(), 1e-9); assertEquals(1130.0, t.last(), 1e-9)
    }

    @Test fun unEsquemaSinEcuaciones_daLoMismoQueAntes() {
        val o = Proj.forward(crs, 4.60, -74.08).let { P(it[0], it[1]) }
        val el = El(1, Kind.AXIS, listOf(o, o + P(1000.0, 0.0)), name = "Eje Calle 5", k0 = 12000.0)
        val s = Sketch("x", "Plano x", geo = true, epsg = crs.epsg, els = listOf(el), groupId = 7).let { it.copy(issued = Issued(1, PlanIssue.key(it), 1L)) }
        val a = ProjectAxis.axes(listOf(s), 7).single()
        assertTrue(a.eqs.isEmpty()); assertNull(a.lx); assertNull(a.file); assertNull(a.fit)
        assertEquals(ProjectAxis.Axis("x", "Plano x", 1, "Eje Calle 5", 12000.0, listOf(o, o + P(1000.0, 0.0)), crs), a)
        assertEquals(13000.0, a.kEnd, 1e-9)
        assertEquals(listOf(12000.0, 12100.0, 12200.0, 12300.0, 12400.0, 12500.0, 12600.0, 12700.0, 12800.0, 12900.0, 13000.0), ProjectAxis.ticks(a))
        val p = ProjectAxis.latLonAt(a, 12340.0)!!
        val st = ProjectAxis.station(listOf(a), p[0], p[1])!!
        assertEquals(12340.0, st.k, 1e-3)
        assertEquals(st.k, st.internal, 0.0)
        assertNull(ProjectAxis.pointAt(a, 11999.0))
    }

    @Test fun usarKYCalcularConElGps_conEjesLandXml() {
        val axes = LandAxes.of(plano("a", 7), listOf(lx(listOf(StaEq(1050.0, 2050.0, 1050.0)))))
        val p = ll(e0 + 100, n0 + 46)
        assertEquals("K2+090 costado derecho", AbscisaGps.calc(axes, p[0], p[1]).text)
        assertEquals("K2+090 costado derecho", AbscisaGps.text(AbscisaGps.suggest(axes, p[0], p[1], "")!!))
        assertNull(AbscisaGps.suggest(axes, p[0], p[1], "k2+090  costado derecho"))
        val lejos = ll(e0 + 100, n0 + 200)
        assertEquals(AbscisaGps.FAR, AbscisaGps.calc(axes, lejos[0], lejos[1]).message)
    }

    @Test fun losPlanosLandXmlDelProyecto_soloLosQueVan() {
        val leidos = mutableListOf<String>()
        val list = listOf(
            plano("a", 7), // sirve
            plano("b", 8), // otro proyecto
            plano("c", 7).copy(deletedAt = 5L), // en la papelera
            plano("d", 7, geo = false), // metros locales
            plano("e", 7, file = "dxf"), // un DXF: el lector dice que no es LandXML
            plano("f", 7, file = "viaa"), // duplicado del «a»: mismo archivo y mismo sitio
            plano("g", 7, file = "roto"), // no se pudo leer
            Sketch("h", "Sin plano", geo = true, groupId = 7),
        )
        val got = LandAxes.collect(list, { it.groupId == 7L }) { b ->
            leidos += b.file
            when (b.file) { "dxf" -> null; "roto" -> throw IllegalStateException("dañado"); else -> listOf(lx()) }
        }
        assertEquals(listOf("a"), got.map { it.planId })
        assertEquals(listOf("viaa", "dxf", "roto"), leidos)
    }

    @Test fun unArchivoQueNoEsLandXml_seSaltaSinCerrarNada() {
        val f = File.createTempFile("plano", ".dxf")
        try {
            f.writeText("0\nSECTION\n2\nHEADER\n0\nENDSEC\n0\nEOF\n")
            assertNull(LandAxes.alignments(f))
            assertNull(LandAxes.alignments(f)) // de la caché
            f.writeBytes(ByteArray(10_000) { (it * 31).toByte() })
            assertNull(LandAxes.alignments(f))
        } finally { f.delete() }
        assertNull(LandAxes.alignments(File(f.parentFile, "no-existe-${System.nanoTime()}.dxf")))
    }

    @Test fun etiquetaTu_conYSinCorte() {
        assertEquals("Tú · K0+338 · 3,2 m izq. · corte 1,20 m", PlanMode.meLabel(338.4, 3.24, 1.204))
        assertEquals("Tú · K0+338 · 3,2 m der. · relleno 0,85 m", PlanMode.meLabel(337.6, -3.2, -0.851))
        assertEquals("Tú · K0+338 · 3,2 m izq.", PlanMode.meLabel(338.0, 3.2))
        assertEquals("Tú · K0+338 · en el eje · en rasante", PlanMode.meLabel(338.0, 0.04, 0.004))
        assertEquals("Tú · K12+352", PlanMode.meLabel(12_352.4))
        assertNull(PlanMode.meLabel(null, 3.0, 1.0))
        assertEquals("Tú · K0+338", PlanMode.meLabel(338.0, Double.NaN, Double.NaN))
    }

    // ---------- «Dónde estás» ----------

    private fun surface() = LxSurface("Terreno natural", "", doubleArrayOf(e0, n0, 2560.0, e0 + 200, n0, 2562.0, e0 + 200, n0 + 100, 2567.0, e0, n0 + 100, 2565.0),
        intArrayOf(0, 1, 2, 0, 2, 3))

    private val rasante = LxProfile("Rasante", true, doubleArrayOf(1000.0, 1180.0), doubleArrayOf(2561.0, 2561.0), DoubleArray(2), DoubleArray(2))
    private val terreno = LxProfile("Terreno natural", false, doubleArrayOf(1000.0, 1180.0), doubleArrayOf(2562.0, 2562.0), DoubleArray(2), DoubleArray(2))

    @Test fun dondeEstas_enElPlanoLandXmlAbierto() {
        val eje = lx(profiles = listOf(rasante))
        val d = LandData(9377, null, "", listOf(eje), listOf(surface()), emptyList(), emptyList(), emptyList(), emptyList())
        val s = plano("a", 7)
        val propios = LandAxes.of(s, d.alignments)
        // 3,2 m a la izquierda (norte) de la interna 1090: terreno 2.560 + 0,01·100 + 0,05·53,2 = 2.563,66; rasante 2.561.
        val w = MeWhere.of(s, P(e0 + 100, n0 + 53.2), propios, emptyList()) { d }!!
        assertEquals(1090.0, w.k, 1e-6)
        assertEquals(3.2, w.off, 1e-6)
        assertFalse(w.partial)
        assertEquals(2563.66, w.land!!.ground!!, 1e-6)
        assertEquals("Tú · K1+090 · 3,2 m izq. · corte 2,66 m", w.label)
        assertTrue(w.missing().isEmpty())
        assertEquals("Terreno natural", w.surface)
    }

    @Test fun dondeEstas_ejeDeOtroPlano_sinLeerSuArchivoAun() {
        val eje = lx(profiles = listOf(rasante, terreno))
        val otro = LandAxes.of(plano("o", 7), listOf(eje))
        val aqui = Sketch("s", "Esquema", geo = true, epsg = crs.epsg)
        // Sin los datos de su plano: solo lo del eje (rasante y perfil de terreno en el eje), y se sabe que falta leer.
        val w = MeWhere.of(aqui, P(e0 + 100, n0 + 47), emptyList(), otro) { null }!!
        assertTrue(w.partial)
        assertEquals("Vía de prueba o", w.plan)
        assertEquals(2562.0, w.land!!.ground!!, 1e-9)
        assertEquals("Tú · K1+090 · 3,0 m der. · corte 1,00 m", w.label)
        assertTrue(w.missing().isEmpty())
        // Ya leído su archivo (con la superficie): el terreno sale de ahí.
        val d = LandData(9377, null, "", listOf(eje), listOf(surface()), emptyList(), emptyList(), emptyList(), emptyList())
        val w2 = MeWhere.of(aqui, P(e0 + 100, n0 + 47), emptyList(), otro) { d }!!
        assertFalse(w2.partial)
        assertEquals(2560.0 + 1.0 + 0.05 * 47, w2.land!!.ground!!, 1e-6)
    }

    @Test fun dondeEstas_loQueFalta() {
        val s = plano("a", 7)
        val sinNada = LandAxes.of(s, listOf(lx()))
        val d = LandData(9377, null, "", listOf(lx()), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        val w = MeWhere.of(s, P(e0 + 100, n0 + 47), sinNada, emptyList()) { d }!!
        assertEquals("Tú · K1+090 · 3,0 m der.", w.label)
        assertEquals(listOf("El LandXML no trae rasante para este eje.", "El LandXML no trae terreno para este eje (ni superficie ni perfil de terreno)."),
            w.missing())
        // Un eje dibujado en el esquema: abscisa y desplazamiento, sin cotas.
        val propio = El(1, Kind.AXIS, listOf(P(e0, n0), P(e0 + 500, n0)), name = "Eje A", k0 = 0.0)
        val e = MeWhere.of(Sketch("p", "Esquema", geo = true, epsg = crs.epsg, els = listOf(propio)), P(e0 + 338, n0 + 3.2), emptyList(), emptyList()) { null }!!
        assertNull(e.on); assertNull(e.land)
        assertEquals("Tú · K0+338 · 3,2 m izq.", e.label)
        assertEquals(1, e.missing().size)
        // Lejos de todo: nada.
        assertNull(MeWhere.of(s, P(e0 + 100, n0 + 400), sinNada, emptyList()) { d })
    }

    @Test fun dondeEstas_fueraDeLaSuperficie() {
        val s = plano("a", 7)
        // 55 m al norte del eje (todavía a menos de 60 m): fuera de la superficie, que llega hasta N0 + 100.
        val p = P(e0 + 100, n0 + 105)
        val sinPerfil = lx(profiles = listOf(rasante))
        val d = LandData(9377, null, "", listOf(sinPerfil), listOf(surface()), emptyList(), emptyList(), emptyList(), emptyList())
        val w = MeWhere.of(s, p, LandAxes.of(s, d.alignments), emptyList()) { d }!!
        assertNull(w.land!!.ground)
        assertEquals("Terreno natural", w.surface)
        assertEquals(listOf("Estás fuera de la superficie «Terreno natural»."), w.missing())
        // Con un perfil de terreno que no llega a la K1+090.
        val corto = LxProfile("Terreno natural", false, doubleArrayOf(1000.0, 1050.0), doubleArrayOf(2562.0, 2562.0), DoubleArray(2), DoubleArray(2))
        val conPerfil = lx(profiles = listOf(rasante, corto))
        val d2 = LandData(9377, null, "", listOf(conPerfil), listOf(surface()), emptyList(), emptyList(), emptyList(), emptyList())
        val w2 = MeWhere.of(s, p, LandAxes.of(s, d2.alignments), emptyList()) { d2 }!!
        assertEquals(listOf("Estás fuera de la superficie «Terreno natural» y el perfil de terreno no llega a esta abscisa."), w2.missing())
        // Y si el perfil sí llega, el terreno sale del perfil en el eje y no falta nada.
        val d3 = LandData(9377, null, "", listOf(lx(profiles = listOf(rasante, terreno))), listOf(surface()), emptyList(), emptyList(), emptyList(), emptyList())
        val w3 = MeWhere.of(s, p, LandAxes.of(s, d3.alignments), emptyList()) { d3 }!!
        assertEquals(2562.0, w3.land!!.ground!!, 1e-9)
        assertTrue(w3.missing().isEmpty())
    }

    @Test fun losAvisosDeLaLecturaLleganALaHoja() {
        // Un plano cuya lista de ejes se cortó por los topes: el aviso va con sus ejes y llega a «Dónde estás».
        val aviso = "El archivo trae más ejes de los que se pueden mostrar: se leyeron los primeros."
        val s = plano("a", 7)
        val ejes = LandAxes.of(s, listOf(lx(profiles = listOf(rasante))), listOf(aviso))
        assertEquals(listOf(aviso), ejes.single().warnings)
        val aqui = Sketch("s", "Esquema", geo = true, epsg = crs.epsg)
        // Sin los datos completos: los avisos del eje.
        assertEquals(listOf(aviso), MeWhere.of(aqui, P(e0 + 100, n0 + 47), emptyList(), ejes) { null }!!.warnings)
        // Con los datos completos: los de esa lectura.
        val otro = "Una superficie venía dañada: se dejó por fuera."
        val d = LandData(9377, null, "", listOf(lx()), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), warnings = listOf(otro))
        assertEquals(listOf(otro), MeWhere.of(aqui, P(e0 + 100, n0 + 47), emptyList(), ejes) { d }!!.warnings)
        // Al juntar los planos del proyecto.
        val got = LandAxes.collect(listOf(s), { true }, { listOf(aviso) }) { listOf(lx()) }
        assertEquals(listOf(aviso), got.single().warnings)
        assertTrue(LandAxes.collect(listOf(s), { true }) { listOf(lx()) }.single().warnings.isEmpty())
        // Un eje del esquema no trae avisos.
        assertTrue(MeWhere.of(aqui.copy(els = listOf(El(1, Kind.AXIS, listOf(P(e0, n0), P(e0 + 500, n0)), name = "Eje A", k0 = 0.0))),
            P(e0 + 338, n0 + 3.2), emptyList(), emptyList()) { null }!!.warnings.isEmpty())
    }

    @Test fun toleranciaDelToque() {
        // 24 dp en metros del archivo: 24 · densidad / (píxeles por metro) / escala de la ubicación.
        assertEquals(4.8, tapTol(2f, 10.0, 1.0), 1e-9)
        assertEquals(2.4, tapTol(2f, 10.0, 2.0), 1e-9)
        assertEquals(1e6, tapTol(3f, 1e-9, 1.0), 0.0) // muy alejado: con tope
        for (bad in listOf(tapTol(2f, 0.0, 1.0), tapTol(2f, Double.NaN, 1.0), tapTol(2f, 10.0, 0.0), tapTol(2f, -10.0, 1.0),
            tapTol(Float.NaN, 10.0, 1.0))) assertEquals(1.0, bad, 0.0)
    }

    @Test fun losEjesDelPlanoAbiertoVanAntesQueLosDelProyecto() {
        val s = plano("a", 7)
        val propios = LandAxes.of(s, listOf(lx()))
        // Uno del proyecto más cerca, pero el del plano abierto (a menos de 60 m) es el que vale.
        val cerca = ProjectAxis.Axis("z", "Otro", 1, "Eje 9", 0.0, listOf(P(e0, n0 + 60), P(e0 + 500, n0 + 60)), crs)
        val (k, off) = PlanMode.station(s, P(e0 + 100, n0 + 58), listOf(cerca), propios)!!
        assertEquals(1090.0, k, 1e-6)
        assertEquals(8.0, off, 1e-6)
        assertNotNull(PlanMode.station(s, P(e0 + 100, n0 + 58), listOf(cerca)))
        assertEquals(100.0, PlanMode.station(s, P(e0 + 100, n0 + 58), listOf(cerca))!!.first, 1e-6)
    }

    // ---------- Revisión final de la 0.25.0 ----------

    @Test fun planoSinUbicar_noDaEjes_niSeLeeSuArchivo() {
        // Sin sistema y sin los dos puntos («Sin ubicar»): quedó donde estaba quien lo abrió, su abscisa no dice nada del sitio.
        val u = plano("u", 7).let { it.copy(base = it.base!!.copy(how = How.MANUAL, epsg = 0)) }
        assertFalse(LandAxes.located(u))
        assertTrue(LandAxes.of(u, listOf(lx())).isEmpty())
        val leidos = ArrayList<String>()
        assertTrue(LandAxes.collect(listOf(u), { true }) { b -> leidos += b.file; listOf(lx()) }.isEmpty())
        assertTrue(leidos.isEmpty())
        // Sin ejes no hay «Tú · K…» con ese plano.
        val p = P(e0 + 100, n0 + 45)
        assertNull(MeWhere.of(u.copy(els = emptyList()), p, LandAxes.of(u, listOf(lx())), emptyList()) { null })
        // Con el sistema escogido a mano, o ubicado con dos puntos, sí.
        val m = plano("m", 7).let { it.copy(base = it.base!!.copy(how = How.MANUAL)) }
        assertTrue(LandAxes.located(m)); assertEquals(1, LandAxes.of(m, listOf(lx())).size)
        val dos = plano("d", 7).let { it.copy(base = it.base!!.copy(how = How.POINTS)) }
        assertEquals(1, LandAxes.of(dos, listOf(lx())).size)
    }

    /**
     * Segunda revisión de la 0.25.0: «Dónde queda» de una medida sobre un plano «Sin ubicar» sí da la abscisa de su propio eje (el
     * punto medido y el eje pasan por la misma ubicación); solo lo del GPS y los ejes del proyecto se quedan sin ellos.
     */
    @Test fun planoSinUbicar_laMedidaSiDaLaAbscisaDeSuPropioEje() {
        val u = plano("u", 7).let { it.copy(base = it.base!!.copy(how = How.MANUAL, epsg = 0)) }
        val own = LandAxes.own(u, listOf(lx()))
        assertEquals(1, own.size)
        assertTrue(LandAxes.of(u, listOf(lx())).isEmpty())
        val st = PlanMode.station(u.copy(els = emptyList()), P(e0 + 100, n0 + 45), emptyList(), own)!!
        assertEquals(1090.0, st.first, 1e-3)
        assertEquals(-5.0, st.second, 1e-3)
        // En el editor: la medida usa planOwn; el GPS y los ejes del proyecto, planAxes (solo si está ubicado).
        val ed = File("src/main/java/co/buildlog/app/sketch/SketchEditor.kt").readText()
        assertTrue(ed.contains("planOwn = withContext(Dispatchers.Default)"))
        assertTrue(ed.contains("LandAxes.own(s, l.alignments, l.warnings)"))
        assertTrue(ed.contains("val planAxes = if (co.buildlog.app.sketch.landxml.LandAxes.located(ed.sk)) planOwn else emptyList()"))
        assertTrue(ed.contains("PlanMode.station(ed.sk, r.at, projAxes, planOwn), ed.sk.title)"))
        assertTrue(ed.contains("PlanMode.station(s, r.at, prj, pa)") && ed.contains("val pa = planOwn"))
        assertTrue(ed.contains("MeWhere.of(s, P(en[0], en[1]), pa, prj)") && ed.contains("val s = ed.sk; val pa = planAxes; val prj = projAxes"))
    }

    /** Segunda revisión de la 0.25.0: una medida nueva no muestra la abscisa de la anterior mientras se calcula la suya. */
    @Test fun editor_laAbscisaDeLaMedidaVaConSuMedida() {
        val ed = File("src/main/java/co/buildlog/app/sketch/SketchEditor.kt").readText()
        assertTrue(ed.contains("mFrontOf = r to withContext(Dispatchers.Default)"))
        assertTrue(ed.contains("val mFront = mFrontOf?.takeIf { it.first === mRes }?.second"))
        assertFalse(ed.contains("var mFront by"))
    }

    private val head = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<LandXML xmlns=\"http://www.landxml.org/schema/LandXML-1.2\" version=\"1.2\">\n" +
        "<Units><Metric linearUnit=\"meter\" areaUnit=\"squareMeter\" volumeUnit=\"cubicMeter\"/></Units>\n"
    private val eje = "<Alignments><Alignment name=\"Eje 1\" staStart=\"1000\"><CoordGeom><Line><Start>${n0 + 50} ${e0 + 10}</Start>" +
        "<End>${n0 + 50} ${e0 + 190}</End></Line></CoordGeom></Alignment></Alignments>\n"
    private val terrenoXml = "<Surfaces><Surface name=\"Terreno natural\"><Definition surfType=\"TIN\"><Pnts>" +
        "<P id=\"1\">$n0 $e0 2560</P><P id=\"2\">$n0 ${e0 + 200} 2562</P><P id=\"3\">${n0 + 100} ${e0 + 200} 2567</P><P id=\"4\">${n0 + 100} $e0 2565</P>" +
        "</Pnts><Faces><F>1 2 3</F><F>1 3 4</F></Faces></Definition></Surface></Surfaces>\n"

    private fun archivo(surface: Boolean = false): File {
        val f = File.createTempFile("via-de-prueba", ".xml")
        f.writeText(head + eje + (if (surface) terrenoXml else "") + "</LandXML>\n")
        return f
    }

    @Test fun ejesDelArchivo_loPasajeroNoSeRecuerda() {
        val f = archivo()
        val orig = LandXmlReader.newParser
        try {
            // Cortada a mitad (la segunda consulta ya es dentro del lector): nulo, y no se recuerda.
            var n = 0
            assertNull(LandAxes.alignments(f, cancelled = { ++n > 1 }))
            assertTrue(n > 1)
            // Sin memoria o con un error del disco: nulo esta vez.
            LandXmlReader.newParser = { throw OutOfMemoryError("prueba") }
            assertNull(LandAxes.alignments(f))
            LandXmlReader.newParser = { throw java.io.IOException("prueba") }
            assertNull(LandAxes.alignments(f))
            // La próxima vez se lee de verdad.
            LandXmlReader.newParser = orig
            assertEquals(1, LandAxes.alignments(f)!!.size)
        } finally { LandXmlReader.newParser = orig; f.delete() }
    }

    @Test fun ejesDelArchivo_dosPedidosALaVez_unaSolaLectura() {
        val f = archivo()
        val orig = LandXmlReader.newParser
        val lecturas = java.util.concurrent.atomic.AtomicInteger()
        try {
            LandXmlReader.newParser = { lecturas.incrementAndGet(); Thread.sleep(300); orig() }
            val got = arrayOfNulls<List<co.buildlog.app.sketch.landxml.LxAlignment>>(2)
            val hilos = (0..1).map { i -> Thread { got[i] = LandAxes.alignments(f) } }
            hilos.forEach { it.start() }; hilos.forEach { it.join() }
            assertEquals(1, lecturas.get())
            assertEquals(1, got[0]!!.size)
            assertSame(got[0], got[1])
        } finally { LandXmlReader.newParser = orig; f.delete() }
    }

    /** Segunda revisión de la 0.25.0: los candados por archivo se quitan cuando nadie lee (no queda uno por plano). */
    @Test fun ejesDelArchivo_losCandadosSeQuitan() {
        val fs = (1..5).map { archivo() }
        try {
            fs.forEach { assertEquals(1, LandAxes.alignments(it)!!.size) }
            assertNull(LandAxes.alignments(File(fs[0].path + ".no-existe")))
            assertEquals(0, LandAxes.gateCount)
        } finally { fs.forEach { it.delete() } }
    }

    /**
     * Segunda revisión de la 0.25.0: el que espera a que otro termine de leer el mismo archivo se puede cortar (no se queda
     * bloqueado hasta que el otro termine).
     */
    @Test(timeout = 20_000) fun ejesDelArchivo_elQueEsperaSePuedeCortar() {
        val f = archivo()
        val orig = LandXmlReader.newParser
        val leyendo = java.util.concurrent.CountDownLatch(1)
        val suelta = java.util.concurrent.CountDownLatch(1)
        try {
            LandXmlReader.newParser = { leyendo.countDown(); suelta.await(); orig() }
            var primero: List<co.buildlog.app.sketch.landxml.LxAlignment>? = null
            val t = Thread { primero = LandAxes.alignments(f) }
            t.start()
            assertTrue(leyendo.await(5, java.util.concurrent.TimeUnit.SECONDS))
            // El segundo espera; a los 150 ms lo cortan: devuelve nulo sin esperar a que el primero termine.
            val t0 = System.nanoTime()
            assertNull(LandAxes.alignments(f, cancelled = { System.nanoTime() - t0 > 150_000_000L }))
            assertTrue((System.nanoTime() - t0) / 1e9 < 2)
            assertTrue(t.isAlive)
            suelta.countDown(); t.join(5000)
            assertEquals(1, primero!!.size)
            assertEquals(0, LandAxes.gateCount)
        } finally { suelta.countDown(); LandXmlReader.newParser = orig; f.delete() }
    }

    @Test fun datosDeOtroPlano_conLoQueQuedaDelAbierto_aLoSumoUno_ySeSueltan() {
        val a = archivo(surface = true); val b = archivo(surface = true)
        try {
            LandAxes.forget()
            val lim = DxfLimits()
            val da = LandAxes.full("planoA", a, null, lim)
            assertEquals(1, da.surfaces.size)
            assertSame(da, LandAxes.fullCached("planoA"))
            // Otro plano: el anterior se suelta antes de leer (a lo sumo uno en memoria, también mientras se lee).
            var heldWhileReading: String? = "sin mirar"
            val db = LandAxes.full("planoB", b, null, lim, cancelled = { heldWhileReading = LandAxes.held; false })
            assertNull(heldWhileReading)
            assertNull(LandAxes.fullCached("planoA"))
            assertEquals("planoB", LandAxes.held)
            // Al salir del editor, nada.
            LandAxes.forget()
            assertNull(LandAxes.held)
            // Se lee con lo que queda después del plano abierto.
            val open = LandDrawing.build(db)
            val used = open.lines.vertices + open.points.count + 4 + 2 // sus líneas, sus puntos y su superficie (4 puntos, 2 triángulos)
            assertEquals(1000 - used, LandAxes.room(DxfLimits(maxVertices = 1000), open)!!.maxVertices)
            assertEquals(lim, LandAxes.room(lim, null))
            // Si ya no cabe nada, se dice, sin leer.
            val full = DxfLimits(maxVertices = used)
            assertNull(LandAxes.room(full, open))
            val e = try { LandAxes.full("planoA", a, open, full); null } catch (x: DxfError) { x.message }
            assertEquals(LandAxes.NO_ROOM, e)
            assertNull(LandAxes.held)
            // Abrir como plano el que «Dónde estás» tenía leído: esa copia se suelta y se usan los datos del plano abierto.
            LandAxes.full("planoB", b, null, lim)
            assertEquals("planoB", LandAxes.held)
            PlanCache.put("planoB", open)
            assertNull(LandAxes.held)
            assertSame(open.land, LandAxes.fullCached("planoB"))
        } finally { a.delete(); b.delete(); LandAxes.forget() }
    }

    @Test fun seccionCortadaDondeEstas_redondeadaComoLaAbscisa() {
        val a = lx()
        assertEquals("Sección en la K1+338", MeWhere.sectionTitle(LandQuery.Section(1338.47, "", false, null, null, null, "Terreno natural"), a))
        assertEquals("Sección en la K1+340,25", MeWhere.sectionTitle(LandQuery.Section(1340.25, "S-1", true, null, null, null, null), a))
    }

    /**
     * Lo de la pantalla del editor que no se puede correr en el PC (Compose), mirado en su código: los ejes del plano abierto y la
     * abscisa de la medida se calculan fuera del hilo de la pantalla; la lectura de los ejes del proyecto se corta al salir o al
     * volver a empezar; los datos de otro plano se leen con lo que queda del abierto y se sueltan al salir del editor.
     */
    @Test fun editor_loPesadoFueraDelHilo_yLoDeOtroPlanoSeSuelta() {
        val ed = File("src/main/java/co/buildlog/app/sketch/SketchEditor.kt").readText()
        assertFalse(ed.contains("val planAxes = remember("))
        assertTrue(ed.contains("planOwn = withContext(Dispatchers.Default)"))
        assertFalse(ed.contains("val mFront = remember("))
        assertTrue(ed.contains("mFrontOf = r to withContext(Dispatchers.Default)"))
        assertTrue(ed.contains("ProjectAxis.load(ctx, it, groups, skip = s0.base?.file, cancelled = { !isActive })"))
        assertTrue(ed.contains("DisposableEffect(Unit) { onDispose { co.buildlog.app.sketch.landxml.LandAxes.forget() } }"))
        assertTrue(ed.contains("LandAxes.full(ctx, f, open, edits) { !isActive }"))
        assertTrue(File("src/main/java/co/buildlog/app/sketch/AbscisaGps.kt").readText().contains("ProjectAxis.load(ctx, groupId, groups, cancelled = { !isActive })"))
    }
}
