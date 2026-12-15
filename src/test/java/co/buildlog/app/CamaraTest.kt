package co.buildlog.app

import co.buildlog.app.camera.*
import co.buildlog.app.photos.DcimNames
import co.buildlog.app.photos.PendingShots
import co.buildlog.app.photos.PhotoCrop
import co.buildlog.app.photos.ShotSaver
import org.junit.Assert.*
import org.junit.Test

/** Reglas de la cámara traída de SelloCam: lentes, UHD, recorte de los formatos y la cola de fotos. */
class CamaraTest {
    @Test fun etiquetas_de_los_lentes() {
        assertEquals("0.6", zoomLabel(0.6f))
        assertEquals("1x", zoomLabel(1f))
        assertEquals("2x", zoomLabel(2.02f))
        assertEquals("2.5x", zoomLabel(2.5f))
        assertEquals("50 MP", mpLabel(50.3f))
        assertEquals("12.5 MP", mpLabel(12.5f))
        assertEquals("12 MP", mpLabel(12f))
    }

    @Test fun uhd_solo_si_el_lente_da_bastante_mas() {
        // 12 MP normales y 50 MP en alta resolución: hay UHD por CameraX.
        val big = Lens("0", 1f, 1f, true, 12f, 50f, 4f / 3f)
        assertTrue(big.hasUhd); assertFalse(big.uhdDirect)
        // Igual que lo normal: no hay botón UHD.
        assertFalse(Lens("0", 1f, 1f, true, 12f, 12.5f, 4f / 3f).hasUhd)
        // Solo en el modo de máxima resolución del sensor (Android 12+): UHD por Camera2.
        val direct = Lens("0", 1f, 1f, true, 12f, 12f, 4f / 3f, directMp = 50f)
        assertTrue(direct.hasUhd); assertTrue(direct.uhdDirect)
        assertEquals(50f, direct.uhdBestMp, 0.01f)
    }

    @Test fun foto_uhd_derecha_en_cada_giro() {
        assertEquals(90, UhdCapture.uprightDegrees(90, 0))    // de pie
        assertEquals(0, UhdCapture.uprightDegrees(90, 1))     // acostado, arriba a la izquierda
        assertEquals(180, UhdCapture.uprightDegrees(90, 3))   // acostado, arriba a la derecha
        assertEquals(180, UhdCapture.uprightDegrees(270, 1))
    }

    @Test fun recorte_al_centro_de_cada_formato() {
        // 4:3 acostada a cuadrada: se quitan los lados.
        assertArrayEquals(intArrayOf(500, 0, 3500, 3000), PhotoCrop.rect(4000, 3000, 1f))
        // De pie a cuadrada: se quita arriba y abajo.
        assertArrayEquals(intArrayOf(0, 500, 3000, 3500), PhotoCrop.rect(3000, 4000, 1f))
        // 16:9 a pantalla completa de 20:9: más angosta, se quita arriba y abajo (acostada).
        val r = PhotoCrop.rect(1920, 1080, 20f / 9f)!!
        assertEquals(1920, r[2] - r[0]); assertEquals(864, r[3] - r[1]); assertEquals(108, r[1])
        // 4:3 a 16:10 (tableta): igual, se quita arriba y abajo.
        val t = PhotoCrop.rect(4000, 3000, 1.6f)!!
        assertEquals(4000, t[2] - t[0]); assertEquals(2500, t[3] - t[1])
        // Ya tiene esa forma: no se toca.
        assertNull(PhotoCrop.rect(4000, 3000, 4f / 3f))
        assertNull(PhotoCrop.rect(0, 0, 1f))
    }

    @Test fun la_cola_recuerda_el_recorte_y_el_minimapa() {
        val p = PendingShots.P(1, 2000, 0, 0, "Obra", listOf("Muro"), CamShot("Muro", seq = 7), crop = 1f, map = "/cache/camera/cap_1.map.png")
        assertEquals(p, PendingShots.fromJson(PendingShots.toJson(p)))
        // Una pendiente de antes, sin esos datos: sin recorte ni minimapa.
        val old = PendingShots.fromJson(PendingShots.toJson(PendingShots.P(1, 2000, 0, 0, "Obra", null, CamShot("Muro"))))
        assertEquals(0f, old.crop, 0f); assertNull(old.map)
    }

    /**
     * Auditoría 2026-12-13, n.º 3: si agregar la foto al informe fallaba (base llena), el error cortaba todo: la foto no llegaba
     * a DCIM/BuildLog y el temporal se borraba sin aviso. Ahora el error no corta, la foto va a DCIM (a «Sin proyecto» si no iba)
     * y se avisa; si tampoco llega a DCIM, el temporal queda para volver a intentarlo al abrir la app.
     */
    /**
     * Sin espacio, CameraX falla con ERROR_FILE_IO y «Failed to write to temp file»: la app lo mostraba en inglés (etapa 3).
     * Ahora cada error se dice en español; con poco espacio libre, que falta espacio. Los códigos son los de ImageCapture.
     */
    @Test fun errorDeLaFoto_enEspanol() {
        val full = PhotoError.text(PhotoError.FILE_IO, "Failed to write to temp file", free = 3L shl 20)
        assertTrue(full, full.contains("espacio") && !full.contains("Failed"))
        // Caben en los dos renglones del aviso de Android (≈ 78 letras en un teléfono de 1080 px).
        for (code in -1..5) for (free in listOf(1L shl 20, 2L shl 30)) assertTrue(PhotoError.text(code, null, free).length <= 78)
        val io = PhotoError.text(PhotoError.FILE_IO, "Failed to write to temp file", free = 2L shl 30)
        assertTrue(io, io.startsWith("No se pudo guardar la foto") && !io.contains("espacio") && !io.contains("Failed"))
        for (code in listOf(PhotoError.UNKNOWN, PhotoError.CAPTURE_FAILED, PhotoError.CAMERA_CLOSED, PhotoError.INVALID_CAMERA, 99)) {
            val t = PhotoError.text(code, "Camera is closed.", free = 2L shl 30)
            assertTrue(t, t.startsWith("No se pudo tomar la foto") && !t.contains("Camera is closed"))
        }
        assertEquals(1, androidx.camera.core.ImageCapture.ERROR_FILE_IO)
        assertEquals(PhotoError.CAMERA_CLOSED, androidx.camera.core.ImageCapture.ERROR_CAMERA_CLOSED)
        assertEquals(PhotoError.CAPTURE_FAILED, androidx.camera.core.ImageCapture.ERROR_CAPTURE_FAILED)
        assertEquals(PhotoError.INVALID_CAMERA, androidx.camera.core.ImageCapture.ERROR_INVALID_CAMERA)
    }

    @Test fun foto_queNoEntraAlInforme_vaADcimYAvisa() = kotlinx.coroutines.runBlocking {
        assertEquals(0L, ShotSaver.report { throw IllegalStateException("database or disk is full (code 13 SQLITE_FULL)") })
        assertEquals(0L, ShotSaver.report { throw OutOfMemoryError() })
        assertEquals(0L, ShotSaver.report { null }) // el informe ya no está
        assertEquals(7L, ShotSaver.report { 7L })
        assertEquals(0L, ShotSaver.report(null))
        try { ShotSaver.report { throw kotlinx.coroutines.CancellationException("x") }; fail("cancelar sigue cancelando") }
        catch (e: kotlinx.coroutines.CancellationException) { }
        // Adónde va en DCIM: la carpeta elegida; si no iba y no entró al informe, «Sin proyecto» (si el teléfono tiene DCIM/BuildLog).
        assertEquals("Obra", ShotSaver.dcimFolder("Obra", lost = true, dcim = true))
        assertEquals(DcimNames.NO_PROJECT, ShotSaver.dcimFolder(null, lost = true, dcim = true))
        assertNull(ShotSaver.dcimFolder(null, lost = false, dcim = true))
        assertNull(ShotSaver.dcimFolder(null, lost = true, dcim = false))
        // El aviso dice dónde quedó.
        val w = ShotSaver.warning(lost = true, folder = "Obra", inDcim = true)!!
        assertTrue(w, w.contains("informe") && w.contains("DCIM/BuildLog/Obra"))
        assertTrue(ShotSaver.warning(lost = true, folder = null, inDcim = false)!!.contains("se volverá a intentar"))
        assertTrue(ShotSaver.warning(lost = true, folder = "Obra", inDcim = false)!!.contains("se volverá a intentar"))
        assertEquals("No se pudo guardar la foto en DCIM/BuildLog (¿falta espacio?)", ShotSaver.warning(lost = false, folder = "Obra", inDcim = false))
        assertNull(ShotSaver.warning(lost = false, folder = "Obra", inDcim = true))
        assertNull(ShotSaver.warning(lost = false, folder = null, inDcim = false))
        // El temporal solo se borra si la foto quedó en algún lado.
        assertFalse(ShotSaver.canDelete(lost = true, inDcim = false))
        assertTrue(ShotSaver.canDelete(lost = true, inDcim = true))
        assertTrue(ShotSaver.canDelete(lost = false, inDcim = false))
        // Modo Foto (sin informe): si no llegó a DCIM no se borra, y el aviso dice que se vuelve a intentar.
        assertFalse(ShotSaver.canDelete(lost = false, inDcim = false, report = false))
        assertTrue(ShotSaver.canDelete(lost = false, inDcim = true, report = false))
        assertTrue(ShotSaver.warning(lost = false, folder = "Obra", inDcim = false, report = false)!!.contains("se volverá a intentar"))
    }

    /** Auditoría 2026-12-14 (hallazgo 20): sin «Consejos» no salen frases de ayuda; lo que cuenta las fotos, sí. */
    @Test fun ayuda_de_la_camara_solo_con_consejos() {
        assertNull(co.buildlog.app.camera.cameraInfo(true, 0, 0, "Obra", 0, 0, 0, false, false, tips = false))
        assertNull(co.buildlog.app.camera.cameraInfo(false, 5, 0, null, 0, 0, 0, false, false, tips = false))
        assertTrue(co.buildlog.app.camera.cameraInfo(false, 5, 0, null, 0, 0, 0, false, false, tips = true)!!.contains("volumen"))
        assertEquals("Fotos del texto: 2 de $MAX_TEXT_PHOTOS", co.buildlog.app.camera.cameraInfo(false, 5, 1, null, 9, 1, 0, false, false, tips = false))
        assertTrue(co.buildlog.app.camera.cameraInfo(true, 0, 3, "Obra", 0, 0, 0, false, false, tips = false)!!.startsWith("3 fotos guardadas"))
    }

    @Test fun la_marca_movida_no_se_sale_del_cuadro() {
        val st = Stamp.Style(d = MarkDesign.DEFAULT.copy(ox = 0.9f))
        assertSame(st, st.moved(0f, 0f))
        val m = st.moved(0.5f, -2f)
        assertEquals(1f, m.d.ox, 0f); assertEquals(-1f, m.d.oy, 0f)
        // Lo demás de la marca sigue igual.
        assertEquals(st.pos, m.pos); assertEquals(st.d.tpl, m.d.tpl)
    }

    /**
     * Solo en la pantalla de la cámara: la foto entera se muestra «apretada» en el espacio libre (entre la barra de arriba y la franja
     * de botones de abajo, o a la izquierda de la de un lado), así la marca nunca queda bajo un botón.
     */
    @Test fun la_marca_en_vivo_queda_en_el_espacio_libre() {
        // Foto de 2000 de alto, marca de 200, espacio libre de 300 a 1300.
        assertEquals(1100f, previewAt(1800f, 200f, 2000f, 300f, 1300f), 0.01f)   // abajo: justo encima de la franja (termina en 1300)
        assertEquals(300f, previewAt(0f, 200f, 2000f, 300f, 1300f), 0.01f)       // arriba: justo debajo de la barra
        assertEquals(700f, previewAt(900f, 200f, 2000f, 300f, 1300f), 0.01f)     // en el medio: en el medio del espacio libre
        assertEquals(300f, previewAt(500f, 1200f, 2000f, 300f, 1300f), 0.01f)    // más alta que el espacio libre: empieza arriba
        assertEquals(1800f, previewAt(1800f, 200f, 2000f, 900f, 800f), 0.01f)    // franjas aún sin medir: no se mueve
        assertEquals(500f, previewAt(500f, 200f, 2000f, 0f, 2000f), 0.01f)       // nada la tapa: donde está
        // Arrastrar: el dedo la mueve en el espacio libre; en la foto se mueve en proporción (sigue bajo el dedo).
        assertEquals(2.25f, previewScale(200f, 2000f, 300f, 1300f), 0.0001f)
        assertEquals(1f, previewScale(1200f, 2000f, 300f, 1300f), 0f)
        assertEquals(1f, previewScale(200f, 2000f, 0f, 2000f), 0f)
    }

    @Test fun la_marca_en_vivo_que_no_cabe_se_ve_mas_chica() {
        // Más ancha que el espacio libre (una franja de lado a lado, acostada): se achica para caber, nunca bajo los botones.
        assertEquals(0.75f, previewFit(2000f, 400f, 0f, 1500f, 0f, 1000f), 0.0001f)
        assertEquals(1f, previewFit(500f, 200f, 0f, 1500f, 0f, 1000f), 0f)          // cabe: tamaño real
        assertEquals(0.5f, previewFit(400f, 2000f, 0f, 1500f, 0f, 1000f), 0.0001f)   // más alta: por el alto
        assertEquals(1f, previewFit(400f, 200f, 0f, 1500f, 900f, 800f), 0f)          // franjas aún sin medir: igual
        // Achicada, se pone en proporción con lo que se ve: abajo del todo termina en el borde del espacio libre.
        assertEquals(0f, previewAt(0f, 2000f, 2000f, 0f, 1500f, 1500f), 0.01f)
        assertEquals(1200f, previewAt(1800f, 200f, 2000f, 300f, 1300f, 100f), 0.01f)
        assertEquals(2f, previewScale(200f, 2000f, 300f, 1300f, 100f), 0.0001f)
    }
}
