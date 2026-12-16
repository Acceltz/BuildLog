package co.buildlog.app.sketch.landxml

import co.buildlog.app.sketch.P
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Lo que se toca en un plano de LandXML (0.25.0): pozos, tubos y puntos, el más cercano, capas apagadas y las filas. */
class LandPickTest {
    private val e0 = 4_880_000.0
    private val n0 = 2_070_000.0
    private fun at(dx: Double, dy: Double) = P(e0 + dx, n0 + dy)

    private val pz1 = LxStruct("PZ-1", "Red sanitaria", "", at(10.0, 10.0), 2560.5, 2557.0, 1.2, mapOf("T-1" to 2557.30, "T-2" to 2557.20))
    private val pz2 = LxStruct("PZ-2", "Red sanitaria", "", at(50.0, 10.0), 2560.0, null, null, mapOf("T-2" to 2556.80))
    private val pz3 = LxStruct("PZ-3", "", "", at(90.0, 10.0), null, null, null, emptyMap())
    private val t1 = LxPipe("T-1", "Red sanitaria", "", "PZ-0", "PZ-1", at(10.0, 60.0), at(10.0, 10.0), 0.3, "PVC", 2557.80, 2557.30, null)
    private val t2 = LxPipe("T-2", "Red sanitaria", "", "PZ-1", "PZ-2", at(10.0, 10.0), at(50.0, 10.0), 0.45, "PVC", 2557.20, 2556.80, null)
    private val p1 = LxPoint("P-1", "BV", "Borde de vía", at(30.0, 30.0), 2558.75)
    private val p2 = LxPoint("P-2", "", "", at(32.0, 30.0), null)
    private val data = LandData(9377, null, "Prueba", emptyList(), emptyList(), listOf(pz1, pz2, pz3), listOf(t1, t2), listOf(p1, p2), emptyList())

    @Test fun puntoTocadoDeLleno_junto_aUnTubo_ganaElPunto() {
        // Emulador 0.25.0: el punto a 0,4 m de un tubo, tocado encima, abría el tubo (antes el tubo siempre ganaba).
        val q = LxPoint("P-7", "BM", "", at(30.0, 10.4), 2558.0)
        val d = LandData(9377, null, "Prueba", emptyList(), emptyList(), listOf(pz1, pz2, pz3), listOf(t1, t2), listOf(q), emptyList())
        assertEquals("Punto P-7", LandPick.at(d, at(30.0, 10.4), 1.0)!!.title)
        // Más cerca del tubo que del punto: gana el tubo.
        assertEquals("Tubo T-2", LandPick.at(d, at(30.0, 10.05), 1.0)!!.title)
    }

    @Test fun pozo_filasYFormatos() {
        val h = LandPick.at(data, at(10.2, 10.1), 0.0)!!
        assertEquals("Pozo PZ-1", h.title)
        assertEquals(listOf(
            "Cota de tapa" to "2.560,50 m",
            "Cota de fondo" to "2.557,00 m",
            "Profundidad" to "3,30 m", // tapa − la batea más baja (2.557,20)
            "Llega T-1" to "batea 2.557,30 m",
            "Sale T-2" to "batea 2.557,20 m",
            "Tamaño" to "1,20 m",
            "Red" to "Red sanitaria",
        ), h.rows)
        assertEquals(pz1.at, h.at)
    }

    @Test fun pozo_sinBateas_profundidadHastaElFondo_yLoQueNoSeSabeNoSale() {
        val s = LxStruct("PZ-9", "", "", at(0.0, 0.0), 2560.0, 2558.25, null, emptyMap())
        val d = LandData(9377, null, "", emptyList(), emptyList(), listOf(s, pz3), emptyList(), emptyList(), emptyList())
        assertEquals(listOf("Cota de tapa" to "2.560,00 m", "Cota de fondo" to "2.558,25 m", "Profundidad" to "1,75 m"), LandPick.at(d, at(0.0, 0.0), 0.1)!!.rows)
        val h = LandPick.at(d, at(90.0, 10.0), 0.1)!!
        assertEquals("Pozo PZ-3", h.title)
        assertEquals(emptyList<Pair<String, String>>(), h.rows)
    }

    @Test fun pozo_dentroDeSuCirculoOCerca() {
        // PZ-3 no trae tamaño: círculo de 1,2 m (radio 0,6). Dentro sin tolerancia; a 0,9 m del centro solo con 0,3 m o más.
        assertEquals("Pozo PZ-3", LandPick.at(data, at(90.5, 10.0), 0.0)!!.title)
        assertNull(LandPick.at(data, at(90.0, 10.9), 0.2))
        assertEquals("Pozo PZ-3", LandPick.at(data, at(90.0, 10.9), 0.31)!!.title)
    }

    @Test fun tubo_filasYFormatos() {
        val h = LandPick.at(data, at(30.0, 10.2), 0.5)!!
        assertEquals("Tubo T-2", h.title)
        assertEquals(listOf(
            "Diámetro" to "450 mm",
            "Material" to "PVC",
            "Batea al comienzo" to "2.557,20 m en PZ-1",
            "Batea al final" to "2.556,80 m en PZ-2",
            "Pendiente" to "1,00 %", // (2.557,20 − 2.556,80) / 40 m
            "Largo" to "40,00 m",
            "Red" to "Red sanitaria",
        ), h.rows)
        assertEquals(at(30.0, 10.0), h.at) // el punto del tubo más cercano
    }

    @Test fun tubo_diametroEnMetros_pendienteDelArchivo_yBateaDelPozo() {
        val big = LxPipe("T-7", "", "", "PZ-1", null, at(10.0, 10.0), at(10.0, -30.0), 1.2, "", null, null, 0.025)
        val d = LandData(9377, null, "", emptyList(), emptyList(), listOf(pz1.copyWith("T-7" to 2556.10)), listOf(big), emptyList(), emptyList())
        val h = LandPick.at(d, at(10.0, -10.0), 0.5)!!
        assertEquals(listOf(
            "Diámetro" to "1,20 m",
            "Batea al comienzo" to "2.556,10 m en PZ-1", // el tubo no la trae: la dice su pozo
            "Pendiente" to "2,50 %",
            "Largo" to "40,00 m",
        ), h.rows)
    }

    @Test fun punto_filasYFormatos() {
        val h = LandPick.at(data, at(29.8, 30.1), 0.5)!!
        assertEquals("Punto P-1", h.title)
        assertEquals(listOf(
            "Código" to "BV",
            "Descripción" to "Borde de vía",
            "Cota" to "2.558,75 m",
            "Este" to "4.880.030,00",
            "Norte" to "2.070.030,00",
        ), h.rows)
        // P-2 no trae código, descripción ni cota: solo sus coordenadas.
        assertEquals(listOf("Este" to "4.880.032,00", "Norte" to "2.070.030,00"), LandPick.at(data, at(32.1, 30.0), 0.5)!!.rows)
    }

    @Test fun elMasCercanoDeCadaClase() {
        // Entre P-1 (a 1,2 m) y P-2 (a 0,8 m), P-2.
        assertEquals("Punto P-2", LandPick.at(data, at(31.2, 30.0), 2.0)!!.title)
        // Entre T-1 y T-2 cerca de su esquina (fuera del pozo): el más cercano.
        assertEquals("Tubo T-1", LandPick.at(data, at(10.1, 12.0), 1.0)!!.title)
        assertEquals("Tubo T-2", LandPick.at(data, at(12.0, 10.1), 1.0)!!.title)
        // Dos pozos al alcance: el más cercano.
        val near = LandData(9377, null, "", emptyList(), emptyList(), listOf(pz2, LxStruct("PZ-8", "", "", at(53.0, 10.0), null, null, null, emptyMap())),
            emptyList(), emptyList(), emptyList())
        assertEquals("Pozo PZ-8", LandPick.at(near, at(52.0, 10.0), 2.0)!!.title)
    }

    @Test fun primeroPozos_luegoTubos_luegoPuntos() {
        // En el centro de PZ-2 también pasa T-2: gana el pozo.
        assertEquals("Pozo PZ-2", LandPick.at(data, at(50.0, 10.0), 1.0)!!.title)
        // Un punto encima de un tubo: gana el tubo.
        val d = LandData(9377, null, "", emptyList(), emptyList(), emptyList(), listOf(t2), listOf(LxPoint("P-5", "", "", at(30.0, 10.0), null)), emptyList())
        assertEquals("Tubo T-2", LandPick.at(d, at(30.0, 10.0), 1.0)!!.title)
    }

    @Test fun capaApagada_noSeToca() {
        // Dentro de PZ-1 y sobre T-1: con los pozos apagados, el tubo.
        assertEquals("Pozo PZ-1", LandPick.at(data, at(10.0, 10.3), 0.1)!!.title)
        assertEquals("Tubo T-1", LandPick.at(data, at(10.0, 10.3), 0.1) { it != LandLayers.STRUCTS }!!.title)
        assertNull(LandPick.at(data, at(50.0, 10.0), 0.5) { it == LandLayers.POINTS })
        assertNull(LandPick.at(data, at(30.0, 30.0), 0.5) { false })
        assertNotNull(LandPick.at(data, at(30.0, 30.0), 0.5) { it == LandLayers.POINTS })
    }

    @Test fun nadaCerca_oToqueRaro() {
        assertNull(LandPick.at(data, at(500.0, 500.0), 5.0))
        assertNull(LandPick.at(data, P(Double.NaN, n0), 5.0))
        assertNull(LandPick.at(data, at(30.0, 31.0), Double.NaN)) // tolerancia rara: cero
        val empty = LandData(null, null, "", emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertNull(LandPick.at(empty, at(0.0, 0.0), 10.0))
        // Datos dañados no cierran nada: se saltan.
        val bad = LandData(9377, null, "", emptyList(), emptyList(),
            listOf(LxStruct("PZ-X", "", "", P(Double.NaN, 0.0), Double.NaN, null, Double.POSITIVE_INFINITY, mapOf("T-X" to Double.NaN))),
            listOf(LxPipe("T-X", "", "", null, null, P(Double.NaN, 0.0), at(0.0, 0.0), Double.NaN, "", null, null, null)),
            listOf(LxPoint("P-X", "", "", P(0.0, Double.POSITIVE_INFINITY), Double.NaN)), emptyList())
        assertNull(LandPick.at(bad, at(0.0, 0.0), 10.0))
    }

    private fun LxStruct.copyWith(inv: Pair<String, Double>) = LxStruct(name, network, desc, at, rim, sump, size, inverts + inv)
}
