package co.buildlog.app.sketch

import co.buildlog.app.GroupE
import co.buildlog.app.Limits
import co.buildlog.app.photos.DcimNames

/**
 * De qué proyecto es cada esquema (etapa 2). Los nuevos desde «Planos» del proyecto nacen con su id ([Sketch.groupId]); los de
 * antes y los que se crean solo con el nombre (`SketchStore.create(c, título, proyecto)`) se ligan por el nombre del proyecto,
 * igual que las fotos con su carpeta ([DcimNames.groupFor]).
 */
object SketchLinks {
    /** Proyecto de [s] entre [groups] (los que no están en la papelera): su id si ese proyecto existe; si no, por el nombre. */
    fun groupOf(s: Sketch, groups: List<GroupE>): Long? =
        s.groupId?.takeIf { id -> groups.any { it.id == id } } ?: byName(s.project, groups)

    /** Proyecto que se llama [project] (sin tildes, mayúsculas ni espacios de más); vacío o sin proyecto con ese nombre = nulo. */
    fun byName(project: String, groups: List<GroupE>): Long? = if (project.isBlank()) null else DcimNames.groupFor(project, groups)

    fun belongs(s: Sketch, gid: Long, groups: List<GroupE>) = groupOf(s, groups) == gid

    /**
     * ¿La marquilla de [s] toma el nombre y los datos del proyecto cuando cambian? Solo en borrador: uno emitido queda como se
     * emitió (si no, renombrar el proyecto lo volvería «Borrador · Rev N+1» sin que nadie lo tocara); al cambiarlo a mano vuelve
     * a ser borrador y desde ahí los toma.
     */
    fun followsProject(s: Sketch) = PlanIssue.isDraft(s)

    /**
     * El proyecto de [s] en una lista. Uno emitido conserva el nombre con que se emitió ([followsProject]); si su proyecto se
     * renombró después, lo aclara: «Obra vieja (nombre al emitir)».
     */
    fun projectLabel(s: Sketch, groups: List<GroupE>): String {
        val g = s.groupId?.let { id -> groups.firstOrNull { it.id == id } } ?: return s.project
        if (s.project.isBlank() || s.project.trim() == Limits.cut(g.name, Limits.FOLDER).trim() || followsProject(s)) return s.project
        return s.project + " (nombre al emitir)"
    }

    /**
     * Los de [all] que hay que guardar para quedar al día con su proyecto: los que se ligan por el nombre (con su id) y los ligados a
     * un proyecto que se renombró (con el nombre nuevo, que es el que sale en la marquilla; solo en borrador, ver [followsProject]).
     */
    fun toSync(all: List<Sketch>, groups: List<GroupE>): List<Sketch> = all.mapNotNull { s ->
        val gid = groupOf(s, groups) ?: return@mapNotNull null
        val name = groups.first { it.id == gid }.name
        val rename = s.groupId == gid && followsProject(s)
        val n = s.copy(groupId = gid, project = if (rename) Limits.cut(name, Limits.FOLDER) else s.project)
        n.takeIf { it != s }
    }
}
