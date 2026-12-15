package co.buildlog.app

import co.buildlog.app.photos.DcimNames
import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

/** Al abrir la app: permisos que se piden, cuándo avisar de una versión nueva y «Nuevo proyecto» desde «Fotos». */
class StartupTest {
    private val bogota = TimeZone.getTimeZone("America/Bogota")
    private val h = 3_600_000L
    /** 12-12-2026 00:00 en Bogotá (UTC-5). */
    private val dia = 1_797_051_600_000L

    @Test fun dia_segunLaHoraDelTelefono() {
        val d = UpdateNotice.day(dia, bogota)
        assertEquals(d, UpdateNotice.day(dia + 23 * h + 59 * 60_000L, bogota))   // 23:59 del mismo día
        assertEquals(d + 1, UpdateNotice.day(dia + 24 * h, bogota))               // medianoche: otro día
        assertEquals(d - 1, UpdateNotice.day(dia - 1, bogota))                    // 23:59:59 del día anterior
        // En UTC ya serían las 5:00 del 12: en Bogotá sigue siendo el 11 a las 23:00.
        assertEquals(d - 1, UpdateNotice.day(dia - h, bogota))
    }

    @Test fun consulta_unaVezAlDia() {
        val hoy = UpdateNotice.day(dia + 8 * h, bogota)
        assertTrue(UpdateNotice.due(Long.MIN_VALUE, hoy))   // nunca se consultó
        assertFalse(UpdateNotice.due(hoy, hoy))             // ya se consultó hoy
        assertTrue(UpdateNotice.due(hoy - 1, hoy))          // ayer
        assertTrue(UpdateNotice.due(hoy + 3, hoy))          // el reloj se atrasó
    }

    @Test fun aviso_soloSiHayUnaEstableMasNueva() {
        val hoy = 20_800L
        // Instalada la 16: la 17 se avisa; la misma o una más vieja no; sin versiones publicadas, nada.
        assertTrue(UpdateNotice.shouldShow(16, 17, 0, Long.MIN_VALUE, hoy))
        assertFalse(UpdateNotice.shouldShow(16, 16, 0, Long.MIN_VALUE, hoy))
        assertFalse(UpdateNotice.shouldShow(17, 16, 0, Long.MIN_VALUE, hoy))
        assertFalse(UpdateNotice.shouldShow(16, null, 0, Long.MIN_VALUE, hoy))
    }

    @Test fun aviso_laMismaVersionNoOtraVezElMismoDia() {
        val hoy = 20_800L
        assertFalse(UpdateNotice.shouldShow(16, 17, 17, hoy, hoy))     // ya se avisó hoy de la 17
        assertTrue(UpdateNotice.shouldShow(16, 17, 17, hoy - 1, hoy))  // se avisó ayer: hoy otra vez
        assertTrue(UpdateNotice.shouldShow(16, 18, 17, hoy, hoy))      // hoy salió otra más nueva: sí
    }

    @Test fun permisos_segunElAndroid() {
        fun perms(sdk: Int, gps: Boolean = true) = StartPerms.wanted(sdk, gps).flatMap { it.perms }
        // Android 14: cámara, ubicación, fotos (READ_MEDIA_IMAGES) con su ubicación y notificaciones.
        assertEquals(listOf(StartPerms.CAMERA, StartPerms.FINE, StartPerms.COARSE, StartPerms.READ_IMAGES, StartPerms.MEDIA_LOCATION,
            StartPerms.NOTIFICATIONS), perms(34))
        // Android 11: fotos con READ_EXTERNAL_STORAGE; sin pedir notificaciones (no hace falta antes del 13).
        assertEquals(listOf(StartPerms.CAMERA, StartPerms.FINE, StartPerms.COARSE, StartPerms.READ_STORAGE, StartPerms.MEDIA_LOCATION), perms(30))
        // Android 9: «Fotos» no existe (necesita el 10): solo cámara y ubicación.
        assertEquals(listOf(StartPerms.CAMERA, StartPerms.FINE, StartPerms.COARSE), perms(28))
        // Con el GPS de las fotos apagado no se pide la ubicación.
        assertFalse(perms(34, gps = false).any { it == StartPerms.FINE || it == StartPerms.COARSE })
        // Cada uno con su explicación de una línea, y nunca el micrófono.
        assertTrue(StartPerms.wanted(34, true).all { it.label.isNotBlank() && it.why.isNotBlank() && '\n' !in it.why })
        assertFalse(perms(34).any { it.contains("RECORD_AUDIO") })
        // Son los que declara el manifiesto.
        assertEquals("android.permission.READ_MEDIA_IMAGES", StartPerms.READ_IMAGES)
        assertEquals("android.permission.POST_NOTIFICATIONS", StartPerms.NOTIFICATIONS)
    }

    @Test fun nuevoProyecto_noRepiteUnoQueYaExiste() {
        val projects = DcimNames.projects(listOf("Obra Cra 9"), listOf("Sin proyecto", "Puente Norte"))
        // Ya hay carpeta de la app con ese nombre (sin tildes ni mayúsculas): es ese.
        assertEquals("Obra Cra 9", DcimNames.existing("  obra CRA 9 ", projects)?.label)
        assertEquals(DcimNames.NO_PROJECT, DcimNames.existing("sin proyecto", projects)?.folder)
        // Solo subcarpeta de DCIM/BuildLog (sin carpeta de la app): se crea, y queda unida a esa subcarpeta.
        assertNull(DcimNames.existing("Puente norte", projects))
        assertNull(DcimNames.existing("Vía Sur", projects))
        val after = DcimNames.projects(listOf("Obra Cra 9", "Puente norte", "Vía Sur"), listOf("Sin proyecto", "Puente Norte"))
        assertEquals("Puente Norte", after.first { it.group == "Puente norte" }.folder)
        assertEquals("Vía Sur", after.first { it.group == "Vía Sur" }.folder)
    }
}
