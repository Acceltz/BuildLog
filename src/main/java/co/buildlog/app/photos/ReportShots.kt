package co.buildlog.app.photos

import co.buildlog.app.*

/**
 * «Fotos» con un informe elegido: qué fotos están en él, y agregar o quitar una con un toque (pedido del 2026-12-13). Agregar usa el
 * camino de siempre de «Agregar a un informe» ([Store.import]) y nunca duplica; quitar borra solo el elemento del informe (la foto
 * sigue en DCIM/BuildLog y en «Fotos») y se puede deshacer dejándolo igual que antes. El informe queda cambiado porque cambian sus
 * elementos: la huella de la sincronización ([Sync.fingerprint]) lo vuelve a subir, sin tocar la sincronización.
 */
object ReportShots {
    /** Lo que se usa de la base (en el PC, una de mentira). */
    interface Store {
        /** Los elementos del informe [rid], en su orden. */
        suspend fun items(rid: Long): List<ItemE>
        suspend fun item(id: Long): ItemE?
        suspend fun shot(id: Long): ShotE?
        /** El camino de siempre de «Agregar a un informe» (importShot): datos, EXIF, ubicación, número y lugar; da el id nuevo. */
        suspend fun import(rid: Long, s: ShotE): Long?
        suspend fun update(i: ItemE)
        /** La foto [shotId] apunta al elemento [itemId] («En: informe» en «Fotos»). */
        suspend fun link(shotId: Long, itemId: Long)
        /** Borra solo la fila del elemento: ni su copia (por «Deshacer») ni nada de DCIM/BuildLog. */
        suspend fun delete(id: Long)
        /** Vuelve a poner el elemento con su mismo id. */
        suspend fun insert(i: ItemE)
        suspend fun shiftFrom(rid: Long, from: Int)
        /** Borra la copia de la foto que guarda el informe (archivo de la app, no el de DCIM/BuildLog). */
        suspend fun deleteCopy(photo: String)
    }

    /**
     * El elemento de [items] (los de un informe) que salió de la foto [s]; nulo = no está. Desde la v13 el elemento lo dice
     * ([ItemE.shotId]); los de antes, por [ShotE.itemId], que guarda el último informe al que se agregó.
     */
    fun itemOf(s: ShotE, items: List<ItemE>): ItemE? =
        items.firstOrNull { it.type == "photo" && (it.shotId == s.id || (it.shotId == 0L && it.id == s.itemId)) }

    /** Las fotos de [shots] que están en el informe de [items], con su elemento (por id de la foto). */
    fun inReport(shots: List<ShotE>, items: List<ItemE>): Map<Long, ItemE> =
        shots.mapNotNull { s -> itemOf(s, items)?.let { s.id to it } }.toMap()

    /** Qué hace tocar una foto con un informe elegido. */
    sealed interface Tap {
        data object Add : Tap
        /** Quitar [item]; con [losses] no vacío, antes se pregunta diciendo qué se pierde. */
        data class Remove(val item: ItemE, val losses: List<String>) : Tap
        /** Los videos no van a los informes. */
        data object Video : Tap
        /** El informe está cerrado: no se cambia. */
        data object Closed : Tap
    }

    /**
     * Tocar la foto [name] (con su fila [s]; nula = de otra app, aún sin fila) con el informe [r] elegido. [items]: las fotos de los
     * informes del proyecto de [r] (para saber si está y si otra foto es su «después»).
     */
    fun tap(name: String, s: ShotE?, r: ReportE, items: List<ItemE>): Tap {
        if (DcimNames.isVideo(name)) return Tap.Video
        if (r.closed) return Tap.Closed
        val i = s?.let { itemOf(it, items.filter { x -> x.reportId == r.id }) } ?: return Tap.Add
        return Tap.Remove(i, losses(i, s, items, r))
    }

    /**
     * Lo que se pierde al quitar [i] del informe [r]: lo que se escribió, dibujó o eligió en el informe y no está en la foto [s] de
     * DCIM/BuildLog (al volver a agregarla llegaría sin eso). Vacío = se quita de una vez, con «Deshacer». [items]: las fotos de los
     * informes del proyecto (el «después» de [i] puede estar en otro informe).
     */
    fun losses(i: ItemE, s: ShotE, items: List<ItemE>, r: ReportE): List<String> = buildList {
        if (i.title.trim() != s.title.trim()) add("la descripción que escribiste en el informe")
        if (i.station.trim() != s.station.trim()) add("la abscisa que escribiste en el informe")
        if (i.note.trim() != s.note.trim()) add("la nota que escribiste en el informe")
        if (AnnJson.parse(i.ann).isNotEmpty()) add("los dibujos (anotaciones)")
        if (i.beforeId != 0L || items.any { it.beforeId == i.id }) add("el enlace antes/después")
        if (i.status.isNotEmpty()) add("el estado de hallazgo")
        if (r.coverId == i.id) add("la portada del informe")
    }

    /** Agrega la foto [s] al informe [rid] si no está; da el id de su elemento (el que ya tenía, si estaba). Nulo si no se pudo. */
    suspend fun add(st: Store, rid: Long, s: ShotE): Long? {
        val now = st.shot(s.id) ?: s
        itemOf(now, st.items(rid))?.let { return it.id }
        val id = st.import(rid, now) ?: return null
        // El elemento de antes de la v13 al que apuntaba la foto queda ligado a ella: si no, al apuntar al nuevo ese informe la perdería.
        if (now.itemId != 0L && now.itemId != id) st.item(now.itemId)?.takeIf { it.shotId == 0L && it.type == "photo" }?.let { st.update(it.copy(shotId = now.id)) }
        st.link(now.id, id)
        return id
    }

    /** Para «Deshacer»: el elemento tal como estaba y la foto de la que salió. */
    data class Undo(val item: ItemE, val shotId: Long)

    /** Quita la foto [s] del informe [rid] (solo su elemento); nulo si no estaba. */
    suspend fun remove(st: Store, rid: Long, s: ShotE): Undo? {
        val i = itemOf(st.shot(s.id) ?: s, st.items(rid)) ?: return null
        st.delete(i.id)
        return Undo(i, s.id)
    }

    /**
     * Vuelve a poner el elemento quitado, igual (id, lugar, datos y vínculos). Si ya hay otro en su lugar, los de ahí en adelante
     * bajan uno. Falso si no hace falta: ya volvió, o la foto se volvió a agregar mientras tanto (no se duplica).
     */
    suspend fun undo(st: Store, u: Undo): Boolean {
        val i = u.item
        if (st.item(i.id) != null) return false
        val items = st.items(i.reportId)
        if (st.shot(u.shotId)?.let { itemOf(it, items) } != null) return false
        if (items.any { it.position == i.position }) st.shiftFrom(i.reportId, i.position)
        st.insert(i)
        return true
    }

    /** Ya no se puede deshacer: si el elemento no volvió, se borra la copia de la foto que guardaba el informe. */
    suspend fun forget(st: Store, u: Undo) {
        if (u.item.photo.isNotEmpty() && st.item(u.item.id) == null) st.deleteCopy(u.item.photo)
    }
}

/** Las fotos de un texto (0.23, «Editar texto › Fotos › Del proyecto»): un texto lleva hasta [MAX_TEXT_PHOTOS]. */
object TextPhotos {
    fun count(items: List<ItemE>, textId: Long) = items.count { it.parentId == textId && it.type == "photo" }
    /** [adding]: las que todavía están entrando (tocadas seguido, antes de que la lista las muestre). */
    fun full(items: List<ItemE>, textId: Long, adding: Int = 0) = count(items, textId) + adding >= MAX_TEXT_PHOTOS
}
