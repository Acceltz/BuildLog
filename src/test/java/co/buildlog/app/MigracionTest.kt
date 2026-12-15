package co.buildlog.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * La migración 10 → 11 (número consecutivo y precisión del GPS) da las mismas columnas que espera Room en la versión 11
 * (`schemas/…/11.json`), y no toca nada más. En el teléfono la prueba completa es `FeaturesDeviceTest.migracion10a11…`.
 */
class MigracionTest {
    private fun schema(v: Int) = JSONObject(File("schemas/co.buildlog.app.Db/$v.json").readText()).getJSONObject("database")

    private fun fields(db: JSONObject, table: String): Map<String, JSONObject> {
        val e = (0 until db.getJSONArray("entities").length()).map { db.getJSONArray("entities").getJSONObject(it) }.first { it.getString("tableName") == table }
        val f = e.getJSONArray("fields")
        return (0 until f.length()).associate { f.getJSONObject(it).let { o -> o.getString("columnName") to o } }
    }

    @Test fun las_columnas_nuevas_son_las_de_la_version_11() {
        val v10 = schema(10); val v11 = schema(11)
        for (table in listOf("items", "shots")) {
            val old = fields(v10, table); val new = fields(v11, table)
            assertEquals(table, setOf("seq", "acc"), new.keys - old.keys)
            assertTrue(table, (old.keys - new.keys).isEmpty())
            // Lo que ya estaba queda igual.
            for (k in old.keys) assertEquals("$table.$k", old.getValue(k).toString(), new.getValue(k).toString())
            val seq = new.getValue("seq"); val acc = new.getValue("acc")
            assertEquals("INTEGER", seq.getString("affinity")); assertTrue(seq.getBoolean("notNull")); assertEquals("0", seq.getString("defaultValue"))
            assertEquals("REAL", acc.getString("affinity")); assertFalse(acc.optBoolean("notNull"))
            // El SQL de la migración dice lo mismo.
            assertTrue(Db.SQL_10_11.contains("ALTER TABLE $table ADD COLUMN seq INTEGER NOT NULL DEFAULT 0"))
            assertTrue(Db.SQL_10_11.contains("ALTER TABLE $table ADD COLUMN acc REAL"))
        }
        assertEquals(4, Db.SQL_10_11.size)
        assertTrue(Backup.DB_VERSION >= 11)
    }

    /** Etapa 2 (v12): «Archivar» y datos del proyecto en `groups`, el proyecto de cada foto en `shots`, con su índice. */
    @Test fun las_columnas_nuevas_son_las_de_la_version_12() {
        val v11 = schema(11); val v12 = schema(12)
        for (table in listOf("reports", "items", "templates")) assertEquals(table, fields(v11, table).mapValues { it.value.toString() },
            fields(v12, table).mapValues { it.value.toString() })
        val g11 = fields(v11, "groups"); val g12 = fields(v12, "groups")
        assertEquals(setOf("archivedAt", "info"), g12.keys - g11.keys)
        for (k in g11.keys) assertEquals("groups.$k", g11.getValue(k).toString(), g12.getValue(k).toString())
        g12.getValue("archivedAt").let { assertEquals("INTEGER", it.getString("affinity")); assertTrue(it.getBoolean("notNull")); assertEquals("0", it.getString("defaultValue")) }
        g12.getValue("info").let { assertEquals("TEXT", it.getString("affinity")); assertTrue(it.getBoolean("notNull")); assertEquals("''", it.getString("defaultValue")) }
        val s11 = fields(v11, "shots"); val s12 = fields(v12, "shots")
        assertEquals(setOf("groupId"), s12.keys - s11.keys)
        for (k in s11.keys) assertEquals("shots.$k", s11.getValue(k).toString(), s12.getValue(k).toString())
        s12.getValue("groupId").let { assertEquals("INTEGER", it.getString("affinity")); assertFalse(it.optBoolean("notNull")) }
        // El índice que espera Room es el que crea la migración.
        val shots = (0 until v12.getJSONArray("entities").length()).map { v12.getJSONArray("entities").getJSONObject(it) }.first { it.getString("tableName") == "shots" }
        val idx = shots.getJSONArray("indices").getJSONObject(0)
        assertEquals("index_shots_groupId", idx.getString("name"))
        assertTrue(Db.SQL_11_12.contains(idx.getString("createSql").replace("\${TABLE_NAME}", "shots")))
        assertEquals(listOf("ALTER TABLE groups ADD COLUMN archivedAt INTEGER NOT NULL DEFAULT 0", "ALTER TABLE groups ADD COLUMN info TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE shots ADD COLUMN groupId INTEGER"), Db.SQL_11_12.take(3))
        assertTrue(Backup.DB_VERSION >= 12)
    }

    /**
     * v13 («Fotos» con un informe elegido): cada elemento del informe recuerda de qué foto de DCIM/BuildLog salió (`items.shotId`).
     * Así una foto puede estar en varios informes y se sabe en cuáles; `shots.itemId` guardaba solo el último. Nada más cambia.
     */
    @Test fun las_columnas_nuevas_son_las_de_la_version_13() {
        val v12 = schema(12); val v13 = schema(13)
        for (table in listOf("groups", "reports", "templates", "shots")) assertEquals(table, fields(v12, table).mapValues { it.value.toString() },
            fields(v13, table).mapValues { it.value.toString() })
        val i12 = fields(v12, "items"); val i13 = fields(v13, "items")
        assertEquals(setOf("shotId"), i13.keys - i12.keys)
        for (k in i12.keys) assertEquals("items.$k", i12.getValue(k).toString(), i13.getValue(k).toString())
        i13.getValue("shotId").let { assertEquals("INTEGER", it.getString("affinity")); assertTrue(it.getBoolean("notNull")); assertEquals("0", it.getString("defaultValue")) }
        assertEquals(listOf("ALTER TABLE items ADD COLUMN shotId INTEGER NOT NULL DEFAULT 0"), Db.SQL_12_13)
        assertTrue(Backup.DB_VERSION >= 13)
    }

    /** v14 (0.22, ficha del hallazgo): el seguimiento del hallazgo (`items.trail`, quién y cuándo cambió el estado). Nada más cambia. */
    @Test fun las_columnas_nuevas_son_las_de_la_version_14() {
        val v13 = schema(13); val v14 = schema(14)
        for (table in listOf("groups", "reports", "templates", "shots")) assertEquals(table, fields(v13, table).mapValues { it.value.toString() },
            fields(v14, table).mapValues { it.value.toString() })
        val i13 = fields(v13, "items"); val i14 = fields(v14, "items")
        assertEquals(setOf("trail"), i14.keys - i13.keys)
        for (k in i13.keys) assertEquals("items.$k", i13.getValue(k).toString(), i14.getValue(k).toString())
        i14.getValue("trail").let { assertEquals("TEXT", it.getString("affinity")); assertTrue(it.getBoolean("notNull")); assertEquals("''", it.getString("defaultValue")) }
        assertEquals(listOf("ALTER TABLE items ADD COLUMN trail TEXT NOT NULL DEFAULT ''"), Db.SQL_13_14)
        assertEquals(14, Backup.DB_VERSION)
    }

    @Test fun las_fotos_pendientes_guardan_numero_y_precision() {
        val shot = co.buildlog.app.camera.CamShot("Muro", "K0+100", "", 4.6, -74.1, null, null, "", seq = 42, acc = 3.5)
        val p = co.buildlog.app.photos.PendingShots.P(1, 2000, 0, 0, "Obra", null, shot)
        assertEquals(p, co.buildlog.app.photos.PendingShots.fromJson(co.buildlog.app.photos.PendingShots.toJson(p)))
        // Una pendiente de antes (sin esos datos) se lee igual.
        val old = co.buildlog.app.photos.PendingShots.P(1, 2000, 0, 0, "Obra", null, co.buildlog.app.camera.CamShot("Muro"))
        assertEquals(old, co.buildlog.app.photos.PendingShots.fromJson(co.buildlog.app.photos.PendingShots.toJson(old)))
    }
}
