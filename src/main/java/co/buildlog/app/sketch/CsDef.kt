package co.buildlog.app.sketch

/**
 * El sistema de coordenadas del esquema escrito para otros programas: el XML de Autodesk que va en el objeto GEODATA del DXF
 * (así AutoCAD y Civil 3D saben en qué sistema está el dibujo) y el WKT y los nombres para el LandXML.
 *
 * El XML sigue el formato de diccionario de coordenadas de Autodesk (MapGuide / CS-MAP): sistema proyectado, datum, elipsoide,
 * transformación a WGS84 y alias EPSG. Las cinco zonas Gauss-Krüger usan el nombre que tienen en la biblioteca de Autodesk
 * («MAGNA.Columbia-Bogota»…), para que Civil 3D las reconozca como suyas. El Origen Nacional no está en esa biblioteca (versión
 * 15.00), así que va con su definición completa y un nombre propio. El datum es el «MAGNA» de la biblioteca (MAGNA-SIRGAS):
 * no cambia las coordenadas del dibujo, solo el paso a WGS84 de los mapas de fondo.
 */
object CsDef {
    /** Nombre del sistema en la biblioteca de Autodesk; el del Origen Nacional es propio (no está en ella). */
    fun adskCode(c: Crs): String = when (c.epsg) {
        3114 -> "MAGNA.Columbia-FarWest"
        3115 -> "MAGNA.Columbia-West"
        3116 -> "MAGNA.Columbia-Bogota"
        3117 -> "MAGNA.Columbia-EastCtrl"
        3118 -> "MAGNA.Columbia-East"
        else -> "MAGNA.Colombia-CTM12"
    }

    private const val A = 6378137.0
    private const val INV_F = 298.257222101
    private val B = A * (1 - 1 / INV_F)

    // Zona de validez: Colombia, con el mar (la del EPSG:9377).
    private const val WEST = -84.77
    private const val EAST = -66.87
    private const val SOUTH = -4.23
    private const val NORTH = 15.51

    /** Con 12 decimales: con 6, en Zona Bogotá el sistema armado con estos datos corría los puntos unos 4,6 cm (auditoría 2026-12-13). */
    private fun n(v: Double) = Dxf.num(v, 12)
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** El XML de Autodesk del sistema (sin saltos de línea), para el GEODATA del DXF. */
    fun autodeskXml(c: Crs): String {
        val id = adskCode(c)
        val sb = StringBuilder()
        fun e(tag: String, v: String) { sb.append("<$tag>").append(esc(v)).append("</$tag>") }
        fun param(name: String, uom: String, v: Double) {
            sb.append("<ParameterValue>"); e("OperationParameterId", name)
            sb.append("<Value uom=\"$uom\">").append(n(v)).append("</Value></ParameterValue>")
        }
        fun axis(order: Int, name: String, abbr: String, dir: String) {
            sb.append("<CoordinateSystemAxis>"); e("AxisOrder", order.toString()); e("AxisName", name)
            e("AxisAbbreviation", abbr); e("AxisDirection", dir); sb.append("</CoordinateSystemAxis>")
        }
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-16\" standalone=\"no\" ?>")
        sb.append("<Dictionary version=\"1.0\" xmlns=\"http://www.osgeo.org/mapguide/coordinatesystem\">")
        sb.append("<ProjectedCoordinateSystem id=\"").append(esc(id)).append("\">")
        e("Name", id)
        e("Description", c.name + " (EPSG:" + c.epsg + ")")
        e("Authority", "EPSG:" + c.epsg + " (IGAC)")
        sb.append("<AdditionalInformation><ParameterItem type=\"CsMap\"><Key>CSQuadrantSimplified</Key><IntegerValue>1</IntegerValue></ParameterItem></AdditionalInformation>")
        sb.append("<DomainOfValidity><Extent><GeographicElement><GeographicBoundingBox>")
        e("WestBoundLongitude", n(WEST)); e("EastBoundLongitude", n(EAST)); e("SouthBoundLatitude", n(SOUTH)); e("NorthBoundLatitude", n(NORTH))
        sb.append("</GeographicBoundingBox></GeographicElement></Extent></DomainOfValidity>")
        e("DatumId", "MAGNA")
        // Como en el EPSG (y en los sistemas Transversa de Mercator de Autodesk): primero Norte y luego Este. El dibujo va en X = Este,
        // Y = Norte («CSQuadrantSimplified» 1).
        sb.append("<Axis uom=\"Meter\">"); axis(1, "Northing", "N", "north"); axis(2, "Easting", "E", "east"); sb.append("</Axis>")
        sb.append("<Conversion><Projection>")
        e("OperationMethodId", "Transverse Mercator")
        param("Longitude of natural origin", "degree", c.lon0)
        param("Latitude of false origin", "degree", c.lat0)
        param("Scaling factor for coord differences", "unity", c.k0)
        param("False easting", "Meter", c.fe)
        param("False northing", "Meter", c.fn)
        sb.append("</Projection></Conversion>")
        sb.append("</ProjectedCoordinateSystem>")
        sb.append("<Alias id=\"").append(c.epsg).append("\" type=\"CoordinateSystem\">"); e("ObjectId", id); e("Namespace", "EPSG Code"); sb.append("</Alias>")
        sb.append("<GeodeticDatum id=\"MAGNA\">")
        e("Name", "MAGNA"); e("Description", "MAGNA-SIRGAS (Marco Geocentrico Nacional de Referencia)"); e("Authority", "EPSG:6686 (IGAC)")
        e("PrimeMeridianId", "Greenwich"); e("EllipsoidId", "GRS1980")
        sb.append("</GeodeticDatum>")
        sb.append("<Alias id=\"6686\" type=\"Datum\">"); e("ObjectId", "MAGNA"); e("Namespace", "EPSG Code"); sb.append("</Alias>")
        sb.append("<Ellipsoid id=\"GRS1980\">")
        e("Name", "GRS1980"); e("Description", "Geodetic Reference System of 1980"); e("Authority", "EPSG:7019")
        sb.append("<SemiMajorAxis uom=\"meter\">").append(n(A)).append("</SemiMajorAxis>")
        sb.append("<SecondDefiningParameter><SemiMinorAxis uom=\"meter\">").append(n(B)).append("</SemiMinorAxis></SecondDefiningParameter>")
        sb.append("</Ellipsoid>")
        sb.append("<Alias id=\"7019\" type=\"Ellipsoid\">"); e("ObjectId", "GRS1980"); e("Namespace", "EPSG Code"); sb.append("</Alias>")
        // MAGNA-SIRGAS es prácticamente WGS84 (los dos son ITRF): traslación cero.
        sb.append("<Transformation id=\"MAGNA_to_WGS84\">")
        e("Name", "MAGNA_to_WGS84"); e("Description", "MAGNA-SIRGAS a WGS84 (sin cambio)"); e("Authority", "IGAC")
        sb.append("<CoordinateOperationAccuracy><Accuracy uom=\"meter\">1.0</Accuracy></CoordinateOperationAccuracy>")
        e("SourceDatumId", "MAGNA"); e("TargetDatumId", "WGS84"); e("IsReversible", "true")
        sb.append("<OperationMethod>"); e("OperationMethodId", "Geocentric translations (geog2D domain)")
        param("X-axis translation", "meter", 0.0); param("Y-axis translation", "meter", 0.0); param("Z-axis translation", "meter", 0.0)
        sb.append("</OperationMethod></Transformation>")
        sb.append("</Dictionary>")
        return sb.toString()
    }

    /** El sistema en WKT (OGC, el «ogcWktCode» del LandXML). */
    fun wkt(c: Crs): String {
        val geog = if (c.epsg == 9377) "MAGNA-SIRGAS 2018" else "MAGNA-SIRGAS"
        val datum = if (c.epsg == 9377) "Marco_Geocentrico_Nacional_de_Referencia_2018" else "Marco_Geocentrico_Nacional_de_Referencia"
        return "PROJCS[\"${c.name}\",GEOGCS[\"$geog\",DATUM[\"$datum\",SPHEROID[\"GRS 1980\",${n(A)},${n(INV_F)},AUTHORITY[\"EPSG\",\"7019\"]]]," +
            "PRIMEM[\"Greenwich\",0.0],UNIT[\"degree\",0.0174532925199433]],PROJECTION[\"Transverse_Mercator\"]," +
            "PARAMETER[\"latitude_of_origin\",${n(c.lat0)}],PARAMETER[\"central_meridian\",${n(c.lon0)}],PARAMETER[\"scale_factor\",${n(c.k0)}]," +
            "PARAMETER[\"false_easting\",${n(c.fe)}],PARAMETER[\"false_northing\",${n(c.fn)}],UNIT[\"metre\",1.0],AUTHORITY[\"EPSG\",\"${c.epsg}\"]]"
    }
}
