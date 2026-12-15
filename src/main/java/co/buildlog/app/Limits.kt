package co.buildlog.app

/**
 * Largo máximo de cada campo que escribe el usuario: así un título no rompe la pantalla, el nombre del archivo ni el PDF.
 * Lo que llega de afuera (plantillas, formatos) se corta con [cut] al guardarse.
 */
object Limits {
    const val FOLDER = 80
    const val REPORT_TITLE = 120
    const val ITEM_TITLE = 150
    const val BODY = 5000
    const val NOTE = 2000
    const val STATION = 80
    /** Dirección de la foto (la busca el teléfono o se escribe). */
    const val ADDRESS = 200
    /** Texto propio de la marca sobre las fotos. */
    const val MARK_TEXT = 80
    const val TAG = 30
    const val KIND = 80
    const val TEMPLATE_NAME = 60
    const val TEMPLATE_TEXT = 5000
    const val LABEL = 20
    const val PERSON = 60
    const val COMPANY = 120
    const val FOOTER = 200
    const val REMINDER = 120
    const val SEARCH = 60
    /** Texto escrito sobre una foto (anotación). */
    const val ANN_TEXT = 200
    /** Esquemas: título, texto o nombre de un elemento y medidas (números). */
    const val SKETCH_TITLE = 80
    const val SKETCH_TEXT = 100
    const val NUMBER = 10

    fun cut(s: String, max: Int) = if (s.length <= max) s else s.take(max)
}
