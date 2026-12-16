package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.dxfin.DxfDrawing
import co.buildlog.app.sketch.dxfin.DxfGeo
import co.buildlog.app.sketch.dxfin.DxfInfo
import co.buildlog.app.sketch.dxfin.DxfLayer
import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.Polys
import co.buildlog.app.sketch.dxfin.Pts

/**
 * El dibujo del plano a partir de los datos de un LandXML (0.25.0). PENDIENTE (tarea 3 del plan de la 0.25.0): por ahora solo
 * los ejes, para que las otras tareas tengan con qué probar.
 */
object LandDrawing {
    fun build(data: LandData, limits: DxfLimits = DxfLimits()): DxfDrawing {
        val layers = listOf(DxfLayer("Ejes", 0xFF0000, false, false))
        val xy = ArrayList<Double>(); val start = ArrayList<Int>()
        for (a in data.alignments) {
            start += xy.size / 2
            for (p in a.pts) { xy += p.x; xy += p.y }
        }
        start += xy.size / 2
        val n = data.alignments.size
        layers[0].count = n
        val lines = Polys(xy.toDoubleArray(), start.toIntArray(), IntArray(n), IntArray(n) { 0xFF0000 }, n)
        val info = DxfInfo("LandXML", "UTF-8", 6, null, null, mapOf("Ejes" to n), emptyMap(), 0, 0, 0, null, data.truncated, data.warnings)
        return DxfDrawing(layers, lines, Pts(DoubleArray(0), IntArray(0), IntArray(0), 0), emptyList(), info, LandGeo.of(data.epsg), land = data)
    }
}

/**
 * Dónde está un LandXML en la Tierra: sus coordenadas ya son las del sistema [epsg], así que se arma un GEODATA «de identidad»
 * (el punto 0,0 del dibujo es el 0,0 del sistema, en metros, con el norte hacia arriba) que [co.buildlog.app.sketch.dxfin.PlanPlace.fromGeo]
 * entiende. Sin sistema (o uno que la app no conoce), nulo: el plano se ubica como un DXF sin GEODATA.
 */
object LandGeo {
    fun of(epsg: Int?): DxfGeo? = epsg?.let {
        DxfGeo(2, P(0.0, 0.0), P(0.0, 0.0), 1.0, 6, P(0.0, 1.0), "<Alias id=\"$it\" type=\"CoordinateSystem\"/>")
    }
}
