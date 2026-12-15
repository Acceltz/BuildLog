package co.buildlog.app.sketch

import co.buildlog.app.GroupE
import co.buildlog.app.ProjectInfo
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Etapa 2, «Proyecto»: cada esquema sabe de qué proyecto es (`gid`), los viejos se ligan por el nombre, y los datos del proyecto
 * llegan a la marquilla de sus planos sin pisar lo que el usuario cambió en el plano.
 */
class SketchProyectoTest {
    private val groups = listOf(GroupE(1, "PROYECTO CRA 9", 10), GroupE(2, "Puente Calle 80", 20), GroupE(3, "puente calle 80", 5))

    @Test fun gid_vaYVuelve_yLoViejoNoCambia() {
        val s = Sketch("a", "Acceso", "PROYECTO CRA 9", 1, 2, groupId = 1)
        val o = JSONObject(SketchJson.write(s))
        assertEquals(1L, o.getLong("gid"))
        assertEquals(s, SketchJson.read(o.toString()))
        // Sin proyecto ligado no se escribe (el JSON de antes queda igual) y se lee como nulo.
        val viejo = Sketch("b", "Otro", "PROYECTO CRA 9", 1, 2)
        assertFalse(JSONObject(SketchJson.write(viejo)).has("gid"))
        assertNull(SketchJson.read(SketchJson.write(viejo)).groupId)
        assertNull(SketchJson.read("""{"id":"c","title":"t","gid":0}""").groupId)
    }

    @Test fun emitido_conElNombreViejo_loAclara() {
        // Etapa 3: el plano emitido conserva el nombre con que se emitió (está congelado); si el proyecto se renombró, la lista lo dice.
        val borrador = Sketch("a", "Acceso", "Obra vieja", 1, 2, groupId = 2)
        val emitido = borrador.copy(issued = Issued(2, PlanIssue.key(borrador), 3))
        assertFalse(PlanIssue.isDraft(emitido))
        assertEquals("Obra vieja (nombre al emitir)", SketchLinks.projectLabel(emitido, groups))
        // Con el mismo nombre de hoy, sin proyecto ligado, o en borrador (ese toma el nombre nuevo al abrirlo): sin aclaración.
        assertEquals("Puente Calle 80", SketchLinks.projectLabel(emitido.copy(project = "Puente Calle 80").let {
            it.copy(issued = Issued(2, PlanIssue.key(it), 3)) }, groups))
        assertEquals("Obra vieja", SketchLinks.projectLabel(emitido.copy(groupId = null), groups))
        assertEquals("Obra vieja", SketchLinks.projectLabel(borrador, groups))
        assertEquals("", SketchLinks.projectLabel(Sketch("b", "t", ""), groups))
    }

    @Test fun esquemaViejo_seLigaPorElNombre() {
        // Sin tildes, mayúsculas ni espacios de más; con dos proyectos iguales, el más nuevo (como las fotos).
        assertEquals(1L, SketchLinks.groupOf(Sketch("a", "t", " proyecto cra 9"), groups))
        assertEquals(2L, SketchLinks.groupOf(Sketch("a", "t", "Puente Calle 80"), groups))
        assertNull(SketchLinks.groupOf(Sketch("a", "t", ""), groups))
        assertNull(SketchLinks.groupOf(Sketch("a", "t", "Otra obra"), groups))
        // El que ya tiene proyecto se queda con él aunque el nombre diga otro (el proyecto se renombró).
        assertEquals(3L, SketchLinks.groupOf(Sketch("a", "t", "PROYECTO CRA 9", groupId = 3), groups))
        // Si su proyecto ya no existe, vale el nombre.
        assertEquals(1L, SketchLinks.groupOf(Sketch("a", "t", "PROYECTO CRA 9", groupId = 99), groups))
    }

    @Test fun losQueCreaOtraParte_conElNombre_seLigan() {
        // «Esquema aquí» (desde el mapa o el visor) crea con SketchStore.create(c, título, nombre del proyecto).
        val nuevos = listOf(Sketch("a", "t", "PROYECTO CRA 9"), Sketch("b", "t", "Otra"), Sketch("c", "t", "Puente Calle 80", groupId = 2))
        assertEquals(listOf("a"), nuevos.filter { SketchLinks.belongs(it, 1, groups) }.map { it.id })
        assertEquals(listOf("c"), nuevos.filter { SketchLinks.belongs(it, 2, groups) }.map { it.id })
    }

    @Test fun proyectoRenombrado_elEsquemaLlevaElNombreNuevo() {
        // Ligado por id: al renombrar el proyecto, la marquilla dice el nombre nuevo; el que se liga por nombre queda con su id.
        val gs = listOf(GroupE(1, "Obra Norte", 10), GroupE(2, "Puente", 20))
        val all = listOf(Sketch("a", "t", "Obra A", groupId = 1), Sketch("b", "t", "puente"), Sketch("c", "t", "Obra Norte", groupId = 1),
            Sketch("d", "t", "Otra"))
        assertEquals(listOf(Sketch("a", "t", "Obra Norte", groupId = 1), Sketch("b", "t", "puente", groupId = 2)), SketchLinks.toSync(all, gs))
    }

    @Test fun planoEmitido_noCambiaSoloConElProyecto() {
        // Emitido: renombrar el proyecto o cambiar sus datos no lo vuelve borrador por su cuenta; solo queda ligado por id.
        val gs = listOf(GroupE(1, "Obra Norte", 10))
        val e = PlanIssue.issue(Sketch("a", "t", "Obra A"), Purpose.EXECUTION, "", "13/12/2026", 1)
        val synced = SketchLinks.toSync(listOf(e.copy(groupId = 1)), gs)
        assertEquals(emptyList<Sketch>(), synced)
        assertEquals(listOf(e.copy(groupId = 1)), SketchLinks.toSync(listOf(e), listOf(GroupE(1, "Obra A", 10))))
        assertFalse(SketchLinks.followsProject(e))
        assertTrue(SketchLinks.followsProject(Sketch("b", "t", "Obra A")))
        // Si se cambia a mano vuelve a ser borrador y desde ahí sigue al proyecto.
        assertTrue(SketchLinks.followsProject(e.copy(title = "Otro")))
    }

    @Test fun numeroDelPlano_cuentaElMismoProyectoPorId() {
        // El proyecto se renombró: el plano viejo dice el nombre de antes, pero es del mismo proyecto.
        val viejo = Sketch("a", "a", "Obra vieja", plan = PlanInfo(number = "JP-004"), groupId = 7)
        val otro = Sketch("b", "b", "Obra nueva", plan = PlanInfo(number = "JP-009"), groupId = 8)
        assertEquals("JP-005", PlanNumber.forSketch(Sketch("n", "n", "Obra nueva", groupId = 7), listOf(viejo, otro), "Juan Pérez"))
    }

    /**
     * JP-003, emitido y subido, va a la papelera y se vacía: el esquema nuevo volvía a llamarse JP-003 y en Dropbox quedaban dos
     * planos distintos con el mismo número (auditoría 2026-12-13, n.º 12). Ahora se guarda el mayor número usado por proyecto e
     * iniciales (en las preferencias) y el siguiente es el mayor entre ese y el de los esquemas guardados.
     */
    @Test fun numeroDelPlano_noRepiteElDeUnoBorrado() {
        val s = Sketch("n", "n", "PROYECTO CRA 9", groupId = 7)
        val left = listOf(Sketch("a", "a", "PROYECTO CRA 9", plan = PlanInfo(number = "JP-001"), groupId = 7))
        assertEquals("JP-002", PlanNumber.forSketch(s, left, "Juan Pérez")) // sin nada anotado, como siempre
        assertEquals("JP-004", PlanNumber.forSketch(s, left, "Juan Pérez", mark = 3))
        assertEquals("JP-002", PlanNumber.forSketch(s, left, "Juan Pérez", mark = 1))
        // Lo que se anota de un plano: su número por el id del proyecto y por el nombre (sin mayúsculas), con sus iniciales.
        val gone = Sketch("b", "b", " Proyecto Cra 9 ", plan = PlanInfo(number = "jp-003"), groupId = 7)
        assertEquals(listOf("g7|JP" to 3, "nproyecto cra 9|JP" to 3), PlanNumber.marksOf(gone))
        assertEquals(listOf("nobra|AP" to 12), PlanNumber.marksOf(Sketch("c", "c", "Obra", plan = PlanInfo(number = "AP-012"))))
        assertEquals(emptyList<Pair<String, Int>>(), PlanNumber.marksOf(Sketch("d", "d", "Obra", plan = PlanInfo(number = "Plano 3"))))
        assertEquals(emptyList<Pair<String, Int>>(), PlanNumber.marksOf(Sketch("e", "e", "Obra")))
        // Y dónde se busca para el plano nuevo: las mismas claves, con las iniciales de quien lo elabora.
        assertEquals(listOf("g7|JP", "nproyecto cra 9|JP"), PlanNumber.markKeys(s, "JP"))
        assertEquals(listOf("nobra|JP"), PlanNumber.markKeys(Sketch("x", "x", " Obra "), "JP"))
    }

    private val info = ProjectInfo("IDU", "IDU-1234-2026", "Constructora Ejemplo", "Interventoría Accelt", "Bogotá", "AC9")

    @Test fun datosDelProyecto_llenanLoVacioDelPlano() {
        val p = PlanInfo(contract = "Mío", number = "JP-001").withInfo(info)
        assertEquals(PlanInfo("IDU", "Mío", "Constructora Ejemplo", "Bogotá", number = "JP-001", supervisor = "Interventoría Accelt", code = "AC9"), p)
        assertEquals(PlanInfo(), PlanInfo().withInfo(ProjectInfo()))
    }

    @Test fun datosDelProyecto_cambian_yRespetanLoQueSeCambioEnElPlano() {
        val plan = PlanInfo().withInfo(info).copy(contractor = "Otro contratista")
        val nuevo = info.copy(entity = "INVIAS", contractor = "Constructora Nueva", town = "")
        val p = plan.reproject(info, nuevo)
        assertEquals("INVIAS", p.entity)
        assertEquals("Otro contratista", p.contractor) // lo cambió el usuario en el plano: se queda
        assertEquals("", p.location)                    // se borró en el proyecto y el plano tenía el del proyecto
        assertEquals("AC9", p.code)
        assertEquals(plan, plan.reproject(info, info))
    }

    @Test fun planJson_interventoriaYSigla() {
        val p = PlanInfo(entity = "IDU", supervisor = "Interventoría Accelt", code = "AC9")
        val o = PlanJson.write(p)
        assertEquals("Interventoría Accelt", o.getString("supervisor"))
        assertEquals("AC9", o.getString("code"))
        assertEquals(p, PlanJson.read(o))
        // Vacíos no se escriben: el JSON de un plano de antes queda igual.
        val viejo = PlanJson.write(PlanInfo(entity = "IDU"))
        assertFalse(viejo.has("supervisor")); assertFalse(viejo.has("code"))
    }

    private fun texts(p: List<Prim>) = p.filterIsInstance<PText>().map { it.s }

    @Test fun marquilla_interventoriaYSigla_soloSiHay() {
        val s = Sketch("p", "Acceso", "PROYECTO CRA 9", 0, 1, els = listOf(El(1, Kind.POINT, listOf(P(0.0, 0.0)), "P1")),
            plan = PlanInfo(entity = "IDU", contractor = "Constructora Ejemplo"))
        fun sheetTexts(x: Sketch): List<String> {
            val sh = Marquilla.sheet(x, "Ing. Ana Pérez", "13/12/2026", "Empresa", "")
            return texts(Marquilla.plan(sh, Shapes.box(Shapes.all(x))).prims)
        }
        val sin = sheetTexts(s)
        assertTrue(sin.contains("Proyecto: PROYECTO CRA 9"))
        assertFalse(sin.any { it.startsWith("Interventoría") })
        val con = sheetTexts(s.copy(plan = s.plan.copy(supervisor = "Interventoría Accelt", code = "AC9")))
        assertTrue(con.contains("Proyecto: PROYECTO CRA 9 (AC9)"))
        assertTrue(con.contains("Interventoría: Interventoría Accelt"))
        assertTrue(con.contains("Contratista: Constructora Ejemplo"))
    }
}
