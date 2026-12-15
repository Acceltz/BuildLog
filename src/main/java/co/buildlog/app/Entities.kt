package co.buildlog.app

import androidx.room.*

/** Un proyecto (en la base se llama «grupo» y su tabla `groups`; en la app se dice «Proyecto», antes «Carpeta»). */
@Entity(tableName = "groups")
data class GroupE(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val createdAt: Long,
    /** En la papelera desde esta fecha (con sus informes); 0 = no. Pasados [TRASH_DAYS] días se borra del todo. (v9) */
    @ColumnInfo(defaultValue = "0") val deletedAt: Long = 0,
    /** Archivado desde esta fecha (sale de la lista del inicio y queda en «Archivados»); 0 = no. No borra nada. (v12) */
    @ColumnInfo(defaultValue = "0") val archivedAt: Long = 0,
    /** Datos del proyecto para la marquilla de los planos ([ProjectInfo] en JSON); "" = sin datos. (v12) */
    @ColumnInfo(defaultValue = "''") val info: String = "",
) {
    val archived get() = archivedAt > 0
    fun projectInfo() = ProjectInfo.parse(info)
}

/** Días que algo pasa en la papelera antes de borrarse del todo. */
const val TRASH_DAYS = 30

@Entity(
    tableName = "reports", indices = [Index("groupId")],
    foreignKeys = [ForeignKey(GroupE::class, ["id"], ["groupId"], onDelete = ForeignKey.CASCADE)]
)
data class ReportE(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val groupId: Long, val title: String, val createdAt: Long,
    /** Foto de portada: vista previa del informe y foto de la portada del PDF; 0 = la primera foto (y ninguna en el PDF). (v6) */
    @ColumnInfo(defaultValue = "0") val coverId: Long = 0,
    /** Etiquetas del tipo de informe separadas por coma («SST,AMBIENTAL»): claves de [Components] o texto libre. (v6) */
    @ColumnInfo(defaultValue = "''") val tags: String = "",
    /** Cerrado (fecha) para no cambiarlo sin querer; 0 = abierto. Se puede reabrir. No cuenta para la sincronización. (v8) */
    @ColumnInfo(defaultValue = "0") val closedAt: Long = 0,
    /** En la papelera desde esta fecha; 0 = no. No se sincroniza ni sale en las listas. (v9) */
    @ColumnInfo(defaultValue = "0") val deletedAt: Long = 0,
) {
    val closed get() = closedAt > 0
    fun tagList() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}

@Entity(
    tableName = "items", indices = [Index("reportId")],
    foreignKeys = [ForeignKey(ReportE::class, ["id"], ["reportId"], onDelete = ForeignKey.CASCADE)]
)
data class ItemE(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    // "text" | "photo" | "table" (body = JSON de [TableData]) | "sketch" (plano, etapa 2: body = «<id>#<rev>», [co.buildlog.app.sketch.PlanRef])
    val reportId: Long, val position: Int, val type: String,
    val title: String = "", val body: String = "", val photo: String = "", val note: String = "",
    val ann: String = "[]",
    /** La foto va sola en su página del PDF aunque el diseño sea de varias por página. (v2) */
    @ColumnInfo(defaultValue = "0") val fullPage: Boolean = false,
    /** Cuándo se agregó al informe; 0 en elementos anteriores a la v2 (se usa la fecha del archivo). */
    @ColumnInfo(defaultValue = "0") val createdAt: Long = 0,
    /** Abscisa o ubicación en la obra («K0+120 costado derecho», «Piso 3, eje B»). (v3) */
    @ColumnInfo(defaultValue = "''") val station: String = "",
    /** Coordenadas GPS de la foto (de la cámara o de los datos de la foto); nulas si no se conocen. (v3) */
    val lat: Double? = null, val lon: Double? = null,
    /** Id de la foto «antes» de la que esta es seguimiento («después»); 0 = ninguna. Puede estar en otro informe del grupo. (v3) */
    @ColumnInfo(defaultValue = "0") val beforeId: Long = 0,
    /** Hallazgo: "" = no es hallazgo; si no, uno de [Finding]. (v3) */
    @ColumnInfo(defaultValue = "''") val status: String = "",
    /** En un texto: empieza una sección del PDF con este diseño de fotos (FOUR, TWO, GRID…); "" = no es sección. (v4) */
    @ColumnInfo(defaultValue = "''") val layout: String = "",
    /** Filtro de color de la foto ([PhotoFilter]); "" = original. (v5) */
    @ColumnInfo(defaultValue = "''") val filter: String = "",
    /** Tipo de hallazgo: «COMPONENTE|tipo» (p. ej. «SST|Trabajo en alturas sin protección»); "" = sin tipo. (v6) */
    @ColumnInfo(defaultValue = "''") val kind: String = "",
    /** Foto de un texto: va en la fila de fotos (1 a 4) debajo de ese texto, en el informe y en el PDF; 0 = foto suelta. (v7) */
    @ColumnInfo(defaultValue = "0") val parentId: Long = 0,
    /** Hacia dónde apuntaba la cámara (rumbo en grados desde el norte, 0 a 360); nulo si no se sabe. De la cámara de BuildLog. (v9) */
    val heading: Double? = null,
    /** Altitud en metros (del GPS); nula si no se sabe. (v9) */
    val alt: Double? = null,
    /** Dirección del lugar (calle, ciudad), buscada con el GPS al tomar la foto o escrita a mano; "" si no hay. (v9) */
    @ColumnInfo(defaultValue = "''") val address: String = "",
    /** Número consecutivo de la foto en su proyecto, tomado al disparar con la cámara de BuildLog; 0 = no tiene. (v11) */
    @ColumnInfo(defaultValue = "0") val seq: Int = 0,
    /** Precisión del GPS (metros) al tomar la foto; nula si no se sabe. (v11) */
    val acc: Double? = null,
    /**
     * Foto de DCIM/BuildLog (id de `shots`) de la que salió esta foto del informe; 0 = ninguna o de antes de la v13 (entonces vale
     * `shots.itemId`, que guarda solo el último informe). No va en la huella: no cambia el PDF. (v13)
     */
    @ColumnInfo(defaultValue = "0") val shotId: Long = 0,
    /**
     * Seguimiento del hallazgo: cada cambio de estado con cuándo y quién ([FindingTrail]); "" = sin cambios anotados (o de antes de
     * la v14). No va en la huella: no cambia el PDF. (v14)
     */
    @ColumnInfo(defaultValue = "''") val trail: String = "",
)

/** Estados de un hallazgo. */
object Finding {
    const val OPEN = "ABIERTO"
    const val PROGRESS = "EN_PROCESO"
    const val CLOSED = "CERRADO"
    val all = listOf(OPEN, PROGRESS, CLOSED)
    fun label(s: String) = when (s) { OPEN -> "Abierto"; PROGRESS -> "En proceso"; CLOSED -> "Cerrado"; else -> "" }
    /** Tipo de hallazgo para mostrar: «SST · Trabajo en alturas sin protección». */
    fun kindLabel(k: String): String {
        if (k.isEmpty()) return ""
        val c = k.substringBefore('|', ""); val t = k.substringAfter('|')
        val comp = Components.byKey(c)?.short ?: c
        return if (comp.isEmpty()) t else "$comp · $t"
    }
    /**
     * La foto que hace de «antes» de [b] en el PDF: ella misma si es una foto con imagen; si es un texto (el hallazgo que deja «No» en
     * la lista de chequeo, o un texto con fotos), su primera foto por posición, como la guía de la cámara y la ficha. [kidsOf]: fotos
     * de un texto. Nula si no hay ninguna.
     */
    fun beforePhoto(b: ItemE?, kidsOf: (Long) -> List<ItemE>): ItemE? = when {
        b == null -> null
        b.type == "text" -> kidsOf(b.id).filter { it.type == "photo" && it.photo.isNotEmpty() }.minByOrNull { it.position }
        else -> b.takeIf { it.photo.isNotEmpty() }
    }
    /** Color (ARGB) del estado: rojo, naranja, verde. */
    fun color(s: String): Int = when (s) { OPEN -> 0xFFC62828.toInt(); PROGRESS -> 0xFFEF6C00.toInt(); CLOSED -> 0xFF2E7D32.toInt(); else -> 0xFF757575.toInt() }

    /**
     * Hallazgos vigentes de una obra: los marcados, quitando los que ya tienen una foto de seguimiento que también es hallazgo
     * (el estado al día es el del seguimiento más reciente).
     */
    fun current(items: List<ItemE>): List<ItemE> {
        val marked = items.filter { it.status.isNotEmpty() }
        val superseded = marked.map { it.beforeId }.filter { it != 0L }.toSet()
        return marked.filter { it.id !in superseded }
    }
}

@Entity(tableName = "templates")
data class TemplateE(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val text: String)
