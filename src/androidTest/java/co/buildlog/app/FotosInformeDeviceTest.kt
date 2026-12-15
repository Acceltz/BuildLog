package co.buildlog.app

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import co.buildlog.app.photos.PhotoLibrary
import co.buildlog.app.photos.ReportShots
import co.buildlog.app.photos.ShotE
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * «Fotos» con un informe elegido, en la base real (Room) del teléfono: la migración 12 → 13 y quitar y deshacer sobre la base, con
 * archivos de verdad. Aislado como FeaturesDeviceTest (base en memoria, archivos en cache/prueba-fotos-informe); nunca toca la
 * base de la app. Correr solo esta clase: `am instrument -w -e class co.buildlog.app.FotosInformeDeviceTest …`.
 */
@RunWith(AndroidJUnit4::class)
class FotosInformeDeviceTest {
    private class Isolated(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }

    private val migrationDb = "prueba_fotos_informe.db" // nombre propio: nunca toca la base real (informes.db)
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), Db::class.java)
    private lateinit var base: Context
    private lateinit var root: File
    private lateinit var c: Isolated
    private lateinit var db: Db
    private lateinit var dao: AppDao

    @Before fun setUp() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "prueba-fotos-informe").apply { deleteRecursively(); mkdirs() }
        c = Isolated(base, root)
        db = Room.inMemoryDatabaseBuilder(base, Db::class.java).build()
        dao = db.dao()
    }

    @After fun tearDown() {
        db.close()
        base.deleteDatabase(migrationDb)
        root.deleteRecursively()
    }

    // ---------- migración ----------
    private fun conFotoEnInforme(v: Int) = helper.createDatabase(migrationDb, v).apply {
        execSQL("INSERT INTO groups (id, name, createdAt) VALUES (1, 'Obra Cra 9', 1)")
        execSQL("INSERT INTO reports (id, groupId, title, createdAt) VALUES (1, 1, 'Semanal', 1)")
        execSQL("INSERT INTO items (id, reportId, position, type, title, body, photo, note, ann) VALUES (7, 1, 0, 'photo', 'Muro', '', 'a.jpg', 'Fisura', '[]')")
        execSQL("INSERT INTO shots (uri, folder, name, takenAt, address, title, station, note, itemId, marked) VALUES " +
            "('content://m/1', 'Obra Cra 9', 'a.jpg', 5, '', 'Muro', '', '', 7, 0)")
        close()
    }

    private fun assertIgual(m: androidx.sqlite.db.SupportSQLiteDatabase) {
        m.query("SELECT title, photo, note, position, shotId FROM items WHERE id = 7").use { cur ->
            assertTrue(cur.moveToFirst())
            assertEquals(listOf("Muro", "a.jpg", "Fisura", "0", "0"), (0..4).map { cur.getString(it) })
        }
        m.query("SELECT uri, itemId FROM shots").use { cur -> assertTrue(cur.moveToFirst()); assertEquals("content://m/1", cur.getString(0)); assertEquals(7L, cur.getLong(1)) }
    }

    @Test fun migracion12a13_soloAgregaLaColumna() {
        base.deleteDatabase(migrationDb)
        conFotoEnInforme(12)
        helper.runMigrationsAndValidate(migrationDb, 13, true, Db.MIGRATION_12_13).apply { assertIgual(this); close() }
    }

    /** Una copia de seguridad de la 0.15 (base v10) se sigue abriendo: pasa por la v11 y la v12 y llega a la v13. */
    @Test fun migracion10a13_copiaVieja() {
        base.deleteDatabase(migrationDb)
        conFotoEnInforme(10)
        helper.runMigrationsAndValidate(migrationDb, 13, true, Db.MIGRATION_10_11, Db.MIGRATION_11_12, Db.MIGRATION_12_13).apply { assertIgual(this); close() }
    }

    // ---------- quitar, deshacer y agregar sobre la base ----------
    /** Un informe con un texto y dos fotos; la primera salió de la foto de DCIM [dcim] (ligada como antes de la v13). */
    private suspend fun informe(dcim: File): Pair<Long, ShotE> {
        val g = dao.insertGroup(GroupE(name = "Obra Cra 9", createdAt = 1))
        val r = dao.insertReport(ReportE(groupId = g, title = "Semanal", createdAt = 1))
        dao.insertItem(ItemE(reportId = r, position = 0, type = "text", title = "Registro fotográfico", layout = "FOUR"))
        val a = dao.insertItem(ItemE(reportId = r, position = 1, type = "photo", photo = "copiaA.jpg", title = "Muro", note = "Fisura",
            ann = """[{"t":"pen","c":1,"p":[0.1,0.2]}]""", lat = 4.6, lon = -74.1, seq = 12, createdAt = 50))
        dao.insertItem(ItemE(reportId = r, position = 2, type = "photo", photo = "copiaB.jpg", title = "Andén"))
        File(c.filesDir, "photos").mkdirs()
        Img.file(c, "copiaA.jpg").writeBytes(byteArrayOf(1, 2, 3))
        val s = ShotE(uri = Uri.fromFile(dcim).toString(), folder = "Obra Cra 9", name = dcim.name, takenAt = 5, title = "Muro", itemId = a, groupId = g)
        return r to s.copy(id = db.shots().insert(s))
    }

    @Test fun quitarYDeshacer_dejaElInformeIgual_yLaFotoEnDcim() = runBlocking {
        val dcim = File(root, "BuildLog_20261213_080000.jpg").apply { writeBytes(byteArrayOf(9, 9)) }
        val (r, s) = informe(dcim)
        val st = PhotoLibrary.ShotStore(c, db = db)
        val antes = dao.itemsOf(r)
        val u = ReportShots.remove(st, r, s)!!
        assertEquals(2, dao.itemsOf(r).size)
        assertTrue("la foto sigue en DCIM", dcim.exists())
        assertNotNull("y su fila (sale en «Fotos»)", db.shots().get(s.id))
        assertTrue("la copia del informe espera por «Deshacer»", Img.file(c, "copiaA.jpg").exists())
        assertTrue(ReportShots.undo(st, u))
        assertEquals(antes, dao.itemsOf(r))
        // Quitar otra vez y no deshacer: se va la copia del informe, nunca la de DCIM.
        val u2 = ReportShots.remove(st, r, s)!!
        ReportShots.forget(st, u2)
        assertFalse(Img.file(c, "copiaA.jpg").exists())
        assertTrue(dcim.exists())
    }

    /** PhotoLibrary.row busca la fila por la dirección de la foto antes de crear otra (dos toques seguidos en una foto ajena). */
    @Test fun unaFotoUnaFila_porSuDireccion() = runBlocking {
        val a = db.shots().insert(ShotE(uri = "content://m/7", folder = "Obra", name = "a.jpg", takenAt = 1))
        db.shots().insert(ShotE(uri = "content://m/8", folder = "Obra", name = "b.jpg", takenAt = 2))
        assertEquals(a, db.shots().byUri("content://m/7")?.id)
        assertNull(db.shots().byUri("content://m/9"))
    }

    @Test fun agregarDosVeces_unaSola_yElOtroInformeNoLaPierde() = runBlocking {
        val dcim = File(root, "BuildLog_20261213_080001.jpg").apply { writeBytes(byteArrayOf(9)) }
        val (r, s) = informe(dcim)
        val r2 = dao.insertReport(ReportE(groupId = dao.report(r)!!.groupId, title = "Mensual", createdAt = 2))
        var imports = 0
        val st = PhotoLibrary.ShotStore(c, adder = { rid, _, cam, shotId ->
            imports++
            dao.insertItem(ItemE(reportId = rid, position = 0, type = "photo", photo = "nueva.jpg", title = cam.title, shotId = shotId))
        }, db = db)
        assertEquals("ya estaba", dao.itemsOf(r)[1].id, ReportShots.add(st, r, s))
        val b = ReportShots.add(st, r2, db.shots().get(s.id)!!)!!
        assertEquals(b, ReportShots.add(st, r2, db.shots().get(s.id)!!))
        assertEquals(1, imports)
        val now = db.shots().get(s.id)!!
        assertEquals(b, now.itemId)
        assertNotNull("sigue en el semanal", ReportShots.itemOf(now, dao.itemsOf(r)))
        assertNotNull(ReportShots.itemOf(now, dao.itemsOf(r2)))
    }
}
