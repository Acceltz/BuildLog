package co.buildlog.app

import co.buildlog.app.TeamRules.Group
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.text.Normalizer

/**
 * Escenarios de proyectos y obras: nombres iguales, parecidos, renombrados, borrados, duplicados, raros.
 * Regla de oro que se verifica en todos: ante la duda NO se vincula (mejor no subir que subir a la obra equivocada).
 */
class TeamRulesTest {
    private fun g(id: Long, name: String) = Group(id, name)
    private fun plan(projects: List<String>, groups: List<Group> = emptyList(), links: Map<Long, String> = emptyMap(), ignored: Set<String> = emptySet()) =
        TeamRules.plan(projects, groups, links, ignored)

    // ---------- comparación de nombres ----------

    @Test fun norm_igualaTildesMayusculasYEspacios() {
        assertEquals("puente fontibon", TeamRules.norm("  Puente   FONTIBÓN "))
        assertEquals(TeamRules.norm("Fontibón"), TeamRules.norm(Normalizer.normalize("Fontibón", Normalizer.Form.NFD)))
        assertEquals("pena", TeamRules.norm("Peña"))
        assertEquals("obra 1", TeamRules.norm("Obra\t1"))
    }

    @Test fun norm_noIgualaNumerosNiPuntuacion() {
        assertNotEquals(TeamRules.norm("Cra 9"), TeamRules.norm("Cra 90"))
        assertNotEquals(TeamRules.norm("Cra 9"), TeamRules.norm("Cra 8A"))
        assertNotEquals(TeamRules.norm("Cra 9"), TeamRules.norm("Cra 9."))
        assertNotEquals(TeamRules.norm("Cra 9"), TeamRules.norm("Cra-8"))
    }

    // ---------- proyectos nuevos ----------

    @Test fun proyectoNuevoSinObras_creaObra() {
        val p = plan(listOf("PROYECTO CRA 9"))
        assertEquals(listOf("PROYECTO CRA 9"), p.create)
        assertTrue(p.link.isEmpty())
    }

    @Test fun obraLocalConMismoNombre_seVincula() {
        val p = plan(listOf("PROYECTO CRA 9"), listOf(g(1, "PROYECTO CRA 9")))
        assertEquals(mapOf(1L to "PROYECTO CRA 9"), p.link)
        assertTrue(p.create.isEmpty())
    }

    @Test fun obraLocalConOtrasMayusculasTildesYEspacios_seVincula() {
        assertEquals(mapOf(1L to "PROYECTO CRA 9"), plan(listOf("PROYECTO CRA 9"), listOf(g(1, "Proyecto Cra 9"))).link)
        assertEquals(mapOf(1L to "Puente Fontibón"), plan(listOf("Puente Fontibón"), listOf(g(1, " puente  fontibon "))).link)
    }

    @Test fun nombresParecidosPeroDistintos_nuncaSeVinculan() {
        val parecidos = listOf("Cra 9", "PROYECTO CRA 90", "PROYECTO CRA 9A", "PROYECTO CRA 9 - frente 2",
            "PROYECTO CRA 9.", "PROYECTO-CRA-9", "PROYECTO CRA 7", "PROY CRA 9", "CRA 9 PROYECTO", "Carrera 9")
        for ((i, n) in parecidos.withIndex()) {
            val p = plan(listOf("PROYECTO CRA 9"), listOf(g(i + 1L, n)))
            assertTrue("«$n» no debe vincularse con «PROYECTO CRA 9»", p.link.isEmpty())
            assertEquals("para «$n» se crea una obra nueva", listOf("PROYECTO CRA 9"), p.create)
        }
    }

    @Test fun otroIngenieroCreoLaObraConOtroNombre_quedaSinVincularYSeCreaLaDelProyecto() {
        // El ingeniero ya tenía «Carrera 9 Bogotá»; el administrador creó la carpeta «PROYECTO CRA 9».
        val p = plan(listOf("PROYECTO CRA 9"), listOf(g(7, "Carrera 9 Bogotá")))
        assertFalse(7L in p.link)
        assertEquals(listOf("PROYECTO CRA 9"), p.create)
    }

    @Test fun dosObrasLocalesConElMismoNombre_noSeEscogeNinguna() {
        val p = plan(listOf("Obra A"), listOf(g(1, "Obra A"), g(2, "Obra A")))
        assertTrue(p.link.isEmpty())
        assertEquals(listOf("Obra A"), p.create)
        val q = plan(listOf("Obra A"), listOf(g(1, "obra a"), g(2, "OBRA A")))
        assertTrue(q.link.isEmpty())
    }

    @Test fun dosObrasUnaExactaYOtraParecida_ganaLaExacta() {
        val p = plan(listOf("Obra A"), listOf(g(1, "OBRA A"), g(2, "Obra A")))
        assertEquals(mapOf(2L to "Obra A"), p.link)
    }

    @Test fun carpetasQueSoloDifierenEnTildes_soloValeElNombreExacto() {
        val projects = listOf("Puente Fontibón", "Puente Fontibon")
        val p = plan(projects, listOf(g(1, "Puente Fontibon")))
        assertEquals(mapOf(1L to "Puente Fontibon"), p.link)
        assertEquals(listOf("Puente Fontibón"), p.create)
        // Sin coincidencia exacta no se adivina: se crean las dos obras.
        val q = plan(projects, listOf(g(1, "PUENTE FONTIBON")))
        assertTrue(q.link.isEmpty())
        assertEquals(projects, q.create)
    }

    @Test fun nombresConSimbolosYEmojis_seVinculanSiSonIguales() {
        val n = "Obra #45 (Etapa 2) – Fase ñ 🚧"
        assertEquals(mapOf(1L to n), plan(listOf(n), listOf(g(1, n))).link)
    }

    @Test fun variosProyectosALaVez() {
        val p = plan(listOf("A", "B", "C"), listOf(g(1, "b"), g(2, "Z")))
        assertEquals(mapOf(1L to "B"), p.link)
        assertEquals(listOf("A", "C"), p.create)
    }

    // ---------- obras ya vinculadas ----------

    @Test fun yaVinculada_noHaceNada() {
        val p = plan(listOf("PROYECTO CRA 9"), listOf(g(1, "lo que sea")), mapOf(1L to "PROYECTO CRA 9"))
        assertTrue(p.link.isEmpty() && p.create.isEmpty() && p.respell.isEmpty() && p.orphans.isEmpty())
    }

    @Test fun otraObraConElNombreDeUnProyectoYaVinculado_noSeVincula() {
        val p = plan(listOf("PROYECTO CRA 9"), listOf(g(1, "Mi obra"), g(2, "PROYECTO CRA 9")), mapOf(1L to "PROYECTO CRA 9"))
        assertTrue(p.link.isEmpty() && p.create.isEmpty())
    }

    @Test fun administradorCambiaMayusculasOTildes_laObraLoSigue() {
        val p = plan(listOf("Proyecto Cra 9"), listOf(g(1, "x")), mapOf(1L to "PROYECTO CRA 9"))
        assertEquals(mapOf(1L to "Proyecto Cra 9"), p.respell)
        assertTrue(p.orphans.isEmpty() && p.create.isEmpty())
    }

    @Test fun administradorRenombraConOtroNombre_quedaHuerfanaYNoSeAdivina() {
        val p = plan(listOf("CRA 9 TRAMO 1"), listOf(g(1, "PROYECTO CRA 9")), mapOf(1L to "PROYECTO CRA 9"))
        assertEquals(listOf(1L), p.orphans)
        assertTrue(p.link.isEmpty())
        assertEquals(listOf("CRA 9 TRAMO 1"), p.create)
    }

    @Test fun administradorBorraLaCarpeta_quedaHuerfana() {
        val p = plan(emptyList(), listOf(g(1, "PROYECTO CRA 9")), mapOf(1L to "PROYECTO CRA 9"))
        assertEquals(listOf(1L), p.orphans)
        assertTrue(p.create.isEmpty())
    }

    @Test fun renombradoAmbiguo_quedaHuerfana() {
        val p = plan(listOf("Puente Fontibón", "PUENTE FONTIBON"), listOf(g(1, "x")), mapOf(1L to "Puente Fontibon"))
        assertEquals(listOf(1L), p.orphans)
    }

    @Test fun huerfanaNoSeReusaParaOtroProyecto() {
        val p = plan(listOf("Otro"), listOf(g(1, "Otro")), mapOf(1L to "Borrado"))
        assertEquals(listOf(1L), p.orphans)
        assertTrue(p.link.isEmpty())
        assertEquals(listOf("Otro"), p.create)
    }

    @Test fun obraVinculadaFueBorradaEnElTelefono_seCreaDeNuevo() {
        val p = plan(listOf("PROYECTO CRA 9"), emptyList(), mapOf(99L to "PROYECTO CRA 9"))
        assertEquals(listOf("PROYECTO CRA 9"), p.create)
        assertTrue(p.orphans.isEmpty())
    }

    @Test fun proyectoDeOtroRol_noEsHuerfanoNiDeEstaPersona() {
        val links = mapOf(1L to "PROYECTO A", 2L to "PROYECTO B", 3L to "Borrado", 4L to "proyecto c")
        val all = listOf("PROYECTO A", "PROYECTO B", "Proyecto C")
        assertEquals(setOf(2L, 4L), TeamRules.foreign(links, listOf("PROYECTO A"), all))
        assertTrue("sin directorio todo es de la persona", TeamRules.foreign(links, all, all).isEmpty())
    }

    @Test fun desvinculadoAMano_noVuelveSolo() {
        val p = plan(listOf("PROYECTO CRA 9"), listOf(g(1, "PROYECTO CRA 9")), ignored = setOf("PROYECTO CRA 9"))
        assertTrue(p.link.isEmpty() && p.create.isEmpty())
        val q = plan(listOf("Proyecto Cra 9"), emptyList(), ignored = setOf("PROYECTO CRA 9"))
        assertTrue("también si el administrador le cambió mayúsculas", q.create.isEmpty())
    }

    // ---------- a dónde se sube ----------

    @Test fun target_soloCarpetasQueExistenConNombreExacto() {
        val links = mapOf(1L to "PROYECTO CRA 9", 2L to "Borrado")
        val projects = listOf("PROYECTO CRA 9")
        assertEquals("PROYECTO CRA 9", TeamRules.target(1, links, projects))
        assertNull(TeamRules.target(2, links, projects))
        assertNull("obra sin vínculo", TeamRules.target(3, links, projects))
        assertNull(TeamRules.target(1, links, emptyList()))
    }

    @Test fun ruta_normal() {
        assertEquals("/PROYECTO CRA 9/Juan/Informe diario - 2026-12-11 1800.pdf",
            TeamRules.uploadPath("PROYECTO CRA 9", "Juan", "Informe diario", "2026-12-11 1800"))
    }

    @Test fun ruta_nombreDelIngenieroNoPuedeSalirseDelProyecto() {
        for (m in listOf("../../otro", "..", "/", "a/b", "C:\\x", ".", " . ", "../PROYECTO X")) {
            val path = TeamRules.uploadPath("P", m, "T", "s")
            val parts = path.split("/")
            assertEquals("«$m» → $path", 4, parts.size)
            assertEquals("", parts[0]); assertEquals("P", parts[1])
            assertFalse("«$m» → $path", parts.any { it == ".." || it == "." })
            assertTrue(parts[2].isNotBlank())
        }
    }

    @Test fun ruta_ingenieroVacioOSoloSimbolos_usaIngeniero() {
        for (m in listOf("", "   ", "///", "???", "\t\n", "...")) assertEquals("ingeniero", TeamRules.memberFolder(m))
    }

    @Test fun ruta_conservaTildesYEnes() {
        assertEquals("Ing. Peña Núñez", TeamRules.memberFolder("Ing. Peña Núñez"))
    }

    @Test fun nombreDeArchivo_quitaCaracteresProhibidosYPuntosDeLosExtremos() {
        assertEquals("Obra AB 2026", Fmt.safeFileName("Obra A/B: 2026"))
        assertEquals("oculto", Fmt.safeFileName(".oculto"))
        assertEquals("fin", Fmt.safeFileName("fin..."))
        assertEquals("informe", Fmt.safeFileName("  "))
        assertEquals("informe", Fmt.safeFileName("<>|*?"))
        assertEquals("a b", Fmt.safeFileName("a\n\tb"))
        assertEquals("a b", Fmt.safeFileName("a / b"))
        val long = Fmt.safeFileName("x".repeat(200))
        assertTrue(long.length <= 80)
        assertFalse(Fmt.safeFileName("a".repeat(79) + ". b").endsWith("."))
    }

    // ---------- mensaje de estado ----------

    @Test fun mensajes() {
        assertEquals("Todo al día", TeamRules.message(0, 0, emptyList(), emptyList()))
        assertEquals("Se subió 1 informe · 1 proyecto nuevo traído de Dropbox", TeamRules.message(1, 1, emptyList(), emptyList()))
        val m = TeamRules.message(3, 2, listOf("Vieja"), listOf("Carrera 9"))
        assertTrue(m.startsWith("Se subieron 3 informes · 2 proyectos nuevos traídos de Dropbox"))
        assertTrue(m.contains("Vieja") && m.contains("Carrera 9"))
    }

    // ---------- código del equipo ----------

    private val refresh = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_xyz"

    @Test fun codigo_idaYVueltaConTildesYEmojis() {
        val c = TeamRules.code("abcde12345fghij", refresh, "Constructora Ejemplo Ñandú 🚧")
        assertTrue(c.startsWith("AVC1:"))
        assertFalse(c.contains("=") || c.contains("+") || c.contains("/"))
        assertEquals(Triple("abcde12345fghij", refresh, "Constructora Ejemplo Ñandú 🚧"), TeamRules.parse(c))
    }

    @Test fun codigo_toleraEspaciosYSaltosDeLinea() {
        val c = TeamRules.code("abcde12345fghij", refresh, "Equipo")
        val roto = "  " + c.chunked(20).joinToString("\n ") + "\n"
        assertEquals("Equipo", TeamRules.parse(roto)?.third)
    }

    @Test fun codigo_aceptaRelleno() {
        val j = JSONObject().put("k", "abcde12345fghij").put("r", refresh).put("t", "E").toString()
        val padded = "AVC1:" + java.util.Base64.getUrlEncoder().encodeToString(j.toByteArray())
        assertNotNull(TeamRules.parse(padded))
    }

    @Test fun codigo_rechazaCodigosMalos() {
        val bueno = TeamRules.code("abcde12345fghij", refresh, "E")
        val malos = listOf(
            "", "AVC1:", "hola", bueno.removePrefix("AVC1:"), bueno.replace("AVC1:", "AVC2:"), bueno.lowercase(),
            bueno.dropLast(10), "AVC1:%%%%", "AVC1:" + java.util.Base64.getUrlEncoder().encodeToString("[1,2]".toByteArray()),
            TeamRules.code("", refresh, "E"), TeamRules.code("abcde12345fghij", "", "E"), TeamRules.code("abcde12345fghij", "corto", "E"),
            TeamRules.code("clave con espacios", refresh, "E"), TeamRules.code("abcde12345fghij", "a b c d e f g h i j k l m", "E"),
        )
        for (m in malos) assertNull("debería rechazar «${m.take(40)}»", TeamRules.parse(m))
    }

    @Test fun codigo_equipoSinNombre() {
        val j = JSONObject().put("k", "abcde12345fghij").put("r", refresh).toString()
        val c = "AVC1:" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(j.toByteArray())
        assertEquals("", TeamRules.parse(c)?.third)
    }

    @Test fun codigo_conDirectorio_idaYVuelta() {
        val link = "https://www.dropbox.com/scl/fi/abc123/directorio.bld?rlkey=xyz&dl=0"
        val c = TeamRules.code("abcde12345fghij", refresh, "Equipo", link)
        assertEquals(TeamRules.Code("abcde12345fghij", refresh, "Equipo", link), TeamRules.read(c))
        assertEquals(Triple("abcde12345fghij", refresh, "Equipo"), TeamRules.parse(c))
    }

    @Test fun codigo_viejoSinDirectorio_sigueSirviendo() {
        // Un código de antes: JSON solo con k, r y t.
        val j = JSONObject().put("k", "abcde12345fghij").put("r", refresh).put("t", "Equipo").toString()
        val viejo = "AVC1:" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(j.toByteArray())
        assertEquals(TeamRules.Code("abcde12345fghij", refresh, "Equipo", ""), TeamRules.read(viejo))
        // Sin enlace, el código nuevo es idéntico al de antes (no lleva «d»).
        assertEquals(viejo, TeamRules.code("abcde12345fghij", refresh, "Equipo"))
        assertEquals(viejo, TeamRules.code("abcde12345fghij", refresh, "Equipo", "  "))
    }

    @Test fun codigo_pegadoConElMensajeCompleto() {
        val c = TeamRules.code("abcde12345fghij", refresh, "Constructora Ejemplo", "https://www.dropbox.com/s/abc/directorio.bld?dl=0")
        val esperado = TeamRules.read(c)
        assertNotNull(esperado)
        // El mensaje de «Enviar código», tal cual.
        assertEquals(esperado, TeamRules.read("Código del equipo «Constructora Ejemplo» en BuildLog (Menú › Equipo Dropbox › Unirme):\n$c"))
        // Con texto después, y con el código partido en líneas por WhatsApp.
        assertEquals(esperado, TeamRules.read("Hola, este es: $c\n\nGracias, nos vemos"))
        assertEquals(esperado, TeamRules.read("Código:\n" + c.chunked(30).joinToString("\n")))
        assertEquals(esperado, TeamRules.read("  $c  "))
        assertNull(TeamRules.read("Código del equipo: (no lo tengo)"))
    }

    // ---------- encabezado de Dropbox ----------

    @Test fun encabezadoAscii_conservaElTextoOriginal() {
        val path = "/PROYECTO CRA 9/Ing. Peña/Informe «día» Núñez 🚧 – 2026.pdf"
        val arg = JSONObject().put("path", path).put("mode", "add").toString()
        val ascii = TeamRules.asciiJson(arg)
        assertTrue(ascii.all { it.code in 0x20..0x7E })
        assertEquals(path, JSONObject(ascii).getString("path"))
    }

    /** Revisión de seguridad 2, F9: un código de otra app de Dropbox se pregunta antes de usarlo; el cambio normal no. */
    @Test fun codigoNuevoDeOtraAppDeDropbox_sePregunta() {
        assertTrue(TeamRules.otherAccount("abc12key", "zzz99key"))
        assertFalse(TeamRules.otherAccount("abc12key", "abc12key"))
        assertFalse(TeamRules.otherAccount("abc12key", " abc12key "))
        assertFalse(TeamRules.otherAccount("", "zzz99key"))
        // El código que arma «Cambiar el código» lleva la misma App key: no pregunta.
        val viejo = TeamRules.read(TeamRules.code("abc12key", "r".repeat(30), "Equipo prueba"))!!
        val nuevo = TeamRules.read(TeamRules.code("abc12key", "s".repeat(30), "Equipo prueba"))!!
        assertFalse(TeamRules.otherAccount(viejo.appKey, nuevo.appKey))
    }
}
