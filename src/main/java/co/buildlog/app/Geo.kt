package co.buildlog.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/** Ubicación GPS de las fotos: de los datos de la foto (EXIF) o del teléfono al tomarla con la cámara. */
object Geo {
    fun fmt(lat: Double, lon: Double): String = String.format(Locale.US, "%.6f, %.6f", lat, lon)

    fun hasPermission(c: Context) =
        ContextCompat.checkSelfPermission(c, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(c, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Coordenadas guardadas dentro de la foto, si las tiene (la cámara las pone si tiene la ubicación activada). */
    fun fromExif(c: Context, uri: Uri): Pair<Double, Double>? = try {
        c.contentResolver.openInputStream(uri)!!.use { s -> ExifInterface(s).latLong?.let { it[0] to it[1] } }
            ?.takeIf { (la, lo) -> la in -90.0..90.0 && lo in -180.0..180.0 && !(la == 0.0 && lo == 0.0) }
    } catch (e: Exception) { null }

    /** Ubicación actual: la última conocida si tiene menos de 2 minutos; si no, pide una nueva (máximo [timeoutMs]). */
    @SuppressLint("MissingPermission")
    suspend fun current(c: Context, timeoutMs: Long = 12_000): Location? {
        if (!hasPermission(c)) return null
        val lm = c.getSystemService(LocationManager::class.java) ?: return null
        val providers = try { lm.getProviders(true) } catch (e: Exception) { emptyList() }
        if (providers.isEmpty()) return null
        fun last() = providers.mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (e: Exception) { null } }
        val now = System.currentTimeMillis()
        last().filter { now - it.time < 120_000 }.minByOrNull { it.accuracy }?.let { return it }
        val prov = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)
            .firstOrNull { it in providers } ?: providers.first()
        val fresh = withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<Location?> { cont ->
                    if (Build.VERSION.SDK_INT >= 30) {
                        val cancel = CancellationSignal()
                        cont.invokeOnCancellation { cancel.cancel() }
                        lm.getCurrentLocation(prov, cancel, c.mainExecutor) { if (cont.isActive) cont.resume(it) }
                    } else {
                        val l = object : LocationListener {
                            override fun onLocationChanged(loc: Location) { lm.removeUpdates(this); if (cont.isActive) cont.resume(loc) }
                            @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
                            override fun onProviderEnabled(p: String) {}
                            override fun onProviderDisabled(p: String) {}
                        }
                        cont.invokeOnCancellation { lm.removeUpdates(l) }
                        @Suppress("DEPRECATION") lm.requestSingleUpdate(prov, l, Looper.getMainLooper())
                    }
                }
            }
        }
        return fresh ?: last().maxByOrNull { it.time } // sin señal: la última que haya, aunque sea vieja
    }

    /**
     * Ubicación en vivo para la cámara: la última conocida si es reciente y luego GPS y red cada 2 s, mientras se escuche.
     * Sin permiso o sin proveedores no da nada.
     */
    @SuppressLint("MissingPermission")
    fun updates(c: Context): Flow<Location> = callbackFlow {
        val lm = c.getSystemService(LocationManager::class.java)
        val providers = if (lm == null || !hasPermission(c)) emptyList() else try { lm.getProviders(true) } catch (e: Exception) { emptyList() }
        if (lm == null || providers.isEmpty()) { close(); return@callbackFlow }
        providers.mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (e: Exception) { null } }
            .filter { System.currentTimeMillis() - it.time < 120_000 }.minByOrNull { it.accuracy }?.let { trySend(it) }
        // Con los cuatro métodos: en Android 10 o menos los otros tres no traen cuerpo y faltarían.
        val l = object : LocationListener {
            override fun onLocationChanged(loc: Location) { trySend(loc) }
            @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
            override fun onProviderEnabled(p: String) {}
            override fun onProviderDisabled(p: String) {}
        }
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in providers })
            try { lm.requestLocationUpdates(p, 2000L, 0f, l, Looper.getMainLooper()) } catch (e: Exception) {}
        awaitClose { lm.removeUpdates(l) }
    }

    /**
     * Dirección de unas coordenadas («Cra. 9 #12-34, Bogotá») con el servicio de direcciones del teléfono (Geocoder; manda
     * las coordenadas a ese servicio y necesita internet). "" si no hay servicio, conexión o respuesta en [timeoutMs].
     */
    suspend fun address(c: Context, lat: Double, lon: Double, timeoutMs: Long = 10_000): String = try {
        if (!android.location.Geocoder.isPresent()) "" else withTimeoutOrNull(timeoutMs) {
            val g = android.location.Geocoder(c, Locale.getDefault())
            val list: List<android.location.Address>? = if (Build.VERSION.SDK_INT >= 33) suspendCancellableCoroutine { cont ->
                g.getFromLocation(lat, lon, 1, object : android.location.Geocoder.GeocodeListener {
                    override fun onGeocode(l: MutableList<android.location.Address>) { if (cont.isActive) cont.resume(l) }
                    override fun onError(msg: String?) { if (cont.isActive) cont.resume(null) }
                })
            } else withContext(Dispatchers.IO) { @Suppress("DEPRECATION") g.getFromLocation(lat, lon, 1) }
            list?.firstOrNull()?.getAddressLine(0)?.trim()?.let { Limits.cut(it, Limits.ADDRESS) }
        } ?: ""
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "" }

    /** Altitud de la lectura en metros: sobre el nivel del mar si el teléfono la da (Android 14+), si no la del GPS; nula si no hay. */
    fun altitude(l: Location): Double? = when {
        Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude() -> l.mslAltitudeMeters
        l.hasAltitude() -> l.altitude
        else -> null
    }

    /** Se queda con la mejor de dos lecturas: la más precisa, o la nueva si la anterior tiene más de 10 s. */
    fun better(cur: Location?, new: Location): Location =
        if (cur == null || new.accuracy <= cur.accuracy || new.time - cur.time > 10_000) new else cur
}
