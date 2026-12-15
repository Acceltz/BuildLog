package co.buildlog.app

import co.buildlog.app.camera.*
import org.junit.Assert.*
import org.junit.Test

/** Marca sobre la foto y cámara de BuildLog (2.6): qué líneas lleva, en qué orden, y que lo nuevo no cambie la huella de sincronización. */
class MarkTest {
    private val t = java.util.Calendar.getInstance().apply { set(2026, 11, 12, 8, 5) }.timeInMillis
    private val foto = ItemE(id = 1, reportId = 1, position = 0, type = "photo", title = " Muro de contención ", note = "Fisura en la junta",
        station = " K0+120 ", lat = 4.6, lon = -74.08)
    private val about = Stamp.About("Informe semanal", listOf("PMT", "Vías"), "Ana Gómez", "Interventoría SAS")

    @Test fun deFabrica_lasMismasCuatroLineasDeAntes() {
        // Fecha, carpeta, abscisa y GPS (el sello de la 1.5). La dirección viene prendida, pero las fotos de antes no tienen.
        assertEquals(listOf("12/12/2026 08:05", "Obra Cra 9", "Abscisa: K0+120", "GPS: 4.600000, -74.080000"),
            Stamp.lines(t, foto, "Obra Cra 9", PdfSettings(stamp = true), about, num = 3))
    }

    @Test fun todoEncendido_enOrden() {
        val s = PdfSettings(stamp = true, stationLabel = "PR", markReport = true, markTags = true, markTitle = true, markNote = true,
            markPerson = true, markCompany = true, markLogo = true, markNumber = true, markAlt = true, markHeading = true, markCustom = true,
            markText = " Contrato 123 ")
        val f = foto.copy(address = "Cra. 9 #12-34, Bogotá", alt = 2640.4, heading = 44.6)
        assertEquals(listOf("Foto 3", "12/12/2026 08:05", "Cra. 9 #12-34, Bogotá", "Obra Cra 9", "Informe semanal", "Tránsito · Vías", "PR: K0+120",
            "Muro de contención", "Fisura en la junta", "GPS: 4.600000, -74.080000", "Altitud: 2.640 m", "Rumbo: 45° NE", "Ana Gómez",
            "Interventoría SAS", "Contrato 123"), Stamp.lines(t, f, "Obra Cra 9", s, about, num = 3))
        // Sin número conocido (por ejemplo, la portada del PDF) no sale «Foto 0».
        assertEquals("12/12/2026 08:05", Stamp.lines(t, f, "Obra Cra 9", s, about).first())
    }

    @Test fun loQueFaltaNoSale() {
        val s = PdfSettings(markReport = true, markTags = true, markTitle = true, markNote = true, markPerson = true, markCompany = true,
            markAlt = true, markHeading = true, markCustom = true, markNumber = true)
        val vacia = ItemE(id = 2, reportId = 1, position = 0, type = "photo")
        assertEquals(emptyList<String>(), Stamp.lines(0, vacia, " ", s, Stamp.About()))
        // Cada línea se apaga sola.
        val solo = PdfSettings(stampDate = false, stampGroup = false, stampStation = false, stampGps = false, markTitle = true)
        assertEquals(listOf("Muro de contención"), Stamp.lines(t, foto.copy(address = "Calle 1"), "Obra", solo.copy(markAddress = false), about))
    }

    @Test fun ordenDeLasLineas() {
        val s = PdfSettings(stamp = true, markTitle = true)
        // Subir el GPS dos veces: queda antes de la abscisa; volver a bajarlo deja el orden de fábrica ("").
        val o1 = Stamp.move(s, "GPS", -1)
        val o2 = Stamp.move(s.copy(markOrder = o1), "GPS", -1)
        assertEquals(listOf("12/12/2026 08:05", "Obra", "Abscisa: K0+120", "GPS: 4.600000, -74.080000", "Muro de contención"),
            Stamp.lines(t, foto, "Obra", s.copy(markOrder = o2), about))
        assertEquals("", Stamp.move(s.copy(markOrder = Stamp.move(s.copy(markOrder = o2), "GPS", 1)), "GPS", 1))
        // Un orden guardado con claves raras o repetidas no rompe nada: las que faltan van al final.
        assertEquals(listOf("GPS", "DATE") + Stamp.LINES.filter { it != "GPS" && it != "DATE" }, Stamp.order(PdfSettings(markOrder = "XX,GPS,GPS, DATE")))
        // La primera no sube y la última no baja.
        assertEquals("", Stamp.move(s, "NUM", -1))
        assertEquals("", Stamp.move(s, "TEXT", 1))
    }

    @Test fun formatosDeFechaRumboYAltitud() {
        val d = MarkDesign()
        assertEquals("12/12/2026 08:05", MarkText.date(t, "D", d).full)
        assertEquals("2026-12-12 08:05", MarkText.date(t, "ISO", d).full)
        assertTrue(MarkText.date(t, "T", d).full.let { it.startsWith("12 ") && it.contains("2026 8:05") })
        assertEquals("45° NE", Stamp.bearing(44.6))
        assertEquals("0° N", Stamp.bearing(359.6))
        assertEquals("180° S", Stamp.bearing(180.0))
        assertEquals("292° O", Stamp.bearing(292.0))
        assertEquals("300° NO", Stamp.bearing(300.0))
        assertEquals("350° N", Stamp.bearing(-10.0))
        assertEquals("2.640 m", Stamp.altitude(2640.4))
    }

    @Test fun numeroDeLaFoto_porSuOrdenEnElInforme() {
        val a = ItemE(id = 10, reportId = 1, position = 0, type = "text")
        val b = ItemE(id = 11, reportId = 1, position = 2, type = "photo")
        val c = ItemE(id = 12, reportId = 1, position = 1, type = "photo")
        val otro = ItemE(id = 13, reportId = 2, position = 0, type = "photo")
        val todos = listOf(a, b, c, otro)
        assertEquals(1, Stamp.number(todos, c))
        assertEquals(2, Stamp.number(todos, b))
        assertEquals(1, Stamp.number(todos, otro))
        assertEquals(0, Stamp.number(todos, a))
    }

    @Test fun resumenDeLaMarca() {
        // De fábrica la dirección va prendida (solo sale en las fotos que la tienen).
        assertEquals("fecha y hora, dirección, proyecto, abscisa, coordenadas GPS", Stamp.summary(PdfSettings()))
        assertEquals("nada", Stamp.summary(PdfSettings(stampDate = false, stampGroup = false, stampStation = false, stampGps = false, markAddress = false)))
        assertEquals("rumbo, logo", Stamp.summary(PdfSettings(stampDate = false, stampGroup = false, stampStation = false, stampGps = false,
            markAddress = false, markHeading = true, markLogo = true)))
    }

    @Test fun huella_opcionesDeLaMarcaDeFabricaNoLaCambian() {
        // Con todo de fábrica, igual a la de la 1.3; con una opción vieja cambiada, igual a la de la 2.4 (FieldRulesTest).
        assertEquals(Sync.settingsKey(PdfSettings()), Sync.settingsKey(PdfSettings(markPos = "BR", markSize = "M", markBg = "K", markAddress = true)))
        assertTrue(Sync.settingsKey(PdfSettings()).endsWith("pageTotal=true)"))
        assertTrue(Sync.settingsKey(PdfSettings(stamp = true)).endsWith("findingsTable=true)"))
    }

    @Test fun huella_cadaOpcionNuevaLaCambia() {
        val d = PdfSettings(stamp = true)
        val base = Sync.settingsKey(d)
        val cambios = mapOf(
            d.copy(markReport = true) to "|markReport=true", d.copy(markTags = true) to "|markTags=true", d.copy(markTitle = true) to "|markTitle=true",
            d.copy(markNote = true) to "|markNote=true", d.copy(markPerson = true) to "|markPerson=true", d.copy(markCompany = true) to "|markCompany=true",
            d.copy(markAddress = false) to "|markAddress=false", d.copy(markAlt = true) to "|markAlt=true", d.copy(markHeading = true) to "|markHeading=true",
            d.copy(markNumber = true) to "|markNumber=true", d.copy(markCustom = true) to "|markCustom=true", d.copy(markText = "Contrato") to "|markText=Contrato",
            d.copy(markDateFmt = "ISO") to "|markDateFmt=ISO", d.copy(markOrder = "GPS") to "|markOrder=GPS", d.copy(markPos = "TL") to "|markPos=TL",
            d.copy(markSize = "XL") to "|markSize=XL", d.copy(markColor = "Y") to "|markColor=Y", d.copy(markBg = "W") to "|markBg=W",
            d.copy(markBgAlpha = 0) to "|markBgAlpha=0", d.copy(markMargin = false) to "|markMargin=false", d.copy(markLogo = true) to "|markLogo=true",
            d.copy(markLogoSize = "L") to "|markLogoSize=L", d.copy(markLogoAlpha = 50) to "|markLogoAlpha=50",
        )
        // Todas las opciones nuevas están probadas (si se agrega una, agregarla aquí).
        assertEquals(PdfSettings().markExtras().size, cambios.size)
        for ((s, tail) in cambios) assertEquals(base + tail, Sync.settingsKey(s))
        // Solo una opción nueva (lo demás de fábrica): la huella de la 1.3 más lo nuevo.
        assertEquals(Sync.settingsKey(PdfSettings()) + "|markTitle=true", Sync.settingsKey(PdfSettings(markTitle = true)))
        assertEquals(base + "|markTitle=true|markSize=S", Sync.settingsKey(d.copy(markTitle = true, markSize = "S")))
        // La abscisa de la marca ya existía (stampStation): cambia la huella como antes.
        assertNotEquals(base, Sync.settingsKey(d.copy(stampStation = false)))
    }

    @Test fun huellaDeLaFoto_direccionAltitudYRumboSoloSiHay() {
        val i = ItemE(id = 7, reportId = 1, position = 2, type = "photo", title = "t", note = "n", photo = "a.jpg")
        // Sin datos nuevos, la misma huella de antes (FieldRulesTest).
        assertEquals("7|2|photo|t||n|a.jpg|[]", Sync.itemKey(i, null))
        assertEquals("7|2|photo|t||n|a.jpg|[]|dir=Calle 1|alt=2640.5|rumbo=45.0",
            Sync.itemKey(i.copy(address = "Calle 1", alt = 2640.5, heading = 45.0), null))
    }

    @Test fun brujula_haciaDondeMiraLaCamara() {
        // Teléfono de pie mirando al norte: la pantalla (Z) mira al sur, hacia la persona.
        val norte = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)
        assertEquals(0.0, Compass.heading(norte)!!, 0.01)
        assertEquals(180.0, Compass.heading(norte, front = true)!!, 0.01)
        // De pie mirando al oriente.
        val oriente = floatArrayOf(0f, 0f, -1f, -1f, 0f, 0f, 0f, 1f, 0f)
        assertEquals(90.0, Compass.heading(oriente)!!, 0.01)
        assertEquals(270.0, Compass.heading(oriente, front = true)!!, 0.01)
        // Acostado boca arriba (la cámara mira al piso): vale hacia dónde apunta la parte de arriba del teléfono (aquí, el norte).
        assertEquals(0.0, Compass.heading(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))!!, 0.01)
        // Suavizado por el camino corto: entre 359° y 1° queda en 0°, no en 180°.
        assertEquals(0.0, Compass.smooth(359.0, 1.0, 0.5), 0.001)
        assertEquals(10.0, Compass.smooth(null, 10.0), 0.001)
    }

    @Test fun textosGuardados_sinRepetirNiVacios() {
        val l = QuickTexts.merged(listOf("Muro", "Andén"), listOf(" Cuneta ", "", "Muro", "x".repeat(100)), 80)
        assertEquals(listOf("Cuneta", "Muro", "x".repeat(80), "Andén"), l)
        assertEquals(QuickTexts.MAX, QuickTexts.merged(emptyList(), (1..100).map { "t$it" }, 80).size)
    }

    /** Pedido 5 del dueño: lo que se quitó de la configuración queda escondido y vale lo de fábrica; lo guardado se lee sin romper nada. */
    @Test fun opcionesQuitadas_valenLoDeFabrica() {
        // Formato de la fecha, separada del borde y opacidad del logo: al dibujar, los de fábrica.
        val viejo = PdfSettings(stamp = true, markDateFmt = "T", markMargin = false, markLogoAlpha = 40, markLogo = true)
        assertEquals(Stamp.lines(t, foto, "Obra", PdfSettings(stamp = true), about), Stamp.lines(t, foto, "Obra", viejo, about))
        listOf("ISO", "MDY", "DOT", "LONG", "SYS", "", "raro").forEach {
            assertEquals(it, "12/12/2026 08:05", Stamp.lines(t, foto, "Obra", PdfSettings(stamp = true, markDateFmt = it)).first())
        }
        val st = Stamp.style(viejo)
        assertTrue(st.margin); assertEquals(100, st.logoAlpha); assertEquals(PdfSettings().markLogoSize, st.logoSize)
        // Lo que sigue: la hora de 12 horas.
        val doce = Stamp.lines(t, foto, "Obra", PdfSettings(stamp = true, markDesign = MarkDesign(clock = "12").encode())).first()
        assertTrue(doce, doce.startsWith("12/12/2026 8:05"))
        // La huella no cambia por la actualización (las opciones guardadas siguen en ella hasta que se cambien).
        assertEquals(Sync.settingsKey(PdfSettings()) + "|markDateFmt=T|markMargin=false|markLogo=true|markLogoAlpha=40", Sync.settingsKey(viejo.copy(stamp = false)))
        // Cámara: balance de blancos, resolución, sonido y espejo de la frontal, de fábrica; lo demás se conserva.
        val o = CamOpts(flash = "AUTO", timer = 3, grid = true, wb = "DAY", mirror = true, touchShoot = true, compass = false, aspect = "16:9",
            res = "2", uhd = true, uhdBlocked = setOf("2"), videoQ = "HD", audio = false, sound = false)
        assertEquals(o.copy(wb = "AUTO", mirror = false, res = "MAX", sound = true), o.kept())
        assertEquals(CamOpts(), CamOpts().kept())
    }

    @Test fun datosDeLaCamara_siguenSoloEnElMismoInforme() {
        CamFields.put(7, CamShot("Muro", "K0+100", "nota"))
        assertEquals(CamShot("Muro", "K0+100", "nota"), CamFields.of(7))
        assertEquals(CamShot(), CamFields.of(8))
        CamFields.put(8, CamShot(station = "K0+200"))
        assertEquals(CamShot(), CamFields.of(7))
    }
}
