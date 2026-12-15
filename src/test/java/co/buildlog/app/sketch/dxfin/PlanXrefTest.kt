package co.buildlog.app.sketch.dxfin

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Las referencias externas que no vienen en el archivo (0.24.0): el lector recuerda dónde va cada una y otro plano de la app (el
 * que se llama igual, o el que el usuario buscó) se pega ahí, con sus capas como «NOMBRE|capa».
 */
class PlanXrefTest {
    private fun g(vararg kv: Any): String = kv.toList().chunked(2).joinToString("") { (c, v) -> "$c\n$v\n" }
    private fun read(s: String) = DxfReader.read(s.byteInputStream())

    /** Un plano que pega «Topo.dwg» girado 90° y al doble, en (100, 50), en la capa EJES. */
    private val host = g(0, "SECTION", 2, "BLOCKS",
        0, "BLOCK", 8, "0", 2, "Topo", 70, 4, 10, 0.0, 20, 0.0, 1, "C:\\planos\\Topo.dwg", 0, "ENDBLK",
        0, "ENDSEC") +
        g(0, "SECTION", 2, "ENTITIES",
            0, "LINE", 8, "0", 10, 0.0, 20, 0.0, 11, 10.0, 21, 0.0,
            0, "INSERT", 8, "EJES", 2, "Topo", 10, 100.0, 20, 50.0, 41, 2.0, 42, 2.0, 50, 90.0,
            0, "ENDSEC", 0, "EOF")

    /** El plano pegado: una línea en CURVAS, otra en la capa 0 y un texto. */
    private val topo = g(0, "SECTION", 2, "ENTITIES",
        0, "LINE", 8, "CURVAS", 10, 1.0, 20, 0.0, 11, 1.0, 21, 1.0,
        0, "LINE", 8, "0", 10, 0.0, 20, 0.0, 11, 0.0, 21, 3.0,
        0, "TEXT", 8, "CURVAS", 10, 2.0, 20, 0.0, 40, 0.5, 50, 0.0, 1, "COTA 12",
        0, "ENDSEC", 0, "EOF")

    @Test fun nombreCorto() {
        assertEquals("TOPO", PlanXref.key("C:\\planos\\Topo.dwg"))
        assertEquals("B", PlanXref.key("../a/b.DXF"))
        assertEquals("SIN EXTENSION", PlanXref.key("Sin extension"))
    }

    @Test fun elLectorRecuerdaDondeVa() {
        val d = read(host)
        assertEquals(listOf("C:\\planos\\Topo.dwg"), d.info.xrefs)
        val u = d.xrefUses.single()
        assertEquals("TOPO", u.key)
        // (1, 0) girado 90° y al doble queda en (0, 2), y luego en (100, 52).
        assertEquals(100.0, u.a * 1 + u.b * 0 + u.e, 1e-9)
        assertEquals(52.0, u.c * 1 + u.d * 0 + u.f, 1e-9)
        assertEquals("EJES", d.layers[u.layer].name)
    }

    @Test fun seLePegaElPlano_enSuSitio_conSusCapas() {
        val d = read(host)
        val m = PlanXref.merge(d, mapOf("TOPO" to read(topo)), 1_000_000)
        assertTrue("ya no falta", m.info.xrefs.isEmpty())
        assertTrue(m.xrefUses.isEmpty())
        assertEquals(3, m.lines.count)
        val curvas = m.layers.indexOfFirst { it.name == "Topo|CURVAS" }
        assertTrue(curvas >= 0)
        val i = (0 until m.lines.count).first { m.lines.layer[it] == curvas }
        val s = m.lines.start[i]
        assertEquals(100.0, m.lines.xy[2 * s], 1e-9); assertEquals(52.0, m.lines.xy[2 * s + 1], 1e-9)
        assertEquals(98.0, m.lines.xy[2 * s + 2], 1e-9); assertEquals(52.0, m.lines.xy[2 * s + 3], 1e-9)
        // Lo de la capa 0 del plano pegado va en la capa de la inserción.
        val ejes = m.layers.indexOfFirst { it.name == "EJES" }
        assertEquals(1, (0 until m.lines.count).count { m.lines.layer[it] == ejes })
        val t = m.texts.single()
        assertEquals("COTA 12", t.s)
        assertEquals(100.0, t.x, 1e-9); assertEquals(54.0, t.y, 1e-9)
        assertEquals(1.0, t.h, 1e-9); assertEquals(90.0, t.rot, 1e-9)
        assertEquals(curvas, t.layer)
        assertTrue("el texto va después de las líneas del plano", t.order >= 1)
    }

    @Test fun sinPlano_oSinEspacio_sigueFaltando() {
        val d = read(host)
        assertSame(d, PlanXref.merge(d, emptyMap(), 1_000_000))
        val m = PlanXref.merge(d, mapOf("TOPO" to read(topo)), 2)
        assertEquals(1, m.lines.count)
        assertEquals(listOf("C:\\planos\\Topo.dwg"), m.info.xrefs)
        assertEquals(1, m.xrefUses.size)
        assertTrue(m.info.warnings.any { it.contains("quedaron por fuera") })
    }

    @Test fun elEsquemaGuardaLosPlanosPegados() {
        val b = PlanBase("abc", "Plano.dwg", How.MANUAL, 0, Fit.ID)
        assertFalse("sin planos pegados, el JSON de siempre", PlanBaseJson.write(b).has("xrefs"))
        val o = PlanBaseJson.write(b.copy(xrefs = mapOf("TOPO" to "x1", "RED" to "y2")))
        assertEquals(mapOf("TOPO" to "x1", "RED" to "y2"), PlanBaseJson.read(JSONObject(o.toString()))!!.xrefs)
        // Un archivo que no es de la app no se acepta.
        o.getJSONObject("xrefs").put("MALO", "../../datos")
        assertEquals(setOf("TOPO", "RED"), PlanBaseJson.read(o)!!.xrefs.keys)
    }
}
