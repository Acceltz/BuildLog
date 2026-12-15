package co.buildlog.app.camera

import co.buildlog.app.ItemE

/** La foto de «antes» que sirve de guía en la cámara cuando se toma la de «después» (sin Android: se prueba en el PC). */
object BeforeGuide {
    /** Cuánto se ve la guía encima de la cámara (≈ 35 %). */
    const val ALPHA = 0.35f

    /**
     * La foto que se pone de guía para [beforeId], entre los elementos [items] de su informe: ese mismo elemento si es una foto con
     * imagen; si es un texto (u otro elemento), su primera foto (por posición). Nula si no hay ninguna: entonces no sale el botón «Guía».
     */
    fun photoFor(items: List<ItemE>, beforeId: Long): ItemE? {
        if (beforeId == 0L) return null
        val b = items.firstOrNull { it.id == beforeId } ?: return null
        if (b.type == "photo") return b.takeIf { it.photo.isNotBlank() }
        return items.filter { it.parentId == b.id && it.type == "photo" && it.photo.isNotBlank() }.minByOrNull { it.position }
    }
}
