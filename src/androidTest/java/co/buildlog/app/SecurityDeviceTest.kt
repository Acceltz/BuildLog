package co.buildlog.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Token del equipo cifrado y copia de seguridad. Aislado como SyncDeviceTest: preferencias «prueba_», archivos y bases en cache/prueba-seg.
 * Corre en «BuildLog pruebas» (co.buildlog.app.debug), nunca en la app real.
 */
@RunWith(AndroidJUnit4::class)
class SecurityDeviceTest {
    private val prefsNames = listOf("team", "sync", "proyectos", "pdf", "empresa", "app")

    private class Isolated(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("prueba_$name", mode)
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }

    private lateinit var base: Context
    private lateinit var root: File
    private lateinit var c: Isolated
    private val refresh = "token-de-prueba-" + "x".repeat(30)
    private val team get() = TeamConfig("abcde12345fghij", refresh, "Prueba", member = "Juan", admin = true)

    @Before fun setUp() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "prueba-seg").apply { deleteRecursively(); mkdirs() }
        c = Isolated(base, root)
        clearPrefs()
    }

    @After fun tearDown() {
        clearPrefs()
        prefsNames.forEach { base.deleteSharedPreferences("prueba_$it") }
        root.deleteRecursively()
    }

    private fun clearPrefs() = prefsNames.forEach { c.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    private fun raw() = c.getSharedPreferences("team", Context.MODE_PRIVATE).all

    @Test fun tokenGuardadoCifrado() {
        TeamStore.save(c, team)
        assertFalse("el token no queda en claro", raw().values.any { it.toString().contains(refresh) })
        assertEquals(team, TeamStore.load(c))
    }

    @Test fun tokenViejoEnClaro_seCifraAlLeerlo() {
        c.getSharedPreferences("team", Context.MODE_PRIVATE).edit().putString("appKey", "abcde12345fghij").putString("refresh", refresh)
            .putString("team", "Prueba").putString("member", "Juan").commit()
        val t = TeamStore.load(c)!!
        assertEquals(refresh, t.refresh)
        assertFalse("sin administrador marcado, no lo es", t.admin)
        assertFalse(raw().containsKey("refresh"))
        assertEquals(refresh, TeamStore.load(c)!!.refresh)
    }

    @Test fun copiaDeSeguridad_idaYVuelta() = runBlocking {
        val dbA = File(root, "a.db")
        val a = Room.databaseBuilder(base, Db::class.java, dbA.path).build()
        val g = a.dao().insertGroup(GroupE(name = "Obra copia", createdAt = 1))
        val r = a.dao().insertReport(ReportE(groupId = g, title = "Informe copia", createdAt = 2))
        val bmp = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        Img.file(c, "f1.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        a.dao().insertItem(ItemE(reportId = r, position = 0, type = "photo", photo = "f1.jpg", title = "Foto", station = "K0+100", lat = 4.6, lon = -74.1))
        CompanyStore.save(c, CompanyInfo(name = "Empresa copia"))
        c.getSharedPreferences("app", 0).edit().putString("theme", "dark").putString("camPath", "/x").commit()
        TeamStore.save(c, team)

        // Sin el equipo: el token no va en el archivo.
        val sin = ByteArrayOutputStream()
        Backup.write(c, sin, dbA, 1, includeTeam = false) { a.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
        assertFalse(String(sin.toByteArray(), Charsets.ISO_8859_1).contains(refresh))
        assertFalse(Backup.read(ByteArrayInputStream(sin.toByteArray()), File(root, "t0")).hasTeam)

        val con = ByteArrayOutputStream()
        Backup.write(c, con, dbA, 1, includeTeam = true) { a.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
        a.close()

        // Teléfono «vacío»: sin fotos, sin preferencias, sin equipo.
        Img.dir(c).listFiles()?.forEach { it.delete() }
        clearPrefs()
        val tmp = File(root, "restaurar")
        val info = Backup.read(ByteArrayInputStream(con.toByteArray()), tmp)
        assertEquals(1, info.reports); assertEquals(1, info.photos); assertTrue(info.hasTeam)
        val dbB = File(root, "b.db")
        Backup.apply(c, tmp, dbB)

        val b = Room.databaseBuilder(base, Db::class.java, dbB.path).build()
        val item = b.dao().itemsOf(b.dao().allReports().single { it.title == "Informe copia" }.id).single()
        assertEquals("K0+100", item.station); assertEquals(4.6, item.lat!!, 1e-9)
        assertEquals("Obra copia", b.dao().allGroups().single().name)
        b.close()
        assertTrue("la foto vuelve", Img.file(c, "f1.jpg").length() > 0)
        assertEquals("Empresa copia", CompanyStore.load(c).name)
        assertEquals("dark", c.getSharedPreferences("app", 0).getString("theme", null))
        assertNull("lo de paso no se copia", c.getSharedPreferences("app", 0).getString("camPath", null))
        assertEquals("el equipo vuelve, cifrado", team, TeamStore.load(c))
        assertFalse(raw().values.any { it.toString().contains(refresh) })
    }

    @Test fun copiaConArchivoExtrano_seRechaza() {
        val bad = ByteArrayOutputStream()
        ZipOutputStream(bad).use { z ->
            z.putNextEntry(ZipEntry("manifest.json")); z.write("""{"app":"BuildLog","format":1,"dbVersion":3}""".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("../shared_prefs/team.xml")); z.write("x".toByteArray()); z.closeEntry()
        }
        try { Backup.read(ByteArrayInputStream(bad.toByteArray()), File(root, "t1")); fail("debía rechazarla") }
        catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("inesperado")) }
        assertFalse("no escribió fuera de la carpeta temporal", File(root, "shared_prefs/team.xml").exists())
        // Un nombre sin «..» pero que no es de una copia: lo rechaza la propia revisión de BuildLog en cualquier Android.
        val odd = ByteArrayOutputStream()
        ZipOutputStream(odd).use { z ->
            z.putNextEntry(ZipEntry("manifest.json")); z.write("""{"app":"BuildLog","format":1,"dbVersion":3}""".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("shared_prefs/team.xml")); z.write("x".toByteArray()); z.closeEntry()
        }
        try { Backup.read(ByteArrayInputStream(odd.toByteArray()), File(root, "t3")); fail("debía rechazarla") }
        catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("inesperado")) }
        val other = ByteArrayOutputStream()
        ZipOutputStream(other).use { z -> z.putNextEntry(ZipEntry("informes.db")); z.write(1); z.closeEntry() }
        try { Backup.read(ByteArrayInputStream(other.toByteArray()), File(root, "t2")); fail("sin manifest no es una copia") }
        catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("no es una copia")) }
    }
}
