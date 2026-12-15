package co.buildlog.app

import co.buildlog.app.photos.DcimNames
import co.buildlog.app.photos.ShotE
import org.junit.Assert.*
import org.junit.Test

/**
 * Etapa 2, «Proyecto»: los datos del proyecto para la marquilla (groups.info), a qué proyecto va cada foto (shots.groupId, por id y
 * no solo por el nombre de la carpeta de DCIM), el orden y los contadores del inicio.
 */
class ProyectoTest {
    private fun g(id: Long, name: String, created: Long = id, deleted: Long = 0, archived: Long = 0) =
        GroupE(id, name, created, deletedAt = deleted, archivedAt = archived)

    // ---------- datos del proyecto ----------
    @Test fun datos_idaYVuelta() {
        val i = ProjectInfo("IDU", "IDU-1234-2026", "Constructora Ejemplo", "Interventoría Accelt", "Bogotá", "AC9")
        assertEquals(i, ProjectInfo.parse(i.json()))
        assertFalse(i.isEmpty)
    }

    @Test fun datos_vaciosNoEscribenNada() {
        assertEquals("", ProjectInfo().json())
        assertTrue(ProjectInfo.parse("").isEmpty)
        // Lo que no se entiende queda vacío (no cierra la app).
        assertEquals(ProjectInfo(), ProjectInfo.parse("{no es json"))
        assertEquals(ProjectInfo(), ProjectInfo.parse("[1,2]"))
        // Solo lo que tiene algo va en el JSON.
        assertEquals("""{"contract":"123"}""", ProjectInfo(contract = "123").json())
    }

    @Test fun datos_largosSeCortanYSeLimpian() {
        val i = ProjectInfo.parse("""{"entity":"${"x".repeat(500)}","code":"  ${"y".repeat(100)} "}""")
        assertEquals(ProjectInfo.FIELD, i.entity.length)
        assertEquals(ProjectInfo.CODE, i.code.length)
        assertEquals(ProjectInfo("a", code = "B"), ProjectInfo("  a ", code = " B ").clean())
    }

    // ---------- foto ↔ proyecto ----------
    @Test fun fotoDeUnaCarpeta_esDelProyectoQueSeLlamaIgual() {
        val gs = listOf(g(1, "Obra Cra 9"), g(2, "Puente Calle 80"))
        assertEquals(1L, DcimNames.groupFor("Obra Cra 9", gs))
        // Sin tildes, mayúsculas ni espacios de más, como compara «Fotos».
        assertEquals(2L, DcimNames.groupFor("puente  calle 80", gs))
        // El nombre de la carpeta es el del proyecto sin lo que no puede ir en un archivo.
        assertEquals(3L, DcimNames.groupFor(DcimNames.folder("Obra: Cra 9/Calle 45"), gs + g(3, "Obra: Cra 9/Calle 45")))
        assertNull(DcimNames.groupFor("Otra obra", gs))
        assertNull(DcimNames.groupFor(DcimNames.NO_PROJECT, gs + g(9, "Sin proyecto")))
    }

    @Test fun fotoDeUnaCarpeta_conVariosProyectosIguales() {
        // El que no está en la papelera; entre iguales, el más nuevo (el mismo que muestra «Fotos»).
        val gs = listOf(g(1, "Obra", created = 10, deleted = 99), g(2, "obra", created = 5), g(3, "OBRA", created = 7))
        assertEquals(3L, DcimNames.groupFor("Obra", gs))
        assertEquals(1L, DcimNames.groupFor("Obra", listOf(g(1, "Obra", deleted = 99))))
    }

    private fun photo(folder: String, gid: Long?, name: String = "a.jpg") = DcimNames.Photo("content://$folder/$name", name, folder, 1, true, null,
        if (gid == -1L) null else ShotE(uri = "content://$folder/$name", folder = folder, name = name, takenAt = 1, groupId = gid))

    @Test fun fotosDelProyecto_porIdYPorNombre() {
        val ligada = photo("Obra vieja", 1)       // renombrado: la carpeta quedó con el nombre de antes
        val porNombre = photo("Obra nueva", null) // de antes de la v12 o de otra app
        val ajena = photo("Obra nueva", -1)       // sin fila (la guardó otra app)
        val deOtro = photo("Obra nueva", 2)       // en la carpeta, pero ligada a otro proyecto
        val otra = photo("Otra", null)
        val got = DcimNames.ofProject(listOf(ligada, porNombre, ajena, deOtro, otra), 1, "Obra Nueva")
        assertEquals(listOf(ligada, porNombre, ajena), got)
    }

    // ---------- inicio ----------
    @Test fun contadores_enPalabras() {
        assertEquals("1 informe · 1 foto · 1 plano", ProjectStats.counts(1, 1, 0, 1))
        assertEquals("0 informes · 12 fotos · 2 videos · 3 planos", ProjectStats.counts(0, 12, 2, 3))
        assertEquals("2 informes · 0 fotos · 1 video · 0 planos", ProjectStats.counts(2, 0, 1, 0))
    }

    @Test fun inicio_porUltimaActividad() {
        val a = ProjectStats.Row(g(1, "A", created = 100), reports = 0, photos = 0, videos = 0, reportPhotos = 0, activity = 100)
        val b = ProjectStats.Row(g(2, "B", created = 50), reports = 1, photos = 0, videos = 0, reportPhotos = 0, activity = 300)
        val c = ProjectStats.Row(g(3, "C", created = 10, archived = 5), reports = 0, photos = 0, videos = 0, reportPhotos = 0, activity = 900)
        // Un plano cambiado hace poco también es actividad.
        val (active, archived) = ProjectStats.split(listOf(a, b, c), mapOf(1L to 500L))
        assertEquals(listOf(1L, 2L), active.map { it.g.id })
        assertEquals(500L, active[0].last)
        assertEquals(listOf(3L), archived.map { it.g.id })
    }

    @Test fun dropbox_informesSinSubir() {
        // Solo cuentan los informes con algo adentro (los vacíos no se suben) y sin huella guardada.
        assertEquals(mapOf(1L to 2, 2L to 0), ProjectStats.unsent(listOf(10L to 1L, 11L to 1L, 12L to 1L, 20L to 2L), setOf(12L, 20L), listOf(1L, 2L)))
        assertEquals("Dropbox: Obra · 2 informes sin subir", ProjectStats.cloudText("Obra", 2))
        assertEquals("Dropbox: Obra · 1 informe sin subir", ProjectStats.cloudText("Obra", 1))
        assertEquals("Dropbox: Obra", ProjectStats.cloudText("Obra", 0))
    }
}
