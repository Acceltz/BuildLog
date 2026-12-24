package co.buildlog.app

import co.buildlog.app.OfficeLink.Reply
import co.buildlog.app.OfficeLink.Trouble
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.util.Base64
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** La conexión de «Gerencial» (0.33.0) con un servidor de mentira en memoria y, si está prendido el simulado de BuildDesk, con él. */
class OfficeLinkTest {
    private fun texto(u: String, k: String = "sb_publishable_x", c: String? = "cod") =
        "BD1-" + Base64.getUrlEncoder().withoutPadding().encodeToString(JSONObject().put("u", u).put("k", k).apply { if (c != null) put("c", c) }.toString().toByteArray())
    private fun malo(t: String, test: Boolean = false) = try { OfficeInvite.read(t, test); fail("la aceptó: $t"); "" } catch (e: OfficeInvite.Bad) { e.message!! }

    @Test fun invitacion_soloServidoresSeguros() {
        val t = texto("https://Abcd.supabase.co/")
        val i = OfficeInvite.read("Hola, entra con esto:\n${t.take(20)}\n${t.drop(20)}", false)
        assertEquals("https://abcd.supabase.co", i.url); assertEquals("abcd.supabase.co", i.host); assertEquals("cod", i.code)
        assertNull(OfficeInvite.read(texto("https://a.co", c = null) + " y listo", false).code)
        for (u in listOf("http://abcd.supabase.co", "https://conocido.co@otro.co", "https://a.co/x", "https://a.co?x=1", "ftp://a.co", "", "https://", "http://10.0.2.2:9650", "javascript:1")) assertTrue(u, "no es segura" in malo(texto(u)))
        assertEquals("http://10.0.2.2:9650", OfficeInvite.read(texto("http://10.0.2.2:9650"), true).url); malo(texto("http://10.0.2.3"), true)
        assertTrue("secreta" in malo(texto("https://a.co", "sb_secret_x"))); malo(texto("https://a.co", "eyJhbGci")); malo(texto("https://a.co", "sb_publishable_x\r\nOtra: 1"))
        assertTrue("dos invitaciones" in malo(t + texto("https://otro.co")))
        for (x in listOf("", "BD1-", "AVC1:abc", "BD1-%%%")) malo(x)
    }

    /** Un servidor con una cuenta y unas filas; [antes] corre al recibir cada pedido. */
    private class Falso : OfficeLink.Net {
        var falla: Reply? = null; var sinRed = false; var antes: (String) -> Unit = {}
        val pedidos = ArrayList<String>(); val desde = ArrayList<Long>()
        val cuentas = HashMap(mapOf("yo@x.example" to "clave-larga")); val invitados = hashSetOf("nuevo@x.example")
        var renovar = "r0"; var pase = "a0"; var n = 0; var acepta = "bien"; var estado = "bien"; var epoca = "e1"
        var filas = linkedMapOf<String, Int>("a|portada" to 1, "b|portada" to 2)
        private fun sesion(): Reply { n++; pase = "a$n"; renovar = "r$n"; return Reply(200, """{"access_token":"$pase","refresh_token":"$renovar","expires_in":3600}""") }
        override fun post(url: String, headers: Map<String, String>, body: String): Reply {
            val ruta = url.removePrefix("https://s.co"); pedidos += ruta; antes(ruta)
            if (sinRed) throw IOException("sin red"); falla?.let { return it }
            assertEquals("sb_publishable_x", headers["apikey"]); val j = JSONObject(body)
            return when (ruta) {
                "/auth/v1/token?grant_type=password" -> if (cuentas[j.getString("email")] == j.getString("password")) sesion() else Reply(400, """{"error_code":"invalid_credentials"}""")
                "/auth/v1/token?grant_type=refresh_token" -> if (j.getString("refresh_token") == renovar) sesion() else Reply(400, """{"error_code":"refresh_token_not_found"}""")
                "/auth/v1/signup" -> { val m = j.getString("email"); if (m in cuentas) Reply(422, """{"error_code":"user_already_exists"}""") else if (m !in invitados) Reply(403, """{"error_code":"hook_error"}""") else { cuentas[m] = j.getString("password"); sesion() } }
                else -> if (headers["Authorization"] != "Bearer $pase") Reply(401, """{"code":"PGRST301"}""") else if (ruta.endsWith("bd_aceptar")) Reply(200, """{"estado":"$acepta"}""")
                    else { val d = j.getLong("p_desde"); desde += d; assertEquals("equipo-1", j.getString("p_equipo"))
                        if (estado != "bien") Reply(200, """{"estado":"$estado"}""") else Reply(200, JSONObject().put("estado", "bien").put("epoca", epoca).put("nombre", "Empresa").put("ultima", filas.values.maxOrNull() ?: 0).put("vivas", JSONArray(filas.values.toList()))
                            .put("filas", JSONArray(filas.filter { it.value > d }.map { (k, v) -> JSONObject().put("contrato_id", k.split("|")[0]).put("clave", k.split("|")[1]).put("plata", "$" in k).put("version", v).put("datos", JSONObject().put("v", 1).put("nombre", k)) })).toString()) }
            }
        }
    }
    private class Disco(var s: String? = null) : OfficeLink.Disk { override fun read() = s; override fun write(s: String?) { this.s = s } }
    private var hora = 1_000_000_000_000L
    private fun link(s: Falso, d: Disco) = OfficeLink(d, s, "BuildLog de prueba", { "equipo-1" }) { hora }
    private val inv = OfficeInvite("https://s.co", "sb_publishable_x", "cod"); private val mio = inv.copy(code = null)
    private fun OfficeLink.hay() = saved()!!.rows.map { it.getString("contrato_id") + "|" + it.getString("clave") }.sorted()

    @Test fun entrar_conCuentaConInvitacionYLoQueSale() {
        val s = Falso(); val d = Disco(); val l = link(s, d)
        assertNull(l.connect(mio, " yo@x.example ", "clave-larga")); assertEquals(listOf("a|portada", "b|portada"), l.hay()); assertFalse("no acepta sin código", s.pedidos.any { "aceptar" in it })
        assertFalse("la contraseña no se guarda", "clave-larga" in d.s!!); assertEquals("Empresa", l.saved()!!.org); assertEquals(l.saved(), OfficeLink.Saved.read(d.s!!)!!.copy(rows = l.saved()!!.rows))
        fun dice(i: OfficeInvite, m: String, c: String = "clave-larga") = link(s, Disco()).connect(i, m, c)
        assertTrue("correo o la contraseña" in dice(mio, "yo@x.example", "otra-clave")!!); assertTrue("no tiene invitación" in dice(inv, "nadie@x.example")!!); assertTrue("La contraseña no es" in dice(inv, "yo@x.example", "otra-clave")!!)
        assertNull(dice(inv, "nuevo@x.example")); s.acepta = "usada"; assertNull("reinstala con la misma", dice(inv, "nuevo@x.example"))
        s.estado = "nadie"; assertTrue("la usó otra persona" in dice(inv, "nuevo@x.example")!!); assertTrue("no tiene acceso" in dice(mio, "yo@x.example")!!); s.estado = "bien"
        for ((e, t) in mapOf("no_existe" to "no existe", "anulada" to "anuló", "vencida" to "venció", "otro_correo" to "otro correo")) { s.acepta = e; assertTrue(e, t in dice(inv, "nuevo@x.example")!!) }
        for ((r, t) in listOf(Reply(429, "{}") to "Muchos intentos", Reply(302, "") to "otra dirección", Reply(200, "<html>") to "Sin señal", Reply(540, "") to "dormido", Reply(402, "") to "gratis", Reply(500, "") to "Sin señal")) { s.falla = r; assertTrue("${r.status}", t in dice(mio, "yo@x.example")!!) }
    }

    @Test fun cambiarDeServidor_noPierdeElAnteriorSiFalla() {
        val s = Falso(); val l = link(s, Disco()); l.connect(mio, "yo@x.example", "clave-larga"); val antes = l.saved()
        s.sinRed = true; assertNotNull(l.connect(mio, "yo@x.example", "clave-larga")); assertSame(antes, l.saved()); s.sinRed = false
        assertNotNull(l.connect(mio, "yo@x.example", "mala-mala")); assertSame(antes, l.saved())
    }

    @Test fun bajar_juntaLoQueCambio() {
        val s = Falso(); val l = link(s, Disco()); l.connect(mio, "yo@x.example", "clave-larga")
        assertEquals(Trouble.NONE, l.refresh()); assertEquals("solo lo nuevo", listOf(0L, 2L), s.desde)
        s.filas["a|portada"] = 3; s.filas["a|actas"] = 4; s.filas.remove("b|portada"); l.refresh(); assertEquals(listOf("a|actas", "a|portada"), l.hay()); assertEquals(4L, l.saved()!!.last)
        // Le dan algo que ya tenía número viejo: se pide todo otra vez, una sola vez.
        s.desde.clear(); s.filas["c|portada"] = 1; l.refresh(); assertEquals(listOf(4L, 0L), s.desde); assertEquals(listOf("a|actas", "a|portada", "c|portada"), l.hay())
        // El servidor se rehízo.
        s.desde.clear(); s.epoca = "e2"; s.filas = linkedMapOf("z|portada" to 1); l.refresh(); assertEquals(listOf(4L, 0L), s.desde); assertEquals(listOf("z|portada"), l.hay())
        s.filas.clear(); assertEquals(Trouble.NONE, l.refresh()); assertTrue(l.saved()!!.rows.isEmpty())
    }

    @Test fun loQueFalla_noBorraNada_yQuitadoSi() {
        val s = Falso(); val l = link(s, Disco()); l.connect(mio, "yo@x.example", "clave-larga"); val hay = l.hay(); val at = l.saved()!!.at; hora += 60_000
        for ((r, t) in listOf(Reply(540, "x") to Trouble.ASLEEP, Reply(402, "x") to Trouble.QUOTA, Reply(200, "<html>acepte</html>") to Trouble.SIGNAL, Reply(200, "{}") to Trouble.SIGNAL, Reply(503, "") to Trouble.SIGNAL, Reply(302, "") to Trouble.SIGNAL, Reply(429, "{}") to Trouble.SIGNAL, Reply(403, "{}") to Trouble.SIGNAL)) {
            s.falla = r; assertEquals("${r.status}", t, l.refresh()); assertEquals(hay, l.hay()); assertEquals(at, l.saved()!!.at) }
        s.falla = null; s.sinRed = true; assertEquals(Trouble.SIGNAL, l.refresh()); s.sinRed = false
        for (e in listOf("quitado", "nadie")) { s.estado = e; assertEquals(Trouble.GONE, l.refresh()); assertTrue(l.saved()!!.rows.isEmpty()) }
        s.estado = "bien"; assertEquals("se lo devuelven", Trouble.NONE, l.refresh()); assertEquals(hay, l.hay()); assertEquals(Trouble.NONE, l.saved()!!.trouble)
    }

    @Test fun elPase_seRenuevaUnaVezYSeGuardaAntesDeUsarlo() {
        val s = Falso(); val d = Disco(); link(s, d).connect(mio, "yo@x.example", "clave-larga")
        val l = link(s, d); s.antes = { r -> if ("resumenes" in r) assertTrue("guardado antes de usar", s.renovar in d.s!!) }; assertEquals("al abrir la app otra vez", Trouble.NONE, l.refresh())
        s.pedidos.clear(); s.pase = "vencido"; assertEquals(Trouble.NONE, l.refresh()); assertEquals(listOf("resumenes", "refresh_token", "resumenes"), s.pedidos.map { it.substringAfterLast("bd_").substringAfterLast("=") })
        hora += 3_600_000; s.pedidos.clear(); l.refresh(); assertTrue("refresh_token" in s.pedidos[0])
        // Ya no sirve: pide la contraseña, sin borrar lo bajado, y lo recuerda.
        s.pase = "x"; s.renovar = "x"; assertEquals(Trouble.PASSWORD, l.refresh()); assertEquals(2, l.saved()!!.rows.size); assertEquals(Trouble.PASSWORD, link(s, d).saved()!!.trouble)
        s.antes = {}; assertNotNull(l.again("mala-mala")); assertNull(l.again("clave-larga")); assertEquals(Trouble.NONE, l.saved()!!.trouble)
        // Le quitaron el acceso mientras faltaba la contraseña: al escribirla se entera y borra lo bajado. Con otro correo no se toca nada.
        s.pase = "x"; s.renovar = "x"; l.refresh(); s.estado = "quitado"; s.cuentas["otra@x.example"] = "clave-larga"
        assertNotNull(l.connect(mio, "otra@x.example", "clave-larga")); assertEquals(2, l.saved()!!.rows.size)
        assertNotNull(l.again("clave-larga")); assertTrue(l.saved()!!.rows.isEmpty()); assertEquals(Trouble.GONE, link(s, d).saved()!!.trouble)
    }

    @Test fun losRojosVistosMientrasBaja_noSePierden() {
        val s = Falso(); val l = link(s, Disco()); l.connect(mio, "yo@x.example", "clave-larga")
        s.pase = "vencido"; s.antes = { l.seen(setOf("a")) }; l.refresh(); assertEquals(setOf("a"), l.saved()!!.reds)
        assertTrue(OfficeLink.useless("Esa invitación ya venció: pide una nueva.")); assertFalse(OfficeLink.useless("Muchos intentos: espera unos minutos."))
    }

    @Test fun salirMientrasBaja_noDejaNada() {
        val s = Falso(); val d = Disco(); val l = link(s, d); l.connect(mio, "yo@x.example", "clave-larga"); l.seen(setOf("a")); assertEquals(setOf("a"), l.saved()!!.reds)
        val llego = CountDownLatch(1); val sigue = CountDownLatch(1); s.antes = { llego.countDown(); sigue.await() }
        val h = thread { l.refresh() }; llego.await(); l.leave(); assertNull(d.s); sigue.countDown(); h.join(); assertNull(l.saved()); assertNull(d.s)
        // Igual si se sale mientras se conecta.
        val llego2 = CountDownLatch(1); val sigue2 = CountDownLatch(1); s.antes = { if ("resumenes" in it) { llego2.countDown(); sigue2.await() } }; var dijo: String? = null
        val h2 = thread { dijo = l.connect(mio, "yo@x.example", "clave-larga") }; llego2.await(); l.leave(); sigue2.countDown(); h2.join(); assertNull(d.s); assertNotNull(dijo)
        assertEquals(Trouble.NONE, l.refresh()); assertNull(OfficeLink.Saved.read("dañado"))
    }

    /** Con el servidor simulado de BuildDesk (PostgreSQL y permisos de verdad): `BUILDLOG_SERVIDOR=http://127.0.0.1:9652`, recién prendido. */
    @Test fun servidorSimulado() {
        val u = System.getenv("BUILDLOG_SERVIDOR"); assumeTrue(u != null)
        fun sim(r: String) = java.net.URL("$u/sim/$r").readText()
        fun nuevo() = OfficeLink(Disco(), OfficeHttp, "BuildLog de prueba", { "11111111-2222-4333-8444-555555555555" })
        val clave = "clave-de-prueba-1"; val yo = OfficeInvite.read(JSONObject(sim("invitacion?mio=1&u=$u")).getString("invitacion"), true)
        fun ve(l: OfficeLink) = Gerencial.read(l.saved()!!.rows, Gerencial.today())
        val g = nuevo(); assertNull(g.connect(yo, "gerente@prueba.example", clave)); assertEquals(6, ve(g).size); assertTrue(ve(g).all { it.money })
        val r = nuevo(); assertNull(r.connect(yo, "residente@prueba.example", clave)); assertEquals(listOf(false), ve(r).map { it.money }); assertEquals(1, ve(r)[0].hidden)
        val t = nuevo(); assertNull(t.connect(yo, "sst@prueba.example", clave)); assertTrue(ve(t).isEmpty())
        assertNotNull(nuevo().connect(yo, "gerente@prueba.example", "otra-clave-9"))
        val n = OfficeInvite.read(JSONObject(sim("invitacion?u=$u")).getString("invitacion"), true)
        assertTrue("no tiene invitación" in nuevo().connect(n, "nadie@prueba.example", clave)!!); val a = nuevo(); assertNull(a.connect(n, "nueva@prueba.example", clave)); assertEquals(6, ve(a).size); assertNull(nuevo().connect(n, "nueva@prueba.example", clave))
        assertEquals(Trouble.NONE, g.refresh()); assertEquals(6, ve(g).size)
        try {
            for ((f, x) in mapOf("pausa" to Trouble.ASLEEP, "cupo" to Trouble.QUOTA, "basura" to Trouble.SIGNAL, "caido" to Trouble.SIGNAL, "lento" to Trouble.SIGNAL)) { sim("falla?que=$f"); assertEquals(f, x, g.refresh()); assertEquals(6, ve(g).size) }
        } finally { sim("falla?que=ninguna") }
        sim("quitar?persona=p-gerente"); assertEquals(Trouble.GONE, g.refresh()); assertTrue(g.saved()!!.rows.isEmpty())
    }
}
