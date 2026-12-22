package co.buildlog.app.sketch.dxfin

/**
 * Lo que un DXF o un DWG trae con altura (0.26.0, etapa 10.3), para «Ver en 3D»: las caras (3DFACE, mallas, SOLID con altura y las
 * mallas y «shells» de la foto guardada de Civil 3D) y las líneas con su cota. Solo se arma con [DxfLimits.three]; el dibujo en
 * planta ([DxfDrawing.lines]…) no lo usa. Bloques ya desarmados.
 *
 * Los números van como Float relativos a ([ox], [oy], [oz]) (coordenadas del dibujo): con coordenadas de millones de metros un
 * Float solo perdería los centímetros. [face]: 9 números por triángulo (x, y, z de cada punta); [line]: x, y, z por vértice, la
 * i-ésima línea va del vértice [lineStart] [i] al [lineStart] [i + 1]. [faceLayer] y [lineLayer]: la capa en [DxfDrawing.layers].
 * [leftOut]: caras y líneas que no cupieron en los topes.
 */
class Plan3(
    val ox: Double, val oy: Double, val oz: Double,
    val face: FloatArray, val faceLayer: IntArray, val faceRgb: IntArray, val faces: Int,
    val line: FloatArray, val lineStart: IntArray, val lineLayer: IntArray, val lineRgb: IntArray, val lines: Int,
    val leftOut: Int = 0,
) {
    val isEmpty get() = faces == 0 && lines == 0
}
