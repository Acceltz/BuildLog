package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import co.buildlog.app.sketch.landxml.LandAxes
import co.buildlog.app.sketch.landxml.LandData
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
}
