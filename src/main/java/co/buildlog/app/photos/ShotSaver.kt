package co.buildlog.app.photos

import co.buildlog.app.*
import co.buildlog.app.camera.CamShot
import android.content.Context
import android.net.Uri
import java.io.File

/** Lo que se hace con cada foto de la cámara de BuildLog, dentro de [ShotQueue]. */
object ShotSaver {
    /**
     * [f]: la foto de CameraX (en cache/camera; se borra al terminar, con sus datos de [PendingShots]). Con [folder] va limpia a DCIM/BuildLog/[folder], con su EXIF
     * y su fila; con [toReport], al informe (da el id del elemento nuevo). [mark]: líneas y estilo de la copia con marca (nulo = sin
     * copia), que se hace después de las fotos que esperan. Devuelve un aviso para el usuario si algo falló.
     * Si no entra al informe (base llena, sin memoria, informe borrado), igual va a DCIM/BuildLog ([dcimFolder]) y se avisa; si
     * tampoco llega ahí, el temporal no se borra: se vuelve a intentar al abrir la app ([PendingShots.left]).
     */
    suspend fun save(c: Context, f: File, takenAt: Long, folder: String?, shot: CamShot, mark: Pair<List<String>, Stamp.Style>?,
                     toReport: (suspend () -> Long?)?, crop: Float = 0f, map: File? = null): String? {
        val shots = Db.open(c).shots()
        var row: ShotE? = null
        var warn: String? = null
        var lost = false
        var inDcim = false
        try {
            // Pantalla completa o cuadrada: se recorta a lo que se veía (si no se puede, queda entera).
            if (crop > 0f) PhotoCrop.crop(f, crop)
            // Primero al informe, con la foto tal como la dio la cámara (como antes de DCIM/BuildLog).
            val itemId = report(toReport)
            lost = toReport != null && itemId == 0L
            // El minimapa queda con el nombre de la foto del informe: el PDF lo dibuja en la marca.
            if (map != null && itemId != 0L) runCatching { Db.open(c).dao().item(itemId) }.getOrNull()?.let { co.buildlog.app.camera.MiniMap.keep(c, map, it.photo) }
            val dest = dcimFolder(folder, lost, DcimStore.available)
            if (dest != null) {
                // El EXIF va en la foto antes de copiarla: así la galería, Google Fotos u otros programas ven dónde, cuándo y hacia dónde.
                runCatching { ExifData.write(f, ExifData.tags(takenAt, shot.lat, shot.lon, shot.alt, shot.heading, shot.title)) }
                // Nombre con el patrón elegido (de SelloCam); vacío = el de siempre. Si ya existe, Android le agrega « (1)».
                val name = DcimNames.fileName(takenAt, co.buildlog.app.camera.CamPrefs.names(c), dest, co.buildlog.app.camera.MarkProfiles.active(c), shot.seq)
                val saved = DcimStore.copyIn(c, f, dest, name, takenAt)
                if (saved != null) {
                    inDcim = true
                    val s = ShotE(uri = saved.first.toString(), folder = dest, name = saved.second, takenAt = takenAt, lat = shot.lat, lon = shot.lon,
                        alt = shot.alt, heading = shot.heading, address = Limits.cut(shot.address.trim(), Limits.ADDRESS),
                        title = shot.title.trim(), station = shot.station.trim(), note = shot.note.trim(), itemId = itemId,
                        seq = shot.seq, acc = shot.acc, groupId = runCatching { ShotLinks.groupFor(c, dest, itemId) }.getOrNull())
                    // Con la base llena la fila no entra, pero la foto ya está en DCIM/BuildLog (sale en «Fotos» al leer la carpeta).
                    row = try { s.copy(id = shots.insert(s)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                    if (map != null) co.buildlog.app.camera.MiniMap.keep(c, map, saved.second)
                    PhotoLibrary.markSeen(c, listOf(dest))
                }
            }
            warn = warning(lost, dest, inDcim, toReport != null)
            // Miniatura solo de la última que falta (con 50 fotos en espera no se leen todas).
            if (ShotQueue.lastPhoto) Img.load(f, 240)?.let { b ->
                val up = Img.upright(b, Img.orientation(c, Uri.fromFile(f)))
                if (up !== b) b.recycle()
                ShotQueue.thumb.value = up
            }
        } finally {
            // Sin informe ni DCIM la foto no se borra: queda con sus datos y se vuelve a intentar al abrir la app.
            if (canDelete(lost, inDcim, toReport != null)) { f.delete(); map?.delete(); PendingShots.done(f) }
        }
        val r = row
        if (r != null && mark != null && mark.first.isNotEmpty()) ShotQueue.later {
            val now = shots.get(r.id) ?: return@later
            // Si no se pudo (sin espacio o sin memoria), la foto limpia ya está: en «Fotos» sale sin la «M».
            if (MarkedCopy.create(c, now, mark.first, mark.second)) shots.update(now.copy(marked = true))
        }
        return warn
    }

    /** Agrega la foto al informe con [add]; un error (base llena, sin memoria) no corta lo demás: da 0, como si no hubiera entrado. */
    internal suspend fun report(add: (suspend () -> Long?)?): Long =
        try { add?.invoke() ?: 0L } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { 0L }

    /** La carpeta de DCIM/BuildLog: la elegida; si no iba a DCIM y no entró al informe ([lost]), «Sin proyecto», para no perderla. */
    internal fun dcimFolder(chosen: String?, lost: Boolean, dcim: Boolean): String? =
        chosen ?: if (lost && dcim) DcimNames.NO_PROJECT else null

    /** El aviso para el usuario según dónde quedó la foto; nulo si quedó donde debía. */
    internal fun warning(lost: Boolean, folder: String?, inDcim: Boolean, report: Boolean = true): String? = when {
        lost && inDcim -> "No se pudo agregar la foto al informe: quedó en DCIM/BuildLog/$folder. Agrégala desde «Fotos»."
        lost -> "No se pudo guardar la foto en el informe ni en DCIM/BuildLog (¿falta espacio?): quedó en la app y se volverá a intentar al abrirla."
        // Modo Foto (sin informe): la foto no está en ningún lado; el temporal queda y se vuelve a intentar.
        !report && folder != null && !inDcim -> "No se pudo guardar la foto en DCIM/BuildLog (¿falta espacio?): quedó en la app y se volverá a intentar al abrirla."
        folder != null && !inDcim -> "No se pudo guardar la foto en DCIM/BuildLog (¿falta espacio?)"
        else -> null
    }

    /**
     * El temporal de la cámara solo se borra si la foto quedó en DCIM/BuildLog o en el informe ([report]: iba a uno). En modo Foto
     * (sin informe) y sin DCIM queda para volver a intentarlo (auditoría 2026-12-14, hallazgo 2).
     */
    internal fun canDelete(lost: Boolean, inDcim: Boolean, report: Boolean = true) = inDcim || (report && !lost)
}
