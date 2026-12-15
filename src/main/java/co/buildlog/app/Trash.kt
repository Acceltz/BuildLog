package co.buildlog.app

import java.io.File

/**
 * Borrado definitivo, con las fotos ([photos]: la carpeta de fotos de la app). Lo de la papelera se borra así al abrir la app
 * cuando cumple [TRASH_DAYS] días, o antes con «Vaciar» o «Borrar del todo». No se puede deshacer.
 */
object Trash {
    /** Borra lo que entró a la papelera antes de [before] (una carpeta se lleva sus informes, también los que estaban en la papelera). */
    suspend fun purge(dao: AppDao, photos: File, before: Long) {
        dao.trashedGroups().filter { it.deletedAt < before }.forEach { purgeGroup(dao, photos, it.id) }
        dao.trashedReports().filter { it.deletedAt < before }.forEach { purgeReport(dao, photos, it.id) }
    }

    suspend fun purgeGroup(dao: AppDao, photos: File, id: Long) {
        dao.itemsOfGroup(id).forEach { delete(photos, it) }
        dao.unlinkShots(id)
        dao.deleteGroup(id)
    }

    suspend fun purgeReport(dao: AppDao, photos: File, id: Long) {
        dao.itemsOf(id).forEach { delete(photos, it) }
        dao.deleteReport(id)
    }

    private fun delete(photos: File, i: ItemE) { if (i.photo.isNotEmpty()) File(photos, i.photo).delete() }
}
