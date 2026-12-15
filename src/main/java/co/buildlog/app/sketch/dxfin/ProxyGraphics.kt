package co.buildlog.app.sketch.dxfin

/**
 * Lo que sale de la «foto guardada» de un objeto (0.24.0): el lector lo pasa a su bolsa con [PlanBuilder.proxy]. Las coordenadas
 * llegan ya en el mundo del objeto (con las transformaciones de la propia foto aplicadas), en x, y (la z se descarta).
 */
internal interface ProxySink {
    /** Polilínea de [count] puntos (x, y, x, y… en [xy]); [closed]: cerrada; [fill]: polígono relleno. */
    fun poly(xy: DoubleArray, count: Int, closed: Boolean, fill: Boolean)
    /** Texto en una línea: punto, alto, giro en grados contra el reloj, alineación como [DxfText] (ha 0 izquierda; va 0 línea base). */
    fun text(x: Double, y: Double, h: Double, rot: Double, s: String, ha: Int, va: Int)
    /** Color: RGB (≥ 0), [BYLAYER] o [BYBLOCK]. */
    fun color(c: Int)
    /** Número de capa de la foto (el orden de la tabla de capas del archivo). */
    fun layer(index: Int)
    /** Número de tipo de línea de la foto (el orden de la tabla de tipos de línea del archivo). */
    fun linetype(index: Int)
    /** Grosor sin resolver: centésimas de mm (0 a 211), [LW_BYLAYER], [LW_BYBLOCK] o [LW_DEFAULT]. */
    fun lineweight(lw: Int)
}

/**
 * La «foto guardada» (proxy graphics) de los objetos que la app no conoce: Civil 3D, notas con flecha, tapas de fondo… Es una
 * lista de comandos de dibujo (sección 29 de la especificación pública de la ODA).
 * TODO(0.24.0, tarea 1): implementar. Hasta entonces no dibuja nada.
 */
internal object ProxyGraphics {
    /**
     * Recorre la foto [data] desde [off] ([len] bytes) y la entrega a [sink]. [tol]: error máximo de los arcos pasados a tramos
     * rectos, en unidades del dibujo. Devuelve cuántos comandos se entendieron; lo desconocido se salta por su tamaño. Datos que no
     * cuadran (tamaños fuera del arreglo, conteos absurdos): [Bad].
     */
    fun decode(data: ByteArray, off: Int, len: Int, tol: Double, sink: ProxySink): Int = 0
}
