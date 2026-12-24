package co.buildlog.app

import co.buildlog.app.sketch.Dxf2013
import co.buildlog.app.sketch.El
import co.buildlog.app.sketch.Kind
import co.buildlog.app.sketch.LandXml
import co.buildlog.app.sketch.Marquilla
import co.buildlog.app.sketch.P
import co.buildlog.app.sketch.PlanInfo
import co.buildlog.app.sketch.PlanRef
import co.buildlog.app.sketch.Sketch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.UUID

/**
 * La carpeta que dejarían en Dropbox dos ingenieros inventados, para probar BuildDesk sin pedirle informes a nadie (2026-12-23). Fichas, rutas,
 * historias, DXF y LandXML salen del código de la app; los PDF son de mentira (PdfBox no corre en el PC). Queda en `build/tmp/dropbox-simulado`
 * o donde diga `BUILDLOG_SIMULADO`. Al final se lee como la oficina y se comprueba lo que dice el LEEME.
 */
class FichasSimuladasTest {
    private val zona = ZoneId.of("America/Bogota")
    private fun a(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, d, h, m).atZone(zona).toInstant().toEpochMilli()

    /** Dropbox en modo «agregar»: nunca pisa; si el nombre ya está, le pone « (1)». */
    private class Nube(val raiz: File) {
        fun sube(ruta: String, b: ByteArray): File {
            var f = File(raiz, ruta.removePrefix("/")); var n = 0
            while (f.exists()) { n++; f = File(f.parentFile, File(ruta).nameWithoutExtension + " ($n)." + File(ruta).extension) }
            f.parentFile!!.mkdirs(); f.writeBytes(b); return f
        }
    }

    private class Proyecto(val nombre: String, val carpeta: String, val info: ProjectInfo)
    private val roble = Proyecto("Vía El Roble", "VIA EL ROBLE", ProjectInfo(entity = "Alcaldía de Los Almendros", contract = "OB-101", contractor = "Consorcio El Roble", supervisor = "Interventoría de Prueba", town = "Los Almendros", code = "ROB", component = "OBRA", from = "K0+000", to = "K1+200"))
    private val loma = Proyecto("Puente La Loma", "PUENTE LA LOMA", ProjectInfo(contract = "OB-102", town = "Los Almendros"))
    private val sauces = Proyecto("Parque Los Sauces", "PARQUE LOS SAUCES", ProjectInfo())

    /** El teléfono de un ingeniero: sus números empiezan en 1, como en todos. */
    private inner class Telefono(val quien: String, val rol: String, val nube: Nube) {
        private var ni = 0L; private var nr = 0L
        val items = LinkedHashMap<Long, ItemE>(); private val carpetas = HashMap<Long, String>(); val planos = HashMap<PlanRef, Sketch>()
        private fun clave(r: Long) = UUID.nameUUIDFromBytes("$quien $r".toByteArray()).toString()
        fun informe(titulo: String, t: Long, tags: String = "OBRA") = ReportE(id = ++nr, groupId = 1, title = titulo, createdAt = t, tags = tags)
        fun pon(i: ItemE, t: Long = i.createdAt): ItemE = FindingTrail.next(null, i.copy(id = ++ni, position = items.size), quien, t).also { items[it.id] = it }
        fun texto(r: ReportE, titulo: String, cuerpo: String, t: Long, estado: String = "", tipo: String = "", abscisa: String = "") =
            pon(ItemE(reportId = r.id, position = 0, type = "text", title = titulo, body = cuerpo, createdAt = t, status = estado, kind = tipo, station = abscisa))
        fun foto(r: ReportE, titulo: String, nota: String, t: Long, estado: String = "", tipo: String = "", abscisa: String = "", lat: Double? = 4.6512, lon: Double? = -74.0634) =
            pon(ItemE(reportId = r.id, position = 0, type = "photo", title = titulo, note = nota, photo = "f$ni.jpg", createdAt = t, status = estado, kind = tipo, station = abscisa, lat = lat, lon = lon))
        fun tabla(r: ReportE, titulo: String, t: Long, cols: List<String>, vararg filas: List<String>) = pon(ItemE(reportId = r.id, position = 0, type = "table", title = titulo, body = TableData(cols, filas.toList()).json(), createdAt = t))
        /** «Después»: como en la app, una foto que nace con el título, el tipo y el estado del de antes; luego se le cambia el estado. */
        fun sigue(r: ReportE, antes: ItemE, nota: String, t: Long, estado: String): ItemE {
            val x = items.getValue(antes.id)
            return cambia(foto(r, x.title, nota, t, x.status, x.kind, x.station).let { it.copy(beforeId = x.id).also { n -> items[n.id] = n } }, t + 60_000) { it.copy(status = estado) }
        }
        fun cambia(i: ItemE, t: Long, f: (ItemE) -> ItemE): ItemE { val v = items.getValue(i.id); return FindingTrail.next(v, f(v), quien, t).also { items[i.id] = it } }

        /** Sube [r] como la sincronización: la ficha y después el PDF. [vieja]: como la 0.25.2, sin los campos nuevos. */
        fun sube(r: ReportE, p: Proyecto, t: Long, vieja: Boolean = false, alDia: Boolean = true, ficha: Boolean = true, pdf: Boolean = true) {
            val carpeta = TeamRules.reportFolder(p.carpeta, quien, carpetas[r.id], r.id in carpetas); carpetas[r.id] = carpeta
            val ruta = TeamRules.reportPath(carpeta, r.title, SELLO.format(java.time.Instant.ofEpochMilli(t)))
            val json = ReportJson.build(r, items.values.toList(), pdf = ruta.substringAfterLast('/'), project = p.nombre, folder = p.carpeta, info = p.info, author = quien, role = rol,
                appVersion = if (vieja) "0.25.2" else "0.32.0", appCode = if (vieja) 36 else 45, now = t, zone = zona, pdfMatches = alDia, key = clave(r.id),
                before = { id -> items[id]?.let { ReportJson.Before(clave(it.reportId), it.reportId) } },
                plan = { ref -> planos[ref]?.let { ReportJson.Plan(it.plan.number, it.title, TeamRules.planName(it.plan.number, it.title, ref.rev) + ".pdf") } })
            if (ficha) nube.sube(TeamRules.jsonPath(ruta), (if (vieja) deAntes(json) else json).toByteArray())
            if (pdf) nube.sube(ruta, pdf(r.title, "$quien - ${p.nombre}", "PDF DE MENTIRA para probar BuildDesk"))
        }
    }
    private val SELLO = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm").withZone(zona)

    /** La ficha sin lo que agregó la 0.32.0: igual a la de la 0.25.2. */
    private fun deAntes(json: String): String = JSONObject(json).apply {
        for (k in listOf("textos", "tablas", "planos", "proyectoDatos")) remove(k)
        getJSONObject("informe").apply { remove("clave"); remove("cerrado") }
        getJSONArray("hallazgos").let { h -> for (i in 0 until h.length()) h.getJSONObject(i).apply { remove("antes"); remove("historial") } }
    }.toString(2)

    /** Un PDF de una página, válido, solo para que «Abrir el PDF» abra algo. */
    private fun pdf(vararg lineas: String): ByteArray {
        fun esc(s: String) = s.filter { it.code < 256 }.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
        val hoja = "BT /F1 16 Tf 60 760 Td 24 TL " + lineas.joinToString(" ") { "(${esc(it)}) Tj T*" } + " ET"
        val o = listOf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>", "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
            "<< /Length ${hoja.length} >>\nstream\n$hoja\nendstream", "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        val s = StringBuilder("%PDF-1.4\n"); val en = o.mapIndexed { i, x -> s.length.also { s.append("${i + 1} 0 obj\n$x\nendobj\n") } }; val x = s.length
        s.append("xref\n0 ${o.size + 1}\n0000000000 65535 f \n"); en.forEach { s.append("%010d 00000 n \n".format(it)) }
        return s.append("trailer\n<< /Size ${o.size + 1} /Root 1 0 R >>\nstartxref\n$x\n%%EOF\n").toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun armar(raiz: File) {
        val nube = Nube(raiz); val ana = Telefono("Ana Prueba", "Residente de obra", nube); val luis = Telefono("Luis Ensayo", "Residente SST", nube)
        val open = Finding.OPEN; val going = Finding.PROGRESS; val closed = Finding.CLOSED
        // --- Ana, Vía El Roble: un hallazgo por foto y otro por texto que pasan por tres informes, y uno que se queda abierto ---
        val a1 = ana.informe("Informe diario 1", a(9, 7))
        val zanja = ana.foto(a1, "Zanja sin señalizar", "Falta cinta y barricada", a(9, 8, 10), open, "SST|Excavación sin protección", "K0+420")
        val concreto = ana.texto(a1, "Concreto con hormigueo", "Muro del costado sur, cara interna", a(9, 9), open, "OBRA|Acabado deficiente", "K0+310")
        ana.tabla(a1, "Personal en obra", a(9, 9, 30), listOf("Recurso", "Cantidad", "Observación"), listOf("Ingenieros", "1", ""), listOf("Oficiales", "4", ""), listOf("Ayudantes", "9", "2 llegaron tarde"))
        ana.texto(a1, "Actividades", "Excavación entre K0+400 y K0+450.\nRelleno en el costado norte.", a(9, 10)); ana.sube(a1, roble, a(9, 17, 5))
        val a2 = ana.informe("Informe diario 2", a(12, 7))
        val zanja2 = ana.sigue(a2, zanja, "Ya hay cinta, falta la barricada", a(12, 8), going); val concreto2 = ana.sigue(a2, concreto, "Se está picando", a(12, 9), going); ana.sube(a2, roble, a(12, 17, 10))
        val a3 = ana.informe("Informe diario 3", a(16, 7)).copy(closedAt = a(16, 16))
        ana.sigue(a3, zanja2, "Señalización completa", a(16, 8), closed); ana.sigue(a3, concreto2, "Resanado y curado", a(16, 9), closed)
        ana.foto(a3, "Material sobre el andén", "Arena sin cubrir", a(16, 10), open, "AMBIENTAL|Material sin cubrir", "K0+150 costado derecho"); ana.sube(a3, roble, a(16, 17))
        // El mismo informe tres veces, con cambios; al final, cerrado.
        val a4 = ana.informe("Informe semanal 50", a(15, 7)); val baranda = ana.texto(a4, "Baranda suelta", "Tramo 2", a(15, 8), open); ana.sube(a4, roble, a(15, 17))
        ana.cambia(baranda, a(16, 11)) { it.copy(status = going, body = "Tramo 2: ya llegaron los pernos") }
        ana.tabla(a4, "Cantidades de la semana", a(16, 11, 30), listOf("Ítem", "Unidad", "Cantidad", "Ubicación"), listOf("Excavación mecánica", "m3", "120,5", "K0+400 a K0+450"), listOf("Relleno seleccionado", "m3", "80", "K0+400")); ana.sube(a4, roble, a(16, 18))
        ana.cambia(baranda, a(18, 9)) { it.copy(status = closed) }; ana.sube(a4.copy(title = "Informe semanal 50 - final", closedAt = a(18, 10)), roble, a(18, 17))
        // Se marcó por error: se le quita la marca y se vuelve a subir.
        val a5 = ana.informe("Visita del 17", a(17, 7)); val anden = ana.foto(a5, "Andén roto", "Es de otra obra", a(17, 8), open); ana.sube(a5, roble, a(17, 12)); ana.cambia(anden, a(17, 14)) { it.copy(status = "", kind = "") }; ana.sube(a5, roble, a(17, 17))
        // Quedó en el proyecto que no era y se pasó.
        val a6 = ana.informe("Visita a la quebrada", a(18, 7), "AMBIENTAL"); ana.foto(a6, "Residuos junto a la quebrada", "Tres bolsas", a(18, 8), open, "AMBIENTAL|Residuos sólidos mal dispuestos"); ana.sube(a6, roble, a(18, 12)); ana.sube(a6, loma, a(19, 12))
        // Un seguimiento cuyo «antes» se borró del teléfono.
        val a7 = ana.informe("Informe del puente 1", a(19, 7)); val borrada = ana.foto(a7, "Aceite en la vía", "", a(19, 8), open); ana.sigue(a7, borrada, "Sigue igual", a(19, 9), open); ana.items.remove(borrada.id); ana.sube(a7, loma, a(19, 17))

        // --- Luis: los mismos números de informe y de hallazgo que Ana, y hasta el mismo título ---
        val l1 = luis.informe("Informe diario 1", a(9, 7), "SST"); luis.foto(l1, "Trabajador sin casco", "Frente 2", a(9, 8), open, "SST|Sin elementos de protección", "K0+800"); luis.sube(l1, roble, a(9, 17, 5))
        // Ficha de la 0.25.2 y el mismo informe, cambiado, con la 0.32.0. Y uno viejo que no volvió a subir.
        val l2 = luis.informe("Inspección de noviembre", a(1, 7), "SST"); val cable = luis.texto(l2, "Cable pelado", "Caseta", a(1, 8), open, "SST|Riesgo eléctrico"); luis.sube(l2, sauces, a(1, 17), vieja = true)
        luis.cambia(cable, a(20, 9)) { it.copy(status = closed) }; luis.sube(l2, sauces, a(20, 17))
        val l3 = luis.informe("Informe de octubre", a(2, 7), "SST"); luis.foto(l3, "Escalera sin amarrar", "", a(2, 8), open); luis.sube(l3, sauces, a(2, 17), vieja = true)
        // Tablas, lista de chequeo, textos raros y un plano emitido.
        val l4 = luis.informe("Inspección SST del 20", a(20, 7), "SST")
        luis.tabla(l4, "Elementos de protección personal (EPP)", a(20, 8), listOf("Elemento", "Cumple", "Observación"), listOf("Casco", "Sí", ""), listOf("Guantes", "N/A", ""), listOf("Extintor", "No", "Vencido desde octubre"))
        luis.texto(l4, "Extintor", "Vencido desde octubre", a(20, 8, 5), open, "SST|Emergencias")
        luis.texto(l4, "Texto \"raro\" <b>con</b> 'comillas' & emojis 🚧👷‍♂️", "Línea 1\n\tcon tabulación \\ barra\n<script>alert(1)</script>\n=1+1;\"a\";b\nñ Á ü € “” —", a(20, 9))
        luis.texto(l4, "Texto largo", (1..60).joinToString("\n") { "$it. Se revisó el frente $it con el maestro y se dejó anotado lo que falta para la próxima visita." }, a(20, 9, 30))
        luis.tabla(l4, "Cantidades", a(20, 10), listOf("Ítem", "Unidad", "Cantidad"), listOf("Señales <SR-01>", "un", "12"), listOf("Cinta \"peligro\"", "m", "1.250,75"))
        val eje = Sketch("plano1", "Planta de senderos", "Parque Los Sauces", 0, a(20, 10), geo = true, epsg = 9377, plan = PlanInfo(number = "LS-001", entity = "Entidad de Prueba"),
            els = listOf(El(1, Kind.AXIS, listOf(P(4_880_100.0, 2_070_100.0), P(4_880_160.0, 2_070_130.0)), "Sendero 1"), El(2, Kind.POINT, listOf(P(4_880_120.0, 2_070_112.0)), "BM-1", lv = 2560.0)))
        luis.planos[PlanRef("plano1", 1)] = eje; luis.pon(ItemE(reportId = l4.id, position = 0, type = "sketch", title = "Planta de senderos", body = PlanRef("plano1", 1).body, createdAt = a(20, 11)))
        val np = TeamRules.folder(sauces.carpeta, TeamRules.PLANS, luis.quien) + "/" + TeamRules.planName("LS-001", eje.title, 1)
        nube.sube("$np.pdf", pdf("Planta de senderos - Rev 1", "PLANO DE MENTIRA para probar BuildDesk")); nube.sube("$np.dxf", Dxf2013.bytes(Marquilla.withSheet(eje, Marquilla.sheet(eje, "Luis Ensayo", "20/12/2026")), Dxf2013.Geo(eje.crs)))
        nube.sube("$np.xml", LandXml.write(eje, Date(a(20, 11)), "BuildLog 0.32.0").toByteArray()); luis.sube(l4, sauces, a(20, 17))
        // Los que llegaron a medias o repetidos.
        val l5 = luis.informe("Se cortó la subida", a(21, 7)); luis.texto(l5, "Hallazgo sin PDF", "", a(21, 8), open); luis.sube(l5, sauces, a(21, 17), pdf = false)
        val l6 = luis.informe("Informe repetido", a(21, 9)); luis.texto(l6, "Actividades", "Siembra", a(21, 9)); luis.sube(l6, sauces, a(21, 18)); luis.sube(l6, sauces, a(21, 18) + 20_000)
        val l7 = luis.informe("Exportado otro día", a(22, 7)); luis.foto(l7, "Bordillo sin junta", "", a(22, 8), open).let { luis.cambia(it, a(22, 9)) { x -> x.copy(status = going) } }; luis.sube(l7, sauces, a(22, 17), alDia = false)
        nube.sube(TeamRules.uploadPath(roble.carpeta, luis.quien, "Informe de antes", "2026-10-05 1700"), pdf("Informe de antes", "PDF DE MENTIRA, de cuando no había ficha"))
    }

    // ---------- leerla como la oficina ----------

    private class Informe(val carpeta: String, val o: JSONObject) { val id = o.getJSONObject("informe").getLong("id"); val autor = o.getString("autor"); val clave = o.getJSONObject("informe").optString("clave"); val titulo = o.getJSONObject("informe").getString("titulo") }
    private fun JSONArray.lista() = (0 until length()).map { getJSONObject(it) }

    /** El vigente de cada informe: el `generado` más nuevo por clave (los viejos se unen por carpeta, autor y número); sin su PDF no cuenta. */
    private fun leer(raiz: File): List<Informe> {
        val todos = raiz.walk().filter { it.extension == "json" && File(it.path.removeSuffix(".json") + ".pdf").exists() }.map { Informe(it.relativeTo(raiz).path.replace('\\', '/').substringBefore('/'), JSONObject(it.readText())) }.toList()
        val claves = todos.filter { it.clave.isNotEmpty() }.associate { Triple(it.carpeta, it.autor, it.id) to it.clave }
        return todos.groupBy { it.clave.ifEmpty { claves[Triple(it.carpeta, it.autor, it.id)] ?: "${it.carpeta}/${it.autor}/${it.id}" } }.values.map { l -> l.maxBy { it.o.getString("generado") } }
    }

    /** El estado de hoy de cada hallazgo: el último de su cadena. */
    private fun hallazgos(l: List<Informe>): Map<String, List<Pair<String, String>>> {
        val seguidos = l.flatMap { i -> i.o.getJSONArray("hallazgos").lista().mapNotNull { h -> h.optJSONObject("antes")?.let { it.getString("clave") to it.getLong("hallazgo") } } }.toSet()
        return l.groupBy({ it.carpeta }) { i -> i.o.getJSONArray("hallazgos").lista().filter { (i.clave to it.getLong("id")) !in seguidos }.map { it.getString("texto").substringBefore('\n') to it.getString("estado") } }.mapValues { it.value.flatten().sortedBy { x -> x.first } }
    }

    @Test fun carpetaSimulada() {
        val raiz = File(System.getenv("BUILDLOG_SIMULADO") ?: "build/tmp/dropbox-simulado")
        for (p in listOf(roble, loma, sauces)) File(raiz, p.carpeta).deleteRecursively() // solo lo que hizo esta misma prueba
        armar(raiz)
        val l = leer(raiz)
        assertEquals(mapOf("VIA EL ROBLE" to 6, "PUENTE LA LOMA" to 2, "PARQUE LOS SAUCES" to 5), l.groupingBy { it.carpeta }.eachCount())
        assertEquals(mapOf(
            "VIA EL ROBLE" to listOf("Baranda suelta" to "CERRADO", "Concreto con hormigueo" to "CERRADO", "Material sobre el andén" to "ABIERTO", "Trabajador sin casco" to "ABIERTO", "Zanja sin señalizar" to "CERRADO"),
            "PUENTE LA LOMA" to listOf("Aceite en la vía" to "ABIERTO", "Residuos junto a la quebrada" to "ABIERTO"),
            "PARQUE LOS SAUCES" to listOf("Bordillo sin junta" to "EN_PROCESO", "Cable pelado" to "CERRADO", "Escalera sin amarrar" to "ABIERTO", "Extintor" to "ABIERTO")), hallazgos(l))
        // Los dos teléfonos repiten números: informe 1 y hallazgo 1 son de los dos.
        assertEquals(setOf("Ana Prueba", "Luis Ensayo"), l.filter { it.id == 1L && it.titulo == "Informe diario 1" }.map { it.autor }.toSet())
        assertEquals(2, l.filter { it.id == 1L }.count { i -> i.o.getJSONArray("hallazgos").lista().any { it.getLong("id") == 1L } })
        val zanja = l.single { it.titulo == "Informe diario 3" }.o.getJSONArray("hallazgos").getJSONObject(0)
        assertEquals(listOf("EN_PROCESO", "CERRADO"), zanja.getJSONArray("historial").lista().map { it.getString("estado") }); assertEquals(2L, zanja.getJSONObject("antes").getLong("informe"))
        assertTrue(l.single { it.titulo == "Informe del puente 1" }.o.getJSONArray("hallazgos").getJSONObject(0).isNull("antes"))
        assertEquals("Informe semanal 50 - final", l.single { it.autor == "Ana Prueba" && it.id == 4L }.titulo)
        val archivos = raiz.walk().filter { it.isFile && it.name != "LEEME.md" }.map { it.name }.toList()
        assertEquals("fichas", 20, archivos.count { it.endsWith(".json") }); assertEquals(21, archivos.count { it.endsWith(".pdf") }); assertEquals(2, archivos.count { "(1)" in it })
        val raro = l.single { it.titulo == "Inspección SST del 20" }.o
        assertEquals("LS-001 - Planta de senderos - Rev 1.pdf", raro.getJSONArray("planos").getJSONObject(0).getString("archivo").also { assertTrue(it in archivos) }); assertEquals(listOf("chequeo", "tabla"), raro.getJSONArray("tablas").lista().map { it.getString("tipo") })
        println(raiz.walk().filter { it.isFile }.map { it.relativeTo(raiz).path }.sorted().joinToString("\n"))
    }
}
