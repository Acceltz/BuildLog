package co.buildlog.app

import co.buildlog.app.camera.*
import co.buildlog.app.photos.DcimNames
import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

/** La marca con lo que trajo SelloCam: opciones nuevas, lectura de las de antes, textos nuevos, huella, nombres y numeración. */
class MarkDesignTest {
    private val t = java.util.Calendar.getInstance().apply { set(2026, 11, 12, 8, 5, 9) }.timeInMillis
    private val foto = ItemE(reportId = 1, position = 0, type = "photo", station = "K0+120", lat = 4.6, lon = -74.08)

    @Test fun de_fabrica_no_guarda_nada_y_todo_queda_igual() {
        assertEquals("", MarkDesign().encode())
        assertEquals(MarkDesign(), MarkDesign.of(""))
        // Con lo nuevo de fábrica, la huella es la de siempre (la congela HuellaTest) y no lleva «markDesign».
        assertFalse(Sync.settingsKey(PdfSettings()).contains("markDesign"))
        assertEquals(Sync.settingsKey(PdfSettings(markColor = "Y")), Sync.settingsKey(PdfSettings(markColor = "Y", markDesign = "")))
    }

    @Test fun lo_nuevo_cuenta_en_la_huella_solo_si_cambia() {
        val s = PdfSettings(markDesign = MarkDesign(tpl = "BAR").encode())
        assertEquals(Sync.settingsKey(PdfSettings()) + "|markDesign=tpl=BAR", Sync.settingsKey(s))
    }

    @Test fun ida_y_vuelta_de_todas_las_opciones() {
        // Las que siguen en la configuración (desde el pedido 5 del dueño, las quitadas vuelven de fábrica: ver abajo).
        val d = MarkDesign(tpl = "REPORT", font = "MONO", shadow = false, accent = 0x123456, ox = 0.25f, oy = -0.5f, clock = "12",
            dms = true, acc = true, en = true, crs = 3116, map = true, numSeq = true, numPrefix = "Reg. ;=%", numDigits = 4)
        assertEquals(d, MarkDesign.of(d.encode()))
    }

    @Test fun opciones_quitadas_se_leen_como_de_fabrica() {
        // Guardadas por la 0.17.0 (margen para imprimir, segundos, día, zona, tamaño y opacidad del mapa, lugar del logo): se leen
        // sin romper nada y valen lo de fábrica; lo demás se conserva.
        val viejo = "tpl=BAR;print=true;sec=true;wd=true;tzShow=true;tz=UTC;mapSize=150;mapAlpha=30;logoPos=BL;dms=true;map=true"
        assertEquals(MarkDesign(tpl = "BAR", dms = true, map = true), MarkDesign.of(viejo))
        // La huella no se mueve por actualizar: el texto guardado es el mismo hasta que se cambie algo de la marca.
        assertEquals(Sync.settingsKey(PdfSettings()) + "|markDesign=$viejo", Sync.settingsKey(PdfSettings(markDesign = viejo)))
        // Al cambiar algo, se guarda sin las quitadas.
        assertEquals("tpl=BAR;dms=true;map=true;numSeq=true", MarkDesign.of(viejo).copy(numSeq = true).encode())
    }

    // ---- Estilos de la marca (pedido 3 del dueño tras la 0.17.0): un estilo = plantilla + colores + fondo + tamaño de letra. ----

    @Test fun de_fabrica_es_el_estilo_clasico_y_la_huella_no_cambia() {
        val clasico = MarkStyles.ALL.first()
        assertEquals("CLASICO", clasico.key)
        assertEquals(clasico, MarkStyles.exact(PdfSettings()))
        assertEquals(clasico, MarkStyles.nearest(PdfSettings()))
        // Elegirlo con todo de fábrica no cambia nada (ni la huella: la congela HuellaTest).
        assertEquals(PdfSettings(), MarkStyles.apply(PdfSettings(), clasico))
        assertEquals(PdfSettings(stamp = true), MarkStyles.apply(PdfSettings(stamp = true), clasico))
        // Volver al clásico desde otro estilo deja la marca de fábrica.
        assertEquals(PdfSettings(), MarkStyles.apply(MarkStyles.apply(PdfSettings(), MarkStyles.ALL.last()), clasico))
    }

    @Test fun cada_estilo_se_aplica_y_se_reconoce() {
        assertTrue("entre 12 y 20 estilos", MarkStyles.ALL.size in 12..20)
        assertEquals("claves sin repetir", MarkStyles.ALL.size, MarkStyles.ALL.map { it.key }.toSet().size)
        assertEquals("nombres sin repetir", MarkStyles.ALL.size, MarkStyles.ALL.map { it.name }.toSet().size)
        // Cada plantilla tiene al menos un estilo.
        assertEquals(MarkDesign.TEMPLATES.toSet(), MarkStyles.ALL.map { it.tpl }.toSet())
        for (st in MarkStyles.ALL) {
            assertTrue(st.key, MarkDesign.of(MarkDesign(tpl = st.tpl, font = st.font).encode()).let { it.tpl == st.tpl && it.font == st.font })
            val s = MarkStyles.apply(PdfSettings(stamp = true), st)
            assertEquals(st.key, MarkStyles.exact(s)?.key)
            assertEquals(st.key, MarkStyles.nearest(s).key)
            // Lo del estilo se guarda en los campos de siempre de la marca y en markDesign; nada más cambia.
            assertEquals(PdfSettings(stamp = true, markColor = s.markColor, markBg = s.markBg, markBgAlpha = s.markBgAlpha, markSize = s.markSize,
                markDesign = s.markDesign), s)
        }
    }

    @Test fun cambiar_de_estilo_no_toca_lo_que_lleva_la_marca() {
        val d0 = MarkDesign(map = true, numSeq = true, numPrefix = "R-", numDigits = 3, dms = true, acc = true, en = true, crs = 3116,
            ox = 0.1f, oy = -0.2f, clock = "12")
        val s = PdfSettings(stamp = true, stampGps = false, markTitle = true, markNote = true, markOrder = "TITLE,DATE", markPos = "TL",
            markLogo = true, markLogoSize = "L", markCustom = true, markText = "Contrato 9", markNumber = true, markDesign = d0.encode())
        for (st in MarkStyles.ALL) {
            val n = MarkStyles.apply(s, st)
            val d1 = MarkDesign.of(n.markDesign)
            assertEquals(st.key, d0.copy(tpl = st.tpl, font = st.font, shadow = st.shadow, accent = st.accent), d1)
            assertEquals(st.key, s.copy(markColor = n.markColor, markBg = n.markBg, markBgAlpha = n.markBgAlpha, markSize = n.markSize,
                markDesign = n.markDesign), n)
            // Lo que lleva sale igual en todos los estilos.
            assertEquals(st.key, Stamp.lines(t, foto, "Obra", s), Stamp.lines(t, foto, "Obra", n))
        }
    }

    @Test fun una_marca_de_antes_queda_en_el_estilo_mas_parecido_sin_perder_nada() {
        // Recuadro con colores propios (letra amarilla sobre azul): no es ningún estilo; el más parecido es el clásico.
        val propia = PdfSettings(stamp = true, markColor = "Y", markBg = "B", markBgAlpha = 70, markSize = "L")
        assertNull(MarkStyles.exact(propia))
        assertEquals("CLASICO", MarkStyles.nearest(propia).key)
        // Letra negra sobre blanco a medias: el recuadro claro; letra grande: «Letra grande».
        assertEquals("CLARO", MarkStyles.nearest(PdfSettings(markColor = "K", markBg = "W", markBgAlpha = 50)).key)
        assertEquals("GRANDE", MarkStyles.nearest(PdfSettings(markSize = "XL", markBgAlpha = 70)).key)
        // Plantillas de SelloCam con letra y acento propios: el estilo de esa plantilla con el acento más parecido.
        assertEquals("TARJETA", MarkStyles.nearest(PdfSettings(markDesign = MarkDesign(tpl = "CARD", accent = 0xE53935, font = "SERIF", map = true).encode())).key)
        assertEquals("INFORME_VERDE", MarkStyles.nearest(PdfSettings(markDesign = "tpl=REPORT;accent=#2E7D32")).key)
        assertEquals("INFORME", MarkStyles.nearest(PdfSettings(markDesign = "tpl=REPORT;accent=#FFA000")).key)
        // En el recuadro de BuildLog el acento no se ve: no cuenta.
        assertEquals("CLASICO", MarkStyles.exact(PdfSettings(markDesign = "accent=#E53935"))?.key)
        // Leerla no cambia nada, y «Tu diseño» la deja como estaba después de probar otros estilos.
        val mio = MarkStyles.from(propia)
        var s = propia
        for (st in MarkStyles.ALL) s = MarkStyles.apply(s, st)
        assertEquals(propia, MarkStyles.apply(s, mio))
    }

    @Test fun una_opcion_desconocida_o_danada_no_borra_las_demas() {
        val d = MarkDesign.of("tpl=QUITADA;font=MONO;mapSize=999;otra=1;sec=quizas;accent=#00FF00;basura")
        assertEquals(MarkDesign(font = "MONO", accent = 0x00FF00), d)
    }

    @Test fun las_opciones_de_antes_se_leen_igual() {
        // Lo que eligió el usuario en la marca de antes (letras de PdfSettings) sigue valiendo tal cual en el dibujo nuevo.
        assertEquals(0xFFFFD600.toInt(), MarkLook.text("Y")); assertEquals(0xFF000000.toInt(), MarkLook.text("K"))
        assertEquals(0xFFFFFFFF.toInt(), MarkLook.text("W")); assertEquals(0xFF0D2A4A.toInt(), MarkLook.box("B"))
        assertEquals(0xFF000000.toInt(), MarkLook.box("K")); assertEquals(0xFFFFFFFF.toInt(), MarkLook.box("W"))
        assertEquals(listOf(0.02f, 0.026f, 0.034f, 0.044f, 0.056f), listOf("XS", "S", "M", "L", "XL").map { MarkLook.classicFactor(it) })
        assertEquals(listOf(60, 76, 100, 130, 165), listOf("XS", "S", "M", "L", "XL").map { MarkLook.scale(it) })
        assertEquals(0 to 0, MarkLook.hv("TL")); assertEquals(1 to 1, MarkLook.hv("MC")); assertEquals(2 to 2, MarkLook.hv("BR"))
        assertEquals(2 to 2, MarkLook.hv("")) // de fábrica: abajo a la derecha
        // Colores propios en los mismos campos, y de vuelta a la letra si es uno de los de antes.
        assertEquals(0xFF123456.toInt(), MarkLook.text("#123456")); assertEquals("#123456", MarkLook.code(0xFF123456.toInt()))
        assertEquals("Y", MarkLook.code(MarkLook.text("Y"))); assertEquals("B", MarkLook.code(MarkLook.box("B")))
        assertEquals(120, MarkLook.scale("120")); assertEquals(0.034f * 1.2f, MarkLook.classicFactor("120"), 1e-6f)
    }

    @Test fun fecha_y_hora_con_las_opciones_de_selloCam() {
        val d = MarkDesign()
        assertEquals("12/12/2026 08:05:09", MarkText.date(t, "D", d.copy(seconds = true)).full)
        assertEquals("2026-12-12 8:05 AM", MarkText.date(t, "ISO", d.copy(clock = "12")).full)
        assertEquals("12.12.2026 08:05", MarkText.date(t, "DOT", d).full)
        assertTrue(MarkText.date(t, "D", d.copy(weekday = true)).full.startsWith("Sábado 12/12/2026"))
        val utc = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Fmt.ES).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(java.util.Date(t))
        assertEquals("$utc GMT+00:00", MarkText.date(t, "D", d.copy(zone = "UTC", zoneShow = true)).full)
    }

    @Test fun grados_minutos_segundos_nunca_dan_60_segundos() {
        assertEquals("4°37'0.00\"N", MarkText.dms(4.616666, true))
        assertEquals("74°4'54.12\"O", MarkText.dms(-74.0817, false))
        assertEquals("0°30'0.00\"S", MarkText.dms(-0.5, true))
    }

    @Test fun lineas_nuevas_de_la_marca() {
        val base = PdfSettings(stamp = true)
        fun lines(d: MarkDesign, i: ItemE = foto, s: PdfSettings = base) = Stamp.lines(t, i, "", s.copy(markDesign = d.encode()))
        assertEquals("GPS: 4°36'0.00\"N 74°4'48.00\"O", lines(MarkDesign(dms = true)).last())
        assertEquals("GPS: 4.600000, -74.080000 ±4 m", lines(MarkDesign(acc = true), foto.copy(acc = 3.6)).last())
        assertEquals("GPS: 4.600000, -74.080000", lines(MarkDesign(acc = true)).last()) // sin precisión guardada
        // Este y Norte en Origen Nacional (las mismas cuentas que el modo Esquema).
        val en = lines(MarkDesign(en = true)).last()
        val e = co.buildlog.app.sketch.Proj.forward(co.buildlog.app.sketch.Proj.NATIONAL, 4.6, -74.08)
        assertEquals(String.format(java.util.Locale.US, "E %.2f N %.2f (Origen Nacional)", e[0], e[1]), en)
        assertTrue(Stamp.isOn("EN", base.copy(markDesign = MarkDesign(en = true).encode())))
        assertEquals(MarkDesign(en = true).encode(), Stamp.turn("EN", base, true).markDesign)
        // Numeración: consecutivo del proyecto con prefijo y cifras; sin consecutivo, el número en el informe.
        val num = base.copy(markNumber = true, stampDate = false, stampGroup = false, stampStation = false, stampGps = false)
        assertEquals(listOf("Nº 0042"), Stamp.lines(t, foto.copy(seq = 42), "", num.copy(markDesign = MarkDesign(numSeq = true, numDigits = 4).encode()), num = 3))
        assertEquals(listOf("Foto 3"), Stamp.lines(t, foto, "", num.copy(markDesign = MarkDesign(numSeq = true).encode()), num = 3))
        assertEquals(listOf("Foto 3"), Stamp.lines(t, foto.copy(seq = 42), "", num, num = 3))
        // Las plantillas saben de qué es cada línea y tienen la fecha y la hora aparte.
        val ml = Stamp.lines(t, foto, "Obra", base) as MarkLines
        assertEquals(listOf("DATE", "GROUP", "STATION", "GPS"), ml.rows.map { it.key })
        assertEquals("K0+120", ml.rows[2].value); assertEquals("12/12/2026", ml.date); assertEquals("08:05", ml.time)
    }

    @Test fun margen_para_imprimir_deja_la_marca_dentro_de_un_3x2() {
        assertEquals(10f to 10f, MarkDraw.edgeMargins(2, 3000, 2000, 10f))
        assertEquals(160f to 10f, MarkDraw.edgeMargins(2, 1920, 1080, 10f))
        val (x, y) = MarkDraw.edgeMargins(2, 3000, 4000, 10f)
        assertEquals(176.67f, x, 0.01f); assertEquals(10f, y, 0f)
        assertEquals(0f to 0f, MarkDraw.edgeMargins(0, 3000, 4000, 10f))
    }

    @Test fun nombres_de_archivo_con_patron() {
        val t0 = 1_797_174_000_000L // 2026-12-13 15:00:00 UTC
        val utc = TimeZone.getTimeZone("UTC")
        // Sin patrón, el de siempre (también para videos).
        assertEquals(DcimNames.fileName(t0), DcimNames.fileName(t0, ""))
        assertEquals(DcimNames.fileName(t0).removeSuffix(".jpg") + ".mp4", DcimNames.fileName(t0, " ", ext = "mp4"))
        assertEquals("Obra_20261213_150000.jpg", DcimNames.fileName(t0, "Obra_{fecha}_{hora}", tz = utc))
        assertEquals("Obra_20261213_100000.jpg", DcimNames.fileName(t0, "Obra_{fecha}_{hora}", tz = TimeZone.getTimeZone("America/Bogota")))
        assertEquals("Obra_7_Norte_Sur_0003.jpg", DcimNames.fileName(0L, "{proyecto}_{n}", "Obra 7: Norte/Sur", n = 3))
        assertEquals("Andén_IDU_0012.mp4", DcimNames.fileName(0L, "{proyecto}_{perfil}_{n}", "Andén", "IDU", 12, "mp4"))
        // Un nombre que terminaría en «-marca» no se confunde con una copia con marca.
        assertFalse(DcimNames.isMarked(DcimNames.fileName(0L, "foto-marca")))
    }

    @Test fun consecutivo_por_proyecto() {
        val (a, m1) = CamSeq.take(emptyMap(), "Obra Cra 9")
        val (b, m2) = CamSeq.take(m1, "OBRA CRA 9 ")
        val (c, m3) = CamSeq.take(m2, "Otra")
        assertEquals(listOf(1, 2, 1), listOf(a, b, c))
        assertEquals(m3, CamSeq.parse(org.json.JSONObject(m3).toString()))
        assertEquals(emptyMap<String, Int>(), CamSeq.parse("{no es json"))
    }

    @Test fun perfiles_guardan_y_devuelven_toda_la_marca() {
        val s = PdfSettings(stamp = true, stampGps = false, markTitle = true, markColor = "#112233", markBgAlpha = 0, markText = "Contrato 9",
            markDesign = MarkDesign(tpl = "CARD", map = true).encode())
        val p = MarkProfiles.Profile("IDU", MarkProfiles.snapshot(s))
        val back = MarkProfiles.parse(MarkProfiles.encode(listOf(p))).single()
        // Aplicado sobre las opciones de fábrica deja la misma marca (encender la marca no va en el perfil).
        assertEquals(s, MarkProfiles.apply(PdfSettings(stamp = true), back.mark))
        assertTrue(MarkProfiles.same(s, back)); assertFalse(MarkProfiles.same(PdfSettings(), back))
        assertEquals(emptyList<MarkProfiles.Profile>(), MarkProfiles.parse("[{\"sin\":\"nombre\"}"))
    }

    // ---- Plantillas de obra de BuildLog (0.17.0): se arman sin Android (MarkPlates), así se prueba aquí que nada se sale. ----

    /** Regla de prueba: cada letra mide 0,56 del tamaño (0,62 en negrilla), como una letra normal. */
    private val regla = MarkPlates.Meter { x, size, bold, _ -> x.length * size * (if (bold) 0.62f else 0.56f) }

    /** Todas las líneas que puede llevar la marca; [largo]: con textos larguísimos y una palabra que no cabe en ningún renglón. */
    private fun todas(largo: Boolean): MarkLines {
        val l = if (largo) " con un texto muy largo que no cabe en un renglón y sigue y sigue hasta pasar el ancho de la foto entera " +
            "Palabrasinespaciosquenocabeenningunrenglonporqueesmuylargayhayquepartirlaenvariostrozos 🚧🚧🚧 fin" else ""
        fun r(k: String, label: String, v: String, text: String = "$label: $v") = MarkRow(k, label, v + l, text + l)
        val rows = listOf(r("NUM", "Foto", "Nº 0042", "Nº 0042"), r("DATE", "Fecha", "Sábado 12/12/2026 08:05:09 GMT-05:00", "Sábado 12/12/2026 08:05:09 GMT-05:00"),
            r("ADDR", "Dirección", "Cra. 7 #24-89, Bogotá", "Cra. 7 #24-89, Bogotá"), r("GROUP", "Proyecto", "Obra Cra 9", "Obra Cra 9"),
            r("REPORT", "Informe", "Informe semanal 14", "Informe semanal 14"), r("TAGS", "Componente", "SST · Ambiental", "SST · Ambiental"),
            r("STATION", "Abscisa", "K0+120"), r("TITLE", "Descripción", "Muro de contención", "Muro de contención"),
            r("NOTE", "Nota", "Fisura en la junta", "Fisura en la junta"), r("GPS", "GPS", "4.609710, -74.081750 ±4 m"),
            MarkRow("EN", "Este/Norte", "E 4880123.45 N 2071456.78 (Origen Nacional)", "E 4880123.45 N 2071456.78 (Origen Nacional)"),
            r("ALT", "Altitud", "2.640 m"), r("HEAD", "Rumbo", "45° NE"), r("PERSON", "Persona", "Ana Gómez", "Ana Gómez"),
            r("COMPANY", "Empresa", "Interventoría SAS", "Interventoría SAS"), r("TEXT", "Texto", "Contrato 123 de 2026", "Contrato 123 de 2026"))
        return MarkLines(rows, t, "12/12/2026", "08:05:09", "Sábado", "GMT-05:00")
    }

    /** Qué ocupa cada cosa del dibujo: (izquierda, arriba, derecha, abajo). */
    private fun caja(op: MarkPlates.Op): List<Float> = when (op) {
        is MarkPlates.Fill -> listOf(op.x, op.y, op.x + op.w, op.y + op.h)
        is MarkPlates.Ring -> listOf(op.x - op.stroke / 2, op.y - op.stroke / 2, op.x + op.w + op.stroke / 2, op.y + op.h + op.stroke / 2)
        is MarkPlates.Dot -> listOf(op.cx - op.r, op.cy - op.r, op.cx + op.r, op.cy + op.r)
        is MarkPlates.Txt -> listOf(op.x, op.y, op.x + regla.width(op.text, op.size, op.bold, op.mono), op.y + op.size * MarkPlates.LH)
        is MarkPlates.Map -> listOf(op.x, op.y, op.x + op.side, op.y + op.side)
        is MarkPlates.Logo -> listOf(op.x, op.y, op.x + op.w, op.y + op.h)
    }

    private fun dentro(p: MarkPlates.Plate, sp: MarkPlates.Spec, que: String) {
        val e = 0.5f
        assertTrue("$que: ancho ${p.w} > ${sp.maxW}", p.w <= sp.maxW + e)
        assertTrue("$que: alto ${p.h} > ${sp.maxH}", p.h <= sp.maxH + e)
        if (p.full) assertEquals("$que: de lado a lado", sp.w.toFloat(), p.w, e)
        for (op in p.ops) {
            val (x0, y0, x1, y1) = caja(op)
            assertTrue("$que: ${op::class.simpleName} ${(op as? MarkPlates.Txt)?.text ?: ""} se sale: $x0,$y0,$x1,$y1 de ${p.w}x${p.h}",
                x0 >= -e && y0 >= -e && x1 <= p.w + e && y1 <= p.h + e)
        }
    }

    @Test fun las_plantillas_de_antes_y_la_de_fabrica_no_cambian() {
        assertEquals(listOf("CLASSIC", "MINIMAL", "BAR", "CARD", "REPORT", "BIG", "TAG", "RETRO"), MarkDesign.TEMPLATES.take(8))
        assertEquals(MarkPlates.KEYS, MarkDesign.TEMPLATES.drop(8))
        assertEquals("CLASSIC", MarkDesign().tpl); assertEquals("", MarkDesign().encode())
        // Una nueva se guarda solo en markDesign y se lee de vuelta; de fábrica la huella sigue igual.
        MarkPlates.KEYS.forEach { k ->
            assertEquals("tpl=$k", MarkDesign(tpl = k).encode()); assertEquals(k, MarkDesign.of("tpl=$k").tpl)
            assertNotNull("nombre de $k", MarkLook.TEMPLATE_NAMES[k])
        }
        assertFalse(Sync.settingsKey(PdfSettings()).contains("markDesign"))
        assertEquals(MarkDesign.TEMPLATES.size, MarkLook.TEMPLATE_NAMES.size)
    }

    @Test fun plantillas_nuevas_no_se_salen_con_todo_y_textos_largos() {
        val fotos = listOf(4000 to 3000, 3000 to 4000, 1920 to 1080, 1080 to 1920, 1000 to 1000, 640 to 480)
        for (tpl in MarkPlates.KEYS) for ((w, h) in fotos) for (size in listOf("XS", "M", "XL", "300")) for (pos in listOf("TL", "MC", "BR"))
            for (map in listOf(false, true)) for (logo in listOf(false, true)) for (largo in listOf(false, true)) for (print in listOf(false, true)) {
                val st = Stamp.Style(pos, size, d = MarkDesign(tpl = tpl, map = map, printSafe = print))
                val sp = MarkPlates.spec(st, w, h, map, if (logo) 300 else 0, if (logo) 100 else 0)
                val que = "$tpl ${w}x$h $size $pos mapa=$map logo=$logo largo=$largo imprimir=$print"
                dentro(MarkPlates.layout(sp, todas(largo), regla), sp, que)
            }
    }

    @Test fun plantillas_nuevas_con_pocas_lineas_o_las_de_una_foto_vieja() {
        val pocas = listOf(listOf("DATE"), listOf("GPS"), listOf("EN"), listOf("STATION"), listOf("TEXT"), listOf("GROUP", "STATION"))
        for (tpl in MarkPlates.KEYS) for ((w, h) in listOf(4000 to 3000, 1080 to 1920)) {
            val st = Stamp.Style("BR", "M", d = MarkDesign(tpl = tpl))
            val sp = MarkPlates.spec(st, w, h, false)
            for (keys in pocas) {
                val all = todas(false)
                val ml = MarkLines(all.rows.filter { it.key in keys }, t, "12/12/2026", "08:05", null, null)
                val p = MarkPlates.layout(sp, ml, regla)
                dentro(p, sp, "$tpl $keys")
                assertTrue("$tpl $keys: algo se dibuja", p.ops.any { it is MarkPlates.Txt })
            }
            // Una foto pendiente de antes: solo textos sueltos, sin rótulos.
            val p = MarkPlates.layout(sp, MarkLines.plain(listOf("12/12/2026 08:05", "Obra Cra 9", "Abscisa: K0+120")), regla)
            dentro(p, sp, "$tpl textos sueltos")
        }
    }

    @Test fun plantillas_nuevas_muestran_todas_las_lineas() {
        for (tpl in MarkPlates.KEYS) for ((w, h) in listOf(4000 to 3000, 3000 to 4000)) {
            val ml = todas(false)
            val p = MarkPlates.layout(MarkPlates.spec(Stamp.Style("BR", "M", d = MarkDesign(tpl = tpl)), w, h, false), ml, regla)
            val dicho = p.ops.filterIsInstance<MarkPlates.Txt>().joinToString("") { it.text }.replace(" ", "").lowercase()
            for (r in ml.rows) assertTrue("$tpl ${w}x$h: falta ${r.key}", dicho.contains(r.value.replace(" ", "").lowercase().take(5)))
        }
    }

    @Test fun coordenadas_grandes_se_leen_por_miles() {
        assertEquals("4 880 123.45", MarkPlates.group3("4880123.45"))
        assertEquals("-74.081750", MarkPlates.group3("-74.081750"))
        assertEquals("123", MarkPlates.group3("123")); assertEquals("1 000", MarkPlates.group3("1000"))
        assertEquals("4°36'0.00\"N", MarkPlates.group3("4°36'0.00\"N"))
        val p = MarkPlates.layout(MarkPlates.spec(Stamp.Style(d = MarkDesign(tpl = "COORD")), 4000, 3000, false), todas(false), regla)
        val big = p.ops.filterIsInstance<MarkPlates.Txt>().filter { it.mono }.map { it.text }
        assertEquals(listOf("4 880 123.45", "2 071 456.78"), big)
    }
}
