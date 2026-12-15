package co.buildlog.app.camera

/**
 * Qué decir cuando CameraX no pudo tomar o guardar la foto. Sin espacio fallaba con ERROR_FILE_IO y «Failed to write to temp
 * file», y la app lo mostraba así, en inglés (etapa 3). Sin Android: se prueba en el PC (CamaraTest).
 */
object PhotoError {
    // Los códigos de ImageCapture (CamaraTest comprueba que sigan siendo estos).
    const val UNKNOWN = 0
    const val FILE_IO = 1
    const val CAPTURE_FAILED = 2
    const val CAMERA_CLOSED = 3
    const val INVALID_CAMERA = 4

    /** Con menos de esto libre, un error al escribir la foto se atribuye a la falta de espacio (una foto UHD pasa de 20 MB). */
    const val LOW = 64L shl 20

    /**
     * El aviso para el error [code] de CameraX; [free]: bytes libres donde se escribe la foto. [message] no se muestra (va en
     * inglés). Cortos: el aviso de Android 12+ muestra solo dos renglones (en el emulador, el de espacio salía cortado).
     */
    fun text(code: Int, @Suppress("UNUSED_PARAMETER") message: String?, free: Long): String = when (code) {
        FILE_IO -> if (free in 0 until LOW) "No se guardó la foto: el teléfono no tiene espacio libre. Libera espacio."
            else "No se pudo guardar la foto en el teléfono. Vuelve a intentarlo."
        CAMERA_CLOSED -> "No se pudo tomar la foto: la cámara se cerró. Vuelve a intentarlo."
        CAPTURE_FAILED -> "No se pudo tomar la foto: la cámara no respondió. Vuelve a intentarlo."
        INVALID_CAMERA -> "No se pudo tomar la foto: ese lente no está disponible. Elige otro."
        else -> "No se pudo tomar la foto. Vuelve a intentarlo."
    }
}
