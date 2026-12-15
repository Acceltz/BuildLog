package co.buildlog.app.photos

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cola de guardado de la cámara de BuildLog: un solo hilo, en el orden en que se tomaron las fotos, y sigue aunque se salga de la
 * cámara (no depende de la pantalla). Primero las fotos; las copias con marca ([later]) cuando no hay fotos esperando.
 */
object ShotQueue {
    /** Lo que falta por guardar (fotos y copias con marca), para el «guardando N» de la cámara. */
    val pending = MutableStateFlow(0)
    /** Miniatura de la última foto guardada (para el botón de la cámara). */
    val thumb = MutableStateFlow<Bitmap?>(null)
    private val photos = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val marks = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val photosLeft = AtomicInteger()

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            while (true) {
                val job = photos.tryReceive().getOrNull() ?: marks.tryReceive().getOrNull()
                    ?: select { photos.onReceive { it }; marks.onReceive { it } }
                try { job() } catch (e: CancellationException) { throw e } catch (e: Throwable) { } finally { pending.update { it - 1 } }
            }
        }
    }

    /** Una foto por guardar (en orden). */
    fun add(job: suspend () -> Unit) {
        pending.update { it + 1 }; photosLeft.incrementAndGet()
        photos.trySend { try { job() } finally { photosLeft.decrementAndGet() } }
    }

    /** Algo que puede esperar a que no haya fotos por guardar (la copia con marca). */
    fun later(job: suspend () -> Unit) { pending.update { it + 1 }; marks.trySend(job) }

    /** Dentro de una foto: es la última que falta (vale la pena hacer su miniatura). */
    val lastPhoto get() = photosLeft.get() <= 1
}
