package co.buildlog.app.camera

import co.buildlog.app.*
import android.content.Context
import kotlinx.coroutines.channels.awaitClose

/**
 * Lo que se escribe en la cámara de BuildLog y va a la foto, con lo medido en ese momento: ubicación, altitud, rumbo de la
 * brújula y dirección (si ya se tenía; nunca se espera por ella).
 */
data class CamShot(val title: String = "", val station: String = "", val note: String = "", val lat: Double? = null, val lon: Double? = null,
                   val alt: Double? = null, val heading: Double? = null, val address: String = "", val seq: Int = 0, val acc: Double? = null)

/**
 * Lo último elegido en la cámara de BuildLog: flash (OFF, AUTO, ON, TORCH = linterna), temporizador (0, 2, 5, 10 s),
 * cuadrícula, balance de blancos (AUTO, DAY, CLOUDY, FLUO, INCAND), espejo en la cámara frontal, tocar la pantalla para tomar
 * la foto y brújula en pantalla. De SelloCam: formato ([aspect]: 4:3, 16:9, 1:1 o FULL = la forma de la pantalla), resolución
 * ([res]: MAX o megapíxeles 12, 8, 5, 2), UHD (todo el sensor, en los lentes que lo tienen; [uhdBlocked]: cámaras donde falló),
 * calidad del video (UHD, FHD, HD, SD), sonido del video y sonido del obturador.
 */
data class CamOpts(val flash: String = "OFF", val timer: Int = 0, val grid: Boolean = false, val wb: String = "AUTO",
                   val mirror: Boolean = false, val touchShoot: Boolean = false, val compass: Boolean = true,
                   val aspect: String = "4:3", val res: String = "MAX", val uhd: Boolean = false, val uhdBlocked: Set<String> = emptySet(),
                   val videoQ: String = "FHD", val audio: Boolean = true, val sound: Boolean = true) {
    companion object {
        val ASPECTS = listOf("4:3", "16:9", "1:1", "FULL")
        val RES = listOf("MAX", "12", "8", "5", "2")
        val VIDEO_Q = listOf("UHD", "FHD", "HD", "SD")
        fun videoName(q: String) = when (q) { "UHD" -> "4K"; "HD" -> "720p"; "SD" -> "480p"; else -> "1080p" }
    }

    /**
     * Lo que queda de las opciones guardadas: balance de blancos, resolución, sonido del obturador y espejo de la frontal se
     * quitaron de la configuración (pedido 5 del dueño) y valen lo de fábrica, aunque se hubieran elegido antes.
     */
    fun kept(): CamOpts = CamOpts().let { f -> copy(wb = f.wb, res = f.res, sound = f.sound, mirror = f.mirror) }
}

object CamPrefs {
    private fun p(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)
    /**
     * Guardar también la foto con la marca pegada («<nombre>-marca.jpg», al lado de la limpia en DCIM/BuildLog). De fábrica: no.
     * Antes era «una copia con la marca en la galería» (camGallery): se respeta lo que se había elegido.
     */
    fun marked(c: Context) = p(c).let { it.getBoolean("camMarked", it.getBoolean("camGallery", false)) }
    fun setMarked(c: Context, v: Boolean) = p(c).edit().putBoolean("camMarked", v).remove("camGallery").apply()
    /** Las fotos de un informe van también a DCIM/BuildLog/<carpeta> (las del modo Foto van siempre). De fábrica: sí. */
    fun dcim(c: Context) = p(c).getBoolean("camDcim", true)
    fun setDcim(c: Context, v: Boolean) = p(c).edit().putBoolean("camDcim", v).apply()
    /** Proyecto del modo Foto (nombre de su carpeta en DCIM/BuildLog): el último elegido; "" = «Sin proyecto». */
    fun project(c: Context) = p(c).getString("camProject", "") ?: ""
    fun setProject(c: Context, folder: String) = p(c).edit().putString("camProject", folder).apply()
    /** Informe elegido arriba en el modo Foto (0 = las fotos van solo a DCIM/BuildLog). */
    fun report(c: Context) = p(c).getLong("camPickReport", 0L)
    fun setReport(c: Context, id: Long) = p(c).edit().putLong("camPickReport", id).apply()
    /** Buscar la dirección de cada foto con el servicio de direcciones del teléfono (manda las coordenadas, con internet). De fábrica: sí. */
    fun address(c: Context) = p(c).getBoolean("camAddress", true)
    fun setAddress(c: Context, v: Boolean) = p(c).edit().putBoolean("camAddress", v).apply()
    /** Partes de la dirección (de SelloCam): "" = completa, como la da el teléfono; si no, «street,hood,city,country». */
    fun addressParts(c: Context) = p(c).getString("camAddrParts", "") ?: ""
    fun setAddressParts(c: Context, v: String) = p(c).edit().putString("camAddrParts", v).apply()
    /**
     * Acercamiento del minimapa (12 = barrio grande, 18 = cuadra). Se quitó de la configuración (pedido 5 del dueño): siempre
     * el de fábrica, 16 (la cuadra y sus vecinas), aunque se hubiera elegido otro.
     */
    @Suppress("UNUSED_PARAMETER") fun mapZoom(c: Context) = 16
    /**
     * Patrón del nombre de los archivos ([co.buildlog.app.photos.DcimNames.fileName]). Se quitó de la configuración (pedido 5
     * del dueño): siempre "" = el de siempre; lo guardado («camNames») queda sin usar.
     */
    @Suppress("UNUSED_PARAMETER") fun names(c: Context) = ""

    fun load(c: Context) = p(c).let {
        val d = CamOpts()
        // Antes: «camWide» (16:9 o 4:3) y «camHiRes» (alta o media, unos 2 megapíxeles): se respeta lo elegido.
        val aspect = it.getString("camAspect", null) ?: if (it.getBoolean("camWide", false)) "16:9" else d.aspect
        val res = it.getString("camRes", null) ?: if (it.getBoolean("camHiRes", true)) "MAX" else "2"
        CamOpts(it.getString("camFlash", d.flash)!!, it.getInt("camTimer", d.timer), it.getBoolean("camGrid", d.grid),
            it.getString("camWb", d.wb)!!, it.getBoolean("camMirror", d.mirror), it.getBoolean("camTouch", d.touchShoot),
            it.getBoolean("camCompass", d.compass), aspect.takeIf { a -> a in CamOpts.ASPECTS } ?: d.aspect, res.takeIf { r -> r in CamOpts.RES } ?: d.res,
            it.getBoolean("camUhd", d.uhd), it.getStringSet("camUhdBlocked", null)?.toSet() ?: emptySet(),
            it.getString("camVideoQ", d.videoQ)!!.takeIf { q -> q in CamOpts.VIDEO_Q } ?: d.videoQ, it.getBoolean("camAudio", d.audio),
            it.getBoolean("camSound", d.sound)).kept()
    }
    fun save(c: Context, o: CamOpts) = p(c).edit().putString("camFlash", o.flash).putInt("camTimer", o.timer).putBoolean("camGrid", o.grid)
        .putString("camWb", o.wb).putBoolean("camMirror", o.mirror).putBoolean("camTouch", o.touchShoot).putBoolean("camCompass", o.compass)
        .putString("camAspect", o.aspect).putString("camRes", o.res).putBoolean("camUhd", o.uhd).putStringSet("camUhdBlocked", o.uhdBlocked)
        .putString("camVideoQ", o.videoQ).putBoolean("camAudio", o.audio).putBoolean("camSound", o.sound).apply()
}

/** Textos rápidos de la cámara para la descripción y la abscisa: una lista guardada para elegir con un toque. */
object QuickTexts {
    const val MAX = 60
    private fun p(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)
    /** [kind]: "title" (descripción) o "station" (abscisa). */
    fun list(c: Context, kind: String): List<String> = try {
        val a = org.json.JSONArray(p(c).getString("quick_$kind", "[]"))
        List(a.length()) { a.getString(it) }
    } catch (e: Exception) { emptyList() }
    private fun save(c: Context, kind: String, l: List<String>) = p(c).edit().putString("quick_$kind", org.json.JSONArray(l).toString()).apply()
    /** Agrega [ts] de primeros (los de un archivo .txt, o el texto actual); [max] el límite del campo. */
    fun add(c: Context, kind: String, ts: List<String>, max: Int) = save(c, kind, merged(list(c, kind), ts, max))
    fun remove(c: Context, kind: String, t: String) = save(c, kind, list(c, kind).filter { it != t })
    /** [ts] de primeros y luego los de [l], sin repetir ni vacíos, cada uno de máximo [max] letras y a lo sumo [MAX]. */
    fun merged(l: List<String>, ts: List<String>, max: Int): List<String> =
        (ts + l).map { Limits.cut(it.trim(), max).trim() }.filter { it.isNotEmpty() }.distinct().take(MAX)
}

/** Balance de blancos y luz fija (bloqueo de la exposición) de la cámara de BuildLog, por debajo con Camera2. */
@androidx.annotation.OptIn(markerClass = [androidx.camera.camera2.interop.ExperimentalCamera2Interop::class])
object CamWb {
    private val MODES = listOf("AUTO" to android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_AUTO,
        "DAY" to android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
        "CLOUDY" to android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
        "FLUO" to android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT,
        "INCAND" to android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT)
    val NAMES = mapOf("AUTO" to "Automático", "DAY" to "Soleado", "CLOUDY" to "Nublado", "FLUO" to "Fluorescente", "INCAND" to "Bombillo")

    /** Los que tiene la cámara (siempre al menos AUTO). */
    fun available(cam: androidx.camera.core.Camera): List<String> = try {
        val m = androidx.camera.camera2.interop.Camera2CameraInfo.from(cam.cameraInfo)
            .getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.toSet() ?: emptySet()
        listOf("AUTO") + MODES.drop(1).filter { it.second in m }.map { it.first }
    } catch (e: Exception) { listOf("AUTO") }

    /** Pone el balance [wb] y fija la luz si [aeLock] (si la cámara lo permite). Reemplaza lo puesto antes. */
    fun apply(cam: androidx.camera.core.Camera, wb: String, aeLock: Boolean) {
        val mode = MODES.firstOrNull { it.first == wb }?.second ?: android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_AUTO
        try {
            val info = androidx.camera.camera2.interop.Camera2CameraInfo.from(cam.cameraInfo)
            val canLock = info.getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true
            val b = androidx.camera.camera2.interop.CaptureRequestOptions.Builder()
                .setCaptureRequestOption(android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE, mode)
            if (canLock) b.setCaptureRequestOption(android.hardware.camera2.CaptureRequest.CONTROL_AE_LOCK, aeLock)
            androidx.camera.camera2.interop.Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(b.build())
        } catch (e: Exception) { }
    }
}

/**
 * Brújula: hacia dónde mira la cámara, con el sensor de rotación del teléfono o, si no lo tiene, con el acelerómetro y el
 * magnetómetro. El rumbo es desde el norte magnético; con la ubicación se pasa al norte verdadero ([trueNorth]).
 */
object Compass {
    /** Una lectura: rumbo de la cámara trasera y de la frontal (0 a 360) y si el magnetómetro pide calibrarse. */
    data class Reading(val back: Double, val front: Double, val calibrate: Boolean)

    /**
     * Rumbo hacia donde mira la cámara con la matriz de rotación [r] (3×3, del teléfono al mundo: X este, Y norte, Z arriba).
     * La trasera mira hacia -Z del teléfono y la frontal hacia +Z. Con el teléfono casi acostado (la cámara mira al piso o al
     * cielo) se usa hacia dónde apunta la parte de arriba del teléfono. Nulo si no se puede saber.
     */
    fun heading(r: FloatArray, front: Boolean = false): Double? {
        val k = if (front) 1.0 else -1.0
        var e = k * r[2]; var n = k * r[5]
        if (Math.hypot(e, n) < 0.35) { e = r[1].toDouble(); n = r[4].toDouble() }
        if (Math.hypot(e, n) < 1e-3) return null
        return (Math.toDegrees(Math.atan2(e, n)) + 360.0) % 360.0
    }

    /** Suaviza el rumbo (por el camino corto: de 359° a 1° son 2°). [k]: cuánto pesa la lectura nueva. */
    fun smooth(prev: Double?, new: Double, k: Double = 0.25): Double =
        if (prev == null) new else (prev + k * (((new - prev) % 360.0 + 540.0) % 360.0 - 180.0) + 360.0) % 360.0

    /** Del norte magnético al verdadero, con la declinación del lugar (en Colombia, unos 7 a 9° al oeste). */
    fun trueNorth(mag: Double, l: android.location.Location?): Double {
        if (l == null) return mag
        val d = android.hardware.GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), l.time).declination
        return ((mag + d) % 360.0 + 360.0) % 360.0
    }

    /** Lecturas mientras se escuche (unas 15 por segundo); nada si el teléfono no tiene brújula. */
    fun updates(c: Context): kotlinx.coroutines.flow.Flow<Reading> = kotlinx.coroutines.flow.callbackFlow {
        val sm = c.getSystemService(android.hardware.SensorManager::class.java)
        val rot = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_ROTATION_VECTOR)
        val acc = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
        val mag = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_MAGNETIC_FIELD)
        if (sm == null || (rot == null && (acc == null || mag == null))) { close(); return@callbackFlow }
        val r = FloatArray(9); val g = FloatArray(3); val m = FloatArray(3)
        var hasG = false; var hasM = false; var low = false
        var back: Double? = null; var front: Double? = null
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                when (e.sensor.type) {
                    android.hardware.Sensor.TYPE_ROTATION_VECTOR ->
                        android.hardware.SensorManager.getRotationMatrixFromVector(r, if (e.values.size > 4) e.values.copyOf(4) else e.values)
                    android.hardware.Sensor.TYPE_ACCELEROMETER -> { for (i in 0..2) g[i] = if (hasG) g[i] * 0.8f + e.values[i] * 0.2f else e.values[i]; hasG = true }
                    android.hardware.Sensor.TYPE_MAGNETIC_FIELD -> { if (rot != null) return; for (i in 0..2) m[i] = if (hasM) m[i] * 0.8f + e.values[i] * 0.2f else e.values[i]; hasM = true }
                }
                if (rot == null && (!hasG || !hasM || !android.hardware.SensorManager.getRotationMatrix(r, null, g, m))) return
                if (rot != null && e.sensor.type != android.hardware.Sensor.TYPE_ROTATION_VECTOR) return
                val b = heading(r) ?: return
                back = smooth(back, b)
                front = smooth(front, heading(r, front = true) ?: b)
                trySend(Reading(back!!, front!!, low))
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor, a: Int) {
                // Solo el magnetómetro: algunos teléfonos dan el sensor de rotación siempre como «poco fiable».
                if (s.type == android.hardware.Sensor.TYPE_MAGNETIC_FIELD) low = a <= android.hardware.SensorManager.SENSOR_STATUS_ACCURACY_LOW
            }
        }
        val rate = android.hardware.SensorManager.SENSOR_DELAY_UI
        if (rot != null) sm.registerListener(l, rot, rate) else sm.registerListener(l, acc, rate)
        // El magnetómetro también con el sensor de rotación: solo para saber si pide calibrarse.
        if (mag != null) sm.registerListener(l, mag, if (rot != null) android.hardware.SensorManager.SENSOR_DELAY_NORMAL else rate)
        awaitClose { sm.unregisterListener(l) }
    }
}

/**
 * Lo escrito en la cámara sigue para las fotos siguientes del mismo informe (p. ej. varias fotos en la misma abscisa),
 * también al volver a abrirla, mientras la app siga abierta. Con otro informe empieza vacío.
 */
object CamFields {
    private var report = 0L
    private var saved = CamShot()
    fun of(rid: Long): CamShot = if (rid == report) saved else CamShot()
    fun put(rid: Long, s: CamShot) { report = rid; saved = s }
}

/** Dirección de la foto, completa (como la da el teléfono) o por partes (de SelloCam): calle, barrio, ciudad, país. */
object CamAddress {
    /** [parts]: "" = completa; si no, «street,hood,city,country» en el orden en que van. "" si no se encontró. */
    suspend fun lookup(c: Context, lat: Double, lon: Double, parts: String): String {
        if (parts.isEmpty()) return Geo.address(c, lat, lon)
        val a = kotlinx.coroutines.withTimeoutOrNull(10_000) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    @Suppress("DEPRECATION") android.location.Geocoder(c, java.util.Locale.forLanguageTag("es-CO")).getFromLocation(lat, lon, 1)?.firstOrNull()
                } catch (e: Exception) { null }
            }
        } ?: return ""
        val street = listOfNotNull(a.thoroughfare, a.subThoroughfare).joinToString(" ").ifBlank { a.featureName ?: "" }
        val m = mapOf("street" to street, "hood" to (a.subLocality ?: ""), "city" to (a.locality ?: a.subAdminArea ?: ""), "country" to (a.countryName ?: ""))
        return Limits.cut(parts.split(',').mapNotNull { m[it]?.trim()?.ifEmpty { null } }.distinct().joinToString(", "), Limits.ADDRESS)
    }
}
