package co.buildlog.app.sketch

/**
 * Devolver al proyecto lo dibujado sobre un plano recibido (tarea 1.9): DXF 2013 solo con lo dibujado (sin hoja ni marquilla), en
 * las coordenadas del plano, para pegarlo encima del original en AutoCAD o Civil 3D. Lleva GEODATA solo si esas coordenadas son de
 * un sistema que la app sabe describir (Transversa de Mercator) y el plano está en él tal cual.
 */
object PlanExport {
    /** Lo dibujado, llevado del sistema del esquema al del plano (sin plano: tal cual). */
    fun prims(s: Sketch, tag: Boolean = false): List<Prim> {
        val all = Shapes.all(s, tag)
        val f = s.base?.fit ?: return all
        if (f.isIdentity) return all
        val k = 1 / f.scale
        val dr = f.rotDeg
        return all.map { p ->
            when (p) {
                is PLine -> p.copy(pts = p.pts.map { f.inverse(it) })
                is PText -> p.copy(at = f.inverse(p.at), h = p.h * k, rot = p.rot - dr)
                is PCircle -> p.copy(c = f.inverse(p.c), r = p.r * k)
            }
        }
    }

    /** El sistema que va en el GEODATA, o nulo. */
    fun geo(s: Sketch): Dxf2013.Geo? {
        val b = s.base ?: return SketchFiles.geoFor(s)
        if (!b.fit.isIdentity || b.epsg == 0) return null
        return Proj.byEpsg(b.epsg).takeIf { it.tm && it.epsg == s.epsg }?.let { Dxf2013.Geo(it) }
    }

    /** Las unidades del plano recibido, por su escala: si se dice «metros» y va en milímetros, AutoCAD lo inserta 1.000 veces más grande. 0: ninguna conocida. */
    fun units(s: Sketch): Int = (s.base?.fit?.scale ?: 1.0).let { k -> listOf(1.0 to 6, 0.001 to 4, 0.01 to 5, 0.3048 to 2, 0.0254 to 1).firstOrNull { (u, _) -> kotlin.math.abs(k / u - 1) <= 0.02 }?.second ?: 0 }

    fun bytes(s: Sketch, blocks: Boolean = false): ByteArray =
        Dxf2013.bytes(prims(s, blocks), geo(s), if (blocks) DxfBlocks.of(s) else emptyMap(), units(s))
}
