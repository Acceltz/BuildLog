package co.buildlog.app

import co.buildlog.app.map.MapPins
import co.buildlog.app.map.Pin
import co.buildlog.app.photos.DcimNames
import org.junit.Assert.*
import org.junit.Test

/**
 * Mapa con miles de fotos y cientos de proyectos (etapa 3, exceso). En un teléfono virtual de 2 GB el mapa con 3.350 fotos de informes y 201
 * proyectos dejó la app congelada (ANR, 47 s en el hilo de la pantalla): cada botón de filtro contaba sus fotos con
 * [MapPins.filter], que comparaba el proyecto de cada foto con [DcimNames.key], y cada [DcimNames.key] armaba cinco expresiones
 * regulares nuevas (en Android son lentas de armar). Ahora los nombres se comparan igual que antes, pero se cuentan de una vez.
 */
class MapaExcesoTest {
    /** Los nombres de proyecto y de archivo salen igual que antes (congela lo de la 0.16.0 antes de cambiar cómo se calculan). */
    @Test fun nombres_igualQueAntes() {
        assertEquals("Obra Cra 9", Fmt.safeFileName("  Obra  Cra 9 "))
        assertEquals("abcdefghij", Fmt.safeFileName("a/b\\c:d*e?f\"g<h>i|j"))
        assertEquals("Informe", Fmt.safeFileName("..Informe.. "))
        assertEquals("Tab Nueva línea", Fmt.safeFileName("Tab\tNueva\nlínea"))
        assertEquals("informe", Fmt.safeFileName(""))
        assertEquals("X", Fmt.safeFileName("///", "X"))
        assertEquals("x".repeat(80), Fmt.safeFileName("x".repeat(100)))
        assertEquals("ab", Fmt.safeFileName("a\u0000\u0007b"))
        assertEquals("puente fontibon", TeamRules.norm("Puente  Fontibón "))
        assertEquals("arbol nandu", TeamRules.norm("ÁRBOL\tÑandú"))
        assertEquals("obra cra 9", DcimNames.key("Obra  Cra 9"))
        assertEquals("obra cra 9", DcimNames.key("obra cra 9"))
        assertEquals("sin proyecto", DcimNames.key(""))
        assertEquals("Sin proyecto", DcimNames.folder("?*"))
        assertEquals("canal fontibon", DcimNames.key("Canal: Fontibón"))
    }

    private fun pin(n: Int, project: String) = Pin("p$n", 4.6, -74.0, n.toLong(), "Foto $n", project)

    /** El número de cada botón de filtro es el mismo que da el filtro (también con nombres que solo cambian en tildes o mayúsculas). */
    @Test fun conteoPorProyecto_igualAlFiltro() {
        val names = listOf("Obra Cra 9", "obra cra 9", "Puente Fontibón", "PUENTE FONTIBON", "Sin proyecto", "Canal: 1", "Canal 1")
        val pins = (0 until 300).map { pin(it, names[it % names.size]) }
        val counts = MapPins.counts(pins)
        for (p in MapPins.projects(pins)) assertEquals(p, MapPins.filter(pins, p).size, MapPins.count(counts, p))
        assertEquals(pins.size, counts.values.sum())
        assertEquals(0, MapPins.count(counts, "No existe"))
    }

    /** 200 proyectos y 5.000 fotos: los botones de filtro y un filtro se calculan en mucho menos de un segundo. */
    @Test fun cientosDeProyectos_rapido() {
        val pins = (0 until 5000).map { pin(it, "Exceso %03d".format(it % 200)) }
        val t0 = System.nanoTime()
        val names = MapPins.projects(pins)
        val counts = MapPins.counts(pins)
        val total = names.sumOf { MapPins.count(counts, it) }
        val one = MapPins.filter(pins, names[7]).size
        val ms = (System.nanoTime() - t0) / 1e6
        assertEquals(200, names.size)
        assertEquals(5000, total)
        assertEquals(25, one)
        assertTrue("tardó $ms ms", ms < 1500)
    }
}
