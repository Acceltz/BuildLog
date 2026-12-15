package co.buildlog.app

import co.buildlog.app.photos.ReportShots
import co.buildlog.app.photos.ShotE
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/**
 * «Fotos» con un informe elegido (pedido del 2026-12-13: «seleccionar y deseleccionar la foto para agregar o desagregar de un
 * informe»): qué fotos están en el informe, tocar para agregar o quitar sin duplicar, quitar sin borrar la foto de DCIM, «Deshacer»
 * que deja el elemento igual, preguntar antes de perder lo hecho en el informe, y el informe cambiado para la sincronización.
 */
class FotosInformeTest {
    /** Base de mentira con lo que usa [ReportShots]: elementos, fotos de DCIM y copias de las fotos del informe. */
    private class Mem : ReportShots.Store {
        val items = mutableListOf<ItemE>()
        val shots = mutableMapOf<Long, ShotE>()
        /** Archivos de DCIM/BuildLog (la foto limpia de cada fila): nada de aquí se toca. */
        val dcim = mutableSetOf<String>()
        /** Copias de las fotos dentro de la app (Img). */
        val copies = mutableSetOf<String>()
        var imports = 0
        private var next = 100L

        fun shot(s: ShotE): ShotE { shots[s.id] = s; dcim += s.uri; return s }
        fun put(i: ItemE): ItemE { items += i; if (i.photo.isNotEmpty()) copies += i.photo; return i }

        override suspend fun items(rid: Long) = items.filter { it.reportId == rid }.sortedBy { it.position }
        override suspend fun item(id: Long) = items.firstOrNull { it.id == id }
        override suspend fun shot(id: Long) = shots[id]
        // Como importShot: los datos de la foto y al final del informe (la regla del lugar la prueba FotoEnPlantillaTest).
        override suspend fun import(rid: Long, s: ShotE): Long? {
            imports++
            val id = next++
            put(ItemE(id = id, reportId = rid, position = (items(rid).maxOfOrNull { it.position } ?: -1) + 1, type = "photo", photo = "copia$id.jpg",
                title = s.title, station = s.station, note = s.note, lat = s.lat, lon = s.lon, seq = s.seq, shotId = s.id))
            return id
        }
        override suspend fun update(i: ItemE) { items[items.indexOfFirst { it.id == i.id }] = i }
        override suspend fun link(shotId: Long, itemId: Long) { shots[shotId]?.let { shots[shotId] = it.copy(itemId = itemId) } }
        override suspend fun delete(id: Long) { items.removeAll { it.id == id } }
        override suspend fun insert(i: ItemE) { require(items.none { it.id == i.id }); items += i }
        override suspend fun shiftFrom(rid: Long, from: Int) {
            items.replaceAll { if (it.reportId == rid && it.position >= from) it.copy(position = it.position + 1) else it }
        }
        override suspend fun deleteCopy(photo: String) { copies -= photo }
    }

    private fun shot(id: Long, itemId: Long = 0, title: String = "Muro", note: String = "", station: String = "") =
        ShotE(id = id, uri = "content://dcim/$id", folder = "Obra", name = "f$id.jpg", takenAt = id, itemId = itemId, title = title, note = note, station = station)
    private fun photo(id: Long, rid: Long, pos: Int, shotId: Long = 0, title: String = "Muro") =
        ItemE(id = id, reportId = rid, position = pos, type = "photo", photo = "copia$id.jpg", title = title, shotId = shotId)
    private val informe = ReportE(id = 1, groupId = 1, title = "Informe semanal", createdAt = 1)
    private fun huella(m: Mem) = runBlocking { Sync.fingerprint("Obra", informe, m.items(1), PdfSettings(), m.items.associateBy { it.id }) }

    // ---------- cuáles están ----------
    @Test fun cualesEstan_porLaFotoYLasDeAntesPorSuUltimoInforme() {
        val nueva = shot(1)                 // entró desde «Fotos» con la v13: el elemento sabe de qué foto salió
        val vieja = shot(2, itemId = 11)    // de antes de la v13: solo la foto sabe a qué elemento fue
        val enOtro = shot(3, itemId = 99)   // está en otro informe
        val suelta = shot(4)
        val ajena = shot(5, itemId = 13)    // su elemento ya es de otra foto (no cuenta)
        val items = listOf(photo(10, 1, 0, shotId = 1), photo(11, 1, 1), photo(12, 1, 2), photo(13, 1, 3, shotId = 4),
            ItemE(id = 14, reportId = 1, position = 4, type = "text", title = "Notas"))
        val got = ReportShots.inReport(listOf(nueva, vieja, enOtro, suelta, ajena), items)
        assertEquals(mapOf(1L to 10L, 2L to 11L, 4L to 13L), got.mapValues { it.value.id })
        assertNull(ReportShots.itemOf(enOtro, items))
        assertNull("un texto no es una foto", ReportShots.itemOf(shot(6, itemId = 14), items))
    }

    // ---------- agregar y quitar ----------
    /** «Editar texto › Fotos › Del proyecto» (0.23): un texto lleva hasta 4 fotos; las de otros textos no cuentan. */
    @Test fun unTextoLlevaHasta4Fotos() {
        fun ph(id: Long, parent: Long) = co.buildlog.app.ItemE(id = id, reportId = 1, position = id.toInt(), type = "photo", photo = "$id.jpg", parentId = parent)
        val tres = listOf(ph(1, 9), ph(2, 9), ph(3, 9), ph(4, 8))
        assertFalse(co.buildlog.app.photos.TextPhotos.full(tres, 9))
        assertTrue(co.buildlog.app.photos.TextPhotos.full(tres + ph(5, 9), 9))
        assertEquals(1, co.buildlog.app.photos.TextPhotos.count(tres, 8))
    }

    @Test fun agregarDosVeces_noDuplica() = runBlocking {
        val m = Mem(); val s = m.shot(shot(1))
        val a = ReportShots.add(m, 1, s)
        val b = ReportShots.add(m, 1, m.shots.getValue(1))
        assertEquals(a, b)
        assertEquals(1, m.imports)
        assertEquals(1, m.items(1).size)
        assertEquals("la foto apunta a su elemento («En: informe»)", a, m.shots.getValue(1).itemId)
        assertEquals(1L, m.items(1).single().shotId)
    }

    @Test fun agregar_unaFotoDeAntesQueYaEstaba_noDuplica() = runBlocking {
        // De antes de la v13: el elemento 11 no sabe de qué foto salió, pero la foto sí.
        val m = Mem(); m.put(photo(11, 1, 0)); val s = m.shot(shot(2, itemId = 11))
        assertEquals(11L, ReportShots.add(m, 1, s))
        assertEquals(0, m.imports)
    }

    @Test fun agregarAOtroInforme_siguePrimeroEnElPrimero() = runBlocking {
        // Estaba en el informe 1 desde antes de la v13 (solo por shots.itemId); al agregarla al 2, el 1 no la pierde.
        val m = Mem(); m.put(photo(11, 1, 0)); m.shot(shot(2, itemId = 11))
        val b = ReportShots.add(m, 2, m.shots.getValue(2))!!
        val s = m.shots.getValue(2)
        assertEquals(b, s.itemId)
        assertEquals(11L, ReportShots.itemOf(s, m.items(1))?.id)
        assertEquals(b, ReportShots.itemOf(s, m.items(2))?.id)
    }

    @Test fun quitarDosVeces_quitaUnaVez() = runBlocking {
        val m = Mem(); val s = m.shot(shot(1))
        m.put(ItemE(id = 5, reportId = 1, position = 0, type = "text", title = "Registro"))
        ReportShots.add(m, 1, s)
        assertNotNull(ReportShots.remove(m, 1, m.shots.getValue(1)))
        assertNull(ReportShots.remove(m, 1, m.shots.getValue(1)))
        assertEquals(listOf(5L), m.items(1).map { it.id })
    }

    @Test fun quitar_dejaLaFotoEnDcim_yLaCopiaHastaQueNoSePuedaDeshacer() = runBlocking {
        val m = Mem(); val s = m.shot(shot(1))
        val id = ReportShots.add(m, 1, s)!!
        val copia = m.item(id)!!.photo
        val u = ReportShots.remove(m, 1, m.shots.getValue(1))!!
        assertEquals(setOf("content://dcim/1"), m.dcim)
        assertTrue("la fila de la foto sigue (sale en «Fotos»)", 1L in m.shots)
        assertTrue("la copia del informe espera por «Deshacer»", copia in m.copies)
        ReportShots.forget(m, u)
        assertFalse(copia in m.copies)
        assertEquals(setOf("content://dcim/1"), m.dcim)
    }

    // ---------- deshacer ----------
    @Test fun deshacer_dejaElElementoIgual() = runBlocking {
        val m = Mem(); m.shot(shot(1))
        m.put(ItemE(id = 5, reportId = 1, position = 0, type = "text", title = "Registro", layout = "FOUR"))
        m.put(photo(6, 1, 1, shotId = 1, title = "Muro").copy(ann = """[{"t":"pen","c":1,"p":[0.1,0.2]}]""", note = "Fisura", status = Finding.OPEN))
        m.put(photo(7, 1, 2, title = "Otra"))
        m.put(photo(8, 2, 0, title = "Después").copy(beforeId = 6)) // su «después», en otro informe
        val antes = m.items.toList()
        val h0 = huella(m)
        val u = ReportShots.remove(m, 1, m.shots.getValue(1))!!
        assertNotEquals(h0, huella(m))
        assertTrue(ReportShots.undo(m, u))
        assertEquals(antes.sortedBy { it.id }, m.items.sortedBy { it.id })
        assertEquals("la huella vuelve: no se sube otra vez lo mismo", h0, huella(m))
        ReportShots.forget(m, u)
        assertTrue("ya volvió: su copia se queda", "copia6.jpg" in m.copies)
    }

    @Test fun deshacer_despuesDeAgregarOtraFoto_vuelveASuLugar() = runBlocking {
        val m = Mem(); m.shot(shot(1)); m.shot(shot(2))
        m.put(photo(6, 1, 0, shotId = 1)); m.put(photo(7, 1, 1))
        val u = ReportShots.remove(m, 1, m.shots.getValue(1))!!
        m.put(photo(9, 1, 0)) // mientras tanto llegó otra foto al lugar que quedó libre
        assertTrue(ReportShots.undo(m, u))
        assertEquals(listOf(6L, 9L, 7L), m.items(1).map { it.id })
        assertEquals(m.items(1).size, m.items(1).map { it.position }.toSet().size)
    }

    @Test fun deshacer_siYaSeVolvioAAgregar_noDuplica() = runBlocking {
        val m = Mem(); m.shot(shot(1))
        ReportShots.add(m, 1, m.shots.getValue(1))
        val u = ReportShots.remove(m, 1, m.shots.getValue(1))!!
        ReportShots.add(m, 1, m.shots.getValue(1)) // otro toque antes de «Deshacer»
        assertFalse(ReportShots.undo(m, u))
        assertFalse(ReportShots.undo(m, u))
        assertEquals(1, m.items(1).size)
    }

    // ---------- preguntar antes ----------
    @Test fun preguntarAntes_soloSiSePierdeAlgoHechoEnElInforme() {
        val s = shot(1, title = "Muro", note = "Fisura", station = "K0+100")
        val base = photo(6, 1, 0, shotId = 1, title = "Muro").copy(note = "Fisura", station = "K0+100", ann = "[]")
        fun loss(i: ItemE, others: List<ItemE> = emptyList(), r: ReportE = informe) = ReportShots.losses(i, s, listOf(i) + others, r)
        assertEquals(emptyList<String>(), loss(base))
        assertEquals(emptyList<String>(), loss(base.copy(ann = "", note = " Fisura ")))
        assertEquals(listOf("la descripción que escribiste en el informe"), loss(base.copy(title = "Muro norte")))
        assertEquals(listOf("la abscisa que escribiste en el informe"), loss(base.copy(station = "K0+120")))
        assertEquals(listOf("la nota que escribiste en el informe"), loss(base.copy(note = "Fisura de 2 mm")))
        assertEquals(listOf("los dibujos (anotaciones)"), loss(base.copy(ann = """[{"t":"pen","c":1,"p":[0.1,0.2]}]""")))
        assertEquals(listOf("el enlace antes/después"), loss(base.copy(beforeId = 3)))
        assertEquals(listOf("el enlace antes/después"), loss(base, listOf(photo(8, 2, 0).copy(beforeId = 6))))
        assertEquals(listOf("el estado de hallazgo"), loss(base.copy(status = Finding.OPEN)))
        assertEquals(listOf("la portada del informe"), loss(base, r = informe.copy(coverId = 6)))
        assertEquals(2, loss(base.copy(title = "Otro", ann = """[{"t":"pen","c":1,"p":[0.1,0.2]}]""")).size)
    }

    @Test fun tocar_queHace() {
        val s = shot(1)
        val items = listOf(photo(6, 1, 0, shotId = 1))
        assertEquals(ReportShots.Tap.Add, ReportShots.tap("f2.jpg", shot(2), informe, items))
        assertEquals(ReportShots.Tap.Add, ReportShots.tap("ajena.jpg", null, informe, items)) // foto de otra app aún sin fila
        assertEquals(ReportShots.Tap.Remove(items[0], emptyList()), ReportShots.tap("f1.jpg", s, informe, items))
        assertEquals(ReportShots.Tap.Video, ReportShots.tap("v.mp4", shot(3), informe, items))
        assertEquals(ReportShots.Tap.Closed, ReportShots.tap("f1.jpg", s, informe.copy(closedAt = 5), items))
    }

    // ---------- el informe queda cambiado ----------
    @Test fun agregarOQuitar_cambiaLaHuellaDelInforme() = runBlocking {
        val m = Mem(); m.shot(shot(1))
        m.put(ItemE(id = 5, reportId = 1, position = 0, type = "text", title = "Registro"))
        val h0 = huella(m)
        ReportShots.add(m, 1, m.shots.getValue(1))
        val h1 = huella(m)
        assertNotEquals("agregar: la sincronización sube el PDF nuevo", h0, h1)
        ReportShots.add(m, 1, m.shots.getValue(1))
        assertEquals("agregar otra vez no cambia nada", h1, huella(m))
        ReportShots.remove(m, 1, m.shots.getValue(1))
        assertNotEquals("quitar: también", h1, huella(m))
    }
}
