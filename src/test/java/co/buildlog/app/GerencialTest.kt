package co.buildlog.app

import co.buildlog.app.Gerencial.Light
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** «Gerencial» (0.32.0): lo que se escoge y se ordena de lo que arma la oficina, con los contratos de ejemplo que van en la app. */
class GerencialTest {
    private val hoy = LocalDate.of(2026, 12, 23)
    private val archivo = File("src/main/assets/gerencial-ejemplo.json").readText()
    private fun filas() = JSONArray(Gerencial.shift(archivo, hoy))
    private fun ver(dia: LocalDate = hoy, rows: JSONArray = filas()) = Gerencial.read(rows, dia)
    private fun List<Gerencial.Contract>.de(id: String) = first { it.id == id }

    @Test fun losDeEjemplo_loPeorPrimero_conLasFechasDeHoy() {
        assertFalse("quedó una fecha fija", Regex("20\\d\\d-|[@#!]-?\\d").containsMatchIn(Gerencial.shift(archivo, hoy).replace("2026-", "").replace("2027-", "")))
        val l = ver()
        assertEquals(listOf("Colegio El Cedro" to Light.RED, "Vía El Roble" to Light.RED, "Parque Los Sauces" to Light.AMBER, "Alcantarillado La Ceiba" to Light.GRAY, "Andenes Los Pinos" to Light.GRAY, "Puente La Loma" to Light.GREEN),
            l.map { it.name to it.light })
        assertEquals(listOf("2 en rojo", "1 en amarillo", "2 sin datos", "1 bien"), Gerencial.counts(l).map { it.second })
        val r = l.de("k-roble")
        assertEquals("Termina el 15 de febrero de 2027 (54 días)", Gerencial.ends(r, hoy)); assertEquals(hoy, r.asOf); assertEquals("Obra", r.side)
        assertEquals("15 puntos de atraso en el avance · y 2 más", Gerencial.headline(r))
        assertEquals("Terminó el 24 de octubre", Gerencial.ends(l.de("k-cedro"), hoy))
        assertEquals("Falta: la fecha de terminación y el avance", Gerencial.headline(l.de("k-ceiba"))); assertEquals("Sin fecha de terminación", Gerencial.ends(l.de("k-ceiba"), hoy))
        assertEquals("Sin nada pendiente", Gerencial.headline(l.de("k-loma")))
        // Hace nueve días que la oficina no lo revisa: su verde ya no vale.
        assertTrue(l.de("k-pinos").stale); assertEquals("Sin datos recientes: lo último es del 14 de diciembre.", Gerencial.stale(l.de("k-pinos"), hoy)); assertEquals("", Gerencial.headline(l.de("k-pinos")))
        assertEquals("ni el de sus componentes", listOf(Light.GRAY), l.de("k-pinos").parts.map { it.light })
        assertEquals("con el año cuando es otro", listOf("27 de abril", "60 días, del 3 de diciembre", "15 de febrero de 2027"), r.parts.first { it.key == "contrato" }.lines.map { it.sub })
    }

    @Test fun losMotivosDeHoy_sonLosDeLasDosPortadas() {
        val r = ver().de("k-roble")
        assertEquals(listOf("avance", "oficios", "actas"), r.reasons.map { it.part }); assertEquals(0, r.hidden); assertEquals(512.0, r.due!!, 0.0); assertEquals("$ 512 M", Gerencial.millions(r.due))
        assertEquals(listOf(3L, 18L, 54L), r.next.map { java.time.temporal.ChronoUnit.DAYS.between(hoy, it.date) }); assertEquals(7, r.findings)
        assertEquals(listOf("avance", "oficios", "actas", "obra", "polizas", "contrato", "presupuesto"), r.parts.map { it.key })
        val acta = r.parts.first { it.key == "actas" }.lines[0]
        assertEquals(listOf(true, true, false), acta.steps.map { it.done }); assertNull(acta.steps[2].date); assertEquals("Cobrado" to "38 %", r.parts.first { it.key == "actas" }.figures[0])
        // A quien no ve plata no le llegan esas filas: solo sabe que hay un motivo más.
        val sin = JSONArray((0 until filas().length()).map { filas().getJSONObject(it) }.filter { !it.getBoolean("plata") })
        val x = ver(rows = sin).de("k-roble")
        assertEquals(1, x.hidden); assertFalse(x.money); assertNull(x.due); assertEquals(2, x.reasons.size); assertEquals("15 puntos de atraso en el avance · y 2 más", Gerencial.headline(x))
        // Le llegó, pero en una versión nueva: no es cosa de su rol.
        val rows = filas(); (0 until rows.length()).map { rows.getJSONObject(it) }.filter { it.getString("clave") == "portada" && it.getBoolean("plata") }.forEach { it.getJSONObject("datos").put("v", 2) }
        val nueva = ver(rows = rows).de("k-roble")
        assertEquals(0, nueva.hidden); assertTrue(nueva.money && nueva.update); assertNull(nueva.due)
    }

    @Test fun elColorDelDia_cambiaSinDatosNuevos() {
        val rows = filas()
        fun loma(d: Long) = ver(hoy.plusDays(d), rows).de("k-loma")
        assertEquals(listOf(Light.GREEN, Light.GREEN, Light.AMBER, Light.AMBER), listOf(0L, 3L, 4L, 9L).map { loma(it).light })
        assertEquals(1, loma(4).reasons.size); assertEquals(2, loma(9).reasons.size)
        // Pasados los días en que se podía confiar, un amarillo o un rojo se quedan y se avisa; lo que ya pasó no «viene».
        assertFalse(loma(4).stale); assertTrue(loma(5).stale); assertEquals(Light.AMBER, loma(5).light)
        assertEquals(listOf("Vence la póliza de responsabilidad civil"), loma(9).next.map { it.text })
        assertEquals(Light.RED, ver(hoy.plusDays(16), rows).de("k-sauces").light)
        assertEquals("Un día antes no hay nada calculado", Light.GRAY, loma(-1).light); assertEquals("", Gerencial.headline(loma(-1)))
    }

    @Test fun loQueNoSeEntiende_noTumbaNada() {
        fun uno(datos: String, mas: String = "") = ver(rows = JSONArray("""[{"contrato_id":"a","clave":"portada","plata":false,"datos":$datos}$mas]""")).single()
        val nuevo = uno("""{"v":2,"nombre":"X"}"""); assertTrue(nuevo.unread); assertEquals("Actualiza BuildLog para ver este contrato.", Gerencial.headline(nuevo))
        val parte = uno("""{"v":1,"codigo":"C-1","nombre":null,"termina":"mañana","avance":{"programado":null,"ejecutado":3},"dias":[{"desde":"2026-12-01","color":"morado","motivos":[7,{"texto":null}]},5],"viene":"no"}""",
            ""","x",{"contrato_id":"a","clave":"ensayos","plata":false,"datos":{"v":1,"titulo":"Ensayos","color":"azul","cifras":[["Uno",2],[],"z"],"lineas":[{"titulo":"T","pasos":[{"t":"P"}]}],"mas":2}},{"contrato_id":"a","clave":"otra","plata":false,"datos":{"v":9}},{"contrato_id":"a","clave":"rota"}""")
        assertEquals("C-1", parte.name); assertNull(parte.ends); assertNull(parte.progress); assertEquals(Light.GRAY, parte.light); assertTrue(parte.update); assertFalse(parte.unread); assertTrue(parte.next.isEmpty())
        val e = parte.parts.single(); assertEquals("Ensayos", e.title); assertEquals(Light.NONE, e.light); assertEquals("Uno" to "2", e.figures[0]); assertEquals(2, e.more); assertFalse(e.lines[0].steps[0].done)
        assertTrue(ver(rows = JSONArray()).isEmpty())
    }

    @Test fun cifrasYFechas() {
        assertEquals(listOf("41", "41,5", "1.234", "0"), listOf(41.0, 41.5, 1234.0, 0.0).map(Gerencial::number)); assertEquals("Sin datos", Gerencial.millions(null)); assertEquals("$ 4.850 M", Gerencial.millions(4850.0))
        assertEquals("1 de enero de 2027", Gerencial.say(LocalDate.of(2027, 1, 1), hoy)); assertEquals("Hay 1 motivo que tu rol no ve.", Gerencial.hidden(1))
        val l = ver(hoy.plusDays(53)).de("k-roble"); assertEquals("Termina el 15 de febrero (1 día)", Gerencial.ends(l, hoy.plusDays(53))); assertEquals("Termina hoy", Gerencial.ends(l, hoy.plusDays(54)))
    }
}
