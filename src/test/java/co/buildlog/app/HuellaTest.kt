package co.buildlog.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Congela la huella de sincronización de la 0.16.0: el texto completo de [Sync.settingsKey] y de [Sync.itemKey], y el SHA-256
 * de [Sync.fingerprint] para un informe fijo. FieldRulesTest, AnnGeomTest y MarkTest prueban qué la cambia y qué no; aquí va el
 * texto exacto, para que la cámara nueva (que reemplaza las opciones «mark*»), el esquema y las carpetas no la muevan sin querer.
 *
 * Si una de estas falla, al actualizar la app se volverían a subir todos los informes y Dropbox los duplicaría con «(1)».
 * No se regenera con una opción: si el cambio es a propósito (y se aceptó re-subir todo), se copia a mano el texto nuevo que
 * muestra la falla. Ver la guía de pruebas del proyecto, «Pruebas que congelan lo de hoy».
 */
class HuellaTest {
    /** Lo que da la 0.16.0 con todo de fábrica: el mismo texto de la 1.3 (lo de después de pageTotal no cuenta). */
    private val fabrica = "PdfSettings(paper=A4, portrait=false, cover=true, quality=ESTANDAR, dpi=150, jpeg=70, texts=true, photos=true, " +
        "notes=true, noEmoji=false, layout=FOUR, table=true, pageTotal=true)"

    @Test fun opcionesDeFabrica() {
        assertEquals(fabrica, Sync.settingsKey(PdfSettings()))
    }

    /** Solo opciones de la 1.3 (antes de photoNumber): cambia la primera parte y no se agrega nada. */
    @Test fun opcionesDeLa13Cambiadas() {
        val s = PdfSettings(paper = "CARTA", portrait = true, cover = false, quality = "PERSONALIZADA", dpi = 220, jpeg = 80,
            texts = false, noEmoji = true, layout = "GRID", table = false, pageTotal = false)
        assertEquals("PdfSettings(paper=CARTA, portrait=true, cover=false, quality=PERSONALIZADA, dpi=220, jpeg=80, texts=false, " +
            "photos=true, notes=true, noEmoji=true, layout=GRID, table=false, pageTotal=false)", Sync.settingsKey(s))
    }

    /** Opciones de la 1.4 a la 2.4 (photoNumber…findingsTable): «+» y la cola hasta findingsTable; etiquetas recortadas. */
    @Test fun opcionesDeLa14ALa24Cambiadas() {
        val s = PdfSettings(photoNumber = false, photoDate = true, photoLabel = " Registro ", stationLabel = "PR", photoGps = true,
            stamp = true, stampGps = false, pairs = false, findingsTable = false)
        assertEquals(fabrica + "+false, photoTitle=true, photoDate=true, photoLabel=Registro, stationLabel=PR, photoStation=true, " +
            "photoGps=true, stamp=true, stampDate=true, stampGroup=true, stampStation=true, stampGps=false, pairs=false, findingsTable=false)",
            Sync.settingsKey(s))
    }

    /** Solo opciones de la marca (2.6), lo demás de fábrica: la huella de la 1.3 y «|nombre=valor» en el orden de markExtras. */
    @Test fun soloOpcionesDeLaMarca() {
        val s = PdfSettings(markAddress = false, markText = "Contrato 123", markColor = "Y")
        assertEquals("$fabrica|markAddress=false|markText=Contrato 123|markColor=Y", Sync.settingsKey(s))
    }

    /** Todo junto: opciones viejas, de la 1.4-2.4 y muchas de la marca (las que la cámara nueva va a reemplazar). */
    @Test fun opcionesDeTodasLasEpocasJuntas() {
        val s = PdfSettings(paper = "OFICIO", layout = "TWO", photoTitle = false, stationLabel = "Ubicación", stamp = true,
            markReport = true, markTags = true, markPerson = true, markCompany = true, markHeading = true, markNumber = true,
            markCustom = true, markText = "Interventoría", markDateFmt = "T", markOrder = "GPS,DATE", markPos = "TL", markSize = "XL",
            markBg = "W", markBgAlpha = 0, markMargin = false, markLogo = true, markLogoSize = "L", markLogoAlpha = 50)
        assertEquals("PdfSettings(paper=OFICIO, portrait=false, cover=true, quality=ESTANDAR, dpi=150, jpeg=70, texts=true, photos=true, " +
            "notes=true, noEmoji=false, layout=TWO, table=true, pageTotal=true)+true, photoTitle=false, photoDate=false, photoLabel=Foto, " +
            "stationLabel=Ubicación, photoStation=true, photoGps=false, stamp=true, stampDate=true, stampGroup=true, stampStation=true, " +
            "stampGps=true, pairs=true, findingsTable=true)" +
            "|markReport=true|markTags=true|markPerson=true|markCompany=true|markHeading=true|markNumber=true|markCustom=true" +
            "|markText=Interventoría|markDateFmt=T|markOrder=GPS,DATE|markPos=TL|markSize=XL|markBg=W|markBgAlpha=0|markMargin=false" +
            "|markLogo=true|markLogoSize=L|markLogoAlpha=50", Sync.settingsKey(s))
    }

    // ---------- elementos e informe ----------
    private val antes = ItemE(id = 20, reportId = 3, position = 1, type = "photo", title = "Sumidero tapado", photo = "a.jpg", filter = "DOC",
        createdAt = 1_765_000_000_000)
    /** Una foto con todos los campos que cuentan en la huella. */
    private val despues = ItemE(id = 21, reportId = 3, position = 4, type = "photo", title = "Sumidero limpio", photo = "b.jpg",
        note = "Se retiró el lodo", ann = "[{\"t\":\"r\"}]", fullPage = true, createdAt = 1_765_100_000_000, station = "K0+120",
        lat = 4.6097, lon = -74.0817, beforeId = 20, status = Finding.CLOSED, filter = "BW", kind = "SST|Uso de EPP",
        heading = 45.5, alt = 2640.0, address = "Cra 9 # 5-20")
    private val seccion = ItemE(id = 8, reportId = 3, position = 0, type = "text", title = "Avance de obra", body = "Se fundió la placa.",
        status = Finding.PROGRESS, layout = "TWO")
    private val deTexto = ItemE(id = 9, reportId = 3, position = 2, type = "photo", title = "Placa", photo = "c.jpg", parentId = 8)
    private val tabla = ItemE(id = 10, reportId = 3, position = 3, type = "table", title = "Lista de chequeo",
        body = "{\"c\":[\"Aspecto\",\"Cumple\"],\"r\":[[\"Casco\",\"Sí\"]]}")

    @Test fun huellaDeElementos() {
        assertEquals("21|4|photo|Sumidero limpio||Se retiró el lodo|b.jpg|[{\"t\":\"r\"}]|full|st=K0+120|gps=4.6097,-74.0817|hz=CERRADO" +
            "|fil=BW|tipo=SST|Uso de EPP|dir=Cra 9 # 5-20|alt=2640.0|rumbo=45.5|antes=20:a.jpg:[]:DOC", Sync.itemKey(despues, antes))
        // El «antes» ya no existe: queda su id y «null».
        assertEquals("21|4|photo|Sumidero limpio||Se retiró el lodo|b.jpg|[{\"t\":\"r\"}]|full|st=K0+120|gps=4.6097,-74.0817|hz=CERRADO" +
            "|fil=BW|tipo=SST|Uso de EPP|dir=Cra 9 # 5-20|alt=2640.0|rumbo=45.5|antes=20:null:null", Sync.itemKey(despues, null))
        assertEquals("8|0|text|Avance de obra|Se fundió la placa.|||[]|hz=EN_PROCESO|dis=TWO", Sync.itemKey(seccion, null))
        assertEquals("9|2|photo|Placa|||c.jpg|[]|en=8", Sync.itemKey(deTexto, null))
        assertEquals("10|3|table|Lista de chequeo|{\"c\":[\"Aspecto\",\"Cumple\"],\"r\":[[\"Casco\",\"Sí\"]]}|||[]", Sync.itemKey(tabla, null))
    }

    /** Un «antes» que es un texto sale con su primera foto: anotar esa foto cambia la huella; sin fotos, como antes (0.23). */
    @Test fun antesQueEsTexto_miraSuPrimeraFoto() {
        val r = ReportE(id = 3, groupId = 1, title = "Informe", createdAt = 1L)
        val texto = ItemE(id = 30, reportId = 2, position = 0, type = "text", title = "Zanja")
        val f1 = ItemE(id = 31, reportId = 2, position = 1, type = "photo", photo = "z1.jpg", parentId = 30)
        val f2 = ItemE(id = 32, reportId = 2, position = 0, type = "photo", photo = "z0.jpg", parentId = 30)
        val despues = ItemE(id = 40, reportId = 3, position = 0, type = "photo", photo = "d.jpg", beforeId = 30)
        fun fp(vararg l: ItemE) = Sync.fingerprint("P", r, listOf(despues), PdfSettings(), l.associateBy { it.id })
        val base = fp(texto, f1, f2)
        assertNotEquals(base, fp(texto, f1, f2.copy(ann = "[{\"t\":\"r\"}]"))) // la primera por posición
        assertEquals(base, fp(texto, f1.copy(ann = "[{\"t\":\"r\"}]"), f2))
        // Sin fotos: la huella de siempre (la del texto).
        assertEquals(Sync.fingerprint("P", r, listOf(despues), PdfSettings(), mapOf(30L to texto)), fp(texto))
        assertTrue(Sync.itemKey(despues, texto).endsWith("|antes=30::[]"))
        // Revisión final 0.23: un informe que estaba al día con la huella de la 0.22 (el texto, no su foto) no se vuelve a subir
        // (Dropbox lo repetiría con «(1)»); con un cambio de verdad, sí.
        val lookup = listOf(texto, f1, f2).associateBy { it.id }
        val de022 = Sync.fingerprint("P", r, listOf(despues), PdfSettings(), lookup, textBefore = false)
        assertNotEquals(base, de022)
        val old = { t: Boolean -> Sync.fingerprint("P", r, listOf(despues), PdfSettings(), lookup, tags = t, textBefore = false) }
        assertTrue(Sync.adoptedAny(de022, base, old))
        val cambiado = Sync.fingerprint("P", r, listOf(despues.copy(note = "otra")), PdfSettings(), lookup)
        assertFalse(Sync.adoptedAny(de022, cambiado) { t ->
            Sync.fingerprint("P", r, listOf(despues.copy(note = "otra")), PdfSettings(), lookup, tags = t, textBefore = false) })
    }

    /**
     * El SHA-256 de un informe fijo. Los textos de arriba ya congelan sus partes: si solo falla esta, cambió cómo se juntan
     * (separadores, orden, portada, carpeta, título o fecha del informe).
     */
    @Test fun huellaDelInforme() {
        val r = ReportE(id = 3, groupId = 1, title = "Informe semanal", createdAt = 1_765_000_000_000, coverId = 21, tags = "SST")
        val items = listOf(seccion, antes, deTexto, tabla, despues)
        val lookup = mapOf(20L to antes)
        // Calculados aparte (Python, con el texto armado a mano): carpeta, título, fecha, opciones y «portada=21» separados por
        // U+0001, y cada elemento después de U+0002. El 2026-12-15 cambió solo el nombre del proyecto de ejemplo (el código de la
        // huella no se tocó y pasaba con el nombre anterior): estos dos valores son los de ese mismo cálculo con el nombre nuevo.
        assertEquals("70b6a844f97c021a5389a186b3eb314efce26884c0c0ac4c6ec23308b120ddfb",
            Sync.fingerprint("PROYECTO CRA 9", r, items, PdfSettings(), lookup))
        assertEquals("a47f7fcec0ce7cc4cfacf2a79c32acbca7bb34ee8b781f66fff62f3a96bde733",
            Sync.fingerprint("PROYECTO CRA 9", r, items, PdfSettings(stamp = true, markTitle = true, markPos = "TL"), lookup))
        // Los componentes solo cuentan si salen en la marca (auditoría 2026-12-14): corregir «SST» vuelve a subir el informe.
        val otro = r.copy(tags = "AMB")
        assertEquals(Sync.fingerprint("PROYECTO CRA 9", r, items, PdfSettings(), lookup), Sync.fingerprint("PROYECTO CRA 9", otro, items, PdfSettings(), lookup))
        val conTags = PdfSettings(stamp = true, markTags = true)
        assertNotEquals(Sync.fingerprint("PROYECTO CRA 9", r, items, conTags, lookup), Sync.fingerprint("PROYECTO CRA 9", otro, items, conTags, lookup))
        // Al actualizar a la 0.18.1, el que ya estaba al día (con la huella sin componentes) no se vuelve a subir; uno cambiado, sí.
        val antes018 = Sync.fingerprint("PROYECTO CRA 9", r, items, conTags, lookup, tags = false)
        assertEquals(Sync.fingerprint("PROYECTO CRA 9", r.copy(tags = ""), items, conTags, lookup), antes018)
        val nueva = Sync.fingerprint("PROYECTO CRA 9", r, items, conTags, lookup)
        assertTrue(Sync.adopted(antes018, nueva) { antes018 })
        assertFalse(Sync.adopted("otra", nueva) { antes018 })
        assertFalse(Sync.adopted(null, nueva) { antes018 })
        assertFalse(Sync.adopted(nueva, nueva) { antes018 })
    }
}
