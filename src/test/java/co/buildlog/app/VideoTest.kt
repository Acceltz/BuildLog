package co.buildlog.app

import co.buildlog.app.photos.DcimNames
import co.buildlog.app.video.RecInfo
import co.buildlog.app.video.RecSample
import co.buildlog.app.video.VideoSaver
import org.junit.Assert.*
import org.junit.Test

/** Videos de la cámara (de SelloCam): datos de la grabación, la marca que avanza y los nombres en DCIM/BuildLog. */
class VideoTest {
    @Test fun los_datos_de_la_grabacion_van_y_vuelven() {
        val i = RecInfo(1_765_000_000_000, "Obra Cra 9", "Muro", "K0+100", "Nota", 12, 4.6, -74.1, 2600.0, 90.5, "Calle 1", 3.0)
        assertEquals(i, VideoSaver.fromJson(VideoSaver.toJson(i)))
        // Sin ubicación ni carpeta: se lee igual, en «Sin proyecto».
        val bare = VideoSaver.fromJson("""{"start":5,"folder":""}""")!!
        assertEquals(5L, bare.start); assertEquals(DcimNames.NO_PROJECT, bare.folder); assertNull(bare.lat)
        assertNull(VideoSaver.fromJson("no es json"))
    }

    @Test fun la_marca_usa_la_muestra_de_cada_momento() {
        val s = listOf(RecSample(1000, 4.0, -74.0), RecSample(2000, 4.1, -74.1, address = "Calle 2"), RecSample(3000))
        assertEquals(4.0, VideoSaver.at(s, 500)!!.lat!!, 0.0) // antes de la primera: la primera
        assertEquals(4.1, VideoSaver.at(s, 2500)!!.lat!!, 0.0)
        assertNull(VideoSaver.at(emptyList(), 1000))
        // Una muestra sin ubicación ni dirección deja las del comienzo; el consecutivo es el del video.
        val i = RecInfo(0, "Obra", "Muro", seq = 7, lat = 4.6, lon = -74.2, address = "Calle 1")
        val it = VideoSaver.item(i, s[2])
        assertEquals(4.6, it.lat!!, 0.0); assertEquals("Calle 1", it.address); assertEquals(7, it.seq); assertEquals("Muro", it.title)
        assertEquals("Calle 2", VideoSaver.item(i, s[1]).address)
    }

    @Test fun nombres_de_los_videos() {
        assertTrue(DcimNames.isVideo("BuildLog_20261213_150000_123.mp4"))
        assertTrue(DcimNames.isVideo("Obra (1).MP4"))
        assertFalse(DcimNames.isVideo("BuildLog_20261213_150000_123.jpg"))
        val utc = java.util.TimeZone.getTimeZone("UTC")
        assertEquals("BuildLog_19700101_000000_000.mp4", DcimNames.fileName(0L, "", ext = "mp4", tz = utc).replace(Regex("\\d{8}_\\d{6}_\\d{3}"), "19700101_000000_000"))
        assertEquals("Obra_0007.mp4", DcimNames.fileName(0L, "{proyecto}_{n}", "Obra", n = 7, ext = "mp4", tz = utc))
        assertEquals("rec_42.mp4", VideoSaver.file(java.io.File("x"), 42).name)
    }
}
