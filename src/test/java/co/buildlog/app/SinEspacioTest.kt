package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/**
 * Teléfono sin espacio (etapa 3, un teléfono virtual de 2 GB con el almacenamiento lleno): guardar un cambio o abrir la app fallaba con
 * «ENOSPC» o «SQLITE_FULL» y la app se cerraba. [NoSpace.matches] reconoce esos errores (también envueltos en otros) para
 * avisar en vez de cerrarse; cualquier otro error sigue cerrando la app como antes (no se esconden fallas de verdad).
 */
class SinEspacioTest {
    @Test fun reconoceLosErroresDeEspacio() {
        assertTrue(NoSpace.matches(IOException("write failed: ENOSPC (No space left on device)")))
        assertTrue(NoSpace.matches(RuntimeException("database or disk is full (code 13 SQLITE_FULL)")))
        assertTrue(NoSpace.matches(RuntimeException("disk I/O error (code 4874 SQLITE_IOERR_SHMSIZE): , while compiling: PRAGMA journal_mode")))
        assertTrue(NoSpace.matches(IllegalStateException("al guardar", IOException("No space left on device"))))
    }

    @Test fun losDemasNo() {
        assertFalse(NoSpace.matches(IOException("Permission denied")))
        assertFalse(NoSpace.matches(NullPointerException()))
        assertFalse(NoSpace.matches(RuntimeException("disk I/O error (code 10 SQLITE_IOERR)")))
        assertFalse(NoSpace.matches(kotlinx.coroutines.CancellationException("x")))
    }

    @Test fun elAvisoDiceQueHacer() {
        assertTrue(NoSpace.MESSAGE.contains("espacio"))
        assertTrue(NoSpace.MESSAGE.contains("Libera"))
        assertTrue(NoSpace.OPEN.contains("Libera"))
    }

    /**
     * Al abrir la app sin espacio la base no se abre (SQLITE_IOERR_SHMSIZE) y la app se cerraba. [NoSpace.blocks] decide si se
     * muestra la pantalla «Sin espacio»: solo con muy poco espacio se prueba abrir la base (con espacio no se toca: no demora).
     */
    @Test fun alAbrir_soloConMuyPocoEspacioSePruebaLaBase() {
        var tried = 0
        assertFalse(NoSpace.blocks(50L shl 20) { tried++ })
        assertEquals(0, tried)
        assertFalse(NoSpace.blocks(0) { tried++ }) // poco espacio, pero la base abre
        assertEquals(1, tried)
        assertTrue(NoSpace.blocks(0) { throw RuntimeException("disk I/O error (code 4874 SQLITE_IOERR_SHMSIZE)") })
        assertTrue(NoSpace.blocks(1000) { throw IOException("ENOSPC") })
        // Otro error al abrir: no es falta de espacio; sigue como siempre (la app lo verá al usar la base).
        assertFalse(NoSpace.blocks(0) { throw IllegalStateException("otra cosa") })
    }

    /**
     * Exportar sin espacio dejaba un PDF de 0 bytes en files/exports (etapa 3: `doc.save` crea el archivo y falla al escribir).
     * [writeOrDelete] borra lo que quedó a medias y deja pasar el error; si sale bien, el archivo queda.
     */
    @Test fun archivoQueFallaAlEscribir_noQueda() {
        val f = java.io.File.createTempFile("informe", ".pdf").apply { delete() }
        try {
            writeOrDelete(f) { f.writeText(""); throw IOException("write failed: ENOSPC (No space left on device)") }
            fail("el error debe seguir")
        } catch (e: IOException) { assertTrue(e.message!!.contains("ENOSPC")) }
        assertFalse("quedó un archivo a medias", f.exists())
        assertEquals(5, writeOrDelete(f) { f.writeText("hola!"); 5 })
        assertEquals("hola!", f.readText())
        f.delete()
    }

    /** Guardar sin espacio (esquema, etapa 3): da falso en vez de cerrar la app; otro error sigue fallando como antes. */
    @Test fun intentar_soloCallaLaFaltaDeEspacio() {
        assertTrue(NoSpace.attempt { })
        assertFalse(NoSpace.attempt { throw IOException("write failed: ENOSPC (No space left on device)") })
        try { NoSpace.attempt { throw IllegalStateException("otra cosa") }; fail("otro error debe seguir fallando") }
        catch (e: IllegalStateException) { assertEquals("otra cosa", e.message) }
    }
}
