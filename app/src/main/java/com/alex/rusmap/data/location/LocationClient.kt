package com.alex.rusmap.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Location access used by view models (fake in tests). */
interface LocationSource {
    fun hasPermission(): Boolean
    fun isLocationEnabled(): Boolean
    fun updates(intervalMillis: Long = 2_000L): Flow<LocationFix>
}

/**
 * Device location via the platform LocationManager (no Google Play services). Only used while a
 * screen needs it and only after the user granted permission in context.
 */
class LocationClient(private val context: Context) : LocationSource {
    private val manager: LocationManager? = ContextCompat.getSystemService(context, LocationManager::class.java)

    override fun hasPermission(): Boolean = hasFine() || hasCoarse()

    private fun hasFine() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    private fun hasCoarse() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    override fun isLocationEnabled(): Boolean = manager?.let { LocationManagerCompat.isLocationEnabled(it) } ?: false

    /** Emits the best recent fix first, then updates. Completes immediately without permission. */
    @SuppressLint("MissingPermission") // Checked by hasPermission() before any request.
    override fun updates(intervalMillis: Long): Flow<LocationFix> = callbackFlow {
        val lm = manager
        if (lm == null || !hasPermission()) {
            close()
            return@callbackFlow
        }
        var best: Location? = null
        fun offer(location: Location) {
            val current = best
            val better = current == null ||
                location.time - current.time > 10_000 ||
                (location.hasAccuracy() && (!current.hasAccuracy() || location.accuracy <= current.accuracy))
            if (better) {
                best = location
                trySend(location.toFix())
            }
        }
        providers(lm).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let(::offer)
        val listener = LocationListenerCompat { offer(it) }
        val request = LocationRequestCompat.Builder(intervalMillis)
            .setQuality(LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY)
            .setMinUpdateIntervalMillis(intervalMillis / 2)
            .build()
        val active = providers(lm)
        active.forEach { provider ->
            runCatching { LocationManagerCompat.requestLocationUpdates(lm, provider, request, listener, Looper.getMainLooper()) }
        }
        awaitClose { LocationManagerCompat.removeUpdates(lm, listener) }
    }.conflate()

    private fun providers(lm: LocationManager): List<String> {
        val result = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lm.allProviders.contains(LocationManager.FUSED_PROVIDER)) {
            result += LocationManager.FUSED_PROVIDER
        }
        if (hasFine() && lm.allProviders.contains(LocationManager.GPS_PROVIDER)) result += LocationManager.GPS_PROVIDER
        if (lm.allProviders.contains(LocationManager.NETWORK_PROVIDER)) result += LocationManager.NETWORK_PROVIDER
        return result.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
    }

    private fun Location.toFix() = LocationFix(
        point = GeoPoint(latitude.coerceIn(-90.0, 90.0), longitude.coerceIn(-180.0, 180.0)),
        accuracyMeters = if (hasAccuracy()) accuracy else null,
        bearingDegrees = if (hasBearing()) bearing else null,
        speedMetersPerSecond = if (hasSpeed()) speed else null,
        timeMillis = time,
    )
}
