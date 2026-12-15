package co.buildlog.app.sketch

import co.buildlog.app.sketch.dxfin.DxfLimits
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.block
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.doc
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.g
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.line
import co.buildlog.app.sketch.dxfin.DxfReadTest.Companion.read
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot

/**
 * 0.19.0 (pedido del usuario): crear bloques propios, guardarlos en la biblioteca y traerlos de un DXF o DWG escogiendo cuáles.
 */
class BloquesPropiosTest {
    private fun near(a: P, b: P, tol: Double = 1e-9) = assertTrue("esperaba $a y llegó $b", hypot(a.x - b.x, a.y - b.y) <= tol)
    private fun ln(id: Long, a: P, b: P) = El(id, Kind.LINE, listOf(a, b))

    /** Un bloque de una línea de (0,0) a (1,0) y un texto, con el punto base en (10, 10). */
    private fun puerta(): El = Inserts.make("Puerta", listOf(ln(1, P(10.0, 10.0), P(11.0, 10.0)),
        El(2, Kind.TEXT, listOf(P(10.5, 10.5)), name = "P", h = 0.2)), P(10.0, 10.0))

    @Test fun hacerYPoner_escalaGiroYPunto() {
        val b = puerta()
        assertEquals(Kind.INSERT, b.kind)
        near(P(0.0, 0.0), b.parts[0].pts[0]); near(P(1.0, 0.0), b.parts[0].pts[1])
        // Puesto en (100, 50), al doble y girado 90°: la línea va de (100, 50) a (100, 52).
        val put = b.copy(pts = listOf(P(100.0, 50.0)), w = 2.0, rot = 90.0)
        val l = Inserts.placed(put)[0]
        near(P(100.0, 50.0), l.pts[0]); near(P(100.0, 52.0), l.pts[1])
        val t = Inserts.placed(put)[1]
        assertEquals(0.4, t.h, 1e-12); assertEquals(90.0, t.rot, 1e-9)
        // Lo que se dibuja y a lo que se pega el imán son las piezas puestas.
        assertTrue(Shapes.of(put).any { it is PLine && it.pts.size == 2 })
        val g = SnapGeo.of(listOf(put))
        assertTrue(g.ends.any { hypot(it.x - 100.0, it.y - 52.0) < 1e-9 })
    }

    @Test fun girarReflejarEscalarYDescomponer_comoSiFueranLasPiezas() {
        val b = puerta().copy(id = 7, pts = listOf(P(5.0, 5.0)))
        fun ends(e: El) = Inserts.placed(e)[0].pts
        // Girar 90° alrededor de (0, 0).
        val r = EditOps.rotate(b, P(0.0, 0.0), 90.0)
        near(P(-5.0, 5.0), ends(r)[0]); near(P(-5.0, 6.0), ends(r)[1])
        // Reflejar sobre el eje y: la línea queda hacia la izquierda.
        val m = EditOps.mirror(b, P(0.0, 0.0), P(0.0, 1.0))
        near(P(-5.0, 5.0), ends(m)[0]); near(P(-6.0, 5.0), ends(m)[1])
        // Reflejar un bloque ya girado: igual que reflejar sus piezas puestas.
        val rm = EditOps.mirror(r, P(0.0, 0.0), P(1.0, 1.0))
        val exp = EditOps.mirror(Inserts.placed(r)[0], P(0.0, 0.0), P(1.0, 1.0)).pts
        near(exp[0], ends(rm)[0]); near(exp[1], ends(rm)[1])
        // Escalar 3 veces desde (5, 5).
        val s = EditOps.scale(b, P(5.0, 5.0), 3.0)
        near(P(8.0, 5.0), ends(s)[1])
        // Descomponer: las piezas sueltas, donde se veían.
        val parts = EditOps.explode(r, 100)
        assertEquals(listOf(Kind.LINE, Kind.TEXT), parts.map { it.kind })
        assertEquals(listOf(100L, 101L), parts.map { it.id })
        near(P(-5.0, 6.0), parts[0].pts[1])
    }

    @Test fun crearBloqueEnElEditor_unSoloPasoDeDeshacer() {
        val ed = Ed(Sketch("b", "Bloques", els = listOf(ln(1, P(0.0, 0.0), P(1.0, 0.0)), ln(2, P(0.0, 0.0), P(0.0, 1.0)), ln(3, P(9.0, 9.0), P(9.0, 8.0)))))
        ed.many = true; ed.picked = setOf(1L, 2L)
        val b = ed.makeBlock("Esquina", P(0.0, 0.0))!!
        assertEquals(listOf(3L, b.id), ed.sk.els.map { it.id })
        assertEquals(2, b.parts.size)
        assertEquals(b.id, ed.sel)
        // Ponerlo desde la biblioteca: con el pincel del bloque y un toque.
        ed.pick(Kind.INSERT, BlockLib.template(BlockLib.Item(b.name, b.parts)))
        ed.placeAt(P(20.0, 20.0))
        val put = ed.sk.els.last()
        assertEquals(Kind.INSERT, put.kind); assertEquals("Esquina", put.name)
        near(P(21.0, 20.0), Inserts.placed(put)[0].pts[1])
        ed.undo(); ed.undo()
        assertEquals(listOf(1L, 2L, 3L), ed.sk.els.map { it.id })
    }

    @Test fun json_idaYVuelta_yLoRaroSeSalta() {
        val b = puerta().copy(id = 4, pts = listOf(P(3.0, 4.0)), w = 1.5, rot = 30.0)
        val sk = Sketch("j", "J", els = listOf(b, El(5, Kind.COLUMN, listOf(P(0.0, 0.0)), w = 0.3, len = 0.3, d = 3.0, solid = true, lv = 0.5)))
        val back = SketchJson.read(SketchJson.write(sk))
        assertEquals(sk.els, back.els)
        // Bloques dentro de bloques no se leen; un bloque sin piezas tampoco.
        val raro = """{"v":2,"id":"x","title":"x","els":[
            {"id":1,"k":"insert","p":[0,0],"parts":[{"id":1,"k":"insert","p":[0,0],"parts":[{"id":1,"k":"line","p":[0,0,1,1]}]},{"id":2,"k":"line","p":[0,0,1,0]}]},
            {"id":2,"k":"insert","p":[5,5]}]}"""
        val r = SketchJson.read(raro)
        assertEquals(1, r.els.size)
        assertEquals(listOf(Kind.LINE), r.els[0].parts.map { it.kind })
        // Un esquema sin nada de esto queda igual que antes (sin «parts», «3d» ni «lv»).
        val plain = SketchJson.write(Sketch("p", "P", els = listOf(ln(1, P(0.0, 0.0), P(1.0, 1.0)))))
        assertFalse(plain.contains("parts") || plain.contains("\"3d\"") || plain.contains("\"lv\""))
    }

    @Test fun biblioteca_nombresLibresYTope() {
        val a = BlockLib.Item("Puerta", puerta().parts)
        val items = BlockLib.read(BlockLib.write(listOf(a, a.copy(name = "puerta"), BlockLib.Item("Vacío", emptyList()))))
        assertEquals(listOf("Puerta"), items.map { it.name }) // sin repetidos (sin importar mayúsculas) ni vacíos
        assertEquals(a.parts, items[0].parts)
        assertEquals("Puerta (2)", BlockLib.freeName(items, "Puerta"))
        assertEquals("Ventana", BlockLib.freeName(items, "Ventana"))
        assertEquals("Bloque", BlockLib.freeName(items, "   "))
    }

    @Test fun traerDeUnDxf_losBloquesConNombreConSuPuntoBase() {
        val hoja = block("HOJA", line(0.0, 0.0, 0.0, 1.0))
        val puerta = block("PUERTA", line(10.0, 10.0, 11.0, 10.0) + g(0, "INSERT", 8, "0", 2, "HOJA", 10, 10.0, 20, 10.0, 41, 2.0, 42, 2.0), bx = 10.0, by = 10.0)
        val anon = block("*U1", line(0.0, 0.0, 5.0, 5.0), flags = 1)
        val xref = block("XR", "", flags = 4)
        val txt = g(0, "TEXT", 8, "0", 10, 12.0, 20, 10.0, 40, 0.5, 1, "P1")
        val d = read(doc(g(0, "INSERT", 8, "0", 2, "PUERTA", 10, 0.0, 20, 0.0) + txt, blocks = hoja + puerta + anon + xref),
            DxfLimits(blocks = true))
        assertEquals(listOf("HOJA", "PUERTA"), d.blocks.map { it.name })
        val p = d.blocks[1]
        assertEquals(2, p.lines.size)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 1.0, 0.0), p.lines[0], 1e-9)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0, 2.0), p.lines[1], 1e-9) // la hoja anidada, al doble
        // Sin pedirlos no se guardan (abrir un plano no gasta memoria en esto).
        assertTrue(read(doc(g(0, "INSERT", 8, "0", 2, "PUERTA", 10, 0.0, 20, 0.0), blocks = hoja + puerta)).blocks.isEmpty())
        // Lo que se ofrece: todo el dibujo primero, y luego los bloques.
        val f = BlockImport.found(d)
        assertEquals(listOf(BlockImport.WHOLE, "HOJA", "PUERTA"), f.map { it.name })
        // En milímetros: la puerta de 1 unidad mide 1 mm.
        val parts = BlockImport.parts(f[2], 0.001)
        assertEquals(listOf(Kind.LINE, Kind.LINE), parts.map { it.kind })
        near(P(0.001, 0.0), parts[0].pts[1])
        // Todo el dibujo trae el texto (centrado como los de la app).
        val whole = BlockImport.parts(f[0], 1.0)
        val t = whole.single { it.kind == Kind.TEXT }
        assertEquals("P1", t.name); assertEquals(0.5, t.h, 1e-12)
    }

    @Test fun traerDeUnDxf_polilineaCerradaQuedaCerrada() {
        val sq = BlockImport.Found("Cuadro", listOf(doubleArrayOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0, 0.0, 0.0)), emptyList())
        val e = BlockImport.parts(sq, 1.0).single()
        assertEquals(Kind.PLINE, e.kind); assertTrue(e.closed); assertEquals(4, e.pts.size)
    }
}
