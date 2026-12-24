package co.buildlog.app

import android.content.Context
import androidx.room.*
import co.buildlog.app.photos.ShotDao
import co.buildlog.app.photos.ShotE
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {
    // Lo de la papelera (deletedAt > 0, o su carpeta en la papelera) no sale en las listas ni se sincroniza.
    @Query("SELECT * FROM groups WHERE deletedAt = 0 ORDER BY createdAt DESC") fun groups(): Flow<List<GroupE>>
    @Query("SELECT r.* FROM reports r JOIN groups g ON g.id = r.groupId WHERE r.deletedAt = 0 AND g.deletedAt = 0 ORDER BY r.createdAt DESC")
    fun reports(): Flow<List<ReportE>>
    @Query("SELECT i.* FROM items i JOIN reports r ON r.id = i.reportId JOIN groups g ON g.id = r.groupId " +
        "WHERE r.deletedAt = 0 AND g.deletedAt = 0 ORDER BY i.reportId, i.position")
    fun items(): Flow<List<ItemE>>

    // Cada pantalla pide solo lo que muestra (etapa 3, exceso: con miles de elementos, traerlos todos en cada cambio era caro).
    // Mismo criterio que items(): nada de lo que está en la papelera. Se prueban contra items() en FeaturesDeviceTest.
    /** Lo de un informe, en su orden. */
    @Query("SELECT i.* FROM items i JOIN reports r ON r.id = i.reportId JOIN groups g ON g.id = r.groupId " +
        "WHERE r.deletedAt = 0 AND g.deletedAt = 0 AND i.reportId = :r ORDER BY i.position")
    fun reportItems(r: Long): Flow<List<ItemE>>
    /** Lo del informe del elemento [id], en su orden (vacío si no existe o está en la papelera). */
    @Query("SELECT i.* FROM items i JOIN reports r ON r.id = i.reportId JOIN groups g ON g.id = r.groupId " +
        "WHERE r.deletedAt = 0 AND g.deletedAt = 0 AND i.reportId = (SELECT x.reportId FROM items x WHERE x.id = :id) ORDER BY i.position")
    fun itemsBeside(id: Long): Flow<List<ItemE>>
    /** Un elemento (nulo si no existe o está en la papelera). */
    @Query("SELECT i.* FROM items i JOIN reports r ON r.id = i.reportId JOIN groups g ON g.id = r.groupId " +
        "WHERE r.deletedAt = 0 AND g.deletedAt = 0 AND i.id = :id")
    fun liveItem(id: Long): Flow<ItemE?>
    /** Las fotos de todos los informes (mapa, «Fotos», fotos del sitio en el esquema). */
    @Query("SELECT i.* FROM items i JOIN reports r ON r.id = i.reportId JOIN groups g ON g.id = r.groupId " +
        "WHERE r.deletedAt = 0 AND g.deletedAt = 0 AND i.type = 'photo' ORDER BY i.reportId, i.position")
    fun photoItems(): Flow<List<ItemE>>
    /** Las fotos de los informes de un proyecto. */
    @Query("SELECT i.* FROM items i JOIN reports r ON r.id = i.reportId JOIN groups g ON g.id = r.groupId " +
        "WHERE r.deletedAt = 0 AND g.deletedAt = 0 AND i.type = 'photo' AND r.groupId = :g ORDER BY i.reportId, i.position")
    fun groupPhotos(g: Long): Flow<List<ItemE>>
    /** Los planos puestos en informes (type «sketch»). */
    @Query("SELECT i.* FROM items i JOIN reports r ON r.id = i.reportId JOIN groups g ON g.id = r.groupId " +
        "WHERE r.deletedAt = 0 AND g.deletedAt = 0 AND i.type = 'sketch' ORDER BY i.reportId, i.position")
    fun sketchItems(): Flow<List<ItemE>>
    @Query("SELECT g.*, (SELECT COUNT(*) FROM reports r WHERE r.groupId = g.id AND r.deletedAt = 0) AS reports " +
        "FROM groups g WHERE g.deletedAt > 0 ORDER BY g.deletedAt DESC")
    fun trashGroups(): Flow<List<TrashedGroup>>
    @Query("SELECT r.*, g.name AS folder, (SELECT COUNT(*) FROM items i WHERE i.reportId = r.id AND i.type = 'photo') AS photos " +
        "FROM reports r JOIN groups g ON g.id = r.groupId WHERE r.deletedAt > 0 AND g.deletedAt = 0 ORDER BY r.deletedAt DESC")
    fun trashReports(): Flow<List<TrashedReport>>
    @Query("SELECT * FROM groups WHERE deletedAt > 0") suspend fun trashedGroups(): List<GroupE>
    @Query("SELECT * FROM reports WHERE deletedAt > 0") suspend fun trashedReports(): List<ReportE>
    @Query("SELECT * FROM groups WHERE id=:id") suspend fun group(id: Long): GroupE?
    @Query("SELECT * FROM templates ORDER BY name") fun templates(): Flow<List<TemplateE>>
    @Query("UPDATE items SET position = position + 1 WHERE reportId = :r AND position >= :from") suspend fun shiftFrom(r: Long, from: Int)
    @Insert suspend fun insertGroup(g: GroupE): Long
    @Update suspend fun updateGroup(g: GroupE)
    @Query("DELETE FROM groups WHERE id=:id") suspend fun deleteGroup(id: Long)
    @Insert suspend fun insertReport(r: ReportE): Long
    @Update suspend fun updateReport(r: ReportE)
    @Query("DELETE FROM reports WHERE id=:id") suspend fun deleteReport(id: Long)
    @Insert suspend fun insertItem(i: ItemE): Long
    @Update suspend fun updateItem(i: ItemE)
    @Update suspend fun updateItems(i: List<ItemE>)
    @Query("DELETE FROM items WHERE id=:id") suspend fun deleteItem(id: Long)
    @Query("SELECT * FROM items WHERE reportId=:r ORDER BY position") suspend fun itemsOf(r: Long): List<ItemE>
    @Query("SELECT i.* FROM items i JOIN reports r ON i.reportId=r.id WHERE r.groupId=:g") suspend fun itemsOfGroup(g: Long): List<ItemE>
    /** Informes fuera de la papelera (los que se sincronizan y cuentan). */
    @Query("SELECT r.* FROM reports r JOIN groups g ON g.id = r.groupId WHERE r.deletedAt = 0 AND g.deletedAt = 0") suspend fun allReports(): List<ReportE>
    @Query("SELECT * FROM items WHERE id=:id") suspend fun item(id: Long): ItemE?
    /** Todos, también los de la papelera. */
    @Query("SELECT id FROM reports") suspend fun reportIds(): List<Long>
    @Query("SELECT * FROM reports WHERE id=:id") suspend fun report(id: Long): ReportE?
    @Query("SELECT * FROM groups WHERE deletedAt = 0") suspend fun allGroups(): List<GroupE>
    /** Los planos que están en informes («<id>#<rev>»), también en la papelera: sus copias congeladas no se borran. Sin corrutina: lo usa SketchStore. */
    @Query("SELECT body FROM items WHERE type = 'sketch'") fun sketchRefs(): List<String>
    @Insert suspend fun insertTemplate(t: TemplateE): Long
    @Update suspend fun updateTemplate(t: TemplateE)
    @Query("DELETE FROM templates WHERE id=:id") suspend fun deleteTemplate(id: Long)

    // ---------- proyecto (etapa 2): cada pantalla pide solo lo que muestra, contado en la base ----------
    /**
     * Proyectos fuera de la papelera (también los archivados) con sus contadores y su última actividad: cuándo se creó, el informe
     * más nuevo, el último elemento agregado y la última foto o video ligado. Una sola consulta para el inicio.
     */
    @Query("SELECT g.*, " +
        "(SELECT COUNT(*) FROM reports r WHERE r.groupId = g.id AND r.deletedAt = 0) AS reports, " +
        "(SELECT COUNT(*) FROM shots s WHERE s.groupId = g.id AND s.name NOT LIKE '%.mp4') AS photos, " +
        "(SELECT COUNT(*) FROM shots s WHERE s.groupId = g.id AND s.name LIKE '%.mp4') AS videos, " +
        "(SELECT COUNT(*) FROM items i JOIN reports r ON r.id = i.reportId WHERE r.groupId = g.id AND r.deletedAt = 0 AND i.type = 'photo') AS reportPhotos, " +
        "MAX(g.createdAt, " +
        "IFNULL((SELECT MAX(r.createdAt) FROM reports r WHERE r.groupId = g.id AND r.deletedAt = 0), 0), " +
        "IFNULL((SELECT MAX(i.createdAt) FROM items i JOIN reports r ON r.id = i.reportId WHERE r.groupId = g.id AND r.deletedAt = 0), 0), " +
        "IFNULL((SELECT MAX(s.takenAt) FROM shots s WHERE s.groupId = g.id), 0)) AS activity " +
        "FROM groups g WHERE g.deletedAt = 0")
    fun projectRows(): Flow<List<ProjectStats.Row>>
    /** Informes de un proyecto (fuera de la papelera) con cuántas fotos tiene cada uno, el más nuevo primero. */
    @Query("SELECT r.*, (SELECT COUNT(*) FROM items i WHERE i.reportId = r.id AND i.type = 'photo') AS photos " +
        "FROM reports r WHERE r.groupId = :g AND r.deletedAt = 0 ORDER BY r.createdAt DESC")
    fun reportRows(g: Long): Flow<List<ReportRow>>
    /**
     * La foto de vista previa de cada informe del proyecto [g] (0 = de todos): la portada elegida o, si no hay, la primera foto
     * (igual que [co.buildlog.app.ui.coverOf]), sin leer los demás elementos.
     */
    @Query("SELECT i.* FROM items i JOIN reports r ON r.id = i.reportId WHERE r.deletedAt = 0 AND (:g = 0 OR r.groupId = :g) AND i.id = COALESCE(" +
        "(SELECT c.id FROM items c WHERE c.id = r.coverId AND c.reportId = r.id AND c.type = 'photo' AND c.photo != ''), " +
        "(SELECT f.id FROM items f WHERE f.reportId = r.id AND f.type = 'photo' AND f.photo != '' ORDER BY f.position LIMIT 1))")
    fun covers(g: Long): Flow<List<ItemE>>
    /** Lo marcado como hallazgo en los informes del proyecto [g] (para [Finding.current]). */
    @Query("SELECT i.* FROM items i JOIN reports r ON r.id = i.reportId WHERE r.groupId = :g AND r.deletedAt = 0 AND i.status != ''")
    fun findingsOf(g: Long): Flow<List<ItemE>>
    /** Informes fuera de la papelera que tienen algo adentro (los que la sincronización sube), con su proyecto. */
    @Query("SELECT r.id AS id, r.groupId AS groupId FROM reports r JOIN groups g ON g.id = r.groupId WHERE r.deletedAt = 0 AND g.deletedAt = 0 " +
        "AND EXISTS (SELECT 1 FROM items i WHERE i.reportId = r.id)")
    suspend fun filledReports(): List<ReportGroup>
    /** El informe de cada elemento de [ids] (para «En: informe» en las fotos). */
    @Query("SELECT i.id AS item, r.title AS title FROM items i JOIN reports r ON r.id = i.reportId WHERE r.deletedAt = 0 AND i.id IN (:ids)")
    suspend fun reportTitles(ids: List<Long>): List<ItemReport>
    /** Un proyecto se borró del todo: sus fotos y videos (que siguen en DCIM/BuildLog) quedan sin proyecto. */
    @Query("UPDATE shots SET groupId = NULL WHERE groupId = :g") suspend fun unlinkShots(g: Long)
    /** Los nombres de las fotos de todos los informes (también los de la papelera): sus minimapas se conservan. */
    @Query("SELECT photo FROM items WHERE photo != ''") suspend fun photoNames(): List<String>
    /** Los nombres de las fotos de DCIM/BuildLog que la app conoce: sus minimapas se conservan. */
    @Query("SELECT name FROM shots") suspend fun shotNames(): List<String>
    /** ¿Hay alguna foto (de DCIM/BuildLog o de un informe)? Una consulta que para en la primera, sin traer los nombres (primera vez del Inicio). */
    @Query("SELECT EXISTS(SELECT 1 FROM shots) OR EXISTS(SELECT 1 FROM items WHERE type = 'photo')") suspend fun anyPhoto(): Boolean
    /** Los videos de la cámara (DCIM/BuildLog), para subirlos al Dropbox del equipo (etapa 2). */
    @Query("SELECT * FROM shots WHERE name LIKE '%.mp4'") suspend fun videos(): List<co.buildlog.app.photos.ShotE>

    // ---------- 0.21: tarjeta del proyecto, portada y buscar ----------
    /** Lo marcado como hallazgo en todos los proyectos fuera de la papelera ([ProjectStats.openFindings]). */
    @Query("SELECT r.groupId AS groupId, i.id AS id, i.beforeId AS beforeId, i.status AS status, i.station AS station FROM items i " +
        "JOIN reports r ON r.id = i.reportId JOIN groups g ON g.id = r.groupId WHERE i.status != '' AND r.deletedAt = 0 AND g.deletedAt = 0")
    fun findingRows(): Flow<List<ProjectStats.FindingRow>>
    /** Abscisas de las fotos de los informes y de DCIM/BuildLog de cada proyecto («Fotos por abscisa»). */
    @Query("SELECT r.groupId AS groupId, i.station AS station, i.lat AS lat, i.lon AS lon FROM items i JOIN reports r ON r.id = i.reportId " +
        "JOIN groups g ON g.id = r.groupId WHERE i.type = 'photo' AND i.station != '' AND r.deletedAt = 0 AND g.deletedAt = 0 " +
        "UNION ALL SELECT s.groupId AS groupId, s.station AS station, s.lat AS lat, s.lon AS lon FROM shots s JOIN groups g ON g.id = s.groupId " +
        "WHERE s.station != '' AND g.deletedAt = 0")
    fun stationRows(): Flow<List<ProjectStats.StationRow>>
    /** La primera foto de los informes de cada proyecto (portada automática), con su proyecto. */
    @Query("SELECT r.groupId AS groupId, i.* FROM items i JOIN reports r ON r.id = i.reportId WHERE i.id IN (SELECT MIN(j.id) FROM items j " +
        "JOIN reports q ON q.id = j.reportId WHERE q.deletedAt = 0 AND j.type = 'photo' AND j.photo != '' GROUP BY q.groupId)")
    fun firstPhotos(): Flow<List<GroupItem>>
    /** La primera foto de DCIM/BuildLog de cada proyecto (portada automática; los videos no). */
    @Query("SELECT * FROM shots WHERE id IN (SELECT MIN(id) FROM shots WHERE groupId IS NOT NULL AND name NOT LIKE '%.mp4' GROUP BY groupId)")
    fun firstShots(): Flow<List<co.buildlog.app.photos.ShotE>>
    /**
     * Textos y fotos de los informes que dicen [q] en su título, texto, nota o abscisa («K12+3»), los más nuevos primero; [g] = 0, de
     * todos los proyectos. [q] va con [likeArg] (sin comodines).
     */
    @Query("SELECT i.* FROM items i JOIN reports r ON r.id = i.reportId JOIN groups g ON g.id = r.groupId WHERE r.deletedAt = 0 AND g.deletedAt = 0 " +
        "AND (:g = 0 OR r.groupId = :g) AND i.type IN ('text', 'photo') AND (i.title LIKE :q ESCAPE '\\' OR i.body LIKE :q ESCAPE '\\' " +
        "OR i.note LIKE :q ESCAPE '\\' OR i.station LIKE :q ESCAPE '\\') ORDER BY i.createdAt DESC LIMIT :limit")
    suspend fun searchItems(q: String, g: Long, limit: Int): List<ItemE>
    /** Fotos y videos de DCIM/BuildLog que dicen [q] en su descripción, nota o abscisa ([g] = 0, de todos los proyectos). */
    @Query("SELECT s.* FROM shots s LEFT JOIN groups g ON g.id = s.groupId WHERE (s.groupId IS NULL OR g.deletedAt = 0) AND (:g = 0 OR s.groupId = :g) " +
        "AND (s.title LIKE :q ESCAPE '\\' OR s.note LIKE :q ESCAPE '\\' OR s.station LIKE :q ESCAPE '\\') ORDER BY s.takenAt DESC LIMIT :limit")
    suspend fun searchShots(q: String, g: Long, limit: Int): List<co.buildlog.app.photos.ShotE>
}

/** Un elemento con el proyecto de su informe. */
data class GroupItem(val groupId: Long, @Embedded val item: ItemE)

/** [q] para un LIKE con ESCAPE '\': lo escrito se busca tal cual (un «%» o un «_» no son comodines), en cualquier parte. */
fun likeArg(q: String): String = "%" + q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

/** Un informe con cuántas fotos tiene. */
data class ReportRow(@Embedded val r: ReportE, val photos: Int)
/** Un informe y su proyecto. */
data class ReportGroup(val id: Long, val groupId: Long)
/** Un elemento y el título de su informe. */
data class ItemReport(val item: Long, val title: String)

/** Carpeta en la papelera con cuántos informes trae. */
data class TrashedGroup(@Embedded val g: GroupE, val reports: Int)
/** Informe en la papelera (su carpeta no lo está), con el nombre de la carpeta y cuántas fotos tiene. */
data class TrashedReport(@Embedded val r: ReportE, val folder: String, val photos: Int)

@Database(entities = [GroupE::class, ReportE::class, ItemE::class, TemplateE::class, ShotE::class], version = 14, exportSchema = true)
abstract class Db : RoomDatabase() {
    abstract fun dao(): AppDao
    /** Fotos de la cámara guardadas en DCIM/BuildLog (modo Foto). */
    abstract fun shots(): ShotDao
    companion object {
        @Volatile private var inst: Db? = null
        fun open(c: Context): Db = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "informes.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
                    MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14)
                .build().also { inst = it }
        }

        /** Cierra la base compartida (antes de restaurar una copia de seguridad). */
        fun closeShared() = synchronized(this) { inst?.close(); inst = null }

        /** v1 → v2: «página completa» y fecha de cada elemento. Solo agrega columnas; no toca datos existentes. */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN fullPage INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE items ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v2 → v3: abscisa, GPS, foto «antes» (seguimiento) y estado de hallazgo. Solo agrega columnas. */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN station TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE items ADD COLUMN lat REAL")
                db.execSQL("ALTER TABLE items ADD COLUMN lon REAL")
                db.execSQL("ALTER TABLE items ADD COLUMN beforeId INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE items ADD COLUMN status TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v3 → v4: secciones del PDF (un texto puede cambiar el diseño de las fotos que siguen). Solo agrega una columna. */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN layout TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v4 → v5: filtro de color de cada foto. Solo agrega una columna. */
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN filter TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v6 → v7: fotos que pertenecen a un texto (de 1 a 4). Solo agrega una columna. */
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN parentId INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v7 → v8: informe cerrado (fecha; 0 = abierto). Solo agrega una columna. */
        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE reports ADD COLUMN closedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v8 → v9: papelera (fecha en que se mandó a la papelera; 0 = no) de carpetas e informes; rumbo, altitud y dirección
         * de las fotos (cámara de BuildLog). Solo agrega columnas.
         */
        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE groups ADD COLUMN deletedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE reports ADD COLUMN deletedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE items ADD COLUMN heading REAL")
                db.execSQL("ALTER TABLE items ADD COLUMN alt REAL")
                db.execSQL("ALTER TABLE items ADD COLUMN address TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v9 → v10: fotos de la cámara guardadas en DCIM/BuildLog (tabla nueva `shots`, [ShotE]). No toca lo que ya había. */
        val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `shots` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `uri` TEXT NOT NULL, " +
                    "`folder` TEXT NOT NULL, `name` TEXT NOT NULL, `takenAt` INTEGER NOT NULL, `lat` REAL, `lon` REAL, `alt` REAL, `heading` REAL, " +
                    "`address` TEXT NOT NULL, `title` TEXT NOT NULL, `station` TEXT NOT NULL, `note` TEXT NOT NULL, `itemId` INTEGER NOT NULL, " +
                    "`marked` INTEGER NOT NULL)")
            }
        }

        /** v10 → v11: número consecutivo y precisión del GPS de cada foto (cámara de BuildLog). Solo agrega columnas. */
        val SQL_10_11 = listOf(
            "ALTER TABLE items ADD COLUMN seq INTEGER NOT NULL DEFAULT 0", "ALTER TABLE items ADD COLUMN acc REAL",
            "ALTER TABLE shots ADD COLUMN seq INTEGER NOT NULL DEFAULT 0", "ALTER TABLE shots ADD COLUMN acc REAL",
        )
        val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { SQL_10_11.forEach { db.execSQL(it) } }
        }

        /**
         * v11 → v12 (etapa 2, el proyecto como centro): «Archivar» y los datos del proyecto para la marquilla en `groups`, y el
         * proyecto de cada foto o video en `shots` (con su índice, para contar por proyecto). Agrega columnas sin tocar lo que había.
         */
        val SQL_11_12 = listOf(
            "ALTER TABLE groups ADD COLUMN archivedAt INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE groups ADD COLUMN info TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE shots ADD COLUMN groupId INTEGER",
            "CREATE INDEX IF NOT EXISTS `index_shots_groupId` ON `shots` (`groupId`)",
        )
        val MIGRATION_11_12 = object : androidx.room.migration.Migration(11, 12) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                SQL_11_12.forEach { db.execSQL(it) }
                linkShots(db)
            }
        }

        /**
         * Liga las fotos que ya existen a su proyecto, cruzando su carpeta de DCIM/BuildLog con el nombre del proyecto
         * ([co.buildlog.app.photos.DcimNames.groupFor]: sin tildes ni mayúsculas; prefiere el que no está en la papelera). Las de
         * «Sin proyecto» o de una carpeta sin proyecto quedan sin ligar (nulo).
         */
        fun linkShots(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            val groups = db.query("SELECT id, name, createdAt, deletedAt FROM groups").use { c ->
                buildList { while (c.moveToNext()) add(GroupE(c.getLong(0), c.getString(1) ?: "", c.getLong(2), c.getLong(3))) }
            }
            val folders = db.query("SELECT DISTINCT folder FROM shots WHERE groupId IS NULL").use { c ->
                buildList { while (c.moveToNext()) c.getString(0)?.let { add(it) } }
            }
            for (f in folders) co.buildlog.app.photos.DcimNames.groupFor(f, groups)?.let { gid ->
                db.execSQL("UPDATE shots SET groupId = ? WHERE groupId IS NULL AND folder = ?", arrayOf<Any>(gid, f))
            }
        }

        /**
         * v12 → v13 («Fotos» con un informe elegido): de qué foto de DCIM/BuildLog salió cada foto del informe, para saber en qué
         * informes está una foto (pueden ser varios). Solo agrega una columna; lo de antes sigue ligado por `shots.itemId`.
         */
        val SQL_12_13 = listOf("ALTER TABLE items ADD COLUMN shotId INTEGER NOT NULL DEFAULT 0")
        val MIGRATION_12_13 = object : androidx.room.migration.Migration(12, 13) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { SQL_12_13.forEach { db.execSQL(it) } }
        }

        /**
         * v13 → v14 (0.22, ficha del hallazgo): el seguimiento de cada hallazgo, quién y cuándo cambió su estado ([FindingTrail]).
         * Solo agrega una columna; los hallazgos de antes quedan sin líneas.
         */
        val SQL_13_14 = listOf("ALTER TABLE items ADD COLUMN trail TEXT NOT NULL DEFAULT ''")
        val MIGRATION_13_14 = object : androidx.room.migration.Migration(13, 14) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { SQL_13_14.forEach { db.execSQL(it) } }
        }

        /** v5 → v6: portada y etiquetas del informe; tipo de hallazgo. Solo agrega columnas. */
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE reports ADD COLUMN coverId INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE reports ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE items ADD COLUMN kind TEXT NOT NULL DEFAULT ''")
            }
        }
    }
}
