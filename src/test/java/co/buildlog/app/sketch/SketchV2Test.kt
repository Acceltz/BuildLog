package co.buildlog.app.sketch

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * El JSON del esquema en la 0.17 (versión 2): los esquemas guardados por la 0.16 abren igual, lo nuevo (elementos estructurales,
 * alto, abscisa a mano, datos del plano, papelera, foto e informe) va y vuelve, y lo viejo sigue escrito como antes para que la
 * 0.16 lo pueda leer. También la papelera y el número del plano.
 */
class SketchV2Test {
    /** Un esquema tal como lo escribe la 0.16 (SketchJson.VERSION = 1). */
    private val v1 = """{"v":1,"id":"abc","title":"Vía de acceso","project":"PROYECTO CRA 9","created":1700000000000,"updated":1700000100000,""" +
        """"geo":true,"epsg":9377,"els":[{"id":1,"k":"road","p":[4879500.25,2070100.5,4879560,2070150],"n":"Calzada 1","w":3.5,"len":0,""" +
        """"lanes":2,"berm":true,"bw":1,"rot":0,"step":20,"k0":0,"h":1},{"id":2,"k":"point","p":[4879530,2070170],"n":"P1","w":0,""" +
        """"len":0,"lanes":2,"berm":false,"bw":1,"rot":0,"step":20,"k0":0,"h":0.5}]}"""

    @Test fun v1_abreIgual() {
        val s = SketchJson.read(v1)
        assertEquals(Sketch("abc", "Vía de acceso", "PROYECTO CRA 9", 1_700_000_000_000, 1_700_000_100_000, geo = true, epsg = 9377, els = listOf(
            El(1, Kind.ROAD, listOf(P(4_879_500.25, 2_070_100.5), P(4_879_560.0, 2_070_150.0)), "Calzada 1", w = 3.5, lanes = 2, berm = true, bw = 1.0, h = 1.0),
            El(2, Kind.POINT, listOf(P(4_879_530.0, 2_070_170.0)), "P1", h = 0.5),
        )), s)
        assertEquals(PlanInfo(), s.plan)
        assertEquals(0L, s.deletedAt)
        assertNull(s.els[0].ks)
        assertEquals(0.0, s.els[0].d, 0.0)
        // Al guardarlo otra vez no aparece nada nuevo (solo la versión).
        val o = JSONObject(SketchJson.write(s))
        assertEquals(2, o.getInt("v"))
        for (k in listOf("plan", "deletedAt", "photoId", "reportId")) assertFalse(k, o.has(k))
        val e = o.getJSONArray("els").getJSONObject(0)
        assertFalse(e.has("d")); assertFalse(e.has("ks"))
        assertEquals(s, SketchJson.read(o.toString()))
    }

    @Test fun v2_idaYVuelta() {
        val plan = PlanInfo("IDU", "IDU-1234-2025", "Interventoría Accelt", "Bogotá, Calle 5 con Cra 9", Purpose.EXECUTION.key, "JP-003",
            "Ing. Revisor", "Ing. Aprobador", listOf(Rev(1, "01/12/2026", "Primera emisión"), Rev(2, "13/12/2026", "Se agrega la caja")),
            listOf("Nota 1", "Nota 2"), Paper.OFICIO.key)
        val s = Sketch("x1", "Cimentación", "PROYECTO CRA 9", 1, 2, geo = false, els = listOf(
            El(1, Kind.FOOTING, listOf(P(10.0, 10.0)), "Zapata 1", w = 1.5, len = 1.8, rot = 15.0, d = 0.4, ks = 45.5),
            El(2, Kind.COLUMN, listOf(P(10.0, 10.0)), "Columna 1", w = 0.3, len = 0.4, d = 3.0),
            El(3, Kind.BEAM, listOf(P(10.0, 10.0), P(16.0, 10.0)), "Viga 1", w = 0.3, d = 0.45),
            El(4, Kind.PEDESTAL, listOf(P(10.0, 10.0)), "Pedestal 1", w = 0.5, len = 0.5, d = 1.0),
            El(5, Kind.PIT, listOf(P(20.0, 5.0)), "Caja 1", w = 0.8, len = 0.8, d = 1.2, ks = 0.0),
            El(6, Kind.WALK, listOf(P(0.0, 0.0), P(30.0, 0.0)), "Andén 1", w = 2.0, d = 0.1),
        ), plan = plan, deletedAt = 1_765_000_000_000, photoId = 42, reportId = 7)
        assertEquals(s, SketchJson.read(SketchJson.write(s)))
        // La abscisa K0+000 (0 m) no se pierde: es distinta de «sin abscisa».
        assertEquals(0.0, SketchJson.read(SketchJson.write(s)).els[4].ks!!, 0.0)
        assertEquals(2, plan.rev)
        assertEquals(1, PlanInfo().rev)
    }

    @Test fun v2_loViejoSigueEscritoComoAntes() {
        // La 0.16 lee "id", "k", "p", "n", "w", "len"…: un elemento de la v2 los sigue teniendo con el mismo significado.
        val e = El(3, Kind.RECT, listOf(P(1.0, 2.0)), "Lote", w = 12.0, len = 30.0, rot = 15.0, ks = 120.0)
        val o = JSONObject(SketchJson.write(Sketch("z", "t", els = listOf(e)))).getJSONArray("els").getJSONObject(0)
        for (k in listOf("id", "k", "p", "n", "w", "len", "lanes", "berm", "bw", "rot", "step", "k0", "h")) assertTrue(k, o.has(k))
        assertEquals("rect", o.getString("k")); assertEquals(12.0, o.getDouble("w"), 0.0); assertEquals(120.0, o.getDouble("ks"), 0.0)
    }

    @Test fun v2_datosRarosNoDanan() {
        val raro = """{"v":7,"id":"q","title":"t","els":[{"id":1,"k":"pit","p":[0,0],"d":-5,"ks":"no"},{"id":2,"k":"column","p":[1,1],"d":"NaN"}],""" +
            """"plan":{"purpose":"otro","paper":"A0","number":"${"9".repeat(500)}","notes":["a","","b","c","d"],"revs":[{"n":0},{"date":"x"}]},"deletedAt":-3}"""
        val s = SketchJson.read(raro)
        assertEquals(2, s.els.size)
        assertEquals(0.0, s.els[0].d, 0.0)
        assertNull(s.els[0].ks)
        assertEquals(0.0, s.els[1].d, 0.0)
        assertEquals(Purpose.RECORD.key, s.plan.purpose)
        assertEquals(Paper.CARTA.key, s.plan.paper)
        assertEquals(PLAN_FIELD, s.plan.number.length)
        assertEquals(listOf("a", "b", "c"), s.plan.notes)
        assertEquals(listOf(1, 2), s.plan.revs.map { it.n })
        assertEquals(0L, s.deletedAt)
    }

    @Test fun papelera_seVenceALos30Dias() {
        val day = 86_400_000L
        val now = 100 * day
        val list = listOf(Sketch("a", "a"), Sketch("b", "b", deletedAt = now - 31 * day), Sketch("c", "c", deletedAt = now - 2 * day))
        assertEquals(listOf("b"), SketchStore.expired(list, now - 30 * day).map { it.id })
        assertEquals(listOf("b", "c"), SketchStore.expired(list, Long.MAX_VALUE).map { it.id })
    }

    @Test fun numeroDelPlano_inicialesYConsecutivo() {
        assertEquals("JP", PlanNumber.initials("Juan Pérez"))
        assertEquals("AP", PlanNumber.initials("Ing. Ana Pérez"))
        assertEquals("JP", PlanNumber.initials("Juan Pérez Gómez"))
        assertEquals("AP", PlanNumber.initials("Ana María Pérez Gómez"))
        assertEquals("AN", PlanNumber.initials("Ángela"))
        assertEquals("BL", PlanNumber.initials("  "))
        assertEquals("JP-001", PlanNumber.next("JP", emptyList()))
        assertEquals("JP-004", PlanNumber.next("JP", listOf("JP-003", "jp-001", "AP-009", "JP-x", "")))
        val a = Sketch("a", "a", "PROYECTO CRA 9", plan = PlanInfo(number = "JP-002"))
        val b = Sketch("b", "b", "proyecto cra 9 ", plan = PlanInfo(number = "JP-005"))
        val otro = Sketch("c", "c", "Otro", plan = PlanInfo(number = "JP-010"))
        assertEquals("JP-006", PlanNumber.forSketch(Sketch("n", "n", "PROYECTO CRA 9"), listOf(a, b, otro), "Juan Pérez"))
        assertEquals("JP-011", PlanNumber.forSketch(Sketch("n", "n", "Otro"), listOf(a, b, otro), "Juan Pérez"))
    }
}
