package com.alex.rusmap.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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

    /** Precise location is granted; with only the approximate one fixes are rare and can be kilometres off. */
    fun hasPrecisePermission(): Boolean
    fun isLocationEnabled(): Boolean

    /**
     * Location fixes while collected. [highAccuracy] asks for GPS-quality fixes (live navigation); the default balanced
     * mode is enough for showing the user on the map.
     */
    fun updates(intervalMillis: Long = 2_000L, highAccuracy: Boolean = false): Flow<LocationFix>
}

/**
 * Device location via the platform LocationManager (no Google Play services). Only used while a
 * screen needs it and only after the user granted permission in context.
 */
class LocationClient(private val context: Context) : LocationSource {
    private val manager: LocationManager? = ContextCompat.getSystemService(context, LocationManager::class.java)

    override fun hasPermission(): Boolean = hasFine() || hasCoarse()

    override fun hasPrecisePermission(): Boolean = hasFine()

    private fun hasFine() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    private fun hasCoarse() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    override fun isLocationEnabled(): Boolean = manager?.let { LocationManagerCompat.isLocationEnabled(it) } ?: false

    /**
     * Emits the most recent known fix first (it may be old: consumers that need fresh fixes check its age), then
     * updates from every enabled provider (also those enabled later), keeping the better of interleaved fixes. Completes
     * without permission.
     */
    @SuppressLint("MissingPermission") // Checked by hasPermission() before any request.
    override fun updates(intervalMillis: Long, highAccuracy: Boolean): Flow<LocationFix> = callbackFlow {
        val lm = manager
        if (lm == null || !hasPermission()) {
            close()
            return@callbackFlow
        }
        var best: Location? = null
        fun offer(location: Location) {
            if (isBetter(location, best)) {
                best = location
                trySend(location.toFix())
            }
        }
        providers(lm).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.elapsedRealtimeNanos }
            ?.let(::offer)
        val listener = LocationListenerCompat { offer(it) }
        val request = LocationRequestCompat.Builder(intervalMillis)
            .setQuality(
                if (highAccuracy) LocationRequestCompat.QUALITY_HIGH_ACCURACY else LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY,
            )
            .setMinUpdateIntervalMillis(intervalMillis / 2)
            .build()
        fun register() {
            LocationManagerCompat.removeUpdates(lm, listener)
            providers(lm).forEach { provider ->
                runCatching { LocationManagerCompat.requestLocationUpdates(lm, provider, request, listener, Looper.getMainLooper()) }
            }
        }
        register()
        // Only enabled providers deliver: on an Android 16 emulator even a registration made while location was off stayed
        // inactive after it was switched on. So a change of the enabled providers registers again; without it an app started
        // with location off got no position after the user switched location on from quick settings, until it was reopened.
        val providersChanged = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = register()
        }
        val filter = IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION).apply { addAction(LocationManager.MODE_CHANGED_ACTION) }
        ContextCompat.registerReceiver(context, providersChanged, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose {
            context.unregisterReceiver(providersChanged)
            LocationManagerCompat.removeUpdates(lm, listener)
        }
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
        elapsedRealtimeMillis = elapsedRealtimeNanos / 1_000_000L,
    )

    companion object {
        private const val SIGNIFICANTLY_NEWER_MS = 10_000L
        private const val SAME_PROVIDER_ACCURACY_SLACK_M = 50f

        /**
         * Chooses between interleaved fixes of several providers: a clearly newer fix always wins; otherwise a newer fix
         * wins if it is at least as accurate, or only slightly less accurate but from the same provider (consecutive GPS
         * fixes must not be dropped because their accuracy varies by a few metres).
         */
        internal fun isBetter(candidate: Location, current: Location?): Boolean {
            if (current == null) return true
            val deltaMs = (candidate.elapsedRealtimeNanos - current.elapsedRealtimeNanos) / 1_000_000L
            if (deltaMs > SIGNIFICANTLY_NEWER_MS) return true
            if (deltaMs <= 0L) return false
            val candidateAccuracy = if (candidate.hasAccuracy()) candidate.accuracy else Float.MAX_VALUE
            val currentAccuracy = if (current.hasAccuracy()) current.accuracy else Float.MAX_VALUE
            if (candidateAccuracy <= currentAccuracy) return true
            return candidate.provider == current.provider && candidateAccuracy - currentAccuracy <= SAME_PROVIDER_ACCURACY_SLACK_M
        }
    }
}
