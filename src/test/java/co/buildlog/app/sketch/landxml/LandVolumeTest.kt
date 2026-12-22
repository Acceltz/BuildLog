package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Volúmenes, y las secciones como las escribe Civil 3D (0.28.0). Con los ejemplos públicos de Autodesk si están en `local/`. */
class LandVolumeTest {
    private val e0 = 4_880_000.0; private val n0 = 2_070_000.0

    private fun grid(name: String, w: Double, h: Double, step: Double, x0: Double = e0, y0: Double = n0, z: (Double, Double) -> Double): LxSurface {
        val nx = (w / step).toInt(); val ny = (h / step).toInt()
        val xyz = DoubleArray(3 * (nx + 1) * (ny + 1)); val tri = IntArray(6 * nx * ny); var k = 0
        for (j in 0..ny) for (i in 0..nx) { val v = 3 * (j * (nx + 1) + i); val x = x0 + i * step; val y = y0 + j * step; xyz[v] = x; xyz[v + 1] = y; xyz[v + 2] = z(x - e0, y - n0) }
        for (j in 0 until ny) for (i in 0 until nx) { val a = j * (nx + 1) + i; for (q in intArrayOf(a, a + 1, a + nx + 2, a, a + nx + 2, a + nx + 1)) tri[k++] = q }
        return LxSurface(name, "", xyz, tri)
    }
    private fun box(x0: Double, y0: Double, x1: Double, y1: Double) = listOf(P(e0 + x0, n0 + y0), P(e0 + x1, n0 + y0), P(e0 + x1, n0 + y1), P(e0 + x0, n0 + y1))

    @Test fun entreSuperficies_planasEInclinadas() {
        val t = grid("Terreno", 100.0, 60.0, 7.5) { _, _ -> 2562.0 }
        val d = grid("Diseño", 100.0, 60.0, 4.0) { _, _ -> 2560.0 }
        val r = LandVolume.between(t, d)!!
        // La rejilla de 7,5 llega a 97,5 × 60; la de 4, a 100 × 60.
        assertEquals(97.5 * 60 * 2, r.cut, 1e-3); assertEquals(0.0, r.fill, 1e-9); assertEquals(5850.0, r.area, 1e-4); assertEquals(2.0, r.maxCut, 1e-9)
        // Al revés es relleno.
        assertEquals(11700.0, LandVolume.between(d, t)!!.fill, 1e-3)
        // Terreno inclinado que cruza el diseño en x = 50: dos cuñas de 50 × 5 / 2 × 60.
        val s = grid("Terreno", 100.0, 60.0, 10.0) { x, _ -> 2560 + (x - 50) * 0.1 }
        val w = LandVolume.between(s, d)!!
        assertEquals(7500.0, w.cut, 1e-3); assertEquals(7500.0, w.fill, 1e-3); assertEquals(3000.0, w.cutArea, 1e-4); assertEquals(0.0, w.net, 1e-3)
    }

    @Test fun dentroDeUnArea_yLoQueFalta() {
        val t = grid("Terreno", 100.0, 60.0, 7.0) { x, y -> 2562 + x * 0.01 - y * 0.02 }
        val d = grid("Diseño", 90.0, 60.0, 5.0) { _, _ -> 2560.0 }
        val r = LandVolume.between(t, d, box(10.0, 10.0, 30.0, 40.0))!!
        assertEquals(600 * (2 + 0.2 - 0.5), r.cut, 1e-3); assertEquals(600.0, r.asked!!, 1e-6); assertEquals(0.0, r.missing, 1e-4)
        // En el otro sentido, igual; con una esquina hacia adentro (una L), lo suyo.
        assertEquals(r.cut, LandVolume.between(t, d, box(10.0, 10.0, 30.0, 40.0).reversed())!!.cut, 1e-6)
        val l = listOf(P(e0 + 10, n0 + 10), P(e0 + 30, n0 + 10), P(e0 + 30, n0 + 20), P(e0 + 20, n0 + 20), P(e0 + 20, n0 + 40), P(e0 + 10, n0 + 40))
        assertEquals(400.0, LandVolume.between(t, d, l)!!.area, 1e-4)
        // Mitad por fuera del diseño (que llega a 90).
        assertEquals(200.0, LandVolume.between(t, d, box(80.0, 10.0, 97.0, 30.0))!!.area, 1e-4)
        assertEquals(140.0, LandVolume.between(t, d, box(80.0, 10.0, 97.0, 30.0))!!.missing, 1e-4)
        // Un moño no tiene un área clara.
        assertNull(LandVolume.between(t, d, listOf(P(e0, n0), P(e0 + 10, n0 + 10), P(e0 + 10, n0), P(e0, n0 + 10))))
        assertNull(LandVolume.between(t, d, listOf(P(e0, n0), P(e0 + 10, n0), P(e0 + 20, n0))))
    }

    @Test fun terrenoOndulado_igualQueSumarCuadritos() {
        val t = grid("Terreno", 120.0, 80.0, 3.7) { x, y -> 2560 + 2 * kotlin.math.sin(x / 9) + kotlin.math.cos(y / 7) }
        val d = grid("Diseño", 120.0, 80.0, 5.3, e0 + 3, n0 + 2) { x, y -> 2560 + 0.01 * x - 0.005 * y }
        val area = listOf(P(e0 + 12, n0 + 9), P(e0 + 90, n0 + 14), P(e0 + 70, n0 + 40), P(e0 + 95, n0 + 66), P(e0 + 20, n0 + 60))
        val r = LandVolume.between(t, d, area)!!
        var c = 0.0; var f = 0.0; val s = 0.1; var x = 0.0
        while (x < 100) { var y = 0.0; while (y < 70) { val p = P(e0 + x + s / 2, n0 + y + s / 2)
            if (co.buildlog.app.sketch.Geom.inside(p, area)) { val h = LandQuery.surfaceZ(t, p)!! - LandQuery.surfaceZ(d, p)!!; if (h > 0) c += h * s * s else f -= h * s * s }; y += s }; x += s }
        assertEquals(c, r.cut, c * 1e-3); assertEquals(f, r.fill, f * 1e-3)
        val g = LandVolume.grid(t, d, area, 80)!!
        assertEquals(r.net, g.h.filter { it.isFinite() }.sumOf { it.toDouble() } * g.cell * g.cell, abs(r.cut) * 0.03)
    }

    @Test fun areasDeUnaSeccion_conCruceEscalonYCorte() {
        fun l(vararg v: Double) = LandQuery.Line(DoubleArray(v.size / 2) { v[2 * it] }, DoubleArray(v.size / 2) { v[2 * it + 1] })
        val a = LandSections.areas(l(-10.0, 1.0, 10.0, -1.0), l(-10.0, 0.0, 10.0, 0.0))
        assertEquals(5.0, a.cut, 1e-9); assertEquals(5.0, a.fill, 1e-9); assertEquals(20.0, a.width, 1e-9)
        val b = LandSections.areas(l(-5.0, 2.0, 5.0, 2.0), l(-4.0, 0.0, 0.0, 0.0, 0.0, 1.0, 3.0, 1.0))
        assertEquals(4 * 2 + 3 * 1.0, b.cut, 1e-9); assertEquals(7.0, b.width, 1e-9)
        val c = LandSections.areas(l(-5.0, 2.0, 5.0, 2.0), l(-5.0, 0.0, -1.0, 0.0, 0.0, Double.NaN, 1.0, 0.0, 5.0, 0.0))
        assertEquals("donde el diseño se corta no se cuenta", 16.0, c.cut, 1e-9)
    }

    @Test fun areasMedias() {
        val r = LandVolume.sections(listOf(0.0 to LandSections.Areas(4.0, 0.0, 10.0), 20.0 to LandSections.Areas(6.0, 2.0, 10.0), 40.0 to null, 60.0 to LandSections.Areas(0.0, 2.0, 10.0)))
        assertEquals(listOf(0.0, 100.0, 0.0, 120.0), r.map { it.vCut }); assertEquals(listOf(0.0, 20.0, 0.0, 80.0), r.map { it.vFill })
        assertEquals(220.0, r.last().sumCut, 1e-9); assertNull(r[2].cut); assertFalse(r[1].far)
    }

    // ---------- las secciones de Civil 3D ----------

    private fun land(sections: String, grade: Boolean = true, app: String = "Autodesk Civil 3D") = LandXmlReader.read(("""<?xml version="1.0"?>
        <LandXML xmlns="http://www.landxml.org/schema/LandXML-1.2" version="1.2"><Units><Metric linearUnit="meter" areaUnit="squareMeter" volumeUnit="cubicMeter"/></Units>
        <Application name="$app"/><Alignments><Alignment name="Vía" length="100" staStart="0"><CoordGeom><Line><Start>$n0 $e0</Start><End>$n0 ${e0 + 100}</End></Line></CoordGeom>
        ${if (grade) """<Profile><ProfAlign name="R"><PVI>0 2560</PVI><PVI>100 2562</PVI></ProfAlign></Profile>""" else ""}
        <CrossSects>$sections</CrossSects></Alignment></Alignments></LandXML>""").byteInputStream(), DxfLimitsAll).alignments.single()
    private val DxfLimitsAll = co.buildlog.app.sketch.dxfin.DxfLimits()
    private fun sect(sta: Int, n: Int, z: Double) = """<CrossSect sta="$sta" name="$sta"><CrossSectSurf name="SLG-1 - SL-$n - Terreno viejo(1)"><PntList2D>-20 ${z + 2} 20 ${z + 2}</PntList2D></CrossSectSurf>
        <CrossSectSurf name="SLG-1 - SL-$n - Corredor - (1) Encima(3)"><PntList2D>-20 ${z + 2} -8 ${z + 2} -6 ${z - 0.12} 0 $z 6 ${z - 0.12} 8 ${z + 2} 20 ${z + 2}</PntList2D></CrossSectSurf>
        <CrossSectSurf name="SLG-1 - SL-$n - Otra(4)"><PntList2D>-20 0 0 0 20 0</PntList2D></CrossSectSurf>
        <CrossSectSurf name="SLG-1 - SL-$n - Material(5)"><PntList2D>-6 ${z - 1} 6 ${z - 1} 6 ${z + 2} -6 ${z + 2} -6 ${z - 1}</PntList2D></CrossSectSurf>
        ${listOf("left" to -1, "right" to 1).joinToString("") { (s, k) -> """<DesignCrossSectSurf name="Carpeta" side="$s" closedArea="true"><CrossSectPnt>0 0</CrossSectPnt><CrossSectPnt>${6 * k} -0.12</CrossSectPnt>
        <CrossSectPnt>${6 * k} -0.42</CrossSectPnt><CrossSectPnt>0 -0.3</CrossSectPnt><CrossSectPnt>0 0</CrossSectPnt></DesignCrossSectSurf><DesignCrossSectSurf name="Top"><CrossSectPnt>${6 * k} -0.12</CrossSectPnt><CrossSectPnt>${8 * k} 2</CrossSectPnt></DesignCrossSectSurf>""" }}</CrossSect>"""

    @Test fun seccionesDeCivil_piezasASuCotaYNombresLimpios() {
        val a = land(sect(0, 1, 2560.0) + sect(20, 2, 2560.4) + sect(40, 3, 2560.8))
        val s = a.sections[1]
        assertEquals(listOf("Terreno viejo", "Corredor - (1) Encima", LandSections.TOP, LandSections.LOW), s.surfs.filter { !it.part }.map { it.name })
        assertEquals("la del corredor no es terreno", listOf(false, true, true, true), s.surfs.filter { !it.part }.map { it.design })
        val q = LandQuery.section(a, 20.0, null)!!
        assertEquals(2562.4, q.ground!!.at(3.0)!!, 1e-9)
        assertEquals(2560.34, q.design!!.at(3.0)!!, 1e-9); assertEquals(2560.34, q.design!!.at(-3.0)!!, 1e-9); assertEquals(2561.34, q.design!!.at(7.0)!!, 1e-9)
        val low = LandQuery.fromFile(a, s, design = LandSections.LOW)
        assertEquals(2560.04, low.design!!.at(3.0)!!, 1e-9)
        // Entre el terreno y la línea de encima: 12 × 2,06 en la calzada y dos taludes de 2 × 2,12 / 2.
        assertEquals(12 * 2.06 + 2.12 * 2, LandSections.areas(q.ground!!, q.design!!).cut, 1e-6)
        val w = LandQuery.where(LandData(null, null, "", listOf(a), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()), a, P(e0 + 20, n0 - 3))!!
        assertEquals(2560.34, w.grade!!, 1e-6)
    }

    @Test fun sinRasante_noSeInventaLaCota() {
        val a = land(sect(0, 1, 2560.0) + sect(20, 2, 2560.4), grade = false)
        assertTrue(a.sections.all { s -> s.surfs.none { it.name in LandSections.EDGES } })
    }

    @Test fun disenoEnLineas_quedaComoVenia() {
        fun s(sta: Int) = """<CrossSect sta="$sta"><CrossSectSurf name="Terreno"><PntList2D>-10 2561 10 2562</PntList2D></CrossSectSurf>
            <DesignCrossSectSurf name="Banca" side="left"><CrossSectPnt>-5 2560.9</CrossSectPnt><CrossSectPnt>0 2561</CrossSectPnt></DesignCrossSectSurf>
            <DesignCrossSectSurf name="Banca" side="right"><CrossSectPnt>0 2561</CrossSectPnt><CrossSectPnt>5 2560.9</CrossSectPnt></DesignCrossSectSurf></CrossSect>"""
        val a = land(s(0) + s(20), app = "Otro")
        val b = a.sections[0].surfs.single { it.design }
        assertEquals("Banca", b.name); assertFalse(b.part); assertEquals(-5.0, b.off.first(), 0.0); assertEquals(5.0, b.off.last(), 0.0); assertEquals(2560.9, b.z.last(), 1e-9)
    }

    // ---------- lo que encontró la revisión de la 0.28.0 ----------

    private fun line(n: String, d: Boolean, vararg v: Double) = LxSectionSurf(n, d, DoubleArray(v.size / 2) { v[2 * it] }, DoubleArray(v.size / 2) { v[2 * it + 1] })
    private fun ras(z: Double) = LxProfile("R", true, doubleArrayOf(0.0, 100.0), doubleArrayOf(z, z), DoubleArray(2), DoubleArray(2))
    private fun clean(civil: Boolean, z: Double?, vararg s: LxSection) = LandSections.clean(s.toList(), listOfNotNull(z?.let { ras(it) }), civil).sections

    @Test fun seccionCortada_llegaHastaElBordeDeLaSuperficie() {
        fun strip(n: String, w: Double, z: Double) = LxSurface(n, "", listOf(-10.0 to -w, 110.0 to -w, 110.0 to w, -10.0 to w).flatMap { (x, y) -> listOf(e0 + x, n0 + y, z) }.toDoubleArray(), intArrayOf(0, 1, 2, 0, 2, 3))
        val a = LxAlignment("V", "", 0.0, listOf(P(e0, n0), P(e0 + 100, n0)), emptyList(), emptyList(), emptyList())
        val s = LandQuery.cut(a, 50.0, strip("T", 25.0, 2562.0), strip("D", 3.95, 2560.0))!!
        assertEquals(15.8, LandSections.areas(s.ground!!, s.design!!).cut, 1e-3)
    }

    @Test fun lineasDeOtrosProgramas_escalonesSeparadorYTerrenoDesordenado() {
        // Hacia la izquierda desde el eje, con un bordillo a plomo.
        val s = clean(false, 2560.0, LxSection(0.0, "", listOf(line("Banca", true, 0.0, 2560.0, -3.0, 2559.94, -3.0, 2560.09, -5.0, 2560.1),
            line("Terreno", false, 0.0, 2562.0, -5.0, 2561.0, -10.0, 2560.0, 5.0, 2563.0, 10.0, 2564.0)))).single()
        val q = LandQuery.fromFile(LxAlignment("V", "", 0.0, listOf(P(e0, n0), P(e0 + 100, n0)), emptyList(), emptyList(), listOf(s)), s)
        assertEquals(2559.95, q.design!!.at(-2.5)!!, 1e-9); assertEquals(2560.095, q.design!!.at(-4.0)!!, 1e-9)
        assertEquals("el terreno que va y vuelve sigue siendo una línea", 2561.5, q.ground!!.at(-2.5)!!, 1e-9)
        // Dos calzadas con separador: 28 m² y no 40.
        val d = clean(false, null, LxSection(0.0, "", listOf(line("Calzada", true, -10.0, 2560.0, -3.0, 2560.0), line("Calzada", true, 3.0, 2560.0, 10.0, 2560.0)))).single().surfs.single()
        assertEquals(28.0, LandSections.areas(LandQuery.Line(doubleArrayOf(-20.0, 20.0), doubleArrayOf(2562.0, 2562.0)), LandQuery.Line(d.off, d.z)).cut, 1e-9)
    }

    @Test fun elPuntoDelEjeEscritoUnaSolaVez_noParteElCarril() {
        val s = clean(false, null, LxSection(0.0, "", listOf(line("Base", true, -3.5, 2559.9, -5.0, 2559.8), line("Base", true, 0.0, 2560.0, 3.5, 2559.9, 5.0, 2559.8)))).single().surfs.single()
        assertEquals(2559.95, LandQuery.Line(s.off, s.z).at(-1.75)!!, 1e-9)
    }

    @Test fun cercaDelNivelDelMar() {
        // Otro programa, una línea sin nombre con cotas de verdad: no se le suma la rasante.
        val abs = LxSection(0.0, "", listOf(line("", true, -10.0, 0.8, -6.0, 0.8, -5.0, 1.9, 0.0, 2.0, 5.0, 1.9, 6.0, 0.8, 10.0, 0.8)))
        assertEquals(2.0, LandQuery.Line(clean(false, 2.0, abs).single().surfs[0].off, clean(false, 2.0, abs).single().surfs[0].z).at(0.0)!!, 1e-9)
        // Civil 3D con la rasante bajo cero: siempre se suma.
        val c = clean(true, -0.5, LxSection(0.0, "", listOf(line("", true, -5.0, -0.4, 0.0, 0.0, 5.0, -0.4)))).single().surfs[0]
        assertEquals(-0.5, LandQuery.Line(c.off, c.z).at(0.0)!!, 1e-9)
        // La superficie que no llega (todo en 0) se quita aunque el sitio esté a 2 m.
        val e = clean(true, 2.4, LxSection(0.0, "", listOf(line("EG", false, -20.0, 0.0, 20.0, 0.0), line("Corredor", false, -20.0, 2.4, 20.0, 2.4)))).single()
        assertEquals(listOf("Corredor"), e.surfs.map { it.name })
    }

    @Test fun mismoNombreEnTodoElEje_yElDeEncimaManda() {
        val box = line("Carpeta", true, -5.0, 0.0, 5.0, 0.0, 5.0, -0.6, -5.0, -0.6, -5.0, 0.0); val link = line("", true, -5.0, 0.0, 5.0, 0.0)
        val s = clean(true, 2560.0, LxSection(0.0, "", listOf(line("G - SL-1 - Explanada(1)", false, -5.0, 2559.4, 5.0, 2559.4), box)), LxSection(20.0, "", listOf(line("G - SL-2 - Explanada(2)", false, -5.0, 2560.0, 5.0, 2560.0), link)),
            LxSection(40.0, "", listOf(line("G - SL-3 - Explanada(3)", false, -5.0, 2559.4, 5.0, 2559.4), box)))
        assertTrue(s.all { q -> q.surfs.any { it.name == LandSections.LOW } && q.surfs.any { it.name == LandSections.TOP } })
        assertTrue(s[0].surfs.first().design); assertEquals(LandSections.TOP, LandQuery.topLine(s[0].surfs)!!.name)
        // Un tramo casi a plomo no alcanza para una línea, y no daña la lectura.
        assertTrue(clean(true, 2560.0, LxSection(0.0, "", listOf(line("Corredor", false, -5.0, 2560.0, 5.0, 2560.0), line("", true, 5.0, 0.0, 5.0005, 1.2)))).single().surfs.none { it.name in LandSections.EDGES })
    }

    @Test fun nombresYPerfiles() {
        assertTrue(LandQuery.isDesign("Finished Ground")); assertTrue(LandQuery.isDesign("Proposed Ground")); assertTrue(LandQuery.isGround("Existing Ground")); assertTrue(LandQuery.isGround("EG proposed"))
        assertTrue(LandQuery.isGround("Topografía proyecto vía 40")); assertFalse(LandQuery.isDesign("Topografía proyecto vía 40"))
        fun eje(profile: String) = LandXmlReader.read(("""<?xml version="1.0"?><LandXML xmlns="http://www.landxml.org/schema/LandXML-1.2" version="1.2"><Units><Metric linearUnit="meter" areaUnit="squareMeter" volumeUnit="cubicMeter"/></Units>
            <Alignments><Alignment name="V" length="100" staStart="0"><CoordGeom><Line><Start>$n0 $e0</Start><End>$n0 ${e0 + 100}</End></Line></CoordGeom><Profile>$profile</Profile></Alignment></Alignments></LandXML>""").byteInputStream(), DxfLimitsAll).alignments.single()
        fun al(n: String, z: Int) = """<ProfAlign name="$n"><PVI>0 $z</PVI><PVI>100 $z</PVI></ProfAlign>"""
        val civil = eje(al("EG - Surface (1)", 2562) + al("Layout (1)", 2560)); assertEquals("Layout (1)", civil.design()!!.name); assertEquals("EG - Surface (1)", civil.ground()!!.name)
        val rehab = eje(al("Mejoramiento vía existente", 2560) + """<ProfSurf name="TN"><PntList2D>0 2562 100 2562</PntList2D></ProfSurf>"""); assertEquals("Mejoramiento vía existente", rehab.design()!!.name)
    }

    @Test fun dondeSonIgualesNoEsCorte_yUnaFiguraQueSeTocaNoDaVolumen() {
        val t = grid("T", 100.0, 60.0, 10.0) { _, _ -> 2560.0 }; val d = grid("D", 100.0, 60.0, 10.0) { x, _ -> if (x > 85) 2561.0 else 2560.0 }
        val r = LandVolume.between(t, d)!!
        assertEquals(0.0, r.cutArea, 1e-6); assertEquals(4800.0, r.equal, 1e-3); assertEquals(6000.0, r.area, 1e-3)
        assertNull(LandVolume.ears(listOf(P(0.0, 0.0), P(10.0, 0.0), P(5.0, 5.0), P(0.0, 12.0), P(12.0, 12.0), P(5.0, 5.0))))
    }

    @Test fun laPielDelCorredor_noTapaElSeparador() {
        val r = co.buildlog.app.sketch.three.Corridor3.row(line("D", true, -12.0, 1.0, -4.0, 1.0, 0.0, Double.NaN, 4.0, 1.0, 12.0, 1.0))!!
        assertEquals(listOf(false, false, true, false), r.cut.toList())
    }

    // ---------- con los ejemplos públicos ----------

    private fun sample(n: String): LandData {
        val f = File("local/landxml-internet/landxml-org/$n.xml"); assumeTrue(f.isFile)
        return f.inputStream().buffered().use { LandXmlReader.read(it, DxfLimitsAll) }
    }

    @Test fun ejemploDeAutodesk_elVolumenDaLoMismoQueCivil3D() {
        val d = sample("GSG_features_surfaces_with_volumes")
        val v = d.volumes.single(); assertEquals("Eg", v.base); assertEquals("Fg", v.compare)
        val t0 = System.nanoTime()
        val r = LandVolume.between(d.surfaces.first { it.name == "Eg" }, d.surfaces.first { it.name == "Fg" })!!
        println("Volumen: corte ${r.cut} (Civil 3D ${v.cut}), relleno ${r.fill} (${v.fill}), área ${r.area}, ${(System.nanoTime() - t0) / 1_000_000} ms")
        // El archivo trae corte y relleno cambiados: Fg está casi todo ENCIMA de Eg (revisado aparte punto por punto), eso es relleno.
        assertEquals(v.cut, r.fill, 1e-3); assertEquals(v.fill, r.cut, 1e-3)
    }

    @Test fun ejemploDeAutodesk_lasPiezasDanLaSuperficieDelCorredor() {
        for (n in listOf("Corridor-6a", "GSG_features_corridors")) {
            val d = sample(n); val a = d.alignments.first { it.sections.isNotEmpty() }
            var bad = 0; var all = 0
            for (s in a.sections) {
                val top = s.surfs.firstOrNull { it.name == LandSections.TOP } ?: continue
                val seen = s.surfs.filter { it.design && !it.part && it.name !in LandSections.EDGES }.map { LandQuery.Line(it.off, it.z) }
                val l = LandQuery.Line(top.off, top.z)
                for (f in 1..9) { val o = l.off.first() + (l.off.last() - l.off.first()) * f / 10; val z = l.at(o) ?: continue; val q = seen.mapNotNull { it.at(o) }.ifEmpty { null } ?: continue
                    all++; if (q.minOf { abs(it - z) } > 0.05) bad++ }
            }
            println("$n: ${a.sections[a.sections.size / 2].surfs.filter { !it.part }.map { it.name + if (it.design) " (D)" else " (T)" }}; $bad de $all puntos lejos")
            assertTrue(all > 200); assertTrue(a.sections.none { s -> s.surfs.any { it.name == "EG" && it.design } }); assertTrue("$n $bad/$all", bad < all * 0.1)
        }
    }

    @Test fun ejemploDeAutodesk_elAreaDeCorteDelMaterial() {
        val a = sample("j45_perfil").alignments.single()
        var mine = 0.0; var civil = 0.0; var fm = 0.0; var fc = 0.0; var n = 0; val off = ArrayList<Triple<Double, Double, Double>>()
        for (s in a.sections) {
            val lines = s.surfs.filter { !it.part }
            val g = lines.firstOrNull { it.name == "Existing" } ?: continue; val d = lines.firstOrNull { it.name.endsWith("Datum") } ?: continue
            assertFalse(g.design); assertTrue(d.design)
            val m = s.surfs.filter { it.part && it.name.contains("Ground ") }
            if (m.isEmpty()) continue
            val lo = m.minOf { it.off.min() }; val hi = m.maxOf { it.off.max() }
            val c = m.filter { "Removed" in it.name }.sumOf { loops(it) }; civil += c; fc += m.filter { "Fill" in it.name }.sumOf { loops(it) }
            // Civil 3D solo cuenta el ancho del corredor; por fuera, la superficie muestreada no es de la vía.
            fun cutTo(l: LxSectionSurf) = LandQuery.Line(l.off, l.z).within(lo, hi)
            val r = LandSections.areas(cutTo(g), cutTo(d)); mine += r.cut; fm += r.fill; n++; off += Triple(s.sta, r.cut - c, c)
        }
        println("Áreas de corte en $n secciones: $mine m² (Civil 3D $civil); relleno $fm ($fc); a menos de 1 %: ${off.count { abs(it.second) <= 0.01 * it.third + 0.01 }}; peores ${off.sortedByDescending { abs(it.second) }.take(8)}")
        assertTrue(n > 400); assertEquals(civil, mine, 0.1); assertEquals(fc, fm, 0.1)
    }
    /** El área de las figuras cerradas que vienen una detrás de otra en la misma lista. */
    private fun loops(q: LxSectionSurf): Double {
        var sum = 0.0; var i = 0
        while (i < q.off.size) {
            val j = (i + 2 until q.off.size).firstOrNull { q.off[it] == q.off[i] && q.z[it] == q.z[i] } ?: break
            sum += abs((i until j).sumOf { k -> (q.off[k] - q.off[i]) * (q.z[k + 1] - q.z[i]) - (q.off[k + 1] - q.off[i]) * (q.z[k] - q.z[i]) }) / 2
            i = j + 1
        }
        return sum
    }

    @Test fun losEjemplosSeLeenSinDanarse() {
        val dir = File("local/landxml-internet"); assumeTrue(dir.isDirectory)
        for (f in dir.walkTopDown().filter { it.extension == "xml" }) {
            val t0 = System.nanoTime()
            val d = try { f.inputStream().buffered().use { LandXmlReader.read(it, DxfLimitsAll) } } catch (e: co.buildlog.app.sketch.dxfin.DxfError) { println("${f.name}: ${e.message}"); continue }
            val sc = co.buildlog.app.sketch.three.LandScene.build(d)
            println("${f.name}: ${(System.nanoTime() - t0) / 1_000_000} ms; " + d.alignments.filter { it.sections.isNotEmpty() }.map { a -> "${a.name}: ${a.sections.size} secc. " +
                a.sections.flatMap { s -> s.surfs.filter { !it.part }.map { it.name + if (it.design) "(D)" else "(T)" } }.groupingBy { it }.eachCount().entries.take(9) } + " superficies " +
                d.surfaces.indices.map { d.surfaces[it].name + "=" + LandQuery.role(d, it).label } + " 3D " + sc.layers.map { it.name } + " " + d.warnings.take(4))
        }
    }
}
