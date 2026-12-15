package co.buildlog.app.photos

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * Foto de la cámara de BuildLog guardada en DCIM/BuildLog/<proyecto> (base v10): dónde está el archivo limpio y los datos
 * que se escribieron o midieron al tomarla. No es un elemento de ningún informe: si se agregó a uno, [itemId] dice a cuál.
 */
@Entity(tableName = "shots", indices = [Index("groupId")])
data class ShotE(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Dirección de la foto limpia en MediaStore (content://…). */
    val uri: String,
    /** Proyecto: la carpeta dentro de DCIM/BuildLog. */
    val folder: String,
    /** Nombre del archivo limpio («BuildLog_20261212_083015_123.jpg»). */
    val name: String,
    val takenAt: Long,
    val lat: Double? = null, val lon: Double? = null, val alt: Double? = null,
    /** Rumbo de la cámara al norte verdadero (0 a 360). */
    val heading: Double? = null,
    val address: String = "",
    /** Descripción. */
    val title: String = "",
    /** Abscisa. */
    val station: String = "",
    val note: String = "",
    /** Elemento del informe al que se agregó; 0 = a ninguno. */
    val itemId: Long = 0,
    /** Tiene al lado la copia con la marca («…-marca.jpg»). */
    val marked: Boolean = false,
    /** Número consecutivo en su proyecto, tomado al disparar; 0 = no tiene. (v11) */
    @androidx.room.ColumnInfo(defaultValue = "0") val seq: Int = 0,
    /** Precisión del GPS (metros) al tomar la foto o el video; nula si no se sabe. (v11) */
    val acc: Double? = null,
    /**
     * Proyecto (id de `groups`) de la foto o el video; nulo = no se sabe (se busca por el nombre de [folder]). Con él, renombrar el
     * proyecto no deja sus fotos sueltas aunque la carpeta de DCIM conserve el nombre de antes. (v12)
     */
    val groupId: Long? = null,
)

@Dao
interface ShotDao {
    @Query("SELECT * FROM shots ORDER BY takenAt DESC") fun all(): Flow<List<ShotE>>
    @Query("SELECT * FROM shots") suspend fun list(): List<ShotE>
    @Query("SELECT * FROM shots WHERE id = :id") suspend fun get(id: Long): ShotE?
    /** La fila de la foto en [uri] (la primera, si por algo hubiera dos). */
    @Query("SELECT * FROM shots WHERE uri = :uri ORDER BY id LIMIT 1") suspend fun byUri(uri: String): ShotE?
    @Insert suspend fun insert(s: ShotE): Long
    @Update suspend fun update(s: ShotE)
    @Query("DELETE FROM shots WHERE id IN (:ids)") suspend fun delete(ids: List<Long>)
    /** Carpetas de DCIM/BuildLog con fotos sin proyecto conocido (para ligarlas por el nombre). */
    @Query("SELECT DISTINCT folder FROM shots WHERE groupId IS NULL") suspend fun unlinkedFolders(): List<String>
    @Query("UPDATE shots SET groupId = :gid WHERE groupId IS NULL AND folder = :folder") suspend fun link(folder: String, gid: Long)
    /** El proyecto de la última foto ligada de la carpeta [folder] (sigue valiendo después de renombrar el proyecto). */
    @Query("SELECT groupId FROM shots WHERE folder = :folder AND groupId IS NOT NULL ORDER BY takenAt DESC LIMIT 1") suspend fun lastGroupIn(folder: String): Long?
}
