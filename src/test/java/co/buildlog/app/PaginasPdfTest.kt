package co.buildlog.app

import co.buildlog.app.ui.PdfPages
import co.buildlog.app.ui.PdfPages.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

/** 0.22: el esquema de páginas de «PDF del informe» (lo que saldrá antes de generar), sin Android. */
class PaginasPdfTest {
    private fun kinds(p: List<PdfPages.Page>) = p.map { it.kind }

    @Test fun portadaTextosYFotos() {
        val p = PdfPages.estimate(cover = true, texts = 3, photos = 8, layout = "TWO")
        assertEquals(listOf(Kind.COVER, Kind.TEXT, Kind.PHOTOS, Kind.PHOTOS, Kind.PHOTOS, Kind.PHOTOS), kinds(p))
    }

    @Test fun sinPortadaNoHayPaginaDePortada() {
        val p = PdfPages.estimate(cover = false, texts = 1, photos = 1, layout = "FOUR")
        assertEquals(listOf(Kind.TEXT, Kind.PHOTOS), kinds(p))
    }

    @Test fun losTextosSeJuntanEnUnaPagina() {
        assertEquals(1, PdfPages.estimate(false, texts = PdfPages.TEXTS_PER_PAGE, photos = 0, layout = "FOUR").size)
        assertEquals(2, PdfPages.estimate(false, texts = PdfPages.TEXTS_PER_PAGE + 1, photos = 0, layout = "FOUR").size)
    }

    @Test fun fotosPorPaginaUnoDosCuatroYSeis() {
        fun photoPages(layout: String) = PdfPages.estimate(false, texts = 0, photos = 12, layout = layout).count { it.kind == Kind.PHOTOS }
        assertEquals(12, photoPages("FULL"))
        assertEquals(6, photoPages("TWO"))
        assertEquals(3, photoPages("FOUR"))
        assertEquals(3, photoPages("GRID"))
        assertEquals(6, photoPages("SIDE"))
        assertEquals(4, photoPages("THREE"))
        // el diseño de 6 por página, si algún día existe, se pide por número
        assertEquals(2, PdfPages.photoPages(12, 6))
    }

    @Test fun laUltimaPaginaDeFotosPuedeQuedarMediaVacia() {
        val p = PdfPages.estimate(false, texts = 0, photos = 5, layout = "FOUR")
        assertEquals(2, p.size)
        assertEquals(4, p[0].photos); assertEquals(1, p[1].photos); assertEquals(4, p[1].slots)
    }

    @Test fun informeVacioTieneUnaPagina() {
        assertEquals(listOf(Kind.BLANK), kinds(PdfPages.estimate(false, 0, 0, "FOUR")))
        // con portada, la portada es esa página
        assertEquals(listOf(Kind.COVER), kinds(PdfPages.estimate(true, 0, 0, "FOUR")))
    }

    @Test fun tablaDeHallazgosAlFinalSoloSiHayHallazgos() {
        assertEquals(Kind.FINDINGS, PdfPages.estimate(false, 0, 2, "FOUR", findings = 1, findingsTable = true).last().kind)
        assertEquals(1, PdfPages.estimate(false, 0, 2, "FOUR", findings = 0, findingsTable = true).size)
        assertEquals(1, PdfPages.estimate(false, 0, 2, "FOUR", findings = 3, findingsTable = false).size)
    }

    @Test fun losPlanosVanCadaUnoEnSuPagina() {
        assertEquals(2, PdfPages.estimate(false, 0, 0, "FOUR", plans = 2).count { it.kind == Kind.PLAN })
    }

    @Test fun desdeLosElementosYLasOpciones() {
        val items = listOf(
            ItemE(reportId = 1, position = 0, type = "text", title = "Resumen"),
            ItemE(reportId = 1, position = 1, type = "photo", photo = "a.jpg", status = "ABIERTO"),
            ItemE(reportId = 1, position = 2, type = "photo", photo = "b.jpg"),
            ItemE(reportId = 1, position = 3, type = "table"),
        )
        val s = PdfSettings(layout = "TWO", cover = true, findingsTable = true)
        assertEquals(listOf(Kind.COVER, Kind.TEXT, Kind.PHOTOS, Kind.FINDINGS), kinds(PdfPages.of(items, s)))
        // sin fotos en el PDF, no hay páginas de fotos ni hallazgos de fotos
        val sinFotos = PdfPages.of(items, s.copy(photos = false))
        assertEquals(listOf(Kind.COVER, Kind.TEXT), kinds(sinFotos))
    }

    @Test fun elTextoDelNumeroDePaginas() {
        assertEquals("1 página", PdfPages.count(1, exact = true))
        assertEquals("9 páginas", PdfPages.count(9, exact = true))
        assertEquals("unas 9 páginas", PdfPages.count(9, exact = false))
    }

    @Test fun loQueDiceLaSubida() {
        assertEquals(true, PdfPages.uploaded("Subido a Dropbox: Informes / Ana"))
        assertEquals(true, PdfPages.uploaded("Este informe ya está en Dropbox, en Obra Norte"))
        assertEquals(false, PdfPages.uploaded("Sin conexión con Dropbox: timeout"))
        assertEquals(false, PdfPages.uploaded("Este teléfono no está en un equipo de Dropbox. Únete en Configuración."))
        assertEquals("Informes/Ana", PdfPages.uploadedWhere("Subido a Dropbox: Informes / Ana"))
        assertEquals("Obra Norte", PdfPages.uploadedWhere("Este informe ya está en Dropbox, en Obra Norte"))
    }

    @Test fun elAvisoDeSimbolos() {
        val one = "El PDF no puede mostrar estos signos y los dejó por fuera: ☺ (en «Resumen»). Si son importantes, escríbelos con letras."
        val three = "El PDF no puede mostrar estos signos y los dejó por fuera: ☺ ☻ ♥ (en «Resumen»). Si son importantes, escríbelos con letras."
        val many = "El PDF no puede mostrar estos signos y los dejó por fuera: ☺ ☻ ♥ ♦ ♣ ♠ ★ ☆ ✿ ❀ … (en «A»). Si son importantes, escríbelos con letras."
        assertEquals("1 símbolo no sale: ver cuál", PdfPages.noticeLabel(one))
        assertEquals("3 símbolos no salen: ver cuáles", PdfPages.noticeLabel(three))
        assertEquals("Más de 10 símbolos no salen: ver cuáles", PdfPages.noticeLabel(many))
        assertEquals("El PDF tiene avisos: ver", PdfPages.noticeLabel(three + "\nEl texto de «A» no cupo junto a la foto y salió cortado con «…». Acórtalo."))
        assertEquals(null, PdfPages.noticeLabel(null))
        assertEquals(null, PdfPages.noticeLabel(" "))
    }

    @Test fun cuandoSubeSolaLaHoja() {
        assertEquals(true, PdfPages.autoUpload(fromGenerate = true, fresh = true, plain = true, linked = true, online = true))
        // vista previa o PDF que ya estaba
        assertEquals(false, PdfPages.autoUpload(fromGenerate = false, fresh = true, plain = true, linked = true, online = true))
        // el PDF no es el del informe de ahora: sería una copia de más
        assertEquals(false, PdfPages.autoUpload(true, fresh = false, plain = true, linked = true, online = true))
        assertEquals(false, PdfPages.autoUpload(true, true, plain = false, linked = true, online = true))
        assertEquals(false, PdfPages.autoUpload(true, true, true, linked = false, online = true))
        assertEquals(false, PdfPages.autoUpload(true, true, true, true, online = false))
    }
}
