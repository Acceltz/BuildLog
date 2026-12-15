package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test

/**
 * 0.21, «Nuevo proyecto» y la tarjeta del inicio: lo nuevo del proyecto (componente principal, abscisas inicial y final, portada y
 * fijado) va en `groups.info` con los datos de la marquilla, sin cambiar la base. Lo guardado antes se sigue leyendo igual.
 */
class ProyectoDatosTest {
    @Test fun nuevos_idaYVuelta() {
        val i = ProjectInfo(contract = "123-2026", component = "SST", from = "K12+000", to = "K14+880", cover = "shot:7",
            autoCover = false, pinned = true)
        assertEquals(i, ProjectInfo.parse(i.json()))
        assertFalse(i.isEmpty)
    }

    @Test fun deFabrica_noSeEscriben() {
        // Portada automática y sin fijar son lo de fábrica: un proyecto de antes sigue dando el mismo JSON.
        assertEquals("", ProjectInfo().json())
        assertEquals("""{"contract":"1"}""", ProjectInfo(contract = "1").json())
        assertTrue(ProjectInfo.parse("""{"entity":"IDU"}""").autoCover)
        assertFalse(ProjectInfo.parse("""{"entity":"IDU"}""").pinned)
        assertEquals("""{"pinned":true}""", ProjectInfo(pinned = true).json())
        assertEquals("""{"autoCover":false}""", ProjectInfo(autoCover = false).json())
    }

    @Test fun loDeAntes_seLeeIgual() {
        val old = """{"entity":"IDU","contract":"IDU-1","contractor":"C","supervisor":"I","town":"Bogotá","code":"AC9"}"""
        val i = ProjectInfo.parse(old)
        assertEquals(ProjectInfo("IDU", "IDU-1", "C", "I", "Bogotá", "AC9"), i)
        // Lo de antes no gana claves nuevas (la portada automática y sin fijar no se escriben).
        assertEquals(i, ProjectInfo.parse(i.json()))
        listOf("component", "from", "to", "cover", "autoCover", "pinned").forEach { assertFalse(it, i.json().contains("\"$it\"")) }
    }

    @Test fun tramo_soloConLasDosAbscisas() {
        assertEquals(12000.0 to 14880.0, ProjectInfo(from = "K12+000", to = "K14+880").range())
        assertEquals(0.0 to 2880.0, ProjectInfo(from = "0", to = "2880").range())
        assertNull(ProjectInfo(from = "K12+000").range())
        assertNull(ProjectInfo(from = "K14+000", to = "K12+000").range()) // al revés no
        assertNull(ProjectInfo(from = "K1+000", to = "K1+000").range())   // sin largo
        assertNull(ProjectInfo(from = "abc", to = "K1+000").range())
    }

    /**
     * 0.21.0 (emulador, C4): con la final antes de la inicial salía el mensaje rojo pero «Crear» seguía prendido y las abscisas se
     * perdían en silencio. Ahora «Crear» y «Guardar» se apagan mientras [ProjectInfo.stationsBad] diga que están mal.
     */
    @Test fun abscisasMal_noDejanGuardar() {
        assertFalse(ProjectInfo().stationsBad())                                   // sin abscisas: se llenan después
        assertFalse(ProjectInfo(from = " ", to = "").stationsBad())
        assertFalse(ProjectInfo(from = "K12+000", to = "K14+880").stationsBad())
        assertTrue(ProjectInfo(from = "K14+880", to = "K12+000").stationsBad())    // al revés
        assertTrue(ProjectInfo(from = "K12+000").stationsBad())                    // falta la final
        assertTrue(ProjectInfo(to = "K12+000").stationsBad())                      // falta la inicial
        assertTrue(ProjectInfo(from = "abc", to = "K1+000").stationsBad())         // no se entiende
    }

    @Test fun largos_seCortan() {
        val i = ProjectInfo.parse("""{"component":"${"x".repeat(99)}","from":"${"1".repeat(99)}","cover":"${"s".repeat(999)}"}""")
        assertTrue(i.component.length <= 20)
        assertTrue(i.from.length <= ProjectInfo.STATION)
        assertTrue(i.cover.length <= 40)
    }

    @Test fun portada_escogida() {
        assertEquals(7L, ProjectInfo(cover = "shot:7").coverShot())
        assertEquals(0L, ProjectInfo(cover = "shot:7").coverItem())
        assertEquals(9L, ProjectInfo(cover = "item:9").coverItem())
        assertEquals(0L, ProjectInfo(cover = "otra:9").coverItem())
        assertEquals("shot:3", ProjectInfo.shotCover(3))
        assertEquals("item:4", ProjectInfo.itemCover(4))
    }

    @Test fun componente_escogeLaPlantillaDelPrimerInforme() {
        assertEquals("SST", ProjectInfo(component = "SST").template())
        assertEquals("", ProjectInfo(component = "OTRO").template())
        assertEquals("", ProjectInfo().template())
        assertEquals(listOf("OBRA", "SST", "AMBIENTAL", "SOCIAL", "OTRO"), ProjectInfo.MAIN.map { it.first })
    }
}
