package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import java.io.InputStream

/**
 * Lector de LandXML 1.0 a 1.2 (0.25.0): `.xml` suelto o dentro de un `.zip`. PENDIENTE (tarea 1 del plan de la 0.25.0): por ahora
 * solo la firma, para que las otras tareas compilen.
 */
object LandXmlReader {
    /** ¿Los primeros [n] bytes de [head] son de un LandXML (`<?xml` … `<LandXML`) o de un `.zip`? */
    fun looks(head: ByteArray, n: Int = head.size): Boolean = false

    /**
     * Lee [input] (lo cierra quien lo abrió). Solo las partes [parts]; [limits] pone los topes de tamaño y de cantidad;
     * [progress] recibe los bytes leídos; [cancelled] corta la lectura. Lanza [DxfError] con el mensaje para el usuario si el
     * archivo no se puede leer.
     */
    fun read(input: InputStream, limits: DxfLimits = DxfLimits(), parts: Set<LandPart> = LandPart.ALL,
             progress: ((Long) -> Unit)? = null, cancelled: () -> Boolean = { false }): LandData =
        throw DxfError("Este archivo LandXML todavía no se puede leer.")
}
