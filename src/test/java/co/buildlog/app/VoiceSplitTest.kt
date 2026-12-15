package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/** Dictado repartido (prueba): frases de ejemplo sobre un informe como el de la plantilla de Obra. */
class VoiceSplitTest {
    private val info = VoiceSplit.Part(1, "text", "Información general",
        "Contrato:\nFrente / tramo:\nFecha:\nHorario de trabajo:\nClima: soleado / nublado / lluvia")
    private val personal = VoiceSplit.Part(2, "table", "Personal y equipo en obra", TableData(listOf("Recurso", "Cantidad", "Observación"),
        listOf("Ingenieros", "Maestros", "Oficiales", "Ayudantes", "Retroexcavadora", "Volqueta", "Vibrocompactador", "Mezcladora")
            .map { listOf(it, "", "") }).json())
    private val actividades = VoiceSplit.Part(3, "text", "Actividades ejecutadas", "1.\n2.\n3.")
    private val avance = VoiceSplit.Part(4, "table", "Avance", TableData(listOf("Actividad", "Cantidad del día", "Acumulado", "% de avance"),
        listOf(listOf("Excavación", "", "", ""), listOf("Relleno", "", "120 m³", "30%"), listOf("", "", "", ""))).json())
    private val sst = VoiceSplit.Part(5, "text", "Seguridad, salud en el trabajo y ambiental",
        "Charla de seguridad:\nSeñalización y cerramiento:\nManejo de escombros y materiales:\nIncidentes:")
    private val epp = VoiceSplit.Part(6, "table", "Elementos de protección personal (EPP)", TableData(listOf("Elemento", "Cumple", "Observación"),
        listOf("Casco", "Botas", "Guantes").map { listOf(it, "", "") }).json())
    private val pendientes = VoiceSplit.Part(9, "text", "Pendientes y observaciones", "")
    private val obra = listOf(info, personal, actividades, avance, sst, pendientes)

    private fun rows(json: String) = TableData.parse(json).rows.associate { it[0] to it }

    @Test fun frases_porPuntosYConectores() {
        assertEquals(listOf("hay cinco oficiales y tres ayudantes", "la excavación va en 40%", "llovió en la tarde"),
            VoiceSplit.sentences("hay cinco oficiales y tres ayudantes además la excavación va en 40% también llovió en la tarde"))
        assertEquals(listOf("Se fundió la placa", "Por la tarde, revisión"), VoiceSplit.sentences("Se fundió la placa. Por la tarde, revisión."))
        assertEquals(emptyList<String>(), VoiceSplit.sentences("  .  "))
    }

    /** Conectores en mayúsculas y con tilde: la expresión debe ignorar mayúsculas también fuera del inglés (bandera «u»). */
    @Test fun frases_conectoresEnMayusculasConTilde() {
        assertEquals(listOf("hay cinco oficiales", "la excavación va en 40%", "llovió en la tarde"),
            VoiceSplit.sentences("hay cinco oficiales ADEMÁS la excavación va en 40%, TAMBIÉN llovió en la tarde"))
    }

    @Test fun numeros_enCifrasYEnPalabras() {
        fun n(s: String) = VoiceSplit.numbers(VoiceSplit.tokens(s)).first()
        assertEquals(32.0, n("treinta y dos metros cúbicos").value, 0.0); assertEquals("m³", n("treinta y dos metros cúbicos").unit)
        assertEquals(2.5, n("dos y medio").value, 0.0)
        assertTrue(n("cuarenta por ciento").percent); assertEquals(40.0, n("cuarenta por ciento").value, 0.0)
        assertTrue(n("40%").percent)
        assertEquals(12.5, n("12,5 m3").value, 0.0); assertEquals("m³", n("12,5 m3").unit)
        assertEquals(120.0, n("ciento veinte").value, 0.0)
        assertEquals(1250.0, n("1.250").value, 0.0)
        assertEquals("12,5", VoiceSplit.format(12.5)); assertEquals("5", VoiceSplit.format(5.0))
    }

    @Test fun dictadoCompleto_cadaFraseASuParte() {
        val said = "hay cinco oficiales y tres ayudantes además la excavación va en 40% también llovió en la tarde"
        val plan = VoiceSplit.plan(said, obra, pendientes.id)
        assertEquals(listOf(2L, 4L, 1L), plan.map { it.to })
        val a = VoiceSplit.apply(plan, obra, pendientes.id, "")
        val p = rows(a.bodies.getValue(2))
        assertEquals("5", p.getValue("Oficiales")[1]); assertEquals("3", p.getValue("Ayudantes")[1]); assertEquals("", p.getValue("Maestros")[1])
        assertEquals("40%", rows(a.bodies.getValue(4)).getValue("Excavación")[3])
        assertTrue(a.bodies.getValue(1).endsWith("Clima: Llovió en la tarde"))
        assertTrue(a.bodies.getValue(1).startsWith("Contrato:\nFrente / tramo:"))
        assertEquals("", a.here)
        assertEquals("«Personal y equipo en obra»: Oficiales 5, Ayudantes 3", a.notes[0])
    }

    @Test fun loQueNoEncaja_seQuedaAqui() {
        val plan = VoiceSplit.plan("revisar con el contratista la programación de la semana", obra, pendientes.id)
        assertEquals(listOf(pendientes.id), plan.map { it.to })
        assertEquals("Revisar con el contratista la programación de la semana", VoiceSplit.apply(plan, obra, pendientes.id, "").here)
    }

    @Test fun textoAbierto_tienePrioridadSiEsDelMismoTema() {
        // Escribiendo «Actividades ejecutadas»: una actividad sin cifras se queda ahí; con su fila y un porcentaje va a «Avance».
        assertEquals(actividades.id, VoiceSplit.guess("se fundió la placa del segundo piso", obra, actividades.id))
        assertEquals(avance.id, VoiceSplit.guess("la excavación va en 40%", obra, actividades.id))
    }

    @Test fun equipo_retroYVolquetas() {
        val pc = VoiceSplit.plan("llegaron una retro y dos volquetas", obra, pendientes.id)
        assertEquals(listOf(personal.id), pc.map { it.to })
        val r = rows(VoiceSplit.apply(pc, obra, pendientes.id, "").bodies.getValue(personal.id))
        assertEquals("1", r.getValue("Retroexcavadora")[1]); assertEquals("2", r.getValue("Volqueta")[1])
    }

    @Test fun avance_actividadNueva_enLaFilaVacia() {
        val pc = VoiceSplit.plan("se instalaron 12 metros de tubería", obra, pendientes.id)
        assertEquals(listOf(avance.id), pc.map { it.to })
        val t = TableData.parse(VoiceSplit.apply(pc, obra, pendientes.id, "").bodies.getValue(avance.id))
        assertEquals(3, t.rows.size)
        assertEquals(listOf("Se instalaron 12 metros de tubería", "12 m", "", ""), t.rows[2])
        assertEquals("30%", t.rows[1][3]) // lo que ya estaba no cambia
    }

    @Test fun acumulado_vaALaColumnaAcumulado() {
        val t = VoiceSplit.fillTable(TableData.parse(avance.body), "el relleno acumulado va en 150 metros cúbicos")!!.first
        assertEquals("150 m³", t.rows[1][2]); assertEquals("", t.rows[1][1])
    }

    @Test fun sst_alFinalDelTextoOEnLaFilaDeLaTabla() {
        // Sin tabla de EPP: al final del texto de seguridad (no en «Charla de seguridad:»).
        val pc = VoiceSplit.plan("se revisó el uso de casco y arnés", obra, pendientes.id)
        assertEquals(listOf(sst.id), pc.map { it.to })
        val body = VoiceSplit.apply(pc, obra, pendientes.id, "").bodies.getValue(sst.id)
        assertTrue(body.startsWith("Charla de seguridad:\n")); assertTrue(body.endsWith("Incidentes:\nSe revisó el uso de casco y arnés"))
        // Con la tabla de EPP: en la observación de «Casco».
        val conEpp = obra + epp
        val pc2 = VoiceSplit.plan("un trabajador sin casco en la zanja", conEpp, pendientes.id)
        assertEquals(listOf(epp.id), pc2.map { it.to })
        assertEquals("Un trabajador sin casco en la zanja", rows(VoiceSplit.apply(pc2, conEpp, pendientes.id, "").bodies.getValue(epp.id)).getValue("Casco")[2])
    }

    @Test fun texto_renglonVacioYCampoEscrito() {
        assertEquals("1. Se fundió la placa\n2.\n3." to "renglón 1", VoiceSplit.fillText("1.\n2.\n3.", "se fundió la placa"))
        assertEquals("Clima: nublado; llovió a las 3" to "Clima", VoiceSplit.fillText("Clima: nublado", "llovió a las 3"))
        assertEquals("Hola\nSe fundió" to "al final", VoiceSplit.fillText("Hola", "se fundió"))
    }

    @Test fun cambiarDestino_yTablaLlena() {
        // El usuario manda la frase a otra parte: se respeta.
        val a = VoiceSplit.apply(listOf(VoiceSplit.Piece("hay cinco oficiales", pendientes.id)), obra, pendientes.id, "Nota.")
        assertEquals("Nota. Hay cinco oficiales", a.here); assertTrue(a.bodies.isEmpty())
        // Una tabla sin filas libres y que no nombra nada: la frase se queda aquí.
        val llena = VoiceSplit.Part(7, "table", "Avance", TableData(listOf("Actividad", "%"), List(TableData.MAX_ROWS) { listOf("x$it", "1") }).json())
        val b = VoiceSplit.apply(listOf(VoiceSplit.Piece("se instalaron 12 metros", 7)), listOf(llena, pendientes), pendientes.id, "")
        assertEquals("Se instalaron 12 metros", b.here); assertEquals("Aquí, al final", b.notes[0])
    }
}
