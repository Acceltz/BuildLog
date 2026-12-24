package co.buildlog.app.sketch

import co.buildlog.app.ItemE
import co.buildlog.app.sketch.dxfin.Fit
import co.buildlog.app.sketch.dxfin.How
import co.buildlog.app.sketch.dxfin.PlanBase
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Estados del plano (etapa 2): «Borrador» y «Emitido Rev N». Al emitir se congela la revisión N; si después se cambia el dibujo
 * nace el borrador de la N+1. El informe guarda «<id>#<rev>» ([PlanRef]) y sigue con su revisión hasta que el usuario la cambie.
 */
class PlanIssueTest {
    private val base = Sketch("k1", "Andén costado norte", "PROYECTO CRA 9", 1_765_000_000_000, 1_765_000_100_000, geo = true, epsg = 9377,
        els = listOf(El(1, Kind.WALK, listOf(P(4_879_500.0, 2_070_100.0), P(4_879_530.0, 2_070_100.0)), "Andén 1", w = 2.0)),
        plan = PlanInfo(number = "JP-003"))

    // ---------- referencia en el informe ----------
    @Test fun referenciaIdaYVuelta() {
        assertEquals(PlanRef("k1", 2), PlanRef.parse("k1#2"))
        assertEquals("k1#2", PlanRef("k1", 2).body)
        assertEquals(PlanRef("mzq81x0a3b", 12), PlanRef.parse(" mzq81x0a3b#12 "))
    }

    @Test fun referenciaRaraEsNula() {
        for (b in listOf("", "k1", "k1#", "#1", "k1#0", "k1#-1", "k1#x", "k1#1#2", "../k1#1", "k1.json#1", "k 1#1", "k1#12345"))
            assertNull(b, PlanRef.parse(b))
    }

    // ---------- huella del contenido ----------
    @Test fun huellaNoCambiaConLoQueNoSeVe() {
        val k = PlanIssue.key(base)
        assertEquals(k, PlanIssue.key(base.copy(updated = 9, created = 3, deletedAt = 5, photoId = 7, reportId = 8)))
        assertEquals(k, PlanIssue.key(base.copy(issued = Issued(1, "x", 2))))
        // Ida y vuelta por el archivo: la misma huella (si no, al abrir un plano emitido saldría como borrador).
        assertEquals(k, PlanIssue.key(SketchJson.read(SketchJson.write(base))))
    }

    /**
     * La opacidad y las capas visibles del plano de fondo no salen en el PDF, el DXF ni el LandXML: moverlas volvía borrador un
     * plano emitido y obligaba a emitir una Rev 2 idéntica (auditoría 2026-12-13, n.º 10). Quitar o cambiar el plano sí cuenta.
     */
    @Test fun huellaNoCambiaConLaOpacidadNiLasCapasDelFondo() {
        val fondo = co.buildlog.app.sketch.dxfin.PlanBase("abc123", "Planta.dxf", co.buildlog.app.sketch.dxfin.How.GUESS, 9377,
            co.buildlog.app.sketch.dxfin.Fit.ID, listOf(0.0, 0.0, 100.0, 100.0))
        val e = PlanIssue.issue(base.copy(base = fondo), Purpose.RECORD, "", "13/12/2026", 1)
        val moved = e.copy(base = fondo.copy(alpha = 0.3f, vis = mapOf("COTAS" to false, "EJES" to true)))
        assertEquals(PlanIssue.key(e), PlanIssue.key(moved))
        assertFalse(PlanIssue.isDraft(moved))
        assertEquals("Emitido · Rev 1", PlanIssue.label(moved))
        assertTrue(PlanIssue.isDraft(e.copy(base = null)))
        assertTrue(PlanIssue.isDraft(e.copy(base = fondo.copy(epsg = 3116))))
    }

    /** Pegar un plano a una referencia externa del fondo (0.24.0) no sale en el PDF, el DXF ni el LandXML: el plano sigue emitido. */
    @Test fun huellaNoCambiaConLosPlanosPegados() {
        val fondo = co.buildlog.app.sketch.dxfin.PlanBase("abc123", "Planta.dxf", co.buildlog.app.sketch.dxfin.How.GUESS, 9377,
            co.buildlog.app.sketch.dxfin.Fit.ID, listOf(0.0, 0.0, 100.0, 100.0))
        val e = PlanIssue.issue(base.copy(base = fondo), Purpose.RECORD, "", "13/12/2026", 1)
        val pegado = e.copy(base = fondo.copy(xrefs = mapOf("TOPO" to "x1")))
        assertEquals(PlanIssue.key(e), PlanIssue.key(pegado))
        assertEquals("Emitido · Rev 1", PlanIssue.label(pegado))
    }

    @Test fun huellaCambiaConElDibujoYLaMarquilla() {
        val k = PlanIssue.key(base)
        assertNotEquals(k, PlanIssue.key(base.copy(title = "Otro")))
        assertNotEquals(k, PlanIssue.key(base.copy(els = base.els.map { it.copy(w = 2.5) })))
        assertNotEquals(k, PlanIssue.key(base.copy(plan = base.plan.copy(contract = "123"))))
        assertNotEquals(k, PlanIssue.key(base.copy(epsg = 3116)))
        // Ocultar una capa cambia lo que sale en el PDF y el DXF (auditoría 2026-12-14); sin capas propias, la huella de siempre.
        assertNotEquals(k, PlanIssue.key(base.copy(layers = listOf(SkLayer("COTA", on = false)))))
        assertEquals(k, PlanIssue.key(base.copy(layers = emptyList())))
    }

    // ---------- estados ----------
    @Test fun nuevoEsBorrador() {
        assertTrue(PlanIssue.isDraft(base))
        assertEquals("Borrador", PlanIssue.label(base))
        assertNull(base.issued)
    }

    @Test fun emitirCongelaLaRev1() {
        val e = PlanIssue.issue(base, Purpose.EXECUTION, "", "13/12/2026", 1_765_600_000_000)
        assertFalse(PlanIssue.isDraft(e))
        assertEquals(Issued(1, PlanIssue.key(e), 1_765_600_000_000), e.issued)
        assertEquals(listOf(Rev(1, "13/12/2026", "Primera emisión")), e.plan.revs)
        assertEquals(Purpose.EXECUTION.key, e.plan.purpose)
        assertEquals(1_765_600_000_000, e.updated)
        assertEquals("Emitido · Rev 1", PlanIssue.label(e))
        assertEquals(1, e.issued?.rev)
    }

    @Test fun cambiarDespuesDeEmitirEsBorradorDeLaSiguiente() {
        val e = PlanIssue.issue(base, Purpose.RECORD, "", "13/12/2026", 1)
        val c = e.copy(els = e.els + El(2, Kind.POINT, listOf(P(4_879_510.0, 2_070_105.0)), "P1"))
        assertTrue(PlanIssue.isDraft(c))
        assertEquals("Borrador · Rev 2", PlanIssue.label(c))
        // La revisión emitida sigue siendo la 1 (es la que se puede meter en un informe).
        assertEquals(1, c.issued?.rev)
        // Deshacer el cambio: vuelve a ser la Rev 1 emitida.
        assertFalse(PlanIssue.isDraft(c.copy(els = e.els)))
        val e2 = PlanIssue.issue(c, Purpose.RECORD, " Se agrega el punto P1 ", "20/12/2026", 2)
        assertEquals(2, e2.issued!!.rev)
        assertEquals(listOf(Rev(1, "13/12/2026", "Primera emisión"), Rev(2, "20/12/2026", "Se agrega el punto P1")), e2.plan.revs)
        assertEquals("Emitido · Rev 2", PlanIssue.label(e2))
    }

    @Test fun revisionesHechasAManoAntesDeEmitir() {
        // Un esquema de antes con «Nueva revisión» a mano (Rev 1 y Rev 2 en la marquilla): la primera emisión confirma la Rev 2.
        val old = base.copy(plan = base.plan.copy(revs = listOf(Rev(1, "01/12/2026", "Primera emisión"), Rev(2, "05/12/2026", "Caja nueva"))))
        val e = PlanIssue.issue(old, Purpose.RECORD, "", "13/12/2026", 1)
        assertEquals(2, e.issued!!.rev)
        assertEquals(listOf(Rev(1, "01/12/2026", "Primera emisión"), Rev(2, "13/12/2026", "Caja nueva")), e.plan.revs)
    }

    @Test fun nuncaReusaUnNumeroYaCongelado() {
        // Si ya hay copias congeladas hasta la Rev 3 (p. ej. se deshizo una emisión), la siguiente es la 4.
        assertEquals(4, PlanIssue.nextRev(base, lastFrozen = 3))
        assertEquals(4, PlanIssue.issue(base, Purpose.RECORD, "", "13/12/2026", 1, lastFrozen = 3).issued!!.rev)
        assertEquals(1, PlanIssue.nextRev(base))
    }

    @Test fun elBorradorNoEsUnProposito() {
        val e = PlanIssue.issue(base.copy(plan = base.plan.copy(purpose = Purpose.DRAFT.key)), Purpose.DRAFT, "", "13/12/2026", 1)
        assertEquals(Purpose.RECORD.key, e.plan.purpose)
    }

    @Test fun hayRevisionMasNueva() {
        val e2 = PlanIssue.issue(PlanIssue.issue(base, Purpose.RECORD, "", "13/12/2026", 1).copy(title = "Andén"), Purpose.RECORD, "", "14/12/2026", 2)
        assertEquals(2, PlanIssue.newer(PlanRef("k1", 1), e2))
        assertNull(PlanIssue.newer(PlanRef("k1", 2), e2))
        assertNull(PlanIssue.newer(PlanRef("k1", 1), base))
        assertNull(PlanIssue.newer(PlanRef("k1", 1), null))
    }

    // ---------- en el archivo ----------
    @Test fun emitidoEnElJson() {
        val e = PlanIssue.issue(base, Purpose.RECORD, "", "13/12/2026", 1_765_600_000_000)
        val o = JSONObject(SketchJson.write(e))
        assertEquals(1, o.getJSONObject("issued").getInt("rev"))
        assertEquals(e, SketchJson.read(o.toString()))
        assertFalse(PlanIssue.isDraft(SketchJson.read(o.toString())))
        // Un borrador no escribe nada nuevo.
        assertFalse(JSONObject(SketchJson.write(base)).has("issued"))
    }

    /**
     * El rótulo tomaba autor, empresa, cargo y matrícula de Configuración cada vez que se dibujaba, también en la copia congelada:
     * la Rev 1 emitida con «Consorcio A» salía con «Consorcio B» después de cambiar la empresa (auditoría 2026-12-13, n.º 11).
     * Ahora se guardan al emitir y valen mientras el plano no sea borrador; un JSON de antes, sin ellos, usa los de hoy.
     */
    @Test fun emitidoGuardaQuienFirma() {
        val a = Signer("Ing. Ana Pérez", "Consorcio A", "Residente", "25202-12345")
        val b = Signer("Juan Gómez", "Consorcio B", "", "")
        val e = PlanIssue.issue(base, Purpose.RECORD, "", "13/12/2026", 1, by = a)
        assertEquals(a, e.issued!!.by)
        val back = SketchJson.read(SketchJson.write(e))
        assertEquals(e, back)
        assertEquals(a, PlanIssue.signer(back, today = b))
        // La copia congelada (Rev 1) sigue con «Consorcio A»; cambiado después de emitir, el borrador lleva lo de hoy.
        assertEquals(b, PlanIssue.signer(e.copy(title = "Otro"), today = b))
        assertEquals(b, PlanIssue.signer(base, today = b))
        // JSON de antes, sin quién firma: se lee y usa lo de hoy.
        val old = JSONObject(SketchJson.write(e)).also { o ->
            o.put("issued", JSONObject().put("rev", 1).put("key", e.issued!!.key).put("at", 1))
        }
        val oldS = SketchJson.read(old.toString())
        assertNull(oldS.issued!!.by)
        assertFalse(PlanIssue.isDraft(oldS))
        assertEquals(b, PlanIssue.signer(oldS, today = b))
        // Emitir sin quién firma (como antes) no escribe nada nuevo.
        assertFalse(JSONObject(SketchJson.write(PlanIssue.issue(base, Purpose.RECORD, "", "13/12/2026", 1))).getJSONObject("issued").has("author"))
    }

    @Test fun emitidoRaroEnElJsonSeIgnora() {
        val o = JSONObject(SketchJson.write(base))
        o.put("issued", JSONObject().put("rev", 0).put("key", "abc").put("at", 1))
        assertNull(SketchJson.read(o.toString()).issued)
        o.put("issued", "basura")
        assertNull(SketchJson.read(o.toString()).issued)
    }

    @Test fun unaCopiaEsOtroPlanoSinEmitir() {
        val e = PlanIssue.issue(base, Purpose.EXECUTION, "", "13/12/2026", 1)
        val d = PlanIssue.forCopy(e)
        assertNull(d.issued)
        assertEquals("", d.plan.number)
        assertEquals(emptyList<Rev>(), d.plan.revs)
        // Lo demás de la marquilla sigue (entidad, contrato, propósito…).
        assertEquals(Purpose.EXECUTION.key, d.plan.purpose)
        assertEquals(1, PlanIssue.nextRev(d))
    }

    // ---------- copias congeladas ----------
    @Test fun nombreDeLaCopiaCongelada() {
        assertEquals("k1.r2.rev", SketchStore.revName("k1", 2))
        assertEquals(2, SketchStore.revNumber("k1.r2.rev", "k1"))
        assertEquals(12, SketchStore.revNumber("k1.r12.rev", "k1"))
        for (n in listOf("k1.json", "k1.r2.rev.tmp", "k12.r2.rev", "k1.r0.rev", "k1.rx.rev", "k1.r.rev", "xk1.r2.rev"))
            assertNull(n, SketchStore.revNumber(n, "k1"))
        assertEquals("k1" to 3, SketchStore.revOf("k1.r3.rev"))
        assertNull(SketchStore.revOf("k1.json"))
        assertNull(SketchStore.revOf("k1.r3.rev.tmp"))
    }

    /** Qué copias congeladas se borran al borrar del todo: las que no están en ningún informe. */
    @Test fun alBorrarQuedanLasDeLosInformes() {
        val files = listOf("k1.json", "k1.r1.rev", "k1.r2.rev", "k2.r1.rev", "k3.json", "k3.r1.rev", "otro.txt")
        val used = setOf("k1#2", "k2#1", "basura")
        // Borrar k1: se va la r1; la r2 está en un informe.
        assertEquals(listOf("k1.r1.rev"), SketchStore.revsToDrop(files, setOf("k1"), used))
        // Limpieza: k2 ya no tiene esquema, pero su r1 está en un informe; k3 tiene esquema: no se toca.
        assertEquals(emptyList<String>(), SketchStore.revsToDrop(files, files.mapNotNull { SketchStore.revOf(it)?.first }.toSet() - setOf("k3", "k1"), used))
        assertEquals(listOf("k2.r1.rev"), SketchStore.revsToDrop(files, setOf("k2"), emptySet()))
    }

    // ---------- vínculos ----------
    @Test fun informesQueUsanElPlano() {
        val items = listOf(
            ItemE(id = 1, reportId = 10, position = 1, type = "sketch", body = "k1#1"),
            ItemE(id = 2, reportId = 11, position = 2, type = "sketch", body = "k1#2"),
            ItemE(id = 3, reportId = 11, position = 3, type = "sketch", body = "k2#1"),
            ItemE(id = 4, reportId = 12, position = 4, type = "text", body = "k1#1"),
        )
        assertEquals(listOf(1L, 2L), PlanIssue.usedIn(items, "k1").map { it.id })
        assertEquals(emptyList<ItemE>(), PlanIssue.usedIn(items, "k9"))
    }

    /** 0.33.1: Android escribe «-0» y lo lee «0»: un plano sin mapa se volvía borrador solo al volver a abrirlo. */
    @Test fun menosCero_noCambiaLaHuella() {
        fun s(z: Double) = base.copy(els = listOf(El(1, Kind.POINT, listOf(P(z, 2.0)), "P1", rot = z)), base = PlanBase("p1", "a.dxf", How.MANUAL, 0, Fit(P(z, z), P(z, 5.0), 1.0, z), listOf(z, z, 1.0, 1.0)))
        assertEquals(PlanIssue.key(s(0.0)), PlanIssue.key(s(-0.0))); assertEquals(SketchJson.write(s(0.0)), SketchJson.write(s(-0.0)))
    }

    /** 0.33.1: el PDF del plano salía con el color y el trazo de la capa, no con los propios. */
    @Test fun elPdf_llevaElColorYElTrazoDeCadaElemento() {
        val capa = Shapes.all(Sketch("a", "t", els = listOf(El(1, Kind.LINE, listOf(P(0.0, 0.0), P(9.0, 0.0)), "L")))).filterIsInstance<PLine>().first()
        val rojo = Shapes.all(Sketch("a", "t", els = listOf(El(1, Kind.LINE, listOf(P(0.0, 0.0), P(9.0, 0.0)), "L", color = 1, lt = Layers.HIDDEN)))).filterIsInstance<PLine>().first()
        assertEquals(capa.layer.argb.toInt(), PlanImage.color(capa)); assertEquals(Layers.argb(1).toInt(), PlanImage.color(rojo)); assertNotEquals(PlanImage.color(capa), PlanImage.color(rojo))
        assertEquals(0, PlanImage.dash(capa).size); for (t in Layers.LTYPES - Layers.CONTINUOUS) assertTrue(t, PlanImage.dash(rojo.copy(lt = t)).isNotEmpty())
    }
}
