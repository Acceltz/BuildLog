package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/**
 * Etapa 2 («Nube»): las rutas nuevas en Dropbox. Lo nuevo va a /<proyecto>/Informes·Planos·Videos/<ingeniero>/; lo ya subido no se
 * mueve, y la nueva versión de un informe va a la misma carpeta con que se subió (la de antes, /<proyecto>/<ingeniero>/, si se
 * subió antes de la etapa 2). Nadie puede salirse del proyecto. Las reglas viejas siguen en TeamRulesTest.
 */
class NubeRutasTest {
    @Test fun carpetasPorTipo() {
        assertEquals("/PROYECTO CRA 9/Informes/Juan", TeamRules.folder("PROYECTO CRA 9", TeamRules.REPORTS, "Juan"))
        assertEquals("/PROYECTO CRA 9/Planos/Juan", TeamRules.folder("PROYECTO CRA 9", TeamRules.PLANS, "Juan"))
        assertEquals("/PROYECTO CRA 9/Videos/Ing. Peña Núñez", TeamRules.folder("PROYECTO CRA 9", TeamRules.VIDEOS, "Ing. Peña Núñez"))
        assertEquals("/P/Informes/ingeniero", TeamRules.folder("P", TeamRules.REPORTS, "  "))
    }

    @Test fun laCarpetaDeAntes_noCambia() {
        // Es la de TeamRules.uploadPath (congelada en TeamRulesTest.ruta_normal).
        assertEquals("/PROYECTO CRA 9/Juan", TeamRules.oldFolder("PROYECTO CRA 9", "Juan"))
        assertEquals(TeamRules.uploadPath("PROYECTO CRA 9", "Juan", "Informe diario", "2026-12-11 1800"),
            TeamRules.reportPath(TeamRules.oldFolder("PROYECTO CRA 9", "Juan"), "Informe diario", "2026-12-11 1800"))
    }

    @Test fun archivoDelInforme() {
        assertEquals("/P/Informes/Juan/Informe diario - 2026-12-11 1800.pdf",
            TeamRules.reportPath("/P/Informes/Juan", "Informe diario", "2026-12-11 1800"))
        assertEquals("/P/Informes/Juan/Obra AB - s.pdf", TeamRules.reportPath("/P/Informes/Juan", "Obra A/B", "s"))
    }

    // ---------- a qué carpeta va cada informe ----------

    @Test fun informeNuevo_vaAInformes() {
        assertEquals("/P/Informes/Juan", TeamRules.reportFolder("P", "Juan", saved = null, before = false))
    }

    @Test fun informeSubidoAntesDeLaEtapa2_sigueEnLaCarpetaDeAntes() {
        // Tiene huella (se subió) pero no carpeta guardada: se subió con la estructura vieja, y ahí sigue su nueva versión.
        assertEquals("/P/Juan", TeamRules.reportFolder("P", "Juan", saved = null, before = true))
    }

    @Test fun informeConCarpetaGuardada_vuelveAEsaCarpeta() {
        assertEquals("/P/Informes/Juan", TeamRules.reportFolder("P", "Juan", "/P/Informes/Juan", before = true))
        assertEquals("/P/Juan", TeamRules.reportFolder("P", "Juan", "/P/Juan", before = true))
        // El ingeniero cambió su nombre: el informe sigue en la carpeta con que se subió.
        assertEquals("/P/Informes/Juan", TeamRules.reportFolder("P", "Juan Pérez", "/P/Informes/Juan", before = true))
    }

    @Test fun elProyectoCambioDeNombre_seConservaElRestoDeLaCarpeta() {
        // El administrador corrigió la escritura, o el proyecto se vinculó a otra carpeta: cambia solo el proyecto.
        assertEquals("/Proyecto Cra 9/Juan", TeamRules.reportFolder("Proyecto Cra 9", "Juan", "/PROYECTO CRA 9/Juan", before = true))
        assertEquals("/CRA 9 TRAMO 1/Informes/Juan", TeamRules.reportFolder("CRA 9 TRAMO 1", "Juan", "/PROYECTO CRA 9/Informes/Juan", before = true))
    }

    @Test fun carpetaGuardadaRara_noSaleDelProyecto() {
        for (bad in listOf("", "/", "P", "/P", "/P/", "/P/../Otro", "/P/./x", "/P/Informes/../../x", "P/Informes/Juan", "/P/a\\b",
            "/P/Informes/Juan/x/y", "/P//Juan", "/P/ Juan", "/P/.oculto")) {
            val f = TeamRules.reportFolder("Q", "Juan", bad, before = false)
            assertEquals("«$bad» → $f", "/Q/Informes/Juan", f)
        }
        assertEquals("/Q/Juan", TeamRules.reportFolder("Q", "Juan", "/P/../x", before = true))
    }

    @Test fun ingenieroMalicioso_noSaleDelProyecto() {
        for (m in listOf("../../otro", "..", "/", "a/b", "C:\\x", ".", " . ", "../PROYECTO X")) {
            for (kind in listOf(TeamRules.REPORTS, TeamRules.PLANS, TeamRules.VIDEOS)) {
                val parts = TeamRules.folder("P", kind, m).split("/")
                assertEquals("«$m»", 4, parts.size)
                assertEquals("P", parts[1]); assertEquals(kind, parts[2])
                assertFalse("«$m»", parts.drop(1).any { it == ".." || it == "." || it.isBlank() })
            }
        }
    }

    // ---------- planos y videos ----------

    @Test fun nombreDelPlano_llevaNumeroTituloYRevision() {
        assertEquals("JP-003 - Andén norte - Rev 1", TeamRules.planName("JP-003", "Andén norte", 1))
        assertEquals("Andén norte - Rev 2", TeamRules.planName("", "Andén norte", 2))
        assertEquals("JP-003 - Rev 12", TeamRules.planName("JP-003", "  ", 12))
        assertEquals("Plano - Rev 1", TeamRules.planName("", "", 1))
        // Lo que no puede ir en un nombre de archivo se quita.
        assertEquals("JP-1 - AB c - Rev 1", TeamRules.planName("JP-1", "A/B: c", 1))
    }

    @Test fun nombreDelPlano_largo_conservaLaRevision() {
        val n = TeamRules.planName("JP-003", "x".repeat(300), 7)
        assertTrue(n, n.endsWith(" - Rev 7"))
        assertTrue(n, n.length <= 80)
    }

    @Test fun rutaDelVideo() {
        assertEquals("/P/Videos/Juan/BuildLog_20261213_150000_123.mp4", TeamRules.videoPath("P", "Juan", "BuildLog_20261213_150000_123.mp4"))
        assertEquals("/P/Videos/Juan/video.mp4", TeamRules.videoPath("P", "Juan", "../"))
        assertEquals("/P/Videos/Juan/clip.mp4", TeamRules.videoPath("P", "Juan", "clip"))
        val parts = TeamRules.videoPath("P", "../x", "../../a.mp4").split("/")
        assertEquals(5, parts.size)
        assertFalse(parts.contains(".."))
    }

    // ---------- avisos ----------

    @Test fun mensaje_comoAntesSinPlanosNiVideos() {
        assertEquals("Todo al día", TeamRules.message(TeamRules.Summary()))
        assertEquals(TeamRules.message(3, 2, listOf("Vieja"), listOf("Carrera 9")),
            TeamRules.message(TeamRules.Summary(reports = 3, created = 2, orphans = listOf("Vieja"), unlinked = listOf("Carrera 9"))))
    }

    @Test fun mensaje_dicePlanosYVideos() {
        assertEquals("Se subieron 2 informes, 1 plano y 3 videos", TeamRules.message(TeamRules.Summary(reports = 2, plans = 1, videos = 3)))
        assertEquals("Se subió 1 plano", TeamRules.message(TeamRules.Summary(plans = 1)))
        assertEquals("Se subieron 1 informe y 1 video", TeamRules.message(TeamRules.Summary(reports = 1, videos = 1)))
    }

    @Test fun mensaje_diceQueFaltaYPorQue() {
        val wifi = TeamRules.message(TeamRules.Summary(videoWifi = 2))
        assertFalse("no dice «al día» si faltan videos", wifi.contains("al día"))
        assertTrue(wifi, wifi.contains("2 videos esperan Wi‑Fi"))
        val half = TeamRules.message(TeamRules.Summary(reports = 1, videoHalf = 1))
        assertTrue(half, half.startsWith("Se subió 1 informe · "))
        assertTrue(half, half.contains("1 video a medias"))
        val loose = TeamRules.message(TeamRules.Summary(plansLoose = 1, videosLoose = 2))
        assertTrue(loose, loose.contains("1 plano emitido sin proyecto") && loose.contains("2 videos sin proyecto"))
        assertTrue(TeamRules.message(TeamRules.Summary(unreadable = 1)).contains("1 video no se pudo leer"))
    }
}
