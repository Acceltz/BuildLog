package co.buildlog.app

import android.content.SharedPreferences
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Las opciones en la copia de seguridad: ida y vuelta de todos los tipos. Las listas se perdían y reaparecían proyectos viejos (0.33.1). */
class CopiaPreferenciasTest {
    private class Prefs(val m: MutableMap<String, Any?> = HashMap()) : SharedPreferences, SharedPreferences.Editor {
        override fun getAll() = m; override fun edit() = this; override fun contains(k: String) = k in m
        override fun getString(k: String, d: String?) = m[k] as String? ?: d
        @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String, d: MutableSet<String>?) = m[k] as MutableSet<String>? ?: d
        override fun getInt(k: String, d: Int) = m[k] as Int? ?: d; override fun getLong(k: String, d: Long) = m[k] as Long? ?: d
        override fun getFloat(k: String, d: Float) = m[k] as Float? ?: d; override fun getBoolean(k: String, d: Boolean) = m[k] as Boolean? ?: d
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun putString(k: String, v: String?) = apply { m[k] = v }; override fun putStringSet(k: String, v: MutableSet<String>?) = apply { m[k] = v }
        override fun putInt(k: String, v: Int) = apply { m[k] = v }; override fun putLong(k: String, v: Long) = apply { m[k] = v }
        override fun putFloat(k: String, v: Float) = apply { m[k] = v }; override fun putBoolean(k: String, v: Boolean) = apply { m[k] = v }
        override fun remove(k: String) = apply { m.remove(k) }; override fun clear() = apply { m.clear() }; override fun commit() = true; override fun apply() {}
    }

    @Test fun idaYVuelta_conListas() {
        val a = Prefs(mutableMapOf("s" to "ñ", "i" to 3, "l" to 5_000_000_000L, "f" to 1.5f, "b" to true, "dcimSeen" to setOf("cra 9", "tramo \"2\""), "nada" to emptySet<String>()))
        val b = Prefs(mutableMapOf("viejo" to 1)); Backup.jsonToPrefs(JSONObject(Backup.prefsToJson(a).toString()), b)
        assertEquals(a.m, b.m)
        // Un tipo de una versión más nueva se salta.
        Backup.jsonToPrefs(JSONObject("""{"x":{"t":"zz","v":1},"i":{"t":"i","v":2}}"""), b); assertEquals(mapOf<String, Any?>("i" to 2), b.m)
    }
}
