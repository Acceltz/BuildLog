package co.buildlog.app

/**
 * Componentes de la interventoría (técnico de obra, SST, ambiental, social, tránsito, calidad…). Cada uno trae:
 * su plantilla de informe, las secciones que se pueden agregar a cualquier informe y los tipos de hallazgo.
 * La clave es la etiqueta del informe ([ReportE.tags]) y la primera parte de [ItemE.kind].
 */
object Components {
    /** Un texto del informe; [layout] lo vuelve sección del PDF con ese diseño de fotos ("" = no); con [table] es una tabla. */
    data class Part(val title: String, val body: String = "", val layout: String = "", val table: TableData? = null)
    data class Component(val key: String, val name: String, val short: String, val description: String,
                         val template: List<Part>, val sections: List<Part>, val findings: List<String>)

    private fun P(t: String, b: String = "", l: String = "") = Part(t, b, l)
    /** Tabla: columnas separadas por « / »; con [rows], una fila por aspecto (lista de chequeo); sin ellas, 3 filas vacías. */
    private fun T(t: String, cols: String, rows: List<String> = emptyList()) = cols.split(" / ").let { c ->
        Part(t, table = if (rows.isEmpty()) TableData(c, List(3) { List(c.size) { "" } }) else TableData.checklist(c, rows))
    }
    private const val CHECK = "Aspecto / Cumple / Observación"
    private val fotos = P("Registro fotográfico", "", "FOUR")
    private val general = P("Datos generales", "Fecha:\nFrente / tramo:\nContratista:\nResponsable:")

    val all = listOf(
        Component("OBRA", "Reporte de obra", "Obra",
            "Informe diario o semanal: personal, equipo, actividades, avance, calidad, SST y registro fotográfico.",
            listOf(
                P("Información general", "Contrato:\nFrente / tramo:\nFecha:\nHorario de trabajo:\nClima: soleado / nublado / lluvia"),
                T("Personal y equipo en obra", "Recurso / Cantidad / Observación", listOf("Ingenieros", "Maestros", "Oficiales", "Ayudantes",
                    "Retroexcavadora", "Volqueta", "Vibrocompactador", "Mezcladora")),
                P("Actividades ejecutadas", "1.\n2.\n3."),
                T("Avance", "Actividad / Cantidad del día / Acumulado / % de avance"),
                P("Calidad y ensayos", "Ensayos tomados (densidades, cilindros, viguetas):\nResultados recibidos:\nNo conformidades:"),
                P("Seguridad, salud en el trabajo y ambiental", "Charla de seguridad:\nSeñalización y cerramiento:\nManejo de escombros y materiales:\nIncidentes:"),
                fotos,
                P("Pendientes y observaciones", "-"),
            ),
            listOf(
                P("Actividades ejecutadas", "1.\n2."), T("Cantidades de obra", "Ítem / Unidad / Cantidad / Ubicación"),
                P("Programación de la próxima semana", "-"), T("Redes de servicios públicos", "Red / Interferencia / Acción"),
                P("Bitácora", "Anotaciones del día:"), P("Acta de reunión", "Asistentes:\nTemas:\nCompromisos / responsable / fecha:"),
            ),
            listOf("Atraso frente al programa", "Actividad ejecutada sin aprobación", "Diferencia en cantidades de obra",
                "Obra mal ejecutada (por reparar)", "Daño a redes de servicios públicos", "Interferencia con redes",
                "Falta de personal o equipo", "Pendiente de entrega o de cierre")),

        Component("SST", "Seguridad y salud en el trabajo (SST)", "SST",
            "Inspección de SST: EPP, trabajo en alturas, excavaciones, señalización, maquinaria, emergencias e incidentes.",
            listOf(
                P("Datos generales", "Fecha:\nFrente / tramo:\nContratista:\nResponsable SST:\nTrabajadores en obra:"),
                P("Charla de seguridad e inducción", "Tema:\nAsistentes:\nDuración:"),
                T("Lista de chequeo de la inspección", CHECK, listOf("Trabajo en alturas", "Excavaciones y zanjas", "Señalización y cerramiento",
                    "Orden y aseo", "Maquinaria y equipos (preoperacional)", "Botiquín, camilla y extintores", "Plan de emergencias y brigada",
                    "Afiliación a seguridad social")),
                T("Elementos de protección personal (EPP)", "Elemento / Cumple / Observación", listOf("Casco", "Botas", "Guantes", "Gafas",
                    "Chaleco reflectivo", "Protección auditiva", "Protección respiratoria")),
                P("Incidentes y accidentes", "Descripción:\nReporte (FURAT):\nAcciones tomadas:"),
                fotos,
                T("Hallazgos y acciones correctivas", "Hallazgo / Acción / Responsable / Fecha"),
            ),
            listOf(
                P("Trabajo en alturas", "Permiso de trabajo:\nCoordinador de alturas:\nArnés y línea de vida:\nPuntos de anclaje:\nCertificados vigentes:"),
                P("Excavaciones y zanjas", "Profundidad:\nEntibado o talud:\nAcceso y salida:\nMaterial a más de 60 cm del borde:"),
                P("Señalización, cerramiento, orden y aseo", "Cerramiento:\nSeñales:\nOrden y aseo:"),
                P("Maquinaria y equipos", "Inspección preoperacional:\nOperador certificado:\nAlarma de reversa:\nExtintor:"),
                P("Emergencias", "Botiquín:\nCamilla:\nExtintores (vigencia):\nPlan de emergencias / brigada:"),
                P("Permisos de trabajo", "Tipo (alturas, confinados, en caliente, eléctrico):\nN.º / vigencia:\nAutoriza:"),
                P("Espacios confinados", "Medición de gases:\nVigía:\nVentilación:\nRescate:"),
                P("Trabajo en caliente", "Permiso:\nExtintor a la mano:\nMaterial inflamable retirado:"),
                P("Riesgo eléctrico", "Redes cercanas:\nBloqueo y etiquetado:\nDistancias de seguridad:"),
                P("Seguridad social del personal", "Planilla del mes (PILA):\nTrabajadores sin afiliación:"),
                T("Inspección de herramientas", "Herramienta / Estado / Acción"),
                P("Simulacro", "Tipo:\nParticipantes:\nTiempo de evacuación:\nOportunidades de mejora:"),
            ),
            listOf("Sin EPP o EPP incompleto", "Trabajo en alturas sin protección contra caídas", "Trabajo sin permiso",
                "Excavación sin entibado o talud", "Señalización o cerramiento deficiente", "Falta de orden y aseo",
                "Maquinaria sin inspección preoperacional", "Herramienta en mal estado", "Riesgo eléctrico expuesto",
                "Botiquín, camilla o extintor faltante o vencido", "Personal sin afiliación a seguridad social",
                "Incidente o accidente de trabajo", "Acto inseguro", "Condición insegura")),

        Component("AMBIENTAL", "Ambiental", "Ambiental",
            "Seguimiento ambiental: materiales, escombros (RCD), aguas y sumideros, polvo y ruido, residuos, forestal.",
            listOf(
                general,
                P("Materiales de construcción", "Acopio cubierto y confinado:\nSin invadir espacio público:"),
                P("Escombros (RCD)", "Cantidad generada (m³):\nSitio de disposición autorizado:\nCertificado de disposición:"),
                P("Aguas y sumideros", "Sumideros protegidos:\nSedimentos en la vía:\nLavado de llantas:"),
                P("Emisiones y ruido", "Humectación:\nHorario de trabajo:\nVehículos con carpa y en buen estado:"),
                P("Residuos sólidos y peligrosos", "Puntos ecológicos:\nAceites y combustibles (almacenamiento):\nKit antiderrames:"),
                P("Componente forestal y paisajismo", "Árboles en la zona:\nTratamientos con permiso:\nProtección de árboles y zonas verdes:"),
                fotos,
                T("Hallazgos y acciones", "Hallazgo / Acción / Responsable / Fecha"),
            ),
            listOf(
                P("Consumo de agua y energía", "Fuente del agua:\nConsumo:"), P("Derrames", "Qué se derramó:\nCantidad:\nAtención con kit:"),
                P("Fauna", "Especies vistas:\nManejo:"), T("Permisos ambientales", "Permiso / Autoridad / Vigencia"),
                P("Capacitación ambiental", "Tema:\nAsistentes:"),
            ),
            listOf("Material de construcción sin cubrir", "Escombros (RCD) acumulados o sin disponer", "Sumidero sin protección",
                "Arrastre de sedimentos o vertimiento", "Polvo sin humectar", "Ruido fuera de horario",
                "Residuos sólidos mal dispuestos", "Residuos peligrosos o aceites sin manejo", "Derrame de combustible o aceite",
                "Árbol afectado sin permiso", "Vehículo sin carpa o con fugas", "Mezclas o lavado de equipos sobre la vía")),

        Component("SOCIAL", "Gestión social", "Social",
            "Gestión social: PQRS, reuniones, divulgación, accesos a predios, comercio y mano de obra local.",
            listOf(
                general,
                P("Atención a la ciudadanía (PQRS)", "Recibidas:\nRespondidas:\nPendientes:"),
                P("Reuniones y comités", "Tipo (comité, reunión informativa):\nAsistentes:\nTemas y compromisos:"),
                P("Información y divulgación", "Volantes / piezas entregadas:\nVallas informativas:"),
                P("Predios y accesos", "Actas de vecindad:\nAccesos peatonales y vehiculares garantizados:"),
                P("Comercio y movilidad local", "Afectaciones:\nMedidas:"),
                P("Mano de obra local", "Trabajadores de la zona:"),
                fotos,
                T("Compromisos y observaciones", "Compromiso / Responsable / Fecha"),
            ),
            listOf(
                P("Acta de vecindad", "Predio / dirección:\nEstado encontrado:\nFirmas:"),
                P("Punto de atención a la ciudadanía", "Horario:\nAtenciones del período:"),
                P("Grupos vulnerables e inclusión", "Población:\nMedidas:"),
                P("Reclamación por daños", "Reclamante:\nDaño:\nTrámite:"),
            ),
            listOf("PQRS sin respuesta a tiempo", "Acceso a predio o garaje bloqueado", "Paso peatonal inseguro o sin accesibilidad",
                "Daño a predio o bien de tercero", "Falta de información a la comunidad", "Valla informativa faltante o desactualizada",
                "Queja por ruido, polvo u horario", "Afectación al comercio", "Acta de vecindad pendiente", "Conflicto con la comunidad")),

        Component("PMT", "Tránsito (PMT)", "Tránsito",
            "Plan de Manejo de Tránsito: señalización, desvíos, senderos peatonales, auxiliares y señalización nocturna.",
            listOf(
                P("Datos generales", "Fecha:\nFrente / tramo:\nPMT aprobado N.º:\nVigencia:"),
                T("Implementación del PMT", "Elemento / Cumple / Observación", listOf("Señales", "Conos y delineadores", "Barricadas",
                    "Polisombra / cerramiento", "Auxiliares de tránsito y paleteros", "Desvíos", "Senderos peatonales (ancho, piso, accesibilidad)",
                    "Señalización nocturna")),
                P("Afectación a la movilidad", "Colas / tiempos:\nNovedades:"),
                P("Registro fotográfico del PMT", "", "GRID"),
                P("Observaciones", "-"),
            ),
            listOf(P("Auxiliares de tránsito y paleteros", "Cantidad:\nUbicación:"), P("Desvíos y senderos peatonales", "Desvíos:\nSenderos (ancho, piso, accesibilidad):"),
                P("Cierre de vía", "Tramo:\nHorario:\nAutorización:"), P("Paso de transporte público", "Rutas afectadas:\nParaderos provisionales:")),
            listOf("PMT no implementado o incompleto", "Señal faltante, caída o en mal estado", "Sendero peatonal inexistente o inseguro",
                "Sin señalización nocturna", "Sin auxiliar de tránsito o paletero", "PMT vencido o sin aprobación",
                "Invasión de carril no autorizada", "Sin accesibilidad para personas con movilidad reducida")),

        Component("CALIDAD", "Calidad y ensayos", "Calidad",
            "Control de calidad: ensayos de laboratorio, resultados, materiales certificados y no conformidades.",
            listOf(
                general,
                T("Ensayos tomados", "Ensayo / Ubicación / Laboratorio"),
                T("Resultados recibidos", "Ensayo / Resultado / Especificación / Cumple"),
                T("Materiales", "Material / Certificado / Ficha técnica"),
                P("Procesos constructivos verificados", "-"),
                T("No conformidades", "No conformidad / Acción / Responsable / Fecha"),
                fotos,
            ),
            listOf(T("Densidades en campo", "Capa / Abscisa / % compactación / Cumple"),
                T("Cilindros y viguetas", "Elemento / Fecha de toma / Edad / Resistencia"),
                T("Topografía y niveles", "Punto / Cota de diseño / Cota medida / Diferencia")),
            listOf("Ensayo no cumple la especificación", "Ensayo no tomado o pendiente", "Material sin certificado de calidad",
                "Proceso constructivo no conforme", "Espesor o cota fuera de tolerancia", "Fisuras o defectos en lo construido",
                "Curado deficiente", "Compactación deficiente", "Diseño o plano sin aprobar")),

        Component("LLUVIA", "Reporte de lluvias", "Lluvias",
            "Lluvia en la obra: hora, intensidad, actividades afectadas, tiempo perdido y estado de la obra.",
            listOf(
                P("Datos de la lluvia", "Fecha:\nHora de inicio:\nHora de fin:\nDuración:\nIntensidad: leve / moderada / fuerte\nFuente: observación en obra / pluviómetro (mm):"),
                T("Frentes y actividades afectadas", "Frente / Actividad suspendida / Desde / Hasta"),
                P("Personal y equipo en espera", "Personal en espera:\nEquipo en espera:\nHoras perdidas:"),
                P("Estado de la obra después de la lluvia", "Encharcamientos:\nDaños a lo construido:\nMedidas de protección tomadas:"),
                fotos,
                P("Observaciones", "¿Se reanudaron las actividades? Hora:\nAfectación al programa de obra:"),
            ),
            listOf(P("Lluvia del día", "Hora de inicio:\nHora de fin:\nIntensidad:")),
            listOf("Encharcamiento", "Sumidero o drenaje obstruido", "Daño por lluvia en lo construido", "Talud o excavación inestable",
                "Arrastre de material")),

        Component("COMPRA", "Compra de materiales", "Compras",
            "Compra o entrega de materiales: proveedor, cantidades, valores y recepción en obra.",
            listOf(
                P("Datos de la compra", "Proveedor:\nNIT:\nFactura / remisión N.º:\nFecha de entrega:\nOrden de compra:"),
                T("Materiales", "Material / Unidad / Cantidad / Valor unitario / Valor total"),
                P("Recepción en obra", "Recibió:\nCantidad recibida completa: sí / no\nEstado del material:\nCumple especificaciones (certificados, fichas técnicas): sí / no"),
                P("Almacenamiento", "Lugar de almacenamiento:\nCondiciones (cubierto, sobre estibas, protegido de la humedad):"),
                P("Registro fotográfico (remisión y material entregado)", "", "TWO"),
                P("Observaciones", "-"),
            ),
            listOf(P("Entrega de material", "Material:\nCantidad:\nRemisión N.º:")),
            listOf("Cantidad entregada incompleta", "Material dañado o defectuoso", "Material sin certificado o ficha técnica",
                "Almacenamiento inadecuado", "Remisión o factura inconsistente")),
    )

    fun byKey(k: String) = all.firstOrNull { it.key == k }

    /** Nombre corto de una etiqueta (la de un componente o la escrita por el usuario). */
    fun tagName(t: String) = byKey(t)?.short ?: t

    /** Secciones genéricas, sirven en cualquier informe. */
    val generic = listOf(fotos, P("Observaciones", "-"), P("Conclusiones", "-"), P("Recomendaciones", "-"), P("Anexos", "-"),
        T("Lista de chequeo", CHECK, listOf("", "", "")), T("Tabla", "Columna 1 / Columna 2 / Columna 3"))
}
