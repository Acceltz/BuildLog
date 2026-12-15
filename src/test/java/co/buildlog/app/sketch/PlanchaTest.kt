package co.buildlog.app.sketch

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Tarea 1.7: el plano en una hoja (marco, escala de la serie, rótulo con sus campos, convenciones, norte y cruces de coordenadas)
 * y los cortes de los elementos predefinidos. Deja muestras en build/tmp/esquema-muestra para mirarlas: SVG (se abre en el
 * navegador; mismas figuras y capas que dibuja el teléfono) y el DXF del plano.
 */
class PlanchaTest {
    private val o = P(4_879_500.0, 2_070_100.0)
    private val els = listOf(
        El(1, Kind.ROAD, listOf(P(0.0, 0.0), P(60.0, 0.0), P(100.0, 30.0)), "Calzada 1", w = 3.5, lanes = 2, berm = true, bw = 1.0, h = 1.0),
        El(2, Kind.AXIS, listOf(P(0.0, 0.0), P(60.0, 0.0), P(100.0, 30.0)), "Eje Calle 5", step = 20.0, k0 = 120.0, h = 1.0),
        El(3, Kind.WALK, listOf(P(0.0, 7.5), P(58.0, 7.5)), "Andén norte", w = 2.0, d = 0.1, h = 1.0),
        El(4, Kind.POINT, listOf(P(30.0, 11.0)), "P1", h = 0.5),
        El(5, Kind.FOOTING, listOf(P(20.0, -12.0)), "Zapata 1", w = 1.5, len = 1.5, d = 0.4, h = 0.6),
        El(6, Kind.FOOTING, listOf(P(30.0, -12.0)), "Zapata 2", w = 1.5, len = 1.5, d = 0.4, h = 0.6),
        El(7, Kind.COLUMN, listOf(P(20.0, -12.0)), "Columna 1", w = 0.3, len = 0.3, d = 3.0, h = 0.6),
        El(8, Kind.PIT, listOf(P(45.0, -10.0)), "Caja 1", w = 0.8, len = 0.8, d = 1.2, h = 0.6, ks = 165.0),
    )
    private val sk = Sketch("p", "Acceso Cra 9", "PROYECTO CRA 9", 0, 1_765_100_000_000, geo = true, epsg = 9377,
        els = els.map { it.moved(o) },
        plan = PlanInfo(entity = "Alcaldía de Prueba", contract = "123 de 2026", reviewer = "Ing. Revisor", notes = listOf("Medido con cinta.")))
    private val sheet = Marquilla.sheet(sk, "Ing. Ana Pérez", "13/12/2026", "Constructora Ejemplo S.A.S.", "Residente · Mat. 25202-12345")

    private fun texts(p: List<Prim>) = p.filterIsInstance<PText>().map { it.s }

    @Test fun escala_laMayorDeLaSerieQueDejeCaber() {
        // 180 × 196 mm de dibujo en carta (con 10 % de aire).
        assertEquals(200 to true, Plancha.scale(30.0, 20.0, 180.0, 196.0))
        assertEquals(500 to true, Plancha.scale(80.0, 30.0, 180.0, 196.0))
        assertEquals(1000 to true, Plancha.scale(100.0, 30.0, 180.0, 196.0))
        assertEquals(20 to true, Plancha.scale(1.0, 1.0, 180.0, 196.0))
        assertEquals(5000 to true, Plancha.scale(800.0, 100.0, 180.0, 196.0))
        // No cabe a 1:5000: escala redonda y aviso.
        assertEquals(10000 to false, Plancha.scale(1200.0, 100.0, 180.0, 196.0))
    }

    @Test fun renglones_parten_porPalabras() {
        assertEquals(listOf("Esquema de", "campo."), Plancha.wrap("Esquema de campo.", 1.0, 10 * 0.85 + 0.01))
        assertEquals(listOf("abcdefghij", "klm"), Plancha.wrap("abcdefghijklm", 1.0, 10 * 0.85 + 0.01))
        assertEquals(listOf(""), Plancha.wrap("", 1.0, 10.0))
        assertEquals("4.879.500", Plancha.coord(4_879_500.4))
    }

    @Test fun hoja_rodeaElDibujoSinMoverlo() {
        val draw = Shapes.all(sk)
        val plan = Marquilla.plan(sheet, Shapes.box(draw))
        val box = Shapes.box(draw)!!
        assertEquals(Paper.CARTA, plan.paper)
        assertTrue(plan.fits)
        // La hoja mide lo del papel a la escala; el dibujo cabe en su área; el plano no se sale de la hoja.
        assertEquals(279.4 * plan.scale / 1000, plan.frame.w, 1e-6)
        assertEquals(215.9 * plan.scale / 1000, plan.frame.h, 1e-6)
        assertTrue(box.x0 >= plan.area.x0 && box.x1 <= plan.area.x1 && box.y0 >= plan.area.y0 && box.y1 <= plan.area.y1)
        val all = Shapes.box(plan.prims)!!
        assertEquals(plan.frame, all)
        // El dibujo sale igual, primero, y luego la hoja.
        assertEquals(draw, Marquilla.withSheet(sk, sheet).take(draw.size))
    }

    @Test fun rotulo_conSusCampos() {
        val plan = Marquilla.plan(sheet, Shapes.box(Shapes.all(sk)))
        val t = texts(plan.prims)
        for (s in listOf("Alcaldía de Prueba", "Proyecto: PROYECTO CRA 9", "Contrato No. 123 de 2026", "Contratista: Constructora Ejemplo S.A.S.",
            "Acceso Cra 9", "REGISTRO DE OBRA", "Plano No. — · Rev 1 · Plancha 1 de 1", "Fecha: 13/12/2026",
            "Escala 1:${plan.scale} (imprimir al 100 % en carta)", "Escala gráfica:", "Elaborado por: Ing. Ana Pérez",
            "Residente · Mat. 25202-12345", "Revisado por: Ing. Revisor", "Aprobado por:", "Rev", "Primera emisión", "Notas:",
            "Medido con cinta.", "N", "Convenciones", "Medidas")) assertTrue(s, s in t)
        assertTrue(t.joinToString(" ").contains(Plancha.NOTE))
        assertTrue(t.joinToString(" ").contains("Localización: K0+120 a K0+230"))
        assertTrue(t.joinToString(" ").contains("Coordenadas: MAGNA-SIRGAS 2018 / Origen-Nacional (EPSG:9377), en metros"))
        // Cruces de coordenadas con Este y Norte (múltiplos del paso).
        assertTrue(t.any { it.startsWith("E 4.879.") })
        assertTrue(t.any { it.startsWith("N 2.070.") })
        assertTrue(plan.prims.any { it.layer == Layers.GRILLA })
        // Convenciones: las capas del dibujo.
        assertTrue(t.containsAll(listOf("Borde de calzada", "Andén", "Zapata", "Columna", "Caja o pozo", "Punto")))
    }

    @Test fun rotulo_datosDelPlano() {
        val p = sk.plan.copy(number = "AP-003", purpose = Purpose.EXECUTION.key, paper = Paper.OFICIO.key,
            revs = listOf(Rev(1, "01/12/2026", "Primera emisión"), Rev(2, "13/12/2026", "Se agregan las cajas")))
        val plan = Marquilla.plan(Marquilla.sheet(sk.copy(plan = p), "Ing. Ana Pérez", "13/12/2026"), Shapes.box(Shapes.all(sk)))
        val t = texts(plan.prims)
        assertEquals(Paper.OFICIO, plan.paper)
        assertEquals(330.0 * plan.scale / 1000, plan.frame.w, 1e-6)
        assertTrue("PARA EJECUCIÓN" in t)
        assertTrue("Plano No. AP-003 · Rev 2 · Plancha 1 de 1" in t)
        assertTrue("Se agregan las cajas" in t)
        assertTrue(t.any { it.startsWith("Escala 1:") && it.endsWith("en oficio)") })
    }

    @Test fun datosDelProyecto_yRevisiones() {
        val prev = PlanInfo(entity = "IDU", contract = "IDU-123-2026", contractor = "Otra", location = "Bogotá", number = "AP-002")
        val p = PlanInfo(contract = "Propio").withProject(prev)
        assertEquals(listOf("IDU", "Propio", "Otra", "Bogotá", ""), listOf(p.entity, p.contract, p.contractor, p.location, p.number))
        assertSame(p, p.withProject(null))
    }

    @Test fun local_sinNorteNiCoordenadas() {
        val local = sk.copy(geo = false, els = els)
        val plan = Marquilla.plan(Marquilla.sheet(local, "", "13/12/2026"), Shapes.box(Shapes.all(local)))
        val t = texts(plan.prims)
        assertFalse("N" in t)
        assertTrue(t.none { it.startsWith("E ") || it.startsWith("N ") })
        assertTrue("Coordenadas: Coordenadas locales (metros)" in t)
        // Vacío también sale (con escala 1:20).
        val empty = Marquilla.plan(Marquilla.sheet(Sketch("v", "Vacío"), "", "13/12/2026"), null)
        assertEquals(200, empty.scale)
    }

    @Test fun noCabe_avisa() {
        val big = Sketch("g", "Grande", els = listOf(El(1, Kind.LINE, listOf(P(0.0, 0.0), P(3000.0, 0.0)))))
        val plan = Marquilla.plan(Marquilla.sheet(big, "", "13/12/2026"), Shapes.box(Shapes.all(big)))
        assertFalse(plan.fits)
        assertEquals(20000, plan.scale)
        assertTrue(texts(plan.prims).any { it.contains("no cabe a 1:5000 en carta") })
    }

    @Test fun cortes_igualesJuntosYSinAltoNoHay() {
        val cuts = Cortes.of(sk)
        assertEquals(listOf(Kind.ROAD, Kind.WALK, Kind.FOOTING, Kind.COLUMN, Kind.PIT), cuts.map { it.kind })
        assertEquals("Corte: Zapata 1, Zapata 2", cuts[2].title)
        assertEquals(9.0, cuts[0].w, 1e-9)
        // Sin espesor no hay corte del andén; tres iguales: «y 1 más».
        val s2 = sk.copy(els = sk.els.map { if (it.kind == Kind.WALK) it.copy(d = 0.0) else it } +
            El(9, Kind.FOOTING, listOf(o), "Zapata 3", w = 1.5, len = 1.5, d = 0.4))
        val c2 = Cortes.of(s2)
        assertFalse(c2.any { it.kind == Kind.WALK })
        assertEquals("Corte: Zapata 1, Zapata 2 y 1 más", c2.first { it.kind == Kind.FOOTING }.title)
    }

    @Test fun cortes_conSusCotasYEscala() {
        val col = Cortes.of(sk).first { it.kind == Kind.COLUMN }
        // 3 m de alto en una casilla de ~ 50 × 30 mm: a 1:200 (15 mm) no; a 1:100 sí (30 mm).
        assertEquals(100, Cortes.scale(col, 50.0, 30.0))
        val (fig, n) = Cortes.draw(col, 0.0, 0.0, 60.0, 40.0, 1.5)
        assertTrue(n >= 100)
        val t = texts(fig)
        assertTrue("0,30" in t); assertTrue("3,00" in t)
        val road = Cortes.draw(Cortes.of(sk).first { it.kind == Kind.ROAD }, 0.0, 0.0, 60.0, 40.0, 1.5).first
        // Berma, dos carriles, berma y el total.
        assertEquals(listOf("1,00", "3,50", "3,50", "1,00", "9,00"), texts(road).filter { it != "Eje" })
        val pit = Cortes.draw(Cortes.of(sk).first { it.kind == Kind.PIT }, 0.0, 0.0, 60.0, 40.0, 1.5).first
        assertTrue(texts(pit).containsAll(listOf("Terreno", "0,80", "1,20")))
        // En el plano: casillas con título y escala, en sus capas.
        val plan = Marquilla.plan(sheet, Shapes.box(Shapes.all(sk)))
        val tt = texts(plan.prims)
        assertTrue(tt.any { it.startsWith("Corte: Calzada 1") })
        assertTrue(tt.any { it.startsWith("Escala 1:") && !it.contains("imprimir") })
        // Cinco cortes en carta: caben tres casillas; la última dice cuántos faltan.
        assertTrue(tt.any { it.startsWith("y 3 cortes más") })
        assertTrue(plan.prims.any { it.layer == Layers.CORTE })
        val pliego = Marquilla.plan(Marquilla.sheet(sk.copy(plan = sk.plan.copy(paper = Paper.PLIEGO.key)), "", "13/12/2026"), Shapes.box(Shapes.all(sk)))
        assertTrue(texts(pliego.prims).none { it.startsWith("y ") && it.contains("cortes más") })
    }

    @Test fun dxf_conElPlano() {
        val bytes = Dxf2013.bytes(Marquilla.withSheet(sk, sheet), Dxf2013.Geo(sk.crs))
        val s = String(bytes, Charsets.UTF_8)
        for (l in listOf("CORTE", "GRILLA", "MARQUILLA", "ZAPATA")) assertTrue(l, s.contains("\n$l\r"))
        assertTrue(s.contains("REGISTRO DE OBRA"))
    }

    /** Etapa 3.5 (NTC-ISO 5457): el marco va de 0,7 mm; el borde de la hoja y las rayas del rótulo siguen delgados. */
    @Test fun marco_de07mm_loDemasDelgado() {
        for (paper in listOf(Paper.CARTA, Paper.PLIEGO)) {
            val plan = Marquilla.plan(Marquilla.sheet(sk.copy(plan = sk.plan.copy(paper = paper.key)), "", "13/12/2026"), Shapes.box(Shapes.all(sk)))
            val k = plan.scale / 1000.0
            val gruesas = plan.prims.filterIsInstance<PLine>().filter { it.weight > 0 }
            assertEquals(1, gruesas.size)
            val m = gruesas[0]
            assertEquals(0.7, m.weight, 1e-9)
            assertTrue(m.closed)
            // Es el marco: 20 mm a la izquierda y 10 en los demás lados de la hoja.
            assertEquals(plan.frame.x0 + 20 * k, m.pts.minOf { it.x }, 1e-6)
            assertEquals(plan.frame.x1 - 10 * k, m.pts.maxOf { it.x }, 1e-6)
            assertEquals(plan.frame.y0 + 10 * k, m.pts.minOf { it.y }, 1e-6)
            assertEquals(plan.frame.y1 - 10 * k, m.pts.maxOf { it.y }, 1e-6)
        }
    }

    /** El marco grueso también en el DXF 2013 (grosor 0,70 mm en la entidad); el R12 no tiene grosores. */
    @Test fun marco_enElDxf() {
        val prims = Marquilla.withSheet(sk, sheet)
        val s = String(Dxf2013.bytes(prims, Dxf2013.Geo(sk.crs)), Charsets.UTF_8)
        assertEquals(1, Regex("\r\n370\r\n {4}70\r\n").findAll(s).count())
        assertTrue(s.contains("LWPOLYLINE\r\n") && s.contains("  8\r\nMARQUILLA\r\n370\r\n    70\r\n100\r\nAcDbPolyline\r\n"))
        assertFalse(String(Dxf.bytes(prims), charset("windows-1252")).contains("\r\n370\r\n"))
    }

    /** En el PDF: el marco a 0,7 mm del papel (en puntos); lo demás con los grosores de siempre. */
    @Test fun marco_enElPdf() {
        val ptmm = 72 / 25.4f
        val sq = listOf(P(0.0, 0.0), P(1.0, 0.0), P(1.0, 1.0))
        assertEquals(0.7f * ptmm, PlanImage.lineWidth(PLine(Layers.MARQUILLA, sq, true, weight = 0.7), ptmm), 1e-4f)
        assertEquals(0.4f, PlanImage.lineWidth(PLine(Layers.MARQUILLA, sq), ptmm), 0f)
        assertEquals(0.7f, PlanImage.lineWidth(PLine(Layers.ANDEN, sq), ptmm), 0f)
        assertEquals(0.7f, PlanImage.lineWidth(PLine(Layers.CALZADA_BORDE, sq), ptmm), 0f)
        assertEquals(0.5f, PlanImage.lineWidth(PLine(Layers.LINEA, sq), ptmm), 0f)
    }

    /** La letra chica del rótulo (cargo, revisiones y notas) mide 1,8 mm en el papel (ISO 3098 / NTC 1782), en toda hoja. */
    @Test fun rotulo_letraChica_de18mm() {
        val p = sk.plan.copy(revs = listOf(Rev(1, "01/12/2026", "Primera emisión")))
        for (paper in Paper.entries) {
            val plan = Marquilla.plan(Marquilla.sheet(sk.copy(plan = p.copy(paper = paper.key)), "Ing. Ana Pérez", "13/12/2026", "", "Residente · Mat. 25202-12345"),
                Shapes.box(Shapes.all(sk)))
            val k = plan.scale / 1000.0
            val u = Plancha.unit(paper)
            val ts = plan.prims.filterIsInstance<PText>().filter { it.s in listOf("Residente · Mat. 25202-12345", "Descripción", "Primera emisión", "Medido con cinta.") }
            assertEquals(4, ts.size)
            for (t in ts) assertEquals(paper.key + " " + t.s, 1.8 * u, t.h / k, 1e-9)
        }
    }

    /**
     * Con todos los campos llenos (datos como los de una obra, 3 revisiones y 3 notas) el rótulo cabe en el marco de cada hoja y
     * deja sitio a todas las convenciones. A4 es la más baja (190 mm dentro del marco).
     */
    @Test fun rotulo_lleno_cabeEnCadaHoja() {
        val p = PlanInfo(entity = "Instituto de Desarrollo Urbano - IDU", contract = "IDU-1234-2026", contractor = "Constructora Ejemplo S.A.S.",
            location = "Bogotá, localidad de Chapinero", number = "JP-003", reviewer = "Ing. Carlos Revisor Gómez", approver = "Ing. Laura Aprobadora Ruiz",
            supervisor = "Consorcio Interventoría Vial 2026", code = "CRA9",
            revs = listOf(Rev(1, "01/12/2026", "Primera emisión"), Rev(2, "05/12/2026", "Se agregan las cajas de inspección"),
                Rev(3, "13/12/2026", "Cambia el ancho del andén norte")),
            notes = listOf("Medido con cinta y GPS del teléfono.", "Ver el informe semanal 12 para las fotos del sitio.", "Las cotas son de nivel de rasante."))
        val full = sk.copy(title = "Andén costado norte de la Carrera 9 entre calles 10 y 12", plan = p)
        for (paper in Paper.entries) {
            val s = full.copy(plan = p.copy(paper = paper.key))
            val plan = Marquilla.plan(Marquilla.sheet(s, "Ing. Ana María Pérez Rodríguez", "13/12/2026", "Constructora Ejemplo S.A.S.",
                "Residente de obra · Mat. 25202-123456"), Shapes.box(Shapes.all(s)))
            val k = plan.scale / 1000.0
            val u = Plancha.unit(paper)
            val x0 = plan.frame.x0 + (paper.w - 10 - 72 * u) * k
            val x1 = plan.frame.x0 + (paper.w - 10) * k
            // Lo más alto del rótulo es su primera raya, de lado a lado de la franja.
            val top = plan.prims.filterIsInstance<PLine>().filter { l -> l.layer == Layers.MARQUILLA && l.pts.size == 2 &&
                kotlin.math.abs(l.pts[0].x - x0) < 1e-6 && kotlin.math.abs(l.pts[1].x - x1) < 1e-6 && l.pts[0].y == l.pts[1].y }.maxOf { it.pts[0].y }
            assertTrue(paper.key, top <= plan.frame.y1 - 10 * k)
            val t = texts(plan.prims)
            assertTrue(paper.key + " " + t, t.containsAll(listOf("Convenciones", "Borde de calzada", "Eje (alineamiento)", "Andén", "Punto", "Zapata", "Caja o pozo")))
        }
    }

    /** Muestras para mirar: el plano en carta (sobre el mapa) y en ½ pliego (local). */
    @Test fun muestras() {
        val dir = File("build/tmp/esquema-muestra").apply { mkdirs() }
        svg(Marquilla.withSheet(sk, sheet), File(dir, "plano-carta.svg"))
        val local = sk.copy(geo = false, els = els, plan = sk.plan.copy(paper = Paper.MEDIO.key))
        svg(Marquilla.withSheet(local, Marquilla.sheet(local, "Ing. Ana Pérez", "13/12/2026")), File(dir, "plano-medio-pliego.svg"))
        File(dir, "plano-carta.dxf").writeBytes(Dxf2013.bytes(Marquilla.withSheet(sk, sheet), Dxf2013.Geo(sk.crs)))
        assertTrue(File(dir, "plano-carta.svg").length() > 10_000)
    }

    /** SVG sencillo de las figuras, [px] de ancho, como las dibuja SketchDraw (alto del texto = mayúsculas ≈ 0,72 de la letra). */
    private fun svg(prims: List<Prim>, f: File, px: Int = 2400) {
        val b = Shapes.box(prims)!!
        val s = px / b.w
        val h = b.h * s
        fun n(v: Double) = String.format(Locale.US, "%.2f", v)
        fun x(p: P) = n((p.x - b.x0) * s)
        fun y(p: P) = n((b.y1 - p.y) * s)
        fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val sb = StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"$px\" height=\"${n(h)}\" viewBox=\"0 0 $px ${n(h)}\">\n")
        sb.append("<rect width=\"100%\" height=\"100%\" fill=\"white\"/>\n")
        for (p in prims) {
            val c = String.format("#%06X", p.layer.argb and 0xFFFFFF)
            when (p) {
                is PLine -> sb.append(if (p.closed) "<polygon" else "<polyline").append(" points=\"")
                    .append(p.pts.joinToString(" ") { x(it) + "," + y(it) }).append("\" fill=\"none\" stroke=\"$c\" stroke-width=\"1.4\"/>\n")
                is PCircle -> sb.append("<circle cx=\"${x(p.c)}\" cy=\"${y(p.c)}\" r=\"${n(p.r * s)}\" fill=\"none\" stroke=\"$c\" stroke-width=\"1.4\"/>\n")
                is PText -> {
                    val size = p.h * s / 0.72
                    val yy = if (p.center) n((b.y1 - p.at.y) * s + size * 0.36) else y(p.at)
                    sb.append("<text x=\"${x(p.at)}\" y=\"$yy\" font-family=\"Helvetica, Arial, sans-serif\" font-size=\"${n(size)}\" fill=\"$c\"")
                    if (p.center) sb.append(" text-anchor=\"middle\"")
                    if (p.rot != 0.0) sb.append(" transform=\"rotate(${n(-p.rot)} ${x(p.at)} ${y(p.at)})\"")
                    sb.append(">").append(esc(p.s)).append("</text>\n")
                }
            }
        }
        f.writeText(sb.append("</svg>\n").toString(), Charsets.UTF_8)
    }
}
