package co.buildlog.app

import co.buildlog.app.photos.DcimNames
import co.buildlog.app.photos.ShotE
import org.junit.Assert.*
import org.junit.Test

/**
 * Etapa 2 («Nube»): tras renombrar un proyecto, su carpeta de DCIM/BuildLog conserva el nombre viejo. La cámara ya no la ofrece como
 * otro proyecto («Obra A» junto a «Obra Norte») cuando todas sus fotos están ligadas por id a un proyecto que existe; la elegida
 * antes pasa a la del nombre de hoy. Ninguna foto queda suelta: si alguna no está ligada, la carpeta sigue saliendo.
 */
class CarpetaRenombradaTest {
    private val norte = GroupE(id = 1, name = "Obra Norte", createdAt = 1)
    private val sur = GroupE(id = 2, name = "Obra Sur", createdAt = 2)
    private fun shot(folder: String, gid: Long?, t: Long = 1, name: String = "f$t.jpg") =
        ShotE(uri = "content://x/$folder/$t", folder = folder, name = name, takenAt = t, groupId = gid)

    @Test fun carpetaViejaConTodoLigado_seOcultaYApuntaAlProyecto() {
        val shots = listOf(shot("Obra A", 1, 1), shot("Obra A", 1, 2), shot("Obra Norte", 1, 3))
        assertEquals(mapOf(DcimNames.key("Obra A") to 1L), DcimNames.renamed(shots, listOf(norte, sur)))
        // En la cámara solo queda el proyecto con su nombre de hoy.
        val folders = shots.map { it.folder }.distinct().filter { DcimNames.key(it) !in DcimNames.renamed(shots, listOf(norte, sur)) }
        val labels = DcimNames.projects(listOf("Obra Norte", "Obra Sur"), folders).map { it.label }
        assertEquals(listOf("Sin proyecto", "Obra Norte", "Obra Sur"), labels)
    }

    @Test fun unaFotoSinLigar_laCarpetaSigueSaliendo() {
        val shots = listOf(shot("Obra A", 1, 1), shot("Obra A", null, 2))
        assertTrue(DcimNames.renamed(shots, listOf(norte)).isEmpty())
    }

    @Test fun ligadaAUnProyectoQueYaNoEsta_laCarpetaSigueSaliendo() {
        // El proyecto se borró (o está en la papelera): sus fotos se ven por su carpeta, como antes.
        assertTrue(DcimNames.renamed(listOf(shot("Obra A", 9, 1)), listOf(norte)).isEmpty())
    }

    @Test fun carpetaQueEsDeUnProyectoDeHoy_noSeOculta() {
        // Otro proyecto se llama hoy como la carpeta: es la suya (aunque tenga fotos ligadas al renombrado).
        val obraA = GroupE(id = 3, name = "Obra A", createdAt = 3)
        assertTrue(DcimNames.renamed(listOf(shot("Obra A", 1, 1)), listOf(norte, obraA)).isEmpty())
        assertTrue(DcimNames.renamed(listOf(shot("obra a", 1, 1)), listOf(norte, obraA)).isEmpty())
    }

    @Test fun sinProyecto_nuncaSeOculta() {
        assertTrue(DcimNames.renamed(listOf(shot(DcimNames.NO_PROJECT, 1, 1)), listOf(norte)).isEmpty())
    }

    @Test fun fotosDeDosProyectos_vaAlDeLaMasNueva() {
        val shots = listOf(shot("Obra A", 1, 1), shot("Obra A", 2, 5), shot("Obra A", 1, 3))
        assertEquals(mapOf(DcimNames.key("Obra A") to 2L), DcimNames.renamed(shots, listOf(norte, sur)))
    }

    private fun photo(folder: String, gid: Long?, t: Long, row: Boolean = true) =
        DcimNames.Photo("content://x/$folder/$t", "f$t.jpg", folder, t, true, null, if (row) shot(folder, gid, t) else null)

    @Test fun enFotos_laCarpetaViejaSaleConElProyectoDeHoy() {
        // «Fotos» no muestra la carpeta del nombre de antes como otro proyecto: sus fotos cuentan en la pestaña del de hoy.
        val photos = listOf(photo("Obra A", 1, 1), photo("Obra A", 1, 2), photo("Obra Norte", 1, 3), photo("Obra Sur", 2, 4))
        assertEquals(mapOf(DcimNames.key("Obra A") to DcimNames.key("Obra Norte")), DcimNames.movedTabs(photos, listOf(norte, sur)))
    }

    @Test fun enFotos_unaFotoSinFilaDejaLaCarpeta() {
        // Una foto puesta con otra app (sin fila en la base) no se sabe de qué proyecto es: la carpeta sigue con su nombre.
        val photos = listOf(photo("Obra A", 1, 1), photo("Obra A", null, 2, row = false))
        assertTrue(DcimNames.movedTabs(photos, listOf(norte)).isEmpty())
    }

    @Test fun losVideosCuentanIgual() {
        val shots = listOf(shot("Obra A", 1, 1), shot("Obra A", null, 2, name = "v.mp4"))
        assertTrue("un video sin ligar también deja la carpeta", DcimNames.renamed(shots, listOf(norte)).isEmpty())
    }
}
