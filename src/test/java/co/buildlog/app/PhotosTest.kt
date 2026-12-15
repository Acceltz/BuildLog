package co.buildlog.app

import co.buildlog.app.photos.*
import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Modo Foto (2.7): nombres en DCIM/BuildLog, proyectos que salen de las subcarpetas, unir archivos con sus datos y EXIF. */
class PhotosTest {
    @Test fun carpetaDelProyecto_nombreValido() {
        assertEquals("Obra Cra 9Calle 45", DcimNames.folder("  Obra: Cra 9/Calle 45 "))
        assertEquals("Sin proyecto", DcimNames.folder(""))
        assertEquals("Sin proyecto", DcimNames.folder(" ... "))
        assertEquals("DCIM/BuildLog/Obra Cra 9/", DcimNames.path("Obra Cra 9"))
    }

    @Test fun proyectoDeUnaRuta_laPrimeraSubcarpeta() {
        assertEquals("Obra Cra 9", DcimNames.folderOf("DCIM/BuildLog/Obra Cra 9/"))
        assertEquals("Obra", DcimNames.folderOf("DCIM/BuildLog/Obra/fachada/"))
        assertEquals("X", DcimNames.folderOf("dcim/buildlog/X/"))
        // Sueltas en DCIM/BuildLog: «Sin proyecto». Fuera de DCIM/BuildLog: no son de la app.
        assertEquals("Sin proyecto", DcimNames.folderOf("DCIM/BuildLog/"))
        assertNull(DcimNames.folderOf("DCIM/Camera/"))
        assertNull(DcimNames.folderOf("Pictures/BuildLog/"))
    }

    @Test fun nombresDeArchivo_limpiaYConMarca() {
        val t = Calendar.getInstance().apply { set(2026, 11, 12, 8, 30, 15); set(Calendar.MILLISECOND, 123) }.timeInMillis
        assertEquals("BuildLog_20261212_083015_123.jpg", DcimNames.fileName(t))
        val m = DcimNames.markedName("BuildLog_20261212_083015_123.jpg")
        assertEquals("BuildLog_20261212_083015_123-marca.jpg", m)
        assertTrue(DcimNames.isMarked(m))
        assertTrue(DcimNames.isMarked("foto-MARCA.JPG"))
        assertFalse(DcimNames.isMarked("BuildLog_20261212_083015_123.jpg"))
        assertFalse(DcimNames.isMarked("marca.jpg"))
        assertEquals("BuildLog_20261212_083015_123.jpg", DcimNames.cleanName(m))
    }

    @Test fun mismoProyecto_sinTildesNiMayusculas() {
        assertEquals(DcimNames.key("Obra Cra 9"), DcimNames.key(" obra  CRA 9 "))
        assertEquals(DcimNames.key("Contención"), DcimNames.key("contencion"))
        assertNotEquals(DcimNames.key("Obra 8"), DcimNames.key("Obra 9"))
    }

    @Test fun proyectos_carpetasDeLaAppYSubcarpetas() {
        val ps = DcimNames.projects(listOf("Obra Cra 9", "Puente Río"), listOf("obra cra 9", "Nueva"))
        assertEquals(listOf(
            DcimNames.Project("Sin proyecto", null),
            DcimNames.Project("Nueva", null),
            DcimNames.Project("obra cra 9", "Obra Cra 9"), // usa la subcarpeta que ya existe
            DcimNames.Project("Puente Río", "Puente Río"), // carpeta sin subcarpeta: también es destino
        ), ps)
        assertEquals("Obra Cra 9", ps[2].label)
        assertEquals("Nueva", ps[1].label)
    }

    @Test fun subcarpetaNueva_seVuelveCarpeta() {
        // Ni las que ya son carpeta (escritas distinto), ni las de la papelera, ni «Sin proyecto»; las repetidas, una vez.
        assertEquals(listOf("Nueva"), DcimNames.detected(listOf("Obra Cra 9"), listOf("Vieja"),
            listOf("obra cra 9", "Vieja", "Nueva", "nueva", "Sin proyecto", "sin proyecto"), emptySet()))
        assertEquals(emptyList<String>(), DcimNames.detected(emptyList(), emptyList(), emptyList(), emptySet()))
    }

    @Test fun carpetaRenombradaOBorrada_noVuelve() {
        // «Obra Norte» se renombró (o se borró del todo) y sus fotos siguen en DCIM/BuildLog/Obra Norte: ya se había visto.
        val seen = setOf(DcimNames.key("Obra Norte"))
        assertEquals(listOf("Otra"), DcimNames.detected(listOf("Obra Norte Fase 2"), emptyList(), listOf("Obra Norte", "OBRA NORTE", "Otra"), seen))
    }

    @Test fun fotoPendiente_susDatosVanYVuelven() {
        val dir = java.nio.file.Files.createTempDirectory("pend").toFile()
        try {
            val shot = co.buildlog.app.camera.CamShot("Andén", "K0+120", "nota «x»", 4.6, -74.1, 2600.5, 87.3, "Cra. 9 #12-34")
            val a = PendingShots.P(7, 1000, 3, 0, "Obra Cra 9", listOf("línea 1", "línea 2"), shot)
            val b = PendingShots.P(0, 2000, 0, 0, null, null, co.buildlog.app.camera.CamShot(), itemId = 0)
            assertEquals(a, PendingShots.fromJson(PendingShots.toJson(a)))
            assertEquals(b, PendingShots.fromJson(PendingShots.toJson(b)))
            assertEquals(a.copy(itemId = 55), PendingShots.fromJson(PendingShots.toJson(a.copy(itemId = 55))))
            // En la carpeta: solo las que tienen sus datos, no vacías, tomadas antes del arranque, en orden.
            fun photo(name: String, p: PendingShots.P?) = java.io.File(dir, name).also { f -> f.writeBytes(byteArrayOf(1, 2)); p?.let { PendingShots.write(f, it) } }
            photo("cap_2000.jpg", b); photo("cap_1000.jpg", a); photo("cap_1500.jpg", null)
            photo("cap_9000.jpg", a.copy(takenAt = 9000))
            java.io.File(dir, "cap_1200.jpg").also { it.createNewFile(); PendingShots.write(it, a.copy(takenAt = 1200)) }
            val left = PendingShots.left(dir, 5000)
            assertEquals(listOf("cap_1000.jpg", "cap_2000.jpg"), left.map { it.first.name })
            assertEquals(listOf(a, b), left.map { it.second })
            PendingShots.done(left[0].first)
            assertEquals(listOf("cap_2000.jpg"), PendingShots.left(dir, 5000).map { it.first.name })
        } finally { dir.deleteRecursively() }
    }

    @Test fun unir_archivosConSuCopiaYSusDatos() {
        fun e(uri: String, name: String, folder: String, t: Long) = DcimNames.Entry(uri, name, folder, t, own = true)
        val a = e("u1", "a.jpg", "Obra", 100)
        val aM = e("u2", "a-marca.jpg", "Obra", 100)
        val sola = e("u3", "b-marca.jpg", "Obra", 300) // copia con marca cuya limpia se borró: se ve sola
        val c = e("u4", "c.jpg", "Otra", 200)
        val otraCarpeta = e("u5", "c-marca.jpg", "Obra", 50) // misma foto, otra carpeta: no es su copia
        val rA = ShotE(id = 1, uri = "u1", folder = "Obra", name = "a.jpg", takenAt = 400, title = "Muro")
        val rMovida = ShotE(id = 2, uri = "u4", folder = "Otra", name = "otro.jpg", takenAt = 0) // la dirección se reusó: no es esta foto
        val rBorrada = ShotE(id = 3, uri = "u9", folder = "Obra", name = "z.jpg", takenAt = 0)
        val j = DcimNames.join(listOf(a, aM, sola, c, otraCarpeta), listOf(rA, rMovida, rBorrada))
        assertEquals(listOf("u1", "u3", "u4", "u5"), j.photos.map { it.uri }) // lo más nuevo primero (la fecha de la fila manda)
        val p = j.photos[0]
        assertEquals("u2", p.twin?.uri)
        assertEquals("Muro", p.shot?.title)
        assertEquals(400L, p.takenAt)
        assertNull(j.photos[2].shot)
        assertNull(j.photos[3].twin)
        assertEquals(listOf(2L, 3L), j.stale)
    }

    @Test fun exif_fraccionesYGrados() {
        assertEquals("264040/100", ExifData.rational(2640.4, 100))
        assertEquals("1250/100", ExifData.rational(-12.5, 100)) // el signo va en la referencia
        assertEquals("4/1,36/1,349200/10000", ExifData.dms(4.6097))
        assertEquals("74/1,4/1,480000/10000", ExifData.dms(-74.08))
        // Redondeo que llega a 60 segundos: pasa al minuto y al grado.
        assertEquals("11/1,0/1,0/10000", ExifData.dms(10.999999999))
    }

    @Test fun exif_soloLetrasAscii() {
        assertEquals("Muro de contencion, Nandu", ExifData.ascii(" Muro de contención, Ñandú ° "))
        assertEquals("", ExifData.ascii("🚧"))
    }

    @Test fun exif_etiquetasDeUnaFoto() {
        val utc = TimeZone.getTimeZone("UTC")
        val t = Calendar.getInstance(utc).apply { set(2026, 11, 12, 8, 30, 15); set(Calendar.MILLISECOND, 7) }.timeInMillis
        val m = ExifData.tags(t, -4.5, -74.08, 2640.4, -10.0, "Muro de contención", utc)
        assertEquals("2026:12:12 08:30:15", m[ExifInterface.TAG_DATETIME_ORIGINAL])
        assertEquals("007", m[ExifInterface.TAG_SUBSEC_TIME_ORIGINAL])
        assertEquals("+00:00", m[ExifInterface.TAG_OFFSET_TIME_ORIGINAL])
        assertEquals("4/1,30/1,0/10000", m[ExifInterface.TAG_GPS_LATITUDE])
        assertEquals("S", m[ExifInterface.TAG_GPS_LATITUDE_REF])
        assertEquals("W", m[ExifInterface.TAG_GPS_LONGITUDE_REF])
        assertEquals("264040/100", m[ExifInterface.TAG_GPS_ALTITUDE])
        assertEquals("0", m[ExifInterface.TAG_GPS_ALTITUDE_REF])
        assertEquals("35000/100", m[ExifInterface.TAG_GPS_IMG_DIRECTION]) // -10° = 350°
        assertEquals("T", m[ExifInterface.TAG_GPS_IMG_DIRECTION_REF]) // norte verdadero
        assertEquals("Muro de contencion", m[ExifInterface.TAG_IMAGE_DESCRIPTION])
        // Hora de Colombia: la hora local y su diferencia con UTC.
        val bogota = ExifData.tags(t, null, null, null, null, "", TimeZone.getTimeZone("America/Bogota"))
        assertEquals("2026:12:12 03:30:15", bogota[ExifInterface.TAG_DATETIME_ORIGINAL])
        assertEquals("-05:00", bogota[ExifInterface.TAG_OFFSET_TIME_ORIGINAL])
        // Sin GPS, altitud ni rumbo: esas etiquetas no se escriben.
        assertFalse(bogota.containsKey(ExifInterface.TAG_GPS_LATITUDE))
        assertFalse(bogota.containsKey(ExifInterface.TAG_GPS_ALTITUDE))
        assertFalse(bogota.containsKey(ExifInterface.TAG_GPS_IMG_DIRECTION))
    }
}
