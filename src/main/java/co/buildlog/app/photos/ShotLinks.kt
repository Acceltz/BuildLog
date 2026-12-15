package co.buildlog.app.photos

import android.content.Context
import co.buildlog.app.Db

/**
 * A qué proyecto (id de `groups`) va cada foto o video de DCIM/BuildLog (base v12). Desde la v12 cada foto nueva guarda su proyecto:
 * así renombrar el proyecto ya no deja sus fotos sueltas, aunque su carpeta de DCIM conserve el nombre de antes.
 */
object ShotLinks {
    /**
     * Proyecto de una foto que se guarda en DCIM/BuildLog/[folder]: el del informe si entró a uno ([itemId]); si no, el proyecto
     * que se llama como la carpeta; si no hay, el de la última foto ligada de esa carpeta (el proyecto se renombró después).
     * Nulo = sin proyecto. No en el hilo de la pantalla.
     */
    suspend fun groupFor(c: Context, folder: String, itemId: Long = 0L): Long? {
        val db = Db.open(c)
        val dao = db.dao()
        if (itemId != 0L) dao.item(itemId)?.let { i -> dao.report(i.reportId)?.let { return it.groupId } }
        val groups = dao.allGroups()
        DcimNames.groupFor(folder, groups)?.let { return it }
        if (DcimNames.key(folder) == DcimNames.key(DcimNames.NO_PROJECT)) return null
        return db.shots().lastGroupIn(folder)?.takeIf { gid -> groups.any { it.id == gid } }
    }

    /** Liga por el nombre de su carpeta las fotos que aún no tienen proyecto (p. ej. después de crear el proyecto con ese nombre). */
    suspend fun relink(c: Context) {
        val db = Db.open(c)
        val groups = db.dao().allGroups()
        for (f in db.shots().unlinkedFolders()) DcimNames.groupFor(f, groups)?.let { db.shots().link(f, it) }
    }
}
