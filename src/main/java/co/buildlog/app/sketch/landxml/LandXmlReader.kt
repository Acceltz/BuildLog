package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.dxfin.DxfError
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfReader
import co.buildlog.app.sketch.dxfin.PlanMissing
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * Lector de LandXML 1.0 a 1.2 (0.25.0): `.xml` suelto o dentro de un `.zip` (se lee sin descomprimirlo a disco). Lee por flujo
 * ([XmlPullParser]: nunca tiene el archivo entero en memoria), sin DTD (un `<!DOCTYPE` se rechaza) y con topes de tamaño, de
 * vértices, de triángulos y de objetos ([DxfLimits]) que se aplican mientras lee: lo que no cabe se deja por fuera con un aviso.
 * Lo que trae: ejes (rectas, curvas y espirales, ecuaciones de abscisa, perfiles y secciones), superficies TIN, redes de tuberías,
 * puntos COGO, parcelas y líneas de rasgo ([LandData]). Lo hace [LandXmlParse].
 */
object LandXmlReader {
    /** Lo que se mira del comienzo de un archivo para reconocerlo. */
    const val HEAD = 4096
    /** Partes de un .zip que se revisan, a lo sumo. */
    const val MAX_ENTRIES = 2000
    /** Lo que se mira del comienzo del XML antes de leerlo (prólogo y elemento raíz). */
    private const val PEEK = 64 shl 10

    const val NOT_LAND = "Este archivo no es un plano: la app abre planos DWG, DXF o LandXML (.xml o .zip)."
    const val ZIP_NO_LAND = "Este .zip no trae un plano LandXML: la app abre planos DWG, DXF o LandXML (.xml o .zip)."
    /** Un .zip que al comienzo no muestra un LandXML (se mira solo el comienzo antes de abrirlo). */
    const val ZIP_HEAD = "Este archivo no es un plano DWG, DXF o LandXML. Si es un .zip con un LandXML adentro, saca el .xml del .zip y ábrelo solo."
    const val ZIP_MANY = "El .zip trae más de 2.000 archivos y ninguno es un plano LandXML. Saca el .xml del .zip y ábrelo solo."
    const val ZIP_BAD = "El .zip está dañado o tiene clave: no se pudo abrir."
    const val DOCTYPE = "Este LandXML trae una parte que la app no lee por seguridad (una definición «DOCTYPE»). Expórtalo otra vez desde Civil 3D."
    const val DAMAGED = "El LandXML está dañado: no se pudo leer nada de él."
    const val EMPTY = "El LandXML no trae ejes, superficies, tuberías ni puntos."

    /**
     * El lector de XML: el de Android; en las pruebas del PC (sin Android), kXML, que es el mismo lector (lo buscan solo o lo ponen
     * las pruebas).
     */
    internal var newParser: () -> XmlPullParser = {
        (try { android.util.Xml.newPullParser() } catch (e: RuntimeException) { null })
            ?: Class.forName("org.kxml2.io.KXmlParser").getDeclaredConstructor().newInstance() as XmlPullParser
    }

    /**
     * ¿Los primeros [n] bytes de [head] son de un LandXML? Tras la marca de UTF-8 o UTF-16, los espacios, `<?xml …?>` y los
     * comentarios, el primer elemento es `LandXML` (con o sin prefijo); o es un `.zip` cuya primera parte es un `.xml` que empieza
     * así. Nunca lanza.
     */
    fun looks(head: ByteArray, n: Int = head.size): Boolean = try {
        LandXmlHead.zipLooks(head, n) || LandXmlHead.prolog(head, n) == LandXmlHead.LAND
    } catch (e: Exception) { false }

    /** Para [DxfReader.read]: el archivo es un .zip o un XML (aunque no sea un LandXML, este lector dice qué tiene). */
    internal fun isLandFile(head: ByteArray, n: Int): Boolean = LandXmlHead.isZip(head, n) || LandXmlHead.isXml(head, n)

    /**
     * Para [DxfReader.sniff]: lo que se le dice al usuario de un .zip o un XML que no se va a poder abrir; nulo si es un LandXML o
     * si no es ni .zip ni XML (eso lo mira el lector de DXF y DWG). De un .zip solo se ve el comienzo: el LandXML tiene que ser lo
     * primero (o ir después de carpetas o archivos pequeños); si no, [ZIP_HEAD] pide sacarlo del .zip.
     */
    internal fun refuse(head: ByteArray, n: Int): String? = when {
        looks(head, n) -> null
        LandXmlHead.isZip(head, n) -> ZIP_HEAD
        LandXmlHead.isXml(head, n) -> if (LandXmlHead.prolog(head, n) == LandXmlHead.DOCTYPE) DOCTYPE else NOT_LAND
        else -> null
    }

    /**
     * Lee [input] (lo cierra quien lo abrió). Solo las partes [parts]; [limits] pone los topes de tamaño y de cantidad;
     * [progress] recibe los bytes leídos; [cancelled] corta la lectura. Lanza [DxfError] con el mensaje para el usuario si el
     * archivo no se puede leer.
     */
    fun read(input: InputStream, limits: DxfLimits = DxfLimits(), parts: Set<LandPart> = LandPart.ALL,
             progress: ((Long) -> Unit)? = null, cancelled: () -> Boolean = { false }): LandData =
        open(input, limits, progress, cancelled) { x, g -> LandXmlParse(x, g, limits, parts, cancelled).run() }

    /** Abre [input] como en [read] (mismos topes y mismos mensajes) y le pasa a [body] el lector de XML del LandXML. */
    internal fun <T : Any> open(input: InputStream, limits: DxfLimits, progress: ((Long) -> Unit)?, cancelled: () -> Boolean, body: (XmlPullParser, LandXmlGuard) -> T): T {
        val raw = LandXmlCount(input, progress, cancelled)
        val buf = BufferedInputStream(raw, 1 shl 16)
        buf.mark(16)
        val sig = ByteArray(4)
        val k = readFull(buf, sig)
        buf.reset()
        if (k == 0) throw DxfError(DxfReader.EMPTY)
        if (LandXmlHead.isZip(sig, k)) {
            // Lo descomprimido tiene su propio tope (revisión final de la 0.25.0): el de tamaño del teléfono (8 GB, para copiar
            // archivos) dejaba inflar un .zip armado a propósito durante minutos. Va con lo comprimido leído (segunda revisión):
            // un .zip de verdad se lee hasta el mismo tope que el archivo sin comprimir.
            return zip(buf, LandXmlBytes(limits.maxBytes, { raw.total }, zipBytes(limits)), cancelled, body)
        }
        val bytes = LandXmlBytes(limits.maxBytes)
        return xml(LandXmlGuard(buf, bytes), inZip = false, body)!!
    }

    /** Lo descomprimido de un .zip que se deja siempre: [ZIP_MB_PER_MILLION] MB por cada millón de vértices del tope de dibujo, no menos de [ZIP_MIN_BYTES]. */
    const val ZIP_MB_PER_MILLION = 200L
    const val ZIP_MIN_BYTES = 64L shl 20
    /**
     * Pasado [zipBytes], lo descomprimido de un .zip puede ser a lo sumo estas veces lo comprimido leído (segunda revisión de la
     * 0.25.0). Un LandXML comprime unas 5 a 20 veces; un .zip armado para inflarse, unas 1.000 veces: ese se para pronto, y uno de
     * verdad se lee hasta el tope de tamaño, igual que el mismo archivo sin comprimir.
     */
    const val ZIP_RATIO = 100L

    /**
     * Lo descomprimido de un .zip que se deja siempre, comprima lo que comprima (revisión final de la 0.25.0): del orden del plano
     * que el teléfono puede dibujar (un LandXML ocupa unos 100 bytes por triángulo con sus puntos; se deja el doble para lo demás), y
     * nunca más que el tope de tamaño. Con los topes de un teléfono de 2 GB (2,5 millones de vértices) son 500 MB, hasta 2.000 MB
     * con mucha memoria; con los de fábrica, los mismos 200 MB de antes. Pasado eso sigue con [ZIP_RATIO].
     */
    fun zipBytes(limits: DxfLimits): Long =
        minOf(limits.maxBytes, maxOf(ZIP_MIN_BYTES, limits.maxVertices.toLong() * (ZIP_MB_PER_MILLION shl 20) / 1_000_000))

    /** Megas del tope de tamaño, para los avisos. */
    internal fun mb(limits: DxfLimits) = mb(limits.maxBytes)
    internal fun mb(bytes: Long) = PlanMissing.fmt((bytes / (1024 * 1024)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())

    /**
     * Un .zip: la primera parte «.xml» que sea un LandXML; las demás se saltan (contando lo descomprimido contra el tope de tamaño,
     * así un .zip armado para inflarse no llena nada ni se demora sin fin). A lo sumo [MAX_ENTRIES] partes.
     */
    private fun <T : Any> zip(buf: InputStream, bytes: LandXmlBytes, cancelled: () -> Boolean, body: (XmlPullParser, LandXmlGuard) -> T): T {
        val z = ZipInputStream(buf, Charsets.ISO_8859_1)
        val scratch = ByteArray(1 shl 16)
        var entries = 0
        while (true) {
            val e = try { z.nextEntry } catch (x: CancellationException) { throw x } catch (x: Exception) {
                throw DxfError(if (entries == 0) ZIP_BAD else ZIP_NO_LAND)
            } ?: break
            if (++entries > MAX_ENTRIES) throw DxfError(ZIP_MANY)
            if (!e.isDirectory && e.name.lowercase().endsWith(".xml")) {
                val g = LandXmlGuard(z, bytes)
                xml(g, inZip = true, body)?.let { return it }
                if (g.stop == LandXmlGuard.SIZE) throw DxfError(zipBig(bytes))
            }
            // Lo que queda de esta parte: se salta contando lo descomprimido.
            while (true) {
                if (cancelled()) throw CancellationException("Lectura cancelada")
                if (bytes.left <= 0) throw DxfError(zipBig(bytes))
                val r = try { z.read(scratch, 0, minOf(scratch.size.toLong(), bytes.left).toInt()) }
                    catch (x: CancellationException) { throw x } catch (x: Exception) { throw DxfError(ZIP_BAD) }
                if (r < 0) break
                bytes.take(r)
            }
        }
        throw DxfError(if (entries == 0) ZIP_BAD else ZIP_NO_LAND)
    }

    private fun zipBig(bytes: LandXmlBytes) = "Lo que trae el .zip pasa de ${mb(bytes.cap)} MB y no se encontró el plano LandXML."

    /** El XML que entrega [g]: se mira su comienzo y se lee. Nulo (solo dentro de un .zip) si no es un LandXML. */
    private fun <T : Any> xml(g: LandXmlGuard, inZip: Boolean, body: (XmlPullParser, LandXmlGuard) -> T): T? {
        val bin = BufferedInputStream(g, PEEK)
        bin.mark(PEEK)
        val head = ByteArray(PEEK)
        val n = try { readFull(bin, head) } catch (x: CancellationException) { throw x } catch (x: IOException) {
            if (inZip) throw DxfError(ZIP_BAD) else throw x
        }
        bin.reset()
        when (LandXmlHead.prolog(head, n)) {
            LandXmlHead.LAND -> {}
            LandXmlHead.DOCTYPE -> throw DxfError(DOCTYPE)
            else -> if (inZip) return null else throw DxfError(if (n == 0) DxfReader.EMPTY else NOT_LAND)
        }
        val x = newParser()
        // Nombres sin procesar los prefijos (se quitan a mano: un prefijo sin declarar no tumba la lectura) y sin DTD.
        runCatching { x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false) }
        runCatching { x.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        // El lector mira aquí la codificación del archivo: una que no existe es un archivo dañado.
        try { x.setInput(bin, null) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw DxfError(DAMAGED) }
        return body(x, g)
    }

    private fun readFull(inp: InputStream, b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = inp.read(b, n, b.size - n); if (r < 0) break; n += r }
        return n
    }
}
