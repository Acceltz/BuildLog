package co.buildlog.app.map

import org.junit.Assert.*
import org.junit.Test
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource

/** El mapa cambia de fondo (o se sale de él) mientras se arma el eje del proyecto: la app se cerraba (0.33.2, reporte del usuario). */
class MapaCambiaFondoTest {
    /** Un fondo que ya no es el del mapa: la clase de verdad de MapLibre, sin cargar (su constructor es privado). */
    private val old = Class.forName("sun.misc.Unsafe").let { u ->
        u.getMethod("allocateInstance", Class::class.java).invoke(u.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null), Style::class.java) as Style
    }

    @Test fun unFondoViejo_noCierraLaApp() {
        val e = assertThrows(IllegalStateException::class.java) { old.getSourceAs<GeoJsonSource>("eje") }
        assertTrue(e.message, e.message!!.contains("when a newer style is loading/has loaded"))
        assertNull(liveSource(old, "eje"))
    }

    @Test fun lasFuentesSePidenEnUnSoloSitio() {
        val uses = java.io.File("src/main/java").walkTopDown().filter { it.extension == "kt" }.sumOf { Regex("""\.getSource(As)?\b""").findAll(it.readText()).count() }
        assertEquals("solo en liveSource", 1, uses)
    }
}
